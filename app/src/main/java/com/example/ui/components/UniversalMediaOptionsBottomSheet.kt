package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.model.MediaFormatOption
import com.example.data.model.MediaMetadata
import com.example.data.model.MediaType
import com.example.engine.downloader.MediaMuxerHelper
import com.example.util.FormatUtils

/**
 * Unified Media Options Bottom Sheet content shared across QuickShareActivity and main UI.
 * Displays 3 clean sections (Video, Audio, Images) strictly from actual extracted media,
 * supporting carousel multi-photo selection, cover vs original vs video-frame distinction,
 * and compact non-overlapping typography.
 */
@Composable
fun UniversalMediaOptionsContent(
    metadata: MediaMetadata,
    onDownloadSingle: (MediaFormatOption) -> Unit,
    onDownloadBatchImages: (List<MediaFormatOption>) -> Unit,
    onOpenFullApp: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val videoFormats = remember(metadata) { metadata.formats.filter { it.mediaType == MediaType.VIDEO } }
    val audioFormats = remember(metadata) { metadata.formats.filter { it.mediaType == MediaType.AUDIO } }
    val imageFormats = remember(metadata) {
        val baseImages = metadata.formats.filter { it.mediaType == MediaType.IMAGE }.toMutableList()
        // If thumbnailUrl exists and isn't already in imageFormats (and NOT a VIDEO_NOT_RESOLVED reel), offer it clearly as Cover Thumbnail
        val thumb = metadata.thumbnailUrl
        if (!thumb.isNullOrBlank() && thumb.startsWith("http", true) &&
            metadata.extractionStatus != com.example.data.model.ExtractionStatus.VIDEO_NOT_RESOLVED &&
            baseImages.none { it.streamUrl == thumb }
        ) {
            baseImages.add(
                MediaFormatOption(
                    formatId = "universal_cover_thumb",
                    mediaType = MediaType.IMAGE,
                    label = "صورة الغلاف (Cover Thumbnail JPG)",
                    resolutionOrQuality = "Cover JPG",
                    containerFormat = "jpg",
                    estimatedSizeBytes = 450_000L,
                    streamUrl = thumb,
                    hasAudio = false,
                    hasVideo = false,
                    isCoverOnly = true
                )
            )
        }
        // If a video stream exists, also offer extracting a still frame from the video
        val firstVid = videoFormats.firstOrNull()
        if (firstVid != null && !firstVid.streamUrl.contains(".m3u8", true) &&
            !firstVid.streamUrl.contains("savetube.vip", true)
        ) {
            baseImages.add(
                MediaFormatOption(
                    formatId = "universal_video_frame",
                    mediaType = MediaType.IMAGE,
                    label = "استخراج إطار ثابت من الفيديو (JPG)",
                    resolutionOrQuality = "Video Frame",
                    containerFormat = "jpg",
                    estimatedSizeBytes = 350_000L,
                    streamUrl = "${MediaMuxerHelper.FRAME_EXTRACT_PREFIX}${firstVid.streamUrl}",
                    hasAudio = false,
                    hasVideo = false
                )
            )
        }
        baseImages
    }

    var activeTab by remember(metadata) {
        mutableStateOf(
            when {
                videoFormats.isEmpty() && imageFormats.isNotEmpty() -> 3 // الصور
                videoFormats.isEmpty() && audioFormats.isNotEmpty() -> 2 // الصوتيات
                else -> 0 // الكل
            }
        )
    }

    var selectedFormat by remember(metadata) {
        mutableStateOf(
            videoFormats.firstOrNull()
                ?: imageFormats.firstOrNull()
                ?: audioFormats.firstOrNull()
        )
    }

    val multiImageSelection = remember(metadata) {
        mutableStateMapOf<String, Boolean>().apply {
            imageFormats.filter { !it.formatId.startsWith("universal_") }.forEach { put(it.formatId, true) }
        }
    }
    val hasMultipleOriginalPhotos = imageFormats.count { !it.formatId.startsWith("universal_") } > 1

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
                if (onOpenFullApp != null) {
                    TextButton(
                        onClick = onOpenFullApp,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.nav_home),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp)
                        )
                    }
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "Close", modifier = Modifier.size(16.dp))
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        // Preview Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!metadata.thumbnailUrl.isNullOrBlank()) {
                AsyncImage(
                    model = metadata.thumbnailUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(58.dp, 42.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
                Spacer(modifier = Modifier.width(8.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = metadata.title,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp, lineHeight = 15.sp),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = buildString {
                        append(metadata.author)
                        if (metadata.durationSeconds > 0) {
                            append(" • ")
                            append(FormatUtils.formatDuration(metadata.durationSeconds))
                        }
                    },
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        if (metadata.extractionStatus == com.example.data.model.ExtractionStatus.VIDEO_NOT_RESOLVED ||
            metadata.extractionStatus == com.example.data.model.ExtractionStatus.PARTIAL_SUCCESS
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = metadata.statusMessage ?: "تعذر استخراج مسار الفيديو الحقيقي من هذا الرابط.",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                        color = MaterialTheme.colorScheme.error
                    )
                    metadata.coverFormat?.let { coverFmt ->
                        OutlinedButton(
                            onClick = { onDownloadSingle(coverFmt) },
                            modifier = Modifier.fillMaxWidth().height(34.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp)
                        ) {
                            Text("تنزيل صورة الغلاف فقط (Cover JPG)", fontSize = 11.sp, maxLines = 1)
                        }
                    }
                }
            }
        }
        HorizontalDivider()
        Spacer(modifier = Modifier.height(6.dp))

        // 4 Fixed Category Tabs: All / Videos / Audio / Images
        val tabDefs = listOf(
            Triple(0, "${stringResource(R.string.tab_all)} (${videoFormats.size + audioFormats.size + imageFormats.size})", true),
            Triple(1, "${stringResource(R.string.filter_video)} (${videoFormats.size})", videoFormats.isNotEmpty()),
            Triple(2, "${stringResource(R.string.filter_audio)} (${audioFormats.size})", audioFormats.isNotEmpty()),
            Triple(3, "${stringResource(R.string.filter_image)} (${imageFormats.size})", imageFormats.isNotEmpty())
        )
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(tabDefs) { (tabIdx, tabLabel, enabled) ->
                FilterChip(
                    selected = activeTab == tabIdx,
                    onClick = { activeTab = tabIdx },
                    enabled = enabled,
                    modifier = Modifier.height(28.dp),
                    label = {
                        Text(
                            text = tabLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                )
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 300.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            // Section 1: Video
            if ((activeTab == 0 || activeTab == 1) && videoFormats.isNotEmpty()) {
                item {
                    SectionLabel(title = stringResource(R.string.type_video))
                }
                items(videoFormats, key = { it.formatId }) { fmt ->
                    UniversalFormatRow(
                        format = fmt,
                        selected = selectedFormat?.formatId == fmt.formatId,
                        onSelect = { selectedFormat = fmt }
                    )
                }
            }

            // Section 2: Audio
            if ((activeTab == 0 || activeTab == 2) && audioFormats.isNotEmpty()) {
                item {
                    SectionLabel(title = stringResource(R.string.type_audio))
                }
                items(audioFormats, key = { it.formatId }) { fmt ->
                    UniversalFormatRow(
                        format = fmt,
                        selected = selectedFormat?.formatId == fmt.formatId,
                        onSelect = { selectedFormat = fmt }
                    )
                }
            }

            // Section 3: Images (with Carousel multi-select & preview when >1 photo)
            if ((activeTab == 0 || activeTab == 3) && imageFormats.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SectionLabel(title = stringResource(R.string.filter_image))
                        if (hasMultipleOriginalPhotos) {
                            val selectedImgs = imageFormats.filter { multiImageSelection[it.formatId] == true }
                            OutlinedButton(
                                onClick = { onDownloadBatchImages(selectedImgs) },
                                enabled = selectedImgs.isNotEmpty(),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.height(26.dp),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(12.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "تنزيل المحدد (${selectedImgs.size})",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp)
                                )
                            }
                        }
                    }
                }
                items(imageFormats, key = { it.formatId }) { fmt ->
                    if (hasMultipleOriginalPhotos && !fmt.formatId.startsWith("universal_")) {
                        val isChecked = multiImageSelection[fmt.formatId] == true
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    multiImageSelection[fmt.formatId] = !isChecked
                                    selectedFormat = fmt
                                },
                            color = if (selectedFormat?.formatId == fmt.formatId) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                            } else Color.Transparent
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 4.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = isChecked,
                                    onCheckedChange = { multiImageSelection[fmt.formatId] = it },
                                    modifier = Modifier.size(30.dp)
                                )
                                AsyncImage(
                                    model = fmt.streamUrl,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(RoundedCornerShape(5.dp))
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = fmt.label,
                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = FormatUtils.formatBytes(fmt.estimatedSizeBytes),
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else {
                        UniversalFormatRow(
                            format = fmt,
                            selected = selectedFormat?.formatId == fmt.formatId,
                            onSelect = { selectedFormat = fmt }
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        val checkedImages = imageFormats.filter { multiImageSelection[it.formatId] == true }
        val shouldBatchImages = hasMultipleOriginalPhotos &&
            checkedImages.size > 1 &&
            (activeTab == 3 || selectedFormat?.mediaType == MediaType.IMAGE)

        Button(
            onClick = {
                if (shouldBatchImages) {
                    onDownloadBatchImages(checkedImages)
                } else {
                    selectedFormat?.let(onDownloadSingle)
                }
            },
            enabled = shouldBatchImages || selectedFormat != null,
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 14.dp)
        ) {
            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = if (shouldBatchImages) {
                    "بدء تنزيل الكل (${checkedImages.size})"
                } else {
                    stringResource(R.string.btn_start_download)
                },
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun SectionLabel(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
    )
}

@Composable
private fun UniversalFormatRow(
    format: MediaFormatOption,
    selected: Boolean,
    onSelect: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onSelect),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f) else Color.Transparent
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
                modifier = Modifier.size(30.dp)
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
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.2.sp),
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = FormatUtils.formatBytes(format.estimatedSizeBytes),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.8.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}
