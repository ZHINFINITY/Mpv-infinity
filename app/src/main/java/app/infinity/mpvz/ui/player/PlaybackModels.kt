/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import app.infinity.mpvz.database.entities.PlaybackStateEntity
import app.infinity.mpvz.utils.media.HttpUtils
import app.infinity.mpvz.utils.media.fileExtension
import app.infinity.mpvz.utils.storage.FileTypeUtils
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.pow

enum class RepeatMode {
  OFF,
  ONE,
  ALL,
}

enum class PlaybackPhase {
  UNINITIALIZED,
  INITIALIZING,
  IDLE,
  LOADING,
  READY,
  BACKGROUND,
  STOPPING,
  ERROR,
}

/** A failed load is reported as paused, but it is not a user pause. */
internal fun shouldClearKeepScreenOnForPause(
  phase: PlaybackPhase,
  keepScreenOnWhenPaused: Boolean,
): Boolean = !keepScreenOnWhenPaused && phase != PlaybackPhase.ERROR

/**
 * A terminal load failure clears the temporary screen-on flag unless the preference keeps it on.
 */
internal fun shouldClearKeepScreenOnAfterLoadFailure(
  keepScreenOnWhenPaused: Boolean,
): Boolean = !keepScreenOnWhenPaused

/** Metadata needed to reopen a saved network item without putting credentials in a URI. */
data class NetworkPlaybackSource(
  val connectionId: Long,
  val relativePath: String,
)

internal fun jellyfinStopPositionMs(activePositionMs: Long?, lastKnownPositionMs: Long): Long =
  activePositionMs?.coerceAtLeast(0L) ?: lastKnownPositionMs.coerceAtLeast(0L)

internal fun resolvePlaybackMimeType(intentMimeType: String?, mimeTypeExtra: String?): String? =
  intentMimeType?.trim()?.takeIf { it.isNotEmpty() }
    ?: mimeTypeExtra?.trim()?.takeIf { it.isNotEmpty() }

internal fun mergePlaybackLaunchMetadata(
  item: PlaybackItem,
  videoWidth: Int?,
  videoHeight: Int?,
  hdrMetadata: Boolean?,
): PlaybackItem =
  item.copy(
    videoWidth = item.videoWidth ?: videoWidth,
    videoHeight = item.videoHeight ?: videoHeight,
    hdrMetadata = if (item.hdrMetadata == true || hdrMetadata == true) true else item.hdrMetadata,
  )

data class AudiobookPlaybackInfo(
  val bookId: Long,
  val trackId: Long,
)

data class DirectAudiobookPlaybackInfo(
  val queueIdentity: String,
  val trackIdentity: String,
)

/**
 * One self-contained queue item. Keeping these values together prevents URI/title/network path
 * lists from drifting out of alignment when a queue is moved or played in the background.
 */
data class PlaybackItem(
  val stableId: String,
  val originalUri: String,
  val playableUri: String = originalUri,
  val title: String? = null,
  val artist: String? = null,
  val mimeType: String? = null,
  val headers: Map<String, String> = emptyMap(),
  val networkSource: NetworkPlaybackSource? = null,
  val playlistItemId: Int? = null,
  val artworkUri: String? = null,
  val durationSeconds: Int? = null,
  val audiobook: AudiobookPlaybackInfo? = null,
  val directAudiobook: DirectAudiobookPlaybackInfo? = null,
  /** Dimensions supplied by external launchers when the stream URL has no descriptive filename. */
  val videoWidth: Int? = null,
  val videoHeight: Int? = null,
  /** HDR signal supplied by external launchers (for example, Jellyfin). */
  val hdrMetadata: Boolean? = null,
  /** File index inside a multi-file torrent; lets a series episode restart its stream. */
  val torrentFileIndex: Int? = null,
  /**
   * Stable library path (file path or server item id) for favourites, when it differs from the
   * playback URI. Stream URLs carry session tokens, so favouriting by originalUri would never
   * match the library entry the liked-songs list shows.
   */
  val favoritePath: String? = null,
  /**
   * Album title known by the music library scanner. Shared MediaStore artwork classification
   * must use the same evidence on playback consumers instead of re-reading only disk tags.
   */
  val albumTitle: String? = null,
) {
  /** True while this torrent episode still points at its magnet/torrent source instead of a live stream URL. */
  fun requiresTorrentResolution(): Boolean = torrentFileIndex != null && playableUri == originalUri

  companion object {
    fun fromUri(
      uri: String,
      stableId: String? = null,
      playableUri: String = uri,
      title: String? = null,
      artist: String? = null,
      mimeType: String? = null,
      headers: Map<String, String> = emptyMap(),
      networkSource: NetworkPlaybackSource? = null,
      playlistItemId: Int? = null,
      artworkUri: String? = null,
      durationSeconds: Int? = null,
      favoritePath: String? = null,
      albumTitle: String? = null,
      audiobook: AudiobookPlaybackInfo? = null,
      videoWidth: Int? = null,
      videoHeight: Int? = null,
      hdrMetadata: Boolean? = null,
    ): PlaybackItem =
      PlaybackItem(
        stableId =
          stableId
            ?: networkSource?.let { PlaybackIdentity.forNetwork(it.connectionId, it.relativePath) }
            ?: PlaybackIdentity.forUri(uri),
        originalUri = uri,
        playableUri = playableUri,
        title = title,
        artist = artist,
        mimeType = mimeType,
        headers = headers,
        networkSource = networkSource,
        playlistItemId = playlistItemId,
        artworkUri = artworkUri,
        durationSeconds = durationSeconds,
        favoritePath = favoritePath,
        albumTitle = albumTitle,
        audiobook = audiobook,
        videoWidth = videoWidth,
        videoHeight = videoHeight,
        hdrMetadata = hdrMetadata,
      )
  }
}

