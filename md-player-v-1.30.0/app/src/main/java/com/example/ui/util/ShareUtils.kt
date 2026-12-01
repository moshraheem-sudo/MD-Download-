package com.example.ui.util

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.R
import com.example.data.model.MediaItemEntity
import java.io.File

object ShareUtils {

    fun getShareableUri(context: Context, item: MediaItemEntity): Uri? {
        // 1. If path is a local file
        val path = item.path.ifBlank {
            if (item.uriString.startsWith("file://")) item.uri.path ?: "" else ""
        }
        if (path.isNotBlank()) {
            val file = File(path)
            if (file.exists() && file.canRead()) {
                try {
                    return FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.provider",
                        file
                    )
                } catch (e: Exception) {
                    android.util.Log.e("ShareUtils", "FileProvider failed for path: $path", e)
                }
            }
        }

        // 2. If content:// URI
        if (item.uriString.startsWith("content://")) {
            return item.uri
        }

        return null
    }

    fun shareMediaItem(context: Context, item: MediaItemEntity) {
        try {
            val shareUri = getShareableUri(context, item)
            if (shareUri != null) {
                val mime = when {
                    item.mimeType.isNotBlank() && item.mimeType != "video/*" && item.mimeType != "audio/*" -> item.mimeType
                    item.isVideo -> "video/*"
                    else -> "audio/*"
                }

                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = mime
                    putExtra(Intent.EXTRA_STREAM, shareUri)
                    clipData = ClipData.newUri(context.contentResolver, item.title, shareUri)
                    putExtra(Intent.EXTRA_SUBJECT, item.title)
                    putExtra(Intent.EXTRA_TEXT, item.title)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }

                val chooser = Intent.createChooser(shareIntent, context.getString(R.string.action_share))
                chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)

                // Explicitly grant URI permission to all potential target apps
                try {
                    val resInfoList = context.packageManager.queryIntentActivities(shareIntent, 0)
                    for (resolveInfo in resInfoList) {
                        val packageName = resolveInfo.activityInfo.packageName
                        context.grantUriPermission(packageName, shareUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                } catch (_: Exception) {}

                context.startActivity(chooser)
                return
            }
        } catch (e: Exception) {
            android.util.Log.e("ShareUtils", "Failed to share media file directly: ${e.message}", e)
        }

        // Fallback to text link if web stream or URI couldn't be resolved as file
        try {
            val textIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, "${item.title}\n${item.uriString}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(textIntent, context.getString(R.string.action_share)))
        } catch (_: Exception) {}
    }

    fun shareMultipleMediaItems(context: Context, items: List<MediaItemEntity>) {
        if (items.isEmpty()) return
        if (items.size == 1) {
            shareMediaItem(context, items.first())
            return
        }

        try {
            val shareableUris = ArrayList<Uri>()
            for (item in items) {
                val u = getShareableUri(context, item)
                if (u != null) shareableUris.add(u)
            }

            if (shareableUris.isNotEmpty()) {
                val shareIntent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = if (items.all { it.isVideo }) "video/*" else "*/*"
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, shareableUris)
                    val clip = ClipData.newUri(context.contentResolver, "Media", shareableUris.first())
                    for (i in 1 until shareableUris.size) {
                        clip.addItem(ClipData.Item(shareableUris[i]))
                    }
                    clipData = clip
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }

                val chooser = Intent.createChooser(shareIntent, context.getString(R.string.action_share))
                chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)

                try {
                    val resInfoList = context.packageManager.queryIntentActivities(shareIntent, 0)
                    for (resolveInfo in resInfoList) {
                        val packageName = resolveInfo.activityInfo.packageName
                        for (uri in shareableUris) {
                            context.grantUriPermission(packageName, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                    }
                } catch (_: Exception) {}

                context.startActivity(chooser)
                return
            }
        } catch (e: Exception) {
            android.util.Log.e("ShareUtils", "Failed multiple share: ${e.message}", e)
        }

        // Fallback
        try {
            val textIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, items.joinToString("\n") { it.title })
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(textIntent, context.getString(R.string.action_share)))
        } catch (_: Exception) {}
    }
}
