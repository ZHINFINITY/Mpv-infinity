/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Test

class MpvConfAudioFilterParserTest {
  @Test
  fun extractsCustomAfEntriesFromMpvConfIgnoringComments() {
    val conf =
      """
      # af=ignored
      vo=gpu-next
      af=loudnorm
      af-add = dynaudnorm
      af-append=lavfi=[aecho]
      """.trimIndent()
    assertEquals("loudnorm,dynaudnorm,lavfi=[aecho]", MpvConfAudioFilterParser.extractCustomAfFromMpvConf(conf))
    assertEquals("", MpvConfAudioFilterParser.extractCustomAfFromMpvConf("# only comments\nvo=gpu"))
  }

  @Test
  fun customMpvAfCacheDoesNotCacheTransientReadFailuresAndCachesEmptyFiles() {
    val tempDir = Files.createTempDirectory("mpv-conf-cache-test").toFile()
    try {
      val confFile = File(tempDir, "mpv.conf").apply { writeText("af=loudnorm\n") }
      val cache = CustomMpvAfCache()
      var reads = 0

      val failedResult =
        cache.get(
          confFile = confFile,
          readPrefText = { "af=pref" },
          readFileText = {
            reads++
            throw IOException("Too many open files")
          },
        )
      assertEquals("", failedResult)
      assertEquals(1, reads)

      // File metadata (mtime and length) is unchanged; next call must retry instead of serving cached "".
      val recovered =
        cache.get(
          confFile = confFile,
          readPrefText = { "af=pref" },
          readFileText = { file ->
            reads++
            file.readText()
          },
        )
      assertEquals("loudnorm", recovered)
      assertEquals(2, reads)

      // Subsequent lookup with unchanged metadata hits the cache without re-reading disk.
      val cachedHit =
        cache.get(
          confFile = confFile,
          readPrefText = { "af=pref" },
          readFileText = {
            reads++
            error("Should not re-read unchanged mpv.conf")
          },
        )
      assertEquals("loudnorm", cachedHit)
      assertEquals(2, reads)

      // A successfully read empty file IS cached.
      val emptyConf = File(tempDir, "empty.conf").apply { writeText("") }
      val emptyCache = CustomMpvAfCache()
      var emptyReads = 0
      assertEquals(
        "",
        emptyCache.get(
          confFile = emptyConf,
          readPrefText = { "af=pref" },
          readFileText = { file ->
            emptyReads++
            file.readText()
          },
        ),
      )
      assertEquals(
        "",
        emptyCache.get(
          confFile = emptyConf,
          readPrefText = { "af=pref" },
          readFileText = {
            emptyReads++
            error("Should cache successfully read empty mpv.conf")
          },
        ),
      )
      assertEquals(1, emptyReads)
    } finally {
      tempDir.deleteRecursively()
    }
  }
}
