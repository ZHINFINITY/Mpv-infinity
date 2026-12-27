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

/**
 * Utility for managing playback state when files are renamed or deleted.
 */
object PlaybackStateOps {
  private const val TAG = "PlaybackStateOps"
  private val repository: PlaybackStateRepository by inject(PlaybackStateRepository::class.java)

  /**
   * Called when a video file is renamed.
   * Moves path-keyed playback state to the new path.
   *
   * Legacy bare-filename rows are shared by other files with the same name. They are intentionally
   * left untouched and are not promoted into this file's path identity because they do not carry
   * proof that they belong to this file.
   *
   * @param oldPath The original file path
   * @param newPath The new file path after renaming
   * @param destinationFreshAfter State saved at newPath after this time belongs to the moved file
   */
  suspend fun onVideoRenamed(
    oldPath: String,
    newPath: String,
    destinationFreshAfter: Long = 0L,
    sourceFreshAfter: Long = 0L,
  ): Boolean {
    if (oldPath.isBlank() || newPath.isBlank()) return true
    if (oldPath == newPath) return true

    return try {
      val oldKey = PlaybackIdentity.forLocalPath(oldPath)
      val newKey = PlaybackIdentity.forLocalPath(newPath)
      repository.updateMediaTitle(oldKey, newKey, destinationFreshAfter, sourceFreshAfter)
      PlaybackStateEvents.notifyChanged(newKey)
      Log.d(TAG, "✓ Updated path-keyed playback state for: $newPath")
      true
    } catch (e: Exception) {
      Log.w(TAG, "Failed to update path-keyed playback state: ${e.message}")
      false
    }
  }

  /**
   * Called when a video file is deleted.
   * Removes its playback state entries across path-based identities unique to this file path.
   * Legacy bare-filename rows are intentionally left untouched because other files with the same
   * display name can fall back to them.
   *
   * @param filePath The path of the deleted file
   * @param writtenBefore Keep state saved after the delete started for a replacement file
   */
  suspend fun onVideoDeleted(
    filePath: String,
    writtenBefore: Long = Long.MAX_VALUE,
  ) {
    if (filePath.isBlank()) return

    try {
      val keys =
        buildSet {
          addAll(PlaybackIdentity.localPathAliases(filePath))
          add(filePath)
        }
      keys.forEach { key ->
        repository.deleteByTitle(key, writtenBefore)
      }
      Log.d(TAG, "✓ Deleted playback state for: $filePath (${keys.size} key(s))")
    } catch (e: Exception) {
      Log.w(TAG, "Failed to delete playback state: ${e.message}")
    }
  }
}
