package com.example.ui.screens

import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircleFilled
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Switch
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.data.model.DownloadStatus
import com.example.data.model.MediaDownload
import com.example.data.model.MediaMetadata
import com.example.data.model.MediaType
import com.example.engine.extractor.MediaExtractor
import android.webkit.WebView
import androidx.compose.ui.viewinterop.AndroidView
import com.example.engine.extractor.multi.BrowserMediaSnifferStore
import com.example.ui.browser.BrowserWebViewEngine
import com.example.ui.viewmodel.DetectedMedia
import com.example.ui.viewmodel.MediaFlowViewModel
import com.example.util.BrowserSessionManager
import com.example.util.FormatUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.TimeUnit


data class WebPageLink(
    val title: String,
    val url: String,
    val isMediaLink: Boolean
)

data class LoadedWebPage(
    val url: String,
    val domain: String,
    val title: String,
    val description: String,
    val heroImageUrl: String?,
    val textSnippets: List<String>,
    val links: List<WebPageLink>,
    val sniffedStreamUrls: List<String>
)

private val browserHttpClient = OkHttpClient.Builder()
    .connectTimeout(12, TimeUnit.SECONDS)
    .readTimeout(15, TimeUnit.SECONDS)
    .cookieJar(BrowserSessionManager.persistentCookieJar)
    .followRedirects(true)
    .followSslRedirects(true)
    .build()

