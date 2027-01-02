/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player.controls.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.infinity.mpvz.preferences.SeekbarStyle
import app.infinity.mpvz.preferences.AppearancePreferences
import app.infinity.mpvz.preferences.preference.collectAsState
import app.infinity.mpvz.ui.player.SkipSegment
import app.infinity.mpvz.ui.player.clip.ClipEditorUiState
import app.infinity.mpvz.ui.player.controls.LocalPlayerButtonsClickEvent
import app.infinity.mpvz.ui.player.visualizer.AudioFeatures
import app.infinity.mpvz.ui.player.visualizer.VisualizerPalette
import app.infinity.mpvz.ui.player.visualizer.WaveVisualizerOverlay
import app.infinity.mpvz.ui.theme.AppMotion
import app.infinity.mpvz.ui.theme.spacing
import app.infinity.mpvz.ui.theme.LocalGlassCustomization
import dev.vivvvek.seeker.Seeker
import dev.vivvvek.seeker.SeekerDefaults
import dev.vivvvek.seeker.Segment
import dev.vivvvek.seeker.rememberSeekerState
import `is`.xyz.mpv.Utils
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.min
import org.koin.compose.koinInject

/** Precomputed, allocation-free drawing data for a single skip segment overlay. */
private data class SkipSegmentOverlay(
  val startFraction: Float,
  val endFraction: Float,
  val fillColor: Color,
  val edgeColor: Color,
)

private fun bufferedEndPx(
  bufferPosition: Float?,
  duration: Float,
  trackWidth: Float,
  playedPx: Float,
): Float {
  if (duration <= 0f || trackWidth <= 0f) {
    return playedPx
  }
  val playedPosition = (playedPx / trackWidth * duration).coerceIn(0f, duration)
  val bufferedUntil = normalizedReadAheadValue(bufferPosition, playedPosition, duration)
  return (bufferedUntil / duration * trackWidth).coerceIn(playedPx, trackWidth)
}

/**
 * Normalizes mpv's absolute `demuxer-cache-time` endpoint for both the visible
 * buffered range and Seeker's read-ahead state. The indicator must never trail
 * the committed playback position or extend beyond the media duration.
 */
private fun normalizedReadAheadValue(
  bufferPosition: Float?,
  playedPosition: Float,
  duration: Float,
): Float {
  if (duration <= 0f) return 0f
  val safePlayedPosition = playedPosition.takeIf { it.isFinite() }?.coerceIn(0f, duration) ?: 0f
  val safeBufferPosition =
    bufferPosition
      ?.takeIf { it.isFinite() && it > 0f }
      ?: safePlayedPosition
  return safeBufferPosition.coerceIn(safePlayedPosition, duration)
}

/** Keeps scrubbing finite and clamped without changing valid seek targets. */
internal fun clampSeekbarPosition(value: Float, duration: Float): Float {
  val safeDuration = duration.takeIf { it.isFinite() && it > 0f } ?: return 0f
  return value.takeIf { it.isFinite() }?.coerceIn(0f, safeDuration) ?: 0f
}

private val segmentDrawPath = ThreadLocal.withInitial { Path() }

/**
 * Draws the linear seekbar as stacked layers instead of assigning one color to
 * each sub-range. Keeping the unplayed track underneath is important: it lets
 * the cache/read-ahead layer terminate with a real rounded cap without leaving
 * transparent wedges at the cap corners. Slim, Standard, Thick and the flattened
 * Wavy style all share this renderer, so their end-cap geometry stays identical.
 */
private fun DrawScope.drawSeekbarTrackSegments(
  segments: List<SeekbarTrackSegment>,
  playedPx: Float,
  bufferedPx: Float,
  centerY: Float,
  trackHeight: Float,
  playedColor: Color,
  bufferedColor: Color,
  unplayedColor: Color,
  skipStartPx: Float = -1f,
  skipEndPx: Float = -1f,
) {
  if (trackHeight <= 0f || size.width <= 0f || segments.isEmpty()) return

  val outerRadius = trackHeight / 2f
  val innerRadius = minOf(2.dp.toPx(), outerRadius)
  val cornerOuter = CornerRadius(outerRadius)
  val cornerInner = CornerRadius(innerRadius)
  val cornerZero = CornerRadius.Zero
  val reusablePath = segmentDrawPath.get() ?: Path().also { segmentDrawPath.set(it) }
  val edgeEpsilon = 0.5f

  fun cornerFor(radius: Float): CornerRadius =
    when {
      radius == outerRadius -> cornerOuter
      radius == innerRadius -> cornerInner
      radius == 0f -> cornerZero
      else -> CornerRadius(radius)
    }

  fun drawPiece(
    startX: Float,
    endX: Float,
    color: Color,
    leftRadius: Float,
    rightRadius: Float,
  ) {
    if (endX - startX < edgeEpsilon) return
    val cLeft = cornerFor(leftRadius)
    val cRight = cornerFor(rightRadius)
    reusablePath.reset()
    reusablePath.addRoundRect(
      androidx.compose.ui.geometry.RoundRect(
        left = startX,
        top = centerY - outerRadius,
        right = endX,
        bottom = centerY + outerRadius,
        topLeftCornerRadius = cLeft,
        bottomLeftCornerRadius = cLeft,
        topRightCornerRadius = cRight,
        bottomRightCornerRadius = cRight,
      ),
    )
    drawPath(reusablePath, color)
  }

  fun segmentLeftRadius(segment: SeekbarTrackSegment): Float =
    if (segment.start <= edgeEpsilon) outerRadius else innerRadius

  fun segmentRightRadius(segment: SeekbarTrackSegment): Float =
    if (segment.end >= size.width - edgeEpsilon) outerRadius else innerRadius

  fun drawRange(
    rangeStart: Float,
    rangeEnd: Float,
    color: Color,
    roundRangeEnd: Boolean = false,
  ) {
    val safeStart = rangeStart.takeIf { it.isFinite() }?.coerceIn(0f, size.width) ?: 0f
    val safeEnd = rangeEnd.takeIf { it.isFinite() }?.coerceIn(safeStart, size.width) ?: safeStart
    if (safeEnd - safeStart < edgeEpsilon) return

    segments.forEach { segment ->
      val pieceStart = maxOf(segment.start, safeStart)
      val pieceEnd = minOf(segment.end, safeEnd)
      if (pieceEnd - pieceStart < edgeEpsilon) return@forEach

      val startsAtSegmentBoundary = pieceStart <= segment.start + edgeEpsilon
      val endsAtSegmentBoundary = pieceEnd >= segment.end - edgeEpsilon
      val leftRadius = if (startsAtSegmentBoundary) segmentLeftRadius(segment) else 0f
      val rightRadius =
        when {
          endsAtSegmentBoundary -> segmentRightRadius(segment)
          roundRangeEnd && pieceEnd >= safeEnd - edgeEpsilon -> outerRadius
          else -> 0f
        }

      drawPiece(pieceStart, pieceEnd, color, leftRadius, rightRadius)
    }
  }

  val hasSkip = skipStartPx >= 0f && skipEndPx > skipStartPx
  // Base pill always owns the true outer shape. Progress and cache are overlays.
  if (hasSkip) {
    if (skipStartPx > 0f) {
      drawRange(0f, skipStartPx, unplayedColor)
    }
    if (skipEndPx < size.width) {
      drawRange(skipEndPx, size.width, unplayedColor)
    }
  } else {
    drawRange(0f, size.width, unplayedColor)
  }

  // Cache/read-ahead gets a rounded terminal cap while the base remains visible
  // underneath its curved corners. This is the piece that was flat previously.
  val bufferStartPx = if (hasSkip) maxOf(playedPx, skipEndPx) else playedPx
  if (bufferedPx > bufferStartPx) {
    drawRange(bufferStartPx, bufferedPx, bufferedColor, roundRangeEnd = true)
  }

  if (playedPx > 0f) {
    drawRange(0f, playedPx, playedColor)
  }
}

private fun normalizeSeekerSegments(
  chapters: List<Segment>,
  duration: Float,
): List<Segment> {
  if (duration <= 0f) return emptyList()

  val validChapters =
    chapters
      .asSequence()
      .filter { chapter -> chapter.start.isFinite() && chapter.start in 0f..duration }
      .sortedBy(Segment::start)
      .distinctBy(Segment::start)
      .toList()

  return when {
    validChapters.isEmpty() -> emptyList()
    validChapters.first().start == 0f -> validChapters
    else -> listOf(Segment.Unspecified) + validChapters
  }
}

@Composable
internal fun SeekbarWithTimers(
  position: Float,
  duration: Float,
  remaining: Float,
  committedPosition: Float = position,
  onValueChange: (Float) -> Unit,
  onValueChangeFinished: (Float) -> Unit,
  onUserInteractionChange: (Boolean) -> Unit = {},
  timersInverted: Pair<Boolean, Boolean>,
  positionTimerOnClick: () -> Unit,
  durationTimerOnCLick: () -> Unit,
  chapters: ImmutableList<Segment>,
  skipSegments: ImmutableList<SkipSegment>,
  paused: Boolean,
  seekbarStyle: SeekbarStyle = SeekbarStyle.Wavy,
  glassTrackEnabled: Boolean = true,
  useWavySeekbar: Boolean = true,
  showWavyVisualizer: Boolean = false,
  waveFeatures: AudioFeatures? = null,
  wavePalette: VisualizerPalette? = null,
  waveVolumeScale: Float = 1f,
  waveSheetOpen: Boolean = false,
  loopStart: Float? = null,
  loopEnd: Float? = null,
  bufferDuration: Float? = null,
  isPortrait: Boolean = false,
  applyHorizontalPadding: Boolean = true,
  timerTextColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
  modifier: Modifier = Modifier,
) {
  val clickEvent = LocalPlayerButtonsClickEvent.current
  var isUserInteracting by remember { mutableStateOf(false) }
  var userPosition by remember { mutableFloatStateOf(position) }
  val interactionCallback by rememberUpdatedState(onUserInteractionChange)
  DisposableEffect(Unit) {
    onDispose {
      if (isUserInteracting) interactionCallback(false)
    }
  }

  // Animated position for smooth transitions
  val animatedPosition = remember { Animatable(position) }
  val scope = rememberCoroutineScope()

  LaunchedEffect(position, isUserInteracting) {
    if (!isUserInteracting && position != animatedPosition.value) {
      // Run the animation directly in this LaunchedEffect body (not via scope.launch).
      // When `position` changes on the next poll, the effect is cancelled and relaunched,
      // which retargets the same Animatable smoothly instead of stacking independent
      // spring coroutines that fight each other and leak work every ~50ms.
      animatedPosition.animateTo(
        targetValue = position,
        animationSpec =
          spring(
            dampingRatio = AppMotion.Spatial.Standard.dampingRatio,
            stiffness = AppMotion.Spatial.Standard.stiffness,
          ),
      )
    }
  }

  if (isPortrait) {
    Column(
      modifier =
        modifier
          .fillMaxWidth()
          .then(if (applyHorizontalPadding) Modifier.padding(horizontal = MaterialTheme.spacing.large) else Modifier),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      SeekbarContent(
        positionProvider = { if (isUserInteracting) userPosition else animatedPosition.value },
        committedPosition = committedPosition,
        duration = duration,
        chapters = chapters,
        skipSegments = skipSegments,
        paused = paused,
        isPortrait = isPortrait,
        isUserInteracting = isUserInteracting,
        seekbarStyle = seekbarStyle,
        useWavySeekbar = useWavySeekbar,
        showWavyVisualizer = showWavyVisualizer,
        waveFeatures = waveFeatures,
        wavePalette = wavePalette,
        waveVolumeScale = waveVolumeScale,
        waveSheetOpen = waveSheetOpen,
        loopStart = loopStart,
        loopEnd = loopEnd,
        bufferDuration = bufferDuration,
        onUserInteractionChange = {
          isUserInteracting = it
          onUserInteractionChange(it)
        },
        onUserPositionChange = { userPosition = it },
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        scope = scope,
        animatedPosition = animatedPosition,
        glassTrackEnabled = glassTrackEnabled,
        modifier = Modifier.fillMaxWidth().height(if (showWavyVisualizer) 64.dp else 44.dp),
      )

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        VideoTimer(
          value = if (isUserInteracting) userPosition else position,
          isInverted = timersInverted.first,
          textColor = timerTextColor,
          onClick = {
            clickEvent()
            positionTimerOnClick()
          },
        )

        VideoTimer(
          value = if (timersInverted.second) -remaining else duration,
          isInverted = timersInverted.second,
          textColor = timerTextColor,
          onClick = {
            clickEvent()
            durationTimerOnCLick()
          },
        )
      }
    }
  } else {
    Row(
      modifier = modifier.height(if (showWavyVisualizer) 64.dp else 48.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      VideoTimer(
        value = if (isUserInteracting) userPosition else position,
        isInverted = timersInverted.first,
        textColor = timerTextColor,
        onClick = {
          clickEvent()
          positionTimerOnClick()
        },
        modifier = Modifier.width(60.dp),
      )

      SeekbarContent(
        positionProvider = { if (isUserInteracting) userPosition else animatedPosition.value },
        committedPosition = committedPosition,
        duration = duration,
        chapters = chapters,
        skipSegments = skipSegments,
        paused = paused,
        isPortrait = isPortrait,
        isUserInteracting = isUserInteracting,
        seekbarStyle = seekbarStyle,
        useWavySeekbar = useWavySeekbar,
        showWavyVisualizer = showWavyVisualizer,
        waveFeatures = waveFeatures,
        wavePalette = wavePalette,
        waveVolumeScale = waveVolumeScale,
        waveSheetOpen = waveSheetOpen,
        loopStart = loopStart,
        loopEnd = loopEnd,
        bufferDuration = bufferDuration,
        onUserInteractionChange = {
          isUserInteracting = it
          onUserInteractionChange(it)
        },
        onUserPositionChange = { userPosition = it },
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        scope = scope,
        animatedPosition = animatedPosition,
        glassTrackEnabled = glassTrackEnabled,
        modifier = Modifier.weight(1f).height(if (showWavyVisualizer) 64.dp else 48.dp),
      )

      VideoTimer(
        value = if (timersInverted.second) -remaining else duration,
        isInverted = timersInverted.second,
        textColor = timerTextColor,
        onClick = {
          clickEvent()
          durationTimerOnCLick()
        },
        modifier = Modifier.width(60.dp),
      )
    }
  }
}

