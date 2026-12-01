package com.example

import android.Manifest
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.data.local.PlayerSettings
import com.example.data.model.MediaItemEntity
import com.example.ui.components.AudioConversionTopToast
import com.example.ui.components.MediaInfoBottomSheet
import com.example.ui.components.MiniPlayerBar
import com.example.ui.components.PlaylistPickerDialog
import com.example.ui.components.RenameMediaDialog
import com.example.ui.navigation.Screen
import com.example.ui.screens.AudioPlayerScreen
import com.example.ui.screens.AudiosScreen
import com.example.ui.screens.FavoritesScreen
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.PlaylistDetailScreen
import com.example.ui.screens.PlaylistsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.VideoPlayerScreen
import com.example.ui.screens.VideosScreen
import com.example.ui.theme.AuraPlayerTheme
import com.example.ui.viewmodel.MediaViewModel
import com.example.ui.viewmodel.PlayerViewModel

class LocalizedContextWrapper(
    private val activity: ComponentActivity,
    private val localizedResources: android.content.res.Resources
) : android.content.ContextWrapper(activity), androidx.activity.result.ActivityResultRegistryOwner {
    override fun getResources(): android.content.res.Resources = localizedResources
    override val activityResultRegistry: androidx.activity.result.ActivityResultRegistry
        get() = activity.activityResultRegistry
}

class MainActivity : ComponentActivity() {

    private val mediaViewModel: MediaViewModel by viewModels()
    private val playerViewModel: PlayerViewModel by viewModels()

    private var isInPipMode by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Handle Intent if app was opened with a media file / URL
        handleIncomingIntent(intent)

