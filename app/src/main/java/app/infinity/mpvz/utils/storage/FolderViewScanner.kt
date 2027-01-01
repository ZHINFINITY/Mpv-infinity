/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.utils.storage

import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import app.infinity.mpvz.database.dao.DirectoryScanDao
import app.infinity.mpvz.database.entities.DirectoryScanEntity
import app.infinity.mpvz.domain.media.model.VideoFolder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.PriorityQueue

/**
 * Folder View Scanner - Optimized for folder list view
 *
 * Only shows folders with immediate video children (not recursive)
 * Fast scanning using MediaStore + filesystem fallback
 */
object FolderViewScanner {
  private const val TAG = "FolderViewScanner"

  private data class FolderCache(
    val folders: List<VideoFolder>,
    val createdAt: Long,
    val optionsKey: String,
  )

  // MediaStore is already invalidated by library events; keep it warm between screen visits.
  // Serialized by folderCacheLock; clearCache() advances the generation so a scan that began
  // before the clear cannot restore its snapshot while a replacement load is starting.
  private val folderCacheLock = Any()
  private var folderCache: FolderCache? = null
  private var folderCacheGeneration = 0L
  private var folderScanSequence = 0L
  private var folderCacheWriteSequence = 0L
  private const val CACHE_TTL_MS = 5 * 60_000L

  // A cancelled scan can still be flushing its final non-cancellable REPLACE batch. Serialize
  // whole scans so a successor cannot write newer results while the predecessor still owns the
  // index, and the predecessor's late flush can never overwrite the successor's rows.
  private val indexScanMutex = Mutex()

  data class FolderScanResult(
    val folders: List<VideoFolder>,
    val providerReadSucceeded: Boolean,
  ) {
    val verifiedFresh: Boolean
      get() = providerReadSucceeded
  }

  /**
   * Clear cache (call when media library changes)
   */
  fun clearCache() {
    synchronized(folderCacheLock) {
      folderCache = null
      folderCacheGeneration++
    }
  }

  /**
   * Folder metadata
   */
  data class FolderData(
    val path: String,
    val name: String,
    val videoCount: Int,
    val totalSize: Long,
    val totalDuration: Long,
    val lastModified: Long,
    val hasSubfolders: Boolean = false,
  )

  /**
   * Helper data class for video info during scanning
   */
  private data class VideoInfo(
    val size: Long,
    val duration: Long,
    val dateModified: Long,
  )

  private data class FolderAggregate(
    var path: String,
    val videos: MutableList<VideoInfo> = mutableListOf(),
  )

  private data class DirectoryWork(
    val file: File,
    val rootPath: String,
    val isNoMediaRoot: Boolean,
    val lastScanned: Long,
  )

  private data class VerificationProgress(
    val token: Long,
    val scanKey: String,
    val attemptedPaths: MutableSet<String> = hashSetOf(),
  )

  // Serialized by indexScanMutex. A new manual refresh receives a fresh token, while bounded
  // continuation passes and replacement loads in the same refresh share attempted-path progress.
  private var verificationProgressState: VerificationProgress? = null

  private data class IndexedDirectorySnapshot(
    val entity: DirectoryScanEntity,
    val subdirectories: List<File>,
    val contentChanged: Boolean,
  )

  /**
   * Get all video folders for folder list view
   * Only shows folders with immediate video children (not recursive)
   */
  suspend fun getAllVideoFolders(
    context: Context,
    options: MediaScanOptions = MediaScanOptions(),
    forceFileSystemCheck: Boolean = false,
  ): List<VideoFolder> =
    getAllVideoFoldersScan(context, options, forceFileSystemCheck).folders

  /**
   * Refresh-path variant carrying whether the MediaStore reads completed. Failed reads still
   * return the usable rows collected so far, but must not be cached or certified fresh.
   */
  suspend fun getAllVideoFoldersScan(
    context: Context,
    options: MediaScanOptions = MediaScanOptions(),
    forceFileSystemCheck: Boolean = false,
  ): FolderScanResult =
    withContext(Dispatchers.IO) {
      val now = System.currentTimeMillis()

      // Return cached data if still valid
      var cachedResult: FolderScanResult? = null
      val (cacheGeneration, scanSequence) =
        synchronized(folderCacheLock) {
          folderCache?.let { cached ->
            if (
              !forceFileSystemCheck &&
                now - cached.createdAt < CACHE_TTL_MS &&
                cached.optionsKey == options.cacheKey
            ) {
              cachedResult = FolderScanResult(cached.folders, providerReadSucceeded = true)
            }
          }
          folderCacheGeneration to ++folderScanSequence
        }
      cachedResult?.let { return@withContext it }

      // Build fresh data
      val allFolders = mutableMapOf<String, FolderData>()
      val noMediaPathFilter = NoMediaPathFilter(options)

      // Step 1: Scan MediaStore (fast, covers most cases)
      val videoProviderReadSucceeded =
        scanMediaStoreImmediateChildren(context, allFolders, noMediaPathFilter)
      val audioProviderReadSucceeded =
        if (options.includeAudio) {
          scanAudioMediaStoreImmediateChildren(context, allFolders, noMediaPathFilter, options)
        } else {
          true
        }
      val providerReadSucceeded = videoProviderReadSucceeded && audioProviderReadSucceeded

      // Convert to VideoFolder list
      val result =
        allFolders.values
          .map { data ->
            VideoFolder(
              bucketId = data.path,
              name = data.name,
              path = data.path,
              videoCount = data.videoCount,
              totalSize = data.totalSize,
              totalDuration = data.totalDuration,
              lastModified = data.lastModified,
            )
          }.sortedBy { it.name.lowercase(Locale.getDefault()) }

      // Only cache complete MediaStore snapshots from the current cache generation; a partial
      // result must be retried, a superseded scan must not restore a cleared snapshot, and an
      // older overlapping scan must not overwrite a newer scan's result.
      if (providerReadSucceeded) {
        currentCoroutineContext().ensureActive()
        synchronized(folderCacheLock) {
          if (
            folderCacheGeneration == cacheGeneration &&
              scanSequence > folderCacheWriteSequence
          ) {
            folderCache = FolderCache(result, now, options.cacheKey)
            folderCacheWriteSequence = scanSequence
          }
        }
      }

      FolderScanResult(result, providerReadSucceeded)
    }