internal enum class DeclaredPlaybackMediaKind {
  AUDIO,
  VIDEO,
  UNKNOWN,
}

internal fun PlaybackItem.declaredMediaKind(videoHint: Boolean = false): DeclaredPlaybackMediaKind {
  if (mimeType?.startsWith("audio/", ignoreCase = true) == true) return DeclaredPlaybackMediaKind.AUDIO
  if (mimeType?.startsWith("video/", ignoreCase = true) == true) return DeclaredPlaybackMediaKind.VIDEO

  if (HttpUtils.isMusicStreamingUrl(originalUri) || HttpUtils.isMusicStreamingUrl(playableUri)) {
    return DeclaredPlaybackMediaKind.AUDIO
  }
  val extensions =
    sequenceOf(originalUri, playableUri, title)
      .filterNotNull()
      .map(String::fileExtension)
      .filter(String::isNotBlank)
      .toSet()
  if (extensions.any { ext -> ext in FileTypeUtils.VIDEO_EXTENSIONS || ext == VCD_DAT_EXTENSION }) {
    return DeclaredPlaybackMediaKind.VIDEO
  }
  if (extensions.any(FileTypeUtils.AUDIO_EXTENSIONS::contains)) return DeclaredPlaybackMediaKind.AUDIO
  if (sequenceOf(originalUri, playableUri).any { candidate ->
      candidate.contains("/Audio/", ignoreCase = true) ||
        candidate.contains("includeItemTypes=Audio", ignoreCase = true)
    }) {
    return DeclaredPlaybackMediaKind.AUDIO
  }
  if (videoHint) return DeclaredPlaybackMediaKind.VIDEO
  return DeclaredPlaybackMediaKind.UNKNOWN
}

internal fun PlaybackItem.isDefinitelyAudioOnly(): Boolean =
  declaredMediaKind() == DeclaredPlaybackMediaKind.AUDIO

/** Audiobooks retain their existing resume owner; ordinary audio must not use video-state rows. */
internal fun PlaybackItem.usesDedicatedAudioState(): Boolean =
  isDefinitelyAudioOnly() && audiobook == null && directAudiobook == null

/** Internal network-browser items have trusted direct-media provenance even without MIME/extension. */
internal fun PlaybackItem.isTrustedNetworkVideoSource(): Boolean =
  networkSource != null && declaredMediaKind() != DeclaredPlaybackMediaKind.AUDIO

/** The optional MKV tail-duration compatibility probe can add an EOF seek to HTTP playback. */
internal fun shouldSkipRemoteMkvDurationProbe(playableUri: String): Boolean =
  playableUri.startsWith("http://", ignoreCase = true) || playableUri.startsWith("https://", ignoreCase = true)

/** Local files should not wait for a network-cache pause before playback starts. */
internal fun shouldPauseForCache(item: PlaybackItem, playableUri: String = item.playableUri): Boolean {
  if (item.networkSource != null || item.torrentFileIndex != null) return true
  val localSchemes = setOf("file", "content", "fd", "fdclose")
  return sequenceOf(item.originalUri, item.playableUri, playableUri).any { candidate ->
    val scheme = runCatching { URI(candidate.trim()).scheme?.lowercase(Locale.ROOT) }.getOrNull()
    scheme != null && scheme !in localSchemes
  }
}

