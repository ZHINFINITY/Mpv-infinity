/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.browser.videolist

import android.app.Application
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.infinity.mpvz.database.entities.PlaybackStateEntity
import app.infinity.mpvz.domain.media.model.Video
import app.infinity.mpvz.domain.playbackstate.repository.PlaybackStateRepository
import app.infinity.mpvz.domain.recentlyplayed.repository.RecentlyPlayedRepository
import app.infinity.mpvz.repository.MediaFileRepository
import app.infinity.mpvz.ui.browser.base.BaseBrowserViewModel
import app.infinity.mpvz.ui.browser.folderlist.FolderWatchedOverrides
import app.infinity.mpvz.ui.player.PlaybackIdentity
import app.infinity.mpvz.ui.player.PlaybackStateSaveCoordinator
import app.infinity.mpvz.ui.player.isPlaybackStateWatched
import app.infinity.mpvz.utils.history.RecentlyPlayedOps
import app.infinity.mpvz.utils.media.MediaLibraryEvents
import app.infinity.mpvz.utils.media.MediaScanUtils
import app.infinity.mpvz.utils.media.MetadataRetrieval
import app.infinity.mpvz.utils.media.PlaybackStateEvents
import app.infinity.mpvz.utils.storage.FileTypeUtils
import app.infinity.mpvz.utils.storage.FolderViewScanner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.io.File
import java.util.concurrent.atomic.AtomicLong

@Immutable
data class VideoWithPlaybackInfo(
  val video: Video,
  val timeRemaining: Long? = null, // in seconds
  val progressPercentage: Float? = null, // 0.0 to 1.0
  val isOldAndUnplayed: Boolean = false, // true while the NEW badge is eligible
  val isWatched: Boolean = false, // true once the configured watched threshold is reached
)
internal fun shouldShowNewBadge(
  isWatched: Boolean,
  isWithinNewLabelWindow: Boolean,
): Boolean = !isWatched && isWithinNewLabelWindow

internal fun videoProgressPercentage(
  playbackState: PlaybackStateEntity?,
  durationSeconds: Long,
  isWatched: Boolean,
): Float? {
  if (playbackState == null || durationSeconds <= 0L || isWatched) return null
  val progress =
    playbackState.lastPosition.coerceAtLeast(0).toFloat() / durationSeconds.toFloat()
  return progress.coerceIn(0f, 1f).takeIf { it in 0.01f..0.99f }
}

internal fun mostRecentUnwatchedFilePath(
  recentlyPlayedFilePaths: List<String>,
  folderPath: String,
  watchedFilePaths: Set<String>,
): String? {
  val normalizedFolderPath = File(folderPath).absolutePath
  val normalizedWatchedPaths = watchedFilePaths.mapTo(mutableSetOf()) { File(it).absolutePath }
  return recentlyPlayedFilePaths.firstOrNull { path ->
    val file = File(path)
    file.absoluteFile.parent == normalizedFolderPath && file.absolutePath !in normalizedWatchedPaths
  }
}

internal fun videoPlaybackIdentifiers(video: Video): Set<String> =
  linkedSetOf<String>().apply {
    addAll(PlaybackIdentity.localPathAliases(video.path))
    add(PlaybackIdentity.forUri(video.uri.toString()))
    add(video.path)
    add(video.displayName)
  }

/** A manual "Mark as" choice. [NotNew] means played, but not NEW and not finished. */
internal enum class ExplicitVideoMark {
  New,
  Watched,
  NotNew,

  /** Marked "None": history and progress are reset and the video shows no badge of its own. */
  Forgotten,
}

internal fun explicitVideoMark(context: Context, videoPath: String): ExplicitVideoMark? {
  val prefix = "$videoPath\u001f"
  val stored =
    context.getSharedPreferences("video_watched_overrides", Context.MODE_PRIVATE)
      .getStringSet("values", emptySet())
      .orEmpty()
  return when {
    "${prefix}0" in stored -> ExplicitVideoMark.New
    "${prefix}1" in stored -> ExplicitVideoMark.Watched
    "${prefix}2" in stored -> ExplicitVideoMark.NotNew
    "${prefix}3" in stored -> ExplicitVideoMark.Forgotten
    else -> null
  }
}

internal fun explicitVideoWatchedOverride(context: Context, videoPath: String): Boolean? =
  when (explicitVideoMark(context, videoPath)) {
    ExplicitVideoMark.New -> false
    ExplicitVideoMark.Watched -> true
    ExplicitVideoMark.NotNew, ExplicitVideoMark.Forgotten, null -> null
  }

private val explicitVideoWatchedOverridesLock = Any()

