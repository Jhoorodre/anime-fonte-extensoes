package eu.kanade.tachiyomi.animeextension.pt.betteranimeio

import eu.kanade.tachiyomi.animesource.model.Video
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.Headers
import okhttp3.OkHttpClient
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BetterAnimeIoExtractorTest {

    @Test
    fun `decodeBloggerUrl decodes reversed base64 source`() {
        val rawToken = "AD6v5dFakeToken12345_abc-XYZ"
        val encoded = rawToken.reversed().encodeUtf8().base64()

        val result = BetterAnimeIoExtractor.decodeBloggerUrl(encoded)

        assertEquals("https://www.blogger.com/video.g?token=$rawToken", result)
    }

    @Test
    fun `decodeBloggerUrl handles spaces and missing padding`() {
        val rawToken = "AD6v5dFake?Token+123"
        val encoded = rawToken.reversed().encodeUtf8().base64()
            .replace('+', ' ')
            .trimEnd('=')

        val result = BetterAnimeIoExtractor.decodeBloggerUrl(encoded)

        assertEquals("https://www.blogger.com/video.g?token=AD6v5dFake%3FToken%2B123", result)
    }

    @Test
    fun `decodeBloggerUrl strips origin from direct blogger url`() {
        val input = "https://www.blogger.com/video.g?token=AD6v5dDirect&origin=https://betteranime.io"

        val result = BetterAnimeIoExtractor.decodeBloggerUrl(input)

        assertEquals("https://www.blogger.com/video.g?token=AD6v5dDirect", result)
    }

    @Test
    fun `decodeBloggerUrl rejects blank invalid and non-blogger urls`() {
        assertNull(BetterAnimeIoExtractor.decodeBloggerUrl(""))
        assertNull(BetterAnimeIoExtractor.decodeBloggerUrl("   "))
        assertNull(BetterAnimeIoExtractor.decodeBloggerUrl("!!!not-base64!!!"))
        assertNull(BetterAnimeIoExtractor.decodeBloggerUrl("https://evil.example/video.g?token=x&blogger.com=1"))
    }

    @Test
    fun `extractVideos delegates decoded blogger url and headers to provider`() = runBlocking {
        val rawToken = "AD6v5dTestToken99"
        val encodedSource = rawToken.reversed().encodeUtf8().base64()
        val expectedHeaders = Headers.headersOf("User-Agent", "TestAgent", "Referer", "https://betteranime.io")
        val expectedVideos = listOf(
            Video(videoUrl = "https://rr1.googlevideo.com/videoplayback?itag=18", videoTitle = "Blogger - 360p"),
            Video(videoUrl = "https://rr1.googlevideo.com/videoplayback?itag=22", videoTitle = "Blogger - 720p"),
        )
        var capturedUrl: String? = null
        var capturedHeaders: Headers? = null

        val extractor = BetterAnimeIoExtractor(OkHttpClient()) { url, headers ->
            capturedUrl = url
            capturedHeaders = headers
            expectedVideos
        }

        val videos = extractor.extractVideos(encodedSource, expectedHeaders)

        assertEquals("https://www.blogger.com/video.g?token=$rawToken", capturedUrl)
        assertEquals(expectedHeaders, capturedHeaders)
        assertEquals(expectedVideos, videos)
    }

    @Test
    fun `extractVideosFromBloggerUrl strips origin and rejects non-blogger hosts`() = runBlocking {
        val capturedUrls = mutableListOf<String>()
        val extractor = BetterAnimeIoExtractor(OkHttpClient()) { url, _ ->
            capturedUrls.add(url)
            emptyList()
        }

        extractor.extractVideosFromBloggerUrl("https://www.blogger.com/video.g?token=ABC&origin=https://site.test")
        extractor.extractVideosFromBloggerUrl("https://evil.example/video.g?token=ABC")

        assertEquals(listOf("https://www.blogger.com/video.g?token=ABC"), capturedUrls)
    }

    @Test
    fun `extractVideos returns empty list on provider exception and invalid source`() = runBlocking {
        var calls = 0
        val throwingExtractor = BetterAnimeIoExtractor(OkHttpClient()) { _, _ ->
            calls++
            error("HTTP 500")
        }

        assertTrue(throwingExtractor.extractVideos("   ").isEmpty())
        assertEquals(0, calls)

        val encoded = "AD6v5dBroken".reversed().encodeUtf8().base64()
        assertTrue(throwingExtractor.extractVideos(encoded).isEmpty())
        assertEquals(1, calls)
    }

    @Test
    fun `extractVideosFromBloggerUrl rethrows CancellationException`() = runBlocking {
        val extractor = BetterAnimeIoExtractor(OkHttpClient()) { _, _ ->
            throw CancellationException("cancelled")
        }

        try {
            extractor.extractVideosFromBloggerUrl("https://www.blogger.com/video.g?token=ABC")
            fail("Expected CancellationException")
        } catch (_: CancellationException) {
            // Expected
        }
    }
}
