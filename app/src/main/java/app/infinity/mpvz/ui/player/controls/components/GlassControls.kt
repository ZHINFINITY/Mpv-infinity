/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code. See LICENSE for terms.
 */
package app.infinity.mpvz.ui.player.controls.components

import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import app.infinity.mpvz.ui.components.SliderDragTooltip
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.layout
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.infinity.mpvz.ui.theme.lens.LocalLensGlassEnabled
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import app.infinity.mpvz.ui.theme.lens.lensControlThumb
import app.infinity.mpvz.ui.theme.lens.videoLensChip
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape

import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import app.infinity.mpvz.preferences.AppearancePreferences
import app.infinity.mpvz.preferences.preference.collectAsState
import app.infinity.mpvz.ui.theme.AppMotion
import app.infinity.mpvz.ui.theme.CleanFrostedGlassPolicy
import kotlin.math.abs
import kotlin.math.roundToInt
import app.infinity.mpvz.ui.theme.GlassDeviceSupport
import app.infinity.mpvz.ui.theme.GlassWaterRippleShader
import app.infinity.mpvz.ui.theme.LocalGlassCustomization
import app.infinity.mpvz.ui.theme.SwitchContrastPolicy
import app.infinity.mpvz.ui.theme.glassRimLight
import app.infinity.mpvz.ui.theme.liquidGlassPane
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

// Build 1910: retain a named inset token for shared settings/control sizing contracts.
private val horizontalInset = 16.dp

val LocalPlayerGlassSurfaceOwner = staticCompositionLocalOf { false }

/** Pure wave geometry used by the glass touch feedback and JVM contracts. */
object GlassWaterRipplePolicy {
  const val DurationMs = 560

  /** Ring radius as a fraction of the element's larger side: starts small, ends past the edge. */
  fun radiusFraction(progress: Float): Float = .10f + progress.coerceIn(0f, 1f) * 1.15f

  /** Quadratic decay: strong at the touch, settled to zero when the wave finishes. */
  fun amplitude(progress: Float): Float {
    val remaining = 1f - progress.coerceIn(0f, 1f)
    return remaining * remaining
  }

  /** The ring widens a little as it travels, like a real water wave. */
  fun ringWidthPx(maxDimensionPx: Float, progress: Float): Float =
    (maxDimensionPx * (.10f + .08f * progress.coerceIn(0f, 1f))).coerceAtLeast(6f)

  /** Peak displacement in px: follows the global refraction tuning, capped for small chips. */
  fun displacementPx(densityPx: Float, refraction: Float, amplitude: Float): Float =
    5f * densityPx * refraction.coerceIn(0f, 2f) * amplitude.coerceIn(0f, 1f)

  /** Crest highlight: follows the global rim/highlight tuning, subtler on true-black AMOLED. */
  fun crestLight(rimStrength: Float, amplitude: Float, amoled: Boolean): Float =
    (if (amoled) .10f else .18f) * rimStrength.coerceIn(0f, 2f) * amplitude.coerceIn(0f, 1f)

  fun useRefraction(glassEnabled: Boolean, deviceAllowsGlass: Boolean, sdkInt: Int): Boolean =
    glassEnabled && deviceAllowsGlass && sdkInt >= 33

  /** Only an active wave installs a RenderEffect; idle or finished buttons hold none. */
  fun isActive(progress: Float): Boolean = progress < 1f
}

/** Pure slider geometry used by rendering and unit tests. */
object GlassSliderPolicy {
  fun stretch(pressed: Boolean, reducedMotion: Boolean = false): Float =
    if (pressed && !reducedMotion) 1.2f else 1f
  fun squash(pressed: Boolean, reducedMotion: Boolean = false): Float =
    if (pressed && !reducedMotion) 0.92f else 1f
  fun tickPositions(steps: Int): List<Float> =
    if (steps <= 0) emptyList() else (0..steps + 1).map { it.toFloat() / (steps + 1) }
  /** Guard dense ranges before allocating tick positions, so 3 dp dots retain a visible gap. */
  fun tickDotsFit(widthPx: Float, steps: Int, minimumSpacingPx: Float): Boolean =
    steps > 0 &&
      widthPx.isFinite() &&
      minimumSpacingPx.isFinite() &&
      widthPx > 0f &&
      minimumSpacingPx > 0f &&
      widthPx / (steps.toFloat() + 1f) >= minimumSpacingPx
  fun hapticBucket(value: Float, range: ClosedFloatingPointRange<Float>, steps: Int): Int {
    val fraction = ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
    val buckets = if (steps > 0) steps + 1 else 20
    return (fraction * buckets).toInt().coerceIn(0, buckets)
  }
}

/** Shared control geometry: modestly larger than Material's original glass treatment. */
object GlassControlGeometryPolicy {
  const val switchThumbWidthDp = 34f
  const val switchThumbHeightDp = 25f
  const val switchTrackHeightDp = 34f
  const val sliderThumbWidthDp = 30f
  const val sliderThumbHeightDp = 24f
  const val sliderTrackHeightDp = 6f
  const val oldSliderTrackHeightDp = 5f

  /** Material places a custom switch thumb's centre 16dp from either end of its 52dp track. */
  const val materialSwitchThumbCentreInsetDp = 16f
  /** Clear glass visible between the capsule thumb and the end of its groove. */
  const val switchThumbEndGapDp = 2f

  /**
   * How far the drawn switch groove extends past Material's 52dp track on each side so the
   * capsule thumb sits fully inside it, with [switchThumbEndGapDp] to spare, when on and off.
   */
  fun switchTrackOverhangDp(
    thumbWidthDp: Float = switchThumbWidthDp,
    centreInsetDp: Float = materialSwitchThumbCentreInsetDp,
    endGapDp: Float = switchThumbEndGapDp,
  ): Float = (thumbWidthDp / 2f - centreInsetDp + endGapDp).coerceAtLeast(0f)
  const val oldSwitchThumbWidthDp = 30f
  const val oldSwitchThumbHeightDp = 22f
  const val oldSliderThumbWidthDp = 28f
  const val oldSliderThumbHeightDp = 22f

