/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.theme

import app.infinity.mpvz.preferences.AppearancePreferences
import kotlin.math.min

/**
 * Clean-room Snell's law circular-bevel optical profile for "Better Liquid Glass":
 * - Physical crown-glass refractive index (IOR 1.5, eta = 1 / 1.5)
 * - Circular-arc edge bevel thickness of 11 dp, dynamically clamped to min(width, height) / 5
 * - Refraction displacement intensity of 0.75 with zero chromatic (rainbow) dispersion
 * - 0.85 surface tint opacity and 0.5 dp hairline rim stroke
 *
 * Disabled by default so all existing Mpv-infinity glass defaults and contract tests remain
 * unchanged until the user enables Better Liquid Glass in Settings -> Appearance -> Liquid glass.
 */
internal object BetterGlassProfile {
  /** Crown-glass refractive index used in Snell's law (air -> glass). */
  const val REFRACTIVE_INDEX: Float = 1.5f

  /** Default displacement intensity matching crisp edge refraction without heavy distortion. */
  const val REFRACTION_INTENSITY: Float = 0.75f

  /** Edge lens bevel thickness in dp before the min-dimension 1/5 clamp. */
  const val THICKNESS_DP: Float = 11f

  /** Maximum bevel thickness as a fraction of the pane's shorter side (minDim / 5). */
  const val THICKNESS_MAX_RATIO: Float = 0.2f

  /** Calibrated translucent surface tint alpha. */
  const val TINT_ALPHA: Float = 0.85f

  /** Calibrated hairline rim stroke width in dp (0.5 dp floor of GlassRimLightPolicy). */
  const val RIM_WIDTH_DP: Float = 0.5f

  /** Calibrated subtle hairline rim strength. */
  const val RIM_STRENGTH: Float = 0.45f

  /** Calibrated low specular body highlight so glass reads crisp rather than milky. */
  const val HIGHLIGHT_STRENGTH: Float = 0.08f

  /** Base depth multiplier for player glass. */
  const val DEPTH_STRENGTH: Float = 1.0f

  /** Maps the 24 dp lens height down to ~11 dp (11 / 24 = 0.4583). */
  const val LENS_DEPTH_SCALE: Float = 0.46f

  /** Single-sample optical refraction with no chromatic rainbow fringe. */
  const val COLOUR_EDGE: Boolean = false

  /** Runtime flag toggled by the app theme / live preview; defaults to false. */
  @Volatile
  var active: Boolean = false
    private set

  /** Last known display density used by API 33+ shaders to convert 11 dp to pixels. */
  @Volatile
  var density: Float = 1f
    private set

  fun updateRuntime(active: Boolean, density: Float) {
    this.active = active
    this.density = if (density.isFinite() && density > 0f) density else 1f
  }

  /**
   * Computes the circular-bevel lens thickness in pixels:
   * `min(11 dp, min(paneWidth, paneHeight) / 5)` with a safe floor of `1 px`.
   */
  fun thicknessPx(paneWidth: Float, paneHeight: Float, density: Float): Float {
    val safeDensity = if (density.isFinite() && density > 0f) density else 1f
    val basePx = THICKNESS_DP * safeDensity
    if (!paneWidth.isFinite() || !paneHeight.isFinite() || paneWidth <= 0f || paneHeight <= 0f) {
      return 1f
    }
    val maxAllowed = min(paneWidth, paneHeight) * THICKNESS_MAX_RATIO
    return min(basePx, maxAllowed).coerceAtLeast(1f)
  }

  /**
   * Converts the player pane's refraction strength (in pixels, 0 when disabled) into a bounded
   * Snell displacement intensity centered at [REFRACTION_INTENSITY] (0.75).
   */
  fun playerIntensity(strengthPx: Float, density: Float): Float {
    if (!strengthPx.isFinite() || strengthPx <= 0f) return 0f
    val safeDensity = if (density.isFinite() && density > 0f) density else 1f
    val referencePx = 4f * safeDensity
    val ratio = (strengthPx / referencePx).coerceIn(0f, 2f)
    return (REFRACTION_INTENSITY * ratio).coerceIn(0f, 1.5f)
  }

