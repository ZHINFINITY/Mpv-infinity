/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.preferences

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.infinity.mpvz.R
import app.infinity.mpvz.ui.icons.AppIcon
import app.infinity.mpvz.ui.icons.Icons

/**
 * Represents a customizable button in the player controls.
 * Now includes an icon for the preference UI.
 */
enum class PlayerButton(
  val icon: AppIcon,
) {
  BACK_ARROW(Icons.RoundedFilled.ArrowBack),
  VIDEO_TITLE(Icons.RoundedFilled.Title),
  BOOKMARKS_CHAPTERS(Icons.RoundedFilled.Bookmarks),
  PLAYBACK_SPEED(Icons.RoundedFilled.Speed),
  DECODER(Icons.RoundedFilled.DeveloperBoard),
  HDR_MODE(Icons.RoundedFilled.HdrOff),
  SCREEN_ROTATION(Icons.RoundedFilled.ScreenRotation),
  FRAME_NAVIGATION(Icons.RoundedFilled.Screenshot),
  VIDEO_ZOOM(Icons.RoundedFilled.ZoomIn),
  PICTURE_IN_PICTURE(Icons.RoundedFilled.PictureInPictureAlt),
  CAST(Icons.RoundedFilled.Cast),
  ASPECT_RATIO(Icons.RoundedFilled.AspectRatio),
  LOCK_CONTROLS(Icons.RoundedFilled.LockOpen),
  VIDEO_QUALITY(Icons.RoundedFilled.Hd),
  AUDIO_TRACK(Icons.RoundedFilled.Audiotrack),
  SUBTITLES(Icons.RoundedFilled.Subtitles),
  CLIP(Icons.RoundedFilled.ContentCut),
  MORE_OPTIONS(Icons.RoundedFilled.MoreVert),
  CURRENT_CHAPTER(Icons.RoundedFilled.Bookmarks), // <-- CHANGED ICON
  REPEAT_MODE(Icons.RoundedFilled.Repeat),
  SHUFFLE(Icons.RoundedFilled.Shuffle),
  MIRROR(Icons.RoundedFilled.Flip),
  VERTICAL_FLIP(Icons.RoundedFilled.Flip),
  AB_LOOP(Icons.RoundedFilled.Repeat),
  CUSTOM_SKIP(Icons.RoundedFilled.FastForward),
  BACKGROUND_PLAYBACK(Icons.RoundedFilled.Headset),
  AMBIENT_MODE(Icons.RoundedFilled.BlurOff),
  TIME_NETWORK(Icons.RoundedFilled.AccessTime),
  JUMP_TO_TIME(Icons.RoundedFilled.JumpToTime),
  EQUALIZER(Icons.RoundedFilled.Equalizer),
  NONE(Icons.RoundedFilled.Bookmarks),
  FRAME_INTERPOLATION(Icons.RoundedFilled.AutoAwesome),
  FRAME_INTERPOLATION_FPS(Icons.RoundedFilled.TargetFps),
  FX(Icons.RoundedFilled.AutoFixHigh),
}

/**
 * A list of all buttons that the user can choose from in the customization menu.
 * Excludes NONE (placeholder) and constant buttons (BACK_ARROW, VIDEO_TITLE).
 */
val allPlayerButtons =
  PlayerButton.values().filter {
    it != PlayerButton.NONE &&
      it != PlayerButton.BACK_ARROW &&
      it != PlayerButton.VIDEO_TITLE
  }

/**
 * Gets the human-readable label for a player button.
 */
@Composable
fun getPlayerButtonLabel(button: PlayerButton): String =
  when (button) {
    PlayerButton.BACK_ARROW -> stringResource(R.string.btn_label_back)
    PlayerButton.VIDEO_TITLE -> stringResource(R.string.btn_label_title)
    PlayerButton.BOOKMARKS_CHAPTERS -> stringResource(R.string.btn_label_bookmarks)
    PlayerButton.PLAYBACK_SPEED -> stringResource(R.string.btn_label_speed)
    PlayerButton.DECODER -> stringResource(R.string.btn_label_decoder)
    PlayerButton.HDR_MODE -> stringResource(R.string.btn_label_hdr)
    PlayerButton.SCREEN_ROTATION -> stringResource(R.string.btn_label_rotation)
    PlayerButton.FRAME_NAVIGATION -> stringResource(R.string.btn_label_frame_nav)
    PlayerButton.VIDEO_ZOOM -> stringResource(R.string.btn_label_zoom)
    PlayerButton.PICTURE_IN_PICTURE -> stringResource(R.string.btn_label_pip)
    PlayerButton.CAST -> stringResource(R.string.btn_label_cast)
    PlayerButton.ASPECT_RATIO -> stringResource(R.string.btn_label_aspect)
    PlayerButton.LOCK_CONTROLS -> stringResource(R.string.btn_label_lock)
    PlayerButton.VIDEO_QUALITY -> stringResource(R.string.player_video_quality_button)
    PlayerButton.AUDIO_TRACK -> stringResource(R.string.btn_label_audio)
    PlayerButton.SUBTITLES -> stringResource(R.string.btn_label_subtitles)
    PlayerButton.CLIP -> stringResource(R.string.clip_action)
    PlayerButton.MORE_OPTIONS -> stringResource(R.string.btn_label_more)
    PlayerButton.CURRENT_CHAPTER -> stringResource(R.string.btn_label_chapter)
    PlayerButton.REPEAT_MODE -> stringResource(R.string.btn_label_repeat_mode)
    PlayerButton.SHUFFLE -> stringResource(R.string.btn_label_shuffle)
    PlayerButton.MIRROR -> stringResource(R.string.btn_label_mirror)
    PlayerButton.VERTICAL_FLIP -> stringResource(R.string.btn_label_vertical_flip)
    PlayerButton.AB_LOOP -> stringResource(R.string.btn_label_ab_loop)
    PlayerButton.CUSTOM_SKIP -> stringResource(R.string.btn_label_custom_skip)
    PlayerButton.BACKGROUND_PLAYBACK -> stringResource(R.string.btn_label_background_playback)
    PlayerButton.AMBIENT_MODE -> stringResource(R.string.btn_label_ambient)
    PlayerButton.TIME_NETWORK -> stringResource(R.string.btn_label_time_network)
    PlayerButton.JUMP_TO_TIME -> stringResource(R.string.btn_label_jump_to_time)
    PlayerButton.EQUALIZER -> stringResource(R.string.btn_label_equalizer)
    PlayerButton.NONE -> stringResource(R.string.btn_label_none)
    PlayerButton.FRAME_INTERPOLATION -> stringResource(R.string.pref_decoder_mpvflow_title)
    PlayerButton.FRAME_INTERPOLATION_FPS -> stringResource(R.string.player_interpolation_target_fps)
    PlayerButton.FX -> "Effects"
  }
