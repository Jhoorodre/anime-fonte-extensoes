package eu.kanade.tachiyomi.animeextension.pt.newreiwa

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NewReiwaTest {

    @Test
    fun `thumbnailFromDocument prefers valid og image`() {
        val html = """
            <html>
              <head>
                <meta property="og:image" content="https://i.imgur.com/og-cover.png" />
              </head>
              <body>
                <article class="single-page-article clr">
                  <div class="entry clr">
                    <img data-src="https://i.imgur.com/body-cover.png" src="data:image/gif;base64,AAAA" />
                  </div>
                </article>
              </body>
            </html>
        """.trimIndent()

        val doc = Jsoup.parse(html, "https://newreiwa.com/kamen-rider-example/")

        assertEquals("https://i.imgur.com/og-cover.png", NewReiwa.thumbnailFromDocument(doc))
    }

    @Test
    fun `thumbnailFromDocument falls back to article data-src when og image is missing`() {
        val html = """
            <html>
              <head>
                <meta property="og:title" content="Kamen Rider My-Th" />
              </head>
              <body>
                <header>
                  <img src="https://newreiwa.com/wp-content/uploads/2021/03/banner_Kamen_Rider_Zeztz-extras.png" />
                </header>
                <article class="single-page-article clr">
                  <div class="entry clr" itemprop="text">
                    <div class="wp-block-image">
                      <figure class="aligncenter">
                        <img data-lazyloaded="1"
                             src="data:image/gif;base64,R0lGODdhAQABAPAAAMPDwwAAACwAAAAAAQABAAACAkQBADs="
                             data-src="https://i.imgur.com/8Z75dOR.png"
                             alt="Kamen Rider My-Th" />
                      </figure>
                    </div>
                  </div>
                </article>
              </body>
            </html>
        """.trimIndent()

        val doc = Jsoup.parse(html, "https://newreiwa.com/kamen-rider-my-th/")

        assertEquals("https://i.imgur.com/8Z75dOR.png", NewReiwa.thumbnailFromDocument(doc))
    }

    @Test
    fun `thumbnailFromDocument falls back when og image is blank data uri or logo`() {
        val invalidOgValues = listOf(
            "",
            "data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7",
            "https://newreiwa.com/wp-content/uploads/cropped-logo.png",
        )
        invalidOgValues.forEach { og ->
            val html = """
                <html>
                  <head><meta property="og:image" content="$og" /></head>
                  <body>
                    <article id="post-42">
                      <div class="entry-content">
                        <img data-lazy-src="https://i.imgur.com/fallback-cover.jpeg" src="data:image/svg+xml;base64,AAAA" />
                      </div>
                    </article>
                  </body>
                </html>
            """.trimIndent()

            val doc = Jsoup.parse(html, "https://newreiwa.com/kamen-rider-gavv/")

            assertEquals("https://i.imgur.com/fallback-cover.jpeg", NewReiwa.thumbnailFromDocument(doc))
        }
    }

    @Test
    fun `normalizeImageUrl handles protocol-relative imgur and filters invalid hosts`() {
        assertEquals("https://i.imgur.com/abc123.png", NewReiwa.normalizeImageUrl("https://imgur.com/abc123.png"))
        assertEquals("https://i.imgur.com/abc123.png", NewReiwa.normalizeImageUrl("http://imgur.com/abc123.png"))
        assertEquals("https://newreiwa.com/cover.png", NewReiwa.normalizeImageUrl("//newreiwa.com/cover.png"))
        assertNull(NewReiwa.normalizeImageUrl("data:image/gif;base64,AAAA"))
        assertNull(NewReiwa.normalizeImageUrl("https://newreiwa.com/avatar/user.png"))
        assertNull(NewReiwa.normalizeImageUrl("https://newreiwa.com/logotipo.png"))
        assertNull(NewReiwa.normalizeImageUrl("https://newreiwa.com/cropped-logo.png"))
    }

    @Test
    fun `imageUrl reads lazy data-src from directory card instead of base64 placeholder`() {
        val html = """
            <article class="single-page-article clr">
              <div class="entry clr">
                <a href="https://newreiwa.com/kamen-rider-my-th/">
                  <img data-lazyloaded="1"
                       src="data:image/gif;base64,R0lGODdhAQABAPAAAMPDwwAAACwAAAAAAQABAAACAkQBADs="
                       data-src="https://i.imgur.com/VmbnQlO.png"
                       alt="Kamen Rider My-Th" />
                </a>
              </div>
            </article>
        """.trimIndent()

        val doc = Jsoup.parse(html, "https://newreiwa.com/kamen-rider/")
        val img = doc.selectFirst("img")!!

        assertEquals("https://i.imgur.com/VmbnQlO.png", NewReiwa.imageUrl(img))
    }

    @Test
    fun `thumbnailFromDocument returns null when no valid image exists`() {
        val html = """
            <html>
              <body>
                <article class="single-page-article clr">
                  <div class="entry clr">
                    <img src="data:image/gif;base64,AAAA" />
                    <img src="https://newreiwa.com/wp-content/uploads/logotipo.png" />
                  </div>
                </article>
              </body>
            </html>
        """.trimIndent()

        val doc = Jsoup.parse(html, "https://newreiwa.com/empty/")

        assertNull(NewReiwa.thumbnailFromDocument(doc))
    }

    @Test
    fun `imageUrl skips blank data-lazy-src instead of resolving base uri`() {
        val html = """
            <img data-lazy-src="  "
                 data-src="https://i.imgur.com/real-cover.png"
                 src="data:image/gif;base64,AAAA" />
        """.trimIndent()

        val doc = Jsoup.parse(html, "https://newreiwa.com/kamen-rider-my-th/")
        val img = doc.selectFirst("img")!!

        assertEquals("https://i.imgur.com/real-cover.png", NewReiwa.imageUrl(img))
    }
}
