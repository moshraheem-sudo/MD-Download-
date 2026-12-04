package com.example

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.database.AppDatabase
import com.example.data.model.DownloadStatus
import com.example.data.model.MediaDownload
import com.example.data.model.MediaFormatOption
import com.example.data.model.MediaMetadata
import com.example.data.model.MediaType
import com.example.engine.downloader.DownloadEngine
import com.example.engine.downloader.MediaMuxerHelper
import com.example.engine.extractor.multi.MediaSessionManager
import com.example.engine.extractor.MediaExtractor
import com.example.ui.components.UniversalMediaOptionsContent
import com.example.ui.theme.MediaFlowTheme
import com.example.util.BrowserSessionManager
import com.example.util.FeatureFlags
import com.example.util.FormatUtils
import kotlinx.coroutines.launch

/**
 * Translucent Quick-Share Bottom Sheet Activity.
 * Opens directly over external apps (YouTube, Facebook, TikTok, Instagram, OK.ru, X, Dailymotion)
 * when the user taps "Share -> IRQ Download", displaying formats and starting the download immediately
 * without launching the full application UI.
 */
class QuickShareActivity : ComponentActivity() {

    private var sharedUrlState by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        BrowserSessionManager.init(applicationContext)
        FeatureFlags.init(applicationContext)

