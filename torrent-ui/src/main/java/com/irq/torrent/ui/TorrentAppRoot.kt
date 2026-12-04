package com.irq.torrent.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.irq.torrent.core.model.TorrentStatus
import com.irq.torrent.service.TorrentModuleContainer
import com.irq.torrent.ui.screens.AddTorrentScreen
import com.irq.torrent.ui.screens.CompletedScreen
import com.irq.torrent.ui.screens.DownloadsScreen
import com.irq.torrent.ui.screens.SettingsScreen
import com.irq.torrent.ui.screens.TorrentDetailScreen
import com.irq.torrent.ui.theme.TorrentTheme
import com.irq.torrent.ui.viewmodel.TorrentViewModel
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable object DownloadsRoute
@Serializable object CompletedRoute
@Serializable object AddTorrentRoute
@Serializable object SettingsRoute
@Serializable data class DetailRoute(val infoHash: String, val initialTab: Int = 0)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TorrentAppRoot(
    container: TorrentModuleContainer,
    incomingUri: Uri? = null,
    onConsumeIncomingUri: () -> Unit = {},
    embeddedInHost: Boolean = false,
) {
  val vm: TorrentViewModel = viewModel(factory = TorrentViewModel.Factory(container))
  val settings by vm.settings.collectAsStateWithLifecycle()

  @Composable
  fun HostOrTorrentTheme(content: @Composable () -> Unit) {
    if (embeddedInHost) {
      content()
    } else {
      TorrentTheme(
          themeMode = settings.themeMode,
          languageMode = settings.languageMode,
      ) {
        content()
      }
    }
  }

  HostOrTorrentTheme {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDest = backStackEntry?.destination
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current

    val downloadTasks by vm.filteredDownloadTasks.collectAsStateWithLifecycle()
    val completedTasks by vm.completedTasks.collectAsStateWithLifecycle()
    val sessionHealth by vm.sessionHealth.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val addState by vm.addState.collectAsStateWithLifecycle()

    LaunchedEffect(incomingUri) {
      if (incomingUri != null) {
        vm.clearAddState()
        val raw = incomingUri.toString()
        if (raw.startsWith("magnet:", ignoreCase = true)) {
          vm.updateAddInput(raw)
          vm.fetchMetadataFromInput()
        } else {
          vm.importTorrentFile(incomingUri)
        }
        navController.navigate(AddTorrentRoute)
        onConsumeIncomingUri()
      }
    }

    val isDetailRoute = currentDest?.hasRoute<DetailRoute>() == true
    val showChrome = !isDetailRoute

    val navItems =
        listOf(
            Triple(DownloadsRoute, R.string.nav_downloads, Icons.Default.Download),
            Triple(CompletedRoute, R.string.nav_completed, Icons.Default.CheckCircle),
            Triple(AddTorrentRoute, R.string.nav_add, Icons.Default.Add),
            Triple(SettingsRoute, R.string.nav_settings, Icons.Default.Settings),
        )

    fun showMessage(msg: String) {
      coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
    }

    fun copyToClipboard(label: String, text: String, feedbackMsg: String) {
      val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
      cm.setPrimaryClip(ClipData.newPlainText(label, text))
      showMessage(feedbackMsg)
    }

    val openFailedMsg = stringResource(R.string.msg_open_failed)
    val locFailedMsg = stringResource(R.string.msg_location_failed)
    val pathCopiedMsg = stringResource(R.string.msg_path_copied)
    val hashCopiedMsg = stringResource(R.string.msg_hash_copied)
    val reportCopiedMsg = stringResource(R.string.msg_report_copied)

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
      val useRail = maxWidth >= 680.dp

      Scaffold(
          contentWindowInsets = WindowInsets(0, 0, 0, 0),
          snackbarHost = { SnackbarHost(snackbarHostState) },
          topBar = {
            if (showChrome) {
              if (embeddedInHost) {
                val selectedTabIdx = when {
                  currentDest?.hasRoute<CompletedRoute>() == true -> 1
                  currentDest?.hasRoute<AddTorrentRoute>() == true -> 2
                  currentDest?.hasRoute<SettingsRoute>() == true -> 3
                  else -> 0
                }
                SecondaryTabRow(
                    selectedTabIndex = selectedTabIdx,
                    modifier = Modifier.fillMaxWidth()
                ) {
                  navItems.forEachIndexed { idx, (route, labelRes, _) ->
                    Tab(
                        selected = selectedTabIdx == idx,
                        onClick = {
                          if (route == AddTorrentRoute) vm.clearAddState()
                          navController.navigate(route) {
                            popUpTo(DownloadsRoute) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                          }
                        },
                        text = {
                          Text(
                              text = stringResource(labelRes),
                              maxLines = 1,
                              softWrap = false,
                              overflow = TextOverflow.Ellipsis,
                              fontSize = if (route == SettingsRoute) 9.sp else 11.sp
                          )
                        },
                        modifier = Modifier.testTag("nav_${route::class.simpleName}")
                    )
                  }
                }
              } else {
                val titleRes =
                    when {
                      currentDest?.hasRoute<CompletedRoute>() == true -> R.string.completed_title
                      currentDest?.hasRoute<AddTorrentRoute>() == true -> R.string.add_torrent_title
                      currentDest?.hasRoute<SettingsRoute>() == true -> R.string.settings_title
                      else -> R.string.downloads_title
                    }
                TopAppBar(title = { Text(stringResource(titleRes)) })
              }
            }
          },
          floatingActionButton = {
            if (currentDest?.hasRoute<DownloadsRoute>() == true) {
              FloatingActionButton(
                  onClick = {
                    vm.clearAddState()
                    navController.navigate(AddTorrentRoute)
                  },
                  modifier = Modifier.testTag("fab_add_torrent"),
              ) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.add_torrent_title))
              }
            }
          },
          bottomBar = {
            if (showChrome && !useRail && !embeddedInHost) {
              NavigationBar {
                navItems.forEach { (route, labelRes, icon) ->
                  val selected = currentDest?.hasRoute(route::class) == true
                  NavigationBarItem(
                      selected = selected,
                      onClick = {
                        if (route == AddTorrentRoute) vm.clearAddState()
                        navController.navigate(route) {
                          popUpTo(DownloadsRoute) { saveState = true }
                          launchSingleTop = true
                          restoreState = true
                        }
                      },
                      icon = { Icon(icon, contentDescription = stringResource(labelRes)) },
                      label = { Text(stringResource(labelRes)) },
                      modifier = Modifier.testTag("nav_${route::class.simpleName}"),
                  )
                }
              }
            }
          },
      ) { innerPadding ->
        Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
          if (showChrome && useRail && !embeddedInHost) {
            NavigationRail {
              navItems.forEach { (route, labelRes, icon) ->
                val selected = currentDest?.hasRoute(route::class) == true
                NavigationRailItem(
                    selected = selected,
                    onClick = {
                      if (route == AddTorrentRoute) vm.clearAddState()
                      navController.navigate(route) {
                        popUpTo(DownloadsRoute) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                      }
                    },
                    icon = { Icon(icon, contentDescription = stringResource(labelRes)) },
                    label = { Text(stringResource(labelRes)) },
                )
              }
            }
          }

          NavHost(
              navController = navController,
              startDestination = DownloadsRoute,
              modifier = Modifier.weight(1f).fillMaxSize(),
          ) {
            composable<DownloadsRoute> {
              DownloadsScreen(
                  tasks = downloadTasks,
                  sessionHealth = sessionHealth,
                  selectedFilter = filter,
                  onSelectFilter = vm::setFilter,
                  onPauseAll = vm::pauseAll,
                  onResumeAll = vm::resumeAll,
                  onTogglePause = { task ->
                    if (task.status.isActiveTransfer) vm.pauseTorrent(task.infoHash)
                    else vm.resumeTorrent(task.infoHash)
                  },
                  onOpenLocation = { task ->
                    if (!vm.openTaskLocation(task)) showMessage(locFailedMsg)
                  },
                  onOpenDetails = { task -> navController.navigate(DetailRoute(task.infoHash, 0)) },
                  onDeleteTask = { task, deleteFiles -> vm.deleteTorrent(task.infoHash, deleteFiles) },
                  onNavigateAdd = {
                    vm.clearAddState()
                    navController.navigate(AddTorrentRoute)
                  },
                  onOpenTechnicalDetails = { task ->
                    navController.navigate(DetailRoute(task.infoHash, initialTab = 3))
                  },
                  onCopyDiagnostics = { task ->
                    val report = vm.exportDiagnosticReport(task.infoHash)
                    copyToClipboard("Diagnostics", report, reportCopiedMsg)
                  },
              )
            }

            composable<CompletedRoute> {
              CompletedScreen(
                  completedTasks = completedTasks,
                  onOpenFile = { task -> if (!vm.openTaskFile(task)) showMessage(openFailedMsg) },
                  onOpenLocation = { task ->
                    if (!vm.openTaskLocation(task)) showMessage(locFailedMsg)
                  },
                  onShareFile = { task -> if (!vm.shareTaskFile(task)) showMessage(openFailedMsg) },
                  onCopyPath = { task ->
                    copyToClipboard("Path", vm.getCopyablePath(task), pathCopiedMsg)
                  },
                  onToggleSeeding = { task, enable -> vm.toggleSeeding(task.infoHash, enable) },
                  onOpenDetails = { task -> navController.navigate(DetailRoute(task.infoHash)) },
                  onDeleteTask = { task, deleteFiles -> vm.deleteTorrent(task.infoHash, deleteFiles) },
                  defaultSaveFolderLabel = container.hostConfig.defaultPublicDisplayRoot(),
              )
            }

            composable<AddTorrentRoute> {
              AddTorrentScreen(
                  state = addState,
                  saveDestinationLabel =
                      settings.customSaveDisplayName ?: container.hostConfig.defaultPublicDisplayRoot(),
                  onInputChanged = vm::updateAddInput,
                  onImportFileUri = vm::importTorrentFile,
                  onFetchMetadata = vm::fetchMetadataFromInput,
                  onQuickStartMagnet = vm::quickStartMagnet,
                  onSelectAllFiles = vm::selectAllPreviewFiles,
                  onSetFilePriority = vm::setPreviewFilePriority,
                  onToggleSequential = vm::setPreviewSequential,
                  onStartDownload = vm::startPreviewDownload,
                  onDoneNavigateBack = {
                    vm.clearAddState()
                    navController.navigate(DownloadsRoute) {
                      popUpTo(DownloadsRoute) { inclusive = true }
                    }
                  },
                  onCancelPreview = vm::cancelMetadataPreview,
                  onRetryPreview = vm::retryMetadataPreview,
                  onCopyPreviewDiagnostics = {
                    copyToClipboard(
                        "Preview Diagnostics",
                        vm.exportPreviewDiagnostics(),
                        reportCopiedMsg,
                    )
                  },
              )
            }

            composable<SettingsRoute> {
              SettingsScreen(
                  settings = settings,
                  sessionHealth = sessionHealth,
                  onUpdateSessionConfig = vm::updateSessionConfig,
                  onSelectEngineBackend = vm::setEngineBackendPreference,
                  onSetCustomFolder = vm::setCustomSaveFolder,
                  onSetThemeMode = vm::setThemeMode,
                  onSetLanguageMode = vm::setLanguageMode,
                  defaultSaveFolderLabel =
                      if (container.hostConfig.publicDownloadSubfolder != "IRQ Torrent") {
                        "Public: ${container.hostConfig.defaultPublicDisplayRoot()}"
                      } else {
                        null
                      },
              )
            }

            composable<DetailRoute> { entry ->
              val route = entry.toRoute<DetailRoute>()
              val task by
                  remember(route.infoHash) { vm.observeTask(route.infoHash) }
                      .collectAsStateWithLifecycle()
              val diagnostics by
                  remember(route.infoHash) { vm.observeDiagnostics(route.infoHash) }
                      .collectAsStateWithLifecycle()
              val trackers by
                  remember(route.infoHash) { vm.observeLiveTrackers(route.infoHash) }
                      .collectAsStateWithLifecycle()
              val peers by
                  remember(route.infoHash) { vm.observeLivePeers(route.infoHash) }
                      .collectAsStateWithLifecycle()

              TorrentDetailScreen(
                  task = task,
                  diagnostics = diagnostics,
                  trackers = trackers,
                  peers = peers,
                  onBack = { navController.popBackStack() },
                  onTogglePause = { t ->
                    if (t.status.isActiveTransfer) vm.pauseTorrent(t.infoHash)
                    else vm.resumeTorrent(t.infoHash)
                  },
                  onRestartTask = vm::restartTorrent,
                  onForceRecheck = vm::forceRecheck,
                  onForceReannounce = vm::forceReannounce,
                  onAddTracker = vm::addTracker,
                  onSetFilePriorities = vm::setFilePriorities,
                  onToggleSequential = vm::setSequentialDownload,
                  onSetSpeedLimits = vm::setTorrentSpeedLimits,
                  onOpenLocation = { t -> if (!vm.openTaskLocation(t)) showMessage(locFailedMsg) },
                  onCopyHash = { hash -> copyToClipboard("InfoHash", hash, hashCopiedMsg) },
                  onCopyReport = {
                    val report = vm.exportDiagnosticReport(route.infoHash)
                    copyToClipboard("Diagnostics", report, reportCopiedMsg)
                  },
                  onShareReport = {
                    val report = vm.exportDiagnosticReport(route.infoHash)
                    val intent =
                        Intent(Intent.ACTION_SEND).apply {
                          type = "text/plain"
                          putExtra(Intent.EXTRA_TEXT, report)
                        }
                    context.startActivity(Intent.createChooser(intent, null))
                  },
                  initialTab = route.initialTab,
              )
            }
          }
        }
      }
    }
  }
}
