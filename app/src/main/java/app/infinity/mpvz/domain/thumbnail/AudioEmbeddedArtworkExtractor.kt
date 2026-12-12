/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.domain.thumbnail

import java.io.EOFException
import java.io.InputStream

/**
 * Pure-stream embedded picture extractor for FLAC (`METADATA_BLOCK_PICTURE`) and
 * ID3v2 (`APIC` / `PIC`) audio containers.
 *
 * Used as a per-track fallback when Android's vendor [android.media.MediaMetadataRetriever]
 * returns `null` for embedded cover art (commonly seen with FLAC picture blocks and some
 * ID3v2.4 frames on OEM builds).
 */
internal object AudioEmbeddedArtworkExtractor {
  private const val MAX_PICTURE_BYTES = 16 * 1024 * 1024
  private const val MAX_ID3_TAG_BYTES = 20 * 1024 * 1024
  private const val MAX_FLAC_BLOCKS = 128
  private const val PICTURE_TYPE_FRONT_COVER = 3

  fun extractFromStream(input: InputStream): ByteArray? =
    runCatching {
      val magic = readExact(input, 4) ?: return@runCatching null
      when {
        magic[0] == 'f'.code.toByte() &&
          magic[1] == 'L'.code.toByte() &&
          magic[2] == 'a'.code.toByte() &&
          magic[3] == 'C'.code.toByte() -> extractFlacPicture(input)
        magic[0] == 'I'.code.toByte() &&
          magic[1] == 'D'.code.toByte() &&
          magic[2] == '3'.code.toByte() -> extractId3v2Picture(input, magic[3])
        else -> null
      }
    }.getOrNull()

  private fun extractFlacPicture(input: InputStream): ByteArray? {
    var fallbackPicture: ByteArray? = null
    var blocksRead = 0
    while (blocksRead < MAX_FLAC_BLOCKS) {
      val header = readExact(input, 4) ?: break
      blocksRead++
      val isLast = (header[0].toInt() and 0x80) != 0
      val blockType = header[0].toInt() and 0x7F
      val blockLength =
        ((header[1].toInt() and 0xFF) shl 16) or
          ((header[2].toInt() and 0xFF) shl 8) or
          (header[3].toInt() and 0xFF)

      if (blockType == 6 && blockLength in 32..MAX_PICTURE_BYTES) {
        val block = readExact(input, blockLength) ?: break
        val parsed = parseFlacPictureBlock(block)
        if (parsed != null) {
          val (pictureType, imageBytes) = parsed
          if (pictureType == PICTURE_TYPE_FRONT_COVER) return imageBytes
          if (fallbackPicture == null) fallbackPicture = imageBytes
        }
      } else {
        if (!skipExact(input, blockLength.toLong())) break
      }

      if (isLast) break
    }
    return fallbackPicture
  }

  private fun parseFlacPictureBlock(block: ByteArray): Pair<Int, ByteArray>? {
    if (block.size < 32) return null
    var offset = 0
    val pictureType = readInt32Be(block, offset)
    offset += 4

    val mimeLength = readInt32Be(block, offset)
    offset += 4
    if (mimeLength < 0 || mimeLength > block.size - offset) return null
    val mime = String(block, offset, mimeLength, Charsets.ISO_8859_1)
    offset += mimeLength
    if (mime == "-->") return null

    if (4 > block.size - offset) return null
    val descriptionLength = readInt32Be(block, offset)
    offset += 4
    if (descriptionLength < 0 || descriptionLength > block.size - offset) return null
    offset += descriptionLength

    // Skip width, height, color depth, indexed colors (4 x 4 bytes) + data length (4 bytes)
    if (20 > block.size - offset) return null
    offset += 16
    val dataLength = readInt32Be(block, offset)
    offset += 4
    if (dataLength <= 0 || dataLength > MAX_PICTURE_BYTES || dataLength > block.size - offset) return null

    return pictureType to block.copyOfRange(offset, offset + dataLength)
  }

