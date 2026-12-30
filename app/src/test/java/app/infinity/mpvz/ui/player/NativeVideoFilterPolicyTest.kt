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
  fun reinitializesSdrEffectsOnConfirmedNonIdentitySdrAcrossAllApiLevels() {
    val none = NativeVideoFilterConfig.NONE
    val vivid = NativeVideoFilterConfig.fromPreset(FilterPreset.VIVID)

    assertTrue(
      NativeVideoFilterPolicy.shouldReinitializeForSdrEffects(
        config = vivid,
        hasFlowSink = false,
        requiresHdrPassthrough = false,
        effectsPipelineInitialized = false,
        playerIsIdle = false,
      ),
    )
    assertFalse(
      NativeVideoFilterPolicy.shouldReinitializeForSdrEffects(
        config = vivid,
        hasFlowSink = false,
        requiresHdrPassthrough = true,
        effectsPipelineInitialized = false,
        playerIsIdle = false,
      ),
    )
    assertFalse(
      NativeVideoFilterPolicy.shouldReinitializeForSdrEffects(
        config = none,
        hasFlowSink = false,
        requiresHdrPassthrough = false,
        effectsPipelineInitialized = false,
        playerIsIdle = false,
      ),
    )
    assertFalse(
      NativeVideoFilterPolicy.shouldReinitializeForSdrEffects(
        config = vivid,
        hasFlowSink = true,
        requiresHdrPassthrough = false,
        effectsPipelineInitialized = false,
        playerIsIdle = false,
      ),
    )
    assertFalse(
      NativeVideoFilterPolicy.shouldReinitializeForSdrEffects(
        config = vivid,
        hasFlowSink = false,
        requiresHdrPassthrough = false,
        effectsPipelineInitialized = true,
        playerIsIdle = false,
      ),
    )
  }

  @Test
  fun sdrFilterReinitializationPreservesExactPositionNearEof() {
    val root = generateSequence(java.io.File(requireNotNull(System.getProperty("user.dir")))) { it.parentFile }
      .first { java.io.File(it, "app/src/main/java/app/infinity/mpvz").isDirectory }
    val engine = java.io.File(
      root,
      "app/src/main/java/app/infinity/mpvz/ui/player/NativeMedia3Engine.kt",
    ).readText()
    val reinit = engine.substringAfter("private fun reinitializePlayerForSdrEffects(")
      .substringBefore("private fun applyViewColorFilterFallback(")
    assertFalse(
      "Filter initialization reload must not pull playback position backward near EOF",
      reinit.contains("clampRecoveryResumePositionMs"),
    )
    assertTrue(reinit.contains("sdrEffectsInitAttempted = true"))
    assertTrue(reinit.contains("sdrEffectsInitAttemptedItemKey = mediaUri.toString()"))
    assertTrue(reinit.contains("NativeVideoFilterPolicy.canRestartForFormatCallback("))
    val addSub = engine.substringAfter("fun addExternalSubtitle(")
      .substringBefore("fun toggleExternalSubtitle(")
    assertTrue(addSub.contains("sdrEffectsInitAttempted = false"))
    assertTrue(addSub.contains("sdrEffectsInitAttemptedItemKey = null"))
  }

  @Test
  fun formatCallbackRestartRequiresMatchingCurrentItemToken() {
    val active = NativePlaybackErrorToken(mediaItemEpoch = 7L, playbackGeneration = 2L)
    val stale = NativePlaybackErrorToken(mediaItemEpoch = 6L, playbackGeneration = 2L)
    val isCurrent: (NativePlaybackErrorToken) -> Boolean = { it == active }

    assertTrue(
      NativeVideoFilterPolicy.canRestartForFormatCallback(
        eventToken = active,
        currentItemToken = active,
        requireEventToken = true,
        isCurrentToken = isCurrent,
      ),
    )
    assertFalse(
      "Stale format callback from an earlier item must never restart the current item",
      NativeVideoFilterPolicy.canRestartForFormatCallback(
        eventToken = stale,
        currentItemToken = active,
        requireEventToken = true,
        isCurrentToken = isCurrent,
      ),
    )
    assertFalse(
      "Format callback without a verified event token must not restart playback",
      NativeVideoFilterPolicy.canRestartForFormatCallback(
        eventToken = null,
        currentItemToken = active,
        requireEventToken = true,
        isCurrentToken = isCurrent,
      ),
    )
    assertTrue(
      "Manual filter adjustment on the active item may restart without an AnalyticsListener event token",
      NativeVideoFilterPolicy.canRestartForFormatCallback(
        eventToken = null,
        currentItemToken = active,
        requireEventToken = false,
        isCurrentToken = isCurrent,
      ),
    )
    assertFalse(
      "Superseded current item token must block restarts even on manual filter adjustments",
      NativeVideoFilterPolicy.canRestartForFormatCallback(
        eventToken = null,
        currentItemToken = stale,
        requireEventToken = false,
        isCurrentToken = isCurrent,
      ),
    )
  }

  @Test
  fun sdrEffectsRestartAllowanceIsScopedPerMediaItem() {
    val itemA = "file:///storage/emulated/0/Movies/episode_01.mkv"
    val itemB = "file:///storage/emulated/0/Movies/episode_02.mkv"

    assertTrue(
      NativeVideoFilterPolicy.canAttemptSdrEffectsInit(
        attempted = false,
        attemptedItemKey = null,
        currentItemKey = itemA,
      ),
    )
    assertFalse(
      "Same item must not retry in an infinite loop after a failed SDR effects init",
      NativeVideoFilterPolicy.canAttemptSdrEffectsInit(
        attempted = true,
        attemptedItemKey = itemA,
        currentItemKey = itemA,
      ),
    )
    assertTrue(
      "A new item played in the same engine must get a fresh SDR effects init allowance",
      NativeVideoFilterPolicy.canAttemptSdrEffectsInit(
        attempted = true,
        attemptedItemKey = itemA,
        currentItemKey = itemB,
      ),
    )
    assertFalse(
      NativeVideoFilterPolicy.canAttemptSdrEffectsInit(
        attempted = false,
        attemptedItemKey = null,
        currentItemKey = null,
      ),
    )
  }
}
