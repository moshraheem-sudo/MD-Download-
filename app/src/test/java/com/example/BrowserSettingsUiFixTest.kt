package com.example

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.BrowserScreen
import com.example.ui.theme.MediaFlowTheme
import com.example.ui.viewmodel.MediaFlowViewModel
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "ar-w320dp-h640dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BrowserSettingsUiFixTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private fun screenshot(name: String) {
        val file = File("build/reports/browser-fix/$name.png")
        file.parentFile?.mkdirs()
        rule.runOnIdle {
            val view = rule.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bitmap))
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
    @Test fun smallArabicSettingsShowFullDeveloperName() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        rule.setContent { CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            MediaFlowTheme { SettingsScreen(viewModel = MediaFlowViewModel(app)) }
        } }
        rule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasTestTag("about_card"))
        rule.onNodeWithTag("developer_credit").assertTextEquals("المهندس محمد شهيد الأعاجيبي").assertIsDisplayed()
        screenshot("settings-ar-320dp")
    }
    @Test fun browserHasToolbarDownloadAndNoFloatingButton() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        rule.setContent { CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            MediaFlowTheme { BrowserScreen(viewModel = MediaFlowViewModel(app)) }
        } }
        rule.onNodeWithTag("snaptube_download_fab").assertDoesNotExist()
        rule.onNodeWithTag("browser_download_btn").assertIsDisplayed()
        screenshot("browser-ar-320dp")
        rule.onNodeWithTag("browser_download_btn").performClick()
        rule.onNodeWithTag("snaptube_bottom_sheet").assertIsDisplayed()
    }
}
