package eu.kanade.tachiyomi.animeextension.pt.animexhd

import android.content.SharedPreferences
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.Video
import okhttp3.Headers
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import sun.misc.Unsafe
import java.lang.reflect.Proxy

class AnimeXHDTest {

    private fun fakePrefs(stored: Map<String, String> = emptyMap()): SharedPreferences = Proxy.newProxyInstance(
        SharedPreferences::class.java.classLoader,
        arrayOf(SharedPreferences::class.java),
    ) { _, method, args ->
        when (method.name) {
            "getString" -> stored[args[0] as String] ?: (args[1] as? String)
            "getBoolean" -> args[1] as Boolean
            "getInt" -> args[1] as Int
            "getLong" -> args[1] as Long
            "getFloat" -> args[1] as Float
            "contains" -> stored.containsKey(args[0] as String)
            "getAll" -> stored
            else -> null
        }
    } as SharedPreferences

    private class TestAnimeXHD : AnimeXHD() {
        override val name: String get() = "AnimeXHD"
        override val lang: String get() = "pt-BR"
        override val baseUrl: String get() = "https://animexhd.xyz"
        override val id: Long get() = 2L
        override val preferences: SharedPreferences get() = testPrefsProvider()
        fun sortVideosForTest(videos: List<Video>): List<Video> = videos.sortVideos()
        fun prefValuesForTest(): List<String> = listOf(
            prefQualityKey,
            prefQualityDefault,
            videoSortPrefKey,
            videoSortPrefDefault,
        )
    }

