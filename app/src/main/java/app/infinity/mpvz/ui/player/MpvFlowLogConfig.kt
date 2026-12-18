/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

internal object MpvFlowLogConfig {
  // MPV emits measured runtime_cadence at INFO; WARN here would erase FPS statistics.
  // Debug builds only: stable builds have no cadence consumer, so they stay at WARN.
  const val FLOW_VERBOSE_DIAGNOSTICS = "all=warn,vo/gpu-next=info"
  const val FLOW_TRACE_DIAGNOSTICS = "all=warn,vo/gpu-next=v"

  fun messageLevelOption(
    mpvFlowEnabled: Boolean,
    frameInterpolationEnabled: Boolean,
    verboseLogging: Boolean,
    debugBuild: Boolean = true,
  ): String =
    when {
      mpvFlowEnabled && debugBuild && verboseLogging -> FLOW_TRACE_DIAGNOSTICS
      mpvFlowEnabled && debugBuild -> FLOW_VERBOSE_DIAGNOSTICS
      mpvFlowEnabled -> "all=warn"
      frameInterpolationEnabled -> "all=info"
      verboseLogging && debugBuild -> "all=v"
      else -> "all=warn"
    }
}
