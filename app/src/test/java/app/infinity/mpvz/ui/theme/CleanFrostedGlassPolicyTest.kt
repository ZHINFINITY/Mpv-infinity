package app.infinity.mpvz.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanFrostedGlassPolicyTest {
  private fun source(name: String): String {
    val relative = "src/main/java/app/infinity/mpvz/ui/theme/$name.kt"
    return listOf(File(relative), File("app/$relative")).first { it.exists() }.readText()
  }

  @Test
  fun downscaleDimensionsStayBoundedAndPositive() {
    assertEquals(0, CleanFrostedGlassPolicy.scaledCaptureDimension(0))
    assertEquals(0, CleanFrostedGlassPolicy.scaledCaptureDimension(-10))
    assertEquals(1, CleanFrostedGlassPolicy.scaledCaptureDimension(1))
    assertEquals(96, CleanFrostedGlassPolicy.scaledCaptureDimension(384))
    assertEquals(270, CleanFrostedGlassPolicy.scaledCaptureDimension(1080))
  }

  @Test
  fun sharedBlurDpFollowsFrostStrengthWithinSafeBounds() {
    assertEquals(0f, CleanFrostedGlassPolicy.sharedBlurDp(0f), 0.001f)
    assertEquals(0f, CleanFrostedGlassPolicy.sharedBlurDp(Float.NaN), 0.001f)
    assertEquals(CleanFrostedGlassPolicy.BaseBlurDp, CleanFrostedGlassPolicy.sharedBlurDp(1f), 0.001f)
    assertTrue(CleanFrostedGlassPolicy.sharedBlurDp(0.1f) >= CleanFrostedGlassPolicy.MinBlurDp)
    assertEquals(CleanFrostedGlassPolicy.MaxBlurDp, CleanFrostedGlassPolicy.sharedBlurDp(2f), 0.001f)
    assertEquals(CleanFrostedGlassPolicy.MaxBlurDp, CleanFrostedGlassPolicy.sharedBlurDp(99f), 0.001f)
    assertEquals(
      GlassSurfacePolicy.browserPopupFrostDp(0f) * CleanFrostedGlassPolicy.DownscaleFactor,
      CleanFrostedGlassPolicy.sharedPopupBlurDp(0f),
      0.001f,
    )
    assertTrue(CleanFrostedGlassPolicy.sharedPopupBlurDp(Float.NaN) >= CleanFrostedGlassPolicy.MinBlurDp)
  }

  @Test
  fun scrimColorAndAlphaKeepCleanContrastInDarkAndLightThemes() {
    val accent = Color(0xFF4F8CFF)
    assertEquals(CleanFrostedGlassPolicy.DarkScrimBase, CleanFrostedGlassPolicy.scrimColor(darkTheme = true, selected = false, accentTint = accent))
    assertEquals(CleanFrostedGlassPolicy.LightScrimBase, CleanFrostedGlassPolicy.scrimColor(darkTheme = false, selected = false, accentTint = accent))
    assertFalse(CleanFrostedGlassPolicy.DarkScrimBase == CleanFrostedGlassPolicy.scrimColor(darkTheme = true, selected = true, accentTint = accent))

    val darkLive = CleanFrostedGlassPolicy.scrimAlpha(darkTheme = true, selected = false, hasScene = true, regular = false, opacity = 0.88f)
    val darkFallback = CleanFrostedGlassPolicy.scrimAlpha(darkTheme = true, selected = false, hasScene = false, regular = false, opacity = 0.88f)
    val darkRegular = CleanFrostedGlassPolicy.scrimAlpha(darkTheme = true, selected = false, hasScene = true, regular = true, opacity = 0.88f)
    val lightLive = CleanFrostedGlassPolicy.scrimAlpha(darkTheme = false, selected = false, hasScene = true, regular = false, opacity = 0.88f)

    assertTrue("dark live scrim should stay around 40-50%", darkLive in 0.40f..0.52f)
    assertTrue("no-scene fallback must be more opaque than live blur", darkFallback > darkLive)
    assertTrue("regular popups must be slightly more opaque than clear pills", darkRegular > darkLive)
    assertTrue("light live scrim should stay crisp satin porcelain", lightLive in 0.72f..0.84f)
  }

  @Test
  fun hairlineRimRespectsStrengthAndWidthBounds() {
    assertEquals(0f, CleanFrostedGlassPolicy.rimTopAlpha(darkTheme = true, selected = false, highlight = 0.18f, rimStrength = 0f), 0.001f)
    assertEquals(0f, CleanFrostedGlassPolicy.rimBottomAlpha(darkTheme = true, rimStrength = 0f), 0.001f)
    val topDark = CleanFrostedGlassPolicy.rimTopAlpha(darkTheme = true, selected = false, highlight = 0.18f, rimStrength = 1f)
    val bottomDark = CleanFrostedGlassPolicy.rimBottomAlpha(darkTheme = true, rimStrength = 1f)
    assertTrue("top-left specular must be brighter than bottom-right edge", topDark > bottomDark)
    assertEquals(CleanFrostedGlassPolicy.DefaultHairlineWidthDp, CleanFrostedGlassPolicy.rimWidthDp(GlassRimLightPolicy.DefaultWidthDp), 0.01f)
    assertTrue(CleanFrostedGlassPolicy.rimWidthDp(Float.NaN) == CleanFrostedGlassPolicy.DefaultHairlineWidthDp)
  }

  @Test
  fun browserAndPlayerRenderersWireFastAgslRefractionAndSkipDoubleRimInFrostedFastMode() {
    val browser = source("BrowserGlassScene")
    val player = source("LiquidGlassBackdrop")
    assertTrue(browser.contains("rememberSharedFrostedBlurEffect("))
    assertTrue(browser.contains("CleanFrostedGlassPolicy.DownscaleFactor"))
    assertTrue(browser.contains("RuntimeShaderSupport.fastRefractHandleOrNull("))
    assertTrue(browser.contains("enabled = floating && !frostedFast"))
    assertTrue(player.contains("RuntimeShaderSupport.bindFastPlayerRefractOrNull("))
    assertTrue(player.contains("enabled = drawRim && !frostedFast"))
    assertTrue(browser.contains("TelegramEdgeFadeOverlay"))
    assertTrue(browser.contains("val paneOrigin = remember { FloatArray(2) }"))
    assertTrue(browser.contains("scene.isFlatStaticSolid"))
    assertEquals(Color.Transparent, CleanFrostedGlassPolicy.outerStrokeColor(darkTheme = true))
    assertTrue(CleanFrostedGlassPolicy.outerStrokeColor(darkTheme = false).alpha > 0f)
  }

  @Test
  fun fastAgslRefractionPolicyGatesApi33AndFallsBackCleanlyOnOlderAndroid() {
    assertFalse(CleanFrostedGlassPolicy.fastRefractionEnabled(sdkInt = 32, deviceAllowsRefraction = true, refractionStrength = 1f, edgeBar = false))
    assertFalse(CleanFrostedGlassPolicy.fastRefractionEnabled(sdkInt = 33, deviceAllowsRefraction = false, refractionStrength = 1f, edgeBar = false))
    assertFalse(CleanFrostedGlassPolicy.fastRefractionEnabled(sdkInt = 33, deviceAllowsRefraction = true, refractionStrength = 0f, edgeBar = false))
    assertFalse(CleanFrostedGlassPolicy.fastRefractionEnabled(sdkInt = 33, deviceAllowsRefraction = true, refractionStrength = Float.NaN, edgeBar = false))
    assertFalse(CleanFrostedGlassPolicy.fastRefractionEnabled(sdkInt = 33, deviceAllowsRefraction = true, refractionStrength = 1f, edgeBar = true))
    assertTrue(CleanFrostedGlassPolicy.fastRefractionEnabled(sdkInt = 33, deviceAllowsRefraction = true, refractionStrength = 1f, edgeBar = false))

    assertEquals(30f, CleanFrostedGlassPolicy.fastRefractionThicknessPx(1080f, 600f, 3f), 0.001f)
    assertEquals(22f, CleanFrostedGlassPolicy.fastRefractionThicknessPx(300f, 100f, 3f), 0.001f)
    assertEquals(1f, CleanFrostedGlassPolicy.fastRefractionThicknessPx(0f, 50f, 3f), 0.001f)

    assertEquals(0f, CleanFrostedGlassPolicy.fastRefractionIntensity(0f), 0f)
    assertEquals(0f, CleanFrostedGlassPolicy.fastRefractionIntensity(Float.NaN), 0f)
    assertEquals(CleanFrostedGlassPolicy.FastRefractionBaseIntensity, CleanFrostedGlassPolicy.fastRefractionIntensity(1f, 0f), 0.001f)
    assertTrue(CleanFrostedGlassPolicy.fastRefractionIntensity(1f, 1f) > CleanFrostedGlassPolicy.fastRefractionIntensity(1f, 0f))

    val shader = CleanFrostedGlassPolicy.TELEGRAM_FAST_REFRACT_SHADER
    assertTrue(shader.contains("float roundedBoxSdf("))
    assertTrue(shader.contains("float3 snellRefract("))
    assertTrue(shader.contains("uniform shader scene;"))
    assertTrue(shader.contains("if (intensity <= 0.0001 || sd <= -t)"))
  }

  @Test
  fun vibrantAccentBoostsPastelDynamicPrimaryWhilePreservingHue() {
    val pastelBlue = Color(0xFFB4C5FF) // Material 3 Dark Dynamic tone 80
    val boostedDark = CleanFrostedGlassPolicy.vibrantAccent(pastelBlue, darkTheme = true)
    assertTrue("boosted dark blue must remain blue-dominant", boostedDark.blue > boostedDark.green && boostedDark.green > boostedDark.red)
    val oldSpread = pastelBlue.blue - pastelBlue.red
    val newSpread = boostedDark.blue - boostedDark.red
    assertTrue("boosted dark accent must be significantly more saturated than tone-80 pastel", newSpread > oldSpread * 1.6f)

    val boostedLight = CleanFrostedGlassPolicy.vibrantAccent(pastelBlue, darkTheme = false)
    assertTrue("boosted light blue must remain blue-dominant", boostedLight.blue > boostedLight.green && boostedLight.green > boostedLight.red)

    val neutralGrey = Color(0xFF9E9E9E)
    val neutralResult = CleanFrostedGlassPolicy.vibrantAccent(neutralGrey, darkTheme = true)
    assertEquals(neutralResult.red, neutralResult.green, 0.08f)
  }

  @Test
  fun playerLiveFallbackAlphaKeepsSurfaceViewSheetsReadableAndTranslucent() {
    val darkRegular = CleanFrostedGlassPolicy.playerLiveFallbackAlpha(darkTheme = true, regular = true, opacity = 0.88f)
    val darkClear = CleanFrostedGlassPolicy.playerLiveFallbackAlpha(darkTheme = true, regular = false, opacity = 0.88f)
    val lightRegular = CleanFrostedGlassPolicy.playerLiveFallbackAlpha(darkTheme = false, regular = true, opacity = 0.88f)
    assertTrue("dark regular player sheet should stay translucent obsidian", darkRegular in 0.52f..0.72f)
    assertTrue("dark clear player pill should be lighter than regular sheet", darkClear < darkRegular)
    assertTrue("light regular player sheet should stay crisp satin porcelain", lightRegular in 0.76f..0.90f)
    val darkRegularMinOpacity = CleanFrostedGlassPolicy.scrimAlpha(
      darkTheme = true, selected = false, hasScene = true, regular = true, opacity = 0.72f,
    )
    assertTrue("dark regular popup must keep >= 0.62 contrast floor even at 0.72 opacity", darkRegularMinOpacity >= 0.62f)
    val greenApplePrimary = Color(0xFF188038)
    val textAccentLight = CleanFrostedGlassPolicy.vibrantTextAccent(greenApplePrimary, darkTheme = false)
    assertTrue("light text accent must remain contrast-safe on pale pills", textAccentLight.luminance() <= 0.22f)
  }
}
