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
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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

  val sessionLive = ActivityMinimizePolicy.sessionLive(currentItem != null, sessionState.phase)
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

  val isPlaying = paused == false
  val artist = currentItem?.artist?.takeIf { it.isNotBlank() }
    ?: rawArtist?.takeIf { it.isNotBlank() }
    ?: rawAlbum?.takeIf { it.isNotBlank() }
    ?: context.getString(R.string.mini_player_unknown_artist)
  val title =
    queueState.currentItem?.title?.takeIf { queueState.isExplicitQueue && it.isNotBlank() }
      ?: rawMediaTitle?.takeIf { it.isNotBlank() }
      ?: currentItem?.title?.takeIf { it.isNotBlank() }
      ?: "Media Track"

  val isVideoMode = detachedPlaybackActive && hasRealVideo && !isAudioOnlyItem && enableVideoMiniPlayer

  DisposableEffect(isVideoMode) {
    if (isVideoMode) {
      PlaybackSession.setPropertyBoolean("sub-visibility", false)
    }
    onDispose {
      PlaybackSession.setPropertyBoolean("sub-visibility", true)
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
      val aspect = videoAspectRaw?.toFloat()
        ?: if ((videoWidth ?: 0L) > 0L && (videoHeight ?: 0L) > 0L) {
          videoWidth!!.toFloat() / videoHeight!!.toFloat()
        } else {
          16f / 9f
        }

      // Constrain aspect ratio between 0.5 (portrait) and 2.4 (ultrawide)
      val safeAspect = aspect.coerceIn(0.5f, 2.39f)

      Row(
        modifier = Modifier
          .fillMaxWidth()
          .drawBehind {
            val dur = duration?.toFloat() ?: 0f
            val pos = positionState.value?.toFloat() ?: 0f
            val progressFraction = if (dur > 0f) (pos / dur).coerceIn(0f, 1f) else 0f
            val trackY = size.height - 2.dp.toPx()
            val radius = androidx.compose.ui.geometry.CornerRadius(1.dp.toPx())
            drawRoundRect(color = progressTrackColor, topLeft = androidx.compose.ui.geometry.Offset(0f, trackY), size = Size(size.width, 2.dp.toPx()), cornerRadius = radius)
            if (progressFraction > 0f) {
              drawRoundRect(color = primaryContainerColor.copy(alpha = 0.72f), topLeft = androidx.compose.ui.geometry.Offset(0f, trackY), size = Size(size.width * progressFraction, 2.dp.toPx()), cornerRadius = radius)
            }
          }
          .height(76.dp)
          .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        // Video MPV Surface View Container
        Box(
          modifier = Modifier
            .fillMaxHeight()
            .aspectRatio(safeAspect)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black),
          contentAlignment = Alignment.Center,
        ) {
          AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { viewContext ->
              SurfaceView(viewContext).apply {
                // Render the video above the Compose window layers so the mini
                // player's Surface/clip does not paint over the SurfaceView.
                setZOrderMediaOverlay(true)
                holder.addCallback(object : SurfaceHolder.Callback {
                  override fun surfaceCreated(holder: SurfaceHolder) {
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
                    if (holder.surface.isValid) {
                      PlaybackSession.resizeSurface(width, height, owner = this@apply)
                    }
                  }

                  override fun surfaceDestroyed(holder: SurfaceHolder) {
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

        // Title and Status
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
          )
        }

        // Control Buttons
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
                modifier = Modifier.size(26.dp),
              )
            }
          }

          MiniPlayerGlassButton(
            glassEnabled = glassEnabled,
            opacity = glassOpacity,
            highlight = glassHighlight,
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
        miniAmbient?.copy(alpha = 0.55f)
          ?: MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f)
      val pillFillStart = MaterialTheme.colorScheme.primary.copy(alpha = 0.26f)
      val pillFillEnd = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
      val pillPlayhead = MaterialTheme.colorScheme.primary.copy(alpha = 0.9f)
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .drawBehind {
            drawRect(pillBase)
            val dur = duration?.toFloat() ?: 0f
            val pos = positionState.value?.toFloat() ?: 0f
            val fraction = if (dur > 0f) (pos / dur).coerceIn(0f, 1f) else 0f
            if (fraction > 0f) {
              val filled = size.width * fraction
              drawRect(
                brush = Brush.horizontalGradient(
                  colors = listOf(pillFillStart, pillFillEnd),
                  startX = 0f,
                  endX = size.width,
                ),
                size = Size(filled, size.height),
              )
              val headX = (filled - 1.dp.toPx()).coerceAtLeast(0f)
              drawRect(
                color = pillPlayhead,
                topLeft = androidx.compose.ui.geometry.Offset(headX, 0f),
                size = Size(1.5.dp.toPx(), size.height),
              )
            }
          }
          .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        // Music Cover Art
        Box(
          modifier = Modifier
            .size(48.dp)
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
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(24.dp),
            )
          }
        }

        Spacer(modifier = Modifier.width(12.dp))

        // Title & Track Status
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
          )
        }

        Spacer(modifier = Modifier.width(8.dp))

        // Play / Pause Action Button
        MiniPlayerGlassButton(
          glassEnabled = glassEnabled,
          opacity = glassOpacity,
          highlight = glassHighlight,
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
              modifier = Modifier.size(26.dp),
            )
          }
        }

        Spacer(modifier = Modifier.width(8.dp))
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
            modifier = Modifier.size(24.dp),
          )
        }

        Spacer(modifier = Modifier.width(8.dp))
        // Close Action Button
        MiniPlayerGlassButton(
          glassEnabled = glassEnabled,
          opacity = glassOpacity,
          highlight = glassHighlight,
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
  }
}

@Composable
private fun MiniPlayerGlassButton(
  glassEnabled: Boolean,
  opacity: Float,
  highlight: Float,
  onClick: () -> Unit,
  content: @Composable () -> Unit,
) {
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
                    allowFolderSidecar = allowSharedFallback && dataSourceReady,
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
