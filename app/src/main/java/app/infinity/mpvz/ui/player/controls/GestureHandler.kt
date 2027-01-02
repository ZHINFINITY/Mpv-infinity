/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player.controls

import app.infinity.mpvz.ui.player.PlaybackSession
import app.infinity.mpvz.ui.player.subtitleScaleForGesture

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.infinity.mpvz.R
import app.infinity.mpvz.preferences.AudioPreferences
import app.infinity.mpvz.preferences.GesturePreferences
import app.infinity.mpvz.preferences.PlayerPreferences
import app.infinity.mpvz.preferences.SubtitlesPreferences
import app.infinity.mpvz.preferences.preference.collectAsState
import app.infinity.mpvz.presentation.components.LeftSideOvalShape
import app.infinity.mpvz.presentation.components.RightSideOvalShape
import app.infinity.mpvz.ui.icons.Icon
import app.infinity.mpvz.ui.icons.Icons
import app.infinity.mpvz.ui.player.Panels
import app.infinity.mpvz.ui.player.PlayerUpdates
import app.infinity.mpvz.ui.player.PlayerViewModel
import app.infinity.mpvz.ui.player.VideoAspectGeometry
import app.infinity.mpvz.ui.player.VideoZoomPanMath
import app.infinity.mpvz.ui.player.SpeedGesturePolicy
import app.infinity.mpvz.ui.player.Sheets
import app.infinity.mpvz.ui.player.SingleActionGesture
import app.infinity.mpvz.ui.player.SubtitleLane
import app.infinity.mpvz.ui.player.calculateSecondarySubtitlePosition
import app.infinity.mpvz.ui.player.getSubtitleHitboxBounds
import app.infinity.mpvz.ui.player.getSubtitleHorizontalHitboxBounds
import app.infinity.mpvz.ui.player.getSubtitleOutlineBounds
import app.infinity.mpvz.ui.player.getTrackSelectionId
import app.infinity.mpvz.ui.player.isWithinSubtitleTouchBounds
import app.infinity.mpvz.ui.player.resolveSubtitleLaneForTouch
import app.infinity.mpvz.ui.theme.AppMotion
import app.infinity.mpvz.ui.theme.playerRippleConfiguration
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

private val holdSpeedPresets = listOf(0.5f, 1f, 1.5f, 2f, 2.5f, 3f, 3.5f, 4f, 5f, 6f, 7f, 8f)
private const val SPEED_HOLD_INTENT_THRESHOLD_MS = 250L

private enum class GestureOwner {
  SPEED,
  VERTICAL,
  SUBTITLE_VERTICAL,
  PLAYLIST,
  PINCH,
  HORIZONTAL_SEEK,
  SUBTITLE_SEEK,
}

private fun nearestHoldSpeedPreset(speed: Float): Float =
  holdSpeedPresets.minByOrNull { abs(it - speed) } ?: holdSpeedPresets.first()