  suspend fun getIndexedNoMediaFolders(
    options: MediaScanOptions,
    dao: DirectoryScanDao,
  ): List<VideoFolder> =
    withContext(Dispatchers.IO) {
      if (!options.includeNoMediaFolders) return@withContext emptyList()
      dao
        .getEntries(options.cacheKey)
        .mapNotNull(::toVideoFolder)
        .sortedBy { it.name.lowercase(Locale.getDefault()) }
    }

  /**
   * Scans only hidden MediaStore gaps. Cached folders are available separately and this flow
   * emits small batches as filesystem results become available.
   */
  fun scanNoMediaFoldersIncrementally(
    context: Context,
    options: MediaScanOptions,
    dao: DirectoryScanDao,
    forceDiscovery: Boolean = false,
    forceVerification: Boolean = false,
    requireVerifiedScan: Boolean = false,
    verificationToken: Long = 0L,
    onVerificationIncomplete: (String, String, HiddenVerificationPhase) -> Unit =
      { _, _, _ -> },
    onVerificationComplete: (String, HiddenVerificationPhase) -> Unit = { _, _ -> },
    onVerificationCleared: (String, HiddenVerificationPhase) -> Unit = { _, _ -> },
    onRootEvicted: (String, HiddenVerificationPhase) -> Unit = { _, _ -> },
    isVerificationIncomplete: (String, HiddenVerificationPhase) -> Boolean = { _, _ -> false },
    onVerificationPaused: () -> Unit = {},
    onDiscoveryStarted: (String) -> Unit = {},
    onDiscoveryIncomplete: () -> Unit = {},
  ): Flow<List<VideoFolder>> =
    flow {
      if (!options.includeNoMediaFolders) return@flow
      val requireCompleteScan = forceVerification || requireVerifiedScan

      indexScanMutex.withLock {
        val scanKey = options.cacheKey
        val verificationProgress =
          if (verificationToken > 0L && requireCompleteScan) {
            verificationProgressState
              ?.takeIf { it.token == verificationToken && it.scanKey == scanKey }
              ?: VerificationProgress(verificationToken, scanKey).also {
                verificationProgressState = it
              }
          } else {
            null
          }

        fun markVerificationAttempt(pathKey: String) {
          verificationProgress?.attemptedPaths?.add(pathKey)
        }

        val cached =
          dao
            .getEntries(scanKey)
            .associateByTo(mutableMapOf()) { scanEntryKey(it.path) }

        fun ownerRootKey(
          pathKey: String,
          fallbackRootKey: String,
        ): String = cached[pathKey]?.let { entry -> scanEntryKey(entry.rootPath) } ?: fallbackRootKey

        val knownRoots = dao.getNoMediaRoots(scanKey).map(::File)
        val roots = linkedMapOf<String, File>()
        val storageVolumeRoots by lazy(LazyThreadSafetyMode.NONE) {
          StorageVolumeUtils.getStorageVolumeRoots(context)
        }
        knownRoots.forEach { root ->
          val rootPath = normalizeStoragePath(root.absolutePath) ?: root.absolutePath
          val rootKey = scanEntryKey(rootPath)
          val rootExists = root.exists()
          val rootIsDirectory = rootExists && root.isDirectory
          val rootAccessible = rootIsDirectory && root.canRead() && root.canExecute()
          val confirmedMissing =
            !rootExists && isConfirmedMissingStorageDirectory(root, storageVolumeRoots)
          if (rootExists && !rootIsDirectory) {
            dao.deleteRoot(scanKey, rootPath)
            removeCachedRoot(cached, rootPath)
            onRootEvicted(rootKey, HiddenVerificationPhase.CONTENT)
          } else if ((!rootExists || !rootAccessible) && !confirmedMissing) {
            onVerificationIncomplete(rootKey, rootKey, HiddenVerificationPhase.CONTENT)
            if (forceVerification && rootExists) {
              roots[scanEntryKey(rootPath)] = root
            }
          } else if (rootAccessible && isHiddenMediaRoot(root, options)) {
            roots[scanEntryKey(rootPath)] = root
          } else {
            dao.deleteRoot(scanKey, rootPath)
            removeCachedRoot(cached, rootPath)
            onRootEvicted(rootKey, HiddenVerificationPhase.CONTENT)
          }
        }

        discoverNoMediaRootsIncrementally(
          context = context,
          options = options,
          dao = dao,
          forceDiscovery = forceDiscovery,
          failOnIncomplete = forceDiscovery || requireCompleteScan,
          onVerificationIncomplete = onVerificationIncomplete,
          onVerificationComplete = onVerificationComplete,
          onVerificationCleared = onVerificationCleared,
          revisitIncomplete = forceVerification,
          isVerificationIncomplete = isVerificationIncomplete,
          onDiscoveryStarted = onDiscoveryStarted,
          onDiscoveryIncomplete = onDiscoveryIncomplete,
        ).forEach { root ->
          roots[scanEntryKey(root.absolutePath)] = root
        }

        val staleBefore = System.currentTimeMillis() - HIDDEN_DIRECTORY_RESCAN_INTERVAL_MS
        for (root in roots.values) {
          val rootPath = normalizeStoragePath(root.absolutePath) ?: continue
          val rootKey = scanEntryKey(rootPath)
          val queue = newDirectoryQueue()
          val queued = hashSetOf<String>()
          val indexUpdates = linkedMapOf<String, DirectoryScanEntity>()
          val childrenByParent = indexChildrenByParent(cached.values, rootPath)

          fun enqueue(work: DirectoryWork) {
            val key = scanEntryKey(work.file.absolutePath)
            if (queued.add(key)) queue += work
          }

          fun enqueueNewDirectory(
            directory: File,
            isNoMediaRoot: Boolean,
          ) {
            val path = normalizeStoragePath(directory.absolutePath) ?: return
            val key = scanEntryKey(path)
            if (key !in cached) {
              pendingDirectoryEntry(scanKey, path, rootPath, isNoMediaRoot).also { entry ->
                cached[key] = entry
                indexUpdates[key] = entry
              }
            }
            val entry = cached[key] ?: return
            enqueue(DirectoryWork(directory, rootPath, isNoMediaRoot, entry.lastScanned))
          }

          cached.values
            .asSequence()
            .filter { entry -> scanEntryKey(entry.rootPath) == rootKey }
            .filter { entry ->
              val entryKey = scanEntryKey(entry.path)
              shouldVisitIndexedHiddenDirectory(
                hasVerificationProgress = verificationProgress != null,
                attempted = verificationProgress?.attemptedPaths?.contains(entryKey) == true,
                forceVerification = forceVerification,
                verificationIncomplete =
                  verificationProgress != null &&
                    isVerificationIncomplete(entryKey, HiddenVerificationPhase.CONTENT),
                stale = entry.lastScanned <= staleBefore,
              )
            }
            .forEach { entry ->
              enqueue(
                DirectoryWork(
                  file = File(entry.path),
                  rootPath = rootPath,
                  isNoMediaRoot = scanEntryKey(entry.path) == rootKey,
                  lastScanned = entry.lastScanned,
                ),
              )
            }

          val existingRoot = cached[rootKey]
          if (existingRoot == null) {
            enqueueNewDirectory(root, isNoMediaRoot = true)
          } else if (!existingRoot.isNoMediaRoot || scanEntryKey(existingRoot.rootPath) != rootKey) {
            existingRoot
              .copy(
                rootPath = rootPath,
                isNoMediaRoot = true,
                lastScanned = 0L,
              ).also { promoted ->
                cached[rootKey] = promoted
                indexUpdates[rootKey] = promoted
                enqueue(DirectoryWork(root, rootPath, isNoMediaRoot = true, lastScanned = 0L))
              }
          }

          val folderUpdates = mutableListOf<VideoFolder>()
          val invalidRootKeys = hashSetOf<String>()
          var processed = 0
          // Keep every hidden-folder pass bounded so a forced verification does not hold the
          // shared index lock for an unbounded tree. Unverified work is reported and retried later,
          // with the least recently scanned directories first.
          val directoryLimit = MAX_INDEXED_DIRECTORIES_PER_ROOT
          try {
            while (queue.isNotEmpty() && processed < directoryLimit) {
              currentCoroutineContext().ensureActive()
              val work = queue.remove()
              val workRootKey = scanEntryKey(work.rootPath)
              if (workRootKey in invalidRootKeys) continue
              val directory = work.file
              val path = normalizeStoragePath(directory.absolutePath) ?: continue
              val pathKey = scanEntryKey(path)
              processed++

              if (!directory.exists() || !directory.isDirectory) {
                val unavailableMissingDirectory =
                  !directory.exists() &&
                    !isConfirmedMissingStorageDirectory(directory, storageVolumeRoots)
                if (hasUnreadableAncestor(directory, rootPath) || unavailableMissingDirectory) {
                  if (requireCompleteScan) {
                    onVerificationIncomplete(
                      pathKey,
                      ownerRootKey(pathKey, rootKey),
                      HiddenVerificationPhase.CONTENT,
                    )
                  }
                  markVerificationAttempt(pathKey)
                  deferIndexedDirectory(pathKey, cached, indexUpdates)
                  continue
                }
                deleteIndexedSubtree(dao, scanKey, path, cached, indexUpdates)
                onVerificationCleared(pathKey, HiddenVerificationPhase.CONTENT)
                continue
              }
              if (!directory.canRead() || !directory.canExecute()) {
                if (requireCompleteScan) {
                  onVerificationIncomplete(
                    pathKey,
                    ownerRootKey(pathKey, rootKey),
                    HiddenVerificationPhase.CONTENT,
                  )
                }
                markVerificationAttempt(pathKey)
                deferIndexedDirectory(pathKey, cached, indexUpdates)
                continue
              }

              val files = runCatching { directory.listFiles()?.toList() }.getOrNull()
              if (files == null) {
                if (!directory.exists()) {
                  val unavailableMissingDirectory =
                    !isConfirmedMissingStorageDirectory(directory, storageVolumeRoots)
                  if (hasUnreadableAncestor(directory, rootPath) || unavailableMissingDirectory) {
                    if (requireCompleteScan) {
                      onVerificationIncomplete(
                        pathKey,
                        ownerRootKey(pathKey, rootKey),
                        HiddenVerificationPhase.CONTENT,
                      )
                    }
                    markVerificationAttempt(pathKey)
                    deferIndexedDirectory(pathKey, cached, indexUpdates)
                    continue
                  }
                  deleteIndexedSubtree(dao, scanKey, path, cached, indexUpdates)
                  onVerificationCleared(pathKey, HiddenVerificationPhase.CONTENT)
                } else {
                  if (requireCompleteScan) {
                    onVerificationIncomplete(
                      pathKey,
                      ownerRootKey(pathKey, rootKey),
                      HiddenVerificationPhase.CONTENT,
                    )
                  }
                  markVerificationAttempt(pathKey)
                  deferIndexedDirectory(pathKey, cached, indexUpdates)
                }
                continue
              }
              if (work.isNoMediaRoot && !isHiddenMediaRoot(directory, options, files)) {
                invalidRootKeys += workRootKey
                dao.deleteRoot(scanKey, work.rootPath)
                removeCachedRoot(cached, work.rootPath)
                removeCachedRoot(indexUpdates, work.rootPath)
                onRootEvicted(workRootKey, HiddenVerificationPhase.CONTENT)
                continue
              }
              val snapshot =
                inspectIndexedDirectory(
                  directory = directory,
                  files = files,
                  rootPath = rootPath,
                  scanKey = scanKey,
                  options = options,
                  previous = cached[pathKey],
                  isNoMediaRoot = work.isNoMediaRoot,
                  forceVerification = requireCompleteScan,
                  onVerificationIncomplete = { childKey ->
                    onVerificationIncomplete(
                      childKey,
                      ownerRootKey(childKey, rootKey),
                      HiddenVerificationPhase.CONTENT,
                    )
                  },
                )
              cached[pathKey] = snapshot.entity
              indexUpdates[pathKey] = snapshot.entity

              val currentChildKeys =
                snapshot.subdirectories.mapTo(hashSetOf()) { child -> scanEntryKey(child.absolutePath) }
              childrenByParent[pathKey]
                .orEmpty()
                .filterNot(currentChildKeys::contains)
                .forEach { missingChildKey ->
                  val missingPath = cached[missingChildKey]?.path ?: return@forEach
                  val missingFile = File(missingPath)
                  val unavailableMissingDirectory =
                    !missingFile.exists() &&
                      !isConfirmedMissingStorageDirectory(missingFile, storageVolumeRoots)
                  if (requireCompleteScan) {
                    if (missingFile.exists()) {
                      return@forEach
                    }
                    if (hasUnreadableAncestor(missingFile, rootPath) || unavailableMissingDirectory) {
                      onVerificationIncomplete(
                        missingChildKey,
                        ownerRootKey(missingChildKey, rootKey),
                        HiddenVerificationPhase.CONTENT,
                      )
                      return@forEach
                    }
                  } else if (
                    isUnreadableOrUnderUnreadableAncestor(missingFile, rootPath) ||
                      unavailableMissingDirectory
                  ) {
                    return@forEach
                  }
                  deleteIndexedSubtree(dao, scanKey, missingPath, cached, indexUpdates)
                  onVerificationCleared(missingChildKey, HiddenVerificationPhase.CONTENT)
                }
              childrenByParent[pathKey] = currentChildKeys

              if (snapshot.contentChanged) {
                toVideoFolder(snapshot.entity)?.let(folderUpdates::add)
                if (folderUpdates.size >= EMIT_BATCH_SIZE) {
                  emit(folderUpdates.toList())
                  folderUpdates.clear()
                }
              }

              snapshot.subdirectories.forEach { child ->
                val childKey = scanEntryKey(child.absolutePath)
                if (childKey !in cached) {
                  enqueueNewDirectory(child, isNoMediaRoot = false)
                  childrenByParent.getOrPut(pathKey, ::hashSetOf) += childKey
                }
              }
              // Acknowledge the parent only after newly found children are queued, so a
              // cancellation at an emit boundary leaves the parent retryable by its successor.
              onVerificationComplete(pathKey, HiddenVerificationPhase.CONTENT)
              markVerificationAttempt(pathKey)

              if (indexUpdates.size >= INDEX_WRITE_BATCH_SIZE) {
                flushIndexUpdates(dao, indexUpdates, verificationToken)
              }
            }
          } finally {
            flushIndexUpdates(dao, indexUpdates, verificationToken)
          }

          if (folderUpdates.isNotEmpty()) emit(folderUpdates.toList())

          if (queue.isNotEmpty()) {
            if (requireCompleteScan) {
              onVerificationPaused()
            }
            Log.d(TAG, "Paused hidden-folder indexing with ${queue.size} directories queued: $rootPath")
          }
        }
      }
    }

