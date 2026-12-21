/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.utils.media

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import app.infinity.mpvz.domain.media.model.Video
import app.infinity.mpvz.domain.torrent.isTorrentSource
import app.infinity.mpvz.ui.player.PlaybackIdentity
import app.infinity.mpvz.ui.player.PlaybackItem
import app.infinity.mpvz.ui.player.PlayerActivity
import app.infinity.mpvz.ui.player.PlayerLookupHints
import app.infinity.mpvz.ui.player.PreparedPlaybackLaunchStore
import app.infinity.mpvz.ui.player.isHdrOrDolbyVisionMetadata
import app.infinity.mpvz.ui.torrent.TorrentSelectionActivity
import app.infinity.mpvz.utils.storage.FileTypeUtils
import `is`.xyz.mpv.Utils
import java.io.File
import kotlin.math.pow

data class PlaybackSubtitleTrack(
  val url: String,
  val label: String = "",
  val languageCode: String? = null,
  val forced: Boolean = false,
)

/**
 * Central entry point for video playback operations.
 *
 * ## Architecture
 *
 * **MediaUtils.playFile()** - High-level API (this class)
 * - Called by UI components (Video List, FAB buttons, dialogs)
 * - Creates Intent and launches PlayerActivity
 * - Handles Video objects, URI strings, and file paths
 *
 * **BaseMPVView.playFile()** - Low-level MPV control (library)
 * - Called internally by PlayerActivity.onCreate()
 * - **Do not call directly from UI code**
 *
 * ## Flow
 * ```
 * UI → MediaUtils.playFile() → Intent → PlayerActivity → BaseMPVView.playFile() → MPV
 * ```
 *
 * ## Special Cases
 * External apps use ACTION_SEND/ACTION_VIEW intents directly to PlayerActivity,
 * bypassing MediaUtils.
 */
object MediaUtils {
  fun playFiles(
    videos: List<Video>,
    context: Context,
    startIndex: Int = 0,
    launchSource: String = "playlist",
  ) {
    if (videos.isEmpty()) return
    val selectedIndex = startIndex.coerceIn(videos.indices)
    if (videos.size == 1) {
      val video = videos.single()
      startBackgroundWork("media-hdr-probe") { playFile(video, context, launchSource) }
      return
    }

    val appContext = context.applicationContext
    startBackgroundWork("media-hdr-probe") {
      val queueItems = videos.map { video -> buildQueueItem(appContext, video) }
      val launchToken =
        PreparedPlaybackLaunchStore.stage(
          items = queueItems,
          currentIndex = selectedIndex,
          isExplicitQueue = true,
        )
      val selected = videos[selectedIndex]
      val intent =
        Intent(Intent.ACTION_VIEW, selected.uri).apply {
          setClass(appContext, PlayerActivity::class.java)
          addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
          putExtra("internal_launch", true)
          putExtra(PlayerActivity.EXTRA_PREPARED_PLAYBACK_QUEUE, true)
          putExtra(PlayerActivity.EXTRA_PREPARED_PLAYBACK_TOKEN, launchToken)
          putExtra("playlist_index", selectedIndex)
          putExtra("launch_source", launchSource)
          putExtra("is_audio", selected.isAudio)
          putExtra("title", selected.displayName)
          putExtra("local_media_path", selected.path)
          putExtra(PlayerActivity.EXTRA_VIDEO_WIDTH, selected.width)
          putExtra(PlayerActivity.EXTRA_VIDEO_HEIGHT, selected.height)
          putExtra(
            "is_hdr",
            isHdrOrDolbyVisionMetadata(
              selected.title,
              selected.displayName,
              selected.videoCodec,
              selected.videoCodecMimeType,
            ) || queueItems[selectedIndex].hdrMetadata == true,
          )
        }
      startActivityOnMain(appContext, intent)
    }
  }

  private fun buildQueueItem(context: Context, video: Video): PlaybackItem =
    PlaybackItem.fromUri(
      uri = video.uri.toString(),
      stableId = video.path.takeIf(String::isNotBlank)?.let(PlaybackIdentity::forLocalPath),
      title = video.displayName,
      mimeType = video.mimeType,
      hdrMetadata =
        isHdrOrDolbyVisionMetadata(
          video.title,
          video.displayName,
          video.videoCodec,
          video.videoCodecMimeType,
        ) || (!video.isAudio && LocalHdrProbe.isHdr(context, video.uri)),
    )

