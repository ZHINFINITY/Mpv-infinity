/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.repository

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import app.infinity.mpvz.database.MpvInfinityDatabase
import app.infinity.mpvz.domain.browser.FileSystemItem
import app.infinity.mpvz.domain.browser.PathComponent
import app.infinity.mpvz.domain.media.model.Video
import app.infinity.mpvz.domain.media.model.VideoFolder
import app.infinity.mpvz.domain.playbackstate.repository.PlaybackStateRepository
import app.infinity.mpvz.preferences.AppearancePreferences
import app.infinity.mpvz.preferences.BrowserPreferences
import app.infinity.mpvz.preferences.FoldersPreferences
import app.infinity.mpvz.utils.media.MediaInfoOps
import app.infinity.mpvz.utils.media.VideoResolutionFormatter
import app.infinity.mpvz.utils.storage.FileTypeUtils
import app.infinity.mpvz.utils.storage.FolderViewScanner
import app.infinity.mpvz.utils.storage.HiddenVerificationPhase
import app.infinity.mpvz.utils.storage.MediaScanOptions
import app.infinity.mpvz.utils.storage.StorageVolumeUtils
import app.infinity.mpvz.utils.storage.TreeViewScanner
import app.infinity.mpvz.utils.storage.VideoFolderScanResult
import app.infinity.mpvz.utils.storage.VideoScanUtils
import app.infinity.mpvz.utils.storage.mediaPathKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.io.File
import java.util.Locale
import kotlin.math.log10
import kotlin.math.pow

/**
 * Unified repository for ALL media file operations
 * Consolidates FileSystemRepository, VideoRepository functionality
 *
 * This repository handles:
 * - Video folder discovery (album view)
 * - File system browsing (tree view)
 * - Video file listing
 * - Metadata extraction
 * - Path operations
 * - Storage volume detection
 */
object MediaFileRepository : KoinComponent {
  private const val TAG = "MediaFileRepository"
  private val foldersPreferences: FoldersPreferences by inject()
  private val appearancePreferences: AppearancePreferences by inject()
  private val browserPreferences: BrowserPreferences by inject()
  private val playbackStateRepository: PlaybackStateRepository by inject()
  private val database: MpvInfinityDatabase by inject()

  private fun currentScanOptions(includeAudioOverride: Boolean? = null): MediaScanOptions =
    MediaScanOptions(
      includeNoMediaFolders = foldersPreferences.includeNoMediaFolders.get(),
      hiddenFolderMarkerNames = foldersPreferences.hiddenFolderMarkerNames.get(),
      includeAudio = includeAudioOverride ?: browserPreferences.includeAudioBrowser.get(),
      minimumAudioDurationSeconds = browserPreferences.minimumAudioDurationSeconds.get(),
    )

  fun currentRootDiscoveryCacheKey(): String = currentScanOptions().rootDiscoveryCacheKey

  private suspend fun getTreeViewNewBadgeParams(): Triple<Boolean, Int, Set<String>> {
    val showNewLabels = appearancePreferences.showUnplayedOldVideoLabel.get()
    val thresholdDays = appearancePreferences.unplayedOldVideoDays.get()
    val playedMediaTitles =
      if (showNewLabels) {
        playbackStateRepository
          .getAllPlaybackStates()
          // Only treat a video as "played" (and drop its NEW badge) once it has
          // actually been watched to the threshold. Threshold 0 keeps the badge.
          .filter { it.hasBeenWatched }
          .mapTo(mutableSetOf()) { it.mediaTitle }
      } else {
        emptySet()
      }

    return Triple(showNewLabels, thresholdDays, playedMediaTitles)
  }

  /**
   * Clears all caches
   * Call this when media library changes are detected or when forcing a hard refresh
   */
  fun clearCache() {
    Log.d(TAG, "Clearing all caches (FolderViewScanner + TreeViewScanner)")
    FolderViewScanner.clearCache()
    TreeViewScanner.clearCache()
  }

  /** Invalidates only the album MediaStore snapshot, preserving tree and filesystem indexes. */
  fun invalidateFolderCache() {
    FolderViewScanner.clearCache()
  }

  fun invalidateTreeCache() {
    TreeViewScanner.clearCache()
  }

  // =============================================================================
  // FOLDER OPERATIONS (Album View)
  // =============================================================================

