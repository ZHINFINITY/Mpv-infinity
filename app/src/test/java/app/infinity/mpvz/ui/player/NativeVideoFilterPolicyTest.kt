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
  fun skipsMedia3SetVideoEffectsOnHdrAndIdentityWhenNotPreviouslyApplied() {
    val none = NativeVideoFilterConfig.NONE
    val vivid = NativeVideoFilterConfig.fromPreset(FilterPreset.VIVID)

    assertFalse(
      NativeVideoFilterPolicy.shouldInvokeMedia3SetVideoEffects(
        config = none,
        hasFlowSink = false,
        requiresHdrPassthrough = true,
        effectsCurrentlyApplied = false,
      ),
    )
    assertFalse(
      NativeVideoFilterPolicy.shouldInvokeMedia3SetVideoEffects(
        config = vivid,
        hasFlowSink = false,
        requiresHdrPassthrough = true,
        effectsCurrentlyApplied = false,
      ),
    )
    assertFalse(
      NativeVideoFilterPolicy.shouldInvokeMedia3SetVideoEffects(
        config = none,
        hasFlowSink = false,
        requiresHdrPassthrough = false,
        effectsCurrentlyApplied = false,
      ),
    )
    assertTrue(
      NativeVideoFilterPolicy.shouldInvokeMedia3SetVideoEffects(
        config = vivid,
        hasFlowSink = false,
        requiresHdrPassthrough = false,
        effectsCurrentlyApplied = false,
      ),
    )
    assertTrue(
      NativeVideoFilterPolicy.shouldInvokeMedia3SetVideoEffects(
        config = none,
        hasFlowSink = false,
        requiresHdrPassthrough = true,
        effectsCurrentlyApplied = true,
      ),
    )
    assertFalse(
      NativeVideoFilterPolicy.shouldInvokeMedia3SetVideoEffects(
        config = vivid,
        hasFlowSink = true,
        requiresHdrPassthrough = false,
        effectsCurrentlyApplied = true,
      ),
    )
  }
}
