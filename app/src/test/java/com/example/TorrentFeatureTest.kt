package com.example

import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.database.AppDatabase
import com.example.data.model.TorrentEntity
import com.example.data.model.TorrentPreviewFile
import com.example.data.model.TorrentPreviewInfo
import com.example.data.model.TorrentState
import com.example.data.repository.TorrentRepository
import com.example.engine.torrent.TorrentSessionEngine
import com.example.engine.torrent.TorrentSettingsManager
import com.example.engine.torrent.publicFallbackTrackerUrls
import com.example.util.FeatureFlags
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
import java.io.File
import java.nio.charset.StandardCharsets

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TorrentFeatureTest {

    @Test
    fun publicFallbackTrackersAreAddedOnlyForKnownPublicTorrents() {
        assertTrue(publicFallbackTrackerUrls(isPrivate = true, existingTrackerUrls = emptyList()).isEmpty())
        assertTrue(publicFallbackTrackerUrls(isPrivate = null, existingTrackerUrls = emptyList()).isEmpty())

        val existingTracker = "udp://tracker.opentrackr.org:1337/announce/"
        val fallbackUrls = publicFallbackTrackerUrls(
            isPrivate = false,
            existingTrackerUrls = listOf(existingTracker)
        )
        assertTrue(fallbackUrls.isNotEmpty())
        assertFalse(fallbackUrls.contains(existingTracker.trimEnd('/')))
    }

    @Test
    fun testRoomMigration1To3PreservesDownloadsAndAddsTorrentTablesAndHeaders() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val dbName = "test_migration_1_3.db"
        ctx.deleteDatabase(dbName)

        // 1. Create a v1 database with an existing download record
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(ctx)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `downloads` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `title` TEXT NOT NULL,
                                `sourceUrl` TEXT NOT NULL,
                                `downloadUrl` TEXT NOT NULL,
                                `mediaType` TEXT NOT NULL,
                                `quality` TEXT NOT NULL,
                                `containerFormat` TEXT NOT NULL,
                                `thumbnailUrl` TEXT,
                                `localFilePath` TEXT,
                                `mediaStoreUri` TEXT,
                                `totalBytes` INTEGER NOT NULL,
                                `downloadedBytes` INTEGER NOT NULL,
                                `progressPercent` INTEGER NOT NULL,
                                `status` TEXT NOT NULL,
                                `downloadSpeed` TEXT NOT NULL,
                                `eta` TEXT NOT NULL,
                                `errorMessage` TEXT,
                                `createdAt` INTEGER NOT NULL,
                                `completedAt` INTEGER
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            """
                            INSERT INTO downloads (title, sourceUrl, downloadUrl, mediaType, quality, containerFormat, totalBytes, downloadedBytes, progressPercent, status, downloadSpeed, eta, createdAt)
                            VALUES ('Existing Video', 'https://example.com', 'https://example.com/v.mp4', 'VIDEO', '1080p', 'mp4', 1000, 1000, 100, 'COMPLETED', '0 kB/s', '00:00', 123456)
                            """.trimIndent()
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        helper.writableDatabase.close()

        // 2. Open with the latest Room schema and preserve existing download rows
        val roomDb = Room.databaseBuilder(ctx, AppDatabase::class.java, dbName)
            .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4)
            .allowMainThreadQueries()
            .build()

        runBlocking {
            val downloads = roomDb.downloadDao().getAllDownloads().first()
            assertEquals(1, downloads.size)
            assertEquals("Existing Video", downloads.first().title)
            assertEquals("", downloads.first().requestHeadersJson)
            assertEquals("", downloads.first().selectedFormatId)

            val repo = TorrentRepository(roomDb.torrentDao())
            repo.upsertTorrent(
                TorrentEntity(
                    infoHash = "0123456789abcdef0123456789abcdef01234567",
                    name = "Big Buck Bunny",
                    sourceUri = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
                    saveDir = ctx.filesDir.absolutePath,
                    state = TorrentState.QUEUED.name
                )
            )
            assertTrue(repo.existsByHash("0123456789ABCDEF0123456789ABCDEF01234567"))
        }
        roomDb.close()
        ctx.deleteDatabase(dbName)
    }

    @Test
    fun testTorrentSettingsFeatureFlagAndMimeClassification() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        TorrentSettingsManager.init(ctx)
        TorrentSettingsManager.update(ctx) {
            it.copy(wifiOnly = true, maxDownloadRateKbps = 1024, maxConnections = 80, seedAfterComplete = false)
        }
        val s = TorrentSettingsManager.settings.value
        assertTrue(s.wifiOnly)
        assertEquals(1024, s.maxDownloadRateKbps)
        assertEquals(80, s.maxConnections)
        assertFalse(s.seedAfterComplete)

        FeatureFlags.setTorrentEngineEnabled(ctx, false)
        assertFalse(FeatureFlags.isTorrentEngineEnabled(ctx))
        FeatureFlags.setTorrentEngineEnabled(ctx, true)
        assertTrue(FeatureFlags.isTorrentEngineEnabled(ctx))

        assertEquals("VIDEO", TorrentRepository.classifyMimeCategory("movie.mkv"))
        assertEquals("AUDIO", TorrentRepository.classifyMimeCategory("track.flac"))
        assertEquals("IMAGE", TorrentRepository.classifyMimeCategory("cover.jpg"))
        assertEquals("OTHER", TorrentRepository.classifyMimeCategory("archive.iso"))
    }

    @Test
    fun testLegalTorrentPreviewCorruptHandlingAndPathTraversalBlock() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()

        // 1. Corrupted .torrent bytes must fail cleanly
        val corruptRes = TorrentSessionEngine.fetchMetadataPreview(ctx, null, "not-a-torrent".toByteArray())
        assertTrue(corruptRes.isFailure)

        // 2. Valid bencoded .torrent bytes (legal sample)
        val infoDict = "d6:lengthi1048576e4:name14:UbuntuDemo.iso12:piece lengthi262144e6:pieces20:12345678901234567890e"
        val torrentBytes = "d8:announce27:https://tracker.ubuntu.com/4:info${infoDict}e"
            .toByteArray(StandardCharsets.ISO_8859_1)

        val previewRes = TorrentSessionEngine.fetchMetadataPreview(ctx, null, torrentBytes)
        assertTrue("Expected valid torrent preview, got ${previewRes.exceptionOrNull()}", previewRes.isSuccess)
        val info = previewRes.getOrNull()!!
        assertEquals("UbuntuDemo.iso", info.name)
        assertEquals(1048576L, info.totalBytes)
        assertEquals(1, info.files.size)

        // 3. Path traversal in torrent file path must be rejected by SecurityException
        val maliciousPreview = TorrentPreviewInfo(
            infoHash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            name = "Malicious",
            totalBytes = 100L,
            sourceUri = "magnet:?xt=urn:btih:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            trackers = emptyList(),
            files = listOf(TorrentPreviewFile(0, "../../etc/passwd", 100L, true, "OTHER"))
        )
        val startRes = TorrentSessionEngine.startTorrent(
            context = ctx,
            preview = maliciousPreview,
            saveDirPath = File(ctx.filesDir, "safe_torrents").absolutePath,
            selectedFileIndices = setOf(0),
            sequential = false
        )
        assertTrue(startRes.isFailure)
        assertTrue(startRes.exceptionOrNull() is SecurityException)

        // 4. Local SAF id like "msf:1000196580" without bytes returns clear guidance instead of generic unsafe URL error
        val msfRes = TorrentSessionEngine.fetchMetadataPreview(ctx, "msf:1000196580", null)
        assertTrue(msfRes.isFailure)
        val msfMsg = msfRes.exceptionOrNull()?.message.orEmpty()
        assertTrue("Expected helpful SAF/.torrent guidance message, got: $msfMsg", msfMsg.contains(".torrent"))

        // 5. Valid .torrent bytes retain torrentFileBytes so startTorrent can persist .torrent + files cleanly
        assertTrue(info.torrentFileBytes != null && info.torrentFileBytes!!.isNotEmpty())
        val validStartRes = TorrentSessionEngine.startTorrent(
            context = ctx,
            preview = info,
            saveDirPath = File(ctx.filesDir, "valid_torrents").absolutePath,
            selectedFileIndices = setOf(0),
            sequential = true
        )
        // Even on JVM without native Android .so, startTorrent persists entity & files before ensureStarted check
        val repo = TorrentRepository(AppDatabase.getInstance(ctx).torrentDao())
        val savedEntity = repo.getByHash(info.infoHash)
        assertNotNull(savedEntity)
        assertEquals("UbuntuDemo.iso", savedEntity?.name)
        assertTrue(savedEntity?.sequentialDownload == true)
        val savedFiles = repo.getFilesSync(info.infoHash)
        assertEquals(1, savedFiles.size)
        assertEquals(4, savedFiles[0].priority)

        // 6. Duplicate prevention by infoHash
        val dupRes = TorrentSessionEngine.startTorrent(
            context = ctx,
            preview = info,
            saveDirPath = File(ctx.filesDir, "valid_torrents").absolutePath,
            selectedFileIndices = setOf(0),
            sequential = false
        )
        assertTrue(dupRes.isFailure)
        assertTrue(dupRes.exceptionOrNull()?.message.orEmpty().contains("مضاف مسبقاً"))

        // 7. Magnet with pending metadata (empty file list) persists cleanly as FETCHING_METADATA
        val magnetPending = TorrentPreviewInfo(
            infoHash = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
            name = "BigBuckBunny.mp4",
            totalBytes = 0L,
            sourceUri = "magnet:?xt=urn:btih:bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb&dn=BigBuckBunny.mp4",
            trackers = emptyList(),
            files = emptyList(),
            torrentFileBytes = null
        )
        TorrentSessionEngine.startTorrent(
            context = ctx,
            preview = magnetPending,
            saveDirPath = File(ctx.filesDir, "valid_torrents").absolutePath,
            selectedFileIndices = null,
            sequential = true
        )
        val magnetEntity = repo.getByHash(magnetPending.infoHash)
        assertNotNull(magnetEntity)
        assertEquals("BigBuckBunny.mp4", magnetEntity?.name)

        // 8. Diagnostics snapshot returns real state and writable save path
        val diag = TorrentSessionEngine.getDiagnostics(ctx, info.infoHash)
        assertTrue(diag.savePath.isNotBlank())
        assertTrue(diag.savePathWritable)
    }

    @Test
    fun testLegacyTorrentMigrationAdapterMigratesLegacyTasksSafely() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val db = AppDatabase.getInstance(ctx)
        val legacyDao = db.torrentDao()
        val legacyHash = "dddddddddddddddddddddddddddddddddddddddd"
        legacyDao.upsertTorrent(
            TorrentEntity(
                infoHash = legacyHash,
                name = "LegacyUbuntu.iso",
                sourceUri = "magnet:?xt=urn:btih:$legacyHash",
                saveDir = File(ctx.filesDir, "legacy_dl").absolutePath,
                totalBytes = 2048L,
                downloadedBytes = 1024L,
                progressPercent = 50,
                state = TorrentState.PAUSED.name
            )
        )
        legacyDao.upsertFiles(
            listOf(
                com.example.data.model.TorrentFileEntity(
                    infoHash = legacyHash,
                    fileIndex = 0,
                    relativePath = "ubuntu.iso",
                    sizeBytes = 2048L,
                    priority = 4,
                    mimeCategory = "OTHER"
                )
            )
        )

        val hostConfig = com.irq.torrent.core.config.TorrentHostConfig(
            databaseName = "test_migrated_torrents_db",
            settingsStoreName = "test_migrated_torrent_settings"
        )
        val container = com.irq.torrent.service.TorrentModuleProvider.initialize(ctx, hostConfig)
        ctx.getSharedPreferences("irq_legacy_torrent_migration", android.content.Context.MODE_PRIVATE)
            .edit().clear().commit()

        val count = com.example.engine.torrent.LegacyTorrentMigrationAdapter.migrateIfNeeded(ctx, container)
        assertTrue(count >= 1)

        val migrated = com.irq.torrent.storage.db.TorrentDatabase.getInstance(ctx, hostConfig.databaseName)
            .torrentDao().getByInfoHash(legacyHash)
        assertNotNull(migrated)
        assertEquals("LegacyUbuntu.iso", migrated?.name)
        assertEquals(com.irq.torrent.core.model.EngineBackendId.LEGACY_LIBTORRENT4J.name, migrated?.engineBackend)
    }
}
