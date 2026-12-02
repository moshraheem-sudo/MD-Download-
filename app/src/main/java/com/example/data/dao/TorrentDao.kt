package com.example.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.data.model.TorrentEntity
import com.example.data.model.TorrentFileEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TorrentDao {

    @Query("SELECT * FROM torrents ORDER BY addedAt DESC")
    fun observeAllTorrents(): Flow<List<TorrentEntity>>

    @Query("SELECT * FROM torrents ORDER BY addedAt DESC")
    suspend fun getAllTorrentsSync(): List<TorrentEntity>

    @Query("SELECT * FROM torrents WHERE infoHash = :infoHash LIMIT 1")
    suspend fun getTorrentByHashSync(infoHash: String): TorrentEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTorrent(torrent: TorrentEntity)

    @Update
    suspend fun updateTorrent(torrent: TorrentEntity)

    @Query("DELETE FROM torrents WHERE infoHash = :infoHash")
    suspend fun deleteTorrentByHash(infoHash: String)

    @Query("SELECT * FROM torrent_files WHERE infoHash = :infoHash ORDER BY fileIndex ASC")
    fun observeFilesForTorrent(infoHash: String): Flow<List<TorrentFileEntity>>

    @Query("SELECT * FROM torrent_files WHERE infoHash = :infoHash ORDER BY fileIndex ASC")
    suspend fun getFilesForTorrentSync(infoHash: String): List<TorrentFileEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFiles(files: List<TorrentFileEntity>)

    @Query("UPDATE torrent_files SET priority = :priority WHERE infoHash = :infoHash AND fileIndex = :fileIndex")
    suspend fun updateFilePriority(infoHash: String, fileIndex: Int, priority: Int)

    @Query("DELETE FROM torrent_files WHERE infoHash = :infoHash")
    suspend fun deleteFilesForTorrent(infoHash: String)
}