  /**
   * Scans all storage volumes to find all folders containing videos
   */
  suspend fun getAllVideoFolders(
    context: Context,
    forceFileSystemCheck: Boolean = false,
    includeAudioOverride: Boolean? = null,
  ): List<VideoFolder> =
    withContext(Dispatchers.IO) {
      try {
        val mediaStoreFolders =
          FolderViewScanner.getAllVideoFolders(
            context,
            currentScanOptions(includeAudioOverride),
            forceFileSystemCheck,
          )
        val indexedFolders =
          FolderViewScanner.getIndexedNoMediaFolders(
            currentScanOptions(includeAudioOverride),
            database.directoryScanDao(),
          )
        (mediaStoreFolders + indexedFolders)
          .distinctBy { it.path.lowercase(Locale.ROOT) }
          .sortedBy { it.name.lowercase(Locale.getDefault()) }
      } catch (e: Exception) {
        Log.e(TAG, "Error scanning for video folders", e)
        emptyList()
      }
    }

  /** Fast MediaStore-only phase. Hidden folders arrive through the incremental flow below. */
  suspend fun getAllVideoFoldersFast(
    context: Context,
    onProgress: ((Int) -> Unit)? = null,
    forceFileSystemCheck: Boolean = false,
    includeAudioOverride: Boolean? = null,
  ): List<VideoFolder> =
    withContext(Dispatchers.IO) {
      FolderViewScanner
        .getAllVideoFolders(
          context = context,
          options = currentScanOptions(includeAudioOverride),
          forceFileSystemCheck = forceFileSystemCheck,
        ).also { onProgress?.invoke(it.size) }
    }

