package eu.kanade.tachiyomi.animeextension.all.tubepussy

import eu.kanade.tachiyomi.animesource.model.AnimeFilter
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.Hoster.Companion.toHosterList
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import keiyoushi.annotation.Source
import keiyoushi.network.get
import keiyoushi.network.rateLimit
import keiyoushi.source.AniSource
import keiyoushi.source.model.SAnimeUpdate
import keiyoushi.utils.firstInstanceOrNull
import keiyoushi.utils.useAsJsoup
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds

@Source
abstract class TubePussy : AniSource() {

    override val supportsLatest = true

    override fun headersBuilder(): Headers.Builder = super.headersBuilder()
        .set("Referer", "$baseUrl/")
        .set("Origin", baseUrl)

    override fun OkHttpClient.Builder.configureClient(): OkHttpClient.Builder = this
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .rateLimit(permits = 2, period = 1.seconds) {
            (it.host == "tubepussy.org" || it.host == "www.tubepussy.org") &&
                !it.encodedPath.startsWith("/contents/") &&
                !it.encodedPath.startsWith("/get_file/")
        }

    // ============================== Popular ===============================
    override suspend fun getPopularAnime(page: Int): AnimesPage = fetchListingPage(buildSectionUrl(baseUrl, SECTION_POPULAR, page))

    // =============================== Latest ===============================
    override suspend fun getLatestUpdates(page: Int): AnimesPage = fetchListingPage(buildSectionUrl(baseUrl, SECTION_LATEST, page))

    // =============================== Search ===============================
    override suspend fun getSearchAnime(page: Int, query: String, filters: AnimeFilterList): AnimesPage {
        val trimmedQuery = query.trim()
        val section = filters.firstInstanceOrNull<SortFilter>()?.selectedValue() ?: SECTION_POPULAR
        val url = if (trimmedQuery.isNotEmpty()) {
            buildSearchUrl(baseUrl, trimmedQuery, page)
        } else {
            buildSectionUrl(baseUrl, section, page)
        }
        return fetchListingPage(url)
    }

    private suspend fun fetchListingPage(url: HttpUrl): AnimesPage {
        val response = client.get(url, ensureSuccess = false)
        return response.use {
            when {
                it.code == 404 -> AnimesPage(emptyList(), false)
                !it.isSuccessful -> throw IOException("HTTP ${it.code}")
                else -> parseListingPage(it.useAsJsoup(), baseUrl)
            }
        }
    }

    // ============================== Filters ===============================
    override fun getFilterList(): AnimeFilterList = AnimeFilterList(
        SortFilter(),
    )

    internal class SortFilter :
        AnimeFilter.Select<String>(
            name = "Sort",
            values = SORT_OPTIONS.map { it.first }.toTypedArray(),
        ) {
        fun selectedValue(): String = SORT_OPTIONS.getOrElse(state) { SORT_OPTIONS.first() }.second
    }

    // ========================== Details & Episodes ========================
    override suspend fun fetchAnimeUpdate(
        anime: SAnime,
        episodes: List<SEpisode>,
        fetchDetails: Boolean,
        fetchEpisodes: Boolean,
    ): SAnimeUpdate {
        val itemKey = toRelativePath(anime.url, baseUrl) ?: anime.url.substringBefore("#")
        val cached = getOrFetchDetail(itemKey, anime)
        val updatedAnime = if (fetchDetails) {
            SAnime.create().apply {
                url = cached.details.url
                title = cached.details.title
                thumbnail_url = cached.details.thumbnailUrl
                genre = cached.details.genre
                description = cached.details.description
                status = SAnime.COMPLETED
            }
        } else {
            anime
        }
        val updatedEpisodes = if (fetchEpisodes) {
            if (cached.streams.isEmpty()) {
                emptyList()
            } else {
                listOf(
                    SEpisode.create().apply {
                        url = itemKey
                        name = "Video"
                        episode_number = 1f
                    },
                )
            }
        } else {
            episodes
        }
        return SAnimeUpdate(
            anime = updatedAnime,
            episodes = updatedEpisodes,
        )
    }

