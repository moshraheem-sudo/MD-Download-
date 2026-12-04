package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Brightness4
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.theme.CyanStream
import com.example.ui.theme.PurplePrimaryDark
import com.example.ui.viewmodel.MediaFlowViewModel

@Composable
fun SettingsScreen(
    viewModel: MediaFlowViewModel,
    modifier: Modifier = Modifier,
    torrentViewModel: com.example.engine.torrent.TorrentViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
) {
    val context = LocalContext.current
    val currentLang by viewModel.selectedLanguage.collectAsState()
    val themeMode by viewModel.themeMode.collectAsState()
    val maxConcurrency by viewModel.maxConcurrency.collectAsState()
    val facebookEngineEnabled by viewModel.facebookEngineEnabled.collectAsState()
    val okRuEngineEnabled by viewModel.okRuEngineEnabled.collectAsState()
    val dailymotionEngineEnabled by viewModel.dailymotionEngineEnabled.collectAsState()
    val storageInfo by viewModel.storageInfo.collectAsState()
    val torrentSettings by torrentViewModel.settings.collectAsState()
    val latestDownloadDiagnostics by com.example.engine.downloader.DownloadDiagnosticsStore.latest.collectAsState()
    var torrentEngineEnabled by remember { mutableStateOf(com.example.util.FeatureFlags.isTorrentEngineEnabled(context)) }
    var youtubeDownloadMode by remember {
        mutableStateOf(com.example.engine.downloader.YouTubeDownloadSettings.getMode(context))
    }

    var showClearConfirmDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp),
        contentPadding = PaddingValues(top = 0.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Title
        item {
            Text(
                text = stringResource(R.string.settings_title),
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp),
                fontWeight = FontWeight.Bold
            )
        }

        // Section: General Preferences (Grouped & Compact)
        item {
            SettingsSectionHeader(title = stringResource(R.string.section_general))
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    // Language Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Language,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.setting_language),
                                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp),
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = currentLang == "en",
                                onClick = { viewModel.setLanguage("en") },
                                label = {
                                    Text(
                                        stringResource(R.string.lang_english),
                                        fontSize = 11.5.sp,
                                        maxLines = 1
                                    )
                                },
                                modifier = Modifier
                                    .height(30.dp)
                                    .testTag("lang_en_chip")
                            )
                            FilterChip(
                                selected = currentLang == "ar",
                                onClick = { viewModel.setLanguage("ar") },
                                label = {
                                    Text(
                                        stringResource(R.string.lang_arabic),
                                        fontSize = 11.5.sp,
                                        maxLines = 1
                                    )
                                },
                                modifier = Modifier
                                    .height(30.dp)
                                    .testTag("lang_ar_chip")
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                    // Theme Row
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Brightness4,
                                contentDescription = null,
                                tint = CyanStream,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.setting_theme),
                                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp),
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilterChip(
                                selected = themeMode == "dark",
                                onClick = { viewModel.setThemeMode("dark") },
                                label = {
                                    Text(
                                        stringResource(R.string.theme_dark),
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(30.dp)
                                    .testTag("theme_dark_chip")
                            )
                            FilterChip(
                                selected = themeMode == "light",
                                onClick = { viewModel.setThemeMode("light") },
                                label = {
                                    Text(
                                        stringResource(R.string.theme_light),
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(30.dp)
                                    .testTag("theme_light_chip")
                            )
                            FilterChip(
                                selected = themeMode == "system",
                                onClick = { viewModel.setThemeMode("system") },
                                label = {
                                    Text(
                                        stringResource(R.string.theme_system),
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(30.dp)
                                    .testTag("theme_system_chip")
                            )
                        }
                    }
                    Text(
                        text = "الاستخراج: yt-dlp • تنزيل YouTube: ${youtubeDownloadMode.name} • الاحتياطي: yt-dlp عند عدم دعم البروتوكول",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    latestDownloadDiagnostics?.let { latest ->
                        Text(
                            text = "آخر نتيجة تنزيل: ${latest.downloadEngine} / ${latest.result}" +
                                (latest.failureReason?.let { " • السبب: $it" } ?: ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (latest.result == "FAILED") MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Section: Download Engine (Grouped & Compact)
        item {
            SettingsSectionHeader(title = "التنزيلات")
        }

        item {
            var saveLoginEnabled by remember {
                mutableStateOf(com.example.util.BrowserSessionManager.isSaveLoginEnabled)
            }
            var sessionTick by remember { mutableIntStateOf(0) }
            val activeSessionsCount = remember(sessionTick, saveLoginEnabled) {
                com.example.util.BrowserSessionManager.getSupportedPlatformStates().count { it.isLoggedIn }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    // Max Concurrency Stepper Row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Speed,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Column {
                                Text(
                                    text = stringResource(R.string.setting_concurrency),
                                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.5.sp),
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = stringResource(R.string.tasks_unit, maxConcurrency),
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { if (maxConcurrency > 1) viewModel.setMaxConcurrency(maxConcurrency - 1) },
                                enabled = maxConcurrency > 1,
                                modifier = Modifier
                                    .size(30.dp)
                                    .testTag("decrease_concurrency_btn")
                            ) {
                                Icon(Icons.Default.Remove, contentDescription = "Decrease", modifier = Modifier.size(16.dp))
                            }

                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Text(
                                    text = maxConcurrency.toString(),
                                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp),
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp)
                                )
                            }

                            IconButton(
                                onClick = { if (maxConcurrency < 5) viewModel.setMaxConcurrency(maxConcurrency + 1) },
                                enabled = maxConcurrency < 5,
                                modifier = Modifier
                                    .size(30.dp)
                                    .testTag("increase_concurrency_btn")
                            ) {
                                Icon(Icons.Default.Add, contentDescription = "Increase", modifier = Modifier.size(16.dp))
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                    SettingsSectionHeader(title = "المحركات الأصلية")
                    // Facebook Engine Toggle
                    CompactEngineSwitchRow(
                        title = stringResource(R.string.setting_facebook_engine),
                        subtitle = stringResource(R.string.setting_facebook_engine_desc),
                        checked = facebookEngineEnabled,
                        onCheckedChange = { viewModel.setFacebookEngineEnabled(it) },
                        rowTag = "settings_facebook_engine_card",
                        switchTag = "facebook_engine_switch"
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                    // OK.ru Engine Toggle
                    CompactEngineSwitchRow(
                        title = stringResource(R.string.setting_okru_engine),
                        subtitle = stringResource(R.string.setting_okru_engine_desc),
                        checked = okRuEngineEnabled,
                        onCheckedChange = { viewModel.setOkRuEngineEnabled(it) },
                        rowTag = "settings_okru_engine_card",
                        switchTag = "okru_engine_switch"
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                    // Dailymotion Engine Toggle
                    CompactEngineSwitchRow(
                        title = stringResource(R.string.setting_dailymotion_engine),
                        subtitle = stringResource(R.string.setting_dailymotion_engine_desc),
                        checked = dailymotionEngineEnabled,
                        onCheckedChange = { viewModel.setDailymotionEngineEnabled(it) },
                        rowTag = "settings_dailymotion_engine_card",
                        switchTag = "dailymotion_engine_switch"
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                    SettingsSectionHeader(title = "المتصفح والجلسات")
                    TextButton(onClick = { viewModel.openInBrowser(com.example.util.BrowserSessionManager.getLastBrowserUrl(context).ifBlank { "https://www.tiktok.com/login" }) }) { Text("فتح المتصفح وإدارة الجلسات") }
                    // Browser Login Session Persistence Row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_browser_session_card")
                            .padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.VerifiedUser,
                                contentDescription = null,
                                tint = Color(0xFF10B981),
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Column {
                                Text(
                                    text = stringResource(R.string.browser_session_dialog_title),
                                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.5.sp),
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = stringResource(R.string.browser_auto_save_login) + " ($activeSessionsCount)",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Switch(
                            checked = saveLoginEnabled,
                            onCheckedChange = { enabled ->
                                saveLoginEnabled = enabled
                                com.example.util.BrowserSessionManager.setSaveLoginEnabled(context, enabled)
                                sessionTick++
                            },
                            modifier = Modifier.scale(0.82f)
                        )
                    }
                }
            }
        }

        // Section: BitTorrent P2P Settings (Compact & Modular)
        item {
            SettingsSectionHeader(title = stringResource(R.string.section_torrent))
        }

        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_torrent_card"),
                shape = RoundedCornerShape(10.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    CompactEngineSwitchRow(
                        title = stringResource(R.string.setting_torrent_engine),
                        subtitle = stringResource(R.string.setting_torrent_engine_desc),
                        checked = torrentEngineEnabled,
                        onCheckedChange = { enabled ->
                            torrentEngineEnabled = enabled
                            com.example.util.FeatureFlags.setTorrentEngineEnabled(context, enabled)
                        },
                        rowTag = "torrent_engine_row",
                        switchTag = "torrent_engine_switch"
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    CompactEngineSwitchRow(
                        title = stringResource(R.string.setting_torrent_wifi_only),
                        subtitle = "منع استهلاك بيانات الهاتف",
                        checked = torrentSettings.wifiOnly,
                        onCheckedChange = { v -> torrentViewModel.updateSettings { it.copy(wifiOnly = v) } },
                        rowTag = "torrent_wifi_row",
                        switchTag = "torrent_wifi_switch"
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    CompactEngineSwitchRow(
                        title = stringResource(R.string.setting_torrent_dht),
                        subtitle = "اكتشاف الأقران بدون متتبع",
                        checked = torrentSettings.dhtEnabled,
                        onCheckedChange = { v -> torrentViewModel.updateSettings { it.copy(dhtEnabled = v) } },
                        rowTag = "torrent_dht_row",
                        switchTag = "torrent_dht_switch"
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    CompactEngineSwitchRow(
                        title = stringResource(R.string.setting_torrent_pex),
                        subtitle = "تبادل الأقران Peer Exchange",
                        checked = torrentSettings.pexEnabled,
                        onCheckedChange = { v -> torrentViewModel.updateSettings { it.copy(pexEnabled = v) } },
                        rowTag = "torrent_pex_row",
                        switchTag = "torrent_pex_switch"
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    CompactEngineSwitchRow(
                        title = stringResource(R.string.setting_torrent_seed),
                        subtitle = "إيقاف الرفع تلقائياً عند 100% إذا كان معطلاً",
                        checked = torrentSettings.seedAfterComplete,
                        onCheckedChange = { v -> torrentViewModel.updateSettings { it.copy(seedAfterComplete = v) } },
                        rowTag = "torrent_seed_row",
                        switchTag = "torrent_seed_switch"
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    CompactEngineSwitchRow(
                        title = stringResource(R.string.setting_torrent_auto_resume),
                        subtitle = "استئناف التورنتات النشطة تلقائياً",
                        checked = torrentSettings.autoResumeOnStart,
                        onCheckedChange = { v -> torrentViewModel.updateSettings { it.copy(autoResumeOnStart = v) } },
                        rowTag = "torrent_autoresume_row",
                        switchTag = "torrent_autoresume_switch"
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    CompactEngineSwitchRow(
                        title = stringResource(R.string.setting_torrent_low_battery),
                        subtitle = "السماح بالتحميل عند بطارية <= 15%",
                        checked = torrentSettings.downloadOnLowBattery,
                        onCheckedChange = { v -> torrentViewModel.updateSettings { it.copy(downloadOnLowBattery = v) } },
                        rowTag = "torrent_battery_row",
                        switchTag = "torrent_battery_switch"
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                    // Speed limits & concurrency compact info + steppers
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val dlLabel = if (torrentSettings.maxDownloadRateKbps == 0) "غير محدود" else "${torrentSettings.maxDownloadRateKbps} KB/s"
                        val ulLabel = if (torrentSettings.maxUploadRateKbps == 0) "غير محدود" else "${torrentSettings.maxUploadRateKbps} KB/s"
                        Text(
                            text = "الحد: ↓ $dlLabel | ↑ $ulLabel | مهام: ${torrentSettings.maxActiveDownloads}",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = {
                                val nextDl = when (torrentSettings.maxDownloadRateKbps) {
                                    0 -> 2048
                                    2048 -> 1024
                                    1024 -> 512
                                    else -> 0
                                }
                                torrentViewModel.updateSettings { it.copy(maxDownloadRateKbps = nextDl) }
                            },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text("تغيير السرعة", fontSize = 10.5.sp)
                        }
                    }

                    Text(
                        text = stringResource(R.string.setting_torrent_upload_notice),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        // Section: Multi-Engine Management Center
        item {
            SettingsSectionHeader(title = "مركز إدارة المحركات")
        }

        item {
            val fallbackEnabled by com.example.engine.extractor.multi.MultiEngineCoordinator.fallbackEnabled.collectAsState()
            val engineRecords by com.example.engine.extractor.multi.MultiEngineCoordinator.records.collectAsState()
            var showEngineCenterDialog by remember { mutableStateOf(false) }

            androidx.compose.runtime.LaunchedEffect(Unit) {
                com.example.engine.extractor.multi.MultiEngineCoordinator.init(context)
            }

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_engine_center_card"),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CompactEngineSwitchRow(
                        title = "تفعيل المحرك الاحتياطي (Level-2 Fallback)",
                        subtitle = "تشغيل YtDlpFallbackEngine تلقائياً عند تعطل المحرك الأساسي (${com.example.engine.extractor.multi.YtDlpFallbackEngine.ENGINE_VERSION})",
                        checked = fallbackEnabled,
                        onCheckedChange = { enabled ->
                            com.example.engine.extractor.multi.MultiEngineCoordinator.setFallbackEnabled(context, enabled)
                        },
                        rowTag = "engine_fallback_row",
                        switchTag = "engine_fallback_switch"
                    )

                    Text(
                        text = "محرك تنزيل YouTube",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        listOf(
                            com.example.engine.downloader.YouTubeDownloadMode.AUTOMATIC to "تلقائي",
                            com.example.engine.downloader.YouTubeDownloadMode.NATIVE to "Native",
                            com.example.engine.downloader.YouTubeDownloadMode.YT_DLP to "yt-dlp"
                        ).forEach { (mode, label) ->
                            FilterChip(
                                selected = youtubeDownloadMode == mode,
                                onClick = {
                                    youtubeDownloadMode = mode
                                    com.example.engine.downloader.YouTubeDownloadSettings.setMode(context, mode)
                                },
                                label = { Text(label, fontSize = 10.5.sp) },
                                modifier = Modifier.testTag("youtube_download_engine_${mode.name.lowercase()}")
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "yt-dlp: " + com.example.engine.extractor.multi.YtDlpFallbackEngine.getStatusSummary() +
                                " • " + com.example.engine.extractor.multi.YtDlpFallbackEngine.getVersionSummary() +
                                " • FFmpeg: " + com.example.engine.extractor.multi.YtDlpFallbackEngine.getFfmpegStatus(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = { showEngineCenterDialog = true },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text("عرض حالة المحركات (${engineRecords.size})", fontSize = 11.sp)
                        }
                    }
                }
            }

            if (showEngineCenterDialog) {
                AlertDialog(
                    onDismissRequest = { showEngineCenterDialog = false },
                    title = {
                        Text("مركز إدارة المحركات", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    },
                    text = {
                        androidx.compose.foundation.lazy.LazyColumn(
                            modifier = Modifier.fillMaxWidth().height(360.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(engineRecords.size) { idx ->
                                val rec = engineRecords[idx]
                                val lastOk = if (rec.lastSuccessAtMs > 0L) {
                                    java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date(rec.lastSuccessAtMs))
                                } else {
                                    "لم يُختبر بعد"
                                }
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(rec.platform, fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                                        Text("الأساسي: ${rec.primaryEngine}", fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text("الاحتياطي: ${rec.fallbackEngine} (${if (rec.fallbackEnabled) "مفعل" else "معطل"})", fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text("الإصدار: ${rec.version} | آخر نجاح: $lastOk", fontSize = 10.sp, color = MaterialTheme.colorScheme.primary)
                                        if (!rec.lastFailureReason.isNullOrBlank()) {
                                            Text("آخر فشل: ${rec.lastFailureReason}", fontSize = 10.sp, color = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { showEngineCenterDialog = false }) {
                            Text("إغلاق")
                        }
                    }
                )
            }
        }

        // Section: Storage & Data
        item {
            SettingsSectionHeader(title = stringResource(R.string.section_storage))
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.SdStorage,
                                contentDescription = null,
                                tint = CyanStream,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.storage_device),
                                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.5.sp),
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        Text(
                            text = "${storageInfo.freeFormatted} " + stringResource(R.string.storage_free_suffix),
                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.5.sp),
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    LinearProgressIndicator(
                        progress = { storageInfo.usedPercent / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant
                    )

                    Spacer(modifier = Modifier.height(5.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.storage_used_label) + " ${storageInfo.usedPercent}%",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = stringResource(R.string.storage_total_label) + " ${storageInfo.totalFormatted}",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Folder,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = stringResource(R.string.storage_default_path),
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedButton(
                        onClick = { showClearConfirmDialog = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(36.dp)
                            .testTag("clear_history_button"),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        )
                    ) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            stringResource(R.string.btn_clear_history),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // Section: About
        item {
            SettingsSectionHeader(title = stringResource(R.string.section_about))
        }

        item {
            Card(modifier = Modifier.fillMaxWidth().testTag("about_card"), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    androidx.compose.foundation.Image(painter = androidx.compose.ui.res.painterResource(R.drawable.ic_app_icon_art),
                        contentDescription = "شعار IRQ Download", modifier = Modifier.size(72.dp).clip(RoundedCornerShape(16.dp)))
                    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    Text("إدارة وتنزيل الوسائط والتورنت", modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    Text("الإصدار " + com.example.BuildConfig.VERSION_NAME,
                        modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    Text("تصميم وتطوير:", textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    Text("المهندس محمد شهيد الأعاجيبي", modifier = Modifier.fillMaxWidth().testTag("developer_credit"),
                        style = MaterialTheme.typography.titleMedium.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Rtl),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center, softWrap = true)
                    Text("جميع الحقوق محفوظة © 2026", modifier = Modifier.fillMaxWidth(),
                        style = MaterialTheme.typography.bodySmall, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
        }
    }

    // Confirmation Dialog for Clearing History
    if (showClearConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showClearConfirmDialog = false },
            title = { Text(stringResource(R.string.btn_clear_history)) },
            text = { Text(stringResource(R.string.dialog_clear_confirm)) },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.clearAllHistory()
                        showClearConfirmDialog = false
                        Toast.makeText(context, context.getString(R.string.toast_history_cleared), Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text(stringResource(R.string.dialog_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirmDialog = false }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            }
        )
    }
}

@Composable
private fun CompactEngineSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    rowTag: String,
    switchTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(rowTag)
            .padding(vertical = 0.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(4.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier
                .height(28.dp)
                .scale(0.76f)
                .testTag(switchTag)
        )
    }
}

@Composable
fun SettingsSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium.copy(
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp
        ),
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 0.dp, start = 2.dp)
    )
}
