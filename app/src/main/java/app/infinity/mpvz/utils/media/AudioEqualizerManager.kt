/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.utils.media

import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.util.Log
import app.infinity.mpvz.ui.player.AudioFilterPolicy

class AudioEqualizerManager {
  private var equalizer: Equalizer? = null
  private var loudnessEnhancer: LoudnessEnhancer? = null
  private var isInitialized = false
  private var currentSessionId = -1

  fun initSession(sessionId: Int = 0) {
    release()
    currentSessionId = sessionId
    try {
      val eq = Equalizer(0, sessionId)
      equalizer = eq
      isInitialized = true
      Log.d("AudioEqualizerManager", "Hardware Equalizer attached to audio session $sessionId")
    } catch (e: Exception) {
      Log.e("AudioEqualizerManager", "Failed to attach hardware Equalizer: ${e.message}")
    }

    try {
      val enhancer = LoudnessEnhancer(sessionId)
      loudnessEnhancer = enhancer
      isInitialized = true
      Log.d("AudioEqualizerManager", "Hardware LoudnessEnhancer attached to audio session $sessionId")
    } catch (e: Exception) {
      Log.e("AudioEqualizerManager", "Failed to attach LoudnessEnhancer: ${e.message}")
    }
  }

  fun updateState(
    enabled: Boolean,
    bandGains: List<Int>,
    volumeBoostDb: Int,
    sessionId: Int = 0,
  ) {
    if (!enabled) {
      if (isInitialized) {
        release()
      }
      return
    }

    if (!isInitialized || currentSessionId != sessionId) {
      initSession(sessionId)
    }

    val normalizedGains = AudioFilterPolicy.normalizeHardwareBandGains(bandGains)
    try {
      equalizer?.let { eq ->
        eq.enabled = true
        val numBands = eq.numberOfBands.toInt()
        normalizedGains.forEachIndexed { index, db ->
          if (index < numBands) {
            val minMB = eq.bandLevelRange[0]
            val maxMB = eq.bandLevelRange[1]
            val targetMB = (db * 100).coerceIn(minMB.toInt(), maxMB.toInt()).toShort()
            eq.setBandLevel(index.toShort(), targetMB)
          }
        }
      }
    } catch (e: Exception) {
      Log.e("AudioEqualizerManager", "Failed to set equalizer levels: ${e.message}")
    }

    try {
      loudnessEnhancer?.let { enhancer ->
        if (volumeBoostDb > 0) {
          enhancer.setTargetGain(volumeBoostDb * 100)
          enhancer.enabled = true
        } else {
          enhancer.enabled = false
        }
      }
    } catch (e: Exception) {
      Log.e("AudioEqualizerManager", "Failed to set LoudnessEnhancer gain: ${e.message}")
    }
  }

  fun release() {
    runCatching { equalizer?.enabled = false }
    runCatching { loudnessEnhancer?.enabled = false }
    runCatching { equalizer?.release() }
    runCatching { loudnessEnhancer?.release() }
    equalizer = null
    loudnessEnhancer = null
    isInitialized = false
    currentSessionId = -1
  }
}
