/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.domain.archive

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.Log
import app.infinity.mpvz.domain.media.model.Video
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.Inflater

data class ZipEntryMetadata(
  val durationMs: Long = 0L,
  val width: Int = 0,
  val height: Int = 0,
)

/**
 * Reads duration, resolution and a still frame for entries inside a ZIP, without extracting the
 * archive: stored entries are read straight from the file, deflated entries from a bounded
 * decompressed prefix (enough for the Matroska/MP4 header and the first keyframe).
 *
 * Results are cached on disk per entry so a playlist open pays the probe once.
 */
object ZipEntryMediaMetadata {
  private const val TAG = "ZipEntryMediaMetadata"
  private const val CACHE_DIRECTORY = "zip-entry-metadata"
  private const val CACHE_LIMIT = 400
  private const val CACHE_MAX_AGE_MS = 14L * 24L * 60L * 60L * 1000L
  private const val THUMBNAIL_WIDTH = 512
  private const val PREFIX_BYTES = 12L * 1024L * 1024L
  private const val INFLATE_CHUNK = 128 * 1024
  private const val LOCAL_HEADER_SIGNATURE = 0x04034b50
  private const val LOCAL_HEADER_LENGTH = 30
  private const val MISS_MARKER = "-"

  /** Cached duration/resolution for [video], without probing when nothing is cached yet. */
  fun metadata(
    context: Context,
    video: Video,
  ): ZipEntryMetadata? = readMetadata(cacheDirectory(context), cacheKey(video))

  /** The cached still frame for [video], decoded at its stored size. */
  fun thumbnail(
    context: Context,
    video: Video,
  ): Bitmap? {
    val file = File(cacheDirectory(context), "${cacheKey(video)}.jpg")
    if (!file.isFile || file.length() <= 0L) return null
    return runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
  }

  /**
   * Probes every entry that has no cached result yet, one archive channel open for the whole run.
   * Returned keys are entry paths as they appear in `archive://` playback URIs.
   */
  internal fun probeArchive(
    context: Context,
    archiveSource: String,
    videos: List<Video>,
  ): Map<String, ZipEntryMetadata> {
    if (videos.isEmpty()) return emptyMap()
    val directory = cacheDirectory(context)
    val results = LinkedHashMap<String, ZipEntryMetadata>()
    val pending = ArrayList<Pair<Video, String>>()
    videos.forEach { video ->
      val entryPath = ZipArchiveMedia.entryPathOf(video.path) ?: return@forEach
      val cached = readMetadata(directory, cacheKey(video))
      if (cached != null) {
        results[entryPath] = cached
      } else {
        pending += video to entryPath
      }
    }
    if (pending.isEmpty()) return results

    runCatching {
        val archive = ZipArchiveMedia.openArchiveChannel(context, archiveSource) ?: return@runCatching
        archive.use { channel ->
          val entries = ZipArchiveMedia.readCentralDirectory(channel.channel).associateBy { key(it.name) }
          pending.forEach { (video, entryPath) ->
            val entry = entries[key(entryPath)] ?: return@forEach
            val metadata = probeEntry(context, channel.channel, entry, directory, cacheKey(video))
            results[entryPath] = metadata
          }
        }
      }
      .onFailure { error -> Log.d(TAG, "ZIP metadata probe skipped: ${error.message}") }
    return results
  }

  private fun probeEntry(
    context: Context,
    channel: FileChannel,
    entry: ZipArchiveMedia.ArchiveEntry,
    directory: File,
    cacheKey: String,
  ): ZipEntryMetadata {
    val dataOffset = localDataOffset(channel, entry) ?: return recordMiss(directory, cacheKey)
    val storedLength = if (entry.size > 0L) entry.size else entry.compressedSize
    val source =
      when {
        entry.compressionMethod == 0 && storedLength > 0L ->
          ChannelMediaDataSource(channel, dataOffset, storedLength)
        entry.compressionMethod == 8 ->
          prefixFile(context, channel, dataOffset, entry.compressedSize)?.let { PrefixMediaDataSource(it) }
        else -> null
      } ?: return recordMiss(directory, cacheKey)

    val retriever = MediaMetadataRetriever()
    return try {
      source.use {
        retriever.setDataSource(it)
        val durationMs =
          retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        if (width > 0 && height > 0) {
          writeFrame(retriever, directory, cacheKey, durationMs, width, height)
        }
        if (durationMs <= 0L && (width <= 0 || height <= 0)) {
          recordMiss(directory, cacheKey)
        } else {
          val metadata = ZipEntryMetadata(durationMs.coerceAtLeast(0L), width, height)
          writeMetadata(directory, cacheKey, metadata)
          metadata
        }
      }
    } catch (error: Exception) {
      Log.d(TAG, "ZIP entry probe failed: ${error.message}")
      recordMiss(directory, cacheKey)
    } finally {
      runCatching { retriever.release() }
      source.close()
    }
  }

