/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import app.infinity.mpvz.data.network.proxy.HlsStreamingProxy
import java.io.File
import app.infinity.mpvz.data.network.proxy.DirectLinkProxy
import app.infinity.mpvz.data.network.proxy.NetworkStreamingProxy
import app.infinity.mpvz.domain.archive.ZipArchiveMedia
import app.infinity.mpvz.domain.network.NetworkPlaybackUri
import app.infinity.mpvz.preferences.DecoderPreferences
import app.infinity.mpvz.preferences.MpvConfigOverridePolicy
import app.infinity.mpvz.utils.media.BoundedProviderIo
import app.infinity.mpvz.utils.media.RadioStreamProbe
import `is`.xyz.mpv.MPVLib
import `is`.xyz.mpv.MPVNode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import org.koin.core.context.GlobalContext
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

data class LoadedPlaybackTarget(
  val playableUri: String,
  val item: PlaybackItem,
)

data class PlaybackSessionState(
  val phase: PlaybackPhase = PlaybackPhase.UNINITIALIZED,
  val generation: Long = 0L,
  val activeGeneration: Long = 0L,
  val surfaceAttached: Boolean = false,
  val paused: Boolean = true,
  val currentItem: PlaybackItem? = null,
  val loadedPlaybackTarget: LoadedPlaybackTarget? = null,
  val error: String? = null,
)

data class PlaybackPositionRestoreOverride(
  val positionSeconds: Double?,
  val paused: Boolean,
)

internal data class PlaybackResumePositionCapture(
  val positionSeconds: Double,
  val isKnown: Boolean,
)

internal data class PlaybackResumeStateCapture(
  val queueState: PlaybackQueueState,
  val sessionState: PlaybackSessionState,
  val position: PlaybackResumePositionCapture,
  val paused: Boolean,
)

internal fun resumePositionPhaseForSnapshot(
  phase: PlaybackPhase,
  loadedItemMatchesQueue: Boolean,
): PlaybackPhase =
  if (!loadedItemMatchesQueue && phase in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND)) {
    PlaybackPhase.LOADING
  } else {
    phase
  }

internal fun selectResumePositionForSnapshot(
  phase: PlaybackPhase,
  pendingRestoreSeconds: Double?,
  nativePositionSeconds: Double?,
  fallbackSeconds: Double,
): PlaybackResumePositionCapture {
  if (phase == PlaybackPhase.LOADING) {
    val pending = pendingRestoreSeconds?.takeIf { it.isFinite() && it >= 0.0 }
    return PlaybackResumePositionCapture(pending ?: 0.0, pending != null)
  }
  val nativePosition = nativePositionSeconds?.takeIf { it.isFinite() && it >= 0.0 }
  if (nativePosition != null) return PlaybackResumePositionCapture(nativePosition, isKnown = true)
  val fallback = fallbackSeconds.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
  return PlaybackResumePositionCapture(fallback, isKnown = false)
}

/** A native-backed property that remains safe to access before the libmpv core exists. */
class PlaybackProperty<T> internal constructor(
  internal val format: Int,
  private val reader: (String) -> T?,
) {
  private val states = ConcurrentHashMap<String, MutableStateFlow<T?>>()

  operator fun get(property: String): StateFlow<T?> {
    val candidate = MutableStateFlow<T?>(null)
    val existing = states.putIfAbsent(property, candidate)
    val state = existing ?: candidate
    if (existing == null) {
      PlaybackSession.observeProperty(property, format)
      state.value = reader(property)
    }
    return state.asStateFlow()
  }

  internal fun emit(
    property: String,
    value: T?,
  ) {
    states[property]?.value = value
  }

  internal fun clearMediaMetadata() {
    states.forEach { (property, state) ->
      if (property == "media-title" || property.startsWith("metadata/")) state.value = null
    }
  }

  internal fun reobserve() {
    states.forEach { (property, state) ->
      PlaybackSession.observeProperty(property, format)
      state.value = reader(property)
    }
  }
}

/**
 * The one process-wide owner of libmpv playback state.
 *
 * Android screens and the playback service may observe or control this object, but none of them
 * owns the native core. This makes rotation, PiP, background playback, and notification re-entry
 * attachment changes instead of competing create/destroy cycles.
 */
@Suppress("TooManyFunctions")
object PlaybackSession : MPVLib.EventObserver {
  private const val TAG = "PlaybackSession"
  private val archiveDescriptorReleaser = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  /** ZIP entry opened ahead of the lock; consumed by the next [resolvePlayableUri] for that item. */
  @Volatile private var pendingPreparedEntry: PreparedArchiveEntry? = null
  private const val SEEK_AUDIO_RESTORE_DELAY_MS = 60L
  private const val SEEK_AUDIO_FALLBACK_RESTORE_MS = 750L
  private const val PLAYBACK_TRANSITION_AUDIO_RESTORE_DELAY_MS = 180L
  private const val AMBIENT_SHADER_PREFIX = "ambient_"
  private const val AMBIENT_SHADER_SUFFIX = ".glsl"
  private const val AMBIENT_SCALE_EPSILON = 0.000001
  private const val ARCHIVE_DESCRIPTOR_LINGER_MS = 5_000L

  /** Upper bound on opening a ZIP entry before the session lock, so a stalled provider cannot hang the UI. */
  private const val ARCHIVE_OPEN_TIMEOUT_MS = 5_000L
  private val TIMELINE_PROPERTIES =
    setOf(
      "time-pos",
      "duration",
      "playback-time",
      "playtime-remaining",
      "time-remaining",
      "percent-pos",
    )

  private enum class EndFileReason {
    EOF,
    STOP,
    QUIT,
    ERROR,
    REDIRECT,
    UNKNOWN,
  }

  private data class NetworkStreamRegistration(
    val proxy: NetworkStreamingProxy? = null,
    val hlsProxy: HlsStreamingProxy? = null,
    val directLinkProxy: DirectLinkProxy? = null,
    val streamId: String,
    val archiveDescriptor: android.os.ParcelFileDescriptor? = null,
  )

  private data class ResolvedPlayable(
    val uri: String,
    val registration: NetworkStreamRegistration? = null,
    val ownedFd: Int? = null,
  ) {
    fun closeUnconsumedFd() {
      ownedFd?.let { fd -> runCatching { android.os.ParcelFileDescriptor.adoptFd(fd).close() } }
    }
  }

  private data class PreparedArchiveEntry(
    val playableUri: String,
    val resolved: ResolvedPlayable,
  )

  private data class ResolvedLoadTransaction(
    val performCommit: () -> Long,
    val finish: (Long) -> Long,
    val cleanupOnFailure: () -> Unit,
  )

  /**
   * Video decoding is intentionally disabled while Android has no render surface. Keep the track
   * id process-wide so Activity recreation (for example notification re-entry) cannot lose it.
   */
  private data class SuspendedVideoTrack(
    val id: Int,
    val generation: Long,
  )

  private data class RecoverableVideoTrack(
    val id: Int,
    val generation: Long,
  )

  private val nativeLock = ReentrantLock(true)
  /** Serializes create/init/destroy, but is never held by native callbacks. */
  private val nativeLifecycleLock = ReentrantLock(true)
  private val nativeCallbackGate = NativeCallbackGate()
  @Volatile private var retiringCore = false
  /** Serializes the authorized MPV reconfiguration transaction without holding nativeLock.
   * JNI callbacks may be dispatched to the main executor while create/init/load runs. */
  private val observers = CopyOnWriteArraySet<MPVLib.EventObserver>()
  // Station headers are not native properties: retain them for late UI/service subscribers.
  private val _radioHeaders = MutableStateFlow<Pair<String, RadioStreamProbe.Metadata>?>(null)
  val radioHeaders = _radioHeaders.asStateFlow()
  // One bounded probe belongs to the current station only.  It is deliberately
  // separate from libmpv's live request: never create a second endless stream.
  private val radioProbeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private var radioProbeJob: Job? = null

  private val _state = MutableStateFlow(PlaybackSessionState())
  private val _queue = MutableStateFlow(PlaybackQueueState())
  private val streamSequence = AtomicLong()
  private val observedProperties = mutableSetOf<Pair<String, Int>>()
  private val seekAudioGuardHandler = Handler(Looper.getMainLooper())
  private val playbackTransitionAudioGuardHandler = Handler(Looper.getMainLooper())

  val state: StateFlow<PlaybackSessionState> = _state.asStateFlow()
  val queue: StateFlow<PlaybackQueueState> = _queue.asStateFlow()
  private val _effectiveLinearHdrAvailable = MutableStateFlow<Boolean?>(null)
  val effectiveLinearHdrAvailable: StateFlow<Boolean?> = _effectiveLinearHdrAvailable.asStateFlow()

  /** Reports whether the active mpv core can use native gpu-next/Vulkan HDR output. */
  fun reportEffectiveLinearHdrAvailable(available: Boolean?) {
    _effectiveLinearHdrAvailable.value = available
  }

  @Volatile
  private var initialized = false
  @Volatile
  private var activeSurfaceFrameRateHintHz: Double? = null
  @Volatile private var activeDisplayResampleSession = false
  @Volatile private var activeDisplayResampleSurfaceHintFollowsDisplay = false
  @Volatile private var nativeCoreReady = false
  private var applicationContext: Context? = null
  private var desiredVideoOutput = "gpu"
  private var activeCoreConfigurationKey: String? = null
  private var attachedSurfaceOwner: Any? = null
  private var activeNetworkStream: NetworkStreamRegistration? = null
  private var retainedHandoffStream: NetworkStreamRegistration? = null
  private val auxiliaryNetworkStreams = linkedMapOf<String, NetworkStreamRegistration>()
  private var suspendedVideoTrack: SuspendedVideoTrack? = null
  @Volatile private var lastSelectedVideoTrackForRecovery: RecoverableVideoTrack? = null
  private var deferredVideoSelectionGeneration: Long? = null
  private var pendingStopClearQueue = false
  private var desiredPaused = true
  private var loadedGeneration = 0L
  private var interpolationRestartLoadFence: MpvRestartLoadFence? = null
  private var loadedPlaybackItem: PlaybackItem? = null
  private var loadedAudiobookEnded = false
  private var loadedAudiobookDurationMs = 0L
  private var speedBeforeAudiobook: Float? = null
  private var defaultUserAgent: String? = null
  private var pendingPositionRestoreGeneration = 0L
  private var pendingPositionRestoreOverride: Pair<Long, PlaybackPositionRestoreOverride>? = null
  private var initialPositionGeneration = 0L
  private var seekAudioGuardToken = 0L
  private var seekAudioGuardPreviousMute: Boolean? = null
  private var playbackTransitionAudioGuardToken = 0L
  private var playbackTransitionAudioGuardPreviousMute: Boolean? = null
  private var playbackTransitionAudioGuardCanRestore = false
  private var mutedForTeardown = false
  private val activeAmbientShaderPaths = linkedSetOf<String>()
  private var desiredAmbientScaleX = 1.0
  private var desiredAmbientScaleY = 1.0

  private fun retireCoreForLifecycleChange() {
    val wasInitialized = nativeLock.withLock {
      if (!initialized && !nativeCoreReady) return@withLock false
      retiringCore = true
      initialized = false
      nativeCoreReady = false
      updateState { it.copy(phase = PlaybackPhase.STOPPING, surfaceAttached = false, paused = true) }
      true
    }
    if (!wasInitialized) return
    // No callback admitted before this point may outlive destruction. Drain outside nativeLock:
    // an admitted callback can itself need nativeLock to finish.
    nativeCallbackGate.closeAndDrain()
    runCatching { MPVLib.removeObserver(this) }
    runCatching { MPVLib.setPropertyBoolean("mute", true) }
    runCatching { MPVLib.setPropertyBoolean("pause", true) }
    runCatching { MPVLib.detachSurface() }
    runCatching { MPVLib.destroy() }
      .onFailure { error -> Log.e(TAG, "Failed to retire libmpv", error) }
    val active: NetworkStreamRegistration?
    val auxiliary: List<NetworkStreamRegistration>
    val retained: NetworkStreamRegistration?
    nativeLock.withLock {
      active = activeNetworkStream
      auxiliary = auxiliaryNetworkStreams.values.toList()
      retained = retainedHandoffStream
      activeNetworkStream = null
      auxiliaryNetworkStreams.clear()
      retainedHandoffStream = null
      // Observers belong to the process-wide session, not to a native core. Keep the
      // service and Activity registrations alive across replacement; each Activity
      // explicitly rebinds its Main-thread callback epoch before issuing loadfile.
      observedProperties.clear()
      _effectiveLinearHdrAvailable.value = null
      activeCoreConfigurationKey = null
      activeSurfaceFrameRateHintHz = null
      activeDisplayResampleSession = false
      activeDisplayResampleSurfaceHintFollowsDisplay = false
      attachedSurfaceOwner = null
      loadedPlaybackItem = null
      loadedAudiobookEnded = false
      loadedAudiobookDurationMs = 0L
      suspendedVideoTrack = null
      lastSelectedVideoTrackForRecovery = null
      deferredVideoSelectionGeneration = null
      desiredPaused = true
      loadedGeneration = 0L
      defaultUserAgent = null
      pendingPositionRestoreGeneration = 0L
      pendingPositionRestoreOverride = null
      initialPositionGeneration = 0L
      pendingStopClearQueue = false
      clearSeekAudioGuardLocked(restoreMute = false)
      clearPlaybackTransitionAudioGuardLocked(restoreMute = false)
      mutedForTeardown = false
      resetAmbientShaderTrackingLocked()
      clearTimelinePropertiesLocked()
      updateState { PlaybackSessionState(phase = PlaybackPhase.UNINITIALIZED, generation = PlaybackGenerationPolicy.next(it.generation)) }
    }
    active?.let(::releaseNetworkStream)
    auxiliary.forEach(::releaseNetworkStream)
    retained?.let(::releaseNetworkStream)
  }

  val isInitialized: Boolean
    get() = initialized

  fun surfaceFrameRateHintHz(): Double? = activeSurfaceFrameRateHintHz

  fun setSurfaceFrameRateHintHz(frameRateHz: Double?) {
    activeSurfaceFrameRateHintHz = frameRateHz?.takeIf { it.isFinite() && it > 0.0 }
  }

  fun displayResampleSessionActive(): Boolean = activeDisplayResampleSession

  fun displayResampleSurfaceHintFollowsDisplay(): Boolean =
    activeDisplayResampleSurfaceHintFollowsDisplay

  fun setDisplayResampleSessionState(active: Boolean, surfaceHintFollowsDisplay: Boolean) {
    activeDisplayResampleSession = active
    activeDisplayResampleSurfaceHintFollowsDisplay = active && surfaceHintFollowsDisplay
  }

  fun invalidateCoreConfiguration() {
    nativeLock.withLock { activeCoreConfigurationKey = null }
  }

  val propInt = PlaybackProperty(MPVLib.MpvFormat.MPV_FORMAT_INT64, ::getPropertyInt)
  val propLong = PlaybackProperty(MPVLib.MpvFormat.MPV_FORMAT_INT64) { property -> getPropertyInt(property)?.toLong() }
  val propBoolean = PlaybackProperty(MPVLib.MpvFormat.MPV_FORMAT_FLAG, ::getPropertyBoolean)
  val propDouble = PlaybackProperty(MPVLib.MpvFormat.MPV_FORMAT_DOUBLE, ::getPropertyDouble)
  val propFloat = PlaybackProperty(MPVLib.MpvFormat.MPV_FORMAT_DOUBLE, ::getPropertyFloat)
  val propString = PlaybackProperty(MPVLib.MpvFormat.MPV_FORMAT_STRING, ::getPropertyString)
  val propNode = PlaybackProperty(MPVLib.MpvFormat.MPV_FORMAT_NODE, ::getPropertyNode)

