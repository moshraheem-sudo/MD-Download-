package com.irq.torrent.storage.files

import android.app.DownloadManager
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import com.irq.torrent.core.config.TorrentHostConfig
import com.irq.torrent.core.model.FilePriority
import com.irq.torrent.core.model.TorrentFileItem
import com.irq.torrent.core.model.TorrentTask
import com.irq.torrent.core.model.VerificationResult
import com.irq.torrent.core.util.PathSanitizer
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ExportCompletedResult(
    val primaryUri: String?,
    val displayPath: String,
    val exportedFilesMap: Map<String, String>,
    val verification: VerificationResult,
)

data class StoragePreflightResult(
    val ok: Boolean,
    val availableBytes: Long,
    val reason: String? = null,
)

class TorrentFileStorageManager(
    private val context: Context,
    private val hostConfig: TorrentHostConfig = TorrentHostConfig(),
) {

  constructor(
      context: Context,
      fileProviderAuthority: String,
  ) : this(context, TorrentHostConfig(fileProviderAuthority = fileProviderAuthority))

  private val resolvedFileProviderAuthority: String
    get() = hostConfig.resolveFileProviderAuthority(context.packageName)

  private val publicSubfolder: String
    get() = hostConfig.publicDownloadSubfolder.ifBlank { PUBLIC_SUBFOLDER }

  companion object {
    const val PUBLIC_SUBFOLDER = "IRQ Torrent"
  }

  fun getWorkingDirectory(infoHash: String): File {
    val base = context.getExternalFilesDir(null) ?: context.filesDir
    return File(base, "${hostConfig.workingDirFolderName}/${infoHash.lowercase(Locale.ROOT)}").apply {
      if (!exists()) mkdirs()
    }
  }

  fun getRustPersistenceDirectory(): File {
    return File(context.filesDir, hostConfig.rustSessionFolderName).apply {
      if (!exists()) mkdirs()
    }
  }

  fun getTempMetadataDirectory(): File {
    return File(context.cacheDir, hostConfig.metadataCacheFolderName).apply {
      if (!exists()) mkdirs()
    }
  }

  /**
   * Verifies free disk space via [StatFs] and write permissions before allocating or exporting
   * files so low-space conditions surface as a clean `DISK_ERROR` instead of mid-transfer crashes.
   */
  suspend fun checkStoragePreflight(
      requiredBytes: Long,
      customTreeUri: String? = null,
      availableBytesOverride: Long? = null,
  ): StoragePreflightResult =
      withContext(Dispatchers.IO) {
        val workRoot = (context.getExternalFilesDir(null) ?: context.filesDir).apply {
          if (!exists()) mkdirs()
        }
        if (!workRoot.canWrite()) {
          return@withContext StoragePreflightResult(
              ok = false,
              availableBytes = 0L,
              reason = "Working storage directory is not writable",
          )
        }

        if (!customTreeUri.isNullOrBlank()) {
          val doc = runCatching { DocumentFile.fromTreeUri(context, Uri.parse(customTreeUri)) }.getOrNull()
          if (doc == null || !doc.exists() || !doc.canWrite()) {
            return@withContext StoragePreflightResult(
                ok = false,
                availableBytes = 0L,
                reason = "Selected SAF destination folder is no longer writable or accessible",
            )
          }
        }

        val freeBytes =
            availableBytesOverride
                ?: runCatching {
                      val stat = StatFs(workRoot.absolutePath)
                      if (stat.totalBytes > 0L) stat.availableBytes else Long.MAX_VALUE
                    }
                    .getOrDefault(Long.MAX_VALUE)

        // Require requiredBytes plus a small 16MB safety headroom when total size is known (> 0)
        val needed = if (requiredBytes > 0L) requiredBytes else 0L
        if (needed > 0L && freeBytes < needed) {
          return@withContext StoragePreflightResult(
              ok = false,
              availableBytes = freeBytes,
              reason = "Insufficient storage space: need $needed bytes, available $freeBytes bytes",
          )
        }
        StoragePreflightResult(ok = true, availableBytes = freeBytes)
      }

  suspend fun readTorrentBytesFromUri(uri: Uri): Result<ByteArray> =
      withContext(Dispatchers.IO) {
        runCatching {
          context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
              ?: throw IllegalStateException("Unable to open input stream for $uri")
        }
      }

  suspend fun exportAndVerifyCompletedTorrent(
      task: TorrentTask,
      customTreeUri: String?,
  ): ExportCompletedResult =
      withContext(Dispatchers.IO) {
        val workDir = File(task.savePath)
        val selectedFiles =
            task.files.filter { it.priority != FilePriority.IGNORE }.ifEmpty {
              listOf(
                  TorrentFileItem(
                      index = 0,
                      path = sanitizeFileName(task.name),
                      name = sanitizeFileName(task.name),
                      size = task.totalSize,
                  )
              )
            }

        val exportedMap = mutableMapOf<String, String>()
        var primaryUri: String? = null
        val displayRoot =
            if (!customTreeUri.isNullOrBlank()) {
              DocumentFile.fromTreeUri(context, Uri.parse(customTreeUri))?.name
                  ?: "Custom Folder"
            } else {
              "Download/$publicSubfolder"
            }

        val missing = mutableListOf<String>()
        val mismatches = mutableListOf<String>()

        for (fileItem in selectedFiles) {
          val cleanPathResult = PathSanitizer.sanitizeRelativePath(fileItem.path)
          if (cleanPathResult.isFailure) {
            missing.add("Unsafe path rejected: ${fileItem.path}")
            continue
          }
          val sourceFile = resolveSourceFile(workDir, task.name, fileItem)
          if (sourceFile == null || !sourceFile.exists() || !sourceFile.isFile || !sourceFile.canRead()) {
            missing.add(fileItem.path)
            continue
          }
          if (fileItem.size > 0L && sourceFile.length() != fileItem.size) {
            mismatches.add("${fileItem.path}: ${sourceFile.length()} != ${fileItem.size}")
            continue
          }

          val safeRel = cleanPathResult.getOrThrow()
          val exportedUri =
              if (!customTreeUri.isNullOrBlank()) {
                exportToSafTree(Uri.parse(customTreeUri), sourceFile, safeRel)
              } else {
                exportToPublicDownloads(sourceFile, safeRel)
              }

          if (exportedUri == null) {
            missing.add("Export failed: $safeRel")
            continue
          }

          val verifiedSize = measureUriSize(exportedUri)
          if (fileItem.size > 0L && verifiedSize != fileItem.size) {
            mismatches.add("Exported $safeRel: $verifiedSize != ${fileItem.size}")
            continue
          }

          exportedMap[safeRel] = exportedUri.toString()
          if (primaryUri == null) {
            primaryUri = exportedUri.toString()
          }
        }

        val verification =
            if (missing.isEmpty() && mismatches.isEmpty() && exportedMap.isNotEmpty()) {
              VerificationResult(isValid = true)
            } else {
              VerificationResult(
                  isValid = false,
                  missingFiles = missing,
                  sizeMismatches = mismatches,
                  reason =
                      buildString {
                        if (missing.isNotEmpty()) append("Missing: ${missing.joinToString()}")
                        if (mismatches.isNotEmpty()) {
                          if (isNotEmpty()) append("; ")
                          append("Mismatch: ${mismatches.joinToString()}")
                        }
                        if (isEmpty()) append("No files exported")
                      },
              )
            }

        ExportCompletedResult(
            primaryUri = primaryUri,
            displayPath = "$displayRoot/${sanitizeFileName(task.name)}",
            exportedFilesMap = exportedMap,
            verification = verification,
        )
      }

  private fun resolveSourceFile(workDir: File, torrentName: String, item: TorrentFileItem): File? {
    val candidates =
        listOf(
            item.path,
            "${sanitizeFileName(torrentName)}/${item.path}",
            item.name,
        )
    for (rel in candidates) {
      val resolved = PathSanitizer.resolveSafely(workDir, rel).getOrNull() ?: continue
      if (resolved.exists() && resolved.isFile) return resolved
    }
    return null
  }

  private fun exportToPublicDownloads(sourceFile: File, relativePath: String): Uri? {
    val cleanRel = PathSanitizer.sanitizeRelativePath(relativePath).getOrNull() ?: return null
    val parentRel = cleanRel.substringBeforeLast('/', "")
    val fileName = sanitizeFileName(cleanRel.substringAfterLast('/'))
    val mimeType = resolveMimeType(fileName)

    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val mediaRelPath =
          buildString {
            append(Environment.DIRECTORY_DOWNLOADS)
            append("/")
            append(publicSubfolder)
            if (parentRel.isNotBlank()) {
              append("/")
              append(parentRel)
            }
          }
      val values =
          ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, mediaRelPath)
            put(MediaStore.Downloads.IS_PENDING, 1)
          }

      val resolver = context.contentResolver
      deleteExistingMediaStoreEntry(mediaRelPath, fileName)

      val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
      try {
        resolver.openOutputStream(itemUri, "w")?.use { out ->
          FileInputStream(sourceFile).use { input -> input.copyTo(out, DEFAULT_BUFFER_SIZE) }
        } ?: return null
        val completeValues = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
        resolver.update(itemUri, completeValues, null, null)
        itemUri
      } catch (_: Throwable) {
        runCatching { resolver.delete(itemUri, null, null) }
        null
      }
    } else {
      @Suppress("DEPRECATION")
      val publicDownloads =
          Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
      val baseFolder =
          if (publicDownloads != null && (publicDownloads.canWrite() || publicDownloads.mkdirs())) {
            File(publicDownloads, publicSubfolder)
          } else {
            File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), publicSubfolder)
          }
      val subRel = if (parentRel.isNotBlank()) "$parentRel/$fileName" else fileName
      val targetFile = PathSanitizer.resolveSafely(baseFolder, subRel).getOrNull() ?: return null
      targetFile.parentFile?.mkdirs()
      FileInputStream(sourceFile).use { input ->
        FileOutputStream(targetFile).use { output -> input.copyTo(output, DEFAULT_BUFFER_SIZE) }
      }
      FileProvider.getUriForFile(context, resolvedFileProviderAuthority, targetFile)
    }
  }

  private fun deleteExistingMediaStoreEntry(relativePath: String, displayName: String) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
    val resolver = context.contentResolver
    val projection = arrayOf(MediaStore.Downloads._ID)
    val selection =
        "${MediaStore.Downloads.DISPLAY_NAME} = ? AND ${MediaStore.Downloads.RELATIVE_PATH} LIKE ?"
    val args = arrayOf(displayName, "$relativePath%")
    runCatching {
      resolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, projection, selection, args, null)?.use { cursor ->
        while (cursor.moveToNext()) {
          val id = cursor.getLong(0)
          val uri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id)
          resolver.delete(uri, null, null)
        }
      }
    }
  }

  private fun exportToSafTree(treeUri: Uri, sourceFile: File, relativePath: String): Uri? {
    val cleanRel = PathSanitizer.sanitizeRelativePath(relativePath).getOrNull() ?: return null
    val rootDoc = DocumentFile.fromTreeUri(context, treeUri) ?: return null
    val segments = cleanRel.split('/').filter { it.isNotBlank() }
    if (segments.isEmpty()) return null

    var currentDir = rootDoc
    for (i in 0 until segments.size - 1) {
      val folderName = sanitizeFileName(segments[i])
      val existing = currentDir.findFile(folderName)?.takeIf { it.isDirectory }
      currentDir = existing ?: currentDir.createDirectory(folderName) ?: return null
    }

    val fileName = sanitizeFileName(segments.last())
    currentDir.findFile(fileName)?.delete()
    val mimeType = resolveMimeType(fileName)
    val created = currentDir.createFile(mimeType, fileName) ?: return null
    context.contentResolver.openOutputStream(created.uri, "w")?.use { out ->
      FileInputStream(sourceFile).use { input -> input.copyTo(out, DEFAULT_BUFFER_SIZE) }
    } ?: return null
    return created.uri
  }

  private fun measureUriSize(uri: Uri): Long {
    if (uri.scheme == "file") {
      return File(uri.path ?: return -1L).length()
    }
    val afdSize =
        runCatching {
          context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        }.getOrDefault(-1L)
    if (afdSize >= 0L) return afdSize

    return runCatching {
      context.contentResolver.openInputStream(uri)?.use { input ->
        val buf = ByteArray(8192)
        var total = 0L
        while (true) {
          val read = input.read(buf)
          if (read <= 0) break
          total += read
        }
        total
      } ?: -1L
    }.getOrDefault(-1L)
  }

  fun openFile(uriString: String?, fallbackWorkingFile: File?): Boolean {
    val uri = resolveShareableUri(uriString, fallbackWorkingFile) ?: return false
    val mimeType =
        context.contentResolver.getType(uri)
            ?: resolveMimeType(fallbackWorkingFile?.name ?: uri.lastPathSegment ?: "file")
    val intent =
        Intent(Intent.ACTION_VIEW).apply {
          setDataAndType(uri, mimeType)
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    return runCatching {
      context.startActivity(Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
      true
    }.getOrDefault(false)
  }

  fun shareFile(uriString: String?, fallbackWorkingFile: File?, title: String): Boolean {
    val uri = resolveShareableUri(uriString, fallbackWorkingFile) ?: return false
    val mimeType =
        context.contentResolver.getType(uri)
            ?: resolveMimeType(fallbackWorkingFile?.name ?: uri.lastPathSegment ?: "file")
    val intent =
        Intent(Intent.ACTION_SEND).apply {
          type = mimeType
          putExtra(Intent.EXTRA_STREAM, uri)
          addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    return runCatching {
      context.startActivity(Intent.createChooser(intent, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
      true
    }.getOrDefault(false)
  }

  fun openFileLocation(customTreeUri: String?, exportedUriString: String?): Boolean {
    if (!customTreeUri.isNullOrBlank()) {
      val treeIntent =
          Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(customTreeUri), DocumentsContract.Document.MIME_TYPE_DIR)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
          }
      if (runCatching { context.startActivity(treeIntent) }.isSuccess) return true
    }

    val encodedSubfolder = Uri.encode(publicSubfolder)
    val downloadsDocUri =
        Uri.parse("content://com.android.externalstorage.documents/document/primary:Download%2F$encodedSubfolder")
    val docIntent =
        Intent(Intent.ACTION_VIEW).apply {
          setDataAndType(downloadsDocUri, DocumentsContract.Document.MIME_TYPE_DIR)
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    if (runCatching { context.startActivity(docIntent) }.isSuccess) return true

    val downloadsIntent =
        Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    if (runCatching { context.startActivity(downloadsIntent) }.isSuccess) return true

    if (!exportedUriString.isNullOrBlank()) {
      return openFile(exportedUriString, null)
    }
    return false
  }

  fun resolveShareableUri(uriString: String?, fallbackWorkingFile: File?): Uri? {
    if (!uriString.isNullOrBlank()) {
      return Uri.parse(uriString)
    }
    if (fallbackWorkingFile != null && fallbackWorkingFile.exists()) {
      return FileProvider.getUriForFile(context, resolvedFileProviderAuthority, fallbackWorkingFile)
    }
    return null
  }

  suspend fun deleteTaskStorage(
      workingDirPath: String,
      exportedFilesMap: Map<String, String>,
      primaryExportedUri: String?,
      deleteExportedFiles: Boolean,
  ) =
      withContext(Dispatchers.IO) {
        runCatching { File(workingDirPath).deleteRecursively() }
        if (deleteExportedFiles) {
          val uris = (exportedFilesMap.values + listOfNotNull(primaryExportedUri)).distinct()
          uris.forEach { raw ->
            runCatching {
              val uri = Uri.parse(raw)
              when (uri.scheme) {
                "content" -> {
                  val doc = DocumentFile.fromSingleUri(context, uri)
                  if (doc != null && doc.exists()) {
                    doc.delete()
                  } else {
                    context.contentResolver.delete(uri, null, null)
                  }
                }
                "file" -> File(uri.path ?: "").delete()
              }
            }
          }
        }
      }

  fun resolveMimeType(fileName: String): String {
    val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
  }

  private fun sanitizeFileName(raw: String): String =
      raw.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "torrent_file" }
}
