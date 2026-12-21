/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.domain.thumbnail

import java.util.Locale

/**
 * Resolves precedence between per-track embedded cover art and Android MediaStore's
 * shared `albumart/<albumId>` provider.
 *
 * MediaStore groups songs without distinct ALBUM tags under a single synthetic
 * `album_id` (often named after the containing folder like `Music` or `Download`)
 * and returns one song's cover art for every track in that bucket. Embedded track
 * artwork must therefore take precedence over shared MediaStore album-art URIs,
 * while explicit per-item URIs (remote URLs, cached per-track `file://` covers,
 * or non-MediaStore providers) keep top priority.
 */
object MusicArtworkPolicy {
  private const val MEDIASTORE_AUTHORITY = "media"

  private val GENERIC_ALBUM_BUCKETS =
    setOf(
      "",
      "<unknown>",
      "unknown",
      "unknown album",
      "download",
      "downloads",
      "music",
      "audio",
      "sound",
      "sounds",
      "recordings",
      "telegram audio",
      "whatsapp audio",
      "bluetooth",
      "documents",
      "0",
      "emulated",
      "sdcard",
      "internal storage",
    )

  fun isSharedMediaStoreAlbumArtUri(artworkUri: String?): Boolean {
    val raw = artworkUri?.trim()?.takeIf { it.isNotEmpty() } ?: return false
    val withoutQueryOrFragment = raw.substringBefore('#').substringBefore('?')
    val lower = withoutQueryOrFragment.lowercase(Locale.ROOT)
    if (!lower.startsWith("content://media/")) return false
    return lower.contains("/audio/albumart/") || lower.endsWith("/audio/albumart")
  }

  fun isEphemeralFdUri(source: String?): Boolean {
    val raw = source?.trim()?.takeIf { it.isNotEmpty() } ?: return false
    val lower = raw.lowercase(Locale.ROOT)
    return lower.startsWith("fd://") || lower.startsWith("fdclose://")
  }

  fun selectDurableTrackSource(vararg candidates: String?): String? =
    candidates
      .asSequence()
      .mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }
      .firstOrNull { !isEphemeralFdUri(it) }

  fun isRemoteArtworkUrl(artworkUri: String?): Boolean {
    val raw = artworkUri?.trim()?.takeIf { it.isNotEmpty() } ?: return false
    val lower = raw.lowercase(Locale.ROOT)
    return lower.startsWith("http://") || lower.startsWith("https://")
  }

  fun shouldPrioritizeEmbeddedArtwork(
    artworkUri: String?,
    hasTrackSource: Boolean,
  ): Boolean =
    hasTrackSource && (artworkUri.isNullOrBlank() || isSharedMediaStoreAlbumArtUri(artworkUri))

  fun parentFolderName(path: String?): String? {
    val raw = path?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val lower = raw.lowercase(Locale.ROOT)
    if (
      lower.startsWith("http://") ||
      lower.startsWith("https://") ||
      lower.startsWith("rtmp://") ||
      lower.startsWith("rtsp://") ||
      lower.startsWith("content://")
    ) {
      return null
    }
    val normalized =
      (if (lower.startsWith("file://")) raw.removePrefix("file://") else raw)
        .replace('\\', '/')
        .trimEnd('/')
    val parentPath = normalized.substringBeforeLast('/', missingDelimiterValue = "")
    if (parentPath.isBlank()) return null
    return parentPath.substringAfterLast('/').takeIf { it.isNotBlank() }
  }

  fun shouldAllowSharedAlbumArtFallback(
    albumTitle: String?,
    parentFolderName: String? = null,
  ): Boolean {
    val normalizedAlbum = albumTitle?.trim()?.lowercase(Locale.ROOT).orEmpty()
    if (normalizedAlbum in GENERIC_ALBUM_BUCKETS) return false
    val normalizedFolder = parentFolderName?.trim()?.lowercase(Locale.ROOT).orEmpty()
    if (normalizedFolder.isNotEmpty() && normalizedFolder in GENERIC_ALBUM_BUCKETS && normalizedAlbum == normalizedFolder) {
      return false
    }
    return true
  }

  /**
   * Whether [uri] is served by the platform MediaStore provider. Only MediaStore rows carry a
   * `_data` filesystem path that the app can trust; another provider can return any `_data`
   * value, so its tracks must stay on the granted content URI for artwork reads.
   */
  fun isTrustedMediaStoreUri(uri: String?): Boolean {
    val raw = uri?.trim()?.takeIf { it.isNotEmpty() } ?: return false
    val withoutQueryOrFragment = raw.substringBefore('#').substringBefore('?')
    if (!withoutQueryOrFragment.startsWith("content://")) return false
    return withoutQueryOrFragment.removePrefix("content://").substringBefore('/') == MEDIASTORE_AUTHORITY
  }

  internal data class TrackSource(
    val path: String,
    val mediaStoreBacked: Boolean,
  )

  internal fun resolveTrackSource(
    queryUri: String?,
    storedPath: String?,
    fallbackPath: String?,
  ): TrackSource {
    val mediaStoreBacked = isTrustedMediaStoreUri(queryUri)
    val path =
      if (mediaStoreBacked) {
        storedPath?.takeIf { it.isNotBlank() } ?: fallbackPath?.takeIf { it.isNotBlank() }
      } else {
        fallbackPath?.takeIf { it.isNotBlank() }
      }
    return TrackSource(
      path = path.orEmpty(),
      mediaStoreBacked = mediaStoreBacked,
    )
  }

  internal fun trustedLocalArtworkPath(
    queryUri: String?,
    trackPath: String?,
  ): String? =
    trackPath?.takeIf { it.startsWith("/") && isTrustedMediaStoreUri(queryUri) }

  internal fun localEmbeddedArtworkKey(
    originalUri: String?,
    playableUri: String?,
    favoritePath: String?,
  ): String? =
    LocalEmbeddedArtwork.keyForItem(
      artworkUri = null,
      originalUri = originalUri,
      playableUri = playableUri,
    ) ?: LocalEmbeddedArtwork.keyForItem(
      artworkUri = null,
      originalUri = favoritePath,
      playableUri = null,
    )

  /**
   * Private sidecar JPEGs are keyed by both the track and the selected sidecar's identity, so
   * replacing a sidecar image without touching the audio file produces a fresh cached cover.
   */
  fun sidecarArtworkCacheKey(
    trackPath: String,
    trackLastModified: Long,
    sidecarPath: String,
    sidecarLastModified: Long,
    sidecarLength: Long,
  ): String =
    "sidecar:$trackPath:$trackLastModified:$sidecarPath:$sidecarLastModified:$sidecarLength"

  internal fun sessionArtworkKey(
    artworkUri: String?,
    originalUri: String?,
    playableUri: String?,
    favoritePath: String?,
  ): String? {
    val explicitArtwork =
      artworkUri?.takeIf {
        it.isNotBlank() && !isSharedMediaStoreAlbumArtUri(it)
      }
    if (explicitArtwork != null) return explicitArtwork
    val localSourceKey =
      localEmbeddedArtworkKey(
        originalUri = originalUri,
        playableUri = playableUri,
        favoritePath = favoritePath,
      )
    val sharedArtwork = artworkUri?.takeIf { it.isNotBlank() }
    return when {
      localSourceKey != null && sharedArtwork != null -> "$localSourceKey|$sharedArtwork"
      localSourceKey != null -> localSourceKey
      else -> sharedArtwork
    }
  }
}
