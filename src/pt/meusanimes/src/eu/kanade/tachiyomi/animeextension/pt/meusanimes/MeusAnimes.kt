package eu.kanade.tachiyomi.animeextension.pt.meusanimes

import aniyomi.lib.bloggerextractor.BloggerExtractor
import eu.kanade.tachiyomi.animesource.model.AnimeFilter
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.awaitSuccess
import keiyoushi.annotation.Source
import keiyoushi.utils.bodyString
import keiyoushi.utils.useAsJsoup
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.Response
import org.jsoup.nodes.Document
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

@Source
abstract class MeusAnimes : AnimeHttpSource() {

    override val supportsLatest = true

    override fun headersBuilder() = super.headersBuilder()
        .add("User-Agent", USER_AGENT)
        .add("Referer", "$baseUrl/")

    override fun popularAnimeRequest(page: Int): Request = GET(buildPagedUrl("$baseUrl/a/", page), headers)

    override fun popularAnimeParse(response: Response): AnimesPage {
        val document = response.useAsJsoup()
        val parsed = parseListingPage(document)
        return AnimesPage(parsed.items.map { it.toSAnime() }, parsed.hasNextPage)
    }

    override fun latestUpdatesRequest(page: Int): Request = GET(buildPagedUrl("$baseUrl/g/em-lancamento/", page), headers)

    override fun latestUpdatesParse(response: Response): AnimesPage = popularAnimeParse(response)

    override fun searchAnimeRequest(
        page: Int,
        query: String,
        filters: AnimeFilterList,
    ): Request {
        val trimmed = query.trim()
        if (trimmed.isNotEmpty()) {
            val encoded = URLEncoder.encode(trimmed, "UTF-8")
            val pageSegment = if (page > 1) "page/$page/" else ""
            return GET("$baseUrl/$pageSegment?s=$encoded", headers)
        }

        val genre = filters.filterIsInstance<GenreFilter>().firstOrNull()?.selectedValue.orEmpty()
        if (genre.isNotEmpty()) {
            return GET(buildPagedUrl("$baseUrl/g/$genre/", page), headers)
        }

        return popularAnimeRequest(page)
    }

    override fun searchAnimeParse(response: Response): AnimesPage {
        val document = response.useAsJsoup()
        val parsed = parseSearchOrListingPage(document)
        return AnimesPage(parsed.items.map { it.toSAnime() }, parsed.hasNextPage)
    }

    override fun getFilterList(): AnimeFilterList = AnimeFilterList(
        GenreFilter(),
    )

    override fun animeDetailsParse(response: Response): SAnime {
        val details = parseAnimeDetails(response.useAsJsoup())
        return SAnime.create().apply {
            title = details.title
            description = details.description
            genre = details.genres.takeIf { it.isNotEmpty() }?.joinToString(", ")
            status = details.status
            thumbnail_url = details.thumbnailUrl
            initialized = true
        }
    }

    override fun episodeListParse(response: Response): List<SEpisode> {
        val episodes = parseEpisodes(response.useAsJsoup())
        return episodes.mapIndexed { idx, ep ->
            SEpisode.create().apply {
                name = ep.name
                url = ep.url
                episode_number = (episodes.size - idx).toFloat()
                date_upload = ep.dateUpload
            }
        }
    }

    override fun seasonListParse(response: Response): List<SAnime> = throw UnsupportedOperationException()

    override fun hosterListParse(response: Response): List<Hoster> = throw UnsupportedOperationException()

    override suspend fun getHosterList(episode: SEpisode): List<Hoster> {
        val document = client.newCall(GET(baseUrl + episode.url, headers)).awaitSuccess().useAsJsoup()
        val iframes = document.select("iframe[src]")
            .mapNotNull { it.attr("abs:src").trim().takeIf(String::isNotBlank) }
            .distinct()

        val hosters = mutableListOf<Hoster>()
        val seenUrls = mutableSetOf<String>()

        fun addHoster(url: String, name: String, internalData: String = "") {
            val key = if (internalData.isNotEmpty()) "$url#$internalData" else url
            if (url.isNotBlank() && seenUrls.add(key)) {
                hosters.add(Hoster(hosterUrl = url, hosterName = name, internalData = internalData))
            }
        }

        for (iframeUrl in iframes) {
            val apiCall = buildGetVideoApiCall(iframeUrl)
            if (apiCall != null) {
                resolvePlayerApi(apiCall, hosters, seenUrls)
                continue
            }

            when {
                isBloggerUrl(iframeUrl) -> addHoster(iframeUrl, "Blogger")
                isVideoMeusDoramasUrl(iframeUrl) -> addHoster(iframeUrl, "Servidor")
                isDirectVideoUrl(iframeUrl) -> addHoster(iframeUrl, "Direct")
            }
        }

        return hosters
    }