  fun isSlightlyLarger(value: Float, oldValue: Float): Boolean =
    value > oldValue && value <= oldValue * 1.16f
}

/**
 * Shared press feedback. Values are consumed in graphicsLayer/draw lambdas only.
 *
 * [glass] is the caller's Liquid Glass state: with glass on (and a supported device on
 * API 33+) the press also sends a refractive water wave across the element; otherwise a
 * soft, shape-clipped fade is drawn instead.
 */
@Composable
fun Modifier.glassPressFeedback(
  interactionSource: MutableInteractionSource,
  enabled: Boolean = true,
  reducedMotion: Boolean = AppMotion.shouldReduceMotion(),
  glass: Boolean = false,
): Modifier {
  var pressed by remember { mutableStateOf(false) }
  LaunchedEffect(interactionSource, enabled) {
    pressed = false
    interactionSource.interactions.collect { interaction: Interaction ->
      when (interaction) {
        is PressInteraction.Press -> pressed = enabled
        is PressInteraction.Release, is PressInteraction.Cancel -> pressed = false
      }
    }
  }
  val feedbackSpec = if (reducedMotion) snap<Float>() else spring<Float>(stiffness = Spring.StiffnessMediumLow)
  val scale by animateFloatAsState(
    if (pressed && !reducedMotion) 0.96f else 1f,
    feedbackSpec, label = "glassPress",
  )
  return graphicsLayer { scaleX = scale; scaleY = scale }
    .glassWaterRipple(interactionSource, enabled, glass = glass && !reducedMotion)
}

/**
 * Touch-origin water wave. Callers place their shape clip before this modifier, so both the
 * refraction and the fade stay inside the button's own shape.
 *
 * Cost model: one Animatable per element, read only inside graphicsLayer/draw lambdas (no
 * recomposition per frame), a RenderEffect only while the wave is running, and no loops
 * or polling when idle. A new press restarts the wave from the new touch point.
 */
@Composable
fun Modifier.glassWaterRipple(
  interactionSource: MutableInteractionSource,
  enabled: Boolean = true,
  intensity: Float = 1f,
  glass: Boolean = false,
): Modifier {
  val context = LocalContext.current
  val tuning = LocalGlassCustomization.current
  val amoled = MaterialTheme.colorScheme.surface == Color.Black
  val refraction = remember(glass, context) {
    GlassWaterRipplePolicy.useRefraction(
      glassEnabled = glass,
      deviceAllowsGlass = glass && GlassDeviceSupport.allowsGlass(context),
      sdkInt = Build.VERSION.SDK_INT,
    )
  }
  val progress = remember { Animatable(1f) }
  var origin by remember { mutableStateOf(Offset.Unspecified) }
  LaunchedEffect(interactionSource, enabled) {
    progress.snapTo(1f)
    origin = Offset.Unspecified
    interactionSource.interactions.collect { interaction ->
      if (interaction is PressInteraction.Press && enabled) {
        origin = interaction.pressPosition
        // launch so the collector keeps receiving presses; Animatable cancels the old wave.
        launch {
          progress.snapTo(0f)
          progress.animateTo(1f, tween(GlassWaterRipplePolicy.DurationMs, easing = LinearOutSlowInEasing))
        }
      }
    }
  }
  val refractive =
    if (refraction && Build.VERSION.SDK_INT >= 33) {
      graphicsLayer {
        val p = progress.value
        val o = origin
        renderEffect =
          if (GlassWaterRipplePolicy.isActive(p) && o != Offset.Unspecified) {
            val amplitude = GlassWaterRipplePolicy.amplitude(p) * intensity
            GlassWaterRippleEffects.create(
              width = size.width,
              height = size.height,
              origin = o,
              radiusPx = size.maxDimension * GlassWaterRipplePolicy.radiusFraction(p),
              ringWidthPx = GlassWaterRipplePolicy.ringWidthPx(size.maxDimension, p),
              displacementPx = GlassWaterRipplePolicy.displacementPx(density, tuning.refraction, amplitude),
              light = GlassWaterRipplePolicy.crestLight(tuning.rimStrength, amplitude, amoled),
            )
          } else {
            null
          }
      }
    } else {
      // Keep the caller's chain (tags, clip, glass surface, size); never restart from Modifier.
      this
    }
  return refractive.drawWithCache {
    onDrawWithContent {
      drawContent()
      val p = progress.value
      val o = origin
      // The fade is the whole effect on fallback devices, and a faint companion glow when the
      // shader is unavailable at runtime (e.g. a driver failure after start-up).
      // Idle draws never touch the shader; it is only looked up while a wave is running.
      if (GlassWaterRipplePolicy.isActive(p) && o != Offset.Unspecified &&
        !(refraction && GlassWaterRippleEffects.available())
      ) {
        val radius = size.maxDimension * GlassWaterRipplePolicy.radiusFraction(p)
        drawCircle(
          brush = Brush.radialGradient(
            listOf(
              Color.White.copy(alpha = GlassWaterRipplePolicy.amplitude(p) * (if (amoled) .12f else .20f) * intensity),
              Color.Transparent,
            ),
            center = o,
            radius = radius,
          ),
          radius = radius,
          center = o,
        )
      }
    }
  }
}

/** Keeps every reference to the API 33 shader class behind an SDK check. */
private object GlassWaterRippleEffects {
  fun available(): Boolean = Build.VERSION.SDK_INT >= 33 && GlassWaterRippleShader.available

