/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure policy keeping Ambient mode (both MPV Glow shader and YouTube/Native frame-captured
 * backdrop) active and visually consistent regardless of the selected [VideoAspect] or custom
 * aspect ratio.
 */
object AmbientAspectPolicy {
  /** Subtle inset applied when the video fills the entire screen (Crop/Stretch/screen-matched) so the ambient halo remains visible. */
  const val FULLSCREEN_AMBIENT_INSET_SCALE = 0.94

  /** Matching outer glow scale for MPV's Glow shader when target display aspect matches the screen aspect. */
  const val FULLSCREEN_SHADER_HALO_SCALE = 1.06

  private const val ASPECT_MATCH_EPSILON = 0.02

  data class AmbientShaderScale(
    val scaleX: Double,
    val scaleY: Double,
  )

  data class AmbientBounds(
    val width: Int,
    val height: Int,
  )

  /**
   * Resolves the effective display aspect ratio for Ambient framing from the user's current
   * [videoAspect] and [customAspectRatio] selection.
   */
  fun resolveDisplayAspect(
    sourceAspect: Double?,
    videoAspect: VideoAspect,
    customAspectRatio: Double,
    containerAspect: Double,
  ): Double? {
    if (customAspectRatio.isFinite() && customAspectRatio > 0.0) {
      return customAspectRatio
    }
    return when (videoAspect) {
      VideoAspect.Fit -> sourceAspect?.takeIf { it.isFinite() && it > 0.0 }
      VideoAspect.Crop,
      VideoAspect.Stretch,
      -> containerAspect.takeIf { it.isFinite() && it > 0.0 }
    }
  }

  /**
   * Computes `(scaleX, scaleY)` for MPV's Glow shader across every aspect mode.
   *
   * When [videoAspect] is [VideoAspect.Crop], [VideoAspect.Stretch], or matches the screen aspect
   * ratio, returns a subtle outer halo scale (`1.06`) instead of collapsing to `(1.0, 1.0)` so
   * Ambient Glow remains visibly active regardless of aspect ratio.
   */
  fun computeShaderScale(
    screenAspect: Double,
    sourceAspect: Double?,
    videoAspect: VideoAspect,
    customAspectRatio: Double,
  ): AmbientShaderScale? {
    if (!screenAspect.isFinite() || screenAspect <= 0.0) return null
    val targetAr =
      resolveDisplayAspect(
        sourceAspect = sourceAspect,
        videoAspect = videoAspect,
        customAspectRatio = customAspectRatio,
        containerAspect = screenAspect,
      ) ?: return null

    val rawScaleX = if (screenAspect > targetAr) screenAspect / targetAr else 1.0
    val rawScaleY = if (targetAr > screenAspect) targetAr / screenAspect else 1.0

    val fillsScreen =
      abs(rawScaleX - 1.0) < ASPECT_MATCH_EPSILON && abs(rawScaleY - 1.0) < ASPECT_MATCH_EPSILON
    return if (fillsScreen) {
      AmbientShaderScale(
        scaleX = FULLSCREEN_SHADER_HALO_SCALE,
        scaleY = FULLSCREEN_SHADER_HALO_SCALE,
      )
    } else {
      AmbientShaderScale(scaleX = rawScaleX, scaleY = rawScaleY)
    }
  }

  /**
   * Computes the video surface bounds for YouTube / Native frame-captured Ambient mode.
   *
   * Respects [customAspectRatio] and [videoAspect], and applies a subtle inset when the video
   * would otherwise cover 100% of the container so the ambient backdrop stays visible instead of
   * disappearing on Crop/Stretch or screen-matched aspect ratios.
   */
  fun computeAmbientBounds(
    containerWidth: Int,
    containerHeight: Int,
    sourceAspect: Double?,
    videoAspect: VideoAspect,
    customAspectRatio: Double,
  ): AmbientBounds? {
    if (containerWidth <= 0 || containerHeight <= 0) return null
    val containerAspect = containerWidth.toDouble() / containerHeight.toDouble()
    val targetAspect =
      resolveDisplayAspect(
        sourceAspect = sourceAspect,
        videoAspect = videoAspect,
        customAspectRatio = customAspectRatio,
        containerAspect = containerAspect,
      ) ?: return null

    var videoWidth: Double
    var videoHeight: Double
    if (containerAspect > targetAspect) {
      videoHeight = containerHeight.toDouble()
      videoWidth = videoHeight * targetAspect
    } else {
      videoWidth = containerWidth.toDouble()
      videoHeight = videoWidth / targetAspect
    }

    val coversContainer =
      (videoWidth / containerWidth.toDouble()) >= (1.0 - ASPECT_MATCH_EPSILON) &&
        (videoHeight / containerHeight.toDouble()) >= (1.0 - ASPECT_MATCH_EPSILON)
    if (coversContainer) {
      videoWidth *= FULLSCREEN_AMBIENT_INSET_SCALE
      videoHeight *= FULLSCREEN_AMBIENT_INSET_SCALE
    }

    return AmbientBounds(
      width = videoWidth.roundToInt().coerceIn(1, containerWidth),
      height = videoHeight.roundToInt().coerceIn(1, containerHeight),
    )
  }
}