  /**
   * Converts the browser pane's bend parameter (in pixels) and touch motion into a bounded
   * Snell displacement intensity centered at [REFRACTION_INTENSITY] (0.75).
   */
  fun browserIntensity(bendPx: Float, density: Float, motion: Float): Float {
    if (!bendPx.isFinite() || bendPx <= 0f) return 0f
    val safeDensity = if (density.isFinite() && density > 0f) density else 1f
    val referencePx = 5f * safeDensity
    val safeMotion = if (motion.isFinite()) motion.coerceIn(0f, 1f) else 0f
    val ratio = (bendPx / referencePx).coerceIn(0f, 2f)
    return (REFRACTION_INTENSITY * ratio * (1f + 0.15f * safeMotion)).coerceIn(0f, 1.5f)
  }

  /** Applies the full Better Liquid Glass preset to [AppearancePreferences] in one tap. */
  fun applyPreset(preferences: AppearancePreferences) {
    preferences.liquidGlassSurfaces.set(true)
    preferences.betterLiquidGlass.set(true)
    preferences.glassSurfaceOpacity.set(TINT_ALPHA)
    preferences.glassSurfaceHighlight.set(HIGHLIGHT_STRENGTH)
    // The Better Glass shaders already apply REFRACTION_INTENSITY as their baseline, so the
    // user multiplier starts at 1 to keep the preset at 0.75 instead of squaring it.
    preferences.glassRefractionStrength.set(1f)
    preferences.lensRefraction.set(REFRACTION_INTENSITY)
    preferences.glassDepthStrength.set(DEPTH_STRENGTH)
    preferences.lensDepth.set(LENS_DEPTH_SCALE)
    preferences.glassRimWidth.set(RIM_WIDTH_DP)
    preferences.glassRimStrength.set(RIM_STRENGTH)
    preferences.colourEdge.set(COLOUR_EDGE)
  }

  /**
   * Clean-room AGSL shader implementing Snell's law circular-bevel edge refraction for sampled
   * player video backdrops. Samples a single bilinear-filtered RGB tap with zero chromatic split.
   */
  internal const val PLAYER_SNELL_SHADER: String = """
uniform shader scene;
uniform float2 pane;
uniform float2 origin;
uniform float2 sceneOrigin;
uniform float2 sceneSize;
uniform float2 imageSize;
uniform float radius;
uniform float thickness;
uniform float ior;
uniform float intensity;

float roundedBoxSdf(float2 pos, float2 halfSize, float r) {
  float2 q = abs(pos) - (halfSize - float2(r));
  return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
}

float3 snellRefract(float3 incident, float3 normal, float eta) {
  float cosI = dot(normal, incident);
  float k = 1.0 - eta * eta * (1.0 - cosI * cosI);
  if (k < 0.0) {
    return incident - 2.0 * cosI * normal;
  }
  return eta * incident - (eta * cosI + sqrt(k)) * normal;
}

half4 sampleAt(float2 windowPosition) {
  float2 uv = clamp((windowPosition - sceneOrigin) / max(sceneSize, float2(1.0)), float2(0.0), float2(1.0));
  return scene.eval(clamp(uv * imageSize, float2(0.5), max(imageSize - float2(0.5), float2(0.5))));
}

half4 main(float2 p) {
  float2 halfSize = pane * 0.5;
  float safeRadius = clamp(radius, 0.0, min(halfSize.x, halfSize.y));
  float2 local = p - halfSize;
  float sdRaw = roundedBoxSdf(local, halfSize, safeRadius);
  float sd = min(sdRaw, 0.0);
  float t = max(thickness, 1.0);

  if (intensity <= 0.0001 || sd <= -t) {
    return sampleAt(origin + p);
  }

  float2 grad = float2(
    roundedBoxSdf(local + float2(1.0, 0.0), halfSize, safeRadius) - sdRaw,
    roundedBoxSdf(local + float2(0.0, 1.0), halfSize, safeRadius) - sdRaw
  );
  float gradLen = length(grad);
  float2 edgeDir = (gradLen > 0.0001) ? (grad / gradLen) : float2(0.0);

  float nCos = clamp((t + sd) / t, 0.0, 1.0);
  float nSin = sqrt(max(1.0 - nCos * nCos, 0.0));
  float3 surfaceNormal = normalize(float3(edgeDir * nCos, max(nSin, 0.001)));

  float3 ray = snellRefract(float3(0.0, 0.0, -1.0), surfaceNormal, 1.0 / max(ior, 1.0));
  float domeHeight = sqrt(max(sd * (-2.0 * t - sd), 0.0));
  float pathLen = (domeHeight + 8.0 * t) / max(-ray.z, 0.05);
  float2 displaced = clamp(p + ray.xy * pathLen * intensity, float2(0.5), max(pane - float2(0.5), float2(0.5)));
  return sampleAt(origin + displaced);
}
"""

