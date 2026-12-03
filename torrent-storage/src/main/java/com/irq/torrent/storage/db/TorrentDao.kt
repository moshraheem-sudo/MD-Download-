package com.irq.torrent.storage.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TorrentDao {
  @Query("SELECT * FROM torrents ORDER BY addedAt DESC")
  fun observeAll(): Flow<List<TorrentEntity>>

  @Query("SELECT * FROM torrents ORDER BY addedAt DESC")
  suspend fun getAllSync(): List<TorrentEntity>

  @Query("SELECT * FROM torrents WHERE infoHash = :infoHash LIMIT 1")
  suspend fun getByInfoHash(infoHash: String): TorrentEntity?

  @Query("SELECT * FROM torrents WHERE infoHash = :infoHash LIMIT 1")
  fun observeByInfoHash(infoHash: String): Flow<TorrentEntity?>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(entity: TorrentEntity)

  @Query("UPDATE torrents SET resumeDataBlob = :resumeData WHERE infoHash = :infoHash")
  suspend fun updateResumeData(infoHash: String, resumeData: ByteArray)

  @Query("UPDATE torrents SET status = :status, errorMessage = :errorMessage WHERE infoHash = :infoHash")
  suspend fun updateStatus(infoHash: String, status: String, errorMessage: String?)

  @Query("DELETE FROM torrents WHERE infoHash = :infoHash")
  suspend fun deleteByInfoHash(infoHash: String)
}
