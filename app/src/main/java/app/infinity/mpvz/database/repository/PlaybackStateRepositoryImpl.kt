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
import org.json.JSONArray
import org.json.JSONObject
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
  private val tombstonesPrefs =
    context.applicationContext.getSharedPreferences(TOMBSTONES_PREFS, Context.MODE_PRIVATE)
  private val tombstones = ConcurrentHashMap<String, Long>()

  private data class WriteJournal(
    // Title to expected row fingerprint. A null fingerprint means the row must be absent.
    val expected: List<Pair<String, String?>>,
    val commitTimes: List<Pair<String, Long>>,
    val tombstones: List<Pair<String, Long>> = emptyList(),
  )

  private fun stateFingerprint(state: PlaybackStateEntity): String =
    state.hashCode().toString()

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
    // Commit before clearing the write-ahead journal so a stop cannot lose the new clock.
    editor.commit()
  }

  private fun tombstoneOf(mediaTitle: String): Long {
    tombstones[mediaTitle]?.let { return it }
    val stored = runCatching { tombstonesPrefs.getLong(mediaTitle, 0L) }.getOrDefault(0L)
    if (stored > 0L) tombstones[mediaTitle] = stored
    return stored
  }

  private fun setTombstone(mediaTitle: String, timestamp: Long): Boolean {
    if (timestamp <= tombstoneOf(mediaTitle)) return true
    tombstones[mediaTitle] = timestamp
    return tombstonesPrefs.edit().putLong(mediaTitle, timestamp).commit()
  }

  private fun writeJournal(journal: WriteJournal) {
    val expected = JSONArray()
    journal.expected.forEach { (title, fingerprint) ->
      val entry = JSONObject().put("title", title).put("present", fingerprint != null)
      if (fingerprint != null) entry.put("fingerprint", fingerprint)
      expected.put(entry)
    }
    val commits = JSONArray()
    journal.commitTimes.forEach { (title, timestamp) ->
      commits.put(JSONObject().put("title", title).put("timestamp", timestamp))
    }
    val tombstoneArray = JSONArray()
    journal.tombstones.forEach { (title, timestamp) ->
      tombstoneArray.put(JSONObject().put("title", title).put("timestamp", timestamp))
    }
    val journalJson =
      JSONObject()
        .put("expected", expected)
        .put("commits", commits)
        .put("tombstones", tombstoneArray)
    writeTimesPrefs.edit().putString(JOURNAL_KEY, journalJson.toString()).commit()
  }

  private fun clearJournal() {
    writeTimesPrefs.edit().remove(JOURNAL_KEY).commit()
  }

  // Reconcile a write that stopped between the Room commit and the preference commit. Apply the
  // recorded clocks only when Room holds the expected rows; otherwise leave the old clocks alone.
  private suspend fun recoverWriteJournalLocked() {
    val raw = writeTimesPrefs.getString(JOURNAL_KEY, null) ?: return
    val journal =
      runCatching { JSONObject(raw) }.getOrNull() ?: run {
        clearJournal()
        return
      }
    val expectedArray = journal.optJSONArray("expected") ?: JSONArray()
    val expected = buildList {
      for (i in 0 until expectedArray.length()) {
        val entry = expectedArray.optJSONObject(i) ?: continue
        val title = entry.optString("title")
        if (title.isBlank()) continue
        add(title to if (entry.optBoolean("present", false)) entry.optString("fingerprint") else null)
      }
    }
    val commitArray = journal.optJSONArray("commits") ?: JSONArray()
    val commits = buildList {
      for (i in 0 until commitArray.length()) {
        val entry = commitArray.optJSONObject(i) ?: continue
        val title = entry.optString("title")
        if (title.isNotBlank()) add(title to entry.optLong("timestamp", 0L))
      }
    }
    val tombstoneArray = journal.optJSONArray("tombstones") ?: JSONArray()
    val tombstoneEntries = buildList {
      for (i in 0 until tombstoneArray.length()) {
        val entry = tombstoneArray.optJSONObject(i) ?: continue
        val title = entry.optString("title")
        if (title.isNotBlank()) add(title to entry.optLong("timestamp", 0L))
      }
    }
    // A Room failure or cancellation must keep the journal so a later retry can still reconcile
    // after an interrupted write. Clear it only after the row check completes.
    val matches =
      expected.all { (title, fingerprint) ->
        val row = database.videoDataDao().getVideoDataByTitle(title)
        if (fingerprint == null) {
          row == null
        } else {
          row != null && stateFingerprint(row) == fingerprint
        }
      }
    val tombstonesCommitted =
      if (matches) {
        commits.forEach { (title, timestamp) -> setWriteTime(title, timestamp) }
        tombstoneEntries.all { (title, timestamp) -> setTombstone(title, timestamp) }
      } else {
        true
      }
    if (tombstonesCommitted) clearJournal()
  }

  override suspend fun upsert(
    playbackState: PlaybackStateEntity,
    writtenAt: Long,
  ): Boolean = writeMutex.withLock {
    recoverWriteJournalLocked()
    val title = playbackState.mediaTitle
    val timestamp = writtenAt
    // A delayed player save must not replace a newer row or move its write clock backward.
    if (timestamp < writeTimeOf(title)) return@withLock false
    // A save captured before a delete or rename must not recreate the removed state.
    if (timestamp <= tombstoneOf(title)) return@withLock false
    writeJournal(
      WriteJournal(
        expected = listOf(title to stateFingerprint(playbackState)),
        commitTimes = listOf(title to timestamp),
      ),
    )
    try {
      database.videoDataDao().upsert(playbackState)
      stateCache[title] = playbackState
      setWriteTime(title, timestamp)
      clearJournal()
      true
    } catch (failure: Throwable) {
      clearJournal()
      throw failure
    }
  }

  override suspend fun insertIfAbsent(playbackState: PlaybackStateEntity): Boolean =
    writeMutex.withLock {
      recoverWriteJournalLocked()
      val title = playbackState.mediaTitle
      val timestamp = System.currentTimeMillis()
      writeJournal(
        WriteJournal(
          expected = listOf(title to stateFingerprint(playbackState)),
          commitTimes = listOf(title to timestamp),
        ),
      )
      try {
        val inserted =
          database.withTransaction {
            val rowId = database.videoDataDao().insertIfAbsent(playbackState)
            if (rowId != -1L) {
              stateCache[title] = playbackState
              true
            } else {
              false
            }
          }
        if (inserted) setWriteTime(title, timestamp)
        clearJournal()
        inserted
      } catch (failure: Throwable) {
        clearJournal()
        throw failure
      }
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
      tombstones.clear()
      writeTimesPrefs.edit().remove(JOURNAL_KEY).clear().commit()
      tombstonesPrefs.edit().clear().commit()
      Unit
    }

  override suspend fun deleteByTitle(
    mediaTitle: String,
    writtenBefore: Long,
  ) = writeMutex.withLock {
    recoverWriteJournalLocked()
    // A replacement file can save fresh state after its deleted predecessor was removed. Keep
    // rows written after the delete started so cleanup cannot erase the replacement's state.
    if (writtenBefore != Long.MAX_VALUE && writeTimeOf(mediaTitle) > writtenBefore) {
      return@withLock
    }
    val removedAt =
      if (writtenBefore != Long.MAX_VALUE && writtenBefore > 0L) writtenBefore
      else System.currentTimeMillis()
    writeJournal(
      WriteJournal(
        expected = listOf(mediaTitle to null),
        commitTimes = listOf(mediaTitle to 0L),
        tombstones = listOf(mediaTitle to removedAt),
      ),
    )
    try {
      database.videoDataDao().deleteByTitle(mediaTitle)
      stateCache.remove(mediaTitle)
      setWriteTime(mediaTitle, 0L)
      val tombstoneCommitted = setTombstone(mediaTitle, removedAt)
      if (tombstoneCommitted) clearJournal()
    } catch (failure: Throwable) {
      clearJournal()
      throw failure
    }
  }

  override suspend fun updateMediaTitle(
    oldTitle: String,
    newTitle: String,
    destinationFreshAfter: Long,
    sourceFreshAfter: Long,
  ) {
    if (oldTitle == newTitle) return
    writeMutex.withLock {
      recoverWriteJournalLocked()
      val removedAt =
        if (destinationFreshAfter > 0L) destinationFreshAfter else System.currentTimeMillis()
      try {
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
                val destinationWriteTime = writeTimeOf(newTitle)
                writeJournal(
                  WriteJournal(
                    expected =
                      listOf(oldTitle to null, newTitle to stateFingerprint(destination)),
                    commitTimes = listOf(oldTitle to 0L, newTitle to destinationWriteTime),
                    tombstones = listOf(oldTitle to removedAt),
                  ),
                )
                dao.deleteByTitle(oldTitle)
                return@withTransaction destination to destinationWriteTime
              }
              // Remove a stale destination row so the primary-key update cannot fail.
              val migratedState = source.copy(mediaTitle = newTitle)
              writeJournal(
                WriteJournal(
                  expected = listOf(oldTitle to null, newTitle to stateFingerprint(migratedState)),
                  commitTimes = listOf(oldTitle to 0L, newTitle to sourceWriteTime),
                ),
              )
              dao.deleteByTitle(newTitle)
              dao.updateMediaTitle(oldTitle, newTitle)
              return@withTransaction migratedState to sourceWriteTime
            }
            val migratedState = source.copy(mediaTitle = newTitle)
            writeJournal(
              WriteJournal(
                expected = listOf(oldTitle to null, newTitle to stateFingerprint(migratedState)),
                commitTimes = listOf(oldTitle to 0L, newTitle to sourceWriteTime),
                tombstones = listOf(oldTitle to removedAt),
              ),
            )
            dao.updateMediaTitle(oldTitle, newTitle)
            migratedState to sourceWriteTime
          }
        if (migrated != null) {
          val (state, writeTime) = migrated
          stateCache.remove(oldTitle)
          stateCache[state.mediaTitle] = state
          setWriteTime(oldTitle, 0L)
          setWriteTime(newTitle, writeTime)
          val tombstoneCommitted = setTombstone(oldTitle, removedAt)
          if (!tombstoneCommitted) {
            // Keep the journal so recovery can retry the tombstone commit.
            return@withLock
          }
        }
        clearJournal()
      } catch (failure: Throwable) {
        clearJournal()
        throw failure
      }
    }
  }

  private companion object {
    const val WRITE_TIMES_PREFS = "playback_state_write_times"
    const val TOMBSTONES_PREFS = "playback_state_tombstones"
    const val JOURNAL_KEY = "write_journal"
  }
}
