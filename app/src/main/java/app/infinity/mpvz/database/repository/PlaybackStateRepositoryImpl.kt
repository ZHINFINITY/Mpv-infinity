/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.database.repository

import android.content.Context
import androidx.room.withTransaction
import app.infinity.mpvz.database.MpvInfinityDatabase
import app.infinity.mpvz.database.entities.PlaybackStateEntity
import app.infinity.mpvz.domain.playbackstate.repository.PlaybackStateRepository
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class PlaybackStateRepositoryImpl(
  private val database: MpvInfinityDatabase,
  context: Context,
) : PlaybackStateRepository {
  // Library screens can ask for the complete playback-state set several times while navigating or
  // refreshing. Keep one process-local snapshot after the first unavoidable Room load and maintain
  // it incrementally on writes instead of allocating/querying the full table on every request.
  private val stateCache = ConcurrentHashMap<String, PlaybackStateEntity>()
  private val allStatesLoaded = AtomicBoolean(false)
  private val fullLoadMutex = Mutex()

  // Row write times live outside the database schema. The pending-rename journal must keep a
  // destination row written after a move started, and keeping the clock in preferences avoids a
  // database version bump that would stop older builds from opening the shared database again.
  private val writeTimesPrefs =
    context.applicationContext.getSharedPreferences(WRITE_TIMES_PREFS, Context.MODE_PRIVATE)
  private val writeTimes = ConcurrentHashMap<String, Long>()
  private val writeMutex = Mutex()

  private fun writeTimeOf(mediaTitle: String): Long {
    writeTimes[mediaTitle]?.let { return it }
    val stored = runCatching { writeTimesPrefs.getLong(mediaTitle, 0L) }.getOrDefault(0L)
    if (stored > 0L) writeTimes[mediaTitle] = stored
    return stored
  }

  private fun setWriteTime(
    mediaTitle: String,
    timestamp: Long,
  ) {
    val editor = writeTimesPrefs.edit()
    if (timestamp > 0L) {
      writeTimes[mediaTitle] = timestamp
      editor.putLong(mediaTitle, timestamp)
    } else {
      writeTimes.remove(mediaTitle)
      editor.remove(mediaTitle)
    }
    editor.apply()
  }

  override suspend fun upsert(playbackState: PlaybackStateEntity) =
    writeMutex.withLock {
      database.videoDataDao().upsert(playbackState)
      stateCache[playbackState.mediaTitle] = playbackState
      setWriteTime(playbackState.mediaTitle, System.currentTimeMillis())
    }

  override suspend fun insertIfAbsent(playbackState: PlaybackStateEntity): Boolean =
    writeMutex.withLock {
      val inserted =
        database.withTransaction {
          val rowId = database.videoDataDao().insertIfAbsent(playbackState)
          if (rowId != -1L) {
            stateCache[playbackState.mediaTitle] = playbackState
            true
          } else {
            false
          }
        }
      if (inserted) setWriteTime(playbackState.mediaTitle, System.currentTimeMillis())
      inserted
    }

  override suspend fun getVideoDataByTitle(mediaTitle: String): PlaybackStateEntity? {
    stateCache[mediaTitle]?.let { return it }
    return database.videoDataDao().getVideoDataByTitle(mediaTitle)?.also { state ->
      stateCache[state.mediaTitle] = state
    }
  }

  override suspend fun getAllPlaybackStates(): List<PlaybackStateEntity> {
    if (allStatesLoaded.get()) return stateCache.values.toList()

    return fullLoadMutex.withLock {
      if (!allStatesLoaded.get()) {
        val loaded = database.videoDataDao().getAllPlaybackStates()
        stateCache.clear()
        loaded.forEach { state -> stateCache[state.mediaTitle] = state }
        allStatesLoaded.set(true)
      }
      stateCache.values.toList()
    }
  }

  override suspend fun resetAllVideoAspectSettings() {
    database.videoDataDao().resetAllVideoAspectSettings()
    stateCache.replaceAll { _, state -> state.copy(videoAspect = "Fit", customAspectRatio = -1f) }
  }

  override suspend fun clearAllPlaybackStates() =
    writeMutex.withLock {
      database.videoDataDao().clearAllPlaybackStates()
      stateCache.clear()
      allStatesLoaded.set(true)
      writeTimes.clear()
      writeTimesPrefs.edit().clear().apply()
    }

  override suspend fun deleteByTitle(
    mediaTitle: String,
    writtenBefore: Long,
  ) = writeMutex.withLock {
    // A replacement file can save fresh state after its deleted predecessor was removed. Keep
    // rows written after the delete started so cleanup cannot erase the replacement's state.
    if (writtenBefore != Long.MAX_VALUE && writeTimeOf(mediaTitle) > writtenBefore) {
      return@withLock
    }
    database.videoDataDao().deleteByTitle(mediaTitle)
    stateCache.remove(mediaTitle)
    setWriteTime(mediaTitle, 0L)
  }

  override suspend fun updateMediaTitle(
    oldTitle: String,
    newTitle: String,
    destinationFreshAfter: Long,
    sourceFreshAfter: Long,
  ) {
    if (oldTitle == newTitle) return
    writeMutex.withLock {
      val migrated =
        database.withTransaction {
          val dao = database.videoDataDao()
          val source = dao.getVideoDataByTitle(oldTitle) ?: return@withTransaction null
          val sourceWriteTime = writeTimeOf(oldTitle)
          // A different file now owns the old path and saved fresh resume progress there. Leave
          // that row alone; the pending rename no longer owns the source identity.
          if (
            sourceFreshAfter > 0L &&
              (sourceFreshAfter == Long.MAX_VALUE || sourceWriteTime > sourceFreshAfter)
          ) {
            return@withTransaction null
          }
          val destination = dao.getVideoDataByTitle(newTitle)
          if (destination != null) {
            val destinationIsFresh =
              if (destinationFreshAfter > 0L) {
                writeTimeOf(newTitle) > destinationFreshAfter
              } else {
                writeTimeOf(newTitle) > sourceWriteTime
              }
            if (destinationIsFresh) {
              // The moved file was saved at the destination after bookkeeping stopped. Keep it.
              dao.deleteByTitle(oldTitle)
              return@withTransaction destination to writeTimeOf(newTitle)
            }
            // Remove a stale destination row so the primary-key update cannot fail.
            dao.deleteByTitle(newTitle)
          }
          dao.updateMediaTitle(oldTitle, newTitle)
          source.copy(mediaTitle = newTitle) to sourceWriteTime
        }
      if (migrated != null) {
        val (state, writeTime) = migrated
        stateCache.remove(oldTitle)
        stateCache[state.mediaTitle] = state
        setWriteTime(oldTitle, 0L)
        setWriteTime(newTitle, writeTime)
      }
    }
  }

  private companion object {
    const val WRITE_TIMES_PREFS = "playback_state_write_times"
  }
}
