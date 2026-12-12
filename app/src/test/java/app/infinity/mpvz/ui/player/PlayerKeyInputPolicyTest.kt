/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */
package app.infinity.mpvz.ui.player

import android.view.KeyEvent
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerKeyInputPolicyTest {
  private val root =
    generateSequence(File(requireNotNull(System.getProperty("user.dir")))) { it.parentFile }
      .first { File(it, "app/src/main/java/app/infinity/mpvz").isDirectory }

  @Test
  fun keyDispatchWaitsForHostAttachmentAndCompletedStartup() {
    assertFalse(
      PlayerKeyInputPolicy.canHandleKeyEvent(
        hostAttached = false,
        initializationComplete = false,
        isFinishing = false,
        isDestroyed = false,
      ),
    )
    assertFalse(
      PlayerKeyInputPolicy.canHandleKeyEvent(
        hostAttached = false,
        initializationComplete = true,
        isFinishing = false,
        isDestroyed = false,
      ),
    )
    assertFalse(
      PlayerKeyInputPolicy.canHandleKeyEvent(
        hostAttached = true,
        initializationComplete = false,
        isFinishing = false,
        isDestroyed = false,
      ),
    )
    assertFalse(
      PlayerKeyInputPolicy.canHandleKeyEvent(
        hostAttached = true,
        initializationComplete = true,
        isFinishing = true,
        isDestroyed = false,
      ),
    )
    assertFalse(
      PlayerKeyInputPolicy.canHandleKeyEvent(
        hostAttached = true,
        initializationComplete = true,
        isFinishing = false,
        isDestroyed = true,
      ),
    )
    assertTrue(
      PlayerKeyInputPolicy.canHandleKeyEvent(
        hostAttached = true,
        initializationComplete = true,
        isFinishing = false,
        isDestroyed = false,
      ),
    )
  }

  @Test
  fun discreteMediaAndToggleKeysIgnoreRepeatsWithoutBlockingVolumeOrSeek() {
    val discreteKeys =
      listOf(
        KeyEvent.KEYCODE_SPACE,
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
        KeyEvent.KEYCODE_HEADSETHOOK,
        KeyEvent.KEYCODE_MEDIA_PLAY,
        KeyEvent.KEYCODE_MEDIA_PAUSE,
        KeyEvent.KEYCODE_MEDIA_NEXT,
        KeyEvent.KEYCODE_MEDIA_PREVIOUS,
        KeyEvent.KEYCODE_MEDIA_STOP,
      )
    discreteKeys.forEach { keyCode ->
      assertFalse(PlayerKeyInputPolicy.shouldIgnoreRepeatedKey(keyCode, repeatCount = 0, hasModifiers = false))
      assertTrue(PlayerKeyInputPolicy.shouldIgnoreRepeatedKey(keyCode, repeatCount = 1, hasModifiers = false))
      assertTrue(PlayerKeyInputPolicy.shouldIgnoreRepeatedKey(keyCode, repeatCount = 2448, hasModifiers = false))
      assertFalse(PlayerKeyInputPolicy.shouldIgnoreRepeatedKey(keyCode, repeatCount = 1, hasModifiers = true))
    }

    val repeatableKeys =
      listOf(
        KeyEvent.KEYCODE_VOLUME_UP,
        KeyEvent.KEYCODE_VOLUME_DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT,
        KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_MEDIA_REWIND,
        KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
      )
    repeatableKeys.forEach { keyCode ->
      assertFalse(PlayerKeyInputPolicy.shouldIgnoreRepeatedKey(keyCode, repeatCount = 5, hasModifiers = false))
    }
  }

  @Test
  fun activityKeyHandlersAndViewModelDoNotThrowWhenHostIsDetached() {
    val activity = File(root, "app/src/main/java/app/infinity/mpvz/ui/player/PlayerActivity.kt").readText()
    val onKeyDown = activity.substringAfter("override fun onKeyDown(").substringBefore("override fun onKeyUp(")
    val onKeyUp = activity.substringAfter("override fun onKeyUp(").substringBefore("// ==================== System UI Management")
    val viewModel = File(root, "app/src/main/java/app/infinity/mpvz/ui/player/PlayerViewModel.kt").readText()

    assertTrue(onKeyDown.contains("PlayerKeyInputPolicy.canHandleKeyEvent("))
    assertTrue(onKeyDown.indexOf("PlayerKeyInputPolicy.canHandleKeyEvent(") < onKeyDown.indexOf("viewModel.sheetShown"))
    assertTrue(onKeyDown.contains("PlayerKeyInputPolicy.shouldIgnoreRepeatedKey("))
    assertTrue(onKeyUp.contains("PlayerKeyInputPolicy.canHandleKeyEvent("))
    assertTrue(onKeyUp.indexOf("PlayerKeyInputPolicy.canHandleKeyEvent(") < onKeyUp.indexOf("player.onKey("))
    assertFalse(viewModel.contains("Player host is not attached"))
  }
}
