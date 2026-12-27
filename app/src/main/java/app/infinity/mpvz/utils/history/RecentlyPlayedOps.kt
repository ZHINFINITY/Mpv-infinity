/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.utils.history

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import app.infinity.mpvz.database.entities.RecentlyPlayedEntity
import app.infinity.mpvz.domain.recentlyplayed.repository.RecentlyPlayedRepository
import app.infinity.mpvz.preferences.AdvancedPreferences
import app.infinity.mpvz.utils.media.PlaybackStateOps
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.koin.java.KoinJavaComponent.inject

internal fun shouldTrackWatchStatistics(
  recentlyPlayedEnabled: Boolean,
  watchStatisticsEnabled: Boolean,
): Boolean = recentlyPlayedEnabled && watchStatisticsEnabled

internal fun <T> visibleRecentlyPlayedItems(
  enabled: Boolean,
  items: List<T>,
): List<T> = if (enabled) items else emptyList()

object RecentlyPlayedOps {
  private val appContext: Context by inject(Context::class.java)
  private val repository: RecentlyPlayedRepository by inject(RecentlyPlayedRepository::class.java)
  private val preferences: AdvancedPreferences by inject(AdvancedPreferences::class.java)

  suspend fun addRecentlyPlayed(
    context: Context,
    filePath: String,
    fileName: String,
    videoTitle: String? = null,
    duration: Long = 0,
    fileSize: Long = 0,
    width: Int = 0,
    height: Int = 0,
    launchSource: String? = null,
    playlistId: Int? = null,
    aliases: List<String> = emptyList(),
  ) {
    // Check if recently played feature is enabled
    if (!isRecentlyPlayedEnabled()) return

    val uri = Uri.parse(filePath)

    if (uri.scheme in listOf("smb", "ftp", "ftps", "webdav", "webdavs")) return
    if (uri.host?.lowercase() in listOf("127.0.0.1", "localhost", "0.0.0.0")) return

    pendingRenamesMutex.withLock {
      flushPendingRenamesUnlocked(context)
      // Explicit policy: keep recording the fresh playback at filePath rather than dropping it.
      // If a prior rename from filePath is still stuck after flushing (and not actively moving),
      // drop that stale transfer so a later replay cannot move this new playback record onto the
      // old rename target.
      withContext(Dispatchers.IO) {
        if (dropPendingRenamesForSource(context, filePath)) {
          android.util.Log.w(
            "RecentlyPlayedOps",
            "Dropped unresolved pending rename for reused path before recording new playback: $filePath",
          )
        }
      }

      repository.addRecentlyPlayed(
        filePath,
        fileName,
        videoTitle,
        duration,
        fileSize,
        width,
        height,
        launchSource,
        playlistId,
      )
      try {
        recordWatchStatisticsUnlocked(context, filePath, aliases = aliases)
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (failure: Exception) {
        android.util.Log.w("RecentlyPlayedOps", "Watch statistics update failed", failure)
      }
    }
  }

  fun resolveRecentlyPlayedFilePath(context: Context, uri: Uri): String =
    when (uri.scheme) {
      "file" -> uri.path ?: uri.toString()
      "content" ->
        runCatching {
          context.contentResolver.query(
            uri,
            arrayOf(MediaStore.MediaColumns.DATA),
            null,
            null,
            null,
          )?.use { cursor ->
            if (cursor.moveToFirst()) {
              val columnIndex = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
              if (columnIndex != -1) cursor.getString(columnIndex) else null
            } else {
              null
            }
          }
        }.getOrNull() ?: uri.toString()
      else -> uri.toString()
    }

  suspend fun backfillWatchStatistics(context: Context) {
    pendingRenamesMutex.withLock {
      flushPendingRenamesUnlocked(context)
      backfillWatchStatisticsUnlocked(context)
    }
  }

  private suspend fun backfillWatchStatisticsUnlocked(context: Context) {
    if (!shouldTrackWatchStatistics(preferences.enableRecentlyPlayed.get(), preferences.enableWatchStatistics.get())) return
    withContext(Dispatchers.IO) {
      val history = repository.getRecentlyPlayed(limit = WatchStatisticsState.MAX_ITEMS)
      WatchStatisticsStore.backfillIfNeeded(context, history)
    }
  }

  private suspend fun recordWatchStatisticsUnlocked(context: Context, itemKey: String, aliases: List<String>) {
    if (!shouldTrackWatchStatistics(preferences.enableRecentlyPlayed.get(), preferences.enableWatchStatistics.get())) return
    if (!WatchStatisticsStore.isInitialized(context)) backfillWatchStatisticsUnlocked(context)
    if (!WatchStatisticsStore.isInitialized(context)) return
    withContext(Dispatchers.IO) {
      WatchStatisticsStore.record(context, itemKey, aliases)
    }
  }

  suspend fun clearAll() {
    repository.clearAll()
  }

  fun isRecentlyPlayedEnabled(): Boolean = preferences.enableRecentlyPlayed.get()

  suspend fun updateVideoTitle(
    filePath: String,
    videoTitle: String,
  ) {
    repository.updateVideoTitle(filePath, videoTitle)
  }

  suspend fun updateVideoMetadata(
    filePath: String,
    videoTitle: String?,
    duration: Long,
    fileSize: Long,
    width: Int,
    height: Int,
  ) {
    repository.updateVideoMetadata(filePath, videoTitle, duration, fileSize, width, height)
  }

  suspend fun getLastPlayed(): String? {
    return pendingRenamesMutex.withLock {
      withContext(Dispatchers.IO) {
        if (!isRecentlyPlayedEnabled()) return@withContext null
        flushPendingRenamesUnlocked(appContext)
        val pendingSources = pendingSourcePaths(appContext)
        val recent = kotlin.runCatching { repository.getRecentlyPlayed(limit = 50) }.getOrDefault(emptyList())
        for (entity in recent) {
          val path = entity.filePath
          if (isNonFileUri(path)) {
            return@withContext path
          }
          if (fileExists(path)) {
            return@withContext path
          } else if (path !in pendingSources) {
            kotlin.runCatching { repository.deleteByFilePath(path) }
          }
        }
        null
      }
    }
  }

  suspend fun getLastPlayedEntity(): app.infinity.mpvz.database.entities.RecentlyPlayedEntity? {
    return pendingRenamesMutex.withLock {
      withContext(Dispatchers.IO) {
        if (!isRecentlyPlayedEnabled()) return@withContext null
        flushPendingRenamesUnlocked(appContext)
        val pendingSources = pendingSourcePaths(appContext)
        val recent = kotlin.runCatching { repository.getRecentlyPlayed(limit = 50) }.getOrDefault(emptyList())
        for (entity in recent) {
          val path = entity.filePath
          if (isNonFileUri(path)) {
            return@withContext entity
          }
          if (fileExists(path)) {
            return@withContext entity
          } else if (path !in pendingSources) {
            kotlin.runCatching { repository.deleteByFilePath(path) }
          }
        }
        null
      }
    }
  }

  suspend fun hasRecentlyPlayed(): Boolean =
    withContext(Dispatchers.IO) {
      if (!isRecentlyPlayedEnabled()) return@withContext false
      getLastPlayed() != null
    }

  suspend fun getRecentlyPlayed(limit: Int = 50): List<RecentlyPlayedEntity> =
    if (isRecentlyPlayedEnabled()) repository.getRecentlyPlayed(limit) else emptyList()

  suspend fun getRecentlyPlayedCount(): Int =
    if (isRecentlyPlayedEnabled()) repository.getRecentlyPlayedCount() else 0

  fun observeRecentlyPlayed(limit: Int = 50): Flow<List<RecentlyPlayedEntity>> =
    combine(
      repository.observeRecentlyPlayed(limit),
      preferences.enableRecentlyPlayed.changes(),
    ) { items, enabled -> if (enabled) items else emptyList() }
      .distinctUntilChanged()
      .flowOn(Dispatchers.IO)

  @OptIn(ExperimentalCoroutinesApi::class)
  fun observeLastPlayedEntity(): Flow<RecentlyPlayedEntity?> =
    combine(
      repository.observeLastPlayed(),
      preferences.enableRecentlyPlayed.changes(),
    ) { _, enabled -> enabled }
      .mapLatest { enabled -> if (enabled) getLastPlayedEntity() else null }
      .distinctUntilChanged()
      .flowOn(Dispatchers.IO)

  @OptIn(ExperimentalCoroutinesApi::class)
  fun observeLastPlayedPath(): Flow<String?> =
    combine(
      repository.observeLastPlayedForHighlight(),
      preferences.enableRecentlyPlayed.changes(),
    ) { entity, enabled -> if (enabled) entity?.filePath else null }
      .mapLatest { path ->
        if (path.isNullOrEmpty()) {
          null
        } else if (fileExists(path)) {
          path
        } else {
          null
        }
      }.distinctUntilChanged()
      .flowOn(Dispatchers.IO)

  suspend fun onVideoDeleted(
    filePath: String,
    deletedBefore: Long = Long.MAX_VALUE,
  ) {
    if (filePath.isBlank()) return
    withContext(Dispatchers.IO) {
      kotlin.runCatching {
        if (deletedBefore == Long.MAX_VALUE) {
          repository.deleteByFilePath(filePath)
        } else {
          repository.deleteByFilePathBefore(filePath, deletedBefore)
        }
      }
    }
  }

  suspend fun onVideoFinished(context: Context, originalUri: String) {
    if (originalUri.isBlank()) return
    withContext(Dispatchers.IO) {
      val filePath = resolveRecentlyPlayedFilePath(context, Uri.parse(originalUri))
      if (filePath.isBlank()) return@withContext
      kotlin.runCatching { repository.deleteByFilePath(filePath) }
    }
  }

  private const val PENDING_RENAMES_PREFS = "recently_played_pending_renames"
  private const val PENDING_RENAMES_KEY = "entries"
  private val pendingRenamesLock = Any()
  private val pendingRenamesMutex = Mutex()
  private val activeFolderMoves = mutableMapOf<Pair<String, String>, Int>()

  private data class FileFingerprint(
    val size: Long,
    val lastModified: Long,
    val fileKey: String?,
  )

  private data class PendingRenameEntry(
    val oldPath: String,
    val newPath: String,
    val size: Long = -1L,
    val lastModified: Long = -1L,
    val fileKey: String? = null,
    val startedAt: Long = 0L,
    val playbackMigrated: Boolean = false,
  ) {
    fun hasFingerprint(): Boolean = size >= 0L && lastModified >= 0L

    fun matches(fingerprint: FileFingerprint): Boolean =
      size == fingerprint.size &&
        lastModified == fingerprint.lastModified &&
        (fileKey == null || fingerprint.fileKey == null || fileKey == fingerprint.fileKey)
  }

  private fun fingerprint(path: String): FileFingerprint? =
    runCatching {
      val file = java.io.File(path)
      if (!file.isFile) return@runCatching null
      val fileKey =
        runCatching {
          java.nio.file.Files
            .readAttributes(
              java.nio.file.Paths.get(path),
              java.nio.file.attribute.BasicFileAttributes::class.java,
            ).fileKey()
            ?.toString()
        }.getOrNull()
      FileFingerprint(file.length(), file.lastModified(), fileKey)
    }.getOrNull()

  private fun pendingEntry(
    oldPath: String,
    newPath: String,
    preferDestination: Boolean = false,
    startedAt: Long = System.currentTimeMillis(),
    fp: FileFingerprint? = null,
  ): PendingRenameEntry {
    val resolvedFp =
      fp ?: if (preferDestination) {
        fingerprint(newPath) ?: fingerprint(oldPath)
      } else {
        fingerprint(oldPath)
      }
    return PendingRenameEntry(
      oldPath = oldPath,
      newPath = newPath,
      size = resolvedFp?.size ?: -1L,
      lastModified = resolvedFp?.lastModified ?: -1L,
      fileKey = resolvedFp?.fileKey,
      startedAt = startedAt,
    )
  }

  suspend fun onVideoRenamed(
    context: Context,
    oldPath: String,
    newPath: String,
    startedAt: Long = System.currentTimeMillis(),
  ): Boolean {
    if (oldPath.isBlank() || newPath.isBlank() || oldPath == newPath) return true

    // SAF destinations are document URIs. They cannot be fingerprinted through
    // java.io.File, so handle them synchronously with the URI as the key (base behavior)
    // instead of deferring through the journal, which would drop the migration.
    if (newPath.startsWith("content:", ignoreCase = true)) {
      return withContext(Dispatchers.IO) {
        try {
          val newFileName =
            runCatching { Uri.parse(newPath).lastPathSegment }.getOrNull()?.takeIf { it.isNotBlank() }
              ?: java.io.File(oldPath).name
          repository.updateFilePath(oldPath, newPath, newFileName, 0L)
          if (shouldTrackWatchStatistics(preferences.enableRecentlyPlayed.get(), preferences.enableWatchStatistics.get())) {
            WatchStatisticsStore.rename(context, oldPath, newPath)
          }
          true
        } catch (e: Exception) {
          android.util.Log.w("RecentlyPlayedOps", "SAF rename bookkeeping failed: ${e.message}")
          false
        }
      }
    }

    return pendingRenamesMutex.withLock {
      val enqueued =
        withContext(Dispatchers.IO) {
          enqueuePendingRename(context, oldPath, newPath, startedAt)
        }
      withContext(Dispatchers.IO) {
        flushPendingRenamesUnlocked(context)
      }
      enqueued
    }
  }

  internal suspend fun beginFolderRename(
    context: Context,
    entries: List<Pair<String, String>>,
  ): Boolean {
    val valid = entries.filter { (oldPath, newPath) ->
      oldPath.isNotBlank() && newPath.isNotBlank() && oldPath != newPath
    }
    if (valid.isEmpty()) return true
    return pendingRenamesMutex.withLock {
      withContext(Dispatchers.IO) {
        synchronized(pendingRenamesLock) {
          val current = readPendingRenames(context)
          val additions = valid.map { (oldPath, newPath) -> pendingEntry(oldPath, newPath) }
          if (!writePendingRenames(context, current + additions)) {
            false
          } else {
            valid.forEach { entry ->
              activeFolderMoves[entry] = (activeFolderMoves[entry] ?: 0) + 1
            }
            true
          }
        }
      }
    }
  }

  internal suspend fun completeFolderRename(
    context: Context,
    entries: List<Pair<String, String>>,
    moved: Boolean,
  ) {
    val valid = entries.filter { (oldPath, newPath) ->
      oldPath.isNotBlank() && newPath.isNotBlank() && oldPath != newPath
    }
    if (valid.isEmpty()) return
    withContext(NonCancellable) {
      pendingRenamesMutex.withLock {
        withContext(Dispatchers.IO) {
          synchronized(pendingRenamesLock) {
            valid.forEach { entry ->
              val remaining = (activeFolderMoves[entry] ?: 0) - 1
              if (remaining <= 0) {
                activeFolderMoves.remove(entry)
              } else {
                activeFolderMoves[entry] = remaining
              }
            }
          }
          if (!moved) {
            removeCompletedPendingRenamesByPath(context, valid)
          }
        }
        if (moved) {
          flushPendingRenamesUnlocked(context)
        }
      }
    }
  }

  internal suspend fun flushPendingRenames(context: Context) {
    pendingRenamesMutex.withLock {
      flushPendingRenamesUnlocked(context)
    }
  }

  private suspend fun flushPendingRenamesUnlocked(context: Context) {
    withContext(Dispatchers.IO) {
      val pending = readPendingRenames(context)
      if (pending.isEmpty()) return@withContext
      val completed = mutableListOf<PendingRenameEntry>()
      val blockedPaths = mutableSetOf<String>()
      val pendingSources = pending.mapTo(mutableSetOf()) { it.oldPath }
      for (entry in pending) {
        val oldPath = entry.oldPath
        val newPath = entry.newPath
        if (oldPath in blockedPaths || newPath in blockedPaths) {
          blockedPaths.add(oldPath)
          blockedPaths.add(newPath)
          continue
        }
        val active = isActiveFolderMove(oldPath to newPath)
        val sourceFp = fingerprint(oldPath)
        val destFp = fingerprint(newPath)
        val sourceStillOriginal =
          entry.hasFingerprint() && sourceFp != null && entry.matches(sourceFp)
        val sourceReused = sourceFp != null && !sourceStillOriginal
        if (entry.hasFingerprint()) {
          if (destFp != null && !entry.matches(destFp)) {
            // Destination now holds an unrelated file. Do not move old records onto it.
            // If resume was already migrated to this destination, remove that migrated
            // row so the successor cannot read progress it never wrote.
            if (entry.playbackMigrated) {
              runCatching { PlaybackStateOps.onVideoDeleted(newPath) }
            }
            completed.add(entry)
            continue
          }
          if (destFp != null && sourceStillOriginal && !active) {
            // The source file was not removed. Keep its records with the source file.
            completed.add(entry)
            continue
          }
          if (destFp == null) {
            if (active) {
              blockedPaths.add(oldPath)
              blockedPaths.add(newPath)
              continue
            }
            // The original file is still at the source, so this chain link never ran.
            if (sourceStillOriginal) {
              completed.add(entry)
              continue
            }
            // Keep a genuine chain link only when its destination is the source of another
            // pending rename. Reused source paths must still let completed chains replay.
            if (newPath !in pendingSources) {
              completed.add(entry)
              continue
            }
          }
          if (active && sourceStillOriginal) {
            blockedPaths.add(oldPath)
            blockedPaths.add(newPath)
            continue
          }
          // If active and the source is now a different file, the move already finished.
          // Flush now so playback recorded at the reused source cannot replace old history.
        } else {
          if (active) {
            blockedPaths.add(oldPath)
            blockedPaths.add(newPath)
            continue
          }
          // An entry without a fingerprint is unverified. It must not authorize a transfer onto
          // a later occupant of the destination, so drop it instead of replaying it.
          if (!entry.hasFingerprint()) {
            completed.add(entry)
            continue
          }
          // Only treat an entry as abandoned after its owner has stopped (no active move):
          // if the old file still exists and the destination does not, the rename never completed.
          // Never drop an entry whose destination is the source of another pending rename.
          if (
            newPath !in pendingSources &&
            java.io.File(oldPath).exists() &&
            !java.io.File(newPath).exists()
          ) {
            completed.add(entry)
            continue
          }
        }
        try {
          // Migrate resume state before history. If it fails, history stays at the source so a
          // retry can still finish both steps without touching a reused source path.
          val sourceFreshAfter =
            when {
              !sourceReused -> 0L
              entry.startedAt > 0L -> entry.startedAt
              // Old journal entries have no start time. A reused source cannot prove ownership.
              else -> Long.MAX_VALUE
            }
          if (!entry.playbackMigrated) {
            if (!PlaybackStateOps.onVideoRenamed(oldPath, newPath, entry.startedAt, sourceFreshAfter)) {
              throw IllegalStateException("Playback state migration failed")
            }
            if (!markPendingPlaybackMigrated(context, oldPath, newPath)) {
              throw IllegalStateException("Could not persist rename progress")
            }
          }
          val newFileName = java.io.File(newPath).name
          repository.updateFilePath(oldPath, newPath, newFileName, sourceFreshAfter)
          // Watch statistics use a single digest per path. When the source path was reused, keep
          // the replacement file's statistics instead of moving them onto the old destination.
          if (!sourceReused) WatchStatisticsStore.rename(context, oldPath, newPath)
          completed.add(entry)
          android.util.Log.d("RecentlyPlayedOps", "Updated history: $oldPath -> $newPath")
        } catch (c: CancellationException) {
          if (completed.isNotEmpty()) {
            removeCompletedPendingRenamesByInstance(context, completed)
          }
          throw c
        } catch (e: Exception) {
          android.util.Log.w("RecentlyPlayedOps", "Failed to update history path: ${e.message}")
          blockedPaths.add(oldPath)
          blockedPaths.add(newPath)
        }
      }
      if (completed.isNotEmpty()) {
        removeCompletedPendingRenamesByInstance(context, completed)
      }
    }
  }

  private fun isActiveFolderMove(entry: Pair<String, String>): Boolean =
    synchronized(pendingRenamesLock) {
      (activeFolderMoves[entry] ?: 0) > 0
    }

  private fun pendingSourcePaths(context: Context): Set<String> =
    readPendingRenames(context).mapTo(mutableSetOf()) { it.oldPath }

  private fun dropPendingRenamesForSource(
    context: Context,
    sourcePath: String,
  ): Boolean {
    synchronized(pendingRenamesLock) {
      val current = readPendingRenames(context)
      val sourceFp = fingerprint(sourcePath)
      // A new playback at the old path owns that path now, even when a folder move is still
      // marked active. Drop the stale transfer so a later retry cannot move replacement state.
      // Keep an active transfer when the source still matches the original file: playback before
      // the physical move must still follow the file to its new path.
      val filtered =
        current.filterNot { entry ->
          if (entry.oldPath != sourcePath) return@filterNot false
          val originalStillAtSource =
            isActiveFolderMove(entry.oldPath to entry.newPath) &&
              entry.hasFingerprint() &&
              sourceFp != null &&
              entry.matches(sourceFp)
          !originalStillAtSource
        }
      if (filtered.size == current.size) return false
      writePendingRenames(context, filtered)
      return true
    }
  }

  private fun pendingRenamesPrefs(context: Context) =
    context.applicationContext.getSharedPreferences(PENDING_RENAMES_PREFS, Context.MODE_PRIVATE)

  private fun readPendingRenames(context: Context): List<PendingRenameEntry> =
    synchronized(pendingRenamesLock) {
      val raw = pendingRenamesPrefs(context).getString(PENDING_RENAMES_KEY, null) ?: return emptyList()
      runCatching {
        val array = JSONArray(raw)
        buildList {
          for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val oldPath = obj.optString("old")
            val newPath = obj.optString("new")
            if (oldPath.isNotBlank() && newPath.isNotBlank() && oldPath != newPath) {
              add(
                PendingRenameEntry(
                  oldPath = oldPath,
                  newPath = newPath,
                  size = obj.optLong("size", -1L),
                  lastModified = obj.optLong("lastModified", -1L),
                  fileKey = obj.optString("fileKey").takeIf { it.isNotBlank() },
                  startedAt = obj.optLong("startedAt", 0L),
                  playbackMigrated = obj.optBoolean("playbackMigrated", false),
                ),
              )
            }
          }
        }
      }.getOrDefault(emptyList())
    }