  fun create(
    width: Float,
    height: Float,
    origin: Offset,
    radiusPx: Float,
    ringWidthPx: Float,
    displacementPx: Float,
    light: Float,
  ): androidx.compose.ui.graphics.RenderEffect? =
    if (Build.VERSION.SDK_INT >= 33) {
      GlassWaterRippleShader.effect(width, height, origin.x, origin.y, radiusPx, ringWidthPx, displacementPx, light)
    } else {
      null
    }
}

/** Pure switch-thumb 3D depth geometry used by rendering and unit tests (mpvRx-style). */
object GlassSwitchDepthPolicy {
  /** Thumb tilts toward the pressed edge like a physical rocker. */
  fun rotationX(pressProgress: Float): Float = pressProgress.coerceIn(0f, 1f) * 8f

  /** Pressed thumb squashes slightly into the track. */
  fun scaleY(pressProgress: Float): Float = 1f - pressProgress.coerceIn(0f, 1f) * .08f
}

@Composable
fun GlassSwitch(
  checked: Boolean,
  onCheckedChange: ((Boolean) -> Unit)?,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  glassEnabled: Boolean = true,
  colors: SwitchColors = SwitchDefaults.colors(),
  thumbContent: (@Composable () -> Unit)? = null,
) {
  val appearance = koinInject<AppearancePreferences>()
  val preferenceEnabled by appearance.liquidGlassSurfaces.collectAsState()
  val opacity by appearance.glassSurfaceOpacity.collectAsState()
  val highlight by appearance.glassSurfaceHighlight.collectAsState()
  val glass = preferenceEnabled && glassEnabled
  val scheme = MaterialTheme.colorScheme
  // Lens thumb: needs the shader engine (API 33+, supported device, glass on). The track is
  // recorded by a SIBLING box under the Switch, so the thumb never samples its own layer.
  val lensEnabled = glass && LocalLensGlassEnabled.current
  val reducedMotion = AppMotion.shouldReduceMotion()
  val contrast = SwitchContrastPolicy.forSurfaceLuminance(scheme.surface.luminance())
  val tuned = SwitchDefaults.colors(
    checkedTrackColor = contrast.checkedTrack, checkedThumbColor = contrast.checkedThumb,
    uncheckedTrackColor = contrast.uncheckedTrack, uncheckedThumbColor = contrast.uncheckedThumb,
    checkedBorderColor = contrast.checkedBorder, uncheckedBorderColor = contrast.uncheckedBorder,
    disabledCheckedTrackColor = contrast.checkedTrack.copy(alpha = .45f),
    disabledCheckedThumbColor = contrast.checkedThumb.copy(alpha = .70f),
    disabledUncheckedTrackColor = contrast.uncheckedTrack.copy(alpha = .45f),
    disabledUncheckedThumbColor = contrast.uncheckedThumb.copy(alpha = .52f),
  )
  val transparent = SwitchDefaults.colors(
    checkedThumbColor = Color.Transparent, uncheckedThumbColor = Color.Transparent,
    disabledCheckedThumbColor = Color.Transparent, disabledUncheckedThumbColor = Color.Transparent,
    checkedTrackColor = Color.Transparent, uncheckedTrackColor = Color.Transparent,
    disabledCheckedTrackColor = Color.Transparent, disabledUncheckedTrackColor = Color.Transparent,
    checkedBorderColor = Color.Transparent, uncheckedBorderColor = Color.Transparent,
  )
  val switchInteraction = remember { MutableInteractionSource() }
  val switchPressed by switchInteraction.collectIsPressedAsState()
  val switchDragged by switchInteraction.collectIsDraggedAsState()
  val haptics = LocalHapticFeedback.current
  val handleToggle: (Boolean) -> Unit = { next ->
    if (enabled) {
      haptics.performHapticFeedback(
        if (next) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff,
      )
      onCheckedChange?.invoke(next)
    }
  }
  val lensMotionSpec = if (reducedMotion) snap<Float>() else spring<Float>(dampingRatio = 0.62f, stiffness = Spring.StiffnessMediumLow)
  val lensProgress by animateFloatAsState(
    if (lensEnabled && !reducedMotion && (switchPressed || switchDragged)) 1f else 0f,
    lensMotionSpec, label = "switchLens",
  )
  // 3D depth: the thumb rocks on its pressed edge and settles with a spring, mpvRx-style.
  val depthSpec = if (reducedMotion) snap<Float>() else spring<Float>(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium)
  val depthPress by animateFloatAsState(
    if (!reducedMotion && (switchPressed || switchDragged)) 1f else 0f, depthSpec, label = "switchDepth",
  )
  val depthDensity = androidx.compose.ui.platform.LocalDensity.current
  val depthCamera = with(depthDensity) { 24.dp.toPx() }
  val depthLayer = Modifier.graphicsLayer {
    cameraDistance = depthCamera
    rotationX = GlassSwitchDepthPolicy.rotationX(depthPress)
    scaleY = GlassSwitchDepthPolicy.scaleY(depthPress)
  }
  if (glass) {
    CrystalLensSwitch(
      checked = checked,
      onCheckedChange = if (enabled) handleToggle else null,
      modifier = modifier,
      enabled = enabled,
      reducedMotion = reducedMotion,
      interactionSource = switchInteraction,
      thumbContent = thumbContent,
    )
    return
  }
  val trackBackdrop = rememberLayerBackdrop()
  val trackOptics = Modifier.glassTrackOptics(opacity, highlight, 16.dp, height = GlassControlGeometryPolicy.switchTrackHeightDp.dp,
    checked = checked, overhang = GlassControlGeometryPolicy.switchTrackOverhangDp().dp)
  val glassThumb: @Composable () -> Unit = {
    val thumbShape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
    val base = Modifier
      .size(width = GlassControlGeometryPolicy.switchThumbWidthDp.dp, height = GlassControlGeometryPolicy.switchThumbHeightDp.dp)
      .then(depthLayer)
    Box(
      if (lensEnabled) base
        .lensControlThumb(trackBackdrop, thumbShape, if (checked) contrast.checkedThumb else contrast.uncheckedThumb) { lensProgress }
        .glassRimLight(thumbShape, ambient = contrast.checkedTrack, highContrast = true)
      else base
        .glassCapsuleBody(contrast.checkedThumb, enabled, checked, base = contrast.uncheckedThumb)
        .glassRimLight(thumbShape, ambient = contrast.checkedTrack, highContrast = true),
      contentAlignment = Alignment.Center,
    ) { thumbContent?.invoke() }
  }
  if (lensEnabled) {
    Box(modifier, contentAlignment = Alignment.Center) {
      Box(Modifier.matchParentSize().layerBackdrop(trackBackdrop).then(trackOptics))
      Switch(
        checked = checked, onCheckedChange = if (enabled) handleToggle else null, enabled = enabled,
        colors = transparent, thumbContent = glassThumb, interactionSource = switchInteraction,
      )
    }
  } else {
    Switch(
      checked = checked, onCheckedChange = if (enabled) handleToggle else null, enabled = enabled,
      colors = if (glass) transparent else tuned,
      thumbContent = if (!glass) thumbContent else glassThumb,
      interactionSource = switchInteraction,
      // Material keeps its minimum interaction box while the custom capsule is drawn inside it.
      modifier = modifier.then(if (glass) trackOptics else Modifier),
    )
  }
}

