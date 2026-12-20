/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.utils.media

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import app.infinity.mpvz.domain.lyrics.Lyrics
import app.infinity.mpvz.domain.lyrics.LyricsSourceType
import app.infinity.mpvz.ui.player.PlaybackSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal fun isRemoteHttpMediaPath(mediaPath: String): Boolean {
  val schemeSeparator = mediaPath.indexOf(':')
  if (schemeSeparator <= 0) return false

  val scheme = mediaPath.substring(0, schemeSeparator)
  return scheme.equals("http", ignoreCase = true) || scheme.equals("https", ignoreCase = true)
}

internal fun isEphemeralFdMediaPath(mediaPath: String): Boolean {
  val schemeSeparator = mediaPath.indexOf(':')
  if (schemeSeparator <= 0) return false

  val scheme = mediaPath.substring(0, schemeSeparator)
  return scheme.equals("fd", ignoreCase = true) || scheme.equals("fdclose", ignoreCase = true)
}

private fun durableLyricsCandidate(candidate: String?): String? {
  val value = candidate ?: return null
  // Absolute filesystem paths are valid filenames even when they end in whitespace.
  if (value.startsWith("/")) return value
  return value.trim().takeIf(String::isNotEmpty)
}

internal fun selectDurableLyricsMediaPath(vararg candidates: String?): String? =
  candidates
    .asSequence()
    .mapNotNull(::durableLyricsCandidate)
    .firstOrNull { !isEphemeralFdMediaPath(it) }

private fun percentDecodeUtf8(input: String): String {
  if ('%' !in input) return input
  val bytes = java.io.ByteArrayOutputStream(input.length)
  var index = 0
  while (index < input.length) {
    val ch = input[index]
    if (ch == '%' && index + 2 < input.length) {
      val hi = Character.digit(input[index + 1], 16)
      val lo = Character.digit(input[index + 2], 16)
      if (hi >= 0 && lo >= 0) {
        bytes.write((hi shl 4) or lo)
        index += 3
        continue
      }
    }
    bytes.write(ch.toString().toByteArray(Charsets.UTF_8))
    index++
  }
  return bytes.toString(Charsets.UTF_8.name())
}

private fun normalizeLyricsComparisonPath(path: String): String {
  if (path.startsWith("/")) return path
  val trimmed = path.trim()
  if (!trimmed.startsWith("file://", ignoreCase = true)) return trimmed
  val afterScheme = trimmed.substring(7)
  val localPath =
    if (afterScheme.startsWith("localhost/", ignoreCase = true)) {
      afterScheme.substring(9)
    } else {
      afterScheme
    }
  return percentDecodeUtf8(localPath)
}

private fun isLocalFileMediaPath(path: String): Boolean {
  val trimmed = path.trim()
  return trimmed.startsWith("/") || trimmed.startsWith("file://", ignoreCase = true)
}

internal fun extractLocalFilesystemPath(mediaPath: String): String? {
  if (mediaPath.startsWith("/")) return mediaPath
  val trimmed = mediaPath.trim()
  if (trimmed.startsWith("/")) return trimmed
  if (trimmed.startsWith("file://", ignoreCase = true)) {
    return normalizeLyricsComparisonPath(trimmed).takeIf { it.startsWith("/") }
  }
  return null
}

internal fun isLoadedMediaPathMatchingPlaybackItem(
  rawPath: String,
  loadedPlayableUri: String?,
  itemPlayableUri: String?,
  itemOriginalUri: String?,
  itemFavoritePath: String?,
): Boolean {
  val rawCandidate = durableLyricsCandidate(rawPath) ?: return false
  val normalizedRaw = normalizeLyricsComparisonPath(rawCandidate)
  return sequenceOf(loadedPlayableUri, itemPlayableUri, itemOriginalUri, itemFavoritePath)
    .mapNotNull(::durableLyricsCandidate)
    .any { candidate ->
      candidate == rawCandidate || normalizeLyricsComparisonPath(candidate) == normalizedRaw
    }
}

