/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player.controls

import app.infinity.mpvz.ui.player.SingleActionGesture

internal enum class GestureTapOutcome {
  START_SINGLE_TAP,
  EXECUTE_SINGLE_TAP_NOW,
  DOUBLE_TAP,
  CONTINUE_MULTI_TAP_SEEK,
}

internal data class GestureTapDecision(
  val outcome: GestureTapOutcome,
  val nextTapCount: Int,
  val keepDoubleTapSeeking: Boolean,
)

/**
 * Pure tap/double-tap classification policy for [GestureHandler].
 *
 * Keeps double-tap seeking from trapping single-tap control toggles when
 * boundary seeks leave `seekAmount == 0`, when taps land in a new region or
 * beyond the double-tap distance slop, or when the tapped region has no
 * double-tap action.
 */
internal object GestureTapPolicy {
  const val DOUBLE_TAP_TIMEOUT_MS = 250L
  const val MULTI_TAP_CONTINUE_WINDOW_MS = 650L
  const val MAX_DOUBLE_TAP_DISTANCE_PX = 100f

  fun shouldRunDoubleTapSeekReset(
    seekAmount: Int,
    isDoubleTapSeeking: Boolean,
  ): Boolean = seekAmount != 0 || isDoubleTapSeeking

  fun regionHasDoubleTapAction(
    region: String,
    action: SingleActionGesture,
  ): Boolean =
    when (region) {
      "center" -> action == SingleActionGesture.PlayPause || action == SingleActionGesture.Custom
      "left", "right" -> action != SingleActionGesture.None
      else -> false
    }

  fun regionStartsSeekOnDoubleTap(
    region: String,
    action: SingleActionGesture,
  ): Boolean = (region == "left" || region == "right") && action == SingleActionGesture.Seek

  fun classifyTap(
    region: String,
    lastTapRegion: String?,
    tapCount: Int,
    timeSinceLastTapMs: Long,
    positionChangePx: Float,
    areControlsLocked: Boolean,
    isDoubleTapSeeking: Boolean,
    regionHasDoubleTapAction: Boolean,
    regionStartsSeekOnDoubleTap: Boolean,
    doubleTapTimeoutMs: Long = DOUBLE_TAP_TIMEOUT_MS,
    multiTapContinueWindowMs: Long = MULTI_TAP_CONTINUE_WINDOW_MS,
    maxDistancePx: Float = MAX_DOUBLE_TAP_DISTANCE_PX,
  ): GestureTapDecision {
    val withinSameSpot = lastTapRegion == region && positionChangePx < maxDistancePx
    val isMultiTapContinuation =
      !areControlsLocked &&
        isDoubleTapSeeking &&
        regionStartsSeekOnDoubleTap &&
        withinSameSpot &&
        timeSinceLastTapMs in 0L until multiTapContinueWindowMs &&
        tapCount >= 2

    if (isMultiTapContinuation) {
      return GestureTapDecision(
        outcome = GestureTapOutcome.CONTINUE_MULTI_TAP_SEEK,
        nextTapCount = tapCount + 1,
        keepDoubleTapSeeking = true,
      )
    }

    val isDoubleTap =
      !areControlsLocked &&
        regionHasDoubleTapAction &&
        withinSameSpot &&
        timeSinceLastTapMs in 0L until doubleTapTimeoutMs &&
        tapCount == 1

    if (isDoubleTap) {
      return GestureTapDecision(
        outcome = GestureTapOutcome.DOUBLE_TAP,
        nextTapCount = if (regionStartsSeekOnDoubleTap) 2 else 0,
        keepDoubleTapSeeking = regionStartsSeekOnDoubleTap,
      )
    }

    if (areControlsLocked || !regionHasDoubleTapAction) {
      return GestureTapDecision(
        outcome = GestureTapOutcome.EXECUTE_SINGLE_TAP_NOW,
        nextTapCount = 0,
        keepDoubleTapSeeking = false,
      )
    }

    return GestureTapDecision(
      outcome = GestureTapOutcome.START_SINGLE_TAP,
      nextTapCount = 1,
      keepDoubleTapSeeking = false,
    )
  }
}
