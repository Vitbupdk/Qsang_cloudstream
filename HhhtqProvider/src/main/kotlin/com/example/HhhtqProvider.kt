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

class HhhtqProvider : MainAPI() {
    override var mainUrl = "https://hhhtq.team"
    override var name = "HHHTQ"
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
        private val MEDIA_URL_REGEX = Regex("https?://[^\"'\\s<>]+\\.(?:m3u8|mp4)[^\"'\\s<>]*", RegexOption.IGNORE_CASE)
    }

    override val mainPage = mainPageOf(
        "$mainUrl/show/1-----------/" to "Mới Cập Nhật",
        "$mainUrl/show/4-----------/" to "Huyền Huyễn",
        "$mainUrl/show/5-----------/" to "Viễn Tưởng",
        "$mainUrl/show/2-----------/" to "Hiện Đại",
        "$mainUrl/show/3-----------/" to "Đam Mỹ",
        "$mainUrl/show/6-----------/" to "Chiếu Rạp"
    )

    private fun buildPagedUrl(baseUrl: String, page: Int): String {
        if (page <= 1) return baseUrl
        if (baseUrl.contains("/show/")) {
            return baseUrl.replace(Regex("/show/([^/]+)/?$")) { m ->
                val slug = m.groupValues[1]
                var baseSlug = slug.replace(Regex("--------\\d+---$"), "--------")
                if (baseSlug == slug) {
                    baseSlug = slug.replace(Regex("-----------$"), "--------")
                }
                if (baseSlug.contains("--------")) "/show/${baseSlug}$page---/" else "/show/$slug/"
            }
        }
        if (baseUrl.contains("/type/")) {
            val clean = baseUrl.replace(Regex("/page/\\d+/?$"), "").trimEnd('/')
            return "$clean/page/$page/"
        }
        return baseUrl
    }

    private fun cleanCoverUrl(raw: String?): String? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty() || s.contains("loading.png")) return null
        return when {
            s.startsWith("http") -> s
            s.startsWith("//") -> "https:$s"
            else -> fixUrlNull(s)
        }
    }

    private fun extractImgCover(root: Element?): String? {
        if (root == null) return null
        cleanCoverUrl(root.attr("data-original"))?.let { return it }
        cleanCoverUrl(root.attr("data-src"))?.let { return it }
        val styleBg = Regex("url\\((['\"]?)(.*?)\\1\\)", RegexOption.IGNORE_CASE).find(root.attr("style"))?.groupValues?.get(2)
        cleanCoverUrl(styleBg)?.let { return it }

        for (img in root.select("img")) {
            val c = cleanCoverUrl(img.attr("data-src"))
                ?: cleanCoverUrl(img.attr("data-original"))
                ?: cleanCoverUrl(img.attr("src"))
            if (c != null) return c
        }
        root.selectFirst("a.myui-vodlist__thumb")?.let { thumb ->
            val c = cleanCoverUrl(thumb.attr("data-original"))
                ?: cleanCoverUrl(thumb.attr("data-src"))
                ?: cleanCoverUrl(
                    Regex("url\\((['\"]?)(.*?)\\1\\)", RegexOption.IGNORE_CASE)
                        .find(thumb.attr("style"))?.groupValues?.get(2)
                )
            if (c != null) return c
        }
        return null
    }

    private fun toDetailUrl(url: String): String {
        val u = fixUrl(url)
        val mXem = Regex("/xem/(\\d+)-sv\\d+-ep\\d+", RegexOption.IGNORE_CASE).find(u)
        if (mXem != null) return "$mainUrl/phim/${mXem.groupValues[1]}/"
        val mPhim = Regex("/phim/(\\d+)", RegexOption.IGNORE_CASE).find(u)
        if (mPhim != null) return "$mainUrl/phim/${mPhim.groupValues[1]}/"
        return u
    }

    private fun parseCardEl(el: Element): SearchResponse? {
        val a = el.selectFirst("a[href*='/phim/']") ?: el.selectFirst("a[href*='/xem/']") ?: return null
        val href = a.attr("href").trim()
        if (href.isEmpty()) return null
        val link = toDetailUrl(href)

        var title = el.selectFirst("h3 a, h4.title a, .module-item-title, .video-name a")?.let {
            it.text().trim().ifEmpty { it.attr("title").trim() }
        }.orEmpty()
        if (title.isEmpty()) title = a.attr("title").trim().ifEmpty { a.text().trim() }
        if (title.isEmpty()) title = el.selectFirst("img")?.attr("alt")?.trim().orEmpty()
        title = title.replace(Regex("^Xem Phim\\s+", RegexOption.IGNORE_CASE), "").trim()
        if (title.isEmpty() || title.contains("xem thêm", ignoreCase = true)) return null

        val cover = extractImgCover(el)
        val tagText = el.selectFirst(".pic-tag, .module-item-text, .video-serial, .text-muted")?.text()?.trim().orEmpty()
        val epNum = Regex("(\\d+)").find(tagText)?.groupValues?.get(1)?.toIntOrNull()

        return newAnimeSearchResponse(title, link, TvType.Anime) {
            this.posterUrl = cover
            if (epNum != null && epNum > 0) addSub(epNum)
        }
    }

    private fun parseCards(doc: Document, isSearchPage: Boolean, currentPage: Int): Pair<List<SearchResponse>, Boolean> {
        val rows = if (isSearchPage) {
            doc.select("#searchList li").ifEmpty { doc.select(".module-search-item") }
        } else {
            doc.select(".myui-vodlist__box")
                .ifEmpty { doc.select(".module-item") }
                .ifEmpty { doc.select("#searchList li, .module-search-item") }
        }

        val list = mutableListOf<SearchResponse>()
        val seen = HashSet<String>()
        for (row in rows) {
            val item = parseCardEl(row) ?: continue
            if (seen.add(item.url)) list.add(item)
        }

        var hasNext = false
        val next = currentPage + 1
        for (link in doc.select("ul.myui-page a[href], #page a[href], a.page-number[href]")) {
            val href = link.attr("href")
            val m1 = Regex("--------(\\d+)---/?$").find(href)
            val m2 = Regex("/page/(\\d+)/?").find(href)
            if ((m1?.groupValues?.get(1)?.toIntOrNull() == next) || (m2?.groupValues?.get(1)?.toIntOrNull() == next)) {
                hasNext = true
                break
            }
        }
        return list to hasNext
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val url = buildPagedUrl(request.data, page)
        val doc = app.get(url, referer = "$mainUrl/").document
        val (items, hasNext) = parseCards(doc, isSearchPage = false, currentPage = page)
        return newHomePageResponse(request, items, hasNext = hasNext)
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val doc = app.get("$mainUrl/vod/search/?wd=$encoded", referer = "$mainUrl/").document
        return parseCards(doc, isSearchPage = true, currentPage = 1).first
    }

    override suspend fun load(url: String): LoadResponse {
        val detailUrl = toDetailUrl(url)
        val doc = app.get(detailUrl, referer = "$mainUrl/").document

        val rawName = doc.selectFirst("h1.page-title, h1.title")?.text()?.trim()
            ?: doc.selectFirst("meta[property=og:title]")?.attr("content")?.trim()
            ?: throw ErrorLoadingException("Không đọc được tên phim: $detailUrl")

        val title = rawName
            .replace(Regex("\\s*\\|\\s*Hoạt Hình Trung Quốc.*$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\|\\s*HHHTQ.*$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*Tập\\s+\\d+\\s+Server\\s+\\d+.*$", RegexOption.IGNORE_CASE), "")
            .trim()

        val cover = extractImgCover(doc.selectFirst(".video-cover, .myui-content__thumb"))
            ?: cleanCoverUrl(doc.selectFirst("meta[property=og:image]")?.attr("content"))

        val desc = doc.selectFirst(".video-info-content, span.sketch.content, .myui-panel_bd .data p")?.text()?.trim()
            ?: doc.selectFirst("meta[property=og:description], meta[name=description]")?.attr("content")?.trim().orEmpty()

        val statusText = doc.selectFirst("h2.video-subtitle")?.text()?.trim().orEmpty()
        var ongoing = !statusText.contains("full", ignoreCase = true) && !statusText.contains("hoàn", ignoreCase = true)
        val ratio = Regex("(\\d+)\\s*/\\s*(\\d+)").find(statusText)
        if (ratio != null && ratio.groupValues[1] == ratio.groupValues[2]) ongoing = false

        val tags = mutableListOf<String>()
        for (a in doc.select(".video-info-aux a[href], .myui-content__detail a[href*='/type/'], .myui-content__detail a[href*='/show/']")) {
            val t = a.text().trim()
            if (t.isNotEmpty()) tags.add(t)
        }

        val epMap = HashMap<Int, Episode>()
        val links = doc.select("#playlist1 a[href*='/xem/'], #glist-1 a[href*='/xem/'], a[href*='/xem/']")
        for (a in links) {
            val href = a.attr("href").trim()
            val m = Regex("/xem/(\\d+)-sv(\\d+)-ep(\\d+)/?", RegexOption.IGNORE_CASE).find(href) ?: continue
            val epNum = m.groupValues[3].toIntOrNull() ?: continue
            if (epNum <= 0 || epMap.containsKey(epNum)) continue

            val rawText = a.text().trim()
            val epName = if (rawText.isNotEmpty() && !rawText.all { it.isDigit() } && !rawText.contains("xem phim", ignoreCase = true)) {
                rawText
            } else {
                "Tập $epNum"
            }
            epMap[epNum] = newEpisode(fixUrl(href)) {
                this.name = epName
                this.episode = epNum
            }
        }

        val episodes = epMap.entries.sortedBy { it.key }.map { it.value }

        return newAnimeLoadResponse(title, detailUrl, TvType.Anime) {
            this.posterUrl = cover
            this.plot = desc
            this.tags = tags.distinct()
            this.showStatus = if (ongoing) ShowStatus.Ongoing else ShowStatus.Completed
            if (episodes.isNotEmpty()) addEpisodes(DubStatus.Subbed, episodes)
        }
    }

    // --- Dailymotion, Archive.org & MacCMS player_aaaa Resolvers ---

    private fun extractPlayerUrl(html: String): String {
        val pm = Regex("var\\s+player_aaaa\\s*=\\s*\\{[\\s\\S]*?\\}", RegexOption.IGNORE_CASE).find(html)?.value ?: return ""
        return Regex("\"url\"\\s*:\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE)
            .find(pm)?.groupValues?.get(1)?.replace("\\/", "/").orEmpty()
    }

    private suspend fun resolveDailymotionM3u8(embedUrl: String): String? {
        val vid = Regex("[?&]video=([a-zA-Z0-9]+)", RegexOption.IGNORE_CASE).find(embedUrl)?.groupValues?.get(1)
            ?: Regex("dailymotion\\.com/(?:embed/)?video/([a-zA-Z0-9]+)", RegexOption.IGNORE_CASE).find(embedUrl)?.groupValues?.get(1)
            ?: Regex("dai\\.ly/([a-zA-Z0-9]+)", RegexOption.IGNORE_CASE).find(embedUrl)?.groupValues?.get(1)
            ?: return null
        return try {
            val text = app.get("https://www.dailymotion.com/player/metadata/video/$vid", referer = "$mainUrl/", timeout = 15).text
            val autoArr = mapper.readTree(text).path("qualities").path("auto")
            if (autoArr.isArray && autoArr.size() > 0) {
                autoArr[0].path("url").asText("").takeIf { it.startsWith("http") }
            } else null
        } catch (_: Throwable) {
            null
        }
    }

    private suspend fun resolveArchiveMp4(embedUrl: String): String? {
        val itemId = Regex("archive\\.org/embed/([^/?#&\"']+)", RegexOption.IGNORE_CASE).find(embedUrl)?.groupValues?.get(1)
            ?: return null
        return try {
            val text = app.get("https://archive.org/metadata/$itemId", referer = "$mainUrl/", timeout = 15).text
            val files = mapper.readTree(text).path("files")
            if (files.isArray) {
                for (f in files) {
                    val fname = f.path("name").asText("")
                    if (fname.endsWith(".mp4", ignoreCase = true)) {
                        val enc = URLEncoder.encode(fname, "UTF-8").replace("%2F", "/")
                        return "https://archive.org/download/$itemId/$enc"
                    }
                }
            }
            null
        } catch (_: Throwable) {
            null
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

    private fun phimApiTitleMatches(candidateName: String, candidateSlug: String, hhTitle: String): Boolean {
        val cNorm = normTitle(candidateName)
        val hNorm = normTitle(hhTitle)
        if (cNorm.isNotEmpty() && hNorm.isNotEmpty() && cNorm == hNorm) return true
        val slugified = hNorm.replace(" ", "-")
        return slugified.isNotEmpty() && (candidateSlug == slugified || candidateSlug == "$slugified-hoat-hinh")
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

    private suspend fun resolvePhimApiTracks(hhTitle: String, targetEp: Int): List<Pair<String, String>> {
        if (hhTitle.isEmpty() || targetEp <= 0) return emptyList()
        val searchJson = fetchJsonTree("$PHIMAPI_BASE/v1/api/tim-kiem?keyword=${URLEncoder.encode(hhTitle, "UTF-8")}")
        val items = searchJson?.path("data")?.path("items") ?: return emptyList()
        var detail: JsonNode? = null
        if (items.isArray) {
            for (item in items) {
                val cSlug = item.path("slug").asText("")
                val cName = item.path("name").asText("")
                if (phimApiTitleMatches(cName, cSlug, hhTitle)) {
                    val fetched = fetchJsonTree("$PHIMAPI_BASE/phim/${URLEncoder.encode(cSlug, "UTF-8")}")
                    if (fetched != null && fetched.path("status").asBoolean(false)) {
                        detail = fetched
                        break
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
        val doc = app.get(watchUrl, referer = "$mainUrl/").document
        val m = Regex("/xem/(\\d+)-sv(\\d+)-ep(\\d+)/?", RegexOption.IGNORE_CASE).find(watchUrl)
        val movieId = m?.groupValues?.get(1).orEmpty()
        val currentSv = m?.groupValues?.get(2)?.toIntOrNull() ?: 1
        val epNum = m?.groupValues?.get(3)?.toIntOrNull() ?: 0

        val svUrls = LinkedHashMap<Int, String>()
        svUrls[currentSv] = watchUrl
        if (movieId.isNotEmpty() && epNum > 0) {
            for (a in doc.select(".server-list a[href*='/xem/'], a[href*='/xem/$movieId-sv']")) {
                val href = a.attr("href").trim()
                val sm = Regex("/xem/$movieId-sv(\\d+)-ep$epNum/?$", RegexOption.IGNORE_CASE).find(href) ?: continue
                val sv = sm.groupValues[1].toIntOrNull() ?: continue
                svUrls.putIfAbsent(sv, fixUrl(href))
            }
        }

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

        // Luồng 1: MacCMS player_aaaa (Direct .m3u8/.mp4, Dailymotion HLS, Archive.org MP4, Cloudstream loadExtractor)
        for ((sv, svUrl) in svUrls.entries.sortedBy { it.key }) {
            val html = if (svUrl == watchUrl) doc.html() else try { app.get(svUrl, referer = "$mainUrl/", timeout = 12).text } catch (_: Throwable) { continue }
            val videoUrl = extractPlayerUrl(html)
            if (videoUrl.isEmpty()) continue
            val label = "HHHTQ Server $sv"

            when {
                Regex("\\.(m3u8|mp4)(\\?|$)", RegexOption.IGNORE_CASE).containsMatchIn(videoUrl) ||
                    videoUrl.contains("bysezejataos.com/", ignoreCase = true) -> {
                    emitStream(label, videoUrl, svUrl)
                }
                videoUrl.contains("dailymotion.com", ignoreCase = true) || videoUrl.contains("dai.ly", ignoreCase = true) -> {
                    resolveDailymotionM3u8(videoUrl)?.let { emitStream("$label (Dailymotion)", it, "https://www.dailymotion.com/") }
                }
                videoUrl.contains("archive.org/embed/", ignoreCase = true) -> {
                    resolveArchiveMp4(videoUrl)?.let { emitStream("$label (Archive MP4)", it, "https://archive.org/") }
                }
                else -> {
                    MEDIA_URL_REGEX.find(videoUrl)?.value?.let {
                        emitStream(label, it, svUrl)
                    } ?: run {
                        if (loadExtractor(videoUrl, svUrl, subtitleCallback, callback)) foundAny = true
                    }
                }
            }
        }

        // Luồng 2: PhimAPI & HHTQ Press HLS fallback
        val hhTitle = doc.selectFirst("h1.page-title, h1.title")?.text()?.trim()
            ?.replace(Regex("\\s*\\|\\s*Hoạt Hình Trung Quốc.*$", RegexOption.IGNORE_CASE), "")
            ?.replace(Regex("\\s*\\|\\s*HHHTQ.*$", RegexOption.IGNORE_CASE), "")
            ?.replace(Regex("\\s*Tập\\s+\\d+.*$", RegexOption.IGNORE_CASE), "")
            ?.trim()
            .orEmpty()
        val hhSlug = normTitle(hhTitle).replace(" ", "-")

        for ((label, m3u8Url) in resolvePhimApiTracks(hhTitle, epNum)) {
            emitStream(label, m3u8Url, "$PHIMAPI_BASE/")
        }

        val hhtqStream = tryResolveHhtqPress(hhSlug, epNum)
        if (hhtqStream != null) {
            emitStream("HHTQ HD", hhtqStream.first, hhtqStream.second)
        }

        return foundAny
    }
}