internal fun shouldBypassNativeReadCache(uri: String): Boolean {
  if (uri.isBlank()) return false
  val scheme = runCatching { URI(uri.trim()).scheme?.lowercase(Locale.ROOT) }.getOrNull()
  return scheme == null || scheme == "file" || scheme == "content"
}

internal data class VideoScaleFactors(val x: Float, val y: Float)

internal fun videoScaleFactors(
  zoom: Float,
  horizontalFlip: Boolean,
  verticalFlip: Boolean,
): VideoScaleFactors {
  val scale = 2f.pow(zoom.coerceIn(-1f, 3f))
  return VideoScaleFactors(
    x = if (horizontalFlip) -scale else scale,
    y = if (verticalFlip) -scale else scale,
  )
}

/**
 * Auto engine uses Native for HDR-family video because Media3 preserves HDR/Dolby Vision output;
 * ordinary video continues to use MPV. The queued item carries the server/file metadata and title
 * labels available before the decoder is started.
 */
internal fun PlaybackItem.isHdrOrDolbyVision(): Boolean {
  if (hdrMetadata == true) return true
  return isHdrOrDolbyVisionMetadata(
    title,
    mimeType,
    originalUri.mediaUriLeaf(),
    playableUri.mediaUriLeaf(),
  )
}

internal fun isHdrOrDolbyVisionMetadata(vararg values: String?): Boolean =
  values.filterNotNull().any { value -> HDR_MARKERS.any { marker -> value.contains(marker, ignoreCase = true) } }

private fun String.mediaUriLeaf(): String =
  substringBefore('?')
    .substringBefore('#')
    .substringAfterLast('/')

/** Native cannot open a webpage URL as media; keep it on MPV until yt-dlp resolves a stream. */
internal fun PlaybackItem.requiresWebPageResolutionBeforeNative(videoHint: Boolean = false): Boolean {
  if (requiresTorrentResolution()) return true
  // Only trusted, already-direct media paths may supply this hint (for example a playable Stream
  // result or a yt-dlp-resolved video). Generic extensionless HTTP links remain webpages.
  if (videoHint) return false
  val url = playableUri.trim()
  if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
    return false
  }

  val mime = mimeType?.trim()?.lowercase(Locale.ROOT)
  if (mime?.startsWith("video/") == true && mime != "video/*") return false
  if (mime in setOf("application/vnd.apple.mpegurl", "application/x-mpegurl", "application/dash+xml")) return false

  val extension = url.substringBefore('?').substringBefore('#').fileExtension()
  return extension !in FileTypeUtils.VIDEO_EXTENSIONS && extension !in setOf("m3u8", "mpd")
}

/** Native cannot open a ZIP entry: only mpv's libarchive demuxer reads `archive://` sources. */
internal fun PlaybackItem.requiresArchiveEngine(): Boolean =
  playableUri.startsWith("archive://", ignoreCase = true)

/** VCD MPEG-1 `.dat` files need MPV: Media3 opens them as audio-only and drops the video. */
internal fun PlaybackItem.requiresVcdDatEngine(): Boolean {
  val hasDatExtension =
    sequenceOf(originalUri, playableUri, title)
      .filterNotNull()
      .any { it.fileExtension().equals(VCD_DAT_EXTENSION, ignoreCase = true) }
  if (!hasDatExtension) return false
  val mime = mimeType?.trim()?.lowercase(Locale.ROOT).orEmpty()
  // A known non-MPEG stream type (for example an MP4 opened through an external intent with a
  // `.dat` name) describes the real media, so it can still use Native. Treat a missing or generic
  // wildcard MIME type as unknown so an externally launched VCD DAT keeps using MPV.
  if (mime.isEmpty() || mime == "*/*") return true
  return mime in VCD_DAT_MIME_TYPES
}

internal fun resolvePlaybackEngineMode(
  configuredEngine: PlaybackEngineMode,
  item: PlaybackItem,
  videoHint: Boolean = false,
): PlaybackEngineMode {
  if (item.requiresArchiveEngine()) return PlaybackEngineMode.MPV
  if (item.requiresVcdDatEngine()) return PlaybackEngineMode.MPV
  if (item.requiresWebPageResolutionBeforeNative(videoHint)) return PlaybackEngineMode.MPV
  return when (configuredEngine) {
    PlaybackEngineMode.AUTO -> if (item.isHdrOrDolbyVision()) PlaybackEngineMode.NATIVE else PlaybackEngineMode.MPV
    else -> configuredEngine
  }
}

