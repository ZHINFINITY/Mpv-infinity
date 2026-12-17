/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */
package app.infinity.mpvz.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Pins the HDR screen-output subtitle contract: text subtitles and OSD must not follow
 * `hdr-reference-white` (203 nits) in HDR modes, where white subtitles render as dim gray.
 *
 * Regression: with the hdr-toys chain active, `sub-hdr-peak` was never set, so mpv's
 * `auto` made subtitles follow `hdr-reference-white` and white subs turned gray.
 */
class HdrScreenOutputSubtitlePeakTest {
  private val source: String =
    File("src/main/java/app/infinity/mpvz/ui/player/HdrScreenOutput.kt").readText()

  private fun commonSettingsSection(): String {
    val start = source.indexOf("private fun commonSettings(")
    assertTrue("commonSettings() must exist", start >= 0)
    val end = source.indexOf("\nprivate fun ", start + 1).let { if (it < 0) source.length else it }
    return source.substring(start, end)
  }

  @Test
  fun commonSettings_pinsSubtitleHdrPeakAboveReferenceWhite() {
    val section = commonSettingsSection()
    val peak = Regex("\"sub-hdr-peak\" to \"(\\d+)\"").find(section)?.groupValues?.get(1)?.toIntOrNull()
    assertEquals("sub-hdr-peak must be pinned in commonSettings", 1000, peak)
    val referenceWhite = Regex("\"hdr-reference-white\" to \"(\\d+)\"").find(section)?.groupValues?.get(1)?.toIntOrNull()
    assertEquals("hdr-reference-white is unchanged at 203", 203, referenceWhite)
  }

  @Test
  fun everyHdrModeIncludesSubtitlePeakInOwnedProperties() {
    assertTrue(
      "HDR-owned property list must include sub-hdr-peak so switching modes resets it",
      "sub-hdr-peak" in source,
    )
    val start = source.indexOf("private val HDR_OWNED_PROPERTIES")
    assertTrue("HDR_OWNED_PROPERTIES must exist", start >= 0)
    val end = source.indexOf("internal fun hdrScreenOutputSettings", start)
    assertTrue("hdrScreenOutputSettings must follow HDR_OWNED_PROPERTIES", end > start)
    val owned = source.substring(start, end)
    assertTrue(
      "sub-hdr-peak must be in HDR_OWNED_PROPERTIES so mode switches clear it",
      owned.contains("\"sub-hdr-peak\""),
    )
  }

  @Test
  fun everyModeIncludesSubtitlePeak() {
    // offSettings, hdrToysSettings and linearHdrSettings all delegate to commonSettings, which
    // is what keeps the complete-profile invariant satisfied for every mode.
    listOf("offSettings()", "hdrToysSettings(", "linearHdrSettings(").forEach { builder ->
      val start = source.indexOf("private fun $builder")
      assertTrue("$builder must exist", start >= 0)
      val end = source.indexOf("\nprivate fun ", start + 1).let { if (it < 0) source.length else it }
      val block = source.substring(start, end)
      assertTrue("$builder must use commonSettings()", "commonSettings(" in block)
    }
  }
}
