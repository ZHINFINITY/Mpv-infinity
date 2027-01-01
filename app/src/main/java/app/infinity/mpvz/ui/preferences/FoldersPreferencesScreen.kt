/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.preferences
import app.infinity.mpvz.ui.components.GlassOptionSheet
import app.infinity.mpvz.ui.theme.GlassDropdownMenu
import app.infinity.mpvz.ui.theme.GlassExposedDropdownMenu

import app.infinity.mpvz.ui.preferences.components.settingsGlassContainerColor

import app.infinity.mpvz.ui.preferences.components.settingsGlassSurface

import android.app.Application
import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import app.infinity.mpvz.ui.preferences.components.SettingsScaffold as Scaffold
import app.infinity.mpvz.ui.components.IconSwitch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.infinity.mpvz.R
import app.infinity.mpvz.domain.media.model.VideoFolder
import androidx.compose.material3.AssistChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.RadioButton
import app.infinity.mpvz.preferences.BlacklistScope
import app.infinity.mpvz.preferences.FolderBlacklistMatcher
import app.infinity.mpvz.preferences.FoldersPreferences
import app.infinity.mpvz.preferences.preference.collectAsState
import app.infinity.mpvz.presentation.Screen
import app.infinity.mpvz.presentation.components.ConfirmDialog
import app.infinity.mpvz.ui.browser.components.BrowserTopBar
import app.infinity.mpvz.ui.browser.selection.SelectionState
import app.infinity.mpvz.ui.browser.states.EmptyState
import app.infinity.mpvz.ui.icons.Icon
import app.infinity.mpvz.ui.icons.Icons
import app.infinity.mpvz.ui.utils.LocalBackStack
import app.infinity.mpvz.ui.utils.LocalShowSettingsBackArrow
import app.infinity.mpvz.ui.utils.popSafely
import app.infinity.mpvz.utils.media.MediaLibraryEvents
import app.infinity.mpvz.utils.storage.normalizeHiddenMarkerName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import org.koin.compose.koinInject

@Serializable
object FoldersPreferencesScreen : Screen {
  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  override fun Content() {
    val preferences = koinInject<FoldersPreferences>()
    val backstack = LocalBackStack.current
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val blacklistedVideoFolders by preferences.blacklistedFolders.collectAsState()
    val blacklistedAudioFolders by preferences.blacklistedAudioFolders.collectAsState()
    val includeNoMediaFolders by preferences.includeNoMediaFolders.collectAsState()
    val hiddenFolderMarkerNames by preferences.hiddenFolderMarkerNames.collectAsState()
    var availableFolders by remember { mutableStateOf<List<VideoFolder>>(emptyList()) }
    var showAddDialog by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(false) }
    var selectionState by remember { mutableStateOf(SelectionState<String>()) }
    var showClearAllDialog by remember { mutableStateOf(false) }
    val settingsHighlight =
      rememberSettingsSearchHighlight(FoldersPreferencesScreen, MaterialTheme.colorScheme.primary)

    val allBlacklistedFolders = remember(blacklistedVideoFolders, blacklistedAudioFolders) {
      (blacklistedVideoFolders + blacklistedAudioFolders).toList().sorted()
    }

