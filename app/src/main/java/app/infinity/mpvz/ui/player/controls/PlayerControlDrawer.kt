/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player.controls

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.infinity.mpvz.R
import app.infinity.mpvz.preferences.AppearancePreferences
import app.infinity.mpvz.preferences.PlayerButton
import app.infinity.mpvz.preferences.getPlayerButtonLabel
import app.infinity.mpvz.ui.icons.Icon
import app.infinity.mpvz.ui.icons.Icons
import app.infinity.mpvz.ui.player.controls.components.LocalHidePlayerButtonsBackground
import app.infinity.mpvz.ui.player.controls.components.LocalPlayerGlassSurfaceOwner
import app.infinity.mpvz.ui.player.controls.components.panels.DraggablePanel
import app.infinity.mpvz.ui.theme.controlColor
import androidx.compose.ui.graphics.luminance
import app.infinity.mpvz.ui.theme.CleanFrostedGlassPolicy
import app.infinity.mpvz.ui.theme.liquidGlassPane
import app.infinity.mpvz.ui.theme.spacing
import app.infinity.mpvz.preferences.preference.collectAsState
import org.koin.compose.koinInject

@Composable
internal fun PlayerControlDrawer(
  buttons: List<PlayerButton>,
  activeButtons: Set<PlayerButton>,
  controlsVisible: Boolean,
  panelVisible: Boolean,
  onPanelVisibilityChanged: (Boolean) -> Unit,
  renderButton: @Composable (PlayerButton) -> Unit,
) {
  val clickEvent = LocalPlayerButtonsClickEvent.current
  val openPanel = {
    if (controlsVisible && buttons.isNotEmpty() && !panelVisible) {
      clickEvent()
      onPanelVisibilityChanged(true)
    }
  }
  val closePanel = { onPanelVisibilityChanged(false) }
  BackHandler(enabled = panelVisible, onBack = closePanel)

  Box(Modifier.fillMaxSize()) {
    AnimatedVisibility(
      visible = controlsVisible && buttons.isNotEmpty() && !panelVisible,
      modifier = Modifier.align(Alignment.CenterEnd),
      enter =
        fadeIn(animationSpec = tween(160)) +
          slideInHorizontally(animationSpec = tween(180)) { it / 2 },
      exit =
        fadeOut(animationSpec = tween(140)) +
          slideOutHorizontally(animationSpec = tween(160)) { it / 2 },
    ) {
      PlayerControlEdgeHandle(
        enabled = controlsVisible,
        onOpen = openPanel,
      )
    }

    AnimatedVisibility(
      visible = panelVisible,
      modifier = Modifier.fillMaxSize(),
      enter =
        fadeIn(animationSpec = tween(180)) +
          slideInHorizontally(
            animationSpec = spring(dampingRatio = 0.88f, stiffness = 520f),
          ) { it / 3 },
      exit =
        fadeOut(animationSpec = tween(140)) +
          slideOutHorizontally(animationSpec = tween(180)) { it / 3 },
    ) {
      PlayerControlPanel(
        buttons = buttons,
        activeButtons = activeButtons,
        renderButton = renderButton,
        onDismissRequest = closePanel,
      )
    }
  }
}

