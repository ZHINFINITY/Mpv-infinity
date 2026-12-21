/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */
package app.infinity.mpvz.utils.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreFeaturePoliciesTest {
  @Test
  fun bluetoothAudioDelayRoundTripsAndClamps() {
    val stored = BluetoothAudioDelayPolicy.putDelay("", "AA:BB:CC:DD:EE:FF", -180)
    assertEquals(-180, BluetoothAudioDelayPolicy.resolveDelayMs(stored, "aa:bb:cc:dd:ee:ff", 0))
    assertEquals(0, BluetoothAudioDelayPolicy.resolveDelayMs(stored, "unknown", 0))

    val clamped = BluetoothAudioDelayPolicy.putDelay(stored, "Buds", 9999)
    assertEquals(BluetoothAudioDelayPolicy.MaxDelayMs, BluetoothAudioDelayPolicy.resolveDelayMs(clamped, "buds", 0))
  }

  @Test
  fun mediaBookmarksSortAndExportMarkdown() {
    var list = emptyList<MediaBookmark>()
    list = MediaBookmarkStore.addBookmark(list, "lec-1", 872_000L, "Key complexity proof", "b2")
    list = MediaBookmarkStore.addBookmark(list, "lec-1", 252_000L, "Problem statement", "b1")
    val md = MediaBookmarkStore.exportMarkdown("Algorithms Lecture 4", MediaBookmarkStore.forMedia(list, "lec-1"))
    assertTrue(md.contains("# Algorithms Lecture 4"))
    assertTrue(md.indexOf("[04:12]") < md.indexOf("[14:32]"))
  }

  @Test
  fun safeModeGuardActivatesAfterConsecutiveCrashesAndResetsOnStableFrame() {
    val first = PlaybackSafeModeGuard.onStartupBegin(PlaybackSafeModeGuard.State(), 10_000L)
    assertFalse(first.safeModeActive)
    val second = PlaybackSafeModeGuard.onStartupBegin(first, 25_000L)
    assertTrue(second.safeModeActive)
    val stable = PlaybackSafeModeGuard.onPlaybackStable(second)
    assertEquals(0, stable.consecutiveFailures)
    assertFalse(PlaybackSafeModeGuard.exitSafeMode().safeModeActive)
  }
}