    Scaffold(
      topBar = {
        BrowserTopBar(
          title = stringResource(R.string.pref_folders_title),
          colors = TopAppBarDefaults.topAppBarColors(),
          forceHeadlineSmall = true,
          isInSelectionMode = selectionState.isInSelectionMode,
          selectedCount = selectionState.selectedCount,
          totalCount = allBlacklistedFolders.size,
          onCancelSelection = { selectionState = selectionState.clear() },
          onBackClick =
            if (LocalShowSettingsBackArrow.current) {
              { backstack.popSafely() }
            } else {
              null
            },
          onDeleteClick = {
            preferences.removeBlacklistedFolders(selectionState.selectedIds)
            selectionState = selectionState.clear()
          },
          onSelectAll = { selectionState = selectionState.selectAll(allBlacklistedFolders) },
          onInvertSelection = { selectionState = selectionState.invertSelection(allBlacklistedFolders) },
          onDeselectAll = { selectionState = selectionState.clear() },
          additionalActions = {
            if (!selectionState.isInSelectionMode && allBlacklistedFolders.isNotEmpty()) {
              IconButton(
                onClick = { showClearAllDialog = true },
                modifier =
                  Modifier
                    .settingsSearchTarget(R.string.pref_folders_clear_all)
                    .padding(horizontal = 2.dp),
              ) {
                Icon(
                  Icons.RoundedFilled.Clear,
                  contentDescription = stringResource(R.string.pref_folders_clear_all),
                  modifier = Modifier.size(28.dp),
                  tint = MaterialTheme.colorScheme.error,
                )
              }
            }
          },
          useRemoveIcon = true,
        )
      },
    ) { padding ->
      Column(
        modifier =
          Modifier
            .fillMaxSize()
            .padding(padding)
            .padding(16.dp)
            .then(settingsHighlight),
      ) {
        if (!selectionState.isInSelectionMode) {
          // ── Media Library ─────────────────────────────────────────────
          PreferenceSectionHeader(
            title = stringResource(R.string.pref_media_library_section),
            modifier = Modifier.settingsSearchTarget(R.string.pref_folders_title),
          )

          NoMediaPreferenceCard(
            modifier = Modifier.settingsSearchTarget(R.string.pref_folders_include_hidden_title),
            includeNoMediaFolders = includeNoMediaFolders,
            markerNames = hiddenFolderMarkerNames,
            onIncludeNoMediaFoldersChanged = { enabled ->
              preferences.includeNoMediaFolders.set(enabled)
              app.infinity.mpvz.repository.MediaFileRepository
                .clearCache()
              MediaLibraryEvents.notifyChanged()
            },
            onMarkerNamesChanged = { markerNames ->
              preferences.hiddenFolderMarkerNames.set(markerNames)
              app.infinity.mpvz.repository.MediaFileRepository
                .clearCache()
              MediaLibraryEvents.notifyChanged()
            },
          )

          Spacer(modifier = Modifier.height(16.dp))

          // ── Hidden Folders ────────────────────────────────────────────
          PreferenceSectionHeader(title = stringResource(R.string.pref_hidden_folders_section))

          Text(
            text = stringResource(R.string.pref_folders_summary),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )

          Spacer(modifier = Modifier.height(8.dp))
        }

        if (allBlacklistedFolders.isEmpty()) {
          Box(
            modifier =
              Modifier
                .fillMaxWidth()
                .weight(1f),
          ) {
            EmptyState(
              icon = Icons.RoundedFilled.FolderOff,
              title = stringResource(R.string.pref_folders_empty_title),
              message = stringResource(R.string.pref_folders_empty_message),
            )
          }
        } else {
          LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            items(allBlacklistedFolders, key = { it }) { folderPath ->
              val isVideo = folderPath in blacklistedVideoFolders
              val isAudio = folderPath in blacklistedAudioFolders
              val scope = when {
                isVideo && isAudio -> BlacklistScope.BOTH
                isVideo -> BlacklistScope.VIDEO_ONLY
                else -> BlacklistScope.AUDIO_ONLY
              }

              BlacklistedFolderItem(
                folderPath = folderPath,
                scope = scope,
                isSelected = selectionState.isSelected(folderPath),
                isInSelectionMode = selectionState.isInSelectionMode,
                onRemove = {
                  preferences.removeBlacklistedFolder(folderPath)
                },
                onScopeChange = { newScope ->
                  preferences.addBlacklistedFolders(setOf(folderPath), newScope)
                },
                onLongClick = { selectionState = selectionState.toggle(folderPath) },
                onClick = {
                  if (selectionState.isInSelectionMode) selectionState = selectionState.toggle(folderPath)
                },
              )
            }
          }
        }

        if (!selectionState.isInSelectionMode) {
          Spacer(modifier = Modifier.height(16.dp))

          Card(
            modifier =
              Modifier
                .settingsSearchTarget(R.string.pref_folders_add_folder)
                .fillMaxWidth()
                .clickable {
                  showAddDialog = true
                  isLoading = true
                  coroutineScope.launch(Dispatchers.IO) {
                    try {
                      availableFolders = scanAllMediaFolders(context.applicationContext as Application)
                    } finally {
                      isLoading = false
                    }
                  }
                },
            colors =
              CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
              ),
          ) {
            Row(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .padding(16.dp),
              horizontalArrangement = Arrangement.Center,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(
                imageVector = Icons.RoundedFilled.Folder,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
              )
              Spacer(modifier = Modifier.padding(8.dp))
              Text(
                text = stringResource(R.string.pref_folders_add_folder),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
              )
            }
          }
        }
      }
    }

    if (showAddDialog) {
      AddFolderDialog(
        folders = availableFolders,
        blacklistedVideoFolders = blacklistedVideoFolders,
        blacklistedAudioFolders = blacklistedAudioFolders,
        isLoading = isLoading,
        onDismiss = { showAddDialog = false },
        onAddFolders = { folderPaths, scope ->
          preferences.addBlacklistedFolders(folderPaths, scope)
        },
      )
    }

    if (showClearAllDialog) {
      AlertDialog(
      containerColor = settingsGlassContainerColor(androidx.compose.material3.AlertDialogDefaults.containerColor),
      modifier = androidx.compose.ui.Modifier.settingsGlassSurface(cornerRadius = 28.dp, independent = true),
        onDismissRequest = { showClearAllDialog = false },
        title = { Text(stringResource(R.string.pref_folders_clear_all_confirm_title)) },
        text = { Text(stringResource(R.string.pref_folders_clear_all_confirm_message)) },
        confirmButton = {
          TextButton(onClick = {
            preferences.clearAllBlacklistedFolders()
            showClearAllDialog = false
          }) {
            Text(stringResource(R.string.generic_confirm))
          }
        },
        dismissButton = {
          TextButton(onClick = { showClearAllDialog = false }) {
            Text(stringResource(R.string.generic_cancel))
          }
        },
      )
    }
  }
}