@Composable
private fun SeekbarContent(
  positionProvider: () -> Float,
  committedPosition: Float,
  duration: Float,
  chapters: ImmutableList<Segment>,
  skipSegments: ImmutableList<SkipSegment>,
  paused: Boolean,
  isPortrait: Boolean,
  isUserInteracting: Boolean,
  seekbarStyle: SeekbarStyle,
  glassTrackEnabled: Boolean,
  useWavySeekbar: Boolean,
  showWavyVisualizer: Boolean = false,
  waveFeatures: AudioFeatures? = null,
  wavePalette: VisualizerPalette? = null,
  waveVolumeScale: Float = 1f,
  waveSheetOpen: Boolean = false,
  loopStart: Float?,
  loopEnd: Float?,
  bufferDuration: Float?,
  onUserInteractionChange: (Boolean) -> Unit,
  onUserPositionChange: (Float) -> Unit,
  onValueChange: (Float) -> Unit,
  onValueChangeFinished: (Float) -> Unit,
  scope: kotlinx.coroutines.CoroutineScope,
  animatedPosition: Animatable<Float, *>,
  modifier: Modifier = Modifier,
) {
  val touchAreaHeight = if (isPortrait) 64.dp else 52.dp
  val seekerState = rememberSeekerState()
  val seekerInteractionSource = remember { MutableInteractionSource() }
  val isSeekerPressed by seekerInteractionSource.collectIsPressedAsState()
  val isSeekerDragged by seekerInteractionSource.collectIsDraggedAsState()
  val isVisuallyInteracting = isUserInteracting || isSeekerPressed || isSeekerDragged
  val currentInteractionCallback by rememberUpdatedState(onUserInteractionChange)
  LaunchedEffect(seekerInteractionSource) {
    seekerInteractionSource.interactions.collect { interaction ->
      if (interaction is DragInteraction.Cancel) currentInteractionCallback(false)
    }
  }
  val clipRange by ClipEditorUiState.state.collectAsState()
  val safeDuration = duration.takeIf { it.isFinite() && it > 0f } ?: 0f
  val appearance = koinInject<AppearancePreferences>()
  val liquidGlassSurfaces by appearance.liquidGlassSurfaces.collectAsState()
  val seekerRange = 0f..safeDuration.coerceAtLeast(0.1f)
  val safeCommittedPosition =
    committedPosition
      .takeIf { it.isFinite() }
      ?.coerceIn(seekerRange)
      ?: seekerRange.start
  val currentPos = positionProvider()
  val safeThumbPosition =
    currentPos
      .takeIf { it.isFinite() }
      ?.coerceIn(seekerRange)
      ?: safeCommittedPosition
  val seekerSegments =
    remember(chapters, safeDuration) {
      normalizeSeekerSegments(chapters, safeDuration)
    }
  val overlayTrackHeight =
    when (seekbarStyle) {
      SeekbarStyle.Normal -> 4.dp
      SeekbarStyle.Slim ->
        when {
          isVisuallyInteracting -> 15.dp
          paused -> 6.dp
          else -> 8.dp
        }
      SeekbarStyle.Thick -> 16.dp
      SeekbarStyle.Standard -> 8.dp
      SeekbarStyle.Wavy -> 8.dp
    }
  var latestInteractionPosition by remember { mutableFloatStateOf(currentPos) }

  LaunchedEffect(currentPos, isUserInteracting) {
    if (!isUserInteracting) {
      latestInteractionPosition = currentPos
    }
  }

  // Precompute skip-segment geometry fractions and colors once per (segments, duration)
  // change instead of allocating Color objects and recomputing positions on every Canvas
  // redraw (the overlay redraws on every position tick, ~20x/sec while scrubbing).
  val skipSegmentOverlays =
    remember(skipSegments, duration) {
      if (duration <= 0f || skipSegments.isEmpty()) {
        emptyList()
      } else {
        skipSegments.map { segment ->
          val color = segment.type.accentColor
          SkipSegmentOverlay(
            startFraction = (segment.startSeconds / duration).toFloat().coerceIn(0f, 1f),
            endFraction = (segment.endSeconds / duration).toFloat().coerceIn(0f, 1f),
            fillColor =
              Color(
                red = color.red * 0.74f,
                green = color.green * 0.74f,
                blue = color.blue * 0.74f,
                alpha = 0.42f,
              ),
            edgeColor =
              Color(
                red = color.red * 0.58f,
                green = color.green * 0.58f,
                blue = color.blue * 0.58f,
                alpha = 1f,
              ),
          )
        }
      }
    }

  Box(
    modifier = modifier,
    contentAlignment = Alignment.Center,
  ) {
    val waveSeekbarActive = showWavyVisualizer && waveFeatures != null && wavePalette != null
    if (waveSeekbarActive) {
      val waveTrackHeight = if (seekbarStyle == SeekbarStyle.Wavy) 7.dp else overlayTrackHeight
      WaveVisualizerOverlay(
        palette = wavePalette!!,
        isSheetOpen = waveSheetOpen,
        volumeScale = waveVolumeScale,
        features = waveFeatures!!,
        isPlaying = !paused && !isVisuallyInteracting,
        progressProvider = {
          if (safeDuration > 0f) (positionProvider() / safeDuration).coerceIn(0f, 1f) else 0f
        },
        trackHeight = waveTrackHeight,
        modifier = Modifier.matchParentSize(),
      )
    }
    if (liquidGlassSurfaces && glassTrackEnabled) {
      Box(
        modifier =
          Modifier
            .fillMaxWidth()
            .height(32.dp)
            .playerGlassPane(enabled = true, cornerRadius = 999.dp),
      )
    }
    // Visual seekbar (drawn on top of the glass pill so morphing knobs can cross its borders)
    Box(
      modifier =
        Modifier
          .fillMaxWidth()
          .height(32.dp),
      contentAlignment = Alignment.Center,
    ) {
      when (seekbarStyle) {
        SeekbarStyle.Normal -> {
          NormalSeekbar(
            positionProvider = positionProvider,
            duration = duration,
            chapters = chapters,
            isPaused = paused,
            isScrubbing = isVisuallyInteracting,
            loopStart = loopStart,
            loopEnd = loopEnd,
            bufferDuration = bufferDuration,
          )
        }
        SeekbarStyle.Standard -> {
          StandardSeekbar(
            positionProvider = positionProvider,
            duration = duration,
            chapters = chapters,
            isPaused = paused,
            isScrubbing = isVisuallyInteracting,
            seekbarStyle = SeekbarStyle.Standard,
            interactionSource = seekerInteractionSource,
            glassEnabled = glassTrackEnabled,
            loopStart = loopStart,
            loopEnd = loopEnd,
            bufferDuration = bufferDuration,
          )
        }
        SeekbarStyle.Wavy -> {
          SquigglySeekbar(
            positionProvider = positionProvider,
            duration = duration,
            chapters = chapters,
            isPaused = paused,
            isScrubbing = isVisuallyInteracting,
            useWavySeekbar = useWavySeekbar && !waveSeekbarActive,
            seekbarStyle = SeekbarStyle.Wavy,
            onSeek = { }, // Touch handled by parent
            onSeekFinished = { }, // Touch handled by parent
            loopStart = loopStart,
            loopEnd = loopEnd,
            bufferDuration = bufferDuration,
          )
        }
        SeekbarStyle.Thick -> {
          StandardSeekbar(
            positionProvider = positionProvider,
            duration = duration,
            chapters = chapters,
            isPaused = paused,
            isScrubbing = isVisuallyInteracting,
            seekbarStyle = SeekbarStyle.Thick,
            interactionSource = seekerInteractionSource,
            glassEnabled = glassTrackEnabled,
            loopStart = loopStart,
            loopEnd = loopEnd,
            bufferDuration = bufferDuration,
          )
        }
        SeekbarStyle.Slim -> {
          SlimSeekbar(
            positionProvider = positionProvider,
            duration = duration,
            chapters = chapters,
            isPaused = paused,
            isScrubbing = isVisuallyInteracting,
            glassEnabled = liquidGlassSurfaces,
            loopStart = loopStart,
            loopEnd = loopEnd,
            bufferDuration = bufferDuration,
          )
        }
      }
    }

    Canvas(
      modifier =
        Modifier
          .fillMaxWidth()
          .height(overlayTrackHeight)
          .clip(RoundedCornerShape(percent = 50))
          .align(Alignment.Center),
    ) {
      if (skipSegmentOverlays.isNotEmpty()) {
        val trackHeight = size.height
        val edgeStroke = 2.dp.toPx()
        val minimumMarkerWidth = 2.dp.toPx().coerceAtMost(size.width)
        skipSegmentOverlays.forEach { overlay ->
          val requestedStartX = overlay.startFraction * size.width
          val requestedEndX = overlay.endFraction * size.width
          val markerWidth = maxOf(requestedEndX - requestedStartX, minimumMarkerWidth)
          val startX = requestedStartX.coerceIn(0f, (size.width - markerWidth).coerceAtLeast(0f))
          val endX = (startX + markerWidth).coerceAtMost(size.width)
          drawRect(
            color = overlay.fillColor,
            topLeft = Offset(startX, 0f),
            size = Size(endX - startX, trackHeight),
          )
          drawLine(
            color = overlay.edgeColor,
            start = Offset(startX, 0f),
            end = Offset(startX, trackHeight),
            strokeWidth = edgeStroke,
          )
          drawLine(
            color = overlay.edgeColor,
            start = Offset(endX, 0f),
            end = Offset(endX, trackHeight),
            strokeWidth = edgeStroke,
          )
        }
      }

    }

    val activeClip = clipRange
    val clipEnd = activeClip?.endSeconds
    if (activeClip != null && clipEnd != null && safeDuration > 0f && clipEnd > activeClip.startSeconds) {
      ClipRangeSelection(
        startSeconds = activeClip.startSeconds,
        endSeconds = clipEnd,
        duration = safeDuration,
        color = MaterialTheme.colorScheme.tertiary,
        trackHeight = overlayTrackHeight,
        modifier =
          Modifier
            .fillMaxWidth()
            .height(touchAreaHeight)
            .align(Alignment.Center),
      )
    }

    Seeker(
      state = seekerState,
      value = safeCommittedPosition,
      thumbValue = safeThumbPosition,
      range = seekerRange,
      progressStartPosition = (safeCommittedPosition / seekerRange.endInclusive).coerceIn(0f, 1f),
      readAheadValue =
        normalizedReadAheadValue(
          bufferPosition = bufferDuration,
          playedPosition = safeCommittedPosition,
          duration = safeDuration,
        ).coerceIn(seekerRange),
      segments = seekerSegments,
      enabled = safeDuration > 0f,
      interactionSource = seekerInteractionSource,
      colors =
        SeekerDefaults.seekerColors(
          progressColor = MaterialTheme.colorScheme.primary,
          trackColor = MaterialTheme.colorScheme.primary,
          disabledProgressColor = MaterialTheme.colorScheme.primary,
          disabledTrackColor = MaterialTheme.colorScheme.primary,
          thumbColor = MaterialTheme.colorScheme.primary,
          disabledThumbColor = MaterialTheme.colorScheme.primary,
          readAheadColor = MaterialTheme.colorScheme.primary,
        ),
      dimensions =
        SeekerDefaults.seekerDimensions(
          trackHeight = 0.dp,
          progressHeight = 0.dp,
          thumbRadius = 0.dp,
          gap = 0.dp,
        ),
      onValueChange = { newPosition ->
        val targetPosition = clampSeekbarPosition(newPosition, safeDuration)
        onUserInteractionChange(true)
        latestInteractionPosition = targetPosition
        onUserPositionChange(targetPosition)
        onValueChange(targetPosition)
      },
      onValueChangeFinished = {
        val targetPosition = clampSeekbarPosition(latestInteractionPosition, safeDuration)
        scope.launch {
          animatedPosition.snapTo(targetPosition)
          onUserPositionChange(targetPosition)
          onValueChangeFinished(targetPosition)
          onUserInteractionChange(false)
        }
      },
      modifier =
        Modifier
          .fillMaxWidth()
          .height(touchAreaHeight)
          .graphicsLayer(alpha = 0f),
    )
  }
}