    // ============================== Videos ================================
    override suspend fun fetchHosterList(episode: SEpisode): List<Hoster> {
        val itemKey = toRelativePath(episode.url, baseUrl) ?: episode.url.substringBefore("#")
        val cached = getOrFetchDetail(itemKey, fallbackAnime = null)
        val reqHeaders = headersBuilder().build()
        val videos = cached.streams.map { stream ->
            val resolvedUrl = resolveStreamRedirect(stream.url, reqHeaders)
            val streamHeaders = if (resolvedUrl.contains("tubepussy.org")) {
                reqHeaders
            } else {
                Headers.Builder().add("Referer", "$baseUrl/").build()
            }
            Video(
                videoUrl = resolvedUrl,
                videoTitle = stream.label,
                headers = streamHeaders,
            )
        }
        return videos.toHosterList()
    }

    private fun resolveStreamRedirect(streamUrl: String, reqHeaders: Headers): String {
        if (!streamUrl.contains("/get_file/")) return streamUrl
        val noRedirectClient = client.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        return runCatching {
            val request = Request.Builder()
                .url(streamUrl)
                .headers(reqHeaders)
                .head()
                .build()
            noRedirectClient.newCall(request).execute().use { response ->
                val location = response.header("Location")
                if (response.code in 300..399 && !location.isNullOrBlank()) {
                    normalizeMediaUrl(location, baseUrl) ?: streamUrl
                } else {
                    streamUrl
                }
            }
        }.getOrDefault(streamUrl)
    }

    private suspend fun getOrFetchDetail(itemKey: String, fallbackAnime: SAnime?): CachedDetail {
        detailCache.get(itemKey)?.let { return it }
        val detailUrl = "${baseUrl.trimEnd('/')}$itemKey"
        val document = client.get(detailUrl).useAsJsoup()
        val parsed = parseDetail(
            document = document,
            fallbackUrl = fallbackAnime?.url ?: itemKey,
            fallbackTitle = fallbackAnime?.title.orEmpty(),
            fallbackThumbnailUrl = fallbackAnime?.thumbnail_url,
            baseUrl = baseUrl,
        )
        detailCache.put(itemKey, parsed)
        return parsed
    }

    private val detailCache = DetailCache(maxEntries = 24, ttlMs = 5 * 60 * 1000L)

    internal class DetailCache(
        private val maxEntries: Int,
        private val ttlMs: Long,
        private val clockMs: () -> Long = System::currentTimeMillis,
    ) {
        private data class Entry(val value: CachedDetail, val createdAtMs: Long)

        private val map = object : LinkedHashMap<String, Entry>(maxEntries, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean = size > maxEntries
        }

        @Synchronized
        fun get(key: String): CachedDetail? {
            val entry = map[key] ?: return null
            if (clockMs() - entry.createdAtMs > ttlMs) {
                map.remove(key)
                return null
            }
            return entry.value
        }

        @Synchronized
        fun put(key: String, value: CachedDetail) {
            map[key] = Entry(value, clockMs())
        }
    }

    internal data class CachedDetail(
        val details: ParsedDetails,
        val streams: List<ParsedStream>,
    )

    internal data class ParsedCard(
        val url: String,
        val title: String,
        val thumbnailUrl: String?,
    )

    internal data class ParsedListingPage(
        val items: List<ParsedCard>,
        val hasNextPage: Boolean,
    )

    internal data class ParsedDetails(
        val url: String,
        val title: String,
        val thumbnailUrl: String?,
        val genre: String?,
        val description: String,
    )

    internal data class ParsedStream(
        val url: String,
        val label: String,
        val resolution: Int,
    )