  private fun writeFrame(
    retriever: MediaMetadataRetriever,
    directory: File,
    cacheKey: String,
    durationMs: Long,
    width: Int,
    height: Int,
  ) {
    // A frame a tenth of the way in skips the fade-in most episodes start with.
    val timeUs = (durationMs.coerceAtLeast(0L) / 10L) * 1000L
    val targetHeight = (THUMBNAIL_WIDTH.toLong() * height / width).toInt().coerceIn(1, THUMBNAIL_WIDTH * 2)
    val frame =
      runCatching {
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            retriever.getScaledFrameAtTime(
              timeUs,
              MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
              THUMBNAIL_WIDTH,
              targetHeight,
            )
          } else {
            retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { bitmap ->
              Bitmap.createScaledBitmap(bitmap, THUMBNAIL_WIDTH, targetHeight, true)
            }
          }
        }
        .getOrNull() ?: return
    val file = File(directory, "$cacheKey.jpg")
    val temporary = File(directory, "$cacheKey.jpg.part")
    runCatching {
      temporary.outputStream().use { stream -> frame.compress(Bitmap.CompressFormat.JPEG, 82, stream) }
      if (!temporary.renameTo(file)) {
        file.delete()
        temporary.renameTo(file)
      }
    }.onFailure { error ->
      temporary.delete()
      Log.d(TAG, "ZIP thumbnail write failed: ${error.message}")
    }
    frame.recycle()
  }

  private fun localDataOffset(
    channel: FileChannel,
    entry: ZipArchiveMedia.ArchiveEntry,
  ): Long? {
    if (entry.localHeaderOffset < 0L) return null
    val header = ByteBuffer.allocate(LOCAL_HEADER_LENGTH).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    var position = entry.localHeaderOffset
    while (header.hasRemaining()) {
      val read = channel.read(header, position)
      if (read <= 0) return null
      position += read
    }
    header.flip()
    if (header.getInt(0) != LOCAL_HEADER_SIGNATURE) return null
    val nameLength = header.getShort(26).toInt() and 0xFFFF
    val extraLength = header.getShort(28).toInt() and 0xFFFF
    return entry.localHeaderOffset + LOCAL_HEADER_LENGTH + nameLength + extraLength
  }

  /**
   * Decompresses at most [PREFIX_BYTES] of a deflated entry into a scratch file. A truncated
   * prefix still carries the container header, which is where duration and the first keyframe live.
   */
  private fun prefixFile(
    context: Context,
    channel: FileChannel,
    dataOffset: Long,
    compressedSize: Long,
  ): File? {
    if (compressedSize <= 0L) return null
    val scratchDir = File(context.cacheDir, "$CACHE_DIRECTORY-scratch").apply { mkdirs() }
    val file = File.createTempFile("prefix", ".bin", scratchDir)
    val inflater = Inflater(true)
    return try {
      val input = ByteBuffer.allocate(INFLATE_CHUNK)
      val output = ByteArray(INFLATE_CHUNK)
      var written = 0L
      var consumed = 0L
      file.outputStream().use { stream ->
        while (written < PREFIX_BYTES && consumed < compressedSize) {
          input.clear()
          input.limit(minOf(INFLATE_CHUNK.toLong(), compressedSize - consumed).toInt())
          val read = channel.read(input, dataOffset + consumed)
          if (read <= 0) break
          consumed += read
          input.flip()
          inflater.setInput(input.array(), 0, read)
          while (!inflater.needsInput() && !inflater.finished() && written < PREFIX_BYTES) {
            val produced = inflater.inflate(output)
            if (produced <= 0) break
            stream.write(output, 0, produced)
            written += produced
          }
          if (inflater.finished()) break
        }
      }
      if (written > 0L) file else file.delete().let { null }
    } catch (error: Exception) {
      file.delete()
      Log.d(TAG, "ZIP prefix read failed: ${error.message}")
      null
    } finally {
      inflater.end()
      scratchDir.listFiles()?.forEach { stale ->
        if (stale != file && System.currentTimeMillis() - stale.lastModified() > 60L * 60L * 1000L) stale.delete()
      }
    }
  }

  private fun cacheDirectory(context: Context): File =
    File(context.cacheDir, CACHE_DIRECTORY).apply { mkdirs() }

  private fun cacheKey(video: Video): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val identity = "${video.path}\u0000${video.size}\u0000${video.dateModified}"
    digest.update(identity.toByteArray(Charsets.UTF_8))
    return digest.digest().joinToString("") { byte -> String.format(Locale.ROOT, "%02x", byte) }.take(32)
  }

  private fun readMetadata(
    directory: File,
    cacheKey: String,
  ): ZipEntryMetadata? {
    val file = File(directory, "$cacheKey.meta")
    if (!file.isFile) return null
    val text = runCatching { file.readText().trim() }.getOrNull() ?: return null
    if (text == MISS_MARKER) return ZipEntryMetadata()
    val parts = text.split('|')
    return ZipEntryMetadata(
      durationMs = parts.getOrNull(0)?.toLongOrNull() ?: 0L,
      width = parts.getOrNull(1)?.toIntOrNull() ?: 0,
      height = parts.getOrNull(2)?.toIntOrNull() ?: 0,
    )
  }

  private fun writeMetadata(
    directory: File,
    cacheKey: String,
    metadata: ZipEntryMetadata,
  ) {
    pruneCache(directory)
    runCatching {
      File(directory, "$cacheKey.meta")
        .writeText("${metadata.durationMs}|${metadata.width}|${metadata.height}")
    }
  }

  private fun recordMiss(
    directory: File,
    cacheKey: String,
  ): ZipEntryMetadata {
    pruneCache(directory)
    runCatching { File(directory, "$cacheKey.meta").writeText(MISS_MARKER) }
    return ZipEntryMetadata()
  }

  private fun pruneCache(directory: File) {
    val files = directory.listFiles() ?: return
    val cutoff = System.currentTimeMillis() - CACHE_MAX_AGE_MS
    files
      .sortedByDescending { it.lastModified() }
      .forEachIndexed { index, file ->
        if (file.lastModified() < cutoff || index >= CACHE_LIMIT * 2) file.delete()
      }
  }

  private fun key(name: String): String = name.replace('\\', '/').trimStart('/').lowercase(Locale.ROOT)

  /** Random-access reads of one stored entry at [offset] inside the archive channel. */
  private class ChannelMediaDataSource(
    private val channel: FileChannel,
    private val offset: Long,
    private val length: Long,
  ) : MediaDataSource() {
    override fun readAt(
      position: Long,
      buffer: ByteArray,
      bufferOffset: Int,
      size: Int,
    ): Int {
      if (position >= length) return -1
      val wanted = minOf(size.toLong(), length - position).toInt()
      if (wanted <= 0) return -1
      val target = ByteBuffer.wrap(buffer, bufferOffset, wanted)
      var read = 0
      while (target.hasRemaining()) {
        val count = channel.read(target, offset + position + read)
        if (count <= 0) break
        read += count
      }
      return if (read == 0) -1 else read
    }

    override fun getSize(): Long = length

    override fun close() = Unit
  }

  /** Sequential reads of a decompressed prefix file. */
  private class PrefixMediaDataSource(
    private val file: File,
  ) : MediaDataSource() {
    private val handle = java.io.RandomAccessFile(file, "r")
    private val length = file.length()

    override fun readAt(
      position: Long,
      buffer: ByteArray,
      bufferOffset: Int,
      size: Int,
    ): Int {
      if (position >= length) return -1
      val wanted = minOf(size.toLong(), length - position).toInt()
      if (wanted <= 0) return -1
      handle.seek(position)
      return handle.read(buffer, bufferOffset, wanted).takeIf { it > 0 } ?: -1
    }

    override fun getSize(): Long = length

    @Throws(IOException::class)
    override fun close() {
      runCatching { handle.close() }
      file.delete()
    }
  }
}
