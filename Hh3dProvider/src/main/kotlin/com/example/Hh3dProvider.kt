package com.example

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLEncoder
import java.text.Normalizer

class Hh3dProvider : MainAPI() {
    override var mainUrl = "https://hh3d.ad"
    override var name = "HH3D"
    override val hasMainPage = true
    override var lang = "vi"
    override val hasQuickSearch = false
    override val supportedTypes = setOf(
        TvType.Anime,
        TvType.AnimeMovie,
        TvType.OVA
    )

    companion object {
        private const val PHIMAPI_BASE = "https://phimapi.com"
        private const val HHTQ_PRESS_BASE = "https://hhtq.press"
        private val mapper = jacksonObjectMapper()
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val M3U8_REGEX = Regex("https?://[^\"'\\s<>]+\\.m3u8[^\"'\\s<>]*", RegexOption.IGNORE_CASE)
        private val MEDIA_URL_REGEX = Regex("https?://[^\"'\\s<>]+\\.(?:m3u8|mp4)[^\"'\\s<>]*", RegexOption.IGNORE_CASE)
        private val PAGE_NUM_REGEX = Regex("/page/(\\d+)(?:/|\\?|$)")
    }

    override val mainPage = mainPageOf(
        "$mainUrl/popular-tag/hoat-hinh-3d/" to "Hoạt Hình 3D",
        "$mainUrl/hoan-thanh/" to "Hoàn Thành",
        "$mainUrl/lich-chieu/" to "Lịch Chiếu",
        "$mainUrl/phim-le/" to "Phim Lẻ"
    )

    private fun buildPageUrl(baseUrl: String, page: Int): String {
        if (page <= 1) return baseUrl
        val qIdx = baseUrl.indexOf('?')
        val pathPart = (if (qIdx != -1) baseUrl.substring(0, qIdx) else baseUrl)
            .replace(Regex("/page/\\d+/?$"), "")
            .trimEnd('/')
        val queryPart = if (qIdx != -1) baseUrl.substring(qIdx) else ""
        return "$pathPart/page/$page/$queryPart"
    }

    private fun unwrapCover(src: String?): String? {
        val s = src?.trim().orEmpty()
        if (s.isEmpty()) return null
        return when {
            s.startsWith("http") -> s
            s.startsWith("//") -> "https:$s"
            else -> fixUrlNull(s)
        }
    }

    private fun parseCard(a: Element): SearchResponse? {
        val href = a.attr("href").trim()
        if (href.isEmpty()) return null
        val fullUrl = fixUrl(href).trimEnd('/') + "/"
        val img = a.selectFirst("img")
        val title = a.selectFirst("h3.movie-title, h2.entry-title, .movie-title")?.text()?.trim()
            .takeUnless { it.isNullOrEmpty() }
            ?: a.attr("title").trim().takeUnless { it.isEmpty() }
            ?: img?.attr("alt")?.trim().takeUnless { it.isNullOrEmpty() }
            ?: return null

        val cover = img?.let {
            unwrapCover(it.attr("data-src").ifEmpty { it.attr("data-original").ifEmpty { it.attr("src") } })
        }
        val epBadge = a.selectFirst(".episode-badge, span.episode")?.text()?.trim().orEmpty()
        val epNum = Regex("(\\d+)").find(epBadge)?.groupValues?.get(1)?.toIntOrNull()
        val isDub = epBadge.contains("thuyết minh", ignoreCase = true)

        return newAnimeSearchResponse(title, fullUrl, TvType.Anime) {
            this.posterUrl = cover
            if (epNum != null && epNum > 0) {
                if (isDub) addDub(epNum) else addSub(epNum)
            }
        }
    }

    private fun parseListDoc(doc: Document, currentPage: Int): Pair<List<SearchResponse>, Boolean> {
        val items = mutableListOf<SearchResponse>()
        val seen = HashSet<String>()
        val cards = doc.select("a.movie-card-update1")
            .ifEmpty { doc.select(".movie-item a[href]") }
            .ifEmpty { doc.select("a.halim-thumb") }
        for (card in cards) {
            val item = parseCard(card) ?: continue
            if (seen.add(item.url)) items.add(item)
        }
        var maxPage = currentPage
        for (link in doc.select("a.page-numbers[href], .page-numbers a[href], a[href*='/page/']")) {
            val m = PAGE_NUM_REGEX.find(link.attr("href")) ?: continue
            val p = m.groupValues[1].toIntOrNull() ?: continue
            if (p > maxPage) maxPage = p
        }
        return items to (maxPage > currentPage)
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val url = buildPageUrl(request.data, page)
        val doc = app.get(url, referer = "$mainUrl/").document
        val (items, hasNext) = parseListDoc(doc, page)
        return newHomePageResponse(request, items, hasNext = hasNext)
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val doc = app.get("$mainUrl/?s=$encoded", referer = "$mainUrl/").document
        return parseListDoc(doc, 1).first
    }

