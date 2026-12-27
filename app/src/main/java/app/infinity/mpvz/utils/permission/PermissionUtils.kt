/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.utils.permission

import android.app.Activity
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.system.OsConstants
import android.util.Log
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import app.infinity.mpvz.BuildConfig
import app.infinity.mpvz.domain.media.model.Video
import app.infinity.mpvz.utils.history.RecentlyPlayedOps
import app.infinity.mpvz.utils.media.MediaLibraryEvents
import app.infinity.mpvz.utils.media.PlaybackStateOps
import app.infinity.mpvz.utils.storage.FileTypeUtils
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.PermissionState
import com.google.accompanist.permissions.PermissionStatus
import com.google.accompanist.permissions.rememberPermissionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Simplified storage permission utilities with MANAGE_EXTERNAL_STORAGE support.
 */
object PermissionUtils {
  private const val FILE_ACCESS_TAG = "FileAccessRequest"

  private class MediaAccessRequest(
    val uris: List<Uri>,
    val createRequest: (List<Uri>) -> PendingIntent,
    val continuation: CancellableContinuation<Boolean>,
  ) {
    @Volatile var cancelled = false
  }

  private var mediaRequestLauncher: ActivityResultLauncher<IntentSenderRequest>? = null
  private val mediaAccessQueue = ArrayDeque<MediaAccessRequest>()
  private var activeMediaAccessRequest: MediaAccessRequest? = null
  private var orphanedMediaAccessResult = false

  /**
   * Set the media access launcher from MainActivity.
   */
  fun setMediaAccessLauncher(launcher: ActivityResultLauncher<IntentSenderRequest>) {
    mediaRequestLauncher = launcher
    pumpMediaAccessRequests()
  }

  /**
   * Clears the launcher when its activity goes away. When the activity is recreated for a
   * configuration change, [keepPendingResult] keeps the outstanding prompt's ownership so its
   * late result is consumed by a tombstone instead of completing a newer request.
   */
  fun clearMediaAccessLauncher(
    launcher: ActivityResultLauncher<IntentSenderRequest>,
    keepPendingResult: Boolean = false,
  ) {
    if (mediaRequestLauncher === launcher) {
      mediaRequestLauncher = null
      // Complete every wait so shielded callers are not stranded when the activity that owns
      // the approval prompt goes away.
      activeMediaAccessRequest?.let { request ->
        activeMediaAccessRequest = null
        completeMediaAccess(request, false)
        if (keepPendingResult) {
          orphanedMediaAccessResult = true
        }
      }
      if (!keepPendingResult) {
        orphanedMediaAccessResult = false
      }
      while (mediaAccessQueue.isNotEmpty()) {
        completeMediaAccess(mediaAccessQueue.removeFirst(), false)
      }
    }
  }

  /**
   * Handle result from MainActivity's launcher callback.
   */
  fun handleMediaAccessResult(resultCode: Int) {
    if (orphanedMediaAccessResult) {
      // Result belongs to the request that was abandoned across activity recreation.
      orphanedMediaAccessResult = false
      pumpMediaAccessRequests()
      return
    }
    val request = activeMediaAccessRequest ?: return
    activeMediaAccessRequest = null
    completeMediaAccess(request, resultCode == Activity.RESULT_OK)
    pumpMediaAccessRequests()
  }

  private fun completeMediaAccess(request: MediaAccessRequest, granted: Boolean) {
    if (!request.cancelled && request.continuation.isActive) {
      request.continuation.resumeWith(Result.success(granted))
    }
  }

  /**
   * Launches queued approval prompts one at a time. The active slot stays owned until the system
   * result arrives, even when its caller is cancelled, so a result never completes another waiter.
   */
  private fun pumpMediaAccessRequests() {
    if (activeMediaAccessRequest != null || orphanedMediaAccessResult) return
    while (mediaAccessQueue.isNotEmpty()) {
      val request = mediaAccessQueue.removeFirst()
      if (request.cancelled) continue
      val launcher = mediaRequestLauncher
      if (launcher == null) {
        completeMediaAccess(request, false)
        continue
      }
      activeMediaAccessRequest = request
      try {
        val pendingIntent = request.createRequest(request.uris)
        launcher.launch(IntentSenderRequest.Builder(pendingIntent).build())
      } catch (e: Exception) {
        activeMediaAccessRequest = null
        completeMediaAccess(request, false)
        continue
      }
      return
    }
  }

