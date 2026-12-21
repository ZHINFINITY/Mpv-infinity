/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.browser.music

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import app.infinity.mpvz.domain.thumbnail.MusicArtworkPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

object MusicLibraryScanner {

  private const val TAG = "MusicLibraryScanner"
  private val ALBUM_ART_BASE_URI = Uri.parse("content://media/external/audio/albumart")

  private const val MIN_UNTAGGED_AUDIO_BYTES = 262_144L
  private const val CACHE_TTL_MILLIS = 2 * 60 * 1000L

  @Volatile private var cachedSongs: List<MusicSong>? = null
  @Volatile private var cachedAtMillis: Long = 0L

  /** Cheap per-artist lookup for the player's artist sheet; reuses the last library scan. */
  suspend fun songsByArtist(context: Context, artist: String): List<MusicSong> {
    val name = artist.trim()
    if (name.isEmpty()) return emptyList()
    val cacheFresh =
      cachedSongs != null && System.currentTimeMillis() - cachedAtMillis <= CACHE_TTL_MILLIS
    val songs = if (cacheFresh) cachedSongs!! else scanSongs(context)
    return songs.filter {
      it.artist.equals(name, ignoreCase = true) ||
        it.artist.contains(name, ignoreCase = true) ||
        name.contains(it.artist, ignoreCase = true)
    }
  }