  private fun writePendingRenames(
    context: Context,
    entries: List<PendingRenameEntry>,
  ): Boolean {
    synchronized(pendingRenamesLock) {
      val editor = pendingRenamesPrefs(context).edit()
      if (entries.isEmpty()) {
        editor.remove(PENDING_RENAMES_KEY)
      } else {
        val array = JSONArray()
        entries.forEach { entry ->
          val obj =
            JSONObject()
              .put("old", entry.oldPath)
              .put("new", entry.newPath)
              .put("startedAt", entry.startedAt)
          if (entry.playbackMigrated) obj.put("playbackMigrated", true)
          if (entry.hasFingerprint()) {
            obj.put("size", entry.size)
            obj.put("lastModified", entry.lastModified)
            entry.fileKey?.let { obj.put("fileKey", it) }
          }
          array.put(obj)
        }
        editor.putString(PENDING_RENAMES_KEY, array.toString())
      }
      return editor.commit()
    }
  }

  private fun enqueuePendingRename(
    context: Context,
    oldPath: String,
    newPath: String,
    startedAt: Long,
  ): Boolean {
    synchronized(pendingRenamesLock) {
      val current = readPendingRenames(context)
      // Fingerprint the moved destination so a second rename between the same two paths (a
      // different file) is not mistaken for a duplicate of an earlier pending rename.
      val newFingerprint = fingerprint(newPath) ?: fingerprint(oldPath)
      // An entry without a fingerprint cannot be verified later. Do not persist unidentified
      // work: it must not authorize a transfer onto a later occupant of the destination.
      if (newFingerprint == null) return false
      val last = current.lastOrNull()
      val isDuplicate =
        last != null &&
          last.oldPath == oldPath &&
          last.newPath == newPath &&
          (newFingerprint == null || !last.hasFingerprint() || last.matches(newFingerprint))
      if (isDuplicate) {
        // Re-attempt durable persistence so a previously failed enqueue cannot stay
        // "pending only in memory". The write is idempotent for an identical entry.
        return writePendingRenames(context, current)
      }
      // Single-file callers invoke this after the move, so fingerprint the moved destination.
      // Pass the already-validated fingerprint so a disappearing destination cannot
      // turn a verified entry into a fingerprintless one.
      return writePendingRenames(
        context,
        current + pendingEntry(oldPath, newPath, preferDestination = true, startedAt = startedAt, fp = newFingerprint),
      )
    }
  }

