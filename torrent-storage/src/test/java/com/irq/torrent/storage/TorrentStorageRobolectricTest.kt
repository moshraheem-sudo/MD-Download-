package com.irq.torrent.storage

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import com.irq.torrent.core.model.EngineBackendPreference
import com.irq.torrent.core.model.FilePriority
import com.irq.torrent.core.model.TorrentFileItem
import com.irq.torrent.core.model.TorrentStatus
import com.irq.torrent.core.model.TorrentTask
import com.irq.torrent.storage.db.TorrentDatabase
import com.irq.torrent.storage.db.TorrentEntity
import com.irq.torrent.storage.files.TorrentFileStorageManager
import com.irq.torrent.storage.repository.TorrentRepository
import com.irq.torrent.storage.settings.TorrentSettingsRepository
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TorrentStorageRobolectricTest {

  @Test
  fun `room repository persists fast resume blob and task state`() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db = TorrentDatabase.getInstance(context)
    val repo = TorrentRepository(db.torrentDao())
    val hash = "dddddddddddddddddddddddddddddddddddddddd"

    val entity =
        TorrentEntity(
            infoHash = hash,
            name = "BigBuckBunny.mp4",
            workingSavePath = "/tmp/work/$hash",
            totalSize = 4096L,
            status = TorrentStatus.DOWNLOADING.name,
            filesJson =
                TorrentEntity.encodeFiles(
                    listOf(TorrentFileItem(0, "BigBuckBunny.mp4", "BigBuckBunny.mp4", 4096L))
                ),
        )
    repo.upsertEntity(entity)
    repo.updateResumeData(hash, byteArrayOf(1, 2, 3, 4))

    val reloaded = repo.getEntity(hash)
    assertNotNull(reloaded)
    assertTrue(reloaded!!.resumeDataBlob!!.contentEquals(byteArrayOf(1, 2, 3, 4)))

    val tasks = repo.tasks.first()
    assertTrue(tasks.any { it.infoHash == hash && it.name == "BigBuckBunny.mp4" })

    repo.deleteByInfoHash(hash)
  }

  @Test
  fun `legacy persisted status strings map safely to new granular states`() {
    assertEquals(TorrentStatus.CHECKING_FILES, TorrentStatus.fromPersisted("CHECKING"))
    assertEquals(TorrentStatus.FAILED, TorrentStatus.fromPersisted("ERROR"))
    assertEquals(TorrentStatus.STALLED, TorrentStatus.fromPersisted("STALLED"))
    assertEquals(TorrentStatus.WAITING_FOR_NETWORK, TorrentStatus.fromPersisted("WAITING_FOR_NETWORK"))
    assertEquals(TorrentStatus.QUEUED, TorrentStatus.fromPersisted("NON_EXISTENT_STATUS"))
  }

  @Test
  fun `settings repository persists engine backend preference`() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val settingsRepo = TorrentSettingsRepository(context)
    settingsRepo.updateSessionConfig {
      it.copy(engineBackendPreference = EngineBackendPreference.RUST_LIBRQBIT)
    }
    assertEquals(
        EngineBackendPreference.RUST_LIBRQBIT,
        settingsRepo.getCurrentSettings().sessionConfig.engineBackendPreference,
    )
    settingsRepo.updateSessionConfig {
      it.copy(engineBackendPreference = EngineBackendPreference.AUTO_PREFER_RUST)
    }
  }

  @Test
  fun `storage preflight rejects insufficient disk space`() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val manager = TorrentFileStorageManager(context, "${context.packageName}.fileprovider")

    val fail = manager.checkStoragePreflight(requiredBytes = 500_000_000L, availableBytesOverride = 1_000_000L)
    assertFalse(fail.ok)
    assertTrue(fail.reason?.contains("Insufficient storage space") == true)

    val pass = manager.checkStoragePreflight(requiredBytes = 100_000L, availableBytesOverride = 1_000_000L)
    assertTrue(pass.ok)
  }

  @Test
  fun `file storage manager exports and verifies multi-file torrent to Download IRQ Torrent`() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val manager = TorrentFileStorageManager(context, "${context.packageName}.fileprovider")
    val hash = "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee"
    val workDir = manager.getWorkingDirectory(hash)

    val subDir = File(workDir, "Bundle/docs").apply { mkdirs() }
    val file1 = File(workDir, "Bundle/readme.txt").apply { writeText("Hello IRQ Torrent") }
    val file2 = File(subDir, "guide.txt").apply { writeText("Multi-file nested content") }

    val items =
        listOf(
            TorrentFileItem(0, "Bundle/readme.txt", "readme.txt", file1.length(), file1.length(), FilePriority.NORMAL),
            TorrentFileItem(1, "Bundle/docs/guide.txt", "guide.txt", file2.length(), file2.length(), FilePriority.NORMAL),
        )
    val task =
        TorrentTask(
            id = hash,
            infoHash = hash,
            name = "Bundle",
            savePath = workDir.absolutePath,
            totalSize = file1.length() + file2.length(),
            files = items,
        )

    val exportResult = manager.exportAndVerifyCompletedTorrent(task, customTreeUri = null)
    assertTrue("Expected export verification to pass: ${exportResult.verification.reason}", exportResult.verification.isValid)
    assertEquals(2, exportResult.exportedFilesMap.size)
    assertTrue(exportResult.displayPath.contains("Download/IRQ Torrent"))

    val exportedUri = Uri.parse(exportResult.primaryUri)
    val readBack = context.contentResolver.openInputStream(exportedUri)?.use { it.readBytes().decodeToString() }
    assertEquals("Hello IRQ Torrent", readBack)
  }

  @Test
  fun `room MIGRATION_1_2 adds engineBackend and specVersion without losing rows`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val dbName = "migration_test_db"
    context.deleteDatabase(dbName)
    val openHelper =
        FrameworkSQLiteOpenHelperFactory()
            .create(
                androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                    .name(dbName)
                    .callback(
                        object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(1) {
                          override fun onCreate(db: SupportSQLiteDatabase) {
                            db.execSQL(
                                "CREATE TABLE IF NOT EXISTS torrents (infoHash TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, workingSavePath TEXT NOT NULL, totalSize INTEGER NOT NULL, status TEXT NOT NULL)"
                            )
                            db.execSQL(
                                "INSERT INTO torrents (infoHash, name, workingSavePath, totalSize, status) VALUES ('abc123', 'OldTask', '/tmp', 100, 'CHECKING')"
                            )
                          }

                          override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                        }
                    )
                    .build()
            )
    val sqliteDb = openHelper.writableDatabase
    TorrentDatabase.MIGRATION_1_2.migrate(sqliteDb)
    sqliteDb.query("SELECT engineBackend, specVersion, status FROM torrents WHERE infoHash='abc123'").use { cursor ->
      assertTrue(cursor.moveToFirst())
      assertEquals("LEGACY_LIBTORRENT4J", cursor.getString(0))
      assertEquals("V1", cursor.getString(1))
      assertEquals("CHECKING", cursor.getString(2))
    }
    sqliteDb.close()
    context.deleteDatabase(dbName)
  }
}