@Composable
private fun NoMediaPreferenceCard(
  includeNoMediaFolders: Boolean,
  markerNames: Set<String>,
  onIncludeNoMediaFoldersChanged: (Boolean) -> Unit,
  onMarkerNamesChanged: (Set<String>) -> Unit,
  modifier: Modifier = Modifier,
) {
  var showAddMarkerDialog by remember { mutableStateOf(false) }
  var markerInput by remember { mutableStateOf("") }

  Card(
    modifier = modifier.fillMaxWidth(),
    colors =
      CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surfaceVariant,
      ),
  ) {
    Column {
      Row(
        modifier =
          Modifier
            .fillMaxWidth()
            .clickable { onIncludeNoMediaFoldersChanged(!includeNoMediaFolders) }
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = stringResource(R.string.pref_folders_include_hidden_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
          )
          Spacer(modifier = Modifier.height(4.dp))
          Text(
            text = stringResource(R.string.pref_folders_include_hidden_summary),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        IconSwitch(
          checked = includeNoMediaFolders,
          onCheckedChange = onIncludeNoMediaFoldersChanged,
        )
      }

      if (includeNoMediaFolders) {
        HorizontalDivider()
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
          Text(
            text = stringResource(R.string.pref_folders_hidden_markers_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            text = stringResource(R.string.pref_folders_hidden_markers_summary),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )

          if (markerNames.isEmpty()) {
            Text(
              text = stringResource(R.string.pref_folders_hidden_markers_empty),
              modifier = Modifier.padding(top = 8.dp),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          } else {
            markerNames.sorted().forEach { markerName ->
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(text = markerName, modifier = Modifier.weight(1f))
                IconButton(onClick = { onMarkerNamesChanged(markerNames - markerName) }) {
                  Icon(
                    Icons.RoundedFilled.Close,
                    contentDescription =
                      stringResource(R.string.pref_folders_remove_marker, markerName),
                  )
                }
              }
            }
          }

          TextButton(
            onClick = {
              markerInput = ""
              showAddMarkerDialog = true
            },
          ) {
            Icon(Icons.RoundedFilled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.size(8.dp))
            Text(stringResource(R.string.pref_folders_add_marker))
          }
        }
      }
    }
  }

  if (showAddMarkerDialog) {
    val normalizedMarker = normalizeHiddenMarkerName(markerInput)
    val errorMessage =
      when {
        markerInput.isBlank() -> null
        normalizedMarker == null -> R.string.pref_folders_marker_invalid
        normalizedMarker in markerNames -> R.string.pref_folders_marker_duplicate
        else -> null
      }

    GlassOptionSheet(
      containerColor = settingsGlassContainerColor(androidx.compose.material3.AlertDialogDefaults.containerColor),
      modifier = androidx.compose.ui.Modifier.settingsGlassSurface(cornerRadius = 28.dp, independent = true),
      onDismissRequest = { showAddMarkerDialog = false },
      title = { Text(stringResource(R.string.pref_folders_add_marker_title)) },
      content = {
        OutlinedTextField(
          value = markerInput,
          onValueChange = { markerInput = it },
          label = { Text(stringResource(R.string.pref_folders_marker_name)) },
          placeholder = { Text(".nomedia") },
          singleLine = true,
          isError = errorMessage != null,
          supportingText =
            if (errorMessage == null) {
              null
            } else {
              { Text(stringResource(errorMessage)) }
            },
        )
      },
      confirmButton = {
        TextButton(
          enabled = normalizedMarker != null && normalizedMarker !in markerNames,
          onClick = {
            onMarkerNamesChanged(markerNames + requireNotNull(normalizedMarker))
            showAddMarkerDialog = false
          },
        ) {
          Text(stringResource(R.string.pref_folders_add_marker))
        }
      },
      dismissButton = {
        TextButton(onClick = { showAddMarkerDialog = false }) {
          Text(stringResource(R.string.generic_cancel))
        }
      },)
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BlacklistedFolderItem(
  folderPath: String,
  scope: BlacklistScope,
  isSelected: Boolean,
  isInSelectionMode: Boolean,
  onRemove: () -> Unit,
  onScopeChange: (BlacklistScope) -> Unit,
  onLongClick: () -> Unit,
  onClick: () -> Unit,
) {
  Card(
    modifier = Modifier.fillMaxWidth(),
    colors =
      CardDefaults.cardColors(
        containerColor =
          if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer
          } else {
            MaterialTheme.colorScheme.surfaceVariant
          },
      ),
  ) {
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .combinedClickable(onClick = onClick, onLongClick = onLongClick)
          .padding(16.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
        if (isInSelectionMode) {
          Checkbox(checked = isSelected, onCheckedChange = null, modifier = Modifier.padding(end = 8.dp))
        }
        Column {
          Text(
            text = folderPath.substringAfterLast('/'),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
          )
          Text(
            text = folderPath,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          if (!isInSelectionMode) {
            Spacer(modifier = Modifier.height(4.dp))
            AssistChip(
              onClick = {
                val nextScope = when (scope) {
                  BlacklistScope.BOTH -> BlacklistScope.VIDEO_ONLY
                  BlacklistScope.VIDEO_ONLY -> BlacklistScope.AUDIO_ONLY
                  BlacklistScope.AUDIO_ONLY -> BlacklistScope.BOTH
                }
                onScopeChange(nextScope)
              },
              label = {
                Text(
                  text = when (scope) {
                    BlacklistScope.BOTH -> "Both (Video & Audio)"
                    BlacklistScope.VIDEO_ONLY -> "Videos Only"
                    BlacklistScope.AUDIO_ONLY -> "Audio Only"
                  },
                  style = MaterialTheme.typography.labelSmall
                )
              }
            )
          }
        }
      }
      if (!isInSelectionMode) {
        IconButton(onClick = onRemove) {
          Icon(
            imageVector = Icons.RoundedFilled.RemoveCircle,
            contentDescription = stringResource(R.string.delete),
            tint = MaterialTheme.colorScheme.error,
          )
        }
      }
    }
  }
}

@Composable
private fun AddFolderDialog(
  folders: List<VideoFolder>,
  blacklistedVideoFolders: Set<String>,
  blacklistedAudioFolders: Set<String>,
  isLoading: Boolean,
  onDismiss: () -> Unit,
  onAddFolders: (Set<String>, BlacklistScope) -> Unit,
) {
  var selectionState by remember { mutableStateOf(SelectionState<String>()) }
  var showDropdown by remember { mutableStateOf(false) }
  var selectedScope by remember { mutableStateOf(BlacklistScope.BOTH) }
  var pendingConflict by remember { mutableStateOf<Set<String>?>(null) }
  var pendingConflictCount by remember { mutableStateOf(0) }

  val availableFolders =
    remember(folders, blacklistedVideoFolders, blacklistedAudioFolders) {
      folders.filter { folder ->
        val normalizedFolderPath = folder.path.replace('\\', '/').trimEnd('/')
        // Video exclusion is recursive (prefix), audio exclusion is exact (containing folder).
        // A folder is unavailable only when it is excluded for both scopes; otherwise it can
        // still receive an explicit exclusion for the missing scope.
        val videoExcluded =
          app.infinity.mpvz.preferences.FolderBlacklistMatcher.isBlacklisted(
            normalizedFolderPath,
            blacklistedVideoFolders,
          )
        val audioExcluded =
          blacklistedAudioFolders.any { ignoredPath ->
            normalizedFolderPath.equals(ignoredPath.replace('\\', '/').trimEnd('/'), ignoreCase = true)
          }
        !(videoExcluded && audioExcluded)
      }
    }
  val availableFolderPaths = remember(availableFolders) { availableFolders.map { it.path } }

  GlassOptionSheet(
      containerColor = settingsGlassContainerColor(androidx.compose.material3.AlertDialogDefaults.containerColor),
      modifier = androidx.compose.ui.Modifier.settingsGlassSurface(cornerRadius = 28.dp, independent = true),
    onDismissRequest = onDismiss,
    title = {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.clickable(enabled = !isLoading && availableFolders.isNotEmpty()) { showDropdown = true },
      ) {
        Text(
          text =
            if (selectionState.isInSelectionMode) {
              stringResource(R.string.selected_items, selectionState.selectedCount, availableFolders.size)
            } else {
              stringResource(R.string.pref_folders_select_folders)
            },
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        if (!isLoading && availableFolders.isNotEmpty()) {
          Icon(
            Icons.RoundedFilled.ArrowDropDown,
            contentDescription = stringResource(R.string.selection_options),
            modifier = Modifier.size(24.dp),
          )
        }
        GlassDropdownMenu(
      containerColor = settingsGlassContainerColor(androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainer),
      modifier = androidx.compose.ui.Modifier.settingsGlassSurface(cornerRadius = 12.dp, independent = true),expanded = showDropdown, onDismissRequest = { showDropdown = false }) {
          DropdownMenuItem(text = { Text(stringResource(R.string.select_all)) }, onClick = {
            selectionState = selectionState.selectAll(availableFolderPaths)
            showDropdown = false
          })
          DropdownMenuItem(text = { Text(stringResource(R.string.invert_selection)) }, onClick = {
            selectionState = selectionState.invertSelection(availableFolderPaths)
            showDropdown = false
          })
          DropdownMenuItem(text = { Text(stringResource(R.string.deselect_all)) }, onClick = {
            selectionState = selectionState.clear()
            showDropdown = false
          })
        }
      }
    },
    content = {
      if (isLoading) {
        Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
          Text(stringResource(R.string.pref_folders_loading))
        }
      } else if (availableFolders.isEmpty()) {
        Text(stringResource(R.string.pref_folders_no_folders))
      } else {
        Column {
          LazyColumn(modifier = Modifier.fillMaxWidth().height(280.dp)) {
            items(availableFolders, key = { it.path }) { folder ->
              Row(
                modifier =
                  Modifier
                    .fillMaxWidth()
                    .clickable { selectionState = selectionState.toggle(folder.path) }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Checkbox(
                  checked = selectionState.isSelected(folder.path),
                  onCheckedChange = { selectionState = selectionState.toggle(folder.path) },
                )
                Column(modifier = Modifier.padding(start = 8.dp)) {
                  Text(text = folder.name, style = MaterialTheme.typography.bodyLarge)
                  Text(
                    text = folder.path,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }
            }
          }

          HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

          Text(
            text = "Blacklist for",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
          )

          Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              modifier = Modifier.clickable { selectedScope = BlacklistScope.BOTH },
            ) {
              RadioButton(
                selected = selectedScope == BlacklistScope.BOTH,
                onClick = { selectedScope = BlacklistScope.BOTH },
              )
              Text(stringResource(R.string.settings_folder_filter_both), style = MaterialTheme.typography.bodyMedium)
            }
            Row(
              verticalAlignment = Alignment.CenterVertically,
              modifier = Modifier.clickable { selectedScope = BlacklistScope.VIDEO_ONLY },
            ) {
              RadioButton(
                selected = selectedScope == BlacklistScope.VIDEO_ONLY,
                onClick = { selectedScope = BlacklistScope.VIDEO_ONLY },
              )
              Text(stringResource(R.string.settings_folder_filter_video), style = MaterialTheme.typography.bodyMedium)
            }
            Row(
              verticalAlignment = Alignment.CenterVertically,
              modifier = Modifier.clickable { selectedScope = BlacklistScope.AUDIO_ONLY },
            ) {
              RadioButton(
                selected = selectedScope == BlacklistScope.AUDIO_ONLY,
                onClick = { selectedScope = BlacklistScope.AUDIO_ONLY },
              )
              Text(stringResource(R.string.settings_folder_filter_audio), style = MaterialTheme.typography.bodyMedium)
            }
          }
        }
      }
    },
    confirmButton = {
      TextButton(
        onClick = {
          // For recursive video scopes, avoid blacklisting an ancestor whose descendant is being
          // kept, otherwise recursive hiding would hide the kept child folder. Audio exclusions
          // are exact per containing folder, so do not suppress for AUDIO_ONLY.
          val toBlacklist =
            if (selectedScope == BlacklistScope.AUDIO_ONLY) {
              selectionState.selectedIds.toSet()
            } else {
              FolderBlacklistMatcher.resolveVideoBlacklistPaths(
                selectionState.selectedIds,
                availableFolders.map { it.path },
              )
            }
          val dropped = selectionState.selectedIds - toBlacklist
          if (dropped.isNotEmpty()) {
            // Confirm before saving a selection that would recursively hide kept descendants.
            pendingConflict = selectionState.selectedIds.toSet()
            pendingConflictCount = dropped.size
            return@TextButton
          }
          if (toBlacklist.isEmpty()) return@TextButton
          onAddFolders(toBlacklist, selectedScope)
          onDismiss()
        },
        enabled = selectionState.isInSelectionMode && !isLoading,
      ) { Text(stringResource(R.string.generic_ok)) }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text(stringResource(R.string.generic_cancel)) }
    },)

  if (pendingConflict != null) {
    ConfirmDialog(
      title = stringResource(R.string.pref_folders_blacklist_conflict_title),
      subtitle = stringResource(R.string.pref_folders_blacklist_conflict_message, pendingConflictCount),
      onConfirm = {
        onAddFolders(pendingConflict!!, selectedScope)
        pendingConflict = null
        pendingConflictCount = 0
        onDismiss()
      },
      onCancel = { pendingConflict = null; pendingConflictCount = 0 },
    )
  }
}

