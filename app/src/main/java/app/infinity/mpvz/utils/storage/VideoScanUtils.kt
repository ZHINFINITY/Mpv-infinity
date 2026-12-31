/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.utils.storage

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.provider.MediaStore
import android.util.Log
import app.infinity.mpvz.database.repository.VideoMetadataCacheRepository
import app.infinity.mpvz.domain.media.model.Video
import app.infinity.mpvz.utils.media.VideoResolutionFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlin.math.log10
import kotlin.math.pow

/**
 * Result of scanning one folder for videos and audio. A successful provider snapshot is usable
 * even when filesystem verification fails, while [verifiedFresh] is false until both the provider
 * read and any required filesystem verification succeed. [filesystemListedFileKeys] is non-null
 * after a successful directory listing even when media classification left verification
 * incomplete, so callers can drop rows confirmed absent without certifying freshness.
 */
data class VideoFolderScanResult(
  val videos: List<Video>,
  val providerReadSucceeded: Boolean,
  val filesystemVerificationAttempted: Boolean,
  val filesystemVerificationSucceeded: Boolean,
  val filesystemListedFileKeys: Set<String>?,
) {
  val isUsable: Boolean
    get() =
      providerReadSucceeded ||
        filesystemVerificationSucceeded ||
        filesystemListedFileKeys != null ||
        videos.isNotEmpty()

  val verifiedFresh: Boolean
    get() =
      providerReadSucceeded &&
        (filesystemVerificationSucceeded || !filesystemVerificationAttempted)

  /**
   * True when filesystem verification completed and the requested media scope is empty, even if
   * the provider read failed. This local emptiness is publishable while [verifiedFresh] stays
   * false.
   */
  fun isFilesystemConfirmedEmpty(audioOnly: Boolean): Boolean =
    filesystemVerificationSucceeded &&
      videos.none { video -> !audioOnly || video.isAudio }

  /**
   * Prior visible rows whose files still appear in a successful directory listing. When no listing
   * evidence was obtained, every row is retained because file existence is unknown.
   */
  fun retainVideosPresentInListing(visibleVideos: List<Video>): List<Video> {
    val listedFileKeys = filesystemListedFileKeys ?: return visibleVideos
    return visibleVideos.filter { video -> isMediaPathInListing(video.path, listedFileKeys) }
  }
}

/**
 * Video Scanning Utilities
 * Handles video file scanning and metadata extraction
 */
object VideoScanUtils : KoinComponent {
  private const val TAG = "VideoScanUtils"
  private val metadataCache: VideoMetadataCacheRepository by inject()

  private data class FilesystemScanOutcome(
    val enumerationSucceeded: Boolean,
    val listedFileKeys: Set<String> = emptySet(),
    val verificationComplete: Boolean,
  )

  private fun verifiedEmptyResult(): VideoFolderScanResult =
    VideoFolderScanResult(
      videos = emptyList(),
      providerReadSucceeded = true,
      filesystemVerificationAttempted = true,
      filesystemVerificationSucceeded = true,
      filesystemListedFileKeys = null,
    )

  /**
   * Get all videos in a specific folder
   * MediaStore first, filesystem fallback for external devices
   */
  suspend fun getVideosInFolder(
    context: Context,
    folderPath: String,
    options: MediaScanOptions = MediaScanOptions(),
    forceFileSystemCheck: Boolean = false,
  ): List<Video> =
    getVideosInFolderInternal(context, folderPath, options, forceFileSystemCheck).videos

  /**
   * Refresh-path variant that preserves provider rows when filesystem verification fails and
   * reports both read states. Throws only when neither the provider nor the filesystem produced a
   * usable snapshot, so existing rows are not replaced by a failed read.
   */
  suspend fun getVideosInFolderScan(
    context: Context,
    folderPath: String,
    options: MediaScanOptions = MediaScanOptions(),
    forceFileSystemCheck: Boolean = false,
  ): VideoFolderScanResult {
    val result = getVideosInFolderInternal(context, folderPath, options, forceFileSystemCheck)
    if (!result.isUsable) {
      throw IOException("Unable to read videos in folder: $folderPath")
    }
    return result
  }

