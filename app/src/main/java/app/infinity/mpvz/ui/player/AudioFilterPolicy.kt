/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import app.infinity.mpvz.ui.player.controls.components.sheets.EqualizerFilterKind
import app.infinity.mpvz.ui.player.controls.components.sheets.EqualizerState
import app.infinity.mpvz.ui.player.controls.components.sheets.activeFilters
import app.infinity.mpvz.ui.player.controls.components.sheets.recommendedPreampDb
import java.util.Locale
import kotlin.math.abs

/**
 * Coordinates audio processing between MPV's `lavfi` pipeline and Android's
 * hardware AudioFx effects so the two never stack, and adds transparent peak
 * limiting to prevent digital clipping in dense musical passages.
 */
object AudioFilterPolicy {
  /** Transparent lookahead peak limiter (level=0 disables auto-gain boost). */
  const val SOFT_LIMITER_FILTER = "alimiter=limit=0.95:attack=5:release=50:level=0"

  /**
   * MPV owns the entire equalizer and boost chain via `lavfi`; attaching
   * Android's hardware Equalizer/LoudnessEnhancer at the same time stacks a
   * second EQ and boost on top of MPV output and clips busy audio sections.
   */
  fun shouldUseHardwareAudioFx(
    nativeEngineActive: Boolean,
    equalizerEnabled: Boolean,
  ): Boolean = nativeEngineActive && equalizerEnabled

  /**
   * Shifts hardware EQ band gains down by the highest positive boost so
   * Android's Equalizer shapes the same tonal curve subtractively without
   * pushing peaks above 0 dBFS.
   *
   * The shift is limited to the device's own band-level headroom: on an
   * Equalizer whose lowest band level still fits the requested curve, cutting
   * by the full peak would clip the low bands and flatten the difference
   * between them. Pass the device minimum ([minBandLevelDb]) to keep the
   * curve intact whenever the range allows it.
   */
  fun normalizeHardwareBandGains(
    bandGains: List<Int>,
    minBandLevelDb: Int? = null,
  ): List<Int> {
    val peakBoost = bandGains.maxOfOrNull { it }?.coerceAtLeast(0) ?: 0
    if (peakBoost == 0) return bandGains
    if (minBandLevelDb == null) return bandGains.map { it - peakBoost }
    val lowestGain = bandGains.minOrNull() ?: 0
    val headroomBelowLowest = (lowestGain - minBandLevelDb).coerceAtLeast(0)
    val shift = peakBoost.coerceAtMost(headroomBelowLowest)
    if (shift == 0) return bandGains
    return bandGains.map { it - shift }
  }

  fun buildMpvAudioFilterChain(
    customAf: String,
    drcEnabled: Boolean,
    volumeNormalization: Boolean,
    reverseStereo: Boolean,
    equalizerState: EqualizerState,
  ): String {
    val filterList = mutableListOf<String>()

    if (customAf.isNotBlank()) {
      filterList.add(customAf)
    }

    val eqFilters = if (equalizerState.isEnabled) equalizerState.activeFilters() else emptyList()
    val eqNeedsLimiter =
      equalizerState.isEnabled && (eqFilters.isNotEmpty() || equalizerState.volumeBoostDb > 0)

    if (drcEnabled) {
      val drcGraph =
        if (eqNeedsLimiter) {
          "acompressor=threshold=-20dB:ratio=4:attack=5:release=50:makeup=2"
        } else {
          "acompressor=threshold=-20dB:ratio=4:attack=5:release=50:makeup=2,$SOFT_LIMITER_FILTER"
        }
      filterList.add("lavfi=[$drcGraph]")
    }

    if (volumeNormalization) {
      filterList.add("dynaudnorm")
    }

    if (reverseStereo) {
      filterList.add("pan=[stereo|c0=c1|c1=c0]")
    }

    if (equalizerState.isEnabled) {
      val outputGain = equalizerState.recommendedPreampDb() + equalizerState.volumeBoostDb
      if (abs(outputGain) >= 0.01f) {
        filterList.add("volume=volume=${formatFilterNumber(outputGain)}dB")
      }
      if (eqNeedsLimiter) {
        val graphParts =
          buildList {
            eqFilters.forEach { filter ->
              val gain = formatFilterNumber(filter.gainDb)
              val q = formatFilterNumber(filter.q)
              add(
                when (filter.kind) {
                  EqualizerFilterKind.BELL -> "equalizer=f=${filter.frequencyHz}:t=q:w=$q:g=$gain"
                  EqualizerFilterKind.LOW_SHELF -> "bass=f=${filter.frequencyHz}:t=q:w=$q:g=$gain"
                  EqualizerFilterKind.HIGH_SHELF -> "treble=f=${filter.frequencyHz}:t=q:w=$q:g=$gain"
                },
              )
            }
            add(SOFT_LIMITER_FILTER)
          }
        filterList.add("lavfi=[${graphParts.joinToString(",")}]")
      }
    }

    return filterList.joinToString(",")
  }

  fun formatFilterNumber(value: Float): String =
    String.format(Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')
}
