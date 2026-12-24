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

/**
 * Simplified storage permission utilities with MANAGE_EXTERNAL_STORAGE support.
 */
object PermissionUtils {
  private const val FILE_ACCESS_TAG = "FileAccessRequest"

  private var mediaRequestLauncher: ActivityResultLauncher<IntentSenderRequest>? = null
  private var resultOkCallback: () -> Unit = {}
  private var resultCancelledCallback: () -> Unit = {}
  private var pendingMediaAccessContinuation: CancellableContinuation<Boolean>? = null

  /**
   * Set the media access launcher from MainActivity.
   */
  fun setMediaAccessLauncher(launcher: ActivityResultLauncher<IntentSenderRequest>) {
    mediaRequestLauncher = launcher
  }

  fun clearMediaAccessLauncher(launcher: ActivityResultLauncher<IntentSenderRequest>) {
    if (mediaRequestLauncher === launcher) {
      mediaRequestLauncher = null
      val pending = pendingMediaAccessContinuation
      pendingMediaAccessContinuation = null
      resultOkCallback = {}
      resultCancelledCallback = {}
      // Complete the wait so a caller shielded from cancellation is not stranded when the
      // activity that owns the approval prompt goes away.
      if (pending != null && pending.isActive) {
        pending.resumeWith(Result.success(false))
      }
    }
  }