internal fun setExplicitVideoMark(context: Context, videoPath: String, mark: ExplicitVideoMark?) {
  val prefix = "$videoPath\u001f"
  val preferences = context.getSharedPreferences("video_watched_overrides", Context.MODE_PRIVATE)
  synchronized(explicitVideoWatchedOverridesLock) {
    val values = preferences.getStringSet("values", emptySet())?.toMutableSet() ?: mutableSetOf()
    values.removeIf { it.startsWith(prefix) }
    val encoded =
      when (mark) {
        ExplicitVideoMark.New -> "0"
        ExplicitVideoMark.Watched -> "1"
        ExplicitVideoMark.NotNew -> "2"
        ExplicitVideoMark.Forgotten -> "3"
        null -> null
      }
    if (encoded != null) values += "$prefix$encoded"
    preferences.edit().putStringSet("values", values).apply()
  }
}

internal fun setExplicitVideoWatchedOverride(context: Context, videoPath: String, watched: Boolean?) {
  setExplicitVideoMark(
    context,
    videoPath,
    when (watched) {
      true -> ExplicitVideoMark.Watched
      false -> ExplicitVideoMark.New
      null -> null
    },
  )
}

/** Clears every manual mark, so playback progress and file age decide the badge again. */
internal fun clearExplicitVideoMark(context: Context, videoPath: String) {
  setExplicitVideoMark(context, videoPath, null)
}

internal fun buildVideoWithPlaybackInfo(
  video: Video,
  playbackState: PlaybackStateEntity?,
  currentTimeMillis: Long,
  newLabelDays: Int,
  watchedThreshold: Int,
  folderMarkedUnwatched: Boolean = false,
  folderMarkedWatched: Boolean = false,
  explicitlyMarkedUnwatched: Boolean = false,
  explicitlyMarkedWatched: Boolean = false,
  explicitlyMarkedNotNew: Boolean = false,
  forgotten: Boolean = false,
): VideoWithPlaybackInfo {
  val durationSeconds = video.duration / 1000L
  val newLabelWindowMillis = newLabelDays.toLong() * 24L * 60L * 60L * 1000L
  val videoAgeMillis = currentTimeMillis - video.dateModified * 1000L
  // Precedence: the video's own mark, then the folder's mark, then the playback row and the
  // watched threshold. "None" clears the video and outranks the folder: a video marked None
  // after the folder mark shows neither badge, so the folder action can be undone per video.
  // Marking a folder watched or unwatched clears the None overrides under it, so the folder then
  // applies to every video in it. A manual NEW/folder NEW lasts only until playback reaches the
  // watched threshold: watching a video clears its NEW tag on its own.
  val rowWatched = isPlaybackStateWatched(playbackState, durationSeconds, watchedThreshold)
  val isWatched =
    when {
      explicitlyMarkedWatched -> true
      forgotten -> false
      explicitlyMarkedNotNew -> false
      explicitlyMarkedUnwatched -> rowWatched
      folderMarkedWatched -> true
      else -> rowWatched
    }
  val isWithinNewLabelWindow =
    when {
      explicitlyMarkedWatched -> false
      explicitlyMarkedNotNew -> false
      forgotten -> false
      explicitlyMarkedUnwatched -> !rowWatched
      folderMarkedWatched -> false
      folderMarkedUnwatched -> !rowWatched
      newLabelDays == 0 -> true
      else -> videoAgeMillis <= newLabelWindowMillis
    }

  return VideoWithPlaybackInfo(
    video = video,
    timeRemaining = playbackState?.timeRemaining?.toLong(),
    progressPercentage = videoProgressPercentage(playbackState, durationSeconds, isWatched),
    isOldAndUnplayed = shouldShowNewBadge(isWatched, isWithinNewLabelWindow),
    isWatched = isWatched,
  )
}

