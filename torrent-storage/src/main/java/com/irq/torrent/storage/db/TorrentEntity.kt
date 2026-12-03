package com.irq.torrent.storage.db

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.irq.torrent.core.model.EngineBackendId
import com.irq.torrent.core.model.TaskPriority
import com.irq.torrent.core.model.TorrentFileItem
import com.irq.torrent.core.model.TorrentSpecVersion
import com.irq.torrent.core.model.TorrentStatus
import com.irq.torrent.core.model.TorrentTask
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Entity(tableName = "torrents")
data class TorrentEntity(
    @PrimaryKey val infoHash: String,
    val name: String,
    val magnetUri: String? = null,
    val sourceUri: String? = null,
    val workingSavePath: String,
    val exportedPublicUri: String? = null,
    val publicDisplayPath: String? = null,
    val exportedFilesJson: String = "{}",
    val totalSize: Long = 0L,
    val downloadedBytes: Long = 0L,
    val uploadedBytes: Long = 0L,
    val progress: Float = 0f,
    val status: String = TorrentStatus.QUEUED.name,
    val priority: String = TaskPriority.NORMAL.name,
    val isSequential: Boolean = false,
    val stopSeedingOnComplete: Boolean = true,
    val completedPieces: Int = 0,
    val totalPieces: Int = 0,
    val pieceLength: Int = 0,
    val errorMessage: String? = null,
    val verifiedOnDisk: Boolean = false,
    val addedAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null,
    val filesJson: String = "[]",
    val torrentFileBytes: ByteArray? = null,
    val resumeDataBlob: ByteArray? = null,
    val engineBackend: String = EngineBackendId.LEGACY_LIBTORRENT4J.name,
    val specVersion: String = TorrentSpecVersion.V1.name,
) {
  fun toDomain(): TorrentTask {
    val files =
        runCatching { Json.decodeFromString<List<TorrentFileItem>>(filesJson) }
            .getOrDefault(emptyList())
    val parsedStatus = TorrentStatus.fromPersisted(status)
    val parsedPriority =
        runCatching { TaskPriority.valueOf(priority) }.getOrDefault(TaskPriority.NORMAL)
    val parsedBackend =
        runCatching { EngineBackendId.valueOf(engineBackend) }
            .getOrDefault(EngineBackendId.LEGACY_LIBTORRENT4J)
    val parsedVersion =
        runCatching { TorrentSpecVersion.valueOf(specVersion) }
            .getOrDefault(TorrentSpecVersion.V1)
    return TorrentTask(
        id = infoHash,
        infoHash = infoHash,
        name = name,
        magnetUri = magnetUri,
        sourceUri = sourceUri,
        savePath = workingSavePath,
        exportedPublicUri = exportedPublicUri,
        publicDisplayPath = publicDisplayPath,
        totalSize = totalSize,
        downloadedBytes = downloadedBytes,
        uploadedBytes = uploadedBytes,
        progress = progress,
        status = parsedStatus,
        priority = parsedPriority,
        isSequential = isSequential,
        stopSeedingOnComplete = stopSeedingOnComplete,
        files = files,
        completedPieces = completedPieces,
        totalPieces = totalPieces,
        pieceLength = pieceLength,
        errorMessage = errorMessage,
        addedAt = addedAt,
        completedAt = completedAt,
        verifiedOnDisk = verifiedOnDisk,
        engineBackend = parsedBackend,
        specVersion = parsedVersion,
        metadataReceived =
            files.isNotEmpty() ||
                totalPieces > 0 ||
                (torrentFileBytes?.isNotEmpty() == true) ||
                verifiedOnDisk,
    )
  }

  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is TorrentEntity) return false
    return infoHash == other.infoHash &&
        name == other.name &&
        progress == other.progress &&
        status == other.status &&
        verifiedOnDisk == other.verifiedOnDisk &&
        downloadedBytes == other.downloadedBytes &&
        exportedPublicUri == other.exportedPublicUri &&
        engineBackend == other.engineBackend &&
        specVersion == other.specVersion
  }

  override fun hashCode(): Int = infoHash.hashCode()

  companion object {
    fun encodeFiles(files: List<TorrentFileItem>): String =
        runCatching { Json.encodeToString(files) }.getOrDefault("[]")

    fun encodeExportedMap(map: Map<String, String>): String =
        runCatching { Json.encodeToString(map) }.getOrDefault("{}")

    fun decodeExportedMap(json: String): Map<String, String> =
        runCatching { Json.decodeFromString<Map<String, String>>(json) }.getOrDefault(emptyMap())
  }
}
