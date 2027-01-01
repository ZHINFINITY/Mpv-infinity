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
    val containingFolder = File(mediaFilePath).parent ?: return false
    return isExactFolderBlacklisted(containingFolder, blacklistedPaths)
  }

  /** Matches a folder only when it equals a blacklist entry, without recursive hiding. */
  fun isExactFolderBlacklisted(
    folderPath: String,
    blacklistedPaths: Set<String>,
  ): Boolean {
    val normalizedFolderPath = normalize(folderPath)
    return blacklistedPaths.any { blacklistedPath ->
      normalizedFolderPath.equals(normalize(blacklistedPath), ignoreCase = true)
    }
  }

  /**
   * Resolves the paths to persist for a video-scope blacklist action. A selected ancestor is
   * dropped when it would recursively hide a known but unselected descendant folder, so that
   * kept child folders stay visible. When every selected folder is suppressed the result is
   * empty; the caller must then confirm with the user before saving the original selection.
   */
  fun resolveVideoBlacklistPaths(
    selectedPaths: Set<String>,
    knownFolderPaths: Collection<String>,
  ): Set<String> {
    if (selectedPaths.isEmpty()) return emptySet()
    val normalizedSelected = selectedPaths.map { normalize(it) }
    // Precompute the known folders that are not part of the selection once, so the
    // descendant check below does not re-scan the selection for every known folder.
    val unselectedKnown =
      knownFolderPaths
        .map { normalize(it) }
        .filter { known -> normalizedSelected.none { it.equals(known, ignoreCase = true) } }
    val suppressed =
      selectedPaths.filter { path ->
        val normalizedPath = normalize(path)
        // The root "/" must match every descendant; "$normalizedPath/" would be "//".
        val prefix = if (normalizedPath == "/") "/" else "$normalizedPath/"
        unselectedKnown.none { other ->
          other.startsWith(prefix, ignoreCase = true)
        }
      }.toSet()
    // Do not fall back to the original selection: a fully suppressed selection means every
    // chosen folder would recursively hide a kept descendant, so saving it must be an explicit
    // user decision handled by the caller, not a silent default.
    return suppressed
  }

  private fun normalize(path: String): String {
    val slashNormalized = path.replace('\\', '/')
    if (slashNormalized.isEmpty()) return ""
    return slashNormalized.trimEnd('/').ifEmpty { "/" }
  }
}
