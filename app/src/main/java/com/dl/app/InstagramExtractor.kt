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
        val requiresLogin: Boolean = false,
        val errorReason: String = ""
    )

    private const val IG_ALPHABET =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    private const val IG_APP_ID = "936619743392459"
    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val postRegex = Regex(
        "(?:instagram\\.com|instagr\\.am)/(?:[^/]+/)?(?:p|reel|reels|tv)/([A-Za-z0-9_-]+)",
        RegexOption.IGNORE_CASE
    )

    fun isInstagramUrl(url: String): Boolean =
        url.contains("instagram.com", ignoreCase = true) ||
            url.contains("instagr.am", ignoreCase = true)

    fun isPhotoPostCandidate(url: String): Boolean =
        isInstagramUrl(url) && (
            Regex("/p/[A-Za-z0-9_-]+", RegexOption.IGNORE_CASE).containsMatchIn(url) ||
                Regex("/share/", RegexOption.IGNORE_CASE).containsMatchIn(url)
            )

    fun extractShortcode(url: String): String? =
        postRegex.find(url)?.groupValues?.getOrNull(1)

    fun extract(url: String, cookieHeader: String?): IgPostResult? {
        val resolvedUrl = resolveShareUrl(url, cookieHeader)
        val shortcode = extractShortcode(resolvedUrl)
            ?: return IgPostResult(
                shortcode = "",
                title = "Instagram Post",
                uploader = "",
                thumbnail = "",
                items = emptyList(),
                errorReason = "Could not parse Instagram post link"
            )

        val trace = ArrayList<String>()
        var sawLoginWall = false

        // 1. Web API v1 with CSRF token (best when Instagram is signed in)
        if (!cookieHeader.isNullOrBlank() && shortcode.length <= 15) {
            val mediaId = shortcodeToMediaId(shortcode)
            if (mediaId != null) {
                val res = fetchFromMediaApi(shortcode, mediaId, cookieHeader, trace)
                if (res != null && res.items.isNotEmpty()) return res
                if (res?.requiresLogin == true) sawLoginWall = true
            }
        }

        // 2. Embed endpoints (public posts & carousels)
        for (embedPath in listOf("embed/captioned/", "embed/")) {
            val embedRes = fetchFromEmbed(shortcode, embedPath, cookieHeader, trace)
            if (embedRes != null && embedRes.items.isNotEmpty()) return embedRes
            if (embedRes?.requiresLogin == true) sawLoginWall = true
        }

        // 3. Direct Post JSON when cookies are present
        if (!cookieHeader.isNullOrBlank()) {
            val jsonRes = fetchFromPostJson(shortcode, cookieHeader, trace)
            if (jsonRes != null && jsonRes.items.isNotEmpty()) return jsonRes
            if (jsonRes?.requiresLogin == true) sawLoginWall = true
        }

        // 4. HTML meta tag fallback (og:image / twitter:image)
        val htmlRes = fetchFromPageHtml(shortcode, cookieHeader, trace)
        if (htmlRes != null && htmlRes.items.isNotEmpty()) return htmlRes
        if (htmlRes?.requiresLogin == true) sawLoginWall = true

        val summary = trace.joinToString(" · ").ifBlank { "no media found" }
        return IgPostResult(
            shortcode = shortcode,
            title = "Instagram Post",
            uploader = "",
            thumbnail = "",
            items = emptyList(),
            requiresLogin = sawLoginWall,
            errorReason = summary
        )
    }

    private fun resolveShareUrl(urlStr: String, cookieHeader: String?): String {
        var current = urlStr.trim()
        for (hop in 0 until 4) {
            if (!current.contains("/share/", ignoreCase = true)) return current
            try {
                val conn = URL(current).openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 7000
                conn.readTimeout = 7000
                conn.setRequestProperty("User-Agent", DESKTOP_UA)
                if (!cookieHeader.isNullOrBlank()) conn.setRequestProperty("Cookie", cookieHeader)
                val code = conn.responseCode
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (code in 300..399 && !loc.isNullOrBlank()) {
                    current = if (loc.startsWith("http", ignoreCase = true)) loc
                    else URL(URL(current), loc).toString()
                } else {
                    break
                }
            } catch (_: Exception) {
                break
            }
        }
        return current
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

    private fun extractCookieValue(cookieHeader: String?, name: String): String {
        if (cookieHeader.isNullOrBlank()) return ""
        for (part in cookieHeader.split(";")) {
            val idx = part.indexOf('=')
            if (idx <= 0) continue
            if (part.substring(0, idx).trim().equals(name, ignoreCase = true)) {
                return part.substring(idx + 1).trim()
            }
        }
        return ""
    }

    private fun fetchFromMediaApi(
        shortcode: String,
        mediaId: String,
        cookieHeader: String,
        trace: MutableList<String>
    ): IgPostResult? {
        val csrf = extractCookieValue(cookieHeader, "csrftoken")
        val headers = LinkedHashMap<String, String>().apply {
            put("User-Agent", DESKTOP_UA)
            put("X-IG-App-ID", IG_APP_ID)
            put("X-Requested-With", "XMLHttpRequest")
            put("Accept", "*/*")
            put("Referer", "https://www.instagram.com/p/$shortcode/")
            put("Cookie", cookieHeader)
            if (csrf.isNotBlank()) put("X-CSRFToken", csrf)
        }

        val resp = httpGet("https://www.instagram.com/api/v1/media/$mediaId/info/", headers)
        if (resp == null) {
            trace.add("api:net")
            return null
        }

        if (resp.code == 401 || resp.code == 403 ||
            resp.finalUrl.contains("/accounts/login", true) ||
            resp.body.contains("login_required", true)
        ) {
            trace.add("api:${resp.code}-login")
            return IgPostResult(shortcode, "Instagram Post", "", "", emptyList(), requiresLogin = true)
        }
        if (resp.code != 200 || !resp.body.trimStart().startsWith("{")) {
            trace.add("api:${resp.code}")
            return null
        }

        return try {
            val item = JSONObject(resp.body).optJSONArray("items")?.optJSONObject(0)
            if (item == null) {
                trace.add("api:empty")
                return null
            }
            val parsed = parseV1MediaItem(shortcode, item)
            if (parsed.items.isEmpty()) trace.add("api:no-media")
            parsed
        } catch (_: Exception) {
            trace.add("api:parse")
            null
        }
    }

    private fun fetchFromPostJson(
        shortcode: String,
        cookieHeader: String,
        trace: MutableList<String>
    ): IgPostResult? {
        val csrf = extractCookieValue(cookieHeader, "csrftoken")
        val headers = LinkedHashMap<String, String>().apply {
            put("User-Agent", DESKTOP_UA)
            put("X-IG-App-ID", IG_APP_ID)
            put("X-Requested-With", "XMLHttpRequest")
            put("Accept", "application/json")
            put("Referer", "https://www.instagram.com/p/$shortcode/")
            put("Cookie", cookieHeader)
            if (csrf.isNotBlank()) put("X-CSRFToken", csrf)
        }

        val resp = httpGet("https://www.instagram.com/p/$shortcode/?__a=1&__d=dis", headers)
        if (resp == null) {
            trace.add("json:net")
            return null
        }

        if (resp.finalUrl.contains("/accounts/login", true) ||
            resp.body.contains("login_required", true)
        ) {
            trace.add("json:${resp.code}-login")
            return IgPostResult(shortcode, "Instagram Post", "", "", emptyList(), requiresLogin = true)
        }
        if (resp.code != 200 || !resp.body.trimStart().startsWith("{")) {
            trace.add("json:${resp.code}")
            return null
        }

        return try {
            val root = JSONObject(resp.body)
            val v1Item = root.optJSONArray("items")?.optJSONObject(0)
            if (v1Item != null) return parseV1MediaItem(shortcode, v1Item)

            val gql = root.optJSONObject("graphql")?.optJSONObject("shortcode_media")
            if (gql != null) return parseShortcodeMedia(shortcode, gql)

            trace.add("json:empty")
            null
        } catch (_: Exception) {
            trace.add("json:parse")
            null
        }
    }

    private fun fetchFromEmbed(
        shortcode: String,
        embedPath: String,
        cookieHeader: String?,
        trace: MutableList<String>
    ): IgPostResult? {
        val tag = if (embedPath.contains("captioned")) "embC" else "emb"
        val headers = LinkedHashMap<String, String>().apply {
            put("User-Agent", DESKTOP_UA)
            put("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            put("Accept-Language", "en-US,en;q=0.9")
            put("Sec-Fetch-Dest", "document")
            put("Sec-Fetch-Mode", "navigate")
            if (!cookieHeader.isNullOrBlank()) put("Cookie", cookieHeader)
        }

        val resp = httpGet("https://www.instagram.com/p/$shortcode/$embedPath", headers)
        if (resp == null) {
            trace.add("$tag:net")
            return null
        }
        if (resp.code != 200) {
            trace.add("$tag:${resp.code}")
            return null
        }
        val html = resp.body

        // A. Embedded contextJSON -> gql_data -> shortcode_media (supports full carousels)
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

        // B. Direct display_url fallback inside embed scripts
        val normalized = html.replace("\\\"", "\"").replace("\\/", "/")
        val urlSet = LinkedHashSet<String>()
        val displayRegex = Regex("\"display_url\"\\s*:\\s*\"(https://[^\"]+)\"")
        for (m in displayRegex.findAll(normalized)) {
            val cleaned = cleanMediaUrl(m.groupValues[1])
            if (cleaned.startsWith("https://")) urlSet.add(cleaned)
        }
        if (urlSet.isNotEmpty()) {
            val user = Regex("class=[\"']UsernameText[\"'][^>]*>([^<]+)<", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            val items = urlSet.map { IgMediaItem(it, isVideo = false, thumbnail = it) }
            return IgPostResult(shortcode, cleanTitle("", user), user, items.first().url, items)
        }

        // C. EmbeddedMediaImage tag (any attribute order or quote style)
        val imgTag = Regex("<img\\b[^>]*EmbeddedMediaImage[^>]*>", RegexOption.IGNORE_CASE).find(html)?.value
        val srcVal = imgTag?.let {
            Regex("\\bsrc\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
                .find(it)?.groupValues?.getOrNull(1)
        }
        if (!srcVal.isNullOrBlank()) {
            val imgUrl = cleanMediaUrl(srcVal)
            val user = Regex("class=[\"']UsernameText[\"'][^>]*>([^<]+)<", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            val captionRaw = Regex("<div\\s+class=[\"']Caption[\"'][^>]*>([\\s\\S]*?)</div>", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1).orEmpty()
            val caption = captionRaw.replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim()
            return IgPostResult(
                shortcode = shortcode,
                title = cleanTitle(caption, user),
                uploader = user,
                thumbnail = imgUrl,
                items = listOf(IgMediaItem(imgUrl, isVideo = false, thumbnail = imgUrl))
            )
        }

        if (html.contains("Watch on Instagram", true) ||
            html.contains("Log in to see", true) ||
            html.contains("accounts/login", true)
        ) {
            trace.add("$tag:login")
            return IgPostResult(shortcode, "Instagram Post", "", "", emptyList(), requiresLogin = true)
        }

        trace.add("$tag:no-img")
        return null
    }

    private fun fetchFromPageHtml(
        shortcode: String,
        cookieHeader: String?,
        trace: MutableList<String>
    ): IgPostResult? {
        val headers = LinkedHashMap<String, String>().apply {
            put("User-Agent", DESKTOP_UA)
            put("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            put("Accept-Language", "en-US,en;q=0.9")
            put("Sec-Fetch-Dest", "document")
            put("Sec-Fetch-Mode", "navigate")
            if (!cookieHeader.isNullOrBlank()) put("Cookie", cookieHeader)
        }

        val resp = httpGet("https://www.instagram.com/p/$shortcode/", headers)
        if (resp == null) {
            trace.add("html:net")
            return null
        }
        if (resp.finalUrl.contains("/accounts/login", true)) {
            trace.add("html:login")
            return IgPostResult(shortcode, "Instagram Post", "", "", emptyList(), requiresLogin = true)
        }
        if (resp.code != 200) {
            trace.add("html:${resp.code}")
            return null
        }

        val html = resp.body
        val ogImg = extractMetaContent(html, "og:image")
            ?: extractMetaContent(html, "twitter:image")
        if (ogImg.isNullOrBlank()) {
            trace.add("html:no-og")
            return null
        }

        val cleanImg = cleanMediaUrl(ogImg)
        val ogTitle = extractMetaContent(html, "og:title").orEmpty()
        return IgPostResult(
            shortcode = shortcode,
            title = cleanTitle(ogTitle, ""),
            uploader = "",
            thumbnail = cleanImg,
            items = listOf(IgMediaItem(cleanImg, isVideo = false, thumbnail = cleanImg))
        )
    }

    private fun extractMetaContent(html: String, key: String): String? {
        val metaTagRegex = Regex("<meta\\b[^>]*>", RegexOption.IGNORE_CASE)
        val keyMatchRegex = Regex(
            "\\b(?:property|name)\\s*=\\s*[\"']${Regex.escape(key)}[\"']",
            RegexOption.IGNORE_CASE
        )
        val contentRegex = Regex("\\bcontent\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
        for (m in metaTagRegex.findAll(html)) {
            val tag = m.value
            if (keyMatchRegex.containsMatchIn(tag)) {
                val content = contentRegex.find(tag)?.groupValues?.getOrNull(1)
                if (!content.isNullOrBlank()) return unescapeHtml(content)
            }
        }
        return null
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
            isVideo -> IgMediaItem(cleanMediaUrl(bestVid), isVideo = true, thumbnail = cleanMediaUrl(bestImg))
            bestImg.isNotBlank() -> IgMediaItem(cleanMediaUrl(bestImg), isVideo = false, thumbnail = cleanMediaUrl(bestImg))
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

        val thumb = mediaList.firstOrNull()?.thumbnail
            ?: cleanMediaUrl(media.optString("display_url", ""))
        return IgPostResult(shortcode, title, user, thumb, mediaList)
    }

    private fun extractGqlSingle(node: JSONObject): IgMediaItem? {
        val isVideo = node.optBoolean("is_video", false)
        val displayUrl = cleanMediaUrl(node.optString("display_url", ""))
        val videoUrl = cleanMediaUrl(node.optString("video_url", ""))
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

    private fun cleanMediaUrl(raw: String): String =
        unescapeHtml(raw)
            .replace("\\u0026", "&")
            .replace("\\u003d", "=")
            .replace("\\/", "/")
            .trim()

    private fun unescapeHtml(input: String): String =
        input.replace("&amp;", "&")
            .replace("&#x26;", "&")
            .replace("&#x2F;", "/")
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
