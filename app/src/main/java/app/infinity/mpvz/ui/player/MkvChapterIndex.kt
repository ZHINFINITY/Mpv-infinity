/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import java.io.File
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap

internal data class MkvChapterEntry(val title: String, val startSeconds: Float)

internal interface MkvByteSource {
  val length: Long

  /** Returns only the bytes actually available at [offset]; never pads with zeros. */
  fun read(offset: Long, size: Int): ByteArray
}

/**
 * On-device EBML/Matroska chapter reader for the Native engine. Media3 does not surface Matroska
 * `Chapters` as metadata, so mpv had chapters (and chapter-based skip markers) while Native did not.
 * Only element headers are inspected; clusters are skipped by seeking past them.
 */
internal object MkvChapterParser {
  private const val EBML_ID = 0x1A45DFA3L
  private const val SEGMENT_ID = 0x18538067L
  private const val CHAPTERS_ID = 0x1043A770L
  private const val EDITION_ENTRY_ID = 0x45B9L
  private const val EDITION_FLAG_DEFAULT_ID = 0x45DBL
  private const val CHAPTER_ATOM_ID = 0xB6L
  private const val CHAPTER_TIME_START_ID = 0x91L
  private const val CHAPTER_DISPLAY_ID = 0x80L
  private const val CHAPTER_SEGMENT_UUID_ID = 0x6E67L
  private const val CHAP_STRING_ID = 0x85L
  private const val UNKNOWN_SIZE = -1L
  private const val MAX_CHAPTERS = 1000

  fun parse(source: MkvByteSource): List<MkvChapterEntry> {
    val cursor = Cursor(source)
    var topLevelGuard = 0
    while (cursor.pos < source.length && topLevelGuard++ < 16) {
      val id = cursor.readId() ?: return emptyList()
      val size = cursor.readSize() ?: return emptyList()
      if (id == EBML_ID) {
        if (size == UNKNOWN_SIZE) return emptyList()
        cursor.pos += size
        continue
      }
      if (id == SEGMENT_ID) {
        val segmentEnd =
          if (size == UNKNOWN_SIZE) source.length else minOf(cursor.pos + size, source.length)
        return parseSegment(cursor, segmentEnd)
      }
      return emptyList()
    }
    return emptyList()
  }

  private fun parseSegment(cursor: Cursor, end: Long): List<MkvChapterEntry> {
    while (cursor.pos < end) {
      val id = cursor.readId() ?: break
      val size = cursor.readSize() ?: break
      if (size == UNKNOWN_SIZE) break
      val bodyStart = cursor.pos
      val bodyEnd = minOf(bodyStart + size, end)
      if (id == CHAPTERS_ID) {
        val chapters = ArrayList<MkvChapterEntry>()
        collectChapters(cursor, bodyStart, bodyEnd, chapters)
        return chapters.sortedBy { it.startSeconds }
      }
      cursor.pos = bodyEnd
    }
    return emptyList()
  }

  /**
   * Editions are mutually exclusive views of the same timeline, so only one is published: the
   * edition whose flags mark it default, else the first (deterministic) edition.
   */
  private fun collectChapters(
    cursor: Cursor,
    start: Long,
    end: Long,
    out: MutableList<MkvChapterEntry>,
  ) {
    var defaultEdition: List<MkvChapterEntry>? = null
    var firstEdition: List<MkvChapterEntry>? = null
    cursor.pos = start
    while (cursor.pos < end) {
      val id = cursor.readId() ?: break
      val size = cursor.readSize() ?: break
      if (size == UNKNOWN_SIZE) break
      val bodyStart = cursor.pos
      val bodyEnd = minOf(bodyStart + size, end)
      if (id == EDITION_ENTRY_ID) {
        val edition = parseEdition(cursor, bodyStart, bodyEnd)
        // Ordered editions link to chapters in another segment; publishing their linked
        // timestamps as chapters of this file would point at the wrong positions.
        if (!edition.third) {
          if (firstEdition == null) firstEdition = edition.first
          if (defaultEdition == null && edition.second) defaultEdition = edition.first
        }
      }
      cursor.pos = bodyEnd
    }
    out += (defaultEdition ?: firstEdition).orEmpty()
  }

