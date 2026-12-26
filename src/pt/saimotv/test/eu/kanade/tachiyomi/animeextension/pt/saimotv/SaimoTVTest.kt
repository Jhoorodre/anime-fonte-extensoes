package eu.kanade.tachiyomi.animeextension.pt.saimotv

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SaimoTVTest {

    private val baseUrl = "https://saimotv.com"

    @Test
    fun `resolveGenreSlug maps movie and TV genre slugs per content type`() {
        assertEquals("", resolveGenreSlug("filmes", ""))
        assertEquals("", resolveGenreSlug("animes", ""))

        // /filmes uses unmerged slugs
        assertEquals("acao", resolveGenreSlug("filmes", "acao"))
        assertEquals("aventura", resolveGenreSlug("filmes", "aventura"))
        assertEquals("fantasia", resolveGenreSlug("filmes", "fantasia"))
        assertEquals("ficcao-cientifica", resolveGenreSlug("filmes", "ficcao-cientifica"))
        assertEquals("suspense", resolveGenreSlug("filmes", "suspense"))
        assertEquals("terror", resolveGenreSlug("filmes", "terror"))
        assertEquals("historia", resolveGenreSlug("filmes", "historia"))

        // /animes, /series, /doramas use merged TV genre slugs
        for (tipo in listOf("animes", "series", "doramas")) {
            assertEquals("acao-e-aventura", resolveGenreSlug(tipo, "acao"))
            assertEquals("acao-e-aventura", resolveGenreSlug(tipo, "aventura"))
            assertEquals("ficcao-e-fantasia", resolveGenreSlug(tipo, "fantasia"))
            assertEquals("ficcao-e-fantasia", resolveGenreSlug(tipo, "ficcao-cientifica"))
            assertEquals("drama", resolveGenreSlug(tipo, "drama"))
            assertEquals("comedia", resolveGenreSlug(tipo, "comedia"))
        }

        // Unsupported genre slugs per category fall back to empty (no 404)
        assertEquals("", resolveGenreSlug("animes", "terror"))
        assertEquals("", resolveGenreSlug("animes", "suspense"))
        assertEquals("", resolveGenreSlug("animes", "historia"))
        assertEquals("animacao", resolveGenreSlug("animes", "animacao"))
        assertEquals("romance", resolveGenreSlug("animes", "romance"))

        assertEquals("", resolveGenreSlug("series", "terror"))
        assertEquals("", resolveGenreSlug("series", "suspense"))
        assertEquals("historia", resolveGenreSlug("series", "historia"))
        assertEquals("animacao", resolveGenreSlug("series", "animacao"))

        assertEquals("", resolveGenreSlug("doramas", "animacao"))
        assertEquals("", resolveGenreSlug("doramas", "historia"))
        assertEquals("", resolveGenreSlug("doramas", "romance"))
        assertEquals("", resolveGenreSlug("doramas", "suspense"))
        assertEquals("", resolveGenreSlug("doramas", "terror"))
        assertEquals("misterio", resolveGenreSlug("doramas", "misterio"))
    }

    @Test
    fun `buildCatalogUrl builds valid genre and pagination URLs for every category`() {
        assertEquals(
            "https://saimotv.com/filmes/genero/acao",
            SaimoTV.buildCatalogUrl(baseUrl, "filmes", "acao", 1),
        )
        assertEquals(
            "https://saimotv.com/animes/genero/acao-e-aventura",
            SaimoTV.buildCatalogUrl(baseUrl, "animes", "acao", 1),
        )
        assertEquals(
            "https://saimotv.com/series/genero/acao-e-aventura/pagina/2",
            SaimoTV.buildCatalogUrl(baseUrl, "series", "acao", 2),
        )
        assertEquals(
            "https://saimotv.com/doramas/genero/acao-e-aventura",
            SaimoTV.buildCatalogUrl(baseUrl, "doramas", "acao", 1),
        )
        assertEquals(
            "https://saimotv.com/animes/genero/ficcao-e-fantasia/pagina/3",
            SaimoTV.buildCatalogUrl(baseUrl, "animes", "ficcao-cientifica", 3),
        )
        assertEquals(
            "https://saimotv.com/animes",
            SaimoTV.buildCatalogUrl(baseUrl, "animes", "terror", 1),
        )
        assertEquals(
            "https://saimotv.com/doramas/pagina/2",
            SaimoTV.buildCatalogUrl(baseUrl, "doramas", "animacao", 2),
        )
    }

    @Test
    fun `buildCatalogUrl integrates with TipoFilter and GeneroFilter`() {
        val tipo = TipoFilter()
        val genero = GeneroFilter()
        // Select "Ação" (index 1)
        genero.state = 1

        tipo.state = 0 // Filmes
        assertEquals(
            "https://saimotv.com/filmes/genero/acao",
            SaimoTV.buildCatalogUrl(baseUrl, tipo.toPath(), genero.toSlug(), 1),
        )
        tipo.state = 1 // Séries
        assertEquals(
            "https://saimotv.com/series/genero/acao-e-aventura",
            SaimoTV.buildCatalogUrl(baseUrl, tipo.toPath(), genero.toSlug(), 1),
        )
        tipo.state = 2 // Animes
        assertEquals(
            "https://saimotv.com/animes/genero/acao-e-aventura",
            SaimoTV.buildCatalogUrl(baseUrl, tipo.toPath(), genero.toSlug(), 1),
        )
        tipo.state = 3 // Doramas
        assertEquals(
            "https://saimotv.com/doramas/genero/acao-e-aventura",
            SaimoTV.buildCatalogUrl(baseUrl, tipo.toPath(), genero.toSlug(), 1),
        )
    }

    @Test
    fun `NEXT_PAGE_SELECTOR ignores hero section and matches only real pager next link`() {
        val homeWithHeroOnly = Jsoup.parse(
            """
            <main>
                <section class="hero" aria-labelledby="home-title"><h1>Saimo TV</h1></section>
                <section class="section"><div class="poster-grid"><a class="poster-card" href="/serie/a"></a></div></section>
            </main>
            """.trimIndent(),
        )
        assertNull(homeWithHeroOnly.selectFirst(SaimoTV.NEXT_PAGE_SELECTOR))

        val listingPageOne = Jsoup.parse(
            """
            <nav class="pager" aria-label="Páginas">
                <span class="pager-group"><span class="on" aria-current="page">1</span></span>
                <span class="pager-group"><a href="/series/pagina/2">2</a></span>
                <a rel="next" href="/series/pagina/2">Próxima ›</a>
            </nav>
            """.trimIndent(),
        )
        assertNotNull(listingPageOne.selectFirst(SaimoTV.NEXT_PAGE_SELECTOR))

        val lastPage = Jsoup.parse(
            """
            <nav class="pager" aria-label="Páginas">
                <a rel="prev" href="/doramas/pagina/5">‹ Anterior</a>
                <span class="pager-group"><a href="/doramas">1</a></span>
                <span class="pager-group"><span class="on" aria-current="page">6</span></span>
            </nav>
            """.trimIndent(),
        )
        assertNull(lastPage.selectFirst(SaimoTV.NEXT_PAGE_SELECTOR))

        val singlePageGenre = Jsoup.parse(
            """
            <div class="poster-grid">
                <a class="poster-card" href="/serie/a"></a>
            </div>
            """.trimIndent(),
        )
        assertNull(singlePageGenre.selectFirst(SaimoTV.NEXT_PAGE_SELECTOR))
    }
}
