/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.browser.music

import android.net.Uri
import androidx.compose.runtime.Immutable

/** Shared defaults for music-browser artwork; persisted user values are never changed. */
object MusicThumbnailDefaults {
  const val DEFAULT_DP = 100
  const val MIN_DP = 48

  /** Keeps custom values while preventing an oversized thumbnail on narrow list rows. */
  fun boundedForList(requestedDp: Int, availableWidthDp: Int): Int =
    requestedDp.coerceAtLeast(MIN_DP).coerceAtMost(
      (availableWidthDp * 0.35f).toInt().coerceAtLeast(MIN_DP),
    )
}

@Immutable
enum class MusicTab(val title: String) {
  SONGS("Songs"),
  ALBUMS("Albums"),
  ARTISTS("Artists"),
  PLAYLISTS("Playlists"),
  FOLDERS("Folders");

  companion object {
    val defaultTabs = entries.toList()
  }
}

@Immutable
data class MusicSong(
  val id: Long,
  val title: String,
  val artist: String,
  val album: String,
  val albumId: Long,
  val durationMs: Long,
  val path: String,
  val uri: Uri,
  val dateAdded: Long,
  val trackNumber: Int = 0,
  val year: Int = 0,
  val albumArtUri: Uri? = null,
  val size: Long = 0L
)

@Immutable
data class MusicAlbum(
  val id: Long,
  val title: String,
  val artist: String,
  val songCount: Int,
  val year: Int = 0,
  val albumArtUri: Uri? = null,
  val coverTrackUri: Uri? = null,
  val coverTrackPath: String? = null,
)

@Immutable
data class MusicArtist(
  val id: Long,
  val name: String,
  val songCount: Int,
  val albumCount: Int = 0
)

@Immutable
enum class MusicSortField(val displayName: String) {
  TITLE("Title"),
  ARTIST("Artist"),
  ALBUM("Album"),
  DURATION("Duration"),
  DATE_ADDED("Date Added"),
  TRACK_COUNT("Track Count"),
  YEAR("Year")
}

@Immutable
enum class MusicSortOrder {
  ASCENDING,
  DESCENDING
}

@Immutable
enum class MusicViewMode {
  LIST,
  GRID
}
