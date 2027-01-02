/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import app.infinity.mpvz.preferences.BUNDLED_DEFAULT_SUBTITLE_FONT_FAMILY
import app.infinity.mpvz.preferences.MpvConfigOverridePolicy
import app.infinity.mpvz.preferences.SubtitlesPreferences
import app.infinity.mpvz.preferences.preference.Preference
import app.infinity.mpvz.ui.player.controls.components.panels.SubtitlesBorderStyle
import app.infinity.mpvz.utils.media.FontFamilyName
import org.koin.core.context.GlobalContext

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
/**
 * Last runtime geometry the hitbox saw.
 *
 * A lock-busy read returns null, and the stored preference is the uncompensated value (`sub-scale`
 * 1 while a 2× zoom writes 0.5), so falling back to preferences moved the touch bounds of a
 * stationary subtitle. The last real value is used instead.
 */
private var lastRuntimeSubScale = Float.NaN
private var lastRuntimeSecondarySubScale = Float.NaN
private var lastRuntimeFontSize = Int.MIN_VALUE
private var lastRuntimeMarginX = Float.NaN

private fun runtimeSubScale(lane: SubtitleLane): Float {
  val isSecondary = lane == SubtitleLane.Secondary
  if (isSecondary) {
    PlaybackSession.getPropertyFloatNow("secondary-sub-scale")?.let { lastRuntimeSecondarySubScale = it }
    if (!lastRuntimeSecondarySubScale.isNaN()) return lastRuntimeSecondarySubScale
  }
  PlaybackSession.getPropertyFloatNow("sub-scale")?.let { lastRuntimeSubScale = it }
  if (!lastRuntimeSubScale.isNaN()) return lastRuntimeSubScale
  return if (isSecondary) {
    subtitlesPreferences.secondarySubScale.get().takeIf { it > 0f } ?: subtitlesPreferences.subScale.get()
  } else {
    subtitlesPreferences.subScale.get()
  }
}

private fun runtimeFontSize(): Float {
  PlaybackSession.getPropertyIntNow("sub-font-size")?.let { lastRuntimeFontSize = it }
  val size = if (lastRuntimeFontSize != Int.MIN_VALUE) lastRuntimeFontSize else subtitlesPreferences.fontSize.get()
  return size.toFloat()
}

private fun runtimeMarginX(): Float {
  PlaybackSession.getPropertyFloatNow("options/sub-margin-x")?.let { lastRuntimeMarginX = it }
  return if (lastRuntimeMarginX.isNaN()) 25f else lastRuntimeMarginX
}

