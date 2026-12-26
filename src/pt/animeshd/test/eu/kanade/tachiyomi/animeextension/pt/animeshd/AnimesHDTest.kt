package eu.kanade.tachiyomi.animeextension.pt.animeshd

import android.content.SharedPreferences
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.Video
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sun.misc.Unsafe
import java.lang.reflect.Proxy

class AnimesHDTest {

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

    private class TestAnimesHD : AnimesHD() {
        override val name: String get() = "Animes HD"
        override val lang: String get() = "pt-BR"
        override val baseUrl: String get() = "https://animeshd.to"
        override val id: Long get() = 1L
        override val preferences: SharedPreferences get() = testPrefsProvider()
        fun sortVideosForTest(videos: List<Video>): List<Video> = videos.sortVideos()
        fun popularAnimeParseForTest(doc: Document): AnimesPage = popularAnimeParse(doc)
        fun popularAnimeSelectorForTest(): String = popularAnimeSelector()
        fun popularAnimeNextPageSelectorForTest(): String = popularAnimeNextPageSelector()
        fun searchAnimeParseForTest(doc: Document): AnimesPage = searchAnimeParse(doc)
        fun searchAnimeUrlForTest(page: Int, query: String, filters: AnimeFilterList): String = searchAnimeUrl(page, query, filters)
        fun prefValuesForTest(): List<String> = listOf(
            prefQualityKey,
            prefQualityDefault,
            videoSortPrefKey,
            videoSortPrefDefault,
        )
    }

    private fun allocateSource(prefs: SharedPreferences = fakePrefs()): TestAnimesHD {
        testPrefsProvider = { prefs }
        val field = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }
        val unsafe = field.get(null) as Unsafe
        val instance = unsafe.allocateInstance(TestAnimesHD::class.java) as TestAnimesHD
        AnimesHD::class.java.getDeclaredField("genres").apply { isAccessible = true }.set(instance, AnimesHD.DEFAULT_GENRES)
        return instance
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
            Hoster(hosterUrl = "https://animeshd.to/ep1#1", hosterName = "Legendado"),
            Hoster(hosterUrl = "https://animeshd.to/ep1#2", hosterName = "Dublado"),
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
    fun `popularAnimeParse selects archive items and excludes featured titles`() {
        val source = allocateSource()
        val html = """
            <html><body>
              <div id="featured-titles" class="items featured">
                <article class="item tvshows">
                  <div class="poster">
                    <img src="https://animeshd.to/featured.jpg" alt="Featured Only">
                    <a href="https://animeshd.to/animes/featured-only/"></a>
                  </div>
                </article>
              </div>
              <div id="archive-content" class="animation-2 items full">
                <article id="post-34739" class="item tvshows">
                  <div class="poster">
                    <img src="https://animeshd.to/wp-content/uploads/2026/01/cover-185x278.jpg" alt="Yoroi Shin Den Samurai Troopers">
                    <a href="https://animeshd.to/animes/yoroi-shin-den-samurai-troopers/"><div class="see play1"></div></a>
                  </div>
                </article>
              </div>
              <div class="pagination">
                <a class="arrow_pag" href="https://animeshd.to/animes/page/2/"><i id="nextpagination" class="fas fa-caret-right"></i></a>
              </div>
            </body></html>
        """.trimIndent()
        val doc = Jsoup.parse(html, "https://animeshd.to/animes/")

        val items = doc.select(source.popularAnimeSelectorForTest())
        assertEquals(1, items.size)
        assertEquals("Yoroi Shin Den Samurai Troopers", items[0].selectFirst("img")?.attr("alt"))
        assertEquals("https://animeshd.to/animes/yoroi-shin-den-samurai-troopers/", items[0].selectFirst("a")?.absUrl("href"))
        assertTrue(doc.selectFirst(source.popularAnimeNextPageSelectorForTest()) != null)
    }

