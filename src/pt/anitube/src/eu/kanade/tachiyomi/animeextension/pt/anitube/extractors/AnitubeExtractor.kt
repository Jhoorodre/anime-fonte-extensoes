package eu.kanade.tachiyomi.animeextension.pt.anitube.extractors

import android.content.SharedPreferences
import android.util.Log
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.POST
import eu.kanade.tachiyomi.network.awaitSuccess
import keiyoushi.source.CustomUrlPreferences
import keiyoushi.utils.bodyString
import keiyoushi.utils.useAsJsoup
import kotlinx.coroutines.CompletableDeferred
import okhttp3.FormBody
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap

class AnitubeExtractor(
    private val headers: Headers,
    private val client: OkHttpClient,
    private val preferences: SharedPreferences,
) {

    private val tag by lazy { javaClass.simpleName }

    // Cache for the host-wide ADS widget content, shared across concurrent calls.
    // A CompletableDeferred is used so that only one request per adsUrl is made
    // (computeIfAbsent atomically creates the placeholder) while callers await the
    // same in-flight result.
    private val adsContentCache = ConcurrentHashMap<String, CompletableDeferred<String>>()

    private data class PlayerInfo(
        val playerUrl: String,
        val referer: String,
        val videoUrl: String,
    )

    private fun buildApiHeaders(referer: String): Headers = headers.newBuilder()
        .set("Referer", "https://${referer.toHttpUrl().host}/")
        .add("Accept", "*/*")
        .add("Cache-Control", "no-cache")
        .add("Pragma", "no-cache")
        .add("Connection", "keep-alive")
        .add("Sec-Fetch-Dest", "empty")
        .add("Sec-Fetch-Mode", "cors")
        .add("Sec-Fetch-Site", "same-site")
        .build()

    internal fun extractPublicidadeCode(response: String): String = response
        .substringAfter("\"publicidade\"", "")
        .substringAfter('"')
        .substringBefore('"')

    internal fun normalizeLink(link: String): String = if (link.startsWith("//")) "https:$link" else link

    private suspend fun fetchPlayerInfo(
        link: String,
        linkHeaders: Headers,
        depth: Int = 0,
    ): PlayerInfo {
        if (depth > MAX_REDIRECT_DEPTH) {
            throw IllegalStateException("Too many player redirects")
        }

        val finalLink = normalizeLink(link)
        val response = client.newCall(GET(finalLink, headers = linkHeaders)).awaitSuccess()
        val docLink = response.useAsJsoup()

        // Handle meta refresh redirect
        val refresh = docLink.selectFirst("meta[http-equiv=refresh]")?.attr("content")
        if (!refresh.isNullOrBlank()) {
            val newLink = extractMetaRefreshUrl(refresh)
            if (!newLink.isNullOrBlank()) {
                val newHeaders = linkHeaders.newBuilder().set("Referer", finalLink).build()
                Log.d(tag, "Redirecting using meta refresh to $newLink")
                return fetchPlayerInfo(newLink, newHeaders, depth + 1)
            }
        }

        // Handle JavaScript redirect
        val jsData = docLink.data()
        if (jsData.contains("window.location.href = redirectUrl")) {
            val newLink = jsData
                .substringAfter("redirectUrl = `")
                .substringBefore("`")
                .replace("\${token}", finalLink.toHttpUrl().queryParameter("t") ?: "")
            val newHeaders = linkHeaders.newBuilder().set("Referer", finalLink).build()
            Log.d(tag, "Redirecting using JavaScript to $newLink")
            return fetchPlayerInfo(newLink, newHeaders, depth + 1)
        }

        val novoEndereco = docLink.selectFirst("p:contains(Novo endereço)")
        if (novoEndereco != null) {
            val newLink = novoEndereco.selectFirst("strong")?.text()

            if (newLink?.startsWith("http") == true) {
                preferences.edit().putString(CustomUrlPreferences.PREF_BASE_URL_KEY, newLink.trimEnd('/')).apply()
                throw Exception("Configurado novo domínio, por favor reinicie o aplicativo")
            }

            throw Exception("Configure para o novo domínio: $newLink")
        }

        val referer = docLink.location()

        val rawPlayerUrl = docLink.selectFirst("iframe")?.attr("src")
            ?.takeIf(String::isNotBlank)
            ?: throw IllegalStateException("No player iframe found at $referer")
        val playerUrl = normalizeLink(rawPlayerUrl)

        Log.d(tag, "Player url: $playerUrl")
        Log.d(tag, "Referer url: $referer")

        val videoUrl = playerUrl.toHttpUrl().queryParameter("url")
            ?.takeIf(String::isNotBlank)
            ?: throw IllegalStateException("No video url parameter found in $playerUrl")

        return PlayerInfo(
            playerUrl = playerUrl,
            referer = referer,
            videoUrl = videoUrl,
        )
    }

    private suspend fun fetchVideoToken(playerInfo: PlayerInfo): String? {
        Log.d(tag, "Fetching new auth code")

        val (adsUrl, adblockUrl) = try {
            val newHeaders = headers.newBuilder()
                .set("Referer", "https://${playerInfo.referer.toHttpUrl().host}/")
                .build()

            val body = client.newCall(
                GET(
                    playerInfo.playerUrl,
                    headers = newHeaders,
                ),
            ).awaitSuccess().bodyString()

            extractAdsAndAdblockUrls(body)
        } catch (e: Exception) {
            Log.e(tag, "Failed to get ADS/ADBLOCK URL: ${e.message}")
            DEFAULT_ADS_URL to DEFAULT_ADBLOCK_URL
        }

        val adsDeferred = adsContentCache[adsUrl] ?: CompletableDeferred<String>().let {
            adsContentCache.putIfAbsent(adsUrl, it) ?: it
        }

        if (!adsDeferred.isCompleted) {
            runCatching {
                client.newCall(GET(adsUrl)).awaitSuccess().bodyString()
            }.onSuccess { adsDeferred.complete(it) }
                .onFailure {
                    adsContentCache.remove(adsUrl, adsDeferred)
                    throw it
                }
        }

        val adsContent = adsDeferred.await()

        val videoUrl = playerInfo.playerUrl.toHttpUrl().queryParameter("url")!!

        val body = FormBody.Builder()
            .add("category", "client")
            .add("type", "premium")
            .add("ad", adsContent)
            .add("url", videoUrl)
            .build()

        val apiHeaders = buildApiHeaders(playerInfo.referer)

        val response = client.newCall(POST(adblockUrl, headers = apiHeaders, body = body))
            .awaitSuccess().bodyString()

        val token = extractPublicidadeCode(response).ifBlank { "undefined" }

        return try {
            val response = client.newCall(
                GET("$adblockUrl?token=$token&url=$videoUrl", headers = apiHeaders),
            ).awaitSuccess().bodyString()

            val videoToken = extractPublicidadeCode(response)

            if (videoToken.startsWith("?")) {
                Log.d(tag, "Video token fetched successfully")
                videoToken
            } else {
                Log.e(tag, "Failed to fetch video token, response: $videoToken")
                ""
            }
        } catch (e: Exception) {
            Log.e(tag, "Error fetching video token: ${e.message}")
            ""
        }
    }

    suspend fun getVideosFromUrl(url: String, quality: String): List<Video> {
        val playerInfo = fetchPlayerInfo(url, headers)
        val videoToken = fetchVideoToken(playerInfo)
        return if (!videoToken.isNullOrBlank()) {
            val finalUrl = playerInfo.videoUrl + videoToken
            listOf(Video(videoUrl = finalUrl, videoTitle = "Anitube - $quality", headers = headers))
        } else {
            emptyList()
        }
    }
    companion object {
        private const val MAX_REDIRECT_DEPTH = 8
        internal const val DEFAULT_ADS_URL = "https://cdn.taboola.com/libtrc/unpkg/tfa.js"
        internal const val DEFAULT_ADBLOCK_URL = "https://ads.animeyabu.net/adblock2.php"

        private val ADS_URL_REGEX = Regex("""(?:urlToFetch|ADS_URL)\s*=\s*['"]([^'"]+)['"]""")
        private val ADBLOCK_URL_REGEX = Regex("""\$\.post\s*\(\s*['"]([^'"]+)['"]""")
        private val META_REFRESH_URL_REGEX = Regex("""url\s*=\s*['"]?([^'";\s]+)['"]?""", RegexOption.IGNORE_CASE)

        internal fun extractMetaRefreshUrl(content: String): String? = META_REFRESH_URL_REGEX.find(content)?.groupValues?.get(1)
            ?.trim()
            ?.takeIf(String::isNotBlank)

        internal fun extractAdsAndAdblockUrls(body: String): Pair<String, String> {
            val ads = ADS_URL_REGEX.find(body)?.groups?.get(1)?.value
                ?.takeIf { it.startsWith("http") }
                ?: throw IllegalStateException("No valid ADS URL found")

            val adblock = ADBLOCK_URL_REGEX.find(body)?.groups?.get(1)?.value
                ?.takeIf { it.startsWith("http") }
                ?: throw IllegalStateException("No valid ADBLOCK URL found")

            return ads to adblock
        }
    }
}
