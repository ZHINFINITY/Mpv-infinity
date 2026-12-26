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
  fun everyDynamicCropConflictIsRecognizedFromBothSources() {
    val options = MpvConfigControlledFeatures.DYNAMIC_CROP
    assertEquals(options, MpvConfigOverride.resolveOptionNames(options))
    val config = options.joinToString("\n") { "--$it=1" }
    assertEquals(options, MpvConfigOverride.optionNamesInConfig(config))
    assertEquals(emptySet<String>(), MpvConfigOverride.optionNamesInConfig("[conditional]\n$config"))
  }

  @Test
  fun liveGeometryConflictsBlockCropWithoutRequiringStoredOverrides() {
    try {
      MpvConfigOverridePolicy.configure(emptySet(), "keepaspect=no\nvideo-zoom=1")
      assertEquals(setOf("keepaspect", "video-zoom"), MpvConfigOverridePolicy.effectiveOptionNames(emptySet()))
      assertEquals(true, MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.DYNAMIC_CROP))
      assertEquals(false, MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.VIDEO_ASPECT))
      for (option in listOf("panscan", "video-aspect-override")) {
        MpvConfigOverridePolicy.configure(emptySet(), "$option=1")
        val effective = MpvConfigOverridePolicy.effectiveOptionNames(emptySet())
        assertEquals(setOf(option), effective)
        assertEquals(true, MpvConfigControlledFeatures.VIDEO_ASPECT.any(effective::contains))
      }
    } finally {
      MpvConfigOverridePolicy.configure(emptySet())
    }
  }

  @Test
  fun negatedGeometryFlagsBlockCropOnlyAsBareTopLevelOptions() {
    for (flag in listOf("keepaspect", "video-unscaled")) {
      for (form in listOf(flag, "$flag=no", "no-$flag", "--no-$flag # disabled")) {
        assertEquals(form, setOf(flag), MpvConfigOverride.optionNamesInConfig(form))
      }
    }
    val ignored = "no-keepaspect=yes\nno-video-zoom\n[conditional]\nno-keepaspect"
    assertEquals(emptySet<String>(), MpvConfigOverride.optionNamesInConfig(ignored))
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
