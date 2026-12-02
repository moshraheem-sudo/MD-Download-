package com.example.data.repository

import com.example.data.dao.TorrentDao
import com.example.data.model.TorrentEntity
import com.example.data.model.TorrentFileEntity
import kotlinx.coroutines.flow.Flow

class TorrentRepository(private val torrentDao: TorrentDao) {

    val allTorrents: Flow<List<TorrentEntity>> = torrentDao.observeAllTorrents()

    fun observeFiles(infoHash: String): Flow<List<TorrentFileEntity>> =
        torrentDao.observeFilesForTorrent(infoHash.lowercase())

    suspend fun getAllSync(): List<TorrentEntity> = torrentDao.getAllTorrentsSync()

    suspend fun getByHash(infoHash: String): TorrentEntity? =
        torrentDao.getTorrentByHashSync(infoHash.lowercase())

    suspend fun existsByHash(infoHash: String): Boolean =
        torrentDao.getTorrentByHashSync(infoHash.lowercase()) != null

    suspend fun upsertTorrent(torrent: TorrentEntity) =
        torrentDao.upsertTorrent(torrent.copy(infoHash = torrent.infoHash.lowercase()))

    suspend fun updateTorrent(torrent: TorrentEntity) =
        torrentDao.updateTorrent(torrent.copy(infoHash = torrent.infoHash.lowercase()))

    suspend fun upsertFiles(files: List<TorrentFileEntity>) =
        torrentDao.upsertFiles(files.map { it.copy(infoHash = it.infoHash.lowercase()) })

    suspend fun getFilesSync(infoHash: String): List<TorrentFileEntity> =
        torrentDao.getFilesForTorrentSync(infoHash.lowercase())

    suspend fun updateFilePriority(infoHash: String, fileIndex: Int, priority: Int) =
        torrentDao.updateFilePriority(infoHash.lowercase(), fileIndex, priority)

    suspend fun deleteTorrent(infoHash: String) {
        val normalized = infoHash.lowercase()
        torrentDao.deleteFilesForTorrent(normalized)
        torrentDao.deleteTorrentByHash(normalized)
    }

    companion object {
        fun classifyMimeCategory(path: String): String {
            val ext = path.substringAfterLast('.', "").lowercase()
            return when (ext) {
                "mp4", "mkv", "webm", "avi", "mov", "3gp", "m4v", "ts" -> "VIDEO"
                "mp3", "m4a", "aac", "ogg", "flac", "wav", "opus" -> "AUDIO"
                "jpg", "jpeg", "png", "webp", "gif" -> "IMAGE"
                else -> "OTHER"
            }
        }
    }
}
