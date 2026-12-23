package app.infinity.mpvz.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrecisionSliderPolicyTest {
  @Test
  fun integerRangeStepsByOneAndClamps() {
    val range = 0f..30f
    assertEquals(1f, PrecisionSliderPolicy.defaultStep(range, steps = 29), 0.001f)
    assertEquals(8f, PrecisionSliderPolicy.stepBy(7f, +1, range, 1f), 0.001f)
    assertEquals(6f, PrecisionSliderPolicy.stepBy(7f, -1, range, 1f), 0.001f)
    assertEquals(0f, PrecisionSliderPolicy.stepBy(0f, -1, range, 1f), 0.001f)
    assertEquals(30f, PrecisionSliderPolicy.stepBy(30f, +1, range, 1f), 0.001f)
    assertEquals("7", PrecisionSliderPolicy.format(7f, range, steps = 29))
    assertEquals(15f, PrecisionSliderPolicy.parse("15", range, steps = 29)!!, 0.001f)
    assertEquals(30f, PrecisionSliderPolicy.parse("999", range, steps = 29)!!, 0.001f)
  }

  @Test
  fun percentRangeFormatsAndParsesWholePercentages() {
    val range = 0f..2f
    assertTrue(PrecisionSliderPolicy.isPercentRange(range, steps = 0))
    assertEquals(0.01f, PrecisionSliderPolicy.defaultStep(range, steps = 0), 0.0001f)
    assertEquals("44%", PrecisionSliderPolicy.format(0.44f, range, steps = 0))
    assertEquals(0.45f, PrecisionSliderPolicy.stepBy(0.44f, +1, range, 0.01f), 0.0001f)
    assertEquals(0.44f, PrecisionSliderPolicy.parse("44%", range, steps = 0)!!, 0.0001f)
    assertEquals(0.44f, PrecisionSliderPolicy.parse("44", range, steps = 0)!!, 0.0001f)
    assertEquals(2f, PrecisionSliderPolicy.parse("250", range, steps = 0)!!, 0.0001f)
    assertNull(PrecisionSliderPolicy.parse("abc", range, steps = 0))
  }

  @Test
  fun decimalRangeFormatsToOneDecimalPlace() {
    val range = 0.5f..3f
    assertEquals(0.1f, PrecisionSliderPolicy.defaultStep(range, steps = 0), 0.001f)
    assertEquals("1.2", PrecisionSliderPolicy.format(1.2f, range, steps = 0))
    assertEquals(1.3f, PrecisionSliderPolicy.stepBy(1.2f, +1, range, 0.1f), 0.001f)
    assertEquals(1.5f, PrecisionSliderPolicy.parse("1.5", range, steps = 0)!!, 0.001f)
  }
}
