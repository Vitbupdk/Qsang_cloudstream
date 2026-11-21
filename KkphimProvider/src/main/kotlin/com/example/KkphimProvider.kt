package com.example

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.*
import java.net.URLEncoder

class KkphimProvider : MainAPI() {
    override var mainUrl = "https://phimapi.com"
    override var name = "KKPhim"
    override val hasMainPage = true
    override var lang = "vi"
    override val hasQuickSearch = false
    override val supportedTypes = setOf(
        TvType.Anime,
        TvType.AnimeMovie,
        TvType.TvSeries,
        TvType.Movie
    )

    companion object {
        private const val CDN_IMAGE = "https://phimimg.com"
        private val mapper = jacksonObjectMapper()
    }

    override val mainPage = mainPageOf(
        "$mainUrl/v1/api/danh-sach/hoat-hinh" to "Hoạt Hình",
        "$mainUrl/v1/api/danh-sach/phim-bo" to "Phim Bộ",
        "$mainUrl/v1/api/danh-sach/phim-le" to "Phim Lẻ",
        "$mainUrl/v1/api/danh-sach/tv-shows" to "TV Shows",
        "$mainUrl/v1/api/quoc-gia/trung-quoc" to "Trung Quốc"
    )

    private fun coverUrl(u: String?): String? {
        val s = u?.trim().orEmpty()
        if (s.isEmpty()) return null
        return when {
            s.startsWith("http") -> s
            s.startsWith("//") -> "https:$s"
            s.startsWith("/") -> "$CDN_IMAGE$s"
            else -> "$CDN_IMAGE/$s"
        }
    }

    private fun buildPagedApiUrl(baseUrl: String, page: Int): String {
        val p = if (page < 1) 1 else page
        if (baseUrl.contains("page=")) {
            return baseUrl.replace(Regex("([?&])page=\\d+"), "$1page=$p")
        }
        val sep = if (baseUrl.contains("?")) "&" else "?"
        return "$baseUrl${sep}page=$p"
    }

    private suspend fun fetchJson(url: String): JsonNode? {
        return try {
            val text = app.get(
                url,
                headers = mapOf("Accept" to "application/json"),
                referer = "$mainUrl/",
                timeout = 12
            ).text
            if (text.isBlank()) null else mapper.readTree(text)
        } catch (_: Throwable) {
            null
        }
    }

    private fun parseListItems(json: JsonNode?): Pair<List<SearchResponse>, Boolean> {
        val itemsNode = json?.path("data")?.path("items")
        if (itemsNode == null || !itemsNode.isArray) return emptyList<SearchResponse>() to false

        val list = mutableListOf<SearchResponse>()
        val seen = HashSet<String>()
        for (it in itemsNode) {
            val slug = it.path("slug").asText("").trim()
            if (slug.isEmpty()) continue
            val detailUrl = "$mainUrl/phim/$slug"
            if (!seen.add(detailUrl)) continue

            val title = it.path("name").asText("").trim()
                .ifEmpty { it.path("origin_name").asText("").trim() }
                .ifEmpty { slug }
            val poster = coverUrl(
                it.path("poster_url").asText("").ifEmpty { it.path("thumb_url").asText("") }
            )
            val epCurrent = it.path("episode_current").asText("").trim()
            val langStr = it.path("lang").asText("").trim()
            val epNum = Regex("(\\d+)").find(epCurrent)?.groupValues?.get(1)?.toIntOrNull()
            val isDub = langStr.contains("thuyết minh", ignoreCase = true) ||
                langStr.contains("lồng tiếng", ignoreCase = true)

            list.add(
                newAnimeSearchResponse(title, detailUrl, TvType.Anime) {
                    this.posterUrl = poster
                    if (epNum != null && epNum > 0) {
                        if (isDub) addDub(epNum) else addSub(epNum)
                    }
                }
            )
        }

        val pag = json.path("data").path("params").path("pagination")
        val currentPage = pag.path("currentPage").asInt(1)
        val totalPages = pag.path("totalPages").asInt(1)
        return list to (currentPage < totalPages)
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val url = buildPagedApiUrl(request.data, page)
        val json = fetchJson(url)
        val (items, hasNext) = parseListItems(json)
        return newHomePageResponse(request, items, hasNext = hasNext)
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val json = fetchJson("$mainUrl/v1/api/tim-kiem?keyword=$encoded")
        return parseListItems(json).first
    }

