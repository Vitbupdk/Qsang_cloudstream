package com.example

import android.util.Base64
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil
import kotlin.math.min

class HoathinhAiYtProvider : MainAPI() {
    override var mainUrl = "https://www.youtube.com"
    override var name = "Hoạt Hình AI YouTube"
    override val hasMainPage = true
    override var lang = "vi"
    override val hasQuickSearch = false
    override val supportedTypes = setOf(
        TvType.Anime,
        TvType.AnimeMovie,
        TvType.OVA
    )

    companion object {
        private val mapper = jacksonObjectMapper()
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val PIPED_INSTANCES = listOf(
            "https://api.piped.private.coffee",
            "https://pipedapi.ducks.party",
            "https://api.piped.projectsegfau.lt",
            "https://pipedapi.kavin.rocks"
        )
        private val INVIDIOUS_INSTANCES = listOf(
            "https://inv.nadeko.net",
            "https://invidious.nerdvpn.de",
            "https://iv.datura.network",
            "https://invidious.jing.rocks"
        )
        private val FEATURED_CHANNELS = listOf(
            Triple("CibiiSub", "UCoDbjVH_qTL7EvtEkTNpEzw", "https://yt3.googleusercontent.com/7mI4AADlc6AkTf90WbrEc98INvujTBpEdFxoAZlV4MrUEsC1jSefgE6sgIPaKRCr4ZFG66oyIis=s900-c-k-c0x00ffffff-no-rj"),
            Triple("Zzzphim", "UCkaKs808Jt2Mi9F-HJ0OmuQ", "https://yt3.googleusercontent.com/vKaiphofTvhwgu9FKNlKMlUr1wsnB-_mezc5MjKXN42QaIeiMaceeUR97PG5OHeCRlIGl3UI=s900-c-k-c0x00ffffff-no-rj"),
            Triple("Não Phẳng Tu Tiên", "UCZFxno6YgiW4rIJb534B6TQ", "https://yt3.googleusercontent.com/p11nLxCPNolIe7t76Rww9Yj_d0e8nFg9vX91OpcyCn9kyLR9n4IOfVJwY-nAi3p-ZCEQaDFP=s900-c-k-c0x00ffffff-no-rj"),
            Triple("2K Sub", "UCOt427I8MNYQubeVLWqdn_g", "https://yt3.googleusercontent.com/2pT1OpzSTT733gjE97X4-uFY44guGeOjo7P24ymLllcWuThD5KovURuUd5bPGILz8yOq7GRwtw=s900-c-k-c0x00ffffff-no-rj"),
            Triple("Giấc Mộng Tu Tiên", "UCOQHUfdEJ4cgF_vDNzXMwWg", "https://yt3.googleusercontent.com/jydCc5SZZf-2kBHz2_jnS2pCLgGIZNoKRw1oVyq1mx_FscbNM11hpS7GOGqAZRMBCX1CoKDkZQ=s900-c-k-c0x00ffffff-no-rj"),
            Triple("Pi Studio", "UCUHwv_gxpPDKi0A16-xFffg", "https://yt3.googleusercontent.com/P5iuw-6ijBC6OFlw8xqviCM9wUjHYm19pR0xKH7VuC5wOVFGK--3i_wLzqSSbitcA-SVr8T2QAU=s900-c-k-c0x00ffffff-no-rj")
        )

        private var cachedVisitorData: String = ""
        private val pageTokenCache = HashMap<String, String>()
        private data class CachedLoad(val response: LoadResponse, val timestampMs: Long)
        private val loadCache = ConcurrentHashMap<String, CachedLoad>()
        private const val LOAD_CACHE_TTL_MS = 30L * 60L * 1000L
    }

    override val mainPage = mainPageOf(
        "playlist:hoạt hình AI Trung Quốc trọn bộ" to "Bộ AI Dài Tập (Playlist)",
        "playlist:hoạt hình AI tu tiên thuyết minh" to "AI Tu Tiên Dài Tập",
        "playlist:hoạt hình AI mạt thế hệ thống" to "AI Mạt Thế / Hệ Thống",
        "video:hoạt hình AI Trung Quốc full thuyết minh" to "Bản Full Nhiều Tiếng",
        "min:10800:video:hoạt hình AI Trung Quốc full trọn bộ thuyết minh" to "Marathon Trên 3 Tiếng",
        "sort:view_count:video:hoạt hình AI Trung Quốc full thuyết minh" to "Top Xem Nhiều Nhất",
        "sort:upload_date:video:hoạt hình AI tu tiên thuyết minh" to "Mới Ra Trong Tuần",
        "video:hoạt hình AI tu tiên phàm nhân thuyết minh" to "Tu Tiên - Phàm Nhân",
        "video:hoạt hình AI hệ thống thức tỉnh thuyết minh" to "Hệ Thống - Thức Tỉnh",
        "video:hoạt hình AI xuyên không trọng sinh thuyết minh" to "Xuyên Không - Trọng Sinh",
        "video:hoạt hình AI mạt thế sinh tồn thuyết minh" to "Mạt Thế - Sinh Tồn",
        "video:hoạt hình AI Trung Quốc 4K 2K 60fps thuyết minh" to "Siêu Nét 2K / 4K",
        "video:hoạt hình AI Trung Quốc trọn bộ full end thuyết minh" to "Trọn Bộ Full End",
        "channels:featured" to "Kênh Tuyển Chọn"
    )

    private fun cleanText(s: String?): String =
        s?.replace(Regex("\\s+"), " ")?.trim().orEmpty()

    private fun stripDiacritics(s: String): String {
        val norm = Normalizer.normalize(s, Normalizer.Form.NFD)
        return Regex("\\p{InCombiningDiacriticalMarks}+").replace(norm, "")
            .replace('đ', 'd')
            .replace('Đ', 'D')
            .lowercase()
    }

    private fun isRecapOrReviewTitle(title: String): Boolean {
        val s = title.lowercase()
        val strong = listOf(
            "tóm tắt phim", "tom tat phim",
            "review phim", "recap",
            "phân tích cốt truyện", "phan tich cot truyen",
            "giải thích cốt truyện", "giai thich cot truyen",
            "spoil", "bình luận phim", "binh luan phim"
        )
        if (strong.any { s.contains(it) }) return true
        val hasWeak = Regex("\\b(?:tóm tắt|tom tat|review)\\b", RegexOption.IGNORE_CASE).containsMatchIn(s)
        val hasFullHint = Regex("\\b(?:trọn bộ|tron bo|full|tập\\s*1|tap\\s*1)\\b", RegexOption.IGNORE_CASE).containsMatchIn(s)
        return hasWeak && !hasFullHint
    }