@Composable
private fun ClipRangeSelection(
  startSeconds: Float,
  endSeconds: Float,
  duration: Float,
  color: Color,
  trackHeight: Dp,
  modifier: Modifier = Modifier,
) {
  val targetStart = (startSeconds / duration).coerceIn(0f, 1f)
  val targetEnd = (endSeconds / duration).coerceIn(targetStart, 1f)
  val boundaryMotion = AppMotion.noBounce<Float>(Spring.StiffnessMedium)
  val animatedStart by animateFloatAsState(
    targetValue = targetStart,
    animationSpec = boundaryMotion,
    label = "ClipRangeStart",
  )
  val animatedEnd by animateFloatAsState(
    targetValue = targetEnd,
    animationSpec = boundaryMotion,
    label = "ClipRangeEnd",
  )

  Canvas(
    modifier = modifier,
  ) {
    val startX = animatedStart.coerceIn(0f, 1f) * size.width
    val endX = animatedEnd.coerceIn(animatedStart.coerceIn(0f, 1f), 1f) * size.width
    val selectionWidth = endX - startX
    if (selectionWidth <= 0f || size.height <= 0f) return@Canvas

    val trackHeightPx = trackHeight.toPx().coerceAtMost(size.height)
    val trackTop = (size.height - trackHeightPx) / 2f
    val cornerRadius = CornerRadius(trackHeightPx / 2f)
    val outlineWidth = 1.dp.toPx().coerceAtMost(trackHeightPx / 3f)
    drawRoundRect(
      color = color.copy(alpha = 0.32f),
      topLeft = Offset(startX, trackTop),
      size = Size(selectionWidth, trackHeightPx),
      cornerRadius = cornerRadius,
    )
    drawRoundRect(
      color = color.copy(alpha = 0.86f),
      topLeft = Offset(startX, trackTop),
      size = Size(selectionWidth, trackHeightPx),
      cornerRadius = cornerRadius,
      style = Stroke(width = outlineWidth),
    )

    val guideInset = 2.dp.toPx().coerceAtMost(size.height / 4f)
    val dashLength = 4.dp.toPx()
    val dashGap = 3.dp.toPx()
    val guideStroke = 2.dp.toPx()
    val guideEffect = PathEffect.dashPathEffect(floatArrayOf(dashLength, dashGap))
    fun drawBoundary(markerX: Float) {
      drawLine(
        color = color.copy(alpha = 0.96f),
        start = Offset(markerX, guideInset),
        end = Offset(markerX, size.height - guideInset),
        strokeWidth = guideStroke,
        pathEffect = guideEffect,
        cap = StrokeCap.Round,
      )
    }
    drawBoundary(startX)
    drawBoundary(endX)
  }
}

/**
 * A conventional media timeline with a circular thumb, buffered range, and chapter segments.
 * Renders full width (0..size.width) matching other styles and skip overlay geometry.
 */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawGlassSeekbarCircleKnob(
  center: Offset,
  radius: Float,
  alpha: Float = 1f,
  accentColor: Color = Color.Unspecified,
) {
  val a = alpha.coerceIn(0f, 1f)
  if (radius <= 0.5f || a <= 0.01f) return
  val lightGlass = accentColor != Color.Unspecified && accentColor.luminance() < 0.35f
  val shadowOffset = 1.dp.toPx()
  drawCircle(
    color = Color.Black.copy(alpha = (if (lightGlass) 0.14f else 0.24f) * a),
    radius = radius,
    center = Offset(center.x, center.y + shadowOffset),
  )
  val topY = center.y - radius
  val bottomY = center.y + radius
  val fillColors =
    if (lightGlass) {
      listOf(
        Color.White.copy(alpha = 0.98f * a),
        lerp(Color.White, accentColor, 0.10f).copy(alpha = 0.88f * a),
        Color.White.copy(alpha = 0.95f * a),
      )
    } else {
      listOf(
        Color.White.copy(alpha = 0.96f * a),
        Color.White.copy(alpha = 0.72f * a),
        Color.White.copy(alpha = 0.88f * a),
      )
    }
  val rimColors =
    if (lightGlass) {
      listOf(
        accentColor.copy(alpha = 0.48f * a),
        accentColor.copy(alpha = 0.82f * a),
      )
    } else {
      listOf(
        Color.White.copy(alpha = 0.95f * a),
        Color.White.copy(alpha = 0.42f * a),
      )
    }
  drawCircle(
    brush = Brush.verticalGradient(colors = fillColors, startY = topY, endY = bottomY),
    radius = radius,
    center = center,
  )
  drawCircle(
    brush = Brush.verticalGradient(colors = rimColors, startY = topY, endY = bottomY),
    radius = radius,
    center = center,
    style = Stroke(width = 1.dp.toPx()),
  )
}

internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawGlassSeekbarPillKnob(
  topLeft: Offset,
  size: Size,
  alpha: Float = 1f,
  accentColor: Color = Color.Unspecified,
) {
  val a = alpha.coerceIn(0f, 1f)
  if (size.width <= 0.5f || size.height <= 0.5f || a <= 0.01f) return
  val lightGlass = accentColor != Color.Unspecified && accentColor.luminance() < 0.35f
  val corner = CornerRadius(minOf(size.width, size.height) / 2f)
  val shadowOffset = 1.dp.toPx()
  drawRoundRect(
    color = Color.Black.copy(alpha = (if (lightGlass) 0.14f else 0.24f) * a),
    topLeft = Offset(topLeft.x, topLeft.y + shadowOffset),
    size = size,
    cornerRadius = corner,
  )
  val topY = topLeft.y
  val bottomY = topLeft.y + size.height
  val fillColors =
    if (lightGlass) {
      listOf(
        Color.White.copy(alpha = 0.98f * a),
        lerp(Color.White, accentColor, 0.10f).copy(alpha = 0.88f * a),
        Color.White.copy(alpha = 0.95f * a),
      )
    } else {
      listOf(
        Color.White.copy(alpha = 0.96f * a),
        Color.White.copy(alpha = 0.72f * a),
        Color.White.copy(alpha = 0.88f * a),
      )
    }
  val rimColors =
    if (lightGlass) {
      listOf(
        accentColor.copy(alpha = 0.48f * a),
        accentColor.copy(alpha = 0.82f * a),
      )
    } else {
      listOf(
        Color.White.copy(alpha = 0.95f * a),
        Color.White.copy(alpha = 0.42f * a),
      )
    }
  drawRoundRect(
    brush = Brush.verticalGradient(colors = fillColors, startY = topY, endY = bottomY),
    topLeft = topLeft,
    size = size,
    cornerRadius = corner,
  )
  drawRoundRect(
    brush = Brush.verticalGradient(colors = rimColors, startY = topY, endY = bottomY),
    topLeft = topLeft,
    size = size,
    cornerRadius = corner,
    style = Stroke(width = 0.9.dp.toPx()),
  )
}

private fun lerpF(start: Float, stop: Float, fraction: Float): Float =
  start + (stop - start) * fraction

private fun seekbarMorphSpring() =
  spring<Float>(dampingRatio = 0.72f, stiffness = 420f)

internal fun DrawScope.drawNormalSeekbarMorphKnob(
  center: Offset,
  baseRadius: Float,
  morph: Float,
  glassEnabled: Boolean,
  accentColor: Color,
  alpha: Float = 1f,
) {
  val m = morph.coerceIn(0f, 1f)
  val a = alpha.coerceIn(0f, 1f)
  if (baseRadius <= 0.5f || a <= 0.01f) return
  if (m <= 0.005f) {
    if (glassEnabled) {
      drawGlassSeekbarCircleKnob(center = center, radius = baseRadius, alpha = a, accentColor = accentColor)
    } else {
      drawCircle(color = accentColor.copy(alpha = a), radius = baseRadius, center = center)
    }
    return
  }
  val w = lerpF(baseRadius * 2f, baseRadius * 3.85f, m)
  val h = lerpF(baseRadius * 2f, baseRadius * 2.55f, m)
  val halfW = w / 2f
  val halfH = h / 2f
  val cx =
    if (size.width > w) {
      center.x.coerceIn(halfW, size.width - halfW)
    } else {
      size.width / 2f
    }
  val topLeft = Offset(cx - halfW, center.y - halfH)
  val pillSize = Size(w, h)
  val corner = CornerRadius(halfH, halfH)
  val topY = topLeft.y
  val bottomY = topLeft.y + h
  val lightGlass = glassEnabled && accentColor.luminance() < 0.35f
  val baseColor = if (glassEnabled && !lightGlass) Color.White else accentColor
  val shadowAlpha = lerpF(if (lightGlass) 0.14f else 0.24f, 0f, m) * a
  if (shadowAlpha > 0.005f) {
    val shadowOffset = 1.dp.toPx()
    drawRoundRect(
      color = Color.Black.copy(alpha = shadowAlpha),
      topLeft = Offset(topLeft.x, topLeft.y + shadowOffset),
      size = pillSize,
      cornerRadius = corner,
    )
  }
  val fillColors =
    if (lightGlass) {
      listOf(
        Color.White.copy(alpha = lerpF(0.98f, 0.34f, m) * a),
        Color.White.copy(alpha = lerpF(0.86f, 0.06f, m) * a),
        lerp(Color.White, accentColor, 0.16f).copy(alpha = lerpF(0.94f, 0.16f, m) * a),
      )
    } else {
      listOf(
        baseColor.copy(alpha = lerpF(if (glassEnabled) 0.96f else 1f, 0.24f, m) * a),
        baseColor.copy(alpha = lerpF(if (glassEnabled) 0.72f else 1f, 0.10f, m) * a),
        baseColor.copy(alpha = lerpF(if (glassEnabled) 0.88f else 1f, 0.20f, m) * a),
      )
    }
  val rimColors =
    if (lightGlass) {
      listOf(
        accentColor.copy(alpha = lerpF(0.50f, 0.74f, m) * a),
        accentColor.copy(alpha = lerpF(0.82f, 0.92f, m) * a),
      )
    } else {
      listOf(
        baseColor.copy(alpha = lerpF(0.95f, 0.92f, m) * a),
        baseColor.copy(alpha = lerpF(0.42f, 0.48f, m) * a),
      )
    }
  drawRoundRect(
    brush = Brush.verticalGradient(colors = fillColors, startY = topY, endY = bottomY),
    topLeft = topLeft,
    size = pillSize,
    cornerRadius = corner,
  )
  drawRoundRect(
    brush = Brush.verticalGradient(colors = rimColors, startY = topY, endY = bottomY),
    topLeft = topLeft,
    size = pillSize,
    cornerRadius = corner,
    style = Stroke(width = lerpF(1.0f, 1.25f, m).dp.toPx()),
  )
}

internal fun DrawScope.drawStandardSeekbarMorphKnob(
  centerX: Float,
  centerY: Float,
  baseWidth: Float,
  baseHeight: Float,
  morph: Float,
  glassEnabled: Boolean,
  accentColor: Color,
  alpha: Float = 1f,
) {
  val m = morph.coerceIn(0f, 1f)
  val a = alpha.coerceIn(0f, 1f)
  if (baseWidth <= 0.5f || baseHeight <= 0.5f || a <= 0.01f) return
  val targetW = (baseHeight * 0.62f).coerceAtLeast(baseWidth * 3.0f)
  val targetH = baseHeight * 1.18f
  val w = lerpF(baseWidth, targetW, m)
  val h = lerpF(baseHeight, targetH, m)
  val targetCorner = (targetW * 0.34f).coerceIn(3.5.dp.toPx(), 5.5.dp.toPx())
  val cornerR = lerpF(baseWidth / 2f, targetCorner, m).coerceAtMost(minOf(w, h) / 2f)
  val halfW = w / 2f
  val halfH = h / 2f
  val cx =
    if (size.width > w) {
      centerX.coerceIn(halfW, size.width - halfW)
    } else {
      size.width / 2f
    }
  val topLeft = Offset(cx - halfW, centerY - halfH)
  val rectSize = Size(w, h)
  val corner = CornerRadius(cornerR, cornerR)
  val topY = topLeft.y
  val bottomY = topLeft.y + h
  val lightGlass = glassEnabled && accentColor.luminance() < 0.35f
  val baseColor = if (glassEnabled && !lightGlass) Color.White else accentColor
  val shadowAlpha = lerpF(if (lightGlass) 0.14f else 0.24f, 0f, m) * a
  if (shadowAlpha > 0.005f) {
    val shadowOffset = 1.dp.toPx()
    drawRoundRect(
      color = Color.Black.copy(alpha = shadowAlpha),
      topLeft = Offset(topLeft.x, topLeft.y + shadowOffset),
      size = rectSize,
      cornerRadius = corner,
    )
  }
  val fillColors =
    if (lightGlass) {
      listOf(
        Color.White.copy(alpha = lerpF(0.98f, 0.34f, m) * a),
        Color.White.copy(alpha = lerpF(0.86f, 0.06f, m) * a),
        lerp(Color.White, accentColor, 0.16f).copy(alpha = lerpF(0.94f, 0.16f, m) * a),
      )
    } else {
      listOf(
        baseColor.copy(alpha = lerpF(if (glassEnabled) 0.96f else 1f, 0.24f, m) * a),
        baseColor.copy(alpha = lerpF(if (glassEnabled) 0.72f else 1f, 0.10f, m) * a),
        baseColor.copy(alpha = lerpF(if (glassEnabled) 0.88f else 1f, 0.20f, m) * a),
      )
    }
  val rimColors =
    if (lightGlass) {
      listOf(
        accentColor.copy(alpha = lerpF(0.50f, 0.74f, m) * a),
        accentColor.copy(alpha = lerpF(0.82f, 0.92f, m) * a),
      )
    } else {
      listOf(
        baseColor.copy(alpha = lerpF(0.95f, 0.92f, m) * a),
        baseColor.copy(alpha = lerpF(0.42f, 0.48f, m) * a),
      )
    }
  drawRoundRect(
    brush = Brush.verticalGradient(colors = fillColors, startY = topY, endY = bottomY),
    topLeft = topLeft,
    size = rectSize,
    cornerRadius = corner,
  )
  drawRoundRect(
    brush = Brush.verticalGradient(colors = rimColors, startY = topY, endY = bottomY),
    topLeft = topLeft,
    size = rectSize,
    cornerRadius = corner,
    style = Stroke(width = lerpF(0.9f, 1.25f, m).dp.toPx()),
  )
}