    private fun resolvePlayerApi(
        apiCall: PlayerApiCall,
        hosters: MutableList<Hoster>,
        seenUrls: MutableSet<String>,
        allowWrapperExpansion: Boolean = true,
    ) {
        val apiHeaders = headersBuilder()
            .set("Referer", apiCall.referer)
            .build()
        val body = runCatching {
            client.newCall(GET(apiCall.apiUrl, apiHeaders)).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                resp.bodyString()
            }
        }.getOrNull() ?: return

        val resolved = parseGetVideoResponse(body) ?: return
        when (resolved) {
            is GetVideoResult.DirectList -> {
                val key = "${apiCall.apiUrl}#json"
                if (seenUrls.add(key)) {
                    hosters.add(
                        Hoster(
                            hosterUrl = apiCall.apiUrl,
                            hosterName = apiCall.serverName,
                            internalData = resolved.rawJson,
                        ),
                    )
                }
            }

            is GetVideoResult.Url -> {
                val url = resolved.url
                if (allowWrapperExpansion && isFsPlayerWrapperUrl(url)) {
                    val subCalls = expandFsPlayerWrapper(url)
                    for (subCall in subCalls) {
                        resolvePlayerApi(subCall, hosters, seenUrls, allowWrapperExpansion = false)
                    }
                    return
                }

                if (!seenUrls.add(url)) return
                when {
                    isBloggerUrl(url) -> hosters.add(Hoster(hosterUrl = url, hosterName = "Blogger (${apiCall.serverName})"))
                    isVideoMeusDoramasUrl(url) -> hosters.add(Hoster(hosterUrl = url, hosterName = apiCall.serverName))
                    isDirectVideoUrl(url) -> hosters.add(Hoster(hosterUrl = url, hosterName = apiCall.serverName))
                }
            }
        }
    }

    override suspend fun getVideoList(hoster: Hoster): List<Video> {
        val url = hoster.hosterUrl
        if (hoster.internalData.startsWith("[")) {
            return parseDirectJsonVideos(hoster.internalData, hoster.hosterName)
        }

        if (isBloggerUrl(url)) {
            val googleHeaders = Headers.Builder()
                .add("User-Agent", FIREFOX_USER_AGENT)
                .add("Referer", "https://youtube.googleapis.com/")
                .build()

            val extractor = BloggerExtractor(client)
            return runCatching {
                extractor.videosFromUrl(url, googleHeaders).map { video ->
                    Video(
                        videoUrl = video.videoUrl,
                        videoTitle = "${hoster.hosterName}: ${video.videoTitle}",
                        headers = googleHeaders,
                    )
                }
            }.getOrDefault(emptyList())
        }

        if (isVideoMeusDoramasUrl(url)) {
            val embedHeaders = headersBuilder()
                .set("Referer", "https://serv01.meusdoramas.club/")
                .build()
            val html = runCatching {
                client.newCall(GET(url, embedHeaders)).awaitSuccess().bodyString()
            }.getOrNull() ?: return emptyList()

            val nowEpochSec = System.currentTimeMillis() / 1000L
            return parseVideoMeusDoramasCandidates(html, nowEpochSec).map { candidate ->
                val videoHeaders = buildVideoHeaders(candidate.url)
                val label = candidate.label.ifBlank { "Auto" }
                Video(
                    videoUrl = candidate.url,
                    videoTitle = "${hoster.hosterName} - $label",
                    headers = videoHeaders,
                )
            }
        }

        if (isDirectVideoUrl(url)) {
            return listOf(
                Video(
                    videoUrl = url,
                    videoTitle = hoster.hosterName,
                    headers = buildVideoHeaders(url),
                ),
            )
        }

        return emptyList()
    }

    private fun ParsedAnime.toSAnime(): SAnime = SAnime.create().apply {
        title = this@toSAnime.title
        url = this@toSAnime.url
        thumbnail_url = this@toSAnime.thumbnailUrl
    }

    private class GenreFilter :
        AnimeFilter.Select<String>(
            "Gênero",
            GENRES.map { it.first }.toTypedArray(),
        ) {
        val selectedValue: String
            get() = GENRES[state].second
    }

    companion object {
        private const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
        private const val FIREFOX_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:146.0) Gecko/20100101 Firefox/146.0"

        private val WP_IMAGE_SIZE_REGEX = Regex("""-\d+x\d+(?=\.[a-zA-Z0-9]+(?:\?.*)?$)""")
        private val NUMERANDO_REGEX = Regex("""^\s*(\d+)\s*-\s*(\d+(?:\.\d+)?)\s*$""")
        private val SYNOPSIS_PREFIX_REGEX =
            Regex("""^Assistir\s+.*?\s+Todos\s+(?:os\s+)?Epis[oó]dios(?:\s+Online)?[,:\s-]*""", RegexOption.IGNORE_CASE)
        private val SERV_VIDEO_HASH_REGEX =
            Regex("""^https?://(serv\d*\.meusdoramas\.club)/#/video/(\d+)/(\d+)/(\d+)/?$""", RegexOption.IGNORE_CASE)
        private val ALL_CANDIDATES_REGEX =
            Regex("""var\s+allCandidates\s*=\s*(\[\s*\[.*?\]\s*\])\s*;""", RegexOption.DOT_MATCHES_ALL)
        private val SOURCES_ARRAY_REGEX =
            Regex(""""sources"\s*:\s*(\[\s*\{.*?\}\s*\])""", RegexOption.DOT_MATCHES_ALL)
        private val EPISODE_DATE_FORMAT = SimpleDateFormat("MMM. dd, yyyy", Locale.ENGLISH)
        private val AMZ_DATE_FORMAT = SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }

        private val UNSUPPORTED_HOSTS = listOf(
            "playerp2p.com",
            "p2pplay.online",
            "abyssplayer.com",
        )

        private val GENRES = listOf(
            "Todos" to "",
            "Em Lançamento" to "em-lancamento",
            "Legendado" to "legendado",
            "Dublado" to "dublado",
            "Ação" to "acao",
            "Animação" to "animacao",
            "Artes Marciais" to "artes-marciais",
            "Aventura" to "aventura",
            "Comédia" to "comedia",
            "Crime" to "crime",
            "Demônios" to "demonios",
            "Donghua" to "donghua",
            "Drama" to "drama",
            "Ecchi" to "ecchi",
            "Escolar" to "escolar",
            "Esporte" to "esporte",
            "Família" to "familia",
            "Fantasia" to "fantasia",
            "Faroeste" to "faroeste",
            "Ficção científica" to "ficcao-cientifica",
            "Harém" to "harem",
            "Histórico" to "historico",
            "Jogo" to "jogo",
            "Kids" to "kids",
            "Magia" to "magia",
            "Militar" to "militar",
            "Mistério" to "misterio",
            "Musical" to "musical",
            "Romance" to "romance",
            "Samurai" to "samurai",
            "Seinen" to "seinen",
            "Shoujo" to "shoujo",
            "Shounen" to "shounen",
            "Slice Of Life" to "slice-of-life",
            "Sobrenatural" to "sobrenatural",
            "Super Poderes" to "super-poderes",
            "Suspense" to "suspense",
            "Terror" to "terror",
        )

        internal data class ParsedAnime(
            val title: String,
            val url: String,
            val thumbnailUrl: String?,
        )

        internal data class ParsedPage(
            val items: List<ParsedAnime>,
            val hasNextPage: Boolean,
        )

        internal data class ParsedDetails(
            val title: String,
            val description: String,
            val genres: List<String>,
            val status: Int,
            val thumbnailUrl: String?,
        )

        internal data class ParsedEpisode(
            val name: String,
            val url: String,
            val season: Int,
            val episode: Float,
            val dateUpload: Long,
        )

        internal data class PlayerApiCall(
            val apiUrl: String,
            val referer: String,
            val serverName: String,
        )

        internal sealed class GetVideoResult {
            data class Url(val url: String) : GetVideoResult()
            data class DirectList(val rawJson: String) : GetVideoResult()
        }

        internal data class VideoCandidate(
            val url: String,
            val label: String,
        )

        internal fun buildPagedUrl(basePath: String, page: Int): String {
            val normalized = if (basePath.endsWith("/")) basePath else "$basePath/"
            return if (page > 1) "${normalized}page/$page/" else normalized
        }

        internal fun fullSizePosterUrl(url: String?): String? = url?.trim()
            ?.takeIf { it.isNotBlank() }
            ?.replace(WP_IMAGE_SIZE_REGEX, "")

        internal fun toRelativePath(rawUrl: String): String {
            val trimmed = rawUrl.trim()
            return trimmed.toHttpUrlOrNull()?.encodedPath ?: trimmed
        }

        internal fun hasNextPage(document: Document): Boolean = document.selectFirst("div.pagination i#nextpagination") != null ||
            document.selectFirst("div.pagination span.current + a.inactive") != null

        internal fun parseListingPage(document: Document): ParsedPage {
            val items = document.select("article.item.tvshows, article.item.movies").mapNotNull { el ->
                val link = el.selectFirst(".data h3 a, .poster a") ?: return@mapNotNull null
                val href = link.attr("href").takeIf { it.contains("/a/") } ?: return@mapNotNull null
                val img = el.selectFirst(".poster img")
                val title = el.selectFirst(".data h3 a")?.text()?.trim()
                    ?.takeIf { it.isNotBlank() }
                    ?: img?.attr("alt")?.trim().orEmpty()
                if (title.isBlank()) return@mapNotNull null

                ParsedAnime(
                    title = title,
                    url = toRelativePath(href),
                    thumbnailUrl = fullSizePosterUrl(img?.attr("src")),
                )
            }
            return ParsedPage(items = items, hasNextPage = hasNextPage(document))
        }

        internal fun parseSearchOrListingPage(document: Document): ParsedPage {
            val searchItems = document.select("div.result-item article")
            if (searchItems.isEmpty()) {
                return parseListingPage(document)
            }

            val items = searchItems.mapNotNull { el ->
                val link = el.selectFirst(".details .title a, .image a") ?: return@mapNotNull null
                val href = link.attr("href").takeIf { it.contains("/a/") } ?: return@mapNotNull null
                val title = el.selectFirst(".details .title a")?.text()?.trim()
                    ?.takeIf { it.isNotBlank() }
                    ?: el.selectFirst(".image img")?.attr("alt")?.trim().orEmpty()
                if (title.isBlank()) return@mapNotNull null

                val img = el.selectFirst(".image img")?.attr("src")
                ParsedAnime(
                    title = title,
                    url = toRelativePath(href),
                    thumbnailUrl = fullSizePosterUrl(img),
                )
            }
            return ParsedPage(items = items, hasNextPage = hasNextPage(document))
        }

        internal fun parseAnimeDetails(document: Document): ParsedDetails {
            val rawTitle = document.selectFirst(".sheader .data h1")?.text()?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: document.selectFirst("meta[property=og:title]")?.attr("content")?.trim().orEmpty()
            val title = rawTitle.removeSuffix(" Online").trim()

            val ogImage = document.selectFirst("meta[property=og:image]")?.attr("content")?.trim()
                ?.takeIf { it.isNotBlank() }
            val posterImg = fullSizePosterUrl(document.selectFirst(".sheader .poster img")?.attr("src"))
            val thumbnailUrl = ogImage ?: posterImg

            val allGenres = document.select(".sgeneros a")
                .map { it.text().trim() }
                .filter { it.isNotBlank() }
            val isOngoing = allGenres.any { it.equals("Em Lançamento", ignoreCase = true) }
            val genres = allGenres.filterNot { it.startsWith("Letra ", ignoreCase = true) }

            val hasEpisodes = document.select("#episodes ul.episodios li").isNotEmpty()
            val status = when {
                isOngoing -> SAnime.ONGOING
                hasEpisodes -> SAnime.COMPLETED
                else -> SAnime.UNKNOWN
            }

            val dateText = document.selectFirst(".sheader .extra span.date")?.text()?.trim()
            val rawSynopsis = document.select(".wp-content p")
                .map { it.text().trim() }
                .filter { it.isNotBlank() }
                .joinToString("\n\n")
                .replace(SYNOPSIS_PREFIX_REGEX, "")
                .trim()

            val description = buildString {
                if (!dateText.isNullOrBlank()) {
                    append("Lançamento: $dateText\n\n")
                }
                append(rawSynopsis.ifBlank { "Sinopse não disponível." })
            }

            return ParsedDetails(
                title = title,
                description = description,
                genres = genres,
                status = status,
                thumbnailUrl = thumbnailUrl,
            )
        }

        internal fun parseEpisodes(document: Document): List<ParsedEpisode> {
            val seasonContainers = document.select("#seasons .se-c")
            val parsed = mutableListOf<ParsedEpisode>()

            if (seasonContainers.isNotEmpty()) {
                for (container in seasonContainers) {
                    val containerSeason = container.selectFirst(".se-q .se-t")?.text()?.trim()?.toIntOrNull() ?: 1
                    parseEpisodeItems(container.select("ul.episodios li"), containerSeason, parsed)
                }
            } else {
                parseEpisodeItems(document.select("ul.episodios li"), 1, parsed)
            }

            val multiSeason = parsed.map { it.season }.distinct().size > 1
            return parsed
                .sortedWith(compareByDescending<ParsedEpisode> { it.season }.thenByDescending { it.episode })
                .map { ep ->
                    if (multiSeason) {
                        ep.copy(name = "T${ep.season} - ${ep.name}")
                    } else {
                        ep
                    }
                }
        }

        private fun parseEpisodeItems(
            items: List<org.jsoup.nodes.Element>,
            defaultSeason: Int,
            out: MutableList<ParsedEpisode>,
        ) {
            for (li in items) {
                val link = li.selectFirst(".episodiotitle a") ?: continue
                val href = link.attr("href").takeIf { it.isNotBlank() } ?: continue
                val rawTitle = link.text().trim().ifBlank { "Episódio" }
                val numerando = li.selectFirst(".numerando")?.text().orEmpty()
                val match = NUMERANDO_REGEX.matchEntire(numerando)
                val season = match?.groupValues?.get(1)?.toIntOrNull() ?: defaultSeason
                val episode = match?.groupValues?.get(2)?.toFloatOrNull() ?: 0f
                val dateUpload = parseEpisodeDate(li.selectFirst(".episodiotitle span.date")?.text())

                out.add(
                    ParsedEpisode(
                        name = rawTitle,
                        url = toRelativePath(href),
                        season = season,
                        episode = episode,
                        dateUpload = dateUpload,
                    ),
                )
            }
        }

        internal fun parseEpisodeDate(dateStr: String?): Long {
            if (dateStr.isNullOrBlank()) return 0L
            return runCatching {
                synchronized(EPISODE_DATE_FORMAT) {
                    EPISODE_DATE_FORMAT.parse(dateStr.trim())?.time ?: 0L
                }
            }.getOrDefault(0L)
        }

        internal fun buildGetVideoApiCall(iframeUrl: String): PlayerApiCall? {
            val match = SERV_VIDEO_HASH_REGEX.matchEntire(iframeUrl.trim()) ?: return null
            val host = match.groupValues[1]
            val tmdb = match.groupValues[2]
            val season = match.groupValues[3]
            val ep = match.groupValues[4]
            val serverLabel = when {
                host.startsWith("serv2") -> "Servidor 02"
                host.startsWith("serv3") -> "Servidor 03"
                else -> "Servidor 01"
            }
            return PlayerApiCall(
                apiUrl = "https://$host/posts/get-video.php?tmdb=$tmdb&season_number=$season&episode_number=$ep",
                referer = "https://$host/",
                serverName = serverLabel,
            )
        }

        internal fun isFsPlayerWrapperUrl(url: String): Boolean = url.contains(".meusdoramas.club/e/?", ignoreCase = true)

        internal fun expandFsPlayerWrapper(wrapperUrl: String): List<PlayerApiCall> {
            val httpUrl = wrapperUrl.toHttpUrlOrNull() ?: return emptyList()
            val paramToHost = listOf(
                Triple("a", "serv01.meusdoramas.club", "Servidor 01"),
                Triple("b", "serv2.meusdoramas.club", "Servidor 02"),
                Triple("c", "serv3.meusdoramas.club", "Servidor 03"),
            )
            return paramToHost.mapNotNull { (param, host, label) ->
                val raw = httpUrl.queryParameter(param)?.trim()?.trim('/') ?: return@mapNotNull null
                val parts = raw.split("/")
                if (parts.size < 3) return@mapNotNull null
                val tmdb = parts[0]
                val season = parts[1]
                val ep = parts[2]
                PlayerApiCall(
                    apiUrl = "https://$host/posts/get-video.php?tmdb=$tmdb&season_number=$season&episode_number=$ep",
                    referer = "https://$host/",
                    serverName = label,
                )
            }
        }

        internal fun parseGetVideoResponse(body: String): GetVideoResult? = runCatching {
            val json = Json.parseToJsonElement(body) as? JsonObject ?: return null
            val success = (json["success"] as? JsonPrimitive)?.booleanOrNull ?: false
            if (!success) return null
            when (val raw = json["videoUrl"]) {
                is JsonArray -> GetVideoResult.DirectList(raw.toString())
                is JsonPrimitive -> raw.contentOrNull?.trim()?.takeIf { it.isNotBlank() }?.let(GetVideoResult::Url)
                else -> null
            }
        }.getOrNull()

        internal fun parseVideoMeusDoramasCandidates(
            html: String,
            nowEpochSec: Long,
        ): List<VideoCandidate> {
            val candidates = mutableListOf<VideoCandidate>()
            val seen = mutableSetOf<String>()

            fun collectFromArray(arr: JsonArray) {
                for (element in arr) {
                    val obj = element as? JsonObject ?: continue
                    val fileUrl = (obj["file"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                    if (fileUrl.isBlank() || !fileUrl.startsWith("http")) continue
                    if (UNSUPPORTED_HOSTS.any { fileUrl.contains(it, ignoreCase = true) }) continue
                    if (isExpiredAmzSignedUrl(fileUrl, nowEpochSec)) continue
                    if (seen.add(fileUrl)) {
                        val label = (obj["label"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                        candidates.add(VideoCandidate(url = fileUrl, label = label))
                    }
                }
            }

            val allMatch = ALL_CANDIDATES_REGEX.find(html)
            if (allMatch != null) {
                runCatching {
                    val groups = Json.parseToJsonElement(allMatch.groupValues[1]) as? JsonArray ?: return@runCatching
                    for (group in groups) {
                        (group as? JsonArray)?.let(::collectFromArray)
                    }
                }
            }

            if (candidates.isEmpty()) {
                val srcMatch = SOURCES_ARRAY_REGEX.find(html)
                if (srcMatch != null) {
                    runCatching {
                        (Json.parseToJsonElement(srcMatch.groupValues[1]) as? JsonArray)?.let(::collectFromArray)
                    }
                }
            }

            return candidates
        }

        internal fun parseDirectJsonVideos(rawJson: String, serverName: String): List<Video> = runCatching {
            val arr = Json.parseToJsonElement(rawJson) as? JsonArray ?: return emptyList()
            arr.mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val fileUrl = (obj["file"] as? JsonPrimitive)?.contentOrNull?.trim()
                    ?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
                val label = (obj["label"] as? JsonPrimitive)?.contentOrNull?.trim()
                    ?.takeIf { it.isNotBlank() } ?: "Auto"
                Video(
                    videoUrl = fileUrl,
                    videoTitle = "$serverName - $label",
                    headers = buildVideoHeaders(fileUrl),
                )
            }
        }.getOrDefault(emptyList())

        internal fun isExpiredAmzSignedUrl(url: String, nowEpochSec: Long): Boolean {
            val httpUrl = url.toHttpUrlOrNull() ?: return false
            val dateStr = httpUrl.queryParameter("X-Amz-Date") ?: return false
            val expiresSec = httpUrl.queryParameter("X-Amz-Expires")?.toLongOrNull() ?: return false
            val signedAtEpochSec = runCatching {
                synchronized(AMZ_DATE_FORMAT) {
                    AMZ_DATE_FORMAT.parse(dateStr)?.time?.div(1000L)
                }
            }.getOrNull() ?: return false
            return nowEpochSec >= signedAtEpochSec + expiresSec
        }

        internal fun buildVideoHeaders(url: String): Headers {
            val builder = Headers.Builder().add("User-Agent", USER_AGENT)
            if (url.contains("uqload", ignoreCase = true)) {
                builder.add("Referer", "https://uqload.vc/")
            }
            return builder.build()
        }

        internal fun isBloggerUrl(url: String): Boolean = url.contains("blogger.com/video.g", ignoreCase = true)

        internal fun isVideoMeusDoramasUrl(url: String): Boolean = url.contains("video.meusdoramas.club/embed/", ignoreCase = true)

        internal fun isDirectVideoUrl(url: String): Boolean {
            val path = url.substringBefore('?').substringBefore('#').lowercase()
            return path.endsWith(".mp4") || path.endsWith(".m3u8")
        }
    }
}