@Suppress("CyclomaticComplexMethod", "MultipleEmitters")
@Composable
fun GestureHandler(
  viewModel: PlayerViewModel,
  interactionSource: MutableInteractionSource,
  modifier: Modifier = Modifier,
  externalPanelShown: Boolean = false,
  onDismissExternalPanel: () -> Unit = {},
) {
  val playerPreferences = koinInject<PlayerPreferences>()
  val audioPreferences = koinInject<AudioPreferences>()
  val gesturePreferences = koinInject<GesturePreferences>()
  val subtitlesPreferences = koinInject<SubtitlesPreferences>()
  val context = LocalContext.current
  val subtitleTracks by viewModel.subtitleTracks.collectAsState(emptyList())
  val videoAspectState by PlaybackSession.propDouble["video-params/aspect"].collectAsState()
  val currentVideoAspect by viewModel.videoAspect.collectAsState()
  val currentCustomAspectRatio by viewModel.currentAspectRatio.collectAsState()
  val videoZoomState by PlaybackSession.propDouble["video-zoom"].collectAsState()
  val videoPanYState by PlaybackSession.propDouble["video-pan-y"].collectAsState()
  val subUseMarginsState by PlaybackSession.propString["sub-use-margins"].collectAsState()
  val embeddedTranslatedSubtitle by viewModel.embeddedTranslatedSubtitle.collectAsState()
  val translationOverlayActive = embeddedTranslatedSubtitle?.isNotBlank() == true

  fun getSubtitleScreenY(
    subPos: Int,
    width: Float,
    height: Float,
    lane: SubtitleLane = SubtitleLane.Primary,
  ): Float {
    // Native rendering translates the whole subtitle view from its bottom edge by
    // (subPos - 100) / 100 * height * 0.5, so the visible text bottom is at
    // height * (0.5 + subPos / 200). The translated overlay keeps its own layout.
    if (viewModel.isNativeEngineActive() && !translationOverlayActive) {
      return (height * (0.5f + subPos / 200f)).coerceIn(0f, height)
    }
    val activeSid = getTrackSelectionId(if (lane == SubtitleLane.Secondary) "secondary-sid" else "sid")
    val activeSubTrack = subtitleTracks.find { it.id == activeSid }
    val isActiveSubAss =
      activeSubTrack?.codec?.contains("ass", ignoreCase = true) == true ||
        activeSubTrack?.codec?.contains("ssa", ignoreCase = true) == true
    // The secondary lane always forces its ASS override, so an ASS track on that lane is rendered
    // with window margins even when the primary override switch is off.
    val overrideAss =
      if (lane == SubtitleLane.Secondary && !translationOverlayActive) {
        true
      } else {
        subtitlesPreferences.overrideAssSubs.get()
      }
    val subUseMargins = subUseMarginsState != "no"
    val renderInVideoFrame = (isActiveSubAss && !overrideAss) || !subUseMargins

    if (renderInVideoFrame) {
      val va = videoAspectState?.toFloat()
      if (va != null && va > 0f) {
        val sa = width / height
        val videoHeight =
          if (va >= sa) {
            width / va
          } else {
            height
          }
        val zoom = videoZoomState?.toFloat() ?: 0f
        val videoScale = 2f.pow(zoom)
        val videoPanY = videoPanYState?.toFloat() ?: 0f
        val screenCenterY = height / 2f
        val subtitleScreenY = screenCenterY + (subPos / 100f - 0.5f + videoPanY) * videoHeight * videoScale
        return subtitleScreenY.coerceIn(0f, height)
      }
    }
    return (height * (subPos / 100f)).coerceIn(0f, height)
  }

  fun getSubtitlePosition(lane: SubtitleLane, width: Float, height: Float): Int {
    // The translated overlay is positioned from the primary `sub-pos`, so a drag on it
    // must read the primary position; `secondary-sub-pos` never moves the overlay.
    if (lane == SubtitleLane.Secondary && translationOverlayActive && !viewModel.isNativeEngineActive()) {
      return PlaybackSession.getPropertyIntNow("sub-pos") ?: subtitlesPreferences.subPos.get()
    }
    if (lane == SubtitleLane.Secondary && !viewModel.isNativeEngineActive()) {
      return PlaybackSession.getPropertyIntNow("secondary-sub-pos")
        ?: subtitlesPreferences.secondarySubPos.get().takeIf { it in 0..150 }
        ?: calculateSecondarySubtitlePosition(width, height)
    }
    return if (viewModel.isNativeEngineActive()) subtitlesPreferences.subPos.get()
    else PlaybackSession.getPropertyIntNow("sub-pos") ?: subtitlesPreferences.subPos.get()
  }

  fun getSubtitleScale(lane: SubtitleLane): Float =
    if (lane == SubtitleLane.Secondary && (!viewModel.isNativeEngineActive() || translationOverlayActive)) {
      PlaybackSession.getPropertyFloatNow("secondary-sub-scale")
        ?: subtitleScaleForGesture(secondary = true)
    } else if (viewModel.isNativeEngineActive()) {
      subtitlesPreferences.subScale.get()
    } else {
      PlaybackSession.getPropertyFloatNow("sub-scale")
        ?: subtitleScaleForGesture(secondary = false)
    }

  fun subtitleTouchAt(
    lane: SubtitleLane,
    touchX: Float,
    touchY: Float,
    width: Float,
    height: Float,
  ): Pair<Boolean, Float> {
    val active =
      when {
        lane == SubtitleLane.Secondary ->
          translationOverlayActive ||
            (!viewModel.isNativeEngineActive() && getTrackSelectionId("secondary-sid") > 0)
        translationOverlayActive -> false
        viewModel.isNativeEngineActive() -> subtitleTracks.any { it.isSelected }
        else -> getTrackSelectionId("sid") > 0
      }
    if (!active) return false to Float.POSITIVE_INFINITY

    // The translated overlay is positioned from the primary `sub-pos` (see the
    // translatedSubtitle constraints in PlayerControls), so its touch anchor must
    // use the primary position — not `secondary-sub-pos`, which can diverge.
    val anchorPosition =
      if (lane == SubtitleLane.Secondary && translationOverlayActive) {
        getSubtitlePosition(SubtitleLane.Primary, width, height)
      } else {
        getSubtitlePosition(lane, width, height)
      }
    val anchorY = getSubtitleScreenY(anchorPosition, width, height, lane)
    val within =
      isWithinSubtitleTouchBounds(
        touchX = touchX,
        touchY = touchY,
        subtitleAnchorY = anchorY,
        horizontalBounds = getSubtitleHorizontalHitboxBounds(width, height, lane),
        verticalBounds = getSubtitleHitboxBounds(width, height, lane),
      )
    return within to kotlin.math.abs(anchorY - touchY)
  }

  fun subtitleLaneAtPoint(touchX: Float, touchY: Float, width: Float, height: Float): SubtitleLane? {
    val primary = subtitleTouchAt(SubtitleLane.Primary, touchX, touchY, width, height)
    val secondary = subtitleTouchAt(SubtitleLane.Secondary, touchX, touchY, width, height)
    return resolveSubtitleLaneForTouch(primary.first, secondary.first, primary.second, secondary.second)
  }

  val panelShown by viewModel.panelShown.collectAsState()
  val anyPanelShown = panelShown != Panels.None || externalPanelShown
  val allowGesturesInPanels by playerPreferences.allowGesturesInPanels.collectAsState()
  val paused by PlaybackSession.propBoolean["pause"].collectAsState()
  val duration by PlaybackSession.propInt["duration"].collectAsState()
  val position by PlaybackSession.propInt["time-pos"].collectAsState()
  val playbackSpeed by PlaybackSession.propFloat["speed"].collectAsState()
  val controlsShown by viewModel.controlsShown.collectAsState()
  val areControlsLocked by viewModel.areControlsLocked.collectAsState()
  val seekState by viewModel.seekState.collectAsState()
  val seekAmount = seekState.amount
  val useSingleTapForCenter by gesturePreferences.useSingleTapForCenter.collectAsState()
  val doubleTapSeekAreaWidth by gesturePreferences.doubleTapSeekAreaWidth.collectAsState()
  val centerVerticalSubtitlePositionGesture by gesturePreferences.centerVerticalSubtitlePositionGesture.collectAsState()
  val enableCenterSwipeUpGesture by gesturePreferences.enableCenterSwipeUpGesture.collectAsState()
  val pinchToZoomSubtitles by gesturePreferences.pinchToZoomSubtitles.collectAsState()
  val swipeSubtitlesToSeekDialog by gesturePreferences.swipeSubtitlesToSeekDialog.collectAsState()
  val isSwipeSubtitlesInverted by gesturePreferences.swipeSubtitlesInvertDirection.collectAsState()
  var isDoubleTapSeeking by remember { mutableStateOf(false) }
  var lastSeekRegion by remember { mutableStateOf<String?>(null) }
  var lastSeekTime by remember { mutableStateOf<Long?>(null) }
  var seekSessionSequence by remember { mutableStateOf(0L) }
  val multipleSpeedGesture by playerPreferences.holdForMultipleSpeed.collectAsState()
  val brightnessGesture by playerPreferences.brightnessGesture.collectAsState()
  val volumeGesture by playerPreferences.volumeGesture.collectAsState()
  val swapVolumeAndBrightness by playerPreferences.swapVolumeAndBrightness.collectAsState()
  val showVolumeGestureOverlay by playerPreferences.showVolumeGestureOverlay.collectAsState()
  val pinchToZoomGesture by playerPreferences.pinchToZoomGesture.collectAsState()
  val panAndZoomEnabled by playerPreferences.panAndZoomEnabled.collectAsState()
  val horizontalSwipeToSeek by playerPreferences.horizontalSwipeToSeek.collectAsState()
  val horizontalSwipeSensitivity by playerPreferences.horizontalSwipeSensitivity.collectAsState()
  var isLongPressing by remember { mutableStateOf(false) }
  var isDynamicSpeedControlActive by remember { mutableStateOf(false) }
  var dynamicSpeedStartX by remember { mutableStateOf(0f) }
  var dynamicSpeedStartValue by remember { mutableStateOf(2f) }
  var lastAppliedSpeed by remember { mutableStateOf(2f) }
  var hasSwipedEnough by remember { mutableStateOf(false) }
  var isSpeedLocked by remember { mutableStateOf(false) }
  var longPressTriggeredDuringTouch by remember { mutableStateOf(false) }
  var isVerticalGestureActive by remember { mutableStateOf(false) }
  var gestureOwner by remember { mutableStateOf<GestureOwner?>(null) }
  var gesturePointerId by remember { mutableStateOf<Long?>(null) }
  var gestureDownTimeMillis by remember { mutableStateOf<Long?>(null) }
  var gestureClaimedForPointer by remember { mutableStateOf(false) }
  var speedHoldPending by remember { mutableStateOf(false) }
  var suppressHorizontalSeekForPointer by remember { mutableStateOf(false) }
  val subtitleOutlineState = remember { mutableStateOf<SubtitleOutlineState?>(null) }
  val viewportSizeState = remember { mutableStateOf(IntSize.Zero) }

  fun beginGesture(
    pointerId: Long,
    downTimeMillis: Long,
  ) {
    if (gesturePointerId == pointerId && gestureDownTimeMillis == downTimeMillis) return
    gesturePointerId = pointerId
    gestureDownTimeMillis = downTimeMillis
    gestureOwner = null
    gestureClaimedForPointer = false
    speedHoldPending = false
    suppressHorizontalSeekForPointer = false
    isSpeedLocked = false
    longPressTriggeredDuringTouch = false
  }

  fun claimGesture(owner: GestureOwner): Boolean {
    if (gestureOwner != null && gestureOwner != owner) return false
    gestureOwner = owner
    gestureClaimedForPointer = true
    return true
  }

  fun releaseGesture(owner: GestureOwner) {
    if (gestureOwner == owner) gestureOwner = null
  }

  val currentVolumePercent by viewModel.currentVolumePercent.collectAsState()
  val currentMPVVolume by PlaybackSession.propInt["volume"].collectAsState()
  val currentBrightness by viewModel.currentBrightness.collectAsState()
  val volumeBoostingCap = audioPreferences.volumeBoostCap.get()
  val haptics = LocalHapticFeedback.current
  val coroutineScope = rememberCoroutineScope()
  val density = LocalDensity.current
  val topStatusBarInsetPx = WindowInsets.statusBars.getTop(density).toFloat()
  val bottomNavigationInsetPx = WindowInsets.navigationBars.getBottom(density).toFloat()
  val topGestureDeadZonePx =
    remember(density, topStatusBarInsetPx) {
      max(
        topStatusBarInsetPx + with(density) { 12.dp.toPx() },
        with(density) { 44.dp.toPx() },
      )
    }
  val bottomGestureDeadZonePx =
    remember(density, bottomNavigationInsetPx) {
      max(
        bottomNavigationInsetPx + with(density) { 12.dp.toPx() },
        with(density) { 36.dp.toPx() },
      )
    }

  // Isolated double-tap state tracking
  var tapCount by remember { mutableStateOf(0) }
  var tapSequence by remember { mutableStateOf(0L) }
  var lastTapTime by remember { mutableStateOf(0L) }
  var lastTapPosition by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
  var lastTapRegion by remember { mutableStateOf<String?>(null) }
  var pendingSingleTapRegion by remember { mutableStateOf<String?>(null) }
  var pendingSingleTapPosition by remember { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
  val doubleTapTimeout = GestureTapPolicy.DOUBLE_TAP_TIMEOUT_MS
  val multiTapContinueWindow = GestureTapPolicy.MULTI_TAP_CONTINUE_WINDOW_MS
  val latestExternalPanelShown by rememberUpdatedState(externalPanelShown)
  val latestOnDismissExternalPanel by rememberUpdatedState(onDismissExternalPanel)

  fun clearDoubleTapSeekState() {
    if (!isDoubleTapSeeking && viewModel.seekState.value.amount == 0) return
    isDoubleTapSeeking = false
    lastSeekRegion = null
    lastSeekTime = null
    viewModel.updateSeekAmount(0)
    viewModel.updateSeekText(null)
    viewModel.hideSeekBar()
  }

  fun executeSingleTap(region: String) {
    val isCenterTap = region == "center"
    if (useSingleTapForCenter && isCenterTap) {
      viewModel.handleCenterSingleTap()
    } else {
      val controlsWereShown = viewModel.controlsShown.value
      val currentPanel = viewModel.panelShown.value
      val hasAnyPanel = currentPanel != Panels.None || latestExternalPanelShown
      if (hasAnyPanel && !allowGesturesInPanels) {
        if (currentPanel != Panels.None) viewModel.panelShown.update { Panels.None }
        if (latestExternalPanelShown) latestOnDismissExternalPanel()
      }
      if (controlsWereShown) {
        viewModel.hideControls()
      } else {
        viewModel.showControls()
      }
    }
  }

  // Auto-reset tap count on timeout and execute single tap if no double tap detected
  LaunchedEffect(tapSequence, longPressTriggeredDuringTouch) {
    if (tapCount == 1 && pendingSingleTapRegion != null) {
      delay(doubleTapTimeout)
      // Timeout occurred, execute single tap action only if not double-tap seeking and not triggered by long press
      if (tapCount == 1 && pendingSingleTapRegion != null && !isDoubleTapSeeking && !longPressTriggeredDuringTouch) {
        val region = pendingSingleTapRegion!!
        executeSingleTap(region)
        pendingSingleTapRegion = null
        pendingSingleTapPosition = null
      }
      tapCount = 0
      lastTapRegion = null
      if (!isDoubleTapSeeking) {
        viewModel.updateSeekAmount(0)
      }
    }
  }

  // Always expire double-tap seek state after inactivity, even when a boundary seek leaves
  // seekAmount at 0 (for example double-tapping left at 00:00 or right at/past duration).
  LaunchedEffect(seekAmount, seekSessionSequence) {
    if (!GestureTapPolicy.shouldRunDoubleTapSeekReset(seekAmount, isDoubleTapSeeking)) {
      return@LaunchedEffect
    }
    delay(800)
    isDoubleTapSeeking = false
    lastSeekRegion = null
    lastSeekTime = null
    if (tapCount >= 2) {
      tapCount = 0
      lastTapRegion = null
    }
    viewModel.updateSeekText(null)
    delay(100)
    viewModel.hideSeekBar()
    viewModel.updateSeekAmount(0)
  }

  Box(
    modifier =
      modifier
        .fillMaxSize()
        .onSizeChanged { viewportSizeState.value = it }
        .pointerInput(areControlsLocked, doubleTapSeekAreaWidth, gesturePreferences, isVerticalGestureActive) {
          // Isolated double-tap detection that doesn't interfere with other gestures
          if (isVerticalGestureActive) return@pointerInput
          awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            beginGesture(down.id.value, down.uptimeMillis)
            val downPosition = down.position
            val downTime = System.currentTimeMillis()

            // Calculate regions
            val seekAreaFraction = doubleTapSeekAreaWidth / 100f
            val leftBoundary = size.width * seekAreaFraction
            val rightBoundary = size.width * (1f - seekAreaFraction)
            val region =
              when {
                downPosition.x > rightBoundary -> "right"
                downPosition.x < leftBoundary -> "left"
                else -> "center"
              }

            // Track for potential drag
            val tapSlopPx = max(viewConfiguration.touchSlop, 16f)
            var isDrag = false
            var wasConsumedByTapGesture = false
            var wasOwnedByAnotherGesture = gestureOwner != null

            do {
              val event = awaitPointerEvent()
              val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
              if (gestureOwner != null) wasOwnedByAnotherGesture = true

              // Check if this is a drag (not a tap)
              val distance =
                sqrt(
                  (pointer.position.x - downPosition.x) * (pointer.position.x - downPosition.x) +
                    (pointer.position.y - downPosition.y) * (pointer.position.y - downPosition.y),
                )

              if (distance > tapSlopPx) {
                isDrag = true
                // Don't consume - let other pointer inputs handle drag gestures
              }

              if (!pointer.pressed) {
                // Pointer lifted - this is a tap if it wasn't a drag
                if (
                  !isDrag &&
                  !wasConsumedByTapGesture &&
                  !wasOwnedByAnotherGesture &&
                  !gestureClaimedForPointer &&
                  !longPressTriggeredDuringTouch
                ) {
                  val timeSinceLastTap = downTime - lastTapTime
                  val positionChange =
                    sqrt(
                      (downPosition.x - lastTapPosition.x) * (downPosition.x - lastTapPosition.x) +
                        (downPosition.y - lastTapPosition.y) * (downPosition.y - lastTapPosition.y),
                    )
                  val regionAction =
                    when (region) {
                      "right" -> gesturePreferences.rightSingleActionGesture.get()
                      "left" -> gesturePreferences.leftSingleActionGesture.get()
                      else -> gesturePreferences.centerSingleActionGesture.get()
                    }
                  val decision =
                    GestureTapPolicy.classifyTap(
                      region = region,
                      lastTapRegion = lastTapRegion,
                      tapCount = tapCount,
                      timeSinceLastTapMs = timeSinceLastTap,
                      positionChangePx = positionChange,
                      areControlsLocked = areControlsLocked,
                      isDoubleTapSeeking = isDoubleTapSeeking,
                      regionHasDoubleTapAction = GestureTapPolicy.regionHasDoubleTapAction(region, regionAction),
                      regionStartsSeekOnDoubleTap = GestureTapPolicy.regionStartsSeekOnDoubleTap(region, regionAction),
                      doubleTapTimeoutMs = doubleTapTimeout,
                      multiTapContinueWindowMs = multiTapContinueWindow,
                    )

                  when (decision.outcome) {
                    GestureTapOutcome.DOUBLE_TAP -> {
                      tapCount = decision.nextTapCount
                      tapSequence++
                      lastTapTime = downTime
                      lastTapPosition = downPosition
                      lastTapRegion = if (decision.keepDoubleTapSeeking) region else null
                      pendingSingleTapRegion = null
                      pendingSingleTapPosition = null
                      wasConsumedByTapGesture = true
                      pointer.consume()

                      when (region) {
                        "right" -> {
                          if (decision.keepDoubleTapSeeking) {
                            isDoubleTapSeeking = true
                            lastSeekTime = System.currentTimeMillis()
                            seekSessionSequence++
                            if (lastSeekRegion != null && lastSeekRegion != "right") {
                              viewModel.updateSeekAmount(0)
                            }
                            lastSeekRegion = "right"
                          }
                          viewModel.handleRightDoubleTap()
                        }
                        "left" -> {
                          if (decision.keepDoubleTapSeeking) {
                            isDoubleTapSeeking = true
                            lastSeekTime = System.currentTimeMillis()
                            seekSessionSequence++
                            if (lastSeekRegion != null && lastSeekRegion != "left") {
                              viewModel.updateSeekAmount(0)
                            }
                            lastSeekRegion = "left"
                          }
                          viewModel.handleLeftDoubleTap()
                        }
                        "center" -> {
                          viewModel.handleCenterDoubleTap()
                        }
                      }
                    }

                    GestureTapOutcome.CONTINUE_MULTI_TAP_SEEK -> {
                      tapCount = decision.nextTapCount
                      tapSequence++
                      wasConsumedByTapGesture = true
                      pointer.consume()
                      lastSeekTime = System.currentTimeMillis()
                      seekSessionSequence++
                      lastTapTime = downTime
                      lastTapPosition = downPosition

                      when (region) {
                        "right" -> {
                          if (lastSeekRegion != null && lastSeekRegion != "right") {
                            viewModel.updateSeekAmount(0)
                          }
                          lastSeekRegion = "right"
                          viewModel.handleRightDoubleTap()
                        }
                        "left" -> {
                          if (lastSeekRegion != null && lastSeekRegion != "left") {
                            viewModel.updateSeekAmount(0)
                          }
                          lastSeekRegion = "left"
                          viewModel.handleLeftDoubleTap()
                        }
                        "center" -> {
                          viewModel.handleCenterDoubleTap()
                        }
                      }
                    }

                    GestureTapOutcome.EXECUTE_SINGLE_TAP_NOW -> {
                      val supersededRegion = pendingSingleTapRegion?.takeIf { tapCount == 1 && !isDoubleTapSeeking }
                      clearDoubleTapSeekState()
                      tapCount = 0
                      tapSequence++
                      lastTapTime = downTime
                      lastTapPosition = downPosition
                      lastTapRegion = null
                      pendingSingleTapRegion = null
                      pendingSingleTapPosition = null
                      wasConsumedByTapGesture = true
                      pointer.consume()
                      if (supersededRegion != null) {
                        executeSingleTap(supersededRegion)
                      }
                      executeSingleTap(region)
                    }

                    GestureTapOutcome.START_SINGLE_TAP -> {
                      val supersededRegion = pendingSingleTapRegion?.takeIf { tapCount == 1 && !isDoubleTapSeeking }
                      clearDoubleTapSeekState()
                      tapCount = 1
                      tapSequence++
                      lastTapTime = downTime
                      lastTapPosition = downPosition
                      lastTapRegion = region
                      pendingSingleTapRegion = region
                      pendingSingleTapPosition = downPosition
                      wasConsumedByTapGesture = true
                      pointer.consume()
                      if (supersededRegion != null) {
                        executeSingleTap(supersededRegion)
                      }
                    }
                  }
                }
                break
              }
            } while (event.changes.any { it.pressed })
          }
        }.pointerInput(
          areControlsLocked,
          multipleSpeedGesture,
          brightnessGesture,
          volumeGesture,
          centerVerticalSubtitlePositionGesture,
          enableCenterSwipeUpGesture,
          externalPanelShown,
        ) {
          if (
            (
              !brightnessGesture &&
                !volumeGesture &&
                !centerVerticalSubtitlePositionGesture &&
                multipleSpeedGesture <= 0f
            ) ||
            areControlsLocked
          ) {
            return@pointerInput
          }

          awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            beginGesture(down.id.value, down.uptimeMillis)
            val startPosition = down.position
            val isVerticalGestureDeadZone =
              startPosition.y <= topGestureDeadZonePx ||
                startPosition.y >= size.height - bottomGestureDeadZonePx
            val subtitleGestureLane =
              if (isVerticalGestureDeadZone) {
                null
              } else {
                // Only a touch on the subtitle itself moves it. A long press in the centre or at
                // the sides, away from the text, keeps the hold-to-2x speed gesture working.
                subtitleLaneAtPoint(startPosition.x, startPosition.y, size.width.toFloat(), size.height.toFloat())
              }
            val isCenterSubtitleTouch =
              centerVerticalSubtitlePositionGesture &&
                subtitleGestureLane != null
            val activeEnginePlaying = if (viewModel.isNativeEngineActive()) viewModel.isNativePlaying() else paused == false
            speedHoldPending = activeEnginePlaying && multipleSpeedGesture > 0f && !isCenterSubtitleTouch

            // Reset long press tracking at the start of each gesture
            longPressTriggeredDuringTouch = false

            // State for vertical gestures (volume/brightness)
            var startingY = 0f
            var mpvVolumeStartingY = 0f
            var prevDragY = 0f
            var originalVolumePercent = currentVolumePercent
            var originalMPVVolume = currentMPVVolume
            var originalBrightness = currentBrightness
            var lastVolumePercentValue = currentVolumePercent
            var lastMPVVolumeValue = currentMPVVolume ?: 100
            var lastBrightnessValue = currentBrightness
            var originalSubtitlePosition =
              getSubtitlePosition(subtitleGestureLane ?: SubtitleLane.Primary, size.width.toFloat(), size.height.toFloat())
            var lastSubtitlePosition = originalSubtitlePosition
            val brightnessGestureSens = 0.001f
            // Match the anime4k gesture feel, but snap to whole-number volume steps.
            val volumeGestureSens = 0.1f
            val mpvVolumeGestureSens = 0.1f
            val subtitlePositionGestureSens = 0.08f

            // Original speed for long press
            var originalSpeed = playbackSpeed ?: 1f

            // Track long press separately
            var longPressTriggered = false
            var isSubtitleHoldActive = false
            var pointerActiveForLongPress = true
            var latestTouchPosition = startPosition
            val longPressSlopPx = max(viewConfiguration.touchSlop, 16f)
            val longPressDelay = 300L
            val longPressJob =
              coroutineScope.launch {
                delay(longPressDelay)
                if (
                  !longPressTriggered &&
                  pointerActiveForLongPress &&
                  gesturePointerId == down.id.value &&
                  gestureDownTimeMillis == down.uptimeMillis
                ) {
                  val distance =
                    sqrt(
                      (latestTouchPosition.x - startPosition.x) * (latestTouchPosition.x - startPosition.x) +
                        (latestTouchPosition.y - startPosition.y) * (latestTouchPosition.y - startPosition.y),
                    )
                  // Only trigger if still within tap threshold
                  if (distance < longPressSlopPx) {
                    if (isCenterSubtitleTouch && claimGesture(GestureOwner.SUBTITLE_VERTICAL)) {
                      longPressTriggered = true
                      isSubtitleHoldActive = true
                      longPressTriggeredDuringTouch = true
                      haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                      originalSubtitlePosition =
                        getSubtitlePosition(subtitleGestureLane ?: SubtitleLane.Primary, size.width.toFloat(), size.height.toFloat())
                      lastSubtitlePosition = originalSubtitlePosition
                      subtitleOutlineState.value =
                        SubtitleOutlineState(subtitleGestureLane ?: SubtitleLane.Primary, originalSubtitlePosition)
                      viewModel.playerUpdate.update {
                        PlayerUpdates.ShowText(
                          context.getString(
                            if (subtitleGestureLane == SubtitleLane.Secondary) {
                              R.string.player_move_secondary_subtitles_hint
                            } else {
                              R.string.player_move_primary_subtitles_hint
                            },
                          ),
                        )
                      }
                    } else if (
                      (paused == false || viewModel.isNativePlaying()) &&
                      multipleSpeedGesture > 0f &&
                      claimGesture(GestureOwner.SPEED)
                    ) {
                      speedHoldPending = false
                      longPressTriggered = true
                      isLongPressing = true
                      longPressTriggeredDuringTouch = true
                      haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                      originalSpeed = viewModel.activePlaybackSpeed()
                      // Apply one speed update for MPV as well as Media3. Repeated MPV speed
                      // writes rebuild the active audio filter chain (notably with pitch
                      // correction enabled), so ramping through five values can block the
                      // render thread and present the same frame during the hold gesture.
                      val targetSpeed = SpeedGesturePolicy.HOLD_SPEED
                      SpeedGesturePolicy.enter(originalSpeed, targetSpeed).forEach { command ->
                        viewModel.setPlaybackSpeed(command.speed)
                      }

                      isDynamicSpeedControlActive = true
                      hasSwipedEnough = false
                      dynamicSpeedStartX = startPosition.x
                      dynamicSpeedStartValue = targetSpeed
                      lastAppliedSpeed = targetSpeed
                      viewModel.playerUpdate.update { PlayerUpdates.DynamicSpeedControl(targetSpeed) }
                    }
                  }
                }
              }

            var gestureType: String? = null

            try {
              do {
                val event = awaitPointerEvent()
                val pointerCount = event.changes.count { it.pressed }

                if (pointerCount == 1) {
                  event.changes.forEach { change ->
                    if (change.pressed) {
                      val currentPosition = change.position
                      latestTouchPosition = currentPosition
                      val deltaX = currentPosition.x - startPosition.x
                      val deltaY = currentPosition.y - startPosition.y
                      if (deltaX * deltaX + deltaY * deltaY >= longPressSlopPx * longPressSlopPx) {
                        pointerActiveForLongPress = false
                      }

                    // Determine gesture type based on initial drag direction
                    if (gestureType == null && (abs(deltaX) > 20f || abs(deltaY) > 20f)) {
                      val isHorizontalDrag = abs(deltaX) > abs(deltaY) * 1.5f
                      val isVerticalDrag = abs(deltaY) > abs(deltaX) * 1.5f

                      if (isSubtitleHoldActive) {
                        if (isVerticalDrag && !isVerticalGestureDeadZone) {
                          gestureType = "subtitle_vertical"
                        } else {
                          return@forEach
                        }
                      } else {
                        if (
                          speedHoldPending &&
                          isHorizontalDrag &&
                          change.uptimeMillis - down.uptimeMillis >= SPEED_HOLD_INTENT_THRESHOLD_MS
                        ) {
                          suppressHorizontalSeekForPointer = true
                        }
                        speedHoldPending = false
                        val isCenterTouch =
                          enableCenterSwipeUpGesture && startPosition.x in (size.width * 0.35f)..(size.width * 0.65f)
                        if (
                          isLongPressing &&
                            isDynamicSpeedControlActive &&
                            gestureOwner == GestureOwner.SPEED &&
                            (abs(deltaX) > 10f || abs(deltaY) > 10f)
                        ) {
                          longPressJob.cancel()
                          gestureType = "speed_control"
                        } else if (isCenterTouch && isVerticalDrag) {
                          longPressJob.cancel()
                          if (
                            deltaY < -20f &&
                            viewModel.hasPlaylistSupport() &&
                            claimGesture(GestureOwner.PLAYLIST)
                          ) {
                            gestureType = "playlist_swipe"
                            viewModel.isPlaylistSwipeActive.value = true
                            viewModel.playlistSwipeOffset.value = deltaY
                            viewModel.sheetShown.update { Sheets.Playlist }
                            viewModel.hideControls()
                            viewModel.panelShown.update { Panels.None }
                            if (externalPanelShown) onDismissExternalPanel()
                          } else {
                            return@forEach
                          }
                        } else {
                          if (isCenterSubtitleTouch && isVerticalDrag) {
                            longPressJob.cancel()
                            return@forEach
                          }

                          // Cancel long press if drag started
                          longPressJob.cancel()

                          // Check if we're in long press mode with dynamic speed control
                          if (
                            isLongPressing &&
                            isDynamicSpeedControlActive &&
                            gestureOwner == GestureOwner.SPEED &&
                            abs(deltaX) > 10f
                          ) {
                            gestureType = "speed_control"
                          } else {
                            gestureType =
                              if (isHorizontalDrag) {
                                "horizontal"
                              } else if (
                                isVerticalDrag &&
                                !isVerticalGestureDeadZone &&
                                claimGesture(GestureOwner.VERTICAL)
                              ) {
                                "vertical"
                              } else {
                                null
                              }
                          }
                        }
                      }

                      // Initialize gesture-specific state
                      when (gestureType) {
                        "speed_control" -> {
                          dynamicSpeedStartX = currentPosition.x
                          dynamicSpeedStartValue = viewModel.activePlaybackSpeed()
                        }
                        "vertical" -> {
                          if ((brightnessGesture || volumeGesture) && !isLongPressing) {
                            isVerticalGestureActive = true
                            startingY = 0f
                            mpvVolumeStartingY = 0f
                            originalVolumePercent = currentVolumePercent
                            originalMPVVolume = currentMPVVolume
                            originalBrightness = currentBrightness
                            lastVolumePercentValue = currentVolumePercent
                            lastMPVVolumeValue = currentMPVVolume ?: 100
                            lastBrightnessValue = currentBrightness
                            originalSubtitlePosition =
                              PlaybackSession.getPropertyIntNow("sub-pos") ?: subtitlesPreferences.subPos.get()
                            lastSubtitlePosition = PlaybackSession.getPropertyIntNow("sub-pos") ?: subtitlesPreferences.subPos.get()
                          }
                        }
                        "subtitle_vertical" -> {
                          isVerticalGestureActive = true
                          startingY = 0f
                          originalSubtitlePosition =
                            getSubtitlePosition(subtitleGestureLane ?: SubtitleLane.Primary, size.width.toFloat(), size.height.toFloat())
                          lastSubtitlePosition = originalSubtitlePosition
                        }
                      }
                    }

                    // Handle the appropriate gesture
                    when (gestureType) {
                      "playlist_swipe" -> {
                        viewModel.playlistSwipeOffset.value = deltaY
                        change.consume()
                      }
                      "speed_control" -> {
                        if (isLongPressing && isDynamicSpeedControlActive &&
                          (if (viewModel.isNativeEngineActive()) viewModel.isNativePlaying() else paused == false)
                        ) {
                          change.consume()

                          val speedPresets = holdSpeedPresets
                          val screenWidth = size.width.toFloat()

                          val deltaX = currentPosition.x - dynamicSpeedStartX
                          val deltaY = currentPosition.y - startPosition.y
                          val swipeDetectionThreshold = 10.dp.toPx()
                          val speedLockThreshold = 60.dp.toPx()

                          if (deltaY < -speedLockThreshold && !isSpeedLocked) {
                            isSpeedLocked = true
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            viewModel.playerUpdate.update {
                              PlayerUpdates.ShowText(context.getString(R.string.player_speed_gesture_locked))
                            }
                          } else if (deltaY > speedLockThreshold && isSpeedLocked) {
                            isSpeedLocked = false
                            isDynamicSpeedControlActive = false
                            originalSpeed = 1f
                              viewModel.setPlaybackSpeed(originalSpeed)
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            viewModel.playerUpdate.update {
                              PlayerUpdates.ShowText(context.getString(R.string.player_speed_gesture_restored))
                            }
                            return@forEach
                          }

                          if (!isSpeedLocked && !hasSwipedEnough && abs(deltaX) >= swipeDetectionThreshold) {
                            hasSwipedEnough = true
                            viewModel.playerUpdate.update { PlayerUpdates.DynamicSpeedControl(lastAppliedSpeed) }
                          }

                          if (hasSwipedEnough && !isSpeedLocked) {
                            val presetsRange = speedPresets.size - 1
                            val indexDelta = (deltaX / screenWidth) * presetsRange * 3.5f

                            val startIndex =
                              speedPresets
                                .indexOfFirst {
                                  abs(it - dynamicSpeedStartValue) < 0.01f
                                }.takeIf { it >= 0 } ?: speedPresets
                                .indexOfFirst {
                                  it >= dynamicSpeedStartValue
                                }.takeIf { it >= 0 } ?: speedPresets.lastIndex

                            val newIndex = (startIndex + indexDelta.toInt()).coerceIn(0, speedPresets.size - 1)
                            val newSpeed = speedPresets[newIndex]

                            if (abs(lastAppliedSpeed - newSpeed) > 0.01f) {
                              haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                              lastAppliedSpeed = newSpeed
                            viewModel.setPlaybackSpeed(newSpeed)
                              viewModel.playerUpdate.update { PlayerUpdates.DynamicSpeedControl(newSpeed) }
                            }
                          }
                        }
                      }
                      "subtitle_vertical" -> {
                        if (isSubtitleHoldActive) {
                          if (startingY == 0f) startingY = currentPosition.y
                          val newSubtitlePosition =
                            (
                              originalSubtitlePosition -
                                ((startingY - currentPosition.y) * subtitlePositionGestureSens).toInt()
                            ).coerceIn(0, 150)

                          if (newSubtitlePosition != lastSubtitlePosition) {
                            viewModel.changeSubtitlePositionTo(newSubtitlePosition, subtitleGestureLane ?: SubtitleLane.Primary)
                            lastSubtitlePosition = newSubtitlePosition
                            subtitleOutlineState.value =
                              SubtitleOutlineState(subtitleGestureLane ?: SubtitleLane.Primary, newSubtitlePosition)
                          }

                          change.consume()
                        }
                      }
                      "vertical" -> {
                        if ((brightnessGesture || volumeGesture) && !isLongPressing) {
                          val amount = currentPosition.y - startPosition.y

                          val changeVolume: () -> Unit = {
                            val isIncreasingVolumeBoost: (Float) -> Boolean = {
                              volumeBoostingCap > 0 &&
                                currentVolumePercent == 100 &&
                                (currentMPVVolume ?: 100) - 100 < volumeBoostingCap &&
                                amount < 0
                            }
                            val isDecreasingVolumeBoost: (Float) -> Boolean = {
                              volumeBoostingCap > 0 &&
                                currentVolumePercent == 100 &&
                                (currentMPVVolume ?: 100) - 100 in 1..volumeBoostingCap &&
                                amount > 0
                            }

                            if (isIncreasingVolumeBoost(amount) || isDecreasingVolumeBoost(amount)) {
                              if (mpvVolumeStartingY == 0f) {
                                startingY = 0f
                                originalVolumePercent = currentVolumePercent
                                mpvVolumeStartingY = currentPosition.y
                              }
                              val newMPVVolume =
                                calculateNewVerticalGestureValue(
                                  originalMPVVolume ?: 100,
                                  mpvVolumeStartingY,
                                  currentPosition.y,
                                  mpvVolumeGestureSens,
                                ).coerceIn(100..volumeBoostingCap + 100)

                              if (newMPVVolume != lastMPVVolumeValue) {
                                viewModel.changeMPVVolumeTo(newMPVVolume)
                                lastMPVVolumeValue = newMPVVolume
                              }
                            } else {
                              if (startingY == 0f) {
                                mpvVolumeStartingY = 0f
                                originalMPVVolume = currentMPVVolume
                                startingY = currentPosition.y
                              }
                              val newVolumePercent =
                                calculateNewVerticalGestureValue(
                                  originalVolumePercent,
                                  startingY,
                                  currentPosition.y,
                                  volumeGestureSens,
                                ).coerceIn(0, 100)

                              if (newVolumePercent != lastVolumePercentValue) {
                                viewModel.changeVolumePercentTo(
                                  newVolumePercent,
                                  showUi = !showVolumeGestureOverlay,
                                )
                                lastVolumePercentValue = newVolumePercent
                              }
                            }

                            viewModel.displayVolumeSlider()
                          }
                          val changeBrightness: () -> Unit = {
                            if (startingY == 0f) startingY = currentPosition.y
                            val newBrightness =
                              calculateNewVerticalGestureValue(
                                originalBrightness,
                                startingY,
                                currentPosition.y,
                                brightnessGestureSens,
                              )

                            if (abs(newBrightness - lastBrightnessValue) > 0.001f) {
                              viewModel.changeBrightnessTo(newBrightness)
                              lastBrightnessValue = newBrightness
                            }

                            viewModel.displayBrightnessSlider()
                          }
                          when {
                            volumeGesture && brightnessGesture -> {
                              if (swapVolumeAndBrightness) {
                                if (currentPosition.x > size.width / 2) changeBrightness() else changeVolume()
                              } else {
                                if (currentPosition.x < size.width / 2) changeBrightness() else changeVolume()
                              }
                            }
                            brightnessGesture -> changeBrightness()
                            volumeGesture -> changeVolume()
                            else -> {}
                          }

                          change.consume()
                        }
                      }
                    }
                  }
                }
              } else if (pointerCount > 1) {
                // Multi-finger gesture detected
                pointerActiveForLongPress = false
                speedHoldPending = false
                longPressJob.cancel()
                if (gestureType != null) {
                  when (gestureType) {
                    "playlist_swipe" -> {
                      viewModel.isPlaylistSwipeActive.value = false
                    }
                    "vertical",
                    "subtitle_vertical",
                    -> {
                      if (brightnessGesture || volumeGesture || isSubtitleHoldActive) {
                        isVerticalGestureActive = false
                        startingY = 0f
                        lastVolumePercentValue = currentVolumePercent
                        lastMPVVolumeValue = currentMPVVolume ?: 100
                        lastBrightnessValue = currentBrightness
                      }
                    }
                  }
                  gestureType = null
                }
                when (gestureOwner) {
                  GestureOwner.SPEED,
                  GestureOwner.VERTICAL,
                  GestureOwner.SUBTITLE_VERTICAL,
                  GestureOwner.PLAYLIST,
                  -> gestureOwner = null
                  else -> Unit
                }
                break
              }
            } while (event.changes.any { it.pressed })
            } finally {
              // Always clean up gesture state even if Compose cancels this pointerInput mid-touch.
              pointerActiveForLongPress = false
              speedHoldPending = false
              longPressJob.cancel()

              if (isLongPressing) {
                isLongPressing = false
                isDynamicSpeedControlActive = false
                hasSwipedEnough = false
                if (!isSpeedLocked) {
                  // A single restore avoids rebuilding the MPV audio filter chain five times.
                  // Restore synchronously: rememberCoroutineScope is cancelled when the
                  // composition is disposed mid-hold, which would otherwise skip the restore
                  // and leave playback stuck at HOLD_SPEED.
                  val restoreCommands = SpeedGesturePolicy.restore(originalSpeed, isSpeedLocked)
                  restoreCommands.forEach { command ->
                    viewModel.setPlaybackSpeed(command.speed)
                  }
                }
                viewModel.playerUpdate.update { PlayerUpdates.None }
              }

              if (isSubtitleHoldActive) {
                isSubtitleHoldActive = false
                subtitleOutlineState.value = null
                viewModel.playerUpdate.update { PlayerUpdates.None }
              }

              if (gestureType == "playlist_swipe") {
                viewModel.isPlaylistSwipeActive.value = false
              }

              if (isVerticalGestureActive || gestureType == "vertical" || gestureType == "subtitle_vertical") {
                isVerticalGestureActive = false
                startingY = 0f
                lastVolumePercentValue = currentVolumePercent
                lastMPVVolumeValue = currentMPVVolume ?: 100
                lastBrightnessValue = currentBrightness
              }

              when (gestureOwner) {
                GestureOwner.SPEED,
                GestureOwner.VERTICAL,
                GestureOwner.SUBTITLE_VERTICAL,
                GestureOwner.PLAYLIST,
                -> gestureOwner = null
                else -> Unit
              }
            }
          }
        }.pointerInput(
          pinchToZoomGesture,
          pinchToZoomSubtitles,
          panAndZoomEnabled,
          areControlsLocked,
          isVerticalGestureActive,
          translationOverlayActive,
        ) {
          if ((!pinchToZoomGesture && !pinchToZoomSubtitles && !panAndZoomEnabled) ||
            areControlsLocked ||
            isVerticalGestureActive
          ) {
            return@pointerInput
          }

          awaitEachGesture {
            var zoom = 0f
            var gestureStarted = false
            var prevDist = 0f
            var prevMidX = 0f
            var prevMidY = 0f

            var isSubZoomMode = false
            var subtitlePinchLane = SubtitleLane.Primary
            var initialSubScale = 1.0f
            var initialDist = 1.0f
            var lastCalculatedSubScale = 1.0f

            var currentPanX = 0f
            var currentPanY = 0f
            var sw = 0f
            var sh = 0f

            val down = awaitFirstDown(requireUnconsumed = false)
            beginGesture(down.id.value, down.uptimeMillis)

            try {
              do {
              val event = awaitPointerEvent()
              val pressed = event.changes.filter { it.pressed }

              if (pressed.size == 2) {
                if (!claimGesture(GestureOwner.PINCH)) continue
                val p1 = pressed[0].position
                val p2 = pressed[1].position
                val dx = p2.x - p1.x
                val dy = p2.y - p1.y
                val dist = sqrt((dx * dx + dy * dy).toDouble()).toFloat()
                val midX = (p1.x + p2.x) / 2f
                val midY = (p1.y + p2.y) / 2f

                if (prevDist == 0f) {
                  // First frame — capture baseline
                  prevDist = dist
                  prevMidX = midX
                  prevMidY = midY

                  sw = size.width.toFloat()
                  sh = size.height.toFloat()

                  currentPanX = viewModel.videoPanX.value
                  currentPanY = viewModel.videoPanY.value

                  val primaryTouches =
                    pressed.map { touch -> subtitleTouchAt(SubtitleLane.Primary, touch.position.x, touch.position.y, sw, sh) }
                  val secondaryTouches =
                    pressed.map { touch -> subtitleTouchAt(SubtitleLane.Secondary, touch.position.x, touch.position.y, sw, sh) }
                  val primaryDistance = primaryTouches.filter { it.first }.minOfOrNull { it.second } ?: Float.POSITIVE_INFINITY
                  val secondaryDistance = secondaryTouches.filter { it.first }.minOfOrNull { it.second } ?: Float.POSITIVE_INFINITY
                  val touchedSubtitleLane =
                    resolveSubtitleLaneForTouch(
                      primaryHit = primaryTouches.any { it.first },
                      secondaryHit = secondaryTouches.any { it.first },
                      primaryAnchorDistance = primaryDistance,
                      secondaryAnchorDistance = secondaryDistance,
                    )

                  if (pinchToZoomSubtitles && touchedSubtitleLane != null) {
                    subtitlePinchLane = touchedSubtitleLane
                    isSubZoomMode = true
                    initialSubScale = getSubtitleScale(subtitlePinchLane)
                    initialDist = dist
                    lastCalculatedSubScale = initialSubScale
                  } else if (pinchToZoomGesture || panAndZoomEnabled) {
                    isSubZoomMode = false
                    zoom = viewModel.videoZoom.value
                  } else {
                    isSubZoomMode = false
                  }
                } else {
                  if (isSubZoomMode) {
                    if (!gestureStarted && abs(dist - initialDist) > 5f) {
                      gestureStarted = true
                    }

                    if (gestureStarted && initialDist > 0f) {
                      val currentSubScale = (initialSubScale * (dist / initialDist)).coerceIn(0.1f, 5.0f)
                      lastCalculatedSubScale = currentSubScale
                      viewModel.setSubtitleScale(currentSubScale, subtitlePinchLane)
                      viewModel.playerUpdate.update { PlayerUpdates.SubtitleZoom(currentSubScale) }
                    }
                  } else if (pinchToZoomGesture || panAndZoomEnabled) {
                    // Activate on pinch movement OR 2-finger pan movement (works while playing or paused)
                    val distDelta = abs(dist - prevDist)
                    val midDeltaX = abs(midX - prevMidX)
                    val midDeltaY = abs(midY - prevMidY)
                    val allowZoom = pinchToZoomGesture && prevDist > 0f && distDelta > 0.5f
                    val allowPan = panAndZoomEnabled

                    if (!gestureStarted && (distDelta > 5f || (allowPan && (midDeltaX > 3f || midDeltaY > 3f)))) {
                      gestureStarted = true
                      if (pinchToZoomGesture && distDelta > 5f) {
                        viewModel.playerUpdate.update { PlayerUpdates.VideoZoom }
                      }
                    }

                    if (gestureStarted) {
                      val (renderedVideoWidth, renderedVideoHeight) =
                        VideoZoomPanMath.renderedVideoDimensions(
                          viewportWidth = sw,
                          viewportHeight = sh,
                          videoAspect = currentVideoAspect,
                          customAspectRatio = currentCustomAspectRatio,
                          sourceAspect =
                            VideoAspectGeometry.currentEffectiveDisplayAspect() ?: videoAspectState,
                          cropScale = viewModel.activeMpvCropScale,
                        )
                      val updated =
                        VideoZoomPanMath.stepPinchAndPan(
                          currentZoom = zoom,
                          currentPanX = currentPanX,
                          currentPanY = currentPanY,
                          prevDist = prevDist,
                          dist = dist,
                          prevMidX = prevMidX,
                          prevMidY = prevMidY,
                          midX = midX,
                          midY = midY,
                          viewportWidth = sw,
                          viewportHeight = sh,
                          allowZoom = allowZoom,
                          allowPan = allowPan,
                          contentWidth = renderedVideoWidth,
                          contentHeight = renderedVideoHeight,
                        )
                      viewModel.setVideoZoomAndPan(updated.zoom, updated.panX, updated.panY)
                      zoom = viewModel.videoZoom.value
                      currentPanX = viewModel.videoPanX.value
                      currentPanY = viewModel.videoPanY.value
                    }
                  }

                  prevDist = dist
                  prevMidX = midX
                  prevMidY = midY
                }

                pressed.forEach { it.consume() }
              } else if (pressed.size < 2 && prevDist != 0f) {
                break
              }
            } while (event.changes.any { it.pressed })
            } finally {
              if (isSubZoomMode && gestureStarted) {
                if (subtitlePinchLane == SubtitleLane.Secondary) {
                  subtitlesPreferences.secondarySubScale.set(lastCalculatedSubScale)
                } else {
                  subtitlesPreferences.subScale.set(lastCalculatedSubScale)
                }
              }

              releaseGesture(GestureOwner.PINCH)
              if (gestureStarted) {
                viewModel.playerUpdate.update { PlayerUpdates.None }
              }
            }
          }
        }.pointerInput(
          horizontalSwipeToSeek,
          areControlsLocked,
          gesturePreferences,
          isVerticalGestureActive,
          swipeSubtitlesToSeekDialog,
          isSwipeSubtitlesInverted,
          anyPanelShown,
        ) {
          if ((!horizontalSwipeToSeek && !swipeSubtitlesToSeekDialog) ||
            areControlsLocked ||
            isVerticalGestureActive
          ) {
            return@pointerInput
          }

          awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            beginGesture(down.id.value, down.uptimeMillis)
            val startPosition = down.position
            val startTime = System.currentTimeMillis()
            val subtitleTouchLane =
              if (swipeSubtitlesToSeekDialog) {
                subtitleLaneAtPoint(startPosition.x, startPosition.y, size.width.toFloat(), size.height.toFloat())
              } else {
                null
              }
            val isSubtitleTouch = subtitleTouchLane != null

            var gestureType: String? = null
            var hasStartedSeeking = false
            var initialVideoPosition = 0f
            var pendingSeekPosition: Float? = null
            // Use the sensitivity preference instead of hardcoded value
            val seekSensitivity = horizontalSwipeSensitivity

            try {
              do {
              val event = awaitPointerEvent()
              val pointerCount = event.changes.count { it.pressed }

              if (pointerCount == 1) {
                event.changes.forEach { change ->
                  if (change.pressed) {
                    val currentPosition = change.position
                    val deltaX = currentPosition.x - startPosition.x
                    val deltaY = currentPosition.y - startPosition.y
                    val timeSinceStart = System.currentTimeMillis() - startTime

                    if (
                      gestureType == null &&
                      isSubtitleTouch &&
                      abs(deltaX) > 40f &&
                      abs(deltaX) > abs(deltaY) * 2f &&
                      claimGesture(GestureOwner.SUBTITLE_SEEK)
                    ) {
                      gestureType = "subtitle_dialog_seek"
                      hasStartedSeeking = true
                      val isForward = if (isSwipeSubtitlesInverted) deltaX < 0 else deltaX > 0
                      val direction = if (isForward) "1" else "-1"
                      val track = if (subtitleTouchLane == SubtitleLane.Secondary) "secondary" else "primary"
                      PlaybackSession.command("sub-seek", direction, track)
                      haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                      viewModel.playerUpdate.update {
                        PlayerUpdates.ShowText(
                          context.getString(
                            if (isForward) R.string.player_next_dialog else R.string.player_previous_dialog,
                          ),
                        )
                      }
                      change.consume()
                    }

                    if (gestureType == "subtitle_dialog_seek") {
                      change.consume()
                    }

                    // Only activate if this is clearly a horizontal gesture
                    // and not conflicting with other gestures
                    if (gestureType == null &&
                      gestureOwner == null &&
                      !speedHoldPending &&
                      !suppressHorizontalSeekForPointer &&
                      horizontalSwipeToSeek &&
                      !isSubtitleTouch &&
                      abs(deltaX) > 30f &&
                      abs(deltaX) > abs(deltaY) * 2f &&
                      // Must be strongly horizontal
                      timeSinceStart > 100L &&
                      // Avoid conflicts with double-tap
                      !isLongPressing &&
                      // Don't conflict with long press
                      !isDynamicSpeedControlActive &&
                      // Don't conflict with speed control
                      !anyPanelShown
                    ) { // Only when no panels are shown
                      if (claimGesture(GestureOwner.HORIZONTAL_SEEK)) {
                        gestureType = "horizontal_seek"
                        hasStartedSeeking = true
                        initialVideoPosition = if (viewModel.isNativeEngineActive()) {
                          viewModel.nativePlaybackPositionSeconds().toFloat()
                        } else {
                          position?.toFloat() ?: 0f
                        }
                        pendingSeekPosition = initialVideoPosition

                        // Show seekbar and start seeking mode (same as seekbar scrubbing)
                        viewModel.showSeekBar()
                        change.consume()
                      }
                    }

                    if (gestureType == "horizontal_seek" && hasStartedSeeking) {
                      // Calculate seek amount based on horizontal movement
                      val seekAmount = deltaX * seekSensitivity
                      val targetPosition = (initialVideoPosition + seekAmount).coerceAtLeast(0f)
                      val maxDuration = if (viewModel.isNativeEngineActive()) {
                        viewModel.nativePlaybackDurationSeconds().toFloat()
                      } else {
                        duration?.toFloat() ?: 0f
                      }
                      val clampedPosition = targetPosition.coerceAtMost(maxDuration)
                      pendingSeekPosition = clampedPosition
                      viewModel.seekPreviewTo(clampedPosition)

                      // Format and display time position updates
                      val currentPos = clampedPosition.toInt()
                      val seekDelta = (clampedPosition - initialVideoPosition).toInt()

                      val currentTimeStr = formatSeekTime(currentPos)

                      // Format seek delta with +/- prefix
                      val deltaStr =
                        if (seekDelta >= 0) {
                          "+${formatSeekTime(seekDelta)}"
                        } else {
                          "-${formatSeekTime(-seekDelta)}"
                        }

                      // Use PlayerUpdates system like zoom updates
                      viewModel.playerUpdate.update {
                        PlayerUpdates.HorizontalSeek(currentTimeStr, deltaStr)
                      }

                      change.consume()
                    }
                  }
                }
              } else if (pointerCount > 1) {
                // Multi-finger detected, cancel horizontal seek
                if (hasStartedSeeking) {
                  hasStartedSeeking = false
                  // Clean up seeking state without showing controls
                  viewModel.playerUpdate.update { PlayerUpdates.None }
                  if (gestureType == "horizontal_seek") {
                    viewModel.hideSeekBar()
                  }
                }
                releaseGesture(GestureOwner.HORIZONTAL_SEEK)
                releaseGesture(GestureOwner.SUBTITLE_SEEK)
                break
              }
            } while (event.changes.any { it.pressed })

            // Apply the final seek when gesture ends
            if (hasStartedSeeking) {
              pendingSeekPosition?.let { viewModel.seekTo(it.toInt()) }
              if (gestureType == "subtitle_dialog_seek") {
                coroutineScope.launch {
                  delay(300)
                  viewModel.playerUpdate.update { PlayerUpdates.None }
                }
              } else {
                // Clear the horizontal seek update and hide seekbar after a short delay
                coroutineScope.launch {
                  delay(300)
                  viewModel.playerUpdate.update { PlayerUpdates.None }
                  viewModel.hideSeekBar()
                }
              }
            }
            } finally {
              releaseGesture(GestureOwner.HORIZONTAL_SEEK)
              releaseGesture(GestureOwner.SUBTITLE_SEEK)
            }
          }
        },
  ) {
    SubtitleRepositionOutline(
      outlineState = subtitleOutlineState,
      viewportSizeState = viewportSizeState,
      nativeSubtitleCueText = viewModel.nativeSubtitleCueText,
      isNativeEngineActive = viewModel::isNativeEngineActive,
      anchorY = { lane, position, width, height -> getSubtitleScreenY(position, width, height, lane) },
    )
  }
}

