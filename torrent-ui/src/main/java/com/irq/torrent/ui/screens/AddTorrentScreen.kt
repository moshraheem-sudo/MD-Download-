package com.irq.torrent.ui.screens

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.irq.torrent.core.model.FilePriority
import com.irq.torrent.core.util.MagnetUriParser
import com.irq.torrent.ui.R
import com.irq.torrent.ui.components.TorrentFormatters
import com.irq.torrent.ui.theme.TorrentPalette
import com.irq.torrent.ui.viewmodel.AddTorrentUiState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddTorrentScreen(
    state: AddTorrentUiState,
    saveDestinationLabel: String,
    onInputChanged: (String) -> Unit,
    onImportFileUri: (Uri) -> Unit,
    onFetchMetadata: () -> Unit,
    onQuickStartMagnet: () -> Unit,
    onSelectAllFiles: (Boolean) -> Unit,
    onSetFilePriority: (Int, FilePriority) -> Unit,
    onToggleSequential: (Boolean) -> Unit,
    onStartDownload: () -> Unit,
    onDoneNavigateBack: () -> Unit,
    onCancelPreview: () -> Unit = {},
    onRetryPreview: () -> Unit = {},
    onCopyPreviewDiagnostics: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val clipboardMagnet =
      remember(context) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val rawText = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
        val text = rawText?.let { MagnetUriParser.sanitizeInput(it) }
        if (text != null && (MagnetUriParser.isMagnetUri(text) || MagnetUriParser.isDirectTorrentUrl(text))) {
          text
        } else {
          null
        }
      }

  val torrentFilePicker =
      rememberLauncherForActivityResult(
          contract = ActivityResultContracts.OpenDocument(),
          onResult = { uri -> if (uri != null) onImportFileUri(uri) },
      )

  LaunchedEffect(state.addedSuccessHash) {
    if (state.addedSuccessHash != null) {
      onDoneNavigateBack()
    }
  }

  Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().widthIn(max = 760.dp),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      item {
        ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
          Column(
              modifier = Modifier.fillMaxWidth().padding(16.dp),
              verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr
            ) {
              OutlinedTextField(
                  value = state.inputText,
                  onValueChange = onInputChanged,
                  label = { Text(stringResource(R.string.add_input_label)) },
                  placeholder = { Text(stringResource(R.string.add_input_hint)) },
                  textStyle =
                      androidx.compose.material3.LocalTextStyle.current.copy(
                          textDirection = androidx.compose.ui.text.style.TextDirection.Ltr
                      ),
                  modifier = Modifier.fillMaxWidth().testTag("magnet_input_field"),
                  maxLines = 6,
              )
            }

            if (clipboardMagnet != null && state.inputText != clipboardMagnet) {
              FilledTonalButton(
                  onClick = { onInputChanged(clipboardMagnet) },
                  modifier = Modifier.fillMaxWidth().testTag("paste_clipboard_button"),
              ) {
                Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.add_paste_clipboard))
              }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              OutlinedButton(
                  onClick = {
                    torrentFilePicker.launch(arrayOf("application/x-bittorrent", "*/*"))
                  },
                  enabled = !state.isStartingDownload,
                  modifier = Modifier.weight(1f).testTag("import_torrent_file_button"),
              ) {
                Icon(Icons.Default.FileOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.add_import_file), maxLines = 1, overflow = TextOverflow.Ellipsis)
              }

              Button(
                  onClick = onFetchMetadata,
                  enabled = !state.isLoadingMetadata && !state.isStartingDownload && state.inputText.isNotBlank(),
                  modifier = Modifier.weight(1f).testTag("fetch_metadata_button"),
              ) {
                Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.add_fetch_metadata), maxLines = 1, overflow = TextOverflow.Ellipsis)
              }
            }

            if (MagnetUriParser.isMagnetUri(state.inputText)) {
              FilledTonalButton(
                  onClick = onQuickStartMagnet,
                  enabled = !state.isStartingDownload,
                  modifier = Modifier.fillMaxWidth().testTag("quick_start_magnet_button"),
              ) {
                Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.add_quick_magnet))
              }
            }

            if (state.isLoadingMetadata || state.isStartingDownload) {
              Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                  CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                  Text(
                      text = stringResource(R.string.add_fetching_progress),
                      style = MaterialTheme.typography.bodyMedium,
                  )
                }
                if (state.isLoadingMetadata && !state.isStartingDownload) {
                  FlowRow(
                      horizontalArrangement = Arrangement.spacedBy(8.dp),
                      verticalArrangement = Arrangement.spacedBy(8.dp),
                  ) {
                    OutlinedButton(
                        onClick = onCancelPreview,
                        modifier = Modifier.testTag("cancel_preview_button"),
                    ) {
                      Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                      Spacer(Modifier.width(6.dp))
                      Text(stringResource(R.string.action_cancel_preview))
                    }
                    OutlinedButton(
                        onClick = onCopyPreviewDiagnostics,
                        modifier = Modifier.testTag("copy_preview_diagnostics_button"),
                    ) {
                      Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                      Spacer(Modifier.width(6.dp))
                      Text(stringResource(R.string.action_copy_diagnostics))
                    }
                  }
                }
              }
            }

            if (state.previewTimedOut && !state.isLoadingMetadata) {
              Surface(
                  modifier = Modifier.fillMaxWidth().testTag("preview_timeout_notice_card"),
                  shape = MaterialTheme.shapes.medium,
                  color = TorrentPalette.Amber.copy(alpha = 0.14f),
              ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                  Row(
                      verticalAlignment = Alignment.Top,
                      horizontalArrangement = Arrangement.spacedBy(10.dp),
                  ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        tint = TorrentPalette.Amber,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = stringResource(R.string.add_preview_timeout_notice),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.testTag("preview_timeout_notice_text"),
                    )
                  }
                  FlowRow(
                      horizontalArrangement = Arrangement.spacedBy(8.dp),
                      verticalArrangement = Arrangement.spacedBy(8.dp),
                  ) {
                    if (MagnetUriParser.isMagnetUri(state.inputText)) {
                      Button(
                          onClick = onQuickStartMagnet,
                          enabled = !state.isStartingDownload,
                          modifier = Modifier.testTag("timeout_direct_download_button"),
                      ) {
                        Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.add_quick_magnet))
                      }
                    }
                    FilledTonalButton(
                        onClick = onRetryPreview,
                        enabled = !state.isStartingDownload,
                        modifier = Modifier.testTag("retry_preview_button"),
                    ) {
                      Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                      Spacer(Modifier.width(6.dp))
                      Text(stringResource(R.string.action_retry))
                    }
                    OutlinedButton(
                        onClick = onCopyPreviewDiagnostics,
                        modifier = Modifier.testTag("timeout_copy_diagnostics_button"),
                    ) {
                      Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                      Spacer(Modifier.width(6.dp))
                      Text(stringResource(R.string.action_copy_diagnostics))
                    }
                    TextButton(
                        onClick = onCancelPreview,
                        modifier = Modifier.testTag("timeout_cancel_button"),
                    ) {
                      Text(stringResource(R.string.action_cancel_preview))
                    }
                  }
                }
              }
            }

            if (!state.errorMessage.isNullOrBlank()) {
              Text(
                  text = state.errorMessage,
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.error,
              )
            }
          }
        }
      }

      val preview = state.preview
      if (preview != null) {
        item {
          ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Text(
                  text = stringResource(R.string.add_preview_header),
                  style = MaterialTheme.typography.labelLarge,
                  color = MaterialTheme.colorScheme.primary,
              )
              Text(text = preview.name, style = MaterialTheme.typography.titleLarge)
              Text(
                  text =
                      "${TorrentFormatters.formatBytes(preview.totalSize)} • ${preview.files.size} files • ${preview.trackers.size} trackers",
                  style = MaterialTheme.typography.labelMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              androidx.compose.runtime.CompositionLocalProvider(
                  androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr
              ) {
                Text(
                    text = "SHA-1: ${preview.infoHash}",
                    style =
                        MaterialTheme.typography.labelSmall.copy(
                            textDirection = androidx.compose.ui.text.style.TextDirection.Ltr
                        ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }

              Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(
                    text = "${stringResource(R.string.add_save_destination)}: $saveDestinationLabel",
                    style = MaterialTheme.typography.bodyMedium,
                )
              }

              Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(stringResource(R.string.add_sequential), style = MaterialTheme.typography.bodyLarge)
                Switch(
                    checked = state.sequentialDownload,
                    onCheckedChange = onToggleSequential,
                )
              }

              HorizontalDivider()

              Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(stringResource(R.string.tab_files), style = MaterialTheme.typography.titleMedium)
                Row {
                  TextButton(onClick = { onSelectAllFiles(true) }) {
                    Text(stringResource(R.string.add_select_all))
                  }
                  TextButton(onClick = { onSelectAllFiles(false) }) {
                    Text(stringResource(R.string.add_deselect_all))
                  }
                }
              }
            }
          }
        }

        itemsIndexed(preview.files, key = { idx, f -> "${idx}_${f.path}" }) { index, file ->
          val prio = state.filePriorities.getOrElse(index) { FilePriority.NORMAL }
          val selected = prio != FilePriority.IGNORE
          ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
              Checkbox(
                  checked = selected,
                  onCheckedChange = { checked ->
                    onSetFilePriority(index, if (checked) FilePriority.NORMAL else FilePriority.IGNORE)
                  },
              )
              Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = file.path,
                    style =
                        MaterialTheme.typography.bodyMedium.copy(
                            textDirection = androidx.compose.ui.text.style.TextDirection.Ltr
                        ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = TorrentFormatters.formatBytes(file.size),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              if (selected) {
                TextButton(
                    onClick = {
                      val next =
                          when (prio) {
                            FilePriority.NORMAL -> FilePriority.HIGH
                            FilePriority.HIGH -> FilePriority.LOW
                            else -> FilePriority.NORMAL
                          }
                      onSetFilePriority(index, next)
                    }
                ) {
                  Text(
                      when (prio) {
                        FilePriority.HIGH -> stringResource(R.string.priority_high)
                        FilePriority.LOW -> stringResource(R.string.priority_low)
                        else -> stringResource(R.string.priority_normal)
                      }
                  )
                }
              }
            }
          }
        }

        item {
          Button(
              onClick = onStartDownload,
              modifier = Modifier.fillMaxWidth().height(52.dp).testTag("start_preview_download_button"),
          ) {
            Icon(Icons.Default.Download, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.add_start_download))
          }
          Spacer(modifier = Modifier.height(32.dp))
        }
      }
    }
  }
}