  private suspend fun getVideosInFolderInternal(
    context: Context,
    folderPath: String,
    options: MediaScanOptions,
    forceFileSystemCheck: Boolean,
  ): VideoFolderScanResult =
    withContext(Dispatchers.IO) {
      val normalizedFolderPath = normalizeStoragePath(folderPath) ?: return@withContext verifiedEmptyResult()
      val videosMap = mutableMapOf<String, Video>()
      val noMediaPathFilter = NoMediaPathFilter(options)
      // Resolve against the real directory first: a stored folder path can differ from disk by
      // Unicode spaces or a trailing space ("demon slayer" vs "demon\u00A0slayer"), and comparing
      // the raw path then hid every video in the folder.
      val folder = resolveExistingStorageDirectory(normalizedFolderPath) ?: File(normalizedFolderPath)
      val resolvedFolderPath = folder.absolutePath
      val storageVolumeRoots = StorageVolumeUtils.getStorageVolumeRoots(context)

      if (noMediaPathFilter.shouldExcludeDirectory(folder)) {
        return@withContext verifiedEmptyResult()
      }

      // A deleted or moved folder, or a path positively identified as a regular file, is
      // conclusively empty when an accessible ancestor within its mounted storage volume remains;
      // distinguish that from storage that is unreadable or mounted away so refresh can clear
      // confirmed removals without treating failed verification as an empty folder.
      if (folder.isFile) {
        Log.w(TAG, "Folder path is not a directory: ${folder.absolutePath}")
        return@withContext verifiedEmptyResult()
      }
      if (!folder.exists() && isConfirmedMissingStorageDirectory(folder, storageVolumeRoots)) {
        Log.w(TAG, "Folder no longer exists: ${folder.absolutePath}")
        return@withContext verifiedEmptyResult()
      }

      // Query only direct children so folders with large nested trees do not force a full
      // descendant result set that is discarded by the parent-path check below.
      val videoProviderReadSucceeded =
        scanVideosFromMediaStore(context, resolvedFolderPath, videosMap, noMediaPathFilter)
      val audioProviderReadSucceeded =
        if (options.includeAudio) {
          scanAudioFromMediaStore(context, resolvedFolderPath, videosMap, noMediaPathFilter, options)
        } else {
          true
        }
      val providerReadSucceeded = videoProviderReadSucceeded && audioProviderReadSucceeded

      // MediaStore reports 0 duration for formats its own extractor cannot measure
      // (.ts/.mts/.m2ts, and remuxes with codecs like AV1 or VC-1) — repair those entries
      val zeroDurationKeys =
        videosMap.keys.filter { key ->
          val v = videosMap[key] ?: return@filter false
          v.duration <= 0L
        }
      for (key in zeroDurationKeys) {
        val v = videosMap[key] ?: continue
        try {
          val file = File(v.path)
          if (!file.exists()) continue
          val meta = metadataCache.getOrExtractMetadata(file, v.uri, v.displayName)
          if (meta != null && meta.durationMs > 0L) {
            videosMap[key] =
              v.copy(
                duration = meta.durationMs,
                durationFormatted = formatDuration(meta.durationMs),
              )
          }
        } catch (_: Exception) {
        }
      }

      // Manual refreshes force a filesystem verification pass so new/deleted files are reflected
      // even before MediaStore catches up. A failed verification does not discard provider rows.
      var filesystemVerificationAttempted = false
      var filesystemVerificationSucceeded = false
      var filesystemListedFileKeys: Set<String>? = null
      val shouldVerifyFileSystem =
        shouldRunFilesystemVideoCheck(forceFileSystemCheck, videosMap.size, providerReadSucceeded)
      if (shouldVerifyFileSystem) {
        filesystemVerificationAttempted = true
        filesystemVerificationSucceeded =
          if (!folder.exists()) {
            Log.w(TAG, "Folder no longer exists: ${folder.absolutePath}")
            if (isConfirmedMissingStorageDirectory(folder, storageVolumeRoots)) {
              videosMap.clear()
              true
            } else {
              false
            }
          } else if (folder.isFile) {
            Log.w(TAG, "Folder path is not a directory: ${folder.absolutePath}")
            videosMap.clear()
            true
          } else if (!folder.canRead()) {
            Log.w(TAG, "Folder is not readable: ${folder.absolutePath}")
            false
          } else {
            val outcome =
              scanVideosFromFileSystem(
                context = context,
                folder = folder,
                videosMap = videosMap,
                options = options,
                noMediaPathFilter = noMediaPathFilter,
              )
            filesystemListedFileKeys =
              if (outcome.enumerationSucceeded) outcome.listedFileKeys else null
            outcome.verificationComplete
          }
      } else if (folder.exists() && folder.isDirectory && folder.canRead()) {
        // MediaStore often leaves VCD .dat files unindexed. Even when MediaStore returned other
        // videos, do a cheap direct-folder pass for .dat files only.
        filesystemVerificationAttempted = true
        val outcome =
          scanVideosFromFileSystem(
            context = context,
            folder = folder,
            videosMap = videosMap,
            options = options,
            noMediaPathFilter = noMediaPathFilter,
            vcdDatOnly = true,
          )
        filesystemListedFileKeys =
          if (outcome.enumerationSucceeded) outcome.listedFileKeys else null
        filesystemVerificationSucceeded = outcome.verificationComplete
      }

      VideoFolderScanResult(
        videos = videosMap.values.sortedBy { it.displayName.lowercase(Locale.getDefault()) },
        providerReadSucceeded = providerReadSucceeded,
        filesystemVerificationAttempted = filesystemVerificationAttempted,
        filesystemVerificationSucceeded = filesystemVerificationSucceeded,
        filesystemListedFileKeys = filesystemListedFileKeys,
      )
    }

