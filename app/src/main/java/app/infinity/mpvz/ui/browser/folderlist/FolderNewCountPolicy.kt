/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.browser.folderlist

import app.infinity.mpvz.database.entities.PlaybackStateEntity
import app.infinity.mpvz.ui.player.isPlaybackStateWatched

/**
 * Applies the same explicit-mark, file-age and watched-threshold rules used by the video list.
 * A reset playback row is not itself a manual NEW mark; only the explicit override can force NEW.
 */
internal fun isVideoCountedAsNew(
  playbackState: PlaybackStateEntity?,
  durationSeconds: Long,
  videoDateModifiedSeconds: Long,
  currentTimeMillis: Long,
  newLabelDays: Int,
  watchedThreshold: Int,
  folderWatchedOverride: Boolean?,
  explicitlyMarkedUnwatched: Boolean,
  explicitlyMarkedWatched: Boolean,
  explicitlyMarkedNotNew: Boolean = false,
): Boolean {
  // Precedence: the video's own mark, then the folder's mark, then the playback row and the
  // watched threshold. "None" leaves no video mark, so the folder decides for it.
  if (explicitlyMarkedWatched) return false
  if (explicitlyMarkedUnwatched) return true
  if (explicitlyMarkedNotNew) return false
  when (folderWatchedOverride) {
    true -> return false
    false -> return true
    null -> Unit
  }
  val isWatched = isPlaybackStateWatched(playbackState, durationSeconds, watchedThreshold)
  val isRecent =
    newLabelDays == 0 ||
      currentTimeMillis - videoDateModifiedSeconds * 1000L <= newLabelDays.toLong() * 24L * 60L * 60L * 1000L

  return !isWatched && isRecent
}
