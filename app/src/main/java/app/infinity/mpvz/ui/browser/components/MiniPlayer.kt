/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.browser.components

import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.lifecycle.repeatOnLifecycle
import app.infinity.mpvz.ui.player.AudioPlaybackResumeStore
import app.infinity.mpvz.ui.player.AudioPlaybackResumeSnapshot
import app.infinity.mpvz.ui.player.EmbeddedMotionArtwork
import app.infinity.mpvz.ui.player.MotionArtworkImage
import app.infinity.mpvz.ui.player.rememberMotionArtworkDrawable
import app.infinity.mpvz.presentation.components.RemoteImageLoader
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.gestures.detectTapGestures
import `is`.xyz.mpv.MPVLib
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.infinity.mpvz.R
import app.infinity.mpvz.domain.thumbnail.EmbeddedArtworkResolver
import app.infinity.mpvz.domain.thumbnail.MusicArtworkPolicy
import app.infinity.mpvz.preferences.AppearancePreferences
import androidx.compose.ui.graphics.drawscope.clipPath
import app.infinity.mpvz.ui.player.controls.components.drawGlassSeekbarCircleKnob
import app.infinity.mpvz.ui.player.controls.components.drawGlassSeekbarPillKnob
import app.infinity.mpvz.ui.player.controls.components.drawNormalSeekbarMorphKnob
import app.infinity.mpvz.ui.player.controls.components.drawSlimGlassFunnelTip
import app.infinity.mpvz.ui.player.controls.components.drawStandardSeekbarMorphKnob
import app.infinity.mpvz.ui.player.controls.components.drawThickSeekbarMorphKnob
import app.infinity.mpvz.ui.player.controls.components.drawWavySeekbarMorphKnob
import app.infinity.mpvz.preferences.PlayerPreferences
import app.infinity.mpvz.preferences.preference.collectAsState
import app.infinity.mpvz.ui.browser.NavigationBarState
import app.infinity.mpvz.ui.icons.Icon
import app.infinity.mpvz.ui.icons.Icons
import app.infinity.mpvz.ui.player.DeclaredPlaybackMediaKind
import app.infinity.mpvz.ui.player.MediaPlaybackService
import app.infinity.mpvz.ui.player.controls.MiniPlayerDismissGesturePolicy
import app.infinity.mpvz.ui.player.PlaybackPhase
import app.infinity.mpvz.ui.player.PlaybackSession
import app.infinity.mpvz.ui.player.PlayerActivity
import app.infinity.mpvz.ui.player.LocalBrowserMusicSheet
import app.infinity.mpvz.ui.player.fadeUnderBrowserMusicSheet
import app.infinity.mpvz.ui.player.TrackNode
import app.infinity.mpvz.ui.player.declaredMediaKind
import app.infinity.mpvz.ui.player.toObject
import app.infinity.mpvz.ui.player.controls.MiniPlayerTransitionAnchor
import app.infinity.mpvz.ui.player.controls.miniPlayerScreenBounds
import app.infinity.mpvz.ui.player.controls.MiniPlayerArtworkTarget
import app.infinity.mpvz.ui.preferences.components.settingsGlassContainerColor
import app.infinity.mpvz.ui.preferences.components.settingsGlassEnabled
import app.infinity.mpvz.ui.preferences.components.settingsGlassSurface
import app.infinity.mpvz.ui.theme.BrowserGlassSurface
import app.infinity.mpvz.ui.utils.LocalBackStack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.koin.compose.koinInject
import okhttp3.OkHttpClient
import kotlin.math.abs
import kotlin.math.roundToInt
import app.infinity.mpvz.ui.player.browserMusicSheetDrag

object MusicMiniPlayerHandoff {
  @Volatile var suppressNextEnter: Boolean = false

  /**
   * A music minimize hosted by PlayerActivity (the first song opened from the library). The
   * service reports foreground only once PlayerActivity has left, so without this the real mini
   * player stayed hidden for the whole morph and then slid in afterwards: the page "vanished" and
   * only then turned into the mini player. While this is not Idle the library shows the mini
   * player at once, under the fading page, exactly like the in-app sheet does.
   */
  private val _activityMinimize = MutableStateFlow(ActivityMinimizePhase.Idle)
  val activityMinimize: StateFlow<ActivityMinimizePhase> = _activityMinimize.asStateFlow()

  fun onActivityMinimizeProgress(minimizing: Boolean) {
    _activityMinimize.value = ActivityMinimizePolicy.onProgress(_activityMinimize.value, minimizing)
  }

  fun onActivityPageDisposed() {
    _activityMinimize.value = ActivityMinimizePolicy.onPageDisposed(_activityMinimize.value)
  }

  fun onServiceForeground() {
    _activityMinimize.value = ActivityMinimizePhase.Idle
  }

  fun expireLanded() {
    _activityMinimize.compareAndSet(ActivityMinimizePhase.Landed, ActivityMinimizePhase.Idle)
  }
}

enum class ActivityMinimizePhase { Idle, Morphing, Landed }

/** Pure transitions for [MusicMiniPlayerHandoff.activityMinimize]; unit tested. */
internal object ActivityMinimizePolicy {
  /** Landed waits this long for the service to report foreground before giving up. */
  const val LANDED_TIMEOUT_MS = 4_000L

  fun onProgress(phase: ActivityMinimizePhase, minimizing: Boolean): ActivityMinimizePhase =
    when {
      minimizing -> ActivityMinimizePhase.Morphing
      // Grown back to full inside PlayerActivity: the real mini player hides again.
      phase == ActivityMinimizePhase.Morphing -> ActivityMinimizePhase.Idle
      else -> phase
    }

  /** The page went away mid-morph or landed: keep the mini player until the service takes over. */
  fun onPageDisposed(phase: ActivityMinimizePhase): ActivityMinimizePhase =
    if (phase == ActivityMinimizePhase.Morphing) ActivityMinimizePhase.Landed else phase

  fun showsMiniPlayer(isServiceRunning: Boolean, phase: ActivityMinimizePhase, isAudioOnlyItem: Boolean): Boolean =
    isServiceRunning || (isAudioOnlyItem && phase != ActivityMinimizePhase.Idle)

  /** No slide/fade while the morph lands on it; the morph is the enter animation. */
  fun skipsEnterAnimation(suppressNextEnter: Boolean, phase: ActivityMinimizePhase): Boolean =
    suppressNextEnter || phase != ActivityMinimizePhase.Idle

  /**
   * A session is live whenever there is a current item in an active phase, including while
   * PlayerActivity is in front (the service then reports not-foreground). The resume card must
   * never be offered behind a live session.
   */
  fun sessionLive(hasCurrentItem: Boolean, phase: PlaybackPhase): Boolean =
    hasCurrentItem &&
      phase != PlaybackPhase.IDLE &&
      phase != PlaybackPhase.STOPPING &&
      phase != PlaybackPhase.UNINITIALIZED &&
      phase != PlaybackPhase.ERROR
}

