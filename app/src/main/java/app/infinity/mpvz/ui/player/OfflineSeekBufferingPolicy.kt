/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */
package app.infinity.mpvz.ui.player

/** Signals that a local Media3 pipeline stayed wedged in BUFFERING even after pipeline recovery. */
internal class LocalNativeBufferingStallException(message: String) : IllegalStateException(message)

/** Keeps Native Media3 seeks inside the media bounds so rapid outro skips do not wedge EOS/flush. */
internal object NativeSeekBoundsPolicy {
  const val RELATIVE_EOF_GUARD_MS = 1_000L
  const val PREVIEW_EOF_GUARD_MS = 500L
  const val ENDED_CLEAR_MARGIN_MS = 500L

  /** Returns null when a forward relative seek is already at or past the outro EOF guard. */
  fun clampRelativeSeekTargetMs(
    basePositionMs: Long,
    offsetMs: Long,
    durationMs: Long,
  ): Long? {
    val safeBase = basePositionMs.coerceAtLeast(0L)
    val requested = (safeBase + offsetMs).coerceAtLeast(0L)
    if (durationMs <= 0L) return requested
    if (offsetMs <= 0L) return requested.coerceAtMost(durationMs)
    val safeEnd = (durationMs - RELATIVE_EOF_GUARD_MS).coerceAtLeast(0L)
    if (safeBase >= safeEnd) return null
    return requested.coerceAtMost(safeEnd)
  }

  fun clampPreviewSeekTargetMs(
    positionMs: Long,
    durationMs: Long,
  ): Long {
    val safe = positionMs.coerceAtLeast(0L)
    if (durationMs <= 0L) return safe
    val safeEnd = (durationMs - PREVIEW_EOF_GUARD_MS).coerceAtLeast(0L)
    return safe.coerceAtMost(safeEnd)
  }

  fun clampCommittedSeekTargetMs(
    positionMs: Long,
    durationMs: Long,
  ): Long {
    val safe = positionMs.coerceAtLeast(0L)
    if (durationMs <= 0L) return safe
    return safe.coerceAtMost(durationMs)
  }

  fun clampRecoveryResumePositionMs(
    positionMs: Long,
    durationMs: Long,
  ): Long {
    val safe = positionMs.coerceAtLeast(0L)
    if (durationMs <= 0L) return safe
    val safeEnd = (durationMs - RELATIVE_EOF_GUARD_MS).coerceAtLeast(0L)
    return safe.coerceAtMost(safeEnd)
  }

  fun shouldClearEndedUri(
    targetMs: Long,
    durationMs: Long,
    isEnded: Boolean,
  ): Boolean = isEnded || durationMs <= 0L || targetMs < (durationMs - ENDED_CLEAR_MARGIN_MS).coerceAtLeast(0L)
}

internal enum class LocalStallAction {
  NONE,
  RECOVER_PIPELINE,
  FALLBACK_TO_MPV,
}

/** Recovery thresholds for offline playback that stays stuck in buffering after a seek. */
internal object LocalStallRecoveryPolicy {
  const val NATIVE_SEEK_RECOVERY_THRESHOLD_MS = 1_500L
  const val NATIVE_WATCHDOG_TIMEOUT_MS = 3_500L
  const val MAX_NATIVE_RECOVERY_ATTEMPTS = 2
  const val MPV_WATCHDOG_TIMEOUT_MS = 4_000L
  const val MAX_MPV_RECOVERY_ATTEMPTS = 2

  fun evaluateNativeWatchdog(
    isLocalSource: Boolean,
    hasEstablishedPlaybackPosition: Boolean,
    isBuffering: Boolean,
    playWhenReady: Boolean,
    hasPendingSeek: Boolean,
    hasError: Boolean,
    stallDurationMs: Long,
    recoveryAttempts: Int,
  ): LocalStallAction {
    if (
      !isLocalSource ||
      !hasEstablishedPlaybackPosition ||
      !isBuffering ||
      !playWhenReady ||
      hasPendingSeek ||
      hasError ||
      stallDurationMs < NATIVE_WATCHDOG_TIMEOUT_MS
    ) {
      return LocalStallAction.NONE
    }
    return if (recoveryAttempts < MAX_NATIVE_RECOVERY_ATTEMPTS) {
      LocalStallAction.RECOVER_PIPELINE
    } else {
      LocalStallAction.FALLBACK_TO_MPV
    }
  }

  fun shouldRecoverNativeOnUserAction(
    isLocalSource: Boolean,
    hasEstablishedPlaybackPosition: Boolean,
    isBuffering: Boolean,
    hasError: Boolean,
    stallDurationMs: Long,
  ): Boolean =
    isLocalSource &&
      hasEstablishedPlaybackPosition &&
      isBuffering &&
      !hasError &&
      stallDurationMs >= NATIVE_SEEK_RECOVERY_THRESHOLD_MS
}

/** Keeps MPV preview and outro relative seeks from overshooting sparse end-credit keyframes into EOF. */
internal object MpvSeekBoundsPolicy {
  const val PREVIEW_EOF_GUARD_SECONDS = 0.5
  const val TAIL_RELATIVE_KEYFRAME_WINDOW_SECONDS = 15.0

  fun clampPreviewPositionSeconds(
    position: Float,
    durationSeconds: Double?,
  ): Float {
    val safe = if (position.isFinite()) position.coerceAtLeast(0f) else 0f
    val duration = durationSeconds?.takeIf { it.isFinite() && it > 0.0 } ?: return safe
    val safeEnd = (duration - PREVIEW_EOF_GUARD_SECONDS).coerceAtLeast(0.0).toFloat()
    return safe.coerceAtMost(safeEnd)
  }

  fun shouldUseRelativeKeyframeSeek(
    preciseSeeking: Boolean,
    offsetSeconds: Int,
    targetWasClamped: Boolean,
    requestedTargetSeconds: Double,
    durationSeconds: Double?,
    seekIntervalSeconds: Int,
  ): Boolean {
    if (preciseSeeking || offsetSeconds <= 0 || targetWasClamped) return false
    val duration = durationSeconds?.takeIf { it.isFinite() && it > 0.0 } ?: return true
    val tailWindow = maxOf(seekIntervalSeconds.coerceAtLeast(1).toDouble(), TAIL_RELATIVE_KEYFRAME_WINDOW_SECONDS)
    return duration - requestedTargetSeconds > tailWindow
  }

  fun clampSafeResumePosition(
    positionSeconds: Double,
    durationSeconds: Double?,
  ): Double {
    val safe = if (positionSeconds.isFinite()) positionSeconds.coerceAtLeast(0.0) else 0.0
    val duration = durationSeconds?.takeIf { it.isFinite() && it > 0.0 } ?: return safe
    return safe.coerceAtMost((duration - PREVIEW_EOF_GUARD_SECONDS).coerceAtLeast(0.0))
  }
}
