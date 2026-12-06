/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import app.infinity.mpvz.preferences.MpvConfigOverridePolicy
import app.infinity.mpvz.preferences.SubtitlesPreferences
import app.infinity.mpvz.preferences.preference.Preference
import app.infinity.mpvz.ui.player.controls.components.panels.SubtitlesBorderStyle
import app.infinity.mpvz.utils.media.FontFamilyName
import org.koin.core.context.GlobalContext
import kotlin.math.roundToInt

private const val MIN_SUBTITLE_POSITION = 0
private const val MAX_SUBTITLE_POSITION = 150
private const val SECONDARY_SUBTITLE_POSITION_OFFSET = 10

internal enum class SubtitleLane {
  Primary,
  Secondary,
}

private val subtitlesPreferences by lazy {
  GlobalContext.get().get<SubtitlesPreferences>()
}

private val HTML_TAG_REGEX = Regex("<[^>]*>")
private val ASS_TAG_REGEX = Regex("[{][^}]*[}]")

fun clampSubtitlePosition(position: Int): Int = position.coerceIn(MIN_SUBTITLE_POSITION, MAX_SUBTITLE_POSITION)

/**
 * Estimates subtitle hitbox bounds (lowerBound, upperBound) relative to subtitleScreenY.
 * Accounts for sub-text content, font size, sub-scale, and screen width to handle
 * multi-line wrapping in both portrait and landscape.
 */
internal fun getSubtitleHitboxBounds(
  screenWidth: Float,
  screenHeight: Float,
  lane: SubtitleLane = SubtitleLane.Primary,
): Pair<Float, Float> {
  val isSecondary = lane == SubtitleLane.Secondary
  val subScaleProperty = if (isSecondary) "secondary-sub-scale" else "sub-scale"
  val subScale = PlaybackSession.getPropertyFloat(subScaleProperty)
    ?: if (isSecondary) {
      subtitlesPreferences.secondarySubScale.get().takeIf { it > 0f } ?: subtitlesPreferences.subScale.get()
    } else {
      subtitlesPreferences.subScale.get()
    }
  val fontSize = (PlaybackSession.getPropertyInt("sub-font-size") ?: subtitlesPreferences.fontSize.get()).toFloat()
  val scaleMultiplier = subScale.coerceIn(0.4f, 3.0f)

  // Estimate per-line height in screen pixels.
  // sub-font-size is in "arbitrary" units scaled relative to screen height (720 reference).
  val lineHeightPx = (fontSize / 720f) * screenHeight * scaleMultiplier * 1.3f

  // Estimate how many lines the subtitle actually occupies
  val subTextProperty = if (isSecondary) "secondary-sub-text" else "sub-text"
  val subText = PlaybackSession.getPropertyString(subTextProperty) ?: ""
  val estimatedLines =
    if (subText.isNotEmpty()) {
      // Count explicit newlines first
      val explicitLines = subText.split("\n")

      // Estimate wrapping per explicit line based on available width
      // Subtitles typically use ~80% of screen width (sub-margin-x on each side)
      val marginProperty = if (isSecondary) "secondary-sub-margin-x" else "sub-margin-x"
      val subMarginX =
        (PlaybackSession.getPropertyInt(marginProperty) ?: PlaybackSession.getPropertyInt("sub-margin-x") ?: 25).toFloat()
      val availableWidth = screenWidth * (1f - 2f * subMarginX / screenWidth.coerceAtLeast(1f))

      // Estimate character width: roughly fontSize * scale * 0.55 (typical char width ratio)
      val charWidthPx = (fontSize / 720f) * screenHeight * scaleMultiplier * 0.55f
      val charsPerLine = if (charWidthPx > 0f) (availableWidth / charWidthPx).toInt().coerceAtLeast(1) else 40

      var totalLines = 0
      for (line in explicitLines) {
        val stripped = line.replace(HTML_TAG_REGEX, "").replace(ASS_TAG_REGEX, "")
        totalLines +=
          if (stripped.isEmpty()) 1 else ((stripped.length + charsPerLine - 1) / charsPerLine).coerceAtLeast(1)
      }
      totalLines.coerceAtLeast(1)
    } else {
      // No text available, assume a reasonable default
      2
    }

  // Subtitle text grows upward from the sub-pos anchor point (bottom-anchored primary
  // subs). Secondary subs are top-anchored in mpv, so their text grows downward; give
  // the secondary lane a symmetric hitbox so touches above and below the anchor both hit.
  val estimatedSubtitleHeight = lineHeightPx * estimatedLines
  val lowerBound: Float
  val upperBound: Float
  if (isSecondary) {
    lowerBound = -(estimatedSubtitleHeight + 80f * scaleMultiplier).coerceAtLeast(200f * scaleMultiplier)
    upperBound = -lowerBound
  } else {
    // Lower bound: small region below the anchor (padding for touch imprecision)
    lowerBound = -50f * scaleMultiplier
    // Upper bound: covers the full estimated subtitle height + padding
    upperBound = (estimatedSubtitleHeight + 80f * scaleMultiplier).coerceAtLeast(200f * scaleMultiplier)
  }

  return Pair(lowerBound, upperBound)
}

