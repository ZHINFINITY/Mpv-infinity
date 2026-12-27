package app.infinity.mpvz.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackModelsTest {
  @Test
  fun failedLoadPauseKeepsScreenOnButReadyUserPauseStillClearsIt() {
    assertFalse(shouldClearKeepScreenOnForPause(PlaybackPhase.ERROR, keepScreenOnWhenPaused = false))
    assertTrue(shouldClearKeepScreenOnForPause(PlaybackPhase.READY, keepScreenOnWhenPaused = false))
    assertFalse(shouldClearKeepScreenOnForPause(PlaybackPhase.READY, keepScreenOnWhenPaused = true))
  }

  @Test
  fun terminalLoadFailureClearsFlagOnlyWhenPreferenceIsDisabled() {
    assertTrue(shouldClearKeepScreenOnAfterLoadFailure(keepScreenOnWhenPaused = false))
    assertFalse(shouldClearKeepScreenOnAfterLoadFailure(keepScreenOnWhenPaused = true))
  }

  @Test
  fun zipEntryAlwaysPlaysThroughMpvEngine() {
    // Only mpv's libarchive demuxer can open `archive://` sources; Native would fail on them.
    val item =
      PlaybackItem(
        stableId = "zip-entry",
        originalUri = "archive:///storage/emulated/0/Download/Show.zip|Season 1/Episode 1.mkv",
        title = "Episode 1",
      )

    assertEquals(PlaybackEngineMode.MPV, resolvePlaybackEngineMode(PlaybackEngineMode.NATIVE, item, videoHint = true))
  }

  @Test
  fun vcdDatUsesMpvButOtherDatStreamsCanUseNative() {
    val vcdDat =
      PlaybackItem(
        stableId = "vcd-dat",
        originalUri = "file:///storage/emulated/0/VideoCD/AVSEQ01.DAT",
        mimeType = "video/mpeg",
      )
    val mp4NamedDat =
      PlaybackItem(
        stableId = "mp4-dat",
        originalUri = "content://media/external/video/7",
        title = "clip.dat",
        mimeType = "video/mp4",
      )
    val wildcardDat =
      PlaybackItem(
        stableId = "wildcard-dat",
        originalUri = "file:///storage/emulated/0/VideoCD/AVSEQ01.DAT",
        mimeType = "*/*",
      )

    assertTrue(vcdDat.requiresVcdDatEngine())
    assertEquals(PlaybackEngineMode.MPV, resolvePlaybackEngineMode(PlaybackEngineMode.NATIVE, vcdDat))
    assertFalse(mp4NamedDat.requiresVcdDatEngine())
    assertEquals(PlaybackEngineMode.NATIVE, resolvePlaybackEngineMode(PlaybackEngineMode.NATIVE, mp4NamedDat))
    assertTrue(wildcardDat.requiresVcdDatEngine())
    assertEquals(PlaybackEngineMode.MPV, resolvePlaybackEngineMode(PlaybackEngineMode.NATIVE, wildcardDat))
  }

  @Test
  fun nativePreferencePassesThroughForExtensionlessStreamVideo() {
    val item =
      PlaybackItem(
        stableId = "stream-item",
        originalUri = "opaque-stream-id",
        title = "Episode 1",
      )

    assertEquals(DeclaredPlaybackMediaKind.UNKNOWN, item.declaredMediaKind())
    assertEquals(DeclaredPlaybackMediaKind.VIDEO, item.declaredMediaKind(videoHint = true))
    assertEquals(PlaybackEngineMode.NATIVE, resolvePlaybackEngineMode(PlaybackEngineMode.NATIVE, item))
  }

  @Test
  fun knownAudioMetadataOutranksStreamVideoHint() {
    val item =
      PlaybackItem(
        stableId = "stream-audio",
        originalUri = "opaque-audio-id",
        title = "Audio item",
        mimeType = "audio/mp4",
      )

    assertEquals(DeclaredPlaybackMediaKind.AUDIO, item.declaredMediaKind(videoHint = true))
  }

  @Test
  fun trustedNetworkSourceAllowsExtensionlessVideoButNotAudio() {
    val networkVideo =
      PlaybackItem(
        stableId = "network-video",
        originalUri = "https://media.example/live?id=opaque",
        title = "Live stream",
        networkSource = NetworkPlaybackSource(connectionId = 7L, relativePath = "/Live/opaque"),
      )
    val networkAudio =
      PlaybackItem(
        stableId = "network-audio",
        originalUri = "https://media.example/audio?id=opaque",
        title = "Track",
        mimeType = "audio/mpeg",
        networkSource = NetworkPlaybackSource(connectionId = 7L, relativePath = "/Music/track.mp3"),
      )

    assertTrue(networkVideo.isTrustedNetworkVideoSource())
    assertEquals(
      PlaybackEngineMode.NATIVE,
      resolvePlaybackEngineMode(
        PlaybackEngineMode.NATIVE,
        networkVideo,
        videoHint = networkVideo.isTrustedNetworkVideoSource(),
      ),
    )
    assertFalse(networkAudio.isTrustedNetworkVideoSource())
    assertEquals(
      PlaybackEngineMode.MPV,
      resolvePlaybackEngineMode(
        PlaybackEngineMode.NATIVE,
        networkAudio,
        videoHint = networkAudio.isTrustedNetworkVideoSource(),
      ),
    )
  }

  @Test
  fun autoStillUsesMpvForSdrAndNativeForHdr() {
    val sdrItem =
      PlaybackItem(
        stableId = "stream-sdr",
        originalUri = "opaque-sdr-id",
        title = "Episode 1",
        mimeType = "video/mp4",
      )
    val hdrItem = sdrItem.copy(hdrMetadata = true)

    assertEquals(PlaybackEngineMode.MPV, resolvePlaybackEngineMode(PlaybackEngineMode.AUTO, sdrItem))
    assertEquals(PlaybackEngineMode.NATIVE, resolvePlaybackEngineMode(PlaybackEngineMode.AUTO, hdrItem))
  }

  @Test
  fun folderNamesDoNotTurnSdrMediaIntoHdr() {
    val item =
      PlaybackItem(
        stableId = "sdr-in-hdr-folder",
        originalUri = "file:///storage/Movies/HDR Projects/Episode 1.mkv",
        title = "Episode 1",
        mimeType = "video/x-matroska",
      )

    assertFalse(item.isHdrOrDolbyVision())
    assertEquals(PlaybackEngineMode.MPV, resolvePlaybackEngineMode(PlaybackEngineMode.AUTO, item))
  }

  @Test
  fun unresolvedWebPageStaysOnMpvUntilAPlayableHdrUrlIsAvailable() {
    val page =
      PlaybackItem(
        stableId = "hdr-page",
        originalUri = "https://video.example/watch?id=1",
        title = "HDR episode",
        hdrMetadata = true,
      )
    val resolved =
      page.copy(
        playableUri = "https://cdn.example/episode-hdr.mkv",
        mimeType = "video/x-matroska",
      )

    assertEquals(PlaybackEngineMode.MPV, resolvePlaybackEngineMode(PlaybackEngineMode.AUTO, page))
    assertEquals(PlaybackEngineMode.MPV, resolvePlaybackEngineMode(PlaybackEngineMode.NATIVE, page))
    assertEquals(PlaybackEngineMode.NATIVE, resolvePlaybackEngineMode(PlaybackEngineMode.AUTO, resolved))
  }

  @Test
  fun streamMimeTypeExtraClassifiesExtensionlessVideo() {
    val mimeType = resolvePlaybackMimeType(intentMimeType = null, mimeTypeExtra = "video/mp4")
    val item =
      PlaybackItem(
        stableId = "stream-item",
        originalUri = "opaque-stream-id",
        title = "Episode 1",
        mimeType = mimeType,
      )

    assertEquals(DeclaredPlaybackMediaKind.VIDEO, item.declaredMediaKind())
  }

  @Test
  fun trustedStreamVideoHintAllowsExtensionlessDirectHttpsUrlOnNative() {
    val item =
      PlaybackItem(
        stableId = "trusted-stream",
        originalUri = "https://cdn.example/live?id=opaque",
        title = "Episode 1",
      )

    assertTrue(item.requiresWebPageResolutionBeforeNative())
    assertFalse(item.requiresWebPageResolutionBeforeNative(videoHint = true))
    assertEquals(PlaybackEngineMode.MPV, resolvePlaybackEngineMode(PlaybackEngineMode.NATIVE, item))
    assertEquals(PlaybackEngineMode.NATIVE, resolvePlaybackEngineMode(PlaybackEngineMode.NATIVE, item, videoHint = true))
  }

  @Test
  fun resolvedExtensionlessVideoCanUseNativeButUnresolvedWebPageCannot() {
    val page =
      PlaybackItem(
        stableId = "external-page",
        originalUri = "https://video.example/watch?id=opaque",
        title = "Episode 1",
      )
    val resolved = page.copy(playableUri = "https://cdn.example/media?signature=opaque")

    assertEquals(PlaybackEngineMode.MPV, resolvePlaybackEngineMode(PlaybackEngineMode.NATIVE, page))
    assertEquals(PlaybackEngineMode.NATIVE, resolvePlaybackEngineMode(PlaybackEngineMode.NATIVE, resolved, videoHint = true))
  }

  @Test
  fun intentMimeTypeRemainsAuthoritativeWhenPresent() {
    assertEquals("video/webm", resolvePlaybackMimeType("video/webm", "video/mp4"))
  }

  @Test
  fun blankMimeTypesAreIgnored() {
    assertEquals("video/mp4", resolvePlaybackMimeType("  ", "video/mp4"))
    assertNull(resolvePlaybackMimeType(null, " "))
  }

  @Test
  fun optionalMkvTailProbeIsSkippedOnlyForRemoteHttpSources() {
    assertTrue(shouldSkipRemoteMkvDurationProbe("https://cdn.example/video.mkv"))
    assertTrue(shouldSkipRemoteMkvDurationProbe("http://media.example/video.mkv"))
    assertFalse(shouldSkipRemoteMkvDurationProbe("file:///storage/Movies/video.mkv"))
    assertFalse(shouldSkipRemoteMkvDurationProbe("content://media/external/video/1"))
  }

  @Test
  fun localFilesDoNotWaitForNetworkCacheButRemoteSourcesStillDo() {
    assertFalse(shouldPauseForCache(PlaybackItem("local", "file:///storage/Movies/video.mkv")))
    assertFalse(shouldPauseForCache(PlaybackItem("media-store", "content://media/external/video/1")))
    assertFalse(
      shouldPauseForCache(
        PlaybackItem("media-store-fd", "content://media/external/video/1"),
        playableUri = "fdclose://42",
      ),
    )
    assertTrue(shouldPauseForCache(PlaybackItem("remote", "https://cdn.example/video.mkv")))
    assertTrue(
      shouldPauseForCache(
        PlaybackItem(
          stableId = "network-browser",
          originalUri = "content://provider/item/1",
          networkSource = NetworkPlaybackSource(connectionId = 7L, relativePath = "/Movies/video.mkv"),
        ),
      ),
    )
  }

  @Test
  fun nativeMedia3BypassesReadCacheOnlyForLocalSources() {
    assertTrue(shouldBypassNativeReadCache("file:///storage/Movies/av1-2160p.mkv"))
    assertTrue(shouldBypassNativeReadCache("content://media/external/video/1"))
    assertFalse(shouldBypassNativeReadCache("https://cdn.example/video.mkv"))
    assertFalse(shouldBypassNativeReadCache("fd://42"))
    assertFalse(shouldBypassNativeReadCache(""))
  }

  @Test
  fun localPathAliasesCoverCurrentAndLegacyUriIdentifiers() {
    val path = "/storage/emulated/0/Movies/video with spaces.mkv"
    val aliases = PlaybackIdentity.localPathAliases(path)

    assertTrue(PlaybackIdentity.forLocalPath(path) in aliases)
    assertTrue(PlaybackIdentity.forUri(path) in aliases)
    assertTrue(PlaybackIdentity.forUri("file://$path") in aliases)
  }

  @Test
  fun nativeFlipsInvertOnlyTheirAxisAndPreserveZoom() {
    assertEquals(VideoScaleFactors(x = 2f, y = 2f), videoScaleFactors(1f, false, false))
    assertEquals(VideoScaleFactors(x = -2f, y = 2f), videoScaleFactors(1f, true, false))
    assertEquals(VideoScaleFactors(x = 2f, y = -2f), videoScaleFactors(1f, false, true))
    assertEquals(VideoScaleFactors(x = -1f, y = -1f), videoScaleFactors(0f, true, true))
  }

  @Test
fun staleLoadCannotReplaceNewerQueueItemWithSameStableId() {
    val original = PlaybackItem(stableId = "shared", originalUri = "https://media.example/item", title = "Original")
    val snapshot = PlaybackQueueState(items = listOf(original), currentIndex = 0)
    val newerItem = original.copy(title = "Newer metadata")
    val current = snapshot.copy(items = listOf(newerItem))

    val updated =
      PlaybackQueueReducer.replaceCurrentItemIfUnchanged(
        previous = current,
        expectedItem = snapshot.currentItem,
        replacement = original.copy(playableUri = "https://media.example/resolved"),
      )

    assertEquals(current, updated)
  }

  @Test
  fun loadCanUpdateCurrentQueueItemWhenItsStartingSnapshotIsUnchanged() {
    val original = PlaybackItem(stableId = "shared", originalUri = "https://media.example/item")
    val snapshot = PlaybackQueueState(items = listOf(original), currentIndex = 0)
    val resolved = original.copy(playableUri = "https://media.example/resolved")

    val updated =
      PlaybackQueueReducer.replaceCurrentItemIfUnchanged(
        previous = snapshot,
        expectedItem = snapshot.currentItem,
        replacement = resolved,
      )

    assertEquals(resolved, updated.currentItem)
  }

  @Test
  fun queueMoveDoesNotPreventUpdatingTheSameCurrentItem() {
    val original = PlaybackItem(stableId = "shared", originalUri = "https://media.example/item")
    val other = PlaybackItem(stableId = "other", originalUri = "https://media.example/other")
    val snapshot = PlaybackQueueState(items = listOf(original, other), currentIndex = 0)
    val moved = PlaybackQueueReducer.move(snapshot, from = 1, to = 0)!!
    val resolved = original.copy(playableUri = "https://media.example/resolved")

    val updated =
      PlaybackQueueReducer.replaceCurrentItemIfUnchanged(
        previous = moved,
        expectedItem = snapshot.currentItem,
        replacement = resolved,
      )

    assertEquals(1, updated.currentIndex)
    assertEquals(resolved, updated.currentItem)
  }

  @Test
  fun rapidQueueAdvancesKeepCurrentItemAndIndexAligned() {
    val items = listOf(
      PlaybackItem("a", "file:///a", title = "A"),
      PlaybackItem("b", "file:///b", title = "B"),
      PlaybackItem("c", "file:///c", title = "C"),
    )
    var state = PlaybackQueueReducer.replace(PlaybackQueueState(), items, 0, true, false)

    state = PlaybackQueueReducer.next(state)!!
    assertEquals(1, state.currentIndex)
    assertEquals("b", state.currentItem?.stableId)
    state = PlaybackQueueReducer.next(state)!!
    assertEquals(2, state.currentIndex)
    assertEquals("c", state.currentItem?.stableId)
  }

  @Test
  fun jellyfinStopPositionKeepsValidZeroAndFallsBackWhenEngineUnavailable() {
    assertEquals(95_000L, jellyfinStopPositionMs(activePositionMs = 95_000L, lastKnownPositionMs = 40_000L))
    assertEquals(0L, jellyfinStopPositionMs(activePositionMs = 0L, lastKnownPositionMs = 40_000L))
    assertEquals(40_000L, jellyfinStopPositionMs(activePositionMs = null, lastKnownPositionMs = 40_000L))
    assertEquals(0L, jellyfinStopPositionMs(activePositionMs = null, lastKnownPositionMs = -5L))
  }
}
