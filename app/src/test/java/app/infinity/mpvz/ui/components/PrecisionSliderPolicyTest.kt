package app.infinity.mpvz.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrecisionSliderPolicyTest {
  @Test
  fun integerRangeStepsByOneAndClamps() {
    val range = 0f..30f
    assertEquals(1f, PrecisionSliderPolicy.defaultStep(range, steps = 29, integerMode = true), 0.001f)
    assertEquals(8f, PrecisionSliderPolicy.stepBy(7f, +1, range, 1f), 0.001f)
    assertEquals(6f, PrecisionSliderPolicy.stepBy(7f, -1, range, 1f), 0.001f)
    assertEquals(0f, PrecisionSliderPolicy.stepBy(0f, -1, range, 1f), 0.001f)
    assertEquals(30f, PrecisionSliderPolicy.stepBy(30f, +1, range, 1f), 0.001f)
    assertEquals("7", PrecisionSliderPolicy.format(7f, range, steps = 29, integerMode = true))
    assertEquals(15f, PrecisionSliderPolicy.parse("15", range, steps = 29, integerMode = true)!!, 0.001f)
    assertEquals(30f, PrecisionSliderPolicy.parse("999", range, steps = 29, integerMode = true)!!, 0.001f)
  }

  @Test
  fun percentRangeUsesConsistentPercentUnitsForAllInputs() {
    val range = 0f..2f
    assertTrue(PrecisionSliderPolicy.isPercentRange(range, steps = 0))
    assertEquals(0.01f, PrecisionSliderPolicy.defaultStep(range, steps = 0), 0.0001f)
    assertEquals("44%", PrecisionSliderPolicy.format(0.44f, range, steps = 0))
    assertEquals(0.45f, PrecisionSliderPolicy.stepBy(0.44f, +1, range, 0.01f), 0.0001f)
    // Bare "1" must parse as 1% (0.01f), never 100% (1f)
    assertEquals(0.01f, PrecisionSliderPolicy.parse("1", range, steps = 0)!!, 0.0001f)
    assertEquals(0.44f, PrecisionSliderPolicy.parse("44%", range, steps = 0)!!, 0.0001f)
    assertEquals(0.44f, PrecisionSliderPolicy.parse("44", range, steps = 0)!!, 0.0001f)
    assertEquals(2f, PrecisionSliderPolicy.parse("250", range, steps = 0)!!, 0.0001f)
    assertEquals("12.3", PrecisionSliderPolicy.editableText(0.123f, range, steps = 0))
    assertNull(PrecisionSliderPolicy.parse("abc", range, steps = 0))
  }

  @Test
  fun continuousFloatRangesKeepDecimalsAndOriginRelativeSteps() {
    val zoomRange = -1f..3f
    assertFalse(PrecisionSliderPolicy.isIntegerRange(zoomRange, steps = 0, integerMode = false))
    assertEquals(0.1f, PrecisionSliderPolicy.defaultStep(zoomRange, steps = 0, integerMode = false), 0.001f)
    assertEquals("0.25", PrecisionSliderPolicy.format(0.25f, zoomRange, steps = 0, integerMode = false))
    assertEquals("0.25", PrecisionSliderPolicy.editableText(0.25f, zoomRange, steps = 0, integerMode = false))

    // Spread slider: 0.05f..0.80f with steps = 75 -> step = 0.75f / 76
    val spreadRange = 0.05f..0.80f
    val spreadStep = PrecisionSliderPolicy.defaultStep(spreadRange, steps = 75, integerMode = false)
    val nextSpread = PrecisionSliderPolicy.stepBy(0.05f, +1, spreadRange, spreadStep)
    assertEquals(0.05f + 0.75f / 76f, nextSpread, 0.00001f)
  }
}
