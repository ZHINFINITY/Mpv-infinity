/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.utils.media

import android.util.Log
import app.infinity.mpvz.domain.playbackstate.repository.PlaybackStateRepository
import app.infinity.mpvz.ui.player.PlaybackIdentity
import org.koin.java.KoinJavaComponent.inject
import java.io.File

/**
 * Utility for managing playback state when files are renamed or deleted.
 */
object PlaybackStateOps {
  private const val TAG = "PlaybackStateOps"
  private val repository: PlaybackStateRepository by inject(PlaybackStateRepository::class.java)

  /**
   * Called when a video file is renamed
   * Updates the playback state entry to use the new filename
   *
   * @param oldPath The original file path
   * @param newPath The new file path after renaming
   */
  suspend fun onVideoRenamed(
    oldPath: String,
    newPath: String,
  ): Boolean {
    if (oldPath.isBlank() || newPath.isBlank()) return true

    var success = true
    if (oldPath != newPath) {
      try {
        val oldKey = PlaybackIdentity.forLocalPath(oldPath)
        val newKey = PlaybackIdentity.forLocalPath(newPath)
        repository.updateMediaTitle(oldKey, newKey)
        PlaybackStateEvents.notifyChanged(newKey)
        Log.d(TAG, "✓ Updated path-keyed playback state for: $newPath")
      } catch (e: Exception) {
        success = false
        Log.w(TAG, "Failed to update path-keyed playback state: ${e.message}")
      }
    }

    try {
      val oldFileName = File(oldPath).name
      val newFileName = File(newPath).name

      // Only update legacy basename entries if the filename actually changed
      if (oldFileName != newFileName) {
        repository.updateMediaTitle(oldFileName, newFileName)
        PlaybackStateEvents.notifyChanged(newFileName)
        Log.d(TAG, "✓ Updated playback state: $oldFileName -> $newFileName")
      }
    } catch (e: Exception) {
      success = false
      Log.w(TAG, "Failed to update playback state: ${e.message}")
    }
    return success
  }

  /**
   * Called when a video file is deleted
   * Removes its playback state entries across path-based identities unique to this file path.
   * Legacy bare-filename rows are intentionally left untouched because other files with the same
   * display name can fall back to them.
   *
   * @param filePath The path of the deleted file
   */
  suspend fun onVideoDeleted(filePath: String) {
    if (filePath.isBlank()) return

    try {
      val keys =
        buildSet {
          addAll(PlaybackIdentity.localPathAliases(filePath))
          add(filePath)
        }
      keys.forEach { key ->
        repository.deleteByTitle(key)
      }
      Log.d(TAG, "✓ Deleted playback state for: $filePath (${keys.size} key(s))")
    } catch (e: Exception) {
      Log.w(TAG, "Failed to delete playback state: ${e.message}")
    }
  }
}
