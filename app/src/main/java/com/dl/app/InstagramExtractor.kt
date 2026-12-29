package com.dl.app

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URL

object InstagramExtractor {

    data class IgMediaItem(
        val url: String,
        val isVideo: Boolean,
        val thumbnail: String
    )

    data class IgPostResult(
        val shortcode: String,
        val title: String,
        val uploader: String,
        val thumbnail: String,
        val items: List<IgMediaItem>,
        val requiresLogin: Boolean = false
    )

    private const val IG_ALPHABET =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    private const val IG_APP_ID = "936619743392459"
    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val postRegex =
        Regex("(?:instagram\\.com|instagr\\.am)/(?:[^/]+/)?(?:p|reel|reels|tv)/([A-Za-z0-9_-]+)", RegexOption.IGNORE_CASE)

    fun isInstagramUrl(url: String): Boolean =
        url.contains("instagram.com", ignoreCase = true) || url.contains("instagr.am", ignoreCase = true)

    fun isPhotoPostCandidate(url: String): Boolean =
        isInstagramUrl(url) && Regex("/p/[A-Za-z0-9_-]+", RegexOption.IGNORE_CASE).containsMatchIn(url)

    fun extractShortcode(url: String): String? =
        postRegex.find(url)?.groupValues?.getOrNull(1)

    fun extract(url: String, cookieHeader: String?): IgPostResult? {
        val shortcode = extractShortcode(url) ?: return null
        var sawLoginWall = false

        // 1. Authenticated Mobile API (most reliable for full carousels & private accounts)
        if (!cookieHeader.isNullOrBlank() && shortcode.length <= 15) {
            val mediaId = shortcodeToMediaId(shortcode)
            if (mediaId != null) {
                val res = fetchFromMediaApi(shortcode, mediaId, cookieHeader)
                if (res != null && res.items.isNotEmpty()) return res
                if (res?.requiresLogin == true) sawLoginWall = true
            }
        }

        // 2. Public Embed Endpoint (works without login for public posts & carousels)
        val embedRes = fetchFromEmbed(shortcode, cookieHeader)
        if (embedRes != null && embedRes.items.isNotEmpty()) return embedRes
        if (embedRes?.requiresLogin == true) sawLoginWall = true

        // 3. Direct Post JSON (?__a=1&__d=dis) when cookies are available
        if (!cookieHeader.isNullOrBlank()) {
            val jsonRes = fetchFromPostJson(shortcode, cookieHeader)
            if (jsonRes != null && jsonRes.items.isNotEmpty()) return jsonRes
            if (jsonRes?.requiresLogin == true) sawLoginWall = true
        }

        // 4. Fallback: Direct page HTML meta tags
        val htmlRes = fetchFromPageHtml(shortcode, cookieHeader)
        if (htmlRes != null && htmlRes.items.isNotEmpty()) return htmlRes
        if (htmlRes?.requiresLogin == true) sawLoginWall = true

        return if (sawLoginWall) {
            IgPostResult(shortcode, "Instagram Post", "", "", emptyList(), requiresLogin = true)
        } else {
            null
        }
    }

    private fun shortcodeToMediaId(shortcode: String): String? {
        var id = BigInteger.ZERO
        val base = BigInteger.valueOf(64)
        for (ch in shortcode) {
            val idx = IG_ALPHABET.indexOf(ch)
            if (idx < 0) return null
            id = id.multiply(base).add(BigInteger.valueOf(idx.toLong()))
        }
        return id.toString()
    }