        setContent {
            val settings by mediaViewModel.settings.collectAsStateWithLifecycle()
            val isDarkTheme = when (settings.themeMode) {
                PlayerSettings.THEME_DARK -> true
                PlayerSettings.THEME_LIGHT -> false
                else -> isSystemInDarkTheme()
            }

            val layoutDirection = when (settings.languageCode) {
                PlayerSettings.LANGUAGE_ENGLISH -> androidx.compose.ui.unit.LayoutDirection.Ltr
                PlayerSettings.LANGUAGE_ARABIC -> androidx.compose.ui.unit.LayoutDirection.Rtl
                else -> if (java.util.Locale.getDefault().language == "ar") androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr
            }

            val context = androidx.compose.ui.platform.LocalContext.current
            val localizedContextWrapper = remember(settings.languageCode) {
                val locale = when (settings.languageCode) {
                    PlayerSettings.LANGUAGE_ENGLISH -> java.util.Locale("en")
                    PlayerSettings.LANGUAGE_ARABIC -> java.util.Locale("ar")
                    else -> java.util.Locale.getDefault()
                }
                val config = Configuration(context.resources.configuration)
                config.setLocale(locale)
                val configContext = context.createConfigurationContext(config)
                LocalizedContextWrapper(this@MainActivity, configContext.resources)
            }

            LaunchedEffect(settings.languageCode) {
                applyAppLocale(settings.languageCode)
            }

            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalContext provides localizedContextWrapper,
                androidx.activity.compose.LocalActivityResultRegistryOwner provides this@MainActivity,
                androidx.compose.ui.platform.LocalLayoutDirection provides layoutDirection
            ) {
                AuraPlayerTheme(darkTheme = isDarkTheme) {
                    MainAppContent(
                        mediaViewModel = mediaViewModel,
                        playerViewModel = playerViewModel,
                        isInPipMode = isInPipMode,
                        onEnterPip = { enterPipMode() }
                    )
                }
            }
        }
    }

    private fun applyAppLocale(languageCode: String) {
        try {
            val locale = when (languageCode) {
                PlayerSettings.LANGUAGE_ARABIC -> java.util.Locale("ar")
                PlayerSettings.LANGUAGE_ENGLISH -> java.util.Locale("en")
                else -> java.util.Locale.getDefault()
            }
            java.util.Locale.setDefault(locale)
            val config = resources.configuration
            config.setLocale(locale)
            @Suppress("DEPRECATION")
            resources.updateConfiguration(config, resources.displayMetrics)
        } catch (_: Exception) {}
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val action = intent.action
        val type = intent.type ?: ""

        val urisToProcess = mutableListOf<Uri>()
        var sharedText: String? = null

        if (Intent.ACTION_SEND == action) {
            val streamUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            } ?: intent.data ?: intent.clipData?.getItemAt(0)?.uri

            if (streamUri != null) {
                urisToProcess.add(streamUri)
            } else {
                sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            }
        } else if (Intent.ACTION_SEND_MULTIPLE == action) {
            val streamUris = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
            }
            if (!streamUris.isNullOrEmpty()) {
                urisToProcess.addAll(streamUris)
            } else if (intent.clipData != null) {
                for (i in 0 until intent.clipData!!.itemCount) {
                    intent.clipData!!.getItemAt(i).uri?.let { urisToProcess.add(it) }
                }
            }
        } else if (Intent.ACTION_VIEW == action) {
            val dataUri = intent.data ?: intent.clipData?.getItemAt(0)?.uri
            if (dataUri != null) {
                urisToProcess.add(dataUri)
            }
        }

        if (urisToProcess.isNotEmpty()) {
            val isVideo = !type.startsWith("audio")

            for (uri in urisToProcess) {
                if (uri.scheme == "content") {
                    try {
                        contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    } catch (_: Exception) {}
                }
            }

            mediaViewModel.processIncomingSharedUris(urisToProcess, isVideo)
        } else if (!sharedText.isNullOrBlank()) {
            val matcher = android.util.Patterns.WEB_URL.matcher(sharedText)
            var targetUrl: String? = null
            if (matcher.find()) {
                targetUrl = matcher.group(0)
            } else if (sharedText.trim().startsWith("http://") || sharedText.trim().startsWith("https://")) {
                targetUrl = sharedText.trim()
            }

            if (targetUrl != null) {
                val isVideo = !targetUrl.contains(".mp3", ignoreCase = true) &&
                        !targetUrl.contains(".aac", ignoreCase = true) &&
                        !targetUrl.contains(".m4a", ignoreCase = true) &&
                        !targetUrl.contains(".flac", ignoreCase = true)
                mediaViewModel.processIncomingSharedUri(Uri.parse(targetUrl), isVideo)
            }
        }
    }

    private fun enterPipMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val vw = playerViewModel.playerManager.videoWidth.value.coerceAtLeast(1)
                val vh = playerViewModel.playerManager.videoHeight.value.coerceAtLeast(1)
                val aspect = (vw.toFloat() / vh.toFloat()).coerceIn(0.42f, 2.38f)
                val rational = Rational((aspect * 1000).toInt(), 1000)
                val params = PictureInPictureParams.Builder()
                    .setAspectRatio(rational)
                    .build()
                enterPictureInPictureMode(params)
            } catch (_: Exception) {
                try {
                    val params = PictureInPictureParams.Builder()
                        .setAspectRatio(Rational(16, 9))
                        .build()
                    enterPictureInPictureMode(params)
                } catch (_: Exception) {}
            }
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (playerViewModel.isPlaying.value &&
            playerViewModel.currentMediaItem.value?.isVideo == true &&
            mediaViewModel.settings.value.autoPip
        ) {
            enterPipMode()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipMode = isInPictureInPictureMode
    }
}

