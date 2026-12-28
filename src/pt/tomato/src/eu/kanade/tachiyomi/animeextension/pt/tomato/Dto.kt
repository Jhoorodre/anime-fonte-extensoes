package eu.kanade.tachiyomi.animeextension.pt.tomato

import eu.kanade.tachiyomi.animesource.model.SAnime
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
class CheckUpdateRequestDto(
    @SerialName("app_version") val appVersion: String,
)

@Serializable
class CheckUpdateResponseDto(
    @SerialName("status_code") val statusCode: Int? = null,
    @SerialName("server_version") val serverVersion: String? = null,
    @SerialName("require_captcha") val requireCaptcha: Boolean? = null,
    @SerialName("sync_playheads") val syncPlayheads: Boolean? = null,
    @SerialName("basic_token") val basicToken: String? = null,
)

@Serializable
class LoginRequestDto(
    val email: String,
    val password: String,
    val verification: String,
    val fingerprint: String,
    @SerialName("device_model") val deviceModel: String? = null,
    @SerialName("refresh_token") val refreshToken: String? = null,
)

@Serializable
class RegisterRequestDto(
    val username: String,
    val email: String,
    val password: String,
    val verification: String,
    val fingerprint: String,
    @SerialName("device_model") val deviceModel: String? = null,
    @SerialName("refresh_token") val refreshToken: String? = null,
)

@Serializable
class RefreshRequestDto(
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("device_model") val deviceModel: String,
)

@Serializable
class AuthAccountDto(
    val uuid: String? = null,
    @SerialName("user_name") val userName: String? = null,
    @SerialName("user_email") val userEmail: String? = null,
    @SerialName("user_isbanned") val userIsBanned: Int? = null,
    @SerialName("user_ban_reason_text") val userBanReasonText: String? = null,
)

@Serializable
class AuthErrorDetailsDto(
    val account: AuthAccountDto? = null,
)

@Serializable
class AuthErrorDto(
    val code: String? = null,
    val message: String? = null,
    val details: AuthErrorDetailsDto? = null,
)

@Serializable
class AuthResponseDto(
    val status: Boolean? = null,
    @SerialName("status_code") val statusCode: Int? = null,
    val token: String? = null,
    @SerialName("access_token") val accessToken: String? = null,
    @SerialName("refresh_token") val refreshToken: String? = null,
    @SerialName("expires_in") val expiresIn: Long? = null,
    @SerialName("session_id") val sessionId: String? = null,
    val account: AuthAccountDto? = null,
    val error: AuthErrorDto? = null,
    @SerialName("user_id") val userId: Int? = null,
    @SerialName("user_name") val userName: String? = null,
    @SerialName("user_email") val userEmail: String? = null,
    @SerialName("user_isbanned") val userIsBanned: Int? = null,
    @SerialName("user_ban_reason_text") val userBanReasonText: String? = null,
    val message: String? = null,
) {
    val resolvedToken: String?
        get() = accessToken?.takeIf(String::isNotBlank) ?: token?.takeIf(String::isNotBlank)

    val resolvedUserName: String?
        get() = account?.userName?.takeIf(String::isNotBlank) ?: userName?.takeIf(String::isNotBlank)

    val resolvedBanned: Boolean
        get() = userIsBanned == 1 || error?.details?.account?.userIsBanned == 1

    val resolvedBanReason: String?
        get() = (userBanReasonText ?: error?.details?.account?.userBanReasonText)?.trim()?.takeIf(String::isNotEmpty)
}

@Serializable
data class FeedResponseDto(
    @SerialName("status_code") val statusCode: Int? = null,
    val status: Boolean? = null,
    val data: List<FeedSectionDto> = emptyList(),
)

@Serializable
data class FeedSectionDto(
    val type: Int? = null,
    val title: String? = null,
    val data: List<FeedAnimeItemDto> = emptyList(),
)