  /**
   * Returns the edition's chapters, whether its flags mark it as the default edition, and whether
   * any of its chapters are linked to another segment (ordered chapters).
   */
  private fun parseEdition(
    cursor: Cursor,
    start: Long,
    end: Long,
  ): Triple<List<MkvChapterEntry>, Boolean, Boolean> {
    val entries = ArrayList<MkvChapterEntry>()
    var isDefault = false
    var linked = false
    cursor.pos = start
    while (cursor.pos < end) {
      val id = cursor.readId() ?: break
      val size = cursor.readSize() ?: break
      if (size == UNKNOWN_SIZE) break
      val bodyStart = cursor.pos
      val bodyEnd = minOf(bodyStart + size, end)
      when (id) {
        CHAPTER_ATOM_ID -> if (parseAtom(cursor, bodyStart, bodyEnd, entries)) linked = true
        EDITION_FLAG_DEFAULT_ID -> isDefault = (cursor.readUnsigned(bodyStart, bodyEnd) ?: 0L) and 1L == 1L
        else -> Unit
      }
      cursor.pos = bodyEnd
    }
    return Triple(entries, isDefault, linked)
  }

  /** Returns true when this chapter or any nested chapter links to another segment. */
  private fun parseAtom(
    cursor: Cursor,
    start: Long,
    end: Long,
    out: MutableList<MkvChapterEntry>,
  ): Boolean {
    cursor.pos = start
    var title = ""
    var startNs: Long? = null
    var linked = false
    val nested = ArrayList<Pair<Long, Long>>()
    while (cursor.pos < end) {
      val id = cursor.readId() ?: break
      val size = cursor.readSize() ?: break
      if (size == UNKNOWN_SIZE) break
      val bodyStart = cursor.pos
      val bodyEnd = minOf(bodyStart + size, end)
      when (id) {
        CHAPTER_TIME_START_ID -> startNs = cursor.readUnsigned(bodyStart, bodyEnd)
        CHAPTER_DISPLAY_ID -> {
          val text = readDisplayString(cursor, bodyStart, bodyEnd)
          if (title.isBlank() && text.isNotBlank()) title = text
        }
        CHAPTER_SEGMENT_UUID_ID -> linked = true
        CHAPTER_ATOM_ID -> nested += bodyStart to bodyEnd
        else -> Unit
      }
      cursor.pos = bodyEnd
    }
    // A truncated ChapterTimeStart (payload past the readable buffer) yields no chapter at all
    // rather than a zero-second entry.
    if (startNs != null && out.size < MAX_CHAPTERS) {
      out += MkvChapterEntry(title.trim(), (startNs / 1_000_000_000.0).toFloat())
    }
    for ((nestedStart, nestedEnd) in nested) {
      if (parseAtom(cursor, nestedStart, nestedEnd, out)) linked = true
    }
    return linked
  }

  private fun readDisplayString(cursor: Cursor, start: Long, end: Long): String {
    var position = start
    while (position < end) {
      cursor.pos = position
      val id = cursor.readId() ?: break
      val size = cursor.readSize() ?: break
      if (size == UNKNOWN_SIZE) break
      val bodyStart = cursor.pos
      val bodyEnd = minOf(bodyStart + size, end)
      if (id == CHAP_STRING_ID) return cursor.readString(bodyStart, bodyEnd)
      position = bodyEnd
    }
    return ""
  }

  private class Cursor(private val source: MkvByteSource) {
    var pos: Long = 0L

    fun readId(): Long? {
      val head = readByte(pos) ?: return null
      val length = elementLength(head)
      if (length < 0 || pos + length > source.length) return null
      var value = head.toLong() and 0xFF
      for (i in 1 until length) {
        val next = readByte(pos + i) ?: return null
        value = (value shl 8) or (next.toLong() and 0xFF)
      }
      pos += length
      return value
    }

    fun readSize(): Long? {
      val head = readByte(pos) ?: return null
      val length = elementLength(head)
      if (length < 0 || pos + length > source.length) return null
      val mask = (1 shl (8 - length)) - 1
      var value = (head.toInt() and mask).toLong()
      var unknown = value == mask.toLong()
      for (i in 1 until length) {
        val next = readByte(pos + i) ?: return null
        value = (value shl 8) or (next.toLong() and 0xFF)
        if (next != 0xFF.toByte()) unknown = false
      }
      pos += length
      return if (unknown) UNKNOWN_SIZE else value
    }

    /** Rejects incomplete numeric payloads instead of decoding the clipped bytes as a value. */
    fun readUnsigned(start: Long, end: Long): Long? {
      if (start < 0 || end > source.length || end - start > 8) return null
      val count = (end - start).toInt()
      val bytes = source.read(start, count)
      if (bytes.size < count) return null
      var value = 0L
      for (b in bytes) value = (value shl 8) or (b.toLong() and 0xFF)
      return value
    }

