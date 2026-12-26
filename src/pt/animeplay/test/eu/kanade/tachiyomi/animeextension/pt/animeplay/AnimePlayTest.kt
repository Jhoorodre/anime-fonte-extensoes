package eu.kanade.tachiyomi.animeextension.pt.animeplay

import kotlinx.serialization.json.Json
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sun.misc.Unsafe

class AnimePlayTest {
    private val source: TestAnimePlay by lazy {
        val field = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }
        val unsafe = field.get(null) as Unsafe
        unsafe.allocateInstance(TestAnimePlay::class.java) as TestAnimePlay
    }

    private class TestAnimePlay : AnimePlay() {
        override val id: Long get() = 3974766726104260721L
        override val name: String get() = "Anime Play"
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
              <div id="archive-content" class="animation-2 items full">
                <article id="post-39789" class="item tvshows">
                  <div class="poster">
                    <img src="https://animeq.cloud/wp-content/uploads/2025/06/2i5BXHskUkASuvY7Gg0qF20Iprn-185x278.jpg" alt="Kimetsu no Yaiba Movie: Mugen Jou-hen" width="185" height="278">
                    <a href="https://animeq.cloud/anime/kimetsu-no-yaiba-movie-mugen-jou-hen"><div class="see play1"></div></a>
                  </div>
                </article>
              </div>
              <div class="pagination">
                <span>Página 1 de 67</span>
                <a class="arrow_pag" href="https://animeq.cloud/anime/page/2?catalog_order=views"><i id="nextpagination" class="fas fa-caret-right"></i></a>
              </div>
            </body></html>
        """.trimIndent()

        val doc = Jsoup.parse(html, "https://animeq.cloud/anime?catalog_order=views")
        val items = doc.select(AnimePlay.POPULAR_ANIME_SELECTOR)
        assertTrue(doc.selectFirst(AnimePlay.NEXT_PAGE_SELECTOR) != null)
        assertEquals(1, items.size)
        assertEquals(
            "https://animeq.cloud/wp-content/uploads/2025/06/2i5BXHskUkASuvY7Gg0qF20Iprn.jpg",
            source.testImageUrl(items[0].selectFirst("img")!!),
        )
    }

    @Test
    fun `popularAnimeSelector reports no next page on last page`() {
        val html = """
            <html><body>
              <div id="archive-content" class="animation-2 items full">
                <article id="post-1" class="item tvshows">
                  <div class="poster">
                    <img src="https://image.tmdb.org/t/p/original/poster.jpg" alt="Last Item">
                    <a href="https://animeq.cloud/anime/last-item"></a>
                  </div>
                </article>
              </div>
              <div class="pagination">
                <span>Página 67 de 67</span>
                <span class="current">67</span>
              </div>
            </body></html>
        """.trimIndent()

        val doc = Jsoup.parse(html, "https://animeq.cloud/anime/page/67?catalog_order=views")
        assertFalse(doc.selectFirst(AnimePlay.NEXT_PAGE_SELECTOR) != null)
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

    @Test
    fun `parseAnimeQHosters extracts video source, iframe, and videojs data-video-src`() {
        val html = """
            <html><body>
              <div class="animeq-player" data-animeq-player>
                <div class="animeq-player__stage">
                  <div class="animeq-player__source is-active" data-animeq-source="0">
                    <video controls><source src="https://animes.click/CDN/Midia/Letra-B/Black-Clover-2nd-Season/Dub/10.mp4" type="video/mp4"></video>
                  </div>
                  <div class="animeq-player__source" data-animeq-source="1" hidden>
                    <iframe src="https://www.blogger.com/video.g?token=abc123" title="HD"></iframe>
                  </div>
                  <div class="animeq-player__source" data-animeq-source="2" hidden>
                    <div class="animeq-player__videojs-host" data-animeq-videojs-host data-video-src="https://mangas.cloud/Animes/Letra-B/Black-Clover-2/Dub/10.mp4" data-video-title="FHD"></div>
                  </div>
                </div>
                <div class="animeq-player__meta">
                  <button data-animeq-switch="0" data-source-name="SD">SD</button>
                  <button data-animeq-switch="1" data-source-name="HD">HD</button>
                  <button data-animeq-switch="2" data-source-name="FHD">FHD</button>
                </div>
              </div>
            </body></html>
        """.trimIndent()

        val episodeUrl = "https://animeq.cloud/episodio/black-clover-2nd-season-dublado-episodio-10"
        val doc = Jsoup.parse(html, episodeUrl)
        val hosters = AnimePlay.parseAnimeQHosters(doc, episodeUrl)

        assertEquals(3, hosters.size)
        assertEquals("360p", hosters[0].hosterName)
        assertEquals("720p", hosters[1].hosterName)
        assertEquals("1080p", hosters[2].hosterName)

        val p0 = Json.decodeFromString<AnimePlay.PlayerHosterPayload>(hosters[0].internalData)
        val p1 = Json.decodeFromString<AnimePlay.PlayerHosterPayload>(hosters[1].internalData)
        val p2 = Json.decodeFromString<AnimePlay.PlayerHosterPayload>(hosters[2].internalData)

        assertEquals("https://animes.click/CDN/Midia/Letra-B/Black-Clover-2nd-Season/Dub/10.mp4", p0.directUrl)
        assertEquals("https://www.blogger.com/video.g?token=abc123", p1.directUrl)
        assertEquals("https://mangas.cloud/Animes/Letra-B/Black-Clover-2/Dub/10.mp4", p2.directUrl)
    }

    @Test
    fun `extractPlayerSourceUrl skips about blank iframe and reads data-lazy-src`() {
        val html = """
            <div class="animeq-player__source" data-animeq-source="0">
              <iframe src="about:blank" data-lazy-src="https://animeshd.cloud/#iuc3a3" title="FHD"></iframe>
            </div>
        """.trimIndent()

        val doc = Jsoup.parse(html, "https://animeq.cloud/episodio/test")
        val player = doc.selectFirst(AnimePlay.ANIMEQ_PLAYER_SELECTOR)!!
        assertEquals("https://animeshd.cloud/#iuc3a3", AnimePlay.extractPlayerSourceUrl(player))
        assertEquals("1080p", AnimePlay.extractPlayerName(player))
    }

    @Test
    fun `normalizePlayerName maps common quality labels`() {
        assertEquals("360p", AnimePlay.normalizePlayerName("sd"))
        assertEquals("720p", AnimePlay.normalizePlayerName("HD"))
        assertEquals("720p", AnimePlay.normalizePlayerName("SD / HD"))
        assertEquals("1080p", AnimePlay.normalizePlayerName("FULLHD / HLS"))
        assertEquals("Dublado", AnimePlay.normalizePlayerName("Dublado"))
    }
}
