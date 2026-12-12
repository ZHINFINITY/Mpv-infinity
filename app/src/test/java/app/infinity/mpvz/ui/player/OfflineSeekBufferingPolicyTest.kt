/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */
package app.infinity.mpvz.ui.player

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineSeekBufferingPolicyTest {
  private val root =
    generateSequence(File(requireNotNull(System.getProperty("user.dir")))) { it.parentFile }
      .first { File(it, "app/src/main/java/app/infinity/mpvz").isDirectory }

  @Test
  fun nativeRelativeForwardSeeksStopBeforeOutroEofDeadzone() {
    val durationMs = 1_440_000L
    // Skipping +10s near the outro clamps to duration - 1000ms instead of overshooting EOF.
    assertEquals(
      1_439_000L,
      NativeSeekBoundsPolicy.clampRelativeSeekTargetMs(
        basePositionMs = 1_435_000L,
        offsetMs = 10_000L,
        durationMs = durationMs,
      ),
    )
    // Repeating +10s when already at the outro EOF guard is ignored instead of slamming EOF.
    assertNull(
      NativeSeekBoundsPolicy.clampRelativeSeekTargetMs(
        basePositionMs = 1_439_000L,
        offsetMs = 10_000L,
        durationMs = durationMs,
      ),
    )
    // Seeking backward from the outro guard still works immediately.
    assertEquals(
      1_429_000L,
      NativeSeekBoundsPolicy.clampRelativeSeekTargetMs(
        basePositionMs = 1_439_000L,
        offsetMs = -10_000L,
        durationMs = durationMs,
      ),
    )
    assertEquals(0L, NativeSeekBoundsPolicy.clampRelativeSeekTargetMs(5_000L, -10_000L, durationMs))
  }

  @Test
  fun nativePreviewAndCommittedSeeksRespectDurationAndClearEndedUri() {
    val durationMs = 1_440_000L
    assertEquals(1_439_500L, NativeSeekBoundsPolicy.clampPreviewSeekTargetMs(1_440_000L, durationMs))
    assertEquals(1_440_000L, NativeSeekBoundsPolicy.clampCommittedSeekTargetMs(1_500_000L, durationMs))
    assertEquals(1_439_000L, NativeSeekBoundsPolicy.clampRecoveryResumePositionMs(1_440_000L, durationMs))
    assertTrue(NativeSeekBoundsPolicy.shouldClearEndedUri(300_000L, durationMs, isEnded = false))
    assertTrue(NativeSeekBoundsPolicy.shouldClearEndedUri(1_440_000L, durationMs, isEnded = true))
    assertFalse(NativeSeekBoundsPolicy.shouldClearEndedUri(1_439_800L, durationMs, isEnded = false))
  }

  @Test
  fun localNativeBufferingWatchdogRecoversPipelineThenFallsBackToMpv() {
    // Initial startup before playback is established must never trigger recovery (Xiaomi 4K HDR).
    assertEquals(
      LocalStallAction.NONE,
      LocalStallRecoveryPolicy.evaluateNativeWatchdog(
        isLocalSource = true,
        hasEstablishedPlaybackPosition = false,
        isBuffering = true,
        playWhenReady = true,
        hasPendingSeek = false,
        hasError = false,
        stallDurationMs = 10_000L,
        recoveryAttempts = 0,
      ),
    )
    // Remote streams are allowed to buffer normally.
    assertEquals(
      LocalStallAction.NONE,
      LocalStallRecoveryPolicy.evaluateNativeWatchdog(
        isLocalSource = false,
        hasEstablishedPlaybackPosition = true,
        isBuffering = true,
        playWhenReady = true,
        hasPendingSeek = false,
        hasError = false,
        stallDurationMs = 10_000L,
        recoveryAttempts = 0,
      ),
    )
    // Local playback stalled past timeout recovers the pipeline first, then falls back to MPV.
    assertEquals(
      LocalStallAction.RECOVER_PIPELINE,
      LocalStallRecoveryPolicy.evaluateNativeWatchdog(
        isLocalSource = true,
        hasEstablishedPlaybackPosition = true,
        isBuffering = true,
        playWhenReady = true,
        hasPendingSeek = false,
        hasError = false,
        stallDurationMs = LocalStallRecoveryPolicy.NATIVE_WATCHDOG_TIMEOUT_MS,
        recoveryAttempts = 0,
      ),
    )
    assertEquals(
      LocalStallAction.FALLBACK_TO_MPV,
      LocalStallRecoveryPolicy.evaluateNativeWatchdog(
        isLocalSource = true,
        hasEstablishedPlaybackPosition = true,
        isBuffering = true,
        playWhenReady = true,
        hasPendingSeek = false,
        hasError = false,
        stallDurationMs = LocalStallRecoveryPolicy.NATIVE_WATCHDOG_TIMEOUT_MS,
        recoveryAttempts = LocalStallRecoveryPolicy.MAX_NATIVE_RECOVERY_ATTEMPTS,
      ),
    )
    assertEquals(
      NativePlaybackFallbackKind.VIDEO_DECODER,
      NativePlaybackRecoveryPolicy.fallbackKind(
        errorCodeName = "ERROR_CODE_TIMEOUT",
        causeClassNames = listOf(LocalNativeBufferingStallException::class.java.name),
      ),
    )
  }

  @Test
  fun mpvSeekPolicyAvoidsOutroRelativeKeyframeOvershootAndClampsPreviews() {
    val duration = 1440.0
    assertEquals(1439.5f, MpvSeekBoundsPolicy.clampPreviewPositionSeconds(1440f, duration), 0.001f)
    assertTrue(
      MpvSeekBoundsPolicy.shouldUseRelativeKeyframeSeek(
        preciseSeeking = false,
        offsetSeconds = 10,
        targetWasClamped = false,
        requestedTargetSeconds = 600.0,
        durationSeconds = duration,
        seekIntervalSeconds = 10,
      ),
    )
    // Near the outro tail window, use absolute+keyframes so sparse end-credit keyframes do not hit EOF.
    assertFalse(
      MpvSeekBoundsPolicy.shouldUseRelativeKeyframeSeek(
        preciseSeeking = false,
        offsetSeconds = 10,
        targetWasClamped = false,
        requestedTargetSeconds = 1430.0,
        durationSeconds = duration,
        seekIntervalSeconds = 10,
      ),
    )
    assertEquals(1439.5, MpvSeekBoundsPolicy.clampSafeResumePosition(1440.0, duration), 0.001)
  }

  @Test
  fun localMpvDisablesCachePauseInitialAndWiresStallRecovery() {
    val session = File(root, "app/src/main/java/app/infinity/mpvz/ui/player/PlaybackSession.kt").readText()
    val engine = File(root, "app/src/main/java/app/infinity/mpvz/ui/player/NativeMedia3Engine.kt").readText()

    assertTrue(session.contains("MPVLib.setPropertyString(\"cache-pause-initial\", cachePauseValue)"))
    assertTrue(session.contains("fun recoverLocalStalledPlayback("))
    assertTrue(engine.contains("checkLocalBufferingStallWatchdog()"))
    assertTrue(engine.contains("recoverLocalStalledPipeline("))
  }
}
