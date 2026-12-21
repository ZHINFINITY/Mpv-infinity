/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */
package app.infinity.mpvz.ui.player

import android.view.KeyEvent

/**
 * Guards hardware key dispatch during async player startup/teardown and suppresses key-repeat
 * floods on discrete toggle or navigation keys (for example a held headset play/pause button).
 */
internal object PlayerKeyInputPolicy {
  private val discreteKeys =
    setOf(
      KeyEvent.KEYCODE_SPACE,
      KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
      KeyEvent.KEYCODE_HEADSETHOOK,
      KeyEvent.KEYCODE_MEDIA_PLAY,
      KeyEvent.KEYCODE_MEDIA_PAUSE,
      KeyEvent.KEYCODE_MEDIA_NEXT,
      KeyEvent.KEYCODE_MEDIA_PREVIOUS,
      KeyEvent.KEYCODE_MEDIA_STOP,
    )

  fun canHandleKeyEvent(
    hostAttached: Boolean,
    initializationComplete: Boolean,
    isFinishing: Boolean,
    isDestroyed: Boolean,
  ): Boolean = hostAttached && initializationComplete && !isFinishing && !isDestroyed

  fun shouldIgnoreRepeatedKey(
    keyCode: Int,
    repeatCount: Int,
    hasModifiers: Boolean,
  ): Boolean = !hasModifiers && repeatCount > 0 && keyCode in discreteKeys
}