  private fun startBackgroundWork(name: String, block: () -> Unit) {
    Thread(block, name).apply { isDaemon = true }.start()
  }

  private fun startActivityOnMain(context: Context, intent: Intent) {
    if (Looper.myLooper() == Looper.getMainLooper()) {
      context.startActivity(intent)
    } else {
      Handler(Looper.getMainLooper()).post { context.startActivity(intent) }
    }
  }

  /**
   * Play video content from any source.
   *
   * Supports:
   * - Video objects (from media library)
   * - URI strings (http://, content://, file://)
   * - File paths (absolute or relative)
   *
   * @param source Video object, URI string, android.net.Uri, or file path
   * @param launchSource Analytics identifier (e.g., "open_file", "recently_played")
   */
  fun playFile(
    source: Any,
    context: Context,
    launchSource: String? = null,
    title: String? = null,
    headers: Map<String, String>? = null,
    subtitles: List<Uri> = emptyList(),
    enabledSubtitles: List<Uri> = emptyList(),
    subtitleTracks: List<PlaybackSubtitleTrack> = emptyList(),
    lookupHints: PlayerLookupHints = PlayerLookupHints(),
    torrentFileIndex: Int? = null,
    torrentPreparationId: String? = null,
    mediaDescription: String? = null,
    posterUrl: String? = null,
    backdropUrl: String? = null,
    playlist: List<Uri> = emptyList(),
    playlistIndex: Int = 0,
    playlistTitles: List<String> = emptyList(),
    playlistArtists: List<String> = emptyList(),
    playlistArtworkUrls: List<String> = emptyList(),
    isAudio: Boolean = false,
    playlistDurationsSeconds: List<Int> = emptyList(),
    preparedQueueItems: List<PlaybackItem> = emptyList(),
    videoWidth: Int? = null,
    videoHeight: Int? = null,
    isHdr: Boolean? = null,
  ) {
    if (source is Video && Looper.myLooper() == Looper.getMainLooper()) {
      // LocalHdrProbe reads file headers through MediaExtractor; keep it off the UI thread.
      startBackgroundWork("media-hdr-probe") {
        playFile(
          source = source,
          context = context,
          launchSource = launchSource,
          title = title,
          headers = headers,
          subtitles = subtitles,
          enabledSubtitles = enabledSubtitles,
          subtitleTracks = subtitleTracks,
          lookupHints = lookupHints,
          torrentFileIndex = torrentFileIndex,
          torrentPreparationId = torrentPreparationId,
          mediaDescription = mediaDescription,
          posterUrl = posterUrl,
          backdropUrl = backdropUrl,
          playlist = playlist,
          playlistIndex = playlistIndex,
          playlistTitles = playlistTitles,
          playlistArtists = playlistArtists,
          playlistArtworkUrls = playlistArtworkUrls,
          isAudio = isAudio,
          playlistDurationsSeconds = playlistDurationsSeconds,
          preparedQueueItems = preparedQueueItems,
          videoWidth = videoWidth,
          videoHeight = videoHeight,
          isHdr = isHdr,
        )
      }
      return
    }
    val uri =
      when (source) {
        is Video -> {
          val localPath = source.path.takeIf { File(it).isFile }
          // Recents stores a durable filesystem path, while normal library playback is usually
          // launched with a MediaStore content:// URI. Playback state is keyed from the launch
          // URI, so reopening the same file as file:// created a different key and restarted at 0.
          // Resolve the path back to its MediaStore URI for history/quick-play launches so the
          // existing playback-state key (and therefore the saved position) is reused.
          val playbackUri =
            if (launchSource.isHistoryResumeLaunch() && localPath != null) {
              resolveMediaStoreUri(context, localPath, source.isAudio) ?: source.uri
            } else {
              source.uri
            }
          val intent = Intent(Intent.ACTION_VIEW, playbackUri)
          val torrentSource = playbackUri.toString().takeIf { isTorrentSource(it, source.mimeType) }
          intent.setClass(
            context,
            if (torrentSource != null && torrentFileIndex == null && torrentPreparationId == null) {
              TorrentSelectionActivity::class.java
            } else {
              PlayerActivity::class.java
            },
          )
          intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
          intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
          intent.putExtra("internal_launch", true) // Enables subtitle autoload
          localPath?.let { intent.putExtra("local_media_path", it) }
          intent.putExtra("is_audio", source.isAudio)
          intent.putExtra(PlayerActivity.EXTRA_VIDEO_WIDTH, source.width)
          intent.putExtra(PlayerActivity.EXTRA_VIDEO_HEIGHT, source.height)
          intent.putExtra(
            "is_hdr",
            isHdrOrDolbyVisionMetadata(
              source.title,
              source.displayName,
              source.videoCodec,
              source.videoCodecMimeType,
            ) || LocalHdrProbe.isHdr(context, playbackUri),
          )
          applyPlaybackExtras(
            intent = intent,
            launchSource = launchSource,
            title =
              title
                ?: source.title.takeIf { shouldForwardVideoTitle(source) && it.isNotBlank() }
                ?: source.displayName.takeIf { shouldForwardVideoTitle(source) && it.isNotBlank() }
                ?: if (launchSource != null &&
                  (launchSource.contains("playlist") || launchSource == "m3u_playlist")
                ) {
                  source.displayName
                } else {
                  null
                },
            headers = headers,
            subtitles = subtitles,
            enabledSubtitles = enabledSubtitles,
            subtitleTracks = subtitleTracks,
            lookupHints = lookupHints,
            torrentFileIndex = torrentFileIndex,
            torrentPreparationId = torrentPreparationId,
            torrentSource = torrentSource,
            mediaDescription = mediaDescription,
            posterUrl = posterUrl,
            backdropUrl = backdropUrl,
            playlist = playlist,
            playlistIndex = playlistIndex,
            playlistTitles = playlistTitles,
            playlistArtists = playlistArtists,
            playlistArtworkUrls = playlistArtworkUrls,
            isAudio = isAudio,
            playlistDurationsSeconds = playlistDurationsSeconds,
            preparedQueueItems = preparedQueueItems,
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            isHdr = isHdr,
          )
          startActivityOnMain(context, intent)
          return
        }

        is String -> {
          if (source.isBlank()) return
          // Handle file paths with # characters properly
          if (source.startsWith("/") || source.startsWith("file://")) {
            // It's a local file path - create URI safely
            val filePath =
              if (source.startsWith("file://")) {
                source.removePrefix("file://")
              } else {
                source
              }
            Uri.fromFile(java.io.File(filePath))
          } else {
            // It's likely a network URI - parse normally
            val parsedUri = source.toUri()
            parsedUri.scheme?.let { parsedUri } ?: "file://$source".toUri()
          }
        }

        is android.net.Uri -> source
        else -> {
          android.util.Log.e("MediaUtils", "Unsupported source type: ${source::class.java}")
          return
        }
      }

    val localPath =
      when {
        source is String && source.startsWith("file://", ignoreCase = true) -> source.removePrefix("file://")
        source is String && source.startsWith("/") -> source
        uri.scheme.equals("file", ignoreCase = true) -> uri.path
        else -> null
      }?.takeIf { File(it).isFile }

    val playbackUri =
      if (launchSource.isHistoryResumeLaunch() && localPath != null) {
        val isAudio = File(localPath).extension.lowercase() in FileTypeUtils.AUDIO_EXTENSIONS
        resolveMediaStoreUri(context, localPath, isAudio) ?: uri
      } else {
        uri
      }

    val intent = Intent(Intent.ACTION_VIEW, playbackUri)
    val torrentSource =
      when (source) {
        is String -> source.trim()
        is Uri -> source.toString()
        else -> playbackUri.toString()
      }.takeIf { isTorrentSource(it) }
    intent.setClass(
      context,
      if (torrentSource != null && torrentFileIndex == null && torrentPreparationId == null) {
        TorrentSelectionActivity::class.java
      } else {
        PlayerActivity::class.java
      },
    )
    intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    localPath?.let { intent.putExtra("local_media_path", it) }
    applyPlaybackExtras(
      intent = intent,
      launchSource = launchSource,
      title = title,
      headers = headers,
      subtitles = subtitles,
      enabledSubtitles = enabledSubtitles,
      subtitleTracks = subtitleTracks,
      lookupHints = lookupHints,
      torrentFileIndex = torrentFileIndex,
      torrentPreparationId = torrentPreparationId,
      torrentSource = torrentSource,
      mediaDescription = mediaDescription,
      posterUrl = posterUrl,
      backdropUrl = backdropUrl,
      playlist = playlist,
      playlistIndex = playlistIndex,
      playlistTitles = playlistTitles,
      playlistArtists = playlistArtists,
      playlistArtworkUrls = playlistArtworkUrls,
      isAudio = isAudio,
      playlistDurationsSeconds = playlistDurationsSeconds,
      preparedQueueItems = preparedQueueItems,
      videoWidth = videoWidth,
      videoHeight = videoHeight,
      isHdr = isHdr,
    )
    context.startActivity(intent)
  }