    private fun fetchFromMediaApi(shortcode: String, mediaId: String, cookieHeader: String): IgPostResult? {
        val resp = httpGet(
            "https://i.instagram.com/api/v1/media/$mediaId/info/",
            mapOf(
                "User-Agent" to DESKTOP_UA,
                "X-IG-App-ID" to IG_APP_ID,
                "Accept" to "application/json",
                "Cookie" to cookieHeader
            )
        ) ?: return null

        if (resp.code == 401 || resp.code == 403 || resp.body.contains("login_required", true)) {
            return IgPostResult(shortcode, "Instagram Post", "", "", emptyList(), requiresLogin = true)
        }
        if (resp.code != 200) return null

        return try {
            val root = JSONObject(resp.body)
            val item = root.optJSONArray("items")?.optJSONObject(0) ?: return null
            parseV1MediaItem(shortcode, item)
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchFromPostJson(shortcode: String, cookieHeader: String): IgPostResult? {
        val resp = httpGet(
            "https://www.instagram.com/p/$shortcode/?__a=1&__d=dis",
            mapOf(
                "User-Agent" to DESKTOP_UA,
                "X-IG-App-ID" to IG_APP_ID,
                "Accept" to "application/json",
                "Referer" to "https://www.instagram.com/p/$shortcode/",
                "Cookie" to cookieHeader
            )
        ) ?: return null

        if (resp.finalUrl.contains("/accounts/login", true) || resp.body.contains("login_required", true)) {
            return IgPostResult(shortcode, "Instagram Post", "", "", emptyList(), requiresLogin = true)
        }
        if (resp.code != 200 || !resp.body.trimStart().startsWith("{")) return null

        return try {
            val root = JSONObject(resp.body)
            val v1Item = root.optJSONArray("items")?.optJSONObject(0)
            if (v1Item != null) return parseV1MediaItem(shortcode, v1Item)

            val gql = root.optJSONObject("graphql")?.optJSONObject("shortcode_media")
            if (gql != null) return parseShortcodeMedia(shortcode, gql)
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchFromEmbed(shortcode: String, cookieHeader: String?): IgPostResult? {
        val headers = LinkedHashMap<String, String>().apply {
            put("User-Agent", DESKTOP_UA)
            put("Accept", "text/html,application/xhtml+xml")
            put("Accept-Language", "en-US,en;q=0.9")
            if (!cookieHeader.isNullOrBlank()) put("Cookie", cookieHeader)
        }
        val resp = httpGet("https://www.instagram.com/p/$shortcode/embed/captioned/", headers) ?: return null
        if (resp.code != 200) return null
        val html = resp.body

        // Attempt 1: Embedded contextJSON -> gql_data -> shortcode_media (supports full carousels)
        val ctxMatch = Regex("\"contextJSON\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"").find(html)
        if (ctxMatch != null) {
            try {
                val rawEscaped = ctxMatch.groupValues[1]
                val decoded = JSONObject("{\"v\":\"$rawEscaped\"}").getString("v")
                val ctxObj = JSONObject(decoded)
                val media = ctxObj.optJSONObject("gql_data")?.optJSONObject("shortcode_media")
                if (media != null) {
                    val parsed = parseShortcodeMedia(shortcode, media)
                    if (parsed.items.isNotEmpty()) return parsed
                }
            } catch (_: Exception) {}
        }

        // Attempt 2: Direct EmbeddedMediaImage tag (single photo fallback)
        val imgMatch = Regex("<img[^>]+class=\"[^\"]*EmbeddedMediaImage[^\"]*\"[^>]+src=\"([^\"]+)\"", RegexOption.IGNORE_CASE)
            .find(html)
            ?: Regex("<img[^>]+src=\"([^\"]+)\"[^>]+class=\"[^\"]*EmbeddedMediaImage[^\"]*\"", RegexOption.IGNORE_CASE)
                .find(html)

        if (imgMatch != null) {
            val imgUrl = unescapeHtml(imgMatch.groupValues[1])
            val user = Regex("class=\"UsernameText\"[^>]*>([^<]+)<", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            val captionRaw = Regex("<div class=\"Caption\"[^>]*>([\\s\\S]*?)</div>", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1).orEmpty()
            val caption = captionRaw
                .replace(Regex("<[^>]+>"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            val cleanTitle = cleanTitle(caption, user)
            return IgPostResult(
                shortcode = shortcode,
                title = cleanTitle,
                uploader = user,
                thumbnail = imgUrl,
                items = listOf(IgMediaItem(imgUrl, isVideo = false, thumbnail = imgUrl))
            )
        }

        if (html.contains("Watch on Instagram", true) || html.contains("Log in to see", true)) {
            return IgPostResult(shortcode, "Instagram Post", "", "", emptyList(), requiresLogin = true)
        }
        return null
    }

    private fun fetchFromPageHtml(shortcode: String, cookieHeader: String?): IgPostResult? {
        val headers = LinkedHashMap<String, String>().apply {
            put("User-Agent", DESKTOP_UA)
            put("Accept", "text/html,application/xhtml+xml")
            put("Accept-Language", "en-US,en;q=0.9")
            if (!cookieHeader.isNullOrBlank()) put("Cookie", cookieHeader)
        }
        val resp = httpGet("https://www.instagram.com/p/$shortcode/", headers) ?: return null
        if (resp.finalUrl.contains("/accounts/login", true)) {
            return IgPostResult(shortcode, "Instagram Post", "", "", emptyList(), requiresLogin = true)
        }
        if (resp.code != 200) return null
        val html = resp.body

        val ogImg = Regex("<meta[^>]+property=\"og:image\"[^>]+content=\"([^\"]+)\"", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.getOrNull(1)?.let { unescapeHtml(it) }
            ?: return null

        val ogTitle = Regex("<meta[^>]+property=\"og:title\"[^>]+content=\"([^\"]+)\"", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.getOrNull(1)?.let { unescapeHtml(it) }.orEmpty()

        return IgPostResult(
            shortcode = shortcode,
            title = cleanTitle(ogTitle, ""),
            uploader = "",
            thumbnail = ogImg,
            items = listOf(IgMediaItem(ogImg, isVideo = false, thumbnail = ogImg))
        )
    }

    private fun parseV1MediaItem(shortcode: String, item: JSONObject): IgPostResult {
        val user = item.optJSONObject("user")?.optString("username", "").orEmpty()
        val caption = item.optJSONObject("caption")?.optString("text", "").orEmpty()
        val title = cleanTitle(caption, user)

        val mediaList = ArrayList<IgMediaItem>()
        val carousel = item.optJSONArray("carousel_media")
        if (carousel != null && carousel.length() > 0) {
            for (i in 0 until carousel.length()) {
                val slide = carousel.optJSONObject(i) ?: continue
                extractV1Single(slide)?.let { mediaList.add(it) }
            }
        } else {
            extractV1Single(item)?.let { mediaList.add(it) }
        }

        val thumb = mediaList.firstOrNull()?.thumbnail.orEmpty()
        return IgPostResult(shortcode, title, user, thumb, mediaList)
    }

    private fun extractV1Single(obj: JSONObject): IgMediaItem? {
        val bestImg = pickBestCandidateUrl(obj.optJSONObject("image_versions2")?.optJSONArray("candidates"))
        val bestVid = pickBestCandidateUrl(obj.optJSONArray("video_versions"))
        val isVideo = obj.optInt("media_type", 1) == 2 && bestVid.isNotBlank()
        return when {
            isVideo -> IgMediaItem(bestVid, isVideo = true, thumbnail = bestImg)
            bestImg.isNotBlank() -> IgMediaItem(bestImg, isVideo = false, thumbnail = bestImg)
            else -> null
        }
    }

    private fun pickBestCandidateUrl(arr: JSONArray?): String {
        if (arr == null || arr.length() == 0) return ""
        var bestUrl = ""
        var bestArea = -1L
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            val u = c.optString("url", "")
            if (u.isBlank()) continue
            val area = c.optLong("width", 0L) * c.optLong("height", 0L)
            if (area > bestArea || bestUrl.isBlank()) {
                bestArea = area
                bestUrl = u
            }
        }
        return bestUrl
    }

    private fun parseShortcodeMedia(shortcode: String, media: JSONObject): IgPostResult {
        val user = media.optJSONObject("owner")?.optString("username", "").orEmpty()
        val capEdges = media.optJSONObject("edge_media_to_caption")?.optJSONArray("edges")
        val caption = capEdges?.optJSONObject(0)?.optJSONObject("node")?.optString("text", "").orEmpty()
        val title = cleanTitle(caption, user)

        val mediaList = ArrayList<IgMediaItem>()
        val sidecar = media.optJSONObject("edge_sidecar_to_children")?.optJSONArray("edges")
        if (sidecar != null && sidecar.length() > 0) {
            for (i in 0 until sidecar.length()) {
                val node = sidecar.optJSONObject(i)?.optJSONObject("node") ?: continue
                extractGqlSingle(node)?.let { mediaList.add(it) }
            }
        } else {
            extractGqlSingle(media)?.let { mediaList.add(it) }
        }

        val thumb = mediaList.firstOrNull()?.thumbnail ?: media.optString("display_url", "")
        return IgPostResult(shortcode, title, user, thumb, mediaList)
    }

    private fun extractGqlSingle(node: JSONObject): IgMediaItem? {
        val isVideo = node.optBoolean("is_video", false)
        val displayUrl = node.optString("display_url", "")
        val videoUrl = node.optString("video_url", "")
        return when {
            isVideo && videoUrl.isNotBlank() -> IgMediaItem(videoUrl, isVideo = true, thumbnail = displayUrl)
            displayUrl.isNotBlank() -> IgMediaItem(displayUrl, isVideo = false, thumbnail = displayUrl)
            else -> null
        }
    }

    private fun cleanTitle(caption: String, username: String): String {
        val cleaned = caption.replace(Regex("\\s+"), " ").trim()
        return when {
            cleaned.isNotBlank() -> cleaned.take(90)
            username.isNotBlank() -> "@$username · Instagram"
            else -> "Instagram Post"
        }
    }

    private fun unescapeHtml(input: String): String =
        input.replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")

    private data class HttpResp(val code: Int, val body: String, val finalUrl: String)

    private fun httpGet(urlStr: String, headers: Map<String, String>): HttpResp? {
        return try {
            val conn = URL(urlStr).openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = true
            conn.connectTimeout = 9000
            conn.readTimeout = 9000
            for ((k, v) in headers) conn.setRequestProperty(k, v)
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            HttpResp(code, body, conn.url.toString())
        } catch (_: Exception) {
            null
        }
    }
}
