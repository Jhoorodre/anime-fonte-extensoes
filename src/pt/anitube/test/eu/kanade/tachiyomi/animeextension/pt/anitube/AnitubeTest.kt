package eu.kanade.tachiyomi.animeextension.pt.anitube

import eu.kanade.tachiyomi.animeextension.pt.anitube.extractors.AnitubeExtractor
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sun.misc.Unsafe

class AnitubeTest {
    private val extractor: AnitubeExtractor by lazy {
        val field = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }
        val unsafe = field.get(null) as Unsafe
        unsafe.allocateInstance(AnitubeExtractor::class.java) as AnitubeExtractor
    }

    @Test
    fun `default baseUrl points to live gashita domain`() {
        assertEquals("https://www.gashita.info", Anitube.DEFAULT_BASE_URL)
    }

    @Test
    fun `extractMetaRefreshUrl handles base64 token padding, spaces, and uppercase URL`() {
        val content1 = "0; url=https://rs12fbv.lol/data15.php?token=abcDEF123=="
        assertEquals(
            "https://rs12fbv.lol/data15.php?token=abcDEF123==",
            AnitubeExtractor.extractMetaRefreshUrl(content1),
        )

        val content2 = "0; URL = 'https://www.coempregos.com.br/?token=xyz=='"
        assertEquals(
            "https://www.coempregos.com.br/?token=xyz==",
            AnitubeExtractor.extractMetaRefreshUrl(content2),
        )

        assertNull(AnitubeExtractor.extractMetaRefreshUrl("5"))
    }

    @Test
    fun `extractAdsAndAdblockUrls supports single and double quotes`() {
        val singleQuotePlayer = """
            var ADS_URL = 'https://cdn.taboola.com/libtrc/unpkg/tfa.js';
            $.post('https://ads.animeyabu.net/adblock2.php', {category:'client', type:'premium'});
        """.trimIndent()
        assertEquals(
            "https://cdn.taboola.com/libtrc/unpkg/tfa.js" to "https://ads.animeyabu.net/adblock2.php",
            AnitubeExtractor.extractAdsAndAdblockUrls(singleQuotePlayer),
        )

        val doubleQuotePlayer = """
            var urlToFetch = "https://cdn.taboola.com/libtrc/unpkg/tfa.js";
            $.post( "https://ads.animeyabu.net/adblock2.php" , {category:"client"});
        """.trimIndent()
        assertEquals(
            "https://cdn.taboola.com/libtrc/unpkg/tfa.js" to "https://ads.animeyabu.net/adblock2.php",
            AnitubeExtractor.extractAdsAndAdblockUrls(doubleQuotePlayer),
        )
    }

    @Test
    fun `fallback ads and adblock constants use live animeyabu and taboola endpoints`() {
        assertEquals("https://cdn.taboola.com/libtrc/unpkg/tfa.js", AnitubeExtractor.DEFAULT_ADS_URL)
        assertEquals("https://ads.animeyabu.net/adblock2.php", AnitubeExtractor.DEFAULT_ADBLOCK_URL)
    }

    @Test
    fun `extractPublicidadeCode and normalizeLink parse token responses and protocol-relative urls`() {
        val tokenResp = """[{"ads":"OK","publicidade":"?wmsAuthSign=abc123=="}]"""
        assertEquals("?wmsAuthSign=abc123==", extractor.extractPublicidadeCode(tokenResp))
        assertEquals("https://www.gashita.info/playerricas.php", extractor.normalizeLink("//www.gashita.info/playerricas.php"))
        assertEquals("https://www.gashita.info/playerricas.php", extractor.normalizeLink("https://www.gashita.info/playerricas.php"))
    }

    @Test
    fun `catalog and player selectors match gashita html structure`() {
        val homeHtml = """
            <div class="threeItensPerContent">
              <div class="epi_loop_item">
                <a href="/video/590769" title="Kyoufu Collector ep 12">
                  <img src="https://www.gashita.info/media/videos/tmb/590769/1.webp" title="Kyoufu Collector ep 12">
                </a>
              </div>
            </div>
            <div class="pagination">
              <a href="/?page=1" class="page-numbers current">1</a>
              <a href="/?page=2" class="page-numbers">2</a>
              <a href="/?page=2" class="page-numbers">Próximo »</a>
            </div>
        """.trimIndent()
        val homeDoc = Jsoup.parse(homeHtml, Anitube.DEFAULT_BASE_URL)
        assertEquals(1, homeDoc.select(Anitube.LATEST_UPDATES_SELECTOR).size)
        assertNotNull(homeDoc.selectFirst(Anitube.NEXT_PAGE_SELECTOR))

        val popHtml = """
            <div class="lista_de_animes">
              <div class="ani_loop_item_img">
                <a href="https://www.gashita.info/anime/compass-2-0-sentou-setsuri-kaiseki-system">
                  <img src="https://www.gashita.info/media/categories/video/test.jpg" title="#Compass 2.0">
                </a>
              </div>
            </div>
        """.trimIndent()
        val popDoc = Jsoup.parse(popHtml, Anitube.DEFAULT_BASE_URL)
        assertEquals(1, popDoc.select(Anitube.POPULAR_ANIME_SELECTOR).size)

        val videoHtml = """
            <div class="vp_vc video_container" id="p1"><a href="https://fatshark.xyz/filez4.php?t=1"></a></div>
            <div class="vp_vc video_container" id="p2"><a href="https://fatshark.xyz/filez4.php?t=2"></a></div>
            <div class="vp_vc video_container" id="p3"><a href="https://fatshark.xyz/filez4.php?t=3"></a></div>
        """.trimIndent()
        val videoDoc = Jsoup.parse(videoHtml, Anitube.DEFAULT_BASE_URL)
        val links = videoDoc.select(Anitube.VIDEO_CONTAINER_SELECTOR)
        assertEquals(3, links.size)
        assertTrue(links[0].attr("href").startsWith("https://fatshark.xyz/filez4.php"))

        val epHtml = """
            <div class="animepag_episodios_item">
              <a href="/video/531187" title="Ep 0">
                <div class="animepag_episodios_item_date">24/03/2025 às 03:25</div>
                <div class="animepag_episodios_item_views">EP 00</div>
              </a>
            </div>
        """.trimIndent()
        val epDoc = Jsoup.parse(epHtml, Anitube.DEFAULT_BASE_URL)
        assertEquals(1, epDoc.select(Anitube.EPISODE_LIST_SELECTOR).size)
    }
}