  /**
   * Scan videos from MediaStore
   */
  private fun scanVideosFromMediaStore(
    context: Context,
    folderPath: String,
    videosMap: MutableMap<String, Video>,
    noMediaPathFilter: NoMediaPathFilter,
  ): Boolean {
    val projection =
      arrayOf(
        MediaStore.Video.Media._ID,
        MediaStore.Video.Media.DISPLAY_NAME,
        MediaStore.Video.Media.DATA,
        MediaStore.Video.Media.SIZE,
        MediaStore.Video.Media.DURATION,
        MediaStore.Video.Media.DATE_MODIFIED,
        MediaStore.Video.Media.DATE_ADDED,
        MediaStore.Video.Media.MIME_TYPE,
        MediaStore.Video.Media.WIDTH,
        MediaStore.Video.Media.HEIGHT,
      )

    val normalizedFolderPath = normalizeStoragePath(folderPath) ?: return false
    val normalizedFolderKey = storagePathKey(normalizedFolderPath) ?: return false
    val selection =
      "LOWER(${MediaStore.Video.Media.DATA}) LIKE ? AND " +
        "LOWER(${MediaStore.Video.Media.DATA}) NOT LIKE ?"
    val selectionArgs = arrayOf("$normalizedFolderKey/%", "$normalizedFolderKey/%/%")

    return try {
      val cursor =
        context.contentResolver.query(
          MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
          projection,
          selection,
          selectionArgs,
          "${MediaStore.Video.Media.DISPLAY_NAME} ASC",
        )
      if (cursor == null) {
        Log.e(TAG, "MediaStore video scan returned null cursor")
        false
      } else {
        cursor.use { cursor ->
          val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
          val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
          val dataColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATA)
          val sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
          val durationColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
          val dateModifiedColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_MODIFIED)
          val dateAddedColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
          val mimeTypeColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.MIME_TYPE)
          val widthColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH)
          val heightColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT)

          while (cursor.moveToNext()) {
            val path = cursor.getString(dataColumn)
            val file = File(path)
            val normalizedPath = normalizeStoragePath(path) ?: continue

            // Only direct children
            if (!areEquivalentStorageDirectories(file.parent, normalizedFolderPath)) continue
            if (!file.exists()) continue
            if (!FileTypeUtils.isVideoFile(file)) continue
            if (noMediaPathFilter.shouldExcludeDirectory(file.parentFile)) continue

            val id = cursor.getLong(idColumn)
            val displayName = cursor.getString(nameColumn)
            val title = file.nameWithoutExtension
            val size = cursor.getLong(sizeColumn)
            val duration = cursor.getLong(durationColumn)
            val dateModified = cursor.getLong(dateModifiedColumn)
            val dateAdded = cursor.getLong(dateAddedColumn)
            val mimeType = cursor.getString(mimeTypeColumn) ?: "video/*"
            val width = cursor.getInt(widthColumn)
            val height = cursor.getInt(heightColumn)

            val uri =
              Uri.withAppendedPath(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                id.toString(),
              )

            val videoKey = mediaPathKey(normalizedPath) ?: normalizedPath
            videosMap[videoKey] =
              Video(
                id = id,
                title = title,
                displayName = displayName,
                path = normalizedPath,
                uri = uri,
                duration = duration,
                durationFormatted = formatDuration(duration),
                size = size,
                sizeFormatted = formatFileSize(size),
                dateModified = dateModified,
                dateAdded = dateAdded,
                mimeType = mimeType,
                bucketId = normalizedFolderPath,
                bucketDisplayName = leafStorageName(normalizedFolderPath),
                width = width,
                height = height,
                fps = 0f,
                resolution = VideoResolutionFormatter.format(width, height),
                hasEmbeddedSubtitles = false,
                subtitleCodec = "",
              )
          }
        }
        true
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(TAG, "MediaStore video scan error", e)
      false
    }
  }

  private fun scanAudioFromMediaStore(
    context: Context,
    folderPath: String,
    videosMap: MutableMap<String, Video>,
    noMediaPathFilter: NoMediaPathFilter,
    options: MediaScanOptions,
  ): Boolean {
    val projection =
      arrayOf(
        MediaStore.Audio.Media._ID,
        MediaStore.Audio.Media.DISPLAY_NAME,
        MediaStore.Audio.Media.TITLE,
        MediaStore.Audio.Media.DATA,
        MediaStore.Audio.Media.SIZE,
        MediaStore.Audio.Media.DURATION,
        MediaStore.Audio.Media.DATE_MODIFIED,
        MediaStore.Audio.Media.DATE_ADDED,
        MediaStore.Audio.Media.MIME_TYPE,
      )
    val normalizedFolderPath = normalizeStoragePath(folderPath) ?: return false
    val normalizedFolderKey = storagePathKey(normalizedFolderPath) ?: return false
    val selection =
      "LOWER(${MediaStore.Audio.Media.DATA}) LIKE ? AND " +
        "LOWER(${MediaStore.Audio.Media.DATA}) NOT LIKE ?"

    return try {
      val cursor =
        context.contentResolver.query(
          MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
          projection,
          selection,
          arrayOf("$normalizedFolderKey/%", "$normalizedFolderKey/%/%"),
          "${MediaStore.Audio.Media.DISPLAY_NAME} ASC",
        )
      if (cursor == null) {
        Log.e(TAG, "MediaStore audio scan returned null cursor")
        false
      } else {
        cursor.use { cursor ->
          val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
          val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
          val titleColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
          val dataColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
          val sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
          val durationColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
          val modifiedColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED)
          val addedColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
          val mimeColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)

          while (cursor.moveToNext()) {
            val path = cursor.getString(dataColumn)
            val file = File(path)
            if (!areEquivalentStorageDirectories(file.parent, normalizedFolderPath)) continue
            if (!file.exists() || noMediaPathFilter.shouldExcludeDirectory(file.parentFile)) continue
            if (!FileTypeUtils.isAudioFile(file)) continue
            val duration = cursor.getLong(durationColumn)
            if (!options.includesAudioDuration(duration)) continue
            val normalizedPath = normalizeStoragePath(path) ?: continue
            val id = cursor.getLong(idColumn)
            val displayName = cursor.getString(nameColumn) ?: file.name
            val title = cursor.getString(titleColumn)?.takeIf { it.isNotBlank() } ?: file.nameWithoutExtension
            val size = cursor.getLong(sizeColumn)
            val uri = Uri.withAppendedPath(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id.toString())
            videosMap[mediaPathKey(normalizedPath) ?: normalizedPath] =
              Video(
                id = id,
                title = title,
                displayName = displayName,
                path = normalizedPath,
                uri = uri,
                duration = duration,
                durationFormatted = formatDuration(duration),
                size = size,
                sizeFormatted = formatFileSize(size),
                dateModified = cursor.getLong(modifiedColumn),
                dateAdded = cursor.getLong(addedColumn),
                mimeType =
                  cursor.getString(mimeColumn) ?: FileTypeUtils.getMimeTypeFromExtension(file.extension),
                bucketId = normalizedFolderPath,
                bucketDisplayName = leafStorageName(normalizedFolderPath),
                width = 0,
                height = 0,
                fps = 0f,
                resolution = "--",
                isAudio = true,
              )
          }
        }
        true
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(TAG, "MediaStore audio scan error", e)
      false
    }
  }

  /**
   * Scan videos from filesystem (fallback)
   */
  private suspend fun scanVideosFromFileSystem(
    context: Context,
    folder: File,
    videosMap: MutableMap<String, Video>,
    options: MediaScanOptions,
    noMediaPathFilter: NoMediaPathFilter,
    vcdDatOnly: Boolean = false,
  ): FilesystemScanOutcome {
    val files =
      try {
        listDirectoryEntries(folder, strict = true)
      } catch (e: IOException) {
        Log.e(TAG, "Filesystem video scan error", e)
        null
      }
    if (files == null) {
      return FilesystemScanOutcome(
        enumerationSucceeded = false,
        verificationComplete = false,
      )
    }
    val listingEvidence = collectDirectoryListingEvidence(files)
    val listedFileKeys = listingEvidence.listedFileKeys
    return try {
      val unlistedProviderKeys = mediaKeysNotPresentInListing(videosMap.keys, listedFileKeys)
      for (key in unlistedProviderKeys) {
        videosMap.remove(key)
      }
      var complete = !listingEvidence.hasUnresolvedEntries
      var vcdInspectionFailed = false
      val filesToProcess = mutableListOf<File>()

      for (file in listingEvidence.regularFiles) {
        val isDatFile = file.extension.equals("dat", ignoreCase = true)
        if (vcdDatOnly && !isDatFile) continue
        if (FileFilterUtils.shouldSkipFile(file, options, noMediaPathFilter)) continue

        if (isDatFile) {
          if (!FileTypeUtils.isVcdDatFile(file) { vcdInspectionFailed = true }) continue
        } else if (!FileTypeUtils.isSupportedMediaFile(file, options)) {
          continue
        }

        val path = normalizeStoragePath(file.absolutePath) ?: continue
        val videoKey = mediaPathKey(path) ?: path
        if (videosMap.containsKey(videoKey)) continue

        filesToProcess.add(file)
      }

      if (vcdInspectionFailed) {
        complete = false
      }
      if (filesToProcess.isEmpty()) {
        return FilesystemScanOutcome(
          enumerationSucceeded = true,
          listedFileKeys = listedFileKeys,
          verificationComplete = complete,
        )
      }

      val metadataMap =
        metadataCache.getOrExtractMetadataBatch(
          filesToProcess.map { file ->
            Triple(file, Uri.fromFile(file), file.name)
          },
        )

      for (file in filesToProcess) {
        try {
          val path = normalizeStoragePath(file.absolutePath) ?: continue
          val videoKey = mediaPathKey(path) ?: path
          val uri = Uri.fromFile(file)
          val displayName = file.name
          val title = file.nameWithoutExtension
          val fileSize = file.length()
          val dateModified = file.lastModified() / 1000
          val cachedMetadata = metadataMap[path]
          val isAudio = FileTypeUtils.isAudioFile(file)
          val duration = cachedMetadata?.durationMs ?: 0L
          if (isAudio && !options.includesAudioDuration(duration)) {
            if (duration <= 0L && options.minimumAudioDurationSeconds > 0) {
              complete = false
            }
            continue
          }
          val resolvedSize = cachedMetadata?.sizeBytes?.takeIf { it > 0 } ?: fileSize
          val mimeType = FileTypeUtils.getMimeTypeFromExtension(file.extension.lowercase())

          videosMap[videoKey] =
            Video(
              id = path.hashCode().toLong(),
              title = title,
              displayName = displayName,
              path = path,
              uri = uri,
              duration = duration,
              durationFormatted = formatDuration(duration),
              size = resolvedSize,
              sizeFormatted = formatFileSize(resolvedSize),
              dateModified = dateModified,
              dateAdded = dateModified,
              mimeType = mimeType,
              bucketId = normalizeStoragePath(folder.absolutePath) ?: folder.absolutePath,
              bucketDisplayName = leafStorageName(folder.absolutePath),
              width = cachedMetadata?.width ?: 0,
              height = cachedMetadata?.height ?: 0,
              fps = cachedMetadata?.fps ?: 0f,
              resolution =
                VideoResolutionFormatter.format(
                  cachedMetadata?.width ?: 0,
                  cachedMetadata?.height ?: 0,
                ),
              hasEmbeddedSubtitles = cachedMetadata?.hasEmbeddedSubtitles ?: false,
              subtitleCodec = cachedMetadata?.subtitleCodec ?: "",
              isAudio = isAudio,
            )
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          complete = false
          Log.w(TAG, "Error processing file: ${file.absolutePath}", e)
        }
      }
      FilesystemScanOutcome(
        enumerationSucceeded = true,
        listedFileKeys = listedFileKeys,
        verificationComplete = complete,
      )
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(TAG, "Filesystem video scan error", e)
      FilesystemScanOutcome(
        enumerationSucceeded = true,
        listedFileKeys = listedFileKeys,
        verificationComplete = false,
      )
    }
  }

  // Formatting utilities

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
}