@Serializable
data class FeedAnimeItemDto(
    @SerialName("anime_id") val animeId: Int? = null,
    @SerialName("ep_anime_id") val epAnimeId: Int? = null,
    @SerialName("anime_name") val animeName: String? = null,
    val name: String? = null,
    val title: String? = null,
    val thumbnail: String? = null,
    val image: String? = null,
    val cover: String? = null,
    val banner: String? = null,
    @SerialName("anime_cover_url") val animeCoverUrl: String? = null,
)

@Serializable
data class AnimeDetailsContainerDto(
    @SerialName("anime_details") val animeDetails: AnimeDetailsDto,
    @SerialName("anime_seasons") val animeSeasons: List<AnimeSeasonDto> = emptyList(),
)

@Serializable
data class AnimeDetailsDto(
    @SerialName("anime_id") val animeId: Int,
    @SerialName("anime_name") val animeName: String = "",
    @SerialName("anime_description") val animeDescription: String? = null,
    @SerialName("anime_cover_url") val animeCoverUrl: String? = null,
    @SerialName("anime_cape_url") val animeCapeUrl: String? = null,
    @SerialName("anime_banner_url") val animeBannerUrl: String? = null,
    @SerialName("anime_genre") val animeGenre: String? = null,
    @SerialName("anime_date") val animeDate: String? = null,
    @SerialName("anime_episodes") val animeEpisodes: Int? = null,
)

@Serializable
data class AnimeSeasonDto(
    @SerialName("season_id") val seasonId: Int,
    @SerialName("season_name") val seasonName: String = "",
    @SerialName("season_number") val seasonNumber: Int? = null,
    @SerialName("season_dubbed") val seasonDubbed: Int? = null,
)

fun AnimeDetailsContainerDto.toSAnime(): SAnime = SAnime.create().apply {
    val details = animeDetails
    url = "/v2/anime/${details.animeId}"
    title = details.animeName
    description = details.animeDescription
    genre = details.animeGenre
    thumbnail_url = details.animeCoverUrl?.takeIf(String::isNotBlank)
        ?: details.animeCapeUrl?.takeIf(String::isNotBlank)
        ?: details.animeBannerUrl?.takeIf(String::isNotBlank)
    status = SAnime.UNKNOWN
}

@Serializable
data class SearchRequestDto(
    val token: String,
    val search: String,
    @SerialName("content_type") val contentType: String,
    val page: Int,
    val tags: List<String>? = null,
)

@Serializable
data class SearchAnimeItemDto(
    val id: Int,
    val name: String,
    val image: String? = null,
    val episodes: Int? = null,
    val type: String? = null,
    val date: String? = null,
    val tags: String? = null,
)

@Serializable
data class SearchResponseDto(
    @SerialName("status_code") val statusCode: Int? = null,
    val result: List<SearchAnimeItemDto> = emptyList(),
)

fun SearchAnimeItemDto.toSAnime(): SAnime = SAnime.create().apply {
    url = "/v2/anime/$id"
    title = name
    thumbnail_url = image
}

@Serializable
data class SeasonEpisodesRequestDto(
    val token: String,
    val page: Int,
    val order: String,
)

@Serializable
data class EpisodesPaginationDto(
    val total: Int? = null,
    @SerialName("has_more") val hasMore: Boolean? = null,
)

@Serializable
data class SeasonEpisodesResponseDto(
    val status: Boolean? = null,
    val episodes: List<EpisodeItemDto> = emptyList(),
    val data: List<EpisodeItemDto> = emptyList(),
    val pagination: EpisodesPaginationDto? = null,
) {
    val resolvedEpisodes: List<EpisodeItemDto>
        get() = if (episodes.isNotEmpty()) episodes else data
}