        sharedUrlState = extractSharedUrl(intent)
        if (sharedUrlState.isBlank()) {
            Toast.makeText(this, getString(R.string.no_url_entered), Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val db = AppDatabase.getInstance(applicationContext)
        val downloadEngine = DownloadEngine(applicationContext, db.downloadDao())

        setContent {
            val isDark = isSystemInDarkTheme()
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MediaFlowTheme(darkTheme = isDark) {
                    QuickShareSheetContent(
                        sharedUrl = sharedUrlState,
                        onStartDownload = { meta, format ->
                            val resolvedStreamUrl = if (!format.audioStreamUrl.isNullOrBlank()) {
                                "${format.streamUrl}${MediaMuxerHelper.MUX_SEPARATOR}${format.audioStreamUrl}"
                            } else {
                                format.streamUrl
                            }
                            val item = MediaDownload(
                                title = meta.title.ifBlank { "Media Download" },
                                sourceUrl = meta.url,
                                downloadUrl = resolvedStreamUrl,
                                mediaType = format.mediaType,
                                quality = format.resolutionOrQuality,
                                containerFormat = format.containerFormat,
                                thumbnailUrl = meta.thumbnailUrl,
                                totalBytes = format.estimatedSizeBytes,
                                downloadedBytes = 0L,
                                progressPercent = 0,
                                status = DownloadStatus.QUEUED,
                                requestHeadersJson = MediaSessionManager.encodeDownloadHeaders(format.requestHeaders),
                                selectedFormatId = format.formatId,
                                extractionEngine = format.extractorName.ifBlank { meta.extractorName },
                                selectedProtocol = format.protocol
                            )
                            val id = db.downloadDao().insert(item)
                            downloadEngine.startDownload(id)
                            Toast.makeText(
                                this@QuickShareActivity,
                                getString(R.string.toast_download_started),
                                Toast.LENGTH_SHORT
                            ).show()
                            finish()
                        },
                        onBatchDownload = { meta, formats ->
                            for (format in formats) {
                                val resolvedStreamUrl = if (!format.audioStreamUrl.isNullOrBlank()) {
                                    "${format.streamUrl}${MediaMuxerHelper.MUX_SEPARATOR}${format.audioStreamUrl}"
                                } else {
                                    format.streamUrl
                                }
                                val item = MediaDownload(
                                    title = "${meta.title.ifBlank { "Media" }}_${format.formatId}",
                                    sourceUrl = meta.url,
                                    downloadUrl = resolvedStreamUrl,
                                    mediaType = format.mediaType,
                                    quality = format.resolutionOrQuality,
                                    containerFormat = format.containerFormat,
                                    thumbnailUrl = meta.thumbnailUrl,
                                    totalBytes = format.estimatedSizeBytes,
                                    downloadedBytes = 0L,
                                    progressPercent = 0,
                                    status = DownloadStatus.QUEUED,
                                    requestHeadersJson = MediaSessionManager.encodeDownloadHeaders(format.requestHeaders),
                                    selectedFormatId = format.formatId,
                                    extractionEngine = format.extractorName.ifBlank { meta.extractorName },
                                    selectedProtocol = format.protocol
                                )
                                val id = db.downloadDao().insert(item)
                                downloadEngine.startDownload(id)
                            }
                            Toast.makeText(
                                this@QuickShareActivity,
                                getString(R.string.toast_download_started),
                                Toast.LENGTH_SHORT
                            ).show()
                            finish()
                        },
                        onOpenFullApp = { url ->
                            val launchIntent = Intent(this@QuickShareActivity, MainActivity::class.java).apply {
                                action = Intent.ACTION_SEND
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, url)
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                            }
                            startActivity(launchIntent)
                            finish()
                        },
                        onDismiss = { finish() }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val nextUrl = extractSharedUrl(intent)
        if (nextUrl.isNotBlank()) {
            sharedUrlState = nextUrl
        }
    }

    private fun extractSharedUrl(intent: Intent?): String {
        if (intent == null) return ""
        if (intent.action == Intent.ACTION_SEND) {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!sharedText.isNullOrBlank()) {
                return MediaExtractor.sanitizeAndExtractUrl(sharedText)
            }
            @Suppress("DEPRECATION")
            val streamUri = intent.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM)
            if (streamUri != null && streamUri.toString().startsWith("http", true)) {
                return streamUri.toString()
            }
        } else if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            val textList = intent.getStringArrayListExtra(Intent.EXTRA_TEXT)
            val firstText = textList?.firstOrNull { it.isNotBlank() }
            if (!firstText.isNullOrBlank()) {
                return MediaExtractor.sanitizeAndExtractUrl(firstText)
            }
            @Suppress("DEPRECATION")
            val uris = intent.getParcelableArrayListExtra<android.net.Uri>(Intent.EXTRA_STREAM)
            val firstHttp = uris?.firstOrNull { it.toString().startsWith("http", true) }
            if (firstHttp != null) {
                return firstHttp.toString()
            }
        }
        return ""
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuickShareSheetContent(
    sharedUrl: String,
    onStartDownload: suspend (MediaMetadata, MediaFormatOption) -> Unit,
    onBatchDownload: suspend (MediaMetadata, List<MediaFormatOption>) -> Unit,
    onOpenFullApp: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()

    var isLoading by remember(sharedUrl) { mutableStateOf(true) }
    var errorMsg by remember(sharedUrl) { mutableStateOf<String?>(null) }
    var metadata by remember(sharedUrl) { mutableStateOf<MediaMetadata?>(null) }

    LaunchedEffect(sharedUrl) {
        isLoading = true
        errorMsg = null
        metadata = null
        val res = MediaExtractor.extract(sharedUrl)
        isLoading = false
        res.onSuccess { meta ->
            metadata = meta
        }.onFailure { err ->
            errorMsg = err.localizedMessage ?: "تعذر استخراج الوسائط من هذا الرابط"
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
    ) {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
        ) {
            when {
                isLoading -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp, horizontal = 16.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = stringResource(R.string.analyzing_media),
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp)
                        )
                    }
                }

                errorMsg != null -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 18.dp, horizontal = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = errorMsg.orEmpty(),
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp),
                            color = MaterialTheme.colorScheme.error
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        val shareContext = androidx.compose.ui.platform.LocalContext.current
                        OutlinedButton(
                            onClick = {
                                val report = com.example.util.ErrorDiagnosticsHelper.formatExtractionBugReport(
                                    url = sharedUrl,
                                    errorMessage = errorMsg.orEmpty()
                                )
                                com.example.util.ErrorDiagnosticsHelper.copyReportToClipboard(
                                    shareContext,
                                    "IRQ Download Share Bug Report",
                                    report
                                )
                            }
                        ) {
                            Text("نسخ تفاصيل الخلل", style = MaterialTheme.typography.labelMedium)
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Button(onClick = { onOpenFullApp(sharedUrl) }) {
                            Text(stringResource(R.string.btn_open_in_browser), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }

                metadata != null -> {
                    val meta = metadata!!
                    UniversalMediaOptionsContent(
                        metadata = meta,
                        onDownloadSingle = { fmt ->
                            scope.launch { onStartDownload(meta, fmt) }
                        },
                        onDownloadBatchImages = { imgs ->
                            scope.launch { onBatchDownload(meta, imgs) }
                        },
                        onOpenFullApp = { onOpenFullApp(sharedUrl) },
                        onDismiss = onDismiss
                    )
                }
            }
        }
    }
}
