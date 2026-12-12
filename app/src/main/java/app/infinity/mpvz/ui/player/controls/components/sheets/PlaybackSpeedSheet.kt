/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player.controls.components.sheets

import app.infinity.mpvz.ui.components.GlassChip

import app.infinity.mpvz.ui.player.PlaybackSession

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.infinity.mpvz.R
import app.infinity.mpvz.preferences.AudioPreferences
import app.infinity.mpvz.preferences.preference.collectAsState
import app.infinity.mpvz.presentation.components.PlayerSheet
import app.infinity.mpvz.ui.preferences.components.settingsGlassEnabled
import app.infinity.mpvz.presentation.components.RepeatingIconButton
import app.infinity.mpvz.ui.icons.Icon
import app.infinity.mpvz.ui.icons.Icons
import app.infinity.mpvz.ui.theme.spacing
import org.koin.compose.koinInject
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import app.infinity.mpvz.ui.player.controls.components.GlassSlider
import app.infinity.mpvz.ui.player.controls.components.GlassSwitch

// PlayerViewModel applies speed inside 0.25x..8x; preview the same window so the sheet never
// shows a value that the engine silently clamps away.
private const val MIN_PLAYBACK_SPEED = 0.25f
private const val MAX_PLAYBACK_SPEED = 8.0f