internal fun selectDurableLyricsMediaPathForLoadedTrack(
  rawPath: String,
  loadedPlayableUri: String?,
  itemPlayableUri: String?,
  itemOriginalUri: String?,
  itemFavoritePath: String?,
): String {
  val matchesLoadedItem =
    isLoadedMediaPathMatchingPlaybackItem(
      rawPath = rawPath,
      loadedPlayableUri = loadedPlayableUri,
      itemPlayableUri = itemPlayableUri,
      itemOriginalUri = itemOriginalUri,
      itemFavoritePath = itemFavoritePath,
    )
  if (!matchesLoadedItem) return rawPath

  val trimmedRaw = rawPath.trim()
  val preferredFavorite =
    durableLyricsCandidate(itemFavoritePath)
      ?.takeIf { candidate ->
        !isEphemeralFdMediaPath(candidate) &&
          (!isLocalFileMediaPath(trimmedRaw) || isLocalFileMediaPath(candidate))
      }
  if (preferredFavorite != null) return preferredFavorite

  // Preserve readable local filesystem paths (e.g. SAF audiobooks resolved by openContentFd
  // to a real local path) so findLocalLrcFile can probe adjacent .lrc sidecar files.
  if (!isEphemeralFdMediaPath(trimmedRaw)) return rawPath

  return selectDurableLyricsMediaPath(itemOriginalUri, itemPlayableUri, rawPath) ?: rawPath
}

object EmbeddedLyricsExtractor {
  private const val TAG = "EmbeddedLyricsExtractor"