  private fun markPendingPlaybackMigrated(
    context: Context,
    oldPath: String,
    newPath: String,
  ): Boolean =
    synchronized(pendingRenamesLock) {
      val current = readPendingRenames(context)
      var changed = false
      val updated =
        current.map { entry ->
          if (entry.oldPath == oldPath && entry.newPath == newPath && !entry.playbackMigrated) {
            changed = true
            entry.copy(playbackMigrated = true)
          } else {
            entry
          }
        }
      if (!changed) {
        true
      } else {
        writePendingRenames(context, updated)
      }
    }

  private fun removeCompletedPendingRenamesByPath(
    context: Context,
    completed: List<Pair<String, String>>,
  ) {
    synchronized(pendingRenamesLock) {
      val current = readPendingRenames(context)
      val filtered =
        current.filterNot { entry ->
          completed.any { done -> done.first == entry.oldPath && done.second == entry.newPath }
        }
      if (filtered.size != current.size) {
        writePendingRenames(context, filtered)
      }
    }
  }

  private fun removeCompletedPendingRenamesByInstance(
    context: Context,
    completed: List<PendingRenameEntry>,
  ) {
    synchronized(pendingRenamesLock) {
      val current = readPendingRenames(context)
      val completedKeys =
        completed.mapTo(mutableSetOf()) { done -> done.oldPath to done.newPath to done.startedAt }
      val filtered =
        current.filterNot { entry ->
          completedKeys.contains(entry.oldPath to entry.newPath to entry.startedAt)
        }
      if (filtered.size != current.size) {
        writePendingRenames(context, filtered)
      }
    }
  }

  @SuppressLint("UseKtx")
  private fun fileExists(path: String): Boolean =
    kotlin
      .runCatching {
        // For file paths, don't use Uri.parse as it treats # as fragment separator
        // Instead, check if it looks like a file path directly
        if (path.startsWith("/") || path.startsWith("file://")) {
          // It's a local file path - use it directly
          val filePath =
            if (path.startsWith("file://")) {
              path.removePrefix("file://")
            } else {
              path
            }
          java.io.File(filePath).exists()
        } else {
          // It's likely a network URI - parse it normally
          val uri = Uri.parse(path)
          val scheme = uri.scheme
          if (scheme == null || scheme.equals("file", ignoreCase = true)) {
            java.io.File(path).exists()
          } else {
            true
          }
        }
      }.getOrDefault(false)

  @SuppressLint("UseKtx")
  private fun isNonFileUri(path: String): Boolean =
    kotlin
      .runCatching {
        // For file paths starting with / or file://, don't parse as URI
        if (path.startsWith("/") || path.startsWith("file://")) {
          false
        } else {
          // For other paths, check if they have a non-file scheme
          val scheme = Uri.parse(path).scheme
          scheme != null && !scheme.equals("file", ignoreCase = true)
        }
      }.getOrDefault(false)
}