internal fun estimateSubtitleHorizontalHitboxBounds(
  text: String,
  fontSize: Float,
  subScale: Float,
  screenWidth: Float,
  screenHeight: Float,
  marginX: Float,
): Pair<Float, Float> {
  if (screenWidth <= 0f || screenHeight <= 0f) return 0f to screenWidth.coerceAtLeast(0f)
  val scale = subScale.coerceIn(0.4f, 3.0f)
  val availableWidth = (screenWidth - 2f * marginX.coerceAtLeast(0f)).coerceIn(screenWidth * 0.25f, screenWidth)
  val characterWidth = (fontSize / 720f) * screenHeight * scale * 0.55f
  val charsPerLine = if (characterWidth > 0f) (availableWidth / characterWidth).toInt().coerceAtLeast(1) else 40
  val strippedLines = text.split("\n").map { it.replace(HTML_TAG_REGEX, "").replace(ASS_TAG_REGEX, "") }
  val longestVisibleLine = strippedLines.maxOfOrNull { it.length } ?: 0
  val visibleCharacters = minOf(longestVisibleLine, charsPerLine)
  val minimumWidth = screenWidth * 0.2f
  val estimatedTextWidth = if (text.isBlank()) screenWidth * 0.6f else visibleCharacters * characterWidth
  val hitboxWidth = (estimatedTextWidth + 48f * scale).coerceIn(minimumWidth, availableWidth)
  val left = (screenWidth - hitboxWidth) / 2f
  return left to (left + hitboxWidth)
}

internal fun getSubtitleHorizontalHitboxBounds(
  screenWidth: Float,
  screenHeight: Float,
  lane: SubtitleLane,
): Pair<Float, Float> {
  val isSecondary = lane == SubtitleLane.Secondary
  val scaleProperty = if (isSecondary) "secondary-sub-scale" else "sub-scale"
  val scale =
    PlaybackSession.getPropertyFloat(scaleProperty)
      ?: if (isSecondary) {
        subtitlesPreferences.secondarySubScale.get().takeIf { it > 0f } ?: subtitlesPreferences.subScale.get()
      } else {
        subtitlesPreferences.subScale.get()
      }
  val fontSize = (PlaybackSession.getPropertyInt("sub-font-size") ?: subtitlesPreferences.fontSize.get()).toFloat()
  val textProperty = if (isSecondary) "secondary-sub-text" else "sub-text"
  val text = PlaybackSession.getPropertyString(textProperty).orEmpty()
  val marginProperty = if (isSecondary) "secondary-sub-margin-x" else "sub-margin-x"
  val marginX =
    (PlaybackSession.getPropertyInt(marginProperty) ?: PlaybackSession.getPropertyInt("sub-margin-x") ?: 25).toFloat()
  return estimateSubtitleHorizontalHitboxBounds(text, fontSize, scale, screenWidth, screenHeight, marginX)
}