/** AUTO keeps ordinary video on MPV and selects Native for identifiable 4K HDR media. */
internal fun PlaybackItem.isAutoNativeCandidate(): Boolean {
  if (!isHdrOrDolbyVision()) return false
  if ((videoWidth ?: 0) >= UHD_MIN_DIMENSION || (videoHeight ?: 0) >= UHD_MIN_DIMENSION) return true
  val metadata =
    sequenceOf(title, mimeType, originalUri.mediaUriLeaf(), playableUri.mediaUriLeaf())
      .filterNotNull()
      .joinToString(" ")
  return UHD_MARKERS.any { marker -> metadata.contains(marker, ignoreCase = true) }
}

private const val VCD_DAT_EXTENSION = "dat"
private val VCD_DAT_MIME_TYPES =
  setOf("video/mpeg", "video/mp2p", "application/octet-stream", "video/*")

private val HDR_MARKERS =
  setOf("dolby vision", "dolby-vision", "dolbyvision", "dovi", "hdr10+", "hdr10", "hdr", "hlg")

private const val UHD_MIN_DIMENSION = 2160
private val UHD_MARKERS = setOf("4k", "2160p", "2160", "uhd")

internal enum class PlaybackVideoSelection {
  DISABLED,
  IMMEDIATE,
  DEFERRED,
}

internal fun PlaybackItem.videoSelection(surfaceAttached: Boolean): PlaybackVideoSelection =
  when (declaredMediaKind()) {
    DeclaredPlaybackMediaKind.AUDIO -> PlaybackVideoSelection.DISABLED
    DeclaredPlaybackMediaKind.VIDEO,
    DeclaredPlaybackMediaKind.UNKNOWN,
    -> if (surfaceAttached) PlaybackVideoSelection.IMMEDIATE else PlaybackVideoSelection.DEFERRED
  }

data class PlaybackQueueState(
  val items: List<PlaybackItem> = emptyList(),
  val currentIndex: Int = -1,
  val isExplicitQueue: Boolean = false,
  val isM3u: Boolean = false,
  val repeatMode: RepeatMode = RepeatMode.OFF,
  val shuffleEnabled: Boolean = false,
  val shuffleOrder: List<Int> = emptyList(),
  val shufflePosition: Int = -1,
) {
  val currentItem: PlaybackItem?
    get() = items.getOrNull(currentIndex)

  val hasItems: Boolean
    get() = items.isNotEmpty()
}

internal object PlaybackQueueReducer {
  fun replace(
    previous: PlaybackQueueState,
    items: List<PlaybackItem>,
    requestedIndex: Int,
    isExplicitQueue: Boolean,
    isM3u: Boolean,
  ): PlaybackQueueState {
    if (items.isEmpty()) {
      return previous.copy(
        items = emptyList(),
        currentIndex = -1,
        isExplicitQueue = false,
        isM3u = false,
        shuffleOrder = emptyList(),
        shufflePosition = -1,
      )
    }

    val index = requestedIndex.coerceIn(items.indices)
    return rebuildShuffle(
      previous.copy(
        items = items.toList(),
        currentIndex = index,
        isExplicitQueue = isExplicitQueue,
        isM3u = isM3u,
      ),
    )
  }

  fun select(
    previous: PlaybackQueueState,
    index: Int,
  ): PlaybackQueueState? {
    if (index !in previous.items.indices) return null
    val selected = previous.copy(currentIndex = index)
    if (!selected.shuffleEnabled) return selected

    val existingPosition = selected.shuffleOrder.indexOf(index)
    return if (existingPosition >= 0) {
      selected.copy(shufflePosition = existingPosition)
    } else {
      rebuildShuffle(selected)
    }
  }

  fun replaceCurrentItemIfUnchanged(
    previous: PlaybackQueueState,
    expectedItem: PlaybackItem?,
    replacement: PlaybackItem,
  ): PlaybackQueueState {
    val currentItem = previous.currentItem
    if (
      currentItem != expectedItem ||
      currentItem?.stableId != replacement.stableId
    ) {
      return previous
    }
    return previous.copy(
      items = previous.items.toMutableList().apply { set(previous.currentIndex, replacement) },
    )
  }