@Composable
fun GlassSlider(
  value: Float, onValueChange: (Float) -> Unit, modifier: Modifier = Modifier,
  enabled: Boolean = true, glassEnabled: Boolean = true,
  onValueChangeFinished: (() -> Unit)? = null,
  valueRange: ClosedFloatingPointRange<Float> = 0f..1f, steps: Int = 0,
  interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
  colors: SliderColors = SliderDefaults.colors(),
  valueTooltip: ((Float) -> String)? = null,
) {
  val appearance = koinInject<AppearancePreferences>()
  val preferenceEnabled by appearance.liquidGlassSurfaces.collectAsState()
  val opacity by appearance.glassSurfaceOpacity.collectAsState()
  val highlight by appearance.glassSurfaceHighlight.collectAsState()
  val glass = preferenceEnabled && glassEnabled
  val accent = MaterialTheme.colorScheme.primary
  val lensEnabled = glass && LocalLensGlassEnabled.current
  val haptics = LocalHapticFeedback.current
  var lastBucket by remember { mutableStateOf<Int?>(null) }
  val report: (Float) -> Unit = { next ->
    val bucket = GlassSliderPolicy.hapticBucket(next, valueRange, steps)
    if (bucket != lastBucket) {
      if (lastBucket != null) haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
      lastBucket = bucket
    }
    onValueChange(next)
  }
  if (!glass) {
    Slider(value = value, onValueChange = report, modifier = modifier, enabled = enabled,
      onValueChangeFinished = onValueChangeFinished, valueRange = valueRange, steps = steps,
      interactionSource = interactionSource, colors = colors)
  } else {
    val reducedMotion = AppMotion.shouldReduceMotion()
    val glassColors = SliderDefaults.colors(
      thumbColor = Color.Transparent, activeTrackColor = Color.Transparent,
      inactiveTrackColor = Color.Transparent,
      disabledActiveTrackColor = accent.copy(alpha = .18f), disabledInactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = .07f),
    )
    val pressed by interactionSource.collectIsDraggedAsState()
    val touched by interactionSource.collectIsPressedAsState()
    val lensMotionSpec = if (reducedMotion) snap<Float>() else spring<Float>(dampingRatio = 0.62f, stiffness = Spring.StiffnessMediumLow)
    val lensProgress by animateFloatAsState(
      if (lensEnabled && !reducedMotion && (pressed || touched)) 1f else 0f,
      lensMotionSpec, label = "sliderLens",
    )
    CrystalLensSlider(
      value = value,
      onValueChange = report,
      modifier = modifier,
      enabled = enabled,
      onValueChangeFinished = { lastBucket = null; onValueChangeFinished?.invoke() },
      valueRange = valueRange,
      steps = steps,
      interactionSource = interactionSource,
      accent = accent,
      reducedMotion = reducedMotion,
      pressed = pressed,
      touched = touched,
      valueTooltip = valueTooltip,
    )
    return
    // Recorded by the track (a sibling of the thumb in Slider's layout), never by the thumb.
    val trackBackdrop = rememberLayerBackdrop()
    Slider(
      value = value, onValueChange = report, modifier = modifier, enabled = enabled,
      onValueChangeFinished = { lastBucket = null; onValueChangeFinished?.invoke() },
      valueRange = valueRange, steps = steps, interactionSource = interactionSource, colors = glassColors,
      track = { sliderState ->
        SliderDefaults.Track(
          sliderState = sliderState, enabled = enabled, colors = glassColors,
          modifier = Modifier.height(GlassControlGeometryPolicy.sliderTrackHeightDp.dp)
            .then(if (lensEnabled) Modifier.layerBackdrop(trackBackdrop) else Modifier)
            .glassSliderGroove(sliderState.coercedValueAsFraction, accent, opacity, highlight)
            .then(Modifier.glassTickDots(if (steps > 0) steps else 4, accent)),
        )
      },
      thumb = {
        val stretchSpec = if (reducedMotion) snap<Float>() else spring<Float>(stiffness = Spring.StiffnessMediumLow)
        val sx by animateFloatAsState(GlassSliderPolicy.stretch(pressed, reducedMotion), stretchSpec, label = "sliderStretch")
        val sy by animateFloatAsState(GlassSliderPolicy.squash(pressed, reducedMotion), stretchSpec, label = "sliderSquash")
        val thumbShape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
        val base = Modifier.size(width = GlassControlGeometryPolicy.sliderThumbWidthDp.dp, height = GlassControlGeometryPolicy.sliderThumbHeightDp.dp)
          .graphicsLayer { scaleX = sx; scaleY = sy }
        Box(
          if (lensEnabled) base
            .lensControlThumb(trackBackdrop, thumbShape, Color.White) { lensProgress }
            .glassRimLight(thumbShape, ambient = accent, highContrast = true)
          else base
            .glassCapsuleBody(accent, enabled, value > valueRange.start)
            .glassRimLight(thumbShape, ambient = accent, highContrast = true),
        )
      },
    )
  }
}

