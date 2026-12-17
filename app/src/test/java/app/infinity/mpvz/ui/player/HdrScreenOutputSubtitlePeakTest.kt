import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Pins the HDR screen-output subtitle contract: subtitles must stay at mpv's default
 * `sub-hdr-peak` (auto) in every HDR mode. Declaring a peak tone-maps white subtitle text down
 * from that peak and renders it gray (matching mpvRx, which never sets the property).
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
  fun commonSettings_leavesSubHdrPeakAtMpvDefault() {
    val section = commonSettingsSection()
    assertFalse(
      "sub-hdr-peak must not be pinned: a forced peak tone-maps subtitles gray",
      section.contains("\"sub-hdr-peak\""),
    )
    val referenceWhite = Regex("\"hdr-reference-white\" to \"(\\d+)\"").find(section)?.groupValues?.get(1)?.toIntOrNull()
    assertEquals("hdr-reference-white is unchanged at 203", 203, referenceWhite)
  }

  @Test
  fun everyHdrModeOmitsSubtitlePeakFromOwnedProperties() {
    val start = source.indexOf("private val HDR_OWNED_PROPERTIES")
    assertTrue("HDR_OWNED_PROPERTIES must exist", start >= 0)
    val end = source.indexOf("internal fun hdrScreenOutputSettings", start)
    assertTrue("hdrScreenOutputSettings must follow HDR_OWNED_PROPERTIES", end > start)
    val owned = source.substring(start, end)
    assertFalse(
      "HDR-owned property list must not include sub-hdr-peak (mpv default auto keeps subs white)",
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