    private fun toDetailUrl(url: String): String {
        val clean = fixUrl(url).trimEnd('/')
        val m = Regex("^(https?://[^/]+/[^/]+)/tap-[^/]+$", RegexOption.IGNORE_CASE).find(clean)
        return (m?.groupValues?.get(1) ?: clean) + "/"
    }

    private fun episodeNumber(s: String): Int {
        val m = Regex("tap-(\\d+)", RegexOption.IGNORE_CASE).find(s)
            ?: Regex("Tập\\s*(\\d+)", RegexOption.IGNORE_CASE).find(s)
            ?: Regex("(\\d+)").find(s)
        return m?.groupValues?.get(1)?.toIntOrNull() ?: 0
    }

    override suspend fun load(url: String): LoadResponse {
        val detailUrl = toDetailUrl(url)
        val doc = app.get(detailUrl, referer = "$mainUrl/").document

        val rawName = (doc.selectFirst("h1.detail-row__value--title") ?: doc.selectFirst("h1"))?.text()?.trim()
            ?: doc.selectFirst("meta[property=og:title]")?.attr("content")?.trim()
            ?: throw ErrorLoadingException("Không đọc được tên phim: $detailUrl")

        val title = rawName
            .replace(Regex("\\s*-\\s*HH3D.*$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\|\\s*HH3D.*$", RegexOption.IGNORE_CASE), "")
            .trim()

        val cover = unwrapCover(doc.selectFirst("meta[property=og:image]")?.attr("content"))
            ?: doc.selectFirst(".detail-poster img, img.wp-post-image")?.let {
                unwrapCover(it.attr("data-src").ifEmpty { it.attr("src") })
            }

        val desc = doc.selectFirst("meta[property=og:description], meta[name=description]")?.attr("content")?.trim().orEmpty()
        val ongoing = !doc.text().contains("Hoàn Thành", ignoreCase = true)

        val epPairs = mutableListOf<Pair<Int, Episode>>()
        val seenUrl = HashSet<String>()
        val epLinks = doc.select("a.episode-item[href*='/tap-']")
            .ifEmpty { doc.select("a[href*='/tap-']") }

        for (a in epLinks) {
            if (a.hasClass("btn-watch-movie") || a.hasClass("episode-pill")) continue
            val href = a.attr("href").trim()
            if (href.isEmpty()) continue
            val fullUrl = fixUrl(href).trimEnd('/') + "/"
            if (!seenUrl.add(fullUrl)) continue

            val text = a.text().trim()
            val num = episodeNumber(fullUrl).takeIf { it > 0 } ?: episodeNumber(text)
            val epName = if (num > 0) "Tập $num" else text.ifEmpty { "Tập Full" }
            epPairs.add(
                num to newEpisode(fullUrl) {
                    this.name = epName
                    if (num > 0) this.episode = num
                }
            )
        }
        epPairs.sortBy { it.first }
        val episodes = epPairs.map { it.second }

        return newAnimeLoadResponse(title, detailUrl, TvType.Anime) {
            this.posterUrl = cover
            this.plot = desc
            this.showStatus = if (ongoing) ShowStatus.Ongoing else ShowStatus.Completed
            if (episodes.isNotEmpty()) addEpisodes(DubStatus.Subbed, episodes)
        }
    }

    // --- PhimAPI & HHTQ Press Fallback Helpers ---

    private fun stripVnDiacritics(s: String): String {
        val replaced = s.lowercase().replace('đ', 'd')
        val normalized = Normalizer.normalize(replaced, Normalizer.Form.NFD)
        return normalized.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
    }

    private fun normTitle(s: String): String =
        stripVnDiacritics(s).replace(Regex("[^a-z0-9]+"), " ").trim()

    private fun phimApiTitleMatches(candidateName: String, candidateSlug: String, hhSlug: String, hhTitle: String): Boolean {
        if (hhSlug.isNotEmpty() && (candidateSlug == hhSlug || candidateSlug == "$hhSlug-hoat-hinh")) return true
        val cNorm = normTitle(candidateName)
        val hNorm = normTitle(hhTitle)
        return cNorm.isNotEmpty() && hNorm.isNotEmpty() && cNorm == hNorm
    }