  private fun String?.isHistoryResumeLaunch(): Boolean =
    this == "recently_played" ||
      this == "recently_played_button" ||
      this == "quick_play_fab"

  @Suppress("DEPRECATION")
  private fun resolveMediaStoreUri(
    context: Context,
    filePath: String,
    isAudio: Boolean,
  ): Uri? {
    if (filePath.isBlank()) return null
    val collection =
      if (isAudio) {
        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
      } else {
        MediaStore.Video.Media.EXTERNAL_CONTENT_URI
      }

    return runCatching {
      context.contentResolver
        .query(
          collection,
          arrayOf(MediaStore.MediaColumns._ID),
          "${MediaStore.MediaColumns.DATA} = ?",
          arrayOf(filePath),
          null,
        )?.use { cursor ->
          if (!cursor.moveToFirst()) return@use null
          val idColumn = cursor.getColumnIndex(MediaStore.MediaColumns._ID)
          if (idColumn < 0) return@use null
          ContentUris.withAppendedId(collection, cursor.getLong(idColumn))
        }
    }.getOrNull()
  }

  private fun applyPlaybackExtras(
    intent: Intent,
    launchSource: String?,
    title: String?,
    headers: Map<String, String>?,
    subtitles: List<Uri>,
    enabledSubtitles: List<Uri>,
    subtitleTracks: List<PlaybackSubtitleTrack>,
    lookupHints: PlayerLookupHints,
    torrentFileIndex: Int?,
    torrentPreparationId: String?,
    torrentSource: String?,
    mediaDescription: String?,
    posterUrl: String?,
    backdropUrl: String?,
    playlist: List<Uri> = emptyList(),
    playlistIndex: Int = 0,
    playlistTitles: List<String> = emptyList(),
    playlistArtists: List<String> = emptyList(),
    playlistArtworkUrls: List<String> = emptyList(),
    isAudio: Boolean = false,
    playlistDurationsSeconds: List<Int> = emptyList(),
    preparedQueueItems: List<PlaybackItem> = emptyList(),
    videoWidth: Int? = null,
    videoHeight: Int? = null,
    isHdr: Boolean? = null,
  ) {
    if (isAudio) {
      intent.putExtra("is_audio", true)
      intent.putExtra("media_library_audio", true)
    }
    videoWidth?.takeIf { it > 0 }?.let { intent.putExtra(PlayerActivity.EXTRA_VIDEO_WIDTH, it) }
    videoHeight?.takeIf { it > 0 }?.let { intent.putExtra(PlayerActivity.EXTRA_VIDEO_HEIGHT, it) }
    isHdr?.let { intent.putExtra("is_hdr", it) }
    if (playlist.isNotEmpty()) {
      val selectedIndex = playlistIndex.coerceIn(playlist.indices)
      val queueItems =
        preparedQueueItems.takeIf {
          it.size == playlist.size && it.getOrNull(selectedIndex)?.playableUri == playlist[selectedIndex].toString()
        } ?: playlist.mapIndexed { index, uri ->
          PlaybackItem.fromUri(
            uri = uri.toString(),
            title = playlistTitles.getOrNull(index),
            artist = playlistArtists.getOrNull(index),
            mimeType = if (isAudio) "audio/*" else "video/*",
            headers = headers.orEmpty(),
            artworkUri =
              playlistArtworkUrls.getOrNull(index)?.takeIf(String::isNotBlank)
                ?: posterUrl?.takeIf { index == selectedIndex },
            durationSeconds = playlistDurationsSeconds.getOrNull(index)?.takeIf { it > 0 },
            videoWidth = videoWidth?.takeIf { index == selectedIndex },
            videoHeight = videoHeight?.takeIf { index == selectedIndex },
            hdrMetadata = isHdr?.takeIf { index == selectedIndex },
          )
        }
      val launchToken =
        PreparedPlaybackLaunchStore.stage(
          items = queueItems,
          currentIndex = selectedIndex,
          isExplicitQueue = true,
        )
      intent.putExtra("internal_launch", true)
      intent.putExtra(PlayerActivity.EXTRA_PREPARED_PLAYBACK_QUEUE, true)
      intent.putExtra(PlayerActivity.EXTRA_PREPARED_PLAYBACK_TOKEN, launchToken)
      intent.putExtra("playlistIndex", selectedIndex)
      intent.putExtra("playlist_index", selectedIndex)
    }
    launchSource?.let { intent.putExtra("launch_source", it) }
    title?.let {
      intent.putExtra("title", it)
      intent.putExtra(EXTRA_MEDIA_TITLE, it)
    }
    torrentFileIndex?.takeIf { it >= 0 }?.let { intent.putExtra(EXTRA_TORRENT_FILE_INDEX, it) }
    torrentPreparationId?.takeIf { it.isNotBlank() }?.let { intent.putExtra(EXTRA_TORRENT_PREPARATION_ID, it) }
    torrentSource?.takeIf { it.isNotBlank() }?.let { intent.putExtra(EXTRA_TORRENT_SOURCE, it) }
    mediaDescription?.takeIf { it.isNotBlank() }?.let { intent.putExtra(EXTRA_MEDIA_DESCRIPTION, it) }
    posterUrl?.takeIf { it.isNotBlank() }?.let { intent.putExtra(EXTRA_MEDIA_POSTER_URL, it) }
    backdropUrl?.takeIf { it.isNotBlank() }?.let { intent.putExtra(EXTRA_MEDIA_BACKDROP_URL, it) }
    lookupHints.canonicalTitle?.takeIf { it.isNotBlank() }?.let { intent.putExtra("introdb_title", it) }
    lookupHints.imdbId?.takeIf { it.isNotBlank() }?.let { intent.putExtra("introdb_imdb_id", it) }
    lookupHints.tmdbId?.let { intent.putExtra("introdb_tmdb_id", it) }
    lookupHints.mediaType?.takeIf { it.isNotBlank() }?.let { intent.putExtra("introdb_media_type", it) }
    lookupHints.season?.let { intent.putExtra("introdb_season", it) }
    lookupHints.episode?.let { intent.putExtra("introdb_episode", it) }

    if (!headers.isNullOrEmpty()) {
      // PlayerActivity expects a flat array: [key1, value1, key2, value2, ...]
      val flat = headers.entries.flatMap { listOf(it.key, it.value) }.toTypedArray()
      intent.putExtra("headers", flat)
    }

    val effectiveSubtitleTracks =
      if (subtitleTracks.isNotEmpty()) {
        subtitleTracks.mapNotNull { track ->
          track.url
            .takeIf { it.isNotBlank() }
            ?.let(Uri::parse)
            ?.let { uri -> uri to track }
        }
      } else {
        subtitles.map { uri ->
          uri to
            PlaybackSubtitleTrack(
              url = uri.toString(),
              label = "",
              languageCode = null,
            )
        }
      }

    if (effectiveSubtitleTracks.isNotEmpty()) {
      intent.putExtra("subs", effectiveSubtitleTracks.map { it.first }.toTypedArray())
      intent.putExtra(
        "subs.name",
        effectiveSubtitleTracks.map { (_, track) -> track.label.ifBlank { "" } }.toTypedArray(),
      )
      intent.putExtra(
        "subs.titles",
        effectiveSubtitleTracks.map { (_, track) -> track.label.ifBlank { "" } }.toTypedArray(),
      )
      intent.putExtra(
        "subs.langs",
        effectiveSubtitleTracks.map { (_, track) -> track.languageCode.orEmpty() }.toTypedArray(),
      )
    }

    val subtitleUris = effectiveSubtitleTracks.map { it.first }
    val enabled = enabledSubtitles.filter(subtitleUris::contains)
    if (enabled.isNotEmpty()) {
      intent.putExtra("subs.enable", enabled.toTypedArray())
    }
  }