    internal companion object {
        internal const val SECTION_POPULAR = "most-popular"
        internal const val SECTION_LATEST = "latest-updates"
        internal const val SECTION_TOP_RATED = "top-rated"

        private val SORT_OPTIONS = listOf(
            "Most Popular" to SECTION_POPULAR,
            "Latest" to SECTION_LATEST,
            "Top Rated" to SECTION_TOP_RATED,
        )

        // Restrict strictly to primary list containers so empty search never pulls recommended videos
        private const val PRIMARY_LIST_SELECTOR =
            "#list_videos_videos_list_search_result_items, #list_videos_latest_videos_list_items, #list_videos_common_videos_list_items"
        private const val CARD_SELECTOR = "div.item"
        private const val NEXT_PAGE_SELECTOR = "div.pagination a.next[href], ul.pagination a[rel=next], link[rel=next][href]"

        private val FLASHVAR_REGEX = Regex(
            """(video_url|video_alt_url\d*|video_url_text|video_alt_url\d*_text|preview_url)\s*:\s*'([^']*)'""",
        )
        private val RESOLUTION_REGEX = Regex("""(?:v|_)?(\d{3,4})(?:p)?(?:\.mp4|/|$)""", RegexOption.IGNORE_CASE)
        private val SCREENSHOT_PRESET_REGEX = Regex("""(/contents/videos_screenshots/\d+/\d+/)\d+x\d+/\d+\.jpg(?:\?.*)?$""", RegexOption.IGNORE_CASE)

        internal fun buildSectionUrl(baseUrl: String, section: String, page: Int): HttpUrl {
            val safePage = page.coerceAtLeast(1)
            return baseUrl.trimEnd('/').toHttpUrl().newBuilder()
                .addPathSegment(section)
                .apply {
                    if (safePage > 1) addPathSegment(safePage.toString())
                }
                .addPathSegment("")
                .build()
        }

        internal fun buildSearchUrl(baseUrl: String, query: String, page: Int): HttpUrl {
            val safePage = page.coerceAtLeast(1)
            return baseUrl.trimEnd('/').toHttpUrl().newBuilder()
                .addPathSegment("search")
                .addPathSegment(query.trim())
                .apply {
                    if (safePage > 1) addPathSegment(safePage.toString())
                }
                .addPathSegment("")
                .build()
        }

        internal fun parseListingData(document: Document, baseUrl: String): ParsedListingPage {
            val container = document.selectFirst(PRIMARY_LIST_SELECTOR)
                ?: return ParsedListingPage(emptyList(), false)
            if (container.selectFirst(".empty-content") != null) {
                return ParsedListingPage(emptyList(), false)
            }

            val seenUrls = HashSet<String>()
            val items = container.select(CARD_SELECTOR).mapNotNull { element ->
                val link = element.selectFirst("a[href]") ?: return@mapNotNull null
                val relativeUrl = toRelativePath(link.attr("href"), baseUrl) ?: return@mapNotNull null
                if (relativeUrl == "/" || relativeUrl.startsWith("/login") || relativeUrl.startsWith("/signup")) {
                    return@mapNotNull null
                }
                if (!seenUrls.add(relativeUrl)) return@mapNotNull null

                val img = element.selectFirst("img")
                val titleText = link.attr("title").trim()
                    .ifEmpty { element.selectFirst("div.title")?.text()?.trim().orEmpty() }
                    .ifEmpty { img?.attr("alt")?.trim().orEmpty() }
                    .ifEmpty { relativeUrl.trim('/').substringAfterLast('/') }

                val thumb = img?.let { extractImageUrl(it, baseUrl) }

                ParsedCard(
                    url = relativeUrl,
                    title = titleText,
                    thumbnailUrl = thumb,
                )
            }

            val hasNextPage = items.isNotEmpty() && document.selectFirst(NEXT_PAGE_SELECTOR) != null
            return ParsedListingPage(items, hasNextPage)
        }

        internal fun parseListingPage(document: Document, baseUrl: String): AnimesPage {
            val parsed = parseListingData(document, baseUrl)
            val animes = parsed.items.map { card ->
                SAnime.create().apply {
                    url = card.url
                    title = card.title
                    thumbnail_url = card.thumbnailUrl
                }
            }
            return AnimesPage(animes, parsed.hasNextPage)
        }

        internal fun parseDetail(
            document: Document,
            fallbackUrl: String,
            fallbackTitle: String,
            fallbackThumbnailUrl: String?,
            baseUrl: String,
        ): CachedDetail {
            val flashvars = mutableMapOf<String, String>()
            for (script in document.select("script")) {
                val data = script.data()
                if (!data.contains("video_url") && !data.contains("preview_url")) continue
                for (match in FLASHVAR_REGEX.findAll(data)) {
                    flashvars.putIfAbsent(match.groupValues[1], match.groupValues[2].trim())
                }
            }

            val titleText = document.selectFirst("h1.title, h1")?.text()?.trim()
                ?.takeIf(String::isNotEmpty)
                ?: document.selectFirst("meta[property=og:title]")?.attr("content")?.trim()
                    ?.takeIf(String::isNotEmpty)
                ?: fallbackTitle

            val coverUrl = flashvars["preview_url"]
                ?.let { normalizeMediaUrl(it, baseUrl) }
                ?.let(::upgradeThumbnailUrl)
                ?: document.selectFirst("meta[property=og:image]")?.attr("content")
                    ?.let { normalizeMediaUrl(it, baseUrl) }
                    ?.let(::upgradeThumbnailUrl)
                ?: fallbackThumbnailUrl?.let(::upgradeThumbnailUrl)

            val tags = document.select("div.tp-video-tags a.btn, div.tp-video-tags a")
                .map { it.text().trim() }
                .filter(String::isNotEmpty)
                .distinct()
                .joinToString()
                .takeIf(String::isNotEmpty)

            val description = document.selectFirst("meta[name=description]")?.attr("content")?.trim().orEmpty()

            val streams = extractStreams(flashvars, document, baseUrl)

            return CachedDetail(
                details = ParsedDetails(
                    url = fallbackUrl,
                    title = titleText,
                    thumbnailUrl = coverUrl,
                    genre = tags,
                    description = description,
                ),
                streams = streams,
            )
        }

        internal fun extractStreams(
            flashvars: Map<String, String>,
            document: Document,
            baseUrl: String,
        ): List<ParsedStream> {
            val candidates = mutableListOf<ParsedStream>()

            val streamKeys = listOf("video_url", "video_alt_url", "video_alt_url2", "video_alt_url3")
            for (key in streamKeys) {
                val rawUrl = flashvars[key]?.trim().orEmpty()
                if (rawUrl.isEmpty() || rawUrl.startsWith("function/")) continue
                val url = normalizeMediaUrl(rawUrl, baseUrl) ?: continue
                val labelHint = flashvars["${key}_text"]?.trim().takeIf { !it.isNullOrEmpty() }
                val res = extractResolution(labelHint, url)
                val label = formatLabel(labelHint, res)
                candidates += ParsedStream(url = url, label = label, resolution = res)
            }

            if (candidates.isEmpty()) {
                for (source in document.select("video source[src]")) {
                    val url = normalizeMediaUrl(source.attr("src"), baseUrl) ?: continue
                    val labelHint = source.attr("label").trim().ifEmpty { source.attr("title").trim() }.takeIf(String::isNotEmpty)
                    val res = extractResolution(source.attr("res").ifEmpty { labelHint }, url)
                    candidates += ParsedStream(url = url, label = formatLabel(labelHint, res), resolution = res)
                }
            }

            return candidates
                .distinctBy { it.url }
                .sortedByDescending { it.resolution }
        }

        private fun extractResolution(hint: String?, url: String): Int {
            hint?.let { h ->
                Regex("""(\d{3,4})""").find(h)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
                    if (it in 144..4320) return it
                }
            }
            val file = url.substringBefore("?").trimEnd('/').substringAfterLast('/')
            return RESOLUTION_REGEX.find(file)?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?.takeIf { it in 144..4320 } ?: 0
        }

