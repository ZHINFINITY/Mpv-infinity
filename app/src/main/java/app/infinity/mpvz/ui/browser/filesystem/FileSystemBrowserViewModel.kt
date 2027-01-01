/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.browser.filesystem

import android.app.Application
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.infinity.mpvz.domain.archive.ZipArchiveMedia
import app.infinity.mpvz.domain.browser.FileSystemItem
import app.infinity.mpvz.domain.browser.PathComponent
import app.infinity.mpvz.domain.media.model.Video
import app.infinity.mpvz.domain.playbackstate.repository.PlaybackStateRepository
import app.infinity.mpvz.preferences.BrowserPreferences
import app.infinity.mpvz.preferences.FolderBlacklistMatcher
import app.infinity.mpvz.preferences.FoldersPreferences
import app.infinity.mpvz.repository.MediaFileRepository
import app.infinity.mpvz.ui.browser.base.BaseBrowserViewModel
import app.infinity.mpvz.ui.browser.folderlist.FolderWatchedOverrides
import app.infinity.mpvz.ui.browser.videolist.ExplicitVideoMark
import app.infinity.mpvz.ui.browser.videolist.buildVideoWithPlaybackInfo
import app.infinity.mpvz.ui.browser.videolist.explicitVideoMark
import app.infinity.mpvz.ui.browser.videolist.explicitVideoWatchedOverride
import app.infinity.mpvz.ui.browser.videolist.setExplicitVideoWatchedOverride
import app.infinity.mpvz.ui.browser.videolist.videoPlaybackIdentifiers
import app.infinity.mpvz.ui.player.PlaybackIdentity
import app.infinity.mpvz.utils.history.RecentlyPlayedOps
import app.infinity.mpvz.utils.media.MediaLibraryEvents
import app.infinity.mpvz.utils.media.MetadataRetrieval
import app.infinity.mpvz.utils.media.PlaybackStateEvents
import app.infinity.mpvz.utils.media.PlaybackStateOps
import app.infinity.mpvz.utils.permission.PermissionUtils.StorageOps
import app.infinity.mpvz.utils.sort.SortUtils
import app.infinity.mpvz.utils.storage.FileTypeUtils
import app.infinity.mpvz.utils.storage.FolderViewScanner
import app.infinity.mpvz.utils.storage.TreeViewScanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.io.File

internal class SearchPlaybackRefreshOwner {
  private var generation = 0L

  @Synchronized
  fun begin(): Long = ++generation

  @Synchronized
  fun isCurrent(candidate: Long): Boolean = generation == candidate

  @Synchronized
  fun publishIfCurrent(candidate: Long, publish: () -> Unit): Boolean {
    if (generation != candidate) return false
    publish()
    return true
  }
}

/**
 * ViewModel for FileSystem Browser - based on Fossify's ItemsFragment logic
 * Handles directory navigation, file loading, sorting, and state management
 */
