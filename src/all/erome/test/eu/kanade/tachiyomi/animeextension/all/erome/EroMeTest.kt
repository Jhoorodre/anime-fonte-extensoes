package eu.kanade.tachiyomi.animeextension.all.erome

import okhttp3.Headers
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EroMeTest {

    private val baseUrl = "https://www.example.test"

    @Test
    fun `url builders handle popular, latest, search, and sort`() {
        assertEquals(
            "https://www.example.test/explore",
            EroMe.buildExploreUrl(baseUrl, 1, EroMe.SORT_HOT).toString(),
        )
        assertEquals(
            "https://www.example.test/explore?page=3",
            EroMe.buildExploreUrl(baseUrl, 3, EroMe.SORT_HOT).toString(),
        )
        assertEquals(
            "https://www.example.test/explore/new",
            EroMe.buildExploreUrl(baseUrl, 1, EroMe.SORT_NEW).toString(),
        )
        assertEquals(
            "https://www.example.test/search?q=sample%20query",
            EroMe.buildSearchUrl(baseUrl, 1, " sample query ", EroMe.SORT_HOT).toString(),
        )
        assertEquals(
            "https://www.example.test/search?q=sample&o=new&page=2",
            EroMe.buildSearchUrl(baseUrl, 2, "sample", EroMe.SORT_NEW).toString(),
        )
    }

    @Test
    fun `parseListingData deduplicates items, handles lazy thumbnails, and detects next page`() {
        val html = """
            <html><body>
              <div id="albums">
                <div class="album" id="album-1">
                  <div class="album-thumbnail-container">
                    <a class="album-link" href="/a/ALPHA1">
                      <img class="album-thumbnail active" src="data://image/png;base64,AAA" data-rotate-src="https://s1.example.test/1/card/thumbs/alpha.jpg?v=1" alt="Fallback Alpha">
                    </a>
                  </div>
                  <div class="album-infos">
                    <a class="album-title" href="/a/ALPHA1">Album Alpha</a>
                    <span class="album-user">CreatorOne</span>
                  </div>
                </div>
                <div class="album" id="album-1-dup">
                  <a class="album-link" href="https://www.example.test/a/ALPHA1">
                    <img class="album-thumbnail active" src="https://s1.example.test/thumb/dup.jpg">
                  </a>
                  <a class="album-title" href="/a/ALPHA1">Album Alpha Duplicate</a>
                </div>
                <div class="album" id="album-2">
                  <a class="album-link" href="/a/BETA2">
                    <img class="album-thumbnail active" src="https://s2.example.test/2/card/thumbs/beta.jpg?v=2">
                  </a>
                  <a class="album-title" href="/a/BETA2">Album Beta</a>
                </div>
              </div>
              <ul class="pagination">
                <li class="page-item active"><span class="page-link">1</span></li>
                <li class="page-item"><a class="page-link" href="?page=2" rel="next">&raquo;</a></li>
              </ul>
            </body></html>
        """.trimIndent()

        val page = EroMe.parseListingData(Jsoup.parse(html, baseUrl), baseUrl)
        assertEquals(2, page.items.size)
        assertTrue(page.hasNextPage)

        assertEquals("/a/ALPHA1", page.items[0].url)
        assertEquals("Album Alpha", page.items[0].title)
        assertEquals("CreatorOne", page.items[0].author)
        assertEquals("https://s1.example.test/1/card/alpha.jpg", page.items[0].thumbnailUrl)

        assertEquals("/a/BETA2", page.items[1].url)
        assertEquals("Album Beta", page.items[1].title)
        assertEquals("https://s2.example.test/2/card/beta.jpg", page.items[1].thumbnailUrl)
    }

    @Test
    fun `parseListingData detects mobile link rel next and stops when missing`() {
        val htmlWithNext = """
            <html>
              <head><link rel="next" href="https://www.example.test/explore?page=2" /></head>
              <body>
                <div id="albums">
                  <div class="album" id="album-9">
                    <a class="album-link" href="/a/MOB1">
                      <img class="album-thumbnail active" src="https://s1.example.test/thumb/mob1.jpg">
                    </a>
                    <a class="album-title" href="/a/MOB1">Mobile Album</a>
                  </div>
                </div>
              </body>
            </html>
        """.trimIndent()
        val withNext = EroMe.parseListingData(Jsoup.parse(htmlWithNext, baseUrl), baseUrl)
        assertEquals(1, withNext.items.size)
        assertTrue(withNext.hasNextPage)

        val htmlLastPage = """
            <html>
              <head><link rel="canonical" href="https://www.example.test/explore?page=50" /></head>
              <body>
                <div id="albums">
                  <div class="album" id="album-10">
                    <a class="album-link" href="/a/MOB2">
                      <img class="album-thumbnail active" src="https://s1.example.test/thumb/mob2.jpg">
                    </a>
                    <a class="album-title" href="/a/MOB2">Last Page Album</a>
                  </div>
                </div>
              </body>
            </html>
        """.trimIndent()
        val lastPage = EroMe.parseListingData(Jsoup.parse(htmlLastPage, baseUrl), baseUrl)
        assertEquals(1, lastPage.items.size)
        assertFalse(lastPage.hasNextPage)
    }

    @Test
    fun `parseListingData returns empty page and false hasNextPage on no results`() {
        val html = """
            <html><body>
              <div class="col-md-12">No results</div>
            </body></html>
        """.trimIndent()

        val page = EroMe.parseListingData(Jsoup.parse(html, baseUrl), baseUrl)
        assertTrue(page.items.isEmpty())
        assertFalse(page.hasNextPage)
    }

    @Test
    fun `parseAnimeDetailsData reads og image, author, tags, and summary counts`() {
        val html = """
            <html>
              <head>
                <meta property="og:title" content="OG Title">
                <meta property="og:image" content="https://s1.example.test/covers/main.jpg">
              </head>
              <body>
                <h1 class="album-title-page">Synthetic Album Title</h1>
                <a id="user_name" href="/creator">SampleCreator</a>
                <p class="mt-10">
                  <a href="/search?q=alpha">Alpha</a>
                  <a href="/search?q=beta">Beta</a>
                  <a href="/search?q=alpha">Alpha</a>
                </p>
                <div class="media-group">
                  <img class="img-front" data-src="https://s1.example.test/img/1.jpg">
                </div>
                <div class="media-group">
                  <video id="player-101" class="player">
                    <source src="https://v1.example.test/101_720p.mp4" type="video/mp4">
                  </video>
                </div>
              </body>
            </html>
        """.trimIndent()

        val details = EroMe.parseAnimeDetailsData(
            document = Jsoup.parse(html, baseUrl),
            fallbackUrl = "/a/ALBUM1",
            fallbackTitle = "Card Title",
            fallbackThumbnailUrl = "https://s1.example.test/thumb/card.jpg",
            fallbackAuthor = null,
            baseUrl = baseUrl,
        )

        assertEquals("/a/ALBUM1", details.url)
        assertEquals("Synthetic Album Title", details.title)
        assertEquals("https://s1.example.test/img/1.jpg", details.thumbnailUrl)
        assertEquals("SampleCreator", details.author)
        assertEquals("Alpha, Beta", details.genre)
        assertEquals("Videos: 1 | Images: 1", details.description)
    }

    @Test
    fun `parseAnimeDetailsData falls back to lazy img-front when og image is missing`() {
        val html = """
            <html><body>
              <h1 class="album-title-page">Fallback Cover Album</h1>
              <div class="media-group">
                <img class="img-front" src="data://image/png;base64,AAA" data-src="//s9.example.test/img/lazy.jpg">
              </div>
            </body></html>
        """.trimIndent()

        val details = EroMe.parseAnimeDetailsData(
            document = Jsoup.parse(html, baseUrl),
            fallbackUrl = "/a/LAZY1",
            fallbackTitle = "",
            fallbackThumbnailUrl = null,
            fallbackAuthor = null,
            baseUrl = baseUrl,
        )
        assertEquals("https://s9.example.test/img/lazy.jpg", details.thumbnailUrl)
    }

    @Test
    fun `parseEpisodeData skips lightbox duplicates and orders episodes consistently`() {
        val html = """
            <html><body>
              <video id="player-lg-101" class="lg-video-object">
                <source src="https://v1.example.test/101_720p.mp4" type="video/mp4">
              </video>
              <video id="player-101" class="player">
                <source src="https://v1.example.test/101_720p.mp4" type="video/mp4" label="HD" res="720">
              </video>
              <video id="player-lg-202" class="lg-video-object">
                <source src="https://v2.example.test/202_480p.mp4" type="video/mp4">
              </video>
              <video id="player-202" class="player">
                <source src="https://v2.example.test/202_480p.mp4" type="video/mp4">
              </video>
            </body></html>
        """.trimIndent()

        val episodes = EroMe.parseEpisodeData(Jsoup.parse(html, baseUrl), "/a/MULTI1", baseUrl)
        assertEquals(2, episodes.size)
        assertEquals("/a/MULTI1#video=101", episodes[0].url)
        assertEquals("Video 1", episodes[0].name)
        assertEquals(1f, episodes[0].episodeNumber)
        assertEquals("/a/MULTI1#video=202", episodes[1].url)
        assertEquals("Video 2", episodes[1].name)
        assertEquals(2f, episodes[1].episodeNumber)
    }

    @Test
    fun `parseEpisodeData returns empty list for photo-only album without crashing`() {
        val html = """
            <html><body>
              <h1 class="album-title-page">Photos Only</h1>
              <div class="media-group">
                <img class="img-front" src="https://s1.example.test/photos/p1.jpg">
              </div>
              <div class="media-group">
                <img class="img-front" src="https://s1.example.test/photos/p2.jpg">
              </div>
            </body></html>
        """.trimIndent()

        val episodes = EroMe.parseEpisodeData(Jsoup.parse(html, baseUrl), "/a/PHOTO1", baseUrl)
        assertTrue(episodes.isEmpty())
    }

    @Test
    fun `parseEpisodeVideos sorts qualities descending and attaches referer headers`() {
        val html = """
            <html><body>
              <video id="player-101" class="player">
                <source src="https://v1.example.test/101_480p.mp4" type="video/mp4" label="SD" res="480">
                <source src="https://v1.example.test/101_1080p.mp4" type="video/mp4">
                <source src="https://v1.example.test/101_720p.mp4" type="video/mp4" label="HD" res="720">
              </video>
              <video id="player-202" class="player">
                <source src="https://v2.example.test/202.mp4" type="video/mp4">
              </video>
            </body></html>
        """.trimIndent()

        val reqHeaders = Headers.Builder()
            .add("Referer", "$baseUrl/")
            .add("Origin", baseUrl)
            .build()

        val videos = EroMe.parseEpisodeVideos(Jsoup.parse(html, baseUrl), "/a/MULTI1#video=101", baseUrl, reqHeaders)
        assertEquals(3, videos.size)
        assertEquals("https://v1.example.test/101_1080p.mp4", videos[0].videoUrl)
        assertEquals("1080p", videos[0].videoTitle)
        assertEquals("720p (HD)", videos[1].videoTitle)
        assertEquals("480p (SD)", videos[2].videoTitle)
        videos.forEach { video ->
            assertEquals("$baseUrl/", video.headers?.get("Referer"))
            assertEquals(baseUrl, video.headers?.get("Origin"))
        }

        val second = EroMe.parseEpisodeVideos(Jsoup.parse(html, baseUrl), "/a/MULTI1#video=202", baseUrl, reqHeaders)
        assertEquals(1, second.size)
        assertEquals("https://v2.example.test/202.mp4", second[0].videoUrl)
        assertEquals("MP4", second[0].videoTitle)
    }

    @Test
    fun `upgradeThumbnailUrl strips thumbs segment and query string`() {
        assertEquals(
            "https://s1.example.test/999/abc/cover.jpg",
            EroMe.upgradeThumbnailUrl("https://s1.example.test/999/abc/thumbs/cover.jpg?v=12345"),
        )
        assertEquals(
            "https://s1.example.test/999/abc/full.jpg?v=999",
            EroMe.upgradeThumbnailUrl("https://s1.example.test/999/abc/full.jpg?v=999"),
        )
    }

    @Test
    fun `albumCache returns hit before TTL and expires after TTL`() {
        var now = 1000L
        val cache = EroMe.AlbumCache(maxEntries = 2, ttlMs = 5000L, clockMs = { now })
        val dummy = EroMe.CachedAlbum(
            details = EroMe.ParsedAlbumDetails(
                url = "/a/1",
                title = "One",
                thumbnailUrl = null,
                author = null,
                genre = null,
                description = "",
            ),
            episodes = emptyList(),
            videos = emptyList(),
        )
        cache.put("/a/1", dummy)
        assertEquals(dummy, cache.get("/a/1"))
        now = 6001L
        assertEquals(null, cache.get("/a/1"))
    }

    @Test
    fun `parseAlbum handles mixed album with upgraded cover and video episodes only`() {
        val html = """
            <html>
              <head><meta property="og:image" content="https://s1.example.test/1/M1/thumbs/og.jpg?v=1"></head>
              <body>
                <h1 class="album-title-page">Mixed Album</h1>
                <div class="media-group"><img class="img-front" src="https://s1.example.test/1/M1/p1.jpg"></div>
                <div class="media-group">
                  <video id="player-10" class="player">
                    <source src="https://v1.example.test/1/M1/v1_720p.mp4" type="video/mp4">
                  </video>
                </div>
              </body>
            </html>
        """.trimIndent()
        val parsed = EroMe.parseAlbum(
            document = Jsoup.parse(html, baseUrl),
            fallbackUrl = "/a/M1",
            fallbackTitle = "Mixed",
            fallbackThumbnailUrl = "https://s1.example.test/1/M1/thumbs/card.jpg?v=2",
            fallbackAuthor = null,
            albumUrl = "/a/M1",
            baseUrl = baseUrl,
        )
        assertEquals("https://s1.example.test/1/M1/p1.jpg", parsed.details.thumbnailUrl)
        assertEquals("Videos: 1 | Images: 1", parsed.details.description)
        assertEquals(1, parsed.episodes.size)
        assertEquals(1, parsed.videos.size)
    }

    @Test
    fun `build gradle declares NSFW content warning and all language`() {
        val gradleFile = listOf(File("build.gradle.kts"), File("src/all/erome/build.gradle.kts"))
            .firstOrNull(File::exists)
        val content = checkNotNull(gradleFile) { "build.gradle.kts not found" }.readText()
        assertTrue(content.contains("contentWarning = ContentWarning.NSFW"))
        assertTrue(content.contains("""lang = "all""""))
        assertTrue(content.contains("""libVersion = "16""""))
    }
}