private fun Modifier.glassTickDots(steps: Int, accent: Color): Modifier = drawWithCache {
  val dotsFit = GlassSliderPolicy.tickDotsFit(size.width, steps, 6.dp.toPx())
  val positions = if (dotsFit) GlassSliderPolicy.tickPositions(steps) else emptyList()
  val dotRadius = 1.5.dp.toPx()
  val dotColor = accent.copy(alpha = .72f)
  onDrawWithContent {
    drawContent()
    if (dotsFit) positions.forEach { x ->
      drawCircle(
        color = dotColor,
        radius = dotRadius,
        center = androidx.compose.ui.geometry.Offset(size.width * x, size.height / 2f),
      )
    }
  }
}

private fun Modifier.glassSliderGroove(fraction: Float, accent: Color, opacity: Float, highlight: Float): Modifier = drawWithCache {
  val radius = size.height / 2f
  onDrawBehind {
    val fillWidth = size.width * fraction.coerceIn(0f, 1f)
    val corner = androidx.compose.ui.geometry.CornerRadius(radius, radius)
    // Sunken groove: shaded under its top lip, lit along its lower lip.
    drawRoundRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .34f), Color.Black.copy(alpha = .10f), Color.White.copy(alpha = .18f))), cornerRadius = corner)
    drawRoundRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .30f), Color.Transparent, Color.White.copy(alpha = .20f))), cornerRadius = corner, style = Stroke(1.dp.toPx().coerceAtMost(radius)))
    if (fillWidth > 0f) {
      val fill = androidx.compose.ui.geometry.Size(fillWidth.coerceAtLeast(size.height), size.height)
      // Raised accent fill: glossy crest on top, deeper accent underneath.
      drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = (.34f * highlight).coerceIn(.12f, .40f)), accent.copy(alpha = (.62f + opacity * .18f).coerceAtMost(.86f)), accent.copy(alpha = .92f))), size = fill, cornerRadius = corner)
      val crestInset = size.height * .22f
      if (fill.width > crestInset * 2f) {
        drawLine(Color.White.copy(alpha = (.42f * highlight).coerceIn(.16f, .48f)), androidx.compose.ui.geometry.Offset(crestInset + radius * .5f, crestInset), androidx.compose.ui.geometry.Offset(fill.width - crestInset - radius * .5f, crestInset), strokeWidth = (size.height * .16f).coerceAtLeast(.5f), cap = androidx.compose.ui.graphics.StrokeCap.Round)
      }
    }
  }
}

private fun Modifier.glassCapsuleBody(accent: Color, enabled: Boolean, checked: Boolean, base: Color? = null): Modifier = drawWithCache {
  val shadowOffset = 1.5.dp.toPx()
  val shadowSpread = 1.dp.toPx()
  onDrawBehind {
    val radius = size.height / 2f
    // Contact shadow: the thumb floats just above its groove.
    drawRoundRect(
      color = Color.Black.copy(alpha = if (enabled) .26f else .12f),
      topLeft = androidx.compose.ui.geometry.Offset(-shadowSpread * .5f, shadowOffset),
      size = androidx.compose.ui.geometry.Size(size.width + shadowSpread, size.height + shadowSpread * .5f),
      cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius + shadowSpread, radius + shadowSpread),
    )
    if (base != null) {
      drawRoundRect(base.copy(alpha = if (enabled) .94f else .48f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius, radius))
    }
    drawRoundRect(
      brush = Brush.verticalGradient(listOf(Color.White.copy(alpha = if (base != null) (if (enabled) .40f else .18f) else if (enabled) .72f else .30f), if (checked && base == null) accent.copy(alpha = .28f) else Color.Transparent, Color.Black.copy(alpha = if (enabled) .28f else .10f))),
      cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius, radius),
    )
    drawRoundRect(Brush.radialGradient(listOf(Color.White.copy(alpha = .44f), Color.Transparent), center = androidx.compose.ui.geometry.Offset(size.width * .25f, size.height * .18f), radius = size.width), cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius, radius))
  }
}

@Composable
private fun Modifier.glassTrackOptics(opacity: Float, highlight: Float, radius: Dp, height: Dp, checked: Boolean = true, overhang: Dp = 0.dp): Modifier {
  val scheme = MaterialTheme.colorScheme
  val tint = if (checked) scheme.primary else scheme.onSurface
  return drawWithCache {
    val trackHeight = height.toPx().coerceAtMost(size.height)
    val top = (size.height - trackHeight) / 2f
    val corner = radius.toPx().coerceAtMost(trackHeight / 2f)
    val extra = overhang.toPx().coerceAtLeast(0f)
    val left = -extra
    val trackWidth = size.width + extra * 2f
    onDrawBehind {
      drawRoundRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .28f), tint.copy(alpha = if (checked) (.38f + opacity * .30f).coerceAtMost(.76f) else .22f), Color.White.copy(alpha = .14f))), topLeft = androidx.compose.ui.geometry.Offset(left, top), size = androidx.compose.ui.geometry.Size(trackWidth, trackHeight), cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner, corner))
      drawRoundRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .22f), Color.Transparent, Color.White.copy(alpha = .22f))), topLeft = androidx.compose.ui.geometry.Offset(left, top), size = androidx.compose.ui.geometry.Size(trackWidth, trackHeight), cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner, corner), style = Stroke(1.dp.toPx()))
    }
  }
}

