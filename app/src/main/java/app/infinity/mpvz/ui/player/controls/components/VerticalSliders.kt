/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player.controls.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.infinity.mpvz.R
import app.infinity.mpvz.preferences.AppearancePreferences
import app.infinity.mpvz.preferences.PlayerPreferences
import app.infinity.mpvz.preferences.SeekbarStyle
import app.infinity.mpvz.preferences.preference.collectAsState
import app.infinity.mpvz.ui.icons.Icon
import app.infinity.mpvz.ui.icons.Icons
import app.infinity.mpvz.ui.theme.AppShapeScale
import app.infinity.mpvz.ui.theme.spacing
import org.koin.compose.koinInject

fun percentage(
  value: Float,
  range: ClosedFloatingPointRange<Float>,
): Float = ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)

fun percentage(
  value: Int,
  range: ClosedRange<Int>,
): Float = ((value - range.start - 0f) / (range.endInclusive - range.start)).coerceIn(0f, 1f)

@Composable
private fun rememberSeekbarStyle(): Pair<SeekbarStyle, Boolean> {
  val appearance = koinInject<AppearancePreferences>()
  val playerPreferences = koinInject<PlayerPreferences>()
  val style by appearance.seekbarStyle.collectAsState()
  val useWavy by playerPreferences.useWavySeekbar.collectAsState()
  return style to useWavy
}

@Composable
fun VerticalSlider(
  value: Float,
  range: ClosedFloatingPointRange<Float>,
  modifier: Modifier = Modifier,
  overflowValue: Float? = null,
  overflowRange: ClosedFloatingPointRange<Float>? = null,
  colorStart: Color = MaterialTheme.colorScheme.primaryContainer,
  colorEnd: Color = MaterialTheme.colorScheme.primary,
  glassEnabled: Boolean = true,
  seekbarStyle: SeekbarStyle? = null,
  useWavySeekbar: Boolean? = null,
) {
  val coercedValue = value.coerceIn(range)
  val (preferredStyle, preferredWavy) = rememberSeekbarStyle()
  val targetFraction by animateFloatAsState(
    percentage(coercedValue, range),
    animationSpec = spring(dampingRatio = 0.75f, stiffness = 300f),
    label = "vsliderheight",
  )
  val overflowFraction by animateFloatAsState(
    if (overflowRange != null && overflowValue != null) percentage(overflowValue, overflowRange) else 0f,
    label = "vslideroverflowheight",
  )
  VerticalSliderTrack(
    fraction = targetFraction,
    overflowFraction = overflowFraction,
    playedColor = colorEnd,
    unplayedColor = colorEnd.copy(alpha = 0.3f),
    overflowColor = MaterialTheme.colorScheme.errorContainer,
    seekbarStyle = seekbarStyle ?: preferredStyle,
    useWavySeekbar = useWavySeekbar ?: preferredWavy,
    modifier = modifier,
  )
}

@Composable
fun VerticalSlider(
  value: Int,
  range: ClosedRange<Int>,
  modifier: Modifier = Modifier,
  overflowValue: Int? = null,
  overflowRange: ClosedRange<Int>? = null,
  colorStart: Color = MaterialTheme.colorScheme.primaryContainer,
  colorEnd: Color = MaterialTheme.colorScheme.primary,
  glassEnabled: Boolean = true,
  seekbarStyle: SeekbarStyle? = null,
  useWavySeekbar: Boolean? = null,
) {
  val coercedValue = value.coerceIn(range)
  val (preferredStyle, preferredWavy) = rememberSeekbarStyle()
  val targetFraction by animateFloatAsState(
    percentage(coercedValue, range),
    animationSpec = spring(dampingRatio = 0.75f, stiffness = 300f),
    label = "vsliderheight",
  )
  val overflowFraction by animateFloatAsState(
    if (overflowRange != null && overflowValue != null) percentage(overflowValue, overflowRange) else 0f,
    label = "vslideroverflowheight",
  )
  VerticalSliderTrack(
    fraction = targetFraction,
    overflowFraction = overflowFraction,
    playedColor = colorEnd,
    unplayedColor = colorEnd.copy(alpha = 0.3f),
    overflowColor = MaterialTheme.colorScheme.errorContainer,
    seekbarStyle = seekbarStyle ?: preferredStyle,
    useWavySeekbar = useWavySeekbar ?: preferredWavy,
    modifier = modifier,
  )
}