internal fun isWithinSubtitleTouchBounds(
  touchX: Float,
  touchY: Float,
  subtitleAnchorY: Float,
  horizontalBounds: Pair<Float, Float>,
  verticalBounds: Pair<Float, Float>,
): Boolean =
  touchX in horizontalBounds.first..horizontalBounds.second &&
    (subtitleAnchorY - touchY) in verticalBounds.first..verticalBounds.second

internal fun resolveSubtitleLaneForTouch(
  primaryHit: Boolean,
  secondaryHit: Boolean,
  primaryAnchorDistance: Float,
  secondaryAnchorDistance: Float,
): SubtitleLane? =
  when {
    primaryHit && secondaryHit ->
      if (secondaryAnchorDistance < primaryAnchorDistance) SubtitleLane.Secondary else SubtitleLane.Primary
    primaryHit -> SubtitleLane.Primary
    secondaryHit -> SubtitleLane.Secondary
    else -> null
  }

fun calculateSecondarySubtitlePosition(
  primaryPosition: Int,
  screenWidth: Float? = null,
  screenHeight: Float? = null,
): Int {
  val primary = clampSubtitlePosition(primaryPosition)

  val width =
    screenWidth ?: PlaybackSession.getPropertyInt("osd-width")?.toFloat()
      ?: GlobalContext
        .get()
        .get<android.content.Context>()
        .resources.displayMetrics.widthPixels
        .toFloat()
  val height =
    screenHeight ?: PlaybackSession.getPropertyInt("osd-height")?.toFloat()
      ?: GlobalContext
        .get()
        .get<android.content.Context>()
        .resources.displayMetrics.heightPixels
        .toFloat()

  // Calculate the hitbox of the primary subtitle
  val (_, upperBound) = getSubtitleHitboxBounds(width, height)

  // Convert the hitbox height (pixels) to a percentage of the screen/OSD height
  val offsetPercent = (upperBound / height) * 100f

  // Dynamic offset, clamped to a reasonable range
  val offset = offsetPercent.roundToInt().coerceIn(8, 50)

  val abovePrimary = primary - offset

  return if (abovePrimary >= MIN_SUBTITLE_POSITION) {
    abovePrimary
  } else {
    (primary + offset).coerceIn(MIN_SUBTITLE_POSITION, MAX_SUBTITLE_POSITION)
  }
}

internal fun resolveSecondarySubtitlePosition(
  automaticPosition: Int,
  manualPosition: Int,
): Int =
  if (manualPosition >= MIN_SUBTITLE_POSITION) {
    clampSubtitlePosition(manualPosition)
  } else {
    clampSubtitlePosition(automaticPosition)
  }

fun isSecondarySubtitleActive(): Boolean = getTrackSelectionId("secondary-sid") > 0

/**
 * The single mapping from the "override ASS styling" preference to mpv's `sub-ass-override`.
 *
 * `force` replaces the script's font, size, colours and border with the user's typography; it is
 * the only mode in which mpv applies `--sub-font`, `--sub-font-size` and the colour options to ASS
 * tracks (sd_ass.c only sets those override bits when `total_override` is true).
 *
 * `scale` keeps the script's own look but still applies the user's `--sub-scale` and `--sub-pos`,
 * so the subtitle sliders take effect immediately instead of only after a pinch escalated the
 * mode from `no`.
 */
fun subtitleAssOverrideValue(overrideAssSubs: Boolean): String =
  if (overrideAssSubs) "force" else "scale"

fun applySubtitleOverrides(overrideAssSubs: Boolean) {
  val overrideValue = subtitleAssOverrideValue(overrideAssSubs)
  PlaybackSession.setPropertyString("sub-ass-override", overrideValue)
  PlaybackSession.setPropertyString("secondary-sub-ass-override", overrideValue)
}

/** mpv colour literal: `#AARRGGBB`. */
private fun mpvColorHex(argb: Int): String = "#%08X".format(argb)

private fun subBorderStyleValue(style: SubtitlesBorderStyle): String =
  when (style) {
    SubtitlesBorderStyle.OutlineAndShadow -> "outline-and-shadow"
    SubtitlesBorderStyle.OpaqueBox -> "opaque-box"
    SubtitlesBorderStyle.BackgroundBox -> "background-box"
  }

