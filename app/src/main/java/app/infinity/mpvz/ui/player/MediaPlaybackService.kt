/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

@file:Suppress("DEPRECATION")

package app.infinity.mpvz.ui.player

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaDescriptionCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.media.MediaBrowserServiceCompat
import androidx.media.session.MediaButtonReceiver
import app.infinity.mpvz.R
import app.infinity.mpvz.database.entities.PlaybackStateEntity
import app.infinity.mpvz.database.repository.PlaylistRepository
import app.infinity.mpvz.domain.playbackstate.repository.PlaybackStateRepository
import app.infinity.mpvz.domain.thumbnail.EmbeddedArtworkResolver
import app.infinity.mpvz.domain.thumbnail.LocalEmbeddedArtwork
import app.infinity.mpvz.domain.thumbnail.MusicArtworkPolicy
import app.infinity.mpvz.domain.torrent.TorrentStreamingEngine
import app.infinity.mpvz.preferences.AdvancedPreferences
import app.infinity.mpvz.preferences.AudioPreferences
import app.infinity.mpvz.preferences.BrowserPreferences
import app.infinity.mpvz.preferences.GesturePreferences
import app.infinity.mpvz.preferences.PlayerPreferences
import app.infinity.mpvz.repository.MediaFileRepository
import app.infinity.mpvz.ui.icons.Icons
import app.infinity.mpvz.utils.history.RecentlyPlayedOps
import app.infinity.mpvz.utils.media.MediaLibraryEvents
import app.infinity.mpvz.ui.widget.MusicPlayerWidgetProvider
import app.infinity.mpvz.utils.media.PlaybackStateEvents
import app.infinity.mpvz.utils.storage.FileTypeUtils
import `is`.xyz.mpv.MPVLib
import `is`.xyz.mpv.MPVNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.lang.ref.WeakReference
import java.util.Locale
import java.util.concurrent.locks.ReentrantLock
import kotlin.math.abs
import kotlin.math.ceil
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal fun shouldResetClosedAudioSessionForStartIntent(
  action: String?,
  identifier: String?,
  uri: String?,
): Boolean =
  (action == null || action == Intent.ACTION_VIEW) &&
    (!identifier.isNullOrBlank() || !uri.isNullOrBlank())

internal fun shouldResetClosedAudioSessionForMetadata(
  sessionState: PlaybackSessionState,
  closedSessionGeneration: Long?,
  identifier: String?,
  uri: String?,
): Boolean {
  if (closedSessionGeneration == null || sessionState.generation == closedSessionGeneration) return false
  val resolvedIdentifier = identifier?.takeIf { it.isNotBlank() }
  val resolvedUri = uri?.takeIf { it.isNotBlank() }
  if (sessionState.phase != PlaybackPhase.LOADING &&
    sessionState.phase != PlaybackPhase.READY &&
    sessionState.phase != PlaybackPhase.BACKGROUND
  ) return false
  val item = sessionState.currentItem ?: return false
  if (resolvedIdentifier == null && resolvedUri == null) return false
  return MediaSessionItemIdentity(item.stableId, item.originalUri)
    .acceptsMetadata(resolvedIdentifier, resolvedUri)
}

internal data class ClosedAudioSessionSnapshot(
  val generation: Long,
  val stableId: String?,
  val originalUri: String?,
  val positionSeconds: Double,
  val paused: Boolean,
)

internal class ClosedAudioSessionMarker {
  private var closedSnapshot: ClosedAudioSessionSnapshot? = null
  private var closePersistencePending = false
  private var pendingCloseSnapshot: ClosedAudioSessionSnapshot? = null
  private var latestResumeSaveSequence = 0L
  private val resumePersistenceLock = ReentrantLock()

  private fun <T> withResumePersistenceLock(block: () -> T): T {
    resumePersistenceLock.lock()
    return try {
      block()
    } finally {
      resumePersistenceLock.unlock()
    }
  }

  @Synchronized
  fun reserveResumeSaveSequence(): Long {
    latestResumeSaveSequence += 1L
    return latestResumeSaveSequence
  }

  private fun matchesItem(
    snapshot: ClosedAudioSessionSnapshot?,
    currentItem: PlaybackItem?,
  ): Boolean {
    currentItem ?: return false
    val closedStableId = snapshot?.stableId?.takeIf { it.isNotBlank() }
    val currentStableId = currentItem.stableId.takeIf { it.isNotBlank() }
    return when {
      closedStableId != null || currentStableId != null -> closedStableId != null && closedStableId == currentStableId
      else -> snapshot?.originalUri == currentItem.originalUri
    }
  }

  private fun matchesSession(
    snapshot: ClosedAudioSessionSnapshot?,
    generation: Long,
    currentItem: PlaybackItem?,
  ): Boolean = snapshot?.generation == generation && matchesItem(snapshot, currentItem)

  private fun appliesToCapture(
    snapshot: ClosedAudioSessionSnapshot?,
    sessionState: PlaybackSessionState,
    currentItem: PlaybackItem?,
  ): Boolean =
    matchesItem(snapshot, currentItem) &&
      (snapshot?.generation == sessionState.generation || sessionState.phase == PlaybackPhase.STOPPING)

  @Synchronized
  fun mark(
    generation: Long,
    currentItem: PlaybackItem?,
    positionSeconds: Double,
    paused: Boolean,
  ) {
    // Keep the pre-pause snapshot only while this close's persistence is active. After an attempt
    // finishes without teardown, a later user close must capture its current position and pause state.
    if (isClosePersistencePending(generation, currentItem)) return
    closedSnapshot =
      ClosedAudioSessionSnapshot(
        generation = generation,
        stableId = currentItem?.stableId,
        originalUri = currentItem?.originalUri,
        positionSeconds = positionSeconds.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
        paused = paused,
      )
    reserveResumeSaveSequence()
  }

  @Synchronized
  fun resetForNewPlayback(
    sessionState: PlaybackSessionState,
    identifier: String?,
    uri: String?,
  ): Boolean {
    val closed = closedSnapshot ?: return false
    val item = sessionState.currentItem ?: return false
    val itemChanged = !matchesItem(closed, item)
    val generationChanged = closed.generation != sessionState.generation
    if (!itemChanged && !generationChanged) return false
    val resolvedIdentifier = identifier?.takeIf { it.isNotBlank() }
    val resolvedUri = uri?.takeIf { it.isNotBlank() }
    if (resolvedIdentifier == null && resolvedUri == null) return false
    val phaseAllowsReset =
      sessionState.phase in setOf(PlaybackPhase.LOADING, PlaybackPhase.READY, PlaybackPhase.BACKGROUND) ||
        (itemChanged && sessionState.phase in setOf(PlaybackPhase.STOPPING, PlaybackPhase.IDLE))
    if (!phaseAllowsReset) return false
    if (!MediaSessionItemIdentity(item.stableId, item.originalUri).acceptsMetadata(resolvedIdentifier, resolvedUri)) return false
    closedSnapshot = null
    reserveResumeSaveSequence()
    return true
  }

  @Synchronized
  fun isClosed(
    sessionState: PlaybackSessionState,
    currentItem: PlaybackItem?,
  ): Boolean {
    val closed = closedSnapshot ?: return false
    if (appliesToCapture(closed, sessionState, currentItem)) return true
    closedSnapshot = null
    reserveResumeSaveSequence()
    return false
  }

  @Synchronized
  fun snapshotFor(currentItem: PlaybackItem?): ClosedAudioSessionSnapshot? {
    if (currentItem == null) {
      if (closedSnapshot != null) {
        closedSnapshot = null
        reserveResumeSaveSequence()
      }
      return null
    }
    return closedSnapshot?.takeIf { closed ->
      matchesItem(closed, currentItem)
    }
  }

  @Synchronized
  fun snapshotForCapture(
    sessionState: PlaybackSessionState,
    currentItem: PlaybackItem?,
  ): ClosedAudioSessionSnapshot? =
    closedSnapshot?.takeIf { appliesToCapture(it, sessionState, currentItem) }

  @Synchronized
  fun isCurrentClosedSession(generation: Long, currentItem: PlaybackItem?): Boolean {
    return matchesSession(closedSnapshot, generation, currentItem)
  }

  @Synchronized
  fun beginClosePersistence(generation: Long, currentItem: PlaybackItem?): Boolean {
    val closed = closedSnapshot ?: return false
    if (!matchesSession(closed, generation, currentItem)) return false
    if (isClosePersistencePending(generation, currentItem)) return false
    pendingCloseSnapshot = closed
    closePersistencePending = true
    return true
  }

  @Synchronized
  fun isClosePersistencePending(generation: Long, currentItem: PlaybackItem?): Boolean =
    closePersistencePending &&
      matchesSession(pendingCloseSnapshot, generation, currentItem) &&
      matchesSession(closedSnapshot, generation, currentItem)

  @Synchronized
  fun finishClosePersistence(generation: Long, currentItem: PlaybackItem?) {
    if (!matchesSession(pendingCloseSnapshot, generation, currentItem)) return
    pendingCloseSnapshot = null
    closePersistencePending = false
  }

  fun persistIfCloseIsCurrent(
    generation: Long,
    currentItem: PlaybackItem?,
    persist: () -> Boolean,
  ): Boolean =
    withResumePersistenceLock {
      if (!isClosePersistencePending(generation, currentItem)) return@withResumePersistenceLock false
      val persisted = persist()
      persisted && isClosePersistencePending(generation, currentItem)
    }

  fun persistResumeSnapshotIfCurrent(
    sessionState: PlaybackSessionState,
    currentItem: PlaybackItem?,
    closedByUser: Boolean,
    resumeSaveSequence: Long,
    persist: () -> Boolean,
  ): Boolean =
    withResumePersistenceLock {
      val canPersist = synchronized(this) {
        resumeSaveSequence == latestResumeSaveSequence &&
          appliesToCapture(closedSnapshot, sessionState, currentItem) == closedByUser
      }
      if (!canPersist) return@withResumePersistenceLock false
      val persisted = persist()
      persisted && synchronized(this) {
        resumeSaveSequence == latestResumeSaveSequence &&
          appliesToCapture(closedSnapshot, sessionState, currentItem) == closedByUser
      }
    }

  fun persistActivitySnapshot(
    context: Context,
    playbackCapture: PlaybackResumeStateCapture,
  ): Boolean =
    withResumePersistenceLock {
      val currentItem = playbackCapture.queueState.currentItem
      if (currentItem == null) {
        synchronized(this) {
          closedSnapshot = null
          reserveResumeSaveSequence()
        }
        return@withResumePersistenceLock false
      }
      val sessionState = playbackCapture.sessionState.copy(currentItem = currentItem)
      var activitySaveSequence = 0L
      val closedSnapshot = synchronized(this) {
        resetForNewPlayback(sessionState, currentItem.stableId, currentItem.originalUri)
        activitySaveSequence = reserveResumeSaveSequence()
        snapshotForCapture(sessionState, currentItem)
      }
      val persisted =
        persistAudioResumeSnapshotForActivity(
          context = context,
          playbackCapture = playbackCapture,
          closedByUser = closedSnapshot != null,
          closedSnapshot = closedSnapshot,
        )
      persisted && synchronized(this) { activitySaveSequence == latestResumeSaveSequence }
    }

}

internal fun shouldTransferPendingPlaybackStateSave(
  phase: PlaybackPhase,
  currentIdentifier: String,
  currentItem: PlaybackItem?,
  pendingIdentifier: String,
  pendingItem: PlaybackItem?,
): Boolean {
  if (phase !in setOf(PlaybackPhase.STOPPING, PlaybackPhase.IDLE) || currentIdentifier != pendingIdentifier) return false
  val liveItem = currentItem ?: return true
  val capturedItem = pendingItem ?: return false
  return liveItem.stableId == capturedItem.stableId && liveItem.originalUri == capturedItem.originalUri
}

internal fun persistAudioResumeSnapshotForActivity(
  context: Context,
  playbackCapture: PlaybackResumeStateCapture,
  closedByUser: Boolean,
  closedSnapshot: ClosedAudioSessionSnapshot?,
): Boolean {
  val queueState = playbackCapture.queueState
  val currentItem = queueState.currentItem ?: return false
  val matchingClosedSnapshot = closedSnapshot?.takeIf { it.stableId == currentItem.stableId }
  return AudioPlaybackResumeStore.save(
    context,
    queueState,
    matchingClosedSnapshot?.positionSeconds ?: playbackCapture.position.positionSeconds,
    matchingClosedSnapshot?.paused ?: playbackCapture.paused,
    closedByUser = closedByUser,
  )
}

internal suspend fun persistBeforePlaybackTeardown(
  persist: suspend () -> Boolean,
  teardown: suspend () -> Unit,
) : Boolean {
  val persisted = try {
    persist()
  } finally {
    withContext(kotlinx.coroutines.NonCancellable) { teardown() }
  }
  return persisted
}

internal fun shouldMarkClosedAudioSession(currentItem: PlaybackItem?): Boolean =
  AudioPlaybackResumeStore.canPersistCurrentItem(currentItem)

internal fun shouldSkipSynchronousPlaybackStateSave(
  nativeRendererOwner: Boolean,
  identifier: String,
  closedByUser: Boolean,
  currentItem: PlaybackItem?,
): Boolean =
  (nativeRendererOwner || identifier.isBlank()) &&
    !(closedByUser && shouldMarkClosedAudioSession(currentItem))

internal fun saveSynchronousAudioResumeSnapshotIfAllowed(
  context: Context,
  nativeRendererOwner: Boolean,
  identifier: String,
  queueState: PlaybackQueueState,
  positionSeconds: Double,
  paused: Boolean,
  closedByUser: Boolean,
): Boolean {
  if (
    shouldSkipSynchronousPlaybackStateSave(
      nativeRendererOwner = nativeRendererOwner,
      identifier = identifier,
      closedByUser = closedByUser,
      currentItem = queueState.currentItem,
    )
  ) return false
  return AudioPlaybackResumeStore.save(
    context,
    queueState,
    positionSeconds,
    paused,
    closedByUser = closedByUser,
  )
}

/**
 * Background playback service for mpv with MediaSession integration.
 * On Android 16+ (API 36), uses progress-centric notifications with chapter segment indicators.
 */
