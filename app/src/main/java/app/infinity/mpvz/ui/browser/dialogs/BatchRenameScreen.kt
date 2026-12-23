/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.browser.dialogs

import android.content.Context
import android.util.Log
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
import app.infinity.mpvz.utils.storage.FileTypeUtils
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class PendingSubtitleMove(
  val key: String,
  val path: String,
  val newName: String,
  val expectedFingerprint: String?,
  val pairedVideoKey: String?,
)

private data class UndoVideo(val video: Video, val oldName: String, val newName: String)

private data class UndoSubtitle(
  val oldPath: String,
  val oldName: String,
  val newName: String,
  val pairedVideoKey: String? = null,
)

private data class SiblingScan(
  val subtitleSources: List<BatchRenamePolicy.SourceFile> = emptyList(),
  val existingNamesByDirectory: Map<String, Set<String>> = emptyMap(),
  val subtitlePathByKey: Map<String, String> = emptyMap(),
  val subtitleFingerprintByKey: Map<String, String?> = emptyMap(),
  val siblingVideoNamesByDirectory: Map<String, Set<String>> = emptyMap(),
)

private fun videoKey(video: Video): String = "video:${video.id}"

private fun directoryOf(video: Video): String =
  runCatching { File(video.path).parentFile?.absolutePath.orEmpty() }.getOrDefault("")

private suspend fun scanSiblingFiles(directories: Set<String>): SiblingScan =
  withContext(Dispatchers.IO) {
    val existing = mutableMapOf<String, Set<String>>()
    val sources = mutableListOf<BatchRenamePolicy.SourceFile>()
    val paths = mutableMapOf<String, String>()
    val fingerprints = mutableMapOf<String, String?>()
    val siblingVideos = mutableMapOf<String, Set<String>>()
    directories.filter { it.isNotBlank() }.forEach { directory ->
      val files = File(directory).listFiles()?.filter { it.isFile }.orEmpty()
      existing[directory] = files.map { it.name }.toSet()
      siblingVideos[directory] =
        files
          .filter { FileTypeUtils.VIDEO_EXTENSIONS.contains(it.extension.lowercase()) }
          .map { it.name }
          .toSet()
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
          fingerprints[key] = fingerprintOf(file)
        }
      }
    }
    SiblingScan(sources, existing, paths, fingerprints, siblingVideos)
  }

private const val FINGERPRINT_SAMPLE_BYTES = 64 * 1024

private fun fingerprintOf(file: File): String? {
  if (!file.isFile) return null
  return try {
    val size = file.length()
    val digest = MessageDigest.getInstance("SHA-256")
    digest.update(size.toString().toByteArray())
    digest.update(file.lastModified().toString().toByteArray())
    val buffer = ByteArray(FINGERPRINT_SAMPLE_BYTES)
    file.inputStream().use { input ->
      var read = 0
      while (read < buffer.size) {
        val count = input.read(buffer, read, buffer.size - read)
        if (count < 0) break
        read += count
      }
      digest.update(buffer, 0, read)
    }
    if (size > FINGERPRINT_SAMPLE_BYTES * 2L) {
      RandomAccessFile(file, "r").use { raf ->
        raf.seek(size - FINGERPRINT_SAMPLE_BYTES)
        raf.readFully(buffer)
        digest.update(buffer)
      }
    }
    digest.digest().joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
  } catch (e: Exception) {
    null
  }
}

/**
 * A failed/throw rename is only treated as success when the target exists, the source is gone and
 * the target's fingerprint matches the original source captured before the operation.
 */
private suspend fun wasMovedWithEvidence(
  sourcePath: String,
  directory: String,
  newName: String,
  sourceFingerprint: String?,
): Boolean =
  withContext(Dispatchers.IO) {
    if (directory.isBlank() || sourceFingerprint == null) return@withContext false
    val source = File(sourcePath)
    val target = File(directory, newName)
    if (!target.isFile) return@withContext false
    if (source.absolutePath != target.absolutePath && source.exists()) return@withContext false
    fingerprintOf(target) == sourceFingerprint
  }