  /**
   * Clean-room AGSL RenderEffect shader implementing Snell's law circular-bevel edge refraction
   * for browser cards, popups, and navigation pills.
   */
  internal const val BROWSER_SNELL_SHADER: String = """
uniform shader scene;
uniform float2 pane;
uniform float radius;
uniform float thickness;
uniform float ior;
uniform float intensity;

float roundedBoxSdf(float2 pos, float2 halfSize, float r) {
  float2 q = abs(pos) - (halfSize - float2(r));
  return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
}

float3 snellRefract(float3 incident, float3 normal, float eta) {
  float cosI = dot(normal, incident);
  float k = 1.0 - eta * eta * (1.0 - cosI * cosI);
  if (k < 0.0) {
    return incident - 2.0 * cosI * normal;
  }
  return eta * incident - (eta * cosI + sqrt(k)) * normal;
}

half4 main(float2 p) {
  float2 halfSize = pane * 0.5;
  float safeRadius = clamp(radius, 0.0, min(halfSize.x, halfSize.y));
  float2 local = p - halfSize;
  float sdRaw = roundedBoxSdf(local, halfSize, safeRadius);
  float sd = min(sdRaw, 0.0);
  float t = max(thickness, 1.0);

  if (intensity <= 0.0001 || sd <= -t) {
    return scene.eval(clamp(p, float2(0.5), max(pane - float2(0.5), float2(0.5))));
  }

  float2 grad = float2(
    roundedBoxSdf(local + float2(1.0, 0.0), halfSize, safeRadius) - sdRaw,
    roundedBoxSdf(local + float2(0.0, 1.0), halfSize, safeRadius) - sdRaw
  );
  float gradLen = length(grad);
  float2 edgeDir = (gradLen > 0.0001) ? (grad / gradLen) : float2(0.0);

  float nCos = clamp((t + sd) / t, 0.0, 1.0);
  float nSin = sqrt(max(1.0 - nCos * nCos, 0.0));
  float3 surfaceNormal = normalize(float3(edgeDir * nCos, max(nSin, 0.001)));

  float3 ray = snellRefract(float3(0.0, 0.0, -1.0), surfaceNormal, 1.0 / max(ior, 1.0));
  float domeHeight = sqrt(max(sd * (-2.0 * t - sd), 0.0));
  float pathLen = (domeHeight + 8.0 * t) / max(-ray.z, 0.05);
  float2 displaced = clamp(p + ray.xy * pathLen * intensity, float2(0.5), max(pane - float2(0.5), float2(0.5)));
  return scene.eval(displaced);
}
"""
}
