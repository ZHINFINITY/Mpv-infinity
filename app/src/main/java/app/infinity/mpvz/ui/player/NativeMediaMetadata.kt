/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import androidx.media3.common.C
import androidx.media3.common.Format
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Stream-format metadata published by the native (Media3) engine. mpv publishes its equivalents
 * through [PlaybackSession.propString]/[propInt], which the native engine never touches — without
 * this holder the media badges row has no source and shows nothing after an engine switch.
 */
object NativeMediaMetadata {
  data class Snapshot(
    val videoHeight: Int? = null,
    val videoWidth: Int? = null,
    val videoBitDepth: Int? = null,
    val videoDynamicRange: String? = null,
    val videoCodec: String? = null,
    val audioCodec: String? = null,
    val channelCount: Int? = null,
  )

  private val _snapshot = MutableStateFlow(Snapshot())
  val snapshot: StateFlow<Snapshot> = _snapshot

  fun publish(videoFormat: Format?, audioFormat: Format?) {
    val colorInfo = videoFormat?.colorInfo
    val dynamicRange =
      when {
        videoFormat == null -> null
        // Dolby Vision also presents as PQ, so the container must be checked before the transfer.
        videoFormat.sampleMimeType?.startsWith("video/dolby-vision") == true -> "Dolby Vision"
        colorInfo?.colorTransfer == C.COLOR_TRANSFER_HLG -> "HLG"
        colorInfo?.colorTransfer == C.COLOR_TRANSFER_ST2084 -> "HDR10"
        else -> null
      }
    _snapshot.value =
      Snapshot(
        videoHeight = videoFormat?.height?.takeIf { it != Format.NO_VALUE },
        videoWidth = videoFormat?.width?.takeIf { it != Format.NO_VALUE },
        videoBitDepth =
          colorInfo?.takeIf { it.isBitdepthValid() }?.lumaBitdepth,
        videoDynamicRange = dynamicRange,
        videoCodec = videoFormat?.codecs?.takeIf { it.isNotBlank() },
        audioCodec = audioFormat?.codecs?.takeIf { it.isNotBlank() },
        channelCount = audioFormat?.channelCount?.takeIf { it != Format.NO_VALUE },
      )
  }

  fun clear() {
    _snapshot.value = Snapshot()
  }
}
