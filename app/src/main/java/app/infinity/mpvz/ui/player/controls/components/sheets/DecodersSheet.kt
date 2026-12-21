/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player.controls.components.sheets

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import android.widget.Toast
import app.infinity.mpvz.BuildConfig
import app.infinity.mpvz.R
import app.infinity.mpvz.presentation.components.PlayerSheet
import app.infinity.mpvz.ui.player.Decoder
import app.infinity.mpvz.ui.player.DecoderUiPolicy
import app.infinity.mpvz.ui.player.PlaybackEngineMode
import app.infinity.mpvz.ui.player.PlaybackSession
import app.infinity.mpvz.ui.player.RendererBackendPolicy

@Composable
fun DecodersSheet(
  selectedDecoder: Decoder,
  onSelect: (Decoder) -> Unit,
  selectedEngine: PlaybackEngineMode = PlaybackEngineMode.MPV,
  activeEngine: PlaybackEngineMode = selectedEngine,
  onSelectEngine: (PlaybackEngineMode) -> Unit = {},
  engineOverrideActive: Boolean = false,
  onResetEngine: () -> Unit = {},
  onDismissRequest: () -> Unit,
) {
  val gpuApi by PlaybackSession.propString["gpu-api"].collectAsState()
  val isVulkanActive = gpuApi == "vulkan"
  val directMediaCodecAllowed = RendererBackendPolicy.canUseDirectMediaCodec(
    usesVulkan = isVulkanActive,
    buildSupportsMediaCodecVulkan = BuildConfig.MPV_SUPPORTS_MEDIACODEC_VULKAN,
  )
  val tabs = DecoderUiPolicy.playerEngineTabs()
  val selectedTab = tabs.indexOf(selectedEngine.takeIf { it in tabs } ?: activeEngine).coerceAtLeast(0)
  val context = LocalContext.current


  PlayerSheet(onDismissRequest) {
    Column {
      ScrollableTabRow(
        selectedTabIndex = selectedTab,
        // PlayerSheet owns the glass/backdrop. The default tab-row surface is
        // opaque and produced the black full-width rectangle in the decoder sheet.
        containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
        divider = {},
      ) {
        tabs.forEachIndexed { index, engine ->
          Tab(
            selected = selectedTab == index,
            onClick = { onSelectEngine(engine) },
            text = { Text(engine.title) },
          )
        }
      }
      if (engineOverrideActive) {
        TextButton(
          onClick = onResetEngine,
          modifier = Modifier.align(Alignment.End),
        ) {
          Text(stringResource(R.string.generic_reset))
        }
      }
      LazyColumn {
        if (activeEngine == PlaybackEngineMode.NATIVE) {
          item(key = "native-active") {
            AudioTrackRow(
              title = "Native playback engine active",
              isSelected = true,
              onClick = {},
            )
          }
        } else {
          items(Decoder.entries.minusElement(Decoder.Auto), key = { it.name }) { decoder ->
            AudioTrackRow(
              title = stringResource(R.string.player_sheets_decoder_formatted, decoder.title, decoder.value),
              isSelected = selectedDecoder == decoder,
              enabled = true,
              onClick = {
                if (decoder == Decoder.HWPlus && !directMediaCodecAllowed) {
                  val messageRes =
                    if (isVulkanActive && !BuildConfig.MPV_SUPPORTS_MEDIACODEC_VULKAN) {
                      R.string.toast_hwplus_unsupported_build
                    } else {
                      R.string.toast_hwplus_requires_vulkan
                    }
                  Toast.makeText(
                    context,
                    context.getString(messageRes),
                    Toast.LENGTH_SHORT,
                  ).show()
                } else {
                  onSelect(decoder)
                }
              },
            )
          }
        }
      }
    }
  }
}

private const val NATIVE_ENGINE_LABEL = "Native"

@Suppress("unused")
private fun nativeEngineLabel(): String = NATIVE_ENGINE_LABEL
