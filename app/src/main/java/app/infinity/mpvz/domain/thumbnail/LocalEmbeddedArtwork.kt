/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.domain.thumbnail

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import java.io.File
import java.security.MessageDigest
import java.util.Locale

/**
 * Extracts embedded album art from a local media file into an app-owned cache file and returns a
 * `file://` URI that the app's artwork loaders can decode.
 *
 * Local files opened through a file manager arrive as `content://` documents that mpv loads via
 * a single-use descriptor (`fdclose://`), which cannot be reopened by [MediaMetadataRetriever].
 * Resolving once into the cache lets the now-playing screen, media notification and lock-screen
 * media control all share the same readable artwork.
 */
internal object LocalEmbeddedArtwork {
  private const val TAG = "LocalEmbeddedArtwork"
  private const val CACHE_DIR = "local_album_art"
  private const val KEY_PREFIX = "local-embedded:"

  fun isLocalSource(uri: String?): Boolean {
    val value = uri?.trim().orEmpty()
    if (value.isEmpty()) return false
    val schemeSeparator = value.indexOf("://")
    if (schemeSeparator < 0) return true
    val scheme = value.substring(0, schemeSeparator).lowercase(Locale.ROOT)
    return scheme == "file" || scheme == "content"
  }

  /**
   * Stable artwork identity for a queue item. Explicit artwork (playlist, database, poster) wins;
   * otherwise a local item uses a synthetic key that [resolveKey] turns into cached artwork.
   */
  fun keyForItem(
    artworkUri: String?,
    originalUri: String?,
    playableUri: String?,
  ): String? {
    artworkUri?.takeIf { it.isNotBlank() }?.let { return it }
    val source = localSource(originalUri) ?: localSource(playableUri) ?: return null
    return KEY_PREFIX + source
  }

  fun resolveKey(context: Context, artworkKey: String?): String? {
    val key = artworkKey?.takeIf { it.isNotBlank() } ?: return null
    if (!key.startsWith(KEY_PREFIX)) return key
    return resolveArtworkUri(context, key.removePrefix(KEY_PREFIX))
  }

  fun resolveArtworkUri(context: Context, sourceUri: String?): String? {
    val source = localSource(sourceUri) ?: return null
    val cacheFile = cacheFileFor(context, source)
    if (cacheFile.isFile && cacheFile.length() > 0L) return Uri.fromFile(cacheFile).toString()
    val retriever = MediaMetadataRetriever()
    return try {
      if (!attachSource(context, retriever, source)) return null
      val resolved = EmbeddedArtworkResolver.resolveEmbeddedArtwork(null, retriever)
      val embeddedBytes = resolved.embeddedPictureBytes
      if (embeddedBytes != null && embeddedBytes.isNotEmpty()) {
        writeAtomically(cacheFile, embeddedBytes)
        Uri.fromFile(cacheFile).toString()
      } else {
        val bitmap = resolved.bitmap ?: return null
        writeBitmapAtomically(cacheFile, bitmap)
      }
    } catch (error: Exception) {
      Log.d(TAG, "Unable to read embedded artwork from local media", error)
      null
    } finally {
      runCatching { retriever.release() }
    }
  }

  private fun localSource(uri: String?): String? = uri?.trim()?.takeIf { isLocalSource(it) }

  private fun attachSource(
    context: Context,
    retriever: MediaMetadataRetriever,
    source: String,
  ): Boolean {
    val uri = runCatching { Uri.parse(source) }.getOrNull() ?: return false
    return when (uri.scheme?.lowercase(Locale.ROOT)) {
      null -> {
        if (!File(source).canRead()) return false
        retriever.setDataSource(source)
        true
      }
      "file" -> {
        val path = uri.path ?: return false
        if (!File(path).canRead()) return false
        retriever.setDataSource(path)
        true
      }
      "content" -> {
        val fromDescriptor =
          runCatching {
            val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return@runCatching false
            pfd.use { retriever.setDataSource(it.fileDescriptor) }
            true
          }.getOrDefault(false)
        if (fromDescriptor) {
          true
        } else {
          retriever.setDataSource(context, uri)
          true
        }
      }
      else -> false
    }
  }

  private fun writeBitmapAtomically(target: File, bitmap: Bitmap): String? {
    target.parentFile?.mkdirs()
    val temp = File(target.parentFile, target.name + ".tmp")
    val written =
      runCatching {
        temp.outputStream().use { stream -> bitmap.compress(Bitmap.CompressFormat.JPEG, 92, stream) }
      }.getOrDefault(false)
    if (!written) {
      temp.delete()
      return null
    }
    if (temp.renameTo(target)) return Uri.fromFile(target).toString()
    temp.delete()
    return null
  }

  private fun writeAtomically(target: File, bytes: ByteArray) {
    target.parentFile?.mkdirs()
    val temp = File(target.parentFile, target.name + ".tmp")
    temp.writeBytes(bytes)
    if (!temp.renameTo(target)) {
      target.writeBytes(bytes)
      temp.delete()
    }
  }

  private fun cacheFileFor(context: Context, source: String): File {
    val digest = MessageDigest.getInstance("SHA-256").digest(source.toByteArray())
    val name = digest.take(12).joinToString("") { "%02x".format(it) } + ".img"
    return File(File(context.cacheDir, CACHE_DIR), name)
  }
}