@Composable
private fun VerticalSliderTrack(
  fraction: Float,
  overflowFraction: Float,
  playedColor: Color,
  unplayedColor: Color,
  overflowColor: Color,
  seekbarStyle: SeekbarStyle,
  useWavySeekbar: Boolean,
  modifier: Modifier = Modifier,
) {
  val playable = fraction.coerceIn(0f, 1f)
  Canvas(
    modifier = modifier.height(130.dp).width(32.dp),
  ) {
    val centerX = size.width / 2f
    val fullHeight = size.height
    val filledHeight = fullHeight * playable

    if (seekbarStyle == SeekbarStyle.Wavy) {
      val strokeWidth = 5.dp.toPx()
      val amplitude = if (useWavySeekbar) 4.dp.toPx() else 0f
      val wavelength = 26.dp.toPx()
      val pad = strokeWidth / 2f
      val top = pad
      val bottom = fullHeight - pad
      val path = Path()
      var y = bottom
      path.moveTo(centerX, y)
      while (y > top) {
        y = (y - 2.dp.toPx()).coerceAtLeast(top)
        val phase = (bottom - y) / wavelength * 2f * Math.PI.toFloat()
        path.lineTo(centerX + kotlin.math.sin(phase) * amplitude, y)
      }
      drawPath(
        path = path,
        color = unplayedColor,
        style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
      )
      val fillTop = bottom - (bottom - top) * playable
      clipRect(top = fillTop, bottom = fullHeight) {
        drawPath(
          path = path,
          color = playedColor,
          style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
      }
      if (overflowFraction > 0f) {
        val overflowHeight = fullHeight * overflowFraction.coerceIn(0f, 1f)
        clipRect(top = fullHeight - overflowHeight, bottom = fullHeight) {
          drawPath(
            path = path,
            color = overflowColor,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
          )
        }
      }
      return@Canvas
    }

    val trackWidth =
      when (seekbarStyle) {
        SeekbarStyle.Normal -> 4.dp.toPx()
        SeekbarStyle.Slim -> 8.dp.toPx()
        SeekbarStyle.Standard -> 8.dp.toPx()
        SeekbarStyle.Thick -> 16.dp.toPx()
        SeekbarStyle.Wavy -> 5.dp.toPx()
      }
    val radius = trackWidth / 2f
    val trackLeft = centerX - trackWidth / 2f

    drawRoundRect(
      color = unplayedColor,
      topLeft = Offset(trackLeft, 0f),
      size = Size(trackWidth, fullHeight),
      cornerRadius = CornerRadius(radius, radius),
    )

    val thumbThickness =
      when (seekbarStyle) {
        SeekbarStyle.Thick -> 4.dp.toPx()
        SeekbarStyle.Standard -> 3.dp.toPx()
        else -> 0f
      }
    val thumbWidth =
      when (seekbarStyle) {
        SeekbarStyle.Standard -> 24.dp.toPx()
        SeekbarStyle.Thick -> 16.dp.toPx()
        else -> 0f
      }
    val thumbGapHalf = if (thumbWidth > 0f) (thumbThickness + 10.dp.toPx()) / 2f else 0f
    val thumbY = (fullHeight - filledHeight).coerceIn(0f, fullHeight)
    val gapEnd = (thumbY + thumbGapHalf).coerceIn(0f, fullHeight)
    val fillTop = if (thumbWidth > 0f) gapEnd else fullHeight - filledHeight
    val fillHeight = fullHeight - fillTop
    if (fillHeight > 0f) {
      drawRoundRect(
        color = playedColor,
        topLeft = Offset(trackLeft, fillTop),
        size = Size(trackWidth, fillHeight),
        cornerRadius = CornerRadius(radius, radius),
      )
    }

    when (seekbarStyle) {
      SeekbarStyle.Normal -> {
        drawCircle(
          color = playedColor,
          radius = 7.dp.toPx(),
          center = Offset(centerX, thumbY),
        )
      }
      SeekbarStyle.Standard, SeekbarStyle.Thick -> {
        drawRoundRect(
          color = playedColor,
          topLeft = Offset(centerX - thumbWidth / 2f, thumbY - thumbThickness / 2f),
          size = Size(thumbWidth, thumbThickness),
          cornerRadius = CornerRadius(thumbThickness / 2f, thumbThickness / 2f),
        )
      }
      else -> Unit
    }

    if (overflowFraction > 0f) {
      val overflowHeight = fullHeight * overflowFraction.coerceIn(0f, 1f)
      val overflowTop = fullHeight - overflowHeight
      drawRoundRect(
        color = overflowColor,
        topLeft = Offset(trackLeft, overflowTop),
        size = Size(trackWidth, overflowHeight),
        cornerRadius = CornerRadius(radius, radius),
      )
    }
  }
}

@Composable
fun BrightnessSlider(
  brightness: Float,
  positiveRange: ClosedFloatingPointRange<Float>,
  negativeRange: ClosedFloatingPointRange<Float>,
  modifier: Modifier = Modifier,
) {
  val coercedBrightness = brightness.coerceIn(-negativeRange.endInclusive, positiveRange.endInclusive)
  val percentInt = (coercedBrightness * 100).toInt()
  val percentText = remember(percentInt) { "$percentInt%" }
  val appearance = koinInject<AppearancePreferences>()
  val liquidGlassSurfaces by appearance.liquidGlassSurfaces.collectAsState()
  Surface(
    modifier = modifier.playerGlassPane(enabled = liquidGlassSurfaces, cornerRadius = 24.dp),
    shape = AppShapeScale.extraLarge,
    color = if (liquidGlassSurfaces) Color.Transparent else Color.Black.copy(alpha = 0.5f),
    contentColor = Color.White,
  ) {
    Column(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 16.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small),
    ) {
      Text(
        text = percentText,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center,
        modifier = Modifier.widthIn(min = 40.dp),
      )
      VerticalSlider(
        coercedBrightness.coerceIn(0f, positiveRange.endInclusive),
        positiveRange,
        overflowValue = (-coercedBrightness).coerceIn(0f, negativeRange.endInclusive),
        overflowRange = negativeRange,
        colorStart = MaterialTheme.colorScheme.primaryContainer,
        colorEnd = MaterialTheme.colorScheme.primary,
        glassEnabled = liquidGlassSurfaces,
      )
      Icon(
        when {
          coercedBrightness < 0 -> Icons.RoundedFilled.Brightness6
          percentage(coercedBrightness, positiveRange) <= 0.3f -> Icons.RoundedFilled.BrightnessLow
          percentage(coercedBrightness, positiveRange) <= 0.6f -> Icons.RoundedFilled.BrightnessMedium
          else -> Icons.RoundedFilled.BrightnessHigh
        },
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
      )
    }
  }
}

