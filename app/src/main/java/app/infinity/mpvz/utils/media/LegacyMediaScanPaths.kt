/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.utils.media

import java.io.File

/**
 * Collects individual media file paths under [root] for pre-Q MediaScanner releases, where a
 * directory submission does not index its descendants. Enumeration mirrors folder scanning's
 * depth and skip rules, and never returns a directory path that the legacy scanner would treat as
 * a single file.
 */
internal fun collectLegacyMediaScanPaths(
  root: File,
  isSupportedMediaFile: (File) -> Boolean,
  shouldSkipFolder: (File) -> Boolean,
  shouldSkipFile: (File) -> Boolean,
  maxDepth: Int = 20,
): List<String> {
  if (!root.exists() || !root.canRead() || !root.isDirectory) return emptyList()
  val paths = ArrayList<String>()
  val pending = ArrayDeque<Pair<File, Int>>()
  pending.add(root to 0)
  while (pending.isNotEmpty()) {
    val (directory, depth) = pending.removeFirst()
    if (depth >= maxDepth) continue
    if (directory != root) {
      if (!directory.exists() || !directory.canRead() || !directory.isDirectory) continue
      if (shouldSkipFolder(directory)) continue
    }
    val entries =
      try {
        directory.listFiles()
      } catch (e: SecurityException) {
        null
      } ?: continue
    for (entry in entries) {
      try {
        when {
          entry.isDirectory -> pending.add(entry to depth + 1)
          entry.isFile -> {
            if (!shouldSkipFile(entry) && isSupportedMediaFile(entry)) {
              paths.add(entry.absolutePath)
            }
          }
        }
      } catch (e: SecurityException) {
        continue
      }
    }
  }
  return paths
}
