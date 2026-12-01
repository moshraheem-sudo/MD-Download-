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
import com.example.engine.extractor.MediaExtractor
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
                                status = DownloadStatus.QUEUED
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
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!sharedText.isNullOrBlank()) {
                return MediaExtractor.sanitizeAndExtractUrl(sharedText)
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
    onOpenFullApp: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()

    var isLoading by remember(sharedUrl) { mutableStateOf(true) }
    var errorMsg by remember(sharedUrl) { mutableStateOf<String?>(null) }
    var metadata by remember(sharedUrl) { mutableStateOf<MediaMetadata?>(null) }
    var selectedFormat by remember(sharedUrl) { mutableStateOf<MediaFormatOption?>(null) }

    LaunchedEffect(sharedUrl) {
        isLoading = true
        errorMsg = null
        metadata = null
        val res = MediaExtractor.extract(sharedUrl)
        isLoading = false
        res.onSuccess { meta ->
            metadata = meta
            selectedFormat = meta.formats.firstOrNull { it.mediaType == MediaType.VIDEO }
                ?: meta.formats.firstOrNull()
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
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp)
                    .padding(bottom = 18.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            onClick = { onOpenFullApp(sharedUrl) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.nav_home),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp)
                            )
                        }
                        IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "Close", modifier = Modifier.size(16.dp))
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                when {
                    isLoading -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 28.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.5.dp)
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = stringResource(R.string.analyzing_media),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }

                    errorMsg != null -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = errorMsg.orEmpty(),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Button(onClick = { onOpenFullApp(sharedUrl) }) {
                                Text(stringResource(R.string.btn_open_in_browser))
                            }
                        }
                    }

                    metadata != null -> {
                        val meta = metadata!!
                        // Preview row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (!meta.thumbnailUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = meta.thumbnailUrl,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(60.dp, 44.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = meta.title,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontSize = 11.5.sp,
                                        lineHeight = 15.sp
                                    ),
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = buildString {
                                        append(meta.author)
                                        if (meta.durationSeconds > 0) {
                                            append(" • ")
                                            append(FormatUtils.formatDuration(meta.durationSeconds))
                                        }
                                    },
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        HorizontalDivider()
                        Spacer(modifier = Modifier.height(8.dp))

                        val audioFormats = meta.formats.filter { it.mediaType == MediaType.AUDIO }
                        val photoFormats = meta.formats.filter { it.mediaType == MediaType.IMAGE }
                        val videoFormats = meta.formats.filter { it.mediaType == MediaType.VIDEO }

                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 310.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (photoFormats.isNotEmpty()) {
                                item {
                                    Text(
                                        text = stringResource(R.string.filter_image),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(vertical = 4.dp)
                                    )
                                }
                                items(photoFormats) { fmt ->
                                    QuickShareFormatRow(
                                        format = fmt,
                                        selected = selectedFormat?.formatId == fmt.formatId,
                                        onSelect = { selectedFormat = fmt }
                                    )
                                }
                            }
                            if (audioFormats.isNotEmpty()) {
                                item {
                                    Text(
                                        text = stringResource(R.string.type_audio),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(vertical = 4.dp)
                                    )
                                }
                                items(audioFormats) { fmt ->
                                    QuickShareFormatRow(
                                        format = fmt,
                                        selected = selectedFormat?.formatId == fmt.formatId,
                                        onSelect = { selectedFormat = fmt }
                                    )
                                }
                            }
                            if (videoFormats.isNotEmpty()) {
                                item {
                                    Text(
                                        text = stringResource(R.string.type_video),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 6.dp, bottom = 4.dp)
                                    )
                                }
                                items(videoFormats) { fmt ->
                                    QuickShareFormatRow(
                                        format = fmt,
                                        selected = selectedFormat?.formatId == fmt.formatId,
                                        onSelect = { selectedFormat = fmt }
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        Button(
                            onClick = {
                                val fmt = selectedFormat ?: return@Button
                                scope.launch {
                                    onStartDownload(meta, fmt)
                                }
                            },
                            enabled = selectedFormat != null,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 16.dp)
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.btn_start_download),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickShareFormatRow(
    format: MediaFormatOption,
    selected: Boolean,
    onSelect: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onSelect),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else Color.Transparent
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RadioButton(
                selected = selected,
                onClick = onSelect,
                modifier = Modifier.size(32.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                imageVector = when (format.mediaType) {
                    MediaType.AUDIO -> Icons.Default.Audiotrack
                    MediaType.IMAGE -> Icons.Default.Image
                    MediaType.VIDEO -> Icons.Default.Videocam
                },
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = format.label,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp),
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = FormatUtils.formatBytes(format.estimatedSizeBytes),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}