internal fun DrawScope.drawWavySeekbarMorphKnob(
  centerX: Float,
  centerY: Float,
  baseWidth: Float,
  baseHalfHeight: Float,
  morph: Float,
  glassEnabled: Boolean,
  accentColor: Color,
  path: Path,
  alpha: Float = 1f,
) {
  val m = morph.coerceIn(0f, 1f)
  val a = alpha.coerceIn(0f, 1f)
  if (baseWidth <= 0.5f || baseHalfHeight <= 0.5f || a <= 0.01f) return
  if (m <= 0.01f) {
    val halfW = baseWidth / 2f
    val cx = if (size.width > baseWidth) centerX.coerceIn(halfW, size.width - halfW) else size.width / 2f
    if (glassEnabled) {
      drawGlassSeekbarPillKnob(
        topLeft = Offset(cx - halfW, centerY - baseHalfHeight),
        size = Size(baseWidth, baseHalfHeight * 2f),
        alpha = a,
        accentColor = accentColor,
      )
    } else {
      drawLine(
        color = accentColor.copy(alpha = a),
        start = Offset(cx, centerY - baseHalfHeight),
        end = Offset(cx, centerY + baseHalfHeight),
        strokeWidth = baseWidth,
        cap = StrokeCap.Round,
      )
    }
    return
  }

  val halfH = lerpF(baseHalfHeight, baseHalfHeight * 1.24f, m)
  val halfThick = lerpF(baseWidth / 2f, (baseWidth * 0.65f).coerceAtLeast(2.6.dp.toPx()), m)
  val thetaRad = lerpF(0.02f, 0.96f, m)
  val sinT = kotlin.math.sin(thetaRad.toDouble()).toFloat().coerceAtLeast(0.01f)
  val cosT = kotlin.math.cos(thetaRad.toDouble()).toFloat()
  val arcR = halfH / sinT
  val sagitta = arcR * (1f - cosT)
  val minBulge = sagitta + halfThick
  val maxBulge = (size.width - halfThick).coerceAtLeast(minBulge)
  val bulgeX = (centerX + lerpF(0f, 1.5.dp.toPx(), m)).coerceIn(minBulge, maxBulge)
  val arcCenterX = bulgeX - arcR
  val rOut = arcR + halfThick
  val rIn = (arcR - halfThick).coerceAtLeast(1f)
  val thetaDeg = (thetaRad * 180.0 / kotlin.math.PI).toFloat()
  val tipX = arcCenterX + arcR * cosT
  val topTipY = centerY - arcR * sinT
  val botTipY = centerY + arcR * sinT

  path.reset()
  path.arcTo(
    rect = Rect(arcCenterX - rOut, centerY - rOut, arcCenterX + rOut, centerY + rOut),
    startAngleDegrees = -thetaDeg,
    sweepAngleDegrees = 2f * thetaDeg,
    forceMoveTo = true,
  )
  path.arcTo(
    rect = Rect(tipX - halfThick, botTipY - halfThick, tipX + halfThick, botTipY + halfThick),
    startAngleDegrees = thetaDeg,
    sweepAngleDegrees = 180f,
    forceMoveTo = false,
  )
  path.arcTo(
    rect = Rect(arcCenterX - rIn, centerY - rIn, arcCenterX + rIn, centerY + rIn),
    startAngleDegrees = thetaDeg,
    sweepAngleDegrees = -2f * thetaDeg,
    forceMoveTo = false,
  )
  path.arcTo(
    rect = Rect(tipX - halfThick, topTipY - halfThick, tipX + halfThick, topTipY + halfThick),
    startAngleDegrees = 180f - thetaDeg,
    sweepAngleDegrees = 180f,
    forceMoveTo = false,
  )
  path.close()

  val topY = centerY - halfH - halfThick
  val bottomY = centerY + halfH + halfThick
  val lightGlass = glassEnabled && accentColor.luminance() < 0.35f
  val baseColor = if (glassEnabled && !lightGlass) Color.White else accentColor
  val fillColors =
    if (lightGlass) {
      listOf(
        Color.White.copy(alpha = lerpF(0.98f, 0.34f, m) * a),
        Color.White.copy(alpha = lerpF(0.86f, 0.06f, m) * a),
        lerp(Color.White, accentColor, 0.16f).copy(alpha = lerpF(0.94f, 0.16f, m) * a),
      )
    } else {
      listOf(
        baseColor.copy(alpha = lerpF(if (glassEnabled) 0.96f else 1f, 0.24f, m) * a),
        baseColor.copy(alpha = lerpF(if (glassEnabled) 0.72f else 1f, 0.10f, m) * a),
        baseColor.copy(alpha = lerpF(if (glassEnabled) 0.88f else 1f, 0.20f, m) * a),
      )
    }
  val rimColors =
    if (lightGlass) {
      listOf(
        accentColor.copy(alpha = lerpF(0.50f, 0.74f, m) * a),
        accentColor.copy(alpha = lerpF(0.82f, 0.92f, m) * a),
      )
    } else {
      listOf(
        baseColor.copy(alpha = lerpF(0.95f, 0.92f, m) * a),
        baseColor.copy(alpha = lerpF(0.42f, 0.48f, m) * a),
      )
    }
  drawPath(
    path = path,
    brush = Brush.verticalGradient(colors = fillColors, startY = topY, endY = bottomY),
  )
  drawPath(
    path = path,
    brush = Brush.verticalGradient(colors = rimColors, startY = topY, endY = bottomY),
    style =
      Stroke(
        width = lerpF(0.9f, 1.25f, m).dp.toPx(),
        cap = StrokeCap.Round,
        join = StrokeJoin.Round,
      ),
  )
}

internal fun DrawScope.drawThickSeekbarMorphKnob(
  centerX: Float,
  centerY: Float,
  baseWidth: Float,
  baseHeight: Float,
  morph: Float,
  glassEnabled: Boolean,
  accentColor: Color,
  path: Path,
  alpha: Float = 1f,
) {
  val m = morph.coerceIn(0f, 1f)
  val a = alpha.coerceIn(0f, 1f)
  if (baseWidth <= 0.5f || baseHeight <= 0.5f || a <= 0.01f) return

  val topR = lerpF(baseWidth * 0.5f, (baseWidth * 1.45f).coerceAtLeast(5.0.dp.toPx()), m)
  val botR = lerpF(baseWidth * 0.5f, (baseWidth * 0.55f).coerceAtLeast(2.1.dp.toPx()), m)
  val maxR = maxOf(topR, botR)
  val cx =
    if (size.width > maxR * 2f) {
      centerX.coerceIn(maxR, size.width - maxR)
    } else {
      size.width / 2f
    }

  val stemTopY = lerpF(centerY - baseHeight * 0.5f, centerY - baseHeight * 1.45f, m)
  val stemBottomY = lerpF(centerY + baseHeight * 0.5f, centerY + baseHeight * 0.65f, m)
  val topArcCy = (stemTopY + topR).coerceAtMost(stemBottomY - botR - 0.5f)
  val botArcCy = (stemBottomY - botR).coerceAtLeast(topArcCy + 0.5f)

  path.reset()
  path.arcTo(
    rect = Rect(cx - topR, topArcCy - topR, cx + topR, topArcCy + topR),
    startAngleDegrees = 180f,
    sweepAngleDegrees = 180f,
    forceMoveTo = true,
  )
  path.lineTo(cx + botR, botArcCy)
  path.arcTo(
    rect = Rect(cx - botR, botArcCy - botR, cx + botR, botArcCy + botR),
    startAngleDegrees = 0f,
    sweepAngleDegrees = 180f,
    forceMoveTo = false,
  )
  path.close()

  val lightGlass = glassEnabled && accentColor.luminance() < 0.35f
  val baseColor = if (glassEnabled && !lightGlass) Color.White else accentColor
  val fillColors =
    if (lightGlass) {
      listOf(
        Color.White.copy(alpha = lerpF(0.98f, 0.34f, m) * a),
        Color.White.copy(alpha = lerpF(0.86f, 0.06f, m) * a),
        lerp(Color.White, accentColor, 0.16f).copy(alpha = lerpF(0.94f, 0.16f, m) * a),
      )
    } else {
      listOf(
        baseColor.copy(alpha = lerpF(if (glassEnabled) 0.96f else 1f, 0.24f, m) * a),
        baseColor.copy(alpha = lerpF(if (glassEnabled) 0.72f else 1f, 0.10f, m) * a),
        baseColor.copy(alpha = lerpF(if (glassEnabled) 0.88f else 1f, 0.20f, m) * a),
      )
    }
  val rimColors =
    if (lightGlass) {
      listOf(
        accentColor.copy(alpha = lerpF(0.50f, 0.74f, m) * a),
        accentColor.copy(alpha = lerpF(0.82f, 0.92f, m) * a),
      )
    } else {
      listOf(
        baseColor.copy(alpha = lerpF(0.95f, 0.92f, m) * a),
        baseColor.copy(alpha = lerpF(0.42f, 0.48f, m) * a),
      )
    }
  val fillBrush =
    Brush.verticalGradient(
      colors = fillColors,
      startY = stemTopY,
      endY = stemBottomY,
    )
  val strokeBrush =
    Brush.verticalGradient(
      colors = rimColors,
      startY = stemTopY,
      endY = stemBottomY,
    )
  val strokeStyle =
    Stroke(
      width = lerpF(0.9f, 1.3f, m).dp.toPx(),
      cap = StrokeCap.Round,
      join = StrokeJoin.Round,
    )

  drawPath(path = path, brush = fillBrush)
  drawPath(path = path, brush = strokeBrush, style = strokeStyle)
}

internal fun DrawScope.drawSlimGlassFunnelTip(
  playedPx: Float,
  totalWidth: Float,
  centerY: Float,
  height: Float,
  outerRadius: Float,
  accentColor: Color,
  morph: Float,
  funnelPath: Path,
  rimPath: Path,
) {
  val m = morph.coerceIn(0f, 1f)
  if (playedPx <= 1f || height <= 0f) return
  val funnelW = minOf(playedPx, lerpF(18.dp.toPx(), 22.dp.toPx(), m).coerceAtLeast(height * 1.9f))
  val funnelStart = (playedPx - funnelW).coerceAtLeast(0f)
  val overlapStart = (funnelStart - 1.dp.toPx()).coerceAtLeast(0f)
  val flare = lerpF(0f, (height * 0.30f).coerceIn(2.8.dp.toPx(), 4.2.dp.toPx()), m)
  val topAtStart = centerY - outerRadius
  val botAtStart = centerY + outerRadius
  val topAtEnd = centerY - outerRadius - flare
  val botAtEnd = centerY + outerRadius + flare
  val c1x = funnelStart + funnelW * 0.64f
  val c2x = funnelStart + funnelW * 0.90f

  funnelPath.reset()
  funnelPath.moveTo(overlapStart, topAtStart)
  funnelPath.lineTo(funnelStart, topAtStart)
  funnelPath.cubicTo(
    c1x,
    topAtStart,
    c2x,
    lerpF(topAtStart, topAtEnd, 0.28f),
    playedPx,
    topAtEnd,
  )
  funnelPath.lineTo(playedPx, botAtEnd)
  funnelPath.cubicTo(
    c2x,
    lerpF(botAtStart, botAtEnd, 0.28f),
    c1x,
    botAtStart,
    funnelStart,
    botAtStart,
  )
  funnelPath.lineTo(overlapStart, botAtStart)
  funnelPath.close()

  // Seekbar color dissolves smoothly into transparent glass along the curved funnel
  drawPath(
    path = funnelPath,
    brush =
      Brush.horizontalGradient(
        colorStops =
          arrayOf(
            0.00f to accentColor,
            0.28f to accentColor.copy(alpha = lerpF(1f, 0.62f, m)),
            0.58f to accentColor.copy(alpha = lerpF(1f, 0.26f, m)),
            0.84f to accentColor.copy(alpha = lerpF(1f, 0.06f, m)),
            1.00f to accentColor.copy(alpha = lerpF(1f, 0.0f, m)),
          ),
        startX = funnelStart,
        endX = playedPx,
      ),
  )

  // White frosted fade transitions into clear translucent liquid glass
  clipPath(funnelPath) {
    drawRect(
      brush =
        Brush.horizontalGradient(
          colorStops =
            arrayOf(
              0.00f to Color.Transparent,
              0.40f to Color.White.copy(alpha = lerpF(0.22f, 0.08f, m)),
              0.76f to Color.White.copy(alpha = lerpF(0.56f, 0.12f, m)),
              1.00f to Color.White.copy(alpha = lerpF(0.84f, 0.18f, m)),
            ),
          startX = funnelStart,
          endX = playedPx,
        ),
      topLeft = Offset(funnelStart, topAtEnd),
      size = Size(funnelW, botAtEnd - topAtEnd),
    )
  }

  // Luminous curved glass rim along top/bottom funnel walls and flared leading mouth
  rimPath.reset()
  rimPath.moveTo(funnelStart, topAtStart)
  rimPath.cubicTo(
    c1x,
    topAtStart,
    c2x,
    lerpF(topAtStart, topAtEnd, 0.28f),
    playedPx,
    topAtEnd,
  )
  rimPath.lineTo(playedPx, botAtEnd)
  rimPath.cubicTo(
    c2x,
    lerpF(botAtStart, botAtEnd, 0.28f),
    c1x,
    botAtStart,
    funnelStart,
    botAtStart,
  )
  drawPath(
    path = rimPath,
    brush =
      Brush.horizontalGradient(
        colorStops =
          arrayOf(
            0.00f to Color.Transparent,
            0.35f to (if (accentColor.luminance() < 0.35f) lerp(accentColor, Color.White, 0.25f) else Color.White).copy(alpha = 0.46f * m),
            0.85f to (if (accentColor.luminance() < 0.35f) lerp(accentColor, Color.White, 0.16f) else Color.White).copy(alpha = 0.82f * m),
            1.00f to (if (accentColor.luminance() < 0.35f) accentColor else Color.White).copy(alpha = 0.92f * m),
          ),
        startX = funnelStart,
        endX = playedPx,
      ),
    style =
      Stroke(
        width = 1.2.dp.toPx().coerceAtLeast(1f),
        cap = StrokeCap.Round,
        join = StrokeJoin.Round,
      ),
  )
}