  data class DurationSample(
    val generation: Long,
    val stableId: String,
    val originalUri: String,
    val durationSeconds: Double?,
  )

  private val mutableDurationSamples =
    MutableSharedFlow<DurationSample>(replay = 1, extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
  val durationSamples: SharedFlow<DurationSample> = mutableDurationSamples.asSharedFlow()

  private fun publishDurationSample(durationSeconds: Double?) = nativeLock.withLock {
    publishDurationSampleLocked(durationSeconds)
  }

  private fun publishDurationSampleLocked(durationSeconds: Double?) {
    val state = _state.value
    val loaded = loadedPlaybackItem ?: return
    val selected = _queue.value.currentItem
    if (!PlaybackDurationPolicy.isCurrentLoadedItem(
        loadedGeneration = loadedGeneration,
        loadedStableId = loaded.stableId,
        loadedOriginalUri = loaded.originalUri,
        stateGeneration = state.generation,
        stateStableId = state.currentItem?.stableId,
        stateOriginalUri = state.currentItem?.originalUri,
        selectedStableId = selected?.stableId,
        selectedOriginalUri = selected?.originalUri,
      )
    ) return
    mutableDurationSamples.tryEmit(DurationSample(loadedGeneration, loaded.stableId, loaded.originalUri, durationSeconds))
  }

  data class BackgroundVideoTrackSelection(val mediaId: String, val trackId: Int)

  /** Capture a track only when MPV's loaded path still belongs to the selected queue item. */
  fun captureBackgroundVideoTrackSelection(): BackgroundVideoTrackSelection? =
    nativeLock.withLock {
      if (!initialized || retiringCore) return null
      val item = queue.value.currentItem ?: return null
      val loadedPath = runCatching { MPVLib.getPropertyString("path") }.getOrNull()?.takeIf { it.isNotBlank() }
        ?: return null
      fun normalized(source: String) = source.trim().removePrefix("file://").removePrefix("file:").trimEnd('/')
      val matchesLoadedItem =
        listOfNotNull(item.originalUri, item.playableUri)
          .any { source -> source == loadedPath || normalized(source) == normalized(loadedPath) }
      if (!matchesLoadedItem) return null
      val trackId = runCatching { MPVLib.getPropertyInt("vid") }.getOrNull()?.takeIf { it > 0 } ?: return null
      BackgroundVideoTrackSelection(item.stableId, trackId)
    }

  /** Returns true when this call created the core, false when it was already alive. */
  /** Native lifecycle entry point. Callers must dispatch this function off Main. */
  fun initialize(
    context: Context,
    configDir: String,
    cacheDir: String,
    coreConfigurationKey: String,
    initOptions: () -> Unit,
    postInitOptions: () -> Unit,
    observeProperties: () -> Unit,
    ownerIsActive: () -> Boolean = { true },
  ): Result<Boolean> = runCatching {
    fun ensureOwnerActive() {
      if (!ownerIsActive()) throw CancellationException("Playback owner changed during MPV initialization")
    }

    ensureOwnerActive()
    nativeLifecycleLock.lock()
    try {
      ensureOwnerActive()
      val reuse = nativeLock.withLock {
        initialized && activeCoreConfigurationKey == coreConfigurationKey && !retiringCore
      }
      if (reuse) {
        ensureOwnerActive()
        return@runCatching false
      }
      ensureOwnerActive()
      retireCoreForLifecycleChange()
      nativeCallbackGate.closeAndDrain()
      nativeLock.withLock {
        applicationContext = context.applicationContext
        // Retirement has finished. The new lifecycle owner must be allowed to write
        // pre-init renderer/hwdec/Flow options; other threads remain blocked by
        // INITIALIZING + initialized=false and the callback gate stays closed.
        retiringCore = false
        nativeCoreReady = false
        activeSurfaceFrameRateHintHz = null
        activeDisplayResampleSession = false
        activeDisplayResampleSurfaceHintFollowsDisplay = false
        observedProperties.clear()
        suspendedVideoTrack = null
        lastSelectedVideoTrackForRecovery = null
        deferredVideoSelectionGeneration = null
        pendingStopClearQueue = false
        desiredPaused = true
        loadedGeneration = 0L
        defaultUserAgent = null
        pendingPositionRestoreGeneration = 0L
        pendingPositionRestoreOverride = null
        initialPositionGeneration = 0L
        clearSeekAudioGuardLocked(restoreMute = false)
        clearPlaybackTransitionAudioGuardLocked(restoreMute = false)
        mutedForTeardown = false
        resetAmbientShaderTrackingLocked()
        updateState { it.copy(phase = PlaybackPhase.INITIALIZING, error = null) }
      }
      try {
        ensureOwnerActive()
        MPVLib.create(context.applicationContext)
        ensureOwnerActive()
        MPVLib.setOptionString("config", "yes")
        MPVLib.setOptionString("config-dir", configDir)
        MPVLib.setOptionString("gpu-shader-cache-dir", cacheDir)
        MPVLib.setOptionString("icc-cache-dir", cacheDir)
        initOptions()
        ensureOwnerActive()
        MPVLib.init()
        ensureOwnerActive()
        nativeLock.withLock { nativeCoreReady = true }
        val userAgent = MPVLib.getPropertyString("user-agent")
        postInitOptions()
        ensureOwnerActive()
        MPVLib.setOptionString("force-window", "no")
        MPVLib.setOptionString("idle", "yes")
        ensureOwnerActive()
        nativeCallbackGate.open()
        ensureOwnerActive()
        MPVLib.addObserver(this)
        // These calls issue JNI property observations and can synchronously produce callbacks;
        // never execute them while nativeLock is held.
        reobserveTrackedProperties()
        ensureOwnerActive()
        observeProperties()
        ensureOwnerActive()
        nativeLock.withLock {
          // Publish only after the owner has completed observer setup; after this point,
          // cancellation must not roll back a core already visible to playback callers.
          ensureOwnerActive()
          defaultUserAgent = userAgent
          initialized = true
          retiringCore = false
          activeCoreConfigurationKey = coreConfigurationKey
          updateState { it.copy(phase = PlaybackPhase.IDLE, paused = true, error = null) }
          MpvFlowLogConfig.currentMessageLevelOption()?.let { policy ->
            setIntegrationOptionString("msg-level", policy)
          }
        }
        true
      } catch (error: Throwable) {
        nativeLock.withLock {
          retiringCore = true
          initialized = false
          nativeCoreReady = false
        }
        nativeCallbackGate.closeAndDrain()
        runCatching { MPVLib.removeObserver(this) }
        runCatching { MPVLib.destroy() }
        nativeLock.withLock {
          initialized = false
          nativeCoreReady = false
          retiringCore = false
          activeCoreConfigurationKey = null
          _effectiveLinearHdrAvailable.value = null
          activeSurfaceFrameRateHintHz = null
          activeDisplayResampleSession = false
          activeDisplayResampleSurfaceHintFollowsDisplay = false
          attachedSurfaceOwner = null
          loadedPlaybackItem = null
          clearTimelinePropertiesLocked()
          updateState {
            it.copy(
              phase = PlaybackPhase.ERROR,
              loadedPlaybackTarget = null,
              error = error.message ?: error.javaClass.simpleName,
            )
          }
        }
        throw error
      }
    } finally {
      nativeLifecycleLock.unlock()
    }
  }

  fun bindSurface(
    surface: Surface,
    width: Int? = null,
    height: Int? = null,
    owner: Any,
    ownerIsActive: () -> Boolean = { true },
  ): Boolean =
    withCore(default = false) {
      if (!ownerIsActive() || !surface.isValid) return@withCore false

      // Surface ownership is a renderer concern only. Full player, mini player, PiP and Activity
      // recreation all hand the same live media session between Android Surfaces. Never change
      // `vid` during that handoff or mpv can discard cached packets and refetch normal HTTP data.
      if (_state.value.surfaceAttached && attachedSurfaceOwner !== owner) {
        detachRendererSurfaceLocked()
      }
      MPVLib.attachSurface(surface)
      width?.takeIf { it > 0 }?.let { resolvedWidth ->
        height?.takeIf { it > 0 }?.let { resolvedHeight ->
          MPVLib.setPropertyString("android-surface-size", "${resolvedWidth}x$resolvedHeight")
        }
      }
      MPVLib.setOptionString("force-window", "yes")
      MPVLib.setPropertyString("vo", desiredVideoOutput)
      attachedSurfaceOwner = owner
      updateState { it.copy(surfaceAttached = true) }
      restoreSuspendedVideoTrackLocked()
      if (deferredVideoSelectionGeneration == _state.value.generation) {
        MPVLib.setPropertyString("vid", "auto")
        deferredVideoSelectionGeneration = null
      }
      true
    }

  fun resizeSurface(
    width: Int,
    height: Int,
    owner: Any,
  ): Boolean =
    withCore(default = false) {
      if (width <= 0 || height <= 0 || attachedSurfaceOwner !== owner || !_state.value.surfaceAttached) {
        return@withCore false
      }
      MPVLib.setPropertyString("android-surface-size", "${width}x$height")
      true
    }

  fun unbindSurface(owner: Any): Boolean =
    withCore(default = false) {
      if (attachedSurfaceOwner !== owner || !_state.value.surfaceAttached) return@withCore false
      if (_state.value.phase == PlaybackPhase.LOADING) {
        deferredVideoSelectionGeneration = _state.value.generation
        runCatching { MPVLib.setPropertyString("vid", "no") }
      } else {
        suspendVideoTrackForSurfaceLossLocked()
      }
      detachRendererSurfaceLocked()
      true
    }

  /**
   * Detaches only Android's renderer resources. Surface transitions are not media lifecycle events:
   * they must not change video-track selection or disturb the live demuxer/cache.
   */
  private fun detachRendererSurfaceLocked() {
    runCatching { MPVLib.setPropertyString("vo", "null") }
    runCatching { MPVLib.setOptionString("force-window", "no") }
    runCatching { MPVLib.detachSurface() }
    attachedSurfaceOwner = null
    updateState { it.copy(surfaceAttached = false) }
  }

  fun setVideoOutput(videoOutput: String): Int {
    desiredVideoOutput = videoOutput
    return withCore(-1, allowInitializing = true) {
      MPVLib.setOptionString("vo", videoOutput)
    }
  }

  fun markBackground() {
    updateState { current ->
      if (current.phase == PlaybackPhase.READY) current.copy(phase = PlaybackPhase.BACKGROUND) else current
    }
  }

  fun markForeground() {
    withCore(Unit) {
      updateState { current ->
        if (current.phase == PlaybackPhase.BACKGROUND) current.copy(phase = PlaybackPhase.READY) else current
      }
      restoreSuspendedVideoTrackLocked()
    }
  }

  /** Stop playback while keeping the app-scoped core ready for a later screen attachment. */
  fun stop(clearQueue: Boolean = true) {
    withCore(Unit) {
      val previousPhase = _state.value.phase
      if (previousPhase == PlaybackPhase.STOPPING) {
        pendingStopClearQueue = pendingStopClearQueue || clearQueue
        return@withCore
      }

      AudiobookPlayback.capture()
      loadedPlaybackItem = null

      val nextGeneration = PlaybackGenerationPolicy.next(_state.value.generation)
      suspendedVideoTrack = null
      deferredVideoSelectionGeneration = null
      desiredPaused = true
      loadedGeneration = 0L
      pendingPositionRestoreGeneration = 0L
      pendingPositionRestoreOverride = null
      initialPositionGeneration = 0L

      // Ambient shaders contain dimensions and scale baked for one video. Never leave them attached
      // to the process-wide core after playback ends, even if the Activity/ViewModel that created
      // them has already gone away.
      clearAmbientShadersLocked(resetDesired = true)

      // Stop/quit must silence the native audio output before its decoder/output queues are torn
      // down. Restoring a seek guard's mute state before stop previously let a short buffered tail
      // escape after the Activity had already disappeared.
      beginPlaybackTransitionAudioGuardLocked(canRestore = false)
      clearSeekAudioGuardLocked(restoreMute = false)
      runCatching { MPVLib.setPropertyBoolean("pause", true) }
      pendingStopClearQueue = clearQueue
      updateState {
        it.copy(
          phase = PlaybackPhase.STOPPING,
          generation = nextGeneration,
          activeGeneration = nextGeneration,
          paused = true,
          error = null,
        )
      }
      propBoolean.emit("pause", true)
      clearTimelinePropertiesLocked()

      if (previousPhase !in setOf(PlaybackPhase.LOADING, PlaybackPhase.READY, PlaybackPhase.BACKGROUND)) {
        finalizeStopLocked()
      } else {
        runCatching { MPVLib.command("stop") }
          .onFailure { error ->
            Log.e(TAG, "Failed to stop libmpv playback", error)
            finalizeStopLocked()
          }
      }
    }
  }

  /** Stop only the still-current failed handoff while holding the session lock across cleanup. */
  internal fun stopIfCurrentIdentity(
    expected: PlayerLifecyclePolicy.FailedForegroundPromotionIdentity,
    beforeStop: () -> Unit,
  ): Boolean =
    nativeLock.withLock {
      val currentState = _state.value
      val item = currentState.currentItem ?: return@withLock false
      if (currentState.generation != expected.generation ||
        item.stableId != expected.stableId ||
        item.originalUri != expected.originalUri ||
        item.torrentFileIndex != expected.torrentFileIndex
      ) {
        return@withLock false
      }

      beforeStop()
      stop(clearQueue = false)
      true
    }

  suspend fun awaitStopCompletion(timeoutMillis: Long = 3_000L): Boolean {
    if (_state.value.phase != PlaybackPhase.STOPPING) return true
    return withTimeoutOrNull(timeoutMillis) {
      state.first { it.phase != PlaybackPhase.STOPPING }
    } != null
  }

  private fun finalizeStopLocked() {
    if (pendingStopClearQueue) _queue.value = PlaybackQueueState()
    pendingStopClearQueue = false
    releaseActiveNetworkStreamLocked()
    releaseAuxiliaryNetworkStreamsLocked()
    retainedHandoffStream?.let(::releaseNetworkStream)
    retainedHandoffStream = null
    propString.clearMediaMetadata()
    runCatching { MPVLib.setPropertyString("force-media-title", "") }
    updateState {
      it.copy(
        phase = PlaybackPhase.IDLE,
        activeGeneration = 0L,
        paused = true,
        currentItem = _queue.value.currentItem,
        loadedPlaybackTarget = null,
        error = null,
      )
    }
    propBoolean.emit("pause", true)
    clearTimelinePropertiesLocked()
  }


  /**
    * Destroys a core that must not be reused, including process shutdown and an unrecoverable
    * initialization reset. Normal Activity launches reuse the process-wide core.
   */
  fun destroy() {
    nativeLifecycleLock.withLock { retireCoreForLifecycleChange() }
  }

  /**
   * Silence the audio output immediately without pausing/stopping playback or altering the
   * playback position.
   *
   * The deferred [onDestroy]/[cleanupMPV] teardown ([stop]) already mutes via the playback
   * transition audio guard, but it only runs after the Android Activity is actually destroyed —
   * leaving a window where the native audio buffer keeps playing after the user closes the player.
   * Calling this the instant the user initiates a close mutes the output synchronously so no
   * buffered tail escapes. It does not change `time-pos`, so the resume position captured in
   * `onDestroy` stays accurate. The guard armed here is never restored on this teardown path
   * ([stop] does not schedule a restore, and SHUTDOWN clears it with `restoreMute = false`),
   * so the output remains muted through destruction.
   */
  fun muteForTeardown() {
    withCore(Unit) {
      beginPlaybackTransitionAudioGuardLocked(canRestore = false)
      mutedForTeardown = true
    }
  }

  fun replaceQueue(
    items: List<PlaybackItem>,
    currentIndex: Int,
    isExplicitQueue: Boolean = false,
    isM3u: Boolean = false,
  ) {
    nativeLock.withLock {
      if (items.isNotEmpty() && _state.value.phase == PlaybackPhase.STOPPING) {
        // A newly accepted launch supersedes the old Activity's pending clear-queue request.
        pendingStopClearQueue = false
      }
      _queue.value = PlaybackQueueReducer.replace(_queue.value, items, currentIndex, isExplicitQueue, isM3u)
      updateState { it.copy(currentItem = _queue.value.currentItem) }
    }
  }

  fun clearQueue() {
    replaceQueue(emptyList(), -1)
  }

  /**
   * Attaches album art discovered after an item was queued (for example embedded artwork extracted
   * from a local file). Only fills items that still have no artwork so playlist, database and
   * launch artwork is never replaced.
   */
  fun updateItemArtwork(
    stableId: String,
    artworkUri: String,
  ): Boolean =
    nativeLock.withLock {
      val artwork = artworkUri.takeIf { it.isNotBlank() } ?: return@withLock false
      val queue = _queue.value
      var updated = false
      val items =
        queue.items.map { item ->
          if (item.stableId == stableId && item.artworkUri.isNullOrBlank()) {
            updated = true
            item.copy(artworkUri = artwork)
          } else {
            item
          }
        }
      if (!updated) return@withLock false
      val next = queue.copy(items = items)
      _queue.value = next
      updateState { it.copy(currentItem = next.currentItem) }
      true
    }

  /**
   * Publishes launch-time metadata (for example a probed HDR flag) onto the queue item it was
   * resolved for, so later renderer selection sees the same values as the active load.
   */
  fun updateCurrentQueueItemMetadata(
    expectedItem: PlaybackItem,
    replacement: PlaybackItem,
  ): Boolean =
    nativeLock.withLock {
      val queue = _queue.value
      val next = PlaybackQueueReducer.replaceCurrentItemIfUnchanged(queue, expectedItem, replacement)
      if (next === queue) return@withLock false
      _queue.value = next
      updateState { it.copy(currentItem = next.currentItem) }
      true
    }

  fun moveQueueItem(
    from: Int,
    to: Int,
  ): Boolean =
    nativeLock.withLock {
      val next = PlaybackQueueReducer.move(_queue.value, from, to) ?: return@withLock false
      _queue.value = next
      updateState { it.copy(currentItem = next.currentItem) }
      true
    }

  fun insertQueueItemsNext(items: List<PlaybackItem>): Boolean =
    nativeLock.withLock {
      val next = PlaybackQueueReducer.insertNext(_queue.value, items) ?: return@withLock false
      _queue.value = next
      updateState { it.copy(currentItem = next.currentItem) }
      true
    }

  fun appendQueueItems(items: List<PlaybackItem>): Boolean =
    nativeLock.withLock {
      val next = PlaybackQueueReducer.append(_queue.value, items) ?: return@withLock false
      _queue.value = next
      updateState { it.copy(currentItem = next.currentItem) }
      true
    }

  fun selectQueueItem(index: Int): PlaybackItem? =
    nativeLock.withLock {
      val next = PlaybackQueueReducer.select(_queue.value, index) ?: return@withLock null
      _queue.value = next
      updateState { it.copy(currentItem = next.currentItem) }
      next.currentItem
    }

  fun setRepeatMode(repeatMode: RepeatMode) {
    nativeLock.withLock {
      _queue.value = PlaybackQueueReducer.setRepeatMode(
        _queue.value,
        if (_queue.value.currentItem?.audiobook != null) RepeatMode.OFF else repeatMode,
      )
    }
  }

  fun setShuffleEnabled(enabled: Boolean) {
    nativeLock.withLock {
      _queue.value = PlaybackQueueReducer.setShuffleEnabled(
        _queue.value,
        enabled && _queue.value.currentItem?.audiobook == null,
      )
    }
  }

  fun hasNext(): Boolean = nativeLock.withLock { PlaybackQueueReducer.hasNext(_queue.value) }

  fun hasPrevious(): Boolean = nativeLock.withLock { PlaybackQueueReducer.hasPrevious(_queue.value) }

  fun selectNext(): PlaybackItem? =
    nativeLock.withLock {
      val next = PlaybackQueueReducer.next(_queue.value) ?: return@withLock null
      _queue.value = next
      updateState { it.copy(currentItem = next.currentItem) }
      next.currentItem
    }

  fun selectPrevious(): PlaybackItem? =
    nativeLock.withLock {
      val next = PlaybackQueueReducer.previous(_queue.value) ?: return@withLock null
      _queue.value = next
      updateState { it.copy(currentItem = next.currentItem) }
      next.currentItem
    }

  internal fun seekAudiobookTrack(
    bookId: Long,
    trackId: Long,
    positionMs: Long,
    expectedGeneration: Long,
    resumePlayback: Boolean = false,
  ): Boolean =
    nativeLock.withLock {
      val current = _state.value
      if (current.generation != expectedGeneration || current.currentItem?.audiobook?.bookId != bookId ||
        current.phase !in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND)
      ) return@withLock false
      val index = _queue.value.items.indexOfFirst { it.audiobook == AudiobookPlaybackInfo(bookId, trackId) }
      if (index < 0) return@withLock false
      val paused = !resumePlayback && (MPVLib.getPropertyBoolean("pause") ?: current.paused)
      val item = selectQueueItem(index) ?: return@withLock false
      if (load(item, initialPositionSeconds = positionMs.coerceAtLeast(0) / 1000.0) < 0) return@withLock false
      setPropertyBoolean("pause", paused)
      true
    }

