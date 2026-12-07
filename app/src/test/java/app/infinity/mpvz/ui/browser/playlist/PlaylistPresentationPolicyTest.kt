package app.infinity.mpvz.ui.browser.playlist

import app.infinity.mpvz.domain.archive.ZipArchiveMedia
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

private data class PlaylistFixture(val name: String, val radio: Boolean)
private data class ItemFixture(val category: String?, val favorite: Boolean)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class PlaylistPresentationPolicyTest {
  private val root =
    generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
      .first { File(it, "app/src/main/java/app/infinity/mpvz").isDirectory }

  @Test fun filtersPlaylistNamesIgnoringCaseAndWhitespace() {
    val items = listOf(PlaylistFixture("News", false), PlaylistFixture("Rock", false))
    assertEquals(listOf("News"), PlaylistPresentationPolicy.filterPlaylists(items, "  news ") { it.name }.map { it.name })
    assertEquals(2, PlaylistPresentationPolicy.filterPlaylists(items, " ") { it.name }.size)
  }

  @Test fun separatesRadioFromOrdinaryPlaylistsWithoutChangingOrder() {
    val items = listOf(PlaylistFixture("A", false), PlaylistFixture("R", true), PlaylistFixture("B", false))
    val (ordinary, radio) = PlaylistPresentationPolicy.splitByKind(items) { it.radio }
    assertEquals(listOf("A", "B"), ordinary.map { it.name })
    assertEquals(listOf("R"), radio.map { it.name })
  }

  @Test fun m3uFiltersAndCountsUseStoredMetadata() {
    val items = listOf(ItemFixture("News", true), ItemFixture("Sports", false), ItemFixture("News", false))
    assertEquals(3, PlaylistPresentationPolicy.filterM3uItems(items, PlaylistPresentationPolicy.FILTER_ALL, { it.category }, { it.favorite }).size)
    assertEquals(1, PlaylistPresentationPolicy.filterM3uItems(items, PlaylistPresentationPolicy.FILTER_FAVORITES, { it.category }, { it.favorite }).size)
    assertEquals(2, PlaylistPresentationPolicy.filterM3uItems(items, "News", { it.category }, { it.favorite }).size)
  }

  @Test fun categoryCountsVisitsEachItemOnceAndPreservesCategoryOrder() {
    val items = (0 until 1000).map { ItemFixture("Category${it % 500}", it % 3 == 0) }
    var visits = 0
    val categories = listOf("Category499", "Category0", "Missing")
    val counts = PlaylistPresentationPolicy.categoryCounts(items, categories) { visits++; it.category }
    assertEquals(1000, visits)
    assertEquals(listOf("Category499", "Category0", "Missing"), counts.keys.toList())
    assertEquals(2, counts["Category499"])
    assertEquals(2, counts["Category0"])
    assertEquals(0, counts["Missing"])
  }

  @Test fun filteredStateTakesPriorityEvenForMusicOrRadio() {
    assertEquals(PlaylistPresentationPolicy.EmptyKind.FILTERED,
      PlaylistPresentationPolicy.emptyKind(true, false, false, true, true, true))
    assertEquals(PlaylistPresentationPolicy.EmptyKind.FILTERED,
      PlaylistPresentationPolicy.emptyKind(false, true, false, false, false, true))
    assertEquals(PlaylistPresentationPolicy.EmptyKind.FILTERED,
      PlaylistPresentationPolicy.emptyKind(false, false, true, false, true, false))
  }

  @Test fun realRadioIdentityPrecedesM3uAndAudioFlags() {
    assertEquals(PlaylistPresentationPolicy.EmptyKind.RADIO,
      PlaylistPresentationPolicy.emptyKind(false, false, false, true, true, true))
    assertEquals(PlaylistPresentationPolicy.EmptyKind.TV,
      PlaylistPresentationPolicy.emptyKind(false, false, false, false, true, false))
  }

  @Test fun ordinaryPlaylistsAreNeverMislabelledAsEmptyTv() {
    assertEquals(PlaylistPresentationPolicy.EmptyKind.SONGS,
      PlaylistPresentationPolicy.emptyKind(false, false, false, false, false, true))
    assertEquals(PlaylistPresentationPolicy.EmptyKind.VIDEOS,
      PlaylistPresentationPolicy.emptyKind(false, false, false, false, false, false))
  }

  @Test fun zipPlaybackUriKeepsTheOriginalArchiveInsteadOfACopiedPath() {
    val archive = "/storage/emulated/0/Download/Show.zip"
    val uri = ZipArchiveMedia.playbackUri(archive, "Season 1/Episode 2.mkv")

    assertEquals("archive://$archive|Season 1/Episode 2.mkv", uri)
    assertEquals(archive, ZipArchiveMedia.sourceOf(uri))
    assertEquals("Season 1/Episode 2.mkv", ZipArchiveMedia.entryPathOf(uri))
    assertEquals("Show › Season 1 › Episode 2", ZipArchiveMedia.displayPath(uri))
  }