@Composable
internal fun StorageRootPickerCard(
  currentPath: String,
  onPickClick: () -> Unit,
  onClearClick: () -> Unit,
) {
  Card(
    modifier = Modifier.fillMaxWidth(),
    colors =
      CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surfaceVariant,
      ),
  ) {
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .clickable(onClick = onPickClick)
          .padding(16.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Icon(
        imageVector = Icons.RoundedFilled.Folder,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(24.dp),
      )
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text =
            androidx.compose.ui.res
              .stringResource(app.infinity.mpvz.R.string.ui_base_storage_folder),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
          text =
            if (currentPath.isNotEmpty()) {
              getSimplifiedStoragePath(currentPath)
            } else {
              "Tap to select - creates Subtitles/, Fonts/, scripts/, script-opts/ subdirs"
            },
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      if (currentPath.isNotEmpty()) {
        IconButton(onClick = onClearClick) {
          Icon(
            imageVector = Icons.RoundedFilled.Clear,
            contentDescription =
              androidx.compose.ui.res.stringResource(
                app.infinity.mpvz.R.string.pref_clear_content_desc,
              ),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
  }
}

internal fun getSimplifiedStoragePath(uriString: String): String =
  try {
    Uri.decode(uriString).substringAfterLast(':').ifEmpty { uriString }
  } catch (_: Exception) {
    uriString
  }

private suspend fun scanAllMediaFolders(context: Application): List<VideoFolder> {
  val repoFolders = app.infinity.mpvz.repository.MediaFileRepository
    .getAllVideoFoldersFast(context = context, includeAudioOverride = true)

  val songs = try {
    app.infinity.mpvz.ui.browser.music.MusicLibraryScanner.scanSongs(context)
  } catch (_: Exception) {
    emptyList()
  }

  val audioFolderPaths = songs.mapNotNull { java.io.File(it.path).parent }.toSet()
  val existingPaths = repoFolders.map { it.path.lowercase() }.toSet()

  val extraAudioFolders = audioFolderPaths.filter { path -> path.lowercase() !in existingPaths }.map { path ->
    VideoFolder(
      bucketId = path,
      name = path.substringAfterLast('/'),
      path = path,
      videoCount = 0,
      totalSize = 0L,
      totalDuration = 0L,
      lastModified = 0L,
    )
  }

  return (repoFolders + extraAudioFolders).sortedBy { it.name.lowercase() }
}
