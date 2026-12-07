/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.browser.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.infinity.mpvz.R
import app.infinity.mpvz.database.entities.PlaylistEntity
import app.infinity.mpvz.database.repository.PlaylistRepository
import app.infinity.mpvz.domain.media.model.VideoFolder
import app.infinity.mpvz.ui.icons.Icons
import app.infinity.mpvz.utils.media.RadioM3uPlaylistPolicy
import app.infinity.mpvz.ui.player.ytdlp.YtdlpManager
import app.infinity.mpvz.ui.theme.AppShapeScale

/**
 * Card for displaying a playlist item
 *
 * @param playlist The playlist entity to display
 * @param itemCount Number of items in the playlist
 * @param onClick Action to perform when the card is clicked
 * @param onLongClick Action to perform when the card is long-pressed
 * @param onThumbClick Action to perform when the thumbnail is clicked
 * @param modifier Optional modifier for the card
 * @param isSelected Whether the card is in a selected state
 * @param isGridMode Whether the card should display in grid mode
 * @param thumbnail Optional thumbnail bitmap to display
 */
@Composable
fun PlaylistCard(
  playlist: PlaylistEntity,
  itemCount: Int,
  onClick: () -> Unit,
  onLongClick: () -> Unit,
  onThumbClick: () -> Unit,
  modifier: Modifier = Modifier,
  isSelected: Boolean = false,
  isGridMode: Boolean = false,
  isRadioM3u: Boolean = false,
  thumbnail: android.graphics.Bitmap? = null,
) {
  val isFavorites = playlist.name.equals(PlaylistRepository.FAVORITES_PLAYLIST_NAME, ignoreCase = true)
  // Classify radio by the stored policy/prefix before consulting the audio flag.
  val radioPlaylist = isRadioM3u || RadioM3uPlaylistPolicy.isStoredRadioName(playlist.name)
  val displayName =
    when {
      !isFavorites -> if (radioPlaylist) "◉ ${playlist.name.removePrefix("Radio/M3U ")}" else playlist.name
      playlist.isAudio -> stringResource(R.string.playlist_favorite_songs)
      else -> stringResource(R.string.playlist_favorite_videos)
    }
  // Convert playlist to VideoFolder format for FolderCard
  val folderModel =
    VideoFolder(
      bucketId = playlist.id.toString(),
      name = displayName,
      path = "", // Not used for playlists
      videoCount = itemCount,
      totalSize = 0, // Not tracked for playlists
      totalDuration = 0, // Not tracked for playlists
      lastModified = playlist.updatedAt / 1000,
    )

  // Create a custom chip renderer for playlist type
  val customChipRenderer: @Composable () -> Unit = {
    val isOnlinePlaylist =
      playlist.m3uSourceUrl?.let { source ->
        YtdlpManager.isPotentialPlaylistUrl(source) && YtdlpManager.requiresYtdlp(source)
      } == true
    val chipText =
      when {
        radioPlaylist -> if (itemCount == 1) "1 station" else "$itemCount stations"
        playlist.isZipPlaylist -> if (itemCount == 1) "ZIP · 1 entry" else "ZIP · $itemCount entries"
        isOnlinePlaylist -> stringResource(R.string.playlist_online_badge)
        playlist.isM3uPlaylist -> stringResource(R.string.stream_card_playlist_iptv)
        playlist.isAudio -> stringResource(R.string.stream_card_playlist_music)
        else -> stringResource(R.string.stream_card_playlist_video)
      }

    // Use Material Design theme colors
    val materialTheme = androidx.compose.material3.MaterialTheme.colorScheme
    val (chipColor, chipBgColor) =
      if (radioPlaylist) {
        Pair(materialTheme.tertiary, materialTheme.tertiaryContainer)
      } else {
        Pair(materialTheme.primary, materialTheme.primaryContainer)
      }

    androidx.compose.material3.Text(
      text = chipText,
      style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
      modifier =
        Modifier
          .background(
            chipBgColor,
            AppShapeScale.small,
          ).padding(horizontal = 8.dp, vertical = 4.dp),
      color = chipColor,
    )
  }

  val thumbnailBitmap = remember(thumbnail) { thumbnail?.asImageBitmap() }

  // Use the FolderCard component with playlist-specific customizations
  FolderCard(
    folder = folderModel,
    isSelected = isSelected,
    isRecentlyPlayed = false,
    onClick = onClick,
    onLongClick = onLongClick,
    onThumbClick = onThumbClick,
    showDateModified = true,
    customIcon = when {
      isFavorites -> Icons.RoundedFilled.Favorite
      playlist.isZipPlaylist -> Icons.RoundedFilled.FolderZip
      else -> Icons.RoundedFilled.PlaylistPlay
    },
    modifier = modifier,
    customChipContent = customChipRenderer,
    isGridMode = isGridMode,
    isAudioOnly = radioPlaylist,
    thumbnail = thumbnailBitmap,
  )
}
