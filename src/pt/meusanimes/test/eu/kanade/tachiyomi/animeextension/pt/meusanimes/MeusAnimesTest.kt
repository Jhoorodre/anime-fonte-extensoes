package eu.kanade.tachiyomi.animeextension.pt.meusanimes

import eu.kanade.tachiyomi.animesource.model.SAnime
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MeusAnimesTest {

    @Test
    fun `fullSizePosterUrl strips wordpress resize suffix`() {
        assertEquals(
            "https://meusanimes.blog/wp-content/uploads/2026/12/htNohqrYEwuz4fCa9ATVF90s58S.jpg",
            MeusAnimes.fullSizePosterUrl("https://meusanimes.blog/wp-content/uploads/2026/12/htNohqrYEwuz4fCa9ATVF90s58S-185x278.jpg"),
        )
        assertEquals(
            "https://meusanimes.blog/wp-content/uploads/2025/04/zAYRe2bJxpWTVrwwmBc00VFkAf4.jpg",
            MeusAnimes.fullSizePosterUrl("https://meusanimes.blog/wp-content/uploads/2025/04/zAYRe2bJxpWTVrwwmBc00VFkAf4-150x150.jpg"),
        )
        assertNull(MeusAnimes.fullSizePosterUrl("   "))
    }

    @Test
    fun `parseListingPage extracts animes with full-res covers and detects next page`() {
        val html = """
            <html><body>
              <article id="post-103694" class="item tvshows">
                <div class="poster">
                  <img src="https://meusanimes.blog/wp-content/uploads/2026/12/htNohqrYEwuz4fCa9ATVF90s58S-185x278.jpg" alt="Sword Art Online">
                  <a href="https://meusanimes.blog/a/sword-art-online/"></a>
                </div>
                <div class="data"><h3><a href="https://meusanimes.blog/a/sword-art-online/">Sword Art Online</a></h3></div>
              </article>
              <div class="pagination">
                <span>Página 1 de 111</span>
                <span class="current">1</span>
                <a href="https://meusanimes.blog/a/page/2/" class="inactive">2</a>
                <a class="arrow_pag" href="https://meusanimes.blog/a/page/2/"><i id="nextpagination" class="fas fa-caret-right"></i></a>
              </div>
            </body></html>
        """.trimIndent()
        val page = MeusAnimes.parseListingPage(Jsoup.parse(html))
        assertTrue(page.hasNextPage)
        assertEquals(1, page.items.size)
        assertEquals("Sword Art Online", page.items[0].title)
        assertEquals("/a/sword-art-online/", page.items[0].url)
        assertEquals(
            "https://meusanimes.blog/wp-content/uploads/2026/12/htNohqrYEwuz4fCa9ATVF90s58S.jpg",
            page.items[0].thumbnailUrl,
        )
    }

    @Test
    fun `parseSearchOrListingPage filters out episodes and detects last page`() {
        val html = """
            <html><body>
              <div class="result-item">
                <article>
                  <div class="image"><a href="https://meusanimes.blog/a/naruto-dublado/">
                    <img src="https://meusanimes.blog/wp-content/uploads/2026/09/9ptbVZpKNy5NY9D4zq4KGiYWRQY-150x150.jpg" alt="Naruto Dublado" />
                  </a></div>
                  <div class="details"><div class="title"><a href="https://meusanimes.blog/a/naruto-dublado/">Naruto Dublado</a></div></div>
                </article>
              </div>
              <div class="result-item">
                <article>
                  <div class="image"><a href="https://meusanimes.blog/e/naruto-1-episodio-1/"></a></div>
                  <div class="details"><div class="title"><a href="https://meusanimes.blog/e/naruto-1-episodio-1/">Naruto Ep 1</a></div></div>
                </article>
              </div>
              <div class="pagination">
                <a href="https://meusanimes.blog/page/1/?s=naruto" class="inactive">1</a>
                <span class="current">2</span>
              </div>
            </body></html>
        """.trimIndent()
        val page = MeusAnimes.parseSearchOrListingPage(Jsoup.parse(html))
        assertFalse(page.hasNextPage)
        assertEquals(1, page.items.size)
        assertEquals("Naruto Dublado", page.items[0].title)
        assertEquals("/a/naruto-dublado/", page.items[0].url)
        assertEquals(
            "https://meusanimes.blog/wp-content/uploads/2026/09/9ptbVZpKNy5NY9D4zq4KGiYWRQY.jpg",
            page.items[0].thumbnailUrl,
        )
    }

    @Test
    fun `parseAnimeDetails cleans title synopsis genres status and uses og image`() {
        val html = """
            <html><head>
              <meta property="og:image" content="https://meusanimes.blog/wp-content/uploads/2026/12/htNohqrYEwuz4fCa9ATVF90s58S.jpg" />
            </head><body>
              <div class="sheader">
                <div class="poster"><img src="https://meusanimes.blog/wp-content/uploads/2026/12/htNohqrYEwuz4fCa9ATVF90s58S-200x300.jpg"></div>
                <div class="data">
                  <h1>Sword Art Online Online</h1>
                  <div class="extra"><span class="date">Jul. 08, 2012</span></div>
                  <div class="sgeneros">
                    <a href="/g/acao/">Ação</a>
                    <a href="/g/em-lancamento/">Em Lançamento</a>
                    <a href="/g/letra-s/">Letra S</a>
                  </div>
                </div>
              </div>
              <div class="wp-content"><p>Assistir Sword Art Online Todos Episodios, Um jogo mortal de realidade virtual.</p></div>
              <div id="episodes"><ul class="episodios"><li></li></ul></div>
            </body></html>
        """.trimIndent()
        val details = MeusAnimes.parseAnimeDetails(Jsoup.parse(html))
        assertEquals("Sword Art Online", details.title)
        assertEquals(SAnime.ONGOING, details.status)
        assertEquals(listOf("Ação", "Em Lançamento"), details.genres)
        assertEquals("Lançamento: Jul. 08, 2012\n\nUm jogo mortal de realidade virtual.", details.description)
        assertEquals(
            "https://meusanimes.blog/wp-content/uploads/2026/12/htNohqrYEwuz4fCa9ATVF90s58S.jpg",
            details.thumbnailUrl,
        )
    }

    @Test
    fun `parseEpisodes sorts multi-season episodes descending and prefixes season`() {
        val html = """
            <html><body>
              <div id="seasons">
                <div class="se-c">
                  <div class="se-q"><span class="se-t">1</span></div>
                  <ul class="episodios">
                    <li><div class="numerando">1 - 1</div><div class="episodiotitle"><a href="https://meusanimes.blog/e/sao-1-1/">Episódio 1</a><span class="date">Jul. 08, 2012</span></div></li>
                    <li><div class="numerando">1 - 2</div><div class="episodiotitle"><a href="https://meusanimes.blog/e/sao-1-2/">Episódio 2</a><span class="date">Jul. 15, 2012</span></div></li>
                  </ul>
                </div>
                <div class="se-c">
                  <div class="se-q"><span class="se-t">2</span></div>
                  <ul class="episodios">
                    <li><div class="numerando">2 - 1</div><div class="episodiotitle"><a href="https://meusanimes.blog/e/sao-2-1/">Episódio 1</a><span class="date">Jul. 05, 2014</span></div></li>
                  </ul>
                </div>
              </div>
            </body></html>
        """.trimIndent()
        val episodes = MeusAnimes.parseEpisodes(Jsoup.parse(html))
        assertEquals(listOf("T2 - Episódio 1", "T1 - Episódio 2", "T1 - Episódio 1"), episodes.map { it.name })
        assertEquals(listOf("/e/sao-2-1/", "/e/sao-1-2/", "/e/sao-1-1/"), episodes.map { it.url })
        assertTrue(episodes[0].dateUpload > episodes[2].dateUpload)
    }

    @Test
    fun `buildGetVideoApiCall and expandFsPlayerWrapper parse serv01 routes`() {
        val apiCall = MeusAnimes.buildGetVideoApiCall("https://serv01.meusdoramas.club/#/video/45782/1/2/")
        assertNotNull(apiCall)
        assertEquals(
            "https://serv01.meusdoramas.club/posts/get-video.php?tmdb=45782&season_number=1&episode_number=2",
            apiCall!!.apiUrl,
        )
        assertEquals("Servidor 01", apiCall.serverName)

        val expanded = MeusAnimes.expandFsPlayerWrapper(
            "https://serv01.meusdoramas.club/e/?a=13110311/1/2/&b=13110311/1/1/&c=13110311/1/1/",
        )
        assertEquals(3, expanded.size)
        assertEquals(
            "https://serv2.meusdoramas.club/posts/get-video.php?tmdb=13110311&season_number=1&episode_number=1",
            expanded[1].apiUrl,
        )
        assertEquals("Servidor 02", expanded[1].serverName)
    }

    @Test
    fun `parseVideoMeusDoramasCandidates keeps valid direct streams and filters p2p and expired s3`() {
        val html = """
            <script>
            var allCandidates = [
              [{"file":"https:\/\/strm13.uqload.vc\/hls2\/03\/abc\/master.m3u8?t=1","label":"Original","type":"hls"}],
              [{"file":"https:\/\/p2p.playerp2p.com\/#sk5y5u","type":"hls","label":"Original"}],
              [{"file":"https:\/\/hugh.cdn.rumble.cloud\/v.mp4?X-Amz-Date=20260728T160632Z&X-Amz-Expires=10800","type":"video\/mp4","label":"Original"}],
              [{"file":"https:\/\/a41.filevideo1.com\/remote_control.php?file=720p.mp4","type":"video\/mp4","label":"720p"}]
            ];
            </script>
        """.trimIndent()
        val nowEpochSec = 1798328000L // Dec 2026
        val candidates = MeusAnimes.parseVideoMeusDoramasCandidates(html, nowEpochSec)
        assertEquals(2, candidates.size)
        assertEquals("https://strm13.uqload.vc/hls2/03/abc/master.m3u8?t=1", candidates[0].url)
        assertEquals("https://uqload.vc/", MeusAnimes.buildVideoHeaders(candidates[0].url)["Referer"])
        assertEquals("https://a41.filevideo1.com/remote_control.php?file=720p.mp4", candidates[1].url)
        assertEquals("720p", candidates[1].label)
        assertNull(MeusAnimes.buildVideoHeaders(candidates[1].url)["Referer"])
    }

    @Test
    fun `parseGetVideoResponse handles string and array payloads`() {
        val urlRes = MeusAnimes.parseGetVideoResponse(
            """{"success":true,"videoUrl":"https:\/\/www.blogger.com\/video.g?token=abc"}""",
        )
        assertEquals(
            MeusAnimes.Companion.GetVideoResult.Url("https://www.blogger.com/video.g?token=abc"),
            urlRes,
        )

        val arrRes = MeusAnimes.parseGetVideoResponse(
            """{"success":true,"videoUrl":[{"label":"720p","file":"https:\/\/cdn.example.com\/ep.mp4"}]}""",
        )
        assertTrue(arrRes is MeusAnimes.Companion.GetVideoResult.DirectList)
        assertNull(MeusAnimes.parseGetVideoResponse("""{"success":false,"message":"not found"}"""))
    }
}
