package com.irq.torrent.storage.repository

import com.irq.torrent.core.model.EngineBackendId
import com.irq.torrent.core.model.TorrentFileItem
import com.irq.torrent.core.model.TorrentStatsSnapshot
import com.irq.torrent.core.model.TorrentStatus
import com.irq.torrent.core.model.TorrentTask
import com.irq.torrent.storage.db.TorrentDao
import com.irq.torrent.storage.db.TorrentEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class TorrentRepository(private val dao: TorrentDao) {

  val tasks: Flow<List<TorrentTask>> =
      dao.observeAll().map { list -> list.map { it.toDomain() } }

  fun observeTask(infoHash: String): Flow<TorrentTask?> =
      dao.observeByInfoHash(infoHash).map { it?.toDomain() }

  suspend fun getAllEntities(): List<TorrentEntity> = dao.getAllSync()

  suspend fun getEntity(infoHash: String): TorrentEntity? =
      dao.getByInfoHash(infoHash.lowercase(java.util.Locale.ROOT))

  suspend fun upsertEntity(entity: TorrentEntity) = dao.upsert(entity)

  suspend fun updateResumeData(infoHash: String, resumeBytes: ByteArray) =
      dao.updateResumeData(infoHash.lowercase(java.util.Locale.ROOT), resumeBytes)

  suspend fun updateStatus(infoHash: String, status: TorrentStatus, errorMessage: String? = null) =
      dao.updateStatus(infoHash.lowercase(java.util.Locale.ROOT), status.name, errorMessage)

  suspend fun updateFiles(infoHash: String, files: List<TorrentFileItem>) {
    val existing = getEntity(infoHash) ?: return
    dao.upsert(existing.copy(filesJson = TorrentEntity.encodeFiles(files)))
  }

  suspend fun updateFromSnapshot(snapshot: TorrentStatsSnapshot) {
    val existing = getEntity(snapshot.infoHash) ?: return
    val nextStatus =
        when {
          existing.verifiedOnDisk &&
              (snapshot.status == TorrentStatus.COMPLETED ||
                  (existing.status == TorrentStatus.COMPLETED.name &&
                      (snapshot.status == TorrentStatus.PAUSED ||
                          snapshot.status == TorrentStatus.CHECKING_FILES ||
                          snapshot.status == TorrentStatus.SEEDING))) ->
              TorrentStatus.COMPLETED
          existing.verifiedOnDisk &&
              existing.stopSeedingOnComplete &&
              existing.status != TorrentStatus.SEEDING.name &&
              snapshot.status == TorrentStatus.SEEDING ->
              TorrentStatus.COMPLETED
          snapshot.status == TorrentStatus.COMPLETED && !existing.verifiedOnDisk ->
              TorrentStatus.CHECKING_FILES
          existing.status == TorrentStatus.DISK_ERROR.name && !existing.errorMessage.isNullOrBlank() ->
              TorrentStatus.DISK_ERROR
          else -> snapshot.status
        }
    val nextName =
        if (snapshot.name.isNotBlank() && !snapshot.name.equals(existing.infoHash, ignoreCase = true)) {
          snapshot.name
        } else {
          existing.name
        }
    val nextError =
        if (nextStatus.isErrorState) snapshot.errorMessage ?: existing.errorMessage
        else snapshot.errorMessage
    dao.upsert(
        existing.copy(
            name = nextName,
            totalSize = if (snapshot.totalSize > 0L) snapshot.totalSize else existing.totalSize,
            downloadedBytes = snapshot.downloadedBytes,
            uploadedBytes = snapshot.uploadedBytes,
            progress = snapshot.progress,
            status = nextStatus.name,
            completedPieces = snapshot.completedPieces,
            totalPieces = snapshot.totalPieces,
            pieceLength = snapshot.pieceLength,
            errorMessage = nextError,
            engineBackend = snapshot.engineBackend.name,
            filesJson =
                if (snapshot.files.isNotEmpty()) TorrentEntity.encodeFiles(snapshot.files)
                else existing.filesJson,
        )
    )
  }

  suspend fun updateAssignedBackend(infoHash: String, backend: EngineBackendId) {
    val existing = dao.getByInfoHash(infoHash) ?: return
    dao.upsert(existing.copy(engineBackend = backend.name))
  }

  suspend fun markCompletedAndVerified(
      infoHash: String,
      exportedPublicUri: String?,
      publicDisplayPath: String?,
      exportedFilesMap: Map<String, String>,
      keepSeeding: Boolean,
  ) {
    val existing = dao.getByInfoHash(infoHash) ?: return
    dao.upsert(
        existing.copy(
            status = if (keepSeeding) TorrentStatus.SEEDING.name else TorrentStatus.COMPLETED.name,
            progress = 1f,
            verifiedOnDisk = true,
            completedAt = existing.completedAt ?: System.currentTimeMillis(),
            exportedPublicUri = exportedPublicUri,
            publicDisplayPath = publicDisplayPath,
            exportedFilesJson = TorrentEntity.encodeExportedMap(exportedFilesMap),
            errorMessage = null,
        )
    )
  }

  suspend fun deleteByInfoHash(infoHash: String) = dao.deleteByInfoHash(infoHash)
}
