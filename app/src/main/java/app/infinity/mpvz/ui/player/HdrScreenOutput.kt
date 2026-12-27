/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import androidx.annotation.StringRes
import app.infinity.mpvz.R

/**
 * Available HDR screen output modes.
 *
 * Every mode owns the mpv HDR/color-output state needed by its pipeline. gpu-next/libplacebo
 * performs the HDR output transform; the legacy hdr-toys shader modes are intentionally gone.
 *
 * - [OFF]    — SDR output with sRGB transfer and infinite contrast.
 * - [LINEAR] — mpv-native HDR output using target-colorspace-hint=yes. SDR sources keep the
 *              proper sRGB/infinite-contrast target; HDR sources let libplacebo select the HDR
 *              target (PQ/HLG) automatically.
 */
enum class HdrScreenMode(
  @StringRes val titleRes: Int,
  @StringRes val shortTitleRes: Int,
  @StringRes val descriptionRes: Int,
) {
  OFF(
    titleRes = R.string.hdr_mode_off,
    shortTitleRes = R.string.hdr_mode_off,
    descriptionRes = R.string.hdr_mode_off_description,
  ),
  LINEAR(
    titleRes = R.string.hdr_mode_linear,
    shortTitleRes = R.string.hdr_mode_linear_short,
    descriptionRes = R.string.hdr_mode_linear_description,
  ),
  ;

  companion object {
    // Only the native libplacebo path remains. Old stored BT_2020/PQ/HLG values fall back to the
    // default (LINEAR) when the enum is deserialized.
    val selectableModes = listOf(LINEAR)

    // Native HDR output is the default so HDR displays switch automatically without mpv.conf edits.
    val defaultEnabledMode = LINEAR
  }
}

/**
 * All mpv options owned by the HDR mode controller.
 *
 * Keep this list synchronized with every mode builder below.
 */
private val HDR_OWNED_PROPERTIES =
  listOf(
    "target-colorspace-hint",
    "target-colorspace-hint-mode",
    "target-prim",
    "target-trc",
    "target-contrast",
    "target-peak",
    "inverse-tone-mapping",
    "hdr-compute-peak",
    "hdr-reference-white",
    "sub-hdr-peak",
    "tone-mapping-visualize",
    "glsl-shader-opts",
  )

/** True when mpv reported an HDR transfer function for the current source. */
internal fun isHdrTransferGamma(gamma: String?): Boolean =
  gamma?.trim()?.lowercase() in setOf("pq", "hlg", "st2084", "smpte2084")

internal fun hdrScreenOutputSettings(
  mode: HdrScreenMode,
  pipelineReady: Boolean,
  boostSdrToHdr: Boolean = false,
  hdrSource: Boolean = false,
): List<Pair<String, String>> {
  val activeMode = if (pipelineReady) mode else HdrScreenMode.OFF
  val settings =
    when (activeMode) {
      HdrScreenMode.OFF -> offSettings()
      HdrScreenMode.LINEAR -> linearHdrSettings(boostSdrToHdr, hdrSource)
    }

  // Defensive invariant for future modes: never allow a partial color-state profile to ship.
  check(settings.map { it.first }.toSet() == HDR_OWNED_PROPERTIES.toSet()) {
    "Incomplete HDR output settings for $activeMode"
  }
  return settings
}

private fun commonSettings(
  targetColorspaceHint: String,
  targetColorspaceHintMode: String,
  targetPrim: String,
  targetTrc: String,
  targetContrast: String,
  targetPeak: String,
  inverseToneMapping: String,
  hdrComputePeak: String,
  shaderOptions: String,
): List<Pair<String, String>> =
  listOf(
    "target-colorspace-hint" to targetColorspaceHint,
    "target-colorspace-hint-mode" to targetColorspaceHintMode,
    "target-prim" to targetPrim,
    "target-trc" to targetTrc,
    "target-contrast" to targetContrast,
    "target-peak" to targetPeak,
    "inverse-tone-mapping" to inverseToneMapping,
    "hdr-compute-peak" to hdrComputePeak,
    "hdr-reference-white" to "203",
    // Pin the subtitle diffuse white to 1000 nits. The shipped libmpv 0.41 default is `sdr`
    // (203 nits), which tone-maps white subtitle text down to gray on HDR output.
    "sub-hdr-peak" to "1000",
    "tone-mapping-visualize" to "no",
    "glsl-shader-opts" to shaderOptions,
  )

private fun offSettings(): List<Pair<String, String>> =
  commonSettings(
    // SDR-only output: proper sRGB transfer with infinite contrast instead of the washed-out
    // default target. HDR mode below keeps auto so PQ/HLG output is not forced to SDR.
    targetColorspaceHint = "auto",
    targetColorspaceHintMode = "target",
    targetPrim = "auto",
    targetTrc = "srgb",
    targetContrast = "inf",
    targetPeak = "auto",
    inverseToneMapping = "no",
    hdrComputePeak = "auto",
    shaderOptions = "",
  )

private fun linearHdrSettings(
  boostSdrToHdr: Boolean,
  hdrSource: Boolean,
): List<Pair<String, String>> =
  if (hdrSource) {
    commonSettings(
      // libplacebo selects the HDR output colorspace (PQ/HLG) from the source and display.
      targetColorspaceHint = "yes",
      targetColorspaceHintMode = "target",
      targetPrim = "auto",
      targetTrc = "auto",
      targetContrast = "auto",
      targetPeak = "auto",
      inverseToneMapping = "no",
      hdrComputePeak = "yes",
      shaderOptions = "",
    )
  } else {
    commonSettings(
      targetColorspaceHint = "yes",
      targetColorspaceHintMode = "target",
      targetPrim = "auto",
      // Scoped SDR defaults: never force sRGB for HDR sources above. Optional SDR-to-HDR boost
      // keeps auto and asks libplacebo to inverse-tone-map into the HDR target.
      targetTrc = if (boostSdrToHdr) "auto" else "srgb",
      targetContrast = if (boostSdrToHdr) "auto" else "inf",
      targetPeak = "auto",
      inverseToneMapping = if (boostSdrToHdr) "yes" else "no",
      hdrComputePeak = if (boostSdrToHdr) "yes" else "auto",
      shaderOptions = "",
    )
  }

/** Apply HDR settings as mpv init-time options (before playback starts). */
fun applyHdrScreenOutputOptions(
  mode: HdrScreenMode,
  pipelineReady: Boolean,
  boostSdrToHdr: Boolean = false,
  hdrSource: Boolean = false,
) {
  hdrScreenOutputSettings(mode, pipelineReady, boostSdrToHdr, hdrSource).forEach { (property, value) ->
    PlaybackSession.setOptionString(property, value)
  }
}

/**
 * Apply HDR settings during active playback.
 *
 * The settings list is complete for every mode, so OFF/Linear transitions are idempotent and
 * independent of their previous state. gpu-next marks these options UPDATE_VIDEO, therefore
 * property writes trigger the renderer to rebuild its video output state.
 */
fun applyHdrScreenOutputProperties(
  mode: HdrScreenMode,
  pipelineReady: Boolean,
  boostSdrToHdr: Boolean = false,
  hdrSource: Boolean = false,
) {
  hdrScreenOutputSettings(mode, pipelineReady, boostSdrToHdr, hdrSource).forEach { (property, value) ->
    PlaybackSession.setPropertyString(property, value)
  }
}
