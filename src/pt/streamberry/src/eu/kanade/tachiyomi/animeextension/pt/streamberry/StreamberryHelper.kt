package eu.kanade.tachiyomi.animeextension.pt.streamberry

import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.text.SimpleDateFormat
import java.util.Locale

object StreamberryHelper {

    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
        explicitNulls = false
    }

    const val DEFAULT_MAX_POW_ITERATIONS = 500_000
    const val MAX_POW_DIFFICULTY = 24
    private val FTYP = "ftyp".toByteArray()
    private val DIRECT_MEDIA_REGEX = Regex("\\.(m3u8|mpd|mp4)$", RegexOption.IGNORE_CASE)
    private val EMBED_PATH_REGEX = Regex("/(?:e|embed)/", RegexOption.IGNORE_CASE)

    fun fixImageUrl(url: String?): String? {
        val trimmed = url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("/") -> "https://image.tmdb.org/t/p/w500$trimmed"
            else -> "https://image.tmdb.org/t/p/w500/$trimmed"
        }
    }

    fun resolvePosterUrl(posterUrl: String?): String? = fixImageUrl(posterUrl)

    fun isDirectMediaUrl(url: String?): Boolean {
        val parsed = url?.trim()?.toHttpUrlOrNull() ?: return false
        val path = parsed.encodedPath
        if (EMBED_PATH_REGEX.containsMatchIn(path)) return false
        return DIRECT_MEDIA_REGEX.containsMatchIn(path)
    }

    fun isMp4Header(contentType: String?, headerBytes: ByteArray): Boolean {
        val normalizedType = contentType?.substringBefore(';')?.trim()?.lowercase()
        val hasFtyp = headerBytes.size >= 8 && headerBytes.copyOfRange(4, 8).contentEquals(FTYP)
        return normalizedType == "video/mp4" || hasFtyp
    }

    fun originOf(url: String?): String? {
        val parsed = url?.trim()?.toHttpUrlOrNull() ?: return null
        val defaultPort = when (parsed.scheme) {
            "http" -> 80
            "https" -> 443
            else -> -1
        }
        val portPart = if (parsed.port != defaultPort) ":${parsed.port}" else ""
        return "${parsed.scheme}://${parsed.host}$portPart"
    }

    fun animeFromCatalogItem(item: CatalogItemDto): SAnime? {
        val slug = item.slug?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val isMovie = item.mediaType.equals("movie", ignoreCase = true) ||
            item.type.equals("movie", ignoreCase = true) ||
            (item.firstAirDate == null && item.releaseDate != null)
        val path = if (isMovie) "/filmes/$slug" else "/series/$slug"
        return SAnime.create().apply {
            title = item.title?.trim().orEmpty().ifBlank { slug }
            thumbnail_url = resolvePosterUrl(item.posterUrl)
            this.url = path
        }
    }

    fun parseCatalogPage(body: String): Pair<List<SAnime>, Boolean> {
        val data = json.decodeFromString<CatalogResponseDto>(body)
        val animes = data.items.mapNotNull(::animeFromCatalogItem).distinctBy { it.url }
        val hasNextPage = data.pagination != null && data.pagination.page < data.pagination.totalPages
        return Pair(animes, hasNextPage)
    }

    fun parseSectionPage(body: String): Pair<List<SAnime>, Boolean> {
        val data = json.decodeFromString<SectionResponseDto>(body)
        val animes = data.items.mapNotNull(::animeFromCatalogItem).distinctBy { it.url }
        val hasNextPage = data.pagination != null && data.pagination.page < data.pagination.totalPages
        return Pair(animes, hasNextPage)
    }

    fun parseMovieDetails(body: String): SAnime {
        val movie = json.decodeFromString<MovieDetailDto>(body)
        return SAnime.create().apply {
            title = movie.title?.trim().orEmpty()
            thumbnail_url = resolvePosterUrl(movie.posterUrl)
            genre = movie.genres?.mapNotNull { it.name }?.joinToString(", ")
            status = SAnime.COMPLETED
            author = movie.director
            description = buildString {
                movie.synopsis?.takeIf { it.isNotBlank() }?.let { append(it.trim()) }
                movie.audioTags?.takeIf { it.isNotEmpty() }?.let {
                    if (isNotEmpty()) append("\n\n")
                    append("Áudio: ").append(it.joinToString(", "))
                }
                movie.quality?.takeIf { it.isNotBlank() }?.let {
                    if (isNotEmpty()) append("\n")
                    append("Qualidade: ").append(it)
                }
                if ((movie.ratingTmdb ?: 0.0) > 0.0) {
                    if (isNotEmpty()) append("\n")
                    append("Nota TMDB: ").append(movie.ratingTmdb)
                }
            }
        }
    }

    fun parseSeriesDetails(body: String): SAnime {
        val series = json.decodeFromString<SeriesDetailDto>(body)
        return SAnime.create().apply {
            title = series.title?.trim().orEmpty()
            thumbnail_url = resolvePosterUrl(series.posterUrl)
            genre = series.genres?.mapNotNull { it.name }?.joinToString(", ")
            status = if (series.showStatus.equals("ended", ignoreCase = true)) SAnime.COMPLETED else SAnime.ONGOING
            author = series.creator
            description = buildString {
                series.synopsis?.takeIf { it.isNotBlank() }?.let { append(it.trim()) }
                series.audioTags?.takeIf { it.isNotEmpty() }?.let {
                    if (isNotEmpty()) append("\n\n")
                    append("Áudio: ").append(it.joinToString(", "))
                }
                if ((series.ratingTmdb ?: 0.0) > 0.0) {
                    if (isNotEmpty()) append("\n")
                    append("Nota TMDB: ").append(series.ratingTmdb)
                }
            }
        }
    }

    fun parseMovieEpisodes(body: String, url: String): List<SEpisode> {
        val movie = json.decodeFromString<MovieDetailDto>(body)
        val slug = movie.slug ?: url.substringAfterLast("/")
        return listOf(
            SEpisode.create().apply {
                name = "Filme"
                episode_number = 1F
                this.url = "/filmes/$slug"
            },
        )
    }

    fun parseSeriesEpisodes(body: String, url: String): List<SEpisode> {
        val series = json.decodeFromString<SeriesDetailDto>(body)
        val seriesSlug = series.slug ?: url.substringAfterLast("/")
        val episodes = series.seasons.orEmpty().flatMap { season ->
            val seasonNum = season.seasonNumber
            season.episodes.orEmpty().map { episode ->
                val epNum = episode.episodeNumber
                val epTitle = episode.title?.trim().orEmpty().ifBlank { "Episódio $epNum" }
                SEpisode.create().apply {
                    name = "T$seasonNum E$epNum - $epTitle"
                    episode_number = epNum.toFloat()
                    date_upload = parseDate(episode.airDate ?: episode.createdAt)
                    this.url = "/episodios/$seriesSlug-${seasonNum}x$epNum"
                }
            }
        }
        return episodes.reversed()
    }

    fun serverPriority(server: String): Int = when {
        server.contains("DIRETO", ignoreCase = true) -> 0
        server.contains("Byse", ignoreCase = true) -> 1
        server.contains("Vidara", ignoreCase = true) -> 2
        server.contains("EU PLAYER", ignoreCase = true) -> 3
        server.contains("Lulu", ignoreCase = true) -> 4
        server.contains("Loadvid", ignoreCase = true) -> 5
        else -> 6
    }

    fun solvePow(
        nonce: String,
        difficulty: Int,
        maxIterations: Int = DEFAULT_MAX_POW_ITERATIONS,
    ): String {
        if (difficulty <= 0) return "0"
        check(difficulty <= MAX_POW_DIFFICULTY) { "PoW difficulty $difficulty exceeds max $MAX_POW_DIFFICULTY" }
        check(maxIterations > 0) { "PoW maxIterations must be positive" }
        var solution = 0
        while (solution < maxIterations) {
            if (leadingZeroBits(powDigest("$nonce:$solution")) >= difficulty) return solution.toString()
            solution++
        }
        error("PoW solution not found within $maxIterations iterations")
    }

    fun powDigest(value: String): IntArray {
        val state = intArrayOf(1779033703, 3144134277L.toInt(), 1013904242, 2773480762L.toInt())
        value.toByteArray().forEach { byte ->
            state[0] += byte.toInt() and 0xff
            state[0] = Integer.rotateLeft(state[0], 7)
            powQuarterRound(state)
        }
        repeat(8) { powQuarterRound(state) }
        val memory = IntArray(512)
        memory.indices.forEach { index ->
            powQuarterRound(state)
            memory[index] = state[0] xor state[2]
        }
        repeat(2) {
            memory.indices.forEach { index ->
                val selected = memory[index] and 511
                var mixed = memory[index] + memory[selected]
                mixed = Integer.rotateLeft(mixed, 13)
                mixed = mixed xor (memory[(index + 1) and 511] * 2654435761L.toInt())
                memory[index] = mixed
                state[0] = state[0] xor mixed
                powQuarterRound(state)
            }
        }
        return IntArray(8) { block ->
            powQuarterRound(state)
            var mixed = state[0]
            repeat(64) { index ->
                val item = memory[block * 64 + index]
                mixed += item
                mixed = Integer.rotateLeft(mixed, 5)
                mixed = mixed xor (item * 2246822519L.toInt())
            }
            mixed xor state[2]
        }
    }

    fun powQuarterRound(state: IntArray) {
        state[0] += state[1]
        state[3] = Integer.rotateLeft(state[3] xor state[0], 16)
        state[2] += state[3]
        state[1] = Integer.rotateLeft(state[1] xor state[2], 12)
        state[0] += state[1]
        state[3] = Integer.rotateLeft(state[3] xor state[0], 8)
        state[2] += state[3]
        state[1] = Integer.rotateLeft(state[1] xor state[2], 7)
    }

    fun leadingZeroBits(values: IntArray): Int {
        var total = 0
        values.forEach { value ->
            if (value == 0) total += 32 else return total + Integer.numberOfLeadingZeros(value)
        }
        return total
    }

    fun parseDate(dateStr: String?): Long {
        if (dateStr.isNullOrBlank()) return 0L
        return runCatching {
            if (dateStr.contains(" ")) {
                SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).parse(dateStr)?.time ?: 0L
            } else {
                SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(dateStr)?.time ?: 0L
            }
        }.getOrDefault(0L)
    }

    // =============================== DTOs =================================

    @Serializable
    data class SectionResponseDto(
        val items: List<CatalogItemDto> = emptyList(),
        val pagination: PaginationDto? = null,
    )

    @Serializable
    data class CatalogResponseDto(
        val items: List<CatalogItemDto> = emptyList(),
        val pagination: PaginationDto? = null,
    )

    @Serializable
    data class CatalogItemDto(
        val id: Long? = null,
        val title: String? = null,
        val slug: String? = null,
        val synopsis: String? = null,
        val posterUrl: String? = null,
        val backdropUrl: String? = null,
        val mediaType: String? = null,
        val type: String? = null,
        val category: String? = null,
        val audioTags: List<String>? = null,
        val ratingTmdb: Double? = null,
        val firstAirDate: String? = null,
        val releaseDate: String? = null,
    )

    @Serializable
    data class PaginationDto(
        val page: Int = 1,
        val limit: Int = 24,
        val total: Int = 0,
        val totalPages: Int = 1,
    )

    @Serializable
    data class MovieDetailDto(
        val id: Long? = null,
        val title: String? = null,
        val originalTitle: String? = null,
        val slug: String? = null,
        val synopsis: String? = null,
        val posterUrl: String? = null,
        val backdropUrl: String? = null,
        val releaseDate: String? = null,
        val ratingTmdb: Double? = null,
        val ratingImdb: Double? = null,
        val quality: String? = null,
        val director: String? = null,
        val audioTags: List<String>? = null,
        val genres: List<GenreItemDto>? = null,
        val players: List<PlayerDto>? = null,
    )

    @Serializable
    data class SeriesDetailDto(
        val id: Long? = null,
        val title: String? = null,
        val originalTitle: String? = null,
        val slug: String? = null,
        val synopsis: String? = null,
        val posterUrl: String? = null,
        val backdropUrl: String? = null,
        val firstAirDate: String? = null,
        val showStatus: String? = null,
        val ratingTmdb: Double? = null,
        val ratingImdb: Double? = null,
        val creator: String? = null,
        val audioTags: List<String>? = null,
        val genres: List<GenreItemDto>? = null,
        val seasons: List<SeasonDto>? = null,
        val players: List<PlayerDto>? = null,
    )

    @Serializable
    data class SeasonDto(
        val id: Long? = null,
        val seasonNumber: Int = 1,
        val name: String? = null,
        val episodes: List<EpisodeDto>? = null,
    )

    @Serializable
    data class EpisodeDto(
        val id: Long? = null,
        val episodeNumber: Int = 1,
        val title: String? = null,
        val overview: String? = null,
        val thumbnailUrl: String? = null,
        val airDate: String? = null,
        val createdAt: String? = null,
        val players: List<PlayerDto>? = null,
    )

    @Serializable
    data class EpisodeDetailDto(
        val show: SeriesDetailDto? = null,
        val episode: EpisodeDto? = null,
        val players: List<PlayerDto>? = null,
    )

    @Serializable
    data class PlayerDto(
        val id: Long? = null,
        val serverName: String? = null,
        val embedUrl: String? = null,
        val audioType: String? = null,
        val quality: String? = null,
        val orderPriority: Int? = null,
        val isActive: Boolean = true,
    )

    @Serializable
    data class GenreItemDto(
        val id: Long? = null,
        val name: String? = null,
        val slug: String? = null,
    )
}