    private fun extractSlugFromUrl(url: String): String {
        val clean = url.substringBefore("?").trimEnd('/')
        return clean.substringAfterLast('/')
    }

    private fun parseEpNumber(epSlug: String, epName: String): Int? {
        val m = Regex("tap-0*(\\d+)", RegexOption.IGNORE_CASE).find(epSlug)
            ?: Regex("(?:Tập\\s*)?0*(\\d+)", RegexOption.IGNORE_CASE).find(epName)
        return m?.groupValues?.get(1)?.toIntOrNull()
    }

    override suspend fun load(url: String): LoadResponse {
        val slug = extractSlugFromUrl(url)
        if (slug.isEmpty()) throw ErrorLoadingException("Không đọc được slug phim: $url")

        val detailUrl = "$mainUrl/phim/$slug"
        val json = fetchJson(detailUrl)
            ?: throw ErrorLoadingException("Không tải được thông tin phim: $detailUrl")

        val itemNode = json.path("data").path("item").takeIf { !it.isMissingNode && it.isObject }
            ?: json.path("movie").takeIf { !it.isMissingNode && it.isObject }
            ?: throw ErrorLoadingException("Dữ liệu phim trống: $detailUrl")

        val episodesNode = json.path("data").path("item").path("episodes").takeIf { it.isArray }
            ?: json.path("episodes").takeIf { it.isArray }

        val title = itemNode.path("name").asText("").trim()
            .ifEmpty { itemNode.path("origin_name").asText("").trim() }
            .ifEmpty { slug }
        val origTitle = itemNode.path("origin_name").asText("").trim()
        val poster = coverUrl(
            itemNode.path("poster_url").asText("").ifEmpty { itemNode.path("thumb_url").asText("") }
        )
        val rawDesc = itemNode.path("content").asText("").trim()
            .replace(Regex("<[^>]+>"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        val statusStr = itemNode.path("status").asText("").lowercase()
        val ongoing = statusStr != "completed"
        val year = itemNode.path("year").asInt(0).takeIf { it > 0 }

        val tags = mutableListOf<String>()
        val cats = itemNode.path("category")
        if (cats.isArray) {
            for (c in cats) {
                val n = c.path("name").asText("").trim()
                if (n.isNotEmpty()) tags.add(n)
            }
        }

        val subEpisodes = mutableListOf<Episode>()
        val dubEpisodes = mutableListOf<Episode>()
        val seenSub = HashSet<String>()
        val seenDub = HashSet<String>()

        if (episodesNode != null) {
            for (srv in episodesNode) {
                val srvName = srv.path("server_name").asText("").trim()
                val isDub = srvName.contains("thuyết minh", ignoreCase = true) ||
                    srvName.contains("lồng tiếng", ignoreCase = true) ||
                    srvName.contains("thuyet minh", ignoreCase = true)
                val serverData = srv.path("server_data")
                if (!serverData.isArray) continue

                for (ep in serverData) {
                    val epSlug = ep.path("slug").asText("").trim()
                    if (epSlug.isEmpty()) continue
                    val epName = ep.path("name").asText("").trim().ifEmpty { epSlug }
                    val seenSet = if (isDub) seenDub else seenSub
                    if (!seenSet.add(epSlug)) continue

                    // NEVER cache link_m3u8 in load(); store query params for fresh resolution in loadLinks()
                    val epDataUrl = "$mainUrl/phim/$slug?ep=${URLEncoder.encode(epSlug, "UTF-8")}&dub=$isDub"
                    val epNum = parseEpNumber(epSlug, epName)
                    val epObj = newEpisode(epDataUrl) {
                        this.name = if (epName.all { it.isDigit() }) "Tập $epName" else epName
                        this.episode = epNum
                    }
                    if (isDub) dubEpisodes.add(epObj) else subEpisodes.add(epObj)
                }
            }
        }

        val infoParts = mutableListOf<String>()
        if (origTitle.isNotEmpty()) infoParts.add("Tên gốc: $origTitle")
        val epCur = itemNode.path("episode_current").asText("").trim()
        val epTot = itemNode.path("episode_total").asText("").trim()
        if (epCur.isNotEmpty()) {
            infoParts.add("Số tập: $epCur" + if (epTot.isNotEmpty()) "/$epTot" else "")
        }
        if (rawDesc.isNotEmpty()) infoParts.add(rawDesc)

        return newAnimeLoadResponse(title, detailUrl, TvType.Anime) {
            this.posterUrl = poster
            this.plot = infoParts.joinToString("\n\n")
            this.tags = tags.distinct()
            this.year = year
            this.showStatus = if (ongoing) ShowStatus.Ongoing else ShowStatus.Completed
            if (origTitle.isNotEmpty()) this.japName = origTitle
            if (subEpisodes.isNotEmpty()) addEpisodes(DubStatus.Subbed, subEpisodes)
            if (dubEpisodes.isNotEmpty()) addEpisodes(DubStatus.Dubbed, dubEpisodes)
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val slug = extractSlugFromUrl(data)
        if (slug.isEmpty()) return false

        val epMatch = Regex("[?&]ep=([^&]+)").find(data)?.groupValues?.get(1)
        val epSlug = if (epMatch != null) java.net.URLDecoder.decode(epMatch, "UTF-8") else ""
        val wantDub = Regex("[?&]dub=(true|false)").find(data)?.groupValues?.get(1)?.toBooleanStrictOrNull()

        val json = fetchJson("$mainUrl/phim/$slug") ?: return false
        val episodesNode = json.path("data").path("item").path("episodes").takeIf { it.isArray }
            ?: json.path("episodes").takeIf { it.isArray }
            ?: return false

        val preferred = mutableListOf<Pair<String, String>>()
        val fallback = mutableListOf<Pair<String, String>>()
        val seenUrl = HashSet<String>()

        for (srv in episodesNode) {
            val srvName = srv.path("server_name").asText("").trim().removePrefix("#").trim().ifEmpty { "KKPhim HLS" }
            val isDub = srvName.contains("thuyết minh", ignoreCase = true) ||
                srvName.contains("lồng tiếng", ignoreCase = true) ||
                srvName.contains("thuyet minh", ignoreCase = true)
            val serverData = srv.path("server_data")
            if (!serverData.isArray) continue

            for (ep in serverData) {
                val s = ep.path("slug").asText("").trim()
                if (epSlug.isNotEmpty() && s != epSlug) continue
                val m3u8 = ep.path("link_m3u8").asText("").trim()
                if (!m3u8.startsWith("http") || !seenUrl.add(m3u8)) continue
                if (wantDub == null || wantDub == isDub) {
                    preferred.add(srvName to m3u8)
                } else {
                    fallback.add(srvName to m3u8)
                }
            }
        }

        val toEmit = preferred.ifEmpty { fallback }
        var foundAny = false
        for ((label, streamUrl) in toEmit) {
            callback.invoke(
                newExtractorLink(
                    source = this.name,
                    name = label,
                    url = streamUrl,
                    type = ExtractorLinkType.M3U8
                ) {
                    this.referer = "https://phimapi.com/"
                    this.quality = Qualities.P1080.value
                }
            )
            foundAny = true
        }
        return foundAny
    }
}