class MediaPlaybackService :
  MediaBrowserServiceCompat(),
  MPVLib.EventObserver,
  KoinComponent {
  private data class PendingPlaybackStateSave(
    val playbackCapture: PlaybackResumeStateCapture,
    val identifier: String,
    val resumeSaveSequence: Long,
    val resumePositionSeconds: Double,
    val resumePaused: Boolean,
    val closedByUser: Boolean,
    val snapshot: PlaybackStateSnapshot?,
  )

  companion object {
    private const val TAG = "MediaPlaybackService"

    // Final state saves must outlive serviceScope, which is cancelled during teardown.
    private val persistenceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val closedAudioSessionMarker = ClosedAudioSessionMarker()
    private const val NOTIFICATION_ID = 1
    private const val NOTIFICATION_CHANNEL_ID = "Mpv∞_playback_channel"
    private const val PLAYBACK_STATE_SAVE_INTERVAL_MS = 5000L
    private const val PROGRESS_NOTIFICATION_UPDATE_INTERVAL_MS = 2000L
    private const val MEDIA_NOTIFICATION_UPDATE_INTERVAL_MS = 1000L
    private const val MAX_MEDIA_SESSION_QUEUE_ITEMS = 200
    private const val VIDEO_CONTENT_INTENT_REQUEST_CODE = 1100
    private const val AUDIO_CONTENT_INTENT_REQUEST_CODE = 1101
    private val DEFAULT_ACCENT_COLOR = Color.rgb(214, 220, 228)
    const val ACTION_OPEN_PLAYER = "app.infinity.mpvz.action.OPEN_PLAYER_FROM_NOTIFICATION"
    const val ACTION_NOTIFICATION_PREVIOUS = "app.infinity.mpvz.action.NOTIFICATION_PREVIOUS"
    const val ACTION_NOTIFICATION_PLAY_PAUSE = "app.infinity.mpvz.action.NOTIFICATION_PLAY_PAUSE"
    const val ACTION_NOTIFICATION_NEXT = "app.infinity.mpvz.action.NOTIFICATION_NEXT"
    const val ACTION_NOTIFICATION_FAVORITE = "app.infinity.mpvz.action.NOTIFICATION_FAVORITE"
    const val ACTION_NOTIFICATION_MEDIA_FAVORITE = "app.infinity.mpvz.action.NOTIFICATION_MEDIA_FAVORITE"
    const val ACTION_NOTIFICATION_CLOSE = "app.infinity.mpvz.action.NOTIFICATION_CLOSE"
    const val ACTION_NOTIFICATION_STOP = "app.infinity.mpvz.action.NOTIFICATION_STOP"
    const val EXTRA_PLAYER_ACTIVITY_HANDOFF = "app.infinity.mpvz.extra.PLAYER_ACTIVITY_HANDOFF"

    @Volatile
    internal var thumbnail: Bitmap? = null

    @Volatile
    private var isServiceRunning = false

    @Volatile
    private var activeInstance: MediaPlaybackService? = null

    private val failedPromotionHandoffState = PlayerLifecyclePolicy.FailedPromotionHandoffState()

    /** True while PlayerActivity's Native renderer owns the shared playback session. */
    @Volatile
    private var nativeRendererOwnsPlayback = false

    @Volatile
    private var nativeControllerRef: WeakReference<NativeMediaControlController>? = null

    /** Sets the renderer owner used to gate service-side MPV persistence. */
    private val _nativePlaybackState = MutableStateFlow<NativeMediaControlState?>(null)
    internal val nativePlaybackState = _nativePlaybackState.asStateFlow()

    internal fun setNativeRendererOwnership(ownsPlayback: Boolean) {
      nativeRendererOwnsPlayback = ownsPlayback
      if (!ownsPlayback) {
        nativeControllerRef = null
        _nativePlaybackState.value = null
      }
    }

    internal fun isNativeRendererOwner(): Boolean = nativeRendererOwnsPlayback

    internal fun registerNativeController(controller: NativeMediaControlController?) {
      nativeControllerRef = controller?.let(::WeakReference)
    }

    internal fun activeNativeController(): NativeMediaControlController? =
      if (nativeRendererOwnsPlayback) nativeControllerRef?.get() else null

    internal fun publishNativePlaybackUpdate(state: NativeMediaControlState) {
      _nativePlaybackState.value = state
      val service = activeInstance ?: return
      service.serviceScope.launch {
        service.applyNativePlaybackUpdate(state)
      }
    }

    /**
     * True only while playback is detached from the foreground Activity.
     *
     * PlayerActivity historically used this query in onStart() as a signal to destroy the
     * playback service. Keeping the physical service alive while the Activity owns the surface
     * avoids tearing down and recreating the MediaSession/foreground notification on every
     * notification tap. This mirrors the single long-lived notification-owner model used by
     * MediaSessionService-style players.
     */
    fun isRunning(): Boolean = isServiceRunning && !activityForeground

    fun isForegroundActive(): Boolean =
      activeInstance?.let { service ->
        service.foregroundReady && !activityForeground && !service.handingBackToActivity
      } == true

    internal fun republishDurationForGeneration(generation: Long, identity: MediaSessionItemIdentity, durationSeconds: Double) {
      activeInstance?.let { service ->
        service.serviceScope.launch {
          if (PlaybackSession.state.value.generation != generation ||
            service.mediaDurationIdentity != identity) return@launch
          service.mediaDurationSeconds = durationSeconds
          service.updateMediaSessionMetadata()
          service.updateMediaSessionPlaybackState()
          service.updateNotification()
        }
      }
    }
    internal fun durationSecondsForItem(item: PlaybackItem?): Double? {
      item ?: return null
      val identity = MediaSessionItemIdentity(item.stableId, item.originalUri)
    val service = activeInstance ?: return null
    val sessionState = PlaybackSession.state.value
    val currentItem = sessionState.currentItem ?: PlaybackSession.queue.value.currentItem
    if (sessionState.generation != service.mediaDurationGeneration ||
      service.mediaDurationIdentity != identity ||
      currentItem?.stableId != identity.stableId || currentItem?.originalUri != identity.originalUri
    ) return null
      return service.mediaDurationSeconds.takeIf { it.isFinite() && it > 0.0 }
    }

    internal fun isAudioSessionClosedByUser(): Boolean {
      val playbackCapture = PlaybackSession.captureResumeState(fallbackPositionSeconds = 0.0, allowNativePropertyReads = false)
      val currentItem = playbackCapture.queueState.currentItem
      if (!shouldMarkClosedAudioSession(currentItem)) return false
      return closedAudioSessionMarker.isClosed(playbackCapture.sessionState, currentItem)
    }

    internal fun closedAudioSessionSnapshotFor(currentItem: PlaybackItem?): ClosedAudioSessionSnapshot? =
      closedAudioSessionMarker.snapshotFor(currentItem)

    internal fun resetClosedAudioSessionForNewPlayback(
      sessionState: PlaybackSessionState,
      identifier: String?,
      uri: String?,
    ): Boolean = closedAudioSessionMarker.resetForNewPlayback(sessionState, identifier, uri)

    internal fun persistActivityAudioResumeSnapshot(
      context: Context,
      playbackCapture: PlaybackResumeStateCapture,
    ): Boolean = closedAudioSessionMarker.persistActivitySnapshot(context, playbackCapture)

    internal fun isAudioClosePersistencePending(): Boolean {
      val playbackCapture = PlaybackSession.captureResumeState(fallbackPositionSeconds = 0.0, allowNativePropertyReads = false)
      return closedAudioSessionMarker.isClosePersistencePending(
        playbackCapture.sessionState.generation,
        playbackCapture.queueState.currentItem,
      )
    }

    /** True once the service owns the foreground notification, independent of Activity focus. */
    internal fun isNotificationOwnerReady(): Boolean = activeInstance?.foregroundReady == true

    /**
     * True while a PlayerActivity is the active foreground owner of the shared playback session
     * (e.g. the full player is visible and playing, including audio-only media that has no
     * attached video surface). The service must not steal audio focus from it.
     *
     * Entering the foreground is an ownership handoff, not a service teardown: the service keeps
     * the MediaSession/notification alive but releases audio focus to PlayerActivity. Leaving the
     * foreground clears the handoff marker so detached playback can take ownership again.
     */
    @Volatile
    var activityForeground = false
      set(value) {
        field = value
        activeInstance?.let { service ->
          if (value) {
            service.handingBackToActivity = true
            service.abandonAudioOwnership()
          } else {
            service.handingBackToActivity = false
          }
        }
        publishForegroundActive()
      }

    internal fun relinquishMediaSessionToActivity() {
      activeInstance?.deactivateMediaSession()
    }

    internal fun takeAudioOwnershipForDetachedPlayback(): Boolean =
      activeInstance?.let { service ->
        val failedPromotion = PlayerLifecyclePolicy.shouldStopPlaybackAfterFailedForegroundPromotion(
          activityHandoffRequested = service.playerActivityHandoffRequested,
          activityRelinquishedPlayback = service.activityRelinquishedPlayback,
          foregroundPromotionFailed = service.foregroundPromotionFailed,
          foregroundReady = service.foregroundReady,
        )
        !failedPromotion && service.takeAudioOwnership()
      } == true

    internal fun skipToNextFromApp(): Boolean = activeInstance?.playNextFromSession() == true

    internal fun skipToPreviousFromApp() {
      activeInstance?.playPreviousFromSession()
    }

    /** Lets the foreground activity hand the end-of-track decision to the session that owns mpv. */
    internal fun handleEndOfFileForForegroundOwner() {
      activeInstance?.handleDetachedEndOfFile(calledByForegroundOwner = true)
    }

    internal fun playQueueItemFromApp(index: Int): Boolean = activeInstance?.playQueueItemFromSession(index) == true

    private val _foregroundActive = MutableStateFlow(false)
    internal val foregroundActive = _foregroundActive.asStateFlow()

    private fun publishForegroundActive() {
      _foregroundActive.value = isForegroundActive()
    }

    private val inAppPlayerVisible = MutableStateFlow(false)

    /**
     * The in-app music sheet shows the full player while the service keeps owning playback. While
     * it is visible, turning background playback off means "stop once I leave", as it does in
     * PlayerActivity, instead of stopping the playback the user is looking at.
     */
    internal fun setInAppPlayerVisible(visible: Boolean) {
      inAppPlayerVisible.value = visible
    }

    /**
     * Applies the music player's background preference to its current service owner.
     * The Activity button handles permission prompts when it owns playback; this path
     * keeps an in-app music sheet connected to the already-running detached session.
     */
    internal fun setAudioBackgroundPlaybackPreference(enabled: Boolean): Boolean {
      val service = activeInstance ?: return false
      service.audioPreferences.audioBackgroundPlayback.set(enabled)
      if (enabled) service.takeAudioOwnership()
      return true
    }

    /**
     * Called by the Application when its last started Activity stops (never for a configuration
     * change). This is the "stop once I leave" half of [setInAppPlayerVisible]: service-owned
     * playback that is not allowed to continue in the background pauses here. Returns whether
     * playback was paused.
     */
    internal fun onAppBackgrounded(): Boolean = activeInstance?.pauseDetachedPlaybackIfBackgroundDisabled() == true

    /**
     * Marks that playback is being handed back to a foreground Activity (e.g. reopening the
     * player from the Mini Player / playback notification). Release the service-owned focus
     * immediately, but never mutate mpv's pause state: the foreground Activity will acquire
     * focus in its normal lifecycle. This makes the handoff lossless even when notification
     * re-entry and service teardown are delivered in different Android lifecycle turns.
     */
    internal fun prepareForActivityHandoff() {
      activeInstance?.let { service ->
        service.handingBackToActivity = true
        service.abandonAudioOwnership()
      }
      publishForegroundActive()
    }

    internal fun isActivityHandoffInProgress(): Boolean = activeInstance?.handingBackToActivity == true

    private fun captureFailedPromotionIdentity(): PlayerLifecyclePolicy.FailedForegroundPromotionIdentity? {
      val state = PlaybackSession.state.value
      val item = state.currentItem ?: return null
      return PlayerLifecyclePolicy.FailedForegroundPromotionIdentity(
        generation = state.generation,
        stableId = item.stableId,
        originalUri = item.originalUri,
        torrentFileIndex = item.torrentFileIndex,
      )
    }

    internal fun notifyPlayerActivityRelinquishedPlayback(): PlayerLifecyclePolicy.FailedForegroundPromotionIdentity? {
      val currentIdentity = captureFailedPromotionIdentity()
      val service = activeInstance
      if (service != null && !service.mpvAccessReleased) {
        failedPromotionHandoffState.noteActivityRelinquished(currentIdentity)
        service.activityRelinquishedPlayback = true
        service.stopPlaybackAfterFailedPromotionIfReady()
        return null
      }

      return failedPromotionHandoffState.takeFailureForRelinquishedActivity(currentIdentity)
    }

    /** Releases every service-owned MPV access before an Activity destroys the global core. */
    internal fun prepareForMpvShutdown() {
      activeInstance?.let { service ->
        runCatching { service.releaseMpvAccessBeforeShutdown() }
          .onFailure { error -> Log.e(TAG, "Error preparing service for MPV shutdown", error) }
      }
    }

    internal fun stopForTerminalDismissal() {
      val service = activeInstance
      if (service != null && !service.mpvAccessReleased) {
        service.stopPlaybackAndService(force = true)
      } else {
        PlaybackSession.stop(clearQueue = true)
      }
    }

    fun createNotificationChannel(context: Context) {
      val channel =
        NotificationChannel(
          NOTIFICATION_CHANNEL_ID,
          context.getString(R.string.notification_channel_name),
          NotificationManager.IMPORTANCE_LOW,
        ).apply {
          description = context.getString(R.string.notification_channel_description)
          setShowBadge(false)
          enableLights(false)
          enableVibration(false)
        }

      (context.getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
        .createNotificationChannel(channel)
    }
  }

  private val binder = MediaPlaybackBinder(this)
  private lateinit var mediaSession: MediaSessionCompat
  private val playerPreferences: PlayerPreferences by inject()
  private val advancedPreferences: AdvancedPreferences by inject()
  private val audioPreferences: AudioPreferences by inject()
  private val browserPreferences: BrowserPreferences by inject()
  private val gesturePreferences: GesturePreferences by inject()
  private val playlistRepository: PlaylistRepository by inject()
  private val playbackStateRepository: PlaybackStateRepository by inject()
  private val torrentStreamingEngine: TorrentStreamingEngine by inject()
  private val thumbnailRepository: app.infinity.mpvz.domain.thumbnail.ThumbnailRepository by inject()

  private var mediaIdentifier = ""
  private var mediaTitle = ""
  private var mediaArtist = ""
  private var mediaUri: String? = null
  private var activeArtworkUri: String? = null
  private var radioStreamTitle: String? = null
  private var radioStreamArtist: String? = null
  private var radioIcyTitle: String? = null
  private var radioStationName: String? = null
  private var radioStreamArtworkUri: String? = null
  private var radioStationArtworkUri: String? = null
  private var radioPictureBlock: String? = null
  private var paused = false
  private var playbackSpeed = 1.0f
  private var activeQueueItemId: Long = MediaSessionCompat.QueueItem.UNKNOWN_ID.toLong()
  private var publishedQueueIndexes: Map<Long, Int> = emptyMap()
  // Every queue-item identity change invalidates in-flight artwork/favorite work.
  private val mediaIdentityTracker = MediaSessionIdentityTracker()

  // Playlist state — mirrored from PlayerActivity so the notification intent can restore it
  private var notificationIsAudio: Boolean = false
  @Volatile
  private var lastNotificationUpdateTime = 0L
  @Volatile
  private var lastPublishedPositionSeconds = 0.0
  @Volatile
  private var lastPlaybackStateSaveTime = 0L

  // Chapter & progress state for progress-centric notification
  private var chapters: List<ChapterNode> = emptyList()
  private var currentChapterIndex: Int = -1
  @Volatile
  private var currentPositionSeconds: Double = 0.0
  @Volatile
  private var mediaDurationSeconds: Double = 0.0
  // mpv reports one end of a track twice (eof-reached, then the natural END_FILE), and both
  // must not advance the queue. Each end is consumed once per loaded file: the generation bumps
  // on FILE_LOADED, and a stale END_FILE captured under the previous one is ignored.
  @Volatile
  private var mediaGeneration: Long = 0L
  @Volatile
  private var endHandledGeneration: Long = -1L
  @Volatile
  private var endHandledPosition: Double = 0.0
  @Volatile
  private var mediaDurationIdentity: MediaSessionItemIdentity? = null
  @Volatile
  private var mediaDurationGeneration: Long = 0L
  private var accentColor: Int = DEFAULT_ACCENT_COLOR
  private var accentColorDim: Int = ColorUtils.setAlphaComponent(DEFAULT_ACCENT_COLOR, 90)
  private var accentColorDone: Int = ColorUtils.blendARGB(DEFAULT_ACCENT_COLOR, Color.BLACK, 0.28f)
  private var lastPaletteThumbnail: Bitmap? = null
  private var lastThumbnailSource: WeakReference<Bitmap>? = null
  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var playbackStateSaveJob: Job? = null
  @Volatile private var pendingPlaybackStateSave: PendingPlaybackStateSave? = null
  private var favoriteStateJob: Job? = null
  private var favoriteActionJob: Job? = null
  private val mediaFavoriteActionMutex = Mutex()
  @Volatile private var mpvAccessReleased = false
  @Volatile private var isCurrentFavorite = false
  private var usesAudioBackgroundPlayback = false
  @Volatile private var serviceMediaKindInitialized = false
  private val audioManager by lazy { getSystemService(AUDIO_SERVICE) as AudioManager }

  // Mutated from the framework's audio-focus callback thread as well as serviceScope and the
  // Activity's main thread; stale reads here strand focus and permanently duck other apps.
  @Volatile private var audioFocusRequest: AudioFocusRequest? = null

  @Volatile private var ownsAudioFocus = false

  @Volatile private var hasAudioFocus = false

  @Volatile
  private var handingBackToActivity = false

  @Volatile private var resumeAfterFocusGain = false

  @Volatile private var volumeBeforeDuck: Double? = null
  private var noisyReceiverRegistered = false
  @Volatile
  private var foregroundReady = false
  private var playerActivityHandoffRequested = false
  private var activityRelinquishedPlayback = false
  private var foregroundPromotionFailed = false
  private var stoppedForFailedPromotion = false
  private var playerActivityHandoffIdentity: PlayerLifecyclePolicy.FailedForegroundPromotionIdentity? = null
  // Set once the request reached AudioManager; its listener stays in AudioManager's map until
  // abandoned, even when the request was refused or focus was lost later.
  @Volatile
  private var audioFocusRequestSubmitted = false

  // Captures the service; AudioManager only sees the weak wrapper below (see WeakAudioFocusListener).
  private val audioFocusChangeHandler =
    AudioFocusChangeHandler { change ->
      val nativeController = activeNativeController()
      if ((mpvAccessReleased && nativeController == null) || handingBackToActivity) return@AudioFocusChangeHandler
      when (change) {
        AudioManager.AUDIOFOCUS_LOSS -> {
          resumeAfterFocusGain = false
          if (nativeController != null) nativeController.pause() else PlaybackSession.setPropertyBoolean("pause", true)
          abandonAudioOwnership()
        }
        AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
          hasAudioFocus = false
          val wasPlaying = nativeController?.currentState()?.playWhenReady ?: (PlaybackSession.getPropertyBoolean("pause") == false)
          resumeAfterFocusGain = resumeAfterFocusGain || wasPlaying
          if (nativeController != null) nativeController.pause() else PlaybackSession.setPropertyBoolean("pause", true)
        }
        AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
          if (nativeController != null) {
            nativeController.setVolumeScale(0.35f)
          } else if (volumeBeforeDuck == null) {
            PlaybackSession.getPropertyDouble("volume")?.let { volume ->
              volumeBeforeDuck = volume
              PlaybackSession.setPropertyDouble("volume", volume * 0.5)
            }
          }
        }
        AudioManager.AUDIOFOCUS_GAIN -> {
          if (!ownsAudioFocus) return@AudioFocusChangeHandler
          hasAudioFocus = true
          if (nativeController != null) {
            nativeController.setVolumeScale(1.0f)
            if (resumeAfterFocusGain) nativeController.play()
          } else {
            restoreDuckedVolume()
            if (resumeAfterFocusGain) PlaybackSession.setPropertyBoolean("pause", false)
          }
          resumeAfterFocusGain = false
        }
      }
    }
  private val audioFocusChangeListener = WeakAudioFocusListener(audioFocusChangeHandler)
  private val noisyReceiver =
    object : BroadcastReceiver() {
      override fun onReceive(
        context: Context?,
        intent: Intent?,
      ) {
        val nativeController = activeNativeController()
        if ((!mpvAccessReleased || nativeController != null) && !handingBackToActivity &&
          intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY &&
          (ownsAudioFocus || nativeController != null)
        ) {
          if (nativeController != null) nativeController.pause() else PlaybackSession.setPropertyBoolean("pause", true)
        }
      }
    }

  class MediaPlaybackBinder(service: MediaPlaybackService) : Binder() {
    private val serviceReference = WeakReference(service)

    fun getService(): MediaPlaybackService? = serviceReference.get()
  }

  fun isForegroundReady(): Boolean = foregroundReady

  private fun deactivateMediaSession() {
    foregroundReady = false
    if (::mediaSession.isInitialized) mediaSession.isActive = false
    publishForegroundActive()
  }

  override fun onCreate() {
    super.onCreate()
    Log.d(TAG, "Service created")

    activeInstance = this
    isServiceRunning = true
    mpvAccessReleased = false
    handingBackToActivity = false
    publishForegroundActive()

    // Ensure notification channel exists before starting foreground service
    createNotificationChannel(this)

    setupMediaSession()
    ContextCompat.registerReceiver(
      this,
      noisyReceiver,
      IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
      ContextCompat.RECEIVER_NOT_EXPORTED,
    )
    noisyReceiverRegistered = true

    serviceScope.launch {
      combine(
        audioPreferences.backgroundPlayback.changes(),
        audioPreferences.audioBackgroundPlayback.changes(),
      ) { videoEnabled, audioEnabled ->
        if (usesAudioBackgroundPlayback) audioEnabled else videoEnabled
      }.drop(1).collect { enabled ->
        if (!serviceMediaKindInitialized) return@collect
        // Closing the in-app music sheet is not a background-preference or app-lifecycle
        // transition. Mini-player handoff via startBackgroundPlayback must keep playing.
        if (!enabled && !inAppPlayerVisible.value) {
          Log.d(TAG, "Background playback disabled; stopping service")
          activeNativeController()?.pause()
          stopDetachedPlaybackIfNeeded()
          stopForegroundNotification()
          stopSelf()
        }
      }
    }

    serviceScope.launch {
      PlaybackSession.queue.collect(::syncQueueState)
    }

    serviceScope.launch {
      PlaybackSession.state
        .map { it.generation to it.phase }
        .distinctUntilChanged()
        .collect { (generation, phase) ->
          if (phase != PlaybackPhase.READY && phase != PlaybackPhase.BACKGROUND) return@collect
          if (PlaybackSession.state.value.generation == generation) syncMediaDurationForCurrentItem()
        }
    }

    serviceScope.launch {
      advancedPreferences.notificationStyle.changes().drop(1).collect {
        if (!notificationsEnabled()) {
          activeNativeController()?.pause()
          stopDetachedPlaybackIfNeeded()
          stopForegroundNotification()
          stopSelf()
        } else {
          updateMediaSessionPlaybackState()
          syncMediaSessionVisibility()
          updateNotification()
        }
      }
    }

    // Only add MPV observer if MPV is initialized
    try {
      PlaybackSession.addObserver(this)
      PlaybackSession.observeProperty("pause", MPVLib.MpvFormat.MPV_FORMAT_FLAG)
      PlaybackSession.observeProperty("media-title", MPVLib.MpvFormat.MPV_FORMAT_STRING)
      PlaybackSession.observeProperty("metadata/artist", MPVLib.MpvFormat.MPV_FORMAT_STRING)
      listOf("Title", "TITLE", "title", "Artist", "ARTIST", "artist", "icy-name", "icy-title", "icy-logo", "Artwork", "artwork", "METADATA_BLOCK_PICTURE", "metadata_block_picture")
        .forEach { key -> PlaybackSession.observeProperty("metadata/by-key/$key", MPVLib.MpvFormat.MPV_FORMAT_STRING) }
      PlaybackSession.observeProperty("metadata/artwork", MPVLib.MpvFormat.MPV_FORMAT_STRING)
      PlaybackSession.observeProperty("metadata/icy-title", MPVLib.MpvFormat.MPV_FORMAT_STRING)
      PlaybackSession.observeProperty("metadata/icy-name", MPVLib.MpvFormat.MPV_FORMAT_STRING)
      PlaybackSession.observeProperty("metadata/icy-logo", MPVLib.MpvFormat.MPV_FORMAT_STRING)
      PlaybackSession.observeProperty("time-pos", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE)
      PlaybackSession.observeProperty("duration", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE)
      PlaybackSession.observeProperty("speed", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE)
      PlaybackSession.observeProperty("chapter", MPVLib.MpvFormat.MPV_FORMAT_INT64)
      PlaybackSession.observeProperty("eof-reached", MPVLib.MpvFormat.MPV_FORMAT_FLAG)
      Log.d(TAG, "MPV observer registered")
    } catch (e: Exception) {
      Log.e(TAG, "Error registering MPV observer", e)
    }
  }

  override fun onBind(intent: Intent): IBinder? =
    if (intent.action == MediaBrowserServiceCompat.SERVICE_INTERFACE) super.onBind(intent) else binder

  @SuppressLint("ForegroundServiceType")
  override fun onStartCommand(
    intent: Intent?,
    flags: Int,
    startId: Int,
  ): Int {
    Log.d(TAG, "Service starting with startId: $startId")

    if (intent?.getBooleanExtra(EXTRA_PLAYER_ACTIVITY_HANDOFF, false) == true) {
      playerActivityHandoffRequested = true
      playerActivityHandoffIdentity = captureFailedPromotionIdentity()
      failedPromotionHandoffState.discardStaleFor(playerActivityHandoffIdentity)
      activityRelinquishedPlayback = failedPromotionHandoffState.wasRelinquished(playerActivityHandoffIdentity)
      foregroundPromotionFailed = false
      stoppedForFailedPromotion = false
    }

    // MediaButtonReceiver launches us with startForegroundService(). Android 16 enforces the
    // promotion deadline even when there is no live playback session and this start will be
    // stopped immediately, so no validation or action branch may run before this call.
    if (!startForegroundNotification()) {
      foregroundReady = false
      recordForegroundPromotionFailure()
      stopSelf(startId)
      return START_NOT_STICKY
    }

    if (!NativeMediaControlPolicy.shouldAllowServiceStart(
        mpvInitialized = PlaybackSession.isInitialized,
        nativeControllerAttached = activeNativeController() != null,
      )
    ) {
      Log.w(TAG, "Ignoring playback service start without a live playback session")
      stopForegroundNotification()
      stopSelf(startId)
      return START_NOT_STICKY
    }

    // Handle media button events
    intent?.let {
      when (it.action) {
        ACTION_NOTIFICATION_PREVIOUS -> {
          playPreviousFromSession()
          if (foregroundReady) return START_NOT_STICKY
        }
        ACTION_NOTIFICATION_PLAY_PAUSE -> {
          togglePlaybackFromNotification()
          if (foregroundReady) return START_NOT_STICKY
        }
        ACTION_NOTIFICATION_NEXT -> {
          playNextFromSession()
          if (foregroundReady) return START_NOT_STICKY
        }
        ACTION_NOTIFICATION_FAVORITE -> {
          toggleCurrentItemFavorite()
          if (foregroundReady) return START_NOT_STICKY
        }
        ACTION_NOTIFICATION_MEDIA_FAVORITE -> {
          toggleCurrentMediaNotificationFavorite()
          if (foregroundReady) return START_NOT_STICKY
        }
        ACTION_NOTIFICATION_CLOSE,
        ACTION_NOTIFICATION_STOP,
        -> {
          markUserClosedSession()
          stopPlaybackAndService(force = true)
          return START_NOT_STICKY
        }
        else -> MediaButtonReceiver.handleIntent(mediaSession, it)
      }

      val title = it.getStringExtra("media_title")
      val artist = it.getStringExtra("media_artist")
      val uri = it.getStringExtra("media_uri")
      val identifier = it.getStringExtra("media_identifier")
      if (shouldResetClosedAudioSessionForStartIntent(it.action, identifier, uri)) {
        resetUserClosedSessionForNewPlayback(PlaybackSession.state.value, identifier, uri)
      }
      if (it.hasExtra("audio_background_playback")) {
        val isAudio = it.getBooleanExtra("audio_background_playback", false)
        usesAudioBackgroundPlayback = isAudio
        notificationIsAudio = isAudio
      }
      serviceMediaKindInitialized = true

      if (!title.isNullOrBlank()) {
        mediaTitle = FileTypeUtils.stripExtension(title)
        mediaArtist = artist ?: ""
        Log.d(TAG, "Media info from intent: $mediaTitle")
      }
      if (!identifier.isNullOrBlank()) {
        mediaIdentifier = identifier
      }
      if (!uri.isNullOrBlank()) {
        mediaUri = uri
      }
    }

    val nativeState = activeNativeController()?.currentState()
    if (nativeState != null) {
      if (mediaTitle.isBlank() && nativeState.title.isNotBlank()) {
        mediaTitle = FileTypeUtils.stripExtension(nativeState.title)
        mediaArtist = nativeState.artist
      }
      if (mediaUri.isNullOrBlank()) mediaUri = nativeState.uri
      if (mediaIdentifier.isBlank() && !nativeState.identifier.isNullOrBlank()) {
        mediaIdentifier = nativeState.identifier
      }
      paused = !nativeState.playWhenReady
      playbackSpeed = nativeState.speed.takeIf { it.isFinite() && it > 0f } ?: 1.0f
      if (nativeState.durationMs > 0L) mediaDurationSeconds = nativeState.durationMs / 1000.0
      currentPositionSeconds = (nativeState.positionMs.coerceAtLeast(0L)) / 1000.0
      currentChapterIndex = -1
    } else {
      // Fallback: Read current state from MPV if not provided via intent
      if (mediaTitle.isBlank()) {
        mediaTitle = FileTypeUtils.stripExtension(PlaybackSession.getPropertyString("media-title") ?: "")
        mediaArtist = PlaybackSession.getPropertyString("metadata/artist") ?: ""
      }

      paused = PlaybackSession.getPropertyBoolean("pause") == true
      playbackSpeed =
        PlaybackSession
          .getPropertyDouble("speed")
          ?.toFloat()
          ?.takeIf { it.isFinite() && it > 0f }
          ?: 1.0f
      syncMediaDurationForCurrentItem()
      currentPositionSeconds = runCatching { PlaybackSession.getPropertyDouble("time-pos") }.getOrNull() ?: 0.0
      currentChapterIndex = runCatching { PlaybackSession.getPropertyInt("chapter") }.getOrNull() ?: -1
    }

    // Only take audio ownership for a truly detached session. Notification re-entry first moves
    // the process-wide session back to READY and/or marks a handoff. Re-requesting focus from the
    // service in that window can make PlayerActivity receive AUDIOFOCUS_LOSS and pause the video.
    val sessionState = PlaybackSession.state.value
    val shouldTakeDetachedAudioFocus =
      sessionState.phase == PlaybackPhase.BACKGROUND &&
        !sessionState.surfaceAttached &&
        !activityForeground &&
        !handingBackToActivity
    if (shouldTakeDetachedAudioFocus && !takeAudioOwnership()) {
      PlaybackSession.setPropertyBoolean("pause", true)
    }

    refreshNotificationPalette()

    updateMediaSessionMetadata()
    updateMediaSessionPlaybackState()

    if (!notificationsEnabled()) {
      Log.d(TAG, "Notification style disabled, stopping playback service")
      stopDetachedPlaybackIfNeeded()
      stopForegroundNotification()
      stopSelf()
      return START_NOT_STICKY
    }

    if (!startForegroundNotification()) {
      foregroundReady = false
      mediaSession.isActive = false
      recordForegroundPromotionFailure()
      stopSelf(startId)
      publishForegroundActive()
      return START_NOT_STICKY
    }
    foregroundReady = true
    failedPromotionHandoffState.clear()
    playerActivityHandoffRequested = false
    playerActivityHandoffIdentity = null
    activityRelinquishedPlayback = false
    foregroundPromotionFailed = false
    stoppedForFailedPromotion = false
    syncMediaSessionVisibility()
    publishForegroundActive()
    Log.d(TAG, "Foreground service started successfully")

    return START_NOT_STICKY
  }

  private fun recordForegroundPromotionFailure() {
    foregroundPromotionFailed = true
    failedPromotionHandoffState.recordFailure(
      if (playerActivityHandoffRequested) playerActivityHandoffIdentity else null,
    )
    stopPlaybackAfterFailedPromotionIfReady()
  }

  private fun stopPlaybackAfterFailedPromotionIfReady() {
    val failedIdentity = failedPromotionHandoffState.pendingFailureFor(playerActivityHandoffIdentity)
    val currentIdentity = captureFailedPromotionIdentity()
    val shouldStop = PlayerLifecyclePolicy.shouldStopPlaybackAfterFailedForegroundPromotion(
      activityHandoffRequested = playerActivityHandoffRequested,
      activityRelinquishedPlayback = activityRelinquishedPlayback,
      foregroundPromotionFailed = foregroundPromotionFailed,
      foregroundReady = foregroundReady,
    ) && PlayerLifecyclePolicy.shouldApplyPendingFailedPromotionCleanup(
      failedIdentity = failedIdentity,
      currentIdentity = currentIdentity,
      activityRelinquishedPlayback = activityRelinquishedPlayback,
      foregroundReady = foregroundReady,
    )
    if (failedIdentity != null && failedIdentity != currentIdentity) {
      failedPromotionHandoffState.discardStaleFor(currentIdentity)
    }
    if (!shouldStop || failedIdentity == null || stoppedForFailedPromotion || mpvAccessReleased) return

    val stoppedCurrentSession = PlaybackSession.stopIfCurrentIdentity(failedIdentity) {
      runCatching { torrentStreamingEngine.stopStream() }
        .onFailure { error -> Log.e(TAG, "Error stopping torrent stream after failed foreground promotion", error) }
    }
    if (!stoppedCurrentSession) {
      failedPromotionHandoffState.discardStaleFor(captureFailedPromotionIdentity())
      return
    }

    failedPromotionHandoffState.consume(failedIdentity)
    stoppedForFailedPromotion = true
    Log.w(TAG, "Stopping detached MPV playback after the Activity handoff lost foreground promotion")
    paused = true
    abandonAudioOwnership()
    stopForegroundNotification()
  }

  @SuppressLint("ForegroundServiceType")
  private fun startForegroundNotification(): Boolean =
    try {
      val type =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
          ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else {
          0
        }
      ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), type)
      true
    } catch (error: Exception) {
      Log.e(TAG, "Error starting foreground service", error)
      false
    }

  override fun onGetRoot(
    clientPackageName: String,
    clientUid: Int,
    rootHints: android.os.Bundle?,
  ) = BrowserRoot("root_id", null)

  override fun onLoadChildren(
    parentId: String,
    result: Result<MutableList<MediaBrowserCompat.MediaItem>>,
  ) {
    result.sendResult(mutableListOf())
  }

  fun setMediaInfo(
    title: String,
    artist: String,
    thumbnail: Bitmap? = null,
    uri: String? = null,
    identifier: String? = null,
  ) {
    serviceScope.launch {
      val sessionState = PlaybackSession.state.value
      val currentItem = sessionState.currentItem
      // This handles PlayerActivity's already-bound-service path only after a new live generation;
      // reopening the same notification session or syncing artwork cannot clear the close marker.
      resetUserClosedSessionForNewPlayback(sessionState, identifier, uri)
      if (isCurrentRadioItem()) {
        refreshCurrentRadioMetadata()
        updateMediaSessionPlaybackState()
        updateNotification()
        return@launch
      }
      val resolvedTitle = FileTypeUtils.stripExtension(title)
      val resolvedIdentifier = identifier?.takeIf { it.isNotBlank() }
      if (currentItem != null &&
        !MediaSessionItemIdentity(currentItem.stableId, currentItem.originalUri)
          .acceptsMetadata(resolvedIdentifier, uri)
      ) {
        Log.d(TAG, "Ignoring stale media info for $resolvedIdentifier; current=${currentItem.stableId}")
        return@launch
      }
      // A metadata-only Activity sync must not erase artwork already resolved for this queue item.
      // Item changes are cleared explicitly in applySessionItem before the next cover is loaded.
      val artworkChanged = thumbnail?.let(::replaceOwnedThumbnail) ?: false
      val metadataChanged =
        mediaTitle != resolvedTitle ||
          mediaArtist != artist ||
          (uri != null && mediaUri != uri) ||
          (resolvedIdentifier != null && mediaIdentifier != resolvedIdentifier) ||
          artworkChanged

      mediaTitle = resolvedTitle
      mediaArtist = artist
      uri?.let { mediaUri = it }
      resolvedIdentifier?.let { mediaIdentifier = it }
      if (metadataChanged) {
        refreshNotificationPalette()
        updateMediaSessionMetadata()
      }
      updateMediaSessionPlaybackState()
      updateNotification()
    }
  }

  private fun markUserClosedSession() {
    val capture =
      PlaybackSession.captureResumeState(
        fallbackPositionSeconds = currentPositionSeconds,
        allowNativePropertyReads = !isNativeRendererOwner(),
      )
    val currentItem = capture.queueState.currentItem
    if (!shouldMarkClosedAudioSession(currentItem)) return
    if (closedAudioSessionMarker.isClosePersistencePending(capture.sessionState.generation, currentItem)) return
    closedAudioSessionMarker.mark(
      generation = capture.sessionState.generation,
      currentItem = currentItem,
      positionSeconds = capture.position.positionSeconds,
      paused = capture.paused,
    )
  }

  private fun resetUserClosedSessionForNewPlayback(
    sessionState: PlaybackSessionState,
    identifier: String?,
    uri: String?,
  ) {
    resetClosedAudioSessionForNewPlayback(sessionState, identifier, uri)
  }

  private fun replaceOwnedThumbnail(source: Bitmap?): Boolean {
    if (source == null && thumbnail == null) return false
    if (source != null && source === lastThumbnailSource?.get() && thumbnail?.isRecycled == false) return false
    val ownedCopy =
      source?.let { bitmap ->
        runCatching { bitmap.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
      }
    val previous = thumbnail
    lastThumbnailSource = source?.let(::WeakReference)
    thumbnail = ownedCopy
    if (lastPaletteThumbnail === previous) lastPaletteThumbnail = null
    previous?.takeIf { it !== ownedCopy && !it.isRecycled }?.recycle()
    return previous !== ownedCopy
  }

  fun setPlaylistInfo(isAudio: Boolean) {
    notificationIsAudio = isAudio
    usesAudioBackgroundPlayback = isAudio
  }

  fun takeAudioOwnership(): Boolean {
    // During a foreground handoff, returning true means "ownership is intentionally not needed".
    // Do not request focus and bounce it back to PlayerActivity; that focus ping-pong is exactly
    // what can turn a notification tap into an unexpected pause.
    if (activityForeground || handingBackToActivity) return true
    if (ownsAudioFocus) {
      if (!hasAudioFocus) resumeAfterFocusGain = true
      return hasAudioFocus
    }
    val request =
      audioFocusRequest ?: AudioFocusRequest
        .Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(
          AudioAttributes
            .Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
            .build(),
        ).setOnAudioFocusChangeListener(audioFocusChangeListener)
        .build()
        .also { audioFocusRequest = it }
    audioFocusRequestSubmitted = true
    hasAudioFocus = audioManager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    ownsAudioFocus = hasAudioFocus
    return hasAudioFocus
  }

  private fun abandonAudioOwnership() {
    restoreDuckedVolume()
    val request = audioFocusRequest
    if (AudioFocusRegistrationPolicy.mustAbandon(audioFocusRequestSubmitted) && request != null) {
      // Also after a refused request or a lost focus: the listener is registered either way.
      runCatching { audioManager.abandonAudioFocusRequest(request) }
    } else if (ownsAudioFocus) {
      Log.w(TAG, "Owned audio focus without a request; focus may remain held")
    }
    audioFocusRequestSubmitted = false
    if (!ownsAudioFocus) {
      resumeAfterFocusGain = false
      return
    }
    audioFocusRequest = null
    ownsAudioFocus = false
    hasAudioFocus = false
    resumeAfterFocusGain = false
  }

  private fun restoreDuckedVolume() {
    volumeBeforeDuck?.let { volume -> PlaybackSession.setPropertyDouble("volume", volume) }
    volumeBeforeDuck = null
  }

  private fun playNextFromSession(): Boolean {
    if (!canHandleTransportAction()) return false
    activeNativeController()?.let { controller ->
      val advanced = controller.skipToNext()
      refreshTransportControls()
      return advanced
    }
    schedulePlaybackStateSave(force = true)
    val item = PlaybackSession.playNext()
    if (item == null) {
      refreshTransportControls()
      return false
    }
    applySessionItem(item)
    return true
  }

  private fun playPreviousFromSession() {
    if (!canHandleTransportAction()) return
    activeNativeController()?.let { controller ->
      controller.skipToPrevious()
      refreshTransportControls()
      return
    }
    schedulePlaybackStateSave(force = true)
    PlaybackSession.playPrevious()?.let(::applySessionItem) ?: refreshTransportControls()
  }

  private fun playQueueItemFromSession(index: Int): Boolean {
    if (!canHandleTransportAction()) return false
    schedulePlaybackStateSave(force = true)
    val item = PlaybackSession.playQueueItem(index)
    if (item == null) {
      refreshTransportControls()
      return false
    }
    applySessionItem(item)
    return true
  }

  private fun handleMediaPreviousAction() {
    when (gesturePreferences.mediaPreviousGesture.get()) {
      SingleActionGesture.Seek -> seekByConfiguredInterval(direction = -1)
      SingleActionGesture.PlayPause -> togglePlaybackFromNotification()
      SingleActionGesture.Custom -> PlaybackSession.command("keypress", CustomKeyCodes.MediaPrevious.keyCode)
      SingleActionGesture.None -> Unit
    }
  }

  private fun handleMediaNextAction() {
    when (gesturePreferences.mediaNextGesture.get()) {
      SingleActionGesture.Seek -> seekByConfiguredInterval(direction = 1)
      SingleActionGesture.PlayPause -> togglePlaybackFromNotification()
      SingleActionGesture.Custom -> PlaybackSession.command("keypress", CustomKeyCodes.MediaNext.keyCode)
      SingleActionGesture.None -> Unit
    }
  }

  private fun handleMediaPlayAction(shouldPlay: Boolean) {
    when (gesturePreferences.mediaPlayGesture.get()) {
      SingleActionGesture.PlayPause -> {
        activeNativeController()?.let { controller ->
          if (shouldPlay && !canResumeNativePlayback()) {
            paused = true
            refreshTransportControls()
            return
          }
          paused = !shouldPlay
          if (shouldPlay) controller.play() else controller.pause()
          refreshTransportControls()
          return
        }
        if (shouldPlay && !PlaybackSession.state.value.surfaceAttached && !takeAudioOwnership()) return
        PlaybackSession.setPropertyBoolean("pause", !shouldPlay)
        refreshTransportControls()
      }
      SingleActionGesture.Custom -> PlaybackSession.command("keypress", CustomKeyCodes.MediaPlay.keyCode)
      SingleActionGesture.Seek,
      SingleActionGesture.None,
      -> Unit
    }
  }

  private fun seekByConfiguredInterval(direction: Int) {
    val seconds = gesturePreferences.doubleTapToSeekDuration.get() * direction
    val seekMode =
      if (playerPreferences.usePreciseSeeking.get()) {
        "relative+exact"
      } else {
        "relative+keyframes"
      }
    PlaybackSession.command("seek", seconds.toString(), seekMode)
    refreshTransportControls()
  }

  private fun applySessionItem(item: PlaybackItem) {
    val itemChanged = mediaIdentifier != item.stableId || mediaUri != item.originalUri
    if (itemChanged) closedAudioSessionMarker.reserveResumeSaveSequence()
    val sessionState = PlaybackSession.state.value.copy(currentItem = item)
    resetUserClosedSessionForNewPlayback(sessionState, item.stableId, item.originalUri)
    val identity = MediaSessionItemIdentity(item.stableId, item.originalUri)
    val itemGeneration = mediaIdentityTracker.advance(identity)
    val artworkChanged = activeArtworkUri != sessionArtworkKey(item)
    val isAudio = resolveNotificationIsAudio(item, notificationIsAudio)
    notificationIsAudio = isAudio
    usesAudioBackgroundPlayback = isAudio
    mediaDurationIdentity = identity
    mediaDurationGeneration = sessionState.generation
    mediaIdentifier = item.stableId
    radioStreamTitle = null
    radioStreamArtist = null
    radioIcyTitle = null
    radioStationName = null
    radioStreamArtworkUri = null
    radioStationArtworkUri = null
    radioPictureBlock = null
    mediaTitle = FileTypeUtils.stripExtension(item.title.orEmpty()).ifBlank { getString(R.string.player_unknown_video) }
    mediaArtist = item.artist.orEmpty()
    mediaUri = item.originalUri
    activeArtworkUri = sessionArtworkKey(item)
    if (itemChanged) {
      currentPositionSeconds = 0.0
      lastPublishedPositionSeconds = 0.0
      mediaDurationSeconds = PlaybackDurationPolicy.initialDurationSeconds(item.durationSeconds)
      paused = false
      playbackSpeed = 1.0f
    }
    isCurrentFavorite = false
    if (itemChanged || artworkChanged) {
      chapters = emptyList()
      currentChapterIndex = -1
      replaceOwnedThumbnail(null)
      refreshNotificationPalette()
    }
    updateMediaSessionMetadata()
    updateMediaSessionPlaybackState()
    updateNotification()
    loadSessionArtwork(item, itemGeneration)
    refreshFavoriteState(item, itemGeneration)
    refreshCurrentRadioMetadata()
  }

  private fun captureMediaPropertyCallbackIdentity(): PlaybackPropertyCallbackIdentity {
    val sessionState = PlaybackSession.state.value
    val item = sessionState.currentItem ?: PlaybackSession.queue.value.currentItem
    return PlaybackPropertyCallbackIdentity(
      generation = sessionState.generation,
      item = item?.let { MediaSessionItemIdentity(it.stableId, it.originalUri) },
    )
  }

  private fun isCurrentMediaPropertyCallback(expected: PlaybackPropertyCallbackIdentity): Boolean {
    val sessionState = PlaybackSession.state.value
    if (sessionState.phase != PlaybackPhase.READY && sessionState.phase != PlaybackPhase.BACKGROUND) return false
    val item = sessionState.currentItem ?: PlaybackSession.queue.value.currentItem
    return PlaybackPropertyCallbackPolicy.isCurrent(expected, sessionState.generation, item)
  }

  private fun syncMediaDurationForCurrentItem() {
    val sessionState = PlaybackSession.state.value
    val item = sessionState.currentItem ?: PlaybackSession.queue.value.currentItem
    val identity = item?.let { MediaSessionItemIdentity(it.stableId, it.originalUri) }
    val sameItem = identity != null && identity == mediaDurationIdentity && sessionState.generation == mediaDurationGeneration
    val canReadLiveDuration = sessionState.phase == PlaybackPhase.READY || sessionState.phase == PlaybackPhase.BACKGROUND
    val observedDuration =
      if (canReadLiveDuration) runCatching { PlaybackSession.getPropertyDouble("duration") }.getOrNull()
      else null
    val isFiniteAudio = item?.isDefinitelyAudioOnly() == true && !isCurrentRadioItem()
    val previousDuration = if (sameItem) mediaDurationSeconds else 0.0
    val resolved =
      PlaybackDurationPolicy.resolve(
        previousDurationSeconds = previousDuration,
        observedDurationSeconds = observedDuration,
        sameItem = sameItem,
        preserveSameItemDuration = sameItem && isFiniteAudio,
      )
    val synchronizedDuration =
      resolved.takeIf { it > 0.0 }
        ?: item?.durationSeconds?.takeIf { it > 0 }?.toDouble()
        ?: 0.0
    val durationChanged =
      mediaDurationIdentity != identity ||
        mediaDurationGeneration != sessionState.generation ||
        mediaDurationSeconds != synchronizedDuration
    mediaDurationIdentity = identity
    mediaDurationGeneration = sessionState.generation
    mediaDurationSeconds = synchronizedDuration
    // The ordinary duration callback may arrive after this READY sync and
    // legitimately no-op on the equal value. Publish here so MediaSession and
    // the notification cannot retain the previous item's duration.
    if (durationChanged) {
      updateMediaSessionMetadata()
      updateMediaSessionPlaybackState()
      updateNotification()
    }
  }

  private fun updateMediaDuration(
    observedDuration: Double,
    callbackIdentity: PlaybackPropertyCallbackIdentity,
  ) {
    if (!isCurrentMediaPropertyCallback(callbackIdentity)) return
    val sessionState = PlaybackSession.state.value
    val item = sessionState.currentItem ?: PlaybackSession.queue.value.currentItem ?: return
    val identity = MediaSessionItemIdentity(item.stableId, item.originalUri)
    val sameItem = identity == mediaDurationIdentity && sessionState.generation == mediaDurationGeneration
    val finiteAudio = item.isDefinitelyAudioOnly() && !isCurrentRadioItem()
    val resolved =
      PlaybackDurationPolicy.resolve(
        previousDurationSeconds = if (sameItem) mediaDurationSeconds else 0.0,
        observedDurationSeconds = observedDuration,
        sameItem = sameItem,
        preserveSameItemDuration = sameItem && finiteAudio,
      )
    mediaDurationIdentity = identity
    mediaDurationGeneration = sessionState.generation
    if (mediaDurationSeconds == resolved) return
    mediaDurationSeconds = resolved
    updateMediaSessionMetadata()
    updateMediaSessionPlaybackState()
    updateNotification()
  }

  private fun refreshFavoriteState(
    item: PlaybackItem,
    expectedGeneration: Long = mediaIdentityTracker.generation(),
  ) {
    favoriteStateJob?.cancel()
    val expectedIdentifier = item.stableId
    // Must match the key the toggles and the in-app heart write: library items carry their own
    // favorite path, and the raw media URI never receives the favorite row.
    val favoritePath = item.favoritePath?.takeIf { it.isNotBlank() }
      ?: item.originalUri.ifBlank { item.playableUri }
    val isAudio = resolveNotificationIsAudio(item, notificationIsAudio)
    if (favoritePath.isBlank()) {
      if (isCurrentFavorite) {
        isCurrentFavorite = false
        refreshTransportControls()
      }
      return
    }
    favoriteStateJob =
      serviceScope.launch {
        playlistRepository.observeIsFavorite(favoritePath, isAudio).collect { favorite ->
          if (mediaIdentityTracker.isCurrent(
              MediaSessionItemIdentity(expectedIdentifier, item.originalUri),
              expectedGeneration,
            )) {
            if (isCurrentFavorite != favorite) {
              isCurrentFavorite = favorite
              refreshTransportControls()
            }
          }
        }
      }
  }

  /** Existing Progress-with-Chapters favorite path. Keep its behavior isolated and unchanged. */
  private fun toggleCurrentItemFavorite() {
    if (favoriteActionJob?.isActive == true) return
    val item = PlaybackSession.queue.value.currentItem ?: return
    val favoritePath = item.favoritePath?.takeIf { it.isNotBlank() }
      ?: item.originalUri.ifBlank { item.playableUri }
    val favoriteName = item.title?.takeIf { it.isNotBlank() } ?: mediaTitle
    val isAudio = resolveNotificationIsAudio(item, notificationIsAudio)
    val identity = MediaSessionItemIdentity(item.stableId, item.originalUri)
    val expectedGeneration = mediaIdentityTracker.generation()
    favoriteActionJob =
      serviceScope.launch {
        runCatching {
          withContext(Dispatchers.IO) {
            playlistRepository.toggleFavorite(favoritePath, favoriteName, isAudio)
          }
        }.onSuccess { favorite ->
          // Paint the heart from the write itself; the observer below is a live mirror, not the
          // only path that may update the icon.
          if (mediaIdentityTracker.isCurrent(identity, expectedGeneration) &&
            isCurrentFavorite != favorite
          ) {
            isCurrentFavorite = favorite
            refreshTransportControls()
          }
        }.onFailure { error ->
          Log.e(TAG, "Failed to toggle favorite from notification", error)
        }
      }
  }

  /** Media notification favorite path: serialize taps and publish the resulting state immediately. */
  private fun toggleCurrentMediaNotificationFavorite() {
    val item = PlaybackSession.queue.value.currentItem ?: return
    val favoritePath = item.favoritePath?.takeIf { it.isNotBlank() }
      ?: item.originalUri.ifBlank { item.playableUri }
    if (favoritePath.isBlank()) return
    val favoriteName = item.title?.takeIf { it.isNotBlank() } ?: mediaTitle
    val isAudio = resolveNotificationIsAudio(item, notificationIsAudio)
    val identity = MediaSessionItemIdentity(item.stableId, item.originalUri)
    val expectedGeneration = mediaIdentityTracker.generation()

    serviceScope.launch {
      runCatching {
        withContext(Dispatchers.IO) {
          mediaFavoriteActionMutex.withLock {
            playlistRepository.toggleFavorite(favoritePath, favoriteName, isAudio)
          }
        }
      }.onSuccess { favorite ->
        if (mediaIdentityTracker.isCurrent(identity, expectedGeneration) &&
          isCurrentFavorite != favorite
        ) {
          isCurrentFavorite = favorite
          refreshTransportControls()
        }
      }.onFailure { error ->
        Log.e(TAG, "Failed to toggle favorite from media notification", error)
      }
    }
  }

  private fun sessionArtworkLocalKey(item: PlaybackItem): String? =
    MusicArtworkPolicy.localEmbeddedArtworkKey(
      originalUri = item.originalUri,
      playableUri = item.playableUri,
      favoritePath = item.favoritePath,
    )

  private fun sessionArtworkKey(item: PlaybackItem): String? =
    MusicArtworkPolicy.sessionArtworkKey(
      artworkUri = item.artworkUri,
      originalUri = item.originalUri,
      playableUri = item.playableUri,
      favoritePath = item.favoritePath,
    )

  private fun loadSessionArtwork(
    item: PlaybackItem,
    expectedGeneration: Long = mediaIdentityTracker.generation(),
  ) {
    val artworkKey = sessionArtworkKey(item) ?: return
    val localArtworkKey = sessionArtworkLocalKey(item)
    val artworkUri = item.artworkUri?.takeIf { it.isNotBlank() }
    val sharedAlbumArt = MusicArtworkPolicy.isSharedMediaStoreAlbumArtUri(artworkUri)
    val sourceStr =
      if (artworkUri == null || sharedAlbumArt) {
        MusicArtworkPolicy.selectDurableTrackSource(item.originalUri, item.favoritePath, item.playableUri).orEmpty()
      } else {
        ""
      }
    if (artworkUri == null && (sourceStr.isBlank() || MusicArtworkPolicy.isRemoteArtworkUrl(sourceStr))) {
      return
    }
    val identity = MediaSessionItemIdentity(item.stableId, item.originalUri)
    serviceScope.launch {
      val loaded =
        withContext(Dispatchers.IO) {
          if (artworkUri != null && !sharedAlbumArt) {
            EmbeddedArtworkResolver.decodeArtworkUri(this@MediaPlaybackService, artworkUri)
          } else {
            val parsedSource = sourceStr.takeIf { it.isNotBlank() }?.let(Uri::parse)
            val cleanPath =
              item.favoritePath?.takeIf {
                it.isNotBlank() &&
                  !MusicArtworkPolicy.isEphemeralFdUri(it) &&
                  !MusicArtworkPolicy.isRemoteArtworkUrl(it) &&
                  !it.startsWith("content://", ignoreCase = true)
              } ?: when (parsedSource?.scheme?.lowercase(Locale.ROOT)) {
                null, "" -> sourceStr.takeIf { it.isNotBlank() }
                "file" -> parsedSource.path ?: sourceStr
                else -> null
              }
            EmbeddedArtworkResolver.decodeTrackArtwork(
              context = this@MediaPlaybackService,
              trackUri = parsedSource,
              trackPath = cleanPath,
              fallbackAlbumArtUri = artworkUri?.let(Uri::parse),
              albumTitle = item.albumTitle,
            ) ?: localArtworkKey?.let {
              LocalEmbeddedArtwork.resolveKey(this@MediaPlaybackService, it)
            }?.let {
              EmbeddedArtworkResolver.decodeArtworkUri(this@MediaPlaybackService, it)
            } ?: if (!item.isDefinitelyAudioOnly()) {
              extractVideoNotificationThumbnail(cleanPath ?: sourceStr)
            } else {
              null
            }
          }
        } ?: return@launch
      if (!mediaIdentityTracker.isCurrent(identity, expectedGeneration) ||
        activeArtworkUri != artworkKey || radioPictureBlock != null
      ) {
        return@launch
      }
      val changed = replaceOwnedThumbnail(loaded)
      if (changed) {
        refreshNotificationPalette()
        updateMediaSessionMetadata()
        updateNotification()
      }
    }
  }

  private fun isCurrentRadioItem(): Boolean {
    val queue = PlaybackSession.queue.value
    val item = queue.currentItem ?: return false
    val duration = mediaDurationSeconds.takeIf { it > 0.0 }?.toInt() ?: item.durationSeconds
    return RadioMetadataPolicy.isRadio(queue.isM3u, item.isDefinitelyAudioOnly(), item.originalUri.ifBlank { item.playableUri }, duration)
  }

  private fun refreshCurrentRadioMetadata() {
    val state = PlaybackSession.state.value
    if (state.phase != PlaybackPhase.READY && state.phase != PlaybackPhase.BACKGROUND) return
    val item = PlaybackSession.queue.value.currentItem ?: return
    if (mediaIdentifier != item.stableId || !isCurrentRadioItem()) return
    PlaybackSession.radioHeaders.value?.takeIf { it.first == item.stableId }?.second?.let { headers ->
      headers.icyName?.let { updateRadioMetadata("icy-name", it) }
      headers.icyLogo?.let { updateRadioMetadata("icy-logo", it) }
    }
    // A service may attach after these properties were already observed by the UI. Observing
    // again is deduplicated by PlaybackSession, so seed from the current file once as well.
    listOf(
      listOf("Title", "TITLE", "title"),
      listOf("Artist", "ARTIST", "artist"),
      listOf("icy-name"),
      listOf("icy-title"),
      listOf("icy-logo", "Artwork", "ARTWORK", "artwork"),
      listOf("METADATA_BLOCK_PICTURE", "metadata_block_picture"),
    ).forEach { keys ->
      keys.asSequence().mapNotNull { key ->
        val property = "metadata/by-key/$key"
        PlaybackSession.getPropertyString(property)?.takeIf { it.isNotBlank() }?.let { property to it }
      }.firstOrNull()?.let { (property, value) -> updateRadioMetadata(property, value) }
    }
  }

  private fun updateRadioMetadata(property: String, value: String) {
    val queue = PlaybackSession.queue.value
    val item = queue.currentItem ?: return
    val duration = mediaDurationSeconds.takeIf { it > 0.0 }?.toInt() ?: item.durationSeconds
    if (!RadioMetadataPolicy.isRadio(queue.isM3u, item.isDefinitelyAudioOnly(), item.originalUri.ifBlank { item.playableUri }, duration)) return
    when (property.substringAfterLast('/').lowercase(Locale.ROOT)) {
      "title" -> radioStreamTitle = value
      "artist" -> radioStreamArtist = value
      "icy-name" -> radioStationName = value
      "icy-title" -> radioIcyTitle = value
      "icy-logo" -> radioStationArtworkUri = value
      "artwork" -> radioStreamArtworkUri = value
      "metadata_block_picture" -> {
        val encoded = value.takeIf { it.isNotBlank() }
        if (radioPictureBlock == encoded) return
        radioPictureBlock = encoded
        val expectedIdentifier = item.stableId
        val identity = MediaSessionItemIdentity(item.stableId, item.originalUri)
        val expectedGeneration = mediaIdentityTracker.generation()
        serviceScope.launch {
          val cover = withContext(Dispatchers.IO) { RadioArtworkDecoder.decode(encoded) }
          if (!mediaIdentityTracker.isCurrent(identity, expectedGeneration) ||
            radioPictureBlock != encoded
          ) return@launch
          if (cover != null && replaceOwnedThumbnail(cover)) {
            refreshNotificationPalette()
            updateMediaSessionMetadata()
            updateNotification()
          } else if (cover == null) {
            radioPictureBlock = null
            clearRadioArtworkAndLoadFallback(item)
          }
        }
        return
      }
    }
    val presentation = RadioMetadataPolicy.presentation(radioStationName ?: item.title, radioStreamTitle, radioStreamArtist, radioIcyTitle, item.artworkUri ?: radioStationArtworkUri, radioStreamArtworkUri)
    val artworkChanged = activeArtworkUri != presentation.artworkUri
    if (mediaTitle == presentation.title && mediaArtist == presentation.artist.orEmpty() && !artworkChanged) return
    mediaTitle = presentation.title
    mediaArtist = presentation.artist.orEmpty()
    activeArtworkUri = presentation.artworkUri
    if (artworkChanged && radioPictureBlock == null) {
      replaceOwnedThumbnail(null)
      loadSessionArtworkUri(presentation.artworkUri, item.stableId)
    }
    serviceScope.launch {
      updateMediaSessionMetadata()
      updateNotification()
    }
  }

  private fun clearRadioArtworkAndLoadFallback(item: PlaybackItem) {
    val fallbackArtworkUri =
      RadioMetadataPolicy.presentation(
          radioStationName ?: item.title,
          radioStreamTitle,
          radioStreamArtist,
          radioIcyTitle,
          item.artworkUri ?: radioStationArtworkUri,
          radioStreamArtworkUri,
        )
        .artworkUri
    activeArtworkUri = fallbackArtworkUri
    replaceOwnedThumbnail(null)
    refreshNotificationPalette()
    updateMediaSessionMetadata()
    updateNotification()
    if (fallbackArtworkUri == item.artworkUri && !item.artworkUri.isNullOrBlank()) {
      loadSessionArtwork(item)
    } else {
      loadSessionArtworkUri(fallbackArtworkUri, item.stableId)
    }
  }

  private fun loadSessionArtworkUri(artworkUri: String?, expectedIdentifier: String) {
    if (!RadioMetadataPolicy.isHttpUrl(artworkUri)) return
    val currentItem = PlaybackSession.queue.value.currentItem ?: return
    val identity = MediaSessionItemIdentity(expectedIdentifier, currentItem.originalUri)
    val expectedGeneration = mediaIdentityTracker.generation()
    serviceScope.launch {
      val loaded = withContext(Dispatchers.IO) {
        EmbeddedArtworkResolver.decodeArtworkUri(this@MediaPlaybackService, artworkUri!!)
      } ?: return@launch
      if (!mediaIdentityTracker.isCurrent(identity, expectedGeneration) ||
        activeArtworkUri != artworkUri || radioPictureBlock != null
      ) return@launch
      if (replaceOwnedThumbnail(loaded)) {
        refreshNotificationPalette()
        updateMediaSessionMetadata()
        updateNotification()
      }
    }
  }

  private fun resolveNotificationIsAudio(
    item: PlaybackItem,
    fallback: Boolean,
  ): Boolean =
    when (item.declaredMediaKind()) {
      DeclaredPlaybackMediaKind.AUDIO -> true
      DeclaredPlaybackMediaKind.VIDEO -> false
      DeclaredPlaybackMediaKind.UNKNOWN -> fallback
    }

  private fun syncQueueState(queueState: PlaybackQueueState) {
    if (!::mediaSession.isInitialized) return
    publishMediaSessionQueue(queueState)
    // Repeat mode remains a player/queue feature, but is intentionally not published through
    // MediaSession so the Media notification cannot expose Repeat / Repeat One / Repeat All.
    mediaSession.setShuffleMode(
      if (queueState.shuffleEnabled) PlaybackStateCompat.SHUFFLE_MODE_ALL else PlaybackStateCompat.SHUFFLE_MODE_NONE,
    )

    val currentItem = queueState.currentItem
    val currentTitle =
      currentItem?.title?.let { FileTypeUtils.stripExtension(it) }.orEmpty().ifBlank {
        getString(R.string.player_unknown_video)
      }
    val radioPresentation = currentItem?.let { item ->
      val duration = mediaDurationSeconds.takeIf { it > 0.0 }?.toInt() ?: item.durationSeconds
      if (RadioMetadataPolicy.isRadio(queueState.isM3u, item.isDefinitelyAudioOnly(), item.originalUri.ifBlank { item.playableUri }, duration)) {
        RadioMetadataPolicy.presentation(radioStationName ?: item.title, radioStreamTitle, radioStreamArtist, radioIcyTitle, item.artworkUri ?: radioStationArtworkUri, radioStreamArtworkUri)
      } else null
    }
    val effectiveCurrentTitle = radioPresentation?.title ?: currentTitle
    val effectiveCurrentArtwork =
      radioPresentation?.artworkUri ?: currentItem?.let(::sessionArtworkKey)
    if (currentItem != null &&
      (currentItem.stableId != mediaIdentifier ||
        currentItem.originalUri != mediaUri ||
        effectiveCurrentTitle != mediaTitle ||
        (!isCurrentRadioItem() && currentItem.artist.orEmpty() != mediaArtist) ||
        effectiveCurrentArtwork != activeArtworkUri)
    ) {
      applySessionItem(currentItem)
    } else {
      refreshTransportControls()
    }
  }

  private fun publishMediaSessionQueue(queueState: PlaybackQueueState) {
    if (queueState.items.isEmpty()) {
      publishedQueueIndexes = emptyMap()
      activeQueueItemId = MediaSessionCompat.QueueItem.UNKNOWN_ID.toLong()
      mediaSession.setQueue(emptyList<MediaSessionCompat.QueueItem>())
      return
    }

    val halfWindow = MAX_MEDIA_SESSION_QUEUE_ITEMS / 2
    val firstIndex =
      (queueState.currentIndex - halfWindow)
        .coerceAtLeast(0)
        .coerceAtMost((queueState.items.size - MAX_MEDIA_SESSION_QUEUE_ITEMS).coerceAtLeast(0))
    val lastExclusive = (firstIndex + MAX_MEDIA_SESSION_QUEUE_ITEMS).coerceAtMost(queueState.items.size)
    val usedIds = mutableSetOf<Long>()
    val indexesById = LinkedHashMap<Long, Int>(lastExclusive - firstIndex)
    val published =
      (firstIndex until lastExclusive).map { index ->
        val item = queueState.items[index]
        var queueId = stableQueueId(item)
        if (queueId == MediaSessionCompat.QueueItem.UNKNOWN_ID.toLong()) queueId = 0L
        while (!usedIds.add(queueId)) {
          queueId++
          if (queueId == MediaSessionCompat.QueueItem.UNKNOWN_ID.toLong()) queueId++
        }
        indexesById[queueId] = index
        MediaSessionCompat.QueueItem(
          MediaDescriptionCompat
            .Builder()
            .setMediaId(item.stableId)
            .setTitle(item.title?.takeIf { it.isNotBlank() } ?: getString(R.string.player_unknown_video))
            .setSubtitle(item.artist?.takeIf { it.isNotBlank() })
            .build(),
          queueId,
        )
      }

    publishedQueueIndexes = indexesById
    activeQueueItemId = indexesById.entries.firstOrNull { it.value == queueState.currentIndex }?.key
      ?: MediaSessionCompat.QueueItem.UNKNOWN_ID.toLong()
    mediaSession.setQueue(published)
  }

  private fun stableQueueId(item: PlaybackItem): Long =
    item.stableId
      .substringAfterLast(':')
      .take(16)
      .toULongOrNull(16)
      ?.toLong()
      ?: item.stableId.hashCode().toLong()

  private fun refreshTransportControls() {
    updateMediaSessionPlaybackState()
    updateNotification()
  }

  private fun canResumeNativePlayback(): Boolean =
    activityForeground ||
      usesAudioBackgroundPlayback ||
      audioPreferences.backgroundPlayback.get()

  private fun togglePlaybackFromNotification() {
    if (!canHandleTransportAction()) return
    activeNativeController()?.let { controller ->
      val shouldPlay = !controller.currentState().playWhenReady
      if (shouldPlay && !canResumeNativePlayback()) {
        paused = true
        refreshTransportControls()
        return
      }
      paused = !shouldPlay
      controller.togglePlayPause()
      refreshTransportControls()
      return
    }
    val shouldPlay = PlaybackSession.getPropertyBoolean("pause") != false
    if (shouldPlay && !PlaybackSession.state.value.surfaceAttached && !takeAudioOwnership()) return
    paused = !shouldPlay
    PlaybackSession.setPropertyBoolean("pause", paused)
    refreshTransportControls()
  }

  private fun pauseDetachedPlaybackIfBackgroundDisabled(): Boolean {
    activeNativeController()?.let { controller ->
      val nativeState = controller.currentState()
      val shouldPauseNative =
        !usesAudioBackgroundPlayback &&
          !audioPreferences.backgroundPlayback.get() &&
          (nativeState.playWhenReady || nativeState.isPlaying)
      if (shouldPauseNative) {
        paused = true
        runCatching { controller.pause() }
        abandonAudioOwnership()
        updateMediaSessionPlaybackState()
        updateNotification()
        Log.d(TAG, "Paused Native playback: video background playback is off and the app left the foreground")
        return true
      }
      return false
    }
    val state = PlaybackSession.state.value
    val shouldPause =
      PlayerLifecyclePolicy.shouldPauseDetachedPlaybackOnAppBackground(
        serviceOwnsPlayback =
          isServiceRunning && !mpvAccessReleased && !activityForeground && !handingBackToActivity &&
            !state.surfaceAttached,
        isAudio = usesAudioBackgroundPlayback,
        audioBackgroundPlaybackEnabled = audioPreferences.audioBackgroundPlayback.get(),
        videoBackgroundPlaybackEnabled = audioPreferences.backgroundPlayback.get(),
        hasActiveItem =
          state.currentItem != null &&
            state.phase != PlaybackPhase.IDLE &&
            state.phase != PlaybackPhase.UNINITIALIZED,
        isPaused = PlaybackSession.getPropertyBoolean("pause") != false,
      )
    if (!shouldPause) return false
    paused = true
    PlaybackSession.setPropertyBoolean("pause", true)
    refreshTransportControls()
    Log.d(TAG, "Paused detached playback: background playback is off and the app left the foreground")
    return true
  }

  private fun stopPlaybackAndService(force: Boolean = false) {
    if (!force && !canHandleTransportAction()) return
    handingBackToActivity = false
    if (isAudioSessionClosedByUser()) {
      stopClosedSessionAndService()
      return
    }
    activeNativeController()?.let { controller ->
      runCatching { controller.stopAndClose() }
    }
    schedulePlaybackStateSave(force = true)
    torrentStreamingEngine.stopStream()
    PlaybackSession.stop(clearQueue = true)
    paused = true
    mediaSession.setPlaybackState(
      PlaybackStateCompat
        .Builder()
        .setActions(0L)
        .setState(PlaybackStateCompat.STATE_STOPPED, sanitizedPositionMs(), 0f, SystemClock.elapsedRealtime())
        .build(),
    )
    abandonAudioOwnership()
    stopForegroundNotification()
    stopSelf()
  }

  private fun stopClosedSessionAndService() {
    val nativeRendererOwner = isNativeRendererOwner()
    val playbackCapture =
      PlaybackSession.captureResumeState(
        fallbackPositionSeconds = currentPositionSeconds,
        allowNativePropertyReads = !nativeRendererOwner,
      )
    val queueState = playbackCapture.queueState
    val currentItem = queueState.currentItem ?: return
    val closeGeneration = playbackCapture.sessionState.generation
    val identifier = mediaIdentifier.ifBlank { currentItem.stableId }
    val closedByUser = closedAudioSessionMarker.isClosed(playbackCapture.sessionState, currentItem)
    if (!closedByUser || !closedAudioSessionMarker.isCurrentClosedSession(closeGeneration, currentItem)) return
    if (!closedAudioSessionMarker.beginClosePersistence(closeGeneration, currentItem)) return
    val closedSnapshot = if (closedByUser) closedAudioSessionMarker.snapshotFor(currentItem) else null
    val snapshot =
      if (!nativeRendererOwner && identifier.isNotBlank() && playbackCapture.position.isKnown &&
        playbackCapture.sessionState.phase in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND)
      ) {
        capturePlaybackStateSnapshot(identifier, oldState = null)
      } else {
        null
      }
    val positionSeconds = closedSnapshot?.positionSeconds ?: playbackCapture.position.positionSeconds
    val resumePaused = closedSnapshot?.paused ?: playbackCapture.paused
    val pendingSave = playbackStateSaveJob
    playbackStateSaveJob = null

    // Stop playback immediately, but keep the queue and service alive until the final snapshot is
    // durably written on the process-wide IO scope.
    paused = true
    if (nativeRendererOwner) {
      PlayerActivity.pauseNativePlaybackForClosedSession(closeGeneration, currentItem)
    } else {
      PlaybackSession.setPropertyBoolean("pause", true)
    }
    mediaSession.setPlaybackState(
      PlaybackStateCompat
        .Builder()
        .setActions(0L)
        .setState(PlaybackStateCompat.STATE_STOPPED, (positionSeconds * 1000).toLong(), 0f, SystemClock.elapsedRealtime())
        .build(),
    )
    abandonAudioOwnership()

    var teardownStarted = false
    var allowCapturedSessionTeardown = false
    suspend fun teardown() {
      if (teardownStarted) return
      teardownStarted = true
      withContext(Dispatchers.Main.immediate) {
        val liveState = PlaybackSession.state.value
        val liveItem = PlaybackSession.queue.value.currentItem
        val stillClosingCapturedSession =
          closedAudioSessionMarker.isCurrentClosedSession(closeGeneration, currentItem) &&
            liveState.generation == closeGeneration &&
            liveItem?.let { current ->
              current.stableId == currentItem.stableId && current.originalUri == currentItem.originalUri
            } == true
        if (!stillClosingCapturedSession) {
          if (liveItem == null) {
            closedAudioSessionMarker.snapshotFor(null)
          } else {
            resetUserClosedSessionForNewPlayback(liveState.copy(currentItem = liveItem), liveItem.stableId, liveItem.originalUri)
          }
          return@withContext
        }
        if (!allowCapturedSessionTeardown) return@withContext
        if (nativeRendererOwner) {
          runCatching { PlayerActivity.stopNativePlaybackForClosedSession(closeGeneration, currentItem) }
            .onFailure { error -> Log.e(TAG, "Error stopping Native playback after user close", error) }
        }
        runCatching { torrentStreamingEngine.stopStream() }
          .onFailure { error -> Log.e(TAG, "Error stopping stream after user close", error) }
        runCatching { PlaybackSession.stop(clearQueue = true) }
          .onFailure { error -> Log.e(TAG, "Error clearing playback after user close", error) }
        stopForegroundNotification()
        stopSelf()
      }
    }

    persistenceScope.launch {
      var closeSnapshotPersisted = false
      try {
        // A resume snapshot is best-effort; it must never keep a user-closed player/service alive.
        allowCapturedSessionTeardown = true
        closeSnapshotPersisted = persistBeforePlaybackTeardown(
          persist = {
            pendingSave?.cancelAndJoin()
            var persistedClosedSession = false
            for (attempt in 0..1) {
              persistedClosedSession = closedAudioSessionMarker.persistIfCloseIsCurrent(closeGeneration, currentItem) {
                saveSynchronousAudioResumeSnapshotIfAllowed(
                  context = applicationContext,
                  nativeRendererOwner = nativeRendererOwner,
                  identifier = identifier,
                  queueState = queueState,
                  positionSeconds = positionSeconds,
                  paused = resumePaused,
                  closedByUser = closedByUser,
                )
              }
              if (persistedClosedSession || !closedAudioSessionMarker.isClosePersistencePending(closeGeneration, currentItem)) break
              if (attempt == 0) kotlinx.coroutines.delay(100L)
            }
            if (persistedClosedSession && closedAudioSessionMarker.isCurrentClosedSession(closeGeneration, currentItem)) {
              try {
                snapshot?.let { persistPlaybackState(identifier, it) }
              } catch (error: Exception) {
                Log.e(TAG, "Error saving playback history after audio resume snapshot", error)
              }
            }
            persistedClosedSession
          },
          teardown = ::teardown,
        )
      } catch (error: kotlinx.coroutines.CancellationException) {
        throw error
      } catch (error: Exception) {
        Log.e(TAG, "Error persisting playback state before user-close teardown", error)
      } finally {
        withContext(kotlinx.coroutines.NonCancellable) {
          allowCapturedSessionTeardown = true
          try {
            teardown()
          } finally {
            closedAudioSessionMarker.finishClosePersistence(closeGeneration, currentItem)
          }
        }
      }
      if (!closeSnapshotPersisted) {
        Log.w(TAG, "Playback was stopped, but its resume snapshot could not be saved")
      }
    }
  }

  private fun stopDetachedPlaybackIfNeeded() {
    // Never kill the shared PlaybackSession media while an Activity is taking it back over.
    // A fresh launch may already have destroyed and recreated the shared session before this
    // service's asynchronous onDestroy() callback reaches here.
    if (mpvAccessReleased || activityForeground || handingBackToActivity) return
    if (PlaybackSession.state.value.surfaceAttached) return
    torrentStreamingEngine.stopStream()
    PlaybackSession.stop(clearQueue = false)
  }

  private fun handleDetachedEndOfFile(
    calledByForegroundOwner: Boolean = false,
    naturalEnd: Boolean = false,
  ) {
    // A foreground-owner delegation comes from a visible activity (PiP included), where the
    // surface stays attached; only an unattended session needs the detached-surface handoff.
    if ((activityForeground && !calledByForegroundOwner) ||
      (PlaybackSession.state.value.surfaceAttached && !calledByForegroundOwner) ||
      !foregroundReady
    ) {
      return
    }
    // A dropped network stream can drain the demuxer and flip eof-reached mid-file, so the
    // eof-reached observer demands a position at (or within a couple of seconds of) the known
    // duration. A natural END_FILE is the real end by definition, so it skips that rule.
    if (!naturalEnd && (mediaDurationSeconds <= 0.0 || currentPositionSeconds < mediaDurationSeconds - 2.0)) return
    if (endHandledGeneration == mediaGeneration) return
    endHandledGeneration = mediaGeneration
    endHandledPosition = currentPositionSeconds
    val queueState = PlaybackSession.queue.value
    val autoplay = if (notificationIsAudio) playerPreferences.autoplayNextAudio.get() else playerPreferences.autoplayNextVideo.get()
    when {
      queueState.repeatMode == RepeatMode.ONE -> {
        PlaybackSession.command("seek", "0", "absolute")
        PlaybackSession.setPropertyBoolean("pause", false)
      }
      autoplay || queueState.repeatMode == RepeatMode.ALL -> {
        // A delegated foreground EOF behaves like the activity's own: it keeps the ended item
        // and the queue unless close-after-playing is on, even when nothing follows.
        if (!playNextFromSession() &&
          (!calledByForegroundOwner || playerPreferences.closeAfterReachingEndOfVideo.get())
        ) {
          stopPlaybackAndService()
        }
      }
      else -> {
        // The activity's own EOF path keeps the ended item and the queue unless auto-close is
        // on, so a delegated foreground EOF must not clear them just because nothing follows.
        if (!calledByForegroundOwner || playerPreferences.closeAfterReachingEndOfVideo.get()) {
          stopPlaybackAndService()
        }
      }
    }
  }

  fun setChapters(chapters: List<ChapterNode>) {
    serviceScope.launch {
      this@MediaPlaybackService.chapters =
        chapters
          .filter { it.time.isFinite() && it.time >= 0f }
          .distinctBy { it.time }
          .sortedBy { it.time }
      currentChapterIndex =
        runCatching { PlaybackSession.getPropertyInt("chapter") }
          .getOrNull()
          ?.takeIf { it in this@MediaPlaybackService.chapters.indices }
          ?: -1
      updateNotification()
    }
  }

  private fun setupMediaSession() {
    mediaSession =
      MediaSessionCompat(this, TAG).apply {
        setCallback(
          object : MediaSessionCompat.Callback() {
            override fun onPlay() {
              if (!canHandleTransportAction()) return
              Log.d(TAG, "onPlay called")
              handleMediaPlayAction(shouldPlay = true)
            }

            override fun onPause() {
              if (!canHandleTransportAction()) return
              Log.d(TAG, "onPause called")
              handleMediaPlayAction(shouldPlay = false)
            }

            override fun onStop() {
              // A system Stop is an explicit close even during a brief ownership handoff.
              markUserClosedSession()
              if (!canHandleTransportAction()) return
              Log.d(TAG, "onStop called")
              stopPlaybackAndService()
            }

            override fun onSkipToNext() {
              if (!canHandleTransportAction()) return
              Log.d(TAG, "onSkipToNext called")
              playNextFromSession()
            }

            override fun onSkipToPrevious() {
              if (!canHandleTransportAction()) return
              Log.d(TAG, "onSkipToPrevious called")
              playPreviousFromSession()
            }

            override fun onSkipToQueueItem(id: Long) {
              if (!canHandleTransportAction()) return
              val index = publishedQueueIndexes[id] ?: return
              activeNativeController()?.let { controller ->
                controller.skipToQueueItem(index)
                refreshTransportControls()
                return
              }
              schedulePlaybackStateSave(force = true)
              PlaybackSession.playQueueItem(index)?.let(::applySessionItem)
            }

            override fun onSeekTo(pos: Long) {
              if (!canHandleTransportAction()) return
              Log.d(TAG, "onSeekTo called: $pos")
              val duration = sanitizedDurationMs()
              val resolvedPosition = pos.coerceIn(0L, duration.takeIf { it > 0L } ?: Long.MAX_VALUE)
              currentPositionSeconds = resolvedPosition / 1000.0
              val nativeController = activeNativeController()
              if (nativeController != null) {
                nativeController.seekTo(resolvedPosition)
              } else {
                PlaybackSession.setPropertyDouble("time-pos", currentPositionSeconds)
              }
              refreshTransportControls()
            }

            override fun onSetShuffleMode(shuffleMode: Int) {
              if (!canHandleDetachedTransport()) return
              when (shuffleMode) {
                PlaybackStateCompat.SHUFFLE_MODE_NONE -> PlaybackSession.setShuffleEnabled(false)
                PlaybackStateCompat.SHUFFLE_MODE_ALL -> PlaybackSession.setShuffleEnabled(true)
              }
            }

            override fun onCustomAction(
              action: String?,
              extras: android.os.Bundle?,
            ) {
              if (!canHandleTransportAction()) return
              when (action) {
                ACTION_NOTIFICATION_MEDIA_FAVORITE -> toggleCurrentMediaNotificationFavorite()
                ACTION_NOTIFICATION_CLOSE -> {
                  markUserClosedSession()
                  stopPlaybackAndService(force = true)
                }
              }
            }
          },
        )

        setPlaybackToLocal(AudioManager.STREAM_MUSIC)
        isActive = false
      }
    sessionToken = mediaSession.sessionToken
  }

  private fun canHandleDetachedTransport(): Boolean =
    !mpvAccessReleased && !activityForeground && !handingBackToActivity

  private fun canHandleTransportAction(): Boolean =
    (!mpvAccessReleased || activeNativeController() != null) &&
      !isAudioClosePersistencePending() &&
      (activityForeground || !handingBackToActivity)

  private var lastNativeThumbnailUri: String? = null

  private suspend fun extractVideoNotificationThumbnail(uri: String): Bitmap? {
    if (uri.isBlank() || uri.startsWith("http://") || uri.startsWith("https://")) return null
    return runCatching {
      val filePath = when {
        uri.startsWith("file://") -> android.net.Uri.parse(uri).path
        !uri.startsWith("content://") -> uri
        else -> null
      }
      runCatching {
        val parsedUri = android.net.Uri.parse(uri)
        val syntheticVideo = app.infinity.mpvz.domain.media.model.Video(
          id = uri.hashCode().toLong(),
          title = mediaTitle,
          displayName = mediaTitle,
          path = filePath ?: uri,
          uri = parsedUri,
          duration = (mediaDurationSeconds * 1000.0).toLong().coerceAtLeast(0L),
          durationFormatted = "",
          size = 0L,
          sizeFormatted = "",
          dateModified = 0L,
          dateAdded = 0L,
          mimeType = "video/*",
          bucketId = "",
          bucketDisplayName = "",
          width = 0,
          height = 0,
          fps = 0f,
          resolution = "",
        )
        thumbnailRepository.getThumbnail(syntheticVideo, 512, 512)
          ?.takeIf { !it.isRecycled }
          ?.copy(Bitmap.Config.ARGB_8888, false)
      }.getOrNull()?.let { return@runCatching it }
      if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
        if (uri.startsWith("content://")) {
          runCatching {
            contentResolver.loadThumbnail(android.net.Uri.parse(uri), android.util.Size(512, 512), null)
          }.getOrNull()?.let { return@runCatching it }
        } else if (!filePath.isNullOrBlank()) {
          runCatching {
            android.media.ThumbnailUtils.createVideoThumbnail(java.io.File(filePath), android.util.Size(512, 512), null)
          }.getOrNull()?.let { return@runCatching it }
        }
      }
      val retriever = android.media.MediaMetadataRetriever()
      try {
        if (uri.startsWith("content://") || uri.startsWith("file://")) {
          retriever.setDataSource(this@MediaPlaybackService, android.net.Uri.parse(uri))
        } else {
          retriever.setDataSource(uri)
        }
        val rawFrame =
          if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
            runCatching {
              retriever.getScaledFrameAtTime(5_000_000L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 512, 512)
            }.getOrNull()
              ?: runCatching {
                retriever.getScaledFrameAtTime(0L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 512, 512)
              }.getOrNull()
              ?: retriever.getFrameAtTime(0L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
              ?: retriever.getFrameAtTime(-1L)
          } else {
            retriever.getFrameAtTime(5_000_000L) ?: retriever.getFrameAtTime(0L) ?: retriever.getFrameAtTime(-1L)
          }
        val rotation = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        if (rawFrame != null && rotation != 0) {
          val matrix = android.graphics.Matrix().apply { postRotate(rotation.toFloat()) }
          val rotated = Bitmap.createBitmap(rawFrame, 0, 0, rawFrame.width, rawFrame.height, matrix, true)
          if (rotated !== rawFrame) rawFrame.recycle()
          rotated
        } else {
          rawFrame
        }
      } finally {
        runCatching { retriever.release() }
      }
    }.getOrNull()
  }

  private fun loadNativeNotificationThumbnail(uri: String) {
    if (uri.isBlank() || uri == lastNativeThumbnailUri) return
    lastNativeThumbnailUri = uri
    serviceScope.launch(Dispatchers.IO) {
      val bitmap = extractVideoNotificationThumbnail(uri)
      if (bitmap == null) {
        withContext(Dispatchers.Main) {
          if (lastNativeThumbnailUri == uri) lastNativeThumbnailUri = null
        }
        return@launch
      }
      withContext(Dispatchers.Main) {
        if (lastNativeThumbnailUri != uri || !isNativeRendererOwner()) {
          bitmap.recycle()
          return@withContext
        }
        val changed = replaceOwnedThumbnail(bitmap)
        bitmap.recycle()
        if (changed) {
          updateMediaSessionMetadata()
          updateNotification()
        }
      }
    }
  }

  private fun applyNativePlaybackUpdate(state: NativeMediaControlState) {
    val resolvedTitle = state.title.takeIf { it.isNotBlank() }?.let(FileTypeUtils::stripExtension)
    val metadataChanged =
      (resolvedTitle != null && resolvedTitle != mediaTitle) ||
        state.artist != mediaArtist ||
        (state.durationMs > 0L && abs(mediaDurationSeconds - state.durationMs / 1000.0) > 0.5)
    if (resolvedTitle != null) mediaTitle = resolvedTitle
    mediaArtist = state.artist
    state.uri?.takeIf { it.isNotBlank() }?.let { uri ->
      mediaUri = uri
      loadNativeNotificationThumbnail(uri)
    }
    state.identifier?.takeIf { it.isNotBlank() }?.let { mediaIdentifier = it }
    val nextPaused = !state.playWhenReady
    val playStateChanged = paused != nextPaused
    paused = nextPaused
    playbackSpeed = state.speed.takeIf { it.isFinite() && it > 0f } ?: 1.0f
    currentPositionSeconds = state.positionMs.coerceAtLeast(0L) / 1000.0
    if (state.durationMs > 0L) {
      mediaDurationSeconds = state.durationMs / 1000.0
    }
    if (metadataChanged) {
      updateMediaSessionMetadata()
    }
    updateMediaSessionPlaybackState()
    val now = SystemClock.elapsedRealtime()
    if (metadataChanged || playStateChanged || now - lastNotificationUpdateTime >= MEDIA_NOTIFICATION_UPDATE_INTERVAL_MS) {
      lastNotificationUpdateTime = now
      updateNotification()
    }
    if (!activityForeground) {
      scheduleNativePlaybackStateSave(state, force = playStateChanged || state.isEnded)
    }
  }

  private fun scheduleNativePlaybackStateSave(
    state: NativeMediaControlState,
    force: Boolean = false,
  ) {
    if ((!state.isReady && !state.isEnded) || state.durationMs <= 0L || isAudioClosePersistencePending()) return
    val identifier = state.identifier?.takeIf { it.isNotBlank() } ?: mediaIdentifier
    if (identifier.isBlank()) return
    val now = SystemClock.elapsedRealtime()
    if (!force && now - lastPlaybackStateSaveTime < PLAYBACK_STATE_SAVE_INTERVAL_MS) return
    lastPlaybackStateSaveTime = now
    val snapshot =
      PlaybackStateSnapshot(
        mediaIdentifier = identifier,
        mediaTitle = mediaTitle.ifBlank { identifier },
        recentlyPlayedUri = state.uri?.takeIf { it.isNotBlank() } ?: mediaUri?.takeIf { it.isNotBlank() },
        currentPosition = (state.positionMs.coerceAtLeast(0L) / 1000L).toInt(),
        duration = (state.durationMs.coerceAtLeast(0L) / 1000L).toInt(),
        isPositionRestorePending = false,
        positionIsKnown = true,
        mpvSettingsAreKnown = false,
        playbackSettingsAreKnown = false,
        videoPresentationIsKnown = false,
        playbackSpeed = state.speed.takeIf { it.isFinite() && it > 0f }?.toDouble() ?: DEFAULT_PLAYBACK_STATE_SPEED,
        videoZoom = 0f,
        videoAspect = "Fit",
        customAspectRatio = -1f,
        sid = -1,
        secondarySid = -1,
        subDelayMs = 0,
        subSpeed = DEFAULT_PLAYBACK_STATE_SUB_SPEED,
        aid = -1,
        audioDelayMs = 0,
        externalSubtitles = "",
        externalSubtitlesAreKnown = false,
        isAudioPlayback = usesAudioBackgroundPlayback,
      )
    val previousSave = playbackStateSaveJob
    previousSave?.cancel()
    playbackStateSaveJob =
      serviceScope.launch(Dispatchers.IO) {
        previousSave?.cancelAndJoin()
        persistPlaybackState(identifier, snapshot)
      }
  }

  private fun currentNotificationStyle(): NotificationStyle =
    advancedPreferences.notificationStyle
      .get()
      .takeIf { it.isSupportedOn(Build.VERSION.SDK_INT) }
      ?: NotificationStyle.Media

  private fun notificationsEnabled(): Boolean = currentNotificationStyle() != NotificationStyle.None

  private fun useProgressNotification(): Boolean = currentNotificationStyle() == NotificationStyle.Progress

  /**
   * A ProgressStyle notification and an active MediaSession are two independent System UI
   * surfaces on Android 16. Publishing both makes one selected notification preference appear as
   * two playback cards. Media Controls owns the MediaSession surface; Progress with Chapters owns
   * only the foreground notification and keeps its transport actions on explicit PendingIntents.
   */
  private fun syncMediaSessionVisibility() {
    if (!::mediaSession.isInitialized) return
    mediaSession.isActive = foregroundReady && currentNotificationStyle() == NotificationStyle.Media
  }

  private fun updateMediaSessionMetadata() {
    try {
      val title = mediaTitle.ifBlank { getString(R.string.player_unknown_video) }
      val metadataBuilder =
        MediaMetadataCompat
          .Builder()
          .putString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID, mediaIdentifier)
          .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
          .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, mediaArtist)
          .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, title)
          .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, sanitizedDurationMs())

      thumbnail?.let {
        metadataBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, it)
        metadataBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, it)
      }
      mediaSession.setMetadata(metadataBuilder.build())
      mediaSession.setSessionActivity(buildContentIntent())
    } catch (e: Exception) {
      Log.e(TAG, "Error updating MediaSession metadata", e)
    }
  }

  private fun updateMediaSessionPlaybackState() {
    if (isAudioClosePersistencePending()) return
    try {
      val nativeState = activeNativeController()?.currentState()
      val duration =
        nativeState?.durationMs?.takeIf { it > 0L } ?: sanitizedDurationMs()
      var actions =
        if (nativeState != null) {
          NativeMediaControlPolicy.computeTransportActions(
            isPlaying = nativeState.isPlaying,
            durationMs = duration,
            hasPrevious = nativeState.hasPrevious || PlaybackSession.hasPrevious(),
            hasNext = nativeState.hasNext || PlaybackSession.hasNext(),
          )
        } else {
          var mpvActions =
            PlaybackStateCompat.ACTION_PLAY_PAUSE or
              PlaybackStateCompat.ACTION_STOP
          mpvActions = mpvActions or if (paused) PlaybackStateCompat.ACTION_PLAY else PlaybackStateCompat.ACTION_PAUSE
          if (duration > 0L) mpvActions = mpvActions or PlaybackStateCompat.ACTION_SEEK_TO
          if (PlaybackSession.hasPrevious()) mpvActions = mpvActions or PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
          if (PlaybackSession.hasNext()) mpvActions = mpvActions or PlaybackStateCompat.ACTION_SKIP_TO_NEXT
          mpvActions
        }

      val state =
        if (nativeState != null) {
          NativeMediaControlPolicy.resolvePlaybackStateCode(
            isPlaying = nativeState.isPlaying,
            isBuffering = nativeState.isBuffering,
            isReady = nativeState.isReady,
            isEnded = nativeState.isEnded,
          )
        } else {
          when (PlaybackSession.state.value.phase) {
            PlaybackPhase.LOADING, PlaybackPhase.INITIALIZING -> PlaybackStateCompat.STATE_BUFFERING
            PlaybackPhase.UNINITIALIZED -> PlaybackStateCompat.STATE_NONE
            PlaybackPhase.IDLE, PlaybackPhase.STOPPING -> PlaybackStateCompat.STATE_STOPPED
            PlaybackPhase.ERROR -> PlaybackStateCompat.STATE_ERROR
            PlaybackPhase.READY, PlaybackPhase.BACKGROUND ->
              if (paused) PlaybackStateCompat.STATE_PAUSED else PlaybackStateCompat.STATE_PLAYING
          }
        }
      if (
        state == PlaybackStateCompat.STATE_STOPPED ||
        state == PlaybackStateCompat.STATE_NONE ||
        state == PlaybackStateCompat.STATE_ERROR
      ) {
        actions = 0L
      }
      val stateSpeed = if (state == PlaybackStateCompat.STATE_PLAYING) playbackSpeed else 0f
      val stateBuilder =
        PlaybackStateCompat
          .Builder()
          .setActions(actions)
          .setActiveQueueItemId(activeQueueItemId)
          .setState(state, sanitizedPositionMs(), stateSpeed, SystemClock.elapsedRealtime())
      if (actions != 0L && currentNotificationStyle() == NotificationStyle.Media) {
        val favoriteLabel = favoriteActionLabel()
        stateBuilder.addCustomAction(
          PlaybackStateCompat.CustomAction
            .Builder(ACTION_NOTIFICATION_MEDIA_FAVORITE, favoriteLabel, favoriteActionIcon())
            .build(),
        )
        stateBuilder.addCustomAction(
          PlaybackStateCompat.CustomAction
            .Builder(ACTION_NOTIFICATION_CLOSE, getString(R.string.notification_close), Icons.Platform.Close)
            .build(),
        )
      }
      mediaSession.setPlaybackState(stateBuilder.build())
    } catch (e: Exception) {
      Log.e(TAG, "Error updating MediaSession playback state", e)
    }
  }

  private fun updateNotification() {
    if (!notificationsEnabled()) {
      stopForegroundNotification()
      stopSelf()
      return
    }
    if (!foregroundReady) return
    if (isAudioClosePersistencePending()) return

    try {
      val notificationManager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
      notificationManager.notify(NOTIFICATION_ID, buildNotification())
      MusicPlayerWidgetProvider.publishProgress(currentPositionSeconds, sanitizedDurationMs())
      MusicPlayerWidgetProvider.refreshAll(applicationContext)
      lastNotificationUpdateTime = SystemClock.elapsedRealtime()
      lastPublishedPositionSeconds = currentPositionSeconds
    } catch (e: Exception) {
      Log.e(TAG, "Error updating notification", e)
    }
  }

  private fun sanitizedDurationMs(): Long {
    val queue = PlaybackSession.queue.value
    val item = queue.currentItem
    if (item != null && RadioMetadataPolicy.isRadio(
        queueIsM3u = queue.isM3u,
        itemIsAudio = item.isDefinitelyAudioOnly(),
        streamUri = item.originalUri.ifBlank { item.playableUri },
        durationSeconds = mediaDurationSeconds.takeIf { it.isFinite() }?.toInt(),
      )) return 0L
    val seconds = mediaDurationSeconds.takeIf { it.isFinite() && it > 0.0 } ?: return 0L
    return (seconds * 1000.0).coerceAtMost(Long.MAX_VALUE.toDouble()).toLong()
  }

  private fun sanitizedPositionMs(): Long {
    // ICY/live streams have no meaningful elapsed position. libmpv can expose
    // a demuxer clock or epoch-like time-pos; never publish it to MediaSession.
    if (isCurrentRadioItem()) return 0L
    if (!isNativeRendererOwner() && activeNativeController() == null) {
      val livePosition = runCatching { PlaybackSession.getPropertyDouble("time-pos") }.getOrNull()
      if (livePosition != null && livePosition.isFinite() && livePosition >= 0.0) {
        currentPositionSeconds = livePosition
      }
    }
    val seconds = currentPositionSeconds.takeIf { it.isFinite() && it > 0.0 } ?: return 0L
    return (seconds * 1000.0)
      .coerceAtMost(Long.MAX_VALUE.toDouble())
      .toLong()
      .coerceAtMost(sanitizedDurationMs().takeIf { it > 0L } ?: Long.MAX_VALUE)
  }

  // ==================== Notification Builders ====================

  private fun buildNotification(): Notification =
    if (useProgressNotification()) buildModernNotification() else buildLegacyNotification()

  private fun buildContentIntent(): PendingIntent {
    val currentItem = PlaybackSession.queue.value.currentItem
    val isAudio =
      notificationIsAudio || currentItem?.declaredMediaKind() == DeclaredPlaybackMediaKind.AUDIO
    val targetUri = currentItem?.originalUri?.takeIf { it.isNotBlank() } ?: mediaUri
    val targetTitle = currentItem?.title?.takeIf { it.isNotBlank() } ?: mediaTitle
    val targetIdentifier = currentItem?.stableId?.takeIf { it.isNotBlank() } ?: mediaIdentifier
    val contentIntent =
      Intent(this, PlayerActivity::class.java).apply {
        action = ACTION_OPEN_PLAYER
        type = currentItem?.mimeType ?: "audio/*".takeIf { isAudio }
        targetUri?.let { putExtra("uri", it) }
        putExtra("title", targetTitle)
        putExtra("media_identifier", targetIdentifier)
        putExtra(
          "position",
          (currentPositionSeconds
            .takeIf { it.isFinite() && it > 0.0 }
            ?.toLong()
            ?: 0L)
            .coerceIn(0L, Int.MAX_VALUE.toLong())
            .toInt(),
        )
        putExtra("launch_source", "notification")
        putExtra("internal_launch", true)
        putExtra("is_audio", isAudio)
        putExtra("media_library_audio", isAudio)
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
      }

    return PendingIntent.getActivity(
      this,
      if (isAudio) AUDIO_CONTENT_INTENT_REQUEST_CODE else VIDEO_CONTENT_INTENT_REQUEST_CODE,
      contentIntent,
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
  }

  private fun buildTransportIntent(
    action: String,
    requestCode: Int,
  ): PendingIntent =
    PendingIntent.getService(
      this,
      requestCode,
      Intent(this, MediaPlaybackService::class.java).apply {
        this.action = action
      },
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

  private fun prevAction() =
    NotificationCompat.Action(
      Icons.Platform.Previous,
      "Previous",
      buildTransportIntent(ACTION_NOTIFICATION_PREVIOUS, 1001),
    )

  private fun playPauseAction() =
    NotificationCompat.Action(
      if (paused) Icons.Platform.Play else Icons.Platform.Pause,
      if (paused) "Play" else "Pause",
      buildTransportIntent(ACTION_NOTIFICATION_PLAY_PAUSE, 1002),
    )

  private fun nextAction() =
    NotificationCompat.Action(
      Icons.Platform.Next,
      "Next",
      buildTransportIntent(ACTION_NOTIFICATION_NEXT, 1003),
    )

  /** Existing Progress-with-Chapters favorite action. */
  private fun favoriteAction() =
    NotificationCompat.Action(
      favoriteActionIcon(),
      favoriteActionLabel(),
      buildTransportIntent(ACTION_NOTIFICATION_FAVORITE, 1004),
    )

  /** Media notification favorite action, isolated from Progress-with-Chapters. */
  private fun mediaFavoriteAction() =
    NotificationCompat.Action(
      favoriteActionIcon(),
      favoriteActionLabel(),
      buildTransportIntent(ACTION_NOTIFICATION_MEDIA_FAVORITE, 1008),
    )

  private fun favoriteActionIcon(): Int =
    if (isCurrentFavorite) Icons.Platform.Favorite else Icons.Platform.FavoriteBorder

  private fun favoriteActionLabel(): String =
    getString(
      if (isCurrentFavorite) R.string.notification_saved_to_favorites else R.string.notification_add_to_favorites,
    )

  private fun closeAction() =
    NotificationCompat.Action(
      Icons.Platform.Close,
      getString(R.string.notification_close),
      buildTransportIntent(ACTION_NOTIFICATION_CLOSE, 1006),
    )

  private fun stopAction() =
    NotificationCompat.Action(
      Icons.Platform.Stop,
      "Stop",
      buildTransportIntent(ACTION_NOTIFICATION_STOP, 1006),
    )

  private fun chapterContentText(): String {
    val chapterName =
      if (currentChapterIndex >= 0) {
        chapters.getOrNull(currentChapterIndex)?.title?.takeIf { it.isNotBlank() }
      } else {
        null
      }
    return chapterName ?: mediaArtist.ifBlank { getString(R.string.notification_playing) }
  }

  private fun chapterLabel(): String {
    val chapterNumber = currentChapterIndex.takeIf { it in chapters.indices }?.plus(1)
    return if (chapterNumber != null) {
      getString(R.string.notification_chapter_counter, chapterNumber, chapters.size)
    } else {
      getString(R.string.notification_playing)
    }
  }

  private fun playbackTimeText(): String {
    val positionSeconds = sanitizedPositionMs() / 1000.0
    val durationSeconds = sanitizedDurationMs() / 1000.0
    return "${formatSeconds(positionSeconds)} / ${formatSeconds(durationSeconds)}"
  }

  private fun refreshNotificationPalette() {
    val currentThumbnail = thumbnail
    if (currentThumbnail === lastPaletteThumbnail) return

    // Extract dominant color from thumbnail for system-coherent appearance,
    // falling back to a neutral tone that blends with the system's glassmorphic style
    val dominantColor = currentThumbnail?.let { extractDominantColor(it) }
    accentColor = dominantColor ?: DEFAULT_ACCENT_COLOR
    accentColorDim = ColorUtils.setAlphaComponent(accentColor, 90)
    accentColorDone = ColorUtils.blendARGB(accentColor, Color.BLACK, 0.28f)
    lastPaletteThumbnail = currentThumbnail
  }

  private fun extractDominantColor(bitmap: Bitmap): Int? {
    if (bitmap.isRecycled) return null
    return try {
      val scaled = Bitmap.createScaledBitmap(bitmap, 24, 24, true)
      var r = 0L
      var g = 0L
      var b = 0L
      var count = 0
      for (x in 0 until scaled.width) {
        for (y in 0 until scaled.height) {
          val pixel = scaled.getPixel(x, y)
          r += Color.red(pixel)
          g += Color.green(pixel)
          b += Color.blue(pixel)
          count++
        }
      }
      if (scaled != bitmap) scaled.recycle()
      if (count == 0) return null
      Color.rgb((r / count).toInt(), (g / count).toInt(), (b / count).toInt())
    } catch (_: Exception) {
      null
    }
  }

  /**
   * Android 16+ (API 36): Progress-centric notification with chapter segment indicators.
   * This style uses explicit notification actions instead of also advertising a MediaSession,
   * which would make System UI render a second playback card.
   */
  private fun buildModernNotification(): Notification {
    val (maximum, position) = notificationProgress()
    val style = NotificationCompat.ProgressStyle().setStyledByProgress(false)

    if (maximum <= 0) {
      style.addProgressSegment(
        NotificationCompat.ProgressStyle
          .Segment(100)
          .setColor(accentColor),
      )
      style.setProgressIndeterminate(true)
    } else {
      val chapterBoundaries =
        buildList {
          add(0)
          if (maximum > 1) {
            chapters.forEach { chapter ->
              chapter.time
                .takeIf { it.isFinite() && it > 0f }
                ?.let { time -> add(time.toInt().coerceIn(1, maximum - 1)) }
            }
          }
          add(maximum)
        }.distinct().sorted()

      chapterBoundaries.zipWithNext().forEach { (start, end) ->
        val color =
          when {
            end <= position -> accentColorDone
            start <= position -> accentColor
            else -> accentColorDim
          }
        style.addProgressSegment(
          NotificationCompat.ProgressStyle.Segment(end - start).setColor(color),
        )
      }
      style.setProgress(position)
    }

    val builder =
      NotificationCompat
        .Builder(this, NOTIFICATION_CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_launcher_monochrome)
        .setContentTitle(mediaTitle.ifBlank { getString(R.string.player_unknown_video) })
        .setContentText(chapterContentText())
        .setSubText(chapterLabel())
        .setLargeIcon(thumbnail)
        .setContentIntent(buildContentIntent())
        .setDeleteIntent(buildTransportIntent(ACTION_NOTIFICATION_STOP, 1005))
        .setOngoing(!paused)
        .setRequestPromotedOngoing(true)
        .setAutoCancel(false)
        .setSilent(true)
        .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
        .setColor(DEFAULT_ACCENT_COLOR)
        .setColorized(false)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .setOnlyAlertOnce(true)
        .addAction(prevAction())
        .addAction(playPauseAction())
        .addAction(nextAction())
        .addAction(favoriteAction())
        .addAction(stopAction())

    // Set ProgressStyle — this sets the visual style to segmented progress
    if (!paused && maximum > 0) {
      val remainingMs = (sanitizedDurationMs() - sanitizedPositionMs()).coerceAtLeast(0L)
      val adjustedRemainingMs = (remainingMs / playbackSpeed.coerceAtLeast(0.01f)).toLong()
      builder.setWhen(System.currentTimeMillis() + adjustedRemainingMs)
      builder.setShowWhen(true)
    } else {
      builder.setShowWhen(false)
    }
    builder.setStyle(style)
    builder.setShortCriticalText(formatSeconds(currentPositionSeconds))

    return builder.build()
  }

  /**
   * Pre-Android 16: Classic MediaStyle notification with linear progress bar and chapter text.
   * Uses the system notification surface instead of forcing a colorized card tint.
   */
  private fun buildLegacyNotification(): Notification {
    val (maximum, position) = notificationProgress()

    return NotificationCompat
      .Builder(this, NOTIFICATION_CHANNEL_ID)
      .setContentTitle(mediaTitle.ifBlank { getString(R.string.player_unknown_video) })
      .setContentText(chapterContentText())
      .setSubText(playbackTimeText())
      .setSmallIcon(R.drawable.ic_launcher_monochrome)
      .setLargeIcon(thumbnail)
      .setContentIntent(buildContentIntent())
      .setDeleteIntent(buildTransportIntent(ACTION_NOTIFICATION_CLOSE, 1005))
      .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
      .setOnlyAlertOnce(true)
      .setOngoing(!paused)
      .setAutoCancel(false)
      .setSilent(true)
      .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
      .setColor(DEFAULT_ACCENT_COLOR)
      .setColorized(false)
      .addAction(mediaFavoriteAction())
      .addAction(prevAction())
      .addAction(playPauseAction())
      .addAction(nextAction())
      .addAction(closeAction())
      .setStyle(
        androidx.media.app.NotificationCompat
          .MediaStyle()
          .setMediaSession(mediaSession.sessionToken)
          .setShowActionsInCompactView(1, 2, 3),
      ).setProgress(maximum, position, maximum <= 0)
      .setPriority(NotificationCompat.PRIORITY_LOW)
      .build()
  }

  /** Notification progress uses whole seconds to stay within the platform's Int-sized API. */
  private fun notificationProgress(): Pair<Int, Int> {
    val duration = mediaDurationSeconds.takeIf { it.isFinite() && it > 0.0 } ?: return 0 to 0
    val maximum = ceil(duration).coerceAtMost(Int.MAX_VALUE.toDouble()).toInt().coerceAtLeast(1)
    val position =
      currentPositionSeconds
        .takeIf { it.isFinite() && it > 0.0 }
        ?.toLong()
        ?.coerceIn(0L, maximum.toLong())
        ?.toInt()
        ?: 0
    return maximum to position
  }

  private fun stopForegroundNotification() {
    foregroundReady = false
    if (::mediaSession.isInitialized) mediaSession.isActive = false
    runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        stopForeground(STOP_FOREGROUND_REMOVE)
      } else {
        @Suppress("DEPRECATION")
        stopForeground(true)
      }
    }.onFailure { error ->
      Log.e(TAG, "Error stopping foreground notification", error)
    }

    runCatching {
      val notificationManager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
      notificationManager.cancel(NOTIFICATION_ID)
    }.onFailure { error ->
      Log.e(TAG, "Error canceling playback notification", error)
    }
  }

  private fun formatSeconds(seconds: Double): String {
    val t = seconds.takeIf { it.isFinite() && it > 0.0 }?.toLong() ?: 0L
    val h = t / 3600
    val m = (t % 3600) / 60
    val s = t % 60
    return if (h > 0) {
      String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
      String.format(Locale.US, "%02d:%02d", m, s)
    }
  }

  // ==================== MPV Event Observers ====================

  override fun eventProperty(property: String) {}

  override fun eventProperty(
    property: String,
    value: Long,
  ) {
    val callbackIdentity = captureMediaPropertyCallbackIdentity()
    when (property) {
      "chapter" -> {
        serviceScope.launch {
          if (!isCurrentMediaPropertyCallback(callbackIdentity)) return@launch
          currentChapterIndex = value.takeIf { it in 0L..chapters.lastIndex.toLong() }?.toInt() ?: -1
          updateNotification()
        }
      }
      "duration" -> serviceScope.launch {
        if (!isCurrentMediaPropertyCallback(callbackIdentity)) return@launch
        updateMediaDuration(value.toDouble(), callbackIdentity)
      }
    }
  }

  override fun eventProperty(
    property: String,
    value: Boolean,
  ) {
    when (property) {
      "pause" -> {
        serviceScope.launch {
          paused = value
          updateMediaSessionPlaybackState()
          updateNotification()
          schedulePlaybackStateSave(force = true)
        }
      }
      "eof-reached" -> {
        // keep-open never emits a natural END_FILE, so detached advance must key off this flag.
        if (value &&
          mediaDurationSeconds > 0.0 &&
          currentPositionSeconds >= mediaDurationSeconds - 2.0
        ) {
          serviceScope.launch { handleDetachedEndOfFile() }
        }
      }
    }
  }

  override fun eventProperty(
    property: String,
    value: String,
  ) {
    val callbackIdentity = captureMediaPropertyCallbackIdentity()
    if (callbackIdentity.item == null) return
    val phase = PlaybackSession.state.value.phase
    if (phase != PlaybackPhase.READY && phase != PlaybackPhase.BACKGROUND) return
    when (property) {
      "media-title" -> {
        if (isCurrentRadioItem()) {
          val item = PlaybackSession.queue.value.currentItem
          val headerStation = PlaybackSession.radioHeaders.value?.takeIf { it.first == item?.stableId }?.second?.icyName
          RadioMetadataPolicy.trackFromMediaTitle(value, radioStationName ?: headerStation ?: item?.title)?.let { title ->
            serviceScope.launch {
              if (!isCurrentMediaPropertyCallback(callbackIdentity)) return@launch
              updateRadioMetadata("icy-title", title)
            }
          }
          return
        }
        if (value.isNotBlank()) {
          serviceScope.launch {
            if (!isCurrentMediaPropertyCallback(callbackIdentity)) return@launch
            if (mediaTitle == value) return@launch
            mediaTitle = value
            updateMediaSessionMetadata()
            updateNotification()
          }
        }
      }
      "metadata/artist" -> {
        if (isCurrentRadioItem()) {
          serviceScope.launch {
            if (!isCurrentMediaPropertyCallback(callbackIdentity)) return@launch
            updateRadioMetadata(property, value)
          }
          return
        }
        serviceScope.launch {
          if (!isCurrentMediaPropertyCallback(callbackIdentity)) return@launch
          if (mediaArtist == value) return@launch
          mediaArtist = value
          updateMediaSessionMetadata()
          updateNotification()
        }
      }
      "metadata/by-key/Title", "metadata/by-key/TITLE", "metadata/by-key/title", "metadata/by-key/icy-title", "metadata/icy-title",
      "metadata/by-key/icy-name", "metadata/icy-name", "metadata/by-key/icy-logo", "metadata/icy-logo",
      "metadata/by-key/Artist", "metadata/by-key/ARTIST", "metadata/by-key/artist",
      "metadata/by-key/Artwork", "metadata/by-key/ARTWORK", "metadata/by-key/artwork", "metadata/artwork",
      "metadata/by-key/METADATA_BLOCK_PICTURE", "metadata/by-key/metadata_block_picture" -> serviceScope.launch {
        if (!isCurrentMediaPropertyCallback(callbackIdentity)) return@launch
        updateRadioMetadata(property, value)
      }
    }
  }

  override fun eventProperty(
    property: String,
    value: Double,
  ) {
    val callbackIdentity = captureMediaPropertyCallbackIdentity()
    when (property) {
      "time-pos" -> {
        if (!isCurrentMediaPropertyCallback(callbackIdentity)) return
        currentPositionSeconds = value.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        // Playback moved back before where the last end was consumed (repeat-one restart or a
        // backward seek), so the next end of file is a fresh end and must be acted on.
        if (endHandledGeneration == mediaGeneration && currentPositionSeconds < endHandledPosition - 1.0) {
          endHandledGeneration = -1L
        }
        val currentTime = SystemClock.elapsedRealtime()
        val updateInterval =
          if (useProgressNotification()) {
            PROGRESS_NOTIFICATION_UPDATE_INTERVAL_MS
          } else {
            MEDIA_NOTIFICATION_UPDATE_INTERVAL_MS
          }
        val elapsedSinceUpdate = (currentTime - lastNotificationUpdateTime).coerceAtLeast(0L)
        val expectedAdvance = elapsedSinceUpdate / 1000.0 * playbackSpeed.coerceAtLeast(0f)
        val positionJump = abs(currentPositionSeconds - lastPublishedPositionSeconds) > expectedAdvance + 3.0
        if (elapsedSinceUpdate >= updateInterval || positionJump) {
          lastNotificationUpdateTime = currentTime
          lastPublishedPositionSeconds = currentPositionSeconds
          serviceScope.launch {
            if (!isCurrentMediaPropertyCallback(callbackIdentity)) return@launch
            schedulePlaybackStateSave()
            updateMediaSessionPlaybackState()
            updateNotification()
          }
        }
      }
      "duration" -> {
        serviceScope.launch {
          if (!isCurrentMediaPropertyCallback(callbackIdentity)) return@launch
          updateMediaDuration(value, callbackIdentity)
        }
      }
      "speed" -> {
        serviceScope.launch {
          if (!isCurrentMediaPropertyCallback(callbackIdentity)) return@launch
          val resolvedSpeed = value.toFloat().takeIf { it.isFinite() && it > 0f } ?: 1.0f
          if (playbackSpeed == resolvedSpeed) return@launch
          playbackSpeed = resolvedSpeed
          updateMediaSessionPlaybackState()
          updateNotification()
        }
      }
    }
  }

  override fun eventProperty(
    property: String,
    value: MPVNode,
  ) {}

  override fun event(
    eventId: Int,
    data: MPVNode,
  ) {
    if (eventId == MPVLib.MpvEvent.MPV_EVENT_SHUTDOWN) {
      Log.d(TAG, "MPV shutdown event received, stopping service")
      savePlaybackStateNow()
      stopSelf()
      return
    }

    if (eventId == MPVLib.MpvEvent.MPV_EVENT_FILE_LOADED) {
      mediaGeneration++
      return
    }

    if (eventId == MPVLib.MpvEvent.MPV_EVENT_END_FILE) {
      if (PlaybackSession.isNaturalEndFile(data)) {
        // eof-reached handles the same end first; if a new file has loaded by the time this
        // deferred call runs, the END_FILE belongs to the file that already advanced.
        val generation = mediaGeneration
        serviceScope.launch {
          if (generation != mediaGeneration) return@launch
          handleDetachedEndOfFile(naturalEnd = true)
        }
      }

      // The current file has finished (or been quit). Release the static
      // thumbnail Bitmap reference now so it does not linger in the
      // companion object for the entire process lifetime — which can be
      // long if the service is killed by the system without onDestroy
      // being called. The next file loaded will set a fresh thumbnail
      // via setMediaInfo(). See issue 2.4 in the leak audit.
      // We null the companion field (not the local instance field) so
      // the next setMediaInfo call starts from a clean state.
      if (PlaybackSession.queue.value.currentItem == null) replaceOwnedThumbnail(null)
    }
  }

  private fun capturePendingPlaybackStateSave(
    playbackCapture: PlaybackResumeStateCapture,
    identifier: String,
  ): PendingPlaybackStateSave {
    val queueState = playbackCapture.queueState
    val currentItem = queueState.currentItem
    val closedByUser = closedAudioSessionMarker.isClosed(playbackCapture.sessionState, currentItem)
    val closedSnapshot =
      if (closedByUser) closedAudioSessionMarker.snapshotForCapture(playbackCapture.sessionState, currentItem) else null
    val snapshot =
      if (playbackCapture.sessionState.phase in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND) &&
        playbackCapture.position.isKnown
      ) {
        capturePlaybackStateSnapshot(identifier, oldState = null)
      } else {
        null
      }
    return PendingPlaybackStateSave(
      playbackCapture = playbackCapture,
      identifier = identifier,
      resumeSaveSequence = closedAudioSessionMarker.reserveResumeSaveSequence(),
      resumePositionSeconds = closedSnapshot?.positionSeconds ?: playbackCapture.position.positionSeconds,
      resumePaused = closedSnapshot?.paused ?: playbackCapture.paused,
      closedByUser = closedByUser,
      snapshot = snapshot,
    )
  }

  private suspend fun persistPlaybackStateSave(save: PendingPlaybackStateSave) {
    try {
      val playbackCapture = save.playbackCapture
      closedAudioSessionMarker.persistResumeSnapshotIfCurrent(
        sessionState = playbackCapture.sessionState,
        currentItem = playbackCapture.queueState.currentItem,
        closedByUser = save.closedByUser,
        resumeSaveSequence = save.resumeSaveSequence,
      ) {
        AudioPlaybackResumeStore.save(
          applicationContext,
          playbackCapture.queueState,
          save.resumePositionSeconds,
          save.resumePaused,
          closedByUser = save.closedByUser,
        )
      }
      save.snapshot?.let { persistPlaybackState(save.identifier, it) }
    } catch (error: kotlinx.coroutines.CancellationException) {
      throw error
    } catch (error: Exception) {
      Log.e(TAG, "Error saving playback state from service", error)
    } finally {
      if (pendingPlaybackStateSave === save) pendingPlaybackStateSave = null
    }
  }

  private fun schedulePlaybackStateSave(force: Boolean = false) {
    if (isNativeRendererOwner() || isAudioClosePersistencePending()) return
    val playbackCapture = PlaybackSession.captureResumeState(currentPositionSeconds)
    val queueState = playbackCapture.queueState
    val identifier = mediaIdentifier.ifBlank { queueState.currentItem?.stableId.orEmpty() }
    if (identifier.isBlank()) return

    val now = SystemClock.elapsedRealtime()
    if (!force && now - lastPlaybackStateSaveTime < PLAYBACK_STATE_SAVE_INTERVAL_MS) return
    lastPlaybackStateSaveTime = now
    val save = capturePendingPlaybackStateSave(playbackCapture, identifier)
    val previousSave = playbackStateSaveJob
    previousSave?.cancel()
    pendingPlaybackStateSave = save
    playbackStateSaveJob =
      serviceScope.launch(Dispatchers.IO) {
        previousSave?.cancelAndJoin()
        persistPlaybackStateSave(save)
      }
  }

  private fun savePlaybackStateNow() {
    if (isNativeRendererOwner() || isAudioClosePersistencePending()) return
    val playbackCapture = PlaybackSession.captureResumeState(currentPositionSeconds)
    val queueState = playbackCapture.queueState
    val pending = pendingPlaybackStateSave
    val phase = playbackCapture.sessionState.phase
    val identifier =
      mediaIdentifier.ifBlank {
        (
          queueState.currentItem?.stableId
            ?: pending?.takeIf { phase in setOf(PlaybackPhase.STOPPING, PlaybackPhase.IDLE) }?.identifier
        ).orEmpty()
      }
    if (identifier.isBlank()) return

    if (phase in setOf(PlaybackPhase.STOPPING, PlaybackPhase.IDLE)) {
      if (
        pending == null ||
        !shouldTransferPendingPlaybackStateSave(
          phase = playbackCapture.sessionState.phase,
          currentIdentifier = identifier,
          currentItem = queueState.currentItem,
          pendingIdentifier = pending.identifier,
          pendingItem = pending.playbackCapture.queueState.currentItem,
        )
      ) return

      pendingPlaybackStateSave = null
      val previousSave = playbackStateSaveJob
      previousSave?.cancel()
      playbackStateSaveJob =
        persistenceScope.launch {
          previousSave?.cancelAndJoin()
          persistPlaybackStateSave(pending)
        }
      return
    }

    // Every libmpv read happens here, so the database write can safely outlive the service.
    val save = capturePendingPlaybackStateSave(playbackCapture, identifier)
    val previousSave = playbackStateSaveJob
    previousSave?.cancel()
    pendingPlaybackStateSave = save
    playbackStateSaveJob =
      persistenceScope.launch {
        previousSave?.cancelAndJoin()
        persistPlaybackStateSave(save)
      }
  }

  private fun savePlaybackStateSynchronously() {
    val nativeRendererOwner = isNativeRendererOwner()
    val playbackCapture =
      PlaybackSession.captureResumeState(
        fallbackPositionSeconds = currentPositionSeconds,
        allowNativePropertyReads = !nativeRendererOwner,
      )
    val queueState = playbackCapture.queueState
    val identifier = mediaIdentifier.ifBlank { queueState.currentItem?.stableId.orEmpty() }
    val closedByUser = closedAudioSessionMarker.isClosed(playbackCapture.sessionState, queueState.currentItem)
    if (closedAudioSessionMarker.isClosePersistencePending(playbackCapture.sessionState.generation, queueState.currentItem)) return
    val shouldSkipSave =
      shouldSkipSynchronousPlaybackStateSave(
        nativeRendererOwner = nativeRendererOwner,
        identifier = identifier,
        closedByUser = closedByUser,
        currentItem = queueState.currentItem,
      )
    if (shouldSkipSave) return
    val snapshot =
      if (nativeRendererOwner || identifier.isBlank() || !playbackCapture.position.isKnown ||
        playbackCapture.sessionState.phase !in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND)
      ) {
        null
      } else {
        capturePlaybackStateSnapshot(identifier, oldState = null)
      }
    val closedSnapshot =
      if (closedByUser) closedAudioSessionMarker.snapshotForCapture(playbackCapture.sessionState, queueState.currentItem) else null
    val fallbackPositionSeconds = playbackCapture.position.positionSeconds
    val fallbackPaused = if (nativeRendererOwner) playbackCapture.sessionState.paused else paused
    val resumePositionSeconds = closedSnapshot?.positionSeconds ?: fallbackPositionSeconds
    val resumePaused = closedSnapshot?.paused ?: fallbackPaused
    val resumeSaveSequence = closedAudioSessionMarker.reserveResumeSaveSequence()

    val pendingSave = playbackStateSaveJob
    runBlocking(Dispatchers.IO) {
      pendingSave?.cancelAndJoin()
      closedAudioSessionMarker.persistResumeSnapshotIfCurrent(
        sessionState = playbackCapture.sessionState,
        currentItem = queueState.currentItem,
        closedByUser = closedByUser,
        resumeSaveSequence = resumeSaveSequence,
      ) {
        saveSynchronousAudioResumeSnapshotIfAllowed(
          context = applicationContext,
          nativeRendererOwner = nativeRendererOwner,
          identifier = identifier,
          queueState = queueState,
          positionSeconds = resumePositionSeconds,
          paused = resumePaused,
          closedByUser = closedByUser,
        )
      }
      snapshot?.let { persistPlaybackState(identifier, it) }
    }
  }

  private suspend fun persistPlaybackState(
    identifier: String,
    capturedSnapshot: PlaybackStateSnapshot,
  ) {
    if (identifier.isBlank() || capturedSnapshot.mediaIdentifier != identifier) return
    if (!shouldPersistVideoPlaybackState(capturedSnapshot)) return

    try {
      PlaybackStateSaveCoordinator.persistIfNewest(
        mediaIdentifier = identifier,
        sequence = capturedSnapshot.captureSequence,
      ) {
        val oldState = playbackStateRepository.getVideoDataByTitle(identifier)
        val playbackState =
          PlaybackStatePersistence.buildEntity(
            oldState = oldState,
            snapshot = capturedSnapshot,
            savePositionOnQuit = playerPreferences.savePositionOnQuit.get(),
            watchedThreshold = browserPreferences.watchedThreshold.get(),
          )
        val accepted = playbackStateRepository.upsert(playbackState, capturedSnapshot.capturedAt)
        if (accepted && shouldRemoveRecentlyPlayedEntry(capturedSnapshot, playbackState)) {
          RecentlyPlayedOps.onVideoFinished(applicationContext, capturedSnapshot.recentlyPlayedUri.orEmpty())
        }
        if (playbackState.hasBeenWatched && oldState?.hasBeenWatched != true) {
          MediaFileRepository.invalidateTreeCache()
          MediaLibraryEvents.notifyChanged()
        }
        PlaybackStateEvents.notifyChanged(identifier)
      }
    } catch (error: kotlinx.coroutines.CancellationException) {
      // A newer save superseded this one (savePlaybackStateNow cancels it before writing the
      // final state). Not an error, and cancellation must propagate.
      throw error
    } catch (error: Exception) {
      Log.e(TAG, "Error saving playback state from service", error)
    }
  }

  /*
   * Capture every native value before the first database suspension. This prevents a delayed save
   * for item A from reading item B's libmpv properties and writing them under A's identifier.
   */
  private fun capturePlaybackStateSnapshot(
    identifier: String,
    oldState: PlaybackStateEntity?,
  ): PlaybackStateSnapshot? {
    if (identifier.isBlank()) return null
    val queueState = PlaybackSession.queue.value
    val stateItem = queueState.items.firstOrNull { it.stableId == identifier }
      ?: queueState.currentItem?.takeIf { it.stableId == identifier }
    val recentlyPlayedUri =
      queueState.currentItem
        ?.takeIf { it.stableId == identifier }
        ?.originalUri
        ?.takeIf { it.isNotBlank() }

    val mpvPosition = readMpvIntSecondsOrNull("time-pos")
    fun nullableDouble(property: String) = runCatching { PlaybackSession.getPropertyDouble(property) }.getOrNull()
    fun nullableTrack(property: String): Int? = runCatching {
      when (val value = PlaybackSession.getPropertyString(property)) {
        "no" -> -1
        else -> value?.toIntOrNull()
      }
    }.getOrNull()
    val speed = nullableDouble("speed")
    val zoom = nullableDouble("video-zoom")
    val sid = nullableTrack("sid")
    val secondarySid = nullableTrack("secondary-sid")
    val aid = nullableTrack("aid")
    val subDelay = nullableDouble("sub-delay")
    val subSpeed = nullableDouble("sub-speed")
    val audioDelay = nullableDouble("audio-delay")

    return PlaybackStateSnapshot(
      mediaIdentifier = identifier,
      mediaTitle = mediaTitle.ifBlank { identifier },
      recentlyPlayedUri = recentlyPlayedUri,
      currentPosition = mpvPosition ?: currentPositionSeconds.toInt(),
      duration = readMpvIntSeconds("duration", mediaDurationSeconds.toInt()),
      isPositionRestorePending =
        PlaybackSession.isPositionRestorePending(PlaybackSession.state.value.activeGeneration),
      positionIsKnown = mpvPosition != null,
      mpvSettingsAreKnown = listOf(sid, secondarySid, aid, subDelay, subSpeed, audioDelay).all { it != null },
      playbackSettingsAreKnown = speed != null && zoom != null,
      videoPresentationIsKnown = false,
      playbackSpeed = speed ?: oldState?.playbackSpeed ?: DEFAULT_PLAYBACK_STATE_SPEED,
      videoZoom = zoom?.toFloat() ?: oldState?.videoZoom ?: 0f,
      videoAspect = oldState?.videoAspect ?: "Fit",
      customAspectRatio = oldState?.customAspectRatio ?: -1f,
      sid = sid ?: oldState?.sid ?: -1,
      secondarySid = secondarySid ?: oldState?.secondarySid ?: -1,
      subDelayMs = subDelay?.let { (it * PLAYBACK_STATE_MILLISECONDS_TO_SECONDS).toInt() } ?: oldState?.subDelay ?: 0,
      subSpeed = subSpeed ?: oldState?.subSpeed ?: DEFAULT_PLAYBACK_STATE_SUB_SPEED,
      aid = aid ?: oldState?.aid ?: -1,
      audioDelayMs = audioDelay?.let { (it * PLAYBACK_STATE_MILLISECONDS_TO_SECONDS).toInt() } ?: oldState?.audioDelay ?: 0,
      externalSubtitles = oldState?.externalSubtitles.orEmpty(),
      externalSubtitlesAreKnown = false,
      isAudioPlayback = stateItem?.usesDedicatedAudioState() == true,
    )
  }

  private fun readMpvIntSecondsOrNull(property: String): Int? =
    runCatching {
      PlaybackSession.getPropertyDouble(property)?.toInt()
        ?: PlaybackSession.getPropertyInt(property)
    }.getOrNull()

  private fun readMpvIntSeconds(
    property: String,
    fallback: Int,
  ): Int =
    runCatching {
      PlaybackSession.getPropertyDouble(property)?.toInt()
        ?: PlaybackSession.getPropertyInt(property)
        ?: fallback
    }.getOrDefault(fallback)

  /**
   * Snapshots playback and unregisters callbacks while libmpv is still alive. This method is
   * idempotent because Activity teardown can prepare the service before stopService() later
   * delivers Service.onDestroy().
   */
  private fun releaseMpvAccessBeforeShutdown() {
    if (mpvAccessReleased) return
    mpvAccessReleased = true

    runCatching { savePlaybackStateNow() }
      .onFailure { error -> Log.e(TAG, "Error saving playback state before MPV shutdown", error) }
    runCatching { PlaybackSession.removeObserver(this) }
      .onFailure { error -> Log.e(TAG, "Error removing MPV observer", error) }
    runCatching { serviceScope.cancel() }
      .onFailure { error -> Log.e(TAG, "Error canceling playback service work", error) }
    if (::mediaSession.isInitialized) {
      runCatching {
        mediaSession.setCallback(null)
        mediaSession.isActive = false
      }.onFailure { error ->
        Log.e(TAG, "Error disabling MediaSession callbacks", error)
      }
    }
  }

  override fun onDestroy() {
    try {
      Log.d(TAG, "Service destroyed")

      stopPlaybackAfterFailedPromotionIfReady()
      releaseMpvAccessBeforeShutdown()
      foregroundReady = false
      abandonAudioOwnership()
      if (noisyReceiverRegistered) {
        runCatching { unregisterReceiver(noisyReceiver) }
        noisyReceiverRegistered = false
      }
      isServiceRunning = false

      try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
          stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
          @Suppress("DEPRECATION")
          stopForeground(true)
        }
      } catch (e: Exception) {
        Log.e(TAG, "Error stopping foreground", e)
      }

      try {
        val notificationManager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.cancel(NOTIFICATION_ID)
      } catch (e: Exception) {
        Log.e(TAG, "Error canceling notification", e)
      }

      try {
        mediaSession.isActive = false
        mediaSession.release()
      } catch (e: Exception) {
        Log.e(TAG, "Error releasing media session", e)
      }

      thumbnail?.let {
        if (!it.isRecycled) it.recycle()
      }
      thumbnail = null
      lastPaletteThumbnail?.let {
        if (!it.isRecycled) it.recycle()
      }
      lastPaletteThumbnail = null

      Log.d(TAG, "Service cleanup completed")
    } catch (e: Exception) {
      Log.e(TAG, "Error in onDestroy", e)
    } finally {
      isServiceRunning = false
      if (activeInstance === this) activeInstance = null
      stopDetachedPlaybackIfNeeded()
      handingBackToActivity = false
      publishForegroundActive()
      super.onDestroy()
    }
  }

  override fun onTaskRemoved(rootIntent: Intent?) {
    Log.d(TAG, "Task removed - keeping foreground background playback active")
    savePlaybackStateSynchronously()
    super.onTaskRemoved(rootIntent)
  }
}