@Composable
private fun PlayerControlEdgeHandle(
  enabled: Boolean,
  onOpen: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val density = LocalDensity.current
  val haptic = LocalHapticFeedback.current
  val interactionSource = remember { MutableInteractionSource() }
  val thresholdPx = with(density) { EdgePullThreshold.toPx() }
  val maxPullPx = with(density) { EdgePullMaximum.toPx() }
  var pullDistancePx by remember { mutableFloatStateOf(0f) }
  val animatedPull by
    animateFloatAsState(
      targetValue = pullDistancePx,
      animationSpec =
        spring(
          dampingRatio = 0.9f,
          stiffness = 900f,
        ),
      label = "PlayerDrawerEdgePull",
    )
  val pullProgress = (animatedPull / thresholdPx).coerceIn(0f, 1f)

  Box(
    modifier =
      modifier
        .width(EdgeTouchWidth)
        .fillMaxHeight(EdgeTouchHeightFraction)
        .pointerInput(enabled, thresholdPx, maxPullPx) {
          if (!enabled) return@pointerInput
          var thresholdReached = false
          detectHorizontalDragGestures(
            onDragStart = {
              thresholdReached = false
              pullDistancePx = 0f
            },
            onDragCancel = {
              pullDistancePx = 0f
            },
            onDragEnd = {
              pullDistancePx = 0f
            },
            onHorizontalDrag = { change, dragAmount ->
              val directedDelta = -dragAmount
              if (directedDelta > 0f || pullDistancePx > 0f) {
                change.consume()
                val resistance =
                  if (pullDistancePx >= thresholdPx && directedDelta > 0f) {
                    0.24f
                  } else {
                    1f
                  }
                pullDistancePx =
                  (pullDistancePx + directedDelta * resistance).coerceIn(0f, maxPullPx)
                if (!thresholdReached && pullDistancePx >= thresholdPx) {
                  thresholdReached = true
                  haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                  onOpen()
                } else if (thresholdReached && pullDistancePx < thresholdPx * 0.82f) {
                  thresholdReached = false
                }
              }
            },
          )
        }.clickable(
          enabled = enabled,
          interactionSource = interactionSource,
          indication = null,
          onClick = onOpen,
        ),
    contentAlignment = Alignment.CenterEnd,
  ) {
    Icon(
      imageVector = Icons.RoundedFilled.ChevronLeft,
      contentDescription = stringResource(R.string.player_sheets_more_title),
      tint = controlColor,
      modifier =
        Modifier
          .padding(end = 4.dp)
          .size(28.dp)
          .graphicsLayer {
            translationX = -animatedPull * 0.72f
            scaleX = 1f + pullProgress * 0.16f
            scaleY = 1f + pullProgress * 0.16f
          },
    )
  }
}

@Composable
private fun PlayerControlPanel(
  buttons: List<PlayerButton>,
  activeButtons: Set<PlayerButton>,
  renderButton: @Composable (PlayerButton) -> Unit,
  onDismissRequest: () -> Unit,
) {
  val parentClickEvent = LocalPlayerButtonsClickEvent.current
  val parentClickEventCurrent by rememberUpdatedState(parentClickEvent)
  val appearancePreferences = koinInject<AppearancePreferences>()
  val liquidGlassSurfaces by appearancePreferences.liquidGlassSurfaces.collectAsState()
  val playerControlsTheme by appearancePreferences.playerControlsTheme.collectAsState()

  DraggablePanel(
    modifier = Modifier.fillMaxSize(),
    header = { PlayerControlPanelHeader(onDismissRequest) },
    shape = RoundedCornerShape(24.dp),
    containerColor = when {
      liquidGlassSurfaces || playerControlsTheme.name == "Glass" || playerControlsTheme.name == "Glossy" ->
        if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) {
          Color.Black.copy(alpha = if (liquidGlassSurfaces) 0.24f else 0.20f)
        } else {
          Color.White.copy(alpha = if (liquidGlassSurfaces) 0.28f else 0.22f)
        }
      else -> MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.94f)
    },
    tonalElevation = 2.dp,
    shadowElevation = 10.dp,
    attachToScreenEdges = true,
    border = BorderStroke(
      1.dp,
      if (liquidGlassSurfaces || playerControlsTheme.name != "Classic") {
        if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) {
          Color.White.copy(alpha = 0.28f)
        } else {
          Color.Black.copy(alpha = 0.18f)
        }
      } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
      },
    ),
  ) {
    CompositionLocalProvider(
      LocalHidePlayerButtonsBackground provides true,
      LocalPlayerButtonsClickEvent provides {
        onDismissRequest()
        parentClickEventCurrent()
      },
    ) {
      PlayerControlPanelContent(
        buttons = buttons,
        activeButtons = activeButtons,
        renderButton = renderButton,
      )
    }
  }
}

@Composable
private fun PlayerControlPanelHeader(onDismissRequest: () -> Unit) {
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(
          start = MaterialTheme.spacing.medium,
          end = MaterialTheme.spacing.extraSmall,
          bottom = MaterialTheme.spacing.small,
        ),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = stringResource(R.string.player_sheets_more_title),
      style = MaterialTheme.typography.titleLarge,
      fontWeight = FontWeight.SemiBold,
      modifier = Modifier.weight(1f),
    )
    IconButton(onClick = onDismissRequest) {
      Icon(
        imageVector = Icons.RoundedFilled.Close,
        contentDescription = stringResource(R.string.generic_cancel),
      )
    }
  }
}