/**
 * File Type Utilities
 * Handles file type detection
 */
object FileTypeUtils {
  @Volatile
  var appContext: android.content.Context? = null
  // Video file extensions
  val VIDEO_EXTENSIONS =
    setOf(
      "mp4",
      "mkv",
      "avi",
      "mov",
      "wmv",
      "flv",
      "webm",
      "m4v",
      "3gp",
      "3g2",
      "mpg",
      "mpeg",
      "m2v",
      "ogv",
      "ts",
      "mts",
      "m2ts",
      "vob",
      "divx",
      "xvid",
      "f4v",
      "rm",
      "rmvb",
      "asf",
    )

  val AUDIO_EXTENSIONS =
    setOf(
      "aa",
      "aax",
      "aaxc",
      "mp3",
      "m4a",
      "m4b",
      "m4p",
      "aac",
      "flac",
      "ogg",
      "oga",
      "opus",
      "wav",
      "wave",
      "wma",
      "amr",
      "awb",
      "ac3",
      "eac3",
      "dts",
      "mka",
      "aif",
      "aiff",
      "aifc",
      "ape",
      "mp1",
      "mp2",
      "mpa",
      "mpc",
      "tta",
      "tak",
      "caf",
      "au",
      "snd",
      "ra",
      "spx",
      "weba",
      "3ga",
      "dsf",
      "dff",
      "mlp",
      "truehd",
      "mid",
      "midi",
    )

