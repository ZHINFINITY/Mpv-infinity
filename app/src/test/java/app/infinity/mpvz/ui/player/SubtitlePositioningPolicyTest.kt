package app.infinity.mpvz.ui.player

import app.infinity.mpvz.ui.player.controls.components.panels.SubtitlesBorderStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitlePositioningPolicyTest {
  @Test
  fun assBackColourFollowsTheActiveBorderStyle() {
    val shadow = 0xFF000000.toInt()
    val box = 0xFF00FF00.toInt()
    // Outline styling (and the untouched default) fills BackColour from the shadow colour; box
    // styling fills it from the background colour, so neither role borrows the other's colour.
    assertEquals(shadow, assBackColour(SubtitlesBorderStyle.OutlineAndShadow, shadow, box))
    assertEquals(shadow, assBackColour(null, shadow, box))
    assertEquals(box, assBackColour(SubtitlesBorderStyle.BackgroundBox, shadow, box))
    assertEquals(box, assBackColour(SubtitlesBorderStyle.OpaqueBox, shadow, box))
    // A field the user never touched stays out of the override string.
    assertNull(assBackColour(SubtitlesBorderStyle.OutlineAndShadow, null, box))
    assertNull(assBackColour(SubtitlesBorderStyle.BackgroundBox, shadow, null))
  }

  @Test
  fun assStyleOverridesForceOnlyTheBackColourOfTheActiveBorderStyle() {
    // Outline styling with a custom shadow and an untouched box colour must not emit the box colour.
    val outline =
      assStyleOverrides(
        borderStyle = SubtitlesBorderStyle.OutlineAndShadow,
        shadowColor = 0xFF000000.toInt(),
        backgroundColor = 0xFF00FF00.toInt(),
      )
    assertTrue(outline.contains("BackColour=&H00000000"))
    val box =
      assStyleOverrides(
        borderStyle = SubtitlesBorderStyle.BackgroundBox,
        shadowColor = 0xFF000000.toInt(),
        backgroundColor = 0xFF00FF00.toInt(),
      )
    assertTrue(box.contains("BackColour=&H0000FF00"))
  }

  @Test
  fun assStyleColorsUseBgrOrderAndInvertedAlpha() {
    // ARGB 0xFF0000FF is opaque red; ASS wants &HAABBGGRR with 00 meaning opaque.
    assertEquals("&H00FF0000", assStyleColor(0xFF0000FF.toInt()))
    assertEquals("&HFF000000", assStyleColor(0x00000000))
  }

  @Test
  fun assStyleOverridesCarryTheChosenTypography() {
    val value =
      assStyleOverrides(
        font = "Roboto Flex",
        bold = true,
        italic = false,
        textColor = 0xFFFFFF00.toInt(),
        borderColor = 0xFF000000.toInt(),
        borderSize = 3,
        borderStyle = SubtitlesBorderStyle.OutlineAndShadow,
        shadowOffset = 2,
        shadowColor = 0xFF000000.toInt(),
        backgroundColor = 0x00000000,
      )
    assertTrue(value.contains("FontName=Roboto Flex"))
    assertTrue(value.contains("Bold=1"))
    assertTrue(value.contains("PrimaryColour=&H0000FFFF"))
    assertTrue(value.contains("BorderStyle=1"))
    assertTrue(value.contains("Outline=3"))
    assertTrue(value.contains("Shadow=2"))
  }

  @Test
  fun assStyleOverridesKeepBackgroundBoxAsItsOwnBorderStyle() {
    val value =
      assStyleOverrides(
        font = "",
        bold = false,
        italic = false,
        textColor = 0xFFFFFF00.toInt(),
        borderColor = 0xFF000000.toInt(),
        borderSize = 0,
        borderStyle = SubtitlesBorderStyle.BackgroundBox,
        shadowOffset = 0,
        shadowColor = 0xFF000000.toInt(),
        backgroundColor = 0xFF00FF00.toInt(),
      )
    // ASS BorderStyle 4 is the background box; collapsing it to the opaque box loses the setting.
    assertTrue(value.contains("BorderStyle=4"))
    assertTrue(value.contains("BackColour=&H0000FF00"))
  }

  @Test
  fun assStyleOverridesOmitFieldsLeftAtTheirDefault() {
    // A field the user never touched (or cleared with Reset) must not be sent: every field in
    // --sub-ass-style-overrides replaces the ASS script's own value for all of its styles, so a
    // default typography would restyle the script instead of showing its own font and colours.
    assertEquals("", assStyleOverrides())
    assertEquals("Outline=4", assStyleOverrides(borderSize = 4))
  }

  @Test
  fun assOverridePreferenceMapsToOneModeWithLiveSliders() {
    // With the preference off the script keeps its own font/size, but "scale" still applies the
    // user's sub-scale and sub-pos, so the sliders work without a pinch first.
    assertEquals("scale", subtitleAssOverrideValue(overrideAssSubs = false))
    // The explicit "Override ASS/SSA subtitles" preference is the only mode in which mpv applies
    // sub-font/sub-font-size/colours to ASS scripts.
    assertEquals("force", subtitleAssOverrideValue(overrideAssSubs = true))
  }

  @Test
  fun secondaryPositionUsesManualOverrideOrAutomaticLayout() {
    assertEquals(74, resolveSecondarySubtitlePosition(74, -1))
    assertEquals(92, resolveSecondarySubtitlePosition(74, 92))
    assertEquals(150, resolveSecondarySubtitlePosition(74, 180))
  }

  @Test
  fun touchTargetsTheActiveSubtitleLaneAndChoosesNearestWhenBoundsOverlap() {
    assertEquals(SubtitleLane.Primary, resolveSubtitleLaneForTouch(true, false, 12f, Float.POSITIVE_INFINITY))
    assertEquals(SubtitleLane.Secondary, resolveSubtitleLaneForTouch(false, true, Float.POSITIVE_INFINITY, 9f))
    assertEquals(SubtitleLane.Secondary, resolveSubtitleLaneForTouch(true, true, 20f, 5f))
    assertEquals(SubtitleLane.Primary, resolveSubtitleLaneForTouch(true, true, 4f, 8f))
    assertNull(resolveSubtitleLaneForTouch(false, false, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY))
  }

  @Test
  fun subtitleTouchBoundsIncludeTextAreaAndExcludeDistantGestures() {
    val horizontal = estimateSubtitleHorizontalHitboxBounds(
      text = "A short subtitle",
      fontSize = 36f,
      subScale = 1f,
      screenWidth = 1080f,
      screenHeight = 1920f,
      marginX = 25f,
    )
    val vertical = -50f to 150f

    assertTrue(isWithinSubtitleTouchBounds(540f, 1490f, 1500f, horizontal, vertical))
    assertFalse(isWithinSubtitleTouchBounds(0f, 1490f, 1500f, horizontal, vertical))
    assertFalse(isWithinSubtitleTouchBounds(540f, 1000f, 1500f, horizontal, vertical))
  }
}
