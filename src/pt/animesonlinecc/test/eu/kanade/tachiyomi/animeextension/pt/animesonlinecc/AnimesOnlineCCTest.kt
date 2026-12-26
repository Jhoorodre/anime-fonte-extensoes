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

    // Captured from https://animesonlinecc.to/ (popular carousel)
    private val popularHtml = """
        <html><body>
        <article class="w_item_b">
            <a href="anime/naruto-shippuden/">
                <div class="image"><img src="wp-content/uploads/2019/09/ic9Gb4Zz09ns3JPYHdax8u5kt0n-185x278.jpg" alt="Naruto Shippuden" class="mCS_img_loaded"></div>
                <div class="data"><h3>Naruto Shippuden</h3><span class="wdate">2007</span><span class="wextra"><b><i class="icon-star2"></i> 8.1</b></span></div>
            </a>
        </article>
        <article class="w_item_b">
            <a href="anime/shingeki-no-kyojin/">
                <div class="image"><img src="wp-content/uploads/2019/06/vlpPH5MhvhLrIsnZlApY5o9zoLH-185x278.jpg" alt="Shingeki No Kyojin" class="mCS_img_loaded"></div>
                <div class="data"><h3>Shingeki No Kyojin</h3><span class="wdate">2013</span><span class="wextra"><b><i class="icon-star2"></i> 8.4</b></span></div>
            </a>
        </article>
        </body></html>
    """.trimIndent()

    // Captured from https://animesonlinecc.to/anime/naruto-shippuden/
    private val narutoDetailsHtml = """
        <html>
        <head>
            <meta name="description" content="Naruto Shippuden Todos os Episodios Online."/>
            <meta property="og:description" content="Naruto Shippuden Todos os Episodios Online."/>
        </head>
        <body>
        <div class="sheader">
            <div class="poster"><img src="https://animesonlinecc.to/wp-content/uploads/2019/09/ic9Gb4Zz09ns3JPYHdax8u5kt0n-185x278.jpg" alt="Naruto Shippuden"></div>
            <div class="data">
                <h1>Naruto Shippuden Todos os Episodios Online</h1>
                <div class="sgeneros">
                    <a href="https://animesonlinecc.to/genero/acao/" rel="tag">Ação</a>
                    <a href="https://animesonlinecc.to/genero/shounen/" rel="tag">Shounen</a>
                </div>
            </div>
        </div>
        <div class="wp-content">
            <p>Naruto Shippuden Todos os Episodios Online, Assistir Naruto Shippuden Anime Completo, Assistir Naruto Shippuden Dublado Online.<br/> Naruto Shippuuden ocorre 2 anos e meio após Naruto ter ficado para treinar com Jiraiya.</p>
            <h2>Todos episódios de Naruto Shippuden</h2>
        </div>
        <div id="seasons">
            <div class="se-c">
                <div class="se-q"><span class="se-t se-o">1</span><span class="title">Temporada 1</span></div>
                <div class="se-a" style="display:block">
                    <ul class="episodios">
                        <li>
                            <div class="imagen"><a href="https://animesonlinecc.to/episodio/naruto-shippuden-episodio-1/"><img src="https://animesonlinecc.to/wp-content/uploads/2019/09/lFg0YnHI7sJkPSv38a8ctE96sqr-300x170.jpg"></a></div>
                            <div class="numerando">Ep - 1</div>
                            <div class="episodiotitle"><a href="https://animesonlinecc.to/episodio/naruto-shippuden-episodio-1/">Episodio 1</a><span class="date">Feb. 15, 2007</span></div>
                        </li>
                        <li>
                            <div class="imagen"><a href="https://animesonlinecc.to/episodio/naruto-shippuden-episodio-2/"><img src="https://animesonlinecc.to/wp-content/uploads/2019/09/zbvJ4ts4JJmqP6koMNnLzBX6qiJ-300x170.jpg"></a></div>
                            <div class="numerando">Ep - 2</div>
                            <div class="episodiotitle"><a href="https://animesonlinecc.to/episodio/naruto-shippuden-episodio-2/">Episodio 2</a><span class="date">Feb. 15, 2007</span></div>
                        </li>
                    </ul>
                </div>
            </div>
        </div>
        </body></html>
    """.trimIndent()

    @Test
    fun `resolveElementUrl and normalizeUrl fix relative popular links without leading slash`() {
        val doc = Jsoup.parse(popularHtml, "$baseUrl/")
        val links = doc.select("article.w_item_b > a")

        assertEquals(2, links.size)
        assertEquals(
            "https://animesonlinecc.to/anime/naruto-shippuden/",
            AnimesOnlineCC.resolveElementUrl(links[0], baseUrl),
        )
        assertEquals(
            "https://animesonlinecc.to/anime/shingeki-no-kyojin/",
            AnimesOnlineCC.resolveElementUrl(links[1], baseUrl),
        )

        val docWithoutBaseUri = Jsoup.parse(popularHtml)
        val linkWithoutBaseUri = docWithoutBaseUri.selectFirst("article.w_item_b > a")!!
        assertEquals(
            "https://animesonlinecc.to/anime/naruto-shippuden/",
            AnimesOnlineCC.resolveElementUrl(linkWithoutBaseUri, baseUrl),
        )

        assertEquals(
            "https://animesonlinecc.to/anime/naruto-shippuden/",
            AnimesOnlineCC.normalizeUrl("anime/naruto-shippuden/", baseUrl),
        )
        assertEquals(
            "https://animesonlinecc.to/anime/naruto-shippuden/",
            AnimesOnlineCC.normalizeUrl("/anime/naruto-shippuden/", baseUrl),
        )
        assertEquals(
            "https://animesonlinecc.to/anime/naruto-shippuden/",
            AnimesOnlineCC.normalizeUrl("https://animesonlinecc.to/anime/naruto-shippuden/", baseUrl),
        )
    }

    @Test
    fun `extractDescription parses synopsis from captured Naruto Shippuden details without heading noise`() {
        val doc = Jsoup.parse(narutoDetailsHtml, "$baseUrl/anime/naruto-shippuden/")
        val description = AnimesOnlineCC.extractDescription(doc)

        assertTrue(description.contains("Naruto Shippuuden ocorre 2 anos e meio"))
        assertFalse(description.contains("Todos episódios de Naruto Shippuden"))
    }

    @Test
    fun `extractDescription falls back to ownText and meta description when wp-content has no paragraphs`() {
        val ownTextDoc = Jsoup.parse("""<html><body><div class="wp-content">Sinopse direta.</div></body></html>""")
        assertEquals("Sinopse direta.", AnimesOnlineCC.extractDescription(ownTextDoc))

        val metaDoc = Jsoup.parse("""<html><head><meta property="og:description" content="Sinopse meta."></head><body></body></html>""")
        assertEquals("Sinopse meta.", AnimesOnlineCC.extractDescription(metaDoc))
    }

    @Test
    fun `captured episode markup exposes title link inside episodiotitle with absolute url`() {
        val doc = Jsoup.parse(narutoDetailsHtml, "$baseUrl/anime/naruto-shippuden/")
        val epItem = doc.selectFirst("ul.episodios > li")!!
        val titleLink = epItem.selectFirst("div.episodiotitle > a[href]")!!

        assertEquals("Episodio 1", titleLink.ownText().trim())
        assertEquals(
            "https://animesonlinecc.to/episodio/naruto-shippuden-episodio-1/",
            AnimesOnlineCC.resolveElementUrl(titleLink, baseUrl),
        )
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
