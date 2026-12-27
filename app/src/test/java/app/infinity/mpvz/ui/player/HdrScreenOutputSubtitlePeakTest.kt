import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Pins the HDR screen-output subtitle contract: every HDR mode must pin `sub-hdr-peak` to
 * 1000 nits. The shipped libmpv 0.41 default is `sdr` (203 nits), which tone-maps white
 * subtitle text down to gray on HDR output.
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

  private fun ownedPropertiesSection(): String {
    val start = source.indexOf("private val HDR_OWNED_PROPERTIES")
    assertTrue("HDR_OWNED_PROPERTIES must exist", start >= 0)
    val end = source.indexOf("\nprivate fun ", start + 1).let { if (it < 0) source.length else it }
    assertTrue("HDR_OWNED_PROPERTIES must end before the next declaration", end > start)
    return source.substring(start, end)
  }

  @Test
  fun commonSettings_pinsSubHdrPeakTo1000() {
    val section = commonSettingsSection()
    val pinned = Regex("\"sub-hdr-peak\" to \"(\\d+)\"").find(section)?.groupValues?.get(1)?.toIntOrNull()
    assertEquals(
      "sub-hdr-peak must be pinned to 1000 nits: the libmpv 0.41 default (sdr, 203) tone-maps white subtitles gray",
      1000,
      pinned,
    )
    val referenceWhite = Regex("\"hdr-reference-white\" to \"(\\d+)\"").find(section)?.groupValues?.get(1)?.toIntOrNull()
    assertEquals("hdr-reference-white is unchanged at 203", 203, referenceWhite)
  }

  @Test
  fun everyHdrModeOwnsSubHdrPeak() {
    val owned = ownedPropertiesSection()
    assertTrue(
      "HDR-owned property list must include sub-hdr-peak: every mode pins it, so the complete-profile invariant requires ownership",
      owned.contains("\"sub-hdr-peak\""),
    )
  }

  @Test
  fun everyModeUsesCommonSettings() {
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
