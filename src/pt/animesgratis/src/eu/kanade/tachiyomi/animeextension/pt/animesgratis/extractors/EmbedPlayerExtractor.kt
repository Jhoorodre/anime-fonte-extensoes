package eu.kanade.tachiyomi.animeextension.pt.animesgratis.extractors

import android.util.Log
import aniyomi.lib.playlistutils.PlaylistUtils
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.network.GET
import okhttp3.Headers
import okhttp3.OkHttpClient

class EmbedPlayerExtractor(private val client: OkHttpClient, private val headers: Headers) {
    private val tag by lazy { javaClass.simpleName }
    private val playlistUtils by lazy { PlaylistUtils(client, headers) }

    fun videosFromUrl(url: String, name: String): List<Video> {
        val pageHeaders = headers.newBuilder().set("Referer", url).build()
        val body = client.newCall(GET(url, pageHeaders)).execute().use { it.body.string() }
        val streams = parseStreams(body)
        if (streams.isNullOrEmpty()) {
            Log.w(tag, "No streams found in embed page: $url")
            return emptyList()
        }
        return streams.flatMap { (videoUrl, label) ->
            val quality = if (label.isBlank()) name else "$name - $label"
            videosFromStreamUrl(videoUrl, quality, url, pageHeaders)
        }
    }

    private fun videosFromStreamUrl(videoUrl: String, quality: String, referer: String, pageHeaders: Headers): List<Video> {
        if (isM3u8Url(videoUrl)) {
            return runCatching {
                playlistUtils.extractFromHls(
                    playlistUrl = videoUrl,
                    referer = referer,
                    videoNameGen = { hlsQuality -> if (hlsQuality.equals("Video", true)) quality else "$quality - $hlsQuality" },
                )
            }.onFailure { Log.e(tag, "Failed to expand HLS playlist: $videoUrl", it) }
                .getOrElse { listOf(Video(videoUrl = videoUrl, videoTitle = quality, headers = pageHeaders)) }
        }
        return listOf(Video(videoUrl = videoUrl, videoTitle = quality, headers = pageHeaders))
    }

    companion object {
        private val LABEL_REGEX by lazy { Regex("""label.*?:\s*"([^"]+)"""") }
        private val M3U8_REGEX by lazy { Regex("""\.m3u8($|\?|#)""", RegexOption.IGNORE_CASE) }
        private val DIRECT_VAR_V_REGEX by lazy { Regex("""var\s+V\s*=\s*"([^"]+)"""") }

        internal fun parseStreams(body: String): List<Pair<String, String>>? = parseJwPlayer(body) ?: parsePlayerJs(body) ?: parseDirectVarV(body)

        internal fun parseJwPlayer(body: String): List<Pair<String, String>>? = when {
            "file: jw.file" in body -> {
                val videoUrl = body.substringAfter("file").substringAfter(":\"")
                    .substringBefore('"').replace("\\", "").let(::normalizeStreamUrl)
                    .takeIf(String::isNotBlank) ?: return null
                listOf(videoUrl to "")
            }
            "sources: [" in body -> body.substringAfter("sources: [").substringBefore("]")
                .split("{").drop(1).mapNotNull {
                    val label = LABEL_REGEX.find(it)?.groupValues?.get(1).orEmpty()
                    val videoUrl = it.substringAfter("file").substringAfter(":")
                        .substringAfter('"').substringBefore('"').replace("\\", "")
                        .let(::normalizeStreamUrl).takeIf(String::isNotBlank) ?: return@mapNotNull null
                    videoUrl to label
                }.takeIf(List<Pair<String, String>>::isNotEmpty)
            else -> null
        }

        internal fun parsePlayerJs(body: String): List<Pair<String, String>>? {
            if ("Playerjs({" !in body) return null
            return body.substringAfter("Playerjs({").substringAfter("file:\"")
                .substringBefore("\"").split(",").mapNotNull {
                    val videoUrl = it.substringAfter("]").trim().let(::normalizeStreamUrl)
                    if (videoUrl.isBlank()) return@mapNotNull null
                    videoUrl to it.substringAfter("[", "").substringBefore("]")
                }.takeIf(List<Pair<String, String>>::isNotEmpty)
        }

        internal fun parseDirectVarV(body: String): List<Pair<String, String>>? {
            val videoUrl = DIRECT_VAR_V_REGEX.find(body)?.groupValues?.get(1)
                ?.replace("\\", "")
                ?.let(::normalizeStreamUrl)
                ?.takeIf(String::isNotBlank) ?: return null
            return listOf(videoUrl to "")
        }

        internal fun isM3u8Url(url: String) = M3U8_REGEX.containsMatchIn(url) ||
            url.contains("application/vnd.apple.mpegurl", true) ||
            url.contains("mpegurl", true)

        internal fun normalizeStreamUrl(url: String) = if (url.startsWith("//")) "https:$url" else url
    }
}
