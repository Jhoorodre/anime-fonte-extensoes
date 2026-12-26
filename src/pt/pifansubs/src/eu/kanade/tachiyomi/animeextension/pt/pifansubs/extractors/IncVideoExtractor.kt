package eu.kanade.tachiyomi.animeextension.pt.pifansubs.extractors

import eu.kanade.tachiyomi.animesource.model.Video
import keiyoushi.network.get
import keiyoushi.utils.bodyString
import okhttp3.Headers
import okhttp3.OkHttpClient

/**
 * Extracts direct MP4 sources from Playerjs embeds served by fsst.online / csst.online
 * (which redirect to incvideo1.online and mirrors).
 */
class IncVideoExtractor(
    private val client: OkHttpClient,
    private val headers: Headers,
) {
    suspend fun videosFromUrl(url: String, prefix: String = "IncVideo - "): List<Video> {
        val response = client.get(url, headers)
        val pageUrl = response.request.url.toString()
        val html = response.bodyString()
        return parsePlayerJsVideos(html, pageUrl, headers, prefix)
    }

    companion object {
        private val FILE_REGEX = Regex("""file\s*:\s*["']([^"']+)["']""")
        private val SOURCE_ENTRY_REGEX = Regex("""(?:\[([^\]]+)\])?(https?://[^,"'\s]+)""")
        private val RESOLUTION_REGEX = Regex("""(\d{3,4})p""")

        fun isSupportedHost(host: String): Boolean {
            val normalized = host.lowercase()
            return normalized == "fsst.online" ||
                normalized.endsWith(".fsst.online") ||
                normalized == "csst.online" ||
                normalized.endsWith(".csst.online") ||
                "incvideo" in normalized
        }

        internal fun parsePlayerJsVideos(
            html: String,
            pageUrl: String,
            baseHeaders: Headers,
            prefix: String = "IncVideo - ",
        ): List<Video> {
            val streamHeaders = baseHeaders.newBuilder()
                .set("Referer", pageUrl)
                .build()

            val seen = mutableSetOf<String>()
            val videos = mutableListOf<Video>()

            FILE_REGEX.findAll(html).forEach { fileMatch ->
                val rawValue = fileMatch.groupValues[1]
                SOURCE_ENTRY_REGEX.findAll(rawValue).forEach { entry ->
                    val rawLabel = entry.groupValues[1].trim()
                    val videoUrl = entry.groupValues[2].trim()
                    if (!seen.add(videoUrl)) return@forEach

                    val resolution = RESOLUTION_REGEX.find(rawLabel)?.groupValues?.get(1)?.toIntOrNull()
                        ?: RESOLUTION_REGEX.find(videoUrl)?.groupValues?.get(1)?.toIntOrNull()
                    val quality = rawLabel.ifEmpty {
                        resolution?.let { "${it}p" } ?: "Video"
                    }

                    videos += Video(
                        videoUrl = videoUrl,
                        videoTitle = "$prefix$quality",
                        resolution = resolution,
                        headers = streamHeaders,
                    )
                }
            }

            return videos.sortedByDescending { it.resolution ?: 0 }
        }
    }
}
