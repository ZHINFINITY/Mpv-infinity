/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.browser.fab

import app.infinity.mpvz.ui.browser.NavigationBarState

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ToggleFloatingActionButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.infinity.mpvz.R
import app.infinity.mpvz.ui.icons.Icon
import app.infinity.mpvz.ui.icons.Icons
import app.infinity.mpvz.utils.history.RecentlyPlayedOps
import app.infinity.mpvz.utils.media.MediaUtils
import app.infinity.mpvz.ui.preferences.components.settingsGlassContainerColor
import app.infinity.mpvz.ui.preferences.components.settingsGlassSurface
import kotlinx.coroutines.launch

import app.infinity.mpvz.preferences.AppearancePreferences
import app.infinity.mpvz.preferences.preference.collectAsState
import org.koin.compose.koinInject

/** The mini-player owns the lower browser lane while it is visible. */
fun quickPlayFabAllowed(showPreferenceEnabled: Boolean): Boolean =
  showPreferenceEnabled && !NavigationBarState.isMiniPlayerVisible

/** Clear menu state when Quick Play is hidden so an invisible menu cannot keep intercepting Back. */
@Composable
fun QuickPlayMenuVisibilityEffect(available: Boolean, onClose: () -> Unit) {
  LaunchedEffect(available) {
    if (!available) onClose()
  }
}

/** Shared surface used by both the standalone and menu Quick Play FABs. */
@Composable
fun Modifier.quickPlayFabSurface(): Modifier =
  settingsGlassSurface(cornerRadius = 20.dp)

/** Resolve composition locals now; the FAB invokes its progress callback outside composition. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun quickPlayFabContainerColor(): (Float) -> Color {
  val appearance = koinInject<AppearancePreferences>()
  val glass by appearance.liquidGlassSurfaces.collectAsState()
  val original = ToggleFloatingActionButtonDefaults.containerColor()
  return if (glass) { _: Float -> Color.Transparent } else original
}

/** Contrasting icon color for glass Toggle FABs (black in light mode, white in dark mode). */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun quickPlayFabIconColor(): (Float) -> Color {
  val appearance = koinInject<AppearancePreferences>()
  val glass by appearance.liquidGlassSurfaces.collectAsState()
  val original = ToggleFloatingActionButtonDefaults.iconColor()
  val glassTint = MaterialTheme.colorScheme.onSurface
  return if (glass) { _: Float -> glassTint } else original
}

/** The native Toggle FAB exposes corner-radius progress, not a shape parameter. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun quickPlayFabCornerRadius(): (Float) -> Dp {
  val appearance = koinInject<AppearancePreferences>()
  val glass by appearance.liquidGlassSurfaces.collectAsState()
  val original = ToggleFloatingActionButtonDefaults.containerCornerRadius()
  return if (glass) { _: Float -> 20.dp } else original
}

/**
 * A Quick Play Floating Action Button that appears on the main screen.
 * When tapped, it immediately resumes playback of the most recently played video.
 * The FAB is only visible when there is a recently played video available and enabled in settings.
 *
 * @param visible Controls overall visibility (e.g., hidden during selection mode or when permission is denied)
 * @param bottomPadding Bottom padding to position above the navigation bar
 * @param modifier Modifier for the FAB
 */
@Composable
fun QuickPlayFab(
  visible: Boolean,
  bottomPadding: Dp,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val coroutineScope = rememberCoroutineScope()
  val appearancePreferences = koinInject<AppearancePreferences>()
  val showQuickPlayFabPreference by appearancePreferences.showQuickPlayFab.collectAsState()
  val glass by appearancePreferences.liquidGlassSurfaces.collectAsState()
  val lastPlayedEntity by RecentlyPlayedOps.observeLastPlayedEntity().collectAsState(initial = null)
  val hasRecentlyPlayed = lastPlayedEntity != null
  var isPressed by remember { mutableStateOf(false) }
  val fabInteraction = remember { MutableInteractionSource() }
  val fingerPressed by fabInteraction.collectIsPressedAsState()

  // Tactile Telegram-style spring press scale (responds immediately on finger-down)
  val scale by animateFloatAsState(
    targetValue = if (fingerPressed || isPressed) 0.91f else 1f,
    animationSpec = spring(
      dampingRatio = 0.68f,
      stiffness = 620f,
    ),
    label = "quick_play_scale",
  )

  AnimatedVisibility(
    visible = visible && hasRecentlyPlayed && quickPlayFabAllowed(showQuickPlayFabPreference),
    enter = scaleIn(
      animationSpec = spring(
        dampingRatio = Spring.DampingRatioMediumBouncy,
        stiffness = Spring.StiffnessMediumLow,
      ),
    ) + fadeIn(),
    exit = scaleOut(
      animationSpec = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMedium,
      ),
    ) + fadeOut(),
    modifier = modifier,
  ) {
    FloatingActionButton(
      shape = RoundedCornerShape(20.dp),
      interactionSource = fabInteraction,
      onClick = {
        isPressed = true
        coroutineScope.launch {
          val validEntity = RecentlyPlayedOps.getLastPlayedEntity()
          if (validEntity != null) {
            MediaUtils.playFile(
              source = validEntity.filePath,
              context = context,
              launchSource = "quick_play_fab",
              title = validEntity.videoTitle?.takeIf { it.isNotBlank() }
                ?: validEntity.fileName.takeIf { it.isNotBlank() },
            )
          } else {
            android.widget.Toast.makeText(
              context,
              R.string.toast_file_not_found,
              android.widget.Toast.LENGTH_SHORT,
            ).show()
          }
          isPressed = false
        }
      },
      modifier = Modifier
        .padding(bottom = bottomPadding)
        .quickPlayFabSurface()
        .graphicsLayer {
          scaleX = scale
          scaleY = scale
        },
      containerColor = settingsGlassContainerColor(MaterialTheme.colorScheme.primaryContainer),
      contentColor = if (glass) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onPrimaryContainer,
      elevation = FloatingActionButtonDefaults.elevation(
        defaultElevation = if (glass) 0.dp else 6.dp,
        pressedElevation = if (glass) 0.dp else 12.dp,
        focusedElevation = if (glass) 0.dp else 6.dp,
        hoveredElevation = if (glass) 0.dp else 8.dp,
      ),
    ) {
      Icon(
        Icons.RoundedFilled.PlayArrow,
        contentDescription = stringResource(R.string.ui_quick_play),
        modifier = Modifier.size(28.dp),
      )
    }
  }
}
