package app.infinity.mpvz.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import app.infinity.mpvz.ui.theme.CleanFrostedGlassPolicy
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Pure formatting, parsing, and ±1 stepping math for precision sliders. */
object PrecisionSliderPolicy {
  private const val EPS = 1e-4f

  fun isPercentRange(
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    integerMode: Boolean? = null,
  ): Boolean {
    if (integerMode == true || steps > 0) return false
    return range.start >= 0f && range.endInclusive <= 2.01f && (range.endInclusive - range.start) <= 2.01f
  }

  fun isIntegerRange(
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    integerMode: Boolean? = null,
  ): Boolean {
    if (integerMode != null) return integerMode
    val span = range.endInclusive - range.start
    if (span <= 0f) return true
    val wholeBounds = abs(range.start - range.start.roundToInt()) < EPS &&
      abs(range.endInclusive - range.endInclusive.roundToInt()) < EPS
    return steps > 0 && wholeBounds && abs(span - (steps + 1)) < 0.05f
  }

  fun defaultStep(
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    integerMode: Boolean? = null,
  ): Float {
    val span = (range.endInclusive - range.start).coerceAtLeast(EPS)
    if (steps > 0) return span / (steps + 1)
    if (isIntegerRange(range, steps, integerMode)) return 1f
    if (isPercentRange(range, steps, integerMode)) return 0.01f
    return if (span <= 10f) 0.1f else 1f
  }

  fun stepBy(
    current: Float,
    deltaSteps: Int,
    range: ClosedFloatingPointRange<Float>,
    stepSize: Float,
  ): Float {
    val safeStep = if (stepSize.isFinite() && stepSize > 0f) stepSize else 1f
    val stepIndex = ((current - range.start) / safeStep).roundToInt() + deltaSteps
    val snapped = range.start + stepIndex * safeStep
    return snapped.coerceIn(range.start, range.endInclusive)
  }

  fun format(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    integerMode: Boolean? = null,
  ): String {
    val clamped = value.coerceIn(range.start, range.endInclusive)
    return when {
      isIntegerRange(range, steps, integerMode) -> clamped.roundToInt().toString()
      isPercentRange(range, steps, integerMode) -> "${(clamped * 100f).roundToInt()}%"
      else -> String.format(Locale.US, "%.2f", clamped).trimEnd('0').trimEnd('.')
    }
  }

  fun editableText(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    integerMode: Boolean? = null,
  ): String {
    val clamped = value.coerceIn(range.start, range.endInclusive)
    return when {
      isIntegerRange(range, steps, integerMode) -> clamped.roundToInt().toString()
      isPercentRange(range, steps, integerMode) -> {
        val pct = clamped * 100f
        String.format(Locale.US, "%.1f", pct).trimEnd('0').trimEnd('.')
      }
      else -> String.format(Locale.US, "%.3f", clamped).trimEnd('0').trimEnd('.')
    }
  }

  fun rangeHint(
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    integerMode: Boolean? = null,
  ): String =
    "${format(range.start, range, steps, integerMode)} – ${format(range.endInclusive, range, steps, integerMode)}"

  fun parse(
    raw: String,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    integerMode: Boolean? = null,
  ): Float? {
    val trimmed = raw.trim().removeSuffix("%").trim()
    val parsed = trimmed.toFloatOrNull() ?: return null
    if (!parsed.isFinite()) return null
    val scaled = if (isPercentRange(range, steps, integerMode)) {
      parsed / 100f
    } else {
      parsed
    }
    return scaled.coerceIn(range.start, range.endInclusive)
  }
}

/**
 * Compact `< value >` precision control for sliders:
 * - Tap or press-and-hold `<` / `>` to decrement/increment by 1 step (also accessible via
 *   TalkBack click action and keyboard Enter/Space).
 * - Tap the center value pill to type an exact number clamped to [valueRange].
 */
