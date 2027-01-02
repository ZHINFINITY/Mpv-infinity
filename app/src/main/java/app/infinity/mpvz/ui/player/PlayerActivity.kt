/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import android.Manifest
import app.infinity.mpvz.ui.player.controls.MusicMinimizeTransitionPolicy
import app.infinity.mpvz.ui.player.controls.components.panels.SubtitlesBorderStyle
import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.MediaStore
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.widget.Toast
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import app.infinity.mpvz.preferences.preference.collectAsState as collectPreferenceAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.lifecycle.repeatOnLifecycle
import app.infinity.mpvz.BuildConfig
import app.infinity.mpvz.R
import app.infinity.mpvz.ui.widget.MusicPlayerWidgetProvider
import app.infinity.mpvz.database.entities.PlaybackStateEntity
import app.infinity.mpvz.database.entities.PlaylistEntity
import app.infinity.mpvz.database.entities.PlaylistItemEntity
import app.infinity.mpvz.database.repository.NetworkStreamEntryRepository
import app.infinity.mpvz.databinding.PlayerLayoutBinding
import app.infinity.mpvz.domain.anime4k.Anime4KManager
import app.infinity.mpvz.domain.network.NetworkPlaybackUri
import app.infinity.mpvz.domain.playbackstate.repository.PlaybackStateRepository
import app.infinity.mpvz.domain.torrent.TorrentStreamRequest
import app.infinity.mpvz.domain.thumbnail.LocalEmbeddedArtwork
import app.infinity.mpvz.domain.torrent.TorrentStreamException
import app.infinity.mpvz.domain.torrent.TorrentStreamResult
import app.infinity.mpvz.domain.torrent.TorrentStreamingEngine
import app.infinity.mpvz.domain.torrent.canonicalInfoHash
import app.infinity.mpvz.domain.torrent.isTorrentSource
import app.infinity.mpvz.network.AndroidCookieJar
import app.infinity.mpvz.network.NetworkUserAgent
import app.infinity.mpvz.preferences.AdvancedPreferences
import app.infinity.mpvz.preferences.AppearancePreferences
import app.infinity.mpvz.preferences.AudioChannels
import app.infinity.mpvz.preferences.AudioPlayerOrientation
import app.infinity.mpvz.preferences.AudioPreferences
import app.infinity.mpvz.preferences.BrowserPreferences
import app.infinity.mpvz.preferences.DecoderPreferences
import app.infinity.mpvz.preferences.InterpolationRuntimeApplyPolicy
import app.infinity.mpvz.preferences.LuaScriptSelection
import app.infinity.mpvz.preferences.MpvConfigControlledFeatures
import app.infinity.mpvz.preferences.MpvConfigOverridePolicy
import app.infinity.mpvz.preferences.PlayerPreferences
import app.infinity.mpvz.preferences.DEFAULT_SUBTITLE_FONT_FAMILY
import app.infinity.mpvz.preferences.SubtitleJustification
import app.infinity.mpvz.preferences.SubtitlesPreferences
import app.infinity.mpvz.preferences.VideoSortType
import app.infinity.mpvz.repository.MediaFileRepository
import app.infinity.mpvz.ui.browser.playlist.ALL_VIDEOS_PLAYLIST_ID
import app.infinity.mpvz.ui.browser.playlist.buildAllVideosPlaylistEntity
import app.infinity.mpvz.ui.browser.playlist.isAllVideosPlaylist
import app.infinity.mpvz.ui.cast.CastMediaSnapshot
import app.infinity.mpvz.ui.cast.CastPlaybackController
import app.infinity.mpvz.ui.player.controls.PlayerControls
import app.infinity.mpvz.ui.player.components.VideoAmbientBackground
import app.infinity.mpvz.ui.player.components.rememberVideoAmbientFrame
import app.infinity.mpvz.ui.player.ytdlp.YtdlpManager
import app.infinity.mpvz.ui.theme.MpvInfinityTheme
import app.infinity.mpvz.ui.torrent.TorrentSelectionActivity
import app.infinity.mpvz.utils.device.VulkanCapabilities
import app.infinity.mpvz.utils.history.RecentlyPlayedOps
import app.infinity.mpvz.utils.media.HttpUtils
import app.infinity.mpvz.utils.media.FontFamilyName
import app.infinity.mpvz.utils.media.JellyfinSessionReporter
import app.infinity.mpvz.utils.media.LocalHdrProbe
import app.infinity.mpvz.utils.media.MediaUtils
import app.infinity.mpvz.utils.media.fileExtension
import app.infinity.mpvz.utils.media.resolveSeekMode
import app.infinity.mpvz.utils.media.M3UParseResult
import app.infinity.mpvz.utils.media.M3URoute
import app.infinity.mpvz.utils.media.M3URoutingPolicy
import app.infinity.mpvz.utils.media.M3UParser
import app.infinity.mpvz.utils.media.MediaLibraryEvents
import app.infinity.mpvz.utils.media.PlaybackStateEvents
import app.infinity.mpvz.utils.media.SharedUrlExtractor
import app.infinity.mpvz.utils.media.SubtitleOps
import app.infinity.mpvz.utils.media.listTreeFilesSafely
import app.infinity.mpvz.utils.media.openPersistedTreeDocument
import app.infinity.mpvz.utils.storage.FileTypeUtils
import com.github.k1rakishou.fsaf.FileManager
import `is`.xyz.mpv.MPVLib
import `is`.xyz.mpv.MPVNode
import `is`.xyz.mpv.Utils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject
import okhttp3.OkHttpClient
import java.io.File
import java.lang.ref.WeakReference
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import app.infinity.mpvz.utils.media.BoundedProviderIo

private enum class BackgroundPlaybackStartResult {
  Started,
  PendingPermission,
  Blocked,
}

internal fun preparePlaybackItemForLoad(
  item: PlaybackItem,
  resolvedPageMediaUrl: String?,
  radioMimeType: String?,
): PlaybackItem =
  resolvedPageMediaUrl?.let { resolved ->
    item.copy(
      playableUri = resolved,
      headers =
        PlaybackHttpHeaders.withDefault(
          item.headers,
          "Referer",
          HttpUtils.extractRefererDomain(Uri.parse(item.playableUri)),
        ),
    )
  } ?: radioMimeType?.let { item.copy(mimeType = it) } ?: item

internal object RuntimeScriptStagePolicy {
  fun isUsable(targetIsFile: Boolean, copiedFromProvider: Boolean, cachedCopyAvailable: Boolean): Boolean =
    targetIsFile && (copiedFromProvider || cachedCopyAvailable)
}

/**
 * Main player activity that handles video playback using the MPV library.
 *
 * This activity manages:
 * - Video playback using MPV library
 * - System UI visibility (immersive mode)
 * - Audio focus management
 * - Picture-in-Picture (PiP) mode
 * - Background playback service
 * - MediaSession for external controls (Android Auto, Bluetooth, etc.)
 * - Playback state persistence and restoration
 * - Subtitle and audio track management
 * - Hardware key event handling
 *
 * @see PlayerViewModel for UI state management
 * @see MediaPlaybackService for background playback functionality
 */
@Suppress("TooManyFunctions", "LargeClass")
class PlayerActivity :
  AppCompatActivity(),
  PlayerHost {
  // ==================== ViewModels and Bindings ====================

  /**
   * View model for managing player UI state.
   */
  private val viewModel: PlayerViewModel by viewModels()

  /**
   * Binding for the player layout.
  */
  private val binding by lazy { PlayerLayoutBinding.inflate(layoutInflater) }
  private val nativeEngine by lazy {
    NativeMedia3Engine(
      context = this,
      enableMedia3Flow = decoderPreferences.mpvFlowFrameInterpolation.get(),
      media3FlowTargetFps = decoderPreferences.mpvFlowTargetFps.get(),
      media3FlowQuality = decoderPreferences.mpvFlowQuality.get(),
      media3FlowComputeApi = decoderPreferences.mpvFlowComputeApi.get(),
      media3FlowVisibilityResolverDebug = decoderPreferences.mpvFlowVisibilityResolverDebug.get(),
      media3FlowSoftBlendDebug = decoderPreferences.mpvFlowSoftBlendDebug.get(),
    ).also { engine ->
      engine.onEnded = { itemToken ->
        val callbackToken = capturePlayerObserverCallbackToken()
        runOnUiThread {
          if (!isPlayerObserverCallbackCurrent(callbackToken) ||
            !PlaybackItemEpochPolicy.isCurrent(
              itemToken,
              currentEpoch = engine.currentPlaybackMediaEpoch,
              currentPlaybackGeneration = PlaybackSession.state.value.generation,
            ) ||
            !ownsPlaybackSession() || isFinishing || isDestroyed ||
            !isNativeEngineActive() || nativeEngineOrNull() !== engine
          ) return@runOnUiThread
          handleNativePlaybackEnded()
        }
      }
      engine.onPlaybackError = { error, itemToken ->
        val callbackToken = capturePlayerObserverCallbackToken()
        runOnUiThread {
          if (!isPlayerObserverCallbackCurrent(callbackToken) ||
            !PlaybackItemEpochPolicy.isCurrent(
              itemToken,
              currentEpoch = engine.currentPlaybackMediaEpoch,
              currentPlaybackGeneration = PlaybackSession.state.value.generation,
            ) ||
            !ownsPlaybackSession() || !isNativeEngineActive() || nativeEngineOrNull() !== engine
          ) return@runOnUiThread
          handleNativePlaybackError(error)
        }
      }
    }
  }
  private var nativeEngineAttached = false
  private var nativeEngineConfigured = false
  /** Engine created by lazy initialization, including a setup that failed before readiness. */
  private var constructedNativeEngine: NativeMedia3Engine? = null
  /** Observable twin of [nativeEngineConfigured] for collectors that start before a video needs it. */
  private val nativeEngineBuilt = MutableStateFlow(false)
  private val idleNativePlaybackSnapshot = MutableStateFlow(NativePlaybackSnapshot())
  private val idleNativeFirstFrame = MutableStateFlow(false)
  private var playerStoppedAtElapsedRealtime = 0L
  private var pendingRendererRebuildAfterBackground = false
  private var nativeVideoSurfaceCallbackView: android.view.SurfaceView? = null
  private var nativeVideoSurfaceCallback: android.view.SurfaceHolder.Callback? = null
  private var pendingVideoTrackRestoreAfterRebuild = false
  // Auto-resume decision captured in restoreForegroundVideoAndAmbientIfUnlocked() and consumed
  // by rebuildRendererAfterLongBackground() so long-background rebuilds honor the setting.
  private var pendingAutoResumeAfterBackgroundRebuild = false
  private var pendingAutoResumePlaybackAfterRebuild = false
  private var pendingAutoResumeAfterRebuild = false
  private var pendingAutoResumePlayback = false
  private var pendingAutoResumeAfterLongBackground = false
  private var pendingAutoResumeMediaIdentifier: String? = null
  private var pendingAutoResumeForCurrentLoad = false
  private var autoResumeRevokedForCurrentLoad = false
  val nativePlaybackSnapshot get() = nativeEngineOrNull()?.snapshot ?: idleNativePlaybackSnapshot
  private val nativeFirstFrame get() = nativeEngineOrNull()?.hasRenderedFirstFrame ?: idleNativeFirstFrame
  private var glassEngineMode by mutableStateOf(PlaybackEngineMode.MPV)
  private var glassMediaGeneration by mutableStateOf(0L)
  private var activeEngineMode = PlaybackEngineMode.MPV
    set(value) {
      field = value
      glassEngineMode = value
      if (ownsPlaybackSession() && value == PlaybackEngineMode.NATIVE) {
        MediaPlaybackService.setNativeRendererOwnership(true)
        MediaPlaybackService.registerNativeController(nativeMediaControlController)
      }
      // Keep Native's saved state authoritative during an MPV reload. FILE_LOADED releases
      // this guard only after MPV has restored the shared settings and seek position.
    }
  private var engineHandoffJob: Job? = null
  private var nativeInterpolationRestartJob: Job? = null
  private var pendingNativeInterpolationFallbackState: NativeInterpolationRestartState? = null
  private var pendingInterpolationRestore: PlaybackPositionRestoreOverride? = null
  private var pendingInterpolationEngine: Pair<String, PlaybackEngineMode>? = null
  private val manualEngineOverrideState = mutableStateOf<Pair<String, PlaybackEngineMode>?>(null)
  private var manualEngineOverride: Pair<String, PlaybackEngineMode>?
    get() = manualEngineOverrideState.value
    set(value) {
      manualEngineOverrideState.value = value
    }
  @Volatile private var nativeVideoHintMediaId: String? = null
  private var manualOrientationOverride = false
  private val engineSelectionRequests =
    MutableSharedFlow<PlaybackEngineMode>(
      extraBufferCapacity = 1,
      onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
  private var pendingResetOverride: Pair<String, PlaybackEngineMode>? = null

  /**
   * Observer for MPV events.
   */
  private val playerObserver by lazy { PlayerObserver(this) }
  // Main-thread binding epoch fences callbacks already queued by a retired MPV core.
  @Volatile private var playerObserverBindingEpoch = 0L

  private fun isCurrentEngineHandoffRequest(
    requestGeneration: Long,
    mediaIdentifierSnapshot: String,
    playableUriSnapshot: String?,
    queueStableIdSnapshot: String?,
    queueOriginalUriSnapshot: String?,
  ): Boolean {
    val currentQueueItem = PlaybackSession.queue.value.currentItem
    return !isFinishing && !isDestroyed && ownsPlaybackSession() &&
      PlaybackEngineHandoffPolicy.isCurrent(
        expectedGeneration = requestGeneration,
        currentGeneration = mediaRequestGeneration,
        expectedMediaIdentifier = mediaIdentifierSnapshot,
        currentMediaIdentifier = activeSaveMediaIdentifier.ifBlank { mediaIdentifier },
        expectedPlayableUri = playableUriSnapshot,
        currentPlayableUri = currentPlayableUri?.takeIf { it.isNotBlank() },
        expectedQueueStableId = queueStableIdSnapshot,
        currentQueueStableId = currentQueueItem?.stableId,
        expectedQueueOriginalUri = queueOriginalUriSnapshot,
        currentQueueOriginalUri = currentQueueItem?.originalUri,
      )
  }

  internal fun capturePlayerObserverCallbackToken(): PlayerObserverCallbackToken =
    PlayerObserverCallbackToken(playerObserverBindingEpoch, PlaybackSession.state.value.generation)

  internal fun isPlayerObserverCallbackCurrent(token: PlayerObserverCallbackToken): Boolean =
    PlayerObserverCallbackPolicy.isCurrent(
      token, playerObserverBindingEpoch, PlaybackSession.state.value.generation,
    ) &&
      isActivePlaybackOwner() && !player.isExiting && !isFinishing && !isDestroyed

  /** Bind both the View surface callback and this Activity's session observer after every init. */
  internal fun bindMpvSessionCallbacksOnMain() {
    check(Looper.myLooper() == Looper.getMainLooper()) { "MPV callbacks must bind on Main" }
    playerObserverBindingEpoch++
    player.bindSessionCallbacksOnMain()
    PlaybackSession.addObserver(playerObserver)
  }

  /** Album art is a video track. INVISIBLE still lets stats.lua and cover art draw. */
  private fun hideMpvSurfaceForMusic() {
    // GONE matches the hole-punch fix. INVISIBLE still composites stats.lua and album art.
    hideMpvSurfaceAndOverlayForAudioOrMinimize()
  }

  /** GONE removes the compositor layer. INVISIBLE still lets stats.lua and album art paint. */
  private fun hideMpvSurfaceAndOverlayForAudioOrMinimize() {
    binding.player.alpha = 1f
    binding.player.visibility = View.GONE
    binding.media3SubtitleOverlay.visibility = View.GONE
    closeMpvConsoleForAudioOrMinimize()
  }

  private fun closeMpvConsoleForAudioOrMinimize() {
    if (PlaybackSession.getPropertyBoolean("user-data/mpv/console/open") == true) {
      PlaybackSession.command("script-message-to", "console", "disable")
    }
  }

  /** Keep MPV's compositor surface hidden for audio, including engine handoffs back to MPV. */
  private fun showMpvSurfaceUnlessMusic(alpha: Float = 1f) {
    if (isCurrentPlaybackAudio()) {
      hideMpvSurfaceAndOverlayForAudioOrMinimize()
      return
    }
    binding.player.alpha = alpha
    binding.player.visibility = View.VISIBLE
  }

  /** Keep the paused MPV frame visible while Native prepares a decoder and attaches its surface. */
  private fun prepareNativeVideoSurfaceForHandoff() {
    if (isCurrentPlaybackAudio()) {
      setNativeVideoSurfaceVisible(!pendingStartMinimizedAudio && !startedMinimizedAudio)
      hideMpvSurfaceForMusic()
      return
    }
    // SurfaceView must stay attached for Media3 to render; alpha keeps its empty buffer from
    // covering MPV until the first Native frame is ready to take over.
    binding.media3Player.videoSurfaceView?.apply {
      alpha = 0f
      visibility = View.VISIBLE
    }
    binding.media3Player.alpha = 0f
    binding.media3Player.visibility = View.VISIBLE
    showMpvSurfaceUnlessMusic()
  }

  /** Restore the paused MPV handoff state when Native setup fails before its first-frame wait. */
  private fun restoreMpvAfterFailedNativeHandoff(
    outgoingPositionMs: Long,
    outgoingPlaying: Boolean,
  ) {
    activeEngineMode = PlaybackEngineMode.MPV
    viewModel.setNativeEngineActive(false)
    PlaybackSession.restoreRetainedNetworkStreamForMpv()
    PlaybackSession.setPropertyBoolean("mute", false)
    // Native can fail after MPV was frozen and muted for the handoff. Restore
    // both properties here; otherwise the fallback surface shows MPV's paused
    // frame and the user sees a permanent paused icon.
    PlaybackSession.setPropertyDouble("time-pos", outgoingPositionMs / 1000.0)
    PlaybackSession.setPropertyBoolean("pause", !outgoingPlaying)
    if (outgoingPlaying) PlaybackSession.command("play")
    MediaPlaybackService.setNativeRendererOwnership(false)
    setNativeVideoSurfaceVisible(false)
    showMpvSurfaceUnlessMusic()
  }

  private fun restoreMpvSurfaceForVideo() {
    binding.player.clipToOutline = false
    binding.player.alpha = 1f
    binding.player.visibility = View.VISIBLE
    if (!isNativeEngineActive()) {
      binding.media3SubtitleOverlay.visibility = View.GONE
    }
  }

  /**
   * True when the current playback session was launched from the Secure Folder. Files hidden
   * there should never leave a trail in Recents/playback-history, regardless of how playback
   * later navigates (single file, auto-playlist, etc.).
   *
   * `PlayerActivity` is `singleTask`, so opening a new file while the player is already running
   * goes through `onNewIntent` (not `onCreate`) and reuses this same instance. This is a `var`
   * set explicitly in `onCreate` and recomputed from the current intent in `onNewIntent`
   * whenever genuinely new media is loaded — not a `by lazy` computed once and cached for the
   * activity's whole lifetime — so a stale value from an earlier, non-secure session can't
   * survive into a later secure-folder one (or vice versa). Defaults to `false` here since
   * `intent` isn't safely readable this early (before `onCreate`/`attach`).
   */
  private var isSecureFolderLaunch = false

  // ==================== Dependency Injection ====================

  /**
   * Repository for managing playback state.
   */
  private val playbackStateRepository: PlaybackStateRepository by inject()
  private val watchStatsRepository: app.infinity.mpvz.repository.WatchStatsRepository by inject()
  private var watchStatsTickerJob: Job? = null

  private val torrentStreamingEngine: TorrentStreamingEngine by inject()

  private val networkStreamEntryRepository: NetworkStreamEntryRepository by inject()

  private val networkHttpClient: OkHttpClient by inject()

  private val androidCookieJar: AndroidCookieJar by inject()

  /**
   * Repository for managing playlists.
   */
  private val playlistRepository: app.infinity.mpvz.database.repository.PlaylistRepository by inject()

  /**
   * Preferences for player settings.
   */
  private val playerPreferences: PlayerPreferences by inject()

  /**
   * Preferences for audio settings.
   */
  private val audioPreferences: AudioPreferences by inject()

  /**
   * Preferences for subtitle settings.
   */
  private val subtitlesPreferences: SubtitlesPreferences by inject()

  /**
   * Preferences for decoder and renderer settings.
   */
  private val decoderPreferences: DecoderPreferences by inject()

  /**
   * Preferences for advanced settings.
   */
  private val advancedPreferences: AdvancedPreferences by inject()

  /**
   * Preferences for browser settings.
   */
  private val browserPreferences: BrowserPreferences by inject()

  /**
   * Preferences for appearance settings.
   */
  private val appearancePreferences: AppearancePreferences by inject()

  /**
   * Manager for file operations.
   */
  private val fileManager: FileManager by inject()

  /**
   * Track selector for automatic audio/subtitle selection
   */
  private val trackSelector: TrackSelector by lazy {
    TrackSelector(audioPreferences, subtitlesPreferences)
  }

  // ==================== Views ====================

  /**
   * The MPV player view.
   */
  val player by lazy { binding.player }

  override fun currentThumbnailSource(): String? = currentPlayableUri

  /** The audio/video decision was made before creating this shared player Activity. */
  fun hasPreclassifiedMusicLaunch(): Boolean =
    (intent.getStringExtra("launch_source") == "music_m3u_playlist" ||
      intent.getBooleanExtra("radio_music_preclassified", false)) && isKnownAudioLaunch(intent)

  override fun isCurrentMediaKnownAudio(): Boolean {
    val extension =
      sequenceOf(fileName, currentPlayableUri)
        .filterNotNull()
        .map { it.fileExtension() }
        .firstOrNull { it in FileTypeUtils.AUDIO_EXTENSIONS || it in FileTypeUtils.VIDEO_EXTENSIONS }
    if (extension != null) return extension in FileTypeUtils.AUDIO_EXTENSIONS
    return isKnownAudioLaunch(intent)
  }

  private fun isAudioPlaybackState(identifier: String? = null): Boolean {
    val queueState = PlaybackSession.queue.value
    val item = if (identifier == null) {
      queueState.currentItem
    } else {
      queueState.items.firstOrNull { it.stableId == identifier }
    }
    if (item != null) return item.usesDedicatedAudioState()
    if (identifier != null && identifier != mediaIdentifier) return false
    return intent.getBooleanExtra("media_library_audio", false) ||
      intent.getBooleanExtra("is_audio", false) ||
      isKnownAudioLaunch(intent) ||
      viewModel.isAudioOnly.value ||
      isCurrentMediaKnownAudio()
  }

  private fun clearStaleMediaMetadataForLoad() {
    PlaybackSession.propString.clearMediaMetadata()
    runCatching { PlaybackSession.setPropertyString("force-media-title", "") }
  }

  // Renderer ownership is authoritative even while Native is preparing/seeking. Readiness
  // must not route controls or lifecycle saves back to the frozen MPV instance.
  override fun isNativeEngineActive(): Boolean = activeEngineMode == PlaybackEngineMode.NATIVE
    && nativeEngineConfigured

  private fun nativeEngineOrNull(): NativeMedia3Engine? =
    if (nativeEngineConfigured) nativeEngine else null

  /** Returns an already built engine for teardown without triggering lazy construction. */
  private fun nativeEngineForCleanup(): NativeMedia3Engine? =
    if (nativeEngineConfigured) nativeEngine else constructedNativeEngine

  private fun currentNativeEngineForClosedSession(
    generation: Long,
    currentItem: PlaybackItem,
  ): NativeMedia3Engine? {
    if (isFinishing || isDestroyed || !ownsPlaybackSession() || !isNativeEngineActive()) return null
    val liveItem = PlaybackSession.queue.value.currentItem ?: return null
    if (PlaybackSession.state.value.generation != generation ||
      liveItem.stableId != currentItem.stableId || liveItem.originalUri != currentItem.originalUri
    ) return null
    return nativeEngineOrNull()
  }

  private fun pauseNativePlaybackForClosedSessionIfCurrent(
    generation: Long,
    currentItem: PlaybackItem,
  ): Boolean {
    val engine = currentNativeEngineForClosedSession(generation, currentItem) ?: return false
    engine.setPlaying(false)
    return true
  }

  private fun stopNativePlaybackForClosedSessionIfCurrent(
    generation: Long,
    currentItem: PlaybackItem,
  ): Boolean {
    val engine = currentNativeEngineForClosedSession(generation, currentItem) ?: return false
    engine.stop()
    return true
  }

  private fun configureNativeEngineIfNeeded(force: Boolean = false) {
    val nativeSetupTiming = startupPhaseTiming ?: StartupTiming("PlayerActivityNative")
    val knownAudioLaunch = isKnownAudioLaunch(intent)
    nativeSetupTiming.mark("probe_known_audio_launch")
    val audioOnly =
      if (knownAudioLaunch) {
        false
      } else {
        val value = viewModel.isAudioOnly.value
        nativeSetupTiming.mark("probe_viewModel_init")
        value
      }
    val currentMediaKnownAudio =
      if (knownAudioLaunch || audioOnly) {
        false
      } else {
        val value = isCurrentMediaKnownAudio()
        nativeSetupTiming.mark("probe_current_media_known_audio")
        value
      }
    val isAudioLaunch = knownAudioLaunch || audioOnly || currentMediaKnownAudio
    if (!force && !PlayerLifecyclePolicy.shouldInitializeNativeMedia3Engine(isAudioLaunch)) {
      nativeSetupTiming.mark("engine_skipped_audio_launch")
      return
    }
    val engine = nativeEngine
    constructedNativeEngine = engine
    if (!nativeEngineAttached) {
      nativeSetupTiming.mark("nativeEngine_lazy_init")
      engine.attach(binding.media3Player)
      nativeSetupTiming.mark("nativeEngine_attach")
      configureNativeVideoSurfaceCallback()
      nativeSetupTiming.mark("native_surface_callback")
      engine.setSubtitleStyle(
        textColor = subtitlesPreferences.textColor.get(),
        backgroundColor = assBackColourOverride(subtitlesPreferences) ?: 0,
        borderColor = subtitlesPreferences.borderColor.get(),
        borderSize = subtitlesPreferences.borderSize.get(),
        fontSize = subtitlesPreferences.fontSize.get(),
        fontFamily = subtitlesPreferences.font.get(),
        bold = subtitlesPreferences.bold.get(),
        italic = subtitlesPreferences.italic.get(),
        fieldMask = subtitleStyleFieldMask(subtitlesPreferences),
      )
      nativeSetupTiming.mark("nativeEngine_subtitle_style")
      engine.setSubtitleScale(subtitlesPreferences.subScale.get())
      engine.setSubtitlePosition(subtitlesPreferences.subPos.get())
      engine.setHorizontalFlip(viewModel.transformState.value.isMirrored)
      engine.setVerticalFlip(viewModel.transformState.value.isVerticalFlipped)
      nativeEngineAttached = true
      nativeSetupTiming.mark("nativeEngine_subtitle_scale_position_flip")
    }
    // Always re-apply current filter preferences on activation (e.g. after switching Native -> MPV -> Native).
    engine.setDynamicCrop(playerPreferences.dynamicCrop.get())
    engine.setVideoFilterConfig(NativeVideoFilterConfig.fromPreferences(decoderPreferences))
    nativeSetupTiming.mark("nativeEngine_video_filter_config")
    nativeEngineConfigured = true
    nativeEngineBuilt.value = true
  }


  override fun isNativePlaying(): Boolean =
    isNativeEngineActive() && nativeEngineOrNull()?.snapshot?.value?.isPlaying == true

  override fun nativePlayWhenReady(): Boolean =
    isNativeEngineActive() && nativeEngineOrNull()?.currentPlayer?.playWhenReady == true

  override fun nativePlaybackSpeed(): Float =
    nativeEngineOrNull()?.currentPlayer?.playbackParameters?.speed ?: 1f

  override fun nativePauseUnpause() {
    nativeEngineOrNull()?.let { engine ->
      val isEnded = engine.currentPlayer.playbackState == androidx.media3.common.Player.STATE_ENDED
      val shouldPlay = !engine.currentPlayer.playWhenReady || isEnded
      if (shouldPlay && isEnded) {
        engine.seekTo(0L)
      }
      engine.setPlaying(shouldPlay)
    }
  }

  override fun nativePause() {
    nativeEngineOrNull()?.setPlaying(false)
  }

  override fun nativeUnpause() {
    nativeEngineOrNull()?.let { engine ->
      if (engine.currentPlayer.playbackState == androidx.media3.common.Player.STATE_ENDED) {
        engine.seekTo(0L)
      }
      engine.setPlaying(true)
    }
  }

  override fun nativeSeekBy(offsetMs: Long) {
    nativeEngineOrNull()?.seekBy(offsetMs)
  }

  override fun nativeSeekTo(positionMs: Long) {
    nativeEngineOrNull()?.seekTo(positionMs)
  }

  override fun nativeCancelSeekPreview() {
    nativeEngineOrNull()?.cancelSeekPreview()
  }

  override fun nativeSeekPreviewTo(positionMs: Long) {
    nativeEngineOrNull()?.seekPreviewTo(positionMs)
  }

  override fun nativePlaybackPositionSeconds(): Double =
    (nativeEngineOrNull()?.snapshot?.value?.positionMs?.coerceAtLeast(0L) ?: 0L) / 1000.0

  override fun nativePlaybackDurationSeconds(): Double =
    (nativeEngineOrNull()?.snapshot?.value?.durationMs?.coerceAtLeast(0L) ?: 0L) / 1000.0

  override fun nativeSetLoopA(positionSeconds: Double?) {
    nativeEngineOrNull()?.setLoopA(positionSeconds)
  }

  override fun nativeSetLoopB(positionSeconds: Double?) {
    nativeEngineOrNull()?.setLoopB(positionSeconds)
  }

  override fun nativeClearLoop() {
    nativeEngineOrNull()?.clearLoop()
  }

  override fun nativeSetSpeed(speed: Float) {
    nativeEngineOrNull()?.setSpeed(speed, audioPreferences.audioPitchCorrection.get())
  }

  override fun nativeAudioSessionId(): Int = nativeEngineOrNull()?.audioSessionId() ?: 0

  override fun nativeSetRepeatMode(repeatMode: RepeatMode) {
    nativeEngineOrNull()?.setRepeatMode(repeatMode)
  }

  override fun onVideoAspectChanged() {
    noteUserAspectChange()
    if (isVideoAmbientPresentationActive) {
      binding.root.post(::updateVideoAmbientPlayerBounds)
    }
  }

  private var interpolationControlRequestGeneration = 0L
  private var mpvInterpolationRestartJob: Job? = null
  private val mpvInterpolationNativeWork = MpvNativeWork()
  @Volatile private var mpvInterpolationReloadGeneration: Long? = null
  /** Last value chosen by the ambient presentation effect; Main-thread only. */
  private var composedVideoAmbientPresentationActive = false

  /** Apply newly written interpolation controls through the active engine's controlled reload. */
  fun applyInterpolationPreferencesFromControls() {
    if (!ownsPlaybackSession() || isFinishing || isDestroyed) return
    interpolationControlRequestGeneration++
    if (!isNativeEngineActive()) {
      requestMpvInterpolationRestart()
      return
    }
    requestNativeInterpolationRestart()
  }

  /** Native shortcuts re-prepare the same MediaItem and restore its exact position and play intent. */
  private fun requestNativeInterpolationRestart() {
    if (activeEngineMode != PlaybackEngineMode.NATIVE || nativeInterpolationRestartJob?.isActive == true) return
    nativeInterpolationRestartJob = lifecycleScope.launch {
      delay(180L)
      while (true) {
        val requestGeneration = interpolationControlRequestGeneration
        val enabled = decoderPreferences.mpvFlowFrameInterpolation.get()
        val targetFps = decoderPreferences.mpvFlowTargetFps.get()
        if (!ownsPlaybackSession() || isFinishing || isDestroyed ||
          activeEngineMode != PlaybackEngineMode.NATIVE || !nativeEngineConfigured
        ) return@launch

        val backend = nativeEngineOrNull() ?: return@launch
        val player = backend.currentPlayer
        val item = player.currentMediaItem ?: return@launch
        val mediaUri = item.localConfiguration?.uri?.toString()
        val stableMediaId = activeSaveMediaIdentifier.ifBlank { mediaIdentifier }
        val state = NativeInterpolationRestartPolicy.capture(
          stableMediaId = stableMediaId,
          mediaUri = mediaUri,
          positionMs = backend.positionForPersistenceMs() ?: player.currentPosition,
          playWhenReady = player.playWhenReady &&
            player.playbackState != androidx.media3.common.Player.STATE_ENDED,
          mediaRequestGeneration = mediaRequestGeneration,
        ) ?: run {
          Log.w(TAG, "Native interpolation reload skipped because the current item has no stable position")
          return@launch
        }

        fun stillCurrent(): Boolean {
          val activeBackend = nativeEngineOrNull()
          val activePlayer = activeBackend?.currentPlayer
          return NativeInterpolationRestartPolicy.stillOwns(
            state = state,
            currentStableMediaId = activeSaveMediaIdentifier.ifBlank { mediaIdentifier },
            currentMediaUri = activePlayer?.currentMediaItem?.localConfiguration?.uri?.toString(),
            currentMediaRequestGeneration = mediaRequestGeneration,
            nativeActive = activeEngineMode == PlaybackEngineMode.NATIVE && nativeEngineConfigured &&
              activeBackend === backend &&
              manualEngineOverride?.takeIf { it.first == state.stableMediaId }?.second != PlaybackEngineMode.MPV,
            ownsPlaybackSession = ownsPlaybackSession() && !isFinishing && !isDestroyed,
          )
        }
        if (!stillCurrent()) return@launch
        pendingNativeInterpolationFallbackState = state

        val result = try {
          backend.restartCurrentItemForInterpolation(
            state = state,
            enabled = enabled,
            targetFps = targetFps,
            isCurrent = ::stillCurrent,
          )
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (error: Exception) {
          Log.e(TAG, "Native interpolation controlled reload failed", error)
          NativeInterpolationRestartResult.PLAYBACK_FAILED
        }

        when (result) {
          NativeInterpolationRestartResult.APPLIED -> {
            if (pendingNativeInterpolationFallbackState == state) pendingNativeInterpolationFallbackState = null
            Log.i(TAG, "Native interpolation shortcut reloaded the same item at ${state.positionMs} ms")
          }
          NativeInterpolationRestartResult.FLOW_UNAVAILABLE -> {
            if (pendingNativeInterpolationFallbackState == state) pendingNativeInterpolationFallbackState = null
            Log.w(TAG, "Native interpolation reload not applied; Flow is unavailable for this device or format")
            if (!stillCurrent()) return@launch
            if (requestGeneration != interpolationControlRequestGeneration ||
              enabled != decoderPreferences.mpvFlowFrameInterpolation.get() ||
              targetFps != decoderPreferences.mpvFlowTargetFps.get()
            ) continue
            return@launch
          }
          NativeInterpolationRestartResult.SUPERSEDED -> {
            if (!stillCurrent()) return@launch
            if (pendingNativeInterpolationFallbackState == state) pendingNativeInterpolationFallbackState = null
          }
          NativeInterpolationRestartResult.PLAYBACK_FAILED -> {
            Log.w(TAG, "Native interpolation reload failed; switching this item to MPV")
            // Decoder errors may already have requested the same fallback. The per-item override
            // and ownership guard keep this idempotent while covering unclassified failures too.
            if (stillCurrent()) {
              selectEngineForCurrentVideo(PlaybackEngineMode.MPV)
            }
            return@launch
          }
        }

        if (!stillCurrent()) return@launch
        if (requestGeneration != interpolationControlRequestGeneration ||
          enabled != decoderPreferences.mpvFlowFrameInterpolation.get() ||
          targetFps != decoderPreferences.mpvFlowTargetFps.get()
        ) continue
        return@launch
      }
    }
  }
  /** Only the interpolation shortcuts have permission to recreate MPV. Never used by Native. */
  private fun requestMpvInterpolationRestart() {
    if (activeEngineMode != PlaybackEngineMode.MPV || mpvInterpolationRestartJob?.isActive == true) return
    mpvInterpolationRestartJob = lifecycleScope.launch {
      // Coalesce taps before touching the core. Once a transaction starts, finish restoration
      // before consuming any newer preference; never cancel in the middle of native teardown.
      delay(180L)
      while (true) {
        val enabled = decoderPreferences.mpvFlowFrameInterpolation.get()
        val targetFps = decoderPreferences.mpvFlowTargetFps.get()
        if (!ownsPlaybackSession() || isFinishing || isDestroyed ||
          activeEngineMode != PlaybackEngineMode.MPV) return@launch
        if (MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.FRAME_INTERPOLATION)) {
          Log.i(TAG, "Interpolation preference saved; MPV configuration owns the effective setting")
          return@launch
        }
        if (player.interpolationConfigurationApplied(enabled, targetFps)) {
          Log.i(TAG, "MPV interpolation options already configured; synthesis not inferred from options")
          return@launch
        }
        val session = PlaybackSession.state.value
        val item = session.currentItem ?: return@launch
        val position = PlaybackSession.getPropertyDouble("time-pos")
        if (!isReady || session.phase !in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND) ||
          activeSaveMediaIdentifier != mediaIdentifier || position == null || !position.isFinite() ||
          PlaybackSession.getPropertyBoolean("seekable") != true) {
          Toast.makeText(this@PlayerActivity, R.string.toast_interpolation_restart_not_seekable, Toast.LENGTH_LONG).show()
          return@launch
        }
        val snapshot = MpvInterpolationRestartState(
          mediaId = activeSaveMediaIdentifier,
          sessionGeneration = session.generation,
          positionSeconds = position.coerceAtLeast(0.0),
          paused = PlaybackSession.getPropertyBoolean("pause") ?: session.paused,
          tracks = listOf("aid" to "audio", "sid" to "sub", "secondary-sid" to "sub", "vid" to "video")
            .mapNotNull { (property, type) ->
              captureMpvTrackSelection(type, property, null)?.let { property to it }
            }.toMap(),
          doubleProperties = listOf("speed", "audio-delay", "sub-delay", "sub-speed", "volume",
            "video-zoom", "video-pan-x", "video-pan-y", "sub-scale", "sub-pos", "secondary-sub-pos",
            "secondary-sub-delay", "secondary-sub-speed")
            .mapNotNull { key -> PlaybackSession.getPropertyDouble(key)?.takeIf { it.isFinite() }?.let { key to it } }.toMap(),
          stringProperties = listOf("video-aspect-override", "video-unscaled", "video-rotate", "keepaspect", "vf", "loop-file", "ab-loop-a", "ab-loop-b")
            .mapNotNull { key -> PlaybackSession.getPropertyString(key)?.let { key to it } }.toMap(),
          muted = PlaybackSession.getPropertyBoolean("mute") ?: false,
          externalSubtitles = viewModel.externalSubtitles,
        )
        val request = mediaRequestGeneration
        val queueBefore = PlaybackSession.queue.value
        val queueIndexBefore = queueBefore.currentIndex
        val queueItemBefore = queueBefore.currentItem?.stableId
        val loopState = viewModel.abLoopState.value
        val aspect = viewModel.videoAspect.value
        val customAspect = if (viewModel.mpvDynamicCrop.value) viewModel.currentAspectRatio.value.toFloat()
          else PlaybackSession.getPropertyDouble("video-aspect-override")?.toFloat()?.takeIf { it > 0f } ?: 0f
        val aspectChangeGenerationAtCapture = userAspectChangeGeneration
        var loadGeneration: Long? = null
        var coreReplacementStarted = false
        var appliedEnabled = enabled
        var appliedFps = targetFps
        fun stillCurrent(): Boolean {
          val session = PlaybackSession.state.value
          val queue = PlaybackSession.queue.value
          return !isFinishing && !isDestroyed && activeEngineMode == PlaybackEngineMode.MPV &&
            activeSaveMediaIdentifier == snapshot.mediaId && mediaIdentifier == snapshot.mediaId &&
            MpvRestartOwnershipPolicy.accepts(
              ownsOwner = ownsPlaybackSession(),
              requestMatches = request == mediaRequestGeneration,
              mediaMatches = true,
              queueMatches = queue.currentIndex == queueIndexBefore &&
                queue.currentItem?.stableId == queueItemBefore,
              currentItemMatches = session.currentItem?.stableId == item.stableId,
              currentItemAbsent = session.currentItem == null,
              phase = session.phase,
              generation = session.generation,
              expectedRetiredGeneration = snapshot.sessionGeneration,
              committedGeneration = loadGeneration,
              coreReplacementStarted = coreReplacementStarted,
            )
        }
        if (InterpolationRuntimeApplyPolicy.decision(false, playbackActive = true,
            restartAuthorized = true, isMpv = true) !=
          InterpolationRuntimeApplyPolicy.Decision.RESTART_PRESERVING_STATE) return@launch
        var success = false
        try {
          success = MpvInterpolationRestartTransaction.run(snapshot,
            object : MpvInterpolationRestartTransaction.Host {
              override fun isCurrent(state: MpvInterpolationRestartState) = stillCurrent()
              override suspend fun freeze(state: MpvInterpolationRestartState): Boolean {
                if (!mpvInterpolationNativeWork.execute { stillCurrent() && PlaybackSession.setPauseForEngineHandoff(true) }) return false
                repeat(20) {
                  if (!stillCurrent()) return false
                  if (mpvInterpolationNativeWork.execute { PlaybackSession.getPropertyBoolean("pause") == true }) return true
                  delay(25L)
                }
                return false
              }
              override suspend fun reconfigureAndLoad(state: MpvInterpolationRestartState): Long? {
                if (!stillCurrent()) return null
                // SurfaceHolder and other View state are Main-only. Detach first, then perform
                // every JNI lifecycle call on the serialized native worker. In particular,
                // initialize/destroy must never be reached through a Main dispatcher.
                withContext(Dispatchers.Main.immediate) {
                  if (!stillCurrent()) return@withContext
                  cancelPlaybackLoadRecovery()
                  player.snapshotDisplayRefreshRateOnMain()
                  player.snapshotPreferredDisplayRefreshRateOnMain()
                  mediaLoadJob?.cancel()
                  engineHandoffJob?.cancel()
                  viewModel.setAmbientLifecycleActive(false)
                  setVideoAmbientPresentationActive(false)
                  appliedEnabled = decoderPreferences.mpvFlowFrameInterpolation.get()
                  appliedFps = decoderPreferences.mpvFlowTargetFps.get()
                  player.forceMpvInterpolationOwner = true
                  player.releaseSurface()
                  isReady = false
                  viewModel.onVideoLoadStarted()
                }
                if (!stillCurrent()) return null
                coreReplacementStarted = true
                mpvInterpolationNativeWork.execute { PlaybackSession.invalidateCoreConfiguration() }
                val init = mpvInterpolationNativeWork.execute {
                  if (stillCurrent()) player.initializeSession(filesDir.path, cacheDir.path)
                  else Result.failure(IllegalStateException("Playback owner changed before core initialization"))
                }
                if (init.isFailure) return null
                withContext(Dispatchers.Main.immediate) {
                  if (!stillCurrent()) return@withContext
                  // bindSessionCallbacksOnMain() is performed by the idempotent helper.
                  bindMpvSessionCallbacksOnMain()
                }
                if (!stillCurrent()) return null
                val generation = PlaybackSession.loadWithBoundedProviderResolution(
                  item = item,
                  verifyNativePathAfterRestart = true,
                  positionRestoreOverride = PlaybackPositionRestoreOverride(state.positionSeconds, paused = true),
                  onGenerationReserved = { token ->
                    loadGeneration = token
                    mpvInterpolationReloadGeneration = token
                    mpvAspectLoadRequestGeneration[token] = request
                  },
                  commit = { nativeLoad ->
                    mpvInterpolationNativeWork.execute {
                      if (!stillCurrent()) -1L
                      else nativeLoad().also { token ->
                        if (token >= 0L) {
                          loadGeneration = token
                          mpvInterpolationReloadGeneration = token
                        }
                      }
                    }
                  },
                )
                return generation.takeIf { it >= 0L }
              }
              override suspend fun awaitAndRestore(state: MpvInterpolationRestartState, generation: Long): Boolean {
                val ready = withTimeoutOrNull(30_000L) {
                  PlaybackSession.state.first {
                    !stillCurrent() || (it.generation == generation &&
                      it.phase in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND) &&
                      it.surfaceAttached && !PlaybackSession.isPositionRestorePending(generation))
                  }
                } ?: return false
                if (!stillCurrent() || ready.generation != generation) return false
                for (uri in state.externalSubtitles) {
                  mpvInterpolationNativeWork.execute {
                    if (stillCurrent() && readSharedMpvTracks("sub").orEmpty().none { it.metadata.externalUri == uri }) {
                      viewModel.addSubtitleSuspend(Uri.parse(uri), select = false, silent = true, forceMpvReload = true)
                    }
                  }
                  if (!stillCurrent()) return false
                }
                val tracksRestored = withTimeoutOrNull(5_000L) {
                  while (stillCurrent()) {
                    val restored = mpvInterpolationNativeWork.execute {
                      if (!stillCurrent()) return@execute false
                      var restored = true
                      for ((property, encoded) in state.tracks) {
                        val selection = PlaybackStatePersistence.decodeSelection(encoded) ?: continue
                        val type = when (property) { "aid" -> "audio"; "vid" -> "video"; else -> "sub" }
                        val tracks = readSharedMpvTracks(type).orEmpty()
                        val index = TrackSelectionMatcher.findMatchIndex(selection, tracks.map { it.metadata })
                        if (index == null) restored = false
                        else {
                          val id = if (index < 0) null else tracks[index].id
                          val expected = id?.toString() ?: "no"
                          if (PlaybackSession.getPropertyString(property) != expected) setTrackSelectionId(property, id)
                          if (PlaybackSession.getPropertyString(property) != expected) restored = false
                        }
                      }
                      restored
                    }
                    if (restored) return@withTimeoutOrNull true
                    delay(25L)
                  }
                  false
                } == true
                if (!stillCurrent()) return false
                mpvInterpolationNativeWork.execute {
                  if (stillCurrent()) {
                    state.doubleProperties.forEach { (key, value) -> PlaybackSession.setPropertyDouble(key, value) }
                    state.stringProperties.forEach { (key, value) ->
                      if (key != "video-aspect-override") PlaybackSession.setPropertyString(key, value)
                    }
                  }
                }
                if (!stillCurrent()) return false
                val aspectAndLoopRestored = withContext(Dispatchers.Main.immediate) {
                  if (!stillCurrent()) return@withContext false
                  val useCapturedAspect = userAspectChangeGeneration == aspectChangeGenerationAtCapture
                  val aspectToRestore = if (useCapturedAspect) aspect else viewModel.videoAspect.value
                  val customAspectToRestore =
                    if (useCapturedAspect) customAspect else viewModel.currentAspectRatio.value.toFloat()
                  state.doubleProperties["video-zoom"]?.let { viewModel.setVideoZoom(it.toFloat()) }
                  viewModel.restoreVideoAspect(aspectToRestore.name, customAspectToRestore, showUpdate = false)
                  viewModel.restoreABLoopState(loopState)
                  true
                }
                if (!aspectAndLoopRestored || !stillCurrent()) return false
                val positionRestored = withTimeoutOrNull(5_000L) {
                  var reissued = false
                  val started = android.os.SystemClock.uptimeMillis()
                  while (stillCurrent()) {
                    val confirmed = mpvInterpolationNativeWork.execute {
                      if (!stillCurrent()) false else {
                        val actual = PlaybackSession.getPropertyDouble("time-pos")
                        val seeking = PlaybackSession.getPropertyBoolean("seeking")
                        val restored = MpvPositionRestoreSeekPolicy.isRestored(actual, state.positionSeconds, seeking)
                        // A restore seek that raced FILE_LOADED can be dropped; re-issue it once, exactly.
                        if (!restored && !reissued && seeking != true &&
                          android.os.SystemClock.uptimeMillis() - started >= 1_500L) {
                          reissued = true
                          PlaybackSession.commandForGeneration(generation,
                            *MpvPositionRestoreSeekPolicy.command(state.positionSeconds))
                        }
                        restored
                      }
                    }
                    if (confirmed) return@withTimeoutOrNull true
                    delay(25L)
                  }
                  false
                } == true
                if (!stillCurrent()) return false
                val pauseRestored = mpvInterpolationNativeWork.execute {
                  if (!stillCurrent()) false else {
                    PlaybackSession.setPropertyBoolean("mute", state.muted)
                    PlaybackSession.setPropertyBoolean("pause", state.paused)
                    PlaybackSession.getPropertyBoolean("pause") == state.paused
                  }
                }
                if (!stillCurrent()) return false
                if (stillCurrent()) viewModel.setAmbientLifecycleActive(true)
                // This checks accepted renderer/timing init options, not just saved prefs. The
                // requested change succeeded when the replacement core accepted them and playback
                // state was handed back; a late position/track confirmation is reported, not treated
                // as a failed restart (device log 1896: interpolation ran at 120 Hz while the old
                // 0.25 s keyframe check timed out and showed the failure toast).
                val optionsApplied = player.interpolationConfigurationApplied(appliedEnabled, appliedFps)
                if (!positionRestored || !tracksRestored) {
                  Log.w(TAG, "MPV interpolation reload: options_applied=$optionsApplied " +
                    "position_restored=$positionRestored tracks_restored=$tracksRestored pause_restored=$pauseRestored")
                }
                return optionsApplied && pauseRestored
              }
            })
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (error: Throwable) {
          Log.e(TAG, "Controlled MPV interpolation restart failed", error)
        } finally {
          if (mpvInterpolationReloadGeneration == loadGeneration) mpvInterpolationReloadGeneration = null
          // A failed seek/track confirmation must not leave an otherwise restored video paused.
          if (stillCurrent()) {
            withContext(kotlinx.coroutines.NonCancellable) {
              mpvInterpolationNativeWork.execute {
                if (stillCurrent()) {
                  PlaybackSession.setPropertyBoolean("mute", snapshot.muted)
                  PlaybackSession.setPropertyBoolean("pause", snapshot.paused)
                }
              }
            }
            if (stillCurrent()) {
              viewModel.setAmbientLifecycleActive(true)
              // Ambient was stopped before teardown; restart it on every exit path, otherwise the
              // player controls lose the ambient tint and fall back to black after a reload.
              viewModel.restartAmbientIfActive()
              // The Compose effect that owns this flag is keyed on an unchanged value after a reload,
              // so it does not re-run; restore the last composed decision instead of forcing it on.
              val presentation = composedVideoAmbientPresentationActive
              setVideoAmbientPresentationActive(presentation, showBackground = presentation)
            }
          }
        }
        if (!ownsPlaybackSession() || isFinishing || isDestroyed || request != mediaRequestGeneration ||
          activeEngineMode != PlaybackEngineMode.MPV || mediaIdentifier != snapshot.mediaId) return@launch
        if (!success || !stillCurrent()) {
          Log.w(TAG, "Could not confirm MPV interpolation reload/state/options restoration")
          Toast.makeText(this@PlayerActivity, R.string.toast_interpolation_restart_failed, Toast.LENGTH_LONG).show()
          return@launch
        }
        Log.i(TAG, "MPV reloaded; position, pause, tracks and options confirmed; synthesized frames not inferred")
        // A tap during the reload updates prefs but cannot start a second concurrent teardown.
        // Consume the latest complete preference pair only after restoring this transaction.
        if (decoderPreferences.mpvFlowFrameInterpolation.get() == appliedEnabled &&
          decoderPreferences.mpvFlowTargetFps.get() == appliedFps) break
      }
    }
  }
  private fun handleNativePlaybackEnded() {
    if (!isNativeEngineActive()) return
    // Commit the ended item's final position/watched state before repeat or queue advancement.
    saveVideoPlaybackState(fileName, immediate = true)
    val autoplay = playerPreferences.autoplayNextVideo.get()
    when {
      viewModel.shouldRepeatCurrentFile() -> {
        nativeEngineOrNull()?.seekTo(0L)
        nativeEngineOrNull()?.setPlaying(true)
      }
      (autoplay || viewModel.shouldRepeatPlaylist()) && viewModel.hasNext() -> playNextQueueItem()
      else -> finishAtEofIfRequested()
    }
  }

  @OptIn(UnstableApi::class)
  private fun handleNativePlaybackError(error: PlaybackException) {
    if (activeEngineMode != PlaybackEngineMode.NATIVE || !ownsPlaybackSession() || isFinishing || isDestroyed) return
    val causeClassNames = buildList {
      val seen = mutableSetOf<Throwable>()
      var cause: Throwable? = error
      while (cause != null && seen.add(cause)) {
        add(cause.javaClass.name)
        cause = cause.cause
      }
    }
    val rendererFailure = error as? ExoPlaybackException
    val fallbackKind = NativePlaybackRecoveryPolicy.fallbackKind(
      errorCodeName = error.errorCodeName,
      causeClassNames = causeClassNames,
      rendererName = rendererFailure?.rendererName,
      rendererMimeType = rendererFailure?.rendererFormat?.sampleMimeType,
    ) ?: run {
      viewModel.onVideoLoadFailed()
      return
    }

    Log.w(
      "Mpv∞-PlayerActivity",
      "Native ${fallbackKind.name.lowercase()} failure; switching this item to MPV " +
        "(code=${error.errorCodeName},renderer=${rendererFailure?.rendererName ?: "unknown"}," +
        "format=${rendererFailure?.rendererFormat?.sampleMimeType ?: "unknown"})",
    )
    // Recover without a blocking user-facing popup. The engine handoff snapshots position and
    // play/pause state, and records an item-local override rather than changing the global engine.
    selectEngineForCurrentVideo(PlaybackEngineMode.MPV)
  }

  override fun nativeSetZoom(zoom: Float) {
    nativeEngineOrNull()?.setZoom(zoom)
  }

  override fun nativeSetPan(x: Float, y: Float) {
    nativeEngineOrNull()?.setPan(x, y)
  }

  override fun nativeSetZoomAndPan(zoom: Float, x: Float, y: Float) {
    nativeEngineOrNull()?.setZoomAndPan(zoom, x, y)
  }

  override fun nativeApplyVideoFilters(config: NativeVideoFilterConfig) {
    nativeEngineOrNull()?.setVideoFilterConfig(config)
  }

  private fun buildNativeMediaControlState(): NativeMediaControlState {
    val snapshot = nativeEngineOrNull()?.snapshot?.value
    val player = nativeEngineOrNull()?.currentPlayer
    val title = currentBackgroundPlaybackTitle()
    val durationMs = (snapshot?.durationMs ?: player?.duration ?: 0L).coerceAtLeast(0L)
    val positionMs = (snapshot?.positionMs ?: player?.currentPosition ?: 0L).coerceAtLeast(0L)
    val isPlaying = snapshot?.isPlaying ?: (player?.isPlaying == true)
    val playWhenReady = player?.playWhenReady == true && player.playbackState != androidx.media3.common.Player.STATE_ENDED
    val isBuffering = player?.playbackState == androidx.media3.common.Player.STATE_BUFFERING
    val isEnded = snapshot?.isEnded == true || player?.playbackState == androidx.media3.common.Player.STATE_ENDED
    val isReady = snapshot?.isReady == true || player?.playbackState == androidx.media3.common.Player.STATE_READY
    val speed = snapshot?.speed ?: player?.playbackParameters?.speed ?: 1.0f
    return NativeMediaControlState(
      title = title,
      artist = "",
      uri = currentDurableMediaUri(),
      identifier = currentNotificationMediaIdentifier(),
      isPlaying = isPlaying,
      playWhenReady = playWhenReady,
      isBuffering = isBuffering,
      isReady = isReady,
      isEnded = isEnded,
      positionMs = positionMs,
      durationMs = durationMs,
      speed = speed,
      hasNext = hasNextQueueItem(),
      hasPrevious = hasPreviousQueueItem(),
    )
  }

  private val nativeMediaControlController =
    object : NativeMediaControlController {
      override fun currentState(): NativeMediaControlState = buildNativeMediaControlState()

      override fun play() {
        runOnUiThread {
          nativeUnpause()
          MediaPlaybackService.publishNativePlaybackUpdate(buildNativeMediaControlState())
        }
      }

      override fun pause() {
        runOnUiThread {
          nativePause()
          MediaPlaybackService.publishNativePlaybackUpdate(buildNativeMediaControlState())
        }
      }

      override fun togglePlayPause() {
        runOnUiThread {
          nativePauseUnpause()
          MediaPlaybackService.publishNativePlaybackUpdate(buildNativeMediaControlState())
        }
      }

      override fun seekTo(positionMs: Long) {
        runOnUiThread {
          nativeSeekTo(positionMs)
          MediaPlaybackService.publishNativePlaybackUpdate(buildNativeMediaControlState())
        }
      }

      override fun seekBy(offsetMs: Long) {
        runOnUiThread {
          nativeSeekBy(offsetMs)
          MediaPlaybackService.publishNativePlaybackUpdate(buildNativeMediaControlState())
        }
      }

      override fun skipToNext(): Boolean {
        if (!hasNextQueueItem()) return false
        runOnUiThread {
          syncPlaylistFromSession()
          playNextQueueItem()
        }
        return true
      }

      override fun skipToPrevious(): Boolean {
        if (!hasPreviousQueueItem()) return false
        runOnUiThread {
          syncPlaylistFromSession()
          playPreviousQueueItem()
        }
        return true
      }

      override fun skipToQueueItem(index: Int): Boolean {
        runOnUiThread {
          syncPlaylistFromSession()
          playQueueItem(index)
        }
        return true
      }

      override fun stopAndClose() {
        runOnUiThread {
          if (fileName.isNotBlank()) saveVideoPlaybackState(fileName, immediate = true)
          nativeEngineOrNull()?.stop()
          if (!isFinishing && !isDestroyed) finish()
        }
      }

      override fun setVolumeScale(scale: Float) {
        runOnUiThread {
          nativeEngineOrNull()?.setVolumeScale(scale)
        }
      }
    }

  override fun nativeSetHorizontalFlip(enabled: Boolean) {
    nativeEngineOrNull()?.setHorizontalFlip(enabled)
  }

  override fun nativeSetVerticalFlip(enabled: Boolean) {
    nativeEngineOrNull()?.setVerticalFlip(enabled)
  }

  override fun nativeSetSubtitleScale(scale: Float) {
    nativeEngineOrNull()?.setSubtitleScale(scale)
  }

  override fun nativeSetSubtitlePosition(position: Int) {
    nativeEngineOrNull()?.setSubtitlePosition(position)
  }

  override fun nativeSelectSubtitle(groupIndex: Int, trackIndex: Int) {
    nativeEngineOrNull()?.selectSubtitleTrack(groupIndex, trackIndex)
  }

  override fun nativeDisableSubtitles() {
    nativeEngineOrNull()?.disableSubtitles()
  }

  override fun nativeAddSubtitle(uri: Uri, select: Boolean): Boolean =
    nativeEngineOrNull()?.addExternalSubtitle(uri, select) == true

  override fun nativeSetDynamicCrop(enabled: Boolean) {
    nativeEngineOrNull()?.setDynamicCrop(enabled)
    if (isVideoAmbientPresentationActive) updateVideoAmbientPlayerBounds()
  }

  override fun nativeSetVideoAspect(aspect: VideoAspect) {
    nativeEngineOrNull()?.setVideoAspect(aspect)
  }

  override fun nativeSetCustomAspectRatio(ratio: Double) {
    nativeEngineOrNull()?.setCustomAspectRatio(ratio)
  }

  // ==================== State Management ====================

  /**
   * Current video file name being played.
   */
  private var fileName by mutableStateOf("")

  /**
   * Unique identifier for the current media, used for saving/loading playback state.
   * For network streams, this includes a hash of the URI to ensure uniqueness.
   */
  private var mediaIdentifier = ""
  private var legacyMediaIdentifier: String? = null

  /**
   * Identifier of the video whose playback state is currently being persisted.
   *
   * This is intentionally decoupled from [mediaIdentifier]: when switching playlist
   * items, [mediaIdentifier] is updated to the *next* video before MPV has finished
   * transitioning, but the still-loaded (previous) video is the one whose position
   * must be saved. If a save fires in that window (e.g. onPause/onStop/onDestroy or a
   * scheduled save), writing under the live [mediaIdentifier] would stamp the next
   * video's record with the previous video's position — making "next" resume from
   * where the prior item left off. [activeSaveMediaIdentifier] is only re-pointed to
   * the incoming video inside [handleFileLoaded], so any save during the transition
   * lands on the correct (outgoing) record.
   */
  @Volatile
  private var activeSaveMediaIdentifier: String = ""

  private var pendingBackgroundPlaybackStart = false
  private var deferInitialMediaLoadUntilForeground = false
  @Volatile private var pendingInitialM3uExpansion = false
  private var pendingInitialMediaLoad: (() -> Unit)? = null
  // Startup may finish after onStop; prevent the first load from starting while
  // background playback is disabled.
  @Volatile private var stoppedBeforePlayerReady = false

  /**
   * Playlist of URIs for sequential playback
   */
  internal var playlist: List<Uri> = emptyList()

  /**
   * Database metadata for playlist items, if the current playlist was loaded from Room.
   */
  private var playlistItems: List<PlaylistItemEntity> = emptyList()

  /**
   * Original network metadata for intent-backed WebDAV/SMB/FTP playlists.
   */
  private var networkPlaylistPaths: List<String> = emptyList()
  private var networkPlaylistTitles: List<String> = emptyList()
  private var networkPlaylistArtworkUrls: List<String> = emptyList()
  private var networkPlaylistHeaders: List<Map<String, String>> = emptyList()
  private var networkPlaylistConnectionId: Long = -1L

  /**
   * Playlist metadata for the current Room-backed playlist.
   */
  private var playlistEntity: PlaylistEntity? = null

  /**
   * Current index in the playlist
   */
  internal var playlistIndex: Int = 0

  private data class SavedPlaylistSelection(
    val index: Int,
    val stableId: String?,
    val originalUri: String?,
  )

  private data class PendingMediaLoadRecovery(
    val item: PlaybackItem,
    val generation: Long,
    val attempt: Int,
    val requestGeneration: Long,
    val legacyMediaIdentifier: String? = null,
    val ytdlFormat: String? = null,
    val streamVideoHint: Boolean = false,
    val positionRestoreOverride: PlaybackPositionRestoreOverride? = null,
    val autoResumeRequested: Boolean = false,
  )

  private var pendingSavedPlaylistSelection: SavedPlaylistSelection? = null
  private var acceptedPreparedPlaybackLaunch: PreparedPlaybackLaunch? = null
  private var restoredAudioPlaybackSnapshot: AudioPlaybackResumeSnapshot? = null
  private var audioPlaybackSessionAttachableAtLaunch = false
  private var localArtworkResolutionJob: Job? = null

  /**
   * Extracts embedded artwork for local queue items that have none yet and publishes it back to
   * the session, so the now-playing screen, notification and media control all show the cover.
   */
  private fun resolveLocalQueueArtwork() {
    if (!ownsPlaybackSession()) return
    val pending =
      PlaybackSession.queue.value.items.filter { item ->
        item.artworkUri.isNullOrBlank() &&
          (LocalEmbeddedArtwork.isLocalSource(item.originalUri) || LocalEmbeddedArtwork.isLocalSource(item.playableUri))
      }
    if (pending.isEmpty()) return
    localArtworkResolutionJob?.cancel()
    localArtworkResolutionJob =
      lifecycleScope.launch {
        val resolved =
          withContext(Dispatchers.IO) {
            pending.mapNotNull { item ->
              val source =
                item.originalUri.takeIf { LocalEmbeddedArtwork.isLocalSource(it) }
                  ?: item.playableUri.takeIf { LocalEmbeddedArtwork.isLocalSource(it) }
                  ?: return@mapNotNull null
              val artwork =
                LocalEmbeddedArtwork.resolveArtworkUri(applicationContext, source)
                  ?: return@mapNotNull null
              item.stableId to artwork
            }
          }
        resolved.forEach { (stableId, artworkUri) ->
          PlaybackSession.updateItemArtwork(stableId, artworkUri)
        }
      }
  }

  /**
   * Playlist ID for tracking play history (optional, only for custom playlists)
   */
  private var playlistId: Int? = null

  /**
   * Tracks the starting offset of the loaded playlist window in the full playlist.
   * Used for windowed loading to prevent ANR with large playlists.
   */
  private var playlistWindowOffset: Int = 0

  /**
   * Total count of items in the full playlist (when using windowed loading).
   * -1 means unknown or not using windowed loading.
   */
  var playlistTotalCount: Int = -1
    private set

  /**
   * Indicates whether the current playlist is an M3U playlist sourced from database.
   * Used to skip thumbnail/metadata extraction for network streams.
   */
  private var isM3uPlaylist: Boolean = false

  /**
   * Helper for managing Picture-in-Picture mode.
   */
  private lateinit var pipHelper: MPVPipHelper
  private lateinit var castPlaybackController: CastPlaybackController

  private var isReady = false // Single flag: true when video loaded and ready
  private var startupControlsOrientationListener: View.OnLayoutChangeListener? = null
  private var startupControlsOrientationFallback: Runnable? = null
  private var startupControlsTargetLandscape: Boolean? = null
  private var isUserFinishing = false
  private var audioMinimizePresentationCompleted = false
  private var isBackgroundPlaybackSessionActive = false
  private var reusingPlaybackSessionOnLaunch = false
  private var playbackOwnerToken = 0L
  private var startedBackgroundForPip = false
  private var wasInPipMode = false
  private var isAmbientPipMode by mutableStateOf(false)
  private var isVideoAmbientPresentationActive = false
  private var handledPipDismissal = false
  private var pendingPipExitResolution = false
  private var pendingBackgroundTransition = false
  private var pendingBackNavigationBackgroundTransition = false
  // Back/minimize took the Mini Player branch: the service keeps the session even when the
  // background-playback preference is off. Cleared when the handoff fails or the service ends.
  private var miniPlayerHandoffRequested = false
  private var noisyReceiverRegistered = false
  private var lastVid = -1 // Track video track for background playback optimization
  private var lastVidMediaId: String? = null
  private var isInBackgroundPlayback = false // Track if we are currently in background playback mode
  private var screenStateReceiverRegistered = false
  private var mpvInitialized = false // Track MPV initialization state
  private var pendingForegroundResumePositionSeconds: Double? = null
  private var pendingNativeForegroundPlayIntent: Boolean? = null
  private var viewModelHostAttached = false
  private var torrentPickerHandoff = false
  private var savePlaybackStateJob: Job? = null // Track ongoing debounced save job
  private var immediatePlaybackStateSaveJob: Job? = null
  private var wasPlayingBeforePause = false // Track if video was playing before pause
  private var wasStoppedInBackground = false // Track foreground return after an actual stop
  private var resumeAfterUnlockJob: Job? = null
  private var jellyfinSessionReporter: JellyfinSessionReporter? = null
  private var lastJellyfinPositionMs: Long = 0L
  private var jellyfinProgressJob: Job? = null
  private val screenUnlockPlaybackController = ScreenUnlockPlaybackController()
  private var backgroundServiceSyncJob: Job? = null
  private var backgroundHandoffJob: Job? = null
  private var deferredFontSyncJob: Job? = null
  private var deferredMpvAssetSyncJob: Job? = null
  private val deferredUserMpvAssetRefreshStarted = AtomicBoolean(false)
  private var systemBarsAutoHideJob: Job? = null
  private var videoParamRefreshJob: Job? = null
  private var intentSubtitleJob: Job? = null
  private var mediaLoadJob: Job? = null
  private var playbackLoadRetryJob: Job? = null
  private var playbackLoadWatchdogJob: Job? = null
  @Volatile private var pendingMediaLoadRecovery: PendingMediaLoadRecovery? = null
  @Volatile private var mediaRequestGeneration = 0L
  private data class UserAspectChangeIntentToken(
    val playbackGeneration: Long,
    val mediaRequestGeneration: Long,
  )
  @Volatile private var userAspectChangeIntentToken =
    UserAspectChangeIntentToken(Long.MIN_VALUE, Long.MIN_VALUE)
  @Volatile private var visibleMediaPlaybackGeneration = Long.MIN_VALUE
  @Volatile private var visibleMediaRequestGeneration = Long.MIN_VALUE
  @Volatile private var userAspectChangeGeneration = 0L
  private val mpvAspectLoadRequestGeneration = java.util.concurrent.ConcurrentHashMap<Long, Long>()
  private var eofAdvanceJob: Job? = null

  @Volatile private var isAdvancingAtEof = false
  @Volatile private var nativeEofHandled = false
  /** Native and MPV use different audio-track identifiers across an engine handoff. */
  @Volatile private var forceMpvAudioTrackAutoOnNextLoad = false
  @Volatile private var lastRequestedNativeAudioSelection: AudioTrackFingerprint? = null
  @Volatile private var pendingMpvAudioSelection: AudioTrackFingerprint? = null
  @Volatile private var pendingSharedTrackMediaId = ""
  @Volatile private var pendingSharedTrackGeneration = -1L
  @Volatile private var pendingSharedAudioSelection: String? = null
  @Volatile private var pendingSharedSubtitleSelection: String? = null
  @Volatile private var pendingSharedSecondarySubtitleSelection: String? = null

  @Volatile private var playWhenFileLoaded = false
  private var pendingVideoParamRefreshRequiresShaderReload = false
  private var lastBackgroundThumbnailKey: String? = null
  private var lastBackgroundThumbnail: Bitmap? = null
  private val backgroundArtworkRequestGuard = BackgroundArtworkRequestGuard()
  private var currentPlayableUri: String? = null // Store current URI for notification re-entry
  private var activeTorrentSourceUri: String? = null
  private val playbackRenderDispatcher = Dispatchers.Main
  private val mediaLoadDispatcher = Dispatchers.Default.limitedParallelism(1)

  // ==================== Background Playback ====================

  /**
   * Reference to the background playback service.
   */
  private var mediaPlaybackService: MediaPlaybackService? = null

  /**
   * Tracks whether we're currently bound to the background playback service.
   */
  private var serviceBound = false

  // ==================== MediaSession ====================

  /**
   * MediaSession for integration with system media controls, Android Auto, and Wear OS.
   */
  private lateinit var mediaSession: MediaSession

  /**
   * Tracks whether MediaSession has been successfully initialized.
   */
  private var mediaSessionInitialized = false

  /**
   * Builder for MediaSession playback states.
   */
  private lateinit var playbackStateBuilder: PlaybackState.Builder

  // ==================== Audio Focus ====================

  /**
   * Audio focus request for API 26+.
   */
  private var audioFocusRequest: AudioFocusRequest? = null

  private var audioFocusRequestActive = false
  // Set once requestAudioFocus() has handed [audioFocusRequest] to AudioManager; from then on its
  // listener sits in AudioManager's map until abandonAudioFocusRequest(), whatever focus we hold.
  private var audioFocusRequestSubmitted = false
  private var holdsAudioFocus = false
  private var resumeOnAudioFocusGain = false
  private var playbackDelayedForAudioFocus = false
  private var volumeBeforeAudioFocusDuck: Double? = null
  private var volumeBeforeAudioFocusDuckEngine: PlaybackEngineMode? = null

  // ==================== Broadcast Receivers ====================

  /**
   * Receiver for handling noisy audio events.
   */
  private val noisyReceiver =
    object : BroadcastReceiver() {
      override fun onReceive(
        context: Context?,
        intent: Intent?,
      ) {
        if (!ownsPlaybackSession()) return
        if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
          pauseActiveEngine()
          window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
      }
    }

  private val screenStateReceiver =
    object : BroadcastReceiver() {
      override fun onReceive(
        context: Context?,
        intent: Intent?,
      ) {
        if (!ownsPlaybackSession()) return
        when (intent?.action) {
          Intent.ACTION_SCREEN_OFF -> {
            playerStoppedAtElapsedRealtime = android.os.SystemClock.elapsedRealtime()
            screenUnlockPlaybackController.onScreenTurnedOff(
              autoplayAfterScreenUnlockEnabled = playerPreferences.autoplayAfterScreenUnlock.get(),
              wasPlayingBeforePause = wasPlayingBeforePause,
              isCurrentlyPaused = activeEnginePausedState(),
              backgroundPlaybackActive = isBackgroundPlaybackEnabled(),
              isUserFinishing = isUserFinishing,
              isFinishing = isFinishing,
              isAudioMedia = viewModel.isAudioOnly.value || isCurrentMediaKnownAudio() || isKnownAudioLaunch(intent),
            )
          }
          Intent.ACTION_USER_PRESENT -> {
            restoreForegroundVideoAndAmbientIfUnlocked()
            resumePlaybackAfterScreenUnlockIfNeeded()
            dispatchPendingInitialMediaLoadIfReady()
          }
          Intent.ACTION_SCREEN_ON -> {
            restoreForegroundVideoAndAmbientIfUnlocked()
            resumePlaybackAfterScreenUnlockIfNeeded()
            dispatchPendingInitialMediaLoadIfReady()
          }
        }
      }
    }

  /**
   * Listener for audio focus changes.
   */
  // The handler captures this Activity; AudioManager only ever sees the weak wrapper below.
  private val audioFocusChangeHandler =
    AudioFocusChangeHandler { focusChange ->
      PlaybackActivityOwner.runIfOwner(playbackOwnerToken, Unit) {
        when (focusChange) {
          AudioManager.AUDIOFOCUS_LOSS -> {
            audioFocusRequestActive = false
            holdsAudioFocus = false
            resumeOnAudioFocusGain = false
            playbackDelayedForAudioFocus = false
            restoreDuckedAudioVolume()
            // Ignore the loss caused by handing off playback to the detached
            // MediaPlaybackService so minimizing into the Mini Player does not pause.
            val handoff = isFinishing || isDestroyed || MediaPlaybackService.isActivityHandoffInProgress()
            if (!handoff) {
              // Keep focus-callback semantics without pausing an inactive MPV core during Native playback.
              setActiveEnginePlaying(false)
            }
          }

          AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
            holdsAudioFocus = false
            val handoff = isFinishing || isDestroyed || MediaPlaybackService.isActivityHandoffInProgress()
            if (!handoff) {
              val wasPlaying =
                activeEnginePausedState()?.let { paused -> !paused }
                  ?: (!isNativeEngineActive() && PlaybackSession.getPropertyBoolean("pause") == false)
              // Android can dispatch the same transient loss more than once during a call. Once a
              // playing session has requested resume, a later callback must not overwrite it merely
              // because the first callback already paused the active renderer.
              resumeOnAudioFocusGain = resumeOnAudioFocusGain || wasPlaying
              setActiveEnginePlaying(false)
            }
          }

          AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
            if (volumeBeforeAudioFocusDuck == null) {
              val engine = activeEngineMode
              val volume =
                if (isNativeEngineActive()) nativeEngineOrNull()?.currentPlayer?.volume?.toDouble()
                else PlaybackSession.getPropertyDouble("volume")
              volume?.let {
                volumeBeforeAudioFocusDuck = it
                volumeBeforeAudioFocusDuckEngine = engine
                setPlaybackVolumeForEngine(engine, it * 0.5)
              }
            }
          }

          AudioManager.AUDIOFOCUS_GAIN -> {
            if (audioFocusRequestActive) {
              audioFocusRequestActive = true
              holdsAudioFocus = true
              restoreDuckedAudioVolume()
              val shouldResume = resumeOnAudioFocusGain || playbackDelayedForAudioFocus
              resumeOnAudioFocusGain = false
              playbackDelayedForAudioFocus = false
              if (shouldResume) setActiveEnginePlaying(true)
            }
          }

          AudioManager.AUDIOFOCUS_REQUEST_FAILED -> {
            Log.d(TAG, "Audio focus request failed")
          }
        }
      }
    }
  private val audioFocusChangeListener = WeakAudioFocusListener(audioFocusChangeHandler)

  private data class ExternalM3uPreflight(
    val generation: Long,
    val sourceKey: String,
    val result: M3UParseResult,
  )

  private var preflightM3uParse: ExternalM3uPreflight? = null
  private var m3uPreflightJob: Job? = null
  private var m3uPreflightGeneration = 0L
  private var playerInitializationStarted = false
  private var playerInitializationComplete = false
  private var startupPhaseTiming: StartupTiming? = null
  private data class PendingMpvAssetPreferenceUpdates(
    var mpvConf: String? = null,
    var inputConf: String? = null,
    var bundledAssetsVersion: Long? = null,
    var userAssetSelection: String? = null,
    var userAssetDirectoryUri: String? = null,
    var startDeferredUserMpvAssetRefresh: Boolean = false,
  )

  private val mpvAssetPreparationGeneration = AtomicLong(0L)
  private val mpvScriptAssetGeneration = AtomicLong(0L)
  private val mpvScriptAssetLoadMutex = Mutex()
  private val subtitleFontAssetGeneration = AtomicLong(0L)
  private var mpvAssetPreparationJob: Job? = null
  private var mpvCorePreparationJob: Deferred<String?>? = null

  private fun updatePendingStartMinimized(sourceIntent: Intent?) {
    val explicitStartMinimized = sourceIntent?.getBooleanExtra(EXTRA_START_MINIMIZED, false) == true
    val openingFromUi =
      sourceIntent?.action == MediaPlaybackService.ACTION_OPEN_PLAYER ||
        sourceIntent?.getStringExtra("launch_source") == "notification" ||
        sourceIntent?.getStringExtra("launch_source") == "mini_player"
    pendingStartMinimizedAudio =
      explicitStartMinimized && !openingFromUi && sourceIntent != null && isKnownAudioLaunch(sourceIntent)
  }

  private fun maybeCompleteStartMinimizedAudio() {
    if (!pendingStartMinimizedAudio || isFinishing || isDestroyed) return
    pendingStartMinimizedAudio = false
    minimizedVisibilityRecoveryJob?.cancel()
    minimizedVisibilityRecoveryJob = null
    startedMinimizedAudio = true
    audioMinimizePresentationCompleted = true
    when (startBackgroundPlayback(allowUserPrompt = false)) {
      BackgroundPlaybackStartResult.Started -> {
        miniPlayerHandoffRequested = true
        pendingBackNavigationBackgroundTransition = true
        completePendingBackgroundHandoff()
      }
      else -> {
        audioMinimizePresentationCompleted = false
        applyStartMinimizedWindowVisibility(false)
      }
    }
  }

  private fun hideSurfacesForMinimizedAudioLaunch() {
    binding.root.background = null
    binding.player.visibility = View.GONE
    binding.media3Player.videoSurfaceView?.visibility = View.GONE
    binding.media3Player.visibility = View.GONE
    binding.ambientBackground.visibility = View.GONE
    binding.controls.visibility = View.GONE
  }

  private fun applyStartMinimizedWindowVisibility(hidden: Boolean) {
    if (hidden) {
      window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
      window.setDimAmount(0f)
      window.decorView.alpha = 0f
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        runCatching { setTranslucent(true) }
      }
      if (playerInitializationStarted) {
        hideSurfacesForMinimizedAudioLaunch()
      }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
      } else {
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
      }
    } else {
      minimizedVisibilityRecoveryJob?.cancel()
      minimizedVisibilityRecoveryJob = null
      startedMinimizedAudio = false
      window.decorView.alpha = 1f
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        runCatching { setTranslucent(false) }
      }
      if (playerInitializationStarted) {
        if (!audioRootBackgroundCleared && binding.root.background == null) {
          binding.root.setBackgroundColor(android.graphics.Color.BLACK)
        }
        binding.ambientBackground.visibility = View.VISIBLE
        binding.controls.visibility = View.VISIBLE
      }
    }
  }

  private fun scheduleStartMinimizedVisibilityRecovery() {
    minimizedVisibilityRecoveryJob?.cancel()
    minimizedVisibilityRecoveryJob =
      lifecycleScope.launch {
        kotlinx.coroutines.delay(5_000L)
        if (pendingStartMinimizedAudio && !isFinishing && !isDestroyed) {
          minimizedVisibilityRecoveryJob = null
          applyStartMinimizedWindowVisibility(false)
        }
      }
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    val startupTiming = StartupTiming("PlayerActivity")
    startupPhaseTiming = startupTiming
    enableEdgeToEdge()
    super.onCreate(savedInstanceState)
    startupTiming.mark("super_onCreate")
    updatePendingStartMinimized(intent)
    if (pendingStartMinimizedAudio) {
      applyStartMinimizedWindowVisibility(true)
      scheduleStartMinimizedVisibilityRecovery()
    } else if (intent?.getBooleanExtra("open_from_mini_player", false) != true) {
      applyStartMinimizedWindowVisibility(false)
    }
    activeNativeCloseActivity = WeakReference(this)
    startWatchStatsTicker()
    requestAudioOpenFromMini(intent)
    Log.i(
      "Mpv∞-BuildIdentity",
      BuildIdentityDiagnostic.startupLine(
        gitSha = BuildConfig.GIT_SHA,
        versionName = BuildConfig.VERSION_NAME,
        versionCode = BuildConfig.VERSION_CODE,
        deviceBrand = Build.BRAND,
        deviceModel = Build.MODEL,
        deviceProduct = Build.PRODUCT,
        deviceCodeName = Build.DEVICE,
        androidRelease = Build.VERSION.RELEASE,
        androidSdk = Build.VERSION.SDK_INT,
        buildFingerprint = Build.FINGERPRINT,
      ),
    )
    startupTiming.mark("early_hooks")
    restoreAudioPlaybackSessionIfNeeded()
    startupTiming.mark("restore_audio_session")
    pendingWidgetMediaAction =
      intent?.getStringExtra(MusicPlayerWidgetProvider.EXTRA_WIDGET_MEDIA_ACTION)
    if (redirectUnselectedTorrentToPicker(intent, finishCurrent = true)) return
    if (!acceptPreparedPlaybackLaunch(intent)) {
      finish()
      return
    }
    playbackOwnerToken = PlaybackActivityOwner.claim()
    MediaPlaybackService.setNativeRendererOwnership(false)
    pendingSavedPlaylistSelection = savedInstanceState?.toSavedPlaylistSelection()
    if (savedInstanceState?.containsKey(STATE_INTERPOLATION_POSITION) == true) {
      pendingInterpolationRestore = PlaybackPositionRestoreOverride(
        positionSeconds = savedInstanceState.getDouble(STATE_INTERPOLATION_POSITION).coerceAtLeast(0.0),
        paused = savedInstanceState.getBoolean(STATE_INTERPOLATION_PAUSED),
      )
      val restartMediaId = savedInstanceState.getString(STATE_INTERPOLATION_MEDIA_ID)
      if (!restartMediaId.isNullOrBlank() &&
        savedInstanceState.getString(STATE_INTERPOLATION_ENGINE) == PlaybackEngineMode.NATIVE.name
      ) {
        pendingInterpolationEngine = restartMediaId to PlaybackEngineMode.NATIVE
        manualEngineOverride = pendingInterpolationEngine
      }
    }
    if (!beginMediaRequest()) {
      finish()
      return
    }
    startupTiming.mark("accept_launch_and_begin_request")
    // Read from the actual launch intent now that it's safe to (see isSecureFolderLaunch kdoc).
    isSecureFolderLaunch = intent.getStringExtra("launch_source") == "secure_folder"
    if (shouldAttemptExternalM3uPreflight()) {
      val launchIntent = intent
      val preflightGeneration = ++m3uPreflightGeneration
      m3uPreflightJob = lifecycleScope.launch {
        preflightExternalM3u(launchIntent, preflightGeneration)
      }
    }
    startupTiming.mark("m3u_preflight_schedule")
    // M3U classification is shared with the load path, but must not keep player
    // surface/engine initialization behind a remote provider or SAF read.
    continuePlayerInitialization()
    startupTiming.mark("onCreate_end")
    startupPhaseTiming = null
  }

  private fun shouldAttemptExternalM3uPreflight(sourceIntent: Intent = intent): Boolean {
    if (!playerPreferences.openRadioM3uInMusic.get()) return false
    if (sourceIntent.getStringExtra("launch_source") == "music_m3u_playlist" ||
      sourceIntent.getBooleanExtra("radio_music_preclassified", false)) return false
    if (sourceIntent.action == MediaPlaybackService.ACTION_OPEN_PLAYER) return false
    if (sourceIntent.getBooleanExtra(EXTRA_PREPARED_PLAYBACK_QUEUE, false)) return false
    if (sourceIntent.getIntExtra("playlist_id", -1) != -1) return false
    val playlistCount =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        sourceIntent.getParcelableArrayListExtra("playlist", Uri::class.java)?.size ?: 0
      } else {
        @Suppress("DEPRECATION")
        sourceIntent.getParcelableArrayListExtra<Uri>("playlist")?.size ?: 0
      }
    if (playlistCount > 0) return false
    val playableUri = getPlayableUri(sourceIntent) ?: return false
    return isExternalM3uPreflightCandidate(playableUri)
  }

  private fun isExternalM3uPreflightCandidate(playableUri: String): Boolean =
    playableUri.startsWith("http://", ignoreCase = true) || playableUri.startsWith("https://", ignoreCase = true) ||
      playableUri.startsWith("content://", ignoreCase = true) || playableUri.startsWith("file://", ignoreCase = true) ||
      Uri.parse(playableUri).scheme.isNullOrBlank()

  private suspend fun resolveExternalM3uFileName(
    sourceIntent: Intent,
    playableUri: String,
    fallback: String = "",
  ): String {
    val uri = runCatching { Uri.parse(playableUri) }.getOrNull()
    val providerName =
      uri?.takeIf { it.scheme.equals("content", ignoreCase = true) }?.let { contentUri ->
        BoundedProviderIo.query(
          timeoutMs = M3UParser.PROVIDER_QUERY_TIMEOUT_MS,
          fallback = null,
        ) { getDisplayNameFromUri(contentUri.normalizeScheme()) }
      }
    return providerName?.takeIf { it.isNotBlank() }
      ?: fallback.takeIf { it.isNotBlank() }
      ?: sourceIntent.getStringExtra("filename")?.takeIf { it.isNotBlank() }
      ?: uri?.let(::extractFileNameFromUri).orEmpty()
  }

  private suspend fun shouldExpandExternalM3u(
    sourceIntent: Intent,
    playableUri: String,
    fileName: String,
  ): Boolean {
    if (!playerPreferences.openRadioM3uInMusic.get()) return false
    if (sourceIntent.getStringExtra("launch_source") == "music_m3u_playlist" ||
      sourceIntent.getBooleanExtra("radio_music_preclassified", false)) return false
    if (sourceIntent.action == MediaPlaybackService.ACTION_OPEN_PLAYER) return false
    if (sourceIntent.getBooleanExtra(EXTRA_PREPARED_PLAYBACK_QUEUE, false)) return false
    if (sourceIntent.getIntExtra("playlist_id", -1) != -1) return false
    val playlistCount =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        sourceIntent.getParcelableArrayListExtra("playlist", Uri::class.java)?.size ?: 0
      } else {
        @Suppress("DEPRECATION")
        sourceIntent.getParcelableArrayListExtra<Uri>("playlist")?.size ?: 0
      }
    if (playlistCount > 0) return false
    val originalUri = extractUriFromIntent(sourceIntent)?.toString()
    val mimeType = resolvePlaybackMimeType(sourceIntent.type, sourceIntent.getStringExtra("mime_type"))
    val policyAllowsExpansion = M3uPlaybackPolicy.shouldExpandInApp(
      playableUri = playableUri,
      originalUri = originalUri,
      fileName = fileName,
      mimeType = mimeType,
      hasExistingPlaylist = false,
      hasPlaylistId = false,
    )
    val hasSupportedScheme = listOf("http://", "https://", "content://", "file://")
      .any { playableUri.startsWith(it, ignoreCase = true) }
    val isLocalFile =
      !hasSupportedScheme && Uri.parse(playableUri).scheme.isNullOrBlank() &&
        withContext(Dispatchers.IO) { File(playableUri).isFile }
    return policyAllowsExpansion && (hasSupportedScheme || isLocalFile)
  }

  private suspend fun preflightExternalM3u(sourceIntent: Intent, generation: Long) {
    val playableUri = getPlayableUri(sourceIntent) ?: return
    var classificationAttempted = false
    val parsed = try {
      withTimeoutOrNull(M3U_PREFLIGHT_TIMEOUT_MS) {
        val resolvedFileName = resolveExternalM3uFileName(sourceIntent, playableUri)
        if (!shouldExpandExternalM3u(sourceIntent, playableUri, resolvedFileName)) return@withTimeoutOrNull null
        classificationAttempted = true
        parseM3uSource(playableUri, sourceIntent)
      }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (error: Exception) {
      Log.w(TAG, "M3U preflight unavailable; retaining the existing player route", error)
      M3UParseResult.Error(error.message ?: "M3U preflight failed", error)
    }
    if (!classificationAttempted) return
    val result = parsed ?: M3UParseResult.Error("M3U preflight timed out")
    if (generation != m3uPreflightGeneration) return
    preflightM3uParse = ExternalM3uPreflight(generation, M3UParser.sourceCacheKey(playableUri), result)
    if (result is M3UParseResult.Success && result.items.isNotEmpty() &&
      M3URoutingPolicy.route(result) == M3URoute.MUSIC &&
      !M3UParser.shouldPlayHlsDirectly(result)
    ) {
      sourceIntent.putExtra("radio_music_preclassified", true)
      sourceIntent.putExtra("is_audio", true)
      sourceIntent.putExtra("media_library_audio", true)
      sourceIntent.putExtra("radio_stream", true)
      sourceIntent.putExtra("mime_type", "audio/x-mpegurl")
    }
  }

  private fun continuePlayerInitialization() {
    if (playerInitializationStarted || playerInitializationComplete || isFinishing || isDestroyed || !ownsPlaybackSession()) return
    playerInitializationStarted = true
    val root = binding.root
    startupPhaseTiming?.mark("layout_inflate")
    applyInitialVideoOrientation(intent)
    startupPhaseTiming?.mark("initial_orientation")
    if (pendingStartMinimizedAudio) {
      hideSurfacesForMinimizedAudioLaunch()
    }
    setContentView(root)
    startupPhaseTiming?.mark("set_content_view")
    val snapshotSurfaceView = binding.media3Player.videoSurfaceView as? android.view.SurfaceView
    if (snapshotSurfaceView != null) {
      // WeakReference so the static holder can never pin a destroyed PlayerActivity (LeakCanary: the
      // lambda captured `this` activity through the binding).
      val surfaceRef = java.lang.ref.WeakReference(snapshotSurfaceView)
      app.infinity.mpvz.ui.player.screenshot.ScreenshotSaver.nativeSurfaceProvider = { surfaceRef.get() }
    }
    binding.media3Player.subtitleView?.let { subtitleView ->
      val subtitleRef = java.lang.ref.WeakReference<View>(subtitleView)
      app.infinity.mpvz.ui.player.screenshot.ScreenshotSaver.nativeSubtitleViewProvider = { subtitleRef.get() }
    }
    val libassOverlayRef = java.lang.ref.WeakReference<android.view.TextureView>(binding.media3SubtitleOverlay)
    app.infinity.mpvz.ui.player.screenshot.ScreenshotSaver.nativeLibassOverlayProvider = { libassOverlayRef.get() }
    startupPhaseTiming?.mark("screenshot_providers")
    startMpvAssetPreparation()
    startupPhaseTiming?.mark("mpv_asset_prep_schedule")
    // Native Media3 stays lazy: MPV owns ordinary video launches, and both forced configure
    // paths build and attach the engine immediately before Native playback starts.
    releaseDetachedBackgroundPlaybackBeforeFreshLaunch()
    startupPhaseTiming?.mark("release_detached_background")
    startMpvCorePreparation()
    lifecycleScope.launch {
      repeatOnLifecycle(Lifecycle.State.STARTED) {
        combine(
          subtitlesPreferences.textColor.changes(),
          subtitlesPreferences.backgroundColor.changes(),
          subtitlesPreferences.shadowColor.changes(),
          subtitlesPreferences.borderColor.changes(),
          subtitlesPreferences.borderSize.changes(),
        ) { _, _, _, _, _ -> Unit }
          .combine(subtitlesPreferences.fontSize.changes()) { _, _ -> Unit }
          .combine(subtitlesPreferences.borderStyle.changes()) { _, _ -> Unit }
          // The ASS override switch decides whether libass forces any of these fields at all.
          .combine(subtitlesPreferences.overrideAssSubs.changes()) { _, _ -> Unit }
          .collectLatest {
            // setStyle re-applies overrides to live ASS tracks natively (ass_process_force_style),
            // which is cheap enough to run per change; collectLatest still drops superseded
            // updates so a slider gesture doesn't queue a style update per frame.
            nativeEngineOrNull()?.setSubtitleStyle(
              textColor = subtitlesPreferences.textColor.get(),
              // BackColour means the shadow colour for outline styling and the box colour for box
              // styling; the mask only carries the one the active border style actually uses.
              backgroundColor = assBackColourOverride(subtitlesPreferences) ?: 0,
              borderColor = subtitlesPreferences.borderColor.get(),
              borderSize = subtitlesPreferences.borderSize.get(),
              fontSize = subtitlesPreferences.fontSize.get(),
              fontFamily = subtitlesPreferences.font.get(),
              bold = subtitlesPreferences.bold.get(),
              italic = subtitlesPreferences.italic.get(),
              fieldMask = subtitleStyleFieldMask(subtitlesPreferences),
            )
          }
      }
    }
    lifecycleScope.launch {
      repeatOnLifecycle(Lifecycle.State.STARTED) {
        combine(
          subtitlesPreferences.subScale.changes(),
          subtitlesPreferences.subPos.changes(),
        ) { scale, position -> scale to position }
          .collect { (scale, position) ->
            nativeEngineOrNull()?.setSubtitleScale(scale)
            nativeEngineOrNull()?.setSubtitlePosition(position)
          }
      }
    }
    lifecycleScope.launch {
      repeatOnLifecycle(Lifecycle.State.STARTED) {
        combine(
          subtitlesPreferences.font.changes(),
          subtitlesPreferences.bold.changes(),
          subtitlesPreferences.italic.changes(),
          // overrideAssSubs is not repeated here: the style collector above already re-applies the
          // whole style on it, and a second setStyle rebuilt the ASS tracks twice per toggle.
        ) { font, bold, italic -> font to (bold to italic) }
          .collect { (font, flags) ->
            nativeEngineOrNull()?.setSubtitleStyle(
              textColor = subtitlesPreferences.textColor.get(),
              backgroundColor = assBackColourOverride(subtitlesPreferences) ?: 0,
              borderColor = subtitlesPreferences.borderColor.get(),
              borderSize = subtitlesPreferences.borderSize.get(),
              fontSize = subtitlesPreferences.fontSize.get(),
              fontFamily = font,
              bold = flags.first,
              italic = flags.second,
              fieldMask = subtitleStyleFieldMask(subtitlesPreferences),
            )
          }
      }
    }
    lifecycleScope.launch {
      repeatOnLifecycle(Lifecycle.State.STARTED) {
        merge(
          decoderPreferences.playbackEngine.changes(),
          engineSelectionRequests,
        ).collect { engine ->
          val currentQueueItem = PlaybackSession.queue.value.currentItem
          val outgoingEngine = activeEngineMode
          val handoffRequestGeneration = mediaRequestGeneration
          val handoffMediaIdentifier = activeSaveMediaIdentifier.ifBlank { mediaIdentifier }
          val handoffPlayableUri = currentPlayableUri?.takeIf { it.isNotBlank() }
          val handoffQueueStableId = currentQueueItem?.stableId
          val handoffQueueOriginalUri = currentQueueItem?.originalUri
          val isCurrentHandoffIdentity = {
            isCurrentEngineHandoffRequest(
              handoffRequestGeneration,
              handoffMediaIdentifier,
              handoffPlayableUri,
              handoffQueueStableId,
              handoffQueueOriginalUri,
            )
          }
          val isCurrentHandoffRequest = { activeEngineMode == outgoingEngine && isCurrentHandoffIdentity() }
          val currentNativeVideoHint = currentQueueItem?.stableId == nativeVideoHintMediaId
          val effectiveEngine =
            when {
              // Music always plays on MPV, matching the load path. Without this, the preference
              // re-emitted on every start handed a playing song to Native Media3: Vulkan preflight
              // blocked Main for ~1 s, Media3 restarted the track, then MPV restarted it again.
              currentQueueItem?.isDefinitelyAudioOnly() == true ||
                currentQueueItem?.declaredMediaKind() == DeclaredPlaybackMediaKind.AUDIO ->
                PlaybackEngineMode.MPV
              engine == PlaybackEngineMode.AUTO && currentQueueItem?.requiresTorrentResolution() == true ->
                PlaybackEngineMode.MPV
              currentQueueItem != null -> resolvePlaybackEngineMode(engine, currentQueueItem, videoHint = currentNativeVideoHint)
              engine == PlaybackEngineMode.AUTO -> PlaybackEngineMode.MPV
              else -> engine
            }
          // AUTO is a preference, not a renderer. Resolve it before comparing with the active
          // renderer; otherwise selecting AUTO while MPV is already active unnecessarily enters
          // the handoff path and can stop an active torrent proxy.
          if (effectiveEngine == activeEngineMode) {
            pendingResetOverride = null
            return@collect
          }
          // Finish the one authorized reconfiguration before an unrelated engine handoff.
          if (!isCurrentHandoffRequest()) return@collect
          mpvInterpolationRestartJob?.join()
          if (!isCurrentHandoffRequest()) return@collect
          nativeInterpolationRestartJob?.join()
          if (!isCurrentHandoffRequest()) return@collect
          engineHandoffJob?.cancel()
          val pendingNativeRestart = pendingNativeInterpolationFallbackState?.takeIf { state ->
            outgoingEngine == PlaybackEngineMode.NATIVE &&
              NativeInterpolationRestartPolicy.stillOwns(
                state = state,
                currentStableMediaId = activeSaveMediaIdentifier.ifBlank { mediaIdentifier },
                currentMediaUri = nativeEngineOrNull()?.currentPlayer?.currentMediaItem
                  ?.localConfiguration?.uri?.toString(),
                currentMediaRequestGeneration = mediaRequestGeneration,
                nativeActive = true,
                ownsPlaybackSession = ownsPlaybackSession(),
              )
          }
          val outgoingPositionMs = (
            pendingNativeRestart?.positionMs ?: if (outgoingEngine == PlaybackEngineMode.NATIVE) {
              (nativeEngineOrNull()?.positionForPersistenceMs() ?: 0L)
            } else {
              ((PlaybackSession.getPropertyDouble("time-pos") ?: 0.0) * 1000.0).toLong()
            }
          ).coerceAtLeast(0L)
          val outgoingPlaying =
            pendingNativeRestart?.playWhenReady ?: if (outgoingEngine == PlaybackEngineMode.NATIVE) {
              nativeEngineOrNull()?.currentPlayer?.playWhenReady == true
            } else {
              PlaybackSession.getPropertyBoolean("pause") == false
            }
          if (outgoingEngine == PlaybackEngineMode.NATIVE) pendingNativeInterpolationFallbackState = null

          // Freeze the outgoing renderer before changing surfaces. This prevents both engines from
          // decoding the same item during the handoff and makes the captured state authoritative.
          if (!isCurrentHandoffRequest()) return@collect
          if (outgoingEngine == PlaybackEngineMode.NATIVE) {
            nativeEngineOrNull()?.setPlaying(false)
          } else if (mpvInitialized) {
            val pauseRequested = PlaybackSession.setPauseForEngineHandoff(true)
            var pauseConfirmed = false
            if (pauseRequested) {
              for (attempt in 0 until 20) {
                if (PlaybackSession.getPropertyBoolean("pause") == true) {
                  pauseConfirmed = true
                  break
                }
                delay(25L)
                if (!isCurrentHandoffRequest()) return@collect
              }
            }
            if (!pauseConfirmed) {
              PlaybackSession.setPauseForEngineHandoff(!outgoingPlaying)
              Log.e(TAG, "Engine handoff aborted because MPV pause was not acknowledged")
              return@collect
            }
            Log.i(TAG, "MPV pause acknowledged before engine handoff")
          }

          // Commit the outgoing renderer's complete state before changing ownership. Both
          // engines restore the same stable media record, not the frozen MPV properties.
          if (!isCurrentHandoffRequest()) return@collect
          saveVideoPlaybackState(fileName, immediate = true)?.join()
          if (!isCurrentHandoffRequest()) return@collect
          val handoffState = withContext(Dispatchers.IO) {
            playbackStateRepository.getVideoDataByTitle(handoffMediaIdentifier)
          }
          if (!isCurrentHandoffRequest()) return@collect
          val useNative = effectiveEngine == PlaybackEngineMode.NATIVE
          val currentUri = handoffPlayableUri
          val sessionReady = PlaybackSession.state.value.phase == PlaybackPhase.READY ||
            PlaybackSession.state.value.phase == PlaybackPhase.BACKGROUND
          if (currentUri != null && (isReady || sessionReady || outgoingEngine == PlaybackEngineMode.NATIVE)) {
            if (useNative) {
              try {
                // Keep MPV visible while Media3 opens the network source. Hiding the outgoing
                // surface before Media3 renders a frame produces the black/stuck handoff seen on
                // HDR WebDAV playback.
                setNativeVideoSurfaceVisible(false)
                if (outgoingEngine == PlaybackEngineMode.MPV) {
                  PlaybackSession.setPropertyBoolean("mute", true)
                }
                val queuedItem = currentQueueItem
                val currentItem =
                  queuedItem?.takeUnless { it.requiresTorrentResolution() }
                    ?: queuedItem?.copy(playableUri = currentUri)
                val nativeUri =
                  currentItem?.let {
                    PlaybackSession.resolvePlayableUriForNative(
                      it,
                      retainPreviousStream = outgoingEngine == PlaybackEngineMode.MPV,
                    )
                  }?.toUri()
                    ?: Uri.parse(currentUri)
                // Select Native immediately. The first-frame job only confirms readiness; it must
                // not leave controls and engine state on MPV while Media3 is opening the source.
                activeEngineMode = PlaybackEngineMode.NATIVE
                pendingResetOverride = null
                viewModel.setNativeEngineActive(true)
                viewModel.clearNativeExternalSubtitles()
                configureNativeEngineIfNeeded(force = true)
                prepareNativeVideoSurfaceForHandoff()
                nativeEngine.clearPreviousSubtitleTracks()
                nativeEngine.setHorizontalFlip(viewModel.transformState.value.isMirrored)
                nativeEngine.setVerticalFlip(viewModel.transformState.value.isVerticalFlipped)
                nativeEngine.play(
                  nativeUri,
                  outgoingPositionMs,
                  outgoingPlaying,
                  headers = currentItem?.headers.orEmpty(),
                  mimeType = currentItem?.mimeType,
                  sourceUri = currentItem?.originalUri?.toUri(),
                  mediaId = currentItem?.stableId ?: handoffMediaIdentifier,
                )
                applyNativePlaybackState(handoffState, handoffRequestGeneration)
              } catch (cancelled: CancellationException) {
                throw cancelled
              } catch (error: Exception) {
                Log.e(TAG, "Failed to start Native playback during engine handoff; restoring MPV", error)
                captureActiveJellyfinPosition()
                nativeEngineForCleanup()?.stop()
                restoreMpvAfterFailedNativeHandoff(outgoingPositionMs, outgoingPlaying)
                return@collect
              }
              engineHandoffJob = lifecycleScope.launch {
                // Some Android 13 devices need longer than 15 seconds to decode a local
                // MediaStore/content URI before producing the first frame. Falling back while
                // tracks are still preparing clears the Native item; MPV then continues video
                // playback but the Native subtitle selection is lost. Keep the renderer and
                // subtitle pipeline unchanged and allow the slow Native start to finish.
                val rendered = withTimeoutOrNull(60_000L) {
                  nativeFirstFrame.first { it }
                  true
                } == true
                if (!PlaybackEngineHandoffPolicy.canRestoreMpvAfterNativeFailure(
                    currentRequestIdentity = isCurrentHandoffIdentity(),
                    nativeEngineOwnsRenderer = activeEngineMode == PlaybackEngineMode.NATIVE,
                  )
                ) {
                  return@launch
                }
                if (!rendered) {
                  captureActiveJellyfinPosition()
                  nativeEngineOrNull()?.stop()
                  if (PlaybackEngineHandoffPolicy.canRestoreMpvAfterNativeFailure(
                      currentRequestIdentity = isCurrentHandoffIdentity(),
                      nativeEngineOwnsRenderer = activeEngineMode == PlaybackEngineMode.NATIVE,
                    )
                  ) {
                    restoreMpvAfterFailedNativeHandoff(outgoingPositionMs, outgoingPlaying)
                  }
                  return@launch
                }
                setNativeVideoSurfaceVisible(true)
                PlaybackSession.releaseRetainedHandoffStream()
                binding.player.visibility = View.GONE
              }
            } else if (mpvInitialized) {
              if (!isCurrentHandoffIdentity()) return@collect
              val queueAtCommit = PlaybackSession.queue.value
              val queueItem = queueAtCommit.currentItem
              if (queueItem?.stableId != handoffQueueStableId ||
                queueItem?.originalUri != handoffQueueOriginalUri
              ) {
                Log.i(TAG, "Engine handoff aborted because the current queue item changed before commit")
                return@collect
              }
              val queueIndexAtCommit = queueAtCommit.currentIndex
              val queueItemAtIndex = queueAtCommit.items.getOrNull(queueIndexAtCommit)
              val expectedPlaylistUri = queueItem?.originalUri
                ?.let { Uri.parse(NetworkPlaybackUri.normalize(it)).normalizeScheme().toString() }
              val handoffIndex = PlaybackEngineHandoffPolicy.resolveQueueIndex(
                currentIndex = queueIndexAtCommit,
                expectedStableId = handoffQueueStableId,
                currentStableId = queueItemAtIndex?.stableId,
                expectedOriginalUri = handoffQueueOriginalUri,
                currentOriginalUri = queueItemAtIndex?.originalUri,
                expectedPlaylistUri = expectedPlaylistUri,
                currentPlaylistUri = playlist.getOrNull(queueIndexAtCommit)?.normalizeScheme()?.toString(),
              )
              captureActiveJellyfinPosition()
              if (outgoingEngine == PlaybackEngineMode.NATIVE) {
                reportJellyfinStop()
              }
              activeEngineMode = PlaybackEngineMode.MPV
              pendingResetOverride = null
              viewModel.setNativeEngineActive(false)
              forceMpvAudioTrackAutoOnNextLoad = outgoingEngine == PlaybackEngineMode.NATIVE
              // Remove the Native ambient frame/presentation before MPV owns the surface.
              viewModel.setAmbientLifecycleActive(false)
              setVideoAmbientPresentationActive(false)
              PlaybackSession.setPropertyBoolean("mute", false)
              // Media3 uses a SurfaceView/media overlay. Alpha alone does not remove its last
              // frame from composition, so hide that surface before MPV takes ownership.
              setNativeVideoSurfaceVisible(false)
              // Keep MPV's SurfaceView attached while the queue is reloaded. INVISIBLE causes
              // unbindSurface() to set vid=no; audio then continues while video waits for a
              // later surface reattachment.
              showMpvSurfaceUnlessMusic(alpha = 0f)
              nativeEngineOrNull()?.stop()
              // This is a renderer handoff, not a user-selected queue change. Avoid the normal
              // loader's outgoing-item stop/report path, which can race the new MPV load.
              queueItem?.torrentFileIndex?.let { intent.putExtra("torrent_file_index", it) }
              val isTorrentHandoff =
                activeTorrentSourceUri != null ||
                  queueItem?.torrentFileIndex != null ||
                  queueItem?.originalUri?.let { isTorrentSource(it, intent.type) } == true
              // A resolved torrent has a temporary playable URL and may also have a queue item.
              // Reloading that queue item here can run the normal outgoing-item cleanup and stop
              // the proxy before MPV reconnects. Always use the retained torrent source directly
              // while a torrent session is active.
              if (!isTorrentHandoff && handoffIndex != null) {
                loadPlaylistItemInternal(
                  index = handoffIndex,
                  saveCurrentPlaybackState = false,
                  positionRestoreOverride = PlaybackPositionRestoreOverride(
                    positionSeconds = outgoingPositionMs / 1000.0,
                    paused = !outgoingPlaying,
                  ),
                )
              } else {
                // Single-file/direct torrent sessions have no playlist entry. Reload from the
                // original torrent source so MPV does not reopen the closed native/local URL.
                val torrentSource = activeTorrentSourceUri
                  ?: intent.dataString
                  ?.takeIf { isTorrentSource(it, intent.type) }
                val handoffSource = torrentSource
                  ?: queueItem?.originalUri?.takeIf { it.isNotBlank() }
                  ?: currentUri
                val handoffPlayableSource =
                  if (isTorrentHandoff && currentUri != null && !isTorrentSource(currentUri, intent.type)) {
                    currentUri
                  } else {
                    handoffSource
                  }
                currentPlayableUri = handoffPlayableSource
                isReady = false
                viewModel.onVideoLoadStarted()
                startMediaLoad(
                  playableUri = handoffPlayableSource,
                  originalUri = handoffSource,
                  preserveTorrentSession = isTorrentHandoff,
                  positionRestoreOverride = PlaybackPositionRestoreOverride(
                    positionSeconds = outgoingPositionMs / 1000.0,
                    paused = !outgoingPlaying,
                  ),
                )
              }
              engineHandoffJob = lifecycleScope.launch {
                // READY can be reached while the MPV SurfaceView is still being recreated after
                // Native playback hid it. In that window MPV may keep audio running with vid=no;
                // wait for the renderer surface as well before exposing MPV as the active engine.
                val ready = withTimeoutOrNull(15_000L) {
                  PlaybackSession.state.first {
                    (it.phase == PlaybackPhase.READY || it.phase == PlaybackPhase.BACKGROUND) &&
                      it.surfaceAttached
                  }
                  true
                } == true
                if (ready && ownsPlaybackSession() && activeEngineMode == PlaybackEngineMode.MPV) {
                  // Native SurfaceView uses setZOrderMediaOverlay(true) for libass; alpha alone
                  // leaves its last frame composited on top of MPV. Hide the view fully so the
                  // media-overlay plane is removed and MPV video becomes visible.
                  setNativeVideoSurfaceVisible(false)
                  showMpvSurfaceUnlessMusic()
                  viewModel.setAmbientLifecycleActive(true)
                  viewModel.restartAmbientIfActive()
                } else if (!ready && ownsPlaybackSession() && activeEngineMode == PlaybackEngineMode.MPV) {
                  setNativeVideoSurfaceVisible(false)
                  showMpvSurfaceUnlessMusic()
                }
                // Apply the captured state once after MPV is ready. Repeated time-pos writes
                // during 4K/HDR handoff force repeated demuxer seeks and cause audible stalls.
                delay(250L)
                if (ownsPlaybackSession() && mpvInitialized && activeEngineMode == PlaybackEngineMode.MPV) {
                  // Native and MPV do not share audio-track IDs or the Android audio session.
                  // Reassert MPV's automatic audio track and unmute after the new file is ready;
                  // doing this only before load is insufficient because file-loaded can recreate
                  // the audio output and restore the old session state on some devices.
                  PlaybackSession.setPropertyString("aid", "auto")
                  PlaybackSession.setPropertyBoolean("mute", false)
                  // The load's PlaybackPositionRestoreOverride is applied by handleFileLoaded.
                  // Do not write time-pos again here: a second delayed seek flushes AudioTrack and
                  // can race the next engine/playlist request, leaving video playing silently.
                  PlaybackSession.setPropertyBoolean("pause", !outgoingPlaying)
                  if (outgoingPlaying) PlaybackSession.command("play")
                }
              }
            }
          }
        }
      }
    }
    viewModel.setNativeSubtitleToggleListener { id ->
      if (id == 0) {
        nativeEngineOrNull()?.disableSubtitles()
      } else {
        nativeEngineOrNull()?.snapshot?.value?.subtitleTracks?.getOrNull(-id - 1)?.let { track -> nativeEngineOrNull()?.toggleSubtitle(track) }
      }
    }
    viewModel.setNativeSubtitleVisibilityListener { hidden ->
      // Translation may temporarily hide the original cue, but must not disable the Media3 text
      // track. Disabling it breaks normal UTF-8/SRT cue playback after the first cue and also
      // destroys the user's selected-track state. Only change presentation visibility here; ASS/
      // SSA and normal Media3 cue pipelines continue rendering through their existing renderers.
      nativeEngineOrNull()?.setSubtitlePresentationVisible(!hidden)
    }
    viewModel.setNativeExternalSubtitleToggleListener { id ->
      viewModel.subtitleTracks.value.firstOrNull { it.id == id }?.externalFilename?.let { rawUri ->
        val enabled = nativeEngineOrNull()?.toggleExternalSubtitle(Uri.parse(rawUri))
        enabled?.let { viewModel.setNativeExternalSubtitleSelected(id, it) }
      }
    }
    viewModel.setNativeAudioToggleListener { id ->
      if (id <= -1001) {
        nativeEngineOrNull()?.snapshot?.value?.audioTracks?.getOrNull(-1001 - id)?.let { track ->
          lastRequestedNativeAudioSelection = track.toAudioTrackFingerprint()
          nativeEngineOrNull()?.selectTrack(track)
        }
      }
    }
    startupPhaseTiming?.mark("viewModel_listeners_wired")
    lifecycleScope.launch {
      repeatOnLifecycle(Lifecycle.State.STARTED) {
        combine(viewModel.audioTracks, viewModel.subtitleTracks) { _, _ -> Unit }.collect {
          restorePendingMpvTrackSelections()
        }
      }
    }
    // Keep notification-shade MediaSession controls synchronized for Native playback both
    // while in-app and while minimized (cannot be gated by Lifecycle.State.STARTED).
    lifecycleScope.launch {
      nativeEngineBuilt.collectLatest { built ->
        if (!built) return@collectLatest
        val engine = nativeEngineOrNull() ?: return@collectLatest
        engine.snapshot.collect { snapshot ->
          if (!isNativeEngineActive()) return@collect
          val controlState = buildNativeMediaControlState()
          MediaPlaybackService.registerNativeController(nativeMediaControlController)
          MediaPlaybackService.publishNativePlaybackUpdate(controlState)
          if (mediaSessionInitialized && mediaSession.isActive) {
            updateMediaSessionMetadata(
              title = FileTypeUtils.stripExtension(controlState.title),
              durationMs = controlState.durationMs,
            )
            updateMediaSessionPlaybackState(isPlaying = controlState.isPlaying)
          }
          if (snapshot.isReady &&
            isBackgroundPlaybackEnabled() &&
            !isBackgroundPlaybackSessionActive &&
            !MediaPlaybackService.isNotificationOwnerReady() &&
            shouldShowPlaybackNotification() &&
            ensureNotificationAccessForPlayback(allowUserPrompt = false) == BackgroundPlaybackStartResult.Started
          ) {
            startBackgroundPlayback(allowUserPrompt = false)
          }
        }
      }
    }

    lifecycleScope.launch {
      repeatOnLifecycle(Lifecycle.State.STARTED) {
        // This getter selects the idle flow until lazy Native construction. Re-evaluate it when
        // the engine is built so this collector switches without stalling audio-only sessions.
        nativeEngineBuilt.collectLatest {
          nativePlaybackSnapshot.collect { snapshot ->
            viewModel.setNativeTracks(snapshot)
            val keepNativeScreenOn = snapshot.isPlaying || playerPreferences.keepScreenOnWhenPaused.get()
            binding.media3Player.keepScreenOn = keepNativeScreenOn
            if (keepNativeScreenOn) {
              window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else if (isNativeEngineActive()) {
              window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            if (!snapshot.isEnded) {
              nativeEofHandled = false
            } else if (isNativeEngineActive() && !nativeEofHandled) {
              nativeEofHandled = true
              handleEndOfFile(
                isEof = true,
                nativeDurationSecs = (snapshot.durationMs / 1000L).toInt(),
                nativePositionSecs = (snapshot.positionMs / 1000L).toInt(),
              )
            }
            if (!hasManualOrientationOverride() &&
              playerPreferences.orientation.get() == PlayerOrientation.Video &&
              snapshot.videoWidth > 0 && snapshot.videoHeight > 0
            ) {
              // Album-art still reports a video size. Music must not inherit landscape
              // from the previous video or from square cover art.
              if (viewModel.isAudioOnly.value || isCurrentMediaKnownAudio() || isKnownAudioLaunch(intent)) {
                setOrientation()
              } else {
                val targetOrientation =
                  if (snapshot.videoWidth > snapshot.videoHeight) {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                  } else {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                  }
                if (requestedOrientation != targetOrientation) requestedOrientation = targetOrientation
              }
            }
          }
        }
      }
    }
    startupPhaseTiming?.mark("collectors_schedule")
    setupSystemBarsAutoHide()
    startupPhaseTiming?.mark("system_bars_auto_hide")
    setupPipHelper()
    startupPhaseTiming?.mark("pip_helper")

    lifecycleScope.launch {
      repeatOnLifecycle(Lifecycle.State.STARTED) {
        // The engine is built lazily (music never needs it). Returning here used to drop
        // embedded-cue translation for a video reached later from an audio session.
        nativeEngineBuilt.first { it }
        val engine = nativeEngineOrNull() ?: return@repeatOnLifecycle
        engine.subtitleCueText.collect { cue ->
          if (isNativeEngineActive()) {
            viewModel.translateEmbeddedSubtitleCue(cue, native = true)
          }
        }
      }
    }

    lifecycleScope.launch {
      val initError = awaitMpvCorePreparation()
      if (!ownsPlaybackSession() || isFinishing || isDestroyed) return@launch
      completePlayerCreation(initError)
    }
    startupPhaseTiming?.mark("continue_end")
  }

  private fun completePlayerCreation(initError: String?) {
    val setupResult = finishMPVSetup(initError)
    if (setupResult != null) {
      isUserFinishing = true
      Toast.makeText(this, getString(R.string.toast_playback_load_failed) + ": " + setupResult, Toast.LENGTH_LONG).show()
      finish()
      return
    }
    playerInitializationComplete = true
    deferInitialMediaLoadUntilForeground =
      stoppedBeforePlayerReady &&
        !isBackgroundPlaybackEnabledForInitialMedia() &&
        (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) || isDeviceScreenOffOrLocked())
    if (deferInitialMediaLoadUntilForeground) {
      pendingBackgroundPlaybackStart = true
      runCatching { pauseActiveEngine() }
    }
    // Construct the Activity-scoped adapter only after the process-wide native core exists;
    // its StateFlow declarations register native properties during ViewModel initialization.
    viewModel.attachHost(this)
    viewModelHostAttached = true
    viewModel.onMpvCoreInitialized()
    MediaPlaybackService.createNotificationChannel(this)
    setupAudio()
    setupBackPressHandler()
    setupVideoAmbientBackground()
    setupVideoTransformObserver()
    setupAudioPlayerViewObserver()
    setupMediaSession()
    observePlaybackSessionQueue()
    observeTorrentStreamingState()
    // Note: screenStateReceiver is now registered in onStart() and
    // unregistered in onStop(), matching the noisyReceiver pattern.
    // Previously it was registered here in onCreate and stayed registered
    // for the entire Activity lifetime — including while paused/stopped —
    // which wasted battery (every ACTION_SCREEN_OFF / ACTION_USER_PRESENT
    // woke the Activity) and risked leaking the receiver if onDestroy was
    // skipped. See issue 2.3 in the leak audit.

    playlistId = intent.getIntExtra("playlist_id", -1).takeIf { it != -1 }
    playlistIndex = intent.getIntExtra("playlist_index", -1).takeIf { it >= 0 }
      ?: intent.getIntExtra("playlistIndex", 0)
    loadNetworkPlaylistMetadata(intent)

    // Load playlist from intent extras first (fast path - backward compatibility)
    playlist =
      if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
        intent.getParcelableArrayListExtra("playlist", Uri::class.java) ?: emptyList()
      } else {
        @Suppress("DEPRECATION")
        intent.getParcelableArrayListExtra("playlist") ?: emptyList()
      }

    val preparedPlaybackQueue =
      playlist.isEmpty() && restorePreparedPlaybackQueue(intent)

    var restoredSavedPlaylistItem = false
    if (playlist.isNotEmpty()) {
      playlistIndex = playlistIndex.coerceIn(0, playlist.lastIndex)
      restoredSavedPlaylistItem = applyPendingSavedSelection(playlist)
      playlistWindowOffset = 0
      playlistTotalCount = playlist.size
      viewModel.refreshPlaylistItems()
    }
    val hasReusableSavedPlaybackSession =
      hasValidSavedPlaybackSession() || audioPlaybackSessionAttachableAtLaunch || restoredAudioPlaybackSnapshot != null

    // If playlist is empty but playlist_id is provided, load asynchronously from database
    // Load all items - LazyColumn handles pagination/virtualization efficiently
    if (playlist.isEmpty() && playlistId != null && !hasReusableSavedPlaybackSession) {
      lifecycleScope.launch(Dispatchers.IO) {
        val pid = playlistId ?: return@launch
        try {
          loadPlaylistById(
            pid = pid,
            sourceIntent = intent,
            logPrefix = "Loaded",
          )
        } catch (e: Exception) {
          Log.e(TAG, "Failed to load playlist from database", e)
        }
      }
    }

    // Only auto-generate playlist from folder if playlist mode is enabled and no playlist_id
    if (playlist.isEmpty() &&
      playlistId == null &&
      playerPreferences.playlistMode.get() &&
      !hasReusableSavedPlaybackSession
    ) {
      generatePlaylistFromFolder(intent)
    }

    // Extract fileName early so it's available when video loads
    fileName = getFileName(intent)
    if (fileName.isBlank()) {
      fileName = intent.data?.lastPathSegment ?: "Unknown Video"
    }
    legacyMediaIdentifier = getLegacyMediaIdentifier(intent, fileName)
    mediaIdentifier = getMediaIdentifier(intent, fileName)

    // Restore a durable audio queue before loading its current item. A process-local session is
    // also left intact until the live-session attachment below claims it.
    restoredAudioPlaybackSnapshot?.let(::restoreAudioPlaybackQueue)
    if (restoredAudioPlaybackSnapshot == null &&
      intent.action != MediaPlaybackService.ACTION_OPEN_PLAYER &&
      !preparedPlaybackQueue &&
      !hasReusableSavedPlaybackSession
    ) {
      if (playlist.isEmpty()) PlaybackSession.clearQueue() else publishPlaylistToSession()
    }

    // Set HTTP headers (including referer) BEFORE playing the file
    setHttpHeadersFromExtras(intent.extras)

    val attachedToCurrentSession =
      attachToCurrentPlaybackSessionIfRequested() || attachToSavedPlaybackSessionIfValid()
    if (!attachedToCurrentSession && !restoredSavedPlaylistItem && playlist.isNotEmpty()) {
      pendingSavedPlaylistSelection = null
    }
    val awaitingRoomPlaylistRestore =
      !attachedToCurrentSession && pendingSavedPlaylistSelection != null && playlist.isEmpty() && playlistId != null
    // Compose the player only after the launch title and restored queue are settled, avoiding a
    // frame that uses the process-wide previous media title.
    setupPlayerControls()
    if (!attachedToCurrentSession && restoredSavedPlaylistItem) {
      pendingSavedPlaylistSelection = null
      loadPlaylistItemInternal(playlistIndex, saveCurrentPlaybackState = false)
    } else if (!attachedToCurrentSession && !awaitingRoomPlaylistRestore) {
      getPlayableUri(intent)?.let { playableUri ->
        currentPlayableUri = playableUri
        isReady = false
        viewModel.onVideoLoadStarted()
        val originalUri = extractUriFromIntent(intent)
        val shouldExpandM3u =
          M3uPlaybackPolicy.shouldExpandInApp(
            playableUri = playableUri,
            originalUri = originalUri?.toString(),
            fileName = fileName,
            mimeType = resolvePlaybackMimeType(intent.type, intent.getStringExtra("mime_type")),
            hasExistingPlaylist = playlist.isNotEmpty(),
            hasPlaylistId = playlistId != null,
          )
        if (shouldExpandM3u) {
          startMediaLoad(
            playableUri,
            originalUri?.toString(),
            expandM3u = true,
            positionRestoreOverride = restoredAudioPlaybackSnapshot?.toPositionRestoreOverride(),
          )
        } else {
          startMediaLoad(
            playableUri,
            originalUri?.toString(),
            positionRestoreOverride = restoredAudioPlaybackSnapshot?.toPositionRestoreOverride(),
          )
        }
      }
    }
    setupCastPlayback()

    // Only set orientation immediately if NOT in Video mode
    // For Video mode, wait for video-params/aspect to become available
    if (isKnownAudioLaunch(intent) || playerPreferences.orientation.get() != PlayerOrientation.Video) {
      setOrientation()
    }

    // Apply persisted shuffle state after playlist is loaded
    viewModel.applyPersistedShuffleState()

    // Observe selected Lua scripts for runtime loading
    lifecycleScope.launch {
      var previousScripts = enabledScriptNames(advancedPreferences.selectedLuaScripts.get())
      advancedPreferences.selectedLuaScripts.changes().collect { newScripts ->
        val newEnabledScripts = enabledScriptNames(newScripts)
        if (!advancedPreferences.enableLuaScripts.get()) {
          previousScripts = newEnabledScripts
          return@collect
        }
        val addedScripts = newEnabledScripts - previousScripts
        if (addedScripts.isNotEmpty()) loadScriptsAtRuntime(addedScripts.toList())
        previousScripts = newEnabledScripts
      }
    }

    lifecycleScope.launch {
      advancedPreferences.enableLuaScripts.changes().drop(1).collect { enabled ->
        if (enabled) {
          val selectedScripts = advancedPreferences.selectedLuaScripts.get()
          if (LuaScriptSelection.isExplicitNone(selectedScripts)) {
            // Explicit "no scripts" selection: nothing to load.
          } else if (selectedScripts.isNotEmpty()) {
            loadScriptsAtRuntime(selectedScripts.toList())
          } else {
            loadAllAvailableScriptsAtRuntime()
          }
        } else {
          mpvScriptAssetGeneration.incrementAndGet()
          viewModel.showToast("Scripts disabled. Reopen the video if a script stays active.")
        }
      }
    }

    lifecycleScope.launch {
      audioPreferences.audioOrientation.changes().drop(1).collect {
        if (isKnownAudioLaunch(intent) || viewModel.isAudioOnly.value) {
          setOrientation()
        }
      }
    }

    lifecycleScope.launch {
      viewModel.chapters
        .map { chapters -> chapters.map { ChapterNode(time = it.start, title = it.name) } }
        .distinctUntilChanged()
        .collect { chapterNodes ->
          mediaPlaybackService?.setChapters(
            chapterNodes,
          )
        }
    }

    setLayoutInDisplayCutoutModeIfSupported(shortEdges = true)
    // A bounded preflight can finish after onStart/onResume have already run.
    if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) startInitializedPlayer()
    if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) resumeInitializedPlayer()
  }

  override fun attachBaseContext(newBase: Context?) {
    if (newBase == null) {
      super.attachBaseContext(null)
      return
    }

    val originalConfiguration = newBase.resources.configuration
    val contextToUse =
      if (originalConfiguration.fontScale == 1f) {
        newBase
      } else {
        val updatedConfiguration = Configuration(originalConfiguration).apply { fontScale = 1f }
        val configurationContext = newBase.createConfigurationContext(updatedConfiguration)
        configurationContext
      }

    super.attachBaseContext(contextToUse)
  }

  private fun setupBackPressHandler() {
    // Always own Back inside PlayerActivity. Letting a plain video fall through to the
    // platform back implementation can defer finish() behind an Activity exit transition,
    // leaving libmpv audio audible after the player UI has already started disappearing.
    val callback =
      object : OnBackPressedCallback(true) {
        override fun handleOnBackStarted(backEvent: BackEventCompat) {
          applyPredictiveBackProgress(backEvent)
        }

        override fun handleOnBackProgressed(backEvent: BackEventCompat) {
          applyPredictiveBackProgress(backEvent)
        }

        override fun handleOnBackCancelled() {
          resetPredictiveBackProgress()
        }

        override fun handleOnBackPressed() {
          // Do not let the predictive-back transform compete with Android's
          // full-screen-to-PiP surface morph.
          resetPredictiveBackProgress(animate = false)
          handleBackPress()
        }
      }

    onBackPressedDispatcher.addCallback(
      this,
      callback,
    )

  }

  private fun applyPredictiveBackProgress(backEvent: BackEventCompat) {
    val root = binding.root
    val width = root.width
    val height = root.height
    if (width == 0 || height == 0) return

    val progress = backEvent.progress.coerceIn(0f, 1f)
    val fromRightEdge = backEvent.swipeEdge == BackEventCompat.EDGE_RIGHT
    val direction = if (fromRightEdge) -1f else 1f
    val scale = 1f - (0.045f * progress)

    root.animate().cancel()
    binding.controls.animate().cancel()
    root.pivotX = if (fromRightEdge) width.toFloat() else 0f
    root.pivotY = backEvent.touchY.coerceIn(0f, height.toFloat())
    root.scaleX = scale
    root.scaleY = scale
    root.translationX = direction * width * 0.04f * progress
    binding.controls.alpha = 1f - (0.2f * progress)
  }

  private fun resetPredictiveBackProgress(animate: Boolean = true) {
    binding.root.animate().cancel()
    binding.controls.animate().cancel()
    if (!animate || !ValueAnimator.areAnimatorsEnabled()) {
      binding.root.scaleX = 1f
      binding.root.scaleY = 1f
      binding.root.translationX = 0f
      binding.controls.alpha = 1f
      return
    }

    binding.root
      .animate()
      .scaleX(1f)
      .scaleY(1f)
      .translationX(0f)
      .setDuration(140L)
      .start()
    binding.controls
      .animate()
      .alpha(1f)
      .setDuration(140L)
      .start()
  }

  private fun handleBackPress() {
    // Dismiss overlays first
    if (viewModel.sheetShown.value != Sheets.None) {
      viewModel.sheetShown.update { Sheets.None }
      viewModel.showControls()
      abortLandedAudioMinimize()
      return
    }

    if (viewModel.panelShown.value != Panels.None) {
      viewModel.panelShown.update { Panels.None }
      viewModel.showControls()
      abortLandedAudioMinimize()
      return
    }

    // If mini player is enabled, back press within the app hands off playback to the mini player
    // rather than entering PiP. If mini player is disabled, auto-PiP retains priority on Back
    // unless the user restricted auto-PiP to the home gesture.
    if (!isMiniPlayerEnabled() &&
      shouldEnterPipOnNavigation() &&
      !playerPreferences.pipOnHomeGestureOnly.get() &&
      enterPipModeSmoothly()
    ) {
      return
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      runCatching {
        setPictureInPictureParams(
          android.app.PictureInPictureParams.Builder().setAutoEnterEnabled(false).build(),
        )
      }
    }

    // Background playback or Mini Player handoff on Back: return to the browser while handing
    // the live MPV session to the foreground service. This is also the PiP-failure fallback.
    val miniPlayerHandoff = isMiniPlayerEnabled()
    if (
      miniPlayerHandoff ||
      PlayerLifecyclePolicy.shouldStartBackgroundPlaybackOnBack(
        backgroundPlaybackEnabled = isBackgroundPlaybackEnabled(),
        mediaReady = isReady || nativeEngineOrNull()?.snapshot?.value?.isReady == true,
      )
    ) {
      when (startBackgroundPlayback()) {
        BackgroundPlaybackStartResult.Started -> {
          miniPlayerHandoffRequested = miniPlayerHandoff
          pendingBackNavigationBackgroundTransition = true
          completePendingBackgroundHandoff()
        }
        BackgroundPlaybackStartResult.PendingPermission -> {
          miniPlayerHandoffRequested = miniPlayerHandoff
          pendingBackNavigationBackgroundTransition = true
        }
        BackgroundPlaybackStartResult.Blocked -> {
          isUserFinishing = true
          finish()
        }
      }
      return
    }

    isUserFinishing = true
    finish()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
    } else {
      @Suppress("DEPRECATION")
      overridePendingTransition(0, 0)
    }
  }

  fun selectEngineForCurrentVideo(engine: PlaybackEngineMode) {
    val engineItem = PlaybackSession.queue.value.currentItem
    if (engine == PlaybackEngineMode.NATIVE && engineItem?.requiresVcdDatEngine() == true) {
      Toast.makeText(this, R.string.toast_vcd_dat_requires_mpv, Toast.LENGTH_SHORT).show()
      return
    }
    if (engine == PlaybackEngineMode.MPV && activeEngineMode == PlaybackEngineMode.NATIVE) {
      val selectedTrack = nativeEngineOrNull()?.snapshot?.value?.audioTracks?.firstOrNull { it.selected }
      pendingMpvAudioSelection =
        lastRequestedNativeAudioSelection ?: selectedTrack?.toAudioTrackFingerprint()
    } else if (engine == PlaybackEngineMode.NATIVE) {
      lastRequestedNativeAudioSelection = null
      pendingMpvAudioSelection = null
    }
    val mediaId = if (isNativeEngineActive()) activeSaveMediaIdentifier
      else PlaybackSession.queue.value.currentItem?.stableId ?: activeSaveMediaIdentifier
    pendingResetOverride = null
    if (mediaId.isNotBlank()) manualEngineOverride = mediaId to engine
    engineSelectionRequests.tryEmit(engine)
  }

  private fun probeLocalHdrMetadata(item: PlaybackItem): PlaybackItem {
    if (item.hdrMetadata != null) return item
    val mime = item.mimeType?.trim()?.lowercase(Locale.ROOT)
    if (mime != null && mime.startsWith("audio/")) return item
    val rawUri = item.playableUri
    val uri =
      if (rawUri.startsWith("/")) {
        Uri.fromFile(File(rawUri))
      } else {
        val parsed = runCatching { Uri.parse(rawUri) }.getOrNull() ?: return item
        if (parsed.scheme?.lowercase(Locale.ROOT) != "content" && parsed.scheme?.lowercase(Locale.ROOT) != "file") {
          return item
        }
        parsed
      }
    return if (LocalHdrProbe.isHdr(this, uri)) item.copy(hdrMetadata = true) else item
  }

  private fun engineOverrideMediaId(): String =
    if (isNativeEngineActive()) activeSaveMediaIdentifier
    else PlaybackSession.queue.value.currentItem?.stableId ?: activeSaveMediaIdentifier

  fun hasManualEngineOverrideForCurrentVideo(): Boolean {
    val mediaId = engineOverrideMediaId()
    if (mediaId.isBlank()) return false
    return manualEngineOverride?.first == mediaId || pendingResetOverride?.first == mediaId
  }

  fun resetEngineOverrideForCurrentVideo() {
    val previous = manualEngineOverride
    manualEngineOverride = null
    if (previous != null) {
      pendingResetOverride = previous
    } else {
      val mediaId = engineOverrideMediaId()
      if (mediaId.isNotBlank() && pendingResetOverride?.first != mediaId) {
        pendingResetOverride = mediaId to decoderPreferences.playbackEngine.get()
      }
    }
    engineSelectionRequests.tryEmit(decoderPreferences.playbackEngine.get())
  }

  fun currentEngineSelectionForControls(): PlaybackEngineMode {
    val mediaId = engineOverrideMediaId()
    return manualEngineOverride
      ?.takeIf { it.first == mediaId }
      ?.second
      ?: decoderPreferences.playbackEngine.get()
  }

  private fun setupPlayerControls() {
    binding.controls.setContent {
      // The controls ComposeView sits above the native video surface. Do not draw the
      // library custom media backdrop here or it will cover the episode while audio continues.
      val audioOnly by viewModel.isAudioOnly.collectAsState()
      val isAudioThemeUi = audioOnly || isKnownAudioLaunch(intent) || isCurrentMediaKnownAudio()
      MpvInfinityTheme(showCustomThemeBackdrop = false, forceDarkTheme = !isAudioThemeUi) {
        val isLightSystemBars = isAudioThemeUi && androidx.compose.material3.MaterialTheme.colorScheme.background.luminance() >= 0.5f
        androidx.compose.runtime.SideEffect {
          if (isAudioThemeUi) {
            runCatching {
              windowInsetsController.isAppearanceLightStatusBars = isLightSystemBars
              windowInsetsController.isAppearanceLightNavigationBars = isLightSystemBars
            }
          }
        }
        val glass by androidx.compose.runtime.remember(appearancePreferences) {
          appearancePreferences.liquidGlassSurfaces.changes()
        }.collectAsState(initial = appearancePreferences.liquidGlassSurfaces.get())
        val controls by viewModel.controlsShown.collectAsState()
        val sheet by viewModel.sheetShown.collectAsState()
        val panel by viewModel.panelShown.collectAsState()
        val volumeSliderShown by viewModel.isVolumeSliderShown.collectAsState()
        val brightnessSliderShown by viewModel.isBrightnessSliderShown.collectAsState()
        val state by PlaybackSession.state.collectAsState()
        val native by nativePlaybackSnapshot.collectAsState()
        val nativeFrame by nativeFirstFrame.collectAsState()
        val hdrMode by viewModel.hdrScreenMode.collectAsState()
        val transfer by PlaybackSession.propString["video-params/gamma"].collectAsState()
        val outputTransfer by PlaybackSession.propString["video-out-params/gamma"].collectAsState()
        val targetTrc by PlaybackSession.propString["target-trc"].collectAsState()
        val nativeActive = glassEngineMode == PlaybackEngineMode.NATIVE
        var glassDrawerVisible by androidx.compose.runtime.remember { mutableStateOf(false) }
        val surface = if (nativeActive) binding.media3Player.videoSurfaceView as? android.view.SurfaceView
          else binding.player
        // Latch detected HDR content for the loaded item: mpv re-emits video-params/gamma (often
        // blank first) on every track or subtitle change, and a blank reading here stopped glass
        // sampling and flashed the panes between clear and frosted while the subtitle panel was
        // open. The HDR output switch stays live, so turning it off restores sampling on SDR items.
        val hdrLatched =
          androidx.compose.runtime.remember(state.generation, state.currentItem?.stableId) { booleanArrayOf(false) }
        val hdrDetected =
          state.currentItem?.hdrMetadata == true ||
            (nativeActive &&
              (native.videoDynamicRange in setOf("HDR10", "HLG", "Dolby Vision") ||
                native.videoHasHdrStaticMetadata == true)) ||
            (!nativeActive && transfer?.lowercase() in setOf("pq", "hlg", "st2084", "smpte2084"))
        if (hdrDetected) hdrLatched[0] = true
        val appOwnsHdrOutput =
          !MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.HDR_OUTPUT)
        val effectiveOutputTransfer =
          targetTrc?.takeIf { it.isNotBlank() && !it.equals("auto", ignoreCase = true) }
            ?: outputTransfer
        val verifiedSdrOutput =
          effectiveOutputTransfer?.lowercase() in setOf(
            "bt.1886", "srgb", "linear", "prophoto", "scrgb",
          ) ||
            (effectiveOutputTransfer?.lowercase()?.startsWith("gamma") == true)
        val hdr =
          (!nativeActive && (if (appOwnsHdrOutput) (hdrMode != HdrScreenMode.OFF) else !verifiedSdrOutput)) ||
            hdrDetected || hdrLatched[0]
        val isAudioEffective = audioOnly || hasPreclassifiedMusicLaunch()
        LaunchedEffect(hdr, isAudioEffective) {
          applyWindowHdrColorMode(hdr && !isAudioEffective)
        }
        app.infinity.mpvz.ui.theme.LiquidGlassBackdropHost(
          surfaceView = surface,
          enabled = glass,
          visible = !isInPictureInPictureMode && (controls || glassDrawerVisible || sheet != Sheets.None || panel != Panels.None || volumeSliderShown || brightnessSliderShown),
          audioOnly = audioOnly || hasPreclassifiedMusicLaunch(),
          hdr = hdr,
          generation = Triple(glassMediaGeneration, state.generation, state.currentItem?.stableId),
          isReady = {
            if (nativeActive) nativeFrame
            else binding.player.isSurfaceReady && PlaybackSession.state.value.surfaceAttached
          },
          isPlaying = {
            if (nativeActive) nativeEngineOrNull()?.currentPlayer?.isPlaying == true else !PlaybackSession.state.value.paused
          },
          sampleAspect = {
            PlaybackSession.getPropertyDouble("video-aspect-override")?.takeIf { it.isFinite() && it > 0.0 }
              ?: VideoAspectGeometry.currentEffectiveDisplayAspect()
          },
          transitionKey = sheet to panel,
          largeSurfaceVisible = glassDrawerVisible || sheet != Sheets.None || panel != Panels.None,
        ) {
          Box(modifier = Modifier.fillMaxSize()) {
            val playerMotionPolicy =
              app.infinity.mpvz.ui.theme.LocalMotionPolicy.current.copy(
                reduceMotion = app.infinity.mpvz.ui.theme.AppMotion.playerReducedMotion(),
              )
            androidx.compose.runtime.CompositionLocalProvider(
              app.infinity.mpvz.ui.theme.LocalMotionPolicy provides playerMotionPolicy,
            ) {
              PlayerControls(
                viewModel = viewModel,
                onBackPress = ::handleBackPress,
                onSelectEngine = ::selectEngineForCurrentVideo,
                onGlassVisibilityChange = { glassDrawerVisible = it },
                modifier = Modifier,
              )
            }
          }
        }
      }
    }
  }

  private fun setupVideoAmbientBackground() {
    binding.ambientBackground.setViewCompositionStrategy(
      ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed,
    )
    binding.ambientBackground.setContent {
      val enabled by viewModel.isAmbientEnabled.collectAsState()
      val style by viewModel.ambientStyle.collectAsState()
      val lifecycleActive by viewModel.isAmbientLifecycleActive.collectAsState()
      val isAudioOnly by viewModel.isAudioOnly.collectAsState()
      val playbackState by PlaybackSession.state.collectAsState()
      val nativeSnapshot by nativePlaybackSnapshot.collectAsState()
      val mpvVideoOutput by PlaybackSession.propString["vo"].collectAsState()
      val nativeFrameAvailable by nativeFirstFrame.collectAsState()
      val videoCrop by PlaybackSession.propString["video-crop"].collectAsState()
      val hdrScreenMode by viewModel.hdrScreenMode.collectAsState()
      val ambientTransfer by PlaybackSession.propString["video-params/gamma"].collectAsState()
      val orientation = LocalConfiguration.current.orientation
      val nativeActive = glassEngineMode == PlaybackEngineMode.NATIVE
      val ambientHdrActive =
        hdrScreenMode != HdrScreenMode.OFF ||
          playbackState.currentItem?.hdrMetadata == true ||
          (nativeActive &&
            (nativeSnapshot.videoDynamicRange in setOf("HDR10", "HLG", "Dolby Vision") ||
              nativeSnapshot.videoHasHdrStaticMetadata == true)) ||
          (!nativeActive &&
            ambientTransfer?.lowercase() in setOf("pq", "hlg", "st2084", "smpte2084"))
      // A seek briefly leaves Media3 in BUFFERING/IDLE even though its video Surface is still
      // valid. Keep using the native surface after the first frame instead of tearing down the
      // ambient pipeline and exposing a black background during that transient state.
      // Position changes arrive every 250 ms. They must not restart the capture coroutine;
      // doing so clears the previous frame and produces visible ambient flicker. Duration and
      // video dimensions change when Native switches media and provide a stable source key.
      val ambientPlaybackKey = if (nativeActive) {
        nativeSnapshot.durationMs xor
          (nativeSnapshot.videoWidth.toLong() shl 32) xor
          nativeSnapshot.videoHeight.toLong()
      } else {
        playbackState.generation
      }
      val playbackReady = if (nativeActive) {
        nativeSnapshot.isReady || nativeSnapshot.isBuffering || nativeFrameAvailable
      } else {
        playbackState.phase == PlaybackPhase.READY || playbackState.phase == PlaybackPhase.BACKGROUND
      }
      // The ambient shader changes video-scale-x/y and fills the sampled bars.
      // Keep the user's choice and use the separate backdrop until dynamic crop is off.
      val mpvFraming by viewModel.mpvDynamicCrop.collectAsState()
      val usesFrameCapturedAmbient =
        mpvFraming || AmbientRendererPolicy.usesFrameCapturedAmbient(nativeActive, mpvVideoOutput)
      LaunchedEffect(usesFrameCapturedAmbient) {
        viewModel.setFrameCapturedAmbientFallback(usesFrameCapturedAmbient)
      }
      val effectiveAmbientStyle = AmbientRendererPolicy.effectiveStyle(style, usesFrameCapturedAmbient)
      // Pinching out scales the video view down and exposes whatever sits behind it. That needs
      // the same captured frame the YouTube presentation uses, even when the ambient style is a
      // shader: a shader only paints inside the video rect, so the revealed margin would
      // otherwise stay black.
      val videoZoom by viewModel.videoZoom.collectAsState()
      val videoAspect by viewModel.videoAspect.collectAsState()
      val customAspectRatio by viewModel.currentAspectRatio.collectAsState()
      val active =
        enabled &&
          lifecycleActive &&
          effectiveAmbientStyle == AmbientStyle.YouTube &&
          !isAudioOnly &&
          !isAmbientPipMode &&
          playbackReady &&
          (if (nativeActive) nativeFrameAvailable else playbackState.surfaceAttached)
      val revealsAmbientBackdrop =
        enabled &&
          lifecycleActive &&
          !isAudioOnly &&
          !isAmbientPipMode &&
          playbackReady &&
          !active &&
          videoZoom < 0f
      // Skip PixelCopy ambient capture on HDR surfaces so SurfaceFlinger/HWC keeps the video on
      // the zero-copy hardware HDR overlay plane instead of falling back to SDR GPU composition.
      val captureActive = !ambientHdrActive && (active || revealsAmbientBackdrop)
      val ambientSurface = if (nativeActive) {
        binding.media3Player.videoSurfaceView as? android.view.SurfaceView
      } else {
        binding.player
      }
      val ambientFrame =
        ambientSurface?.let { surface -> rememberVideoAmbientFrame(
          surfaceView = surface,
          active = captureActive,
          playbackGeneration = ambientPlaybackKey,
          hdrScreenMode = hdrScreenMode,
          orientation = orientation,
          isSurfaceReadyProvider = {
            if (nativeActive) {
              surface.holder.surface?.isValid == true &&
                (nativeEngineOrNull()?.snapshot?.value?.isReady == true ||
                  nativeEngineOrNull()?.snapshot?.value?.isBuffering == true ||
                  nativeFrameAvailable)
            } else {
              val state = PlaybackSession.state.value
              state.surfaceAttached &&
                (state.phase == PlaybackPhase.READY || state.phase == PlaybackPhase.BACKGROUND) &&
                binding.player.isSurfaceReady
            }
          },
          isPlayingProvider = {
            if (nativeActive) nativeEngineOrNull()?.currentPlayer?.isPlaying == true else !PlaybackSession.state.value.paused
          },
          fallbackFrameProvider = { dimension ->
            withContext(Dispatchers.IO) {
              if (nativeActive) null else runCatching { PlaybackSession.grabThumbnail(dimension) }.getOrNull()
            }
          },
        ) } ?: app.infinity.mpvz.ui.player.components.VideoAmbientFrame(supported = false)
      val presentationActive = active && ambientFrame.supported && ambientFrame.frame != null

      // Auto-crop changes after playback becomes ready. Refreshing on the property itself keeps
      // YouTube Ambient's SurfaceView aligned with the newly cropped content rectangle.
      val showAmbientBackdrop = presentationActive ||
        (revealsAmbientBackdrop && ambientFrame.supported && ambientFrame.frame != null)
      LaunchedEffect(
        active,
        presentationActive,
        showAmbientBackdrop,
        mpvFraming,
        videoCrop,
        videoAspect,
        customAspectRatio,
      ) {
        // Do not resize the video until a real ambient frame exists. Otherwise MPV briefly
        // renders fullscreen and is then compressed into the ambient aspect window.
        composedVideoAmbientPresentationActive = presentationActive
        setVideoAmbientPresentationActive(presentationActive, showBackground = showAmbientBackdrop)
      }

      // Player glass cannot sample this ComposeView, so share its colour with the controls.
      LaunchedEffect(presentationActive, showAmbientBackdrop, ambientFrame.base) {
        app.infinity.mpvz.ui.theme.PlayerAmbientTint.publish(
          if (showAmbientBackdrop) ambientFrame.base else null,
        )
      }
      androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { app.infinity.mpvz.ui.theme.PlayerAmbientTint.clear() }
      }

      LaunchedEffect(
        playbackState.phase,
        playbackState.surfaceAttached,
        nativeActive,
        nativeFrameAvailable,
      ) {
        if (!nativeActive &&
          activeEngineMode == PlaybackEngineMode.MPV &&
          playbackState.surfaceAttached &&
          playbackState.phase in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND)
        ) {
          viewModel.setAmbientLifecycleActive(true)
          binding.player.alpha = 1f
        }
      }

      MpvInfinityTheme {
        // showAmbientBackdrop also covers the margin that pinching out reveals: the layer was
        // made visible for it but composed nothing unless a full presentation was active, so the
        // revealed area stayed black.
        if (showAmbientBackdrop) {
          VideoAmbientBackground(
            frame = ambientFrame.frame,
            baseColor = ambientFrame.base,
            accentColor = ambientFrame.accent,
            modifier = Modifier.fillMaxSize(),
          )
        }
      }
    }
  }

  private fun setVideoAmbientPresentationActive(active: Boolean, showBackground: Boolean = active) {
    isVideoAmbientPresentationActive = active
    binding.ambientBackground.visibility = if (showBackground) View.VISIBLE else View.GONE
    if (active) {
      updateVideoAmbientPlayerBounds()
    } else {
      restoreFullSizePlayerBounds()
    }
  }

  /** SurfaceView is a separate compositor layer; hiding only PlayerView can leave its last frame. */
  private fun setNativeVideoSurfaceVisible(visible: Boolean) {
    val state = if (visible) View.VISIBLE else View.GONE
    binding.media3Player.videoSurfaceView?.apply {
      alpha = if (visible) 1f else 0f
      visibility = state
    }
    binding.media3Player.alpha = if (visible) 1f else 0f
    binding.media3Player.visibility = state
    // The subtitle overlay is a TextureView stacked on mpv's SurfaceView. Leaving it visible takes
    // the video off the hardware overlay path, so it only stays up while the native engine owns
    // the picture and is actually drawing subtitles into it.
    if (!visible) nativeEngineOrNull()?.setSubtitlePresentationVisible(false)
  }

  private fun updateVideoAmbientPlayerBounds() {
    val nativeActive = isNativeEngineActive()
    val videoView = if (nativeActive) binding.media3Player else binding.player
    if (!isVideoAmbientPresentationActive || videoView.visibility != View.VISIBLE) return
    // Keep the entire viewport available for the automatic scale, including the side margins.
    val dynamic = if (nativeActive) playerPreferences.dynamicCrop.get() else viewModel.mpvDynamicCrop.value
    if (dynamic) {
      restoreFullSizePlayerBounds()
      return
    }
    val containerWidth = binding.root.width
    val containerHeight = binding.root.height
    val sourceAspect =
      if (nativeActive) {
        val snap = nativePlaybackSnapshot.value
        if (snap.videoWidth > 0 && snap.videoHeight > 0) {
          val par = nativeEngineOrNull()?.currentPlayer?.videoSize?.pixelWidthHeightRatio
            ?.toDouble()
            ?.takeIf { it.isFinite() && it > 0.0 }
            ?: 1.0
          (snap.videoWidth.toDouble() * par) / snap.videoHeight.toDouble()
        } else {
          null
        }
      } else {
        VideoAspectGeometry.currentEffectiveDisplayAspect()
      }
    val bounds =
      AmbientAspectPolicy.computeAmbientBounds(
        containerWidth = containerWidth,
        containerHeight = containerHeight,
        sourceAspect = sourceAspect,
        videoAspect = viewModel.videoAspect.value,
        customAspectRatio = viewModel.currentAspectRatio.value,
      ) ?: return
    val videoWidth = bounds.width
    val videoHeight = bounds.height

    val params = videoView.layoutParams as ConstraintLayout.LayoutParams
    if (params.width == videoWidth && params.height == videoHeight) return
    params.width = videoWidth
    params.height = videoHeight
    params.startToStart = ConstraintLayout.LayoutParams.PARENT_ID
    params.endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
    params.topToTop = ConstraintLayout.LayoutParams.PARENT_ID
    params.bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
    videoView.layoutParams = params
  }

  private fun restoreFullSizePlayerBounds() {
    val videoView = if (isNativeEngineActive()) binding.media3Player else binding.player
    val params = videoView.layoutParams as ConstraintLayout.LayoutParams
    if (params.width == ViewGroup.LayoutParams.MATCH_PARENT &&
      params.height == ViewGroup.LayoutParams.MATCH_PARENT
    ) {
      return
    }
    params.width = ViewGroup.LayoutParams.MATCH_PARENT
    params.height = ViewGroup.LayoutParams.MATCH_PARENT
    videoView.layoutParams = params
  }

  private fun observeMpvFraming() {
    lifecycleScope.launch {
      var waitingForRedraw = false
      val crop = SurfaceCropController(
        paused = { PlaybackSession.state.value.paused },
        eligible = {
          !waitingForRedraw && viewModel.videoZoom.value == 0f &&
            viewModel.mpvDynamicCrop.value && !isNativeEngineActive()
        },
      ) { viewModel.mpvCropScale.value = it }
      try {
        repeatOnLifecycle(Lifecycle.State.STARTED) {
          combine(
            viewModel.mpvDynamicCrop,
            PlaybackSession.state,
            PlaybackSession.propDouble["video-params/aspect"],
            PlaybackSession.propInt["video-params/rotate"],
            viewModel.isAudioOnly,
          ) { enabled, session, aspect, rotate, audio ->
            if (enabled && !audio && session.surfaceAttached && session.readyForCrop &&
              aspect != null && aspect.isFinite() && aspect > 0.0 && (rotate ?: 0).mod(180) == 0
            ) session.generation to aspect else null
          }.distinctUntilChanged().collectLatest { target ->
            if (target == null || isNativeEngineActive()) return@collectLatest
            waitingForRedraw = viewModel.videoZoom.value != 0f
            crop.attachMpv(binding.player, target.second)
            try {
              coroutineScope {
                val clock = CropPlaybackClock()
                val speed = PlaybackSession.propDouble["speed"]
                val paused = PlaybackSession.propBoolean["pause"]
                launch {
                  paused.collect { clock.onPauseChanged(it == true, android.os.SystemClock.uptimeMillis()) }
                }
                launch {
                  viewModel.videoZoom.map { it == 0f }.distinctUntilChanged().collectLatest zoom@{ unzoomed ->
                    if (unzoomed && !waitingForRedraw) return@zoom
                    // Invalidate pending copies across a pinch without clearing the last good crop.
                    waitingForRedraw = true
                    crop.onSeek()
                    if (unzoomed) {
                      // mpv's property setter has no presentation fence. A paused VO can
                      // still expose the previous buffer, so recheck after the first read.
                      delay(if (paused.value == true) 96L else 32L)
                      waitingForRedraw = false
                      crop.sample()
                    }
                  }
                }
                PlaybackSession.propDouble["time-pos"].collect { seconds ->
                  if (seconds == null || !seconds.isFinite()) return@collect
                  val now = android.os.SystemClock.uptimeMillis()
                  clock.onPauseChanged(paused.value == true, now)
                  if (clock.advanced(seconds, now, speed.value)) crop.onSeek()
                  crop.sample()
                }
              }
            } finally {
              crop.detach()
            }
          }
        }
      } finally {
        crop.release()
      }
    }
  }

  private fun setupVideoTransformObserver() {
    observeMpvFraming()
    lifecycleScope.launch {
      repeatOnLifecycle(Lifecycle.State.STARTED) {
        combine(
          viewModel.videoZoom,
          viewModel.videoPanX,
          viewModel.videoPanY,
          viewModel.transformState,
          combine(viewModel.mpvDynamicCrop, viewModel.mpvCropScale) { active, factor ->
            factor.takeIf { active }
          },
        ) { zoom, panX, panY, flips, crop ->
          Triple(Triple(zoom, panX, panY), flips, crop)
        }.collect { (position, flips, crop) ->
          val (zoom, manualX, manualY) = position
          // Keep the subtitle overlays outside the native surface transform.
          binding.media3Player.videoSurfaceView?.apply {
            val scale = 2f.pow(zoom) * (nativeEngineOrNull()?.directCropScale ?: 1f)
            this.scaleX = if (flips.isMirrored) -scale else scale
            this.scaleY = if (flips.isVerticalFlipped) -scale else scale
            translationX = manualX
            translationY = manualY
          }

          // With dynamic crop, mpv already handles manual zoom, pan and flips. Keep the
          // last confirmed crop on the View, even on the first frame of a pinch.
          val scale = crop ?: 2f.pow(zoom)
          val panX = if (crop == null) manualX else 0f
          val panY = if (crop == null) manualY else 0f
          binding.player.scaleX = scale
          binding.player.scaleY = scale
          binding.player.translationX = panX
          binding.player.translationY = panY

          if (canIssueMpvCommands()) {
            val w = player.width.takeIf { it > 0 }?.toFloat()
              ?: resources.displayMetrics.widthPixels.toFloat()
            val h = player.height.takeIf { it > 0 }?.toFloat()
              ?: resources.displayMetrics.heightPixels.toFloat()
            // Every mpv write takes the native lock, and a hard subtitle update can hold it for
            // hundreds of milliseconds: never do these from the frame callback, and when a sweep
            // emits per frame keep only the latest snapshot instead of replaying a stale backlog.
            scheduleSubtitleTransform(SubtitleTransformRequest(w, h, scale, panX, panY))
          }
        }
      }
    }
  }

  private data class SubtitleTransformRequest(
    val width: Float,
    val height: Float,
    val scale: Float,
    val panX: Float,
    val panY: Float,
  )

  private val pendingSubtitleTransform = AtomicReference<SubtitleTransformRequest?>(null)
  private val subtitleTransformQueued = AtomicBoolean(false)

  /**
   * Queues the latest subtitle transform for the style worker.
   *
   * A zoom or pan sweep emits a value per frame; queueing one task per frame buried the worker
   * behind a hard subtitle update and then replayed every stale snapshot for seconds after the
   * freeze ended. One drain task replays only the newest request.
   */
  private fun scheduleSubtitleTransform(request: SubtitleTransformRequest) {
    pendingSubtitleTransform.set(request)
    if (!subtitleTransformQueued.compareAndSet(false, true)) return
    PlaybackSession.runOnSubtitleStyleWorker {
      while (true) {
        val latest = pendingSubtitleTransform.getAndSet(null)
        if (latest == null) {
          subtitleTransformQueued.set(false)
          // A request that landed while the flag was being cleared starts a fresh drain.
          if (pendingSubtitleTransform.get() != null && subtitleTransformQueued.compareAndSet(false, true)) continue
          break
        }
        // Ownership is re-checked when the task runs: the activity may have left playback.
        if (!canIssueMpvCommands()) break
        applySubtitleTransform(latest)
      }
    }
  }

  private fun applySubtitleTransform(request: SubtitleTransformRequest) {
    val scale = request.scale
    val panX = request.panX
    val panY = request.panY
    val w = request.width
    val h = request.height
    val scaleByWindow = subtitlesPreferences.scaleByWindow.get()
    val baseSubScale = subtitlesPreferences.subScale.get()
    val baseSecondarySubScale = subtitlesPreferences.secondarySubScale.get().takeIf { it > 0f } ?: baseSubScale
    val baseSubPos = subtitlesPreferences.subPos.get()
    val baseSecondarySubPos =
      resolveSecondarySubtitlePosition(
        calculateSecondarySubtitlePosition(baseSubPos, w, h),
        subtitlesPreferences.secondarySubPos.get(),
      )

    if (scaleByWindow && (scale != 1f || panX != 0f || panY != 0f)) {
      val compensatedSubScale = (baseSubScale / scale).coerceIn(0.05f, 10f)
      val compensatedSecondarySubScale = (baseSecondarySubScale / scale).coerceIn(0.05f, 10f)
      PlaybackSession.setPropertyFloat("sub-scale", compensatedSubScale)
      // The shipped libmpv scales each lane on its own, so the secondary needs the same
      // compensation or it doubles in size on screen while zoomed.
      PlaybackSession.setPropertyFloat("secondary-sub-scale", compensatedSecondarySubScale)

      val compensatedSubPos =
        (50f + ((baseSubPos - 50f) - (panY / h) * 100f) / scale).roundToInt().coerceIn(0, 150)
      val compensatedSecondarySubPos =
        (50f + ((baseSecondarySubPos - 50f) - (panY / h) * 100f) / scale).roundToInt().coerceIn(0, 150)

      val baseMarginX = 25f
      val extraMarginX = if (scale > 1f) (w * (1f - 1f / scale) / 2f + abs(panX) / scale) else 0f
      val compensatedMarginX = (baseMarginX + extraMarginX).roundToInt().coerceIn(0, (w / 2f).toInt())
      // sub-margin-x covers both lanes: the shipped libmpv has no secondary margin property, and
      // writing it only returned PROPERTY_NOT_FOUND.
      PlaybackSession.setPropertyInt("sub-margin-x", compensatedMarginX)

      applySubtitlePositionsNow(compensatedSubPos, w, h, secondaryPositionOverride = compensatedSecondarySubPos)
    } else {
      PlaybackSession.setPropertyFloat("sub-scale", baseSubScale)
      PlaybackSession.setPropertyFloat("secondary-sub-scale", baseSecondarySubScale)
      PlaybackSession.setPropertyInt("sub-margin-x", 25)
      applySubtitlePositionsNow(baseSubPos, w, h, secondaryPositionOverride = baseSecondarySubPos)
    }
  }

  private fun setupAudioPlayerViewObserver() {
    lifecycleScope.launch {
      repeatOnLifecycle(Lifecycle.State.STARTED) {
        viewModel.isAudioOnly.collect { isAudioOnly ->
          if (isAudioOnly || isCurrentMediaKnownAudio() || hasPreclassifiedMusicLaunch()) {
            applyPlaybackBrightnessPolicy(isAudio = true)
            viewModel.showControls()
            hideMpvSurfaceForMusic()
            setOrientation()
            if (pendingStartMinimizedAudio && isReady && mediaLoadJob?.isActive != true) {
              maybeCompleteStartMinimizedAudio()
            }
            try {
              WindowCompat.setDecorFitsSystemWindows(window, false)
              windowInsetsController.apply {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
                show(WindowInsetsCompat.Type.statusBars())
                show(WindowInsetsCompat.Type.navigationBars())
                val lightBars = useLightSystemBarsForAudio()
                isAppearanceLightStatusBars = lightBars
                isAppearanceLightNavigationBars = lightBars
              }
            } catch (e: Exception) {
              Log.e(TAG, "Failed to show system bars for audio playback", e)
            }
          } else {
            restoreMpvSurfaceForVideo()
            if (isVideoAmbientPresentationActive) {
              binding.root.post(::updateVideoAmbientPlayerBounds)
            } else {
              restoreFullSizePlayerBounds()
            }
          }
        }
      }
    }
  }

  /**
   * Initializes the Picture-in-Picture helper.
   */
  private fun setupPipHelper() {
    pipHelper = MPVPipHelper(
      activity = this,
      mpvView = player,
      isAudioPlayer = { viewModel.isAudioOnly.value || isCurrentMediaKnownAudio() },
      isVideoLoaded = { isReady || isNativeEngineActive() },
      isNativeEngine = { isNativeEngineActive() },
      isPlaying = { if (isNativeEngineActive()) nativeEngineOrNull()?.currentPlayer?.isPlaying == true else PlaybackSession.getPropertyBoolean("pause") == false },
      onPlay = { if (isNativeEngineActive()) nativeEngineOrNull()?.setPlaying(true) else PlaybackSession.setPropertyBoolean("pause", false) },
      onPause = { if (isNativeEngineActive()) nativeEngineOrNull()?.setPlaying(false) else PlaybackSession.setPropertyBoolean("pause", true) },
      onSeekBy = { offsetMs -> if (isNativeEngineActive()) nativeEngineOrNull()?.seekBy(offsetMs) else PlaybackSession.command("seek", (offsetMs / 1000L).toString(), resolveSeekMode(playerPreferences)) },
      onClose = { if (isNativeEngineActive()) nativeEngineOrNull()?.setPlaying(false) },
      nativeVideoSize = {
        (nativeEngineOrNull()?.snapshot?.value?.videoWidth ?: 0) to
          (nativeEngineOrNull()?.snapshot?.value?.videoHeight ?: 0)
      },
    )
  }

  private fun setupCastPlayback() {
    castPlaybackController =
      CastPlaybackController(
        activity = this,
        currentMedia = ::currentCastMediaSnapshot,
        pauseLocal = {
          if (isNativeEngineActive()) nativeEngineOrNull()?.setPlaying(false) else viewModel.pause()
        },
        restoreLocal = { positionMs, play ->
          if (!isFinishing && !isDestroyed) {
            if (isNativeEngineActive()) {
              nativeEngineOrNull()?.seekTo(positionMs)
              nativeEngineOrNull()?.setPlaying(play)
            } else {
              viewModel.seekTo((positionMs / 1000L).toInt().coerceAtLeast(0))
              if (play) viewModel.unpause() else viewModel.pause()
            }
          }
        },
        notifyUser = viewModel::showToast,
      )
    castPlaybackController.start()
  }

  private fun currentCastMediaSnapshot(): CastMediaSnapshot? {
    if (isNativeEngineActive()) {
      val nativeMediaItem = nativeEngineOrNull()?.currentPlayer?.currentMediaItem ?: return null
      val nativeUri = nativeMediaItem.localConfiguration?.uri ?: return null
      val nativeScheme = nativeUri.scheme?.lowercase()
      if (nativeScheme !in setOf("http", "https", "content", "file")) return null
      return CastMediaSnapshot(
        source = nativeUri,
        title = getPreferredCurrentTitle().ifBlank { fileName.ifBlank { nativeUri.lastPathSegment.orEmpty() } },
        mimeType = nativeMediaItem.localConfiguration?.mimeType ?: contentResolver.getType(nativeUri),
        durationMs = nativeEngineOrNull()?.snapshot?.value?.durationMs ?: 0L,
        positionMs = nativeEngineOrNull()?.snapshot?.value?.positionMs ?: 0L,
        isPlaying = nativeEngineOrNull()?.currentPlayer?.isPlaying == true,
      )
    }
    if (!isReady || fileName.isBlank()) return null
    val source =
      sequenceOf(
        currentPlayableUri,
        runCatching { PlaybackSession.getPropertyString("path") }.getOrNull(),
        intent?.dataString,
      ).filterNotNull()
        .filter { it.isNotBlank() }
        .map { sourceText ->
          val parsed = Uri.parse(sourceText)
          if (parsed.scheme.isNullOrBlank()) Uri.fromFile(File(sourceText)) else parsed
        }.firstOrNull { uri ->
          when (uri.scheme?.lowercase()) {
            "content", "file" -> true
            "http", "https" -> uri.host !in setOf("127.0.0.1", "localhost", "0.0.0.0")
            else -> false
          }
        } ?: return null
    return CastMediaSnapshot(
      source = source,
      title = getPreferredCurrentTitle().ifBlank { fileName },
      mimeType = intent?.type ?: runCatching { contentResolver.getType(source) }.getOrNull(),
      durationMs = ((PlaybackSession.getPropertyDouble("duration") ?: 0.0) * 1000.0).toLong(),
      positionMs = ((PlaybackSession.getPropertyDouble("time-pos") ?: 0.0) * 1000.0).toLong(),
      isPlaying = PlaybackSession.getPropertyBoolean("pause") == false,
    )
  }

  private fun setupAudio() {
    audioPreferences.audioChannels.get().let {
      runCatching {
        if (it == AudioChannels.ReverseStereo) {
          PlaybackSession.setPropertyString(AudioChannels.AutoSafe.property, AudioChannels.AutoSafe.value)
        } else {
          PlaybackSession.setPropertyString(it.property, it.value)
        }
      }.onFailure { e ->
        Log.e(TAG, "Error setting audio channels: ${it.property}=${it.value}", e)
      }
    }

    if (audioFocusRequest == null) {
      audioFocusRequest =
        AudioFocusRequest
          .Builder(AudioManager.AUDIOFOCUS_GAIN)
          .setAudioAttributes(
            AudioAttributes
              .Builder()
              .setUsage(AudioAttributes.USAGE_MEDIA)
              .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
              .build(),
          ).setOnAudioFocusChangeListener(audioFocusChangeListener)
          .setAcceptsDelayedFocusGain(true)
          .setWillPauseWhenDucked(true)
          .build()
    }
    // Reopening an existing session: the detached service already owns focus and playback is
    // ongoing. Requesting focus here would steal it from the service and make it pause, so the
    // foreground Activity re-acquires focus from onStart() after the service is torn down.
    val reattachingSession = reusingPlaybackSessionOnLaunch
    if (!serviceBound && !reattachingSession) {
      requestAudioFocus()
    }
  }

  /**
   * @return true if audio focus was granted immediately, false otherwise
   */
  override fun requestAudioFocus(): Boolean {
    if (holdsAudioFocus) return true
    if (audioFocusRequestActive) {
      playbackDelayedForAudioFocus = true
      return false
    }
    val req = audioFocusRequest ?: return false
    audioFocusRequestSubmitted = true
    val result = audioManager.requestAudioFocus(req)
    return when (result) {
      AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> {
        audioFocusRequestActive = true
        holdsAudioFocus = true
        playbackDelayedForAudioFocus = false
        resumeOnAudioFocusGain = false
        true
      }

      AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> {
        audioFocusRequestActive = true
        holdsAudioFocus = false
        playbackDelayedForAudioFocus = true
        false
      }

      else -> {
        audioFocusRequestActive = false
        holdsAudioFocus = false
        playbackDelayedForAudioFocus = false
        resumeOnAudioFocusGain = false
        false
      }
    }
  }

  override fun currentMediaLookupHint(): String? = currentPlayableUri ?: intent?.dataString

  override fun currentOriginalSourceUrl(): String? =
    PlaybackSession.queue.value.currentItem?.originalUri?.takeIf { it.isNotBlank() }
      ?: currentMediaLookupHint()

  override fun currentPlayerLookupHints(): PlayerLookupHints =
    PlayerLookupHints(
      canonicalTitle = intent?.getStringExtra("introdb_title"),
      imdbId = intent?.getStringExtra("introdb_imdb_id"),
      tmdbId =
        intent
          ?.getIntExtra("introdb_tmdb_id", -1)
          ?.takeIf { it > 0 },
      mediaType = intent?.getStringExtra("introdb_media_type"),
      season =
        intent
          ?.getIntExtra("introdb_season", -1)
          ?.takeIf { it > 0 },
      episode =
        intent
          ?.getIntExtra("introdb_episode", -1)
          ?.takeIf { it > 0 },
    )

  override fun onUserLeaveHint() {
    super.onUserLeaveHint()
    // Enter PiP when Home sends the Activity away. A failed request is intentionally left to
    // onStop(), which can still perform the configured background-playback fallback.
    if (shouldEnterPipOnNavigation()) {
      enterPipModeSmoothly()
    }
  }

  private fun shouldEnterPipOnNavigation(): Boolean =
    PlayerLifecyclePolicy.shouldEnterPipOnNavigation(
      autoPipEnabled = playerPreferences.autoPiPOnNavigation.get(),
      mediaReady = isReady,
      isAudioMedia = viewModel.isAudioOnly.value || isCurrentMediaKnownAudio(),
      isActivityUnavailable = isFinishing || isDestroyed || isUserFinishing,
      isAlreadyInPip = isInPictureInPictureMode,
    )

  override fun onWindowFocusChanged(hasFocus: Boolean) {
    super.onWindowFocusChanged(hasFocus)
    if (hasFocus && !isInPictureInPictureMode) completePipExpansion()
    if (!hasFocus) {
      cancelSystemBarsAutoHide()
      return
    }

    if (shouldAutoHideSystemBars()) {
      scheduleSystemBarsAutoHide(delayMs = 250L)
    }
  }

  override fun onSaveInstanceState(outState: Bundle) {
    if (!ownsPlaybackSession()) {
      super.onSaveInstanceState(outState)
      return
    }
    val queueState = PlaybackSession.queue.value
    val currentItem = queueState.currentItem.takeUnless { isNativeEngineActive() }
    val index = queueState.currentIndex.takeIf { currentItem != null && it >= 0 } ?: playlistIndex
    val originalUri = currentItem?.originalUri ?: playlist.getOrNull(index)?.toString() ?: currentPlayableUri
    val stableId = currentItem?.stableId ?: mediaIdentifier.takeIf { it.isNotBlank() }
    if (index >= 0 && (!stableId.isNullOrBlank() || !originalUri.isNullOrBlank())) {
      outState.putInt(STATE_PLAYLIST_INDEX, index)
      outState.putString(STATE_PLAYLIST_STABLE_ID, stableId)
      outState.putString(STATE_PLAYLIST_ORIGINAL_URI, originalUri)
    }
    pendingInterpolationRestore?.positionSeconds?.let { position ->
      outState.putDouble(STATE_INTERPOLATION_POSITION, position)
      outState.putBoolean(STATE_INTERPOLATION_PAUSED, pendingInterpolationRestore?.paused == true)
      outState.putString(STATE_INTERPOLATION_MEDIA_ID, pendingInterpolationEngine?.first)
      outState.putString(STATE_INTERPOLATION_ENGINE, pendingInterpolationEngine?.second?.name)
    }
    super.onSaveInstanceState(outState)
  }

  override fun onDestroy() {
    Log.d(TAG, "PlayerActivity onDestroy")
    app.infinity.mpvz.ui.player.screenshot.ScreenshotSaver.nativeSurfaceProvider = null
    app.infinity.mpvz.ui.player.screenshot.ScreenshotSaver.nativeSubtitleViewProvider = null
    app.infinity.mpvz.ui.player.screenshot.ScreenshotSaver.nativeLibassOverlayProvider = null
    nativeVideoSurfaceCallback?.let { callback ->
      nativeVideoSurfaceCallbackView?.holder?.removeCallback(callback)
    }
    nativeVideoSurfaceCallback = null
    nativeVideoSurfaceCallbackView = null
    mpvAssetPreparationGeneration.incrementAndGet()
    mpvScriptAssetGeneration.incrementAndGet()
    subtitleFontAssetGeneration.incrementAndGet()
    mpvCorePreparationJob?.cancel()
    mpvAssetPreparationJob?.cancel()
    if (activeNativeCloseActivity?.get() === this) activeNativeCloseActivity = null
    val ownsPlaybackSession = ownsPlaybackSession()
    val playbackWasInitialized = mpvInitialized
    val nativeWasActive =
      activeEngineMode == PlaybackEngineMode.NATIVE &&
        (nativeEngineOrNull()?.currentPlayer?.currentMediaItem != null ||
          nativeEngineOrNull()?.currentPlayer?.isPlaying == true ||
          nativeEngineOrNull()?.snapshot?.value?.isReady == true)
    if (ownsPlaybackSession && (playbackWasInitialized || nativeWasActive) && wasInPipMode && !isChangingConfigurations) {
      commitPipDismissal()
    }
    val pipDismissalCommitted = handledPipDismissal
    pendingPipExitResolution = false
    if (AudioFocusRegistrationPolicy.releaseOnDestroy(isChangingConfigurations, holdsAudioFocus)) {
      releaseAudioFocusRegistration()
    }
    val keepBackgroundPlaybackAlive =
      ownsPlaybackSession && !pipDismissalCommitted && PlayerLifecyclePolicy.shouldKeepBackgroundPlaybackAliveOnDestroy(
        backgroundPlaybackEnabled = (playbackWasInitialized || nativeWasActive) && isBackgroundPlaybackEnabled(),
        backgroundPlaybackSessionActive = isBackgroundPlaybackSessionActive,
        miniPlayerHandoff = (playbackWasInitialized || nativeWasActive) && miniPlayerHandoffRequested,
      )
    val failedPromotionIdentity =
      if (keepBackgroundPlaybackAlive) MediaPlaybackService.notifyPlayerActivityRelinquishedPlayback() else null
    if (failedPromotionIdentity != null) {
      val stoppedCurrentSession = PlaybackSession.stopIfCurrentIdentity(failedPromotionIdentity) {
        runCatching { torrentStreamingEngine.stopStream() }
          .onFailure { error -> Log.e(TAG, "Error stopping torrent stream after failed service promotion", error) }
      }
      if (stoppedCurrentSession) {
        Log.w(TAG, "Stopped the relinquished session after its failed foreground service was destroyed")
      } else {
        Log.w(TAG, "Skipped failed-promotion cleanup because the active playback identity changed")
      }
    }


    runCatching {
      mediaLoadJob?.cancel()
      cancelPlaybackLoadRecovery()
      if (::castPlaybackController.isInitialized) castPlaybackController.release()
      cancelSystemBarsAutoHide()
      val cleanupNativeEngine = nativeEngineForCleanup()
      if ((playbackWasInitialized || nativeWasActive) && ownsPlaybackSession) {
        saveVideoPlaybackState(fileName, immediate = true)
      }
      val keepDetachedServiceAlive = keepBackgroundPlaybackAlive && !nativeWasActive
      if (!keepBackgroundPlaybackAlive && nativeWasActive) {
        captureActiveJellyfinPosition()
        cleanupNativeEngine?.setPlaying(false)
        cleanupNativeEngine?.stop()
        MediaPlaybackService.setNativeRendererOwnership(false)
      }
      MediaPlaybackService.registerNativeController(null)
      cleanupNativeEngine?.onEnded = null
      cleanupNativeEngine?.onPlaybackError = null
      cleanupNativeEngine?.release()
      if (playbackWasInitialized && ownsPlaybackSession && !keepDetachedServiceAlive) {
        reportJellyfinStop()
      }

      if (((isUserFinishing || isFinishing) || nativeWasActive) && !keepDetachedServiceAlive) {
        if (serviceBound) {
          runCatching { unbindService(serviceConnection) }
          serviceBound = false
        }
        if (ownsPlaybackSession || nativeWasActive) stopService(Intent(this, MediaPlaybackService::class.java))
        mediaPlaybackService = null
      } else if (keepDetachedServiceAlive && serviceBound) {
        // Unbind but keep the service running for background audio
        runCatching { unbindService(serviceConnection) }
        serviceBound = false
        mediaPlaybackService = null
      }

      // Release the Activity's focus before the service requests it for detached playback.
      // Otherwise the Activity's focus listener would receive LOSS and pause playback just as
      // the user minimizes into the Mini Player.
      cleanupAudio()
      if (ownsPlaybackSession && keepDetachedServiceAlive) {
        MediaPlaybackService.takeAudioOwnershipForDetachedPlayback()
      }
      cleanupReceivers()
      releaseMediaSession()
      if (ownsPlaybackSession && !keepBackgroundPlaybackAlive && !torrentPickerHandoff) {
        torrentStreamingEngine.stopStream()
      }
    }.onFailure { e ->
      Log.e(TAG, "Error during onDestroy", e)
    }

    super.onDestroy()

    // The core remains alive throughout Android/ViewModel/window cleanup. Only after super returns
    // do we detach the renderer and enqueue native destruction on the dedicated worker.
    runCatching { cleanupMPV(keepBackgroundPlaybackAlive, ownsPlaybackSession, pipDismissalCommitted) }
      .onFailure { e -> Log.e(TAG, "Error during MPV teardown", e) }
    if (viewModelHostAttached) {
      viewModel.detachHost(this)
      viewModelHostAttached = false
    }
  }

  private fun cleanupMPV(
    keepBackgroundPlaybackAlive: Boolean,
    ownsPlaybackSession: Boolean,
    pipDismissalCommitted: Boolean,
  ) {
    if (!mpvInitialized) return

    player.isExiting = true
    mpvInitialized = false
    player.onSurfaceReady = null
    intentSubtitleJob?.cancel()
    videoParamRefreshJob?.cancel()
    backgroundServiceSyncJob?.cancel()
    backgroundHandoffJob?.cancel()
    deferredFontSyncJob?.cancel()
    deferredMpvAssetSyncJob?.cancel()
    mediaLoadJob?.cancel()
    cancelPlaybackLoadRecovery()
    eofAdvanceJob?.cancel()
    resumeAfterUnlockJob?.cancel()
    runCatching { PlaybackSession.removeObserver(playerObserver) }
      .onFailure { e -> Log.e(TAG, "Error removing MPV observer", e) }

    runCatching { player.releaseSurface() }
      .onFailure { e -> Log.e(TAG, "Error releasing MPV surface", e) }

    if (!ownsPlaybackSession) {
      Log.d(TAG, "Skipping shared MPV teardown from a superseded PlayerActivity")
      return
    }

    if (!keepBackgroundPlaybackAlive) {
      viewModel.onMpvCoreStopping()
      MediaPlaybackService.prepareForMpvShutdown()
      if (!pipDismissalCommitted) {
        endBackgroundPlayback()
        PlaybackSession.stop(clearQueue = true)
      }
    } else {
      PlaybackSession.markBackground()
    }
  }

  private fun observePlaybackSessionQueue() {
    lifecycleScope.launch {
      repeatOnLifecycle(Lifecycle.State.STARTED) {
        PlaybackSession.queue
          .collect { queueState ->
            val index = queueState.currentIndex
            val item = queueState.currentItem
            val queueChanged =
              playlist.size != queueState.items.size ||
                playlist.indices.any { position ->
                  playlist[position].toString() != PlaybackUriPolicy.playableUriString(queueState.items[position].originalUri)
                }
            if (queueChanged) {
              syncPlaylistFromSession(queueState)
              viewModel.refreshPlaylistItems()
            }
            if (item == null || index < 0 || index == playlistIndex) return@collect

            playlistIndex = index
            networkPlaylistConnectionId = item.networkSource?.connectionId ?: -1L
            fileName = item.title?.takeIf { it.isNotBlank() } ?: getFileNameFromUri(PlaybackUriPolicy.playableUri(item.originalUri))
            legacyMediaIdentifier = PlaybackIdentity.forUri(item.originalUri)
            mediaIdentifier = item.stableId
            currentPlayableUri = item.playableUri
            isReady = false
            viewModel.onVideoLoadStarted()
            viewModel.calculateVideoHash(PlaybackUriPolicy.playableUri(item.originalUri))
          }
      }
    }
  }

  private fun syncPlaylistFromSession(queueState: PlaybackQueueState = PlaybackSession.queue.value) {
    val queueItems = queueState.items
    playlist = queueItems.map { item -> PlaybackUriPolicy.playableUri(item.originalUri) }
    playlistWindowOffset = 0
    playlistTotalCount = playlist.size
    networkPlaylistPaths = queueItems.map { item -> item.networkSource?.relativePath.orEmpty() }
    networkPlaylistTitles = queueItems.map { item -> item.title.orEmpty() }
    networkPlaylistArtworkUrls = queueItems.map { item -> item.artworkUri.orEmpty() }
    networkPlaylistHeaders = queueItems.map(PlaybackItem::headers)
    networkPlaylistConnectionId = queueState.currentItem?.networkSource?.connectionId ?: -1L
    isM3uPlaylist = queueState.isM3u

    if (playlistItems.isNotEmpty()) {
      val databaseItemsStillAligned =
        playlistItems.size == queueItems.size &&
          playlistItems.indices.all { index -> playlistItems[index].id == queueItems[index].playlistItemId }
      if (!databaseItemsStillAligned) {
        playlistItems = emptyList()
        playlistEntity = null
        playlistId = null
      }
    }
  }

  private fun observeTorrentStreamingState() {
    lifecycleScope.launch {
      repeatOnLifecycle(Lifecycle.State.STARTED) {
        torrentStreamingEngine.state.collect { state ->
          viewModel.updateTorrentState(state)
        }
      }
    }
  }

  override fun abandonAudioFocus() {
    resumeOnAudioFocusGain = false
    playbackDelayedForAudioFocus = false
    restoreDuckedAudioVolume()
    releaseAudioFocusRegistration()
  }

  /**
   * Removes this Activity's request from AudioManager without touching playback. Called from
   * [abandonAudioFocus] and unconditionally from onDestroy, including the keep-alive Mini Player
   * handoff, where cleanupAudio() does not run. The service owns its own focus request, so this
   * never takes focus away from it.
   */
  private fun releaseAudioFocusRegistration() {
    if (AudioFocusRegistrationPolicy.mustAbandon(audioFocusRequestSubmitted)) {
      audioFocusRequest?.let { req -> runCatching { audioManager.abandonAudioFocusRequest(req) } }
    }
    audioFocusRequestSubmitted = false
    audioFocusRequestActive = false
    holdsAudioFocus = false
  }

  private fun setPlaybackVolumeForEngine(
    engine: PlaybackEngineMode,
    volume: Double,
  ) {
    if (engine == PlaybackEngineMode.NATIVE) {
      nativeEngineOrNull()?.currentPlayer?.volume = volume.toFloat()
    } else {
      PlaybackSession.setPropertyDouble("volume", volume)
    }
  }

  private fun restoreDuckedAudioVolume() {
    volumeBeforeAudioFocusDuck?.let { volume ->
      setPlaybackVolumeForEngine(volumeBeforeAudioFocusDuckEngine ?: activeEngineMode, volume)
    }
    volumeBeforeAudioFocusDuck = null
    volumeBeforeAudioFocusDuckEngine = null
  }

  private fun cleanupAudio() {
    abandonAudioFocus()
  }

  /**
   * Freeze playback and mute native audio at the moment a real player close is committed.
   *
   * A successful background/Mini Player handoff sets [isBackgroundPlaybackSessionActive]
   * before calling [finish], so that ownership state — not a preference toggle — is the
   * authoritative signal that audio is intentionally allowed to survive Activity teardown.
   * This also covers failed handoffs: if Mini Player/background playback was requested but
   * could not start, the session is not active and the close is silenced immediately.
   */
  private fun silenceAudioOnClose() {
    if (isBackgroundPlaybackSessionActive) return
    val nativeActive =
      activeEngineMode == PlaybackEngineMode.NATIVE ||
        decoderPreferences.playbackEngine.get() == PlaybackEngineMode.NATIVE
    if (!mpvInitialized && !nativeActive) return
    if (nativeActive) {
      // finish()/PiP dismissal run before onPause. Native.stop() clears the MediaItem and
      // resets its clock, so the immutable snapshot must be captured at this close boundary.
      if (ownsPlaybackSession() && activeEngineMode == PlaybackEngineMode.NATIVE &&
        nativeEngineOrNull()?.currentPlayer?.currentMediaItem != null && fileName.isNotBlank()
      ) {
        saveVideoPlaybackState(fileName, immediate = true)
      }
      captureActiveJellyfinPosition()
      nativeEngineOrNull()?.setPlaying(false)
      nativeEngineOrNull()?.stop()
    }
    // Pause synchronously to freeze the resume position at the close boundary. Muting as well
    // prevents Android AudioTrack/libmpv buffers from draining a short audible tail afterward.
    PlaybackSession.setPropertyBoolean("pause", true)
    PlaybackSession.muteForTeardown()
  }

  private fun cleanupReceivers() {
    if (noisyReceiverRegistered) {
      runCatching {
        unregisterReceiver(noisyReceiver)
        noisyReceiverRegistered = false
      }
    }

    if (screenStateReceiverRegistered) {
      runCatching {
        unregisterReceiver(screenStateReceiver)
        screenStateReceiverRegistered = false
      }
    }
  }

  private fun registerScreenStateReceiver() {
    if (screenStateReceiverRegistered) return

    runCatching {
      val filter =
        IntentFilter().apply {
          addAction(Intent.ACTION_SCREEN_OFF)
          addAction(Intent.ACTION_SCREEN_ON)
          addAction(Intent.ACTION_USER_PRESENT)
        }
      ContextCompat.registerReceiver(this, screenStateReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
      screenStateReceiverRegistered = true
    }.onFailure { e ->
      Log.e(TAG, "Error registering screen state receiver", e)
    }
  }

  override fun onPause() {
    if ((!mpvInitialized && !isNativeEngineActive()) || !ownsPlaybackSession()) {
      super.onPause()
      return
    }

    runCatching {
      // Permission/system dialogs and orientation changes pause the Activity without actually
      // backgrounding it. Playback ownership changes in onStop, where that distinction is known.
      if (isUserFinishing && !isInPictureInPictureMode && !isBackgroundPlaybackSessionActive) {
        restoreSystemUI()
      }

      captureForegroundResumePosition()
      saveVideoPlaybackState(fileName, immediate = true)
      persistAudioPlaybackSnapshot()
    }.onFailure { e ->
      Log.e(TAG, "Error during onPause", e)
    }

    super.onPause()
  }

  override fun finish() {
    if (!hasActivePlaybackEngine() || !ownsPlaybackSession()) {
      super.finish()
      if (audioMinimizePresentationCompleted) applyMiniPlayerExitTransition()
      return
    }
    runCatching {
      if (wasInPipMode && !isChangingConfigurations) commitPipDismissal()

      // Don't restore UI during normal finish to prevent flickering
      // System will handle UI restoration automatically
      isReady = false

      if (!handledPipDismissal) {
        // Freeze and mute audio before Activity teardown. A completed background/Mini Player
        // handoff is preserved because silenceAudioOnClose() checks actual session ownership.
        silenceAudioOnClose()

        // Clean up service when finishing
        if (!isBackgroundPlaybackSessionActive) {
          endBackgroundPlayback()
        }
      }

      if (!isBackgroundPlaybackSessionActive) {
        reportJellyfinStop()
      }
      setReturnIntent()
    }.onFailure { e ->
      Log.e(TAG, "Error during finish", e)
    }

    super.finish()

    if (isMiniPlayerEnabled() || audioMinimizePresentationCompleted) applyMiniPlayerExitTransition()
  }

  /** Called only after the audio UI's position-preserving visual flight has settled. */
  fun onAudioMinimizePresentationComplete() {
    // Stay translucent: the library is already showing around the landed panel, and
    // going opaque before finish() would flash a black frame over the mini player.
    audioMinimizePresentationCompleted = true
    hideMpvSurfaceAndOverlayForAudioOrMinimize()
  }

  /**
   * Incremented when a landed music minimize did not leave the Activity (Back was consumed by
   * a sheet or panel, or the background handoff failed). AudioPlayerControls grows the page back
   * to full instead of leaving it parked on the mini rect, where it looks frozen.
   */
  val audioMinimizeAbortRequest = androidx.compose.runtime.mutableIntStateOf(0)

  private fun abortLandedAudioMinimize() {
    if (!audioMinimizePresentationCompleted || isFinishing || isDestroyed) return
    audioMinimizePresentationCompleted = false
    audioMinimizeAbortRequest.intValue++
  }

  /**
   * Opened from the browser mini player: incremented so AudioPlayerControls can run the
   * mini-to-full expansion. Only set when the translucent window was actually granted.
   */
  private var pendingStartMinimizedAudio: Boolean = false
  private var minimizedVisibilityRecoveryJob: Job? = null
  private var startedMinimizedAudio: Boolean = false
  val audioOpenFromMiniRequest = androidx.compose.runtime.mutableIntStateOf(0)
  private var audioWindowBackground: android.graphics.drawable.Drawable? = null
  // player_layout's root paints opaque black for video. A translucent window alone does not
  // show the library through it, so the first music minimize showed black behind the page.
  private var audioRootBackground: android.graphics.drawable.Drawable? = null
  private var audioRootBackgroundCleared = false
  private var audioWindowTranslucent = false

  private fun requestAudioOpenFromMini(launchIntent: Intent?) {
    if (launchIntent?.getBooleanExtra("open_from_mini_player", false) != true) return
    if (!launchIntent.getBooleanExtra("is_audio", false)) return
    if (setAudioTransitionTranslucent(true, launchIntent = launchIntent)) {
      audioOpenFromMiniRequest.intValue++
    }
  }

  /**
   * Audio-only: makes the window see-through for the Mornye-style handoff so the library
   * shows around the moving panel. Public API 30+ only; returns false when unavailable,
   * and callers then use the plain slide fallback. Never used for video.
   */
  fun setAudioTransitionTranslucent(enabled: Boolean, launchIntent: Intent? = null): Boolean {
    // Turning translucency off must always be allowed: by then the item may already be a video.
    if (enabled && !MusicMinimizeTransitionPolicy.shouldTranslucent(
        isAudio = isCurrentPlaybackAudio() || launchIntent?.getBooleanExtra("is_audio", false) == true,
        api = Build.VERSION.SDK_INT,
      )) return false
    if (enabled == audioWindowTranslucent) return true
    return runCatching {
      if (enabled) {
        if (audioWindowBackground == null) audioWindowBackground = window.decorView.background
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
      }
      val success = setTranslucent(enabled)
      if (!enabled || !success) {
        audioWindowBackground?.let { window.setBackgroundDrawable(it) }
      }
      setPlayerRootSeeThrough(enabled && success)
      audioWindowTranslucent = enabled && success
      success
    }.onFailure { Log.d(TAG, "Audio translucency transition unavailable", it) }.getOrDefault(false)
  }

  /**
   * Clears (or restores) the player root's opaque video background together with window
   * translucency, so the area the music page uncovers shows the library underneath.
   */
  private fun setPlayerRootSeeThrough(seeThrough: Boolean) {
    val root = binding.root
    when (MusicMinimizeTransitionPolicy.rootBackgroundAction(seeThrough, audioRootBackgroundCleared)) {
      MusicMinimizeTransitionPolicy.RootBackgroundAction.Clear -> {
        audioRootBackground = root.background
        root.background = null
        audioRootBackgroundCleared = true
      }
      MusicMinimizeTransitionPolicy.RootBackgroundAction.Restore -> {
        root.background = audioRootBackground
        audioRootBackground = null
        audioRootBackgroundCleared = false
      }
      MusicMinimizeTransitionPolicy.RootBackgroundAction.Keep -> Unit
    }
  }

  private fun applyMiniPlayerExitTransition() {
    // Do not slide the window again after Compose already landed the audio panel on the
    // mini player; other mini-player exits keep the existing slide.
    val exitAnimation = if (audioMinimizePresentationCompleted) 0 else R.anim.slide_out_down
    audioMinimizePresentationCompleted = false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, exitAnimation)
    } else {
      @Suppress("DEPRECATION")
      overridePendingTransition(0, exitAnimation)
    }
  }

  override fun finishAndRemoveTask() {
    if (!hasActivePlaybackEngine() || !ownsPlaybackSession()) {
      super.finishAndRemoveTask()
      return
    }
    runCatching {
      if (wasInPipMode && !isChangingConfigurations) commitPipDismissal()

      // Don't restore UI during normal finish to prevent flickering
      // System will handle UI restoration automatically
      isReady = false
      isUserFinishing = true

      if (!handledPipDismissal) {
        // Freeze and mute audio before Activity teardown. A completed background/Mini Player
        // handoff is preserved because silenceAudioOnClose() checks actual session ownership.
        silenceAudioOnClose()

        // Clean up service when finishing
        if (!isBackgroundPlaybackSessionActive) {
          endBackgroundPlayback()
        }
      }

      reportJellyfinStop()
      setReturnIntent()
    }.onFailure { e ->
      Log.e(TAG, "Error during finishAndRemoveTask", e)
    }

    super.finishAndRemoveTask()
  }

  override fun onStop() {
    if (!playerInitializationComplete) stoppedBeforePlayerReady = true
    if (viewModelHostAttached) viewModel.setAmbientLifecycleActive(false)
    if (isVideoAmbientPresentationActive) setVideoAmbientPresentationActive(false)
    if (!ownsPlaybackSession()) {
      cleanupReceivers()
      if (::pipHelper.isInitialized) runCatching { pipHelper.onStop() }
      super.onStop()
      return
    }
    wasStoppedInBackground = !isUserFinishing && !isFinishing && !isInPictureInPictureMode && !isBackgroundPlaybackSessionActive
    // Leaving the foreground revokes auto-resume for every in-flight or queued load. A later
    // foreground return renews it through restoreForegroundVideoAndAmbientIfUnlocked(). Keep the
    // pending flags while a rebuild still waits for its surface so that callback can decide.
    autoResumeRevokedForCurrentLoad = true
    if (!pendingRendererRebuildAfterBackground) {
      pendingAutoResumeForCurrentLoad = false
      pendingAutoResumeAfterBackgroundRebuild = false
      pendingAutoResumePlaybackAfterRebuild = false
      pendingAutoResumeAfterRebuild = false
      pendingAutoResumePlayback = false
      pendingAutoResumeAfterLongBackground = false
      pendingAutoResumeMediaIdentifier = null
    }
    MediaPlaybackService.activityForeground = false
    playerStoppedAtElapsedRealtime = android.os.SystemClock.elapsedRealtime()
    runCatching {
      captureForegroundResumePosition()
      pipHelper.onStop()
      if (isNativeEngineActive() && fileName.isNotBlank()) {
        saveVideoPlaybackState(fileName, immediate = true)
      }
      if (!mpvInitialized && !isNativeEngineActive()) return@runCatching

      if (noisyReceiverRegistered) {
        unregisterReceiver(noisyReceiver)
        noisyReceiverRegistered = false
      }

      // Unregister the screen-state receiver while stopped so the Activity
      // is not woken by ACTION_SCREEN_OFF / ACTION_USER_PRESENT while in
      // the background. It is re-registered in onStart(). See issue 2.3.
      if (screenStateReceiverRegistered) {
        unregisterReceiver(screenStateReceiver)
        screenStateReceiverRegistered = false
      }

      if (
        PlayerLifecyclePolicy.shouldStartBackgroundPlaybackOnStop(
          backgroundPlaybackEnabled = isBackgroundPlaybackEnabled(),
          backgroundPlaybackSessionActive = isBackgroundPlaybackSessionActive,
          isUserFinishing = isUserFinishing,
          isFinishing = isFinishing,
        isInPictureInPictureMode = isInPictureInPictureMode,
          isScreenOffOrLocked = isDeviceScreenOffOrLocked(),
        )
      ) {
        if (startBackgroundPlayback(allowUserPrompt = false) == BackgroundPlaybackStartResult.Started) {
          isBackgroundPlaybackSessionActive = true
          wasStoppedInBackground = false
          // PiP still owns a visible MPV surface. Disabling vid here is appropriate for
          // audio/background playback, but makes the PiP window black while audio continues.
          if (!isInPictureInPictureMode) {
            hideMpvSurfaceAndOverlayForAudioOrMinimize()
            disableVideoForBackground()
          }
        } else {
          rememberResumeAfterUnlockBeforeForcedPause()
          pauseActiveEngine()
        }
        return@runCatching
      }

      if (isDeviceScreenOffOrLocked() && !isBackgroundPlaybackEnabled()) {
        rememberResumeAfterUnlockBeforeForcedPause()
        pauseActiveEngine()
      } else if (!isBackgroundPlaybackSessionActive && (isUserFinishing || isFinishing)) {
        pauseActiveEngine()
      } else if (isBackgroundPlaybackSessionActive && !isInBackgroundPlayback && !isInPictureInPictureMode) {
        hideMpvSurfaceAndOverlayForAudioOrMinimize()
        disableVideoForBackground()
      }
    }.onFailure { e ->
      Log.e(TAG, "Error during onStop", e)
    }

    super.onStop()
  }

  private fun handlePipDismissed() {
    if (!commitPipDismissal()) return
    if (!isFinishing && !isDestroyed) {
      finish()
    }
  }

  private fun hasActivePlaybackEngine(): Boolean =
    mpvInitialized ||
      (activeEngineMode == PlaybackEngineMode.NATIVE &&
        (nativeEngineOrNull()?.currentPlayer?.currentMediaItem != null ||
          nativeEngineOrNull()?.currentPlayer?.isPlaying == true ||
          nativeEngineOrNull()?.snapshot?.value?.isReady == true))

  private fun commitPipDismissal(): Boolean {
    val nativePlaybackActive =
      activeEngineMode == PlaybackEngineMode.NATIVE &&
        (nativeEngineOrNull()?.currentPlayer?.currentMediaItem != null ||
          nativeEngineOrNull()?.currentPlayer?.isPlaying == true ||
          nativeEngineOrNull()?.snapshot?.value?.isReady == true)
    if (handledPipDismissal || (!mpvInitialized && !nativePlaybackActive)) return false
    if (!ownsPlaybackSession()) {
      captureActiveJellyfinPosition()
      nativeEngineOrNull()?.setPlaying(false)
      nativeEngineOrNull()?.stop()
      reportJellyfinStop()
      handledPipDismissal = true
      return true
    }

    Log.d(TAG, "PiP dismissed; stopping terminal playback exactly once")
    pendingPipExitResolution = false
    handledPipDismissal = true
    isUserFinishing = true
    isBackgroundPlaybackSessionActive = false
    pendingBackgroundTransition = false
    startedBackgroundForPip = false
    silenceAudioOnClose()
    MediaPlaybackService.stopForTerminalDismissal()
    return true
  }

  private fun schedulePipExitResolution() {
    pendingPipExitResolution = true
    if (isFinishing) {
      handlePipDismissed()
      return
    }
    if (activeEngineMode == PlaybackEngineMode.NATIVE) {
      lifecycleScope.launch {
        delay(500L)
        if (!pendingPipExitResolution) return@launch
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && hasWindowFocus()) {
          completePipExpansion()
        } else {
          handlePipDismissed()
        }
      }
      return
    }
    if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && hasWindowFocus()) {
      completePipExpansion()
      return
    }
    // PiP=false can arrive while the Activity is still stopped during fullscreen expansion.
    // Keep the exit pending until foreground focus confirms expansion or onDestroy confirms close.
  }

  private fun completePipExpansion() {
    if (!pendingPipExitResolution) return
    pendingPipExitResolution = false
    handledPipDismissal = false
    wasInPipMode = false
    if (startedBackgroundForPip) {
      startedBackgroundForPip = false
      endBackgroundPlayback()
    }

    binding.controls.animate().cancel()
    runCatching {
      exitPipUIMode()
      if (ValueAnimator.areAnimatorsEnabled()) {
        binding.controls.alpha = 0f
        binding.controls
          .animate()
          .alpha(1f)
          .setDuration(180L)
          .setInterpolator(PathInterpolator(0.25f, 1f, 0.5f, 1f))
          .start()
      } else {
        binding.controls.alpha = 1f
      }
    }.onFailure { error ->
      Log.e(TAG, "Error restoring the player after PiP expansion", error)
    }
    viewModel.restartAmbientIfActive()
  }

  fun getCurrentPlayableUriForLookup(): String? = currentPlayableUri ?: intent?.dataString

  override fun onStart() {
    super.onStart()
    startInitializedPlayer()
    dispatchPendingInitialMediaLoadIfReady()
  }

  private fun startInitializedPlayer() {
    if ((!mpvInitialized && !isNativeEngineActive()) || !ownsPlaybackSession()) return
    MediaPlaybackService.activityForeground = true

    runCatching {
      setupWindowFlags()
      setupSystemUI()
      if (viewModel.isAudioOnly.value || isCurrentMediaKnownAudio() || hasPreclassifiedMusicLaunch()) {
        hideMpvSurfaceForMusic()
      } else if (!isNativeEngineActive()) {
        restoreMpvSurfaceForVideo()
      }

      // Capture this before ending the service handoff. The service shares the
      // process-wide core, but its teardown can leave the Activity paused after
      // a long background interval. Never resume an item that was already paused.
      val resumeAfterBackgroundHandoff =
        PlayerLifecyclePolicy.shouldResumeAfterBackgroundHandoff(
          backgroundPlaybackSessionActive = isBackgroundPlaybackSessionActive,
          wasPlayingBeforeHandoff =
            if (isNativeEngineActive()) {
              activeEnginePausedState()?.not() ?: (PlaybackSession.getPropertyBoolean("pause") == false)
            } else {
              PlaybackSession.getPropertyBoolean("pause") == false
            },
          isInPictureInPictureMode = isInPictureInPictureMode,
        )
      if (restoreForegroundVideoAndAmbientIfUnlocked()) {
        // Foreground playback owns the session again after unlock or app return.
        if (MediaPlaybackService.isRunning()) endBackgroundPlayback()
        isBackgroundPlaybackSessionActive = false
        // The detached service released focus during the handoff; take it back over so a
        // future focus loss (e.g. a phone call) pauses the now-foreground playback.
        if (resumeAfterBackgroundHandoff) {
          val focusGranted = requestAudioFocus()
          if (isNativeEngineActive()) {
            if (focusGranted) nativeEngineOrNull()?.setPlaying(true)
          } else {
            PlaybackSession.setPropertyBoolean("pause", !focusGranted)
          }
        } else if (activeEnginePausedState() != true) {
          requestAudioFocus()
        }
      }

      if (!noisyReceiverRegistered) {
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        ContextCompat.registerReceiver(this, noisyReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        noisyReceiverRegistered = true
      }

      // Re-register the screen-state receiver when returning to the
      // foreground. It is unregistered in onStop(). See issue 2.3.
      registerScreenStateReceiver()

      applyPlaybackBrightnessPolicy()

      if (!isInPictureInPictureMode) {
        if (!pendingPipExitResolution) wasInPipMode = false
      }
    }.onFailure { e ->
      Log.e(TAG, "Error during onStart", e)
    }
  }

  private fun setupWindowFlags() {
    pipHelper.updatePictureInPictureParams()
    val isAudio = viewModel.isAudioOnly.value || isKnownAudioLaunch(intent) || isCurrentMediaKnownAudio()
    if (isAudio) {
      WindowCompat.setDecorFitsSystemWindows(window, true)
      window.clearFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
      window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
      window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
      return
    }
    WindowCompat.setDecorFitsSystemWindows(window, false)
    window.setFlags(
      WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
      WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
    )
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
  }

  private fun applyWindowHdrColorMode(hdrActive: Boolean) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val desiredMode =
      if (hdrActive) {
        ActivityInfo.COLOR_MODE_HDR
      } else {
        ActivityInfo.COLOR_MODE_DEFAULT
      }
    if (window.colorMode != desiredMode) {
      window.colorMode = desiredMode
    }
  }

  private fun setLayoutInDisplayCutoutModeIfSupported(shortEdges: Boolean) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
    val mode =
      if (shortEdges) {
        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
      } else {
        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
      }
    val attributes = window.attributes
    attributes.layoutInDisplayCutoutMode = mode
    window.attributes = attributes
  }

  private fun setupSystemBarsAutoHide() {
    ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
      handleSystemBarsVisibility(insets)
      binding.player.applyOsdSafeAreaMargins(insets)
      insets
    }
    lifecycleScope.launch {
      playerPreferences.safeAreaWindow.changes().drop(1).collect {
        binding.player.applyOsdSafeAreaMargins(ViewCompat.getRootWindowInsets(binding.root))
      }
    }
    binding.root.post { ViewCompat.requestApplyInsets(binding.root) }
  }

  private fun useLightSystemBarsForAudio(): Boolean =
    when (appearancePreferences.darkMode.get()) {
      app.infinity.mpvz.ui.theme.DarkMode.Light -> true
      app.infinity.mpvz.ui.theme.DarkMode.Dark -> false
      app.infinity.mpvz.ui.theme.DarkMode.System ->
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) !=
          android.content.res.Configuration.UI_MODE_NIGHT_YES
    }

  private fun handleSystemBarsVisibility(insets: WindowInsetsCompat) {
    val isAudio = viewModel.isAudioOnly.value || isKnownAudioLaunch(intent) || isCurrentMediaKnownAudio()
    if (isAudio) {
      cancelSystemBarsAutoHide()
      try {
        windowInsetsController.apply {
          systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
          show(WindowInsetsCompat.Type.statusBars())
          show(WindowInsetsCompat.Type.navigationBars())
          val lightBars = useLightSystemBarsForAudio()
          isAppearanceLightStatusBars = lightBars
          isAppearanceLightNavigationBars = lightBars
        }
      } catch (_: Exception) {
      }
      return
    }

    val systemBarsVisible =
      insets.isVisible(WindowInsetsCompat.Type.statusBars()) ||
        insets.isVisible(WindowInsetsCompat.Type.navigationBars())

    if (systemBarsVisible) {
      scheduleSystemBarsAutoHide()
    } else {
      cancelSystemBarsAutoHide()
    }
  }

  private fun shouldAutoHideSystemBars(): Boolean {
    val isAudio = viewModel.isAudioOnly.value || isKnownAudioLaunch(intent) || isCurrentMediaKnownAudio()
    return !isInPictureInPictureMode &&
      !isAudio &&
      !viewModel.controlsShown.value &&
      viewModel.sheetShown.value == Sheets.None &&
      viewModel.panelShown.value == Panels.None
  }

  private fun scheduleSystemBarsAutoHide(delayMs: Long = 1500L) {
    if (!shouldAutoHideSystemBars()) {
      cancelSystemBarsAutoHide()
      return
    }

    systemBarsAutoHideJob?.cancel()
    systemBarsAutoHideJob =
      lifecycleScope.launch {
        delay(delayMs)
        if (shouldAutoHideSystemBars()) {
          hideSystemBarsForPlayback()
        }
      }
  }

  private fun cancelSystemBarsAutoHide() {
    systemBarsAutoHideJob?.cancel()
    systemBarsAutoHideJob = null
  }

  @Suppress("DEPRECATION")
  private fun hideSystemBarsForPlayback() {
    cancelSystemBarsAutoHide()
    val isAudio = viewModel.isAudioOnly.value || isKnownAudioLaunch(intent) || isCurrentMediaKnownAudio()
    if (isAudio) {
      try {
        WindowCompat.setDecorFitsSystemWindows(window, true)
        window.clearFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
        window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        binding.root.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        windowInsetsController.apply {
          systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
          show(WindowInsetsCompat.Type.statusBars())
          show(WindowInsetsCompat.Type.navigationBars())
          val lightBars = useLightSystemBarsForAudio()
          isAppearanceLightStatusBars = lightBars
          isAppearanceLightNavigationBars = lightBars
        }
      } catch (e: Exception) {
        Log.e(TAG, "Failed to show system bars for audio playback", e)
      }
      return
    }
    try {
      windowInsetsController.apply {
        hide(WindowInsetsCompat.Type.statusBars())
        hide(WindowInsetsCompat.Type.navigationBars())
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
      }
    } catch (e: Exception) {
      Log.e(TAG, "Failed to hide system bars for playback", e)
    }

    binding.root.systemUiVisibility =
      View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
      View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
      View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
      View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
      View.SYSTEM_UI_FLAG_FULLSCREEN or
      View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
      if (playerPreferences.showSystemStatusBar.get()) 0 else View.SYSTEM_UI_FLAG_LOW_PROFILE
  }

  private fun setupSystemUI() {
    val isAudio = viewModel.isAudioOnly.value || isKnownAudioLaunch(intent) || isCurrentMediaKnownAudio()
    setLayoutInDisplayCutoutModeIfSupported(shortEdges = !isAudio)

    // Set status bar color for when it will be shown (with controls)
    applyStatusBarColorIfNeeded()

    // Always start with status bar hidden - it will show when controls are shown
    hideSystemBarsForPlayback()
  }

  @Suppress("DEPRECATION")
  private fun applyStatusBarColorIfNeeded() {
    if (playerPreferences.showSystemStatusBar.get()) {
      window.statusBarColor = android.graphics.Color.parseColor("#80000000")
    }
  }

  private fun restoreSystemUI() {
    cancelSystemBarsAutoHide()

    // Clear flags first for immediate effect
    window.clearFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

    // Set cutout mode before showing bars for smoother transition
    setLayoutInDisplayCutoutModeIfSupported(shortEdges = false)

    // Update window insets configuration
    WindowCompat.setDecorFitsSystemWindows(window, true)

    // Restore default behavior and show bars in one go
    try {
      windowInsetsController.apply {
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
        show(WindowInsetsCompat.Type.systemBars())
        show(WindowInsetsCompat.Type.navigationBars())
      }
    } catch (e: Exception) {
      Log.e(TAG, "Failed to restore system UI insets", e)
    }
  }

  private fun releaseDetachedBackgroundPlaybackBeforeFreshLaunch() {
    val phase = PlaybackSession.state.value.phase
    val preparation =
      PlayerLifecyclePolicy.launchPreparation(
        coreInitialized = PlaybackSession.isInitialized,
        phase = phase,
        attachCurrentMedia =
          hasAttachableNotificationSession() || hasValidSavedPlaybackSession() || hasAttachableAudioSession(),
      )
    reusingPlaybackSessionOnLaunch =
      preparation in
        setOf(
          PlaybackLaunchPreparation.ATTACH_CURRENT_MEDIA,
          PlaybackLaunchPreparation.REPLACE_CURRENT_MEDIA,
          PlaybackLaunchPreparation.WAIT_FOR_STOP,
        )
    if (reusingPlaybackSessionOnLaunch) {
      MediaPlaybackService.prepareForActivityHandoff()
      if (preparation != PlaybackLaunchPreparation.WAIT_FOR_STOP) PlaybackSession.markForeground()
    }
  }

  private fun attachToCurrentPlaybackSessionIfRequested(sourceIntent: Intent = intent): Boolean {
    if (sourceIntent.action != MediaPlaybackService.ACTION_OPEN_PLAYER && !hasAttachableAudioSession(sourceIntent)) return false
    return attachToPlaybackSession(sourceIntent)
  }

  private fun hasAttachableNotificationSession(): Boolean {
    if (intent.action != MediaPlaybackService.ACTION_OPEN_PLAYER) return false
    val state = PlaybackSession.state.value
    return state.currentItem != null &&
      state.phase in setOf(PlaybackPhase.LOADING, PlaybackPhase.READY, PlaybackPhase.BACKGROUND)
  }

  private fun hasAttachableAudioSession(sourceIntent: Intent = intent): Boolean {
    if (sourceIntent.action == MediaPlaybackService.ACTION_OPEN_PLAYER ||
      extractUriFromIntent(sourceIntent) != null ||
      sourceIntent.hasExtra("playlist") ||
      sourceIntent.hasExtra("playlist_id") ||
      sourceIntent.getBooleanExtra(EXTRA_PREPARED_PLAYBACK_QUEUE, false)
    ) {
      return false
    }
    val state = PlaybackSession.state.value
    if (state.phase !in setOf(PlaybackPhase.LOADING, PlaybackPhase.READY, PlaybackPhase.BACKGROUND)) return false
    val item = state.currentItem ?: PlaybackSession.queue.value.currentItem ?: return false
    return item.isDefinitelyAudioOnly() && item.audiobook == null && !item.requiresTorrentResolution()
  }

  // Set when the home-screen widget cold-launches playback; applied once playback restarts.
  private var pendingWidgetMediaAction: String? = null

  private fun consumePendingWidgetMediaAction() {
    val action = pendingWidgetMediaAction ?: return
    pendingWidgetMediaAction = null
    // Values mirror MusicPlayerWidgetProvider.MediaAction names.
    when (action) {
      "PLAY_PAUSE" -> if (PlaybackSession.getPropertyBoolean("pause") == true) viewModel.unpause()
      "NEXT" -> viewModel.handleMediaNext()
      "PREVIOUS" -> viewModel.handleMediaPrevious()
    }
  }

  private fun restoreAudioPlaybackSessionIfNeeded() {
    audioPlaybackSessionAttachableAtLaunch = hasAttachableAudioSession(intent)
    if (audioPlaybackSessionAttachableAtLaunch) return
    val sourceIntent = intent
    if (sourceIntent.action !in setOf(null, Intent.ACTION_MAIN, Intent.ACTION_VIEW) ||
      extractUriFromIntent(sourceIntent) != null ||
      sourceIntent.hasExtra("playlist") ||
      sourceIntent.hasExtra("playlist_id") ||
      sourceIntent.getBooleanExtra(EXTRA_PREPARED_PLAYBACK_QUEUE, false)
    ) {
      return
    }

    val snapshot = AudioPlaybackResumeStore.load(this) ?: return
    val currentItem = snapshot.currentItem ?: return
    restoredAudioPlaybackSnapshot = snapshot
    setIntent(
      Intent(sourceIntent).apply {
        action = Intent.ACTION_VIEW
        // setDataAndType + file:// for raw paths; see AudioResumeLaunch for the two old bugs.
        AudioResumeLaunch.applyTo(this, currentItem.originalUri, currentItem.mimeType)
        putExtra("is_audio", true)
        putExtra("media_library_audio", true)
        putExtra("title", currentItem.title)
        // Restore the last song with its artist and cover, not only its title.
        putExtra("media_artist", currentItem.artist)
        putExtra("media_identifier", currentItem.stableId)
        putExtra("playlist_index", snapshot.queueState.currentIndex)
        currentItem.artworkUri?.takeIf { it.isNotBlank() }?.let { artwork ->
          putStringArrayListExtra("playlist_artwork_urls", arrayListOf(artwork))
        }
        val headerPairs = currentItem.headers.flatMap { (name, value) -> listOf(name, value) }
        if (headerPairs.isNotEmpty()) putExtra("headers", headerPairs.toTypedArray())
        currentItem.networkSource?.let { source ->
          putExtra("network_connection_id", source.connectionId)
          putExtra("network_file_path", source.relativePath)
        }
      },
    )
    Log.i(TAG, "Restoring the last audio item after process recreation")
  }

  private fun restoreAudioPlaybackQueue(snapshot: AudioPlaybackResumeSnapshot) {
    val savedQueue = snapshot.queueState
    val currentItem = savedQueue.currentItem ?: return
    playlistId = null
    playlistItems = emptyList()
    playlistEntity = null
    playlist = savedQueue.items.map { item -> PlaybackUriPolicy.playableUri(item.originalUri) }
    playlistIndex = savedQueue.currentIndex
    playlistWindowOffset = 0
    playlistTotalCount = playlist.size
    isM3uPlaylist = savedQueue.isM3u
    networkPlaylistPaths = savedQueue.items.map { item -> item.networkSource?.relativePath.orEmpty() }
    networkPlaylistTitles = savedQueue.items.map { item -> item.title.orEmpty() }
    networkPlaylistArtworkUrls = savedQueue.items.map { item -> item.artworkUri.orEmpty() }
    networkPlaylistHeaders = savedQueue.items.map(PlaybackItem::headers)
    networkPlaylistConnectionId = currentItem.networkSource?.connectionId ?: -1L
    PlaybackSession.replaceQueue(
      items = savedQueue.items,
      currentIndex = savedQueue.currentIndex,
      isExplicitQueue = savedQueue.isExplicitQueue,
      isM3u = savedQueue.isM3u,
    )
    PlaybackSession.setRepeatMode(savedQueue.repeatMode)
    PlaybackSession.setShuffleEnabled(savedQueue.shuffleEnabled)
    viewModel.refreshPlaylistItems()
    resolveLocalQueueArtwork()
  }

  private fun AudioPlaybackResumeSnapshot.toPositionRestoreOverride() =
    PlaybackPositionRestoreOverride(positionSeconds = positionSeconds, paused = paused)

  private fun persistAudioPlaybackSnapshot() {
    val playbackCapture = PlaybackSession.captureResumeState(fallbackPositionSeconds = 0.0)
    MediaPlaybackService.persistActivityAudioResumeSnapshot(applicationContext, playbackCapture)
  }

  private fun attachToSavedPlaybackSessionIfValid(sourceIntent: Intent = intent): Boolean {
    if (!hasValidSavedPlaybackSession()) return false
    val attached = attachToPlaybackSession(sourceIntent)
    if (attached) pendingSavedPlaylistSelection = null
    return attached
  }

  private fun hasValidSavedPlaybackSession(): Boolean {
    val saved = pendingSavedPlaylistSelection ?: return false
    val state = PlaybackSession.state.value
    // A LOADING session has no verified timeline or decoder yet. Reattaching to it can preserve a
    // permanently stalled load across Activity recreation, which is exactly the black/00:00 state
    // this guard is meant to prevent. READY/BACKGROUND sessions have completed FILE_LOADED and are
    // safe to hand off without reloading.
    if (state.phase !in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND)) return false
    val queue = PlaybackSession.queue.value
    if (queue.currentIndex != saved.index) return false
    val item = queue.currentItem ?: return false
    return saved.stableId == item.stableId || saved.originalUri == item.originalUri
  }

  private fun attachToPlaybackSession(sourceIntent: Intent): Boolean {
    val sessionState = PlaybackSession.state.value
    val currentItem = sessionState.currentItem ?: PlaybackSession.queue.value.currentItem ?: return false
    if (sessionState.phase !in setOf(PlaybackPhase.LOADING, PlaybackPhase.READY, PlaybackPhase.BACKGROUND)) return false

    val queueState = PlaybackSession.queue.value
    playlist = queueState.items.map { item -> PlaybackUriPolicy.playableUri(item.originalUri) }
    playlistIndex = queueState.currentIndex.coerceAtLeast(0)
    playlistWindowOffset = 0
    playlistTotalCount = playlist.size
    networkPlaylistPaths = queueState.items.map { item -> item.networkSource?.relativePath.orEmpty() }
    networkPlaylistTitles = queueState.items.map { item -> item.title.orEmpty() }
    networkPlaylistArtworkUrls = queueState.items.map { item -> item.artworkUri.orEmpty() }
    networkPlaylistHeaders = queueState.items.map(PlaybackItem::headers)
    networkPlaylistConnectionId = currentItem.networkSource?.connectionId ?: -1L

    fileName = currentItem.title?.takeIf { it.isNotBlank() } ?: getFileNameFromUri(PlaybackUriPolicy.playableUri(currentItem.originalUri))
    mediaIdentifier = currentItem.stableId
    currentPlayableUri = currentItem.playableUri
    isReady = sessionState.phase == PlaybackPhase.READY || sessionState.phase == PlaybackPhase.BACKGROUND
    player.isExiting = false
    PlaybackSession.markForeground()

    val mediaIntent =
      Intent(sourceIntent).apply {
        action = Intent.ACTION_VIEW
        // Data and type together: assigning type after data cleared the data.
        AudioResumeLaunch.applyTo(this, currentItem.originalUri, currentItem.mimeType, sourceIntent.type)
        putExtra("title", currentItem.title)
        putExtra("media_identifier", currentItem.stableId)
        putExtra("playlist_index", queueState.currentIndex)
        playlistId?.let { id -> putExtra("playlist_id", id) }
        if (sourceIntent.action == MediaPlaybackService.ACTION_OPEN_PLAYER) {
          putExtra("launch_source", "notification")
        }
        putExtra("internal_launch", true)
        val isAudio =
          sourceIntent.getBooleanExtra("is_audio", false) ||
            sourceIntent.getBooleanExtra("media_library_audio", false) ||
            currentItem.mimeType?.startsWith("audio/") == true ||
            currentItem.isDefinitelyAudioOnly()
        putExtra("is_audio", isAudio)
        putExtra("media_library_audio", isAudio)
        currentItem.networkSource?.let { source ->
          putExtra("network_connection_id", source.connectionId)
          putExtra("network_file_path", source.relativePath)
        }
      }
    setIntent(mediaIntent)

    if (isReady) {
      viewModel.onVideoLoadCompleted()
    } else {
      viewModel.onVideoLoadStarted()
      // Notification re-entry can legitimately attach while mpv is still opening a remote file.
      // Transfer timeout ownership to this Activity so destroying the old screen cannot leave the
      // process-wide session stuck in LOADING forever without a retry or visible failure.
      armPlaybackLoadRecovery(
        PendingMediaLoadRecovery(
          item = currentItem,
          generation = sessionState.generation,
          attempt = 0,
          requestGeneration = mediaRequestGeneration,
        ),
      )
    }
    viewModel.refreshPlaylistItems()
    resolveLocalQueueArtwork()
    syncBackgroundPlaybackService(updateThumbnail = false)
    return true
  }

  /** Restores a process-local queue prepared by an internal browser without Binder-sized arrays. */
  private fun restorePreparedPlaybackQueue(sourceIntent: Intent): Boolean {
    if (!sourceIntent.getBooleanExtra(EXTRA_PREPARED_PLAYBACK_QUEUE, false) ||
      !sourceIntent.getBooleanExtra("internal_launch", false)
    ) {
      return false
    }

    val launch = acceptedPreparedPlaybackLaunch ?: return false
    acceptedPreparedPlaybackLaunch = null
    val requestedIndex = sourceIntent.getIntExtra("playlist_index", launch.currentIndex)
    val stagedCurrentItem = launch.items.getOrNull(requestedIndex) ?: return false
    if (sourceIntent.data?.toString() != stagedCurrentItem.originalUri) return false
    val currentItem =
      mergePlaybackLaunchMetadata(
        item = stagedCurrentItem,
        videoWidth = intentVideoDimension(sourceIntent, "width"),
        videoHeight = intentVideoDimension(sourceIntent, "height"),
        hdrMetadata = intentHdrMetadata(sourceIntent),
      )
    val restoredItems = launch.items.toMutableList().also { it[requestedIndex] = currentItem }

    PlaybackSession.replaceQueue(
      items = restoredItems,
      currentIndex = requestedIndex,
      isExplicitQueue = launch.isExplicitQueue,
      isM3u = launch.isM3u,
    )

    playlistId = null
    playlistItems = emptyList()
    playlistEntity = null
    isM3uPlaylist = launch.isM3u
    playlist = restoredItems.map { item -> PlaybackUriPolicy.playableUri(item.originalUri) }
    playlistIndex = requestedIndex
    playlistWindowOffset = 0
    playlistTotalCount = playlist.size
    networkPlaylistPaths = restoredItems.map { item -> item.networkSource?.relativePath.orEmpty() }
    networkPlaylistTitles = restoredItems.map { item -> item.title.orEmpty() }
    networkPlaylistArtworkUrls = restoredItems.map { item -> item.artworkUri.orEmpty() }
    networkPlaylistHeaders = restoredItems.map(PlaybackItem::headers)
    networkPlaylistConnectionId = currentItem.networkSource?.connectionId ?: -1L
    resolveLocalQueueArtwork()
    return true
  }

  private fun acceptPreparedPlaybackLaunch(sourceIntent: Intent): Boolean {
    acceptedPreparedPlaybackLaunch = null
    if (!sourceIntent.getBooleanExtra(EXTRA_PREPARED_PLAYBACK_QUEUE, false)) return true

    return when (
      val result = PreparedPlaybackLaunchStore.consume(
        sourceIntent.getLongExtra(EXTRA_PREPARED_PLAYBACK_TOKEN, -1L),
      )
    ) {
      is PreparedPlaybackLaunchResult.Accepted -> {
        acceptedPreparedPlaybackLaunch = result.launch
        true
      }
      PreparedPlaybackLaunchResult.Missing -> true
      PreparedPlaybackLaunchResult.Stale -> {
        Log.w(TAG, "Ignoring stale prepared playback launch")
        false
      }
    }
  }

  private fun ownsPlaybackSession(): Boolean = PlaybackActivityOwner.owns(playbackOwnerToken)

  internal fun isActivePlaybackOwner(): Boolean = ownsPlaybackSession()

  internal fun runIfActivePlaybackOwner(action: () -> Unit) {
    PlaybackActivityOwner.runIfOwner(playbackOwnerToken, Unit, action)
  }

  private fun beginMediaRequest(): Boolean =
    PlaybackActivityOwner.beginRequest(playbackOwnerToken) {
      mediaRequestGeneration++
      pendingInitialM3uExpansion = false
      mpvAspectLoadRequestGeneration.clear()
      glassMediaGeneration++
      manualOrientationOverride = false
    }

  internal fun noteUserAspectChange() {
    userAspectChangeGeneration++
    val visiblePlaybackGeneration =
      visibleMediaPlaybackGeneration.takeIf { it != Long.MIN_VALUE } ?: PlaybackSession.state.value.generation
    val visibleRequestGeneration = requestGenerationForUserAspectChange(
      visibleMediaRequestGeneration.takeIf { it != Long.MIN_VALUE },
      mediaRequestGeneration,
    )
    userAspectChangeIntentToken =
      UserAspectChangeIntentToken(visiblePlaybackGeneration, visibleRequestGeneration)
  }

  private fun shouldApplyMpvAspectRestoreForLoad(loadGeneration: Long): Boolean {
    val aspectChangeIntent = userAspectChangeIntentToken
    return shouldApplyAspectRestoreForLoad(
      loadGenerationIsCurrent = PlaybackSession.isCurrentGeneration(loadGeneration),
      userAspectChangeOccurredForLoad = aspectChangeIntent.playbackGeneration == loadGeneration ||
        mpvAspectLoadRequestGeneration[loadGeneration]?.let {
          aspectChangeIntent.mediaRequestGeneration == it
        } == true,
    )
  }

  private fun isCurrentMediaRequest(requestGeneration: Long): Boolean =
    ownsPlaybackSession() && requestGeneration == mediaRequestGeneration

  private fun ensureCurrentMediaRequest(requestGeneration: Long) {
    if (!isCurrentMediaRequest(requestGeneration)) {
      throw CancellationException("Media request owner was replaced")
    }
  }

  private fun commitMediaRequest(
    requestGeneration: Long,
    action: () -> Unit,
  ) {
    val committed =
      PlaybackActivityOwner.runIfOwner(playbackOwnerToken, false) {
        if (requestGeneration != mediaRequestGeneration) {
          false
        } else {
          action()
          true
        }
      }
    if (!committed) throw CancellationException("Media request owner was replaced")
  }

  /** Synchronous path retained for an already-running Native-to-MPV background handoff. */
  private fun setupMPV(): String? {
    prepareMpvAssetsForStartup(mpvAssetPreparationGeneration.incrementAndGet())
    configureMpvSurfaceCallback()
    return finishMPVSetup(initializePlayerWithRendererFallback())
  }

  private fun configureMpvSurfaceCallback() {
    player.onSurfaceReady = {
      if (pendingRendererRebuildAfterBackground) {
        pendingRendererRebuildAfterBackground = false
        rebuildRendererAfterLongBackground()
      } else if (!isDeviceScreenOffOrLocked() && (isInBackgroundPlayback || lastVid > 0)) {
        enableVideoAfterBackground()
      }
      restoreForegroundResumePositionIfNeeded()
      viewModel.restartAmbientIfActive()
      binding.root.post(::updateVideoAmbientPlayerBounds)
    }
  }

  private fun configureNativeVideoSurfaceCallback() {
    val surfaceView = binding.media3Player.videoSurfaceView as? android.view.SurfaceView ?: return
    if (nativeVideoSurfaceCallbackView === surfaceView && nativeVideoSurfaceCallback != null) return
    nativeVideoSurfaceCallback?.let { callback ->
      nativeVideoSurfaceCallbackView?.holder?.removeCallback(callback)
    }
    val callback =
      object : android.view.SurfaceHolder.Callback {
        override fun surfaceCreated(holder: android.view.SurfaceHolder) {
          onNativeVideoSurfaceAvailable()
        }

        override fun surfaceChanged(
          holder: android.view.SurfaceHolder,
          format: Int,
          width: Int,
          height: Int,
        ) {
          onNativeVideoSurfaceAvailable()
        }

        override fun surfaceDestroyed(holder: android.view.SurfaceHolder) = Unit
      }
    nativeVideoSurfaceCallbackView = surfaceView
    nativeVideoSurfaceCallback = callback
    surfaceView.holder.addCallback(callback)
    if (surfaceView.holder.surface.isValid) onNativeVideoSurfaceAvailable()
  }

  private fun isNativeVideoSurfaceReady(): Boolean {
    val surfaceView = binding.media3Player.videoSurfaceView as? android.view.SurfaceView ?: return false
    return surfaceView.isAttachedToWindow &&
      surfaceView.visibility == View.VISIBLE &&
      binding.media3Player.visibility == View.VISIBLE &&
      surfaceView.holder.surface.isValid
  }

  private fun onNativeVideoSurfaceAvailable() {
    val surfaceView = nativeVideoSurfaceCallbackView ?: return
    surfaceView.post {
      if (!ownsPlaybackSession() || !isNativeEngineActive() || !isNativeVideoSurfaceReady()) return@post
      nativeEngineOrNull()?.refreshAfterConfigurationChange()
      if (!pendingRendererRebuildAfterBackground) return@post
      pendingRendererRebuildAfterBackground = false
      rebuildRendererAfterLongBackground()
      restoreForegroundResumePositionIfNeeded()
    }
  }

  /** Main-thread post-init work; the native core itself is prepared on the IO dispatcher. */
  private fun finishMPVSetup(initError: String?): String? {
    check(android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
      "MPV surface callbacks must be bound on Main"
    }
    if (initError != null) return initError
    bindMpvSessionCallbacksOnMain()
    runCatching { PlaybackSession.setThumbnailJavaVM(applicationContext) }
    mpvInitialized = true
    // Preserve the existing MPV audio buffer and playback/interpolation configuration.
    runCatching { PlaybackSession.setOptionString("audio-buffer", "1.0") }
      .onFailure { error -> Log.w(TAG, "Unable to increase MPV audio buffer", error) }
    Log.d(TAG, "MPV initialized")
    scheduleDeferredSubtitleFontsSync()
    return null
  }

  private fun prepareMpvAssetsForStartup(generation: Long) {
    val preparationStartedAt = android.os.SystemClock.elapsedRealtime()
    runCatching {
      if (Thread.currentThread().isInterrupted ||
        !isMpvAssetPreparationCurrent(playbackOwnerToken, generation)
      ) return

      runStagedMpvAssetUpdate(generation) { assetRoot, pending ->
        syncBundledAssetsIfNeeded(assetRoot, pending)
        if (Thread.currentThread().isInterrupted || !isMpvAssetGenerationCurrent(generation)) {
          return@runStagedMpvAssetUpdate false
        }
        prepareUserMpvAssetsForStartup(assetRoot, pending)
        if (Thread.currentThread().isInterrupted || !isMpvAssetGenerationCurrent(generation)) {
          return@runStagedMpvAssetUpdate false
        }
        sanitizeInternalFontsDirectory(assetRoot)
        true
      }
    }.onFailure { error -> Log.e(TAG, "Error copying MPV config and assets", error) }
    Log.d(TAG, "MPV startup assets ready in ${android.os.SystemClock.elapsedRealtime() - preparationStartedAt} ms")
  }

  private fun startMpvAssetPreparation() {
    val generation = mpvAssetPreparationGeneration.incrementAndGet()
    mpvAssetPreparationJob?.cancel()
    mpvAssetPreparationJob = lifecycleScope.launch(Dispatchers.IO) {
      prepareMpvAssetsForStartup(generation)
    }
  }

  /** Runs after owner handoff is decided and the display-rate inputs have been captured on Main. */
  private fun startMpvCorePreparation() {
    configureMpvSurfaceCallback()
    startupPhaseTiming?.mark("mpv_surface_callback")
    // Flow's target FPS still uses the exact Main-thread display snapshot; no interpolation option,
    // preference, default, or package setting is changed by moving MPVLib.init off Main.
    player.snapshotDisplayRefreshRateOnMain()
    player.snapshotPreferredDisplayRefreshRateOnMain()
    startupPhaseTiming?.mark("mpv_display_rate_snapshot")
    mpvCorePreparationJob?.cancel()
    val preparationStartedAt = android.os.SystemClock.elapsedRealtime()
    mpvCorePreparationJob = lifecycleScope.async(Dispatchers.IO) {
      // A superseded startup may be blocked in a slow SAF provider. Do not
      // let that stale job hold its replacement indefinitely; the current
      // owner can finish core setup using the last valid cache.
      withTimeoutOrNull(MPV_ASSET_PREPARATION_WAIT_TIMEOUT_MS) {
        mpvAssetPreparationJob?.join()
      } ?: run {
        mpvAssetPreparationGeneration.incrementAndGet()
        mpvAssetPreparationJob?.cancel()
        Log.w(TAG, "Timed out waiting for superseded MPV asset preparation")
      }
      initializeMpvCoreWithOwnerGuard().also {
        Log.d(TAG, "MPV core startup stage completed in ${android.os.SystemClock.elapsedRealtime() - preparationStartedAt} ms")
      }
    }
    startupPhaseTiming?.mark("mpv_core_async_schedule")
  }

  private suspend fun initializeMpvCoreWithOwnerGuard(): String? {
    val initializationJob = currentCoroutineContext()[Job]
    val ownerIsActive = {
      initializationJob?.isActive == true && ownsPlaybackSession() && !isFinishing && !isDestroyed
    }
    if (!ownerIsActive()) throw CancellationException("Playback owner changed before MPV initialization")
    return initializePlayerWithRendererFallback(ownerIsActive)
  }

  private suspend fun awaitMpvCorePreparation(): String? {
    return try {
      val preparation = mpvCorePreparationJob
        ?: throw IllegalStateException("MPV core preparation was not started")
      preparation.await()
    } catch (error: CancellationException) {
      throw error
    } catch (error: Exception) {
      Log.e(TAG, "Could not initialize MPV", error)
      error.message ?: getString(R.string.toast_playback_load_failed)
    }
  }

  private fun prepareUserMpvAssetsForStartup(
    assetRoot: File,
    pending: PendingMpvAssetPreferenceUpdates,
  ) {
    val syncPreferences = getSharedPreferences(MPV_ASSET_SYNC_PREFERENCES, MODE_PRIVATE)
    val mpvConfStorageUri = advancedPreferences.mpvConfStorageUri.get()
    pending.userAssetDirectoryUri = mpvConfStorageUri
    val currentSelection = currentUserMpvAssetSelection(mpvConfStorageUri = mpvConfStorageUri)
    val storedSelection = syncPreferences.getString(USER_MPV_ASSET_SELECTION, null)
    val storedScriptInventory = syncPreferences.getStringSet(USER_MPV_ASSET_SCRIPTS, null)
    val cacheReady = hasLaunchReadyUserMpvAssetCache(assetRoot)
    val scriptsReady = cachedScriptsMatchSelection(assetRoot, storedScriptInventory)
    val canAdoptExistingCache =
      storedSelection == null &&
        cacheReady &&
        scriptsReady &&
        cachedConfigsMatchPreferences(assetRoot) &&
        cachedScriptsMatchSelection(assetRoot)

    if (cacheReady && scriptsReady && (storedSelection == currentSelection || canAdoptExistingCache)) {
      if (canAdoptExistingCache) pending.userAssetSelection = currentSelection
      Log.d(TAG, "Using cached MPV user assets for startup")
      return
    }

    syncFromUserMpvDirectory(assetRoot, pending, mpvConfStorageUri)
    pending.userAssetSelection = currentUserMpvAssetSelection(
      mpvConfStorageUri = mpvConfStorageUri,
      mpvConfContent = pending.mpvConf ?: advancedPreferences.mpvConf.get(),
      inputConfContent = pending.inputConf ?: advancedPreferences.inputConf.get(),
    )
    pending.startDeferredUserMpvAssetRefresh = true
  }

  private fun currentUserMpvAssetSelection(
    mpvConfStorageUri: String = advancedPreferences.mpvConfStorageUri.get(),
    mpvConfContent: String = advancedPreferences.mpvConf.get(),
    inputConfContent: String = advancedPreferences.inputConf.get(),
  ): String {
    val storedSelection = advancedPreferences.selectedLuaScripts.get()
    val selectedScripts =
      if (LuaScriptSelection.isExplicitNone(storedSelection)) {
        "<none>"
      } else {
        LuaScriptSelection.explicitNames(storedSelection).sorted().joinToString("\u0000")
      }
    return buildString {
      append("v2|uri=")
      append(mpvConfStorageUri)
      append("|lua=")
      append(advancedPreferences.enableLuaScripts.get())
      append("|scripts=")
      append(selectedScripts)
      append("|mpv=")
      append(mpvConfContent.length)
      append(':')
      append(mpvConfContent.hashCode())
      append("|input=")
      append(inputConfContent.length)
      append(':')
      append(inputConfContent.hashCode())
    }
  }

  private fun hasLaunchReadyUserMpvAssetCache(assetRoot: File): Boolean =
    File(assetRoot, "mpv.conf").isFile &&
      File(assetRoot, "input.conf").isFile &&
      File(assetRoot, "scripts").isDirectory &&
      File(assetRoot, "script-modules").isDirectory &&
      File(assetRoot, "shaders").isDirectory &&
      File(assetRoot, "fonts").isDirectory

  private fun cachedConfigsMatchPreferences(assetRoot: File): Boolean =
    cachedConfigMatchesPreference(assetRoot, "mpv.conf", advancedPreferences.mpvConf.get()) &&
      cachedConfigMatchesPreference(assetRoot, "input.conf", advancedPreferences.inputConf.get())

  private fun cachedConfigMatchesPreference(
    assetRoot: File,
    fileName: String,
    preferenceContent: String,
  ): Boolean =
    preferenceContent.isBlank() ||
      runCatching { File(assetRoot, fileName).readText() == preferenceContent }.getOrDefault(false)

  private fun cachedScriptsMatchSelection(
    assetRoot: File,
    storedInventory: Set<String>? = null,
  ): Boolean {
    val cachedScripts =
      File(assetRoot, "scripts")
        .listFiles()
        ?.asSequence()
        ?.filter { file -> file.isFile && file.extension.lowercase() in setOf("lua", "js") }
        ?.map(File::getName)
        ?.toSet()
        .orEmpty()
    if (!advancedPreferences.enableLuaScripts.get()) {
      return cachedScripts.isEmpty()
    }
    val storedSelection = advancedPreferences.selectedLuaScripts.get()
    if (LuaScriptSelection.isExplicitNone(storedSelection)) {
      return cachedScripts.isEmpty()
    }
    if (storedSelection.isNotEmpty()) {
      return cachedScripts == storedSelection
    }
    // All scripts enabled: the cache counts as ready only when the on-disk scripts still match
    // the inventory recorded by the last successful directory sync (mpvRx's scriptsReady gate).
    // Without this, an empty cache from a swallowed SAF failure is adopted forever.
    return storedInventory != null && cachedScripts.toSet() == storedInventory
  }

  private fun enabledScriptNames(storedSelection: Set<String>): Set<String> {
    if (!LuaScriptSelection.isExplicitNone(storedSelection) && storedSelection.isNotEmpty()) {
      return storedSelection
    }
    val availableScripts =
      File(filesDir, "scripts")
        .listFiles()
        ?.asSequence()
        ?.filter { file -> file.isFile && file.extension.lowercase() in setOf("lua", "js") }
        ?.map(File::getName)
        ?.toList()
        .orEmpty()
    return LuaScriptSelection.effectiveNames(availableScripts, storedSelection)
  }

  private fun initializePlayerWithRendererFallback(ownerIsActive: () -> Boolean = { true }): String? {
    if (!ownerIsActive()) throw CancellationException("Playback owner changed before MPV initialization")
    player.forceOpenGlFallback = false
    val firstAttempt = player.initializeSession(filesDir.path, cacheDir.path, ownerIsActive)
    if (!ownerIsActive()) throw CancellationException("Playback owner changed during MPV initialization")
    if (firstAttempt.isSuccess) {
      if (!ownerIsActive()) throw CancellationException("Playback owner changed after MPV initialization")
      return null
    }

    val firstError = firstAttempt.exceptionOrNull()
    if (firstError is CancellationException) throw firstError
    if (!decoderPreferences.useVulkan.get() || !VulkanCapabilities.isAvailable(this)) {
      Log.e(TAG, "Failed to initialize MPV", firstError)
      return firstError?.message ?: firstError?.toString() ?: "Unknown error"
    }

    if (!ownerIsActive()) throw CancellationException("Playback owner changed before OpenGL fallback")
    Log.w(TAG, "MPV Vulkan init failed, retrying with OpenGL fallback for this session", firstError)
    player.forceOpenGlFallback = true
    val fallbackAttempt = player.initializeSession(filesDir.path, cacheDir.path, ownerIsActive)
    if (!ownerIsActive()) throw CancellationException("Playback owner changed after OpenGL fallback")
    fallbackAttempt.exceptionOrNull()?.let { error -> Log.e(TAG, "Failed to initialize MPV", error) }
    return if (fallbackAttempt.isSuccess) null else fallbackAttempt.exceptionOrNull()?.message ?: fallbackAttempt.exceptionOrNull()?.toString() ?: "Unknown fallback error"
  }

  /**
   * Syncs MPV assets from the user's configured MPV directory to internal storage.
   * Handles: mpv.conf, input.conf, selected scripts/, script helper folders, script-opts/,
   * shaders/, and fonts/.
   */
  private fun syncFromUserMpvDirectory(
    assetRoot: File,
    pending: PendingMpvAssetPreferenceUpdates,
    mpvConfStorageUri: String,
  ) {
    val tree =
      if (mpvConfStorageUri.isNotBlank()) {
        openPersistedTreeDocument(this, mpvConfStorageUri)
      } else {
        null
      }

    if (tree != null) {
      Log.d(TAG, "Syncing from user MPV directory: ${tree.uri}")
      val rootChildren = listTreeFilesSafely(tree)
      syncConfigFiles(tree, rootChildren, assetRoot, pending)
      syncScripts(tree, rootChildren, assetRoot)
      syncScriptOpts(tree, rootChildren, assetRoot)
      syncShaders(tree, rootChildren, assetRoot)
      syncFonts(tree, rootChildren, assetRoot)
      Log.d(TAG, "Full MPV directory sync completed")
    } else {
      Log.d(TAG, "No MPV directory configured, using preferences fallback")
      copyMPVConfigFromPreferences(assetRoot)
    }
  }

  // ==================== Config Files Sync ====================

  /**
   * Syncs mpv.conf and input.conf from the user's MPV directory.
   * Also caches the content in preferences for the config editor.
   */
  private fun syncConfigFiles(
    tree: DocumentFile,
    rootChildren: Array<DocumentFile>,
    assetRoot: File,
    pending: PendingMpvAssetPreferenceUpdates,
  ) {
    for (configName in listOf("mpv.conf", "input.conf")) {
      runCatching {
        val configFile = findFileCaseInsensitive(tree, configName, rootChildren)
        val readOutcome =
          configFile
            ?.takeIf { it.exists() && it.canRead() }
            ?.let { file ->
              runCatching { contentResolver.openInputStream(file.uri)?.use { input -> input.bufferedReader().readText() } }
            }
        val externalContent = readOutcome?.getOrNull()
        if (externalContent != null && externalContent.isNotBlank()) {
          writeTextFileIfChanged(File(assetRoot, configName), externalContent)
          when (configName) {
            "mpv.conf" -> pending.mpvConf = externalContent
            "input.conf" -> pending.inputConf = externalContent
          }
          Log.d(TAG, "Synced config: $configName (${externalContent.length} chars)")
        } else {
          if (readOutcome != null && readOutcome.exceptionOrNull() != null) {
            Log.e(TAG, "Could not read $configName from the MPV directory", readOutcome.exceptionOrNull())
          } else if (configFile != null) {
            Log.d(TAG, "Config in directory is empty, kept cached $configName")
          }
          val prefContent =
            when (configName) {
              "mpv.conf" -> advancedPreferences.mpvConf.get()
              "input.conf" -> advancedPreferences.inputConf.get()
              else -> ""
            }
          File(assetRoot, configName).apply {
            if (!exists()) createNewFile()
            if (prefContent.isNotBlank()) writeTextFileIfChanged(this, prefContent)
          }
          Log.d(TAG, "Config not found in directory, used preferences: $configName")
        }
      }.onFailure { error -> Log.e(TAG, "Error syncing config: $configName", error) }
    }
  }

  // ==================== Scripts Sync ====================

  /**
   * Syncs all script files (.lua, .js) from the user's MPV directory.
   * Looks in scripts/ subfolder first (case-insensitive), falls back to root.
   */
  private fun syncScripts(
    tree: DocumentFile,
    rootChildren: Array<DocumentFile>,
    assetRoot: File,
  ) {
    val internalScriptsDir = File(assetRoot, "scripts")
    internalScriptsDir.mkdirs()

    if (!advancedPreferences.enableLuaScripts.get()) {
      clearDirectoryContents(internalScriptsDir)
      Log.d(TAG, "Scripts disabled, skipping")
      return
    }

    val scriptsSubdir = findSubdirCaseInsensitive(tree, "scripts", rootChildren)
    val sourceDir = scriptsSubdir ?: tree
    val scriptExtensions = setOf("lua", "js")
    val storedSelection = advancedPreferences.selectedLuaScripts.get()
    val allowedScripts =
      when {
        LuaScriptSelection.isExplicitNone(storedSelection) -> emptySet()
        storedSelection.isEmpty() -> null
        else -> storedSelection
      }
    val protectedCustomButtonScripts =
      internalScriptsDir.listFiles()
        ?.asSequence()
        ?.filter { file ->
          file.isFile &&
            !file.name.endsWith(".tmp") &&
            CustomButtonScriptFilePolicy.isManaged(file.name, emptySet())
        }
        ?.map { it.name }
        ?.toSet()
        .orEmpty()
    val count =
      syncFlatDocumentDirectory(
        sourceDir = sourceDir,
        destinationDir = internalScriptsDir,
        includeFile = { name -> name.substringAfterLast('.', "").lowercase() in scriptExtensions },
        allowedNames = allowedScripts,
        protectedNames = protectedCustomButtonScripts,
        deleteMissing = true,
      )
    val supportCount = syncScriptSupportDirectories(scriptsSubdir, assetRoot)

    Log.d(
      TAG,
      "Scripts sync: $count file(s), $supportCount helper file(s) from ${if (scriptsSubdir != null) "scripts/" else "root"}",
    )
  }

  /**
   * Syncs helper folders from scripts/ and mirrors Lua modules into mpv's internal
   * script-modules path so require() works without exposing a separate user folder.
   */
  private fun syncScriptSupportDirectories(
    scriptsSubdir: DocumentFile?,
    assetRoot: File,
  ): Int {
    val internalScriptsDir = File(assetRoot, "scripts")
    val internalModulesDir = File(assetRoot, "script-modules")
    internalModulesDir.mkdirs()

    if (!advancedPreferences.enableLuaScripts.get()) {
      clearDirectoryContents(internalModulesDir)
      return 0
    }

    clearDirectoryContents(internalModulesDir)
    var copiedCount = 0

    if (scriptsSubdir != null) {
      listTreeFilesSafely(scriptsSubdir).forEach { document ->
        val name = document.name?.takeIf { isSafeDocumentFileName(it) } ?: return@forEach
        if (!document.isDirectory) return@forEach

        copiedCount +=
          syncRecursiveDocumentDirectory(
            sourceDir = document,
            destinationDir = File(internalScriptsDir, name),
            includeFile = { true },
            deleteMissing = true,
          )
        copiedCount +=
          syncRecursiveDocumentDirectory(
            sourceDir = document,
            destinationDir = File(internalModulesDir, name),
            includeFile = { fileName -> fileName.endsWith(".lua", ignoreCase = true) },
            deleteMissing = true,
          )
      }
    }
    return copiedCount
  }

  // ==================== Script Options Sync ====================

  /**
   * Syncs all files from script-opts/ subfolder (case-insensitive).
   */
  private fun syncScriptOpts(
    tree: DocumentFile,
    rootChildren: Array<DocumentFile>,
    assetRoot: File,
  ) {
    val internalScriptOptsDir = File(assetRoot, "script-opts")
    internalScriptOptsDir.mkdirs()

    val scriptOptsSubdir = findSubdirCaseInsensitive(tree, "script-opts", rootChildren)
    if (scriptOptsSubdir == null) {
      Log.d(TAG, "No script-opts/ subfolder found, skipping")
      return
    }

    val count =
      syncFlatDocumentDirectory(
        sourceDir = scriptOptsSubdir,
        destinationDir = internalScriptOptsDir,
        includeFile = { true },
        deleteMissing = true,
      )
    Log.d(TAG, "Script-opts sync: $count file(s)")
  }

  // ==================== Shaders Sync ====================

  /**
   * Syncs shader files (.glsl, .hook, .comp) from the user's MPV directory.
   * Looks in shaders/ subfolder first (case-insensitive), falls back to root.
   */
  private fun syncShaders(
    tree: DocumentFile,
    rootChildren: Array<DocumentFile>,
    assetRoot: File,
  ) {
    val shadersDir = File(assetRoot, "shaders")
    shadersDir.mkdirs()

    val shadersSubdir = findSubdirCaseInsensitive(tree, "shaders", rootChildren)
    val sourceDir = shadersSubdir ?: tree
    val shaderExtensions = setOf("glsl", "hook", "comp")
    val count =
      syncFlatDocumentDirectory(
        sourceDir = sourceDir,
        destinationDir = shadersDir,
        includeFile = { name -> name.substringAfterLast('.', "").lowercase() in shaderExtensions },
        protectedNames = Anime4KManager.BUILT_IN_SHADER_FILES,
        deleteMissing = true,
      )
    Log.d(TAG, "Shaders sync: $count file(s)")
  }

  // ==================== Fonts Sync ====================

  /**
   * Syncs font files (.ttf, .otf, .ttc, .woff, .woff2) from the user's MPV directory.
   * Looks in fonts/ subfolder first (case-insensitive), falls back to root.
   */
  private fun syncFonts(
    tree: DocumentFile,
    rootChildren: Array<DocumentFile>,
    assetRoot: File,
  ) {
    val internalFontsDir = File(assetRoot, "fonts")
    internalFontsDir.mkdirs()
    internalFontsDir.listFiles()?.filter { it.isDirectory }?.forEach { it.deleteRecursively() }

    val fontsSubdir = findSubdirCaseInsensitive(tree, "fonts", rootChildren)
    val sourceDir = fontsSubdir ?: tree
    val fontExtensions = setOf("ttf", "otf", "ttc", "woff", "woff2")
    val count =
      syncFlatDocumentDirectory(
        sourceDir = sourceDir,
        destinationDir = internalFontsDir,
        includeFile = { name -> name.substringAfterLast('.', "").lowercase() in fontExtensions },
        deleteMissing = false,
      )
    Log.d(TAG, "Fonts sync: $count file(s) from MPV directory")
  }

  private fun runStagedMpvAssetUpdate(
    generation: Long,
    generationState: AtomicLong = mpvAssetPreparationGeneration,
    publishPaths: List<String> = MpvAssetSetPublisher.assetPaths,
    prepare: (File, PendingMpvAssetPreferenceUpdates) -> Boolean,
  ): Boolean {
    val ownerToken = playbackOwnerToken
    if (!isMpvAssetPreparationCurrent(ownerToken, generation, generationState)) return false

    val publisher = MpvAssetSetPublisher(filesDir, File(filesDir, ".mpv-startup-staging"))
    for (attempt in 0..1) {
      var stageRoot: File? = null
      var retainStage = false
      var retryRevisionConflict = false
      try {
        val stage = publisher.newStage(ownerToken, generation)
        stageRoot = stage
        if (!isMpvAssetPreparationCurrent(ownerToken, generation, generationState)) return false
        val pending = PendingMpvAssetPreferenceUpdates()
        if (!prepare(stage, pending)) return false
        // Snapshot the staged script inventory before publish: after the stage is moved into
        // place a concurrent runtime update can mutate the live directory, and the recorded
        // inventory must describe exactly what this sync published.
        val stagedScriptInventory =
          File(stage, "scripts")
            .listFiles()
            ?.asSequence()
            ?.filter { it.isFile && it.extension.lowercase() in setOf("lua", "js") }
            ?.map(File::getName)
            ?.toSet()
            .orEmpty()
        if (!isMpvAssetPreparationCurrent(ownerToken, generation, generationState)) return false
        if (publishMpvAssetStage(publisher, stage, ownerToken, generation, generationState, pending, publishPaths, stagedScriptInventory)) {
          return true
        }
        retryRevisionConflict =
          attempt == 0 && isMpvAssetPreparationCurrent(ownerToken, generation, generationState)
        if (retryRevisionConflict) Log.i(TAG, "MPV assets changed during staging; retrying once from the current set")
      } catch (error: MpvAssetSetPublishException) {
        retainStage = error.retainStage
        Log.e(
          TAG,
          "MPV asset-set publish failed${if (retainStage) "; recovery stage retained at ${stageRoot?.absolutePath}" else ""}",
          error,
        )
        return false
      } finally {
        if (!retainStage) stageRoot?.deleteRecursively()
      }
      if (!retryRevisionConflict) return false
    }
    return false
  }

  private fun publishMpvAssetStage(
    publisher: MpvAssetSetPublisher,
    stageRoot: File,
    ownerToken: Long,
    generation: Long,
    generationState: AtomicLong,
    pending: PendingMpvAssetPreferenceUpdates,
    publishPaths: List<String>,
    stagedScriptInventory: Set<String>,
  ): Boolean =
    PlaybackActivityOwner.runIfOwner(ownerToken, false) {
      val userAssetDirectoryIsCurrent =
        pending.userAssetDirectoryUri == null ||
          pending.userAssetDirectoryUri == advancedPreferences.mpvConfStorageUri.get()
      if (!isMpvAssetGenerationCurrent(generation, generationState) || !userAssetDirectoryIsCurrent) {
        false
      } else {
        val published = publisher.publish(
          stageRoot,
          { isMpvAssetGenerationCurrent(generation, generationState) },
          publishPaths,
        )
        if (published) commitPendingMpvAssetPreferenceUpdates(pending, stagedScriptInventory)
        published
      }
    }

  private fun isMpvAssetPreparationCurrent(
    ownerToken: Long,
    generation: Long,
    generationState: AtomicLong = mpvAssetPreparationGeneration,
  ): Boolean = PlaybackActivityOwner.owns(ownerToken) && isMpvAssetGenerationCurrent(generation, generationState)

  private fun isMpvAssetGenerationCurrent(
    generation: Long,
    generationState: AtomicLong = mpvAssetPreparationGeneration,
  ): Boolean =
    generation == generationState.get() &&
      !Thread.currentThread().isInterrupted &&
      !isFinishing &&
      !isDestroyed

  private fun commitPendingMpvAssetPreferenceUpdates(
    pending: PendingMpvAssetPreferenceUpdates,
    stagedScriptInventory: Set<String>? = null,
  ) {
    pending.mpvConf?.let { content ->
      runCatching { advancedPreferences.mpvConf.set(content) }
        .onFailure { error -> Log.e(TAG, "Unable to cache synced mpv.conf", error) }
    }
    pending.inputConf?.let { content ->
      runCatching { advancedPreferences.inputConf.set(content) }
        .onFailure { error -> Log.e(TAG, "Unable to cache synced input.conf", error) }
    }

    if (pending.bundledAssetsVersion != null || pending.userAssetSelection != null) {
      val preferences = getSharedPreferences(MPV_ASSET_SYNC_PREFERENCES, MODE_PRIVATE)
      val editor = preferences.edit()
      pending.bundledAssetsVersion?.let { editor.putLong("bundled_assets_version", it) }
      pending.userAssetSelection?.let { editor.putString(USER_MPV_ASSET_SELECTION, it) }
      if (pending.userAssetSelection != null && stagedScriptInventory != null) {
        // Record the script inventory of a successful sync so the startup cache-adopt gate
        // can distinguish a real empty-folder sync from a swallowed SAF read failure.
        editor.putStringSet(USER_MPV_ASSET_SCRIPTS, stagedScriptInventory)
      }
      runCatching { editor.apply() }
        .onFailure { error -> Log.e(TAG, "Unable to save MPV asset sync state", error) }
    }
    if (pending.startDeferredUserMpvAssetRefresh) deferredUserMpvAssetRefreshStarted.set(true)
  }

  private fun syncBundledAssetsIfNeeded(
    assetRoot: File,
    pending: PendingMpvAssetPreferenceUpdates,
  ) {
    val syncPrefs = getSharedPreferences(MPV_ASSET_SYNC_PREFERENCES, MODE_PRIVATE)
    val currentVersion =
      runCatching {
        PackageInfoCompat.getLongVersionCode(packageManager.getPackageInfo(packageName, 0))
      }.getOrDefault(-1L)

    val assetsAlreadyPrepared =
      File(assetRoot, "mpv.conf").exists() &&
        File(assetRoot, "input.conf").exists() &&
        File(assetRoot, "scripts").exists()

    if (assetsAlreadyPrepared && syncPrefs.getLong("bundled_assets_version", -1L) == currentVersion) {
      return
    }

    val stagingContext = object : ContextWrapper(this@PlayerActivity) {
      override fun getFilesDir(): File = assetRoot
    }
    Utils.copyAssets(stagingContext)
    pending.bundledAssetsVersion = currentVersion
  }

  private fun scheduleDeferredSubtitleFontsSync() {
    deferredFontSyncJob?.cancel()
    val generation = subtitleFontAssetGeneration.incrementAndGet()
    deferredFontSyncJob =
      lifecycleScope.launch(Dispatchers.IO) {
        delay(750)
        try {
          runStagedMpvAssetUpdate(
            generation,
            generationState = subtitleFontAssetGeneration,
            publishPaths = listOf("fonts"),
          ) { assetRoot, _ ->
            syncSubtitleFontsFromPreferenceFolder(assetRoot)
          }
        } catch (cancellation: CancellationException) {
          throw cancellation
        } catch (error: Exception) {
          Log.e(TAG, "Deferred subtitle font sync failed", error)
        }
      }
  }

  private fun scheduleDeferredUserMpvAssetRefresh() {
    if (advancedPreferences.mpvConfStorageUri.get().isBlank()) return
    if (!deferredUserMpvAssetRefreshStarted.compareAndSet(false, true)) return

    deferredMpvAssetSyncJob =
      lifecycleScope.launch(Dispatchers.IO) {
        var completed = false
        try {
          delay(DEFERRED_MPV_ASSET_SYNC_DELAY_MS)
          if (!ownsPlaybackSession() || isFinishing || isDestroyed) return@launch
          deferredFontSyncJob?.join()
          val generation = mpvAssetPreparationGeneration.incrementAndGet()
          val published =
            runStagedMpvAssetUpdate(generation) { assetRoot, pending ->
              val mpvConfStorageUri = advancedPreferences.mpvConfStorageUri.get()
              pending.userAssetDirectoryUri = mpvConfStorageUri
              syncFromUserMpvDirectory(assetRoot, pending, mpvConfStorageUri)
              syncSubtitleFontsFromPreferenceFolder(assetRoot)
              pending.userAssetSelection = currentUserMpvAssetSelection(
                mpvConfStorageUri = mpvConfStorageUri,
                mpvConfContent = pending.mpvConf ?: advancedPreferences.mpvConf.get(),
                inputConfContent = pending.inputConf ?: advancedPreferences.inputConf.get(),
              )
              true
            }
          if (!published) return@launch
          completed = true
          Log.d(TAG, "Refreshed cached MPV user assets after startup")
        } catch (cancellation: CancellationException) {
          throw cancellation
        } catch (error: Exception) {
          Log.e(TAG, "Deferred MPV asset refresh failed", error)
        } finally {
          if (!completed) deferredUserMpvAssetRefreshStarted.set(false)
        }
      }
  }

  private fun syncSubtitleFontsFromPreferenceFolder(assetRoot: File): Boolean {
    val sourceDir = resolveSubtitleFontSourceDirectory() ?: return false

    val destinationDir = File(assetRoot, "fonts")
    destinationDir.mkdirs()
    destinationDir.listFiles()?.filter { it.isDirectory }?.forEach { it.deleteRecursively() }
    syncFontDirectory(sourceDir, destinationDir)
    return true
  }

  private fun resolveSubtitleFontSourceDirectory(): DocumentFile? {
    val fontsFolderUri = subtitlesPreferences.fontsFolder.get()
    if (fontsFolderUri.isBlank()) return null

    val sourceDir = openPersistedTreeDocument(this, fontsFolderUri) ?: return null

    // Older builds auto-pointed the subtitle font folder at the whole storage/config root.
    // Use its fonts/ child instead so playback never recursively scans a large media folder.
    if (fontsFolderUri == advancedPreferences.mpvConfStorageUri.get()) {
      return findSubdirCaseInsensitive(sourceDir, "fonts")
    }

    return sourceDir
  }

  private fun syncFontDirectory(
    sourceDir: DocumentFile,
    destinationDir: File,
  ): Int {
    destinationDir.mkdirs()
    var copiedCount = 0

    listTreeFilesSafely(sourceDir).forEach { document ->
      val name = document.name ?: return@forEach
      when {
        document.isDirectory -> {
          copiedCount += syncFontDirectory(document, destinationDir)
        }
        document.isFile -> {
          val extension = name.substringAfterLast('.', "").lowercase()
          if (extension !in setOf("ttf", "otf", "ttc", "woff", "woff2")) {
            return@forEach
          }

          if (copyDocumentToFileIfNeeded(document, File(destinationDir, name))) {
            copiedCount++
          }
        }
      }
    }

    return copiedCount
  }

  private fun syncRecursiveDocumentDirectory(
    sourceDir: DocumentFile,
    destinationDir: File,
    includeFile: (name: String) -> Boolean,
    deleteMissing: Boolean,
  ): Int {
    destinationDir.mkdirs()
    val expectedFiles = mutableSetOf<String>()
    val expectedDirs = mutableSetOf<String>()
    var copiedCount = 0

    fun syncDirectory(
      currentSourceDir: DocumentFile,
      currentDestinationDir: File,
      relativeDir: String,
    ) {
      currentDestinationDir.mkdirs()
      listTreeFilesSafely(currentSourceDir).forEach { document ->
        val name = document.name?.takeIf { isSafeDocumentFileName(it) } ?: return@forEach
        val relativePath = if (relativeDir.isBlank()) name else "$relativeDir/$name"

        when {
          document.isDirectory -> {
            expectedDirs += relativePath
            syncDirectory(
              currentSourceDir = document,
              currentDestinationDir = File(currentDestinationDir, name),
              relativeDir = relativePath,
            )
          }
          document.isFile && includeFile(name) -> {
            expectedFiles += relativePath
            if (copyDocumentToFileIfNeeded(document, File(currentDestinationDir, name))) {
              copiedCount++
            }
          }
        }
      }
    }

    syncDirectory(sourceDir, destinationDir, relativeDir = "")

    if (deleteMissing) {
      pruneDirectoryToExpected(destinationDir, expectedFiles, expectedDirs, relativeDir = "")
    }

    return copiedCount
  }

  private fun pruneDirectoryToExpected(
    directory: File,
    expectedFiles: Set<String>,
    expectedDirs: Set<String>,
    relativeDir: String,
  ) {
    directory.listFiles()?.forEach { existingFile ->
      val relativePath =
        if (relativeDir.isBlank()) {
          existingFile.name
        } else {
          "$relativeDir/${existingFile.name}"
        }

      when {
        existingFile.isDirectory -> {
          pruneDirectoryToExpected(existingFile, expectedFiles, expectedDirs, relativePath)
          val isExpected = relativePath in expectedDirs
          val isEmpty = existingFile.listFiles()?.isEmpty() != false
          if (!isExpected || isEmpty) {
            existingFile.deleteRecursively()
          }
        }
        existingFile.isFile && relativePath !in expectedFiles -> existingFile.delete()
      }
    }
  }

  private fun syncFlatDocumentDirectory(
    sourceDir: DocumentFile,
    destinationDir: File,
    includeFile: (name: String) -> Boolean,
    allowedNames: Set<String>? = null,
    protectedNames: Set<String> = emptySet(),
    deleteMissing: Boolean,
  ): Int {
    destinationDir.mkdirs()
    val expectedNames = mutableSetOf<String>()
    var copiedCount = 0

    listTreeFilesSafely(sourceDir).forEach { document ->
      if (!document.isFile) return@forEach
      val name = document.name ?: return@forEach
      if (!includeFile(name)) return@forEach
      if (allowedNames != null && name !in allowedNames) return@forEach

      expectedNames += name
      if (copyDocumentToFileIfNeeded(document, File(destinationDir, name))) {
        copiedCount++
      }
    }

    if (deleteMissing) {
      destinationDir.listFiles()?.forEach { existingFile ->
        if (existingFile.isFile &&
          existingFile.name !in expectedNames &&
          existingFile.name !in protectedNames
        ) {
          existingFile.delete()
        }
      }
    }

    return copiedCount
  }

  private fun copyDocumentToFileIfNeeded(
    source: DocumentFile,
    target: File,
  ): Boolean {
    val sourceLength = source.length()
    val sourceLastModified = source.lastModified()

    if (target.exists() &&
      sourceLength >= 0L &&
      target.length() == sourceLength &&
      sourceLastModified > 0L &&
      target.lastModified() == sourceLastModified
    ) {
      return false
    }

    target.parentFile?.mkdirs()
    contentResolver.openInputStream(source.uri)?.use { input ->
      target.outputStream().use { output ->
        input.copyTo(output)
      }
    } ?: return false

    if (sourceLastModified > 0L) {
      target.setLastModified(sourceLastModified)
    }
    return true
  }

  private fun writeTextFileIfChanged(
    target: File,
    content: String,
  ) {
    if (target.exists() && runCatching { target.readText() }.getOrNull() == content) {
      return
    }

    target.parentFile?.mkdirs()
    target.writeText(content)
  }

  private fun loadAllAvailableScriptsAtRuntime() {
    val mpvConfStorageUri = advancedPreferences.mpvConfStorageUri.get()
    lifecycleScope.launch(Dispatchers.IO) {
      val allScripts =
        runCatching {
          if (mpvConfStorageUri.isNotBlank()) {
            openPersistedTreeDocument(this@PlayerActivity, mpvConfStorageUri)?.let { tree ->
              val rootChildren = listTreeFilesSafely(tree)
              val scriptsSubdir = findSubdirCaseInsensitive(tree, "scripts", rootChildren)
              val scriptsDir = scriptsSubdir ?: tree
              listTreeFilesSafely(scriptsDir)
                .mapNotNull { it.name }
                .filter { name -> name.substringAfterLast('.', "").lowercase() in setOf("lua", "js") }
            }.orEmpty()
          } else {
            emptyList()
          }
        }.getOrDefault(emptyList()).ifEmpty {
          File(filesDir, "scripts")
            .listFiles()
            ?.filter { it.isFile && it.extension.lowercase() in setOf("lua", "js") }
            ?.map { it.name }
            .orEmpty()
        }
      if (allScripts.isNotEmpty()) {
        loadScriptsAtRuntime(allScripts)
      } else {
        withContext(Dispatchers.Main) {
          if (advancedPreferences.enableLuaScripts.get()) viewModel.showToast("Scripts enabled")
        }
      }
    }
  }

  /** Stages and loads a selection as one generation so parallel selections cannot supersede one another. */
  private fun loadScriptsAtRuntime(scriptNames: List<String>) {
    if (!mpvInitialized || isFinishing) return

    val requestedScriptNames =
      scriptNames
        .map(String::trim)
        .filter { it.isNotBlank() && File(it).name == it && it != "." && it != ".." }
        .distinct()
    if (requestedScriptNames.isEmpty()) return
    val mpvConfStorageUri = advancedPreferences.mpvConfStorageUri.get()
    if (mpvConfStorageUri.isBlank()) return

    val ownerToken = playbackOwnerToken
    lifecycleScope.launch(Dispatchers.IO) {
      mpvScriptAssetLoadMutex.withLock {
        if (!advancedPreferences.enableLuaScripts.get()) return@withLock
        val storedSelection = advancedPreferences.selectedLuaScripts.get()
        val selectedScripts = LuaScriptSelection.explicitNames(storedSelection)
        val requestedScripts = requestedScriptNames.filter { it in selectedScripts }.ifEmpty {
          if (!LuaScriptSelection.isExplicitNone(storedSelection) && storedSelection.isEmpty()) {
            requestedScriptNames
          } else {
            emptyList()
          }
        }
        if (requestedScripts.isEmpty()) return@withLock
        val generation = mpvScriptAssetGeneration.incrementAndGet()
        runCatching {
          var stagedScriptNames = emptyList<String>()
          var failedScriptNames = emptyList<String>()
          val published =
            runStagedMpvAssetUpdate(
              generation,
              generationState = mpvScriptAssetGeneration,
              publishPaths = listOf("scripts", "script-modules", "script-opts"),
            ) { assetRoot, _ ->
              // An inaccessible provider must not abort staging: the internal-cache fallback
              // discovery above found cached scripts, so stage cached-only copies instead.
              val tree = openPersistedTreeDocument(this@PlayerActivity, mpvConfStorageUri)
              val rootChildren: Array<DocumentFile> = tree?.let { listTreeFilesSafely(it) } ?: emptyArray()
              val scriptsSubdir = tree?.let { findSubdirCaseInsensitive(it, "scripts", rootChildren) }
              val scriptsDir = scriptsSubdir ?: tree
              val stagedScriptsDir = File(assetRoot, "scripts").apply { mkdirs() }
              syncScriptSupportDirectories(scriptsSubdir, assetRoot)
              if (tree != null) syncScriptOpts(tree, rootChildren, assetRoot)

              val stagedNames = mutableListOf<String>()
              val failedNames = mutableListOf<String>()
              for (scriptName in requestedScripts) {
                val targetFile = File(stagedScriptsDir, scriptName)
                var copiedFromProvider = false
                var cachedCopyAvailable = targetFile.isFile
                val cachedBackup =
                  targetFile.takeIf { it.isFile }?.let { cachedFile ->
                    val backup = File(File(assetRoot, ".runtime-script-cache"), scriptName)
                    backup.also {
                      backup.parentFile?.mkdirs()
                    }
                    runCatching { cachedFile.copyTo(backup, overwrite = true) }
                      .getOrNull()
                      ?.takeIf { it.isFile }
                  }
                val scriptFile =
                  scriptsDir
                    ?.let { listTreeFilesSafely(it) }
                    ?.firstOrNull { it.name == scriptName }
                if (scriptFile != null && (targetFile.isFile.not() || cachedBackup != null)) {
                  val copyResult = runCatching { copyDocumentToFileIfNeeded(scriptFile, targetFile) }
                  if (copyResult.isFailure) {
                    Log.w(TAG, "Unable to refresh runtime script $scriptName", copyResult.exceptionOrNull())
                    targetFile.delete()
                    cachedCopyAvailable = cachedBackup?.let { backup ->
                      runCatching { backup.copyTo(targetFile, overwrite = true) }.isSuccess
                    } == true
                    if (!cachedCopyAvailable) targetFile.delete()
                  } else if (copyResult.getOrDefault(false)) {
                    copiedFromProvider = true
                    cachedCopyAvailable = false
                  }
                }
                if (!RuntimeScriptStagePolicy.isUsable(targetFile.isFile, copiedFromProvider, cachedCopyAvailable)) {
                  failedNames += scriptName
                  continue
                }
                stagedNames += scriptName
              }
              val currentlyEnabled = advancedPreferences.enableLuaScripts.get()
              val currentSelection = advancedPreferences.selectedLuaScripts.get()
              stagedScriptNames =
                if (!currentlyEnabled || LuaScriptSelection.isExplicitNone(currentSelection)) {
                  emptyList()
                } else if (currentSelection.isEmpty()) {
                  stagedNames
                } else {
                  stagedNames.filter { it in currentSelection }
                }
              stagedNames.filterNot { it in stagedScriptNames }.forEach { name ->
                File(stagedScriptsDir, name).delete()
              }
              failedScriptNames = failedNames
              currentlyEnabled && stagedScriptNames.isNotEmpty()
            }
          if (stagedScriptNames.isEmpty()) {
            val enabledScripts = advancedPreferences.enableLuaScripts.get()
            val currentSelection = advancedPreferences.selectedLuaScripts.get()
            val selectedFailures =
              when {
                !enabledScripts -> emptyList()
                LuaScriptSelection.isExplicitNone(currentSelection) -> emptyList()
                currentSelection.isNotEmpty() -> failedScriptNames.filter { it in currentSelection }
                // All-mode: every discovered script was requested, so report every failure.
                else -> failedScriptNames
              }
            if (selectedFailures.isNotEmpty()) {
              withContext(Dispatchers.Main) {
                PlaybackActivityOwner.runIfOwner(ownerToken, false) {
                  viewModel.showToast("Unable to load selected scripts: ${selectedFailures.joinToString()}")
                  true
                }
              }
            }
            return@withLock
          }
          if (!published) return@withLock

          withContext(Dispatchers.Main) {
            PlaybackActivityOwner.runIfOwner(ownerToken, false) {
              val scriptsEnabled = advancedPreferences.enableLuaScripts.get()
              val currentSelection = advancedPreferences.selectedLuaScripts.get()
              val scriptsActive = scriptsEnabled && !LuaScriptSelection.isExplicitNone(currentSelection)
              val scriptsToLoad =
                if (!scriptsActive) {
                  emptyList()
                } else if (currentSelection.isEmpty()) {
                  stagedScriptNames
                } else {
                  stagedScriptNames.filter { it in currentSelection }
                }
              val unavailableScripts =
                if (!scriptsActive) {
                  emptyList()
                } else if (currentSelection.isEmpty()) {
                  failedScriptNames
                } else {
                  failedScriptNames.filter { it in currentSelection }
                }
              if (
                !canIssueMpvCommands() ||
                mpvScriptAssetGeneration.get() != generation ||
                scriptsToLoad.isEmpty()
              ) {
                false
              } else {
                scriptsToLoad.forEach { scriptName ->
                  PlaybackSession.command("load-script", File(filesDir, "scripts/$scriptName").absolutePath)
                }
                val loadedMessage =
                  if (scriptsToLoad.size == 1) "Loaded script: ${scriptsToLoad.single()}"
                  else "Loaded scripts: ${scriptsToLoad.joinToString()}"
                viewModel.showToast(
                  if (unavailableScripts.isEmpty()) loadedMessage
                  else "$loadedMessage (unavailable: ${unavailableScripts.joinToString()})",
                )
                true
              }
            }
          }
        }.onFailure { error ->
          if (error is CancellationException) throw error
          Log.e(TAG, "Error loading runtime scripts: ${requestedScripts.joinToString()}", error)
          withContext(Dispatchers.Main) {
            PlaybackActivityOwner.runIfOwner(ownerToken, false) {
              android.widget.Toast.makeText(
                this@PlayerActivity,
                "Failed to load script: ${error.message}",
                android.widget.Toast.LENGTH_LONG,
              ).show()
              true
            }
          }
        }
      }
    }
  }

  // ==================== Helpers ====================

  /**
   * Fallback: copies config from preferences when no user MPV directory is set.
   */
  private fun copyMPVConfigFromPreferences(assetRoot: File) {
    runCatching {
      File(assetRoot, "mpv.conf").apply {
        if (!exists()) createNewFile()
        val content = advancedPreferences.mpvConf.get()
        if (content.isNotBlank()) writeTextFileIfChanged(this, content)
      }
      File(assetRoot, "input.conf").apply {
        if (!exists()) createNewFile()
        val content = advancedPreferences.inputConf.get()
        if (content.isNotBlank()) writeTextFileIfChanged(this, content)
      }
      File(assetRoot, "scripts").mkdirs()
      File(assetRoot, "script-modules").mkdirs()
      File(assetRoot, "fonts").mkdirs()
      File(assetRoot, "shaders").mkdirs()
    }.onFailure { error -> Log.e(TAG, "Error creating fallback config files", error) }
  }

  private fun sanitizeInternalFontsDirectory(assetRoot: File) {
    val fontsDir = File(assetRoot, "fonts")
    if (!fontsDir.exists()) return
    fontsDir.listFiles()?.filter { it.isDirectory }?.forEach { nestedDir -> nestedDir.deleteRecursively() }
  }

  private fun clearDirectoryContents(directory: File) {
    directory.listFiles()?.forEach { child ->
      if (child.isDirectory) {
        child.deleteRecursively()
      } else {
        child.delete()
      }
    }
  }

  private fun isSafeDocumentFileName(name: String): Boolean =
    name.isNotBlank() && !name.contains('/') && !name.contains('\\')

  /**
   * Finds a subdirectory by name (case-insensitive) within a DocumentFile.
   */
  private fun findSubdirCaseInsensitive(
    parent: DocumentFile,
    name: String,
    children: Array<DocumentFile> = listTreeFilesSafely(parent),
  ): DocumentFile? =
    children.firstOrNull {
      it.isDirectory && it.name?.equals(name, ignoreCase = true) == true
    }

  /**
   * Finds a file by name (case-insensitive) within a DocumentFile.
   */
  private fun findFileCaseInsensitive(
    parent: DocumentFile,
    name: String,
    children: Array<DocumentFile> = listTreeFilesSafely(parent),
  ): DocumentFile? =
    children.firstOrNull {
      it.isFile && it.name?.equals(name, ignoreCase = true) == true
    }

  override fun onResume() {
    super.onResume()
    resumeInitializedPlayer()
    dispatchPendingInitialMediaLoadIfReady()
  }

  private fun resumeInitializedPlayer() {
    if ((!mpvInitialized && !isNativeEngineActive()) || !ownsPlaybackSession()) return
    if (!isInPictureInPictureMode && hasWindowFocus()) completePipExpansion()
    restoreForegroundVideoAndAmbientIfUnlocked()
    updateVolume()
    resumePlaybackAfterScreenUnlockIfNeeded()
    if (!screenUnlockPlaybackController.hasPendingResume()) wasPlayingBeforePause = false
  }

  /**
   * Updates the volume level to match the system volume.
   *
   * This method updates the current volume level by getting the current system volume
   * and adjusting the MPV volume accordingly. It ensures that the MPV volume is set
   * to the maximum allowed value if the system volume is lower than the maximum.
   */
  private fun updateVolume() {
    val volume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
    viewModel.syncCurrentVolumeState()
    if (volume < viewModel.maxVolume) {
      viewModel.changeMPVVolumeTo(MAX_MPV_VOLUME)
    }
  }

  private fun isMiniPlayerEnabled(): Boolean {
    return if (isCurrentPlaybackAudio()) {
      true
    } else {
      playerPreferences.enableVideoMiniPlayer.get()
    }
  }

  private fun isBackgroundPlaybackEnabled(): Boolean =
    if (isCurrentPlaybackAudio()) audioPreferences.audioBackgroundPlayback.get()
    else audioPreferences.backgroundPlayback.get()

  private fun isCurrentPlaybackAudio(): Boolean =
    when (currentDeclaredMediaKind()) {
      DeclaredPlaybackMediaKind.AUDIO -> true
      DeclaredPlaybackMediaKind.VIDEO -> false
      DeclaredPlaybackMediaKind.UNKNOWN -> viewModel.isAudioOnly.value
    }

  private fun currentDeclaredMediaKind(): DeclaredPlaybackMediaKind {
    val sessionKind = PlaybackSession.state.value.currentItem?.declaredMediaKind()
    if (sessionKind != null && sessionKind != DeclaredPlaybackMediaKind.UNKNOWN) return sessionKind

    val source = intent.dataString ?: currentPlayableUri ?: fileName
    if (source.isBlank()) return sessionKind ?: DeclaredPlaybackMediaKind.UNKNOWN
    val intentKind =
      PlaybackItem
        .fromUri(
          uri = source,
          title = fileName,
          mimeType = intent.type,
        ).declaredMediaKind()
    return if (intentKind != DeclaredPlaybackMediaKind.UNKNOWN) intentKind else sessionKind ?: intentKind
  }

  private fun isDeviceScreenOffOrLocked(): Boolean {
    val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
    return keyguardManager.isDeviceLocked || !powerManager.isInteractive
  }

  private fun activeEnginePausedState(): Boolean? =
    PlayerLifecyclePolicy.activeEnginePausedState(
      activeEngine = activeEngineMode,
      nativePlayWhenReady = nativeEngineOrNull()?.currentPlayer?.let { player ->
        if (player.playbackState == androidx.media3.common.Player.STATE_ENDED) null else player.playWhenReady
      },
      mpvPaused = viewModel.paused,
    )

  private fun setActiveEnginePlaying(playing: Boolean) {
    if (isNativeEngineActive()) {
      nativeEngineOrNull()?.setPlaying(playing)
    } else {
      PlaybackSession.setPropertyBoolean("pause", !playing)
    }
  }

  private fun pauseActiveEngine() {
    if (isNativeEngineActive()) {
      val engine = nativeEngineOrNull()
      if (engine != null) {
        engine.setPlaying(false)
      } else {
        viewModel.pause()
      }
    } else {
      viewModel.pause()
    }
  }

  private fun restoreForegroundVideoAndAmbientIfUnlocked(): Boolean {
    if ((!mpvInitialized && !isNativeEngineActive()) || !ownsPlaybackSession() || isDeviceScreenOffOrLocked()) return false
    val shouldAutoResumePlayback = wasStoppedInBackground && playerPreferences.autoplayAfterScreenUnlock.get()
    wasStoppedInBackground = false
    if (playerPreferences.autoplayAfterScreenUnlock.get()) autoResumeRevokedForCurrentLoad = false
    val stoppedForMs =
      if (playerStoppedAtElapsedRealtime > 0L) {
        android.os.SystemClock.elapsedRealtime() - playerStoppedAtElapsedRealtime
      } else {
        0L
      }
    playerStoppedAtElapsedRealtime = 0L
    val audioMedia = viewModel.isAudioOnly.value || isCurrentMediaKnownAudio() || isKnownAudioLaunch(intent)
    if (PlayerLifecyclePolicy.shouldRebuildRendererAfterBackground(stoppedForMs, audioMedia)) {
      Log.w(TAG, "Rebuilding video renderer after ${stoppedForMs}ms in the background")
      if (shouldAutoResumePlayback) {
        pendingAutoResumeAfterBackgroundRebuild = true
        pendingAutoResumePlaybackAfterRebuild = true
        pendingAutoResumeAfterRebuild = true
        pendingAutoResumePlayback = true
        pendingAutoResumeAfterLongBackground = true
        pendingAutoResumeMediaIdentifier = mediaIdentifier
      }
      requestRendererRebuildAfterBackground()
      viewModel.setAmbientLifecycleActive(true)
      return true
    }
    if (isNativeEngineActive()) {
      val nativeEngine = nativeEngineOrNull()
      val nativePlayer = nativeEngine?.currentPlayer
      val shouldRecoverNative =
        PlayerLifecyclePolicy.shouldRecoverNativePlayback(
          hasCurrentMediaItem = nativePlayer?.currentMediaItem != null,
          playbackIsIdle = nativePlayer?.playbackState == androidx.media3.common.Player.STATE_IDLE,
          mediaLoadInProgress = mediaLoadJob?.isActive == true,
        )
      val hasPlayableSource = !currentPlayableUri.isNullOrBlank() || !intent?.dataString.isNullOrBlank()
      if (shouldRecoverNative && hasPlayableSource) {
        Log.w(TAG, "Recovering Native video after foreground return from a missing or idle player")
        if (shouldAutoResumePlayback) {
          pendingAutoResumeAfterBackgroundRebuild = true
          pendingAutoResumePlaybackAfterRebuild = true
          pendingAutoResumeAfterRebuild = true
          pendingAutoResumePlayback = true
          pendingAutoResumeAfterLongBackground = true
          pendingAutoResumeMediaIdentifier = mediaIdentifier
        }
        requestRendererRebuildAfterBackground()
        viewModel.setAmbientLifecycleActive(true)
        return true
      }
      setNativeVideoSurfaceVisible(true)
      nativeEngineOrNull()?.let { engine ->
        engine.refreshAfterConfigurationChange()
        val player = engine.currentPlayer
        if (shouldAutoResumePlayback &&
          player.currentMediaItem != null &&
          player.playbackState != androidx.media3.common.Player.STATE_ENDED &&
          !player.isPlaying &&
          !(viewModel.isAudioOnly.value || isCurrentMediaKnownAudio() || isKnownAudioLaunch(intent))
        ) {
          engine.setPlaying(true)
        }
      }
      pendingNativeForegroundPlayIntent = null
    } else {
      PlaybackSession.markForeground()
      enableVideoAfterBackground()
      if (shouldAutoResumePlayback && viewModel.paused == true && !isFinishing && !isUserFinishing && !(viewModel.isAudioOnly.value || isCurrentMediaKnownAudio() || isKnownAudioLaunch(intent))) {
        viewModel.unpause()
      }
    }
    restoreForegroundResumePositionIfNeeded()
    viewModel.setAmbientLifecycleActive(true)
    return true
  }

  private fun requestRendererRebuildAfterBackground() {
    pendingRendererRebuildAfterBackground = true
    val nativeActive = isNativeEngineActive()
    if (nativeActive) setNativeVideoSurfaceVisible(true)
    val surfaceReady = if (nativeActive) isNativeVideoSurfaceReady() else player.isSurfaceReady
    if (!PlayerLifecyclePolicy.shouldWaitForSurfaceBeforeRebuild(surfaceReady)) {
      pendingRendererRebuildAfterBackground = false
      rebuildRendererAfterLongBackground()
      restoreForegroundResumePositionIfNeeded()
    } else {
      Log.w(TAG, "Deferring renderer rebuild until the playback surface is ready")
    }
  }

  private fun currentForegroundRecoveryPositionSeconds(): Double? {
    val session = PlaybackSession.state.value
    val nativeActive = isNativeEngineActive()
    val nativeEngine = nativeEngineOrNull().takeIf { nativeActive }
    return PlayerLifecyclePolicy.liveForegroundRecoveryPositionSeconds(
      activeEngine = if (nativeActive) PlaybackEngineMode.NATIVE else PlaybackEngineMode.MPV,
      requestedMediaId = mediaIdentifier,
      mpvSessionPhase = session.phase,
      mpvSessionMediaId = session.currentItem?.stableId,
      mpvLivePositionSeconds = if (nativeActive) null else PlaybackSession.getPropertyDouble("time-pos"),
      nativeMediaId = nativeEngine?.currentPlayer?.currentMediaItem?.mediaId,
      nativePositionMs = nativeEngine?.positionForPersistenceMs(),
    )
  }

  private fun rebuildRendererAfterLongBackground() {
    if (pendingInitialMediaLoad != null) {
      dispatchPendingInitialMediaLoadIfReady()
      return
    }
    if (pendingInitialM3uExpansion && mediaLoadJob?.isActive == true) return
    val playable = currentPlayableUri?.takeIf { it.isNotBlank() } ?: intent?.dataString?.takeIf { it.isNotBlank() }
    if (playable.isNullOrBlank() || isFinishing || isDestroyed || !ownsPlaybackSession()) return
    val mpvPaused = viewModel.paused == true || PlaybackSession.getPropertyBoolean("pause") == true
    val nativePlayIntent = pendingNativeForegroundPlayIntent
    pendingNativeForegroundPlayIntent = null
    val nativePaused = nativePlayIntent?.let { wasPlaying -> !wasPlaying } ?: activeEnginePausedState()
    val autoResumeMediaMatches =
      pendingAutoResumeMediaIdentifier == null || pendingAutoResumeMediaIdentifier == mediaIdentifier
    val autoResumeAfterBackgroundRebuild =
      (pendingAutoResumeAfterBackgroundRebuild ||
        pendingAutoResumePlaybackAfterRebuild ||
        pendingAutoResumeAfterRebuild ||
        pendingAutoResumePlayback ||
        pendingAutoResumeAfterLongBackground) &&
        autoResumeMediaMatches &&
        playerPreferences.autoplayAfterScreenUnlock.get() &&
        !isDeviceScreenOffOrLocked() && ownsPlaybackSession()
    pendingAutoResumeAfterBackgroundRebuild = false
    pendingAutoResumePlaybackAfterRebuild = false
    pendingAutoResumeAfterRebuild = false
    pendingAutoResumePlayback = false
    pendingAutoResumeAfterLongBackground = false
    pendingAutoResumeMediaIdentifier = null
    val pausedBase = if (isNativeEngineActive()) nativePaused ?: mpvPaused else mpvPaused
    val paused = if (autoResumeAfterBackgroundRebuild) false else pausedBase
    pendingAutoResumeForCurrentLoad = autoResumeAfterBackgroundRebuild
    val captured = pendingForegroundResumePositionSeconds
    pendingForegroundResumePositionSeconds = null
    val positionSeconds =
      PlayerLifecyclePolicy.foregroundRecoveryPositionSeconds(
        livePositionSeconds = currentForegroundRecoveryPositionSeconds(),
        capturedSnapshotSeconds = captured,
      ) ?: 0.0
    val restore = PlaybackPositionRestoreOverride(
      positionSeconds = positionSeconds.takeIf { it.isFinite() && it > 0.0 },
      paused = paused,
    )
    pendingVideoTrackRestoreAfterRebuild = lastVid > 0
    if (isNativeEngineActive()) {
      nativeEngineOrNull()?.refreshAfterConfigurationChange()
    }
    startMediaLoad(
      playableUri = playable,
      originalUri = playable,
      expandM3u = pendingInitialM3uExpansion,
      positionRestoreOverride = restore,
      preserveTorrentSession = activeTorrentSourceUri != null,
    )
  }

  private fun isAutoResumeCommitEligible(): Boolean =
    playerPreferences.autoplayAfterScreenUnlock.get() &&
      !autoResumeRevokedForCurrentLoad &&
      !isFinishing &&
      !isDestroyed &&
      lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
      !isDeviceScreenOffOrLocked() &&
      ownsPlaybackSession()

  private fun resolvePositionRestoreOverrideForLoad(
    override: PlaybackPositionRestoreOverride?,
    autoResumeRequested: Boolean,
  ): PlaybackPositionRestoreOverride? {
    if (!autoResumeRequested || override?.paused != false) return override
    return if (isAutoResumeCommitEligible()) override else override.copy(paused = true)
  }

  private fun rememberResumeAfterUnlockBeforeForcedPause() {
    screenUnlockPlaybackController.onScreenTurnedOff(
      autoplayAfterScreenUnlockEnabled = playerPreferences.autoplayAfterScreenUnlock.get(),
      wasPlayingBeforePause = wasPlayingBeforePause,
      isCurrentlyPaused = activeEnginePausedState(),
      backgroundPlaybackActive = false,
      isUserFinishing = isUserFinishing,
      isFinishing = isFinishing,
      isAudioMedia = viewModel.isAudioOnly.value || isCurrentMediaKnownAudio() || isKnownAudioLaunch(intent),
    )
    wasPlayingBeforePause = activeEnginePausedState() == false || wasPlayingBeforePause
  }

  private fun resumePlaybackAfterScreenUnlockIfNeeded() {
    resumeAfterUnlockJob?.cancel()
    if (!screenUnlockPlaybackController.hasPendingResume()) return

    resumeAfterUnlockJob =
      lifecycleScope.launch {
        repeat(50) {
          val deviceLocked = isDeviceScreenOffOrLocked()
          if (screenUnlockPlaybackController.consumeResumeAfterUnlockIfReady(deviceLocked)) {
            wasPlayingBeforePause = false
            if (activeEnginePausedState() == true && !isFinishing && !isUserFinishing) {
              if (isNativeEngineActive()) {
                if (requestAudioFocus()) nativeEngineOrNull()?.setPlaying(true)
              } else {
                viewModel.unpause()
              }
            }
            return@launch
          }
          if (!screenUnlockPlaybackController.hasPendingResume()) return@launch
          delay(100)
        }
      }
  }

  /**
   * Processes intent extras to set initial playback position, subtitles, and HTTP headers.
   *
   * This method checks the intent extras for the following keys:
   * - "position": The initial playback position in seconds.
   * - "subs": A list of subtitle URIs to add.
   * - "subs.enable": A list of subtitle URIs to enable.
   * - "headers": A list of HTTP headers to set for network playback.
   *
   * @param extras Bundle containing intent extras
   */
  private fun setIntentExtras(extras: Bundle?) {
    if (extras == null) return

    extras.getInt("position", POSITION_NOT_SET).takeIf { it != POSITION_NOT_SET }?.let {
      PlaybackSession.setPropertyInt("time-pos", it / MILLISECONDS_TO_SECONDS)
    }

    addSubtitlesFromExtras(extras)
    setHttpHeadersFromExtras(extras)
  }

  /**
   * Adds subtitle tracks from intent extras.
   *
   * This method checks the intent extras for the "subs" key, which contains a list
   * of subtitle URIs to add. It also checks for the "subs.enable" key, which contains
   * a list of subtitle URIs to enable.
   *
   * @param extras Bundle containing subtitle URIs
   */
  private fun addSubtitlesFromExtras(extras: Bundle) {
    if (!extras.containsKey("subs") && !extras.containsKey("subs.enable")) return

    val subList = extractSubtitleUriList(extras, "subs")
    val subsToEnable = extractSubtitleUriList(extras, "subs.enable")
    val hasSubsToEnable = extras.containsKey("subs.enable")
    val subtitleEntries =
      IntentSubtitleLoadPolicy.entriesToLoad(
        subtitles = subList,
        enabledSubtitles = subsToEnable,
        hasEnabledSubtitleExtra = hasSubsToEnable,
      )

    intentSubtitleJob?.cancel()
    intentSubtitleJob =
      lifecycleScope.launch(Dispatchers.IO) {
        for (entry in subtitleEntries) {
          if (!isActive) break
          // Route through PlayerViewModel so both MPV and the native Media3 subtitle renderer
          // receive external/content/downloaded subtitles. The old direct sub-add path silently
          // did nothing whenever the native engine owned playback.
          runCatching {
            viewModel.addSubtitleSuspend(entry.value, select = entry.select, silent = true)
          }.onFailure { error ->
            Log.w(TAG, "Failed to add subtitle from intent extras: ${entry.value}", error)
          }
        }
      }
  }

  private fun extractSubtitleUriList(extras: Bundle, key: String): List<Uri> {
    val fromParcelableArray = runCatching { Utils.getParcelableArray<Uri>(extras, key).toList() }.getOrNull()
    if (!fromParcelableArray.isNullOrEmpty()) return fromParcelableArray

    val fromParcelableList = runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        extras.getParcelableArrayList(key, Uri::class.java)
      } else {
        @Suppress("DEPRECATION")
        extras.getParcelableArrayList<Uri>(key)
      }
    }.getOrNull()
    if (!fromParcelableList.isNullOrEmpty()) return fromParcelableList

    val fromStringArray = extras.getStringArray(key)?.mapNotNull { runCatching { Uri.parse(it) }.getOrNull() }
    if (!fromStringArray.isNullOrEmpty()) return fromStringArray

    val fromStringList = extras.getStringArrayList(key)?.mapNotNull { runCatching { Uri.parse(it) }.getOrNull() }
    if (!fromStringList.isNullOrEmpty()) return fromStringList

    return emptyList()
  }

  private fun extractSubtitleStringArray(extras: Bundle, vararg keys: String): Array<String> {
    for (key in keys) {
      extras.getStringArray(key)?.let { return it }
      extras.getStringArrayList(key)?.let { return it.toTypedArray() }
    }
    return emptyArray()
  }

  /**
   * Sets HTTP headers from intent extras for network playback.
   *
   * This method checks the intent extras for the "headers" key, which contains a list
   * of HTTP headers to set. It sets the User-Agent header and any additional headers
   * specified in the list.
   *
   * Also automatically adds Referer header based on the URL origin if not already provided.
   *
   * @param extras Bundle containing HTTP headers
   */
  private fun setHttpHeadersFromExtras(extras: Bundle?) {
    val uri = extractUriFromIntent(intent)
    val headers = buildPlaybackHeaders(uri, PlaybackHttpHeaders.fromFlatPairs(extras?.getStringArray("headers")))
    applyHttpHeaders(headers)
  }

  /**
   * Sets HTTP headers for a specific URI (used for playlist items).
   * Automatically extracts and sets the Referer header based on the URI origin.
   *
   * @param uri The URI to extract referer from and set headers for
   */
  private fun setHttpHeadersForUri(uri: Uri) {
    if (!HttpUtils.isNetworkStream(uri)) {
      applyHttpHeaders(emptyMap())
      return
    }

    val playlistItem = getPlaylistItemByUri(uri)
    val itemHeaders =
      PlaybackSession.queue.value.items
        .getOrNull(playlistIndex)
        ?.headers
        .orEmpty()
    val storedHeaders =
      getEffectiveUserAgent(playlistItem)
        ?.let { userAgent -> mapOf("User-Agent" to userAgent) }
        .orEmpty()
    applyHttpHeaders(buildPlaybackHeaders(uri, itemHeaders, storedHeaders))
  }

  /**
   * Parses the file path from the intent.
   *
   * This method checks the intent action and data to determine the file path.
   * It supports the following actions:
   * - ACTION_VIEW: The file path is contained in the intent data.
   * - ACTION_SEND: The file path is contained in the intent extras.
   *
   * @param intent The intent containing the file URI
   * @return The resolved file path, or null if not found
   */
  private fun parsePathFromIntent(intent: Intent): String? =
    intent
      .getStringExtra("local_media_path")
      ?.takeIf { path -> File(path).canRead() }
      ?: when (intent.action) {
        // A value returned here is retained in PlaybackItem. Never detach an fd at this stage:
        // fdclose:// handles are closed by mpv after a load and cannot survive replay/reopen.
        // PlaybackSession opens one fresh descriptor immediately before every actual load.
        Intent.ACTION_VIEW -> intent.data?.resolveUri(this, allowFdFallback = false)
        Intent.ACTION_SEND -> parsePathFromSendIntent(intent)
        else -> intent.getStringExtra("uri")
      }

  /**
   * Parses the file path from a SEND intent.
   *
   * This method checks the intent extras for the file path.
   *
   * @param intent The SEND intent
   * @return The resolved file path, or null if not found
   */
  private fun parsePathFromSendIntent(intent: Intent): String? =
    if (intent.hasExtra(Intent.EXTRA_STREAM)) {
      val uri =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
          intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
          @Suppress("DEPRECATION")
          intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        }
      uri?.resolveUri(this@PlayerActivity, allowFdFallback = false)
    } else {
      extractSharedTextUri(intent)?.resolveUri(this, allowFdFallback = false)
    }

  private fun extractSharedTextUri(intent: Intent): Uri? =
    intent
      .getStringExtra(Intent.EXTRA_TEXT)
      ?.let(SharedUrlExtractor::normalizeInput)
      ?.takeIf(String::isNotBlank)
      ?.toUri()
      ?.takeIf { uri -> uri.isHierarchical && !uri.isRelative }

  /**
   * Extracts and resolves the file name from the intent.
   *
   * @param intent The intent containing the file URI
   * @return The display name of the file, or empty string if not found
   */
  private fun getFileName(intent: Intent): String {
    // First check if a custom title/filename was provided via intent extras
    intent.getStringExtra("title")?.let { return it }
    intent.getStringExtra("filename")?.let { return it }

    // MediaStore launches already carry a local path; use its basename rather than showing a
    // provider row ID while MPV is still opening the content URI.
    intent.getStringExtra("local_media_path")
      ?.takeIf { it.isNotBlank() }
      ?.let { File(it).name.takeIf(String::isNotBlank) }
      ?.let { return it }

    val uri = extractUriFromIntent(intent) ?: return ""

    // Avoid a document-provider query on the Activity launch path. MPV supplies
    // the resolved title after loading; this is only the immediate fallback.
    return extractFileNameFromUri(uri)
  }

  /**
   * Extracts filename from URI, handling URL encoding and network URLs properly.
   * For network streams, returns a temporary name that will be updated async via HTTP headers.
   *
   * @param uri The URI to extract filename from
   * @return The extracted filename
   */
  private fun extractFileNameFromUri(uri: Uri): String {
    // For HTTP/HTTPS URLs, extract from path (will be updated async via HTTP headers)
    if (HttpUtils.isNetworkStream(uri)) {
      // Get the last path segment and decode URL encoding
      val path = uri.path ?: return uri.host ?: "Network Stream"
      val lastSegment = path.substringAfterLast("/")

      if (lastSegment.isNotBlank()) {
        // Decode URL encoding (e.g., %20 -> space)
        return try {
          java.net.URLDecoder
            .decode(lastSegment, "UTF-8")
            .substringBefore("?") // Remove query parameters
            .substringBefore("#") // Remove fragments (only for network streams)
            .takeIf { it.isNotBlank() } ?: uri.host ?: "Network Stream"
        } catch (e: Exception) {
          lastSegment
            .substringBefore("?")
            .substringBefore("#")
        }
      }

      // If no filename in path, use hostname
      return uri.host ?: "Network Stream"
    }

    // For file:// and content:// URIs - preserve # characters as they're part of the filename
    val lastSegment = uri.lastPathSegment?.substringAfterLast("/") ?: uri.path ?: "Unknown Video"

    // For local files, only decode URL encoding but preserve # characters
    return try {
      java.net.URLDecoder.decode(lastSegment, "UTF-8")
    } catch (e: Exception) {
      lastSegment
    }
  }

  /**
   * Gets the display title for a playlist item URI.
   * If Room metadata exists for the current playlist, the stored playlist item title wins.
   *
   * @param uri The URI to get the title for
   * @return The display name/title of the file
   */
  internal fun getPlaylistItemTitle(uri: Uri): String {
    getPlaylistItemByUri(uri)?.fileName?.takeIf { it.isNotBlank() }?.let { return it }

    val idx = playlist.indexOf(uri)
    if (idx != -1 && idx < networkPlaylistTitles.size) {
      networkPlaylistTitles[idx].takeIf { it.isNotBlank() }?.let { return it }
    }

    // Try content resolver first for content:// URIs
    getDisplayNameFromUri(uri)?.let { return it }

    // Extract filename from URL/URI
    return extractFileNameFromUri(uri)
  }

  internal fun getPlaylistItemTvgLogo(index: Int): String? = playlistItems.getOrNull(index)?.tvgLogo

  private fun getPlaylistItemByIndex(index: Int): PlaylistItemEntity? = playlistItems.getOrNull(index)

  private fun getPlaylistItemByUri(uri: Uri): PlaylistItemEntity? {
    val currentItem = getPlaylistItemByIndex(playlistIndex)
    if (currentItem != null && isSameUriOrLocalPath(currentItem.filePath, uri)) {
      return currentItem
    }
    return playlistItems.firstOrNull { isSameUriOrLocalPath(it.filePath, uri) }
  }

  private fun isSameUriOrLocalPath(
    filePath: String,
    uri: Uri,
  ): Boolean {
    if (filePath == uri.toString()) return true
    val path1 =
      if (filePath.startsWith("content://") || filePath.startsWith("file://")) {
        Uri.parse(filePath).extractLocalPath()
      } else {
        filePath
      }
    val path2 =
      if (uri.scheme == "content" || uri.scheme == "file") {
        uri.extractLocalPath()
      } else {
        uri.toString()
      }
    return path1 != null && path2 != null && path1 == path2
  }

  private fun getEffectiveUserAgent(item: PlaylistItemEntity?): String? =
    item?.userAgent?.takeIf { it.isNotBlank() }
      ?: playlistEntity?.userAgent?.takeIf { it.isNotBlank() }

  private fun buildPlaybackHeaders(
    uri: Uri?,
    vararg sources: Map<String, String>,
  ): Map<String, String> {
    if (!HttpUtils.isNetworkStream(uri)) return emptyMap()
    var headers = PlaybackHttpHeaders.merge(*sources)
    headers = PlaybackHttpHeaders.withDefault(headers, "Referer", HttpUtils.extractRefererDomain(uri))
    headers = PlaybackHttpHeaders.withDefault(headers, "User-Agent", NetworkUserAgent.resolve(this))
    return headers
  }

  private fun applyHttpHeaders(headers: Map<String, String>) {
    PlaybackSession.setPropertyString("user-agent", PlaybackHttpHeaders.userAgent(headers).orEmpty())
    PlaybackSession.setPropertyString("http-header-fields", PlaybackHttpHeaders.toMpvHeaderFields(headers))

    if (headers.isNotEmpty()) {
      Log.d(TAG, "Applied HTTP headers (ua=${PlaybackHttpHeaders.userAgent(headers) != null}, count=${headers.size})")
    }
  }

  private fun getPreferredCurrentTitle(): String =
    PlaybackSession.queue.value.currentItem?.title?.takeIf {
      PlaybackSession.queue.value.isExplicitQueue && it.isNotBlank()
    }
      ?: getPlaylistItemByIndex(playlistIndex)?.fileName?.takeIf { it.isNotBlank() }
      ?: networkPlaylistTitles.getOrNull(playlistIndex)?.takeIf { it.isNotBlank() }
      ?: fileName

  private fun isCurrentRadioPlayback(): Boolean {
    val queue = PlaybackSession.queue.value
    val item = PlaybackSession.state.value.currentItem ?: queue.currentItem
    return (queue.isM3u || isM3uPlaylist) && item?.isDefinitelyAudioOnly() == true ||
      (intent.getBooleanExtra("radio_stream", false) &&
        (item == null || item.originalUri == intent.dataString))
  }

  private fun shouldForceCurrentMediaTitle(): Boolean =
    !isCurrentRadioPlayback() && (
      getPlaylistItemByIndex(playlistIndex)?.fileName?.isNotBlank() == true ||
        getExplicitIntentTitle() != null ||
        (!isCurrentStreamM3U() && !HttpUtils.shouldPreferResolvedMediaTitle(extractUriFromIntent(intent), fileName))
    )

  private fun getExplicitIntentTitle(): String? =
    intent.getStringExtra("title")?.takeIf { !HttpUtils.isLikelyJunkTitle(it) }
      ?: intent.getStringExtra("filename")?.takeIf { !HttpUtils.isLikelyJunkTitle(it) }

  /**
   * Plays a playlist item by index.
   *
   * @param index The index of the playlist item to play
   */
  override fun playQueueItem(index: Int) {
    if (index in playlist.indices) {
      loadPlaylistItem(index)
    }
  }

  override fun reloadCurrentYtdlFormat(format: String): Boolean {
    if (MpvConfigOverridePolicy.isOwnedByMpvConf("ytdl-format")) return false
    val session = PlaybackSession.state.value
    val item = session.currentItem ?: return false
    if (session.phase !in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND) ||
      sequenceOf(item.originalUri, item.playableUri).none(YtdlpManager::requiresYtdlp)
    ) {
      return false
    }

    val duration =
      PlaybackSession.getPropertyDouble("duration")
        ?: PlaybackSession.getPropertyInt("duration")?.toDouble()
    val position =
      if (duration != null && duration > 0.0) {
        PlaybackSession.getPropertyDouble("time-pos")
          ?: PlaybackSession.getPropertyInt("time-pos")?.toDouble()
      } else {
        null
      }
    val restoreOverride =
      PlaybackPositionRestoreOverride(
        positionSeconds = position,
        paused = PlaybackSession.getPropertyBoolean("pause") ?: session.paused,
      )

    if (!beginMediaRequest()) return false
    val requestGeneration = mediaRequestGeneration
    mediaLoadJob?.cancel()
    cancelPlaybackLoadRecovery()
    isReady = false
    playWhenFileLoaded = true
    viewModel.onVideoLoadStarted()
    mediaLoadJob =
      lifecycleScope.launch(mediaLoadDispatcher) {
        try {
          issuePlaybackLoad(
            item = item,
            attempt = 0,
            requestGeneration = requestGeneration,
            legacyMediaIdentifier = legacyMediaIdentifier,
            ytdlFormat = format,
            positionRestoreOverride = restoreOverride,
          )
        } catch (cancellation: CancellationException) {
          throw cancellation
        } catch (error: Exception) {
          Log.e(TAG, "Unable to reload yt-dlp format: $format", error)
          withContext(Dispatchers.Main) {
            if (!isCurrentMediaRequest(requestGeneration)) return@withContext
            playWhenFileLoaded = false
            isReady = PlaybackSession.state.value.phase in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND)
            viewModel.onVideoLoadCompleted()
            viewModel.showToast(getString(R.string.toast_playback_load_failed))
          }
        }
      }
    return true
  }

  /**
   * Extracts the URI from the intent based on intent type.
   *
   * @param intent The intent to extract URI from
   * @return The extracted URI, or null if not found
   */
  private fun extractUriFromIntent(intent: Intent): Uri? {
    val streamUri =
      if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
        intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
      } else {
        @Suppress("DEPRECATION")
        intent.getParcelableExtra(Intent.EXTRA_STREAM)
      }

    return intent.data ?: streamUri ?: extractSharedTextUri(intent) ?: intent.getStringExtra("uri")?.toUri()
  }

  /**
   * Queries the content resolver to get the display name for a URI.
   *
   * @param uri The URI to query
   * @return The display name, or null if not found
   */
  private fun getDisplayNameFromUri(uri: Uri): String? =
    runCatching {
      contentResolver
        .query(
          uri.normalizeScheme(),
          arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
          null,
          null,
          null,
        )?.use { cursor ->
          if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.onFailure { e ->
      Log.e(TAG, "Error getting display name from URI", e)
    }.getOrNull()

  /**
   * Converts the intent URI to a playable URI string for MPV.
   *
   * @param intent The intent containing the file URI
   * @return A playable URI string, or null if unable to resolve
   */
  private fun getPlayableUri(intent: Intent): String? {
    val sourceUri = extractUriFromIntent(intent)?.normalizeScheme()
    sourceUri
      ?.toString()
      ?.takeIf { source -> isTorrentSource(source, intent.type) }
      ?.let { return it }

    // Keep provider URIs durable here. PlaybackSession opens a fresh descriptor
    // on its media-load dispatcher; opening it here blocks the UI thread.
    if (sourceUri?.scheme.equals("content", ignoreCase = true)) return sourceUri.toString()

    // MPV opens the local path on its media-load dispatcher; do not stat it on Main.
    intent.getStringExtra("local_media_path")
      ?.takeIf { path -> path.isNotBlank() }
      ?.let { return it }

    val uri = parsePathFromIntent(intent)
    if (uri == null) {
      Log.e(TAG, "Unable to resolve playable media URI: ${extractUriFromIntent(intent)}")
      viewModel.onVideoLoadCompleted()
      viewModel.showToast(getString(R.string.toast_playback_load_failed))
      return null
    }
    return uri
  }

  /**
   * Handles device configuration changes.
   *
   * @param newConfig The new configuration
   */
  override fun onConfigurationChanged(newConfig: Configuration) {
    super.onConfigurationChanged(newConfig)
    startupControlsTargetLandscape?.let { targetLandscape ->
      binding.root.post { revealStartupControlsWhenReady(targetLandscape) }
    }
    viewModel.onOrientationChanged()
    if (isNativeEngineActive()) {
      nativeEngineOrNull()?.refreshAfterConfigurationChange()
    }
    binding.root.post(::updateVideoAmbientPlayerBounds)
    if (isReady) {
      handleConfigurationChange()
    }
  }

  /**
   * Handles configuration changes by updating video aspect ratio.
   */
  private fun handleConfigurationChange() {
    if (!isInPictureInPictureMode) {
      // Configuration changes don't affect aspect ratio
    } else {
      viewModel.hideControls()
    }
  }

  // ==================== MPV Event Observers ====================

  /**
   * Observer callback for MPV property changes (Long values).
   * Handles video width and height changes.
   *
   * @param property The property name that changed
   * @param value The new Long value
   */
  @Suppress("UnusedParameter")
  internal fun onObserverEvent(
    property: String,
    value: Long,
  ) {
    when (property) {
      "video-params/w",
      "video-params/h",
      -> {
        // Safety check: don't access MPV during cleanup
        if (!mpvInitialized || player.isExiting || isFinishing) return
        scheduleVideoParamRefresh(reloadShaders = true)
      }
    }
  }

  /**
   * Observer callback for MPV property changes (Boolean values).
   * Handles pause state and end-of-file events.
   *
   * @param property The property name that changed
   * @param value The new Boolean value
   */
  internal fun onObserverEvent(
    property: String,
    value: Boolean,
  ) {
    when (property) {
      "pause" -> {
        handlePauseStateChange(value)
      }
      "eof-reached" -> handleEndOfFile(value)
      "user-data/mpv/console/open" -> {
        if (!value) {
          if (advancedPreferences.enabledStatisticsPage.get() == 7) {
            advancedPreferences.enabledStatisticsPage.set(0)
          }
        } else {
          if (advancedPreferences.enabledStatisticsPage.get() != 7) {
            advancedPreferences.enabledStatisticsPage.set(7)
          }
        }
      }
    }
  }

  /**
   * Handles pause state changes by managing screen-on flag and MediaSession state.
   *
   * @param isPaused true if playback is paused, false if playing
   */
  private fun handlePauseStateChange(isPaused: Boolean) {
    if (isPaused) {
      // A failed load is paused without a user pause; leave the window unchanged so recovery can show its error.
      if (
        shouldClearKeepScreenOnForPause(
          phase = PlaybackSession.state.value.phase,
          keepScreenOnWhenPaused = playerPreferences.keepScreenOnWhenPaused.get(),
        )
      ) {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
      }
    } else {
      window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    updateMediaSessionPlaybackState(!isPaused)
    runCatching {
      if (isInPictureInPictureMode) {
        pipHelper.updatePictureInPictureParams()
      }
    }.onFailure { /* Silently ignore PiP update failures */ }

    jellyfinSessionReporter?.let { reporter ->
      reporter.reportPlaybackProgress(currentJellyfinPositionMs(), isPaused)
    }
  }

  /**
   * Handles end-of-file event by playing next in playlist if available, otherwise finishing activity if configured.
   *
   * @param isEof true if end of file reached
   */
  private fun handleEndOfFile(
    isEof: Boolean,
    nativeDurationSecs: Int? = null,
    nativePositionSecs: Int? = null,
  ) {
    // MPV remains initialized during a Native handoff and can deliver a stale eof-reached event
    // while its hidden item is being drained. That callback must never finish the Activity or
    // tear down Media3; Native has its own end-of-item handling.
    if (activeEngineMode == PlaybackEngineMode.NATIVE) return
    if (!isEof) {
      eofAdvanceJob?.cancel()
      eofAdvanceJob = null
      isAdvancingAtEof = false
      return
    }
    if (isAdvancingAtEof) return
    if (isBackgroundPlaybackSessionActive) {
      // The detached session holds mpv, so it must run the repeat/autoplay decision; loading the
      // next item from here would fight its owner. It suppresses its own eof-reached observer
      // while an activity is in front, so delegate only in that window — otherwise the service
      // observer handles the same EOF and the queue would advance twice, skipping an item.
      if (MediaPlaybackService.activityForeground) {
        MediaPlaybackService.handleEndOfFileForForegroundOwner()
      }
      return
    }
    if (!MediaPlaybackService.activityForeground) return
    // A dropped network stream can drain the demuxer and flip eof-reached mid-file. Only a
    // position at (or within a couple of seconds of) the known duration is a real end.
    val durationSecs = nativeDurationSecs ?: viewModel.duration ?: 0
    val positionSecs = nativePositionSecs ?: viewModel.pos ?: 0
    if (durationSecs > 0 && positionSecs < durationSecs - 2) return
    if (fileName.isNotBlank()) saveVideoPlaybackState(fileName, immediate = true)

    val isAudiobook = PlaybackSession.state.value.currentItem?.let { item ->
      item.audiobook != null || item.directAudiobook != null
    } == true
    if (AudiobookPlayback.handleEndOfFile()) return
    val repeatMode = if (isAudiobook) RepeatMode.OFF else viewModel.repeatMode.value
    if (repeatMode == RepeatMode.ONE) {
      restartCurrentAtEof()
      return
    }

    val isAudio = viewModel.isAudioOnly.value || isKnownAudioLaunch(intent) || isCurrentMediaKnownAudio()
    val autoplay = if (isAudiobook) true else if (isAudio) playerPreferences.autoplayNextAudio.get() else playerPreferences.autoplayNextVideo.get()
    val repeatAll = repeatMode == RepeatMode.ALL

    if (playlist.isNotEmpty()) {
      val hasNext = PlaybackSession.hasNext()
      if ((autoplay && hasNext) || repeatAll) {
        isAdvancingAtEof = true
        playNextQueueItem()
      } else {
        finishAtEofIfRequested()
      }
      return
    }

    if (playerPreferences.playlistMode.get() && (autoplay || repeatAll)) {
      val sourceIntent = Intent(intent)
      val expectedMediaRequestGeneration = mediaRequestGeneration
      isAdvancingAtEof = true
      eofAdvanceJob =
        lifecycleScope.launch(Dispatchers.IO) {
          val path = parsePathFromIntent(sourceIntent)
          if (expectedMediaRequestGeneration != mediaRequestGeneration || !ownsPlaybackSession()) return@launch
          if (path != null) generatePlaylistFromFolderInternal(path, sourceIntent, expectedMediaRequestGeneration)
          withContext(Dispatchers.Main) {
            if (expectedMediaRequestGeneration != mediaRequestGeneration || !ownsPlaybackSession()) return@withContext
            val hasNext = PlaybackSession.hasNext()
            when {
              (autoplay && hasNext) || (repeatAll && playlist.isNotEmpty()) -> playNextQueueItem()
              repeatAll -> restartCurrentAtEof()
              else -> finishAtEofIfRequested()
            }
          }
        }
      return
    }

    if (repeatAll) restartCurrentAtEof() else finishAtEofIfRequested()
  }

  private fun restartCurrentAtEof() {
    isAdvancingAtEof = false
    if (isNativeEngineActive()) {
      nativeEngineOrNull()?.seekTo(0L)
      nativeEngineOrNull()?.setPlaying(true)
      return
    }
    PlaybackSession.command("seek", "0", "absolute")
    viewModel.unpause()
  }

  private fun finishAtEofIfRequested() {
    isAdvancingAtEof = false
    if (playerPreferences.closeAfterReachingEndOfVideo.get()) {
      finishAndRemoveTask()
    }
  }

  /**
   * Observer callback for MPV property changes (String values).
   * Handles Lua script invocations.
   *
   * @param property The property name that changed
   * @param value The new String value
   */
  internal fun onObserverEvent(
    property: String,
    value: String,
  ) {
    when (property) {
      "sub-text" -> {
        if (isSecondarySubtitleActive()) {
          val primaryPosition = subtitlesPreferences.subPos.get()
          val width = player.width.takeIf { it > 0 }?.toFloat()
          val height = player.height.takeIf { it > 0 }?.toFloat()
          applySubtitlePositions(primaryPosition, width, height)
        }
        if (value.isBlank()) viewModel.clearEmbeddedSubtitleTranslationCue()
        else viewModel.translateEmbeddedSubtitleCue(value)
      }
      else -> {
        when (property.substringBeforeLast("/")) {
          "user-data/Mpv∞" -> viewModel.handleLuaInvocation(property, value)
        }
      }
    }
  }

  /**
   * Observer callback for MPV property changes (MPVNode values).
   *
   * This method is called when an MPV property (with MPVNode value) changes.
   * Extend this method to handle properties as needed.
   *
   * @param property The property name that changed
   * @param value The new MPVNode value
   */
  @Suppress("UnusedParameter")
  internal fun onObserverEvent(
    property: String,
    value: MPVNode,
  ) {
    // Currently no MPVNode properties are handled
  }

  /**
   * Observer callback for MPV property changes (Double values).
   *
   * This method is called when an MPV property (with Double value) changes.
   * Extend this method to handle properties as needed.
   *
   * @param property The property name that changed
   * @param value The new Double value
   */
  @Suppress("UnusedParameter")
  internal fun onObserverEvent(
    property: String,
    value: Double,
  ) {
    // Handle Double properties
    when (property) {
      "video-params/aspect" -> {
        // Safety check: don't access MPV during cleanup
        if (!mpvInitialized || player.isExiting || isFinishing) return
        scheduleVideoParamRefresh(reloadShaders = false)
      }
      "container-fps" -> {
        if (!mpvInitialized || player.isExiting || isFinishing) return
        player.updateSurfaceFrameRateHint()
      }
      "sub-scale" -> {
        if (isSecondarySubtitleActive()) {
          val primaryPosition = subtitlesPreferences.subPos.get()
          val width = player.width.takeIf { it > 0 }?.toFloat()
          val height = player.height.takeIf { it > 0 }?.toFloat()
          applySubtitlePositions(primaryPosition, width, height)
        }
      }
    }
  }

  @Synchronized
  private fun scheduleVideoParamRefresh(reloadShaders: Boolean) {
    pendingVideoParamRefreshRequiresShaderReload =
      pendingVideoParamRefreshRequiresShaderReload ||
      reloadShaders

    videoParamRefreshJob?.cancel()
    videoParamRefreshJob =
      lifecycleScope.launch {
        delay(100)
        if (!mpvInitialized || player.isExiting || isFinishing) return@launch

        val aspect =
          withContext(playbackRenderDispatcher) {
            player.getVideoOutAspect()
          }
        Log.d(TAG, "Coalesced video params refresh, aspect: $aspect")
        pipHelper.updatePictureInPictureParams()

        val aspectOverride =
          withContext(playbackRenderDispatcher) {
            PlaybackSession.getPropertyDouble("video-aspect-override") ?: -1.0
          }
        if (playerPreferences.orientation.get() == PlayerOrientation.Video &&
          aspect != null &&
          aspectOverride <= 0.0
        ) {
          setOrientation()
        }

        if (pendingVideoParamRefreshRequiresShaderReload) {
          pendingVideoParamRefreshRequiresShaderReload = false
          withContext(playbackRenderDispatcher) {
            player.applyAnime4KShaders()
            viewModel.restartHdrScreenOutputAndAmbientIfActive()
          }
        }
      }
  }

  /**
   * Observer callback for MPV property changes (no value parameter).
   * Handles properties with no value parameter.
   *
   * @param property The property name that changed
   */
  internal fun onObserverEvent(property: String) {
    // Currently no properties use this signature
  }

  /**
   * Handles MPV core events such as file loaded and playback restart.
   *
   * Called by the player when critical playback events occur.
   *
   * @param eventId The MPV event ID
   */
  internal fun event(eventId: Int) {
    when (eventId) {
      MPVLib.MpvEvent.MPV_EVENT_FILE_LOADED -> {
        val loadGeneration = PlaybackSession.state.value.activeGeneration
        if (!PlaybackSession.isCurrentGeneration(loadGeneration)) return
        val recovery = pendingMediaLoadRecovery
        if (recovery?.generation == loadGeneration) cancelPlaybackLoadRecovery()
        eofAdvanceJob?.cancel()
        eofAdvanceJob = null
        isAdvancingAtEof = false
        isReady = true
        if (pendingStartMinimizedAudio) {
          runOnUiThread { maybeCompleteStartMinimizedAudio() }
        }
        if (playWhenFileLoaded) {
          playWhenFileLoaded = false
        }
        viewModel.onVideoLoadCompleted()
        handleFileLoaded(loadGeneration)
        consumePendingWidgetMediaAction()
        if (pendingVideoTrackRestoreAfterRebuild && MediaPlaybackService.activityForeground && !isDeviceScreenOffOrLocked()) {
          enableVideoAfterBackground()
        }
        scheduleDeferredUserMpvAssetRefresh()
        if (isBackgroundPlaybackEnabled()) {
          startBackgroundPlayback(allowUserPrompt = false)
        }
      }

      MPVLib.MpvEvent.MPV_EVENT_PLAYBACK_RESTART -> {
        if (PlaybackSession.state.value.phase !in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND)) return
        isAdvancingAtEof = false
        player.isExiting = false
        if (!isReady) {
          isReady = true
        }
        viewModel.onVideoLoadCompleted()
      }


      MPVLib.MpvEvent.MPV_EVENT_END_FILE -> {
        val recovery = pendingMediaLoadRecovery ?: return
        val session = PlaybackSession.state.value
        if (session.generation == recovery.generation && session.phase == PlaybackPhase.ERROR) {
          // Some playlist/redirect paths emit END_FILE immediately before a new START_FILE for the
          // same app-level request. Give that ordered native transition a brief chance to continue;
          // only a generation that remains in ERROR is retried.
          playbackLoadWatchdogJob?.cancel()
          playbackLoadWatchdogJob =
            lifecycleScope.launch {
              delay(PLAYBACK_LOAD_ERROR_SETTLE_MS)
              val latest = PlaybackSession.state.value
              if (pendingMediaLoadRecovery != recovery || latest.generation != recovery.generation) {
                return@launch
              }
              when (latest.phase) {
                PlaybackPhase.ERROR -> retryOrFinishPlaybackLoad(recovery, latest.error)
                PlaybackPhase.READY,
                PlaybackPhase.BACKGROUND,
                -> cancelPlaybackLoadRecovery()
                else -> armPlaybackLoadRecovery(recovery)
              }
            }
        }
      }
    }
  }

  /**
   * Handles the file loaded event from MPV.
   * Initializes playback state, loads saved playback data, restores custom settings,
   * applies user preferences, and sets up metadata and media session.
   */
  private fun handleFileLoaded(loadGeneration: Long) {
    if (!PlaybackSession.isCurrentGeneration(loadGeneration)) return
    visibleMediaPlaybackGeneration = loadGeneration
    visibleMediaRequestGeneration = mpvAspectLoadRequestGeneration[loadGeneration] ?: mediaRequestGeneration
    val positionRestoreOverride = PlaybackSession.positionRestoreOverride(loadGeneration)
    val initialPositionApplied = PlaybackSession.wasInitialPositionApplied(loadGeneration)
    if (!initialPositionApplied) {
      positionRestoreOverride?.positionSeconds?.let { seconds ->
        // Same-position restores (interpolation reload, engine handoff) must land on the exact
        // frame. Writing time-pos honours hr-seek, which is "no" unless precise seeking is enabled,
        // so MPV snapped to the previous keyframe (seconds away on long-GOP HEVC) and the restart
        // confirmation then timed out while playback was held paused.
        MpvPositionRestoreSeekPolicy.command(seconds).let { command ->
          PlaybackSession.commandForGeneration(loadGeneration, *command)
        }
      }
    }
    // Extract fileName from intent only if not already set
    // This preserves fileName set in onNewIntent or onCreate
    if (fileName.isBlank()) {
      fileName = getFileName(intent)
      // Ensure fileName is not blank - use a fallback if necessary
      if (fileName.isBlank()) {
        fileName = intent.data?.lastPathSegment ?: "Unknown Video"
      }
      legacyMediaIdentifier = getLegacyMediaIdentifier(intent, fileName)
      mediaIdentifier = getMediaIdentifier(intent, fileName)
    } else if (mediaIdentifier.isBlank()) {
      // If fileName was already set, but mediaIdentifier is missing, set it for safety
      legacyMediaIdentifier = getLegacyMediaIdentifier(intent, fileName)
      mediaIdentifier = getMediaIdentifier(intent, fileName)
    }

    if (serviceBound || mediaPlaybackService != null) {
      syncBackgroundPlaybackService(updateThumbnail = true)
    }

    val currentUri =
      if (playlist.isNotEmpty() && playlistIndex in playlist.indices) {
        playlist[playlistIndex]
      } else {
        extractUriFromIntent(intent)
      }
    val loadedFileName = fileName
    val loadedMediaIdentifier = mediaIdentifier
    val loadedLegacyIdentifier = legacyMediaIdentifier
    val loadedIntent = Intent(intent)
    val loadedPlaylistIndex = playlistIndex
    val loadedPlaylist = playlist.toList()
    if (loadedMediaIdentifier.isNotBlank()) {
      // MPV has confirmed that the incoming file is active, so subsequent lifecycle saves must
      // target it even while its database-backed resume position is still being restored.
      activeSaveMediaIdentifier = loadedMediaIdentifier
    }
    val audioPlayback = isAudioPlaybackState(loadedMediaIdentifier)
    currentUri?.let { viewModel.calculateVideoHash(it) }

    startJellyfinReporting(currentUri?.toString())

    // Reset AB loop values when video changes
    viewModel.clearABLoop()

    // Drop the old ambient shader file, but keep the user's ambient preference/style.
    viewModel.prepareAmbientForNewVideo()

    setIntentExtras(intent.extras)

    lifecycleScope.launch(Dispatchers.IO) {
      try {
        if (mpvInterpolationReloadGeneration != loadGeneration) {
          // Load playback state (will skip track restoration if preferred language configured)
          val hasState =
            if (audioPlayback) {
              false
            } else {
              loadVideoPlaybackState(
                identifier = loadedMediaIdentifier,
                legacyIdentifier = loadedLegacyIdentifier,
                loadGeneration = loadGeneration,
                positionRestoreOverride = positionRestoreOverride,
                initialPositionApplied = initialPositionApplied,
              )
            }
          if (!PlaybackSession.isCurrentGeneration(loadGeneration)) return@launch

          // Apply track selection logic (defaults only apply when no saved state)
          trackSelector.onFileLoaded(hasState)
          if (activeEngineMode == PlaybackEngineMode.MPV && forceMpvAudioTrackAutoOnNextLoad) {
            // Native and MPV track IDs are not interchangeable. Reset first, then restore only an
            // unambiguous match by language/label/codec/channel metadata rather than selecting track 0.
            runCatching { PlaybackSession.setPropertyString("aid", "auto") }
            runCatching { PlaybackSession.setPropertyBoolean("mute", false) }
            pendingMpvAudioSelection?.let { preference ->
              if (!trackSelector.selectAudioTrackByFingerprint(preference)) {
                Log.w(TAG, "Could not unambiguously remap the selected Native audio track in MPV")
              }
            }
            pendingMpvAudioSelection = null
            lastRequestedNativeAudioSelection = null
            forceMpvAudioTrackAutoOnNextLoad = false
          }

          // Apply default zoom only if there's no saved state
          if (!audioPlayback && !hasState) {
            withContext(Dispatchers.Main) {
              if (!PlaybackSession.isCurrentGeneration(loadGeneration)) return@withContext
              val zoomPreference = playerPreferences.defaultVideoZoom.get()
              PlaybackSession.setPropertyDouble("video-zoom", zoomPreference.toDouble())
              viewModel.setVideoZoom(zoomPreference)
            }
          }
        }
      } finally {
        mpvAspectLoadRequestGeneration.remove(loadGeneration)
        PlaybackSession.completePositionRestore(loadGeneration)
        if (ownsPlaybackSession() && activeEngineMode == PlaybackEngineMode.MPV &&
          PlaybackSession.isCurrentGeneration(loadGeneration)
        ) {
          MediaPlaybackService.setNativeRendererOwnership(false)
          if (mpvInterpolationReloadGeneration != loadGeneration) {
            withContext(Dispatchers.Main) { restorePendingMpvTrackSelections() }
          }
        }
      }
    }

    // Save to recently played when video actually loads and plays
    lifecycleScope.launch(Dispatchers.IO) {
      if (!PlaybackSession.isCurrentGeneration(loadGeneration)) return@launch
      if (loadedPlaylist.isNotEmpty()) {
        // For playlist items, save using the current URI
        // All items are loaded, so playlistIndex is the direct index
        if (loadedPlaylistIndex in loadedPlaylist.indices) {
          saveRecentlyPlayedForUri(loadedPlaylist[loadedPlaylistIndex], loadedFileName)
        } else {
          Log.w(
            TAG,
            "Cannot save recently played: invalid playlist index $loadedPlaylistIndex (playlist size: ${loadedPlaylist.size})",
          )
        }
      } else {
        // For non-playlist videos, use the original saveRecentlyPlayed
        saveRecentlyPlayed()
      }
    }

    // Only set orientation immediately if NOT in Video mode
    // For Video mode, wait for video-params/aspect to become available
    if (playerPreferences.orientation.get() != PlayerOrientation.Video) {
      setOrientation()
    } else {
      // For Video mode, try to set orientation after a short delay to ensure
      // video dimensions are available
      lifecycleScope.launch {
        kotlinx.coroutines.delay(100)
        if (PlaybackSession.isCurrentGeneration(loadGeneration) && mpvInitialized && !player.isExiting && !isFinishing) {
          val aspect = player.getVideoOutAspect()
          Log.d(TAG, "handleFileLoaded - Video mode, aspect after delay: $aspect")
          if (aspect != null && aspect > 0) {
            setOrientation()
          }
        }
      }
    }

    // Audio track information becomes available only after FILE_LOADED. Re-apply
    // orientation once the track list settles so album art is not treated as video.
    lifecycleScope.launch {
      delay(100)
      if (PlaybackSession.isCurrentGeneration(loadGeneration) && mpvInitialized && !player.isExiting && !isFinishing) {
        setOrientation()
      }
    }

    applySubtitlePreferences()
    applyVideoFilterPreferences()
    if (shouldApplyMpvAspectRestoreForLoad(loadGeneration)) {
      viewModel.restoreSavedVideoAspect(showUpdate = false)
    }
    binding.root.post(::updateVideoAmbientPlayerBounds)

    if (shouldForceCurrentMediaTitle()) {
      val preferredTitle = getPreferredCurrentTitle()
      PlaybackSession.setPropertyString("force-media-title", preferredTitle)
      viewModel.setMediaTitle(preferredTitle)
    }

    lifecycleScope.launch {
      withContext(playbackRenderDispatcher) {
        if (!PlaybackSession.isCurrentGeneration(loadGeneration)) return@withContext
        player.applyAnime4KShaders()
        viewModel.restartHdrScreenOutputAndAmbientIfActive()
      }
    }

    if (
      mpvInterpolationReloadGeneration != loadGeneration &&
      subtitlesPreferences.autoEnableSubtitles.get() &&
      subtitlesPreferences.autoloadMatchingSubtitles.get()
    ) {
      lifecycleScope.launch {
        if (!PlaybackSession.isCurrentGeneration(loadGeneration)) return@launch
        // For network files played via proxy (SMB/WebDAV/FTP), use the original network file path
        val networkFilePath = loadedIntent.getStringExtra("network_file_path")
        val networkConnectionId = loadedIntent.getLongExtra("network_connection_id", -1L)

        if (networkFilePath != null && networkConnectionId != -1L) {
          // Pass network file path and connection ID for subtitle discovery
          SubtitleOps.autoloadSubtitles(
            videoFilePath = networkFilePath,
            videoFileName = loadedFileName,
            networkConnectionId = networkConnectionId,
            expectedGeneration = loadGeneration,
          )
        } else {
          // Regular file or direct network stream
          val filePath = parsePathFromIntent(loadedIntent)
          if (filePath != null) {
            SubtitleOps.autoloadSubtitles(
              videoFilePath = filePath,
              videoFileName = loadedFileName,
              expectedGeneration = loadGeneration,
            )
          }
        }
      }
    }

    updateMediaSessionMetadata(
      title = fileName,
      durationMs = (PlaybackSession.getPropertyDouble("duration")?.times(1000))?.toLong() ?: 0L,
    )
    updateMediaSessionPlaybackState(isPlaying = true)
    syncBackgroundPlaybackService(updateThumbnail = true)

    // Asynchronously fetch better filename from HTTP headers for network streams
    fetchNetworkStreamTitle(loadGeneration, loadedIntent, loadedFileName)
  }

  /**
   * Fetches a better title from HTTP headers for network streams asynchronously.
   * Updates the title in UI, MPV, and media session if a better name is found.
   */
  private fun fetchNetworkStreamTitle(
    loadGeneration: Long,
    sourceIntent: Intent,
    originalFileName: String,
  ) {
    lifecycleScope.launch(Dispatchers.IO) {
      try {
        if (!PlaybackSession.isCurrentGeneration(loadGeneration)) return@launch
        val uri = extractUriFromIntent(sourceIntent)
        if (uri == null || !HttpUtils.isNetworkStream(uri)) {
          return@launch
        }

        if (isCurrentRadioPlayback()) return@launch
        // Skip fetching for m3u/m3u8 streams - let MPV provide the title
        if (isCurrentStreamM3U()) {
          Log.d(TAG, "Skipping title fetch for m3u/m3u8 stream: $uri")
          return@launch
        }

        // Skip fetching if title was provided in intent extras (e.g. from Jellyfin or other external launchers)
        // This prevents overwriting the correct title with a generic filename from the URL (like "stream")
        if (sourceIntent.hasExtra("title") || sourceIntent.hasExtra("filename")) {
          Log.d(TAG, "Skipping title fetch because title was explicitly provided in intent")
          return@launch
        }

        // Skip fetching for local proxy URLs (SMB/WebDAV/FTP files)
        // These already have correct filename from intent extras
        val host = uri.host?.lowercase()
        if (host == "127.0.0.1" || host == "localhost" || host == "0.0.0.0") {
          Log.d(TAG, "Skipping title fetch for local proxy URL: $uri")
          return@launch
        }

        val url = uri.toString()
        Log.d(TAG, "Fetching title from network stream: $url")

        val betterFilename = HttpUtils.extractFilenameFromUrl(url)
        if (betterFilename != null &&
          betterFilename.isNotBlank() &&
          betterFilename != originalFileName &&
          betterFilename != uri.host &&
          betterFilename != "Network Stream" &&
          !HttpUtils.isLikelyJunkTitle(betterFilename)
        ) {
          Log.d(TAG, "Found better filename from HTTP headers: $betterFilename")

          if (!PlaybackSession.isCurrentGeneration(loadGeneration)) return@launch
          fileName = betterFilename

          // DO NOT update mediaIdentifier - keep the original identifier for playback state consistency
          // The URI hash in mediaIdentifier ensures position is saved/loaded correctly even if filename changes

          // Update MPV title
          withContext(Dispatchers.Main) {
            if (!PlaybackSession.isCurrentGeneration(loadGeneration)) return@withContext
            PlaybackSession.setPropertyString("force-media-title", betterFilename)
            viewModel.setMediaTitle(betterFilename)

            // Update media session
            val durationMs = (PlaybackSession.getPropertyDouble("duration")?.times(1000))?.toLong() ?: 0L
            updateMediaSessionMetadata(
              title = betterFilename,
              durationMs = durationMs,
            )

            syncBackgroundPlaybackService(updateThumbnail = true)
          }

          // Update recently played with the parsed video title, duration, and file size
          val filePath =
            when (uri.scheme) {
              "file" -> uri.path ?: uri.toString()
              "content" -> {
                contentResolver
                  .query(
                    uri,
                    arrayOf(MediaStore.MediaColumns.DATA),
                    null,
                    null,
                    null,
                  )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                      val columnIndex = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                      if (columnIndex != -1) cursor.getString(columnIndex) else null
                    } else {
                      null
                    }
                  } ?: uri.toString()
              }

              else -> uri.toString()
            }

          // Get duration and file size from MPV on Main thread
          var updatedDuration = 0L
          var updatedFileSize = 0L
          var updatedWidth = 0
          var updatedHeight = 0
          withContext(Dispatchers.Main) {
            if (!PlaybackSession.isCurrentGeneration(loadGeneration)) return@withContext
            updatedDuration =
              runCatching {
                (PlaybackSession.getPropertyDouble("duration") ?: 0.0).times(1000).toLong()
              }.getOrDefault(0L)

            updatedFileSize =
              runCatching {
                PlaybackSession.getPropertyDouble("file-size")?.toLong()
                  ?: PlaybackSession.getPropertyDouble("stream-end")?.toLong()
                  ?: 0L
              }.getOrDefault(0L)

            updatedWidth =
              runCatching {
                PlaybackSession.getPropertyInt("width") ?: PlaybackSession.getPropertyInt("video-params/w") ?: 0
              }.getOrDefault(0)

            updatedHeight =
              runCatching {
                PlaybackSession.getPropertyInt("height") ?: PlaybackSession.getPropertyInt("video-params/h") ?: 0
              }.getOrDefault(0)
          }

          // Update metadata without thumbnail
          if (!PlaybackSession.isCurrentGeneration(loadGeneration)) return@launch
          runCatching {
            RecentlyPlayedOps.updateVideoMetadata(
              filePath,
              betterFilename,
              updatedDuration,
              updatedFileSize,
              updatedWidth,
              updatedHeight,
            )
            Log.d(
              TAG,
              "Updated recently played metadata for current network item",
            )
          }.onFailure { e ->
            Log.e(TAG, "Error updating video metadata in recently played", e)
          }

          if (!isJellyfinLaunchSource(sourceIntent)) {
            runCatching {
              networkStreamEntryRepository.saveNormalEntry(
                canonicalSourceUri = url,
                fileName = betterFilename,
              )
            }
          }
        }
      } catch (e: Exception) {
        Log.e(TAG, "Error fetching network stream title", e)
      }
    }
  }

  /**
   * Applies all saved subtitle preferences when a file is loaded.
   * This ensures subtitle customizations (font, colors, position, etc.) persist across videos.
   */
  private fun applySubtitlePreferences() {
    // One resolved family everywhere: the option, `sub-font` and the ASS override list must name
    // the same font, otherwise the style override falls back to libass's builtin.
    val font =
      FontFamilyName.resolve(
        java.io.File("${filesDir.path}/fonts/"),
        subtitlesPreferences.font.get().ifBlank { "Roboto Flex" },
      )
    val fontSize = subtitlesPreferences.fontSize.get()
    val bold = subtitlesPreferences.bold.get()
    val italic = subtitlesPreferences.italic.get()
    val justify = subtitlesPreferences.justification.get().value
    val borderStyle = subtitlesPreferences.borderStyle.get().value
    val borderSize = subtitlesPreferences.borderSize.get()
    val shadowOffset = subtitlesPreferences.shadowOffset.get()

    // Color settings
    val textColor = subtitlesPreferences.textColor.get().toColorHexString()
    val borderColor = subtitlesPreferences.borderColor.get().toColorHexString()
    val backgroundColor = subtitlesPreferences.backgroundColor.get().toColorHexString()
    val shadowColor = subtitlesPreferences.shadowColor.get().toColorHexString()

    // Miscellaneous settings
    val scaleByWindow = subtitlesPreferences.scaleByWindow.get()
    val scaleValue = if (scaleByWindow) "yes" else "no"
    val subScale = subtitlesPreferences.subScale.get()
    val blendMode =
      if (subtitlesPreferences.blendSubtitlesWithVideo.get() &&
        playerPreferences.isAmbientEnabled.get()
      ) {
        "video"
      } else {
        "no"
      }

    PlaybackSession.setPropertyString("blend-subtitles", blendMode)

    // MPV uses shared typography options for both tracks. Secondary-specific font/color/outline
    // properties are not exposed by this engine; don't send unsupported writes that return -3.
    // A blank/alias family ("sans-serif") makes sub-ass-override render in libass's builtin
    // (the "font breaks" report); default to the bundled Roboto Flex family instead.
    PlaybackSession.setPropertyString(
      "sub-font",
      FontFamilyName.resolve(
        java.io.File("${filesDir.path}/fonts/"),
        font.ifBlank { "Roboto Flex" },
      ),
    )
    PlaybackSession.setPropertyInt("sub-font-size", fontSize)
    PlaybackSession.setPropertyBoolean("sub-bold", bold)
    PlaybackSession.setPropertyBoolean("sub-italic", italic)
    PlaybackSession.setPropertyString("sub-justify", justify)
    PlaybackSession.setPropertyString("sub-border-style", borderStyle)
    PlaybackSession.setPropertyInt("sub-border-size", borderSize)
    PlaybackSession.setPropertyInt("sub-outline-size", borderSize)
    PlaybackSession.setPropertyInt("sub-shadow-offset", shadowOffset)
    PlaybackSession.setPropertyString("sub-color", textColor)
    PlaybackSession.setPropertyString("sub-border-color", borderColor)
    PlaybackSession.setPropertyString("sub-back-color", backgroundColor)
    PlaybackSession.setPropertyString("sub-shadow-color", shadowColor)
    PlaybackSession.setPropertyString("sub-scale-by-window", scaleValue)
    PlaybackSession.setPropertyString("sub-use-margins", scaleValue)
    // ASS tracks read the ass_* variants unless the mode is `force`, so write both; otherwise
    // "scale with window" silently does nothing for ASS while working for SRT.
    PlaybackSession.setPropertyString("sub-ass-scale-with-window", scaleValue)
    PlaybackSession.setPropertyString("sub-ass-force-margins", scaleValue)
    val secondarySubScaleValue = subtitlesPreferences.secondarySubScale.get().takeIf { it > 0f } ?: subScale
    PlaybackSession.setPropertyFloat("sub-scale", subScale)
    PlaybackSession.setPropertyFloat("secondary-sub-scale", secondarySubScaleValue)
    // ASS positioning only honours --sub-justify/--sub-pos when justification is enabled; keep this
    // in step with the preference so a file load cannot leave ASS subtitles justified as Auto.
    PlaybackSession.setPropertyBoolean(
      "sub-ass-justify",
      subtitlesPreferences.justification.get() != SubtitleJustification.Auto,
    )

    applySubtitleLayout(
      primaryPosition = subtitlesPreferences.subPos.get(),
      overrideAssSubs = subtitlesPreferences.overrideAssSubs.get(),
      screenWidth = player.width.takeIf { it > 0 }?.toFloat(),
      screenHeight = player.height.takeIf { it > 0 }?.toFloat(),
    )

    Log.d(TAG, "Applied subtitle preferences")
  }

  /**
   * Applies saved video filter preferences (brightness, contrast, etc.) when a file is loaded.
   */
  private fun applyVideoFilterPreferences() {
    if (viewModel.isAudioOnly.value || isCurrentMediaKnownAudio()) return
    VideoFilters.entries.forEach {
      PlaybackSession.setPropertyInt(it.mpvProperty, it.preference(decoderPreferences).get())
    }
    Log.d(TAG, "Applied video filter preferences")
  }

  /**
   * Helper extension function to convert Int color to hex string for MPV
   */
  private fun Int.toColorHexString(): String {
    val a = (this shr 24 and 0xFF).toString(16).padStart(2, '0')
    val r = (this shr 16 and 0xFF).toString(16).padStart(2, '0')
    val g = (this shr 8 and 0xFF).toString(16).padStart(2, '0')
    val b = (this and 0xFF).toString(16).padStart(2, '0')
    return "#$a$r$g$b".uppercase()
  }

  private fun canIssueMpvCommands(): Boolean = mpvInitialized && !player.isExiting && !isDestroyed

  /**
   * Saves the current playback state to the database.
   *
   * Captures the owning renderer synchronously, then persists on a background dispatcher.
   * This avoids shutdown races with MPV destruction and collapses duplicate writes.
   *
   * @param mediaTitle The title of the media being played
   */
  @OptIn(DelicateCoroutinesApi::class)
  private fun saveVideoPlaybackState(
    mediaTitle: String,
    immediate: Boolean = false,
  ): Job? {
    val snapshot = capturePlaybackStateSnapshot(mediaTitle) ?: return null
    return persistPlaybackStateSnapshot(snapshot, immediate = immediate)
  }

  @OptIn(DelicateCoroutinesApi::class)
  private fun persistPlaybackStateSnapshot(
    snapshot: PlaybackStateSnapshot,
    immediate: Boolean,
  ): Job? {
    if (!shouldPersistVideoPlaybackState(snapshot)) return null
    val appContext = applicationContext
    val directAudiobook = PlaybackSession.queue.value.items
      .firstOrNull { item -> item.stableId == snapshot.mediaIdentifier }
      ?.directAudiobook

    // Cancel any previous pending save operation
    savePlaybackStateJob?.cancel()

    // Snapshot every Activity-owned value before dispatch. Immediate saves are deliberately
    // non-cancellable and may finish after onDestroy, so the worker must not retain this Activity.
    val saveRepository = playbackStateRepository
    val savePositionOnQuit = playerPreferences.savePositionOnQuit.get()
    val watchedThreshold = browserPreferences.watchedThreshold.get()
    val previousImmediateSave = immediatePlaybackStateSaveJob

    val saveBlock: suspend kotlinx.coroutines.CoroutineScope.() -> Unit = {
      runCatching {
        // onPause/onStop/onDestroy can all capture in one frame. Serialize their immutable
        // snapshots so an older worker cannot finish last and undo a seek or engine handoff.
        previousImmediateSave?.join()
        if (!immediate) {
          delay(250)
        }

        PlaybackStateSaveCoordinator.persistIfNewest(snapshot.mediaIdentifier, snapshot.captureSequence) {
          val oldState = saveRepository.getVideoDataByTitle(snapshot.mediaIdentifier)
          Log.d(TAG, "Saving playback state for: ${snapshot.mediaTitle} (identifier: ${snapshot.mediaIdentifier})")

          val playbackState =
            PlaybackStatePersistence.buildEntity(
              oldState = oldState,
              snapshot = snapshot,
              savePositionOnQuit = savePositionOnQuit,
              watchedThreshold = watchedThreshold,
            )
          val accepted = saveRepository.upsert(playbackState, snapshot.capturedAt)
          if (accepted && shouldRemoveRecentlyPlayedEntry(snapshot, playbackState)) {
            RecentlyPlayedOps.onVideoFinished(appContext, snapshot.recentlyPlayedUri.orEmpty())
          }
          if (playbackState.hasBeenWatched && oldState?.hasBeenWatched != true) {
            MediaFileRepository.invalidateTreeCache()
            MediaLibraryEvents.notifyChanged()
          }
          PlaybackStateEvents.notifyChanged(snapshot.mediaIdentifier)
          directAudiobook?.let { DirectAudiobookResumeStore.recordPlaying(appContext, it) }
        }
      }.onFailure { e ->
        Log.e(TAG, "Error saving playback state", e)
      }
    }

    return if (immediate) {
      lifecycleScope.launch(Dispatchers.IO + kotlinx.coroutines.NonCancellable, block = saveBlock)
        .also { immediatePlaybackStateSaveJob = it }
    } else {
      lifecycleScope.launch(Dispatchers.IO, block = saveBlock).also { savePlaybackStateJob = it }
    }
  }

  private var lastPeriodicCheckpointMediaId: String = ""
  private var lastPeriodicCheckpointPositionSec: Int = -1
  private var periodicCheckpointCaptureJob: Job? = null

  private fun checkpointPlaybackStateIfNeeded() {
    if (!playerInitializationComplete || !ownsPlaybackSession() || isFinishing || isDestroyed) return
    val currentTitle = fileName
    if (currentTitle.isBlank()) return
    val saveId = activeSaveMediaIdentifier.ifBlank { mediaIdentifier }
    if (saveId.isBlank()) return

    val nativeActive = activeEngineMode == PlaybackEngineMode.NATIVE
    val currentPosSec =
      if (nativeActive) {
        (nativeEngineOrNull()?.positionForPersistenceMs() ?: 0L).toSecondsInt()
      } else {
        PlaybackSession.propInt["time-pos"].value ?: (viewModel.pos ?: 0)
      }
    val positionChanged =
      saveId != lastPeriodicCheckpointMediaId ||
        kotlin.math.abs(currentPosSec - lastPeriodicCheckpointPositionSec) >= PERIODIC_CHECKPOINT_MIN_DELTA_SECONDS
    if (!positionChanged) return

    if (nativeActive) {
      if (saveVideoPlaybackState(currentTitle, immediate = false) != null) {
        lastPeriodicCheckpointMediaId = saveId
        lastPeriodicCheckpointPositionSec = currentPosSec
      }
    } else {
      if (periodicCheckpointCaptureJob?.isActive == true) return
      val sessionState = PlaybackSession.state.value
      val expectedGeneration = sessionState.generation
      val expectedActiveGeneration = sessionState.activeGeneration
      if (expectedActiveGeneration == 0L || expectedActiveGeneration != expectedGeneration) return
      val expectedSaveId = saveId
      val expectedRecentlyPlayedUri =
        PlaybackSession.queue.value.currentItem
          ?.takeIf { it.stableId == expectedSaveId }
          ?.originalUri
          ?.takeIf { it.isNotBlank() }
      val expectedIsAudioPlayback = isAudioPlaybackState(expectedSaveId)
      val expectedFallbackPosition = viewModel.pos ?: 0
      val expectedFallbackDuration = viewModel.duration ?: 0
      val expectedVideoZoom = viewModel.videoZoom.value
      val expectedVideoAspect = viewModel.videoAspect.value.name
      val expectedCustomAspectRatio = viewModel.currentAspectRatio.value.toFloat()
      val expectedSubtitleState = viewModel.snapshotExternalSubtitleState() ?: return
      val pendingTracksValid =
        pendingSharedTrackMediaId == expectedSaveId &&
          PlaybackSession.isCurrentGeneration(pendingSharedTrackGeneration)
      val expectedPendingAudio = if (pendingTracksValid) pendingSharedAudioSelection else null
      val expectedPendingSubtitle = if (pendingTracksValid) pendingSharedSubtitleSelection else null
      val expectedPendingSecondarySubtitle = if (pendingTracksValid) pendingSharedSecondarySubtitleSelection else null
      // Reserve capture sequence on Main BEFORE IO dispatch so an immediate save (e.g. seek/onPause)
      // captured while this periodic read is in flight always wins in PlaybackStateSaveCoordinator.
      val reservedCaptureSequence = PlaybackStateSaveCoordinator.nextSequence()
      // Capture MPV properties off the main thread so periodic checkpoints never wait on nativeLock,
      // never touch Native Media3 or Main-only Activity state off-thread, and reject stale snapshots.
      periodicCheckpointCaptureJob =
        lifecycleScope.launch(Dispatchers.IO) {
          val snapshot =
            captureMpvCheckpointSnapshot(
              expectedGeneration = expectedGeneration,
              expectedActiveGeneration = expectedActiveGeneration,
              captureSequence = reservedCaptureSequence,
              saveIdentifier = expectedSaveId,
              mediaTitle = currentTitle,
              recentlyPlayedUri = expectedRecentlyPlayedUri,
              isAudioPlayback = expectedIsAudioPlayback,
              fallbackPosition = expectedFallbackPosition,
              fallbackDuration = expectedFallbackDuration,
              fallbackVideoZoom = expectedVideoZoom,
              videoAspect = expectedVideoAspect,
              customAspectRatio = expectedCustomAspectRatio,
              expectedSubtitleState = expectedSubtitleState,
              usePendingTrackSelections = pendingTracksValid,
              pendingAudioSelection = expectedPendingAudio,
              pendingSubtitleSelection = expectedPendingSubtitle,
              pendingSecondarySubtitleSelection = expectedPendingSecondarySubtitle,
            ) ?: return@launch
          withContext(Dispatchers.Main) {
            val currentSaveId = activeSaveMediaIdentifier.ifBlank { mediaIdentifier }
            val currentState = PlaybackSession.state.value
            if (
              !isFinishing &&
              !isDestroyed &&
              ownsPlaybackSession() &&
              activeEngineMode == PlaybackEngineMode.MPV &&
              currentState.generation == expectedGeneration &&
              currentState.activeGeneration == expectedActiveGeneration &&
              currentSaveId == expectedSaveId &&
              viewModel.isExternalSubtitleStateStable(expectedSubtitleState.revision)
            ) {
              if (persistPlaybackStateSnapshot(snapshot, immediate = false) != null) {
                lastPeriodicCheckpointMediaId = expectedSaveId
                lastPeriodicCheckpointPositionSec = snapshot.currentPosition
              }
            }
          }
        }
    }
  }

  private fun activePlaybackPositionMs(): Long? =
    if (activeEngineMode == PlaybackEngineMode.NATIVE) {
      val engine = nativeEngineOrNull() ?: return null
      if (engine.currentPlayer.currentMediaItem == null) return null
      engine.snapshot.value.positionMs.coerceAtLeast(0L)
    } else {
      viewModel.pos?.let { it.toLong() * 1000L }
    }

  private fun activePlaybackIsPaused(): Boolean =
    if (activeEngineMode == PlaybackEngineMode.NATIVE) {
      nativeEngineOrNull()?.snapshot?.value?.isPlaying != true
    } else {
      viewModel.paused ?: false
    }

  private fun currentJellyfinPositionMs(): Long {
    val positionMs = activePlaybackPositionMs()
    if (positionMs != null) lastJellyfinPositionMs = positionMs
    return jellyfinStopPositionMs(positionMs, lastJellyfinPositionMs)
  }

  private fun captureActiveJellyfinPosition() {
    if (jellyfinSessionReporter == null) return
    activePlaybackPositionMs()?.let { lastJellyfinPositionMs = it }
  }

  private fun isLaunchIntentItem(item: PlaybackItem, sourceIntent: Intent = intent): Boolean {
    val launchUri = extractUriFromIntent(sourceIntent)?.toString() ?: return false
    return item.originalUri == launchUri ||
      item.playableUri == launchUri ||
      item.stableId == PlaybackIdentity.forUri(launchUri)
  }

  private fun startJellyfinReporting(url: String?) {
    // Reporters outlive the Activity: the stop report runs during onDestroy, when lifecycleScope
    // is already being cancelled and would drop the request.
    reportJellyfinStop()
    if (url.isNullOrBlank()) return
    jellyfinSessionReporter = JellyfinSessionReporter.create(url, JELLYFIN_REPORT_SCOPE, networkHttpClient)
    jellyfinSessionReporter?.reportPlaybackStart(currentJellyfinPositionMs())
    startJellyfinProgressLoop()
  }

  private fun startJellyfinProgressLoop() {
    jellyfinProgressJob?.cancel()
    jellyfinProgressJob =
      lifecycleScope.launch {
        while (isActive) {
          delay(10000) // Report progress every 10 seconds
          val reporter = jellyfinSessionReporter ?: continue
          reporter.reportPlaybackProgress(currentJellyfinPositionMs(), activePlaybackIsPaused())
        }
      }
  }

  private fun reportJellyfinStop() {
    jellyfinProgressJob?.cancel()
    jellyfinProgressJob = null
    jellyfinSessionReporter?.let { reporter ->
      reporter.reportPlaybackStop(jellyfinStopPositionMs(activePlaybackPositionMs(), lastJellyfinPositionMs))
      jellyfinSessionReporter = null
    }
    lastJellyfinPositionMs = 0L
  }

  /**
   * Samples playback every [WATCH_STATS_TICK_SECONDS] seconds and records watched time into
   * [WatchStatsRepository]. Runs for both the MPV and native (Media3) engines; paused or idle
   * ticks contribute nothing, so seeks and stalls do not inflate the totals.
   */
  private fun startWatchStatsTicker() {
    watchStatsTickerJob?.cancel()
    watchStatsTickerJob = lifecycleScope.launch {
      while (isActive) {
        delay(WATCH_STATS_TICK_MS)
        runCatching { recordWatchStatsSegment(WATCH_STATS_TICK_SECONDS) }
          .onFailure { Log.w(TAG, "Watch stats recording failed", it) }
      }
    }
  }

  private var watchStatsLastRecordAtMs: Long = 0L

  private suspend fun recordWatchStatsSegment(seconds: Long) {
    val item = PlaybackSession.queue.value.currentItem ?: return
    val nativeActive = activeEngineMode == PlaybackEngineMode.NATIVE
    val nativeSnapshot = if (nativeActive) nativeEngineOrNull()?.snapshot?.value else null
    val playing =
      if (nativeActive) {
        nativeSnapshot?.isPlaying == true
      } else {
        // Never block the main thread on PlaybackSession.nativeLock during periodic ticks.
        (PlaybackSession.propBoolean["pause"].value ?: PlaybackSession.getPropertyBooleanNow("pause")) == false
      }
    if (!playing) return
    checkpointPlaybackStateIfNeeded()
    val title = item.title?.takeIf { it.isNotBlank() }
      ?: item.originalUri.substringAfterLast('/').takeIf { it.isNotBlank() }
      ?: return
    val nowMs = System.currentTimeMillis()
    // A new "session" starts after a 2-minute gap (new item or a long pause), not on
    // every 15-second tick, so the session count stays meaningful.
    val countsAsSession = nowMs - watchStatsLastRecordAtMs > 120_000L
    // Native engine: trust what the decoder actually reports. Streaming audio often has no
    // declared kind and no mpv properties, so it was counted as video before this check.
    val nativeReportsNoVideo = nativeSnapshot != null && nativeSnapshot.videoWidth == 0
    val expectedMpvGeneration = PlaybackSession.state.value.generation
    val expectedItemId = item.stableId
    val needsMpvClassification =
      !nativeActive &&
        item.declaredMediaKind() == DeclaredPlaybackMediaKind.UNKNOWN &&
        !item.isDefinitelyAudioOnly()
    val recorded =
      withContext(Dispatchers.IO) {
        var mpvVideoCodec: String? = null
        var mpvReportsNoVideo = false
        if (needsMpvClassification) {
          val before = PlaybackSession.state.value
          if (before.generation != expectedMpvGeneration || before.currentItem?.stableId != expectedItemId) {
            return@withContext false
          }
          mpvVideoCodec = PlaybackSession.getPropertyString("video-codec")
          val mpvVideoFormat = PlaybackSession.getPropertyString("video-format")
          val after = PlaybackSession.state.value
          if (after.generation != expectedMpvGeneration || after.currentItem?.stableId != expectedItemId) {
            return@withContext false
          }
          mpvReportsNoVideo =
            after.phase in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND) &&
              mpvVideoCodec.isNullOrBlank() &&
              mpvVideoFormat.isNullOrBlank()
        }
        // mpv exposes embedded album art as a video track (mjpeg/png/webp), so a music file with
        // cover art reports a non-blank codec and must not be counted as video for stats.
        val mpvVideoIsCoverArtOnly =
          mpvVideoCodec?.lowercase() in setOf("mjpeg", "mjpb", "png", "webp", "bmp", "gif")
        val isAudio =
          item.declaredMediaKind() == DeclaredPlaybackMediaKind.AUDIO ||
            item.isDefinitelyAudioOnly() ||
            (item.declaredMediaKind() == DeclaredPlaybackMediaKind.UNKNOWN &&
              (nativeReportsNoVideo || (!nativeActive && (mpvReportsNoVideo || mpvVideoIsCoverArtOnly))))
        watchStatsRepository.record(
          title = title,
          isAudio = isAudio,
          seconds = seconds,
          artworkUri = item.artworkUri,
          sourceUri = item.originalUri,
          countsAsSession = countsAsSession,
        )
        true
      }
    if (recorded) {
      watchStatsLastRecordAtMs = nowMs
    }
  }

  private fun captureMpvCheckpointSnapshot(
    expectedGeneration: Long,
    expectedActiveGeneration: Long,
    captureSequence: Long,
    saveIdentifier: String,
    mediaTitle: String,
    recentlyPlayedUri: String?,
    isAudioPlayback: Boolean,
    fallbackPosition: Int,
    fallbackDuration: Int,
    fallbackVideoZoom: Float,
    videoAspect: String,
    customAspectRatio: Float,
    expectedSubtitleState: PlayerViewModel.ExternalSubtitleStateSnapshot,
    usePendingTrackSelections: Boolean,
    pendingAudioSelection: String?,
    pendingSubtitleSelection: String?,
    pendingSecondarySubtitleSelection: String?,
  ): PlaybackStateSnapshot? {
    val beforeState = PlaybackSession.state.value
    if (
      beforeState.generation != expectedGeneration ||
      beforeState.activeGeneration != expectedActiveGeneration ||
      !viewModel.isExternalSubtitleStateStable(expectedSubtitleState.revision)
    ) {
      return null
    }
    val mpvPosition = readMpvIntSecondsOrNull("time-pos")
    fun mpvDouble(property: String): Double? =
      runCatching { PlaybackSession.getPropertyDouble(property) }.getOrNull()
    fun mpvTrack(property: String): Int? =
      runCatching {
        when (val value = PlaybackSession.getPropertyString(property)) {
          "no" -> -1
          else -> value?.toIntOrNull()
        }
      }.getOrNull()
    val speed = mpvDouble("speed")
    val zoom = mpvDouble("video-zoom")
    val sid = mpvTrack("sid")
    val secondarySid = mpvTrack("secondary-sid")
    val aid = mpvTrack("aid")
    val subDelay = mpvDouble("sub-delay")
    val secondarySubDelay = mpvDouble("secondary-sub-delay")
    val subSpeed = mpvDouble("sub-speed")
    val secondarySubSpeed = mpvDouble("secondary-sub-speed")
    val audioDelay = mpvDouble("audio-delay")
    val duration = readMpvIntSeconds("duration", fallbackDuration)
    val restorePending = PlaybackSession.isPositionRestorePending(expectedActiveGeneration)
    val mpvPathLookup: (String) -> String? = { expectedSubtitleState.mpvPathToUri[it] }
    val audioSelection =
      captureMpvTrackSelection(
        type = "audio",
        property = "aid",
        pending = pendingAudioSelection,
        usePendingSelection = usePendingTrackSelections,
        externalSubtitlesSnapshot = expectedSubtitleState.uris,
        mpvPathToUriLookup = mpvPathLookup,
      )
    val subtitleSelection =
      captureMpvTrackSelection(
        type = "sub",
        property = "sid",
        pending = pendingSubtitleSelection,
        usePendingSelection = usePendingTrackSelections,
        externalSubtitlesSnapshot = expectedSubtitleState.uris,
        mpvPathToUriLookup = mpvPathLookup,
      )
    val secondarySubtitleSelection =
      captureMpvTrackSelection(
        type = "sub",
        property = "secondary-sid",
        pending = pendingSecondarySubtitleSelection,
        usePendingSelection = usePendingTrackSelections,
        externalSubtitlesSnapshot = expectedSubtitleState.uris,
        mpvPathToUriLookup = mpvPathLookup,
      )
    val afterState = PlaybackSession.state.value
    if (
      afterState.generation != expectedGeneration ||
      afterState.activeGeneration != expectedActiveGeneration ||
      !viewModel.isExternalSubtitleStateStable(expectedSubtitleState.revision)
    ) {
      return null
    }
    return PlaybackStateSnapshot(
      mediaIdentifier = saveIdentifier,
      mediaTitle = mediaTitle,
      recentlyPlayedUri = recentlyPlayedUri,
      currentPosition = mpvPosition ?: fallbackPosition,
      duration = duration,
      isPositionRestorePending = restorePending,
      positionIsKnown = mpvPosition != null,
      externalSubtitlesAreKnown = mpvPosition != null,
      mpvSettingsAreKnown =
        listOf(sid, secondarySid, aid, subDelay, subSpeed, audioDelay)
          .all { it != null },
      playbackSettingsAreKnown = speed != null && zoom != null,
      playbackSpeed = speed ?: DEFAULT_PLAYBACK_SPEED,
      videoZoom = zoom?.toFloat() ?: fallbackVideoZoom,
      videoAspect = videoAspect,
      customAspectRatio = customAspectRatio,
      sid = sid ?: -1,
      secondarySid = secondarySid ?: -1,
      subDelayMs = ((subDelay ?: 0.0) * MILLISECONDS_TO_SECONDS).toInt(),
      secondarySubDelayMs = secondarySubDelay?.let { (it * MILLISECONDS_TO_SECONDS).toInt() },
      subSpeed = subSpeed ?: DEFAULT_SUB_SPEED,
      secondarySubSpeed = secondarySubSpeed,
      aid = aid ?: -1,
      audioDelayMs = ((audioDelay ?: 0.0) * MILLISECONDS_TO_SECONDS).toInt(),
      externalSubtitles = expectedSubtitleState.uris.joinToString("|"),
      audioSelection = audioSelection,
      subtitleSelection = subtitleSelection,
      secondarySubtitleSelection = secondarySubtitleSelection,
      isAudioPlayback = isAudioPlayback,
      captureSequence = captureSequence,
    )
  }

  private fun capturePlaybackStateSnapshot(mediaTitle: String): PlaybackStateSnapshot? {
    // Use the save-specific identifier so a save fired mid-transition (when mediaIdentifier
    // already points at the incoming item but MPV still reports the outgoing item's position)
    // is written under the correct video's record.
    val saveIdentifier = activeSaveMediaIdentifier.ifBlank { mediaIdentifier }
    if (saveIdentifier.isBlank()) return null
    val recentlyPlayedUri =
      PlaybackSession.queue.value.currentItem
        ?.takeIf { it.stableId == saveIdentifier }
        ?.originalUri
        ?.takeIf { it.isNotBlank() }

    val nativeEngineActive = activeEngineMode == PlaybackEngineMode.NATIVE
    val nativeSnapshot = if (nativeEngineActive) nativeEngineOrNull()?.snapshot?.value else null
    val nativeResumePositionMs = if (nativeEngineActive) nativeEngineOrNull()?.positionForPersistenceMs() else null
    val nativePositionIsKnown = nativeEngineActive && nativeResumePositionMs != null &&
      NativePositionPersistencePolicy.isPositionKnown(
        hasCurrentMediaItem = nativeEngineOrNull()?.currentPlayer?.currentMediaItem != null,
        isReady = nativeSnapshot?.isReady == true,
        hasEstablishedPlaybackPosition = nativeEngineOrNull()?.hasEstablishedPlaybackPosition == true,
      )
    val liveNativePositionMs = nativeResumePositionMs ?: 0L
    val liveNativeDurationMs =
      if (nativeEngineActive) {
        nativeEngineOrNull()?.currentPlayer?.duration?.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0L) ?: 0L
      } else {
        0L
      }
    val mpvPosition = if (nativeEngineActive) null else readMpvIntSecondsOrNull("time-pos")
    fun mpvDouble(property: String): Double? =
      if (nativeEngineActive) null else runCatching { PlaybackSession.getPropertyDouble(property) }.getOrNull()
    fun mpvTrack(property: String): Int? =
      if (nativeEngineActive) null else runCatching {
        when (val value = PlaybackSession.getPropertyString(property)) {
          "no" -> -1
          else -> value?.toIntOrNull()
        }
      }.getOrNull()
    val speed = mpvDouble("speed")
    val zoom = mpvDouble("video-zoom")
    val sid = mpvTrack("sid")
    val secondarySid = mpvTrack("secondary-sid")
    val aid = mpvTrack("aid")
    val subDelay = mpvDouble("sub-delay")
    val secondarySubDelay = mpvDouble("secondary-sub-delay")
    val subSpeed = mpvDouble("sub-speed")
    val secondarySubSpeed = mpvDouble("secondary-sub-speed")
    val audioDelay = mpvDouble("audio-delay")
    return PlaybackStateSnapshot(
      mediaIdentifier = saveIdentifier,
      mediaTitle = mediaTitle,
      recentlyPlayedUri = recentlyPlayedUri,
      currentPosition =
        // The live value wins after backward/zero seeks; max(snapshot, live) resurrects
        // the old position until the next 250ms snapshot tick.
        if (nativeEngineActive) liveNativePositionMs.toSecondsInt()
        else mpvPosition ?: (viewModel.pos ?: 0),
      duration =
        if (nativeEngineActive) maxOf(nativeSnapshot?.durationMs ?: 0L, liveNativeDurationMs).toSecondsInt()
        else readMpvIntSeconds("duration", viewModel.duration ?: 0),
      isPositionRestorePending =
        if (nativeEngineActive) {
          false
        } else {
          PlaybackSession.isPositionRestorePending(PlaybackSession.state.value.activeGeneration)
        },
      positionIsKnown = if (nativeEngineActive) nativePositionIsKnown else mpvPosition != null,
      externalSubtitlesAreKnown = if (nativeEngineActive) nativePositionIsKnown else mpvPosition != null,
      mpvSettingsAreKnown =
        listOf(sid, secondarySid, aid, subDelay, subSpeed, audioDelay)
          .all { it != null },
      playbackSettingsAreKnown = if (nativeEngineActive) nativePositionIsKnown else speed != null && zoom != null,
      playbackSpeed = if (nativeEngineActive) nativePlaybackSpeed().toDouble() else speed ?: DEFAULT_PLAYBACK_SPEED,
      videoZoom = if (nativeEngineActive) viewModel.videoZoom.value else zoom?.toFloat() ?: viewModel.videoZoom.value,
      videoAspect = viewModel.videoAspect.value.name,
      customAspectRatio = viewModel.currentAspectRatio.value.toFloat(),
      sid = sid ?: -1,
      secondarySid = secondarySid ?: -1,
      subDelayMs = ((subDelay ?: 0.0) * MILLISECONDS_TO_SECONDS).toInt(),
      secondarySubDelayMs = secondarySubDelay?.let { (it * MILLISECONDS_TO_SECONDS).toInt() },
      subSpeed = subSpeed ?: DEFAULT_SUB_SPEED,
      secondarySubSpeed = secondarySubSpeed,
      aid = aid ?: -1,
      audioDelayMs = ((audioDelay ?: 0.0) * MILLISECONDS_TO_SECONDS).toInt(),
      externalSubtitles = viewModel.externalSubtitles.joinToString("|"),
      audioSelection = if (nativeEngineActive) nativeEngineOrNull()?.captureAudioSelection()
        else captureMpvTrackSelection("audio", "aid", pendingSharedAudioSelection),
      subtitleSelection = if (nativeEngineActive) nativeEngineOrNull()?.captureSubtitleSelection()
        else captureMpvTrackSelection("sub", "sid", pendingSharedSubtitleSelection),
      secondarySubtitleSelection = if (nativeEngineActive) null
        else captureMpvTrackSelection("sub", "secondary-sid", pendingSharedSecondarySubtitleSelection),
      isAudioPlayback = isAudioPlaybackState(saveIdentifier),
    )
  }

  private data class SharedMpvTrack(
    val id: Int,
    val metadata: TrackSelectionMetadata,
    val selected: Boolean,
  )

  /** Read the owning renderer, not the last UI/other-engine track snapshot. */
  private fun readSharedMpvTracks(
    type: String,
    externalSubtitlesSnapshot: List<String> = viewModel.externalSubtitles,
    mpvPathToUriLookup: (String) -> String? = viewModel::originalSubtitleUriForMpvPath,
  ): List<SharedMpvTrack>? = runCatching {
    val count = PlaybackSession.getPropertyInt("track-list/count") ?: return@runCatching null
    (0 until count).mapNotNull { index ->
      val prefix = "track-list/$index"
      if (PlaybackSession.getPropertyString("$prefix/type") != type) return@mapNotNull null
      val id = PlaybackSession.getPropertyInt("$prefix/id") ?: return@mapNotNull null
      SharedMpvTrack(
        id = id,
        metadata = TrackSelectionMetadata(
          language = PlaybackSession.getPropertyString("$prefix/lang")?.takeIf { it.isNotBlank() },
          label = PlaybackSession.getPropertyString("$prefix/title")?.takeIf { it.isNotBlank() },
          codec = PlaybackSession.getPropertyString("$prefix/codec")?.takeIf { it.isNotBlank() },
          channelCount = PlaybackSession.getPropertyInt("$prefix/demux-channel-count")?.takeIf { it > 0 },
          externalUri = PlaybackSession.getPropertyString("$prefix/external-filename")?.takeIf { it.isNotBlank() }
            ?.let { raw ->
              // MPV may expose an fd/path for the same external URI stored by Native.
              mpvPathToUriLookup(raw) ?: externalSubtitlesSnapshot.firstOrNull { uri ->
                uri == raw || Uri.parse(uri).path == raw
              } ?: raw
            },
        ),
        selected = PlaybackSession.getPropertyBoolean("$prefix/selected") == true,
      )
    }
  }.getOrNull()

  private fun captureMpvTrackSelection(
    type: String,
    property: String,
    pending: String?,
    usePendingSelection: Boolean =
      pendingSharedTrackMediaId == activeSaveMediaIdentifier &&
        PlaybackSession.isCurrentGeneration(pendingSharedTrackGeneration),
    externalSubtitlesSnapshot: List<String> = viewModel.externalSubtitles,
    mpvPathToUriLookup: (String) -> String? = viewModel::originalSubtitleUriForMpvPath,
  ): String? {
    if (usePendingSelection && pending != null) return pending
    val tracks = readSharedMpvTracks(type, externalSubtitlesSnapshot, mpvPathToUriLookup) ?: return null
    if (tracks.isEmpty()) return null // Opening/teardown is unknown, not an explicit Off choice.
    val selected = PlaybackSession.getPropertyString(property) ?: return null
    val selection = if (selected == "no") SharedTrackSelection.Disabled else {
      val selectedId = selected.toIntOrNull()
      val index = tracks.indexOfFirst { if (selectedId != null) it.id == selectedId else it.selected }
      if (index < 0) return null
      SharedTrackSelection.selected(
        TrackSelectionFingerprint.capture(tracks[index].metadata, TrackSelectionState.SELECTED, index) ?: return null,
      )
    }
    return PlaybackStatePersistence.encodeSelection(selection)
  }

  private fun restorePendingMpvTrackSelections() {
    if (!ownsPlaybackSession() || activeEngineMode != PlaybackEngineMode.MPV ||
      pendingSharedTrackMediaId != activeSaveMediaIdentifier ||
      !PlaybackSession.isCurrentGeneration(pendingSharedTrackGeneration) ||
      PlaybackSession.isPositionRestorePending(pendingSharedTrackGeneration)
    ) return
    fun restore(encoded: String?, type: String, property: String): Boolean {
      if (encoded == null) return true
      val selection = PlaybackStatePersistence.decodeSelection(encoded) ?: return true
      val tracks = readSharedMpvTracks(type) ?: return false
      val index = TrackSelectionMatcher.findMatchIndex(selection, tracks.map { it.metadata }) ?: return false
      if (index == -1) setTrackSelectionId(property, null)
      else setTrackSelectionId(property, tracks[index].id)
      return true
    }
    if (restore(pendingSharedAudioSelection, "audio", "aid")) pendingSharedAudioSelection = null
    if (restore(pendingSharedSubtitleSelection, "sub", "sid")) pendingSharedSubtitleSelection = null
    val pendingSecondarySubtitleSelection = pendingSharedSecondarySubtitleSelection
    if (pendingSecondarySubtitleSelection != null &&
      restore(pendingSecondarySubtitleSelection, "sub", "secondary-sid")
    ) {
      pendingSharedSecondarySubtitleSelection = null
      applySubtitleLayout(
        primaryPosition = subtitlesPreferences.subPos.get(),
        overrideAssSubs = subtitlesPreferences.overrideAssSubs.get(),
        screenWidth = player.width.takeIf { it > 0 }?.toFloat(),
        screenHeight = player.height.takeIf { it > 0 }?.toFloat(),
      )
    }
  }

  private fun readMpvIntSeconds(
    property: String,
    fallback: Int,
  ): Int =
    runCatching {
      PlaybackSession.getPropertyDouble(property)?.toInt()
        ?: PlaybackSession.getPropertyInt(property)
        ?: fallback
    }.getOrDefault(fallback)

  private fun readMpvIntSecondsOrNull(property: String): Int? =
    runCatching {
      PlaybackSession.getPropertyDouble(property)?.toInt()
        ?: PlaybackSession.getPropertyInt(property)
    }.getOrNull()

  private fun Long.toSecondsInt(): Int = (this.coerceAtLeast(0L) / 1000L).toInt()

  /**
   * Loads and applies saved playback state from the database.
   *
   * @param mediaTitle The title of the media being played
   * @return true if saved state was found and applied, false otherwise
   */
  private suspend fun resolvePlaybackState(
    identifier: String,
    legacyIdentifier: String?,
    legacyContentUri: String? = null,
    legacyDataPathCache: MutableMap<String, String?>? = null,
  ): PlaybackStateEntity? {
    playbackStateRepository.getVideoDataByTitle(identifier)?.let { return it }

    fun isCollisionResistant(key: String): Boolean =
      key.startsWith("media:v2:") || key.contains('_')

    // First honor the old URI-derived key; only query the provider after that lookup misses.
    val legacyKey = legacyIdentifier?.takeIf {
      it.isNotBlank() && it != identifier && isCollisionResistant(it)
    }
    if (legacyKey != null) {
      playbackStateRepository.getVideoDataByTitle(legacyKey)?.let { legacyState ->
        val migrated = legacyState.copy(mediaTitle = identifier)
        playbackStateRepository.upsert(migrated)
        Log.d(TAG, "Migrated playback state to collision-resistant media identifier")
        return migrated
      }
    }

    val providerUri = legacyContentUri
      ?.takeIf { it.startsWith("content://", ignoreCase = true) }
      ?: legacyIdentifier?.takeIf { it.startsWith("content://", ignoreCase = true) }
    val providerBackingKey = providerUri?.let { original ->
      val backingPath =
        if (legacyDataPathCache?.containsKey(original) == true) {
          legacyDataPathCache[original]
        } else {
          BoundedProviderIo.legacyDataQuery(
            timeoutMs = M3UParser.PROVIDER_QUERY_TIMEOUT_MS,
            fallback = null,
          ) {
            contentResolver.query(Uri.parse(original), arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { c ->
              if (c.moveToFirst()) c.getString(c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATA)) else null
            }
          }.also { resolved -> legacyDataPathCache?.put(original, resolved) }
        }
      backingPath
    }?.takeIf { !it.isNullOrBlank() }?.let(PlaybackIdentity::forLocalPath)
      ?.takeIf { it != identifier && isCollisionResistant(it) }
    val providerState = providerBackingKey?.let { playbackStateRepository.getVideoDataByTitle(it) }
      ?: return null
    val migrated = providerState.copy(mediaTitle = identifier)
    playbackStateRepository.upsert(migrated)
    Log.d(TAG, "Migrated playback state from content URI backing path")
    return migrated
  }

  private suspend fun loadVideoPlaybackState(
    identifier: String,
    legacyIdentifier: String?,
    loadGeneration: Long,
    positionRestoreOverride: PlaybackPositionRestoreOverride?,
    initialPositionApplied: Boolean,
  ): Boolean {
    if (identifier.isBlank() || !PlaybackSession.isCurrentGeneration(loadGeneration)) {
      return false
    }

    if (isAudioPlaybackState(identifier)) return false

    return runCatching {
      val state = resolvePlaybackState(identifier, legacyIdentifier)

      if (!PlaybackSession.isCurrentGeneration(loadGeneration)) return@runCatching false

      if (positionRestoreOverride == null && !initialPositionApplied) restorePlaybackPosition(state)
      withContext(Dispatchers.Main) {
        if (!PlaybackSession.isCurrentGeneration(loadGeneration)) return@withContext
        pendingSharedTrackMediaId = identifier
        pendingSharedTrackGeneration = loadGeneration
        pendingSharedAudioSelection = state?.audioSelection
        pendingSharedSubtitleSelection = state?.subtitleSelection
        pendingSharedSecondarySubtitleSelection = state?.secondarySubtitleSelection
      }
      applyPlaybackState(state, restoreAudioTrack = positionRestoreOverride == null)

      if (!PlaybackSession.isCurrentGeneration(loadGeneration)) return@runCatching false

      withContext(Dispatchers.Main.immediate) {
        if (!PlaybackSession.isCurrentGeneration(loadGeneration)) return@withContext
        restorePerVideoAspectIfCurrent(
          hasSavedState = state != null,
          rememberVideoAspectPerVideo = playerPreferences.rememberVideoAspectPerVideo.get(),
          loadGenerationIsCurrent = { shouldApplyMpvAspectRestoreForLoad(loadGeneration) },
        ) {
          val savedState = requireNotNull(state)
          viewModel.restoreVideoAspect(savedState.videoAspect, savedState.customAspectRatio, showUpdate = false)
        }
      }

      withContext(Dispatchers.Main) {
        if (!PlaybackSession.isCurrentGeneration(loadGeneration)) return@withContext
        applyDefaultSettings(state)
      }

      state != null || positionRestoreOverride != null
    }.onFailure { e ->
      Log.e(TAG, "Error loading playback state", e)
    }.getOrDefault(false)
  }

  /**
   * Applies saved playback state to MPV.
   *
   * Restores subtitle delay, audio delay, audio and track selections, and playback speed.
   *
   * @param state The saved playback state entity
   */
  private suspend fun applyPlaybackState(
    state: PlaybackStateEntity?,
    restoreAudioTrack: Boolean,
  ) {
    if (state == null) return

    val subDelay = state.subDelay / DELAY_DIVISOR
    val secondarySubDelay = secondarySubtitleDelayForRestore(state.secondarySubDelay, state.subDelay) / DELAY_DIVISOR
    val secondarySubSpeed = secondarySubtitleSpeedForRestore(state.secondarySubSpeed, state.subSpeed)
    val audioDelay = state.audioDelay / DELAY_DIVISOR

    // Restore external subtitles first
    if (state.externalSubtitles.isNotBlank()) {
      val externalSubUris = state.externalSubtitles.split("|").filter { it.isNotBlank() }
      Log.d(TAG, "Restoring ${externalSubUris.size} external subtitle(s)")

      for (subUri in externalSubUris) {
        viewModel.addSubtitleSuspend(Uri.parse(subUri), select = false, silent = true)
      }
    }

    // Always restore subtitle and audio tracks from saved state
    // User's manual selection has highest priority
    if (state.subtitleSelection == null && state.sid > 0) {
      player.sid = state.sid
      Log.d(TAG, "Restored primary subtitle track: ${state.sid} (user selection)")
    }

    if (state.secondarySubtitleSelection == null && state.secondarySid > 0) {
      player.secondarySid = state.secondarySid
      Log.d(TAG, "Restored secondary subtitle track: ${state.secondarySid} (user selection)")
    }

    applySubtitleLayout(
      primaryPosition = subtitlesPreferences.subPos.get(),
      overrideAssSubs = subtitlesPreferences.overrideAssSubs.get(),
      screenWidth = player.width.takeIf { it > 0 }?.toFloat(),
      screenHeight = player.height.takeIf { it > 0 }?.toFloat(),
    )

    if (state.audioSelection == null && restoreAudioTrack && state.aid > 0) {
      player.aid = state.aid
      Log.d(TAG, "Restored audio track: ${state.aid} (user selection)")
    }

    PlaybackSession.setPropertyDouble("sub-delay", subDelay)
    PlaybackSession.setPropertyDouble("secondary-sub-delay", secondarySubDelay.toDouble())
    PlaybackSession.setPropertyDouble("speed", state.playbackSpeed)
    // Re-apply audio-pitch-correction after speed change, as mpv resets it to default
    PlaybackSession.setPropertyBoolean("audio-pitch-correction", audioPreferences.audioPitchCorrection.get())
    PlaybackSession.setPropertyDouble("audio-delay", audioDelay)
    PlaybackSession.setPropertyDouble("sub-speed", state.subSpeed)
    PlaybackSession.setPropertyDouble("secondary-sub-speed", secondarySubSpeed)

    // Restore video zoom from saved state
    PlaybackSession.setPropertyDouble("video-zoom", state.videoZoom.toDouble())
    viewModel.setVideoZoom(state.videoZoom)
  }

  /** Restore common per-video settings on Native as well as MPV. MPV-only timing and
   * track identifiers stay in the shared record untouched; they are not Media3 IDs. */
  private suspend fun applyNativePlaybackState(
    state: PlaybackStateEntity?,
    requestGeneration: Long,
  ) {
    if (requestGeneration == mediaRequestGeneration) {
      visibleMediaPlaybackGeneration = PlaybackSession.state.value.generation
      visibleMediaRequestGeneration = requestGeneration
    }
    nativeEngineOrNull()?.restoreTrackSelections(state?.audioSelection, state?.subtitleSelection)
    nativeSetSpeed(state?.playbackSpeed?.toFloat() ?: DEFAULT_PLAYBACK_SPEED.toFloat())
    viewModel.setVideoZoom(state?.videoZoom ?: playerPreferences.defaultVideoZoom.get())
    val aspectChangeIntent = userAspectChangeIntentToken
    if (shouldApplyAspectRestoreForLoad(
        loadGenerationIsCurrent = requestGeneration == mediaRequestGeneration,
        userAspectChangeOccurredForLoad = aspectChangeIntent.mediaRequestGeneration == requestGeneration,
      )
    ) {
      if (playerPreferences.rememberVideoAspectPerVideo.get() && state != null) {
        viewModel.restoreVideoAspect(state.videoAspect, state.customAspectRatio, showUpdate = false)
      } else {
        viewModel.restoreSavedVideoAspect(showUpdate = false)
      }
    }
    state?.externalSubtitles.orEmpty().split("|").filter { it.isNotBlank() }.forEach { uri ->
      withContext(Dispatchers.IO) {
        viewModel.addSubtitleSuspend(Uri.parse(uri), select = false, silent = true)
      }
    }
  }

  private fun restorePlaybackPosition(state: PlaybackStateEntity?) {
    if (state != null &&
      playerPreferences.savePositionOnQuit.get() &&
      state.lastPosition != 0 &&
      !viewModel.isAudioOnly.value &&
      !isCurrentMediaKnownAudio()
    ) {
      PlaybackSession.setPropertyInt("time-pos", state.lastPosition)
    }
  }

  /**
   * Applies default settings when no saved state exists.
   *
   * Sets subtitle speed to user default if not present in saved state.
   *
   * @param state The saved playback state entity (null if no saved state)
   */
  private fun applyDefaultSettings(state: PlaybackStateEntity?) {
    if (state == null) {
      val defaultSubSpeed = subtitlesPreferences.defaultSubSpeed.get().toDouble()
      PlaybackSession.setPropertyDouble("sub-speed", defaultSubSpeed)
    }
  }

  /**
   * Saves the currently playing file to recently played history.
   *
   * Handles various URI schemes and infers launch source.
   */
  private suspend fun saveRecentlyPlayed() {
    runCatching {
      val uri = extractUriFromIntent(intent)

      if (uri == null) {
        Log.w(TAG, "Cannot save recently played: URI is null")
        return@runCatching
      }

      if (uri.scheme == null) {
        Log.w(TAG, "Cannot save recently played: URI has null scheme: $uri")
        return@runCatching
      }

      if (isTorrentSource(uri.toString(), intent.type)) {
        // Torrent files have their own durable, per-file catalog in the Network tab.
        return@runCatching
      }

      val filePath = RecentlyPlayedOps.resolveRecentlyPlayedFilePath(applicationContext, uri)

      val launchSource =
        when {
          intent.getStringExtra("launch_source") != null -> intent.getStringExtra("launch_source")
          intent.action == Intent.ACTION_SEND -> "share"
          else -> "normal"
        }

      // Prioritize explicit title from playlist or intent
      val resolvedExplicitTitle =
        getPlaylistItemByIndex(playlistIndex)?.fileName?.takeIf { it.isNotBlank() }
          ?: networkPlaylistTitles.getOrNull(playlistIndex)?.takeIf { it.isNotBlank() }
          ?: intent.getStringExtra("title")
          ?: intent.getStringExtra("torrent_media_title")

      val resolvedFileName =
        if (fileName.isBlank() || fileName.equals("stream.mkv", ignoreCase = true) || fileName.equals("stream", ignoreCase = true)) {
          resolvedExplicitTitle ?: fileName
        } else {
          fileName
        }

      // Get parsed video title from MPV
      val mpvTitle =
        runCatching {
          PlaybackSession.getPropertyString("media-title")
        }.getOrNull()

      val videoTitle =
        when {
          !HttpUtils.isLikelyJunkTitle(resolvedExplicitTitle) -> resolvedExplicitTitle
          !HttpUtils.isLikelyJunkTitle(mpvTitle) && mpvTitle != resolvedFileName -> mpvTitle
          else -> null
        }

      // Get duration and file size from MPV
      val duration =
        runCatching {
          (PlaybackSession.getPropertyDouble("duration") ?: 0.0).times(1000).toLong()
        }.getOrDefault(0L)

      val fileSize =
        runCatching {
          // Try multiple properties to get file size
          PlaybackSession.getPropertyDouble("file-size")?.toLong()
            ?: PlaybackSession.getPropertyDouble("stream-end")?.toLong()
            ?: 0L
        }.getOrDefault(0L)

      // Get video resolution from MPV
      val width =
        runCatching {
          PlaybackSession.getPropertyInt("width") ?: PlaybackSession.getPropertyInt("video-params/w") ?: 0
        }.getOrDefault(0)

      val height =
        runCatching {
          PlaybackSession.getPropertyInt("height") ?: PlaybackSession.getPropertyInt("video-params/h") ?: 0
        }.getOrDefault(0)

      // Secure Folder playback should never surface in Recents/playback-history — that would
      // defeat the point of hiding the file in the first place.
      if (isSecureFolderLaunch) {
        Log.d(TAG, "Skipping recently-played save for secure_folder launch: $filePath")
        return@runCatching
      }

      RecentlyPlayedOps.addRecentlyPlayed(
        context = applicationContext,
        filePath = filePath,
        fileName = resolvedFileName,
        videoTitle = videoTitle,
        duration = duration,
        fileSize = fileSize,
        width = width,
        height = height,
        launchSource = launchSource,
      )

      Log.d(TAG, "Saved recently played: $filePath")
      Log.d(TAG, "  - fileName: $resolvedFileName")
      Log.d(TAG, "  - videoTitle: $videoTitle")
      Log.d(TAG, "  - duration: ${duration}ms")
      Log.d(TAG, "  - size: ${fileSize}B")
      Log.d(TAG, "  - resolution: ${width}x$height")
      Log.d(TAG, "  - source: $launchSource")
    }.onFailure { e ->
      Log.e(TAG, "Error saving recently played", e)
    }
  }

  // ==================== Intent and Result Management ====================

  /**
   * Sets the result intent with current playback position and duration.
   * Called when activity is finishing to return data to caller.
   */
  private fun setReturnIntent() {
    Log.d(TAG, "Setting return intent")

    val action =
      if ((callingPackage != null && callingPackage != packageName) ||
        intent.getBooleanExtra("return_result", false)
      ) {
        "is.xyz.mpv.MPVActivity.result"
      } else {
        RESULT_INTENT
      }

    val resultIntent =
      Intent(action).apply {
        viewModel.pos?.let { putExtra("position", it * MILLISECONDS_TO_SECONDS) }
        viewModel.duration?.let { putExtra("duration", it * MILLISECONDS_TO_SECONDS) }
      }

    setResult(RESULT_OK, resultIntent)
  }

  /**
   * Handles new intents to load a different file without recreating the activity.
   *
   * @param intent The new intent
   */
  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    if (isFinishing || isDestroyed) return
    backgroundHandoffJob?.cancel()
    backgroundHandoffJob = null
    pendingBackNavigationBackgroundTransition = false
    miniPlayerHandoffRequested = false
    updatePendingStartMinimized(intent)
    applyStartMinimizedWindowVisibility(pendingStartMinimizedAudio)
    if (pendingStartMinimizedAudio) {
      scheduleStartMinimizedVisibilityRecovery()
    }
    requestAudioOpenFromMini(intent)
    m3uPreflightJob?.cancel()
    preflightM3uParse = null
    val preflightGeneration = ++m3uPreflightGeneration
    if (!playerInitializationComplete) {
      if (!acceptPreparedPlaybackLaunch(intent) || !beginMediaRequest()) {
        finish()
        return
      }
      setIntent(intent)
      pendingSavedPlaylistSelection = null
      if (intent.action != MediaPlaybackService.ACTION_OPEN_PLAYER && !hasAttachableAudioSession(intent)) {
        restoredAudioPlaybackSnapshot = null
        audioPlaybackSessionAttachableAtLaunch = false
      }
      isSecureFolderLaunch = intent.getStringExtra("launch_source") == "secure_folder"
      if (shouldAttemptExternalM3uPreflight(intent)) {
        val launchIntent = intent
        m3uPreflightJob = lifecycleScope.launch {
          preflightExternalM3u(launchIntent, preflightGeneration)
        }
      }
      // Do not let playlist classification delay attaching the player surface.
      continuePlayerInitialization()
    } else if (shouldAttemptExternalM3uPreflight(intent)) {
      m3uPreflightJob = lifecycleScope.launch {
        preflightExternalM3u(intent, preflightGeneration)
      }
      // Install the incoming request immediately; the load path joins the
      // shared preflight job when it needs the parsed playlist.
      handleNewIntent(intent)
    } else handleNewIntent(intent)
  }

  private fun handleNewIntent(sourceIntent: Intent) {
    if (!ownsPlaybackSession()) return

    var intent = sourceIntent

    // Transport intents control the existing session and must not replace its media/source intent.
    when (intent.action) {
      MediaPlaybackService.ACTION_NOTIFICATION_PREVIOUS -> {
        playPreviousQueueItem()
        return
      }
      MediaPlaybackService.ACTION_NOTIFICATION_NEXT -> {
        playNextQueueItem()
        return
      }
      MediaPlaybackService.ACTION_OPEN_PLAYER -> {
        isBackgroundPlaybackSessionActive = false
        pendingBackgroundTransition = false
        if (attachToCurrentPlaybackSessionIfRequested(intent)) {
          PlaybackSession.markForeground()
          isReady = PlaybackSession.state.value.phase == PlaybackPhase.READY
          if (isReady) viewModel.onVideoLoadCompleted()
          applyPlaybackBrightnessPolicy(isAudio = isCurrentMediaKnownAudio())
          if (isCurrentMediaKnownAudio()) setOrientation()
          if (isBackgroundPlaybackEnabled()) {
            if (!serviceBound || mediaPlaybackService == null) {
              startBackgroundPlaybackInternal(bindToActivity = true)
            }
            syncBackgroundPlaybackService(updateThumbnail = true)
          } else {
            endBackgroundPlayback()
          }
          return
        }

        // A process may retain the singleTask Activity after its process-wide queue was cleared.
        // In that case the live-session attach cannot succeed. Convert the notification payload
        // into a normal media launch instead of returning to the stale video that this Activity
        // displayed previously.
        val fallbackUri = intent.getStringExtra("uri")?.takeIf { it.isNotBlank() }
        if (isNativeEngineActive()) {
          val activeNativeUri = buildNativeMediaControlState().uri
          if (fallbackUri == null || fallbackUri == activeNativeUri || fallbackUri == mediaIdentifier) {
            isBackgroundPlaybackSessionActive = false
            pendingBackgroundTransition = false
            if (isBackgroundPlaybackEnabled()) {
              syncBackgroundPlaybackService(updateThumbnail = true)
            } else {
              endBackgroundPlayback()
            }
            return
          }
        }
        if (fallbackUri == null) {
          Log.w(TAG, "Notification re-entry had neither an attachable session nor a fallback URI")
          return
        }
        intent =
          Intent(intent).apply {
            action = Intent.ACTION_VIEW
            // Data and type together (setType clears data); raw paths become file:// URIs.
            AudioResumeLaunch.applyTo(
              this,
              fallbackUri,
              type,
              fallbackMimeType = "audio/*".takeIf { getBooleanExtra("is_audio", false) },
            )
          }
      }
    }

    if (intent.action != MediaPlaybackService.ACTION_OPEN_PLAYER &&
      hasAttachableAudioSession(intent) &&
      attachToCurrentPlaybackSessionIfRequested(intent)
    ) {
      isBackgroundPlaybackSessionActive = false
      pendingBackgroundTransition = false
      isReady = PlaybackSession.state.value.phase == PlaybackPhase.READY
      if (isReady) viewModel.onVideoLoadCompleted()
      applyPlaybackBrightnessPolicy(isAudio = true)
      setOrientation()
      if (isBackgroundPlaybackEnabled()) {
        if (!serviceBound || mediaPlaybackService == null) {
          startBackgroundPlaybackInternal(bindToActivity = true)
        }
        syncBackgroundPlaybackService(updateThumbnail = true)
      } else {
        endBackgroundPlayback()
      }
      return
    }

    if (!acceptPreparedPlaybackLaunch(intent)) return

    if (redirectUnselectedTorrentToPicker(intent, finishCurrent = false)) return

    // A browser may replace the process queue before this singleTask Activity receives its Intent.
    // Snapshot what this Activity actually has loaded before installing any incoming metadata.
    val previouslyLoadedIdentifier = mediaIdentifier
    val previouslyLoadedUri =
      playlist.getOrNull(playlistIndex)?.toString()
        ?: extractUriFromIntent(this.intent)?.toString()
    val previouslyLoadedTorrentFileIndex = this.intent.getIntExtra("torrent_file_index", -1)
    val previousItemWasReady = isReady

    setIntent(intent)
    applyInitialVideoOrientation(intent)
    applyPlaybackBrightnessPolicy(isAudio = isCurrentMediaKnownAudio())
    if (!beginMediaRequest()) return
    cancelPlaybackLoadRecovery()
    pendingSavedPlaylistSelection = null
    if (isCurrentMediaKnownAudio()) setOrientation()

    isBackgroundPlaybackSessionActive = false
    pendingBackgroundTransition = false
    // PlayerActivity is singleTask. After closing a native PiP window Android can deliver the
    // next media through onNewIntent on the same instance; clear terminal/PiP state so the PiP
    // action is available again for the newly loaded video.
    isUserFinishing = false
    wasInPipMode = false
    pendingPipExitResolution = false
    handledPipDismissal = false
    if (!isBackgroundPlaybackEnabled() && (serviceBound || mediaPlaybackService != null || MediaPlaybackService.isRunning())) {
      endBackgroundPlayback()
    }

    // Recompute from the new intent — this activity is singleTask, so opening a different file
    // reuses this same instance via onNewIntent instead of a fresh onCreate. Doing this here
    // (after the notification prev/next and background-resume branches already returned above)
    // means it only changes when genuinely new media is being loaded, not on every onNewIntent
    // call, so a stale true/false from the previous file never leaks into the next one.
    isSecureFolderLaunch = intent.getStringExtra("launch_source") == "secure_folder"

    // Check if this intent has playlist information
    val hasPlaylistExtras =
      intent.hasExtra("playlist_id") ||
        intent.hasExtra("playlist")

    // Load playlist from intent extras first (fast path)
    val playlistFromIntent =
      if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
        intent.getParcelableArrayListExtra("playlist", Uri::class.java) ?: emptyList()
      } else {
        @Suppress("DEPRECATION")
        intent.getParcelableArrayListExtra("playlist") ?: emptyList()
      }

    val preparedPlaybackQueue =
      playlistFromIntent.isEmpty() && restorePreparedPlaybackQueue(intent)

    if (preparedPlaybackQueue) {
      viewModel.refreshPlaylistItems()
    } else if (hasPlaylistExtras || playlistFromIntent.isNotEmpty()) {
      val newPlaylistId = intent.getIntExtra("playlist_id", -1).takeIf { it != -1 }
      playlistId = newPlaylistId
      playlistIndex = intent.getIntExtra("playlist_index", -1).takeIf { it >= 0 }
        ?: intent.getIntExtra("playlistIndex", 0)
      playlistWindowOffset = 0
      playlistTotalCount = playlistFromIntent.size.takeIf { it > 0 } ?: -1
      playlist = playlistFromIntent
      playlistItems = emptyList()
      playlistEntity = null
      isM3uPlaylist = false
      loadNetworkPlaylistMetadata(intent)
      if (playlist.isNotEmpty()) {
        playlistIndex = playlistIndex.coerceIn(0, playlist.lastIndex)
        publishPlaylistToSession()
        viewModel.refreshPlaylistItems()
      }
    } else {
      // A genuine standalone media intent replaces the old queue. Notification actions returned
      // above, so they can never accidentally clear it.
      playlistId = null
      playlistIndex = 0
      playlistWindowOffset = 0
      playlistTotalCount = -1
      playlist = emptyList()
      playlistItems = emptyList()
      playlistEntity = null
      isM3uPlaylist = false
      networkPlaylistPaths = emptyList()
      networkPlaylistTitles = emptyList()
      networkPlaylistHeaders = emptyList()
      networkPlaylistConnectionId = -1L
      PlaybackSession.clearQueue()
    }

    // If playlist is empty but playlist_id is provided, load from database
    if (playlist.isEmpty() && playlistId != null) {
      lifecycleScope.launch(Dispatchers.IO) {
        val pid = playlistId ?: return@launch
        try {
          loadPlaylistById(
            pid = pid,
            sourceIntent = intent,
            logPrefix = "onNewIntent: Loaded",
          )
        } catch (e: Exception) {
          Log.e(TAG, "onNewIntent: Failed to load playlist from database", e)
        }
      }
    }

    // Auto-generate playlist from folder if playlist mode is enabled and no playlist_id
    if (playlist.isEmpty() && playlistId == null && playerPreferences.playlistMode.get()) {
      generatePlaylistFromFolder(intent)
    }

    // Extract the new fileName before loading the file
    fileName = getFileName(intent)
    if (fileName.isBlank()) {
      fileName = intent.data?.lastPathSegment ?: "Unknown Video"
    }
    legacyMediaIdentifier = getLegacyMediaIdentifier(intent, fileName)
    mediaIdentifier = getMediaIdentifier(intent, fileName)

    // Set HTTP headers (including referer) BEFORE loading the new file
    setHttpHeadersFromExtras(intent.extras)

    // Load the new file — but skip reload if the same item is already playing
    getPlayableUri(intent)?.let { uri ->
      // If the requested song is the same URI that's already loaded (e.g. user tapped the
      // currently-playing song from the Songs tab), don't restart from position 0.
      val incomingOriginalUri = extractUriFromIntent(intent)?.toString()
      val incomingTorrentFileIndex = intent.getIntExtra("torrent_file_index", -1)
      val incomingIsTorrent = isTorrentSource(incomingOriginalUri ?: uri, intent.type)
      val alreadyPlayingThisItem =
        previousItemWasReady &&
          if (incomingIsTorrent) {
            incomingOriginalUri != null &&
              incomingOriginalUri == previouslyLoadedUri &&
              incomingTorrentFileIndex == previouslyLoadedTorrentFileIndex
          } else {
            previouslyLoadedIdentifier.isNotBlank() && previouslyLoadedIdentifier == mediaIdentifier ||
              (incomingOriginalUri != null && incomingOriginalUri == previouslyLoadedUri)
          }

      if (alreadyPlayingThisItem) {
        Log.d(TAG, "onNewIntent: same item already playing, skipping reload")
        // Just ensure the player is visible
        if (isBackgroundPlaybackEnabled()) {
          syncBackgroundPlaybackService(updateThumbnail = false)
        }
        return@let
      }

      currentPlayableUri = uri
      isReady = false
      clearStaleMediaMetadataForLoad()
      viewModel.onVideoLoadStarted()
      val originalUri = extractUriFromIntent(intent)
      val shouldExpandM3u =
        M3uPlaybackPolicy.shouldExpandInApp(
          playableUri = uri,
          originalUri = originalUri?.toString(),
          fileName = fileName,
          mimeType = resolvePlaybackMimeType(intent.type, intent.getStringExtra("mime_type")),
          hasExistingPlaylist = playlist.isNotEmpty(),
          hasPlaylistId = playlistId != null,
        )
      if (shouldExpandM3u) {
        startMediaLoad(
          playableUri = uri,
          originalUri = originalUri?.toString(),
          expandM3u = true,
        )
      } else {
        startMediaLoad(uri, originalUri?.toString())
      }
    }
  }

  private fun deferInitialMediaLoadIfNeeded(
    expandM3u: Boolean = false,
    load: () -> Unit,
  ): Boolean {
    if (!deferInitialMediaLoadUntilForeground) return false
    val isForegroundAndUnlocked =
      lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && !isDeviceScreenOffOrLocked()
    if (isForegroundAndUnlocked) {
      deferInitialMediaLoadUntilForeground = false
      return false
    }
    val expectedRequestGeneration = mediaRequestGeneration
    pendingInitialM3uExpansion = expandM3u
    pendingInitialMediaLoad = {
      if (expectedRequestGeneration == mediaRequestGeneration && ownsPlaybackSession()) load()
    }
    return true
  }

  private fun dispatchPendingInitialMediaLoadIfReady() {
    if (!deferInitialMediaLoadUntilForeground ||
      !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) ||
      isDeviceScreenOffOrLocked() || !ownsPlaybackSession()
    ) return
    val pendingLoad = pendingInitialMediaLoad
    pendingInitialMediaLoad = null
    deferInitialMediaLoadUntilForeground = false
    pendingLoad?.invoke()
  }

  private fun invalidateDeferredInitialMediaLoad() {
    pendingInitialMediaLoad = null
    pendingInitialM3uExpansion = false
    deferInitialMediaLoadUntilForeground = false
  }

  private fun startMediaLoad(
    playableUri: String,
    originalUri: String? = null,
    expandM3u: Boolean = false,
    preserveTorrentSession: Boolean = false,
    positionRestoreOverride: PlaybackPositionRestoreOverride? = null,
  ) {
    if (!ownsPlaybackSession()) return
    if (expandM3u) pendingInitialM3uExpansion = true
    if (deferInitialMediaLoadIfNeeded(expandM3u) {
        startMediaLoad(playableUri, originalUri, expandM3u, preserveTorrentSession, positionRestoreOverride)
      }
    ) return
    val autoResumeRequested = pendingAutoResumeForCurrentLoad
    pendingAutoResumeForCurrentLoad = false
    val loadPositionRestoreOverride = positionRestoreOverride ?: pendingInterpolationRestore
      ?.takeIf { pendingInterpolationEngine?.first == mediaIdentifier }
    pendingInterpolationRestore = null
    pendingInterpolationEngine = null
    mediaLoadJob?.cancel()
    cancelPlaybackLoadRecovery()
    playWhenFileLoaded = true
    val sourceIntent = Intent(intent)
    val sourceMimeType =
      resolvePlaybackMimeType(sourceIntent.type, sourceIntent.getStringExtra("mime_type"))
    val requestedFileName = fileName
    val isWebDavPlayback =
      sourceIntent.getStringExtra("network_file_path")?.isNotBlank() == true &&
        sourceIntent.getLongExtra("network_connection_id", -1L) != -1L
    val requestedMediaIdentifier = mediaIdentifier
    val requestedLegacyMediaIdentifier = legacyMediaIdentifier
    val requestedPlaylistIndex = playlistIndex
    val requestedQueueItem = PlaybackSession.queue.value.items.getOrNull(requestedPlaylistIndex)
    val networkVideoEvidence =
      sourceIntent.type?.startsWith("video/", ignoreCase = true) == true ||
        sourceIntent.getStringExtra("mime_type")?.startsWith("video/", ignoreCase = true) == true ||
        extractUriFromIntent(sourceIntent)?.lastPathSegment?.fileExtension()?.lowercase() in FileTypeUtils.VIDEO_EXTENSIONS
    val networkStreamVideoHint =
      sourceIntent.getStringExtra("launch_source") == "network_stream" &&
        !isKnownAudioLaunch(sourceIntent) &&
        (requestedQueueItem?.isTrustedNetworkVideoSource() == true ||
          (requestedQueueItem == null && networkVideoEvidence))
    val jellyfinStreamVideoHint =
      sourceIntent.getStringExtra("launch_source") == "jellyfin_stream" &&
        !isKnownAudioLaunch(sourceIntent)
    val streamVideoHint = networkStreamVideoHint || jellyfinStreamVideoHint
    val requestGeneration = mediaRequestGeneration
    val incomingSource = originalUri ?: extractUriFromIntent(sourceIntent)?.toString() ?: playableUri
    // The torrent engine exposes a temporary localhost URL to the player. During an engine
    // handoff that URL is not itself a torrent URI, so relying only on isTorrentSource() would
    // call stopStream() and leave MPV with a dead curl connection.
    val keepsActiveTorrent =
      activeTorrentSourceUri != null &&
        (originalUri == null || isTorrentSource(incomingSource, sourceIntent.type))
    if (!preserveTorrentSession && !keepsActiveTorrent && !isTorrentSource(incomingSource, sourceIntent.type)) {
      activeTorrentSourceUri = null
    }
    val requestedSource = if (keepsActiveTorrent) activeTorrentSourceUri!! else incomingSource
    val requestedHeaders =
      buildPlaybackHeaders(
        Uri.parse(requestedSource),
        PlaybackHttpHeaders.fromFlatPairs(sourceIntent.extras?.getStringArray("headers")),
        requestedQueueItem?.headers.orEmpty(),
      )
    val requestedTorrentFileIndex = sourceIntent.getIntExtra("torrent_file_index", -1).takeIf { it >= 0 }
    val isTorrentRequest =
      preserveTorrentSession ||
        keepsActiveTorrent ||
        isTorrentSource(requestedSource, sourceIntent.type) ||
        isTorrentSource(playableUri, sourceIntent.type)
    mediaLoadJob =
      lifecycleScope.launch(mediaLoadDispatcher) {
        try {
          // A closed WebDAV item can leave the process-wide PlaybackSession holding the previous
          // proxy registration while the singleTask activity receives the next intent. Stop and
          // await that session before resolving the replacement item so both MPV and Media3 get a
          // fresh proxy registration and upstream client.
          if (isWebDavPlayback && !preserveTorrentSession) {
            PlaybackSession.stop(clearQueue = false)
            if (!PlaybackSession.awaitStopCompletion()) {
              throw IllegalStateException("Timed out stopping previous WebDAV playback")
            }
          }
          // A renderer handoff may carry only the proxy's localhost URL. Never tear down the
          // torrent from that load based on URI classification; the explicit handoff flag means
          // the proxy is still owned by the current playback session.
          if (!isTorrentRequest && !preserveTorrentSession) {
            torrentStreamingEngine.stopStream()
          }
          if (isTorrentRequest && !advancedPreferences.enableP2pStreaming.get()) {
            torrentStreamingEngine.stopStream()
            playWhenFileLoaded = false
            withContext(Dispatchers.Main) {
              ensureCurrentMediaRequest(requestGeneration)
              viewModel.onVideoLoadCompleted()
              viewModel.showToast(getString(R.string.toast_torrent_streaming_disabled))
            }
            return@launch
          }

          val loadFileName =
            if (expandM3u || shouldAttemptExternalM3uPreflight(sourceIntent)) {
              resolveExternalM3uFileName(sourceIntent, playableUri, requestedFileName)
            } else {
              requestedFileName
            }
          val expandM3uForRequest =
            expandM3u || shouldExpandExternalM3u(sourceIntent, playableUri, loadFileName)
          val expandedDynamicM3u =
            expandM3uForRequest &&
              loadDynamicM3uPlaylist(
                uriString = playableUri,
                sourceIntent = sourceIntent,
                requestGeneration = requestGeneration,
              )
          if (expandM3uForRequest && requestGeneration == mediaRequestGeneration) {
            pendingInitialM3uExpansion = false
          }
          if (expandedDynamicM3u) {
            withContext(Dispatchers.Main) {
              ensureCurrentMediaRequest(requestGeneration)
              if (playlist.isNotEmpty()) {
                loadPlaylistItem(playlistIndex.coerceIn(0, playlist.lastIndex))
              }
            }
            return@launch
          }

          var resolvedPlayableUri = playableUri
          var resolvedOriginalUri = requestedSource
          var resolvedFileName = loadFileName
          var resolvedMediaIdentifier = requestedMediaIdentifier
          var resolvedMimeType = sourceMimeType ?: "audio/*".takeIf { isKnownAudioLaunch(sourceIntent) }
          var torrentResult: TorrentStreamResult? = null

          if (isTorrentRequest && preserveTorrentSession) {
            // The Native -> MPV renderer handoff must reuse the existing localhost proxy. Calling
            // startStream() here would clean up the current libtorrent handle while the outgoing
            // HTTP reader is still active; its ensureActive() would then throw "Torrent stream
            // stopped" and MPV would report a curl connection failure.
            resolvedPlayableUri = playableUri
            resolvedOriginalUri = activeTorrentSourceUri ?: requestedSource
            resolvedFileName = requestedFileName
            resolvedMimeType = sourceMimeType
          } else if (isTorrentRequest) {
            val result =
              torrentStreamingEngine.startStream(
                TorrentStreamRequest(
                  source = requestedSource,
                  fileIndex = requestedTorrentFileIndex,
                  preparationId = sourceIntent.getStringExtra("torrent_preparation_id"),
                ),
              )
            coroutineContext.ensureActive()
            if (!isCurrentMediaRequest(requestGeneration)) {
              throw CancellationException("Torrent request was replaced")
            }
            torrentResult = result
            activeTorrentSourceUri = result.source
            resolvedPlayableUri = result.localUrl
            resolvedOriginalUri = result.source
            resolvedFileName = result.selectedFile.name
            resolvedMimeType = result.selectedFile.mimeType
            resolvedMediaIdentifier = PlaybackIdentity.forTorrent(result.infoHash, result.selectedFile.index)

            try {
              networkStreamEntryRepository.replaceTorrentFiles(
                canonicalSourceUri = result.source,
                infoHash = result.infoHash,
                files =
                  result.playableFiles.map { file ->
                    NetworkStreamEntryRepository.TorrentFile(
                      index = file.index,
                      path = file.path,
                      name = file.name,
                      size = file.size,
                    )
                  },
              )
            } catch (cancellation: CancellationException) {
              throw cancellation
            } catch (error: Exception) {
              Log.e(TAG, "Failed to persist torrent file catalog", error)
            }
            coroutineContext.ensureActive()
            if (!isCurrentMediaRequest(requestGeneration)) {
              throw CancellationException("Torrent request was replaced")
            }

            withContext(Dispatchers.Main) {
              ensureCurrentMediaRequest(requestGeneration)
              fileName = resolvedFileName
              legacyMediaIdentifier = null
              mediaIdentifier = resolvedMediaIdentifier
              currentPlayableUri = resolvedPlayableUri
              intent.setDataAndType(Uri.parse(result.source), result.selectedFile.mimeType)
              intent.putExtra("title", result.selectedFile.name)
              intent.putExtra("torrent_file_index", result.selectedFile.index)
              intent.putExtra("is_audio", result.selectedFile.mimeType.startsWith("audio/"))
            }
          }

          val networkPath = sourceIntent.getStringExtra("network_file_path")
          val networkConnectionId = sourceIntent.getLongExtra("network_connection_id", -1L)
          val networkSource =
            if (!networkPath.isNullOrBlank() && networkConnectionId != -1L) {
              NetworkPlaybackSource(networkConnectionId, networkPath)
            } else {
              null
            }
          val audioLaunch = isKnownAudioLaunch(sourceIntent)
          val itemMimeType =
            sequenceOf(requestedQueueItem?.mimeType, resolvedMimeType)
              .filterNotNull()
              .firstOrNull { mimeType ->
                !audioLaunch || mimeType.startsWith("audio/") || mimeType.startsWith("video/")
              } ?: "audio/*".takeIf { audioLaunch }
          val builtItem =
            (
              if (!isTorrentRequest) {
                requestedQueueItem?.copy(
                  playableUri = resolvedPlayableUri,
                  headers = requestedHeaders,
                  mimeType = itemMimeType,
                )
              } else {
                null
              }
            ) ?: PlaybackItem(
              stableId = resolvedMediaIdentifier.ifBlank { PlaybackIdentity.forUri(resolvedOriginalUri) },
              originalUri = resolvedOriginalUri,
              playableUri = resolvedPlayableUri,
              title = resolvedFileName,
              mimeType = itemMimeType,
              headers = requestedHeaders,
              networkSource = networkSource,
              torrentFileIndex = torrentResult?.selectedFile?.index,
            )
          val launchIntentUri = extractUriFromIntent(sourceIntent)?.toString()
          val item =
            probeLocalHdrMetadata(
              if (launchIntentUri != null &&
                (builtItem.originalUri == launchIntentUri || builtItem.playableUri == launchIntentUri)
              ) {
                mergePlaybackLaunchMetadata(
                  item = builtItem,
                  videoWidth = intentVideoDimension(sourceIntent, "width"),
                  videoHeight = intentVideoDimension(sourceIntent, "height"),
                  hdrMetadata = intentHdrMetadata(sourceIntent),
                )
              } else {
                builtItem
              }
            )
          if (requestedQueueItem != null && item.hdrMetadata != requestedQueueItem.hdrMetadata) {
            PlaybackSession.updateCurrentQueueItemMetadata(requestedQueueItem, item)
          }
          val cookieSource =
            sequenceOf(resolvedPlayableUri, resolvedOriginalUri)
              .firstOrNull { value -> value.startsWith("http://", true) || value.startsWith("https://", true) }
          if (cookieSource != null) {
            androidCookieJar
              .exportForPlayback(cookieSource, AndroidCookieJar.playbackCookieFile(this@PlayerActivity))
              .onFailure { error -> Log.w(TAG, "Failed to prepare playback cookies", error) }
          }
          ensureCurrentMediaRequest(requestGeneration)
          if (requestedQueueItem == null || isTorrentRequest) {
            val torrentSeries = torrentResult?.takeIf { it.playableFiles.size > 1 }
            if (torrentSeries != null) {
              // A multi-file torrent is a series: expose every episode as its own queue entry so
              // the playlist sheet and next/previous can navigate between them.
              val orderedFiles =
                torrentSeries.playableFiles.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
              val seriesItems =
                orderedFiles.map { file ->
                  if (file.index == torrentSeries.selectedFile.index) {
                    item
                  } else {
                    PlaybackItem(
                      stableId = PlaybackIdentity.forTorrent(torrentSeries.infoHash, file.index),
                      originalUri = torrentSeries.source,
                      playableUri = torrentSeries.source,
                      title = file.name,
                      mimeType = file.mimeType,
                      headers = requestedHeaders,
                      torrentFileIndex = file.index,
                    )
                  }
                }
              val selectedPosition =
                orderedFiles.indexOfFirst { it.index == torrentSeries.selectedFile.index }.coerceAtLeast(0)
              commitMediaRequest(requestGeneration) {
                PlaybackSession.replaceQueue(seriesItems, selectedPosition, isExplicitQueue = true)
              }
              withContext(Dispatchers.Main) {
                ensureCurrentMediaRequest(requestGeneration)
                playlistId = null
                playlistItems = emptyList()
                playlistEntity = null
                isM3uPlaylist = false
                playlist = seriesItems.map { queued -> Uri.parse(queued.originalUri) }
                playlistIndex = selectedPosition
                playlistWindowOffset = 0
                playlistTotalCount = seriesItems.size
                networkPlaylistPaths = seriesItems.map { "" }
                networkPlaylistTitles = seriesItems.map { queued -> queued.title.orEmpty() }
                networkPlaylistHeaders = seriesItems.map(PlaybackItem::headers)
                networkPlaylistConnectionId = -1L
                viewModel.refreshPlaylistItems()
              }
            } else {
              commitMediaRequest(requestGeneration) { PlaybackSession.replaceQueue(listOf(item), 0) }
            }
          }
          val restoreOverride =
            loadPositionRestoreOverride ?: AudiobookPlayback.positionForLoad(item, sourceIntent)
          issuePlaybackLoad(
            item = item,
            attempt = 0,
            requestGeneration = requestGeneration,
            legacyMediaIdentifier = requestedLegacyMediaIdentifier.takeUnless { isTorrentRequest },
            streamVideoHint = streamVideoHint,
            positionRestoreOverride = restoreOverride,
            autoResumeRequested = autoResumeRequested,
          )
        } catch (error: CancellationException) {
          throw error
        } catch (error: Exception) {
          cancelPlaybackLoadRecovery()
          playWhenFileLoaded = false
          isAdvancingAtEof = false
          Log.e(TAG, "Failed to load media URL", error)
          withContext(Dispatchers.Main) {
            if (!isCurrentMediaRequest(requestGeneration)) return@withContext
            if (pendingStartMinimizedAudio) {
              pendingStartMinimizedAudio = false
              applyStartMinimizedWindowVisibility(false)
            }
            viewModel.onVideoLoadCompleted()
            val message =
              if (isTorrentRequest && error is TorrentStreamException) {
                error.message?.takeIf { it.isNotBlank() } ?: getString(R.string.toast_playback_load_failed)
              } else {
                getString(R.string.toast_playback_load_failed)
              }
            viewModel.showToast(message)
          }
        }
      }
  }

  private suspend fun issuePlaybackLoad(
    item: PlaybackItem,
    attempt: Int,
    requestGeneration: Long,
    legacyMediaIdentifier: String? = null,
    ytdlFormat: String? = null,
    streamVideoHint: Boolean = false,
    positionRestoreOverride: PlaybackPositionRestoreOverride? = null,
    autoResumeRequested: Boolean = false,
  ) {
    ensureCurrentMediaRequest(requestGeneration)
    // A new item owns the renderer handoff. Do not let a previous video's delayed first-frame
    // callback change visibility or playback state after this load has started.
    engineHandoffJob?.cancel()
    engineHandoffJob = null
    val savePositionOnQuit = playerPreferences.savePositionOnQuit.get()
    val looksLikeWebSource = sequenceOf(item.originalUri, item.playableUri).any(YtdlpManager::requiresYtdlp)
    val shouldProbeRadio =
      (PlaybackSession.queue.value.isM3u || isM3uPlaylist ||
        intent.getStringExtra("launch_source") == "m3u_playlist") &&
        !streamVideoHint &&
        (looksLikeWebSource || item.isDefinitelyAudioOnly())
    // Extensionless Icecast mounts are direct audio, not webpages. Probe them before yt-dlp so an
    // endless radio response is never handed to the generic webpage extractor.
    val (preflight, resolvedPageMediaUrl) =
      coroutineScope {
        val savedPlaybackStateJob =
          async(Dispatchers.IO) {
            val legacyDataPathCache = mutableMapOf<String, String?>()
            immediatePlaybackStateSaveJob?.join()
            val legacyContentUri = listOfNotNull(item.originalUri, item.playableUri)
              .firstOrNull { source -> Uri.parse(source).scheme.equals("content", ignoreCase = true) }
            resolvePlaybackState(item.stableId, legacyMediaIdentifier, legacyContentUri, legacyDataPathCache)
              ?: resolvePlaybackState(mediaIdentifier, legacyMediaIdentifier, legacyContentUri, legacyDataPathCache)
              ?: playbackStateRepository.getVideoDataByTitle(PlaybackIdentity.forUri(item.playableUri))
              ?: playbackStateRepository.getVideoDataByTitle(PlaybackIdentity.forLocalPath(item.playableUri))
          }
        val radioMimeTypeJob =
          if (shouldProbeRadio) {
            async(Dispatchers.IO) {
              app.infinity.mpvz.utils.media.RadioStreamProbe.detectAudioMimeType(item.playableUri, item.headers)
            }
          } else {
            null
          }
        // Start runtime readiness alongside saved-position lookup and any ambiguous M3U radio probe.
        // If the probe confirms direct audio, cancel prep rather than waiting for it or installing
        // yt-dlp unnecessarily; true web-video entries can use that probe time as preparation time.
        val ytdlpPreparationJob =
          if (looksLikeWebSource && !item.isDefinitelyAudioOnly()) {
            async(Dispatchers.IO) {
              try {
                YtdlpManager.prepareForPlayback(this@PlayerActivity, item.playableUri) { line ->
                  line.trim().takeIf { it.isNotEmpty() }?.let { message -> Log.d(TAG, message) }
                }
              } catch (error: CancellationException) {
                throw error
              } catch (error: Exception) {
                Log.w(TAG, "yt-dlp preflight failed", error)
                false
              }
            }
          } else {
            null
          }
        val radioMimeType =
          radioMimeTypeJob?.let { probeJob ->
            withTimeoutOrNull(RADIO_PROBE_BUDGET_MS) { probeJob.await() }
              .also { result -> if (result == null && probeJob.isActive) probeJob.cancel() }
          }
        ensureCurrentMediaRequest(requestGeneration)
        val requiresYtdlpForPreflight = looksLikeWebSource && radioMimeType == null
        if (!requiresYtdlpForPreflight) ytdlpPreparationJob?.cancel()
        val ytdlpReady =
          when {
            !requiresYtdlpForPreflight -> true
            ytdlpPreparationJob != null -> ytdlpPreparationJob.await()
            else ->
              YtdlpManager.prepareForPlayback(this@PlayerActivity, item.playableUri) { line ->
                line.trim().takeIf { it.isNotEmpty() }?.let { message -> Log.d(TAG, message) }
              }
          }
        ensureCurrentMediaRequest(requestGeneration)
        val resolvedPageMediaUrlJob =
          if (requiresYtdlpForPreflight && ytdlpReady) {
            async(Dispatchers.IO) {
              YtdlpManager.resolveDirectMediaUrl(this@PlayerActivity, item.playableUri) { line ->
                line.trim().takeIf { it.isNotEmpty() }?.let { message -> Log.d(TAG, message) }
              }
            }
          } else {
            null
          }
        Pair(
          Triple(savedPlaybackStateJob.await(), radioMimeType, ytdlpReady),
          resolvedPageMediaUrlJob?.await(),
        )
      }
    val (savedPlaybackState, radioMimeType, ytdlpReady) = preflight
    if (!ytdlpReady) throw IllegalStateException("yt-dlp could not be prepared for web playback")
    // Only hold the load paused for a position restore when there is an actual saved position to
    // restore. A first-time torrent (or any first-time open) has nothing to restore, so MPV must
    // start unpaused and begin buffering immediately instead of waiting for a manual play tap.
    val restoreSavedPosition =
      positionRestoreOverride != null ||
        (playerPreferences.savePositionOnQuit.get() && (savedPlaybackState?.lastPosition ?: 0L) != 0L)
    // Give mpv the resume point as a load-local option so the demuxer starts there instead of
    // decoding at zero and visibly seeking only after FILE_LOADED.
    val candidateInitialPositionSeconds =
      if (positionRestoreOverride != null) {
        positionRestoreOverride.positionSeconds?.takeIf { it.isFinite() && it > 0.0 }
      } else if (restoreSavedPosition && !item.isDefinitelyAudioOnly()) {
        savedPlaybackState?.lastPosition
          ?.takeIf { it > 0 }
          ?.toDouble()
      } else {
        null
      }
    val initialPositionSeconds = candidateInitialPositionSeconds.takeIf { radioMimeType == null }
    val requiresYtdlp = looksLikeWebSource && radioMimeType == null
    ensureCurrentMediaRequest(requestGeneration)
    // Re-check auto-resume right before the engine commits the load. A stop or lock during the
    // asynchronous preflight must keep playback paused; a later foreground return renews it.
    val effectivePositionRestoreOverride =
      withContext(Dispatchers.Main) {
        resolvePositionRestoreOverrideForLoad(positionRestoreOverride, autoResumeRequested)
      }
    val playbackItem = preparePlaybackItemForLoad(item, resolvedPageMediaUrl, radioMimeType)
    val playbackRequiresYtdlp = radioMimeType == null && YtdlpManager.requiresYtdlp(playbackItem.playableUri)
    // A playable Stream result is already a direct media URL; yt-dlp's successful video-format
    // resolution is likewise a trusted hint. Do not infer video from arbitrary extensionless URLs.
    val nativeVideoHint = streamVideoHint || (requiresYtdlp && resolvedPageMediaUrl != null)
    nativeVideoHintMediaId = item.stableId.takeIf { nativeVideoHint }
    // Native Media3 is used for HDR-family video, while MPV remains the normal video/audio
    // pipeline. Auto keeps ordinary videos on MPV and routes HDR, HLG, and Dolby Vision to Native.
    val configuredEngine =
      manualEngineOverride
        ?.takeIf { it.first == item.stableId }
        ?.second
        ?: decoderPreferences.playbackEngine.get()
    val selectedEngine =
      when {
        playbackItem.isDefinitelyAudioOnly() -> PlaybackEngineMode.MPV
        else -> resolvePlaybackEngineMode(configuredEngine, playbackItem, videoHint = nativeVideoHint)
      }
    val nativeResolvedUri =
      if (selectedEngine == PlaybackEngineMode.NATIVE && requiresYtdlp) {
        resolvedPageMediaUrl
      } else {
        null
      }
    val nativeItem = if (nativeResolvedUri != null || radioMimeType != null) playbackItem else item
    val nativeSourceIsPlayable = !isTorrentSource(nativeItem.playableUri, nativeItem.mimeType)
    val canUseNative =
      selectedEngine == PlaybackEngineMode.NATIVE &&
        // Native remains video-only. Trust only direct Stream provenance or a successful video
        // extraction when an otherwise valid CDN URL omits its filename extension/MIME.
        nativeItem.declaredMediaKind(videoHint = nativeVideoHint) == DeclaredPlaybackMediaKind.VIDEO &&
        // Media3 cannot open a magnet/torrent source. Leave unresolved torrent items on MPV,
        // which owns torrent resolution and can hand Media3 a real stream later.
        (!item.requiresTorrentResolution() || nativeSourceIsPlayable) &&
        (!requiresYtdlp || nativeResolvedUri != null)
    Log.i(
      TAG,
      "Native eligibility engine=$selectedEngine canUse=$canUseNative " +
        "audioOnly=${nativeItem.isDefinitelyAudioOnly()} torrentUnresolved=${item.requiresTorrentResolution()} " +
        "sourcePlayable=$nativeSourceIsPlayable ytdlp=$requiresYtdlp resolved=${nativeResolvedUri != null} " +
        "uri=${nativeItem.playableUri}",
    )
    if (canUseNative) {
      if (activeEngineMode == PlaybackEngineMode.MPV && PlaybackSession.state.value.currentItem != null) {
        captureActiveJellyfinPosition()
        reportJellyfinStop()
        PlaybackSession.stop(clearQueue = false)
        if (!PlaybackSession.awaitStopCompletion()) {
          throw IllegalStateException("Timed out waiting for previous playback to stop")
        }
      }
      val nativeStarted =
        withContext(Dispatchers.Main) {
          try {
            if (activeEngineMode == PlaybackEngineMode.NATIVE) {
              captureActiveJellyfinPosition()
              reportJellyfinStop()
            }
            activeSaveMediaIdentifier = item.stableId
            activeEngineMode = PlaybackEngineMode.NATIVE
            viewModel.setNativeEngineActive(true)
            viewModel.setAmbientLifecycleActive(true)
            binding.player.visibility = View.GONE
            setNativeVideoSurfaceVisible(true)
            viewModel.clearNativeExternalSubtitles()
            configureNativeEngineIfNeeded(force = true)
            nativeEngine.clearPreviousSubtitleTracks()
            val nativePlayableUri = PlaybackSession.resolvePlayableUriForNative(nativeItem)
            nativeEngine.setRepeatMode(viewModel.repeatMode.value)
            Log.d(
              TAG,
              "Native restore savedPositionSeconds=${savedPlaybackState?.lastPosition} " +
                "restoreEnabled=$restoreSavedPosition override=${effectivePositionRestoreOverride != null} " +
                "appliedPositionMs=${initialPositionSeconds?.times(1000.0)?.toLong() ?: 0L}",
            )
            nativeEngine.play(
              nativePlayableUri.toUri(),
              startPositionMs = (initialPositionSeconds?.times(1000.0)?.toLong() ?: 0L),
              autoplay = effectivePositionRestoreOverride?.paused != true,
              headers = nativeItem.headers,
              mimeType = nativeItem.mimeType,
              sourceUri = nativeItem.originalUri.toUri(),
              mediaId = nativeItem.stableId,
            )
            startJellyfinReporting(nativeItem.originalUri)
            applyNativePlaybackState(savedPlaybackState, requestGeneration)
            if (isLaunchIntentItem(nativeItem, intent)) {
              intent.extras?.let { addSubtitlesFromExtras(it) }
            }
            viewModel.onVideoLoadCompleted()
            true
          } catch (cancelled: CancellationException) {
            throw cancelled
          } catch (error: Exception) {
            Log.e(TAG, "Failed to start Native playback; falling back to MPV", error)
            if (activeEngineMode == PlaybackEngineMode.NATIVE) {
              captureActiveJellyfinPosition()
              reportJellyfinStop()
            }
            activeEngineMode = PlaybackEngineMode.MPV
            viewModel.setNativeEngineActive(false)
            viewModel.setAmbientLifecycleActive(false)
            setVideoAmbientPresentationActive(false)
            nativeEngineForCleanup()?.stop()
            MediaPlaybackService.setNativeRendererOwnership(false)
            setNativeVideoSurfaceVisible(false)
            showMpvSurfaceUnlessMusic()
            false
          }
        }
      if (nativeStarted) return
    }
    // If a web source cannot be resolved to a direct Media3 URL, retain the MPV fallback.
    withContext(Dispatchers.Main) {
      if (requiresYtdlp || selectedEngine != PlaybackEngineMode.NATIVE) {
        if (activeEngineMode == PlaybackEngineMode.NATIVE) {
          captureActiveJellyfinPosition()
          reportJellyfinStop()
        }
        activeEngineMode = PlaybackEngineMode.MPV
        viewModel.setNativeEngineActive(false)
        // Remove the ambient frame before MPV binds its SurfaceView. Re-enabling it is deferred
        // until the MPV surface is ready, avoiding a one-frame scale/deformation during startup.
        viewModel.setAmbientLifecycleActive(false)
        setVideoAmbientPresentationActive(false)
        nativeEngineForCleanup()?.stop()
        setNativeVideoSurfaceVisible(false)
        showMpvSurfaceUnlessMusic()
      }
    }
    if (!PlaybackSession.awaitStopCompletion()) {
      throw IllegalStateException("Timed out waiting for previous playback to stop")
    }
    ensureCurrentMediaRequest(requestGeneration)
    val generation =
      PlaybackSession.loadWithBoundedProviderResolution(
        item = playbackItem,
        restoreSavedPosition = restoreSavedPosition,
        positionRestoreOverride = effectivePositionRestoreOverride,
        initialPositionSeconds = initialPositionSeconds,
        flattenEditions = playbackRequiresYtdlp && !MpvConfigOverridePolicy.isOwnedByMpvConf("flatten-editions"),
        disableWebExtraction = radioMimeType != null,
        commit = { nativeLoad ->
          PlaybackActivityOwner.runIfOwner(playbackOwnerToken, -1L) {
            if (requestGeneration != mediaRequestGeneration) {
              -1L
            } else {
              if (playbackRequiresYtdlp) PlaybackSession.setPropertyString("ytdl-format", ytdlFormat.orEmpty())
              nativeLoad()
            }
          }
        },
        onGenerationReserved = { loadGeneration ->
          mpvAspectLoadRequestGeneration[loadGeneration] = requestGeneration
        },
      )
    if (generation < 0L) {
      ensureCurrentMediaRequest(requestGeneration)
      throw IllegalStateException("libmpv core is unavailable")
    }

    val request =
      PendingMediaLoadRecovery(
        item = playbackItem,
        generation = generation,
        attempt = attempt,
        requestGeneration = requestGeneration,
        legacyMediaIdentifier = legacyMediaIdentifier,
        ytdlFormat = ytdlFormat,
        streamVideoHint = streamVideoHint,
        positionRestoreOverride = positionRestoreOverride,
        autoResumeRequested = autoResumeRequested,
      )
    withContext(Dispatchers.Main) { armPlaybackLoadRecovery(request) }
  }

  private fun armPlaybackLoadRecovery(request: PendingMediaLoadRecovery) {
    if (!isCurrentMediaRequest(request.requestGeneration) ||
      !PlaybackSession.isCurrentGeneration(request.generation)
    ) {
      return
    }

    playbackLoadWatchdogJob?.cancel()
    pendingMediaLoadRecovery = request
    val phase = PlaybackSession.state.value.phase
    when (phase) {
      PlaybackPhase.READY,
      PlaybackPhase.BACKGROUND,
      -> {
        cancelPlaybackLoadRecovery()
        return
      }
      PlaybackPhase.ERROR -> {
        retryOrFinishPlaybackLoad(request, PlaybackSession.state.value.error)
        return
      }
      PlaybackPhase.LOADING -> Unit
      else -> {
        cancelPlaybackLoadRecovery()
        return
      }
    }

    playbackLoadWatchdogJob =
      lifecycleScope.launch {
        delay(playbackLoadTimeoutMs(request.item))
        val current = PlaybackSession.state.value
        if (pendingMediaLoadRecovery != request ||
          !isCurrentMediaRequest(request.requestGeneration) ||
          current.generation != request.generation ||
          current.phase in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND)
        ) {
          return@launch
        }
        if (current.phase !in setOf(PlaybackPhase.LOADING, PlaybackPhase.ERROR)) {
          cancelPlaybackLoadRecovery()
          return@launch
        }
        retryOrFinishPlaybackLoad(request, "Timed out while opening media")
      }
  }

  private fun retryOrFinishPlaybackLoad(
    request: PendingMediaLoadRecovery,
    error: String?,
  ) {
    if (pendingMediaLoadRecovery != request || !isCurrentMediaRequest(request.requestGeneration)) return

    playbackLoadWatchdogJob?.cancel()
    playbackLoadWatchdogJob = null
    pendingMediaLoadRecovery = null

    if (request.attempt >= MAX_PLAYBACK_LOAD_RETRIES || isFinishing || isDestroyed || player.isExiting) {
      finishPlaybackLoadFailure(request, error)
      return
    }

    Log.w(
      TAG,
      "Retrying failed media load generation ${request.generation}: ${error ?: "unknown native error"}",
    )
    isReady = false
    playWhenFileLoaded = true
    viewModel.onVideoLoadStarted()
    playbackLoadRetryJob?.cancel()
    playbackLoadRetryJob =
      lifecycleScope.launch(mediaLoadDispatcher) {
        try {
          delay(PLAYBACK_LOAD_RETRY_DELAY_MS)
          if (!isCurrentMediaRequest(request.requestGeneration) ||
            !PlaybackSession.isCurrentGeneration(request.generation)
          ) {
            return@launch
          }
          issuePlaybackLoad(
            item = request.item,
            attempt = request.attempt + 1,
            requestGeneration = request.requestGeneration,
            legacyMediaIdentifier = request.legacyMediaIdentifier,
            ytdlFormat = request.ytdlFormat,
            streamVideoHint = request.streamVideoHint,
            positionRestoreOverride = request.positionRestoreOverride,
            autoResumeRequested = request.autoResumeRequested,
          )
        } catch (cancellation: CancellationException) {
          throw cancellation
        } catch (retryError: Exception) {
          Log.e(TAG, "Playback load retry could not be issued", retryError)
          withContext(Dispatchers.Main) {
            finishPlaybackLoadFailure(request, retryError.message ?: error)
          }
        }
      }
  }

  private fun finishPlaybackLoadFailure(
    request: PendingMediaLoadRecovery,
    error: String?,
  ) {
    if (!isCurrentMediaRequest(request.requestGeneration)) return
    if (pendingStartMinimizedAudio) {
      pendingStartMinimizedAudio = false
      applyStartMinimizedWindowVisibility(false)
    }
    playbackLoadWatchdogJob?.cancel()
    playbackLoadWatchdogJob = null
    pendingMediaLoadRecovery = null
    playWhenFileLoaded = false
    isAdvancingAtEof = false
    isReady = false
    val message = error?.takeIf { it.isNotBlank() } ?: "Media did not become ready"
    PlaybackSession.reportLoadTimeout(request.generation, message)
    val keepScreenOnFlag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
    if (
      shouldClearKeepScreenOnAfterLoadFailure(
        keepScreenOnWhenPaused = playerPreferences.keepScreenOnWhenPaused.get(),
      ) &&
        (window.attributes.flags and keepScreenOnFlag) != 0
    ) {
      window.clearFlags(keepScreenOnFlag)
    }
    viewModel.onVideoLoadCompleted()
    viewModel.showToast(getString(R.string.toast_playback_load_failed))
    Log.e(TAG, "Media load failed after recovery: $message")
  }

  private fun cancelPlaybackLoadRecovery() {
    playbackLoadWatchdogJob?.cancel()
    playbackLoadWatchdogJob = null
    playbackLoadRetryJob?.cancel()
    playbackLoadRetryJob = null
    pendingMediaLoadRecovery = null
  }

  private fun playbackLoadTimeoutMs(item: PlaybackItem): Long {
    val sourceSchemes =
      sequenceOf(item.originalUri, item.playableUri)
        .mapNotNull { value -> runCatching { Uri.parse(value).scheme?.lowercase() }.getOrNull() }
        .toSet()
    val isRemote =
      item.networkSource != null ||
        sourceSchemes.any { scheme -> scheme in setOf("http", "https", "rtsp", "rtmp", "magnet", "torrent") }
    return if (isRemote) NETWORK_PLAYBACK_LOAD_TIMEOUT_MS else LOCAL_PLAYBACK_LOAD_TIMEOUT_MS
  }

  private fun redirectUnselectedTorrentToPicker(
    sourceIntent: Intent,
    finishCurrent: Boolean,
  ): Boolean {
    if (
      sourceIntent.getIntExtra(MediaUtils.EXTRA_TORRENT_FILE_INDEX, -1) >= 0 ||
      !sourceIntent.getStringExtra(MediaUtils.EXTRA_TORRENT_PREPARATION_ID).isNullOrBlank()
    ) {
      return false
    }
    val source = extractUriFromIntent(sourceIntent)?.toString()?.trim().orEmpty()
    if (!isTorrentSource(source, sourceIntent.type)) return false

    val pickerIntent =
      Intent(sourceIntent).apply {
        setClass(this@PlayerActivity, TorrentSelectionActivity::class.java)
        putExtra(MediaUtils.EXTRA_TORRENT_SOURCE, source)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
    torrentPickerHandoff = finishCurrent
    startActivity(pickerIntent)
    if (finishCurrent) finish()
    return true
  }

  // ==================== Picture-in-Picture Management ====================

  /**
   * Called when Picture-in-Picture mode changes.
   * Updates UI visibility and window configuration.
   *
   * @param isInPictureInPictureMode true if entering PiP, false if exiting
   * @param newConfig The new configuration
   */
  override fun onPictureInPictureModeChanged(
    isInPictureInPictureMode: Boolean,
    newConfig: Configuration,
  ) {
    super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)

    isAmbientPipMode = isInPictureInPictureMode
    if (isInPictureInPictureMode) setVideoAmbientPresentationActive(false)
    pipHelper.onPictureInPictureModeChanged(isInPictureInPictureMode)
    if (isInPictureInPictureMode) {
      pendingPipExitResolution = false
      wasInPipMode = true
      handledPipDismissal = false
      ensurePipPlaybackNotification()
    } else if (wasInPipMode) {
      // Android reports the same PiP exit callback for expansion and close. Resolve it after
      // lifecycle delivery confirms whether the Activity resumed or the PiP task was dismissed.
      schedulePipExitResolution()
    }

    if (isInPictureInPictureMode) {
      binding.controls.animate().cancel()
      binding.controls.alpha = 0f
      runCatching {
        enterPipUIMode()
      }.onFailure { error ->
        Log.e(TAG, "Error entering PiP UI mode", error)
      }
      viewModel.restartAmbientIfActive()
    }
  }

  /**
   * Configures window for Picture-in-Picture mode.
   * Shows system UI and navigation bars.
   */
  private fun enterPipUIMode() {
    cancelSystemBarsAutoHide()
    window.clearFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
    WindowCompat.setDecorFitsSystemWindows(window, true)
    try {
      windowInsetsController.apply {
        show(WindowInsetsCompat.Type.systemBars())
        show(WindowInsetsCompat.Type.navigationBars())
      }
    } catch (e: Exception) {
      Log.e(TAG, "Failed to show system bars for PiP mode", e)
    }
  }

  /**
   * Restores window configuration when exiting Picture-in-Picture mode.
   * Hides system UI for immersive playback.
   */
  private fun exitPipUIMode() {
    setupWindowFlags()
    setupSystemUI()
  }

  /**
   * Enters Picture-in-Picture mode and hides all overlay controls.
   */
  fun enterPipModeHidingOverlay() {
    if (viewModel.isAudioOnly.value || isCurrentMediaKnownAudio()) return
    runCatching {
      enterPipUIMode()
    }.onFailure { e ->
      Log.e(TAG, "Error entering PiP mode with hidden overlay", e)
    }

    if (!enterPipModeSmoothly()) exitPipUIMode()
  }

  private fun enterPipModeSmoothly(): Boolean {
    val nativeReady = isNativeEngineActive()
    if (viewModel.isAudioOnly.value || isCurrentMediaKnownAudio() || (!isReady && !nativeReady) || isFinishing || isDestroyed) {
      return false
    }
    binding.root.animate().cancel()
    binding.controls.animate().cancel()
    binding.root.scaleX = 1f
    binding.root.scaleY = 1f
    binding.root.translationX = 0f
    binding.controls.alpha = 0f
    pipHelper.prepareForEntry()
    pipHelper.updatePictureInPictureParams()
    val entered = pipHelper.enterPipMode()
    if (!entered && !isInPictureInPictureMode) binding.controls.alpha = 1f
    return entered
  }

  /**
   * PiP normally remains in STARTED state, so onStop cannot be relied on to create the media
   * notification. Start or reuse the playback service after PiP is confirmed, regardless of the
   * video-background preference. Explicit notification-style and Android permission choices are
   * still respected by [startBackgroundPlayback].
   */
  private fun ensurePipPlaybackNotification() {
    if (isUserFinishing || isFinishing || isDestroyed || (!isReady && !isNativeEngineActive())) return
    // MediaPlaybackService is MPV-backed; native Media3 must remain owned by this Activity while
    // in PiP or the service starts a second decoder and leaves the native surface stale on exit.
    if (isNativeEngineActive()) return

    if (isBackgroundPlaybackSessionActive && MediaPlaybackService.isForegroundActive()) {
      syncBackgroundPlaybackService(updateThumbnail = true)
      return
    }

    // A stale ownership flag must not suppress the notification after Android recreated or
    // stopped the service independently of the Activity.
    isBackgroundPlaybackSessionActive = false

    if (startBackgroundPlayback(allowUserPrompt = false) == BackgroundPlaybackStartResult.Started) {
      isBackgroundPlaybackSessionActive = true
      startedBackgroundForPip = true
      // An existing bound service is synchronized immediately; a newly bound service performs
      // the same sync from onServiceConnected.
      syncBackgroundPlaybackService(updateThumbnail = true)
    }
  }

  // ==================== Orientation Management ====================

  /**
   * Sets the screen orientation based on user preferences.
   *
   * IMPORTANT: Preferences are the single source of truth for orientation.
   * This method applies the preference value when videos load.
   * The rotation button temporarily overrides this without changing preferences.
   *
   * For "Video" orientation mode, this will wait for video-params/aspect to update
   * to the correct orientation, starting with landscape as fallback.
   */
  private fun setOrientation() {
    if (manualOrientationOverride) return
    if (isCurrentMediaKnownAudio() || viewModel.isAudioOnly.value) {
      val audioOrient =
        when (audioPreferences.audioOrientation.get()) {
          AudioPlayerOrientation.Auto -> ActivityInfo.SCREEN_ORIENTATION_USER
          AudioPlayerOrientation.Portrait -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
          AudioPlayerOrientation.Landscape -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
      requestedOrientation = audioOrient
      return
    }
    val orientationPref = playerPreferences.orientation.get()

    requestedOrientation =
      when (orientationPref) {
        PlayerOrientation.Free -> ActivityInfo.SCREEN_ORIENTATION_SENSOR
        PlayerOrientation.Video -> {
          // For video orientation, check if aspect is available
          val aspect = runCatching { player.getVideoOutAspect() }.getOrNull()
          Log.d(TAG, "setOrientation - Video mode: aspect=$aspect")
          if (aspect == null || aspect <= 0.0) {
            // Aspect not available yet - wait for video-params/aspect update
            Log.d(TAG, "setOrientation - Aspect not available, defaulting to landscape")
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
          } else {
            // Aspect available - set correct orientation now
            val orientation =
              if (aspect > 1.0) {
                Log.d(TAG, "setOrientation - Aspect $aspect > 1.0, setting landscape")
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
              } else {
                Log.d(TAG, "setOrientation - Aspect $aspect <= 1.0, setting portrait")
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
              }
            orientation
          }
        }
        PlayerOrientation.Portrait -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        PlayerOrientation.ReversePortrait -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
        PlayerOrientation.SensorPortrait -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        PlayerOrientation.Landscape -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        PlayerOrientation.ReverseLandscape -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
        PlayerOrientation.SensorLandscape -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
      }
  }

  internal fun hasManualOrientationOverride(): Boolean = manualOrientationOverride

  private fun applyInitialVideoOrientation(sourceIntent: Intent) {
    if (playerPreferences.orientation.get() != PlayerOrientation.Video || isKnownAudioLaunch(sourceIntent)) {
      clearStartupControlsOrientationGate()
      return
    }

    val width = sourceIntent.getIntExtra(EXTRA_VIDEO_WIDTH, 0)
    val height = sourceIntent.getIntExtra(EXTRA_VIDEO_HEIGHT, 0)
    val targetLandscape = width <= 0 || height <= 0 || width > height
    gateControlsUntilInitialOrientationSettles(targetLandscape)
    if (width <= 0 || height <= 0) {
      // Network/Jellyfin/WebDAV launches often do not carry dimensions in the intent. Start the
      // video player in landscape, then the loaded source aspect corrects portrait videos.
      requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
      return
    }

    val initialOrientation =
      if (width > height) {
        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
      } else {
        ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
      }

    if (requestedOrientation != initialOrientation) requestedOrientation = initialOrientation
  }

  private fun gateControlsUntilInitialOrientationSettles(targetLandscape: Boolean) {
    val root = binding.root
    val controls = binding.controls
    startupControlsOrientationListener?.let(root::removeOnLayoutChangeListener)
    startupControlsOrientationFallback?.let(root::removeCallbacks)
    startupControlsOrientationListener = null
    startupControlsOrientationFallback = null
    startupControlsTargetLandscape = targetLandscape
    controls.visibility = View.GONE
    val listener =
      View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        revealStartupControlsWhenReady(targetLandscape)
      }
    startupControlsOrientationListener = listener
    root.addOnLayoutChangeListener(listener)
    val fallback = Runnable { revealStartupControlsAfterOrientationTimeout(targetLandscape) }
    startupControlsOrientationFallback = fallback
    root.postDelayed(fallback, 1_500L)
    root.post { revealStartupControlsWhenReady(targetLandscape) }
  }

  private fun revealStartupControlsAfterOrientationTimeout(targetLandscape: Boolean) {
    if (startupControlsTargetLandscape != targetLandscape) return
    binding.controls.postOnAnimation {
      if (isDestroyed || startupControlsTargetLandscape != targetLandscape) return@postOnAnimation
      clearStartupControlsOrientationGate()
    }
  }

  private fun revealStartupControlsWhenReady(targetLandscape: Boolean) {
    if (startupControlsTargetLandscape != targetLandscape) return
    val root = binding.root
    val layoutMatches = root.width > 0 && root.height > 0 &&
      (root.width > root.height) == targetLandscape
    if (!hasStartupControlsOrientationSettled(targetLandscape) && !layoutMatches) return

    // PlayerControls selects different button sets from LocalConfiguration. Give Compose one frame
    // to process the matching configuration before showing the overlay.
    binding.controls.postOnAnimation {
      if (isDestroyed || startupControlsTargetLandscape != targetLandscape ||
        !hasStartupControlsOrientationSettled(targetLandscape) &&
          !(binding.root.width > 0 && binding.root.height > 0 &&
            (binding.root.width > binding.root.height) == targetLandscape)
      ) return@postOnAnimation
      startupControlsOrientationListener?.let(binding.root::removeOnLayoutChangeListener)
      startupControlsOrientationFallback?.let(binding.root::removeCallbacks)
      startupControlsOrientationListener = null
      startupControlsOrientationFallback = null
      startupControlsTargetLandscape = null
      binding.controls.visibility = View.VISIBLE
    }
  }

  private fun hasStartupControlsOrientationSettled(targetLandscape: Boolean): Boolean {
    val root = binding.root
    val expectedOrientation =
      if (targetLandscape) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
    return root.width > 0 && root.height > 0 &&
      (root.width > root.height) == targetLandscape &&
      resources.configuration.orientation == expectedOrientation
  }

  private fun clearStartupControlsOrientationGate() {
    startupControlsOrientationListener?.let(binding.root::removeOnLayoutChangeListener)
    startupControlsOrientationFallback?.let(binding.root::removeCallbacks)
    startupControlsOrientationListener = null
    startupControlsOrientationFallback = null
    startupControlsTargetLandscape = null
    if (binding.controls.visibility == View.GONE) binding.controls.visibility = View.VISIBLE
  }

  /** External players often provide a bare CDN URL, so preserve stream metadata separately. */
  private fun intentVideoDimension(sourceIntent: Intent, axis: String): Int? {
    val keys = if (axis == "width") arrayOf(EXTRA_VIDEO_WIDTH, "videoWidth", "width")
    else arrayOf(EXTRA_VIDEO_HEIGHT, "videoHeight", "height")
    return keys.firstNotNullOfOrNull { key ->
      sourceIntent.getIntExtra(key, 0).takeIf { it > 0 }
        ?: sourceIntent.getStringExtra(key)?.toIntOrNull()?.takeIf { it > 0 }
    }
  }

  private fun intentHdrMetadata(sourceIntent: Intent): Boolean? {
    val booleanKeys = arrayOf("is_hdr", "hdr", "video_hdr", "hdr_video", "dolby_vision")
    if (booleanKeys.any { sourceIntent.getBooleanExtra(it, false) }) return true
    val stringKeys = arrayOf("hdr_type", "color_transfer", "transfer", "video_color_transfer")
    if (stringKeys.any { key ->
        sourceIntent.getStringExtra(key)?.let { value ->
          value.isNotBlank() && !value.equals("sdr", ignoreCase = true) && !value.equals("false", ignoreCase = true)
        } == true
      }) return true
    return null
  }

  private fun isKnownAudioLaunch(sourceIntent: Intent): Boolean =
    sourceIntent.getBooleanExtra("is_audio", false) ||
      sourceIntent.type?.startsWith("audio/") == true ||
      sequenceOf(sourceIntent.dataString, sourceIntent.getStringExtra("local_media_path"))
        .filterNotNull()
        .any { source -> source.fileExtension() in FileTypeUtils.AUDIO_EXTENSIONS }

  private fun applyPlaybackBrightnessPolicy(
    isAudio: Boolean = viewModel.isAudioOnly.value || isCurrentMediaKnownAudio(),
  ) {
    if (isAudio || !playerPreferences.rememberBrightness.get()) {
      // Audio playback must never hold a per-window video brightness override. Resetting to
      // BRIGHTNESS_OVERRIDE_NONE also restores the system brightness slider immediately.
      viewModel.resetBrightnessToSystem()
      return
    }

    val brightness = playerPreferences.defaultBrightness.get()
    if (brightness == BRIGHTNESS_NOT_SET) {
      viewModel.resetBrightnessToSystem()
    } else {
      viewModel.changeBrightnessTo(brightness)
    }
  }

  // ==================== Key Event Handling ====================

  private fun shouldUseSystemVolumeUiForCurrentMedia(): Boolean =
    PlayerVolumeKeyPolicy.shouldUseSystemVolumeUi(
      isAudioOnly = viewModel.isAudioOnly.value,
      isKnownAudio = isCurrentMediaKnownAudio(),
      isAudioLaunch = isKnownAudioLaunch(intent),
    )

  /**
   * Handles hardware key down events for player control.
   * Supports D-pad navigation, media keys, and volume controls.
   *
   * @param keyCode The key code
   * @param event The key event
   * @return true if event was handled, false otherwise
   */
  @Suppress("ReturnCount", "CyclomaticComplexMethod", "LongMethod")
  override fun onKeyDown(
    keyCode: Int,
    event: KeyEvent?,
  ): Boolean {
    if (
      !PlayerKeyInputPolicy.canHandleKeyEvent(
        hostAttached = viewModelHostAttached,
        initializationComplete = playerInitializationComplete,
        isFinishing = isFinishing,
        isDestroyed = isDestroyed,
      )
    ) {
      return super.onKeyDown(keyCode, event)
    }
    val isTrackSheetOpen =
      viewModel.sheetShown.value == Sheets.SubtitleTracks ||
        viewModel.sheetShown.value == Sheets.AudioTracks
    val isNoSheetOpen = viewModel.sheetShown.value == Sheets.None

    // If any modifier keys are pressed, delegate to MPVView for proper modifier handling
    val modifierEvent =
      event?.takeIf {
        it.isShiftPressed || it.isCtrlPressed || it.isAltPressed || it.isMetaPressed
      }
    val hasModifiers = modifierEvent != null
    if (
      PlayerKeyInputPolicy.shouldIgnoreRepeatedKey(
        keyCode = keyCode,
        repeatCount = event?.repeatCount ?: 0,
        hasModifiers = hasModifiers,
      )
    ) {
      return true
    }

    when (keyCode) {
      KeyEvent.KEYCODE_DPAD_UP -> {
        if (hasModifiers) {
          player.onKey(modifierEvent)
          return true
        }
        return super.onKeyDown(keyCode, event)
      }

      KeyEvent.KEYCODE_DPAD_DOWN,
      KeyEvent.KEYCODE_DPAD_RIGHT,
      KeyEvent.KEYCODE_DPAD_LEFT,
      -> {
        // If modifiers are pressed, delegate to MPVView for proper handling (e.g. sub-step)
        if (hasModifiers) {
          player.onKey(modifierEvent)
          return true
        }

        if (isTrackSheetOpen) {
          return super.onKeyDown(keyCode, event)
        }

        if (isNoSheetOpen) {
          when (keyCode) {
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
              viewModel.handleRightDoubleTap()
              return true
            }

            KeyEvent.KEYCODE_DPAD_LEFT -> {
              viewModel.handleLeftDoubleTap()
              return true
            }
          }
        }
        return super.onKeyDown(keyCode, event)
      }

      KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
        if (hasModifiers) {
          player.onKey(modifierEvent)
          return true
        }
        if (isTrackSheetOpen) {
          return super.onKeyDown(keyCode, event)
        }
        return super.onKeyDown(keyCode, event)
      }

      KeyEvent.KEYCODE_SPACE -> {
        if (hasModifiers) {
          player.onKey(modifierEvent)
          return true
        }
        viewModel.pauseUnpause()
        return true
      }

      KeyEvent.KEYCODE_VOLUME_UP -> {
        if (shouldUseSystemVolumeUiForCurrentMedia()) {
          viewModel.changeVolumeBy(1, showUi = true)
          return true
        }
        viewModel.changeVolumeBy(1)
        viewModel.displayVolumeSlider()
        return true
      }

      KeyEvent.KEYCODE_VOLUME_DOWN -> {
        if (shouldUseSystemVolumeUiForCurrentMedia()) {
          viewModel.changeVolumeBy(-1, showUi = true)
          return true
        }
        viewModel.changeVolumeBy(-1)
        viewModel.displayVolumeSlider()
        return true
      }

      KeyEvent.KEYCODE_MEDIA_STOP -> {
        finishAndRemoveTask()
        return true
      }

      KeyEvent.KEYCODE_MEDIA_REWIND -> {
        viewModel.handleLeftDoubleTap()
        return true
      }

      KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
        viewModel.handleRightDoubleTap()
        return true
      }

      KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
        viewModel.handleMediaPrevious()
        return true
      }

      KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
      KeyEvent.KEYCODE_HEADSETHOOK,
      -> {
        viewModel.handleMediaPlayPause()
        return true
      }

      KeyEvent.KEYCODE_MEDIA_NEXT -> {
        viewModel.handleMediaNext()
        return true
      }

      KeyEvent.KEYCODE_MEDIA_PLAY -> {
        viewModel.unpause()
        return true
      }

      KeyEvent.KEYCODE_MEDIA_PAUSE -> {
        viewModel.pause()
        return true
      }

      else -> {
        event?.let { player.onKey(it) }
        return super.onKeyDown(keyCode, event)
      }
    }
  }

  /**
   * Handles hardware key up events for player control.
   *
   * @param keyCode The key code
   * @param event The key event
   * @return true if event was handled, false otherwise
   */
  override fun onKeyUp(
    keyCode: Int,
    event: KeyEvent?,
  ): Boolean {
    if (
      !PlayerKeyInputPolicy.canHandleKeyEvent(
        hostAttached = viewModelHostAttached,
        initializationComplete = playerInitializationComplete,
        isFinishing = isFinishing,
        isDestroyed = isDestroyed,
      )
    ) {
      return super.onKeyUp(keyCode, event)
    }
    event?.let {
      if (player.onKey(it)) return true
    }
    return super.onKeyUp(keyCode, event)
  }

  // ==================== System UI Management ====================

  /**
   * Restores system UI to normal state (shows status and navigation bars).
   * Called when finishing the activity to return to normal Android UI.
   */

  // ==================== MediaSession ====================

  /**
   * Initializes MediaSession for integration with system media controls.
   * Supports Android Auto, Wear OS, Bluetooth controls, and notification controls.
   */
  private fun setupMediaSession() {
    runCatching {
      mediaSession =
        MediaSession(this, TAG).apply {
          setCallback(
            object : MediaSession.Callback() {
              override fun onPlay() {
                runIfActivePlaybackOwner {
                  viewModel.unpause()
                  updateMediaSessionPlaybackState(isPlaying = true)
                }
              }

              override fun onPause() {
                runIfActivePlaybackOwner {
                  viewModel.pause()
                  updateMediaSessionPlaybackState(isPlaying = false)
                }
              }

              override fun onSeekTo(pos: Long) {
                runIfActivePlaybackOwner {
                  viewModel.seekTo((pos / 1000).toInt())
                  updateMediaSessionPlaybackState(isPlaying = viewModel.paused == false)
                }
              }

              override fun onSkipToNext() {
                if (ownsPlaybackSession()) playNextQueueItem()
              }

              override fun onSkipToPrevious() {
                if (ownsPlaybackSession()) playPreviousQueueItem()
              }

              override fun onStop() {
                runIfActivePlaybackOwner {
                  mediaRequestGeneration++
                  mediaLoadJob?.cancel()
                  mediaLoadJob = null
                  cancelPlaybackLoadRecovery()
                  invalidateDeferredInitialMediaLoad()
                  if (fileName.isNotBlank()) saveVideoPlaybackState(fileName, immediate = true)
                  if (isNativeEngineActive()) {
                    nativeEngineOrNull()?.stop()
                  }
                  torrentStreamingEngine.stopStream()
                  PlaybackSession.stop(clearQueue = false)
                  mediaSession.setPlaybackState(
                    PlaybackState.Builder().setState(PlaybackState.STATE_STOPPED, 0L, 0f).build(),
                  )
                }
              }
            },
          )
          isActive = shouldPublishActivityMediaSession() && !MediaPlaybackService.isNotificationOwnerReady()
        }
      playbackStateBuilder = PlaybackState.Builder()
      mediaSessionInitialized = true
      updateMediaSessionPlaybackState(isPlaying = PlaybackSession.getPropertyBoolean("pause") == false)
      lifecycleScope.launch {
        advancedPreferences.notificationStyle.changes().drop(1).collect {
          setActivityMediaSessionActive(!MediaPlaybackService.isNotificationOwnerReady())
        }
      }
    }.onFailure { e ->
      Log.e(TAG, "Failed to initialize MediaSession", e)
      mediaSessionInitialized = false
    }
  }

  /**
   * Updates MediaSession playback state (playing/paused).
   *
   * @param isPlaying true if currently playing, false if paused
   */
  private fun updateMediaSessionPlaybackState(isPlaying: Boolean) {
    if (!mediaSessionInitialized) return
    if (Looper.myLooper() != Looper.getMainLooper()) {
      runOnUiThread { updateMediaSessionPlaybackState(isPlaying) }
      return
    }
    runCatching {
      val nativeControlState = if (isNativeEngineActive()) buildNativeMediaControlState() else null
      val resolvedPlaying = nativeControlState?.isPlaying ?: isPlaying
      val phase = PlaybackSession.state.value.phase
      val state =
        if (nativeControlState != null) {
          when {
            nativeControlState.isBuffering && !nativeControlState.isPlaying -> PlaybackState.STATE_BUFFERING
            nativeControlState.isPlaying -> PlaybackState.STATE_PLAYING
            nativeControlState.isEnded || nativeControlState.isReady -> PlaybackState.STATE_PAUSED
            else -> PlaybackState.STATE_BUFFERING
          }
        } else {
          when (phase) {
            PlaybackPhase.LOADING, PlaybackPhase.INITIALIZING -> PlaybackState.STATE_BUFFERING
            PlaybackPhase.IDLE, PlaybackPhase.STOPPING -> PlaybackState.STATE_STOPPED
            PlaybackPhase.ERROR -> PlaybackState.STATE_ERROR
            PlaybackPhase.UNINITIALIZED -> PlaybackState.STATE_NONE
            PlaybackPhase.READY, PlaybackPhase.BACKGROUND ->
              if (resolvedPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
          }
        }
      val positionMs = nativeControlState?.positionMs ?: ((viewModel.pos ?: 0) * 1000L)
      var actions = 0L
      if (state != PlaybackState.STATE_STOPPED && state != PlaybackState.STATE_NONE && state != PlaybackState.STATE_ERROR) {
        actions = PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or PlaybackState.ACTION_SEEK_TO
        actions = actions or if (isPlaying) PlaybackState.ACTION_PAUSE else PlaybackState.ACTION_PLAY
        if (PlaybackSession.hasPrevious()) actions = actions or PlaybackState.ACTION_SKIP_TO_PREVIOUS
        if (PlaybackSession.hasNext()) actions = actions or PlaybackState.ACTION_SKIP_TO_NEXT
      }
      mediaSession.setPlaybackState(
        playbackStateBuilder
          .setActions(actions)
          .setState(state, positionMs, if (state == PlaybackState.STATE_PLAYING) 1.0f else 0f)
          .build(),
      )
    }.onFailure { e -> Log.e(TAG, "Error updating playback state", e) }
  }

  /**
   * Updates MediaSession metadata (title, duration, etc.).
   *
   * @param title The media title
   * @param durationMs The media duration in milliseconds
   */
  private fun updateMediaSessionMetadata(
    title: String,
    durationMs: Long,
  ) {
    if (!mediaSessionInitialized) return
    if (Looper.myLooper() != Looper.getMainLooper()) {
      runOnUiThread { updateMediaSessionMetadata(title, durationMs) }
      return
    }
    runCatching {
      val metadata =
        MediaMetadata
          .Builder()
          .putString(MediaMetadata.METADATA_KEY_TITLE, title)
          .putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs)
          .build()
      mediaSession.setMetadata(metadata)
      mediaSession.setSessionActivity(buildActivityMediaSessionContentIntent())
    }.onFailure { e -> Log.e(TAG, "Error updating metadata", e) }
  }

  private fun buildActivityMediaSessionContentIntent(): PendingIntent {
    val currentItem = PlaybackSession.queue.value.currentItem
    val isAudio = isCurrentPlaybackAudio()
    val targetUri = currentItem?.originalUri?.takeIf { it.isNotBlank() } ?: currentDurableMediaUri()
    val targetTitle = currentItem?.title?.takeIf { it.isNotBlank() } ?: fileName
    val targetIdentifier = currentItem?.stableId?.takeIf { it.isNotBlank() } ?: mediaIdentifier
    val contentIntent =
      Intent(this, PlayerActivity::class.java).apply {
        action = MediaPlaybackService.ACTION_OPEN_PLAYER
        type = currentItem?.mimeType ?: "audio/*".takeIf { isAudio }
        targetUri?.let { putExtra("uri", it) }
        putExtra("title", targetTitle)
        putExtra("media_identifier", targetIdentifier)
        putExtra("launch_source", "media_session")
        putExtra("internal_launch", true)
        putExtra("is_audio", isAudio)
        putExtra("media_library_audio", isAudio)
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
      }
    return PendingIntent.getActivity(
      this,
      if (isAudio) AUDIO_SESSION_INTENT_REQUEST_CODE else VIDEO_SESSION_INTENT_REQUEST_CODE,
      contentIntent,
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
  }

  private fun shouldPublishActivityMediaSession(): Boolean =
    advancedPreferences.notificationStyle
      .get()
      .takeIf { it.isSupportedOn(Build.VERSION.SDK_INT) }
      ?.let { it == NotificationStyle.Media }
      ?: true

  /**
   * Releases MediaSession resources.
   * Called during activity cleanup.
   */
  private fun releaseMediaSession() {
    if (!mediaSessionInitialized) return
    runCatching {
      mediaSession.isActive = false
      mediaSession.release()
    }.onFailure { e -> Log.e(TAG, "Error releasing MediaSession", e) }
    mediaSessionInitialized = false
  }

  private fun setActivityMediaSessionActive(active: Boolean) {
    val resolvedActive = active && shouldPublishActivityMediaSession()
    if (!mediaSessionInitialized || mediaSession.isActive == resolvedActive) return
    runCatching {
      mediaSession.isActive = resolvedActive
      if (resolvedActive) {
        updateMediaSessionPlaybackState(isPlaying = PlaybackSession.getPropertyBoolean("pause") == false)
      }
    }.onFailure { error -> Log.e(TAG, "Error changing Activity MediaSession ownership", error) }
  }

  // ==================== Background Playback Service ====================

  /**
   * Service connection for binding to background playback service.
   */
  private val serviceConnection: ServiceConnection =
    object : ServiceConnection {
      override fun onServiceConnected(
        name: ComponentName?,
        service: IBinder?,
      ) {
        val binder = service as? MediaPlaybackService.MediaPlaybackBinder ?: return
        if (!ownsPlaybackSession()) {
          serviceBound = true
          runCatching { unbindService(serviceConnection) }
          serviceBound = false
          return
        }
        mediaPlaybackService = binder.getService()
        serviceBound = true
        Log.d(TAG, "Service connected")
        syncBackgroundPlaybackService(updateThumbnail = true)
        awaitServiceMediaSessionOwnership()
      }

      override fun onServiceDisconnected(name: ComponentName?) {
        Log.d(TAG, "Service disconnected")
        backgroundHandoffJob?.cancel()
        mediaPlaybackService = null
        serviceBound = false
        if (ownsPlaybackSession() && !isFinishing && !isDestroyed) setActivityMediaSessionActive(true)
      }
    }

  /**
   * Starts the background playback service and binds to it.
   *
   * This should only be called if a video is loaded and playback is initialized.
   * Responsible for starting and binding to the MediaPlaybackService, which
   * handles background playback.
   */
  private fun startBackgroundPlayback(allowUserPrompt: Boolean = true): BackgroundPlaybackStartResult {
    pendingBackgroundPlaybackStart = true

    if (!shouldShowPlaybackNotification()) {
      pendingBackgroundPlaybackStart = false
      Log.d(TAG, "Playback notification disabled, skipping background playback service")
      if (allowUserPrompt) {
        Toast
          .makeText(
            this,
            getString(R.string.notification_disabled_in_advanced_settings),
            Toast.LENGTH_LONG,
          ).show()
      }
      return BackgroundPlaybackStartResult.Blocked
    }

    when (ensureNotificationAccessForPlayback(allowUserPrompt)) {
      BackgroundPlaybackStartResult.Started -> Unit
      BackgroundPlaybackStartResult.PendingPermission -> return BackgroundPlaybackStartResult.PendingPermission
      BackgroundPlaybackStartResult.Blocked -> {
        pendingBackgroundPlaybackStart = false
        return BackgroundPlaybackStartResult.Blocked
      }
    }

    pendingBackgroundPlaybackStart = false
    return if (startBackgroundPlaybackInternal(bindToActivity = true)) {
      // Set this before returning: finish()/onDestroy() can run immediately after the handoff and
      // must not interpret the still-running service as an ordinary player close.
      isBackgroundPlaybackSessionActive = true
      BackgroundPlaybackStartResult.Started
    } else {
      BackgroundPlaybackStartResult.Blocked
    }
  }

  private fun currentBackgroundPlaybackTitle(): String {
    val currentItem = PlaybackSession.queue.value.currentItem
    return currentItem?.title?.takeIf(String::isNotBlank)
      ?: fileName.takeIf(String::isNotBlank)
      ?: currentItem?.playableUri?.let { Uri.parse(it).lastPathSegment }.orEmpty()
  }

  private fun hasReadyBackgroundPlaybackSession(): Boolean {
    val phase = PlaybackSession.state.value.phase
    val mpvSessionReady = !isNativeEngineActive() &&
      (phase == PlaybackPhase.READY || phase == PlaybackPhase.BACKGROUND)
    return isReady || mpvSessionReady || nativeEngineOrNull()?.snapshot?.value?.isReady == true
  }

  private fun startBackgroundPlaybackInternal(bindToActivity: Boolean): Boolean {
    // A reopened Activity reuses the live MPV core; its own isReady can lag behind the session
    // that is already playing. Minimizing in that window used to stop the song entirely.
    val mediaTitle = currentBackgroundPlaybackTitle()
    if (mediaTitle.isBlank() || !hasReadyBackgroundPlaybackSession()) {
      Log.w(TAG, "Cannot start background playback: video not ready")
      return false
    }
    if (fileName.isBlank()) fileName = mediaTitle

    if (isNativeEngineActive()) {
      // Keep Native Media3 decoding active in the background and bridge full Android MediaSession
      // & notification-shade controls directly to NativeMedia3Engine via MediaPlaybackService.
      saveVideoPlaybackState(fileName, immediate = true)
      MediaPlaybackService.setNativeRendererOwnership(true)
      MediaPlaybackService.registerNativeController(nativeMediaControlController)
      MediaPlaybackService.publishNativePlaybackUpdate(buildNativeMediaControlState())
    }

    // Prevent starting service multiple times
    if (bindToActivity && serviceBound && mediaPlaybackService?.isForegroundReady() == true) {
      setActivityMediaSessionActive(false)
      isBackgroundPlaybackSessionActive = true
      Log.d(TAG, "Service already bound, skipping start")
      return true
    }

    Log.d(TAG, "Starting background playback for: $mediaTitle")

    // Ensure notification channel exists
    MediaPlaybackService.createNotificationChannel(this)

    // Get media info before starting service
    val artist = runCatching { PlaybackSession.getPropertyString("metadata/artist") }.getOrNull() ?: ""

    // Pass media info via intent extras
    val intent =
      Intent(this, MediaPlaybackService::class.java).apply {
        putExtra("media_title", FileTypeUtils.stripExtension(mediaTitle))
        putExtra("media_artist", artist)
        putExtra("media_uri", currentDurableMediaUri())
        putExtra("media_identifier", currentNotificationMediaIdentifier())
        putExtra("audio_background_playback", isCurrentPlaybackAudio())
        putExtra(MediaPlaybackService.EXTRA_PLAYER_ACTIVITY_HANDOFF, bindToActivity)
      }

    try {
      startForegroundService(intent)
      if (bindToActivity && !serviceBound) {
        if (!bindService(intent, serviceConnection, BIND_AUTO_CREATE)) {
          stopService(intent)
          setActivityMediaSessionActive(true)
          Log.e(TAG, "Playback service rejected the bind request")
          return false
        }
        Log.d(TAG, "Service start and bind initiated")
      } else {
        Log.d(TAG, "Service start initiated")
      }
      if (serviceBound) awaitServiceMediaSessionOwnership()
      return true
    } catch (e: Exception) {
      setActivityMediaSessionActive(true)
      Log.e(TAG, "Error starting/binding service", e)
      return false
    }
  }

  private fun ensureNotificationAccessForPlayback(allowUserPrompt: Boolean): BackgroundPlaybackStartResult {
    if (!shouldShowPlaybackNotification()) {
      if (allowUserPrompt) {
        Toast
          .makeText(
            this,
            getString(R.string.notification_disabled_in_advanced_settings),
            Toast.LENGTH_LONG,
          ).show()
      }
      return BackgroundPlaybackStartResult.Blocked
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
      ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
      PackageManager.PERMISSION_GRANTED
    ) {
      if (!allowUserPrompt) return BackgroundPlaybackStartResult.Blocked
      Toast
        .makeText(
          this,
          getString(R.string.notification_permission_denied),
          Toast.LENGTH_LONG,
        ).show()
      return BackgroundPlaybackStartResult.Blocked
    }

    if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) {
      if (!allowUserPrompt) return BackgroundPlaybackStartResult.Blocked
      Toast
        .makeText(
          this,
          getString(R.string.notification_permission_disabled),
          Toast.LENGTH_LONG,
        ).show()
      openNotificationSettings()
      return BackgroundPlaybackStartResult.Blocked
    }

    return BackgroundPlaybackStartResult.Started
  }

  private fun openNotificationSettings() {
    val intent =
      Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
      }
    runCatching { startActivity(intent) }
      .onFailure { Log.e(TAG, "Failed to open notification settings", it) }
  }

  /**
   * Stops the background playback service and unbinds from it.
   *
   * Called when the activity is destroyed to remove the notification.
   */
  private fun endBackgroundPlayback(handoffToActivity: Boolean = true) {
    Log.d(TAG, "Ending background playback service")
    backgroundHandoffJob?.cancel()
    backgroundHandoffJob = null
    isBackgroundPlaybackSessionActive = false
    pendingBackgroundTransition = false
    pendingBackNavigationBackgroundTransition = false
    miniPlayerHandoffRequested = false

    if (handoffToActivity) {
      // The foreground Activity already owns playback, so service teardown must not stop it.
      MediaPlaybackService.prepareForActivityHandoff()
    }

    if (serviceBound) {
      try {
        unbindService(serviceConnection)
        Log.d(TAG, "Service unbound successfully")
      } catch (e: Exception) {
        Log.e(TAG, "Error unbinding service", e)
      }
      serviceBound = false
    }

    // Stop the service which will trigger its onDestroy and cleanup
    try {
      stopService(Intent(this, MediaPlaybackService::class.java))
      Log.d(TAG, "Stop service command sent")
    } catch (e: Exception) {
      Log.e(TAG, "Error stopping service", e)
    }

    mediaPlaybackService = null
    if (handoffToActivity) {
      MediaPlaybackService.relinquishMediaSessionToActivity()
      if (!isFinishing && !isDestroyed) setActivityMediaSessionActive(true)
    }
  }

  /** Toggles video background playback without changing the audio-player setting. */
  fun toggleBackgroundPlayback() {
    val enabled = !audioPreferences.backgroundPlayback.get()

    if (enabled && !shouldShowPlaybackNotification()) {
      Toast
        .makeText(
          this,
          getString(R.string.notification_disabled_in_advanced_settings),
          Toast.LENGTH_LONG,
        ).show()
      return
    }

    audioPreferences.backgroundPlayback.set(enabled)

    if (enabled) {
      ensureNotificationAccessForPlayback(allowUserPrompt = true)
    } else {
      pendingBackgroundTransition = false
      isBackgroundPlaybackSessionActive = false
      endBackgroundPlayback()
      enableVideoAfterBackground()
      viewModel.showToast("Background playback off")
      return
    }

    if (currentBackgroundPlaybackTitle().isBlank() || !hasReadyBackgroundPlaybackSession()) {
      Log.w(TAG, "Cannot start background playback: media not ready")
      viewModel.showToast("Background playback on")
      return
    }

    Log.d(TAG, "Background playback enabled from player controls")
    when (startBackgroundPlayback()) {
      BackgroundPlaybackStartResult.Started -> {
        isBackgroundPlaybackSessionActive = true
        viewModel.showToast("Background playback on")
      }
      BackgroundPlaybackStartResult.PendingPermission -> pendingBackgroundTransition = true
      BackgroundPlaybackStartResult.Blocked -> {
        audioPreferences.backgroundPlayback.set(false)
        isBackgroundPlaybackSessionActive = false
        pendingBackgroundTransition = false
      }
    }
  }

  /** Toggles the audio-player-specific background playback setting. */
  fun toggleAudioBackgroundPlayback() {
    val enabled = !audioPreferences.audioBackgroundPlayback.get()

    if (enabled && !shouldShowPlaybackNotification()) {
      Toast
        .makeText(
          this,
          getString(R.string.notification_disabled_in_advanced_settings),
          Toast.LENGTH_LONG,
        ).show()
      return
    }

    audioPreferences.audioBackgroundPlayback.set(enabled)

    if (enabled) ensureNotificationAccessForPlayback(allowUserPrompt = true)
    if (!enabled) {
      pendingBackgroundTransition = false
      isBackgroundPlaybackSessionActive = false
      endBackgroundPlayback()
      enableVideoAfterBackground()
      viewModel.showToast("Audio background playback off")
      return
    }
    if (currentBackgroundPlaybackTitle().isBlank() || !hasReadyBackgroundPlaybackSession()) {
      viewModel.showToast("Audio background playback on")
      return
    }
    when (startBackgroundPlayback()) {
      BackgroundPlaybackStartResult.Started -> {
        isBackgroundPlaybackSessionActive = true
        viewModel.showToast("Audio background playback on")
      }
      BackgroundPlaybackStartResult.PendingPermission -> pendingBackgroundTransition = true
      BackgroundPlaybackStartResult.Blocked -> {
        audioPreferences.audioBackgroundPlayback.set(false)
        isBackgroundPlaybackSessionActive = false
        pendingBackgroundTransition = false
      }
    }
  }

  private fun finishIntoBackgroundPlayback() {
    isBackgroundPlaybackSessionActive = true
    pendingBackNavigationBackgroundTransition = false
    disableVideoForBackground()
    val noAnimOptions = if (startedMinimizedAudio) {
      android.app.ActivityOptions.makeCustomAnimation(this, 0, 0).toBundle()
    } else {
      null
    }
    if (isNativeEngineActive()) {
      MediaPlaybackService.publishNativePlaybackUpdate(buildNativeMediaControlState())
      // Native Media3 engine is owned by PlayerActivity; always bring MainActivity to the front
      // instead of destroying PlayerActivity or backgrounding the task so the explorer and
      // mini-player stay accessible while Native playback and MediaSession controls remain live.
      startActivity(
        Intent(this, app.infinity.mpvz.MainActivity::class.java).apply {
          addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        },
        noAnimOptions,
      )
      return
    }
    if (isTaskRoot) {
      startActivity(
        Intent(this, app.infinity.mpvz.MainActivity::class.java).apply {
          addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        },
        noAnimOptions,
      )
    }
    isUserFinishing = true
    finish()
    if (startedMinimizedAudio) {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
      } else {
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
      }
    }
  }

  private fun completePendingBackgroundHandoff() {
    if (!pendingBackNavigationBackgroundTransition) return
    awaitServiceMediaSessionOwnership()
  }

  private fun awaitServiceMediaSessionOwnership() {
    backgroundHandoffJob?.cancel()
    backgroundHandoffJob =
      lifecycleScope.launch {
        repeat(30) {
          if (isFinishing || isDestroyed) return@launch
          val service = mediaPlaybackService
          if (service != null && service.isForegroundReady()) {
            setActivityMediaSessionActive(false)
            if (pendingBackNavigationBackgroundTransition) finishIntoBackgroundPlayback()
            return@launch
          }
          delay(100)
        }

        val failedBackgroundHandoff = pendingBackNavigationBackgroundTransition
        pendingBackNavigationBackgroundTransition = false
        miniPlayerHandoffRequested = false
        setActivityMediaSessionActive(true)
        if (failedBackgroundHandoff) {
          Toast.makeText(this@PlayerActivity, R.string.toast_playback_load_failed, Toast.LENGTH_LONG).show()
          applyStartMinimizedWindowVisibility(false)
          abortLandedAudioMinimize()
        }
        endBackgroundPlayback()
      }
  }

  // ==================== PlayerHost ====================
  override val context: Context
    get() = this
  override val windowInsetsController: WindowInsetsControllerCompat
    get() = WindowCompat.getInsetsController(window, window.decorView)
  override val hostWindow: android.view.Window
    get() = window
  override val hostWindowManager: WindowManager
    get() = windowManager
  override val hostContentResolver: android.content.ContentResolver
    get() = contentResolver
  override val audioManager: AudioManager
    get() = getSystemService(AUDIO_SERVICE) as AudioManager
  private val keyguardManager: KeyguardManager
    get() = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
  override var hostRequestedOrientation: Int
    get() = requestedOrientation
    set(value) {
      requestedOrientation = value
    }
  override fun onManualOrientationOverride() {
    manualOrientationOverride = true
  }

  // ==================== Playlist Management ====================

  /**
   * Check if there's a next video in the playlist
   */
  override fun hasNextQueueItem(): Boolean {
    return PlaybackSession.hasNext()
  }

  /**
   * Check if there's a previous video in the playlist
   */
  override fun hasPreviousQueueItem(): Boolean {
    return PlaybackSession.hasPrevious()
  }

  /**
   * Called when shuffle is toggled on/off
   */
  override fun onQueueShuffleChanged(enabled: Boolean) {
    PlaybackSession.setShuffleEnabled(enabled)
  }

  override fun reorderQueueItem(
    from: Int,
    to: Int,
  ) {
    if (from == to) return
    if (from !in playlist.indices || to !in playlist.indices) return
    if (isM3uPlaylist) return

    val mutablePlaylist = playlist.toMutableList()
    val movedUri = mutablePlaylist.removeAt(from)
    mutablePlaylist.add(to, movedUri)
    playlist = mutablePlaylist

    if (networkPlaylistPaths.size == playlist.size) {
      networkPlaylistPaths = networkPlaylistPaths.toMutableList().apply { add(to, removeAt(from)) }
    }
    if (networkPlaylistTitles.size == playlist.size) {
      networkPlaylistTitles = networkPlaylistTitles.toMutableList().apply { add(to, removeAt(from)) }
    }
    if (networkPlaylistHeaders.size == playlist.size) {
      networkPlaylistHeaders = networkPlaylistHeaders.toMutableList().apply { add(to, removeAt(from)) }
    }

    if (playlistItems.isNotEmpty() && from in playlistItems.indices && to in playlistItems.indices) {
      val mutableItems = playlistItems.toMutableList()
      val movedItem = mutableItems.removeAt(from)
      mutableItems.add(to, movedItem)
      playlistItems = mutableItems

      playlistEntity?.let { entity ->
        if (!isM3uPlaylist) {
          val newOrder = playlistItems.map { it.id }
          lifecycleScope.launch(Dispatchers.IO) {
            playlistRepository.reorderPlaylistItems(entity.id, newOrder)
          }
        }
      }
    }

    playlistIndex =
      if (from == playlistIndex) {
        to
      } else {
        if (from < playlistIndex && to >= playlistIndex) {
          playlistIndex - 1
        } else if (from > playlistIndex && to <= playlistIndex) {
          playlistIndex + 1
        } else {
          playlistIndex
        }
      }

    if (!PlaybackSession.moveQueueItem(from, to)) publishPlaylistToSession()
    viewModel.refreshPlaylistItems()
  }

  /**
   * Play the next video in the playlist
   */
  override fun playNextQueueItem() {
    if (!PlaybackSession.hasNext() || !beginMediaRequest()) return
    // A Native-to-MPV handoff may still be waiting for the old item's surface/READY state. Its
    // delayed position/playback restore must never run after Next has selected a new queue item.
    engineHandoffJob?.cancel()
    engineHandoffJob = null
    PlaybackSession.selectNext() ?: return
    syncPlaylistFromSession()
    loadPlaylistItemInternal(
      index = PlaybackSession.queue.value.currentIndex,
      requestAlreadyStarted = true,
    )
  }

  /**
   * Play the previous video in the playlist
   */
  override fun playPreviousQueueItem() {
    if (!PlaybackSession.hasPrevious() || !beginMediaRequest()) return
    engineHandoffJob?.cancel()
    engineHandoffJob = null
    PlaybackSession.selectPrevious() ?: return
    syncPlaylistFromSession()
    loadPlaylistItemInternal(
      index = PlaybackSession.queue.value.currentIndex,
      requestAlreadyStarted = true,
    )
  }

  /**
   * Load a playlist item by index
   */
  private fun loadPlaylistItem(index: Int) {
    // All items are loaded - just validate index and load directly
    if (index < 0 || index >= playlist.size) {
      Log.e(TAG, "Invalid playlist index: $index (playlist size: ${playlist.size})")
      return
    }
    loadPlaylistItemInternal(index)
  }

  /**
   * Internal method to load a playlist item
   */
  private fun loadPlaylistItemInternal(
    index: Int,
    saveCurrentPlaybackState: Boolean = true,
    requestAlreadyStarted: Boolean = false,
    positionRestoreOverride: PlaybackPositionRestoreOverride? = null,
  ) {
    if (index < 0 || index >= playlist.size) {
      Log.e(TAG, "Invalid playlist index: $index (playlist size: ${playlist.size})")
      return
    }
    if (deferInitialMediaLoadIfNeeded {
        loadPlaylistItemInternal(
          index = index,
          saveCurrentPlaybackState = saveCurrentPlaybackState,
          requestAlreadyStarted = requestAlreadyStarted,
          positionRestoreOverride = positionRestoreOverride,
        )
      }
    ) return
    if (!requestAlreadyStarted && !beginMediaRequest()) return
    engineHandoffJob?.cancel()
    engineHandoffJob = null
    val requestGeneration = mediaRequestGeneration

    // Save current video's playback state before switching
    if (saveCurrentPlaybackState && fileName.isNotBlank()) {
      // A later lifecycle save for the incoming item must not cancel this outgoing-item write.
      saveVideoPlaybackState(fileName, immediate = true)
      reportJellyfinStop()
    }

    val uri = playlist[index]
    val playableUri = uri.openContentFd(this, allowFdFallback = false) ?: uri.toString()
    currentPlayableUri = uri.toString()
    val persistedNetworkReference = NetworkPlaybackUri.parse(uri.toString())
    val networkFilePath =
      networkPlaylistPaths.getOrNull(index)?.takeIf { it.isNotBlank() }
        ?: persistedNetworkReference?.path?.value
    val resolvedNetworkConnectionId =
      networkPlaylistConnectionId.takeIf { it != -1L }
        ?: persistedNetworkReference?.connectionId
    val networkTitle = networkPlaylistTitles.getOrNull(index)?.takeIf { it.isNotBlank() }

    // Update playlist index
    playlistIndex = index
    PlaybackSession.selectQueueItem(index)
    // Torrent series entries carry their file index; the torrent branch of startMediaLoad reads
    // it from the intent to restart the stream on the right episode.
    val queueTorrentFileIndex = PlaybackSession.queue.value.items.getOrNull(index)?.torrentFileIndex
    if (queueTorrentFileIndex != null) {
      intent.putExtra("torrent_file_index", queueTorrentFileIndex)
    } else {
      intent.removeExtra("torrent_file_index")
    }
    viewModel.calculateVideoHash(uri)

    // Extract and set the new file name
    fileName = getPlaylistItemByIndex(index)?.fileName?.takeIf { it.isNotBlank() }
      ?: networkTitle
      ?: getFileNameFromUri(uri)
    // Generate new media identifier for playback state
    legacyMediaIdentifier =
      if (networkFilePath != null && resolvedNetworkConnectionId != null) {
        "network_${resolvedNetworkConnectionId}_${networkFilePath.hashCode()}"
      } else if (isRemotePlaybackUri(uri)) {
        "${fileName}_${uri.toString().hashCode()}"
      } else {
        PlaybackIdentity.forUri(uri.toString())
      }
    mediaIdentifier =
      if (networkFilePath != null && resolvedNetworkConnectionId != null) {
        buildNetworkMediaIdentifier(resolvedNetworkConnectionId, networkFilePath)
      } else {
        getMediaIdentifierFromUri(uri, fileName)
      }

    // Set HTTP headers (including referer) for network streams
    setHttpHeadersForUri(uri)

    // Update playlist play history if this is a custom playlist
    playlistId?.takeUnless(::isAllVideosPlaylist)?.let { id ->
      lifecycleScope.launch(Dispatchers.IO) {
        val playlistItem = getPlaylistItemByUri(uri)
        val filePath =
          playlistItem?.filePath ?: when (uri.scheme) {
            "file" -> uri.path ?: uri.toString()
            "content" -> {
              contentResolver
                .query(
                  uri,
                  arrayOf(MediaStore.MediaColumns.DATA),
                  null,
                  null,
                  null,
                )?.use { cursor ->
                  if (cursor.moveToFirst()) {
                    val columnIndex = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                    if (columnIndex != -1) cursor.getString(columnIndex) else null
                  } else {
                    null
                  }
                } ?: uri.toString()
            }

            else -> uri.toString()
          }

        runCatching {
          playlistRepository.updatePlayHistory(id, filePath)
          Log.d(TAG, "Updated playlist history for: $filePath in playlist $id")
        }.onFailure { e ->
          Log.e(TAG, "Error updating playlist history", e)
        }
      }
    }

    // Load the new video
    // Avoid blocking UI thread while mpv opens network streams (e.g., HLS).
    isAdvancingAtEof = true
    isReady = false
    clearStaleMediaMetadataForLoad()
    viewModel.onVideoLoadStarted()

    // Stop the outgoing renderer before asynchronous URI preparation. Previously the old MPV
    // generation could keep decoding audio while Previous/Next resolved the new item, causing both
    // episodes to be audible during the transition. Keep the queue intact; issuePlaybackLoad still
    // awaits this stop before committing the incoming generation.
    PlaybackSession.stop(clearQueue = false)
    nativeEngineOrNull()?.stop()

    startMediaLoad(playableUri, positionRestoreOverride = positionRestoreOverride)

    // Update media title (this will trigger UI update)
    val shouldForceTitle =
      !isCurrentRadioPlayback() && (
        getPlaylistItemByIndex(index)?.fileName?.isNotBlank() == true ||
          !(uri.toString().lowercase().contains(".m3u8") || uri.toString().lowercase().contains(".m3u"))
      )
    if (shouldForceTitle) {
      PlaybackSession.setPropertyString("force-media-title", fileName)
      viewModel.setMediaTitle(fileName)
    }

    // Update media session metadata and save recently played
    lifecycleScope.launch(Dispatchers.IO) {
      kotlinx.coroutines.delay(100) // Wait for MPV to load the file
      if (!isCurrentMediaRequest(requestGeneration)) return@launch
      val durationMs = (PlaybackSession.getPropertyDouble("duration")?.times(1000))?.toLong() ?: 0L
      withContext(Dispatchers.Main) {
        if (!isCurrentMediaRequest(requestGeneration)) return@withContext
        updateMediaSessionMetadata(
          title = fileName,
          durationMs = durationMs,
        )
        syncBackgroundPlaybackService(updateThumbnail = true)
        // Refresh playlist items to update the currently playing indicator
        viewModel.refreshPlaylistItems()
      }
      saveRecentlyPlayedForUri(uri, fileName)
    }
  }

  private fun syncBackgroundPlaybackService(updateThumbnail: Boolean) {
    if (!ownsPlaybackSession()) return
    if (mediaPlaybackService == null && isBackgroundPlaybackEnabled() && isReady && fileName.isNotBlank()) {
      startBackgroundPlayback(allowUserPrompt = false)
    }
    val service = mediaPlaybackService ?: return
    val queueSnapshot = PlaybackSession.queue.value
    val currentQueueItem = queueSnapshot.currentItem
    val notificationIdentifier = currentQueueItem?.stableId?.takeIf { it.isNotBlank() } ?: mediaIdentifier
    val durableMediaUri = currentQueueItem?.originalUri ?: currentPlayableUri
    val artworkPlayableUri = currentQueueItem?.playableUri ?: currentPlayableUri
    val sourceReady = isReady && (currentQueueItem == null || mediaIdentifier == currentQueueItem.stableId)
    val audioArtwork = currentQueueItem?.isDefinitelyAudioOnly() == true || isCurrentPlaybackAudio()
    val rawTitle = currentQueueItem?.title?.takeIf { it.isNotBlank() }
      ?: getPreferredCurrentTitle().ifBlank { fileName.ifBlank { getString(R.string.player_unknown_video) } }
    val title = FileTypeUtils.stripExtension(rawTitle)
    val artist =
      currentQueueItem?.artist?.takeIf { it.isNotBlank() }
        ?: if (sourceReady) runCatching { PlaybackSession.getPropertyString("metadata/artist") }.getOrNull().orEmpty() else ""
    val thumbnailKey = currentQueueItem?.let { item ->
      MediaSessionItemIdentity(item.stableId, item.originalUri).artworkKey(queueSnapshot.currentIndex, item.artworkUri)
    } ?: buildBackgroundThumbnailKey()
    val cachedThumbnail =
      if (
        thumbnailKey == lastBackgroundThumbnailKey &&
          backgroundArtworkRequestGuard.hasReadyArtwork(thumbnailKey)
      ) {
        lastBackgroundThumbnail
      } else {
        null
      }

    service.setMediaInfo(
      title = title,
      artist = artist,
      thumbnail = cachedThumbnail,
      uri = durableMediaUri,
      identifier = notificationIdentifier,
    )
    // Mirror playlist state into the service so the notification tap-intent can restore it
    service.setPlaylistInfo(isAudio = isCurrentPlaybackAudio())
    service.setChapters(viewModel.chapters.value.map { ChapterNode(time = it.start, title = it.name) })

    if (!updateThumbnail || thumbnailKey.isBlank()) return
    if (thumbnailKey == lastBackgroundThumbnailKey && cachedThumbnail != null) return

    val request = backgroundArtworkRequestGuard.begin(thumbnailKey, sourceReady) ?: return
    backgroundServiceSyncJob?.cancel()
    backgroundServiceSyncJob =
      lifecycleScope.launch {
        var settled = false
        var hasArtwork = false
        try {
          delay(150)
          val generatedThumbnail =
            withContext(Dispatchers.IO) {
              val itemArtworkUri = currentQueueItem?.artworkUri
              val sharedAlbumArt =
                app.infinity.mpvz.domain.thumbnail.MusicArtworkPolicy.isSharedMediaStoreAlbumArtUri(itemArtworkUri)
              val explicitArt =
                if (!sharedAlbumArt) {
                  app.infinity.mpvz.domain.thumbnail.EmbeddedArtworkResolver.decodeArtworkUri(
                    this@PlayerActivity,
                    itemArtworkUri,
                  )
                } else {
                  null
                }
              explicitArt ?: (if (!audioArtwork) runCatching { PlaybackSession.grabThumbnail(480) }.getOrNull() else null) ?: runCatching {
                val uriStr =
                  app.infinity.mpvz.domain.thumbnail.MusicArtworkPolicy.selectDurableTrackSource(
                    durableMediaUri,
                    currentQueueItem?.favoritePath,
                    artworkPlayableUri,
                  )
                if (!uriStr.isNullOrBlank()) {
                  val parsedUri = Uri.parse(uriStr)
                  val cleanPath =
                    currentQueueItem?.favoritePath?.takeIf {
                      it.isNotBlank() &&
                        !app.infinity.mpvz.domain.thumbnail.MusicArtworkPolicy.isEphemeralFdUri(it) &&
                        !app.infinity.mpvz.domain.thumbnail.MusicArtworkPolicy.isRemoteArtworkUrl(it) &&
                        !it.startsWith("content://", ignoreCase = true)
                    } ?: when (parsedUri.scheme) {
                      null, "file" -> parsedUri.path ?: uriStr
                      "content" -> null
                      // Probing a remote/proxied URL opens a second upstream stream that competes
                      // with live playback and audibly stalls it during Mini Player handoffs.
                      else -> {
                        return@runCatching if (sharedAlbumArt) {
                          app.infinity.mpvz.domain.thumbnail.EmbeddedArtworkResolver.decodeArtworkUri(
                            this@PlayerActivity,
                            itemArtworkUri,
                          )
                        } else {
                          null
                        }
                      }
                    }
                  val retriever = android.media.MediaMetadataRetriever()
                  try {
                    val dataSourceReady =
                      app.infinity.mpvz.domain.thumbnail.EmbeddedArtworkResolver.setRetrieverDataSource(
                        context = this@PlayerActivity,
                        retriever = retriever,
                        trackPath = cleanPath,
                        trackUri = parsedUri,
                      )
                    val retrieverAlbum =
                      if (dataSourceReady) {
                        retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ALBUM)
                      } else {
                        null
                      }
                    val allowSharedFallback =
                      !dataSourceReady ||
                        app.infinity.mpvz.domain.thumbnail.MusicArtworkPolicy.shouldAllowSharedAlbumArtFallback(
                          albumTitle = retrieverAlbum,
                          parentFolderName = app.infinity.mpvz.domain.thumbnail.MusicArtworkPolicy.parentFolderName(cleanPath),
                        )
                    val embeddedPicture =
                      (if (dataSourceReady) retriever.embeddedPicture else null)?.takeIf { it.isNotEmpty() }
                        ?: app.infinity.mpvz.domain.thumbnail.EmbeddedArtworkResolver.extractDirectEmbeddedPicture(
                          context = this@PlayerActivity,
                          trackPath = cleanPath,
                          trackUri = parsedUri,
                        )
                    val art =
                      app.infinity.mpvz.domain.thumbnail.EmbeddedArtworkResolver.decodeEmbeddedArtwork(
                        videoPath = cleanPath,
                        retriever = retriever,
                        embeddedPicture = embeddedPicture,
                        allowFolderSidecar = true,
                      )
                    art ?: if (sharedAlbumArt && allowSharedFallback) {
                      app.infinity.mpvz.domain.thumbnail.EmbeddedArtworkResolver.decodeArtworkUri(
                        this@PlayerActivity,
                        itemArtworkUri,
                      )
                    } else {
                      null
                    }
                  } finally {
                    runCatching { retriever.release() }
                  }
                } else if (sharedAlbumArt) {
                  app.infinity.mpvz.domain.thumbnail.EmbeddedArtworkResolver.decodeArtworkUri(
                    this@PlayerActivity,
                    itemArtworkUri,
                  )
                } else {
                  null
                }
              }.getOrNull()
            }

          if (
            !ownsPlaybackSession() ||
              !mpvInitialized ||
              player.isExiting ||
              isFinishing ||
              !backgroundArtworkRequestGuard.isCurrent(
                request, buildBackgroundThumbnailKey(), isReady && mediaIdentifier == notificationIdentifier,
              )
          ) {
            return@launch
          }

          settled = true
          if (generatedThumbnail == null) return@launch

          lastBackgroundThumbnailKey = thumbnailKey
          lastBackgroundThumbnail = generatedThumbnail
          hasArtwork = true
          mediaPlaybackService?.setMediaInfo(
            title = title,
            artist = artist,
            thumbnail = generatedThumbnail,
            uri = durableMediaUri,
            identifier = notificationIdentifier,
          )
        } finally {
          backgroundArtworkRequestGuard.complete(request, settled, hasArtwork)
        }
      }
  }

  private fun buildBackgroundThumbnailKey(): String {
    val queue = PlaybackSession.queue.value
    queue.currentItem?.let { item ->
      return MediaSessionItemIdentity(item.stableId, item.originalUri)
        .artworkKey(queue.currentIndex, item.artworkUri)
    }
    if (mediaIdentifier.isBlank()) return ""
    return MediaSessionItemIdentity(mediaIdentifier, currentPlayableUri.orEmpty()).artworkKey(playlistIndex, null)
  }

  /**
   * Get file name from URI (used for playlist items)
   */
  private fun getFileNameFromUri(uri: Uri): String {
    getDisplayNameFromUri(uri)?.let { return it }
    return extractFileNameFromUri(uri)
  }

  /**
   * Get the current video title for controls display.
   * Prefer an explicit intent title when one was supplied by the launcher.
   * For m3u/m3u8 streams, only uses MPV's media-title when it looks valid.
   */
  fun getTitleForControls(): String {
    PlaybackSession.queue.value.currentItem?.title?.takeIf {
      PlaybackSession.queue.value.isExplicitQueue && it.isNotBlank()
    }?.let { return it }

    getExplicitIntentTitle()?.let { return it }

    // The shared MPV core may still expose the outgoing title while a new URI is opening.
    if (viewModel.videoOpenAnimationState.value.isWaitingForVideo) {
      return fileName.ifBlank { "Unknown Video" }
    }

    if (HttpUtils.shouldPreferResolvedMediaTitle(extractUriFromIntent(intent), fileName)) {
      PlaybackSession
        .getPropertyString("media-title")
        ?.takeIf { !HttpUtils.isLikelyJunkTitle(it) }
        ?.let { return it }
    }

    // For m3u/m3u8 streams, only trust MPV if it produced a real title.
    if (isCurrentStreamM3U()) {
      PlaybackSession
        .getPropertyString("media-title")
        ?.takeIf { !HttpUtils.isLikelyJunkTitle(it) }
        ?.let { return it }
    }
    return fileName.ifBlank { "Unknown Video" }
  }

  /**
   * Check if the currently playing media is an m3u or m3u8 stream.
   * Checks both the intent URI and the current playlist item if playing from a playlist.
   */
  private fun isCurrentStreamM3U(): Boolean {
    // First check the intent URI
    val uri = extractUriFromIntent(intent)
    if (uri != null && isUriM3U(uri)) {
      return true
    }

    // Also check the current playlist item if playing from a playlist
    if (playlist.isNotEmpty() && playlistIndex >= 0 && playlistIndex < playlist.size) {
      return isUriM3U(playlist[playlistIndex])
    }

    return false
  }

  /**
   * Check if a specific URI is an m3u or m3u8 file/stream.
   */
  private fun isUriM3U(uri: Uri): Boolean {
    val lowerUrl = uri.toString().lowercase()
    return lowerUrl.contains(".m3u8") ||
      lowerUrl.contains(".m3u") ||
      lowerUrl.endsWith(".m3u8") ||
      lowerUrl.endsWith(".m3u")
  }

  /**
   * Save recently played for a specific URI
   */
  private suspend fun saveRecentlyPlayedForUri(
    uri: Uri,
    name: String,
  ) {
    runCatching {
      val filePath = RecentlyPlayedOps.resolveRecentlyPlayedFilePath(applicationContext, uri)

      val isGenericStream =
        name.isBlank() ||
          name.equals("stream.mkv", ignoreCase = true) ||
          name.equals("stream", ignoreCase = true) ||
          name.equals("stream.mp4", ignoreCase = true) ||
          name.equals("stream.ts", ignoreCase = true)

      val resolvedName =
        if (isGenericStream) {
          getPlaylistItemByIndex(playlistIndex)?.fileName?.takeIf { it.isNotBlank() }
            ?: networkPlaylistTitles.getOrNull(playlistIndex)?.takeIf { it.isNotBlank() }
            ?: intent.getStringExtra("title")
            ?: name
        } else {
          name
        }

      // Get parsed video title from MPV
      val videoTitle =
        runCatching {
          PlaybackSession.getPropertyString("media-title")
        }.getOrNull()?.takeIf { it.isNotBlank() && it != resolvedName && !HttpUtils.isLikelyJunkTitle(it) }

      // Get duration and file size from MPV
      val duration =
        runCatching {
          (PlaybackSession.getPropertyDouble("duration") ?: 0.0).times(1000).toLong()
        }.getOrDefault(0L)

      val fileSize =
        runCatching {
          // Try multiple properties to get file size
          PlaybackSession.getPropertyDouble("file-size")?.toLong()
            ?: PlaybackSession.getPropertyDouble("stream-end")?.toLong()
            ?: 0L
        }.getOrDefault(0L)

      // Get video resolution from MPV
      val width =
        runCatching {
          PlaybackSession.getPropertyInt("width") ?: PlaybackSession.getPropertyInt("video-params/w") ?: 0
        }.getOrDefault(0)

      val height =
        runCatching {
          PlaybackSession.getPropertyInt("height") ?: PlaybackSession.getPropertyInt("video-params/h") ?: 0
        }.getOrDefault(0)

      val historyPlaylistId = playlistId?.takeUnless(::isAllVideosPlaylist)

      if (isSecureFolderLaunch) {
        Log.d(TAG, "Skipping recently-played save (playlist nav) for secure_folder launch: $filePath")
        return@runCatching
      }

      RecentlyPlayedOps.addRecentlyPlayed(
        context = applicationContext,
        filePath = filePath,
        fileName = resolvedName,
        videoTitle = videoTitle,
        duration = duration,
        fileSize = fileSize,
        width = width,
        height = height,
        launchSource = "playlist",
        playlistId = historyPlaylistId,
      )

      if (HttpUtils.isNetworkStream(uri) && !isJellyfinLaunchSource(intent)) {
        val streamTitle = videoTitle?.takeIf { !HttpUtils.isLikelyJunkTitle(it) } ?: resolvedName
        if (!HttpUtils.isLikelyJunkTitle(streamTitle)) {
          runCatching {
            networkStreamEntryRepository.saveNormalEntry(
              canonicalSourceUri = uri.toString(),
              fileName = streamTitle,
            )
          }
        }
      }

      Log.d(TAG, "Saved recently played (playlist): $filePath")
      Log.d(TAG, "  - fileName: $name")
      Log.d(TAG, "  - videoTitle: $videoTitle")
      Log.d(TAG, "  - duration: ${duration}ms")
      Log.d(TAG, "  - size: ${fileSize}B")
      Log.d(TAG, "  - resolution: ${width}x$height")
      Log.d(TAG, "  - playlistId: $historyPlaylistId")
    }.onFailure { e ->
      Log.e(TAG, "Error saving recently played for playlist item", e)
    }
  }

  private fun isJellyfinLaunchSource(sourceIntent: Intent): Boolean =
    sourceIntent.getStringExtra("launch_source") == "jellyfin_stream"

  /** Generates one collision-resistant identifier without including network credentials. */
  private fun getMediaIdentifier(
    intent: Intent,
    fileName: String,
  ): String {
    // Check if this is a network file played via proxy (SMB/WebDAV/FTP)
    // Use the stable network file path instead of the temporary proxy URL
    val networkFilePath = intent.getStringExtra("network_file_path")
    val networkConnectionId = intent.getLongExtra("network_connection_id", -1L)

    if (networkFilePath != null && networkConnectionId != -1L) {
      val identifier = buildNetworkMediaIdentifier(networkConnectionId, networkFilePath)
      return identifier
    }

    val sourceUri = extractUriFromIntent(intent)
    val localPath =
      intent.getStringExtra("local_media_path")?.takeIf { it.isNotBlank() }
        ?: sourceUri
          ?.takeUnless { it.scheme.equals("content", ignoreCase = true) }
          ?.resolveLocalPath(this)
    localPath?.let {
      return PlaybackIdentity.forLocalPath(it)
    }

    intent.getStringExtra("media_identifier")?.takeIf { it.isNotBlank() }?.let { return it }

    val source = extractUriFromIntent(intent)?.toString() ?: parsePathFromIntent(intent) ?: fileName
    if (isTorrentSource(source, intent.type)) {
      val fileIndex = intent.getIntExtra("torrent_file_index", -1)
      return canonicalInfoHash(source)
        ?.let { infoHash -> PlaybackIdentity.forTorrent(infoHash, fileIndex) }
        ?: PlaybackIdentity.forUri("$source\u0000torrent-file:$fileIndex")
    }
    return NetworkPlaybackUri.parse(source)
      ?.let { reference -> PlaybackIdentity.forNetwork(reference.connectionId, reference.path.value) }
      ?: PlaybackIdentity.forUri(source)
  }

  private fun currentDurableMediaUri(): String? =
    PlaybackSession.queue.value.currentItem?.originalUri ?: currentPlayableUri

  private fun currentNotificationMediaIdentifier(): String =
    PlaybackSession.queue.value.currentItem?.stableId?.takeIf { it.isNotBlank() } ?: mediaIdentifier

  /** Old keys remain readable once, then are copied to the v2 collision-resistant key. */
  private fun getLegacyMediaIdentifier(
    intent: Intent,
    fileName: String,
  ): String? {
    val explicitIdentifier = intent.getStringExtra("media_identifier")?.takeIf { it.isNotBlank() }
    val uri = extractUriFromIntent(intent)
    val hasLocalPath =
      intent.getStringExtra("local_media_path")?.isNotBlank() == true ||
        uri?.scheme.equals("file", ignoreCase = true)
    if (hasLocalPath) return uri?.toString()?.let(PlaybackIdentity::forUri) ?: explicitIdentifier
    // A content URI is already a stable legacy key. Do not query its provider twice on the
    // Activity thread just to discover a backing filesystem path before playback can start.
    if (uri?.scheme.equals("content", ignoreCase = true)) {
      return PlaybackIdentity.forUri(uri.toString())
    }
    if (explicitIdentifier?.startsWith("media:v2:") == true) return null
    val networkFilePath = intent.getStringExtra("network_file_path")
    val connectionId = intent.getLongExtra("network_connection_id", -1L)
    if (!networkFilePath.isNullOrBlank() && connectionId != -1L) {
      return "network_${connectionId}_${networkFilePath.hashCode()}"
    }
    if (uri != null && NetworkPlaybackUri.parse(uri.toString()) != null) return null
    // Local files must not use the bare filename as a legacy key — it is ambiguous when
    // multiple directories contain files with the same display name (issue #382).
    return if (uri != null && isRemotePlaybackUri(uri)) "${fileName}_${uri.toString().hashCode()}" else null
  }

  private fun loadNetworkPlaylistMetadata(intent: Intent) {
    networkPlaylistPaths = intent.getStringArrayListExtra("network_playlist_paths") ?: emptyList()
    networkPlaylistTitles =
      intent.getStringArrayListExtra("network_playlist_titles")
        ?: intent.getStringArrayListExtra("playlist_titles")
        ?: intent.getStringArrayListExtra("titles")
        ?: emptyList()
    networkPlaylistArtworkUrls =
      intent.getStringArrayListExtra("playlist_artwork_urls")
        ?: intent.getStringArrayListExtra("network_playlist_artwork_urls")
        ?: emptyList()
    networkPlaylistHeaders = emptyList()
    networkPlaylistConnectionId = intent.getLongExtra("network_playlist_connection_id", -1L)
  }

  private fun Bundle.toSavedPlaylistSelection(): SavedPlaylistSelection? {
    if (!containsKey(STATE_PLAYLIST_INDEX)) return null
    val index = getInt(STATE_PLAYLIST_INDEX, -1)
    val stableId = getString(STATE_PLAYLIST_STABLE_ID)?.takeIf { it.isNotBlank() }
    val originalUri = getString(STATE_PLAYLIST_ORIGINAL_URI)?.takeIf { it.isNotBlank() }
    return if (index >= 0 && (stableId != null || originalUri != null)) {
      SavedPlaylistSelection(index, stableId, originalUri)
    } else {
      null
    }
  }

  /** Resolves by identity first, with the saved numeric cursor as the final compatibility fallback. */
  private fun applyPendingSavedSelection(materializedPlaylist: List<Uri>): Boolean {
    val saved = pendingSavedPlaylistSelection ?: return false
    val matchingIndex =
      saved.index
        .takeIf { index -> materializedPlaylist.getOrNull(index)?.matches(saved) == true }
        ?: materializedPlaylist.indexOfFirst { uri -> uri.matches(saved) }.takeIf { it >= 0 }
        // A playlist can legitimately refresh URI spellings or stable-ID inputs between process
        // instances. The saved numeric cursor is the final fallback, never the stale launch index.
        ?: saved.index.takeIf { index -> index in materializedPlaylist.indices }
        ?: return false
    playlistIndex = matchingIndex
    Log.d(TAG, "Restored playlist item $matchingIndex from saved Activity state")
    return true
  }

  private fun Uri.matches(saved: SavedPlaylistSelection): Boolean {
    val uri = toString()
    return saved.originalUri == uri || saved.stableId == getMediaIdentifierFromUri(this, "")
  }

  private fun publishPlaylistToSession() {
    if (!ownsPlaybackSession()) return
    val existingQueueItems = PlaybackSession.queue.value.items
    val launchPosterUrl = intent.getStringExtra(MediaUtils.EXTRA_MEDIA_POSTER_URL)
    val launchMimeType = intent.type ?: "audio/*".takeIf { isKnownAudioLaunch(intent) }
    val items =
      playlist.mapIndexed { index, uri ->
        val databaseItem = playlistItems.getOrNull(index)
        val persistedNetworkReference = NetworkPlaybackUri.parse(uri.toString())
        val networkPath =
          networkPlaylistPaths.getOrNull(index)?.takeIf { it.isNotBlank() }
            ?: persistedNetworkReference?.path?.value
        val networkConnectionId =
          networkPlaylistConnectionId.takeIf { it != -1L }
            ?: persistedNetworkReference?.connectionId
        val networkSource =
          if (networkPath != null && networkConnectionId != null) {
            NetworkPlaybackSource(networkConnectionId, networkPath)
          } else {
            null
          }
        val title =
          databaseItem?.fileName?.takeIf { it.isNotBlank() }
            ?: networkPlaylistTitles.getOrNull(index)?.takeIf { it.isNotBlank() }
            ?: getFileNameFromUri(uri)
        val storedHeaders =
          databaseItem
            ?.userAgent
            ?.takeIf { it.isNotBlank() }
            ?.let { userAgent -> mapOf("User-Agent" to userAgent) }
            .orEmpty()
        val headers = buildPlaybackHeaders(uri, networkPlaylistHeaders.getOrNull(index).orEmpty(), storedHeaders)
        val existingItem =
          existingQueueItems.firstOrNull { it.originalUri == uri.toString() || it.playableUri == uri.toString() }

        PlaybackItem.fromUri(
          uri = uri.toString(),
          stableId =
            if (networkSource == null) uri.resolveLocalPath(this)?.let(PlaybackIdentity::forLocalPath) else null,
          title = title,
          artist = existingItem?.artist,
          // A mixed M3U may contain both radio and TV. Never stamp the selected station's
          // audio MIME onto every queue item (or lose a previously proven item MIME).
          mimeType = if (isM3uPlaylist) {
            existingItem?.mimeType
              ?: app.infinity.mpvz.utils.media.RadioStreamProbe.cachedAudioMimeType(uri.toString(), headers)
              ?: launchMimeType.takeIf { index == playlistIndex }
          } else {
            launchMimeType
          },
          headers = headers,
          videoWidth = intentVideoDimension(intent, "width"),
          videoHeight = intentVideoDimension(intent, "height"),
          hdrMetadata = intentHdrMetadata(intent),
          networkSource = networkSource,
          playlistItemId = databaseItem?.id,
          artworkUri =
            databaseItem?.tvgLogo?.takeIf { it.isNotBlank() }
              ?: networkPlaylistArtworkUrls.getOrNull(index)?.takeIf { it.isNotBlank() }
              ?: existingItem?.artworkUri
              ?: (if (index == playlistIndex) launchPosterUrl else null),
          durationSeconds = existingItem?.durationSeconds,
        )
      }

    PlaybackSession.replaceQueue(
      items = items,
      currentIndex = playlistIndex,
      isExplicitQueue = true,
      isM3u = isM3uPlaylist,
    )
    PlaybackSession.setRepeatMode(viewModel.repeatMode.value)
    PlaybackSession.setShuffleEnabled(viewModel.shuffleEnabled.value)
    resolveLocalQueueArtwork()
  }

  private fun buildNetworkMediaIdentifier(
    connectionId: Long,
    filePath: String,
  ): String = PlaybackIdentity.forNetwork(connectionId, filePath)

  /**
   * Generate a unique identifier for this media from a URI and name.
   *
   * For local/offline files, uses fileName (display name or path).
   * For network URIs (http/https/rtmp/etc.), uses a hash of the URI string to distinguish different streams.
   */
  private fun getMediaIdentifierFromUri(
    uri: Uri,
    @Suppress("UNUSED_PARAMETER") fileName: String,
  ): String =
    uri.resolveLocalPath(this)?.let(PlaybackIdentity::forLocalPath)
      ?: NetworkPlaybackUri.parse(uri.toString())
      ?.let { reference -> PlaybackIdentity.forNetwork(reference.connectionId, reference.path.value) }
      ?: PlaybackIdentity.forUri(uri.toString())

  private fun isRemotePlaybackUri(uri: Uri): Boolean =
    uri.scheme?.lowercase() in setOf("http", "https", "rtmp", "rtmps", "ftp", "rtsp", "mms")

  private fun shouldShowPlaybackNotification(): Boolean =
    advancedPreferences.notificationStyle
      .get()
      .takeIf { it.isSupportedOn(Build.VERSION.SDK_INT) }
      ?.let { it != NotificationStyle.None }
      ?: true

  private fun isVideoListLaunchSource(launchSource: String): Boolean =
    launchSource == "video_list" ||
      launchSource == "recently_played_button" ||
      launchSource == "first_video_button"

  private fun normalizePlaylistFilePath(path: String): String = path.replace("\\", "/")

  private fun naturalSortFiles(files: List<File>): List<File> =
    files.sortedWith { first, second ->
      app.infinity.mpvz.utils.sort.SortUtils.NaturalOrderComparator.DEFAULT
        .compare(first.name, second.name)
    }

  private suspend fun sortSiblingFilesForVideoList(files: List<File>): List<File> {
    val sortType = browserPreferences.videoSortType.get()
    val sortOrder = browserPreferences.videoSortOrder.get()

    val sortedFiles =
      when (sortType) {
        VideoSortType.Title -> naturalSortFiles(files)
        VideoSortType.Date -> files.sortedBy { it.lastModified() }
        VideoSortType.Size -> files.sortedBy { it.length() }
        VideoSortType.Duration -> {
          val fileByPath = files.associateBy { normalizePlaylistFilePath(it.absolutePath) }
          val sortedVideos =
            app.infinity.mpvz.repository.MediaFileRepository
              .getVideosFromFiles(this@PlayerActivity, files)
              .let { videos ->
                app.infinity.mpvz.utils.sort.SortUtils
                  .sortVideos(videos, sortType, sortOrder)
              }
          val resolvedFiles = sortedVideos.mapNotNull { video -> fileByPath[normalizePlaylistFilePath(video.path)] }
          if (resolvedFiles.isEmpty()) {
            naturalSortFiles(files)
          } else {
            val seenPaths = resolvedFiles.mapTo(mutableSetOf()) { normalizePlaylistFilePath(it.absolutePath) }
            resolvedFiles + naturalSortFiles(files.filter { normalizePlaylistFilePath(it.absolutePath) !in seenPaths })
          }
        }
      }

    return if (sortType == VideoSortType.Duration || sortOrder.isAscending) {
      sortedFiles
    } else {
      sortedFiles.reversed()
    }
  }

  private suspend fun resolveAutoPlaylistSiblingFiles(
    currentFile: File,
    launchSource: String,
  ): List<File> {
    val parentFolder = currentFile.parentFile ?: return emptyList()
    val isAudioTarget = isKnownAudioLaunch(intent) || FileTypeUtils.isAudioFile(currentFile)
    val includeAudio = browserPreferences.includeAudioBrowser.get()
    val minimumAudioDurationMs = browserPreferences.minimumAudioDurationSeconds.get() * 1000L
    val directMediaFiles =
      parentFolder
        .listFiles { file ->
          file.isFile &&
            !file.name.startsWith(".") &&
            (
              if (isAudioTarget) {
                FileTypeUtils.isAudioFile(file) &&
                  (
                    minimumAudioDurationMs == 0L ||
                      FileTypeUtils.getDurationMs(file) >= minimumAudioDurationMs
                  )
              } else {
                FileTypeUtils.isVideoFile(file)
              }
            )
        }?.toList()
        .orEmpty()

    if (!isVideoListLaunchSource(launchSource)) {
      return naturalSortFiles(directMediaFiles)
    }

    val currentFilePath = normalizePlaylistFilePath(currentFile.absolutePath)
    val fileByPath = directMediaFiles.associateBy { normalizePlaylistFilePath(it.absolutePath) }
    val sortedFromLibrary =
      app.infinity.mpvz.repository.MediaFileRepository
        .getVideosInFolder(context, normalizePlaylistFilePath(parentFolder.absolutePath))
        .let { videos ->
          app.infinity.mpvz.utils.sort.SortUtils.sortVideos(
            videos,
            browserPreferences.videoSortType.get(),
            browserPreferences.videoSortOrder.get(),
          )
        }.mapNotNull { video -> fileByPath[normalizePlaylistFilePath(video.path)] }

    return if (sortedFromLibrary.any { normalizePlaylistFilePath(it.absolutePath) == currentFilePath }) {
      sortedFromLibrary
    } else {
      sortSiblingFilesForVideoList(directMediaFiles)
    }
  }

  private suspend fun loadPlaylistById(
    pid: Int,
    sourceIntent: Intent,
    logPrefix: String,
    expectedGeneration: Long = mediaRequestGeneration,
  ) {
    if (isAllVideosPlaylist(pid)) {
      val isAudioTarget = sourceIntent.getBooleanExtra("media_library_audio", false) || isKnownAudioLaunch(sourceIntent)
      val mediaLibraryAudio = sourceIntent.getBooleanExtra("media_library_audio", false) || isAudioTarget
      val isMediaLibraryLaunch = sourceIntent.getStringExtra("launch_source") == "media_library" || isAudioTarget
      val allVideos =
        app.infinity.mpvz.utils.sort.SortUtils.sortVideos(
          app.infinity.mpvz.repository.MediaFileRepository
            .getAllVideos(
              context = this@PlayerActivity,
              includeAudioOverride = if (isMediaLibraryLaunch || isAudioTarget) true else null,
            ).let { media ->
              if (isMediaLibraryLaunch || isAudioTarget) {
                media.filter { it.isAudio == mediaLibraryAudio }
              } else {
                media.filter { !it.isAudio }
              }
            },
          browserPreferences.videoSortType.get(),
          browserPreferences.videoSortOrder.get(),
        )
      val playlistUris = allVideos.map { it.uri }
      val resolvedPath = parsePathFromIntent(sourceIntent)
      val resolvedUri = sourceIntent.dataString
      val derivedIndex =
        allVideos.indexOfFirst { video ->
          video.path == resolvedPath || video.uri.toString() == resolvedUri
        }
      val syntheticItems =
        allVideos.mapIndexed { index, video ->
          PlaylistItemEntity(
            id = index + 1,
            playlistId = ALL_VIDEOS_PLAYLIST_ID,
            filePath = video.path,
            fileName = video.displayName,
            position = index,
            addedAt = video.dateAdded * 1000L,
          )
        }
      val updatedAt =
        allVideos.maxOfOrNull { it.dateModified * 1000L } ?: System.currentTimeMillis()
      if (!isCurrentMediaRequest(expectedGeneration)) return

      withContext(Dispatchers.Main) {
        if (!isCurrentMediaRequest(expectedGeneration)) return@withContext
        playlistEntity = buildAllVideosPlaylistEntity(updatedAt = updatedAt)
        playlistItems = syntheticItems
        isM3uPlaylist = false
        playlist = playlistUris
        // Drop metadata synced from the temporary one-item launch queue (see auto-playlist path).
        networkPlaylistPaths = emptyList()
        networkPlaylistTitles = emptyList()
        networkPlaylistArtworkUrls = emptyList()
        networkPlaylistHeaders = emptyList()
        networkPlaylistConnectionId = -1L
        playlistWindowOffset = 0
        playlistTotalCount = playlistUris.size
        playlistIndex =
          derivedIndex.takeIf { it >= 0 }
            ?: playlistIndex.coerceIn(0, (playlistUris.lastIndex).coerceAtLeast(0))
        Log.d(TAG, "$logPrefix ${playlistUris.size} items from all-videos playlist")
        val restoringSavedSelection = pendingSavedPlaylistSelection != null
        if (restoringSavedSelection) {
          applyPendingSavedSelection(playlist)
          pendingSavedPlaylistSelection = null
        }
        publishPlaylistToSession()
        viewModel.refreshPlaylistItems()
        if (restoringSavedSelection && playlist.isNotEmpty()) {
          loadPlaylistItemInternal(playlistIndex, saveCurrentPlaybackState = false)
        }
      }
      return
    }

    val loadedPlaylist = playlistRepository.getPlaylistById(pid)
    val loadedItems = playlistRepository.getPlaylistItems(pid)
    val items = loadedItems.map {
      val path = M3UParser.normalizeLocalMediaReference(it.filePath)
      Uri.parse(path).takeIf { uri -> !uri.scheme.isNullOrBlank() } ?: Uri.fromFile(File(path))
    }
    val requestedPath = sourceIntent.getStringExtra("local_media_path")
    val requestedUri = sourceIntent.dataString
    // A selected item starts loading before this Room query finishes, temporarily creating a
    // one-item queue at index 0. Resolve from immutable launch identity so that temporary queue
    // observation cannot replace the actual selected position in the full playlist.
    val derivedIndex =
      loadedItems.indices.firstOrNull { index ->
        val storedPath = loadedItems[index].filePath
        storedPath == requestedPath || storedPath == requestedUri || items[index].toString() == requestedUri
      }
    val requestedIndex =
      derivedIndex
        ?: sourceIntent.getIntExtra("playlist_index", -1).takeIf { index -> index >= 0 }
    val totalCount = loadedItems.size
    if (!isCurrentMediaRequest(expectedGeneration)) return

    withContext(Dispatchers.Main) {
      if (!isCurrentMediaRequest(expectedGeneration)) return@withContext
      playlistEntity = loadedPlaylist
      playlistItems = loadedItems
      isM3uPlaylist = loadedPlaylist?.isM3uPlaylist == true
      playlist = items
      // Drop metadata synced from the temporary one-item launch queue (see auto-playlist path).
      networkPlaylistPaths = emptyList()
      networkPlaylistTitles = emptyList()
      networkPlaylistArtworkUrls = emptyList()
      networkPlaylistHeaders = emptyList()
      networkPlaylistConnectionId = -1L
      playlistIndex = if (items.isEmpty()) 0 else (requestedIndex ?: playlistIndex).coerceIn(items.indices)
      playlistWindowOffset = 0
      playlistTotalCount = totalCount
      Log.d(TAG, "$logPrefix all $totalCount items from playlist $pid (isM3U: $isM3uPlaylist)")
      val restoringSavedSelection = pendingSavedPlaylistSelection != null
      if (restoringSavedSelection) {
        applyPendingSavedSelection(playlist)
        pendingSavedPlaylistSelection = null
      }
      publishPlaylistToSession()
      viewModel.refreshPlaylistItems()
      if (restoringSavedSelection && playlist.isNotEmpty()) {
        loadPlaylistItemInternal(playlistIndex, saveCurrentPlaybackState = false)
      }
    }
  }

  private fun generatePlaylistFromFolder(sourceIntent: Intent) {
    val expectedGeneration = mediaRequestGeneration
    lifecycleScope.launch(Dispatchers.IO) {
      val path = parsePathFromIntent(sourceIntent) ?: return@launch
      generatePlaylistFromFolderInternal(path, sourceIntent, expectedGeneration)
    }
  }

  private suspend fun generatePlaylistFromFolderInternal(
    currentPath: String,
    sourceIntent: Intent,
    expectedGeneration: Long = mediaRequestGeneration,
  ): Boolean =
    runCatching {
      val currentFile = File(currentPath)
      if (!currentFile.exists()) return@runCatching false

      val launchSource = sourceIntent.getStringExtra("launch_source") ?: ""
      val siblingFiles = resolveAutoPlaylistSiblingFiles(currentFile, launchSource)
      if (siblingFiles.size <= 1) return@runCatching false

      val currentFilePath = normalizePlaylistFilePath(currentFile.absolutePath)
      val newIndex =
        siblingFiles.indexOfFirst {
          normalizePlaylistFilePath(it.absolutePath) == currentFilePath
        }
      if (newIndex < 0) return@runCatching false
      if (!isCurrentMediaRequest(expectedGeneration)) return@runCatching false

      withContext(Dispatchers.Main) {
        if (!isCurrentMediaRequest(expectedGeneration)) return@withContext
        playlistEntity = null
        playlistItems = emptyList()
        isM3uPlaylist = false
        playlist = siblingFiles.map { it.toUri() }
        // The temporary one-item queue already synced index-aligned metadata for the launched
        // file; clearing it stops its title/artwork from leaking onto the folder's first entry.
        networkPlaylistPaths = emptyList()
        networkPlaylistTitles = emptyList()
        networkPlaylistArtworkUrls = emptyList()
        networkPlaylistHeaders = emptyList()
        networkPlaylistConnectionId = -1L
        playlistIndex = newIndex
        val restoredSavedSelection = applyPendingSavedSelection(playlist)
        if (pendingSavedPlaylistSelection != null) pendingSavedPlaylistSelection = null
        publishPlaylistToSession()
        viewModel.refreshPlaylistItems()
        Log.d(TAG, "Auto-playlist generated: ${playlist.size} items")
        if (restoredSavedSelection) {
          loadPlaylistItemInternal(playlistIndex, saveCurrentPlaybackState = false)
        }
      }
      true
    }.onFailure { error ->
      Log.e(TAG, "Failed to auto-generate playlist", error)
    }.getOrDefault(false)

  /**
   * Check if the current playlist is an M3U playlist (sourced from database).
   */
  fun isCurrentPlaylistM3U(): Boolean = isM3uPlaylist

  private suspend fun parseM3uSource(
    uriString: String,
    sourceIntent: Intent,
  ): M3UParseResult {
    val requestHeaders =
      buildPlaybackHeaders(
        Uri.parse(uriString),
        PlaybackHttpHeaders.fromFlatPairs(sourceIntent.extras?.getStringArray("headers")),
      )
    val userAgent = PlaybackHttpHeaders.userAgent(requestHeaders)
    return when {
      uriString.startsWith("http://", ignoreCase = true) || uriString.startsWith("https://", ignoreCase = true) ->
        M3UParser.parseFromUrl(
          url = uriString,
          userAgent = userAgent,
          headers = requestHeaders,
          httpClient = networkHttpClient,
        )
      uriString.startsWith("content://", ignoreCase = true) || uriString.startsWith("file://", ignoreCase = true) ->
        M3UParser.parseFromUri(this, Uri.parse(uriString).normalizeScheme())
      else -> {
        val file = File(uriString)
        if (!file.isFile) return M3UParseResult.Error("Playlist file not found")
        M3UParser.parseFromStream(file.inputStream(), sourceUrl = file.toURI().toString())
      }
    }
  }

  private suspend fun loadDynamicM3uPlaylist(
    uriString: String,
    sourceIntent: Intent,
    requestGeneration: Long,
  ): Boolean {
    val requestHeaders =
      buildPlaybackHeaders(
        Uri.parse(uriString),
        PlaybackHttpHeaders.fromFlatPairs(sourceIntent.extras?.getStringArray("headers")),
      )
    val userAgent = PlaybackHttpHeaders.userAgent(requestHeaders)
    // Startup preflight runs concurrently with player initialization. Join it
    // here to reuse its result and avoid a second network/provider read.
    m3uPreflightJob?.join()
    val cachedPreflight =
      preflightM3uParse?.takeIf {
        it.generation == m3uPreflightGeneration && it.sourceKey == M3UParser.sourceCacheKey(uriString)
      }
    val parseResult =
      when (val cachedResult = cachedPreflight?.result) {
        is M3UParseResult.Success -> cachedResult
        is M3UParseResult.Error ->
          if (shouldRetryM3uPreflightFailure(cachedResult)) {
            Log.w(TAG, "Retrying transient M3U preflight failure during playlist load: ${cachedResult.message}")
            parseM3uSource(uriString, sourceIntent)
          } else {
            cachedResult
          }
        null -> parseM3uSource(uriString, sourceIntent)
      }
    preflightM3uParse = null
    ensureCurrentMediaRequest(requestGeneration)

    if (M3UParser.shouldPlayHlsDirectly(parseResult)) {
      Log.d(TAG, "M3U source is an HLS media manifest; handing it directly to mpv")
      return false
    }

    if (parseResult is M3UParseResult.Success) {
      val items = parseResult.items
      if (items.isNotEmpty()) {
        withContext(Dispatchers.Main) {
          ensureCurrentMediaRequest(requestGeneration)
          isM3uPlaylist = true
          playlist = items.map { Uri.parse(it.url) }
          networkPlaylistTitles = items.map { it.title ?: extractFileNameFromUri(Uri.parse(it.url)) }
          networkPlaylistPaths = items.map { it.url }
          networkPlaylistHeaders =
            items.map { item ->
              buildPlaybackHeaders(
                Uri.parse(item.url),
                requestHeaders,
                item.userAgent?.let { mapOf("User-Agent" to it) }.orEmpty(),
              )
            }
          playlistWindowOffset = 0
          playlistTotalCount = items.size

          Log.d(TAG, "Dynamically loaded M3U playlist with ${items.size} items")
          applyPendingSavedSelection(playlist)
          if (pendingSavedPlaylistSelection != null) pendingSavedPlaylistSelection = null
          publishPlaylistToSession()
          viewModel.refreshPlaylistItems()
        }
        return true
      }
    }
    return false
  }

  /**
   * Disables video decoding to save battery when moving to background playback.
   */
  private fun disableVideoForBackground() {
    // Native-to-MPV handoff deliberately marks MPV as loading before the service owns it, so
    // isReady can be false even though a playable native session existed moments earlier.
    if (fileName.isBlank() || (!isReady && nativeEngineOrNull()?.snapshot?.value?.isReady != true && !mpvInitialized)) return
    if (isMiniPlayerEnabled()) return

    val trackSelection = PlaybackSession.captureBackgroundVideoTrackSelection() ?: return
    if (trackSelection.trackId > 0) {
      lastVid = trackSelection.trackId
      lastVidMediaId = trackSelection.mediaId
      PlaybackSession.setPropertyString("vid", "no")
      isInBackgroundPlayback = true
      Log.d(TAG, "Video disabled for background playback (saved vid: $lastVid)")
    }
  }

  private fun shouldRetryM3uPreflightFailure(error: M3UParseResult.Error): Boolean {
    val message = error.message.lowercase()
    return message.contains("timeout") || message.contains("timed out") ||
      message == "failed to load playlist" || message == "failed to read playlist" ||
      message.startsWith("http error: 5")
  }

  /**
   * Restores video decoding when returning from background playback.
   */
  private fun enableVideoAfterBackground() {
    val restorePending = isInBackgroundPlayback || lastVid > 0
    if (!restorePending) return
    if (!MediaPlaybackService.activityForeground || isDeviceScreenOffOrLocked()) {
      Log.d(TAG, "Deferring video restoration until the player Activity is foreground and unlocked")
      return
    }
    if (!player.isSurfaceReady) {
      Log.d(TAG, "Deferring video restoration until the playback surface is ready")
      return
    }
    if (PlaybackSession.state.value.phase !in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND)) {
      Log.d(TAG, "Deferring video restoration until the current media load is ready")
      return
    }
    val currentMediaId = PlaybackSession.state.value.currentItem?.stableId
    if (lastVid > 0 && !PlayerLifecyclePolicy.shouldRestoreVideoTrack(lastVidMediaId, currentMediaId)) {
      Log.w(TAG, "Discarding saved video track because the active media item changed")
      lastVid = -1
      lastVidMediaId = null
      pendingVideoTrackRestoreAfterRebuild = false
      isInBackgroundPlayback = false
      return
    }

    val wereInBackground = isInBackgroundPlayback
    isInBackgroundPlayback = false

    if (wereInBackground && lastVid > 0) {
      if (!viewModel.isAudioOnly.value && !isCurrentMediaKnownAudio()) {
        Log.d(TAG, "Restoring video after background playback (vid: $lastVid)")
        PlaybackSession.setPropertyInt("vid", lastVid)
      } else {
        Log.d(TAG, "Skipping video track restoration because media is in audio-only mode")
      }
      lastVid = -1
    }
    lastVidMediaId = null
    pendingVideoTrackRestoreAfterRebuild = false
  }

  private fun currentPlaybackIsAudioMedia(): Boolean =
    viewModel.isAudioOnly.value || isCurrentMediaKnownAudio() || isKnownAudioLaunch(intent)

  private fun captureForegroundResumePosition() {
    if (isNativeEngineActive()) {
      pendingNativeForegroundPlayIntent = nativeEngineOrNull()?.currentPlayer?.let { player ->
        if (player.playbackState == androidx.media3.common.Player.STATE_ENDED) null else player.playWhenReady
      }
    }
    if (!PlayerLifecyclePolicy.shouldCaptureForegroundResumePosition(currentPlaybackIsAudioMedia())) return
    val live =
      if (isNativeEngineActive()) nativePlaybackPositionSeconds()
      else PlaybackSession.getPropertyDouble("time-pos")
    PlayerLifecyclePolicy.resumePositionSeconds(live)?.let { pendingForegroundResumePositionSeconds = it }
  }

  private fun restoreForegroundResumePositionIfNeeded() {
    val captured = PlayerLifecyclePolicy.resumePositionSeconds(pendingForegroundResumePositionSeconds)
    if (currentPlaybackIsAudioMedia() || isFinishing || isDestroyed || !ownsPlaybackSession()) return
    val seconds =
      PlayerLifecyclePolicy.foregroundRecoveryPositionSeconds(
        livePositionSeconds = currentForegroundRecoveryPositionSeconds(),
        capturedSnapshotSeconds = captured,
      ) ?: return
    if (isNativeEngineActive()) {
      nativeEngineOrNull()?.seekTo((seconds * 1000.0).toLong())
    } else {
      if (!player.isSurfaceReady) return
      PlaybackSession.setPropertyDouble("time-pos", seconds)
    }
    pendingForegroundResumePositionSeconds = null
  }

  companion object {
    private val JELLYFIN_REPORT_SCOPE = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val MPV_ASSET_PREPARATION_LOCK = Any()
    private const val MPV_ASSET_PREPARATION_WAIT_TIMEOUT_MS = 5_000L
    private const val WATCH_STATS_TICK_SECONDS = 15L
    private const val WATCH_STATS_TICK_MS = WATCH_STATS_TICK_SECONDS * 1000L
    private const val PERIODIC_CHECKPOINT_MIN_DELTA_SECONDS = 5
    @Volatile
    private var activeNativeCloseActivity: WeakReference<PlayerActivity>? = null

    internal fun pauseNativePlaybackForClosedSession(generation: Long, currentItem: PlaybackItem): Boolean =
      activeNativeCloseActivity?.get()?.pauseNativePlaybackForClosedSessionIfCurrent(generation, currentItem) == true

    internal fun stopNativePlaybackForClosedSession(generation: Long, currentItem: PlaybackItem): Boolean =
      activeNativeCloseActivity?.get()?.stopNativePlaybackForClosedSessionIfCurrent(generation, currentItem) == true

    /**
     * Intent action used to return playback result data to the calling activity.
     */
    private const val RESULT_INTENT = "app.infinity.mpvz.ui.player.PlayerActivity.result"
    private const val STATE_INTERPOLATION_POSITION = "interpolation_restart_position"
    private const val STATE_INTERPOLATION_PAUSED = "interpolation_restart_paused"
    private const val STATE_INTERPOLATION_MEDIA_ID = "interpolation_restart_media_id"
    private const val STATE_INTERPOLATION_ENGINE = "interpolation_restart_engine"

    /**
     * Constant for "brightness not set".
     */
    private const val BRIGHTNESS_NOT_SET = -1f

    /**
     * Constant used when playback position is not set.
     */
    private const val POSITION_NOT_SET = 0

    /**
     * Maximum volume for MPV in percent.
     */
    private const val MAX_MPV_VOLUME = 100

    /**
     * Milliseconds-to-seconds conversion factor.
     */
    private const val MILLISECONDS_TO_SECONDS = 1000

    /**
     * Factor to divide subtitle and audio delays to convert from ms to seconds.
     */
    private const val DELAY_DIVISOR = 1000.0

    /**
     * Default playback speed (1.0 = normal).
     */
    private const val DEFAULT_PLAYBACK_SPEED = 1.0

    /**
     * Default subtitle speed (1.0 = normal).
     */
    private const val DEFAULT_SUB_SPEED = 1.0

    /** Local opens should finish quickly; this only catches a native load that stopped making progress. */
    private const val LOCAL_PLAYBACK_LOAD_TIMEOUT_MS = 20_000L

    /** Remote/proxied media gets enough time for authentication, connection and manifest resolution. */
    private const val NETWORK_PLAYBACK_LOAD_TIMEOUT_MS = 60_000L

    private const val M3U_PREFLIGHT_TIMEOUT_MS = 4_000L
    private const val RADIO_PROBE_BUDGET_MS = 2_000L
    private const val PLAYBACK_LOAD_RETRY_DELAY_MS = 200L
    private const val PLAYBACK_LOAD_ERROR_SETTLE_MS = 300L
    private const val MAX_PLAYBACK_LOAD_RETRIES = 1
    private const val DEFERRED_MPV_ASSET_SYNC_DELAY_MS = 5_000L
    private const val MPV_ASSET_SYNC_PREFERENCES = "mpv_asset_sync"
    private const val USER_MPV_ASSET_SELECTION = "user_mpv_asset_selection_v1"
    private const val USER_MPV_ASSET_SCRIPTS = "user_mpv_asset_scripts_v1"
    private const val VIDEO_SESSION_INTENT_REQUEST_CODE = 1200
    private const val AUDIO_SESSION_INTENT_REQUEST_CODE = 1201

    /**
     * General tag for logging from PlayerActivity.
     */
    const val TAG = "Mpv∞"

    const val EXTRA_PREPARED_PLAYBACK_QUEUE = "prepared_playback_queue"
    const val EXTRA_START_MINIMIZED = "start_minimized"
    const val EXTRA_PREPARED_PLAYBACK_TOKEN = "prepared_playback_token"
    const val EXTRA_VIDEO_WIDTH = "video_width"
    const val EXTRA_VIDEO_HEIGHT = "video_height"
    private const val STATE_PLAYLIST_INDEX = "player_state_playlist_index"
    private const val STATE_PLAYLIST_STABLE_ID = "player_state_playlist_stable_id"
    private const val STATE_PLAYLIST_ORIGINAL_URI = "player_state_playlist_original_uri"
  }

  private fun isBackgroundPlaybackEnabledForInitialMedia(): Boolean {
    val reattachingExistingSession =
      reusingPlaybackSessionOnLaunch ||
        intent.action == MediaPlaybackService.ACTION_OPEN_PLAYER ||
        hasAttachableAudioSession(intent)
    if (reattachingExistingSession) return isBackgroundPlaybackEnabled()

    val initialMediaIsAudio = restoredAudioPlaybackSnapshot != null || isKnownAudioLaunch(intent)
    return if (initialMediaIsAudio) {
      audioPreferences.audioBackgroundPlayback.get()
    } else {
      audioPreferences.backgroundPlayback.get()
    }
  }
}

private class StartupTiming(private val scope: String) {
  private val startedAtNanos = android.os.SystemClock.elapsedRealtimeNanos()
  private var lastMarkNanos = startedAtNanos

  fun mark(phase: String) {
    val nowNanos = android.os.SystemClock.elapsedRealtimeNanos()
    val phaseMs = (nowNanos - lastMarkNanos) / 1_000_000.0
    val totalMs = (nowNanos - startedAtNanos) / 1_000_000.0
    Log.i(
      STARTUP_TIMING_TAG,
      "$scope phase=$phase phase_ms=${formatMs(phaseMs)} total_ms=${formatMs(totalMs)}",
    )
    lastMarkNanos = nowNanos
  }

  private fun formatMs(value: Double): String = String.format(Locale.US, "%.2f", value)

  companion object {
    private const val STARTUP_TIMING_TAG = "Mpv∞-StartupTiming"
  }
}
