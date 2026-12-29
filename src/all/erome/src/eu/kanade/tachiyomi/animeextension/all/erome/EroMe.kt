package eu.kanade.tachiyomi.animeextension.all.erome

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
import keiyoushi.source.stream.StreamInterceptor
import keiyoushi.utils.firstInstanceOrNull
import keiyoushi.utils.useAsJsoup
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds

@Source
abstract class EroMe : AniSource() {

    override val supportsLatest = true

    override val streamInterceptors: List<StreamInterceptor> = listOf(
        object : StreamInterceptor {
            override fun handles(url: HttpUrl): Boolean = url.host.endsWith(".erome.com") &&
                url.encodedPath.endsWith(".mp4", ignoreCase = true)

            override fun intercept(chain: Interceptor.Chain): Response {
                val request = chain.request().newBuilder()
                    .header("Referer", "$baseUrl/")
                    .header("Origin", baseUrl)
                    .build()
                return chain.proceed(request)
            }
        },
    )

    override fun headersBuilder(): Headers.Builder = super.headersBuilder()
        .set("Referer", "$baseUrl/")
        .set("Origin", baseUrl)

    override fun OkHttpClient.Builder.configureClient(): OkHttpClient.Builder = this
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .rateLimit(permits = 2, period = 1.seconds) {
            it.host == "www.erome.com" || it.host == "erome.com"
        }

    // ============================== Popular ===============================
    override suspend fun getPopularAnime(page: Int): AnimesPage = fetchListingPage(buildExploreUrl(baseUrl, page, SORT_HOT))

    // =============================== Latest ===============================
    override suspend fun getLatestUpdates(page: Int): AnimesPage = fetchListingPage(buildExploreUrl(baseUrl, page, SORT_NEW))