  private fun inspectIndexedDirectory(
    directory: File,
    files: List<File>,
    rootPath: String,
    scanKey: String,
    options: MediaScanOptions,
    previous: DirectoryScanEntity?,
    isNoMediaRoot: Boolean,
    forceVerification: Boolean,
    onVerificationIncomplete: (String) -> Unit,
  ): IndexedDirectorySnapshot {
    val path = normalizeStoragePath(directory.absolutePath) ?: directory.absolutePath
    val fingerprint = directoryFingerprint(directory, files)
    if (forceVerification && hasUnreadableScannableChild(files)) {
      unreadableScannableChildren(files).forEach { child ->
        onVerificationIncomplete(scanEntryKey(child.absolutePath))
      }
    }
    val scannedAt = System.currentTimeMillis()
    val subdirectories = files.filter { it.isDirectory && shouldVisitDuringNoMediaScan(it) }
    val unchangedEntity = previous?.takeIf { it.fingerprint == fingerprint }
    val contentChanged = unchangedEntity == null

    val entity =
      if (unchangedEntity != null) {
        unchangedEntity.copy(
          rootPath = rootPath,
          isNoMediaRoot = isNoMediaRoot,
          lastScanned = scannedAt,
        )
      } else {
        var count = 0
        var size = 0L
        var duration = 0L
        var modified = 0L
        for (file in files) {
          if (!file.isFile || file.name.startsWith(".")) continue
          val isAudio = options.includeAudio && FileTypeUtils.isAudioFile(file)
          if (!isAudio && !FileTypeUtils.isVideoFile(file)) continue
          val mediaDuration = if (isAudio) FileTypeUtils.getDurationMs(file) else 0L
          if (isAudio && !options.includesAudioDuration(mediaDuration)) continue
          count++
          size += file.length()
          duration += mediaDuration
          modified = maxOf(modified, file.lastModified() / 1000)
        }
        DirectoryScanEntity(
          scanKey = scanKey,
          path = path,
          rootPath = rootPath,
          fingerprint = fingerprint,
          isNoMediaRoot = isNoMediaRoot,
          videoCount = count,
          totalSize = size,
          totalDuration = duration,
          lastModified = modified,
          hasSubfolders = subdirectories.isNotEmpty(),
          lastScanned = scannedAt,
        )
      }

    return IndexedDirectorySnapshot(entity, subdirectories, contentChanged)
  }

