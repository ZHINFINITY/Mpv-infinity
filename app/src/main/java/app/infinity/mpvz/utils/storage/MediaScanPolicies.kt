/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.utils.storage

import java.io.File
import java.io.IOException
import java.util.Locale

internal fun shouldRunFilesystemVideoCheck(
  forceFileSystemCheck: Boolean,
  mediaStoreResultCount: Int,
  providerReadSucceeded: Boolean = true,
): Boolean =
  forceFileSystemCheck || !providerReadSucceeded || mediaStoreResultCount == 0

/**
 * True when [directory] is absent on disk, is inside a readable, searchable [volumeRoots] entry
 * that is still mounted, and has an accessible ancestor within that volume so the absence is a
 * confirmed removal rather than unreadable or unmounted storage.
 */
internal fun isConfirmedMissingStorageDirectory(
  directory: File,
  volumeRoots: Collection<File>,
): Boolean {
  if (directory.exists()) return false
  val directoryKey = storagePathKey(directory.absolutePath) ?: return false
  val volumeRoot =
    volumeRoots
      .mapNotNull { root ->
        val rootKey = storagePathKey(root.absolutePath) ?: return@mapNotNull null
        if (directoryKey != rootKey && !directoryKey.startsWith("$rootKey/")) {
          return@mapNotNull null
        }
        root to rootKey
      }
      .maxByOrNull { (_, rootKey) -> rootKey.length }
      ?.first
      ?: return false
  return runCatching {
    if (
      !volumeRoot.exists() ||
        !volumeRoot.isDirectory ||
        !volumeRoot.canRead() ||
        !volumeRoot.canExecute()
    ) {
      return@runCatching false
    }
    val rootKey = storagePathKey(volumeRoot.absolutePath) ?: return@runCatching false
    var ancestor = directory.parentFile ?: return@runCatching false
    while (!ancestor.exists()) {
      val ancestorKey = storagePathKey(ancestor.absolutePath) ?: return@runCatching false
      if (ancestorKey == rootKey) return@runCatching false
      ancestor = ancestor.parentFile ?: return@runCatching false
    }
    val ancestorKey = storagePathKey(ancestor.absolutePath) ?: return@runCatching false
    (ancestorKey == rootKey || ancestorKey.startsWith("$rootKey/")) &&
      ancestor.isDirectory &&
      ancestor.canRead() &&
      ancestor.canExecute()
  }.getOrDefault(false)
}

/**
 * Provider media rows whose keys are absent from [listedFileKeys], the keys returned by
 * [collectDirectoryListingEvidence] after enumeration succeeds.
 */
internal fun mediaKeysNotPresentInListing(
  providerKeys: Set<String>,
  listedFileKeys: Set<String>,
): Set<String> {
  val unlisted = hashSetOf<String>()
  for (key in providerKeys) {
    if (key !in listedFileKeys) unlisted += key
  }
  return unlisted
}

/**
 * Regular files and path keys from a successful directory listing. Known directories are excluded
 * because they cannot back a visible video row. An entry whose file status is no longer available
 * (for example, storage unmounted mid-pass) is kept as present and reported as unresolved so
 * callers neither delete its rows nor mark verification complete.
 */
internal data class DirectoryListingEvidence(
  val listedFileKeys: Set<String>,
  val regularFiles: List<File>,
  val hasUnresolvedEntries: Boolean,
)

internal fun collectDirectoryListingEvidence(files: List<File>): DirectoryListingEvidence {
  val listedFileKeys = hashSetOf<String>()
  val regularFiles = ArrayList<File>(files.size)
  var hasUnresolvedEntries = false
  for (file in files) {
    val path = normalizeStoragePath(file.absolutePath)
    if (path == null) {
      hasUnresolvedEntries = true
      continue
    }
    val key = mediaPathKey(path) ?: path
    when {
      file.isFile -> {
        listedFileKeys += key
        regularFiles += file
      }
      file.isDirectory -> Unit
      else -> {
        listedFileKeys += key
        hasUnresolvedEntries = true
      }
    }
  }
  return DirectoryListingEvidence(listedFileKeys, regularFiles, hasUnresolvedEntries)
}