        private fun formatLabel(hint: String?, resolution: Int): String = when {
            resolution > 0 && !hint.isNullOrBlank() && !hint.contains(resolution.toString()) -> "${resolution}p ($hint)"
            resolution > 0 -> "${resolution}p"
            !hint.isNullOrBlank() -> hint
            else -> "MP4"
        }

        internal fun upgradeThumbnailUrl(url: String): String = SCREENSHOT_PRESET_REGEX.replace(url) { match ->
            "${match.groupValues[1]}preview.jpg"
        }

        private fun extractImageUrl(element: Element, baseUrl: String): String? {
            val candidates = listOf(
                element.attr("data-original"),
                element.attr("data-src"),
                element.attr("src"),
            )
            return candidates.firstNotNullOfOrNull { normalizeMediaUrl(it, baseUrl) }
                ?.let(::upgradeThumbnailUrl)
        }

        internal fun normalizeMediaUrl(raw: String, baseUrl: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("data:", ignoreCase = true)) return null
            return when {
                trimmed.startsWith("//") -> "https:$trimmed"
                trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
                trimmed.startsWith("/") -> "${baseUrl.trimEnd('/')}$trimmed"
                else -> baseUrl.trimEnd('/').toHttpUrlOrNull()?.resolve(trimmed)?.toString()
            }?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        }

        private fun toRelativePath(raw: String, baseUrl: String): String? {
            val abs = normalizeMediaUrl(raw, baseUrl) ?: return null
            val httpUrl = abs.toHttpUrlOrNull() ?: return null
            val cleanPath = httpUrl.encodedPath.ifEmpty { return null }
            return cleanPath.substringBefore("#")
        }
    }
}