  /**
   * Checks if a file is a video based on extension or VCD DAT content.
   */
  fun isVideoFile(file: File): Boolean {
    val extension = file.extension.lowercase(Locale.getDefault())
    return VIDEO_EXTENSIONS.contains(extension) || isVcdDatFile(file)
  }

  /**
   * Video CD .dat files hold an MPEG program stream (e.g. AVSEQ01.DAT). The extension alone is
   * too generic, so require an MPEG pack/video start code near the beginning of the file.
   */
  fun isVcdDatFile(file: File, onReadError: () -> Unit = {}): Boolean {
    if (!file.isFile || !file.extension.equals("dat", ignoreCase = true)) return false
    val limit = minOf(file.length(), 4096L).toInt()
    if (limit < 8) return false
    return runCatching {
      val head = ByteArray(limit)
      file.inputStream().use { input ->
        var read = 0
        while (read < limit) {
          val count = input.read(head, read, limit - read)
          if (count <= 0) break
          read += count
        }
        for (i in 0..read - 4) {
          if (head[i] != 0.toByte() || head[i + 1] != 0.toByte() || head[i + 2] != 1.toByte()) {
            continue
          }
          when (head[i + 3].toInt() and 0xFF) {
            0xBA -> if (isValidPackHeader(head, i, read)) return@use true
            0xB3 -> if (isValidSequenceHeader(head, i, read)) return@use true
          }
        }
        false
      }
    }.onFailure { onReadError() }.getOrDefault(false)
  }

