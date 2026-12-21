/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */
package app.infinity.mpvz.ui.player.screenshot

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Losslessly re-deflates the IDAT stream of a PNG file off-thread at the requested zlib
 * [compressionLevel] (0..9). Preserves bit depth (8-bit and 16-bit), scanline filters, and all
 * ancillary/color metadata chunks (IHDR, iCCP, cICP, sRGB, gAMA, cHRM, pHYs, etc.) verbatim
 * while streaming with bounded memory.
 */
internal object PngRecompressor {
  private val PNG_SIGNATURE =
    byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
  private val TYPE_IDAT = byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), 'A'.code.toByte(), 'T'.code.toByte())
  private val TYPE_IEND = byteArrayOf('I'.code.toByte(), 'E'.code.toByte(), 'N'.code.toByte(), 'D'.code.toByte())

  private const val IO_BUFFER_BYTES = 32 * 1024
  private const val IDAT_CHUNK_BYTES = 64 * 1024

  fun recompress(
    source: File,
    destination: File,
    compressionLevel: Int,
  ): Boolean {
    val level = compressionLevel.coerceIn(0, 9)
    val inflater = Inflater()
    val deflater = Deflater(level)
    try {
      DataInputStream(BufferedInputStream(source.inputStream(), IO_BUFFER_BYTES)).use { input ->
        val signature = ByteArray(PNG_SIGNATURE.size)
        input.readFully(signature)
        if (!signature.contentEquals(PNG_SIGNATURE)) return false

        DataOutputStream(BufferedOutputStream(destination.outputStream(), IO_BUFFER_BYTES)).use { output ->
          output.write(PNG_SIGNATURE)

          val ioBuf = ByteArray(IO_BUFFER_BYTES)
          val inflateBuf = ByteArray(IO_BUFFER_BYTES)
          val deflateBuf = ByteArray(IDAT_CHUNK_BYTES)
          val idatOutBuf = ByteArray(IDAT_CHUNK_BYTES)
          var idatOutLen = 0
          val crc = CRC32()

          fun flushIdatChunk() {
            if (idatOutLen <= 0) return
            crc.reset()
            crc.update(TYPE_IDAT)
            crc.update(idatOutBuf, 0, idatOutLen)
            output.writeInt(idatOutLen)
            output.write(TYPE_IDAT)
            output.write(idatOutBuf, 0, idatOutLen)
            output.writeInt(crc.value.toInt())
            idatOutLen = 0
          }

          fun appendDeflatedBytes(bytes: ByteArray, count: Int) {
            var offset = 0
            while (offset < count) {
              val space = idatOutBuf.size - idatOutLen
              val toCopy = minOf(space, count - offset)
              System.arraycopy(bytes, offset, idatOutBuf, idatOutLen, toCopy)
              idatOutLen += toCopy
              offset += toCopy
              if (idatOutLen == idatOutBuf.size) flushIdatChunk()
            }
          }

          fun drainDeflater() {
            while (true) {
              val produced = deflater.deflate(deflateBuf, 0, deflateBuf.size)
              if (produced <= 0) break
              appendDeflatedBytes(deflateBuf, produced)
            }
          }

          fun pumpInflater(): Boolean {
            while (!inflater.finished()) {
              val inflated = inflater.inflate(inflateBuf, 0, inflateBuf.size)
              if (inflated > 0) {
                deflater.setInput(inflateBuf, 0, inflated)
                drainDeflater()
              } else {
                if (inflater.needsInput()) break
                if (inflater.needsDictionary()) return false
              }
            }
            return true
          }

          var inIdatSequence = false
          var idatSeen = false
          var idatFinished = false
          var iendSeen = false

          fun finishIdatStream(): Boolean {
            if (!pumpInflater()) return false
            if (!inflater.finished()) return false
            deflater.finish()
            while (!deflater.finished()) {
              val produced = deflater.deflate(deflateBuf, 0, deflateBuf.size)
              if (produced <= 0) break
              appendDeflatedBytes(deflateBuf, produced)
            }
            if (!deflater.finished()) return false
            flushIdatChunk()
            idatFinished = true
            inIdatSequence = false
            return true
          }

          val typeBytes = ByteArray(4)
          val inputChunkCrc = CRC32()
          while (true) {
            val length =
              try {
                input.readInt()
              } catch (_: EOFException) {
                break
              }
            if (length < 0) return false
            input.readFully(typeBytes)

            if (typeBytes.contentEquals(TYPE_IDAT)) {
              if (idatFinished) return false
              idatSeen = true
              inIdatSequence = true
              inputChunkCrc.reset()
              inputChunkCrc.update(typeBytes)
              var remaining = length
              while (remaining > 0) {
                val toRead = minOf(remaining, ioBuf.size)
                input.readFully(ioBuf, 0, toRead)
                inputChunkCrc.update(ioBuf, 0, toRead)
                if (!inflater.finished()) {
                  inflater.setInput(ioBuf, 0, toRead)
                  if (!pumpInflater()) return false
                }
                remaining -= toRead
              }
              val expectedCrc = input.readInt()
              if (inputChunkCrc.value.toInt() != expectedCrc) return false
            } else {
              if (inIdatSequence && !finishIdatStream()) return false
              output.writeInt(length)
              output.write(typeBytes)
              var remaining = length
              while (remaining > 0) {
                val toRead = minOf(remaining, ioBuf.size)
                input.readFully(ioBuf, 0, toRead)
                output.write(ioBuf, 0, toRead)
                remaining -= toRead
              }
              val chunkCrc = input.readInt()
              output.writeInt(chunkCrc)
              if (typeBytes.contentEquals(TYPE_IEND)) {
                iendSeen = true
                break
              }
            }
          }

          if (!idatSeen || !idatFinished || !iendSeen) return false
          output.flush()
          return true
        }
      }
    } catch (_: DataFormatException) {
      return false
    } catch (_: EOFException) {
      return false
    } finally {
      inflater.end()
      deflater.end()
    }
  }
}
