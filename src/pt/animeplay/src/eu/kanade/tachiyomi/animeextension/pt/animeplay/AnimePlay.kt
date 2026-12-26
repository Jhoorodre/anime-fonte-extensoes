package eu.kanade.tachiyomi.animeextension.pt.animeplay

import aniyomi.lib.bloggerextractor.BloggerExtractor
import eu.kanade.tachiyomi.animeextension.pt.animeplay.extractors.UniversalExtractor
import eu.kanade.tachiyomi.animesource.model.AnimeFilter
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.multisrc.dooplay.DooPlay
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.POST
import eu.kanade.tachiyomi.network.awaitSuccess
import keiyoushi.annotation.Source
import keiyoushi.utils.bodyString
import keiyoushi.utils.parseAs
import keiyoushi.utils.useAsJsoup
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

@Source
abstract class AnimePlay : DooPlay() {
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

    override fun latestUpdatesFromElement(element: Element): SAnime = super.latestUpdatesFromElement(element).apply {
        url = episodeUrlToAnimeUrl(url)
    }

    private fun episodeUrlToAnimeUrl(url: String): String {
        val path = url.substringAfter(baseUrl).trim('/')
        val slug = REGEX_EPISODE_URL.matchEntire(path)?.groupValues?.get(1)
            ?: return url

        return "/anime/$slug/"
    }

    // =============================== Search ===============================
    override fun searchAnimeUrl(page: Int, query: String, filters: AnimeFilterList): String {
        val filterList = if (filters.isEmpty()) getFilterList() else filters

        val orderByFilter = filterList.find { it is OrderByFilter } as? OrderByFilter
        val orderFilter = filterList.find { it is OrderFilter } as? OrderFilter

        return baseUrl.toHttpUrl().newBuilder().apply {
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
        }.build().toString()
    }

    // =========================== Anime Details ============================
    override val additionalInfoSelector = "div.wp-content"

    override fun Document.getDescription(): String = select("$additionalInfoSelector p")
        .firstOrNull { !it.text().contains("Título Alternativo") }
        ?.let { it.text().substringAfter("Sinopse: ") + "\n" }
        ?: ""

