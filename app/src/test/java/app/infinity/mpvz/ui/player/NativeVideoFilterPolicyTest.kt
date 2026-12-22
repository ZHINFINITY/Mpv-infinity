/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import android.app.Application
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class NativeVideoFilterPolicyTest {
  @Test
  fun nonePresetProducesIdentityAndZeroEffects() {
    val config = NativeVideoFilterConfig.fromPreset(FilterPreset.NONE)
    assertTrue(config.isIdentity())
    assertTrue(NativeVideoFilterPolicy.buildMedia3Effects(config).isEmpty())

    val matrix = NativeVideoFilterPolicy.buildColorMatrixValues(config)
    assertEquals(20, matrix.size)
    assertEquals(1f, matrix[0], 1e-5f)
    assertEquals(1f, matrix[6], 1e-5f)
    assertEquals(1f, matrix[12], 1e-5f)
    assertEquals(1f, matrix[18], 1e-5f)
  }

  @Test
  fun allNonNonePresetsProduceNonEmptyEffectsAndValidColorMatrices() {
    FilterPreset.entries
      .filter { it != FilterPreset.NONE }
      .forEach { preset ->
        val config = NativeVideoFilterConfig.fromPreset(preset)
        assertFalse("Preset $preset must not be identity", config.isIdentity())
        val effects = NativeVideoFilterPolicy.buildMedia3Effects(config)
        assertTrue("Preset $preset should produce at least one Media3 Effect", effects.isNotEmpty())

        val matrix = NativeVideoFilterPolicy.buildColorMatrixValues(config)
        assertEquals(20, matrix.size)
        assertTrue("Color matrix for $preset must have finite entries", matrix.all { it.isFinite() })
      }
  }

  @Test
  fun skipsMedia3SetVideoEffectsOnHdrIdentityAndPostPrepareUninitializedSdr() {
    val none = NativeVideoFilterConfig.NONE
    val vivid = NativeVideoFilterConfig.fromPreset(FilterPreset.VIVID)

    // Never touch setVideoEffects on unknown/HDR streams when pipeline is uninitialized.
    assertFalse(
      NativeVideoFilterPolicy.shouldInvokeMedia3SetVideoEffects(
        config = none,
        hasFlowSink = false,
        requiresHdrPassthrough = true,
        effectsPipelineInitialized = false,
        playerIsIdle = true,
      ),
    )
    assertFalse(
      NativeVideoFilterPolicy.shouldInvokeMedia3SetVideoEffects(
        config = vivid,
        hasFlowSink = false,
        requiresHdrPassthrough = true,
        effectsPipelineInitialized = false,
        playerIsIdle = true,
      ),
    )
    // Never touch setVideoEffects on SDR with identity filter when pipeline is uninitialized.
    assertFalse(
      NativeVideoFilterPolicy.shouldInvokeMedia3SetVideoEffects(
        config = none,
        hasFlowSink = false,
        requiresHdrPassthrough = false,
        effectsPipelineInitialized = false,
        playerIsIdle = true,
      ),
    )
    // Post-prepare SDR with uninitialized pipeline must keep RenderEffect fallback instead of
    // violating Media3's pre-prepare ordering requirement.
    assertFalse(
      NativeVideoFilterPolicy.shouldInvokeMedia3SetVideoEffects(
        config = vivid,
        hasFlowSink = false,
        requiresHdrPassthrough = false,
        effectsPipelineInitialized = false,
        playerIsIdle = false,
      ),
    )
    // Pre-prepare (STATE_IDLE) SDR or already-initialized pipeline may invoke setVideoEffects.
    assertTrue(
      NativeVideoFilterPolicy.shouldInvokeMedia3SetVideoEffects(
        config = vivid,
        hasFlowSink = false,
        requiresHdrPassthrough = false,
        effectsPipelineInitialized = false,
        playerIsIdle = true,
      ),
    )
    assertTrue(
      NativeVideoFilterPolicy.shouldInvokeMedia3SetVideoEffects(
        config = vivid,
        hasFlowSink = false,
        requiresHdrPassthrough = false,
        effectsPipelineInitialized = true,
        playerIsIdle = false,
      ),
    )
    // Already-initialized pipeline must be cleared when switching to HDR.
    assertTrue(
      NativeVideoFilterPolicy.shouldInvokeMedia3SetVideoEffects(
        config = none,
        hasFlowSink = false,
        requiresHdrPassthrough = true,
        effectsPipelineInitialized = true,
        playerIsIdle = false,
      ),
    )
    // Media3 Flow sink never accepts setVideoEffects.
    assertFalse(
      NativeVideoFilterPolicy.shouldInvokeMedia3SetVideoEffects(
        config = vivid,
        hasFlowSink = true,
        requiresHdrPassthrough = false,
        effectsPipelineInitialized = true,
        playerIsIdle = true,
      ),
    )
  }

  @Test
  fun reinitializesLegacySdrEffectsOnlyBelowApi31OnConfirmedNonIdentitySdr() {
    val none = NativeVideoFilterConfig.NONE
    val vivid = NativeVideoFilterConfig.fromPreset(FilterPreset.VIVID)

    assertTrue(
      NativeVideoFilterPolicy.shouldReinitializeForLegacySdrEffects(
        config = vivid,
        hasFlowSink = false,
        requiresHdrPassthrough = false,
        effectsPipelineInitialized = false,
        playerIsIdle = false,
        sdkInt = 30,
      ),
    )
    assertFalse(
      NativeVideoFilterPolicy.shouldReinitializeForLegacySdrEffects(
        config = vivid,
        hasFlowSink = false,
        requiresHdrPassthrough = false,
        effectsPipelineInitialized = false,
        playerIsIdle = false,
        sdkInt = 31,
      ),
    )
    assertFalse(
      NativeVideoFilterPolicy.shouldReinitializeForLegacySdrEffects(
        config = vivid,
        hasFlowSink = false,
        requiresHdrPassthrough = true,
        effectsPipelineInitialized = false,
        playerIsIdle = false,
        sdkInt = 30,
      ),
    )
    assertFalse(
      NativeVideoFilterPolicy.shouldReinitializeForLegacySdrEffects(
        config = none,
        hasFlowSink = false,
        requiresHdrPassthrough = false,
        effectsPipelineInitialized = false,
        playerIsIdle = false,
        sdkInt = 30,
      ),
    )
    assertFalse(
      NativeVideoFilterPolicy.shouldReinitializeForLegacySdrEffects(
        config = vivid,
        hasFlowSink = true,
        requiresHdrPassthrough = false,
        effectsPipelineInitialized = false,
        playerIsIdle = false,
        sdkInt = 30,
      ),
    )
    assertFalse(
      NativeVideoFilterPolicy.shouldReinitializeForLegacySdrEffects(
        config = vivid,
        hasFlowSink = false,
        requiresHdrPassthrough = false,
        effectsPipelineInitialized = true,
        playerIsIdle = false,
        sdkInt = 30,
      ),
    )
  }

  @Test
  fun legacySdrFilterReinitializationPreservesExactPositionNearEof() {
    val root = generateSequence(java.io.File(requireNotNull(System.getProperty("user.dir")))) { it.parentFile }
      .first { java.io.File(it, "app/src/main/java/app/infinity/mpvz").isDirectory }
    val engine = java.io.File(
      root,
      "app/src/main/java/app/infinity/mpvz/ui/player/NativeMedia3Engine.kt",
    ).readText()
    val reinit = engine.substringAfter("private fun reinitializePlayerForLegacySdrEffects(")
      .substringBefore("private fun applyViewColorFilterFallback(")
    assertFalse(
      "Filter initialization reload must not pull playback position backward near EOF",
      reinit.contains("clampRecoveryResumePositionMs"),
    )
    assertTrue(reinit.contains("legacySdrEffectsInitAttempted = true"))
  }
}
