package eu.kanade.tachiyomi.animeextension.pt.animesonlinecloud

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sun.misc.Unsafe

class AnimesOnlineCloudTest {
    private val source: TestAnimesOnlineCloud by lazy {
        val field = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }
        val unsafe = field.get(null) as Unsafe
        unsafe.allocateInstance(TestAnimesOnlineCloud::class.java) as TestAnimesOnlineCloud
    }

    private class TestAnimesOnlineCloud : AnimesOnlineCloud() {
        override val id: Long get() = 6962698096138673113L
        override val name: String get() = "Animes Online Cloud"
        override val lang: String get() = "pt-BR"
        override val baseUrl: String get() = "https://animesonline.cloud"

        fun testPopularAnimeUrl(page: Int): String = popularAnimeUrl(page)
        fun testImageUrl(el: org.jsoup.nodes.Element): String = el.getImageUrl()
        fun testPlayerName(player: org.jsoup.nodes.Element): String = playerName(player)
    }

    @Test
    fun `popularAnimeUrl paginates catalog sorted by views`() {
        assertEquals("https://animesonline.cloud/anime?catalog_order=views", source.testPopularAnimeUrl(1))
        assertEquals("https://animesonline.cloud/anime/page/2?catalog_order=views", source.testPopularAnimeUrl(2))
        assertEquals("https://animesonline.cloud/anime/page/56?catalog_order=views", source.testPopularAnimeUrl(56))
    }

    @Test
    fun `popularAnimeSelector selects archive posters and skips sidebar widgets`() {
        val html = """
            <html><body>
              <div class="aqt10s">
                <article class="aqt10s-leader">
                  <div class="poster"><img src="https://animesonline.cloud/sidebar.jpg" alt="Sidebar"></div>
                </article>
              </div>
              <div id="archive-content" class="animation-2 items full">
                <article id="post-92170" class="item tvshows">
                  <div class="poster">
                    <img src="https://animesonline.cloud/wp-content/uploads/2026/12/lFujJbebZd2RMixwOoHcDxa8VZL-185x278.jpg" alt="Kimetsu no Yaiba: Yuukaku-hen Dublado" width="185" height="278">
                    <a href="https://animesonline.cloud/anime/kimetsu-no-yaiba-yuukaku-hen-dublado"><div class="see play1"></div></a>
                  </div>
                </article>
                <article id="post-92138" class="item tvshows">
                  <div class="poster">
                    <img src="https://image.tmdb.org/t/p/w342/pT0xOarj7mQIPDCdKOGbMU4bu29.jpg" alt="Disney Twisted-Wonderland" width="185" height="278">
                    <a href="https://animesonline.cloud/anime/disney-twisted-wonderland"><div class="see play1"></div></a>
                  </div>
                </article>
              </div>
              <div class="pagination">
                <span>Página 1 de 56</span>
                <span class="current">1</span>
                <a class="arrow_pag" href="https://animesonline.cloud/anime/page/2?catalog_order=views"><i id="nextpagination" class="fas fa-caret-right"></i></a>
              </div>
            </body></html>
        """.trimIndent()

        val doc = Jsoup.parse(html, "https://animesonline.cloud/anime?catalog_order=views")
        val items = doc.select(AnimesOnlineCloud.POPULAR_ANIME_SELECTOR)
        assertEquals(2, items.size)
        assertTrue(doc.selectFirst(AnimesOnlineCloud.NEXT_PAGE_SELECTOR) != null)
        assertEquals(
            "https://animesonline.cloud/wp-content/uploads/2026/12/lFujJbebZd2RMixwOoHcDxa8VZL.jpg",
            source.testImageUrl(items[0].selectFirst("img")!!),
        )
        assertEquals(
            "https://animesonline.cloud/anime/kimetsu-no-yaiba-yuukaku-hen-dublado",
            items[0].selectFirst("a")?.absUrl("href"),
        )
    }

    @Test
    fun `popularAnimeNextPageSelector returns null on last page`() {
        val html = """
            <html><body>
              <div class="pagination">
                <span>Página 56 de 56</span>
                <a class="arrow_pag" href="https://animesonline.cloud/anime/page/55?catalog_order=views"><i id="prevpagination" class="fas fa-caret-left"></i></a>
                <span class="current">56</span>
              </div>
            </body></html>
        """.trimIndent()

        val doc = Jsoup.parse(html, "https://animesonline.cloud/anime/page/56?catalog_order=views")
        assertFalse(doc.selectFirst(AnimesOnlineCloud.NEXT_PAGE_SELECTOR) != null)
    }

    @Test
    fun `extractDescription and extractAlternativeTitle do not crash when Titulo Alternativo is absent`() {
        val htmlWithoutAlt = """
            <html><body>
              <div class="wp-content">
                <p>A história segue Tanjirou em Yoshiwara.</p>
                <p>Nomes Alternativos: Demon Slayer Entertainment District Arc</p>
                <p>Ano de Lançamento: 2021</p>
              </div>
            </body></html>
        """.trimIndent()
        val docWithoutAlt = Jsoup.parse(htmlWithoutAlt, "https://animesonline.cloud/anime/kimetsu")
        assertEquals("A história segue Tanjirou em Yoshiwara.\n", AnimesOnlineCloud.extractDescription(docWithoutAlt))
        assertEquals(
            "Nomes Alternativos: Demon Slayer Entertainment District Arc\n",
            AnimesOnlineCloud.extractAlternativeTitle(docWithoutAlt),
        )

        val htmlEmpty = "<html><body><div class=\"wp-content\"></div></body></html>"
        val docEmpty = Jsoup.parse(htmlEmpty, "https://animesonline.cloud/anime/empty")
        assertEquals("", AnimesOnlineCloud.extractDescription(docEmpty))
        assertEquals("", AnimesOnlineCloud.extractAlternativeTitle(docEmpty))

        val htmlWithAlt = """
            <html><body>
              <div class="wp-content">
                <p>Título Alternativo: Naruto: Shippuden</p>
                <p>Sinopse: Dois anos e meio depois.</p>
                <p>Ano de Lançamento: 2007</p>
              </div>
            </body></html>
        """.trimIndent()
        val docWithAlt = Jsoup.parse(htmlWithAlt, "https://animesonline.cloud/anime/naruto")
        assertEquals("Dois anos e meio depois.\n", AnimesOnlineCloud.extractDescription(docWithAlt))
        assertEquals("Título Alternativo: Naruto: Shippuden\n", AnimesOnlineCloud.extractAlternativeTitle(docWithAlt))
    }

    @Test
    fun `animeq-player extracts direct mp4, blogger iframe, and videojs sources`() {
        val html = """
            <html><body>
              <section class="animeq-player">
                <div class="animeq-player__source is-active" data-animeq-source="0">
                  <video class="animeq-player__video">
                    <source src="https://animes.click/CDN/Midia/Letra-S/Seitokai-ni-mo-Ana-wa-Aru/12.mp4" type="video/mp4">
                  </video>
                </div>
                <div class="animeq-player__source" data-animeq-source="1" hidden>
                  <iframe class="animeq-player__iframe" src="https://www.blogger.com/video.g?token=ABC123" title="HD"></iframe>
                </div>
                <div class="animeq-player__source" data-animeq-source="2" hidden>
                  <div class="animeq-player__videojs-host" data-video-src="https://aniplay.online/Midias/Animes/Letra-S/Seitokai/12.mp4" data-video-title="FHD"></div>
                </div>
                <div class="animeq-player__servers">
                  <button data-animeq-switch="0" data-source-name="SD">SD</button>
                  <button data-animeq-switch="1" data-source-name="HD">HD</button>
                  <button data-animeq-switch="2" data-source-name="FHD">FHD</button>
                </div>
              </section>
            </body></html>
        """.trimIndent()

        val doc = Jsoup.parse(html, "https://animesonline.cloud/episodio/seitokai-12")
        val players = doc.select(AnimesOnlineCloud.PLAYER_OPTION_SELECTOR)
        assertEquals(3, players.size)

        assertEquals("360p", source.testPlayerName(players[0]))
        assertEquals(
            "https://animes.click/CDN/Midia/Letra-S/Seitokai-ni-mo-Ana-wa-Aru/12.mp4",
            AnimesOnlineCloud.extractPlayerSourceUrl(players[0]),
        )
        assertTrue(AnimesOnlineCloud.isDirectVideoUrl(AnimesOnlineCloud.extractPlayerSourceUrl(players[0])!!))

        assertEquals("720p", source.testPlayerName(players[1]))
        assertEquals(
            "https://www.blogger.com/video.g?token=ABC123",
            AnimesOnlineCloud.extractPlayerSourceUrl(players[1]),
        )
        assertFalse(AnimesOnlineCloud.isDirectVideoUrl(AnimesOnlineCloud.extractPlayerSourceUrl(players[1])!!))

        assertEquals("1080p", source.testPlayerName(players[2]))
        assertEquals(
            "https://aniplay.online/Midias/Animes/Letra-S/Seitokai/12.mp4",
            AnimesOnlineCloud.extractPlayerSourceUrl(players[2]),
        )
        assertTrue(AnimesOnlineCloud.isDirectVideoUrl(AnimesOnlineCloud.extractPlayerSourceUrl(players[2])!!))
    }

    @Test
    fun `extractRealAnimeUrl resolves aq-nav-all link on episode pages`() {
        val html = """
            <html><body>
              <div class="item aq-nav-all">
                <a href="https://animesonline.cloud/anime/seitokai-ni-mo-ana-wa-aru" title="Seitokai">
                  <span class="aq-nav-icon"><i class="fas fa-list"></i></span>
                </a>
              </div>
            </body></html>
        """.trimIndent()

        val doc = Jsoup.parse(html, "https://animesonline.cloud/episodio/seitokai-12")
        assertEquals(
            "https://animesonline.cloud/anime/seitokai-ni-mo-ana-wa-aru",
            AnimesOnlineCloud.extractRealAnimeUrl(doc),
        )

        val emptyDoc = Jsoup.parse("<html><body></body></html>", "https://animesonline.cloud/anime/seitokai")
        assertNull(AnimesOnlineCloud.extractRealAnimeUrl(emptyDoc))
    }

    @Test
    fun `episodeListSelector matches episodios-grid episode cards`() {
        val html = """
            <html><body>
              <div id="seasons">
                <div class="se-c">
                  <div class="se-q"><span class="se-t se-o">1</span></div>
                  <div class="se-a">
                    <div class="episodios-grid">
                      <div class="episode-card" data-episode-number="1" data-episode-title="Episódio 01 - Estreia">
                        <a href="https://animesonline.cloud/episodio/ep-01"></a>
                      </div>
                      <div class="episode-card" data-episode-number="2" data-episode-title="Episódio 02 - Continuação">
                        <a href="https://animesonline.cloud/episodio/ep-02"></a>
                      </div>
                    </div>
                  </div>
                </div>
              </div>
            </body></html>
        """.trimIndent()

        val doc = Jsoup.parse(html, "https://animesonline.cloud/anime/sample")
        val cards = doc.select(AnimesOnlineCloud.EPISODE_LIST_SELECTOR)
        assertEquals(2, cards.size)
        assertEquals("1", cards[0].attr("data-episode-number"))
        assertEquals("https://animesonline.cloud/episodio/ep-01", cards[0].selectFirst("a[href]")?.absUrl("href"))
    }
}
