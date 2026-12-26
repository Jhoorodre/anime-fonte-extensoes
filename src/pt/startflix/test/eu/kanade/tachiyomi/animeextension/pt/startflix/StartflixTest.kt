package eu.kanade.tachiyomi.animeextension.pt.startflix

import eu.kanade.tachiyomi.animeextension.pt.startflix.extractors.WebPlayerExtractor
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartflixTest {

    @Test
    fun matchesRealMediaStreamUrlsOnly() {
        assertTrue(WebPlayerExtractor.isMediaStreamUrl("https://cdn.example.com/hls/master.m3u8"))
        assertTrue(WebPlayerExtractor.isMediaStreamUrl("https://cdn.example.com/video/1080p.m3u8?token=abc&exp=123"))
        assertTrue(WebPlayerExtractor.isMediaStreamUrl("https://cdn.example.com/stream/movie.MP4?sig=xyz"))
        assertTrue(WebPlayerExtractor.isMediaStreamUrl("https://cdn.example.com/stream/movie.mp4#t=10"))

        assertFalse(WebPlayerExtractor.isMediaStreamUrl("https://cdn.example.com/hls/hls.min.js"))
        assertFalse(WebPlayerExtractor.isMediaStreamUrl("https://cdn.example.com/hls/config.json"))
        assertFalse(WebPlayerExtractor.isMediaStreamUrl("https://cdn.example.com/player.m3u8.js"))
        assertFalse(WebPlayerExtractor.isMediaStreamUrl("https://analytics.example.com/track?u=video.mp4"))
        assertFalse(WebPlayerExtractor.isMediaStreamUrl(""))
        assertFalse(WebPlayerExtractor.isMediaStreamUrl("not-a-url"))
    }

    @Test
    fun webViewTimeoutAllowsSpaEmbedInitialization() {
        assertTrue(WebPlayerExtractor.TIMEOUT_SEC >= 12L)
    }

    @Test
    fun cleansSeoPrefixAndBrandFromSynopsis() {
        val raw = "Assistir KAKEGURUI TWIN Online, Determinada a ascender socialmente no Startflix."
        assertEquals(
            "Determinada a ascender socialmente no .",
            Startflix.cleanSynopsis(raw),
        )
    }

    @Test
    fun parsesPanelEpisodeCardsDeduplicatedAndReversed() {
        val html = """
            <html><body>
              <ul class="header-navigation">
                <li data-season-id="10" data-season-number="1">Temporada 1</li>
              </ul>
              <div class="cards">
                <div class="card">
                  <h2 class="card-title">Dublado</h2>
                  <ul>
                    <li data-episode-id="101" data-season-id="10"><a href="#">Episódio 1</a></li>
                    <li data-episode-id="102" data-season-id="10"><a href="#">Episódio 2</a></li>
                    <li data-episode-id="102" data-season-id="10"><a href="#">Episódio 2</a></li>
                  </ul>
                </div>
                <div class="card">
                  <h2 class="card-title">Legendado</h2>
                  <ul>
                    <li data-episode-id="201" data-season-id="10"><a href="#">Episódio 1</a></li>
                  </ul>
                </div>
              </div>
            </body></html>
        """.trimIndent()
        val episodes = Startflix.parsePanelEpisodes(Jsoup.parse(html, "https://www.painel-aso.sbs/embed/138183"))

        assertEquals(3, episodes.size)
        assertEquals("Temp. 1 - Episódio 1 - (Legendado)", episodes[0].name)
        assertEquals("https://www.painel-aso.sbs/episodio/201", episodes[0].url)
        assertEquals(1F, episodes[0].episodeNumber, 0.001F)
        assertEquals("Temp. 1 - Episódio 2 - (Dublado)", episodes[1].name)
        assertEquals("https://www.painel-aso.sbs/episodio/102", episodes[1].url)
        assertEquals("Temp. 1 - Episódio 1 - (Dublado)", episodes[2].name)
    }

    @Test
    fun parsesFlatEpisodeListFallbackAndHandles404Page() {
        val flatHtml = """
            <html><body>
              <ul>
                <li data-episode-id="301" data-season-id="99"><a href="#">Ep 3</a></li>
              </ul>
            </body></html>
        """.trimIndent()
        val flatEpisodes = Startflix.parsePanelEpisodes(Jsoup.parse(flatHtml, "https://www.painel-aso.sbs/embed/99"))
        assertEquals(1, flatEpisodes.size)
        assertEquals("Temp. 1 - Ep 3", flatEpisodes[0].name)
        assertEquals(3F, flatEpisodes[0].episodeNumber, 0.001F)
        assertEquals("https://www.painel-aso.sbs/episodio/301", flatEpisodes[0].url)

        val notFoundEpisodes = Startflix.parsePanelEpisodes(Jsoup.parse("<html><body>404 Not Found</body></html>"))
        assertTrue(notFoundEpisodes.isEmpty())
    }
}
