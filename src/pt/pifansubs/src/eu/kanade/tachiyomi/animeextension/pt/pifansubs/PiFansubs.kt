package eu.kanade.tachiyomi.animeextension.pt.pifansubs

import aniyomi.lib.abyssextractor.AbyssExtractor
import aniyomi.lib.vidhideextractor.VidHideExtractor
import eu.kanade.tachiyomi.animeextension.pt.pifansubs.extractors.BlembedExtractor
import eu.kanade.tachiyomi.animeextension.pt.pifansubs.extractors.IncVideoExtractor
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.multisrc.dooplay.DooPlay
import keiyoushi.annotation.Source
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

@Source
abstract class PiFansubs : DooPlay() {

    override fun headersBuilder() = super.headersBuilder()
        .add("Accept-Language", "pt-BR,pt;q=0.9,en-US;q=0.8,en;q=0.7")

    override val prefQualityValues = arrayOf("360p", "480p", "720p", "1080p")
    override val prefQualityEntries = prefQualityValues

    // ============================== Popular ===============================
    override fun popularAnimeSelector(): String = "div#featured-titles div.poster"

    // ============================== Filters ===============================
    override fun genresListSelector(): String = "nav.genres ul.genres li > a"

    override fun genresListParse(document: Document) = document.select(genresListSelector()).mapNotNull { element ->
        val name = element.text().trim()
        val href = element.attr("href").trim()
        val value = href.substringAfter("$baseUrl/").trim('/')
        if (name.isEmpty() || value.isEmpty()) null else Pair(name, value)
    }.toTypedArray().let { items ->
        if (items.isEmpty()) items else arrayOf(Pair(selectFilterText, "")) + items
    }

    // ============================ Video Links =============================
    override val playerOptionSelector = "div.source-box:not(#source-player-trailer) iframe"

    override fun playerName(player: Element): String = embedUrl(player).toHttpUrlOrNull()?.host.orEmpty()

    override suspend fun playerVideoList(player: Element, name: String, pageUrl: String): List<Video> = getPlayerVideos(embedUrl(player))

    internal fun embedUrl(player: Element): String = player.attr("data-src").ifEmpty { player.attr("src") }.trim().let {
        when {
            it.isEmpty() -> ""
            it.startsWith("//") -> "https:$it"
            !it.startsWith("http") -> "https://$it"
            else -> it
        }
    }

    private val abyssExtractor by lazy { AbyssExtractor(client, headers) }
    private val incVideoExtractor by lazy { IncVideoExtractor(client, headers) }
    private val vidHideExtractor by lazy { VidHideExtractor(client, headers) }
    private val blembedExtractor by lazy { BlembedExtractor(client, headers) }

    private suspend fun getPlayerVideos(url: String): List<Video> {
        val host = url.toHttpUrlOrNull()?.host?.lowercase() ?: return emptyList()
        return when {
            isTabvidOrAbyssHost(host) -> abyssExtractor.videosFromUrl(url)
            IncVideoExtractor.isSupportedHost(host) -> incVideoExtractor.videosFromUrl(url)
            host.startsWith("vidhide") -> vidHideExtractor.videosFromUrl(url)
            host.startsWith("blembed") -> blembedExtractor.videosFromUrl(url)
            else -> emptyList()
        }
    }

    // =========================== Anime Details ============================
    override fun Document.getDescription(): String = select("$additionalInfoSelector p")
        .eachText()
        .joinToString("\n\n") + "\n"

    // =============================== Latest ===============================
    override fun latestUpdatesUrl(page: Int) = "$baseUrl/episodios/page/$page"

    companion object {
        internal fun isTabvidOrAbyssHost(host: String): Boolean {
            val normalized = host.lowercase()
            return AbyssExtractor.isAbyssHost(normalized) ||
                normalized == "tabvid.top" ||
                normalized.endsWith(".tabvid.top")
        }
    }
}
