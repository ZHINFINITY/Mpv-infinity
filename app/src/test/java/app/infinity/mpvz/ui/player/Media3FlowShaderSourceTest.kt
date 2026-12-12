/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */
package app.infinity.mpvz.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Media3FlowShaderSourceTest {
  @Test
  fun glesShadersDeclareVersionDirectiveOnTheFirstLine() {
    val shaders =
      listOf(
        "COPY_VERTEX_SHADER" to Media3FlowVideoSink.COPY_VERTEX_SHADER,
        "COPY_EXTERNAL_FRAGMENT_SHADER" to Media3FlowVideoSink.COPY_EXTERNAL_FRAGMENT_SHADER,
        "BLIT_FRAGMENT_SHADER" to Media3FlowVideoSink.BLIT_FRAGMENT_SHADER,
      )

    shaders.forEach { (name, source) ->
      assertTrue("$name must start with #version 300 es on line 1", source.startsWith("#version 300 es\n"))
      assertEquals("#version 300 es", source.lineSequence().first())
    }
  }

  @Test
  fun shaderNormalizationStripsLeadingBlankLinesBeforeVersionDirective() {
    val raw = "\n      #version 300 es\n      void main() {}\n    "
    val normalized = Media3FlowVideoSink.normalizeShaderSource(raw)

    assertTrue(normalized.startsWith("#version 300 es\n"))
    assertEquals("#version 300 es", normalized.lineSequence().first())
  }
}
