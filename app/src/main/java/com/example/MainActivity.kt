package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import com.example.ui.components.MediaFlowNavBar
import com.example.ui.components.MediaFlowTopBar
import com.example.ui.screens.BrowserScreen
import com.example.ui.screens.DownloadsScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.MediaFlowTheme
import com.example.ui.viewmodel.AppNavScreen
import com.example.ui.viewmodel.MediaFlowViewModel

class MainActivity : ComponentActivity() {

    companion object {
        @Volatile
        var currentActivity: java.lang.ref.WeakReference<android.app.Activity>? = null
    }

    private val viewModel: MediaFlowViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        currentActivity = java.lang.ref.WeakReference(this)
        com.example.util.BrowserSessionManager.init(applicationContext)
        com.example.engine.torrent.TorrentSettingsManager.init(applicationContext)
        if (com.example.util.FeatureFlags.isTorrentEngineEnabled(applicationContext)) {
            com.example.engine.torrent.TorrentSessionEngine.restoreTorrentsOnStartup(applicationContext)
        }

        // Ensure software rendering compatibility for Coil bitmaps, pre-create cache dirs,
        // and bypass Compose ViewLayer hiddenapi reflection on View.updateDisplayListIfDirty()
        runCatching {
            val viewLayerClass = Class.forName("androidx.compose.ui.platform.ViewLayer")
            viewLayerClass.getDeclaredField("hasRetrievedMethod").apply {
                isAccessible = true
                setBoolean(null, true)
            }
            viewLayerClass.getDeclaredField("shouldUseDispatchDraw").apply {
                isAccessible = true
                setBoolean(null, true)
            }
        }
        runCatching {
            coil.Coil.setImageLoader(
                coil.ImageLoader.Builder(applicationContext)
                    .allowHardware(false)
                    .crossfade(true)
                    .build()
            )
        }

        enableEdgeToEdge()

        // Handle shared link from other apps
        handleIncomingIntent(intent)

