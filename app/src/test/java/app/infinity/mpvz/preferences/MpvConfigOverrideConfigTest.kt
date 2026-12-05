package app.infinity.mpvz.preferences

import org.junit.Assert.assertEquals
import org.junit.Test

class MpvConfigOverrideConfigTest {
  @Test
  fun optionsWrittenInTheUsersConfigAreOwnedByTheConfig() {
    val conf =
      """
      # subtitle styling lives here
      sub-font-size=42
      --sub-ass-override=force
      sub-scale=1.2
      include=/sdcard/mpv/extra.conf
      [hdr]
      target-peak=200
      volume=50
      not-an-mpv-option=1
      """.trimIndent()

    val owned = MpvConfigOverride.optionNamesInConfig(conf)

    assertEquals(setOf("sub-font-size", "sub-ass-override", "sub-scale"), owned)
  }

  @Test
  fun blankOrMissingConfigOwnsNothing() {
    assertEquals(emptySet<String>(), MpvConfigOverride.optionNamesInConfig(null))
    assertEquals(emptySet<String>(), MpvConfigOverride.optionNamesInConfig("  \n\n"))
  }
}