@Composable
fun MiniPlayer(modifier: Modifier = Modifier) {
  val isServiceRunning by MediaPlaybackService.foregroundActive.collectAsStateWithLifecycle()
  val activityMinimize by MusicMiniPlayerHandoff.activityMinimize.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val sessionState by PlaybackSession.state.collectAsStateWithLifecycle()
  val playerPreferences: PlayerPreferences = koinInject()
  val enableVideoMiniPlayer by playerPreferences.enableVideoMiniPlayer.collectAsState()

  val backstack = LocalBackStack.current
  val currentScreen = backstack.lastOrNull()
  val isSettingsScreen = currentScreen != null &&
    (currentScreen.javaClass.name.startsWith("app.infinity.mpvz.ui.preferences") ||
     currentScreen.javaClass.name.startsWith("app.infinity.mpvz.ui.editor"))

  val currentItem = sessionState.currentItem
  val trackListNode by PlaybackSession.propNode["track-list"].collectAsStateWithLifecycle()
  val json: Json = koinInject()

  val tracks = remember(trackListNode) { trackListNode?.toObject<List<TrackNode>>(json).orEmpty() }
  val hasRealVideo = tracks.any { it.isVideo && !it.isAlbumArtwork }
  val hasAlbumArt = tracks.any { it.isAlbumArtwork }

  val isAudioOnlyItem =
    when (currentItem?.declaredMediaKind() ?: DeclaredPlaybackMediaKind.UNKNOWN) {
      DeclaredPlaybackMediaKind.AUDIO -> true
      DeclaredPlaybackMediaKind.VIDEO -> false
      DeclaredPlaybackMediaKind.UNKNOWN -> !hasRealVideo && (hasAlbumArt || tracks.any { it.isAudio })
    }

  val isMiniPlayerAllowed = isAudioOnlyItem || enableVideoMiniPlayer

  val nativeState by MediaPlaybackService.nativePlaybackState.collectAsStateWithLifecycle()
  val nativeLive = isServiceRunning && MediaPlaybackService.isNativeRendererOwner() && nativeState != null
  val sessionLive = ActivityMinimizePolicy.sessionLive(currentItem != null, sessionState.phase) || nativeLive
  val isMediaActive =
    ActivityMinimizePolicy.showsMiniPlayer(isServiceRunning, activityMinimize, isAudioOnlyItem) &&
      sessionLive &&
      !isSettingsScreen &&
      isMiniPlayerAllowed
  LaunchedEffect(activityMinimize, isServiceRunning) {
    if (activityMinimize == ActivityMinimizePhase.Idle) return@LaunchedEffect
    if (isServiceRunning) {
      MusicMiniPlayerHandoff.onServiceForeground()
    } else if (activityMinimize == ActivityMinimizePhase.Landed) {
      // PlayerActivity is gone but the service never took over (e.g. playback stopped):
      // do not leave a mini player for a session nobody owns.
      kotlinx.coroutines.delay(ActivityMinimizePolicy.LANDED_TIMEOUT_MS)
      MusicMiniPlayerHandoff.expireLanded()
    }
  }

  // Keep the mini player alive while browser selection mode is active. Its outer
  // placement is lifted above the selection actions instead of hiding/overlapping.
  // After the service stops or the process dies, offer the saved music session (song, queue,
  // position) in the same slot instead of forgetting it.
  val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
  var resumeSnapshot by remember { mutableStateOf<AudioPlaybackResumeSnapshot?>(null) }
  val resumeScope = androidx.compose.runtime.rememberCoroutineScope()
  LaunchedEffect(isServiceRunning, lifecycleOwner) {
    if (isServiceRunning) {
      resumeSnapshot = null
      return@LaunchedEffect
    }
    lifecycleOwner.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
      resumeSnapshot = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        AudioPlaybackResumeStore.load(context.applicationContext)
      }
    }
  }
  val offerResume = MiniPlayerResumePolicy.shouldOffer(isServiceRunning || sessionLive, isSettingsScreen, resumeSnapshot)
  SideEffect {
    NavigationBarState.isMiniPlayerVisible = isMediaActive || offerResume
  }

  val suppressHandoffEnter =
    ActivityMinimizePolicy.skipsEnterAnimation(MusicMiniPlayerHandoff.suppressNextEnter, activityMinimize)
  if (MusicMiniPlayerHandoff.suppressNextEnter) MusicMiniPlayerHandoff.suppressNextEnter = false
  AnimatedVisibility(
    visible = isMediaActive,
    enter = if (suppressHandoffEnter) EnterTransition.None else slideInVertically(initialOffsetY = { it }) + fadeIn(),
    exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
    modifier = modifier,
  ) {
    MiniPlayerContent(
      context = context,
      enableVideoMiniPlayer = enableVideoMiniPlayer,
      isAudioOnlyItem = isAudioOnlyItem,
      hasRealVideo = hasRealVideo,
      detachedPlaybackActive = isServiceRunning,
    )
  }
  AnimatedVisibility(
    visible = offerResume && !isMediaActive,
    enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
    exit = fadeOut(),
    modifier = modifier,
  ) {
    resumeSnapshot?.let { snapshot ->
      MiniPlayerResumeCard(
        snapshot = snapshot,
        onResume = {
          resumeSnapshot = null
          context.startActivity(MiniPlayerResumePolicy.resumeIntent(context))
        },
        onDismiss = {
          resumeSnapshot = null
          val appContext = context.applicationContext
          // clear() commits encrypted prefs synchronously; keep it off the main thread.
          resumeScope.launch(kotlinx.coroutines.Dispatchers.IO) { AudioPlaybackResumeStore.clear(appContext) }
        },
      )
    }
  }
  // No live mini player yet (the first song opened from the library): lay out an invisible
  // stand-in in the same slot, so the first music minimize has a landing rect and morphs into
  // it instead of falling back to the plain slide.
  if (MiniPlayerAnchorProbePolicy.shouldProbe(isMediaActive = isMediaActive, isSettingsScreen = isSettingsScreen)) {
    MiniPlayerAnchorProbe(modifier)
  }
}

/** When the invisible landing-rect stand-in is laid out. Pure for unit tests. */
object MiniPlayerAnchorProbePolicy {
  fun shouldProbe(isMediaActive: Boolean, isSettingsScreen: Boolean): Boolean =
    !isMediaActive && !isSettingsScreen
}

/**
 * Invisible copy of the audio mini player's outer geometry: the same slot modifier, row padding,
 * 48 dp cover and two text lines (so its height follows the font scale like the real one). It
 * draws nothing, has no input handlers and no semantics; it only publishes the landing rect.
 */
@Composable
internal fun MiniPlayerAnchorProbe(modifier: Modifier) {
  val hostView = LocalView.current
  var surfaceBounds by remember { mutableStateOf<Rect?>(null) }
  var artworkBounds by remember { mutableStateOf<Rect?>(null) }
  fun publish() {
    val surface = surfaceBounds ?: return
    val art = artworkBounds
    MiniPlayerTransitionAnchor.publish(
      left = surface.left, top = surface.top, width = surface.width, height = surface.height,
      viewportWidth = hostView.width.toFloat(), viewportHeight = hostView.height.toFloat(),
      artworkLeft = art?.left, artworkTop = art?.top, artworkWidth = art?.width, artworkHeight = art?.height,
    )
  }
  Row(
    modifier = modifier
      .graphicsLayer { alpha = 0f }
      .clearAndSetSemantics {}
      .fillMaxWidth()
      .onGloballyPositioned { coordinates ->
        surfaceBounds = coordinates.miniPlayerScreenBounds(hostView)
        publish()
      }
      .padding(horizontal = 12.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      modifier = Modifier
        .size(48.dp)
        .onGloballyPositioned { coordinates ->
          artworkBounds = coordinates.miniPlayerScreenBounds(hostView)
          publish()
        },
    )
    Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
      Text(text = " ", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold), maxLines = 1)
      Text(text = " ", style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
  }
}