@Serializable
data class EpisodeItemDto(
    val id: Int? = null,
    val name: String? = null,
    val number: Float? = null,
    val thumbnail: String? = null,
    @SerialName("duration_minutes") val durationMinutes: Int? = null,
    @SerialName("ep_id") val epId: Int? = null,
    @SerialName("ep_name") val epName: String? = null,
    @SerialName("ep_number") val epNumber: Float? = null,
    @SerialName("ep_thumbnail") val epThumbnail: String? = null,
    @SerialName("ep_lenght_minutes") val epLengthMinutes: Int? = null,
    val dubbed: Boolean? = null,
) {
    val resolvedId: Int?
        get() = id ?: epId

    val resolvedName: String?
        get() = name?.trim()?.takeIf(String::isNotEmpty)
            ?: epName?.trim()?.takeIf(String::isNotEmpty)

    val resolvedNumber: Float
        get() = number ?: epNumber ?: 0f

    val resolvedThumbnail: String?
        get() = thumbnail?.takeIf(String::isNotBlank)
            ?: epThumbnail?.takeIf(String::isNotBlank)

    val resolvedDurationMinutes: Int?
        get() = durationMinutes ?: epLengthMinutes
}

internal fun AnimeDetailsDto.officialCoverUrl(): String? = animeCoverUrl?.takeIf(String::isNotBlank)
    ?: animeCapeUrl?.takeIf(String::isNotBlank)
    ?: animeBannerUrl?.takeIf(String::isNotBlank)

internal fun isLowResOrEpisodeThumb(url: String?): Boolean {
    if (url.isNullOrBlank()) return true
    return url.contains("/cape/", ignoreCase = true) ||
        url.contains("/thumbnail_small/", ignoreCase = true) ||
        url.contains("/banner/", ignoreCase = true)
}

internal fun isHdCoverUrl(url: String?): Boolean = !url.isNullOrBlank() && url.contains("/cover/", ignoreCase = true)

internal fun FeedAnimeItemDto.preferredCoverUrl(isEpisodeSection: Boolean = false): String? {
    val explicit = animeCoverUrl?.takeIf(String::isNotBlank)
        ?: cover?.takeIf(String::isNotBlank)
        ?: image?.takeIf(String::isNotBlank)
    if (explicit != null) return explicit
    if (isEpisodeSection) return null
    return thumbnail?.takeIf { it.isNotBlank() && !it.contains("/thumbnail_small/", ignoreCase = true) }
}

internal fun isPosterFeedSection(section: FeedSectionDto): Boolean = section.type in setOf(3, 5, 8)

internal fun resolveFeedCoverUrl(
    item: FeedAnimeItemDto,
    cachedCover: String?,
    isEpisodeSection: Boolean,
    hdCover: String? = null,
): String? {
    if (!hdCover.isNullOrBlank()) return hdCover
    val explicit = item.animeCoverUrl?.takeIf(String::isNotBlank)
        ?: item.cover?.takeIf(String::isNotBlank)
    if (explicit != null) return explicit
    if (!cachedCover.isNullOrBlank()) return cachedCover
    val image = item.image?.takeIf(String::isNotBlank)
    if (image != null) return image
    return item.thumbnail?.takeIf(String::isNotBlank)
        ?: item.banner?.takeIf(String::isNotBlank)
}

internal fun resolvePreferredAnimeCover(
    currentCover: String?,
    cachedHdCover: String?,
    cachedPosterCover: String?,
): String? = cachedHdCover?.takeIf(String::isNotBlank)
    ?: currentCover?.takeIf(::isHdCoverUrl)
    ?: cachedPosterCover?.takeIf { it.isNotBlank() && !it.contains("/thumbnail_small/", ignoreCase = true) }
    ?: currentCover?.takeIf(String::isNotBlank)

@Serializable
data class EpisodeInfoDto(
    val streams: EpisodeStreamDto? = null,
    @SerialName("episodeNumber") val episodeNumber: Float? = null,
    @SerialName("episodeName") val episodeName: String? = null,
    val status: Boolean? = null,
    @SerialName("status_code") val statusCode: Int? = null,
    val message: String? = null,
)

@Serializable
data class EpisodeStreamDto(
    val shd: String? = null,
    val mhd: String? = null,
    val fhd: String? = null,
)

@Serializable
data class TokenLoginRequestDto(
    val token: String,
    val fingerprint: String,
)

