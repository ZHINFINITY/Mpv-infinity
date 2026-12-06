/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */
package app.infinity.mpvz.utils.storage

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test

class TreeViewScannerFastScanTest {
  @Test
  fun fastScanCountsDirectMediaAndKeepsNestedMediaReachable() = runBlocking {
    val tempRoot = Files.createTempDirectory("mpv-fast-folder-scan").toFile()
    try {
      val usbRoot = File(tempRoot, "USB").apply { mkdirs() }
      File(usbRoot, "Season 1").apply { mkdirs() }
        .resolve("episode.mp4").writeBytes(byteArrayOf(1))
      File(usbRoot, "Season 2/Episodes").apply { mkdirs() }
        .resolve("nested.mkv").writeBytes(byteArrayOf(1))
      File(usbRoot, ".hidden").apply { mkdirs() }
        .resolve("hidden.mp4").writeBytes(byteArrayOf(1))

      val folders =
        TreeViewScanner.getFoldersInDirectoryFast(
          parentPath = usbRoot.absolutePath,
          maxAutoFlattenLevels = 0,
        )

      assertEquals(listOf("Season 1", "Season 2"), folders.map { it.name })
      assertEquals(1, folders.first { it.name == "Season 1" }.videoCount)
      val nested = folders.first { it.name == "Season 2" }
      assertEquals(0, nested.videoCount)
      assertTrue(nested.hasSubfolders)
    } finally {
      tempRoot.deleteRecursively()
    }
  }

  @Test
  fun fastScanFlattensOnlyWithinTheConfiguredSingleChildLimit() = runBlocking {
    val tempRoot = Files.createTempDirectory("mpv-fast-folder-flatten").toFile()
    try {
      val usbRoot = File(tempRoot, "USB").apply { mkdirs() }
      File(usbRoot, "Series/Season 1").apply { mkdirs() }
        .resolve("episode.mkv").writeBytes(byteArrayOf(1))

      val oneLevel =
        TreeViewScanner.getFoldersInDirectoryFast(
          parentPath = usbRoot.absolutePath,
          maxAutoFlattenLevels = 1,
        )
      val noFlatten =
        TreeViewScanner.getFoldersInDirectoryFast(
          parentPath = usbRoot.absolutePath,
          maxAutoFlattenLevels = 0,
        )

      assertEquals("Season 1", oneLevel.single().name)
      assertEquals("Series", noFlatten.single().name)
    } finally {
      tempRoot.deleteRecursively()
    }
  }

  @Test
  fun folderPathWithUnicodeSpaceResolvesToTheRealDirectory() {
    val tempRoot = Files.createTempDirectory("mpv-space-folder").toFile()
    try {
      val show = File(tempRoot, "demon slayer").apply { mkdirs() }
      File(show, "episode 1.mkv").writeBytes(byteArrayOf(1))

      // A stored folder path can differ from disk only by Unicode spaces; it must still resolve,
      // otherwise every video in the folder was dropped ("demon slayer" vs "demonslayer").
      val storedPath = File(tempRoot, "demon\u00A0slayer").absolutePath
      assertEquals(show.absolutePath, resolveExistingStorageDirectory(storedPath)?.absolutePath)
      assertTrue(areEquivalentStorageDirectories(show.absolutePath, storedPath))

      // Trailing whitespace and a differently-cased folder name keep resolving to the same folder.
      assertEquals(show.absolutePath, resolveExistingStorageDirectory("${show.absolutePath} ")?.absolutePath)
      assertEquals(
        show.absolutePath,
        resolveExistingStorageDirectory(File(tempRoot, "DEMON SLAYER").absolutePath)?.absolutePath,
      )
    } finally {
      tempRoot.deleteRecursively()
    }
  }

  @Test
  fun ambiguousSiblingFoldersResolveOnlyToTheExactStoredName() {
    val tempRoot = Files.createTempDirectory("mpv-ambiguous-folder").toFile()
    try {
      val first = File(tempRoot, "demon slayer").apply { mkdirs() }
      val second = File(tempRoot, "Demon Slayer").apply { mkdirs() }

      // Two siblings differ only by case: the exact stored name wins, a case-only mismatch is
      // ambiguous and must not open the wrong folder's videos.
      // A case-insensitive volume (the default macOS filesystem) cannot hold both as two folders,
      // so that ambiguity does not exist there: skip instead of asserting on the host's rules.
      Assume.assumeFalse(first.canonicalFile == second.canonicalFile)
      assertEquals(first.absolutePath, resolveExistingStorageDirectory(first.absolutePath)?.absolutePath)
      assertEquals(second.absolutePath, resolveExistingStorageDirectory(second.absolutePath)?.absolutePath)
      assertEquals(null, resolveExistingStorageDirectory(File(tempRoot, "DEMON SLAYER").absolutePath)?.absolutePath)
    } finally {
      tempRoot.deleteRecursively()
    }
  }
}