class VideoListViewModel(
  application: Application,
  private val bucketId: String,
  private val includeAudio: Boolean = false,
) : BaseBrowserViewModel(application),
  KoinComponent {
  private val playbackStateRepository: PlaybackStateRepository by inject()
  private val recentlyPlayedRepository: RecentlyPlayedRepository by inject()
  private val appearancePreferences: app.infinity.mpvz.preferences.AppearancePreferences by inject()
  private val browserPreferences: app.infinity.mpvz.preferences.BrowserPreferences by inject()

  private val folderWatchedOverrides: Boolean?
    get() = FolderWatchedOverrides.resolve(FolderWatchedOverrides.load(getApplication()), bucketId)

  private val folderMarkedUnwatched: Boolean
    get() = folderWatchedOverrides == false

  private val folderMarkedWatched: Boolean
    get() = folderWatchedOverrides == true

  private fun explicitlyMarkedUnwatched(video: Video): Boolean =
    explicitVideoWatchedOverride(getApplication(), video.path) == false

  private fun explicitlyMarkedWatched(video: Video): Boolean =
    explicitVideoWatchedOverride(getApplication(), video.path) == true

  private fun explicitlyMarkedNotNew(video: Video): Boolean =
    explicitVideoMark(getApplication(), video.path) == ExplicitVideoMark.NotNew
  // Using MediaFileRepository singleton directly

  private val _videos = MutableStateFlow<List<Video>>(emptyList())
  val videos: StateFlow<List<Video>> = _videos.asStateFlow()

  private val _videosWithPlaybackInfo = MutableStateFlow<List<VideoWithPlaybackInfo>>(emptyList())
  val videosWithPlaybackInfo: StateFlow<List<VideoWithPlaybackInfo>> = _videosWithPlaybackInfo.asStateFlow()

  private val _isLoading = MutableStateFlow(true)
  val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

  // Track if items were deleted/moved leaving folder empty
  private val _videosWereDeletedOrMoved = MutableStateFlow(false)
  val videosWereDeletedOrMoved: StateFlow<Boolean> = _videosWereDeletedOrMoved.asStateFlow()

  val lastPlayedInFolderPath: StateFlow<String?> =
    combine(
      RecentlyPlayedOps.observeRecentlyPlayed(limit = 100),
      _videosWithPlaybackInfo,
    ) { recentlyPlayedList, videosWithInfo ->
        val folderPath =
          _videos.value
            .firstOrNull()
            ?.path
            ?.let { File(it).parent }
        if (folderPath != null) {
          val watchedFilePaths =
            videosWithInfo
              .asSequence()
              .filter { it.isWatched }
              .map { File(it.video.path).absolutePath }
              .toSet()
          mostRecentUnwatchedFilePath(
            recentlyPlayedFilePaths = recentlyPlayedList.map { it.filePath },
            folderPath = folderPath,
            watchedFilePaths = watchedFilePaths,
          )
        } else {
          null
        }
      }.distinctUntilChanged()
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

  // Track previous video count to detect if folder became empty
  private var previousVideoCount = 0
  private var playbackIndexByIdentifier: Map<String, Int> = emptyMap()

  private data class VideoPublicationWaiter(
    val minimumGeneration: Long,
    val deferred: CompletableDeferred<Boolean>,
  )

  private val tag = "VideoListViewModel"
  private var refreshJob: Job? = null
  private var refreshGeneration = 0L
  private var loadJob: Job? = null
  private val loadGeneration = AtomicLong(0L)
  // Serializes refresh/load setup, generation validation and snapshot publication so a
  // superseded refresh/load cannot install over a newer one or write after newer rows are visible.
  private val publishLock = Any()
  // A manual refresh can settle its waiters only after its MediaStore scan returns; pre-scan
  // loads from library events may update rows but must leave waiters for the post-scan reload.
  private var refreshScanPending = false
  // Whether the newest manual refresh scan completed before its post-scan snapshot publishes.
  private var refreshScanConfirmed = false
  // Keeps forced filesystem verification for the post-scan refresh load across replacement loads
  // even when no screen is awaiting it.
  private var refreshVerificationPending = false
  // Completed by the first qualifying video snapshot published at or after each waiter's minimum
  // generation, including by a replacement load that superseded an awaiting refresh.
  private val videoPublicationWaiters = mutableListOf<VideoPublicationWaiter>()

  init {
    loadVideos()

    // Listen for global media library changes and refresh this list when they occur
    viewModelScope.launch(Dispatchers.IO) {
      MediaLibraryEvents.changes.collectLatest {
        // Scan-completion events must only reload. Starting another empty-bucket rescan here turns
        // a slow scan into a self-sustaining loop because its late callback emits another event.
        loadVideos(rescanIfEmpty = false)
      }
    }

    // Playback persistence emits this event whenever a position/watched state is saved. Re-read
    // the affected playback metadata so NEW/progress/watched UI updates without a hard refresh.
    viewModelScope.launch(Dispatchers.IO) {
      PlaybackStateEvents.changes.collectLatest { mediaIdentifier ->
        if (_videos.value.isNotEmpty()) {
          updatePlaybackInfo(mediaIdentifier)
        }
      }
    }

    viewModelScope.launch(Dispatchers.IO) {
      combine(
        browserPreferences.watchedThreshold.changes(),
        appearancePreferences.showUnplayedOldVideoLabel.changes(),
        appearancePreferences.unplayedOldVideoDays.changes(),
      ) { _, _, _ -> Unit }
        .drop(1)
        .collectLatest {
          val (generation, videos) = snapshotVideosForPlaybackInfo()
          if (videos.isNotEmpty()) loadPlaybackInfo(videos, generation)
        }
    }
  }

  /**
   * Light refresh for lifecycle resume: re-queries MediaStore without clearing caches or
   * forcing a filesystem rescan, so returning to a folder (from the player, app switcher,
   * or a fresh open) keeps the existing list and thumbnails visible instead of flashing
   * empty and re-deriving everything.
   */
  fun softRefresh() {
    if (_videos.value.isEmpty()) {
      // Nothing to keep on screen; a cold load is the right amount of work.
      loadVideos()
      return
    }
    loadVideos(forceFileSystemCheck = false)
  }

  override fun refresh() {
    startRefresh()
  }

  /**
   * Pull-to-refresh variant that suspends until the media scan finishes and a fresh video
   * snapshot is published, so the indicator does not disappear while stale rows are still on
   * screen. If a later refresh or load supersedes this one, the waiter carries forward to the
   * qualifying successor publication instead of ending early when the scan job is cancelled.
   * Returns whether the scan completed before publishing; false on timeout/error or when no
   * snapshot could be published. Cancellation is propagated.
   */
  suspend fun refreshAwait(): Boolean {
    val published = CompletableDeferred<Boolean>()
    startRefresh(publicationWaiter = published)
    return try {
      published.await()
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w(tag, "Video refresh did not publish a fresh snapshot", e)
      false
    } finally {
      abandonVideoPublicationWaiter(published)
    }
  }

  private fun abandonVideoPublicationWaiter(deferred: CompletableDeferred<Boolean>) {
    synchronized(publishLock) {
      videoPublicationWaiters.removeAll { it.deferred === deferred }
    }
  }

  private fun completeVideoPublicationWaiters(
    generation: Long,
    snapshotVerified: Boolean,
  ) {
    var scanConfirmed = false
    val completed =
      synchronized(publishLock) {
        if (refreshScanPending) return
        if (generation != loadGeneration.get()) return
        refreshVerificationPending = false
        val ready = videoPublicationWaiters.filter { it.minimumGeneration <= generation }
        if (ready.isEmpty()) return
        videoPublicationWaiters.removeAll(ready)
        scanConfirmed = refreshScanConfirmed && snapshotVerified
        ready
      }
    completed.forEach { it.deferred.complete(scanConfirmed) }
  }

  private fun failVideoPublicationWaiters(
    generation: Long,
    error: Throwable,
  ) {
    val failed =
      synchronized(publishLock) {
        if (refreshScanPending) return
        if (generation != loadGeneration.get()) return
        refreshVerificationPending = false
        val eligible = videoPublicationWaiters.filter { it.minimumGeneration <= generation }
        if (eligible.isEmpty()) return
        videoPublicationWaiters.removeAll(eligible)
        eligible
      }
    failed.forEach { it.deferred.completeExceptionally(error) }
  }

  private fun startRefresh(publicationWaiter: CompletableDeferred<Boolean>? = null): Job {
    Log.d(tag, "Hard refreshing video list for bucket: $bucketId")

    return synchronized(publishLock) {
      refreshJob?.cancel()
      loadGeneration.incrementAndGet()
      loadJob?.cancel()
      val generation = ++refreshGeneration
      refreshScanPending = true
      refreshScanConfirmed = false
      refreshVerificationPending = false
      if (publicationWaiter != null) {
        videoPublicationWaiters.add(
          VideoPublicationWaiter(loadGeneration.get() + 1, publicationWaiter),
        )
      }
      _isLoading.value = true

      val job =
        viewModelScope.launch(Dispatchers.IO) {
          try {
            // Clear cache to force fresh data from filesystem
            MediaFileRepository.clearCache()
            FolderViewScanner.clearCache()

            // Wait for MediaStore to index changes before loading; querying first published the
            // pre-scan snapshot and left deleted or added files stale until another event.
            val scanConfirmed = scanBucketMediaAndAwait()

            if (!isActive) return@launch
            loadVideosForRefresh(generation, publicationWaiter, scanConfirmed)
          } catch (e: CancellationException) {
            synchronized(publishLock) {
              if (generation == refreshGeneration) {
                refreshScanPending = false
                _isLoading.value = false
              }
            }
            throw e
          } catch (e: Exception) {
            Log.e(tag, "Error refreshing video list for bucket: $bucketId", e)
            val pending =
              synchronized(publishLock) {
                if (generation == refreshGeneration) {
                  refreshScanPending = false
                  _isLoading.value = false
                  val waiters = videoPublicationWaiters.toList()
                  videoPublicationWaiters.clear()
                  waiters
                } else {
                  null
                }
              }
            pending?.forEach { it.deferred.completeExceptionally(e) }
          }
        }
      refreshJob = job
      job
    }
  }

  private fun loadVideosForRefresh(
    refreshGeneration: Long,
    publicationWaiter: CompletableDeferred<Boolean>?,
    scanConfirmed: Boolean,
  ): Job? {
    synchronized(publishLock) {
      if (refreshGeneration != this.refreshGeneration) return null
      refreshScanPending = false
      refreshScanConfirmed = scanConfirmed
      refreshVerificationPending = true
      if (publicationWaiter?.isCompleted == true) {
        refreshVerificationPending = false
        return null
      }
      return loadVideosLocked(forceFileSystemCheck = true, rescanIfEmpty = false)
    }
  }

  private fun loadVideos(
    forceFileSystemCheck: Boolean = false,
    rescanIfEmpty: Boolean = true,
  ): Job =
    synchronized(publishLock) {
      loadVideosLocked(forceFileSystemCheck = forceFileSystemCheck, rescanIfEmpty = rescanIfEmpty)
    }

  /**
   * Must be called while holding [publishLock], which also serializes load generation allocation,
   * replacement of [loadJob], and inherited forced verification.
   */
  private fun loadVideosLocked(
    forceFileSystemCheck: Boolean,
    rescanIfEmpty: Boolean,
  ): Job {
    loadJob?.cancel()
    val generation = loadGeneration.incrementAndGet()
    // Preserve forced verification for the refresh itself, carried waiters, and event-driven
    // reloads that can follow a snapshot containing filesystem-only files, until a qualifying
    // snapshot publishes or the load fails.
    val effectiveForceFileSystemCheck =
      forceFileSystemCheck || refreshVerificationPending || videoPublicationWaiters.isNotEmpty() || !rescanIfEmpty
    val job =
      viewModelScope.launch(Dispatchers.IO) {
        try {
          // First attempt to load videos (basic info from MediaStore)
          val initialResult =
            MediaFileRepository.getVideosInFolderScanResult(
              getApplication(),
              bucketId,
              forceFileSystemCheck = effectiveForceFileSystemCheck,
              includeAudioOverride = if (includeAudio) true else null,
            )
          val initialScan = initialResult.getOrNull()
          var scanResult = initialScan
          var videoList = initialScan?.videos.orEmpty()
          var scanFresh = initialScan?.verifiedFresh ?: false
          var scanFilesystemConfirmedEmpty =
            initialScan?.isFilesystemConfirmedEmpty(includeAudio) ?: false
          if (includeAudio) {
            videoList = videoList.filter { it.isAudio }
          }

          // Enrich with metadata only if chips are enabled
          if (MetadataRetrieval.isVideoMetadataNeeded(browserPreferences)) {
            Log.d(tag, "Metadata chips enabled, enriching ${videoList.size} videos")
            videoList =
              MetadataRetrieval.enrichVideosIfNeeded(
                context = getApplication(),
                videos = videoList,
                browserPreferences = browserPreferences,
                metadataCache = metadataCache,
              )
          } else {
            Log.d(tag, "Metadata chips disabled, skipping metadata extraction")
          }

          // A failed listing is unusable regardless of caller, so retry its read once. An empty
          // listing whose required filesystem verification failed also gets one reread, but no
          // extra scan. Event-driven reloads never rescan because its late callback emits the
          // event that starts the reload again.
          val libraryEventReload = !rescanIfEmpty && !forceFileSystemCheck
          val retryUnverifiedEmpty = initialScan != null && videoList.isEmpty() && !scanFresh
          if (initialScan == null || retryUnverifiedEmpty || (videoList.isEmpty() && rescanIfEmpty)) {
            val shouldScanBeforeRetry =
              !libraryEventReload && (initialScan == null || rescanIfEmpty)
            if (shouldScanBeforeRetry) {
              Log.d(tag, "No usable videos found for bucket $bucketId - attempting media rescan")
              scanBucketMediaAndAwait(timeoutMs = EMPTY_RETRY_SCAN_TIMEOUT_MS)
            } else {
              Log.d(tag, "No verified videos found for bucket $bucketId - retrying video listing")
            }
            val retryScan =
              MediaFileRepository.getVideosInFolderScanResult(
                getApplication(),
                bucketId,
                forceFileSystemCheck = true,
                includeAudioOverride = if (includeAudio) true else null,
              ).getOrThrow()
            var retryVideoList = retryScan.videos
            scanResult = retryScan
            scanFresh = retryScan.verifiedFresh
            scanFilesystemConfirmedEmpty = retryScan.isFilesystemConfirmedEmpty(includeAudio)
            if (includeAudio) {
              retryVideoList = retryVideoList.filter { it.isAudio }
            }

            // Enrich retry list if needed
            if (MetadataRetrieval.isVideoMetadataNeeded(browserPreferences)) {
              retryVideoList =
                MetadataRetrieval.enrichVideosIfNeeded(
                  context = getApplication(),
                  videos = retryVideoList,
                  browserPreferences = browserPreferences,
                  metadataCache = metadataCache,
                )
            }
            videoList = retryVideoList
          }

          val publishedVideos =
            synchronized(publishLock) {
              if (generation != loadGeneration.get()) return@launch

              // A failed verification can return an empty list for a readable folder. Keep the
              // visible rows and deleted-or-moved state until an empty snapshot is locally
              // confirmed or verified, but drop rows for files absent from a successful listing.
              val visibleVideos = _videos.value
              val retainUnverifiedEmpty =
                videoList.isEmpty() &&
                  !scanFresh &&
                  !scanFilesystemConfirmedEmpty &&
                  visibleVideos.isNotEmpty()
              val retainedVideos =
                if (retainUnverifiedEmpty) {
                  scanResult?.retainVideosPresentInListing(visibleVideos) ?: visibleVideos
                } else {
                  videoList
                }
              val droppedConfirmedRows =
                retainUnverifiedEmpty && retainedVideos.size < visibleVideos.size
              if (!retainUnverifiedEmpty || droppedConfirmedRows) {
                // Check if folder became empty after having videos
                if (previousVideoCount > 0 && retainedVideos.isEmpty()) {
                  _videosWereDeletedOrMoved.value = true
                  Log.d(tag, "Folder became empty (had $previousVideoCount videos before)")
                } else if (retainedVideos.isNotEmpty()) {
                  // Reset flag if folder now has videos
                  _videosWereDeletedOrMoved.value = false
                }
                previousVideoCount = retainedVideos.size
                _videos.value = retainedVideos
              } else {
                Log.w(
                  tag,
                  "Retaining ${_videos.value.size} videos after unverified empty snapshot for: " +
                    bucketId,
                )
              }
              refreshVerificationPending = false
              _videos.value
            }
          if (!scanFresh) {
            Log.w(tag, "Published video snapshot without verified filesystem freshness for: $bucketId")
          }
          loadPlaybackInfo(publishedVideos, generation)
          completeVideoPublicationWaiters(generation, scanFresh)
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          synchronized(publishLock) {
            if (generation == loadGeneration.get()) {
              Log.e(tag, "Error loading videos for bucket $bucketId", e)
            }
          }
          failVideoPublicationWaiters(generation, e)
        } finally {
          synchronized(publishLock) {
            if (generation == loadGeneration.get() && !refreshScanPending) {
              _isLoading.value = false
            }
          }
        }
      }
    loadJob = job
    return job
  }

  override fun onCleared() {
    val pending =
      synchronized(publishLock) {
        val waiters = videoPublicationWaiters.toList()
        videoPublicationWaiters.clear()
        waiters
      }
    pending.forEach { it.deferred.cancel() }
    super.onCleared()
  }

  /**
   * Set flag indicating videos were deleted or moved
   */
  fun setVideosWereDeletedOrMoved() {
    _videosWereDeletedOrMoved.value = true
  }

  /**
   * PlayerActivity persists new playback rows with PlaybackIdentity.forUri(...). Older app
   * versions used the display filename. Read the v2 key first and retain legacy fallbacks so
   * existing histories continue to work without a destructive database migration.
   */
  private suspend fun findPlaybackState(video: Video): PlaybackStateEntity? {
    for (identifier in videoPlaybackIdentifiers(video)) {
      playbackStateRepository.getVideoDataByTitle(identifier)?.let { return it }
    }
    return null
  }

  private fun canonicalPlaybackIdentifier(video: Video): String = PlaybackIdentity.forLocalPath(video.path)

  private fun snapshotVideosForPlaybackInfo(): Pair<Long, List<Video>> =
    synchronized(publishLock) { loadGeneration.get() to _videos.value }

  private suspend fun loadPlaybackInfo(
    videos: List<Video>,
    expectedGeneration: Long,
  ) {
    val playbackByIdentifier = playbackStateRepository.getAllPlaybackStates().associateBy { it.mediaTitle }
    val watchedThreshold = browserPreferences.watchedThreshold.get()
    val newLabelDays = appearancePreferences.unplayedOldVideoDays.get()
    val now = System.currentTimeMillis()
    val playbackIndex =
      buildMap(videos.size * 4) {
        videos.forEachIndexed { index, video ->
          videoPlaybackIdentifiers(video).forEach { identifier -> put(identifier, index) }
        }
      }
    val videosWithInfo =
      videos.map { video ->
        val manualMark = explicitVideoMark(getApplication(), video.path)
        buildVideoWithPlaybackInfo(
          video = video,
          playbackState = videoPlaybackIdentifiers(video).firstNotNullOfOrNull(playbackByIdentifier::get),
          currentTimeMillis = now,
          newLabelDays = newLabelDays,
          watchedThreshold = watchedThreshold,
          folderMarkedUnwatched = folderMarkedUnwatched,
          folderMarkedWatched = folderMarkedWatched,
          explicitlyMarkedUnwatched = manualMark == ExplicitVideoMark.New,
          explicitlyMarkedWatched = manualMark == ExplicitVideoMark.Watched,
          explicitlyMarkedNotNew = manualMark == ExplicitVideoMark.NotNew,
          forgotten = manualMark == ExplicitVideoMark.Forgotten,
        )
      }
    synchronized(publishLock) {
      if (expectedGeneration != loadGeneration.get()) return
      if (_videos.value !== videos) return
      playbackIndexByIdentifier = playbackIndex
      _videosWithPlaybackInfo.value = videosWithInfo
    }
  }

  private suspend fun updatePlaybackInfo(mediaIdentifier: String) {
    if (mediaIdentifier.isBlank()) {
      val (generation, videos) = snapshotVideosForPlaybackInfo()
      loadPlaybackInfo(videos, generation)
      return
    }

    val (generation, videos, index) =
      synchronized(publishLock) {
        val currentVideos = _videos.value
        val currentIndex =
          playbackIndexByIdentifier[mediaIdentifier]
            ?: currentVideos.indexOfFirst { video ->
              videoPlaybackIdentifiers(video).any { it == mediaIdentifier }
            }
        Triple(loadGeneration.get(), currentVideos, currentIndex)
      }
    if (index < 0) return
    val video = videos.getOrNull(index) ?: return
    val currentItems =
      synchronized(publishLock) {
        if (generation != loadGeneration.get() || _videos.value !== videos) return
        _videosWithPlaybackInfo.value
      }
    if (currentItems.size != videos.size || currentItems.getOrNull(index)?.video?.path != video.path) {
      loadPlaybackInfo(videos, generation)
      return
    }

    val manualMark = explicitVideoMark(getApplication(), video.path)
    val updatedItem =
      buildVideoWithPlaybackInfo(
        video = video,
        playbackState = findPlaybackState(video),
        currentTimeMillis = System.currentTimeMillis(),
        newLabelDays = appearancePreferences.unplayedOldVideoDays.get(),
        watchedThreshold = browserPreferences.watchedThreshold.get(),
        folderMarkedUnwatched = folderMarkedUnwatched,
        folderMarkedWatched = folderMarkedWatched,
        explicitlyMarkedUnwatched = manualMark == ExplicitVideoMark.New,
        explicitlyMarkedWatched = manualMark == ExplicitVideoMark.Watched,
        explicitlyMarkedNotNew = manualMark == ExplicitVideoMark.NotNew,
        forgotten = manualMark == ExplicitVideoMark.Forgotten,
      )
    synchronized(publishLock) {
      if (generation != loadGeneration.get() || _videos.value !== videos) return
      val items = _videosWithPlaybackInfo.value
      val currentIndex = items.indexOfFirst { it.video.path == video.path }
      if (currentIndex < 0 || items[currentIndex] == updatedItem) return
      _videosWithPlaybackInfo.value =
        items.toMutableList().apply {
          this[currentIndex] = updatedItem
        }
    }
  }

  fun setWatched(
    video: Video,
    watched: Boolean,
  ) {
    setExplicitVideoWatchedOverride(getApplication(), video.path, watched)
    _videosWithPlaybackInfo.update { videos ->
      videos.map { item ->
        if (item.video.path == video.path) {
          item.copy(
            timeRemaining = if (watched) 0L else (video.duration / 1000L).coerceAtLeast(0L),
            progressPercentage = null,
            // Explicitly marking an item unwatched is a user action and restores NEW even when
            // the file is older than the automatic age window.
            isOldAndUnplayed = !watched,
            isWatched = watched,
          )
        } else {
          item
        }
      }
    }

    viewModelScope.launch(Dispatchers.IO) {
      val durationSeconds = (video.duration / 1000L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
      val canonicalIdentifier = canonicalPlaybackIdentifier(video)
      runCatching {
        val existing = findPlaybackState(video)
        playbackStateRepository.upsert(
          (existing ?: emptyPlaybackState(video, durationSeconds)).copy(
            mediaTitle = canonicalIdentifier,
            lastPosition = 0,
            timeRemaining = if (watched) 0 else durationSeconds,
            hasBeenWatched = watched,
          ),
        )
        PlaybackStateEvents.notifyChanged(canonicalIdentifier)
        // The swipe's own mark must stay: the manual choice outranks the watched threshold until
        // the user picks another option.
        setExplicitVideoWatchedOverride(getApplication(), video.path, watched)
        // Folder badges aggregate child playback state. Invalidate that aggregate immediately
        // so a child swipe updates the parent folder without requiring navigation or a second swipe.
        MediaLibraryEvents.notifyChanged()
      }.onFailure { error ->
        Log.e(tag, "Failed to update watched state for ${video.displayName}", error)
        val (generation, videos) = snapshotVideosForPlaybackInfo()
        loadPlaybackInfo(videos, generation)
      }
    }
  }

  /** Applies the local VideoListScreen-only Mark as action. */
  fun markAs(video: Video, markAs: VideoMarkAs) {
    val canonicalIdentifier = canonicalPlaybackIdentifier(video)
    val durationSeconds = (video.duration / 1000L).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
    // Paint the new state at once; the database write below only confirms it.
    applyOptimisticMark(video, markAs, durationSeconds)
    // Sequence at the user action, so an already-captured older player snapshot cannot undo it.
    val sequence = PlaybackStateSaveCoordinator.nextSequence()
    viewModelScope.launch(Dispatchers.IO) {
      runCatching {
        val committed = PlaybackStateSaveCoordinator.persistIfNewest(canonicalIdentifier, sequence) {
          val current = findPlaybackState(video) ?: emptyPlaybackState(video, durationSeconds)
          playbackStateRepository.upsert(
            playbackStateForMarkAs(current, markAs, durationSeconds).copy(mediaTitle = canonicalIdentifier),
          )
          setExplicitVideoMark(
            getApplication(),
            video.path,
            when (markAs) {
              VideoMarkAs.New -> ExplicitVideoMark.New
              VideoMarkAs.Finished -> ExplicitVideoMark.Watched
              VideoMarkAs.LastPlayed -> ExplicitVideoMark.NotNew
              VideoMarkAs.None -> ExplicitVideoMark.Forgotten
            },
          )
        }

        if (committed) {
          when (markAs) {
            VideoMarkAs.New -> recentlyPlayedRepository.deleteByFilePath(video.path)
            VideoMarkAs.LastPlayed -> {
              recentlyPlayedRepository.deleteByFilePath(video.path)
              RecentlyPlayedOps.addRecentlyPlayed(
                context = getApplication(), filePath = video.path, fileName = video.displayName,
                videoTitle = video.title, duration = video.duration, fileSize = video.size,
                width = video.width, height = video.height, launchSource = "video_list",
              )
            }
            VideoMarkAs.None -> {
              // Forget the video: drop its history entry and leave nothing behind to re-add it.
              recentlyPlayedRepository.deleteByFilePath(video.path)
            }
            VideoMarkAs.Finished -> {
              // Manual finish is retained in history but excluded from the active highlight query.
              recentlyPlayedRepository.deleteByFilePath(video.path)
              RecentlyPlayedOps.addRecentlyPlayed(
                context = getApplication(), filePath = video.path, fileName = video.displayName,
                videoTitle = video.title, duration = video.duration, fileSize = video.size,
                width = video.width, height = video.height, launchSource = "manual_finished",
              )
            }
          }

          PlaybackStateEvents.notifyChanged(canonicalIdentifier)
        }
        MediaLibraryEvents.notifyChanged()
        updatePlaybackInfo(canonicalIdentifier)
      }.onFailure { error ->
        Log.e(tag, "Failed to mark ${video.displayName} as $markAs", error)
        val (generation, videos) = snapshotVideosForPlaybackInfo()
        loadPlaybackInfo(videos, generation)
      }
    }
  }

  private fun applyOptimisticMark(video: Video, markAs: VideoMarkAs, durationSeconds: Int) {
    val items = _videosWithPlaybackInfo.value
    val index = items.indexOfFirst { it.video.path == video.path }
    if (index < 0) return
    val current = items[index]
    val updated =
      when (markAs) {
        VideoMarkAs.New ->
          current.copy(
            timeRemaining = durationSeconds.toLong(),
            progressPercentage = null,
            isOldAndUnplayed = true,
            isWatched = false,
          )
        VideoMarkAs.Finished ->
          current.copy(
            timeRemaining = 0L,
            progressPercentage = null,
            isOldAndUnplayed = false,
            isWatched = true,
          )
        VideoMarkAs.LastPlayed -> current.copy(isOldAndUnplayed = false, isWatched = false)
        VideoMarkAs.None ->
          current.copy(
            timeRemaining = durationSeconds.toLong(),
            progressPercentage = null,
            isOldAndUnplayed = false,
            isWatched = false,
          )
      }
    if (updated == current) return
    _videosWithPlaybackInfo.value = items.toMutableList().apply { this[index] = updated }
  }

  private fun emptyPlaybackState(
    video: Video,
    durationSeconds: Int,
  ): PlaybackStateEntity =
    PlaybackStateEntity(
      mediaTitle = canonicalPlaybackIdentifier(video),
      lastPosition = 0,
      playbackSpeed = 1.0,
      sid = -1,
      secondarySid = -1,
      subDelay = 0,
      subSpeed = 1.0,
      aid = -1,
      audioDelay = 0,
      timeRemaining = durationSeconds,
      hasBeenWatched = false,
    )

  /**
   * Ask MediaStore to rescan this bucket's directory and wait for the scanner callback. On API 29
   * and newer, scanning the directory lets deleted files drop out and lets files copied by other
   * apps appear before the refresh reloads the list. Pre-Q MediaScanner treats a directory as a
   * single file and does not index its children, so legacy versions submit the existing video
   * paths instead, matching the previous per-file scan behavior.
   */
  private suspend fun scanBucketMediaAndAwait(
    timeoutMs: Long = MediaScanUtils.DEFAULT_TIMEOUT_MS,
  ): Boolean {
    val folder = File(bucketId)
    val targetPath =
      if (folder.exists() && folder.isDirectory) {
        folder.absolutePath
      } else {
        android.os.Environment.getExternalStorageDirectory().absolutePath
      }
    val targetPaths =
      if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && folder.exists() && folder.isDirectory) {
        val videoFiles = folder.listFiles { file -> file.isFile && FileTypeUtils.isVideoFile(file) }
        if (videoFiles.isNullOrEmpty()) listOf(targetPath) else videoFiles.map { it.absolutePath }
      } else {
        listOf(targetPath)
      }
    return try {
      val completed =
        MediaScanUtils.scanPathsAndAwait(
          context = getApplication(),
          paths = targetPaths,
          timeoutMs = timeoutMs,
        )
      if (!completed) {
        Log.w(tag, "Media scan timed out for: $targetPath (${targetPaths.size} path(s))")
      }
      completed
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(tag, "Failed to trigger media scan", e)
      false
    }
  }

  companion object {
    private const val EMPTY_RETRY_SCAN_TIMEOUT_MS = 1500L

    fun factory(
      application: Application,
      bucketId: String,
      includeAudio: Boolean = false,
    ) = object : ViewModelProvider.Factory {
      @Suppress("UNCHECKED_CAST")
      override fun <T : ViewModel> create(modelClass: Class<T>): T =
        VideoListViewModel(application, bucketId, includeAudio) as T
    }
  }
}