private suspend fun renameVideoSafely(
  video: Video,
  newName: String,
  onRenameVideo: suspend (Video, String) -> Result<Unit>,
  expectedFingerprint: String? = null,
): Result<Unit> {
  val directory = directoryOf(video)
  val fingerprint = withContext(Dispatchers.IO) { fingerprintOf(File(video.path)) }
  if (expectedFingerprint != null && fingerprint != expectedFingerprint) {
    return Result.failure(IllegalStateException("Video changed since preview"))
  }
  try {
    val result = onRenameVideo(video, newName)
    if (result.isSuccess) return result
    return if (wasMovedWithEvidence(video.path, directory, newName, fingerprint)) {
      Result.success(Unit)
    } else {
      result
    }
  } catch (c: CancellationException) {
    throw c
  } catch (e: Exception) {
    return if (wasMovedWithEvidence(video.path, directory, newName, fingerprint)) {
      Result.success(Unit)
    } else {
      Result.failure(e)
    }
  }
}

private suspend fun renameSubtitleSafely(
  context: Context,
  path: String,
  newName: String,
  expectedFingerprint: String?,
): Result<Unit> {
  val directory = File(path).parentFile?.absolutePath.orEmpty()
  val fingerprint = withContext(Dispatchers.IO) { fingerprintOf(File(path)) }
  if (expectedFingerprint == null || fingerprint != expectedFingerprint) {
    return Result.failure(IllegalStateException("Subtitle changed since preview"))
  }
  try {
    val result = StorageOps.renameSidecarFile(context, path, newName)
    if (result.isSuccess) {
      val target = File(directory, newName)
      // renameSidecarFile succeeds only after the source name was removed. A concurrent writer
      // can recreate the source path; that does not undo the move, so check only the target.
      if (!target.isFile) {
        return Result.failure(IllegalStateException("Subtitle rename could not be verified"))
      }
      if (path != target.absolutePath && File(path).exists()) {
        Log.w("BatchRenameScreen", "Source path reappeared after subtitle move: $path")
      }
      return Result.success(Unit)
    }
    return if (wasMovedWithEvidence(path, directory, newName, fingerprint)) {
      Result.success(Unit)
    } else {
      result
    }
  } catch (c: CancellationException) {
    throw c
  } catch (e: Exception) {
    return if (wasMovedWithEvidence(path, directory, newName, fingerprint)) {
      Result.success(Unit)
    } else {
      Result.failure(e)
    }
  }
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
  var anyMutation by remember { mutableStateOf(false) }
  var succeededCount by remember { mutableIntStateOf(0) }
  var reachedVideoKeys by remember { mutableStateOf(setOf<String>()) }
  var pendingVideoRows by remember { mutableStateOf(listOf<BatchRenamePolicy.Row>()) }
  var pendingSubtitles by remember { mutableStateOf(listOf<PendingSubtitleMove>()) }
  var videoFingerprints by remember { mutableStateOf(mapOf<String, String?>()) }
  var baseNameEdited by remember { mutableStateOf(false) }
  var seasonInput by remember { mutableStateOf("") }
  var offsetInput by remember { mutableStateOf("") }
  var format by remember { mutableStateOf(BatchRenamePolicy.NameFormat.EP_SEASON_BASE) }
  var formatMenuOpen by remember { mutableStateOf(false) }
  var undoVideoMoves by remember { mutableStateOf(listOf<UndoVideo>()) }
  var undoSubtitleMoves by remember { mutableStateOf(listOf<UndoSubtitle>()) }
  val hasPendingRetry = pendingVideoRows.isNotEmpty() || pendingSubtitles.isNotEmpty()
  val pendingCount = pendingVideoRows.size + pendingSubtitles.size
  val undoCount = undoVideoMoves.size + undoSubtitleMoves.size
  val hasUndo = undoCount > 0
  val manualSeason = seasonInput.trim().toIntOrNull()
  val episodeOffset = offsetInput.trim().toIntOrNull() ?: 0

  LaunchedEffect(scanned, videoSources) {
    if (scanned && !baseNameEdited && baseName.isBlank()) {
      val suggested = BatchRenamePolicy.suggestBaseName(videoSources)
      if (suggested.isNotBlank()) baseName = suggested
    }
  }

  val plan =
    remember(videoSources, scan, baseName, manualSeason, episodeOffset, format) {
      BatchRenamePolicy.buildPlan(
        videos = videoSources,
        subtitles = scan.subtitleSources,
        baseName = baseName,
        existingNamesByDirectory = scan.existingNamesByDirectory,
        siblingVideoNamesByDirectory = scan.siblingVideoNamesByDirectory,
        manualSeason = manualSeason,
        episodeOffset = episodeOffset,
        format = format,
      )
    }
  val validationError = BatchRenamePolicy.validateBaseName(baseName)
  val videoRowsByKey = plan.videos.associateBy { it.key }
  val checkedVideos = plan.videos.filter { it.key !in excludedKeys && it.needsRename }
  val checkedSubtitles =
    plan.subtitles.filter { row ->
      if (row.key in excludedKeys || !row.needsRename) return@filter false
      val videoRow = row.pairedVideoKey?.let { videoRowsByKey[it] } ?: return@filter true
      !videoRow.needsRename || videoRow.key !in excludedKeys
    }
  val renameCount = checkedVideos.size + checkedSubtitles.size
  val includedConflicts = plan.conflicts.filter { it.key !in excludedKeys }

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
    if (isRenaming || hasPendingRetry) return
    when (row.kind) {
      BatchRenamePolicy.Kind.VIDEO -> {
        val keys = setOf(row.key) + pairedSubtitleKeys(row.key)
        excludedKeys =
          if (row.key in excludedKeys) excludedKeys - keys else excludedKeys + keys
      }
      BatchRenamePolicy.Kind.SUBTITLE -> {
        if (row.key in excludedKeys) {
          val pairedKey = row.pairedVideoKey
          excludedKeys =
            excludedKeys - setOf(row.key) - (if (pairedKey != null) setOf(pairedKey) else emptySet())
        } else {
          excludedKeys = excludedKeys + row.key
        }
      }
    }
  }

  fun closeScreen() {
    if (isRenaming) return
    if (anyMutation) onComplete() else onDismiss()
  }

  suspend fun runPending(
    videosToRename: List<BatchRenamePolicy.Row>,
    subtitlesToRename: List<PendingSubtitleMove>,
  ) {
    var succeeded = succeededCount
    var failedOperations = 0
    var skippedSubtitles = 0
    val reached = reachedVideoKeys.toMutableSet()
    val failedVideos = mutableListOf<BatchRenamePolicy.Row>()
    val failedSubtitles = mutableListOf<PendingSubtitleMove>()
    pendingVideoRows = videosToRename
    pendingSubtitles = subtitlesToRename
    val missingFingerprintRows = videosToRename.filter { it.key !in videoFingerprints }
    if (missingFingerprintRows.isNotEmpty()) {
      val captured =
        withContext(Dispatchers.IO) {
          missingFingerprintRows.associate { row ->
            val video = videoByKey[row.key]
            row.key to video?.let { fingerprintOf(File(it.path)) }
          }
        }
      videoFingerprints = videoFingerprints + captured
    }
    try {
      videosToRename.forEach { row ->
        val video = videoByKey[row.key]
        // Finish each move and publish its record even if the screen leaves the composition.
        val result =
          withContext(NonCancellable) {
            if (video == null) {
              Result.failure<Unit>(IllegalStateException("Video not found"))
            } else {
              renameVideoSafely(
                video,
                row.newName,
                onRenameVideo,
                expectedFingerprint = videoFingerprints[row.key],
              )
            }
          }
        if (result.isSuccess) {
          succeeded++
          anyMutation = true
          reached.add(row.key)
          reachedVideoKeys = reached.toSet()
          succeededCount = succeeded
          pendingVideoRows = pendingVideoRows.filterNot { it.key == row.key }
          if (video != null) {
            undoVideoMoves = undoVideoMoves + UndoVideo(video, row.originalName, row.newName)
          }
        } else {
          failedOperations++
          failedVideos.add(row)
        }
      }
      subtitlesToRename.forEach { pending ->
        val pairedKey = pending.pairedVideoKey
        if (pairedKey != null && pairedKey !in reached) {
          skippedSubtitles++
          failedSubtitles.add(pending)
          return@forEach
        }
        val result =
          withContext(NonCancellable) {
            renameSubtitleSafely(context, pending.path, pending.newName, pending.expectedFingerprint)
          }
        if (result.isSuccess) {
          succeeded++
          anyMutation = true
          succeededCount = succeeded
          pendingSubtitles = pendingSubtitles.filterNot { it.key == pending.key }
          undoSubtitleMoves =
            undoSubtitleMoves +
              UndoSubtitle(
                pending.path,
                File(pending.path).name,
                pending.newName,
                pending.pairedVideoKey,
              )
        } else {
          failedOperations++
          failedSubtitles.add(pending)
        }
      }
    } catch (c: CancellationException) {
      if (anyMutation) runCatching { onComplete() }
      throw c
    } finally {
      isRenaming = false
    }
    val conflictCount = includedConflicts.size
    val suffixText = if (skippedSubtitles == 1) "subtitle" else "subtitles"
    val incomplete = failedVideos.size + failedSubtitles.size
    val message =
      when {
        incomplete == 0 && conflictCount == 0 ->
          "Renamed $succeeded file" + if (succeeded == 1) "" else "s"
        succeeded == 0 && failedOperations == 0 && conflictCount == 0 ->
          "Skipped $skippedSubtitles $suffixText"
        else -> buildString {
          append("Renamed $succeeded, failed $failedOperations")
          if (skippedSubtitles > 0) append(", skipped $skippedSubtitles $suffixText")
          if (conflictCount > 0) append(", $conflictCount skipped (no free name)")
          if (incomplete > 0) append("; $incomplete still need retry")
        }
      }
    runCatching { Toast.makeText(context, message, Toast.LENGTH_LONG).show() }
    if (incomplete == 0 && undoVideoMoves.isEmpty() && undoSubtitleMoves.isEmpty()) {
      onComplete()
    }
  }

  fun startUndo() {
    if (isRenaming) return
    val previousPendingVideos = pendingVideoRows
    val previousPendingSubtitles = pendingSubtitles
    val previousReachedVideoKeys = reachedVideoKeys
    // Forward retries are no longer valid once an undo starts.
    pendingVideoRows = emptyList()
    pendingSubtitles = emptyList()
    reachedVideoKeys = emptySet()
    isRenaming = true
    scope.launch {
      var undone = 0
      var failed = 0
      val failedVideos = mutableListOf<UndoVideo>()
      val failedSubtitles = mutableListOf<UndoSubtitle>()
      try {
        undoVideoMoves.asReversed().forEach { move ->
          val parent = runCatching { File(move.video.path).parentFile }.getOrNull()
          val destination = parent?.let { File(it, move.oldName) }
          val currentPath = parent?.let { File(it, move.newName).absolutePath } ?: move.video.path
          if (destination == null || destination.exists()) {
            failed++
            failedVideos.add(move)
            return@forEach
          }
          val currentVideo = move.video.copy(path = currentPath, displayName = move.newName)
          val result = renameVideoSafely(currentVideo, move.oldName, onRenameVideo)
          if (result.isSuccess) {
            undone++
          } else {
            failed++
            failedVideos.add(move)
          }
        }
        val failedVideoKeys = failedVideos.map { videoKey(it.video) }.toSet()
        undoSubtitleMoves.asReversed().forEach { move ->
          val pairedKey = move.pairedVideoKey
          if (pairedKey != null && pairedKey in failedVideoKeys) {
            failed++
            failedSubtitles.add(move)
            return@forEach
          }
          val parent = runCatching { File(move.oldPath).parentFile }.getOrNull()
          val destination = parent?.let { File(it, move.oldName) }
          val currentPath = parent?.let { File(it, move.newName).absolutePath }
          if (currentPath == null || destination == null || destination.exists()) {
            failed++
            failedSubtitles.add(move)
            return@forEach
          }
          val fingerprint = withContext(Dispatchers.IO) { fingerprintOf(File(currentPath)) }
          val result = renameSubtitleSafely(context, currentPath, move.oldName, fingerprint)
          if (result.isSuccess) {
            undone++
          } else {
            failed++
            failedSubtitles.add(move)
          }
        }
      } finally {
        isRenaming = false
      }
      undoVideoMoves = failedVideos.asReversed()
      undoSubtitleMoves = failedSubtitles.asReversed()
      if (undone == 0 && failed > 0) {
        // Nothing was reversed, so keep the forward Retry option available.
        pendingVideoRows = previousPendingVideos
        pendingSubtitles = previousPendingSubtitles
        reachedVideoKeys = previousReachedVideoKeys
      }
      if (failed == 0) {
        Toast.makeText(context, "Undid $undone file" + if (undone == 1) "" else "s", Toast.LENGTH_LONG).show()
        onComplete()
      } else {
        Toast.makeText(
          context,
          "Undid $undone, failed $failed. You can retry undo.",
          Toast.LENGTH_LONG,
        ).show()
      }
    }
  }

  fun startRename() {
    if (isRenaming || !scanned) return
    val videosToRun: List<BatchRenamePolicy.Row>
    val subtitlesToRun: List<PendingSubtitleMove>
    if (hasPendingRetry) {
      videosToRun = pendingVideoRows
      subtitlesToRun = pendingSubtitles
    } else {
      if (validationError != null || renameCount == 0) return
      videosToRun = checkedVideos.toList()
      subtitlesToRun =
        checkedSubtitles.map { row ->
          PendingSubtitleMove(
            key = row.key,
            path = scan.subtitlePathByKey[row.key] ?: row.key,
            newName = row.newName,
            expectedFingerprint = scan.subtitleFingerprintByKey[row.key],
            pairedVideoKey = row.pairedVideoKey,
          )
        }
      // Videos already at their planned target name count as reached without a rename.
      reachedVideoKeys = plan.videos.filter { !it.needsRename }.map { it.key }.toSet()
      videoFingerprints = emptyMap()
      pendingVideoRows = emptyList()
      pendingSubtitles = emptyList()
    }
    isRenaming = true
    scope.launch { runPending(videosToRun, subtitlesToRun) }
  }

  Dialog(
    onDismissRequest = { closeScreen() },
    properties =
      DialogProperties(
        usePlatformDefaultWidth = false,
        dismissOnClickOutside = false,
        dismissOnBackPress = true,
      ),
  ) {
    BackHandler(enabled = !isRenaming) { closeScreen() }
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
          IconButton(onClick = { closeScreen() }, enabled = !isRenaming) {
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
                enabled = !hasPendingRetry,
                onClick = {
                  excludedKeys = emptySet()
                  settingsMenuOpen = false
                },
              )
              DropdownMenuItem(
                text = { Text("Deselect all") },
                enabled = !hasPendingRetry,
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
            if (hasUndo) {
              Text(
                text = "Renamed $undoCount file" + if (undoCount == 1) "" else "s",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
              )
              Spacer(Modifier.height(4.dp))
              Text(
                text =
                  if (hasPendingRetry) {
                    "$pendingCount files still need attention."
                  } else {
                    "You can undo this batch now."
                  },
                style = MaterialTheme.typography.bodySmall,
                color = if (hasPendingRetry) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
              )
              Spacer(Modifier.height(10.dp))
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Button(onClick = { startUndo() }, enabled = !isRenaming, modifier = Modifier.weight(1f)) {
                  Text("Undo", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (hasPendingRetry) {
                  Button(
                    onClick = { startRename() },
                    enabled = !isRenaming,
                    modifier = Modifier.weight(1f),
                  ) {
                    Text("Retry $pendingCount", maxLines = 1, overflow = TextOverflow.Ellipsis)
                  }
                }
                Button(onClick = { onComplete() }, enabled = !isRenaming, modifier = Modifier.weight(1f)) {
                  Text("Done", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
              }
            } else {
              Text(
                text = "Base Name",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              Spacer(Modifier.height(6.dp))
              OutlinedTextField(
                value = baseName,
                onValueChange = {
                  baseName = it
                  baseNameEdited = true
                },
                placeholder = { Text("New base name") },
                singleLine = true,
                enabled = !isRenaming && !hasPendingRetry,
                modifier = Modifier.fillMaxWidth(),
              )
              Spacer(Modifier.height(8.dp))
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                OutlinedTextField(
                  value = seasonInput,
                  onValueChange = { input ->
                    if (input.length <= 2 && input.all { it.isDigit() }) seasonInput = input
                  },
                  label = { Text("Season") },
                  placeholder = { Text("Auto") },
                  singleLine = true,
                  enabled = !isRenaming && !hasPendingRetry,
                  modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                  value = offsetInput,
                  onValueChange = { input ->
                    if (input.length <= 4 && input.matches(Regex("-?\\d*"))) offsetInput = input
                  },
                  label = { Text("Number offset") },
                  placeholder = { Text("0") },
                  singleLine = true,
                  enabled = !isRenaming && !hasPendingRetry,
                  modifier = Modifier.weight(1f),
                )
              }
              Spacer(Modifier.height(6.dp))
              Text(
                text = "Season: empty = auto, 0 = no season. Offset is added to episode numbers.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              Spacer(Modifier.height(8.dp))
              Box(modifier = Modifier.fillMaxWidth()) {
                Row(
                  modifier =
                    Modifier.fillMaxWidth()
                      .clip(RoundedCornerShape(12.dp))
                      .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                      .clickable(enabled = !isRenaming && !hasPendingRetry) { formatMenuOpen = true }
                      .padding(horizontal = 12.dp, vertical = 12.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Text(
                    text = "Format: ${format.label}",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                  )
                  Icon(Icons.RoundedFilled.ArrowDropDown, contentDescription = "Choose name format")
                }
                GlassDropdownMenu(
                  expanded = formatMenuOpen,
                  onDismissRequest = { formatMenuOpen = false },
                ) {
                  BatchRenamePolicy.NameFormat.entries.forEach { option ->
                    DropdownMenuItem(
                      text = { Text(option.label) },
                      onClick = {
                        format = option
                        formatMenuOpen = false
                      },
                    )
                  }
                }
              }
              Spacer(Modifier.height(10.dp))
              Button(
                onClick = { startRename() },
                enabled =
                  scanned &&
                    !isRenaming &&
                    (hasPendingRetry || (validationError == null && renameCount > 0)),
                modifier = Modifier.fillMaxWidth(),
              ) {
                Icon(
                  imageVector = Icons.RoundedFilled.Check,
                  contentDescription = null,
                  modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                  text =
                    when {
                      isRenaming -> "Renaming…"
                      hasPendingRetry -> "Retry $pendingCount files"
                      else -> "Rename $renameCount files"
                    },
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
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
              if (includedConflicts.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                val conflictText =
                  if (includedConflicts.size == 1) {
                    includedConflicts.first().message
                  } else {
                    "${includedConflicts.first().message} (+${includedConflicts.size - 1} more)"
                  }
                Text(
                  text = conflictText,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.error,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              if (hasPendingRetry) {
                Spacer(Modifier.height(4.dp))
                Text(
                  text = "$pendingCount files still need attention. Retry, or go back to refresh the list.",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.error,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                )
              }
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
                  enabled = !isRenaming && !hasPendingRetry,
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
        color =
          if (row.conflict != null) MaterialTheme.colorScheme.error
          else MaterialTheme.colorScheme.onSurface,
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
      val conflict = row.conflict
      if (conflict != null) {
        Text(
          text = conflict,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.error,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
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
