package eu.kanade.tachiyomi.animeextension.pt.donghuanosekai

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Test

class DonghuaNoSekaiTest {

    private val homeSidebarFixture = """
        <div class="boxContent">
            <div class="itemE capa">
                <a href="https://donghuanosekai.com/horizontal-latest">
                    <div class="thumb"><img src="https://cdn.dnskcdn.link/2026/12/latest-1280x720.webp"></div>
                    <div class="title"><h3>Latest Horizontal Item</h3></div>
                </a>
            </div>
        </div>
        <div class="crw">
            <div class="sidebar">
                <div class="titleSidebar"><span>#</span><h3>Novos Donghuas</h3></div>
                <div class="sidebarContent">
                    <ul class="postsNew">
                        <li>
                            <a href="https://donghuanosekai.com/one-way-or-another" alt="Assistir One Way or Another" class="b_flex">
                                <div class="thumb"><img src="https://cdn.dnskcdn.link/2026/12/COV.png.webp" alt="Assistir One Way or Another"></div>
                                <div class="serie"><h4 class="title">One Way or Another</h4><span class="genere"><span>Gêneros:</span>Ação, Animação, Artes Marciais, Aventura</div>
                            </a>
                        </li>
                        <li>
                            <a href="https://donghuanosekai.com/doupo-cangqiong-shuang-di-zhi-zhan-o-filme" alt="Assistir Doupo Cangqiong: Shuang Di Zhi Zhan &#8211; O Filme" class="b_flex">
                                <div class="thumb"><img src="https://cdn.dnskcdn.link/2026/11/Doupo-COV.jpg.webp" alt="Assistir Doupo Cangqiong: Shuang Di Zhi Zhan &#8211; O Filme"></div>
                                <div class="serie"><h4 class="title">Doupo Cangqiong: Shuang Di Zhi Zhan &#8211; O Filme</h4><span class="genere"><span>Gêneros:</span>Ação, Animação, Artes Marciais, Aventura</div>
                            </a>
                        </li>
                        <li>
                            <a href="https://donghuanosekai.com/zhen-dao-ge-3a-temporada" alt="Assistir Zhen Dao Ge – 3ª Temporada" class="b_flex">
                                <div class="thumb"><img src="https://cdn.dnskcdn.link/2026/10/Zhen-COV.jpg.webp" alt="Assistir Zhen Dao Ge – 3ª Temporada"></div>
                                <div class="serie"><h4 class="title">Zhen Dao Ge – 3ª Temporada</h4><span class="genere"><span>Gêneros:</span>Ação, Animação, Artes Marciais, Aventura</div>
                            </a>
                        </li>
                    </ul>
                </div>
                <div id="recent-posts-2" class="widget widget_recent_entries">
                    <div class="titleSidebar"><span>#</span><h3>Lançamentos com Datas:</h3></div>
                    <ul>
                        <li>
                            <a href="https://donghuanosekai.com/a-will-eternal-4-episodio-25-190">A Will Eternal 4 – Episódio 25 (190)</a>
                            <span class="post-date">26/12/2026</span>
                        </li>
                    </ul>
                </div>
            </div>
        </div>
    """.trimIndent()

    @Test
    fun `POPULAR_ANIME_SELECTOR matches only sidebar postsNew entries`() {
        val doc = Jsoup.parse(homeSidebarFixture, "https://donghuanosekai.com")
        val elements = doc.select(DonghuaNoSekai.POPULAR_ANIME_SELECTOR)
        assertEquals(3, elements.size)
        assertEquals(
            listOf(
                "https://donghuanosekai.com/one-way-or-another",
                "https://donghuanosekai.com/doupo-cangqiong-shuang-di-zhi-zhan-o-filme",
                "https://donghuanosekai.com/zhen-dao-ge-3a-temporada",
            ),
            elements.map { it.attr("href") },
        )
    }

    @Test
    fun `parsePopularItem extracts href, decoded h4 title, and vertical cover poster`() {
        val doc = Jsoup.parse(homeSidebarFixture, "https://donghuanosekai.com")
        val items = doc.select(DonghuaNoSekai.POPULAR_ANIME_SELECTOR).map(DonghuaNoSekai::parsePopularItem)

        assertEquals("https://donghuanosekai.com/one-way-or-another", items[0].url)
        assertEquals("One Way or Another", items[0].title)
        assertEquals("https://cdn.dnskcdn.link/2026/12/COV.png.webp", items[0].thumbnailUrl)

        assertEquals("https://donghuanosekai.com/doupo-cangqiong-shuang-di-zhi-zhan-o-filme", items[1].url)
        assertEquals("Doupo Cangqiong: Shuang Di Zhi Zhan \u2013 O Filme", items[1].title)
        assertEquals("https://cdn.dnskcdn.link/2026/11/Doupo-COV.jpg.webp", items[1].thumbnailUrl)

        assertEquals("https://donghuanosekai.com/zhen-dao-ge-3a-temporada", items[2].url)
        assertEquals("Zhen Dao Ge \u2013 3ª Temporada", items[2].title)
        assertEquals("https://cdn.dnskcdn.link/2026/10/Zhen-COV.jpg.webp", items[2].thumbnailUrl)
    }

    @Test
    fun `parsePopularItem falls back to title attribute when h4 is absent`() {
        val doc = Jsoup.parse(
            """<a href="https://donghuanosekai.com/legacy-donghua" title="Legacy Title"><img src="https://cdn.dnskcdn.link/legacy.webp"></a>""",
            "https://donghuanosekai.com",
        )
        val anime = DonghuaNoSekai.parsePopularItem(doc.selectFirst("a")!!)
        assertEquals("https://donghuanosekai.com/legacy-donghua", anime.url)
        assertEquals("Legacy Title", anime.title)
        assertEquals("https://cdn.dnskcdn.link/legacy.webp", anime.thumbnailUrl)
    }

    @Test
    fun `POPULAR_ANIME_SELECTOR returns empty when sidebar postsNew is missing`() {
        val doc = Jsoup.parse("""<div class="sidebarContent"><div class="empty"></div></div>""")
        assertEquals(0, doc.select(DonghuaNoSekai.POPULAR_ANIME_SELECTOR).size)
    }
}