private fun estimateSubtitleHeightPx(
  screenWidth: Float,
  screenHeight: Float,
  fontSize: Float,
  scaleMultiplier: Float,
  subText: String,
  subMarginX: Float,
): Float {
  // Estimate per-line height in screen pixels.
  // sub-font-size is in "arbitrary" units scaled relative to screen height (720 reference).
  val lineHeightPx = (fontSize / 720f) * screenHeight * scaleMultiplier * 1.3f

  // Estimate how many lines the subtitle actually occupies
  val estimatedLines =
    if (subText.isNotEmpty()) {
      // Count explicit newlines first
      val explicitLines = subText.split("\n")

      // Estimate wrapping per explicit line based on available width
      // Subtitles typically use ~80% of screen width (sub-margin-x on each side)
      // mpv has no per-lane margin property: `sub-margin-x` models both lanes, and it is only an
      // option, so read it as one. Probing a secondary margin property failed on every call.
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

  return lineHeightPx * estimatedLines
}

internal fun getSubtitleHitboxBounds(
  screenWidth: Float,
  screenHeight: Float,
  lane: SubtitleLane = SubtitleLane.Primary,
): Pair<Float, Float> {
  val isSecondary = lane == SubtitleLane.Secondary
  // The shipped libmpv (f5bcfb195) scales each lane separately; fall back to the shared scale if a
  // runtime lacks the secondary property. Touch path, so never wait on the core lock.
  val subScale = runtimeSubScale(lane)
  val fontSize = runtimeFontSize()
  val scaleMultiplier = subScale.coerceIn(0.4f, 3.0f)
  val subTextProperty = if (isSecondary) "secondary-sub-text" else "sub-text"
  val subText = PlaybackSession.getPropertyStringNow(subTextProperty) ?: ""
  val estimatedSubtitleHeight =
    estimateSubtitleHeightPx(screenWidth, screenHeight, fontSize, scaleMultiplier, subText, runtimeMarginX())

  // Subtitle text grows upward from the sub-pos anchor point (bottom-anchored primary
  // subs). Secondary subs are top-anchored in mpv, so their text grows downward; give
  // the secondary lane a symmetric hitbox so touches above and below the anchor both hit.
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
  val scale = runtimeSubScale(lane)
  val fontSize = runtimeFontSize()
  val textProperty = if (isSecondary) "secondary-sub-text" else "sub-text"
  val text = PlaybackSession.getPropertyStringNow(textProperty).orEmpty()
  val marginX = runtimeMarginX()
  return estimateSubtitleHorizontalHitboxBounds(text, fontSize, scale, screenWidth, screenHeight, marginX)
}

internal data class SubtitleOutlineBounds(
  val left: Float,
  val top: Float,
  val right: Float,
  val bottom: Float,
)

/**
 * Bounds of the visible subtitle text for the reposition outline.
 *
 * Primary text grows upward from its anchor; the secondary lane is top-anchored and grows downward.
 * The box is clamped to the screen so the outline stays visible near the edges. Native playback
 * passes its active cue text so the outline is not sized from MPV state.
 */
internal fun getSubtitleOutlineBounds(
  screenWidth: Float,
  screenHeight: Float,
  lane: SubtitleLane,
  anchorY: Float,
  nativeCueText: String? = null,
): SubtitleOutlineBounds {
  val useNativeMetrics = nativeCueText != null
  val isSecondary = lane == SubtitleLane.Secondary
  val scaleMultiplier =
    (if (useNativeMetrics) nativeSubtitleScale(lane) else runtimeSubScale(lane)).coerceIn(0.4f, 3.0f)
  val fontSize = if (useNativeMetrics) subtitlesPreferences.fontSize.get().toFloat() else runtimeFontSize()
  val text =
    if (useNativeMetrics) {
      nativeCueText.orEmpty()
    } else {
      PlaybackSession.getPropertyStringNow(if (isSecondary) "secondary-sub-text" else "sub-text").orEmpty()
    }
  val marginX = if (useNativeMetrics) 25f else runtimeMarginX()
  val textHeight = estimateSubtitleHeightPx(screenWidth, screenHeight, fontSize, scaleMultiplier, text, marginX)
  val verticalPadding = 10f * scaleMultiplier
  val (left, right) =
    if (useNativeMetrics) {
      estimateSubtitleHorizontalHitboxBounds(text, fontSize, scaleMultiplier, screenWidth, screenHeight, marginX)
    } else {
      getSubtitleHorizontalHitboxBounds(screenWidth, screenHeight, lane)
    }
  val top: Float
  val bottom: Float
  if (isSecondary) {
    top = anchorY - verticalPadding
    bottom = anchorY + textHeight + verticalPadding
  } else {
    top = anchorY - textHeight - verticalPadding
    bottom = anchorY + verticalPadding
  }
  return SubtitleOutlineBounds(
    left = left.coerceIn(0f, screenWidth),
    top = top.coerceIn(0f, screenHeight),
    right = right.coerceIn(0f, screenWidth),
    bottom = bottom.coerceIn(0f, screenHeight),
  )
}

private fun nativeSubtitleScale(lane: SubtitleLane): Float =
  if (lane == SubtitleLane.Secondary) {
    subtitlesPreferences.secondarySubScale.get().takeIf { it > 0f } ?: subtitlesPreferences.subScale.get()
  } else {
    subtitlesPreferences.subScale.get()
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

private const val SECONDARY_SUBTITLE_TOP_POSITION_PORTRAIT = 10
private const val SECONDARY_SUBTITLE_TOP_POSITION_LANDSCAPE = 15

/**
 * Default position of the secondary subtitle lane, in percent of the screen height.
 *
 * The secondary lane sits at the top of the screen, like other players, so it stays separate from
 * the primary lane by default. Landscape screens get a slightly larger top margin to clear the top
 * edge and system bars.
 */
fun calculateSecondarySubtitlePosition(
  screenWidth: Float? = null,
  screenHeight: Float? = null,
): Int {
  // The settings card recomputes this on every recomposition while a slider moves, so the osd
  // size is read without waiting for the core lock: a busy lock falls back to the display metrics.
  val width =
    screenWidth ?: PlaybackSession.getPropertyIntNow("osd-width")?.toFloat()
      ?: GlobalContext
        .get()
        .get<android.content.Context>()
        .resources.displayMetrics.widthPixels
        .toFloat()
  val height =
    screenHeight ?: PlaybackSession.getPropertyIntNow("osd-height")?.toFloat()
      ?: GlobalContext
        .get()
        .get<android.content.Context>()
        .resources.displayMetrics.heightPixels
        .toFloat()

  val topPosition =
    if (width > height) {
      SECONDARY_SUBTITLE_TOP_POSITION_LANDSCAPE
    } else {
      SECONDARY_SUBTITLE_TOP_POSITION_PORTRAIT
    }
  return clampSubtitlePosition(topPosition)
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

fun isSecondarySubtitleActive(): Boolean = isSecondaryLaneActive()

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
 *
 * The secondary lane does not fold in here: it carries [SECONDARY_SUBTITLE_ASS_OVERRIDE] on its own
 * property, so a secondary pick changes no value either way.
 */
fun subtitleAssOverrideValue(overrideAssSubs: Boolean): String = if (overrideAssSubs) "force" else "scale"

/**
 * The mode the secondary lane always uses.
 *
 * That lane is there to read along in another language, so it takes the user's typography instead of
 * the script's; keeping its value constant is also what stops picking a second subtitle from
 * reloading the track, which is what made a pick stall.
 */
const val SECONDARY_SUBTITLE_ASS_OVERRIDE: String = "force"

/** The mode each lane was last told to use; both null after a core reset. */
@Volatile
private var appliedPrimaryAssOverride: String? = null

@Volatile
private var appliedSecondaryAssOverride: String? = null

/** A lane that was just picked must be told the mode before it renders a cue. */
internal fun resetSecondaryLaneAssOverride() {
  appliedSecondaryAssOverride = null
}

/**
 * The scale a lane is currently using, for gesture hitboxes outside this file.
 *
 * The same "last real runtime value" rule as the hitbox: a lock-busy read returns null and the
 * stored preference is uncompensated (`sub-scale` 1 while a 2× zoom writes 0.5), so a pinch that
 * could not read the property back started from 1.0 and jumped to 1.1 instead of 0.55.
 */
internal fun subtitleScaleForGesture(secondary: Boolean): Float =
  runtimeSubScale(if (secondary) SubtitleLane.Secondary else SubtitleLane.Primary)

/**
 * Writes each lane's mode, on the override's own thread and only when it changes.
 *
 * `sub-ass-override` is a hard subtitle update: mpv re-inits the subtitle track (re-parses the
 * script, reloads its fonts), which stalls the picture. It also ran on the caller's thread, and the
 * settings cards call this from the UI thread. The primary lane follows the switch and the secondary
 * lane is always overridden, so a subtitle pick changes no value and cannot reload the track.
 */
fun applySubtitleOverrides(overrideAssSubs: Boolean) {
  // The switch decides the primary lane; the secondary lane is always overridden. A lane already on
  // its value is skipped, so picking a second subtitle writes nothing and cannot stall the picture.
  val primary = subtitleAssOverrideValue(overrideAssSubs)
  if (appliedPrimaryAssOverride != primary) {
    appliedPrimaryAssOverride = primary
    PlaybackSession.setSubtitleOverrideProperty("sub-ass-override", primary)
  }
  if (appliedSecondaryAssOverride != SECONDARY_SUBTITLE_ASS_OVERRIDE) {
    appliedSecondaryAssOverride = SECONDARY_SUBTITLE_ASS_OVERRIDE
    PlaybackSession.setSubtitleOverrideProperty(
      "secondary-sub-ass-override",
      SECONDARY_SUBTITLE_ASS_OVERRIDE,
    )
  }
}

/** mpv colour literal: `#AARRGGBB`. */
private fun mpvColorHex(argb: Int): String = "#%08X".format(argb)

private fun subBorderStyleValue(style: SubtitlesBorderStyle): String =
  when (style) {
    SubtitlesBorderStyle.OutlineAndShadow -> "outline-and-shadow"
    SubtitlesBorderStyle.OpaqueBox -> "opaque-box"
    SubtitlesBorderStyle.BackgroundBox -> "background-box"
  }

/** Every style field mpv takes from the app, with the value currently in force. */
data class SubtitleLiveStyle(
  val fontFamily: String,
  val fontSize: Int,
  val bold: Boolean,
  val italic: Boolean,
  val textColor: Int,
  val borderColor: Int,
  val borderSize: Int,
  val shadowOffset: Int,
  val shadowColor: Int,
  val backgroundColor: Int,
  val borderStyle: SubtitlesBorderStyle,
) {
  fun toMpvOptions(fontsDir: java.io.File? = null): Map<String, Any> =
    linkedMapOf(
      "sub-font" to FontFamilyName.resolve(fontsDir, fontFamily),
      "sub-font-size" to fontSize,
      "sub-bold" to if (bold) "yes" else "no",
      "sub-italic" to if (italic) "yes" else "no",
      "sub-color" to mpvColorHex(textColor),
      "sub-border-color" to mpvColorHex(borderColor),
      "sub-border-size" to borderSize,
      "sub-shadow-offset" to shadowOffset,
      "sub-shadow-color" to mpvColorHex(shadowColor),
      "sub-back-color" to mpvColorHex(backgroundColor),
      "sub-border-style" to subBorderStyleValue(borderStyle),
    ).filterKeys { !MpvConfigOverridePolicy.isOwnedByMpvConf(it) }
}

/** The effective style: a field the user never set, or cleared with Reset, is at its default. */
fun subtitleLiveStyle(preferences: SubtitlesPreferences): SubtitleLiveStyle =
  SubtitleLiveStyle(
    fontFamily = preferences.font.get().ifBlank { BUNDLED_DEFAULT_SUBTITLE_FONT_FAMILY },
    fontSize = preferences.fontSize.get(),
    bold = preferences.bold.get(),
    italic = preferences.italic.get(),
    textColor = preferences.textColor.get(),
    borderColor = preferences.borderColor.get(),
    borderSize = preferences.borderSize.get(),
    shadowOffset = preferences.shadowOffset.get(),
    shadowColor = preferences.shadowColor.get(),
    backgroundColor = preferences.backgroundColor.get(),
    borderStyle = preferences.borderStyle.get(),
  )

/**
 * Applies the typography through mpv's own `sub-*` options.
 *
 * These carry mpv's OSD change flag: mpv re-renders the subtitle layer with the new value on the
 * next frame and nothing else happens, so a change shows while the slider is still moving.
 * `sub-ass-style-overrides`, which this replaces for live edits, is a hard subtitle update — mpv
 * re-decodes every cached subtitle packet, which froze the picture for about a second.
 *
 * Every field is written, customised or not: mpv keeps the last value it was given, so skipping
 * the untouched ones left a Reset track painted in the colours that had just been cleared.
 *
 * mpv applies these to ASS tracks only under `sub-ass-override=force`, which is the user's override
 * switch; with the switch off the script keeps its own font, colours and border.
 */
fun applySubtitleLiveStyle(
  preferences: SubtitlesPreferences,
  fontsDir: java.io.File? = null,
) {
  // Snapshotted before the style is built: a slider tick that lands while this refresh runs owns the
  // field it just wrote, and the older snapshot must not put its value back on top of it. A tick
  // during the build used to drop the whole refresh (a Reset wrote nothing but the size); rebuilding
  // from the preferences picks up the tick's own value, so a superseded refresh is retried.
  var generation = subtitleStyleFieldGeneration
  var options = subtitleLiveStyle(preferences).toMpvOptions(fontsDir)
  if (generation != subtitleStyleFieldGeneration) {
    options = subtitleLiveStyle(preferences).toMpvOptions(fontsDir)
  }
  val previous = appliedSubtitleLiveStyle
  // Only the field that changed is written. Pushing all eleven on every slider step is what made
  // a drag stutter: each of these properties is a hard subtitle update in mpv, so a tick cost
  // eleven track re-renders. mpvRx writes the one property the control owns.
  // A tick that lands after the rebuild still owns the field it wrote: its direct write is already
  // in the cache, so for that field the cache's newer value is pushed and the snapshot's value
  // never lands on top of it, while the independent fields complete their writes.
  val superseded = generation != subtitleStyleFieldGeneration
  options.forEach { (option, value) ->
    val effective = if (superseded) appliedSubtitleLiveStyle[option] ?: value else value
    if (previous[option] != effective) PlaybackSession.setSubtitleStyleProperty(option, effective)
  }
  appliedSubtitleLiveStyle =
    if (superseded) options + (appliedSubtitleLiveStyle.filter { (option, value) -> options[option] != value })
    else options
}

@Volatile
private var subtitleStyleFieldGeneration = 0L

@Volatile
private var appliedSubtitleLiveStyle: Map<String, Any> = emptyMap()

@Volatile
private var appliedSubtitlePositions: Map<String, Int> = emptyMap()

/**
 * Forgets what the current core was told, so the next apply pushes every field again. A new core
 * starts from the defaults, and skipping "unchanged" values would leave it on the defaults.
 */
fun resetAppliedSubtitleLiveStyle() {
  appliedSubtitleLiveStyle = emptyMap()
  appliedSubtitlePositions = emptyMap()
  appliedPrimaryAssOverride = null
  appliedSecondaryAssOverride = null
}

/**
 * Records the hard subtitle options a fresh core was just pinned with at load.
 *
 * Each of them is a hard subtitle update in mpv: it re-inits the subtitle track, and the freeze that
 * follows leaves the cue already composited on the frozen frame underneath the one the reload draws.
 * [resetAppliedSubtitleLiveStyle] alone therefore made the first style apply of a session push all of
 * them back as properties — eleven style fields, two positions and the override mode — so the
 * previous line stayed behind the current one for the length of those reloads.
 */
fun primeAppliedSubtitleOptions(
  style: Map<String, Any>,
  primaryPosition: Int,
  secondaryPosition: Int,
  overrideValue: String,
) {
  subtitleStyleFieldGeneration++
  appliedSubtitleLiveStyle = style
  appliedSubtitlePositions = mapOf(
    "sub-pos" to primaryPosition,
    "secondary-sub-pos" to secondaryPosition,
  )
  appliedPrimaryAssOverride = overrideValue
  appliedSecondaryAssOverride = SECONDARY_SUBTITLE_ASS_OVERRIDE
}

/**
 * Writes one style field from a colour drag.
 *
 * `sub-*` options re-render the subtitle layer on every write, so a drag must write the field
 * exactly once: the old path wrote it directly and then ran a full [applySubtitleLiveStyle], which
 * did not see the direct write in its cache and pushed the same colour a second time per tick.
 *
 * With the override switch off mpv would repaint ASS scripts with a colour it is not allowed to
 * apply, so the field is dropped from the cache instead — the next apply (turning the switch on)
 * sees it as changed and pushes it then.
 */
fun applySubtitleLiveStyleField(option: String, value: Any) {
  subtitleStyleFieldGeneration++
  // mpvRx applies typography in every mode, so a drag always lands now; the only reason to skip a
  // write is an option the user's mpv.conf owns.
  if (MpvConfigOverridePolicy.isOwnedByMpvConf(option)) {
    appliedSubtitleLiveStyle = appliedSubtitleLiveStyle - option
    return
  }
  appliedSubtitleLiveStyle = appliedSubtitleLiveStyle + (option to value)
  PlaybackSession.setSubtitleStyleProperty(option, value)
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
  // Same rule as the mpv path: with the override switch off libass must render the script with its
  // own styles, so nothing is forced. Zero also makes LibassSubtitleRenderer rebuild its tracks,
  // which is what brings the script's original font and colours back when the switch is turned off.
  if (!preferences.overrideAssSubs.get()) return 0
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

fun applySubtitlePositions(
  primaryPosition: Int,
  screenWidth: Float? = null,
  screenHeight: Float? = null,
  secondaryPositionOverride: Int? = null,
) {
  PlaybackSession.runOnSubtitleStyleWorker {
    applySubtitlePositionsNow(primaryPosition, screenWidth, screenHeight, secondaryPositionOverride)
  }
}

/**
 * [applySubtitlePositions] without the worker hop, for callers that already run on the subtitle
 * style worker. The zoom transform is one of them, and queueing from inside its drain put every
 * position write one batch behind the transform that produced it.
 */
fun applySubtitlePositionsNow(
  primaryPosition: Int,
  screenWidth: Float? = null,
  screenHeight: Float? = null,
  secondaryPositionOverride: Int? = null,
) {
  val primary = clampSubtitlePosition(primaryPosition)
  writeSubtitlePosition("sub-pos", primary)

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

  val automaticPosition = calculateSecondarySubtitlePosition(width, height)
  val manualPosition = subtitlesPreferences.secondarySubPos.get()
  writeSubtitlePosition(
    "secondary-sub-pos",
    secondaryPositionOverride?.let(::clampSubtitlePosition)
      ?: resolveSecondarySubtitlePosition(automaticPosition, manualPosition),
  )
}

/**
 * `sub-pos` and `secondary-sub-pos` are hard subtitle updates too, so a write with an unchanged
 * value reloaded the track for nothing. The override switch used to write both of them on its way
 * to `sub-ass-override`: three full subtitle reloads for one tap, which is the freeze it showed.
 */
private fun writeSubtitlePosition(option: String, value: Int) {
  if (appliedSubtitlePositions[option] == value) return
  appliedSubtitlePositions = appliedSubtitlePositions + (option to value)
  PlaybackSession.setSubtitleStyleProperty(option, value)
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
