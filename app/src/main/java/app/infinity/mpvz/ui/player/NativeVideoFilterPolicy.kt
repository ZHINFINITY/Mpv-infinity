/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import androidx.media3.common.Effect
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.RgbAdjustment
import app.infinity.mpvz.preferences.DecoderPreferences
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * Snapshot of the 6 video color/detail filter controls shared between MPV properties and
 * Native (Media3) video effects.
 */
data class NativeVideoFilterConfig(
  val brightness: Int = 0,
  val saturation: Int = 0,
  val contrast: Int = 0,
  val gamma: Int = 0,
  val hue: Int = 0,
  val sharpness: Int = 0,
) {
  fun isIdentity(): Boolean =
    brightness == 0 &&
      saturation == 0 &&
      contrast == 0 &&
      gamma == 0 &&
      hue == 0 &&
      sharpness == 0

  companion object {
    val NONE = NativeVideoFilterConfig()

    fun fromPreset(preset: FilterPreset): NativeVideoFilterConfig =
      NativeVideoFilterConfig(
        brightness = preset.brightness,
        saturation = preset.saturation,
        contrast = preset.contrast,
        gamma = preset.gamma,
        hue = preset.hue,
        sharpness = preset.sharpness,
      )

    fun fromPreferences(preferences: DecoderPreferences): NativeVideoFilterConfig =
      NativeVideoFilterConfig(
        brightness = preferences.brightnessFilter.get(),
        saturation = preferences.saturationFilter.get(),
        contrast = preferences.contrastFilter.get(),
        gamma = preferences.gammaFilter.get(),
        hue = preferences.hueFilter.get(),
        sharpness = preferences.sharpnessFilter.get(),
      )
  }
}

