package app.infinity.mpvz.utils.media

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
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