/**
 * Built-in Native HTML & Media Browser with Persistent Login Session Storage.
 * Fetches and renders real webpages, preserves login cookies/sessions across restarts,
 * extracts embedded video/audio streams, and provides 1-click downloading across all qualities.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
    viewModel: MediaFlowViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val intelligence = remember { com.example.ui.browser.BrowserMediaIntelligenceEngine(scope) }
    val analysis by intelligence.state.collectAsState()

    LaunchedEffect(Unit) {
        BrowserSessionManager.init(context)
    }

    val currentUrl by viewModel.browserUrl.collectAsState()
    val detectedMediaList by viewModel.detectedMediaList.collectAsState()
    val browserMedia by BrowserMediaSnifferStore.media.collectAsState()

    var urlInputText by remember(currentUrl) { mutableStateOf(currentUrl) }
    var activeTitle by remember { mutableStateOf("Built-in Browser") }
    var activeTargetUrl by remember(currentUrl) { mutableStateOf(currentUrl) }
    var isPageLoading by remember { mutableStateOf(false) }

    val backStack = remember { mutableStateListOf<String>() }
    val forwardStack = remember { mutableStateListOf<String>() }

    var loadedPage by remember { mutableStateOf<LoadedWebPage?>(null) }
    var extractedMeta by remember { mutableStateOf<MediaMetadata?>(null) }

    var showDownloadSheet by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var showLoginSessionSheet by remember { mutableStateOf(false) }
    val loginSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var sessionRefreshTick by remember { mutableIntStateOf(0) }
    var saveLoginEnabledState by remember { mutableStateOf(BrowserSessionManager.isSaveLoginEnabled) }
    val isCurrentSiteLoggedIn = remember(activeTargetUrl, sessionRefreshTick, saveLoginEnabledState) {
        BrowserSessionManager.isDomainLoggedIn(activeTargetUrl)
    }
    val currentSiteAccountName = remember(activeTargetUrl, sessionRefreshTick, saveLoginEnabledState) {
        BrowserSessionManager.getLoggedInAccountName(activeTargetUrl)
    }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            intelligence.close()
            webViewRef?.let { BrowserWebViewEngine.release(it) }
            webViewRef?.stopLoading()
            webViewRef?.destroy()
            if (!BrowserSessionManager.isSaveLoginEnabled) BrowserSessionManager.clearAllSessions(context)
        }
    }
    var webViewProgress by remember { mutableIntStateOf(0) }
    var showLiveWebView by remember { mutableStateOf(true) }
    var drmBlockedOnPage by remember { mutableStateOf(false) }

    fun isDirectMediaPage(input: String): Boolean {
        val u = input.lowercase().trim()
        if (!u.startsWith("http://") && !u.startsWith("https://")) return false
        return u.contains("youtube.com") ||
            u.contains("youtu.be") ||
            u.contains("instagram.com") ||
            u.contains("instagr.am") ||
            u.contains("tiktok.com") ||
            u.endsWith(".mp4") ||
            u.endsWith(".mp3") ||
            u.endsWith(".m4a") ||
            u.endsWith(".webm")
    }

    fun navigateToPage(rawInput: String, recordHistory: Boolean = true) {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) return

        val cleanExtracted = MediaExtractor.sanitizeAndExtractUrl(trimmed)
        val resolvedUrl = when {
            cleanExtracted.startsWith("http://", true) || cleanExtracted.startsWith("https://", true) -> cleanExtracted
            trimmed.contains(".") && !trimmed.contains(" ") -> "https://$trimmed"
            else -> "https://www.youtube.com/results?search_query=${URLEncoder.encode(trimmed, "UTF-8")}"
        }

        if (!com.example.util.SecurityGuard.isSafeNetworkUrl(resolvedUrl)) return
        if (recordHistory && activeTargetUrl.isNotBlank() && activeTargetUrl != resolvedUrl) {
            backStack.add(activeTargetUrl)
            forwardStack.clear()
        }

        BrowserMediaSnifferStore.beginPage(resolvedUrl, force = true)
        extractedMeta = null
        loadedPage = null
        viewModel.clearDetectedMedia()
        showDownloadSheet = false
        urlInputText = resolvedUrl
        activeTargetUrl = resolvedUrl
        drmBlockedOnPage = false
        viewModel.setBrowserUrl(resolvedUrl)
        webViewRef?.let { wv ->
            if (wv.url != resolvedUrl) {
                wv.loadUrl(resolvedUrl)
            }
        }

        if (showLiveWebView) return
        val navigationToken = BrowserMediaSnifferStore.navigationId
        scope.launch {
            isPageLoading = true

            // 1. Fetch and parse real webpage HTML if it's a web URL
            val pageData = fetchAndParseRealWebPage(resolvedUrl)
            if (!BrowserMediaSnifferStore.isCurrent(resolvedUrl, navigationToken)) return@launch
            loadedPage = pageData
            if (pageData != null && pageData.title.isNotBlank()) {
                activeTitle = pageData.title
            }

            // Register any direct stream URLs found in the page HTML
            pageData?.sniffedStreamUrls?.forEach { stream ->
                viewModel.addDetectedMedia(
                    DetectedMedia(
                        title = pageData.title.ifBlank { "Web Video Stream" },
                        pageUrl = resolvedUrl,
                        streamUrl = stream,
                        mimeType = "video/mp4",
                        estimatedSize = 18_000_000L
                    )
                )
            }

            // 2. If it's a video page or has extractable media, extract full formats immediately
            if (isDirectMediaPage(resolvedUrl) || pageData?.sniffedStreamUrls?.isNotEmpty() == true) {
                val res = MediaExtractor.extract(resolvedUrl)
                if (!BrowserMediaSnifferStore.isCurrent(resolvedUrl, navigationToken)) return@launch
                res.onSuccess { meta ->
                    extractedMeta = meta
                    activeTitle = meta.title
                    meta.formats.firstOrNull()?.let { fmt ->
                        viewModel.addDetectedMedia(
                            DetectedMedia(
                                title = meta.title,
                                pageUrl = meta.url,
                                streamUrl = fmt.streamUrl,
                                mimeType = if (fmt.mediaType == MediaType.AUDIO) "audio/mp3" else "video/mp4",
                                estimatedSize = fmt.estimatedSizeBytes
                            )
                        )
                    }
                }.onFailure {
                    extractedMeta = null
                }
            } else {
                extractedMeta = null
            }

            // Probe sniffed media streams if extractedMeta is null but streams were detected
            if (extractedMeta == null && pageData?.sniffedStreamUrls?.isNotEmpty() == true) {
                val res = MediaExtractor.extract(resolvedUrl)
                if (!BrowserMediaSnifferStore.isCurrent(resolvedUrl, navigationToken)) return@launch
                res.onSuccess { meta ->
                    extractedMeta = meta
                    activeTitle = meta.title
                }
            }

            isPageLoading = false
        }
    }

    LaunchedEffect(currentUrl) {
        if (currentUrl.isNotBlank()) {
            navigateToPage(currentUrl, recordHistory = false)
        }
    }

    BackHandler(enabled = backStack.isNotEmpty()) {
        val prev = backStack.removeAt(backStack.lastIndex)
        forwardStack.add(activeTargetUrl)
        navigateToPage(prev, recordHistory = false)
    }

    // WebView may redirect or change the URL inside a page without updating the address state.
    // The extractor uses the observed navigation URL, so match by its navigation token.
    val currentMedia = BrowserMediaSnifferStore.visibleForNavigation(browserMedia, analysis.navigationId)
    val badgeCount = currentMedia.distinctBy { BrowserMediaSnifferStore.contentKey(it) }.size
    val hasValidMedia = badgeCount > 0 && !drmBlockedOnPage

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 1. Browser Top Address & Search Bar - pulled flush to the top bar
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("browser_top_bar"),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Clean, uncluttered Address Bar Row (no overlapping icons)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .height(38.dp),
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            border = BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (urlInputText.startsWith("https")) Icons.Default.Lock else Icons.Default.Search,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                    tint = if (urlInputText.startsWith("https")) Color(0xFF10B981) else MaterialTheme.colorScheme.primary
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                androidx.compose.foundation.text.BasicTextField(
                                    value = urlInputText,
                                    onValueChange = { urlInputText = it },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodySmall.copy(
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurface
                                    ),
                                    cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                    keyboardActions = KeyboardActions(
                                        onGo = {
                                            focusManager.clearFocus()
                                            navigateToPage(urlInputText)
                                        }
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("browser_url_input"),
                                    decorationBox = { innerTextField ->
                                        if (urlInputText.isEmpty()) {
                                            Text(
                                                text = stringResource(R.string.url_input_hint),
                                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        innerTextField()
                                    }
                                )
                                if (urlInputText.isNotBlank()) {
                                    IconButton(
                                        onClick = { urlInputText = "" },
                                        modifier = Modifier.size(26.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Clear",
                                            modifier = Modifier.size(14.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                } else {
                                    IconButton(
                                        onClick = {
                                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                            val text = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                                            if (text.isNotBlank()) {
                                                focusManager.clearFocus()
                                                navigateToPage(text)
                                            }
                                        },
                                        modifier = Modifier.size(26.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ContentPaste,
                                            contentDescription = "Paste",
                                            modifier = Modifier.size(15.dp),
                                            tint = Color(0xFFFFB300)
                                        )
                                    }
                                }
                            }
                        }

                        BadgedBox(badge = { if (badgeCount > 0) Badge { Text(badgeCount.toString()) } }) {
                            IconButton(onClick = { showDownloadSheet = true }, modifier = Modifier.testTag("browser_download_btn")) {
                                Icon(Icons.Default.Download, contentDescription = "تنزيل / إعادة تحليل الصفحة", tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                        IconButton(
                            onClick = {
                                focusManager.clearFocus()
                                webViewRef?.reload()
                                navigateToPage(urlInputText, recordHistory = false)
                            },
                            modifier = Modifier
                                .size(32.dp)
                                .testTag("browser_reload_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Reload",
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        IconButton(
                            onClick = {
                                focusManager.clearFocus()
                                navigateToPage("https://m.youtube.com")
                            },
                            modifier = Modifier
                                .size(32.dp)
                                .testTag("browser_home_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Home,
                                contentDescription = "Home",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    AnimatedVisibility(visible = isPageLoading) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.5.dp),
                            color = Color(0xFFFFB300)
                        )
                    }
                }
            }

            // 2. Navigation Controls + Quick Platform Bookmarks Bar
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IconButton(
                        onClick = {
                            if (backStack.isNotEmpty()) {
                                val prev = backStack.removeAt(backStack.lastIndex)
                                forwardStack.add(activeTargetUrl)
                                navigateToPage(prev, recordHistory = false)
                            }
                        },
                        enabled = backStack.isNotEmpty(),
                        modifier = Modifier
                            .size(28.dp)
                            .testTag("browser_back_btn")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            modifier = Modifier.size(17.dp)
                        )
                    }

                    IconButton(
                        onClick = {
                            if (forwardStack.isNotEmpty()) {
                                val next = forwardStack.removeAt(forwardStack.lastIndex)
                                backStack.add(activeTargetUrl)
                                navigateToPage(next, recordHistory = false)
                            } else {
                                focusManager.clearFocus()
                                navigateToPage(urlInputText)
                            }
                        },
                        modifier = Modifier
                            .size(28.dp)
                            .testTag("browser_forward_btn")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = "Forward",
                            modifier = Modifier.size(17.dp)
                        )
                    }

                    IconButton(
                        onClick = { showLoginSessionSheet = true },
                        modifier = Modifier
                            .size(28.dp)
                            .testTag("browser_login_session_btn")
                    ) {
                        Icon(
                            imageVector = if (isCurrentSiteLoggedIn) Icons.Default.VerifiedUser else Icons.Default.AccountCircle,
                            contentDescription = stringResource(R.string.browser_login_sessions_btn),
                            tint = if (isCurrentSiteLoggedIn) Color(0xFF10B981) else Color(0xFFFFB300),
                            modifier = Modifier.size(18.dp)
                        )
                    }


                    // Persistent Login Session Chip
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (isCurrentSiteLoggedIn) Color(0xFF10B981).copy(alpha = 0.18f) else MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            1.dp,
                            if (isCurrentSiteLoggedIn) Color(0xFF10B981) else Color(0xFFFFB300).copy(alpha = 0.7f)
                        ),
                        modifier = Modifier
                            .clickable {
                                showLoginSessionSheet = true
                            }
                            .testTag("browser_save_login_chip")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (isCurrentSiteLoggedIn) Icons.Default.VerifiedUser else Icons.Default.Key,
                                contentDescription = null,
                                tint = if (isCurrentSiteLoggedIn) Color(0xFF10B981) else Color(0xFFFFB300),
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = if (isCurrentSiteLoggedIn) {
                                    stringResource(R.string.browser_session_saved_badge)
                                } else {
                                    stringResource(R.string.browser_login_sessions_btn)
                                },
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = if (isCurrentSiteLoggedIn) Color(0xFF10B981) else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    val quickSites = listOf(
                        Triple("YouTube", "https://m.youtube.com", Color(0xFFFF0000)),
                        Triple("TikTok", "https://www.tiktok.com", Color(0xFF00F2FE)),
                        Triple("Instagram", "https://www.instagram.com", Color(0xFFE1306C))
                    )

                    quickSites.forEach { (name, siteUrl, brandColor) ->
                        val siteLogged = remember(siteUrl, sessionRefreshTick, saveLoginEnabledState) {
                            BrowserSessionManager.isDomainLoggedIn(siteUrl)
                        }
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(
                                1.dp,
                                if (siteLogged) Color(0xFF10B981) else brandColor.copy(alpha = 0.45f)
                            ),
                            modifier = Modifier.clickable {
                                focusManager.clearFocus()
                                navigateToPage(siteUrl)
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(if (siteLogged) Color(0xFF10B981) else brandColor)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (siteLogged) "$name ✓" else name,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }

            // 3. Main Interactive Webpage & Video Stream View (Real WebView + Fallback Card)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("browser_webview")
            ) {
                val showRealWeb = showLiveWebView && activeTargetUrl.startsWith("http", true)
                if (showRealWeb) {
                    AndroidView(
                        factory = { ctx ->
                            WebView(ctx).apply {
                                BrowserWebViewEngine.configureWebView(
                                    webView = this,
                                    context = ctx,
                                    getCurrentPageUrl = { activeTargetUrl },
                                    getCurrentPageTitle = { activeTitle },
                                    onPageStarted = { startedUrl ->
                                        extractedMeta = null
                                        loadedPage = null
                                        showDownloadSheet = false
                                        drmBlockedOnPage = false
                                        viewModel.clearDetectedMedia()
                                        isPageLoading = true
                                        urlInputText = startedUrl
                                        activeTargetUrl = startedUrl
                                        intelligence.navigate(startedUrl, BrowserMediaSnifferStore.navigationId)
                                    },
                                    onPageFinished = { finishedUrl, pageTitle, loggedInNow ->
                                        isPageLoading = false
                                        sessionRefreshTick++
                                        if (pageTitle.isNotBlank()) activeTitle = pageTitle
                                        urlInputText = finishedUrl
                                        activeTargetUrl = finishedUrl
                                        intelligence.navigate(finishedUrl, BrowserMediaSnifferStore.navigationId, pageTitle)
                                        intelligence.metadata(pageTitle, null)
                                        viewModel.syncDetectedMediaFromStore(finishedUrl)
                                        val pendingReturn = viewModel.pendingAuthReturnUrl.value
                                        if (!pendingReturn.isNullOrBlank() &&
                                            !BrowserWebViewEngine.isLoginUrl(finishedUrl) &&
                                            (loggedInNow || BrowserSessionManager.isDomainLoggedIn(finishedUrl))
                                        ) {
                                            val targetPost = viewModel.consumePendingAuthReturnUrl()
                                            if (!targetPost.isNullOrBlank()) {
                                                Toast.makeText(
                                                    context,
                                                    "تم تسجيل الدخول بنجاح — جاري العودة للمنشور",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                                navigateToPage(targetPost)
                                            }
                                        }
                                    },
                                    onProgressChanged = { p -> webViewProgress = p },
                                    onCandidateCaptured = { candidate ->
                                        intelligence.candidate(candidate, if (candidate.id.startsWith("network:")) "NETWORK" else "DOM")
                                    },
                                    onDrmDetected = {
                                        drmBlockedOnPage = true
                                        intelligence.drm()
                                    },
                                    onMetadata = { title, poster -> intelligence.metadata(title, poster) }
                                )
                                webViewRef = this
                                loadUrl(activeTargetUrl)
                            }
                        },
                        update = { wv ->
                            webViewRef = wv
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 92.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // A. Extracted Media Card (When visiting a video URL or page with embedded video)
                extractedMeta?.let { meta ->
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                            ),
                            border = BorderStroke(1.5.dp, Color(0xFFFFB300))
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = Icons.Default.CheckCircle,
                                            contentDescription = null,
                                            tint = Color(0xFF10B981),
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = (meta.author?.ifBlank { "Media" } ?: "Media") + " • جاهز للتحميل والتشغيل",
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                            color = Color(0xFFFFB300)
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(10.dp))

                                if (!meta.thumbnailUrl.isNullOrBlank()) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(16f / 9f)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(Color.Black)
                                            .clickable {
                                                // Preview directly in Aura Player if direct stream is available
                                                val directFmt = meta.formats.firstOrNull {
                                                    !it.streamUrl.contains("loader.to", true)
                                                }
                                                if (directFmt != null) {
                                                    viewModel.playMedia(
                                                        MediaDownload(
                                                            title = meta.title,
                                                            sourceUrl = meta.url,
                                                            downloadUrl = directFmt.streamUrl,
                                                            mediaType = directFmt.mediaType,
                                                            quality = directFmt.resolutionOrQuality,
                                                            containerFormat = directFmt.containerFormat,
                                                            thumbnailUrl = meta.thumbnailUrl,
                                                            totalBytes = directFmt.estimatedSizeBytes,
                                                            downloadedBytes = 0L,
                                                            status = DownloadStatus.COMPLETED
                                                        )
                                                    )
                                                } else {
                                                    showDownloadSheet = true
                                                }
                                            }
                                    ) {
                                        AsyncImage(
                                            model = ImageRequest.Builder(context)
                                                .data(meta.thumbnailUrl)
                                                .allowHardware(false)
                                                .crossfade(true)
                                                .build(),
                                            contentDescription = meta.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                        Icon(
                                            imageVector = Icons.Default.PlayCircleFilled,
                                            contentDescription = null,
                                            tint = Color.White.copy(alpha = 0.9f),
                                            modifier = Modifier
                                                .size(54.dp)
                                                .align(Alignment.Center)
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(10.dp))
                                }

                                Text(
                                    text = meta.title,
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )

                                Spacer(modifier = Modifier.height(12.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            activeTitle = meta.title
                                            activeTargetUrl = meta.url
                                            showDownloadSheet = true
                                        },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = Color(0xFFFFB300),
                                            contentColor = Color.Black
                                        )
                                    ) {
                                        Icon(Icons.Default.Download, contentDescription = null)
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = stringResource(R.string.btn_start_download),
                                            fontWeight = FontWeight.Bold
                                        )
                                    }

                                    val playableFmt = meta.formats.firstOrNull { !it.streamUrl.contains("loader.to", true) }
                                    if (playableFmt != null) {
                                        OutlinedButton(
                                            onClick = {
                                                viewModel.playMedia(
                                                    MediaDownload(
                                                        title = meta.title,
                                                        sourceUrl = meta.url,
                                                        downloadUrl = playableFmt.streamUrl,
                                                        mediaType = playableFmt.mediaType,
                                                        quality = playableFmt.resolutionOrQuality,
                                                        containerFormat = playableFmt.containerFormat,
                                                        thumbnailUrl = meta.thumbnailUrl,
                                                        totalBytes = playableFmt.estimatedSizeBytes,
                                                        downloadedBytes = 0L,
                                                        status = DownloadStatus.COMPLETED
                                                    )
                                                )
                                            },
                                            shape = RoundedCornerShape(12.dp),
                                            border = BorderStroke(1.dp, Color(0xFF38BDF8))
                                        ) {
                                            Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color(0xFF38BDF8))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("معاينة", color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // B. Live Rendered Webpage Card (Shows the actual opened webpage's content, images, and interactive links)
                loadedPage?.let { page ->
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surface
                            ),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Language,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = page.domain,
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = Color(0xFFFFB300).copy(alpha = 0.2f),
                                        border = BorderStroke(1.dp, Color(0xFFFFB300)),
                                        modifier = Modifier.clickable {
                                            activeTitle = page.title
                                            activeTargetUrl = page.url
                                            showDownloadSheet = true
                                        }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Download,
                                                contentDescription = null,
                                                tint = Color(0xFFFFB300),
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = "تحميل من هذه الصفحة",
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                                color = Color(0xFFFFB300)
                                            )
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.height(8.dp))

                                Text(
                                    text = page.title,
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )

                                if (!page.heroImageUrl.isNullOrBlank() && extractedMeta == null) {
                                    Spacer(modifier = Modifier.height(10.dp))
                                    AsyncImage(
                                        model = ImageRequest.Builder(context)
                                            .data(page.heroImageUrl)
                                            .allowHardware(false)
                                            .crossfade(true)
                                            .build(),
                                        contentDescription = page.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(16f / 9f)
                                            .clip(RoundedCornerShape(10.dp))
                                    )
                                }

                                // Quick Multi-Method Download Row directly on Webpage Card
                                Spacer(modifier = Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            activeTitle = page.title
                                            activeTargetUrl = page.url
                                            val directStream = page.sniffedStreamUrls.firstOrNull()
                                            if (!directStream.isNullOrBlank()) {
                                                viewModel.queueDirectDownload(
                                                    title = page.title.ifBlank { "Web Video" },
                                                    sourceUrl = page.url,
                                                    streamUrl = directStream,
                                                    mediaType = MediaType.VIDEO,
                                                    quality = "720p HD",
                                                    containerFormat = "mp4",
                                                    thumbnailUrl = page.heroImageUrl,
                                                    estimatedSizeBytes = 20_000_000L
                                                )
                                                Toast.makeText(context, "بدء التنزيل المباشر للفيديو (MP4)...", Toast.LENGTH_SHORT).show()
                                            } else {
                                                viewModel.extractAndDownloadFromBrowserWithQuality(
                                                    pageUrl = page.url,
                                                    fallbackTitle = page.title,
                                                    preferredQuality = "720p",
                                                    isAudio = false
                                                )
                                                Toast.makeText(context, "بدء استخراج وتنزيل الفيديو...", Toast.LENGTH_SHORT).show()
                                            }
                                        },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(10.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = Color(0xFFFFB300),
                                            contentColor = Color.Black
                                        ),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                                    ) {
                                        Icon(Icons.Default.Videocam, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("تنزيل فيديو سريع", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold))
                                    }

                                    OutlinedButton(
                                        onClick = {
                                            activeTitle = page.title
                                            activeTargetUrl = page.url
                                            val directStream = page.sniffedStreamUrls.firstOrNull()
                                            if (!directStream.isNullOrBlank()) {
                                                viewModel.queueDirectDownload(
                                                    title = page.title.ifBlank { "Web Audio" },
                                                    sourceUrl = page.url,
                                                    streamUrl = directStream,
                                                    mediaType = MediaType.AUDIO,
                                                    quality = "320 kbps MP3",
                                                    containerFormat = "mp3",
                                                    thumbnailUrl = page.heroImageUrl,
                                                    estimatedSizeBytes = 4_500_000L
                                                )
                                                Toast.makeText(context, "بدء تنزيل الصوت المباشر (MP3)...", Toast.LENGTH_SHORT).show()
                                            } else {
                                                viewModel.extractAndDownloadFromBrowserWithQuality(
                                                    pageUrl = page.url,
                                                    fallbackTitle = page.title,
                                                    preferredQuality = "320kbps",
                                                    isAudio = true
                                                )
                                                Toast.makeText(context, "بدء استخراج وتنزيل الصوت (MP3)...", Toast.LENGTH_SHORT).show()
                                            }
                                        },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                                    ) {
                                        Icon(Icons.Default.Audiotrack, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("تنزيل صوت MP3", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold))
                                    }
                                }

                                if (page.description.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(
                                        text = page.description,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 4,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                if (page.textSnippets.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    page.textSnippets.take(4).forEach { para ->
                                        Text(
                                            text = "• $para",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(vertical = 2.dp)
                                        )
                                    }
                                }

                                if (page.links.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Text(
                                        text = "روابط وصفحات داخل الموقع (${page.links.size}):",
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    page.links.take(8).forEach { link ->
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 3.dp)
                                                .clickable {
                                                    navigateToPage(link.url)
                                                }
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(
                                                    imageVector = if (link.isMediaLink) Icons.Default.Videocam else Icons.AutoMirrored.Filled.OpenInNew,
                                                    contentDescription = null,
                                                    tint = if (link.isMediaLink) Color(0xFFFFB300) else MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Text(
                                                    text = link.title,
                                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // C. Clean Welcome & Link Input Card (Shown when no URL is currently loaded)
                if (extractedMeta == null && loadedPage == null && !isPageLoading) {
                    item {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 14.dp),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surface
                            ),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(22.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(66.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFFFFB300).copy(alpha = 0.15f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Language,
                                        contentDescription = null,
                                        tint = Color(0xFFFFB300),
                                        modifier = Modifier.size(36.dp)
                                    )
                                }

                                Spacer(modifier = Modifier.height(14.dp))

                                Text(
                                    text = "متصفح ومكتشف الروابط الحقيقي",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Center
                                )

                                Spacer(modifier = Modifier.height(8.dp))

                                Text(
                                    text = "أدخل أو الصق أي رابط فيديو أو صوت في شريط العنوان أعلاه لاكتشافه ومعاينته وتنزيله فوراً. لا توجد أي فيديوهات وهمية، فقط الروابط الحقيقية التي تضيفها.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )

                                Spacer(modifier = Modifier.height(18.dp))

                                // Quick Paste Button
                                Button(
                                    onClick = {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        val text = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                                        if (text.isNotBlank()) {
                                            focusManager.clearFocus()
                                            navigateToPage(text)
                                        } else {
                                            Toast.makeText(context, "الحافظة فارغة، يرجى نسخ رابط أولاً", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color(0xFFFFB300),
                                        contentColor = Color.Black
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("لصق رابط من الحافظة", fontWeight = FontWeight.Bold)
                                }

                                Spacer(modifier = Modifier.height(12.dp))

                                // Quick Platform Shortcuts
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            focusManager.clearFocus()
                                            navigateToPage("https://m.youtube.com")
                                        },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, Color(0xFFFF0000).copy(alpha = 0.5f))
                                    ) {
                                        Text("YouTube", color = Color(0xFFFF0000), style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold))
                                    }

                                    OutlinedButton(
                                        onClick = {
                                            focusManager.clearFocus()
                                            navigateToPage("https://www.tiktok.com")
                                        },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, Color(0xFF00F2FE).copy(alpha = 0.5f))
                                    ) {
                                        Text("TikTok", color = Color(0xFF00F2FE), style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold))
                                    }

                                    OutlinedButton(
                                        onClick = {
                                            focusManager.clearFocus()
                                            navigateToPage("https://www.instagram.com")
                                        },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, Color(0xFFE1306C).copy(alpha = 0.5f))
                                    ) {
                                        Text("Instagram", color = Color(0xFFE1306C), style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold))
                                    }
                                }
                            }
                        }
                    }
                }
            }
                }
            }
        }

    }

    // Verified content groups and their actual formats.
    if (showDownloadSheet) {
        ModalBottomSheet(onDismissRequest = { showDownloadSheet = false }, sheetState = sheetState) {
            LazyColumn(modifier = Modifier.fillMaxWidth().testTag("snaptube_bottom_sheet"),
                contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    Text(analysis.title.ifBlank { activeTitle }, style = MaterialTheme.typography.titleMedium)
                    Text(analysis.page.platform + " • " + "الوسائط: $badgeCount")
                    analysis.thumbnail?.let { thumbnail ->
                        AsyncImage(model = thumbnail, contentDescription = "صورة الغلاف — ليست فيديو",
                            modifier = Modifier.fillMaxWidth().height(140.dp), contentScale = ContentScale.Fit)
                        Text("الغلاف", style = MaterialTheme.typography.labelSmall)
                    }
                    if (analysis.analyzing) { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()); Text("جاري البحث والتحقق من الوسائط…") }
                    OutlinedButton(enabled = !analysis.analyzing && !drmBlockedOnPage, onClick = {
                        webViewRef?.let { BrowserWebViewEngine.injectMediaDetector(it) }
                        intelligence.analyze(force = true)
                    }) { Text("إعادة تحليل الصفحة") }
                    OutlinedButton(onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Browser Media Extraction Diagnostics", intelligence.diagnostics()))
                        Toast.makeText(context, "تم نسخ تقرير التشخيص دون بيانات الجلسة", Toast.LENGTH_SHORT).show()
                    }) { Text("نسخ تقرير التشخيص") }
                    if (drmBlockedOnPage) Text("المحتوى محمي بـ DRM ولا يمكن تنزيله")
                    else if (!analysis.analyzing && analysis.error != "OK") Text(
                        if (analysis.thumbnail != null) "استخراج الفيديو غير مكتمل؛ الغلاف وحده ليس نتيجة فيديو." else "لم يُعثر على وسائط متحقق منها. شغّل المحتوى أو سجل الدخول ثم أعد التحليل.")
                }
                currentMedia.groupBy { BrowserMediaSnifferStore.contentKey(it) }.forEach { (_, formats) ->
                    item { Text(formats.first().title, fontWeight = FontWeight.Bold) }
                    items(formats.sortedBy { it.mediaType.ordinal }, key = { it.streamUrl }) { format ->
                        val audio = formats.filter { candidate ->
                            candidate.mediaType == MediaType.AUDIO && when (format.containerFormat) {
                                "mp4" -> candidate.containerFormat in listOf("m4a", "mp4") &&
                                    (candidate.audioCodec == null || candidate.audioCodec.startsWith("mp4a"))
                                "webm" -> candidate.containerFormat == "webm" &&
                                    (candidate.audioCodec == null || candidate.audioCodec.startsWith("opus"))
                                else -> false
                            }
                        }.maxByOrNull { it.estimatedSizeBytes }
                        val pairedAudio = if (format.hasVideo && !format.hasAudio &&
                            (analysis.page.platform == "YouTube" || format.containerFormat == "mp4")) audio?.streamUrl else null
                        val canDownload = format.containerFormat != "mpd" && !drmBlockedOnPage
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(format.kind.name + " • " + format.qualityLabel + " • " + format.containerFormat.uppercase())
                                Text(if (format.estimatedSizeBytes > 0) FormatUtils.formatBytes(format.estimatedSizeBytes) else "الحجم غير متوفر")
                                if (format.hasVideo && !format.hasAudio) Text(if (pairedAudio != null) "سيُدمج الصوت المتاح مع الفيديو" else "مسار فيديو فقط؛ لا يوجد صوت متوافق للدمج")
                                if (!canDownload) Text("قائمة DASH: استخدم إعادة التحليل لاستخراج مسارات قابلة للتنزيل")
                                Button(enabled = canDownload, onClick = {
                                    viewModel.queueDirectDownload(title = format.title, sourceUrl = format.pageUrl,
                                        streamUrl = format.streamUrl, mediaType = format.mediaType,
                                        quality = format.qualityLabel, containerFormat = format.containerFormat,
                                        thumbnailUrl = format.thumbnailUrl, estimatedSizeBytes = format.estimatedSizeBytes,
                                        audioStreamUrl = pairedAudio, requestHeaders = format.requestHeaders,
                                        selectedFormatId = format.id, extractionEngine = analysis.strategy,
                                        selectedProtocol = if (format.isManifest) format.containerFormat else "https")
                                    showDownloadSheet = false
                                }) { Text("بدء التنزيل") }
                            }
                        }
                    }
                }
            }
        }
    }

    // 6. Browser Login & Session Persistence Manager Modal Sheet
    if (showLoginSessionSheet) {
        var accountInput by remember(activeTargetUrl) {
            mutableStateOf(currentSiteAccountName.orEmpty())
        }
        var tokenOrCookieInput by remember { mutableStateOf("") }
        val platformStates = remember(sessionRefreshTick, saveLoginEnabledState) {
            BrowserSessionManager.getSupportedPlatformStates()
        }

        ModalBottomSheet(
            onDismissRequest = { showLoginSessionSheet = false },
            sheetState = loginSheetState,
            containerColor = MaterialTheme.colorScheme.surface,
            tonalElevation = 8.dp
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 8.dp)
                    .testTag("browser_login_session_sheet"),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF10B981).copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.VerifiedUser,
                                contentDescription = null,
                                tint = Color(0xFF10B981),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.browser_session_dialog_title),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = stringResource(R.string.browser_session_dialog_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { showLoginSessionSheet = false }) {
                            Icon(Icons.Default.Close, contentDescription = "Close")
                        }
                    }
                }

                // Auto-save login sessions toggle
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.browser_auto_save_login),
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (saveLoginEnabledState) "مفعّل: يتم حفظ الكوكيز وحالة الحساب تلقائياً" else "متوقف مؤقتاً",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (saveLoginEnabledState) Color(0xFF10B981) else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = saveLoginEnabledState,
                                onCheckedChange = { enabled ->
                                    saveLoginEnabledState = enabled
                                    BrowserSessionManager.setSaveLoginEnabled(context, enabled)
                                    sessionRefreshTick++
                                }
                            )
                        }
                    }
                }

                // Current Website Save Session Card
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                        ),
                        border = BorderStroke(
                            1.dp,
                            if (isCurrentSiteLoggedIn) Color(0xFF10B981) else Color(0xFFFFB300)
                        )
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = activeTargetUrl.ifBlank { "https://m.youtube.com" },
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (isCurrentSiteLoggedIn) Color(0xFF10B981).copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceVariant
                                ) {
                                    Text(
                                        text = if (isCurrentSiteLoggedIn) {
                                            stringResource(R.string.browser_session_saved_badge)
                                        } else {
                                            stringResource(R.string.browser_session_not_logged_in)
                                        },
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = if (isCurrentSiteLoggedIn) Color(0xFF10B981) else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            Text(
                                text = "لأمان حسابك، يتم تسجيل الدخول مباشرة عبر الصفحة الرسمية للموقع داخل المتصفح المدمج دون إدخال أي كلمة مرور في واجهات التطبيق.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Spacer(modifier = Modifier.height(10.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = {
                                        val target = activeTargetUrl.ifBlank { "https://www.tiktok.com/login" }
                                        showLoginSessionSheet = false
                                        viewModel.openInBrowserForAuth(target)
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("save_current_session_btn"),
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color(0xFF10B981),
                                        contentColor = Color.White
                                    )
                                ) {
                                    Icon(Icons.Default.VerifiedUser, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "فتح صفحة تسجيل الدخول الرسمية",
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                                    )
                                }

                                if (isCurrentSiteLoggedIn) {
                                    OutlinedButton(
                                        onClick = {
                                            BrowserSessionManager.logoutPlatformSession(context, activeTargetUrl)
                                            accountInput = ""
                                            tokenOrCookieInput = ""
                                            sessionRefreshTick++
                                            Toast.makeText(
                                                context,
                                                context.getString(R.string.toast_session_cleared),
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.DeleteOutline,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // All Supported Platforms Login Status List
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "حالات تسجيل الدخول للمنصات:",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.browser_clear_all_sessions),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.clickable {
                                BrowserSessionManager.clearAllSessions(context)
                                sessionRefreshTick++
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.toast_session_cleared),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        )
                    }
                }

                items(platformStates) { pState ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.AccountCircle, contentDescription = pState.name)
                                Text(pState.name, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 8.dp))
                            }
                            Text(pState.status.label)
                            if (pState.id == "youtube") Text("قد ترفض Google تسجيل الدخول داخل WebView. جلسة المتصفح الخارجي لا تنتقل تلقائياً إلى التطبيق.")
                            Button(onClick = {
                                showLoginSessionSheet = false
                                navigateToPage(pState.loginUrl)
                            }) { Text("فتح وتسجيل الدخول") }
                            OutlinedButton(onClick = { showLoginSessionSheet = false; navigateToPage("https://www." + pState.domain) }) { Text("فتح الموقع") }
                            OutlinedButton(onClick = {
                                BrowserSessionManager.syncFromWebKitCookieManager(context, "https://www." + pState.domain)
                                sessionRefreshTick++
                            }) { Text("إعادة التحقق من الجلسة") }
                            OutlinedButton(onClick = {
                                BrowserSessionManager.logoutPlatformSession(context, pState.domain)
                                sessionRefreshTick++
                                Toast.makeText(context, "تم مسح الكوكيز المتاحة؛ لإلغاء جميع جلسات الحساب استخدم إعدادات الموقع الرسمية", Toast.LENGTH_LONG).show()
                            }) { Text("تسجيل الخروج / مسح الجلسة المتاحة") }
                        }
                    }
                }
            }
        }
    }
}

private suspend fun fetchAndParseRealWebPage(url: String): LoadedWebPage? = withContext(Dispatchers.IO) {
    if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return@withContext null
    runCatching {
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 13; SM-S918B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.6099.230 Mobile Safari/537.36")
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "ar,en-US;q=0.9,en;q=0.8")

        BrowserSessionManager.getCookieHeaderForUrl(url)?.let { cookie ->
            reqBuilder.header("Cookie", cookie)
        }

        val resp = browserHttpClient.newCall(reqBuilder.build()).execute()
        val setCookies = resp.headers("Set-Cookie")
        if (setCookies.isNotEmpty()) {
            BrowserSessionManager.saveCookiesForUrl(url, setCookies)
        }
        val finalUrl = resp.request.url.toString()
        val html = resp.body?.string().orEmpty()
        resp.close()

        if (html.isBlank()) return@withContext null

        val domain = runCatching { URI(finalUrl).host ?: finalUrl }.getOrDefault(finalUrl)

        val title = Regex("""<meta[^>]+property=["']og:title["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)
            ?: Regex("""<title[^>]*>([^<]+)</title>""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.get(1)
            ?: domain

        val desc = Regex("""<meta[^>]+(?:name|property)=["'](?:description|og:description)["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1).orEmpty()

        val ogImage = Regex("""<meta[^>]+property=["']og:image["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)

        // Extract text paragraphs / headings
        val paragraphs = Regex("""<(?:h1|h2|h3|p)[^>]*>([^<]{20,220})</(?:h1|h2|h3|p)>""", RegexOption.IGNORE_CASE)
            .findAll(html)
            .map { it.groupValues[1].replace(Regex("\\s+"), " ").trim() }
            .filter { !it.contains("{") && !it.contains("function(") }
            .distinct()
            .take(5)
            .toList()

        // Extract direct video/audio streams in HTML (including Facebook fbcdn.net & OK.ru mycdn.me/okcdn.ru)
        val sniffedStreams = mutableListOf<String>()
        val unescapedHtml = html
            .replace("\\/", "/")
            .replace("\\u0026", "&")
            .replace("\\u003d", "=")
            .replace("\\u0025", "%")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")

        val streamPatterns = listOf(
            Regex("""https?://[^\s"'<>\\]+\.(?:mp4|m4a|mp3|webm)(?:\?[^\s"'<>\\]+)?""", RegexOption.IGNORE_CASE),
            Regex("""https?://[a-zA-Z0-9.-]*(?:fbcdn\.net|mycdn\.me|okcdn\.ru)/[^\s"'<>\\]+""", RegexOption.IGNORE_CASE),
            Regex(""""(?:browser_native_hd_url|playable_url_quality_hd|playable_url|hd_src|sd_src)"\s*:\s*"(https?://[^"]+)"""", RegexOption.IGNORE_CASE)
        )
        for (pat in streamPatterns) {
            pat.findAll(unescapedHtml).forEach { m ->
                val raw = if (m.groupValues.size > 1 && m.groupValues[1].isNotBlank()) m.groupValues[1] else m.value
                val s = raw.trim()
                if (s.startsWith("http", true) &&
                    !s.contains("googlevideo.com") &&
                    !s.contains("/rsrc.php/") &&
                    !s.endsWith(".jpg", true) &&
                    !s.endsWith(".png", true) &&
                    s !in sniffedStreams
                ) {
                    sniffedStreams.add(s)
                }
            }
        }

        // Extract navigable links from the page
        val baseUri = runCatching { URI(finalUrl) }.getOrNull()
        val links = mutableListOf<WebPageLink>()
        Regex("""<a[^>]+href=["']([^"'#]+)["'][^>]*>([^<]{3,90})</a>""", RegexOption.IGNORE_CASE)
            .findAll(html)
            .forEach { m ->
                val rawHref = m.groupValues[1].replace("&amp;", "&").trim()
                val linkText = m.groupValues[2].replace(Regex("\\s+"), " ").trim()
                if (linkText.length >= 3 && !rawHref.startsWith("javascript:", true)) {
                    val resolved = runCatching {
                        baseUri?.resolve(rawHref)?.toString() ?: rawHref
                    }.getOrDefault(rawHref)
                    if (resolved.startsWith("http", true) && links.none { it.url == resolved }) {
                        val isMedia = resolved.contains("/watch") ||
                            resolved.contains("/reel/") ||
                            resolved.contains("/videos/") ||
                            resolved.contains("/shorts/") ||
                            resolved.endsWith(".mp4")
                        links.add(WebPageLink(title = linkText, url = resolved, isMediaLink = isMedia))
                    }
                }
            }

        LoadedWebPage(
            url = finalUrl,
            domain = domain,
            title = decodeBasicEntities(title),
            description = decodeBasicEntities(desc),
            heroImageUrl = ogImage?.replace("&amp;", "&"),
            textSnippets = paragraphs.map { decodeBasicEntities(it) },
            links = links.sortedByDescending { it.isMediaLink }.take(12),
            sniffedStreamUrls = sniffedStreams
        )
    }.getOrNull()
}

private fun decodeBasicEntities(input: String): String {
    return input
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .trim()
}