  /**
   * Handle result from MainActivity's launcher callback.
   */
  fun handleMediaAccessResult(resultCode: Int) {
    if (resultCode == Activity.RESULT_OK) {
      resultOkCallback()
    } else {
      resultCancelledCallback()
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
    requestMediaAccess(context, uris) { requested ->
      MediaStore.createWriteRequest(context.contentResolver, requested)
    }

  private suspend fun requestDeleteAccess(
    context: Context,
    uris: List<Uri>,
  ): Boolean =
    requestMediaAccess(context, uris) { requested ->
      MediaStore.createDeleteRequest(context.contentResolver, requested)
    }

  private suspend fun requestMediaAccess(
    context: Context,
    uris: List<Uri>,
    createRequest: (List<Uri>) -> PendingIntent,
  ): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || uris.isEmpty()) return true
    return withContext(Dispatchers.Main) {
      suspendCancellableCoroutine { continuation ->
        val launcher =
          mediaRequestLauncher ?: run {
            continuation.resumeWith(Result.success(false))
            return@suspendCancellableCoroutine
          }

        pendingMediaAccessContinuation?.let { previous ->
          if (previous.isActive) previous.resumeWith(Result.success(false))
        }
        pendingMediaAccessContinuation = continuation
        val complete: (Boolean) -> Unit = { granted ->
          if (pendingMediaAccessContinuation === continuation) {
            pendingMediaAccessContinuation = null
            resultOkCallback = {}
            resultCancelledCallback = {}
          }
          if (continuation.isActive) continuation.resumeWith(Result.success(granted))
        }
        resultOkCallback = { complete(true) }
        resultCancelledCallback = { complete(false) }
        continuation.invokeOnCancellation {
          if (pendingMediaAccessContinuation === continuation) {
            pendingMediaAccessContinuation = null
            resultOkCallback = {}
            resultCancelledCallback = {}
          }
        }

        try {
          val pendingIntent = createRequest(uris)
          launcher.launch(IntentSenderRequest.Builder(pendingIntent).build())
        } catch (e: Exception) {
          complete(false)
        }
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
    ): Pair<Int, Int> =
      withContext(Dispatchers.IO) {
        if (!BuildConfig.SCOPED_STORAGE_ONLY || hasManageStoragePermission()) {
          deleteVideosDirectly(context, videos)
        } else {
          deleteVideosScoped(context, videos)
        }
      }

    /**
     * Delete videos using direct file operations (requires MANAGE_EXTERNAL_STORAGE on Android 11+)
     */
    private suspend fun deleteVideosDirectly(
      context: Context,
      videos: List<Video>,
    ): Pair<Int, Int> =
      withContext(Dispatchers.IO) {
        var deleted = 0
        var failed = 0
        val deletedPaths = mutableListOf<String>()

        for (video in videos) {
          try {
            val file = File(video.path)
            if (file.exists() && file.delete()) {
              deleted++
              deletedPaths += video.path
              RecentlyPlayedOps.onVideoDeleted(video.path)
              PlaybackStateOps.onVideoDeleted(video.path)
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
            contentVideos.forEach { video ->
              deleted++
              RecentlyPlayedOps.onVideoDeleted(video.path)
              PlaybackStateOps.onVideoDeleted(video.path)
              Log.d(TAG, "✓ Deleted (scoped request): ${video.displayName}")
            }
          } else {
            failed += contentVideos.size
            Log.w(TAG, "✗ Delete request denied/cancelled for ${contentVideos.size} item(s)")
          }
        } else {
          for (video in contentVideos) {
            try {
              val rows = context.contentResolver.delete(video.uri, null, null)
              if (rows > 0) {
                deleted++
                RecentlyPlayedOps.onVideoDeleted(video.path)
                PlaybackStateOps.onVideoDeleted(video.path)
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
            if (!file.exists() || file.delete()) {
              deleted++
              deletedFilePaths += video.path
              RecentlyPlayedOps.onVideoDeleted(video.path)
              PlaybackStateOps.onVideoDeleted(video.path)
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

          if (oldFile.exists() && oldFile.renameTo(newFile)) {
            // The file has been moved; post-move bookkeeping failures must not report the
            // rename itself as failed.
            try {
              RecentlyPlayedOps.onVideoRenamed(context, oldFile.absolutePath, newFile.absolutePath)
              PlaybackStateOps.onVideoRenamed(oldFile.absolutePath, newFile.absolutePath)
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
          } else {
            Log.w(TAG, "✗ Rename failed: ${video.displayName}")
            Result.failure(IllegalStateException("Rename operation failed"))
          }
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
          val moved = moveSidecarNoReplace(source, destination)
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

    private fun moveSidecarNoReplace(source: File, destination: File): Result<Unit> {
      val sourcePath = source.toPath()
      val destinationPath = destination.toPath()
      return try {
        // link(2) fails atomically when the destination appears; rename(2) would replace it.
        java.nio.file.Files.createLink(destinationPath, sourcePath)
        try {
          java.nio.file.Files.delete(sourcePath)
        } catch (e: Exception) {
          runCatching { java.nio.file.Files.deleteIfExists(destinationPath) }
          throw e
        }
        Result.success(Unit)
      } catch (e: java.nio.file.FileAlreadyExistsException) {
        Result.failure(FileAlreadyExistsException(destination, null, "Target file already exists"))
      } catch (e: UnsupportedOperationException) {
        moveSidecarByReservation(source, destination)
      } catch (e: java.nio.file.FileSystemException) {
        if (destination.exists()) {
          Result.failure(FileAlreadyExistsException(destination, null, "Target file already exists"))
        } else {
          moveSidecarByReservation(source, destination)
        }
      } catch (e: Exception) {
        Result.failure(e)
      }
    }

    private fun moveSidecarByReservation(source: File, destination: File): Result<Unit> {
      val reserved =
        try {
          destination.createNewFile()
        } catch (e: Exception) {
          return Result.failure(e)
        }
      if (!reserved) {
        return Result.failure(FileAlreadyExistsException(destination, null, "Target file already exists"))
      }
      if (!source.renameTo(destination)) {
        runCatching { destination.delete() }
        return Result.failure(IllegalStateException("Rename operation failed"))
      }
      return Result.success(Unit)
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
                  file.extension.lowercase() in FileTypeUtils.AUDIO_EXTENSIONS)
            }.map { file ->
              file.absolutePath to File(destination, file.relativeTo(source).path).absolutePath
            }.toList()

        if (!source.renameTo(destination)) return@withContext false

        mediaPaths.forEach { (oldPath, newPath) ->
          RecentlyPlayedOps.onVideoRenamed(context, oldPath, newPath)
          PlaybackStateOps.onVideoRenamed(oldPath, newPath)
        }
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

          val updated = context.contentResolver.update(video.uri, values, null, null)
          if (updated > 0) {
            val oldPath = video.path
            val parent = File(oldPath).parentFile
            val newPath = parent?.let { File(it, newDisplayName).absolutePath } ?: oldPath

            // The MediaStore row has been updated; post-move bookkeeping failures must not
            // report the rename itself as failed.
            try {
              RecentlyPlayedOps.onVideoRenamed(context, oldPath, newPath)
              PlaybackStateOps.onVideoRenamed(oldPath, newPath)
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
