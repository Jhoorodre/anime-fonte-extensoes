package eu.kanade.tachiyomi.animeextension.pt.animeq

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sun.misc.Unsafe

class AnimeQTest {
    private val source: TestAnimeQ by lazy {
        val field = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }
        val unsafe = field.get(null) as Unsafe
        unsafe.allocateInstance(TestAnimeQ::class.java) as TestAnimeQ
    }

    private class TestAnimeQ : AnimeQ() {
        override val id: Long get() = 3666901064696818585L
        override val name: String get() = "AnimeQ"
        override val lang: String get() = "pt-BR"
        override val baseUrl: String get() = "https://animeq.cloud"

        fun testPopularAnimeUrl(page: Int): String = popularAnimeUrl(page)
        fun testImageUrl(el: org.jsoup.nodes.Element): String = el.getImageUrl()
    }

    @Test
    fun `popularAnimeUrl paginates catalog sorted by views`() {
        assertEquals("https://animeq.cloud/anime?catalog_order=views", source.testPopularAnimeUrl(1))
        assertEquals("https://animeq.cloud/anime/page/2?catalog_order=views", source.testPopularAnimeUrl(2))
        assertEquals("https://animeq.cloud/anime/page/67?catalog_order=views", source.testPopularAnimeUrl(67))
    }

    @Test
    fun `popularAnimeSelector selects archive vertical posters and detects next page`() {
        val html = """
            <html><body>
              <div class="sidebar">
                <article class="w_item_a" id="post-39789">
                  <a href="https://animeq.cloud/anime/slider-item">
                    <div class="image"><img src="https://image.tmdb.org/t/p/w780/backdrop.jpg" alt="Slider Backdrop"></div>
                  </a>
                </article>
              </div>
              <div class="items featured">
                <article id="post-featured-75858" class="item tvshows">
                  <div class="poster">
                    <img src="https://animeq.cloud/wp-content/uploads/2026/07/featured-185x278.jpg" alt="Featured Item">
                    <a href="https://animeq.cloud/anime/featured-item"><div class="see play1"></div></a>
                  </div>
                </article>
              </div>
              <div id="archive-content" class="animation-2 items full">
                <article id="post-39789" class="item tvshows">
                  <div class="poster">
                    <img src="https://animeq.cloud/wp-content/uploads/2025/06/2i5BXHskUkASuvY7Gg0qF20Iprn-185x278.jpg" alt="Kimetsu no Yaiba Movie: Mugen Jou-hen" width="185" height="278">
                    <a href="https://animeq.cloud/anime/kimetsu-no-yaiba-movie-mugen-jou-hen"><div class="see play1"></div></a>
                  </div>
                </article>
                <article id="post-1500" class="item tvshows">
                  <div class="poster">
                    <img src="https://animeq.cloud/wp-content/uploads/2023/12/assisitr-one-piece.jpg-185x278.webp" alt="One Piece" width="185" height="278">
                    <a href="https://animeq.cloud/anime/one-piece"><div class="see play1"></div></a>
                  </div>
                </article>
              </div>
              <div class="pagination">
                <span>Página 1 de 67</span>
                <span class="current">1</span>
                <a href="https://animeq.cloud/anime/page/2?catalog_order=views" class="inactive">2</a>
                <a class="arrow_pag" href="https://animeq.cloud/anime/page/2?catalog_order=views"><i id="nextpagination" class="fas fa-caret-right"></i></a>
              </div>
            </body></html>
        """.trimIndent()

        val doc = Jsoup.parse(html, "https://animeq.cloud/anime?catalog_order=views")
        val items = doc.select(AnimeQ.POPULAR_ANIME_SELECTOR)
        assertTrue(doc.selectFirst(AnimeQ.NEXT_PAGE_SELECTOR) != null)
        assertEquals(2, items.size)

        assertEquals("https://animeq.cloud/anime/kimetsu-no-yaiba-movie-mugen-jou-hen", items[0].selectFirst("a")?.absUrl("href"))
        assertEquals("Kimetsu no Yaiba Movie: Mugen Jou-hen", items[0].selectFirst("img")?.attr("alt"))
        assertEquals(
            "https://animeq.cloud/wp-content/uploads/2025/06/2i5BXHskUkASuvY7Gg0qF20Iprn.jpg",
            source.testImageUrl(items[0].selectFirst("img")!!),
        )
        assertEquals(
            "https://animeq.cloud/wp-content/uploads/2023/12/assisitr-one-piece.jpg.webp",
            source.testImageUrl(items[1].selectFirst("img")!!),
        )
    }

    @Test
    fun `popularAnimeSelector reports no next page on last page`() {
        val html = """
            <html><body>
              <div id="archive-content" class="animation-2 items full">
                <article id="post-1" class="item tvshows">
                  <div class="poster">
                    <img src="https://image.tmdb.org/t/p/original/poster.jpg" alt="Last Item" width="185" height="278">
                    <a href="https://animeq.cloud/anime/last-item"></a>
                  </div>
                </article>
              </div>
              <div class="pagination">
                <span>Página 67 de 67</span>
                <a class="arrow_pag" href="https://animeq.cloud/anime/page/66?catalog_order=views"><i id="prevpagination" class="fas fa-caret-left"></i></a>
                <span class="current">67</span>
              </div>
            </body></html>
        """.trimIndent()

        val doc = Jsoup.parse(html, "https://animeq.cloud/anime/page/67?catalog_order=views")
        assertFalse(doc.selectFirst(AnimeQ.NEXT_PAGE_SELECTOR) != null)
        assertEquals(1, doc.select(AnimeQ.POPULAR_ANIME_SELECTOR).size)
    }

    @Test
    fun `movie page without sheader uses safe fallbacks`() {
        val html = """
            <html>
              <head>
                <meta property="og:title" content="Movie Fallback Title">
                <meta property="og:image" content="https://animeq.cloud/wp-content/uploads/2026/01/movie-poster.jpg">
              </head>
              <body>
                <h1>Movie Fallback Title</h1>
                <div id="single">
                  <a rel="tag" href="https://animeq.cloud/genre/acao">Ação</a>
                </div>
              </body>
            </html>
        """.trimIndent()

        val doc = Jsoup.parse(html, "https://animeq.cloud/filme/movie-fallback")
        assertTrue(doc.selectFirst("div.sheader") == null)
        assertEquals("Movie Fallback Title", doc.selectFirst("h1[itemprop=name], h1")?.text()?.trim())
        assertEquals("https://animeq.cloud/wp-content/uploads/2026/01/movie-poster.jpg", doc.selectFirst("meta[property=og:image]")?.attr("content"))
        assertEquals(listOf("Ação"), doc.select("div#single a[rel=tag][href*=/genre/]").eachText())
    }
}
