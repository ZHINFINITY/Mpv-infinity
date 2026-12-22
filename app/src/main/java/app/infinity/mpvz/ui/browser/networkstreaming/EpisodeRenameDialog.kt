/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.browser.networkstreaming

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import app.infinity.mpvz.utils.media.OpenDocumentTreeContract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class RenameOutcome(
  val renamed: Int,
  val failed: List<String>,
)

@Composable
fun EpisodeRenameDialog(
  onDismiss: () -> Unit,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var folderName by remember { mutableStateOf<String?>(null) }
  var renames by remember { mutableStateOf<List<EpisodeRename>>(emptyList()) }
  var status by remember { mutableStateOf<String?>(null) }
  var failures by remember { mutableStateOf<List<String>>(emptyList()) }
  var selectedUri by remember { mutableStateOf<Uri?>(null) }
  var busy by remember { mutableStateOf(false) }

  fun scan(uri: Uri) {
    if (busy) return
    scope.launch {
      busy = true
      failures = emptyList()
      val result =
        runCatching {
          withContext(Dispatchers.IO) {
            runCatching {
              context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
              )
            }
            val tree = DocumentFile.fromTreeUri(context, uri) ?: error("Could not open folder")
            val name = tree.name ?: "Folder"
            val names = tree.listFiles().filter { it.isFile }.mapNotNull { it.name }
            name to EpisodeRenamePolicy.propose(names)
          }
        }
      result
        .onSuccess { (name, proposals) ->
          folderName = name
          renames = proposals
          status =
            if (proposals.isEmpty()) {
              "No episode files with recognizable S01E02-style markers were found"
            } else {
              "${proposals.size} file${if (proposals.size == 1) "" else "s"} will be renamed"
            }
        }.onFailure {
          renames = emptyList()
          status = "Could not read folder"
        }
      busy = false
    }
  }

  fun applyRenames(uri: Uri) {
    val pending = renames
    if (busy || pending.isEmpty()) return
    scope.launch {
      busy = true
      val outcome =
        try {
          withContext(Dispatchers.IO) {
            val tree = DocumentFile.fromTreeUri(context, uri)
              ?: return@withContext RenameOutcome(0, pending.map { "${it.originalName}: folder unavailable" })
            val current = tree.listFiles().filter { it.isFile }
            val byName = current.mapNotNull { doc -> doc.name?.let { it to doc } }.toMap()
            val occupied = byName.keys.map { it.lowercase() }.toMutableSet()
            val failed = mutableListOf<String>()
            var renamed = 0
            pending.forEach { rename ->
              coroutineContext.ensureActive()
              val doc = byName[rename.originalName]
              if (doc == null) {
                failed += "${rename.originalName} → ${rename.proposedName}: file missing"
                return@forEach
              }
              val originalKey = rename.originalName.lowercase()
              val targetKey = rename.proposedName.lowercase()
              if (targetKey != originalKey && targetKey in occupied) {
                failed += "${rename.originalName} → ${rename.proposedName}: name already in use"
                return@forEach
              }
              val ok = runCatching { doc.renameTo(rename.proposedName) }.getOrDefault(false)
              val actualName = runCatching { doc.name }.getOrNull()
              if (ok) {
                // The provider may store a different name on collision; track whatever it stored.
                occupied.remove(originalKey)
                occupied += (actualName ?: rename.proposedName).lowercase()
              }
              if (ok && actualName == rename.proposedName) {
                renamed++
              } else {
                val reason =
                  if (actualName != null && actualName != rename.proposedName) {
                    "renamed to $actualName instead"
                  } else {
                    "rename failed"
                  }
                failed += "${rename.originalName} → ${rename.proposedName}: $reason"
              }
            }
            RenameOutcome(renamed, failed)
          }
        } catch (cancellation: CancellationException) {
          throw cancellation
        } catch (error: Exception) {
          RenameOutcome(0, pending.map { "${it.originalName}: ${error.message ?: "rename failed"}" })
        }
      renames = emptyList()
      failures = outcome.failed
      status =
        if (outcome.failed.isEmpty()) {
          "Renamed ${outcome.renamed} file${if (outcome.renamed == 1) "" else "s"}"
        } else {
          "Renamed ${outcome.renamed}, ${outcome.failed.size} not renamed"
        }
      busy = false
    }
  }

  val folderPicker =
    rememberLauncherForActivityResult(OpenDocumentTreeContract()) { uri ->
      if (uri != null) {
        selectedUri = uri
        scan(uri)
      } else {
        status = "No folder selected"
      }
    }

  AlertDialog(
    onDismissRequest = { if (!busy) onDismiss() },
    title = { Text("Rename episodes") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text =
            if (folderName == null) {
              "Pick a folder of downloaded episodes. Names like S01E02 are made consistent so playback order isn't scrambled. Everything runs on this device."
            } else {
              "Folder: $folderName"
            },
          style = MaterialTheme.typography.bodyMedium,
        )
        status?.let { message ->
          Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (failures.isNotEmpty()) {
          LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 120.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            items(failures) { line ->
              Text(
                text = line,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
        }
        if (renames.isNotEmpty()) {
          LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            items(renames, key = { it.originalName }) { rename ->
              Column {
                Text(
                  text = rename.originalName,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = "→ ${rename.proposedName}",
                  style = MaterialTheme.typography.bodyMedium,
                  fontWeight = FontWeight.Medium,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.padding(start = 8.dp),
                )
              }
            }
          }
        }
      }
    },
    confirmButton = {
      when {
        selectedUri == null -> {
          TextButton(onClick = { folderPicker.launch(null) }, enabled = !busy) { Text("Choose folder") }
        }
        renames.isNotEmpty() -> {
          TextButton(
            onClick = { selectedUri?.let { applyRenames(it) } },
            enabled = !busy,
          ) { Text(if (busy) "Working…" else "Rename") }
        }
        else -> {
          TextButton(onClick = { folderPicker.launch(null) }, enabled = !busy) { Text("Choose another folder") }
        }
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, enabled = !busy) { Text("Close") }
    },
  )
}