  private suspend fun discoverNoMediaRootsIncrementally(
    context: Context,
    options: MediaScanOptions,
    dao: DirectoryScanDao,
    forceDiscovery: Boolean,
    failOnIncomplete: Boolean,
    onVerificationIncomplete: (String, String, HiddenVerificationPhase) -> Unit,
    onVerificationComplete: (String, HiddenVerificationPhase) -> Unit,
    onVerificationCleared: (String, HiddenVerificationPhase) -> Unit,
    revisitIncomplete: Boolean = false,
    isVerificationIncomplete: (String, HiddenVerificationPhase) -> Boolean = { _, _ -> false },
    onDiscoveryStarted: (String) -> Unit = {},
    onDiscoveryIncomplete: () -> Unit = {},
  ): List<File> {
    val discoveryScanKey = options.rootDiscoveryCacheKey
    val cached =
      dao
        .getEntries(discoveryScanKey)
        .associateByTo(mutableMapOf()) { scanEntryKey(it.path) }
    val storageVolumeRoots by lazy(LazyThreadSafetyMode.NONE) {
      StorageVolumeUtils.getStorageVolumeRoots(context)
    }
    if (forceDiscovery) {
      // Revalidate completed entries from earlier scans from the search roots, but keep the
      // pending frontier so bounded passes in this refresh can continue where the previous one
      // stopped.
      val pendingFrontier =
        if (hasUnfinishedDiscovery(cached.values)) {
          cached.values.filter { entry -> entry.fingerprint.isEmpty() && entry.lastScanned == 0L }
        } else {
          emptyList()
        }
      withContext(NonCancellable) {
        dao.deleteScan(discoveryScanKey)
        if (pendingFrontier.isNotEmpty()) {
          dao.upsert(pendingFrontier)
        }
      }
      cached.clear()
      pendingFrontier.forEach { entry -> cached[scanEntryKey(entry.path)] = entry }
      onDiscoveryStarted(discoveryScanKey)
    }
    val primary = Environment.getExternalStorageDirectory()
    val searchRoots = linkedSetOf(primary)
    searchRoots += getPrimaryStorageSupplementalScanRoots(primary)
    StorageVolumeUtils.getExternalStorageVolumes(context).mapNotNullTo(searchRoots) { volume ->
      StorageVolumeUtils.getVolumePath(volume)?.let(::File)
    }

    val queue = newDirectoryQueue()
    val queued = hashSetOf<String>()
    val indexUpdates = linkedMapOf<String, DirectoryScanEntity>()
    val staleBefore = System.currentTimeMillis() - ROOT_DISCOVERY_RESCAN_INTERVAL_MS
    val found = linkedMapOf<String, File>()

    cached.values
      .asSequence()
      .filter(DirectoryScanEntity::isNoMediaRoot)
      .map { entry -> File(entry.path) }
      .filter { root -> root.exists() && root.canRead() && isHiddenMediaRoot(root, options) }
      .forEach { root -> found[scanEntryKey(root.absolutePath)] = root }

    fun enqueue(work: DirectoryWork) {
      val key = scanEntryKey(work.file.absolutePath)
      if (queued.add(key)) queue += work
    }

    fun enqueueNewDirectory(
      directory: File,
      rootPath: String,
    ) {
      val path = normalizeStoragePath(directory.absolutePath) ?: return
      val key = scanEntryKey(path)
      if (key !in cached) {
        pendingDirectoryEntry(discoveryScanKey, path, rootPath, isNoMediaRoot = false).also { entry ->
          cached[key] = entry
          indexUpdates[key] = entry
        }
      }
      val entry = cached[key] ?: return
      enqueue(DirectoryWork(directory, rootPath, isNoMediaRoot = false, entry.lastScanned))
    }

    cached.values
      .asSequence()
      .filter { entry ->
        entry.lastScanned <= staleBefore ||
          (revisitIncomplete &&
            isVerificationIncomplete(scanEntryKey(entry.path), HiddenVerificationPhase.DISCOVERY))
      }
      .forEach { entry ->
        enqueue(DirectoryWork(File(entry.path), entry.rootPath, isNoMediaRoot = false, entry.lastScanned))
      }
    searchRoots.forEach { root ->
      val rootPath = normalizeStoragePath(root.absolutePath) ?: return@forEach
      if (scanEntryKey(rootPath) !in cached) enqueueNewDirectory(root, rootPath)
    }

    fun reportIncomplete(pathKey: String, workRootKey: String) {
      val ownerRootKey =
        cached[pathKey]?.let { entry -> scanEntryKey(entry.rootPath) } ?: workRootKey
      onVerificationIncomplete(pathKey, ownerRootKey, HiddenVerificationPhase.DISCOVERY)
    }

    var processed = 0
    try {
      while (queue.isNotEmpty() && processed < MAX_DISCOVERY_DIRECTORIES) {
        currentCoroutineContext().ensureActive()
        val work = queue.remove()
        val directory = work.file
        val path = normalizeStoragePath(directory.absolutePath) ?: continue
        val pathKey = scanEntryKey(path)
        val workRootKey = scanEntryKey(work.rootPath)
        processed++

        if (!directory.exists() || !directory.isDirectory) {
          val unavailableMissingDirectory =
            !directory.exists() &&
              !isConfirmedMissingStorageDirectory(directory, storageVolumeRoots)
          if (hasUnreadableAncestor(directory, work.rootPath) || unavailableMissingDirectory) {
            if (failOnIncomplete) {
              reportIncomplete(pathKey, workRootKey)
            }
            deferIndexedDirectory(pathKey, cached, indexUpdates)
            continue
          }
          deleteIndexedSubtree(dao, discoveryScanKey, path, cached, indexUpdates)
          onVerificationCleared(pathKey, HiddenVerificationPhase.DISCOVERY)
          continue
        }
        if (!directory.canRead() || !directory.canExecute()) {
          if (failOnIncomplete) {
            reportIncomplete(pathKey, workRootKey)
          }
          deferIndexedDirectory(pathKey, cached, indexUpdates)
          continue
        }

        val files = runCatching { directory.listFiles()?.toList() }.getOrNull()
        if (files == null) {
          if (!directory.exists()) {
            val unavailableMissingDirectory =
              !isConfirmedMissingStorageDirectory(directory, storageVolumeRoots)
            if (hasUnreadableAncestor(directory, work.rootPath) || unavailableMissingDirectory) {
              if (failOnIncomplete) {
                reportIncomplete(pathKey, workRootKey)
              }
              deferIndexedDirectory(pathKey, cached, indexUpdates)
              continue
            }
            deleteIndexedSubtree(dao, discoveryScanKey, path, cached, indexUpdates)
            onVerificationCleared(pathKey, HiddenVerificationPhase.DISCOVERY)
          } else {
            if (failOnIncomplete) {
              reportIncomplete(pathKey, workRootKey)
            }
            deferIndexedDirectory(pathKey, cached, indexUpdates)
          }
          continue
        }
        val isHiddenRoot = isHiddenMediaRoot(directory, options, files)
        DirectoryScanEntity(
          scanKey = discoveryScanKey,
          path = path,
          rootPath = work.rootPath,
          fingerprint = directoryFingerprint(directory, files),
          isNoMediaRoot = isHiddenRoot,
          videoCount = 0,
          totalSize = 0L,
          totalDuration = 0L,
          lastModified = 0L,
          hasSubfolders = files.any { file -> file.isDirectory },
          lastScanned = System.currentTimeMillis(),
        ).also { entry ->
          cached[pathKey] = entry
          indexUpdates[pathKey] = entry
        }

        // Discovery only updates the discovery index. Preserve content-verification failures for
        // the content scan to clear after it verifies and publishes the folder count.
        onVerificationComplete(pathKey, HiddenVerificationPhase.DISCOVERY)
        if (isHiddenRoot) {
          found[pathKey] = directory
        } else {
          if (failOnIncomplete && hasUnreadableScannableChild(files)) {
            unreadableScannableChildren(files).forEach { child ->
              reportIncomplete(scanEntryKey(child.absolutePath), workRootKey)
            }
          }
          files
            .asSequence()
            .filter { file -> file.isDirectory && shouldVisitDuringNoMediaScan(file) }
            .forEach { child ->
              if (scanEntryKey(child.absolutePath) !in cached) {
                enqueueNewDirectory(child, work.rootPath)
              }
            }
        }

        if (indexUpdates.size >= INDEX_WRITE_BATCH_SIZE) {
          flushIndexUpdates(dao, indexUpdates)
        }
      }
    } finally {
      flushIndexUpdates(dao, indexUpdates)
    }

    if (queue.isNotEmpty()) {
      onDiscoveryIncomplete()
      Log.d(TAG, "Paused hidden-folder discovery with ${queue.size} directories queued")
    }
    return found.values.toList()
  }

