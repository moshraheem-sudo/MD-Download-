package com.irq.torrent.storage.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import java.util.concurrent.ConcurrentHashMap

@Database(entities = [TorrentEntity::class], version = 2, exportSchema = false)
abstract class TorrentDatabase : RoomDatabase() {
  abstract fun torrentDao(): TorrentDao

  companion object {
    @Volatile private var INSTANCE: TorrentDatabase? = null
    private val instancesByName = ConcurrentHashMap<String, TorrentDatabase>()

    val MIGRATION_1_2 =
        object : Migration(1, 2) {
          override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE torrents ADD COLUMN engineBackend TEXT NOT NULL DEFAULT 'LEGACY_LIBTORRENT4J'"
            )
            db.execSQL(
                "ALTER TABLE torrents ADD COLUMN specVersion TEXT NOT NULL DEFAULT 'V1'"
            )
          }
        }

    fun getInstance(context: Context, dbName: String = "irq_torrent_db"): TorrentDatabase {
      val resolvedName = dbName.ifBlank { "irq_torrent_db" }
      instancesByName[resolvedName]?.let { return it }
      if (resolvedName == "irq_torrent_db") {
        INSTANCE?.let { return it }
      }
      return synchronized(this) {
        runCatching { context.applicationContext.getDatabasePath(resolvedName).parentFile?.mkdirs() }
        instancesByName[resolvedName]
            ?: Room.databaseBuilder(
                    context.applicationContext,
                    TorrentDatabase::class.java,
                    resolvedName,
                )
                .addMigrations(MIGRATION_1_2)
                .build()
                .also { created ->
                  instancesByName[resolvedName] = created
                  if (resolvedName == "irq_torrent_db") {
                    INSTANCE = created
                  }
                }
      }
    }
  }
}