private data class SubtitleOutlineState(
  val lane: SubtitleLane,
  val position: Int,
)

@Composable
private fun SubtitleRepositionOutline(
  outlineState: State<SubtitleOutlineState?>,
  viewportSizeState: State<IntSize>,
  nativeSubtitleCueText: StateFlow<String>,
  isNativeEngineActive: () -> Boolean,
  anchorY: (SubtitleLane, Int, Float, Float) -> Float,
) {
  val outline = outlineState.value
  val viewport = viewportSizeState.value
  if (outline == null || viewport.width <= 0 || viewport.height <= 0) return
  val nativeCueText by nativeSubtitleCueText.collectAsState()
  val width = viewport.width.toFloat()
  val height = viewport.height.toFloat()
  Canvas(modifier = Modifier.fillMaxSize()) {
    val anchor = anchorY(outline.lane, outline.position, width, height)
    val bounds =
      getSubtitleOutlineBounds(
        screenWidth = width,
        screenHeight = height,
        lane = outline.lane,
        anchorY = anchor,
        nativeCueText = nativeCueText.takeIf { isNativeEngineActive() },
      )
    val topLeft = Offset(bounds.left, bounds.top)
    val size = Size(bounds.right - bounds.left, bounds.bottom - bounds.top)
    if (size.width <= 0f || size.height <= 0f) return@Canvas
    val cornerRadius = CornerRadius(12.dp.toPx())
    drawRoundRect(
      color = Color.Black.copy(alpha = 0.75f),
      topLeft = topLeft,
      size = size,
      cornerRadius = cornerRadius,
      style = Stroke(width = 4.dp.toPx()),
    )
    drawRoundRect(
      color = Color.White,
      topLeft = topLeft,
      size = size,
      cornerRadius = cornerRadius,
      style = Stroke(width = 2.dp.toPx()),
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DoubleTapToSeekOvals(
  amount: Int,
  text: String?,
  showOvals: Boolean,
  showSeekIcon: Boolean,
  showSeekTime: Boolean,
  interactionSource: MutableInteractionSource,
  modifier: Modifier = Modifier,
) {
  val gesturePreferences = koinInject<GesturePreferences>()
  val doubleTapSeekAreaWidth by gesturePreferences.doubleTapSeekAreaWidth.collectAsState()
  val seekAreaFraction = doubleTapSeekAreaWidth / 100f
  val seekOverlayTextStyle =
    MaterialTheme.typography.headlineSmall.copy(
      fontSize = 22.sp,
      fontWeight = FontWeight.Bold,
      fontFeatureSettings = "tnum",
    )

  val alpha by animateFloatAsState(if (amount == 0) 0f else 0.2f, label = "double_tap_animation_alpha")

  // Scale animation for text
  var scaleTarget by remember { mutableStateOf(1f) }
  val scale by animateFloatAsState(
    targetValue = scaleTarget,
    animationSpec =
      spring(
        dampingRatio = AppMotion.Spatial.Expressive.dampingRatio,
        stiffness = AppMotion.Spatial.Expressive.stiffness,
      ),
    label = "text_scale",
  )

  LaunchedEffect(amount) {
    if (amount != 0) {
      scaleTarget = 1.2f
      delay(100)
      scaleTarget = 1f
    } else {
      scaleTarget = 1f
    }
  }

  Box(
    modifier = modifier.fillMaxSize(),
    contentAlignment = if (amount > 0) Alignment.CenterEnd else Alignment.CenterStart,
  ) {
    CompositionLocalProvider(
      LocalRippleConfiguration provides playerRippleConfiguration,
    ) {
      if (amount != 0) {
        Box(
          modifier =
            Modifier
              .fillMaxHeight()
              .fillMaxWidth(seekAreaFraction),
          contentAlignment = Alignment.Center,
        ) {
          if (showOvals) {
            Box(
              modifier =
                Modifier
                  .fillMaxSize()
                  .clip(if (amount > 0) RightSideOvalShape else LeftSideOvalShape)
                  .background(Color.White.copy(alpha))
                  .indication(interactionSource, ripple()),
            )
          }
          if (showSeekIcon || showSeekTime) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.Center,
            ) {
              if (amount < 0) {
                CombiningChevronsAnimation(isRight = false, trigger = amount)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                  text = String.format("%+3d", amount),
                  style = seekOverlayTextStyle,
                  textAlign = TextAlign.Center,
                  color = Color.White,
                  modifier = Modifier.scale(scale),
                )
              } else {
                Text(
                  text = String.format("%+3d", amount),
                  style = seekOverlayTextStyle,
                  textAlign = TextAlign.Center,
                  color = Color.White,
                  modifier = Modifier.scale(scale),
                )
                Spacer(modifier = Modifier.width(8.dp))
                CombiningChevronsAnimation(isRight = true, trigger = amount)
              }
            }
          }
        }
      }
    }
  }
}