    fun Document.getAlternativeTitle(): String = select("$additionalInfoSelector p")
        .firstOrNull { it.text().contains("Título Alternativo") }
        ?.let { it.text() + "\n" }
        ?: ""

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
                    appendLine()
                    append(altTitle)
                }
                if (info != null) {
                    additionalInfoItems.forEach { item ->
                        info.getInfo(item)?.let(::append)
                    }
                }
            }.trim()
        }
    }

    // ============================== Episodes ==============================
    override fun episodeListSelector() = "div.episodios-grid > div.episode-card"

    override fun episodeFromElement(element: Element, seasonName: String): SEpisode = SEpisode.create().apply {
        val epNum = element.attr("data-episode-number").trim()
        val href = element.selectFirst("a[href]")!!
        val episodeName = element.attr("data-episode-title").trim()
        episode_number = epNum.toFloatOrNull() ?: 0F
        name = "$episodeSeasonPrefix $seasonName x $epNum - $episodeName"
        setUrlWithoutDomain(href.attr("href"))
    }

    // ============================ Video Links =============================
    override suspend fun fetchHosterList(episode: SEpisode): List<Hoster> {
        val episodeUrl = "$baseUrl${episode.url}"
        val document = client.newCall(GET(episodeUrl, headers))
            .awaitSuccess()
            .useAsJsoup()
        val animeqHosters = parseAnimeQHosters(document, episodeUrl)
        if (animeqHosters.isNotEmpty()) return animeqHosters

        val players = document.select("ul#playeroptionsul li")
        return players.mapNotNull { player ->
            val title = player.selectFirst("span.title")?.text()?.trim().orEmpty()
            val normalizedName = normalizePlayerName(title)
            val payload = PlayerHosterPayload(
                post = player.attr("data-post"),
                nume = player.attr("data-nume"),
                type = player.attr("data-type"),
                label = normalizedName,
            )
            if (payload.post.isBlank() || payload.nume.isBlank()) return@mapNotNull null
            Hoster(
                hosterUrl = episodeUrl,
                hosterName = normalizedName.ifBlank { "Player" },
                internalData = Json.encodeToString(payload),
            )
        }
    }

    override suspend fun fetchVideoList(hoster: Hoster): List<Video> {
        val payload = hoster.internalData.parseAs<PlayerHosterPayload>()
        return getPlayerVideos(payload, hoster.hosterUrl).sortVideos()
    }

    private val bloggerExtractor by lazy { BloggerExtractor(client) }
    private val universalExtractor by lazy { UniversalExtractor(client) }

    private suspend fun getPlayerVideos(payload: PlayerHosterPayload, episodeUrl: String): List<Video> {
        val rawUrl = payload.directUrl.takeIf(String::isNotBlank)
            ?: getPlayerUrl(payload, episodeUrl)
        val playerUrl = rawUrl.toAbsoluteUrl().takeIf { it.isNotBlank() && it.startsWith("http") }
            ?: return emptyList()
        val requestHeaders = headersWithReferer(episodeUrl)

        val videos = when {
            "blogger.com" in playerUrl -> bloggerExtractor.videosFromUrl(playerUrl, requestHeaders)
            playerUrl.contains("jwplayer", ignoreCase = true) -> videosFromJwPlayer(playerUrl, episodeUrl, payload.label)
            playerUrl.contains(".mp4", ignoreCase = true) || "stream.php" in playerUrl -> {
                val videoHeaders = headers.newBuilder()
                    .set("Referer", "$baseUrl/")
                    .build()
                listOf(Video(videoUrl = playerUrl, videoTitle = payload.label, headers = videoHeaders))
            }
            else -> emptyList()
        }

        if (videos.isEmpty()) {
            return universalExtractor.videosFromUrl(playerUrl, requestHeaders, payload.label)
        }
        return videos
    }

    private suspend fun getPlayerUrl(payload: PlayerHosterPayload, episodeUrl: String): String {
        val body = FormBody.Builder()
            .add("action", "doo_player_ajax")
            .add("post", payload.post)
            .add("nume", payload.nume)
            .add("type", payload.type)
            .build()

        return client.newCall(POST("$baseUrl/wp-admin/admin-ajax.php", ajaxHeaders(episodeUrl), body))
            .awaitSuccess()
            .parseAs<PlayerDto>()
            .embedUrl
            .toAbsoluteUrl()
    }

    private suspend fun videosFromJwPlayer(playerUrl: String, episodeUrl: String, name: String): List<Video> {
        val videoUrl = playerUrl.toHttpUrlOrNull()?.queryParameter("source")
            ?: getJwPlayerFile(playerUrl, episodeUrl)
            ?: return emptyList()

        return listOf(Video(videoUrl = videoUrl, videoTitle = name, headers = videoHeaders(playerUrl, videoUrl)))
    }

    private suspend fun getJwPlayerFile(playerUrl: String, episodeUrl: String): String? {
        val body = client.newCall(GET(playerUrl, headersWithReferer(episodeUrl)))
            .awaitSuccess()
            .bodyString()

        val jwConfig = REGEX_JW_CONFIG.find(body)?.groupValues?.get(1)
            ?: return null

        return jwConfig.parseAs<JwConfigDto>().file.takeIf(String::isNotBlank)
    }

    private fun ajaxHeaders(episodeUrl: String): Headers = headers.newBuilder()
        .set("Accept", "*/*")
        .set("Origin", baseUrl)
        .set("Referer", episodeUrl)
        .set("X-Requested-With", "XMLHttpRequest")
        .build()

    private fun headersWithReferer(referer: String): Headers = headers.newBuilder()
        .set("Referer", referer)
        .build()

    private fun videoHeaders(playerUrl: String, videoUrl: String): Headers {
        val playerOrigin = playerUrl.toHttpUrlOrNull()
            ?.let { "${it.scheme}://${it.host}" }
            ?: baseUrl
        val videoHost = videoUrl.toHttpUrlOrNull()?.host

        return headers.newBuilder()
            .set("Accept", "*/*")
            .set("Origin", playerOrigin)
            .set("Referer", playerUrl)
            .apply {
                if (videoHost != null) {
                    set("Host", videoHost)
                }
            }
            .build()
    }

    private fun String.toAbsoluteUrl(): String = when {
        startsWith("//") -> "https:$this"
        startsWith("/") -> "$baseUrl$this"
        else -> this
    }

    // ============================== Filters ===============================
    @Volatile
    private var hasFetchedGenresArray = false

    override val genreFilterHeader = "Apenas um tipo de filtro por vez"
    override fun genresListUrl(): String = "$baseUrl/wp-json/wp/v2/genres?per_page=100&_fields[]=name&_fields[]=link"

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
        if (hasFetchedGenresArray || !fetchGenres) return

        runCatching {
            client.newCall(GET(genresListUrl(), headers))
                .awaitSuccess()
                .parseAs<List<GenreDto>>()
                .let(::genresListParse)
                .let { items ->
                    if (items.isNotEmpty()) {
                        genresArray = items
                        hasFetchedGenresArray = true
                    }
                }
        }.onFailure { it.printStackTrace() }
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
    data class PlayerHosterPayload(
        val post: String = "",
        val nume: String = "",
        val type: String = "",
        val label: String = "",
        val directUrl: String = "",
    )

    @Serializable
    data class PlayerDto(
        @SerialName("embed_url") val embedUrl: String = "",
    )

    @Serializable
    data class JwConfigDto(
        val file: String = "",
    )

    @Serializable
    data class GenreDto(
        val name: String,
        val link: String,
    )

    companion object {
        const val POPULAR_ANIME_SELECTOR = "div#archive-content > article.item"
        const val NEXT_PAGE_SELECTOR = "div.pagination > a.arrow_pag > i.fa-caret-right"
        const val ANIMEQ_PLAYER_SELECTOR = "div.animeq-player__source[data-animeq-source]"

        internal fun normalizePlayerName(raw: String): String = when (raw.trim().uppercase()) {
            "SD" -> "360p"
            "HD", "SD/HD", "SD / HD" -> "720p"
            "FHD", "FULLHD", "FULLHD / HLS" -> "1080p"
            else -> raw.trim()
        }

        internal fun extractPlayerName(player: Element): String {
            val sourceIndex = player.attr("data-animeq-source")
            val raw = player.selectFirst("iframe[title]")?.attr("title")?.takeIf(String::isNotBlank)
                ?: player.closest("section.animeq-player, div.animeq-player")
                    ?.selectFirst("button[data-animeq-switch=$sourceIndex]")
                    ?.attr("data-source-name")
                    ?.takeIf(String::isNotBlank)
                ?: player.selectFirst("[data-video-title]")?.attr("data-video-title")?.takeIf(String::isNotBlank)
                ?: return "Player"
            return normalizePlayerName(raw).ifBlank { "Player" }
        }

        internal fun extractPlayerSourceUrl(player: Element): String {
            val iframe = player.selectFirst("iframe")
            val iframeUrl = iframe?.attr("abs:data-lazy-src")
                ?.takeIf { it.isNotBlank() && !it.startsWith("about:") }
                ?: iframe?.attr("abs:src")
                    ?.takeIf { it.isNotBlank() && !it.startsWith("about:") }
            if (!iframeUrl.isNullOrBlank()) return iframeUrl.replace("&amp;", "&")

            val source = player.selectFirst("video source[src], source[src], video[src]")
            if (source != null) {
                val url = source.attr("abs:src").ifBlank { source.attr("src") }
                if (url.isNotBlank()) return url.replace("&amp;", "&")
            }

            val videoJsHost = player.selectFirst("[data-video-src]") ?: return ""
            return videoJsHost.attr("abs:data-video-src")
                .ifBlank { videoJsHost.attr("data-video-src") }
                .replace("&amp;", "&")
        }

        internal fun parseAnimeQHosters(document: Document, episodeUrl: String): List<Hoster> = document
            .select(ANIMEQ_PLAYER_SELECTOR)
            .mapNotNull { player ->
                val sourceUrl = extractPlayerSourceUrl(player)
                if (sourceUrl.isBlank()) return@mapNotNull null
                val label = extractPlayerName(player)
                val payload = PlayerHosterPayload(
                    label = label,
                    directUrl = sourceUrl,
                )
                Hoster(
                    hosterUrl = episodeUrl,
                    hosterName = label,
                    internalData = Json.encodeToString(payload),
                )
            }

        private val REGEX_EPISODE_URL by lazy {
            Regex("""episodio/(.+)-episodio-\d+""")
        }
        private val REGEX_JW_CONFIG by lazy {
            Regex("""var\s+jw\s*=\s*(\{.*?\})\s*</script>""", RegexOption.DOT_MATCHES_ALL)
        }
        private val REGEX_QUALITY by lazy { Regex("""(\d+)p""") }
        private val REGEX_IMAGE_SIZE_SUFFIX by lazy {
            Regex("""-\d+x\d+(?=\.[A-Za-z0-9]+$)""")
        }
    }
}