@Composable
private fun MiniPlayerContent(
  context: Context,
  enableVideoMiniPlayer: Boolean,
  isAudioOnlyItem: Boolean,
  hasRealVideo: Boolean,
  detachedPlaybackActive: Boolean,
) {
  val sessionState by PlaybackSession.state.collectAsStateWithLifecycle()
  val queueState by PlaybackSession.queue.collectAsStateWithLifecycle()
  val currentItem = sessionState.currentItem
  val paused by PlaybackSession.propBoolean["pause"].collectAsStateWithLifecycle()
  val rawMediaTitle by PlaybackSession.propString["media-title"].collectAsStateWithLifecycle()
  val rawArtist by PlaybackSession.propString["metadata/by-key/Artist"].collectAsStateWithLifecycle()
  val rawAlbum by PlaybackSession.propString["metadata/by-key/Album"].collectAsStateWithLifecycle()
  val duration by PlaybackSession.propInt["duration"].collectAsStateWithLifecycle()
  val positionState = PlaybackSession.propInt["time-pos"].collectAsStateWithLifecycle()
  val videoAspectRaw by PlaybackSession.propDouble["video-params/aspect"].collectAsStateWithLifecycle()
  val videoWidth by PlaybackSession.propLong["video-params/w"].collectAsStateWithLifecycle()
  val videoHeight by PlaybackSession.propLong["video-params/h"].collectAsStateWithLifecycle()

  val nativeState by MediaPlaybackService.nativePlaybackState.collectAsStateWithLifecycle()
  val nativeActive = MediaPlaybackService.isNativeRendererOwner() && nativeState != null
  val isPlaying = if (nativeActive) (nativeState?.isPlaying == true || (nativeState?.playWhenReady == true && nativeState?.isEnded != true)) else paused == false
  val artist = (if (nativeActive) nativeState?.artist?.takeIf { it.isNotBlank() } else null)
    ?: currentItem?.artist?.takeIf { it.isNotBlank() }
    ?: rawArtist?.takeIf { it.isNotBlank() }
    ?: rawAlbum?.takeIf { it.isNotBlank() }
    ?: context.getString(R.string.mini_player_unknown_artist)
  val title = (if (nativeActive) nativeState?.title?.takeIf { it.isNotBlank() } else null)
    ?: queueState.currentItem?.title?.takeIf { queueState.isExplicitQueue && it.isNotBlank() }
      ?: rawMediaTitle?.takeIf { it.isNotBlank() }
      ?: currentItem?.title?.takeIf { it.isNotBlank() }
      ?: "Media Track"

  val hasNativeVideo = nativeActive && nativeState?.hasVideo == true
  val isVideoMode = detachedPlaybackActive && (hasRealVideo || hasNativeVideo) && !isAudioOnlyItem && enableVideoMiniPlayer

  DisposableEffect(isVideoMode) {
    if (isVideoMode && !MediaPlaybackService.isNativeRendererOwner()) {
      PlaybackSession.setPropertyBoolean("sub-visibility", false)
    }
    onDispose {
      if (!MediaPlaybackService.isNativeRendererOwner()) {
        PlaybackSession.setPropertyBoolean("sub-visibility", true)
      }
    }
  }

  val coverArtPath =
    MusicArtworkPolicy.selectDurableTrackSource(
      currentItem?.originalUri,
      currentItem?.favoritePath,
      currentItem?.playableUri,
    )
  val coverArt =
    rememberMiniPlayerCoverArt(
      pathOrUri = if (isAudioOnlyItem) coverArtPath else null,
      artworkUri = if (isAudioOnlyItem) currentItem?.artworkUri else null,
      fallbackTrackPath = if (isAudioOnlyItem) currentItem?.favoritePath else null,
    )

  val musicSheet = LocalBrowserMusicSheet.current
  val coroutineScope = rememberCoroutineScope()
  val hostView = LocalView.current
  var offsetX by remember { mutableFloatStateOf(0f) }
  var verticalDrag by remember { mutableFloatStateOf(0f) }
  var miniSurfaceBounds by remember { mutableStateOf<Rect?>(null) }
  var miniArtworkBounds by remember { mutableStateOf<Rect?>(null) }
  fun publishMiniTransitionGeometry() {
    val surface = miniSurfaceBounds ?: return
    val art = miniArtworkBounds
    MiniPlayerTransitionAnchor.publish(
      left = surface.left, top = surface.top, width = surface.width, height = surface.height,
      viewportWidth = hostView.width.toFloat(), viewportHeight = hostView.height.toFloat(),
      artworkLeft = art?.left, artworkTop = art?.top, artworkWidth = art?.width, artworkHeight = art?.height,
    )
  }
  val density = LocalDensity.current
  val dismissThresholdPx = with(density) { 64.dp.toPx() }
  val dismissVelocityThresholdPxPerSecond = with(density) { 800.dp.toPx() }
  val expandThresholdPx = with(density) { 48.dp.toPx() }

  val useInAppSheet = isAudioOnlyItem && musicSheet?.isAvailable == true
  val launchPlayer: () -> Unit = remember(context, isAudioOnlyItem, useInAppSheet, musicSheet) {
    {
      if (useInAppSheet && musicSheet != null) {
        musicSheet.expand()
      } else {
      MusicMiniPlayerHandoff.suppressNextEnter = isAudioOnlyItem
      val intent = Intent(context, PlayerActivity::class.java).apply {
        action = MediaPlaybackService.ACTION_OPEN_PLAYER
        putExtra("is_audio", isAudioOnlyItem)
        putExtra("internal_launch", true)
        putExtra("launch_source", "mini_player")
        putExtra("open_from_mini_player", true)
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
      }
      context.startActivity(intent)
      // Audio expands from the mini rect in Compose; video keeps the window slide.
      val openEnterAnimation = if (isAudioOnlyItem) 0 else R.anim.slide_in_up
      if (context is Activity) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
          context.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_OPEN, openEnterAnimation, 0)
        } else {
          @Suppress("DEPRECATION")
          context.overridePendingTransition(openEnterAnimation, 0)
        }
      }
      }
    }
  }

  val dismissPlayer = remember(context) {
    {
      context.startService(
        Intent(context, MediaPlaybackService::class.java).setAction(
          MediaPlaybackService.ACTION_NOTIFICATION_STOP,
        ),
      )
      Unit
    }
  }

  val glassEnabled = settingsGlassEnabled()
  val appearance = koinInject<AppearancePreferences>()
  val glassOpacity by appearance.glassSurfaceOpacity.collectAsState()
  val glassHighlight by appearance.glassSurfaceHighlight.collectAsState()
  BrowserGlassSurface(
    enabled = glassEnabled,
    opacity = glassOpacity,
    highlight = glassHighlight,
    cornerRadius = 20.dp,
    modifier = Modifier
      .fadeUnderBrowserMusicSheet(if (useInAppSheet) musicSheet else null)
      .offset { IntOffset(offsetX.roundToInt(), 0) }
      .onGloballyPositioned { coordinates ->
        if (isAudioOnlyItem) {
          miniSurfaceBounds = coordinates.miniPlayerScreenBounds(hostView)
          publishMiniTransitionGeometry()
        }
      }
      .pointerInput(Unit) {
        val velocityTracker = VelocityTracker()
        var trackedHorizontalDragPx = 0f
        detectHorizontalDragGestures(
          onDragStart = {
            velocityTracker.resetTracking()
            trackedHorizontalDragPx = 0f
          },
          onDragEnd = {
            val velocityX = runCatching { velocityTracker.calculateVelocity().x }.getOrDefault(0f)
            if (MiniPlayerDismissGesturePolicy.shouldDismissHorizontally(
                offsetX,
                velocityX,
                dismissThresholdPx,
                dismissVelocityThresholdPxPerSecond,
              )
            ) {
              offsetX = 0f
              dismissPlayer()
            } else {
              coroutineScope.launch {
                androidx.compose.animation.core.Animatable(offsetX).animateTo(0f) {
                  offsetX = value
                }
              }
            }
          },
          onDragCancel = {
            coroutineScope.launch {
              androidx.compose.animation.core.Animatable(offsetX).animateTo(0f) {
                offsetX = value
              }
            }
          },
          onHorizontalDrag = { change, dragAmount ->
            trackedHorizontalDragPx += dragAmount
            velocityTracker.addPosition(
              change.uptimeMillis,
              androidx.compose.ui.geometry.Offset(trackedHorizontalDragPx, 0f),
            )
            offsetX += dragAmount
          },
        )
      }
      .then(
        if (useInAppSheet && musicSheet != null) {
          Modifier.browserMusicSheetDrag(
            state = musicSheet,
            fromMiniPlayer = true,
            onDown = musicSheet::prewarm,
            dismissThresholdPx = dismissThresholdPx,
            dismissVelocityThresholdPxPerSecond = dismissVelocityThresholdPxPerSecond,
            onDismissDown = dismissPlayer,
          )
        } else {
          Modifier.pointerInput(Unit) {
            val velocityTracker = VelocityTracker()
            detectVerticalDragGestures(
              onDragStart = {
                velocityTracker.resetTracking()
                verticalDrag = 0f
              },
              onVerticalDrag = { change, dragAmount ->
                velocityTracker.addPosition(change.uptimeMillis, change.position)
                verticalDrag += dragAmount
                change.consume()
              },
              onDragEnd = {
                val velocityY = runCatching { velocityTracker.calculateVelocity().y }.getOrDefault(0f)
                val upwardVelocity = -velocityY
                val expandVelocityPxPerSecond = with(density) { 300.dp.toPx() }
                if (MiniPlayerDismissGesturePolicy.shouldDismissDownward(
                    verticalDrag,
                    velocityY,
                    dismissThresholdPx,
                    dismissVelocityThresholdPxPerSecond,
                  )
                ) {
                  dismissPlayer()
                } else if (verticalDrag < -expandThresholdPx || upwardVelocity > expandVelocityPxPerSecond) {
                  launchPlayer()
                }
                verticalDrag = 0f
              },
              onDragCancel = { verticalDrag = 0f },
            )
          }
        },
      )
      .clip(RoundedCornerShape(20.dp))
      .then(if (!glassEnabled) Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f)) else Modifier)
      .clickable { launchPlayer() },
  ) {
    val primaryContainerColor = MaterialTheme.colorScheme.primaryContainer
    val progressTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)

    if (isVideoMode) {
      // Calculate aspect ratio for video surface container
      val aspect = if (hasNativeVideo && (nativeState?.videoWidth ?: 0) > 0 && (nativeState?.videoHeight ?: 0) > 0) {
        nativeState!!.videoWidth.toFloat() / nativeState!!.videoHeight.toFloat()
      } else {
        videoAspectRaw?.toFloat()
          ?: if ((videoWidth ?: 0L) > 0L && (videoHeight ?: 0L) > 0L) {
            videoWidth!!.toFloat() / videoHeight!!.toFloat()
          } else {
            16f / 9f
          }
      }

      // Keep true natural aspect ratio (including 9:16 portrait videos without squashing)
      val safeAspect = aspect.coerceIn(0.45f, 2.39f)

      val accentColor = MaterialTheme.colorScheme.primary
      val trackBgColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)
      val durSec = if (nativeActive) (nativeState?.durationMs?.toFloat()?.div(1000f) ?: 0f) else (duration?.toFloat() ?: 0f)
      val posSec = if (nativeActive) (nativeState?.positionMs?.toFloat()?.div(1000f) ?: 0f) else (positionState.value?.toFloat() ?: 0f)
      val liveFraction = if (durSec > 0f) (posSec / durSec).coerceIn(0f, 1f) else 0f
      val videoPreviewAspect = safeAspect.coerceIn(0.45f, 2.0f)
      val videoPreviewHeight = if (videoPreviewAspect < 0.85f) 58.dp else 46.dp

      fun seekVideoToFraction(targetFraction: Float) {
        if (durSec <= 0f) return
        val clamped = targetFraction.coerceIn(0f, 1f)
        val targetSeconds = (clamped * durSec).toDouble()
        if (nativeActive) {
          MediaPlaybackService.activeNativeController()?.seekTo((targetSeconds * 1000.0).toLong())
        } else {
          PlaybackSession.command("seek", targetSeconds.toString(), "absolute")
        }
      }

      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(start = 10.dp, end = 8.dp, top = 8.dp, bottom = 6.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Box(
            modifier = Modifier
              .height(videoPreviewHeight)
              .aspectRatio(videoPreviewAspect)
              .clip(RoundedCornerShape(10.dp))
              .background(Color.Black),
            contentAlignment = Alignment.Center,
          ) {
            AndroidView(
              modifier = Modifier.fillMaxSize(),
              factory = { viewContext ->
                SurfaceView(viewContext).apply {
                  setZOrderMediaOverlay(true)
                  holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) {
                      if (MediaPlaybackService.isNativeRendererOwner() || hasNativeVideo) {
                        MediaPlaybackService.activeNativeController()?.attachMiniPlayerSurface(holder.surface)
                        return
                      }
                      val attached =
                        PlaybackSession.bindSurface(
                          surface = holder.surface,
                          owner = this@apply,
                          ownerIsActive = { MediaPlaybackService.isForegroundActive() },
                        )
                      if (attached) PlaybackSession.setPropertyBoolean("sub-visibility", false)
                    }

                    override fun surfaceChanged(
                      holder: SurfaceHolder,
                      format: Int,
                      width: Int,
                      height: Int,
                    ) {
                      if (MediaPlaybackService.isNativeRendererOwner() || hasNativeVideo) {
                        if (holder.surface.isValid) {
                          MediaPlaybackService.activeNativeController()?.attachMiniPlayerSurface(holder.surface)
                        }
                        return
                      }
                      if (holder.surface.isValid) {
                        PlaybackSession.resizeSurface(width, height, owner = this@apply)
                      }
                    }

                    override fun surfaceDestroyed(holder: SurfaceHolder) {
                      if (MediaPlaybackService.isNativeRendererOwner() || hasNativeVideo) {
                        MediaPlaybackService.activeNativeController()?.detachMiniPlayerSurface(holder.surface)
                        return
                      }
                      if (PlaybackSession.unbindSurface(this@apply)) {
                        PlaybackSession.setPropertyBoolean("sub-visibility", true)
                      }
                    }
                  })
                }
              },
            )
          }

          Spacer(modifier = Modifier.width(10.dp))

          Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center,
          ) {
            key(currentItem?.stableId ?: currentItem?.originalUri) {
              Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                  .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                  .drawWithContent {
                    drawContent()
                    drawRect(miniMarqueeFade(size.width, 6.dp.toPx(), 16.dp.toPx()), blendMode = BlendMode.DstIn)
                  }
                  .basicMarquee(initialDelayMillis = 650),
              )
            }
          }

          Spacer(modifier = Modifier.width(4.dp))

          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            MiniPlayerGlassButton(
              glassEnabled = glassEnabled,
              opacity = glassOpacity,
              highlight = glassHighlight,
              onClick = {
                context.startService(
                  Intent(context, MediaPlaybackService::class.java).setAction(
                    MediaPlaybackService.ACTION_NOTIFICATION_PREVIOUS,
                  ),
                )
              },
            ) {
              Icon(
                imageVector = Icons.RoundedFilled.SkipPrevious,
                contentDescription = stringResource(R.string.pref_gesture_media_previous),
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(22.dp),
              )
            }

            MiniPlayerGlassButton(
              glassEnabled = glassEnabled,
              opacity = glassOpacity,
              highlight = glassHighlight,
              tintColor = accentColor,
              onClick = {
                context.startService(
                  Intent(context, MediaPlaybackService::class.java).setAction(
                    MediaPlaybackService.ACTION_NOTIFICATION_PLAY_PAUSE,
                  ),
                )
              },
            ) {
              AnimatedContent(
                targetState = isPlaying,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "mini_video_play_pause",
              ) { playing ->
                Icon(
                  imageVector = if (playing) Icons.RoundedFilled.Pause else Icons.RoundedFilled.PlayArrow,
                  contentDescription = stringResource(if (playing) R.string.downloads_pause else R.string.ui_play),
                  tint = MaterialTheme.colorScheme.onSurface,
                  modifier = Modifier.size(24.dp),
                )
              }
            }

            MiniPlayerGlassButton(
              glassEnabled = glassEnabled,
              opacity = glassOpacity,
              highlight = glassHighlight,
              onClick = {
                context.startService(
                  Intent(context, MediaPlaybackService::class.java).setAction(
                    MediaPlaybackService.ACTION_NOTIFICATION_NEXT,
                  ),
                )
              },
            ) {
              Icon(
                imageVector = Icons.RoundedFilled.SkipNext,
                contentDescription = stringResource(R.string.ui_next),
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(22.dp),
              )
            }

            MiniPlayerGlassButton(
              glassEnabled = glassEnabled,
              opacity = glassOpacity,
              highlight = glassHighlight,
              tintColor = Color(0xFFE53935),
              onClick = { dismissPlayer() },
            ) {
              Icon(
                imageVector = Icons.RoundedFilled.Close,
                contentDescription = stringResource(R.string.ui_close),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
              )
            }
          }
        }

        MiniPlayerGlassWavySeekbar(
          liveFraction = liveFraction,
          durSec = durSec,
          nativeActive = nativeActive,
          isPlaying = isPlaying,
          accentColor = accentColor,
          trackBgColor = trackBgColor,
          glassEnabled = glassEnabled,
          onSeekToFraction = { seekVideoToFraction(it) },
        )
      }
    } else {
      // Audio Mini Player View — tinted with the album art's ambient color so the strip
      // reads as part of the artwork (mpvrx behaviour) instead of a flat grey bar.
      val miniAmbient = coverArt?.bitmap?.let { bitmap ->
        remember(bitmap) {
          androidx.palette.graphics.Palette.from(bitmap).clearFilters().generate().let { palette ->
            val rgb = palette.getDominantColor(0)
            if (rgb != 0) androidx.compose.ui.graphics.Color(rgb).copy(alpha = 0.55f) else null
          }
        }
      }
      // The whole pill is the progress indicator (mpvrx): the fill grows from the left edge up
      // to the play head underneath the controls. It is painted in the draw phase so the
      // once-a-second position ticks repaint instead of recomposing the glass.
      val pillBase =
        if (glassEnabled) Color.Transparent
        else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f)
      val accentColor = MaterialTheme.colorScheme.primary
      val trackBgColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)
      var scrubFraction by remember { mutableStateOf<Float?>(null) }
      val durSec = if (nativeActive) {
        (nativeState?.durationMs?.toFloat()?.div(1000f) ?: 0f)
      } else {
        duration?.toFloat() ?: currentItem?.durationSeconds?.toFloat() ?: 0f
      }
      val posSec = if (nativeActive) {
        (nativeState?.positionMs?.toFloat()?.div(1000f) ?: 0f)
      } else {
        positionState.value?.toFloat() ?: 0f
      }
      val liveFraction = if (durSec > 0f) (posSec / durSec).coerceIn(0f, 1f) else 0f
      val displayFraction = scrubFraction ?: liveFraction

      fun seekToFraction(targetFraction: Float) {
        if (durSec <= 0f) return
        val clamped = targetFraction.coerceIn(0f, 1f)
        val targetSeconds = (clamped * durSec).toDouble()
        if (nativeActive) {
          MediaPlaybackService.activeNativeController()?.seekTo((targetSeconds * 1000.0).toLong())
        } else {
          PlaybackSession.command("seek", targetSeconds.toString(), "absolute")
        }
      }

      Column(
        modifier = Modifier
          .fillMaxWidth()
          .background(pillBase)
          .padding(start = 10.dp, end = 8.dp, top = 8.dp, bottom = 6.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          // Music Cover Art
          Box(
            modifier = Modifier
              .size(44.dp)
              .onGloballyPositioned { coordinates ->
                miniArtworkBounds = coordinates.miniPlayerScreenBounds(hostView)
                publishMiniTransitionGeometry()
              }
              .clip(RoundedCornerShape(10.dp))
              .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
          ) {
            val artworkImageBitmap = remember(coverArt?.bitmap) { coverArt?.bitmap?.asImageBitmap() }
            val animatedDrawable = rememberMotionArtworkDrawable(coverArt?.motionArtwork)
            if (animatedDrawable != null) {
              MotionArtworkImage(animatedDrawable, isPlaying, modifier = Modifier.fillMaxSize())
            } else if (artworkImageBitmap != null) {
              Image(
                bitmap = artworkImageBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
              )
            } else {
              Icon(
                imageVector = Icons.RoundedFilled.Audiotrack,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(22.dp),
              )
            }
          }

          Spacer(modifier = Modifier.width(10.dp))

          // Title & Artist
          Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center,
          ) {
            key(currentItem?.stableId ?: currentItem?.originalUri) {
              Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                  .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                  .drawWithContent {
                    drawContent()
                    drawRect(miniMarqueeFade(size.width, 6.dp.toPx(), 16.dp.toPx()), blendMode = BlendMode.DstIn)
                  }
                  .basicMarquee(initialDelayMillis = 650),
              )
            }
            Text(
              text = artist,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }

          Spacer(modifier = Modifier.width(4.dp))

          // Previous Track Action Button
          MiniPlayerGlassButton(
            glassEnabled = glassEnabled,
            opacity = glassOpacity,
            highlight = glassHighlight,
            onClick = {
              context.startService(
                Intent(context, MediaPlaybackService::class.java).setAction(
                  MediaPlaybackService.ACTION_NOTIFICATION_PREVIOUS,
                ),
              )
            },
          ) {
            Icon(
              imageVector = Icons.RoundedFilled.SkipPrevious,
              contentDescription = stringResource(R.string.pref_gesture_media_previous),
              tint = MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.size(22.dp),
            )
          }

          Spacer(modifier = Modifier.width(4.dp))

          // Play / Pause Action Button
          MiniPlayerGlassButton(
            glassEnabled = glassEnabled,
            opacity = glassOpacity,
            highlight = glassHighlight,
            tintColor = accentColor,
            onClick = {
              context.startService(
                Intent(context, MediaPlaybackService::class.java).setAction(
                  MediaPlaybackService.ACTION_NOTIFICATION_PLAY_PAUSE,
                ),
              )
            },
          ) {
            AnimatedContent(
              targetState = isPlaying,
              transitionSpec = { fadeIn() togetherWith fadeOut() },
              label = "mini_play_pause",
            ) { playing ->
              Icon(
                imageVector = if (playing) Icons.RoundedFilled.Pause else Icons.RoundedFilled.PlayArrow,
                contentDescription = stringResource(if (playing) R.string.downloads_pause else R.string.ui_play),
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(24.dp),
              )
            }
          }

          Spacer(modifier = Modifier.width(4.dp))

          // Next Track Action Button
          MiniPlayerGlassButton(
            glassEnabled = glassEnabled,
            opacity = glassOpacity,
            highlight = glassHighlight,
            onClick = {
              context.startService(
                Intent(context, MediaPlaybackService::class.java).setAction(
                  MediaPlaybackService.ACTION_NOTIFICATION_NEXT,
                ),
              )
            },
          ) {
            Icon(
              imageVector = Icons.RoundedFilled.SkipNext,
              contentDescription = stringResource(R.string.ui_next),
              tint = MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.size(22.dp),
            )
          }

          Spacer(modifier = Modifier.width(4.dp))

          // Close Action Button
          MiniPlayerGlassButton(
            glassEnabled = glassEnabled,
            opacity = glassOpacity,
            highlight = glassHighlight,
            tintColor = Color(0xFFE53935),
            onClick = { dismissPlayer() },
          ) {
            Icon(
              imageVector = Icons.RoundedFilled.Close,
              contentDescription = stringResource(R.string.ui_close),
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(18.dp),
            )
          }
        }

        // Controllable Glass Wavy Seekbar (tap or drag horizontally to seek)
        MiniPlayerGlassWavySeekbar(
          liveFraction = displayFraction,
          durSec = durSec,
          nativeActive = nativeActive,
          isPlaying = isPlaying,
          accentColor = accentColor,
          trackBgColor = trackBgColor,
          glassEnabled = glassEnabled,
          onSeekToFraction = { seekToFraction(it) },
        )
      }
    }
  }
}

