package eu.kanade.tachiyomi.animeextension.pt.animesonlinecc

import androidx.preference.ListPreference
import androidx.preference.PreferenceScreen
import aniyomi.lib.bloggerextractor.BloggerExtractor
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.multisrc.dooplay.DooPlay
import keiyoushi.annotation.Source
import keiyoushi.network.get
import keiyoushi.utils.useAsJsoup
import okhttp3.CacheControl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

@Source
abstract class AnimesOnlineCC : DooPlay() {

    // ============================== Popular ===============================
    override fun popularAnimeSelector() = "article.w_item_b > a"

    override fun popularAnimeFromElement(element: Element): SAnime = SAnime.create().apply {
        val link = element.selectFirst("a") ?: element
        val img = element.selectFirst("img")!!
        setUrlWithoutDomain(resolveElementUrl(link, baseUrl))
        title = img.attr("alt")
        thumbnail_url = img.getImageUrl()
    }

    // ============================== Episodes ==============================
    override fun episodeFromElement(element: Element, seasonName: String): SEpisode = SEpisode.create().apply {
        val epNum = element.selectFirst("div.numerando")!!.text()
            .trim()
            .let(episodeNumberRegex::find)
            ?.groupValues
            ?.last() ?: "0"
        val href = element.selectFirst("div.episodiotitle > a[href]")
            ?: element.selectFirst("a[href]")!!
        val episodeName = href.ownText().trim()
        episode_number = epNum.toFloatOrNull() ?: 0F
        date_upload = element.selectFirst(episodeDateSelector)
            ?.text()
            ?.toDate() ?: 0L
        name = buildString {
            append("$episodeSeasonPrefix $seasonName x $epNum")
            if (episodeName.isNotEmpty()) append(" - $episodeName")
        }
        setUrlWithoutDomain(resolveElementUrl(href, baseUrl))
    }

    // =============================== Latest ===============================
    override fun latestUpdatesNextPageSelector() = NEXT_PAGE_SELECTOR

    // =============================== Search ===============================
    override fun searchAnimeUrl(page: Int, query: String, filters: AnimeFilterList): String = when {
        query.isBlank() -> super.searchAnimeUrl(page, query, filters)
        else -> buildSearchUrl(baseUrl, page, query)
    }

    override fun searchAnimeParse(document: Document): AnimesPage {
        val animes = when {
            isSearchUrl(document.location()) -> {
                document.select(searchAnimeSelector()).map(::searchAnimeFromElement)
            }

            else -> {
                document.select(latestUpdatesSelector()).map(::popularAnimeFromElement)
            }
        }

        val hasNextPage = document.selectFirst(searchAnimeNextPageSelector()) != null
        return AnimesPage(animes, hasNextPage)
    }

    override fun searchAnimeSelector() = SEARCH_ANIME_SELECTOR
    override fun searchAnimeFromElement(element: Element) = popularAnimeFromElement(element)

    // =========================== Anime Details ============================
    override val additionalInfoSelector = "div.wp-content"

    override fun Document.getDescription(): String = extractDescription(this)

    override fun animeDetailsParse(document: Document): SAnime {
        val sheader = document.selectFirst("div.sheader")!!
        return SAnime.create().apply {
            setUrlWithoutDomain(document.location())
            sheader.selectFirst("div.poster > img")!!.let {
                thumbnail_url = it.getImageUrl()
                title = it.attr("alt").ifEmpty {
                    sheader.selectFirst("div.data > h1")!!.text()
                }
            }

            genre = sheader.select("div.data div.sgeneros > a")
                .eachText()
                .joinToString()

            description = document.getDescription()
        }
    }

    // ============================ Video Links =============================
    override val playerOptionSelector = "#playex iframe"

    override fun playerName(player: Element): String {
        val id = player.parent()!!.attr("id")
        return player.ownerDocument()!!
            .selectFirst("a.options[href=\"#$id\"]")
            ?.text()
            ?.trim()
            .orEmpty()
    }

    override val prefQualityValues = arrayOf("360p", "720p")
    override val prefQualityEntries = prefQualityValues

    private val bloggerExtractor by lazy { BloggerExtractor(client) }

    override suspend fun playerVideoList(player: Element, name: String, pageUrl: String): List<Video> {
        val url = player.attr("src")
        val language = name.takeIf { it.equals("legendado", true) || it.equals("dublado", true) }.orEmpty()

        return when {
            "blogger.com" in url -> bloggerExtractor.videosFromUrl(url, headers, language)
            else -> emptyList()
        }
    }

    // ============================== Filters ===============================
    override fun genresListUrl() = "$baseUrl/generos/"
    override fun genresListSelector() = GENRES_LIST_SELECTOR

