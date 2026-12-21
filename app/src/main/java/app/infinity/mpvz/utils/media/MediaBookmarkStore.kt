/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */
package app.infinity.mpvz.utils.media

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Timestamped lecture/video bookmarks with clean Markdown export.
 */
@Serializable
data class MediaBookmark(
  val id: String,
  val mediaId: String,
  val positionMs: Long,
  val note: String,
  val createdAtEpochMs: Long = 0L,
)

object MediaBookmarkStore {
  private val json = Json { ignoreUnknownKeys = true }

  fun parse(serialized: String): List<MediaBookmark> {
    if (serialized.isBlank()) return emptyList()
    return runCatching { json.decodeFromString<List<MediaBookmark>>(serialized) }
      .getOrDefault(emptyList())
  }

  fun serialize(bookmarks: List<MediaBookmark>): String = json.encodeToString(bookmarks)

  fun addBookmark(
    existing: List<MediaBookmark>,
    mediaId: String,
    positionMs: Long,
    note: String,
    id: String,
    createdAtEpochMs: Long = 0L,
  ): List<MediaBookmark> {
    val cleanNote = note.trim()
    if (mediaId.isBlank() || cleanNote.isEmpty()) return existing
    val entry = MediaBookmark(
      id = id,
      mediaId = mediaId,
      positionMs = positionMs.coerceAtLeast(0L),
      note = cleanNote,
      createdAtEpochMs = createdAtEpochMs,
    )
    return (existing.filterNot { it.id == id } + entry)
      .sortedWith(compareBy<MediaBookmark> { it.mediaId }.thenBy { it.positionMs })
  }

  fun forMedia(bookmarks: List<MediaBookmark>, mediaId: String): List<MediaBookmark> =
    bookmarks.filter { it.mediaId == mediaId }.sortedBy { it.positionMs }

  fun formatTimestamp(positionMs: Long): String {
    val totalSec = (positionMs.coerceAtLeast(0L)) / 1000L
    val hours = totalSec / 3600L
    val minutes = (totalSec % 3600L) / 60L
    val seconds = totalSec % 60L
    return if (hours > 0L) {
      "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
      "%02d:%02d".format(minutes, seconds)
    }
  }

  fun exportMarkdown(title: String, bookmarks: List<MediaBookmark>): String {
    val safeTitle = title.ifBlank { "Media Bookmarks" }
    val sorted = bookmarks.sortedBy { it.positionMs }
    if (sorted.isEmpty()) return "# $safeTitle\n\n_No bookmarks saved._\n"
    return buildString {
      append("# ").append(safeTitle).append("\n\n")
      sorted.forEach { bm ->
        append("- `[").append(formatTimestamp(bm.positionMs)).append("]` ").append(bm.note).append('\n')
      }
    }
  }
}
