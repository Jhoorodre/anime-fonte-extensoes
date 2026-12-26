package eu.kanade.tachiyomi.animeextension.pt.animesonlinesnet

import eu.kanade.tachiyomi.animeextension.pt.animesonlinesnet.extractors.AniDriveExtractor
import okhttp3.Headers
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AniDriveExtractorTest {

    @Test
    fun `normalizeReferer enforces trailing slash and falls back to animesonlines cc`() {
        assertEquals("https://animesonlines.cc/", AniDriveExtractor.normalizeReferer("https://animesonlines.cc"))
        assertEquals("https://animesonlines.cc/", AniDriveExtractor.normalizeReferer("https://animesonlines.cc/"))
        assertEquals("https://animesonlines.cc/", AniDriveExtractor.normalizeReferer("   "))
        assertEquals("https://example.org/", AniDriveExtractor.normalizeReferer(" https://example.org "))
    }

    @Test
    fun `buildPlayerHeaders overrides stale net Referer and adds iframe navigation headers`() {
        val baseHeaders = Headers.Builder()
            .add("User-Agent", "TestAgent/1.0")
            .add("Referer", "https://animesonlines.net/")
            .build()

        val result = AniDriveExtractor.buildPlayerHeaders(baseHeaders, "https://animesonlines.cc")

        assertEquals("TestAgent/1.0", result["User-Agent"])
        assertEquals("https://animesonlines.cc/", result["Referer"])
        assertEquals("text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8", result["Accept"])
        assertEquals("iframe", result["Sec-Fetch-Dest"])
        assertEquals("navigate", result["Sec-Fetch-Mode"])
        assertEquals("cross-site", result["Sec-Fetch-Site"])
        assertEquals("1", result["Upgrade-Insecure-Requests"])
    }

    @Test
    fun `buildPlayerHeaders defaults Referer to animesonlines cc`() {
        val result = AniDriveExtractor.buildPlayerHeaders(Headers.Builder().build())
        assertEquals("https://animesonlines.cc/", result["Referer"])
    }

    @Test
    fun `buildVideoHeaders sets Origin and Referer from AniDrive page URL`() {
        val extractor = AniDriveExtractor(
            client = OkHttpClient(),
            headers = Headers.Builder().add("User-Agent", "TestAgent/1.0").build(),
            referer = "https://animesonlines.cc",
        )

        val videoHeaders = extractor.buildVideoHeaders("https://anidrive.click/token/3skudmhof78123i")

        assertEquals("https://anidrive.click/", videoHeaders["Referer"])
        assertEquals("https://anidrive.click", videoHeaders["Origin"])
        assertEquals("TestAgent/1.0", videoHeaders["User-Agent"])
    }

    @Test
    fun `extractVideosFromScript parses direct videoplayback sources with AniDrive headers`() {
        val extractor = AniDriveExtractor(
            client = OkHttpClient(),
            headers = Headers.Builder().add("User-Agent", "TestAgent/1.0").build(),
            referer = "https://animesonlines.cc",
        )
        val script = """
            window.AniDrivePlayerConfig={
                "sources":[
                    {"file":"https://redirector.googlevideo.com/videoplayback?expire=1798345128&itag=22","label":"720p"},
                    {"file":"https://redirector.googlevideo.com/videoplayback?expire=1798345128&itag=18","label":"360p"}
                ]
            };
        """.trimIndent()

        val videos = extractor.extractVideosFromScript(
            script = script,
            pageUrl = "https://anidrive.click/token/3skudmhof78123i",
            qualityPrefix = "AniDrive",
        )

        assertEquals(2, videos.size)
        assertEquals("AniDrive - 720p", videos[0].videoTitle)
        assertEquals("AniDrive - 360p", videos[1].videoTitle)
        assertTrue(videos[0].videoUrl.contains("videoplayback"))
        assertEquals("https://anidrive.click/", videos[0].headers?.get("Referer"))
        assertEquals("https://anidrive.click", videos[0].headers?.get("Origin"))
    }
}
