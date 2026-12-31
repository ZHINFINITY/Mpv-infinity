/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.preferences

import java.io.File

/**
 * Matches blacklist entries to individual folder paths.
 *
 * A blacklisted folder also hides its descendants, so an ignored parent folder hides
 * every folder beneath it. Matching is case-insensitive and requires a path boundary
 * (exact path or a `/`-delimited prefix) to avoid hiding sibling folders whose names
 * merely start with the ignored path.
 */
internal object FolderBlacklistMatcher {
  fun isBlacklisted(
    folderPath: String,
    blacklistedPaths: Set<String>,
  ): Boolean {
    val normalizedFolderPath = normalize(folderPath)
    return blacklistedPaths.any { blacklistedPath ->
      val normalizedBlacklistedPath = normalize(blacklistedPath)
      if (normalizedBlacklistedPath == "/") return@any true
      normalizedFolderPath.equals(normalizedBlacklistedPath, ignoreCase = true) ||
        normalizedFolderPath.startsWith(normalizedBlacklistedPath + "/", ignoreCase = true)
    }
  }

  fun isMediaFileBlacklisted(
    mediaFilePath: String,
    blacklistedPaths: Set<String>,
  ): Boolean {
    val containingFolder = normalize(File(mediaFilePath).parent ?: return false)
    return blacklistedPaths.any { blacklistedPath ->
      containingFolder.equals(normalize(blacklistedPath), ignoreCase = true)
    }
  }

  /**
   * Resolves the paths to persist for a video-scope blacklist action. A selected ancestor is
   * dropped when it would recursively hide a known but unselected descendant folder, so that
   * kept child folders stay visible. If suppression would discard every selected folder,
   * the explicit selection is preserved as-is instead of producing an empty blacklist.
   */
  fun resolveVideoBlacklistPaths(
    selectedPaths: Set<String>,
    knownFolderPaths: Collection<String>,
  ): Set<String> {
    if (selectedPaths.isEmpty()) return emptySet()
    val normalizedSelected = selectedPaths.mapTo(HashSet()) { normalize(it).lowercase() }
    val suppressed =
      selectedPaths.filter { path ->
        val normalizedPath = normalize(path).lowercase()
        knownFolderPaths.none { other ->
          val normalizedOther = normalize(other).lowercase()
          normalizedOther !in normalizedSelected &&
            normalizedOther.startsWith("$normalizedPath/")
        }
      }.toSet()
    return suppressed.ifEmpty { selectedPaths }
  }

  private fun normalize(path: String): String {
    val slashNormalized = path.replace('\\', '/')
    if (slashNormalized.isEmpty()) return ""
    return slashNormalized.trimEnd('/').ifEmpty { "/" }
  }
}
