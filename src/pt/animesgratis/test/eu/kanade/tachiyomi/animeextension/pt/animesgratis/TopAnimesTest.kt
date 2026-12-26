package eu.kanade.tachiyomi.animeextension.pt.animesgratis

import eu.kanade.tachiyomi.animeextension.pt.animesgratis.extractors.EmbedPlayerExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TopAnimesTest {

    @Test
    fun `isM3u8Url matches m3u8 urls with end, query, fragment, and mime hints`() {
        assertTrue(EmbedPlayerExtractor.isM3u8Url("https://cdn.example.com/master.m3u8"))
        assertTrue(EmbedPlayerExtractor.isM3u8Url("https://cdn.example.com/MASTER.M3U8"))
        assertTrue(EmbedPlayerExtractor.isM3u8Url("https://cdn.example.com/master.m3u8?token=abc"))
        assertTrue(EmbedPlayerExtractor.isM3u8Url("https://cdn.example.com/master.m3u8#sub"))
        assertTrue(EmbedPlayerExtractor.isM3u8Url("https://cdn.example.com/stream?type=application/vnd.apple.mpegurl"))
        assertTrue(EmbedPlayerExtractor.isM3u8Url("https://cdn.example.com/stream?format=mpegurl"))
    }

    @Test
    fun `isM3u8Url rejects non-m3u8 urls and false extension matches`() {
        assertFalse(EmbedPlayerExtractor.isM3u8Url("https://cdn.example.com/video.mp4"))
        assertFalse(EmbedPlayerExtractor.isM3u8Url("https://cdn.example.com/master.m3u8.bak"))
        assertFalse(EmbedPlayerExtractor.isM3u8Url("https://cdn.example.com/master.m3u8x"))
        assertFalse(EmbedPlayerExtractor.isM3u8Url("https://cdn.example.com/playlist?id=123"))
    }

    @Test
    fun `parseStreams parses jwplayer sources with labels and normalizes protocol-relative urls`() {
        val html = """
            <script>
            jwplayer("player").setup({
                sources: [
                    {file: "//cdn.example.com/720.m3u8?t=1", label: "720p"},
                    {file: "https:\/\/cdn.example.com\/1080.mp4", label: "1080p"}
                ]
            });
            </script>
        """.trimIndent()
        val streams = EmbedPlayerExtractor.parseStreams(html)
        assertEquals(
            listOf(
                "https://cdn.example.com/720.m3u8?t=1" to "720p",
                "https://cdn.example.com/1080.mp4" to "1080p",
            ),
            streams,
        )
    }

    @Test
    fun `parseStreams parses jwplayer file var jw file`() {
        val html = """file: jw.file, sources: [{file:"https://cdn.example.com/ep.m3u8"}]"""
        val streams = EmbedPlayerExtractor.parseStreams(html)
        assertEquals(listOf("https://cdn.example.com/ep.m3u8" to ""), streams)
    }

    @Test
    fun `parseStreams parses playerjs multi-quality list`() {
        val html = """
            var player = new Playerjs({
                id: 'Video123',
                file:"[360p]https://www.incvideo1.online/get_file/360p.mp4/,[1080p]https://www.incvideo1.online/get_file/1080p.mp4/",
            });
        """.trimIndent()
        val streams = EmbedPlayerExtractor.parseStreams(html)
        assertEquals(
            listOf(
                "https://www.incvideo1.online/get_file/360p.mp4/" to "360p",
                "https://www.incvideo1.online/get_file/1080p.mp4/" to "1080p",
            ),
            streams,
        )
    }

    @Test
    fun `parseStreams parses cloudplay var V direct mp4`() {
        val html = """<script>(function(){var V="https://08tcxab4bdtihz6azza.alibabacdn.net/abc?token=xyz&ht=video/mp4&cdn=2",T="mp4";var p=jwplayer("player").setup({sources:[{file:V,type:T}]});})();</script>"""
        val streams = EmbedPlayerExtractor.parseStreams(html)
        assertEquals(
            listOf("https://08tcxab4bdtihz6azza.alibabacdn.net/abc?token=xyz&ht=video/mp4&cdn=2" to ""),
            streams,
        )
    }

    @Test
    fun `parseStreams returns null when no supported player pattern is present`() {
        assertNull(EmbedPlayerExtractor.parseStreams("<html><body>empty</body></html>"))
    }
}
