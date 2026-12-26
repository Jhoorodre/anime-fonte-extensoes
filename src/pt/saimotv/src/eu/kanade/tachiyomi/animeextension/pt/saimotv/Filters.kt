package eu.kanade.tachiyomi.animeextension.pt.saimotv

import eu.kanade.tachiyomi.animesource.model.AnimeFilter

open class ContentTypeFilter(name: String, private val typeValues: Array<Pair<String, String>>) : AnimeFilter.Select<String>(name, typeValues.map { it.first }.toTypedArray()) {
    fun toPath(): String = typeValues[state].second
}

class TipoFilter :
    ContentTypeFilter(
        "Tipo de Conteúdo",
        arrayOf(
            "Filmes" to "filmes",
            "Séries" to "series",
            "Animes" to "animes",
            "Doramas" to "doramas",
        ),
    )

open class GenreFilter(name: String, private val genreValues: Array<Pair<String, String>>) : AnimeFilter.Select<String>(name, genreValues.map { it.first }.toTypedArray()) {
    fun toSlug(): String = genreValues[state].second
}

class GeneroFilter :
    GenreFilter(
        "Gênero",
        arrayOf(
            "Todos" to "",
            "Ação" to "acao",
            "Animação" to "animacao",
            "Aventura" to "aventura",
            "Comédia" to "comedia",
            "Crime" to "crime",
            "Documentário" to "documentario",
            "Drama" to "drama",
            "Família" to "familia",
            "Fantasia" to "fantasia",
            "Ficção científica" to "ficcao-cientifica",
            "História" to "historia",
            "Mistério" to "misterio",
            "Romance" to "romance",
            "Suspense" to "suspense",
            "Terror" to "terror",
        ),
    )

private val TV_GENRE_ALIASES = mapOf(
    "acao" to "acao-e-aventura",
    "aventura" to "acao-e-aventura",
    "fantasia" to "ficcao-e-fantasia",
    "ficcao-cientifica" to "ficcao-e-fantasia",
)

private val VALID_GENRES_BY_TYPE = mapOf(
    "filmes" to setOf(
        "acao",
        "animacao",
        "aventura",
        "comedia",
        "crime",
        "documentario",
        "drama",
        "familia",
        "fantasia",
        "ficcao-cientifica",
        "historia",
        "misterio",
        "romance",
        "suspense",
        "terror",
    ),
    "animes" to setOf(
        "acao-e-aventura",
        "animacao",
        "comedia",
        "crime",
        "documentario",
        "drama",
        "familia",
        "ficcao-e-fantasia",
        "misterio",
        "romance",
    ),
    "series" to setOf(
        "acao-e-aventura",
        "animacao",
        "comedia",
        "crime",
        "documentario",
        "drama",
        "familia",
        "ficcao-e-fantasia",
        "historia",
        "misterio",
        "romance",
    ),
    "doramas" to setOf(
        "acao-e-aventura",
        "comedia",
        "crime",
        "documentario",
        "drama",
        "familia",
        "ficcao-e-fantasia",
        "misterio",
    ),
)

internal fun resolveGenreSlug(tipo: String, genero: String): String {
    if (genero.isBlank()) return ""
    val mapped = if (tipo == "filmes") {
        genero
    } else {
        TV_GENRE_ALIASES[genero] ?: genero
    }
    val validSlugs = VALID_GENRES_BY_TYPE[tipo] ?: return mapped
    return if (mapped in validSlugs) mapped else ""
}
