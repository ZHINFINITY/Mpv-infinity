/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerDoubleTapSeekContractTest {
  private val root =
    generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
      .first { File(it, "app/src/main/java/app/infinity/mpvz").isDirectory }

  private fun read(path: String): String = File(root, path).readText()

  @Test
  fun rightDoubleTapShowsSeekAmountBeforeDurationIsKnown() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerViewModel.kt")
    val rightSeek =
      viewModel
        .substringAfter("fun rightSeek() {")
        .substringBefore("fun updateSeekAmount(")

    assertTrue(rightSeek.contains("val canSeekForward = currentDuration <= 0 || currentPosition < currentDuration"))
    assertTrue(rightSeek.contains("amount = if (canSeekForward) s.amount + doubleTapToSeekDuration else s.amount"))
  }

  @Test
  fun doubleTapSeekLatchResetsEvenWhenSeekAmountDoesNotChange() {
    val gesture = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/GestureHandler.kt")
    val resetEffect = gesture.substringAfter("LaunchedEffect(seekAmount, seekSessionSequence) {")
    val resetBody = resetEffect.substringBefore("\n  Box(")

    assertTrue(resetBody.contains("GestureTapPolicy.shouldRunDoubleTapSeekReset(seekAmount, isDoubleTapSeeking)"))
    assertTrue(resetBody.contains("isDoubleTapSeeking = false"))
    assertTrue(resetBody.contains("viewModel.updateSeekAmount(0)"))
    assertTrue(gesture.contains("seekSessionSequence++"))
  }
}
