/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AmbientAspectPolicyTest {
  @Test
  fun fitModePreservesNaturalAspectMarginForGlowAndBounds() {
    val scale =
      AmbientAspectPolicy.computeShaderScale(
        screenAspect = 20.0 / 9.0,
        sourceAspect = 16.0 / 9.0,
        videoAspect = VideoAspect.Fit,
        customAspectRatio = -1.0,
      )
    assertNotNull(scale)
    assertTrue("Pillarboxed video should expand scaleX > 1", scale!!.scaleX > 1.2)
    assertEquals(1.0, scale.scaleY, 1e-6)

    val bounds =
      AmbientAspectPolicy.computeAmbientBounds(
        containerWidth = 2000,
        containerHeight = 900,
        sourceAspect = 16.0 / 9.0,
        videoAspect = VideoAspect.Fit,
        customAspectRatio = -1.0,
      )
    assertNotNull(bounds)
    assertEquals(1600, bounds!!.width)
    assertEquals(900, bounds.height)
  }

  @Test
  fun cropAndStretchKeepVisibleAmbientHaloInsteadOfTurningOff() {
    listOf(VideoAspect.Crop, VideoAspect.Stretch).forEach { mode ->
      val scale =
        AmbientAspectPolicy.computeShaderScale(
          screenAspect = 20.0 / 9.0,
          sourceAspect = 16.0 / 9.0,
          videoAspect = mode,
          customAspectRatio = -1.0,
        )
      assertNotNull(scale)
      assertEquals(AmbientAspectPolicy.FULLSCREEN_SHADER_HALO_SCALE, scale!!.scaleX, 1e-6)
      assertEquals(AmbientAspectPolicy.FULLSCREEN_SHADER_HALO_SCALE, scale.scaleY, 1e-6)

      val bounds =
        AmbientAspectPolicy.computeAmbientBounds(
          containerWidth = 2000,
          containerHeight = 900,
          sourceAspect = 16.0 / 9.0,
          videoAspect = mode,
          customAspectRatio = -1.0,
        )
      assertNotNull(bounds)
      assertTrue("Width must be inset so ambient backdrop remains visible in $mode", bounds!!.width < 2000)
      assertTrue("Height must be inset so ambient backdrop remains visible in $mode", bounds.height < 900)
    }
  }

  @Test
  fun customAspectRatioOverridesSourceAspectForAmbient() {
    val bounds =
      AmbientAspectPolicy.computeAmbientBounds(
        containerWidth = 2000,
        containerHeight = 1000,
        sourceAspect = 16.0 / 9.0,
        videoAspect = VideoAspect.Fit,
        customAspectRatio = 4.0 / 3.0,
      )
    assertNotNull(bounds)
    assertEquals(1333, bounds!!.width)
    assertEquals(1000, bounds.height)
  }
}
