/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.domain.thumbnail

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Size
import java.io.File

object EmbeddedArtworkCandidates {
  private val artworkExtensions = listOf("jpg", "jpeg", "png", "webp", "gif")
  private val genericArtworkNames = listOf("cover", "folder", "poster", "thumbnail")

  fun forVideoPath(path: String): List<String> =
    forTrackPath(path = path, allowFolderSidecar = true)

  fun forTrackPath(
    path: String,
    allowFolderSidecar: Boolean,
  ): List<String> {
    if (path.isBlank() || path.isRemoteOrOpaqueUri()) return emptyList()
    val normalizedPath = path.replace('\\', '/')
    val parent =
      normalizedPath.substringBeforeLast('/', missingDelimiterValue = "").takeIf { it.isNotBlank() }
        ?: return emptyList()
    val fileName = normalizedPath.substringAfterLast('/')
    val baseName =
      fileName.substringBeforeLast('.', missingDelimiterValue = fileName).takeIf { it.isNotBlank() }
        ?: return emptyList()

    return buildList {
      artworkExtensions.forEach { extension ->
        add("$parent/$baseName.$extension")
      }
      artworkExtensions.forEach { extension ->
        add("$parent/$baseName.cover.$extension")
        add("$parent/$baseName-cover.$extension")
      }
      if (allowFolderSidecar) {
        genericArtworkNames.forEach { name ->
          artworkExtensions.forEach { extension ->
            add("$parent/$name.$extension")
          }
        }
      }
    }.distinct()
  }

  private fun String.isRemoteOrOpaqueUri(): Boolean =
    startsWith("http://", ignoreCase = true) ||
      startsWith("https://", ignoreCase = true) ||
      startsWith("rtmp://", ignoreCase = true) ||
      startsWith("rtsp://", ignoreCase = true) ||
      startsWith("ftp://", ignoreCase = true) ||
      startsWith("sftp://", ignoreCase = true) ||
      startsWith("smb://", ignoreCase = true) ||
      startsWith("content://", ignoreCase = true)
}

internal object EmbeddedArtworkResolver {
  private const val ArtworkMaxEdge = 1024
  private const val SidecarDecodeAttempts = 2

  internal data class ResolvedArtwork(
    val bitmap: Bitmap?,
    val embeddedPictureBytes: ByteArray? = null,
    val sidecarPath: String? = null,
    val sidecarLastModified: Long = 0L,
    val sidecarLength: Long = 0L,
  )

