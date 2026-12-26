package eu.kanade.tachiyomi.animeextension.pt.aniture

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Test

class AnitureTest {

    private val baseUrl = "https://aniture-pt.com.br"

    @Test
    fun `extractFrameUrls reads lazy-loaded data-src iframes`() {
        val bloggerUrl = "https://www.blogger.com/video.g?token=AD6v5dzHSim7WQOb"
        val doc = Jsoup.parse(
            """
            <div class='dooplay_player'>
                <div id='source-player-trailer' class='source-box'>
                    <div class='pframe'><iframe data-src='https://www.youtube.com/embed/trailer'></iframe></div>
                </div>
                <div id='source-player-1' class='source-box'>
                    <div class='pframe'>
                        <iframe class='metaframe rptss' data-src='$bloggerUrl' frameborder='0' allowfullscreen></iframe>
                    </div>
                </div>
            </div>
            """.trimIndent(),
            baseUrl,
        )

        assertEquals(listOf(bloggerUrl), Aniture.extractFrameUrls(doc).map { it.toString() })
    }

    @Test
    fun `extractFrameUrls falls back to src attribute`() {
        val bloggerUrl = "https://www.blogger.com/video.g?token=STANDARD_SRC"
        val strpUrl = "https://animes.strp2p.com/#abc123"
        val doc = Jsoup.parse(
            """
            <div id='source-player-1' class='source-box'>
                <div class='pframe'><iframe src='$bloggerUrl'></iframe></div>
            </div>
            <div id='source-player-2' class='source-box'>
                <div class='pframe'><iframe src='$strpUrl'></iframe></div>
            </div>
            """.trimIndent(),
            baseUrl,
        )

        assertEquals(listOf(bloggerUrl, strpUrl), Aniture.extractFrameUrls(doc).map { it.toString() })
    }

    @Test
    fun `extractFrameUrls prefers valid data-src over placeholder src and falls back when data-src is blank or non-http`() {
        val lazyUrl = "https://www.blogger.com/video.g?token=LAZY_WINS"
        val fallbackSrc = "https://animes.strp2p.com/#fallback"
        val invalidDataSrcFallback = "https://miixdrop.top/e/xyz123"
        val doc = Jsoup.parse(
            """
            <div id='source-player-1' class='source-box'>
                <div class='pframe'><iframe data-src='$lazyUrl' src='about:blank'></iframe></div>
            </div>
            <div id='source-player-2' class='source-box'>
                <div class='pframe'><iframe data-src='   ' src='$fallbackSrc'></iframe></div>
            </div>
            <div id='source-player-3' class='source-box'>
                <div class='pframe'><iframe data-src='about:blank' src='$invalidDataSrcFallback'></iframe></div>
            </div>
            <div id='source-player-4' class='source-box'>
                <div class='pframe'><iframe data-src='$lazyUrl'></iframe></div>
            </div>
            <div id='source-player-5' class='source-box'>
                <div class='pframe'><iframe></iframe></div>
            </div>
            """.trimIndent(),
            baseUrl,
        )

        assertEquals(
            listOf(lazyUrl, fallbackSrc, invalidDataSrcFallback),
            Aniture.extractFrameUrls(doc).map { it.toString() },
        )
    }

    @Test
    fun `extractFrameUrls resolves protocol-relative data-src and src URLs`() {
        val doc = Jsoup.parse(
            """
            <div id='source-player-1' class='source-box'>
                <div class='pframe'><iframe data-src='//www.blogger.com/video.g?token=REL1'></iframe></div>
            </div>
            <div id='source-player-2' class='source-box'>
                <div class='pframe'><iframe src='//animes.strp2p.com/#rel2'></iframe></div>
            </div>
            """.trimIndent(),
            baseUrl,
        )

        assertEquals(
            listOf("https://www.blogger.com/video.g?token=REL1", "https://animes.strp2p.com/#rel2"),
            Aniture.extractFrameUrls(doc).map { it.toString() },
        )
    }
}