  private fun isValidPackHeader(head: ByteArray, offset: Int, read: Int): Boolean {
    if (offset + 12 > read) return false
    val b4 = head[offset + 4].toInt() and 0xFF
    // MPEG-1 (VCD) pack header: '0010', three SCR bits, then the marker bit.
    if ((b4 and 0xF1) == 0x21) {
      val b6 = head[offset + 6].toInt() and 0xFF
      val b8 = head[offset + 8].toInt() and 0xFF
      val b11 = head[offset + 11].toInt() and 0xFF
      // Only the trailing bit is a marker; the other bits of b11 are part of the mux rate.
      return (b6 and 0x01) == 0x01 &&
        (b8 and 0x01) == 0x01 &&
        (b11 and 0x01) == 0x01
    }
    // MPEG-2 program stream pack header: '01', three SCR bits, then the marker bit.
    if ((b4 and 0xC4) == 0x44) {
      if (offset + 14 > read) return false
      val b6 = head[offset + 6].toInt() and 0xFF
      val b8 = head[offset + 8].toInt() and 0xFF
      val b9 = head[offset + 9].toInt() and 0xFF
      val b12 = head[offset + 12].toInt() and 0xFF
      return (b6 and 0x04) == 0x04 &&
        (b8 and 0x04) == 0x04 &&
        (b9 and 0x01) == 0x01 &&
        (b12 and 0x03) == 0x03
    }
    return false
  }

  private fun isValidSequenceHeader(head: ByteArray, offset: Int, read: Int): Boolean {
    // MPEG-1 sequence header needs at least the first 11 bytes for the marker bit.
    if (offset + 11 > read) return false
    val b4 = head[offset + 4].toInt() and 0xFF
    val b5 = head[offset + 5].toInt() and 0xFF
    val b6 = head[offset + 6].toInt() and 0xFF
    val b7 = head[offset + 7].toInt() and 0xFF
    val b10 = head[offset + 10].toInt() and 0xFF
    val width = (b4 shl 4) or (b5 ushr 4)
    val height = ((b5 and 0x0F) shl 8) or b6
    if (width !in 1..4096 || height !in 1..4096) return false
    val aspectRatio = b7 ushr 4
    val frameRateCode = b7 and 0x0F
    // Valid MPEG-1 aspect-ratio codes (1..14); frame-rate codes 1..8.
    if (aspectRatio !in 1..14) return false
    if (frameRateCode !in 1..8) return false
    // Marker bit must be set.
    if ((b10 and 0x20) == 0) return false
    return true
  }

