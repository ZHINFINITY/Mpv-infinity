/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.preferences

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import app.infinity.mpvz.preferences.preference.PreferenceStore
import app.infinity.mpvz.preferences.preference.getEnum
import app.infinity.mpvz.ui.theme.AppTheme
import app.infinity.mpvz.ui.theme.DarkMode
import app.infinity.mpvz.ui.theme.spacing
import kotlinx.collections.immutable.ImmutableList

class AppearancePreferences(
  preferenceStore: PreferenceStore,
) {
  val showProfileTab = preferenceStore.getBoolean("show_profile_tab", true)
  val profileName = preferenceStore.getString("profile_name", "")
  val profileImagePath = preferenceStore.getString("profile_image_path", "")
  val profileSectionOrder = preferenceStore.profileLayoutOrder("profile_section_order", ProfileSection.entries.map { it.name })
  val profileHiddenSections = preferenceStore.getStringSet("profile_hidden_sections")
  val darkMode = preferenceStore.getEnum("dark_mode", DarkMode.System)
  // Monochrome is the neutral first-install experience; a persisted user choice always wins.
  val appTheme = preferenceStore.getEnum("app_theme", AppTheme.Monochrome)
  val customThemes = preferenceStore.getObject(
    key = "custom_themes",
    defaultValue = emptyList<CustomThemeData>(),
    serializer = CustomThemeCodec::encode,
    deserializer = CustomThemeCodec::decode,
  )
  val activeCustomThemeId = preferenceStore.getString("active_custom_theme_id", "")
  val amoledMode = preferenceStore.getBoolean("amoled_mode", false)
  val liquidGlassSurfaces = preferenceStore.getBoolean("liquid_glass_surfaces", false)
  val glassSurfaceOpacity = preferenceStore.getFloat("glass_surface_opacity", 0.88f)
  val glassSurfaceHighlight = preferenceStore.getFloat("glass_surface_highlight", 0.18f)
  val glassFrostStrength = preferenceStore.getFloat("glass_frost_strength", 1f)
  val glassRefractionStrength = preferenceStore.getFloat("glass_refraction_strength", 1f)
  val glassDepthStrength = preferenceStore.getFloat("glass_depth_strength", 1f)
  val glassMotionIntensity = preferenceStore.getFloat("glass_motion_intensity", 1f)
  // Lit edge (rim light) tuning, see GlassRimLightPolicy for ranges and defaults.
  val glassRimStrength = preferenceStore.getFloat("glass_rim_strength", 1f)
  val glassRimWidth = preferenceStore.getFloat("glass_rim_width", 1.2f)
  val glassRimSoftness = preferenceStore.getFloat("glass_rim_softness", 0.5f)
  val lensRefraction = preferenceStore.getFloat("lens_refraction", 1f)
  val lensDepth = preferenceStore.getFloat("lens_depth", 1f)
  val colourEdge = preferenceStore.getBoolean("lens_colour_edge", true)
  val betterLiquidGlass = preferenceStore.getBoolean("better_liquid_glass", false)
  val useSystemFont = preferenceStore.getBoolean("use_system_font", false)
  val animateInfinityLogo = preferenceStore.getBoolean("animate_infinity_logo", true)
  val unlimitedNameLines = preferenceStore.getBoolean("unlimited_name_lines", false)
  val hidePlayerButtonsBackground = preferenceStore.getBoolean("hide_player_buttons_background", false)
  val showMediaBadges = preferenceStore.getBoolean("show_media_badges", true)
  // Badge pack used by the video player's badge strip; "text" keeps the built-in asset badges.
  val videoBadgeStyle = preferenceStore.getString("video_badge_style", "text")
  // Scrolls the badge strip sideways so badges clipped by the title pill come into view.
  val autoScrollMediaBadges = preferenceStore.getBoolean("auto_scroll_media_badges", false)
  val forceDarkPlayerButtonsBackground = preferenceStore.getBoolean("force_dark_player_buttons_background", false)
  val showUnplayedOldVideoLabel = preferenceStore.getBoolean("show_unplayed_old_video_label", true)
  val unplayedOldVideoDays = preferenceStore.getInt("unplayed_old_video_days", 7)
  val showNetworkThumbnails = preferenceStore.getBoolean("show_network_thumbnails", false)
  val seekbarStyle = preferenceStore.getEnum("seekbar_style", SeekbarStyle.Thick)
  val playerControlsTheme = preferenceStore.getEnum("player_controls_theme", PlayerControlsTheme.Classic)
  val showSeekbarOuterContainer = preferenceStore.getBoolean("show_seekbar_outer_container", false)
  // Keep the legacy key so saved placement choices from older versions remain intact.
  val playbackControlsPosition =
    preferenceStore.getEnum("portrait_playback_controls_position", PlaybackControlsPosition.AboveSeekbar)
  val timeNetworkPillExpanded = preferenceStore.getBoolean("time_network_pill_expanded", false)
  val showHomeTab = preferenceStore.getBoolean("show_home_tab", true)
  val showMusicTab = preferenceStore.getBoolean("show_music_tab", true)
  val showRecentsTab = preferenceStore.getBoolean("show_recents_tab", true)
  val showPlaylistsTab = preferenceStore.getBoolean("show_playlists_tab", true)
  val showNetworkTab = preferenceStore.getBoolean("show_network_tab", false)
  val showJellyfinTab = preferenceStore.getBoolean("show_jellyfin_tab", false)
  val showNavidromeTab = preferenceStore.getBoolean("show_navidrome_tab", false)
  val showAudiobooksTab = preferenceStore.getBoolean("show_audiobooks_tab", false)
  val autoShowJellyfinTab = preferenceStore.getBoolean("auto_show_jellyfin_tab", true)
  val showQuickPlayFab = preferenceStore.getBoolean("show_quick_play_fab", true)
  val quickPlayFabDirect = preferenceStore.getBoolean("quick_play_fab_direct", false)

  val topLeftControls =
    preferenceStore.getString(
      "top_left_controls",
      "BACK_ARROW,VIDEO_TITLE",
    )

  val topRightControls =
    preferenceStore.getString(
      "top_right_controls",
      "CAST,CURRENT_CHAPTER,DECODER,AUDIO_TRACK,SUBTITLES,MORE_OPTIONS",
    )

  val bottomRightControls =
    preferenceStore.getString(
      "bottom_right_controls",
      "FRAME_NAVIGATION,CLIP,JUMP_TO_TIME,VIDEO_ZOOM,PICTURE_IN_PICTURE,ASPECT_RATIO",
    )

  val bottomLeftControls =
    preferenceStore.getString(
      "bottom_left_controls",
      "BACKGROUND_PLAYBACK,LOCK_CONTROLS,SCREEN_ROTATION,PLAYBACK_SPEED,REPEAT_MODE,SHUFFLE,AB_LOOP",
    )

  val portraitBottomControls =
    preferenceStore.getString(
      "portrait_bottom_controls",
      "CAST,SCREEN_ROTATION,DECODER,AUDIO_TRACK,SUBTITLES,BOOKMARKS_CHAPTERS,PLAYBACK_SPEED,BACKGROUND_PLAYBACK,REPEAT_MODE,SHUFFLE,VIDEO_ZOOM,FRAME_NAVIGATION,CLIP,JUMP_TO_TIME,ASPECT_RATIO,PICTURE_IN_PICTURE,LOCK_CONTROLS,MORE_OPTIONS",
    )

  private val castButtonMigrationComplete =
    preferenceStore.getBoolean("cast_button_migration_complete", false)
  private val clipButtonMigrationComplete =
    preferenceStore.getBoolean("clip_button_migration_complete", false)
  private val jumpToTimeButtonMigrationComplete =
    preferenceStore.getBoolean("jump_to_time_button_migration_complete", false)

  init {
    if (!castButtonMigrationComplete.get()) {
      val landscapeButtons =
        listOf(
          topLeftControls.get(),
          topRightControls.get(),
          bottomRightControls.get(),
          bottomLeftControls.get(),
        ).flatMap { it.split(',') }
          .map { it.trim().uppercase() }
      if ("CAST" !in landscapeButtons) {
        topRightControls.set("CAST,${topRightControls.get()}")
      }
      val portraitButtons = portraitBottomControls.get().split(',').map { it.trim().uppercase() }
      if ("CAST" !in portraitButtons) {
        portraitBottomControls.set("CAST,${portraitBottomControls.get()}")
      }
      castButtonMigrationComplete.set(true)
    }

    if (!clipButtonMigrationComplete.get()) {
      val landscapeButtons =
        listOf(
          topLeftControls.get(),
          topRightControls.get(),
          bottomRightControls.get(),
          bottomLeftControls.get(),
        ).flatMap { it.split(',') }
          .map { it.trim().uppercase() }
      if ("CLIP" !in landscapeButtons) {
        bottomRightControls.set("${bottomRightControls.get()},CLIP")
      }
      val portraitButtons = portraitBottomControls.get().split(',').map { it.trim().uppercase() }
      if ("CLIP" !in portraitButtons) {
        portraitBottomControls.set("${portraitBottomControls.get()},CLIP")
      }
      clipButtonMigrationComplete.set(true)
    }

    if (!jumpToTimeButtonMigrationComplete.get()) {
      val landscapeButtons =
        listOf(
          topLeftControls.get(),
          topRightControls.get(),
          bottomRightControls.get(),
          bottomLeftControls.get(),
        ).flatMap { it.split(',') }
          .map { it.trim().uppercase() }
      if ("JUMP_TO_TIME" !in landscapeButtons) {
        bottomRightControls.set("${bottomRightControls.get()},JUMP_TO_TIME")
      }
      val portraitButtons = portraitBottomControls.get().split(',').map { it.trim().uppercase() }
      if ("JUMP_TO_TIME" !in portraitButtons) {
        portraitBottomControls.set("${portraitBottomControls.get()},JUMP_TO_TIME")
      }
      jumpToTimeButtonMigrationComplete.set(true)
    }
  }

  fun parseButtons(
    csv: String,
    usedButtons: MutableSet<PlayerButton>,
  ): List<PlayerButton> =
    PlayerControlActionPolicy.parse(csv, usedButtons, PlayerButton.NONE) { name ->
      runCatching { PlayerButton.valueOf(name) }.getOrNull()
    }
}

