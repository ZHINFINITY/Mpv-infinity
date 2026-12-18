/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MpvFlowLogConfigTest {
  @Test
  fun mpvFlowKeepsCadenceInfoForFpsAndSuppressesVerboseGlobalNoise() {
    assertEquals(
      "all=warn,vo/gpu-next=info",
      MpvFlowLogConfig.messageLevelOption(
        mpvFlowEnabled = true,
        frameInterpolationEnabled = true,
        verboseLogging = false,
      ),
    )
  }

  @Test
  fun releaseBuildNeverEnablesVerboseLogging() {
    assertEquals(
      "all=warn",
      MpvFlowLogConfig.messageLevelOption(
        mpvFlowEnabled = false,
        frameInterpolationEnabled = false,
        verboseLogging = true,
        debugBuild = false,
      ),
    )
    assertEquals(
      "all=warn",
      MpvFlowLogConfig.messageLevelOption(
        mpvFlowEnabled = true,
        frameInterpolationEnabled = true,
        verboseLogging = true,
        debugBuild = false,
      ),
    )
  }

  @Test
  fun debugBuildFlowKeepsCadenceInfoWhenVerboseOff() {
    assertEquals(
      "all=warn,vo/gpu-next=info",
      MpvFlowLogConfig.messageLevelOption(
        mpvFlowEnabled = true,
        frameInterpolationEnabled = true,
        verboseLogging = false,
        debugBuild = true,
      ),
    )
  }

  @Test
  fun debugBuildVerboseFlowRaisesOnlyGpuNextToVerbose() {
    assertEquals(
      "all=warn,vo/gpu-next=v",
      MpvFlowLogConfig.messageLevelOption(
        mpvFlowEnabled = true,
        frameInterpolationEnabled = true,
        verboseLogging = true,
        debugBuild = true,
      ),
    )
  }

  @Test
  fun nonFlowLoggingLevelsRemainUnchanged() {
    assertEquals(
      "all=info",
      MpvFlowLogConfig.messageLevelOption(
        mpvFlowEnabled = false,
        frameInterpolationEnabled = true,
        verboseLogging = false,
      ),
    )
    assertEquals(
      "all=v",
      MpvFlowLogConfig.messageLevelOption(
        mpvFlowEnabled = false,
        frameInterpolationEnabled = false,
        verboseLogging = true,
      ),
    )
    assertEquals(
      "all=warn",
      MpvFlowLogConfig.messageLevelOption(
        mpvFlowEnabled = false,
        frameInterpolationEnabled = false,
        verboseLogging = false,
      ),
    )
  }

  @Test
  fun releaseFlowEnablesCadenceInfoOnlyWhileStatsOverlayIsVisible() {
    val basePolicy =
      MpvFlowLogConfig.messageLevelOption(
        mpvFlowEnabled = true,
        frameInterpolationEnabled = true,
        verboseLogging = false,
        debugBuild = false,
      )
    try {
      assertEquals("all=warn", MpvFlowLogConfig.effectiveMessageLevelOption(basePolicy, mpvFlowEnabled = true))
      assertEquals(
        "all=warn,vo/gpu-next=info",
        MpvFlowLogConfig.statsOverlayDiagnosticsPolicy(),
      )
      assertEquals(
        "all=warn,vo/gpu-next=info",
        MpvFlowLogConfig.effectiveMessageLevelOption(basePolicy, mpvFlowEnabled = true),
      )
      assertEquals("all=warn", MpvFlowLogConfig.statsOverlayDiagnosticsRestorePolicy())
      assertEquals("all=warn", MpvFlowLogConfig.effectiveMessageLevelOption(basePolicy, mpvFlowEnabled = true))
    } finally {
      MpvFlowLogConfig.statsOverlayDiagnosticsRestorePolicy()
    }
  }

  @Test
  fun statsOverlayDoesNotRaiseLoggingWhenFlowIsInactiveOrAlreadyVerbose() {
    try {
      MpvFlowLogConfig.effectiveMessageLevelOption("all=warn", mpvFlowEnabled = false)
      assertNull(MpvFlowLogConfig.statsOverlayDiagnosticsPolicy())
      MpvFlowLogConfig.statsOverlayDiagnosticsRestorePolicy()

      val debugFlowPolicy =
        MpvFlowLogConfig.messageLevelOption(
          mpvFlowEnabled = true,
          frameInterpolationEnabled = true,
          verboseLogging = false,
          debugBuild = true,
        )
      assertEquals(
        "all=warn,vo/gpu-next=info",
        MpvFlowLogConfig.effectiveMessageLevelOption(debugFlowPolicy, mpvFlowEnabled = true),
      )
      assertNull(MpvFlowLogConfig.statsOverlayDiagnosticsPolicy())
    } finally {
      MpvFlowLogConfig.statsOverlayDiagnosticsRestorePolicy()
    }
  }

  @Test
  fun publicationReappliesOverlayPolicyAfterCoreBecomesReady() {
    val basePolicy =
      MpvFlowLogConfig.messageLevelOption(
        mpvFlowEnabled = true,
        frameInterpolationEnabled = true,
        verboseLogging = false,
        debugBuild = false,
      )
    try {
      MpvFlowLogConfig.effectiveMessageLevelOption("all=warn", mpvFlowEnabled = false)
      assertNull(MpvFlowLogConfig.currentMessageLevelOption())

      MpvFlowLogConfig.effectiveMessageLevelOption(basePolicy, mpvFlowEnabled = true)
      assertEquals("all=warn", MpvFlowLogConfig.currentMessageLevelOption())

      MpvFlowLogConfig.statsOverlayDiagnosticsPolicy()
      assertEquals("all=warn,vo/gpu-next=info", MpvFlowLogConfig.currentMessageLevelOption())

      MpvFlowLogConfig.statsOverlayDiagnosticsRestorePolicy()
      assertEquals("all=warn", MpvFlowLogConfig.currentMessageLevelOption())

      MpvFlowLogConfig.effectiveMessageLevelOption("all=warn", mpvFlowEnabled = false)
      assertNull(MpvFlowLogConfig.currentMessageLevelOption())
    } finally {
      MpvFlowLogConfig.statsOverlayDiagnosticsRestorePolicy()
      MpvFlowLogConfig.effectiveMessageLevelOption("all=warn", mpvFlowEnabled = false)
    }
  }
}
