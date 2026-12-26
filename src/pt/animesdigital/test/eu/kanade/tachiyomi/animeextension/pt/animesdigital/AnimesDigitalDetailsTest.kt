package eu.kanade.tachiyomi.animeextension.pt.animesdigital

import eu.kanade.tachiyomi.animesource.model.SAnime
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Unit tests for anime details parsing (genres, status, cover, metadata) on captured HTML snippets.
 */
class AnimesDigitalDetailsTest {

    private val baseUrl = "https://animesdigital.org"

    // Captured from https://animesdigital.org/anime/a/brtnnngb005 (2026-12-26)
    private val borutoHtml = """
        <!DOCTYPE html>
        <html>
        <body>
            <div class="rwl">
                <div class="clw">
                    <div class="poster"><img src="https://animesdigital.org/wp-content/uploads/2021/12/assistir-boruto-naruto-next-generations-dublado-todos-os-episodios-online-animes-online.jpg" alt="Assistir Boruto: Naruto Next Generations Dublado Online em HD"></div>
                    <button class="btn-favoritar favoritar"><i class='bx bx-heart'></i> Favoritar</button>
                </div>
                <div class="crw">
                    <div class="dados">
                        <h1>Boruto: Naruto Next Generations Dublado</h1>
                        <div class="b_flex b_wrap" data-nosnippet>
                            <div class="info"><span>Ano</span>2017</div>
                            <div class="info"><span>Estúdio</span>Studio Pierrot</div>
                        </div>
                        <div class="genres b_flex b_wrap" data-nosnippet>
                            <div class="genre"><a href="https://animesdigital.org/genero/acao">Ação</a></div>
                            <div class="genre"><a href="https://animesdigital.org/genero/artes-marciais">Artes Marciais</a></div>
                            <div class="genre"><a href="https://animesdigital.org/genero/aventura">Aventura</a></div>
                            <div class="genre"><a href="https://animesdigital.org/genero/shounen">Shounen</a></div>
                            <div class="genre"><a href="https://animesdigital.org/genero/super-poderes">Super Poderes</a></div>
                        </div>
                        <div class="sinopse">Após o desfecho bem-sucedido da Quarta Guerra Mundial Shinobi, Konohagakure desfruta de um período de paz.</div>
                    </div>
                </div>
            </div>
        </body>
        </html>
    """.trimIndent()

    // Captured from https://animesdigital.org/anime/a/22555222255001 (2026-12-26)
    private val blackClover2Html = """
        <!DOCTYPE html>
        <html>
        <body>
            <div class="rwl">
                <div class="clw">
                    <div class="poster"><img src="https://animesdigital.org/wp-content/uploads/2025/07/Black-Clover-2EP.jpg" alt="Assistir Black Clover 2 Online em HD"></div>
                    <button class="btn-favoritar favoritar"><i class='bx bx-heart'></i> Favoritar</button>
                </div>
                <div class="crw">
                    <div class="dados">
                        <h1>Black Clover 2</h1>
                        <div class="b_flex b_wrap" data-nosnippet>
                            <div class="info"><span>Ano</span>2026</div>
                            <div class="info"><span>Estúdio</span>?</div>
                        </div>
                        <div class="genres b_flex b_wrap" data-nosnippet>
                        </div>
                        <div class="sinopse">Black Clover 2 Segunda Temporada De Black Clover</div>
                    </div>
                </div>
            </div>
        </body>
        </html>
    """.trimIndent()

    @Test
    fun parsesNestedGenreItemsCoverAndStudioFromBorutoSnippet() {
        val doc = Jsoup.parse(borutoHtml, "$baseUrl/anime/a/brtnnngb005")
        val anime = AnimesDigital.parseAnimeDetails(doc)

        assertEquals("Boruto: Naruto Next Generations Dublado", anime.title)
        assertEquals(
            "https://animesdigital.org/wp-content/uploads/2021/12/assistir-boruto-naruto-next-generations-dublado-todos-os-episodios-online-animes-online.jpg",
            anime.thumbnailUrl,
        )
        assertEquals("Studio Pierrot", anime.artist)
        assertEquals("Ação, Artes Marciais, Aventura, Shounen, Super Poderes", anime.genre)
        assertEquals(SAnime.UNKNOWN, anime.status)
        assertEquals(
            "Após o desfecho bem-sucedido da Quarta Guerra Mundial Shinobi, Konohagakure desfruta de um período de paz.",
            anime.description,
        )
    }

    @Test
    fun handlesEmptyGenresContainerUnknownStudioAndSiteCoverFromBlackClover2Snippet() {
        val doc = Jsoup.parse(blackClover2Html, "$baseUrl/anime/a/22555222255001")
        val anime = AnimesDigital.parseAnimeDetails(doc)

        assertEquals("Black Clover 2", anime.title)
        assertEquals(
            "https://animesdigital.org/wp-content/uploads/2025/07/Black-Clover-2EP.jpg",
            anime.thumbnailUrl,
        )
        assertNull(anime.artist)
        assertEquals("", anime.genre)
        assertEquals(SAnime.UNKNOWN, anime.status)
        assertEquals("Black Clover 2 Segunda Temporada De Black Clover", anime.description)
    }

    @Test
    fun parsesDirectLinksInsidePluralGenresContainerWithoutDuplicates() {
        val html = """
            <div class="clw">
                <div class="poster"><img data-lazy-src="https://animesdigital.org/poster.jpg" src="https://animesdigital.org/placeholder.jpg"></div>
                <div class="playon">Em Lançamento</div>
            </div>
            <div class="crw">
                <div class="dados">
                    <h1>Exemplo</h1>
                    <div class="genres b_flex b_wrap">
                        <a href="/genero/acao">Ação</a>
                        <div class="genre"><a href="/genero/fantasia">Fantasia</a></div>
                        <a href="/genero/acao">Ação</a>
                    </div>
                    <div class="sinopse">Sinopse teste.</div>
                </div>
            </div>
        """.trimIndent()
        val anime = AnimesDigital.parseAnimeDetails(Jsoup.parse(html, "$baseUrl/anime/a/exemplo"))

        assertEquals("https://animesdigital.org/poster.jpg", anime.thumbnailUrl)
        assertEquals("Ação, Fantasia", anime.genre)
        assertEquals(SAnime.ONGOING, anime.status)
    }

    @Test
    fun parsesCompletedStatusWhenPlayonBadgePresent() {
        val html = """
            <div class="clw">
                <div class="poster"><img src="https://animesdigital.org/poster.jpg"></div>
                <div class="playon">Completo</div>
            </div>
            <div class="crw">
                <div class="dados">
                    <h1>Concluído</h1>
                    <div class="genres"></div>
                    <div class="sinopse">Fim.</div>
                </div>
            </div>
        """.trimIndent()
        val anime = AnimesDigital.parseAnimeDetails(Jsoup.parse(html, "$baseUrl/anime/a/concluido"))

        assertEquals(SAnime.COMPLETED, anime.status)
    }
}