@Composable
fun VolumeSlider(
  volume: Int,
  volumePercentage: Int,
  mpvVolume: Int,
  range: ClosedRange<Int>,
  boostRange: ClosedRange<Int>?,
  modifier: Modifier = Modifier,
  displayAsPercentage: Boolean = false,
) {
  val percentage = volumePercentage.coerceIn(0, 100)
  val appearance = koinInject<AppearancePreferences>()
  val liquidGlassSurfaces by appearance.liquidGlassSurfaces.collectAsState()
  Surface(
    modifier = modifier.playerGlassPane(enabled = liquidGlassSurfaces, cornerRadius = 24.dp),
    shape = AppShapeScale.extraLarge,
    color = if (liquidGlassSurfaces) Color.Transparent else Color.Black.copy(alpha = 0.5f),
    contentColor = Color.White,
  ) {
    Column(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 16.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small),
    ) {
      val boostVolume = mpvVolume - 100
      val textStr = getVolumeSliderText(volume, mpvVolume, boostVolume, percentage, displayAsPercentage)
      val volumeText = remember(textStr, displayAsPercentage) {
        textStr + if (displayAsPercentage && !textStr.contains('%')) "%" else ""
      }
      Text(
        text = volumeText,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center,
        modifier = Modifier.widthIn(min = 40.dp),
      )
      VerticalSlider(
        if (displayAsPercentage) percentage else volume,
        if (displayAsPercentage) 0..100 else range,
        overflowValue = boostVolume,
        overflowRange = boostRange,
        colorStart = MaterialTheme.colorScheme.primaryContainer,
        colorEnd = MaterialTheme.colorScheme.primary,
        glassEnabled = liquidGlassSurfaces,
      )
      Icon(
        when (percentage) {
          0 -> Icons.RoundedFilled.VolumeOff
          in 0..30 -> Icons.RoundedFilled.VolumeMute
          in 30..60 -> Icons.RoundedFilled.VolumeDown
          in 60..100 -> Icons.RoundedFilled.VolumeUp
          else -> Icons.RoundedFilled.VolumeOff
        },
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
      )
    }
  }
}

@Composable
fun getVolumeSliderText(
  volume: Int,
  mpvVolume: Int,
  boostVolume: Int,
  percentage: Int,
  displayAsPercentage: Boolean,
): String {
  return when {
    mpvVolume == 100 ->
      if (displayAsPercentage) {
        "$percentage"
      } else {
        "$volume"
      }

    mpvVolume > 100 -> {
      if (displayAsPercentage) {
        "${percentage + boostVolume}"
      } else {
        stringResource(R.string.volume_slider_absolute_value, volume + boostVolume)
      }
    }

    else -> {
      if (displayAsPercentage) {
        "$percentage"
      } else {
        "$volume"
      }
    }
  }
}
