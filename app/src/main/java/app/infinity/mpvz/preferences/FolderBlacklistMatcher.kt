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

  private fun normalize(path: String): String {
    val slashNormalized = path.replace('\\', '/')
    if (slashNormalized.isEmpty()) return ""
    return slashNormalized.trimEnd('/').ifEmpty { "/" }
  }
}
