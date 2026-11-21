package com.example

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.*
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLEncoder
import java.text.Normalizer

class HhtqVietsubProvider : MainAPI() {
    override var mainUrl = "https://hhtq.press"
    override var name = "HHTQ Vietsub"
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
        private const val TENMIENPHU_REFERER = "https://tenmienphu68.lol/"
        private val mapper = jacksonObjectMapper()
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private val EXCLUDED_PATH_REGEX = Regex(
            "^/(last-update|completed|az-list|country|release|search|moi-cap-nhat|top-xem-nhieu|hoan-thanh|lich-chieu|lich-su|bookmark|category|tag|page|wp-|dang-ky|sitemap|player)"
        )
        private val SINGLE_SEGMENT_PATH_REGEX = Regex("^/[^/?#]+/?$")
        private val WATCH_URL_REGEX = Regex("^(https?://[^/]+)/-([^/]+)/[^/]+$", RegexOption.IGNORE_CASE)
        private val WATCH_PARTS_REGEX = Regex("/-([^/]+)/([^/?.]+?)(?:-sv(\\d+))?\\.html", RegexOption.IGNORE_CASE)
        private val PAGE_NUM_REGEX = Regex("/page/(\\d+)(?:/|\\?|$)")
        private val MEDIA_URL_REGEX = Regex("https?://[^\"'\\s<>]+\\.(?:m3u8|mp4)[^\"'\\s<>]*", RegexOption.IGNORE_CASE)
    }

    override val mainPage = mainPageOf(
        "$mainUrl/last-update" to "Mới Cập Nhật",
        "$mainUrl/completed" to "Hoàn Thành",
        "$mainUrl/az-list" to "Danh Sách",
        "$mainUrl/country/trung-quoc" to "Trung Quốc",
        "$mainUrl/release/2026" to "2026",
        "$mainUrl/release/2024" to "2024",
        "$mainUrl/release/2023" to "2023"
    )

    private fun buildPageUrl(baseUrl: String, page: Int): String {
        if (page <= 1) return baseUrl
        val qIdx = baseUrl.indexOf('?')
        val pathPart = (if (qIdx != -1) baseUrl.substring(0, qIdx) else baseUrl)
            .replace(Regex("/page/\\d+/?$"), "")
            .trimEnd('/')
        val queryPart = if (qIdx != -1) baseUrl.substring(qIdx) else ""
        return "$pathPart/page/$page$queryPart"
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

    private fun parseFilmCard(a: Element): SearchResponse? {
        val href = a.attr("href").trim()
        if (href.isEmpty()) return null
        val path = href.replace(Regex("^https?://[^/]+", RegexOption.IGNORE_CASE), "")
        if (!SINGLE_SEGMENT_PATH_REGEX.matches(path)) return null
        if (EXCLUDED_PATH_REGEX.containsMatchIn(path)) return null

        val img = a.selectFirst("img.film-poster-img") ?: a.selectFirst("img")
        val title = a.selectFirst("h2.entry-title")?.text()?.trim().takeUnless { it.isNullOrEmpty() }
            ?: a.attr("title").trim().takeUnless { it.isEmpty() }
            ?: img?.attr("alt")?.trim().takeUnless { it.isNullOrEmpty() }
            ?: return null

        val cover = img?.let {
            unwrapCover(
                it.attr("data-src").ifEmpty { it.attr("data-original").ifEmpty { it.attr("src") } }
            )
        }

        val statusText = a.selectFirst("span.status")?.text()?.trim().orEmpty()
        val epText = a.selectFirst("span.episode")?.text()?.trim().orEmpty()
        val epNum = Regex("(\\d+)").find(epText.ifEmpty { statusText })?.groupValues?.get(1)?.toIntOrNull()
        val isDub = statusText.contains("thuyết minh", ignoreCase = true) ||
            epText.contains("thuyết minh", ignoreCase = true)

        return newAnimeSearchResponse(title, fixUrl(href).trimEnd('/'), TvType.Anime) {
            this.posterUrl = cover
            if (epNum != null && epNum > 0) {
                if (isDub) addDub(epNum) else addSub(epNum)
            }
        }
    }

    private fun parseListDoc(doc: Document, currentPage: Int): Pair<List<SearchResponse>, Boolean> {
        val items = mutableListOf<SearchResponse>()
        val seen = HashSet<String>()
        for (card in doc.select("a.halim-thumb")) {
            val item = parseFilmCard(card) ?: continue
            if (seen.add(item.url)) {
                items.add(item)
            }
        }
        var maxPage = currentPage
        for (link in doc.select("ul.page-numbers a[href], .page-numbers a[href], a[href*='/page/']")) {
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
        val encoded = URLEncoder.encode(query.trim(), "UTF-8").replace("+", "%20")
        val url = "$mainUrl/search/$encoded"
        val doc = app.get(url, referer = "$mainUrl/").document
        return parseListDoc(doc, 1).first
    }

    private fun toDetailUrl(url: String): String {
        val clean = fixUrl(url).trimEnd('/')
        val m = WATCH_URL_REGEX.find(clean)
        return if (m != null) "${m.groupValues[1]}/${m.groupValues[2]}" else clean
    }

    private fun episodeSortKey(epAttr: String, text: String): Double {
        val mDec = Regex("tap-(\\d+)-(\\d+)", RegexOption.IGNORE_CASE).find(epAttr)
        if (mDec != null) {
            return "${mDec.groupValues[1]}.${mDec.groupValues[2]}".toDoubleOrNull() ?: 0.0
        }
        val m = Regex("tap-(\\d+)", RegexOption.IGNORE_CASE).find(epAttr)
            ?: Regex("Tập\\s*(\\d+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE).find(text)
            ?: Regex("(\\d+)").find(epAttr)
            ?: Regex("(\\d+(?:\\.\\d+)?)").find(text)
        return m?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
    }

    private fun episodeNumber(s: String): Int {
        val m = Regex("tap-(\\d+)", RegexOption.IGNORE_CASE).find(s)
            ?: Regex("Tập\\s*(\\d+)", RegexOption.IGNORE_CASE).find(s)
            ?: Regex("(\\d+)").find(s)
        return m?.groupValues?.get(1)?.toIntOrNull() ?: 0
    }

    private fun hhtqCfgField(html: String, key: String): String {
        val mStr = Regex("\"$key\"\\s*:\\s*\"([^\"]*)\"").find(html)
        if (mStr != null) return mStr.groupValues[1].replace("\\/", "/")
        val mNum = Regex("\"$key\"\\s*:\\s*(\\d+)").find(html)
        return mNum?.groupValues?.get(1).orEmpty()
    }

    override suspend fun load(url: String): LoadResponse {
        val detailUrl = toDetailUrl(url)
        val doc = app.get(detailUrl, referer = "$mainUrl/").document
        val rawHtml = doc.html()

        val rawName = (doc.selectFirst("h1.entry-title") ?: doc.selectFirst("h1"))?.text()?.trim()
            ?: doc.selectFirst("meta[property=og:title]")?.attr("content")?.trim()
            ?: throw ErrorLoadingException("Không đọc được tên phim: $detailUrl")

        val title = rawName
            .replace(Regex("\\s*-\\s*Hoạt Hình 3D.*$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\|\\s*HHTQ.*$", RegexOption.IGNORE_CASE), "")
            .trim()

        val cover = unwrapCover(doc.selectFirst("meta[property=og:image]")?.attr("content"))
            ?: doc.selectFirst("img.film-poster-img, img.wp-post-image")?.let {
                unwrapCover(it.attr("data-src").ifEmpty { it.attr("data-original").ifEmpty { it.attr("src") } })
            }

        val origTitle = doc.selectFirst("h2.org_title, p.org_title")?.text()?.trim().orEmpty()

        val descParts = doc.select(".halim-entry-box article p")
            .ifEmpty { doc.select(".entry-content p") }
            .mapNotNull { it.text().trim().takeIf { t -> t.isNotEmpty() } }
        val desc = descParts.joinToString("\n\n").ifEmpty {
            doc.selectFirst("meta[property=og:description], meta[name=description]")?.attr("content")?.trim().orEmpty()
        }

        val latest = doc.selectFirst(".hh3d-new-ep .new-ep, .last-eps")?.text()?.trim().orEmpty()
        var status = ""
        for (el in doc.select(".hh3d-info")) {
            val label = el.selectFirst("> div")?.text()?.trim().orEmpty()
            val full = el.text().trim()
            val value = if (label.isNotEmpty() && full.startsWith(label)) {
                full.substring(label.length).trim()
            } else full
            if (label.contains("Tình trạng")) status = value
        }

        val lowerStatus = status.lowercase()
        val lowerLatest = latest.lowercase()
        var ongoing = !lowerStatus.contains("hoàn") && !lowerLatest.contains("hoàn")
        if (ongoing && !lowerStatus.contains("đang")) {
            val ratio = Regex("(\\d+)\\s*/\\s*(\\d+)").find(latest)
            if (ratio != null) {
                val curEp = ratio.groupValues[1].toIntOrNull() ?: 0
                val totalEp = ratio.groupValues[2].toIntOrNull() ?: 0
                if (totalEp > 1 && curEp == totalEp) ongoing = false
            }
        }

        val tags = doc.select(".the_tag_list a, .list_cate a[href*='/category/']")
            .mapNotNull { it.text().trim().takeIf { t -> t.isNotEmpty() } }
            .distinct()

        val subEpisodes = mutableListOf<Episode>()
        val dubEpisodes = mutableListOf<Episode>()
        val seenEpUrl = HashSet<String>()

        data class RawEp(val sortKey: Double, val idx: Int, val epTitle: String, val epNum: Int?, val fullUrl: String)

        fun collectEpisodesFromElements(elements: List<Element>, isDub: Boolean) {
            val numbered = mutableListOf<RawEp>()
            val specials = mutableListOf<RawEp>()

            elements.forEachIndexed { idx, a ->
                val href = a.attr("href").trim()
                if (href.isEmpty()) return@forEachIndexed
                val fullUrl = fixUrl(href)
                if (!seenEpUrl.add(fullUrl)) return@forEachIndexed

                val epAttr = a.attr("data-ep").trim()
                    .ifEmpty { a.selectFirst("[data-episode-slug]")?.attr("data-episode-slug")?.trim().orEmpty() }
                    .ifEmpty { WATCH_PARTS_REGEX.find(fullUrl)?.groupValues?.get(2).orEmpty() }
                val rawText = a.text().trim()
                val key = episodeSortKey(epAttr, rawText)
                val epName = if (key > 0.0) {
                    if (key % 1.0 == 0.0) "Tập ${key.toInt()}" else rawText.ifEmpty { "Tập $key" }
                } else {
                    rawText.ifEmpty { "Tập Full" }
                }
                val epNumInt = if (key > 0.0) key.toInt() else null

                if (key > 0.0) {
                    numbered.add(RawEp(key, idx, epName, epNumInt, fullUrl))
                } else {
                    specials.add(RawEp(0.0, idx, epName, null, fullUrl))
                }
            }

            numbered.sortWith(compareBy<RawEp> { it.sortKey }.thenByDescending { it.idx })
            val targetList = if (isDub) dubEpisodes else subEpisodes
            for (ep in numbered) {
                targetList.add(newEpisode(ep.fullUrl) {
                    this.name = ep.epTitle
                    this.episode = ep.epNum
                })
            }
            for (ep in specials.reversed()) {
                targetList.add(newEpisode(ep.fullUrl) {
                    this.name = ep.epTitle
                })
            }
        }

        val postId = hhtqCfgField(rawHtml, "post_id")
        val ajaxUrl = hhtqCfgField(rawHtml, "ajax_url")
            .ifEmpty { "$mainUrl/wp-content/themes/haunmovies/halim-ajax.php" }
        val curSv = hhtqCfgField(rawHtml, "server").ifEmpty { "1" }
        val curEpSlug = hhtqCfgField(rawHtml, "episode_slug").ifEmpty { "tap-1" }

        val pageNavs = doc.select(".eps-page-nav")
        if (postId.isNotEmpty() && pageNavs.isNotEmpty()) {
            val allLinks = mutableListOf<Element>()
            for (nav in pageNavs) {
                val epsNav = nav.attr("data-list-eps").trim()
                val sv = nav.attr("data-server").trim().ifEmpty { curSv }
                if (epsNav.isEmpty()) continue

                val body = FormBody.Builder()
                    .add("action", "halim_episode_pagination")
                    .add("postid", postId)
                    .add("server", sv)
                    .add("cur_sv", curSv)
                    .add("eps_nav", epsNav)
                    .add("episode", curEpSlug)
                    .add("eps_link", "")
                    .build()

                val respHtml = try {
                    app.post(
                        ajaxUrl,
                        headers = mapOf("X-Requested-With" to "XMLHttpRequest"),
                        referer = detailUrl,
                        requestBody = body,
                        timeout = 10
                    ).text
                } catch (_: Throwable) {
                    ""
                }
                if (respHtml.isNotBlank()) {
                    val fragDoc = Jsoup.parse(respHtml, mainUrl)
                    allLinks.addAll(fragDoc.select("li.halim-episode a, a[href]"))
                }
            }
            if (allLinks.isNotEmpty()) {
                collectEpisodesFromElements(allLinks, isDub = false)
            }
        }

        if (subEpisodes.isEmpty() && dubEpisodes.isEmpty()) {
            for (group in doc.select(".halim-server")) {
                val gName = group.selectFirst(".halim-server-name")?.text()
                    ?.trim()?.removePrefix("#")?.replace(Regex(":\\s*$"), "")?.trim().orEmpty()
                val isDub = gName.contains("thuyết minh", ignoreCase = true) ||
                    gName.contains("lồng tiếng", ignoreCase = true)
                val links = group.select("li.halim-episode a, a[data-ep]")
                collectEpisodesFromElements(links, isDub = isDub)
            }
        }

        if (subEpisodes.isEmpty() && dubEpisodes.isEmpty()) {
            val watchBtn = doc.select("a[href*='-'][href$='.html']").filter {
                WATCH_PARTS_REGEX.containsMatchIn(it.attr("href"))
            }
            if (watchBtn.isNotEmpty()) {
                collectEpisodesFromElements(watchBtn, isDub = false)
            }
        }

        val fullPlot = buildString {
            if (origTitle.isNotEmpty()) append("Tên gốc: $origTitle\n")
            if (latest.isNotEmpty()) append("Tập mới nhất: $latest\n")
            if (desc.isNotEmpty()) {
                if (isNotEmpty()) append("\n")
                append(desc)
            }
        }.trim()

        return newAnimeLoadResponse(title, detailUrl, TvType.Anime) {
            this.posterUrl = cover
            this.plot = fullPlot
            this.tags = tags
            this.showStatus = if (ongoing) ShowStatus.Ongoing else ShowStatus.Completed
            if (origTitle.isNotEmpty()) this.japName = origTitle
            if (subEpisodes.isNotEmpty()) addEpisodes(DubStatus.Subbed, subEpisodes)
            if (dubEpisodes.isNotEmpty()) addEpisodes(DubStatus.Dubbed, dubEpisodes)
        }
    }

    // --- Helpers cho PhimAPI fallback & stream-bootstrap ---

    private fun stripVnDiacritics(s: String): String {
        val replaced = s.lowercase().replace('đ', 'd')
        val normalized = Normalizer.normalize(replaced, Normalizer.Form.NFD)
        return normalized.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
    }

    private fun normTitle(s: String): String {
        return stripVnDiacritics(s)
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
    }

    private fun phimApiTitleMatches(candidateName: String, candidateSlug: String, hhSlug: String, hhTitle: String): Boolean {
        if (hhSlug.isNotEmpty() && (candidateSlug == hhSlug || candidateSlug == "$hhSlug-hoat-hinh")) return true
        val cNorm = normTitle(candidateName)
        val hNorm = normTitle(hhTitle)
        if (cNorm.isEmpty() || hNorm.isEmpty()) return false
        if (cNorm == hNorm) return true
        val cNoMov = cNorm.replace(Regex("\\bmovie\\b"), " ").replace(Regex("\\s+"), " ").trim()
        val hNoMov = hNorm.replace(Regex("\\bmovie\\b"), " ").replace(Regex("\\s+"), " ").trim()
        return cNoMov.isNotEmpty() && cNoMov == hNoMov
    }

    private fun isValidPhimApiMovie(detail: JsonNode?, hhSlug: String, hhTitle: String, isSeries: Boolean): Boolean {
        if (detail == null || !detail.path("status").asBoolean(false)) return false
        val mv = detail.path("movie")
        val episodes = detail.path("episodes")
        if (mv.isMissingNode || !episodes.isArray || episodes.size() == 0) return false
        val mType = mv.path("type").asText("").lowercase()
        if (isSeries) {
            if (mType == "single") return false
            var maxEps = 0
            for (grp in episodes) {
                val sd = grp.path("server_data")
                if (sd.isArray && sd.size() > maxEps) maxEps = sd.size()
            }
            if (maxEps <= 1) return false
        }
        return phimApiTitleMatches(mv.path("name").asText(""), mv.path("slug").asText(""), hhSlug, hhTitle)
    }

    private fun scorePhimApiItem(item: JsonNode, hhSlug: String, hhTitle: String, hhOrig: String, isSeries: Boolean): Int {
        val slug = item.path("slug").asText("")
        if (slug.isEmpty()) return -1
        val mType = item.path("type").asText("").lowercase()
        if (isSeries && mType == "single") return -1
        val itemName = item.path("name").asText("")
        if (!phimApiTitleMatches(itemName, slug, hhSlug, hhTitle)) return -1

        var score = 0
        val cNorm = normTitle(itemName)
        val hNorm = normTitle(hhTitle)
        score += if (hNorm.isNotEmpty() && cNorm == hNorm) 100 else 60
        if (mType == "hoathinh") score += 50 else if (mType == "series") score += 10
        if (hhSlug.isNotEmpty() && (slug == hhSlug || slug == "$hhSlug-hoat-hinh")) score += 40
        val oNorm = normTitle(item.path("origin_name").asText(""))
        val hOrig = normTitle(hhOrig)
        if (hOrig.isNotEmpty() && oNorm.isNotEmpty() && oNorm == hOrig) score += 20
        return score
    }

    private fun findPhimApiEpisodeLink(serverData: JsonNode, targetEp: Int, isFull: Boolean): String? {
        if (!serverData.isArray || serverData.size() == 0) return null
        if (isFull) {
            for (ep in serverData) {
                val m3u8 = ep.path("link_m3u8").asText("").trim()
                if (m3u8.isEmpty()) continue
                val fSlug = ep.path("slug").asText("").lowercase()
                val fName = ep.path("name").asText("").lowercase()
                if (fSlug == "full" || fName.contains("full") || serverData.size() == 1) {
                    return m3u8
                }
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
            if (m != null && m.groupValues[1].toIntOrNull() == targetEp) {
                return m3u8
            }
        }

        for (ep in serverData) {
            val m3u8 = ep.path("link_m3u8").asText("").trim()
            if (m3u8.isEmpty()) continue
            val slug = ep.path("slug").asText("").trim()
            val name = ep.path("name").asText("").trim()
            val rm = Regex("^tap-0*(\\d+)-0*(\\d+)$", RegexOption.IGNORE_CASE).find(slug)
                ?: Regex("0*(\\d+)\\s*-\\s*0*(\\d+)").find(name)
            if (rm != null) {
                val lo = rm.groupValues[1].toIntOrNull() ?: continue
                val hi = rm.groupValues[2].toIntOrNull() ?: continue
                if (targetEp in lo..hi) return m3u8
            }
        }
        return null
    }

    private suspend fun fetchJsonTree(url: String, referer: String = "$PHIMAPI_BASE/"): JsonNode? {
        return try {
            val text = app.get(
                url,
                headers = mapOf("Accept" to "application/json"),
                referer = referer,
                timeout = 8
            ).text
            if (text.isBlank()) null else mapper.readTree(text)
        } catch (_: Throwable) {
            null
        }
    }

    private suspend fun resolvePhimApiTracks(
        hhSlug: String,
        hhTitle: String,
        hhOrig: String,
        targetEp: Int,
        isFull: Boolean,
        isSeries: Boolean,
        preferDub: Boolean
    ): List<Pair<String, String>> {
        var detail: JsonNode? = null

        if (hhSlug.isNotEmpty()) {
            val direct = fetchJsonTree("$PHIMAPI_BASE/phim/${URLEncoder.encode(hhSlug, "UTF-8")}")
            if (isValidPhimApiMovie(direct, hhSlug, hhTitle, isSeries)) {
                detail = direct
            }
        }

        if (detail == null && hhTitle.isNotEmpty()) {
            val searchJson = fetchJsonTree("$PHIMAPI_BASE/v1/api/tim-kiem?keyword=${URLEncoder.encode(hhTitle, "UTF-8")}")
            val items = searchJson?.path("data")?.path("items")
            if (items != null && items.isArray && items.size() > 0) {
                var bestSlug = ""
                var bestScore = -1
                for (item in items) {
                    val sc = scorePhimApiItem(item, hhSlug, hhTitle, hhOrig, isSeries)
                    if (sc > bestScore) {
                        bestScore = sc
                        bestSlug = item.path("slug").asText("")
                    }
                }
                if (bestSlug.isNotEmpty() && bestSlug != hhSlug) {
                    val fetched = fetchJsonTree("$PHIMAPI_BASE/phim/${URLEncoder.encode(bestSlug, "UTF-8")}")
                    if (isValidPhimApiMovie(fetched, hhSlug, hhTitle, isSeries)) {
                        detail = fetched
                    }
                }
            }
        }

        val episodes = detail?.path("episodes") ?: return emptyList()
        if (!episodes.isArray) return emptyList()

        val primary = mutableListOf<Pair<String, String>>()
        val secondary = mutableListOf<Pair<String, String>>()
        val seenUrl = HashSet<String>()
        val seenTitle = HashSet<String>()

        for (grp in episodes) {
            val serverData = grp.path("server_data")
            val m3u8 = findPhimApiEpisodeLink(serverData, targetEp, isFull) ?: continue
            if (!m3u8.startsWith("http") || !seenUrl.add(m3u8)) continue

            val rawServer = grp.path("server_name").asText("").trim().removePrefix("#").trim()
            val lower = rawServer.lowercase()
            val isDub = lower.contains("thuyết minh") || lower.contains("lồng tiếng") || lower.contains("thuyet minh")
            val langLabel = when {
                isDub -> "Thuyết Minh"
                lower.contains("vietsub") -> "Vietsub"
                rawServer.isNotEmpty() -> rawServer
                else -> "PhimAPI"
            }

            var label = "PhimAPI HLS ($langLabel)"
            if (!seenTitle.add(label)) {
                var idx = 2
                while (!seenTitle.add("PhimAPI HLS ($langLabel $idx)")) idx++
                label = "PhimAPI HLS ($langLabel $idx)"
            }

            if ((preferDub && isDub) || (!preferDub && !isDub)) {
                primary.add(label to m3u8)
            } else {
                secondary.add(label to m3u8)
            }
        }
        return primary + secondary
    }

    private fun hhtqPlaylistFromGrant(grant: JsonNode?): String {
        if (grant == null || !grant.isObject) return ""
        val url = grant.path("playlist").asText("")
        if (!url.startsWith("http")) return ""
        val fmt = grant.path("playlistFormat").asText("")
        return if (fmt.isEmpty() || fmt == "hls") url else ""
    }

    private suspend fun resolveHhtqBootstrap(embedHtml: String, embedUrl: String): String {
        var api = ""
        val m = Regex("id=\"stream-bootstrap\"[^>]*>([^<]+)<", RegexOption.IGNORE_CASE).find(embedHtml)
        if (m != null) {
            try {
                val cfg = mapper.readTree(m.groupValues[1])
                val cfgApi = cfg.path("api").asText("")
                if (cfgApi.startsWith("http")) api = cfgApi
            } catch (_: Throwable) {
            }
        }
        if (api.isEmpty() && embedUrl.contains("embed.php")) api = embedUrl
        if (api.isEmpty()) return ""

        val bootPayload = mapper.writeValueAsString(
            mapOf(
                "action" to "bootstrap",
                "referrer" to "$mainUrl/",
                "frame_origins" to listOf(mainUrl),
                "request_grant" to true,
                "playlist_format" to "hls",
                "pretty_url" to true,
                "path_chunks" to true,
                "bootstrap_format" to "json"
            )
        )

        val bootNode = try {
            val bootText = app.post(
                api,
                referer = embedUrl,
                requestBody = bootPayload.toRequestBody(JSON_MEDIA_TYPE),
                timeout = 12
            ).text
            mapper.readTree(bootText)
        } catch (_: Throwable) {
            return ""
        }

        val prePlaylist = hhtqPlaylistFromGrant(bootNode.path("preissued"))
            .ifEmpty { hhtqPlaylistFromGrant(bootNode) }
        if (prePlaylist.isNotEmpty()) return prePlaylist

        if (bootNode.path("turnstileEnabled").asBoolean(false)) return ""
        val bootToken = bootNode.path("bootstrap").asText("")
        if (bootToken.isEmpty()) return ""

        val issuePayload = mapper.writeValueAsString(
            mapOf(
                "action" to "issue",
                "bootstrap" to bootToken,
                "turnstile_response" to "",
                "playlist_format" to "hls",
                "pretty_url" to true,
                "path_chunks" to true,
                "frame_origins" to listOf(mainUrl)
            )
        )

        return try {
            val issueText = app.post(
                api,
                referer = embedUrl,
                requestBody = issuePayload.toRequestBody(JSON_MEDIA_TYPE),
                timeout = 12
            ).text
            hhtqPlaylistFromGrant(mapper.readTree(issueText))
        } catch (_: Throwable) {
            ""
        }
    }

    private suspend fun resolveHaunmoviesPlayer(watchUrl: String, html: String): Pair<String, String>? {
        val postId = hhtqCfgField(html, "post_id")
        val epSlug = hhtqCfgField(html, "episode_slug")
        val serverId = hhtqCfgField(html, "server").ifEmpty { "1" }
        val nonce = Regex("<body[^>]+data-nonce=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1).orEmpty()
        if (postId.isEmpty() || epSlug.isEmpty()) return null

        val playerUrl = "$mainUrl/wp-content/themes/haunmovies/player.php" +
            "?episode_slug=${URLEncoder.encode(epSlug, "UTF-8")}" +
            "&server_id=${URLEncoder.encode(serverId, "UTF-8")}" +
            "&subsv_id=&post_id=${URLEncoder.encode(postId, "UTF-8")}" +
            "&nonce=${URLEncoder.encode(nonce, "UTF-8")}&custom_var="

        val sources = try {
            val pText = app.get(
                playerUrl,
                headers = mapOf("X-Requested-With" to "XMLHttpRequest"),
                referer = watchUrl,
                timeout = 10
            ).text
            mapper.readTree(pText).path("data").path("sources").asText("").replace("\\/", "/")
        } catch (_: Throwable) {
            return null
        }
        if (sources.isEmpty()) return null

        MEDIA_URL_REGEX.find(sources)?.value?.let { direct ->
            val ref = if (direct.contains("tenmienphu68.lol", ignoreCase = true)) {
                TENMIENPHU_REFERER
            } else {
                "$mainUrl/"
            }
            return direct to ref
        }

        var embedUrl = Regex("<iframe[^>]+src=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
            .find(sources)?.groupValues?.get(1)?.replace("&amp;", "&") ?: return null
        if (embedUrl.startsWith("//")) embedUrl = "https:$embedUrl"
        else if (embedUrl.startsWith("/")) embedUrl = "$mainUrl$embedUrl"

        val embedHtml = try {
            app.get(embedUrl, referer = "$mainUrl/", timeout = 12).text
        } catch (_: Throwable) {
            return null
        }
        if (embedHtml.isBlank()) return null

        val cleanEmbed = embedHtml.replace("\\/", "/")
        MEDIA_URL_REGEX.find(cleanEmbed)?.value?.let { mediaUrl ->
            val ref = if (mediaUrl.contains("tenmienphu68.lol", ignoreCase = true)) {
                TENMIENPHU_REFERER
            } else {
                val embedOrigin = Regex("^(https?://[^/]+)", RegexOption.IGNORE_CASE)
                    .find(embedUrl)?.groupValues?.get(1) ?: mainUrl
                "$embedOrigin/"
            }
            return mediaUrl to ref
        }

        val bootUrl = resolveHhtqBootstrap(embedHtml, embedUrl)
        if (bootUrl.isNotEmpty()) {
            return bootUrl to embedUrl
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
        val doc = Jsoup.parse(html, mainUrl)

        val urlParts = WATCH_PARTS_REGEX.find(watchUrl)
        val chapter = hhtqCfgField(html, "episode_slug")
            .ifEmpty { urlParts?.groupValues?.get(2).orEmpty() }
        val sv = hhtqCfgField(html, "server")
            .ifEmpty { urlParts?.groupValues?.get(3)?.ifEmpty { "1" } ?: "1" }

        val hhSlug = urlParts?.groupValues?.get(1).orEmpty()
        var hhTitle = hhtqCfgField(html, "post_title").trim()
        var hhOrig = ""
        val postTitleLink = doc.selectFirst("h2.halim-post-title a, a.original_title")
        if (postTitleLink != null) {
            val rawPair = postTitleLink.text().trim()
            val pipeIdx = rawPair.indexOf('|')
            if (pipeIdx != -1) {
                if (hhTitle.isEmpty()) hhTitle = rawPair.substring(0, pipeIdx).trim()
                hhOrig = rawPair.substring(pipeIdx + 1).trim()
            } else if (hhTitle.isEmpty()) {
                hhTitle = rawPair
            }
        }
        if (hhTitle.isEmpty()) {
            hhTitle = doc.selectFirst("h1.entry-title")?.text()?.trim().orEmpty()
                .replace(Regex("\\s*Tập\\s+.*$", RegexOption.IGNORE_CASE), "")
                .replace(Regex("\\s*(?:Vietsub|Thuyết Minh).*$", RegexOption.IGNORE_CASE), "")
                .trim()
        }

        val isFull = chapter.contains("full", ignoreCase = true)
        val targetEp = episodeNumber(chapter)
        val h1Text = doc.selectFirst("h1.entry-title")?.text()?.lowercase().orEmpty()
        val preferDub = sv == "2" || h1Text.contains("thuyết minh")
        val isSeries = doc.select(".eps-page-nav").isNotEmpty() || targetEp > 1

        var foundAny = false
        val emittedUrls = HashSet<String>()

        suspend fun emitStream(label: String, streamUrl: String, referer: String) {
            if (!emittedUrls.add(streamUrl)) return
            val linkType = if (streamUrl.contains(".mp4", ignoreCase = true)) {
                ExtractorLinkType.VIDEO
            } else {
                ExtractorLinkType.M3U8
            }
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

        // Luồng 1: haunmovies/player.php -> tenmienphu68.lol MP4 / stream-bootstrap HLS
        val nativeStream = resolveHaunmoviesPlayer(watchUrl, html)
        if (nativeStream != null) {
            val label = if (nativeStream.first.contains(".mp4", ignoreCase = true)) {
                "HHTQ HD (MP4)"
            } else {
                "HHTQ HLS (Bootstrap)"
            }
            emitStream(label, nativeStream.first, nativeStream.second)
        }

        // Luồng 2: PhimAPI Native HLS (.m3u8) fallback
        val phimTracks = resolvePhimApiTracks(hhSlug, hhTitle, hhOrig, targetEp, isFull, isSeries, preferDub)
        for ((label, m3u8Url) in phimTracks) {
            emitStream(label, m3u8Url, "$PHIMAPI_BASE/")
        }

        return foundAny
    }
}