    private suspend fun fetchJsonTree(url: String, referer: String = "$PHIMAPI_BASE/"): JsonNode? {
        return try {
            val text = app.get(url, headers = mapOf("Accept" to "application/json"), referer = referer, timeout = 8).text
            if (text.isBlank()) null else mapper.readTree(text)
        } catch (_: Throwable) {
            null
        }
    }

    private fun findPhimApiEpisodeLink(serverData: JsonNode, targetEp: Int): String? {
        if (!serverData.isArray || targetEp <= 0) return null
        for (ep in serverData) {
            val m3u8 = ep.path("link_m3u8").asText("").trim()
            if (m3u8.isEmpty()) continue
            val slug = ep.path("slug").asText("").trim()
            val name = ep.path("name").asText("").trim()
            val m = Regex("^tap-0*(\\d+)$", RegexOption.IGNORE_CASE).find(slug)
                ?: Regex("^(?:Tập\\s*)?0*(\\d+)$", RegexOption.IGNORE_CASE).find(name)
            if (m != null && m.groupValues[1].toIntOrNull() == targetEp) return m3u8
        }
        return null
    }

    private suspend fun resolvePhimApiTracks(hhSlug: String, hhTitle: String, targetEp: Int): List<Pair<String, String>> {
        var detail: JsonNode? = null
        if (hhSlug.isNotEmpty()) {
            val direct = fetchJsonTree("$PHIMAPI_BASE/phim/${URLEncoder.encode(hhSlug, "UTF-8")}")
            if (direct != null && direct.path("status").asBoolean(false) && direct.path("episodes").isArray) {
                detail = direct
            }
        }
        if (detail == null && hhTitle.isNotEmpty()) {
            val searchJson = fetchJsonTree("$PHIMAPI_BASE/v1/api/tim-kiem?keyword=${URLEncoder.encode(hhTitle, "UTF-8")}")
            val items = searchJson?.path("data")?.path("items")
            if (items != null && items.isArray) {
                for (item in items) {
                    val cSlug = item.path("slug").asText("")
                    val cName = item.path("name").asText("")
                    if (phimApiTitleMatches(cName, cSlug, hhSlug, hhTitle)) {
                        val fetched = fetchJsonTree("$PHIMAPI_BASE/phim/${URLEncoder.encode(cSlug, "UTF-8")}")
                        if (fetched != null && fetched.path("status").asBoolean(false)) {
                            detail = fetched
                            break
                        }
                    }
                }
            }
        }
        val episodes = detail?.path("episodes") ?: return emptyList()
        if (!episodes.isArray) return emptyList()

        val out = mutableListOf<Pair<String, String>>()
        val seen = HashSet<String>()
        for (grp in episodes) {
            val m3u8 = findPhimApiEpisodeLink(grp.path("server_data"), targetEp) ?: continue
            if (!m3u8.startsWith("http") || !seen.add(m3u8)) continue
            val rawServer = grp.path("server_name").asText("").trim().removePrefix("#").trim()
            out.add("PhimAPI HLS (${rawServer.ifEmpty { "Vietsub" }})" to m3u8)
        }
        return out
    }

