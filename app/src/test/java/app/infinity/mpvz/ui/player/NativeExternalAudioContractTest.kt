/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeExternalAudioContractTest {
  private fun source(relativePath: String): String {
    val root = generateSequence(File(requireNotNull(System.getProperty("user.dir")))) { it.parentFile }
      .first { File(it, "app/src/main/java/app/infinity/mpvz").isDirectory }
    return File(root, relativePath).readText()
  }

  @Test
  fun nativeAddAudioMergesExternalAudioAndPreservesItAcrossRebuilds() {
    val engine = source("app/src/main/java/app/infinity/mpvz/ui/player/NativeMedia3Engine.kt")
    val addAudio = engine.substringAfter("fun addExternalAudio(")
      .substringBefore("private fun normalizeSourceUri(")
    assertTrue(addAudio.contains("externalAudioUris = externalAudioUris + normalizedUri"))
    assertTrue(addAudio.contains("player.setMediaSource("))
    assertTrue(addAudio.contains("buildPlaybackMediaSource(taggedUpdated, externalAudioSource)"))
    val buildSource = engine.substringAfter("private fun buildPlaybackMediaSource(")
      .substringBefore("fun toggleExternalSubtitle(")
    assertTrue(buildSource.contains("MergingMediaSource(true, false, *mergedSources)"))
    assertTrue(buildSource.contains("FilteringMediaSource("))
    assertTrue(buildSource.contains("C.TRACK_TYPE_AUDIO"))

    val addSubtitle = engine.substringAfter("fun addExternalSubtitle(")
      .substringBefore("fun addExternalAudio(")
    assertTrue(
      "Subtitle additions must keep merged external audio sources",
      addSubtitle.contains("buildPlaybackMediaSource(taggedUpdated)"),
    )
  }

  @Test
  fun nativeAudioTracksFlowShowsAddedTrackInExternalSection() {
    val engine = source("app/src/main/java/app/infinity/mpvz/ui/player/NativeMedia3Engine.kt")
    val snapshotTracks = engine.substringAfter("fun tracksOfType(")
      .substringBefore("val subtitles = tracksOfType")
    assertTrue(snapshotTracks.contains("NativeMergedTrackCodec.externalAudioIndex(format.id, externalAudioUris.size)"))
    assertTrue(snapshotTracks.contains("external = isExternal"))

    val viewModel = source("app/src/main/java/app/infinity/mpvz/ui/player/PlayerViewModel.kt")
    val nativeAudioMapping = viewModel.substringAfter("nativeAudioTracks.value = snapshot.audioTracks")
      .substringBefore("// Media3 does not expose Matroska Chapters")
    assertTrue(nativeAudioMapping.contains("external = track.external"))

    val addAudio = viewModel.substringAfter("fun addAudio(uri: Uri)")
      .substringBefore("fun addSubtitle(")
    assertTrue(addAudio.contains("hostOrNull?.nativeAddAudio(uri) == true"))
    assertTrue(addAudio.contains("PlaybackSession.command(\"audio-add\""))
  }

  @Test
  fun playerHostAndActivityRouteNativeAudioAddition() {
    val host = source("app/src/main/java/app/infinity/mpvz/ui/player/PlayerHost.kt")
    assertTrue(host.contains("fun nativeAddAudio(uri: android.net.Uri): Boolean = false"))
    val activity = source("app/src/main/java/app/infinity/mpvz/ui/player/PlayerActivity.kt")
    assertTrue(activity.contains("override fun nativeAddAudio(uri: Uri): Boolean ="))
    assertTrue(activity.contains("nativeEngineOrNull()?.addExternalAudio(uri) == true"))
  }
}
