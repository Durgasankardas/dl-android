package com.dl.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.JavascriptInterface
import android.webkit.WebView
import com.yausername.aria2c.Aria2c
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class DlBridge(
    private val context: Context,
    private val webView: WebView,
    private val onThemeChange: (Boolean) -> Unit,
    private val onOpenAccounts: (String) -> Unit,
    private val onPlayVideo: (title: String, uri: String, mime: String) -> Unit,
    private val onPlayImage: (title: String, uri: String, mime: String) -> Unit
) {
    private val infoExecutor = Executors.newCachedThreadPool()
    private val queueExecutor = Executors.newSingleThreadExecutor()
    private val audioTicker = Executors.newSingleThreadScheduledExecutor()

    private val engineReady = AtomicBoolean(false)
    private val aria2Ready = AtomicBoolean(false)
    private var initError: String? = null

    private val idCounter = AtomicLong(System.currentTimeMillis())

    @Volatile private var infoCancelled = false

    private data class QueueJob(
        val id: String,
        val url: String,
        var title: String,
        var thumbnail: String,
        val format: String,
        val quality: String,
        val isPlaylist: Boolean,
        @Volatile var status: String = "queued",
        @Volatile var stage: String = "Waiting in queue...",
        @Volatile var progress: Float = -1f,
        @Volatile var speed: String = "",
        @Volatile var currentItem: Int = 0,
        @Volatile var totalItems: Int = 0,
        @Volatile var currentTitle: String = ""
    )

    private val queueJobs = CopyOnWriteArrayList<QueueJob>()
    private val cancelledJobIds = ConcurrentHashMap.newKeySet<String>()
    private val igPostCache = ConcurrentHashMap<String, InstagramExtractor.IgPostResult>()

    @Volatile private var activeJobId: String? = null
    @Volatile private var lastQueuePushMs = 0L
    @Volatile private var lastNotifPushMs = 0L

    private val libraryLock = Any()
    private val libraryFile: File get() = File(context.filesDir, "dl_library.json")
    private val thumbsDir: File get() = File(context.filesDir, "thumbs").apply { mkdirs() }

    // Native Audio Player State
    private var mediaPlayer: MediaPlayer? = null
    private var audioTickTask: ScheduledFuture<*>? = null
    private var currentAudioId: String? = null
    private var currentAudioTitle: String = ""
    private var currentAudioSub: String = ""

    private val ariaPctRegex = Regex("\\((\\d{1,3})%\\)")
    private val ytSpeedRegex = Regex("at\\s+([0-9.]+\\s*[KMG]i?B/s)", RegexOption.IGNORE_CASE)
    private val ariaSpeedRegex = Regex("DL:([0-9.]+[KMG]i?B)", RegexOption.IGNORE_CASE)
    private val listParamRegex = Regex("[?&]list=([A-Za-z0-9_-]+)", RegexOption.IGNORE_CASE)

    private val videoSortMap = mapOf(
        "2160" to "res:2160,vcodec:vp9,acodec:m4a",
        "1440" to "res:1440,vcodec:vp9,acodec:m4a",
        "1080" to "res:1080,vcodec:h264,acodec:m4a",
        "720" to "res:720,vcodec:h264,acodec:m4a",
        "480" to "res:480,vcodec:h264,acodec:m4a"
    )

    private val audioBitrateMap = mapOf(
        "320" to "320K",
        "192" to "192K",
        "128" to "128K"
    )

    init {
        DownloadService.onCancelActive = {
            activeJobId?.let { cancelJob(it) }
        }

        infoExecutor.execute {
            try {
                val appCtx = context.applicationContext
                YoutubeDL.getInstance().init(appCtx)
                FFmpeg.getInstance().init(appCtx)
                try {
                    Aria2c.getInstance().init(appCtx)
                    aria2Ready.set(true)
                } catch (_: Exception) {
                    aria2Ready.set(false)
                }

                val prefs = appCtx.getSharedPreferences("dl_prefs", Context.MODE_PRIVATE)
                if (!prefs.getBoolean("ytdlp_updated_v1", false)) {
                    try {
                        val status = YoutubeDL.getInstance().updateYoutubeDL(
                            appCtx,
                            YoutubeDL.UpdateChannel.NIGHTLY
                        )
                        if (status == YoutubeDL.UpdateStatus.DONE ||
                            status == YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE
                        ) {
                            prefs.edit().putBoolean("ytdlp_updated_v1", true).apply()
                        }
                    } catch (_: Exception) {}
                }

                engineReady.set(true)
            } catch (e: Exception) {
                initError = extractCleanError(e.message) ?: "Engine init failed"
            }
            notifyEngineState()
        }
    }

    fun hasActiveDownloads(): Boolean = queueJobs.isNotEmpty()

    private fun getYouTubeCookiesFile(): File? {
        val file = File(context.filesDir, "youtube_cookies.txt")
        return if (file.exists() && file.length() > 40) file else null
    }

    private fun getInstagramCookiesFile(): File? {
        val file = File(context.filesDir, "instagram_cookies.txt")
        return if (file.exists() && file.length() > 40) file else null
    }

    private fun getInstagramCookieHeader(): String? {
        val file = File(context.filesDir, "instagram_cookie_header.txt")
        return if (file.exists() && file.length() > 20) file.readText().trim() else null
    }

    private fun getCookiesForUrl(url: String): File? = when {
        isYouTubeUrl(url) -> getYouTubeCookiesFile()
        InstagramExtractor.isInstagramUrl(url) -> getInstagramCookiesFile()
        else -> null
    }

    private fun getQuickJsPath(): String? {
        val qjs = File(context.applicationInfo.nativeLibraryDir, "libqjs.so")
        return if (qjs.exists()) qjs.absolutePath else null
    }

    private fun getCacheDirPath(): String {
        val dir = File(context.cacheDir, "ytdlp-cache").apply { mkdirs() }
        return dir.absolutePath
    }

    private fun YoutubeDLRequest.applyJsRuntimeAndCache() {
        addOption("--cache-dir", getCacheDirPath())
        getQuickJsPath()?.let { qjsPath ->
            addOption("--js-runtimes", "quickjs:$qjsPath")
            addOption("--remote-components", "ejs:github")
        }
    }

    private fun isYouTubeUrl(url: String): Boolean =
        url.contains("youtube.com", ignoreCase = true) || url.contains("youtu.be", ignoreCase = true)

    private fun isDirectPlaylistUrl(url: String): Boolean =
        url.contains("/playlist", ignoreCase = true) && listParamRegex.containsMatchIn(url)

    private fun hasListParam(url: String): Boolean {
        val match = listParamRegex.find(url) ?: return false
        val id = match.groupValues.getOrNull(1).orEmpty()
        return id.isNotBlank() && !id.startsWith("RD", ignoreCase = true)
    }

    fun notifyEngineState() {
        val ready = engineReady.get()
        val turbo = aria2Ready.get()
        val err = if (initError != null) JSONObject.quote(initError) else "null"
        emitJs("window.onEngineState && window.onEngineState($ready, $err, $turbo);")
    }

    fun notifyCookieState(msg: String? = null) {
        val ytOk = getYouTubeCookiesFile() != null
        val igOk = getInstagramCookieHeader() != null
        val msgArg = if (msg != null) JSONObject.quote(msg) else "null"
        emitJs("window.onCookieState && window.onCookieState($ytOk, $igOk, $msgArg);")
    }

    fun onCookiesUpdated(msg: String) {
        notifyCookieState(msg)
    }

    fun notifyQueueState(force: Boolean = true) {
        val now = System.currentTimeMillis()
        if (!force && now - lastQueuePushMs < 220L) return
        lastQueuePushMs = now

        val arr = JSONArray()
        for (job in queueJobs) {
            arr.put(JSONObject().apply {
                put("id", job.id)
                put("title", job.title)
                put("thumbnail", job.thumbnail)
                put("format", job.format)
                put("quality", job.quality)
                put("isPlaylist", job.isPlaylist)
                put("status", job.status)
                put("stage", job.stage)
                put("progress", job.progress.toDouble())
                put("speed", job.speed)
                put("currentItem", job.currentItem)
                put("totalItems", job.totalItems)
                put("currentTitle", job.currentTitle)
            })
        }
        emitJs("window.onQueueUpdate && window.onQueueUpdate(${JSONObject.quote(arr.toString())});")

        val active = queueJobs.firstOrNull()
        if (active != null) {
            if (force || now - lastNotifPushMs >= 750L) {
                lastNotifPushMs = now
                DownloadService.update(
                    context = context,
                    title = active.title,
                    stage = active.stage,
                    speed = active.speed,
                    progress = if (active.progress >= 0f) active.progress.toInt() else -1,
                    queuedCount = (queueJobs.size - 1).coerceAtLeast(0)
                )
            }
        } else {
            DownloadService.stop(context)
        }
    }

    fun notifyLibraryState() {
        val items = readLibraryArray()
        emitJs("window.onLibraryUpdate && window.onLibraryUpdate(${JSONObject.quote(items.toString())});")
    }

    @JavascriptInterface
    fun requestLibrary() {
        infoExecutor.execute { notifyLibraryState() }
    }

    @JavascriptInterface
    fun openAccountChooser() {
        onOpenAccounts("choose")
    }

    @JavascriptInterface
    fun openYouTubeLogin() {
        onOpenAccounts("youtube")
    }

    @JavascriptInterface
    fun openInstagramLogin() {
        onOpenAccounts("instagram")
    }

    @JavascriptInterface
    fun setTheme(theme: String) {
        onThemeChange(theme == "dark")
    }

    @JavascriptInterface
    fun readClipboard(): String {
        return try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip: ClipData? = cm.primaryClip
            if (clip != null && clip.itemCount > 0) {
                clip.getItemAt(0).coerceToText(context).toString().trim()
            } else ""
        } catch (_: Exception) {
            ""
        }
    }

    @JavascriptInterface
    fun cancelInfo() {
        infoCancelled = true
        try {
            YoutubeDL.getInstance().destroyProcessById("info")
        } catch (_: Exception) {}
    }

    @JavascriptInterface
    fun getInfo(url: String, forcePlaylist: Boolean) {
        cancelInfo()
        infoCancelled = false

        infoExecutor.execute {
            // 0. Fast native Instagram Photo / Carousel Inspector
            var igFallbackReason: String? = null
            if (!forcePlaylist && InstagramExtractor.isPhotoPostCandidate(url)) {
                val igPost = InstagramExtractor.extract(url, getInstagramCookieHeader())
                if (infoCancelled) return@execute

                if (igPost != null && igPost.items.isNotEmpty()) {
                    val isSingleVideoOnly = igPost.items.size == 1 && igPost.items[0].isVideo
                    if (!isSingleVideoOnly) {
                        igPostCache[url] = igPost
                        val slideCount = igPost.items.size
                        val payload = JSONObject().apply {
                            put("title", igPost.title)
                            put("thumbnail", igPost.thumbnail.ifBlank { JSONObject.NULL })
                            put("duration", if (slideCount > 1) "$slideCount slides" else "Photo")
                            put("uploader", if (igPost.uploader.isNotBlank()) "@${igPost.uploader}" else JSONObject.NULL)
                            put("platform", "Instagram")
                            put("maxHeight", JSONObject.NULL)
                            put("maxQuality", "HD")
                            put("isPlaylist", false)
                            put("hasPlaylist", false)
                            put("isPhoto", true)
                            put("photoCount", slideCount)
                        }
                        emitJs("window.onInfoResult && window.onInfoResult(${JSONObject.quote(payload.toString())});")
                        return@execute
                    }
                } else if (igPost?.requiresLogin == true) {
                    val detail = if (igPost.errorReason.isNotBlank()) " (${igPost.errorReason})" else ""
                    emitJs("window.onInfoError && window.onInfoError(${JSONObject.quote("Instagram sign-in needed — tap key icon$detail")});")
                    return@execute
                } else if (igPost != null && igPost.errorReason.isNotBlank()) {
                    igFallbackReason = "Instagram image error: ${igPost.errorReason}"
                }
            }

            val asPlaylist = forcePlaylist || isDirectPlaylistUrl(url)
            val listAvailable = hasListParam(url)

            if (asPlaylist) {
                if (!waitForEngine()) {
                    emitJs("window.onInfoError && window.onInfoError(${JSONObject.quote(initError ?: "Engine not ready")});")
                    return@execute
                }
                try {
                    val cookies = getCookiesForUrl(url)
                    val request = YoutubeDLRequest(url).apply {
                        addOption("--flat-playlist")
                        addOption("--dump-single-json")
                        addOption("--no-warnings")
                        applyJsRuntimeAndCache()
                        if (cookies != null) addOption("--cookies", cookies.absolutePath)
                    }

                    val response = YoutubeDL.getInstance().execute(request, "info")
                    if (infoCancelled) return@execute

                    val jsonLine = response.out
                        .lineSequence()
                        .map { it.trim() }
                        .firstOrNull { it.startsWith("{") }
                        ?: throw Exception("Playlist info unavailable")

                    val info = JSONObject(jsonLine)
                    val entries = info.optJSONArray("entries")
                    val count = entries?.length() ?: 0
                    val title = info.optString("title", "Playlist")
                    val uploader = info.optString("channel", "").ifBlank {
                        info.optString("uploader", "")
                    }
                    val platform = info.optString("extractor_key", "Playlist")

                    var thumb = extractBestThumbnail(info)
                    if (thumb.isBlank() && entries != null && entries.length() > 0) {
                        val first = entries.optJSONObject(0)
                        if (first != null) {
                            thumb = extractBestThumbnail(first)
                            if (thumb.isBlank()) {
                                val vid = first.optString("id", "")
                                if (vid.isNotBlank() && isYouTubeUrl(url)) {
                                    thumb = "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
                                }
                            }
                        }
                    }

                    val payload = JSONObject().apply {
                        put("title", title)
                        put("thumbnail", thumb.ifBlank { JSONObject.NULL })
                        put("duration", if (count > 0) "$count items" else "Playlist")
                        put("uploader", uploader.ifBlank { JSONObject.NULL })
                        put("platform", platform)
                        put("maxHeight", JSONObject.NULL)
                        put("maxQuality", JSONObject.NULL)
                        put("isPlaylist", true)
                        put("itemCount", count)
                        put("hasPlaylist", true)
                        put("isPhoto", false)
                    }

                    emitJs("window.onInfoResult && window.onInfoResult(${JSONObject.quote(payload.toString())});")
                } catch (e: Exception) {
                    if (infoCancelled) return@execute
                    val msg = extractCleanError(e.message) ?: "Playlist inspect failed"
                    emitJs("window.onInfoError && window.onInfoError(${JSONObject.quote(msg)});")
                }
                return@execute
            }

            // Single Video Info: Instant oEmbed first, then full yt-dlp in background
            var sentQuickPreview = false
            if (isYouTubeUrl(url)) {
                val quick = fetchYouTubeOEmbed(url, listAvailable)
                if (quick != null && !infoCancelled) {
                    sentQuickPreview = true
                    emitJs("window.onInfoResult && window.onInfoResult(${JSONObject.quote(quick.toString())});")
                }
            }

            if (infoCancelled) return@execute
            if (!waitForEngine()) {
                if (!sentQuickPreview) {
                    emitJs("window.onInfoError && window.onInfoError(${JSONObject.quote(initError ?: "Engine not ready")});")
                }
                return@execute
            }

            try {
                val cookies = getCookiesForUrl(url)
                val request = YoutubeDLRequest(url).apply {
                    addOption("--no-playlist")
                    addOption("--skip-download")
                    addOption("--dump-json")
                    addOption("--no-warnings")
                    applyJsRuntimeAndCache()
                    if (cookies != null) addOption("--cookies", cookies.absolutePath)
                }

                val response = YoutubeDL.getInstance().execute(request, "info")
                if (infoCancelled) return@execute

                val jsonLine = response.out
                    .lineSequence()
                    .map { it.trim() }
                    .firstOrNull { it.startsWith("{") }
                    ?: throw Exception("Preview unavailable")

                val info = JSONObject(jsonLine)
                val title = info.optString("title", "Untitled video")
                val durationSec = info.optDouble("duration", -1.0)
                val uploader = info.optString("channel", "").ifBlank {
                    info.optString("uploader", "")
                }
                val platform = info.optString("extractor_key", "")
                val thumbnail = extractBestThumbnail(info)

                var maxHeight = 0
                val formats = info.optJSONArray("formats")
                if (formats != null) {
                    for (i in 0 until formats.length()) {
                        val f = formats.optJSONObject(i) ?: continue
                        val vcodec = f.optString("vcodec", "none")
                        if (vcodec != "none" && vcodec.isNotBlank()) {
                            val tier = getFormatTier(f.optInt("width", 0), f.optInt("height", 0))
                            if (tier > maxHeight) maxHeight = tier
                        }
                    }
                }
                if (maxHeight == 0) {
                    maxHeight = getFormatTier(info.optInt("width", 0), info.optInt("height", 0))
                }

                val payload = JSONObject().apply {
                    put("title", title)
                    put("thumbnail", thumbnail.ifBlank { JSONObject.NULL })
                    put("duration", formatDuration(durationSec) ?: JSONObject.NULL)
                    put("uploader", uploader.ifBlank { JSONObject.NULL })
                    put("platform", platform.ifBlank { JSONObject.NULL })
                    put("maxHeight", if (maxHeight > 0) maxHeight else JSONObject.NULL)
                    put("maxQuality", tierToLabel(maxHeight) ?: JSONObject.NULL)
                    put("isPlaylist", false)
                    put("hasPlaylist", listAvailable)
                    put("isPhoto", false)
                }

                emitJs("window.onInfoResult && window.onInfoResult(${JSONObject.quote(payload.toString())});")
            } catch (e: Exception) {
                if (infoCancelled || sentQuickPreview) return@execute
                val msg = extractCleanError(e.message) ?: "Preview unavailable"
                val finalMsg = if (
                    igFallbackReason != null &&
                    (msg.contains("no video", true) ||
                        msg.contains("empty media", true) ||
                        msg.contains("no formats", true))
                ) {
                    igFallbackReason!!
                } else {
                    msg
                }
                emitJs("window.onInfoError && window.onInfoError(${JSONObject.quote(finalMsg)});")
            }
        }
    }

    @JavascriptInterface
    fun enqueueDownload(
        url: String,
        format: String,
        quality: String,
        title: String,
        thumbnail: String,
        isPlaylist: Boolean
    ) {
        val safeFormat = when (format) {
            "mp3" -> "mp3"
            "photo" -> "photo"
            else -> "mp4"
        }
        val cleanTitle = title.ifBlank {
            when {
                safeFormat == "photo" -> "Instagram Photo"
                isPlaylist -> "Playlist"
                else -> "Video"
            }
        }
        val jobId = "j${idCounter.incrementAndGet()}"

        val job = QueueJob(
            id = jobId,
            url = url,
            title = cleanTitle,
            thumbnail = thumbnail,
            format = safeFormat,
            quality = quality,
            isPlaylist = isPlaylist
        )

        queueJobs.add(job)
        notifyQueueState(force = true)

        queueExecutor.execute {
            runQueuedJob(job)
        }
    }

    @JavascriptInterface
    fun cancelJob(jobId: String) {
        cancelledJobIds.add(jobId)
        if (activeJobId == jobId) {
            try {
                YoutubeDL.getInstance().destroyProcessById("dl_$jobId")
            } catch (_: Exception) {}
        } else {
            queueJobs.removeAll { it.id == jobId }
            notifyQueueState(force = true)
            emitToast("Removed from queue", "normal")
        }
    }

    private fun runQueuedJob(job: QueueJob) {
        if (cancelledJobIds.contains(job.id)) {
            queueJobs.remove(job)
            cancelledJobIds.remove(job.id)
            notifyQueueState(force = true)
            return
        }

        val isPhotoJob = job.format == "photo" ||
            (InstagramExtractor.isPhotoPostCandidate(job.url) && igPostCache.containsKey(job.url))

        if (!isPhotoJob && !waitForEngine()) {
            queueJobs.remove(job)
            notifyQueueState(force = true)
            val errMsg = initError ?: "Engine not ready"
            emitToast(errMsg, "error")
            DownloadService.showDoneNotification(context, "Download failed", errMsg, true)
            return
        }

        activeJobId = job.id
        job.status = "running"
        job.stage = when {
            isPhotoJob -> "Fetching HD image..."
            job.isPlaylist -> "Fetching playlist items..."
            else -> "Starting turbo download..."
        }
        notifyQueueState(force = true)

        try {
            when {
                isPhotoJob -> processPhotoJob(job)
                job.isPlaylist -> processPlaylistJob(job)
                else -> processSingleJob(job)
            }
        } catch (e: Exception) {
            if (cancelledJobIds.contains(job.id)) {
                emitToast("Cancelled: ${job.title}", "normal")
            } else {
                val raw = extractCleanError(e.message) ?: "Download failed"
                val msg = when {
                    raw.startsWith("Instagram ", ignoreCase = true) -> raw
                    raw.contains("instagram", true) && (raw.contains("login", true) || raw.contains("sign-in", true)) ->
                        "Instagram sign-in needed — tap key icon"
                    raw.contains("sign in", true) || raw.contains("not a bot", true) ->
                        "Sign-in needed — tap key icon above"
                    else -> raw
                }
                emitToast(msg, "error")
                DownloadService.showDoneNotification(context, "Download failed", msg, true)
            }
        } finally {
            activeJobId = null
            cancelledJobIds.remove(job.id)
            queueJobs.remove(job)
            notifyQueueState(force = true)
        }
    }

    private fun processPhotoJob(job: QueueJob) {
        val cookieHeader = getInstagramCookieHeader()
        val post = igPostCache.remove(job.url)
            ?: InstagramExtractor.extract(job.url, cookieHeader)
            ?: throw Exception("Instagram image not found — try signing in via key icon")

        val detail = if (post.errorReason.isNotBlank()) " (${post.errorReason})" else ""
        if (post.requiresLogin) {
            throw Exception("Instagram sign-in needed — tap key icon$detail")
        }
        if (post.items.isEmpty()) {
            throw Exception("Instagram image unavailable$detail")
        }

        val total = post.items.size
        job.title = post.title
        job.totalItems = total
        var savedCount = 0

        val baseSlug = sanitizeFolderName(post.uploader.ifBlank { post.shortcode }).take(28)
        val tempDir = File(context.cacheDir, "ig-${job.id}").apply { mkdirs() }

        try {
            for ((idx, item) in post.items.withIndex()) {
                if (cancelledJobIds.contains(job.id)) throw Exception("Cancelled")
                job.currentItem = idx + 1
                job.progress = ((idx * 100f) / total)
                job.stage = if (total > 1) "Slide ${idx + 1}/$total · Downloading..." else "Downloading HD photo..."
                notifyQueueState(force = true)

                val ext = when {
                    item.isVideo -> "mp4"
                    item.url.contains(".webp", true) -> "webp"
                    item.url.contains(".png", true) -> "png"
                    else -> "jpg"
                }
                val suffix = if (total > 1) "_${idx + 1}" else ""
                val tempFile = File(tempDir, "ig_${baseSlug}_${post.shortcode}${suffix}.$ext")

                downloadDirectFile(
                    fileUrl = item.url,
                    dest = tempFile,
                    cookieHeader = cookieHeader,
                    isCancelled = { cancelledJobIds.contains(job.id) }
                ) { pct ->
                    if (total == 1) {
                        job.progress = pct
                    } else {
                        job.progress = ((idx + pct / 100f) / total) * 100f
                    }
                    notifyQueueState(force = false)
                }

                if (cancelledJobIds.contains(job.id)) throw Exception("Cancelled")

                if (item.isVideo) {
                    val saved = saveToPublicDownloads(tempFile, "mp4", null)
                    addLibraryEntry(
                        title = if (total > 1) "${post.title} (${idx + 1}/$total)" else post.title,
                        fileName = saved.first,
                        category = "video",
                        playlistId = null,
                        playlistTitle = null,
                        format = "mp4",
                        quality = "HD",
                        thumbnail = item.thumbnail,
                        sizeBytes = tempFile.length(),
                        uri = saved.second,
                        mime = "video/mp4"
                    )
                } else {
                    val mime = when (ext) {
                        "png" -> "image/png"
                        "webp" -> "image/webp"
                        else -> "image/jpeg"
                    }
                    val saved = savePhotoToGallery(tempFile, mime)
                    val localThumb = createLocalThumb(tempFile, "ph_${job.id}_$idx") ?: item.thumbnail
                    addLibraryEntry(
                        title = if (total > 1) "${post.title} (${idx + 1}/$total)" else post.title,
                        fileName = saved.first,
                        category = "photo",
                        playlistId = null,
                        playlistTitle = null,
                        format = ext,
                        quality = "HD",
                        thumbnail = localThumb,
                        sizeBytes = tempFile.length(),
                        uri = saved.second,
                        mime = mime
                    )
                }
                savedCount++
                notifyLibraryState()
            }
        } finally {
            tempDir.deleteRecursively()
        }

        val doneMsg = if (total > 1) "Saved $savedCount/$total slides to Gallery (Pictures/dl)" else "Photo saved to Gallery (Pictures/dl)"
        emitToast(doneMsg, "success")
        DownloadService.showDoneNotification(context, "Instagram saved", doneMsg, false)
    }

    private fun downloadDirectFile(
        fileUrl: String,
        dest: File,
        cookieHeader: String?,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit
    ) {
        val conn = URL(fileUrl).openConnection() as HttpURLConnection
        try {
            conn.instanceFollowRedirects = true
            conn.connectTimeout = 10_000
            conn.readTimeout = 20_000
            conn.setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
            )
            conn.setRequestProperty("Referer", "https://www.instagram.com/")
            conn.setRequestProperty("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")

            val host = try { URL(fileUrl).host.lowercase() } catch (_: Exception) { "" }
            val isIgCdn = host.contains("cdninstagram.com") || host.contains("fbcdn.net")
            if (!isIgCdn && !cookieHeader.isNullOrBlank()) {
                conn.setRequestProperty("Cookie", cookieHeader)
            }

            if (conn.responseCode !in 200..299) {
                throw Exception("Download failed (HTTP ${conn.responseCode})")
            }

            val totalBytes = conn.contentLengthLong
            conn.inputStream.use { input ->
                FileOutputStream(dest).use { out ->
                    val buf = ByteArray(16 * 1024)
                    var read: Int
                    var written = 0L
                    while (input.read(buf).also { read = it } != -1) {
                        if (isCancelled()) throw Exception("Cancelled")
                        out.write(buf, 0, read)
                        written += read
                        if (totalBytes > 0) {
                            onProgress(((written * 100f) / totalBytes).coerceIn(0f, 100f))
                        }
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun createLocalThumb(src: File, name: String): String? {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(src.absolutePath, opts)
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
            var sample = 1
            while (opts.outWidth / sample > 360 || opts.outHeight / sample > 360) sample *= 2
            val bmp = BitmapFactory.decodeFile(
                src.absolutePath,
                BitmapFactory.Options().apply { inSampleSize = sample }
            ) ?: return null
            val outFile = File(thumbsDir, "$name.jpg")
            FileOutputStream(outFile).use { bmp.compress(Bitmap.CompressFormat.JPEG, 82, it) }
            bmp.recycle()
            Uri.fromFile(outFile).toString()
        } catch (_: Exception) {
            null
        }
    }

    private fun savePhotoToGallery(file: File, mime: String): Pair<String, String> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, file.name)
                put(MediaStore.Images.Media.MIME_TYPE, mime)
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/dl")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw Exception("Gallery me photo save nahi ho payi.")
            resolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { input -> input.copyTo(out) }
            }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return Pair(file.name, uri.toString())
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                "dl"
            ).apply { mkdirs() }
            val dest = File(dir, file.name)
            file.copyTo(dest, overwrite = true)
            MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf(mime), null)
            return Pair(dest.name, Uri.fromFile(dest).toString())
        }
    }

    private fun processSingleJob(job: QueueJob) {
        val tempDir = File(context.cacheDir, "dl-${job.id}").apply { mkdirs() }
        try {
            val outFile = downloadOneItem(
                url = job.url,
                safeFormat = job.format,
                quality = job.quality,
                tempDir = tempDir,
                job = job
            )

            if (cancelledJobIds.contains(job.id)) throw Exception("Cancelled")

            job.stage = "Saving to library..."
            notifyQueueState(force = true)

            val saved = saveToPublicDownloads(outFile, job.format, null)
            val category = if (job.format == "mp3") "audio" else "video"
            val qLabel = formatQualityLabel(job.format, job.quality)

            addLibraryEntry(
                title = job.title.ifBlank { outFile.nameWithoutExtension },
                fileName = saved.first,
                category = category,
                playlistId = null,
                playlistTitle = null,
                format = job.format,
                quality = qLabel,
                thumbnail = job.thumbnail,
                sizeBytes = outFile.length(),
                uri = saved.second,
                mime = if (job.format == "mp3") "audio/mpeg" else "video/mp4"
            )

            notifyLibraryState()
            emitToast("Saved: ${saved.first}", "success")
            DownloadService.showDoneNotification(context, "Download complete", saved.first, false)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun processPlaylistJob(job: QueueJob) {
        val cookies = getCookiesForUrl(job.url)
        val inspectReq = YoutubeDLRequest(job.url).apply {
            addOption("--flat-playlist")
            addOption("--dump-single-json")
            addOption("--no-warnings")
            applyJsRuntimeAndCache()
            if (cookies != null) addOption("--cookies", cookies.absolutePath)
        }

        val response = YoutubeDL.getInstance().execute(inspectReq, "dl_${job.id}")
        if (cancelledJobIds.contains(job.id)) throw Exception("Cancelled")

        val jsonLine = response.out
            .lineSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("{") }
            ?: throw Exception("Could not read playlist entries")

        val playlistJson = JSONObject(jsonLine)
        val plTitle = playlistJson.optString("title", job.title).ifBlank { "Playlist" }
        job.title = plTitle
        val entries = playlistJson.optJSONArray("entries")
        if (entries == null || entries.length() == 0) {
            throw Exception("Playlist empty hai.")
        }

        val items = ArrayList<Triple<String, String, String>>()
        for (i in 0 until entries.length()) {
            val e = entries.optJSONObject(i) ?: continue
            val entryId = e.optString("id", "")
            var entryUrl = e.optString("webpage_url", "").ifBlank { e.optString("url", "") }
            if (entryUrl.isBlank() && entryId.isNotBlank() && isYouTubeUrl(job.url)) {
                entryUrl = "https://www.youtube.com/watch?v=$entryId"
            } else if (!entryUrl.startsWith("http", ignoreCase = true) && entryId.isNotBlank() && isYouTubeUrl(job.url)) {
                entryUrl = "https://www.youtube.com/watch?v=$entryId"
            }
            if (entryUrl.isBlank()) continue

            val eTitle = e.optString("title", "Item ${i + 1}")
            var eThumb = extractBestThumbnail(e)
            if (eThumb.isBlank() && entryId.isNotBlank() && isYouTubeUrl(job.url)) {
                eThumb = "https://i.ytimg.com/vi/$entryId/hqdefault.jpg"
            }
            items.add(Triple(entryUrl, eTitle, eThumb))
        }

        if (items.isEmpty()) throw Exception("No downloadable videos found in playlist.")

        val playlistId = "pl_${job.id}"
        val folderName = sanitizeFolderName(plTitle)
        val qLabel = formatQualityLabel(job.format, job.quality)

        job.totalItems = items.size
        var savedCount = 0

        for ((idx, triple) in items.withIndex()) {
            if (cancelledJobIds.contains(job.id)) throw Exception("Cancelled")

            val (itemUrl, itemTitle, itemThumb) = triple
            job.currentItem = idx + 1
            job.currentTitle = itemTitle
            job.progress = 0f
            job.speed = ""
            job.stage = "${idx + 1}/${items.size} · $itemTitle"
            notifyQueueState(force = true)

            val tempDir = File(context.cacheDir, "dl-${job.id}-${idx}").apply { mkdirs() }
            try {
                val outFile = downloadOneItem(
                    url = itemUrl,
                    safeFormat = job.format,
                    quality = job.quality,
                    tempDir = tempDir,
                    job = job
                )
                if (cancelledJobIds.contains(job.id)) throw Exception("Cancelled")

                val saved = saveToPublicDownloads(outFile, job.format, folderName)
                addLibraryEntry(
                    title = itemTitle.ifBlank { outFile.nameWithoutExtension },
                    fileName = saved.first,
                    category = "playlist",
                    playlistId = playlistId,
                    playlistTitle = plTitle,
                    format = job.format,
                    quality = qLabel,
                    thumbnail = itemThumb.ifBlank { job.thumbnail },
                    sizeBytes = outFile.length(),
                    uri = saved.second,
                    mime = if (job.format == "mp3") "audio/mpeg" else "video/mp4"
                )
                savedCount++
                notifyLibraryState()
            } catch (e: Exception) {
                if (cancelledJobIds.contains(job.id)) throw e
            } finally {
                tempDir.deleteRecursively()
            }
        }

        if (savedCount == 0) {
            throw Exception("Playlist download failed — check sign-in")
        }
        emitToast("Playlist saved: $plTitle ($savedCount/${items.size})", "success")
        DownloadService.showDoneNotification(
            context,
            "Playlist saved",
            "$plTitle ($savedCount/${items.size})",
            false
        )
    }

    private fun downloadOneItem(
        url: String,
        safeFormat: String,
        quality: String,
        tempDir: File,
        job: QueueJob
    ): File {
        val outputTemplate = File(tempDir, "%(title).80s.%(ext)s").absolutePath
        val cookies = getCookiesForUrl(url)

        fun buildReq(useAria2: Boolean): YoutubeDLRequest {
            return YoutubeDLRequest(url).apply {
                addOption("--no-playlist")
                addOption("--restrict-filenames")
                addOption("--no-mtime")
                addOption("--newline")
                applyJsRuntimeAndCache()

                if (cookies != null) {
                    addOption("--cookies", cookies.absolutePath)
                }

                if (useAria2) {
                    addOption("--downloader", "libaria2c.so")
                    addOption(
                        "--external-downloader-args",
                        "aria2c:-x 8 -s 8 -k 1M --file-allocation=none --summary-interval=1"
                    )
                } else {
                    addOption("-N", "8")
                    addOption("--http-chunk-size", "10M")
                }

                if (safeFormat == "mp3") {
                    val bitrate = audioBitrateMap[quality] ?: "320K"
                    addOption("-f", "ba[ext=m4a]/ba/b")
                    addOption("-x")
                    addOption("--audio-format", "mp3")
                    addOption("--audio-quality", bitrate)
                    addOption("--postprocessor-args", "ExtractAudio+ffmpeg_o:-threads 4")
                } else {
                    val sort = videoSortMap[quality] ?: videoSortMap["1080"]!!
                    addOption("-f", "bv*+ba[ext=m4a]/bv*+ba/b")
                    addOption("-S", sort)
                    addOption("--merge-output-format", "mp4")
                }

                addOption("-o", outputTemplate)
            }
        }

        val callback: (Float, Long, String) -> Unit = { progress, _, line ->
            if (!cancelledJobIds.contains(job.id)) {
                var pct = if (progress >= 0f) progress.coerceIn(0f, 100f) else -1f
                if (pct < 0f) {
                    ariaPctRegex.find(line)?.groupValues?.getOrNull(1)?.toFloatOrNull()?.let {
                        pct = it.coerceIn(0f, 100f)
                    }
                }
                if (pct >= 0f) job.progress = pct

                val ytSpeed = ytSpeedRegex.find(line)?.groupValues?.getOrNull(1)?.replace(" ", "")
                val ariaSpeed = ariaSpeedRegex.find(line)?.groupValues?.getOrNull(1)?.let { "$it/s" }
                if (!ytSpeed.isNullOrBlank()) job.speed = ytSpeed
                else if (!ariaSpeed.isNullOrBlank()) job.speed = ariaSpeed

                val prefix = if (job.isPlaylist && job.totalItems > 0) "${job.currentItem}/${job.totalItems} · " else ""
                when {
                    line.contains("[ExtractAudio]", true) -> job.stage = "${prefix}Converting MP3..."
                    line.contains("[Merger]", true) -> job.stage = "${prefix}Merging stream..."
                    pct > 0f -> job.stage = if (job.isPlaylist) "${prefix}${job.currentTitle}" else if (safeFormat == "mp3") "Downloading audio..." else "Turbo downloading..."
                }
                notifyQueueState(force = false)
            }
        }

        val tryAria = aria2Ready.get()
        try {
            YoutubeDL.getInstance().execute(buildReq(tryAria), "dl_${job.id}", callback)
        } catch (e: Exception) {
            if (cancelledJobIds.contains(job.id) || !tryAria) throw e
            tempDir.listFiles()?.forEach { it.delete() }
            job.stage = if (job.isPlaylist) "${job.currentItem}/${job.totalItems} · Retrying..." else "Retrying standard mode..."
            notifyQueueState(force = true)
            YoutubeDL.getInstance().execute(buildReq(false), "dl_${job.id}", callback)
        }

        val targetExt = ".$safeFormat"
        val files = tempDir.listFiles()?.toList().orEmpty()
        return files.firstOrNull { it.name.endsWith(targetExt, ignoreCase = true) }
            ?: files.firstOrNull { !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") && !it.name.endsWith(".aria2") }
            ?: throw Exception("Output file generate nahi hui.")
    }

    // --- Library Management ---
    private fun readLibraryArray(): JSONArray = synchronized(libraryLock) {
        try {
            if (!libraryFile.exists()) return JSONArray()
            val arr = JSONArray(libraryFile.readText())
            val valid = JSONArray()
            var changed = false
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (isMediaUriAccessible(obj.optString("uri", ""))) {
                    valid.put(obj)
                } else {
                    changed = true
                }
            }
            if (changed) libraryFile.writeText(valid.toString())
            valid
        } catch (_: Exception) {
            JSONArray()
        }
    }

    private fun isMediaUriAccessible(uriStr: String): Boolean {
        if (uriStr.isBlank()) return false
        return try {
            val uri = Uri.parse(uriStr)
            if (uri.scheme == "file") {
                File(uri.path ?: return false).exists()
            } else {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun addLibraryEntry(
        title: String,
        fileName: String,
        category: String,
        playlistId: String?,
        playlistTitle: String?,
        format: String,
        quality: String,
        thumbnail: String,
        sizeBytes: Long,
        uri: String,
        mime: String
    ) = synchronized(libraryLock) {
        val current = try {
            if (libraryFile.exists()) JSONArray(libraryFile.readText()) else JSONArray()
        } catch (_: Exception) {
            JSONArray()
        }

        val entry = JSONObject().apply {
            put("id", "m${idCounter.incrementAndGet()}")
            put("title", title)
            put("fileName", fileName)
            put("category", category)
            put("playlistId", playlistId ?: JSONObject.NULL)
            put("playlistTitle", playlistTitle ?: JSONObject.NULL)
            put("format", format)
            put("quality", quality)
            put("thumbnail", thumbnail)
            put("sizeBytes", sizeBytes)
            put("uri", uri)
            put("mime", mime)
            put("createdAt", System.currentTimeMillis())
        }

        val updated = JSONArray()
        updated.put(entry)
        for (i in 0 until current.length()) {
            updated.put(current.get(i))
        }
        libraryFile.writeText(updated.toString())
    }

    private fun findLibraryItem(id: String): JSONObject? {
        val arr = readLibraryArray()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.optString("id") == id) return obj
        }
        return null
    }

    // --- Playback Controls ---
    @JavascriptInterface
    fun playMedia(id: String) {
        infoExecutor.execute {
            val item = findLibraryItem(id)
            if (item == null) {
                emitToast("File not found on device", "error")
                notifyLibraryState()
                return@execute
            }

            val uriStr = item.optString("uri", "")
            val mime = item.optString("mime", "video/mp4")
            val title = item.optString("title", "Media")
            val format = item.optString("format", "mp4")
            val category = item.optString("category", "")
            val quality = item.optString("quality", "")

            when {
                category == "photo" || mime.startsWith("image") -> {
                    onPlayImage(title, uriStr, mime)
                }
                format == "mp3" || mime.startsWith("audio") -> {
                    startAudioPlayback(id, title, quality, uriStr)
                }
                else -> {
                    onPlayVideo(title, uriStr, mime)
                }
            }
        }
    }

    @JavascriptInterface
    fun openExternal(id: String) {
        infoExecutor.execute {
            val item = findLibraryItem(id) ?: return@execute
            val uriStr = item.optString("uri", "")
            val mime = item.optString("mime", "*/*")
            try {
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(Uri.parse(uriStr), mime)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(Intent.createChooser(intent, "Open with"))
            } catch (_: Exception) {
                emitToast("No external app found", "error")
            }
        }
    }

    private fun startAudioPlayback(id: String, title: String, subtitle: String, uriStr: String) {
        stopAudio()
        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .build()
                )
                setDataSource(context, Uri.parse(uriStr))
                setOnCompletionListener {
                    emitAudioState(ended = true)
                }
                prepare()
                start()
            }
            mediaPlayer = mp
            currentAudioId = id
            currentAudioTitle = title
            currentAudioSub = subtitle
            emitAudioState()

            audioTickTask = audioTicker.scheduleAtFixedRate({
                try {
                    if (mediaPlayer != null) emitAudioState()
                } catch (_: Exception) {}
            }, 350, 450, TimeUnit.MILLISECONDS)
        } catch (e: Exception) {
            emitToast("Audio play error: ${e.message ?: "unknown"}", "error")
            stopAudio()
        }
    }

    @JavascriptInterface
    fun toggleAudioPause() {
        val mp = mediaPlayer ?: return
        try {
            if (mp.isPlaying) mp.pause() else mp.start()
            emitAudioState()
        } catch (_: Exception) {}
    }

    @JavascriptInterface
    fun seekAudio(positionMs: Int) {
        val mp = mediaPlayer ?: return
        try {
            mp.seekTo(positionMs.coerceIn(0, mp.duration.coerceAtLeast(0)))
            emitAudioState()
        } catch (_: Exception) {}
    }

    @JavascriptInterface
    fun stopAudio() {
        audioTickTask?.cancel(false)
        audioTickTask = null
        mediaPlayer?.apply {
            try {
                if (isPlaying) stop()
            } catch (_: Exception) {}
            try {
                release()
            } catch (_: Exception) {}
        }
        mediaPlayer = null
        currentAudioId = null
        emitJs("window.onAudioState && window.onAudioState(null);")
    }

    private fun emitAudioState(ended: Boolean = false) {
        val mp = mediaPlayer ?: return
        val id = currentAudioId ?: return
        val payload = JSONObject().apply {
            put("id", id)
            put("title", currentAudioTitle)
            put("subtitle", currentAudioSub)
            put("playing", !ended && try { mp.isPlaying } catch (_: Exception) { false })
            put("position", try { mp.currentPosition } catch (_: Exception) { 0 })
            put("duration", try { mp.duration } catch (_: Exception) { 0 })
            put("ended", ended)
        }
        emitJs("window.onAudioState && window.onAudioState(${JSONObject.quote(payload.toString())});")
    }

    // --- Updater & Utilities ---
    @JavascriptInterface
    fun updateEngine() {
        infoExecutor.execute {
            if (!waitForEngine()) {
                emitJs("window.onUpdateResult && window.onUpdateResult(false, ${JSONObject.quote("Engine not ready")});")
                return@execute
            }
            try {
                val status = YoutubeDL.getInstance().updateYoutubeDL(
                    context.applicationContext,
                    YoutubeDL.UpdateChannel.NIGHTLY
                )
                val msg = when (status) {
                    YoutubeDL.UpdateStatus.DONE -> "Engine updated to latest"
                    YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "Engine already up to date"
                    else -> "Update check complete"
                }
                emitJs("window.onUpdateResult && window.onUpdateResult(true, ${JSONObject.quote(msg)});")
            } catch (e: Exception) {
                val msg = extractCleanError(e.message) ?: "Update failed"
                emitJs("window.onUpdateResult && window.onUpdateResult(false, ${JSONObject.quote(msg)});")
            }
        }
    }

    private fun saveToPublicDownloads(
        file: File,
        format: String,
        playlistFolder: String?
    ): Pair<String, String> {
        val mime = if (format == "mp3") "audio/mpeg" else "video/mp4"
        val subPath = when {
            !playlistFolder.isNullOrBlank() -> "dl/Playlists/$playlistFolder"
            format == "mp3" -> "dl/Audio"
            else -> "dl/Videos"
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, file.name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$subPath")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw Exception("Downloads folder me file save nahi ho payi.")
            resolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { input -> input.copyTo(out) }
            }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return Pair(file.name, uri.toString())
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                subPath
            ).apply { mkdirs() }
            val dest = File(dir, file.name)
            file.copyTo(dest, overwrite = true)
            MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf(mime), null)
            return Pair(dest.name, Uri.fromFile(dest).toString())
        }
    }

    private fun fetchYouTubeOEmbed(url: String, hasList: Boolean): JSONObject? {
        if (!isYouTubeUrl(url)) return null
        return try {
            val encoded = URLEncoder.encode(url, "UTF-8")
            val conn = URL("https://www.youtube.com/oembed?url=$encoded&format=json")
                .openConnection() as HttpURLConnection
            conn.connectTimeout = 4000
            conn.readTimeout = 4000
            if (conn.responseCode != 200) return null

            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            JSONObject().apply {
                put("title", json.optString("title", "YouTube video"))
                put("thumbnail", json.optString("thumbnail_url", "").ifBlank { JSONObject.NULL })
                put("duration", JSONObject.NULL)
                put("uploader", json.optString("author_name", "").ifBlank { JSONObject.NULL })
                put("platform", "YouTube")
                put("maxHeight", JSONObject.NULL)
                put("maxQuality", JSONObject.NULL)
                put("isPlaylist", false)
                put("hasPlaylist", hasList)
                put("isPhoto", false)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun extractBestThumbnail(obj: JSONObject): String {
        val direct = obj.optString("thumbnail", "")
        if (direct.isNotBlank()) return direct
        val thumbs = obj.optJSONArray("thumbnails")
        if (thumbs != null && thumbs.length() > 0) {
            return thumbs.optJSONObject(thumbs.length() - 1)?.optString("url", "") ?: ""
        }
        return ""
    }

    private fun sanitizeFolderName(name: String): String =
        name.replace(Regex("[^a-zA-Z0-9._\\- ]"), "").trim().take(48).ifBlank { "Playlist" }

    private fun formatQualityLabel(format: String, quality: String): String =
        if (format == "mp3") "${quality}k"
        else when (quality) {
            "2160" -> "4K"
            "1440" -> "2K"
            else -> "${quality}p"
        }

    private fun extractCleanError(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val lines = raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        val errorLine = lines.lastOrNull { it.contains("ERROR:", ignoreCase = true) }
        val chosen = errorLine ?: lines.lastOrNull() ?: return null
        return chosen.replace(Regex("^.*ERROR:\\s*", RegexOption.IGNORE_CASE), "").trim()
    }

    private fun waitForEngine(): Boolean {
        val deadline = System.currentTimeMillis() + 30_000
        while (!engineReady.get() && initError == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(150)
        }
        return engineReady.get()
    }

    private fun getFormatTier(width: Int, height: Int): Int {
        if (width <= 0 && height <= 0) return 0
        if (width <= 0 || height <= 0) return height
        val longSide = maxOf(width, height)
        val shortSide = minOf(width, height)
        return when {
            longSide >= 3800 || shortSide >= 2160 -> 2160
            longSide >= 2500 || shortSide >= 1440 -> 1440
            shortSide >= 1080 -> 1080
            shortSide >= 720 -> 720
            shortSide >= 480 -> 480
            else -> shortSide
        }
    }

    private fun tierToLabel(tier: Int): String? = when {
        tier <= 0 -> null
        tier >= 2160 -> "4K"
        tier >= 1440 -> "2K"
        else -> "${tier}p"
    }

    private fun formatDuration(seconds: Double): String? {
        if (seconds <= 0.0 || seconds.isNaN()) return null
        val total = seconds.toLong()
        val hrs = total / 3600
        val mins = (total % 3600) / 60
        val secs = total % 60
        return if (hrs > 0) String.format("%d:%02d:%02d", hrs, mins, secs)
        else String.format("%d:%02d", mins, secs)
    }

    private fun emitToast(msg: String, tone: String) {
        emitJs("window.onToast && window.onToast(${JSONObject.quote(msg)}, ${JSONObject.quote(tone)});")
    }

    private fun emitJs(script: String) {
        webView.post { webView.evaluateJavascript(script, null) }
    }

    fun shutdown() {
        DownloadService.onCancelActive = null
        DownloadService.stop(context)
        cancelInfo()
        stopAudio()
        activeJobId?.let { cancelJob(it) }
        infoExecutor.shutdownNow()
        queueExecutor.shutdownNow()
        audioTicker.shutdownNow()
    }
}