    private suspend fun tryResolveHhtqPress(hhSlug: String, targetEp: Int): Pair<String, String>? {
        if (hhSlug.isEmpty() || targetEp <= 0) return null
        val watchUrl = "$HHTQ_PRESS_BASE/-$hhSlug/tap-$targetEp-sv1.html"
        val html = try { app.get(watchUrl, referer = "$HHTQ_PRESS_BASE/", timeout = 10).text } catch (_: Throwable) { return null }
        val postId = Regex("\"post_id\"\\s*:\\s*\"?(\\d+)\"?").find(html)?.groupValues?.get(1).orEmpty()
        val epSlug = Regex("\"episode_slug\"\\s*:\\s*\"([^\"]+)\"").find(html)?.groupValues?.get(1).orEmpty()
        val nonce = Regex("<body[^>]+data-nonce=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1).orEmpty()
        if (postId.isEmpty() || epSlug.isEmpty()) return null

        val playerUrl = "$HHTQ_PRESS_BASE/wp-content/themes/haunmovies/player.php" +
            "?episode_slug=${URLEncoder.encode(epSlug, "UTF-8")}&server_id=1&subsv_id=&post_id=$postId&nonce=${URLEncoder.encode(nonce, "UTF-8")}&custom_var="
        val sources = try {
            val pText = app.get(playerUrl, headers = mapOf("X-Requested-With" to "XMLHttpRequest"), referer = watchUrl, timeout = 10).text
            mapper.readTree(pText).path("data").path("sources").asText("").replace("\\/", "/")
        } catch (_: Throwable) {
            return null
        }
        MEDIA_URL_REGEX.find(sources)?.value?.let { return it to "$HHTQ_PRESS_BASE/" }
        var embedUrl = Regex("<iframe[^>]+src=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(sources)?.groupValues?.get(1)?.replace("&amp;", "&") ?: return null
        if (embedUrl.startsWith("//")) embedUrl = "https:$embedUrl"
        val embedHtml = try { app.get(embedUrl, referer = "$HHTQ_PRESS_BASE/", timeout = 12).text } catch (_: Throwable) { return null }
        MEDIA_URL_REGEX.find(embedHtml.replace("\\/", "/"))?.value?.let { return it to "$HHTQ_PRESS_BASE/" }
        val bootMatch = Regex("id=\"stream-bootstrap\"[^>]*>([^<]+)<", RegexOption.IGNORE_CASE).find(embedHtml)
        if (bootMatch != null) {
            try {
                val api = mapper.readTree(bootMatch.groupValues[1]).path("api").asText("")
                if (api.startsWith("http")) {
                    val bootPayload = mapper.writeValueAsString(
                        mapOf("action" to "bootstrap", "referrer" to "$HHTQ_PRESS_BASE/", "frame_origins" to listOf(HHTQ_PRESS_BASE), "request_grant" to true, "playlist_format" to "hls", "pretty_url" to true, "path_chunks" to true, "bootstrap_format" to "json")
                    )
                    val bNode = mapper.readTree(app.post(api, referer = embedUrl, requestBody = bootPayload.toRequestBody(JSON_MEDIA_TYPE), timeout = 12).text)
                    val pre = bNode.path("preissued").path("playlist").asText("").ifEmpty { bNode.path("playlist").asText("") }
                    if (pre.startsWith("http")) return pre to embedUrl
                }
            } catch (_: Throwable) {
            }
        }
        return null
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val watchUrl = fixUrl(data)
        val html = app.get(watchUrl, referer = "$mainUrl/").text
        val cleanHtml = html.replace("\\/", "/")

        var foundAny = false
        val emitted = HashSet<String>()

        suspend fun emitStream(label: String, streamUrl: String, referer: String) {
            if (!emitted.add(streamUrl)) return
            val linkType = if (streamUrl.contains(".mp4", ignoreCase = true)) ExtractorLinkType.VIDEO else ExtractorLinkType.M3U8
            callback.invoke(
                newExtractorLink(
                    source = this.name,
                    name = label,
                    url = streamUrl,
                    type = linkType
                ) {
                    this.referer = referer
                    this.quality = Qualities.P1080.value
                }
            )
            foundAny = true
        }

        // Luồng 1: Direct .m3u8 embedded in episode HTML
        for ((idx, m) in M3U8_REGEX.findAll(cleanHtml).withIndex()) {
            emitStream("HH3D HLS ${idx + 1}", m.value, watchUrl)
        }

        // Luồng 2: PhimAPI & HHTQ Press fallback
        val slugMatch = Regex("/([^/]+)/tap-(\\d+)", RegexOption.IGNORE_CASE).find(watchUrl)
        val hhSlug = slugMatch?.groupValues?.get(1).orEmpty()
        val targetEp = slugMatch?.groupValues?.get(2)?.toIntOrNull() ?: 0
        val hhTitle = Regex("<h1[^>]*>([^<]+)</h1>", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)?.trim()
            ?.replace(Regex("\\s*Tập\\s+.*$", RegexOption.IGNORE_CASE), "")
            ?.trim()
            .orEmpty()

        for ((label, m3u8Url) in resolvePhimApiTracks(hhSlug, hhTitle, targetEp)) {
            emitStream(label, m3u8Url, "$PHIMAPI_BASE/")
        }

        val hhtqStream = tryResolveHhtqPress(hhSlug, targetEp)
        if (hhtqStream != null) {
            emitStream("HHTQ HD", hhtqStream.first, hhtqStream.second)
        }

        return foundAny
    }
}
