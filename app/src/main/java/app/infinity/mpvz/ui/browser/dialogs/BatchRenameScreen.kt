/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.browser.dialogs

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.infinity.mpvz.domain.media.model.Video
import app.infinity.mpvz.ui.icons.Icon
import app.infinity.mpvz.ui.icons.Icons
import app.infinity.mpvz.ui.theme.GlassDropdownMenu
import app.infinity.mpvz.utils.media.SubtitleOps
import app.infinity.mpvz.utils.permission.PermissionUtils.StorageOps
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class SiblingScan(
  val subtitleSources: List<BatchRenamePolicy.SourceFile> = emptyList(),
  val existingNamesByDirectory: Map<String, Set<String>> = emptyMap(),
  val subtitlePathByKey: Map<String, String> = emptyMap(),
)

private fun videoKey(video: Video): String = "video:${video.id}"

private fun directoryOf(video: Video): String =
  runCatching { File(video.path).parentFile?.absolutePath.orEmpty() }.getOrDefault("")

private suspend fun scanSiblingFiles(directories: Set<String>): SiblingScan =
  withContext(Dispatchers.IO) {
    val existing = mutableMapOf<String, Set<String>>()
    val sources = mutableListOf<BatchRenamePolicy.SourceFile>()
    val paths = mutableMapOf<String, String>()
    directories.filter { it.isNotBlank() }.forEach { directory ->
      val files = File(directory).listFiles()?.filter { it.isFile }.orEmpty()
      existing[directory] = files.map { it.name }.toSet()
      files.forEach { file ->
        if (SubtitleOps.isSubtitleFile(file.name)) {
          val key = file.absolutePath
          sources.add(
            BatchRenamePolicy.SourceFile(
              key = key,
              fileName = file.name,
              directory = directory,
            ),
          )
          paths[key] = file.absolutePath
        }
      }
    }
    SiblingScan(sources, existing, paths)
  }

