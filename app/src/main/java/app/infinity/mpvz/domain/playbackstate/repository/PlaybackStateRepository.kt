/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.domain.playbackstate.repository

import app.infinity.mpvz.database.entities.PlaybackStateEntity

interface PlaybackStateRepository {
  suspend fun upsert(
    playbackState: PlaybackStateEntity,
    writtenAt: Long = System.currentTimeMillis(),
  ): Boolean

  suspend fun insertIfAbsent(playbackState: PlaybackStateEntity): Boolean

  suspend fun getVideoDataByTitle(mediaTitle: String): PlaybackStateEntity?

  suspend fun getAllPlaybackStates(): List<PlaybackStateEntity>

  suspend fun resetAllVideoAspectSettings()

  suspend fun clearAllPlaybackStates()

  suspend fun deleteByTitle(
    mediaTitle: String,
    writtenBefore: Long = Long.MAX_VALUE,
  )

  suspend fun updateMediaTitle(
    oldTitle: String,
    newTitle: String,
    destinationFreshAfter: Long = 0L,
    sourceFreshAfter: Long = 0L,
  )
}