fun calculateNewVerticalGestureValue(
  originalValue: Int,
  startingY: Float,
  newY: Float,
  sensitivity: Float,
): Int = originalValue + ((startingY - newY) * sensitivity).roundToInt()

fun calculateNewVerticalGestureValue(
  originalValue: Float,
  startingY: Float,
  newY: Float,
  sensitivity: Float,
): Float = originalValue + ((startingY - newY) * sensitivity)

private fun formatSeekTime(seconds: Int): String {
  val absSeconds = kotlin.math.abs(seconds)
  val hours = absSeconds / 3600
  val minutes = (absSeconds % 3600) / 60
  val secs = absSeconds % 60
  return if (hours > 0) {
    String.format("%d:%02d:%02d", hours, minutes, secs)
  } else {
    String.format("%02d:%02d", minutes, secs)
  }
}

@Composable
fun CombiningChevronsAnimation(
  isRight: Boolean,
  trigger: Int,
  modifier: Modifier = Modifier,
) {
  // Use one animation instance. Restarting the same Animatable cancels the previous run instead
  // of composing another moving chevron on every Native double-tap.
  val progress = remember { Animatable(0f) }

  LaunchedEffect(trigger) {
    if (trigger != 0) {
      progress.snapTo(0f)
      progress.animateTo(
        targetValue = 1f,
        animationSpec =
          spring(
            dampingRatio = AppMotion.Spatial.Standard.dampingRatio,
            stiffness = AppMotion.Spatial.Standard.stiffness,
          ),
      )
    } else {
      progress.snapTo(0f)
    }
  }

  Row(
    modifier =
      if (isRight) {
        modifier
      } else {
        modifier.scale(scaleX = -1f, scaleY = 1f)
      },
  ) {
    Box {
      // Static Chevron
      Icon(
        imageVector = Icons.RoundedFilled.KeyboardArrowRight,
        contentDescription = null,
        tint = Color.White,
        modifier = Modifier.size(48.dp),
      )

      MovingChevron(progress = progress)
    }
  }
}

@Composable
fun MovingChevron(progress: Animatable<Float, AnimationVector1D>) {
  val startOffsetDp = -15.dp
  Icon(
    imageVector = Icons.RoundedFilled.KeyboardArrowRight,
    contentDescription = null,
    tint = Color.White,
    modifier =
      Modifier
        .size(48.dp)
        .graphicsLayer {
          val p = 1f - progress.value
          alpha = p
          translationX = startOffsetDp.toPx() * p
        },
  )
}
