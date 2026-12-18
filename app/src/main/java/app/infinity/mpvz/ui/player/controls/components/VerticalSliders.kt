/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player.controls.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.infinity.mpvz.R
import app.infinity.mpvz.preferences.AppearancePreferences
import app.infinity.mpvz.preferences.SeekbarStyle
import app.infinity.mpvz.preferences.preference.collectAsState
import app.infinity.mpvz.ui.icons.AppIcon
import app.infinity.mpvz.ui.icons.Icon
import app.infinity.mpvz.ui.icons.Icons
import org.koin.compose.koinInject

private val LevelPillHeight = 200.dp
private val LevelPillInset = 16.dp
private val LevelPillIconSize = 24.dp
private val LevelPillLabelHeight = 20.dp

fun percentage(
  value: Float,
  range: ClosedFloatingPointRange<Float>,
): Float = ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)

fun percentage(
  value: Int,
  range: ClosedRange<Int>,
): Float = ((value - range.start - 0f) / (range.endInclusive - range.start)).coerceIn(0f, 1f)

@Composable
private fun rememberSeekbarStyle(): SeekbarStyle {
  val appearance = koinInject<AppearancePreferences>()
  val style by appearance.seekbarStyle.collectAsState()
  return style
}

private fun levelPillWidth(style: SeekbarStyle): Dp =
  when (style) {
    SeekbarStyle.Slim -> 40.dp
    SeekbarStyle.Normal -> 44.dp
    SeekbarStyle.Standard -> 52.dp
    SeekbarStyle.Thick -> 64.dp
    SeekbarStyle.Wavy -> 52.dp
  }

@Composable
private fun LevelPill(
  label: String,
  icon: AppIcon,
  level: Float,
  overflow: Float,
  modifier: Modifier = Modifier,
) {
  val appearance = koinInject<AppearancePreferences>()
  val liquidGlassSurfaces by appearance.liquidGlassSurfaces.collectAsState()
  val style = rememberSeekbarStyle()
  val colors = MaterialTheme.colorScheme
  val fillSpring = remember { spring<Float>(dampingRatio = 0.75f, stiffness = 300f) }
  val animatedLevel by animateFloatAsState(level.coerceIn(0f, 1f), fillSpring, label = "level_pill_fill")
  val animatedOverflow by animateFloatAsState(overflow.coerceIn(0f, 1f), fillSpring, label = "level_pill_overflow")
  val covered = maxOf(animatedLevel, animatedOverflow)
  val iconCovered = covered >= ((LevelPillInset + LevelPillIconSize / 2) / LevelPillHeight)
  val labelCovered = covered >= 1f - ((LevelPillInset + LevelPillLabelHeight / 2) / LevelPillHeight)
  val overflowOnTop = animatedOverflow >= animatedLevel
  val iconTint by animateColorAsState(
    when {
      !iconCovered || liquidGlassSurfaces -> Color.White
      overflowOnTop -> colors.onError
      else -> colors.onPrimary
    },
    label = "level_pill_icon",
  )
  val labelColor by animateColorAsState(
    when {
      !labelCovered || liquidGlassSurfaces -> Color.White
      overflowOnTop -> colors.onErrorContainer
      else -> colors.onPrimaryContainer
    },
    label = "level_pill_label",
  )
  val fillBrush =
    remember(colors.primaryContainer, colors.primary, liquidGlassSurfaces) {
      if (liquidGlassSurfaces) {
        Brush.verticalGradient(
          listOf(
            colors.primary.copy(alpha = 0.62f),
            colors.primary.copy(alpha = 0.78f),
            colors.primary.copy(alpha = 0.92f),
          ),
        )
      } else {
        Brush.verticalGradient(listOf(colors.primaryContainer, colors.primary))
      }
    }
  val overflowBrush =
    remember(colors.errorContainer, colors.error, liquidGlassSurfaces) {
      if (liquidGlassSurfaces) {
        Brush.verticalGradient(
          listOf(
            colors.error.copy(alpha = 0.68f),
            colors.error.copy(alpha = 0.84f),
            colors.error.copy(alpha = 0.95f),
          ),
        )
      } else {
        Brush.verticalGradient(listOf(colors.errorContainer, colors.error))
      }
    }
  val baseLabelStyle = MaterialTheme.typography.labelLarge
  val labelStyle =
    remember(baseLabelStyle, liquidGlassSurfaces) {
      baseLabelStyle.copy(
        fontFeatureSettings = "tnum",
        shadow =
          if (liquidGlassSurfaces) {
            Shadow(Color.Black.copy(alpha = 0.45f), Offset(0f, 1f), blurRadius = 6f)
          } else {
            null
          },
      )
    }

  Box(
    modifier =
      modifier
        .width(levelPillWidth(style))
        .height(LevelPillHeight)
        .playerGlassPane(enabled = liquidGlassSurfaces, cornerRadius = 999.dp, drawRim = false),
  ) {
    Box(
      Modifier
        .matchParentSize()
        .drawBehind { drawLevelPillGlass(liquidGlassSurfaces) },
    )
    Box(
      Modifier
        .align(Alignment.BottomCenter)
        .fillMaxWidth()
        .fillMaxHeight(animatedLevel)
        .background(fillBrush)
        .liquidFillCrest(liquidGlassSurfaces),
    )
    if (animatedOverflow > 0f) {
      Box(
        Modifier
          .align(Alignment.BottomCenter)
          .fillMaxWidth()
          .fillMaxHeight(animatedOverflow)
          .background(overflowBrush)
          .liquidFillCrest(liquidGlassSurfaces),
      )
    }
    Text(
      text = label,
      style = labelStyle,
      fontWeight = FontWeight.Bold,
      textAlign = TextAlign.Center,
      color = labelColor,
      maxLines = 1,
      modifier =
        Modifier
          .align(Alignment.TopCenter)
          .padding(top = LevelPillInset)
          .height(LevelPillLabelHeight),
    )
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = iconTint,
      modifier =
        Modifier
          .align(Alignment.BottomCenter)
          .padding(bottom = LevelPillInset)
          .height(LevelPillIconSize)
          .width(LevelPillIconSize),
    )
  }
}

