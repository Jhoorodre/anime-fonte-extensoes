package eu.kanade.tachiyomi.animeextension.pt.animesonlinecloud

import aniyomi.lib.bloggerextractor.BloggerExtractor
import eu.kanade.tachiyomi.animeextension.pt.animesonlinecloud.extractors.UniversalExtractor
import eu.kanade.tachiyomi.animesource.model.AnimeFilter
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.multisrc.dooplay.DooPlay
import keiyoushi.annotation.Source
import keiyoushi.network.get
import keiyoushi.utils.bodyString
import keiyoushi.utils.parseAs
import keiyoushi.utils.useAsJsoup
import kotlinx.serialization.Serializable
import okhttp3.CacheControl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

@Source
abstract class AnimesOnlineCloud : DooPlay() {
    // ============================== Popular ===============================
    override fun popularAnimeSelector() = POPULAR_ANIME_SELECTOR

    override fun popularAnimeUrl(page: Int) = if (page > 1) {
        "$baseUrl/anime/page/$page?catalog_order=views"
    } else {
        "$baseUrl/anime?catalog_order=views"
    }

    override fun popularAnimeNextPageSelector() = NEXT_PAGE_SELECTOR

    // =============================== Latest ===============================
    override fun latestUpdatesNextPageSelector() = NEXT_PAGE_SELECTOR

    // =============================== Search ===============================
    override fun searchAnimeUrl(page: Int, query: String, filters: AnimeFilterList): String {
        val filterList = if (filters.isEmpty()) getFilterList() else filters

        val orderByFilter = filterList.find { it is OrderByFilter } as? OrderByFilter
        val orderFilter = filterList.find { it is OrderFilter } as? OrderFilter

        val url = baseUrl.toHttpUrl().newBuilder().apply {
            filterList.firstOrNull { it is UriPartFilter && it.state != 0 }?.let {
                val filter = it as UriPartFilter
                addEncodedPathSegments(filter.toUriPart())
            }

            if (page > 1) {
                addPathSegment("page")
                addPathSegment(page.toString())
            }

            addPathSegment("")
            addQueryParameter("s", query)

            // order (optional)
            if (orderByFilter != null) addQueryParameter("orderby", orderByFilter.selected)
            if (orderFilter != null) addQueryParameter("order", orderFilter.selected)
        }.build()

        return url.toString()
    }

    // =========================== Anime Details ============================
    override val additionalInfoSelector = "div.wp-content"

    override fun Document.getDescription(): String = extractDescription(this, additionalInfoSelector)

    fun Document.getAlternativeTitle(): String = extractAlternativeTitle(this, additionalInfoSelector)

    override fun animeDetailsParse(document: Document): SAnime {
        val sheader = document.selectFirst("div.sheader")
        return SAnime.create().apply {
            setUrlWithoutDomain(document.location())
            val posterImg = sheader?.selectFirst("div.poster > img")
                ?: document.selectFirst("div.poster > img, div.single-poster img, img[itemprop=image]")
            thumbnail_url = posterImg?.getImageUrl()?.takeIf(String::isNotBlank)
                ?: document.selectFirst("meta[property=og:image]")?.let {
                    it.attr("abs:content").ifBlank { it.attr("content") }
                }?.takeIf(String::isNotBlank)
            title = posterImg?.attr("alt")?.trim().orEmpty()
                .ifEmpty { sheader?.selectFirst("div.data > h1, h1")?.text()?.trim().orEmpty() }
                .ifEmpty { document.selectFirst("h1[itemprop=name], h1")?.text()?.trim().orEmpty() }
                .ifEmpty { document.selectFirst("meta[property=og:title]")?.attr("content")?.trim().orEmpty() }
                .ifEmpty { document.title().trim() }

            val genreElements = sheader?.select("div.data div.sgeneros > a")
                ?.takeIf { it.isNotEmpty() }
                ?: document.select("div.sgeneros > a").takeIf { it.isNotEmpty() }
                ?: document.select("div#single a[rel=tag][href*=/genre/]")
            genre = genreElements.eachText().distinct().joinToString()

            val info = document.selectFirst("div#info")
            description = buildString {
                append(document.getDescription())
                val altTitle = document.getAlternativeTitle()
                if (altTitle.isNotEmpty()) {
                    if (isNotEmpty()) appendLine()
                    append(altTitle)
                }
                if (info != null) {
                    additionalInfoItems.forEach {
                        info.getInfo(it)?.let(::append)
                    }
                }
            }.trim()
        }
    }