  private fun extractId3v2Picture(
    input: InputStream,
    majorVersionByte: Byte,
  ): ByteArray? {
    val majorVersion = majorVersionByte.toInt() and 0xFF
    if (majorVersion !in 2..4) return null
    val restHeader = readExact(input, 6) ?: return null
    val flags = restHeader[1].toInt() and 0xFF
    val tagUnsync = (flags and 0x80) != 0
    val hasExtHeader = (flags and 0x40) != 0
    val tagSize = readSynchsafeInt(restHeader, 2)
    if (tagSize <= 0 || tagSize > MAX_ID3_TAG_BYTES) return null

    var tagData = readExact(input, tagSize) ?: return null
    // ID3v2.2 / v2.3 apply unsynchronisation across the whole tag body.
    if (tagUnsync && majorVersion <= 3) {
      tagData = removeUnsynchronisation(tagData, 0, tagData.size)
    }

    var offset = 0
    if (hasExtHeader) {
      if (majorVersion == 4 && 4 <= tagData.size - offset) {
        val extSize = readSynchsafeInt(tagData, offset)
        if (extSize < 6 || extSize > tagData.size - offset) return null
        offset += extSize
      } else if (majorVersion == 3 && 4 <= tagData.size - offset) {
        val extSize = readInt32Be(tagData, offset)
        if (extSize < 0 || extSize > tagData.size - offset - 4) return null
        offset += extSize + 4
      }
    }

    val minFrameHeader = if (majorVersion == 2) 6 else 10
    var fallbackPicture: ByteArray? = null

    while (offset <= tagData.size - minFrameHeader) {
      val frameIdLen = if (majorVersion == 2) 3 else 4
      val frameId = String(tagData, offset, frameIdLen, Charsets.ISO_8859_1)
      if (frameId.all { it == '\u0000' }) break

      val frameSize: Int
      val frameUnsync: Boolean
      val hasGroupIdentifier: Boolean
      val hasDataLengthIndicator: Boolean
      val isCompressedOrEncrypted: Boolean
      if (majorVersion == 2) {
        frameSize =
          ((tagData[offset + 3].toInt() and 0xFF) shl 16) or
            ((tagData[offset + 4].toInt() and 0xFF) shl 8) or
            (tagData[offset + 5].toInt() and 0xFF)
        frameUnsync = false
        hasGroupIdentifier = false
        hasDataLengthIndicator = false
        isCompressedOrEncrypted = false
      } else if (majorVersion == 4) {
        frameSize = readSynchsafeInt(tagData, offset + 4)
        val formatFlags = tagData[offset + 9].toInt() and 0xFF
        hasGroupIdentifier = (formatFlags and 0x40) != 0
        isCompressedOrEncrypted = (formatFlags and 0x0C) != 0
        frameUnsync = tagUnsync || (formatFlags and 0x02) != 0
        hasDataLengthIndicator = (formatFlags and 0x01) != 0
      } else {
        frameSize = readInt32Be(tagData, offset + 4)
        val formatFlags = tagData[offset + 9].toInt() and 0xFF
        isCompressedOrEncrypted = (formatFlags and 0xC0) != 0
        hasGroupIdentifier = (formatFlags and 0x20) != 0
        frameUnsync = false
        hasDataLengthIndicator = false
      }

      val frameStart = offset + minFrameHeader
      if (frameSize <= 0 || frameSize > tagData.size - frameStart) break
      val frameEnd = frameStart + frameSize

      if ((majorVersion == 2 && frameId == "PIC") || (majorVersion >= 3 && frameId == "APIC")) {
        if (isCompressedOrEncrypted) {
          offset = frameEnd
          continue
        }
        var payloadStart = frameStart
        if (hasGroupIdentifier) {
          if (1 > frameEnd - payloadStart) {
            offset = frameEnd
            continue
          }
          payloadStart += 1
        }
        if (hasDataLengthIndicator) {
          if (4 > frameEnd - payloadStart) {
            offset = frameEnd
            continue
          }
          payloadStart += 4
        }
        val framePayload =
          if (frameUnsync && majorVersion == 4) {
            removeUnsynchronisation(tagData, payloadStart, frameEnd)
          } else {
            tagData.copyOfRange(payloadStart, frameEnd)
          }
        val parsed =
          if (majorVersion == 2) parseId3v22Pic(framePayload) else parseId3v2Apic(framePayload)
        if (parsed != null) {
          val (pictureType, imageBytes) = parsed
          if (pictureType == PICTURE_TYPE_FRONT_COVER) return imageBytes
          if (fallbackPicture == null) fallbackPicture = imageBytes
        }
      }

      offset = frameEnd
    }

    return fallbackPicture
  }

