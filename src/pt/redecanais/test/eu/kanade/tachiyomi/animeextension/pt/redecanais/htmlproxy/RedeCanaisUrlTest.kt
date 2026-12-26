package eu.kanade.tachiyomi.animeextension.pt.redecanais.htmlproxy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RedeCanaisUrlTest {
    @Test
    fun recognizesCurrentAndLegacyHosts() {
        assertTrue("redecanais.city".isRedeCanaisHost())
        assertTrue("www.redecanais.city".isRedeCanaisHost())
        assertTrue("redecanais.plus".isRedeCanaisHost())
        assertTrue("www.redecanais.plus".isRedeCanaisHost())
        assertTrue("redecanaisby.cfd".isRedeCanaisHost())
        assertTrue("www.redecanaisby.cfd".isRedeCanaisHost())
        assertFalse("example.com".isRedeCanaisHost())
        assertFalse("evilredecanais.com".isRedeCanaisHost())
    }

    @Test
    fun rewritesMirrorHostsToBaseHost() {
        assertEquals(
            "https://redecanais.city/flash-lista-de-episodios_0000038db.html?audio=dub",
            "https://www.redecanais.plus/flash-lista-de-episodios_0000038db.html?audio=dub"
                .toRedeCanaisHost("redecanais.city"),
        )
        assertEquals(
            "https://redecanais.city/player3/server.php?vid=1.mp4",
            "https://www.redecanaisby.cfd/player3/server.php?vid=1.mp4"
                .toRedeCanaisHost("redecanais.city"),
        )
        assertEquals(
            "https://redecanais.city/naruto-lista-de-episodios_0000088ad.html?audio=dub",
            "https://www.redecanais.city/naruto-lista-de-episodios_0000088ad.html?audio=dub"
                .toRedeCanaisHost("redecanais.city"),
        )
        assertEquals(
            "https://redecanaisby.cfd/player3/server.php?vid=1.mp4",
            "https://www.redecanaisby.cfd/player3/server.php?vid=1.mp4"
                .toRedeCanaisHost("redecanaisby.cfd"),
        )
    }

    @Test
    fun keepsExternalUrls() {
        val external = "https://cdn.example.com/video.mp4"
        assertEquals(external, external.toRedeCanaisHost("redecanais.city"))
    }
}
