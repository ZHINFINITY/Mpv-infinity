/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import kotlin.math.ln
import kotlin.math.pow

/**
 * Pure math helpers for focal-point pinch-to-zoom and 2-finger panning across both MPV and
 * Native (Media3) renderers, working identically whether playback is running or paused.
 */
object VideoZoomPanMath {
  const val MIN_ZOOM = -1f
  const val MAX_ZOOM = 3f
  const val ZOOM_GESTURE_SENSITIVITY = 1.2f

  data class Transform(
    val zoom: Float,
    val panX: Float,
    val panY: Float,
  )

  /**
   * Computes the unzoomed rendered video dimensions inside `(viewportWidth, viewportHeight)`
   * for the active [VideoAspect] mode and optional custom/source aspect ratio.
   */
  fun renderedVideoDimensions(
    viewportWidth: Float,
    viewportHeight: Float,
    videoAspect: VideoAspect,
    customAspectRatio: Double = -1.0,
    sourceAspect: Double? = null,
    cropScale: Float? = null,
  ): Pair<Float, Float> {
    if (viewportWidth <= 0f || viewportHeight <= 0f) return viewportWidth to viewportHeight
    // Gesture deltas are in screen pixels. Dynamic crop always fits the source inside
    // a scaled View, even when the saved manual mode is Stretch or a custom ratio.
    if (cropScale != null) {
      val scale = cropScale.takeIf { it.isFinite() && it >= 1f } ?: 1f
      return renderedVideoDimensions(viewportWidth * scale, viewportHeight * scale, VideoAspect.Fit, sourceAspect = sourceAspect)
    }
    if (videoAspect == VideoAspect.Stretch && customAspectRatio <= 0.0) {
      return viewportWidth to viewportHeight
    }
    val effectiveAspect =
      when {
        customAspectRatio > 0.0 && customAspectRatio.isFinite() -> customAspectRatio.toFloat()
        sourceAspect != null && sourceAspect > 0.0 && sourceAspect.isFinite() -> sourceAspect.toFloat()
        else -> return viewportWidth to viewportHeight
      }
    val screenAspect = viewportWidth / viewportHeight
    // Custom aspect ratios always render with Fit geometry on both Native and MPV, overriding prior Crop/Stretch.
    if (customAspectRatio > 0.0 && customAspectRatio.isFinite()) {
      return if (effectiveAspect < screenAspect) {
        (viewportHeight * effectiveAspect) to viewportHeight
      } else {
        viewportWidth to (viewportWidth / effectiveAspect)
      }
    }
    return when (videoAspect) {
      VideoAspect.Stretch -> viewportWidth to viewportHeight
      VideoAspect.Crop ->
        if (effectiveAspect > screenAspect) {
          (viewportHeight * effectiveAspect) to viewportHeight
        } else {
          viewportWidth to (viewportWidth / effectiveAspect)
        }
      VideoAspect.Fit ->
        if (effectiveAspect < screenAspect) {
          (viewportHeight * effectiveAspect) to viewportHeight
        } else {
          viewportWidth to (viewportWidth / effectiveAspect)
        }
    }
  }

  /**
   * Computes the maximum symmetric pan offset (in screen pixels) that keeps the zoomed video
   * covering the viewport without exposing empty margins. Returns `(0f, 0f)` when not zoomed in.
   */
  fun maxPanOffsets(
    zoom: Float,
    viewportWidth: Float,
    viewportHeight: Float,
    contentWidth: Float = viewportWidth,
    contentHeight: Float = viewportHeight,
  ): Pair<Float, Float> {
    if (viewportWidth <= 0f || viewportHeight <= 0f) return 0f to 0f
    val effectiveContentW = if (contentWidth.isFinite() && contentWidth > 0f) contentWidth else viewportWidth
    val effectiveContentH = if (contentHeight.isFinite() && contentHeight > 0f) contentHeight else viewportHeight
    val scale = 2f.pow(zoom.coerceIn(MIN_ZOOM, MAX_ZOOM))
    val maxX = ((effectiveContentW * scale - viewportWidth) / 2f).coerceAtLeast(0f)
    val maxY = ((effectiveContentH * scale - viewportHeight) / 2f).coerceAtLeast(0f)
    return maxX to maxY
  }

