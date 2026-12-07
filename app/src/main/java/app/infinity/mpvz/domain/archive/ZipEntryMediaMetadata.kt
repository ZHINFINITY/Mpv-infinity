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
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.Log
import app.infinity.mpvz.domain.media.model.Video
import java.io.File
import java.io.RandomAccessFile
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
 * Reads duration, resolution and a still frame for entries inside a ZIP without extracting the
 * whole episode: the first [PREFIX_BYTES] of the entry are written to a scratch file (a plain
 * container header for Matroska lives there, and so does the opening keyframe) and handed to
 * [MediaMetadataRetriever] by path, which is the reliable route on every shipped extractor.
 *
 * Results are cached on disk per entry, so a playlist open pays the probe once.
 */
object ZipEntryMediaMetadata {
  private const val TAG = "ZipEntryMediaMetadata"
  private const val CACHE_DIRECTORY = "zip-entry-metadata"
  private const val SCRATCH_DIRECTORY = "zip-entry-scratch"
  private const val CACHE_LIMIT = 400
  private const val CACHE_MAX_AGE_MS = 14L * 24L * 60L * 60L * 1000L
  private const val THUMBNAIL_WIDTH = 512
  private const val PREFIX_BYTES = 32L * 1024L * 1024L
  private const val INFLATE_CHUNK = 128 * 1024
  private const val COPY_CHUNK = 128 * 1024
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
   * Probes every entry that has no cached result yet, keeping one archive channel open for the run.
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
    val prefix = prefixFile(context, channel, entry, dataOffset) ?: return recordMiss(directory, cacheKey)
    val retriever = MediaMetadataRetriever()
    return try {
      retriever.setDataSource(prefix.absolutePath)
      val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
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
    } catch (error: Exception) {
      Log.d(TAG, "ZIP entry probe failed: ${error.message}")
      recordMiss(directory, cacheKey)
    } finally {
      runCatching { retriever.release() }
      prefix.delete()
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
    val targetHeight = (THUMBNAIL_WIDTH.toLong() * height / width).toInt().coerceIn(1, THUMBNAIL_WIDTH * 2)
    // A frame a tenth of the way in skips the fade-in most episodes start with; a truncated
    // prefix may not reach it, so the opening keyframe is the fallback.
    val frame =
      frameAt(retriever, (durationMs.coerceAtLeast(0L) / 10L) * 1000L, targetHeight)
        ?: frameAt(retriever, 0L, targetHeight)
        ?: return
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

  private fun frameAt(
    retriever: MediaMetadataRetriever,
    timeUs: Long,
    targetHeight: Int,
  ): Bitmap? =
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
      .getOrNull()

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
   * Writes at most [PREFIX_BYTES] of the entry to a scratch file: a straight copy for a stored
   * entry, an inflate for a deflated one.
   */
  private fun prefixFile(
    context: Context,
    channel: FileChannel,
    entry: ZipArchiveMedia.ArchiveEntry,
    dataOffset: Long,
  ): File? {
    val scratchDir = File(context.cacheDir, SCRATCH_DIRECTORY).apply { mkdirs() }
    scratchDir.listFiles()?.forEach { stale ->
      if (System.currentTimeMillis() - stale.lastModified() > 60L * 60L * 1000L) stale.delete()
    }
    val file = File.createTempFile("entry", ".bin", scratchDir)
    return when (entry.compressionMethod) {
      0 -> copyPrefix(channel, dataOffset, entry.size, file)
      8 -> inflatePrefix(channel, dataOffset, entry.compressedSize, file)
      else -> null
    }
  }

  private fun copyPrefix(
    channel: FileChannel,
    dataOffset: Long,
    length: Long,
    file: File,
  ): File? {
    if (length <= 0L) return null
    val limit = minOf(length, PREFIX_BYTES)
    val buffer = ByteBuffer.allocate(COPY_CHUNK)
    var written = 0L
    return try {
      file.outputStream().use { stream ->
        while (written < limit) {
          buffer.clear()
          buffer.limit(minOf(COPY_CHUNK.toLong(), limit - written).toInt())
          val read = channel.read(buffer, dataOffset + written)
          if (read <= 0) break
          stream.write(buffer.array(), 0, read)
          written += read
        }
      }
      if (written > 0L) file else null
    } catch (error: Exception) {
      Log.d(TAG, "ZIP prefix copy failed: ${error.message}")
      null
    } finally {
      if (written <= 0L) file.delete()
    }
  }

  private fun inflatePrefix(
    channel: FileChannel,
    dataOffset: Long,
    compressedSize: Long,
    file: File,
  ): File? {
    if (compressedSize <= 0L) return null
    val inflater = Inflater(true)
    var written = 0L
    return try {
      val input = ByteBuffer.allocate(INFLATE_CHUNK)
      val output = ByteArray(INFLATE_CHUNK)
      var consumed = 0L
      file.outputStream().use { stream ->
        while (written < PREFIX_BYTES && consumed < compressedSize) {
          input.clear()
          input.limit(minOf(INFLATE_CHUNK.toLong(), compressedSize - consumed).toInt())
          val read = channel.read(input, dataOffset + consumed)
          if (read <= 0) break
          consumed += read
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
      if (written > 0L) file else null
    } catch (error: Exception) {
      Log.d(TAG, "ZIP prefix read failed: ${error.message}")
      null
    } finally {
      inflater.end()
      if (written <= 0L) file.delete()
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
}