internal fun isMediaPathInListing(path: String?, listedFileKeys: Set<String>): Boolean {
  val key = mediaPathKey(path) ?: return false
  return key in listedFileKeys
}

internal fun listDirectoryEntries(
  directory: File,
  strict: Boolean,
): List<File>? {
  val entries =
    try {
      directory.listFiles()
    } catch (e: Exception) {
      if (strict) {
        throw IOException("Unable to list directory: ${directory.absolutePath}", e)
      }
      return null
    }
  if (entries == null && strict) {
    throw IOException("Unable to list directory: ${directory.absolutePath}")
  }
  return entries?.toList()
}

internal fun shouldIncludePrimaryStorageInFilesystemFolderScan(
  options: MediaScanOptions,
  forceFileSystemCheck: Boolean,
): Boolean = forceFileSystemCheck || options.includeNoMediaFolders

internal fun getPrimaryStorageSupplementalScanRoots(primaryStorageRoot: File): List<File> {
  val normalizedRoot = normalizeStoragePath(primaryStorageRoot.absolutePath) ?: return emptyList()
  val candidates =
    listOf(
      File(primaryStorageRoot, "Android/data"),
      File(primaryStorageRoot, "Android/media"),
    )

  return candidates.filter { candidate ->
    val candidatePath = normalizeStoragePath(candidate.absolutePath) ?: return@filter false
    candidate.exists() &&
      candidate.canRead() &&
      candidate.isDirectory &&
      candidatePath.startsWith("$normalizedRoot/")
  }
}

internal fun isAndroidDataAccessiblePath(file: File?): Boolean {
  val normalizedPath =
    runCatching { storagePathKey(file?.absolutePath) }.getOrNull()
      ?: return false

  return normalizedPath.endsWith("/android") || normalizedPath.contains("/android/data")
}

internal fun normalizeStoragePath(path: String?): String? {
  val rawPath = path?.trim()?.replace('\\', '/') ?: return null
  if (rawPath.isBlank()) {
    return null
  }

  val collapsedSeparators = rawPath.replace(Regex("/+"), "/")
  val normalized =
    if (collapsedSeparators.length > 1) {
      collapsedSeparators.trimEnd('/')
    } else {
      collapsedSeparators
    }

  return normalized.ifBlank { "/" }
}

internal fun storagePathKey(path: String?): String? = normalizeStoragePath(path)?.lowercase(Locale.ROOT)

/**
 * Key for comparing a folder's own name (not its path). MediaStore, SAF and on-disk listings can
 * disagree about Unicode space characters (a plain space vs U+00A0) or a trailing space, which
 * made a folder's stored path stop resolving to the real directory — folders such as
 * "demon slayer" then loaded no videos while "demonslayer" worked.
 */
internal fun storageDirectoryNameKey(name: String?): String? {
  val raw = name?.takeIf { it.isNotBlank() } ?: return null
  val normalizedSpaces =
    raw.map { character ->
      if (character.isWhitespace() && character != ' ') ' ' else character
    }.joinToString("")
  return normalizedSpaces.trimEnd().lowercase(Locale.ROOT)
}

/**
 * True when [first] and [second] name the same on-disk folder, even if one side differs only by
 * Unicode space characters or a trailing space (see [storageDirectoryNameKey]).
 */
internal fun areEquivalentStorageDirectories(
  first: String?,
  second: String?,
): Boolean {
  if (areEquivalentStoragePaths(first, second)) return true
  val firstFile = first?.let(::File) ?: return false
  val secondFile = second?.let(::File) ?: return false
  if (!areEquivalentStoragePaths(firstFile.parent, secondFile.parent)) return false
  return storageDirectoryNameKey(firstFile.name) == storageDirectoryNameKey(secondFile.name)
}

