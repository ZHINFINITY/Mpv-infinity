/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player.controls.components.sheets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import app.infinity.mpvz.R
import app.infinity.mpvz.presentation.components.PlayerSheet
import app.infinity.mpvz.ui.icons.Icon
import app.infinity.mpvz.ui.icons.Icons
import app.infinity.mpvz.ui.theme.spacing
import java.util.Locale

internal const val MAX_JUMP_TO_TIME_DIGITS: Int = 6

/** Reads up to six digits as HH:MM:SS, so typing 3831 gives 00:38:31. */
internal fun parseJumpToTimeDigits(rawDigits: String): Int {
  val digits =
    rawDigits
      .filter { it.isDigit() }
      .take(MAX_JUMP_TO_TIME_DIGITS)
      .padStart(MAX_JUMP_TO_TIME_DIGITS, '0')
  val hours = digits.substring(0, 2).toIntOrNull() ?: 0
  val minutes = digits.substring(2, 4).toIntOrNull() ?: 0
  val seconds = digits.substring(4, 6).toIntOrNull() ?: 0
  return hours * 3600 + minutes * 60 + seconds
}

internal fun appendJumpToTimeDigit(
  rawDigits: String,
  digit: Char,
): String =
  if (rawDigits.length >= MAX_JUMP_TO_TIME_DIGITS) {
    rawDigits
  } else {
    rawDigits + digit
  }

/** Sets only the seconds part. :00 and :30 use this and keep the typed hours and minutes. */
internal fun setJumpToTimeSeconds(
  rawDigits: String,
  seconds: Int,
): String {
  val padded =
    rawDigits
      .padStart(MAX_JUMP_TO_TIME_DIGITS, '0')
      .takeLast(MAX_JUMP_TO_TIME_DIGITS)
  val updated =
    padded.take(4) + seconds.coerceIn(0, 59).toString().padStart(2, '0')
  return updated.trimStart('0').ifEmpty { "0" }
}

internal fun isJumpToTimeOutOfRange(
  targetSeconds: Int,
  durationSeconds: Double,
): Boolean =
  durationSeconds.isFinite() &&
    durationSeconds > 0.0 &&
    targetSeconds > durationSeconds

internal fun formatJumpToTime(seconds: Int): String {
  val safe = seconds.coerceAtLeast(0)
  val hours = safe / 3600
  val minutes = (safe % 3600) / 60
  val secs = safe % 60
  return if (hours > 0) {
    String.format(Locale.US, "%d:%02d:%02d", hours, minutes, secs)
  } else {
    String.format(Locale.US, "%d:%02d", minutes, secs)
  }
}

private fun formatJumpToTimeEntry(totalSeconds: Int): String {
  val hours = totalSeconds / 3600
  val minutes = (totalSeconds % 3600) / 60
  val seconds = totalSeconds % 60
  return String.format(Locale.US, "%dh %02dm %02ds", hours, minutes, seconds)
}

@Composable
fun JumpToTimeSheet(
  currentPositionSeconds: Double,
  durationSeconds: Double,
  onJump: (Double) -> Unit,
  onDismissRequest: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var rawDigits by remember { mutableStateOf("") }
  val targetSeconds = parseJumpToTimeDigits(rawDigits)
  val outOfRange = isJumpToTimeOutOfRange(targetSeconds, durationSeconds)
  val canJump = rawDigits.isNotEmpty() && !outOfRange
  val maxDurationSeconds =
    durationSeconds
      .takeIf { it.isFinite() && it > 0.0 }
      ?.let { ceil(it).toInt() }
  val positionSummary =
    if (maxDurationSeconds != null) {
      "${formatJumpToTimeEntry(currentPositionSeconds.toInt().coerceAtLeast(0))} / ${formatJumpToTimeEntry(maxDurationSeconds)}"
    } else {
      formatJumpToTimeEntry(currentPositionSeconds.toInt().coerceAtLeast(0))
    }

  PlayerSheet(
    onDismissRequest = onDismissRequest,
    modifier = modifier,
  ) {
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .padding(MaterialTheme.spacing.medium),
      verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
    ) {
      Column(
        modifier =
          Modifier
            .weight(1f, fill = false)
            .verticalScroll(rememberScrollState())
            .fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = stringResource(R.string.btn_label_jump_to_time),
            style = MaterialTheme.typography.headlineMedium,
          )
          IconButton(
            onClick = {
              if (rawDigits.isNotEmpty()) {
                rawDigits = rawDigits.dropLast(1)
              }
            },
            enabled = rawDigits.isNotEmpty(),
          ) {
            Icon(
              imageVector = Icons.RoundedFilled.Backspace,
              contentDescription = stringResource(R.string.player_jump_to_time_backspace),
              modifier = Modifier.size(24.dp),
            )
          }
        }

        Text(
          text = formatJumpToTimeEntry(targetSeconds),
          style = MaterialTheme.typography.headlineLarge,
          color =
            if (outOfRange) {
              MaterialTheme.colorScheme.error
            } else {
              MaterialTheme.colorScheme.primary
            },
          textAlign = TextAlign.Center,
          modifier = Modifier.fillMaxWidth(),
        )
        Text(
          text = positionSummary,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
          modifier = Modifier.fillMaxWidth(),
        )
        Text(
          text =
            stringResource(
              if (outOfRange) {
                R.string.player_jump_to_time_out_of_range
              } else {
                R.string.player_jump_to_time_hint
              },
            ),
          style = MaterialTheme.typography.bodySmall,
          color =
            if (outOfRange) {
              MaterialTheme.colorScheme.error
            } else {
              MaterialTheme.colorScheme.onSurfaceVariant
            },
          textAlign = TextAlign.Center,
          modifier = Modifier.fillMaxWidth(),
        )

        listOf(
          listOf("1", "2", "3"),
          listOf("4", "5", "6"),
          listOf("7", "8", "9"),
        ).forEach { row ->
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small),
          ) {
            row.forEach { digit ->
              JumpToTimeKeypadKey(
                label = digit,
                modifier = Modifier.weight(1f),
                onClick = { rawDigits = appendJumpToTimeDigit(rawDigits, digit.first()) },
              )
            }
          }
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small),
        ) {
          JumpToTimeKeypadKey(
            label = ":00",
            modifier = Modifier.weight(1f),
            onClick = { rawDigits = setJumpToTimeSeconds(rawDigits, 0) },
          )
          JumpToTimeKeypadKey(
            label = "0",
            modifier = Modifier.weight(1f),
            onClick = { rawDigits = appendJumpToTimeDigit(rawDigits, '0') },
          )
          JumpToTimeKeypadKey(
            label = ":30",
            modifier = Modifier.weight(1f),
            onClick = { rawDigits = setJumpToTimeSeconds(rawDigits, 30) },
          )
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        TextButton(onClick = onDismissRequest) {
          Text(stringResource(R.string.generic_cancel))
        }
        Button(
          onClick = {
            if (canJump) {
              onJump(targetSeconds.toDouble())
              onDismissRequest()
            }
          },
          enabled = canJump,
        ) {
          Text(stringResource(R.string.generic_ok))
        }
      }
    }
  }
}

@Composable
private fun JumpToTimeKeypadKey(
  label: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    onClick = onClick,
    modifier = modifier.height(52.dp),
    shape = RoundedCornerShape(16.dp),
    color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.45f),
    contentColor = MaterialTheme.colorScheme.onSurface,
  ) {
    Box(contentAlignment = Alignment.Center) {
      Text(
        text = label,
        style = MaterialTheme.typography.titleLarge,
      )
    }
  }
}