@Composable
private fun MiniPlayerGlassButton(
  glassEnabled: Boolean,
  opacity: Float,
  highlight: Float,
  onClick: () -> Unit,
  tintColor: Color? = null,
  content: @Composable () -> Unit,
) {
  val isDarkBtn = MaterialTheme.colorScheme.surface.luminance() < 0.5f
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  val motionAmount = if (app.infinity.mpvz.ui.theme.LocalMotionPolicy.current.reduceMotion) {
    0f
  } else {
    app.infinity.mpvz.ui.theme.LocalGlassCustomization.current.motion.coerceIn(0f, 1f)
  }
  val lift by animateFloatAsState(
    targetValue = if (pressed && glassEnabled) 1f + 0.04f * motionAmount else 1f,
    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
    label = "miniGlassButtonLift",
  )
  Box(
    modifier = Modifier
      .size(48.dp)
      .graphicsLayer {
        shape = CircleShape
        clip = true
        scaleX = lift
        scaleY = lift
        shadowElevation = if (pressed && glassEnabled) 4.dp.toPx() * motionAmount else 0f
      }
      .clip(CircleShape),
    contentAlignment = Alignment.Center,
  ) {
    BrowserGlassSurface(
      enabled = glassEnabled,
      opacity = opacity,
      highlight = highlight,
      cornerRadius = 999.dp,
      modifier = Modifier.matchParentSize(),
    )
    if (tintColor != null) {
      val fillBrush = Brush.verticalGradient(
        colors = listOf(
          tintColor.copy(alpha = if (glassEnabled) (if (isDarkBtn) 0.40f else 0.28f) else 0.22f),
          tintColor.copy(alpha = if (glassEnabled) (if (isDarkBtn) 0.24f else 0.16f) else 0.16f),
        ),
      )
      val rimBrush = Brush.verticalGradient(
        colors = listOf(
          Color.White.copy(alpha = if (isDarkBtn) 0.42f else 0.72f),
          tintColor.copy(alpha = if (isDarkBtn) 0.52f else 0.40f),
        ),
      )
      Box(
        modifier = Modifier
          .matchParentSize()
          .background(fillBrush, CircleShape)
          .border(0.85.dp, rimBrush, CircleShape),
      )
    }
    IconButton(
      onClick = onClick,
      modifier = Modifier.matchParentSize().clip(CircleShape),
      interactionSource = interactionSource,
    ) {
      content()
    }
  }
}

