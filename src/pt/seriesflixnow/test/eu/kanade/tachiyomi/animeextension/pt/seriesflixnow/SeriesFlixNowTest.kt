package eu.kanade.tachiyomi.animeextension.pt.seriesflixnow

import okhttp3.Headers
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SeriesFlixNowTest {

    @Test
    fun testSeriesDetailsParsing() {
        val doc = Jsoup.parse(
            """
            <div class="filme-meta">
                <h1>Dexter – Assistir Online Grátis em HD (Série Completa)</h1>
                <p class="info-item">Categorias: <a href="/genero/drama">Drama</a> <a href="/genero/suspense">Suspense</a></p>
            </div>
            <section class="seo-content"><p>Um analista forense de Miami.</p></section>
            """.trimIndent(),
        )

        assertEquals("Dexter", SeriesFlixParser.title(doc))
        assertEquals("Drama, Suspense", SeriesFlixParser.genres(doc))
        assertEquals(
            "Um analista forense de Miami.",
            SeriesFlixParser.synopsis(
                Jsoup.parse("<div class=\"sinopse\">Um analista forense de Miami.</div>"),
            ),
        )
    }

    @Test
    fun testMovieDetailsParsing() {
        val doc = Jsoup.parse(
            """
            <div class="filme-meta">
                <h1>Assistir Love (2015) Online Dublado e Legendado</h1>
                <p>Categorias: <a href="/genero/drama">Drama</a> <a href="/genero/romance">Romance</a></p>
            </div>
            <section class="filme-informacoes">
                <p><strong>Sinopse:</strong> Uma história de amor em Paris.</p>
            </section>
            """.trimIndent(),
        )

        assertEquals("Love (2015)", SeriesFlixParser.title(doc))
        assertEquals("Drama, Romance", SeriesFlixParser.genres(doc))
        assertEquals("Uma história de amor em Paris.", SeriesFlixParser.synopsis(doc))
    }

    @Test
    fun testPlenoPlayerTokenExtraction() {
        val tvHtml = "<script>var TVSHOW_TOKEN = '1797452425.abc123'; var DIRECT_EPISODE_ID = 1;</script>"
        val movieHtml = "url: `/api`, data: { action : 'getPlayer', video_id, player_token: '1797452449.def456' }"

        assertEquals("1797452425.abc123", SeriesFlixParser.playerToken(tvHtml))
        assertEquals("1797452449.def456", SeriesFlixParser.playerToken(movieHtml))
    }

    @Test
    fun testPlenoPlayerIdsParsing() {
        val optionsJson = """
            {"data":{"options":[{"ID":"dyn:episode:53241:vaiquecol"},{"ID":1065984}]}}
        """.trimIndent()
        assertEquals(
            listOf("dyn:episode:53241:vaiquecol", "1065984"),
            SeriesFlixParser.episodePlayerIds(optionsJson),
        )

        val movieHtml = """
            <script>
              const template = `<div class="player_select_item" data-id="${'$'}{player['ID']}"></div>`;
            </script>
            <div class="player_select_item" data-id="dyn:movie:15579:vaiquecol"></div>
            <div class="player_select_item" data-id="dyn:movie:15579:superflix"></div>
        """.trimIndent()
        assertEquals(
            listOf("dyn:movie:15579:vaiquecol", "dyn:movie:15579:superflix"),
            SeriesFlixParser.moviePlayerIds(movieHtml),
        )
    }

    @Test
    fun testDefaultBaseUrlAndPlenoHeaders() {
        assertEquals("https://www.seriesflixzone.com", SeriesFlixPlayerExtractor.DEFAULT_BASE_URL)
        val headers = SeriesFlixPlayerExtractor.buildPlenoHeaders(Headers.Builder().build())
        assertEquals("https://www.seriesflixzone.com/", headers["Referer"])
        assertEquals("https://www.seriesflixzone.com", headers["Origin"])

        val custom = SeriesFlixPlayerExtractor.buildPlenoHeaders(
            Headers.Builder().build(),
            "https://mirror.example.com/",
        )
        assertEquals("https://mirror.example.com/", custom["Referer"])
        assertEquals("https://mirror.example.com", custom["Origin"])
    }

    @Test
    fun testFirePlayerPackedHashAndSubtitles() {
        val packedHtml = """
            <html><head><title>Pobre Play</title></head><body>
            <script>eval(function(p,a,c,k,e,d){e=function(c){return c};if(!''.replace(/^/,String)){while(c--){d[c]=k[c]||c}k=[function(e){return d[e]}];e=function(){return'\\w+'};c=1};while(c--){if(k[c]){p=p.replace(new RegExp('\\b'+e(c)+'\\b','g'),k[c])}}return p}('0("1",{"2":[{"3":"4","5":"6:\\/\\/7.8\\/9\\/10.11","12":"13"}]});',10,14,'FirePlayer|4324e8d0d37b110ee1a4f1633ac52df5|tracks|kind|captions|file|https|nensel|xyz|cdn|subtitle_por|vtt|label|Portuguese'.split('|'),0,{}))</script>
            </body></html>
        """.trimIndent()

        assertEquals("4324e8d0d37b110ee1a4f1633ac52df5", SeriesFlixParser.firePlayerHash(packedHtml))
        assertEquals(
            listOf("https://nensel.xyz/cdn/subtitle_por.vtt" to "Portuguese"),
            SeriesFlixParser.firePlayerSubtitleTracks(packedHtml),
        )
    }

    @Test
    fun testFirePlayerHashReturnsNullWhenUnavailable() {
        val unavailableHtml = "<html><head><title>Vídeo indisponível neste canal</title></head><body></body></html>"
        assertNull(SeriesFlixParser.firePlayerHash(unavailableHtml))
    }

    @Test
    fun testFirePlayerPlaylistsPrefersSecuredLink() {
        val json = """
            {"videoSource":"https:\/\/vaiquecol.com\/cdn\/hls\/abc\/master.txt","securedLink":"https:\/\/vaiquecol.com\/cdn\/hls\/abc\/master.m3u8?md5=sig&expires=123"}
        """.trimIndent()

        assertEquals(
            listOf(
                "https://vaiquecol.com/cdn/hls/abc/master.m3u8?md5=sig&expires=123",
                "https://vaiquecol.com/cdn/hls/abc/master.txt",
            ),
            SeriesFlixParser.firePlayerPlaylists(json, "https://vaiquecol.com/embed2/1399-1-1"),
        )
    }
}
