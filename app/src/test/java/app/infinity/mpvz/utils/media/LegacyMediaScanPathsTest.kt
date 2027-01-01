/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.utils.media

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyMediaScanPathsTest {
  @Test
  fun collectsNestedMediaFilesWithoutSubmittingDirectories() {
    val root = Files.createTempDirectory("legacy-scan-paths").toFile()
    try {
      val nested = File(root, "shows/season one").apply { mkdirs() }
      val topVideo = File(root, "top.mp4").apply { writeText("video") }
      val nestedVideo = File(nested, "episode.mkv").apply { writeText("video") }
      val audio = File(nested, "theme.mp3").apply { writeText("audio") }
      File(nested, "notes.txt").writeText("ignored")

      val paths =
        collectLegacyMediaScanPaths(
          root = root,
          isSupportedMediaFile = { file -> file.extension in setOf("mp4", "mkv", "mp3") },
          shouldSkipFolder = { false },
          shouldSkipFile = { false },
        )

      assertEquals(
        setOf(topVideo.absolutePath, nestedVideo.absolutePath, audio.absolutePath),
        paths.toSet(),
      )
      assertTrue(paths.none { File(it).isDirectory })
    } finally {
      root.deleteRecursively()
    }
  }

  @Test
  fun skipsExcludedFoldersAndFiles() {
    val root = Files.createTempDirectory("legacy-scan-paths-skip").toFile()
    try {
      val hidden = File(root, ".hidden").apply { mkdirs() }
      val skipped = File(root, "cache").apply { mkdirs() }
      val visible = File(root, "movies").apply { mkdirs() }
      File(hidden, "hidden.mp4").writeText("video")
      File(skipped, "cached.mp4").writeText("video")
      File(root, ".dot.mp4").writeText("video")
      val kept = File(visible, "kept.mp4").apply { writeText("video") }

      val paths =
        collectLegacyMediaScanPaths(
          root = root,
          isSupportedMediaFile = { true },
          shouldSkipFolder = { it.name == ".hidden" || it.name == "cache" },
          shouldSkipFile = { it.name.startsWith(".") },
        )

      assertEquals(listOf(kept.absolutePath), paths)
    } finally {
      root.deleteRecursively()
    }
  }

  @Test
  fun honorsDepthLimit() {
    val root = Files.createTempDirectory("legacy-scan-paths-depth").toFile()
    try {
      val first = File(root, "one").apply { mkdirs() }
      val second = File(first, "two").apply { mkdirs() }
      val shallow = File(first, "shallow.mp4").apply { writeText("video") }
      val deep = File(second, "deep.mp4").apply { writeText("video") }

      val paths =
        collectLegacyMediaScanPaths(
          root = root,
          isSupportedMediaFile = { true },
          shouldSkipFolder = { false },
          shouldSkipFile = { false },
          maxDepth = 2,
        )

      assertEquals(listOf(shallow.absolutePath), paths)
      assertTrue(deep.exists())
    } finally {
      root.deleteRecursively()
    }
  }
}
