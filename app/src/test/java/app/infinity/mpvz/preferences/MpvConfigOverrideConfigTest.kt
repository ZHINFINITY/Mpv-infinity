package app.infinity.mpvz.preferences

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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

  @Test
  fun defaultSectionReturnsToTopLevelOptions() {
    val conf =
      """
      [hdr]
      target-peak=200
      [default]
      sub-font-size=42
      """.trimIndent()

    assertEquals(setOf("sub-font-size"), MpvConfigOverride.optionNamesInConfig(conf))
  }

  @Test
  fun bareFlagsOwnTheirOption() {
    val conf =
      """
      sub-bold
      sub-italic=yes
      """.trimIndent()

    assertEquals(setOf("sub-bold", "sub-italic"), MpvConfigOverride.optionNamesInConfig(conf))
  }

  @Test
  fun configurationKeyChangesWhenTheConfigContentChanges() {
    MpvConfigOverridePolicy.configure(emptySet(), "sub-font-size=42")
    val first = MpvConfigOverridePolicy.configurationKey()
    MpvConfigOverridePolicy.configure(emptySet(), "sub-font-size=64")
    val second = MpvConfigOverridePolicy.configurationKey()

    // Same owned option name, different value: the core must not be reused.
    assertNotEquals(first, second)
    MpvConfigOverridePolicy.configure(emptySet(), null)
  }
}