    // ============================== Episodes ==============================
    override fun episodeListSelector() = EPISODE_LIST_SELECTOR

    override fun episodeFromElement(element: Element, seasonName: String): SEpisode = SEpisode.create().apply {
        val epNum = element.attr("data-episode-number").trim()
        val href = element.selectFirst("a[href]")!!
        val episodeName = element.attr("data-episode-title").trim()
        episode_number = epNum.toFloatOrNull() ?: 0F
        name = "$episodeSeasonPrefix $seasonName x $epNum - $episodeName"
        setUrlWithoutDomain(href.attr("href"))
    }

    override suspend fun getRealAnimeDoc(document: Document): Document {
        val originalUrl = extractRealAnimeUrl(document) ?: return document
        return client.get(originalUrl, CacheControl.FORCE_NETWORK).useAsJsoup()
    }

    // ============================ Video Links =============================
    override val playerOptionSelector = PLAYER_OPTION_SELECTOR

    override fun playerName(player: Element): String {
        val sourceIndex = player.attr("data-animeq-source")
        val raw = if (sourceIndex.isNotEmpty()) {
            player.selectFirst("iframe[title]")?.attr("title")?.takeIf(String::isNotBlank)
                ?: player.selectFirst("[data-video-title]")?.attr("data-video-title")?.takeIf(String::isNotBlank)
                ?: player.closest("section.animeq-player")
                    ?.selectFirst("button[data-animeq-switch=$sourceIndex]")
                    ?.attr("data-source-name")
                    ?.takeIf(String::isNotBlank)
                ?: "Player"
        } else {
            player.selectFirst("span.title")?.text().orEmpty()
        }
        return normalizePlayerName(raw)
    }

    private val bloggerExtractor by lazy { BloggerExtractor(client) }
    private val universalExtractor by lazy { UniversalExtractor(client) }

    override suspend fun playerVideoList(player: Element, name: String, pageUrl: String): List<Video> {
        val url = extractPlayerSourceUrl(player)
            ?: if (player.hasAttr("data-post")) getPlayerUrl(player) else ""

        if (url.isBlank() || !url.startsWith("http")) return emptyList()

        val videos = when {
            "blogger.com" in url -> bloggerExtractor.videosFromUrl(url, headers)

            "jwplayer?source=" in url -> {
                val videoUrl = url.toHttpUrl().queryParameter("source") ?: return emptyList()

                val videoHeaders = headers.newBuilder()
                    .add("Accept", "*/*")
                    .add("Host", videoUrl.toHttpUrl().host)
                    .add("Origin", "https://${url.toHttpUrl().host}")
                    .add("Referer", "https://${url.toHttpUrl().host}/")
                    .build()

                return listOf(
                    Video(videoUrl = videoUrl, videoTitle = name, headers = videoHeaders),
                )
            }

            isDirectVideoUrl(url) -> {
                val videoHeaders = headers.newBuilder()
                    .set("Referer", "$baseUrl/")
                    .build()
                listOf(
                    Video(videoUrl = url, videoTitle = name, headers = videoHeaders),
                )
            }

            else -> emptyList()
        }

        if (videos.isEmpty()) {
            return universalExtractor.videosFromUrl(url, headers, name)
        }
        return videos
    }

