package eu.kanade.tachiyomi.animeextension.pt.anikatsu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AnikatsuTest {

    @Test
    fun `decodeJwPlayerPlayUrl extracts savedly source from live play query param`() {
        val url = "https://anikatsu.top/jwplayer/?play=aWQ9NTQyOCZzb3VyY2U9aHR0cHMlM0ElMkYlMkZjZG4uc2F2ZWRseS5uZXQlMkZ1dXp1OTR6eSZ0eXBlPW1wNA=="
        assertEquals("https://cdn.savedly.net/uuzu94zy", Anikatsu.decodeJwPlayerPlayUrl(url))
        assertNull(Anikatsu.decodeJwPlayerPlayUrl("https://anikatsu.top/jwplayer/?other=1"))
    }

    @Test
    fun `decodeJwPlayerHtmlPayload decodes live xor payload`() {
        val payload = "TBMAXlUEFwpAUUBEQhcPThhSAlkXElRGB11YSRwKUBUYU1NHQAlbSRsbGBJbCVQGUhNcFVEVQUARAxsfQhFXTAAJVAIMAlcEVFhWUQYGB1UOCVNVCwUDAAQAAlNTB1cCGUNUGV0EQx8AWFdbVhZaEUQeVAcLVxoBUxZrdUAFXExFUBFEZj5xVQ9WWkNtJ0cEREU5GmZRBG89CAQIAhRqIHprKGhuJHcdJnVrcWQnaiR2clVoZixAXBZQZ0VQO2ogcQUidHtTA289CwwCUQADBFVuFV9WFQYeFVxWQBBIFwJYXQlFG1sXE1JbA1VUUBdNFV0PWVJDDxIKTUBAQV4aTlZfD1xYFUZFTE1bQBBIFw1YVgkVA0MXHEBYQURdRg9DUVAKRFxDGRIWXExEEF4XMVhGA0VcBRVSGxl+ZxI0WQBOVBQVFUNZQA1KXRIIRkEORxwKUl8VFxxAX1hRQQwXWxVZEkNJEg8fTVhaWVkFQRJCHxJYSU5CQE9aW15GAVsVGEUOUlQERh8GVltAXgVMFwUeB0RKBEFDTVNDQF4FTARFHgxASQ1USQdLGlZeBUYJGUIRURsc"
        val key = "71f79a50b9402d5a"
        val html = """<script>(function(_0xP,_0xK){})("$payload", "$key");</script>"""
        assertEquals("https://cdn.savedly.net/b5pyhnyy", Anikatsu.decodeJwPlayerHtmlPayload(html))
        assertNull(Anikatsu.decodeJwPlayerHtmlPayload("<html></html>"))
    }

    @Test
    fun `normalizeSavedlyUrl appends mp4 suffix only when extension is missing`() {
        assertEquals("https://cdn.savedly.net/uuzu94zy?.mp4", Anikatsu.normalizeSavedlyUrl("https://cdn.savedly.net/uuzu94zy"))
        assertEquals("https://cdn.savedly.net/uuzu94zy?token=1&.mp4", Anikatsu.normalizeSavedlyUrl("https://cdn.savedly.net/uuzu94zy?token=1"))
        assertEquals("https://cdn.savedly.net/video.mp4", Anikatsu.normalizeSavedlyUrl("https://cdn.savedly.net/video.mp4"))
        assertEquals("https://cdn.savedly.net/master.m3u8", Anikatsu.normalizeSavedlyUrl("https://cdn.savedly.net/master.m3u8"))
    }

    @Test
    fun `parseWpCatalogJson and matchAnimeMeta resolve mismatched anime slugs in 2 requests worth of data`() {
        val sampleJson = """
            [
              {"slug":"horror-collector","link":"https://anikatsu.top/anime/horror-collector/","title":{"rendered":"Kyoufu Collector"}},
              {"slug":"black-clover","link":"https://anikatsu.top/anime/black-clover/","title":{"rendered":"Black Clover"}},
              {"slug":"mashle-magia-e-musculos","link":"https://anikatsu.top/anime/mashle-magia-e-musculos/","title":{"rendered":"Mashle: Magia e M&#250;sculos"}},
              {"slug":"tokyo-revengers","link":"https://anikatsu.top/anime/tokyo-revengers/","title":{"rendered":"Tokyo Revengers"}}
            ]
        """.trimIndent()

        val catalog = Anikatsu.parseWpCatalogJson(sampleJson).associateBy { it.slug }
        assertEquals(4, catalog.size)

        val kyoufu = Anikatsu.matchAnimeMeta(catalog, "Kyoufu Collector &#8211; Episódio 12", "kyoufu-collector-episodio-12")
        assertNotNull(kyoufu)
        assertEquals("https://anikatsu.top/anime/horror-collector/", kyoufu!!.url)

        val blackClover = Anikatsu.matchAnimeMeta(catalog, "Black Clover S2 – Episódio 13", "black-clover-s2-episodio-13")
        assertNotNull(blackClover)
        assertEquals("https://anikatsu.top/anime/black-clover/", blackClover!!.url)

        val mashle = Anikatsu.matchAnimeMeta(catalog, "MASHLE: MAGIA E MÚSCULOS S2 – Episódio 1", "mashle-s2-episodio-1")
        assertNotNull(mashle)
        assertEquals("https://anikatsu.top/anime/mashle-magia-e-musculos/", mashle!!.url)

        val tokyo = Anikatsu.matchAnimeMeta(catalog, "Tokyo Revengers &#8211; Santen Sensou Hen – Episódio 4", "tokyo-revengers-episodio-4")
        assertNotNull(tokyo)
        assertEquals("https://anikatsu.top/anime/tokyo-revengers/", tokyo!!.url)
    }

    @Test
    fun `cleanAnimeTitle handles en-dash and accented episodio`() {
        assertEquals("Kyoufu Collector", Anikatsu.cleanAnimeTitle("Kyoufu Collector &#8211; Episódio 12"))
        assertEquals("Black Clover S2", Anikatsu.cleanAnimeTitle("Black Clover S2 – Episódio 13"))
        assertEquals("Demons Crest", Anikatsu.cleanAnimeTitle("Demons Crest - Episodio 1"))
    }

    @Test
    fun `buildSearchUrl encodes query safely with pagination`() {
        assertEquals("https://anikatsu.top/?s=demons", Anikatsu.buildSearchUrl("https://anikatsu.top", 1, "demons"))
        assertEquals("https://anikatsu.top/page/2/?s=black%20clover", Anikatsu.buildSearchUrl("https://anikatsu.top", 2, "black clover"))
    }
}
