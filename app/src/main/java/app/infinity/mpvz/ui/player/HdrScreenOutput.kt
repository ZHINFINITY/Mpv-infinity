/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import androidx.annotation.StringRes
import app.infinity.mpvz.R
import app.infinity.mpvz.domain.hdr.HdrToysProfile

/**
 * Available HDR screen output modes.
 *
 * Every mode below owns the mpv HDR/color-output state needed by its pipeline. Tone and gamut
 * mapping remain under mpv/user control rather than being overwritten by mode transitions.
 *
 * - [OFF]         — restore mpv's normal automatic SDR/HDR handling.
 * - [BT_2100_PQ]  — HDR10 hdr-toys pipeline.
 * - [BT_2100_HLG] — HLG hdr-toys pipeline.
 * - [BT_2020]     — BT.2020 hdr-toys gamut pipeline.
 * - [LINEAR]      — mpv-native gpu-next HDR path, without hdr-toys shaders.
 */
enum class HdrScreenMode(
  @StringRes val titleRes: Int,
  @StringRes val shortTitleRes: Int,
  @StringRes val descriptionRes: Int,
  val hdrToysProfile: HdrToysProfile? = null,
) {
  OFF(
    titleRes = R.string.hdr_mode_off,
    shortTitleRes = R.string.hdr_mode_off,
    descriptionRes = R.string.hdr_mode_off_description,
  ),
  BT_2100_PQ(
    titleRes = R.string.hdr_mode_bt2100_pq,
    shortTitleRes = R.string.hdr_mode_pq_short,
    descriptionRes = R.string.hdr_mode_bt2100_pq_description,
    hdrToysProfile = HdrToysProfile.BT_2100_PQ,
  ),
  BT_2100_HLG(
    titleRes = R.string.hdr_mode_bt2100_hlg,
    shortTitleRes = R.string.hdr_mode_hlg_short,
    descriptionRes = R.string.hdr_mode_bt2100_hlg_description,
    hdrToysProfile = HdrToysProfile.BT_2100_HLG,
  ),
  BT_2020(
    titleRes = R.string.hdr_mode_bt2020,
    shortTitleRes = R.string.hdr_mode_bt2020,
    descriptionRes = R.string.hdr_mode_bt2020_description,
    hdrToysProfile = HdrToysProfile.BT_2020,
  ),
  LINEAR(
    titleRes = R.string.hdr_mode_linear,
    shortTitleRes = R.string.hdr_mode_linear_short,
    descriptionRes = R.string.hdr_mode_linear_description,
  ),
  ;

  companion object {
    val selectableModes = listOf(BT_2100_PQ, BT_2100_HLG, BT_2020, LINEAR)

    // Native libplacebo HDR output is the default for HDR/Dolby Vision content.
    val defaultEnabledMode = LINEAR

    // Legacy GPU fallback when the native gpu-next/Vulkan path is unavailable.
    val legacyFallbackMode = BT_2020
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
    "target-peak",
    "treat-srgb-as-power22",
    "target-contrast",
    "inverse-tone-mapping",
    "hdr-compute-peak",
    "hdr-reference-white",
    "sub-hdr-peak",
    "tone-mapping-visualize",
    "glsl-shader-opts",
  )

internal fun hdrScreenOutputSettings(
  mode: HdrScreenMode,
  pipelineReady: Boolean,
  boostSdrToHdr: Boolean = false,
  sourceIsHdr: Boolean = false,
): List<Pair<String, String>> {
  val activeMode = if (pipelineReady) mode else HdrScreenMode.OFF
  val settings =
    when (activeMode) {
      HdrScreenMode.OFF -> offSettings(sourceIsHdr)
      HdrScreenMode.LINEAR -> linearHdrSettings(boostSdrToHdr, sourceIsHdr)
      else -> hdrToysSettings(activeMode.hdrToysProfile ?: HdrToysProfile.BT_2100_PQ)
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
  treatSrgbAsPower22: String,
  inverseToneMapping: String,
  hdrComputePeak: String,
  shaderOptions: String,
): List<Pair<String, String>> =
  listOf(
    "target-colorspace-hint" to targetColorspaceHint,
    "target-colorspace-hint-mode" to targetColorspaceHintMode,
    "target-prim" to targetPrim,
    "target-trc" to targetTrc,
    "target-peak" to targetPeak,
    "treat-srgb-as-power22" to treatSrgbAsPower22,
    "target-contrast" to targetContrast,
    "inverse-tone-mapping" to inverseToneMapping,
    "hdr-compute-peak" to hdrComputePeak,
    "hdr-reference-white" to "203",
    // Pin the subtitle diffuse white to 1000 nits. The shipped libmpv 0.41 default is `sdr`
    // (203 nits), which tone-maps white subtitle text down to gray on HDR output.
    "sub-hdr-peak" to "1000",
    "tone-mapping-visualize" to "no",
    "glsl-shader-opts" to shaderOptions,
  )

private fun offSettings(sourceIsHdr: Boolean = false): List<Pair<String, String>> =
  commonSettings(
    // SDR output on Android: the compositor treats the surface as sRGB, so mpv must convert
    // the transfer curve to sRGB instead of passing the source curve through (which lifts
    // blacks and washes out SDR content). HDR sources keep mpv's automatic HDR negotiation
    // so they are not tone-mapped to SDR in OFF mode.
    targetColorspaceHint = if (sourceIsHdr) "auto" else "yes",
    targetColorspaceHintMode = if (sourceIsHdr) "source-dynamic" else "target",
    targetPrim = "auto",
    targetTrc = if (sourceIsHdr) "auto" else "srgb",
    targetContrast = "inf",
    targetPeak = "auto",
    treatSrgbAsPower22 = if (sourceIsHdr) "auto" else "no",
    inverseToneMapping = "no",
    hdrComputePeak = "auto",
    shaderOptions = "",
  )

private fun hdrToysSettings(profile: HdrToysProfile): List<Pair<String, String>> =
  commonSettings(
    // Negotiate an HDR output colorspace with the compositor so the display actually switches to
    // HDR (BT.2020/PQ). hdr-toys still owns transfer/gamut/tone processing in GLSL on top.
    targetColorspaceHint = "yes",
    targetColorspaceHintMode = "target",
    targetPrim = profile.targetPrim,
    targetTrc = profile.targetTrc,
    targetContrast = "inf",
    targetPeak = "auto",
    treatSrgbAsPower22 = "auto",
    inverseToneMapping = "no",
    hdrComputePeak = "no",
    shaderOptions = profile.shaderOptionsValue,
  )

private fun linearHdrSettings(
  boostSdrToHdr: Boolean,
  sourceIsHdr: Boolean,
): List<Pair<String, String>> =
  if (sourceIsHdr) {
    commonSettings(
      // mpv-native HDR output: let libplacebo choose the HDR target from the source and display.
      targetColorspaceHint = "yes",
      targetColorspaceHintMode = "source-dynamic",
      targetPrim = "auto",
      targetTrc = "auto",
      targetContrast = "auto",
      targetPeak = "auto",
      treatSrgbAsPower22 = "auto",
      inverseToneMapping = "no",
      hdrComputePeak = "yes",
      shaderOptions = "",
    )
  } else if (boostSdrToHdr) {
    commonSettings(
      // Optional SDR-to-HDR boost: ask libplacebo to inverse-tone-map into the HDR target.
      targetColorspaceHint = "yes",
      targetColorspaceHintMode = "target",
      targetPrim = "auto",
      targetTrc = "auto",
      targetContrast = "auto",
      targetPeak = "auto",
      treatSrgbAsPower22 = "auto",
      inverseToneMapping = "yes",
      hdrComputePeak = "yes",
      shaderOptions = "",
    )
  } else {
    commonSettings(
      // SDR source without boost: keep SDR output on Android's sRGB surface, do not switch
      // the display into HDR mode for SDR video.
      targetColorspaceHint = "yes",
      targetColorspaceHintMode = "target",
      targetPrim = "auto",
      targetTrc = "srgb",
      targetContrast = "inf",
      targetPeak = "auto",
      treatSrgbAsPower22 = "no",
      inverseToneMapping = "no",
      hdrComputePeak = "auto",
      shaderOptions = "",
    )
  }

/** Apply HDR settings as mpv init-time options (before playback starts). */
fun applyHdrScreenOutputOptions(
  mode: HdrScreenMode,
  pipelineReady: Boolean,
  boostSdrToHdr: Boolean = false,
  sourceIsHdr: Boolean = false,
) {
  hdrScreenOutputSettings(mode, pipelineReady, boostSdrToHdr, sourceIsHdr).forEach { (property, value) ->
    PlaybackSession.setOptionString(property, value)
  }
}

/**
 * Apply HDR settings during active playback.
 *
 * The settings list is complete for every mode, so OFF/Linear/PQ/HLG/BT.2020 transitions are
 * idempotent and independent of their previous state. gpu-next marks these options UPDATE_VIDEO,
 * therefore property writes trigger the renderer to rebuild its video output state.
 */
fun applyHdrScreenOutputProperties(
  mode: HdrScreenMode,
  pipelineReady: Boolean,
  boostSdrToHdr: Boolean = false,
  sourceIsHdr: Boolean = false,
) {
  hdrScreenOutputSettings(mode, pipelineReady, boostSdrToHdr, sourceIsHdr).forEach { (property, value) ->
    PlaybackSession.setPropertyString(property, value)
  }
}
