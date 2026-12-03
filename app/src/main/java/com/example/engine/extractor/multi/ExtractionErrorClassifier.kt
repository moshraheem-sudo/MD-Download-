package com.example.engine.extractor.multi

enum class ExtractionErrorCode {
    AUTHENTICATION_REQUIRED,
    SESSION_EXPIRED,
    ACCESS_DENIED,
    PRIVATE_CONTENT,
    CONTENT_UNAVAILABLE,
    REGION_RESTRICTED,
    EXTRACTOR_FAILED,
    NO_MEDIA_FOUND,
    INVALID_MEDIA_URL,
    EXPIRED_MEDIA_URL,
    DRM_PROTECTED,
    NETWORK_ERROR
}

data class ExtractionFailureInfo(
    val sourceUrl: String,
    val canonicalUrl: String = sourceUrl,
    val platform: String = "Unknown",
    val errorCode: ExtractionErrorCode,
    val userMessage: String,
    val technicalReason: String = "",
    val loginRequired: Boolean = false,
    val sessionExpired: Boolean = false,
    val canRetryInBrowser: Boolean = true,
    val canRetryFallback: Boolean = true,
    val diagnosticReport: String = ""
)

class ClassifiedExtractionException(
    val failureInfo: ExtractionFailureInfo,
    cause: Throwable? = null
) : IllegalStateException(failureInfo.userMessage, cause)

/**
 * Classifies extraction failures accurately without mislabeling general extractor failures
 * as private/login-required content unless real signals are present.
 */
object ExtractionErrorClassifier {