        setContent {
            // Request notification permission on Android 13+ for professional download alerts
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                val permissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                    contract = androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
                ) { /* notification preference updated */ }
                LaunchedEffect(Unit) {
                    permissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                }
            }

            val currentScreen by viewModel.currentScreen.collectAsState()
            val activeCount by viewModel.activeCount.collectAsState()
            val torrentViewModel: com.example.engine.torrent.TorrentViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
            val allTorrents by torrentViewModel.allTorrents.collectAsState()
            val activeTorrentsCount = allTorrents.count {
                it.state == com.example.data.model.TorrentState.DOWNLOADING.name ||
                    it.state == com.example.data.model.TorrentState.FETCHING_METADATA.name ||
                    it.state == com.example.data.model.TorrentState.FINDING_PEERS.name ||
                    it.state == com.example.data.model.TorrentState.CONNECTING.name ||
                    it.state == com.example.data.model.TorrentState.CHECKING_FILES.name ||
                    it.state == com.example.data.model.TorrentState.STALLED.name ||
                    it.state == com.example.data.model.TorrentState.QUEUED.name
            }
            val language by viewModel.selectedLanguage.collectAsState()
            val themeMode by viewModel.themeMode.collectAsState()

            val isDark = when (themeMode) {
                "dark" -> true
                "light" -> false
                else -> isSystemInDarkTheme()
            }

            val layoutDirection = if (language == "ar") LayoutDirection.Rtl else LayoutDirection.Ltr
            val locale = java.util.Locale.forLanguageTag(if (language == "ar") "ar" else "en")
            val currentConfig = androidx.compose.ui.platform.LocalConfiguration.current
            val localizedConfig = androidx.compose.runtime.remember(language, currentConfig) {
                android.content.res.Configuration(currentConfig).apply {
                    setLocale(locale)
                    setLayoutDirection(locale)
                }
            }
            val baseContext = androidx.compose.ui.platform.LocalContext.current
            val localizedContext = androidx.compose.runtime.remember(language, baseContext, localizedConfig) {
                val cfgCtx = baseContext.createConfigurationContext(localizedConfig)
                object : android.content.ContextWrapper(baseContext) {
                    override fun getResources(): android.content.res.Resources = cfgCtx.resources
                    override fun getAssets(): android.content.res.AssetManager = cfgCtx.assets
                }
            }

            val currentDensity = androidx.compose.ui.platform.LocalDensity.current

            CompositionLocalProvider(
                androidx.compose.ui.platform.LocalConfiguration provides localizedConfig,
                androidx.compose.ui.platform.LocalContext provides localizedContext,
                LocalLayoutDirection provides layoutDirection,
                androidx.compose.ui.platform.LocalDensity provides currentDensity
            ) {
                MediaFlowTheme(darkTheme = isDark) {
                    // Back handler for sub-screens
                    BackHandler(enabled = currentScreen != AppNavScreen.HOME) {
                        viewModel.navigateTo(AppNavScreen.HOME)
                    }

                    Scaffold(
                        modifier = Modifier.fillMaxSize(),
                        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
                        topBar = {
                            MediaFlowTopBar(
                                title = stringResource(R.string.app_name),
                                activeDownloadsCount = activeCount,
                                currentLanguage = language,
                                onToggleLanguage = {
                                    viewModel.setLanguage(if (language == "en") "ar" else "en")
                                }
                            )
                        },
                        bottomBar = {
                            MediaFlowNavBar(
                                currentScreen = currentScreen,
                                activeDownloadsCount = activeCount,
                                activeTorrentsCount = activeTorrentsCount,
                                onNavigate = { screen ->
                                    viewModel.navigateTo(screen)
                                }
                            )
                        }
                    ) { innerPadding ->
                        val contentModifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)

                        when (currentScreen) {
                            AppNavScreen.HOME -> HomeScreen(viewModel = viewModel, modifier = contentModifier)
                            AppNavScreen.BROWSER -> BrowserScreen(viewModel = viewModel, modifier = contentModifier)
                            AppNavScreen.TORRENT -> com.example.ui.screens.TorrentScreen(
                                torrentViewModel = torrentViewModel,
                                onOpenMedia = { viewModel.playMedia(it) },
                                modifier = contentModifier
                            )
                            AppNavScreen.DOWNLOADS -> DownloadsScreen(viewModel = viewModel, modifier = contentModifier)
                            AppNavScreen.SETTINGS -> SettingsScreen(viewModel = viewModel, modifier = contentModifier)
                        }

                        // Built-in Aura Video & Audio Player
                        val activePlayingMedia by viewModel.activePlayingMedia.collectAsState()
                        val completedList by viewModel.completedDownloads.collectAsState()
                        activePlayingMedia?.let { media ->
                            com.example.ui.components.MDMediaPlayerDialog(
                                media = media,
                                playlist = completedList,
                                onSelectMedia = { viewModel.playMedia(it) },
                                onDismiss = { viewModel.stopPlayingMedia() }
                            )
                        }

                        val pendingUri = incomingTorrentUri.value
                        val pendingBytes = incomingTorrentBytes.value
                        LaunchedEffect(pendingUri, pendingBytes) {
                            if (pendingUri != null || pendingBytes != null) {
                                torrentViewModel.setPendingTorrent(pendingUri, pendingBytes)
                                incomingTorrentUri.value = null
                                incomingTorrentBytes.value = null
                                viewModel.navigateTo(AppNavScreen.TORRENT)
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.checkClipboardForFacebookUrl(applicationContext)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private val incomingTorrentUri = androidx.compose.runtime.mutableStateOf<String?>(null)
    private val incomingTorrentBytes = androidx.compose.runtime.mutableStateOf<ByteArray?>(null)

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val dataUri = intent.data
        if (intent.action == Intent.ACTION_VIEW && dataUri != null) {
            val uriStr = dataUri.toString()
            if (uriStr.startsWith("magnet:?", ignoreCase = true)) {
                incomingTorrentUri.value = uriStr
                return
            }
            if (uriStr.endsWith(".torrent", ignoreCase = true) || intent.type == "application/x-bittorrent") {
                val bytes = runCatching { contentResolver.openInputStream(dataUri)?.use { it.readBytes() } }.getOrNull()
                if (bytes != null && bytes.isNotEmpty()) {
                    incomingTorrentBytes.value = bytes
                    return
                }
            }
        }
        if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!sharedText.isNullOrBlank()) {
                val magnetMatch = Regex("magnet:\\?[^\\s]+", RegexOption.IGNORE_CASE).find(sharedText)?.value
                if (!magnetMatch.isNullOrBlank()) {
                    incomingTorrentUri.value = magnetMatch
                    return
                }
                val urlRegex = Regex("https?://[\\w\\d:#@%/;$()~_?\\+-=\\\\\\.&]+")
                val match = urlRegex.find(sharedText)?.value ?: sharedText.trim()
                viewModel.setUrlInput(match)
                viewModel.analyzeUrl(match)
            }
        }
    }
}