@Composable
fun Modifier.playerGlassPane(enabled: Boolean, opacity: Float? = null, highlight: Float? = null, cornerRadius: Dp = 20.dp, drawRim: Boolean = true): Modifier {
  val shape = remember(cornerRadius) {
    if (cornerRadius.value >= 999f) CircleShape else RoundedCornerShape(cornerRadius)
  }
  // Append the clip after the caller's lift/shadow layer so the glass and ripple stay round
  // without clipping away the visible press shadow.
  val clipped = this.clip(shape)
  if (LocalPlayerGlassSurfaceOwner.current) return clipped
  val appearance = koinInject<AppearancePreferences>()
  val context = LocalContext.current
  val preferenceEnabled by appearance.liquidGlassSurfaces.collectAsState()
  val preferredOpacity by appearance.glassSurfaceOpacity.collectAsState()
  val preferredHighlight by appearance.glassSurfaceHighlight.collectAsState()
  val frame = app.infinity.mpvz.ui.theme.LocalLiquidGlassBackdrop.current
  val on = enabled && preferenceEnabled && GlassDeviceSupport.allowsGlass(context)
  // Pill/circle chips refract the player's single existing video sample through the lens engine
  // (API 33+, supported device). Sheets/panels and every fallback keep the frosted pane below.
  if (on && frame != null && LocalLensGlassEnabled.current && app.infinity.mpvz.ui.theme.lens.VideoLensPolicy.isLensChip(cornerRadius.value)) {
    return clipped.videoLensChip(frame, cornerRadius.value,
      app.infinity.mpvz.ui.theme.GlassSurfacePolicy.opacity(opacity ?: preferredOpacity),
      app.infinity.mpvz.ui.theme.GlassSurfacePolicy.highlight(highlight ?: preferredHighlight),
      drawRim = drawRim)
  }
  return clipped.liquidGlassPane(on, opacity ?: preferredOpacity,
    highlight ?: preferredHighlight, cornerRadius, drawRim = drawRim, thickSurface = true)
}

/**
 * Option A (Crystal Lens Pill) toggle: sleek 52x28dp frosted capsule track with vibrant dynamic
 * accent fill in both Dark and Light modes, live horizontal slide tracking without auto-release,
 * and a glossy white circular thumb that morphs smoothly into a clear magnifying crystal lens
 * while pressed or dragged.
 */
@Composable
private fun CrystalLensSwitch(
  checked: Boolean,
  onCheckedChange: ((Boolean) -> Unit)?,
  modifier: Modifier,
  enabled: Boolean,
  reducedMotion: Boolean,
  interactionSource: MutableInteractionSource,
  thumbContent: (@Composable () -> Unit)?,
) {
  val scheme = MaterialTheme.colorScheme
  val dark = scheme.surface.luminance() < 0.5f
  val accent = CleanFrostedGlassPolicy.vibrantAccent(scheme.primary, dark)
  val haptics = LocalHapticFeedback.current
  val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
  val latestChecked by rememberUpdatedState(checked)
  val latestOnCheckedChange by rememberUpdatedState(onCheckedChange)

  var isPressed by remember { mutableStateOf(false) }
  var isDragging by remember { mutableStateOf(false) }
  var dragProgress by remember { mutableFloatStateOf(if (checked) 1f else 0f) }

  val posSpec = if (reducedMotion) {
    snap<Float>()
  } else {
    spring<Float>(dampingRatio = 0.68f, stiffness = Spring.StiffnessMedium)
  }
  val animatedProgress by animateFloatAsState(
    targetValue = if (checked) 1f else 0f,
    animationSpec = posSpec,
    label = "crystalSwitchPos",
  )
  val displayProgress = if (isDragging) dragProgress else animatedProgress

  val morphSpec = if (reducedMotion) {
    snap<Float>()
  } else {
    spring<Float>(dampingRatio = 0.60f, stiffness = Spring.StiffnessMediumLow)
  }
  val lensMorph by animateFloatAsState(
    targetValue = if (isPressed || isDragging) 1f else 0f,
    animationSpec = morphSpec,
    label = "crystalSwitchLens",
  )

  val thumbWidthDp = 22f + 6f * lensMorph
  val thumbHeightDp = 22f
  val thumbOffsetDp = 3f + displayProgress.coerceIn(0f, 1f) * (52f - thumbWidthDp - 6f)
  val density = LocalDensity.current

  Box(
    modifier = modifier
      .size(width = 52.dp, height = 32.dp)
      .focusable(enabled = enabled, interactionSource = interactionSource)
      .onKeyEvent { event ->
        if (enabled && event.type == KeyEventType.KeyUp &&
          (event.key == Key.Enter || event.key == Key.Spacebar || event.key == Key.DirectionCenter)
        ) {
          latestOnCheckedChange?.invoke(!latestChecked)
          true
        } else {
          false
        }
      }
      .semantics(mergeDescendants = true) {
        role = Role.Switch
        toggleableState = ToggleableState(checked)
        if (enabled && onCheckedChange != null) {
          onClick {
            latestOnCheckedChange?.invoke(!latestChecked)
            true
          }
        } else {
          disabled()
        }
      }
      .pointerInput(enabled, isRtl) {
        if (!enabled) return@pointerInput
        val travelPx = (24.dp.toPx()).coerceAtLeast(1f)
        val dragSlopPx = (viewConfiguration.touchSlop * 0.40f).coerceAtLeast(3f)
        awaitEachGesture {
          val down = awaitFirstDown(requireUnconsumed = false)
          isPressed = true
          var pointerId = down.id
          var totalDx = 0f
          var totalDy = 0f
          var dragging = false
          val startProgress = if (latestChecked) 1f else 0f
          var currentProgress = startProgress
          var lastHalf = startProgress >= 0.5f
          var lastX = down.position.x
          var lastTimeMs = down.uptimeMillis
          var releaseTimeMs = down.uptimeMillis
          var velocityPxPerSec = 0f
          var cancelled = false

          try {
            while (true) {
              val event = awaitPointerEvent(PointerEventPass.Main)
              val change = event.changes.firstOrNull { it.id == pointerId }
                ?: event.changes.firstOrNull()
                ?: run {
                  cancelled = true
                  break
                }
              pointerId = change.id
              if (!change.pressed) {
                if (change.isConsumed) {
                  // Compose UI synthesizes pointer cancellation as a consumed up-event.
                  cancelled = true
                } else {
                  releaseTimeMs = change.uptimeMillis
                  change.consume()
                }
                break
              }
              if (!dragging && change.isConsumed) {
                cancelled = true
                break
              }
              val delta = change.positionChange()
              totalDx += delta.x
              totalDy += delta.y
              val nowMs = change.uptimeMillis
              val dtMs = (nowMs - lastTimeMs).coerceAtLeast(1L)
              if (delta.x != 0f) {
                velocityPxPerSec = (change.position.x - lastX) / (dtMs / 1000f)
                lastX = change.position.x
                lastTimeMs = nowMs
              }
              if (!dragging) {
                if (abs(totalDx) >= dragSlopPx && abs(totalDx) >= abs(totalDy) * 0.75f) {
                  dragging = true
                  isDragging = true
                } else if (abs(totalDy) > viewConfiguration.touchSlop * 1.5f && abs(totalDy) > abs(totalDx) * 1.8f) {
                  cancelled = true
                  break
                }
              }
              if (dragging) {
                change.consume()
                val signedDx = if (isRtl) -totalDx else totalDx
                currentProgress = (startProgress + signedDx / travelPx).coerceIn(0f, 1f)
                dragProgress = currentProgress
                val nowHalf = currentProgress >= 0.5f
                if (nowHalf != lastHalf) {
                  lastHalf = nowHalf
                  haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                }
              }
            }
          } finally {
            isPressed = false
            isDragging = false
          }

          if (!cancelled) {
            val idleBeforeReleaseMs = (releaseTimeMs - lastTimeMs).coerceAtLeast(0L)
            val effectiveVel = if (idleBeforeReleaseMs > 100L) 0f else velocityPxPerSec
            val signedVel = if (isRtl) -effectiveVel else effectiveVel
            val next = if (dragging) {
              if (abs(signedVel) > 350f) signedVel > 0f else currentProgress >= 0.5f
            } else {
              !latestChecked
            }
            if (next != latestChecked) {
              latestOnCheckedChange?.invoke(next)
            }
          }
        }
      }
      .crystalSwitchTrack(progress = displayProgress, enabled = enabled, accent = accent, dark = dark),
    contentAlignment = Alignment.CenterStart,
  ) {
    val scaleYPop = 1f + 0.05f * lensMorph
    Box(
      modifier = Modifier
        .offset { IntOffset(with(density) { thumbOffsetDp.dp.toPx() }.roundToInt(), 0) }
        .size(width = thumbWidthDp.dp, height = thumbHeightDp.dp)
        .graphicsLayer { scaleY = scaleYPop }
        .crystalLensThumb(lensMorph = lensMorph, enabled = enabled),
      contentAlignment = Alignment.Center,
    ) {
      thumbContent?.invoke()
    }
  }
}

