package com.example.engine.extractor.multi

import com.example.util.SecurityGuard
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class MediaValidationResult(
    val isValid: Boolean,
    val statusCode: Int = 0,
    val contentType: String = "",
    val contentLength: Long = -1L,
    val supportsRange: Boolean = false,
    val detectedType: String = "UNKNOWN",
    val reason: String? = null
)

/**
 * Validates candidate media URLs before and during download using HTTP status,
 * Content-Type, Content-Length, Content-Range, Magic Bytes, and HLS/DASH checks.
 * Rejects HTML/JSON webpages and share links disguised as media streams.
 */
object MediaValidationEngine {

    private val probeClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .addNetworkInterceptor { chain ->
                if (!SecurityGuard.isSafeNetworkUrl(chain.request().url.toString())) throw java.io.IOException("Unsafe media redirect")
                chain.proceed(chain.request())
            }
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    private val webpagePathHints = listOf(
        "vt.tiktok.com/", "vm.tiktok.com/", "tiktok.com/@", "tiktok.com/t/",
        "youtube.com/watch", "youtu.be/", "youtube.com/shorts/",
        "facebook.com/share/", "fb.watch/", "instagram.com/p/", "instagram.com/reel/",
        "x.com/", "twitter.com/", "pinterest.com/pin/", "pin.it/"
    )

    fun isWebpageShareUrl(streamUrl: String, sourceUrl: String): Boolean {
        val cleanStream = streamUrl.trim().lowercase()
        if (cleanStream.isBlank()) return true
        val cleanSource = sourceUrl.trim().lowercase()

        // If streamUrl is literally the same as a social webpage sourceUrl
        if (cleanSource.isNotBlank() && cleanStream == cleanSource &&
            webpagePathHints.any { cleanStream.contains(it) }
        ) {
            return true
        }

        // Even if canonicalized, reject known social webpage paths that are not media CDNs
        val isKnownCdn = MediaSessionManager.isStaticMediaCdn(cleanStream) ||
            cleanStream.contains(".mp4") ||
            cleanStream.contains(".m4a") ||
            cleanStream.contains(".mp3") ||
            cleanStream.contains(".webm") ||
            cleanStream.contains(".m3u8") ||
            cleanStream.contains(".mpd") ||
            cleanStream.contains(".jpg") ||
            cleanStream.contains(".jpeg") ||
            cleanStream.contains(".png") ||
            cleanStream.contains(".webp")

        if (!isKnownCdn && webpagePathHints.any { cleanStream.contains(it) }) {
            return true
        }
        return false
    }

    fun detectMagicBytesType(header: ByteArray): String {
        if (header.isEmpty()) return "EMPTY"
        val ascii = runCatching { String(header, Charsets.UTF_8).trimStart() }.getOrDefault("")
        val lower = ascii.lowercase()

        if (lower.startsWith("<!doctype") || lower.startsWith("<html") || lower.startsWith("<head") || lower.startsWith("<script")) {
            return "HTML"
        }
        if (lower.startsWith("{") && (lower.contains("\"error\"") || lower.contains("\"status\"") || lower.contains("\"message\""))) {
            return "JSON"
        }
        if (ascii.startsWith("#EXTM3U")) return "HLS"
        if (lower.contains("<mpd")) return "DASH"

        // Binary magic bytes
        if (header.size >= 8 && header[4] == 'f'.code.toByte() && header[5] == 't'.code.toByte() &&
            header[6] == 'y'.code.toByte() && header[7] == 'p'.code.toByte()
        ) {
            return "MP4"
        }
        if (header.size >= 4 && header[0] == 0x1A.toByte() && header[1] == 0x45.toByte() &&
            header[2] == 0xDF.toByte() && header[3] == 0xA3.toByte()
        ) {
            return "WEBM"
        }
        if (header.size >= 3 && header[0] == 'I'.code.toByte() && header[1] == 'D'.code.toByte() && header[2] == '3'.code.toByte()) {
            return "MP3"
        }
        if (header.size >= 2 && header[0] == 0xFF.toByte() && (header[1].toInt() and 0xE0) == 0xE0) {
            return "MP3"
        }
        if (header.size >= 4 && header[0] == 'O'.code.toByte() && header[1] == 'g'.code.toByte() &&
            header[2] == 'g'.code.toByte() && header[3] == 'S'.code.toByte()
        ) {
            return "OGG"
        }
        if (header.size >= 3 && header[0] == 0xFF.toByte() && header[1] == 0xD8.toByte() && header[2] == 0xFF.toByte()) {
            return "JPEG"
        }
        if (header.size >= 4 && header[0] == 0x89.toByte() && header[1] == 0x50.toByte() &&
            header[2] == 0x4E.toByte() && header[3] == 0x47.toByte()
        ) {
            return "PNG"
        }
        if (header.size >= 12 && header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte() &&
            header[8] == 'W'.code.toByte() && header[9] == 'E'.code.toByte()
        ) {
            return "WEBP"
        }
        return "BINARY"
    }

