/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

class MpvConfAudioFilterParserTest {
  @Test
  fun extractsCustomAfEntriesFromMpvConfIgnoringComments() {
    val conf =
      """
      # af=ignored
      vo=gpu-next
      af=loudnorm
      af-add = dynaudnorm
      af-append=lavfi=[aecho]
      """.trimIndent()
    assertEquals("loudnorm,dynaudnorm,lavfi=[aecho]", MpvConfAudioFilterParser.extractCustomAfFromMpvConf(conf))
    assertEquals("", MpvConfAudioFilterParser.extractCustomAfFromMpvConf("# only comments\nvo=gpu"))
  }
}
