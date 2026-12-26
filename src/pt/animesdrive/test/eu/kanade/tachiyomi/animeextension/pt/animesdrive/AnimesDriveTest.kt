package eu.kanade.tachiyomi.animeextension.pt.animesdrive

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Test

class AnimesDriveTest {

    @Test
    fun `extractGenrePath handles cloud and online hosts with or without trailing slash`() {
        assertEquals("genre/acao", AnimesDrive.extractGenrePath("https://animesdrive.cloud/genre/acao"))
        assertEquals("genre/acao", AnimesDrive.extractGenrePath("https://animesdrive.cloud/genre/acao/"))
        assertEquals("genre/acao", AnimesDrive.extractGenrePath("https://animesdrive.online/genre/acao"))
        assertEquals("genre/acao", AnimesDrive.extractGenrePath("https://animesdrive.online/genre/acao/"))
    }

    @Test
    fun `extractGenrePath handles alternate mirrors, query strings, fragments, and percent-encoding`() {
        assertEquals(
            "genre/action-adventure",
            AnimesDrive.extractGenrePath("https://www.animesdrive.xyz/genre/action-adventure/?page=2#list"),
        )
        assertEquals(
            "genre/a%C3%A7%C3%A3o",
            AnimesDrive.extractGenrePath(" https://animesdrive.cloud/genre/a%C3%A7%C3%A3o/ "),
        )
        assertEquals(
            "genre/aventura",
            AnimesDrive.extractGenrePath("http://animesdrive.cloud/genre/aventura"),
        )
    }

    @Test
    fun `extractGenrePath handles relative paths and blank or root URLs`() {
        assertEquals("genre/drama", AnimesDrive.extractGenrePath("/genre/drama/"))
        assertEquals("genre/drama", AnimesDrive.extractGenrePath("genre/drama/?ref=menu#top"))
        assertEquals("", AnimesDrive.extractGenrePath("https://animesdrive.cloud/"))
        assertEquals("", AnimesDrive.extractGenrePath("   "))
    }

    @Test
    fun `extracted genre path composes valid animesdrive cloud search url`() {
        val segment = AnimesDrive.extractGenrePath("https://animesdrive.cloud/genre/acao")
        val url = "https://animesdrive.cloud".toHttpUrl().newBuilder()
            .addEncodedPathSegments(segment)
            .addPathSegment("")
            .addQueryParameter("s", "")
            .addQueryParameter("orderby", "date")
            .addQueryParameter("order", "desc")
            .build()
            .toString()

        assertEquals("https://animesdrive.cloud/genre/acao/?s=&orderby=date&order=desc", url)
    }
}
