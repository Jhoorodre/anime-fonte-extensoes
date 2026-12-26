package eu.kanade.tachiyomi.animeextension.pt.animesonlinecc

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimesOnlineCCTest {

    private val baseUrl = "https://animesonlinecc.to"

    // Captured from https://animesonlinecc.to/generos/
    private val genresHtml = """
        <html><body>
        <header>
            <ul class="sub-menu">
                <li><a href="/genero/legendado/">Legendado</a></li>
                <li><a href="/genero/dublado/">Dublado</a></li>
            </ul>
        </header>
        <div id="contenedor">
            <ul class="abc">
                <li><a href="https://animesonlinecc.to/anime/">ALL</a></li>
                <li><a href="https://animesonlinecc.to/genero/letra-a/">A</a></li>
                <li><a href="https://animesonlinecc.to/genero/letra-z/">Z</a></li>
            </ul>
            <div id="page">
                <div class="single-page">
                    <h1 class="head">Gêneros</h1>
                    <div class="wp-content">
                        <p><a href="https://animesonlinecc.to/genero/acao/">Ação</a></p>
                        <p><a href="https://animesonlinecc.to/genero/artes-marciais/">Artes Marciais</a></p>
                        <p><a href="https://animesonlinecc.to/genero/aventura/">Aventura</a></p>
                        <p><a href="https://animesonlinecc.to/genero/yaoi/">Yaoi</a></p>
                        <p><a href="https://animesonlinecc.to/genero/yuri/">Yuri</a></p>
                    </div>
                </div>
            </div>
        </div>
        </body></html>
    """.trimIndent()

    // Captured from https://animesonlinecc.to/search/naruto
    private val searchNarutoHtml = """
        <html><body>
        <div class="module"><div class="content">
            <header><h1>Você pesquisou por: naruto</h1></header>
            <div id="archive-content" class="animation-2 items2">
                <article class="item se tvshows" id="post-38741">
                    <div class="poster">
                        <a href="https://animesonlinecc.to/anime/boruto-naruto-next-generations/"><img src="https://animesonlinecc.to/wp-content/uploads/2020/09/7dde3a40ce5d5615813a5ac12683631a1616450115-185x278.jpg" alt="Boruto: Naruto Next Generations"></a>
                        <div class="rating"><span class="icon-star2"></span> 7.2</div>
                    </div>
                    <div class="data"><h3><a href="https://animesonlinecc.to/anime/boruto-naruto-next-generations/">Boruto: Naruto Next Generations</a></h3></div>
                </article>
            </div>
            <div id="archive-content" class="animation-2 items2">
                <article class="item se tvshows" id="post-38625">
                    <div class="poster">
                        <a href="https://animesonlinecc.to/anime/naruto-shippuden/"><img src="https://animesonlinecc.to/wp-content/uploads/2019/09/ic9Gb4Zz09ns3JPYHdax8u5kt0n-185x278.jpg" alt="Naruto Shippuden"></a>
                        <div class="rating"><span class="icon-star2"></span> 8.1</div>
                    </div>
                    <div class="data"><h3><a href="https://animesonlinecc.to/anime/naruto-shippuden/">Naruto Shippuden</a></h3></div>
                </article>
            </div>
            <div id="archive-content" class="animation-2 items2">
                <article class="item se tvshows" id="post-14317">
                    <div class="poster">
                        <a href="https://animesonlinecc.to/anime/naruto/"><img src="https://animesonlinecc.to/wp-content/uploads/2019/06/lTVhwFcSHqN0Xv8HLxDHILtrwfX-185x278.jpg" alt="Naruto Clássico Dublado"></a>
                        <div class="rating"><span class="icon-star2"></span> 7.7</div>
                    </div>
                    <div class="data"><h3><a href="https://animesonlinecc.to/anime/naruto/">Naruto Clássico Dublado</a></h3></div>
                </article>
            </div>
        </div></div>
        </body></html>
    """.trimIndent()

    // Captured from https://animesonlinecc.to/search/zzzznonexistent999
    private val searchEmptyHtml = """
        <html><body>
        <div class="module"><div class="content">
            <header><h1>Você pesquisou por: zzzznonexistent999</h1></header>
            <div class="no-result animation-2">
                <h2>Nenhum resultado encontrado.</h2>
            </div>
        </div></div>
        </body></html>
    """.trimIndent()

    // Captured from https://animesonlinecc.to/search/anime/page/2/
    private val searchPaginationHtml = """
        <html><body>
        <div class="pagination">
            <span>Pagina 2 de 66</span>
            <a class="arrow_pag" href="https://animesonlinecc.to/search/anime/"><i class="icon-caret-left"></i></a>
            <a href="https://animesonlinecc.to/search/anime/" class="inactive">1</a>
            <span class="current">2</span>
            <a href="https://animesonlinecc.to/search/anime/page/3/" class="inactive">3</a>
            <a class="arrow_pag" href="https://animesonlinecc.to/search/anime/page/3/"><i class="icon-caret-right"></i></a>
        </div>
        </body></html>
    """.trimIndent()

    @Test
    fun `GENRES_LIST_SELECTOR matches only real genres inside single-page wp-content`() {
        val doc = Jsoup.parse(genresHtml, "$baseUrl/generos/")
        val items = doc.select(AnimesOnlineCC.GENRES_LIST_SELECTOR).map {
            it.text() to it.attr("href").substringAfter("$baseUrl/")
        }

        assertEquals(
            listOf(
                "Ação" to "genero/acao/",
                "Artes Marciais" to "genero/artes-marciais/",
                "Aventura" to "genero/aventura/",
                "Yaoi" to "genero/yaoi/",
                "Yuri" to "genero/yuri/",
            ),
            items,
        )
    }

    @Test
    fun `SEARCH_ANIME_SELECTOR matches all captured search cards and extracts url title and cover`() {
        val doc = Jsoup.parse(searchNarutoHtml, "$baseUrl/search/naruto")
        val cards = doc.select(AnimesOnlineCC.SEARCH_ANIME_SELECTOR)

        assertEquals(3, cards.size)
        assertEquals(
            "https://animesonlinecc.to/anime/boruto-naruto-next-generations/",
            cards[0].attr("href"),
        )
        assertEquals("Boruto: Naruto Next Generations", cards[0].selectFirst("img")!!.attr("alt"))
        assertEquals(
            "https://animesonlinecc.to/anime/naruto-shippuden/",
            cards[1].attr("href"),
        )
        assertEquals("Naruto Clássico Dublado", cards[2].selectFirst("img")!!.attr("alt"))
        assertNull(doc.selectFirst(AnimesOnlineCC.NEXT_PAGE_SELECTOR))
    }

    @Test
    fun `SEARCH_ANIME_SELECTOR returns empty list on no-result search page`() {
        val doc = Jsoup.parse(searchEmptyHtml, "$baseUrl/search/zzzznonexistent999")
        assertEquals(0, doc.select(AnimesOnlineCC.SEARCH_ANIME_SELECTOR).size)
    }

    @Test
    fun `NEXT_PAGE_SELECTOR matches next arrow on paginated search page`() {
        val doc = Jsoup.parse(searchPaginationHtml, "$baseUrl/search/anime/page/2/")
        assertNotNull(doc.selectFirst(AnimesOnlineCC.NEXT_PAGE_SELECTOR))
    }

    @Test
    fun `isSearchUrl recognizes both legacy query and redirected search paths`() {
        assertTrue(AnimesOnlineCC.isSearchUrl("$baseUrl/page/1/?s=naruto"))
        assertTrue(AnimesOnlineCC.isSearchUrl("$baseUrl/search/naruto"))
        assertTrue(AnimesOnlineCC.isSearchUrl("$baseUrl/search/anime/page/2/"))
        assertFalse(AnimesOnlineCC.isSearchUrl("$baseUrl/genero/acao/"))
    }

    @Test
    fun `buildSearchUrl builds paginated search path URLs with safe encoding`() {
        assertEquals(
            "https://animesonlinecc.to/search/naruto/",
            AnimesOnlineCC.buildSearchUrl(baseUrl, 1, "naruto"),
        )
        assertEquals(
            "https://animesonlinecc.to/search/anime/page/2/",
            AnimesOnlineCC.buildSearchUrl(baseUrl, 2, "anime"),
        )
        assertEquals(
            "https://animesonlinecc.to/search/dragon%20ball/",
            AnimesOnlineCC.buildSearchUrl(baseUrl, 1, "dragon ball"),
        )
    }
}