private fun Modifier.crystalSwitchTrack(
  progress: Float,
  enabled: Boolean,
  accent: Color,
  dark: Boolean,
): Modifier = drawWithCache {
  val trackWidth = 52.dp.toPx()
  val trackHeight = 28.dp.toPx()
  val stroke = Stroke(0.85.dp.toPx())
  val p = progress.coerceIn(0f, 1f)
  val left = (size.width - trackWidth) / 2f
  val top = (size.height - trackHeight) / 2f
  val topLeft = Offset(left, top)
  val corner = CornerRadius(trackHeight / 2f, trackHeight / 2f)
  val trackSize = androidx.compose.ui.geometry.Size(trackWidth, trackHeight)
  val offColor = if (dark) {
    Color.White.copy(alpha = if (enabled) 0.16f else 0.08f)
  } else {
    Color(0xFF0F172A).copy(alpha = if (enabled) 0.14f else 0.07f)
  }
  val onColor = accent.copy(alpha = if (enabled) 0.96f else 0.40f)
  val fillColor = lerp(offColor, onColor, p)
  val glossBrush = if (p > 0.02f) {
    Brush.verticalGradient(
      listOf(Color.White.copy(alpha = (if (enabled) 0.24f else 0.08f) * p), Color.Transparent),
      startY = top,
      endY = top + trackHeight,
    )
  } else {
    null
  }
  val topRimAlpha = if (dark) (0.22f + 0.14f * p) else (0.60f - 0.22f * p)
  val rimBrush = Brush.verticalGradient(
    listOf(
      Color.White.copy(alpha = topRimAlpha),
      if (dark) Color.White.copy(alpha = 0.08f) else Color(0xFF0F172A).copy(alpha = 0.12f),
    ),
    startY = top,
    endY = top + trackHeight,
  )
  onDrawBehind {
    drawRoundRect(color = fillColor, topLeft = topLeft, size = trackSize, cornerRadius = corner)
    if (glossBrush != null) {
      drawRoundRect(brush = glossBrush, topLeft = topLeft, size = trackSize, cornerRadius = corner)
    }
    drawRoundRect(brush = rimBrush, topLeft = topLeft, size = trackSize, cornerRadius = corner, style = stroke)
  }
}

/**
 * Redesigned Crystal Lens Slider: sleek 6dp frosted pill track with vibrant accent fill, glossy
 * circular thumb morphing into a clear magnifying lens while dragging, and optional live floating
 * value pill above the thumb.
 */