  @Test fun zipPlaylistOpensOnTheArchiveFolderNotTheFlatItemList() {
    val archive = "/storage/emulated/0/Download/Show.zip"
    val queued = ZipArchiveMedia.playbackUri(archive, "Season 1/Episode 2.mkv")
    val storedRoot = ZipArchiveMedia.browserPath(archive)

    // A row created before the root was stored carries only its queued entries; the playlist must
    // still open on the archive folder so its directory structure survives instead of one flat list.
    assertEquals(storedRoot, ZipArchiveMedia.browserRootFor(null, listOf(queued)))
    assertTrue(ZipArchiveMedia.isArchiveRoot(storedRoot))
    assertEquals(storedRoot, ZipArchiveMedia.browserRootFor(storedRoot, listOf(queued)))
    assertNull(ZipArchiveMedia.browserRootFor(null, emptyList()))

    val screen = File(root, "app/src/main/java/app/infinity/mpvz/ui/browser/playlist/PlaylistDetailScreen.kt").readText()
    val branch = screen.substringAfter("if (playlist?.isZipPlaylist == true) {").substringBefore("\n      if (isLoading)")
    assertTrue(branch.contains("ZipArchiveMedia.browserRootFor("))
    assertTrue(branch.contains("FileSystemBrowserScreen(path = archiveRoot)"))
    assertTrue(branch.contains("return"))

    val repository = File(root, "app/src/main/java/app/infinity/mpvz/database/repository/PlaylistRepository.kt").readText()
    assertTrue(repository.contains("m3uSourceUrl = archiveRoot"))
    assertTrue(repository.contains("ZipArchiveMedia.browserPath(source)"))
  }

  @Test fun zipArchiveDirectoryListsEveryEntryNotJustTheFirst() {
    val directory = File(System.getProperty("java.io.tmpdir"), "zip-archive-${System.nanoTime()}")
    directory.mkdirs()
    val archive = File(directory, "Show.zip")
    val entryNames = listOf("Season 1/Episode 1.mkv", "Season 1/Episode 2.mkv", "Season 1/cover.jpg", "notes.txt")
    ZipOutputStream(archive.outputStream()).use { zip ->
      entryNames.forEach { name ->
        zip.putNextEntry(ZipEntry(name))
        zip.write(ByteArray(16))
        zip.closeEntry()
      }
    }

    val entries = RandomAccessFile(archive, "r").use { ZipArchiveMedia.readCentralDirectory(it.channel) }
    assertEquals(entryNames, entries.map { it.name })

    archive.delete()
    directory.delete()
  }

  @Test fun zipCentralDirectoryCarriesWhatInPlaceMetadataProbeNeeds() {
    val directory = File(System.getProperty("java.io.tmpdir"), "zip-probe-${System.nanoTime()}")
    directory.mkdirs()
    val archive = File(directory, "Show.zip")
    val storedBytes = ByteArray(4096) { (it % 251).toByte() }
    val deflatedBytes = ByteArray(4096)
    ZipOutputStream(archive.outputStream()).use { zip ->
      val stored =
        ZipEntry("Season 1/stored.mkv").apply {
          method = ZipEntry.STORED
          size = storedBytes.size.toLong()
          compressedSize = storedBytes.size.toLong()
          crc = CRC32().apply { update(storedBytes) }.value
        }
      zip.putNextEntry(stored)
      zip.write(storedBytes)
      zip.closeEntry()
      zip.putNextEntry(ZipEntry("Season 1/deflated.mkv"))
      zip.write(deflatedBytes)
      zip.closeEntry()
    }

    // Duration and frame reads happen inside the archive, so the entry's stored/deflated flag,
    // compressed size and local header offset must survive parsing.
    val entries = RandomAccessFile(archive, "r").use { ZipArchiveMedia.readCentralDirectory(it.channel) }
    val storedEntry = entries.first { it.name == "Season 1/stored.mkv" }
    val deflatedEntry = entries.first { it.name == "Season 1/deflated.mkv" }
    assertEquals(0, storedEntry.compressionMethod)
    assertEquals(storedBytes.size.toLong(), storedEntry.size)
    assertEquals(storedEntry.size, storedEntry.compressedSize)
    assertTrue(storedEntry.localHeaderOffset >= 0L)
    assertEquals(8, deflatedEntry.compressionMethod)
    assertTrue(deflatedEntry.compressedSize in 1 until deflatedEntry.size)

    archive.delete()
    directory.delete()
  }

