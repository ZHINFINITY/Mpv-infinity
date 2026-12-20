/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.utils.media

import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteBadgePacksTest {
  @Test
  fun parsePackDistinguishesValidEmptyPacksFromMalformedJson() {
    val dir = Files.createTempDirectory("badge-pack-parse").toFile()
    try {
      val emptyPack = RemoteBadgePacks.parsePackOrNull("""{"filters":[]}""", dir)
      assertNotNull(emptyPack)
      assertTrue(emptyPack!!.isEmpty())

      val allDisabledPack =
        RemoteBadgePacks.parsePackOrNull(
          """{"filters":[{"id":"hdr","imageURL":"https://example.test/hdr.png","pattern":"HDR","isEnabled":false}]}""",
          dir,
        )
      assertNotNull(allDisabledPack)
      assertTrue(allDisabledPack!!.isEmpty())

      assertNull(RemoteBadgePacks.parsePackOrNull("{not valid json", dir))
      assertNull(RemoteBadgePacks.parsePackOrNull("""{"other":[]}""", dir))
    } finally {
      dir.deleteRecursively()
    }
  }

  @Test
  fun staleInvalidManifestCleanupDoesNotDeletePublishedReplacement() {
    val dir = Files.createTempDirectory("badge-pack-invalidate").toFile()
    try {
      val manifest = File(dir, "pack.json")
      manifest.writeText("{not valid json")
      val invalidText = manifest.readText()

      assertFalse(RemoteBadgePacks.removeManifestIfUnchanged(manifest, invalidText + " "))
      assertTrue(manifest.isFile)

      val replacement = """{"filters":[]}"""
      assertTrue(
        RemoteBadgePacks.writeFileAtomically(manifest) { tempFile ->
          tempFile.writeText(replacement)
        },
      )
      assertFalse(RemoteBadgePacks.removeManifestIfUnchanged(manifest, invalidText))
      assertTrue(manifest.isFile)
      assertEquals(replacement, manifest.readText())

      assertTrue(RemoteBadgePacks.removeManifestIfUnchanged(manifest, replacement))
      assertFalse(manifest.exists())
    } finally {
      dir.deleteRecursively()
    }
  }

  @Test
  fun writeFileAtomicallyIsolatesConcurrentWritersAndCleansUpOnFailure() {
    val dir = Files.createTempDirectory("badge-pack-atomic").toFile()
    try {
      val dest = File(dir, "hdr.png")
      val fullPayload = ByteArray(46) { (it + 1).toByte() }
      val writer2Started = CountDownLatch(1)
      val releaseWriter2 = CountDownLatch(1)
      var writer2Failed = false

      val writer2 =
        thread(start = true) {
          try {
            RemoteBadgePacks.writeFileAtomically(dest) { tempFile ->
              tempFile.writeBytes(ByteArray(20) { 0x7F })
              writer2Started.countDown()
              releaseWriter2.await(5, TimeUnit.SECONDS)
              error("simulated mid-download failure")
            }
          } catch (_: IllegalStateException) {
            writer2Failed = true
          }
        }

      assertTrue(writer2Started.await(5, TimeUnit.SECONDS))
      assertTrue(
        RemoteBadgePacks.writeFileAtomically(dest) { tempFile ->
          tempFile.writeBytes(fullPayload)
        },
      )
      releaseWriter2.countDown()
      writer2.join(5_000)

      assertTrue(writer2Failed)
      assertTrue(dest.isFile)
      assertEquals(fullPayload.size, dest.readBytes().size)
      assertTrue(dest.readBytes().contentEquals(fullPayload))
      val leftoverTemps = dir.listFiles { _, name -> name.endsWith(".tmp") } ?: emptyArray()
      assertEquals(0, leftoverTemps.size)
      assertFalse(RemoteBadgePacks.writeFileAtomically(File(dir, "empty.png")) { /* empty write */ })
    } finally {
      dir.deleteRecursively()
    }
  }
}