@Composable
private fun NormalSeekbar(
  positionProvider: () -> Float,
  duration: Float,
  chapters: ImmutableList<Segment>,
  isPaused: Boolean,
  isScrubbing: Boolean,
  loopStart: Float? = null,
  loopEnd: Float? = null,
  bufferDuration: Float? = null,
  modifier: Modifier = Modifier,
) {
  val primaryColor = MaterialTheme.colorScheme.primary
  val glassEnabled =
    if (androidx.compose.ui.platform.LocalInspectionMode.current) {
      false
    } else {
      koinInject<AppearancePreferences>().liquidGlassSurfaces.collectAsState().value
    }
  val trackHeight by animateDpAsState(
    targetValue = if (isScrubbing) 6.dp else 4.dp,
    animationSpec = spring(dampingRatio = AppMotion.Spatial.Expressive.dampingRatio, stiffness = AppMotion.Spatial.Expressive.stiffness),
    label = "normal_seekbar_height",
  )
  val thumbRadiusDp = 6.5.dp
  val knobMorph by animateFloatAsState(
    targetValue = if (isScrubbing) 1f else 0f,
    animationSpec = seekbarMorphSpring(),
    label = "normal_seekbar_knob_morph",
  )

  val chapterFractions =
    remember(chapters, duration) {
      if (duration <= 0f) {
        FloatArray(0)
      } else {
        chapters
          .mapNotNull {
            val f = it.start / duration
            if (f.isFinite() && f in 0.005f..0.995f) f else null
          }.sorted().toFloatArray()
      }
    }

  Canvas(
    modifier = modifier.fillMaxWidth().height(32.dp),
  ) {
    val totalWidth = size.width
    val centerY = size.height / 2f
    val currentPosition = positionProvider()
    val progress = if (duration > 0f && currentPosition.isFinite()) (currentPosition / duration).coerceIn(0f, 1f) else 0f
    val playedPx = (totalWidth * progress).coerceIn(0f, totalWidth)
    val height = trackHeight.toPx()
    val radius = height / 2f
    val thumbR = thumbRadiusDp.toPx()
    val gapHalf = 1.dp.toPx()

    fun drawSegmentedTrack(startX: Float, endX: Float, color: Color) {
      if (endX <= startX) return
      if (chapterFractions.isEmpty()) {
        drawRoundRect(
          color = color,
          topLeft = Offset(startX, centerY - radius),
          size = Size(endX - startX, height),
          cornerRadius = CornerRadius(radius),
        )
        return
      }

      var currentSegmentStart = startX
      for (i in chapterFractions.indices) {
        val gapCenter = chapterFractions[i] * totalWidth
        if (gapCenter <= startX) continue
        if (gapCenter >= endX) break
        val segEnd = (gapCenter - gapHalf).coerceAtLeast(currentSegmentStart)
        if (segEnd > currentSegmentStart) {
          drawRoundRect(
            color = color,
            topLeft = Offset(currentSegmentStart, centerY - radius),
            size = Size(segEnd - currentSegmentStart, height),
            cornerRadius = CornerRadius(radius),
          )
        }
        currentSegmentStart = (gapCenter + gapHalf).coerceAtMost(endX)
      }
      if (currentSegmentStart < endX) {
        drawRoundRect(
          color = color,
          topLeft = Offset(currentSegmentStart, centerY - radius),
          size = Size(endX - currentSegmentStart, height),
          cornerRadius = CornerRadius(radius),
        )
      }
    }

    // 1. Background unplayed track
    drawSegmentedTrack(0f, totalWidth, primaryColor.copy(alpha = 0.24f))

    // 2. Buffer readahead track. Normal already uses a real round-rect overlay,
    // so its cache endpoint naturally follows the same pill geometry.
    if (bufferDuration != null && bufferDuration > 0f && duration > 0f) {
      val bufferPx = bufferedEndPx(bufferDuration, duration, totalWidth, playedPx)
      if (bufferPx > playedPx) {
        drawSegmentedTrack(playedPx, bufferPx, primaryColor.copy(alpha = 0.45f))
      }
    }

    // 3. Played track
    if (playedPx > 0f) {
      drawSegmentedTrack(0f, playedPx, primaryColor)
    }

    // 4. Circular thumb. Keep the whole circle inside the canvas at 0%/100%; a
    // thumb centred directly on the canvas edge is clipped into a flat semicircle.
    val thumbCenterX =
      if (totalWidth > thumbR * 2f) {
        playedPx.coerceIn(thumbR, totalWidth - thumbR)
      } else {
        totalWidth / 2f
      }
    drawNormalSeekbarMorphKnob(
      center = Offset(thumbCenterX, centerY),
      baseRadius = thumbR,
      morph = knobMorph,
      glassEnabled = glassEnabled,
      accentColor = primaryColor,
    )

    // 5. A-B Loop indicators
    if (loopStart != null || loopEnd != null) {
      val loopColor = Color(0xFFFFB300)
      val markerW = 2.dp.toPx()
      if (loopStart != null && duration > 0f) {
        val px = (loopStart / duration).coerceIn(0f, 1f) * totalWidth
        drawLine(loopColor, Offset(px, centerY - thumbR), Offset(px, centerY + thumbR), markerW)
      }
      if (loopEnd != null && duration > 0f) {
        val px = (loopEnd / duration).coerceIn(0f, 1f) * totalWidth
        drawLine(loopColor, Offset(px, centerY - thumbR), Offset(px, centerY + thumbR), markerW)
      }
      if (loopStart != null && loopEnd != null && duration > 0f) {
        val minPx = (minOf(loopStart, loopEnd) / duration).coerceIn(0f, 1f) * totalWidth
        val maxPx = (maxOf(loopStart, loopEnd) / duration).coerceIn(0f, 1f) * totalWidth
        drawRect(
          color = loopColor.copy(alpha = 0.2f),
          topLeft = Offset(minPx, centerY - thumbR),
          size = Size(maxPx - minPx, thumbR * 2),
        )
      }
    }
  }
}

@Composable
private fun SquigglySeekbar(
  positionProvider: () -> Float,
  duration: Float,
  chapters: ImmutableList<Segment>,
  isPaused: Boolean,
  isScrubbing: Boolean,
  useWavySeekbar: Boolean,
  seekbarStyle: SeekbarStyle,
  onSeek: (Float) -> Unit,
  onSeekFinished: () -> Unit,
  loopStart: Float? = null,
  loopEnd: Float? = null,
  bufferDuration: Float? = null,
  modifier: Modifier = Modifier,
) {
  val primaryColor = MaterialTheme.colorScheme.primary
  val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
  val glassEnabled =
    if (androidx.compose.ui.platform.LocalInspectionMode.current) {
      false
    } else {
      koinInject<AppearancePreferences>().liquidGlassSurfaces.collectAsState().value
    }

  val knobMorph by animateFloatAsState(
    targetValue = if (isScrubbing) 1f else 0f,
    animationSpec = seekbarMorphSpring(),
    label = "wavy_seekbar_knob_morph",
  )
  val arcThumbPath = remember { Path() }

  // Animation state
  var phaseOffset by remember { mutableFloatStateOf(0f) }
  var heightFraction by remember { mutableFloatStateOf(1f) }

  // Wave parameters
  val waveLength = 80f
  val lineAmplitude = if (useWavySeekbar) 6f else 0f
  val phaseSpeed = 10f // px per second
  val transitionPeriods = 1.5f
  val minWaveEndpoint = 0f
  val matchedWaveEndpoint = 1f
  val transitionEnabled = true

  val wavyPath = remember { Path() }
  val chapterFractions =
    remember(chapters, duration) {
      if (duration <= 0f) {
        FloatArray(0)
      } else {
        chapters
          .mapNotNull {
            val f = it.start / duration
            if (f.isFinite() && f in 0f..1f) f else null
          }.toFloatArray()
      }
    }
  val chapterStarts = remember(chapters) { chapters.map(Segment::start) }

  // Animate height fraction based on paused state and scrubbing state
  LaunchedEffect(isPaused, isScrubbing, useWavySeekbar) {
    if (!useWavySeekbar) {
      heightFraction = 0f
      return@LaunchedEffect
    }

    val shouldFlatten = isPaused || isScrubbing
    val targetHeight = if (shouldFlatten) 0f else 1f
    val startDelay = if (shouldFlatten) 0L else 60L

    if (startDelay > 0L) {
      kotlinx.coroutines.delay(startDelay)
    }

    val animator = Animatable(heightFraction)
    animator.animateTo(
      targetValue = targetHeight,
      animationSpec =
        spring(
          dampingRatio = AppMotion.Spatial.Expressive.dampingRatio,
          stiffness = AppMotion.Spatial.Expressive.stiffness,
        ),
    ) {
      heightFraction = value
    }
  }

  // Animate wave movement only when not paused
  LaunchedEffect(isPaused, useWavySeekbar) {
    if (isPaused || !useWavySeekbar) return@LaunchedEffect

    var lastFrameTime = withFrameMillis { it }
    while (isActive) {
      withFrameMillis { frameTimeMillis ->
        val deltaTime = (frameTimeMillis - lastFrameTime) / 1000f
        phaseOffset += deltaTime * phaseSpeed
        phaseOffset %= waveLength
        lastFrameTime = frameTimeMillis
      }
    }
  }

  Canvas(
    modifier =
      modifier
        .fillMaxWidth()
        .height(48.dp),
  ) {
    val currentPosition = positionProvider()
    val strokeWidth = (if (useWavySeekbar) 5.dp else 7.dp).toPx()
    val progress = if (duration > 0f && currentPosition.isFinite()) (currentPosition / duration).coerceIn(0f, 1f) else 0f
    val totalWidth = size.width
    val totalProgressPx = totalWidth * progress
    val centerY = size.height / 2f

    // Calculate wave progress
    val waveProgressPx =
      if (!transitionEnabled || progress > matchedWaveEndpoint) {
        totalWidth * progress
      } else {
        val t = (progress / matchedWaveEndpoint).coerceIn(0f, 1f)
        totalWidth * (minWaveEndpoint + (matchedWaveEndpoint - minWaveEndpoint) * t)
      }

    // Helper function to compute amplitude
    fun computeAmplitude(
      x: Float,
      sign: Float,
    ): Float =
      if (transitionEnabled) {
        val length = transitionPeriods * waveLength
        val coeff = ((waveProgressPx + length / 2f - x) / length).coerceIn(0f, 1f)
        sign * heightFraction * lineAmplitude * coeff
      } else {
        sign * heightFraction * lineAmplitude
      }

    // Build wavy path for played portion
    wavyPath.reset()
    val waveStart = -phaseOffset - waveLength / 2f
    val waveEnd = if (transitionEnabled) totalWidth else waveProgressPx

    wavyPath.moveTo(waveStart, centerY)

    var currentX = waveStart
    var waveSign = 1f
    var currentAmp = computeAmplitude(currentX, waveSign)
    val dist = waveLength / 2f

    while (currentX < waveEnd) {
      waveSign = -waveSign
      val nextX = currentX + dist
      val midX = currentX + dist / 2f
      val nextAmp = computeAmplitude(nextX, waveSign)

      wavyPath.cubicTo(
        midX,
        centerY + currentAmp,
        midX,
        centerY + nextAmp,
        nextX,
        centerY + nextAmp,
      )

      currentAmp = nextAmp
      currentX = nextX
    }

    // Draw path up to progress position using clipping
    val clipTop = lineAmplitude + strokeWidth
    val gapHalf = 1.dp.toPx()
    val disabledAlpha = 77f / 255f
    val bufferColor = primaryColor.copy(alpha = 0.55f)
    val unplayedColor = primaryColor.copy(alpha = disabledAlpha)
    val bufferPx =
      if (bufferDuration != null && bufferDuration > 0f && duration > 0f) {
        bufferedEndPx(bufferDuration, duration, totalWidth, totalProgressPx)
      } else {
        totalProgressPx
      }

    fun drawPathWithGaps(
      startX: Float,
      endX: Float,
      color: Color,
    ) {
      if (endX <= startX) return
      if (duration <= 0f || chapterFractions.isEmpty()) {
        clipRect(
          left = startX,
          top = centerY - clipTop,
          right = endX,
          bottom = centerY + clipTop,
        ) {
          drawPath(
            path = wavyPath,
            color = color,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
          )
        }
        return
      }

      var segmentStart = startX
      for (i in chapterFractions.indices) {
        val gapCenter = chapterFractions[i] * totalWidth
        if (gapCenter < startX) continue
        if (gapCenter > endX) break
        val gapStart = (gapCenter - gapHalf).coerceAtLeast(startX)
        val gapEnd = (gapCenter + gapHalf).coerceAtMost(endX)
        if (gapStart > segmentStart) {
          clipRect(
            left = segmentStart,
            top = centerY - clipTop,
            right = gapStart,
            bottom = centerY + clipTop,
          ) {
            drawPath(
              path = wavyPath,
              color = color,
              style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
            )
          }
        }
        segmentStart = gapEnd
      }
      if (segmentStart < endX) {
        clipRect(
          left = segmentStart,
          top = centerY - clipTop,
          right = endX,
          bottom = centerY + clipTop,
        ) {
          drawPath(
            path = wavyPath,
            color = color,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
          )
        }
      }
    }

    fun waveYAt(x: Float): Float {
      val envelope =
        if (transitionEnabled) {
          val length = transitionPeriods * waveLength
          ((waveProgressPx + length / 2f - x) / length).coerceIn(0f, 1f)
        } else {
          1f
        }
      val phase = (x - waveStart) / waveLength * (2f * kotlin.math.PI.toFloat())
      return centerY + kotlin.math.cos(phase) * heightFraction * lineAmplitude * envelope
    }

    if (heightFraction <= 0.05f) {
      // Flattened Wavy shares the same layered renderer as Slim/Standard/Thick,
      // so the cache endpoint and the physical track ends keep the same radius.
      val segments =
        seekbarTrackSegments(
          chapterStarts = chapterStarts,
          duration = duration,
          trackWidth = totalWidth,
          chapterGapHalf = gapHalf,
        )
      drawSeekbarTrackSegments(
        segments = segments,
        playedPx = totalProgressPx,
        bufferedPx = bufferPx,
        centerY = centerY,
        trackHeight = strokeWidth,
        playedColor = primaryColor,
        bufferedColor = bufferColor,
        unplayedColor = unplayedColor,
      )
    } else {
      // The unplayed path is the base layer, then cache and played are painted on
      // top. Keeping this order allows the rounded cache terminal to reveal the
      // correct unplayed color beneath its curved corners.
      if (transitionEnabled) {
        drawPathWithGaps(0f, totalWidth, unplayedColor)
      } else {
        drawLine(
          color = surfaceVariant.copy(alpha = 0.4f),
          start = Offset(0f, centerY),
          end = Offset(totalWidth, centerY),
          strokeWidth = strokeWidth,
          cap = StrokeCap.Round,
        )
      }

      if (bufferPx > totalProgressPx) {
        drawPathWithGaps(totalProgressPx, bufferPx, bufferColor)

        // clipRect intentionally cuts the path at bufferPx, which makes the cache
        // endpoint flat. Restore a pill cap entirely *inside* the cached range so
        // it remains accurate and does not over-report the buffered position.
        val availableBufferWidth = bufferPx - totalProgressPx
        val capRadius = minOf(strokeWidth / 2f, availableBufferWidth / 2f)
        val nearChapterGap =
          chapterFractions.any { fraction ->
            kotlin.math.abs(fraction * totalWidth - bufferPx) <= gapHalf + capRadius
          }
        if (capRadius > 0.5f && bufferPx < totalWidth - 0.5f && !nearChapterGap) {
          val capCenterX = bufferPx - capRadius
          drawCircle(
            color = bufferColor,
            radius = capRadius,
            center = Offset(capCenterX, waveYAt(capCenterX)),
          )
        }
      }

      drawPathWithGaps(0f, totalProgressPx, primaryColor)

      // A stroked path whose cap is centred on x=0/width loses half of the cap to
      // canvas clipping. Draw the terminal caps *inside* the canvas instead.
      val outerCapRadius = strokeWidth / 2f
      if (totalWidth > outerCapRadius * 2f) {
        val leftCapColor =
          when {
            totalProgressPx > 0.5f -> primaryColor
            bufferPx > 0.5f -> bufferColor
            else -> unplayedColor
          }
        val leftCapX = outerCapRadius
        drawCircle(
          color = leftCapColor,
          radius = outerCapRadius,
          center = Offset(leftCapX, waveYAt(leftCapX)),
        )

        val rightCapColor =
          when {
            totalProgressPx >= totalWidth - 0.5f -> primaryColor
            bufferPx >= totalWidth - 0.5f -> bufferColor
            else -> unplayedColor
          }
        val rightCapX = totalWidth - outerCapRadius
        drawCircle(
          color = rightCapColor,
          radius = outerCapRadius,
          center = Offset(rightCapX, waveYAt(rightCapX)),
        )
      }
    }

    // Vertical Bar Thumb morphing into transparent left-centered arc on seek
    val barHalfHeight = maxOf(lineAmplitude + strokeWidth, 10.dp.toPx())
    val barWidth = 5.dp.toPx()
    if (barHalfHeight > 0.5f) {
      drawWavySeekbarMorphKnob(
        centerX = totalProgressPx,
        centerY = centerY,
        baseWidth = barWidth,
        baseHalfHeight = barHalfHeight,
        morph = knobMorph,
        glassEnabled = glassEnabled,
        accentColor = primaryColor,
        path = arcThumbPath,
      )
    }

    // A-B Loop Indicators for SquigglySeekbar
    if (loopStart != null || loopEnd != null) {
      val loopColor = Color(0xFFFFB300)
      val markerWidth = 2.dp.toPx()

      if (loopStart != null && duration > 0f) {
        val startPx = (loopStart / duration).coerceIn(0f, 1f) * totalWidth
        drawLine(
          color = loopColor,
          start = Offset(startPx, centerY - maxOf(lineAmplitude, strokeWidth)),
          end = Offset(startPx, centerY + maxOf(lineAmplitude, strokeWidth)),
          strokeWidth = markerWidth,
        )
      }

      if (loopEnd != null && duration > 0f) {
        val endPx = (loopEnd / duration).coerceIn(0f, 1f) * totalWidth
        drawLine(
          color = loopColor,
          start = Offset(endPx, centerY - maxOf(lineAmplitude, strokeWidth)),
          end = Offset(endPx, centerY + maxOf(lineAmplitude, strokeWidth)),
          strokeWidth = markerWidth,
        )
      }

      if (loopStart != null && loopEnd != null && duration > 0f) {
        val minPx = (minOf(loopStart, loopEnd) / duration).coerceIn(0f, 1f) * totalWidth
        val maxPx = (maxOf(loopStart, loopEnd) / duration).coerceIn(0f, 1f) * totalWidth
        drawRect(
          color = loopColor.copy(alpha = 0.2f),
          topLeft = Offset(minPx, centerY - maxOf(lineAmplitude, strokeWidth)),
          size = Size(maxPx - minPx, maxOf(lineAmplitude, strokeWidth) * 2),
        )
      }
    }
  }
}

