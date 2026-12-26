package eu.kanade.tachiyomi.animeextension.pt.anikatsu

import android.app.Application
import android.content.SharedPreferences
import androidx.preference.ListPreference
import androidx.preference.PreferenceScreen
import aniyomi.lib.playlistutils.PlaylistUtils
import aniyomi.lib.voeextractor.VoeExtractor
import eu.kanade.tachiyomi.animeextension.pt.anikatsu.extractors.ByseExtractor
import eu.kanade.tachiyomi.animesource.ConfigurableAnimeSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilter
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.ParsedAnimeHttpSource
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.util.asJsoup
import keiyoushi.annotation.Source
import keiyoushi.utils.bodyString
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.Response
import okio.ByteString.Companion.decodeBase64
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Locale

@Source
abstract class Anikatsu :
    ParsedAnimeHttpSource(),
    ConfigurableAnimeSource {

    override val supportsLatest = true

    override fun headersBuilder() = super.headersBuilder().add("Referer", baseUrl)

    private val preferences: SharedPreferences by lazy {
        Injekt.get<Application>().getSharedPreferences("source_$id", 0)
    }

    private val playlistUtils by lazy { PlaylistUtils(client, headers) }
    private val voeExtractor by lazy { VoeExtractor(client, headers) }
    private val byseExtractor by lazy { ByseExtractor(client, headers, baseUrl) }

    private var nonce: String? = null
    private val animeMap = mutableMapOf<String, AnimeMeta>()
    private var isMapLoaded = false

    // ============================== Popular ===============================
    override fun popularAnimeRequest(page: Int): Request {
        val url = if (page > 1) "$baseUrl/anime/page/$page/" else "$baseUrl/anime/"
        return GET(url, headers)
    }

    override fun popularAnimeSelector(): String = "div#archive-content article.item, div.items article.item.tvshows, div.items article.item.movies, div.items article.item"

    override fun popularAnimeFromElement(element: Element): SAnime {
        val anime = SAnime.create()
        val link = element.selectFirst("a[href*='/anime/'], a[href*='/filmes/'], a[href]")!!
        anime.setUrlWithoutDomain(link.attr("href"))
        val img = element.selectFirst("div.poster img, img")
        anime.title = img?.attr("alt")?.ifEmpty { element.selectFirst("div.data h3, h3")?.text() }?.trim().orEmpty()
        anime.thumbnail_url = img?.attr("abs:src")?.takeIf { it.isNotBlank() }
            ?: img?.attr("src")?.takeIf { it.isNotBlank() }
        return anime
    }

    override fun popularAnimeNextPageSelector(): String = "div.pagination a.arrow_pag i.fa-caret-right, div.resppages a span.fa-chevron-right, a.next.page-numbers"

    // =============================== Latest ===============================
    override fun latestUpdatesRequest(page: Int): Request {
        val url = if (page > 1) "$baseUrl/episodio/page/$page/" else "$baseUrl/episodio/"
        return GET(url, headers)
    }

    override fun latestUpdatesSelector(): String = "div.items article.item.episodes, div.items article.item.se.episodes, article.item.episodes"

    override fun latestUpdatesFromElement(element: Element): SAnime {
        val anime = SAnime.create()
        val epLink = element.selectFirst("a[href*='/episodio/'], a[href]")?.attr("href").orEmpty()
        val epSlug = epLink.removeSuffix("/").substringAfterLast("/")

        val serieName = element.selectFirst("span.serie")?.text()?.trim()
            ?: element.selectFirst("div.data h3")?.text()?.trim()
            ?: element.selectFirst("img")?.attr("alt")?.trim().orEmpty()

        val img = element.selectFirst("div.poster img, img")
        val cardThumbnail = img?.attr("abs:src")?.takeIf { it.isNotBlank() }
            ?: img?.attr("src")?.takeIf { it.isNotBlank() }

        val meta = findAnimeMeta(serieName, epSlug)

        if (meta != null) {
            anime.setUrlWithoutDomain(meta.url)
            anime.title = meta.title
            anime.thumbnail_url = meta.poster.takeIf { it.isNotBlank() } ?: cardThumbnail
        } else {
            if (epLink.isNotBlank()) {
                anime.setUrlWithoutDomain(epLink)
            } else {
                val animeSlug = extractEpisodeSlug(epSlug)
                anime.url = "/anime/$animeSlug/"
            }
            anime.title = cleanAnimeTitle(serieName)
            anime.thumbnail_url = cardThumbnail
        }

        return anime
    }

    override fun latestUpdatesNextPageSelector(): String = popularAnimeNextPageSelector()

    override fun latestUpdatesParse(response: Response): AnimesPage {
        val document = response.asJsoup()
        ensureAnimeMapLoaded(document)

        val elements = document.select(latestUpdatesSelector())
        val animeList = mutableListOf<SAnime>()
        val seenUrls = mutableSetOf<String>()

        for (element in elements) {
            val anime = latestUpdatesFromElement(element)
            if (anime.url.isNotBlank() && seenUrls.add(anime.url)) {
                animeList.add(anime)
            }
        }

        val hasNextPage = document.selectFirst(latestUpdatesNextPageSelector()) != null
        return AnimesPage(animeList, hasNextPage)
    }

    // =============================== Search ===============================
    override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request {
        val url = if (query.isNotBlank()) {
            buildSearchUrl(baseUrl, page, query)
        } else {
            val filter = filters.filterIsInstance<GenreFilter>().firstOrNull()
            val genrePath = filter?.selectedValue().orEmpty()
            if (genrePath.isNotBlank()) {
                if (page > 1) "$baseUrl/$genrePath/page/$page/" else "$baseUrl/$genrePath/"
            } else {
                if (page > 1) "$baseUrl/anime/page/$page/" else "$baseUrl/anime/"
            }
        }
        return GET(url, headers)
    }

    override fun searchAnimeSelector(): String = "div.search-page div.result-item article, div#archive-content article.item, div.items article.item"

    override fun searchAnimeFromElement(element: Element): SAnime {
        val anime = SAnime.create()
        val link = element.selectFirst("div.image a, div.poster a, a[href*='/anime/'], a[href*='/filmes/'], a[href]")!!
        anime.setUrlWithoutDomain(link.attr("href"))
        val img = element.selectFirst("img")
        val title = element.selectFirst("div.details div.title a, div.data h3, h3")?.text()?.trim()
            ?: img?.attr("alt")?.trim().orEmpty()
        anime.title = title
        anime.thumbnail_url = img?.attr("abs:src")?.takeIf { it.isNotBlank() }
            ?: img?.attr("src")?.takeIf { it.isNotBlank() }
        return anime
    }

    override fun searchAnimeNextPageSelector(): String = popularAnimeNextPageSelector()

    // =========================== Anime Details ============================
    override fun animeDetailsParse(document: Document): SAnime {
        val doc = getRealAnimeDoc(document)
        val anime = SAnime.create()
        anime.setUrlWithoutDomain(doc.location())

        val sheader = doc.selectFirst("div.sheader")
        val title = sheader?.selectFirst("div.data h1")?.text()?.trim()
            ?: doc.selectFirst("h1")?.text()?.trim().orEmpty()
        anime.title = title

        val posterImg = sheader?.selectFirst("div.poster img")
            ?: doc.selectFirst("div.poster img, img[itemprop='image']")
        anime.thumbnail_url = posterImg?.attr("abs:src")?.takeIf { it.isNotBlank() }
            ?: posterImg?.attr("src")?.takeIf { it.isNotBlank() }

        val genres = sheader?.select("div.sgeneros a")?.map { it.text().trim() }
            ?: doc.select("div.sgeneros a, a[href*='/genero/']").map { it.text().trim() }
        if (genres.isNotEmpty()) {
            anime.genre = genres.distinct().joinToString(", ")
        }

        val synopsis = doc.selectFirst("div#info div.wp-content, div.wp-content")?.text()?.trim()

        val customFields = doc.select("div.custom_fields")
        val metaList = mutableListOf<String>()

        for (field in customFields) {
            val key = field.selectFirst("b.variante")?.text()?.trim()?.lowercase().orEmpty()
            val value = field.selectFirst("span.valor")?.text()?.trim().orEmpty()
            if (value.isBlank()) continue

            when {
                "original" in key -> metaList.add("Título original: $value")
                "tmdb" in key || "rating" in key -> metaList.add("★ TMDb: $value")
                "first" in key || "air date" in key -> metaList.add("Lançamento: $value")
                "duration" in key || "duração" in key -> metaList.add("Duração: $value")
                "temporadas" in key -> metaList.add("Temporadas: $value")
                "episódios" in key || "episodios" in key -> metaList.add("Episódios: $value")
            }
        }

        val descriptionParts = mutableListOf<String>()
        if (!synopsis.isNullOrBlank()) {
            descriptionParts.add(synopsis)
        }
        if (metaList.isNotEmpty()) {
            descriptionParts.add(metaList.joinToString(" • "))
        }

        anime.description = descriptionParts.joinToString("\n\n")
        anime.status = SAnime.UNKNOWN

        return anime
    }

    // ============================== Episodes ==============================
    override fun episodeListSelector(): String = "div#seasons div.se-c"

    override fun episodeListParse(response: Response): List<SEpisode> {
        val doc = getRealAnimeDoc(response.asJsoup())
        val seasons = doc.select(episodeListSelector())

        if (seasons.isEmpty()) {
            val directEpisodes = doc.select("ul.episodios > li")
            if (directEpisodes.isNotEmpty()) {
                return directEpisodes.mapIndexed { index, el ->
                    val ep = SEpisode.create()
                    val link = el.selectFirst("div.episodiotitle a[href]") ?: el.selectFirst("a[href]")!!
                    ep.setUrlWithoutDomain(link.attr("href"))
                    val epTitle = link.ownText().trim().ifEmpty { link.text().trim() }
                    val epNumText = el.selectFirst("div.numerando")?.text()?.trim()
                    ep.name = if (!epNumText.isNullOrBlank()) "$epNumText - $epTitle" else epTitle
                    ep.episode_number = epNumText?.substringAfterLast("-")?.trim()?.toFloatOrNull() ?: (index + 1).toFloat()
                    ep.date_upload = parseEpisodeDate(el.selectFirst("span.date")?.text())
                    ep
                }.reversed()
            }

            val ep = SEpisode.create()
            ep.setUrlWithoutDomain(doc.location())
            ep.name = "Filme"
            ep.episode_number = 1F
            return listOf(ep)
        }

        val episodeList = mutableListOf<SEpisode>()

        for (season in seasons) {
            val seasonTitle = season.selectFirst("div.se-q span.title")?.text()?.trim()
                ?: season.selectFirst("span.se-t")?.text()?.trim()
                ?: "Temporada"
            val seasonClean = seasonTitle.substringBefore("Oct.").substringBefore("Jan.").substringBefore("Feb.")
                .substringBefore("Mar.").substringBefore("Apr.").substringBefore("May.").substringBefore("Jun.")
                .substringBefore("Jul.").substringBefore("Aug.").substringBefore("Sep.").substringBefore("Nov.")
                .substringBefore("Dec.").trim()

            val eps = season.select("ul.episodios > li")
            for ((index, el) in eps.withIndex()) {
                val ep = SEpisode.create()
                val link = el.selectFirst("div.episodiotitle a[href*='/episodio/']")
                    ?: el.selectFirst("div.episodiotitle a[href]")
                    ?: el.selectFirst("a[href]")
                    ?: continue

                val href = link.attr("href")
                if (!href.startsWith("http://") && !href.startsWith("https://") && !href.startsWith("/")) {
                    continue
                }
                ep.setUrlWithoutDomain(href)

                val epTitle = link.ownText().trim().ifEmpty { link.text().trim() }
                val numText = el.selectFirst("div.numerando")?.text()?.trim().orEmpty()

                ep.name = buildString {
                    if (seasonClean.isNotBlank()) {
                        append(seasonClean)
                        append(" - ")
                    }
                    if (numText.isNotBlank()) {
                        append("Ep. ")
                        append(numText.substringAfterLast("-").trim())
                        if (epTitle.isNotBlank() && !epTitle.startsWith("Episódio", ignoreCase = true)) {
                            append(" - ")
                            append(epTitle)
                        }
                    } else {
                        append(epTitle)
                    }
                }

                ep.episode_number = numText.substringAfterLast("-").trim().toFloatOrNull() ?: (index + 1).toFloat()
                ep.date_upload = parseEpisodeDate(el.selectFirst("span.date")?.text())
                episodeList.add(ep)
            }
        }

        return episodeList.reversed()
    }

    override fun episodeFromElement(element: Element): SEpisode = throw UnsupportedOperationException()

    // ============================ Video Links =============================
    override suspend fun getHosterList(episode: SEpisode): List<Hoster> {
        val episodeUrl = if (episode.url.startsWith("http")) episode.url else baseUrl + episode.url
        val doc = client.newCall(GET(episodeUrl, headers)).awaitSuccess().asJsoup()

        val playerOptions = doc.select("ul#playeroptionsul li.dooplay_player_option, li.dooplay_player_option")
        return playerOptions.mapNotNull { option ->
            val postId = option.attr("data-post")
            val nume = option.attr("data-nume")
            val type = option.attr("data-type")
            val optionTitle = option.selectFirst("span.title")?.text()?.trim().orEmpty()
            if (postId.isBlank() || nume.isBlank() || type.isBlank()) return@mapNotNull null

            val payload = JSON.encodeToString(PlayerHosterData(postId, nume, type, optionTitle, episodeUrl))
            Hoster(
                hosterUrl = "$episodeUrl#$nume",
                hosterName = optionTitle.ifBlank { "Player $nume" },
                internalData = payload,
            )
        }
    }

    override suspend fun getVideoList(hoster: Hoster): List<Video> {
        val data = runCatching { JSON.decodeFromString<PlayerHosterData>(hoster.internalData) }.getOrNull()
            ?: return emptyList()

        val formBody = FormBody.Builder()
            .add("action", "doo_player_ajax")
            .add("post", data.post)
            .add("nume", data.nume)
            .add("type", data.type)
            .build()

        val ajaxHeaders = headers.newBuilder()
            .set("Referer", data.episodeUrl)
            .set("X-Requested-With", "XMLHttpRequest")
            .build()

        val ajaxReq = Request.Builder()
            .url("$baseUrl/wp-admin/admin-ajax.php")
            .post(formBody)
            .headers(ajaxHeaders)
            .build()

        val response = runCatching { client.newCall(ajaxReq).execute() }.getOrNull() ?: return emptyList()
        val body = response.bodyString()
        val playerDto = runCatching { JSON.decodeFromString<DooPlayerDto>(body) }.getOrNull() ?: return emptyList()
        val embedUrl = playerDto.embedUrl.orEmpty()

        if (embedUrl.isBlank() || embedUrl.contains("Erro no upload", ignoreCase = true)) {
            return emptyList()
        }

        return extractVideosFromEmbed(embedUrl, data.title, data.episodeUrl).sortVideos()
    }

    private suspend fun extractVideosFromEmbed(embedUrl: String, serverName: String, episodeUrl: String): List<Video> {
        val fullUrl = if (embedUrl.startsWith("//")) "https:$embedUrl" else embedUrl
        val namePrefix = if (serverName.isNotBlank()) serverName else "Player"

        return when {
            "/jwplayer/" in fullUrl || ("jwplayer" in fullUrl && "play=" in fullUrl) -> {
                extractJwPlayerVideos(fullUrl, namePrefix)
            }
            "voe.sx" in fullUrl || "voe-network" in fullUrl || ("/e/" in fullUrl && ("voe" in fullUrl || "delivery" in fullUrl)) -> {
                voeExtractor.videosFromUrl(fullUrl, "$namePrefix - VOE")
            }
            "byse" in fullUrl || "bysezejataos.com" in fullUrl -> {
                byseExtractor.videosFromUrl(fullUrl)
            }
            else -> emptyList()
        }
    }

    private fun extractJwPlayerVideos(jwPlayerUrl: String, namePrefix: String): List<Video> {
        val rawMediaUrl = decodeJwPlayerPlayUrl(jwPlayerUrl)
            ?: runCatching {
                val html = client.newCall(GET(jwPlayerUrl, headers)).execute().bodyString()
                decodeJwPlayerHtmlPayload(html)
            }.getOrNull()
            ?: return emptyList()

        val mediaUrl = normalizeSavedlyUrl(rawMediaUrl)
        val videoHeaders = headers.newBuilder()
            .set("Referer", "$baseUrl/")
            .build()

        val headReq = Request.Builder()
            .url(mediaUrl)
            .head()
            .headers(videoHeaders)
            .build()
        val isReachable = runCatching {
            client.newCall(headReq).execute().use { it.isSuccessful || it.code == 405 }
        }.getOrDefault(false)
        if (!isReachable) return emptyList()

        if (mediaUrl.contains(".m3u8", ignoreCase = true)) {
            return playlistUtils.extractFromHls(
                mediaUrl,
                referer = "$baseUrl/",
                videoNameGen = { "$namePrefix - $it" },
            )
        }

        return listOf(
            Video(
                videoUrl = mediaUrl,
                videoTitle = "$namePrefix - MP4",
                headers = videoHeaders,
            ),
        )
    }

    override fun hosterListParse(response: Response): List<Hoster> = throw UnsupportedOperationException()

    override fun seasonListSelector(): String = throw UnsupportedOperationException()

    override fun seasonFromElement(element: Element): SAnime = throw UnsupportedOperationException()

    override fun List<Video>.sortVideos(): List<Video> {
        val quality = preferences.getString(PREF_QUALITY_KEY, PREF_QUALITY_DEFAULT)!!
        return sortedWith(
            compareByDescending { it.videoTitle.contains(quality) },
        )
    }

    // ============================== Settings ==============================
    @Suppress("UNCHECKED_CAST")
    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        val videoQualityPref = ListPreference(screen.context).apply {
            key = PREF_QUALITY_KEY
            title = "Qualidade padrão"
            entries = arrayOf("1080p", "720p", "480p", "360p")
            entryValues = arrayOf("1080p", "720p", "480p", "360p")
            setDefaultValue(PREF_QUALITY_DEFAULT)
            summary = "%s"

            setOnPreferenceChangeListener { _, newValue ->
                val selected = newValue as String
                val index = findIndexOfValue(selected)
                val entry = entryValues[index] as String
                preferences.edit().putString(key, entry).commit()
            }
        }
        screen.addPreference(videoQualityPref)
    }

    // ============================== Filters ===============================
    override fun getFilterList(): AnimeFilterList = AnimeFilterList(
        AnimeFilter.Header("Filtro por Gênero (ignorado na busca por texto)"),
        GenreFilter(),
    )

    private class GenreFilter :
        UriSelectFilter(
            "Gênero",
            arrayOf(
                Pair("Todos", ""),
                Pair("Ação", "genero/acao"),
                Pair("Aventura", "genero/aventura"),
                Pair("Comédia", "genero/comedia"),
                Pair("Drama", "genero/drama"),
                Pair("Fantasia", "genero/fantasia"),
                Pair("Ficção científica", "genero/ficcao-cientifica"),
                Pair("Mistério", "genero/misterio"),
                Pair("Romance", "genero/romance"),
                Pair("Sobrenatural", "genero/sobrenatural"),
                Pair("Terror", "genero/terror"),
            ),
        )

    private open class UriSelectFilter(
        displayName: String,
        private val vals: Array<Pair<String, String>>,
    ) : AnimeFilter.Select<String>(displayName, vals.map { it.first }.toTypedArray()) {
        fun selectedValue(): String = vals[state].second
    }

    // ============================= Utilities ==============================
    private fun ensureAnimeMapLoaded(document: Document) {
        val scriptNonce = document.select("script:containsData(dtGonza)").firstOrNull()?.data()
            ?.let { NONCE_REGEX.find(it)?.groupValues?.get(1) }
        if (!scriptNonce.isNullOrBlank()) {
            nonce = scriptNonce
        }

        if (isMapLoaded && animeMap.isNotEmpty()) return

        var page = 1
        var totalPages = 1
        while (page <= totalPages && page <= MAX_CATALOG_PAGES) {
            val catalogUrl = "$baseUrl/wp-json/wp/v2/tvshows?per_page=100&page=$page&_fields=slug,link,title"
            val entries = runCatching {
                client.newCall(GET(catalogUrl, headers)).execute().use { response ->
                    if (!response.isSuccessful) return@use emptyList()
                    if (page == 1) {
                        totalPages = response.header("X-WP-TotalPages")?.toIntOrNull()
                            ?.coerceAtLeast(1) ?: 1
                    }
                    parseWpCatalogJson(response.body.string())
                }
            }.getOrDefault(emptyList())

            if (entries.isEmpty()) break
            for (entry in entries) {
                animeMap[entry.slug] = entry
            }
            page++
        }

        isMapLoaded = true
    }

    private fun fetchNonce(): String? = runCatching {
        val html = client.newCall(GET(baseUrl, headers)).execute().bodyString()
        NONCE_REGEX.find(html)?.groupValues?.get(1)
    }.getOrNull()

    private fun findAnimeMeta(serieName: String, epSlug: String): AnimeMeta? {
        matchAnimeMeta(animeMap, serieName, epSlug)?.let { return it }

        val firstWord = cleanAnimeTitle(serieName)
            .split(" ", "-", "_", "–")
            .firstOrNull { it.length > 2 }
        if (firstWord.isNullOrBlank()) return null

        val currentNonce = nonce ?: fetchNonce()?.also { nonce = it } ?: return null
        val searchUrl = "$baseUrl/wp-json/dooplay/search/".toHttpUrl().newBuilder()
            .addQueryParameter("keyword", firstWord)
            .addQueryParameter("nonce", currentNonce)
            .build()
            .toString()

        return runCatching {
            val res = client.newCall(GET(searchUrl, headers)).execute().bodyString()
            val jsonObject = JSON.decodeFromString<JsonObject>(res)
            val firstItem = jsonObject.values.firstOrNull()?.jsonObject ?: return@runCatching null
            val dto = JSON.decodeFromJsonElement<GlossaryItemDto>(firstItem)
            if (dto.url.isNullOrBlank() || dto.title.isNullOrBlank()) return@runCatching null
            val slug = dto.url.removeSuffix("/").substringAfterLast("/")
            val meta = AnimeMeta(
                slug = slug,
                url = dto.url,
                title = Parser.unescapeEntities(dto.title.trim(), false),
                poster = dto.img.orEmpty().trim(),
            )
            animeMap[slug] = meta
            meta
        }.getOrNull()
    }

    private fun getRealAnimeDoc(document: Document): Document {
        val menu = document.selectFirst("div.pag_episodes div.item a[href*='/anime/']")
        return if (menu != null) {
            val originalUrl = menu.attr("href")
            if (originalUrl.startsWith("http://") || originalUrl.startsWith("https://")) {
                runCatching { client.newCall(GET(originalUrl, headers)).execute().asJsoup() }.getOrNull() ?: document
            } else {
                document
            }
        } else {
            document
        }
    }

    private fun parseEpisodeDate(dateStr: String?): Long {
        if (dateStr.isNullOrBlank()) return 0L
        return runCatching {
            DATE_FORMAT.parse(dateStr.trim())?.time ?: 0L
        }.getOrDefault(0L)
    }

    internal data class AnimeMeta(
        val slug: String,
        val url: String,
        val title: String,
        val poster: String,
    )

    @Serializable
    private data class WpRenderedTitle(
        val rendered: String = "",
    )

    @Serializable
    private data class WpCatalogItemDto(
        val slug: String = "",
        val link: String = "",
        val title: WpRenderedTitle = WpRenderedTitle(),
    )

    @Serializable
    private data class GlossaryItemDto(
        val title: String? = null,
        val url: String? = null,
        val img: String? = null,
    )

    @Serializable
    private data class JwPlayerPayloadDto(
        val file: String? = null,
    )

    @Serializable
    private data class PlayerHosterData(
        val post: String,
        val nume: String,
        val type: String,
        val title: String,
        val episodeUrl: String,
    )

    @Serializable
    private data class DooPlayerDto(
        val embed_url: String? = null,
        val type: String? = null,
    ) {
        val embedUrl: String? get() = embed_url
    }

    companion object {
        private const val PREF_QUALITY_KEY = "preferred_quality"
        private const val PREF_QUALITY_DEFAULT = "1080p"
        private const val MAX_CATALOG_PAGES = 10
        private val DATE_FORMAT by lazy { SimpleDateFormat("MMM. dd, yyyy", Locale.ENGLISH) }
        private val NONCE_REGEX by lazy { Regex("\"nonce\"\\s*:\\s*\"([^\"]+)\"") }
        private val JWPLAYER_PAYLOAD_REGEX by lazy { Regex("""\}\)\s*\(\s*["']([^"']+)["']\s*,\s*["']([^"']+)["']\s*\)\s*;""") }
        private val COMBINING_MARKS_REGEX by lazy { Regex("\\p{InCombiningDiacriticalMarks}+") }
        private val NON_ALNUM_REGEX by lazy { Regex("[^a-z0-9]") }
        private val EPISODE_SLUG_REGEXES by lazy {
            listOf(
                Regex("-s\\d+-episodio-\\d+.*$", RegexOption.IGNORE_CASE),
                Regex("-episodio-\\d+.*$", RegexOption.IGNORE_CASE),
                Regex("-\\d+x\\d+.*$", RegexOption.IGNORE_CASE),
            )
        }
        private val SEASON_SLUG_REGEX by lazy { Regex("-s\\d+$", RegexOption.IGNORE_CASE) }
        private val TITLE_EPISODE_REGEXES by lazy {
            listOf(
                Regex("\\s*[-–—_]+\\s*Epis[óo]dio\\s*\\d+.*$", RegexOption.IGNORE_CASE),
                Regex("\\s*[-–—_]+\\s*Ep\\.?\\s*\\d+.*$", RegexOption.IGNORE_CASE),
                Regex("\\s*[-–—_]+\\s*S\\d+.*$", RegexOption.IGNORE_CASE),
            )
        }
        private val TITLE_SEASON_REGEX by lazy { Regex("\\s+S\\d+\\s*$", RegexOption.IGNORE_CASE) }
        private val JSON = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

        internal fun buildSearchUrl(baseUrl: String, page: Int, query: String): String {
            val base = if (page > 1) "$baseUrl/page/$page/" else "$baseUrl/"
            return base.toHttpUrl().newBuilder()
                .addQueryParameter("s", query)
                .build()
                .toString()
        }

        internal fun extractEpisodeSlug(epSlug: String): String = EPISODE_SLUG_REGEXES.fold(epSlug) { acc, regex ->
            acc.replace(regex, "")
        }

        internal fun cleanAnimeTitle(title: String): String {
            val unescaped = Parser.unescapeEntities(title, false).trim()
            return TITLE_EPISODE_REGEXES.fold(unescaped) { acc, regex ->
                acc.replace(regex, "")
            }.trim()
        }

        internal fun normalizeKey(value: String): String {
            val unescaped = Parser.unescapeEntities(value, false)
            val decomposed = Normalizer.normalize(unescaped, Normalizer.Form.NFD)
                .replace(COMBINING_MARKS_REGEX, "")
            return decomposed.lowercase(Locale.ROOT).replace(NON_ALNUM_REGEX, "")
        }

        internal fun parseWpCatalogJson(jsonBody: String): List<AnimeMeta> {
            val items = runCatching { JSON.decodeFromString<List<WpCatalogItemDto>>(jsonBody) }
                .getOrDefault(emptyList())
            return items.mapNotNull { dto ->
                val url = dto.link.trim()
                val title = Parser.unescapeEntities(dto.title.rendered, false).trim()
                if (url.isBlank() || title.isBlank()) return@mapNotNull null
                val slug = dto.slug.ifBlank { url.removeSuffix("/").substringAfterLast("/") }
                AnimeMeta(slug = slug, url = url, title = title, poster = "")
            }
        }

        internal fun matchAnimeMeta(
            catalog: Map<String, AnimeMeta>,
            serieName: String,
            epSlug: String,
        ): AnimeMeta? {
            if (catalog.isEmpty()) return null

            val derivedSlug = extractEpisodeSlug(epSlug)
            val baseSlug = derivedSlug.replace(SEASON_SLUG_REGEX, "")
            catalog[derivedSlug]?.let { return it }
            catalog[baseSlug]?.let { return it }

            val cleanedTitle = cleanAnimeTitle(serieName)
            val baseTitle = cleanedTitle.replace(TITLE_SEASON_REGEX, "").trim()
            val normClean = normalizeKey(cleanedTitle)
            val normBase = normalizeKey(baseTitle)

            for ((_, meta) in catalog) {
                val normTitle = normalizeKey(meta.title)
                if (normTitle.isBlank()) continue
                if (normClean.isNotBlank() && normTitle == normClean) return meta
                if (normBase.isNotBlank() && normTitle == normBase) return meta
            }

            if (normBase.length >= 4) {
                return catalog.values
                    .mapNotNull { meta ->
                        val normTitle = normalizeKey(meta.title)
                        if (normTitle.length >= 4 && (normBase in normTitle || normTitle in normBase)) {
                            meta to normTitle.length
                        } else {
                            null
                        }
                    }
                    .maxByOrNull { it.second }
                    ?.first
            }

            return null
        }

        internal fun decodeBase64Flexible(input: String): ByteArray? {
            val cleaned = input
                .trim()
                .replace('-', '+')
                .replace('_', '/')
            val padded = when (cleaned.length % 4) {
                2 -> "$cleaned=="
                3 -> "$cleaned="
                else -> cleaned
            }
            return padded.decodeBase64()?.toByteArray()
        }

        internal fun decodeJwPlayerPlayUrl(jwPlayerUrl: String): String? {
            val playParam = jwPlayerUrl.toHttpUrlOrNull()?.queryParameter("play") ?: return null
            val decodedBytes = decodeBase64Flexible(playParam) ?: return null
            val decodedQuery = String(decodedBytes, Charsets.UTF_8)
            val source = "https://localhost/?$decodedQuery".toHttpUrlOrNull()?.queryParameter("source")
                ?.trim()
                ?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
            return source
        }

        internal fun decodeJwPlayerHtmlPayload(html: String): String? {
            val match = JWPLAYER_PAYLOAD_REGEX.find(html) ?: return null
            val payloadBytes = decodeBase64Flexible(match.groupValues[1]) ?: return null
            val keyBytes = match.groupValues[2].toByteArray(Charsets.UTF_8)
            if (keyBytes.isEmpty()) return null
            val xored = ByteArray(payloadBytes.size) { index ->
                (payloadBytes[index].toInt() xor keyBytes[index % keyBytes.size].toInt()).toByte()
            }
            val jsonString = String(xored, Charsets.UTF_8)
            val dto = runCatching { JSON.decodeFromString<JwPlayerPayloadDto>(jsonString) }.getOrNull()
                ?: return null
            return dto.file?.trim()?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        }

        internal fun normalizeSavedlyUrl(rawUrl: String): String {
            val trimmed = rawUrl.trim()
            if (trimmed.contains(".mp4", ignoreCase = true) || trimmed.contains(".m3u8", ignoreCase = true)) {
                return trimmed
            }
            return if (trimmed.contains("?")) "$trimmed&.mp4" else "$trimmed?.mp4"
        }
    }
}
