package eu.kanade.tachiyomi.animeextension.pt.tomato

import kotlinx.serialization.json.Json
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class TomatoTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun fakeResponse(request: Request, code: Int, body: String): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_2)
        .code(code)
        .message("HTTP $code")
        .body(body.toResponseBody("application/json".toMediaType()))
        .build()

    @Test
    fun `stream headers match PlayerActivity contract and cdn headers drop tomato-android UA`() {
        val base = Headers.Builder().set("User-Agent", "tomato-android").set("Accept", "*/*").build()
        val streamHeaders = base.withStreamHeaders("Bearer abc123")
        assertEquals("tomato-android", streamHeaders["User-Agent"])
        assertEquals("application/json", streamHeaders["Content-Type"])
        assertEquals("application/json", streamHeaders["Accept"])
        assertEquals("Bearer abc123", streamHeaders["Authorization"])

        val cdnHeaders = base.withVideoCdnHeaders()
        assertNull(cdnHeaders["User-Agent"])
        assertNull(cdnHeaders["Authorization"])
        assertEquals("*/*", cdnHeaders["Accept"])
    }

    @Test
    fun `official client headers only apply to axios endpoints and add x-app only on feed`() {
        val feedReq = Request.Builder()
            .url("https://prod-api.tomatoanimes.com/v2/animes/feed")
            .build()
            .withOfficialClientHeaders("1.6.4")
        assertEquals("okhttp/4.11.0", feedReq.header("User-Agent"))
        assertEquals("gzip, deflate", feedReq.header("Accept-Encoding"))
        assertEquals("1.6.4", feedReq.header("x-app"))
        assertNotNull(feedReq.header("request-time"))

        val searchReq = Request.Builder()
            .url("https://edge.betomato.com/v2/content/search")
            .post("{}".toRequestBody("application/json".toMediaType()))
            .build()
            .withOfficialClientHeaders("1.6.4")
        assertEquals("okhttp/4.11.0", searchReq.header("User-Agent"))
        assertNull(searchReq.header("x-app"))

        val streamReq = Request.Builder()
            .url("https://prod-api.tomatoanimes.com/v2/anime/episode/42/stream")
            .build()
        assertFalse(streamReq.usesOfficialClientContract())

        val loginReq = Request.Builder()
            .url("https://prod-api.tomatoanimes.com/v3/auth/login")
            .post("{}".toRequestBody("application/json".toMediaType()))
            .build()
        assertFalse(loginReq.usesOfficialClientContract())

        val registerReq = Request.Builder()
            .url("https://prod-api.tomatoanimes.com/v3/auth/register")
            .post("{}".toRequestBody("application/json".toMediaType()))
            .build()
        assertFalse(registerReq.usesOfficialClientContract())

        val streamV3Req = Request.Builder()
            .url("https://prod-api.tomatoanimes.com/v3/episodes/42/stream")
            .build()
        assertFalse(streamV3Req.usesOfficialClientContract())

        val seasonV3Req = Request.Builder()
            .url("https://prod-api.tomatoanimes.com/v3/seasons/10/episodes?order=asc&limit=100&offset=0")
            .build()
        assertTrue(seasonV3Req.usesOfficialClientContract())
    }

    @Test
    fun `fallbackRequest switches between prod and edge only for retryable requests`() {
        val streamGet = Request.Builder().url("https://prod-api.tomatoanimes.com/v3/episodes/7/stream").build()
        assertEquals("edge.betomato.com", streamGet.fallbackRequest()?.url?.host)

        val searchPost = Request.Builder()
            .url("https://edge.betomato.com/v2/content/search")
            .post("{}".toRequestBody("application/json".toMediaType()))
            .build()
        assertEquals("prod-api.tomatoanimes.com", searchPost.fallbackRequest()?.url?.host)

        val registerPost = Request.Builder()
            .url("https://prod-api.tomatoanimes.com/v3/auth/register")
            .post("{}".toRequestBody("application/json".toMediaType()))
            .build()
        assertNull(registerPost.fallbackRequest())
    }

    @Test
    fun `requireSuccess throws diagnostic message on stream 403, 423 and session expired on api 401`() {
        val streamReq = Request.Builder().url("https://prod-api.tomatoanimes.com/v3/episodes/7/stream").build()
        try {
            fakeResponse(streamReq, 403, """{"status":false,"message":"authentication failed"}""").requireSuccess(isStreamRequest = true)
            fail("Expected IOException")
        } catch (e: IOException) {
            assertTrue(e.message.orEmpty().contains("HTTP 403"))
            assertTrue(e.message.orEmpty().contains("stream", ignoreCase = true))
        }

        try {
            fakeResponse(streamReq, 423, """{"status":false,"error":{"code":"account_locked"}}""").requireSuccess(isStreamRequest = true)
            fail("Expected IOException")
        } catch (e: IOException) {
            assertTrue(e.message.orEmpty().contains("HTTP 423"))
        }

        val feedReq = Request.Builder().url("https://prod-api.tomatoanimes.com/v2/animes/feed").build()
        try {
            fakeResponse(feedReq, 401, """{"status":false,"message":"expired"}""").requireSuccess()
            fail("Expected IOException")
        } catch (e: IOException) {
            assertEquals(SESSION_EXPIRED_MESSAGE, e.message)
            assertFalse(e.message.orEmpty().contains("WebView", ignoreCase = true))
            assertTrue(e.message.orEmpty().contains("configurações", ignoreCase = true))
        }
    }

    @Test
    fun `resolveAuthErrorMessage handles non-JSON 404, 502, v3 errors and legacy codes without null`() {
        val html404 = resolveAuthErrorMessage(null, registering = true, httpCode = 404)
        assertTrue(html404.contains("HTTP 404"))
        assertFalse(html404.contains("null", ignoreCase = true))

        val html502 = resolveAuthErrorMessage(null, registering = false, httpCode = 502)
        assertTrue(html502.contains("HTTP 502"))
        assertFalse(html502.contains("null", ignoreCase = true))

        assertTrue(resolveAuthErrorMessage(null, registering = true, httpCode = 409).contains("Já existe"))
        assertTrue(resolveAuthErrorMessage(null, registering = false, httpCode = 401).contains("inválidos"))
        assertTrue(resolveAuthErrorMessage(null, registering = false, httpCode = 422).contains("hCaptcha"))
        assertTrue(resolveAuthErrorMessage(null, registering = false, httpCode = 423).contains("HTTP 423"))

        val v3Validation = json.decodeFromString<AuthResponseDto>(
            """{"status":false,"error":{"code":"validation_error","message":"Invalid request fields."}}""",
        )
        assertEquals("Invalid request fields.", resolveAuthErrorMessage(v3Validation, true, 400))

        val v3Banned = json.decodeFromString<AuthResponseDto>(
            """{"status":false,"error":{"code":"account_banned","details":{"account":{"user_isbanned":1,"user_ban_reason_text":"Spam"}}}}""",
        )
        assertTrue(resolveAuthErrorMessage(v3Banned, false, 403).contains("Spam"))

        assertTrue(resolveAuthErrorMessage(AuthResponseDto(statusCode = 1, message = "Invalid data."), false).contains("Token Manual"))
        assertTrue(resolveAuthErrorMessage(AuthResponseDto(statusCode = 30), false).contains("hCaptcha"))
        assertTrue(resolveAuthErrorMessage(AuthResponseDto(statusCode = 9), true).contains("Já existe"))
        assertTrue(resolveAuthErrorMessage(AuthResponseDto(statusCode = 4, userIsBanned = 1, userBanReasonText = "Spam"), false).contains("Spam"))
    }

    @Test
    fun `validateRegistration matches official Tomato 1_6_5 rules`() {
        assertNotNull(Auth.validateRegistration("ab", "a@b.com", "123456"))
        assertNotNull(Auth.validateRegistration("!!!", "a@b.com", "123456"))
        assertNotNull(Auth.validateRegistration("validUser", "a@b.com", "12345"))
        assertNull(Auth.validateRegistration("validUser", "a@b.com", "123456"))
    }

    @Test
    fun `refresh helpers compute expiry, detect skew, and retry at most once on 401`() {
        val now = 1_700_000_000_000L
        assertEquals(now + 1_800_000L, computeTokenExpiresAtMs(1800L, null, now))

        // Synthetic unsigned JWT carrying only exp = 1700001800 (no real secrets)
        val mockJwt = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJleHAiOjE3MDAwMDE4MDB9.sig"
        assertEquals(1_700_001_800_000L, computeTokenExpiresAtMs(null, mockJwt, now))
        assertEquals(0L, computeTokenExpiresAtMs(null, "not-a-jwt", now))

        assertFalse(isRefreshNeeded(0L, now))
        assertFalse(isRefreshNeeded(now + 120_000L, now))
        assertTrue(isRefreshNeeded(now + 30_000L, now))
        assertTrue(isRefreshNeeded(now - 1_000L, now))

        assertTrue(isPermanentRefreshError(401, "invalid_refresh_token"))
        assertTrue(isPermanentRefreshError(401, "session_revoked"))
        assertFalse(isPermanentRefreshError(500, "invalid_refresh_token"))
        assertFalse(isPermanentRefreshError(400, "validation_error"))

        val req = Request.Builder().url("https://prod-api.tomatoanimes.com/v2/animes/feed").build()

        // 1. Refresh succeeds -> retries once with new token and succeeds
        val seenTokens = mutableListOf<String>()
        var refreshCalls = 0
        val okRes = performWithSingleRefresh(
            initialToken = "old",
            execute = { tok ->
                seenTokens.add(tok)
                if (tok == "old") fakeResponse(req, 401, """{"status":false}""") else fakeResponse(req, 200, """{"status":true}""")
            },
            refresh = {
                refreshCalls++
                "new"
            },
        )
        okRes.close()
        assertEquals(1, refreshCalls)
        assertEquals(listOf("old", "new"), seenTokens)

        // 2. Retry still returns 401 -> fails fast without second refresh
        refreshCalls = 0
        try {
            performWithSingleRefresh(
                initialToken = "old",
                execute = { fakeResponse(req, 401, """{"status":false}""") },
                refresh = {
                    refreshCalls++
                    "still-bad"
                },
            )
            fail("Expected IOException")
        } catch (e: IOException) {
            assertEquals(SESSION_EXPIRED_MESSAGE, e.message)
            assertEquals(1, refreshCalls)
        }

        // 3. Refresh fails -> fails fast without retry
        var executeCalls = 0
        try {
            performWithSingleRefresh(
                initialToken = "old",
                execute = {
                    executeCalls++
                    fakeResponse(req, 401, """{"status":false}""")
                },
                refresh = { null },
            )
            fail("Expected IOException")
        } catch (e: IOException) {
            assertEquals(SESSION_EXPIRED_MESSAGE, e.message)
            assertEquals(1, executeCalls)
        }
    }

    @Test
    fun `AuthResponseDto parses both v3 access_token and legacy token payloads`() {
        val v3 = json.decodeFromString<AuthResponseDto>(
            """{"status":true,"session_id":"11111111-1111-1111-1111-111111111111","access_token":"jwt-mock","account":{"uuid":"22222222-2222-2222-2222-222222222222","user_name":"NoxUser"}}""",
        )
        assertEquals("jwt-mock", v3.resolvedToken)
        assertEquals("NoxUser", v3.resolvedUserName)
        assertFalse(v3.resolvedBanned)

        val legacy = json.decodeFromString<AuthResponseDto>(
            """{"status_code":4,"token":"legacy-mock","user_name":"LegacyUser"}""",
        )
        assertEquals("legacy-mock", legacy.resolvedToken)
        assertEquals("LegacyUser", legacy.resolvedUserName)
    }

    @Test
    fun `hd cover helpers prefer v2 anime cover over cape and episode thumbnail`() {
        val capeUrl = "https://cdn.tomatoanimes.com/cape/lowres.jpg"
        val thumbUrl = "https://cdn.tomatoanimes.com/thumbnail_small/frame.jpg"
        val bannerUrl = "https://cdn.tomatoanimes.com/banner/wide.jpg"
        val hdCoverUrl = "https://cdn.tomatoanimes.com/cover/highres.jpg"

        assertTrue(isLowResOrEpisodeThumb(capeUrl))
        assertTrue(isLowResOrEpisodeThumb(thumbUrl))
        assertTrue(isLowResOrEpisodeThumb(bannerUrl))
        assertFalse(isLowResOrEpisodeThumb(hdCoverUrl))
        assertTrue(isHdCoverUrl(hdCoverUrl))
        assertFalse(isHdCoverUrl(capeUrl))

        assertEquals(
            hdCoverUrl,
            resolvePreferredAnimeCover(currentCover = capeUrl, cachedHdCover = hdCoverUrl, cachedPosterCover = capeUrl),
        )
        assertEquals(
            hdCoverUrl,
            resolvePreferredAnimeCover(currentCover = thumbUrl, cachedHdCover = null, cachedPosterCover = hdCoverUrl),
        )
        assertEquals(
            capeUrl,
            resolvePreferredAnimeCover(currentCover = thumbUrl, cachedHdCover = null, cachedPosterCover = capeUrl),
        )
        assertEquals(
            thumbUrl,
            resolvePreferredAnimeCover(currentCover = thumbUrl, cachedHdCover = null, cachedPosterCover = null),
        )
    }

    @Test
    fun `DTOs parse stream, episodes, feed, details, search, and auth payloads`() {
        val episodeInfo = json.decodeFromString<EpisodeInfoDto>(
            """{"streams":{"fhd":"https://cdn.example/1080.m3u8","mhd":"https://cdn.example/720.m3u8","shd":"https://cdn.example/480.m3u8"},"episodeNumber":1,"episodeName":"Piloto"}""",
        )
        assertEquals("https://cdn.example/1080.m3u8", episodeInfo.streams?.fhd)
        assertEquals("https://cdn.example/720.m3u8", episodeInfo.streams?.mhd)
        assertEquals("https://cdn.example/480.m3u8", episodeInfo.streams?.shd)

        val emptyInfo = json.decodeFromString<EpisodeInfoDto>("""{"status":false,"message":"No streams"}""")
        assertNull(emptyInfo.streams)

        val details = json.decodeFromString<AnimeDetailsContainerDto>(
            """{"anime_details":{"anime_id":99,"anime_name":"Sample","anime_cover_url":"https://cdn.example/cover.jpg","anime_banner_url":"https://cdn.example/banner.jpg","anime_genre":"Ação"},"anime_seasons":[{"season_id":10,"season_name":"T1","season_number":1,"season_dubbed":0}]}""",
        )
        assertEquals(99, details.animeDetails.animeId)
        assertEquals("Sample", details.animeDetails.animeName)
        assertEquals("https://cdn.example/cover.jpg", details.animeDetails.officialCoverUrl())
        assertEquals(10, details.animeSeasons.single().seasonId)

        val search = json.decodeFromString<SearchResponseDto>("""{"status_code":4,"result":[{"id":7,"name":"Search Hit","image":"https://cdn.example/img.jpg"}]}""")
        assertEquals(7, search.result.single().id)
        assertEquals("Search Hit", search.result.single().name)
        assertEquals("https://cdn.example/img.jpg", search.result.single().image)

        val feed = json.decodeFromString<FeedResponseDto>(
            """{"status_code":4,"status":true,"data":[{"type":3,"title":"Em alta","data":[{"anime_id":12,"anime_name":"Alta","thumbnail":"https://cdn.example/poster.jpg"}]},{"type":7,"title":"Novos episódios","data":[{"ep_anime_id":12,"anime_name":"Alta","thumbnail":"https://cdn.example/thumbnail_small/frame.jpg"}]}]}""",
        )
        val posterSection = feed.data.first()
        val latestSection = feed.data.last()
        assertTrue(isPosterFeedSection(posterSection))
        assertFalse(isPosterFeedSection(latestSection))
        val cachedPoster = posterSection.data.single().preferredCoverUrl(isEpisodeSection = false)
        assertEquals("https://cdn.example/poster.jpg", cachedPoster)
        assertNull(latestSection.data.single().preferredCoverUrl(isEpisodeSection = true))
        assertEquals(
            "https://cdn.example/poster.jpg",
            resolveFeedCoverUrl(latestSection.data.single(), cachedCover = cachedPoster, isEpisodeSection = true),
        )
        assertEquals(
            "https://cdn.example/thumbnail_small/frame.jpg",
            resolveFeedCoverUrl(latestSection.data.single(), cachedCover = null, isEpisodeSection = true),
        )

        val episodesV3 = json.decodeFromString<SeasonEpisodesResponseDto>(
            """{"status":true,"episodes":[{"id":555,"name":"Piloto","number":1,"thumbnail":"https://cdn.example/ep1.jpg","duration_minutes":24,"progress":0,"comments_count":3}],"pagination":{"total":24,"has_more":true}}""",
        )
        val epV3 = episodesV3.resolvedEpisodes.single()
        assertEquals(555, epV3.resolvedId)
        assertEquals("Piloto", epV3.resolvedName)
        assertEquals(1f, epV3.resolvedNumber)
        assertEquals("https://cdn.example/ep1.jpg", epV3.resolvedThumbnail)
        assertEquals(24, epV3.resolvedDurationMinutes)
        assertEquals(true, episodesV3.pagination?.hasMore)
        assertEquals(24, episodesV3.pagination?.total)

        val episodesV3Sparse = json.decodeFromString<SeasonEpisodesResponseDto>(
            """{"status":true,"episodes":[{"id":556}],"pagination":{"total":1,"has_more":false}}""",
        )
        assertEquals(556, episodesV3Sparse.resolvedEpisodes.single().resolvedId)
        assertNull(episodesV3Sparse.resolvedEpisodes.single().resolvedName)
        assertEquals(0f, episodesV3Sparse.resolvedEpisodes.single().resolvedNumber)

        val episodesLegacy = json.decodeFromString<SeasonEpisodesResponseDto>(
            """{"status":true,"data":[{"ep_id":777,"ep_name":"Ep 2","ep_number":2,"ep_lenght_minutes":23,"dubbed":true}]}""",
        )
        val epLegacy = episodesLegacy.resolvedEpisodes.single()
        assertEquals(777, epLegacy.resolvedId)
        assertEquals("Ep 2", epLegacy.resolvedName)
        assertEquals(2f, epLegacy.resolvedNumber)
        assertEquals(23, epLegacy.resolvedDurationMinutes)

        val auth = json.decodeFromString<AuthResponseDto>("""{"status_code":4,"token":"mock-token","user_name":"Tester","user_isbanned":0}""")
        assertEquals("mock-token", auth.token)
        assertEquals(0, auth.userIsBanned)
    }

    @Test
    fun `CatalogPager paginates across tags, deduplicates across pages, resets on page 1, and terminates safely`() {
        val pager = CatalogPager<Pair<Int, String>>(
            idOf = { it.first },
            pageSize = 3,
            tags = listOf("Ação", "Fantasia"),
            apiPageSize = 4,
            maxEmptyFilteredPages = 2,
        )

        // Page 1 seed with duplicate ID 2
        val page1 = pager.reset(listOf(1 to "A", 2 to "B", 2 to "B-dup"))
        assertEquals(listOf(1, 2), page1.map { it.first })
        val c0 = pager.cursor()
        assertEquals("Ação", c0.tag)
        assertEquals(0, c0.apiPage)
        assertFalse(c0.exhausted)

        // Tag 0 API page 0 returns 4 items (ID 2 overlaps with seed -> 3 unique new items buffered: 3, 4, 5)
        val added0 = pager.appendApiPage(
            expectedGeneration = c0.generation,
            expectedTagIndex = c0.tagIndex,
            apiPage = c0.apiPage,
            rawIds = listOf(2, 3, 4, 5),
            filteredItems = listOf(2 to "B-dup", 3 to "C", 4 to "D", 5 to "E"),
        )
        assertEquals(3, added0)
        assertTrue(pager.hasBufferedItems())

        // Page 2 slice takes 3,4,5
        assertEquals(listOf(3, 4, 5), pager.takeSlice().map { it.first })
        assertFalse(pager.hasBufferedItems())
        assertTrue(pager.needsMoreBuffer())

        // Tag 0 API page 1 returns short page (< apiPageSize = 4) -> advances to Tag 1 ("Fantasia")
        val c1 = pager.cursor()
        assertEquals(1, c1.apiPage)
        val added1 = pager.appendApiPage(
            expectedGeneration = c1.generation,
            expectedTagIndex = c1.tagIndex,
            apiPage = c1.apiPage,
            rawIds = listOf(5, 6),
            filteredItems = listOf(5 to "E-dup", 6 to "F"),
        )
        assertEquals(1, added1)
        val c2 = pager.cursor()
        assertEquals(1, c2.tagIndex)
        assertEquals("Fantasia", c2.tag)
        assertEquals(0, c2.apiPage)
        assertFalse(c2.exhausted)

        // Tag 1 API page 0 returns overlapping IDs + 1 new item (7) and short page -> exhausts catalog
        val added2 = pager.appendApiPage(
            expectedGeneration = c2.generation,
            expectedTagIndex = c2.tagIndex,
            apiPage = 0,
            rawIds = listOf(6, 7),
            filteredItems = listOf(6 to "F-dup", 7 to "G"),
        )
        assertEquals(1, added2)
        assertTrue(pager.cursor().exhausted)
        assertEquals(listOf(6, 7), pager.takeSlice().map { it.first })
        assertFalse(pager.hasBufferedItems())

        // Reset clears seenIds, buffer, tagIndex, and exhausted flag
        val resetPage = pager.reset(listOf(1 to "A-fresh"))
        assertEquals(listOf(1), resetPage.map { it.first })
        val cr = pager.cursor()
        assertEquals(0, cr.tagIndex)
        assertEquals("Ação", cr.tag)
        assertEquals(0, cr.apiPage)
        assertFalse(cr.exhausted)

        // Stale generation append is ignored
        assertEquals(0, pager.appendApiPage(c0.generation, 0, 0, listOf(9), listOf(9 to "Stale")))
        assertFalse(pager.hasBufferedItems())

        // Duplicate full pages advance tag safely once no new raw IDs appear
        assertEquals(0, pager.appendApiPage(cr.generation, cr.tagIndex, 0, listOf(1, 2, 3, 4), listOf(1 to "Dup")))
        assertEquals(0, pager.cursor().tagIndex)
        assertEquals(0, pager.appendApiPage(cr.generation, cr.tagIndex, 1, listOf(1, 2, 3, 4), listOf(1 to "Dup")))
        assertEquals(1, pager.cursor().tagIndex)
    }

    @Test
    fun `CatalogPager stops on empty single-tag catalog and preserves HD cover preference`() {
        val pager = CatalogPager<Pair<Int, String>>(
            idOf = { it.first },
            pageSize = 2,
            tags = listOf("Ação"),
            apiPageSize = 4,
        )
        pager.reset(listOf(10 to "Seed"))
        val c = pager.cursor()
        assertEquals(0, pager.appendApiPage(c.generation, c.tagIndex, 0, emptyList(), emptyList()))
        assertTrue(pager.cursor().exhausted)
        assertFalse(pager.hasBufferedItems())

        val hdUrl = "https://cdn.tomatoanimes.com/cover/hd_poster.jpg"
        val capeUrl = "https://cdn.tomatoanimes.com/cape/low_poster.jpg"
        val epThumb = "https://cdn.tomatoanimes.com/thumbnail_small/ep_frame.jpg"
        assertEquals(hdUrl, resolvePreferredAnimeCover(capeUrl, cachedHdCover = hdUrl, cachedPosterCover = capeUrl))
        assertEquals(hdUrl, resolvePreferredAnimeCover(epThumb, cachedHdCover = hdUrl, cachedPosterCover = null))
        assertTrue(isLowResOrEpisodeThumb(capeUrl))
        assertTrue(isLowResOrEpisodeThumb(epThumb))
        assertFalse(isLowResOrEpisodeThumb(hdUrl))
    }
}
