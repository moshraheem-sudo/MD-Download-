package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircleFilled
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class SupportedPlatformItem(
    val id: String,
    val label: String,
    val url: String,
    val brandColor: Color,
    val fallbackIcon: ImageVector
)

fun defaultSupportedPlatforms(): List<SupportedPlatformItem> = listOf(
    SupportedPlatformItem("youtube", "YouTube", "https://m.youtube.com", Color(0xFFFF0000), Icons.Default.PlayArrow),
    SupportedPlatformItem("facebook", "Facebook", "https://m.facebook.com", Color(0xFF1877F2), Icons.Default.Public),
    SupportedPlatformItem("instagram", "Instagram", "https://www.instagram.com", Color(0xFFE1306C), Icons.Default.CameraAlt),
    SupportedPlatformItem("tiktok", "TikTok", "https://www.tiktok.com", Color(0xFF00D2E6), Icons.Default.MusicNote),
    SupportedPlatformItem("x", "X", "https://x.com", Color(0xFF1DA1F2), Icons.Default.Tag),
    SupportedPlatformItem("dailymotion", "Dailymotion", "https://www.dailymotion.com", Color(0xFF00AAFF), Icons.Default.PlayCircleFilled),
    SupportedPlatformItem("okru", "OK.ru", "https://ok.ru", Color(0xFFEE8208), Icons.Default.Share),
    SupportedPlatformItem("pinterest", "Pinterest", "https://www.pinterest.com", Color(0xFFE60023), Icons.Default.PushPin),
    SupportedPlatformItem("reddit", "Reddit", "https://www.reddit.com", Color(0xFFFF4500), Icons.Default.Forum),
    SupportedPlatformItem("vimeo", "Vimeo", "https://vimeo.com", Color(0xFF1AB7EA), Icons.Default.Videocam),
    SupportedPlatformItem("vk", "VK", "https://vk.com", Color(0xFF0077FF), Icons.Default.AlternateEmail),
    SupportedPlatformItem("soundcloud", "SoundCloud", "https://soundcloud.com", Color(0xFFFF5500), Icons.Default.GraphicEq),
    SupportedPlatformItem("rumble", "Rumble", "https://rumble.com", Color(0xFF85C742), Icons.Default.SmartDisplay),
    SupportedPlatformItem("bilibili", "Bilibili", "https://www.bilibili.com", Color(0xFF00A1D6), Icons.Default.Tv),
    SupportedPlatformItem("tumblr", "Tumblr", "https://www.tumblr.com", Color(0xFF4C6EF5), Icons.Default.Movie),
    SupportedPlatformItem("snapchat", "Snapchat", "https://www.snapchat.com", Color(0xFFF59E0B), Icons.Default.CameraAlt),
    SupportedPlatformItem("archive", "Archive.org", "https://archive.org", Color(0xFF9CA3AF), Icons.Default.CloudDownload),
    SupportedPlatformItem("wikimedia", "Wikimedia", "https://commons.wikimedia.org", Color(0xFF339966), Icons.Default.PhotoLibrary),
    SupportedPlatformItem("torrent", "Torrent/Magnet", "", Color(0xFF10B981), Icons.Default.FolderZip),
    SupportedPlatformItem("direct", "Direct Links", "", Color(0xFF8B5CF6), Icons.Default.Link)
)

@Composable
fun SupportedPlatformsCard(
    onOpenUrl: (String) -> Unit,
    onOpenTorrent: () -> Unit,
    modifier: Modifier = Modifier
) {
    var platformsExpanded by remember { mutableStateOf(true) }
    val allPlatforms = remember { defaultSupportedPlatforms() }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("supported_platforms_row"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.38f)
        )
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { platformsExpanded = !platformsExpanded }
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .testTag("supported_platforms_toggle"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Language,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "المواقع والمنصات المدعومة (${allPlatforms.size})",
                        style = MaterialTheme.typography.titleSmall.copy(fontSize = 13.sp),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                Icon(
                    imageVector = if (platformsExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = if (platformsExpanded) "طي" else "توسيع",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }

            AnimatedVisibility(visible = platformsExpanded) {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, end = 10.dp, bottom = 12.dp)
                ) {
                    val columns = if (maxWidth >= 320.dp) 4 else 3
                    val rows = allPlatforms.chunked(columns)

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        rows.forEach { rowItems ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                rowItems.forEach { item ->
                                    PlatformGridTile(
                                        item = item,
                                        onClick = {
                                            when {
                                                item.id == "torrent" -> onOpenTorrent()
                                                item.url.isNotBlank() -> onOpenUrl(item.url)
                                            }
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                repeat(columns - rowItems.size) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlatformGridTile(
    item: SupportedPlatformItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .height(74.dp)
            .clickable(onClick = onClick)
            .testTag("platform_tile_${item.id}"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
        border = BorderStroke(1.dp, item.brandColor.copy(alpha = 0.35f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            PlatformBrandLogo(item = item)
            Spacer(modifier = Modifier.height(5.dp))
            Text(
                text = item.label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 9.5.sp,
                    lineHeight = 12.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun PlatformBrandLogo(item: SupportedPlatformItem) {
    // Crisp 28.dp unified local brand-styled badge/vector
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(item.brandColor.copy(alpha = 0.18f)),
        contentAlignment = Alignment.Center
    ) {
        when (item.id) {
            "youtube" -> {
                Canvas(modifier = Modifier.size(20.dp)) {
                    drawRoundRect(
                        color = Color(0xFFFF0000),
                        cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                    )
                    val path = Path().apply {
                        moveTo(size.width * 0.40f, size.height * 0.28f)
                        lineTo(size.width * 0.72f, size.height * 0.50f)
                        lineTo(size.width * 0.40f, size.height * 0.72f)
                        close()
                    }
                    drawPath(path, Color.White)
                }
            }
            "facebook" -> {
                Box(
                    modifier = Modifier.size(20.dp).clip(CircleShape).background(Color(0xFF1877F2)),
                    contentAlignment = Alignment.Center
                ) {
                    Text("f", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, lineHeight = 14.sp)
                }
            }
            "instagram" -> {
                Canvas(modifier = Modifier.size(18.dp)) {
                    drawRoundRect(
                        color = Color(0xFFE1306C),
                        cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx()),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx())
                    )
                    drawCircle(
                        color = Color(0xFFE1306C),
                        radius = size.minDimension * 0.22f,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.8.dp.toPx())
                    )
                    drawCircle(
                        color = Color(0xFFE1306C),
                        radius = 1.4.dp.toPx(),
                        center = Offset(size.width * 0.76f, size.height * 0.24f)
                    )
                }
            }
            "x" -> {
                Text("𝕏", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
            }
            "tiktok" -> {
                Icon(Icons.Default.MusicNote, contentDescription = null, tint = Color(0xFF00D2E6), modifier = Modifier.size(18.dp))
            }
            "vk" -> {
                Box(
                    modifier = Modifier.size(20.dp).clip(RoundedCornerShape(5.dp)).background(Color(0xFF0077FF)),
                    contentAlignment = Alignment.Center
                ) {
                    Text("VK", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 9.sp)
                }
            }
            "okru" -> {
                Box(
                    modifier = Modifier.size(20.dp).clip(CircleShape).background(Color(0xFFEE8208)),
                    contentAlignment = Alignment.Center
                ) {
                    Text("OK", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 9.sp)
                }
            }
            else -> {
                Icon(
                    imageVector = item.fallbackIcon,
                    contentDescription = item.label,
                    tint = item.brandColor,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
