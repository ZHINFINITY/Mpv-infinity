/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */
package app.infinity.mpvz.utils.media

/**
 * Pure crash-loop detector for playback startup. If playback crashes [CrashThreshold] consecutive
 * times inside [CrashWindowMs] without reaching a stable frame, Safe Mode engages so custom
 * mpv.conf overrides and user shaders can be bypassed cleanly instead of crash-looping.
 */
object PlaybackSafeModeGuard {
  const val CrashThreshold = 2
  const val CrashWindowMs = 60_000L

  data class State(
    val consecutiveFailures: Int = 0,
    val lastFailureEpochMs: Long = 0L,
    val safeModeActive: Boolean = false,
  )

  fun onStartupBegin(current: State, nowEpochMs: Long): State {
    val withinWindow = current.lastFailureEpochMs > 0L && (nowEpochMs - current.lastFailureEpochMs) in 0L..CrashWindowMs
    val failures = if (withinWindow) current.consecutiveFailures + 1 else 1
    return State(
      consecutiveFailures = failures,
      lastFailureEpochMs = nowEpochMs,
      safeModeActive = failures >= CrashThreshold,
    )
  }

  fun onPlaybackStable(current: State): State =
    current.copy(consecutiveFailures = 0, lastFailureEpochMs = 0L)

  fun exitSafeMode(): State = State()
}