    private fun allocateSource(prefs: SharedPreferences = fakePrefs()): TestAnimeXHD {
        testPrefsProvider = { prefs }
        val field = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }
        val unsafe = field.get(null) as Unsafe
        return unsafe.allocateInstance(TestAnimeXHD::class.java) as TestAnimeXHD
    }

    @Test
    fun `quality preference properties are safe before subclass init`() {
        val source = allocateSource()

        assertEquals(
            listOf("quality_selection", "best", "quality_selection", "best"),
            source.prefValuesForTest(),
        )
    }

    @Test
    fun `sortHosters does not throw NPE on initialized DooPlay subclass`() {
        val source = allocateSource()
        val hosters = listOf(
            Hoster(hosterUrl = "https://animexhd.xyz/ep1#1", hosterName = "Legendado"),
            Hoster(hosterUrl = "https://animexhd.xyz/ep1#2", hosterName = "Dublado"),
        )

        val sorted = with(source) { hosters.sortHosters() }

        assertEquals(listOf("Legendado", "Dublado"), sorted.map { it.hosterName })
    }

    @Test
    fun `sortVideos prefers highest resolution when default is best`() {
        val source = allocateSource()
        val videos = listOf(
            Video(
                videoUrl = "https://rr1.googlevideo.com/videoplayback?itag=18",
                videoTitle = "Blogger - Legendado - 360p",
            ),
            Video(
                videoUrl = "https://rr1.googlevideo.com/videoplayback?itag=22",
                videoTitle = "Blogger - Legendado - 720p",
            ),
        )

        val sorted = source.sortVideosForTest(videos)

        assertEquals(
            listOf("Blogger - Legendado - 720p", "Blogger - Legendado - 360p"),
            sorted.map { it.videoTitle },
        )
    }

    @Test
    fun `upgradeTmdbImageUrl upgrades w92 and w185 to w500 and preserves original`() {
        assertEquals(
            "https://image.tmdb.org/t/p/w500/c9Fe03wMgDxY88RpKLTeG20OSGW.jpg",
            AnimeXHD.upgradeTmdbImageUrl("https://image.tmdb.org/t/p/w92/c9Fe03wMgDxY88RpKLTeG20OSGW.jpg"),
        )
        assertEquals(
            "https://image.tmdb.org/t/p/w500/loQnGx81zO3RDf1VmNiGZf60mCg.jpg",
            AnimeXHD.upgradeTmdbImageUrl("https://image.tmdb.org/t/p/w185/loQnGx81zO3RDf1VmNiGZf60mCg.jpg"),
        )
        assertEquals(
            "https://media.themoviedb.org/t/p/w500/abc.jpg",
            AnimeXHD.upgradeTmdbImageUrl("https://media.themoviedb.org/t/p/w154/abc.jpg"),
        )
        assertEquals(
            "https://image.tmdb.org/t/p/original/7yMFXciYDcMle8BjbCsrZ8aqHtw.jpg",
            AnimeXHD.upgradeTmdbImageUrl("https://image.tmdb.org/t/p/original/7yMFXciYDcMle8BjbCsrZ8aqHtw.jpg"),
        )
        assertEquals(
            "https://animexhd.xyz/wp-content/uploads/2025/01/cover.jpg",
            AnimeXHD.upgradeTmdbImageUrl("https://animexhd.xyz/wp-content/uploads/2025/01/cover.jpg"),
        )
        assertNull(AnimeXHD.upgradeTmdbImageUrl("  "))
        assertNull(AnimeXHD.upgradeTmdbImageUrl(null))
    }

    @Test
    fun `extractCoverFromDocument reads poster image and upgrades tmdb size`() {
        val source = allocateSource()
        val doc = Jsoup.parse(
            """
            <html><body>
              <div class="sheader">
                <div class="poster">
                  <img itemprop="image" src="https://image.tmdb.org/t/p/w185/loQnGx81zO3RDf1VmNiGZf60mCg.jpg" alt="PSYCHO-PASS: Providence">
                </div>
              </div>
            </body></html>
            """.trimIndent(),
            "https://animexhd.xyz/filmes/psycho-pass-providence/",
        )

        assertEquals(
            "https://image.tmdb.org/t/p/w500/loQnGx81zO3RDf1VmNiGZf60mCg.jpg",
            source.extractCoverFromDocument(doc),
        )
    }

    @Test
    fun `extractCoverFromDocument falls back to og image and handles blank data-src`() {
        val source = allocateSource()
        val lazyDoc = Jsoup.parse(
            """
            <html><head>
              <meta property="og:image" content="https://image.tmdb.org/t/p/w92/fallback.jpg">
            </head><body>
              <div class="sheader">
                <div class="poster">
                  <img data-src="" src="/wp-content/uploads/local.jpg">
                </div>
              </div>
            </body></html>
            """.trimIndent(),
            "https://animexhd.xyz/animes/exemplo/",
        )
        assertEquals("https://animexhd.xyz/wp-content/uploads/local.jpg", source.extractCoverFromDocument(lazyDoc))

        val metaOnlyDoc = Jsoup.parse(
            """
            <html><head>
              <meta property="og:image" content="https://image.tmdb.org/t/p/w92/fallback.jpg">
            </head><body></body></html>
            """.trimIndent(),
            "https://animexhd.xyz/animes/exemplo/",
        )
        assertEquals("https://image.tmdb.org/t/p/w500/fallback.jpg", source.extractCoverFromDocument(metaOnlyDoc))
    }

    @Test
    fun `MyEmbedExtractor sets iframe fetch metadata headers and playerflix fallback`() {
        val base = Headers.Builder().add("Referer", "https://animexhd.xyz/").build()
        val embed = MyEmbedExtractor.buildEmbedHeaders(base)

        assertEquals("https://animexhd.xyz/", embed["Referer"])
        assertEquals("iframe", embed["Sec-Fetch-Dest"])
        assertEquals("navigate", embed["Sec-Fetch-Mode"])
        assertEquals("cross-site", embed["Sec-Fetch-Site"])

        assertEquals(
            "https://playerflix.ink/serie/77939/1/1",
            MyEmbedExtractor.directPlayerflixFallback("https://myembed.biz/serie/77939/1/1")?.toString(),
        )
        assertEquals(
            "https://playerflix.ink/filme/tt26224944",
            MyEmbedExtractor.directPlayerflixFallback("https://myembed.biz/filme/tt26224944")?.toString(),
        )
        assertNull(MyEmbedExtractor.directPlayerflixFallback("https://myembed.biz/serie/77939"))
        assertNull(MyEmbedExtractor.directPlayerflixFallback("https://other.example/serie/77939/1/1"))
    }

    companion object {
        private var testPrefsProvider: () -> SharedPreferences = { error("prefs not initialized") }
    }
}