/**
 * The on-disk directory behind [path], tolerating the whitespace/case differences described in
 * [storageDirectoryNameKey]. Returns null when neither the exact path nor a sibling with the same
 * normalized name is a readable directory.
 */
internal fun resolveExistingStorageDirectory(path: String?): File? {
  val normalizedPath = normalizeStoragePath(path) ?: return null
  val direct = File(normalizedPath)
  if (direct.isDirectory) return direct

  val parent = direct.parentFile ?: return null
  if (!parent.isDirectory) return null
  val wantedKey = storageDirectoryNameKey(direct.name) ?: return null
  val candidates =
    parent.listFiles()?.filter { candidate ->
      candidate.isDirectory && storageDirectoryNameKey(candidate.name) == wantedKey
    } ?: return null
  // Siblings that differ only by case or spacing are different folders, so guessing one would open
  // the wrong folder's videos; resolve only an unambiguous match (or the exact stored name).
  return candidates.firstOrNull { it.name == direct.name } ?: candidates.singleOrNull()
}

internal fun mediaPathKey(path: String?): String? {
  val normalizedPath = normalizeStoragePath(path) ?: return null
  val canonicalPath = runCatching { File(normalizedPath).canonicalPath }.getOrNull()
  return storagePathKey(canonicalPath ?: normalizedPath)
}

internal fun areEquivalentStoragePaths(
  first: String?,
  second: String?,
): Boolean {
  val firstKey = storagePathKey(first)
  val secondKey = storagePathKey(second)
  return firstKey != null && firstKey == secondKey
}

internal fun parentStoragePath(path: String?): String? {
  val normalizedPath = normalizeStoragePath(path) ?: return null
  if (normalizedPath == "/") {
    return null
  }

  val parentPath = normalizedPath.substringBeforeLast('/', "")
  return when {
    parentPath.isEmpty() -> "/"
    parentPath == normalizedPath -> null
    else -> parentPath
  }
}

internal fun leafStorageName(path: String?): String =
  normalizeStoragePath(path)
    ?.substringAfterLast('/')
    ?.takeIf { it.isNotBlank() }
    ?: ""

internal fun isStoragePathDescendant(
  parentPath: String?,
  candidatePath: String?,
): Boolean {
  val normalizedParent = normalizeStoragePath(parentPath) ?: return false
  val normalizedCandidate = normalizeStoragePath(candidatePath) ?: return false
  val parentKey = storagePathKey(normalizedParent) ?: return false
  val candidateKey = storagePathKey(normalizedCandidate) ?: return false

  return candidateKey != parentKey && candidateKey.startsWith("$parentKey/")
}

internal fun isDirectStorageChild(
  parentPath: String?,
  candidatePath: String?,
): Boolean {
  val parentKey = storagePathKey(parentPath) ?: return false
  val candidateKey = storagePathKey(candidatePath) ?: return false
  if (candidateKey == parentKey || !candidateKey.startsWith("$parentKey/")) {
    return false
  }

  val relativePath = candidateKey.removePrefix("$parentKey/")
  return !relativePath.contains('/')
}

internal fun choosePreferredStoragePath(
  existingPath: String,
  candidatePath: String,
): String {
  val normalizedExisting = normalizeStoragePath(existingPath) ?: existingPath
  val normalizedCandidate = normalizeStoragePath(candidatePath) ?: candidatePath

  if (areEquivalentStoragePaths(normalizedExisting, normalizedCandidate)) {
    val existingScore = storageDisplayScore(normalizedExisting)
    val candidateScore = storageDisplayScore(normalizedCandidate)
    return if (candidateScore > existingScore) normalizedCandidate else normalizedExisting
  }

  return normalizedExisting
}

private fun storageDisplayScore(path: String): Int {
  val uppercaseScore = path.count { it.isUpperCase() } * 2
  val mediaFolderBonus =
    listOf("DCIM", "Movies", "Pictures", "Download", "Camera")
      .count { preferredName -> path.contains("/$preferredName") || path.endsWith(preferredName) }
  return uppercaseScore + mediaFolderBonus
}