  /**
   * Result variant that carries whether the MediaStore reads completed, so refresh paths do not
   * treat an incomplete folder list as a verified snapshot.
   */
  suspend fun getAllVideoFoldersFastResult(
    context: Context,
    onProgress: ((Int) -> Unit)? = null,
    forceFileSystemCheck: Boolean = false,
    includeAudioOverride: Boolean? = null,
  ): Result<FolderViewScanner.FolderScanResult> =
    withContext(Dispatchers.IO) {
      try {
        Result.success(
          FolderViewScanner
            .getAllVideoFoldersScan(
              context = context,
              options = currentScanOptions(includeAudioOverride),
              forceFileSystemCheck = forceFileSystemCheck,
            ).also { onProgress?.invoke(it.folders.size) },
        )
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "Error scanning video folders", e)
        Result.failure(e)
      }
    }

  suspend fun getIndexedNoMediaFolders(): List<VideoFolder> =
    FolderViewScanner.getIndexedNoMediaFolders(currentScanOptions(), database.directoryScanDao())

  /**
   * Scans MediaStore for all audio (music) files and groups them by parent folder.
   * Powers the dedicated Music tab so audio is kept separate from the video browser.
   */
  suspend fun getAllAudioFolders(
    context: Context,
    minimumAudioDurationSeconds: Int = 0,
  ): List<VideoFolder> =
    getAllAudioFoldersScan(context, minimumAudioDurationSeconds).folders

  /**
   * Scan variant carrying whether the MediaStore audio read completed, so refresh waiters do not
   * certify a partial or failed audio read. Partial rows are still returned and published.
   */
  suspend fun getAllAudioFoldersScan(
    context: Context,
    minimumAudioDurationSeconds: Int = 0,
  ): FolderViewScanner.FolderScanResult =
    withContext(Dispatchers.IO) {
      val aggregates = linkedMapOf<String, AudioFolderAggregate>()
      var providerReadSucceeded = true
      try {
        val projection =
          arrayOf(
            MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATE_MODIFIED,
          )
        val cursor =
          context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection,
            null,
            null,
            null,
          )
        if (cursor == null) {
          Log.e(TAG, "MediaStore audio folder scan returned null cursor")
          providerReadSucceeded = false
        } else {
          cursor.use { cursor ->
            val dataColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
            val sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
            val durationColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val dateColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED)
            while (cursor.moveToNext()) {
              val path = cursor.getString(dataColumn)
              val file = File(path)
              if (!file.exists()) continue
              val durationMs = cursor.getLong(durationColumn)
              if (minimumAudioDurationSeconds > 0 && durationMs / 1000 < minimumAudioDurationSeconds) continue
              val parentPath = file.parent ?: continue
              val key = normalizeAudioFolderKey(parentPath)
              val aggregate = aggregates.getOrPut(key) { AudioFolderAggregate(path = parentPath) }
              aggregate.size += cursor.getLong(sizeColumn)
              aggregate.duration += durationMs
              aggregate.lastModified = maxOf(aggregate.lastModified, cursor.getLong(dateColumn))
              aggregate.count += 1
            }
          }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "Error scanning for audio folders", e)
        providerReadSucceeded = false
      }
      val folders =
        aggregates.values
          .map { agg ->
            VideoFolder(
              bucketId = agg.path,
              name = leafName(agg.path),
              path = agg.path,
              videoCount = agg.count,
              totalSize = agg.size,
              totalDuration = agg.duration,
              lastModified = agg.lastModified,
            )
          }.sortedBy { it.name.lowercase(Locale.getDefault()) }
      FolderViewScanner.FolderScanResult(folders, providerReadSucceeded)
    }

  /**
   * Searches MediaStore audio by title/artist/album/display name for the Music tab search.
   */
  suspend fun searchAudio(
    context: Context,
    query: String,
    limit: Int = 50,
  ): List<Video> =
    withContext(Dispatchers.IO) {
      val results = mutableListOf<Video>()
      try {
        val like = "%${query.trim()}%"
        val selection =
          "${MediaStore.Audio.Media.TITLE} LIKE ? OR " +
            "${MediaStore.Audio.Media.ARTIST} LIKE ? OR " +
            "${MediaStore.Audio.Media.ALBUM} LIKE ? OR " +
            "${MediaStore.Audio.Media.DISPLAY_NAME} LIKE ?"
        val projection =
          arrayOf(
            MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATE_MODIFIED,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
          )
        context.contentResolver
          .query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            arrayOf(like, like, like, like),
            "${MediaStore.Audio.Media.TITLE} ASC",
          )?.use { cursor ->
            val dataColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
            val titleColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val displayColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
            val sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
            val durationColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val dateColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED)
            var guard = 0
            while (cursor.moveToNext() && guard < limit) {
              guard++
              val path = cursor.getString(dataColumn)
              val file = File(path)
              if (!file.exists()) continue
              val durationMs = cursor.getLong(durationColumn)
              val title = cursor.getString(titleColumn) ?: file.nameWithoutExtension
              val displayName = cursor.getString(displayColumn) ?: file.name
              val folderPath = file.parent ?: ""
              val folderName = file.parentFile?.name ?: ""
              results +=
                Video(
                  id = path.hashCode().toLong(),
                  title = title,
                  displayName = displayName,
                  path = path,
                  uri = Uri.fromFile(file),
                  duration = durationMs,
                  durationFormatted = formatDuration(durationMs),
                  size = cursor.getLong(sizeColumn),
                  sizeFormatted = formatFileSize(cursor.getLong(sizeColumn)),
                  dateModified = cursor.getLong(dateColumn),
                  dateAdded = cursor.getLong(dateColumn),
                  mimeType = FileTypeUtils.getMimeTypeFromExtension(file.extension.lowercase()),
                  bucketId = folderPath,
                  bucketDisplayName = folderName,
                  width = 0,
                  height = 0,
                  fps = 0f,
                  resolution = "",
                  isAudio = true,
                )
            }
          }
      } catch (e: Exception) {
        Log.e(TAG, "Error searching audio", e)
      }
      results
    }

  private data class AudioFolderAggregate(
    val path: String,
    var size: Long = 0L,
    var duration: Long = 0L,
    var lastModified: Long = 0L,
    var count: Int = 0,
  )

  private fun normalizeAudioFolderKey(path: String): String =
    path.replace('\\', '/').trimEnd('/').lowercase(Locale.ROOT)

  private fun leafName(path: String): String =
    path.replace('\\', '/').trimEnd('/').substringAfterLast('/')

  fun scanNoMediaFoldersIncrementally(
    context: Context,
    forceDiscovery: Boolean = false,
    forceVerification: Boolean = false,
    requireVerifiedScan: Boolean = false,
    verificationToken: Long = 0L,
    onVerificationIncomplete: (String, String, HiddenVerificationPhase) -> Unit =
      { _, _, _ -> },
    onVerificationComplete: (String, HiddenVerificationPhase) -> Unit = { _, _ -> },
    onVerificationCleared: (String, HiddenVerificationPhase) -> Unit = { _, _ -> },
    onRootEvicted: (String, HiddenVerificationPhase) -> Unit = { _, _ -> },
    isVerificationIncomplete: (String, HiddenVerificationPhase) -> Boolean = { _, _ -> false },
    onVerificationPaused: () -> Unit = {},
    onDiscoveryStarted: (String) -> Unit = {},
    onDiscoveryIncomplete: () -> Unit = {},
  ): Flow<List<VideoFolder>> =
    FolderViewScanner.scanNoMediaFoldersIncrementally(
      context = context,
      options = currentScanOptions(),
      dao = database.directoryScanDao(),
      forceDiscovery = forceDiscovery,
      forceVerification = forceVerification,
      requireVerifiedScan = requireVerifiedScan,
      verificationToken = verificationToken,
      onVerificationIncomplete = onVerificationIncomplete,
      onVerificationComplete = onVerificationComplete,
      onVerificationCleared = onVerificationCleared,
      onRootEvicted = onRootEvicted,
      isVerificationIncomplete = isVerificationIncomplete,
      onVerificationPaused = onVerificationPaused,
      onDiscoveryStarted = onDiscoveryStarted,
      onDiscoveryIncomplete = onDiscoveryIncomplete,
    )

  /**
   * No-op enrichment - MediaStore already provides all metadata
   * Kept for backward compatibility
   */
  suspend fun enrichVideoFolders(
    context: Context,
    folders: List<VideoFolder>,
    onProgress: ((Int, Int) -> Unit)? = null,
  ): List<VideoFolder> = folders

  // =============================================================================
  // VIDEO FILE OPERATIONS
  // =============================================================================

  /**
   * Gets all videos in a specific folder
   * @param bucketId Folder path
   */
  suspend fun getVideosInFolder(
    context: Context,
    bucketId: String,
    forceFileSystemCheck: Boolean = false,
    includeAudioOverride: Boolean? = null,
  ): List<Video> =
    getVideosInFolderResult(
      context = context,
      bucketId = bucketId,
      forceFileSystemCheck = forceFileSystemCheck,
      includeAudioOverride = includeAudioOverride,
    ).getOrDefault(emptyList())

  /**
   * Like [getVideosInFolder], but keeps listing failures separate from a verified empty folder.
   */
  suspend fun getVideosInFolderResult(
    context: Context,
    bucketId: String,
    forceFileSystemCheck: Boolean = false,
    includeAudioOverride: Boolean? = null,
  ): Result<List<Video>> =
    getVideosInFolderScanResult(
      context = context,
      bucketId = bucketId,
      forceFileSystemCheck = forceFileSystemCheck,
      includeAudioOverride = includeAudioOverride,
    ).fold(
      onSuccess = { Result.success(it.videos) },
      onFailure = { Result.failure(it) },
    )

  /**
   * Result variant carrying provider and filesystem verification status, so refresh can publish a
   * usable provider snapshot without certifying a failed filesystem verification.
   */
  suspend fun getVideosInFolderScanResult(
    context: Context,
    bucketId: String,
    forceFileSystemCheck: Boolean = false,
    includeAudioOverride: Boolean? = null,
  ): Result<VideoFolderScanResult> =
    withContext(Dispatchers.IO) {
      try {
        Result.success(
          VideoScanUtils.getVideosInFolderScan(
            context,
            bucketId,
            currentScanOptions(includeAudioOverride),
            forceFileSystemCheck,
          ),
        )
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "Error getting videos for bucket $bucketId", e)
        Result.failure(e)
      }
    }

  /**
   * Gets videos from multiple folders
   * Shows all videos including hidden ones.
   */
  suspend fun getVideosForBuckets(
    context: Context,
    bucketIds: Set<String>,
    includeAudioOverride: Boolean? = null,
  ): List<Video> =
    withContext(Dispatchers.IO) {
      val result = linkedMapOf<String, Video>()
      for (id in bucketIds) {
        runCatching {
          getVideosInFolder(
            context,
            id,
            includeAudioOverride = includeAudioOverride,
          ).forEach { media ->
            val key = mediaPathKey(media.path) ?: media.path
            val existing = result[key]
            if (existing == null || shouldReplaceMedia(existing, media)) {
              result[key] = media
            }
          }
        }
      }
      result.values.toList()
    }

  private fun shouldReplaceMedia(
    existing: Video,
    candidate: Video,
  ): Boolean {
    val extensionIsAudio = FileTypeUtils.isAudioFile(File(candidate.path))
    val existingClassificationIsCorrect = existing.isAudio == extensionIsAudio
    val candidateClassificationIsCorrect = candidate.isAudio == extensionIsAudio
    if (existingClassificationIsCorrect != candidateClassificationIsCorrect) {
      return candidateClassificationIsCorrect
    }
    if ((existing.duration > 0L) != (candidate.duration > 0L)) return candidate.duration > 0L
    if ((existing.size > 0L) != (candidate.size > 0L)) return candidate.size > 0L
    return candidate.dateModified > existing.dateModified
  }

  /**
   * Creates Video objects from a list of files
   */
  suspend fun getVideosFromFiles(
    context: Context,
    files: List<File>,
  ): List<Video> =
    withContext(Dispatchers.IO) {
      files.mapNotNull { file ->
        try {
          val folderPath = file.parent ?: ""
          val folderName = file.parentFile?.name ?: ""
          createVideoFromFile(context, file, folderPath, folderName)
        } catch (e: Exception) {
          Log.w(TAG, "Error creating video from file: ${file.absolutePath}", e)
          null
        }
      }
    }

  /**
   * Creates a Video object from a file with full metadata extraction
   */
  private suspend fun createVideoFromFile(
    context: Context,
    file: File,
    bucketId: String,
    bucketDisplayName: String,
  ): Video {
    val path = file.absolutePath
    val displayName = file.name
    val title = file.nameWithoutExtension
    val dateModified = file.lastModified() / 1000

    val extension = file.extension.lowercase()
    val mimeType = FileTypeUtils.getMimeTypeFromExtension(extension)
    val uri = Uri.fromFile(file)

    // Extract metadata directly (no cache)
    var size = file.length()
    var duration = 0L
    var width = 0
    var height = 0
    var fps = 0f
    var hasEmbeddedSubtitles = false
    var subtitleCodec = ""

    // Extract metadata using MediaInfo
    MediaInfoOps.extractBasicMetadata(context, uri, displayName).onSuccess { metadata ->
      if (metadata.sizeBytes > 0) size = metadata.sizeBytes
      duration = metadata.durationMs
      width = metadata.width
      height = metadata.height
      fps = metadata.fps
      hasEmbeddedSubtitles = metadata.hasEmbeddedSubtitles
      subtitleCodec = metadata.subtitleCodec
    }

    return Video(
      id = path.hashCode().toLong(),
      title = title,
      displayName = displayName,
      path = path,
      uri = uri,
      duration = duration,
      durationFormatted = formatDuration(duration),
      size = size,
      sizeFormatted = formatFileSize(size),
      dateModified = dateModified,
      dateAdded = dateModified,
      mimeType = mimeType,
      bucketId = bucketId,
      bucketDisplayName = bucketDisplayName,
      width = width,
      height = height,
      fps = fps,
      resolution = formatResolutionWithFps(width, height, fps),
      hasEmbeddedSubtitles = hasEmbeddedSubtitles,
      subtitleCodec = subtitleCodec,
    )
  }

  /**
   * Creates a Video object from a file with pre-fetched metadata
   * Use this when metadata has already been batch-extracted
   */
  private fun createVideoFromFileWithMetadata(
    file: File,
    bucketId: String,
    bucketDisplayName: String,
    metadata: MediaInfoOps.VideoMetadata?,
  ): Video {
    val path = file.absolutePath
    val displayName = file.name
    val title = file.nameWithoutExtension
    val dateModified = file.lastModified() / 1000

    val extension = file.extension.lowercase()
    val mimeType = FileTypeUtils.getMimeTypeFromExtension(extension)
    val uri = Uri.fromFile(file)

    // Use pre-fetched metadata
    var size = file.length()
    var duration = 0L
    var width = 0
    var height = 0
    var fps = 0f

    metadata?.let {
      if (it.sizeBytes > 0) size = it.sizeBytes
      duration = it.durationMs
      width = it.width
      height = it.height
      fps = it.fps
    }
    val hasEmbeddedSubtitles = metadata?.hasEmbeddedSubtitles ?: false
    val subtitleCodec = metadata?.subtitleCodec ?: ""

    return Video(
      id = path.hashCode().toLong(),
      title = title,
      displayName = displayName,
      path = path,
      uri = uri,
      duration = duration,
      durationFormatted = formatDuration(duration),
      size = size,
      sizeFormatted = formatFileSize(size),
      dateModified = dateModified,
      dateAdded = dateModified,
      mimeType = mimeType,
      bucketId = bucketId,
      bucketDisplayName = bucketDisplayName,
      width = width,
      height = height,
      fps = fps,
      resolution = formatResolutionWithFps(width, height, fps),
      hasEmbeddedSubtitles = hasEmbeddedSubtitles,
      subtitleCodec = subtitleCodec,
    )
  }

  suspend fun getAllVideos(
    context: Context,
    includeAudioOverride: Boolean? = null,
  ): List<Video> =
    withContext(Dispatchers.IO) {
      val folders = getAllVideoFolders(context, includeAudioOverride = includeAudioOverride)
      val bucketIds = folders.map { it.bucketId }.toSet()
      getVideosForBuckets(context, bucketIds, includeAudioOverride)
    }

  // =============================================================================
  // FILE SYSTEM BROWSING (Tree View)
  // =============================================================================

  /**
   * Gets the default root path for the filesystem browser
   */
  fun getDefaultRootPath(): String = Environment.getExternalStorageDirectory().absolutePath

  /**
   * Parses a path into breadcrumb components
   */
  fun getPathComponents(path: String): List<PathComponent> {
    if (path.isBlank()) return emptyList()

    val components = mutableListOf<PathComponent>()
    val normalizedPath = path.trimEnd('/')
    val parts = normalizedPath.split("/").filter { it.isNotEmpty() }

    components.add(PathComponent("Root", "/"))

    var currentPath = ""
    for (part in parts) {
      currentPath += "/$part"
      components.add(PathComponent(part, currentPath))
    }

    return components
  }

  /**
   * Scans a directory and returns its contents (folders and video files)
   * OPTIMIZED: Uses UnifiedMediaScanner for fast, consistent results
   * @param showAllFileTypes If true, shows all files. If false, shows only videos.
   * @param useFastCount If true, uses fast shallow counting (immediate children only). If false, uses deep recursive counting.
   */
  suspend fun scanDirectory(
    context: Context,
    path: String,
    showAllFileTypes: Boolean = false,
    useFastCount: Boolean = false,
    forceFileSystemCheck: Boolean = false,
  ): Result<List<FileSystemItem>> =
    withContext(Dispatchers.IO) {
      try {
        val directory = File(path)

        // Validation checks
        if (!directory.exists()) {
          return@withContext Result.failure(Exception("Directory does not exist: $path"))
        }

        if (!directory.canRead()) {
          return@withContext Result.failure(Exception("Cannot read directory: $path"))
        }

        if (!directory.isDirectory) {
          return@withContext Result.failure(Exception("Path is not a directory: $path"))
        }

        val items = mutableListOf<FileSystemItem>()

        val scanOptions = currentScanOptions()
        val folders =
          if (useFastCount) {
            val (showNewLabels, thresholdDays, playedMediaTitles) = getTreeViewNewBadgeParams()
            TreeViewScanner.getFoldersInDirectoryFast(
              parentPath = path,
              options = scanOptions,
              playedMediaTitles = playedMediaTitles,
              showNewLabels = showNewLabels,
              thresholdDays = thresholdDays,
              maxAutoFlattenLevels = browserPreferences.treeFlattenDepth.get().maxLevels,
            )
          } else {
            // Preserve recursive counts/flattening for callers that request the complete tree.
            val hasDirectSubdirectories = directory.listFiles()?.any { it.isDirectory } == true
            if (!hasDirectSubdirectories) {
              emptyList()
            } else {
              val (showNewLabels, thresholdDays, playedMediaTitles) = getTreeViewNewBadgeParams()
              TreeViewScanner.getFoldersInDirectory(
                context = context,
                parentPath = path,
                options = scanOptions,
                forceFileSystemCheck = forceFileSystemCheck,
                playedMediaTitles = playedMediaTitles,
                showNewLabels = showNewLabels,
                thresholdDays = thresholdDays,
                maxAutoFlattenLevels = browserPreferences.treeFlattenDepth.get().maxLevels,
              )
            }
          }
        folders.forEach { folderData ->
          items.add(
            FileSystemItem.Folder(
              name = folderData.name,
              path = folderData.path,
              lastModified = File(folderData.path).lastModified(),
              videoCount = folderData.videoCount,
              totalSize = folderData.totalSize,
              totalDuration = folderData.totalDuration,
              hasSubfolders = folderData.hasSubfolders,
              newCount = folderData.newCount,
            ),
          )
        }

        // Get videos in current directory
        val videos = VideoScanUtils.getVideosInFolder(context, path, scanOptions, forceFileSystemCheck)
        videos.forEach { video ->
          items.add(
            FileSystemItem.VideoFile(
              name = video.displayName,
              path = video.path,
              lastModified = File(video.path).lastModified(),
              video = video,
            ),
          )
        }

        Result.success(items)
      } catch (e: SecurityException) {
        Log.e(TAG, "Security exception scanning directory: $path", e)
        Result.failure(Exception("Permission denied: ${e.message}"))
      } catch (e: Exception) {
        Log.e(TAG, "Error scanning directory: $path", e)
        Result.failure(e)
      }
    }

  /** Enumerates mounted roots without recursively scanning their contents. */
  suspend fun getStorageRoots(
    context: Context,
    @Suppress("UNUSED_PARAMETER") forceFileSystemCheck: Boolean = false,
  ): List<FileSystemItem.Folder> =
    withContext(Dispatchers.IO) {
      val roots = mutableListOf<FileSystemItem.Folder>()

      try {
        // Root selection and the single-volume auto-entry check need paths, not recursive counts.
        // Leave counts at zero so FolderCard hides the chip until the user opens the volume.
        val primaryStorage = Environment.getExternalStorageDirectory()
        if (primaryStorage.exists() && primaryStorage.canRead()) {
          roots +=
            FileSystemItem.Folder(
              name = "Internal Storage",
              path = primaryStorage.absolutePath,
              lastModified = primaryStorage.lastModified(),
              videoCount = 0,
              totalSize = 0L,
              totalDuration = 0L,
              hasSubfolders = true,
              newCount = 0,
            )
        }

        for (volume in StorageVolumeUtils.getExternalStorageVolumes(context)) {
          val volumePath = StorageVolumeUtils.getVolumePath(volume) ?: continue
          val volumeDir = File(volumePath)
          if (!volumeDir.exists() || !volumeDir.canRead()) continue

          roots +=
            FileSystemItem.Folder(
              name = volume.getDescription(context),
              path = volumeDir.absolutePath,
              lastModified = volumeDir.lastModified(),
              videoCount = 0,
              totalSize = 0L,
              totalDuration = 0L,
              hasSubfolders = true,
              newCount = 0,
            )
        }
      } catch (e: Exception) {
        Log.e(TAG, "Error getting storage roots", e)
      }

      roots
    }

  // =============================================================================
  // FORMATTING UTILITIES
  // =============================================================================

  private fun formatDuration(durationMs: Long): String {
    if (durationMs <= 0) return "0s"

    val seconds = durationMs / 1000
    val hours = seconds / 3600
    val minutes = (seconds % 3600) / 60
    val secs = seconds % 60

    return when {
      hours > 0 -> String.format(Locale.getDefault(), "%d:%02d:%02d", hours, minutes, secs)
      minutes > 0 -> String.format(Locale.getDefault(), "%d:%02d", minutes, secs)
      else -> "${secs}s"
    }
  }

  private fun formatFileSize(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    val digitGroups = (log10(bytes.toDouble()) / log10(1024.0)).toInt()
    return String.format(
      Locale.getDefault(),
      "%.1f %s",
      bytes / 1024.0.pow(digitGroups.toDouble()),
      units[digitGroups],
    )
  }

  private fun formatResolution(
    width: Int,
    height: Int,
  ): String = VideoResolutionFormatter.format(width, height)

  private fun formatResolutionWithFps(
    width: Int,
    height: Int,
    fps: Float,
  ): String {
    val baseResolution = formatResolution(width, height)
    if (baseResolution == "--" || fps <= 0f) return baseResolution

    // Show only the integer part for frame rates, without rounding
    val fpsFormatted = fps.toInt().toString()

    return "$baseResolution@$fpsFormatted"
  }
}
