package app.infinity.mpvz.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import kotlin.math.roundToInt

/**
 * Pure optical policy for the lightweight "Frosted (Fast)" glass mode.
 *
 * Inspired by single-pass downscaled backdrop glass:
 * - Captures shared browser/popup scenes at [DownscaleFactor] (0.5x) and blurs the producer once
 *   on API 31+ (`RenderEffect.createBlurEffect`), cutting blur fill-rate by ~75% and avoiding
 *   per-pane `GraphicsLayer` recording or AGSL refraction shaders.
 * - Uses a balanced neutral scrim (dark charcoal in dark mode, clean frosted white in light mode)
 *   without milky vertical body gradients.
 * - Draws a single directional specular hairline rim instead of stacked strokes + inner halos.
 */
object CleanFrostedGlassPolicy {
  /** Shared producer downscale factor (0.5x width and height = 0.25x pixel area). */
  const val DownscaleFactor: Float = 0.5f

  /** Base blur radius in dp on the 0.5x downscaled layer (~22 dp visual equivalent at 1x). */
  const val BaseBlurDp: Float = 11f
  const val MinBlurDp: Float = 4f
  const val MaxBlurDp: Float = 18f

  /** Crisp Telegram-style single hairline border width in dp. */
  const val DefaultHairlineWidthDp: Float = 0.85f

  /** Neutral dark charcoal base tint for dark/AMOLED themes. */
  val DarkScrimBase: Color = Color(0xFF141418)

  /** Neutral frosted white base tint for light themes. */
  val LightScrimBase: Color = Color(0xFFF6F7FA)

  /**
   * Computes the half-resolution capture size for a shared frosted producer layer.
   * Returns 0 when [px] is non-positive; otherwise clamps to at least 1 px.
   */
  fun scaledCaptureDimension(px: Int): Int {
    if (px <= 0) return 0
    return (px * DownscaleFactor).roundToInt().coerceAtLeast(1)
  }

  /**
   * Blur radius in dp applied once to the downscaled shared producer on API 31+.
   * Returns 0f when frost strength is 0 or non-finite.
   */
  fun sharedBlurDp(frostStrength: Float): Float {
    if (!frostStrength.isFinite() || frostStrength <= 0f) return 0f
    val bounded = GlassCustomizationPolicy.strength(frostStrength)
    return (BaseBlurDp * bounded).coerceIn(MinBlurDp, MaxBlurDp)
  }

  /**
   * Resolves the neutral scrim colour. Selected pills borrow a subtle touch of [accentTint]
   * so active tabs keep theme identity without turning muddy or washed out.
   */
  fun scrimColor(darkTheme: Boolean, selected: Boolean, accentTint: Color): Color {
    val base = if (darkTheme) DarkScrimBase else LightScrimBase
    if (!selected) return base
    val mix = if (darkTheme) 0.14f else 0.12f
    return lerp(base, accentTint.copy(alpha = 1f), mix)
  }

  /**
   * Resolves the scrim opacity for dark/light themes, live blurred scenes vs. API 26-30 /
   * thermal fallbacks, and Clear vs. Regular (text-heavy popup/sheet) roles.
   */
  fun scrimAlpha(
    darkTheme: Boolean,
    selected: Boolean,
    hasScene: Boolean,
    regular: Boolean,
    opacity: Float,
  ): Float {
    val opScale = (GlassSurfacePolicy.opacity(opacity) / 0.88f).coerceIn(0.82f, 1.14f)
    if (!hasScene) {
      val fallback = when {
        darkTheme && regular -> 0.90f
        darkTheme -> 0.84f
        regular -> 0.92f
        else -> 0.88f
      }
      return (fallback * opScale).coerceIn(0.76f, 0.96f)
    }
    val base = when {
      darkTheme && regular -> 0.62f
      darkTheme && selected -> 0.58f
      darkTheme -> 0.52f
      regular -> 0.78f
      selected -> 0.74f
      else -> 0.70f
    }
    val minAlpha = if (darkTheme) 0.42f else 0.58f
    val maxAlpha = if (darkTheme) 0.80f else 0.88f
    return (base * opScale).coerceIn(minAlpha, maxAlpha)
  }

  /** Top-left specular alpha for the single directional hairline rim. */
  fun rimTopAlpha(
    darkTheme: Boolean,
    selected: Boolean,
    highlight: Float,
    rimStrength: Float,
  ): Float {
    val s = GlassRimLightPolicy.strength(rimStrength)
    if (s <= 0f) return 0f
    val h = GlassSurfacePolicy.highlight(highlight)
    val hFactor = 0.70f + 0.30f * (h / 0.18f).coerceIn(0f, 2f)
    val base = when {
      darkTheme && selected -> 0.30f
      darkTheme -> 0.22f
      selected -> 0.62f
      else -> 0.52f
    }
    return (base * hFactor * s).coerceIn(0f, 0.85f)
  }

  /** Subtle bottom-right alpha for the single directional hairline rim. */
  fun rimBottomAlpha(darkTheme: Boolean, rimStrength: Float): Float {
    val s = GlassRimLightPolicy.strength(rimStrength)
    if (s <= 0f) return 0f
    val base = if (darkTheme) 0.08f else 0.12f
    return (base * s).coerceIn(0f, 0.28f)
  }

  /** Resolved hairline stroke width in dp, bounded to stay crisp without looking thick. */
  fun rimWidthDp(requestedWidthDp: Float): Float {
    if (!requestedWidthDp.isFinite()) return DefaultHairlineWidthDp
    // Map the user's rimWidth slider (0.5..3.0, default 1.2) gently into a crisp hairline range.
    return (requestedWidthDp * (DefaultHairlineWidthDp / GlassRimLightPolicy.DefaultWidthDp))
      .coerceIn(0.5f, 1.5f)
  }
}