    private fun isNoiseTitle(title: String): Boolean {
        if (isRecapOrReviewTitle(title)) return true
        val s = title.lowercase()
        return s.contains("karaoke") ||
            s.contains("nhạc nền") ||
            s.contains("nhac nen") ||
            s.contains("soundtrack") ||
            s.contains("nhạc phim") ||
            Regex("\\b(?:ost|trailer|teaser|reaction|amv|mv)\\b", RegexOption.IGNORE_CASE).containsMatchIn(s)
    }

    private fun parseDurationSec(raw: String?): Int {
        val s = cleanText(raw)
        if (s.isEmpty()) return 0
        s.toIntOrNull()?.let { return it }
        val parts = s.split(":")
        if (parts.size !in 2..3) return 0
        var total = 0
        for (p in parts) {
            val n = p.toIntOrNull() ?: return 0
            total = total * 60 + n
        }
        return total
    }

    private fun formatDuration(sec: Int): String {
        if (sec <= 0) return ""
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return if (h > 0) String.format("%02d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
    }

    private fun extractVideoId(url: String): String {
        val s = url.trim()
        if (Regex("^[a-zA-Z0-9_-]{11}$").matches(s)) return s
        Regex("[?&]v=([a-zA-Z0-9_-]{11})").find(s)?.groupValues?.get(1)?.let { return it }
        Regex("youtu\\.be/([a-zA-Z0-9_-]{11})").find(s)?.groupValues?.get(1)?.let { return it }
        Regex("/(?:shorts|embed|live)/([a-zA-Z0-9_-]{11})").find(s)?.groupValues?.get(1)?.let { return it }
        return ""
    }

    private fun extractPlaylistId(url: String): String {
        val s = url.trim()
        Regex("[?&]list=([a-zA-Z0-9_-]+)").find(s)?.groupValues?.get(1)?.let { return it }
        if (s.startsWith("VL") && s.length > 4) return s.substring(2)
        if (Regex("^(PL|OL|UU|LL|FL)[a-zA-Z0-9_-]+$").matches(s)) return s
        return ""
    }

    private fun extractChannelId(url: String): String {
        val s = url.trim()
        Regex("/channel/(UC[a-zA-Z0-9_-]+)").find(s)?.groupValues?.get(1)?.let { return it }
        if (Regex("^UC[a-zA-Z0-9_-]{10,}$").matches(s)) return s
        return ""
    }

    private fun getRunsText(node: JsonNode?): String {
        if (node == null || node.isNull) return ""
        node.path("content").asText("").takeIf { it.isNotEmpty() }?.let { return cleanText(it) }
        node.path("simpleText").asText("").takeIf { it.isNotEmpty() }?.let { return cleanText(it) }
        val runs = node.path("runs")
        if (runs.isArray) {
            val sb = StringBuilder()
            for (r in runs) sb.append(r.path("text").asText(""))
            return cleanText(sb.toString())
        }
        return ""
    }

    private fun pickBestThumb(sources: JsonNode?, fallbackVid: String): String? {
        if (sources != null && sources.isArray && sources.size() > 0) {
            val u = sources.get(sources.size() - 1).path("url").asText("")
            if (u.isNotEmpty()) return if (u.startsWith("//")) "https:$u" else u
        }
        return if (fallbackVid.isNotEmpty()) "https://i.ytimg.com/vi/$fallbackVid/hqdefault.jpg" else null
    }

    private suspend fun fetchVisitorData(): String {
        if (cachedVisitorData.isNotEmpty()) return cachedVisitorData
        return try {
            val body = """{"context":{"client":{"clientName":"WEB","clientVersion":"2.20241126.01.00","hl":"vi","gl":"VN"}}}"""
                .toRequestBody(JSON_MEDIA_TYPE)
            val txt = app.post(
                "$mainUrl/youtubei/v1/visitor_id?prettyPrint=false",
                requestBody = body,
                headers = mapOf("Origin" to mainUrl, "Referer" to "$mainUrl/"),
                timeout = 8
            ).text
            val j = mapper.readTree(txt)
            val vd = j.path("responseContext").path("visitorData").asText("")
            if (vd.isNotEmpty()) cachedVisitorData = vd
            vd
        } catch (_: Throwable) {
            ""
        }
    }

    private suspend fun requestInnerTubeOnce(
        action: String,
        payload: Map<String, Any>,
        clientType: String,
        visitorData: String
    ): JsonNode? {
        return try {
            val bodyMap = HashMap<String, Any>(payload)
            val clientMap = HashMap<String, Any>()
            var ua = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
            when (clientType) {
                "ANDROID" -> {
                    clientMap["clientName"] = "ANDROID"
                    clientMap["clientVersion"] = "20.10.38"
                    clientMap["androidSdkVersion"] = 34
                    clientMap["osName"] = "Android"
                    clientMap["osVersion"] = "14"
                    ua = "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip"
                }
                "IOS" -> {
                    clientMap["clientName"] = "IOS"
                    clientMap["clientVersion"] = "20.10.4"
                    clientMap["deviceMake"] = "Apple"
                    clientMap["deviceModel"] = "iPhone16,2"
                    clientMap["osName"] = "iPhone"
                    clientMap["osVersion"] = "18.3.2.22D82"
                    ua = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
                }
                "ANDROID_VR" -> {
                    clientMap["clientName"] = "ANDROID_VR"
                    clientMap["clientVersion"] = "1.60.19"
                    clientMap["androidSdkVersion"] = 32
                    clientMap["deviceMake"] = "Oculus"
                    clientMap["deviceModel"] = "Quest 3"
                    ua = "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
                }
                else -> {
                    clientMap["clientName"] = "WEB"
                    clientMap["clientVersion"] = "2.20241126.01.00"
                }
            }
            clientMap["hl"] = "vi"
            clientMap["gl"] = "VN"
            if (visitorData.isNotEmpty()) clientMap["visitorData"] = visitorData
            if (action == "player" && clientType != "WEB") {
                bodyMap["contentCheckOk"] = true
                bodyMap["racyCheckOk"] = true
            }
            bodyMap["context"] = mapOf("client" to clientMap)

            val jsonBody = mapper.writeValueAsString(bodyMap).toRequestBody(JSON_MEDIA_TYPE)
            val txt = app.post(
                "$mainUrl/youtubei/v1/$action?prettyPrint=false",
                requestBody = jsonBody,
                headers = mapOf(
                    "User-Agent" to ua,
                    "Origin" to mainUrl,
                    "Referer" to "$mainUrl/"
                ),
                timeout = 12
            ).text
            if (txt.isBlank() || txt.trimStart().startsWith("<")) return null
            mapper.readTree(txt)
        } catch (_: Throwable) {
            null
        }
    }

    private suspend fun requestInnerTube(
        action: String,
        payload: Map<String, Any>,
        clientType: String = "WEB"
    ): JsonNode? {
        val j = requestInnerTubeOnce(action, payload, clientType, "")
        if (action == "player" && clientType != "WEB") {
            if (j == null || j.path("streamingData").isMissingNode) {
                val vd = fetchVisitorData()
                if (vd.isNotEmpty()) {
                    return requestInnerTubeOnce(action, payload, clientType, vd)
                }
            }
        }
        return j
    }

    private suspend fun fetchJsonSafe(url: String, timeoutSec: Long = 6): JsonNode? {
        return try {
            val txt = app.get(url, headers = mapOf("Accept" to "application/json"), timeout = timeoutSec).text
            if (txt.isBlank() || txt.trimStart().startsWith("<") || txt.contains("SignInConfirmNotBotException")) {
                null
            } else {
                val j = mapper.readTree(txt)
                if (j.has("error")) null else j
            }
        } catch (_: Throwable) {
            null
        }
    }

    private data class ParsedItem(
        val kind: String,
        val id: String,
        val name: String,
        val cover: String?,
        val url: String,
        val durSec: Int,
        val durText: String
    )

    private fun parseLockup(vm: JsonNode): ParsedItem? {
        val id = vm.path("contentId").asText("")
        if (id.isEmpty()) return null
        val ctype = vm.path("contentType").asText("")
        val meta = vm.path("metadata").path("lockupMetadataViewModel")
        val title = getRunsText(meta.path("title"))
        if (title.isEmpty()) return null

        val ci = vm.path("contentImage")
        if (ctype == "LOCKUP_CONTENT_TYPE_PLAYLIST" || id.startsWith("PL")) {
            val colThumb = ci.path("collectionThumbnailViewModel").path("primaryThumbnail").path("thumbnailViewModel")
            val cover = pickBestThumb(colThumb.path("image").path("sources"), "")
                ?: pickBestThumb(ci.path("thumbnailViewModel").path("image").path("sources"), "")
            return ParsedItem("playlist", id, title, cover, "$mainUrl/playlist?list=$id", 0, "")
        }

        val tvm = ci.path("thumbnailViewModel")
        val cover = pickBestThumb(tvm.path("image").path("sources"), id)
        var badgeText = ""
        val overlays = tvm.path("overlays")
        if (overlays.isArray && overlays.size() > 0) {
            val badges = overlays.get(0).path("thumbnailBottomOverlayViewModel").path("badges")
            if (badges.isArray && badges.size() > 0) {
                badgeText = cleanText(badges.get(0).path("thumbnailBadgeViewModel").path("text").asText(""))
            }
        }
        val durSec = parseDurationSec(badgeText)
        return ParsedItem("video", id, title, cover, "$mainUrl/watch?v=$id", durSec, formatDuration(durSec))
    }

    private fun extractContinuation(arr: JsonNode?): String {
        if (arr == null || !arr.isArray) return ""
        for (i in arr.size() - 1 downTo 0) {
            val it = arr.get(i)
            val c = it.path("continuationItemRenderer").takeUnless { it.isMissingNode }
                ?: it.path("continuationItemViewModel").takeUnless { it.isMissingNode }
                ?: continue
            c.path("continuationEndpoint").path("continuationCommand").path("token").asText("")
                .takeIf { it.isNotEmpty() }?.let { return it }
            c.path("continuationCommand").path("innertubeCommand").path("continuationCommand").path("token").asText("")
                .takeIf { it.isNotEmpty() }?.let { return it }
        }
        return ""
    }

    private fun searchParamsFor(filterMode: String, sortBy: String): String {
        if (filterMode == "playlist") return "EgIQAw%3D%3D"
        return when (sortBy) {
            "upload_date" -> "CAISBBgCIgE%3D"
            "view_count" -> "CAMSBJgCIgE%3D"
            else -> "EgIYAg%3D%3D"
        }
    }

    private suspend fun runSearchQuery(
        rawQuery: String,
        page: Int,
        cacheKey: String
    ): Pair<List<SearchResponse>, Boolean> {
        var q = rawQuery.trim()
        if (q == "channels:featured") {
            val chItems = FEATURED_CHANNELS.map { (title, cid, cover) ->
                newAnimeSearchResponse(title, "$mainUrl/channel/$cid", TvType.Anime) {
                    this.posterUrl = cover
                }
            }
            return chItems to false
        }

        var minDur = 1200
        var sortBy = "relevance"
        Regex("^min:(\\d+):").find(q)?.let {
            minDur = it.groupValues[1].toIntOrNull() ?: 1200
            q = q.substring(it.value.length)
        }
        Regex("^sort:(relevance|upload_date|view_count):").find(q)?.let {
            sortBy = it.groupValues[1]
            q = q.substring(it.value.length)
        }

        var filterMode = "all"
        when {
            q.startsWith("playlist:") -> {
                filterMode = "playlist"
                q = q.removePrefix("playlist:").trim()
            }
            q.startsWith("video:") -> {
                filterMode = "video"
                q = q.removePrefix("video:").trim()
            }
        }

        val tokenKey = "$cacheKey::$page"
        val payload: Map<String, Any> = if (page > 1) {
            val tok = pageTokenCache["$cacheKey::${page - 1}"] ?: return emptyList<SearchResponse>() to false
            mapOf("continuation" to tok)
        } else {
            mapOf("query" to q, "params" to searchParamsFor(filterMode, sortBy))
        }

        val res = requestInnerTube("search", payload, "WEB") ?: return emptyList<SearchResponse>() to false
        val contents = if (page > 1) {
            res.path("onResponseReceivedCommands").path(0).path("appendContinuationItemsAction").path("continuationItems")
        } else {
            res.path("contents").path("twoColumnSearchResultsRenderer").path("primaryContents").path("sectionListRenderer").path("contents")
        }

        val out = mutableListOf<SearchResponse>()
        val seen = HashSet<String>()
        var nextTok = ""

        if (contents.isArray) {
            for (entry in contents) {
                val sub = entry.path("itemSectionRenderer").path("contents")
                if (sub.isArray) {
                    for (s in sub) {
                        val vm = s.path("lockupViewModel")
                        if (!vm.isMissingNode) {
                            val p = parseLockup(vm) ?: continue
                            if (isNoiseTitle(p.name)) continue
                            if (p.kind == "playlist" && filterMode != "video" && seen.add(p.url)) {
                                out.add(newAnimeSearchResponse(p.name, p.url, TvType.Anime) { this.posterUrl = p.cover })
                            } else if (p.kind == "video" && filterMode != "playlist" && p.durSec >= minDur && seen.add(p.url)) {
                                out.add(newAnimeSearchResponse(p.name, p.url, TvType.AnimeMovie) { this.posterUrl = p.cover })
                            }
                            continue
                        }
                        val vr = s.path("videoRenderer")
                        if (!vr.isMissingNode && filterMode != "playlist") {
                            val vid = vr.path("videoId").asText("")
                            val title = getRunsText(vr.path("title"))
                            val durSec = parseDurationSec(getRunsText(vr.path("lengthText")))
                            if (vid.isEmpty() || title.isEmpty() || isNoiseTitle(title) || durSec < minDur) continue
                            val url = "$mainUrl/watch?v=$vid"
                            if (seen.add(url)) {
                                val cover = pickBestThumb(vr.path("thumbnail").path("thumbnails"), vid)
                                out.add(newAnimeSearchResponse(title, url, TvType.AnimeMovie) { this.posterUrl = cover })
                            }
                        }
                    }
                } else if (!entry.path("continuationItemRenderer").isMissingNode) {
                    extractContinuation(contents).takeIf { it.isNotEmpty() }?.let { nextTok = it }
                }
            }
        }
        if (nextTok.isNotEmpty()) pageTokenCache[tokenKey] = nextTok
        return out to nextTok.isNotEmpty()
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val (items, hasNext) = runSearchQuery(request.data, page, request.name)
        return newHomePageResponse(request, items, hasNext = hasNext)
    }

    override suspend fun search(query: String): List<SearchResponse> {
        return runSearchQuery(query, 1, "search::$query").first
    }

    private fun extractEpisodeNumber(name: String): Int {
        Regex("(?:tập|tap|ep|episode|#)\\s*0*(\\d+)", RegexOption.IGNORE_CASE).find(name)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        Regex("^\\s*0*(\\d+)\\s*(?:[-–:|.]|$)").find(name)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        return -1
    }

    private fun cleanEpisodeTitle(rawTitle: String, fallbackIdx: Int): String {
        var s = rawTitle.replace(Regex("\\[[^\\]]*\\]"), " ")
            .replace(Regex("\\([^)]*(?:full|4k|2k|1080p|720p|hd|thuyết minh|vietsub|trọn bộ|ai|3d)[^)]*\\)", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("#[^\\s#]+"), " ")
            .replace(Regex("\\s*\\|.*$"), "")
        s = cleanText(s)
        if (s.isEmpty()) return "Tập $fallbackIdx"
        val ep = extractEpisodeNumber(s)
        if (ep > 0) {
            val rest = cleanText(s.replace(Regex("(?:tập|tap|episode|ep\\.?)\\s*0*\\d+\\s*[-–:|.]?\\s*", RegexOption.IGNORE_CASE), ""))
                .trim('-', '–', ':', '|', '.', ' ')
            return if (rest.isNotEmpty()) "Tập $ep - $rest" else "Tập $ep"
        }
        return s
    }

    private suspend fun fetchRelatedRecommendations(vid: String): List<SearchResponse> {
        if (vid.isEmpty()) return emptyList()
        val res = requestInnerTube("next", mapOf("videoId" to vid), "WEB") ?: return emptyList()
        val sr = res.path("contents").path("twoColumnWatchNextResults").path("secondaryResults")
        val results = sr.path("secondaryResults").path("results").takeIf { it.isArray }
            ?: sr.path("results").takeIf { it.isArray }
            ?: return emptyList()

        val out = mutableListOf<SearchResponse>()
        val seen = HashSet<String>()

        fun processItem(item: JsonNode) {
            val vm = item.path("lockupViewModel")
            if (!vm.isMissingNode) {
                val p = parseLockup(vm) ?: return
                if (p.kind == "video" && p.durSec >= 1200 && !isNoiseTitle(p.name) && seen.add(p.url)) {
                    out.add(newAnimeSearchResponse(p.name, p.url, TvType.AnimeMovie) { this.posterUrl = p.cover })
                }
                return
            }
            val cvr = item.path("compactVideoRenderer")
            if (!cvr.isMissingNode) {
                val rVid = cvr.path("videoId").asText("")
                val title = getRunsText(cvr.path("title"))
                val durSec = parseDurationSec(getRunsText(cvr.path("lengthText")))
                if (rVid.isEmpty() || title.isEmpty() || durSec < 1200 || isNoiseTitle(title)) return
                val rUrl = "$mainUrl/watch?v=$rVid"
                if (seen.add(rUrl)) {
                    val cover = pickBestThumb(cvr.path("thumbnail").path("thumbnails"), rVid)
                    out.add(newAnimeSearchResponse(title, rUrl, TvType.AnimeMovie) { this.posterUrl = cover })
                }
            }
        }

        for (entry in results) {
            val sub = entry.path("itemSectionRenderer").path("contents")
            if (sub.isArray) {
                for (s in sub) processItem(s)
            } else {
                processItem(entry)
            }
        }
        return out
    }

    private data class ChapterEntry(val startSec: Int, val label: String)

    private fun parseTimestampsFromText(rawText: String, durSec: Int): List<ChapterEntry> {
        if (rawText.isBlank()) return emptyList()
        val tsRegex = Regex("(?:^|\\s)(\\d{1,2}:\\d{2}(?::\\d{2})?)\\b")
        val seen = HashSet<Int>()
        val out = ArrayList<ChapterEntry>()
        for (line in rawText.replace("\r\n", "\n").split("\n")) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val m = tsRegex.find(trimmed) ?: continue
            val sec = parseDurationSec(m.groupValues[1])
            if (sec < 0 || (durSec > 0 && sec >= durSec)) continue
            if (!seen.add(sec)) continue
            val rawLabel = cleanText(
                trimmed.replaceFirst(m.groupValues[1], "")
                    .trim('-', '–', '—', ':', '|', '•', '.', ' ')
            )
            val label = rawLabel.ifEmpty { "Phần ${out.size + 1}" }
            out.add(ChapterEntry(sec, label))
        }
        return out.sortedBy { it.startSec }
    }

    private suspend fun fetchTimestampsFromComments(vid: String, durSec: Int): List<ChapterEntry> {
        if (vid.isEmpty()) return emptyList()
        val nextRes = requestInnerTube("next", mapOf("videoId" to vid), "WEB") ?: return emptyList()
        val contents = nextRes.path("contents").path("twoColumnWatchNextResults")
            .path("results").path("results").path("contents")
        var commentTok = ""
        if (contents.isArray) {
            for (entry in contents) {
                val isr = entry.path("itemSectionRenderer")
                val targetId = isr.path("targetId").asText("")
                val secId = isr.path("sectionIdentifier").asText("")
                if (targetId.contains("comment", ignoreCase = true) || secId.contains("comment", ignoreCase = true)) {
                    val tok = extractContinuation(isr.path("contents"))
                    if (tok.isNotEmpty()) {
                        commentTok = tok
                        break
                    }
                }
            }
        }
        if (commentTok.isEmpty()) return emptyList()

        val cmtRes = requestInnerTube("next", mapOf("continuation" to commentTok), "WEB") ?: return emptyList()
        val commentTexts = ArrayList<String>()

        val mutations = cmtRes.path("frameworkUpdates").path("entityBatchUpdate").path("mutations")
        if (mutations.isArray) {
            for (mut in mutations) {
                val content = mut.path("payload").path("commentEntityPayload")
                    .path("properties").path("content").path("content").asText("")
                if (content.isNotBlank()) {
                    commentTexts.add(content)
                    if (commentTexts.size >= 10) break
                }
            }
        }

        if (commentTexts.isEmpty()) {
            val endpoints = cmtRes.path("onResponseReceivedEndpoints")
            if (endpoints.isArray) {
                for (ep in endpoints) {
                    val items = ep.path("reloadContinuationItemsCommand").path("continuationItems").takeIf { it.isArray }
                        ?: ep.path("appendContinuationItemsAction").path("continuationItems").takeIf { it.isArray }
                        ?: continue
                    for (it in items) {
                        val cr = it.path("commentThreadRenderer").path("comment").path("commentRenderer")
                        val txt = getRunsText(cr.path("contentText"))
                        if (txt.isNotBlank()) {
                            commentTexts.add(txt)
                            if (commentTexts.size >= 10) break
                        }
                    }
                    if (commentTexts.size >= 10) break
                }
            }
        }

        for (txt in commentTexts) {
            val parsed = parseTimestampsFromText(txt, durSec)
            if (parsed.size >= 2) return parsed
        }
        return emptyList()
    }

    override suspend fun load(url: String): LoadResponse {
        val now = System.currentTimeMillis()
        loadCache[url]?.let { cached ->
            if (now - cached.timestampMs < LOAD_CACHE_TTL_MS) return cached.response
            loadCache.remove(url)
        }
        val listId = extractPlaylistId(url)
        if (listId.isNotEmpty()) {
            val episodes = mutableListOf<Episode>()
            val seen = HashSet<String>()
            var title = "Playlist $listId"
            var desc = ""
            var cover: String? = null
            var tok = ""
            var pages = 0

            while (pages < 10) {
                val payload = if (tok.isNotEmpty()) mapOf("continuation" to tok) else mapOf("browseId" to "VL$listId")
                val res = requestInnerTube("browse", payload, "WEB") ?: break
                if (pages == 0) {
                    val hdr = res.path("header").path("playlistHeaderRenderer")
                    if (!hdr.isMissingNode) {
                        getRunsText(hdr.path("title")).takeIf { it.isNotEmpty() }?.let { title = it }
                        desc = getRunsText(hdr.path("descriptionText"))
                        cover = pickBestThumb(hdr.path("playlistHeaderBanner").path("heroPlaylistThumbnailRenderer").path("thumbnail").path("thumbnails"), "")
                    }
                }
                val items = if (tok.isNotEmpty()) {
                    res.path("onResponseReceivedActions").path(0).path("appendContinuationItemsAction").path("continuationItems")
                } else {
                    res.path("contents").path("twoColumnBrowseResultsRenderer").path("tabs").path(0).path("tabRenderer")
                        .path("content").path("sectionListRenderer").path("contents").path(0).path("itemSectionRenderer").path("contents")
                }
                if (!items.isArray || items.size() == 0) break

                for (it in items) {
                    val vm = it.path("lockupViewModel")
                    if (!vm.isMissingNode) {
                        val p = parseLockup(vm) ?: continue
                        if (cover == null) cover = p.cover
                        if (p.durSec in 1..119) continue
                        if (seen.add(p.url)) {
                            val idx = episodes.size + 1
                            episodes.add(
                                newEpisode(p.url) {
                                    this.name = cleanEpisodeTitle(p.name, idx)
                                    this.episode = idx
                                    this.description = p.durText
                                }
                            )
                        }
                    }
                }
                tok = extractContinuation(items)
                if (tok.isEmpty()) break
                pages++
            }

            if (episodes.size >= 2) {
                val firstN = extractEpisodeNumber(episodes.first().name ?: "")
                val lastN = extractEpisodeNumber(episodes.last().name ?: "")
                if (firstN > 0 && lastN > 0 && firstN > lastN) episodes.reverse()
            }

            val firstVid = episodes.firstOrNull()?.data?.let { extractVideoId(it) }.orEmpty()
            val recs = fetchRelatedRecommendations(firstVid)

            val resp = newAnimeLoadResponse(title, url, TvType.Anime) {
                this.posterUrl = cover
                this.plot = desc
                if (recs.isNotEmpty()) this.recommendations = recs
                addEpisodes(DubStatus.Subbed, episodes)
            }
            loadCache[url] = CachedLoad(resp, System.currentTimeMillis())
            return resp
        }

        val cid = extractChannelId(url)
        if (cid.isNotEmpty()) {
            val res = requestInnerTube("browse", mapOf("browseId" to cid, "params" to "EgZ2aWRlb3PyBgQKAjoA"), "WEB")
            val m = res?.path("metadata")?.path("channelMetadataRenderer")
            val title = m?.path("title")?.asText(cid) ?: cid
            val cover = pickBestThumb(m?.path("avatar")?.path("thumbnails"), "")
            val desc = m?.path("description")?.asText("") ?: ""
            val episodes = mutableListOf<Episode>()
            val tabs = res?.path("contents")?.path("twoColumnBrowseResultsRenderer")?.path("tabs")
            if (tabs != null && tabs.isArray) {
                for (tab in tabs) {
                    val tr = tab.path("tabRenderer")
                    if (tr.path("selected").asBoolean(false)) {
                        val rc = tr.path("content").path("richGridRenderer").path("contents")
                        if (rc.isArray) {
                            for (item in rc) {
                                val vm = item.path("richItemRenderer").path("content").path("lockupViewModel")
                                if (!vm.isMissingNode) {
                                    val p = parseLockup(vm) ?: continue
                                    if (p.durSec < 1200) continue
                                    val idx = episodes.size + 1
                                    episodes.add(
                                        newEpisode(p.url) {
                                            this.name = p.name
                                            this.episode = idx
                                            this.description = p.durText
                                        }
                                    )
                                }
                            }
                        }
                        break
                    }
                }
            }
            val firstVid = episodes.firstOrNull()?.data?.let { extractVideoId(it) }.orEmpty()
            val recs = fetchRelatedRecommendations(firstVid)

            val resp = newAnimeLoadResponse(title, url, TvType.Anime) {
                this.posterUrl = cover
                this.plot = desc
                if (recs.isNotEmpty()) this.recommendations = recs
                addEpisodes(DubStatus.Subbed, episodes)
            }
            loadCache[url] = CachedLoad(resp, System.currentTimeMillis())
            return resp
        }

        val vid = extractVideoId(url)
        val pRes = requestInnerTube("player", mapOf("videoId" to vid), "WEB")
        val vd = pRes?.path("videoDetails")
        val title = cleanText(vd?.path("title")?.asText("Video $vid"))
        val rawDesc = vd?.path("shortDescription")?.asText("") ?: ""
        val desc = cleanText(rawDesc)
        val cover = pickBestThumb(vd?.path("thumbnail")?.path("thumbnails"), vid)
        val durSec = vd?.path("lengthSeconds")?.asInt(0) ?: 0

        val episodes = mutableListOf(
            newEpisode("$mainUrl/watch?v=$vid") {
                this.name = "Xem Bản Full"
                this.episode = 1
                this.description = formatDuration(durSec)
            }
        )

        var chapters = parseTimestampsFromText(rawDesc, durSec)
        if (chapters.size < 2) {
            val cmtChapters = fetchTimestampsFromComments(vid, durSec)
            if (cmtChapters.size >= 2) chapters = cmtChapters
        }
        if (chapters.size < 2 && durSec >= 3600) {
            val splitList = ArrayList<ChapterEntry>()
            var t = 0
            var part = 1
            while (t < durSec) {
                splitList.add(ChapterEntry(t, "Phần $part"))
                t += 1800
                part++
            }
            chapters = splitList
        }
        if (chapters.size >= 2) {
            for ((idx, ch) in chapters.withIndex()) {
                val tsText = formatDuration(ch.startSec).ifEmpty { "00:00" }
                episodes.add(
                    newEpisode("$mainUrl/watch?v=$vid&t=${ch.startSec}") {
                        this.name = "${ch.label} ($tsText)"
                        this.episode = idx + 2
                        this.description = tsText
                    }
                )
            }
        }

        val recs = fetchRelatedRecommendations(vid)
        val resp = newAnimeLoadResponse(title, "$mainUrl/watch?v=$vid", TvType.AnimeMovie) {
            this.posterUrl = cover
            this.plot = desc
            if (recs.isNotEmpty()) this.recommendations = recs
            addEpisodes(DubStatus.Subbed, episodes)
        }
        loadCache[url] = CachedLoad(resp, System.currentTimeMillis())
        return resp
    }

    private fun u32(b: ByteArray, o: Int): Long =
        ((b[o].toLong() and 0xFF) shl 24) or
            ((b[o + 1].toLong() and 0xFF) shl 16) or
            ((b[o + 2].toLong() and 0xFF) shl 8) or
            (b[o + 3].toLong() and 0xFF)

    private fun u16(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)

    private suspend fun buildFmp4MediaM3u8Text(baseUrl: String, initRange: String, indexRange: String, groupCount: Int): String? {
        val idxParts = indexRange.split("-")
        if (idxParts.size != 2) return null
        val indexEnd = idxParts[1].toLongOrNull() ?: return null
        return try {
            val bytes = app.get("$baseUrl&range=$indexRange", timeout = 8).okhttpResponse.body?.bytes() ?: return null
            var pos = 0
            while (pos + 8 <= bytes.size) {
                val sz = u32(bytes, pos).toInt()
                val type = String(bytes, pos + 4, 4, Charsets.US_ASCII)
                if (type == "sidx") {
                    val ver = bytes[pos + 8].toInt() and 0xFF
                    val timescale = u32(bytes, pos + 16).toDouble()
                    if (timescale <= 0) return null
                    var off = pos + 20
                    val firstOffset = if (ver == 0) {
                        u32(bytes, off + 4).also { off += 8 }
                    } else {
                        u32(bytes, off + 12).also { off += 16 }
                    }
                    val count = u16(bytes, off + 2)
                    off += 4
                    var curByte = indexEnd + 1L + firstOffset
                    val raw = ArrayList<Triple<Long, Long, Double>>()
                    for (i in 0 until count) {
                        if (off + 12 > bytes.size) break
                        val refSize = u32(bytes, off) and 0x7FFFFFFFL
                        val dur = u32(bytes, off + 4).toDouble()
                        if (refSize > 0 && dur > 0) {
                            raw.add(Triple(curByte, curByte + refSize - 1L, dur / timescale))
                        }
                        curByte += refSize
                        off += 12
                    }
                    if (raw.isEmpty()) return null
                    val lines = ArrayList<String>()
                    lines.add("#EXTM3U")
                    lines.add("#EXT-X-VERSION:7")
                    var maxDur = 1
                    val effGroup = groupCount.coerceAtLeast(1)
                    val maxGroupBytes = 2L * 1024L * 1024L
                    val maxGroupDur = 20.0
                    val grouped = ArrayList<Triple<Long, Long, Double>>()
                    var idx = 0
                    while (idx < raw.size) {
                        val startByte = raw[idx].first
                        var endByte = raw[idx].second
                        var sum = raw[idx].third
                        var j = idx + 1
                        val limit = min(idx + effGroup, raw.size)
                        while (j < limit) {
                            val nextEnd = raw[j].second
                            if ((nextEnd - startByte + 1L) > maxGroupBytes) break
                            if ((sum + raw[j].third) > maxGroupDur) break
                            endByte = nextEnd
                            sum += raw[j].third
                            j++
                        }
                        val d = ceil(sum).toInt()
                        if (d > maxDur) maxDur = d
                        grouped.add(Triple(startByte, endByte, sum))
                        idx = j
                    }
                    lines.add("#EXT-X-TARGETDURATION:$maxDur")
                    lines.add("#EXT-X-MEDIA-SEQUENCE:0")
                    lines.add("#EXT-X-PLAYLIST-TYPE:VOD")
                    lines.add("#EXT-X-INDEPENDENT-SEGMENTS")
                    lines.add("#EXT-X-MAP:URI=\"$baseUrl&range=$initRange\"")
                    for ((s, e, d) in grouped) {
                        lines.add("#EXTINF:${String.format(java.util.Locale.US, "%.3f", d)},")
                        lines.add("$baseUrl&range=$s-$e")
                    }
                    lines.add("#EXT-X-ENDLIST")
                    return lines.joinToString("\n")
                }
                if (sz < 8) break
                pos += sz
            }
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun toHlsDataUri(m3u8Text: String): String {
        val b64 = Base64.encodeToString(m3u8Text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return "data:application/x-mpegurl;base64,$b64"
    }

    private fun buildFmp4MasterDataUri(
        videoM3u8: String,
        audioM3u8: String,
        width: Int,
        height: Int,
        bandwidth: Int,
        codecs: String
    ): String {
        val vUri = toHlsDataUri(videoM3u8)
        val aUri = toHlsDataUri(audioM3u8)
        val master = """
            #EXTM3U
            #EXT-X-VERSION:7
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="Default",DEFAULT=YES,AUTOSELECT=YES,URI="$aUri"
            #EXT-X-STREAM-INF:BANDWIDTH=$bandwidth,RESOLUTION=${width}x$height,CODECS="$codecs",AUDIO="aud"
            $vUri
        """.trimIndent()
        return toHlsDataUri(master)
    }

    private data class VttCue(
        val startMs: Long,
        val endMs: Long,
        val timingLine: String,
        val text: String
    )

    private fun parseVttTimeMs(ts: String): Long {
        val clean = ts.trim().replace(',', '.')
        val parts = clean.split(":")
        if (parts.size !in 2..3) return -1L
        val secParts = parts.last().split(".")
        val sec = secParts[0].toLongOrNull() ?: return -1L
        val ms = if (secParts.size > 1) secParts[1].padEnd(3, '0').take(3).toLongOrNull() ?: 0L else 0L
        val min = parts[parts.size - 2].toLongOrNull() ?: return -1L
        val hr = if (parts.size == 3) parts[0].toLongOrNull() ?: 0L else 0L
        return ((hr * 3600L + min * 60L + sec) * 1000L) + ms
    }

    private fun parseVttCues(vtt: String): List<VttCue> {
        val cues = ArrayList<VttCue>()
        val lines = vtt.replace("\r\n", "\n").replace("\r", "\n").split("\n")
        var i = 0
        while (i < lines.size) {
            val line = lines[i].trim()
            if (line.contains("-->")) {
                val arrowIdx = line.indexOf("-->")
                val startStr = line.substring(0, arrowIdx).trim()
                val rest = line.substring(arrowIdx + 3).trim()
                val endStr = rest.split(Regex("\\s+")).firstOrNull().orEmpty()
                val startMs = parseVttTimeMs(startStr)
                val endMs = parseVttTimeMs(endStr)
                i++
                val textLines = ArrayList<String>()
                while (i < lines.size && lines[i].isNotBlank()) {
                    val cleaned = lines[i].replace(Regex("<[^>]+>"), "").trim()
                    if (cleaned.isNotEmpty()) textLines.add(cleaned)
                    i++
                }
                val txt = cleanText(textLines.joinToString(" "))
                if (startMs >= 0 && endMs > startMs && txt.isNotEmpty()) {
                    cues.add(VttCue(startMs, endMs, line, txt))
                }
            } else {
                i++
            }
        }
        return cues
    }

    private suspend fun buildBilingualVttDataUri(viUrl: String, origUrl: String): String? {
        return try {
            val viRaw = app.get(viUrl, timeout = 5).text
            val origRaw = app.get(origUrl, timeout = 5).text
            if (viRaw.isBlank() || origRaw.isBlank()) return null
            val viCues = parseVttCues(viRaw)
            val origCues = parseVttCues(origRaw)
            if (viCues.isEmpty()) return null

            val sb = StringBuilder("WEBVTT\n\n")
            for ((idx, vc) in viCues.withIndex()) {
                var bestOrig = ""
                var bestOverlap = 0L
                for (oc in origCues) {
                    val overlap = min(vc.endMs, oc.endMs) - maxOf(vc.startMs, oc.startMs)
                    if (overlap > bestOverlap) {
                        bestOverlap = overlap
                        bestOrig = oc.text
                    }
                }
                if (bestOrig.isEmpty() && idx < origCues.size) {
                    bestOrig = origCues[idx].text
                }
                sb.append(vc.timingLine).append("\n")
                sb.append(vc.text)
                if (bestOrig.isNotEmpty() && bestOrig != vc.text) {
                    sb.append("\n").append(bestOrig)
                }
                sb.append("\n\n")
            }
            val b64 = Base64.encodeToString(sb.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            "data:text/vtt;base64,$b64"
        } catch (_: Throwable) {
            null
        }
    }

    private fun getCodecFamily(mimeType: String): String {
        val m = mimeType.lowercase()
        return when {
            m.contains("avc1") -> "avc1"
            m.contains("av01") -> "av01"
            m.contains("vp9") || m.contains("vp09") -> "vp9"
            else -> ""
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val vid = extractVideoId(data)
        if (vid.isEmpty()) return false
        var found = false
        val ytHeaders = mapOf("Referer" to "$mainUrl/", "Origin" to mainUrl)

        for (client in listOf("ANDROID", "IOS", "ANDROID_VR")) {
            val res = requestInnerTube("player", mapOf("videoId" to vid), client) ?: continue
            val sd = res.path("streamingData")
            if (sd.isMissingNode) continue

            // Subtitles + auto-translated (vi, en, zh-Hans) + bilingual
            val captions = res.path("captions").path("playerCaptionsTracklistRenderer").path("captionTracks")
            if (captions.isArray) {
                var viOrigUrl = ""
                var enOrigUrl = ""
                var zhOrigUrl = ""
                var translatable = ""
                var origForBilingual = ""
                for (ct in captions) {
                    val base = ct.path("baseUrl").asText("")
                    if (base.isEmpty()) continue
                    val vtt = if (base.contains("fmt=")) base.replace(Regex("fmt=[^&]*"), "fmt=vtt") else "$base&fmt=vtt"
                    val langCode = ct.path("languageCode").asText("")
                    val label = getRunsText(ct.path("name")).ifEmpty { langCode }
                    if (langCode.startsWith("vi") && viOrigUrl.isEmpty()) viOrigUrl = vtt
                    if (langCode.startsWith("en") && enOrigUrl.isEmpty()) enOrigUrl = vtt
                    if (langCode.startsWith("zh") && zhOrigUrl.isEmpty()) zhOrigUrl = vtt
                    if (!langCode.startsWith("vi") && origForBilingual.isEmpty()) origForBilingual = vtt
                    if (translatable.isEmpty() && ct.path("isTranslatable").asBoolean(true)) translatable = vtt
                    subtitleCallback.invoke(newSubtitleFile(label, vtt))
                }
                if (translatable.isNotEmpty()) {
                    if (viOrigUrl.isEmpty()) {
                        subtitleCallback.invoke(newSubtitleFile("Tiếng Việt (Tự dịch)", "$translatable&tlang=vi"))
                    }
                    if (enOrigUrl.isEmpty()) {
                        subtitleCallback.invoke(newSubtitleFile("English (Auto)", "$translatable&tlang=en"))
                    }
                    if (zhOrigUrl.isEmpty()) {
                        subtitleCallback.invoke(newSubtitleFile("中文 (Auto)", "$translatable&tlang=zh-Hans"))
                    }
                }
                val viUrl = viOrigUrl.ifEmpty { if (translatable.isNotEmpty()) "$translatable&tlang=vi" else "" }
                val origUrl = origForBilingual.ifEmpty { translatable }
                if (viUrl.isNotEmpty() && origUrl.isNotEmpty() && viUrl != origUrl) {
                    buildBilingualVttDataUri(viUrl, origUrl)?.let { bilingualUri ->
                        subtitleCallback.invoke(newSubtitleFile("Song ngữ (Việt + Gốc)", bilingualUri))
                    }
                }
            }

            val hls = sd.path("hlsManifestUrl").asText("")
            if (hls.isNotEmpty()) {
                callback.invoke(
                    newExtractorLink(name, "$name HLS", hls, ExtractorLinkType.M3U8) {
                        this.headers = ytHeaders
                        this.quality = Qualities.P1080.value
                    }
                )
                found = true
            }

            // Muxed 360p MP4
            val formats = sd.path("formats")
            if (formats.isArray) {
                for (f in formats) {
                    val fUrl = f.path("url").asText("")
                    if (fUrl.isEmpty() || !f.path("mimeType").asText("").contains("video/mp4")) continue
                    val h = f.path("height").asInt(360)
                    callback.invoke(
                        newExtractorLink(name, "$name ${h}p MP4", fUrl, ExtractorLinkType.VIDEO) {
                            this.headers = ytHeaders
                            this.quality = h
                        }
                    )
                    found = true
                }
            }

            // Adaptive 2160p / 1440p / 1080p / 720p Master fMP4 HLS (Video + Audio) via sidx
            val adaptive = sd.path("adaptiveFormats")
            if (adaptive.isArray) {
                var bestAudio: JsonNode? = null
                for (af in adaptive) {
                    if (af.path("mimeType").asText("").contains("audio/mp4") && af.has("url") && af.has("initRange") && af.has("indexRange")) {
                        if (bestAudio == null || af.path("itag").asInt(0) == 140) {
                            bestAudio = af
                            if (af.path("itag").asInt(0) == 140) break
                        }
                    }
                }
                val audioM3u8 = if (bestAudio != null) {
                    val aInit = "${bestAudio.path("initRange").path("start").asText()}-${bestAudio.path("initRange").path("end").asText()}"
                    val aIdx = "${bestAudio.path("indexRange").path("start").asText()}-${bestAudio.path("indexRange").path("end").asText()}"
                    buildFmp4MediaM3u8Text(bestAudio.path("url").asText(), aInit, aIdx, 2)
                } else null

                if (audioM3u8 != null) {
                    for (targetH in listOf(2160, 1440, 1080, 720)) {
                        val candidates = adaptive.filter {
                            val qLbl = it.path("qualityLabel").asText("")
                            val qH = Regex("(\\d{3,4})p", RegexOption.IGNORE_CASE).find(qLbl)?.groupValues?.get(1)?.toIntOrNull()
                                ?: it.path("height").asInt(0)
                            it.path("mimeType").asText("").contains("video/mp4") &&
                                qH == targetH &&
                                it.has("url") && it.has("initRange") && it.has("indexRange")
                        }
                        if (candidates.isEmpty()) continue

                        val codecOrder = listOf("avc1", "av01")
                        for (codecFam in codecOrder) {
                            val vf = candidates.firstOrNull { getCodecFamily(it.path("mimeType").asText("")) == codecFam }
                                ?: continue
                            val vInit = "${vf.path("initRange").path("start").asText()}-${vf.path("initRange").path("end").asText()}"
                            val vIdx = "${vf.path("indexRange").path("start").asText()}-${vf.path("indexRange").path("end").asText()}"
                            val videoM3u8 = buildFmp4MediaM3u8Text(vf.path("url").asText(), vInit, vIdx, 2) ?: continue

                            val defaultW = when (targetH) {
                                2160 -> 3840
                                1440 -> 2560
                                1080 -> 1920
                                else -> 1280
                            }
                            val defaultBw = when (targetH) {
                                2160 -> 14000000
                                1440 -> 7500000
                                1080 -> 3500000
                                else -> 1800000
                            }
                            val w = vf.path("width").asInt(0).takeIf { it > 0 } ?: defaultW
                            val h = vf.path("height").asInt(0).takeIf { it > 0 } ?: targetH
                            val bw = vf.path("bitrate").asInt(0).takeIf { it > 0 } ?: defaultBw
                            val codecs = when (codecFam) {
                                "av01" -> "av01.0.12M.08,mp4a.40.2"
                                else -> when {
                                    targetH >= 1080 -> "avc1.640028,mp4a.40.2"
                                    else -> "avc1.4D401F,mp4a.40.2"
                                }
                            }
                            val codecLabel = if (codecFam == "av01") "AV1" else "H.264"
                            val masterUri = buildFmp4MasterDataUri(videoM3u8, audioM3u8, w, h, bw, codecs)
                            callback.invoke(
                                newExtractorLink(name, "$name ${targetH}p $codecLabel (fMP4 HLS)", masterUri, ExtractorLinkType.M3U8) {
                                    this.headers = ytHeaders
                                    this.quality = targetH
                                }
                            )
                            found = true
                        }
                    }
                }
            }
            if (found) return true
        }

        // Fallback Piped / Invidious
        for (inst in PIPED_INSTANCES) {
            val pj = fetchJsonSafe("$inst/streams/$vid") ?: continue
            val hls = pj.path("hls").asText("")
            if (hls.isNotEmpty()) {
                callback.invoke(newExtractorLink(name, "$name Piped HLS", hls, ExtractorLinkType.M3U8) { this.quality = Qualities.P1080.value })
                return true
            }
        }
        return found
    }
}