    override suspend fun getPlayerUrl(player: Element): String {
        val type = player.attr("data-type")
        val id = player.attr("data-post")
        val num = player.attr("data-nume")
        return client.get("$baseUrl/wp-json/dooplayer/v2/$id/$type/$num", CacheControl.FORCE_NETWORK)
            .bodyString()
            .substringAfter("\"embed_url\":\"")
            .substringBefore("\",")
            .replace("\\", "")
    }

    // ============================== Filters ===============================
    @Volatile
    private var hasFetchedGenresArray = false

    override val genreFilterHeader = "Apenas um tipo de filtro por vez"
    override fun genresListUrl() = "$baseUrl/wp-json/wp/v2/genres?per_page=100&_fields[]=name&_fields[]=link"

    override fun getFilterList(): AnimeFilterList = if (hasFetchedGenresArray) {
        AnimeFilterList(
            AnimeFilter.Header(genreFilterHeader),
            AudioFilter(),
            FetchedGenresFilter(genresListMessage, genresArray),
            AnimeFilter.Separator(),
            OrderByFilter(),
            OrderFilter(),
        )
    } else if (fetchGenres) {
        AnimeFilterList(AnimeFilter.Header(genresMissingWarning))
    } else {
        AnimeFilterList()
    }

    override suspend fun fetchGenresList() {
        if (hasFetchedGenresArray) return

        val items = client.get(genresListUrl())
            .parseAs<List<GenreDto>>()
            .let(::genresListParse)
        if (items.isNotEmpty()) {
            genresArray = items
            hasFetchedGenresArray = true
        }
    }

    fun genresListParse(genres: List<GenreDto>): Array<Pair<String, String>> {
        val items = genres.map {
            val name = it.name
            val value = it.link.substringAfter("$baseUrl/").removeSuffix("/")
            Pair(name, value)
        }.toTypedArray()

        return if (items.isEmpty()) {
            items
        } else {
            arrayOf(Pair(selectFilterText, "")) + items
        }
    }

    private class AudioFilter :
        UriPartFilter(
            "Áudio",
            arrayOf(
                Pair("Todos", ""),
                Pair("Dublado", "tipo/dublado"),
                Pair("Legendado", "tipo/legendado"),
            ),
        )

    private abstract class SelectFilter(
        name: String,
        private val options: Array<Pair<String, String>>,
    ) : AnimeFilter.Select<String>(name, options.map { it.first }.toTypedArray()) {
        val selected
            get() = options[state].second
    }

    private class OrderByFilter :
        SelectFilter(
            "Ordenar Por",
            arrayOf(
                Pair("Data de Criação", "date"),
                Pair("Data de Modificação", "modified"),
                Pair("Título", "title"),
            ),
        )

    private class OrderFilter :
        SelectFilter(
            "Ordem",
            arrayOf(
                Pair("Descendente", "desc"),
                Pair("Ascendente", "asc"),
            ),
        )

    // ============================= Utilities ==============================
    override fun List<Video>.sortVideos(): List<Video> {
        val quality = preferences.getString(videoSortPrefKey, videoSortPrefDefault)!!

        return sortedWith(
            compareByDescending<Video> { it.videoTitle.contains(quality) }
                .thenByDescending {
                    REGEX_QUALITY.find(it.videoTitle)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                },
        ).preferFirst { it.videoTitle.contains(quality) }
    }

    override fun Element.getImageUrl(): String {
        val url = when {
            hasAttr("data-src") -> attr("abs:data-src")
            hasAttr("data-lazy-src") -> attr("abs:data-lazy-src")
            hasAttr("srcset") -> attr("abs:srcset").substringBefore(" ")
            else -> attr("abs:src")
        }

        // Remove the "-<width>x<height>" suffix before the file extension:
        // ex: ".../file-200x300.jpg" -> ".../file.jpg"
        return url.replace(REGEX_IMAGE_SIZE_SUFFIX, "")
    }

    @Serializable
    data class GenreDto(
        val name: String,
        val link: String,
    )