/** Resolved static-cover fallback plus optional bounded GIF/WebP bytes for the active track. */
private data class MiniPlayerArtwork(
  val bitmap: Bitmap?,
  val motionArtwork: ByteArray?,
)

@Composable
private fun rememberMiniPlayerCoverArt(
  pathOrUri: String?,
  artworkUri: String?,
  fallbackTrackPath: String? = null,
): MiniPlayerArtwork? {
  val context = LocalContext.current
  val httpClient = koinInject<OkHttpClient>()
  var artwork by remember { mutableStateOf<MiniPlayerArtwork?>(null) }
  LaunchedEffect(pathOrUri, artworkUri, fallbackTrackPath) {
    if (pathOrUri.isNullOrBlank()) {
      artwork = null
      return@LaunchedEffect
    }
    artwork = null
    withContext(Dispatchers.IO) {
      val loaded = runCatching {
        val durableSource = MusicArtworkPolicy.selectDurableTrackSource(pathOrUri, fallbackTrackPath)
        val isNetworkStream = MusicArtworkPolicy.isRemoteArtworkUrl(durableSource ?: pathOrUri)
        val parsedTrackUri =
          durableSource?.takeIf { !isNetworkStream }?.let { runCatching { Uri.parse(it) }.getOrNull() }
        val cleanPath =
          fallbackTrackPath?.takeIf {
            it.isNotBlank() &&
              !MusicArtworkPolicy.isEphemeralFdUri(it) &&
              !MusicArtworkPolicy.isRemoteArtworkUrl(it) &&
              !it.startsWith("content://", ignoreCase = true)
          } ?: when {
            durableSource == null || isNetworkStream -> null
            durableSource.startsWith("file://", ignoreCase = true) -> Uri.parse(durableSource).path
            durableSource.startsWith("content://", ignoreCase = true) -> null
            else -> durableSource
          }
        val hasTrackSource = !isNetworkStream && (!cleanPath.isNullOrBlank() || parsedTrackUri != null)
        val preferEmbeddedFirst =
          MusicArtworkPolicy.shouldPrioritizeEmbeddedArtwork(
            artworkUri = artworkUri,
            hasTrackSource = hasTrackSource,
          )
        val explicitArtworkBytes =
          if (!preferEmbeddedFirst) {
            artworkUri?.let {
              RemoteImageLoader.loadEncodedBytes(context, httpClient, it, EmbeddedMotionArtwork.MaxEncodedBytes)
            }
          } else {
            null
          }
        val explicitArtwork =
          if (!preferEmbeddedFirst) {
            explicitArtworkBytes?.let(EmbeddedArtworkResolver::decodeArtworkBytes)
              ?: EmbeddedArtworkResolver.decodeArtworkUri(context, artworkUri)
          } else {
            null
          }
        val explicitArtworkSelected = explicitArtwork != null || EmbeddedMotionArtwork.animatedBytes(explicitArtworkBytes) != null
        var allowSharedFallback = !hasTrackSource
        var dataSourceReady = false
        val embeddedArtwork =
          if (hasTrackSource) {
            runCatching {
              val retriever = MediaMetadataRetriever()
              try {
                dataSourceReady =
                  EmbeddedArtworkResolver.setRetrieverDataSource(
                    context = context,
                    retriever = retriever,
                    trackPath = cleanPath,
                    trackUri = parsedTrackUri,
                  )
                val retrieverAlbum =
                  if (dataSourceReady) retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM) else null
                allowSharedFallback =
                  !dataSourceReady ||
                    MusicArtworkPolicy.shouldAllowSharedAlbumArtFallback(
                      albumTitle = retrieverAlbum,
                      parentFolderName = MusicArtworkPolicy.parentFolderName(cleanPath),
                    )
                val pictureBytes =
                  (if (dataSourceReady) retriever.embeddedPicture else null)?.takeIf { it.isNotEmpty() }
                    ?: EmbeddedArtworkResolver.extractDirectEmbeddedPicture(
                      context = context,
                      trackPath = cleanPath,
                      trackUri = parsedTrackUri,
                    )
                val resolvedArtwork =
                  EmbeddedArtworkResolver.resolveEmbeddedArtwork(
                    videoPath = cleanPath,
                    retriever = retriever,
                    embeddedPicture = pictureBytes,
                    allowFolderSidecar = true,
                  )
                MiniPlayerArtwork(
                  bitmap = resolvedArtwork.bitmap,
                  motionArtwork = EmbeddedMotionArtwork.selectedAnimatedBytes(
                    explicitArtworkSelected = false,
                    explicitArtworkBytes = null,
                    embeddedPictureBytes = resolvedArtwork.embeddedPictureBytes,
                    sidecarPath = resolvedArtwork.sidecarPath,
                  ),
                )
              } finally {
                runCatching { retriever.release() }
              }
            }.getOrNull()
          } else {
            null
          }
        val sharedAlbumArtFallback =
          if (preferEmbeddedFirst && embeddedArtwork?.bitmap == null && allowSharedFallback) {
            EmbeddedArtworkResolver.decodeArtworkUri(context, artworkUri)
              ?: EmbeddedArtworkResolver.decodeTrackArtwork(
                context = context,
                trackUri = parsedTrackUri,
                trackPath = cleanPath,
                fallbackAlbumArtUri = artworkUri?.let { runCatching { Uri.parse(it) }.getOrNull() },
              )
          } else {
            null
          }
        MiniPlayerArtwork(
          bitmap = explicitArtwork ?: embeddedArtwork?.bitmap ?: sharedAlbumArtFallback,
          motionArtwork = if (explicitArtworkSelected) {
            EmbeddedMotionArtwork.selectedAnimatedBytes(
              explicitArtworkSelected = true,
              explicitArtworkBytes = explicitArtworkBytes,
              embeddedPictureBytes = null,
              sidecarPath = null,
            )
          } else {
            embeddedArtwork?.motionArtwork
          },
        )
      }.getOrNull()
      artwork = loaded
    }
  }
  return artwork
}

