/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 */
package app.infinity.mpvz.ui.browser.videolist

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.infinity.mpvz.R
import app.infinity.mpvz.database.entities.PlaybackStateEntity
import app.infinity.mpvz.ui.components.GlassModalBottomSheet
import app.infinity.mpvz.ui.icons.AppIcon
import app.infinity.mpvz.ui.icons.Icon
import app.infinity.mpvz.ui.icons.Icons

enum class VideoMarkAs {
  New,
  LastPlayed,
  Finished,

  /** Forget the video: no history entry, no resume position, no watched/new badge of its own. */
  None,
}

/** Playback fields changed by a manual mark; all audio/subtitle/display settings remain intact. */
internal fun playbackStateForMarkAs(
  current: PlaybackStateEntity,
  markAs: VideoMarkAs,
  durationSeconds: Int,
): PlaybackStateEntity =
  when (markAs) {
    VideoMarkAs.Finished -> current.copy(
      lastPosition = 0,
      timeRemaining = 0,
      hasBeenWatched = true,
    )
    VideoMarkAs.New -> current.copy(
      lastPosition = 0,
      timeRemaining = durationSeconds.coerceAtLeast(0),
      hasBeenWatched = false,
    )
    // "Last played" means it is the most recently played video, not that it was reset: keep the
    // saved resume position so the progress bar and "continue watching" still reflect it.
    VideoMarkAs.LastPlayed -> current.copy(hasBeenWatched = false)
    // "None" forgets the video: it starts from zero again and carries no badge of its own.
    VideoMarkAs.None -> current.copy(
      lastPosition = 0,
      timeRemaining = durationSeconds.coerceAtLeast(0),
      hasBeenWatched = false,
    )
  }

@Composable
fun MarkAsBottomSheet(
  onDismiss: () -> Unit,
  onMarkAs: (VideoMarkAs) -> Unit,
) {
  GlassModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
  ) {
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
      MarkAsBottomSheetItem(R.string.video_mark_as_new, Icons.RoundedFilled.NewReleases) {
        onMarkAs(VideoMarkAs.New)
      }
      MarkAsBottomSheetItem(R.string.video_mark_as_last_played, Icons.RoundedFilled.History) {
        onMarkAs(VideoMarkAs.LastPlayed)
      }
      MarkAsBottomSheetItem(R.string.video_mark_as_finished, Icons.RoundedFilled.CheckCircle) {
        onMarkAs(VideoMarkAs.Finished)
      }
      MarkAsBottomSheetItem(R.string.video_mark_as_none, Icons.RoundedFilled.Clear) {
        onMarkAs(VideoMarkAs.None)
      }
    }
  }
}

@Composable
private fun MarkAsBottomSheetItem(
  label: Int,
  icon: AppIcon,
  onClick: () -> Unit,
) {
  ListItem(
    headlineContent = { Text(stringResource(label)) },
    leadingContent = { Icon(icon, contentDescription = null) },
    modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
  )
}