  private fun pendingDirectoryEntry(
    scanKey: String,
    path: String,
    rootPath: String,
    isNoMediaRoot: Boolean,
  ): DirectoryScanEntity =
    DirectoryScanEntity(
      scanKey = scanKey,
      path = path,
      rootPath = rootPath,
      fingerprint = "",
      isNoMediaRoot = isNoMediaRoot,
      videoCount = 0,
      totalSize = 0L,
      totalDuration = 0L,
      lastModified = 0L,
      hasSubfolders = false,
      lastScanned = 0L,
    )

  private fun newDirectoryQueue(): PriorityQueue<DirectoryWork> =
    PriorityQueue(
      compareBy<DirectoryWork> { work -> work.lastScanned }
        .thenBy { work -> relativeScanDepth(work.file, work.rootPath) }
        .thenBy { work -> scanEntryKey(work.file.absolutePath) },
    )

  private fun indexChildrenByParent(
    entries: Collection<DirectoryScanEntity>,
    rootPath: String,
  ): MutableMap<String, MutableSet<String>> {
    val rootKey = scanEntryKey(rootPath)
    val result = mutableMapOf<String, MutableSet<String>>()
    entries.forEach { entry ->
      if (scanEntryKey(entry.rootPath) != rootKey) return@forEach
      val parent = parentStoragePath(entry.path) ?: return@forEach
      result.getOrPut(scanEntryKey(parent), ::hashSetOf) += scanEntryKey(entry.path)
    }
    return result
  }