/**
 * Applies the typography through mpv's own `sub-*` options.
 *
 * These carry mpv's OSD change flag: mpv re-renders the subtitle layer with the new value on the
 * next frame and nothing else happens, so a change shows while the slider is still moving.
 * `sub-ass-style-overrides`, which this replaces for live edits, is a hard subtitle update — mpv
 * re-decodes every cached subtitle packet, which froze the picture for about a second.
 *
 * ASS tracks honour the `sub-*` options only under `sub-ass-override=force`; returns true when at
 * least one field is customised so the caller can turn that on.
 */
fun applySubtitleLiveStyle(
  preferences: SubtitlesPreferences,
  fontsDir: java.io.File? = null,
): Boolean {
  fun <T> Preference<T>.customised(): T? = if (isSet()) get() else null
  fun write(
    option: String,
    value: Any?,
  ) {
    if (value != null && !MpvConfigOverridePolicy.isOwnedByMpvConf(option)) {
      PlaybackSession.setSubtitleStyleProperty(option, value)
    }
  }

  val font = preferences.font.customised()?.takeIf { it.isNotBlank() }
  write("sub-font", font?.let { FontFamilyName.resolve(fontsDir, it) })
  write("sub-bold", preferences.bold.customised()?.let { if (it) "yes" else "no" })
  write("sub-italic", preferences.italic.customised()?.let { if (it) "yes" else "no" })
  write("sub-color", preferences.textColor.customised()?.let(::mpvColorHex))
  write("sub-border-color", preferences.borderColor.customised()?.let(::mpvColorHex))
  write("sub-border-size", preferences.borderSize.customised())
  write("sub-shadow-offset", preferences.shadowOffset.customised())
  write("sub-shadow-color", preferences.shadowColor.customised()?.let(::mpvColorHex))
  write("sub-back-color", preferences.backgroundColor.customised()?.let(::mpvColorHex))
  write("sub-border-style", preferences.borderStyle.customised()?.let(::subBorderStyleValue))

  return font != null ||
    preferences.fontSize.isSet() ||
    preferences.bold.isSet() ||
    preferences.italic.isSet() ||
    preferences.textColor.isSet() ||
    preferences.borderColor.isSet() ||
    preferences.borderSize.isSet() ||
    preferences.shadowOffset.isSet() ||
    preferences.shadowColor.isSet() ||
    preferences.backgroundColor.isSet() ||
    preferences.borderStyle.isSet()
}

/**
 * libass style-override colour literal (`&HAABBGGRR`), with ASS's inverted alpha: an opaque ARGB
 * value becomes `00`, a fully transparent one `FF`.
 */
fun assStyleColor(argb: Int): String {
  val alpha = 255 - (argb ushr 24 and 0xFF)
  val red = argb ushr 16 and 0xFF
  val green = argb ushr 8 and 0xFF
  val blue = argb and 0xFF
  return String.format("&H%02X%02X%02X%02X", alpha, blue, green, red)
}

/**
 * Style overrides handed to libass so the user's typography lands on top of an ASS script's own
 * styles. Under `no`/`yes`/`scale` mpv only applies `--sub-ass-style-overrides`, never the plain
 * `--sub-*` options (those need `force`), so this is what makes the chosen colours, border and
 * font visible without replacing the script's layout and karaoke timing.
 */