  fun isAudioFile(file: File): Boolean = file.extension.lowercase(Locale.getDefault()) in AUDIO_EXTENSIONS

  fun stripExtension(title: String): String {
    val dotIndex = title.lastIndexOf('.')
    if (dotIndex <= 0) return title
    val ext = title.substring(dotIndex + 1).lowercase(Locale.getDefault())
    return if (ext in AUDIO_EXTENSIONS || ext in VIDEO_EXTENSIONS || (ext.length in 2..5 && ext.none { it.isWhitespace() })) {
      title.substring(0, dotIndex)
    } else {
      title
    }
  }

  fun isSupportedMediaFile(
    file: File,
    options: MediaScanOptions,
  ): Boolean = isVideoFile(file) || (options.includeAudio && isAudioFile(file))

  /**
   * Duration for folder scans. MediaMetadataRetriever opens and parses the file header, which
   * costs hundreds of ms per file on external/USB drives (slow random reads spin the drive up
   * per probe) — the main cause of "folder loads forever" on USB. MediaStore already has the
   * duration for indexed files, so query it first and only fall back to the retriever for
   * files MediaStore has not indexed.
   */
  fun getDurationMs(file: File): Long {
    queryMediaStoreDuration(file)?.let { return it }
    return runCatching {
      MediaMetadataRetriever().use { retriever ->
        retriever.setDataSource(file.absolutePath)
        retriever
          .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
          ?.toLongOrNull()
          ?: 0L
      }
    }.getOrDefault(0L)
  }

  private val mediaStoreDurationCache = java.util.concurrent.ConcurrentHashMap<String, Long>()

  private fun queryMediaStoreDuration(file: File): Long? {
    val context = appContext ?: return null
    val path = file.absolutePath
    mediaStoreDurationCache[path]?.let { return it }
    val projection = arrayOf(MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.DATA)
    return runCatching {
      context.applicationContext.contentResolver.query(
        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
        projection,
        "${MediaStore.Audio.Media.DATA} = ?",
        arrayOf(path),
        null,
      )?.use { cursor ->
        val idx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
        if (cursor.moveToFirst() && !cursor.isNull(idx)) {
          val duration = cursor.getLong(idx)
          if (duration > 0L) {
            mediaStoreDurationCache[path] = duration
            duration
          } else {
            null
          }
        } else {
          null
        }
      }
    }.getOrNull()
  }

  /**
   * Gets MIME type from file extension
   */
  fun getMimeTypeFromExtension(extension: String): String =
    when (extension.lowercase()) {
      "mp4" -> "video/mp4"
      "mkv" -> "video/x-matroska"
      "avi" -> "video/x-msvideo"
      "mov" -> "video/quicktime"
      "webm" -> "video/webm"
      "flv" -> "video/x-flv"
      "wmv" -> "video/x-ms-wmv"
      "m4v" -> "video/x-m4v"
      "3gp" -> "video/3gpp"
      "3g2" -> "video/3gpp2"
      "mpg", "mpeg", "dat" -> "video/mpeg"
      "mp1", "mp2", "mp3", "mpa" -> "audio/mpeg"
      "m4a", "m4b", "aac", "m4p" -> "audio/mp4"
      "aa", "aax", "aaxc" -> "audio/audible"
      "flac" -> "audio/flac"
      "ogg", "oga", "opus", "spx" -> "audio/ogg"
      "wav", "wave" -> "audio/wav"
      "wma" -> "audio/x-ms-wma"
      "amr", "awb" -> "audio/amr"
      "ac3" -> "audio/ac3"
      "eac3" -> "audio/eac3"
      "dts" -> "audio/vnd.dts"
      "ape" -> "audio/ape"
      "mka" -> "audio/x-matroska"
      "aif", "aiff", "aifc" -> "audio/aiff"
      "mpc" -> "audio/x-musepack"
      "tta" -> "audio/x-tta"
      "tak" -> "audio/x-tak"
      "caf" -> "audio/x-caf"
      "au", "snd" -> "audio/basic"
      "ra" -> "audio/vnd.rn-realaudio"
      "weba" -> "audio/webm"
      "3ga" -> "audio/3gpp"
      "dsf" -> "audio/x-dsf"
      "dff" -> "audio/x-dff"
      "mlp", "truehd" -> "audio/vnd.dolby.mlp"
      "mid", "midi" -> "audio/midi"
      else -> "video/*"
    }
}