  suspend fun scanSongs(context: Context): List<MusicSong> = withContext(Dispatchers.IO) {
    val songs = mutableListOf<MusicSong>()
    val projection = arrayOf(
      MediaStore.Audio.Media._ID,
      MediaStore.Audio.Media.TITLE,
      MediaStore.Audio.Media.ARTIST,
      MediaStore.Audio.Media.ALBUM,
      MediaStore.Audio.Media.ALBUM_ID,
      MediaStore.Audio.Media.DURATION,
      MediaStore.Audio.Media.DATA,
      MediaStore.Audio.Media.DATE_ADDED,
      MediaStore.Audio.Media.TRACK,
      MediaStore.Audio.Media.YEAR,
      MediaStore.Audio.Media.SIZE
    )

    // Untagged tracks are common: MediaStore then reports IS_MUSIC = 0 and DURATION = 0 for a
    // perfectly good song, which used to hide it from the library. Keep anything tagged as music,
    // anything longer than a second, or any audio file big enough not to be a notification blip.
    val selection =
      "${MediaStore.Audio.Media.IS_MUSIC} != 0" +
        " OR ${MediaStore.Audio.Media.DURATION} > 1000" +
        " OR ${MediaStore.Audio.Media.SIZE} > ${MIN_UNTAGGED_AUDIO_BYTES}"
    val sortOrder = "${MediaStore.Audio.Media.TITLE} ASC"
    val seenPaths = mutableSetOf<String>()

    try {
      // EXTERNAL_CONTENT_URI only covers the primary volume, so songs on an SD card were missing.
      audioLibraryUris(context).forEach { libraryUri ->
        // A removed SD card makes MediaProvider reject its volume; skipping only that volume
        // keeps primary storage in the library instead of failing the whole scan.
        val cursor = try {
          context.contentResolver.query(
            libraryUri,
            projection,
            selection,
            null,
            sortOrder
          )
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Log.w(TAG, "Skipping unavailable audio volume $libraryUri", e)
          null
        }
        cursor?.use { cursor ->
        val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
        val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
        val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
        val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
        val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
        val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
        val dataCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
        val dateAddedCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
        val trackCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TRACK)
        val yearCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.YEAR)
        val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)

        while (cursor.moveToNext()) {
          val id = cursor.getLong(idCol)
          val path = cursor.getString(dataCol).orEmpty()
          val size = cursor.getLong(sizeCol)
          val duration = cursor.getLong(durationCol)
          val file = path.takeIf { it.isNotBlank() }?.let(::File)
          val fileExists = try { file?.exists() == true } catch (_: Exception) { false }
          if (!fileExists && size <= 0L && duration <= 0L) continue
          if (path.isNotBlank() && !seenPaths.add(path)) continue

          val title = cursor.getString(titleCol)?.takeIf { it.isNotBlank() }
            ?: file?.nameWithoutExtension
            ?: "Unknown Track"
          val artist = cursor.getString(artistCol)?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: "Unknown Artist"
          val album = cursor.getString(albumCol)?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: "Unknown Album"
          val albumId = cursor.getLong(albumIdCol)
          val dateAdded = cursor.getLong(dateAddedCol)
          val track = cursor.getInt(trackCol)
          val year = cursor.getInt(yearCol)

          val contentUri = ContentUris.withAppendedId(libraryUri, id)
          // Keep the initial scan MediaStore-only. Extracting embedded artwork with
          // MediaMetadataRetriever for every track blocks the first library render;
          // the album-art content URI is resolved lazily by the image layer.
          val albumArtUri = albumId.takeIf { it > 0 }?.let {
            ContentUris.withAppendedId(ALBUM_ART_BASE_URI, it)
          }

          songs.add(
            MusicSong(
              id = id,
              title = title,
              artist = artist,
              album = album,
              albumId = albumId,
              durationMs = duration,
              path = path,
              uri = contentUri,
              dateAdded = dateAdded,
              trackNumber = track,
              year = year,
              albumArtUri = albumArtUri,
              size = size
            )
          )
        }
      }
      }
    } catch (e: Exception) {
      Log.e(TAG, "Error scanning songs from MediaStore", e)
    }

    cachedSongs = songs
    cachedAtMillis = System.currentTimeMillis()
    songs
  }

  /** Audio content URIs for every mounted external volume; the primary volume only is not enough. */
  private fun audioLibraryUris(context: Context): List<Uri> {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
      return listOf(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI)
    }
    val volumes =
      runCatching { MediaStore.getExternalVolumeNames(context) }
        .getOrDefault(emptySet())
    if (volumes.isEmpty()) return listOf(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI)
    return volumes.map { volume -> MediaStore.Audio.Media.getContentUri(volume) }
  }

  /** Drops the cached library so songs added after the last scan show up without a restart. */
  fun invalidateCache() {
    cachedSongs = null
    cachedAtMillis = 0L
  }

  /** Resolve just one recently-played audio path without rescanning the whole music library. */
  suspend fun resolveSongByPath(
    context: Context,
    path: String,
    fallbackTitle: String? = null,
  ): MusicSong? = withContext(Dispatchers.IO) {
    val parsedUri = runCatching { Uri.parse(path) }.getOrNull()
    val filePath = when {
      parsedUri?.scheme.equals("file", ignoreCase = true) -> parsedUri?.path.orEmpty()
      parsedUri?.scheme == null -> path
      else -> ""
    }
    val file = filePath.takeIf { it.isNotBlank() }?.let(::File)
    val queryUri = parsedUri?.takeIf { it.scheme.equals("content", ignoreCase = true) }
      ?: MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    val queryUsesMediaStoreAuthority =
      MusicArtworkPolicy.isTrustedMediaStoreUri(queryUri.toString())
    val selection = if (queryUri == MediaStore.Audio.Media.EXTERNAL_CONTENT_URI) {
      "${MediaStore.Audio.Media.DATA} = ?"
    } else {
      null
    }
    val selectionArgs = if (selection == null) null else arrayOf(file?.absolutePath ?: path)
    val projection =
      buildList {
        add(MediaStore.Audio.Media._ID)
        add(MediaStore.Audio.Media.TITLE)
        add(MediaStore.Audio.Media.ARTIST)
        add(MediaStore.Audio.Media.ALBUM)
        add(MediaStore.Audio.Media.ALBUM_ID)
        add(MediaStore.Audio.Media.DURATION)
        if (queryUsesMediaStoreAuthority) {
          add(MediaStore.Audio.Media.DATA)
        }
        add(MediaStore.Audio.Media.DATE_ADDED)
        add(MediaStore.Audio.Media.TRACK)
        add(MediaStore.Audio.Media.YEAR)
        add(MediaStore.Audio.Media.SIZE)
      }.toTypedArray()

    val indexedSong = runCatching {
      context.contentResolver.query(queryUri, projection, selection, selectionArgs, null)?.use { cursor ->
        if (!cursor.moveToFirst()) return@use null
        val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID))
        val storedPath =
          if (queryUsesMediaStoreAuthority) {
            cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)).orEmpty()
          } else {
            ""
          }
        val albumId = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID))
        val title = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE))
          ?.takeIf { it.isNotBlank() } ?: file?.nameWithoutExtension ?: fallbackTitle ?: "Unknown Track"
        val artist = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST))
          ?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: "Unknown Artist"
        val album = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM))
          ?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: "Unknown Album"
        val source =
          MusicArtworkPolicy.resolveTrackSource(
            queryUri = queryUri.toString(),
            storedPath = storedPath,
            fallbackPath = file?.absolutePath ?: path,
          )
        val contentUri =
          if (source.mediaStoreBacked) {
            ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
          } else {
            queryUri
          }
        val effectiveAlbumId = if (source.mediaStoreBacked) albumId else 0L
        MusicSong(
          id = id,
          title = title,
          artist = artist,
          album = album,
          albumId = effectiveAlbumId,
          durationMs = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)),
          path = source.path,
          uri = contentUri,
          dateAdded = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)),
          trackNumber = cursor.getInt(cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TRACK)),
          year = cursor.getInt(cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.YEAR)),
          albumArtUri = effectiveAlbumId.takeIf { it > 0 }?.let { ContentUris.withAppendedId(ALBUM_ART_BASE_URI, it) },
          size = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)),
        )
      }
    }.getOrNull()
    if (indexedSong != null) {
      val existingArt = indexedSong.albumArtUri
      if (existingArt != null && !MusicArtworkPolicy.isSharedMediaStoreAlbumArtUri(existingArt.toString())) {
        return@withContext indexedSong
      }
      val artworkUri = findArtworkUri(
        context = context,
        contentUri = indexedSong.uri,
        localTrackPath =
          MusicArtworkPolicy.trustedLocalArtworkPath(
            queryUri.toString(),
            indexedSong.path,
          ),
        albumId = indexedSong.albumId,
        albumTitle = indexedSong.album,
      )
      return@withContext indexedSong.copy(albumArtUri = artworkUri)
    }

    if (file?.isFile == true && file.canRead()) {
      val retriever = MediaMetadataRetriever()
      try {
        retriever.setDataSource(file.absolutePath)
        val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
          ?.takeIf { it.isNotBlank() } ?: fallbackTitle?.takeIf { it.isNotBlank() }
          ?: file.nameWithoutExtension
        val albumTitle = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
          ?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: "Unknown Album"
        val artworkUri =
          findArtworkUri(
            context,
            Uri.fromFile(file),
            localTrackPath = file.absolutePath,
            albumId = 0L,
            albumTitle = albumTitle,
          )
        MusicSong(
          id = file.absolutePath.hashCode().toLong(),
          title = title,
          artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
            ?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: "Unknown Artist",
          album = albumTitle,
          albumId = 0L,
          durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L,
          path = file.absolutePath,
          uri = Uri.fromFile(file),
          dateAdded = file.lastModified() / 1000L,
          trackNumber = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)?.toIntOrNull() ?: 0,
          year = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR)?.toIntOrNull() ?: 0,
          albumArtUri = artworkUri,
          size = file.length(),
        )
      } catch (error: Exception) {
        Log.w(TAG, "Unable to read embedded audio metadata for $path", error)
        null
      } finally {
        runCatching { retriever.release() }
      }
    } else if (parsedUri?.scheme in setOf("http", "https", "rtmp", "rtsp")) {
      val streamUri = parsedUri ?: Uri.parse(path)
      MusicSong(
        id = path.hashCode().toLong(),
        title = fallbackTitle?.takeIf { it.isNotBlank() } ?: streamUri.lastPathSegment ?: "Audio Track",
        artist = "Unknown Artist",
        album = "Unknown Album",
        albumId = 0L,
        durationMs = 0L,
        path = path,
        uri = streamUri,
        dateAdded = 0L,
      )
    } else {
      null
    }
  }

  /** Prefer embedded/sidecar art because the legacy album-art provider is absent or shared per folder. */
  private fun findArtworkUri(
    context: Context,
    contentUri: Uri,
    localTrackPath: String?,
    albumId: Long,
    albumTitle: String? = null,
  ): Uri? {
    val embeddedBytes = runCatching {
      val retriever = MediaMetadataRetriever()
      try {
        val opened =
          app.infinity.mpvz.domain.thumbnail.EmbeddedArtworkResolver.setRetrieverDataSource(
            context = context,
            retriever = retriever,
            trackPath = localTrackPath,
            trackUri = contentUri,
          )
        if (opened) retriever.embeddedPicture else null
      } finally {
        runCatching { retriever.release() }
      }
    }.getOrNull()?.takeIf { it.isNotEmpty() }
      ?: app.infinity.mpvz.domain.thumbnail.EmbeddedArtworkResolver.extractDirectEmbeddedPicture(
        context = context,
        trackPath = localTrackPath,
        trackUri = contentUri,
      )
    if (embeddedBytes != null) {
      val contentHash =
        MessageDigest.getInstance("SHA-256")
          .digest(embeddedBytes)
          .take(16)
          .joinToString("") { "%02x".format(it) }
      saveArtwork(context, embeddedBytes, "embedded:$contentHash")?.let { return it }
    }

    val allowSharedFallback =
      MusicArtworkPolicy.shouldAllowSharedAlbumArtFallback(
        albumTitle = albumTitle,
        parentFolderName = MusicArtworkPolicy.parentFolderName(localTrackPath),
      )
    if (localTrackPath != null) {
      val trackLastModified = File(localTrackPath).lastModified()
      app.infinity.mpvz.domain.thumbnail.EmbeddedArtworkResolver.resolveSidecar(
        videoPath = localTrackPath,
        allowFolderSidecar = true,
      )?.let { sidecar ->
        val bitmap = sidecar.bitmap ?: return@let
        val sidecarPath = sidecar.sidecarPath ?: localTrackPath
        val key =
          MusicArtworkPolicy.sidecarArtworkCacheKey(
            trackPath = localTrackPath,
            trackLastModified = trackLastModified,
            sidecarPath = sidecarPath,
            sidecarLastModified = sidecar.sidecarLastModified,
            sidecarLength = sidecar.sidecarLength,
          )
        return try {
          saveArtwork(context, bitmap, key)
        } finally {
          bitmap.recycle()
        }
      }
    }

    if (!allowSharedFallback) return null
    return albumId.takeIf { it > 0 }?.let { ContentUris.withAppendedId(ALBUM_ART_BASE_URI, it) }
  }

  private fun artworkFile(context: Context, key: String): File {
    val digest = MessageDigest.getInstance("SHA-256")
      .digest(key.toByteArray(Charsets.UTF_8))
      .joinToString("") { "%02x".format(it) }
    return File(context.filesDir, "music_artwork/$digest.jpg")
  }

  private fun saveArtwork(context: Context, bytes: ByteArray, key: String): Uri? {
    val file = artworkFile(context, key)
    if (file.isFile && file.length() > 0L) return Uri.fromFile(file)
    val bitmap =
      app.infinity.mpvz.domain.thumbnail.EmbeddedArtworkResolver.decodeArtworkBytes(bytes)
        ?: return null
    return try {
      saveArtwork(context, bitmap, key)
    } finally {
      bitmap.recycle()
    }
  }

  private fun saveArtwork(context: Context, bitmap: Bitmap, key: String): Uri? {
    val file = artworkFile(context, key)
    return runCatching {
      file.parentFile?.mkdirs()
      if (!file.isFile || file.length() == 0L) {
        file.outputStream().use { output -> check(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, output)) }
      }
      Uri.fromFile(file)
    }.getOrNull()
  }

  suspend fun scanAlbums(context: Context, songs: List<MusicSong>): List<MusicAlbum> = withContext(Dispatchers.IO) {
    if (songs.isNotEmpty()) {
      // Group songs by albumId/album title for exact matching
      songs.groupBy { if (it.albumId > 0) it.albumId else it.album.hashCode().toLong() }
        .map { (albumId, albumSongs) ->
          val firstSong = albumSongs.first()
          MusicAlbum(
            id = albumId,
            title = firstSong.album,
            artist = firstSong.artist,
            songCount = albumSongs.size,
            year = albumSongs.maxOfOrNull { it.year } ?: 0,
            albumArtUri = firstSong.albumArtUri,
            coverTrackUri = firstSong.uri,
            coverTrackPath = firstSong.path,
          )
        }
        .sortedBy { it.title.lowercase() }
    } else {
      emptyList()
    }
  }

  suspend fun scanArtists(context: Context, songs: List<MusicSong>): List<MusicArtist> = withContext(Dispatchers.IO) {
    if (songs.isNotEmpty()) {
      songs.groupBy { it.artist.lowercase().trim() }
        .map { (_, artistSongs) ->
          val firstSong = artistSongs.first()
          val albumCount = artistSongs.map { it.albumId }.distinct().size
          MusicArtist(
            id = firstSong.artist.hashCode().toLong(),
            name = firstSong.artist,
            songCount = artistSongs.size,
            albumCount = albumCount
          )
        }
        .sortedBy { it.name.lowercase() }
    } else {
      emptyList()
    }
  }
}