    // ============================== Settings ==============================
    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        val videoLanguagePref = ListPreference(screen.context).apply {
            key = PREF_LANGUAGE_KEY
            title = PREF_LANGUAGE_TITLE
            entries = PREF_LANGUAGE_ENTRIES
            entryValues = PREF_LANGUAGE_VALUES
            setDefaultValue(PREF_LANGUAGE_DEFAULT)
            summary = "%s"
        }

        screen.addPreference(videoLanguagePref)
        super.setupPreferenceScreen(screen)
    }

    // ============================= Utilities ==============================
    override val animeMenuSelector = "div.pag_episodes div.item a[href] i.icon-bars"

    override fun getAnimeUrl(anime: SAnime): String = normalizeUrl(anime.url, baseUrl)

    override fun getEpisodeUrl(episode: SEpisode): String = normalizeUrl(episode.url, baseUrl)

    override suspend fun getRealAnimeDoc(document: Document): Document {
        val menu = document.selectFirst(animeMenuSelector)
        return if (menu != null) {
            val originalUrl = resolveElementUrl(menu.parent()!!, baseUrl)
            client.get(originalUrl, CacheControl.FORCE_NETWORK).useAsJsoup()
        } else {
            document
        }
    }

    override fun List<Hoster>.sortHosters(): List<Hoster> {
        val language = preferences.getString(PREF_LANGUAGE_KEY, PREF_LANGUAGE_DEFAULT)!!
        return sortedByDescending { it.hosterName.equals(language, true) }
    }

    override fun List<Video>.sortVideos(): List<Video> {
        val quality = preferences.getString(videoSortPrefKey, videoSortPrefDefault)!!
        val language = preferences.getString(PREF_LANGUAGE_KEY, PREF_LANGUAGE_DEFAULT)!!
        return sortedWith(
            compareBy(
                { it.videoTitle.lowercase().contains(language.lowercase()) },
                { it.videoTitle.lowercase().contains(quality.lowercase()) },
                { REGEX_QUALITY.find(it.videoTitle)?.groupValues?.get(1)?.toIntOrNull() ?: 0 },
            ),
        ).reversed().preferFirst {
            it.videoTitle.lowercase().let { title -> language.lowercase() in title && quality.lowercase() in title }
        }
    }

    companion object {
        internal const val GENRES_LIST_SELECTOR = "div.single-page div.wp-content a[href*='/genero/']"
        internal const val SEARCH_ANIME_SELECTOR = "div.animation-2 > article > div.poster > a"
        internal const val NEXT_PAGE_SELECTOR = "div.pagination > a.arrow_pag > i.icon-caret-right"

        internal fun isSearchUrl(url: String): Boolean = "/?s=" in url || "/search/" in url

        internal fun normalizeUrl(url: String, baseUrl: String): String {
            val trimmed = url.trim()
            return when {
                trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
                else -> "${baseUrl.trimEnd('/')}/${trimmed.trimStart('/')}"
            }
        }

        internal fun resolveElementUrl(element: Element, baseUrl: String): String = element.attr("abs:href")
            .takeIf(String::isNotBlank)
            ?: normalizeUrl(element.attr("href"), baseUrl)

        internal fun extractDescription(document: Document): String {
            val paragraphs = document.select("div.wp-content p")
                .map { it.text().trim() }
                .filter(String::isNotEmpty)
            if (paragraphs.isNotEmpty()) {
                return paragraphs.joinToString("\n\n")
            }

            return document.selectFirst("div.wp-content")?.ownText()?.trim()?.takeIf(String::isNotEmpty)
                ?: document.selectFirst("meta[property=og:description]")?.attr("content")?.trim()?.takeIf(String::isNotEmpty)
                ?: document.selectFirst("meta[name=description]")?.attr("content")?.trim().orEmpty()
        }

        internal fun buildSearchUrl(baseUrl: String, page: Int, query: String): String = baseUrl.toHttpUrl().newBuilder()
            .addPathSegment("search")
            .addPathSegment(query)
            .apply {
                if (page > 1) {
                    addPathSegment("page")
                    addPathSegment(page.toString())
                }
            }
            .addPathSegment("")
            .build()
            .toString()

        private val REGEX_QUALITY by lazy { Regex("""(\d+)p""") }

        private const val PREF_LANGUAGE_KEY = "preferred_language"
        private const val PREF_LANGUAGE_DEFAULT = "Legendado"
        private const val PREF_LANGUAGE_TITLE = "Língua preferida"
        private val PREF_LANGUAGE_VALUES = arrayOf("Legendado", "Dublado")
        private val PREF_LANGUAGE_ENTRIES = PREF_LANGUAGE_VALUES
    }
}
