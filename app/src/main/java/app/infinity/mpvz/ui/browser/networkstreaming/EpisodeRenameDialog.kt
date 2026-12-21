/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.browser.networkstreaming

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile

@Composable
fun EpisodeRenameDialog(
  onDismiss: () -> Unit,
) {
  val context = LocalContext.current
  var folderName by remember { mutableStateOf<String?>(null) }
  var renames by remember { mutableStateOf<List<EpisodeRename>>(emptyList()) }
  var status by remember { mutableStateOf<String?>(null) }
  var scanned by remember { mutableStateOf(false) }

  fun scan(uri: android.net.Uri) {
    runCatching {
      context.contentResolver.takePersistableUriPermission(
        uri,
        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
      )
    }
    val tree = DocumentFile.fromTreeUri(context, uri)
    if (tree == null) {
      status = "Could not open folder"
      scanned = true
      return
    }
    folderName = tree.name ?: "Folder"
    val children = tree.listFiles().filter { it.isFile && it.name != null }
    val names = children.mapNotNull { it.name }
    renames = EpisodeRenamePolicy.propose(names)
    scanned = true
    status =
      if (renames.isEmpty()) {
        "No episode files with recognizable S01E02-style markers were found"
      } else {
        "${renames.size} file${if (renames.size == 1) "" else "s"} will be renamed"
      }
  }

  var selectedUri by remember { mutableStateOf<android.net.Uri?>(null) }

  val folderPicker =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
      if (uri != null) {
        selectedUri = uri
        runCatching { scan(uri) }.onFailure {
          status = "Could not read folder"
          scanned = true
        }
      }
    }

  fun applyRenames(uri: android.net.Uri) {
    val tree = DocumentFile.fromTreeUri(context, uri) ?: return
    val filesByName = tree.listFiles().filter { it.isFile }.associateBy { it.name }
    var renamed = 0
    var failed = 0
    renames.forEach { rename ->
      val doc = filesByName[rename.originalName] ?: return@forEach
      val ok = runCatching { doc.renameTo(rename.proposedName) }.getOrDefault(false)
      if (ok) renamed++ else failed++
    }
    status =
      if (failed == 0) {
        "Renamed $renamed file${if (renamed == 1) "" else "s"}"
      } else {
        "Renamed $renamed, failed $failed"
      }
    renames = emptyList()
    scanned = true
  }

  AlertDialog(
    onDismissRequest = onDismiss,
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
          TextButton(onClick = { folderPicker.launch(null) }) { Text("Choose folder") }
        }
        renames.isNotEmpty() -> {
          TextButton(onClick = { selectedUri?.let { applyRenames(it) } }) { Text("Rename") }
        }
        else -> {
          TextButton(onClick = { folderPicker.launch(null) }) { Text("Choose another folder") }
        }
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Close") }
    },
  )
}
