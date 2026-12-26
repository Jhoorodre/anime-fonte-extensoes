package eu.kanade.tachiyomi.animeextension.pt.yumefree

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YumeFreeTest {

    @Test
    fun `extractEpisodes parses single-quoted DooPlay tvshow HTML in descending order`() {
        val html = """
            <html><body>
              <div id='seasons'>
                <div class='se-c'>
                  <div class='se-q'><span class='se-t se-o'>1</span><span class='title'>Temporada 1 <i>Dec. 26, 2026</i></span></div>
                  <div class='se-a' style="display:block">
                    <ul class='episodios'>
                      <li class='mark-1'>
                        <div class='imagen'><img src='https://image.tmdb.org/t/p/original/xuJ0F9RfKvVSJNDg2usurQ9WvY5.jpg'></div>
                        <div class='numerando'>1 - 1</div>
                        <div class='episodiotitle'>
                          <a href='https://yumefree.online/episodes/naruto-classico-episodio_1-dublado/'>Episodio 1</a>
                          <span class='date'>Dec. 26, 2026</span>
                        </div>
                      </li>
                      <li class='mark-2'>
                        <div class='imagen'><img src='https://image.tmdb.org/t/p/original/xuJ0F9RfKvVSJNDg2usurQ9WvY5.jpg'></div>
                        <div class='numerando'>1 - 2</div>
                        <div class='episodiotitle'>
                          <a href='https://yumefree.online/episodes/naruto-classico-episodio_2-dublado/'>Episodio 2</a>
                          <span class='date'>Dec. 26, 2026</span>
                        </div>
                      </li>
                    </ul>
                  </div>
                </div>
              </div>
            </body></html>
        """.trimIndent()

        val doc = Jsoup.parse(html, "https://yumefree.online/tvshows/naruto-classico-dublado/")
        val episodes = YumeFree.extractEpisodes(doc, "https://yumefree.online") { if (it == "Dec. 26, 2026") 1798243200000L else 0L }

        assertEquals(2, episodes.size)
        assertEquals("Temp. 1 - Ep. 2 - Episodio 2", episodes[0].name)
        assertEquals(2F, episodes[0].episodeNumber)
        assertEquals("/episodes/naruto-classico-episodio_2-dublado/", episodes[0].url)
        assertEquals(1798243200000L, episodes[0].dateUpload)
        assertEquals("Temp. 1 - Ep. 1 - Episodio 1", episodes[1].name)
        assertEquals("/episodes/naruto-classico-episodio_1-dublado/", episodes[1].url)
    }

    @Test
    fun `extractEpisodes skips placeholder li none without throwing`() {
        val html = """
            <html><body>
              <div id='seasons'>
                <div class='se-c'>
                  <div class='se-q'><span class='se-t se-o'>1</span></div>
                  <div class='se-a' style="display:block">
                    <ul class='episodios'>
                      <li class='none'>Ainda nao ha episodios nesta temporada</li>
                    </ul>
                  </div>
                </div>
              </div>
            </body></html>
        """.trimIndent()

        val doc = Jsoup.parse(html, "https://yumefree.online/tvshows/tales-of-demons-and-gods/")
        val episodes = YumeFree.extractEpisodes(doc, "https://yumefree.online")

        assertTrue(episodes.isEmpty())
        assertTrue(doc.selectFirst("div#seasons div.se-c") != null)
    }

    @Test
    fun `extractEpisodes returns empty for movie pages without seasons`() {
        val html = "<html><body><h1>Spy x Family Codigo Branco</h1></body></html>"
        val doc = Jsoup.parse(html, "https://yumefree.online/movies/spy-x-family-codigo-branco/")

        val episodes = YumeFree.extractEpisodes(doc, "https://yumefree.online")

        assertTrue(episodes.isEmpty())
        assertTrue(doc.selectFirst("div#seasons div.se-c") == null)
    }

    @Test
    fun `classifyEmbedHost recognizes abyss, okru, vidara, vidmoly, and blogger hosts`() {
        assertEquals(YumeFree.EmbedHost.ABYSS, YumeFree.classifyEmbedHost("https://abysscdn.com/?v=uv2nYL1CX"))
        assertEquals(YumeFree.EmbedHost.ABYSS, YumeFree.classifyEmbedHost("https://player.abyssplayer.com/?v=hu0QF6Hdmf"))
        assertEquals(YumeFree.EmbedHost.ABYSS, YumeFree.classifyEmbedHost("https://short.icu/abc123"))
        assertEquals(YumeFree.EmbedHost.OKRU, YumeFree.classifyEmbedHost("https://ok.ru/videoembed/19998122838750?nochat=1"))
        assertEquals(YumeFree.EmbedHost.OKRU, YumeFree.classifyEmbedHost("https://m.ok.ru/videoembed/19998048520926"))
        assertEquals(YumeFree.EmbedHost.VIDARA, YumeFree.classifyEmbedHost("https://vidara.to/e/abc123"))
        assertEquals(YumeFree.EmbedHost.VIDARA, YumeFree.classifyEmbedHost("https://morningmarkets.ink/e/abc123"))
        assertEquals(YumeFree.EmbedHost.VIDMOLY, YumeFree.classifyEmbedHost("https://vidmoly.biz/embed-fdshc5z25z7h.html"))
        assertEquals(YumeFree.EmbedHost.VIDMOLY, YumeFree.classifyEmbedHost("https://vidmoly.to/embed-abc.html"))
        assertEquals(YumeFree.EmbedHost.BLOGGER, YumeFree.classifyEmbedHost("https://www.blogger.com/video.g?token=XYZ"))
        assertEquals(YumeFree.EmbedHost.UNKNOWN, YumeFree.classifyEmbedHost("https://streamcash.to/embed/p0gDVltAXE"))
        assertEquals(YumeFree.EmbedHost.UNKNOWN, YumeFree.classifyEmbedHost("https://evil-ok.ru.example.com/video"))
        assertEquals(YumeFree.EmbedHost.UNKNOWN, YumeFree.classifyEmbedHost("https://evilvidmoly.com/embed-abc.html"))
        assertEquals(YumeFree.EmbedHost.UNKNOWN, YumeFree.classifyEmbedHost("not-a-url"))
    }

    @Test
    fun `isDirectStreamUrl accepts direct media paths and rejects html embeds`() {
        assertTrue(YumeFree.isDirectStreamUrl("https://cdn.example.com/video/master.m3u8?token=1"))
        assertTrue(YumeFree.isDirectStreamUrl("https://cdn.example.com/video/ep1.mp4"))
        assertTrue(YumeFree.isDirectStreamUrl("https://cdn.example.com/video/ep1.mkv"))
        assertFalse(YumeFree.isDirectStreamUrl("https://streamcash.to/embed/p0gDVltAXE"))
        assertFalse(YumeFree.isDirectStreamUrl("not-a-url"))
    }
}
