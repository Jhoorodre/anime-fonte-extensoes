package eu.kanade.tachiyomi.animeextension.pt.tomato

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.PreferenceScreen
import aniyomi.lib.playlistutils.PlaylistUtils
import eu.kanade.tachiyomi.animesource.ConfigurableAnimeSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.Hoster.Companion.toHosterList
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.POST
import eu.kanade.tachiyomi.network.interceptor.rateLimit
import keiyoushi.annotation.Source
import keiyoushi.utils.getPreferencesLazy
import keiyoushi.utils.parseAs
import keiyoushi.utils.toJsonRequestBody
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds

@Source
abstract class Tomato :
    AnimeHttpSource(),
    ConfigurableAnimeSource {

    override val supportsLatest = true

    override val supportsRelatedAnimes = false

    override val disableRelatedAnimesBySearch = true

    override val client by lazy {
        network.client.newBuilder()
            .rateLimit(3, 1.seconds)
            .addInterceptor { chain ->
                val officialRequest = chain.request().withOfficialClientHeaders(officialAppVersion)
                val requestChain = if (officialRequest.usesOfficialClientContract()) {
                    chain.withConnectTimeout(OFFICIAL_CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                } else {
                    chain
                }
                val fallbackRequest = officialRequest.fallbackRequest()
                val response = try {
                    requestChain.proceed(officialRequest)
                } catch (error: IOException) {
                    if (!error.isConnectionFailure() || fallbackRequest == null) throw error
                    return@addInterceptor requestChain.proceed(fallbackRequest)
                }

                if (response.code in 500..599 && fallbackRequest != null) {
                    response.close()
                    return@addInterceptor requestChain.proceed(fallbackRequest)
                }

                response
            }
            .addInterceptor { chain ->
                chain.proceed(chain.request()).decodeContentEncoding()
            }
            .build()
    }

    override fun headersBuilder() = super.headersBuilder()
        .set("User-Agent", "tomato-android")
        .set("Accept", "*/*")

    private val preferences by getPreferencesLazy()

    private val preferencesReady by lazy { migratePreferences() }

    private val userToken: String?
        get() {
            preferencesReady
            return preferences.getString(PREF_TOKEN, null)
                ?.trim()
                ?.removePrefix("Bearer ")
                ?.takeIf(String::isNotEmpty)
        }

    private val savedRefreshToken: String?
        get() {
            preferencesReady
            return preferences.getString(PREF_REFRESH_TOKEN, null)
                ?.trim()
                ?.takeIf(String::isNotEmpty)
        }

    private val tokenExpiresAtMs: Long
        get() {
            preferencesReady
            return preferences.getLong(PREF_TOKEN_EXPIRES_AT, 0L)
        }

    private val userName: String?
        get() {
            preferencesReady
            return preferences.getString(PREF_USER_NAME, null)?.trim()?.takeIf { it.isNotEmpty() }
        }

    private val handler by lazy { Handler(Looper.getMainLooper()) }

    private val titleCache = ConcurrentHashMap<Int, String>()

    private val coverCache = ConcurrentHashMap<Int, String>()

    private val hdCoverCache = ConcurrentHashMap<Int, String>()

    private val popularPager = CatalogPager<Pair<Int, SAnime>>(
        idOf = { it.first },
        pageSize = CATALOG_PAGE_SIZE,
        tags = POPULAR_CATALOG_TAGS,
    )

    private val latestPager = CatalogPager<Pair<Int, SAnime>>(
        idOf = { it.first },
        pageSize = CATALOG_PAGE_SIZE,
        tags = LATEST_CATALOG_TAGS,
    )

    private val videoHeaders by lazy { headers.withVideoCdnHeaders() }

    private val playlistUtils by lazy { PlaylistUtils(client, videoHeaders) }

    private val serverConfigLock = Any()

    private val sessionLock = Any()

    @Volatile
    private var configuredApiUrl = PROD_API_URL

    @Volatile
    private var officialAppVersion = COMPATIBLE_APP_VERSION

    @Volatile
    private var captchaRequired = true

    @Volatile
    private var serverConfigLoaded = false

    @Volatile
    private var validatedToken: String? = null

    @Volatile
    private var lastFailedRefreshToken: String? = null

    @Volatile
    private var lastFailedRefreshAtMs: Long = 0L

    private var cachedDetails: AnimeDetailsContainerDto? = null

    private var detailsCachedAt = 0L

    private fun apiHeaders(token: String = requireValidToken()) = headers.withBearer(token)

    private fun requireValidToken(): String {
        val token = userToken
            ?: error("Login necessário. Abra as configurações da extensão Tomato e entre com sua conta.")
        if (preferences.getString(PREF_SESSION_VERSION, null) == SESSION_V3) {
            val expiresAt = tokenExpiresAtMs.takeIf { it > 0L } ?: computeTokenExpiresAtMs(null, token)
            if (isRefreshNeeded(expiresAt) && !savedRefreshToken.isNullOrBlank()) {
                return refreshAccessToken(staleToken = token) ?: token
            }
            return token
        }
        if (validatedToken == token) return token

        return synchronized(sessionLock) {
            if (validatedToken != token) {
                check(validateSession(token)) {
                    SESSION_EXPIRED_MESSAGE
                }
                validatedToken = token
            }
            token
        }
    }

    private fun persistV3Session(
        accessToken: String,
        refreshToken: String?,
        expiresInSeconds: Long?,
        userName: String?,
        sessionId: String? = null,
    ) {
        val expiresAtMs = computeTokenExpiresAtMs(expiresInSeconds, accessToken)
        preferences.edit().apply {
            putString(PREF_TOKEN, accessToken)
            putString(PREF_SESSION_VERSION, SESSION_V3)
            if (!refreshToken.isNullOrBlank()) {
                putString(PREF_REFRESH_TOKEN, refreshToken)
            }
            if (!sessionId.isNullOrBlank()) {
                putString(PREF_SESSION_ID, sessionId)
            }
            if (expiresAtMs > 0L) {
                putLong(PREF_TOKEN_EXPIRES_AT, expiresAtMs)
            } else {
                remove(PREF_TOKEN_EXPIRES_AT)
            }
            if (!userName.isNullOrBlank()) {
                putString(PREF_USER_NAME, userName)
            }
            apply()
        }
        lastFailedRefreshToken = null
        lastFailedRefreshAtMs = 0L
        markSessionValid(accessToken)
    }

    private fun refreshAccessToken(staleToken: String): String? = synchronized(sessionLock) {
        val currentToken = userToken
        if (!currentToken.isNullOrBlank() && currentToken != staleToken) {
            return@synchronized currentToken
        }

        val refreshToken = savedRefreshToken ?: return@synchronized null
        val now = System.currentTimeMillis()
        if (refreshToken == lastFailedRefreshToken && now - lastFailedRefreshAtMs < REFRESH_FAIL_COOLDOWN_MS) {
            return@synchronized null
        }

        val payload = RefreshRequestDto(
            refreshToken = refreshToken,
            deviceModel = Auth.deviceModel,
        )
        val request = POST(
            "$configuredApiUrl/v3/auth/refresh",
            headers.withNativeAuthHeaders(),
            payload.toJsonRequestBody(),
        )

        val outcome = runCatching {
            client.newCall(request).execute().use { res ->
                val rawBody = res.body.string()
                val parsed = runCatching { rawBody.parseAs<AuthResponseDto>() }.getOrNull()
                Triple(res.code, res.isSuccessful, parsed)
            }
        }.getOrNull()

        if (outcome == null) {
            lastFailedRefreshToken = refreshToken
            lastFailedRefreshAtMs = System.currentTimeMillis()
            return@synchronized null
        }

        val (httpCode, isSuccessful, authRes) = outcome
        val newAccessToken = authRes?.resolvedToken
        if (isSuccessful && (authRes?.status == true || authRes?.statusCode == 4) && authRes.resolvedBanned.not() && !newAccessToken.isNullOrBlank()) {
            persistV3Session(
                accessToken = newAccessToken,
                refreshToken = authRes.refreshToken?.takeIf(String::isNotBlank) ?: refreshToken,
                expiresInSeconds = authRes.expiresIn,
                userName = authRes.resolvedUserName,
                sessionId = authRes.sessionId,
            )
            return@synchronized newAccessToken
        }

        validatedToken = null
        lastFailedRefreshToken = refreshToken
        lastFailedRefreshAtMs = System.currentTimeMillis()
        if (isPermanentRefreshError(httpCode, authRes?.error?.code)) {
            preferences.edit()
                .remove(PREF_REFRESH_TOKEN)
                .remove(PREF_TOKEN_EXPIRES_AT)
                .apply()
        }
        null
    }

    private fun <T> executeWithAuthRefresh(
        requestBuilder: (String) -> Request,
        isStreamRequest: Boolean = false,
        parser: (Response) -> T,
    ): T {
        val token = requireValidToken()
        return performWithSingleRefresh(
            initialToken = token,
            execute = { current -> client.newCall(requestBuilder(current)).execute() },
            refresh = ::refreshAccessToken,
            isStreamRequest = isStreamRequest,
        ).use(parser)
    }

    private fun markSessionValid(token: String) {
        validatedToken = token.trim().removePrefix("Bearer ").takeIf(String::isNotEmpty)
    }

    private fun migratePreferences() {
        val currentToken = preferences.getString(PREF_TOKEN, null)?.trim()?.takeIf(String::isNotEmpty)
        val legacyToken = preferences.getString(LEGACY_TOKEN, null)
            ?.trim()
            ?.removePrefix("Bearer ")
            ?.takeIf(String::isNotEmpty)

        preferences.edit().apply {
            if (currentToken == null && legacyToken != null) putString(PREF_TOKEN, legacyToken)
            remove(LEGACY_TOKEN)
            remove(SAVED_EMAIL)
            remove(SAVED_PASSWORD)
            remove(SAVED_USERNAME)
            apply()
        }
    }

    private fun cacheDetails(details: AnimeDetailsContainerDto) {
        cachedDetails = details
        detailsCachedAt = SystemClock.elapsedRealtime()
    }

    private fun cachedDetails(animeId: Int): AnimeDetailsContainerDto? = cachedDetails?.takeIf {
        it.animeDetails.animeId == animeId && SystemClock.elapsedRealtime() - detailsCachedAt <= DETAILS_CACHE_TTL_MS
    }

    private fun loginRequiredAnime(): SAnime = SAnime.create().apply {
        url = LOGIN_REQUIRED_URL
        title = LOGIN_REQUIRED_TITLE
        description = LOGIN_REQUIRED_DESCRIPTION
        status = SAnime.UNKNOWN
    }

    private fun hasValidSession(): Boolean = userToken != null && runCatching {
        requireValidToken()
    }.isSuccess

    private fun refreshServerConfig() {
        if (serverConfigLoaded) return

        synchronized(serverConfigLock) {
            if (serverConfigLoaded) return@synchronized

            val payload = CheckUpdateRequestDto(COMPATIBLE_APP_VERSION)
            val request = POST(
                "$PROD_API_URL/checkupdate/",
                headers.withNativeAuthHeaders(),
                payload.toJsonRequestBody(),
            )
            val config = client.newCall(request).execute().use { response ->
                response.requireSuccess()
                val resolvedApiUrl = response.request.url.let { "${it.scheme}://${it.host}" }
                resolvedApiUrl to response.parseAs<CheckUpdateResponseDto>()
            }

            val (resolvedApiUrl, response) = config
            if (response.statusCode != 4) {
                throw IOException("A Tomato não aceitou a configuração inicial.")
            }

            configuredApiUrl = resolvedApiUrl
            officialAppVersion = response.serverVersion
                ?.trim()
                ?.takeIf(String::isNotEmpty)
                ?: COMPATIBLE_APP_VERSION
            captchaRequired = response.requireCaptcha ?: true
            serverConfigLoaded = true
        }
    }

    private fun validateSession(token: String): Boolean {
        refreshServerConfig()
        val payload = TokenLoginRequestDto(
            token = token,
            fingerprint = Auth.deviceFingerprint,
        )
        val request = POST(
            "$configuredApiUrl/tokenlogin/",
            headers.withNativeAuthHeaders(),
            payload.toJsonRequestBody(),
        )

        val authRes = client.newCall(request).execute().use { response ->
            if (response.code == 401 || response.code == 403) {
                null
            } else {
                response.requireSuccess().parseAs<TokenLoginResponseDto>()
            }
        }
        if (authRes?.statusCode != 4) {
            clearSession()
            return false
        }

        authRes.userName?.takeIf(String::isNotBlank)?.let { name ->
            preferences.edit().putString(PREF_USER_NAME, name).apply()
        }
        return true
    }

    private fun clearSession() {
        validatedToken = null
        lastFailedRefreshToken = null
        lastFailedRefreshAtMs = 0L
        preferences.edit()
            .remove(PREF_TOKEN)
            .remove(PREF_REFRESH_TOKEN)
            .remove(PREF_SESSION_ID)
            .remove(PREF_TOKEN_EXPIRES_AT)
            .remove(PREF_USER_NAME)
            .remove(PREF_SESSION_VERSION)
            .apply()
    }

    // ============================== Popular ===============================

    override suspend fun getPopularAnime(page: Int): AnimesPage {
        if (!hasValidSession()) return AnimesPage(listOf(loginRequiredAnime()), false)
        if (page <= 1) {
            val feed = executeWithAuthRefresh(
                requestBuilder = { token -> GET("$configuredApiUrl/v2/animes/feed", apiHeaders(token)) },
                parser = { it.parseAs<FeedResponseDto>() },
            )
            populateFeedCaches(feed)
            val emAltaSection = feed.data.firstOrNull { it.type == 3 || it.title.equals("Em alta", ignoreCase = true) }
            val feedEntries = emAltaSection?.data?.mapNotNull { item ->
                val id = item.animeId ?: item.epAnimeId ?: return@mapNotNull null
                val title = titleCache[id] ?: item.animeName ?: item.name ?: item.title ?: "Anime #$id"
                val anime = SAnime.create().apply {
                    this.title = title
                    thumbnail_url = resolveFeedCoverUrl(
                        item = item,
                        cachedCover = coverCache[id],
                        isEpisodeSection = false,
                        hdCover = hdCoverCache[id],
                    )
                    url = "/v2/anime/$id"
                }
                id to anime
            }.orEmpty()
            val seeded = popularPager.reset(feedEntries)
            if (seeded.isNotEmpty()) {
                val enriched = enrichAnimeList(seeded, maxFetch = MAX_ENRICH_FEED, budgetMs = ENRICH_FEED_BUDGET_MS)
                prefetchCatalog(popularPager)
                return AnimesPage(enriched, hasNextPage = popularPager.hasBufferedItems())
            }
        }
        return loadCatalogPage(popularPager)
    }

    override fun popularAnimeRequest(page: Int): Request {
        val token = requireValidToken()
        return GET("$configuredApiUrl/v2/animes/feed", apiHeaders(token))
    }

    private fun storeCoverCache(animeId: Int, coverUrl: String?) {
        val clean = coverUrl?.trim()?.takeIf(String::isNotEmpty) ?: return
        if (isHdCoverUrl(clean)) {
            hdCoverCache[animeId] = clean
            coverCache[animeId] = clean
        } else if (!hdCoverCache.containsKey(animeId)) {
            val existing = coverCache[animeId]
            if (existing.isNullOrBlank() || (isLowResOrEpisodeThumb(existing) && !isLowResOrEpisodeThumb(clean))) {
                coverCache[animeId] = clean
            }
        }
    }

    private fun fetchDetailsForMetadata(animeId: Int, token: String): AnimeDetailsContainerDto? {
        val container = try {
            performWithSingleRefresh(
                initialToken = token,
                execute = { current ->
                    client.newCall(GET("$configuredApiUrl/v2/anime/$animeId", apiHeaders(current))).execute()
                },
                refresh = ::refreshAccessToken,
            ).use { response ->
                runCatching { response.parseAs<AnimeDetailsContainerDto>() }.getOrNull()
            }
        } catch (e: IOException) {
            if (e.message == SESSION_EXPIRED_MESSAGE) throw e
            return null
        } ?: return null

        val details = container.animeDetails
        if (details.animeName.isNotBlank()) {
            titleCache[details.animeId] = details.animeName
        }
        storeCoverCache(details.animeId, details.officialCoverUrl())
        return container
    }

    private fun enrichAnimeList(
        items: List<Pair<Int, SAnime>>,
        maxFetch: Int,
        budgetMs: Long,
    ): List<SAnime> {
        val token = userToken ?: return items.map { it.second }
        val startMs = SystemClock.elapsedRealtime()
        var fetched = 0
        var stopEnrich = false

        return items.map { (id, anime) ->
            val cachedTitle = titleCache[id]
            val currentCover = resolvePreferredAnimeCover(
                currentCover = anime.thumbnail_url,
                cachedHdCover = hdCoverCache[id],
                cachedPosterCover = coverCache[id],
            )
            var resolvedTitle = cachedTitle?.takeIf(String::isNotBlank) ?: anime.title
            var resolvedCover = currentCover

            val needsTitle = resolvedTitle.isBlank() || resolvedTitle.startsWith("Anime #")
            val needsHdCover = isLowResOrEpisodeThumb(resolvedCover) && !hdCoverCache.containsKey(id)

            if (!stopEnrich && (needsTitle || needsHdCover) && fetched < maxFetch && SystemClock.elapsedRealtime() - startMs < budgetMs) {
                fetched++
                val container = try {
                    fetchDetailsForMetadata(id, token)
                } catch (e: IOException) {
                    if (e.message == SESSION_EXPIRED_MESSAGE) throw e
                    stopEnrich = true
                    null
                }
                if (container != null) {
                    val details = container.animeDetails
                    if (details.animeName.isNotBlank()) {
                        resolvedTitle = details.animeName
                    }
                    details.officialCoverUrl()?.let { resolvedCover = it }
                }
            }

            anime.apply {
                title = resolvedTitle
                thumbnail_url = resolvedCover
            }
        }
    }

    private fun populateFeedCaches(feed: FeedResponseDto) {
        for (section in feed.data) {
            val isPosterSection = isPosterFeedSection(section)
            for (item in section.data) {
                val id = item.animeId ?: item.epAnimeId ?: continue
                val name = item.animeName ?: item.name ?: item.title
                if (!name.isNullOrBlank()) {
                    titleCache[id] = name
                }
                if (isPosterSection) {
                    storeCoverCache(id, item.preferredCoverUrl(isEpisodeSection = false))
                }
            }
        }
    }

    override fun popularAnimeParse(response: Response): AnimesPage {
        val feed = response.requireSuccess().parseAs<FeedResponseDto>()

        populateFeedCaches(feed)

        // Filtra estritamente a seção "Em alta" (type: 3)
        val emAltaSection = feed.data.firstOrNull { it.type == 3 || it.title.equals("Em alta", ignoreCase = true) }
            ?: return AnimesPage(emptyList(), false)

        val entries = emAltaSection.data.mapNotNull { item ->
            val id = item.animeId ?: item.epAnimeId ?: return@mapNotNull null
            val title = titleCache[id] ?: item.animeName ?: item.name ?: item.title ?: "Anime #$id"
            val anime = SAnime.create().apply {
                this.title = title
                thumbnail_url = resolveFeedCoverUrl(
                    item = item,
                    cachedCover = coverCache[id],
                    isEpisodeSection = false,
                    hdCover = hdCoverCache[id],
                )
                url = "/v2/anime/$id"
            }
            id to anime
        }

        val enriched = enrichAnimeList(entries, maxFetch = MAX_ENRICH_FEED, budgetMs = ENRICH_FEED_BUDGET_MS)
        return AnimesPage(enriched, hasNextPage = false)
    }

    // =============================== Latest ===============================

    override suspend fun getLatestUpdates(page: Int): AnimesPage {
        if (!hasValidSession()) return AnimesPage(listOf(loginRequiredAnime()), false)
        if (page <= 1) {
            val feed = executeWithAuthRefresh(
                requestBuilder = { token -> GET("$configuredApiUrl/v2/animes/feed", apiHeaders(token)) },
                parser = { it.parseAs<FeedResponseDto>() },
            )
            populateFeedCaches(feed)
            val latestSection = feed.data.firstOrNull { it.type == 7 || it.title.equals("Novos episódios", ignoreCase = true) }
            val feedEntries = latestSection?.data?.mapNotNull { item ->
                val id = item.epAnimeId ?: item.animeId ?: return@mapNotNull null
                val anime = SAnime.create().apply {
                    title = titleCache[id] ?: item.animeName ?: item.name ?: item.title ?: "Anime #$id"
                    thumbnail_url = resolveFeedCoverUrl(
                        item = item,
                        cachedCover = coverCache[id],
                        isEpisodeSection = true,
                        hdCover = hdCoverCache[id],
                    )
                    url = "/v2/anime/$id"
                }
                id to anime
            }.orEmpty()
            val seeded = latestPager.reset(feedEntries)
            if (seeded.isNotEmpty()) {
                val enriched = enrichAnimeList(seeded, maxFetch = MAX_ENRICH_FEED, budgetMs = ENRICH_FEED_BUDGET_MS)
                prefetchCatalog(latestPager)
                return AnimesPage(enriched, hasNextPage = latestPager.hasBufferedItems())
            }
        }
        return loadCatalogPage(latestPager)
    }

    private fun fetchCatalogApiPage(tag: String, apiPage: Int): SearchResponseDto = executeWithAuthRefresh(
        requestBuilder = { token ->
            val requestDto = SearchRequestDto(
                token = token,
                search = "",
                contentType = "anime",
                page = apiPage,
                tags = listOf(tag),
            )
            POST("$configuredApiUrl/v2/content/search", apiHeaders(token), requestDto.toJsonRequestBody())
        },
        parser = { it.parseAs<SearchResponseDto>() },
    )

    private fun prefetchCatalog(pager: CatalogPager<Pair<Int, SAnime>>) {
        var attempts = 0
        while (pager.needsMoreBuffer() && attempts < MAX_PREFETCH_ATTEMPTS) {
            attempts++
            val cursor = pager.cursor()
            val tag = cursor.tag
            if (cursor.exhausted || tag == null) break
            val searchDto = try {
                fetchCatalogApiPage(tag, cursor.apiPage)
            } catch (e: IOException) {
                if (e.message == SESSION_EXPIRED_MESSAGE) throw e
                pager.skipTag(cursor.generation, cursor.tagIndex)
                break
            }
            val entries = searchDto.result.map { item ->
                if (item.name.isNotBlank()) {
                    titleCache[item.id] = item.name
                }
                item.id to item.toSAnime().apply {
                    thumbnail_url = resolvePreferredAnimeCover(
                        currentCover = item.image,
                        cachedHdCover = hdCoverCache[item.id],
                        cachedPosterCover = coverCache[item.id],
                    )
                }
            }
            pager.appendApiPage(
                expectedGeneration = cursor.generation,
                expectedTagIndex = cursor.tagIndex,
                apiPage = cursor.apiPage,
                rawIds = searchDto.result.map { it.id },
                filteredItems = entries,
            )
        }
    }

    private fun loadCatalogPage(pager: CatalogPager<Pair<Int, SAnime>>): AnimesPage {
        prefetchCatalog(pager)
        val slice = pager.takeSlice()
        if (slice.isEmpty()) {
            return AnimesPage(emptyList(), hasNextPage = false)
        }
        val enriched = enrichAnimeList(slice, maxFetch = MAX_ENRICH_CATALOG, budgetMs = ENRICH_CATALOG_BUDGET_MS)
        if (!pager.hasBufferedItems()) {
            prefetchCatalog(pager)
        }
        return AnimesPage(enriched, hasNextPage = pager.hasBufferedItems())
    }

    override fun latestUpdatesRequest(page: Int): Request {
        val token = requireValidToken()
        return GET("$configuredApiUrl/v2/animes/feed", apiHeaders(token))
    }

    override fun latestUpdatesParse(response: Response): AnimesPage {
        val feed = response.requireSuccess().parseAs<FeedResponseDto>()

        populateFeedCaches(feed)

        // Filtra a seção "Novos episódios" (type: 7)
        val latestSection = feed.data.firstOrNull { it.type == 7 || it.title.equals("Novos episódios", ignoreCase = true) }
            ?: return AnimesPage(emptyList(), false)

        val seenIds = mutableSetOf<Int>()
        val entries = mutableListOf<Pair<Int, SAnime>>()

        for (item in latestSection.data) {
            val id = item.epAnimeId ?: item.animeId ?: continue
            if (seenIds.add(id)) {
                entries.add(
                    id to SAnime.create().apply {
                        title = titleCache[id] ?: item.animeName ?: item.name ?: item.title ?: "Anime #$id"
                        thumbnail_url = resolveFeedCoverUrl(
                            item = item,
                            cachedCover = coverCache[id],
                            isEpisodeSection = true,
                            hdCover = hdCoverCache[id],
                        )
                        url = "/v2/anime/$id"
                    },
                )
            }
        }

        val enriched = enrichAnimeList(entries, maxFetch = MAX_ENRICH_FEED, budgetMs = ENRICH_FEED_BUDGET_MS)
        return AnimesPage(enriched, hasNextPage = false)
    }

    // =============================== Search ===============================

    override suspend fun getSearchAnime(page: Int, query: String, filters: AnimeFilterList): AnimesPage {
        if (!hasValidSession()) return AnimesPage(listOf(loginRequiredAnime()), false)
        val genres = Filters.selectedGenres(filters)
        return executeWithAuthRefresh(
            requestBuilder = { token ->
                val requestDto = SearchRequestDto(
                    token = token,
                    search = query.trim(),
                    contentType = "anime",
                    page = page - 1,
                    tags = genres.takeIf { it.isNotEmpty() },
                )
                POST("$configuredApiUrl/v2/content/search", apiHeaders(token), requestDto.toJsonRequestBody())
            },
            parser = ::searchAnimeParse,
        )
    }

    override fun getFilterList() = Filters.FILTER_LIST

    override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request {
        val token = requireValidToken()
        val genres = Filters.selectedGenres(filters)
        val requestDto = SearchRequestDto(
            token = token,
            search = query.trim(),
            contentType = "anime",
            page = page - 1,
            tags = genres.takeIf { it.isNotEmpty() },
        )
        return POST("$configuredApiUrl/v2/content/search", apiHeaders(token), requestDto.toJsonRequestBody())
    }

    override fun searchAnimeParse(response: Response): AnimesPage {
        val searchDto = response.requireSuccess().parseAs<SearchResponseDto>()
        val entries = searchDto.result.map { item ->
            item.id to item.toSAnime().apply {
                thumbnail_url = resolvePreferredAnimeCover(
                    currentCover = item.image,
                    cachedHdCover = hdCoverCache[item.id],
                    cachedPosterCover = coverCache[item.id],
                )
            }
        }
        val enriched = enrichAnimeList(entries, maxFetch = MAX_ENRICH_SEARCH, budgetMs = ENRICH_SEARCH_BUDGET_MS)
        val hasNextPage = searchDto.result.size >= 50
        return AnimesPage(enriched, hasNextPage = hasNextPage)
    }

    override suspend fun fetchRelatedAnimeList(anime: SAnime): List<SAnime> = emptyList()

    // =========================== Anime Details ============================

    override suspend fun getAnimeDetails(anime: SAnime): SAnime {
        if (anime.url == LOGIN_REQUIRED_URL) return anime
        return executeWithAuthRefresh(
            requestBuilder = { token -> GET("$configuredApiUrl${anime.url}", apiHeaders(token)) },
            parser = ::animeDetailsParse,
        )
    }

    override fun animeDetailsRequest(anime: SAnime): Request = GET("$configuredApiUrl${anime.url}", apiHeaders())

    override fun animeDetailsParse(response: Response): SAnime {
        val detailsContainer = response.requireSuccess().parseAs<AnimeDetailsContainerDto>()
        cacheDetails(detailsContainer)
        val details = detailsContainer.animeDetails
        if (details.animeName.isNotBlank()) {
            titleCache[details.animeId] = details.animeName
        }
        storeCoverCache(details.animeId, details.officialCoverUrl())
        return detailsContainer.toSAnime()
    }

    // ============================== Episodes ==============================

    override fun episodeListRequest(anime: SAnime): Request = GET("$configuredApiUrl${anime.url}", apiHeaders())

    override suspend fun getEpisodeList(anime: SAnime): List<SEpisode> {
        if (anime.url == LOGIN_REQUIRED_URL) return emptyList()
        val animeId = anime.url.substringAfterLast('/').toIntOrNull()
            ?: throw IllegalArgumentException("ID de anime Tomato inválido")
        val details = cachedDetails(animeId) ?: executeWithAuthRefresh(
            requestBuilder = { token -> GET("$configuredApiUrl${anime.url}", apiHeaders(token)) },
            parser = { it.parseAs<AnimeDetailsContainerDto>().also(::cacheDetails) },
        )
        return loadEpisodes(details)
    }

    override fun episodeListParse(response: Response): List<SEpisode> = loadEpisodes(response.requireSuccess().parseAs())

    private fun loadEpisodes(animeDetails: AnimeDetailsContainerDto): List<SEpisode> {
        val seasons = animeDetails.animeSeasons
        val token = requireValidToken()
        val episodesByNumber = linkedMapOf<Pair<Int, Float>, SEpisode>()

        seasons.sortedBy { it.seasonNumber ?: 1 }.forEach { season ->
            var offset = 0
            while (offset < MAX_EPISODE_OFFSET) {
                val episodesRes = executeWithAuthRefresh(
                    requestBuilder = { current ->
                        GET(
                            "$configuredApiUrl/v3/seasons/${season.seasonId}/episodes?order=asc&limit=$EPISODE_PAGE_LIMIT&offset=$offset",
                            apiHeaders(current),
                        )
                    },
                    parser = { it.parseAs<SeasonEpisodesResponseDto>() },
                )
                val episodes = episodesRes.resolvedEpisodes
                if (episodes.isEmpty()) break

                episodes.forEach { ep ->
                    val epId = ep.resolvedId ?: return@forEach
                    val epNumber = ep.resolvedNumber
                    val epName = ep.resolvedName ?: "Episódio ${formatEpisode(epNumber)}"
                    val seasonNumber = season.seasonNumber ?: 1
                    val isDubbed = season.seasonDubbed == 1 || ep.dubbed == true
                    val lang = if (isDubbed) "Dublado" else "Legendado"
                    val key = seasonNumber to epNumber
                    val existing = episodesByNumber[key]
                    if (existing == null) {
                        episodesByNumber[key] = SEpisode.create().apply {
                            name = "T${seasonNumber}E${formatEpisode(epNumber)} - $epName"
                            episode_number = seasonNumber + epNumber / 1000f
                            url = "/v3/episodes/$epId/stream"
                            scanlator = lang
                        }
                    } else if (lang !in existing.scanlator.orEmpty()) {
                        existing.url += "?alternate=$epId"
                        existing.scanlator = "${existing.scanlator} e $lang"
                    }
                }

                val hasMore = episodesRes.pagination?.hasMore
                val totalCount = episodesRes.pagination?.total ?: 0
                val loadedCount = offset + episodes.size
                if (hasMore == false || episodes.size < EPISODE_PAGE_LIMIT || (totalCount > 0 && loadedCount >= totalCount)) {
                    break
                }
                offset += EPISODE_PAGE_LIMIT
            }
        }

        return episodesByNumber.values.sortedByDescending(SEpisode::episode_number)
    }

    // ============================ Video Links =============================

    override suspend fun getHosterList(episode: SEpisode): List<Hoster> {
        val primaryId = episode.url
            .substringBefore('?')
            .removeSuffix("/stream")
            .substringAfterLast('/')
            .toIntOrNull()
            ?: throw IllegalArgumentException("ID de episódio Tomato inválido")
        val alternateId = episode.url.substringAfter("alternate=", "").toIntOrNull()
        val languages = episode.scanlator.orEmpty().split(" e ")
        val streams = buildList {
            add(primaryId to languages.firstOrNull())
            alternateId?.let { add(it to languages.getOrNull(1)) }
        }

        val token = requireValidToken()
        val videos = streams.flatMap { (episodeId, language) ->
            val info = executeWithAuthRefresh(
                requestBuilder = { current ->
                    GET(
                        "$configuredApiUrl/v3/episodes/$episodeId/stream",
                        headers.withStreamHeaders(current),
                    )
                },
                isStreamRequest = true,
                parser = { it.parseAs<EpisodeInfoDto>() },
            )
            info.toVideos(language)
        }
        if (videos.isEmpty()) {
            throw IOException("Nenhum stream disponível para este episódio.")
        }
        return videos.sortVideos().toHosterList()
    }

    override suspend fun getVideoList(hoster: Hoster): List<Video> = hoster.videoList.orEmpty().sortVideos()

    override fun hosterListParse(response: Response): List<Hoster> = throw UnsupportedOperationException()

    override fun seasonListParse(response: Response): List<SAnime> = throw UnsupportedOperationException()

    internal fun EpisodeInfoDto.toVideos(language: String? = null): List<Video> {
        val streamSet = streams ?: return emptyList()
        val videoList = mutableListOf<Video>()

        val streamEntries = listOfNotNull(
            streamSet.fhd?.takeIf { it.isNotBlank() }?.let { it to "1080p" },
            streamSet.mhd?.takeIf { it.isNotBlank() }?.let { it to "720p" },
            streamSet.shd?.takeIf { it.isNotBlank() }?.let { it to "480p" },
        )

        for ((streamUrl, label) in streamEntries) {
            val isHls = streamUrl.contains(".m3u8", ignoreCase = true)
            if (isHls) {
                val hlsVideos = runCatching {
                    playlistUtils.extractFromHls(
                        playlistUrl = streamUrl,
                        videoNameGen = { quality -> videoLabel(language, quality.ifBlank { label }) },
                    )
                }.getOrNull().orEmpty()

                if (hlsVideos.isNotEmpty()) {
                    videoList.addAll(hlsVideos)
                } else {
                    videoList.add(Video(videoUrl = streamUrl, videoTitle = videoLabel(language, label), headers = videoHeaders))
                }
            } else {
                videoList.add(Video(videoUrl = streamUrl, videoTitle = videoLabel(language, label), headers = videoHeaders))
            }
        }

        return videoList
    }

    private fun videoLabel(language: String?, quality: String) = listOfNotNull(language?.takeIf(String::isNotBlank), quality).joinToString(" - ")

    override fun List<Video>.sortVideos(): List<Video> {
        val quality = preferences.getString(PREF_QUALITY, PREF_QUALITY_DEFAULT) ?: PREF_QUALITY_DEFAULT
        return sortedWith(
            compareByDescending { it.videoTitle.contains(quality) },
        )
    }

    private fun formatEpisode(number: Float) = if (number % 1f == 0f) number.toInt().toString() else number.toString()

    // ============================= Auth Actions ===========================

    private fun prepareAuthentication(
        context: Context,
        onReady: (Boolean) -> Unit,
    ) {
        Thread {
            val result = runCatching {
                refreshServerConfig()
                captchaRequired
            }
            handler.post {
                result
                    .onSuccess(onReady)
                    .onFailure { error ->
                        Toast.makeText(
                            context,
                            "Não foi possível iniciar a autenticação: ${error.message}",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
            }
        }.start()
    }

    private fun performLogin(
        email: String,
        pass: String,
        captchaToken: String,
        context: Context,
        accountStatusPref: EditTextPreference? = null,
    ) {
        val generatedRefreshToken = Auth.generateRefreshToken()
        val payload = LoginRequestDto(
            email = email,
            password = pass,
            verification = captchaToken,
            fingerprint = Auth.deviceFingerprint,
            deviceModel = Auth.deviceModel,
            refreshToken = generatedRefreshToken,
        )

        val request = POST(
            "$configuredApiUrl/v3/auth/login",
            headers.withNativeAuthHeaders(),
            payload.toJsonRequestBody(),
        )

        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                handler.post {
                    Toast.makeText(context, "Erro de conexão ao entrar: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }

            override fun onResponse(call: Call, response: Response) {
                val (httpCode, isSuccessful, authRes) = response.use { res ->
                    val parsed = runCatching { res.body.string().parseAs<AuthResponseDto>() }.getOrNull()
                    Triple(res.code, res.isSuccessful, parsed)
                }
                handler.post {
                    val token = authRes?.resolvedToken
                    val succeeded = isSuccessful && (authRes?.status == true || authRes?.statusCode == 4) && authRes.resolvedBanned.not() && !token.isNullOrBlank()
                    if (succeeded && token != null) {
                        val name = authRes.resolvedUserName ?: "Usuário"
                        persistV3Session(
                            accessToken = token,
                            refreshToken = authRes.refreshToken?.takeIf(String::isNotBlank) ?: generatedRefreshToken,
                            expiresInSeconds = authRes.expiresIn,
                            userName = name,
                            sessionId = authRes.sessionId,
                        )
                        accountStatusPref?.summary = "Conectado como: $name"
                        Toast.makeText(context, "Login realizado com sucesso! Bem-vindo(a), $name", Toast.LENGTH_LONG).show()
                    } else {
                        val msg = resolveAuthErrorMessage(authRes, registering = false, httpCode = httpCode)
                        Toast.makeText(context, "Erro no login: $msg", Toast.LENGTH_LONG).show()
                    }
                }
            }
        })
    }

    private fun performRegister(
        username: String,
        email: String,
        pass: String,
        captchaToken: String,
        context: Context,
        accountStatusPref: EditTextPreference? = null,
    ) {
        val generatedRefreshToken = Auth.generateRefreshToken()
        val payload = RegisterRequestDto(
            username = username,
            email = email,
            password = pass,
            verification = captchaToken,
            fingerprint = Auth.deviceFingerprint,
            deviceModel = Auth.deviceModel,
            refreshToken = generatedRefreshToken,
        )

        val request = POST(
            "$configuredApiUrl/v3/auth/register",
            headers.withNativeAuthHeaders(),
            payload.toJsonRequestBody(),
        )

        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                handler.post {
                    Toast.makeText(context, "Erro de conexão ao cadastrar: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }

            override fun onResponse(call: Call, response: Response) {
                val (httpCode, isSuccessful, authRes) = response.use { res ->
                    val parsed = runCatching { res.body.string().parseAs<AuthResponseDto>() }.getOrNull()
                    Triple(res.code, res.isSuccessful, parsed)
                }
                handler.post {
                    val token = authRes?.resolvedToken
                    val succeeded = isSuccessful && (authRes?.status == true || authRes?.statusCode == 4) && authRes.resolvedBanned.not() && !token.isNullOrBlank()
                    if (succeeded && token != null) {
                        val name = authRes.resolvedUserName ?: username
                        persistV3Session(
                            accessToken = token,
                            refreshToken = authRes.refreshToken?.takeIf(String::isNotBlank) ?: generatedRefreshToken,
                            expiresInSeconds = authRes.expiresIn,
                            userName = name,
                            sessionId = authRes.sessionId,
                        )
                        accountStatusPref?.summary = "Conectado como: $name"
                        Toast.makeText(context, "Conta criada e conectada com sucesso!", Toast.LENGTH_LONG).show()
                    } else {
                        val msg = resolveAuthErrorMessage(authRes, registering = true, httpCode = httpCode)
                        Toast.makeText(context, "Erro no cadastro: $msg", Toast.LENGTH_LONG).show()
                    }
                }
            }
        })
    }

    private fun validateSavedSession(
        context: Context,
        accountStatusPref: EditTextPreference?,
    ) {
        val token = userToken ?: return
        Thread {
            val result = runCatching {
                refreshServerConfig()
                val payload = TokenLoginRequestDto(
                    token = token,
                    fingerprint = Auth.deviceFingerprint,
                )
                val request = POST(
                    "$configuredApiUrl/tokenlogin/",
                    headers.withNativeAuthHeaders(),
                    payload.toJsonRequestBody(),
                )

                client.newCall(request).execute().use { response ->
                    val sessionRejected = response.code == 401 || response.code == 403
                    val bodyStr = response.body.string()
                    val authRes = runCatching { bodyStr.parseAs<TokenLoginResponseDto>() }.getOrNull()
                    sessionRejected to authRes
                }
            }

            result.onSuccess { (sessionRejected, authRes) ->
                handler.post {
                    if (authRes?.statusCode == 4) {
                        markSessionValid(token)
                        val name = authRes.userName?.takeIf(String::isNotBlank) ?: userName ?: "Usuário"
                        preferences.edit().putString(PREF_USER_NAME, name).apply()
                        accountStatusPref?.summary = "Conectado como: $name"
                    } else if (sessionRejected || authRes?.statusCode == 1) {
                        clearSession()
                        accountStatusPref?.summary = "Sessão expirada — faça login novamente"
                    }
                }
            }
        }.start()
    }

    // ============================= Preferences ============================

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        preferencesReady
        val context = screen.context

        // 0. Qualidade preferida
        ListPreference(context).apply {
            key = PREF_QUALITY
            title = "Qualidade preferida"
            entries = PREF_QUALITY_ENTRIES
            entryValues = PREF_QUALITY_ENTRIES
            setDefaultValue(PREF_QUALITY_DEFAULT)
            summary = "%s"
            setOnPreferenceChangeListener { _, newValue ->
                val selected = newValue as String
                preferences.edit().putString(key, selected).apply()
                false
            }
        }.also(screen::addPreference)

        // 1. Status da Conta (Apenas leitura)
        val accountStatusPref = EditTextPreference(context).apply {
            key = PREF_ACCOUNT_STATUS
            title = "Status da Conta"
            summary = if (!userToken.isNullOrBlank()) {
                "Conectado como: ${userName ?: "Usuário"}"
            } else {
                "Não conectado — use a ação de login abaixo"
            }
            setEnabled(false)
        }
        screen.addPreference(accountStatusPref)

        // 2. Token de Acesso Manual (Opcional / Recuperação direta)
        val tokenPref = EditTextPreference(context).apply {
            key = PREF_TOKEN
            title = "Token de Autenticação (Manual)"
            summary = preferences.getString(PREF_TOKEN, "")?.takeIf { it.isNotBlank() }?.let { "${it.take(15)}..." } ?: "Toque para colar um token Bearer diretamente"
            setOnPreferenceChangeListener { _, newValue ->
                val token = (newValue as? String)?.trim()?.removePrefix("Bearer ")?.takeIf { it.isNotBlank() }
                validatedToken = null
                if (token != null) {
                    preferences.edit()
                        .putString(PREF_TOKEN, token)
                        .remove(PREF_REFRESH_TOKEN)
                        .remove(PREF_SESSION_ID)
                        .remove(PREF_TOKEN_EXPIRES_AT)
                        .remove(PREF_SESSION_VERSION)
                        .apply()
                    summary = "${token.take(15)}..."
                    validateSavedSession(context, accountStatusPref)
                } else {
                    clearSession()
                    summary = "Toque para colar um token Bearer diretamente"
                }
                false
            }
        }
        screen.addPreference(tokenPref)

        if (!userToken.isNullOrBlank() && preferences.getString(PREF_SESSION_VERSION, null) != SESSION_V3) {
            validateSavedSession(context, accountStatusPref)
        }

        // 3. Menu de Ações (Login / Cadastro / Logout)
        val actionPref = ListPreference(context).apply {
            key = PREF_AUTH_ACTION
            title = "Ação"
            summary = "Toque para escolher uma ação"
            entries = arrayOf("<Selecione uma Ação>", "Fazer Login", "Registrar nova Conta", "Sair da conta")
            entryValues = arrayOf("none", "login", "register", "logout")
            setDefaultValue("none")
            setOnPreferenceChangeListener { _, newValue ->
                when (newValue as? String) {
                    "login" -> {
                        Auth.showLoginInputDialog(context) { email, pass ->
                            prepareAuthentication(context) { requireCaptcha ->
                                if (requireCaptcha) {
                                    Auth.showCaptchaDialog(context, handler) { captchaToken ->
                                        performLogin(email, pass, captchaToken, context, accountStatusPref)
                                    }
                                } else {
                                    performLogin(email, pass, "", context, accountStatusPref)
                                }
                            }
                        }
                    }
                    "register" -> {
                        Auth.showRegisterInputDialog(context) { username, email, pass ->
                            prepareAuthentication(context) { requireCaptcha ->
                                if (requireCaptcha) {
                                    Auth.showCaptchaDialog(context, handler) { captchaToken ->
                                        performRegister(username, email, pass, captchaToken, context, accountStatusPref)
                                    }
                                } else {
                                    performRegister(username, email, pass, "", context, accountStatusPref)
                                }
                            }
                        }
                    }
                    "logout" -> {
                        clearSession()
                        accountStatusPref.summary = "Não conectado — use a ação de login abaixo"
                        Toast.makeText(context, "Desconectado com sucesso", Toast.LENGTH_SHORT).show()
                    }
                }
                false
            }
        }
        screen.addPreference(actionPref)
    }

    companion object {
        private const val LOGIN_REQUIRED_URL = "/login-required"
        private const val LOGIN_REQUIRED_TITLE = "🔐 Login necessário"
        private const val LOGIN_REQUIRED_DESCRIPTION = "Entre na sua conta Tomato pelas configurações da extensão para acessar o catálogo. Configurações → Ação → Fazer Login"
        private const val COMPATIBLE_APP_VERSION = "1.6.5"
        private const val EPISODE_PAGE_LIMIT = 100
        private const val MAX_EPISODE_OFFSET = 10_000
        private const val MAX_ENRICH_FEED = 12
        private const val MAX_ENRICH_CATALOG = 12
        private const val MAX_ENRICH_SEARCH = 8
        private const val CATALOG_PAGE_SIZE = 12
        private const val MAX_PREFETCH_ATTEMPTS = 4
        private val POPULAR_CATALOG_TAGS = listOf(
            "Ação",
            "Shounen",
            "Aventura",
            "Fantasia",
            "Comédia",
            "Drama",
            "Romance",
            "Sobrenatural",
            "Sci-Fi",
            "Slice Of Life",
            "Escolar",
            "Dublado",
            "Ecchi",
        )
        private val LATEST_CATALOG_TAGS = listOf(
            "Fantasia",
            "Comédia",
            "Ação",
            "Romance",
            "Drama",
            "Aventura",
            "Sobrenatural",
            "Shounen",
            "Sci-Fi",
            "Slice Of Life",
            "Escolar",
            "Dublado",
            "Ecchi",
        )
        private const val ENRICH_FEED_BUDGET_MS = 4_500L
        private const val ENRICH_CATALOG_BUDGET_MS = 8_000L
        private const val ENRICH_SEARCH_BUDGET_MS = 3_500L
        private const val SESSION_V3 = "v3"
        private const val PREF_SESSION_VERSION = "pref_session_version"
        private const val DETAILS_CACHE_TTL_MS = 30_000L
        private const val PREF_TOKEN = "pref_user_token"
        private const val PREF_REFRESH_TOKEN = "pref_refresh_token"
        private const val PREF_SESSION_ID = "pref_session_id"
        private const val PREF_TOKEN_EXPIRES_AT = "pref_token_expires_at_ms"
        private const val PREF_USER_NAME = "pref_user_name"
        private const val PREF_ACCOUNT_STATUS = "pref_account_status"
        private const val PREF_AUTH_ACTION = "pref_auth_action"
        private const val PREF_QUALITY = "preferred_quality"
        private const val PREF_QUALITY_DEFAULT = "1080p"
        private const val LEGACY_TOKEN = "tomato_official_session_token_v1"
        private const val SAVED_EMAIL = "pref_saved_email"
        private const val SAVED_PASSWORD = "pref_saved_password"
        private const val SAVED_USERNAME = "pref_saved_username"
        private val PREF_QUALITY_ENTRIES = arrayOf("1080p", "720p", "480p")
    }
}
