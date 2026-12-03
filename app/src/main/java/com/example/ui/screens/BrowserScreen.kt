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

    LaunchedEffect(Unit) {
        BrowserSessionManager.init(context)
    }

    val currentUrl by viewModel.browserUrl.collectAsState()
    val detectedMediaList by viewModel.detectedMediaList.collectAsState()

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

        if (recordHistory && activeTargetUrl.isNotBlank() && activeTargetUrl != resolvedUrl) {
            backStack.add(activeTargetUrl)
            forwardStack.clear()
        }

        urlInputText = resolvedUrl
        activeTargetUrl = resolvedUrl
        drmBlockedOnPage = false
        viewModel.setBrowserUrl(resolvedUrl)
        webViewRef?.let { wv ->
            if (wv.url != resolvedUrl) {
                wv.loadUrl(resolvedUrl)
            }
        }

        scope.launch {
            isPageLoading = true

            // 1. Fetch and parse real webpage HTML if it's a web URL
            val pageData = fetchAndParseRealWebPage(resolvedUrl)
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

    val badgeCount = when {
        extractedMeta != null -> extractedMeta!!.formats.count { !it.isCoverOnly }.coerceAtLeast(1)
        loadedPage?.sniffedStreamUrls?.isNotEmpty() == true -> loadedPage!!.sniffedStreamUrls.size
        detectedMediaList.isNotEmpty() -> detectedMediaList.size
        else -> 0
    }

    val hasValidMedia = remember(extractedMeta, loadedPage, detectedMediaList) {
        (extractedMeta?.formats?.any { !it.isCoverOnly } == true) ||
            (loadedPage?.sniffedStreamUrls?.isNotEmpty() == true) ||
            detectedMediaList.isNotEmpty()
    }

    val infiniteTransition = rememberInfiniteTransition(label = "fab_pulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.10f,
        animationSpec = infiniteRepeatable(
            animation = tween(800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_scale"
    )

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

                        IconButton(
                            onClick = {
                                focusManager.clearFocus()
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
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xFFFFB300),
                        modifier = Modifier.clickable {
                            showDownloadSheet = true
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Download,
                                contentDescription = null,
                                tint = Color.Black,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.browser_download_btn),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.ExtraBold),
                                color = Color.Black
                            )
                        }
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
                                        isPageLoading = true
                                        urlInputText = startedUrl
                                        activeTargetUrl = startedUrl
                                    },
                                    onPageFinished = { finishedUrl, pageTitle, loggedInNow ->
                                        isPageLoading = false
                                        sessionRefreshTick++
                                        if (pageTitle.isNotBlank()) activeTitle = pageTitle
                                        urlInputText = finishedUrl
                                        activeTargetUrl = finishedUrl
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
                                    onCandidateCaptured = {
                                        viewModel.syncDetectedMediaFromStore(activeTargetUrl)
                                    },
                                    onDrmDetected = {
                                        drmBlockedOnPage = true
                                    }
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

        // 4. SnapTube Floating Action Download Button (FAB)
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 20.dp, bottom = 24.dp)
        ) {
            FloatingActionButton(
                onClick = {
                    if (hasValidMedia) {
                        showDownloadSheet = true
                    } else {
                        webViewRef?.let { BrowserWebViewEngine.injectMediaDetector(it) }
                        Toast.makeText(
                            context,
                            if (drmBlockedOnPage) "المحتوى محمي بـ DRM ولا يمكن تنزيله" else "جاري إعادة فحص الوسائط في الصفحة...",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                },
                containerColor = if (hasValidMedia) Color(0xFFFFB300) else MaterialTheme.colorScheme.surfaceVariant,
                contentColor = if (hasValidMedia) Color.Black else MaterialTheme.colorScheme.onSurfaceVariant,
                shape = CircleShape,
                modifier = Modifier
                    .size(62.dp)
                    .scale(if (hasValidMedia) pulseScale else 1f)
                    .testTag("snaptube_download_fab")
            ) {
                BadgedBox(
                    badge = {
                        Badge(
                            containerColor = Color(0xFFD32F2F),
                            contentColor = Color.White
                        ) {
                            Text(
                                text = badgeCount.toString(),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold)
                            )
                        }
                    }
                ) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = stringResource(R.string.browser_download_btn),
                        modifier = Modifier.size(30.dp)
                    )
                }
            }
        }
    }

    // 5. SnapTube Media Download Bottom Sheet
    if (showDownloadSheet) {
        val targetUrlForExtraction = activeTargetUrl.ifBlank { urlInputText }
        var isExtractingSheet by remember(targetUrlForExtraction) { mutableStateOf(extractedMeta == null) }
        var sheetMeta by remember(targetUrlForExtraction, extractedMeta) { mutableStateOf(extractedMeta) }

        LaunchedEffect(targetUrlForExtraction) {
            if (sheetMeta == null && targetUrlForExtraction.startsWith("http", true)) {
                isExtractingSheet = true
                val browserSnap = BrowserMediaSnifferStore.toMediaMetadata(
                    pageUrl = targetUrlForExtraction,
                    fallbackTitle = activeTitle
                )
                sheetMeta = browserSnap ?: MediaExtractor.extract(targetUrlForExtraction).getOrNull()
                isExtractingSheet = false
            } else {
                isExtractingSheet = false
            }
        }

        ModalBottomSheet(
            onDismissRequest = { showDownloadSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface,
            tonalElevation = 8.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp)
                    .testTag("snaptube_bottom_sheet")
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFFFB300)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = null,
                            tint = Color.Black,
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = sheetMeta?.title?.ifBlank { activeTitle } ?: activeTitle.ifBlank { stringResource(R.string.browser_download_dialog_title) },
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = targetUrlForExtraction,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (isExtractingSheet) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            color = Color(0xFFFFB300),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                    }

                    IconButton(onClick = { showDownloadSheet = false }) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }

                // Media summary counts + Re-detect button
                val vCount = sheetMeta?.formats?.count { it.mediaType == MediaType.VIDEO } ?: detectedMediaList.count { it.mimeType.startsWith("video") }
                val aCount = sheetMeta?.formats?.count { it.mediaType == MediaType.AUDIO } ?: detectedMediaList.count { it.mimeType.startsWith("audio") }
                val iCount = sheetMeta?.formats?.count { it.mediaType == MediaType.IMAGE && !it.isCoverOnly } ?: detectedMediaList.count { it.mimeType.startsWith("image") }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "فيديو: $vCount  •  صوت: $aCount  •  صور: $iCount",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = {
                            webViewRef?.let { BrowserWebViewEngine.injectMediaDetector(it) }
                            scope.launch {
                                isExtractingSheet = true
                                val res = MediaExtractor.extract(targetUrlForExtraction)
                                sheetMeta = res.getOrNull() ?: BrowserMediaSnifferStore.toMediaMetadata(
                                    pageUrl = targetUrlForExtraction,
                                    fallbackTitle = activeTitle
                                )
                                isExtractingSheet = false
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("إعادة اكتشاف الوسائط", style = MaterialTheme.typography.labelSmall)
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Organized Quality Selection (1080p, 720p, 480p, 360p, 240p, 120p + Audio MP3/M4A)
                var selectedMediaTab by remember { mutableIntStateOf(0) } // 0: Video MP4, 1: Audio MP3/M4A
                var selectedQualityCode by remember { mutableStateOf("720p") }

                // Video / Audio Segmented Switcher
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        onClick = {
                            selectedMediaTab = 0
                            if (selectedQualityCode.contains("kbps")) {
                                selectedQualityCode = "720p"
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("opt_video_hd"),
                        shape = RoundedCornerShape(8.dp),
                        color = if (selectedMediaTab == 0) MaterialTheme.colorScheme.primary else Color.Transparent
                    ) {
                        Row(
                            modifier = Modifier.padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Videocam,
                                contentDescription = null,
                                tint = if (selectedMediaTab == 0) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.type_video),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = if (selectedMediaTab == 0) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Surface(
                        onClick = {
                            selectedMediaTab = 1
                            selectedQualityCode = "320kbps"
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("opt_audio_mp3"),
                        shape = RoundedCornerShape(8.dp),
                        color = if (selectedMediaTab == 1) MaterialTheme.colorScheme.primary else Color.Transparent
                    ) {
                        Row(
                            modifier = Modifier.padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Audiotrack,
                                contentDescription = null,
                                tint = if (selectedMediaTab == 1) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.type_audio),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = if (selectedMediaTab == 1) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = stringResource(R.string.select_quality),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.primary
                )

                Spacer(modifier = Modifier.height(8.dp))

                // Build quality items (1080p, 720p, 480p, 360p, 240p, 120p for Video; 320kbps MP3, 128kbps M4A for Audio)
                data class BrowserQualityChip(
                    val code: String,
                    val badge: String,
                    val subtitle: String,
                    val tagName: String
                )

                val videoQualities = listOf(
                    BrowserQualityChip("1080p", "FHD", "Full HD MP4 • ~42 MB", "opt_video_1080p"),
                    BrowserQualityChip("720p", "HD", "High HD MP4 • ~22 MB", "opt_video_720p"),
                    BrowserQualityChip("480p", "SD", "Standard MP4 • ~12 MB", "opt_video_sd"),
                    BrowserQualityChip("360p", "MED", "Medium MP4 • ~8 MB", "opt_video_360p"),
                    BrowserQualityChip("240p", "LOW", "Fast MP4 • ~5 MB", "opt_video_240p"),
                    BrowserQualityChip("120p", "ECO", "Data Saver MP4 • ~2.5 MB", "opt_video_120p")
                )

                val audioQualities = listOf(
                    BrowserQualityChip("320kbps", "MP3", "HQ Audio • ~5 MB", "opt_audio_320"),
                    BrowserQualityChip("128kbps", "M4A", "Fast Audio • ~3 MB", "opt_audio_128")
                )

                val activeQualities = if (selectedMediaTab == 0) videoQualities else audioQualities

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    activeQualities.chunked(2).forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            rowItems.forEach { qItem ->
                                val isSelected = selectedQualityCode == qItem.code
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                                    },
                                    border = BorderStroke(
                                        width = if (isSelected) 1.5.dp else 1.dp,
                                        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { selectedQualityCode = qItem.code }
                                        .testTag(qItem.tagName)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            RadioButton(
                                                selected = isSelected,
                                                onClick = { selectedQualityCode = qItem.code },
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = qItem.code,
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 12.sp
                                                ),
                                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = if (qItem.badge.isNotBlank()) "${qItem.subtitle} • ${qItem.badge}" else qItem.subtitle,
                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                            if (rowItems.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Multiple Download Methods Selector (اختيار طريقة التحميل)
                var selectedDownloadMethod by remember { mutableIntStateOf(0) } // 0: Direct CDN, 1: Smart Multi-Source, 2: Sniffer Stream
                val methodLabels = listOf(
                    "1. مباشر سريع (CDN)",
                    "2. استخراج ذكي شامل",
                    "3. التقاط البث الفوري"
                )

                Text(
                    text = "طريقة التحميل (Download Method):",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    methodLabels.forEachIndexed { idx, label ->
                        val isMethodSelected = selectedDownloadMethod == idx
                        Surface(
                            onClick = { selectedDownloadMethod = idx },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(8.dp),
                            color = if (isMethodSelected) Color(0xFFFFB300).copy(alpha = 0.22f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                            border = BorderStroke(
                                width = if (isMethodSelected) 1.5.dp else 1.dp,
                                color = if (isMethodSelected) Color(0xFFFFB300) else MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
                            )
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = if (isMethodSelected) FontWeight.Bold else FontWeight.Medium,
                                    fontSize = 10.sp
                                ),
                                color = if (isMethodSelected) Color(0xFFFFB300) else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Button(
                    onClick = {
                        val isAudio = selectedMediaTab == 1
                        val resolvedTitle = sheetMeta?.title?.ifBlank { activeTitle } ?: activeTitle.ifBlank { "Media Download" }
                        val formats = sheetMeta?.formats.orEmpty()
                        val digits = Regex("(\\d{3,4})").find(selectedQualityCode)?.groupValues?.get(1) ?: "720"
                        val sniffedDirect = loadedPage?.sniffedStreamUrls?.firstOrNull()
                            ?: detectedMediaList.firstOrNull { it.pageUrl == targetUrlForExtraction }?.streamUrl
                            ?: detectedMediaList.firstOrNull()?.streamUrl

                        if (selectedDownloadMethod == 2 && !sniffedDirect.isNullOrBlank()) {
                            // Method 3: Instant Sniffed Stream Capture
                            viewModel.queueDirectDownload(
                                title = resolvedTitle,
                                sourceUrl = targetUrlForExtraction,
                                streamUrl = sniffedDirect,
                                mediaType = if (isAudio) MediaType.AUDIO else MediaType.VIDEO,
                                quality = selectedQualityCode,
                                containerFormat = if (isAudio) "mp3" else "mp4",
                                thumbnailUrl = sheetMeta?.thumbnailUrl ?: loadedPage?.heroImageUrl,
                                estimatedSizeBytes = if (isAudio) 4_500_000L else 20_000_000L
                            )
                        } else if (selectedDownloadMethod == 0 && formats.isNotEmpty()) {
                            // Method 1: Direct Format Stream (prefer non-cloud direct CDN if available)
                            val matchingFormats = if (isAudio) {
                                formats.filter { it.mediaType == MediaType.AUDIO }
                            } else {
                                formats.filter { it.mediaType == MediaType.VIDEO }
                            }
                            val chosenFormat = matchingFormats.firstOrNull {
                                !it.streamUrl.contains("loader.to", true) &&
                                    (it.resolutionOrQuality.contains(digits, ignoreCase = true) ||
                                        it.label.contains(digits, ignoreCase = true))
                            } ?: matchingFormats.firstOrNull { !it.streamUrl.contains("loader.to", true) }
                                ?: matchingFormats.firstOrNull {
                                    it.resolutionOrQuality.contains(digits, ignoreCase = true) ||
                                        it.label.contains(digits, ignoreCase = true)
                                } ?: matchingFormats.firstOrNull() ?: formats.first()

                            val finalStreamUrl = if (chosenFormat.streamUrl.contains("loader.to", true) && !sniffedDirect.isNullOrBlank()) {
                                sniffedDirect
                            } else {
                                chosenFormat.streamUrl
                            }

                            viewModel.queueDirectDownload(
                                title = resolvedTitle,
                                sourceUrl = targetUrlForExtraction,
                                streamUrl = finalStreamUrl,
                                mediaType = if (isAudio) MediaType.AUDIO else chosenFormat.mediaType,
                                quality = chosenFormat.resolutionOrQuality,
                                containerFormat = if (isAudio && chosenFormat.containerFormat == "mp4") "mp3" else chosenFormat.containerFormat,
                                thumbnailUrl = sheetMeta?.thumbnailUrl ?: loadedPage?.heroImageUrl,
                                estimatedSizeBytes = chosenFormat.estimatedSizeBytes
                            )
                        } else {
                            // Method 2 (or fallback): Smart Multi-Source Re-extraction & Download
                            val downloadTarget = targetUrlForExtraction.ifBlank {
                                urlInputText
                            }
                            viewModel.extractAndDownloadFromBrowserWithQuality(
                                pageUrl = downloadTarget,
                                fallbackTitle = resolvedTitle,
                                preferredQuality = selectedQualityCode,
                                isAudio = isAudio
                            )
                        }

                        showDownloadSheet = false
                        Toast.makeText(
                            context,
                            context.getString(R.string.status_downloading) + " ($selectedQualityCode): " + resolvedTitle.take(28),
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("confirm_download_btn"),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFFFB300),
                        contentColor = Color.Black
                    )
                ) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = null,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.btn_start_download) + " ($selectedQualityCode)",
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold)
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))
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
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                        border = BorderStroke(
                            1.dp,
                            if (pState.isLoggedIn) Color(0xFF10B981).copy(alpha = 0.6f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = pState.name,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (pState.isLoggedIn) {
                                        pState.accountHint.ifBlank { stringResource(R.string.browser_session_saved_badge) }
                                    } else {
                                        stringResource(R.string.browser_session_not_logged_in)
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (pState.isLoggedIn) Color(0xFF10B981) else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (pState.isLoggedIn) {
                                    OutlinedButton(
                                        onClick = {
                                            BrowserSessionManager.logoutPlatformSession(context, pState.domain)
                                            sessionRefreshTick++
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text(
                                            text = stringResource(R.string.browser_logout_btn),
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                } else {
                                    Button(
                                        onClick = {
                                            BrowserSessionManager.savePlatformLoginSession(
                                                context = context,
                                                platformOrUrl = pState.loginUrl,
                                                accountIdentifier = "حساب ${pState.name}"
                                            )
                                            sessionRefreshTick++
                                            Toast.makeText(
                                                context,
                                                context.getString(R.string.toast_session_saved),
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        shape = RoundedCornerShape(8.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = Color(0xFFFFB300),
                                            contentColor = Color.Black
                                        )
                                    ) {
                                        Text(
                                            text = "حفظ الدخول",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold)
                                        )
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

