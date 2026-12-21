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
  private var currentSessionId = -1

  fun initSession(sessionId: Int = 0) {
    release()
    if (sessionId <= 0) return
    currentSessionId = sessionId
    attachEqualizer(sessionId)
    attachLoudnessEnhancer(sessionId)
  }

  private fun attachEqualizer(sessionId: Int) {
    if (equalizer != null) return
    try {
      equalizer = Equalizer(0, sessionId)
      Log.d("AudioEqualizerManager", "Hardware Equalizer attached to audio session $sessionId")
    } catch (e: Exception) {
      Log.e("AudioEqualizerManager", "Failed to attach hardware Equalizer: ${e.message}")
    }
  }

  private fun attachLoudnessEnhancer(sessionId: Int) {
    if (loudnessEnhancer != null) return
    try {
      loudnessEnhancer = LoudnessEnhancer(sessionId)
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
      if (equalizer != null || loudnessEnhancer != null || currentSessionId != -1) {
        release()
      }
      return
    }

    // The Media3 audio session only exists once playback allocated its audio track. Attaching to
    // session 0 would target the global output mix, so wait for a real session and retry on the
    // next update instead of marking this session done.
    if (sessionId <= 0) return

    if (currentSessionId != sessionId) {
      release()
      currentSessionId = sessionId
    }

    // A failed AudioFx construction is transient (session busy, effect unrecoverable). Retry the
    // missing effect on every update so one success does not lock out the other permanently.
    attachEqualizer(sessionId)
    attachLoudnessEnhancer(sessionId)

    try {
      equalizer?.let { eq ->
        eq.enabled = true
        val numBands = eq.numberOfBands.toInt()
        val minBandLevelDb = (eq.bandLevelRange[0] / 100).toInt()
        // Only bands this device actually applies may influence the normalization: a boost on an
        // unsupported band would otherwise shift every supported band down for nothing.
        val appliedGains = bandGains.take(numBands)
        val normalizedGains = AudioFilterPolicy.normalizeHardwareBandGains(appliedGains, minBandLevelDb)
        normalizedGains.forEachIndexed { index, db ->
          val minMB = eq.bandLevelRange[0]
          val maxMB = eq.bandLevelRange[1]
          val targetMB = (db * 100).coerceIn(minMB.toInt(), maxMB.toInt()).toShort()
          eq.setBandLevel(index.toShort(), targetMB)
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
    currentSessionId = -1
  }
}