  private fun decodeBytesSampled(
    bytes: ByteArray,
    maxEdge: Int = ArtworkMaxEdge,
  ): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
      inSampleSize = ThumbnailDecodePolicy.sampleSize(bounds.outWidth, bounds.outHeight, maxEdge)
      inPreferredConfig = Bitmap.Config.ARGB_8888
    })
  }

  private fun decodeFileSampled(path: String): Bitmap? = runCatching {
    // File-backed sidecars can be sampled directly without allocating the full compressed file
    // or applying the smaller cap intended for remote/content streams.
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
    BitmapFactory.decodeFile(path, BitmapFactory.Options().apply {
      inSampleSize = ThumbnailDecodePolicy.sampleSize(bounds.outWidth, bounds.outHeight, ArtworkMaxEdge)
      inPreferredConfig = Bitmap.Config.ARGB_8888
    })
  }.getOrNull()

  private fun decodeUriSampled(context: Context, uri: Uri): Bitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { input ->
      BitmapFactory.decodeStream(input, null, bounds)
    }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

    val options = BitmapFactory.Options().apply {
      inSampleSize = ThumbnailDecodePolicy.sampleSize(bounds.outWidth, bounds.outHeight, ArtworkMaxEdge)
      inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    context.contentResolver.openInputStream(uri)?.use { input ->
      BitmapFactory.decodeStream(input, null, options)
    }
  }.getOrNull()

  private fun decodeStreamSampled(input: java.io.InputStream): Bitmap? =
    ThumbnailDecodePolicy.readEncodedImage(input)?.let(::decodeBytesSampled)

  fun decodeArtworkBytes(bytes: ByteArray?): Bitmap? =
    bytes?.takeIf { it.isNotEmpty() }?.let(::decodeBytesSampled)

  fun decodeArtworkUri(
    context: Context,
    artworkUri: String?,
  ): Bitmap? {
    if (artworkUri.isNullOrBlank()) return null
    app.infinity.mpvz.presentation.components.RemoteImageLoader.getFromMemory(artworkUri)?.let { return it }
    val uri = Uri.parse(artworkUri)
    return runCatching {
      val decoded =
        when (uri.scheme?.lowercase()) {
          null, "" -> decodeFileSampled(artworkUri)
          "file" -> uri.path?.let(::decodeFileSampled)
          "content", "android.resource" ->
            decodeUriSampled(context, uri)
          "http", "https" -> {
            val connection = (java.net.URL(artworkUri).openConnection() as java.net.HttpURLConnection).apply {
              connectTimeout = 8000
              readTimeout = 8000
              instanceFollowRedirects = true
              setRequestProperty("User-Agent", "Mozilla/5.0 (Android) MpvInfinity")
            }
            connection.inputStream.use(::decodeStreamSampled)
          }
          else -> null
        }
      decoded?.also {
        app.infinity.mpvz.presentation.components.RemoteImageLoader.putInMemory(artworkUri, it)
      }
    }.getOrNull()
  }

  private fun decodeFileBounded(
    path: String,
    maxEdge: Int,
  ): Bitmap? =
    if (maxEdge == ArtworkMaxEdge) {
      decodeFileSampled(path)
    } else {
      runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
        BitmapFactory.decodeFile(path, BitmapFactory.Options().apply {
          inSampleSize = ThumbnailDecodePolicy.sampleSize(bounds.outWidth, bounds.outHeight, maxEdge)
          inPreferredConfig = Bitmap.Config.ARGB_8888
        })
      }.getOrNull()
    }

  private fun decodeUriBounded(
    context: Context,
    uri: Uri,
    maxEdge: Int,
  ): Bitmap? =
    if (maxEdge == ArtworkMaxEdge) {
      decodeUriSampled(context, uri)
    } else {
      runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { input ->
          BitmapFactory.decodeStream(input, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

        val options = BitmapFactory.Options().apply {
          inSampleSize = ThumbnailDecodePolicy.sampleSize(bounds.outWidth, bounds.outHeight, maxEdge)
          inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        context.contentResolver.openInputStream(uri)?.use { input ->
          BitmapFactory.decodeStream(input, null, options)
        }
      }.getOrNull()
    }

  fun setRetrieverDataSource(
    context: Context,
    retriever: MediaMetadataRetriever,
    trackPath: String?,
    trackUri: Uri?,
  ): Boolean {
    val usablePath = trackPath?.takeIf { it.isNotBlank() && !MusicArtworkPolicy.isEphemeralFdUri(it) }
    val usableUri = trackUri?.takeIf { !MusicArtworkPolicy.isEphemeralFdUri(it.toString()) }

    if (usablePath != null) {
      val file = File(usablePath)
      if (file.isFile && file.canRead()) {
        val openedByPath = runCatching {
          retriever.setDataSource(usablePath)
          true
        }.getOrDefault(false)
        if (openedByPath) return true
      }
    }

    if (usableUri != null) {
      if (usableUri.scheme.equals("content", ignoreCase = true)) {
        val openedByFd = runCatching {
          context.contentResolver.openFileDescriptor(usableUri, "r")?.use { pfd ->
            retriever.setDataSource(pfd.fileDescriptor)
            true
          } ?: false
        }.getOrDefault(false)
        if (openedByFd) return true
      }
      val openedByUri = runCatching {
        retriever.setDataSource(context, usableUri)
        true
      }.getOrDefault(false)
      if (openedByUri) return true
    }

    return false
  }

  fun extractDirectEmbeddedPicture(
    context: Context,
    trackPath: String?,
    trackUri: Uri?,
  ): ByteArray? {
    val usablePath = trackPath?.takeIf { it.isNotBlank() && !MusicArtworkPolicy.isEphemeralFdUri(it) }
    val usableUri = trackUri?.takeIf { !MusicArtworkPolicy.isEphemeralFdUri(it.toString()) }

    if (usablePath != null) {
      val file = File(usablePath)
      if (file.isFile && file.canRead()) {
        runCatching {
          file.inputStream().buffered().use(AudioEmbeddedArtworkExtractor::extractFromStream)
        }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { return it }
      }
    }

    if (usableUri != null && usableUri.scheme.equals("content", ignoreCase = true)) {
      runCatching {
        context.contentResolver.openInputStream(usableUri)?.buffered()?.use(AudioEmbeddedArtworkExtractor::extractFromStream)
      }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { return it }
    }

    return null
  }

  private fun loadMediaStoreTrackThumbnail(
    context: Context,
    trackUri: Uri?,
    maxEdge: Int,
  ): Bitmap? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
    val uri = trackUri ?: return null
    if (!uri.scheme.equals("content", ignoreCase = true)) return null
    val edge = maxEdge.coerceIn(64, ArtworkMaxEdge)
    return runCatching {
      context.contentResolver.loadThumbnail(uri, Size(edge, edge), null)
    }.getOrNull()
  }

  fun decodeTrackArtwork(
    context: Context,
    trackUri: Uri?,
    trackPath: String?,
    fallbackAlbumArtUri: Uri?,
    albumTitle: String? = null,
    maxEdge: Int = ArtworkMaxEdge,
  ): Bitmap? {
    val usableTrackUri = trackUri?.takeIf { !MusicArtworkPolicy.isEphemeralFdUri(it.toString()) }
    val normalizedTrackPath =
      trackPath?.takeIf { it.isNotBlank() && !MusicArtworkPolicy.isEphemeralFdUri(it) }
        ?: usableTrackUri?.takeIf { it.scheme.equals("file", ignoreCase = true) }?.path
    val fallbackUriText = fallbackAlbumArtUri?.toString()
    val fallbackIsSharedAlbumArt = MusicArtworkPolicy.isSharedMediaStoreAlbumArtUri(fallbackUriText)

    // Explicit per-item artwork (cached file:// extraction, remote cover, non-MediaStore URI)
    // keeps highest priority over embedded art.
    if (fallbackAlbumArtUri != null && !fallbackIsSharedAlbumArt) {
      decodeLocalOrContentUri(context, fallbackAlbumArtUri, maxEdge)?.let { return it }
    }

    val isRemoteTrack =
      isRemoteTrackSource(normalizedTrackPath) || isRemoteTrackSource(usableTrackUri?.toString())
    var resolvedAlbumTitle = albumTitle
    var trackOpened = false
    if (!isRemoteTrack && (normalizedTrackPath != null || usableTrackUri != null)) {
      val retriever = MediaMetadataRetriever()
      try {
        val dataSourceReady =
          setRetrieverDataSource(
            context = context,
            retriever = retriever,
            trackPath = normalizedTrackPath,
            trackUri = usableTrackUri,
          )
        trackOpened = dataSourceReady
        if (dataSourceReady) {
          if (resolvedAlbumTitle.isNullOrBlank()) {
            resolvedAlbumTitle = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
          }
          retriever.embeddedPicture
            ?.takeIf { it.isNotEmpty() }
            ?.let { decodeBytesSampled(it, maxEdge) }
            ?.let { return it }
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { retriever.getPrimaryImage() }.getOrNull()?.let { return it }
          }
        }
      } catch (_: Exception) {
      } finally {
        runCatching { retriever.release() }
      }

      extractDirectEmbeddedPicture(
        context = context,
        trackPath = normalizedTrackPath,
        trackUri = usableTrackUri,
      )?.let { bytes ->
        decodeBytesSampled(bytes, maxEdge)?.let { return it }
      }

      MatroskaEmbeddedArtworkExtractor.decode(normalizedTrackPath)?.let { return it }
      decodeSidecarWithPath(
        videoPath = normalizedTrackPath,
        allowFolderSidecar = true,
        maxEdge = maxEdge,
      )?.bitmap?.let { return it }
    }

    val hasTrackSource = !isRemoteTrack && (normalizedTrackPath != null || usableTrackUri != null)
    val allowSharedFallback =
      !hasTrackSource ||
        !trackOpened ||
        MusicArtworkPolicy.shouldAllowSharedAlbumArtFallback(
          albumTitle = resolvedAlbumTitle,
          parentFolderName = MusicArtworkPolicy.parentFolderName(normalizedTrackPath),
        )

    if (fallbackAlbumArtUri != null && (!fallbackIsSharedAlbumArt || allowSharedFallback)) {
      decodeLocalOrContentUri(context, fallbackAlbumArtUri, maxEdge)?.let { return it }
    }

    if (hasTrackSource && allowSharedFallback) {
      loadMediaStoreTrackThumbnail(context, usableTrackUri, maxEdge)?.let { return it }
    }

    return null
  }

  private fun decodeLocalOrContentUri(
    context: Context,
    uri: Uri,
    maxEdge: Int,
  ): Bitmap? =
    when (uri.scheme?.lowercase()) {
      null, "" -> uri.path?.let { decodeFileBounded(it, maxEdge) }
      "file" -> uri.path?.let { decodeFileBounded(it, maxEdge) }
      "content", "android.resource" -> decodeUriBounded(context, uri, maxEdge)
      else -> decodeArtworkUri(context, uri.toString())
    }

  private fun isRemoteTrackSource(source: String?): Boolean {
    if (source.isNullOrBlank()) return false
    return source.startsWith("http://", ignoreCase = true) ||
      source.startsWith("https://", ignoreCase = true) ||
      source.startsWith("rtmp://", ignoreCase = true) ||
      source.startsWith("rtsp://", ignoreCase = true) ||
      source.startsWith("ftp://", ignoreCase = true) ||
      source.startsWith("sftp://", ignoreCase = true) ||
      source.startsWith("smb://", ignoreCase = true)
  }

  fun decodeEmbeddedArtwork(
    videoPath: String?,
    retriever: MediaMetadataRetriever,
    embeddedPicture: ByteArray? = null,
    allowFolderSidecar: Boolean = true,
  ): Bitmap? = resolveEmbeddedArtwork(videoPath, retriever, embeddedPicture, allowFolderSidecar).bitmap

  fun resolveEmbeddedArtwork(
    videoPath: String?,
    retriever: MediaMetadataRetriever,
    embeddedPicture: ByteArray? = null,
    allowFolderSidecar: Boolean = true,
  ): ResolvedArtwork {
    val pictureBytes = embeddedPicture ?: runCatching { retriever.embeddedPicture }.getOrNull()
    pictureBytes
      ?.takeIf { it.isNotEmpty() }
      ?.let(::decodeBytesSampled)
      ?.let { return ResolvedArtwork(bitmap = it, embeddedPictureBytes = pictureBytes) }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      runCatching { retriever.getPrimaryImage() }
        .getOrNull()
        ?.let { return ResolvedArtwork(bitmap = it) }
    }

    MatroskaEmbeddedArtworkExtractor.decode(videoPath)?.let { return ResolvedArtwork(bitmap = it) }
    return decodeSidecarWithPath(videoPath, allowFolderSidecar = allowFolderSidecar)
      ?: ResolvedArtwork(bitmap = null)
  }

  fun decodeSidecar(
    videoPath: String?,
    allowFolderSidecar: Boolean = true,
  ): Bitmap? =
    decodeSidecarWithPath(videoPath, allowFolderSidecar = allowFolderSidecar)?.bitmap

  fun resolveSidecar(
    videoPath: String?,
    allowFolderSidecar: Boolean = true,
  ): ResolvedArtwork? =
    decodeSidecarWithPath(videoPath, allowFolderSidecar = allowFolderSidecar)

  private fun decodeSidecarWithPath(
    videoPath: String?,
    allowFolderSidecar: Boolean = true,
    maxEdge: Int = ArtworkMaxEdge,
  ): ResolvedArtwork? =
    videoPath
      ?.let { EmbeddedArtworkCandidates.forTrackPath(it, allowFolderSidecar = allowFolderSidecar) }
      ?.asSequence()
      ?.map(::File)
      ?.firstNotNullOfOrNull { candidate ->
        candidate
          .takeIf { it.isFile && it.canRead() }
          ?.let { file -> decodeStableSidecar(file, maxEdge) }
      }

  private fun decodeStableSidecar(
    file: File,
    maxEdge: Int,
  ): ResolvedArtwork? {
    repeat(SidecarDecodeAttempts) {
      val lastModified = file.lastModified()
      val length = file.length()
      val bitmap = decodeFileBounded(file.path, maxEdge) ?: return null
      if (file.lastModified() == lastModified && file.length() == length) {
        return ResolvedArtwork(
          bitmap = bitmap,
          sidecarPath = file.path,
          sidecarLastModified = lastModified,
          sidecarLength = length,
        )
      }
      bitmap.recycle()
    }
    return null
  }

  fun decodeRetrieverArtwork(
    retriever: MediaMetadataRetriever,
    embeddedPicture: ByteArray? = null,
  ): Bitmap? {
    (embeddedPicture ?: runCatching { retriever.embeddedPicture }.getOrNull())
      ?.takeIf { it.isNotEmpty() }
      ?.let { bytes -> decodeBytesSampled(bytes) }
      ?.let { return it }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      runCatching { retriever.getPrimaryImage() }
        .getOrNull()
        ?.let { return it }
    }

    return null
  }
}