  fun playQueueItem(index: Int): PlaybackItem? =
    playSelected(_queue.value.items.getOrNull(index)) { selectQueueItem(index) }

  fun playNext(): PlaybackItem? = playSelected(PlaybackQueueReducer.peekNext(_queue.value)) { selectNext() }

  fun playPrevious(): PlaybackItem? =
    playSelected(PlaybackQueueReducer.peekPrevious(_queue.value)) { selectPrevious() }

  /**
   * Opens a ZIP entry before the session lock is taken. Opening a SAF descriptor can be slow on a
   * remote provider, and doing it under [nativeLock] stalled every other mpv call (hasNext,
   * property reads, the next selection). The wait is bounded and the item is only committed if it
   * is still the one the queue selects.
   */
  private fun prepareArchiveEntry(peeked: PlaybackItem?): PreparedArchiveEntry? {
    if (peeked == null || !ZipArchiveMedia.isPlaybackUri(peeked.playableUri)) return null
    return runCatching {
        val resolved =
          runBlocking {
            withTimeout(ARCHIVE_OPEN_TIMEOUT_MS) { resolveArchivePlayback(peeked) }
          }
        PreparedArchiveEntry(peeked.playableUri, resolved)
      }
      .onFailure { error -> Log.w(TAG, "Could not open ZIP entry before selection; retrying in place", error) }
      .getOrNull()
  }

  private fun playSelected(
    peeked: PlaybackItem?,
    select: () -> PlaybackItem?,
  ): PlaybackItem? {
    // Unresolved torrent episodes need the player screen's streaming engine; loading the raw
    // magnet/torrent source into mpv would fail and desync the queue. Re-checked under the lock
    // below because the queue snapshot can change between the peek and the selection.
    if (peeked?.requiresTorrentResolution() == true) return null
    val prepared = prepareArchiveEntry(peeked)
    return try {
      nativeLock.withLock {
        val item = select()
        if (item == null) {
          prepared?.resolved?.registration?.let(::releaseNetworkStream)
          return@withLock null
        }
        if (item.requiresTorrentResolution()) {
          prepared?.resolved?.registration?.let(::releaseNetworkStream)
          return@withLock null
        }
        if (prepared != null && prepared.playableUri == item.playableUri) {
          pendingPreparedEntry = prepared
        } else {
          prepared?.resolved?.registration?.let(::releaseNetworkStream)
        }
        load(item)
        item
      }
    } catch (error: Throwable) {
      pendingPreparedEntry = null
      prepared?.resolved?.registration?.let(::releaseNetworkStream)
      throw error
    }
  }

  fun load(
    item: PlaybackItem,
    restoreSavedPosition: Boolean = false,
    positionRestoreOverride: PlaybackPositionRestoreOverride? = null,
    initialPositionSeconds: Double? = null,
    flattenEditions: Boolean = false,
    disableWebExtraction: Boolean = app.infinity.mpvz.utils.media.RadioStreamProbe.cachedAudioMimeType(item.playableUri, item.headers) != null,
    commit: ((() -> Long) -> Long)? = null,
    verifyNativePathAfterRestart: Boolean = false,
    onGenerationReserved: ((Long) -> Unit)? = null,
  ): Long {
    val queueSnapshot = _queue.value
    val resolved = resolvePlayableUri(item)
    return loadResolved(
      item,
      resolved,
      restoreSavedPosition,
      positionRestoreOverride,
      initialPositionSeconds,
      flattenEditions,
      disableWebExtraction,
      commit,
      verifyNativePathAfterRestart,
      onGenerationReserved,
      queueSnapshot,
    )
  }

  suspend fun loadWithBoundedProviderResolution(
    item: PlaybackItem,
    restoreSavedPosition: Boolean = false,
    positionRestoreOverride: PlaybackPositionRestoreOverride? = null,
    initialPositionSeconds: Double? = null,
    flattenEditions: Boolean = false,
    disableWebExtraction: Boolean = app.infinity.mpvz.utils.media.RadioStreamProbe.cachedAudioMimeType(item.playableUri, item.headers) != null,
    commit: (suspend ((() -> Long) -> Long))? = null,
    verifyNativePathAfterRestart: Boolean = false,
    onGenerationReserved: ((Long) -> Unit)? = null,
  ): Long {
    val queueSnapshot = _queue.value
    val resolved = resolvePlayableUriBounded(item)
    return loadResolvedWithSuspendingCommit(
      item,
      resolved,
      restoreSavedPosition,
      positionRestoreOverride,
      initialPositionSeconds,
      flattenEditions,
      disableWebExtraction,
      commit,
      verifyNativePathAfterRestart,
      onGenerationReserved,
      queueSnapshot,
    )
  }

  private fun loadResolved(
    item: PlaybackItem,
    resolved: ResolvedPlayable,
    restoreSavedPosition: Boolean,
    positionRestoreOverride: PlaybackPositionRestoreOverride?,
    initialPositionSeconds: Double?,
    flattenEditions: Boolean,
    disableWebExtraction: Boolean,
    commit: ((() -> Long) -> Long)?,
    verifyNativePathAfterRestart: Boolean,
    onGenerationReserved: ((Long) -> Unit)?,
    queueSnapshot: PlaybackQueueState,
  ): Long {
    val transaction = prepareResolvedLoadTransaction(
      item,
      resolved,
      restoreSavedPosition,
      positionRestoreOverride,
      initialPositionSeconds,
      flattenEditions,
      disableWebExtraction,
      verifyNativePathAfterRestart,
      onGenerationReserved,
      queueSnapshot,
    )
    return try {
      val generation = commit?.invoke(transaction.performCommit) ?: transaction.performCommit()
      transaction.finish(generation)
    } catch (error: Throwable) {
      transaction.cleanupOnFailure()
      throw error
    }
  }

  private suspend fun loadResolvedWithSuspendingCommit(
    item: PlaybackItem,
    resolved: ResolvedPlayable,
    restoreSavedPosition: Boolean,
    positionRestoreOverride: PlaybackPositionRestoreOverride?,
    initialPositionSeconds: Double?,
    flattenEditions: Boolean,
    disableWebExtraction: Boolean,
    commit: (suspend ((() -> Long) -> Long))?,
    verifyNativePathAfterRestart: Boolean,
    onGenerationReserved: ((Long) -> Unit)?,
    queueSnapshot: PlaybackQueueState,
  ): Long {
    val transaction = prepareResolvedLoadTransaction(
      item,
      resolved,
      restoreSavedPosition,
      positionRestoreOverride,
      initialPositionSeconds,
      flattenEditions,
      disableWebExtraction,
      verifyNativePathAfterRestart,
      onGenerationReserved,
      queueSnapshot,
    )
    return try {
      val generation = commit?.invoke(transaction.performCommit) ?: transaction.performCommit()
      transaction.finish(generation)
    } catch (error: Throwable) {
      transaction.cleanupOnFailure()
      throw error
    }
  }

  private fun prepareResolvedLoadTransaction(
    item: PlaybackItem,
    resolved: ResolvedPlayable,
    restoreSavedPosition: Boolean,
    positionRestoreOverride: PlaybackPositionRestoreOverride?,
    initialPositionSeconds: Double?,
    flattenEditions: Boolean,
    disableWebExtraction: Boolean,
    verifyNativePathAfterRestart: Boolean,
    onGenerationReserved: ((Long) -> Unit)?,
    queueSnapshot: PlaybackQueueState,
  ): ResolvedLoadTransaction {
    val resourceOwner =
      ResolvedLoadResourceOwner(
        preparedRegistration = resolved.registration,
        closeUnconsumedFd = resolved::closeUnconsumedFd,
        releaseRegistration = ::releaseNetworkStream,
      )
    val performCommit = {
      val commitNative = {
        resourceOwner.markNativeCommitInvoked()
        val generation =
          load(
            playableUri = if (resolved.ownedFd != null) resolved.uri.replaceFirst("fd://", "fdclose://") else resolved.uri,
            item = item,
            restoreSavedPosition = restoreSavedPosition,
            positionRestoreOverride = positionRestoreOverride,
            initialPositionSeconds = initialPositionSeconds,
            flattenEditions = flattenEditions,
            disableWebExtraction = disableWebExtraction,
            verifyNativePathAfterRestart = verifyNativePathAfterRestart,
            onGenerationReserved = onGenerationReserved,
          )
        if (generation >= 0L) {
          val previous = activeNetworkStream
          val previousAuxiliary = auxiliaryNetworkStreams.values.toList() + listOfNotNull(retainedHandoffStream)
          retainedHandoffStream = null
          resourceOwner.recordSuccessfulCommit(generation, previous, previousAuxiliary)
          activeNetworkStream = resolved.registration
          auxiliaryNetworkStreams.clear()
          _queue.update { queue ->
            PlaybackQueueReducer.replaceCurrentItemIfUnchanged(
              previous = queue,
              expectedItem = queueSnapshot.currentItem,
              replacement = item,
            )
          }
        }
        generation
      }
      nativeLock.withLock { commitNative() }
    }
    return ResolvedLoadTransaction(performCommit, resourceOwner::finish, resourceOwner::cleanupOnFailure)
  }