    @Test
    fun `searchAnimeParse parses genre page without archive-content`() {
        val source = allocateSource()
        val htmlPage1 = """
            <html><body>
              <div class="items full">
                <article id="post-38097" class="item tvshows">
                  <div class="poster">
                    <img src="https://animeshd.to/wp-content/uploads/2026/07/2wvrWWiOzLstupoRkSgNdvShPGn-185x278.jpg" alt="Mebius Dust">
                    <a href="https://animeshd.to/animes/mebius-dust/"><div class="see play1"></div></a>
                  </div>
                </article>
                <article id="post-38098" class="item tvshows">
                  <div class="poster">
                    <img src="https://animeshd.to/wp-content/uploads/2026/07/tomb-185x278.jpg" alt="Tomb Raider King">
                    <a href="https://animeshd.to/animes/tomb-raider-king/"><div class="see play1"></div></a>
                  </div>
                </article>
              </div>
              <div class="pagination">
                <span>Página 1 de 9</span>
                <span class="current">1</span>
                <a class="arrow_pag" href="https://animeshd.to/generos/action-adventure/page/2/"><i id="nextpagination" class="fas fa-caret-right"></i></a>
              </div>
            </body></html>
        """.trimIndent()
        val htmlLastPage = """
            <html><body>
              <div class="items full">
                <article id="post-1" class="item tvshows">
                  <div class="poster">
                    <img src="https://animeshd.to/wp-content/uploads/2024/01/one-piece.jpg" alt="One Piece">
                    <a href="https://animeshd.to/animes/one-piece-gyojin-tou-hen/"><div class="see play1"></div></a>
                  </div>
                </article>
              </div>
            </body></html>
        """.trimIndent()

        val doc1 = Jsoup.parse(htmlPage1, "https://animeshd.to/generos/action-adventure/")
        val docLast = Jsoup.parse(htmlLastPage, "https://animeshd.to/generos/acao/")
        val items1 = doc1.select(source.popularAnimeSelectorForTest())
        val itemsLast = docLast.select(source.popularAnimeSelectorForTest())

        assertEquals(listOf("Mebius Dust", "Tomb Raider King"), items1.map { it.selectFirst("img")?.attr("alt") })
        assertEquals("https://animeshd.to/animes/mebius-dust/", items1[0].selectFirst("a")?.absUrl("href"))
        assertTrue(doc1.selectFirst(source.popularAnimeNextPageSelectorForTest()) != null)
        assertEquals(listOf("One Piece"), itemsLast.map { it.selectFirst("img")?.attr("alt") })
        assertFalse(docLast.selectFirst(source.popularAnimeNextPageSelectorForTest()) != null)
    }

    @Test
    fun `parseGenresJson decodes entities skips empty terms and preserves paths`() {
        val json = """
            [
              {"id":1,"count":265,"name":"Action &amp; Adventure","slug":"action-adventure","link":"https://animeshd.to/generos/action-adventure/"},
              {"id":2,"count":2,"name":"Ação","slug":"acao","link":"https://animeshd.to/generos/acao/"},
              {"id":3,"count":0,"name":"Vazio","slug":"vazio","link":"https://animeshd.to/generos/vazio/"},
              {"id":4,"count":1,"name":"Fantasia","slug":"fantasia","link":""}
            ]
        """.trimIndent()

        val parsed = AnimesHD.parseGenresJson(json)

        assertEquals(
            listOf(
                "Action & Adventure" to "/generos/action-adventure/",
                "Ação" to "/generos/acao/",
                "Fantasia" to "/generos/fantasia/",
            ),
            parsed,
        )
    }

    @Test
    fun `getFilterList starts populated and builds genre pagination urls`() {
        val source = allocateSource()
        val filters = source.getFilterList()
        val genreFilter = filters.filterIsInstance<AnimesHD.GenreFilter>().single()

        assertEquals(AnimesHD.DEFAULT_GENRES.size + 1, genreFilter.values.size)
        assertEquals("Todos", genreFilter.values[0])
        assertEquals("Action & Adventure", genreFilter.values[1])

        genreFilter.state = 1
        assertEquals(
            "https://animeshd.to/generos/action-adventure/",
            source.searchAnimeUrlForTest(1, "", filters),
        )
        assertEquals(
            "https://animeshd.to/generos/action-adventure/page/2/",
            source.searchAnimeUrlForTest(2, "", filters),
        )
        assertEquals(
            "https://animeshd.to/?s=naruto&post_type=tvshows&orderby=date&order=DESC",
            source.searchAnimeUrlForTest(1, "naruto", filters),
        )
    }

    companion object {
        private var testPrefsProvider: () -> SharedPreferences = { error("prefs not initialized") }
    }
}