  suspend fun extractEmbeddedLyrics(
    context: Context,
    mediaPath: String?,
    isRequestCurrent: () -> Boolean = { true },
  ): Lyrics? = withContext(Dispatchers.IO) {
    if (mediaPath.isNullOrBlank() || !isRequestCurrent()) return@withContext null

    // 1. Try reading local .lrc file next to audio file first
    val localLrcLyrics = findLocalLrcFile(mediaPath)
    if (localLrcLyrics != null && localLrcLyrics.isValid()) {
      Log.d(TAG, "Found local .lrc file for: $mediaPath")
      return@withContext localLrcLyrics
    }

    if (!isRequestCurrent()) return@withContext null

    // 2. Try MPV tag properties for embedded lyrics only while MPV still holds this track
    val mpvLyrics = findLyricsInMpvMetadata(isRequestCurrent)
    if (mpvLyrics != null && isRequestCurrent()) {
      val parsed = LyricsUtils.parseLyrics(mpvLyrics, sourceType = LyricsSourceType.EMBEDDED)
      if (parsed.isValid() && isRequestCurrent()) {
        Log.d(TAG, "Extracted embedded lyrics via MPV metadata tags")
        return@withContext parsed
      }
    }

    if (!isRequestCurrent()) return@withContext null

    // MPV metadata has already been checked. Avoid opening remote media or single-use
    // libmpv fd/fdclose descriptors with File/MediaMetadataRetriever during playback.
    if (isRemoteHttpMediaPath(mediaPath) || isEphemeralFdMediaPath(mediaPath)) {
      Log.d(TAG, "Skipping embedded file probing for non-file media source")
      return@withContext null
    }

    // 3. Fallback: Direct ID3v2 parser from media file / content stream
    val id3Lyrics = findLyricsDirectlyFromMedia(context, mediaPath)
    if (id3Lyrics != null) {
      val parsed = LyricsUtils.parseLyrics(id3Lyrics, sourceType = LyricsSourceType.EMBEDDED)
      if (parsed.isValid()) {
        Log.d(TAG, "Extracted embedded lyrics via direct ID3 stream parser")
        return@withContext parsed
      }
    }

    if (!isRequestCurrent()) return@withContext null

    // 4. Fallback to MediaMetadataRetriever (for supported platforms)
    var retriever: MediaMetadataRetriever? = null
    try {
      val activeRetriever = MediaMetadataRetriever()
      retriever = activeRetriever
      val cleanPath = extractLocalFilesystemPath(mediaPath)

      if (cleanPath != null) {
        activeRetriever.setDataSource(cleanPath)
      } else {
        val uri = Uri.parse(mediaPath)
        val pfd = runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
        if (pfd != null) {
          pfd.use { activeRetriever.setDataSource(it.fileDescriptor) }
        } else {
          activeRetriever.setDataSource(context, uri)
        }
      }

      // Key 1000 represents METADATA_KEY_LYRICS in vendor MediaMetadataRetriever extensions
      val rawLyrics = activeRetriever.extractMetadata(1000)

      if (!rawLyrics.isNullOrBlank()) {
        val parsed = LyricsUtils.parseLyrics(rawLyrics, sourceType = LyricsSourceType.EMBEDDED)
        if (parsed.isValid()) {
          Log.d(TAG, "Extracted embedded lyrics via MediaMetadataRetriever")
          return@withContext parsed
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.d(TAG, "MediaMetadataRetriever lyrics extraction failed: ${e.message}")
    } finally {
      runCatching { retriever?.release() }
    }

    null
  }

  private fun findLyricsInMpvMetadata(isMpvTrackCurrent: () -> Boolean): String? =
    extractMpvMetadataLyrics(
      isMpvTrackCurrent = isMpvTrackCurrent,
      getMetadataCount = { PlaybackSession.getPropertyInt("metadata/list/count") },
      getMetadataKey = { index -> PlaybackSession.getPropertyString("metadata/list/$index/key") },
      getMetadataValue = { index -> PlaybackSession.getPropertyString("metadata/list/$index/value") },
      getMetadataByKey = { key -> PlaybackSession.getPropertyString("metadata/by-key/$key") },
    )

  internal fun extractMpvMetadataLyrics(
    isMpvTrackCurrent: () -> Boolean,
    getMetadataCount: () -> Int?,
    getMetadataKey: (Int) -> String?,
    getMetadataValue: (Int) -> String?,
    getMetadataByKey: (String) -> String?,
  ): String? {
    if (!isMpvTrackCurrent()) return null

    // 1. Dynamic scan through all MPV metadata entries
    val count = getMetadataCount() ?: 0
    for (i in 0 until count) {
      if (!isMpvTrackCurrent()) return null
      val key = getMetadataKey(i) ?: continue
      val keyLower = key.lowercase()
      if (
        keyLower.startsWith("lyrics") ||
        keyLower.contains("unsynced") ||
        keyLower.contains("synced") ||
        keyLower in setOf("uslt", "sylt", "ult", "©lyr", "clyr")
      ) {
        val value = getMetadataValue(i)?.takeIf { it.isNotBlank() }
        if (!isMpvTrackCurrent()) return null
        if (value != null) return value
      }
    }

    // 2. Direct lookup for common FFmpeg ID3/Vorbis/MP4 metadata tags
    val candidateKeys = listOf(
      "lyrics-eng", "lyrics-und", "lyrics-xxx", "lyrics-",
      "LYRICS", "lyrics", "Lyrics", "LYRICS_TEXT",
      "UNSYNCED LYRICS", "UNSYNCEDLYRICS", "unsyncedlyrics", "unsynced_lyrics",
      "SYNCED LYRICS", "SYNCEDLYRICS", "syncedlyrics", "synced_lyrics",
      "USLT", "SYLT", "ULT", "©lyr", "clyr", "TIT3",
    )
    for (key in candidateKeys) {
      if (!isMpvTrackCurrent()) return null
      val value = getMetadataByKey(key)?.takeIf { it.isNotBlank() }
      if (!isMpvTrackCurrent()) return null
      if (value != null) return value
    }
    return null
  }

  private fun findLyricsDirectlyFromMedia(context: Context, mediaPath: String): String? {
    return runCatching {
      val cleanPath = extractLocalFilesystemPath(mediaPath)
      val inputStream = if (cleanPath != null) {
        val file = File(cleanPath)
        if (!file.exists() || !file.canRead()) return null
        file.inputStream()
      } else if (mediaPath.trim().startsWith("content://", ignoreCase = true)) {
        context.contentResolver.openInputStream(Uri.parse(mediaPath.trim()))
      } else {
        null
      }
      inputStream?.use { extractLyricsFromStream(it) }
    }.getOrNull()
  }

  internal fun extractLyricsFromStream(inputStream: java.io.InputStream): String? {
    try {
      val header = ByteArray(10)
      var headerRead = 0
      while (headerRead < header.size) {
        val count = inputStream.read(header, headerRead, header.size - headerRead)
        if (count == -1) return null
        headerRead += count
      }
      if (header[0] != 'I'.code.toByte() || header[1] != 'D'.code.toByte() || header[2] != '3'.code.toByte()) return null

      val majorVersion = header[3].toInt() and 0xFF
      val tagFlags = header[5].toInt() and 0xFF
      val tagSize = ((header[6].toInt() and 0x7F) shl 21) or
        ((header[7].toInt() and 0x7F) shl 14) or
        ((header[8].toInt() and 0x7F) shl 7) or
        (header[9].toInt() and 0x7F)

      if (tagSize <= 0 || tagSize > 10 * 1024 * 1024) return null

      val tagData = ByteArray(tagSize)
      var bytesRead = 0
      while (bytesRead < tagSize) {
        val count = inputStream.read(tagData, bytesRead, tagSize - bytesRead)
        if (count == -1) break
        bytesRead += count
      }
      if (bytesRead < tagSize) return null

      var offset = 0
      // Check for extended header in ID3v2.3/2.4
      if ((tagFlags and 0x40) != 0) {
        if (majorVersion == 4 && offset + 4 <= tagSize) {
          val extSize = ((tagData[offset].toInt() and 0x7F) shl 21) or
            ((tagData[offset + 1].toInt() and 0x7F) shl 14) or
            ((tagData[offset + 2].toInt() and 0x7F) shl 7) or
            (tagData[offset + 3].toInt() and 0x7F)
          if (extSize < 0 || extSize > tagSize - offset) return null
          offset += extSize
        } else if (majorVersion == 3 && offset + 4 <= tagSize) {
          val extSize = ((tagData[offset].toInt() and 0xFF) shl 24) or
            ((tagData[offset + 1].toInt() and 0xFF) shl 16) or
            ((tagData[offset + 2].toInt() and 0xFF) shl 8) or
            (tagData[offset + 3].toInt() and 0xFF)
          if (extSize < 0 || extSize > tagSize - offset - 4) return null
          offset += extSize + 4
        }
      }

      while (offset + 10 <= tagSize) {
        val frameId = String(tagData, offset, if (majorVersion == 2) 3 else 4, Charsets.ISO_8859_1)
        if (frameId.all { it == '\u0000' }) break

        val (headerLen, frameSize) = if (majorVersion == 2) {
          val size = ((tagData[offset + 3].toInt() and 0xFF) shl 16) or
            ((tagData[offset + 4].toInt() and 0xFF) shl 8) or
            (tagData[offset + 5].toInt() and 0xFF)
          Pair(6, size)
        } else if (majorVersion == 4) {
          val size = ((tagData[offset + 4].toInt() and 0x7F) shl 21) or
            ((tagData[offset + 5].toInt() and 0x7F) shl 14) or
            ((tagData[offset + 6].toInt() and 0x7F) shl 7) or
            (tagData[offset + 7].toInt() and 0x7F)
          Pair(10, size)
        } else {
          // ID3v2.3
          val size = ((tagData[offset + 4].toInt() and 0xFF) shl 24) or
            ((tagData[offset + 5].toInt() and 0xFF) shl 16) or
            ((tagData[offset + 6].toInt() and 0xFF) shl 8) or
            (tagData[offset + 7].toInt() and 0xFF)
          Pair(10, size)
        }

        val frameStart = offset + headerLen
        if (frameSize <= 0 || frameStart > tagSize || frameSize > tagSize - frameStart) break
        val frameEnd = frameStart + frameSize

        if (frameId == "USLT" || frameId == "ULT") {
          val encodingByte = tagData[frameStart].toInt() and 0xFF
          val (charset, nullTermSize) = when (encodingByte) {
            1 -> Pair(Charsets.UTF_16, 2)
            2 -> Pair(Charsets.UTF_16BE, 2)
            3 -> Pair(Charsets.UTF_8, 1)
            else -> Pair(Charsets.ISO_8859_1, 1)
          }

          // Skip 1 byte encoding + 3 bytes language
          var contentOffset = frameStart + 4
          // Skip descriptor (null-terminated string)
          while (contentOffset < frameEnd) {
            if (nullTermSize == 2) {
              if (contentOffset + 1 < frameEnd && tagData[contentOffset] == 0.toByte() && tagData[contentOffset + 1] == 0.toByte()) {
                contentOffset += 2
                break
              }
              contentOffset += 2
            } else {
              if (tagData[contentOffset] == 0.toByte()) {
                contentOffset += 1
                break
              }
              contentOffset += 1
            }
          }

          if (contentOffset < frameEnd) {
            val text = String(tagData, contentOffset, frameEnd - contentOffset, charset).trim().trim('\u0000')
            if (text.isNotBlank()) return text
          }
        }

        offset = frameEnd
      }
    } catch (e: Exception) {
      Log.d(TAG, "Error parsing ID3 tag: ${e.message}")
    }
    return null
  }

  internal fun findLocalLrcFile(mediaPath: String): Lyrics? {
    return try {
      val cleanPath = extractLocalFilesystemPath(mediaPath) ?: return null
      val audioFile = File(cleanPath)
      if (!audioFile.exists()) return null

      val parentDir = audioFile.parentFile ?: return null
      val nameWithoutExt = audioFile.nameWithoutExtension

      val lrcFile = File(parentDir, "$nameWithoutExt.lrc")
      if (lrcFile.exists() && lrcFile.canRead()) {
        val content = lrcFile.readText()
        if (content.isNotBlank()) {
          val parsed = LyricsUtils.parseLyrics(content, sourceType = LyricsSourceType.LOCAL)
          if (parsed.isValid()) return parsed
        }
      }

      null
    } catch (e: Exception) {
      Log.d(TAG, "Error checking local .lrc file: ${e.message}")
      null
    }
  }
}