/**
 * File Filter Utilities
 * Handles file and folder filtering logic
 */
object FileFilterUtils {
  // Folders to skip during scanning (system/cache folders)
  private val SKIP_FOLDERS =
    setOf(
      // System & OS Junk
      "android",
      "data",
      "obb",
      "system",
      "lost.dir",
      ".android_secure",
      "android_secure",
      // Hidden & Temp Files
      ".thumbnails",
      "thumbnails",
      "thumbs",
      ".thumbs",
      ".cache",
      "cache",
      "temp",
      "tmp",
      ".temp",
      ".tmp",
      // Trash & Recycle Bins
      ".trash",
      "trash",
      ".trashbin",
      ".trashed",
      "recycle",
      "recycler",
      // App Clutters
      "log",
      "logs",
      "backup",
      "backups",
      "stickers",
      "whatsapp stickers",
      "telegram stickers",
    )

  /**
   * Checks if a folder should be skipped during scanning
   */
  fun shouldSkipFolder(
    folder: File,
    options: MediaScanOptions = MediaScanOptions(),
    noMediaPathFilter: NoMediaPathFilter = NoMediaPathFilter(options),
  ): Boolean {
    if (isAndroidDataAccessiblePath(folder)) {
      // Allow navigation/scanning into Android/data so app-specific video folders
      // can appear in both the folder list and filesystem browser.
      return folder.name.startsWith(".") && !options.includeNoMediaFolders
    }

    if (noMediaPathFilter.shouldExcludeDirectory(folder)) {
      return true
    }

    val name = folder.name.lowercase()
    val isHidden = name.startsWith(".")
    return (isHidden && !options.includeNoMediaFolders) || SKIP_FOLDERS.contains(name)
  }

  /**
   * Checks if a file should be skipped during file listing
   */
  fun shouldSkipFile(
    file: File,
    options: MediaScanOptions = MediaScanOptions(),
    noMediaPathFilter: NoMediaPathFilter = NoMediaPathFilter(options),
  ): Boolean {
    if (file.name.startsWith(".")) {
      return true
    }

    return noMediaPathFilter.shouldExcludeFile(file)
  }
}

/**
 * Storage Volume Utilities
 * Handles storage volume detection and management
 */
object StorageVolumeUtils {
  private const val TAG = "StorageVolumeUtils"

  /**
   * Gets all mounted storage volumes
   */
  fun getAllStorageVolumes(context: Context): List<StorageVolume> =
    try {
      val storageManager = context.getSystemService(Context.STORAGE_SERVICE) as StorageManager
      storageManager.storageVolumes.filter { volume ->
        volume.state == Environment.MEDIA_MOUNTED ||
          (getVolumePath(volume)?.let { path -> File(path).exists() } == true)
      }
    } catch (e: Exception) {
      Log.e(TAG, "Error getting storage volumes", e)
      emptyList()
    }

  /**
   * Gets non-primary (external) storage volumes (SD cards, USB OTG)
   */
  fun getExternalStorageVolumes(context: Context): List<StorageVolume> =
    getAllStorageVolumes(context).filter { !it.isPrimary }

  /**
   * Gets the mounted storage volume roots plus primary external storage, so missing paths can be
   * checked against a volume that must still exist and be accessible.
   */
  fun getStorageVolumeRoots(context: Context): List<File> {
    val roots = mutableListOf(Environment.getExternalStorageDirectory())
    for (volume in getAllStorageVolumes(context)) {
      getVolumePath(volume)?.let { path -> roots += File(path) }
    }
    return roots.distinctBy { storagePathKey(it.absolutePath) }
  }

  /**
   * Gets the physical path of a storage volume
   */
  fun getVolumePath(volume: StorageVolume): String? {
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val directory = volume.directory
        if (directory != null) {
          return directory.absolutePath
        }
      }

      val method = volume.javaClass.getMethod("getPath")
      val path = method.invoke(volume) as? String
      if (path != null) {
        return path
      }

      volume.uuid?.let { uuid ->
        val possiblePaths =
          listOf(
            "/storage/$uuid",
            "/mnt/media_rw/$uuid",
          )
        for (possiblePath in possiblePaths) {
          if (File(possiblePath).exists()) {
            return possiblePath
          }
        }
      }

      return null
    } catch (e: Exception) {
      Log.w(TAG, "Could not get volume path", e)
      return null
    }
  }
}