  private fun load(
    playableUri: String,
    item: PlaybackItem? = null,
    restoreSavedPosition: Boolean = false,
    positionRestoreOverride: PlaybackPositionRestoreOverride? = null,
    initialPositionSeconds: Double? = null,
    flattenEditions: Boolean = false,
    disableWebExtraction: Boolean = false,
    verifyNativePathAfterRestart: Boolean = false,
    onGenerationReserved: ((Long) -> Unit)? = null,
  ): Long =
    withCore(default = -1L) {
      if (_state.value.phase == PlaybackPhase.STOPPING) return@withCore -1L
      AudiobookPlayback.capture()
      loadedPlaybackItem = null
      val resolvedItem = item ?: PlaybackItem.fromUri(playableUri)
      // The core is reused across video and music, so a music item used to inherit the previous
      // video's stats page until the music UI hid it a second later. Hide it as the item loads,
      // before the first frame: streaming music URLs carry no extension or mime type, so
      // "definitely audio" misses them and the page stayed up for that first second.
      if (resolvedItem.declaredMediaKind() != DeclaredPlaybackMediaKind.VIDEO) StatsLuaOverlay.hide()
      if (resolvedItem.audiobook != null) AudiobookPlayback.ensureStarted()
      if (resolvedItem.audiobook == null && speedBeforeAudiobook != null) {
        if (!MpvConfigOverridePolicy.isOwnedByMpvConf("speed")) {
          MPVLib.setPropertyDouble("speed", speedBeforeAudiobook!!.toDouble())
        }
        speedBeforeAudiobook = null
      }
      val videoSelection = resolvedItem.videoSelection(_state.value.surfaceAttached)
      // A preceding surface detach may have left the outgoing file at vid=no. Select video in the
      // load command only when Android has already attached a valid render Surface; otherwise
      // bindSurface() enables it after the native window exists.
      val selectVideoForNewFile = videoSelection == PlaybackVideoSelection.IMMEDIATE

      // An OUTPUT Ambient shader bakes the previous video's aspect ratio into its GLSL. Because the
      // libmpv core outlives PlayerActivity, a late/cancelled Ambient job can otherwise poison the
      // next file even when the UI preference is OFF. Start every replacement load from a clean,
      // identity-scaled shader state; an enabled Ambient mode will re-append after FILE_LOADED.
      clearAmbientShadersLocked(resetDesired = true)

      // A saved video-track id belongs to the outgoing file only. Never carry it into a new load.
      suspendedVideoTrack = null
      lastSelectedVideoTrackForRecovery = null
      desiredPaused = positionRestoreOverride?.paused ?: false
      clearSeekAudioGuardLocked(restoreMute = true)
      // Activity teardown mutes the process-wide MPV core synchronously. The core is intentionally
      // reused by the next Activity, so do not let that terminal mute become the previous value of
      // the next transition guard; otherwise Native -> MPV handoff and the music player stay silent.
      if (mutedForTeardown) {
        clearPlaybackTransitionAudioGuardLocked(restoreMute = false)
        runCatching { MPVLib.setPropertyBoolean("mute", false) }
        mutedForTeardown = false
      }

      // Keep replacement/startup audio muted until mpv has restarted cleanly. FILE_LOADED can be
      // followed by saved-position and audio-track restoration; without this guard tiny fragments
      // from the pre-restore timeline can reach AudioTrack and sound like a glitch/warble.
      beginPlaybackTransitionAudioGuardLocked(canRestore = true)

      val generation = PlaybackGenerationPolicy.next(_state.value.generation)
      interpolationRestartLoadFence = if (verifyNativePathAfterRestart) MpvRestartLoadFence(generation, playableUri) else null
      val initialPosition = initialPositionSeconds?.takeIf { it.isFinite() && it > 0.0 }
      // Live HTTP M3U audio has no meaningful timeline. mpv may expose a
      // one-second probe duration and a very large time-pos; neither is a
      // resume point. Preserve restore behavior for ordinary seekable media.
      val isLiveRadio = RadioMetadataPolicy.isRadio(
        queueIsM3u = _queue.value.isM3u,
        itemIsAudio = resolvedItem.isDefinitelyAudioOnly(),
        streamUri = resolvedItem.originalUri.ifBlank { resolvedItem.playableUri },
        durationSeconds = resolvedItem.durationSeconds,
      )
      pendingPositionRestoreGeneration =
        generation.takeIf {
          !isLiveRadio && (positionRestoreOverride != null || (restoreSavedPosition && !resolvedItem.isDefinitelyAudioOnly()))
        } ?: 0L
      pendingPositionRestoreOverride = positionRestoreOverride?.let { generation to it }
      initialPositionGeneration = generation.takeIf { initialPosition != null && !isLiveRadio } ?: 0L
      val holdForPositionRestore = pendingPositionRestoreGeneration == generation
      deferredVideoSelectionGeneration = generation.takeIf { videoSelection == PlaybackVideoSelection.DEFERRED }
      _radioHeaders.value = null
      radioProbeJob?.cancel()
      radioProbeJob = null
      propString.clearMediaMetadata()
      updateState {
        it.copy(
          phase = PlaybackPhase.LOADING,
          generation = generation,
          paused = holdForPositionRestore || desiredPaused,
          currentItem = resolvedItem,
          loadedPlaybackTarget = LoadedPlaybackTarget(playableUri = playableUri, item = resolvedItem),
          error = null,
        )
      }
      onGenerationReserved?.invoke(generation)
      clearTimelinePropertiesLocked()
      val userAgent = PlaybackHttpHeaders.userAgent(resolvedItem.headers)
      val headerFields = buildList {
        PlaybackHttpHeaders.toMpvHeaderFields(resolvedItem.headers).takeIf { it.isNotBlank() }?.let(::add)
        // Icecast/Shoutcast only sends in-band StreamTitle blocks when the client opts in.
        // Scope this to M3U audio so ordinary HTTP media requests retain their exact headers.
        if (_queue.value.isM3u && resolvedItem.isDefinitelyAudioOnly() &&
          resolvedItem.headers.keys.none { it.equals("Icy-MetaData", true) }) add("Icy-MetaData: 1")
      }.joinToString(",")
      // URL-specific headers are request metadata, not a global mpv preference. Always apply the
      // media UA, then restore the post-mpv.conf default for a headerless item.
      MPVLib.setPropertyString("user-agent", userAgent ?: defaultUserAgent.orEmpty())
      MPVLib.setPropertyString("http-header-fields", headerFields)
      MPVLib.setPropertyString("force-media-title", "")
      // Cache starvation pausing is for remote streams, not local files: keep the global streaming
      // safeguard but avoid stalling local opens or outro seeks. Respect explicit mpv.conf values.
      val pauseForCache = shouldPauseForCache(resolvedItem, playableUri)
      val cachePauseValue = if (pauseForCache) "yes" else "no"
      if (!MpvConfigOverridePolicy.isOwnedByMpvConf("cache-pause")) {
        MPVLib.setPropertyString("cache-pause", cachePauseValue)
      }
      if (!MpvConfigOverridePolicy.isOwnedByMpvConf("cache-pause-initial")) {
        MPVLib.setPropertyString("cache-pause-initial", cachePauseValue)
      }
      val stationHeaders = RadioStreamProbe.cachedMetadata(resolvedItem.playableUri, resolvedItem.headers)
        ?: RadioStreamProbe.cachedMetadata(resolvedItem.originalUri, resolvedItem.headers)
      _radioHeaders.value = stationHeaders?.let { resolvedItem.stableId to it }
      if (stationHeaders == null && _queue.value.isM3u && resolvedItem.isDefinitelyAudioOnly()) {
        val probeGeneration = generation
        val probeItem = resolvedItem
        radioProbeJob = radioProbeScope.launch {
          // The probe is header-only, timeout-bounded, and cancellation-aware;
          // detectAudioMimeType also caches the response for the normal load path.
          RadioStreamProbe.detectAudioMimeType(probeItem.playableUri, probeItem.headers)
          val metadata = RadioStreamProbe.cachedMetadata(probeItem.playableUri, probeItem.headers)
            ?: RadioStreamProbe.cachedMetadata(probeItem.originalUri, probeItem.headers)
          if (metadata != null) {
            nativeLock.withLock {
              if (_state.value.generation == probeGeneration &&
                _state.value.currentItem?.stableId == probeItem.stableId
              ) {
                _radioHeaders.value = probeItem.stableId to metadata
              }
            }
          }
        }
      }

      // Disable the outgoing track only once this replacement request owns the native lock. Doing
      // it during asynchronous URI preparation can blank playback even when that work is cancelled.
      MPVLib.setPropertyString("vid", "no")

      val loadOptions =
        buildList {
          add("pause=yes")
          add(if (selectVideoForNewFile) "vid=auto" else "vid=no")
          // Reset the audio track for a replacement VCD .dat file or an audio-only file. mpv otherwise
          // keeps the previous file's selected audio track id (for example aid=no after disabling a
          // video's audio), which can leave the next file silent. Restricted to these cases so the
          // aid setting is not changed globally for unrelated media.
          if ((resolvedItem.requiresVcdDatEngine() || resolvedItem.isDefinitelyAudioOnly()) &&
            !MpvConfigOverridePolicy.isOwnedByMpvConf("aid")
          ) add("aid=auto")
          if (shouldSkipRemoteMkvDurationProbe(playableUri)) {
            // Avoid MPV's optional end-of-file duration compatibility scan on HTTP sources.
            add("demuxer-mkv-probe-video-duration=no")
          }
          // Confirmed radio mounts are already media; spawning the ytdl hook here can
          // fail on Android fdsan and is both unnecessary and slower than direct demuxing.
          if (disableWebExtraction) add("ytdl=no")
          initialPosition?.let { add("start=$it") }
          if (flattenEditions && !MpvConfigOverridePolicy.isOwnedByMpvConf("flatten-editions")) {
            add("flatten-editions=yes")
          }
        }.joinToString(",")
      // Loopback proxies (torrent, stream relays) close every response, so a persistent
      // connection only ever hands libavformat a socket the server has dropped. Pick the
      // connection policy per opened file, immediately before the load.
      PlaybackLoopbackLavfOptions.applyFor(playableUri)
      MPVLib.command("loadfile", playableUri, "replace", "-1", loadOptions)
      propBoolean.emit("pause", holdForPositionRestore || desiredPaused)
      generation
    }

  /** Publishes a terminal UI state when a load never produces a native completion event. */
  fun reportLoadTimeout(
    expectedGeneration: Long,
    message: String,
  ): Boolean =
    nativeLock.withLock {
      val current = _state.value
      if (!initialized || current.generation != expectedGeneration ||
        current.phase !in setOf(PlaybackPhase.LOADING, PlaybackPhase.ERROR)
      ) {
        return@withLock false
      }
      desiredPaused = true
      updateState { it.copy(phase = PlaybackPhase.ERROR, paused = true, error = message) }
      propBoolean.emit("pause", true)
      clearTimelinePropertiesLocked()
      true
    }

  fun isCurrentGeneration(generation: Long): Boolean = generation > 0L && _state.value.generation == generation

