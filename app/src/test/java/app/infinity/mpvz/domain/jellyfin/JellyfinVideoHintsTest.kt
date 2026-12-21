/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.domain.jellyfin

import app.infinity.mpvz.ui.player.PlaybackEngineMode
import app.infinity.mpvz.ui.player.PlaybackItem
import app.infinity.mpvz.ui.player.resolvePlaybackEngineMode
import app.infinity.mpvz.ui.player.requiresWebPageResolutionBeforeNative
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JellyfinVideoHintsTest {
  private fun jellyfinPlaybackItem(item: JellyfinItem) =
    PlaybackItem(
      stableId = "jellyfin-${item.id}",
      originalUri = "https://jellyfin.example/Videos/${item.id}/stream?static=true",
      title = item.name,
      videoWidth = item.videoWidthHint,
      videoHeight = item.videoHeightHint,
      hdrMetadata = item.isHdrHint,
    )

  @Test
  fun uhdHdrMovieCarriesUhdDimensionsAndHdrFlag() {
    val movie =
      JellyfinItem(
        id = "movie-1",
        name = "HDR Movie",
        type = "Movie",
        videoResolution = "2160p",
        videoHdrType = "HDR10",
      )

    assertEquals(3840, movie.videoWidthHint)
    assertEquals(2160, movie.videoHeightHint)
    assertEquals(true, movie.isHdrHint)
  }

  @Test
  fun fourKResolutionAliasAndDolbyVisionAreRecognized() {
    val movie =
      JellyfinItem(
        id = "movie-2",
        name = "DV Movie",
        type = "Episode",
        videoResolution = "4K",
        videoHdrType = "Dolby Vision",
      )

    assertEquals(2160, movie.videoHeightHint)
    assertEquals(true, movie.isHdrHint)
  }

  @Test
  fun sdrMovieIsNotHdr() {
    val movie =
      JellyfinItem(
        id = "movie-3",
        name = "SDR Movie",
        type = "Movie",
        videoResolution = "1080p",
        videoHdrType = "SDR",
      )

    assertEquals(1920, movie.videoWidthHint)
    assertEquals(1080, movie.videoHeightHint)
    assertEquals(false, movie.isHdrHint)
  }

  @Test
  fun audioAndUnknownMetadataDoNotInventVideoHints() {
    val audio = JellyfinItem(id = "track-1", name = "Track", type = "Audio", videoResolution = "1080p")
    val unknown = JellyfinItem(id = "movie-4", name = "Movie", type = "Movie")

    assertNull(audio.videoWidthHint)
    assertNull(audio.videoHeightHint)
    assertNull(audio.isHdrHint)
    assertNull(unknown.videoWidthHint)
    assertNull(unknown.isHdrHint)
  }

  @Test
  fun jellyfinStreamAllowsNativeWhenSelectedAndForHdrOnAuto() {
    val hdrMovie =
      JellyfinItem(
        id = "movie-5",
        name = "Wildwood (2026)",
        type = "Movie",
        videoResolution = "2160p",
        videoHdrType = "HDR10",
      )
    val sdrMovie =
      JellyfinItem(
        id = "movie-6",
        name = "Wildwood (2026)",
        type = "Movie",
        videoResolution = "1080p",
        videoHdrType = "SDR",
      )

    val hdrItem = jellyfinPlaybackItem(hdrMovie)
    val sdrItem = jellyfinPlaybackItem(sdrMovie)

    assertTrue(hdrItem.requiresWebPageResolutionBeforeNative())
    assertFalse(hdrItem.requiresWebPageResolutionBeforeNative(videoHint = true))
    assertEquals(PlaybackEngineMode.NATIVE, resolvePlaybackEngineMode(PlaybackEngineMode.NATIVE, hdrItem, videoHint = true))
    assertEquals(PlaybackEngineMode.NATIVE, resolvePlaybackEngineMode(PlaybackEngineMode.AUTO, hdrItem, videoHint = true))

    assertFalse(sdrItem.requiresWebPageResolutionBeforeNative(videoHint = true))
    assertEquals(PlaybackEngineMode.NATIVE, resolvePlaybackEngineMode(PlaybackEngineMode.NATIVE, sdrItem, videoHint = true))
    assertEquals(PlaybackEngineMode.MPV, resolvePlaybackEngineMode(PlaybackEngineMode.AUTO, sdrItem, videoHint = true))
  }
}