@Composable
fun PrecisionSliderValueControl(
  value: Float,
  valueText: String,
  valueRange: ClosedFloatingPointRange<Float>,
  onValueCommit: (Float) -> Unit,
  modifier: Modifier = Modifier,
  steps: Int = 0,
  integerMode: Boolean? = null,
  stepSize: Float = PrecisionSliderPolicy.defaultStep(valueRange, steps, integerMode),
  enabled: Boolean = true,
  dialogTitle: String? = null,
  editableValueText: String = PrecisionSliderPolicy.editableText(value, valueRange, steps, integerMode),
  parseInput: (String) -> Float? = { PrecisionSliderPolicy.parse(it, valueRange, steps, integerMode) },
) {
  val latestValue by rememberUpdatedState(value)
  val latestCommit by rememberUpdatedState(onValueCommit)
  val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
  val pillBg = if (dark) Color.White.copy(alpha = 0.08f) else Color(0xFF0F172A).copy(alpha = 0.06f)
  val pillBorder = if (dark) Color.White.copy(alpha = 0.14f) else Color(0xFF0F172A).copy(alpha = 0.12f)
  val canDec = enabled && value > valueRange.start + 1e-4f
  val canInc = enabled && value < valueRange.endInclusive - 1e-4f
  var editOpen by remember { mutableStateOf(false) }

  Row(
    modifier = modifier
      .height(30.dp)
      .clip(RoundedCornerShape(10.dp))
      .background(pillBg)
      .border(0.75.dp, pillBorder, RoundedCornerShape(10.dp)),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    StepperButton(
      symbol = "‹",
      description = "Decrease",
      enabled = canDec,
      onStep = {
        val next = PrecisionSliderPolicy.stepBy(latestValue, -1, valueRange, stepSize)
        if (next != latestValue) latestCommit(next)
      },
    )
    Box(
      modifier = Modifier
        .height(30.dp)
        .widthIn(min = 44.dp)
        .clickable(enabled = enabled, role = Role.Button) { editOpen = true }
        .padding(horizontal = 6.dp),
      contentAlignment = Alignment.Center,
    ) {
      Text(
        text = valueText,
        style = MaterialTheme.typography.labelMedium.copy(
          fontFeatureSettings = "tnum",
          fontWeight = FontWeight.SemiBold,
        ),
        color = if (enabled) CleanFrostedGlassPolicy.vibrantTextAccent(MaterialTheme.colorScheme.primary, dark) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
        maxLines = 1,
      )
    }
    StepperButton(
      symbol = "›",
      description = "Increase",
      enabled = canInc,
      onStep = {
        val next = PrecisionSliderPolicy.stepBy(latestValue, 1, valueRange, stepSize)
        if (next != latestValue) latestCommit(next)
      },
    )
  }

  if (editOpen) {
    val initialText = remember(editOpen) { editableValueText }
    var field by remember(editOpen) {
      mutableStateOf(TextFieldValue(initialText, TextRange(0, initialText.length)))
    }
    val focusRequester = remember { FocusRequester() }
    val commitText: () -> Unit = {
      if (field.text.trim() != initialText.trim()) {
        val parsed = parseInput(field.text)
        if (parsed != null) {
          onValueCommit(parsed.coerceIn(valueRange.start, valueRange.endInclusive))
        }
      }
      editOpen = false
    }
    AlertDialog(
      onDismissRequest = { editOpen = false },
      title = { Text(dialogTitle ?: "Enter value") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = "Range: ${PrecisionSliderPolicy.rangeHint(valueRange, steps, integerMode)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          OutlinedTextField(
            value = field,
            onValueChange = { field = it },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
            keyboardOptions = KeyboardOptions(
              keyboardType = if (PrecisionSliderPolicy.isIntegerRange(valueRange, steps, integerMode)) KeyboardType.Number else KeyboardType.Decimal,
              imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { commitText() }),
          )
        }
      },
      confirmButton = {
        TextButton(onClick = commitText) { Text(stringResource(android.R.string.ok)) }
      },
      dismissButton = {
        TextButton(onClick = { editOpen = false }) { Text(stringResource(android.R.string.cancel)) }
      },
    )
    LaunchedEffect(focusRequester) { runCatching { focusRequester.requestFocus() } }
  }
}

@Composable
private fun StepperButton(
  symbol: String,
  description: String,
  enabled: Boolean,
  onStep: () -> Unit,
) {
  val latestStep by rememberUpdatedState(onStep)
  val latestEnabled by rememberUpdatedState(enabled)
  Box(
    modifier = Modifier
      .sizeIn(minWidth = 28.dp, minHeight = 30.dp)
      .focusable(enabled = enabled)
      .onKeyEvent { event ->
        if (enabled && event.type == KeyEventType.KeyUp &&
          (event.key == Key.Enter || event.key == Key.Spacebar || event.key == Key.DirectionCenter)
        ) {
          latestStep()
          true
        } else {
          false
        }
      }
      .semantics {
        contentDescription = description
        role = Role.Button
        if (enabled) {
          onClick(label = description) {
            latestStep()
            true
          }
        } else {
          disabled()
        }
      }
      .pointerInput(Unit) {
        coroutineScope {
          while (true) {
            awaitPointerEventScope {
              awaitFirstDown(requireUnconsumed = false)
            }
            if (!latestEnabled) {
              awaitPointerEventScope {
                waitForUpOrCancellation()
              }
              continue
            }
            latestStep()
            val repeatJob = launch {
              delay(360L)
              while (latestEnabled) {
                latestStep()
                delay(70L)
              }
            }
            try {
              awaitPointerEventScope {
                waitForUpOrCancellation()
              }
            } finally {
              repeatJob.cancel()
            }
          }
        }
      },
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = symbol,
      style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium),
      color = if (enabled) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f)
      else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f),
    )
  }
}

/** Floating accent pill shown above the slider thumb while actively dragging. */
@Composable
fun SliderDragTooltip(
  visible: Boolean,
  text: String,
  modifier: Modifier = Modifier,
) {
  val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
  val vibrant = CleanFrostedGlassPolicy.vibrantAccent(MaterialTheme.colorScheme.primary, dark)
  val tooltipTextColor = if (vibrant.luminance() < 0.55f) Color.White else Color(0xFF0F172A)
  AnimatedVisibility(
    visible = visible && text.isNotEmpty(),
    enter = fadeIn() + scaleIn(initialScale = 0.82f),
    exit = fadeOut() + scaleOut(targetScale = 0.82f),
    modifier = modifier,
  ) {
    Box(
      modifier = Modifier
        .clip(RoundedCornerShape(999.dp))
        .background(vibrant)
        .padding(horizontal = 9.dp, vertical = 3.dp),
      contentAlignment = Alignment.Center,
    ) {
      Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.copy(
          fontFeatureSettings = "tnum",
          fontWeight = FontWeight.Bold,
        ),
        color = tooltipTextColor,
        maxLines = 1,
      )
    }
  }
}
