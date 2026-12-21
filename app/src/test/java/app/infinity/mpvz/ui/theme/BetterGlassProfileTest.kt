/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.theme

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BetterGlassProfileTest {
  @After
  fun resetRuntime() {
    BetterGlassProfile.updateRuntime(active = false, density = 1f)
  }

  @Test
  fun defaultsLeaveStockGlassContractsUntouched() {
    assertFalse(GlassCustomization().betterOptics)
    assertFalse(BetterGlassProfile.active)
    assertEquals(1.5f, BetterGlassProfile.REFRACTIVE_INDEX, 0f)
    assertEquals(0.75f, BetterGlassProfile.REFRACTION_INTENSITY, 0f)
    assertEquals(11f, BetterGlassProfile.THICKNESS_DP, 0f)
    assertEquals(0.85f, BetterGlassProfile.TINT_ALPHA, 0f)
    assertFalse(BetterGlassProfile.COLOUR_EDGE)
  }

  @Test
  fun thicknessUsesElevenDpOnLargeSurfacesAndClampsToOneFifthOnSmallPills() {
    val density = 3f
    assertEquals(33f, BetterGlassProfile.thicknessPx(1080f, 600f, density), 0.001f)
    assertEquals(20f, BetterGlassProfile.thicknessPx(300f, 100f, density), 0.001f)
    assertEquals(1f, BetterGlassProfile.thicknessPx(0f, 50f, density), 0.001f)
    assertEquals(1f, BetterGlassProfile.thicknessPx(Float.NaN, 100f, density), 0.001f)
  }

  @Test
  fun intensityStaysBoundedAndRespectsZeroRefraction() {
    assertEquals(0f, BetterGlassProfile.playerIntensity(0f, 3f), 0f)
    assertEquals(0f, BetterGlassProfile.playerIntensity(Float.NaN, 3f), 0f)
    assertEquals(0.75f, BetterGlassProfile.playerIntensity(12f, 3f), 0.001f)
    assertEquals(1.5f, BetterGlassProfile.playerIntensity(500f, 3f), 0.001f)

    assertEquals(0f, BetterGlassProfile.browserIntensity(0f, 3f, 0f), 0f)
    assertEquals(0.75f, BetterGlassProfile.browserIntensity(15f, 3f, 0f), 0.001f)
    assertTrue(BetterGlassProfile.browserIntensity(15f, 3f, 1f) > BetterGlassProfile.browserIntensity(15f, 3f, 0f))
    assertEquals(1.5f, BetterGlassProfile.browserIntensity(500f, 3f, 1f), 0.001f)
  }

  @Test
  fun snellShadersExposeRequiredUniformsAndCleanRoomMath() {
    val playerShader = BetterGlassProfile.PLAYER_SNELL_SHADER
    assertTrue(playerShader.contains("float roundedBoxSdf("))
    assertTrue(playerShader.contains("float3 snellRefract("))
    assertTrue(playerShader.contains("uniform float thickness;"))
    assertTrue(playerShader.contains("uniform float ior;"))
    assertTrue(playerShader.contains("uniform float intensity;"))

    val browserShader = BetterGlassProfile.BROWSER_SNELL_SHADER
    assertTrue(browserShader.contains("float roundedBoxSdf("))
    assertTrue(browserShader.contains("float3 snellRefract("))
    assertTrue(browserShader.contains("uniform float thickness;"))
    assertTrue(browserShader.contains("uniform float ior;"))
    assertTrue(browserShader.contains("uniform float intensity;"))
  }
}