  fun move(
    previous: PlaybackQueueState,
    from: Int,
    to: Int,
  ): PlaybackQueueState? {
    if (from !in previous.items.indices || to !in previous.items.indices) return null
    if (from == to) return previous

    val reordered = previous.items.toMutableList()
    reordered.add(to, reordered.removeAt(from))
    val newCurrentIndex =
      when {
        from == previous.currentIndex -> to
        from < previous.currentIndex && to >= previous.currentIndex -> previous.currentIndex - 1
        from > previous.currentIndex && to <= previous.currentIndex -> previous.currentIndex + 1
        else -> previous.currentIndex
      }

    return rebuildShuffle(previous.copy(items = reordered, currentIndex = newCurrentIndex))
  }

  fun insertNext(
    previous: PlaybackQueueState,
    additions: List<PlaybackItem>,
  ): PlaybackQueueState? = insert(previous, additions, playNext = true)

  fun append(
    previous: PlaybackQueueState,
    additions: List<PlaybackItem>,
  ): PlaybackQueueState? = insert(previous, additions, playNext = false)

  fun setRepeatMode(
    previous: PlaybackQueueState,
    repeatMode: RepeatMode,
  ): PlaybackQueueState = previous.copy(repeatMode = repeatMode)

  fun setShuffleEnabled(
    previous: PlaybackQueueState,
    enabled: Boolean,
  ): PlaybackQueueState =
    if (previous.shuffleEnabled == enabled) {
      previous
    } else if (enabled) {
      rebuildShuffle(previous.copy(shuffleEnabled = true))
    } else {
      previous.copy(
        shuffleEnabled = false,
        shuffleOrder = emptyList(),
        shufflePosition = -1,
      )
    }

  fun next(previous: PlaybackQueueState): PlaybackQueueState? = advance(previous, forward = true)

  fun previous(previous: PlaybackQueueState): PlaybackQueueState? = advance(previous, forward = false)

  fun hasNext(previous: PlaybackQueueState): Boolean = peek(previous, forward = true) != null

  fun hasPrevious(previous: PlaybackQueueState): Boolean = peek(previous, forward = false) != null

  fun peekNext(previous: PlaybackQueueState): PlaybackItem? = peek(previous, forward = true)

  fun peekPrevious(previous: PlaybackQueueState): PlaybackItem? = peek(previous, forward = false)

  private fun advance(
    previous: PlaybackQueueState,
    forward: Boolean,
  ): PlaybackQueueState? {
    if (previous.items.isEmpty()) return null

    val prepared = if (previous.shuffleEnabled && previous.shuffleOrder.size != previous.items.size) {
      rebuildShuffle(previous)
    } else {
      previous
    }

    val nextIndex = peekIndex(prepared, forward) ?: return null
    return if (prepared.shuffleEnabled) {
      prepared.copy(
        currentIndex = prepared.shuffleOrder[nextIndex],
        shufflePosition = nextIndex,
      )
    } else {
      prepared.copy(currentIndex = nextIndex)
    }
  }

  private fun peek(
    previous: PlaybackQueueState,
    forward: Boolean,
  ): PlaybackItem? {
    if (previous.items.isEmpty()) return null
    val prepared = if (previous.shuffleEnabled && previous.shuffleOrder.size != previous.items.size) {
      rebuildShuffle(previous)
    } else {
      previous
    }
    val nextIndex = peekIndex(prepared, forward) ?: return null
    val itemIndex = if (prepared.shuffleEnabled) prepared.shuffleOrder[nextIndex] else nextIndex
    return prepared.items.getOrNull(itemIndex)
  }

  private fun peekIndex(
    state: PlaybackQueueState,
    forward: Boolean,
  ): Int? {
    val position = if (state.shuffleEnabled) state.shufflePosition else state.currentIndex
    val lastIndex = if (state.shuffleEnabled) state.shuffleOrder.lastIndex else state.items.lastIndex
    if (position !in 0..lastIndex) return null

    return if (forward) {
      when {
        position < lastIndex -> position + 1
        state.repeatMode == RepeatMode.ALL -> 0
        else -> null
      }
    } else {
      when {
        position > 0 -> position - 1
        state.repeatMode == RepeatMode.ALL -> lastIndex
        else -> null
      }
    }
  }

