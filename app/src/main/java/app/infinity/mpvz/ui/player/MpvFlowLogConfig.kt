/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

internal object MpvFlowLogConfig {
  // MPV emits measured runtime_cadence at INFO, which the diagnostics overlay reads from logcat.
  // Stable builds stay at WARN during playback; only the overlay raises gpu-next to INFO on demand.
  const val WARN_ONLY = "all=warn"
  const val FLOW_VERBOSE_DIAGNOSTICS = "all=warn,vo/gpu-next=info"
  const val FLOW_TRACE_DIAGNOSTICS = "all=warn,vo/gpu-next=v"

  @Volatile private var activeFlowPolicy: String? = null

  @Volatile private var statsOverlayVisible: Boolean = false

  fun messageLevelOption(
    mpvFlowEnabled: Boolean,
    frameInterpolationEnabled: Boolean,
    verboseLogging: Boolean,
    debugBuild: Boolean = true,
  ): String =
    when {
      mpvFlowEnabled && debugBuild && verboseLogging -> FLOW_TRACE_DIAGNOSTICS
      mpvFlowEnabled && debugBuild -> FLOW_VERBOSE_DIAGNOSTICS
      mpvFlowEnabled -> WARN_ONLY
      frameInterpolationEnabled -> "all=info"
      verboseLogging && debugBuild -> "all=v"
      else -> WARN_ONLY
    }

  fun effectiveMessageLevelOption(
    basePolicy: String,
    mpvFlowEnabled: Boolean,
  ): String {
    activeFlowPolicy = basePolicy.takeIf { mpvFlowEnabled }
    return if (mpvFlowEnabled && statsOverlayVisible && basePolicy == WARN_ONLY) {
      FLOW_VERBOSE_DIAGNOSTICS
    } else {
      basePolicy
    }
  }

  fun statsOverlayDiagnosticsPolicy(): String? {
    statsOverlayVisible = true
    return activeFlowPolicy?.takeIf { it == WARN_ONLY }?.let { FLOW_VERBOSE_DIAGNOSTICS }
  }

  fun statsOverlayDiagnosticsRestorePolicy(): String? {
    statsOverlayVisible = false
    return activeFlowPolicy?.takeIf { it == WARN_ONLY }
  }

  fun currentMessageLevelOption(): String? =
    activeFlowPolicy?.takeIf { it == WARN_ONLY }?.let {
      if (statsOverlayVisible) FLOW_VERBOSE_DIAGNOSTICS else WARN_ONLY
    }
}
