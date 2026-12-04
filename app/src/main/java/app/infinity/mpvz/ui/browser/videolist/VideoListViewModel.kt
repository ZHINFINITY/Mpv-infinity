/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.browser.videolist

import android.app.Application
import android.content.Context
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
import app.infinity.mpvz.utils.media.MetadataRetrieval
import app.infinity.mpvz.utils.media.PlaybackStateEvents
import app.infinity.mpvz.utils.storage.FolderViewScanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.io.File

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

/** A manual "Mark as" choice. [None] removes every badge without forcing NEW. */
internal enum class ExplicitVideoMark {
  New,
  Watched,
  None,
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
    "${prefix}2" in stored -> ExplicitVideoMark.None
    else -> null
  }
}

internal fun explicitVideoWatchedOverride(context: Context, videoPath: String): Boolean? =
  when (explicitVideoMark(context, videoPath)) {
    ExplicitVideoMark.New -> false
    ExplicitVideoMark.Watched -> true
    ExplicitVideoMark.None, null -> null
  }

private val explicitVideoWatchedOverridesLock = Any()

private fun setExplicitVideoMark(context: Context, videoPath: String, mark: ExplicitVideoMark?) {
  val prefix = "$videoPath\u001f"
  val preferences = context.getSharedPreferences("video_watched_overrides", Context.MODE_PRIVATE)
  synchronized(explicitVideoWatchedOverridesLock) {
    val values = preferences.getStringSet("values", emptySet())?.toMutableSet() ?: mutableSetOf()
    values.removeIf { it.startsWith(prefix) }
    val encoded =
      when (mark) {
        ExplicitVideoMark.New -> "0"
        ExplicitVideoMark.Watched -> "1"
        ExplicitVideoMark.None -> "2"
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
  explicitlyMarkedNone: Boolean = false,
): VideoWithPlaybackInfo {
  val durationSeconds = video.duration / 1000L
  // Only an explicit child override can force NEW: a reset playback row alone stays
  // age-governed, while an explicit manual NEW survives an old file or watched folder.
  val persistedUnwatched = explicitlyMarkedUnwatched
  val newLabelWindowMillis = newLabelDays.toLong() * 24L * 60L * 60L * 1000L
  val videoAgeMillis = currentTimeMillis - video.dateModified * 1000L
  // "Mark as None" removes the mark instead of re-marking the video as new, so it suppresses the
  // age-derived NEW badge too.
  val isWithinNewLabelWindow =
    !explicitlyMarkedNone &&
      (folderMarkedUnwatched ||
        persistedUnwatched ||
        newLabelDays == 0 ||
        videoAgeMillis <= newLabelWindowMillis)
  // Age controls eligibility for the NEW badge; it must never imply that a video was watched.
  // A manual mark is the user's latest intent, so it outranks the row the player saved earlier:
  // otherwise "mark as new/unwatched" was undone by the persisted hasBeenWatched/progress.
  val isWatched =
    when {
      explicitlyMarkedWatched -> true
      explicitlyMarkedUnwatched -> false
      explicitlyMarkedNone -> false
      else ->
        isPlaybackStateWatched(playbackState, durationSeconds, watchedThreshold) ||
          folderMarkedWatched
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

  private fun explicitlyMarkedNone(video: Video): Boolean =
    explicitVideoMark(getApplication(), video.path) == ExplicitVideoMark.None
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

  private val tag = "VideoListViewModel"

  init {
    loadVideos()

    // Listen for global media library changes and refresh this list when they occur
    viewModelScope.launch(Dispatchers.IO) {
      MediaLibraryEvents.changes.collectLatest {
        loadVideos()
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
          if (_videos.value.isNotEmpty()) loadPlaybackInfo(_videos.value)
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
    Log.d(tag, "Hard refreshing video list for bucket: $bucketId")

    // Set loading state
    _isLoading.value = true
    viewModelScope.launch(Dispatchers.IO) {
      // Clear cache to force fresh data from filesystem
      MediaFileRepository.clearCache()
      FolderViewScanner.clearCache()

      // Trigger media scan before loading to ensure MediaStore is up-to-date
      triggerMediaScan()

      loadVideos(forceFileSystemCheck = true)
    }
  }

  private fun loadVideos(forceFileSystemCheck: Boolean = false) {
    viewModelScope.launch(Dispatchers.IO) {
      try {
        // First attempt to load videos (basic info from MediaStore)
        var videoList =
          MediaFileRepository.getVideosInFolder(
            getApplication(),
            bucketId,
            forceFileSystemCheck = forceFileSystemCheck,
            includeAudioOverride = if (includeAudio) true else null,
          )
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

        // Check if folder became empty after having videos
        if (previousVideoCount > 0 && videoList.isEmpty()) {
          _videosWereDeletedOrMoved.value = true
          Log.d(tag, "Folder became empty (had $previousVideoCount videos before)")
        } else if (videoList.isNotEmpty()) {
          // Reset flag if folder now has videos
          _videosWereDeletedOrMoved.value = false
        }

        // Update previous count
        previousVideoCount = videoList.size

        if (videoList.isEmpty()) {
          Log.d(tag, "No videos found for bucket $bucketId - attempting media rescan")
          triggerMediaScan()
          delay(1000)
          var retryVideoList =
            MediaFileRepository.getVideosInFolder(
              getApplication(),
              bucketId,
              forceFileSystemCheck = true,
              includeAudioOverride = if (includeAudio) true else null,
            )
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

          // Update count after retry
          if (previousVideoCount > 0 && retryVideoList.isEmpty()) {
            _videosWereDeletedOrMoved.value = true
          } else if (retryVideoList.isNotEmpty()) {
            _videosWereDeletedOrMoved.value = false
          }
          previousVideoCount = retryVideoList.size

          _videos.value = retryVideoList
          loadPlaybackInfo(retryVideoList)
        } else {
          _videos.value = videoList
          loadPlaybackInfo(videoList)
        }
      } catch (e: Exception) {
        Log.e(tag, "Error loading videos for bucket $bucketId", e)
        _videos.value = emptyList()
        _videosWithPlaybackInfo.value = emptyList()
      } finally {
        _isLoading.value = false
      }
    }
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

  private suspend fun loadPlaybackInfo(videos: List<Video>) {
    val playbackByIdentifier = playbackStateRepository.getAllPlaybackStates().associateBy { it.mediaTitle }
    val watchedThreshold = browserPreferences.watchedThreshold.get()
    val newLabelDays = appearancePreferences.unplayedOldVideoDays.get()
    val now = System.currentTimeMillis()
    playbackIndexByIdentifier =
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
          explicitlyMarkedNone = manualMark == ExplicitVideoMark.None,
        )
      }
    _videosWithPlaybackInfo.value = videosWithInfo
  }

  private suspend fun updatePlaybackInfo(mediaIdentifier: String) {
    if (mediaIdentifier.isBlank()) {
      loadPlaybackInfo(_videos.value)
      return
    }

    val index =
      playbackIndexByIdentifier[mediaIdentifier]
        ?: _videos.value.indexOfFirst { video ->
          videoPlaybackIdentifiers(video).any { it == mediaIdentifier }
        }
    if (index < 0) return
    val videos = _videos.value
    val video = videos.getOrNull(index) ?: return
    val currentItems = _videosWithPlaybackInfo.value
    if (currentItems.size != videos.size || currentItems.getOrNull(index)?.video?.path != video.path) {
      loadPlaybackInfo(videos)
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
        explicitlyMarkedNone = manualMark == ExplicitVideoMark.None,
      )
    if (currentItems[index] == updatedItem) return

    _videosWithPlaybackInfo.value =
      currentItems.toMutableList().apply {
        this[index] = updatedItem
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
        // A swipe is the newest manual intent, so it replaces any earlier Mark as override.
        clearExplicitVideoMark(getApplication(), video.path)
        // Folder badges aggregate child playback state. Invalidate that aggregate immediately
        // so a child swipe updates the parent folder without requiring navigation or a second swipe.
        MediaLibraryEvents.notifyChanged()
      }.onFailure { error ->
        Log.e(tag, "Failed to update watched state for ${video.displayName}", error)
        loadPlaybackInfo(_videos.value)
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
              // "None" clears the badge; "Last played" is carried by the recently-played entry only.
              VideoMarkAs.None, VideoMarkAs.LastPlayed -> ExplicitVideoMark.None
            },
          )
        }

        if (committed) {
          when (markAs) {
            VideoMarkAs.New, VideoMarkAs.None -> recentlyPlayedRepository.deleteByFilePath(video.path)
            VideoMarkAs.LastPlayed -> {
              recentlyPlayedRepository.deleteByFilePath(video.path)
              RecentlyPlayedOps.addRecentlyPlayed(
                context = getApplication(), filePath = video.path, fileName = video.displayName,
                videoTitle = video.title, duration = video.duration, fileSize = video.size,
                width = video.width, height = video.height, launchSource = "video_list",
              )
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
        loadPlaybackInfo(_videos.value)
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
        VideoMarkAs.None ->
          current.copy(
            timeRemaining = durationSeconds.toLong(),
            progressPercentage = null,
            isOldAndUnplayed = false,
            isWatched = false,
          )
        VideoMarkAs.LastPlayed -> current.copy(isOldAndUnplayed = false)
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

  private fun triggerMediaScan() {
    try {
      // Trigger a targeted media scan for the specific folder
      val folder = File(bucketId)

      if (folder.exists() && folder.isDirectory) {
        // Scan all video files in the folder
        val videoFiles =
          folder.listFiles { file ->
            file.isFile &&
              file.extension.lowercase() in
              listOf(
                "mp4",
                "mkv",
                "avi",
                "mov",
                "wmv",
                "flv",
                "webm",
                "m4v",
                "3gp",
                "mpg",
                "mpeg",
                "ts",
                "m2ts",
              )
          }

        if (!videoFiles.isNullOrEmpty()) {
          val filePaths = videoFiles.map { it.absolutePath }.toTypedArray()

          android.media.MediaScannerConnection.scanFile(
            getApplication(),
            filePaths,
            null, // Let MediaScanner detect MIME types
          ) { path, uri ->
            Log.d(tag, "Media scan completed for: $path -> $uri")
          }

          Log.d(tag, "Triggered media scan for ${filePaths.size} files in: $bucketId")
        } else {
          Log.d(tag, "No video files found in folder: $bucketId")
        }
      } else {
        // Fallback to scanning external storage root
        val externalStorage = android.os.Environment.getExternalStorageDirectory()
        android.media.MediaScannerConnection.scanFile(
          getApplication(),
          arrayOf(externalStorage.absolutePath),
          arrayOf("video/*"),
        ) { path, uri ->
          Log.d(tag, "Media scan completed for: $path -> $uri")
        }
        Log.d(tag, "Triggered media scan for: ${externalStorage.absolutePath}")
      }
    } catch (e: Exception) {
      Log.e(tag, "Failed to trigger media scan", e)
    }
  }

  companion object {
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
