/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.browser.sheets

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import app.infinity.mpvz.ui.icons.Icon
import app.infinity.mpvz.ui.icons.Icons
import app.infinity.mpvz.ui.preferences.components.settingsGlassSurface
import app.infinity.mpvz.ui.preferences.components.settingsGlassContainerColor
import app.infinity.mpvz.utils.media.SharedUrlExtractor
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistActionSheet(
  isOpen: Boolean,
  onDismiss: () -> Unit,
  onCreatePlaylist: suspend (String) -> Long,
  onCreateM3UPlaylistFromFile: suspend (Uri, Boolean) -> Result<Long>,
  onCreateM3UPlaylist: suspend (String, String?, Boolean) -> Result<Long>,
  onPlayZipFile: (Uri) -> Unit = {},
  onCreateZipPlaylist: suspend (Uri) -> Result<Long> = { Result.failure(UnsupportedOperationException("ZIP playlists unavailable")) },
  context: android.content.Context,
  modifier: Modifier = Modifier,
) {
  var showCreateDialog by remember { mutableStateOf(false) }
  var showM3UDialog by remember { mutableStateOf(false) }
  var radioImport by remember { mutableStateOf(false) }
  val sheetScope = rememberCoroutineScope()

  val zipPickerLauncher =
    rememberLauncherForActivityResult(
      contract = ActivityResultContracts.GetContent(),
    ) { uri: Uri? ->
      uri?.let {
        onDismiss()
        onPlayZipFile(it)
      }
    }

  val zipPlaylistPickerLauncher =
    rememberLauncherForActivityResult(
      contract = ActivityResultContracts.GetContent(),
    ) { uri: Uri? ->
      uri?.let {
        val target = it
        onDismiss()
        sheetScope.launch {
          onCreateZipPlaylist(target)
        }
      }
    }

  if (!isOpen) return

  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

  ModalBottomSheet(
    containerColor = settingsGlassContainerColor(MaterialTheme.colorScheme.surfaceContainerLow),
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    dragHandle = { BottomSheetDefaults.DragHandle() },
  ) {
    Column(
      modifier =
        modifier
          .fillMaxWidth()
          .settingsGlassSurface(cornerRadius = 28.dp, independent = true)
          .padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 16.dp)
          .verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      // Title
      Text(
        text =
          androidx.compose.ui.res
            .stringResource(app.infinity.mpvz.R.string.ui_playlist_options),
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.onSurface,
      )

      Spacer(modifier = Modifier.height(4.dp))

      Text(
        text = stringResource(app.infinity.mpvz.R.string.playlist_actions_create_group),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.Bold,
      )

      // Action cards
      Card(
        onClick = {
          showCreateDialog = true
        },
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
        colors =
          CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
          ),
      ) {
        Row(
          modifier =
            Modifier
              .fillMaxWidth()
              .padding(16.dp),
          horizontalArrangement = Arrangement.spacedBy(16.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            imageVector = Icons.RoundedFilled.PlaylistAdd,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(24.dp),
          )
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text =
                androidx.compose.ui.res
                  .stringResource(app.infinity.mpvz.R.string.playlist_create_empty),
              style = MaterialTheme.typography.bodyLarge,
              fontWeight = FontWeight.Medium,
            )
            Text(
              text =
                androidx.compose.ui.res
                  .stringResource(app.infinity.mpvz.R.string.ui_create_a_new_blank_playlist),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }

      Card(onClick = { radioImport = true; showM3UDialog = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))) {
        Row(modifier = Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
          Icon(imageVector = Icons.RoundedFilled.Link, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
          Column(modifier = Modifier.weight(1f)) {
            Text(text = "Add Radio M3U", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(text = "Import internet radio stations into Radio/M3U", style = MaterialTheme.typography.bodySmall)
          }
        }
      }
      Card(
        onClick = {
          radioImport = false
          showM3UDialog = true
        },
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
        colors =
          CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
          ),
      ) {
        Row(
          modifier =
            Modifier
              .fillMaxWidth()
              .padding(16.dp),
          horizontalArrangement = Arrangement.spacedBy(16.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            imageVector = Icons.RoundedFilled.Link,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(24.dp),
          )
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text =
                androidx.compose.ui.res
                  .stringResource(app.infinity.mpvz.R.string.ui_add_playlist_from_url),
              style = MaterialTheme.typography.bodyLarge,
              fontWeight = FontWeight.Medium,
            )
            Text(
              text =
                androidx.compose.ui.res.stringResource(
                  app.infinity.mpvz.R.string.ui_import_a_playlist_from_a_web_url,
                ),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }

      Card(
        onClick = { zipPickerLauncher.launch("*/*") },
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)),
      ) {
        Row(modifier = Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
          Icon(imageVector = Icons.RoundedFilled.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
          Column(modifier = Modifier.weight(1f)) {
            Text(text = stringResource(app.infinity.mpvz.R.string.playlist_zip_option_title), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(text = stringResource(app.infinity.mpvz.R.string.playlist_zip_option_summary), style = MaterialTheme.typography.bodySmall)
          }
        }
      }

      Card(
        onClick = { zipPlaylistPickerLauncher.launch("*/*") },
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)),
      ) {
        Row(modifier = Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
          Icon(imageVector = Icons.RoundedFilled.Link, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
          Column(modifier = Modifier.weight(1f)) {
            Text(text = stringResource(app.infinity.mpvz.R.string.playlist_zip_option_title), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(text = stringResource(app.infinity.mpvz.R.string.playlist_zip_option_summary), style = MaterialTheme.typography.bodySmall)
          }
        }
      }

      Spacer(modifier = Modifier.height(8.dp))
    }
  }

  // Create Playlist Dialog
  if (showCreateDialog) {
    var playlistName by remember { mutableStateOf("") }
    val coroutineScope = rememberCoroutineScope()

    Dialog(onDismissRequest = { showCreateDialog = false }) {
      Card(
        modifier =
          (Modifier
            .fillMaxWidth()
            .padding(16.dp)).settingsGlassSurface(cornerRadius = 28.dp, independent = true),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
          containerColor = settingsGlassContainerColor(MaterialTheme.colorScheme.surfaceContainerHighest),
        ),
      ) {
        Column(
          modifier = Modifier.padding(24.dp),
          verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
          Text(
            text =
              androidx.compose.ui.res
                .stringResource(app.infinity.mpvz.R.string.ui_create_playlist),
            style = MaterialTheme.typography.headlineSmall,
          )
          OutlinedTextField(
            value = playlistName,
            onValueChange = { playlistName = it },
            label = {
              Text(
                androidx.compose.ui.res
                  .stringResource(app.infinity.mpvz.R.string.ui_playlist_name),
              )
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
          ) {
            TextButton(
              onClick = { showCreateDialog = false },
              shape = MaterialTheme.shapes.extraLarge,
            ) {
              Text(
                androidx.compose.ui.res
                  .stringResource(app.infinity.mpvz.R.string.generic_cancel),
              )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Button(
              onClick = {
                if (playlistName.isNotBlank()) {
                  coroutineScope.launch {
                    try {
                      onCreatePlaylist(playlistName.trim())
                      android.widget.Toast
                        .makeText(
                          context,
                          context.getString(app.infinity.mpvz.R.string.ui_playlist_created_successfully),
                          android.widget.Toast.LENGTH_SHORT,
                        ).show()
                      showCreateDialog = false
                    } catch (e: Exception) {
                      android.widget.Toast
                        .makeText(
                          context,
                          "Failed to create playlist: ${e.message}",
                          android.widget.Toast.LENGTH_LONG,
                        ).show()
                    }
                  }
                }
              },
              enabled = playlistName.isNotBlank(),
              shape = MaterialTheme.shapes.extraLarge,
            ) {
              Text(
                androidx.compose.ui.res
                  .stringResource(app.infinity.mpvz.R.string.ui_create),
              )
            }
          }
        }
      }
    }
  }

  // M3U Playlist Dialog
  if (showM3UDialog) {
    var playlistUrl by remember { mutableStateOf("") }
    var playlistUserAgent by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()

    // File picker launcher
    val filePickerLauncher =
      rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
      ) { uri: Uri? ->
        uri?.let {
          isLoading = true
          coroutineScope.launch {
            val result = onCreateM3UPlaylistFromFile(it, radioImport)
            result
              .onSuccess {
                android.widget.Toast
                  .makeText(
                    context,
                    context.getString(app.infinity.mpvz.R.string.playlist_add_success),
                    android.widget.Toast.LENGTH_SHORT,
                  ).show()
                showM3UDialog = false
                onDismiss()
              }.onFailure { error ->
                android.widget.Toast
                  .makeText(
                    context,
                    "Failed to add M3U playlist: ${error.message}",
                    android.widget.Toast.LENGTH_LONG,
                  ).show()
              }
            isLoading = false
          }
        }
      }

    Dialog(onDismissRequest = { showM3UDialog = false }) {
      Card(
        modifier =
          (Modifier
            .fillMaxWidth()
            .padding(16.dp)).settingsGlassSurface(cornerRadius = 28.dp, independent = true),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
          containerColor = settingsGlassContainerColor(MaterialTheme.colorScheme.surfaceContainerHighest),
        ),
      ) {
        Column(
          modifier = Modifier.padding(24.dp),
          verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
          Text(
            text =
              androidx.compose.ui.res
                .stringResource(app.infinity.mpvz.R.string.playlist_add_remote_title),
            style = MaterialTheme.typography.headlineSmall,
          )

          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
              value = playlistUrl,
              onValueChange = { playlistUrl = it },
              label = {
                Text(
                  androidx.compose.ui.res
                    .stringResource(app.infinity.mpvz.R.string.playlist_url_label),
                )
              },
              singleLine = false,
              maxLines = 3,
              modifier = Modifier.fillMaxWidth(),
              enabled = !isLoading,
            )

            Text(
              text =
                androidx.compose.ui.res
                  .stringResource(app.infinity.mpvz.R.string.playlist_remote_url_hint),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            OutlinedTextField(
              value = playlistUserAgent,
              onValueChange = { playlistUserAgent = it },
              label = {
                Text(
                  androidx.compose.ui.res
                    .stringResource(app.infinity.mpvz.R.string.ui_custom_user_agent_optional),
                )
              },
              singleLine = true,
              modifier = Modifier.fillMaxWidth(),
              enabled = !isLoading,
            )

            // OR divider
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              androidx.compose.material3.HorizontalDivider(modifier = Modifier.weight(1f))
              Text(
                text =
                  androidx.compose.ui.res
                    .stringResource(app.infinity.mpvz.R.string.ui_or),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              androidx.compose.material3.HorizontalDivider(modifier = Modifier.weight(1f))
            }

            // Local file picker button
            OutlinedButton(
              onClick = {
                filePickerLauncher.launch("*/*")
              },
              enabled = !isLoading,
              modifier = Modifier.fillMaxWidth(),
            ) {
              Icon(
                imageVector = Icons.RoundedFilled.FolderOpen,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
              )
              Spacer(modifier = Modifier.width(8.dp))
              Text(
                androidx.compose.ui.res
                  .stringResource(app.infinity.mpvz.R.string.ui_choose_local_m3u_file),
              )
            }

            if (isLoading) {
              Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
              ) {
                androidx.compose.material3.CircularProgressIndicator(
                  modifier = Modifier.size(32.dp),
                )
              }
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
          ) {
            TextButton(
              onClick = { showM3UDialog = false },
              shape = MaterialTheme.shapes.extraLarge,
            ) {
              Text(
                androidx.compose.ui.res
                  .stringResource(app.infinity.mpvz.R.string.generic_cancel),
              )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Button(
              onClick = {
                val normalizedPlaylistUrl = SharedUrlExtractor.normalizeInput(playlistUrl)
                if (normalizedPlaylistUrl.isNotBlank()) {
                  isLoading = true
                  coroutineScope.launch {
                    val result =
                      onCreateM3UPlaylist(
                        normalizedPlaylistUrl,
                        playlistUserAgent.trim().takeIf { it.isNotEmpty() },
                        radioImport,
                      )
                    result
                      .onSuccess {
                        android.widget.Toast
                          .makeText(
                            context,
                            context.getString(app.infinity.mpvz.R.string.playlist_import_success),
                            android.widget.Toast.LENGTH_SHORT,
                          ).show()
                        showM3UDialog = false
                        onDismiss()
                      }.onFailure { error ->
                        android.widget.Toast
                          .makeText(
                            context,
                            context.getString(
                              app.infinity.mpvz.R.string.playlist_import_error,
                              error.message ?: context.getString(app.infinity.mpvz.R.string.generic_unknown_error),
                            ),
                            android.widget.Toast.LENGTH_LONG,
                          ).show()
                      }
                    isLoading = false
                  }
                }
              },
              enabled = playlistUrl.isNotBlank() && !isLoading,
              shape = MaterialTheme.shapes.extraLarge,
            ) {
              Text(
                androidx.compose.ui.res
                  .stringResource(app.infinity.mpvz.R.string.ui_add_from_url),
              )
            }
          }
        }
      }
    }
  }
}
