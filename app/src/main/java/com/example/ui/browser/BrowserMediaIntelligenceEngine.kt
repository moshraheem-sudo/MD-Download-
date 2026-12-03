package com.example.ui.browser

import com.example.data.model.*
import com.example.engine.extractor.MediaExtractor
import com.example.engine.extractor.multi.*
import com.example.util.BrowserSessionManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.net.URI

/** Event-driven coordinator. WebView owns observation; this class owns extraction and cancellation. */
class BrowserMediaIntelligenceEngine(
    private val scope: CoroutineScope,
    private val native: suspend (String) -> Result<MediaMetadata> = { MediaExtractor.extract(it) },
    private val fallback: suspend (String, String) -> Result<MediaMetadata> = { url, process ->
        withContext(Dispatchers.IO) {
            val host = URI(url).host.orEmpty()
            YtDlpFallbackEngine.executeWithYtDlp(url, url, BrowserSessionManager.getCookieMapForDomain(url), host, process)
        }
    },
    private val validate: suspend (String, String) -> MediaValidationResult = { url, page ->
        runInterruptible(Dispatchers.IO) { MediaValidationEngine.validateRemoteStream(url, page) }
    },
    private val validateWithHeaders: suspend (String, String, Map<String, String>) -> MediaValidationResult = { url, page, headers ->
        runInterruptible(Dispatchers.IO) { MediaValidationEngine.validateRemoteStream(url, page, headers) }
    }
) {
    data class State(
        val page: BrowserPage = BrowserNavigationObserver.describe(""), val navigationId: Long = 0,
        val title: String = "", val thumbnail: String? = null, val analyzing: Boolean = false,
        val nativeResult: String = "NOT_RUN", val fallbackResult: String = "NOT_RUN",
        val dom: Int = 0, val network: Int = 0, val rejected: Map<String, Int> = emptyMap(),
        val strategy: String = "NONE", val error: String = "NO_MEDIA"
    )
    private val _state = MutableStateFlow(State())
    val state = _state.asStateFlow()
    private var work: Job? = null
    private var generation = 0L
    private var processId = ""
    private val probes = Semaphore(3)
    private val seen = mutableSetOf<String>()
    private val candidateJobs = mutableListOf<Job>()
    private val cache = LinkedHashMap<String, Pair<Long, MediaMetadata>>()

    fun navigate(url: String, token: Long, title: String = "") {
        if (_state.value.navigationId == token && _state.value.page.url == url) return
        cancelWork()
        _state.value = State(BrowserNavigationObserver.describe(url), token, title)
        if (_state.value.page.isContent || (_state.value.page.platform == "Web" && !BrowserWebViewEngine.isLoginUrl(url))) analyze()
    }
    fun metadata(title: String, thumbnail: String?) {
        _state.update { it.copy(title = title.take(300).ifBlank { it.title }, thumbnail = thumbnail ?: it.thumbnail) }
    }
    fun analyze(force: Boolean = false) {
        work?.cancel()
        cancelProcess()
        val run = ++generation
        val snapshot = _state.value
        if (snapshot.page.url.isBlank() || BrowserMediaSnifferStore.isDrmDetected(snapshot.page.url)) return
        processId = "irq-browser-${snapshot.navigationId}-$run"
        val process = processId
        work = scope.launch {
            delay(if (force) 0 else 450)
            if (!current(snapshot, run)) return@launch
            _state.update { it.copy(analyzing = true, error = "ANALYZING") }
            try {
                val cached = cache[snapshot.page.key]?.takeIf { !force && System.currentTimeMillis() - it.first < 60_000 }
                val primary = cached?.second ?: try { withTimeout(35_000) { native(snapshot.page.url).getOrNull() } } catch (_: TimeoutCancellationException) { null }
                if (!current(snapshot, run)) return@launch
                _state.update { it.copy(nativeResult = if (primary == null) "FAILED" else "RETURNED") }
                if (primary != null) acceptMetadata(primary, snapshot, run, if (cached == null) "NATIVE" else "CACHE")
                if (!complete(snapshot)) {
                    _state.update { it.copy(fallbackResult = "RUNNING", error = "PARTIAL_SEARCHING") }
                    val secondary = try { withTimeout(40_000) { fallback(snapshot.page.url, process).getOrNull() } } catch (_: TimeoutCancellationException) { cancelProcess(); null }
                    if (!current(snapshot, run)) return@launch
                    _state.update { it.copy(fallbackResult = if (secondary == null) "FAILED" else "RETURNED") }
                    if (secondary != null) acceptMetadata(secondary, snapshot, run, "YT_DLP")
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { if (current(snapshot, run)) reject("EXTRACTOR_ERROR") }
            finally {
                if (current(snapshot, run)) _state.update { it.copy(analyzing = false,
                    error = if (complete(snapshot)) "OK" else if (it.thumbnail != null) "VIDEO_NOT_RESOLVED" else "NO_VALID_MEDIA") }
            }
        }
    }
    private fun current(s: State, run: Long = generation) = run == generation &&
        _state.value.navigationId == s.navigationId && BrowserMediaSnifferStore.isCurrent(s.page.url, s.navigationId)
    private fun complete(s: State): Boolean {
        val formats = BrowserMediaSnifferStore.getValidMediaForPage(s.page.url)
        return when (s.page.expected) {
            MediaIntentType.VIDEO -> formats.any { it.mediaType == MediaType.VIDEO && it.hasVideo }
            MediaIntentType.AUDIO -> formats.any { it.mediaType == MediaType.AUDIO }
            else -> formats.isNotEmpty()
        }
    }
    private fun reject(reason: String) { _state.update { it.copy(rejected = it.rejected + (reason to ((it.rejected[reason] ?: 0) + 1))) } }
    private suspend fun acceptMetadata(meta: MediaMetadata, s: State, run: Long, strategy: String) {
        if (!current(s, run)) return
        if (!meta.mediaId.isNullOrBlank() && s.page.mediaId.isNotBlank() && meta.mediaId != s.page.mediaId) { reject("MEDIA_ID_MISMATCH"); return }
        metadata(meta.title, meta.thumbnailUrl)
        for (f in meta.formats.distinctBy { it.streamUrl }.take(64)) {
            ensureActiveScope()
            if (!current(s, run)) return
            val cover = f.isCoverOnly || f.streamUrl == meta.thumbnailUrl ||
                (s.page.expected == MediaIntentType.VIDEO && f.mediaType == MediaType.IMAGE)
            val c = BrowserMediaCandidate(f.formatId, s.page.url, f.streamUrl, meta.title, meta.thumbnailUrl,
                f.mediaType, "", f.containerFormat, f.resolutionOrQuality, f.estimatedSizeBytes,
                f.width, f.height, f.hasAudio, f.hasVideo, cover,
                f.protocol.contains("m3u8") || f.protocol.contains("dash") || f.containerFormat in listOf("m3u8", "mpd"),
                s.page.mediaId, navigationId = s.navigationId,
                contentId = if (f.mediaType == MediaType.IMAGE && !cover) f.streamUrl else s.page.key,
                audioStreamUrl = f.audioStreamUrl, videoCodec = f.videoCodec, audioCodec = f.audioCodec,
                requestHeaders = f.requestHeaders)
            accept(c, s, strategy, run)
        }
        if (current(s, run) && complete(s)) {
            if (cache.size >= 8) cache.remove(cache.keys.first())
            cache[s.page.key] = System.currentTimeMillis() to meta
        }
    }
    private suspend fun ensureActiveScope() { currentCoroutineContext().ensureActive() }
    private suspend fun accept(c: BrowserMediaCandidate, s: State, strategy: String, run: Long = generation) {
        if (!current(s, run) || BrowserMediaSnifferStore.isDrmDetected(s.page.url)) return
        if (Regex("""\.(ts|m4s)(?:[?#]|$)""", RegexOption.IGNORE_CASE).containsMatchIn(c.streamUrl)) { reject("SEGMENT"); return }
        if (c.streamUrl.contains("savetube.vip/resolve") || c.streamUrl.contains("loader.to/")) { reject("INDIRECT_RESOLVER"); return }
        val checked = probes.withPermit {
            if (c.requestHeaders.isNotEmpty()) validateWithHeaders(c.streamUrl, c.pageUrl, c.requestHeaders)
            else validate(c.streamUrl, c.pageUrl)
        }
        if (!current(s, run)) return
        val kind = checked.detectedType
        val image = kind in setOf("JPEG", "PNG", "WEBP")
        if (!checked.isValid || (c.mediaType == MediaType.VIDEO && image) || (c.mediaType == MediaType.IMAGE && !image)) {
            reject("CONTENT_TYPE_MISMATCH"); return
        }
        val manifest = kind in setOf("HLS", "DASH")
        val verified = c.copy(verified = true, mimeType = checked.contentType, isManifest = manifest,
            containerFormat = when(kind) { "HLS" -> "m3u8"; "DASH" -> "mpd"; "WEBM" -> "webm"; else -> c.containerFormat },
            estimatedSizeBytes = c.estimatedSizeBytes.takeIf { it > 0 } ?: checked.contentLength.coerceAtLeast(0))
        if (BrowserMediaSnifferStore.recordCandidate(verified)) _state.update { it.copy(strategy = strategy,
            error = if (complete(s)) "OK" else "VIDEO_NOT_RESOLVED") }
    }
    fun candidate(c: BrowserMediaCandidate, source: String) {
        val s = _state.value
        if (!current(s) || c.navigationId != s.navigationId || c.pageUrl != s.page.url) return
        if (seen.size >= 96 || !seen.add(c.streamUrl)) return
        _state.update { if (source == "DOM") it.copy(dom = it.dom + 1) else it.copy(network = it.network + 1) }
        candidateJobs.removeAll { it.isCompleted }
        candidateJobs += scope.launch {
            try { accept(c.copy(contentId = if (s.page.isContent && c.mediaType != MediaType.IMAGE) s.page.key else c.contentId), s, source) }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { if (current(s)) reject("PROBE_FAILED") }
        }
    }
    fun drm() {
        val s = _state.value
        BrowserMediaSnifferStore.markDrmDetected(s.page.url)
        cancelWork(); _state.update { it.copy(analyzing = false, error = "DRM_PROTECTED") }
    }
    private fun cancelProcess() { if (processId.isNotBlank()) runCatching { YtDlpFallbackEngine.cancel(processId) } }
    private fun cancelWork() { generation++; work?.cancel(); candidateJobs.forEach { it.cancel() }; candidateJobs.clear(); seen.clear(); cancelProcess() }
    fun close() { cancelWork(); cache.clear() }
    fun diagnostics(): String {
        val s = _state.value
        val all = BrowserMediaSnifferStore.getAllForPage(s.page.url)
        val safeUrl = runCatching { val u = URI(s.page.url); "${u.scheme}://${u.host}/[path/query redacted]" }.getOrDefault("[redacted]")
        return """Browser Media Extraction Diagnostics
Current Page URL: $safeUrl
Platform: ${s.page.platform}
Navigation ID: ${s.navigationId}
Media ID: ${s.page.mediaId.take(80)}
Expected Media Type: ${s.page.expected}
DOM Media Candidates: ${s.dom}
Network Media Candidates: ${s.network}
Native Extractor Result: ${s.nativeResult}
yt-dlp Initialization Status: ${YtDlpFallbackEngine.getStatusSummary()}
yt-dlp Version: ${YtDlpFallbackEngine.getVersionSummary()}
yt-dlp JavaScript Runtime: ${YtDlpFallbackEngine.javascriptRuntimeStatus()}
yt-dlp Extraction Result: ${s.fallbackResult}
Detected Video Formats: ${all.count { it.mediaType == MediaType.VIDEO }}
Detected Audio Formats: ${all.count { it.mediaType == MediaType.AUDIO }}
Detected Images: ${all.count { it.mediaType == MediaType.IMAGE && !it.isCoverOrThumbnail }}
Detected Thumbnails: ${all.count { it.isCoverOrThumbnail }}
Rejected Candidates: ${s.rejected.values.sum()}
Rejection Reasons: ${s.rejected}
HLS/DASH Detection: ${all.count { it.isManifest }}
Successful Strategy: ${s.strategy}
Final Error Code: ${s.error}"""
    }
}
