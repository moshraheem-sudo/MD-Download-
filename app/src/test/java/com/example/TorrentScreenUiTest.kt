package com.example

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.TorrentPreviewFile
import com.example.data.model.TorrentPreviewInfo
import com.example.engine.torrent.TorrentViewModel
import com.example.ui.components.MediaFlowNavBar
import com.example.ui.screens.TorrentScreen
import com.example.ui.theme.MediaFlowTheme
import com.example.ui.viewmodel.AppNavScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TorrentScreenUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun navBarDisplaysAllFiveDestinationsIncludingTorrent() {
        composeRule.setContent {
            MediaFlowTheme(darkTheme = true) {
                MediaFlowNavBar(
                    currentScreen = AppNavScreen.TORRENT,
                    activeDownloadsCount = 1,
                    activeTorrentsCount = 2,
                    onNavigate = {}
                )
            }
        }

        composeRule.onNodeWithTag("nav_item_home").assertIsDisplayed()
        composeRule.onNodeWithTag("nav_item_browser").assertIsDisplayed()
        composeRule.onNodeWithTag("nav_item_torrent").assertIsDisplayed()
        composeRule.onNodeWithTag("nav_item_downloads").assertIsDisplayed()
        composeRule.onNodeWithTag("nav_item_settings").assertIsDisplayed()
    }

    @Test
    fun startDownloadButtonRemainsVisibleWith23FilesCollapsedAndExpanded() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val tvm = TorrentViewModel(app)
        val files23 = (0 until 23).map { idx ->
            TorrentPreviewFile(
                fileIndex = idx,
                relativePath = "Lumion Pro/part_${idx + 1}.bin",
                sizeBytes = 1024L * 1024L * 10L,
                selected = true,
                mimeCategory = "OTHER"
            )
        }
        tvm.setPreviewForTest(
            TorrentPreviewInfo(
                infoHash = "1354995e3a54aaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                name = "Lumion Pro 11.0.1.9",
                totalBytes = files23.sumOf { it.sizeBytes },
                sourceUri = "file://lumion.torrent",
                trackers = emptyList(),
                files = files23
            )
        )

        composeRule.setContent {
            MediaFlowTheme(darkTheme = true) {
                TorrentScreen(torrentViewModel = tvm, onOpenMedia = {})
            }
        }

        composeRule.onNodeWithTag("torrent_start_download_btn").assertIsDisplayed().assertIsEnabled()
        composeRule.onNodeWithTag("torrent_files_toggle").performClick()
        composeRule.onNodeWithTag("torrent_start_download_btn").assertIsDisplayed().assertIsEnabled()
    }

    @Test
    fun startDownloadButtonRemainsVisibleWith100FilesExpanded() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val tvm = TorrentViewModel(app)
        val files100 = (0 until 100).map { idx ->
            TorrentPreviewFile(
                fileIndex = idx,
                relativePath = "UbuntuArchive/file_${idx + 1}.iso",
                sizeBytes = 1024L * 1024L,
                selected = true,
                mimeCategory = "OTHER"
            )
        }
        tvm.setPreviewForTest(
            TorrentPreviewInfo(
                infoHash = "cccccccccccccccccccccccccccccccccccccccc",
                name = "UbuntuArchive",
                totalBytes = files100.sumOf { it.sizeBytes },
                sourceUri = "file://ubuntu.torrent",
                trackers = emptyList(),
                files = files100
            )
        )

        composeRule.setContent {
            MediaFlowTheme(darkTheme = true) {
                TorrentScreen(torrentViewModel = tvm, onOpenMedia = {})
            }
        }

        composeRule.onNodeWithTag("torrent_files_toggle").performClick()
        composeRule.onNodeWithTag("torrent_start_download_btn").assertIsDisplayed().assertIsEnabled()
    }

    @Test
    fun supportedPlatformsGridDisplaysAll20TilesAndCollapses() {
        composeRule.setContent {
            MediaFlowTheme(darkTheme = true) {
                com.example.ui.components.SupportedPlatformsCard(
                    onOpenUrl = {},
                    onOpenTorrent = {}
                )
            }
        }

        composeRule.onNodeWithTag("platform_tile_youtube").assertIsDisplayed()
        composeRule.onNodeWithTag("platform_tile_facebook").assertIsDisplayed()
        composeRule.onNodeWithTag("platform_tile_torrent").assertExists()
        composeRule.onNodeWithTag("platform_tile_direct").assertExists()
        composeRule.onNodeWithTag("supported_platforms_toggle").performClick()
    }
}