private fun DrawScope.drawSlimGlassLeadingFade(
  playedPx: Float,
  totalWidth: Float,
  centerY: Float,
  height: Float,
  outerRadius: Float,
  clipPath: Path,
) {
  if (playedPx <= 1f || height <= 0f) return
  val fadeWidth = minOf(playedPx, 24.dp.toPx().coerceAtLeast(height * 2.2f))
  val fadeStart = (playedPx - fadeWidth).coerceAtLeast(0f)
  val rightRadius = if (playedPx >= totalWidth - 0.5f) outerRadius else 0f

  clipPath.reset()
  clipPath.addRoundRect(
    androidx.compose.ui.geometry.RoundRect(
      left = 0f,
      top = centerY - outerRadius,
      right = playedPx,
      bottom = centerY + outerRadius,
      topLeftCornerRadius = CornerRadius(outerRadius),
      bottomLeftCornerRadius = CornerRadius(outerRadius),
      topRightCornerRadius = CornerRadius(rightRadius),
      bottomRightCornerRadius = CornerRadius(rightRadius),
    ),
  )

  clipPath(clipPath) {
    // Luminous frosted glass tip fading smoothly leftward into the solid played bar
    drawRect(
      brush =
        Brush.horizontalGradient(
          colorStops =
            arrayOf(
              0.00f to Color.Transparent,
              0.42f to Color.White.copy(alpha = 0.22f),
              0.78f to Color.White.copy(alpha = 0.56f),
              1.00f to Color.White.copy(alpha = 0.84f),
            ),
          startX = fadeStart,
          endX = playedPx,
        ),
      topLeft = Offset(fadeStart, centerY - outerRadius),
      size = Size(fadeWidth, height),
    )
    // Curved top specular glass sheen fading into the solid line
    drawRect(
      brush =
        Brush.horizontalGradient(
          colorStops =
            arrayOf(
              0.00f to Color.Transparent,
              0.50f to Color.White.copy(alpha = 0.28f),
              1.00f to Color.White.copy(alpha = 0.68f),
            ),
          startX = fadeStart,
          endX = playedPx,
        ),
      topLeft = Offset(fadeStart, centerY - outerRadius),
      size = Size(fadeWidth, height * 0.46f),
    )
    // Subtle refractive bottom rim near the tip
    val rimH = 1.dp.toPx().coerceAtLeast(1f)
    drawRect(
      brush =
        Brush.horizontalGradient(
          colorStops =
            arrayOf(
              0.00f to Color.Transparent,
              0.60f to Color.White.copy(alpha = 0.16f),
              1.00f to Color.White.copy(alpha = 0.42f),
            ),
          startX = fadeStart,
          endX = playedPx,
        ),
      topLeft = Offset(fadeStart, centerY + outerRadius - rimH),
      size = Size(fadeWidth, rimH),
    )
    if (playedPx < totalWidth - 0.5f) {
      val edgeW = 1.2.dp.toPx().coerceAtLeast(1f)
      drawLine(
        color = Color.White.copy(alpha = 0.82f),
        start = Offset(playedPx - edgeW * 0.5f, centerY - outerRadius),
        end = Offset(playedPx - edgeW * 0.5f, centerY + outerRadius),
        strokeWidth = edgeW,
      )
    }
  }
}

@Composable
private fun SlimSeekbar(
  positionProvider: () -> Float,
  duration: Float,
  chapters: ImmutableList<Segment>,
  isPaused: Boolean,
  isScrubbing: Boolean,
  glassEnabled: Boolean = true,
  loopStart: Float? = null,
  loopEnd: Float? = null,
  bufferDuration: Float? = null,
  modifier: Modifier = Modifier,
) {
  val primaryColor = MaterialTheme.colorScheme.primary

  // Height breathes like other seekbars:
  //   paused  → 7dp  (relaxed/thin)
  //   playing → 10dp (normal)
  //   pressed → 20dp (expanded)
  val trackHeight by animateDpAsState(
    targetValue =
      when {
        isScrubbing -> 15.dp
        isPaused -> 6.dp
        else -> 8.dp
      },
    animationSpec =
      when {
        isScrubbing -> spring(stiffness = 500f, dampingRatio = 0.75f)
        else ->
          spring(
            dampingRatio = AppMotion.Spatial.Expressive.dampingRatio,
            stiffness = AppMotion.Spatial.Expressive.stiffness,
          )
      },
    label = "slim_seekbar_height",
  )

  // Chapter gap widens when pressed so segments look clearly distinct
  val chapterGapHalfDp by animateDpAsState(
    targetValue = if (isScrubbing) 2.dp else 1.5.dp,
    animationSpec =
      spring(
        dampingRatio = AppMotion.Spatial.Standard.dampingRatio,
        stiffness = AppMotion.Spatial.Standard.stiffness,
      ),
    label = "slim_chapter_gap",
  )

  // Colors stay constant — only height changes on press
  val playedColor = primaryColor
  val unplayedColor = primaryColor.copy(alpha = 0.3f)

  val chapterStarts = remember(chapters) { chapters.map(Segment::start) }
  val glassFadeClipPath = remember { Path() }
  val funnelRimPath = remember { Path() }
  val knobMorph by animateFloatAsState(
    targetValue = if (isScrubbing) 1f else 0f,
    animationSpec = seekbarMorphSpring(),
    label = "slim_seekbar_knob_morph",
  )

  Canvas(modifier = modifier.fillMaxWidth().height(48.dp)) {
    val currentPosition = positionProvider()
    val progress = if (duration > 0f && currentPosition.isFinite()) (currentPosition / duration).coerceIn(0f, 1f) else 0f
    val totalWidth = size.width
    val playedPx = totalWidth * progress
    val centerY = size.height / 2f
    val height = trackHeight.toPx()
    val outerRadius = height / 2f // full pill for track ends
    val gapHalf = chapterGapHalfDp.toPx()

    val segments =
      seekbarTrackSegments(
        chapterStarts = chapterStarts,
        duration = duration,
        trackWidth = totalWidth,
        chapterGapHalf = gapHalf,
      )

    val bufferPx =
      bufferedEndPx(bufferDuration, duration, totalWidth, playedPx)

    val funnelW =
      if (knobMorph > 0.005f) {
        minOf(playedPx, lerpF(18.dp.toPx(), 22.dp.toPx(), knobMorph).coerceAtLeast(height * 1.9f))
      } else {
        0f
      }
    val showSlimGlassFunnel = glassEnabled && knobMorph > 0.005f
    val solidPlayedPx = if (showSlimGlassFunnel) (playedPx - funnelW).coerceAtLeast(0f) else playedPx

    drawSeekbarTrackSegments(
      segments = segments,
      playedPx = solidPlayedPx,
      bufferedPx = bufferPx,
      centerY = centerY,
      trackHeight = height,
      playedColor = playedColor,
      bufferedColor = primaryColor.copy(alpha = 0.55f),
      unplayedColor = unplayedColor,
      skipStartPx = if (showSlimGlassFunnel) solidPlayedPx else -1f,
      skipEndPx = if (showSlimGlassFunnel) playedPx else -1f,
    )

    if (playedPx > 0f) {
      if (showSlimGlassFunnel) {
        drawSlimGlassFunnelTip(
          playedPx = playedPx,
          totalWidth = totalWidth,
          centerY = centerY,
          height = height,
          outerRadius = outerRadius,
          accentColor = playedColor,
          morph = knobMorph,
          funnelPath = glassFadeClipPath,
          rimPath = funnelRimPath,
        )
      } else if (glassEnabled) {
        drawSlimGlassLeadingFade(
          playedPx = playedPx,
          totalWidth = totalWidth,
          centerY = centerY,
          height = height,
          outerRadius = outerRadius,
          clipPath = glassFadeClipPath,
        )
      }
    }

    // A-B loop markers
    if (loopStart != null || loopEnd != null) {
      val loopColor = Color(0xFFFFB300)
      val markerW = 2.dp.toPx()
      if (loopStart != null && duration > 0f) {
        val px = (loopStart / duration).coerceIn(0f, 1f) * totalWidth
        drawLine(loopColor, Offset(px, centerY - outerRadius), Offset(px, centerY + outerRadius), markerW)
      }
      if (loopEnd != null && duration > 0f) {
        val px = (loopEnd / duration).coerceIn(0f, 1f) * totalWidth
        drawLine(loopColor, Offset(px, centerY - outerRadius), Offset(px, centerY + outerRadius), markerW)
      }
      if (loopStart != null && loopEnd != null && duration > 0f) {
        val minPx = (minOf(loopStart, loopEnd) / duration).coerceIn(0f, 1f) * totalWidth
        val maxPx = (maxOf(loopStart, loopEnd) / duration).coerceIn(0f, 1f) * totalWidth
        drawRect(
          color = loopColor.copy(alpha = 0.2f),
          topLeft = Offset(minPx, centerY - outerRadius),
          size = Size(maxPx - minPx, height),
        )
      }
    }
  }
}