  private fun relativeScanDepth(
    file: File,
    rootPath: String,
  ): Int {
    val path = scanEntryKey(file.absolutePath)
    val root = scanEntryKey(rootPath)
    if (path == root) return 0
    return path.removePrefix(root).count { it == '/' }
  }

  private suspend fun deleteIndexedSubtree(
    dao: DirectoryScanDao,
    scanKey: String,
    path: String,
    cached: MutableMap<String, DirectoryScanEntity>,
    pendingUpdates: MutableMap<String, DirectoryScanEntity>,
  ) {
    dao.deleteSubtree(scanKey, path, "$path/")
    val key = scanEntryKey(path)
    cached.keys.removeAll { candidate -> candidate == key || candidate.startsWith("$key/") }
    pendingUpdates.keys.removeAll { candidate -> candidate == key || candidate.startsWith("$key/") }
  }

  /**
   * Keeps an indexed directory and its subtree when access is temporarily unavailable, while
   * recording that this scan attempt happened so repeated passes do not immediately retry it.
   */
  private fun deferIndexedDirectory(
    pathKey: String,
    cached: MutableMap<String, DirectoryScanEntity>,
    pendingUpdates: MutableMap<String, DirectoryScanEntity>,
  ) {
    val entry = cached[pathKey] ?: return
    val deferred = entry.copy(lastScanned = System.currentTimeMillis())
    cached[pathKey] = deferred
    pendingUpdates[pathKey] = deferred
  }

  private fun invalidateVerificationProgress(verificationToken: Long) {
    if (verificationToken > 0L && verificationProgressState?.token == verificationToken) {
      verificationProgressState = null
    }
  }

  private suspend fun flushIndexUpdates(
    dao: DirectoryScanDao,
    pendingUpdates: MutableMap<String, DirectoryScanEntity>,
    verificationToken: Long = 0L,
  ) {
    if (pendingUpdates.isEmpty()) return
    val updates = pendingUpdates.values.toList()
    try {
      withContext(NonCancellable) { dao.upsert(updates) }
    } catch (t: Throwable) {
      invalidateVerificationProgress(verificationToken)
      throw t
    }
    pendingUpdates.clear()
  }

  private fun removeCachedRoot(
    cached: MutableMap<String, DirectoryScanEntity>,
    rootPath: String,
  ) {
    val rootKey = scanEntryKey(rootPath)
    cached.entries.removeAll { (_, entry) -> scanEntryKey(entry.rootPath) == rootKey }
  }

  private fun scanEntryKey(path: String): String =
    storagePathKey(path) ?: path.replace('\\', '/').trimEnd('/').lowercase(Locale.ROOT)

  private fun shouldVisitDuringNoMediaScan(directory: File): Boolean {
    val name = directory.name.lowercase(Locale.ROOT)
    return name !in NO_MEDIA_SCAN_SKIP_FOLDERS && directory.canRead() && directory.canExecute()
  }

  // Pending discovery rows are the saved frontier of a pass that stopped at the directory cap.
  private fun hasUnfinishedDiscovery(entries: Collection<DirectoryScanEntity>): Boolean =
    entries.any { entry -> entry.fingerprint.isEmpty() && entry.lastScanned == 0L }

  private fun isUnreadableOrUnderUnreadableAncestor(
    directory: File,
    rootPath: String,
  ): Boolean =
    (directory.exists() && (!directory.canRead() || !directory.canExecute())) ||
      hasUnreadableAncestor(directory, rootPath)

  private fun hasUnreadableAncestor(
    directory: File,
    rootPath: String,
  ): Boolean {
    val rootKey = scanEntryKey(rootPath)
    var ancestor = directory.parentFile ?: return false
    while (true) {
      val ancestorKey = scanEntryKey(ancestor.absolutePath)
      if (ancestorKey != rootKey && !ancestorKey.startsWith("$rootKey/")) return false
      if (
        ancestor.exists() &&
          ancestor.isDirectory &&
          (!ancestor.canRead() || !ancestor.canExecute())
      ) {
        return true
      }
      if (ancestorKey == rootKey) return false
      ancestor = ancestor.parentFile ?: return false
    }
  }

  private fun unreadableScannableChildren(files: List<File>): Sequence<File> =
    files.asSequence().filter { file ->
      file.isDirectory &&
        file.name.lowercase(Locale.ROOT) !in NO_MEDIA_SCAN_SKIP_FOLDERS &&
        (!file.canRead() || !file.canExecute())
    }

  private fun hasUnreadableScannableChild(files: List<File>): Boolean =
    unreadableScannableChildren(files).any()

  private fun isHiddenMediaRoot(
    directory: File,
    options: MediaScanOptions,
    files: List<File>? = null,
  ): Boolean =
    directory.name.startsWith(".") ||
      if (files == null) {
        options.normalizedHiddenFolderMarkerNames.any { File(directory, it).isFile }
      } else {
        files.any { file -> file.isFile && file.name in options.normalizedHiddenFolderMarkerNames }
      }