fun assStyleOverrides(
  font: String? = null,
  bold: Boolean? = null,
  italic: Boolean? = null,
  textColor: Int? = null,
  borderColor: Int? = null,
  borderSize: Int? = null,
  borderStyle: SubtitlesBorderStyle? = null,
  shadowOffset: Int? = null,
  shadowColor: Int? = null,
  backgroundColor: Int? = null,
): String {
  // ASS BorderStyle 1 = outline + shadow, 3 = opaque box, 4 = background box.
  val assBorderStyle =
    borderStyle?.let {
      when (it) {
        SubtitlesBorderStyle.OutlineAndShadow -> 1
        SubtitlesBorderStyle.BackgroundBox -> 4
        SubtitlesBorderStyle.OpaqueBox -> 3
      }
    }
  val backColor = assBackColour(borderStyle, shadowColor, backgroundColor)
  // A field whose option is owned by mpv.conf must not be forced back on the file.
  val owned = { option: String -> MpvConfigOverridePolicy.isOwnedByMpvConf(option) }
  return buildList {
    if (font != null && font.isNotBlank() && !owned("sub-font")) add("FontName=${font.replace(',', ' ')}")
    if (bold != null && !owned("sub-bold")) add("Bold=${if (bold) 1 else 0}")
    if (italic != null && !owned("sub-italic")) add("Italic=${if (italic) 1 else 0}")
    if (textColor != null && !owned("sub-color")) add("PrimaryColour=${assStyleColor(textColor)}")
    if (borderColor != null && !owned("sub-border-color")) add("OutlineColour=${assStyleColor(borderColor)}")
    if (backColor != null &&
      !owned(if (borderStyle == SubtitlesBorderStyle.BackgroundBox) "sub-back-color" else "sub-shadow-color")
    ) {
      add("BackColour=${assStyleColor(backColor)}")
    }
    if (assBorderStyle != null && !owned("sub-border-style")) add("BorderStyle=$assBorderStyle")
    if (borderSize != null && !owned("sub-border-size")) add("Outline=$borderSize")
    if (shadowOffset != null && !owned("sub-shadow-offset")) add("Shadow=$shadowOffset")
  }.joinToString(",")
}

/**
 * Re-asserts `--sub-ass-style-overrides` from the current preferences once the forced mode is off.
 * The write is a hard subtitle reload and mpv ignores the option under `force`, so the caller must
 * only run this when `force` is false. Reset deletes preferences, so this is what puts an ASS track
 * back on its own font, colours and border instead of the string captured at load time.
 */
fun applyAssStyleOverridesForDefaults(
  preferences: SubtitlesPreferences,
  fontsDir: java.io.File? = null,
) {
  if (MpvConfigOverridePolicy.isOwnedByMpvConf("sub-ass-style-overrides")) return
  PlaybackSession.setSubtitleStyleProperty(
    "sub-ass-style-overrides",
    assStyleOverridesForPreferences(preferences, fontsDir),
  )
}

/** Style fields the libass overlay may force, bit for bit in step with `libass_jni.cpp`. */
object SubtitleStyleFields {
  const val FONT_NAME = 1 shl 0
  const val FONT_SIZE = 1 shl 1
  const val PRIMARY_COLOUR = 1 shl 2
  const val OUTLINE_COLOUR = 1 shl 3
  const val BACK_COLOUR = 1 shl 4
  const val BORDER = 1 shl 5
  const val BOLD = 1 shl 6
  const val ITALIC = 1 shl 7
}

/**
 * The typography fields the user actually changed, for the libass overlay.
 *
 * A field left at its default (or cleared with Reset) is not forced: libass applies every forced
 * field to every style of the track, so forcing defaults would replace the ASS script's own font,
 * size, colours and border with ours.
 */
/**
 * ASS has one `BackColour` for two roles: the outline+shadow colour on outline styling, the box
 * fill on box styling. Picking the wrong one paints a shadow in the box colour (and vice versa),
 * so both the override string and the field mask read the pair from here.
 */
fun assBackColour(
  borderStyle: SubtitlesBorderStyle?,
  shadowColor: Int?,
  backgroundColor: Int?,
): Int? =
  if (borderStyle == null || borderStyle == SubtitlesBorderStyle.OutlineAndShadow) shadowColor else backgroundColor

/**
 * The ASS `BackColour` the user actually chose: the shadow colour for outline styling, the box
 * colour for box styling, exactly as [assStyleOverrides] picks it. Null when that field is
 * untouched, so it is neither forced nor reported as changed.
 */
fun assBackColourOverride(preferences: SubtitlesPreferences): Int? =
  assBackColour(
    borderStyle = if (preferences.borderStyle.isSet()) preferences.borderStyle.get() else null,
    shadowColor = if (preferences.shadowColor.isSet()) preferences.shadowColor.get() else null,
    backgroundColor = if (preferences.backgroundColor.isSet()) preferences.backgroundColor.get() else null,
  )

