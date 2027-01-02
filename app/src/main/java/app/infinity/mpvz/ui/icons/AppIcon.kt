/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.icons

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.infinity.mpvz.ui.theme.LocalMotionPolicy
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import androidx.compose.material3.Icon as MaterialIcon

@Immutable
class AppIcon(
  private val ltrImageVector: ImageVector,
  private val rtlImageVector: ImageVector? = null,
  val mirrorInRtl: Boolean = false,
) {
  internal fun resolve(isRtl: Boolean): ImageVector = if (isRtl) rtlImageVector ?: ltrImageVector else ltrImageVector

  internal fun hasExplicitRtlSource(): Boolean = rtlImageVector != null
}

@Composable
fun Icon(
  imageVector: AppIcon,
  contentDescription: String?,
  modifier: Modifier = Modifier,
  tint: Color = LocalContentColor.current,
) {
  val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
  val resolvedVector = imageVector.resolve(isRtl)
  val reduceMotion = LocalMotionPolicy.current.reduceMotion

  var lastVector by remember { mutableStateOf(resolvedVector) }
  val morphScale = remember { Animatable(1f) }
  val morphAlpha = remember { Animatable(1f) }
  val morphRotation = remember { Animatable(0f) }

  LaunchedEffect(resolvedVector, reduceMotion) {
    if (resolvedVector != lastVector) {
      lastVector = resolvedVector
      if (!reduceMotion) {
        morphScale.snapTo(0.70f)
        morphAlpha.snapTo(0.35f)
        morphRotation.snapTo(-10f)
        launch {
          morphScale.animateTo(
            1f,
            spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
          )
        }
        launch {
          morphAlpha.animateTo(1f, tween(durationMillis = 160))
        }
        launch {
          morphRotation.animateTo(
            0f,
            spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
          )
        }
      }
    }
  }

  val animatedTint by animateColorAsState(
    targetValue = tint,
    animationSpec = tween(durationMillis = if (reduceMotion) 0 else 180),
    label = "app_icon_tint",
  )

  val mirroredModifier =
    if (isRtl && !imageVector.hasExplicitRtlSource() && imageVector.mirrorInRtl) {
      modifier.scale(scaleX = -1f, scaleY = 1f)
    } else {
      modifier
    }

  MaterialIcon(
    imageVector = resolvedVector,
    contentDescription = contentDescription,
    modifier = mirroredModifier.graphicsLayer {
      scaleX = morphScale.value
      scaleY = morphScale.value
      alpha = morphAlpha.value
      rotationZ = morphRotation.value
    },
    tint = animatedTint,
  )
}