@Composable
private fun PlayerControlPanelContent(
  buttons: List<PlayerButton>,
  activeButtons: Set<PlayerButton>,
  renderButton: @Composable (PlayerButton) -> Unit,
) {
  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        // Keep the grid's viewport inset symmetric with the header's 16dp
        // leading inset; the small top inset separates the fixed header from
        // the first scroll item instead of letting its rounded rim touch it.
        .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 20.dp),
    verticalArrangement = Arrangement.spacedBy(PanelTileSpacing),
  ) {
    // Fixed rows avoid fractional-width wrap decisions. Every row has
    // equal weighted cells, so the third column cannot collapse into a gap.
    buttons.chunked(PlayerControlGridPolicy.columnCount).forEach { rowButtons ->
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(PanelTileSpacing),
      ) {
        rowButtons.forEach { button ->
          PlayerControlTile(
            button = button,
            active = button in activeButtons,
            renderButton = renderButton,
            modifier = Modifier.weight(1f),
          )
        }
        repeat(PlayerControlGridPolicy.columnCount - rowButtons.size) {
          Spacer(Modifier.weight(1f))
        }
      }
    }
  }
}

@Composable
private fun PlayerControlTile(
  button: PlayerButton,
  active: Boolean,
  renderButton: @Composable (PlayerButton) -> Unit,
  modifier: Modifier = Modifier,
) {
  val appearancePreferences = koinInject<AppearancePreferences>()
  val liquidGlassSurfaces by appearancePreferences.liquidGlassSurfaces.collectAsState()
  val playerControlsTheme by appearancePreferences.playerControlsTheme.collectAsState()
  val containerColor by
    animateColorAsState(
      targetValue =
        if (active) {
          MaterialTheme.colorScheme.primaryContainer
        } else if (liquidGlassSurfaces || playerControlsTheme.name != "Classic") {
          if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) {
            Color.Black.copy(alpha = if (liquidGlassSurfaces) 0.24f else 0.18f)
          } else {
            Color.White.copy(alpha = if (liquidGlassSurfaces) 0.28f else 0.20f)
          }
        } else {
          MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.78f)
        },
      animationSpec = tween(durationMillis = 180),
      label = "PlayerControlTileContainer",
    )
  val contentColor by
    animateColorAsState(
      targetValue =
        if (active) {
          MaterialTheme.colorScheme.onPrimaryContainer
        } else {
          MaterialTheme.colorScheme.onSurfaceVariant
        },
      animationSpec = tween(durationMillis = 180),
      label = "PlayerControlTileContent",
    )

  Surface(
    modifier = modifier
      .height(104.dp)
      .liquidGlassPane(
        enabled = liquidGlassSurfaces || playerControlsTheme.name != "Classic",
        opacity = if (liquidGlassSurfaces) 0.84f else 0.78f,
        highlight = if (active) 0.24f else 0.16f,
        cornerRadius = 18.dp,
      ),
    shape = RoundedCornerShape(18.dp),
    color = if (liquidGlassSurfaces) {
      if (active) {
        val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
        CleanFrostedGlassPolicy.vibrantAccent(MaterialTheme.colorScheme.primary, dark).copy(alpha = 0.26f)
      } else {
        Color.Transparent
      }
    } else containerColor,
    contentColor = contentColor,
    tonalElevation = if (active && !liquidGlassSurfaces) 2.dp else 0.dp,
  ) {
    Column(
      modifier =
        Modifier
          .fillMaxSize()
          .padding(horizontal = 6.dp, vertical = 8.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Center,
    ) {
      Box(
        modifier =
          Modifier
            .size(56.dp)
            .graphicsLayer {
              scaleX = if (liquidGlassSurfaces) 1f else PanelIconScale
              scaleY = if (liquidGlassSurfaces) 1f else PanelIconScale
            },
        contentAlignment = Alignment.Center,
      ) {
        CompositionLocalProvider(LocalPlayerGlassSurfaceOwner provides liquidGlassSurfaces) {
          renderButton(button)
        }
      }
      Spacer(Modifier.height(4.dp))
      Text(
        text = getPlayerButtonLabel(button),
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
        modifier = Modifier.fillMaxWidth(),
      )
    }
  }
}

private val EdgeTouchWidth = 48.dp
private val EdgePullThreshold = 64.dp
private val EdgePullMaximum = 92.dp
private val PanelTileSpacing = 8.dp
private const val PanelIconScale = 1.24f
private const val EdgeTouchHeightFraction = 0.34f
private const val PanelColumnCount = 3
