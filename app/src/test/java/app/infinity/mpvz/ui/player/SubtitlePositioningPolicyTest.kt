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
  fun liveStyleWritesEveryFieldSoResetRestoresDefaults() {
    val options = liveStyle().toMpvOptions()

    // mpv keeps the last value it was given, so Reset must write the defaults back; a writer that
    // skipped the untouched fields left the track painted in the colours that had just been cleared.
    assertEquals(
      setOf(
        "sub-font",
        "sub-font-size",
        "sub-bold",
        "sub-italic",
        "sub-color",
        "sub-border-color",
        "sub-border-size",
        "sub-shadow-offset",
        "sub-shadow-color",
        "sub-back-color",
        "sub-border-style",
      ),
      options.keys,
    )
    assertEquals("sans-serif", options["sub-font"])
    assertEquals(55, options["sub-font-size"])
    assertEquals("no", options["sub-bold"])
    assertEquals("#FFFFFFFF", options["sub-color"])
    assertEquals("outline-and-shadow", options["sub-border-style"])
  }

  @Test
  fun liveStyleNeverWritesTheAssOverrideString() {
    // --sub-ass-style-overrides applies in every override mode (so colours landed on ASS scripts
    // with the switch off) and is a hard subtitle reload, which froze the picture on every drag.
    assertFalse(liveStyle().toMpvOptions().containsKey("sub-ass-style-overrides"))
  }

  @Test
  fun liveStyleCarriesTheChosenTypography() {
    val options =
      liveStyle(
        fontFamily = "Roboto Flex",
        bold = true,
        textColor = 0xFFFFFF00.toInt(),
        borderColor = 0xFF000000.toInt(),
        borderSize = 4,
        shadowOffset = 2,
        backgroundColor = 0xFF00FF00.toInt(),
        borderStyle = SubtitlesBorderStyle.BackgroundBox,
      ).toMpvOptions()

    assertEquals("Roboto Flex", options["sub-font"])
    assertEquals("yes", options["sub-bold"])
    assertEquals("#FFFFFF00", options["sub-color"])
    assertEquals("#FF000000", options["sub-border-color"])
    assertEquals(4, options["sub-border-size"])
    assertEquals(2, options["sub-shadow-offset"])
    assertEquals("#FF00FF00", options["sub-back-color"])
    assertEquals("background-box", options["sub-border-style"])
  }

  private fun liveStyle(
    fontFamily: String = "sans-serif",
    bold: Boolean = false,
    textColor: Int = 0xFFFFFFFF.toInt(),
    borderColor: Int = 0xFF000000.toInt(),
    borderSize: Int = 3,
    shadowOffset: Int = 0,
    backgroundColor: Int = 0x64000000,
    borderStyle: SubtitlesBorderStyle = SubtitlesBorderStyle.OutlineAndShadow,
  ) = SubtitleLiveStyle(
    fontFamily = fontFamily,
    fontSize = 55,
    bold = bold,
    italic = false,
    textColor = textColor,
    borderColor = borderColor,
    borderSize = borderSize,
    shadowOffset = shadowOffset,
    shadowColor = borderColor,
    backgroundColor = backgroundColor,
    borderStyle = borderStyle,
  )

  @Test
  fun assStyleColorsUseBgrOrderAndInvertedAlpha() {
    // ARGB 0xFF0000FF is opaque red; ASS wants &HAABBGGRR with 00 meaning opaque.
    assertEquals("&H00FF0000", assStyleColor(0xFF0000FF.toInt()))
    assertEquals("&HFF000000", assStyleColor(0x00000000))
  }

  @Test
  fun assOverridePreferenceMapsToOneModeWithLiveSliders() {
    // With the preference off the script keeps its own font/size, but "scale" still applies the
    // user's sub-scale and sub-pos, so the sliders work without a pinch first.
    assertEquals("scale", subtitleAssOverrideValue(overrideAssSubs = false, secondarySubtitleActive = false))
    // The explicit "Override ASS/SSA subtitles" preference is the only mode in which mpv applies
    // sub-font/sub-font-size/colours to ASS scripts.
    assertEquals("force", subtitleAssOverrideValue(overrideAssSubs = true, secondarySubtitleActive = false))
    // mpvRx's rule: a selected secondary lane forces both lanes, so the switch writes nothing while
    // one is loaded and mpv never runs the hard re-decode that drops the secondary track.
    assertEquals("force", subtitleAssOverrideValue(overrideAssSubs = false, secondarySubtitleActive = true))
    assertEquals("force", subtitleAssOverrideValue(overrideAssSubs = true, secondarySubtitleActive = true))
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