@Serializable
data class TokenLoginResponseDto(
    val status: Boolean? = null,
    @SerialName("status_code") val statusCode: Int? = null,
    val message: String? = null,
    val uuid: String? = null,
    @SerialName("user_email") val userEmail: String? = null,
    @SerialName("user_name") val userName: String? = null,
)

internal class CatalogPager<T>(
    private val idOf: (T) -> Int,
    private val pageSize: Int,
    private val tags: List<String>,
    private val apiPageSize: Int = SEARCH_PAGE_SIZE,
    private val maxEmptyFilteredPages: Int = 2,
) {
    private val lock = Any()
    private val seenIds = mutableSetOf<Int>()
    private val seenRawIdsForTag = mutableSetOf<Int>()
    private val buffer = ArrayDeque<T>()
    private var tagIndex = 0
    private var nextApiPage = 0
    private var exhausted = tags.isEmpty()
    private var emptyFilteredStreak = 0
    private var generation = 0

    data class Cursor(
        val generation: Int,
        val tagIndex: Int,
        val tag: String?,
        val apiPage: Int,
        val exhausted: Boolean,
    )

    fun reset(seedItems: List<T>): List<T> = synchronized(lock) {
        generation++
        seenIds.clear()
        seenRawIdsForTag.clear()
        buffer.clear()
        tagIndex = 0
        nextApiPage = 0
        exhausted = tags.isEmpty()
        emptyFilteredStreak = 0
        val unique = mutableListOf<T>()
        for (item in seedItems) {
            if (seenIds.add(idOf(item))) {
                unique.add(item)
            }
        }
        unique
    }

    fun cursor(): Cursor = synchronized(lock) {
        val currentTag = tags.getOrNull(tagIndex)
        Cursor(generation, tagIndex, currentTag, nextApiPage, exhausted || currentTag == null)
    }

    private fun advanceTagLocked() {
        tagIndex++
        nextApiPage = 0
        emptyFilteredStreak = 0
        seenRawIdsForTag.clear()
        if (tagIndex >= tags.size) {
            exhausted = true
        }
    }

    fun appendApiPage(
        expectedGeneration: Int,
        expectedTagIndex: Int,
        apiPage: Int,
        rawIds: List<Int>,
        filteredItems: List<T>,
    ): Int = synchronized(lock) {
        if (generation != expectedGeneration || tagIndex != expectedTagIndex || apiPage != nextApiPage) {
            return@synchronized 0
        }
        nextApiPage = apiPage + 1
        var rawNew = 0
        for (rawId in rawIds) {
            if (seenRawIdsForTag.add(rawId)) rawNew++
        }
        var added = 0
        for (item in filteredItems) {
            if (seenIds.add(idOf(item))) {
                buffer.addLast(item)
                added++
            }
        }
        emptyFilteredStreak = if (added == 0) emptyFilteredStreak + 1 else 0
        if (rawIds.size < apiPageSize || rawNew == 0 || emptyFilteredStreak >= maxEmptyFilteredPages) {
            advanceTagLocked()
        }
        added
    }

    fun skipTag(expectedGeneration: Int, expectedTagIndex: Int) = synchronized(lock) {
        if (generation == expectedGeneration && tagIndex == expectedTagIndex) {
            advanceTagLocked()
        }
    }

    fun markExhausted(expectedGeneration: Int) = synchronized(lock) {
        if (generation == expectedGeneration) {
            exhausted = true
        }
    }

    fun takeSlice(): List<T> = synchronized(lock) {
        val out = mutableListOf<T>()
        while (out.size < pageSize && buffer.isNotEmpty()) {
            out.add(buffer.removeFirst())
        }
        out
    }

    fun hasBufferedItems(): Boolean = synchronized(lock) { buffer.isNotEmpty() }

    fun needsMoreBuffer(): Boolean = synchronized(lock) { buffer.size < pageSize && !exhausted }

    companion object {
        const val SEARCH_PAGE_SIZE = 50
    }
}
