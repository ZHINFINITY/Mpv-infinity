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
  forgotten: Boolean = false,
): Boolean {
  // Precedence: the video's own mark, then the folder's mark, then the playback row and the
  // watched threshold. "None" (forgotten) outranks the folder mark, but marking a folder watched
  // or unwatched clears that video's None override, so the folder applies to every video in it.
  // A manual/folder NEW lasts only until playback reaches the watched threshold.
  val rowWatched = isPlaybackStateWatched(playbackState, durationSeconds, watchedThreshold)
  if (forgotten) return false
  if (explicitlyMarkedWatched) return false
  if (explicitlyMarkedNotNew) return false
  if (explicitlyMarkedUnwatched) return !rowWatched
  when (folderWatchedOverride) {
    true -> return false
    false -> return !rowWatched
    null -> Unit
  }
  val isRecent =
    newLabelDays == 0 ||
      currentTimeMillis - videoDateModifiedSeconds * 1000L <= newLabelDays.toLong() * 24L * 60L * 60L * 1000L

  return !rowWatched && isRecent
}
