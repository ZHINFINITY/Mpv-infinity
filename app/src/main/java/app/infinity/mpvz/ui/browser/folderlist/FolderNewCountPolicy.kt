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
  explicitlyMarkedNone: Boolean = false,
): Boolean {
  // "Mark as None" clears the badge: the reset playback row written by that action must not be
  // read back as a fresh NEW video.
  if (explicitlyMarkedNone) return false
  // A manual mark outranks the persisted playback row, so marking a video/folder as new clears
  // the watched state even when the player had already saved hasBeenWatched for it.
  val isWatched =
    when {
      explicitlyMarkedWatched -> true
      explicitlyMarkedUnwatched -> false
      else -> isPlaybackStateWatched(playbackState, durationSeconds, watchedThreshold)
    }
  val isRecent =
    newLabelDays == 0 ||
      currentTimeMillis - videoDateModifiedSeconds * 1000L <= newLabelDays.toLong() * 24L * 60L * 60L * 1000L

  return when (folderWatchedOverride) {
    true -> explicitlyMarkedUnwatched && !isWatched
    false -> !explicitlyMarkedWatched && !isWatched
    null -> !isWatched && (explicitlyMarkedUnwatched || isRecent)
  }
}
