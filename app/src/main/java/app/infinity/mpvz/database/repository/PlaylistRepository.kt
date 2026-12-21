/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.database.repository

import android.content.Context
import android.net.Uri
import app.infinity.mpvz.database.dao.PlaylistDao
import app.infinity.mpvz.database.entities.PlaylistEntity
import app.infinity.mpvz.database.entities.PlaylistItemEntity
import app.infinity.mpvz.domain.archive.ZipArchiveMedia
import app.infinity.mpvz.preferences.YtdlPreferences
import app.infinity.mpvz.ui.player.ytdlp.YtdlpManager
import app.infinity.mpvz.ui.player.ytdlp.YtdlpPlaylistMetadata
import app.infinity.mpvz.utils.media.HttpUtils
import app.infinity.mpvz.utils.media.M3UParseResult
import app.infinity.mpvz.utils.media.M3UParser
import app.infinity.mpvz.utils.media.M3UPlaylistItem
import app.infinity.mpvz.utils.media.M3URoutingPolicy
import app.infinity.mpvz.utils.media.M3USourceUrl
import app.infinity.mpvz.utils.media.RadioM3uPlaylistPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

class PlaylistRepository(
  private val playlistDao: PlaylistDao,
  private val httpClient: OkHttpClient,
  private val applicationContext: Context,
  private val ytdlPreferences: YtdlPreferences,
) {
  companion object {
    const val FAVORITES_PLAYLIST_NAME = "Favorites"
  }

  private val remotePlaylistWriteMutex = Mutex()

  // Playlist operations
  suspend fun createPlaylist(
    name: String,
    isAudio: Boolean = false,
  ): Long {
    val now = System.currentTimeMillis()
    return playlistDao.insertPlaylist(
      PlaylistEntity(
        name = name,
        createdAt = now,
        updatedAt = now,
        isAudio = isAudio,
      ),
    )
  }

  suspend fun createZipPlaylist(uri: Uri): Result<Long> =
    withContext(Dispatchers.IO) {
      runCatching {
        val videos = ZipArchiveMedia.playlistContent(applicationContext, uri)
        val source = ZipArchiveMedia.sourceOf(videos.first().path) ?: uri.toString()
        val archiveName =
          videos.first().bucketDisplayName
            .removeSuffix(".zip")
            .removeSuffix(".ZIP")
            .ifBlank { source.substringAfterLast('/').substringBeforeLast('.', source) }
        val now = System.currentTimeMillis()
        val archiveRoot = ZipArchiveMedia.browserPath(source)
        val playlist =
          PlaylistEntity(
            name = archiveName.ifBlank { "ZIP" },
            createdAt = now,
            updatedAt = now,
            isAudio = videos.all { it.isAudio },
            isZipPlaylist = true,
            // The playlist opens on this folder, so the entry's directory structure survives.
            m3uSourceUrl = archiveRoot,
          )
        val items =
          videos.mapIndexed { index, video ->
            PlaylistItemEntity(
              playlistId = 0,
              filePath = video.path,
              fileName = ZipArchiveMedia.entryPathOf(video.path) ?: video.displayName,
              position = index,
              addedAt = now,
            )
          }
        val previous =
          playlistDao.getZipPlaylistBySourceUrl(archiveRoot)
            ?: playlistDao.getRemotePlaylistBySourceUrl(source)
        if (previous == null) {
          playlistDao.insertPlaylistWithItems(playlist, items)
        } else {
          playlistDao.replacePlaylistItems(playlist.copy(id = previous.id), items)
          previous.id.toLong()
        }
      }
    }

  suspend fun getOrCreateFavoritesPlaylist(isAudio: Boolean = true): PlaylistEntity {
    val existing = playlistDao.getAllPlaylists().find {
      it.name.equals(FAVORITES_PLAYLIST_NAME, ignoreCase = true) && it.isAudio == isAudio
    }
    if (existing != null) return existing

    val id = createPlaylist(name = FAVORITES_PLAYLIST_NAME, isAudio = isAudio)
    return getPlaylistById(id.toInt()) ?: PlaylistEntity(
      id = id.toInt(),
      name = FAVORITES_PLAYLIST_NAME,
      createdAt = System.currentTimeMillis(),
      updatedAt = System.currentTimeMillis(),
      isAudio = isAudio,
    )
  }

  fun isProtectedPlaylist(playlist: PlaylistEntity): Boolean {
    return playlist.name.equals(FAVORITES_PLAYLIST_NAME, ignoreCase = true)
  }

  fun observeIsFavorite(filePath: String, isAudio: Boolean = true): Flow<Boolean> =
    playlistDao.observeAllPlaylists().map { playlists ->
      if (filePath.isBlank()) return@map false
      val favPlaylist = playlists.find { it.name.equals(FAVORITES_PLAYLIST_NAME, ignoreCase = true) && it.isAudio == isAudio }
        ?: return@map false
      val items = playlistDao.getPlaylistItems(favPlaylist.id)
      items.any { isFavoritePathMatching(it.filePath, filePath) }
    }

  suspend fun isFavorite(filePath: String, isAudio: Boolean = true): Boolean {
    if (filePath.isBlank()) return false
    val favPlaylist = playlistDao.getAllPlaylists().find {
      it.name.equals(FAVORITES_PLAYLIST_NAME, ignoreCase = true) && it.isAudio == isAudio
    } ?: return false
    val items = playlistDao.getPlaylistItems(favPlaylist.id)
    return items.any { isFavoritePathMatching(it.filePath, filePath) }
  }

  suspend fun addToFavorites(
    filePath: String,
    fileName: String,
    isAudio: Boolean = true,
  ): Boolean {
    if (filePath.isBlank()) return false
    val cleanPath = normalizeFavoritePath(filePath)
    val favorites = getOrCreateFavoritesPlaylist(isAudio)
    val exists = playlistDao.getPlaylistItems(favorites.id).any { isFavoritePathMatching(it.filePath, cleanPath) }
    if (exists) return false
    addItemToPlaylist(favorites.id, cleanPath, fileName)
    return true
  }

  suspend fun toggleFavorite(filePath: String, fileName: String, isAudio: Boolean = true): Boolean {
    if (filePath.isBlank()) return false
    val cleanPath = normalizeFavoritePath(filePath)
    val favPlaylist = getOrCreateFavoritesPlaylist(isAudio)
    val items = playlistDao.getPlaylistItems(favPlaylist.id)
    val existing = items.find { isFavoritePathMatching(it.filePath, cleanPath) }
    return if (existing != null) {
      removeItemFromPlaylist(existing)
      false
    } else {
      addItemToPlaylist(favPlaylist.id, cleanPath, fileName)
      true
    }
  }

  suspend fun updatePlaylist(playlist: PlaylistEntity) {
    val previous = playlistDao.getPlaylistById(playlist.id)
    val name = if (previous?.isM3uPlaylist == true && RadioM3uPlaylistPolicy.isStoredRadioName(previous.name))
      RadioM3uPlaylistPolicy.displayName(playlist.name) else playlist.name
    playlistDao.updatePlaylist(playlist.copy(name = name, updatedAt = System.currentTimeMillis()))
  }

  suspend fun deletePlaylist(playlist: PlaylistEntity) {
    if (isProtectedPlaylist(playlist)) return
    playlistDao.deletePlaylist(playlist)
  }

  fun prioritizeFavorites(playlists: List<PlaylistEntity>): List<PlaylistEntity> {
    return playlists.sortedWith(
      compareByDescending<PlaylistEntity> { isProtectedPlaylist(it) }
        .thenBy { it.name.lowercase() }
    )
  }

  fun observeAllPlaylists(isAudio: Boolean? = null): Flow<List<PlaylistEntity>> =
    playlistDao.observeAllPlaylists().map { playlists ->
      val filtered = if (isAudio == null) {
        playlists
      } else {
        classifyAndFilterPlaylists(playlists, isAudio)
      }
      prioritizeFavorites(filtered)
    }

  suspend fun getAllPlaylists(isAudio: Boolean? = null): List<PlaylistEntity> {
    val playlists = playlistDao.getAllPlaylists()
    val filtered = if (isAudio == null) {
      playlists
    } else {
      classifyAndFilterPlaylists(playlists, isAudio)
    }
    return prioritizeFavorites(filtered)
  }

  /** Derived category: legacy radio M3U is recognized on load; TV/video M3U is never promoted. */
  suspend fun isRadioM3uPlaylist(playlist: PlaylistEntity): Boolean {
    if (!playlist.isM3uPlaylist) return false
    if (RadioM3uPlaylistPolicy.isStoredRadioName(playlist.name)) return true
    val items = playlistDao.getPlaylistItems(playlist.id)
    val result = M3UParseResult.Success(playlist.name, items.map { M3UPlaylistItem(url = it.filePath, title = it.fileName, groupTitle = it.groupTitle, tvgId = it.tvgId, tvgLogo = it.tvgLogo, userAgent = it.userAgent) })
    return RadioM3uPlaylistPolicy.isRadio(result)
  }

  private suspend fun classifyAndFilterPlaylists(
    playlists: List<PlaylistEntity>,
    targetIsAudio: Boolean,
  ): List<PlaylistEntity> {
    val result = mutableListOf<PlaylistEntity>()
    for (playlist in playlists) {
      // M3U/IPTV lists can mix radio and video entries. Keep them in the playlist section
      // where they were imported instead of moving the whole list after spotting one audio URL.
      if (playlist.isM3uPlaylist) {
        if (!targetIsAudio) result.add(playlist)
        continue
      }
      var effectiveIsAudio = playlist.isAudio
      if (!effectiveIsAudio) {
        val items = playlistDao.getPlaylistItems(playlist.id)
        if (items.isNotEmpty()) {
          val hasAudioItems = items.any { app.infinity.mpvz.utils.storage.FileTypeUtils.isAudioFile(java.io.File(it.filePath)) }
          if (hasAudioItems) {
            effectiveIsAudio = true
            playlistDao.updatePlaylist(playlist.copy(isAudio = true))
          }
        }
      }
      if (effectiveIsAudio == targetIsAudio) {
        result.add(playlist)
      }
    }
    return prioritizeFavorites(result)
  }

  suspend fun getPlaylistById(playlistId: Int): PlaylistEntity? = playlistDao.getPlaylistById(playlistId)

  fun observePlaylistById(playlistId: Int): Flow<PlaylistEntity?> = playlistDao.observePlaylistById(playlistId)

  // Playlist item operations
  suspend fun addItemToPlaylist(
    playlistId: Int,
    filePath: String,
    fileName: String,
  ) {
    val maxPosition = playlistDao.getMaxPosition(playlistId) ?: -1
    playlistDao.insertPlaylistItem(
      PlaylistItemEntity(
        playlistId = playlistId,
        filePath = filePath,
        fileName = fileName,
        position = maxPosition + 1,
        addedAt = System.currentTimeMillis(),
      ),
    )
    getPlaylistById(playlistId)?.let { playlist ->
      updatePlaylist(playlist)
    }
  }

  suspend fun addItemsToPlaylist(
    playlistId: Int,
    items: List<Pair<String, String>>,
  ) {
    val maxPosition = playlistDao.getMaxPosition(playlistId) ?: -1
    val now = System.currentTimeMillis()
    val playlistItems =
      items.mapIndexed { index, (filePath, fileName) ->
        PlaylistItemEntity(
          playlistId = playlistId,
          filePath = filePath,
          fileName = fileName,
          position = maxPosition + 1 + index,
          addedAt = now,
        )
      }
    playlistDao.insertPlaylistItemsAtomically(playlistItems)
    getPlaylistById(playlistId)?.let { playlist ->
      updatePlaylist(playlist)
    }
  }

  suspend fun removeItemFromPlaylist(item: PlaylistItemEntity) {
    playlistDao.deletePlaylistItem(item)
    getPlaylistById(item.playlistId)?.let { playlist ->
      updatePlaylist(playlist)
    }
  }

  suspend fun removeItemsFromPlaylist(items: List<PlaylistItemEntity>) {
    if (items.isEmpty()) return
    playlistDao.deletePlaylistItems(items)
    getPlaylistById(items.first().playlistId)?.let { playlist ->
      updatePlaylist(playlist)
    }
  }

  suspend fun removeItemById(itemId: Int) {
    playlistDao.deletePlaylistItemById(itemId)
  }

  suspend fun clearPlaylist(playlistId: Int) {
    playlistDao.deleteAllItemsFromPlaylist(playlistId)
    getPlaylistById(playlistId)?.let { playlist ->
      updatePlaylist(playlist)
    }
  }

  fun observePlaylistItems(playlistId: Int): Flow<List<PlaylistItemEntity>> =
    playlistDao.observePlaylistItems(playlistId)

  suspend fun getPlaylistItems(playlistId: Int): List<PlaylistItemEntity> = playlistDao.getPlaylistItems(playlistId)

  fun observePlaylistItemCount(playlistId: Int): Flow<Int> = playlistDao.observePlaylistItemCount(playlistId)

  suspend fun getPlaylistItemCount(playlistId: Int): Int = playlistDao.getPlaylistItemCount(playlistId)

  suspend fun reorderPlaylistItems(
    playlistId: Int,
    newOrder: List<Int>,
  ) {
    playlistDao.reorderPlaylistItems(playlistId, newOrder)
    getPlaylistById(playlistId)?.let { playlist ->
      updatePlaylist(playlist)
    }
  }

  suspend fun getPlaylistItemsAsUris(playlistId: Int): List<Uri> =
    getPlaylistItems(playlistId).map {
      Uri.parse(it.filePath)
    }

  /**
   * Get a windowed subset of playlist items as URIs to avoid loading huge playlists at once.
   */
  suspend fun getPlaylistItemsWindowAsUris(
    playlistId: Int,
    centerIndex: Int = 0,
    windowSize: Int = 100,
  ): List<Uri> {
    val totalCount = getPlaylistItemCount(playlistId)
    if (totalCount == 0) return emptyList()

    if (totalCount <= windowSize) {
      return getPlaylistItemsAsUris(playlistId)
    }

    val halfWindow = windowSize / 2
    val startPosition = (centerIndex - halfWindow).coerceAtLeast(0)
    val endPosition = (startPosition + windowSize).coerceAtMost(totalCount)

    return playlistDao
      .getPlaylistItemsInRange(playlistId, startPosition, endPosition)
      .map { Uri.parse(it.filePath) }
  }

  // Play history operations
  suspend fun updatePlayHistory(
    playlistId: Int,
    filePath: String,
    position: Long = 0,
  ) {
    playlistDao.updatePlayHistory(playlistId, filePath, System.currentTimeMillis(), position)
  }

  suspend fun getRecentlyPlayedInPlaylist(
    playlistId: Int,
    limit: Int = 20,
  ): List<PlaylistItemEntity> = playlistDao.getRecentlyPlayedInPlaylist(playlistId, limit)

  fun observeRecentlyPlayedInPlaylist(
    playlistId: Int,
    limit: Int = 20,
  ): Flow<List<PlaylistItemEntity>> = playlistDao.observeRecentlyPlayedInPlaylist(playlistId, limit)

  suspend fun getPlaylistItemByPath(
    playlistId: Int,
    filePath: String,
  ): PlaylistItemEntity? = playlistDao.getPlaylistItemByPath(playlistId, filePath)

  // Category / Favorites
  fun observeDistinctCategories(playlistId: Int): Flow<List<String>> = playlistDao.observeDistinctCategories(playlistId)

  suspend fun getDistinctCategories(playlistId: Int): List<String> = playlistDao.getDistinctCategories(playlistId)

  fun observeFavoriteItems(playlistId: Int): Flow<List<PlaylistItemEntity>> =
    playlistDao.observeFavoriteItems(playlistId)

  suspend fun toggleFavorite(itemId: Int) = playlistDao.toggleFavorite(itemId)

  suspend fun setFavorite(
    itemId: Int,
    isFavorite: Boolean,
  ) = playlistDao.setFavorite(itemId, isFavorite)

  // M3U Playlist operations
  suspend fun createM3UPlaylist(
    url: String,
    userAgent: String? = null,
    forceRadio: Boolean = false,
  ): Result<Long> =
    try {
      val remotePlaylist = loadRemotePlaylist(url, userAgent).getOrElse { error -> return Result.failure(error) }
      val playlistId =
        persistM3UPlaylist(
          parseResult = remotePlaylist.parseResult,
          name = if (forceRadio || RadioM3uPlaylistPolicy.isRadio(remotePlaylist.parseResult)) RadioM3uPlaylistPolicy.displayName(remotePlaylist.parseResult.playlistName) else remotePlaylist.parseResult.playlistName,
          sourceUrl = remotePlaylist.sourceUrl,
          userAgent = userAgent,
          isAudio = forceRadio || M3URoutingPolicy.isMusicPlaylist(remotePlaylist.parseResult),
        )
      Result.success(playlistId)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Result.failure(e)
    }

  suspend fun createM3UPlaylistFromFile(
    context: Context,
    uri: Uri,
    forceRadio: Boolean = false,
  ): Result<Long> =
    try {
      val parseResult = M3UParser.parseFromUri(context, uri)

      when (parseResult) {
        is M3UParseResult.Success -> {
          val playlistId =
            persistM3UPlaylist(
              parseResult = parseResult,
              name = if (forceRadio || RadioM3uPlaylistPolicy.isRadio(parseResult)) RadioM3uPlaylistPolicy.displayName(parseResult.playlistName) else parseResult.playlistName,
              sourceUrl = null,
              isAudio = forceRadio || M3URoutingPolicy.isMusicPlaylist(parseResult),
            )
          Result.success(playlistId)
        }
        is M3UParseResult.Error -> {
          Result.failure(Exception(parseResult.message, parseResult.exception))
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Result.failure(e)
    }

  suspend fun createM3UPlaylistFromContent(
    content: String,
    sourceName: String,
    sourceUrl: String? = null,
    userAgent: String? = null,
    isAudio: Boolean = false,
  ): Result<Long> =
    try {
      val parseResult = M3UParser.parseContent(content, sourceUrl ?: sourceName)

      when (parseResult) {
        is M3UParseResult.Success -> {
          val playlistId =
            persistM3UPlaylist(
              parseResult = parseResult,
              name = parseResult.playlistName.ifBlank { sourceName.substringBeforeLast('.') },
              sourceUrl = sourceUrl?.let(M3UParser::sanitizeSourceUrl),
              userAgent = userAgent,
              isAudio = isAudio || M3URoutingPolicy.isMusicPlaylist(parseResult),
            )
          Result.success(playlistId)
        }
        is M3UParseResult.Error -> {
          Result.failure(Exception(parseResult.message, parseResult.exception))
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Result.failure(e)
    }

  /** Persists an already bounded/parsed playlist without materializing and parsing its text again. */
  suspend fun createM3UPlaylistFromParsed(
    parseResult: M3UParseResult.Success,
    sourceName: String,
    sourceUrl: String? = null,
    userAgent: String? = null,
    isAudio: Boolean = false,
  ): Result<Long> =
    try {
      val playlistId =
        persistM3UPlaylist(
          parseResult = parseResult,
          name = parseResult.playlistName.ifBlank { sourceName.substringBeforeLast('.') },
          sourceUrl = sourceUrl?.let(M3UParser::sanitizeSourceUrl),
          userAgent = userAgent,
          isAudio = isAudio,
        )
      Result.success(playlistId)
    } catch (error: CancellationException) {
      throw error
    } catch (error: Exception) {
      Result.failure(error)
    }

  suspend fun refreshM3UPlaylist(playlistId: Int): Result<Unit> {
    return try {
      val playlist =
        getPlaylistById(playlistId)
          ?: return Result.failure(Exception("Playlist not found"))

      if (!playlist.isM3uPlaylist || playlist.m3uSourceUrl == null) {
        return Result.failure(Exception("Not an M3U playlist or no source URL available"))
      }

      val remotePlaylist =
        loadRemotePlaylist(playlist.m3uSourceUrl, playlist.userAgent)
          .getOrElse { error -> return Result.failure(error) }
      remotePlaylistWriteMutex.withLock {
        val currentPlaylist =
          getPlaylistById(playlistId)
            ?: return Result.failure(Exception("Playlist not found"))
        replaceRemotePlaylist(
          playlist = currentPlaylist,
          parseResult = remotePlaylist.parseResult,
          name = currentPlaylist.name,
          userAgent = playlist.userAgent,
        )
      }
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Result.failure(e)
    }
  }

  private suspend fun persistM3UPlaylist(
    parseResult: M3UParseResult.Success,
    name: String,
    sourceUrl: String?,
    userAgent: String? = null,
    isAudio: Boolean = false,
  ): Long = remotePlaylistWriteMutex.withLock {
    val now = System.currentTimeMillis()
    val existingPlaylist = sourceUrl?.let { playlistDao.getRemotePlaylistBySourceUrl(it) }
    if (existingPlaylist != null) {
      replaceRemotePlaylist(
        playlist = existingPlaylist,
        parseResult = parseResult,
        name = existingPlaylist.name,
        userAgent = userAgent ?: existingPlaylist.userAgent,
      )
      return@withLock existingPlaylist.id.toLong()
    }

    val playlist =
      PlaylistEntity(
        name = name,
        createdAt = now,
        updatedAt = now,
        m3uSourceUrl = sourceUrl,
        isM3uPlaylist = true,
        userAgent = userAgent,
        isAudio = isAudio,
      )
    val items =
      parseResult.items.mapIndexed { index, item ->
        item.toEntity(playlistId = 0, position = index, now = now)
      }
    playlistDao.insertPlaylistWithItems(playlist, items)
  }

  private suspend fun replaceRemotePlaylist(
    playlist: PlaylistEntity,
    parseResult: M3UParseResult.Success,
    name: String,
    userAgent: String?,
  ) {
    val previousItems =
      playlistDao
        .getPlaylistItems(playlist.id)
        .associateBy { item -> M3UParser.normalizeLocalMediaReference(item.filePath) }
    val previousItemsByTvgId =
      previousItems.values
        .filter { item -> !item.tvgId.isNullOrBlank() }
        .associateBy { item -> item.tvgId }
    val now = System.currentTimeMillis()
    val items =
      parseResult.items.mapIndexed { index, item ->
        val normalizedPath = M3UParser.normalizeLocalMediaReference(item.url)
        item.toEntity(
          playlistId = playlist.id,
          position = index,
          now = now,
          previousItem = previousItems[normalizedPath] ?: item.tvgId?.let(previousItemsByTvgId::get),
        )
      }
    playlistDao.replacePlaylistItems(
      playlist.copy(name = name, updatedAt = now, userAgent = userAgent),
      items,
    )
  }

  private suspend fun loadRemotePlaylist(
    sourceUrl: String,
    userAgent: String?,
  ): Result<RemotePlaylist> {
    var webPlaylistError: Throwable? = null
    if (YtdlpManager.isPotentialPlaylistUrl(sourceUrl) && YtdlpManager.requiresYtdlp(sourceUrl)) {
      val webPlaylistResult =
        YtdlpManager
        .extractPlaylist(applicationContext, sourceUrl, ytdlPreferences, userAgentOverride = userAgent)
        .map { playlist ->
          RemotePlaylist(
            parseResult = playlist.toM3UParseResult(),
            sourceUrl = playlist.sourceUrl,
          )
        }
      webPlaylistResult.getOrNull()?.let { playlist -> return Result.success(playlist) }
      webPlaylistError = webPlaylistResult.exceptionOrNull()
      if (HttpUtils.isYouTubeUrl(Uri.parse(sourceUrl))) {
        return Result.failure(webPlaylistError ?: IllegalStateException("Failed to read YouTube playlist"))
      }
    }

    return when (val parseResult = M3UParser.parseFromUrl(sourceUrl, userAgent, httpClient = httpClient)) {
      is M3UParseResult.Success ->
        Result.success(
          RemotePlaylist(
            parseResult = parseResult,
            sourceUrl = M3UParser.sanitizeSourceUrl(M3USourceUrl.normalize(sourceUrl)),
          ),
        )
      is M3UParseResult.Error ->
        Result.failure(webPlaylistError ?: Exception(parseResult.message, parseResult.exception))
    }
  }
}

private data class RemotePlaylist(
  val parseResult: M3UParseResult.Success,
  val sourceUrl: String,
)

internal fun normalizeFavoritePath(filePath: String): String =
  if (filePath.startsWith("file://", ignoreCase = true)) Uri.parse(filePath).path ?: filePath else filePath

internal fun isFavoritePathMatching(pathA: String, pathB: String): Boolean {
  if (pathA == pathB) return true
  if (pathA.isBlank() || pathB.isBlank()) return false
  val absolutePathA = pathA.startsWith("/")
  val absolutePathB = pathB.startsWith("/")
  val uriA = if (absolutePathA) null else runCatching { Uri.parse(pathA) }.getOrNull()
  val uriB = if (absolutePathB) null else runCatching { Uri.parse(pathB) }.getOrNull()
  val fileLikeA = absolutePathA || uriA == null || isFileLikeFavoriteUri(uriA)
  val fileLikeB = absolutePathB || uriB == null || isFileLikeFavoriteUri(uriB)
  if (fileLikeA && fileLikeB) {
    val cleanA =
      if (!absolutePathA && uriA != null && isFileFavoriteUri(uriA)) uriA.path ?: pathA else pathA
    val cleanB =
      if (!absolutePathB && uriB != null && isFileFavoriteUri(uriB)) uriB.path ?: pathB else pathB
    return cleanA == cleanB
  }
  if (!fileLikeA && !fileLikeB) return uriA == uriB
  return false
}

private fun isFileFavoriteUri(uri: Uri): Boolean =
  uri.scheme?.equals("file", ignoreCase = true) == true

private fun isFileLikeFavoriteUri(uri: Uri): Boolean =
  uri.scheme.isNullOrEmpty() || isFileFavoriteUri(uri)

private fun YtdlpPlaylistMetadata.toM3UParseResult(): M3UParseResult.Success =
  M3UParseResult.Success(
    playlistName = title,
    items =
      entries.map { entry ->
        M3UPlaylistItem(
          url = entry.url,
          title = entry.title,
          duration = entry.durationSeconds,
          tvgId = entry.id,
          tvgLogo = entry.thumbnailUrl,
          groupTitle = entry.artist,
        )
      },
  )

private fun M3UPlaylistItem.toEntity(
  playlistId: Int,
  position: Int,
  now: Long,
  previousItem: PlaylistItemEntity? = null,
): PlaylistItemEntity =
  PlaylistItemEntity(
    playlistId = playlistId,
    filePath = M3UParser.normalizeLocalMediaReference(url),
    fileName = title ?: tvgName ?: url.substringAfterLast('/').take(80).ifBlank { "Item ${position + 1}" },
    position = position,
    addedAt = previousItem?.addedAt ?: now,
    lastPlayedAt = previousItem?.lastPlayedAt ?: 0,
    playCount = previousItem?.playCount ?: 0,
    lastPosition = previousItem?.lastPosition ?: 0,
    tvgId = tvgId,
    tvgLogo = tvgLogo,
    groupTitle = groupTitle,
    licenseType = licenseType,
    licenseKey = licenseKey,
    userAgent = userAgent,
    isFavorite = previousItem?.isFavorite ?: false,
  )
