package com.example

import android.util.Base64
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLEncoder
import java.text.Normalizer

class Yanhh3dProvider : MainAPI() {
    override var mainUrl = "https://yanhh3d.baby"
    override var name = "YanHH3D"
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

        private val EXCLUDED_PATH_REGEX = Regex(
            "^/(moi-cap-nhat|dang-chieu|hoan-thanh|hoat-hinh-ai|hoat-hinh-2d|hoat-hinh-3d|hoat-hinh-4k|phim-le|the-loai|login|user|css|js|storage|vendor|search|ajax)"
        )
        private val SINGLE_SEGMENT_PATH_REGEX = Regex("^/[^/?#]+/?$")
        private val MEDIA_URL_REGEX = Regex("https?://[^\"'\\s<>]+\\.(?:m3u8|mp4)[^\"'\\s<>]*", RegexOption.IGNORE_CASE)
    }

    override val mainPage = mainPageOf(
        "$mainUrl/moi-cap-nhat" to "Mới Cập Nhật",
        "$mainUrl/dang-chieu" to "Đang Chiếu",
        "$mainUrl/hoan-thanh" to "Hoàn Thành",
        "$mainUrl/hoat-hinh-ai" to "Hoạt Hình AI",
        "$mainUrl/hoat-hinh-3d" to "Hoạt Hình 3D",
        "$mainUrl/phim-le" to "Phim Lẻ"
    )

    private fun buildPageUrl(baseUrl: String, page: Int): String {
        if (page <= 1) return baseUrl
        val qIdx = baseUrl.indexOf('?')
        val pathPart = if (qIdx != -1) baseUrl.substring(0, qIdx) else baseUrl
        val queryPart = if (qIdx != -1) baseUrl.substring(qIdx + 1) else ""
        val params = queryPart.split("&").filter { it.isNotEmpty() && !it.startsWith("page=") }.toMutableList()
        params.add("page=$page")
        return "$pathPart?${params.joinToString("&")}"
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

    private fun parseFilmCard(item: Element): SearchResponse? {
        val nameLink = item.selectFirst(".film-name a") ?: item.selectFirst("a.film-poster-ahref") ?: return null
        val img = item.selectFirst("img.film-poster-img") ?: item.selectFirst("img")
        val title = nameLink.attr("title").trim()
            .ifEmpty { nameLink.text().trim() }
            .ifEmpty { img?.attr("alt")?.trim().orEmpty() }
            .ifEmpty { return null }

        val href = nameLink.attr("href").trim()
            .ifEmpty { item.selectFirst("a.film-poster-ahref")?.attr("href")?.trim().orEmpty() }
            .ifEmpty { return null }

        val link = fixUrl(href).trimEnd('/')
        val path = link.replace(Regex("^https?://[^/]+", RegexOption.IGNORE_CASE), "")
        if (!SINGLE_SEGMENT_PATH_REGEX.matches(path)) return null
        if (EXCLUDED_PATH_REGEX.containsMatchIn(path)) return null

        val cover = img?.let {
            unwrapCover(it.attr("data-src").ifEmpty { it.attr("data-original").ifEmpty { it.attr("src") } })
        }

        val rateText = item.selectFirst(".tick-rate")?.text()?.trim().orEmpty()
        val dubText = item.selectFirst(".tick-dub")?.text()?.trim().orEmpty()
        val epNum = Regex("(\\d+)").find(rateText)?.groupValues?.get(1)?.toIntOrNull()
        val isDub = dubText.contains("TM", ignoreCase = true) ||
            dubText.contains("thuyết minh", ignoreCase = true)

        return newAnimeSearchResponse(title, link, TvType.Anime) {
            this.posterUrl = cover
            if (epNum != null && epNum > 0) {
                if (isDub) addDub(epNum) else addSub(epNum)
            }
        }
    }

    private fun parseListDoc(doc: Document, currentPage: Int): Pair<List<SearchResponse>, Boolean> {
        val items = mutableListOf<SearchResponse>()
        val seen = HashSet<String>()
        for (card in doc.select(".flw-item")) {
            val item = parseFilmCard(card) ?: continue
            if (seen.add(item.url)) items.add(item)
        }
        var maxPage = currentPage
        for (link in doc.select("ul.pagination a[href*='page=']")) {
            val m = Regex("[?&]page=(\\d+)").find(link.attr("href")) ?: continue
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
        val apiUrl = "$mainUrl/ajax/search/suggest?ajaxSearch=1&keysearch=$encoded"
        val json = try {
            val text = app.get(apiUrl, headers = mapOf("Accept" to "application/json"), referer = "$mainUrl/", timeout = 12).text
            mapper.readTree(text)
        } catch (_: Throwable) {
            null
        }
        val html = json?.path("data")?.asText("").orEmpty()
        if (html.isBlank()) return emptyList()

        val frag = Jsoup.parseBodyFragment(html, mainUrl)
        val items = mutableListOf<SearchResponse>()
        val seen = HashSet<String>()
        for (li in frag.select("li")) {
            val a = li.selectFirst("a[href]") ?: continue
            val href = a.attr("href").trim().replace("\\/", "/")
            if (href.isEmpty()) continue
            val link = fixUrl(href).trimEnd('/')
            if (!seen.add(link)) continue
            val title = a.attr("title").trim().ifEmpty { a.text().trim() }
            if (title.isEmpty()) continue
            val img = li.selectFirst("img")
            val cover = unwrapCover(img?.attr("src")?.replace("\\/", "/"))
            items.add(
                newAnimeSearchResponse(title, link, TvType.Anime) {
                    this.posterUrl = cover
                }
            )
        }
        return items
    }

    private fun episodeNumber(s: String): Int {
        val m = Regex("tap-(\\d+)", RegexOption.IGNORE_CASE).find(s)
            ?: Regex("Tập\\s*(\\d+)", RegexOption.IGNORE_CASE).find(s)
            ?: Regex("(\\d+)").find(s)
        return m?.groupValues?.get(1)?.toIntOrNull() ?: 0
    }

    private fun toDetailUrl(url: String): String {
        val clean = fixUrl(url).trimEnd('/')
        val mSever2 = Regex("^(https?://[^/]+)/sever2/([^/]+)/tap-\\d+", RegexOption.IGNORE_CASE).find(clean)
        if (mSever2 != null) return "${mSever2.groupValues[1]}/${mSever2.groupValues[2]}"
        val mWatch = Regex("^(https?://[^/]+)/([^/]+)/tap-\\d+", RegexOption.IGNORE_CASE).find(clean)
        if (mWatch != null) return "${mWatch.groupValues[1]}/${mWatch.groupValues[2]}"
        return clean
    }

    private fun parseWatchEpisodes(doc: Document, selector: String): List<Episode> {
        val out = mutableListOf<Pair<Int, Episode>>()
        val seen = HashSet<String>()
        for (a in doc.select(selector)) {
            val href = a.attr("href").trim()
            if (href.isEmpty()) continue
            val fullUrl = fixUrl(href)
            if (!seen.add(fullUrl)) continue
            val num = episodeNumber(a.attr("title")).takeIf { it > 0 }
                ?: episodeNumber(a.text()).takeIf { it > 0 }
                ?: episodeNumber(fullUrl)
            val epName = if (num > 0) "Tập $num" else a.text().trim().ifEmpty { "Tập Full" }
            out.add(
                num to newEpisode(fullUrl) {
                    this.name = epName
                    if (num > 0) this.episode = num
                }
            )
        }
        out.sortBy { it.first }
        return out.map { it.second }
    }

    override suspend fun load(url: String): LoadResponse {
        val detailUrl = toDetailUrl(url)
        val doc = app.get(detailUrl, referer = "$mainUrl/").document

        val rawName = (doc.selectFirst("h1.film-name") ?: doc.selectFirst("h1"))?.text()?.trim()
            ?: doc.selectFirst("meta[property=og:title]")?.attr("content")?.trim()
            ?: throw ErrorLoadingException("Không đọc được tên phim: $detailUrl")

        val title = rawName
            .replace(Regex("\\s*-\\s*YanHH3D.*$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\|\\s*YanHH3D.*$", RegexOption.IGNORE_CASE), "")
            .trim()

        var cover = doc.selectFirst("img.film-poster-img")?.let {
            unwrapCover(it.attr("data-src").ifEmpty { it.attr("data-original").ifEmpty { it.attr("src") } })
        }
        if (cover == null) {
            val style = doc.selectFirst(".anis-cover")?.attr("style").orEmpty()
            val sm = Regex("url\\(['\"]?([^'\")]+)['\"]?\\)", RegexOption.IGNORE_CASE).find(style)
            if (sm != null) cover = unwrapCover(sm.groupValues[1])
        }
        if (cover == null) {
            cover = unwrapCover(doc.selectFirst("meta[property=og:image]")?.attr("content"))
        }

        val desc = doc.selectFirst("meta[property=og:description], meta[name=description]")?.attr("content")?.trim().orEmpty()

        var ongoing = true
        val tickText = doc.selectFirst(".tick-rate")?.text()?.trim().orEmpty()
        val ratio = Regex("(\\d+)\\s*/\\s*(\\d+)").find(tickText)
        if (ratio != null) {
            val cur = ratio.groupValues[1].toIntOrNull() ?: 0
            val tot = ratio.groupValues[2].toIntOrNull() ?: 0
            if (tot > 0 && cur >= tot) ongoing = false
        }

        val tags = mutableListOf<String>()
        for (sc in doc.select("script[type=application/ld+json]")) {
            val raw = sc.html()
            if (!raw.contains("TVSeries")) continue
            try {
                val node = mapper.readTree(raw)
                val genreNode = node.path("genre")
                if (genreNode.isArray) {
                    for (g in genreNode) {
                        val gs = g.asText("").trim()
                        if (gs.isNotEmpty()) tags.add(gs)
                    }
                }
            } catch (_: Throwable) {
            }
        }

        var watchUrl = doc.selectFirst("a.btn-play")?.attr("href")?.trim().orEmpty()
        if (watchUrl.isEmpty()) {
            watchUrl = doc.select(".item-list a[href*='/tap-']").firstOrNull()?.attr("href")?.trim().orEmpty()
        }

        var dubEpisodes = emptyList<Episode>()
        var subEpisodes = emptyList<Episode>()
        if (watchUrl.isNotEmpty()) {
            val wDoc = try {
                app.get(fixUrl(watchUrl), referer = detailUrl).document
            } catch (_: Throwable) {
                null
            }
            if (wDoc != null) {
                dubEpisodes = parseWatchEpisodes(wDoc, "#top-comment a.ssl-item")
                subEpisodes = parseWatchEpisodes(wDoc, "#new-comment a.ssl-item")
            }
        }

        if (dubEpisodes.isEmpty() && subEpisodes.isEmpty() && watchUrl.isNotEmpty()) {
            val fullWatch = fixUrl(watchUrl)
            val num = episodeNumber(fullWatch)
            val fallbackEp = newEpisode(fullWatch) {
                this.name = if (num > 0) "Tập $num" else "Tập 1"
                if (num > 0) this.episode = num
            }
            dubEpisodes = listOf(fallbackEp)
        }

        return newAnimeLoadResponse(title, detailUrl, TvType.Anime) {
            this.posterUrl = cover
            this.plot = desc
            this.tags = tags.distinct()
            this.showStatus = if (ongoing) ShowStatus.Ongoing else ShowStatus.Completed
            if (subEpisodes.isNotEmpty()) addEpisodes(DubStatus.Subbed, subEpisodes)
            if (dubEpisodes.isNotEmpty()) addEpisodes(DubStatus.Dubbed, dubEpisodes)
        }
    }

    // --- Streamrpt1 & Play-FB-V8 Decoders ---

    private suspend fun resolveStreamrptPlayer(playerUrl: String, referer: String): Pair<String, String>? {
        val html = try {
            app.get(playerUrl, referer = referer, timeout = 15).text
        } catch (_: Throwable) {
            return null
        }
        val b64 = Regex("data-obf=\"([^\"]+)\"", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)
            ?: return null
        return try {
            val decoded = String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8)
            val obj = mapper.readTree(decoded)
            val pU = obj.path("pU").asText("").trim()
            if (pU.startsWith("http")) pU to referer else null
        } catch (_: Throwable) {
            null
        }
    }

    private suspend fun resolveFbPlayer(playUrl: String, referer: String): Pair<String, String>? {
        val html = try {
            app.get(playUrl, referer = referer, timeout = 15).text
        } catch (_: Throwable) {
            return null
        }
        val mp4 = Regex("var\\s+cccc\\s*=\\s*\"([^\"]+\\.mp4[^\"]*)\"", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)?.replace("&amp;", "&")
            ?: return null
        return if (mp4.startsWith("http")) mp4 to playUrl else null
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
        if (cNorm.isEmpty() || hNorm.isEmpty()) return false
        return cNorm == hNorm
    }

    private suspend fun fetchJsonTree(url: String, referer: String = "$PHIMAPI_BASE/"): JsonNode? {
        return try {
            val text = app.get(url, headers = mapOf("Accept" to "application/json"), referer = referer, timeout = 8).text
            if (text.isBlank()) null else mapper.readTree(text)
        } catch (_: Throwable) {
            null
        }
    }

    private fun findPhimApiEpisodeLink(serverData: JsonNode, targetEp: Int, isFull: Boolean): String? {
        if (!serverData.isArray || serverData.size() == 0) return null
        if (isFull) {
            for (ep in serverData) {
                val m3u8 = ep.path("link_m3u8").asText("").trim()
                if (m3u8.isEmpty()) continue
                val fSlug = ep.path("slug").asText("").lowercase()
                if (fSlug == "full" || serverData.size() == 1) return m3u8
            }
            return null
        }
        if (targetEp <= 0) return null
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

    private suspend fun resolvePhimApiTracks(
        hhSlug: String,
        hhTitle: String,
        targetEp: Int,
        isFull: Boolean,
        preferDub: Boolean
    ): List<Pair<String, String>> {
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

        val primary = mutableListOf<Pair<String, String>>()
        val secondary = mutableListOf<Pair<String, String>>()
        val seen = HashSet<String>()
        for (grp in episodes) {
            val m3u8 = findPhimApiEpisodeLink(grp.path("server_data"), targetEp, isFull) ?: continue
            if (!m3u8.startsWith("http") || !seen.add(m3u8)) continue
            val rawServer = grp.path("server_name").asText("").trim().removePrefix("#").trim()
            val lower = rawServer.lowercase()
            val isDub = lower.contains("thuyết minh") || lower.contains("lồng tiếng")
            val label = "PhimAPI HLS (${rawServer.ifEmpty { if (isDub) "Thuyết Minh" else "Vietsub" }})"
            if ((preferDub && isDub) || (!preferDub && !isDub)) {
                primary.add(label to m3u8)
            } else {
                secondary.add(label to m3u8)
            }
        }
        return primary + secondary
    }

    private suspend fun tryResolveHhtqPress(hhSlug: String, targetEp: Int): Pair<String, String>? {
        if (hhSlug.isEmpty() || targetEp <= 0) return null
        val watchUrl = "$HHTQ_PRESS_BASE/-$hhSlug/tap-$targetEp-sv1.html"
        val html = try {
            app.get(watchUrl, referer = "$HHTQ_PRESS_BASE/", timeout = 10).text
        } catch (_: Throwable) {
            return null
        }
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
        val doc = app.get(watchUrl, referer = "$mainUrl/").document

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

        // Luồng 1: YanHH3D a.btn3dsv[data-src] (streamrpt1 data-obf -> pU, play-fb-v8 -> var cccc)
        for ((idx, btn) in doc.select("a.btn3dsv[data-src]").withIndex()) {
            val src = btn.attr("data-src").trim()
            if (src.isEmpty()) continue
            val label = btn.text().trim().ifEmpty { "Server ${idx + 1}" }
            val resolved = if (src.contains("play-fb-v8", ignoreCase = true)) {
                resolveFbPlayer(fixUrl(src), watchUrl)
            } else {
                resolveStreamrptPlayer(fixUrl(src), watchUrl)
            }
            if (resolved != null) {
                emitStream(label, resolved.first, resolved.second)
            }
        }

        // Luồng 2: PhimAPI & HHTQ Press fallback
        val mSever2 = Regex("/sever2/([^/]+)/tap-(\\d+)", RegexOption.IGNORE_CASE).find(watchUrl)
        val mNormal = Regex("/([^/]+)/tap-(\\d+)", RegexOption.IGNORE_CASE).find(watchUrl)
        val hhSlug = mSever2?.groupValues?.get(1) ?: mNormal?.groupValues?.get(1).orEmpty()
        val targetEp = (mSever2?.groupValues?.get(2) ?: mNormal?.groupValues?.get(2))?.toIntOrNull() ?: 0
        val preferDub = !watchUrl.contains("/sever2/", ignoreCase = true)
        val hhTitle = (doc.selectFirst("h1.film-name") ?: doc.selectFirst("h1"))?.text()?.trim().orEmpty()
            .replace(Regex("\\s*Tập\\s+.*$", RegexOption.IGNORE_CASE), "")
            .trim()

        for ((label, m3u8Url) in resolvePhimApiTracks(hhSlug, hhTitle, targetEp, targetEp == 0, preferDub)) {
            emitStream(label, m3u8Url, "$PHIMAPI_BASE/")
        }

        val hhtqStream = tryResolveHhtqPress(hhSlug, targetEp)
        if (hhtqStream != null) {
            emitStream("HHTQ HD", hhtqStream.first, hhtqStream.second)
        }

        return foundAny
    }
}
