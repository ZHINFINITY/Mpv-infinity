package app.infinity.mpvz.ui.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure optical policy for the lightweight "Frosted (Fast)" Telegram-style glass mode.
 *
 * - Captures shared browser/popup scenes at [DownscaleFactor] (0.25x) and blurs the producer once
 *   on API 31+ (`RenderEffect.createBlurEffect`), cutting blur fill-rate by ~94% and avoiding
 *   per-pane `GraphicsLayer` recording or AGSL refraction shaders.
 * - Uses a calibrated obsidian dark scrim (`0.44f`) in dark mode and pure satin-porcelain white
 *   (`0.78f`) in light mode without milky vertical body gradients or neon bleed.
 * - Draws a crisp directional specular hairline rim (`0.75.dp`) plus a subtle dark outer stroke
 *   in light mode so white glass stays defined even over pure-white backgrounds.
 */
object CleanFrostedGlassPolicy {
  /** Shared producer downscale factor (0.25x width and height = 6.25% pixel area, ~94% fill-rate cut). */
  const val DownscaleFactor: Float = 0.25f

  /** Base blur radius in dp on the 0.25x downscaled layer (~20 dp visual equivalent at 1x). */
  const val BaseBlurDp: Float = 5f
  const val MinBlurDp: Float = 2f
  const val MaxBlurDp: Float = 9f

  /** Crisp Telegram-style single hairline border width in dp. */
  const val DefaultHairlineWidthDp: Float = 0.75f

  /** Top and bottom progressive screen-edge fade heights in dp. */
  const val EdgeFadeTopDp: Float = 56f
  const val EdgeFadeBottomDp: Float = 72f

  /** Obsidian dark charcoal base tint for dark/AMOLED themes. */
  val DarkScrimBase: Color = Color(0xFF121318)

  /** Clean satin-porcelain white base tint for light themes. */
  val LightScrimBase: Color = Color(0xFFFFFFFF)

  /** Subtle outer hairline for light mode so white glass stays crisp on white surfaces. */
  val LightOuterStroke: Color = Color(0xFF0F172A).copy(alpha = 0.08f)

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
   * Blur radius in dp applied once to a downscaled fast popup producer on API 31+.
   * Preserves [GlassSurfacePolicy.browserPopupFrostDp]'s 14 dp 1x floor even when frost strength
   * is 0 so sharp route content never leaks behind translucent popup text.
   */
  fun sharedPopupBlurDp(frostStrength: Float): Float {
    val safeFrost = if (frostStrength.isFinite()) frostStrength else 0f
    val floorDownscaled = GlassSurfacePolicy.browserPopupFrostDp(safeFrost) * DownscaleFactor
    return maxOf(sharedBlurDp(safeFrost), floorDownscaled).coerceIn(MinBlurDp, MaxBlurDp)
  }