enum class PlaybackControlsPosition(
  val displayName: String,
) {
  AboveSeekbar("Above seekbar"),
  BelowSeekbar("Below seekbar"),
}

@Composable
fun MultiChoiceSegmentedButton(
  choices: ImmutableList<String>,
  selectedIndices: ImmutableList<Int>,
  onClick: (Int, Offset) -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .padding(MaterialTheme.spacing.medium),
    horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
  ) {
    choices.forEachIndexed { index, choice ->
      var buttonCenter by remember(choice) { mutableStateOf(Offset.Zero) }
      ToggleButton(
        checked = selectedIndices.contains(index),
        onCheckedChange = { onClick(index, buttonCenter) },
        modifier =
          Modifier
            .weight(1f)
            .defaultMinSize(minHeight = MaterialTheme.spacing.extraLarge)
            .onGloballyPositioned { buttonCenter = it.boundsInWindow().center }
            .semantics { role = Role.RadioButton },
        colors =
          ToggleButtonDefaults.colors(
            checkedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            checkedContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            containerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
            contentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
          ),
        shapes =
          when (index) {
            0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
            choices.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
            else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
          },
      ) {
        Text(text = choice)
      }
    }
  }
}


enum class PlayerControlsTheme(val displayName: String) {
  Classic("Classic"),
  Glass("Glass"),
  Glossy("Glossy"),
}
