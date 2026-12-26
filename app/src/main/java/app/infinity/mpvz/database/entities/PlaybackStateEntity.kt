/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.database.entities

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.ColumnInfo

@Entity
data class PlaybackStateEntity(
  @PrimaryKey val mediaTitle: String,
  val lastPosition: Int, // in seconds
  val playbackSpeed: Double,
  val videoZoom: Float = 0f,
  val sid: Int,
  val secondarySid: Int = -1, // Secondary subtitle track ID (-1 means disabled)
  val subDelay: Int,
  val subSpeed: Double,
  val aid: Int,
  val audioDelay: Int,
  val timeRemaining: Int = 0, // in seconds (duration - lastPosition)
  val externalSubtitles: String = "", // Comma-separated list of external subtitle URIs
  val hasBeenWatched: Boolean = false, // Persistent flag: true if video has ever reached the watched threshold
  val videoAspect: String = "Fit", // Per-video aspect mode
  val customAspectRatio: Float = -1f, // Per-video custom aspect ratio; negative means none
  val audioSelection: String? = null,
  val subtitleSelection: String? = null,
  val secondarySubtitleSelection: String? = null,
  @ColumnInfo(defaultValue = "-1") val secondarySubDelay: Int = -1,
  @ColumnInfo(defaultValue = "-1.0") val secondarySubSpeed: Double = -1.0,
  @ColumnInfo(defaultValue = "0") val updatedAt: Long = 0L,
)