  private fun insert(
    previous: PlaybackQueueState,
    additions: List<PlaybackItem>,
    playNext: Boolean,
  ): PlaybackQueueState? {
    if (additions.isEmpty() || previous.currentIndex !in previous.items.indices) return null

    if (!previous.shuffleEnabled) {
      val insertionIndex = if (playNext) previous.currentIndex + 1 else previous.items.size
      val items = previous.items.toMutableList().apply { addAll(insertionIndex, additions) }
      return previous.copy(
        items = items,
        isExplicitQueue = true,
        isM3u = false,
      )
    }

    val prepared =
      if (previous.shuffleOrder.size == previous.items.size) {
        previous
      } else {
        rebuildShuffle(previous)
      }
    val firstAddedIndex = prepared.items.size
    val addedIndexes = additions.indices.map { firstAddedIndex + it }
    val insertionPosition =
      if (playNext) {
        (prepared.shufflePosition + 1).coerceIn(0, prepared.shuffleOrder.size)
      } else {
        prepared.shuffleOrder.size
      }
    val shuffleOrder = prepared.shuffleOrder.toMutableList().apply { addAll(insertionPosition, addedIndexes) }
    return prepared.copy(
      items = prepared.items + additions,
      isExplicitQueue = true,
      isM3u = false,
      shuffleOrder = shuffleOrder,
    )
  }

  private fun rebuildShuffle(state: PlaybackQueueState): PlaybackQueueState {
    if (!state.shuffleEnabled || state.items.isEmpty()) {
      return state.copy(shuffleOrder = emptyList(), shufflePosition = -1)
    }
    val currentIndex = state.currentIndex.coerceIn(state.items.indices)
    val remaining = state.items.indices.filter { it != currentIndex }.shuffled()
    return state.copy(
      currentIndex = currentIndex,
      shuffleOrder = listOf(currentIndex) + remaining,
      shufflePosition = 0,
    )
  }
}

internal fun isPlaybackStateWatched(
  playbackState: PlaybackStateEntity?,
  durationSeconds: Long,
  watchedThreshold: Int,
): Boolean {
  if (playbackState?.hasBeenWatched == true) return true
  if (playbackState == null || durationSeconds <= 0L || watchedThreshold <= 0) return false
  val progress =
    playbackState.lastPosition.coerceAtLeast(0).toFloat() / durationSeconds.toFloat()
  return progress >= watchedThreshold / 100f
}

object PlaybackIdentity {
  private const val VERSION_PREFIX = "media:v2:"

  fun forNetwork(
    connectionId: Long,
    relativePath: String,
  ): String = digest("network\u0000$connectionId\u0000${normalizeNetworkPath(relativePath)}")

  fun forUri(uri: String): String = digest("uri\u0000${canonicalizeUri(uri)}")

  /** Gives every URI representation of the same local file one playback-state key. */
  fun forLocalPath(path: String): String = digest("local\u0000${normalizeLocalPath(path)}")

  /** All persisted v2 keys that older launches may have used for the same local file. */
  fun localPathAliases(path: String): Set<String> =
    if (path.isBlank()) {
      emptySet()
    } else {
      linkedSetOf(forLocalPath(path), forUri(path), forUri("file://$path"))
    }

  fun forTorrent(
    infoHash: String,
    fileIndex: Int,
  ): String = digest("torrent\u0000${infoHash.trim().lowercase(Locale.ROOT)}\u0000$fileIndex")

  private fun digest(value: String): String {
    val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
    return VERSION_PREFIX +
      bytes.joinToString(separator = "") { byte ->
        (byte.toInt() and 0xff).toString(16).padStart(2, '0')
      }
  }

  private fun normalizeNetworkPath(path: String): String {
    val normalized = path.replace('\\', '/').split('/').fold(mutableListOf<String>()) { parts, part ->
      when (part) {
        "", "." -> Unit
        ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
        else -> parts += part
      }
      parts
    }
    return normalized.joinToString("/")
  }

  private fun normalizeLocalPath(path: String): String =
    runCatching { URI(null, null, path.replace('\\', '/'), null).normalize().path }
      .getOrDefault(path.replace('\\', '/'))
      .trim()

  private fun canonicalizeUri(raw: String): String {
    val parsed = runCatching { URI(raw) }.getOrNull() ?: return raw.trim()
    val scheme = parsed.scheme?.lowercase(Locale.ROOT)
    if (scheme != "http" && scheme != "https") return parsed.normalize().toString()

    val host = parsed.host?.lowercase(Locale.ROOT)
    val port =
      parsed.port.takeUnless { port ->
        port == -1 || (scheme == "http" && port == 80) || (scheme == "https" && port == 443)
      } ?: -1
    return runCatching {
      URI(
        scheme,
        null,
        host,
        port,
        parsed.path.ifBlank { "/" },
        parsed.query,
        null,
      ).normalize().toString()
    }.getOrDefault(raw.trim())
  }
}
