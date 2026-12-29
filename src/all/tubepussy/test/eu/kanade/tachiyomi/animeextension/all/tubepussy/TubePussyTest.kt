package eu.kanade.tachiyomi.animeextension.all.tubepussy

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TubePussyTest {

    private val baseUrl = "https://www.example.test"

    @Test
    fun `url builders handle popular, latest, top rated, and search pagination`() {
        assertEquals(
            "https://www.example.test/most-popular/",
            TubePussy.buildSectionUrl(baseUrl, TubePussy.SECTION_POPULAR, 1).toString(),
        )
        assertEquals(
            "https://www.example.test/latest-updates/3/",
            TubePussy.buildSectionUrl(baseUrl, TubePussy.SECTION_LATEST, 3).toString(),
        )
        assertEquals(
            "https://www.example.test/search/sample/",
            TubePussy.buildSearchUrl(baseUrl, " sample ", 1).toString(),
        )
        assertEquals(
            "https://www.example.test/search/sample/2/",
            TubePussy.buildSearchUrl(baseUrl, "sample", 2).toString(),
        )
    }

    @Test
    fun `parseListingData reads primary container, lazy data-original, deduplicates, and checks next page`() {
        val html = """
            <html><body>
              <div id="list_videos_latest_videos_list_items">
                <div class="thumb thumb_rel item">
                  <a href="https://www.example.test/item-alpha/" title="Item Alpha">
                    <div class="img-holder">
                      <img src="data:image/gif;base64,AAA" data-original="https://www.example.test/contents/videos_screenshots/1/100/640x360/1.jpg" alt="Alt Alpha">
                    </div>
                  </a>
                </div>
                <div class="thumb thumb_rel item">
                  <a href="/item-alpha/" title="Item Alpha Dup">
                    <img src="https://www.example.test/contents/videos_screenshots/1/100/640x360/2.jpg">
                  </a>
                </div>
                <div class="thumb thumb_rel item">
                  <a href="/item-beta/" title="Item Beta">
                    <img src="https://www.example.test/contents/videos_screenshots/1/101/640x360/1.jpg">
                  </a>
                </div>
              </div>
              <div id="list_videos_recommended_videos_items">
                <div class="item">
                  <a href="/rec-ignored/" title="Recommended Should Be Ignored">
                    <img src="https://www.example.test/rec.jpg">
                  </a>
                </div>
              </div>
              <div class="pagination" id="list_videos_latest_videos_list_pagination">
                <a class='next' href="/latest-updates/2/">Proximo</a>
              </div>
            </body></html>
        """.trimIndent()

        val page = TubePussy.parseListingData(Jsoup.parse(html, baseUrl), baseUrl)
        assertEquals(2, page.items.size)
        assertTrue(page.hasNextPage)
        assertEquals("/item-alpha/", page.items[0].url)
        assertEquals("Item Alpha", page.items[0].title)
        assertEquals("https://www.example.test/contents/videos_screenshots/1/100/preview.jpg", page.items[0].thumbnailUrl)
        assertEquals("/item-beta/", page.items[1].url)
    }

    @Test
    fun `parseListingData returns empty page when empty-content appears despite recommended videos`() {
        val html = """
            <html><body>
              <div id="list_videos_videos_list_search_result_items">
                <div class="empty-content">No videos found.</div>
              </div>
              <div id="list_videos_recommended_videos_items">
                <div class="item"><a href="/rec-1/" title="Rec 1"><img src="https://www.example.test/r1.jpg"></a></div>
              </div>
            </body></html>
        """.trimIndent()

        val page = TubePussy.parseListingData(Jsoup.parse(html, baseUrl), baseUrl)
        assertTrue(page.items.isEmpty())
        assertFalse(page.hasNextPage)
    }

    @Test
    fun `parseDetail extracts preview_url cover, tags, and sorted KVS flashvar streams skipping protected urls`() {
        val html = """
            <html>
              <head>
                <meta property="og:title" content="OG Title">
                <meta name="description" content="Synthetic summary text">
              </head>
              <body>
                <h1 class="title">Sample Video Title</h1>
                <div class="tp-video-tags">
                  <a class="btn" href="/tags/alpha/">Alpha</a>
                  <a class="btn" href="/tags/beta/">Beta</a>
                  <a class="btn" href="/tags/alpha/">Alpha</a>
                </div>
                <script>
                  var flashvars = {
                    video_url: 'https://www.example.test/get_file/1/abc/100/100v480.mp4/',
                    video_url_text: 'SD',
                    video_alt_url: 'https://www.example.test/get_file/1/abc/100/100v720.mp4/',
                    video_alt_url_text: 'HD',
                    video_alt_url2: 'function/0/protected',
                    preview_url: 'https://www.example.test/contents/videos_screenshots/1/100/preview.jpg'
                  };
                </script>
              </body>
            </html>
        """.trimIndent()

        val parsed = TubePussy.parseDetail(
            document = Jsoup.parse(html, baseUrl),
            fallbackUrl = "/sample-video/",
            fallbackTitle = "Card Title",
            fallbackThumbnailUrl = "https://www.example.test/contents/videos_screenshots/1/100/640x360/1.jpg",
            baseUrl = baseUrl,
        )

        assertEquals("Sample Video Title", parsed.details.title)
        assertEquals("https://www.example.test/contents/videos_screenshots/1/100/preview.jpg", parsed.details.thumbnailUrl)
        assertEquals("Alpha, Beta", parsed.details.genre)
        assertEquals("Synthetic summary text", parsed.details.description)
        assertEquals(2, parsed.streams.size)
        assertEquals("https://www.example.test/get_file/1/abc/100/100v720.mp4/", parsed.streams[0].url)
        assertEquals("720p (HD)", parsed.streams[0].label)
        assertEquals("480p (SD)", parsed.streams[1].label)
    }

    @Test
    fun `detailCache returns hit before TTL and expires after TTL`() {
        var now = 1000L
        val cache = TubePussy.DetailCache(maxEntries = 2, ttlMs = 5000L, clockMs = { now })
        val dummy = TubePussy.CachedDetail(
            details = TubePussy.ParsedDetails("/v1/", "One", null, null, ""),
            streams = emptyList(),
        )
        cache.put("/v1/", dummy)
        assertEquals(dummy, cache.get("/v1/"))
        now = 6001L
        assertNull(cache.get("/v1/"))
    }

    @Test
    fun `upgradeThumbnailUrl upgrades preset screenshots to preview jpg and preserves unknown urls`() {
        assertEquals(
            "https://www.example.test/contents/videos_screenshots/39000/39864/preview.jpg",
            TubePussy.upgradeThumbnailUrl("https://www.example.test/contents/videos_screenshots/39000/39864/640x360/1.jpg"),
        )
        assertEquals(
            "https://www.example.test/contents/videos_screenshots/39000/39864/preview.jpg",
            TubePussy.upgradeThumbnailUrl("https://www.example.test/contents/videos_screenshots/39000/39864/320x180/4.jpg?v=2"),
        )
        assertEquals(
            "https://www.example.test/other/custom-cover.webp",
            TubePussy.upgradeThumbnailUrl("https://www.example.test/other/custom-cover.webp"),
        )
    }

    @Test
    fun `build gradle declares NSFW content warning, all language, and version 1`() {
        val gradleFile = listOf(File("build.gradle.kts"), File("src/all/tubepussy/build.gradle.kts"))
            .firstOrNull(File::exists)
        val content = checkNotNull(gradleFile) { "build.gradle.kts not found" }.readText()
        assertTrue(content.contains("contentWarning = ContentWarning.NSFW"))
        assertTrue(content.contains("""lang = "all""""))
        assertTrue(content.contains("""libVersion = "16""""))
        assertTrue(content.contains("versionCode = 1"))
    }
}
