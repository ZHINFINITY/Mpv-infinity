/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import app.infinity.mpvz.ui.player.controls.components.sheets.appendJumpToTimeDigit
import app.infinity.mpvz.ui.player.controls.components.sheets.formatJumpToTime
import app.infinity.mpvz.ui.player.controls.components.sheets.isJumpToTimeOutOfRange
import app.infinity.mpvz.ui.player.controls.components.sheets.parseJumpToTimeDigits
import app.infinity.mpvz.ui.player.controls.components.sheets.setJumpToTimeSeconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JumpToTimeInputTest {
  @Test
  fun digitsAreReadAsHoursMinutesAndSecondsFromTheRight() {
    assertEquals(0, parseJumpToTimeDigits(""))
    assertEquals(9, parseJumpToTimeDigits("9"))
    assertEquals(38 * 60 + 31, parseJumpToTimeDigits("3831"))
    assertEquals(6 * 3600, parseJumpToTimeDigits("60000"))
    assertEquals(12 * 3600 + 34 * 60 + 56, parseJumpToTimeDigits("123456"))
    assertEquals(12 * 3600 + 34 * 60 + 56, parseJumpToTimeDigits("1234567"))
  }

  @Test
  fun appendedDigitsStopAtSix() {
    assertEquals("38", appendJumpToTimeDigit("3", '8'))
    assertEquals("123456", appendJumpToTimeDigit("123456", '7'))
  }

  @Test
  fun secondsShortcutsKeepTypedHoursAndMinutes() {
    assertEquals("3830", setJumpToTimeSeconds("3831", 30))
    assertEquals("3800", setJumpToTimeSeconds("3831", 0))
    assertEquals("30", setJumpToTimeSeconds("", 30))
    assertEquals("0", setJumpToTimeSeconds("", 0))
    assertEquals("0", setJumpToTimeSeconds("9", 0))
  }

  @Test
  fun rangeCheckUsesTheUnroundedDuration() {
    assertTrue(isJumpToTimeOutOfRange(60, 59.2))
    assertFalse(isJumpToTimeOutOfRange(59, 59.2))
    assertFalse(isJumpToTimeOutOfRange(2700, 2700.0))
    assertFalse(isJumpToTimeOutOfRange(100, 0.0))
  }

  @Test
  fun clockFormattingMatchesShortAndLongVideos() {
    assertEquals("0:09", formatJumpToTime(9))
    assertEquals("44:59", formatJumpToTime(44 * 60 + 59))
    assertEquals("6:00:00", formatJumpToTime(6 * 3600))
  }
}