/** Fixed-width edge fades: a short title is never washed out, and the first letters stay readable at rest. */
internal fun miniMarqueeFade(width: Float, startFadePx: Float, endFadePx: Float): Brush {
  val w = width.coerceAtLeast(1f)
  val a = (startFadePx / w).coerceIn(0f, .25f)
  val b = (1f - endFadePx / w).coerceIn(.75f, 1f)
  return Brush.horizontalGradient(0f to Color.Transparent, a to Color.White, b to Color.White, 1f to Color.Transparent, startX = 0f, endX = w)
}

@Composable
private fun MiniPlayerGlassWavySeekbar(
  liveFraction: Float,
  durSec: Float,
  nativeActive: Boolean,
  isPlaying: Boolean,
  accentColor: Color,
  trackBgColor: Color,
  glassEnabled: Boolean,
  onSeekToFraction: (Float) -> Unit,
) {
  var scrubFraction by remember { mutableStateOf<Float?>(null) }
  var pendingSeekFraction by remember { mutableStateOf<Float?>(null) }
  LaunchedEffect(pendingSeekFraction, liveFraction) {
    val target = pendingSeekFraction ?: return@LaunchedEffect
    if (abs(liveFraction - target) < 0.025f) {
      pendingSeekFraction = null
    } else {
      kotlinx.coroutines.delay(750L)
      pendingSeekFraction = null
    }
  }
  val displayFraction = scrubFraction ?: pendingSeekFraction ?: liveFraction
  val appearancePreferences = koinInject<AppearancePreferences>()
  val seekbarStyle by appearancePreferences.seekbarStyle.collectAsState()
  var wavyPhase by remember { mutableFloatStateOf(0f) }
  LaunchedEffect(seekbarStyle, isPlaying, scrubFraction != null) {
    if (seekbarStyle != app.infinity.mpvz.preferences.SeekbarStyle.Wavy || !isPlaying || scrubFraction != null) {
      return@LaunchedEffect
    }
    var prev = 0L
    while (true) {
      androidx.compose.runtime.withFrameNanos { now ->
        if (prev != 0L) {
          val dt = ((now - prev) / 1_000_000_000f).coerceIn(0f, 0.05f)
          wavyPhase += dt * 4.5f
        }
        prev = now
      }
    }
  }
  val wavyPath = remember { androidx.compose.ui.graphics.Path() }
  val morphAuxPath = remember { androidx.compose.ui.graphics.Path() }
  val knobMorph by animateFloatAsState(
    targetValue = if (scrubFraction != null) 1f else 0f,
    animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f),
    label = "mini_seekbar_knob_morph",
  )

  Box(
    modifier = Modifier
      .fillMaxWidth()
      .height(20.dp)
      .padding(horizontal = 2.dp)
      .pointerInput(durSec, nativeActive) {
        awaitPointerEventScope {
          while (true) {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (size.width <= 0 || durSec <= 0f) continue
            down.consume()
            var latestFrac = (down.position.x / size.width.toFloat()).coerceIn(0f, 1f)
            scrubFraction = latestFrac
            var pointerId = down.id
            try {
              while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == pointerId }
                  ?: event.changes.firstOrNull()
                  ?: break
                pointerId = change.id
                if (!change.pressed) {
                  change.consume()
                  pendingSeekFraction = latestFrac
                  onSeekToFraction(latestFrac)
                  break
                }
                change.consume()
                latestFrac = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                scrubFraction = latestFrac
              }
            } finally {
              scrubFraction = null
            }
          }
        }
      },
    contentAlignment = Alignment.Center,
  ) {
    // Renders the user's selected SeekbarStyle with unified light crystal-glass knobs
    Box(
      modifier = Modifier
        .matchParentSize()
        .drawBehind {
          val isScrubbing = scrubFraction != null
          val centerY = size.height / 2f
          val filledW = (size.width * displayFraction).coerceIn(0f, size.width)
          when (seekbarStyle) {
            app.infinity.mpvz.preferences.SeekbarStyle.Normal -> {
              val trackH = (if (isScrubbing) 5.dp else 3.5.dp).toPx()
              val corner = androidx.compose.ui.geometry.CornerRadius(trackH / 2f)
              drawRoundRect(
                color = trackBgColor,
                topLeft = androidx.compose.ui.geometry.Offset(0f, centerY - trackH / 2f),
                size = Size(size.width, trackH),
                cornerRadius = corner,
              )
              if (filledW > 0f) {
                drawRoundRect(
                  color = accentColor,
                  topLeft = androidx.compose.ui.geometry.Offset(0f, centerY - trackH / 2f),
                  size = Size(filledW, trackH),
                  cornerRadius = corner,
                )
              }
              val thumbR = 4.5.dp.toPx()
              val thumbX = filledW.coerceIn(thumbR, (size.width - thumbR).coerceAtLeast(thumbR))
              drawNormalSeekbarMorphKnob(
                center = androidx.compose.ui.geometry.Offset(thumbX, centerY),
                baseRadius = thumbR,
                morph = knobMorph,
                glassEnabled = glassEnabled,
                accentColor = accentColor,
              )
            }
            app.infinity.mpvz.preferences.SeekbarStyle.Standard -> {
              val trackH = (if (isScrubbing) 6.dp else 5.dp).toPx()
              val radius = trackH / 2f
              val thumbW = (if (isScrubbing) 3.dp else 3.5.dp).toPx()
              val thumbH = 14.dp.toPx()
              val gapHalf = (thumbW + 7.dp.toPx()) / 2f
              val leftEnd = (filledW - gapHalf).coerceIn(0f, size.width)
              val rightStart = (filledW + gapHalf).coerceIn(0f, size.width)
              if (size.width > rightStart) {
                drawRoundRect(
                  color = trackBgColor,
                  topLeft = androidx.compose.ui.geometry.Offset(rightStart, centerY - radius),
                  size = Size(size.width - rightStart, trackH),
                  cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius),
                )
              }
              if (leftEnd > 0f) {
                drawRoundRect(
                  color = accentColor,
                  topLeft = androidx.compose.ui.geometry.Offset(0f, centerY - radius),
                  size = Size(leftEnd, trackH),
                  cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius),
                )
              }
              val thumbLeft = (filledW - thumbW / 2f).coerceIn(0f, (size.width - thumbW).coerceAtLeast(0f))
              if (knobMorph > 0.005f) {
                drawStandardSeekbarMorphKnob(
                  centerX = filledW,
                  centerY = centerY,
                  baseWidth = thumbW,
                  baseHeight = thumbH,
                  morph = knobMorph,
                  glassEnabled = glassEnabled,
                  accentColor = accentColor,
                )
              } else if (glassEnabled) {
                drawGlassSeekbarPillKnob(
                  topLeft = androidx.compose.ui.geometry.Offset(thumbLeft, centerY - thumbH / 2f),
                  size = Size(thumbW, thumbH),
                  accentColor = accentColor,
                )
              } else {
                drawRoundRect(
                  color = accentColor,
                  topLeft = androidx.compose.ui.geometry.Offset(thumbLeft, centerY - thumbH / 2f),
                  size = Size(thumbW, thumbH),
                  cornerRadius = androidx.compose.ui.geometry.CornerRadius(thumbW / 2f),
                )
              }
            }
            app.infinity.mpvz.preferences.SeekbarStyle.Thick -> {
              val trackH = (if (isScrubbing) 11.dp else 9.5.dp).toPx()
              val radius = trackH / 2f
              val thumbW = (if (isScrubbing) 3.dp else 3.5.dp).toPx()
              val gapHalf = (thumbW + 9.dp.toPx()) / 2f
              val leftEnd = (filledW - gapHalf).coerceIn(0f, size.width)
              val rightStart = (filledW + gapHalf).coerceIn(0f, size.width)
              if (size.width > rightStart) {
                drawRoundRect(
                  color = trackBgColor,
                  topLeft = androidx.compose.ui.geometry.Offset(rightStart, centerY - radius),
                  size = Size(size.width - rightStart, trackH),
                  cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius),
                )
              }
              if (leftEnd > 0f) {
                drawRoundRect(
                  color = accentColor,
                  topLeft = androidx.compose.ui.geometry.Offset(0f, centerY - radius),
                  size = Size(leftEnd, trackH),
                  cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius),
                )
              }
              val thumbLeft = (filledW - thumbW / 2f).coerceIn(0f, (size.width - thumbW).coerceAtLeast(0f))
              if (knobMorph > 0.005f) {
                drawThickSeekbarMorphKnob(
                  centerX = filledW,
                  centerY = centerY,
                  baseWidth = thumbW,
                  baseHeight = trackH,
                  morph = knobMorph,
                  glassEnabled = glassEnabled,
                  accentColor = accentColor,
                  path = morphAuxPath,
                )
              } else if (glassEnabled) {
                drawGlassSeekbarPillKnob(
                  topLeft = androidx.compose.ui.geometry.Offset(thumbLeft, centerY - radius),
                  size = Size(thumbW, trackH),
                  accentColor = accentColor,
                )
              } else {
                drawRoundRect(
                  color = accentColor,
                  topLeft = androidx.compose.ui.geometry.Offset(thumbLeft, centerY - radius),
                  size = Size(thumbW, trackH),
                  cornerRadius = androidx.compose.ui.geometry.CornerRadius(thumbW / 2f),
                )
              }
            }
            app.infinity.mpvz.preferences.SeekbarStyle.Slim -> {
              val trackH = (if (isScrubbing) 9.dp else 6.dp).toPx()
              val radius = trackH / 2f
              if (knobMorph > 0.005f && filledW > 0f) {
                if (filledW < size.width - 0.5f) {
                  wavyPath.reset()
                  wavyPath.addRoundRect(
                    androidx.compose.ui.geometry.RoundRect(
                      left = filledW,
                      top = centerY - radius,
                      right = size.width,
                      bottom = centerY + radius,
                      topLeftCornerRadius = androidx.compose.ui.geometry.CornerRadius.Zero,
                      bottomLeftCornerRadius = androidx.compose.ui.geometry.CornerRadius.Zero,
                      topRightCornerRadius = androidx.compose.ui.geometry.CornerRadius(radius),
                      bottomRightCornerRadius = androidx.compose.ui.geometry.CornerRadius(radius),
                    ),
                  )
                  drawPath(wavyPath, trackBgColor)
                }
              } else {
                drawRoundRect(
                  color = trackBgColor,
                  topLeft = androidx.compose.ui.geometry.Offset(0f, centerY - radius),
                  size = Size(size.width, trackH),
                  cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius),
                )
              }
              if (filledW > 0f) {
                val funnelW =
                  if (knobMorph > 0.005f) {
                    minOf(filledW, (18.dp.toPx() + 4.dp.toPx() * knobMorph).coerceAtLeast(trackH * 1.9f))
                  } else {
                    0f
                  }
                val solidRight = if (knobMorph > 0.005f) (filledW - funnelW).coerceAtLeast(0f) else filledW
                if (solidRight > 0f) {
                  val endR = if (solidRight >= size.width - 0.5f) radius else 0f
                  wavyPath.reset()
                  wavyPath.addRoundRect(
                    androidx.compose.ui.geometry.RoundRect(
                      left = 0f,
                      top = centerY - radius,
                      right = solidRight,
                      bottom = centerY + radius,
                      topLeftCornerRadius = androidx.compose.ui.geometry.CornerRadius(radius),
                      bottomLeftCornerRadius = androidx.compose.ui.geometry.CornerRadius(radius),
                      topRightCornerRadius = androidx.compose.ui.geometry.CornerRadius(endR),
                      bottomRightCornerRadius = androidx.compose.ui.geometry.CornerRadius(endR),
                    ),
                  )
                  drawPath(wavyPath, accentColor)
                }
                if (knobMorph > 0.005f) {
                  drawSlimGlassFunnelTip(
                    playedPx = filledW,
                    totalWidth = size.width,
                    centerY = centerY,
                    height = trackH,
                    outerRadius = radius,
                    accentColor = accentColor,
                    morph = knobMorph,
                    funnelPath = wavyPath,
                    rimPath = morphAuxPath,
                  )
                } else if (glassEnabled && filledW > 1f) {
                  val fadeW = minOf(filledW, 20.dp.toPx().coerceAtLeast(trackH * 2.2f))
                  val fadeStart = (filledW - fadeW).coerceAtLeast(0f)
                  clipPath(wavyPath) {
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
                          endX = filledW,
                        ),
                      topLeft = androidx.compose.ui.geometry.Offset(fadeStart, centerY - radius),
                      size = Size(fadeW, trackH),
                    )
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
                          endX = filledW,
                        ),
                      topLeft = androidx.compose.ui.geometry.Offset(fadeStart, centerY - radius),
                      size = Size(fadeW, trackH * 0.46f),
                    )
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
                          endX = filledW,
                        ),
                      topLeft = androidx.compose.ui.geometry.Offset(fadeStart, centerY + radius - rimH),
                      size = Size(fadeW, rimH),
                    )
                    if (filledW < size.width - 0.5f) {
                      val edgeW = 1.2.dp.toPx().coerceAtLeast(1f)
                      drawLine(
                        color = Color.White.copy(alpha = 0.82f),
                        start = androidx.compose.ui.geometry.Offset(filledW - edgeW * 0.5f, centerY - radius),
                        end = androidx.compose.ui.geometry.Offset(filledW - edgeW * 0.5f, centerY + radius),
                        strokeWidth = edgeW,
                      )
                    }
                  }
                }
              }
            }
            app.infinity.mpvz.preferences.SeekbarStyle.Wavy -> {
              val strokeW = 3.dp.toPx()
              val thumbW = 3.5.dp.toPx()
              val thumbH = 13.dp.toPx()
              val amp = if (isPlaying && !isScrubbing) 3.dp.toPx() else 0f
              val waveLen = 22.dp.toPx()
              val twoPi = (2.0 * kotlin.math.PI).toFloat()
              if (filledW < size.width) {
                drawLine(
                  color = trackBgColor,
                  start = androidx.compose.ui.geometry.Offset(filledW, centerY),
                  end = androidx.compose.ui.geometry.Offset(size.width, centerY),
                  strokeWidth = strokeW,
                  cap = androidx.compose.ui.graphics.StrokeCap.Round,
                )
              }
              if (filledW > 0.5f) {
                wavyPath.reset()
                val step = 2.dp.toPx().coerceAtLeast(1f)
                var x = 0f
                wavyPath.moveTo(0f, centerY + amp * kotlin.math.sin((filledW / waveLen) * twoPi - wavyPhase))
                while (x < filledW) {
                  x = (x + step).coerceAtMost(filledW)
                  val y = centerY + amp * kotlin.math.sin(((filledW - x) / waveLen) * twoPi - wavyPhase)
                  wavyPath.lineTo(x, y)
                }
                drawPath(
                  path = wavyPath,
                  color = accentColor,
                  style = androidx.compose.ui.graphics.drawscope.Stroke(
                    width = strokeW,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                  ),
                )
              }
              drawWavySeekbarMorphKnob(
                centerX = filledW,
                centerY = centerY,
                baseWidth = thumbW,
                baseHalfHeight = thumbH / 2f,
                morph = knobMorph,
                glassEnabled = glassEnabled,
                accentColor = accentColor,
                path = morphAuxPath,
              )
            }
          }
        },
    )
  }
}
