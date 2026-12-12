/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.domain.thumbnail

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioEmbeddedArtworkExtractorTest {
  @Test
  fun extractsFlacFrontCoverOverEarlierOtherPictureBlock() {
    val backCover = byteArrayOf(0x11, 0x22, 0x33, 0x44)
    val frontCover = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x01, 0x02)
    val stream =
      ByteArrayOutputStream().apply {
        write("fLaC".toByteArray(Charsets.ISO_8859_1))
        // Non-picture STREAMINFO block (type 0, 34 bytes)
        writeFlacBlockHeader(isLast = false, blockType = 0, length = 34)
        write(ByteArray(34))
        // Back cover picture block (type 6, pictureType 4)
        val backBlock = buildFlacPictureBlock(pictureType = 4, mime = "image/jpeg", data = backCover)
        writeFlacBlockHeader(isLast = false, blockType = 6, length = backBlock.size)
        write(backBlock)
        // Front cover picture block (type 6, pictureType 3)
        val frontBlock = buildFlacPictureBlock(pictureType = 3, mime = "image/jpeg", data = frontCover)
        writeFlacBlockHeader(isLast = true, blockType = 6, length = frontBlock.size)
        write(frontBlock)
      }.toByteArray()

    assertArrayEquals(frontCover, AudioEmbeddedArtworkExtractor.extractFromStream(ByteArrayInputStream(stream)))
  }

  @Test
  fun ignoresFlacUrlLinkPictureAndFallsBackToEmbeddedBlock() {
    val imageBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A)
    val stream =
      ByteArrayOutputStream().apply {
        write("fLaC".toByteArray(Charsets.ISO_8859_1))
        val linkBlock = buildFlacPictureBlock(pictureType = 3, mime = "-->", data = "https://example.org/cover.jpg".toByteArray())
        writeFlacBlockHeader(isLast = false, blockType = 6, length = linkBlock.size)
        write(linkBlock)
        val embeddedBlock = buildFlacPictureBlock(pictureType = 0, mime = "image/png", data = imageBytes)
        writeFlacBlockHeader(isLast = true, blockType = 6, length = embeddedBlock.size)
        write(embeddedBlock)
      }.toByteArray()

    assertArrayEquals(imageBytes, AudioEmbeddedArtworkExtractor.extractFromStream(ByteArrayInputStream(stream)))
  }

  @Test
  fun extractsId3v23ApicWithUtf16Description() {
    val jpegBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xDB.toByte(), 0x09, 0x0A)
    val apicPayload =
      ByteArrayOutputStream().apply {
        write(1) // UTF-16 with BOM
        write("image/jpeg".toByteArray(Charsets.ISO_8859_1))
        write(0)
        write(3) // Front cover
        write(0xFF)
        write(0xFE)
        write('C'.code)
        write(0)
        write(0)
        write(0) // UTF-16 null terminator
        write(jpegBytes)
      }.toByteArray()
    val tagBody =
      ByteArrayOutputStream().apply {
        write("APIC".toByteArray(Charsets.ISO_8859_1))
        writeInt32Be(apicPayload.size)
        write(0)
        write(0)
        write(apicPayload)
      }.toByteArray()
    val id3 = buildId3Header(majorVersion = 3, flags = 0, tagSize = tagBody.size) + tagBody

    assertArrayEquals(jpegBytes, AudioEmbeddedArtworkExtractor.extractFromStream(ByteArrayInputStream(id3)))
  }

  @Test
  fun extractsId3v24ApicWithSynchsafeSizeAndUnsynchronisation() {
    // 0xFF 0x00 0xD8 should de-unsync back to 0xFF 0xD8.
    val unsyncedImage = byteArrayOf(0xFF.toByte(), 0x00, 0xD8.toByte(), 0xFF.toByte(), 0x00, 0xE0.toByte())
    val expectedImage = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
    val apicPayload =
      ByteArrayOutputStream().apply {
        write(3) // UTF-8
        write("image/jpeg".toByteArray(Charsets.ISO_8859_1))
        write(0)
        write(3) // Front cover
        write(0) // Empty description
        write(unsyncedImage)
      }.toByteArray()
    val tagBody =
      ByteArrayOutputStream().apply {
        write("APIC".toByteArray(Charsets.ISO_8859_1))
        writeSynchsafeInt(apicPayload.size)
        write(0)
        write(0x02) // Frame-level unsynchronisation
        write(apicPayload)
      }.toByteArray()
    val id3 = buildId3Header(majorVersion = 4, flags = 0, tagSize = tagBody.size) + tagBody

    assertArrayEquals(expectedImage, AudioEmbeddedArtworkExtractor.extractFromStream(ByteArrayInputStream(id3)))
  }

  @Test
  fun extractsId3v24ApicWithGroupingIdentifierAndUtf16Description() {
    val jpegBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x12, 0x34)
    val apicPayload =
      ByteArrayOutputStream().apply {
        write(1) // UTF-16 with BOM
        write("image/jpeg".toByteArray(Charsets.ISO_8859_1))
        write(0)
        write(3) // Front cover
        write(0xFF)
        write(0xFE)
        write('C'.code)
        write(0)
        write(0)
        write(0) // UTF-16 null terminator
        write(jpegBytes)
      }.toByteArray()
    val groupedBody =
      ByteArrayOutputStream().apply {
        write(0x80) // Group identifier byte (flag 0x40)
        writeSynchsafeInt(apicPayload.size) // Data length indicator (flag 0x01)
        write(apicPayload)
      }.toByteArray()
    val groupedTagBody =
      ByteArrayOutputStream().apply {
        write("APIC".toByteArray(Charsets.ISO_8859_1))
        writeSynchsafeInt(groupedBody.size)
        write(0)
        write(0x41) // Grouping identity (0x40) + data length indicator (0x01)
        write(groupedBody)
      }.toByteArray()
    val ungroupedTagBody =
      ByteArrayOutputStream().apply {
        write("APIC".toByteArray(Charsets.ISO_8859_1))
        writeSynchsafeInt(apicPayload.size)
        write(0)
        write(0)
        write(apicPayload)
      }.toByteArray()

    val groupedId3 = buildId3Header(majorVersion = 4, flags = 0, tagSize = groupedTagBody.size) + groupedTagBody
    val ungroupedId3 = buildId3Header(majorVersion = 4, flags = 0, tagSize = ungroupedTagBody.size) + ungroupedTagBody

    val groupedResult = AudioEmbeddedArtworkExtractor.extractFromStream(ByteArrayInputStream(groupedId3))
    val ungroupedResult = AudioEmbeddedArtworkExtractor.extractFromStream(ByteArrayInputStream(ungroupedId3))
    assertArrayEquals(jpegBytes, ungroupedResult)
    assertArrayEquals(ungroupedResult, groupedResult)
  }

  @Test
  fun extractsId3v22PicFrame() {
    val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
    val picPayload =
      ByteArrayOutputStream().apply {
        write(0) // ISO-8859-1
        write("PNG".toByteArray(Charsets.ISO_8859_1))
        write(3) // Front cover
        write(0) // Empty description
        write(pngBytes)
      }.toByteArray()
    val tagBody =
      ByteArrayOutputStream().apply {
        write("PIC".toByteArray(Charsets.ISO_8859_1))
        write((picPayload.size ushr 16) and 0xFF)
        write((picPayload.size ushr 8) and 0xFF)
        write(picPayload.size and 0xFF)
        write(picPayload)
      }.toByteArray()
    val id3 = buildId3Header(majorVersion = 2, flags = 0, tagSize = tagBody.size) + tagBody

    assertArrayEquals(pngBytes, AudioEmbeddedArtworkExtractor.extractFromStream(ByteArrayInputStream(id3)))
  }

  @Test
  fun rejectsMalformedOrUnrecognizedStreamsSafely() {
    assertNull(AudioEmbeddedArtworkExtractor.extractFromStream(ByteArrayInputStream(byteArrayOf(0, 1, 2, 3))))
    assertNull(AudioEmbeddedArtworkExtractor.extractFromStream(ByteArrayInputStream("fLaC\u0086\u0000\u0000\u0020".toByteArray(Charsets.ISO_8859_1))))
  }

  private fun ByteArrayOutputStream.writeFlacBlockHeader(
    isLast: Boolean,
    blockType: Int,
    length: Int,
  ) {
    write((if (isLast) 0x80 else 0) or (blockType and 0x7F))
    write((length ushr 16) and 0xFF)
    write((length ushr 8) and 0xFF)
    write(length and 0xFF)
  }

  private fun buildFlacPictureBlock(
    pictureType: Int,
    mime: String,
    data: ByteArray,
  ): ByteArray =
    ByteArrayOutputStream().apply {
      val mimeBytes = mime.toByteArray(Charsets.ISO_8859_1)
      writeInt32Be(pictureType)
      writeInt32Be(mimeBytes.size)
      write(mimeBytes)
      writeInt32Be(0) // description length
      writeInt32Be(500) // width
      writeInt32Be(500) // height
      writeInt32Be(24) // depth
      writeInt32Be(0) // indexed colors
      writeInt32Be(data.size)
      write(data)
    }.toByteArray()

  private fun buildId3Header(
    majorVersion: Int,
    flags: Int,
    tagSize: Int,
  ): ByteArray =
    ByteArrayOutputStream().apply {
      write("ID3".toByteArray(Charsets.ISO_8859_1))
      write(majorVersion)
      write(0)
      write(flags)
      writeSynchsafeInt(tagSize)
    }.toByteArray()

  private fun ByteArrayOutputStream.writeInt32Be(value: Int) {
    write((value ushr 24) and 0xFF)
    write((value ushr 16) and 0xFF)
    write((value ushr 8) and 0xFF)
    write(value and 0xFF)
  }

  private fun ByteArrayOutputStream.writeSynchsafeInt(value: Int) {
    write((value ushr 21) and 0x7F)
    write((value ushr 14) and 0x7F)
    write((value ushr 7) and 0x7F)
    write(value and 0x7F)
  }
}