  /**
   * Resolves the neutral scrim colour. Selected pills borrow a subtle touch of [accentTint]
   * so active tabs keep theme identity without turning muddy or washed out.
   */
  fun scrimColor(darkTheme: Boolean, selected: Boolean, accentTint: Color): Color {
    val base = if (darkTheme) DarkScrimBase else LightScrimBase
    if (!selected) return base
    val mix = if (darkTheme) 0.14f else 0.10f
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
        darkTheme && regular -> 0.92f
        darkTheme -> 0.86f
        regular -> 0.94f
        else -> 0.90f
      }
      return (fallback * opScale).coerceIn(0.76f, 0.96f)
    }
    val base = when {
      darkTheme && regular -> 0.66f
      darkTheme && selected -> 0.50f
      darkTheme -> 0.44f
      regular -> 0.86f
      selected -> 0.82f
      else -> 0.78f
    }
    val minAlpha = when {
      darkTheme && regular -> 0.62f
      darkTheme -> 0.38f
      regular -> 0.78f
      else -> 0.68f
    }
    val maxAlpha = if (darkTheme) 0.78f else 0.92f
    return (base * opScale).coerceIn(minAlpha, maxAlpha)
  }

  /** Crisp outer hairline color in light mode; transparent in dark mode. */
  fun outerStrokeColor(darkTheme: Boolean): Color =
    if (darkTheme) Color.Transparent else LightOuterStroke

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
      darkTheme && selected -> 0.32f
      darkTheme -> 0.24f
      selected -> 0.92f
      else -> 0.86f
    }
    return (base * hFactor * s).coerceIn(0f, 0.95f)
  }

  /** Subtle bottom-right alpha for the single directional hairline rim. */
  fun rimBottomAlpha(darkTheme: Boolean, rimStrength: Float): Float {
    val s = GlassRimLightPolicy.strength(rimStrength)
    if (s <= 0f) return 0f
    val base = if (darkTheme) 0.10f else 0.18f
    return (base * s).coerceIn(0f, 0.30f)
  }

  /** Resolved hairline stroke width in dp, bounded to stay crisp without looking thick. */
  fun rimWidthDp(requestedWidthDp: Float): Float {
    if (!requestedWidthDp.isFinite()) return DefaultHairlineWidthDp
    return (requestedWidthDp * (DefaultHairlineWidthDp / GlassRimLightPolicy.DefaultWidthDp))
      .coerceIn(0.5f, 1.4f)
  }

  /**
   * Translucent Telegram satin scrim alpha for live player overlays when the underlying video
   * plays on a SurfaceView (e.g. Native/Media3 HDR) and live backdrop capture is unavailable.
   * Keeps the video softly visible through the glass without turning sheets into opaque slabs.
   */
  fun playerLiveFallbackAlpha(
    darkTheme: Boolean,
    regular: Boolean,
    opacity: Float,
  ): Float {
    val opScale = (GlassSurfacePolicy.opacity(opacity) / 0.88f).coerceIn(0.84f, 1.12f)
    val base = when {
      darkTheme && regular -> 0.62f
      darkTheme -> 0.48f
      regular -> 0.84f
      else -> 0.76f
    }
    val minAlpha = if (darkTheme) 0.38f else 0.66f
    val maxAlpha = if (darkTheme) 0.76f else 0.90f
    return (base * opScale).coerceIn(minAlpha, maxAlpha)
  }

  /**
   * Boosts washed-out Material 3 pastel primaries (such as Dark Dynamic Color tone 80 `#B4C5FF`)
   * into a vibrant, Telegram-grade dynamic accent while preserving the exact wallpaper hue.
   * Truly achromatic monochrome themes remain neutral.
   */
  fun vibrantAccent(primary: Color, darkTheme: Boolean): Color {
    val r = primary.red.coerceIn(0f, 1f)
    val g = primary.green.coerceIn(0f, 1f)
    val b = primary.blue.coerceIn(0f, 1f)
    val cMax = max(r, max(g, b))
    val cMin = min(r, min(g, b))
    val delta = cMax - cMin
    val sat = if (cMax <= 1e-5f) 0f else delta / cMax
    if (sat < 0.06f) {
      return if (darkTheme) Color(0xFFD8DEE9) else Color(0xFF334155)
    }
    var hue = when {
      delta <= 1e-5f -> 0f
      cMax == r -> 60f * (((g - b) / delta) % 6f)
      cMax == g -> 60f * (((b - r) / delta) + 2f)
      else -> 60f * (((r - g) / delta) + 4f)
    }
    if (hue < 0f) hue += 360f
    val targetSat = if (darkTheme) {
      (sat * 1.45f).coerceIn(0.68f, 0.88f)
    } else {
      (sat * 1.25f).coerceIn(0.72f, 0.92f)
    }
    val targetVal = if (darkTheme) {
      cMax.coerceIn(0.88f, 0.96f)
    } else {
      cMax.coerceIn(0.74f, 0.90f)
    }
    val c = targetVal * targetSat
    val x = c * (1f - abs((hue / 60f) % 2f - 1f))
    val m = targetVal - c
    val (r1, g1, b1) = when {
      hue < 60f -> Triple(c, x, 0f)
      hue < 120f -> Triple(x, c, 0f)
      hue < 180f -> Triple(0f, c, x)
      hue < 240f -> Triple(0f, x, c)
      hue < 300f -> Triple(x, 0f, c)
      else -> Triple(c, 0f, x)
    }
    return Color(
      red = (r1 + m).coerceIn(0f, 1f),
      green = (g1 + m).coerceIn(0f, 1f),
      blue = (b1 + m).coerceIn(0f, 1f),
      alpha = 1f,
    )
  }

  /**
   * Contrast-safe variant of [vibrantAccent] for small foreground text (such as slider value
   * readouts on light/dark pills). Preserves already-dark contrast-corrected light primaries
   * (e.g. GreenApple) instead of lifting them into low-contrast bright greens on white.
   */
  fun vibrantTextAccent(primary: Color, darkTheme: Boolean): Color {
    if (darkTheme) return vibrantAccent(primary, darkTheme = true)
    if (primary.luminance() <= 0.22f) return primary.copy(alpha = 1f)
    val vivid = vibrantAccent(primary, darkTheme = false)
    val darkTarget = Color(0xFF0F172A)
    var candidate = vivid
    var mix = 0.15f
    while (candidate.luminance() > 0.22f && mix <= 0.85f) {
      candidate = lerp(vivid, darkTarget, mix)
      mix += 0.12f
    }
    return candidate
  }

  /**
   * Builds a smooth multi-stop vertical gradient brush for Telegram's progressive top/bottom
   * screen-edge fade so scrolling content dissolves gently near the screen borders.
   */
  fun edgeFadeBrush(surfaceColor: Color, topEdge: Boolean): Brush {
    val opaque = surfaceColor.copy(alpha = 0.76f)
    val midHigh = surfaceColor.copy(alpha = 0.42f)
    val midLow = surfaceColor.copy(alpha = 0.12f)
    val clear = surfaceColor.copy(alpha = 0f)
    return if (topEdge) {
      Brush.verticalGradient(listOf(opaque, midHigh, midLow, clear))
    } else {
      Brush.verticalGradient(listOf(clear, midLow, midHigh, opaque))
    }
  }
}
