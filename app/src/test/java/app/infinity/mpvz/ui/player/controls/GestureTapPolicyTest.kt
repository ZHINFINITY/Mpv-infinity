/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player.controls

import app.infinity.mpvz.ui.player.SingleActionGesture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GestureTapPolicyTest {
  @Test
  fun doubleTapSeekResetStillRunsWhenBoundarySeekLeavesAmountZero() {
    assertTrue(
      GestureTapPolicy.shouldRunDoubleTapSeekReset(
        seekAmount = 0,
        isDoubleTapSeeking = true,
      ),
    )
    assertTrue(
      GestureTapPolicy.shouldRunDoubleTapSeekReset(
        seekAmount = 10,
        isDoubleTapSeeking = false,
      ),
    )
    assertFalse(
      GestureTapPolicy.shouldRunDoubleTapSeekReset(
        seekAmount = 0,
        isDoubleTapSeeking = false,
      ),
    )
  }

  @Test
  fun tappingAnotherRegionDuringDoubleTapSeekBreaksSeekModeForSingleTap() {
    val decision =
      GestureTapPolicy.classifyTap(
        region = "center",
        lastTapRegion = "right",
        tapCount = 2,
        timeSinceLastTapMs = 180L,
        positionChangePx = 320f,
        areControlsLocked = false,
        isDoubleTapSeeking = true,
        regionHasDoubleTapAction = true,
        regionStartsSeekOnDoubleTap = false,
      )
    assertEquals(GestureTapOutcome.START_SINGLE_TAP, decision.outcome)
    assertEquals(1, decision.nextTapCount)
    assertFalse(decision.keepDoubleTapSeeking)
  }

  @Test
  fun rapidTapsAtDifferentSpotsNeverGetDropped() {
    val decision =
      GestureTapPolicy.classifyTap(
        region = "center",
        lastTapRegion = "center",
        tapCount = 1,
        timeSinceLastTapMs = 120L,
        positionChangePx = 140f,
        areControlsLocked = false,
        isDoubleTapSeeking = false,
        regionHasDoubleTapAction = true,
        regionStartsSeekOnDoubleTap = false,
      )
    assertEquals(GestureTapOutcome.START_SINGLE_TAP, decision.outcome)
    assertEquals(1, decision.nextTapCount)
  }

  @Test
  fun doubleTapInRegionWithNoActionExecutesSingleTapImmediately() {
    val decision =
      GestureTapPolicy.classifyTap(
        region = "center",
        lastTapRegion = "center",
        tapCount = 1,
        timeSinceLastTapMs = 100L,
        positionChangePx = 8f,
        areControlsLocked = false,
        isDoubleTapSeeking = false,
        regionHasDoubleTapAction = GestureTapPolicy.regionHasDoubleTapAction("center", SingleActionGesture.None),
        regionStartsSeekOnDoubleTap = false,
      )
    assertEquals(GestureTapOutcome.EXECUTE_SINGLE_TAP_NOW, decision.outcome)
    assertEquals(0, decision.nextTapCount)
  }

  @Test
  fun lockedControlsExecuteSingleTapImmediately() {
    val decision =
      GestureTapPolicy.classifyTap(
        region = "right",
        lastTapRegion = "right",
        tapCount = 1,
        timeSinceLastTapMs = 90L,
        positionChangePx = 4f,
        areControlsLocked = true,
        isDoubleTapSeeking = false,
        regionHasDoubleTapAction = true,
        regionStartsSeekOnDoubleTap = true,
      )
    assertEquals(GestureTapOutcome.EXECUTE_SINGLE_TAP_NOW, decision.outcome)
    assertEquals(0, decision.nextTapCount)
    assertFalse(decision.keepDoubleTapSeeking)
  }

  @Test
  fun multiTapSeekContinuesInSameRegionAndCenterDoubleTapResetsTapCount() {
    val firstDoubleTap =
      GestureTapPolicy.classifyTap(
        region = "right",
        lastTapRegion = "right",
        tapCount = 1,
        timeSinceLastTapMs = 140L,
        positionChangePx = 12f,
        areControlsLocked = false,
        isDoubleTapSeeking = false,
        regionHasDoubleTapAction = true,
        regionStartsSeekOnDoubleTap = true,
      )
    assertEquals(GestureTapOutcome.DOUBLE_TAP, firstDoubleTap.outcome)
    assertEquals(2, firstDoubleTap.nextTapCount)
    assertTrue(firstDoubleTap.keepDoubleTapSeeking)

    val continuation =
      GestureTapPolicy.classifyTap(
        region = "right",
        lastTapRegion = "right",
        tapCount = 2,
        timeSinceLastTapMs = 420L,
        positionChangePx = 20f,
        areControlsLocked = false,
        isDoubleTapSeeking = true,
        regionHasDoubleTapAction = true,
        regionStartsSeekOnDoubleTap = true,
      )
    assertEquals(GestureTapOutcome.CONTINUE_MULTI_TAP_SEEK, continuation.outcome)
    assertEquals(3, continuation.nextTapCount)
    assertTrue(continuation.keepDoubleTapSeeking)

    val centerDoubleTap =
      GestureTapPolicy.classifyTap(
        region = "center",
        lastTapRegion = "center",
        tapCount = 1,
        timeSinceLastTapMs = 140L,
        positionChangePx = 10f,
        areControlsLocked = false,
        isDoubleTapSeeking = false,
        regionHasDoubleTapAction = true,
        regionStartsSeekOnDoubleTap = false,
      )
    assertEquals(GestureTapOutcome.DOUBLE_TAP, centerDoubleTap.outcome)
    assertEquals(0, centerDoubleTap.nextTapCount)
    assertFalse(centerDoubleTap.keepDoubleTapSeeking)
  }

  @Test
  fun gestureHandlerWiresSeekResetSequenceAndCancellationCleanup() {
    val source = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/GestureHandler.kt")
    assertTrue(source.contains("LaunchedEffect(seekAmount, seekSessionSequence)"))
    assertTrue(source.contains("GestureTapPolicy.shouldRunDoubleTapSeekReset(seekAmount, isDoubleTapSeeking)"))
    assertTrue(source.contains("LaunchedEffect(tapSequence, longPressTriggeredDuringTouch)"))
    assertTrue(source.contains("GestureTapPolicy.classifyTap("))
    assertTrue(source.contains("longPressTriggeredDuringTouch = false"))
    assertTrue(source.contains("pointerActiveForLongPress = false"))
  }

  @Test
  fun speedHoldRestoreDoesNotDependOnCompositionScope() {
    val source = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/GestureHandler.kt")
    val restoreBlock =
      source
        .substringAfter("val restoreCommands = SpeedGesturePolicy.restore(originalSpeed, isSpeedLocked)")
        .substringBefore("viewModel.playerUpdate.update { PlayerUpdates.None }")
    assertTrue(restoreBlock.contains("restoreCommands.forEach { command ->"))
    assertTrue(restoreBlock.contains("viewModel.setPlaybackSpeed(command.speed)"))
    assertFalse(restoreBlock.contains("coroutineScope.launch"))
  }

  private fun read(relativePath: String): String {
    var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
    repeat(4) {
      val candidate = File(dir, relativePath)
      if (candidate.isFile) return candidate.readText()
      dir = dir.parentFile ?: return@repeat
    }
    error("Unable to locate $relativePath")
  }
}
