package eu.kanade.tachiyomi.animeextension.pt.seriesflixnow

import android.util.Base64
import android.util.Log
import aniyomi.lib.fireplayerextractor.FireplayerExtractor
import aniyomi.lib.playlistutils.PlaylistUtils
import aniyomi.lib.vidsrcextractor.VidsrcExtractor
import eu.kanade.tachiyomi.animesource.model.Track
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.POST
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

class SeriesFlixPlayerExtractor(
    private val client: OkHttpClient,
    private val baseUrl: String = DEFAULT_BASE_URL,
) {
    private val normalizedBaseUrl = baseUrl.trimEnd('/')

    private val playlistClient by lazy {
        client.newBuilder().addInterceptor { chain ->
            val response = chain.proceed(chain.request())
            val isPlaylist = response.isSuccessful &&
                response.peekBody(PLAYLIST_PEEK_BYTES).string().trimStart().startsWith("#EXTM3U")
            if (!isPlaylist) {
                response.close()
                throw IOException("Not an HLS playlist (HTTP ${response.code}): ${chain.request().url}")
            }
            response
        }.build()
    }

    suspend fun videosFromUrl(url: String, headers: Headers, label: String): List<Video> {
        if (url.contains("vidsrc", true)) {
            val vidsrcVideos = runCatching {
                VidsrcExtractor(client, headers).videosFromUrl(url, hosterName = label)
            }.getOrElse {
                Log.d(TAG, "vidsrc failure=${it.javaClass.simpleName}:${it.message}")
                emptyList()
            }
            if (vidsrcVideos.isNotEmpty()) {
                return vidsrcVideos
            }
        }

        if (url.contains("vaiquecol.com", true)) {
            val vaiVideos = runCatching {
                extractVaiQueCol(
                    url = url,
                    siteUrl = "$normalizedBaseUrl/",
                    headers = headers,
                    prefix = "$label - FirePlayer - ",
                )
            }.getOrElse {
                Log.d(TAG, "vaiquecol failure=${it.javaClass.simpleName}:${it.message}")
                emptyList()
            }
            if (vaiVideos.isNotEmpty()) {
                return vaiVideos
            }
        }

        if (!url.contains("plenoflu.com", true)) {
            Log.d(TAG, "provider unsupported url=${url.substringBefore('?')}")
            return emptyList()
        }

        val plenoHeaders = buildPlenoHeaders(headers, normalizedBaseUrl)
        try {
            val page = client.newCall(GET(url, plenoHeaders)).execute().use { it.body.string() }
            val playerToken = SeriesFlixParser.playerToken(page)
            val contentId = Regex("DIRECT_EPISODE_ID\\s*=\\s*(\\d+)").find(page)?.groupValues?.get(1)
            val playerIds = if (contentId != null) {
                val form = FormBody.Builder()
                    .add("action", "getOptions")
                    .add("contentid", contentId)
                    .apply { playerToken?.let { add("player_token", it) } }
                    .build()
                val options = client.newCall(POST("https://plenoflu.com/api", plenoHeaders, form))
                    .execute().use { it.body.string() }
                SeriesFlixParser.episodePlayerIds(options)
            } else {
                SeriesFlixParser.moviePlayerIds(page)
            }
            Log.d(TAG, "pleno api options=${playerIds.size} token=${playerToken != null}")
            for (playerId in playerIds) {
                val videos = runCatching {
                    val form = FormBody.Builder()
                        .add("action", "getPlayer")
                        .add("video_id", playerId)
                        .apply { playerToken?.let { add("player_token", it) } }
                        .build()
                    val player = client.newCall(POST("https://plenoflu.com/api", plenoHeaders, form))
                        .execute().use { it.body.string() }
                    val encoded = Regex("\"video_url\"\\s*:\\s*\"([^\"]+)").find(player)?.groupValues?.get(1)
                        ?: return@runCatching emptyList()
                    val embed = String(Base64.decode(encoded, Base64.DEFAULT))
                    if (!embed.contains("vaiquecol.com", true)) {
                        Log.d(TAG, "pleno provider ignored id=$playerId embed=${embed.substringBefore('?')}")
                        return@runCatching emptyList()
                    }
                    Log.d(TAG, "pleno embed=${embed.substringBefore('?')}")
                    extractVaiQueCol(
                        url = embed,
                        siteUrl = "https://plenoflu.com/",
                        headers = plenoHeaders,
                        prefix = "$label - PlenoFlu - ",
                    )
                }.getOrElse {
                    Log.d(TAG, "pleno provider failure=${it.javaClass.simpleName}:${it.message}")
                    emptyList()
                }
                if (videos.isNotEmpty()) {
                    return videos
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "pleno failure=${e.javaClass.simpleName}:${e.message}")
        }
        return emptyList()
    }

    private suspend fun extractVaiQueCol(
        url: String,
        siteUrl: String,
        headers: Headers,
        prefix: String,
    ): List<Video> {
        if (FireplayerExtractor.isFireplayerUrl(url)) {
            return FireplayerExtractor(client, headers).videosFromUrl(
                url = url,
                siteUrl = siteUrl,
                prefix = prefix,
            )
        }

        val httpUrl = url.toHttpUrl()
        val origin = "${httpUrl.scheme}://${httpUrl.host}"
        val embedHeaders = headers.newBuilder()
            .set("Referer", siteUrl)
            .build()
        val html = client.newCall(GET(url, embedHeaders)).execute().use { it.body.string() }
        val hash = SeriesFlixParser.firePlayerHash(html) ?: return emptyList()
        val subtitles = SeriesFlixParser.firePlayerSubtitleTracks(html).mapNotNull { (trackUrl, trackLabel) ->
            runCatching { Track(trackUrl, trackLabel) }.getOrNull()
        }

        val requestHeaders = headers.newBuilder()
            .set("X-Requested-With", "XMLHttpRequest")
            .set("Origin", origin)
            .set("Referer", url)
            .build()
        val form = FormBody.Builder()
            .add("hash", hash)
            .add("r", siteUrl)
            .build()
        val responseJson = client.newCall(POST("$origin/player/index.php?data=$hash&do=getVideo", requestHeaders, form))
            .execute()
            .use { it.body.string() }

        val playlistUrls = SeriesFlixParser.firePlayerPlaylists(responseJson, url)
        val streamHeaders = headers.newBuilder()
            .set("Referer", "$origin/")
            .build()
        val playlistUtils = PlaylistUtils(playlistClient, headers)
        var lastError: Exception? = null
        for (playlistUrl in playlistUrls) {
            try {
                val videos = withContext(Dispatchers.IO) {
                    playlistUtils.extractFromHls(
                        playlistUrl = playlistUrl,
                        referer = "$origin/",
                        masterHeaders = streamHeaders,
                        videoHeaders = streamHeaders,
                        videoNameGen = { quality -> "$prefix$quality" },
                        subtitleList = subtitles,
                    )
                }
                if (videos.isNotEmpty()) return videos
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = lastError ?: e
            }
        }
        lastError?.let { throw it }
        return emptyList()
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://www.seriesflixzone.com"
        private const val PLAYLIST_PEEK_BYTES = 1024L
        private const val TAG = "SERIESFLIX_VIDEO_DEBUG"

        fun buildPlenoHeaders(headers: Headers, baseUrl: String = DEFAULT_BASE_URL): Headers {
            val normalizedBaseUrl = baseUrl.trimEnd('/')
            return headers.newBuilder()
                .set("Referer", "$normalizedBaseUrl/")
                .set("Origin", normalizedBaseUrl)
                .build()
        }
    }
}