    fun readString(start: Long, end: Long): String {
      val count = (end - start).coerceIn(0L, 4096L).toInt()
      val bytes = source.read(start, count)
      return String(bytes, Charsets.UTF_8).trimEnd('\u0000', ' ', '\n', '\r')
    }

    private fun readByte(offset: Long): Byte? {
      val bytes = source.read(offset, 1)
      return bytes.firstOrNull()
    }

    private fun elementLength(firstByte: Byte): Int {
      val b = firstByte.toInt() and 0xFF
      if (b == 0) return -1
      var length = 1
      var mask = 0x80
      while (length <= 8 && (b and mask) == 0) {
        mask = mask shr 1
        length++
      }
      return if (length <= 8) length else -1
    }
  }
}

internal object MkvChapterIndex {
  /** Prefix read from content streams (no random access); chapters live before clusters in practice. */
  internal const val CONTENT_SCAN_LIMIT = 24L * 1024 * 1024

  private data class CacheKey(val path: String, val lastModified: Long, val length: Long)

  private val cache = ConcurrentHashMap<CacheKey, List<MkvChapterEntry>>()

  private class BufferSource(private val buffer: ByteArray) : MkvByteSource {
    override val length: Long = buffer.size.toLong()

    override fun read(offset: Long, size: Int): ByteArray {
      if (offset < 0 || size <= 0 || offset >= buffer.size) return ByteArray(0)
      val start = offset.toInt()
      val count = minOf(size, buffer.size - start)
      return buffer.copyOfRange(start, start + count)
    }
  }

  fun scanContent(prefix: ByteArray): List<MkvChapterEntry> = MkvChapterParser.parse(BufferSource(prefix))

  /**
   * Scans a seekable content file descriptor so chapters after the first clusters are still found.
   * Returns null when the descriptor cannot seek (for example a pipe-backed document provider) so
   * callers can fall back to [scanContent] with a bounded prefix.
   */
  fun scan(descriptor: FileDescriptor): List<MkvChapterEntry>? {
    val channel = FileInputStream(descriptor).channel
    val length = runCatching { channel.size() }.getOrNull()?.takeIf { it > 0L } ?: return null
    runCatching { channel.read(ByteBuffer.allocate(1), 0L) }.getOrElse { return null }
    val source =
      object : MkvByteSource {
        override val length: Long = length

        override fun read(offset: Long, size: Int): ByteArray {
          if (offset < 0 || offset >= length || size <= 0) return ByteArray(0)
          val count = minOf(size.toLong(), length - offset).toInt()
          val buffer = ByteArray(count)
          val target = ByteBuffer.wrap(buffer)
          var total = 0
          while (target.hasRemaining()) {
            val chunk =
              runCatching { synchronized(channel) { channel.read(target, offset + total) } }.getOrNull() ?: break
            if (chunk <= 0) break
            total += chunk
          }
          return if (total == count) buffer else buffer.copyOf(total)
        }
      }
    return runCatching { MkvChapterParser.parse(source) }.getOrNull()
  }

  fun scan(path: String): List<MkvChapterEntry> {
    val file = File(path)
    val key =
      CacheKey(
        path,
        runCatching { file.lastModified() }.getOrDefault(0L),
        runCatching { file.length() }.getOrDefault(0L),
      )
    cache[key]?.let { return it }
    val result =
      runCatching {
        RandomAccessFile(path, "r").use { randomAccess ->
          val source =
            object : MkvByteSource {
              override val length: Long = randomAccess.length()

              override fun read(offset: Long, size: Int): ByteArray {
                if (offset < 0 || offset >= length || size <= 0) return ByteArray(0)
                val count = minOf(size.toLong(), length - offset).toInt()
                val buffer = ByteArray(count)
                randomAccess.seek(offset)
                var read = 0
                while (read < count) {
                  val chunk = randomAccess.read(buffer, read, count - read)
                  if (chunk <= 0) break
                  read += chunk
                }
                return if (read == count) buffer else buffer.copyOf(read)
              }
            }
          MkvChapterParser.parse(source)
        }
      }
    // Failures stay uncached so a transient read error is retryable; a successful (possibly
    // empty) parse is cached under the file's identity, so replacing the file invalidates it.
    if (result.isSuccess) {
      val entries = result.getOrDefault(emptyList())
      cache[key] = entries
      return entries
    }
    return emptyList()
  }
}