    // =============================== Search ===============================
    override suspend fun getSearchAnime(page: Int, query: String, filters: AnimeFilterList): AnimesPage {
        val sort = filters.firstInstanceOrNull<SortFilter>()?.selectedValue() ?: SORT_HOT
        val trimmedQuery = query.trim()
        val url = if (trimmedQuery.isNotEmpty()) {
            buildSearchUrl(baseUrl, page, trimmedQuery, sort)
        } else {
            buildExploreUrl(baseUrl, page, sort)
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
        val albumKey = toRelativePath(anime.url, baseUrl) ?: anime.url.substringBefore("#")
        val cached = getOrFetchAlbum(albumKey, anime)
        val updatedAnime = if (fetchDetails) {
            SAnime.create().apply {
                url = cached.details.url
                title = cached.details.title
                thumbnail_url = cached.details.thumbnailUrl
                author = cached.details.author
                genre = cached.details.genre
                description = cached.details.description
                status = SAnime.COMPLETED
            }
        } else {
            anime
        }
        val updatedEpisodes = if (fetchEpisodes) {
            cached.episodes.map { parsed ->
                SEpisode.create().apply {
                    url = parsed.url
                    name = parsed.name
                    episode_number = parsed.episodeNumber
                }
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
        val albumKey = toRelativePath(episode.url, baseUrl) ?: episode.url.substringBefore("#")
        val cached = getOrFetchAlbum(albumKey, fallbackAnime = null)
        val videoHeaders = headersBuilder().build()
        val videos = videosFromParsed(cached.videos, episode.url, videoHeaders)
        return videos.toHosterList()
    }

    private suspend fun getOrFetchAlbum(albumKey: String, fallbackAnime: SAnime?): CachedAlbum {
        albumCache.get(albumKey)?.let { return it }
        val albumUrl = "${baseUrl.trimEnd('/')}$albumKey"
        val document = client.get(albumUrl).useAsJsoup()
        val parsed = parseAlbum(
            document = document,
            fallbackUrl = fallbackAnime?.url ?: albumKey,
            fallbackTitle = fallbackAnime?.title.orEmpty(),
            fallbackThumbnailUrl = fallbackAnime?.thumbnail_url,
            fallbackAuthor = fallbackAnime?.author,
            albumUrl = albumKey,
            baseUrl = baseUrl,
        )
        albumCache.put(albumKey, parsed)
        return parsed
    }

    private val albumCache = AlbumCache(maxEntries = 24, ttlMs = 5 * 60 * 1000L)

    internal class AlbumCache(
        private val maxEntries: Int,
        private val ttlMs: Long,
        private val clockMs: () -> Long = System::currentTimeMillis,
    ) {
        private data class Entry(val value: CachedAlbum, val createdAtMs: Long)

        private val map = object : LinkedHashMap<String, Entry>(maxEntries, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean = size > maxEntries
        }

        @Synchronized
        fun get(key: String): CachedAlbum? {
            val entry = map[key] ?: return null
            if (clockMs() - entry.createdAtMs > ttlMs) {
                map.remove(key)
                return null
            }
            return entry.value
        }

        @Synchronized
        fun put(key: String, value: CachedAlbum) {
            map[key] = Entry(value, clockMs())
        }
    }

    internal data class CachedAlbum(
        val details: ParsedAlbumDetails,
        val episodes: List<ParsedEpisode>,
        val videos: List<ParsedVideo>,
    )

    internal data class ParsedAlbumCard(
        val url: String,
        val title: String,
        val thumbnailUrl: String?,
        val author: String?,
    )

    internal data class ParsedListingPage(
        val items: List<ParsedAlbumCard>,
        val hasNextPage: Boolean,
    )

    internal data class ParsedAlbumDetails(
        val url: String,
        val title: String,
        val thumbnailUrl: String?,
        val author: String?,
        val genre: String?,
        val description: String,
    )

    internal data class ParsedEpisode(
        val url: String,
        val name: String,
        val episodeNumber: Float,
    )

    internal data class ParsedSource(
        val url: String,
        val label: String,
        val resolution: Int,
    )

    internal data class ParsedVideo(
        val videoId: String,
        val sources: List<ParsedSource>,
    )

    internal companion object {
        internal const val SORT_HOT = "hot"
        internal const val SORT_NEW = "new"

        private val SORT_OPTIONS = listOf(
            "Hot" to SORT_HOT,
            "New" to SORT_NEW,
        )

        private const val ALBUM_CARD_SELECTOR = "div#albums > div.album, div.album"
        private const val NEXT_PAGE_SELECTOR = "ul.pagination a[rel=next], a.page-link[rel=next], link[rel=next][href]"
        private val RESOLUTION_REGEX = Regex("""_(\d{3,4})p\b""", RegexOption.IGNORE_CASE)

        internal fun buildExploreUrl(baseUrl: String, page: Int, sort: String): HttpUrl {
            val safePage = page.coerceAtLeast(1)
            return baseUrl.trimEnd('/').toHttpUrl().newBuilder()
                .addPathSegment("explore")
                .apply {
                    if (sort == SORT_NEW) addPathSegment("new")
                    if (safePage > 1) addQueryParameter("page", safePage.toString())
                }
                .build()
        }

        internal fun buildSearchUrl(baseUrl: String, page: Int, query: String, sort: String): HttpUrl {
            val safePage = page.coerceAtLeast(1)
            return baseUrl.trimEnd('/').toHttpUrl().newBuilder()
                .addPathSegment("search")
                .addQueryParameter("q", query.trim())
                .apply {
                    if (sort == SORT_NEW) addQueryParameter("o", SORT_NEW)
                    if (safePage > 1) addQueryParameter("page", safePage.toString())
                }
                .build()
        }

        internal fun parseListingData(document: Document, baseUrl: String): ParsedListingPage {
            val seenUrls = HashSet<String>()
            val items = document.select(ALBUM_CARD_SELECTOR).mapNotNull { element ->
                val link = element.selectFirst("a.album-link[href]")
                    ?: element.selectFirst("a.album-title[href]")
                    ?: return@mapNotNull null
                val relativeUrl = toRelativePath(link.attr("href"), baseUrl) ?: return@mapNotNull null
                if (!seenUrls.add(relativeUrl)) return@mapNotNull null

                val titleText = element.selectFirst("a.album-title")?.text()?.trim()
                    ?.takeIf(String::isNotEmpty)
                    ?: element.selectFirst("img.album-thumbnail")?.attr("alt")?.trim().orEmpty()
                        .ifEmpty { relativeUrl.substringAfterLast('/') }

                val thumb = element.selectFirst("img.album-thumbnail.active")
                    ?.let { extractImageUrl(it, baseUrl) }
                    ?: element.select("img.album-thumbnail").firstNotNullOfOrNull { extractImageUrl(it, baseUrl) }

                ParsedAlbumCard(
                    url = relativeUrl,
                    title = titleText,
                    thumbnailUrl = thumb,
                    author = element.selectFirst("span.album-user")?.text()?.trim()?.takeIf(String::isNotEmpty),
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
                    author = card.author
                }
            }
            return AnimesPage(animes, parsed.hasNextPage)
        }

        internal fun parseAnimeDetailsData(
            document: Document,
            fallbackUrl: String,
            fallbackTitle: String,
            fallbackThumbnailUrl: String?,
            fallbackAuthor: String?,
            baseUrl: String,
        ): ParsedAlbumDetails {
            val titleText = document.selectFirst("h1.album-title-page")?.text()?.trim()
                ?.takeIf(String::isNotEmpty)
                ?: document.selectFirst("meta[property=og:title]")?.attr("content")?.trim()
                    ?.takeIf(String::isNotEmpty)
                ?: fallbackTitle

            val coverUrl = document.select("div.media-group img.img-front, img.img-front")
                .firstNotNullOfOrNull { extractImageUrl(it, baseUrl) }
                ?: document.select("video[poster]").firstNotNullOfOrNull { normalizeMediaUrl(it.attr("poster"), baseUrl) }
                ?: document.selectFirst("meta[property=og:image]")?.attr("content")
                    ?.let { normalizeMediaUrl(it, baseUrl) }
                    ?.let(::upgradeThumbnailUrl)
                ?: fallbackThumbnailUrl?.let(::upgradeThumbnailUrl)

            val authorName = document.selectFirst("a#user_name")?.text()?.trim()
                ?.takeIf(String::isNotEmpty)
                ?: fallbackAuthor

            val tags = document.select("p.mt-10 a[href*=\"/search?q=\"]")
                .map { it.text().trim() }
                .filter(String::isNotEmpty)
                .distinct()
                .joinToString()
                .takeIf(String::isNotEmpty)

            val videoCount = extractVideos(document, baseUrl).size
            val imageCount = document.select("div.media-group img.img-front").size
            val summary = buildList {
                if (videoCount > 0) add("Videos: $videoCount")
                if (imageCount > 0) add("Images: $imageCount")
            }.joinToString(" | ")

            return ParsedAlbumDetails(
                url = fallbackUrl,
                title = titleText,
                thumbnailUrl = coverUrl,
                author = authorName,
                genre = tags,
                description = summary,
            )
        }

        internal fun parseAnimeDetails(document: Document, baseAnime: SAnime, baseUrl: String): SAnime {
            val parsed = parseAnimeDetailsData(
                document = document,
                fallbackUrl = baseAnime.url,
                fallbackTitle = baseAnime.title,
                fallbackThumbnailUrl = baseAnime.thumbnail_url,
                fallbackAuthor = baseAnime.author,
                baseUrl = baseUrl,
            )
            return SAnime.create().apply {
                url = parsed.url
                title = parsed.title
                thumbnail_url = parsed.thumbnailUrl
                author = parsed.author
                genre = parsed.genre
                description = parsed.description
                status = SAnime.COMPLETED
            }
        }

        internal fun extractVideos(document: Document, baseUrl: String): List<ParsedVideo> {
            val candidates = document.select("video.player").ifEmpty {
                document.select("video:not(.lg-video-object)")
            }
            val seenIds = HashSet<String>()
            val seenSourceUrls = HashSet<String>()
            val result = mutableListOf<ParsedVideo>()

            for ((index, videoEl) in candidates.withIndex()) {
                val rawId = videoEl.id()
                    .removePrefix("player-lg-")
                    .removePrefix("player-")
                    .trim()
                    .ifEmpty { "v${index + 1}" }
                if (!seenIds.add(rawId)) continue

                val sourceElements = videoEl.select("source[src]")
                val sources = if (sourceElements.isNotEmpty()) {
                    sourceElements.mapNotNull { parseSourceElement(it, baseUrl) }
                } else {
                    val directSrc = normalizeMediaUrl(videoEl.attr("src"), baseUrl)
                    if (directSrc != null) {
                        val res = extractResolution(null, directSrc)
                        listOf(ParsedSource(directSrc, formatLabel(null, res), res))
                    } else {
                        emptyList()
                    }
                }
                    .distinctBy { it.url }
                    .sortedByDescending { it.resolution }

                val uniqueSources = sources.filter { seenSourceUrls.add(it.url) }
                if (uniqueSources.isEmpty()) continue

                result += ParsedVideo(videoId = rawId, sources = uniqueSources)
            }

            return result
        }

        internal fun parseEpisodeData(document: Document, albumUrl: String, baseUrl: String): List<ParsedEpisode> {
            val cleanAlbumUrl = toRelativePath(albumUrl, baseUrl) ?: albumUrl.substringBefore("#")
            val videos = extractVideos(document, baseUrl)
            if (videos.isEmpty()) return emptyList()

            return videos.mapIndexed { index, video ->
                ParsedEpisode(
                    url = "$cleanAlbumUrl#video=${video.videoId}",
                    name = "Video ${index + 1}",
                    episodeNumber = (index + 1).toFloat(),
                )
            }
        }

        internal fun parseEpisodeList(document: Document, albumUrl: String, baseUrl: String): List<SEpisode> = parseEpisodeData(document, albumUrl, baseUrl).map { parsed ->
            SEpisode.create().apply {
                url = parsed.url
                name = parsed.name
                episode_number = parsed.episodeNumber
            }
        }

        internal fun parseAlbum(
            document: Document,
            fallbackUrl: String,
            fallbackTitle: String,
            fallbackThumbnailUrl: String?,
            fallbackAuthor: String?,
            albumUrl: String,
            baseUrl: String,
        ): CachedAlbum {
            val videos = extractVideos(document, baseUrl)
            val details = parseAnimeDetailsData(
                document = document,
                fallbackUrl = fallbackUrl,
                fallbackTitle = fallbackTitle,
                fallbackThumbnailUrl = fallbackThumbnailUrl,
                fallbackAuthor = fallbackAuthor,
                baseUrl = baseUrl,
            )
            val cleanAlbumUrl = toRelativePath(albumUrl, baseUrl) ?: albumUrl.substringBefore("#")
            val episodes = videos.mapIndexed { index, video ->
                ParsedEpisode(
                    url = "$cleanAlbumUrl#video=${video.videoId}",
                    name = "Video ${index + 1}",
                    episodeNumber = (index + 1).toFloat(),
                )
            }
            return CachedAlbum(details = details, episodes = episodes, videos = videos)
        }

        internal fun videosFromParsed(
            videos: List<ParsedVideo>,
            episodeUrl: String,
            videoHeaders: Headers,
        ): List<Video> {
            if (videos.isEmpty()) return emptyList()
            val targetId = episodeUrl.substringAfter("#video=", "").trim()
            val selected = if (targetId.isNotEmpty()) {
                videos.firstOrNull { it.videoId == targetId }
            } else {
                videos.firstOrNull()
            } ?: return emptyList()
            return selected.sources.map { source ->
                Video(
                    videoUrl = source.url,
                    videoTitle = source.label,
                    headers = videoHeaders,
                )
            }
        }

        internal fun parseEpisodeVideos(
            document: Document,
            episodeUrl: String,
            baseUrl: String,
            videoHeaders: Headers,
        ): List<Video> = videosFromParsed(extractVideos(document, baseUrl), episodeUrl, videoHeaders)

        private fun parseSourceElement(element: Element, baseUrl: String): ParsedSource? {
            val url = normalizeMediaUrl(element.attr("src"), baseUrl) ?: return null
            val resAttr = element.attr("res").trim().takeIf(String::isNotEmpty)
            val labelAttr = element.attr("label").trim().takeIf(String::isNotEmpty)
            val resolution = extractResolution(resAttr, url)
            val label = formatLabel(labelAttr, resolution)
            return ParsedSource(url = url, label = label, resolution = resolution)
        }

        private fun extractResolution(resAttr: String?, url: String): Int {
            resAttr?.toIntOrNull()?.let { if (it > 0) return it }
            return RESOLUTION_REGEX.find(url)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        }

        private fun formatLabel(labelAttr: String?, resolution: Int): String = when {
            resolution > 0 && !labelAttr.isNullOrBlank() && !labelAttr.contains(resolution.toString()) -> "${resolution}p ($labelAttr)"
            resolution > 0 -> "${resolution}p"
            !labelAttr.isNullOrBlank() -> labelAttr
            else -> "MP4"
        }

        internal fun upgradeThumbnailUrl(url: String): String {
            if (!url.contains("/thumbs/")) return url
            return url.replace("/thumbs/", "/").substringBefore("?")
        }

        private fun extractImageUrl(element: Element, baseUrl: String): String? {
            val candidates = listOf(
                element.attr("data-src"),
                element.attr("data-original"),
                element.attr("src"),
                element.attr("data-rotate-src"),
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