@Composable
fun BatchRenameScreen(
  videos: List<Video>,
  onDismiss: () -> Unit,
  onRenameVideo: suspend (Video, String) -> Result<Unit>,
  onComplete: () -> Unit,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val initialVideos = remember { videos }
  val videoDirectories = remember(initialVideos) { initialVideos.associate { it.id to directoryOf(it) } }
  val videoSources =
    remember(initialVideos, videoDirectories) {
      initialVideos.map { video ->
        BatchRenamePolicy.SourceFile(
          key = videoKey(video),
          fileName = video.displayName,
          directory = videoDirectories[video.id].orEmpty(),
        )
      }
    }
  val videoByKey = remember(initialVideos) { initialVideos.associateBy { videoKey(it) } }

  var scan by remember { mutableStateOf(SiblingScan()) }
  var scanned by remember { mutableStateOf(false) }
  LaunchedEffect(initialVideos) {
    scan = scanSiblingFiles(videoDirectories.values.toSet())
    scanned = true
  }

  var baseName by remember { mutableStateOf("") }
  var selectedTab by remember { mutableIntStateOf(0) }
  var excludedKeys by remember { mutableStateOf(setOf<String>()) }
  var showSearch by remember { mutableStateOf(false) }
  var searchQuery by remember { mutableStateOf("") }
  var sortAscending by remember { mutableStateOf(true) }
  var settingsMenuOpen by remember { mutableStateOf(false) }
  var isRenaming by remember { mutableStateOf(false) }

  val plan =
    remember(videoSources, scan, baseName) {
      BatchRenamePolicy.buildPlan(
        videos = videoSources,
        subtitles = scan.subtitleSources,
        baseName = baseName,
        existingNamesByDirectory = scan.existingNamesByDirectory,
      )
    }
  val validationError = BatchRenamePolicy.validateBaseName(baseName)
  val checkedVideos = plan.videos.filter { it.key !in excludedKeys && it.needsRename }
  val checkedSubtitles = plan.subtitles.filter { it.key !in excludedKeys && it.needsRename }
  val renameCount = checkedVideos.size + checkedSubtitles.size

  val activeRows = if (selectedTab == 0) plan.videos else plan.subtitles
  val query = searchQuery.trim()
  val displayedRows =
    remember(activeRows, query, sortAscending) {
      val filtered =
        if (query.isEmpty()) {
          activeRows
        } else {
          activeRows.filter {
            it.originalName.contains(query, ignoreCase = true) ||
              it.newName.contains(query, ignoreCase = true)
          }
        }
      if (sortAscending) filtered else filtered.reversed()
    }

  fun pairedSubtitleKeys(videoRowKey: String): Set<String> =
    plan.subtitles.filter { it.pairedVideoKey == videoRowKey }.map { it.key }.toSet()

  fun toggleRow(row: BatchRenamePolicy.Row) {
    if (isRenaming) return
    val keys =
      if (row.kind == BatchRenamePolicy.Kind.VIDEO) {
        setOf(row.key) + pairedSubtitleKeys(row.key)
      } else {
        setOf(row.key)
      }
    excludedKeys = if (excludedKeys.containsAll(keys)) excludedKeys - keys else excludedKeys + keys
  }

  fun startRename() {
    if (isRenaming || validationError != null || renameCount == 0) return
    val videosToRename = checkedVideos.toList()
    val subtitlesToRename = checkedSubtitles.toList()
    isRenaming = true
    scope.launch {
      var succeeded = 0
      var failed = 0
      videosToRename.forEach { row ->
        val video = videoByKey[row.key]
        val result =
          if (video == null) {
            Result.failure<Unit>(IllegalStateException("Video not found"))
          } else {
            onRenameVideo(video, row.newName)
          }
        if (result.isSuccess) succeeded++ else failed++
      }
      subtitlesToRename.forEach { row ->
        val path = scan.subtitlePathByKey[row.key] ?: row.key
        val result = StorageOps.renameSidecarFile(context, path, row.newName)
        if (result.isSuccess) succeeded++ else failed++
      }
      isRenaming = false
      val message =
        when {
          failed == 0 -> "Renamed $succeeded file" + if (succeeded == 1) "" else "s"
          succeeded == 0 -> "Failed to rename $failed file" + if (failed == 1) "" else "s"
          else -> "Renamed $succeeded, failed $failed"
        }
      Toast.makeText(context, message, Toast.LENGTH_LONG).show()
      onComplete()
    }
  }

  Dialog(
    onDismissRequest = { if (!isRenaming) onDismiss() },
    properties =
      DialogProperties(
        usePlatformDefaultWidth = false,
        dismissOnClickOutside = false,
        dismissOnBackPress = true,
      ),
  ) {
    BackHandler(enabled = !isRenaming) { onDismiss() }
    Surface(
      modifier = Modifier.fillMaxSize(),
      color = MaterialTheme.colorScheme.background,
    ) {
      Column(
        modifier =
          Modifier.fillMaxSize()
            .systemBarsPadding()
            .padding(horizontal = 16.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          IconButton(onClick = { if (!isRenaming) onDismiss() }, enabled = !isRenaming) {
            Icon(Icons.RoundedFilled.ArrowBack, contentDescription = "Back")
          }
          Text(
            text = "Batch Rename",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
          )
          IconButton(
            onClick = {
              if (showSearch) searchQuery = ""
              showSearch = !showSearch
            },
            enabled = !isRenaming,
          ) {
            Icon(Icons.RoundedFilled.Search, contentDescription = "Search files")
          }
          IconButton(onClick = { sortAscending = !sortAscending }, enabled = !isRenaming) {
            Icon(Icons.RoundedFilled.SortByAlpha, contentDescription = "Toggle sort order")
          }
          Box {
            IconButton(onClick = { settingsMenuOpen = true }, enabled = !isRenaming) {
              Icon(Icons.RoundedFilled.Settings, contentDescription = "Options")
            }
            GlassDropdownMenu(expanded = settingsMenuOpen, onDismissRequest = { settingsMenuOpen = false }) {
              DropdownMenuItem(
                text = { Text("Select all") },
                onClick = {
                  excludedKeys = emptySet()
                  settingsMenuOpen = false
                },
              )
              DropdownMenuItem(
                text = { Text("Deselect all") },
                onClick = {
                  excludedKeys = plan.allRows.map { it.key }.toSet()
                  settingsMenuOpen = false
                },
              )
            }
          }
        }

        if (showSearch) {
          OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("Search files") },
            singleLine = true,
            enabled = !isRenaming,
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
          )
        }

        Row(
          modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          BatchRenameTab(
            label = "Videos (${plan.videos.size})",
            selected = selectedTab == 0,
            onClick = { selectedTab = 0 },
            modifier = Modifier.weight(1f),
          )
          BatchRenameTab(
            label = "Subtitles (${plan.subtitles.size})",
            selected = selectedTab == 1,
            onClick = { selectedTab = 1 },
            modifier = Modifier.weight(1f),
          )
        }

        Surface(
          shape = RoundedCornerShape(20.dp),
          color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.padding(16.dp)) {
            Text(
              text = "Base Name",
              style = MaterialTheme.typography.labelLarge,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              OutlinedTextField(
                value = baseName,
                onValueChange = { baseName = it },
                placeholder = { Text("Enter new base name…") },
                singleLine = true,
                enabled = !isRenaming,
                modifier = Modifier.weight(1f),
              )
              Button(
                onClick = { startRename() },
                enabled = scanned && !isRenaming && validationError == null && renameCount > 0,
              ) {
                Icon(
                  imageVector = Icons.RoundedFilled.Check,
                  contentDescription = null,
                  modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                  text = if (isRenaming) "Renaming…" else "Rename $renameCount files",
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
            Spacer(Modifier.height(8.dp))
            Text(
              text = "Renames videos and subtitle files simultaneously in this folder",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (validationError != null && baseName.isNotBlank()) {
              Spacer(Modifier.height(4.dp))
              Text(
                text = validationError,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
              )
            }
          }
        }

        Spacer(Modifier.height(12.dp))

        Surface(
          shape = RoundedCornerShape(20.dp),
          color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f),
          modifier = Modifier.fillMaxWidth().weight(1f),
        ) {
          if (displayedRows.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
              Text(
                text =
                  when {
                    selectedTab == 0 && plan.videos.isEmpty() -> "No videos selected"
                    selectedTab == 1 && plan.subtitles.isEmpty() -> "No matching subtitle files found"
                    else -> "No files match your search"
                  },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
              )
            }
          } else {
            LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 4.dp)) {
              itemsIndexed(
                items = displayedRows,
                key = { _, row -> row.key },
              ) { index, row ->
                BatchRenameListItem(
                  row = row,
                  checked = row.key !in excludedKeys,
                  enabled = !isRenaming,
                  onToggle = { toggleRow(row) },
                )
                if (index < displayedRows.lastIndex) {
                  HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                  )
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun BatchRenameTab(
  label: String,
  selected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val background =
    if (selected) {
      MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
    } else {
      MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
    }
  val foreground =
    if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
  Box(
    modifier =
      modifier
        .clip(RoundedCornerShape(50))
        .background(background)
        .clickable(onClick = onClick)
        .padding(vertical = 12.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = label,
      color = foreground,
      style = MaterialTheme.typography.titleSmall,
      fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
    )
  }
}

@Composable
private fun BatchRenameListItem(
  row: BatchRenamePolicy.Row,
  checked: Boolean,
  enabled: Boolean,
  onToggle: () -> Unit,
) {
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clickable(enabled = enabled, onClick = onToggle)
        .padding(vertical = 10.dp, horizontal = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = row.newName,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = "Original: ${row.originalName}",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    Spacer(Modifier.width(8.dp))
    BatchRenameCheckMark(checked = checked)
  }
}

@Composable
private fun BatchRenameCheckMark(checked: Boolean) {
  if (checked) {
    Icon(
      imageVector = Icons.RoundedFilled.CheckCircle,
      contentDescription = "Included",
      tint = MaterialTheme.colorScheme.primary,
      modifier = Modifier.size(26.dp),
    )
  } else {
    Box(
      modifier =
        Modifier.size(26.dp)
          .clip(CircleShape)
          .border(1.5.dp, MaterialTheme.colorScheme.outline, CircleShape),
    )
  }
}