  internal fun audiobookProgress(reachedEnd: Boolean = false): AudiobookProgress? = withCore(null) {
    val book = loadedPlaybackItem?.audiobook ?: return@withCore null
    val current = _state.value
    if (loadedGeneration != current.generation || current.phase == PlaybackPhase.STOPPING) return@withCore null
    if (!reachedEnd && current.phase !in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND)) return@withCore null
    if (reachedEnd) loadedAudiobookEnded = true
    val position = if (reachedEnd) loadedAudiobookDurationMs else {
      val seconds = MPVLib.getPropertyDouble("time-pos")?.takeIf { it.isFinite() } ?: return@withCore null
      (seconds * 1000).toLong().coerceAtLeast(0)
    }
    AudiobookProgress(
      book,
      position,
      loadedAudiobookEnded || MPVLib.getPropertyBoolean("eof-reached") == true,
      android.os.SystemClock.elapsedRealtimeNanos(),
    )
  }

  internal fun applyAudiobookSpeed(generation: Long, speed: Float) = withCore(Unit) {
    if (_state.value.generation != generation || _state.value.currentItem?.audiobook == null ||
      MpvConfigOverridePolicy.isOwnedByMpvConf("speed")
    ) return@withCore
    if (speedBeforeAudiobook == null) speedBeforeAudiobook = MPVLib.getPropertyDouble("speed")?.toFloat() ?: 1f
    MPVLib.setPropertyDouble("speed", speed.coerceIn(0.1f, 4f).toDouble())
  }

  fun isPositionRestorePending(generation: Long): Boolean =
    nativeLock.withLock {
      generation > 0L && pendingPositionRestoreGeneration == generation
    }

  fun positionRestoreOverride(generation: Long): PlaybackPositionRestoreOverride? =
    nativeLock.withLock {
      pendingPositionRestoreOverride?.takeIf { it.first == generation }?.second
    }

  /** Captures the queue identity and resume position under the replacement-load lock. */
  internal fun captureResumeState(
    fallbackPositionSeconds: Double,
    allowNativePropertyReads: Boolean = true,
  ): PlaybackResumeStateCapture =
    nativeLock.withLock {
      val currentState = _state.value
      val queueState = _queue.value
      val currentItem = queueState.currentItem
      val loadedItemMatchesQueue =
        currentItem != null &&
          loadedGeneration == currentState.generation &&
          loadedPlaybackItem?.stableId == currentItem.stableId &&
          loadedPlaybackItem?.originalUri == currentItem.originalUri
      val positionPhase = resumePositionPhaseForSnapshot(currentState.phase, loadedItemMatchesQueue)
      val pendingRestorePosition =
        pendingPositionRestoreOverride?.takeIf { it.first == currentState.generation }?.second?.positionSeconds
      val nativePosition =
        if (allowNativePropertyReads && positionPhase in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND) &&
          initialized && nativeCoreReady
        ) {
          runCatching { MPVLib.getPropertyDouble("time-pos") }.getOrNull()
        } else {
          null
        }
      val position =
        selectResumePositionForSnapshot(
          phase = positionPhase,
          pendingRestoreSeconds = pendingRestorePosition,
          nativePositionSeconds = nativePosition,
          fallbackSeconds = fallbackPositionSeconds,
        )
      val paused =
        if (positionPhase == PlaybackPhase.LOADING) {
          desiredPaused
        } else if (!allowNativePropertyReads || !initialized || !nativeCoreReady) {
          currentState.paused
        } else {
          runCatching { MPVLib.getPropertyBoolean("pause") }.getOrNull() ?: currentState.paused
        }
      PlaybackResumeStateCapture(queueState, currentState, position, paused)
    }

  fun wasInitialPositionApplied(generation: Long): Boolean =
    nativeLock.withLock {
      generation > 0L && initialPositionGeneration == generation
    }

  fun completePositionRestore(generation: Long) {
    nativeLock.withLock {
      if (pendingPositionRestoreGeneration != generation) return@withLock
      pendingPositionRestoreGeneration = 0L
      if (pendingPositionRestoreOverride?.first == generation) pendingPositionRestoreOverride = null
      if (initialPositionGeneration == generation) initialPositionGeneration = 0L
      val current = _state.value
      if (current.generation != generation || loadedGeneration != generation || current.phase != PlaybackPhase.LOADING) {
        return@withLock
      }

      MPVLib.setPropertyBoolean("pause", desiredPaused)
      updateState {
        it.copy(
          phase = if (it.phase == PlaybackPhase.BACKGROUND) PlaybackPhase.BACKGROUND else PlaybackPhase.READY,
          paused = desiredPaused,
          error = null,
        )
      }
      publishTimelinePropertiesLocked()
      propBoolean.emit("pause", desiredPaused)
    }
  }

  fun addObserver(observer: MPVLib.EventObserver) {
    observers += observer
  }

  fun removeObserver(observer: MPVLib.EventObserver) {
    observers -= observer
  }

  fun command(vararg command: String) {
    if (MpvConfigOverridePolicy.shouldSuppress(command)) return
    withCore(Unit) {
      if (command.firstOrNull() == "seek") {
        loadedAudiobookEnded = false
        beginSeekAudioGuardLocked()
      }
      if (handleAmbientShaderCommandLocked(command)) return@withCore
      MPVLib.command(*command)
    }
  }

  /** Executes a media-specific command only while its load generation is still current. */
  fun commandForGeneration(
    expectedGeneration: Long,
    vararg command: String,
  ): Boolean =
    nativeLock.withLock {
      if (!initialized || _state.value.generation != expectedGeneration) return@withLock false
      if (MpvConfigOverridePolicy.shouldSuppress(command)) return@withLock true
      if (command.firstOrNull() == "seek") beginSeekAudioGuardLocked()
      if (!handleAmbientShaderCommandLocked(command)) MPVLib.command(*command)
      true
    }

  fun commandNode(vararg command: String): MPVNode? = withCore(null) { MPVLib.commandNode(*command) }

  /**
   * Loads a generated custom-button script into the process-wide core. mpv has no command to
   * unload a script client, so every load adds a new client; superseded clients are made inert by
   * the instance-version guard inside the generated script. The core is reused across player
   * sessions, so a fresh load per session still replaces the active handler.
   */
  fun loadCustomButtonScript(file: File): Boolean =
    withReadyCore(false) {
      val clientId =
        runCatching { MPVLib.commandNode("load-script", file.absolutePath)?.get("client_id")?.asInt() }.getOrNull()
      clientId != null && clientId > 0
    }

  fun observeProperty(
    property: String,
    format: Int,
  ) {
    withCore(Unit, allowInitializing = true) {
      if (observedProperties.add(property to format)) MPVLib.observeProperty(property, format)
    }
  }

  fun setOptionString(
    name: String,
    value: String,
  ): Int {
    if (MpvConfigOverridePolicy.isOwnedByMpvConf(name)) return 0
    return withCore(-1, allowInitializing = true) { MPVLib.setOptionString(name, value) }
  }

  /**
   * Applies an app-owned integration prerequisite even when a broad mpv.conf ownership group is
   * selected. Use this only for infrastructure required to connect a bundled component to libmpv,
   * never for a user-facing playback preference. Before initialization, set the option directly;
   * on a reused core, update the runtime options property and verify the applied value.
   */
  fun setIntegrationOptionString(
    name: String,
    value: String,
  ): Int =
    withCore(-1, allowInitializing = true) {
      if (!nativeCoreReady) {
        MPVLib.setOptionString(name, value)
      } else {
        val property = "options/$name"
        MPVLib.setPropertyString(property, value)
        if (MPVLib.getPropertyString(property) == value) 0 else -1
      }
    }

  fun getPropertyInt(property: String): Int? = withReadyCore(null) { MPVLib.getPropertyInt(property) }

  private val subtitleStylePending = LinkedHashMap<String, Any>()
  private val subtitleStylePendingLock = Any()
  private val subtitleStyleDrainScheduled = java.util.concurrent.atomic.AtomicBoolean(false)
  private val subtitleStyleWorker =
    java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
      Thread(runnable, "mpvz-subtitle-props").apply { isDaemon = true }
    }

  /**
   * Applies a subtitle style property without blocking the caller.
   *
   * Every slider tick used to write into mpv on the UI thread, so a tick waited for whatever the
   * render loop or another native caller held and the drag stuttered. Writes now land on one worker
   * thread and only the newest value per property survives, which is all a drag needs.
   */
  fun setSubtitleStyleProperty(
    property: String,
    value: Any,
  ) {
    if (MpvConfigOverridePolicy.isOwnedByMpvConf(property)) return
    // Copy and clear under one lock: a value written between the two would otherwise be dropped
    // and never re-queued, leaving the slider value the user saw unapplied in mpv.
    synchronized(subtitleStylePendingLock) { subtitleStylePending[property] = value }
    scheduleSubtitleStyleDrain()
  }

  private val subtitleOverrideWorker =
    java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
      Thread(runnable, "mpvz-subtitle-override").apply { isDaemon = true }
    }

  /**
   * Writes an ASS-override property on its own ordered thread.
   *
   * [setSubtitleStyleProperty] shares one worker thread with every slider tick and style rebuild, so
   * a mode change queued behind one of those did not reach mpv for seconds: the switch looked dead
   * and the lane stayed on the old mode until the queue drained. A mode change is one property per
   * lane and needs no queue or debounce — only its own thread, which keeps the two lanes in order.
   */
  fun setSubtitleOverrideProperty(
    property: String,
    value: String,
  ) {
    if (MpvConfigOverridePolicy.isOwnedByMpvConf(property)) return
    subtitleOverrideWorker.execute {
      // Deliberately not under nativeLock. mpv's own core lock already serialises the call, but the
      // mode change is a hard subtitle update that can run for most of a second, and holding our
      // lock across it stopped every callback that needs it: a toggle's log shows the decoder input
      // starved ("Input time interval reaches 803ms") and mpv reporting A/V desynchronisation while
      // the picture sat still.
      if (!nativeCoreReady) return@execute
      MPVLib.setPropertyString(property, value)
    }
  }

  private fun takePendingSubtitleStyleBatch(): HashMap<String, Any> =
    synchronized(subtitleStylePendingLock) {
      if (subtitleStylePending.isEmpty()) {
        HashMap()
      } else {
        HashMap(subtitleStylePending).also { subtitleStylePending.clear() }
      }
    }

  private fun hasPendingSubtitleStyle(): Boolean =
    synchronized(subtitleStylePendingLock) { subtitleStylePending.isNotEmpty() }

  /**
   * Runs [task] on the subtitle style worker.
   *
   * mpv property reads (`osd-width`, `sub-text`, …) block on the mpv core lock while it decodes,
   * so they must not run on the UI thread — that is what made a slider feel dead for the first
   * half second of a drag.
   */
  fun runOnSubtitleStyleWorker(task: () -> Unit) {
    subtitleStyleWorker.execute(task)
  }

  private fun scheduleSubtitleStyleDrain() {
    if (!subtitleStyleDrainScheduled.compareAndSet(false, true)) return
    subtitleStyleWorker.execute {
      while (true) {
        val batch = takePendingSubtitleStyleBatch()
        if (batch.isNotEmpty()) {
          withCore(Unit) {
            batch.forEach { (property, propertyValue) ->
              when (propertyValue) {
                is Int -> MPVLib.setPropertyInt(property, propertyValue)
                is Boolean -> MPVLib.setPropertyBoolean(property, propertyValue)
                is Float -> MPVLib.setPropertyFloat(property, propertyValue)
                is Double -> MPVLib.setPropertyDouble(property, propertyValue)
                is String -> MPVLib.setPropertyString(property, propertyValue)
              }
            }
          }
        }
        subtitleStyleDrainScheduled.set(false)
        if (!hasPendingSubtitleStyle()) return@execute
        if (!subtitleStyleDrainScheduled.compareAndSet(false, true)) return@execute
      }
    }
  }

  fun setPropertyInt(
    property: String,
    value: Int,
  ) {
    if (MpvConfigOverridePolicy.isOwnedByMpvConf(property)) return
    withCore(Unit) {
      MPVLib.setPropertyInt(property, value)
      if (property == "vid" && value > 0) {
        suspendedVideoTrack = null
        deferredVideoSelectionGeneration = null
        lastSelectedVideoTrackForRecovery = RecoverableVideoTrack(value, _state.value.generation)
      }
    }
  }

  fun getPropertyDouble(property: String): Double? = withReadyCore(null) { MPVLib.getPropertyDouble(property) }

  fun setPropertyDouble(
    property: String,
    value: Double,
  ) {
    if (MpvConfigOverridePolicy.isOwnedByMpvConf(property)) return
    withCore(Unit) {
      when (property) {
        "video-scale-x" -> {
          desiredAmbientScaleX = value
          MPVLib.setPropertyDouble(property, value)
        }
        "video-scale-y" -> {
          desiredAmbientScaleY = value
          MPVLib.setPropertyDouble(property, value)
        }
        else -> MPVLib.setPropertyDouble(property, value)
      }
    }
  }

  fun getPropertyFloat(property: String): Float? = withReadyCore(null) { MPVLib.getPropertyFloat(property) }

  fun setPropertyFloat(
    property: String,
    value: Float,
  ) {
    if (MpvConfigOverridePolicy.isOwnedByMpvConf(property)) return
    withCore(Unit) { MPVLib.setPropertyFloat(property, value) }
  }

  fun getPropertyBoolean(property: String): Boolean? = withReadyCore(null) { MPVLib.getPropertyBoolean(property) }

  fun setPropertyBoolean(
    property: String,
    value: Boolean,
  ) {
    if (MpvConfigOverridePolicy.isOwnedByMpvConf(property)) return
    withCore(Unit) {
      if (property == "pause") {
        AudiobookPlayback.onPauseRequested(value)
        desiredPaused = value
        // Loading may include an asynchronous saved-position restore. Record user/service intent
        // now, then apply it once the load owner publishes READY.
        if (_state.value.phase != PlaybackPhase.LOADING) {
          MPVLib.setPropertyBoolean(property, value)
        }
        updateState { it.copy(paused = value) }
        propBoolean.emit(property, value)
      } else if (
        property == "mute" &&
        (playbackTransitionAudioGuardPreviousMute != null || seekAudioGuardPreviousMute != null)
      ) {
        if (!value) {
          // An explicit unmute from the active engine/handoff is authoritative. Keeping the
          // temporary transition guard armed here leaves AudioTrack receiving zero samples even
          // though MPV reports audio=playing and volume is 1.0.
          clearSeekAudioGuardLocked(restoreMute = false)
          clearPlaybackTransitionAudioGuardLocked(restoreMute = false)
          MPVLib.setPropertyBoolean("mute", false)
          return@withCore
        }
        // A user mute/unmute action while either audio guard is active should update the value that
        // will be restored, but must not open a guard and leak seek/transition audio immediately.
        if (playbackTransitionAudioGuardPreviousMute != null) {
          playbackTransitionAudioGuardPreviousMute = value
        }
        if (seekAudioGuardPreviousMute != null) {
          seekAudioGuardPreviousMute = value
        }
        MPVLib.setPropertyBoolean("mute", true)
      } else {
        MPVLib.setPropertyBoolean(property, value)
      }
    }
  }

  /**
   * Applies the transport pause immediately at an engine boundary. Unlike ordinary UI option
   * writes, this must not be skipped by mpv.conf ownership or deferred until load completion.
   * The caller verifies the native property before starting the replacement renderer.
   */
  fun setPauseForEngineHandoff(paused: Boolean): Boolean =
    withCore(default = false) {
      if (_state.value.phase == PlaybackPhase.STOPPING) return@withCore false
      AudiobookPlayback.onPauseRequested(paused)
      desiredPaused = paused
      val applied =
        runCatching { MPVLib.setPropertyBoolean("pause", paused) }
          .onFailure { error -> Log.w(TAG, "Failed to set MPV pause for engine handoff", error) }
          .isSuccess
      if (applied) {
        updateState { it.copy(paused = paused) }
        propBoolean.emit("pause", paused)
      }
      applied
    }

  /** Atomically toggles pause so rapid UI/media-button taps cannot race separate reads and writes. */
  fun togglePause(): Boolean? =
    withCore(default = null) {
      val currentPaused =
        if (_state.value.phase == PlaybackPhase.LOADING) {
          desiredPaused
        } else {
          MPVLib.getPropertyBoolean("pause") ?: desiredPaused
      }
      val nextPaused = !currentPaused
      AudiobookPlayback.onPauseRequested(nextPaused)
      desiredPaused = nextPaused
      if (_state.value.phase != PlaybackPhase.LOADING) {
        MPVLib.setPropertyBoolean("pause", nextPaused)
      }
      updateState { it.copy(paused = nextPaused) }
      propBoolean.emit("pause", nextPaused)
      nextPaused
    }

  fun getPropertyString(property: String): String? = withReadyCore(null) { MPVLib.getPropertyString(property) }

  fun getPropertyNode(property: String): MPVNode? = withReadyCore(null) { MPVLib.getPropertyNode(property) }

  fun setPropertyString(
    property: String,
    value: String,
  ) {
    if (MpvConfigOverridePolicy.isOwnedByMpvConf(property)) return
    withCore(Unit) {
      if (property == "vid") {
        if (value == "no" && _state.value.phase in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND)) {
          val activeVid = MPVLib.getPropertyInt("vid") ?: -1
          if (activeVid > 0) {
            suspendedVideoTrack = SuspendedVideoTrack(activeVid, _state.value.generation)
          }
        } else if (value != "no") {
          suspendedVideoTrack = null
          deferredVideoSelectionGeneration = null
        }
      }

      // Some shader-stack managers replace the whole list instead of using change-list/remove.
      // If that replacement drops Ambient, restore the base video scale before the next frame.
      if (property == "glsl-shaders" && activeAmbientShaderPaths.isNotEmpty() && !value.contains(AMBIENT_SHADER_PREFIX)) {
        resetActiveAmbientScaleLocked()
        activeAmbientShaderPaths.clear()
      }
      MPVLib.setPropertyString(property, value)
    }
  }

  /** Cache the active MPV stream before a live aspect change can invalidate its video chain. */
  fun rememberMpvVideoTrackForRecovery() {
    withReadyCore(Unit) {
      val current = _state.value
      val trackId = MPVLib.getPropertyInt("vid")
      if ((current.phase == PlaybackPhase.READY || current.phase == PlaybackPhase.BACKGROUND) &&
        trackId != null && trackId > 0
      ) {
        lastSelectedVideoTrackForRecovery = RecoverableVideoTrack(trackId, current.generation)
      }
    }
  }

  /** Retry the last selected stream after a decoder policy change if MPV deselected its failed chain. */
  fun setDecoderAndRecover(value: String) {
    if (MpvConfigOverridePolicy.isOwnedByMpvConf("hwdec")) return
    // Remember the pick so the next file starts with it. The sheet used to change only the
    // running core, which is why every new video dropped back to the "HW" copy mode.
    runCatching { GlobalContext.get().get<DecoderPreferences>().requestedDecoder.set(value) }
    withReadyCore(Unit) {
      // Keep decoder selection and video-track recovery in the same core transaction. A media
      // replacement between these operations could otherwise restore an outgoing file's track.
      MPVLib.setPropertyString("hwdec", value)
      if (MPVLib.getPropertyInt("vid") == -2) {
        val current = _state.value
        val rememberedTrack = lastSelectedVideoTrackForRecovery?.takeIf { it.generation == current.generation }
        if (rememberedTrack != null) {
          MPVLib.setPropertyInt("vid", rememberedTrack.id)
        } else {
          MPVLib.setPropertyString("vid", "auto")
        }
      }
    }
  }

  fun grabThumbnail(dimension: Int): Bitmap? = withCore(null) { MPVLib.grabThumbnail(dimension) }

  fun grabThumbnailFast(
    path: String,
    position: Double = 0.0,
    dimension: Int,
    useHwDec: Boolean = true,
  ): Bitmap? {
    // Fast thumbnails use their own native player. Holding nativeLock while they decode a
    // network/keyframe-heavy source blocks every command sent to the active player, including
    // seek, pause and surface updates. Only snapshot core availability under the lock.
    if (!nativeLock.withLock { initialized }) return null
    return MPVLib.grabThumbnailFast(path, position, dimension, useHwDec)
  }

  fun setThumbnailJavaVM(context: Context) {
    withCore(Unit) { MPVLib.setThumbnailJavaVM(context.applicationContext) }
  }

  /**
   * Resets a wedged local MPV video decoder/cache state after an outro seek stall without
   * reloading the file descriptor or changing user decoder preferences.
   */
  fun recoverLocalStalledPlayback(
    expectedGeneration: Long,
    targetPositionSeconds: Double? = null,
    seekMode: String = "absolute+keyframes",
  ): Double? =
    nativeLock.withLock {
      val current = _state.value
      if (!initialized || current.generation != expectedGeneration || current.phase != PlaybackPhase.READY) {
        return@withLock null
      }
      val item = current.currentItem ?: return@withLock null
      if (shouldPauseForCache(item)) return@withLock null

      if (!MpvConfigOverridePolicy.isOwnedByMpvConf("cache-pause")) {
        MPVLib.setPropertyString("cache-pause", "no")
      }
      if (!MpvConfigOverridePolicy.isOwnedByMpvConf("cache-pause-initial")) {
        MPVLib.setPropertyString("cache-pause-initial", "no")
      }

      val duration = MPVLib.getPropertyDouble("duration")?.takeIf { it.isFinite() && it > 0.0 }
      val rawTarget =
        targetPositionSeconds
          ?: MPVLib.getPropertyDouble("time-pos")?.takeIf { it.isFinite() && it >= 0.0 }
          ?: 0.0
      val safeTarget = MpvSeekBoundsPolicy.clampSafeResumePosition(rawTarget, duration)
      val activeVid =
        if (current.surfaceAttached) {
          MPVLib.getPropertyInt("vid")?.takeIf { it > 0 }
            ?: lastSelectedVideoTrackForRecovery?.takeIf { it.generation == expectedGeneration }?.id
        } else {
          null
        }

      if (activeVid != null && activeVid > 0) {
        MPVLib.setPropertyString("vid", "no")
        MPVLib.setPropertyInt("vid", activeVid)
      }
      beginSeekAudioGuardLocked()
      MPVLib.command("seek", safeTarget.toString(), seekMode)
      if (!desiredPaused) {
        MPVLib.setPropertyBoolean("pause", false)
      }
      Log.w(TAG, "Recovered stalled local MPV playback gen=$expectedGeneration targetSec=$safeTarget mode=$seekMode vid=$activeVid")
      safeTarget
    }

  /**
   * Registers a network sidecar (for example an external subtitle) under this media generation.
   * Sidecars are released automatically on the next load, stop, shutdown, or core destruction.
   */
  fun registerAuxiliaryNetworkStream(
    connectionId: Long,
    filePath: String,
    fileSize: Long = -1L,
    mimeType: String = "application/octet-stream",
    expectedGeneration: Long? = null,
  ): String? =
    nativeLock.withLock {
      if (!initialized || (expectedGeneration != null && _state.value.generation != expectedGeneration)) {
        return@withLock null
      }

      val proxy = NetworkStreamingProxy.getInstance()
      val streamId = "sidecar-${streamSequence.incrementAndGet()}"
      val uri =
        proxy.registerStream(
          streamId = streamId,
          connectionId = connectionId,
          filePath = filePath,
          fileSize = fileSize,
          mimeType = mimeType,
        )
      auxiliaryNetworkStreams[uri] = NetworkStreamRegistration(proxy = proxy, streamId = streamId)
      uri
    }

  fun unregisterAuxiliaryNetworkStream(uri: String) {
    val registration = nativeLock.withLock { auxiliaryNetworkStreams.remove(uri) }
    registration?.let(::releaseNetworkStream)
  }

  private inline fun deliverNativeCallback(block: () -> Unit) {
    if (!nativeCallbackGate.tryEnter()) return
    try {
      if (retiringCore || !nativeCoreReady) return
      block()
    } finally {
      nativeCallbackGate.leave()
    }
  }

  override fun eventProperty(property: String) {
    deliverNativeCallback {
      if (property == "duration") publishDurationSample(null)
      propBoolean.emit(property, null)
      propString.emit(property, null)
      propDouble.emit(property, null)
      propFloat.emit(property, null)
      propLong.emit(property, null)
      propInt.emit(property, null)
      propNode.emit(property, null)
      observerSnapshot().forEach { observer -> runCatching { observer.eventProperty(property) } }
    }
  }

  override fun eventProperty(
    property: String,
    value: Long,
  ) {
    deliverNativeCallback {
      if (shouldSuppressTimelineUpdate(property)) {
        if (property == "duration") publishDurationSample(null)
        propLong.emit(property, null)
        propInt.emit(property, null)
        propDouble.emit(property, null)
        propFloat.emit(property, null)
        return
      }
      if (property == "duration") publishDurationSample(value.toDouble())
      propLong.emit(property, value)
      propInt.emit(property, value.toInt())
      // mpv delivers a single format per observed property. Mirror numeric values into the
      // other numeric channels so a Double consumer cannot starve the Int readers (and vice
      // versa) for duration/time-pos, which left the mini player's progress bar frozen.
      propDouble.emit(property, value.toDouble())
      propFloat.emit(property, value.toFloat())
      observerSnapshot().forEach { observer -> runCatching { observer.eventProperty(property, value) } }
    }
  }

  override fun eventProperty(
    property: String,
    value: Boolean,
  ) {
    deliverNativeCallback {
      val effectiveValue =
        if (property == "pause" && _state.value.phase == PlaybackPhase.LOADING) _state.value.paused else value
      if (property == "pause") updateState { it.copy(paused = effectiveValue) }
      propBoolean.emit(property, effectiveValue)
      observerSnapshot().forEach { observer -> runCatching { observer.eventProperty(property, effectiveValue) } }
    }
  }

  override fun eventProperty(
    property: String,
    value: String,
  ) {
    deliverNativeCallback {
      propString.emit(property, value)
      observerSnapshot().forEach { observer -> runCatching { observer.eventProperty(property, value) } }
    }
  }

  override fun eventProperty(
    property: String,
    value: Double,
  ) {
    deliverNativeCallback {
      if (shouldSuppressTimelineUpdate(property)) {
        if (property == "duration") publishDurationSample(null)
        propDouble.emit(property, null)
        propFloat.emit(property, null)
        propLong.emit(property, null)
        propInt.emit(property, null)
        return
      }
      if (property == "duration") publishDurationSample(value)
      propDouble.emit(property, value)
      propFloat.emit(property, value.toFloat())
      if (!value.isNaN() && !value.isInfinite()) {
        propLong.emit(property, value.toLong())
        propInt.emit(property, value.toInt())
      }
      observerSnapshot().forEach { observer -> runCatching { observer.eventProperty(property, value) } }
    }
  }

  override fun eventProperty(
    property: String,
    value: MPVNode,
  ) {
    deliverNativeCallback {
      propNode.emit(property, value)
      observerSnapshot().forEach { observer -> runCatching { observer.eventProperty(property, value) } }
    }
  }

  override fun event(
    eventId: Int,
    data: MPVNode,
  ) {
    deliverNativeCallback {
      val shouldForward =
        nativeLock.withLock {
          if (retiringCore || !nativeCoreReady) return@withLock false

          when (eventId) {
            MPVLib.MpvEvent.MPV_EVENT_START_FILE -> {
              // loadfile 'replace' commands can coalesce inside one mpv dispatch batch, in which case
              // mpv only ever starts the newest target and emits a single START_FILE for it. Any
              // per-load FIFO desyncs permanently on that skip, so the started file is always
              // attributed to the latest requested generation.
              if (_state.value.phase != PlaybackPhase.STOPPING) {
                updateState { it.copy(phase = PlaybackPhase.LOADING, activeGeneration = it.generation) }
              }
              true
            }
            MPVLib.MpvEvent.MPV_EVENT_FILE_LOADED -> {
              val current = _state.value
              interpolationRestartLoadFence?.let { fence ->
                if (loadedGeneration == current.generation || !MpvRestartLoadFencePolicy.accepts(
                    fence, current.generation, MPVLib.getPropertyString("path"),
                    MPVLib.getPropertyInt("track-list/count") ?: 0)) {
                  return@withLock false
                }
              }
              if (current.phase == PlaybackPhase.STOPPING) {
                runCatching { MPVLib.command("stop") }
                return@withLock true
              }
              loadedGeneration = current.generation
              loadedPlaybackItem = current.currentItem
              loadedAudiobookEnded = false
              loadedAudiobookDurationMs = ((MPVLib.getPropertyDouble("duration") ?: 0.0) * 1000).toLong().coerceAtLeast(0)
              current.currentItem?.let { AudiobookPlayback.onFileLoaded(it, current.generation) }
              val restoringPosition = pendingPositionRestoreGeneration == current.generation
              val appliedPaused = restoringPosition || desiredPaused
              // Track/decoder replacement is now complete. Apply the latest user/service intent
              // once instead of allowing pause writes to race the load operation. Saved-position
              // loads stay paused until PlayerActivity finishes the database lookup and seek.
              MPVLib.setPropertyBoolean("pause", appliedPaused)
              // Surface ownership is the source of truth at this boundary. Activity observers can
              // detach during recreation, and deferred-generation bookkeeping only covers loads that
              // started without video. Repair a disabled selection before exposing READY so an
              // attached player cannot remain on a black frame with audio.
              if (current.surfaceAttached && current.currentItem?.isDefinitelyAudioOnly() != true) {
                val selectedVideoTrack = MPVLib.getPropertyInt("vid")
                if (selectedVideoTrack == null || selectedVideoTrack <= 0) {
                  MPVLib.setPropertyString("vid", "auto")
                }
                if (deferredVideoSelectionGeneration == current.generation) {
                  deferredVideoSelectionGeneration = null
                }
              }
              updateState {
                it.copy(
                  phase =
                    if (restoringPosition) {
                      PlaybackPhase.LOADING
                    } else if (it.phase == PlaybackPhase.BACKGROUND) {
                      PlaybackPhase.BACKGROUND
                    } else {
                      PlaybackPhase.READY
                    },
                  activeGeneration = it.generation,
                  paused = appliedPaused,
                  error = null,
                )
              }
              if (!restoringPosition) publishTimelinePropertiesLocked()
              propBoolean.emit("pause", appliedPaused)
              restoreSuspendedVideoTrackLocked()
              // Some audio-only demuxers do not emit PLAYBACK_RESTART reliably. Keep the normal
              // restart restoration, but also provide a delayed FILE_LOADED fallback so the
              // transition guard cannot leave the first music item permanently muted.
              schedulePlaybackTransitionAudioGuardRestoreLocked(750L)
              true
            }
            MPVLib.MpvEvent.MPV_EVENT_PLAYBACK_RESTART -> {
              scheduleSeekAudioGuardRestoreLocked(SEEK_AUDIO_RESTORE_DELAY_MS)
              if (_state.value.phase != PlaybackPhase.STOPPING) {
                schedulePlaybackTransitionAudioGuardRestoreLocked(PLAYBACK_TRANSITION_AUDIO_RESTORE_DELAY_MS)
              }
              true
            }
            MPVLib.MpvEvent.MPV_EVENT_END_FILE -> {
              val current = _state.value
              if (current.phase == PlaybackPhase.STOPPING) {
                if (parseEndFileReason(data) == EndFileReason.REDIRECT) {
                  runCatching { MPVLib.command("stop") }
                } else {
                  finalizeStopLocked()
                }
                return@withLock true
              }
              if (current.activeGeneration == current.generation) {
                val reason = parseEndFileReason(data)
                if (reason == EndFileReason.EOF) AudiobookPlayback.capture(reachedEnd = true)
                if (reason == EndFileReason.REDIRECT && loadedGeneration != current.generation) {
                  // Redirects emit END_FILE before mpv starts the resolved target. Preserve LOADING;
                  // the following START_FILE belongs to the same app-level generation.
                  updateState { it.copy(activeGeneration = 0L) }
                } else {
                  val failedBeforeReady = loadedGeneration != current.generation
                  val isFailure =
                    reason == EndFileReason.ERROR ||
                      (failedBeforeReady && reason !in setOf(EndFileReason.STOP, EndFileReason.QUIT))
                  val error =
                    if (isFailure) {
                      parseEndFileError(data)
                        ?: "Playback ended before the media became ready (${reason.name.lowercase()})"
                    } else {
                      null
                    }
                  if (isFailure) {
                    Log.w(
                      TAG,
                      "Load generation ${current.generation} failed before FILE_LOADED: $error; " +
                        "event=${runCatching { data.toJson() }.getOrDefault("unavailable")}",
                    )
                  }
                  updateState {
                    it.copy(
                      phase = if (isFailure) PlaybackPhase.ERROR else PlaybackPhase.IDLE,
                      activeGeneration = 0L,
                      paused = true,
                      error = error,
                    )
                  }
                  propBoolean.emit("pause", true)
                  clearTimelinePropertiesLocked()
                }
              }
              true
            }
            MPVLib.MpvEvent.MPV_EVENT_SHUTDOWN -> {
              loadedPlaybackItem = null
              loadedAudiobookEnded = false
              loadedAudiobookDurationMs = 0L
              releaseActiveNetworkStream()
              releaseAuxiliaryNetworkStreams()
              releaseRetainedHandoffStream()
              suspendedVideoTrack = null
              deferredVideoSelectionGeneration = null
              desiredPaused = true
              loadedGeneration = 0L
              defaultUserAgent = null
              pendingPositionRestoreGeneration = 0L
              pendingPositionRestoreOverride = null
              initialPositionGeneration = 0L
              pendingStopClearQueue = false
              clearSeekAudioGuardLocked(restoreMute = false)
              clearPlaybackTransitionAudioGuardLocked(restoreMute = false)
              resetAmbientShaderTrackingLocked()
              initialized = false
              nativeCoreReady = false
              clearTimelinePropertiesLocked()
              updateState { it.copy(phase = PlaybackPhase.UNINITIALIZED, surfaceAttached = false, paused = true) }
              true
            }
            else -> true
          }
        }

      if (shouldForward) {
        observerSnapshot().forEach { observer -> runCatching { observer.event(eventId, data) } }
      }
    }
  }

  private fun shouldSuppressTimelineUpdate(property: String): Boolean =
    property in TIMELINE_PROPERTIES && _state.value.phase == PlaybackPhase.LOADING

  private fun clearTimelinePropertiesLocked() {
    TIMELINE_PROPERTIES.forEach { property ->
      propInt.emit(property, null)
      propLong.emit(property, null)
      propDouble.emit(property, null)
      propFloat.emit(property, null)
    }
  }

  private fun publishTimelinePropertiesLocked() {
    TIMELINE_PROPERTIES.forEach { property ->
      val value = MPVLib.getPropertyDouble(property)
      if (property == "duration") publishDurationSampleLocked(value)
      propInt.emit(property, value?.toInt())
      propLong.emit(property, value?.toLong())
      propDouble.emit(property, value)
      propFloat.emit(property, value?.toFloat())
      observerSnapshot().forEach { observer ->
        runCatching {
          if (value == null) observer.eventProperty(property) else observer.eventProperty(property, value)
        }
      }
    }
  }

  private fun parseEndFileReason(data: MPVNode): EndFileReason {
    val reasonNode = data["reason"]
    return reasonNode?.asString()?.lowercase()?.let { reason ->
      when (reason) {
        "eof" -> EndFileReason.EOF
        "stop" -> EndFileReason.STOP
        "quit" -> EndFileReason.QUIT
        "error" -> EndFileReason.ERROR
        "redirect" -> EndFileReason.REDIRECT
        else -> EndFileReason.UNKNOWN
      }
    } ?: when (reasonNode?.asInt()?.toInt()) {
      0 -> EndFileReason.EOF
      2 -> EndFileReason.STOP
      3 -> EndFileReason.QUIT
      4 -> EndFileReason.ERROR
      5 -> EndFileReason.REDIRECT
      else -> EndFileReason.UNKNOWN
    }
  }

  /** Only a matching END_FILE reason=eof may drive repeat, queue advance, or close-after-end. */
  internal fun isNaturalEndFile(data: MPVNode): Boolean = parseEndFileReason(data) == EndFileReason.EOF

  private fun parseEndFileError(data: MPVNode): String? =
    sequenceOf(data["error"], data["file_error"])
      .mapNotNull { node -> node?.asString() ?: node?.asInt()?.toString() }
      .firstOrNull { value -> value.isNotBlank() && value != "0" }

  /**
   * Rapid keyframe/exact seeks can expose tiny decoded audio fragments between decoder flushes,
   * which sounds like echo/warble while scrubbing. Temporarily mute only the active seek window;
   * the user's original mute state is restored after mpv reports playback restart.
   */
  private fun beginSeekAudioGuardLocked() {
    if (_state.value.paused || _state.value.phase !in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND)) return

    if (seekAudioGuardPreviousMute == null) {
      val wasMuted = MPVLib.getPropertyBoolean("mute") ?: false
      seekAudioGuardPreviousMute = wasMuted
      if (!wasMuted) runCatching { MPVLib.setPropertyBoolean("mute", true) }
    }

    seekAudioGuardToken++
    scheduleSeekAudioGuardRestoreLocked(SEEK_AUDIO_FALLBACK_RESTORE_MS)
  }

  private fun scheduleSeekAudioGuardRestoreLocked(delayMs: Long) {
    if (seekAudioGuardPreviousMute == null) return
    val token = seekAudioGuardToken
    seekAudioGuardHandler.postDelayed(
      {
        nativeLock.withLock {
          if (!initialized || token != seekAudioGuardToken) return@withLock
          clearSeekAudioGuardLocked(restoreMute = true)
        }
      },
      delayMs,
    )
  }

  private fun clearSeekAudioGuardLocked(restoreMute: Boolean) {
    val previousMute = seekAudioGuardPreviousMute
    seekAudioGuardPreviousMute = null
    seekAudioGuardToken++
    if (restoreMute && initialized && previousMute != null) {
      runCatching { MPVLib.setPropertyBoolean("mute", previousMute) }
    }
  }

  /**
   * Mutes only decoder/output transitions. Unlike the seek guard this can span stop -> next load,
   * which guarantees that an Android AudioTrack cannot drain a stale tail after quit and that the
   * first audible samples of a new file are from its settled timeline/track state.
   */
  private fun beginPlaybackTransitionAudioGuardLocked(canRestore: Boolean) {
    val guardAlreadyActive = playbackTransitionAudioGuardPreviousMute != null
    if (!guardAlreadyActive) {
      // Closing or replacing media can overlap the short seek guard. In that window mpv reports
      // mute=true even when the user was unmuted. Preserve the pre-seek value so a later load does
      // not restore the temporary guard mute and remain permanently silent.
      playbackTransitionAudioGuardPreviousMute =
        if (canRestore) {
          // A recoverable replacement load must not sample MPV's current mute property: it may
          // still be the temporary mute from the outgoing handoff. Only an active seek guard can
          // represent a user-visible mute state here; otherwise the incoming item must restore
          // audible playback.
          seekAudioGuardPreviousMute ?: false
        } else {
          seekAudioGuardPreviousMute ?: (MPVLib.getPropertyBoolean("mute") ?: false)
        }
    }
    // A replacement load can arrive before the previous guard's delayed restore. Its true value
    // is the guard's temporary mute, not a user selection; carrying it into the new generation
    // makes every subsequent item restore mute=true and leaves video playing without audio.
    if (canRestore && guardAlreadyActive && playbackTransitionAudioGuardPreviousMute == true) {
      playbackTransitionAudioGuardPreviousMute = false
    }
    runCatching { MPVLib.setPropertyBoolean("mute", true) }
    playbackTransitionAudioGuardCanRestore = canRestore
    playbackTransitionAudioGuardToken++
  }

  private fun schedulePlaybackTransitionAudioGuardRestoreLocked(delayMs: Long) {
    if (playbackTransitionAudioGuardPreviousMute == null || !playbackTransitionAudioGuardCanRestore) return
    val token = ++playbackTransitionAudioGuardToken
    playbackTransitionAudioGuardHandler.postDelayed(
      {
        nativeLock.withLock {
          if (!initialized || token != playbackTransitionAudioGuardToken) return@withLock
          clearPlaybackTransitionAudioGuardLocked(restoreMute = true)
        }
      },
      delayMs,
    )
  }

  private fun clearPlaybackTransitionAudioGuardLocked(restoreMute: Boolean) {
    val previousMute = playbackTransitionAudioGuardPreviousMute
    playbackTransitionAudioGuardPreviousMute = null
    playbackTransitionAudioGuardCanRestore = false
    playbackTransitionAudioGuardToken++
    if (restoreMute && initialized && previousMute != null) {
      runCatching { MPVLib.setPropertyBoolean("mute", previousMute) }
    }
  }

  private fun handleAmbientShaderCommandLocked(command: Array<out String>): Boolean {
    if (command.size < 3 || command[0] != "change-list" || command[1] != "glsl-shaders") return false

    val action = command[2]
    if (action == "clr") {
      if (activeAmbientShaderPaths.isNotEmpty()) resetActiveAmbientScaleLocked()
      activeAmbientShaderPaths.clear()
      MPVLib.command(*command)
      return true
    }

    val path = command.getOrNull(3) ?: return false
    val isAmbient = isAmbientShaderPath(path)

    if (action == "set" && !isAmbient && activeAmbientShaderPaths.isNotEmpty()) {
      resetActiveAmbientScaleLocked()
      activeAmbientShaderPaths.clear()
      MPVLib.command(*command)
      return true
    }
    if (!isAmbient) return false

    when (action) {
      "remove" -> {
        // Reset first so there is never a rendered frame with Ambient's expanded source quad but
        // without the remapping shader that restores the original picture in the centre.
        resetActiveAmbientScaleLocked()
        activeAmbientShaderPaths.remove(path)
        MPVLib.command(*command)
      }
      "append", "add", "pre", "set" -> {
        // A cancelled/debounced Ambient coroutine may finish its file write after Ambient was turned
        // off. Identity scale is the process-wide teardown state, so never let that late shader
        // resurrect itself. This is especially important for Flow because SCALE_X/Y are baked into
        // the GLSL and can crop the centre picture even after the real video scale was reset.
        if (ambientScaleIsIdentityLocked()) {
          activeAmbientShaderPaths.remove(path)
          resetActiveAmbientScaleLocked()
          Log.w(TAG, "Ignored stale Ambient shader install while scale is identity: $path")
          return true
        }

        // Install the shader first. Only then expose the staged scale values to the renderer.
        MPVLib.command(*command)
        if (action == "set") activeAmbientShaderPaths.clear()
        activeAmbientShaderPaths += path
        applyDesiredAmbientScaleLocked()
      }
      else -> return false
    }
    return true
  }

  private fun isAmbientShaderPath(path: String): Boolean {
    val fileName = path.substringAfterLast('/').substringAfterLast('\\')
    return fileName.startsWith(AMBIENT_SHADER_PREFIX) && fileName.endsWith(AMBIENT_SHADER_SUFFIX)
  }

  private fun ambientScaleIsIdentityLocked(): Boolean =
    kotlin.math.abs(desiredAmbientScaleX - 1.0) <= AMBIENT_SCALE_EPSILON &&
      kotlin.math.abs(desiredAmbientScaleY - 1.0) <= AMBIENT_SCALE_EPSILON

  private fun clearAmbientShadersLocked(resetDesired: Boolean) {
    // Reset the real video quad before removing OUTPUT remappers. This avoids exposing a single
    // expanded/cropped frame during teardown.
    resetActiveAmbientScaleLocked()

    val stalePaths = activeAmbientShaderPaths.toList()
    activeAmbientShaderPaths.clear()
    if (!MpvConfigOverridePolicy.isOwnedByMpvConf("glsl-shaders")) {
      stalePaths.forEach { path ->
        runCatching { MPVLib.command("change-list", "glsl-shaders", "remove", path) }
          .onFailure { error -> Log.w(TAG, "Failed to remove stale Ambient shader $path", error) }
      }
    }

    if (resetDesired) {
      desiredAmbientScaleX = 1.0
      desiredAmbientScaleY = 1.0
    }
  }

  private fun applyDesiredAmbientScaleLocked() {
    // Bypass the interceptor — we already hold the staged values and need them applied
    // to the renderer immediately after the ambient shader has been installed.
    if (!MpvConfigOverridePolicy.isOwnedByMpvConf("video-scale-x")) {
      MPVLib.setPropertyDouble("video-scale-x", desiredAmbientScaleX)
    }
    if (!MpvConfigOverridePolicy.isOwnedByMpvConf("video-scale-y")) {
      MPVLib.setPropertyDouble("video-scale-y", desiredAmbientScaleY)
    }
  }

  private fun resetActiveAmbientScaleLocked() {
    if (!MpvConfigOverridePolicy.isOwnedByMpvConf("video-scale-x")) {
      runCatching { MPVLib.setPropertyDouble("video-scale-x", 1.0) }
    }
    if (!MpvConfigOverridePolicy.isOwnedByMpvConf("video-scale-y")) {
      runCatching { MPVLib.setPropertyDouble("video-scale-y", 1.0) }
    }
  }

  private fun resetAmbientShaderTrackingLocked() {
    activeAmbientShaderPaths.clear()
    desiredAmbientScaleX = 1.0
    desiredAmbientScaleY = 1.0
  }

  private fun suspendVideoTrackForSurfaceLossLocked() {
    val current = _state.value
    if (current.phase !in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND)) return
    val activeHardwareDecoder = MPVLib.getPropertyString("hwdec-current").orEmpty()
    val isMediaCodec = activeHardwareDecoder.contains("mediacodec", ignoreCase = true)
    if (!isMediaCodec && !mutedForTeardown) return
    val activeVid = MPVLib.getPropertyInt("vid") ?: -1
    if (activeVid > 0) {
      suspendedVideoTrack = SuspendedVideoTrack(activeVid, current.generation)
      // Stop video decoding before the ANativeWindow disappears when MediaCodec requires it,
      // or during explicit exit teardown so software decoders do not spawn threads against
      // vo=null. Keep software-decoded `vid` unchanged across normal surface handoffs so mpv
      // does not discard cached packets and refetch HTTP data.
      runCatching { MPVLib.setPropertyString("vid", "no") }
    }
  }

  private fun restoreSuspendedVideoTrackLocked() {
    val suspended = suspendedVideoTrack ?: return
    val current = _state.value
    if (suspended.generation != current.generation) {
      suspendedVideoTrack = null
      return
    }
    if (!current.surfaceAttached || current.phase !in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND)) return

    runCatching { MPVLib.setPropertyInt("vid", suspended.id) }
      .onSuccess {
        suspendedVideoTrack = null
        Log.d(TAG, "Restored video track ${suspended.id} after Surface reattachment")
      }.onFailure { error ->
        Log.w(TAG, "Failed to restore video track ${suspended.id} after Surface reattachment", error)
      }
  }

  /**
   * Resolves a queued item for Native Media3 as well as MPV. Network-browser items use the
   * credential-free custom URI and must be registered with the app proxy before Media3 can open
   * them; the registration is retained as the active stream until the next playback transition.
   */
  fun resolvePlayableUriForNative(item: PlaybackItem, retainPreviousStream: Boolean = false): String {
    if (retainPreviousStream) {
      // The paused MPV instance keeps reading the stream registered for it; keep that token and
      // its connections alive so a failed Native handoff can resume MPV on the same URL.
      val (previous, displaced) =
        nativeLock.withLock {
          val active = activeNetworkStream.also { activeNetworkStream = null }
          val old =
            if (active != null) retainedHandoffStream.also { retainedHandoffStream = active } else null
          active to old
        }
      if (displaced != null && displaced !== previous) releaseNetworkStream(displaced)
    } else {
      releaseActiveNetworkStream()
      val abandoned = nativeLock.withLock { retainedHandoffStream.also { retainedHandoffStream = null } }
      abandoned?.let(::releaseNetworkStream)
    }
    // Keep MediaStore content URIs for Media3. ContentDataSource can obtain the provider's
    // descriptor directly; converting this back to file:// reintroduces the slow FUSE path.
    if (item.playableUri.startsWith("content://")) return item.playableUri
    if (item.originalUri.startsWith("content://")) return item.originalUri
    val resolved = resolvePlayableUri(item)
    nativeLock.withLock { activeNetworkStream = resolved.registration }
    return resolved.uri
  }

  /** Drops the MPV handoff stream once Native has rendered its first frame. */
  fun releaseRetainedHandoffStream() {
    val retained = nativeLock.withLock { retainedHandoffStream.also { retainedHandoffStream = null } }
    retained?.let(::releaseNetworkStream)
  }

  /** Restores the retained MPV stream after a failed Native handoff and releases Native's stream. */
  fun restoreRetainedNetworkStreamForMpv() {
    val released = mutableListOf<NetworkStreamRegistration>()
    nativeLock.withLock {
      val retained = retainedHandoffStream
      retainedHandoffStream = null
      if (retained != null) {
        activeNetworkStream?.takeIf { it !== retained }?.let(released::add)
        activeNetworkStream = retained
      }
    }
    released.forEach(::releaseNetworkStream)
  }

  /**
   * Routes plain http(s) direct links through the parallel-range proxy when the server supports
   * byte ranges; returns null (callers fall back to the plain URL) for anything else. mpv opens
   * the loopback URL, so remote credentials-free links gain multi-connection throughput.
   */
  private fun resolveDirectLinkViaProxy(item: PlaybackItem): ResolvedPlayable? {
    val url = item.playableUri
    if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return null
    // Loopback URLs belong to our own relays (torrent bridge, network streaming proxy, HLS
    // proxy, and the DirectLinkProxy itself). Feeding one relay into another adds a local hop
    // that destroys the torrent bridge's sequential piece prefetch, so never re-proxy them.
    if (DirectLinkProxy.isLoopbackUrl(url)) return null
    val headers = item.headers
    // Network I/O must stay off the main thread (field log: NetworkOnMainThreadException from
    // this probe). On a background caller thread it runs inline; from the main thread we block
    // an IO worker instead.
    val eligibility =
      if (Looper.myLooper() == Looper.getMainLooper()) {
        kotlinx.coroutines.runBlocking(Dispatchers.IO) { DirectLinkProxy.probe(url, headers) }
      } else {
        DirectLinkProxy.probe(url, headers)
      } ?: return null
    val proxy = DirectLinkProxy.getInstance()
    val proxyUrl =
      proxy.register(
        url = url,
        fileSize = eligibility.contentLength,
        mimeType = item.mimeType ?: "application/octet-stream",
        headers = headers,
      )
    Log.d(TAG, "Routing direct link through DirectLinkProxy (parallel range fetch)")
    return ResolvedPlayable(
      proxyUrl,
      NetworkStreamRegistration(directLinkProxy = proxy, streamId = proxyUrl),
    )
  }

  /**
   * Opens a ZIP entry in place. SAF archives are exposed through a descriptor that stays open for
   * the load; the session closes it when the stream is released.
   */
  private suspend fun resolveArchivePlayback(item: PlaybackItem): ResolvedPlayable {
    val context = applicationContext ?: error("Application context is unavailable for ZIP playback")
    val opened = arrayOfNulls<ZipArchiveMedia.OpenedPlayback>(1)
    try {
      withContext(Dispatchers.IO) {
        ZipArchiveMedia.openPlayback(context, item.playableUri).also { opened[0] = it }
      }
    } catch (error: Throwable) {
      // Covers the window between the block finishing and withContext resuming: a cancellation
      // there discards the result, and the descriptor would otherwise leak.
      opened[0]?.descriptor?.let { descriptor -> runCatching { descriptor.close() } }
      opened[0] = null
      throw error
    }
    val resolved = opened[0] ?: throw CancellationException("ZIP entry open cancelled")
    return ResolvedPlayable(
      resolved.uri,
      NetworkStreamRegistration(
        streamId = "archive-${streamSequence.incrementAndGet()}",
        archiveDescriptor = resolved.descriptor,
      ),
    )
  }

  private fun resolvePlayableUri(item: PlaybackItem): ResolvedPlayable {
    // A ZIP entry opened before the lock is used as-is when it is still the selected item.
    pendingPreparedEntry?.let { prepared ->
      pendingPreparedEntry = null
      if (prepared.playableUri == item.playableUri) return prepared.resolved
      prepared.resolved.registration?.let(::releaseNetworkStream)
    }
    // ZIP entries play in place: the archive is opened directly (a held descriptor for SAF
    // sources) and mpv's libarchive demuxer reads the entry, so nothing is copied to app storage.
    if (ZipArchiveMedia.isPlaybackUri(item.playableUri)) {
      return runBlocking { resolveArchivePlayback(item) }
    }
    val reference =
      NetworkPlaybackUri.parse(item.playableUri)
        ?: item.networkSource?.let { source ->
          NetworkPlaybackUri.parse(NetworkPlaybackUri.create(source.connectionId, source.relativePath))
        }
    if (reference != null) {
      val proxy = NetworkStreamingProxy.getInstance()
      val streamId = "playback-${streamSequence.incrementAndGet()}"
      val uri =
        proxy.registerStream(
          streamId = streamId,
          connectionId = reference.connectionId,
          filePath = reference.path.value,
          mimeType = item.mimeType ?: "application/octet-stream",
        )
      return ResolvedPlayable(uri, NetworkStreamRegistration(proxy = proxy, streamId = streamId))
    }

    if (M3uPlaybackPolicy.shouldProxyHls(item.playableUri, item.mimeType)) {
      val hlsProxy = HlsStreamingProxy.getInstance()
      val streamId = "hls-${streamSequence.incrementAndGet()}"
      val userAgent = PlaybackHttpHeaders.userAgent(item.headers)
      val uri =
        hlsProxy.registerStream(
          streamId = streamId,
          sourceUrl = item.playableUri,
          headers = item.headers,
          userAgent = userAgent,
        )
      Log.d(TAG, "Routing HLS stream through HlsStreamingProxy: $uri")
      return ResolvedPlayable(uri, NetworkStreamRegistration(hlsProxy = hlsProxy, streamId = streamId))
    }

    resolveDirectLinkViaProxy(item)?.let { return it }

    // fdclose:// descriptors are single-use: mpv closes them after their first load. Replays
    // of queue items or persisted sessions must re-open a fresh descriptor from the content URI.
    if (item.playableUri.startsWith("fd://") && item.originalUri.startsWith("content://")) {
      val context = applicationContext ?: error("Application context is unavailable for content URI playback")
      val refreshedUri =
        Uri.parse(NetworkPlaybackUri.normalize(item.originalUri)).openContentFd(context)
          ?: error("Unable to reopen content URI for playback")
      return ResolvedPlayable(refreshedUri,
        ownedFd = refreshedUri.takeIf { it.startsWith("fd://") }?.removePrefix("fd://")?.toIntOrNull())
    }

    // Resolve provider URIs off the Activity thread. A provider may expose a descriptor without a
    // directly readable filesystem path; openContentFd returns a fresh fd:// in that case. The
    // load path converts owned descriptors to fdclose:// while the queue retains its durable URI.
    val context = applicationContext
    if (context != null) {
      val resolvedContentUri = sequenceOf(item.playableUri, item.originalUri)
        .filter { candidate -> candidate.startsWith("content://") }
        .firstNotNullOfOrNull { candidate ->
          Uri.parse(NetworkPlaybackUri.normalize(candidate)).openContentFd(context)
        }
      if (resolvedContentUri != null) {
        val ownedFd = resolvedContentUri.takeIf { it.startsWith("fd://") }
          ?.removePrefix("fd://")?.toIntOrNull()
        return ResolvedPlayable(resolvedContentUri, ownedFd = ownedFd)
      }
    }
    if (item.playableUri.startsWith("content://")) return ResolvedPlayable(item.playableUri)
    if (item.originalUri.startsWith("content://")) return ResolvedPlayable(item.originalUri)
    // Queue snapshots may retain raw local paths. Uri.parse(path) treats `#` as a fragment,
    // so convert only at the load boundary and keep the durable queue identity unchanged.
    return ResolvedPlayable(PlaybackUriPolicy.playableUriString(item.playableUri))
  }

  private suspend fun resolvePlayableUriBounded(item: PlaybackItem): ResolvedPlayable {
    // The MPV load path goes through this resolver, so ZIP entries must be opened here too:
    // without it the raw `archive://content://...|entry` URI reached mpv and failed to load.
    if (ZipArchiveMedia.isPlaybackUri(item.playableUri)) {
      return resolveArchivePlayback(item)
    }
    val reference =
      NetworkPlaybackUri.parse(item.playableUri)
        ?: item.networkSource?.let { source ->
          NetworkPlaybackUri.parse(NetworkPlaybackUri.create(source.connectionId, source.relativePath))
        }
    if (reference != null) {
      val proxy = NetworkStreamingProxy.getInstance()
      val streamId = "playback-${streamSequence.incrementAndGet()}"
      val uri =
        proxy.registerStream(
          streamId = streamId,
          connectionId = reference.connectionId,
          filePath = reference.path.value,
          mimeType = item.mimeType ?: "application/octet-stream",
        )
      return ResolvedPlayable(uri, NetworkStreamRegistration(proxy = proxy, streamId = streamId))
    }

    if (M3uPlaybackPolicy.shouldProxyHls(item.playableUri, item.mimeType)) {
      val hlsProxy = HlsStreamingProxy.getInstance()
      val streamId = "hls-${streamSequence.incrementAndGet()}"
      val userAgent = PlaybackHttpHeaders.userAgent(item.headers)
      val uri =
        hlsProxy.registerStream(
          streamId = streamId,
          sourceUrl = item.playableUri,
          headers = item.headers,
          userAgent = userAgent,
        )
      return ResolvedPlayable(uri, NetworkStreamRegistration(hlsProxy = hlsProxy, streamId = streamId))
    }

    kotlinx.coroutines.withContext(Dispatchers.IO) { resolveDirectLinkViaProxy(item) }?.let { return it }

    val context = applicationContext
    if (item.playableUri.startsWith("fd://") && item.originalUri.startsWith("content://")) {
      val resolved = context?.let { openContentUriBounded(item.originalUri, it) }
        ?: error("Unable to reopen content URI for playback")
      return ResolvedPlayable(resolved, ownedFd = resolved.fdNumberOrNull())
    }
    if (context != null) {
      val candidates = sequenceOf(item.playableUri, item.originalUri)
        .filter { it.startsWith("content://") }
        .distinct()
      for (candidate in candidates) {
        val resolved = openContentUriBounded(candidate, context) ?: continue
        return ResolvedPlayable(resolved, ownedFd = resolved.fdNumberOrNull())
      }
    }
    if (item.playableUri.startsWith("content://")) return ResolvedPlayable(item.playableUri)
    if (item.originalUri.startsWith("content://")) return ResolvedPlayable(item.originalUri)
    return ResolvedPlayable(item.playableUri)
  }

  private suspend fun openContentUriBounded(uri: String, context: Context): String? {
    val opened = AtomicReference<String?>(null)
    val cancelled = AtomicBoolean(false)
    val outcome =
      BoundedProviderIo.readWithStatus(
        timeoutMs = 4_000L,
        fallback = null,
        onCancellation = {
          cancelled.set(true)
          opened.getAndSet(null)?.closeOwnedFdUri()
        },
      ) {
        val resolved =
          Uri.parse(NetworkPlaybackUri.normalize(uri)).normalizeScheme().openContentFd(
            context,
            shouldAbort = { cancelled.get() || Thread.currentThread().isInterrupted },
          )
        opened.set(resolved)
        if (cancelled.get() || Thread.currentThread().isInterrupted) {
          opened.getAndSet(null)?.closeOwnedFdUri()
          null
        } else {
          resolved
        }
      }
    return when (outcome.status) {
      BoundedProviderIo.ReadStatus.COMPLETED -> {
        opened.compareAndSet(outcome.value, null)
        outcome.value
      }
      BoundedProviderIo.ReadStatus.TIMED_OUT -> error("Timed out opening content URI for playback")
      BoundedProviderIo.ReadStatus.SATURATED -> error("Content provider I/O is saturated; retry playback")
      BoundedProviderIo.ReadStatus.FAILED -> throw outcome.error ?: IllegalStateException("Content URI open failed")
    }
  }

  private fun String.fdNumberOrNull(): Int? =
    takeIf { it.startsWith("fd://") }?.removePrefix("fd://")?.toIntOrNull()

  private fun String.closeOwnedFdUri() {
    fdNumberOrNull()?.let { fd -> runCatching { android.os.ParcelFileDescriptor.adoptFd(fd).close() } }
  }

  private fun releaseActiveNetworkStream() {
    val registration = nativeLock.withLock { activeNetworkStream.also { activeNetworkStream = null } }
    registration?.let(::releaseNetworkStream)
  }

  private fun releaseActiveNetworkStreamLocked() {
    val registration = activeNetworkStream
    activeNetworkStream = null
    registration?.let(::releaseNetworkStream)
  }

  private fun releaseAuxiliaryNetworkStreams() {
    val registrations =
      nativeLock.withLock {
        auxiliaryNetworkStreams.values.toList().also { auxiliaryNetworkStreams.clear() }
      }
    registrations.forEach(::releaseNetworkStream)
  }

  private fun releaseAuxiliaryNetworkStreamsLocked() {
    val registrations = auxiliaryNetworkStreams.values.toList()
    auxiliaryNetworkStreams.clear()
    registrations.forEach(::releaseNetworkStream)
  }

  private fun releaseNetworkStream(registration: NetworkStreamRegistration) {
    runCatching {
      registration.proxy?.unregisterStream(registration.streamId)
      registration.hlsProxy?.unregisterStream(registration.streamId)
      registration.directLinkProxy?.unregister(registration.streamId)
      registration.archiveDescriptor?.let { descriptor ->
        // mpv can still be reading the outgoing entry while the next one loads, so a hard close on
        // switch breaks next/previous; release the descriptor shortly after playback moved on.
        archiveDescriptorReleaser.launch {
          kotlinx.coroutines.delay(ARCHIVE_DESCRIPTOR_LINGER_MS)
          runCatching { descriptor.close() }
        }
      }
    }.onFailure { error -> Log.w(TAG, "Failed to release network stream", error) }
  }

  private fun observerSnapshot(): List<MPVLib.EventObserver> = observers.toList()

  /** Re-register property flows when a previously destroyed native core is recreated. */
  private fun reobserveTrackedProperties() {
    propBoolean.reobserve()
    propString.reobserve()
    propDouble.reobserve()
    propFloat.reobserve()
    propLong.reobserve()
    propInt.reobserve()
    propNode.reobserve()
  }

  private inline fun <T> withCore(
    default: T,
    allowInitializing: Boolean = true,
    block: () -> T,
  ): T = nativeLock.withLock {
    val initializingOnLifecycleThread =
      allowInitializing && _state.value.phase == PlaybackPhase.INITIALIZING &&
        nativeLifecycleLock.isHeldByCurrentThread
    if (retiringCore || (!initialized && !initializingOnLifecycleThread)) return@withLock default
    block()
  }

  private inline fun <T> withReadyCore(
    default: T,
    block: () -> T,
  ): T =
    nativeLock.withLock {
      if (!nativeCoreReady || retiringCore || (!initialized && !nativeLifecycleLock.isHeldByCurrentThread)) return@withLock default
      block()
    }

  /**
   * Reads a property only when the native lock is free.
   *
   * A subtitle hard update (`sub-ass-override`, `secondary-sub-ass-override`) re-decodes every
   * cached packet of both tracks and re-selects their demuxer streams while the style worker holds
   * this lock. UI paths must not queue behind that: they take the value they last wrote instead.
   */
  private inline fun <T> tryWithReadyCore(
    default: T,
    block: () -> T,
  ): T {
    if (!nativeLock.tryLock()) return default
    return try {
      if (!nativeCoreReady || retiringCore || (!initialized && !nativeLifecycleLock.isHeldByCurrentThread)) default else block()
    } finally {
      nativeLock.unlock()
    }
  }

  fun getPropertyIntNow(property: String): Int? = tryWithReadyCore(null) { MPVLib.getPropertyInt(property) }

  fun getPropertyBooleanNow(property: String): Boolean? = tryWithReadyCore(null) { MPVLib.getPropertyBoolean(property) }

  fun getPropertyFloatNow(property: String): Float? = tryWithReadyCore(null) { MPVLib.getPropertyFloat(property) }

  fun getPropertyStringNow(property: String): String? = tryWithReadyCore(null) { MPVLib.getPropertyString(property) }

  /** Non-blocking read for pollers: never parks a dispatcher worker on [nativeLock] during teardown. */
  fun getPropertyDoubleNow(property: String): Double? = tryWithReadyCore(null) { MPVLib.getPropertyDouble(property) }

  private inline fun updateState(transform: (PlaybackSessionState) -> PlaybackSessionState) {
    _state.update(transform)
  }
}