  private fun directoryFingerprint(
    directory: File,
    files: List<File>,
  ): String {
    var xor = 0L
    var sum = 0L
    files.forEach { file ->
      var entryHash = 17L
      entryHash = 31 * entryHash + file.name.hashCode()
      entryHash = 31 * entryHash + if (file.isDirectory) 1 else 0
      entryHash = 31 * entryHash + file.length()
      entryHash = 31 * entryHash + file.lastModified()
      val mixed = mixFingerprint(entryHash)
      xor = xor xor mixed
      sum += mixed
    }
    return buildString {
      append(java.lang.Long.toUnsignedString(directory.lastModified(), 16))
      append(':')
      append(files.size.toString(16))
      append(':')
      append(java.lang.Long.toUnsignedString(xor, 16))
      append(':')
      append(java.lang.Long.toUnsignedString(sum, 16))
    }
  }

  private fun mixFingerprint(value: Long): Long {
    var mixed = value
    mixed = (mixed xor (mixed ushr 30)) * -4658895280553007687L
    mixed = (mixed xor (mixed ushr 27)) * -7723592293110705685L
    return mixed xor (mixed ushr 31)
  }

  private fun toVideoFolder(entity: DirectoryScanEntity): VideoFolder? {
    if (entity.videoCount <= 0) return null
    return VideoFolder(
      bucketId = entity.path,
      name = leafStorageName(entity.path),
      path = entity.path,
      videoCount = entity.videoCount,
      totalSize = entity.totalSize,
      totalDuration = entity.totalDuration,
      lastModified = entity.lastModified,
    )
  }

  private const val EMIT_BATCH_SIZE = 64
  private const val INDEX_WRITE_BATCH_SIZE = 256
  private const val MAX_DISCOVERY_DIRECTORIES = 6_000
  private const val MAX_INDEXED_DIRECTORIES_PER_ROOT = 8_000
  private const val HIDDEN_DIRECTORY_RESCAN_INTERVAL_MS = 15 * 60_000L
  private const val ROOT_DISCOVERY_RESCAN_INTERVAL_MS = 30 * 60_000L
  private val NO_MEDIA_SCAN_SKIP_FOLDERS =
    setOf(
      ".thumbnails",
      "thumbnails",
      "cache",
      ".cache",
      "tmp",
      "temp",
      "lost.dir",
      "system",
      ".trash",
      "trash",
      "recycler",
    )

