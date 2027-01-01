/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.browser.folderlist

import android.app.Application
import android.os.Build
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.infinity.mpvz.domain.media.model.VideoFolder
import app.infinity.mpvz.domain.playbackstate.repository.PlaybackStateRepository
import app.infinity.mpvz.database.entities.PlaybackStateEntity
import app.infinity.mpvz.preferences.AppearancePreferences
import app.infinity.mpvz.preferences.FoldersPreferences
import app.infinity.mpvz.repository.MediaFileRepository
import app.infinity.mpvz.ui.browser.base.BaseBrowserViewModel
import app.infinity.mpvz.ui.player.PlaybackIdentity
import app.infinity.mpvz.utils.media.MediaLibraryEvents
import app.infinity.mpvz.utils.media.MediaScanUtils
import app.infinity.mpvz.utils.media.MetadataRetrieval
import app.infinity.mpvz.utils.media.PlaybackStateEvents
import app.infinity.mpvz.utils.media.collectLegacyMediaScanPaths
import app.infinity.mpvz.utils.permission.PermissionUtils.StorageOps
import app.infinity.mpvz.utils.storage.FileFilterUtils
import app.infinity.mpvz.utils.storage.FileTypeUtils
import app.infinity.mpvz.utils.storage.FolderViewScanner
import app.infinity.mpvz.utils.storage.HiddenVerificationFailureTracker
import app.infinity.mpvz.utils.storage.MediaScanOptions
import app.infinity.mpvz.utils.storage.NoMediaPathFilter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

data class FolderWithNewCount(
  val folder: VideoFolder,
  val newVideoCount: Int = 0,
)

