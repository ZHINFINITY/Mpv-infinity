package app.infinity.mpvz.utils.media

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbeddedLyricsExtractorTest {
  @Test
  fun recognizesHttpAndHttpsMediaPathsCaseInsensitively() {
    assertTrue(isRemoteHttpMediaPath("http://example.test/video.mkv"))
    assertTrue(isRemoteHttpMediaPath("HTTPS://example.test/video.mkv"))
  }

  @Test
  fun skipsEphemeralFdAndFdcloseMediaPaths() {
    assertTrue(isEphemeralFdMediaPath("fd://42"))
    assertTrue(isEphemeralFdMediaPath("fdclose://147"))
    assertTrue(isEphemeralFdMediaPath("FDCLOSE://9"))
    assertFalse(isEphemeralFdMediaPath("/storage/emulated/0/Music/local.mp3"))
    assertFalse(isEphemeralFdMediaPath("content://media/external/audio/media/42"))
    assertEquals(
      "content://media/external/audio/media/42",
      selectDurableLyricsMediaPath("fdclose://147", "content://media/external/audio/media/42", "fd://9"),
    )
    assertNull(selectDurableLyricsMediaPath("fd://1", "fdclose://2"))
  }

  @Test
  fun selectsDurableLyricsPathOnlyWhenLoadedFileMatchesQueueItem() {
    // Matching content:// playback URI preserves favoritePath substitution.
    assertEquals(
      "/storage/emulated/0/Music/Song A.mp3",
      selectDurableLyricsMediaPathForLoadedTrack(
        rawPath = "content://media/external/audio/media/42",
        loadedPlayableUri = "content://media/external/audio/media/42",
        itemPlayableUri = "content://media/external/audio/media/42",
        itemOriginalUri = "content://media/external/audio/media/42",
        itemFavoritePath = "/storage/emulated/0/Music/Song A.mp3",
      ),
    )

    // Matching ephemeral fdclose:// descriptor recorded at load time resolves to durable URI.
    assertEquals(
      "content://media/external/audio/media/42",
      selectDurableLyricsMediaPathForLoadedTrack(
        rawPath = "fdclose://147",
        loadedPlayableUri = "fdclose://147",
        itemPlayableUri = "content://media/external/audio/media/42",
        itemOriginalUri = "content://media/external/audio/media/42",
        itemFavoritePath = null,
      ),
    )

    // Matching percent-encoded file:// URI against raw local file path preserves distinct favoritePath.
    assertEquals(
      "/storage/emulated/0/Favorites/My Song #1.mp3",
      selectDurableLyricsMediaPathForLoadedTrack(
        rawPath = "/storage/emulated/0/Music/My Song #1.mp3",
        loadedPlayableUri = "file:///storage/emulated/0/Music/My%20Song%20%231.mp3",
        itemPlayableUri = "/storage/emulated/0/Music/Other.mp3",
        itemOriginalUri = "/storage/emulated/0/Music/Other.mp3",
        itemFavoritePath = "/storage/emulated/0/Favorites/My Song #1.mp3",
      ),
    )

    // SAF audiobook resolved to a readable filesystem path must not regress to unreadable content:// URI.
    assertEquals(
      "/storage/emulated/0/Audiobooks/Book/ch01.mp3",
      selectDurableLyricsMediaPathForLoadedTrack(
        rawPath = "/storage/emulated/0/Audiobooks/Book/ch01.mp3",
        loadedPlayableUri = "/storage/emulated/0/Audiobooks/Book/ch01.mp3",
        itemPlayableUri = "content://com.android.externalstorage.documents/tree/primary%3AAudiobooks/document/ch01.mp3",
        itemOriginalUri = "content://com.android.externalstorage.documents/tree/primary%3AAudiobooks/document/ch01.mp3",
        itemFavoritePath = null,
      ),
    )

    // Non-file synthetic favoritePath must not clobber a readable local filesystem path.
    assertEquals(
      "/storage/emulated/0/Audiobooks/Book/ch01.mp3",
      selectDurableLyricsMediaPathForLoadedTrack(
        rawPath = "/storage/emulated/0/Audiobooks/Book/ch01.mp3",
        loadedPlayableUri = "/storage/emulated/0/Audiobooks/Book/ch01.mp3",
        itemPlayableUri = "/storage/emulated/0/Audiobooks/Book/ch01.mp3",
        itemOriginalUri = "/storage/emulated/0/Audiobooks/Book/ch01.mp3",
        itemFavoritePath = "jellyfin:item-99",
      ),
    )

    // Custom mpv loadfile bypassing the app queue must not reuse the old queue item's path.
    assertEquals(
      "/storage/emulated/0/Music/Song B.mp3",
      selectDurableLyricsMediaPathForLoadedTrack(
        rawPath = "/storage/emulated/0/Music/Song B.mp3",
        loadedPlayableUri = "file:///storage/emulated/0/Music/Song%20A.mp3",
        itemPlayableUri = "/storage/emulated/0/Music/Song A.mp3",
        itemOriginalUri = "/storage/emulated/0/Music/Song A.mp3",
        itemFavoritePath = "/storage/emulated/0/Music/Song A.mp3",
      ),
    )

    assertTrue(
      isLoadedMediaPathMatchingPlaybackItem(
        rawPath = "/storage/emulated/0/Music/Song A.mp3",
        loadedPlayableUri = "file:///storage/emulated/0/Music/Song%20A.mp3",
        itemPlayableUri = "content://media/external/audio/media/42",
        itemOriginalUri = "content://media/external/audio/media/42",
        itemFavoritePath = null,
      ),
    )
    assertFalse(
      isLoadedMediaPathMatchingPlaybackItem(
        rawPath = "/storage/emulated/0/Movies/Episode B.mp4",
        loadedPlayableUri = "/storage/emulated/0/Music/Song A.mp3",
        itemPlayableUri = "content://media/external/audio/media/42",
        itemOriginalUri = "content://media/external/audio/media/42",
        itemFavoritePath = "/storage/emulated/0/Music/Song A.mp3",
      ),
    )
  }

  @Test
  fun durableLyricsPathsPreserveWhitespaceInAbsoluteCandidates() {
    assertEquals(
      "/music/Song.mp3 ",
      selectDurableLyricsMediaPathForLoadedTrack(
        rawPath = "/music/Song.mp3 ",
        loadedPlayableUri = "/music/Song.mp3 ",
        itemPlayableUri = "/music/Song.mp3 ",
        itemOriginalUri = "/music/Song.mp3 ",
        itemFavoritePath = "/music/Song.mp3 ",
      ),
    )
    assertEquals(
      "/music/Song.mp3 ",
      selectDurableLyricsMediaPath("fdclose://147", "/music/Song.mp3 ", "content://media/external/audio/media/42"),
    )
  }

  @Test
  fun absoluteLyricsPathsWithDifferentTrailingWhitespaceDoNotMatch() {
    assertFalse(
      isLoadedMediaPathMatchingPlaybackItem(
        rawPath = "/m/Song.mp3",
        loadedPlayableUri = "/m/Song.mp3 ",
        itemPlayableUri = "content://media/external/audio/media/42",
        itemOriginalUri = "content://media/external/audio/media/42",
        itemFavoritePath = "/m/Song.mp3 ",
      ),
    )
    assertEquals(
      "/m/Song.mp3",
      selectDurableLyricsMediaPathForLoadedTrack(
        rawPath = "/m/Song.mp3",
        loadedPlayableUri = "/m/Song.mp3 ",
        itemPlayableUri = "content://media/external/audio/media/42",
        itemOriginalUri = "content://media/external/audio/media/42",
        itemFavoritePath = "/m/Song.mp3 ",
      ),
    )
  }

  @Test
  fun extractLocalFilesystemPathPreservesWhitespaceInAbsolutePaths() {
    assertEquals("/music/Song.mp3 ", extractLocalFilesystemPath("/music/Song.mp3 "))
    assertEquals("/music/Song.mp3", extractLocalFilesystemPath("/music/Song.mp3"))
    assertEquals(
      "/music/My Song #1.mp3",
      extractLocalFilesystemPath("file:///music/My%20Song%20%231.mp3"),
    )
    assertEquals("/music/Song.mp3 ", extractLocalFilesystemPath("file:///music/Song.mp3%20"))
    assertNull(extractLocalFilesystemPath("content://media/external/audio/media/42"))
  }

  @Test
  fun findLocalLrcFileReadsAdjacentSidecarForSafResolvedPathAndEncodedFileUri() {
    val tempDir = Files.createTempDirectory("lyrics-sidecar-test").toFile()
    try {
      val bookDir = File(tempDir, "My Book #1").apply { mkdirs() }
      val audioFile = File(bookDir, "chapter 01.mp3").apply { writeBytes(byteArrayOf(1, 2, 3)) }
      File(bookDir, "chapter 01.lrc").writeText("[00:01.00]Chapter sidecar line\n")

      val safContentUri =
        "content://com.android.externalstorage.documents/tree/primary%3AMy%20Book%20%231/document/chapter%2001.mp3"
      val durableSafPath =
        selectDurableLyricsMediaPathForLoadedTrack(
          rawPath = audioFile.absolutePath,
          loadedPlayableUri = audioFile.absolutePath,
          itemPlayableUri = safContentUri,
          itemOriginalUri = safContentUri,
          itemFavoritePath = null,
        )
      assertEquals(audioFile.absolutePath, durableSafPath)
      val fromSafPath = EmbeddedLyricsExtractor.findLocalLrcFile(durableSafPath)
      assertEquals("Chapter sidecar line", fromSafPath?.synced?.firstOrNull()?.line)

      val encodedFileUri =
        "file://${bookDir.absolutePath.replace(" ", "%20").replace("#", "%23")}/chapter%2001.mp3"
      val fromEncodedUri = EmbeddedLyricsExtractor.findLocalLrcFile(encodedFileUri)
      assertEquals("Chapter sidecar line", fromEncodedUri?.synced?.firstOrNull()?.line)

      assertNull(EmbeddedLyricsExtractor.findLocalLrcFile(safContentUri))
    } finally {
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun leavesLocalFilesAndContentUrisEligibleForEmbeddedExtraction() {
    assertFalse(isRemoteHttpMediaPath("/storage/emulated/0/Music/local.mp3"))
    assertFalse(isRemoteHttpMediaPath("file:///storage/emulated/0/Music/local.mp3"))
    assertFalse(isRemoteHttpMediaPath("content://media/external/audio/media/42"))
  }

  @Test
  fun extractsUtf8UsltLyricsFromFragmentedId3v23Stream() {
    val lyricsText = "[00:01.00]Hello world"
    val framePayload =
      ByteArrayOutputStream().apply {
        write(3) // UTF-8
        write("eng".toByteArray(Charsets.ISO_8859_1))
        write(0) // empty null-terminated descriptor
        write(lyricsText.toByteArray(Charsets.UTF_8))
      }.toByteArray()
    val tagBody =
      ByteArrayOutputStream().apply {
        write("USLT".toByteArray(Charsets.ISO_8859_1))
        write((framePayload.size ushr 24) and 0xFF)
        write((framePayload.size ushr 16) and 0xFF)
        write((framePayload.size ushr 8) and 0xFF)
        write(framePayload.size and 0xFF)
        write(0)
        write(0)
        write(framePayload)
      }.toByteArray()
    val id3Bytes = buildId3v23Header(flags = 0, tagSize = tagBody.size) + tagBody
    val fragmentedStream =
      object : FilterInputStream(ByteArrayInputStream(id3Bytes)) {
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, minOf(len, 1))
      }

    assertEquals(lyricsText, EmbeddedLyricsExtractor.extractLyricsFromStream(fragmentedStream))
  }

  @Test
  fun rejectsMalformedId3v23OverflowingFrameSizeWithoutThrowing() {
    val tagBody =
      ByteArrayOutputStream().apply {
        write("USLT".toByteArray(Charsets.ISO_8859_1))
        // 0x7FFFFFFF overflows frameStart + frameSize if added before bounds checking.
        write(0x7F)
        write(0xFF)
        write(0xFF)
        write(0xFF)
        write(0)
        write(0)
        write(ByteArray(12))
      }.toByteArray()
    val id3Bytes = buildId3v23Header(flags = 0, tagSize = tagBody.size) + tagBody

    assertNull(EmbeddedLyricsExtractor.extractLyricsFromStream(ByteArrayInputStream(id3Bytes)))
  }

  @Test
  fun rejectsMalformedId3v23OverflowingExtendedHeaderWithoutThrowing() {
    val tagBody =
      ByteArrayOutputStream().apply {
        // Extended header size 0x7FFFFFFF exceeds tagSize and would overflow offset + extSize + 4.
        write(0x7F)
        write(0xFF)
        write(0xFF)
        write(0xFF)
        write(ByteArray(12))
      }.toByteArray()
    val id3Bytes = buildId3v23Header(flags = 0x40, tagSize = tagBody.size) + tagBody

    assertNull(EmbeddedLyricsExtractor.extractLyricsFromStream(ByteArrayInputStream(id3Bytes)))
  }

  @Test
  fun mpvMetadataLyricsRejectsTagsWhenTrackChangesBeforeOrDuringScan() {
    var listReads = 0
    val staleBeforeStart =
      EmbeddedLyricsExtractor.extractMpvMetadataLyrics(
        isMpvTrackCurrent = { false },
        getMetadataCount = {
          listReads++
          1
        },
        getMetadataKey = { "lyrics" },
        getMetadataValue = { "[00:01.00]Wrong track B" },
        getMetadataByKey = { "[00:01.00]Wrong track B" },
      )
    assertNull(staleBeforeStart)
    assertEquals(0, listReads)

    // Track switches to B while reading the tag value; value from B must be discarded.
    var currentTrack = "A"
    val switchedMidList =
      EmbeddedLyricsExtractor.extractMpvMetadataLyrics(
        isMpvTrackCurrent = { currentTrack == "A" },
        getMetadataCount = { 1 },
        getMetadataKey = { "lyrics" },
        getMetadataValue = {
          currentTrack = "B"
          "[00:01.00]Track B lyrics"
        },
        getMetadataByKey = { "[00:01.00]Track B lyrics" },
      )
    assertNull(switchedMidList)

    // Track switches to B during direct metadata/by-key fallback; value from B must be discarded.
    currentTrack = "A"
    val switchedMidByKey =
      EmbeddedLyricsExtractor.extractMpvMetadataLyrics(
        isMpvTrackCurrent = { currentTrack == "A" },
        getMetadataCount = { 0 },
        getMetadataKey = { null },
        getMetadataValue = { null },
        getMetadataByKey = { key ->
          if (key == "lyrics") {
            currentTrack = "B"
            "[00:01.00]Track B direct lyrics"
          } else {
            null
          }
        },
      )
    assertNull(switchedMidByKey)

    // Track stays current throughout; Track A lyrics are accepted.
    val validTrackALyrics =
      EmbeddedLyricsExtractor.extractMpvMetadataLyrics(
        isMpvTrackCurrent = { true },
        getMetadataCount = { 1 },
        getMetadataKey = { "lyrics-eng" },
        getMetadataValue = { "[00:01.00]Track A lyrics" },
        getMetadataByKey = { null },
      )
    assertEquals("[00:01.00]Track A lyrics", validTrackALyrics)
  }

  @Test
  fun lyricsRepositoryAndViewModelGuardCacheActiveLineAndTranslationOwnership() {
    val root =
      generateSequence(File(requireNotNull(System.getProperty("user.dir")))) { it.parentFile }
        .first { File(it, "app/src/main/java/app/infinity/mpvz").isDirectory }
    val repo =
      File(root, "app/src/main/java/app/infinity/mpvz/repository/lyrics/LyricsRepository.kt").readText()
    val viewModel =
      File(root, "app/src/main/java/app/infinity/mpvz/ui/player/PlayerViewModel.kt").readText()

    assertTrue(repo.contains("isRequestCurrent = isRequestCurrent"))
    assertTrue(repo.contains("if (result.activeLyrics != null && isRequestCurrent())"))

    fun assertMarkerBefore(source: String, first: String, second: String) {
      val firstIndex = source.indexOf(first)
      val secondIndex = source.indexOf(second)
      assertTrue("Expected marker '$first' to be present", firstIndex >= 0)
      assertTrue("Expected marker '$second' to be present", secondIndex >= 0)
      assertTrue("Expected '$first' before '$second'", firstIndex < secondIndex)
    }

    val activeLineFn =
      viewModel.substringAfter("fun updateLyricsActiveLine()")
        .substringBefore("fun translateLyrics(")
    assertMarkerBefore(activeLineFn, "synchronized(lyricsOperationLock)", "precisePosition.value")

    val adjustOffsetFn =
      viewModel.substringAfter("fun adjustLyricsSyncOffset(")
        .substringBefore("fun resetLyricsSyncOffset(")
    assertMarkerBefore(adjustOffsetFn, "synchronized(lyricsOperationLock)", "precisePosition.value")

    val resetOffsetFn =
      viewModel.substringAfter("fun resetLyricsSyncOffset()")
        .substringBefore("fun updateLyricsActiveLine(")
    assertMarkerBefore(resetOffsetFn, "synchronized(lyricsOperationLock)", "precisePosition.value")

    val loadFn =
      viewModel.substringAfter("fun loadLyricsForCurrentTrack(")
        .substringBefore("fun switchLyricsSource(")
    assertMarkerBefore(loadFn, "matchingLoadedLyricsItem(rawPath)", "isAudioOnly.value || matchingQueueItem?.isDefinitelyAudioOnly() == true")
    assertTrue(loadFn.contains("LyricsLoadRequest(expectedGeneration, rawPath"))
    assertTrue(loadFn.contains("displayedLyricsTrack = expectedGeneration to rawPath"))
    val loadCommitBlock =
      loadFn.substringAfter("val pendingTranslation =")
        .substringBefore("if (pendingTranslation != null)")
    assertMarkerBefore(
      loadCommitBlock,
      "if (PlaybackSession.state.value.generation != expectedGeneration)",
      "abortLyricsLoadIfStillOwnerLocked(",
    )

    val switchFn =
      viewModel.substringAfter("fun switchLyricsSource(")
        .substringBefore("fun adjustLyricsSyncOffset(")
    assertTrue(switchFn.contains("++lyricsTranslateOperationId"))
    assertTrue(switchFn.contains("displayedLyricsTrack = expectedGeneration to rawPath"))
    val onlineSnapshotBlock =
      switchFn.substringAfter("val onlineSnapshot =")
        .substringBefore("if (onlineSnapshot != null)")
    assertMarkerBefore(
      onlineSnapshotBlock,
      "val fallbackOwnedByCurrentTrack =",
      "val fallbackState =",
    )
    assertTrue(
      onlineSnapshotBlock.contains("displayedLyricsTrack == (expectedGeneration to rawPath)"),
    )
    assertMarkerBefore(
      onlineSnapshotBlock,
      "val fallbackState =",
      "Triple(nextOpId, cacheKey, fallbackState)",
    )
    assertTrue(onlineSnapshotBlock.contains("LyricsUiState("))
    assertFalse(onlineSnapshotBlock.contains("Triple(nextOpId, cacheKey, current)"))
    val onlineBranch =
      switchFn.substringAfter("if (onlineSnapshot != null)")
        .substringBefore("val cacheKey =")
    val onlineCommitBlock =
      onlineBranch.substringAfter("val pendingTranslation =")
        .substringBefore("if (pendingTranslation != null)")
    assertMarkerBefore(
      onlineCommitBlock,
      "if (PlaybackSession.state.value.generation != expectedGeneration)",
      "abortLyricsLoadIfStillOwnerLocked(",
    )

    val registerLoadFn =
      viewModel.substringAfter("private fun registerAndStartLyricsLoad(")
        .substringBefore("private fun isLyricsTrackRequestCurrent(")
    assertMarkerBefore(registerLoadFn, "start = CoroutineStart.LAZY", "lyricsLoadJob = job")
    assertMarkerBefore(registerLoadFn, "lyricsLoadJob = job", "job.start()")

    val translateFn =
      viewModel.substringAfter("fun translateLyrics(")
        .substringBefore("fun toggleLyricsTranslation(")
    assertTrue(translateFn.contains("val appliedTrack = displayedLyricsTrack ?: return"))
    assertTrue(translateFn.contains("displayedLyricsEpoch == pending.displayedEpoch"))
    assertTrue(translateFn.contains("lyricsTranslateOperationId == pending.translateOpId"))
    assertMarkerBefore(
      translateFn,
      "entryPath == pending.path &&",
      "lyricsTranslationService.translateLyrics(",
    )
    assertMarkerBefore(
      translateFn,
      "PlaybackSession.state.value.generation == pending.expectedGeneration",
      "lyricsTranslationService.translateLyrics(",
    )
    assertMarkerBefore(translateFn, "start = CoroutineStart.LAZY", "lyricsTranslateJob = job")
    assertMarkerBefore(translateFn, "lyricsTranslateJob = job", "job.start()")
  }

  @Test
  fun switchLyricsSourceSuppressesEquivalentPendingOnlineLookup() {
    val root =
      generateSequence(File(requireNotNull(System.getProperty("user.dir")))) { it.parentFile }
        .first { File(it, "app/src/main/java/app/infinity/mpvz").isDirectory }
    val viewModel =
      File(root, "app/src/main/java/app/infinity/mpvz/ui/player/PlayerViewModel.kt").readText()
    val switchFn =
      viewModel.substringAfter("fun switchLyricsSource(")
        .substringBefore("fun adjustLyricsSyncOffset(")
    val onlineSnapshotBlock =
      switchFn.substringAfter("val onlineSnapshot =")
        .substringBefore("if (onlineSnapshot != null)")
    assertTrue(
      onlineSnapshotBlock.contains(
        "sourceType == app.infinity.mpvz.domain.lyrics.LyricsSourceType.ONLINE &&",
      ),
    )
    assertTrue(onlineSnapshotBlock.contains("pendingOnlineLyricsRequest?.let {"))
    assertTrue(onlineSnapshotBlock.contains("it.operationId == lyricsOperationId"))
    assertTrue(onlineSnapshotBlock.contains("it.generation == expectedGeneration"))
    assertTrue(onlineSnapshotBlock.contains("it.rawPath == rawPath"))
    assertTrue(onlineSnapshotBlock.contains("pendingOnlineLyricsRequest ="))
    assertTrue(onlineSnapshotBlock.contains("PendingOnlineLyricsRequest("))
  }

  @Test
  fun videoLoadCompletionKeepsPendingOnlineLyricsOwnership() {
    val root =
      generateSequence(File(requireNotNull(System.getProperty("user.dir")))) { it.parentFile }
        .first { File(it, "app/src/main/java/app/infinity/mpvz").isDirectory }
    val viewModel =
      File(root, "app/src/main/java/app/infinity/mpvz/ui/player/PlayerViewModel.kt").readText()
    val loadFn =
      viewModel.substringAfter("fun loadLyricsForCurrentTrack(")
        .substringBefore("fun switchLyricsSource(")
    val completionGuard =
      loadFn.substringAfter("if (!forceRefresh && !isAudioTrack)")
        .substringBefore("val durablePath = resolveDurableLyricsMediaPath(rawPath)")
    assertTrue(completionGuard.contains("pendingOnlineLyricsRequest?.let {"))
    assertTrue(completionGuard.contains("it.operationId == lyricsOperationId"))
    assertTrue(completionGuard.contains("it.generation == expectedGeneration"))
    assertTrue(completionGuard.contains("it.rawPath == rawPath"))
    assertTrue(completionGuard.contains("pendingOnlineForCurrentTrack ||"))
    val clearIndex = completionGuard.indexOf("clearLyricsForTrackChange()")
    val ownershipIndex = completionGuard.indexOf("val belongsToCurrentTrack =")
    assertTrue(ownershipIndex >= 0 && clearIndex > ownershipIndex)
  }

  private fun buildId3v23Header(flags: Int, tagSize: Int): ByteArray =
    byteArrayOf(
      'I'.code.toByte(),
      'D'.code.toByte(),
      '3'.code.toByte(),
      3,
      0,
      flags.toByte(),
      ((tagSize ushr 21) and 0x7F).toByte(),
      ((tagSize ushr 14) and 0x7F).toByte(),
      ((tagSize ushr 7) and 0x7F).toByte(),
      (tagSize and 0x7F).toByte(),
    )
}