@Composable
fun SeekbarStylePreview(
  style: SeekbarStyle,
  progress: Float = 0.38f,
  useWavySeekbar: Boolean = true,
  isScrubbing: Boolean = false,
  modifier: Modifier = Modifier,
) {
  val primaryColor = MaterialTheme.colorScheme.primary
  val glassEnabled =
    if (androidx.compose.ui.platform.LocalInspectionMode.current) {
      false
    } else {
      koinInject<AppearancePreferences>().liquidGlassSurfaces.collectAsState().value
    }
  val previewProgress = progress
  val knobMorph by animateFloatAsState(
    targetValue = if (isScrubbing) 1f else 0f,
    animationSpec = seekbarMorphSpring(),
    label = "preview_seekbar_knob_morph",
  )

  val slimPath = remember { Path() }
  val morphPath = remember { Path() }

  if (style == SeekbarStyle.Wavy) {
    SquigglySeekbar(
      positionProvider = { previewProgress * 100f },
      duration = 100f,
      chapters = persistentListOf(),
      isPaused = false,
      isScrubbing = isScrubbing,
      useWavySeekbar = useWavySeekbar,
      seekbarStyle = SeekbarStyle.Wavy,
      onSeek = {},
      onSeekFinished = {},
      modifier = modifier,
    )
  } else {
    Canvas(modifier = modifier.fillMaxWidth().height(36.dp)) {
      val playedPx = size.width * previewProgress
      val centerY = size.height / 2f

      when (style) {
        SeekbarStyle.Normal -> {
          val trackHeight = 4.dp.toPx()
          val thumbRadius = 7.dp.toPx()
          drawRoundRect(
            color = primaryColor.copy(alpha = 0.24f),
            topLeft = Offset(0f, centerY - trackHeight / 2f),
            size = Size(size.width, trackHeight),
            cornerRadius = CornerRadius(trackHeight / 2f),
          )
          drawRoundRect(
            color = primaryColor,
            topLeft = Offset(0f, centerY - trackHeight / 2f),
            size = Size(playedPx, trackHeight),
            cornerRadius = CornerRadius(trackHeight / 2f),
          )
          val thumbCenterX =
            if (size.width > thumbRadius * 2f) {
              playedPx.coerceIn(thumbRadius, size.width - thumbRadius)
            } else {
              size.width / 2f
            }
          drawNormalSeekbarMorphKnob(
            center = Offset(thumbCenterX, centerY),
            baseRadius = thumbRadius,
            morph = knobMorph,
            glassEnabled = glassEnabled,
            accentColor = primaryColor,
          )
        }
        SeekbarStyle.Slim -> {
          val height = 10.dp.toPx()
          val radius = height / 2f
          val unplayedSlimColor = primaryColor.copy(alpha = 0.3f)
          if (knobMorph > 0.005f && playedPx > 0f) {
            if (playedPx < size.width - 0.5f) {
              slimPath.reset()
              slimPath.addRoundRect(
                androidx.compose.ui.geometry.RoundRect(
                  left = playedPx,
                  top = centerY - radius,
                  right = size.width,
                  bottom = centerY + radius,
                  topLeftCornerRadius = CornerRadius.Zero,
                  bottomLeftCornerRadius = CornerRadius.Zero,
                  topRightCornerRadius = CornerRadius(radius),
                  bottomRightCornerRadius = CornerRadius(radius),
                ),
              )
              drawPath(slimPath, unplayedSlimColor)
            }
          } else {
            drawRoundRect(
              color = unplayedSlimColor,
              topLeft = Offset(0f, centerY - radius),
              size = Size(size.width, height),
              cornerRadius = CornerRadius(radius),
            )
          }
          if (playedPx > 0f) {
            val funnelW =
              if (knobMorph > 0.005f) {
                minOf(playedPx, lerpF(18.dp.toPx(), 22.dp.toPx(), knobMorph).coerceAtLeast(height * 1.9f))
              } else {
                0f
              }
            val solidRight = if (knobMorph > 0.005f) (playedPx - funnelW).coerceAtLeast(0f) else playedPx
            if (solidRight > 0f) {
              val rightR = if (solidRight >= size.width - 0.5f) radius else 0f
              slimPath.reset()
              slimPath.addRoundRect(
                androidx.compose.ui.geometry.RoundRect(
                  left = 0f,
                  top = centerY - radius,
                  right = solidRight,
                  bottom = centerY + radius,
                  topLeftCornerRadius = CornerRadius(radius),
                  bottomLeftCornerRadius = CornerRadius(radius),
                  topRightCornerRadius = CornerRadius(rightR),
                  bottomRightCornerRadius = CornerRadius(rightR),
                ),
              )
              drawPath(slimPath, primaryColor)
            }
            if (knobMorph > 0.005f) {
              drawSlimGlassFunnelTip(
                playedPx = playedPx,
                totalWidth = size.width,
                centerY = centerY,
                height = height,
                outerRadius = radius,
                accentColor = primaryColor,
                morph = knobMorph,
                funnelPath = slimPath,
                rimPath = morphPath,
              )
            } else if (glassEnabled) {
              drawSlimGlassLeadingFade(
                playedPx = playedPx,
                totalWidth = size.width,
                centerY = centerY,
                height = height,
                outerRadius = radius,
                clipPath = slimPath,
              )
            }
          }
        }
        SeekbarStyle.Standard -> {
          val height = 8.dp.toPx()
          val radius = height / 2f
          val thumbW = 3.dp.toPx()
          val gapHalf = (thumbW + 10.dp.toPx()) / 2f
          val thumbStart = (playedPx - gapHalf).coerceIn(0f, size.width)
          val thumbEnd = (playedPx + gapHalf).coerceIn(0f, size.width)
          drawRoundRect(
            color = primaryColor.copy(alpha = 0.3f),
            topLeft = Offset(thumbEnd, centerY - radius),
            size = Size((size.width - thumbEnd).coerceAtLeast(0f), height),
            cornerRadius = CornerRadius(radius),
          )
          if (thumbStart > 0f) {
            drawRoundRect(
              color = primaryColor,
              topLeft = Offset(0f, centerY - radius),
              size = Size(thumbStart, height),
              cornerRadius = CornerRadius(radius),
            )
          }
          val thumbHalfH = 12.dp.toPx()
          val thumbLeft =
            (playedPx - thumbW / 2f)
              .coerceIn(0f, (size.width - thumbW).coerceAtLeast(0f))
          if (knobMorph > 0.005f) {
            drawStandardSeekbarMorphKnob(
              centerX = playedPx,
              centerY = centerY,
              baseWidth = thumbW,
              baseHeight = thumbHalfH * 2f,
              morph = knobMorph,
              glassEnabled = glassEnabled,
              accentColor = primaryColor,
            )
          } else if (glassEnabled) {
            drawGlassSeekbarPillKnob(
              topLeft = Offset(thumbLeft, centerY - thumbHalfH),
              size = Size(thumbW, thumbHalfH * 2),
              accentColor = primaryColor,
            )
          } else {
            drawRoundRect(
              color = primaryColor,
              topLeft = Offset(thumbLeft, centerY - thumbHalfH),
              size = Size(thumbW, thumbHalfH * 2),
              cornerRadius = CornerRadius(thumbW / 2f),
            )
          }
        }
        SeekbarStyle.Thick -> {
          val height = 16.dp.toPx()
          val radius = height / 2f
          val thumbW = 4.dp.toPx()
          val gapHalf = (thumbW + 18.dp.toPx()) / 2f
          val thumbStart = (playedPx - gapHalf).coerceIn(0f, size.width)
          val thumbEnd = (playedPx + gapHalf).coerceIn(0f, size.width)
          drawRoundRect(
            color = primaryColor.copy(alpha = 0.3f),
            topLeft = Offset(thumbEnd, centerY - radius),
            size = Size((size.width - thumbEnd).coerceAtLeast(0f), height),
            cornerRadius = CornerRadius(radius),
          )
          if (thumbStart > 0f) {
            drawRoundRect(
              color = primaryColor,
              topLeft = Offset(0f, centerY - radius),
              size = Size(thumbStart, height),
              cornerRadius = CornerRadius(radius),
            )
          }
          val thumbLeft =
            (playedPx - thumbW / 2f)
              .coerceIn(0f, (size.width - thumbW).coerceAtLeast(0f))
          if (knobMorph > 0.005f) {
            drawThickSeekbarMorphKnob(
              centerX = playedPx,
              centerY = centerY,
              baseWidth = thumbW,
              baseHeight = height,
              morph = knobMorph,
              glassEnabled = glassEnabled,
              accentColor = primaryColor,
              path = morphPath,
            )
          } else if (glassEnabled) {
            drawGlassSeekbarPillKnob(
              topLeft = Offset(thumbLeft, centerY - radius),
              size = Size(thumbW, height),
              accentColor = primaryColor,
            )
          } else {
            drawRoundRect(
              color = primaryColor,
              topLeft = Offset(thumbLeft, centerY - radius),
              size = Size(thumbW, height),
              cornerRadius = CornerRadius(thumbW / 2f),
            )
          }
        }
        SeekbarStyle.Wavy -> {
          // Handled in parent branch
        }
      }
    }
  }
}

@Composable
fun SeekbarStyleLivePreview(
  style: SeekbarStyle,
  useWavySeekbar: Boolean = true,
  progress: Float? = null,
  onProgressChange: ((Float) -> Unit)? = null,
  onDragStateChange: ((Boolean) -> Unit)? = null,
  modifier: Modifier = Modifier,
) {
  var localProgress by remember(style) { mutableFloatStateOf(progress ?: 0.62f) }
  var isDragging by remember(style) { mutableStateOf(false) }
  val currentProgress = progress ?: localProgress
  val updateProgress =
    rememberUpdatedState<(Float) -> Unit> { next ->
      val clamped = next.coerceIn(0f, 1f)
      localProgress = clamped
      onProgressChange?.invoke(clamped)
    }
  val updateDragState = rememberUpdatedState(onDragStateChange)
  SeekbarStylePreview(
    style = style,
    progress = currentProgress,
    useWavySeekbar = useWavySeekbar,
    isScrubbing = isDragging,
    modifier = modifier.pointerInput(style) {
      awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        down.consume()
        isDragging = true
        updateDragState.value?.invoke(true)
        if (size.width > 0) {
          updateProgress.value(down.position.x / size.width.toFloat())
        }
        try {
          while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (change.changedToUpIgnoreConsumed() || !change.pressed) {
              change.consume()
              break
            }
            change.consume()
            if (size.width > 0) {
              updateProgress.value(change.position.x / size.width.toFloat())
            }
          }
        } finally {
          isDragging = false
          updateDragState.value?.invoke(false)
        }
      }
    },
  )
}

@Composable
fun VideoTimer(
  value: Float,
  isInverted: Boolean,
  modifier: Modifier = Modifier,
  textColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
  onClick: () -> Unit = {},
) {
  val seconds = value.toInt()
  val timeText = remember(seconds, isInverted) { Utils.prettyTime(seconds, isInverted) }
  val interactionSource = remember { MutableInteractionSource() }
  Text(
    modifier =
      modifier
        .clickable(
          interactionSource = interactionSource,
          indication = ripple(),
          onClick = onClick,
        ).padding(horizontal = 4.dp)
        .wrapContentHeight(Alignment.CenterVertically),
    text = timeText,
    color = textColor,
    textAlign = TextAlign.Center,
    style = MaterialTheme.typography.labelSmall,
  )
}

@Composable
fun StandardSeekbar(
  position: Float,
  duration: Float,
  chapters: ImmutableList<Segment>,
  isPaused: Boolean = false,
  isScrubbing: Boolean = false,
  seekbarStyle: SeekbarStyle = SeekbarStyle.Standard,
  interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
  loopStart: Float? = null,
  loopEnd: Float? = null,
  bufferDuration: Float? = null,
  glassEnabled: Boolean = true,
  modifier: Modifier = Modifier,
) = StandardSeekbar(
  positionProvider = { position },
  duration = duration,
  chapters = chapters,
  isPaused = isPaused,
  isScrubbing = isScrubbing,
  seekbarStyle = seekbarStyle,
  interactionSource = interactionSource,
  loopStart = loopStart,
  loopEnd = loopEnd,
  bufferDuration = bufferDuration,
  glassEnabled = glassEnabled,
  modifier = modifier,
)