  fun clampPan(
    panX: Float,
    panY: Float,
    zoom: Float,
    viewportWidth: Float,
    viewportHeight: Float,
    contentWidth: Float = viewportWidth,
    contentHeight: Float = viewportHeight,
  ): Pair<Float, Float> {
    val (maxX, maxY) = maxPanOffsets(zoom, viewportWidth, viewportHeight, contentWidth, contentHeight)
    return panX.coerceIn(-maxX, maxX) to panY.coerceIn(-maxY, maxY)
  }

  /**
   * Advances a 2-finger pinch/pan gesture by one pointer frame.
   *
   * Anchors the scale change at the current pinch midpoint `(midX, midY)` so pinching toward any
   * corner of the video keeps that corner stationary under the user's fingers, then applies the
   * 2-finger pan delta `(midX - prevMidX, midY - prevMidY)` and clamps within rendered video bounds.
   */
  fun stepPinchAndPan(
    currentZoom: Float,
    currentPanX: Float,
    currentPanY: Float,
    prevDist: Float,
    dist: Float,
    prevMidX: Float,
    prevMidY: Float,
    midX: Float,
    midY: Float,
    viewportWidth: Float,
    viewportHeight: Float,
    allowZoom: Boolean,
    allowPan: Boolean,
    contentWidth: Float = viewportWidth,
    contentHeight: Float = viewportHeight,
  ): Transform {
    var nextZoom = currentZoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
    var nextPanX = currentPanX
    var nextPanY = currentPanY

    if (allowZoom && prevDist > 0f && dist > 0f) {
      val zoomRatio = dist / prevDist
      if (zoomRatio.isFinite() && zoomRatio > 0f) {
        val zoomDelta = ln(zoomRatio.toDouble()).toFloat() * ZOOM_GESTURE_SENSITIVITY
        val updatedZoom = (nextZoom + zoomDelta).coerceIn(MIN_ZOOM, MAX_ZOOM)
        val previousScale = 2f.pow(nextZoom)
        val nextScale = 2f.pow(updatedZoom)
        if (allowPan && previousScale > 0f && nextScale > 0f && viewportWidth > 0f && viewportHeight > 0f) {
          val scaleRatio = nextScale / previousScale
          val focalOffsetX = midX - viewportWidth / 2f
          val focalOffsetY = midY - viewportHeight / 2f
          nextPanX += (1f - scaleRatio) * (focalOffsetX - nextPanX)
          nextPanY += (1f - scaleRatio) * (focalOffsetY - nextPanY)
        }
        nextZoom = updatedZoom
      }
    }

    if (allowPan) {
      nextPanX += (midX - prevMidX)
      nextPanY += (midY - prevMidY)
    }

    val (clampedX, clampedY) =
      if (allowPan) {
        clampPan(nextPanX, nextPanY, nextZoom, viewportWidth, viewportHeight, contentWidth, contentHeight)
      } else {
        0f to 0f
      }
    return Transform(zoom = nextZoom, panX = clampedX, panY = clampedY)
  }

  /**
   * Converts a screen-pixel pan offset into MPV's `video-pan-x` / `video-pan-y` property unit.
   *
   * MPV defines `video-pan-x` and `video-pan-y` as fractions of the *scaled* video dimensions
   * (`viewportPx * 2^zoom`), not the unscaled viewport size. Dividing by the scaled dimension
   * keeps 2-finger pan and corner zoom 1:1 with finger movement at every zoom level.
   */
  fun screenPanToMpvNormalized(
    panPx: Float,
    zoom: Float,
    viewportPx: Float,
  ): Double {
    if (!panPx.isFinite() || !viewportPx.isFinite() || viewportPx <= 0f) return 0.0
    val scale = 2.0.pow(zoom.coerceIn(MIN_ZOOM, MAX_ZOOM).toDouble())
    val scaledExtent = viewportPx.toDouble() * scale
    if (scaledExtent <= 0.0 || !scaledExtent.isFinite()) return 0.0
    return (panPx.toDouble() / scaledExtent).coerceIn(-3.0, 3.0)
  }
}