  @Test fun zipArchiveMediaKeepsEveryEntryWhenMetadataProbeIsUnavailable() {
    val context = RuntimeEnvironment.getApplication()
    val directory = File(context.cacheDir, "zip-meta-${System.nanoTime()}").apply { mkdirs() }
    val archive = File(directory, "Show.zip")
    ZipOutputStream(archive.outputStream()).use { zip ->
      listOf("Season 1/Episode 1.mkv", "Season 1/Episode 2.mkv").forEach { name ->
        zip.putNextEntry(ZipEntry(name))
        zip.write(ByteArray(64))
        zip.closeEntry()
      }
    }

    // A probe that yields nothing (no platform decoder, unreadable frame) must not cost an entry.
    val videos =
      ZipArchiveMedia.allMedia(context, archive.absolutePath, includeAudio = true, withMetadata = true).getOrThrow()

    assertEquals(listOf("Episode 1", "Episode 2"), videos.map { it.title })
    videos.forEach { video -> assertEquals(0L, video.duration) }

    archive.delete()
    directory.delete()
  }

  @Test fun zipMembersThatDifferOnlyByDotSegmentsStayDistinctAndPlayable() {
    val context = RuntimeEnvironment.getApplication()
    val directory = File(context.cacheDir, "zip-dupe-${System.nanoTime()}").apply { mkdirs() }
    val archive = File(directory, "Show.zip")
    val names = listOf("./Episode 1.mkv", "Episode 1.mkv")
    ZipOutputStream(archive.outputStream()).use { zip ->
      names.forEach { name ->
        zip.putNextEntry(ZipEntry(name))
        zip.write(ByteArray(16))
        zip.closeEntry()
      }
    }

    // mpv's libarchive lookup matches the stored name byte for byte, so a normalized name would
    // both play the wrong member and collapse the two queue entries into one.
    val videos = ZipArchiveMedia.allMedia(context, archive.absolutePath, includeAudio = true).getOrThrow()

    assertEquals(2, videos.size)
    assertEquals(2, videos.map { it.id }.distinct().size)
    assertEquals(
      listOf("./Episode 1.mkv", "Episode 1.mkv"),
      videos.map { ZipArchiveMedia.entryPathOf(it.uri.toString()) },
    )
    assertEquals("./Episode 1.mkv", ZipArchiveMedia.entryPathOf(ZipArchiveMedia.playbackUri(archive.absolutePath, "./Episode 1.mkv")))
    assertFalse(ZipArchiveMedia.isPlaybackUri("archive://${archive.absolutePath}|../escape.mkv"))

    archive.delete()
    directory.delete()
  }

  @Test fun zipArchiveMediaQueuesEveryPlayableEntryWithoutCopyingTheArchive() {
    val context = RuntimeEnvironment.getApplication()
    val directory = File(context.cacheDir, "zip-${System.nanoTime()}").apply { mkdirs() }
    val archive = File(directory, "Show.zip")
    val names = listOf("Season 1/Episode 1.mkv", "Season 1/Episode 2.mkv", "Season 1/cover.jpg", "notes.txt")
    ZipOutputStream(archive.outputStream()).use { zip ->
      names.forEach { name ->
        zip.putNextEntry(ZipEntry(name))
        zip.write(ByteArray(16))
        zip.closeEntry()
      }
    }

    val videos = ZipArchiveMedia.allMedia(context, archive.absolutePath, includeAudio = true).getOrThrow()

    assertEquals(listOf("Episode 1", "Episode 2"), videos.map { it.title })
    videos.forEach { video ->
      assertEquals(archive.absolutePath, ZipArchiveMedia.sourceOf(video.uri.toString()))
      assertTrue(video.uri.toString().startsWith("archive://${archive.absolutePath}|"))
    }
    // Only the picked archive exists: playback never copies it into app storage.
    assertEquals(listOf(archive), directory.listFiles()?.toList())

    archive.delete()
    directory.delete()
  }

  @Test fun zipEntryNamesWithPercentOrPipeStayEncodedForMpv() {
    val archive = "/storage/emulated/0/Download/100% Off.zip"
    val entry = "Season 1/Ep 100%|Extra.mkv"

    val uri = ZipArchiveMedia.playbackUri(archive, entry)

    // mpv percent-decodes the URL and splits it at the first `|`, so both halves must be escaped.
    assertEquals(1, uri.count { it == '|' })
    assertTrue(uri.endsWith("|Season 1/Ep 100%25%7CExtra.mkv"))
    assertEquals(archive, ZipArchiveMedia.sourceOf(uri))
    assertEquals(entry, ZipArchiveMedia.entryPathOf(uri))
  }
}