    fun isHtmlContentType(contentType: String?): Boolean {
        val ct = contentType?.lowercase().orEmpty()
        return ct.contains("text/html") || ct.contains("application/xhtml+xml")
    }

    fun validateRemoteStream(
        streamUrl: String,
        sourceUrl: String,
        requestHeaders: Map<String, String> = emptyMap()
    ): MediaValidationResult {
        val safeUrl = SecurityGuard.sanitizeExternalUrl(streamUrl)
            ?: return MediaValidationResult(isValid = false, reason = "رابط غير صالح أو غير آمن.")

        if (isWebpageShareUrl(safeUrl, sourceUrl)) {
            return MediaValidationResult(
                isValid = false,
                detectedType = "HTML_WEBPAGE_URL",
                reason = "الرابط يشير إلى صفحة ويب وليس ملف وسائط مباشر."
            )
        }

        // Try Range GET 0-511 first (many CDNs reject HEAD with 403/405)
        return runCatching {
            val reqBuilder = Request.Builder()
                .url(safeUrl)
                .header("Range", "bytes=0-511")
            MediaSessionManager.applyHeaders(reqBuilder, safeUrl, sourceUrl)
            for ((hk, hv) in requestHeaders) {
                if (hk.isNotBlank() && hv.isNotBlank() && !hk.equals("Range", true) && !hk.equals("Cookie", true)) {
                    reqBuilder.header(hk, hv)
                }
            }

            probeClient.newCall(reqBuilder.build()).execute().use { resp ->
                val ct = resp.header("Content-Type")?.lowercase().orEmpty()
                val cl = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                val cr = resp.header("Content-Range").orEmpty()
                val supportsRange = resp.code == 206 || cr.isNotBlank() ||
                    resp.header("Accept-Ranges")?.equals("bytes", ignoreCase = true) == true

                if (!resp.isSuccessful && resp.code != 206) {
                    return@use MediaValidationResult(
                        isValid = false,
                        statusCode = resp.code,
                        contentType = ct,
                        reason = "فشل فحص الرابط: HTTP ${resp.code}"
                    )
                }

                if (isHtmlContentType(ct)) {
                    return@use MediaValidationResult(
                        isValid = false,
                        statusCode = resp.code,
                        contentType = ct,
                        detectedType = "HTML",
                        reason = "الخادم أعاد صفحة HTML بدلاً من ملف وسائط."
                    )
                }

                val bytes = resp.peekBody(4096).bytes()
                val magicType = detectMagicBytesType(bytes)
                val manifestText = if (magicType in setOf("HLS", "DASH")) String(bytes, Charsets.UTF_8) else ""
                if (manifestText.contains("ContentProtection", true) || manifestText.contains("SAMPLE-AES", true) || manifestText.contains("skd://", true)) {
                    return@use MediaValidationResult(false, detectedType = "DRM", reason = "DRM_PROTECTED")
                }
                if (magicType == "HTML" || magicType == "JSON") {
                    return@use MediaValidationResult(
                        isValid = false,
                        statusCode = resp.code,
                        contentType = ct,
                        detectedType = magicType,
                        reason = "محتوى الاستجابة ($magicType) ليس ملف وسائط صالح."
                    )
                }

                val isMediaMime = ct.startsWith("video/") || ct.startsWith("audio/") || ct.startsWith("image/") ||
                    ct.contains("mpegurl") || ct.contains("dash+xml")
                MediaValidationResult(
                    isValid = magicType in setOf("MP4", "WEBM", "HLS", "DASH", "MP3", "OGG", "JPEG", "PNG", "WEBP") ||
                        (isMediaMime && magicType == "BINARY"),
                    statusCode = resp.code,
                    contentType = ct,
                    contentLength = if (resp.code == 206) cr.substringAfterLast('/', "").toLongOrNull() ?: -1L else cl,
                    supportsRange = supportsRange,
                    detectedType = magicType
                )
            }
        }.getOrElse { err ->
            MediaValidationResult(isValid = false, reason = err.localizedMessage ?: "تعذر التحقق من رابط الوسائط")
        }
    }
}