@Composable
fun AnimatedFavoriteIcon(
  isFavorite: Boolean,
  contentDescription: String?,
  activeTint: Color,
  inactiveTint: Color,
  size: Dp = 30.dp,
  modifier: Modifier = Modifier,
  reduceMotion: Boolean = LocalMotionPolicy.current.reduceMotion,
) {
  var previousFavorite by remember { mutableStateOf(isFavorite) }
  val scaleAnim = remember { Animatable(1f) }
  val tiltAnim = remember { Animatable(0f) }
  val burstAnim = remember { Animatable(0f) }
  var showFilled by remember { mutableStateOf(isFavorite) }

  LaunchedEffect(isFavorite, reduceMotion) {
    if (isFavorite != previousFavorite) {
      previousFavorite = isFavorite
      if (reduceMotion) {
        showFilled = isFavorite
        scaleAnim.snapTo(1f)
        tiltAnim.snapTo(0f)
        burstAnim.snapTo(0f)
      } else if (isFavorite) {
        // Tactile anticipation dip -> continuous bouncy spring pop + outward ring & sparkles.
        scaleAnim.animateTo(0.76f, tween(durationMillis = 75, easing = LinearEasing))
        showFilled = true
        burstAnim.snapTo(0f)
        kotlinx.coroutines.coroutineScope {
          launch {
            scaleAnim.animateTo(
              targetValue = 1.24f,
              animationSpec = tween(durationMillis = 120, easing = androidx.compose.animation.core.FastOutSlowInEasing),
            )
            scaleAnim.animateTo(
              targetValue = 1f,
              animationSpec = spring(dampingRatio = 0.44f, stiffness = 460f),
            )
          }
          launch {
            tiltAnim.animateTo(-9f, tween(durationMillis = 95, easing = androidx.compose.animation.core.FastOutSlowInEasing))
            tiltAnim.animateTo(0f, spring(dampingRatio = 0.42f, stiffness = 380f))
          }
          launch {
            burstAnim.animateTo(
              targetValue = 1f,
              animationSpec = tween(durationMillis = 420, easing = androidx.compose.animation.core.FastOutSlowInEasing),
            )
            burstAnim.snapTo(0f)
          }
        }
      } else {
        // Clean, restrained un-favorite settle.
        showFilled = false
        burstAnim.snapTo(0f)
        tiltAnim.snapTo(0f)
        scaleAnim.animateTo(0.84f, tween(durationMillis = 85, easing = LinearEasing))
        scaleAnim.animateTo(1f, spring(dampingRatio = 0.65f, stiffness = 500f))
      }
    } else {
      showFilled = isFavorite
    }
  }

  val burst = burstAnim.value
  val heartFlashColor = Color(0xFFFF4D79)
  val baseTint by animateColorAsState(
    targetValue = if (showFilled) activeTint else inactiveTint,
    animationSpec = tween(durationMillis = if (reduceMotion) 0 else 160),
    label = "favorite_heart_tint",
  )
  // Brief warm rose bloom during the pop so even white hearts visibly light up on favorite.
  val renderedTint = if (burst > 0f && showFilled) {
    val flashWeight = ((1f - burst) * 0.72f).coerceIn(0f, 0.72f)
    androidx.compose.ui.graphics.lerp(baseTint, heartFlashColor, flashWeight)
  } else {
    baseTint
  }

  Box(
    modifier = modifier
      .size(size)
      .graphicsLayer { clip = false },
    contentAlignment = Alignment.Center,
  ) {
    if (burst > 0.001f && burst < 0.999f) {
      Canvas(
        modifier = Modifier
          .size(size)
          .graphicsLayer { clip = false },
      ) {
        val center = Offset(this.size.width / 2f, this.size.height / 2f)
        val maxR = this.size.minDimension * 0.72f
        val ringAlpha = ((1f - burst) * (1f - burst) * 0.75f).coerceIn(0f, 1f)
        if (ringAlpha > 0.01f) {
          val ringR = this.size.minDimension * (0.28f + 0.44f * burst)
          drawCircle(
            color = heartFlashColor.copy(alpha = ringAlpha),
            radius = ringR,
            center = center,
            style = androidx.compose.ui.graphics.drawscope.Stroke(
              width = (2.2.dp.toPx() * (1f - burst * 0.7f)).coerceAtLeast(0.6f),
            ),
          )
        }
        val sparkAlpha = (sin(burst * PI) * 0.92).toFloat().coerceIn(0f, 1f)
        if (sparkAlpha > 0.01f) {
          val sparkCount = 6
          val sparkDist = this.size.minDimension * (0.34f + 0.44f * burst)
          val sparkRadius = (2.0.dp.toPx() * (1f - burst * 0.65f)).coerceAtLeast(0.6f)
          for (i in 0 until sparkCount) {
            val angle = (i * (2.0 * PI / sparkCount)) - (PI / 2.0)
            val sx = center.x + (cos(angle) * sparkDist).toFloat()
            val sy = center.y + (sin(angle) * sparkDist).toFloat()
            val dotColor = if (i % 2 == 0) heartFlashColor else activeTint
            drawCircle(
              color = dotColor.copy(alpha = sparkAlpha),
              radius = sparkRadius.coerceAtMost(maxR),
              center = Offset(sx, sy),
            )
          }
        }
      }
    }

    MaterialIcon(
      imageVector = (if (showFilled) Icons.RoundedFilled.Favorite else Icons.RoundedFilled.FavoriteBorder).resolve(false),
      contentDescription = contentDescription,
      tint = renderedTint,
      modifier = Modifier
        .size(size)
        .graphicsLayer {
          scaleX = scaleAnim.value
          scaleY = scaleAnim.value
          rotationZ = tiltAnim.value
        },
    )
  }
}
