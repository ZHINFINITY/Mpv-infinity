/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player.controls.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.infinity.mpvz.R
import app.infinity.mpvz.ui.icons.Icon
import app.infinity.mpvz.ui.icons.Icons

@Composable
fun ControlsLockButton(
  onUnlock: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Box(
    modifier =
      modifier
        .size(44.dp)
        .clip(CircleShape)
        .background(Color.Black.copy(alpha = 0.55f))
        .clickable(onClick = onUnlock),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = Icons.RoundedFilled.Lock,
      contentDescription = stringResource(R.string.ui_slide_to_unlock),
      tint = Color.White,
      modifier = Modifier.size(22.dp),
    )
  }
}
