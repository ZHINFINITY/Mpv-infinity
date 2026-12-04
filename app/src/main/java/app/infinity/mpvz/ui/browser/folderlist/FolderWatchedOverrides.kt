/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */
package app.infinity.mpvz.ui.browser.folderlist

import android.content.Context
import java.util.Locale

/**
 * Persisted "mark folder as watched / unwatched" state, shared by every surface that lists videos
 * or folders (album browser, folder video list, file manager).
 *
 * Keys are folder paths. A mark on a folder applies to every video at or below that folder, which
 * is what users expect from a folder-level mark; a mark on a deeper folder wins over an ancestor
 * mark. Numeric MediaStore bucket ids (no `/`) only match exactly.
 */
internal object FolderWatchedOverrides {
  const val PREFS_NAME = "folder_watched_overrides"
  private const val KEY = "values"
  private const val SEPARATOR = '\u001f'

  fun normalize(path: String): String = path.trim().trimEnd('/').lowercase(Locale.ROOT)

  fun encode(values: Map<String, Boolean>): Set<String> =
    values.entries
      .filter { it.key.isNotBlank() }
      .mapTo(linkedSetOf()) { "${normalize(it.key)}$SEPARATOR${if (it.value) 1 else 0}" }

  fun decode(entries: Set<String>?): Map<String, Boolean> {
    if (entries.isNullOrEmpty()) return emptyMap()
    val decoded = linkedMapOf<String, Boolean>()
    entries.forEach { entry ->
      val split = entry.split(SEPARATOR)
      if (split.size != 2) return@forEach
      val watched =
        when (split[1]) {
          "1" -> true
          "0" -> false
          else -> return@forEach
        }
      decoded[normalize(split[0])] = watched
    }
    return decoded
  }

  /**
   * Resolves the effective folder mark for [folderPath]: the mark on the folder itself, else the
   * nearest marked ancestor. `null` means the folder is not marked and inherits nothing.
   */
  fun resolve(
    overrides: Map<String, Boolean>,
    folderPath: String,
  ): Boolean? {
    if (overrides.isEmpty() || folderPath.isBlank()) return null
    val normalized = normalize(folderPath)
    overrides[normalized]?.let { return it }
    if (!normalized.contains('/')) return null
    var current = normalized
    while (true) {
      val index = current.lastIndexOf('/')
      if (index <= 0) return null
      current = current.substring(0, index)
      overrides[current]?.let { return it }
    }
  }

  /** Folder key for a media file path; content URIs and blank paths have no folder key. */
  fun folderPathOf(filePath: String): String? {
    val trimmed = filePath.trim()
    if (trimmed.isEmpty() || !trimmed.contains('/')) return null
    val parent = trimmed.substringBeforeLast('/', missingDelimiterValue = "")
    return parent.ifBlank { null }
  }

  fun load(context: Context): Map<String, Boolean> =
    runCatching {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        decode(prefs.getStringSet(KEY, emptySet()))
      }
      .getOrDefault(emptyMap())

  fun save(
    context: Context,
    values: Map<String, Boolean>,
  ) {
    context
      .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      .edit()
      .putStringSet(KEY, encode(values))
      .apply()
  }

  /** Sets (or with `watched == null` clears) the mark on one folder, keeping other marks. */
  fun setOverride(
    context: Context,
    folderPath: String,
    watched: Boolean?,
  ) {
    val key = normalize(folderPath)
    if (key.isEmpty()) return
    val updated = load(context).toMutableMap()
    if (watched == null) updated.remove(key) else updated[key] = watched
    save(context, updated)
  }
}
