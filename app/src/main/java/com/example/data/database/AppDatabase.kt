package com.example.data.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.dao.DownloadDao
import com.example.data.dao.TorrentDao
import com.example.data.model.DownloadStatus
import com.example.data.model.MediaDownload
import com.example.data.model.MediaType
import com.example.data.model.TorrentEntity
import com.example.data.model.TorrentFileEntity

class Converters {
    @TypeConverter
    fun fromMediaType(value: MediaType): String = value.name

    @TypeConverter
    fun toMediaType(value: String): MediaType = runCatching {
        MediaType.valueOf(value)
    }.getOrDefault(MediaType.VIDEO)

    @TypeConverter
    fun fromDownloadStatus(value: DownloadStatus): String = value.name

    @TypeConverter
    fun toDownloadStatus(value: String): DownloadStatus = runCatching {
        DownloadStatus.valueOf(value)
    }.getOrDefault(DownloadStatus.QUEUED)
}

@Database(
    entities = [MediaDownload::class, TorrentEntity::class, TorrentFileEntity::class],
    version = 2,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {

    abstract fun downloadDao(): DownloadDao
    abstract fun torrentDao(): TorrentDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `torrents` (
                        `infoHash` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `sourceUri` TEXT NOT NULL,
                        `saveDir` TEXT NOT NULL,
                        `totalBytes` INTEGER NOT NULL,
                        `downloadedBytes` INTEGER NOT NULL,
                        `uploadedBytes` INTEGER NOT NULL,
                        `progressPercent` INTEGER NOT NULL,
                        `downloadRateBytesPerSec` INTEGER NOT NULL,
                        `uploadRateBytesPerSec` INTEGER NOT NULL,
                        `etaSeconds` INTEGER NOT NULL,
                        `seeders` INTEGER NOT NULL,
                        `peers` INTEGER NOT NULL,
                        `state` TEXT NOT NULL,
                        `sequentialDownload` INTEGER NOT NULL,
                        `errorMessage` TEXT,
                        `resumeDataPath` TEXT,
                        `torrentFilePath` TEXT,
                        `trackersJson` TEXT NOT NULL,
                        `addedAt` INTEGER NOT NULL,
                        `completedAt` INTEGER,
                        PRIMARY KEY(`infoHash`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `torrent_files` (
                        `infoHash` TEXT NOT NULL,
                        `fileIndex` INTEGER NOT NULL,
                        `relativePath` TEXT NOT NULL,
                        `sizeBytes` INTEGER NOT NULL,
                        `downloadedBytes` INTEGER NOT NULL,
                        `priority` INTEGER NOT NULL,
                        `mimeCategory` TEXT NOT NULL,
                        PRIMARY KEY(`infoHash`, `fileIndex`)
                    )
                    """.trimIndent()
                )
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "mediaflow_pro.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