class FolderListViewModel(
  application: Application,
  private val audioOnly: Boolean = false,
  private val rootPath: String? = null,
) : BaseBrowserViewModel(application),
  KoinComponent {
  private val foldersPreferences: FoldersPreferences by inject()
  private val appearancePreferences: AppearancePreferences by inject()
  private val browserPreferences: app.infinity.mpvz.preferences.BrowserPreferences by inject()
  private val playbackStateRepository: PlaybackStateRepository by inject()

  private val _allVideoFolders = MutableStateFlow<List<VideoFolder>>(emptyList())
  private val _videoFolders = MutableStateFlow<List<VideoFolder>>(emptyList())
  val videoFolders: StateFlow<List<VideoFolder>> = _videoFolders.asStateFlow()

  private val _foldersWithNewCount = MutableStateFlow<List<FolderWithNewCount>>(emptyList())
  val foldersWithNewCount: StateFlow<List<FolderWithNewCount>> = _foldersWithNewCount.asStateFlow()
  private val folderWatchedOverrides = MutableStateFlow<Map<String, Boolean>>(loadFolderWatchedOverrides())

  // Only show loading on fresh install (when there's no cached data)
  private val _isLoading = MutableStateFlow(false)
  val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

  // Track if initial load has completed to prevent empty state flicker
  private val _hasCompletedInitialLoad = MutableStateFlow(false)
  val hasCompletedInitialLoad: StateFlow<Boolean> = _hasCompletedInitialLoad.asStateFlow()

  // Track if folders were deleted leaving list empty
  private val _foldersWereDeleted = MutableStateFlow(false)
  val foldersWereDeleted: StateFlow<Boolean> = _foldersWereDeleted.asStateFlow()

  // Track previous folder count to detect if all folders were deleted
  private var previousFolderCount = 0

  /*
   * TRACKING LOADING STATE
   */
  private val _scanStatus = MutableStateFlow<String?>(null)
  val scanStatus: StateFlow<String?> = _scanStatus.asStateFlow()

  private val _isEnriching = MutableStateFlow(false)
  val isEnriching: StateFlow<Boolean> = _isEnriching.asStateFlow()

  private data class FolderPublicationWaiter(
    val minimumGeneration: Long,
    val deferred: CompletableDeferred<Boolean>,
  )

  // Track the current scan job to prevent concurrent scans
  private var currentScanJob: Job? = null
  // The newest folder load owns loading-state cleanup; older cancelled loads must not clear it.
  private val loadGeneration = AtomicLong(0L)
  // Serializes refresh/load setup and snapshot publication so an older refresh cannot install a
  // job after a newer one, overwrite a newer waiter, or write newer rows with a stale snapshot.
  private val publicationLock = Any()
  // A manual refresh settles waiters only after its MediaStore scan returns. Pre-scan loads from
  // softRefresh or library events still publish rows but leave waiters for the post-scan snapshot.
  private var refreshScanPending = false
  // Whether the newest manual refresh scan completed before its post-scan snapshot publishes.
  private var refreshScanConfirmed = false
  // Keeps forced filesystem verification for the post-scan refresh load across replacement loads
  // even when no screen is awaiting it.
  private var refreshVerificationPending = false
  // Keeps forced verification of known hidden folders across replacement loads without resetting
  // the persisted discovery checkpoint again.
  private var refreshHiddenVerificationPending = false
  // Keeps a pending forced hidden-folder discovery reset across replacement loads until the
  // scanner resets the active discovery options' checkpoint; later replacement loads with the
  // same options must not reset it again.
  private var refreshHiddenDiscoveryPending = false
  // Discovery cache keys whose checkpoint has already been reset for the active refresh.
  private val refreshHiddenDiscoveryResetKeys = hashSetOf<String>()
  // Process-wide token identifying the current manual refresh's hidden-folder verification
  // progress, so bounded passes continue without revalidating rows an earlier refresh covered and
  // without relying on persisted timestamps.
  private var refreshHiddenVerificationToken = 0L
  // Hidden-folder verification failures for the current refresh, separated by scan phase and
  // owning root so replacement loads cannot certify incomplete content counts or clear unrelated
  // nested roots.
  private val refreshHiddenVerificationFailures = HiddenVerificationFailureTracker()
  // Completed by the first qualifying folder snapshot published at or after each waiter's minimum
  // generation, including by a replacement scan/load that superseded the awaiting refresh.
  private val folderPublicationWaiters = mutableListOf<FolderPublicationWaiter>()
  // A resume soft refresh requested while a manual refresh was in flight; run it once the manual
  // refresh finishes publishing or fails so its hidden-folder work is neither cancelled nor lost.
  private var deferredSoftRefresh = false
  // The newest manual refresh wins. This prevents rapid gestures or repeated taps from starting
  // competing MediaStore/provider scans and emitting stale lists while Compose is animating.
  private var refreshJob: Job? = null
  private var refreshGeneration = 0L
  private var newCountJob: Job? = null
  private var cacheWriteJob: Job? = null
  private var newCountGeneration = 0L

    companion object {
    private const val TAG = "FolderListViewModel"
    private const val MEDIA_LIBRARY_REFRESH_DEBOUNCE_MS = 750L
    private val nextHiddenVerificationToken = AtomicLong(0L)

    fun factory(
      application: Application,
      audioOnly: Boolean = false,
      rootPath: String? = null,
    ) = object : ViewModelProvider.Factory {
      @Suppress("UNCHECKED_CAST")
      override fun <T : ViewModel> create(modelClass: Class<T>): T = FolderListViewModel(application, audioOnly, rootPath) as T
    }
  }

  private fun loadFolderWatchedOverrides(): Map<String, Boolean> =
    FolderWatchedOverrides.load(getApplication())

  private fun saveFolderWatchedOverrides(values: Map<String, Boolean>) {
    FolderWatchedOverrides.save(getApplication(), values)
  }

  init {
    // Load cached folders instantly for immediate display
    val hasCachedData = loadCachedFolders()

    // If no cached data (first launch), scan immediately. Otherwise defer to not slow down app launch
    if (!hasCachedData) {
      loadVideoFolders()
    } else {
      viewModelScope.launch(Dispatchers.IO) {
        kotlinx.coroutines.delay(2000) // Wait 2 seconds before refreshing
        loadVideoFolders()
      }
    }

    // Refresh on media events and every preference that changes scan/index semantics. Settings UI
    // may emit both; collectLatest plus the debounce collapses them into one refresh.
    viewModelScope.launch(Dispatchers.IO) {
      val scanPreferenceChanges =
        combine(
          foldersPreferences.includeNoMediaFolders.changes(),
          foldersPreferences.hiddenFolderMarkerNames.changes(),
          browserPreferences.includeAudioBrowser.changes(),
          browserPreferences.minimumAudioDurationSeconds.changes(),
        ) { _, _, _, _ -> Unit }
          .drop(1)

      merge(MediaLibraryEvents.changes, scanPreferenceChanges).collectLatest {
        delay(MEDIA_LIBRARY_REFRESH_DEBOUNCE_MS)
        // A media event affects the MediaStore snapshot, not the tree cache or persisted
        // .nomedia fingerprints. Known hidden roots will be checked incrementally below.
        MediaFileRepository.invalidateFolderCache()
        loadVideoFolders()
      }
    }

    viewModelScope.launch(Dispatchers.IO) {
      combine(
        browserPreferences.watchedThreshold.changes(),
        appearancePreferences.showUnplayedOldVideoLabel.changes(),
        appearancePreferences.unplayedOldVideoDays.changes(),
      ) { _, _, _ -> Unit }
        .drop(1)
        .collectLatest { calculateNewVideoCounts(_videoFolders.value) }
    }

    // Filter folders based on blacklist (video vs audio scope)
    val blacklistFlow = if (audioOnly) {
      foldersPreferences.blacklistedAudioFolders.changes()
    } else {
      foldersPreferences.blacklistedFolders.changes()
    }

    viewModelScope.launch {
      FolderListBlacklistFilter
        .observe(_allVideoFolders, blacklistFlow, rootPath, audioOnly)
        .collectLatest { filteredFolders ->
          // Check if folders became empty after having folders
          if (previousFolderCount > 0 && filteredFolders.isEmpty()) {
            _foldersWereDeleted.value = true
            Log.d(TAG, "Folders became empty (had $previousFolderCount folders before)")
          } else if (filteredFolders.isNotEmpty()) {
            // Reset flag if folders now exist
            _foldersWereDeleted.value = false
          }

          // Update previous count
          previousFolderCount = filteredFolders.size

          _videoFolders.value = filteredFolders
          // Calculate new video counts for each folder
          calculateNewVideoCounts(filteredFolders)

          // Save to cache for next app launch (save unfiltered list)
          saveFoldersToCache(_allVideoFolders.value)
        }
    }
  }

  private fun loadCachedFolders(): Boolean {
    var hasCachedData = false
    val prefs =
      getApplication<Application>().getSharedPreferences("folder_cache", android.content.Context.MODE_PRIVATE)
    val cachedJson = prefs.getString(currentFolderCacheKey(), null)

    if (cachedJson != null) {
      try {
        // Parse JSON and restore folders
        val folders = parseFoldersFromJson(cachedJson)
        if (folders.isNotEmpty()) {
          Log.d(TAG, "Loaded ${folders.size} folders from cache instantly")
          hasCachedData = true
          viewModelScope.launch(Dispatchers.IO) {
            _allVideoFolders.value = folders
            _hasCompletedInitialLoad.value = true
          }
        }
      } catch (e: Exception) {
        Log.e(TAG, "Error loading cached folders", e)
      }
    }

    return hasCachedData
  }

  private fun saveFoldersToCache(folders: List<VideoFolder>) {
    cacheWriteJob?.cancel()
    cacheWriteJob =
      viewModelScope.launch(Dispatchers.IO) {
        delay(750)
        try {
          val prefs =
            getApplication<Application>().getSharedPreferences("folder_cache", android.content.Context.MODE_PRIVATE)
          val json = serializeFoldersToJson(folders)
          prefs.edit().putString(currentFolderCacheKey(), json).apply()
          Log.d(TAG, "Saved ${folders.size} folders to cache")
        } catch (e: Exception) {
          Log.e(TAG, "Error saving folders to cache", e)
        }
      }
  }

  private fun currentFolderCacheKey(): String =
    "folders_${if (audioOnly) "audioOnly" else "video"}" +
      "_${if (foldersPreferences.includeNoMediaFolders.get()) "with_nomedia" else "exclude_nomedia"}" +
      "_audio_${browserPreferences.includeAudioBrowser.get()}_${browserPreferences.minimumAudioDurationSeconds.get()}"

  private fun serializeFoldersToJson(folders: List<VideoFolder>): String {
    // Simple JSON serialization
    return folders.joinToString(separator = "|") { folder ->
      "${folder.bucketId}::${folder.name}::${folder.path}::${folder.videoCount}::${folder.totalSize}::${folder.totalDuration}::${folder.lastModified}"
    }
  }

  private fun parseFoldersFromJson(json: String): List<VideoFolder> =
    try {
      json.split("|").mapNotNull { item ->
        val parts = item.split("::")
        if (parts.size == 7) {
          VideoFolder(
            bucketId = parts[0],
            name = parts[1],
            path = parts[2],
            videoCount = parts[3].toIntOrNull() ?: 0,
            totalSize = parts[4].toLongOrNull() ?: 0L,
            totalDuration = parts[5].toLongOrNull() ?: 0L,
            lastModified = parts[6].toLongOrNull() ?: 0L,
          )
        } else {
          null
        }
      }
    } catch (e: Exception) {
      Log.e(TAG, "Error parsing cached folders", e)
      emptyList()
    }

  private fun calculateNewVideoCounts(folders: List<VideoFolder>) {
    newCountJob?.cancel()
    val generation = ++newCountGeneration
    newCountJob =
      viewModelScope.launch(Dispatchers.IO) {
        delay(400)
        try {
          val showLabel = appearancePreferences.showUnplayedOldVideoLabel.get()
          if (!showLabel) {
            // If feature is disabled, just return folders with 0 count
            if (generation == newCountGeneration) {
              _foldersWithNewCount.value = folders.map { FolderWithNewCount(it, 0) }
            }
            return@launch
          }

          val thresholdDays = appearancePreferences.unplayedOldVideoDays.get()
          val watchedThreshold = browserPreferences.watchedThreshold.get()
          val currentTime = System.currentTimeMillis()

          val explicitVideoOverrides =
            getApplication<Application>()
              .getSharedPreferences("video_watched_overrides", android.content.Context.MODE_PRIVATE)
              .getStringSet("values", emptySet())
              ?: emptySet()
          // One query for every video's progress; a per-video lookup over a large library was the
          // slow part of the folder NEW counts.
          val playbackByTitle =
            runCatching { playbackStateRepository.getAllPlaybackStates().associateBy { it.mediaTitle } }
              .getOrDefault(emptyMap())

          val foldersWithCounts =
            folders.map { folder ->
              try {
                // Get all videos in this folder
                val videos =
                  app.infinity.mpvz.repository.MediaFileRepository
                    .getVideosInFolder(getApplication(), folder.bucketId)

                val watchedOverride =
                  FolderWatchedOverrides.resolve(folderWatchedOverrides.value, folder.bucketId)
                val newCount =
                  videos.count { video ->
                    val playbackIdentifiers =
                      PlaybackIdentity.localPathAliases(video.path) +
                        PlaybackIdentity.forUri(video.uri.toString()) +
                        video.path +
                        video.displayName
                    val playbackState =
                      playbackIdentifiers.firstNotNullOfOrNull(playbackByTitle::get)
                    val explicitlyUnwatched = "${video.path}\u001f0" in explicitVideoOverrides
                    val explicitlyWatched = "${video.path}\u001f1" in explicitVideoOverrides
                    val explicitlyNone = "${video.path}\u001f2" in explicitVideoOverrides
                    val forgotten = "${video.path}\u001f3" in explicitVideoOverrides
                    isVideoCountedAsNew(
                      playbackState = playbackState,
                      durationSeconds = video.duration / 1000L,
                      videoDateModifiedSeconds = video.dateModified,
                      currentTimeMillis = currentTime,
                      newLabelDays = thresholdDays,
                      watchedThreshold = watchedThreshold,
                      folderWatchedOverride = watchedOverride,
                      explicitlyMarkedUnwatched = explicitlyUnwatched,
                      explicitlyMarkedWatched = explicitlyWatched,
                      explicitlyMarkedNotNew = explicitlyNone,
                      forgotten = forgotten,
                    )
                  }

                FolderWithNewCount(folder, newCount)
              } catch (e: CancellationException) {
                throw e
              } catch (e: Exception) {
                Log.e(TAG, "Error counting new videos for folder ${folder.name}", e)
                FolderWithNewCount(folder, 0)
              }
            }

          if (generation == newCountGeneration) {
            _foldersWithNewCount.value = foldersWithCounts
          }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Log.e(TAG, "Error calculating new video counts", e)
          if (generation == newCountGeneration) {
            _foldersWithNewCount.value = folders.map { FolderWithNewCount(it, 0) }
          }
        }
      }
  }

  override fun refresh() {
    startFolderRefresh()
  }

  /**
   * Pull-to-refresh variant that suspends until the media scan finishes and a fresh folder
   * snapshot is published, so the refresh indicator tracks real completion instead of a fixed
   * delay while the stale list is still on screen. If a later refresh supersedes this one, the
   * waiter carries forward to the qualifying successor snapshot instead of ending early. Returns
   * whether the scan completed before publishing; false on timeout/error or when no snapshot
   * could be published. Cancellation is propagated.
   */
  suspend fun refreshAwait(): Boolean {
    val published = CompletableDeferred<Boolean>()
    startFolderRefresh(publicationWaiter = published)
    return try {
      published.await()
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w(TAG, "Folder refresh did not publish a fresh snapshot", e)
      false
    } finally {
      abandonFolderPublicationWaiter(published)
    }
  }

  private fun abandonFolderPublicationWaiter(deferred: CompletableDeferred<Boolean>) {
    synchronized(publicationLock) {
      folderPublicationWaiters.removeAll { it.deferred === deferred }
    }
  }

  /**
   * Light refresh for lifecycle resume/back navigation: re-query MediaStore after invalidating
   * only the folder snapshot, keeping the current rows visible while loading. An incomplete or
   * unverified read leaves the last good listing in place instead of replacing it. A manual
   * refresh that is still scanning or owes its post-scan hidden-folder work is not superseded;
   * this resume load is deferred until that refresh finishes publishing or fails.
   */
  fun softRefresh() {
    synchronized(publicationLock) {
      if (refreshScanPending || refreshVerificationPending || folderPublicationWaiters.isNotEmpty()) {
        deferredSoftRefresh = true
        return
      }
      MediaFileRepository.invalidateFolderCache()
      loadVideoFolders(
        forceFileSystemCheck = false,
        retainOnUnverifiedRead = true,
      )
    }
  }

  private fun launchDeferredSoftRefreshIfIdle() {
    synchronized(publicationLock) {
      if (
        !deferredSoftRefresh ||
          refreshScanPending ||
          refreshVerificationPending ||
          folderPublicationWaiters.isNotEmpty()
      ) {
        return
      }
      deferredSoftRefresh = false
    }
    viewModelScope.launch(Dispatchers.IO) { softRefresh() }
  }

  private fun startFolderRefresh(publicationWaiter: CompletableDeferred<Boolean>? = null): Job {
    Log.d(TAG, "Hard refreshing folder list")

    // Cache invalidation and the root MediaStore scan both cross into Android's content-provider
    // service. Keep the complete refresh behavior, but never run those calls on the Compose/UI
    // thread; a slow provider transaction can otherwise stall the renderer.
    return synchronized(publicationLock) {
      refreshJob?.cancel()
      loadGeneration.incrementAndGet()
      currentScanJob?.cancel()
      val generation = ++refreshGeneration
      refreshScanPending = true
      refreshScanConfirmed = false
      refreshVerificationPending = false
      refreshHiddenVerificationPending = false
      refreshHiddenDiscoveryPending = false
      refreshHiddenDiscoveryResetKeys.clear()
      refreshHiddenVerificationToken = nextHiddenVerificationToken.incrementAndGet()
      refreshHiddenVerificationFailures.clear()
      if (publicationWaiter != null) {
        folderPublicationWaiters.add(
          FolderPublicationWaiter(loadGeneration.get() + 1, publicationWaiter),
        )
      }
      _isLoading.value = true

      val job =
        viewModelScope.launch(Dispatchers.IO) {
          try {
            // Clear all caches to force fresh data from filesystem
            MediaFileRepository.clearCache()
            FolderViewScanner.clearCache()

            // Let MediaStore index external changes before reloading; querying first published the
            // pre-scan counts and the scan callback never triggered a second load.
            val scanConfirmed = triggerMediaScanAndAwait()

            // Force the direct hidden index first; MediaScanner cannot see .nomedia trees.
            if (!isActive) return@launch
            loadVideoFoldersForRefresh(generation, publicationWaiter, scanConfirmed)
          } catch (e: CancellationException) {
            synchronized(publicationLock) {
              if (generation == refreshGeneration) {
                refreshScanPending = false
                _isLoading.value = false
              }
            }
            throw e
          } catch (e: Exception) {
            Log.e(TAG, "Error refreshing folder list", e)
            val pending =
              synchronized(publicationLock) {
                if (generation == refreshGeneration) {
                  refreshScanPending = false
                  _isLoading.value = false
                  val waiters = folderPublicationWaiters.toList()
                  folderPublicationWaiters.clear()
                  waiters
                } else {
                  null
                }
              }
            pending?.forEach { it.deferred.completeExceptionally(e) }
            launchDeferredSoftRefreshIfIdle()
          }
        }
      refreshJob = job
      job
    }
  }

  private fun loadVideoFoldersForRefresh(
    refreshGeneration: Long,
    publicationWaiter: CompletableDeferred<Boolean>?,
    scanConfirmed: Boolean,
  ): Job? {
    synchronized(publicationLock) {
      if (refreshGeneration != this.refreshGeneration) return null
      refreshScanPending = false
      refreshScanConfirmed = scanConfirmed
      refreshVerificationPending = true
      refreshHiddenVerificationPending = true
      refreshHiddenDiscoveryPending = true
      if (publicationWaiter?.isCompleted == true) {
        refreshVerificationPending = false
        refreshHiddenVerificationPending = false
        refreshHiddenDiscoveryPending = false
        refreshHiddenDiscoveryResetKeys.clear()
        launchDeferredSoftRefreshIfIdle()
        return null
      }
      // The refresh load restarts hidden-folder discovery for its options; replacement loads
      // inherit verification of known hidden folders and repeat discovery only for options whose
      // checkpoint has not been reset in this refresh.
      return loadVideoFoldersLocked(
        forceFileSystemCheck = true,
        forceHiddenDiscovery = true,
        forceHiddenVerification = true,
      )
    }
  }

  private suspend fun triggerMediaScanAndAwait(): Boolean {
    try {
      val externalStorage = android.os.Environment.getExternalStorageDirectory()
      val targetPaths = resolveFolderScanPaths(externalStorage)
      val completed =
        MediaScanUtils.scanPathsAndAwait(
          getApplication(),
          targetPaths,
        )
      if (!completed) {
        Log.w(TAG, "Media scan timed out; reloading folder list with current MediaStore state")
      }
      return completed
    } catch (e: CancellationException) {
      throw e
    } catch (error: Exception) {
      Log.e(TAG, "Failed to trigger media scan", error)
      return false
    }
  }

  /**
   * On API 29 and newer, scanning the storage root lets MediaStore index files in nested folders.
   * Pre-Q MediaScanner treats a directory as one file, so enumerate the supported media paths
   * instead; otherwise externally added videos in subfolders are not indexed before publishing.
   */
  private fun resolveFolderScanPaths(root: File): List<String> {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      return listOf(root.absolutePath)
    }
    val options =
      MediaScanOptions(
        includeNoMediaFolders = foldersPreferences.includeNoMediaFolders.get(),
        hiddenFolderMarkerNames = foldersPreferences.hiddenFolderMarkerNames.get(),
        includeAudio = audioOnly || browserPreferences.includeAudioBrowser.get(),
        minimumAudioDurationSeconds = browserPreferences.minimumAudioDurationSeconds.get(),
      )
    val noMediaPathFilter = NoMediaPathFilter(options)
    return collectLegacyMediaScanPaths(
      root = root,
      isSupportedMediaFile = { file -> FileTypeUtils.isSupportedMediaFile(file, options) },
      shouldSkipFolder = { directory ->
        FileFilterUtils.shouldSkipFolder(directory, options, noMediaPathFilter)
      },
      shouldSkipFile = { file -> FileFilterUtils.shouldSkipFile(file, options, noMediaPathFilter) },
    )
  }

  /**
   * Recalculate new video counts without refreshing the entire folder list
   * Useful when returning to the screen after playing videos
   */
  fun recalculateNewVideoCounts() {
    calculateNewVideoCounts(_videoFolders.value)
  }

  fun setFolderWatched(folder: VideoFolder, watched: Boolean) {
    newCountGeneration++
    val updatedOverrides = folderWatchedOverrides.value + (FolderWatchedOverrides.normalize(folder.bucketId) to watched)
    folderWatchedOverrides.value = updatedOverrides
    saveFolderWatchedOverrides(updatedOverrides)
    newCountJob?.cancel()
    _foldersWithNewCount.value =
      _foldersWithNewCount.value.map { entry ->
        if (entry.folder.bucketId == folder.bucketId) {
          entry.copy(newVideoCount = if (watched) 0 else folder.videoCount)
        } else {
          entry
        }
      }
    viewModelScope.launch(Dispatchers.IO) {
      val videos = MediaFileRepository.getVideosInFolder(getApplication(), folder.bucketId)
      val videoOverrides =
        getApplication<Application>()
          .getSharedPreferences("video_watched_overrides", android.content.Context.MODE_PRIVATE)
      // The folder mark itself already decides NEW/watched for every video under it (the video
      // list resolves it through FolderWatchedOverrides.resolve), so drop every per-video override
      // first. Writing one per video pinned stale state that outlived a later folder mark and left
      // videos marked NEW (or watched) after the folder mark changed.
      // "None" (forgotten) does not survive a folder mark either: marking a folder watched or
      // unwatched applies to every video inside it, including the ones that were plain before.
      val overrideValues = videoOverrides.getStringSet("values", emptySet())?.toMutableSet() ?: mutableSetOf()
      val videoPaths = videos.mapTo(HashSet()) { it.path }
      // A folder mark covers everything at or below the folder, so a video in a subfolder must
      // lose its own mark too, not just the ones sitting directly in the folder.
      val folderKey = FolderWatchedOverrides.normalize(folder.bucketId)
      overrideValues.removeIf { entry ->
        val path = entry.substringBefore('\u001f')
        path in videoPaths ||
          (folderKey.contains('/') && FolderWatchedOverrides.normalize(path).startsWith("$folderKey/"))
      }
      videoOverrides.edit().putStringSet("values", overrideValues).apply()
      videos.forEach { video ->
        val durationSeconds = (video.duration / 1000L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val identifier = PlaybackIdentity.forLocalPath(video.path)
        val existing = playbackStateRepository.getVideoDataByTitle(identifier)
        playbackStateRepository.upsert(
          (existing ?: PlaybackStateEntity(
            mediaTitle = identifier,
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
          )).copy(
            mediaTitle = identifier,
            // Marking a folder unwatched resets progress to the start; it must never leave the
            // row looking finished (lastPosition == duration read back as watched by the player).
            lastPosition = 0,
            timeRemaining = durationSeconds,
            hasBeenWatched = watched,
          ),
        )
        PlaybackStateEvents.notifyChanged(identifier)
      }
      // A video screen can remain retained in Navigation3 while the folder screen is visible.
      // Notify it after the complete batch so it reloads the folder override and child NEW state.
      MediaLibraryEvents.notifyChanged()
    }
  }

  suspend fun renameFolder(
    folder: VideoFolder,
    newName: String,
  ): Boolean {
    val ok = StorageOps.renameFolder(getApplication(), folder.path, newName)
    if (ok) {
      _foldersWereDeleted.value = true
    }
    return ok
  }

  private fun setScanStatusIfCurrent(generation: Long, status: String) {
    synchronized(publicationLock) {
      if (generation == loadGeneration.get()) {
        _scanStatus.value = status
      }
    }
  }

  /**
   * Whether a resume soft refresh should keep the current folder rows because its read was not
   * verified. Other loads keep publishing partial rows; only the resume refresh protects the
   * last good listing from an incomplete replacement.
   */
  private fun shouldRetainExistingFolders(
    generation: Long,
    retainOnUnverifiedRead: Boolean,
    snapshotVerified: Boolean,
  ): Boolean {
    if (!retainOnUnverifiedRead || snapshotVerified) return false
    return synchronized(publicationLock) {
      generation == loadGeneration.get() && _allVideoFolders.value.isNotEmpty()
    }
  }

  private fun publishFoldersIfCurrent(
    generation: Long,
    folders: List<VideoFolder>,
  ): Boolean =
    synchronized(publicationLock) {
      if (generation != loadGeneration.get()) {
        false
      } else {
        _allVideoFolders.value = folders
        true
      }
    }

  private fun completeFolderPublicationWaiters(
    generation: Long,
    snapshotVerified: Boolean,
  ) {
    var scanConfirmed = false
    val completed =
      synchronized(publicationLock) {
        if (refreshScanPending) return
        if (generation != loadGeneration.get()) return
        refreshVerificationPending = false
        refreshHiddenVerificationPending = false
        refreshHiddenDiscoveryPending = false
        refreshHiddenDiscoveryResetKeys.clear()
        val ready = folderPublicationWaiters.filter { it.minimumGeneration <= generation }
        if (ready.isEmpty()) return
        folderPublicationWaiters.removeAll(ready)
        scanConfirmed = refreshScanConfirmed && snapshotVerified
        ready
      }
    completed.forEach { it.deferred.complete(scanConfirmed) }
  }

  private fun failFolderPublicationWaiters(
    generation: Long,
    error: Throwable,
  ) {
    val failed =
      synchronized(publicationLock) {
        if (refreshScanPending) return
        if (generation != loadGeneration.get()) return
        refreshVerificationPending = false
        refreshHiddenVerificationPending = false
        refreshHiddenDiscoveryPending = false
        refreshHiddenDiscoveryResetKeys.clear()
        val eligible = folderPublicationWaiters.filter { it.minimumGeneration <= generation }
        if (eligible.isEmpty()) return
        folderPublicationWaiters.removeAll(eligible)
        eligible
      }
    failed.forEach { it.deferred.completeExceptionally(error) }
  }

  private fun notifyFolderSnapshotPublished(
    generation: Long,
    onPublished: (() -> Unit)?,
    snapshotVerified: Boolean = true,
  ) {
    onPublished?.invoke()
    completeFolderPublicationWaiters(generation, snapshotVerified)
  }

  /** Publishes MediaStore immediately, then merges indexed .nomedia folders in the background. */
  private fun loadVideoFolders(
    forceFileSystemCheck: Boolean = false,
    onPublished: (() -> Unit)? = null,
    retainOnUnverifiedRead: Boolean = false,
  ): Job =
    synchronized(publicationLock) {
      loadVideoFoldersLocked(
        forceFileSystemCheck = forceFileSystemCheck,
        onPublished = onPublished,
        retainOnUnverifiedRead = retainOnUnverifiedRead,
      )
    }

  /**
   * Must be called while holding [publicationLock], which also serializes load generation
   * allocation, replacement of [currentScanJob], and inherited forced verification. Only
   * [forceHiddenDiscovery] restarts hidden-folder discovery or resumes an unfinished checkpoint;
   * [forceHiddenVerification] revisits known hidden entries regardless of their scan age.
   */
  private fun loadVideoFoldersLocked(
    forceFileSystemCheck: Boolean = false,
    forceHiddenDiscovery: Boolean = false,
    forceHiddenVerification: Boolean = false,
    retainOnUnverifiedRead: Boolean = false,
    onPublished: (() -> Unit)? = null,
  ): Job {
    val generation = loadGeneration.incrementAndGet()
    val loadRefreshGeneration = refreshGeneration
    // A library-event load can run while the refresh's MediaStore scan is pending. Only loads
    // that belong to the post-scan verification may mark the refresh's hidden verification
    // incomplete, so a transient pre-scan failure cannot poison a later successful refresh.
    val trackRefreshHiddenVerification =
      !refreshScanPending &&
        (forceHiddenVerification || forceHiddenDiscovery || refreshHiddenVerificationPending)
    // Preserve forced verification for the refresh itself and any carried waiters across
    // replacement loads until a qualifying snapshot publishes or the load fails.
    val effectiveForceFileSystemCheck =
      forceFileSystemCheck || refreshVerificationPending || folderPublicationWaiters.isNotEmpty()
    val effectiveForceHiddenVerification =
      forceHiddenVerification || refreshHiddenVerificationPending
    val effectiveForceHiddenDiscovery =
      forceHiddenDiscovery ||
        (refreshHiddenDiscoveryPending &&
          MediaFileRepository.currentRootDiscoveryCacheKey() !in refreshHiddenDiscoveryResetKeys)
    val hiddenVerificationToken = refreshHiddenVerificationToken
    currentScanJob?.cancel()

    return if (audioOnly) {
      val job =
        viewModelScope.launch(Dispatchers.IO) {
          try {
            synchronized(publicationLock) {
              if (generation == loadGeneration.get()) {
                _isLoading.value = _allVideoFolders.value.isEmpty()
                _scanStatus.value = "Reading music library..."
              }
            }
            val audioScan =
              MediaFileRepository.getAllAudioFoldersScan(
                context = getApplication(),
                minimumAudioDurationSeconds = browserPreferences.minimumAudioDurationSeconds.get(),
              )
            if (
              shouldRetainExistingFolders(
                generation,
                retainOnUnverifiedRead,
                audioScan.verifiedFresh,
              )
            ) {
              Log.w(TAG, "Retaining folder list after unverified audio read")
              notifyFolderSnapshotPublished(generation, onPublished, snapshotVerified = false)
              return@launch
            }
            if (!publishFoldersIfCurrent(generation, audioScan.folders)) return@launch
            notifyFolderSnapshotPublished(generation, onPublished, audioScan.verifiedFresh)
            synchronized(publicationLock) {
              if (generation == loadGeneration.get()) _isLoading.value = false
            }
            _hasCompletedInitialLoad.value = true
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            Log.e(TAG, "Error loading audio folders", e)
            _hasCompletedInitialLoad.value = true
            failFolderPublicationWaiters(generation, e)
          } finally {
            synchronized(publicationLock) {
              if (generation == loadGeneration.get()) {
                _isLoading.value = false
                _isEnriching.value = false
                _scanStatus.value = null
              }
            }
            launchDeferredSoftRefreshIfIdle()
          }
        }
      currentScanJob = job
      job
    } else {
      val job =
        viewModelScope.launch(Dispatchers.IO) {
          try {
            val hasExistingData =
              synchronized(publicationLock) {
                val existing = _allVideoFolders.value.isNotEmpty()
                if (generation == loadGeneration.get() && !existing) {
                  _isLoading.value = true
                  _scanStatus.value = "Reading media library..."
                }
                existing
              }

            val previousFolders = _allVideoFolders.value.associateBy(::folderKey)
            val mediaStoreScan =
              MediaFileRepository.getAllVideoFoldersFastResult(
                context = getApplication(),
                onProgress = { count ->
                  if (!hasExistingData) {
                    synchronized(publicationLock) {
                      if (generation == loadGeneration.get()) {
                        _scanStatus.value = "Found $count folders"
                      }
                    }
                  }
                },
                forceFileSystemCheck = effectiveForceFileSystemCheck,
                includeAudioOverride = browserPreferences.includeAudioBrowser.get(),
              ).getOrThrow()
            if (
              shouldRetainExistingFolders(
                generation,
                retainOnUnverifiedRead,
                mediaStoreScan.verifiedFresh,
              )
            ) {
              Log.w(TAG, "Retaining folder list after unverified MediaStore read")
              notifyFolderSnapshotPublished(generation, onPublished, snapshotVerified = false)
              return@launch
            }
            val mediaStoreFolders = mediaStoreScan.folders
            // This is the important latency boundary: never wait for a filesystem walk.
            if (!publishFoldersIfCurrent(generation, mediaStoreFolders)) return@launch
            synchronized(publicationLock) {
              if (generation == loadGeneration.get()) _isLoading.value = false
            }
            _hasCompletedInitialLoad.value = true

            val indexedFolders = MediaFileRepository.getIndexedNoMediaFolders()
            var visibleFolders = mergeFolders(mediaStoreFolders, indexedFolders)
            if (!publishFoldersIfCurrent(generation, visibleFolders)) return@launch
            Log.d(TAG, "Published ${mediaStoreFolders.size} MediaStore and ${indexedFolders.size} indexed folders")

            var hiddenScanIncomplete = false
            if (foldersPreferences.includeNoMediaFolders.get()) {
              setScanStatusIfCurrent(
                generation,
                if (effectiveForceHiddenDiscovery || indexedFolders.isEmpty()) {
                  "Discovering hidden folders..."
                } else {
                  "Checking hidden folders..."
                },
              )
              var scanPass = 0
              var continueHiddenScan = true
              while (continueHiddenScan && isActive) {
                var passDiscoveryIncomplete = false
                var passVerificationPaused = false
                val forceDiscoveryThisPass =
                  effectiveForceHiddenDiscovery && scanPass == 0
                val forceVerificationThisPass =
                  effectiveForceHiddenVerification && scanPass == 0
                MediaFileRepository
                  .scanNoMediaFoldersIncrementally(
                    context = getApplication(),
                    forceDiscovery = forceDiscoveryThisPass,
                    forceVerification = forceVerificationThisPass,
                    requireVerifiedScan =
                      effectiveForceHiddenDiscovery || effectiveForceHiddenVerification,
                    verificationToken = hiddenVerificationToken,
                    onVerificationIncomplete = { pathKey, rootKey, phase ->
                      synchronized(publicationLock) {
                        if (
                          trackRefreshHiddenVerification &&
                            refreshGeneration == loadRefreshGeneration
                        ) {
                          refreshHiddenVerificationFailures.markIncomplete(
                            pathKey,
                            rootKey,
                            phase,
                          )
                        }
                      }
                    },
                    onVerificationComplete = { pathKey, phase ->
                      synchronized(publicationLock) {
                        if (
                          trackRefreshHiddenVerification &&
                            refreshGeneration == loadRefreshGeneration
                        ) {
                          refreshHiddenVerificationFailures.markComplete(pathKey, phase)
                        }
                      }
                    },
                    onVerificationCleared = { pathKey, phase ->
                      synchronized(publicationLock) {
                        if (
                          trackRefreshHiddenVerification &&
                            refreshGeneration == loadRefreshGeneration
                        ) {
                          refreshHiddenVerificationFailures.clearSubtree(pathKey, phase)
                        }
                      }
                    },
                    onRootEvicted = { rootKey, phase ->
                      synchronized(publicationLock) {
                        if (
                          trackRefreshHiddenVerification &&
                            refreshGeneration == loadRefreshGeneration
                        ) {
                          refreshHiddenVerificationFailures.evictRoot(rootKey, phase)
                        }
                      }
                    },
                    isVerificationIncomplete = { pathKey, phase ->
                      synchronized(publicationLock) {
                        trackRefreshHiddenVerification &&
                          refreshGeneration == loadRefreshGeneration &&
                          refreshHiddenVerificationFailures.isIncomplete(pathKey, phase)
                      }
                    },
                    onVerificationPaused = {
                      passVerificationPaused = true
                    },
                    onDiscoveryStarted = { discoveryKey ->
                      synchronized(publicationLock) {
                        if (
                          refreshGeneration == loadRefreshGeneration &&
                            refreshHiddenDiscoveryPending
                        ) {
                          refreshHiddenDiscoveryResetKeys += discoveryKey
                        }
                      }
                    },
                    onDiscoveryIncomplete = {
                      passDiscoveryIncomplete = true
                    },
                  ).collect { batch ->
                    visibleFolders = mergeFolders(visibleFolders, batch)
                    if (!publishFoldersIfCurrent(generation, visibleFolders)) {
                      throw CancellationException("Folder load superseded")
                    }
                    setScanStatusIfCurrent(generation, "Found ${visibleFolders.size} folders")
                  }
                hiddenScanIncomplete = passDiscoveryIncomplete || passVerificationPaused
                continueHiddenScan =
                  hiddenScanIncomplete &&
                    (effectiveForceFileSystemCheck || effectiveForceHiddenVerification) &&
                    isActive
                scanPass++
              }
              if (!isActive) return@launch

              // Replace the old indexed snapshot after the scan, removing deleted/stale folders.
              visibleFolders = mergeFolders(mediaStoreFolders, MediaFileRepository.getIndexedNoMediaFolders())
              if (!publishFoldersIfCurrent(generation, visibleFolders)) return@launch
            }
            // Hidden-folder counts are part of the refreshed folder snapshot; signal completion after
            // the scan replaces stale .nomedia counts, while metadata enrichment stays in background.
            val snapshotVerified =
              synchronized(publicationLock) {
                mediaStoreScan.verifiedFresh &&
                  refreshHiddenVerificationFailures.isEmpty() &&
                  !hiddenScanIncomplete
              }
            notifyFolderSnapshotPublished(generation, onPublished, snapshotVerified)
            // Release a deferred resume reload before metadata enrichment so post-scan edits show
            // promptly; the finally block still covers early-return and failure paths.
            launchDeferredSoftRefreshIfIdle()

            if (visibleFolders.isEmpty()) return@launch

            var needsEnrichment = false
            val foldersForEnrichment =
              visibleFolders.map { folder ->
                val cached = previousFolders[folderKey(folder)]
                val cachedIsComplete = cached != null && (cached.videoCount == 0 || cached.totalDuration > 0)
                if (cached != null &&
                  cached.videoCount == folder.videoCount &&
                  cached.lastModified == folder.lastModified &&
                  cachedIsComplete
                ) {
                  cached
                } else {
                  needsEnrichment = true
                  folder
                }
              }
            if (!publishFoldersIfCurrent(generation, foldersForEnrichment)) return@launch

            val needsDurationEnrichment =
              needsEnrichment && MetadataRetrieval.isFolderMetadataNeeded(browserPreferences)
            if (!needsDurationEnrichment) return@launch

            synchronized(publicationLock) {
              if (generation == loadGeneration.get()) {
                _isEnriching.value = true
                _scanStatus.value = "Processing metadata..."
              }
            }
            val enrichedFolders =
              MetadataRetrieval.enrichFoldersIfNeeded(
                context = getApplication(),
                folders = foldersForEnrichment,
                browserPreferences = browserPreferences,
                metadataCache = metadataCache,
                onProgress = { processed, total ->
                  setScanStatusIfCurrent(generation, "Processing metadata $processed/$total")
                },
              )

            if (!publishFoldersIfCurrent(generation, enrichedFolders)) return@launch
          } catch (e: kotlinx.coroutines.CancellationException) {
            Log.d(TAG, "Scan cancelled (new scan started)")
            throw e
          } catch (e: Exception) {
            Log.e(TAG, "Error loading video folders", e)
            _hasCompletedInitialLoad.value = true
            failFolderPublicationWaiters(generation, e)
          } finally {
            synchronized(publicationLock) {
              if (generation == loadGeneration.get()) {
                _isLoading.value = false
                _isEnriching.value = false
                _scanStatus.value = null
              }
            }
            launchDeferredSoftRefreshIfIdle()
          }
        }
      currentScanJob = job
      job
    }
  }

  override fun onCleared() {
    val pending =
      synchronized(publicationLock) {
        val waiters = folderPublicationWaiters.toList()
        folderPublicationWaiters.clear()
        waiters
      }
    pending.forEach { it.deferred.cancel() }
    super.onCleared()
  }

  private fun folderKey(folder: VideoFolder): String =
    folder.path
      .replace('\\', '/')
      .trimEnd('/')
      .lowercase(Locale.ROOT)

  private fun mergeFolders(vararg groups: List<VideoFolder>): List<VideoFolder> {
    val merged = linkedMapOf<String, VideoFolder>()
    groups.forEach { folders -> folders.forEach { folder -> merged[folderKey(folder)] = folder } }
    return merged.values.sortedBy { it.name.lowercase(Locale.getDefault()) }
  }
}