  suspend fun requestScopedWriteAccess(
    context: Context,
    uris: List<Uri>,
  ): Boolean = requestWriteAccess(context, uris)

  suspend fun requestScopedDeleteAccess(
    context: Context,
    uris: List<Uri>,
  ): Boolean = requestDeleteAccess(context, uris)

  private suspend fun requestWriteAccess(
    context: Context,
    uris: List<Uri>,
  ): Boolean =
    requestMediaAccess(uris) { requested ->
      MediaStore.createWriteRequest(context.contentResolver, requested)
    }

  private suspend fun requestDeleteAccess(
    context: Context,
    uris: List<Uri>,
  ): Boolean =
    requestMediaAccess(uris) { requested ->
      MediaStore.createDeleteRequest(context.contentResolver, requested)
    }

  private suspend fun requestMediaAccess(
    uris: List<Uri>,
    createRequest: (List<Uri>) -> PendingIntent,
  ): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || uris.isEmpty()) return true
    return withContext(Dispatchers.Main.immediate) {
      suspendCancellableCoroutine { continuation ->
        val request = MediaAccessRequest(uris, createRequest, continuation)
        continuation.invokeOnCancellation { request.cancelled = true }
        mediaAccessQueue.addLast(request)
        pumpMediaAccessRequests()
      }
    }
  }

  /**
   * Returns READ_EXTERNAL_STORAGE permission for all Android versions.
   * On Android 11+, MANAGE_EXTERNAL_STORAGE provides full file access.
   */
  fun getStoragePermission(audioOnly: Boolean = false): String =
    when {
      Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q -> {
        // Legacy storage on Android 10 and below needs write access for file management.
        android.Manifest.permission.WRITE_EXTERNAL_STORAGE
      }

      Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
        // Android 13+: request media-specific permission.
        // Audio-only browsers (e.g. Music > Folders) need READ_MEDIA_AUDIO, not READ_MEDIA_VIDEO,
        // or MediaStore audio queries return nothing even though the user "granted" access.
        if (audioOnly) {
          android.Manifest.permission.READ_MEDIA_AUDIO
        } else {
          android.Manifest.permission.READ_MEDIA_VIDEO
        }
      }

      else -> android.Manifest.permission.READ_EXTERNAL_STORAGE
    }

  /**
   * Creates a permission state for storage access.
   */
  @OptIn(ExperimentalPermissionsApi::class)
  @Composable
  fun rememberStoragePermissionState(audioOnly: Boolean = false): PermissionState =
    rememberPermissionState(getStoragePermission(audioOnly))

  /**
   * Handles storage permission and invokes [onPermissionGranted] when granted.
   * On Android 11+, also checks MANAGE_EXTERNAL_STORAGE permission.
   *
   * @param audioOnly When true, requests READ_MEDIA_AUDIO instead of READ_MEDIA_VIDEO on Android 13+,
   * for screens that only browse the audio library (e.g. Music > Folders).
   */
  @OptIn(ExperimentalPermissionsApi::class)
  @Composable
  fun handleStoragePermission(
    audioOnly: Boolean = false,
    onPermissionGranted: () -> Unit,
  ): PermissionState {
    val permissionState = rememberStoragePermissionState(audioOnly)
    val context = LocalContext.current
    var lifecycleTrigger by remember { mutableIntStateOf(0) }

    // Re-check permission when app resumes from Settings
    DisposableEffect(Unit) {
      val lifecycleOwner = context as? LifecycleOwner
      val observer =
        LifecycleEventObserver { _, event ->
          if (event == Lifecycle.Event.ON_RESUME) {
            lifecycleTrigger++
          }
        }
      lifecycleOwner?.lifecycle?.addObserver(observer)
      onDispose {
        lifecycleOwner?.lifecycle?.removeObserver(observer)
      }
    }

    // Wrap permission state to consider MANAGE_EXTERNAL_STORAGE on Android 11+
    val effectivePermissionState =
      remember(permissionState.status, lifecycleTrigger) {
        if (!BuildConfig.SCOPED_STORAGE_ONLY && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
          if (android.os.Environment.isExternalStorageManager()) {
            object : PermissionState {
              override val permission = permissionState.permission
              override val status = PermissionStatus.Granted

              override fun launchPermissionRequest() = permissionState.launchPermissionRequest()
            }
          } else {
            object : PermissionState {
              override val permission = permissionState.permission
              override val status = PermissionStatus.Denied(false)

              override fun launchPermissionRequest() = permissionState.launchPermissionRequest()
            }
          }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
          android.os.Environment.isExternalStorageManager()
        ) {
          object : PermissionState {
            override val permission = permissionState.permission
            override val status = PermissionStatus.Granted

            override fun launchPermissionRequest() = permissionState.launchPermissionRequest()
          }
        } else {
          permissionState
        }
      }

    LaunchedEffect(effectivePermissionState.status) {
      if (effectivePermissionState.status == PermissionStatus.Granted) {
        onPermissionGranted()
      }
    }

    return effectivePermissionState
  }

  // --------------------------------------------------------------------------
  // Storage operations (automatically uses scoped storage or direct file access)
  // --------------------------------------------------------------------------

  object StorageOps {
    private const val TAG = "StorageOps"

    /**
     * Check if MANAGE_EXTERNAL_STORAGE permission is available and granted
     */
    private fun hasManageStoragePermission(): Boolean =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        android.os.Environment.isExternalStorageManager()
      } else {
        true // Pre-Android 11 devices don't need this permission
      }

    /**
     * Delete videos using direct file operations (requires MANAGE_EXTERNAL_STORAGE on Android 11+)
     */
    suspend fun deleteVideos(
      context: Context,
      videos: List<Video>,
      onDeleted: (suspend (Video) -> Unit)? = null,
    ): Pair<Int, Int> =
      withContext(Dispatchers.IO) {
        if (!BuildConfig.SCOPED_STORAGE_ONLY || hasManageStoragePermission()) {
          deleteVideosDirectly(context, videos, onDeleted)
        } else {
          deleteVideosScoped(context, videos, onDeleted)
        }
      }

    private suspend fun handleDeletedVideo(
      video: Video,
      onDeleted: (suspend (Video) -> Unit)?,
      deletedAt: Long,
    ) {
      if (onDeleted != null) {
        onDeleted(video)
      } else {
        RecentlyPlayedOps.onVideoDeleted(video.path, deletedAt)
        PlaybackStateOps.onVideoDeleted(video.path, deletedAt)
      }
    }

    /**
     * Delete videos using direct file operations (requires MANAGE_EXTERNAL_STORAGE on Android 11+)
     */
    private suspend fun deleteVideosDirectly(
      context: Context,
      videos: List<Video>,
      onDeleted: (suspend (Video) -> Unit)?,
    ): Pair<Int, Int> =
      withContext(Dispatchers.IO) {
        var deleted = 0
        var failed = 0
        val deletedPaths = mutableListOf<String>()

        for (video in videos) {
          try {
            val file = File(video.path)
            val deletedAt = System.currentTimeMillis()
            if (file.exists() && file.delete()) {
              deleted++
              deletedPaths += video.path
              handleDeletedVideo(video, onDeleted, deletedAt)
              Log.d(TAG, "✓ Deleted: ${video.displayName}")
            } else {
              failed++
              Log.w(TAG, "✗ Failed to delete: ${video.displayName}")
            }
          } catch (e: Exception) {
            failed++
            Log.e(TAG, "✗ Error deleting ${video.displayName}", e)
          }
        }

        // Notify that media library has changed
        if (deleted > 0) {
          scanChangedPaths(context, deletedPaths)
          MediaLibraryEvents.notifyChanged()
        }

        Pair(deleted, failed)
      }

    /**
     * Delete videos via scoped storage (Play Store flavor / no MANAGE_EXTERNAL_STORAGE)
     */
    private suspend fun deleteVideosScoped(
      context: Context,
      videos: List<Video>,
      onDeleted: (suspend (Video) -> Unit)?,
    ): Pair<Int, Int> =
      withContext(Dispatchers.IO) {
        var deleted = 0
        var failed = 0
        val deletedFilePaths = mutableListOf<String>()

        val contentVideos = videos.filter { it.uri.scheme == "content" }
        val fileVideos = videos.filter { it.uri.scheme != "content" }

        if (contentVideos.isNotEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
          val granted = requestDeleteAccess(context, contentVideos.map { it.uri })
          if (granted) {
            val deletedAt = System.currentTimeMillis()
            contentVideos.forEach { video ->
              deleted++
              handleDeletedVideo(video, onDeleted, deletedAt)
              Log.d(TAG, "✓ Deleted (scoped request): ${video.displayName}")
            }
          } else {
            failed += contentVideos.size
            Log.w(TAG, "✗ Delete request denied/cancelled for ${contentVideos.size} item(s)")
          }
        } else {
          for (video in contentVideos) {
            try {
              val deletedAt = System.currentTimeMillis()
              val rows = context.contentResolver.delete(video.uri, null, null)
              if (rows > 0) {
                deleted++
                handleDeletedVideo(video, onDeleted, deletedAt)
                Log.d(TAG, "✓ Deleted (scoped): ${video.displayName}")
              } else {
                failed++
                Log.w(TAG, "✗ Failed to delete (scoped): ${video.displayName}")
              }
            } catch (e: Exception) {
              failed++
              Log.e(TAG, "✗ Error deleting (scoped) ${video.displayName}", e)
            }
          }
        }

        for (video in fileVideos) {
          try {
            val file = File(video.path)
            val deletedAt = System.currentTimeMillis()
            if (!file.exists() || file.delete()) {
              deleted++
              deletedFilePaths += video.path
              handleDeletedVideo(video, onDeleted, deletedAt)
              Log.d(TAG, "✓ Deleted (file fallback): ${video.displayName}")
            } else {
              failed++
              Log.w(TAG, "✗ Failed to delete (file fallback): ${video.displayName}")
            }
          } catch (e: Exception) {
            failed++
            Log.e(TAG, "✗ Error deleting (file fallback) ${video.displayName}", e)
          }
        }

        if (deleted > 0) {
          scanChangedPaths(context, deletedFilePaths)
          MediaLibraryEvents.notifyChanged()
        }

        Pair(deleted, failed)
      }

    /**
     * Rename video using direct file operations (requires MANAGE_EXTERNAL_STORAGE on Android 11+)
     */
    suspend fun renameVideo(
      context: Context,
      video: Video,
      newDisplayName: String,
    ): Result<Unit> =
      withContext(Dispatchers.IO) {
        if (!isValidFileName(newDisplayName)) {
          return@withContext Result.failure(IllegalArgumentException("Invalid file name"))
        }
        if (!BuildConfig.SCOPED_STORAGE_ONLY || hasManageStoragePermission()) {
          renameVideoDirectly(context, video, newDisplayName)
        } else {
          renameVideoScoped(context, video, newDisplayName)
        }
      }

    /**
     * Rename video using direct file operations (requires MANAGE_EXTERNAL_STORAGE on Android 11+)
     */
    private suspend fun renameVideoDirectly(
      context: Context,
      video: Video,
      newDisplayName: String,
    ): Result<Unit> =
      withContext(Dispatchers.IO) {
        try {
          val oldFile = File(video.path)
          val newFile = File(oldFile.parentFile, newDisplayName)

          if (oldFile.absolutePath == newFile.absolutePath) {
            return@withContext Result.success(Unit)
          }

          if (newFile.exists()) {
            return@withContext Result.failure(FileAlreadyExistsException(newFile, null, "Target file already exists"))
          }

          if (!oldFile.exists()) {
            Log.w(TAG, "✗ Rename failed: ${video.displayName}")
            return@withContext Result.failure(IllegalStateException("Rename operation failed"))
          }
          val renameStartedAt = System.currentTimeMillis()
          val moved = moveFileNoReplace(oldFile, newFile)
          if (moved.isFailure) {
            Log.w(TAG, "✗ Rename failed: ${video.displayName}: ${moved.exceptionOrNull()?.message}")
            return@withContext moved
          }
          // The file has been moved; post-move bookkeeping failures must not report the
          // rename itself as failed.
          try {
            RecentlyPlayedOps.onVideoRenamed(
              context,
              oldFile.absolutePath,
              newFile.absolutePath,
              renameStartedAt,
            )
            MediaLibraryEvents.notifyChanged()
            Log.d(TAG, "✓ Renamed: ${video.displayName} -> $newDisplayName")
          } catch (e: Exception) {
            Log.w(TAG, "Post-rename bookkeeping failed for $newDisplayName: ${e.message}")
          }
          try {
            android.media.MediaScannerConnection.scanFile(
              context,
              arrayOf(oldFile.absolutePath, newFile.absolutePath),
              null,
              null,
            )
          } catch (e: Exception) {
            Log.w(TAG, "Media scan failed after rename: ${e.message}")
          }
          Result.success(Unit)
        } catch (e: Exception) {
          Log.e(TAG, "✗ Error renaming ${video.displayName}", e)
          Result.failure(e)
        }
      }

    /**
     * Rename a sidecar file (e.g. a subtitle) on disk. Sidecars are plain files, not MediaStore
     * entries, so this renames directly and triggers a media scan for the affected paths.
     */
    suspend fun renameSidecarFile(
      context: Context,
      sourcePath: String,
      newDisplayName: String,
    ): Result<Unit> =
      withContext(Dispatchers.IO) {
        try {
          if (!isValidFileName(newDisplayName)) {
            return@withContext Result.failure(IllegalArgumentException("Invalid file name"))
          }
          val source = File(sourcePath)
          val parent = source.parentFile
            ?: return@withContext Result.failure(IllegalStateException("No parent directory"))
          val destination = File(parent, newDisplayName)
          if (source.absolutePath == destination.absolutePath) {
            return@withContext Result.success(Unit)
          }
          if (!source.exists()) {
            return@withContext Result.failure(IllegalStateException("Source file does not exist"))
          }
          val moved = moveFileNoReplace(source, destination)
          if (moved.isFailure) {
            return@withContext moved
          }
          try {
            scanChangedPaths(context, listOf(source.absolutePath, destination.absolutePath))
            MediaLibraryEvents.notifyChanged()
          } catch (c: CancellationException) {
            throw c
          } catch (e: Exception) {
            Log.w(TAG, "Post-rename bookkeeping failed for $newDisplayName: ${e.message}")
          }
          Result.success(Unit)
        } catch (c: CancellationException) {
          throw c
        } catch (e: Exception) {
          Log.e(TAG, "✗ Error renaming sidecar $sourcePath", e)
          Result.failure(e)
        }
      }

    private fun moveFileNoReplace(source: File, destination: File): Result<Unit> {
      // renameat2(RENAME_NOREPLACE) makes the whole transition atomic: no partial link state
      // and no pathname-based delete that could remove another writer's replacement.
      val error = StorageRenameNative.renameNoReplace(source.absolutePath, destination.absolutePath)
      return when (error) {
        0 -> Result.success(Unit)
        OsConstants.EEXIST ->
          Result.failure(FileAlreadyExistsException(destination, null, "Target file already exists"))
        OsConstants.EINVAL,
        OsConstants.ENOSYS,
        OsConstants.EOPNOTSUPP,
        OsConstants.EPERM ->
          Result.failure(
            IllegalStateException("Storage does not support atomic no-overwrite rename"),
          )
        else -> Result.failure(IOException("Atomic rename failed (errno=$error)"))
      }
    }

    /** Probes the atomic no-overwrite rename on the target directory with temporary files. */
    suspend fun supportsSidecarMove(directoryPath: String): Boolean =
      withContext(Dispatchers.IO) {
        if (directoryPath.isBlank()) return@withContext false
        val directory = File(directoryPath)
        if (!directory.isDirectory) return@withContext false
        val token = java.util.UUID.randomUUID().toString()
        val source = File(directory, ".mpvz-rename-probe-$token.src")
        val target = File(directory, ".mpvz-rename-probe-$token.dst")
        var createdSource = false
        var tokenWritten = false
        var moved = false
        try {
          if (!source.createNewFile()) return@withContext false
          createdSource = true
          source.writeText(token)
          tokenWritten = true
          moved = StorageRenameNative.renameNoReplace(source.absolutePath, target.absolutePath) == 0
          moved
        } catch (e: Exception) {
          false
        } finally {
          // Delete only the entry this probe created, and only after its content matches the
          // probe token (or a non-empty partial token when the write itself failed).
          if (moved) {
            deleteProbeFileIfOwned(target, token, allowPartialToken = false)
          } else if (createdSource) {
            deleteProbeFileIfOwned(source, token, allowPartialToken = !tokenWritten)
          }
        }
      }

    private fun deleteProbeFileIfOwned(file: File, token: String, allowPartialToken: Boolean) {
      runCatching {
        if (!file.isFile) return@runCatching
        val length = file.length()
        if (length > token.length.toLong() * 2L) return@runCatching
        val content = file.readText()
        val owned =
          content == token ||
            (allowPartialToken && content.isNotEmpty() && token.startsWith(content))
        if (owned) file.delete()
      }
    }

    suspend fun renameFolder(
      context: Context,
      sourcePath: String,
      newName: String,
    ): Boolean =
      withContext(Dispatchers.IO) {
        val source = File(sourcePath)
        val parent = source.parentFile ?: return@withContext false
        if (!isValidFileName(newName)) return@withContext false
        val destination = File(parent, newName)
        if (!source.isDirectory) return@withContext false
        if (source.absolutePath == destination.absolutePath) return@withContext true
        if (destination.exists()) return@withContext false

        val mediaPaths =
          source
            .walkTopDown()
            .filter { file ->
              file.isFile &&
                (file.extension.lowercase() in FileTypeUtils.VIDEO_EXTENSIONS ||
                  file.extension.lowercase() in FileTypeUtils.AUDIO_EXTENSIONS ||
                  FileTypeUtils.isVcdDatFile(file))
            }.map { file ->
              file.absolutePath to File(destination, file.relativeTo(source).path).absolutePath
            }.toList()

        if (!RecentlyPlayedOps.beginFolderRename(context, mediaPaths)) return@withContext false
        var moved = false
        try {
          moved = source.renameTo(destination)
        } finally {
          RecentlyPlayedOps.completeFolderRename(context, mediaPaths, moved = moved)
        }
        if (!moved) return@withContext false

        scanChangedPaths(context, mediaPaths.flatMap { (oldPath, newPath) -> listOf(oldPath, newPath) })
        MediaLibraryEvents.notifyChanged()
        true
      }

    private fun scanChangedPaths(
      context: Context,
      paths: Collection<String>,
    ) {
      if (paths.isEmpty()) return
      runCatching {
        android.media.MediaScannerConnection.scanFile(context, paths.distinct().toTypedArray(), null, null)
      }.onFailure { error ->
        Log.w(TAG, "Media scan failed after storage operation", error)
      }
    }

    private fun isValidFileName(name: String): Boolean =
      name.isNotBlank() &&
        name != "." &&
        name != ".." &&
        '/' !in name &&
        '\\' !in name &&
        '\u0000' !in name

    /**
     * Rename video via MediaStore update (scoped storage path)
     */
    private suspend fun renameVideoScoped(
      context: Context,
      video: Video,
      newDisplayName: String,
    ): Result<Unit> =
      withContext(Dispatchers.IO) {
        try {
          if (video.uri.scheme != "content") {
            return@withContext renameVideoDirectly(context, video, newDisplayName)
          }

          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val granted = requestWriteAccess(context, listOf(video.uri))
            if (!granted) {
              Log.w(TAG, "✗ Rename request denied/cancelled: ${video.displayName}")
              return@withContext Result.failure(SecurityException("Rename permission denied"))
            }
          }

          val currentFile = File(video.path)
          val targetFile = currentFile.parentFile?.let { File(it, newDisplayName) }
          if (newDisplayName == video.displayName) {
            return@withContext Result.success(Unit)
          }
          if (
            targetFile != null &&
              targetFile.exists() &&
              targetFile.absolutePath != currentFile.absolutePath
          ) {
            return@withContext Result.failure(
              FileAlreadyExistsException(targetFile, null, "Target file already exists"),
            )
          }

          val values =
            ContentValues().apply {
              put(MediaStore.MediaColumns.DISPLAY_NAME, newDisplayName)
            }

          val renameStartedAt = System.currentTimeMillis()
          val updated = context.contentResolver.update(video.uri, values, null, null)
          if (updated > 0) {
            val oldPath = video.path
            val parent = File(oldPath).parentFile
            val newPath = parent?.let { File(it, newDisplayName).absolutePath } ?: oldPath

            // The MediaStore row has been updated; post-move bookkeeping failures must not
            // report the rename itself as failed.
            try {
              RecentlyPlayedOps.onVideoRenamed(context, oldPath, newPath, renameStartedAt)
              MediaLibraryEvents.notifyChanged()
              Log.d(TAG, "✓ Renamed (scoped): ${video.displayName} -> $newDisplayName")
            } catch (e: Exception) {
              Log.w(TAG, "Post-rename bookkeeping failed (scoped) for $newDisplayName: ${e.message}")
            }
            Result.success(Unit)
          } else {
            Log.w(TAG, "✗ Rename failed (scoped): ${video.displayName}")
            Result.failure(IllegalStateException("Rename operation failed"))
          }
        } catch (e: Exception) {
          Log.e(TAG, "✗ Error renaming (scoped) ${video.displayName}", e)
          Result.failure(e)
        }
      }
  }
}