@Composable
fun MainAppContent(
    mediaViewModel: MediaViewModel,
    playerViewModel: PlayerViewModel,
    isInPipMode: Boolean,
    onEnterPip: () -> Unit
) {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    // Dialog & sheet states
    var selectedMediaForInfo by remember { mutableStateOf<MediaItemEntity?>(null) }
    var selectedMediaForPlaylist by remember { mutableStateOf<MediaItemEntity?>(null) }
    var selectedMediaForRename by remember { mutableStateOf<MediaItemEntity?>(null) }

    val currentPlayingMedia by playerViewModel.currentMediaItem.collectAsStateWithLifecycle()
    val isPlaying by playerViewModel.isPlaying.collectAsStateWithLifecycle()
    val currentPosition by playerViewModel.currentPosition.collectAsStateWithLifecycle()
    val duration by playerViewModel.duration.collectAsStateWithLifecycle()
    val playlists by mediaViewModel.allPlaylists.collectAsStateWithLifecycle()
    val sharedMediaToPlay by mediaViewModel.sharedMediaToPlay.collectAsStateWithLifecycle()

    LaunchedEffect(sharedMediaToPlay) {
        sharedMediaToPlay?.let { item ->
            playerViewModel.playMediaWithResumeCheck(item)
            if (item.isVideo) {
                navController.navigate(Screen.VideoPlayer.route) {
                    launchSingleTop = true
                }
            } else {
                navController.navigate(Screen.AudioPlayer.route) {
                    launchSingleTop = true
                }
            }
            mediaViewModel.clearSharedMediaToPlay()
        }
    }

    // SAF File Picker for local video / audio files
    val localFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let { selectedUri ->
            val fileName = selectedUri.lastPathSegment ?: "Selected File"
            val isVideo = !fileName.endsWith(".mp3", ignoreCase = true) && !fileName.endsWith(".flac", ignoreCase = true)
            mediaViewModel.addExternalStream(
                url = selectedUri.toString(),
                isVideo = isVideo,
                title = fileName
            ) { item ->
                playerViewModel.playMediaWithResumeCheck(item)
                if (item.isVideo) {
                    navController.navigate(Screen.VideoPlayer.route)
                } else {
                    navController.navigate(Screen.AudioPlayer.route)
                }
            }
        }
    }

    // Permission Request
    val context = androidx.compose.ui.platform.LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val granted = permissions.values.any { it } || com.example.service.MediaScanManager.hasStoragePermissions(context)
        if (granted) {
            mediaViewModel.scanMedia()
        }
    }

    LaunchedEffect(Unit) {
        if (com.example.service.MediaScanManager.hasStoragePermissions(context)) {
            mediaViewModel.onAppResumed()
        } else {
            val permissionsToRequest = com.example.service.MediaScanManager.getRequiredPermissions()
            permissionLauncher.launch(permissionsToRequest)
        }
    }

    // Automatically detect newly downloaded videos/audios whenever returning to the app
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        mediaViewModel.onAppResumed()
        onPauseOrDispose {}
    }

    val scanProgress by mediaViewModel.scanProgress.collectAsStateWithLifecycle()
    val conversionState by mediaViewModel.conversionState.collectAsStateWithLifecycle()

    LaunchedEffect(scanProgress.stage) {
        if (scanProgress.stage == com.example.service.ScanStage.ERROR &&
            !com.example.service.MediaScanManager.hasStoragePermissions(context)
        ) {
            val permissionsToRequest = com.example.service.MediaScanManager.getRequiredPermissions()
            permissionLauncher.launch(permissionsToRequest)
        }
    }

    val isPlayerScreen = currentRoute == Screen.VideoPlayer.route || currentRoute == Screen.AudioPlayer.route
    val showBottomNav = !isPlayerScreen && !isInPipMode

    val navigateToTab: (String) -> Unit = { targetRoute ->
        if (targetRoute == Screen.Home.route) {
            if (currentRoute != Screen.Home.route) {
                val popped = navController.popBackStack(Screen.Home.route, inclusive = false)
                if (!popped) {
                    navController.navigate(Screen.Home.route) {
                        popUpTo(Screen.Home.route) { inclusive = true }
                        launchSingleTop = true
                    }
                }
            }
        } else {
            if (currentRoute != targetRoute) {
                navController.navigate(targetRoute) {
                    popUpTo(Screen.Home.route) {
                        inclusive = false
                        saveState = false
                    }
                    launchSingleTop = true
                    restoreState = false
                }
            } else {
                navController.popBackStack(targetRoute, inclusive = false)
            }
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (showBottomNav) {
                NavigationBar(
                    windowInsets = WindowInsets.navigationBars,
                    tonalElevation = 6.dp,
                    containerColor = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.testTag("bottom_nav_bar")
                ) {
                    NavigationBarItem(
                        selected = currentRoute == Screen.Home.route,
                        onClick = { navigateToTab(Screen.Home.route) },
                        icon = { Icon(Icons.Default.Home, contentDescription = stringResource(R.string.nav_home)) },
                        label = {
                            Text(
                                text = stringResource(R.string.nav_home),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                maxLines = 1,
                                softWrap = false,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                            )
                        },
                        modifier = Modifier.testTag("nav_item_home")
                    )

                    NavigationBarItem(
                        selected = currentRoute == Screen.Videos.route,
                        onClick = { navigateToTab(Screen.Videos.route) },
                        icon = { Icon(Icons.Default.Videocam, contentDescription = stringResource(R.string.nav_videos)) },
                        label = {
                            Text(
                                text = stringResource(R.string.nav_videos),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                maxLines = 1,
                                softWrap = false,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                            )
                        },
                        modifier = Modifier.testTag("nav_item_videos")
                    )

                    NavigationBarItem(
                        selected = currentRoute == Screen.Audios.route,
                        onClick = { navigateToTab(Screen.Audios.route) },
                        icon = { Icon(Icons.Default.Audiotrack, contentDescription = stringResource(R.string.nav_audios)) },
                        label = {
                            Text(
                                text = stringResource(R.string.nav_audios),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                maxLines = 1,
                                softWrap = false,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                            )
                        },
                        modifier = Modifier.testTag("nav_item_audios")
                    )

                    NavigationBarItem(
                        selected = currentRoute == Screen.Playlists.route || currentRoute?.startsWith("playlist_detail") == true,
                        onClick = { navigateToTab(Screen.Playlists.route) },
                        icon = { Icon(Icons.Default.PlaylistPlay, contentDescription = stringResource(R.string.nav_playlists)) },
                        label = {
                            Text(
                                text = stringResource(R.string.nav_playlists),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                maxLines = 1,
                                softWrap = false,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                            )
                        },
                        modifier = Modifier.testTag("nav_item_playlists")
                    )

                    NavigationBarItem(
                        selected = currentRoute == Screen.Settings.route,
                        onClick = { navigateToTab(Screen.Settings.route) },
                        icon = { Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.nav_settings)) },
                        label = {
                            Text(
                                text = stringResource(R.string.nav_settings),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                maxLines = 1,
                                softWrap = false,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                            )
                        },
                        modifier = Modifier.testTag("nav_item_settings")
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            NavHost(
                navController = navController,
                startDestination = Screen.Home.route,
                modifier = Modifier.fillMaxSize()
            ) {
                composable(Screen.Home.route) {
                    HomeScreen(
                        mediaViewModel = mediaViewModel,
                        onPlayVideo = { video ->
                            playerViewModel.playMediaWithResumeCheck(video)
                            navController.navigate(Screen.VideoPlayer.route)
                        },
                        onPlayAudio = { audio ->
                            playerViewModel.playMediaWithResumeCheck(audio)
                            navController.navigate(Screen.AudioPlayer.route)
                        },
                        onPickLocalFile = { localFilePicker.launch(arrayOf("*/*")) },
                        onRename = { selectedMediaForRename = it },
                        onShowMediaInfo = { selectedMediaForInfo = it },
                        onAddToPlaylist = { selectedMediaForPlaylist = it },
                        onNavigateToVideos = { navController.navigate(Screen.Videos.route) },
                        onNavigateToAudios = { navController.navigate(Screen.Audios.route) },
                        onNavigateToFavorites = { navController.navigate(Screen.Favorites.route) },
                        onNavigateToHistory = { navController.navigate(Screen.History.route) }
                    )
                }

                composable(Screen.Videos.route) {
                    VideosScreen(
                        mediaViewModel = mediaViewModel,
                        onBackClick = { navController.popBackStack() },
                        onPlayVideo = { video ->
                            playerViewModel.playMediaWithResumeCheck(video)
                            navController.navigate(Screen.VideoPlayer.route)
                        },
                        onRename = { selectedMediaForRename = it },
                        onShowMediaInfo = { selectedMediaForInfo = it },
                        onAddToPlaylist = { selectedMediaForPlaylist = it }
                    )
                }

                composable(Screen.Audios.route) {
                    AudiosScreen(
                        mediaViewModel = mediaViewModel,
                        playerViewModel = playerViewModel,
                        onBackClick = { navController.popBackStack() },
                        onPlayAudio = { audio ->
                            playerViewModel.playMediaWithResumeCheck(audio)
                            navController.navigate(Screen.AudioPlayer.route)
                        },
                        onRename = { selectedMediaForRename = it },
                        onShowMediaInfo = { selectedMediaForInfo = it },
                        onAddToPlaylist = { selectedMediaForPlaylist = it }
                    )
                }

                composable(Screen.Playlists.route) {
                    PlaylistsScreen(
                        mediaViewModel = mediaViewModel,
                        onBackClick = { navController.popBackStack() },
                        onOpenPlaylist = { id, name ->
                            navController.navigate(Screen.playlistDetail(id, name))
                        }
                    )
                }

                composable(
                    route = Screen.PLAYLIST_DETAIL_ROUTE,
                    arguments = listOf(
                        navArgument("playlistId") { type = NavType.LongType },
                        navArgument("playlistName") { type = NavType.StringType }
                    )
                ) { entry ->
                    val playlistId = entry.arguments?.getLong("playlistId") ?: 0L
                    val playlistName = Uri.decode(entry.arguments?.getString("playlistName") ?: "Playlist")
                    PlaylistDetailScreen(
                        playlistId = playlistId,
                        playlistName = playlistName,
                        mediaViewModel = mediaViewModel,
                        onBackClick = { navController.popBackStack() },
                        onPlayMedia = { item ->
                            playerViewModel.playMediaWithResumeCheck(item)
                            if (item.isVideo) {
                                navController.navigate(Screen.VideoPlayer.route)
                            } else {
                                navController.navigate(Screen.AudioPlayer.route)
                            }
                        },
                        onPlayAll = { items ->
                            playerViewModel.playerManager.playPlaylist(items)
                            if (items.firstOrNull()?.isVideo == true) {
                                navController.navigate(Screen.VideoPlayer.route)
                            } else {
                                navController.navigate(Screen.AudioPlayer.route)
                            }
                        },
                        onRename = { selectedMediaForRename = it },
                        onShowMediaInfo = { selectedMediaForInfo = it }
                    )
                }

                composable(Screen.History.route) {
                    HistoryScreen(
                        mediaViewModel = mediaViewModel,
                        onBackClick = { navController.popBackStack() },
                        onPlayMedia = { item ->
                            playerViewModel.playMediaWithResumeCheck(item)
                            if (item.isVideo) {
                                navController.navigate(Screen.VideoPlayer.route)
                            } else {
                                navController.navigate(Screen.AudioPlayer.route)
                            }
                        },
                        onRename = { selectedMediaForRename = it },
                        onShowMediaInfo = { selectedMediaForInfo = it },
                        onAddToPlaylist = { selectedMediaForPlaylist = it }
                    )
                }

                composable(Screen.Favorites.route) {
                    FavoritesScreen(
                        mediaViewModel = mediaViewModel,
                        onBackClick = { navController.popBackStack() },
                        onPlayMedia = { item ->
                            playerViewModel.playMediaWithResumeCheck(item)
                            if (item.isVideo) {
                                navController.navigate(Screen.VideoPlayer.route)
                            } else {
                                navController.navigate(Screen.AudioPlayer.route)
                            }
                        },
                        onRename = { selectedMediaForRename = it },
                        onShowMediaInfo = { selectedMediaForInfo = it },
                        onAddToPlaylist = { selectedMediaForPlaylist = it }
                    )
                }

                composable(Screen.Settings.route) {
                    SettingsScreen(
                        mediaViewModel = mediaViewModel,
                        onBackClick = { navController.popBackStack() }
                    )
                }

                composable(Screen.VideoPlayer.route) {
                    val videos by mediaViewModel.allVideos.collectAsStateWithLifecycle()
                    VideoPlayerScreen(
                        playerViewModel = playerViewModel,
                        allVideos = videos,
                        isInPipMode = isInPipMode,
                        onBackClick = { navController.popBackStack() },
                        onEnterPip = onEnterPip,
                        onSwitchToAudioMode = {
                            navController.navigate(Screen.AudioPlayer.route) {
                                popUpTo(Screen.VideoPlayer.route) { inclusive = true }
                            }
                        }
                    )
                }

                composable(Screen.AudioPlayer.route) {
                    AudioPlayerScreen(
                        playerViewModel = playerViewModel,
                        onBackClick = { navController.popBackStack() }
                    )
                }
            }

            // Floating MiniPlayerBar when browsing other screens and media is playing/ready
            if (!isPlayerScreen && currentPlayingMedia != null && !isInPipMode) {
                MiniPlayerBar(
                    currentMedia = currentPlayingMedia,
                    isPlaying = isPlaying,
                    progressMs = currentPosition,
                    durationMs = duration,
                    onBarClick = {
                        if (currentPlayingMedia?.isVideo == true) {
                            navController.navigate(Screen.VideoPlayer.route)
                        } else {
                            navController.navigate(Screen.AudioPlayer.route)
                        }
                    },
                    onTogglePlayPause = { playerViewModel.togglePlayPause() },
                    onNextClick = { playerViewModel.nextTrack() },
                    onClose = { playerViewModel.stopAndDismiss() },
                    modifier = Modifier.align(Alignment.BottomCenter)
                )
            }

            // Floating Top Banner/Toast for Video-to-MP3 Conversion Progress
            if (!isInPipMode) {
                AudioConversionTopToast(
                    conversionState = conversionState,
                    onCancel = { mediaViewModel.cancelConversion() },
                    modifier = Modifier.align(Alignment.TopCenter)
                )
            }
        }
    }

    // Modal File Info Sheet
    selectedMediaForInfo?.let { item ->
        MediaInfoBottomSheet(
            item = item,
            onDismiss = { selectedMediaForInfo = null }
        )
    }

    // Modal Playlist Picker Dialog
    selectedMediaForPlaylist?.let { item ->
        PlaylistPickerDialog(
            playlists = playlists,
            onDismiss = { selectedMediaForPlaylist = null },
            onSelectPlaylist = { playlistId ->
                mediaViewModel.addItemToPlaylist(playlistId, item.id)
                selectedMediaForPlaylist = null
            },
            onCreateNewPlaylist = { name ->
                mediaViewModel.createPlaylist(name)
            }
        )
    }

    // Modal Rename Media Dialog
    selectedMediaForRename?.let { item ->
        RenameMediaDialog(
            initialTitle = item.title,
            onDismiss = { selectedMediaForRename = null },
            onConfirm = { newTitle ->
                mediaViewModel.renameMediaItem(item, newTitle)
                selectedMediaForRename = null
            }
        )
    }
}
