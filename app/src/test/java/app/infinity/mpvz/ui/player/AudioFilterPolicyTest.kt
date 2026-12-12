/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import app.infinity.mpvz.ui.player.controls.components.sheets.EqualizerMode
import app.infinity.mpvz.ui.player.controls.components.sheets.EqualizerPreset
import app.infinity.mpvz.ui.player.controls.components.sheets.EqualizerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AudioFilterPolicyTest {
  @Test
  fun hardwareAudioFxNeverStacksOnTopOfMpv() {
    assertFalse(AudioFilterPolicy.shouldUseHardwareAudioFx(nativeEngineActive = false, equalizerEnabled = true))
    assertFalse(AudioFilterPolicy.shouldUseHardwareAudioFx(nativeEngineActive = false, equalizerEnabled = false))
    assertFalse(AudioFilterPolicy.shouldUseHardwareAudioFx(nativeEngineActive = true, equalizerEnabled = false))
    assertTrue(AudioFilterPolicy.shouldUseHardwareAudioFx(nativeEngineActive = true, equalizerEnabled = true))
  }

  @Test
  fun hardwareBandGainsShiftSubtractivelyToAvoidDigitalClipping() {
    assertEquals(
      listOf(0, -2, -4, -6, -8, -8, -8),
      AudioFilterPolicy.normalizeHardwareBandGains(EqualizerPreset.BASS_BOOST.gains),
    )
    assertEquals(
      listOf(-8, -6, -4, 0, 0, 0, 0),
      AudioFilterPolicy.normalizeHardwareBandGains(EqualizerPreset.BASS_CUT.gains),
    )
    assertEquals(
      listOf(0, 0, 0, 0, 0, 0, 0),
      AudioFilterPolicy.normalizeHardwareBandGains(EqualizerPreset.FLAT.gains),
    )
  }

  @Test
  fun hardwareBandGainsKeepTheirCurveWhenTheDeviceRangeHasRoom() {
    // A wide-range Equalizer (down to -15 dB) can hold the requested curve as-is; cutting by the
    // full +10 dB peak would clamp the low bands and flatten the difference between them.
    assertEquals(
      listOf(10, 5, -15),
      AudioFilterPolicy.normalizeHardwareBandGains(listOf(10, 5, -15), minBandLevelDb = -15),
    )
    // Only as much shift as the device's lowest band allows: 20 -> 15 dB, 0 -> -5 dB, -10 -> -15 dB.
    assertEquals(
      listOf(15, -5, -15),
      AudioFilterPolicy.normalizeHardwareBandGains(listOf(20, 0, -10), minBandLevelDb = -15),
    )
    // Without a device range the previous subtractive normalization is unchanged.
    assertEquals(
      listOf(0, -5, -20),
      AudioFilterPolicy.normalizeHardwareBandGains(listOf(20, 15, 0)),
    )
  }

  @Test
  fun mpvFilterChainRemainsEmptyWhenAllProcessingIsOff() {
    val af =
      AudioFilterPolicy.buildMpvAudioFilterChain(
        customAf = "",
        drcEnabled = false,
        volumeNormalization = false,
        reverseStereo = false,
        equalizerState = EqualizerState(isEnabled = false),
      )
    assertEquals("", af)
  }

  @Test
  fun mpvFilterChainAppendsTransparentSoftLimiterForEqBoostAndDrc() {
    val eqAf =
      AudioFilterPolicy.buildMpvAudioFilterChain(
        customAf = "",
        drcEnabled = false,
        volumeNormalization = false,
        reverseStereo = false,
        equalizerState =
          EqualizerState(
            isEnabled = true,
            mode = EqualizerMode.MANUAL,
            bandGains = EqualizerPreset.BASS_BOOST.gains.map { it.toFloat() },
            volumeBoostDb = 4,
          ),
      )
    assertTrue(eqAf.contains("volume=volume="))
    assertTrue(eqAf.contains("bass=f=31:"))
    assertTrue(eqAf.contains(AudioFilterPolicy.SOFT_LIMITER_FILTER))

    val boostOnlyAf =
      AudioFilterPolicy.buildMpvAudioFilterChain(
        customAf = "",
        drcEnabled = false,
        volumeNormalization = false,
        reverseStereo = false,
        equalizerState = EqualizerState(isEnabled = true, volumeBoostDb = 6),
      )
    assertEquals(
      "volume=volume=6dB,lavfi=[${AudioFilterPolicy.SOFT_LIMITER_FILTER}]",
      boostOnlyAf,
    )

    val drcOnlyAf =
      AudioFilterPolicy.buildMpvAudioFilterChain(
        customAf = "",
        drcEnabled = true,
        volumeNormalization = false,
        reverseStereo = false,
        equalizerState = EqualizerState(isEnabled = false),
      )
    assertTrue(drcOnlyAf.contains("acompressor="))
    assertTrue(drcOnlyAf.contains(AudioFilterPolicy.SOFT_LIMITER_FILTER))
  }

  @Test
  fun mpvDownmixAndAudioFxContractsAreWired() {
    val mpvView = read("app/src/main/java/app/infinity/mpvz/ui/player/MPVView.kt")
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerViewModel.kt")
    val eqManager = read("app/src/main/java/app/infinity/mpvz/utils/media/AudioEqualizerManager.kt")

    assertTrue(mpvView.contains("""PlaybackSession.setOptionString("audio-normalize-downmix", "yes")"""))
    assertFalse(mpvView.contains("""PlaybackSession.setOptionString("audio-normalize-downmix", "no")"""))
    assertTrue(viewModel.contains("AudioFilterPolicy.shouldUseHardwareAudioFx("))
    assertTrue(viewModel.contains("AudioFilterPolicy.buildMpvAudioFilterChain("))
    assertTrue(viewModel.contains("syncHardwareAudioFx(nativeActive = active)"))
    assertTrue(eqManager.contains("if (!enabled)"))
    assertTrue(eqManager.contains("AudioFilterPolicy.normalizeHardwareBandGains(bandGains, minBandLevelDb)"))
  }

  private fun read(relativePath: String): String {
    var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
    repeat(4) {
      val candidate = File(dir, relativePath)
      if (candidate.isFile) return candidate.readText()
      dir = dir.parentFile ?: return@repeat
    }
    error("Unable to locate $relativePath")
  }
}
