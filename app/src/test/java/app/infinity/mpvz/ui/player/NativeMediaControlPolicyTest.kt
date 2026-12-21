/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import android.support.v4.media.session.PlaybackStateCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeMediaControlPolicyTest {
  @Test
  fun serviceStartAllowedWhenNativeControllerAttachedWithoutMpv() {
    assertTrue(NativeMediaControlPolicy.shouldAllowServiceStart(mpvInitialized = false, nativeControllerAttached = true))
    assertTrue(NativeMediaControlPolicy.shouldAllowServiceStart(mpvInitialized = true, nativeControllerAttached = false))
    assertFalse(NativeMediaControlPolicy.shouldAllowServiceStart(mpvInitialized = false, nativeControllerAttached = false))
  }

  @Test
  fun playbackStateCodeReflectsPlayingPausedAndBuffering() {
    assertEquals(
      PlaybackStateCompat.STATE_PLAYING,
      NativeMediaControlPolicy.resolvePlaybackStateCode(isPlaying = true, isBuffering = false, isReady = true),
    )
    assertEquals(
      PlaybackStateCompat.STATE_PAUSED,
      NativeMediaControlPolicy.resolvePlaybackStateCode(isPlaying = false, isBuffering = false, isReady = true),
    )
    assertEquals(
      PlaybackStateCompat.STATE_BUFFERING,
      NativeMediaControlPolicy.resolvePlaybackStateCode(isPlaying = false, isBuffering = true, isReady = false),
    )
  }

  @Test
  fun transportActionsIncludePlayPauseSeekAndQueueNavigation() {
    val actions =
      NativeMediaControlPolicy.computeTransportActions(
        isPlaying = true,
        durationMs = 120_000L,
        hasPrevious = true,
        hasNext = true,
      )

    assertTrue(actions and PlaybackStateCompat.ACTION_PAUSE != 0L)
    assertTrue(actions and PlaybackStateCompat.ACTION_PLAY_PAUSE != 0L)
    assertTrue(actions and PlaybackStateCompat.ACTION_STOP != 0L)
    assertTrue(actions and PlaybackStateCompat.ACTION_SEEK_TO != 0L)
    assertTrue(actions and PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS != 0L)
    assertTrue(actions and PlaybackStateCompat.ACTION_SKIP_TO_NEXT != 0L)
  }
}