@Composable
fun PlaybackSpeedSheet(
  speed: Float,
  speedPresets: List<Float>,
  onSpeedChange: (Float) -> Unit,
  onAddSpeedPreset: (Float) -> Unit,
  onRemoveSpeedPreset: (Float) -> Unit,
  onResetPresets: () -> Unit,
  onMakeDefault: (Float) -> Unit,
  onResetDefault: () -> Unit,
  onDismissRequest: () -> Unit,
  speedControlEnabled: Boolean = true,
  pitchCorrectionEnabled: Boolean = true,
  modifier: Modifier = Modifier,
) {
  val glassEnabled = settingsGlassEnabled()
  var sliderSpeed by remember(speed) {
    mutableFloatStateOf(speed.coerceIn(MIN_PLAYBACK_SPEED, MAX_PLAYBACK_SPEED))
  }
  PlayerSheet(onDismissRequest = onDismissRequest) {
    Column(
      modifier
        .verticalScroll(rememberScrollState())
        .padding(vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      // Slider and +/- Buttons

      // Speed Label and Value
      Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = MaterialTheme.spacing.medium),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Text(
          text = stringResource(R.string.player_sheets_speed_slider_label),
          style = MaterialTheme.typography.bodyMedium,
        )
        Text(
          text = "${sliderSpeed.toFixed(2)}x",
          style = MaterialTheme.typography.headlineMedium,
          fontWeight = FontWeight.Bold,
        )
      }

      // Slider and +/- Buttons
      Row(
        modifier =
          Modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialTheme.spacing.medium),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small),
      ) {
        RepeatingIconButton(
          onClick = {
            val next = (sliderSpeed - 0.05f).coerceAtLeast(MIN_PLAYBACK_SPEED)
            sliderSpeed = next
            if (abs(next - speed) >= 0.005f) onSpeedChange(next)
          },
          enabled = speedControlEnabled,
          modifier = Modifier.size(40.dp),
        ) {
          Icon(Icons.RoundedFilled.Remove, null, modifier = Modifier.size(24.dp))
        }

        GlassSlider(
          value = sliderSpeed,
          onValueChange = {
            // Update the preview smoothly while dragging, then apply once on release
            // so MPV does not rebuild its pitch-corrected audio filter chain per drag tick.
            sliderSpeed = ((it * 20).roundToInt() / 20f).coerceIn(MIN_PLAYBACK_SPEED, MAX_PLAYBACK_SPEED)
          },
          onValueChangeFinished = {
            val snapped = ((sliderSpeed * 20).roundToInt() / 20f)
              .coerceIn(MIN_PLAYBACK_SPEED, MAX_PLAYBACK_SPEED)
            if (abs(snapped - speed) >= 0.005f) {
              onSpeedChange(snapped)
            }
          },
          valueRange = MIN_PLAYBACK_SPEED..MAX_PLAYBACK_SPEED,
          enabled = speedControlEnabled,
          modifier = Modifier.weight(1f),
        )

        RepeatingIconButton(
          onClick = {
            val next = (sliderSpeed + 0.05f).coerceAtMost(MAX_PLAYBACK_SPEED)
            sliderSpeed = next
            if (abs(next - speed) >= 0.005f) onSpeedChange(next)
          },
          enabled = speedControlEnabled,
          modifier = Modifier.size(40.dp),
        ) {
          Icon(Icons.RoundedFilled.Add, null, modifier = Modifier.size(24.dp))
        }
      }

      // Chips and Add/Remove Button
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = MaterialTheme.spacing.medium),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small),
      ) {
        val defaultPresets =
          remember {
            listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f, 3.0f, 3.5f, 4.0f)
          }

        LazyRow(
          modifier = Modifier.weight(1f),
          contentPadding = PaddingValues(end = MaterialTheme.spacing.small),
          horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small),
        ) {
          items(speedPresets, key = { it }) { presetSpeed ->
            val appliedSpeed = presetSpeed.coerceIn(MIN_PLAYBACK_SPEED, MAX_PLAYBACK_SPEED)
            val isDefault = defaultPresets.any { kotlin.math.abs(it - presetSpeed) < 0.001f }

            GlassChip(
              selected = kotlin.math.abs(presetSpeed - speed) < 0.01f,
              onClick = { onSpeedChange(appliedSpeed) },
              label = {
                Text(
                  "${appliedSpeed.toFixed(2)}",
                  color = if (glassEnabled && !isDefault) MaterialTheme.colorScheme.tertiary else Color.Unspecified,
                )
              },
              leadingIcon = null,
              enabled = speedControlEnabled,
              colors =
                if (!isDefault) {
                  androidx.compose.material3.FilterChipDefaults.filterChipColors(
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    labelColor = MaterialTheme.colorScheme.onTertiaryContainer,
                  )
                } else {
                  androidx.compose.material3.FilterChipDefaults
                    .filterChipColors()
                },
              glassContainerColor = if (!isDefault) MaterialTheme.colorScheme.tertiaryContainer else null,
              glassContentColor = if (!isDefault) MaterialTheme.colorScheme.tertiary else null,
            )
          }
        }

        // Add / Remove Preset Buttons
        val buttonModifier =
          Modifier
            .height(32.dp)
            .width(110.dp)

        val isCurrentSpeedSaved = speedPresets.any { kotlin.math.abs(it - speed) < 0.001f }
        val isDefaultPreset = defaultPresets.any { kotlin.math.abs(it - speed) < 0.001f }

        if (isCurrentSpeedSaved) {
          if (!isDefaultPreset) {
            Button(
              onClick = { onRemoveSpeedPreset(speed) },
              enabled = speedControlEnabled,
              colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
              contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
              modifier = buttonModifier,
            ) {
              Icon(Icons.RoundedFilled.Remove, null, modifier = Modifier.size(16.dp).padding(end = 4.dp))
              Text(
                androidx.compose.ui.res
                  .stringResource(app.infinity.mpvz.R.string.ui_remove),
              )
            }
          }
        } else {
          Button(
            onClick = { onAddSpeedPreset(speed) },
            enabled = speedControlEnabled,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
            modifier = buttonModifier,
          ) {
            Icon(Icons.RoundedFilled.Add, null, modifier = Modifier.size(16.dp).padding(end = 4.dp))
            Text(
              androidx.compose.ui.res
                .stringResource(app.infinity.mpvz.R.string.ui_add),
            )
          }
        }
      }

      val audioPreferences = koinInject<AudioPreferences>()
      // Keep this row part of the single PlayerSheet pane. SwitchPreference
      // supplies its own preference card, creating a second outline and allowing
      // the pitch control to paint outside a narrow sheet.
      val pitchCorrection by audioPreferences.audioPitchCorrection.collectAsState()
      Row(
        modifier = Modifier.playerSheetSettingRow(active = pitchCorrection),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.medium),
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = stringResource(id = R.string.pref_audio_pitch_correction_title),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            text = stringResource(id = R.string.pref_audio_pitch_correction_summary),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        GlassSwitch(
          checked = pitchCorrection,
          onCheckedChange = { newValue ->
            audioPreferences.audioPitchCorrection.set(newValue)
            PlaybackSession.setPropertyBoolean("audio-pitch-correction", newValue)
          },
          enabled = pitchCorrectionEnabled,
          modifier = Modifier.scale(0.8f),
        )
      }
      Row(
        modifier =
          Modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialTheme.spacing.medium),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.smaller),
      ) {
        Button(
          modifier = Modifier.weight(1f),
          onClick = { onMakeDefault(speed) },
          enabled = speedControlEnabled,
        ) {
          Text(text = stringResource(id = R.string.player_sheets_speed_make_default))
        }
        Button(
          onClick = {
            onResetDefault()
            onResetPresets()
            onSpeedChange(1.0f)
          },
          enabled = speedControlEnabled,
        ) {
          Text(text = stringResource(id = R.string.generic_reset))
        }
      }
    }
  }
}

fun Float.toFixed(precision: Int = 1): Float {
  val factor = 10.0f.pow(precision)
  return (this * factor).roundToInt() / factor
}
