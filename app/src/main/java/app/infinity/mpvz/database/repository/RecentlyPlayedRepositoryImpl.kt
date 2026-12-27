/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.database.repository

import app.infinity.mpvz.database.dao.RecentlyPlayedDao
import app.infinity.mpvz.database.entities.RecentlyPlayedEntity
import app.infinity.mpvz.domain.recentlyplayed.repository.RecentlyPlayedRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class RecentlyPlayedRepositoryImpl(
  private val recentlyPlayedDao: RecentlyPlayedDao,
) : RecentlyPlayedRepository {
  // Serializes the check-then-insert below so concurrent calls for the same file (e.g. duplicate
  // file-loaded callbacks) can't both miss the existing row and insert two entries with the same
  // filePath/timestamp, which crashes the Recently Played LazyColumn (duplicate item key).
  private val addMutex = Mutex()

  override suspend fun addRecentlyPlayed(
    filePath: String,
    fileName: String,
    videoTitle: String?,
    duration: Long,
    fileSize: Long,
    width: Int,
    height: Int,
    launchSource: String?,
    playlistId: Int?,
  ) = addMutex.withLock {
    // Check if there's an existing entry for this file
    val existingEntry = recentlyPlayedDao.getByFilePath(filePath)

    if (existingEntry != null) {
      // Update existing entry, but preserve the original launchSource
      val entity =
        RecentlyPlayedEntity(
          id = existingEntry.id,
          filePath = filePath,
          fileName = fileName,
          videoTitle = videoTitle ?: existingEntry.videoTitle,
          duration = if (duration > 0) duration else existingEntry.duration,
          fileSize = if (fileSize > 0) fileSize else existingEntry.fileSize,
          width = if (width > 0) width else existingEntry.width,
          height = if (height > 0) height else existingEntry.height,
          timestamp = System.currentTimeMillis(),
          // Preserve the original launch source when reopening the same file
          launchSource = existingEntry.launchSource,
          playlistId = playlistId ?: existingEntry.playlistId,
        )
      recentlyPlayedDao.insert(entity)
    } else {
      // Create a new entry
      val entity =
        RecentlyPlayedEntity(
          filePath = filePath,
          fileName = fileName,
          videoTitle = videoTitle,
          duration = duration,
          fileSize = fileSize,
          width = width,
          height = height,
          timestamp = System.currentTimeMillis(),
          launchSource = launchSource,
          playlistId = playlistId,
        )
      recentlyPlayedDao.insert(entity)
    }
  }

  override suspend fun getLastPlayed(): RecentlyPlayedEntity? = recentlyPlayedDao.getLastPlayed()

  override fun observeLastPlayed(): Flow<RecentlyPlayedEntity?> = recentlyPlayedDao.observeLastPlayed()

  override suspend fun getLastPlayedForHighlight(): RecentlyPlayedEntity? =
    recentlyPlayedDao.getLastPlayedForHighlight()

  override fun observeLastPlayedForHighlight(): Flow<RecentlyPlayedEntity?> =
    recentlyPlayedDao.observeLastPlayedForHighlight()

  override suspend fun getRecentlyPlayed(limit: Int): List<RecentlyPlayedEntity> =
    recentlyPlayedDao.getRecentlyPlayed(limit)

  override suspend fun getRecentlyPlayedCount(): Int = recentlyPlayedDao.getRecentlyPlayedCount()

  override fun observeRecentlyPlayed(limit: Int): Flow<List<RecentlyPlayedEntity>> =
    recentlyPlayedDao.observeRecentlyPlayed(limit)

  override suspend fun getRecentlyPlayedBySource(
    launchSource: String,
    limit: Int,
  ): List<RecentlyPlayedEntity> = recentlyPlayedDao.getRecentlyPlayedBySource(launchSource, limit)

  override suspend fun clearAll() {
    recentlyPlayedDao.clearAll()
  }

  override suspend fun deleteByFilePath(filePath: String) {
    recentlyPlayedDao.deleteByFilePath(filePath)
  }

  override suspend fun deleteByFilePathBefore(filePath: String, cutoffTime: Long) {
    recentlyPlayedDao.deleteByFilePathBefore(filePath, cutoffTime)
  }

  override suspend fun deleteByPlaylistId(playlistId: Int) {
    recentlyPlayedDao.deleteByPlaylistId(playlistId)
  }

  override suspend fun updateFilePath(
    oldPath: String,
    newPath: String,
    newFileName: String,
    sourceFreshAfter: Long,
  ) = addMutex.withLock {
    if (oldPath == newPath) return@withLock
    val oldRow = recentlyPlayedDao.getByFilePath(oldPath)
    // The source path was reused and has fresh history for the replacement file. Do not move or
    // delete it on behalf of the stale pending rename.
    if (
      sourceFreshAfter > 0L &&
        oldRow != null &&
        (sourceFreshAfter == Long.MAX_VALUE || oldRow.timestamp > sourceFreshAfter)
    ) {
      return@withLock
    }
    val newRow = recentlyPlayedDao.getByFilePath(newPath)
    when {
      newRow == null -> recentlyPlayedDao.updateFilePath(oldPath, newPath, newFileName)
      oldRow == null -> Unit
      // Keep the newer record when both paths have history.
      oldRow.timestamp > newRow.timestamp -> {
        recentlyPlayedDao.deleteByFilePath(newPath)
        recentlyPlayedDao.updateFilePath(oldPath, newPath, newFileName)
      }
      else -> recentlyPlayedDao.deleteByFilePath(oldPath)
    }
  }

  override suspend fun updateVideoTitle(
    filePath: String,
    videoTitle: String,
  ) {
    recentlyPlayedDao.updateVideoTitle(filePath, videoTitle)
  }

  override suspend fun updateVideoMetadata(
    filePath: String,
    videoTitle: String?,
    duration: Long,
    fileSize: Long,
    width: Int,
    height: Int,
  ) {
    recentlyPlayedDao.updateVideoMetadata(filePath, videoTitle, duration, fileSize, width, height)
  }
}