private fun DrawScope.drawLevelPillGlass(glass: Boolean) {
  if (!glass) {
    drawRect(Color.Black.copy(alpha = 0.45f))
    return
  }
  val radius = CornerRadius(size.minDimension / 2f, size.minDimension / 2f)
  drawRoundRect(
    Brush.verticalGradient(
      listOf(Color.Black.copy(alpha = 0.08f), Color.Black.copy(alpha = 0.16f)),
    ),
    cornerRadius = radius,
  )
  drawRoundRect(
    Brush.verticalGradient(
      0f to Color.White.copy(alpha = 0.30f),
      0.16f to Color.White.copy(alpha = 0.10f),
      0.42f to Color.Transparent,
      1f to Color.Black.copy(alpha = 0.08f),
    ),
    cornerRadius = radius,
  )
  drawRoundRect(
    Brush.verticalGradient(
      0f to Color.White.copy(alpha = 0.58f),
      0.35f to Color.White.copy(alpha = 0.14f),
      0.7f to Color.White.copy(alpha = 0.06f),
      1f to Color.Black.copy(alpha = 0.26f),
    ),
    cornerRadius = radius,
    style = Stroke(width = 1.dp.toPx()),
  )
  val glintWidth = size.width * 0.22f
  val glintHeight = size.minDimension * 0.34f
  drawRoundRect(
    Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.16f), Color.Transparent)),
    topLeft = Offset(size.width * 0.16f, size.height * 0.06f),
    size = Size(glintWidth, glintHeight),
    cornerRadius = CornerRadius(glintWidth / 2f, glintWidth / 2f),
  )
}

private fun Modifier.liquidFillCrest(enabled: Boolean): Modifier =
  if (!enabled) {
    this
  } else {
    drawWithContent {
      drawContent()
      val lineHeight = 1.dp.toPx().coerceAtMost(size.height)
      val crestHeight = 12.dp.toPx().coerceAtMost(size.height * 0.45f)
      drawRect(
        Brush.verticalGradient(
          listOf(Color.White.copy(alpha = 0.30f), Color.Transparent),
          startY = 0f,
          endY = crestHeight,
        ),
        size = Size(size.width, crestHeight),
      )
      drawRect(
        Color.White.copy(alpha = 0.42f),
        size = Size(size.width, lineHeight),
      )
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
  LevelPill(
    label = percentText,
    icon =
      when {
        coercedBrightness < 0 -> Icons.RoundedFilled.Brightness6
        percentage(coercedBrightness, positiveRange) <= 0.3f -> Icons.RoundedFilled.BrightnessLow
        percentage(coercedBrightness, positiveRange) <= 0.6f -> Icons.RoundedFilled.BrightnessMedium
        else -> Icons.RoundedFilled.BrightnessHigh
      },
    level = percentage(coercedBrightness.coerceIn(0f, positiveRange.endInclusive), positiveRange),
    overflow = percentage((-coercedBrightness).coerceIn(0f, negativeRange.endInclusive), negativeRange),
    modifier = modifier,
  )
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
  val boostVolume = mpvVolume - 100
  val textStr = getVolumeSliderText(volume, mpvVolume, boostVolume, percentage, displayAsPercentage)
  val volumeText = remember(textStr, displayAsPercentage) {
    textStr + if (displayAsPercentage && !textStr.contains('%')) "%" else ""
  }
  val level =
    percentage(
      if (displayAsPercentage) percentage.toFloat() else volume.coerceIn(range).toFloat(),
      if (displayAsPercentage) 0f..100f else range.start.toFloat()..range.endInclusive.toFloat(),
    )
  val overflow =
    if (boostRange != null) {
      percentage(
        boostVolume.coerceIn(boostRange).toFloat(),
        boostRange.start.toFloat()..boostRange.endInclusive.toFloat(),
      )
    } else {
      0f
    }
  LevelPill(
    label = volumeText,
    icon =
      when (percentage) {
        0 -> Icons.RoundedFilled.VolumeOff
        in 0..30 -> Icons.RoundedFilled.VolumeMute
        in 30..60 -> Icons.RoundedFilled.VolumeDown
        in 60..100 -> Icons.RoundedFilled.VolumeUp
        else -> Icons.RoundedFilled.VolumeOff
      },
    level = level,
    overflow = overflow,
    modifier = modifier,
  )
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