fun subtitleStyleFieldMask(preferences: SubtitlesPreferences): Int {
  var mask = 0
  // Picking Default stores a blank family rather than deleting the key: that is still "not forced".
  if (preferences.font.isSet() && preferences.font.get().isNotBlank()) {
    mask = mask or SubtitleStyleFields.FONT_NAME
  }
  if (preferences.fontSize.isSet()) mask = mask or SubtitleStyleFields.FONT_SIZE
  if (preferences.textColor.isSet()) mask = mask or SubtitleStyleFields.PRIMARY_COLOUR
  if (preferences.borderColor.isSet()) mask = mask or SubtitleStyleFields.OUTLINE_COLOUR
  // BackColour is one field for both roles: only the colour of the active border style may set it.
  if (assBackColourOverride(preferences) != null) mask = mask or SubtitleStyleFields.BACK_COLOUR
  if (preferences.borderSize.isSet() || preferences.borderStyle.isSet()) {
    mask = mask or SubtitleStyleFields.BORDER
  }
  if (preferences.bold.isSet()) mask = mask or SubtitleStyleFields.BOLD
  if (preferences.italic.isSet()) mask = mask or SubtitleStyleFields.ITALIC
  return mask
}

/**
 * Override string from the stored preferences, shared by the file-load and live-re-apply writers.
 *
 * A preference the user never touched — or cleared with Reset, which deletes the key — is left out
 * of the string: every field sent in `--sub-ass-style-overrides` replaces the script's value for all
 * of its styles, so sending our defaults as well stripped a default/Reset ASS track of its own font,
 * colours and border and rendered it in the bundled font instead.
 */
fun assStyleOverridesForPreferences(
  preferences: SubtitlesPreferences,
  fontsDir: java.io.File? = null,
): String {
  fun <T> Preference<T>.customised(): T? = if (isSet()) get() else null
  val chosenFont = preferences.font.customised()?.takeIf { it.isNotBlank() }
  return assStyleOverrides(
    font = chosenFont?.let { FontFamilyName.resolve(fontsDir, it) },
    bold = preferences.bold.customised(),
    italic = preferences.italic.customised(),
    textColor = preferences.textColor.customised(),
    borderColor = preferences.borderColor.customised(),
    borderSize = preferences.borderSize.customised(),
    borderStyle = preferences.borderStyle.customised(),
    shadowOffset = preferences.shadowOffset.customised(),
    shadowColor = preferences.shadowColor.customised(),
    backgroundColor = preferences.backgroundColor.customised(),
  )
}

fun applySubtitlePositions(
  primaryPosition: Int,
  screenWidth: Float? = null,
  screenHeight: Float? = null,
  secondaryPositionOverride: Int? = null,
) {
  PlaybackSession.runOnSubtitleStyleWorker {
    val primary = clampSubtitlePosition(primaryPosition)
    PlaybackSession.setSubtitleStyleProperty("sub-pos", primary)

    // Retrieve OSD or display dimensions as fallbacks if null
    val width =
      screenWidth ?: PlaybackSession.getPropertyInt("osd-width")?.toFloat()
        ?: GlobalContext
          .get()
          .get<android.content.Context>()
          .resources.displayMetrics.widthPixels
          .toFloat()
    val height =
      screenHeight ?: PlaybackSession.getPropertyInt("osd-height")?.toFloat()
        ?: GlobalContext
          .get()
          .get<android.content.Context>()
          .resources.displayMetrics.heightPixels
          .toFloat()

    val automaticPosition = calculateSecondarySubtitlePosition(primary, width, height)
    val manualPosition = subtitlesPreferences.secondarySubPos.get()
    PlaybackSession.setSubtitleStyleProperty(
      "secondary-sub-pos",
      secondaryPositionOverride?.let(::clampSubtitlePosition)
        ?: resolveSecondarySubtitlePosition(automaticPosition, manualPosition),
    )
  }
}

fun applySubtitleLayout(
  primaryPosition: Int,
  overrideAssSubs: Boolean,
  screenWidth: Float? = null,
  screenHeight: Float? = null,
) {
  applySubtitleOverrides(overrideAssSubs)
  applySubtitlePositions(primaryPosition, screenWidth, screenHeight)
}