/**
 * Translates [NativeVideoFilterConfig] presets and manual adjustments into Media3 GPU [Effect]
 * chains (for standard ExoPlayer playback) or a 4x5 Android color matrix (for API 31+ RenderEffect
 * fallback when Media3 Flow owns the video sink).
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object NativeVideoFilterPolicy {
  /**
   * Decides whether ExoPlayer's `setVideoEffects(...)` should be invoked for the current playback
   * state.
   *
   * Media3 requires `setVideoEffects(...)` to be called before `prepare()` (while the player is in
   * `STATE_IDLE`) to initialize its OpenGL `PlaybackVideoGraphWrapper` video sink — and calling it
   * even with `emptyList()` activates that GL sink, breaking direct hardware `SurfaceView`
   * HDR10/HLG/Dolby Vision passthrough. Only invoke `setVideoEffects` when:
   * - Media3 Flow does not own the sink, AND
   * - on unknown/HDR streams, only if the effects pipeline was already initialized and must be
   *   cleared to `emptyList()`, OR
   * - on confirmed SDR streams, only if the effects pipeline is already initialized or the player
   *   is still in `STATE_IDLE` (otherwise callers must keep the API 31+ `RenderEffect` fallback).
   */
  fun shouldInvokeMedia3SetVideoEffects(
    config: NativeVideoFilterConfig,
    hasFlowSink: Boolean,
    requiresHdrPassthrough: Boolean,
    effectsPipelineInitialized: Boolean,
    playerIsIdle: Boolean,
  ): Boolean {
    if (hasFlowSink) return false
    if (requiresHdrPassthrough) return effectsPipelineInitialized
    if (config.isIdentity()) return effectsPipelineInitialized
    return effectsPipelineInitialized || playerIsIdle
  }

  /**
   * Returns true when a confirmed SDR stream on a non-Flow engine needs a one-shot
   * `stop() -> setVideoEffects() -> prepare()` cycle to initialize Media3's GL effects pipeline
   * without ever touching it on unknown or HDR streams. Because PlayerView uses a separately
   * composed SurfaceView, a View-level RenderEffect does not filter decoded video buffers on any
   * API level, so confirmed SDR filters use Media3's effect graph across all supported Android
   * versions.
   */
  fun shouldReinitializeForSdrEffects(
    config: NativeVideoFilterConfig,
    hasFlowSink: Boolean,
    requiresHdrPassthrough: Boolean,
    effectsPipelineInitialized: Boolean,
    playerIsIdle: Boolean,
  ): Boolean =
    !hasFlowSink &&
      !requiresHdrPassthrough &&
      !config.isIdentity() &&
      !effectsPipelineInitialized &&
      !playerIsIdle

  /**
   * Verifies that a format-driven or user-driven SDR effects restart targets the exact active
   * playback item. When triggered from `onVideoInputFormatChanged` ([requireEventToken] = true),
   * the callback's [eventToken] must be present, current, and identical to [currentItemToken] so
   * a stale callback from an earlier item cannot restart a newly loaded item.
   */
  internal fun canRestartForFormatCallback(
    eventToken: NativePlaybackErrorToken?,
    currentItemToken: NativePlaybackErrorToken?,
    requireEventToken: Boolean,
    isCurrentToken: (NativePlaybackErrorToken) -> Boolean,
  ): Boolean {
    if (currentItemToken == null || !isCurrentToken(currentItemToken)) return false
    if (requireEventToken && eventToken == null) return false
    if (eventToken != null && eventToken != currentItemToken) return false
    return true
  }

  /**
   * Allows at most one SDR effects reinitialization attempt per distinct media item identity
   * (such as its URI) so a failed initialization on one item cannot permanently consume the
   * restart allowance for later items played in the same engine instance.
   */
  fun canAttemptSdrEffectsInit(
    attempted: Boolean,
    attemptedItemKey: String?,
    currentItemKey: String?,
  ): Boolean {
    if (currentItemKey.isNullOrBlank()) return false
    if (!attempted) return true
    return attemptedItemKey != currentItemKey
  }

  /**
   * Builds the ordered list of Media3 [Effect]s for [config]. Returns an empty list for the
   * identity configuration so ExoPlayer bypasses the GL effect graph with zero overhead.
   */
  fun buildMedia3Effects(config: NativeVideoFilterConfig): List<Effect> {
    if (config.isIdentity()) return emptyList()

    val effects = mutableListOf<Effect>()

    val normalizedBrightness = (config.brightness / 100f).coerceIn(-1f, 1f)
    if (normalizedBrightness != 0f) {
      effects += Brightness(normalizedBrightness)
    }

    val effectiveContrast = (config.contrast / 100f).coerceIn(-1f, 1f)
    if (effectiveContrast != 0f) {
      effects += Contrast(effectiveContrast)
    }

    val hueDegrees = (config.hue * 1.8f).coerceIn(-180f, 180f)
    val saturationDelta = config.saturation.toFloat().coerceIn(-100f, 100f)
    if (hueDegrees != 0f || saturationDelta != 0f) {
      effects +=
        HslAdjustment.Builder()
          .adjustHue(hueDegrees)
          .adjustSaturation(saturationDelta)
          .build()
    }

    if (config.gamma != 0) {
      val gammaGain = 2.0.pow((config.gamma.coerceIn(-100, 100) / 100.0) * 0.5).toFloat().coerceIn(0.5f, 2.0f)
      effects +=
        RgbAdjustment.Builder()
          .setRedScale(gammaGain)
          .setGreenScale(gammaGain)
          .setBlueScale(gammaGain)
          .build()
    }

    return effects
  }

  /**
   * Builds a 20-element Android ColorMatrix float array (4x5 row-major) approximating [config].
   * Used as a fallback on API 31+ (`RenderEffect.createColorFilterEffect`) when Media3 Flow
   * interpolation owns the video sink and disallows ExoPlayer's `setVideoEffects`.
   */
  fun buildColorMatrixValues(config: NativeVideoFilterConfig): FloatArray {
    if (config.isIdentity()) return identityMatrix()

    var matrix = identityMatrix()

    // 1. Hue rotation (approximated in RGB luminance-preserving plane)
    if (config.hue != 0) {
      val rad = Math.toRadians((config.hue * 1.8).coerceIn(-180.0, 180.0))
      val cosVal = cos(rad).toFloat()
      val sinVal = sin(rad).toFloat()
      val lumR = 0.213f
      val lumG = 0.715f
      val lumB = 0.072f
      val hueMat =
        floatArrayOf(
          lumR + cosVal * (1f - lumR) + sinVal * (-lumR),
          lumG + cosVal * (-lumG) + sinVal * (-lumG),
          lumB + cosVal * (-lumB) + sinVal * (1f - lumB),
          0f,
          0f,
          lumR + cosVal * (-lumR) + sinVal * 0.143f,
          lumG + cosVal * (1f - lumG) + sinVal * 0.140f,
          lumB + cosVal * (-lumB) + sinVal * (-0.283f),
          0f,
          0f,
          lumR + cosVal * (-lumR) + sinVal * (-(1f - lumR)),
          lumG + cosVal * (-lumG) + sinVal * lumG,
          lumB + cosVal * (1f - lumB) + sinVal * lumB,
          0f,
          0f,
          0f,
          0f,
          0f,
          1f,
          0f,
        )
      matrix = multiply(hueMat, matrix)
    }

    // 2. Saturation
    if (config.saturation != 0) {
      val sat = (1f + config.saturation / 100f).coerceIn(0f, 2f)
      val invSat = 1f - sat
      val r = 0.2126f * invSat
      val g = 0.7152f * invSat
      val b = 0.0722f * invSat
      val satMat =
        floatArrayOf(
          r + sat, g, b, 0f, 0f,
          r, g + sat, b, 0f, 0f,
          r, g, b + sat, 0f, 0f,
          0f, 0f, 0f, 1f, 0f,
        )
      matrix = multiply(satMat, matrix)
    }

    // 3. Contrast + gamma gain + brightness offset (Android ColorMatrix uses 0..255 channel range)
    val contrastFactor = (1f + (config.contrast / 100f)).coerceIn(0f, 2f)
    val gammaGain = 2.0.pow((config.gamma.coerceIn(-100, 100) / 100.0) * 0.5).toFloat().coerceIn(0.5f, 2.0f)
    val scale = contrastFactor * gammaGain
    val brightnessOffset = (config.brightness.coerceIn(-100, 100) / 100f) * 255f
    val translate = ((1f - contrastFactor) * 127.5f) + (contrastFactor * brightnessOffset)
    val bcMat =
      floatArrayOf(
        scale, 0f, 0f, 0f, translate,
        0f, scale, 0f, 0f, translate,
        0f, 0f, scale, 0f, translate,
        0f, 0f, 0f, 1f, 0f,
      )
    return multiply(bcMat, matrix)
  }

  private fun identityMatrix(): FloatArray =
    floatArrayOf(
      1f, 0f, 0f, 0f, 0f,
      0f, 1f, 0f, 0f, 0f,
      0f, 0f, 1f, 0f, 0f,
      0f, 0f, 0f, 1f, 0f,
    )

  private fun multiply(a: FloatArray, b: FloatArray): FloatArray {
    val out = FloatArray(20)
    for (row in 0 until 4) {
      val r = row * 5
      for (col in 0 until 4) {
        out[r + col] =
          a[r + 0] * b[0 + col] +
            a[r + 1] * b[5 + col] +
            a[r + 2] * b[10 + col] +
            a[r + 3] * b[15 + col]
      }
      out[r + 4] =
        a[r + 0] * b[4] +
          a[r + 1] * b[9] +
          a[r + 2] * b[14] +
          a[r + 3] * b[19] +
          a[r + 4]
    }
    return out
  }
}