    fun classify(
        sourceUrl: String,
        canonicalUrl: String = sourceUrl,
        platform: String,
        httpStatus: Int = 0,
        rawSignals: List<String> = emptyList(),
        isLoggedIn: Boolean = false,
        isSessionExpired: Boolean = false,
        wafChallenge: Boolean = false,
        drmDetected: Boolean = false,
        diagnosticReport: String = ""
    ): ExtractionFailureInfo {
        val joined = rawSignals.joinToString(" | ").lowercase()

        val code = when {
            drmDetected || joined.contains("drm") || joined.contains("widevine") || joined.contains("playready") ->
                ExtractionErrorCode.DRM_PROTECTED

            isSessionExpired && (httpStatus == 401 || joined.contains("login") || joined.contains("session")) ->
                ExtractionErrorCode.SESSION_EXPIRED

            joined.contains("private") || joined.contains("account is private") || joined.contains("friends only") ->
                ExtractionErrorCode.PRIVATE_CONTENT

            joined.contains("region") || joined.contains("country") || joined.contains("geo") || joined.contains("not available in your") ->
                ExtractionErrorCode.REGION_RESTRICTED

            joined.contains("deleted") || joined.contains("removed") || joined.contains("doesn't exist") ||
                joined.contains("video is unavailable") || httpStatus == 404 || httpStatus == 410 ->
                ExtractionErrorCode.CONTENT_UNAVAILABLE

            httpStatus == 401 || joined.contains("login_required") || joined.contains("sign in") ||
                joined.contains("authentication") || joined.contains("must log in") ->
                if (isLoggedIn) ExtractionErrorCode.ACCESS_DENIED else ExtractionErrorCode.AUTHENTICATION_REQUIRED

            httpStatus == 403 && !wafChallenge ->
                if (isLoggedIn) ExtractionErrorCode.ACCESS_DENIED else ExtractionErrorCode.AUTHENTICATION_REQUIRED

            joined.contains("expired") || joined.contains("410") || joined.contains("signature") ->
                ExtractionErrorCode.EXPIRED_MEDIA_URL

            joined.contains("invalid url") || joined.contains("غير صالح") ->
                ExtractionErrorCode.INVALID_MEDIA_URL

            joined.contains("timeout") || joined.contains("unknownhost") || joined.contains("connectexception") ||
                joined.contains("ssl") || joined.contains("network") ->
                ExtractionErrorCode.NETWORK_ERROR

            joined.contains("no_media") || joined.contains("لم يتم العثور على رابط") ->
                ExtractionErrorCode.NO_MEDIA_FOUND

            else ->
                ExtractionErrorCode.EXTRACTOR_FAILED
        }

        val loginReq = code == ExtractionErrorCode.AUTHENTICATION_REQUIRED ||
            code == ExtractionErrorCode.SESSION_EXPIRED

        val msg = when (code) {
            ExtractionErrorCode.AUTHENTICATION_REQUIRED ->
                "يتطلب هذا المحتوى تسجيل الدخول إلى حسابك في $platform عبر المتصفح المدمج."
            ExtractionErrorCode.SESSION_EXPIRED ->
                "انتهت صلاحية جلسة تسجيل الدخول في $platform. يرجى إعادة تسجيل الدخول عبر المتصفح."
            ExtractionErrorCode.ACCESS_DENIED ->
                "لا يملك الحساب الحالي صلاحية الوصول إلى هذا المحتوى."
            ExtractionErrorCode.PRIVATE_CONTENT ->
                "هذا المحتوى خاص أو مقيد ولا يمكن تنزيله دون صلاحية وصول مباشرة."
            ExtractionErrorCode.CONTENT_UNAVAILABLE ->
                "المحتوى غير متاح أو تم حذفه من المنصة."
            ExtractionErrorCode.REGION_RESTRICTED ->
                "هذا المحتوى مقيد جغرافياً في منطقتك."
            ExtractionErrorCode.DRM_PROTECTED ->
                "هذا المحتوى محمي بحماية رقمية (DRM) ولا يدعم التطبيق تجاوزها."
            ExtractionErrorCode.EXPIRED_MEDIA_URL ->
                "انتهت صلاحية رابط الوسائط المؤقت. أعد تحليل الرابط للحصول على رابط جديد."
            ExtractionErrorCode.INVALID_MEDIA_URL ->
                "الرابط المدخل غير صالح أو غير مدعوم."
            ExtractionErrorCode.NETWORK_ERROR ->
                "تعذر الاتصال بالخادم. تحقق من اتصال الإنترنت وأعد المحاولة."
            ExtractionErrorCode.NO_MEDIA_FOUND ->
                if (wafChallenge) {
                    "تفرض صفحة $platform تحقق المتصفح (WAF). افتح الرابط في المتصفح المدمج لاكتشاف الوسائط."
                } else {
                    "لم يتم العثور على وسائط صالحة للتنزيل في هذا الرابط."
                }
            ExtractionErrorCode.EXTRACTOR_FAILED ->
                if (wafChallenge) {
                    "تتطلب صفحة $platform تحقق المتصفح (WAF/Cookies). افتح الرابط عبر «فتح عبر المتصفح» لالتقاط الوسائط."
                } else {
                    "تعذر استخراج رابط الوسائط من $platform. يمكنك المحاولة عبر المتصفح المدمج."
                }
        }

        return ExtractionFailureInfo(
            sourceUrl = MediaSessionManager.redactSensitiveUrl(sourceUrl),
            canonicalUrl = MediaSessionManager.redactSensitiveUrl(canonicalUrl),
            platform = platform,
            errorCode = code,
            userMessage = msg,
            technicalReason = MediaSessionManager.redactSensitiveUrl(rawSignals.take(4).joinToString("; ")),
            loginRequired = loginReq,
            sessionExpired = code == ExtractionErrorCode.SESSION_EXPIRED,
            canRetryInBrowser = code != ExtractionErrorCode.DRM_PROTECTED && code != ExtractionErrorCode.INVALID_MEDIA_URL,
            canRetryFallback = code != ExtractionErrorCode.DRM_PROTECTED && code != ExtractionErrorCode.PRIVATE_CONTENT,
            diagnosticReport = diagnosticReport
        )
    }
}
