/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.domain.thumbnail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MusicArtworkPolicyTest {
  @Test
  fun detectsSharedMediaStoreAlbumArtUrisOnly() {
    assertTrue(MusicArtworkPolicy.isSharedMediaStoreAlbumArtUri("content://media/external/audio/albumart/42"))
    assertTrue(MusicArtworkPolicy.isSharedMediaStoreAlbumArtUri("content://media/internal/audio/albumart/7"))
    assertTrue(MusicArtworkPolicy.isSharedMediaStoreAlbumArtUri("CONTENT://MEDIA/external_primary/audio/albumart/99?foo=1"))

    assertFalse(MusicArtworkPolicy.isSharedMediaStoreAlbumArtUri(null))
    assertFalse(MusicArtworkPolicy.isSharedMediaStoreAlbumArtUri(""))
    assertFalse(MusicArtworkPolicy.isSharedMediaStoreAlbumArtUri("https://example.org/cover.jpg"))
    assertFalse(MusicArtworkPolicy.isSharedMediaStoreAlbumArtUri("file:///data/user/0/app/files/music_artwork/abc.jpg"))
    assertFalse(MusicArtworkPolicy.isSharedMediaStoreAlbumArtUri("content://media/external/audio/media/123"))
    assertFalse(MusicArtworkPolicy.isSharedMediaStoreAlbumArtUri("content://com.example.provider/artwork/12"))
  }

  @Test
  fun prioritizesEmbeddedArtworkOverSharedMediaStoreAlbumArt() {
    assertTrue(
      MusicArtworkPolicy.shouldPrioritizeEmbeddedArtwork(
        artworkUri = "content://media/external/audio/albumart/42",
        hasTrackSource = true,
      ),
    )
    assertTrue(
      MusicArtworkPolicy.shouldPrioritizeEmbeddedArtwork(
        artworkUri = null,
        hasTrackSource = true,
      ),
    )
    assertFalse(
      MusicArtworkPolicy.shouldPrioritizeEmbeddedArtwork(
        artworkUri = "https://example.org/cover.jpg",
        hasTrackSource = true,
      ),
    )
    assertFalse(
      MusicArtworkPolicy.shouldPrioritizeEmbeddedArtwork(
        artworkUri = "file:///cache/music_artwork/song1.jpg",
        hasTrackSource = true,
      ),
    )
    assertFalse(
      MusicArtworkPolicy.shouldPrioritizeEmbeddedArtwork(
        artworkUri = "content://media/external/audio/albumart/42",
        hasTrackSource = false,
      ),
    )
  }

  @Test
  fun blocksSharedAlbumArtFallbackForGenericBucketsButAllowsNamedAlbums() {
    assertFalse(MusicArtworkPolicy.shouldAllowSharedAlbumArtFallback(null, "Music"))
    assertFalse(MusicArtworkPolicy.shouldAllowSharedAlbumArtFallback("", "Download"))
    assertFalse(MusicArtworkPolicy.shouldAllowSharedAlbumArtFallback("<unknown>", "Music"))
    assertFalse(MusicArtworkPolicy.shouldAllowSharedAlbumArtFallback("Unknown Album", "Music"))
    assertFalse(MusicArtworkPolicy.shouldAllowSharedAlbumArtFallback("Download", "Download"))
    assertFalse(MusicArtworkPolicy.shouldAllowSharedAlbumArtFallback("Music", "Music"))
    assertFalse(MusicArtworkPolicy.shouldAllowSharedAlbumArtFallback("Telegram Audio", "Telegram Audio"))

    assertTrue(MusicArtworkPolicy.shouldAllowSharedAlbumArtFallback("Discovery", "Download"))
    assertTrue(MusicArtworkPolicy.shouldAllowSharedAlbumArtFallback("Random Access Memories", "Random Access Memories"))
  }

  @Test
  fun extractsParentFolderNameFromLocalPathsOnly() {
    assertEquals("Download", MusicArtworkPolicy.parentFolderName("/storage/emulated/0/Download/song.mp3"))
    assertEquals("Music", MusicArtworkPolicy.parentFolderName("file:///storage/emulated/0/Music/track.flac"))
    assertNull(MusicArtworkPolicy.parentFolderName("https://example.org/stream/track.mp3"))
    assertNull(MusicArtworkPolicy.parentFolderName("content://media/external/audio/media/42"))
  }

  @Test
  fun trackSidecarsExcludeFolderCoversWhenSharedFallbackDisabled() {
    val perTrackOnly =
      EmbeddedArtworkCandidates.forTrackPath(
        path = "/storage/emulated/0/Download/song_a.mp3",
        allowFolderSidecar = false,
      )
    assertTrue(perTrackOnly.contains("/storage/emulated/0/Download/song_a.jpg"))
    assertTrue(perTrackOnly.contains("/storage/emulated/0/Download/song_a.cover.png"))
    assertFalse(perTrackOnly.contains("/storage/emulated/0/Download/cover.jpg"))
    assertFalse(perTrackOnly.contains("/storage/emulated/0/Download/folder.jpg"))

    val withFolder =
      EmbeddedArtworkCandidates.forTrackPath(
        path = "/storage/emulated/0/Albums/Discovery/01.flac",
        allowFolderSidecar = true,
      )
    assertTrue(withFolder.contains("/storage/emulated/0/Albums/Discovery/cover.jpg"))
  }

  @Test
  fun folderCoversStayEligibleWhenSharedAlbumArtFallbackIsBlocked() {
    assertFalse(MusicArtworkPolicy.shouldAllowSharedAlbumArtFallback(null, "Music"))
    val candidates =
      EmbeddedArtworkCandidates.forTrackPath(
        path = "/storage/emulated/0/Music/song.mp3",
        allowFolderSidecar = true,
      )
    assertTrue(candidates.contains("/storage/emulated/0/Music/cover.jpg"))

    val audioControls = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/AudioPlayerControls.kt")
    val miniPlayer = read("app/src/main/java/app/infinity/mpvz/ui/browser/components/MiniPlayer.kt")
    val scanner = read("app/src/main/java/app/infinity/mpvz/ui/browser/music/MusicLibraryScanner.kt")
    val activity = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerActivity.kt")
    val candidatesSource = read("app/src/main/java/app/infinity/mpvz/domain/thumbnail/EmbeddedArtworkCandidates.kt")
    val decodeTrackArtwork = candidatesSource.substringAfter("fun decodeTrackArtwork(")
    assertTrue(decodeTrackArtwork.contains("allowFolderSidecar = true"))
    listOf(audioControls, miniPlayer, scanner, activity).forEach { source ->
      assertFalse(source.contains("allowFolderSidecar = allowSharedFallback"))
      assertTrue(source.contains("allowFolderSidecar = true"))
    }
  }

  @Test
  fun filtersEphemeralFdUrisWhenSelectingDurableTrackSource() {
    assertTrue(MusicArtworkPolicy.isEphemeralFdUri("fd://42"))
    assertTrue(MusicArtworkPolicy.isEphemeralFdUri("fdclose://147"))
    assertTrue(MusicArtworkPolicy.isEphemeralFdUri("FDCLOSE://9"))
    assertFalse(MusicArtworkPolicy.isEphemeralFdUri("content://media/external/audio/media/42"))
    assertFalse(MusicArtworkPolicy.isEphemeralFdUri("/storage/emulated/0/Music/song.flac"))
    assertFalse(MusicArtworkPolicy.isEphemeralFdUri(null))

    assertEquals(
      "content://media/external/audio/media/42",
      MusicArtworkPolicy.selectDurableTrackSource(
        "fdclose://147",
        "content://media/external/audio/media/42",
        "/storage/emulated/0/Music/song.flac",
      ),
    )
    assertEquals(
      "/storage/emulated/0/Music/song.flac",
      MusicArtworkPolicy.selectDurableTrackSource(
        null,
        "  ",
        "fd://12",
        "/storage/emulated/0/Music/song.flac",
      ),
    )
    assertNull(MusicArtworkPolicy.selectDurableTrackSource("fd://1", "fdclose://2"))
  }

  @Test
  fun distinguishesRemoteArtworkUrlsFromLocalContentUris() {
    assertTrue(MusicArtworkPolicy.isRemoteArtworkUrl("https://example.org/cover.jpg"))
    assertTrue(MusicArtworkPolicy.isRemoteArtworkUrl("HTTP://example.org/cover.png"))
    assertFalse(MusicArtworkPolicy.isRemoteArtworkUrl("content://media/external/audio/albumart/42"))
    assertFalse(MusicArtworkPolicy.isRemoteArtworkUrl("file:///storage/emulated/0/cover.jpg"))
    assertFalse(MusicArtworkPolicy.isRemoteArtworkUrl(null))
  }

  @Test
  fun trustsFilesystemTrackPathsOnlyFromMediaStoreQueries() {
    assertTrue(MusicArtworkPolicy.isTrustedMediaStoreUri("content://media/external/audio/media/42"))
    assertFalse(MusicArtworkPolicy.isTrustedMediaStoreUri("CONTENT://MEDIA/external_primary/audio/media/42?foo=1"))
    assertFalse(MusicArtworkPolicy.isTrustedMediaStoreUri("content://MEDIA/external/audio/media/42"))
    assertFalse(MusicArtworkPolicy.isTrustedMediaStoreUri("content://media.evil/external/audio/media/42"))
    assertFalse(MusicArtworkPolicy.isTrustedMediaStoreUri("content://com.example.provider/audio/42"))
    assertFalse(MusicArtworkPolicy.isTrustedMediaStoreUri("file:///storage/emulated/0/Music/Song.mp3"))
    assertFalse(MusicArtworkPolicy.isTrustedMediaStoreUri("/storage/emulated/0/Music/Song.mp3"))
    assertFalse(MusicArtworkPolicy.isTrustedMediaStoreUri(null))

    val mediaStore =
      MusicArtworkPolicy.resolveTrackSource(
        queryUri = "content://media/external/audio/media/42",
        storedPath = "/storage/emulated/0/Music/Song.mp3",
        fallbackPath = "content://media/external/audio/media/42",
      )
    assertEquals("/storage/emulated/0/Music/Song.mp3", mediaStore.path)
    assertTrue(mediaStore.mediaStoreBacked)
    assertEquals(
      "/storage/emulated/0/Music/Song.mp3",
      MusicArtworkPolicy.trustedLocalArtworkPath(
        "content://media/external/audio/media/42",
        mediaStore.path,
      ),
    )
    assertEquals(
      "content://media/external/audio/media/42",
      MusicArtworkPolicy.resolveTrackSource(
        queryUri = "content://media/external/audio/media/42",
        storedPath = "",
        fallbackPath = "content://media/external/audio/media/42",
      ).path,
    )

    val provider =
      MusicArtworkPolicy.resolveTrackSource(
        queryUri = "content://com.example.provider/audio/42",
        storedPath = "/data/user/0/app/files/secret.bin",
        fallbackPath = "content://com.example.provider/audio/42",
      )
    assertEquals("content://com.example.provider/audio/42", provider.path)
    assertFalse(provider.mediaStoreBacked)
    assertNull(
      MusicArtworkPolicy.trustedLocalArtworkPath(
        "content://com.example.provider/audio/42",
        "/data/user/0/app/files/secret.bin",
      ),
    )
  }

  @Test
  fun sidecarArtworkCacheKeyChangesWhenTheSelectedImageChanges() {
    val original =
      MusicArtworkPolicy.sidecarArtworkCacheKey(
        trackPath = "/storage/emulated/0/Music/song.mp3",
        trackLastModified = 1_700_000_000_000L,
        sidecarPath = "/storage/emulated/0/Music/cover.jpg",
        sidecarLastModified = 1_700_000_000_000L,
        sidecarLength = 4_096L,
      )
    val replacedContents =
      MusicArtworkPolicy.sidecarArtworkCacheKey(
        trackPath = "/storage/emulated/0/Music/song.mp3",
        trackLastModified = 1_700_000_000_000L,
        sidecarPath = "/storage/emulated/0/Music/cover.jpg",
        sidecarLastModified = 1_700_000_100_000L,
        sidecarLength = 4_096L,
      )
    val replacedLength =
      MusicArtworkPolicy.sidecarArtworkCacheKey(
        trackPath = "/storage/emulated/0/Music/song.mp3",
        trackLastModified = 1_700_000_000_000L,
        sidecarPath = "/storage/emulated/0/Music/cover.jpg",
        sidecarLastModified = 1_700_000_000_000L,
        sidecarLength = 5_120L,
      )
    val selectedOtherFile =
      MusicArtworkPolicy.sidecarArtworkCacheKey(
        trackPath = "/storage/emulated/0/Music/song.mp3",
        trackLastModified = 1_700_000_000_000L,
        sidecarPath = "/storage/emulated/0/Music/song.jpg",
        sidecarLastModified = 1_700_000_000_000L,
        sidecarLength = 4_096L,
      )
    val sameInputs =
      MusicArtworkPolicy.sidecarArtworkCacheKey(
        trackPath = "/storage/emulated/0/Music/song.mp3",
        trackLastModified = 1_700_000_000_000L,
        sidecarPath = "/storage/emulated/0/Music/cover.jpg",
        sidecarLastModified = 1_700_000_000_000L,
        sidecarLength = 4_096L,
      )
    assertEquals(original, sameInputs)
    assertTrue(original != replacedContents)
    assertTrue(original != replacedLength)
    assertTrue(original != selectedOtherFile)
  }

  @Test
  fun sidecarArtworkMetadataIsSnapshottedBeforeDecoding() {
    val resolver = read("app/src/main/java/app/infinity/mpvz/domain/thumbnail/EmbeddedArtworkCandidates.kt")
    val decodeSidecar =
      resolver
        .substringAfter("private fun decodeSidecarWithPath(")
        .substringBefore("fun decodeRetrieverArtwork(")
    val metadataIndex = decodeSidecar.indexOf("val lastModified = file.lastModified()")
    val decodeIndex = decodeSidecar.indexOf("val bitmap = decodeFileBounded(file.path, maxEdge)")
    val validationIndex = decodeSidecar.indexOf("file.lastModified() == lastModified")
    assertTrue(metadataIndex >= 0)
    assertTrue(decodeIndex > metadataIndex)
    assertTrue(validationIndex > decodeIndex)
    assertTrue(decodeSidecar.contains("val length = file.length()"))
    assertTrue(decodeSidecar.contains("file.length() == length"))
    assertTrue(decodeSidecar.contains("sidecarLastModified = lastModified"))
    assertTrue(decodeSidecar.contains("sidecarLength = length"))
    assertTrue(decodeSidecar.contains("bitmap.recycle()"))
    assertTrue(decodeSidecar.contains("repeat(SidecarDecodeAttempts)"))

    val scanner = read("app/src/main/java/app/infinity/mpvz/ui/browser/music/MusicLibraryScanner.kt")
    assertTrue(scanner.contains("val trackLastModified = File(localTrackPath).lastModified()"))
    assertTrue(scanner.contains("sidecarLastModified = sidecar.sidecarLastModified"))
    assertTrue(scanner.contains("sidecarLength = sidecar.sidecarLength"))
    assertFalse(scanner.contains("File(sidecarPath)"))
  }

  @Test
  fun sessionArtworkKeyTracksSharedArtworkChangesForLocalSources() {
    val sharedA = "content://media/external/audio/albumart/1"
    val sharedB = "content://media/external/audio/albumart/2"
    val localSong = "content://media/external/audio/media/42"
    val keyA =
      MusicArtworkPolicy.sessionArtworkKey(
        artworkUri = sharedA,
        originalUri = localSong,
        playableUri = null,
        favoritePath = null,
      )
    val keyB =
      MusicArtworkPolicy.sessionArtworkKey(
        artworkUri = sharedB,
        originalUri = localSong,
        playableUri = null,
        favoritePath = null,
      )
    assertEquals("local-embedded:$localSong|$sharedA", keyA)
    assertEquals("local-embedded:$localSong|$sharedB", keyB)
    assertTrue(keyA != keyB)
    assertEquals(
      "local-embedded:$localSong",
      MusicArtworkPolicy.sessionArtworkKey(
        artworkUri = null,
        originalUri = localSong,
        playableUri = null,
        favoritePath = null,
      ),
    )
    assertEquals(
      sharedA,
      MusicArtworkPolicy.sessionArtworkKey(
        artworkUri = sharedA,
        originalUri = null,
        playableUri = null,
        favoritePath = null,
      ),
    )
    assertEquals(
      "https://example.org/cover.jpg",
      MusicArtworkPolicy.sessionArtworkKey(
        artworkUri = "https://example.org/cover.jpg",
        originalUri = localSong,
        playableUri = null,
        favoritePath = null,
      ),
    )
    assertEquals(
      "local-embedded:/storage/emulated/0/Music/Song.mp3",
      MusicArtworkPolicy.localEmbeddedArtworkKey(
        originalUri = "fdclose://147",
        playableUri = "fdclose://147",
        favoritePath = "/storage/emulated/0/Music/Song.mp3",
      ),
    )
  }

  @Test
  fun loadSessionArtworkResolvesEmbeddedArtWithLocalSourceKey() {
    val loadArtwork =
      read("app/src/main/java/app/infinity/mpvz/ui/player/MediaPlaybackService.kt")
        .substringAfter("private fun loadSessionArtwork(")
        .substringBefore("private fun isCurrentRadioItem(")
    assertTrue(loadArtwork.contains("val localArtworkKey = sessionArtworkLocalKey(item)"))
    assertTrue(loadArtwork.contains(") ?: localArtworkKey?.let {"))
    assertTrue(loadArtwork.contains("LocalEmbeddedArtwork.resolveKey(this@MediaPlaybackService, it)"))
    assertFalse(loadArtwork.contains("LocalEmbeddedArtwork.resolveKey(this@MediaPlaybackService, artworkKey)"))
  }

  @Test
  fun scannerAlbumTitleTravelsWithTheQueueItemToTheService() {
    val models = read("app/src/main/java/app/infinity/mpvz/ui/player/PlaybackModels.kt")
    val launcher = read("app/src/main/java/app/infinity/mpvz/ui/browser/music/MusicPlaybackLauncher.kt")
    val service = read("app/src/main/java/app/infinity/mpvz/ui/player/MediaPlaybackService.kt")
    val resume = read("app/src/main/java/app/infinity/mpvz/ui/player/AudioPlaybackResumeStore.kt")
    val loadArtwork =
      service
        .substringAfter("private fun loadSessionArtwork(")
        .substringBefore("private fun isCurrentRadioItem(")
    assertTrue(models.contains("val albumTitle: String? = null"))
    assertTrue(models.contains("albumTitle = albumTitle"))
    assertTrue(launcher.contains("albumTitle = song.album"))
    assertTrue(resume.contains("put(\"albumTitle\", item.albumTitle)"))
    assertTrue(resume.contains("albumTitle = json.optString(\"albumTitle\")"))
    assertTrue(loadArtwork.contains("albumTitle = item.albumTitle"))
    assertTrue(
      MusicArtworkPolicy.shouldAllowSharedAlbumArtFallback(
        albumTitle = "Discovery",
        parentFolderName = "Music",
      ),
    )
  }

  @Test
  fun musicArtworkConsumersPrioritizePerTrackEmbeddedArtOverSharedAlbumArt() {
    val audioControls = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/AudioPlayerControls.kt")
    val miniPlayer = read("app/src/main/java/app/infinity/mpvz/ui/browser/components/MiniPlayer.kt")
    val musicLibrary = read("app/src/main/java/app/infinity/mpvz/ui/browser/music/MusicLibraryContent.kt")
    val musicPlayer = read("app/src/main/java/app/infinity/mpvz/ui/browser/music/MusicPlayerScreen.kt")
    val scanner = read("app/src/main/java/app/infinity/mpvz/ui/browser/music/MusicLibraryScanner.kt")
    val service = read("app/src/main/java/app/infinity/mpvz/ui/player/MediaPlaybackService.kt")
    val activity = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerActivity.kt")

    assertTrue(audioControls.contains("MusicArtworkPolicy.shouldPrioritizeEmbeddedArtwork("))
    assertTrue(audioControls.contains("MusicArtworkPolicy.selectDurableTrackSource("))
    assertTrue(audioControls.contains("MusicArtworkPolicy.isRemoteArtworkUrl(currentArtworkUri)"))
    assertTrue(miniPlayer.contains("MusicArtworkPolicy.shouldPrioritizeEmbeddedArtwork("))
    assertTrue(miniPlayer.contains("MusicArtworkPolicy.selectDurableTrackSource("))
    assertTrue(musicLibrary.contains("EmbeddedArtworkResolver.decodeTrackArtwork("))
    assertTrue(musicPlayer.contains("MusicArtworkPolicy.shouldPrioritizeEmbeddedArtwork("))
    assertTrue(scanner.contains("MusicArtworkPolicy.isSharedMediaStoreAlbumArtUri("))
    assertTrue(scanner.contains("EmbeddedArtworkResolver.decodeArtworkBytes(bytes)"))
    assertFalse(scanner.contains("BitmapFactory.decodeByteArray("))
    assertTrue(service.contains("MusicArtworkPolicy.isSharedMediaStoreAlbumArtUri(artworkUri)"))
    assertTrue(service.contains("MusicArtworkPolicy.selectDurableTrackSource("))
    assertTrue(activity.contains("MusicArtworkPolicy.isSharedMediaStoreAlbumArtUri(itemArtworkUri)"))
    assertTrue(activity.contains("MusicArtworkPolicy.selectDurableTrackSource("))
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