  private fun shouldForwardVideoTitle(source: Video): Boolean {
    if (source.isAudio) return true
    val scheme = source.uri.scheme?.lowercase() ?: return false
    return scheme !in setOf("file", "content", "android.resource")
  }

  const val EXTRA_TORRENT_SOURCE = "torrent_source"
  const val EXTRA_TORRENT_FILE_INDEX = "torrent_file_index"
  const val EXTRA_TORRENT_PREPARATION_ID = "torrent_preparation_id"
  const val EXTRA_MEDIA_TITLE = "torrent_media_title"
  const val EXTRA_MEDIA_DESCRIPTION = "torrent_media_description"
  const val EXTRA_MEDIA_POSTER_URL = "torrent_media_poster_url"
  const val EXTRA_MEDIA_BACKDROP_URL = "torrent_media_backdrop_url"

  /**
   * Validate URL structure and protocol support.
   * Checks only URL format and MPV protocol support (http, https, rtsp, rtmp, etc.).
   * Network errors are detected when MPV attempts to open the stream.
   */
  fun isURLValid(url: String): Boolean =
    isTorrentSource(url) ||
      url.toUri().let { uri ->
        val structureOk =
          uri.isHierarchical && !uri.isRelative && (!uri.host.isNullOrBlank() || !uri.path.isNullOrBlank())
        structureOk && Utils.PROTOCOLS.contains(uri.scheme)
      }

