/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.preferences

import app.infinity.mpvz.ui.components.GlassOptionSheet
import app.infinity.mpvz.ui.preferences.components.settingsGlassContainerColor

import app.infinity.mpvz.ui.preferences.components.settingsGlassSurface

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import app.infinity.mpvz.ui.preferences.components.SettingsScaffold as Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import app.infinity.mpvz.ui.preferences.components.SettingsTopAppBar as TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.infinity.mpvz.R
import app.infinity.mpvz.preferences.AppearancePreferences
import app.infinity.mpvz.preferences.PlayerButton
import app.infinity.mpvz.preferences.PlayerClockFormat
import app.infinity.mpvz.preferences.PlayerPreferences
import app.infinity.mpvz.preferences.PlaybackControlsPosition
import app.infinity.mpvz.preferences.SeekbarStyle
import app.infinity.mpvz.preferences.preference.collectAsState
import app.infinity.mpvz.presentation.Screen
import app.infinity.mpvz.ui.icons.Icon
import app.infinity.mpvz.ui.icons.Icons
import app.infinity.mpvz.ui.player.controls.components.SeekbarStyleLivePreview
import app.infinity.mpvz.ui.preferences.components.PlayerButtonChip
import app.infinity.mpvz.ui.preferences.components.SwitchPreference
import app.infinity.mpvz.ui.utils.LocalBackStack
import app.infinity.mpvz.ui.utils.LocalShowSettingsBackArrow
import app.infinity.mpvz.ui.utils.popSafely
import kotlinx.serialization.Serializable
import app.infinity.mpvz.ui.preferences.components.ListPreference
import me.zhanghai.compose.preference.ProvidePreferenceLocals
import org.koin.compose.koinInject

// Enum to identify which region we are editing
@Serializable
enum class ControlRegion {
  TOP_RIGHT,
  BOTTOM_RIGHT,
  BOTTOM_LEFT,
  PORTRAIT_BOTTOM,
}