class FileSystemBrowserViewModel(
  application: Application,
  initialPath: String? = null,
) : BaseBrowserViewModel(application),
  KoinComponent {
  private val playbackStateRepository: PlaybackStateRepository by inject()
  private val browserPreferences: BrowserPreferences by inject()
  private val foldersPreferences: FoldersPreferences by inject()
  private val appearancePreferences: app.infinity.mpvz.preferences.AppearancePreferences by inject()

  // Special marker for "show storage volumes" mode
  // Similar to Fossify's root/home folder detection
  private val STORAGE_ROOTS_MARKER = "__STORAGE_ROOTS__"

  // Home directory - the top-most directory we can navigate to (set once on init)
  // This prevents navigation errors when the app opens to a specific storage volume
  private var homeDirectory: String? = null

  // Current directory path - corresponds to Fossify's currentPath
  // If initialPath is null, we'll determine it after checking storage volumes
  private val _currentPath = MutableStateFlow(initialPath ?: STORAGE_ROOTS_MARKER)
  val currentPath: StateFlow<String> = _currentPath.asStateFlow()

  // Unsorted items from filesystem scan - before sorting is applied
  // Similar to Fossify's items list before sorting
  private val _unsortedItems = MutableStateFlow<List<FileSystemItem>>(emptyList())

  // Sorted and filtered items ready for display
  // Similar to Fossify's final sorted items list
  private val _items = MutableStateFlow<List<FileSystemItem>>(emptyList())
  val items: StateFlow<List<FileSystemItem>> = _items.asStateFlow()

  // Video playback progress map - similar to Fossify's playback tracking
  private val _videoFilesWithPlayback = MutableStateFlow<Map<Long, Float>>(emptyMap())
  val videoFilesWithPlayback: StateFlow<Map<Long, Float>> = _videoFilesWithPlayback.asStateFlow()

  // Set of videos that should show the NEW label in tree view
  private val _newVideoIds = MutableStateFlow<Set<Long>>(emptySet())
  val newVideoIds: StateFlow<Set<Long>> = _newVideoIds.asStateFlow()

  private val _watchedVideoIds = MutableStateFlow<Set<Long>>(emptySet())
  val watchedVideoIds: StateFlow<Set<Long>> = _watchedVideoIds.asStateFlow()

  private val _searchVideoFilesWithPlayback = MutableStateFlow<Map<Long, Float>>(emptyMap())
  val searchVideoFilesWithPlayback: StateFlow<Map<Long, Float>> = _searchVideoFilesWithPlayback.asStateFlow()

  private val _searchNewVideoIds = MutableStateFlow<Set<Long>>(emptySet())
  val searchNewVideoIds: StateFlow<Set<Long>> = _searchNewVideoIds.asStateFlow()

  private val _searchWatchedVideoIds = MutableStateFlow<Set<Long>>(emptySet())
  val searchWatchedVideoIds: StateFlow<Set<Long>> = _searchWatchedVideoIds.asStateFlow()

  private val _searchItems = MutableStateFlow<List<FileSystemItem>>(emptyList())
  private val searchPlaybackRefreshOwner = SearchPlaybackRefreshOwner()
  private var searchPlaybackJob: Job? = null
  private val loadDirectoryLock = Any()
  private var loadDirectoryJob: Job? = null

  private data class PlaybackDisplayState(
    val progressByVideoId: Map<Long, Float>,
    val newVideoIds: Set<Long>,
    val watchedVideoIds: Set<Long>,
  )

  // Loading state - similar to Fossify's showProgressBar/hideProgressBar
  private val _isLoading = MutableStateFlow(false)
  val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

  // Error state for displaying error messages
  private val _error = MutableStateFlow<String?>(null)
  val error: StateFlow<String?> = _error.asStateFlow()

  // Breadcrumb components for navigation - similar to Fossify's Breadcrumbs
  private val _breadcrumbs = MutableStateFlow<List<PathComponent>>(emptyList())
  val breadcrumbs: StateFlow<List<PathComponent>> = _breadcrumbs.asStateFlow()

  // Whether we're at the home directory (top-most allowed directory)
  // Similar to Fossify's check for home folder or root
  val isAtRoot: StateFlow<Boolean> =
    MutableStateFlow(initialPath == null).apply {
      viewModelScope.launch {
        _currentPath.collect { path ->
          value = path == STORAGE_ROOTS_MARKER || path == homeDirectory
        }
      }
    }

  // Track if items were deleted/moved leaving folder empty
  private val _itemsWereDeletedOrMoved = MutableStateFlow(false)
  val itemsWereDeletedOrMoved: StateFlow<Boolean> = _itemsWereDeletedOrMoved.asStateFlow()

  // Track previous item count per path to detect if folder became empty
  private val itemCountByPath = mutableMapOf<String, Int>()

  companion object {
    private const val TAG = "FileSystemBrowserVM"

    fun factory(
      application: Application,
      initialPath: String? = null,
    ) = object : ViewModelProvider.Factory {
      @Suppress("UNCHECKED_CAST")
      override fun <T : ViewModel> create(modelClass: Class<T>): T =
        FileSystemBrowserViewModel(application, initialPath) as T
    }
  }

  init {
    // If no initial path was specified, check storage volumes and navigate accordingly
    if (initialPath == null) {
      viewModelScope.launch(Dispatchers.IO) {
        val roots = MediaFileRepository.getStorageRoots(getApplication())
        if (roots.size == 1) {
          // Only one storage volume, navigate directly to it and set as home
          val singleRoot = roots.first()
          homeDirectory = singleRoot.path
          Log.d(TAG, "Single storage volume found, setting as home: ${singleRoot.path}")
          _currentPath.value = singleRoot.path
        } else {
          // Multiple roots - home is the storage roots view
          homeDirectory = null
        }
        // If multiple roots or none, stay at STORAGE_ROOTS_MARKER
        loadCurrentDirectory()
      }
    } else {
      // Specific path provided - set it as home directory
      homeDirectory = initialPath
      Log.d(TAG, "Initial path provided, setting as home: $initialPath")
      // Load initial directory - similar to Fossify's openPath() in onCreate
      loadCurrentDirectory()
    }

    // Refresh on global media library changes
    // Similar to Fossify's media scan completion listener
    viewModelScope.launch(Dispatchers.IO) {
      MediaLibraryEvents.changes.collectLatest {
        MediaFileRepository.invalidateTreeCache()
        loadCurrentDirectory()
        refreshSearchPlaybackState()
      }
    }

    viewModelScope.launch(Dispatchers.IO) {
      PlaybackStateEvents.changes.collectLatest {
        if (_unsortedItems.value.isNotEmpty()) {
          applyPlaybackState(_unsortedItems.value)
        }
        refreshSearchPlaybackState()
      }
    }

    // Apply sorting whenever items or sort preferences change
    // Based on Fossify's ChangeSortingDialog callback and sorting logic
    viewModelScope.launch {
      combine(
        _unsortedItems,
        browserPreferences.folderSortType.changes(),
        browserPreferences.folderSortOrder.changes(),
      ) { items, sortType, sortOrder ->
        // Sort using the same logic as Fossify's FileDirItem.sort()
        SortUtils.sortFileSystemItems(items, sortType, sortOrder)
      }.collectLatest { sortedItems ->
        _items.value = sortedItems
        Log.d(TAG, "Items sorted: ${sortedItems.size} items")
      }
    }

    // Recalculate NEW badges when the appearance preference changes.
    viewModelScope.launch {
      combine(
        appearancePreferences.showUnplayedOldVideoLabel.changes(),
        appearancePreferences.unplayedOldVideoDays.changes(),
        browserPreferences.watchedThreshold.changes(),
      ) { _, _, _ ->
        Unit
      }.drop(1)
        .collectLatest {
          loadCurrentDirectory()
          refreshSearchPlaybackState()
        }
    }

    // The cached media topology is reusable; only the visible flatten depth changes.
    viewModelScope.launch {
      browserPreferences.treeFlattenDepth
        .changes()
        .drop(1)
        .collectLatest { loadCurrentDirectory() }
    }

    // Ignored folders apply to the tree view too, so reload when either blacklist changes.
    viewModelScope.launch(Dispatchers.IO) {
      combine(
        foldersPreferences.blacklistedFolders.changes(),
        foldersPreferences.blacklistedAudioFolders.changes(),
      ) { _, _ -> Unit }
        .drop(1)
        .collectLatest {
          MediaFileRepository.invalidateTreeCache()
          loadCurrentDirectory()
        }
    }
  }

  /**
   * Refresh current directory
   * Equivalent to Fossify's refreshFragment() callback
   */
  override fun refresh() {
    Log.d(TAG, "Hard refreshing current directory: ${_currentPath.value}")

    // Set loading state
    _isLoading.value = true
    viewModelScope.launch(Dispatchers.IO) {
      // Clear all caches to force fresh data from filesystem
      MediaFileRepository.clearCache()
      FolderViewScanner.clearCache()
      TreeViewScanner.clearCache()

      // Trigger media scan to ensure MediaStore is up-to-date
      triggerMediaScan()

      loadCurrentDirectory(forceFileSystemCheck = true)
    }
  }

  /**
   * Trigger a media scan for the current directory
   */
  private fun triggerMediaScan() {
    try {
      val path = _currentPath.value

      // Skip if we're at storage roots marker
      if (path == STORAGE_ROOTS_MARKER) {
        return
      }

      val folder = File(path)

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
          ) { scanPath, uri ->
            Log.d(TAG, "Media scan completed for: $scanPath -> $uri")
          }

          Log.d(TAG, "Triggered media scan for ${filePaths.size} files in: $path")
        } else {
          Log.d(TAG, "No video files found in folder: $path")
        }
      } else {
        // Fallback to scanning external storage root
        val externalStorage = android.os.Environment.getExternalStorageDirectory()
        android.media.MediaScannerConnection.scanFile(
          getApplication(),
          arrayOf(externalStorage.absolutePath),
          null,
        ) { scanPath, uri ->
          Log.d(TAG, "Media scan completed for: $scanPath -> $uri")
        }
        Log.d(TAG, "Triggered media scan for: ${externalStorage.absolutePath}")
      }
    } catch (e: Exception) {
      Log.e(TAG, "Failed to trigger media scan", e)
    }
  }

  /**
   * Set flag indicating items were deleted or moved
   */
  fun setItemsWereDeletedOrMoved() {
    _itemsWereDeletedOrMoved.value = true
  }

  /**
   * Delete folders (and their contents)
   * Based on Fossify's deleteFiles() logic with folder support
   */
  suspend fun deleteFolders(folders: List<FileSystemItem.Folder>): Pair<Int, Int> {
    var successCount = 0
    var failureCount = 0
    var deletedAnyFile = false
    val deletedPaths = mutableListOf<Pair<String, Long>>()
    val deleteAll = browserPreferences.deleteFolderAllContents.get()
    val includeAudio = browserPreferences.includeAudioBrowser.get()

    Log.d(TAG, "Deleting ${folders.size} folders (deleteAll=$deleteAll, includeAudio=$includeAudio)")

    folders.forEach { folder ->
      try {
        val dir = File(folder.path)
        if (!dir.exists()) {
          failureCount++
          Log.w(TAG, "Folder does not exist: ${folder.path}")
          return@forEach
        }

        if (deleteAll) {
          val mediaPaths =
            dir.walkTopDown()
              .filter { file ->
                file.isFile &&
                  (file.extension.lowercase() in FileTypeUtils.VIDEO_EXTENSIONS ||
                    file.extension.lowercase() in FileTypeUtils.AUDIO_EXTENSIONS ||
                    FileTypeUtils.isVcdDatFile(file))
              }.map { it.absolutePath }
              .toList()
          val deletedAt = System.currentTimeMillis()
          if (dir.deleteRecursively()) {
            successCount++
            deletedAnyFile = true
            Log.d(TAG, "Successfully deleted folder (all contents): ${folder.path}")
          } else {
            failureCount++
            Log.w(TAG, "Failed to delete folder: ${folder.path}")
          }
          deletedPaths += mediaPaths
            .filter { path -> !File(path).exists() }
            .map { path -> path to deletedAt }
        } else {
          var deletedAny = false
          var deleteFailed = false
          dir.listFiles()?.forEach { file ->
            if (file.isFile) {
              val ext = file.extension.lowercase()
              // DAT files are sniffed only as a scan/playback hint. Do not unlink them in the
              // media-only folder action: a header match does not prove the file is playable
              // video, and the setting promises to remove only audio/video files.
              val isVideo = ext in FileTypeUtils.VIDEO_EXTENSIONS
              val isAudio = includeAudio && ext in FileTypeUtils.AUDIO_EXTENSIONS
              if (isVideo || isAudio) {
                val deletedAt = System.currentTimeMillis()
                if (file.delete()) {
                  deletedAny = true
                  deletedAnyFile = true
                  deletedPaths += file.absolutePath to deletedAt
                } else {
                  deleteFailed = true
                }
              }
            }
          }
          // Remove empty subdirectories
          dir.listFiles()?.forEach { file ->
            if (file.isDirectory) file.delete()
          }
          if (deleteFailed) {
            failureCount++
            Log.w(TAG, "Failed to delete all media files from folder: ${folder.path}")
          } else if (deletedAny) {
            successCount++
            Log.d(TAG, "Deleted media files from folder: ${folder.path}")
          } else {
            failureCount++
            Log.w(TAG, "No media files found in folder: ${folder.path}")
          }
        }
      } catch (e: Exception) {
        Log.e(TAG, "Exception deleting folder: ${folder.path}", e)
        failureCount++
      }
    }

    // Wrap cleanup and notification in one outer non-cancellable scope so cancellation while
    // returning from the IO dispatcher cannot skip the deletion notification. Keep cleanup on IO.
    withContext(NonCancellable) {
      if (deletedPaths.isNotEmpty()) {
        withContext(Dispatchers.IO) {
          deletedPaths.forEach { (path, deletedAt) ->
            // Keep state saved after this delete started; a replacement file at the same path may
            // already own a fresh resume row by the time this coroutine runs.
            RecentlyPlayedOps.onVideoDeleted(path, deletedAt)
            PlaybackStateOps.onVideoDeleted(path, deletedAt)
          }
        }
      }

      if (successCount > 0 || deletedAnyFile) {
        _itemsWereDeletedOrMoved.value = true
        MediaLibraryEvents.notifyChanged()
      }
    }

    Log.d(TAG, "Folder deletion complete: $successCount success, $failureCount failed")
    return Pair(successCount, failureCount)
  }

  /**
   * Delete videos - delegates to base class implementation
   * Similar to Fossify's deleteFiles() for individual files
   */
  override suspend fun deleteVideos(videos: List<Video>): Pair<Int, Int> {
    Log.d(TAG, "Deleting ${videos.size} videos")
    val result = super.deleteVideos(videos)

    // Set flag if any deletions were successful
    if (result.first > 0) {
      _itemsWereDeletedOrMoved.value = true
    }

    return result
  }

  /**
   * Rename a video file - delegates to base class implementation
   * Based on Fossify's RenameDialog and file renaming logic
   */
  override suspend fun renameVideo(
    video: Video,
    newDisplayName: String,
  ): Result<Unit> {
    Log.d(TAG, "Renaming video ${video.displayName} to $newDisplayName")
    return super.renameVideo(video, newDisplayName)
  }

  suspend fun renameFolder(
    folder: FileSystemItem.Folder,
    newName: String,
  ): Boolean {
    val ok = StorageOps.renameFolder(getApplication(), folder.path, newName)
    if (ok) {
      setItemsWereDeletedOrMoved()
    }
    return ok
  }

  /**
   * Probes the entries of the open ZIP folder on a background thread and re-emits the list with
   * their duration and resolution. The first scan stays cheap so a large archive opens instantly.
   */
  private fun loadZipEntryMetadata(path: String) {
    viewModelScope.launch(Dispatchers.IO) {
      val enriched =
        ZipArchiveMedia
          .scan(getApplication(), path, includeAudio = false, withMetadata = true)
          .getOrNull()
          ?: return@launch
      val probed = enriched.filterIsInstance<FileSystemItem.VideoFile>().associateBy { it.path }
      if (probed.isEmpty()) return@launch
      withContext(Dispatchers.Main) {
        // The user may have left the archive while the probe ran.
        if (_currentPath.value != path || _isLoading.value) return@withContext
        val updated =
          _unsortedItems.value.map { item ->
            if (item is FileSystemItem.VideoFile) probed[item.path] ?: item else item
          }
        _unsortedItems.value = updated
        applyPlaybackState(updated)
      }
    }
  }

  /**
   * Load current directory contents
   * Main loading logic based on Fossify's getItems() and getRegularItemsOf()
   */
  private fun zipFolderItems(
    context: android.content.Context,
    directory: String,
  ): List<FileSystemItem> {
    val folder = File(directory)
    if (!folder.isDirectory) return emptyList()
    return folder
      .listFiles()
      ?.filter { it.isFile && it.name.lowercase().let { name -> name.endsWith(".zip") || name.endsWith(".cbz") } }
      ?.mapNotNull { file ->
        val virtualPath = ZipArchiveMedia.browserPath(file.absolutePath)
        val count = ZipArchiveMedia.scan(context, virtualPath, includeAudio = false).getOrNull()?.size ?: 0
        if (count <= 0) return@mapNotNull null
        FileSystemItem.Folder(
          name = file.name,
          path = virtualPath,
          lastModified = file.lastModified(),
          videoCount = count,
          totalSize = file.length(),
        )
      }
      ?: emptyList()
  }

  private fun loadCurrentDirectory(forceFileSystemCheck: Boolean = false) {
    synchronized(loadDirectoryLock) {
      val path = _currentPath.value
      loadDirectoryJob?.cancel()
      val job = viewModelScope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
      val stillCurrent = synchronized(loadDirectoryLock) {
        if (loadDirectoryJob === coroutineContext[Job]) {
          _isLoading.value = true
          _error.value = null
          true
        } else {
          false
        }
      }
      if (!stillCurrent) return@launch
      // Don't reset the flag here - let navigation handle it

      try {
        // Special case: Show storage roots at the special marker
        // Similar to Fossify's StoragePickerDialog logic
        if (path == STORAGE_ROOTS_MARKER) {
          Log.d(TAG, "Loading storage roots")
          val blacklistedFolders = foldersPreferences.blacklistedFolders.get()
          val roots =
            MediaFileRepository
              .getStorageRoots(getApplication(), forceFileSystemCheck)
              .filterNot { FolderBlacklistMatcher.isBlacklisted(it.path, blacklistedFolders) }
          currentCoroutineContext().ensureActive()
          if (_currentPath.value != path) return@launch
          _breadcrumbs.value = emptyList()
          _unsortedItems.value = roots
          _videoFilesWithPlayback.value = emptyMap()
          _newVideoIds.value = emptySet()
          _watchedVideoIds.value = emptySet()
          Log.d(TAG, "Loaded ${roots.size} storage roots")
        } else {
          // Update breadcrumbs for real paths
          // Similar to Fossify's Breadcrumbs.setBreadcrumb()
          _breadcrumbs.value =
            if (ZipArchiveMedia.isBrowserPath(path)) {
              // Inside a ZIP the real path is a virtual one, so the bar shows archive name + folders.
              ZipArchiveMedia.breadcrumbs(getApplication(), path)
            } else {
              MediaFileRepository.getPathComponents(path)
            }
          Log.d(TAG, "Breadcrumbs updated: ${_breadcrumbs.value.size} components")

          // Get hidden files preference
          // Scan directory - equivalent to Fossify's getRegularItemsOf()
          // Always show only videos (showAllFileTypes = false)
          // A ZIP browser path has to be checked against the folder that contains the archive.
          // Without this, an ignored directory could still open its archives and append ZIP rows.
          val containingFolderPath =
            if (ZipArchiveMedia.isBrowserPath(path)) {
              ZipArchiveMedia.parseBrowserPath(path)?.archivePath?.let { archivePath ->
                File(archivePath).parent
              }
            } else {
              path
            }
          val directoryBlacklisted =
            containingFolderPath != null &&
              FolderBlacklistMatcher.isBlacklisted(
                containingFolderPath,
                foldersPreferences.blacklistedFolders.get(),
              )
          val directoryScan =
            if (directoryBlacklisted) {
              Result.success(emptyList())
            } else if (ZipArchiveMedia.isBrowserPath(path)) {
              // A ZIP opens as a folder of its own entries instead of being added to playlists.
              ZipArchiveMedia.scan(getApplication(), path, includeAudio = false)
            } else {
              MediaFileRepository
                .scanDirectory(
                  getApplication(),
                  path,
                  showAllFileTypes = false,
                  useFastCount = true,
                  forceFileSystemCheck = forceFileSystemCheck,
                ).map { items -> items + zipFolderItems(getApplication(), path) }
            }
          currentCoroutineContext().ensureActive()
          if (_currentPath.value != path) return@launch
          directoryScan.onSuccess { items ->
              // Get previous count for this path
              val previousCount = itemCountByPath[path] ?: 0

              // Check if folder became empty after having items
              if (previousCount > 0 && items.isEmpty()) {
                _itemsWereDeletedOrMoved.value = true
                Log.d(TAG, "Folder became empty (had $previousCount items before)")
              } else if (items.isNotEmpty()) {
                // Reset flag if folder now has items
                _itemsWereDeletedOrMoved.value = false
              }

              // Update count for this path
              itemCountByPath[path] = items.size

              _unsortedItems.value = items

              val folderCount = items.filterIsInstance<FileSystemItem.Folder>().size
              val videoCount = items.filterIsInstance<FileSystemItem.VideoFile>().size
              Log.d(TAG, "Loaded directory: $path with $folderCount folders, $videoCount videos")

              // Enrich videos with metadata if chips are enabled
              val enrichedItems =
                if (MetadataRetrieval.isVideoMetadataNeeded(browserPreferences)) {
                  Log.d(TAG, "Metadata chips enabled, enriching $videoCount videos")
                  val videoFiles = items.filterIsInstance<FileSystemItem.VideoFile>()
                  val videos = videoFiles.map { it.video }
                  val enrichedVideos =
                    MetadataRetrieval.enrichVideosIfNeeded(
                      context = getApplication(),
                      videos = videos,
                      browserPreferences = browserPreferences,
                      metadataCache = metadataCache,
                    )

                  // Replace videos in items with enriched versions
                  val enrichedVideoMap = enrichedVideos.associateBy { it.id }
                  items.map { item ->
                    when (item) {
                      is FileSystemItem.VideoFile -> {
                        val enrichedVideo = enrichedVideoMap[item.video.id]
                        if (enrichedVideo != null) {
                          item.copy(video = enrichedVideo)
                        } else {
                          item
                        }
                      }
                      else -> item
                    }
                  }
                } else {
                  items
                }

              currentCoroutineContext().ensureActive()
              if (_currentPath.value != path) return@launch
              _unsortedItems.value = enrichedItems

              // Load playback info and NEW-state data for videos in the current tree view.
              applyPlaybackState(enrichedItems)

              if (!directoryBlacklisted && ZipArchiveMedia.isBrowserPath(path)) {
                // Cached entries already carry duration from scan(); the rest are probed here so the
                // folder opens instantly and fills its durations in a moment later.
                loadZipEntryMetadata(path)
              }
            }.onFailure { error ->
              _error.value = error.message
              _unsortedItems.value = emptyList()
              _videoFilesWithPlayback.value = emptyMap()
              _newVideoIds.value = emptySet()
              _watchedVideoIds.value = emptySet()
              Log.e(TAG, "Error loading directory: $path", error)
            }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        _error.value = e.message
        _unsortedItems.value = emptyList()
        _videoFilesWithPlayback.value = emptyMap()
        _newVideoIds.value = emptySet()
        _watchedVideoIds.value = emptySet()
        Log.e(TAG, "Exception loading directory", e)
      } finally {
        synchronized(loadDirectoryLock) {
          if (loadDirectoryJob === coroutineContext[Job]) {
            _isLoading.value = false
          }
        }
      }
      }
      loadDirectoryJob = job
      job.start()
    }
  }

  /**
   * Load playback progress information for video files
   * Based on playback state tracking (not directly in Fossify, but similar pattern)
   */
  private suspend fun applyPlaybackState(items: List<FileSystemItem>) {
    val state = calculatePlaybackDisplayState(items)
    _videoFilesWithPlayback.value = state.progressByVideoId
    _newVideoIds.value = state.newVideoIds
    _watchedVideoIds.value = state.watchedVideoIds
    Log.d(TAG, "Loaded playback info for ${state.progressByVideoId.size} videos with progress")
  }

  fun updateSearchPlaybackState(items: List<FileSystemItem>) {
    synchronized(searchPlaybackRefreshOwner) {
      _searchItems.value = items
    }
    refreshSearchPlaybackState()
  }

  private fun refreshSearchPlaybackState() {
    val request = synchronized(searchPlaybackRefreshOwner) {
      val items = _searchItems.value
      val generation = searchPlaybackRefreshOwner.begin()
      searchPlaybackJob?.cancel()
      searchPlaybackJob = null
      if (items.isEmpty()) {
        _searchVideoFilesWithPlayback.value = emptyMap()
        _searchNewVideoIds.value = emptySet()
        _searchWatchedVideoIds.value = emptySet()
        null
      } else {
        items to generation
      }
    }

    val (items, generation) = request ?: return
    val job = viewModelScope.launch(Dispatchers.IO) {
      val state = calculatePlaybackDisplayState(items)
      val coroutineContext = currentCoroutineContext()
      coroutineContext.ensureActive()
      synchronized(searchPlaybackRefreshOwner) {
        coroutineContext.ensureActive()
        if (_searchItems.value != items) return@synchronized
        searchPlaybackRefreshOwner.publishIfCurrent(generation) {
          _searchVideoFilesWithPlayback.value = state.progressByVideoId
          _searchNewVideoIds.value = state.newVideoIds
          _searchWatchedVideoIds.value = state.watchedVideoIds
        }
      }
    }
    synchronized(searchPlaybackRefreshOwner) {
      if (searchPlaybackRefreshOwner.isCurrent(generation)) searchPlaybackJob = job else job.cancel()
    }
  }

  private suspend fun calculatePlaybackDisplayState(items: List<FileSystemItem>): PlaybackDisplayState {
    val videoFiles = items.filterIsInstance<FileSystemItem.VideoFile>()
    if (videoFiles.isEmpty()) return PlaybackDisplayState(emptyMap(), emptySet(), emptySet())

    val playbackStates = playbackStateRepository.getAllPlaybackStates().associateBy { it.mediaTitle }
    val folderOverrides = FolderWatchedOverrides.load(getApplication())
    val playbackMap = mutableMapOf<Long, Float>()
    val newIds = mutableSetOf<Long>()
    val watchedIds = mutableSetOf<Long>()
    val currentTime = System.currentTimeMillis()
    val showNewLabels = appearancePreferences.showUnplayedOldVideoLabel.get()
    val newLabelDays = appearancePreferences.unplayedOldVideoDays.get()
    val watchedThreshold = browserPreferences.watchedThreshold.get()

    videoFiles.forEach { videoFile ->
      val video = videoFile.video
      val manualOverride = explicitVideoWatchedOverride(getApplication(), video.path)
      val manualMark = explicitVideoMark(getApplication(), video.path)
      val folderOverride =
        FolderWatchedOverrides.folderPathOf(video.path)?.let { folderPath ->
          FolderWatchedOverrides.resolve(folderOverrides, folderPath)
        }
      val videoState =
        buildVideoWithPlaybackInfo(
          video = video,
          playbackState = videoPlaybackIdentifiers(video).firstNotNullOfOrNull(playbackStates::get),
          currentTimeMillis = currentTime,
          newLabelDays = newLabelDays,
          watchedThreshold = watchedThreshold,
          folderMarkedUnwatched = folderOverride == false,
          folderMarkedWatched = folderOverride == true,
          explicitlyMarkedUnwatched = manualOverride == false,
          explicitlyMarkedWatched = manualOverride == true,
          explicitlyMarkedNotNew = manualMark == ExplicitVideoMark.NotNew,
          forgotten = manualMark == ExplicitVideoMark.Forgotten,
        )

      videoState.progressPercentage?.let { playbackMap[video.id] = it }
      if (videoState.isWatched) watchedIds += video.id
      if (showNewLabels && videoState.isOldAndUnplayed) newIds += video.id
    }

    return PlaybackDisplayState(playbackMap, newIds, watchedIds)
  }

  fun setWatched(video: Video, watched: Boolean) {
    _videoFilesWithPlayback.value = _videoFilesWithPlayback.value - video.id
    _newVideoIds.value =
      if (watched) _newVideoIds.value - video.id else _newVideoIds.value + video.id
    _watchedVideoIds.value =
      if (watched) _watchedVideoIds.value + video.id else _watchedVideoIds.value - video.id
    viewModelScope.launch(Dispatchers.IO) {
      setExplicitVideoWatchedOverride(getApplication(), video.path, watched)
      val durationSeconds = (video.duration / 1000L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
      val identifiers =
        linkedSetOf<String>().apply {
          addAll(PlaybackIdentity.localPathAliases(video.path))
          add(PlaybackIdentity.forUri(video.uri.toString()))
          add(video.path)
          add(video.displayName)
        }
      val existing = playbackStateRepository.getAllPlaybackStates().firstNotNullOfOrNull { state ->
        if (state.mediaTitle in identifiers) state else null
      }
      playbackStateRepository.upsert(
        (existing ?: app.infinity.mpvz.database.entities.PlaybackStateEntity(
          mediaTitle = PlaybackIdentity.forLocalPath(video.path),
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
          mediaTitle = PlaybackIdentity.forLocalPath(video.path),
          lastPosition = 0,
          timeRemaining = if (watched) 0 else durationSeconds,
          hasBeenWatched = watched,
        ),
      )
      PlaybackStateEvents.notifyChanged(PlaybackIdentity.forLocalPath(video.path))
      MediaLibraryEvents.notifyChanged()
    }
  }
}