@Composable
fun StandardSeekbar(
  positionProvider: () -> Float,
  duration: Float,
  chapters: ImmutableList<Segment>,
  isPaused: Boolean = false,
  isScrubbing: Boolean = false,
  seekbarStyle: SeekbarStyle = SeekbarStyle.Standard,
  interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
  loopStart: Float? = null,
  loopEnd: Float? = null,
  bufferDuration: Float? = null,
  glassEnabled: Boolean = true,
  modifier: Modifier = Modifier,
) {
  val primaryColor = MaterialTheme.colorScheme.primary
  val isPressed by interactionSource.collectIsPressedAsState()
  val isDragged by interactionSource.collectIsDraggedAsState()
  val isThumbInteracting = isPressed || isDragged || isScrubbing

  // Animation state (same as SquigglySeekbar)
  var heightFraction by remember { mutableFloatStateOf(1f) }

  // Animate height fraction based on paused state and scrubbing state (same as SquigglySeekbar)
  LaunchedEffect(isPaused, isScrubbing) {
    val shouldFlatten = isPaused || isScrubbing
    val targetHeight = if (shouldFlatten) 0.7f else 1f // Slightly less dramatic for standard seekbar
    val startDelay = if (shouldFlatten) 0L else 60L

    if (startDelay > 0L) {
      kotlinx.coroutines.delay(startDelay)
    }

    val animator = Animatable(heightFraction)
    animator.animateTo(
      targetValue = targetHeight,
      animationSpec =
        spring(
          dampingRatio = AppMotion.Spatial.Expressive.dampingRatio,
          stiffness = AppMotion.Spatial.Expressive.stiffness,
        ),
    ) {
      heightFraction = value
    }
  }

  val isThick = seekbarStyle == SeekbarStyle.Thick
  val baseTrackHeight = if (isThick) 16.dp else 8.dp
  val chapterStarts = remember(chapters) { chapters.map(Segment::start) }
  val thumbWidth by animateDpAsState(
    targetValue =
      when {
        isThick && isThumbInteracting -> 4.dp
        isThumbInteracting -> 3.dp
        else -> 6.dp
      },
    animationSpec = spring(stiffness = 900f, dampingRatio = 0.9f),
    label = "standard_seekbar_thumb_width",
  )
  val thumbHeight = if (isThick) 16.dp else 24.dp
  val knobMorph by animateFloatAsState(
    targetValue = if (isThumbInteracting) 1f else 0f,
    animationSpec = seekbarMorphSpring(),
    label = "standard_seekbar_knob_morph",
  )
  val thickMorphPath = remember { Path() }
  val appearance = koinInject<AppearancePreferences>()
  val liquidGlassEnabled by appearance.liquidGlassSurfaces.collectAsState()
  val glassOpacity by appearance.glassSurfaceOpacity.collectAsState()
  val glassHighlight by appearance.glassSurfaceHighlight.collectAsState()
  val glassDepth = GlassControlPolicy.depth(LocalGlassCustomization.current.depth)
  val glass = liquidGlassEnabled && glassEnabled
  val glassSurfaceColor = MaterialTheme.colorScheme.surfaceContainerHigh
  val glassAccentColor = MaterialTheme.colorScheme.primary
  val opticalTrackHeight = with(LocalDensity.current) { baseTrackHeight.toPx() } * heightFraction
  val opticalCenterY = with(LocalDensity.current) { thumbHeight.toPx() / 2f }
  val glassTrackBrush = remember(glassSurfaceColor, glassOpacity, glassHighlight, glassDepth, opticalTrackHeight, opticalCenterY) {
    Brush.verticalGradient(
      listOf(
        Color.White.copy(alpha = (glassHighlight * 0.34f).coerceIn(0f, 0.34f)),
        glassSurfaceColor.copy(alpha = glassOpacity * 0.22f),
        Color.Black.copy(alpha = GlassControlPolicy.shadowAlpha(glassDepth, true)),
      ),
      startY = opticalCenterY - opticalTrackHeight / 2f,
      endY = opticalCenterY + opticalTrackHeight / 2f,
    )
  }
  val glassTrackBorderBrush = remember(glassHighlight, glassDepth, opticalTrackHeight, opticalCenterY) {
    Brush.verticalGradient(
      listOf(
        Color.White.copy(alpha = (0.18f + glassHighlight * 0.46f).coerceAtMost(1f)),
        Color.Transparent,
        Color.Black.copy(alpha = GlassControlPolicy.shadowAlpha(glassDepth, true)),
      ),
      startY = opticalCenterY - opticalTrackHeight / 2f,
      endY = opticalCenterY + opticalTrackHeight / 2f,
    )
  }
  val lightGlassThumb = glassAccentColor.luminance() < 0.35f
  val glassThumbBaseColor =
    if (lightGlassThumb) {
      Color.White.copy(alpha = 0.94f)
    } else {
      Color.White.copy(alpha = 0.84f)
    }
  val glassThumbBrush = remember(glassAccentColor, glassHighlight, glassDepth, lightGlassThumb) {
    Brush.verticalGradient(
      if (lightGlassThumb) {
        listOf(
          glassAccentColor.copy(alpha = 0.46f),
          lerp(Color.White, glassAccentColor, 0.12f).copy(alpha = 0.72f),
          glassAccentColor.copy(alpha = 0.78f),
        )
      } else {
        listOf(
          Color.White.copy(alpha = 0.96f),
          Color.White.copy(alpha = 0.66f),
          Color.White.copy(alpha = 0.86f),
        )
      },
    )
  }
  val glassThumbHighlightBrush = remember(glassHighlight) {
    Brush.radialGradient(
      listOf(Color.White.copy(alpha = glassHighlight * 0.42f), Color.Transparent),
    )
  }

  val chapterGapHalfDp by animateDpAsState(
    targetValue = if (isThumbInteracting) 2.dp else 1.5.dp,
    animationSpec =
      spring(
        dampingRatio = AppMotion.Spatial.Standard.dampingRatio,
        stiffness = AppMotion.Spatial.Standard.stiffness,
      ),
    label = "standard_chapter_gap",
  )

  Canvas(modifier = modifier.fillMaxWidth().height(thumbHeight)) {
    val currentPosition = positionProvider()
    val safeDuration = duration.takeIf { it.isFinite() && it > 0f } ?: 0f
    val playedFraction =
      if (safeDuration > 0f) {
        currentPosition.takeIf { it.isFinite() }?.div(safeDuration)?.coerceIn(0f, 1f) ?: 0f
      } else {
        0f
      }
    val playedPx = size.width * playedFraction
    val bufferPx = bufferedEndPx(bufferDuration, safeDuration, size.width, playedPx)
    val trackHeight = baseTrackHeight.toPx() * heightFraction
    val centerY = size.height / 2f
    val thumbWidthPx = thumbWidth.toPx()
    val thumbHeightPx = thumbHeight.toPx()
    val thumbGapHalf = (thumbWidthPx + if (isThick) 8.dp.toPx() else 10.dp.toPx()) / 2f
    val thumbGapStart = (playedPx - thumbGapHalf).coerceIn(0f, size.width)
    val thumbGapEnd = (playedPx + thumbGapHalf).coerceIn(0f, size.width)
    val segments =
      seekbarTrackSegments(
        chapterStarts = chapterStarts,
        duration = safeDuration,
        trackWidth = size.width,
        chapterGapHalf = chapterGapHalfDp.toPx(),
        extraGaps = listOf(thumbGapStart to thumbGapEnd),
      )

    drawSeekbarTrackSegments(
      segments = segments,
      playedPx = playedPx,
      bufferedPx = bufferPx,
      centerY = centerY,
      trackHeight = trackHeight,
      playedColor = primaryColor,
      bufferedColor = primaryColor.copy(alpha = 0.55f),
      unplayedColor = primaryColor.copy(alpha = 0.3f),
    )

    if (glass) {
      val trackRadius = trackHeight / 2f
      segments.forEach { segment ->
        val segmentWidth = (segment.end - segment.start).coerceAtLeast(0f)
        if (segmentWidth > 0f) {
          drawRoundRect(
            brush = glassTrackBrush,
            topLeft = Offset(segment.start, centerY - trackRadius),
            size = Size(segmentWidth, trackHeight),
            cornerRadius = CornerRadius(trackRadius, trackRadius),
          )
          drawRoundRect(
            brush = glassTrackBorderBrush,
            topLeft = Offset(segment.start, centerY - trackRadius),
            size = Size(segmentWidth, trackHeight),
            cornerRadius = CornerRadius(trackRadius, trackRadius),
            style = Stroke(1.dp.toPx()),
          )
        }
      }
    }

    if ((loopStart != null || loopEnd != null) && safeDuration > 0f) {
      val loopColor = Color(0xFFFFB300)
      val markerWidth = 2.dp.toPx()
      val trackTop = centerY - trackHeight / 2f
      val trackBottom = centerY + trackHeight / 2f

      loopStart?.let { start ->
        val startPx = (start / safeDuration).coerceIn(0f, 1f) * size.width
        drawLine(loopColor, Offset(startPx, trackTop), Offset(startPx, trackBottom), markerWidth)
      }
      loopEnd?.let { end ->
        val endPx = (end / safeDuration).coerceIn(0f, 1f) * size.width
        drawLine(loopColor, Offset(endPx, trackTop), Offset(endPx, trackBottom), markerWidth)
      }
      if (loopStart != null && loopEnd != null) {
        val minPx = (minOf(loopStart, loopEnd) / safeDuration).coerceIn(0f, 1f) * size.width
        val maxPx = (maxOf(loopStart, loopEnd) / safeDuration).coerceIn(0f, 1f) * size.width
        drawRect(
          color = loopColor.copy(alpha = 0.3f),
          topLeft = Offset(minPx, trackTop),
          size = Size(maxPx - minPx, trackHeight),
        )
      }
    }

    val thumbLeft =
      (playedPx - thumbWidthPx / 2f)
        .coerceIn(0f, (size.width - thumbWidthPx).coerceAtLeast(0f))
    val thumbSize = Size(thumbWidthPx, thumbHeightPx)
    val thumbTopLeft = Offset(thumbLeft, centerY - thumbHeightPx / 2f)
    if (knobMorph > 0.005f) {
      if (isThick) {
        drawThickSeekbarMorphKnob(
          centerX = playedPx,
          centerY = centerY,
          baseWidth = thumbWidthPx,
          baseHeight = thumbHeightPx,
          morph = knobMorph,
          glassEnabled = liquidGlassEnabled,
          accentColor = primaryColor,
          path = thickMorphPath,
        )
      } else {
        drawStandardSeekbarMorphKnob(
          centerX = playedPx,
          centerY = centerY,
          baseWidth = thumbWidthPx,
          baseHeight = thumbHeightPx,
          morph = knobMorph,
          glassEnabled = liquidGlassEnabled,
          accentColor = primaryColor,
        )
      }
    } else if (liquidGlassEnabled) {
      val thumbRadius = thumbWidthPx / 2f
      // Local bounds make the specular highlight move with the thumb, not the screen center.
      inset(thumbTopLeft.x, thumbTopLeft.y,
        size.width - thumbTopLeft.x - thumbSize.width,
        size.height - thumbTopLeft.y - thumbSize.height) {
        drawRoundRect(glassThumbBaseColor, cornerRadius = CornerRadius(thumbRadius, thumbRadius))
        drawRoundRect(brush = glassThumbBrush, cornerRadius = CornerRadius(thumbRadius, thumbRadius))
        drawRoundRect(brush = glassThumbHighlightBrush, cornerRadius = CornerRadius(thumbRadius, thumbRadius))
        drawRoundRect(brush = glassThumbBrush, cornerRadius = CornerRadius(thumbRadius, thumbRadius),
          style = Stroke(1.dp.toPx()))
      }
    } else {
      drawRoundRect(
        color = primaryColor,
        topLeft = thumbTopLeft,
        size = thumbSize,
        cornerRadius = CornerRadius(thumbWidthPx / 2f),
      )
    }
  }
}

@Preview(name = "Seekbar - Wavy (default)")
@Composable
private fun PreviewSeekBarWavy() {
  SeekbarWithTimers(
    position = 30f,
    duration = 180f,
    remaining= 150f,
    onValueChange = {},
    onValueChangeFinished = {},
    timersInverted = Pair(false, true),
    positionTimerOnClick = {},
    durationTimerOnCLick = {},
    chapters = persistentListOf(),
    skipSegments = persistentListOf(),
    paused = false,
    seekbarStyle = SeekbarStyle.Wavy,
  )
}

@Preview(name = "Seekbar - Slim (normal)")
@Composable
private fun PreviewSeekBarSlim() {
  SeekbarWithTimers(
    position = 30f,
    duration = 180f,
    remaining= 150f,
    onValueChange = {},
    onValueChangeFinished = {},
    timersInverted = Pair(false, true),
    positionTimerOnClick = {},
    durationTimerOnCLick = {},
    chapters = persistentListOf(),
    skipSegments = persistentListOf(),
    paused = false,
    seekbarStyle = SeekbarStyle.Slim,
  )
}

@Preview(name = "Seekbar - Slim (scrubbing)")
@Composable
private fun PreviewSeekBarSlimScrubbing() {
  SeekbarWithTimers(
    position = 30f,
    duration = 180f,
    remaining= 150f,
    onValueChange = {},
    onValueChangeFinished = {},
    timersInverted = Pair(false, true),
    positionTimerOnClick = {},
    durationTimerOnCLick = {},
    chapters = persistentListOf(),
    skipSegments = persistentListOf(),
    paused = false,
    seekbarStyle = SeekbarStyle.Slim,
  )
}

@Preview(name = "Seekbar Style Previews")
@Composable
private fun PreviewSeekbarStyles() {
  androidx.compose.foundation.layout.Column(
    modifier = Modifier.padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    SeekbarStyle.entries.forEach { style ->
      androidx.compose.material3.Text(style.name)
      SeekbarStylePreview(style = style)
    }
  }
}