@Serializable
object PlayerControlsPreferencesScreen : Screen {
  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  override fun Content() {
    val backstack = LocalBackStack.current
    val appearancePrefs = koinInject<AppearancePreferences>()
    val playerPrefs = koinInject<PlayerPreferences>()

    // Get the current state for all four regions
    val topRState by appearancePrefs.topRightControls.collectAsState()
    val bottomRState by appearancePrefs.bottomRightControls.collectAsState()
    val bottomLState by appearancePrefs.bottomLeftControls.collectAsState()
    val portraitBottomState by appearancePrefs.portraitBottomControls.collectAsState()
    val playbackControlsPosition by appearancePrefs.playbackControlsPosition.collectAsState()

    val topRightButtons =
      remember(topRState) {
        appearancePrefs.parseButtons(topRState, mutableSetOf())
      }

    val bottomRightButtons =
      remember(bottomRState) {
        appearancePrefs.parseButtons(bottomRState, mutableSetOf())
      }

    val bottomLeftButtons =
      remember(bottomLState) {
        appearancePrefs.parseButtons(bottomLState, mutableSetOf())
      }

    val portraitBottomButtons =
      remember(portraitBottomState) {
        appearancePrefs.parseButtons(portraitBottomState, mutableSetOf())
      }

    Scaffold(
      topBar = {
        TopAppBar(
          title = {
            Text(
              text = stringResource(id = R.string.pref_layout_title),
              style = MaterialTheme.typography.headlineSmall,
              fontWeight = FontWeight.ExtraBold,
              color = MaterialTheme.colorScheme.primary,
            )
          },
          navigationIcon = {
            if (LocalShowSettingsBackArrow.current) {
              IconButton(onClick = { backstack.popSafely() }) {
                Icon(
                  Icons.RoundedFilled.ArrowBack,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.secondary,
                )
              }
            }
          },
        )
      },
    ) { padding ->
      ProvidePreferenceLocals {
        val (settingsListState, settingsHighlight) =
          rememberSettingsSearchList(PlayerControlsPreferencesScreen, MaterialTheme.colorScheme.primary)
        val seekbarPreviewProgress = remember { mutableStateMapOf<SeekbarStyle, Float>() }
        var isDraggingSeekbarPreview by remember { mutableStateOf(false) }
        LazyColumn(
          state = settingsListState,
          userScrollEnabled = !isDraggingSeekbarPreview,
          modifier =
            Modifier
              .fillMaxSize()
              .padding(padding)
              .then(settingsHighlight),
        ) {
          // Landscape Controls Section
          item {
            PreferenceSectionHeader(
              title = stringResource(R.string.pref_section_landscape_controls),
              modifier = Modifier.settingsSearchTarget(R.string.pref_layout_title),
            )
          }

          item {
            PreferenceCard {
              PreferenceCategoryWithEditButton(
                modifier = Modifier.settingsSearchTarget(R.string.pref_layout_top_right_controls),
                title = stringResource(id = R.string.pref_layout_top_right_controls),
                onClick = {
                  backstack.add(ControlLayoutEditorScreen(ControlRegion.TOP_RIGHT))
                },
              )
              PreferenceIconSummary(buttons = topRightButtons)

              PreferenceDivider()

              PreferenceCategoryWithEditButton(
                modifier = Modifier.settingsSearchTarget(R.string.pref_layout_bottom_right_controls),
                title = stringResource(id = R.string.pref_layout_bottom_right_controls),
                onClick = {
                  backstack.add(ControlLayoutEditorScreen(ControlRegion.BOTTOM_RIGHT))
                },
              )
              PreferenceIconSummary(buttons = bottomRightButtons)

              PreferenceDivider()

              PreferenceCategoryWithEditButton(
                modifier = Modifier.settingsSearchTarget(R.string.pref_layout_bottom_left_controls),
                title = stringResource(id = R.string.pref_layout_bottom_left_controls),
                onClick = {
                  backstack.add(ControlLayoutEditorScreen(ControlRegion.BOTTOM_LEFT))
                },
              )
              PreferenceIconSummary(buttons = bottomLeftButtons)
            }
          }

          // Portrait Controls Section
          item {
            PreferenceSectionHeader(title = stringResource(R.string.pref_section_portrait_controls))
          }

          item {
            PreferenceCard {
              PreferenceCategoryWithEditButton(
                modifier = Modifier.settingsSearchTarget(R.string.pref_layout_portrait_bottom_controls),
                title = stringResource(id = R.string.pref_layout_portrait_bottom_controls),
                onClick = {
                  backstack.add(ControlLayoutEditorScreen(ControlRegion.PORTRAIT_BOTTOM))
                },
              )
              PreferenceIconSummary(buttons = portraitBottomButtons)
            }
          }

          // Seekbar Section
          item {
            PreferenceSectionHeader(
              title = stringResource(R.string.pref_section_seekbar_style),
              modifier = Modifier.settingsSearchTarget(R.string.pref_section_seekbar_style),
            )
          }

          item {
            val seekbarStyle by appearancePrefs.seekbarStyle.collectAsState()
            val useWavySeekbar by playerPrefs.useWavySeekbar.collectAsState()

            PreferenceCard {
              SeekbarStyle.entries.forEachIndexed { index, style ->
                ListItem(
                  content = {
                    Text(text = style.name)
                  },
                  supportingContent = {
                    SeekbarStyleLivePreview(
                      style = style,
                      useWavySeekbar = useWavySeekbar,
                      progress = seekbarPreviewProgress[style] ?: 0.62f,
                      onProgressChange = { seekbarPreviewProgress[style] = it },
                      onDragStateChange = { isDraggingSeekbarPreview = it },
                      modifier =
                        Modifier
                          .fillMaxWidth()
                          .padding(top = 6.dp, bottom = 2.dp),
                    )
                  },
                  trailingContent = {
                    RadioButton(
                      selected = seekbarStyle == style,
                      onClick = null,
                    )
                  },
                  colors =
                    androidx.compose.material3.ListItemDefaults.colors(
                      containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    ),
                  modifier =
                    Modifier
                      .clickable { appearancePrefs.seekbarStyle.set(style) },
                )
                if (index < SeekbarStyle.entries.size - 1) {
                  PreferenceDivider()
                }
              }
            }
          }

          // Appearance Section
          item {
            PreferenceSectionHeader(title = stringResource(R.string.pref_section_player_controls_appearance))
          }

          item {
            val hidePlayerButtonsBackground by appearancePrefs.hidePlayerButtonsBackground.collectAsState()
            val forceDarkPlayerButtonsBackground by appearancePrefs.forceDarkPlayerButtonsBackground.collectAsState()
            val playerControlsTheme by appearancePrefs.playerControlsTheme.collectAsState()
            val showSeekbarOuterContainer by appearancePrefs.showSeekbarOuterContainer.collectAsState()
            val playerTimeToDisappear by playerPrefs.playerTimeToDisappear.collectAsState()
            val clockFormat by playerPrefs.clockFormat.collectAsState()
            val predefinedTimeValues = listOf(500, 1000, 1500, 2000, 2500, 3000, 3500, 4000, 4500, 5000)
            val isCustomTimeValue = !predefinedTimeValues.contains(playerTimeToDisappear)

            var showCustomTimeDialog by remember { mutableStateOf(false) }
            var customTimeValue by remember { mutableStateOf("") }

            PreferenceCard {
              ListPreference(
                value = playerControlsTheme,
                onValueChange = { appearancePrefs.playerControlsTheme.set(it) },
                values = app.infinity.mpvz.preferences.PlayerControlsTheme.entries,
                valueToText = { AnnotatedString(it.displayName) },
                title = { Text(stringResource(R.string.settings_controls_theme)) },
                summary = { Text(playerControlsTheme.displayName) },
              )

              PreferenceDivider()

              SwitchPreference(
                value = showSeekbarOuterContainer,
                onValueChange = { appearancePrefs.showSeekbarOuterContainer.set(it) },
                title = { Text(stringResource(R.string.settings_controls_seekbar_container)) },
                summary = { Text(stringResource(R.string.settings_controls_seekbar_container_summary)) },
              )

              PreferenceDivider()

              SwitchPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_appearance_hide_player_buttons_background_title),
                value = hidePlayerButtonsBackground,
                onValueChange = { appearancePrefs.hidePlayerButtonsBackground.set(it) },
                title = {
                  Text(
                    text = stringResource(id = R.string.pref_appearance_hide_player_buttons_background_title),
                  )
                },
                summary = {
                  Text(
                    text = stringResource(id = R.string.pref_appearance_hide_player_buttons_background_summary),
                  )
                },
              )

              PreferenceDivider()

              SwitchPreference(
                modifier =
                  Modifier.settingsSearchTarget(
                    R.string.pref_appearance_force_dark_player_buttons_background_title,
                  ),
                value = forceDarkPlayerButtonsBackground,
                onValueChange = { appearancePrefs.forceDarkPlayerButtonsBackground.set(it) },
                title = {
                  Text(
                    text = stringResource(R.string.pref_appearance_force_dark_player_buttons_background_title),
                  )
                },
                summary = {
                  Text(
                    text = stringResource(R.string.pref_appearance_force_dark_player_buttons_background_summary),
                  )
                },
              )

              PreferenceDivider()

              ListPreference(
                modifier = Modifier.settingsSearchTarget(R.string.pref_player_display_hide_player_control_time),
                value = if (isCustomTimeValue) -1 else playerTimeToDisappear,
                onValueChange = { newValue ->
                  if (newValue == -1) {
                    customTimeValue = playerTimeToDisappear.toString()
                    showCustomTimeDialog = true
                  } else {
                    playerPrefs.playerTimeToDisappear.set(newValue)
                  }
                },
                values = predefinedTimeValues + listOf(-1),
                valueToText = { value ->
                  if (value == -1) {
                    AnnotatedString(stringResource(R.string.pref_gesture_double_tap_custom))
                  } else {
                    AnnotatedString(stringResource(R.string.pref_time_ms_summary, value))
                  }
                },
                title = { Text(text = stringResource(R.string.pref_player_display_hide_player_control_time)) },
                summary = {
                  Text(
                    text =
                      if (isCustomTimeValue) {
                        stringResource(R.string.pref_custom_time_summary_format, playerTimeToDisappear)
                      } else {
                        stringResource(R.string.pref_time_ms_summary, playerTimeToDisappear)
                      },
                  )
                },
              )

              PreferenceDivider()

              ListPreference(
                modifier = Modifier.settingsSearchTarget(R.string.ui_time_network_clock),
                value = clockFormat,
                onValueChange = { playerPrefs.clockFormat.set(it) },
                values = PlayerClockFormat.entries,
                valueToText = { AnnotatedString(it.displayName) },
                title = {
                  Text(
                    androidx.compose.ui.res
                      .stringResource(app.infinity.mpvz.R.string.ui_time_network_clock),
                  )
                },
                summary = { Text(clockFormat.displayName) },
              )
            }

            if (showCustomTimeDialog) {
              GlassOptionSheet(
      containerColor = settingsGlassContainerColor(androidx.compose.material3.AlertDialogDefaults.containerColor),
      modifier = androidx.compose.ui.Modifier.settingsGlassSurface(cornerRadius = 28.dp, independent = true),
                onDismissRequest = { showCustomTimeDialog = false },
                title = { Text(text = stringResource(R.string.pref_player_display_hide_player_control_time)) },
                content = {
                  Column(
                    modifier =
                      Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                  ) {
                    Text(
                      text = stringResource(R.string.pref_custom_time_dialog_text),
                      modifier = Modifier.padding(bottom = 8.dp),
                    )
                    OutlinedTextField(
                      value = customTimeValue,
                      onValueChange = { customTimeValue = it },
                      label = { Text(stringResource(R.string.pref_custom_time_label)) },
                      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                      modifier = Modifier.fillMaxWidth(),
                      singleLine = true,
                    )
                  }
                },
                confirmButton = {
                  TextButton(
                    onClick = {
                      val value = customTimeValue.toIntOrNull()
                      if (value != null && value in 100..1000000000000) {
                        playerPrefs.playerTimeToDisappear.set(value)
                        showCustomTimeDialog = false
                      }
                    },
                  ) {
                    Text(stringResource(R.string.generic_ok))
                  }
                },
                dismissButton = {
                  TextButton(onClick = { showCustomTimeDialog = false }) {
                    Text(stringResource(R.string.generic_cancel))
                  }
                },)
            }
          }
          item {
            PreferenceCard(contentVerticalPadding = 0.dp) {
              ListPreference(
                modifier = Modifier.settingsSearchTarget(R.string.ui_playback_controls_position),
                value = playbackControlsPosition,
                onValueChange = { appearancePrefs.playbackControlsPosition.set(it) },
                values = PlaybackControlsPosition.entries,
                valueToText = { AnnotatedString(it.displayName) },
                title = { Text(stringResource(R.string.ui_playback_controls_position)) },
                summary = { Text(stringResource(R.string.ui_playback_controls_position_summary)) },
              )
            }
          }
        }
      }
    }
  }

  /**
   * Custom composable for the category header with an Edit button.
   */
  @Composable
  private fun PreferenceCategoryWithEditButton(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
  ) {
    Row(
      modifier =
        modifier
          .fillMaxWidth()
          .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
      // Apply padding to Row - minimal padding for tighter appearance
      verticalAlignment = Alignment.CenterVertically, // Align items vertically
    ) {
      Text(
        text = title,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.weight(1f), // Text takes all available space, pushing button to end
      )
      IconButton(onClick = onClick) {
        Icon(
          imageVector = Icons.RoundedFilled.Edit,
          contentDescription = stringResource(R.string.pref_edit_region_content_desc, title),
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }

  /**
   * Custom composable to show a row of icons for the summary.
   */
  @OptIn(ExperimentalLayoutApi::class)
  @Composable
  private fun PreferenceIconSummary(buttons: List<PlayerButton>) {
    FlowRow(
      modifier =
        Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 8.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp), // Increased spacing
      verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
      if (buttons.isEmpty()) {
        Text(
          stringResource(R.string.pref_none),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.outline,
        )
      } else {
        buttons.forEach { button ->
          // Use the chip in "preview mode" (no badge, enabled=true but no onClick)
          PlayerButtonChip(
            button = button,
            enabled = true,
            onClick = null,
            badgeIcon = null,
            badgeColor = null,
          )
        }
      }
    }
  }
}