  /**
   * Scan MediaStore for all videos and build folder map (immediate children only)
   */
  private fun scanMediaStoreImmediateChildren(
    context: Context,
    folders: MutableMap<String, FolderData>,
    noMediaPathFilter: NoMediaPathFilter,
  ): Boolean {
    val projection =
      arrayOf(
        MediaStore.Video.Media.DATA,
        MediaStore.Video.Media.SIZE,
        MediaStore.Video.Media.DURATION,
        MediaStore.Video.Media.DATE_MODIFIED,
      )

    return try {
      val cursor =
        context.contentResolver.query(
          MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
          projection,
          null,
          null,
          null,
        )
      if (cursor == null) {
        Log.e(TAG, "MediaStore video folder scan returned null cursor")
        false
      } else {
        cursor.use { cursor ->
          val dataColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATA)
          val sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
          val durationColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
          val dateColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_MODIFIED)

          // Collect videos by folder
          val videosByFolder = mutableMapOf<String, FolderAggregate>()

          while (cursor.moveToNext()) {
            val videoPath = cursor.getString(dataColumn)
            val file = File(videoPath)

            if (!file.exists()) continue
            if (!FileTypeUtils.isVideoFile(file)) continue
            if (noMediaPathFilter.shouldExcludeDirectory(file.parentFile)) continue

            val folderPath = normalizeStoragePath(file.parent) ?: continue
            val folderKey = storagePathKey(folderPath) ?: continue
            val size = cursor.getLong(sizeColumn)
            val duration = cursor.getLong(durationColumn)
            val dateModified = cursor.getLong(dateColumn)

            val aggregate =
              videosByFolder.getOrPut(folderKey) {
                FolderAggregate(path = folderPath)
              }
            aggregate.path = choosePreferredStoragePath(aggregate.path, folderPath)
            aggregate.videos.add(
              VideoInfo(size, duration, dateModified),
            )
          }

          // Build parent -> direct children index for O(1) subfolder lookups
          val parentToChildKeys = mutableMapOf<String, MutableSet<String>>()
          for ((folderKey, aggregate) in videosByFolder) {
            val parentPath = aggregate.path.substringBeforeLast('/')
            val parentKey = storagePathKey(parentPath)
            if (parentKey != null) {
              parentToChildKeys.getOrPut(parentKey) { mutableSetOf() }.add(folderKey)
            }
          }

          // Build folder data - only count immediate children videos
          for ((folderKey, aggregate) in videosByFolder) {
            val folderPath = aggregate.path
            val videos = aggregate.videos
            var totalSize = 0L
            var totalDuration = 0L
            var lastModified = 0L

            for (video in videos) {
              totalSize += video.size
              totalDuration += video.duration
              if (video.dateModified > lastModified) {
                lastModified = video.dateModified
              }
            }

            // O(1) subfolder check using pre-built index
            val hasSubfolders = parentToChildKeys[folderKey]?.isNotEmpty() == true

            folders[folderKey] =
              FolderData(
                path = folderPath,
                name = leafStorageName(folderPath),
                videoCount = videos.size,
                totalSize = totalSize,
                totalDuration = totalDuration,
                lastModified = lastModified,
                hasSubfolders = hasSubfolders,
              )
          }
        }
        true
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(TAG, "MediaStore scan error", e)
      false
    }
  }

  private fun scanAudioMediaStoreImmediateChildren(
    context: Context,
    folders: MutableMap<String, FolderData>,
    noMediaPathFilter: NoMediaPathFilter,
    options: MediaScanOptions,
  ): Boolean {
    val projection =
      arrayOf(
        MediaStore.Audio.Media.DATA,
        MediaStore.Audio.Media.SIZE,
        MediaStore.Audio.Media.DURATION,
        MediaStore.Audio.Media.DATE_MODIFIED,
      )
    val audioByFolder = mutableMapOf<String, FolderAggregate>()
    return try {
      val cursor =
        context.contentResolver.query(
          MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
          projection,
          null,
          null,
          null,
        )
      if (cursor == null) {
        Log.e(TAG, "MediaStore audio folder scan returned null cursor")
        false
      } else {
        cursor.use { cursor ->
          val dataColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
          val sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
          val durationColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
          val dateColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED)
          while (cursor.moveToNext()) {
            val file = File(cursor.getString(dataColumn))
            if (!file.exists() || noMediaPathFilter.shouldExcludeDirectory(file.parentFile)) continue
            if (!FileTypeUtils.isAudioFile(file)) continue
            val duration = cursor.getLong(durationColumn)
            if (!options.includesAudioDuration(duration)) continue
            val folderPath = normalizeStoragePath(file.parent) ?: continue
            val folderKey = storagePathKey(folderPath) ?: continue
            val aggregate = audioByFolder.getOrPut(folderKey) { FolderAggregate(folderPath) }
            aggregate.videos += VideoInfo(cursor.getLong(sizeColumn), duration, cursor.getLong(dateColumn))
          }
        }

        for ((folderKey, aggregate) in audioByFolder) {
          val existing = folders[folderKey]
          val audioSize = aggregate.videos.sumOf { it.size }
          val audioDuration = aggregate.videos.sumOf { it.duration }
          val audioModified = aggregate.videos.maxOfOrNull { it.dateModified } ?: 0L
          val hasAudioSubfolders =
            audioByFolder.values.any { child ->
              areEquivalentStoragePaths(child.path.substringBeforeLast('/'), aggregate.path)
            }
          folders[folderKey] =
            if (existing == null) {
              FolderData(
                path = aggregate.path,
                name = leafStorageName(aggregate.path),
                videoCount = aggregate.videos.size,
                totalSize = audioSize,
                totalDuration = audioDuration,
                lastModified = audioModified,
                hasSubfolders = hasAudioSubfolders,
              )
            } else {
              existing.copy(
                videoCount = existing.videoCount + aggregate.videos.size,
                totalSize = existing.totalSize + audioSize,
                totalDuration = existing.totalDuration + audioDuration,
                lastModified = maxOf(existing.lastModified, audioModified),
                hasSubfolders = existing.hasSubfolders || hasAudioSubfolders,
              )
            }
        }
        true
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(TAG, "MediaStore audio folder scan error", e)
      false
    }
  }

  /**
   * Scan external volumes (USB OTG, SD cards) via filesystem
   */
  private fun scanFileSystemRoots(
    context: Context,
    folders: MutableMap<String, FolderData>,
    options: MediaScanOptions,
    noMediaPathFilter: NoMediaPathFilter,
    forceFileSystemCheck: Boolean,
  ) {
    try {
      val rootsToScan = linkedSetOf<File>()
      val primaryStorageRoot = Environment.getExternalStorageDirectory()

      if (shouldIncludePrimaryStorageInFilesystemFolderScan(options, forceFileSystemCheck)) {
        rootsToScan += primaryStorageRoot
      }

      rootsToScan += getPrimaryStorageSupplementalScanRoots(primaryStorageRoot)

      for (volume in StorageVolumeUtils.getExternalStorageVolumes(context)) {
        val volumePath = StorageVolumeUtils.getVolumePath(volume)
        if (volumePath == null) {
          continue
        }

        rootsToScan += File(volumePath)
      }

      for (root in rootsToScan) {
        if (!root.exists() || !root.canRead() || !root.isDirectory) {
          continue
        }

        scanDirectoryRecursive(
          root,
          folders,
          maxDepth = 20,
          options = options,
          noMediaPathFilter = noMediaPathFilter,
        )
      }
    } catch (e: Exception) {
      Log.e(TAG, "Filesystem folder scan error", e)
    }
  }

  /**
   * Recursively scan directory for videos
   */
  private fun scanDirectoryRecursive(
    directory: File,
    folders: MutableMap<String, FolderData>,
    maxDepth: Int,
    currentDepth: Int = 0,
    options: MediaScanOptions,
    noMediaPathFilter: NoMediaPathFilter,
  ) {
    if (currentDepth >= maxDepth) return
    if (!directory.exists() || !directory.canRead() || !directory.isDirectory) return
    if (FileFilterUtils.shouldSkipFolder(directory, options, noMediaPathFilter)) return

    try {
      val files = directory.listFiles() ?: return

      val mediaFiles = mutableListOf<File>()
      val subdirectories = mutableListOf<File>()

      for (file in files) {
        try {
          when {
            file.isDirectory -> {
              if (!FileFilterUtils.shouldSkipFolder(file, options, noMediaPathFilter)) {
                subdirectories.add(file)
              }
            }
            file.isFile -> {
              if (FileFilterUtils.shouldSkipFile(file, options, noMediaPathFilter)) {
                continue
              }
              if (FileTypeUtils.isSupportedMediaFile(file, options)) {
                val isAudio = FileTypeUtils.isAudioFile(file)
                val duration = if (isAudio) FileTypeUtils.getDurationMs(file) else 0L
                if (!isAudio || options.includesAudioDuration(duration)) {
                  mediaFiles.add(file)
                }
              }
            }
          }
        } catch (e: SecurityException) {
          continue
        }
      }

      // Add folder if it has videos
      if (mediaFiles.isNotEmpty()) {
        val folderPath = normalizeStoragePath(directory.absolutePath) ?: return
        val folderKey = storagePathKey(folderPath) ?: return

        // Skip if already from MediaStore
        if (!folders.containsKey(folderKey)) {
          var totalSize = 0L
          var lastModified = 0L

          var totalDuration = 0L
          for (media in mediaFiles) {
            totalSize += media.length()
            if (FileTypeUtils.isAudioFile(media)) totalDuration += FileTypeUtils.getDurationMs(media)
            val modified = media.lastModified()
            if (modified > lastModified) {
              lastModified = modified
            }
          }

          folders[folderKey] =
            FolderData(
              path = folderPath,
              name = leafStorageName(folderPath),
              videoCount = mediaFiles.size,
              totalSize = totalSize,
              totalDuration = totalDuration,
              lastModified = lastModified / 1000,
              hasSubfolders = subdirectories.isNotEmpty(),
            )
        } else {
          folders[folderKey]?.let { existing ->
            val preferredPath = choosePreferredStoragePath(existing.path, folderPath)
            folders[folderKey] =
              existing.copy(
                path = preferredPath,
                name = leafStorageName(preferredPath),
                hasSubfolders = existing.hasSubfolders || subdirectories.isNotEmpty(),
              )
          }
        }
      }

      // Recurse into subdirectories
      for (subdir in subdirectories) {
        scanDirectoryRecursive(subdir, folders, maxDepth, currentDepth + 1, options, noMediaPathFilter)
      }
    } catch (e: Exception) {
      Log.w(TAG, "Error scanning: ${directory.absolutePath}", e)
    }
  }
}
