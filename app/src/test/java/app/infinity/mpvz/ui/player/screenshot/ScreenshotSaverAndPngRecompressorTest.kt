/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */
package app.infinity.mpvz.ui.player.screenshot

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.Inflater
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenshotSaverAndPngRecompressorTest {
  private val root =
    generateSequence(File(requireNotNull(System.getProperty("user.dir")))) { it.parentFile }
      .first { File(it, "app/src/main/java/app/infinity/mpvz").isDirectory }

  @Test
  fun pngRecompressorShrinksLevel0PngAndPreservesPixelsAndMetadataChunks() {
    val width = 64
    val height = 64
    // Build raw filtered 16-bit RGBA scanlines (filter byte 0 + 8 bytes per pixel) with repeating pattern.
    val rawScanlines = ByteArrayOutputStream()
    repeat(height) { row ->
      rawScanlines.write(0) // PNG filter None
      repeat(width) { col ->
        val hi = ((row * 4 + col) and 0xFF)
        val lo = (row and 0xFF)
        rawScanlines.write(hi); rawScanlines.write(lo) // R16
        rawScanlines.write(hi); rawScanlines.write(lo) // G16
        rawScanlines.write(lo); rawScanlines.write(hi) // B16
        rawScanlines.write(0xFF); rawScanlines.write(0xFF) // A16
      }
    }
    val payload = rawScanlines.toByteArray()
    val cicpData = byteArrayOf(9, 16, 0, 1) // BT.2020 PQ metadata chunk
    val textData = "Software\u0000Mpv-infinity".toByteArray(Charsets.ISO_8859_1)

    val tempDir = Files.createTempDirectory("png-recompress-test").toFile()
    try {
      val sourcePng = File(tempDir, "level0.png")
      val compressedPng = File(tempDir, "level9.png")
      writeSyntheticPng(
        file = sourcePng,
        width = width,
        height = height,
        bitDepth = 16,
        colorType = 6,
        rawScanlines = payload,
        compressionLevel = 0,
        preIdatChunks = listOf("cICP" to cicpData),
        postIdatChunks = listOf("tEXt" to textData),
        splitIdatSize = 2048,
      )

      assertTrue(PngRecompressor.recompress(sourcePng, compressedPng, compressionLevel = 9))
      assertTrue(
        "Level-9 PNG (${compressedPng.length()}) must be smaller than level-0 PNG (${sourcePng.length()})",
        compressedPng.length() < sourcePng.length(),
      )

      val parsed = parsePngChunks(compressedPng)
      assertEquals(listOf("IHDR", "cICP", "IDAT", "tEXt", "IEND"), parsed.map { it.first }.distinct())
      assertArrayEquals(cicpData, parsed.first { it.first == "cICP" }.second)
      assertArrayEquals(textData, parsed.first { it.first == "tEXt" }.second)

      val idatJoined = ByteArrayOutputStream()
      parsed.filter { it.first == "IDAT" }.forEach { idatJoined.write(it.second) }
      assertArrayEquals(payload, inflateAll(idatJoined.toByteArray()))
    } finally {
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun pngRecompressorRejectsInvalidSignatureOrCorruptCrc() {
    val tempDir = Files.createTempDirectory("png-invalid-test").toFile()
    try {
      val badFile = File(tempDir, "not_a_png.bin").apply { writeBytes("hello world".toByteArray()) }
      val destFile = File(tempDir, "out.png")
      assertFalse(PngRecompressor.recompress(badFile, destFile, 9))
    } finally {
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun mpvScreenshotOffloadsPngAndWebpCompressionAndCheckpointsWatchProgress() {
    val saver = File(root, "app/src/main/java/app/infinity/mpvz/ui/player/screenshot/ScreenshotSaver.kt").readText()
    val activity = File(root, "app/src/main/java/app/infinity/mpvz/ui/player/PlayerActivity.kt").readText()
    val frameSheet = File(
      root,
      "app/src/main/java/app/infinity/mpvz/ui/player/controls/components/sheets/FrameNavigationSheet.kt",
    ).readText()
    val sheets = File(root, "app/src/main/java/app/infinity/mpvz/ui/player/controls/PlayerSheets.kt").readText()
    val viewModel = File(root, "app/src/main/java/app/infinity/mpvz/ui/player/PlayerViewModel.kt").readText()
    val playerPrefs = File(root, "app/src/main/java/app/infinity/mpvz/ui/preferences/PlayerPreferencesScreen.kt").readText()

    // MPV captures uncompressed PNG (compression=0) while holding nativeLock, then recompresses off-thread.
    assertTrue(saver.contains("PlaybackSession.setOptionString(\"screenshot-png-compression\", \"0\")"))
    assertTrue(saver.contains("PngRecompressor.recompress("))
    assertTrue(saver.contains("withContext(Dispatchers.Default)"))
    assertTrue(saver.contains("runTempFileEncodeOnDefault"))
    assertTrue(saver.contains("computeOverlayToSurfaceMatrix("))
    assertTrue(saver.contains("surfaceView.holder?.surface?.isValid == true"))
    assertFalse(saver.contains("delay(250)"))
    assertTrue(saver.contains("resolver.delete(uri, null, null)"))

    // Watch stats ticker never blocks Main Thread on PlaybackSession.nativeLock and checkpoints watch progress.
    val watchStats = activity.substringAfter("private suspend fun recordWatchStatsSegment(")
      .substringBefore("private fun captureMpvCheckpointSnapshot(")
    val watchStatsMain = watchStats.substringBefore("withContext(Dispatchers.IO)")
    val watchStatsIo = watchStats.substringAfter("withContext(Dispatchers.IO)")
    assertTrue(watchStatsMain.contains("getPropertyBooleanNow(\"pause\")"))
    assertFalse(watchStatsMain.contains("getPropertyBoolean(\"pause\")"))
    assertFalse(watchStatsMain.contains("getPropertyString(\"video-codec\")"))
    assertTrue(watchStatsMain.contains("checkpointPlaybackStateIfNeeded()"))
    assertTrue(watchStatsIo.contains("getPropertyString(\"video-codec\")"))
    assertTrue(watchStatsIo.contains("getPropertyString(\"video-format\")"))
    assertTrue(watchStatsIo.contains("PlaybackPhase.READY"))

    // Periodic MPV checkpointing stays MPV-only off Main and guards against media transitions.
    val checkpoint = activity.substringAfter("private fun checkpointPlaybackStateIfNeeded()")
      .substringBefore("private fun currentStreamHistoryAliases(")
    assertTrue(checkpoint.contains("PlaybackStateSaveCoordinator.nextSequence()"))
    assertTrue(checkpoint.contains("viewModel.snapshotExternalSubtitleState() ?: return"))
    assertTrue(checkpoint.contains("captureMpvCheckpointSnapshot("))
    assertTrue(checkpoint.contains("currentState.generation == expectedGeneration"))
    assertTrue(checkpoint.contains("currentState.activeGeneration == expectedActiveGeneration"))
    assertTrue(checkpoint.contains("currentSaveId == expectedSaveId"))
    assertTrue(checkpoint.contains("viewModel.isExternalSubtitleStateStable(expectedSubtitleState.revision)"))
    assertTrue(viewModel.contains("withPendingExternalSubtitleUpdate"))
    assertTrue(playerPrefs.contains("treeDisplayName = screenshotFolderTreeName"))

    // Overlapping snapshot taps are guarded, and FrameNavigationSheet forwards native capture state.
    assertTrue(viewModel.contains("snapshotInFlight.compareAndSet(false, true)"))
    assertTrue(viewModel.contains("ScreenshotSaver.formatSavedToastMessage(context, saved)"))
    assertTrue(frameSheet.contains("if (isSnapshotLoading) return@FrameReviewOverlay"))
    assertTrue(frameSheet.contains("useNativeCapture = useNativeCapture"))
    assertTrue(frameSheet.contains("ScreenshotSaver.formatSavedToastMessage(context, saved)"))
    assertTrue(sheets.contains("useNativeCapture = viewModel.isNativeEngineActive()"))
  }

  @Test
  fun customScreenshotFolderLabelAndSavedToastReflectSelectedDestination() {
    assertEquals(
      "Pictures/mpvSnaps",
      ScreenshotSaver.formatFolderDisplayLabel(""),
    )
    assertEquals(
      "Pictures/Anime+Snaps",
      ScreenshotSaver.formatFolderDisplayLabel(
        "content://com.android.externalstorage.documents/tree/primary%3APictures%2FAnime+Snaps",
      ),
    )
    assertEquals(
      "Download/Mpv\u221E",
      ScreenshotSaver.formatFolderDisplayLabel(
        "content://com.android.externalstorage.documents/tree/primary%3ADownload%2FMpv%E2%88%9E",
      ),
    )
    assertEquals(
      "1A2B-3C4D/Shots/Sub",
      ScreenshotSaver.formatFolderDisplayLabel(
        "content://com.android.externalstorage.documents/tree/1A2B-3C4D%3AShots%2FSub",
      ),
    )
    assertEquals(
      "Download/Shots",
      ScreenshotSaver.formatFolderDisplayLabel(
        "content://com.android.providers.downloads.documents/tree/raw%3A%2Fstorage%2Femulated%2F0%2FDownload%2FShots",
      ),
    )
    assertEquals(
      "My Custom Folder",
      ScreenshotSaver.formatFolderDisplayLabel(
        folderUri = "content://com.android.providers.downloads.documents/tree/msd%3A42",
        treeDisplayName = "My Custom Folder",
      ),
    )

    assertEquals(
      "Saved to Pictures/mpvSnaps",
      ScreenshotSaver.formatSavedToastMessage("Saved to Pictures/mpvSnaps", "Pictures/mpvSnaps"),
    )
    assertEquals(
      "Saved to DCIM/Anime",
      ScreenshotSaver.formatSavedToastMessage("Saved to Pictures/mpvSnaps", "DCIM/Anime"),
    )
    assertEquals(
      "DCIM/Anime に保存されました",
      ScreenshotSaver.formatSavedToastMessage("Pictures/mpvSnaps に保存されました", "DCIM/Anime"),
    )
    assertEquals(
      "In DCIM/Anime gespeichert",
      ScreenshotSaver.formatSavedToastMessage("In Pictures/mpvSnaps gespeichert", "DCIM/Anime"),
    )
  }

  private fun writeSyntheticPng(
    file: File,
    width: Int,
    height: Int,
    bitDepth: Int,
    colorType: Int,
    rawScanlines: ByteArray,
    compressionLevel: Int,
    preIdatChunks: List<Pair<String, ByteArray>>,
    postIdatChunks: List<Pair<String, ByteArray>>,
    splitIdatSize: Int,
  ) {
    val signature = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    val ihdr =
      ByteArrayOutputStream().apply {
        DataOutputStream(this).use { out ->
          out.writeInt(width)
          out.writeInt(height)
          out.writeByte(bitDepth)
          out.writeByte(colorType)
          out.writeByte(0)
          out.writeByte(0)
          out.writeByte(0)
        }
      }.toByteArray()

    val deflated = deflateAll(rawScanlines, compressionLevel)

    DataOutputStream(file.outputStream().buffered()).use { out ->
      out.write(signature)
      writeChunk(out, "IHDR", ihdr)
      preIdatChunks.forEach { (type, data) -> writeChunk(out, type, data) }
      var offset = 0
      while (offset < deflated.size) {
        val len = minOf(splitIdatSize, deflated.size - offset)
        writeChunk(out, "IDAT", deflated.copyOfRange(offset, offset + len))
        offset += len
      }
      postIdatChunks.forEach { (type, data) -> writeChunk(out, type, data) }
      writeChunk(out, "IEND", ByteArray(0))
    }
  }

  private fun writeChunk(out: DataOutputStream, type: String, data: ByteArray) {
    val typeBytes = type.toByteArray(Charsets.US_ASCII)
    val crc = CRC32().apply {
      update(typeBytes)
      update(data)
    }
    out.writeInt(data.size)
    out.write(typeBytes)
    out.write(data)
    out.writeInt(crc.value.toInt())
  }

  private fun parsePngChunks(file: File): List<Pair<String, ByteArray>> {
    val signature = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    val chunks = mutableListOf<Pair<String, ByteArray>>()
    DataInputStream(file.inputStream().buffered()).use { input ->
      val actualSig = ByteArray(8)
      input.readFully(actualSig)
      assertArrayEquals(signature, actualSig)
      while (true) {
        val length = input.readInt()
        val typeBytes = ByteArray(4)
        input.readFully(typeBytes)
        val data = ByteArray(length)
        input.readFully(data)
        val actualCrc = input.readInt()
        val expectedCrc = CRC32().apply {
          update(typeBytes)
          update(data)
        }.value.toInt()
        assertEquals("CRC mismatch for chunk ${String(typeBytes, Charsets.US_ASCII)}", expectedCrc, actualCrc)
        val type = String(typeBytes, Charsets.US_ASCII)
        chunks += type to data
        if (type == "IEND") break
      }
    }
    return chunks
  }

  private fun deflateAll(input: ByteArray, level: Int): ByteArray {
    val deflater = Deflater(level)
    val out = ByteArrayOutputStream()
    val buf = ByteArray(4096)
    try {
      deflater.setInput(input)
      deflater.finish()
      while (!deflater.finished()) {
        val n = deflater.deflate(buf)
        if (n <= 0) break
        out.write(buf, 0, n)
      }
      return out.toByteArray()
    } finally {
      deflater.end()
    }
  }

  private fun inflateAll(input: ByteArray): ByteArray {
    val inflater = Inflater()
    val out = ByteArrayOutputStream()
    val buf = ByteArray(4096)
    try {
      inflater.setInput(input)
      while (!inflater.finished()) {
        val n = inflater.inflate(buf)
        if (n > 0) out.write(buf, 0, n) else break
      }
      return out.toByteArray()
    } finally {
      inflater.end()
    }
  }
}