@Composable
private fun CrystalLensSlider(
  value: Float,
  onValueChange: (Float) -> Unit,
  modifier: Modifier,
  enabled: Boolean,
  onValueChangeFinished: () -> Unit,
  valueRange: ClosedFloatingPointRange<Float>,
  steps: Int,
  interactionSource: MutableInteractionSource,
  accent: Color,
  reducedMotion: Boolean,
  pressed: Boolean,
  touched: Boolean,
  valueTooltip: ((Float) -> String)?,
) {
  val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
  val vibrantAccent = CleanFrostedGlassPolicy.vibrantAccent(accent, dark)
  val activeLens = pressed || touched
  val morphSpec = if (reducedMotion) snap<Float>() else spring<Float>(dampingRatio = 0.62f, stiffness = Spring.StiffnessMediumLow)
  val lensMorph by animateFloatAsState(if (activeLens) 1f else 0f, morphSpec, label = "crystalSliderLens")
  val glassColors = SliderDefaults.colors(
    thumbColor = Color.Transparent,
    activeTrackColor = Color.Transparent,
    inactiveTrackColor = Color.Transparent,
    disabledActiveTrackColor = Color.Transparent,
    disabledInactiveTrackColor = Color.Transparent,
  )
  Slider(
    value = value,
    onValueChange = onValueChange,
    modifier = modifier,
    enabled = enabled,
    onValueChangeFinished = onValueChangeFinished,
    valueRange = valueRange,
    steps = steps,
    interactionSource = interactionSource,
    colors = glassColors,
    track = { sliderState ->
      SliderDefaults.Track(
        sliderState = sliderState,
        enabled = enabled,
        colors = glassColors,
        modifier = Modifier
          .height(6.dp)
          .crystalSliderTrack(
            fraction = sliderState.coercedValueAsFraction,
            accent = vibrantAccent,
            dark = dark,
            enabled = enabled,
          ),
      )
    },
    thumb = {
      val widthDp = 20f + 6f * lensMorph
      // Fixed slot size prevents Material3 Slider from shrinking/shifting the track on press.
      Box(
        modifier = Modifier.size(width = 26.dp, height = 20.dp),
        contentAlignment = Alignment.Center,
      ) {
        if (valueTooltip != null) {
          SliderDragTooltip(
            visible = activeLens && enabled,
            text = valueTooltip(value),
            modifier = Modifier.layout { measurable, _ ->
              val placeable = measurable.measure(Constraints())
              layout(0, 0) {
                placeable.place(
                  x = -placeable.width / 2,
                  y = -placeable.height - 16.dp.roundToPx(),
                )
              }
            },
          )
        }
        Box(
          modifier = Modifier
            .size(width = widthDp.dp, height = 20.dp)
            .crystalLensThumb(lensMorph = lensMorph, enabled = enabled),
        )
      }
    },
  )
}

private fun Modifier.crystalSliderTrack(
  fraction: Float,
  accent: Color,
  dark: Boolean,
  enabled: Boolean,
): Modifier = drawWithCache {
  val stroke = Stroke(0.75.dp.toPx())
  val radius = size.height / 2f
  val corner = CornerRadius(radius, radius)
  val trackBg = if (dark) {
    Color.White.copy(alpha = if (enabled) 0.15f else 0.08f)
  } else {
    Color(0xFF0F172A).copy(alpha = if (enabled) 0.11f else 0.06f)
  }
  val borderColor = if (dark) Color.White.copy(alpha = 0.14f) else Color(0xFF0F172A).copy(alpha = 0.09f)
  val fillColor = accent.copy(alpha = if (enabled) 0.94f else 0.38f)
  val glossBrush = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.24f), Color.Transparent))
  val fillWidth = size.width * fraction.coerceIn(0f, 1f)
  val fillSize = if (fillWidth > 0f) {
    androidx.compose.ui.geometry.Size(fillWidth.coerceAtLeast(size.height), size.height)
  } else {
    null
  }
  onDrawBehind {
    drawRoundRect(color = trackBg, cornerRadius = corner)
    drawRoundRect(color = borderColor, cornerRadius = corner, style = stroke)
    if (fillSize != null) {
      drawRoundRect(color = fillColor, size = fillSize, cornerRadius = corner)
      drawRoundRect(brush = glossBrush, size = fillSize, cornerRadius = corner)
    }
  }
}

private fun Modifier.crystalLensThumb(lensMorph: Float, enabled: Boolean): Modifier = drawWithCache {
  val shadowTopLeft = Offset(0f, 1.5.dp.toPx())
  val borderStroke = Stroke((0.9f + 0.45f * lensMorph).dp.toPx())
  val radius = size.height / 2f
  val corner = CornerRadius(radius, radius)
  val shadowColor = Color.Black.copy(alpha = if (enabled) (0.22f - 0.08f * lensMorph) else 0.10f)
  val fillAlpha = (if (enabled) 0.98f else 0.55f) * (1f - 0.66f * lensMorph)
  val fillColor = Color.White.copy(alpha = fillAlpha)
  val lensSheen = if (lensMorph > 0.01f) {
    Brush.verticalGradient(
      listOf(
        Color.White.copy(alpha = 0.55f * lensMorph),
        Color.Transparent,
        Color.White.copy(alpha = 0.25f * lensMorph),
      ),
    )
  } else {
    null
  }
  val borderBrush = Brush.verticalGradient(
    listOf(
      Color.White.copy(alpha = 0.92f),
      Color.White.copy(alpha = 0.35f + 0.35f * lensMorph),
    ),
  )
  onDrawBehind {
    drawRoundRect(color = shadowColor, topLeft = shadowTopLeft, size = size, cornerRadius = corner)
    // Solid glossy white at rest; smoothly morphs into a clear crystal magnifying lens when pressed.
    drawRoundRect(color = fillColor, cornerRadius = corner)
    if (lensSheen != null) {
      drawRoundRect(brush = lensSheen, cornerRadius = corner)
    }
    drawRoundRect(brush = borderBrush, cornerRadius = corner, style = borderStroke)
  }
}
