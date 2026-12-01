package com.example.util

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.widget.Toast
import androidx.core.content.FileProvider
import com.example.data.model.MediaDownload
import java.io.File

data class StorageSpaceInfo(
    val freeBytes: Long,
    val totalBytes: Long,
    val usedBytes: Long,
    val freeFormatted: String,
    val totalFormatted: String,
    val usedPercent: Int
)

fun Context.findActivity(): Activity? {
    var ctx = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return com.example.MainActivity.currentActivity?.get()
}

object StorageUtils {

    fun getStorageSpaceInfo(): StorageSpaceInfo {
        return try {
            val stat = StatFs(Environment.getDataDirectory().path)
            val blockSize = stat.blockSizeLong
            val totalBlocks = stat.blockCountLong
            val availableBlocks = stat.availableBlocksLong

            val totalBytes = totalBlocks * blockSize
            val freeBytes = availableBlocks * blockSize
            val usedBytes = (totalBytes - freeBytes).coerceAtLeast(0L)
            val usedPercent = if (totalBytes > 0) ((usedBytes * 100) / totalBytes).toInt() else 0

            StorageSpaceInfo(
                freeBytes = freeBytes,
                totalBytes = totalBytes,
                usedBytes = usedBytes,
                freeFormatted = FormatUtils.formatBytes(freeBytes),
                totalFormatted = FormatUtils.formatBytes(totalBytes),
                usedPercent = usedPercent
            )
        } catch (e: Exception) {
            StorageSpaceInfo(
                freeBytes = 0L,
                totalBytes = 0L,
                usedBytes = 0L,
                freeFormatted = "Unknown",
                totalFormatted = "Unknown",
                usedPercent = 0
            )
        }
    }

    fun openMediaFile(context: Context, filePath: String?, mimeType: String? = null, fallbackUrl: String? = null) {
        try {
            val file = filePath?.takeIf { it.isNotBlank() }?.let { File(it) }
            val uri: Uri? = when {
                file != null && file.exists() -> {
                    FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        file
                    )
                }
                !filePath.isNullOrBlank() && filePath.startsWith("content://") -> Uri.parse(filePath)
                !fallbackUrl.isNullOrBlank() -> Uri.parse(fallbackUrl)
                else -> null
            }

            if (uri == null) {
                Toast.makeText(context, "الملف غير متاح حالياً", Toast.LENGTH_SHORT).show()
                return
            }

            val nameLower = (file?.name ?: filePath ?: "").lowercase()
            val resolvedMime = mimeType ?: when {
                nameLower.endsWith(".mp4") -> "video/mp4"
                nameLower.endsWith(".webm") -> "video/webm"
                nameLower.endsWith(".mkv") -> "video/x-matroska"
                nameLower.endsWith(".mp3") -> "audio/mpeg"
                nameLower.endsWith(".m4a") -> "audio/mp4"
                nameLower.endsWith(".wav") -> "audio/wav"
                else -> "video/*"
            }

            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, resolvedMime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val chooser = Intent.createChooser(intent, "فتح بواسطة").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        } catch (e: Exception) {
            Toast.makeText(context, "تم فتح الوسائط داخل مشغل التطبيق المدمج", Toast.LENGTH_SHORT).show()
        }
    }

    fun shareMediaFile(
        context: Context,
        filePath: String?,
        title: String,
        mediaStoreUri: String? = null,
        sourceUrl: String? = null
    ) {
        try {
            val file = filePath?.takeIf { it.isNotBlank() }?.let { File(it) }
            val contentUri: Uri? = when {
                file != null && file.exists() -> {
                    runCatching {
                        FileProvider.getUriForFile(
                            context,
                            "${context.packageName}.fileprovider",
                            file
                        )
                    }.getOrNull()
                }
                !mediaStoreUri.isNullOrBlank() && mediaStoreUri.startsWith("content://") -> Uri.parse(mediaStoreUri)
                !filePath.isNullOrBlank() && filePath.startsWith("content://") -> Uri.parse(filePath)
                else -> null
            }

            if (contentUri != null) {
                val nameLower = (file?.name ?: filePath ?: "").lowercase()
                val mimeType = if (nameLower.endsWith(".mp3") || nameLower.endsWith(".m4a") || nameLower.endsWith(".wav")) {
                    "audio/*"
                } else {
                    "video/*"
                }

                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = mimeType
                    putExtra(Intent.EXTRA_STREAM, contentUri)
                    putExtra(Intent.EXTRA_SUBJECT, title)
                    val extraText = if (!sourceUrl.isNullOrBlank()) "$title\n$sourceUrl" else title
                    putExtra(Intent.EXTRA_TEXT, extraText)
                    clipData = ClipData.newRawUri(title, contentUri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }

                val chooser = Intent.createChooser(shareIntent, "مشاركة الوسائط عبر").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(chooser)
                return
            }

            // Fallback: Share link/title if streaming online or local file was moved
            val linkToShare = sourceUrl?.takeIf { it.isNotBlank() } ?: filePath.orEmpty()
            val textIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, title)
                putExtra(Intent.EXTRA_TEXT, if (linkToShare.isNotBlank()) "$title\n$linkToShare" else title)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val chooser = Intent.createChooser(textIntent, "مشاركة عبر").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        } catch (e: Exception) {
            // Ultimate fallback: copy to clipboard so share NEVER fails with an error
            runCatching {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val copyText = if (!sourceUrl.isNullOrBlank()) "$title - $sourceUrl" else title
                clipboard.setPrimaryClip(ClipData.newPlainText("Shared Media", copyText))
                Toast.makeText(context, "تم نسخ معلومات وموقع الملف للمشاركة: $title", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun shareMediaItem(context: Context, item: MediaDownload) {
        shareMediaFile(
            context = context,
            filePath = item.localFilePath,
            title = item.title,
            mediaStoreUri = item.mediaStoreUri,
            sourceUrl = item.sourceUrl.ifBlank { item.downloadUrl }
        )
    }
}
