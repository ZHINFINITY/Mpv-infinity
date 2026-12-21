/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class VideoZoomPanMathTest {
  @Test
  fun pinchAtTopLeftCornerShiftsPanTowardBottomRightToAnchorCorner() {
    val result =
      VideoZoomPanMath.stepPinchAndPan(
        currentZoom = 0f,
        currentPanX = 0f,
        currentPanY = 0f,
        prevDist = 100f,
        dist = 180f,
        prevMidX = 40f,
        prevMidY = 30f,
        midX = 40f,
        midY = 30f,
        viewportWidth = 1000f,
        viewportHeight = 600f,
        allowZoom = true,
        allowPan = true,
      )

    assertTrue("Zoom should increase when pinching outward", result.zoom > 0f)
    assertTrue("Top-left pinch must shift video right (positive panX)", result.panX > 0f)
    assertTrue("Top-left pinch must shift video down (positive panY)", result.panY > 0f)
  }

  @Test
  fun pinchAtBottomRightCornerShiftsPanTowardTopLeftToAnchorCorner() {
    val result =
      VideoZoomPanMath.stepPinchAndPan(
        currentZoom = 0f,
        currentPanX = 0f,
        currentPanY = 0f,
        prevDist = 100f,
        dist = 180f,
        prevMidX = 960f,
        prevMidY = 570f,
        midX = 960f,
        midY = 570f,
        viewportWidth = 1000f,
        viewportHeight = 600f,
        allowZoom = true,
        allowPan = true,
      )

    assertTrue("Zoom should increase when pinching outward", result.zoom > 0f)
    assertTrue("Bottom-right pinch must shift video left (negative panX)", result.panX < 0f)
    assertTrue("Bottom-right pinch must shift video up (negative panY)", result.panY < 0f)
  }

  @Test
  fun twoFingerPanMovesWithinBoundsWithoutChangingZoom() {
    val result =
      VideoZoomPanMath.stepPinchAndPan(
        currentZoom = 1f, // 2x scale -> maxX=500, maxY=300
        currentPanX = 0f,
        currentPanY = 0f,
        prevDist = 200f,
        dist = 200f,
        prevMidX = 500f,
        prevMidY = 300f,
        midX = 620f,
        midY = 210f,
        viewportWidth = 1000f,
        viewportHeight = 600f,
        allowZoom = true,
        allowPan = true,
      )

    assertEquals(1f, result.zoom, 1e-4f)
    assertEquals(120f, result.panX, 1e-3f)
    assertEquals(-90f, result.panY, 1e-3f)
  }

  @Test
  fun panClampsToEdgeAtCornerAndResetsWhenZoomedOut() {
    val clamped = VideoZoomPanMath.clampPan(900f, -900f, zoom = 1f, viewportWidth = 1000f, viewportHeight = 600f)
    assertEquals(500f, clamped.first, 1e-3f)
    assertEquals(-300f, clamped.second, 1e-3f)

    val unzoomed = VideoZoomPanMath.clampPan(200f, -150f, zoom = 0f, viewportWidth = 1000f, viewportHeight = 600f)
    assertEquals(0f, unzoomed.first, 1e-5f)
    assertEquals(0f, unzoomed.second, 1e-5f)
  }

  @Test
  fun mpvNormalizedPanDividesByScaledViewportExtent() {
    // At zoom=1 (2x scale) on a 1000px viewport, scaled width is 2000px.
    // Shifting 500px (reaching the corner) corresponds to video-pan-x = 500 / 2000 = 0.25.
    val normalized = VideoZoomPanMath.screenPanToMpvNormalized(panPx = 500f, zoom = 1f, viewportPx = 1000f)
    assertEquals(0.25, normalized, 1e-6)

    // At zoom=2 (4x scale), scaled width is 4000px; 1000px shift -> 0.25.
    val normalized4x = VideoZoomPanMath.screenPanToMpvNormalized(panPx = 1000f, zoom = 2f, viewportPx = 1000f)
    assertEquals(1000.0 / (1000.0 * 2.0.pow(2.0)), normalized4x, 1e-6)
  }

  @Test
  fun maxPanOffsetsUsesRenderedContentDimensionsForPillarboxedVideo() {
    // 4:3 video inside 1920x1080 renders at 1440x1080. At zoom=1 (2x scale), scaled width is 2880 -> maxPanX = 480.
    val (maxX, maxY) =
      VideoZoomPanMath.maxPanOffsets(
        zoom = 1f,
        viewportWidth = 1920f,
        viewportHeight = 1080f,
        contentWidth = 1440f,
        contentHeight = 1080f,
      )
    assertEquals(480f, maxX, 0.01f)
    assertEquals(540f, maxY, 0.01f)
  }

  @Test
  fun renderedVideoDimensionsRespectsStretchFitAndCropModes() {
    val (fitW, fitH) =
      VideoZoomPanMath.renderedVideoDimensions(1920f, 1080f, VideoAspect.Fit, sourceAspect = 4.0 / 3.0)
    assertEquals(1440f, fitW, 0.5f)
    assertEquals(1080f, fitH, 0.5f)

    val (stretchW, stretchH) =
      VideoZoomPanMath.renderedVideoDimensions(1920f, 1080f, VideoAspect.Stretch, sourceAspect = 4.0 / 3.0)
    assertEquals(1920f, stretchW, 0.5f)
    assertEquals(1080f, stretchH, 0.5f)

    val (stretchMaxX, _) =
      VideoZoomPanMath.maxPanOffsets(1f, 1920f, 1080f, stretchW, stretchH)
    assertEquals(960f, stretchMaxX, 0.5f)

    // Custom aspect ratio takes precedence over previous Crop mode (uses Fit geometry)
    val (customW, customH) =
      VideoZoomPanMath.renderedVideoDimensions(
        viewportWidth = 1920f,
        viewportHeight = 1080f,
        videoAspect = VideoAspect.Crop,
        customAspectRatio = 4.0 / 3.0,
        sourceAspect = 16.0 / 9.0,
      )
    assertEquals(1440f, customW, 0.5f)
    assertEquals(1080f, customH, 0.5f)
  }
}
