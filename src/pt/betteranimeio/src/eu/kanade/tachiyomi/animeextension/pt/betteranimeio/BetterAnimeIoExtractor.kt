package eu.kanade.tachiyomi.animeextension.pt.betteranimeio

import aniyomi.lib.bloggerextractor.BloggerExtractor
import eu.kanade.tachiyomi.animesource.model.Video
import kotlinx.coroutines.CancellationException
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okio.ByteString.Companion.decodeBase64

class BetterAnimeIoExtractor(
    client: OkHttpClient,
    private val bloggerVideosProvider: suspend (url: String, headers: Headers) -> List<Video> = { url, headers ->
        BloggerExtractor(client).videosFromUrl(url, headers)
    },
) {
    suspend fun extractVideos(encodedSource: String, headers: Headers = Headers.EMPTY): List<Video> {
        val bloggerUrl = decodeBloggerUrl(encodedSource) ?: return emptyList()
        return extractVideosFromBloggerUrl(bloggerUrl, headers)
    }

    suspend fun extractVideosFromBloggerUrl(bloggerUrl: String, headers: Headers = Headers.EMPTY): List<Video> {
        val normalizedUrl = stripOrigin(bloggerUrl).takeIf(::isBloggerUrl) ?: return emptyList()
        return try {
            bloggerVideosProvider(normalizedUrl, headers)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    companion object {
        private val ORIGIN_REGEX = Regex("&origin=.*$", RegexOption.IGNORE_CASE)

        fun decodeBloggerUrl(encodedSource: String): String? {
            val trimmed = encodedSource.trim()
            if (trimmed.isEmpty()) return null

            if (isBloggerUrl(trimmed)) {
                return stripOrigin(trimmed)
            }

            val base64 = trimmed.replace(' ', '+')
            val decoded = base64.decodeBase64()?.utf8() ?: return null
            val tokenReal = decoded.reversed().trim()
            if (tokenReal.isEmpty() || tokenReal.any { it.isISOControl() }) return null

            val url = "https://www.blogger.com/video.g".toHttpUrl().newBuilder()
                .addQueryParameter("token", tokenReal)
                .build()
                .toString()

            return stripOrigin(url)
        }

        private fun stripOrigin(url: String): String = ORIGIN_REGEX.replace(url, "")

        private fun isBloggerUrl(url: String): Boolean {
            val host = url.toHttpUrlOrNull()?.host?.lowercase() ?: return false
            return host == "blogger.com" || host.endsWith(".blogger.com")
        }
    }
}