  private fun parseId3v2Apic(payload: ByteArray): Pair<Int, ByteArray>? {
    if (payload.size < 4) return null
    val textEncoding = payload[0].toInt() and 0xFF
    val mimeEnd = findZeroByte(payload, 1)
    if (mimeEnd < 0 || mimeEnd + 2 >= payload.size) return null
    val mime = String(payload, 1, mimeEnd - 1, Charsets.ISO_8859_1)
    if (mime == "-->") return null

    val pictureType = payload[mimeEnd + 1].toInt() and 0xFF
    val descriptionStart = mimeEnd + 2
    val imageStart = skipTerminatedString(payload, descriptionStart, textEncoding)
    if (imageStart < 0 || imageStart >= payload.size) return null
    val imageSize = payload.size - imageStart
    if (imageSize <= 0 || imageSize > MAX_PICTURE_BYTES) return null

    return pictureType to payload.copyOfRange(imageStart, payload.size)
  }

  private fun parseId3v22Pic(payload: ByteArray): Pair<Int, ByteArray>? {
    if (payload.size < 6) return null
    val textEncoding = payload[0].toInt() and 0xFF
    val imageFormat = String(payload, 1, 3, Charsets.ISO_8859_1)
    if (imageFormat == "-->") return null
    val pictureType = payload[4].toInt() and 0xFF
    val imageStart = skipTerminatedString(payload, 5, textEncoding)
    if (imageStart < 0 || imageStart >= payload.size) return null
    val imageSize = payload.size - imageStart
    if (imageSize <= 0 || imageSize > MAX_PICTURE_BYTES) return null

    return pictureType to payload.copyOfRange(imageStart, payload.size)
  }

  private fun skipTerminatedString(
    data: ByteArray,
    start: Int,
    textEncoding: Int,
  ): Int {
    val isTwoByte = textEncoding == 1 || textEncoding == 2
    var i = start
    if (isTwoByte) {
      while (i + 1 < data.size) {
        if (data[i] == 0.toByte() && data[i + 1] == 0.toByte()) return i + 2
        i += 2
      }
      return -1
    }
    while (i < data.size) {
      if (data[i] == 0.toByte()) return i + 1
      i++
    }
    return -1
  }

  private fun findZeroByte(
    data: ByteArray,
    start: Int,
  ): Int {
    for (i in start until data.size) {
      if (data[i] == 0.toByte()) return i
    }
    return -1
  }

  private fun removeUnsynchronisation(
    data: ByteArray,
    from: Int,
    to: Int,
  ): ByteArray {
    val out = ByteArray(to - from)
    var write = 0
    var i = from
    while (i < to) {
      val b = data[i]
      out[write++] = b
      if (b == 0xFF.toByte() && i + 1 < to && data[i + 1] == 0.toByte()) {
        i += 2
      } else {
        i++
      }
    }
    return if (write == out.size) out else out.copyOf(write)
  }

  private fun readInt32Be(
    data: ByteArray,
    offset: Int,
  ): Int =
    ((data[offset].toInt() and 0xFF) shl 24) or
      ((data[offset + 1].toInt() and 0xFF) shl 16) or
      ((data[offset + 2].toInt() and 0xFF) shl 8) or
      (data[offset + 3].toInt() and 0xFF)

  private fun readSynchsafeInt(
    data: ByteArray,
    offset: Int,
  ): Int =
    ((data[offset].toInt() and 0x7F) shl 21) or
      ((data[offset + 1].toInt() and 0x7F) shl 14) or
      ((data[offset + 2].toInt() and 0x7F) shl 7) or
      (data[offset + 3].toInt() and 0x7F)

  private fun readExact(
    input: InputStream,
    length: Int,
  ): ByteArray? {
    if (length < 0) return null
    val buffer = ByteArray(length)
    var offset = 0
    while (offset < length) {
      val read = input.read(buffer, offset, length - offset)
      if (read < 0) return null
      offset += read
    }
    return buffer
  }

  private fun skipExact(
    input: InputStream,
    bytesToSkip: Long,
  ): Boolean {
    var remaining = bytesToSkip
    val scratch = ByteArray(4096)
    while (remaining > 0L) {
      val skipped =
        try {
          input.skip(remaining)
        } catch (_: EOFException) {
          return false
        }
      if (skipped > 0L) {
        remaining -= skipped
      } else {
        val read = input.read(scratch, 0, minOf(remaining, scratch.size.toLong()).toInt())
        if (read < 0) return false
        remaining -= read
      }
    }
    return true
  }
}
