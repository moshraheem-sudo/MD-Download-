package com.irq.torrent.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import com.irq.torrent.core.model.EngineBackendPreference
import com.irq.torrent.core.model.SessionHealthSnapshot
import com.irq.torrent.core.model.TorrentSessionConfig
import com.irq.torrent.storage.settings.AppLanguageMode
import com.irq.torrent.storage.settings.AppThemeMode
import com.irq.torrent.storage.settings.TorrentAppSettings
import com.irq.torrent.ui.R

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: TorrentAppSettings,
    sessionHealth: SessionHealthSnapshot,
    onUpdateSessionConfig: ((TorrentSessionConfig) -> TorrentSessionConfig) -> Unit,
    onSelectEngineBackend: (EngineBackendPreference) -> Unit,
    onSetCustomFolder: (String?, String?) -> Unit,
    onSetThemeMode: (AppThemeMode) -> Unit,
    onSetLanguageMode: (AppLanguageMode) -> Unit,
    defaultSaveFolderLabel: String? = null,
    modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val cfg = settings.sessionConfig

  var dlLimit by remember(cfg.downloadLimitKb) { mutableStateOf(cfg.downloadLimitKb.toString()) }
  var ulLimit by remember(cfg.uploadLimitKb) { mutableStateOf(cfg.uploadLimitKb.toString()) }
  var maxConn by remember(cfg.maxConnections) { mutableStateOf(cfg.maxConnections.toString()) }
  var maxActive by remember(cfg.maxActiveDownloads) { mutableStateOf(cfg.maxActiveDownloads.toString()) }
  var showLicensesDialog by remember { mutableStateOf(false) }

  val folderPicker =
      rememberLauncherForActivityResult(
          contract = ActivityResultContracts.OpenDocumentTree(),
          onResult = { uri ->
            if (uri != null) {
              runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
              }
              val name = DocumentFile.fromTreeUri(context, uri)?.name ?: uri.lastPathSegment
              onSetCustomFolder(uri.toString(), name)
            }
          },
      )

  Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().widthIn(max = 760.dp).testTag("settings_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      item {
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
          Column(
              modifier = Modifier.fillMaxWidth().padding(16.dp),
              verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Text(
                text = stringResource(R.string.settings_section_appearance),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(stringResource(R.string.settings_theme), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              listOf(
                      AppThemeMode.SYSTEM to R.string.theme_system,
                      AppThemeMode.LIGHT to R.string.theme_light,
                      AppThemeMode.DARK to R.string.theme_dark,
                  )
                  .forEach { (mode, labelRes) ->
                    FilterChip(
                        selected = settings.themeMode == mode,
                        onClick = { onSetThemeMode(mode) },
                        label = { Text(stringResource(labelRes)) },
                        modifier = Modifier.testTag("theme_${mode.name.lowercase()}"),
                    )
                  }
            }

            Text(stringResource(R.string.settings_language), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              listOf(
                      AppLanguageMode.SYSTEM to R.string.lang_system,
                      AppLanguageMode.ARABIC to R.string.lang_arabic,
                      AppLanguageMode.ENGLISH to R.string.lang_english,
                  )
                  .forEach { (mode, labelRes) ->
                    FilterChip(
                        selected = settings.languageMode == mode,
                        onClick = { onSetLanguageMode(mode) },
                        label = { Text(stringResource(labelRes)) },
                        modifier = Modifier.testTag("lang_${mode.name.lowercase()}"),
                    )
                  }
            }
          }
        }
      }

      item {
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
          Column(
              modifier = Modifier.fillMaxWidth().padding(16.dp),
              verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Text(
                text = stringResource(R.string.settings_section_engine),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              listOf(
                      EngineBackendPreference.AUTO_PREFER_RUST to R.string.engine_auto,
                      EngineBackendPreference.RUST_LIBRQBIT to R.string.engine_rust,
                      EngineBackendPreference.LEGACY_LIBTORRENT4J to R.string.engine_legacy,
                  )
                  .forEach { (pref, labelRes) ->
                    FilterChip(
                        selected = cfg.engineBackendPreference == pref,
                        onClick = { onSelectEngineBackend(pref) },
                        label = { Text(stringResource(labelRes)) },
                        modifier = Modifier.testTag("engine_${pref.name.lowercase()}"),
                    )
                  }
            }
            Text(
                text =
                    if (sessionHealth.rustNativeLoaded) stringResource(R.string.engine_rust_available)
                    else stringResource(R.string.engine_rust_fallback),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }

      item {
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
          Column(
              modifier = Modifier.fillMaxWidth().padding(16.dp),
              verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Text(
                text = stringResource(R.string.settings_section_storage),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text =
                    settings.customSaveDisplayName
                        ?: defaultSaveFolderLabel
                        ?: stringResource(R.string.settings_default_folder),
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Button(
                  onClick = { folderPicker.launch(null) },
                  modifier = Modifier.testTag("choose_folder_button"),
              ) {
                Text(stringResource(R.string.settings_choose_folder))
              }
              if (!settings.customSaveTreeUri.isNullOrBlank()) {
                OutlinedButton(onClick = { onSetCustomFolder(null, null) }) {
                  Text(stringResource(R.string.settings_reset_folder))
                }
              }
            }
          }
        }
      }

      item {
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
          Column(
              modifier = Modifier.fillMaxWidth().padding(16.dp),
              verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Text(
                text = stringResource(R.string.settings_section_limits),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            OutlinedTextField(
                value = dlLimit,
                onValueChange = { dlLimit = it.filter(Char::isDigit) },
                label = { Text(stringResource(R.string.settings_dl_limit)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            OutlinedTextField(
                value = ulLimit,
                onValueChange = { ulLimit = it.filter(Char::isDigit) },
                label = { Text(stringResource(R.string.settings_ul_limit)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            OutlinedTextField(
                value = maxConn,
                onValueChange = { maxConn = it.filter(Char::isDigit) },
                label = { Text(stringResource(R.string.settings_max_conn)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            OutlinedTextField(
                value = maxActive,
                onValueChange = { maxActive = it.filter(Char::isDigit) },
                label = { Text(stringResource(R.string.settings_max_active)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            Button(
                onClick = {
                  onUpdateSessionConfig {
                    it.copy(
                        downloadLimitKb = dlLimit.toIntOrNull() ?: 0,
                        uploadLimitKb = ulLimit.toIntOrNull() ?: 0,
                        maxConnections = (maxConn.toIntOrNull() ?: 200).coerceIn(20, 2000),
                        maxActiveDownloads = (maxActive.toIntOrNull() ?: 3).coerceIn(1, 20),
                    )
                  }
                },
                modifier = Modifier.align(Alignment.End).testTag("save_limits_button"),
            ) {
              Text(stringResource(R.string.save))
            }
          }
        }
      }

      item {
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
          Column(
              modifier = Modifier.fillMaxWidth().padding(16.dp),
              verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Text(
                text = stringResource(R.string.settings_section_protocols),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            SettingSwitchRow(stringResource(R.string.settings_dht), cfg.dhtEnabled) { v ->
              onUpdateSessionConfig { it.copy(dhtEnabled = v) }
            }
            SettingSwitchRow(stringResource(R.string.settings_pex), cfg.pexEnabled) { v ->
              onUpdateSessionConfig { it.copy(pexEnabled = v) }
            }
            SettingSwitchRow(stringResource(R.string.settings_lsd), cfg.lsdEnabled) { v ->
              onUpdateSessionConfig { it.copy(lsdEnabled = v) }
            }
            SettingSwitchRow(stringResource(R.string.settings_utp), cfg.utpEnabled) { v ->
              onUpdateSessionConfig { it.copy(utpEnabled = v) }
            }
            SettingSwitchRow(stringResource(R.string.settings_tcp), cfg.tcpEnabled) { v ->
              onUpdateSessionConfig { it.copy(tcpEnabled = v) }
            }
            SettingSwitchRow(stringResource(R.string.settings_ipv6), cfg.ipv6Enabled) { v ->
              onUpdateSessionConfig { it.copy(ipv6Enabled = v) }
            }
          }
        }
      }

      item {
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
          Column(
              modifier = Modifier.fillMaxWidth().padding(16.dp),
              verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Text(
                text = stringResource(R.string.settings_section_seeding),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            SettingSwitchRow(stringResource(R.string.settings_stop_seeding), cfg.stopSeedingOnComplete) { v ->
              onUpdateSessionConfig { it.copy(stopSeedingOnComplete = v) }
            }
            SettingSwitchRow(stringResource(R.string.settings_auto_boot), cfg.autoResumeOnBoot) { v ->
              onUpdateSessionConfig { it.copy(autoResumeOnBoot = v) }
            }
          }
        }
      }

      item {
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
          Column(
              modifier = Modifier.fillMaxWidth().padding(16.dp),
              verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Text(
                text = stringResource(R.string.settings_section_about),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = stringResource(R.string.settings_engine_info),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = { showLicensesDialog = true },
                modifier = Modifier.testTag("open_licenses_button"),
            ) {
              Text(stringResource(R.string.settings_licenses_button))
            }
          }
        }
        Spacer(Modifier.height(24.dp))
      }
    }
  }

  if (showLicensesDialog) {
    AlertDialog(
        onDismissRequest = { showLicensesDialog = false },
        title = { Text(stringResource(R.string.licenses_dialog_title)) },
        text = {
          Text(
              text = stringResource(R.string.licenses_dialog_body),
              style = MaterialTheme.typography.bodyMedium,
          )
        },
        confirmButton = {
          TextButton(
              onClick = { showLicensesDialog = false },
              modifier = Modifier.testTag("close_licenses_dialog"),
          ) {
            Text(stringResource(R.string.close))
          }
        },
    )
  }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
  Row(
      modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(text = title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
    Switch(checked = checked, onCheckedChange = onCheckedChange)
  }
}
