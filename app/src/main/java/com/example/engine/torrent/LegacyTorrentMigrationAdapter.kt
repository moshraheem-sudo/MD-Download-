package com.example.engine.torrent

import android.content.Context
import com.example.data.database.AppDatabase
import com.example.data.model.TorrentState
import com.irq.torrent.core.model.EngineBackendId
import com.irq.torrent.core.model.FilePriority
import com.irq.torrent.core.model.TorrentFileItem
import com.irq.torrent.core.model.TorrentSpecVersion
import com.irq.torrent.core.model.TorrentStatus
import com.irq.torrent.service.TorrentModuleContainer
import com.irq.torrent.storage.db.TorrentDatabase
import com.irq.torrent.storage.db.TorrentEntity
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Safely migrates persisted legacy torrent tasks and their .torrent / .fastresume blobs
 * from the old AppDatabase (`torrents` / `torrent_files`) into the new modular
 * `TorrentDatabase` (`irq_download_torrents_db`) without deleting files or download history.
 */
object LegacyTorrentMigrationAdapter {

    private const val PREFS_NAME = "irq_legacy_torrent_migration"
    private const val KEY_MIGRATED_V1 = "migrated_to_modular_v1"

    suspend fun migrateIfNeeded(
        context: Context,
        container: TorrentModuleContainer
    ): Int {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_MIGRATED_V1, false)) return 0

        val legacyDao = AppDatabase.getInstance(context).torrentDao()
        val legacyList = runCatching { legacyDao.getAllTorrentsSync() }.getOrDefault(emptyList())
        if (legacyList.isEmpty()) {
            prefs.edit().putBoolean(KEY_MIGRATED_V1, true).apply()
            return 0
        }

        val targetDao = TorrentDatabase.getInstance(context, container.hostConfig.databaseName).torrentDao()
        var migratedCount = 0

        for (old in legacyList) {
            if (old.state == TorrentState.CANCELLED.name) continue
            val hash = old.infoHash.lowercase()
            if (targetDao.getByInfoHash(hash) != null) continue

            val oldFiles = runCatching { legacyDao.getFilesForTorrentSync(old.infoHash) }.getOrDefault(emptyList())
            val mappedFiles = oldFiles.map { f ->
                TorrentFileItem(
                    index = f.fileIndex,
                    path = f.relativePath,
                    name = File(f.relativePath).name,
                    size = f.sizeBytes,
                    downloadedBytes = f.downloadedBytes,
                    priority = when {
                        f.priority <= 0 -> FilePriority.IGNORE
                        f.priority <= 2 -> FilePriority.LOW
                        f.priority >= 6 -> FilePriority.HIGH
                        else -> FilePriority.NORMAL
                    }
                )
            }

            val torrentBytes: ByteArray? = old.torrentFilePath?.let { p: String ->
                runCatching {
                    val fileObj = File(p)
                    if (fileObj.exists() && fileObj.length() > 0L) fileObj.readBytes() else null
                }.getOrNull()
            }
            val resumeBytes: ByteArray? = old.resumeDataPath?.let { p: String ->
                runCatching {
                    val fileObj = File(p)
                    if (fileObj.exists() && fileObj.length() > 0L) fileObj.readBytes() else null
                }.getOrNull()
            }

            val mappedStatus = when (old.state) {
                TorrentState.COMPLETED.name -> TorrentStatus.COMPLETED
                TorrentState.SEEDING.name -> TorrentStatus.SEEDING
                TorrentState.PAUSED.name -> TorrentStatus.PAUSED
                TorrentState.ERROR.name, TorrentState.FAILED.name -> TorrentStatus.FAILED
                TorrentState.QUEUED.name -> TorrentStatus.QUEUED
                else -> TorrentStatus.PAUSED
            }

            val entity = TorrentEntity(
                infoHash = hash,
                name = old.name,
                magnetUri = if (old.sourceUri.startsWith("magnet:", ignoreCase = true)) old.sourceUri else null,
                sourceUri = old.sourceUri,
                workingSavePath = old.saveDir,
                totalSize = old.totalBytes,
                downloadedBytes = old.downloadedBytes,
                uploadedBytes = old.uploadedBytes,
                progress = (old.progressPercent / 100f).coerceIn(0f, 1f),
                status = mappedStatus.name,
                isSequential = old.sequentialDownload,
                errorMessage = old.errorMessage,
                addedAt = old.addedAt,
                completedAt = old.completedAt,
                filesJson = runCatching { Json.encodeToString<List<TorrentFileItem>>(mappedFiles) }.getOrDefault("[]"),
                torrentFileBytes = torrentBytes,
                resumeDataBlob = resumeBytes,
                engineBackend = EngineBackendId.LEGACY_LIBTORRENT4J.name,
                specVersion = TorrentSpecVersion.V1.name
            )
            targetDao.upsert(entity)
            migratedCount++
        }

        prefs.edit().putBoolean(KEY_MIGRATED_V1, true).apply()
        return migratedCount
    }
}