    companion object {
        const val POPULAR_ANIME_SELECTOR = "div#archive-content > article.item > div.poster"
        const val NEXT_PAGE_SELECTOR = "div.pagination > a.arrow_pag > i.fa-caret-right"
        const val EPISODE_LIST_SELECTOR = "div.episodios-grid > div.episode-card"
        const val PLAYER_OPTION_SELECTOR = "div.animeq-player__source[data-animeq-source], ul#playeroptionsul li"
        private const val REAL_ANIME_LINK_SELECTOR = "div.aq-nav-all a[href], div.pag_episodes div.item a[href]:has(i.fa-bars)"

        private val REGEX_QUALITY by lazy { Regex("""(\d+)p""") }
        private val REGEX_IMAGE_SIZE_SUFFIX by lazy {
            Regex("""-\d+x\d+(?=\.[A-Za-z0-9]+$)""")
        }
        private val REGEX_DIRECT_VIDEO by lazy {
            Regex("""\.(mp4|m3u8|mpd)(\?.*)?$""", RegexOption.IGNORE_CASE)
        }

        internal fun extractDescription(document: Document, infoSelector: String = "div.wp-content"): String = document
            .select("$infoSelector p")
            .firstOrNull { p ->
                val text = p.text()
                !text.contains("Título Alternativo", ignoreCase = true) &&
                    !text.contains("Nomes Alternativos", ignoreCase = true) &&
                    !text.contains("Ano de Lançamento", ignoreCase = true) &&
                    text.isNotBlank()
            }
            ?.let { it.text().removePrefix("Sinopse: ").trim() + "\n" }
            ?: ""

        internal fun extractAlternativeTitle(document: Document, infoSelector: String = "div.wp-content"): String = document
            .select("$infoSelector p")
            .firstOrNull { p ->
                val text = p.text()
                text.contains("Título Alternativo", ignoreCase = true) ||
                    text.contains("Nomes Alternativos", ignoreCase = true)
            }
            ?.let { it.text().trim() + "\n" }
            ?: ""

        internal fun extractRealAnimeUrl(document: Document): String? = document
            .selectFirst(REAL_ANIME_LINK_SELECTOR)
            ?.let { el -> el.attr("abs:href").ifBlank { el.attr("href") } }
            ?.takeIf(String::isNotBlank)

        internal fun normalizePlayerName(raw: String): String = when (raw.trim().uppercase()) {
            "SD" -> "360p"
            "HD" -> "720p"
            "SD/HD", "SD / HD" -> "720p"
            "FHD", "FULLHD", "FULLHD / HLS" -> "1080p"
            else -> raw.trim()
        }

        internal fun extractPlayerSourceUrl(player: Element): String? {
            val iframe = player.selectFirst("iframe")
            val iframeUrl = listOf("abs:data-lazy-src", "abs:data-src", "abs:src", "data-lazy-src", "data-src", "src")
                .firstNotNullOfOrNull { attr ->
                    iframe?.attr(attr)
                        ?.trim()
                        ?.takeIf { it.startsWith("http") }
                }
            if (iframeUrl != null) return iframeUrl

            val source = player.selectFirst("video source[src], source[src], video[src]")
            val sourceUrl = source?.let { el ->
                el.attr("abs:src").ifBlank { el.attr("src") }
            }?.replace("&amp;", "&")?.trim()?.takeIf { it.startsWith("http") }
            if (sourceUrl != null) return sourceUrl

            val videoJsHost = player.selectFirst("[data-video-src]")
            return videoJsHost?.let { el ->
                el.attr("abs:data-video-src").ifBlank { el.attr("data-video-src") }
            }?.replace("&amp;", "&")?.trim()?.takeIf { it.startsWith("http") }
        }

        internal fun isDirectVideoUrl(url: String): Boolean = REGEX_DIRECT_VIDEO.containsMatchIn(url) || "stream.php" in url
    }
}
