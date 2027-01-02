/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import android.support.v4.media.session.PlaybackStateCompat

/**
 * Immutable snapshot of Native (Media3) video playback state published to [MediaPlaybackService]
 * so Android's notification shade media controls stay accurate both in-app and when minimized.
 */
data class NativeMediaControlState(
  val title: String = "",
  val artist: String = "",
  val uri: String? = null,
  val identifier: String? = null,
  val isPlaying: Boolean = false,
  val playWhenReady: Boolean = isPlaying,
  val isBuffering: Boolean = false,
  val isReady: Boolean = false,
  val isEnded: Boolean = false,
  val positionMs: Long = 0L,
  val durationMs: Long = 0L,
  val speed: Float = 1.0f,
  val hasNext: Boolean = false,
  val hasPrevious: Boolean = false,
  val hasVideo: Boolean = false,
  val videoWidth: Int = 0,
  val videoHeight: Int = 0,
)

/**
 * Transport callback bridge implemented by [PlayerActivity] when Native (Media3) decoding is
 * active so [MediaPlaybackService] can execute Play/Pause/Seek/Skip/Stop and audio-focus actions
 * directly on the Native player without switching back to MPV.
 */
interface NativeMediaControlController {
  fun currentState(): NativeMediaControlState
  fun play()
  fun pause()
  fun togglePlayPause()
  fun seekTo(positionMs: Long)
  fun seekBy(offsetMs: Long)
  fun skipToNext(): Boolean
  fun skipToPrevious(): Boolean
  fun skipToQueueItem(index: Int): Boolean
  fun stopAndClose()
  fun setVolumeScale(scale: Float)
  fun attachMiniPlayerSurface(surface: android.view.Surface) {}
  fun detachMiniPlayerSurface(surface: android.view.Surface) {}
  fun attachMiniPlayerTextureView(textureView: android.view.TextureView) {}
  fun detachMiniPlayerTextureView(textureView: android.view.TextureView) {}
}

/**
 * Pure policy helpers governing Native Media3 notification controls and background handoff.
 */
object NativeMediaControlPolicy {
  /**
   * [MediaPlaybackService] may start and stay alive when either MPV is initialized OR a live
   * Native Media3 controller is attached.
   */
  fun shouldAllowServiceStart(
    mpvInitialized: Boolean,
    nativeControllerAttached: Boolean,
  ): Boolean = mpvInitialized || nativeControllerAttached

  /**
   * Maps Native playback flags to the corresponding [PlaybackStateCompat] state constant.
   */
  fun resolvePlaybackStateCode(
    isPlaying: Boolean,
    isBuffering: Boolean,
    isReady: Boolean,
    isEnded: Boolean = false,
  ): Int =
    when {
      isEnded -> PlaybackStateCompat.STATE_PAUSED
      isBuffering && !isPlaying -> PlaybackStateCompat.STATE_BUFFERING
      isPlaying -> PlaybackStateCompat.STATE_PLAYING
      isReady -> PlaybackStateCompat.STATE_PAUSED
      else -> PlaybackStateCompat.STATE_BUFFERING
    }

  /**
   * Computes the full [PlaybackStateCompat] action bitmask for Native playback controls.
   */
  fun computeTransportActions(
    isPlaying: Boolean,
    durationMs: Long,
    hasPrevious: Boolean,
    hasNext: Boolean,
  ): Long {
    var actions =
      PlaybackStateCompat.ACTION_PLAY_PAUSE or
        PlaybackStateCompat.ACTION_STOP or
        if (isPlaying) PlaybackStateCompat.ACTION_PAUSE else PlaybackStateCompat.ACTION_PLAY
    if (durationMs > 0L) {
      actions = actions or PlaybackStateCompat.ACTION_SEEK_TO
    }
    if (hasPrevious) {
      actions = actions or PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
    }
    if (hasNext) {
      actions = actions or PlaybackStateCompat.ACTION_SKIP_TO_NEXT
    }
    return actions
  }
}