  /**
   * Share videos via system share sheet.
   *
   * Uses ACTION_SEND for single video, ACTION_SEND_MULTIPLE for multiple videos.
   */
  fun shareVideos(
    context: Context,
    videos: List<Video>,
  ) {
    if (videos.isEmpty()) {
      android.util.Log.w("MediaUtils", "Cannot share: video list is empty")
      return
    }

    fun toSharableUri(v: Video): android.net.Uri? =
      v.uri.takeIf { it.scheme.equals("content", true) } ?: run {
        try {
          FileProvider.getUriForFile(context, "${context.packageName}.provider", File(v.path))
        } catch (e: IllegalArgumentException) {
          android.util.Log.e("MediaUtils", "FileProvider failed for ${v.path}: ${e.message}")
          null
        } catch (e: Exception) {
          android.util.Log.e("MediaUtils", "Failed to generate URI for ${v.path}", e)
          null
        }
      }

    val uris = videos.mapNotNull { toSharableUri(it) }

    if (uris.isEmpty()) {
      android.util.Log.w("MediaUtils", "Cannot share: no valid URIs generated for any videos")
      return
    }

    if (uris.size < videos.size) {
      android.util.Log.w("MediaUtils", "Only ${uris.size}/${videos.size} videos could be shared")
    }

    val intent =
      if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).apply {
          type = "video/*"
          putExtra(Intent.EXTRA_STREAM, uris.first())
          putExtra(Intent.EXTRA_SUBJECT, videos.first().displayName)
          putExtra(Intent.EXTRA_TITLE, videos.first().displayName)
          clipData = android.content.ClipData.newRawUri(videos.first().displayName, uris.first())
          addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
      } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).apply {
          type = "video/*"
          putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
          putExtra(Intent.EXTRA_SUBJECT, "Sharing ${uris.size} videos")
          val clip = android.content.ClipData.newRawUri(videos.first().displayName, uris.first())
          uris.drop(1).forEach { u -> clip.addItem(android.content.ClipData.Item(u)) }
          clipData = clip
          addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
      }

    context.startActivity(
      Intent.createChooser(
        intent,
        if (uris.size == 1) "Share video" else "Share ${uris.size} videos",
      ),
    )
  }

  fun formatFileSize(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB")
    val digitGroups = (kotlin.math.ln(bytes.toDouble()) / kotlin.math.ln(1024.0)).toInt().coerceIn(0, units.size - 1)
    return "${java.text.DecimalFormat("#,##0.#").format(bytes / 1024.0.pow(digitGroups))} ${units[digitGroups]}"
  }

  fun formatRelativeTime(epochMillis: Long): String {
    if (epochMillis <= 0L) return ""
    val now = System.currentTimeMillis()
    val diff = (now - epochMillis).coerceAtLeast(0L)
    val seconds = diff / 1000L
    val minutes = seconds / 60L
    val hours = minutes / 60L
    val days = hours / 24L

    return when {
      seconds < 60 -> "Just now"
      minutes < 60 -> "${minutes}m ago"
      hours < 24 -> "${hours}h ago"
      days == 1L -> "Yesterday"
      days < 7L -> "${days}d ago"
      else -> {
        val sdf = java.text.SimpleDateFormat("MMM d", java.util.Locale.getDefault())
        sdf.format(java.util.Date(epochMillis))
      }
    }
  }

  fun formatIsoRelativeTime(isoString: String?): String {
    if (isoString.isNullOrBlank()) return ""
    return runCatching {
      val cleanIso = isoString.trim()
      val date =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
          java.time.Instant.parse(cleanIso).toEpochMilli()
        } else {
          val sdf = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US)
          sdf.parse(cleanIso)?.time ?: return ""
        }
      formatRelativeTime(date)
    }.getOrDefault("")
  }
}
