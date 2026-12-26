package eu.kanade.tachiyomi.animeextension.pt.pifansubs

import eu.kanade.tachiyomi.animeextension.pt.pifansubs.extractors.IncVideoExtractor
import okhttp3.Headers
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sun.misc.Unsafe

class PiFansubsTest {
    private val source: TestPiFansubs by lazy {
        val field = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }
        val unsafe = field.get(null) as Unsafe
        unsafe.allocateInstance(TestPiFansubs::class.java) as TestPiFansubs
    }

    private class TestPiFansubs : PiFansubs() {
        override val id: Long get() = 2457282111412357647L
        override val name: String get() = "Pi Fansubs"
        override val lang: String get() = "pt-BR"
        override val baseUrl: String get() = "https://pifansubs.club"
        override val selectFilterText: String get() = "<Selecione>"

        fun testGenresListSelector(): String = genresListSelector()
        fun testGenresListParse(doc: org.jsoup.nodes.Document) = genresListParse(doc)
        fun testPlayerName(el: org.jsoup.nodes.Element): String = playerName(el)
        fun testEmbedUrl(el: org.jsoup.nodes.Element): String = embedUrl(el)
    }

    @Test
    fun `genresListParse extracts genres from nav genres list`() {
        val html = """
            <html><body>
              <div class="dt_mainmeta">
                <nav class="genres">
                  <h2 class="widget-title">Gêneros</h2>
                  <ul class="genres falsescroll">
                    <li class="cat-item cat-item-407"><a href="https://pifansubs.club/genre/18/">+18</a> <i>70</i></li>
                    <li class="cat-item cat-item-429"><a href="https://pifansubs.club/genre/acao/">Ação</a> <i>38</i></li>
                    <li class="cat-item cat-item-430"><a href="https://pifansubs.club/genre/bromance/">Bromance</a> <i>24</i></li>
                  </ul>
                </nav>
              </div>
            </body></html>
        """.trimIndent()

        val doc = Jsoup.parse(html, "https://pifansubs.club/")
        val items = source.testGenresListParse(doc)

        assertEquals("nav.genres ul.genres li > a", source.testGenresListSelector())
        assertEquals(4, items.size)
        assertEquals("<Selecione>" to "", items[0])
        assertEquals("+18" to "genre/18", items[1])
        assertEquals("Ação" to "genre/acao", items[2])
        assertEquals("Bromance" to "genre/bromance", items[3])
    }

    @Test
    fun `embedUrl normalizes protocol-relative and blank attributes`() {
        val doc = Jsoup.parse(
            """
            <div id="source-player-1" class="source-box"><iframe data-src="//tabvid.top/?v=UcvUbTOv-"></iframe></div>
            <div id="source-player-2" class="source-box"><iframe src="https://fsst.online/embed/1112311"></iframe></div>
            <div id="source-player-3" class="source-box"><iframe src="   "></iframe></div>
            """.trimIndent(),
        )
        val iframes = doc.select("div.source-box iframe")
        assertEquals("https://tabvid.top/?v=UcvUbTOv-", source.testEmbedUrl(iframes[0]))
        assertEquals("tabvid.top", source.testPlayerName(iframes[0]))
        assertEquals("https://fsst.online/embed/1112311", source.testEmbedUrl(iframes[1]))
        assertEquals("fsst.online", source.testPlayerName(iframes[1]))
        assertEquals("", source.testEmbedUrl(iframes[2]))
    }

    @Test
    fun `isTabvidOrAbyssHost matches tabvid and abyss mirrors only`() {
        assertTrue(PiFansubs.isTabvidOrAbyssHost("tabvid.top"))
        assertTrue(PiFansubs.isTabvidOrAbyssHost("www.tabvid.top"))
        assertTrue(PiFansubs.isTabvidOrAbyssHost("player.abyssplayer.com"))
        assertTrue(PiFansubs.isTabvidOrAbyssHost("short.icu"))
        assertFalse(PiFansubs.isTabvidOrAbyssHost("fsst.online"))
        assertFalse(PiFansubs.isTabvidOrAbyssHost("pifansubs.club"))
    }

    @Test
    fun `IncVideoExtractor isSupportedHost matches fsst csst and incvideo`() {
        assertTrue(IncVideoExtractor.isSupportedHost("fsst.online"))
        assertTrue(IncVideoExtractor.isSupportedHost("www.fsst.online"))
        assertTrue(IncVideoExtractor.isSupportedHost("csst.online"))
        assertTrue(IncVideoExtractor.isSupportedHost("incvideo1.online"))
        assertTrue(IncVideoExtractor.isSupportedHost("www.incvideo1.online"))
        assertFalse(IncVideoExtractor.isSupportedHost("tabvid.top"))
        assertFalse(IncVideoExtractor.isSupportedHost("pifansubs.plus"))
    }

    @Test
    fun `parsePlayerJsVideos extracts deduplicated single mp4 with Referer and no Origin`() {
        val html = """
            <script>
              if (isMobile.iOS()) {
                var player = new Playerjs({
                  file:"https://www.incvideo1.online/get_file/12/token/1112000/1112311/1112311_360p.mp4/",
                });
              } else {
                var player = new Playerjs({
                  file:"https://www.incvideo1.online/get_file/12/token/1112000/1112311/1112311_360p.mp4/",
                });
              }
            </script>
        """.trimIndent()
        val pageUrl = "https://incvideo1.online/embed/1112311"
        val baseHeaders = Headers.headersOf("User-Agent", "TestAgent", "Referer", "https://pifansubs.club/")

        val videos = IncVideoExtractor.parsePlayerJsVideos(html, pageUrl, baseHeaders)
        assertEquals(1, videos.size)
        assertEquals("https://www.incvideo1.online/get_file/12/token/1112000/1112311/1112311_360p.mp4/", videos[0].videoUrl)
        assertEquals("IncVideo - 360p", videos[0].videoTitle)
        assertEquals(360, videos[0].resolution)
        assertEquals(pageUrl, videos[0].headers?.get("Referer"))
        assertEquals(null, videos[0].headers?.get("Origin"))
    }

    @Test
    fun `parsePlayerJsVideos extracts and sorts multi-quality mp4 list`() {
        val html = """
            <script>
              var player = new Playerjs({
                file:"[360p]https://www.incvideo1.online/get_file/16/t1/1084680_360p.mp4/,[720p]https://www.incvideo1.online/get_file/16/t2/1084680_720p.mp4/",
              });
            </script>
        """.trimIndent()
        val videos = IncVideoExtractor.parsePlayerJsVideos(
            html = html,
            pageUrl = "https://incvideo1.online/embed/1084680",
            baseHeaders = Headers.headersOf("Referer", "https://pifansubs.club/"),
        )
        assertEquals(2, videos.size)
        assertEquals(720, videos[0].resolution)
        assertEquals("IncVideo - 720p", videos[0].videoTitle)
        assertEquals(360, videos[1].resolution)
        assertEquals("IncVideo - 360p", videos[1].videoTitle)
    }

    @Test
    fun `vip banner episode produces zero player iframes`() {
        val html = """
            <div id='dooplay_player_content'>
              <div id='source-player-trailer' class='source-box'><div class='pframe'></div></div>
              <div id='source-player-1' class='source-box'>
                <div class='pframe'>
                  <a href="https://pifansubs.plus/">
                    <img src="https://pifansubs.club/wp-content/uploads/2026/12/Banner-VIP-PiFansubs-plus.png" alt="PiFansubs Plus">
                  </a>
                </div>
              </div>
            </div>
        """.trimIndent()
        val doc = Jsoup.parse(html, "https://pifansubs.club/episodios/love-warriors-1x1/")
        assertTrue(doc.select("div.source-box:not(#source-player-trailer) iframe").isEmpty())
    }
}
