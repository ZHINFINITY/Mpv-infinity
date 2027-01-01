/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.browser

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pins issue #243: refreshes wait for the media scan and reload before the spinner hides. */
class RefreshStatusContractTest {
  private val root =
    generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
      .first { File(it, "app/src/main/java/app/infinity/mpvz").isDirectory }

  private fun read(relative: String): String = File(root, relative).readText()

  @Test
  fun folderListPullRefreshAwaitsScanAndPublication() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/folderlist/FolderListViewModel.kt")
    val screen = read("app/src/main/java/app/infinity/mpvz/ui/browser/folderlist/FolderListScreen.kt")
    val refreshAwaitBody =
      viewModel
        .substringAfter("suspend fun refreshAwait()")
        .substringBefore("private fun abandonFolderPublicationWaiter(")
    val refreshBody =
      viewModel
        .substringAfter("private fun startFolderRefresh(")
        .substringBefore("private fun loadVideoFoldersForRefresh(")

    assertTrue(viewModel.contains("suspend fun refreshAwait()"))
    assertTrue(refreshAwaitBody.contains("startFolderRefresh(publicationWaiter = published)"))
    assertTrue(
      refreshAwaitBody.indexOf("startFolderRefresh(publicationWaiter = published)") in
        0 until refreshAwaitBody.indexOf("published.await()"),
    )
    assertFalse(refreshAwaitBody.contains(".join()"))
    assertTrue(viewModel.contains("fun softRefresh()"))
    assertTrue(viewModel.contains("onPublished?.invoke()"))
    assertTrue(refreshBody.contains("val scanConfirmed = triggerMediaScanAndAwait()"))
    assertTrue(
      refreshBody.indexOf("val scanConfirmed = triggerMediaScanAndAwait()") in
        0 until refreshBody.indexOf(
          "loadVideoFoldersForRefresh(generation, publicationWaiter, scanConfirmed)",
        ),
    )
    assertTrue(viewModel.contains("private suspend fun triggerMediaScanAndAwait(): Boolean"))
    assertTrue(refreshBody.contains("if (!isActive) return@launch"))
    assertTrue(screen.contains("onRefresh = { viewModel.refreshAwait() }"))
    assertTrue(screen.contains("viewModel.recalculateNewVideoCounts()\n            viewModel.softRefresh()"))
  }

  @Test
  fun folderRefreshCarriesWaiterAcrossSupersedingRefreshes() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/folderlist/FolderListViewModel.kt")
    val refreshAwaitBody =
      viewModel
        .substringAfter("suspend fun refreshAwait()")
        .substringBefore("private fun abandonFolderPublicationWaiter(")
    val startBody =
      viewModel
        .substringAfter("private fun startFolderRefresh(")
        .substringBefore("private fun loadVideoFoldersForRefresh(")
    val helperBody =
      viewModel
        .substringAfter("private fun loadVideoFoldersForRefresh(")
        .substringBefore("private suspend fun triggerMediaScanAndAwait(")
    val completeBody =
      viewModel
        .substringAfter("private fun completeFolderPublicationWaiters(")
        .substringBefore("private fun failFolderPublicationWaiters(")
    val failBody =
      viewModel
        .substringAfter("private fun failFolderPublicationWaiters(")
        .substringBefore("private fun notifyFolderSnapshotPublished(")
    val clearedBody =
      viewModel
        .substringAfter("override fun onCleared()")
        .substringBefore("private fun folderKey(")

    assertTrue(viewModel.contains("private data class FolderPublicationWaiter("))
    assertTrue(viewModel.contains("val deferred: CompletableDeferred<Boolean>"))
    assertTrue(viewModel.contains("val minimumGeneration: Long"))
    assertTrue(viewModel.contains("private val loadGeneration = AtomicLong(0L)"))
    assertTrue(viewModel.contains("private var refreshScanPending = false"))
    assertTrue(viewModel.contains("private var refreshScanConfirmed = false"))
    assertTrue(viewModel.contains("private var refreshVerificationPending = false"))
    assertTrue(
      viewModel.contains("private val folderPublicationWaiters = mutableListOf<FolderPublicationWaiter>()"),
    )
    assertTrue(viewModel.contains("FolderPublicationWaiter(loadGeneration.get() + 1, publicationWaiter)"))
    assertTrue(viewModel.contains("suspend fun refreshAwait(): Boolean"))
    assertTrue(refreshAwaitBody.contains("val published = CompletableDeferred<Boolean>()"))
    assertTrue(refreshAwaitBody.indexOf("published.await()") in 0 until refreshAwaitBody.indexOf("finally"))
    assertTrue(refreshAwaitBody.contains("} catch (e: CancellationException) {"))
    assertTrue(refreshAwaitBody.contains("Folder refresh did not publish a fresh snapshot"))
    assertTrue(refreshAwaitBody.contains("      false"))
    assertTrue(refreshAwaitBody.contains("abandonFolderPublicationWaiter(published)"))
    assertTrue(startBody.contains("return synchronized(publicationLock) {"))
    assertTrue(
      startBody.indexOf("refreshJob?.cancel()") in
        0 until startBody.indexOf("val generation = ++refreshGeneration"),
    )
    assertTrue(
      startBody.indexOf("loadGeneration.incrementAndGet()") in
        0 until startBody.indexOf("val generation = ++refreshGeneration"),
    )
    assertTrue(
      startBody.indexOf("currentScanJob?.cancel()") in
        0 until startBody.indexOf("val generation = ++refreshGeneration"),
    )
    assertTrue(startBody.contains("refreshScanPending = true"))
    assertTrue(startBody.contains("refreshScanConfirmed = false"))
    assertTrue(startBody.contains("refreshVerificationPending = false"))
    assertTrue(
      startBody.indexOf("refreshScanPending = true") in
        0 until startBody.indexOf("folderPublicationWaiters.add("),
    )
    assertTrue(startBody.contains("folderPublicationWaiters.add("))
    assertTrue(startBody.contains("val scanConfirmed = triggerMediaScanAndAwait()"))
    assertTrue(
      startBody.contains("loadVideoFoldersForRefresh(generation, publicationWaiter, scanConfirmed)"),
    )
    assertTrue(helperBody.contains("if (refreshGeneration != this.refreshGeneration) return null"))
    assertTrue(helperBody.contains("refreshScanPending = false"))
    assertTrue(helperBody.contains("refreshScanConfirmed = scanConfirmed"))
    assertTrue(helperBody.contains("refreshVerificationPending = true"))
    assertTrue(
      helperBody.indexOf("refreshScanPending = false") in
        0 until helperBody.indexOf("loadVideoFoldersLocked"),
    )
    assertTrue(helperBody.contains("if (publicationWaiter?.isCompleted == true)"))
    assertTrue(completeBody.contains("if (refreshScanPending) return"))
    assertTrue(completeBody.contains("if (generation != loadGeneration.get()) return"))
    assertTrue(completeBody.contains("refreshVerificationPending = false"))
    assertTrue(completeBody.contains("it.minimumGeneration <= generation"))
    assertTrue(completeBody.contains("scanConfirmed = refreshScanConfirmed"))
    assertTrue(completeBody.contains("it.deferred.complete(scanConfirmed)"))
    assertFalse(completeBody.contains("it.deferred.complete(Unit)"))
    assertTrue(failBody.contains("if (refreshScanPending) return"))
    assertTrue(failBody.contains("refreshVerificationPending = false"))
    assertTrue(failBody.contains("it.deferred.completeExceptionally(error)"))
    assertTrue(clearedBody.contains("folderPublicationWaiters.clear()"))
    assertTrue(clearedBody.contains("pending.forEach { it.deferred.cancel() }"))
    assertFalse(viewModel.contains("folderPublicationWaiter.set("))
  }

  @Test
  fun folderRefreshPreservesForcedDiscoveryAcrossReplacementLoads() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/folderlist/FolderListViewModel.kt")
    val scanner = read("app/src/main/java/app/infinity/mpvz/utils/storage/FolderViewScanner.kt")
    val failureTracker =
      read("app/src/main/java/app/infinity/mpvz/utils/storage/HiddenVerificationFailureTracker.kt")
    val repository = read("app/src/main/java/app/infinity/mpvz/repository/MediaFileRepository.kt")
    val startBody =
      viewModel
        .substringAfter("private fun startFolderRefresh(")
        .substringBefore("private fun loadVideoFoldersForRefresh(")
    val helperBody =
      viewModel
        .substringAfter("private fun loadVideoFoldersForRefresh(")
        .substringBefore("private suspend fun triggerMediaScanAndAwait(")
    val completeBody =
      viewModel
        .substringAfter("private fun completeFolderPublicationWaiters(")
        .substringBefore("private fun failFolderPublicationWaiters(")
    val failBody =
      viewModel
        .substringAfter("private fun failFolderPublicationWaiters(")
        .substringBefore("private fun notifyFolderSnapshotPublished(")
    val loadBody =
      viewModel
        .substringAfter("private fun loadVideoFoldersLocked(")
        .substringBefore("override fun onCleared()")

    assertTrue(viewModel.contains("private var refreshHiddenDiscoveryPending = false"))
    assertTrue(viewModel.contains("private val refreshHiddenDiscoveryResetKeys = hashSetOf<String>()"))
    assertTrue(startBody.contains("refreshHiddenDiscoveryPending = false"))
    assertTrue(startBody.contains("refreshHiddenDiscoveryResetKeys.clear()"))
    assertTrue(helperBody.contains("refreshHiddenDiscoveryPending = true"))
    assertTrue(completeBody.contains("refreshHiddenDiscoveryPending = false"))
    assertTrue(completeBody.contains("refreshHiddenDiscoveryResetKeys.clear()"))
    assertTrue(failBody.contains("refreshHiddenDiscoveryPending = false"))
    assertTrue(failBody.contains("refreshHiddenDiscoveryResetKeys.clear()"))
    assertTrue(loadBody.contains("val effectiveForceHiddenDiscovery ="))
    assertTrue(
      Regex(
        """val effectiveForceHiddenDiscovery =\s*""" +
          """forceHiddenDiscovery \|\|\s*""" +
          """\(refreshHiddenDiscoveryPending &&\s*""" +
          """MediaFileRepository\.currentRootDiscoveryCacheKey\(\) !in refreshHiddenDiscoveryResetKeys\)""",
      ).containsMatchIn(loadBody),
    )
    assertTrue(repository.contains("fun currentRootDiscoveryCacheKey(): String"))
    assertTrue(loadBody.contains("forceDiscovery = forceDiscoveryThisPass"))
    assertTrue(loadBody.contains("onDiscoveryStarted = { discoveryKey ->"))
    assertTrue(loadBody.contains("onDiscoveryIncomplete = {"))
    assertTrue(loadBody.contains("refreshHiddenDiscoveryResetKeys += discoveryKey"))
    assertFalse(loadBody.contains("refreshHiddenDiscoveryPending = false"))
    assertTrue(
      Regex(
        """onDiscoveryStarted = \{ discoveryKey ->\s*""" +
          """synchronized\(publicationLock\) \{\s*""" +
          """if \(\s*""" +
          """refreshGeneration == loadRefreshGeneration &&\s*""" +
          """refreshHiddenDiscoveryPending\s*""" +
          """\) \{\s*""" +
          """refreshHiddenDiscoveryResetKeys \+= discoveryKey\s*}\s*}\s*}""",
      ).containsMatchIn(loadBody),
    )
    assertTrue(repository.contains("onDiscoveryStarted = onDiscoveryStarted"))
    assertTrue(repository.contains("onDiscoveryIncomplete = onDiscoveryIncomplete"))
    assertTrue(scanner.contains("onDiscoveryStarted: (String) -> Unit = {}"))
    assertTrue(scanner.contains("onDiscoveryIncomplete: () -> Unit = {}"))
    assertTrue(scanner.contains("hasUnfinishedDiscovery(cached.values)"))
    assertTrue(scanner.contains("val pendingFrontier ="))
    assertTrue(scanner.contains("dao.upsert(pendingFrontier)"))
    assertTrue(scanner.contains("pendingFrontier.forEach { entry -> cached[scanEntryKey(entry.path)] = entry }"))
    assertTrue(
      Regex(
        """if \(forceDiscovery\) \{\s*""" +
          """.*?withContext\(NonCancellable\) \{\s*""" +
          """dao\.deleteScan\(discoveryScanKey\)\s*""" +
          """if \(pendingFrontier\.isNotEmpty\(\)\) \{\s*""" +
          """dao\.upsert\(pendingFrontier\)\s*}\s*}\s*""" +
          """cached\.clear\(\)\s*""" +
          """pendingFrontier\.forEach \{ entry -> cached\[scanEntryKey\(entry\.path\)\] = entry \}\s*""" +
          """onDiscoveryStarted\(discoveryScanKey\)\s*}""",
        RegexOption.DOT_MATCHES_ALL,
      ).containsMatchIn(scanner),
    )

    assertTrue(viewModel.contains("private var refreshHiddenVerificationPending = false"))
    assertTrue(startBody.contains("refreshHiddenVerificationPending = false"))
    assertTrue(helperBody.contains("refreshHiddenVerificationPending = true"))
    assertTrue(completeBody.contains("refreshHiddenVerificationPending = false"))
    assertTrue(failBody.contains("refreshHiddenVerificationPending = false"))
    assertTrue(
      viewModel.contains(
        "private val refreshHiddenVerificationFailures = HiddenVerificationFailureTracker()",
      ),
    )
    assertTrue(startBody.contains("refreshHiddenVerificationFailures.clear()"))
    assertFalse(helperBody.contains("refreshHiddenVerificationFailures.clear()"))
    assertTrue(viewModel.contains("val effectiveForceFileSystemCheck ="))
    assertTrue(
      viewModel.contains(
        "forceFileSystemCheck || refreshVerificationPending || folderPublicationWaiters.isNotEmpty()",
      ),
    )
    assertTrue(
      loadBody.indexOf("val effectiveForceFileSystemCheck =") in
        0 until loadBody.indexOf("currentScanJob?.cancel()"),
    )
    assertTrue(loadBody.contains("forceFileSystemCheck = effectiveForceFileSystemCheck"))
    assertTrue(viewModel.contains("val effectiveForceHiddenVerification ="))
    assertTrue(viewModel.contains("forceHiddenVerification || refreshHiddenVerificationPending"))
    assertTrue(loadBody.contains("forceHiddenDiscovery: Boolean = false"))
    assertTrue(loadBody.contains("forceHiddenVerification: Boolean = false"))
    assertTrue(loadBody.contains("if (effectiveForceHiddenDiscovery || indexedFolders.isEmpty())"))
    assertTrue(loadBody.contains("forceDiscovery = forceDiscoveryThisPass"))
    assertTrue(loadBody.contains("forceVerification = forceVerificationThisPass"))
    assertFalse(viewModel.contains("forceDiscovery = effectiveForceFileSystemCheck"))
    assertTrue(viewModel.contains("forceHiddenDiscovery = true"))
    assertTrue(viewModel.contains("forceHiddenVerification = true"))
    assertTrue(scanner.contains("forceVerification: Boolean = false"))
    assertTrue(scanner.contains("verificationToken: Long = 0L"))
    assertTrue(scanner.contains("shouldVisitIndexedHiddenDirectory("))
    assertTrue(scanner.contains("verificationProgress?.attemptedPaths?.contains(entryKey) == true"))
    assertFalse(scanner.contains("lastScanned < scanEpoch"))
    assertTrue(
      failureTracker.contains(
        "hasVerificationProgress -> !attempted || (forceVerification && verificationIncomplete)",
      ),
    )
    assertTrue(failureTracker.contains("forceVerification -> true"))
    assertTrue(failureTracker.contains("else -> stale"))
    assertTrue(repository.contains("forceVerification = forceVerification"))
    assertTrue(repository.contains("verificationToken = verificationToken"))
    assertTrue(viewModel.contains("retainOnUnverifiedRead = true"))
    assertTrue(viewModel.contains("verificationToken = hiddenVerificationToken"))
    assertTrue(viewModel.contains("private val nextHiddenVerificationToken = AtomicLong(0L)"))
    assertTrue(viewModel.contains("refreshHiddenVerificationToken = nextHiddenVerificationToken.incrementAndGet()"))
    assertFalse(viewModel.contains("refreshHiddenScanEpoch"))
  }

  @Test
  fun softFolderRefreshRetainsLastGoodListWhenReadUnverified() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/folderlist/FolderListViewModel.kt")
    val loadBody =
      viewModel
        .substringAfter("private fun loadVideoFoldersLocked(")
        .substringBefore("override fun onCleared()")
    val retainBody =
      viewModel
        .substringAfter("private fun shouldRetainExistingFolders(")
        .substringBefore("private fun publishFoldersIfCurrent(")

    val softRefreshBody =
      viewModel
        .substringAfter("fun softRefresh()")
        .substringBefore("private fun launchDeferredSoftRefreshIfIdle(")
    val startBody =
      viewModel
        .substringAfter("private fun startFolderRefresh(")
        .substringBefore("private fun loadVideoFoldersForRefresh(")
    val helperBody =
      viewModel
        .substringAfter("private fun loadVideoFoldersForRefresh(")
        .substringBefore("private suspend fun triggerMediaScanAndAwait(")
    assertTrue(
      Regex(
        """fun softRefresh\(\) \{\s*""" +
          """synchronized\(publicationLock\) \{\s*""" +
          """if \(refreshScanPending \|\| refreshVerificationPending \|\| """ +
          """folderPublicationWaiters\.isNotEmpty\(\)\) \{\s*""" +
          """deferredSoftRefresh = true\s*""" +
          """return\s*}\s*""" +
          """MediaFileRepository\.invalidateFolderCache\(\)\s*""" +
          """loadVideoFolders\(\s*forceFileSystemCheck = false,\s*""" +
          """retainOnUnverifiedRead = true,\s*\)\s*}\s*}""",
      ).containsMatchIn(viewModel),
    )
    assertTrue(softRefreshBody.indexOf("deferredSoftRefresh = true") < softRefreshBody.indexOf("return"))
    assertTrue(
      softRefreshBody.indexOf("folderPublicationWaiters.isNotEmpty()") <
        softRefreshBody.indexOf("MediaFileRepository.invalidateFolderCache()"),
    )
    assertTrue(
      softRefreshBody.indexOf("folderPublicationWaiters.isNotEmpty()") <
        softRefreshBody.indexOf("loadVideoFolders("),
    )
    assertTrue(viewModel.contains("private var deferredSoftRefresh = false"))
    assertTrue(
      Regex(
        """private fun launchDeferredSoftRefreshIfIdle\(\) \{\s*""" +
          """synchronized\(publicationLock\) \{\s*""" +
          """if \(\s*""" +
          """!deferredSoftRefresh \|\|\s*""" +
          """refreshScanPending \|\|\s*""" +
          """refreshVerificationPending \|\|\s*""" +
          """folderPublicationWaiters\.isNotEmpty\(\)\s*""" +
          """\) \{\s*""" +
          """return\s*}\s*""" +
          """deferredSoftRefresh = false\s*}\s*""" +
          """viewModelScope\.launch\(Dispatchers\.IO\) \{ softRefresh\(\) \}""",
      ).containsMatchIn(viewModel),
    )
    assertTrue(startBody.contains("launchDeferredSoftRefreshIfIdle()"))
    val errorCleanupIndex = startBody.lastIndexOf("refreshScanPending = false")
    val errorWaitersIndex = startBody.indexOf("pending?.forEach { it.deferred.completeExceptionally(e) }")
    val errorDeferredLaunchIndex = startBody.indexOf("launchDeferredSoftRefreshIfIdle()")
    assertTrue(errorCleanupIndex >= 0)
    assertTrue(errorWaitersIndex > errorCleanupIndex)
    assertTrue(errorDeferredLaunchIndex > errorWaitersIndex)
    assertTrue(helperBody.contains("launchDeferredSoftRefreshIfIdle()"))
    assertEquals(
      3,
      Regex("""launchDeferredSoftRefreshIfIdle\(\)""").findAll(loadBody).count(),
    )
    val videoLoadBody = loadBody.substringAfter("MediaFileRepository.getAllVideoFoldersFastResult(")
    val postScanPublishIndex =
      videoLoadBody.indexOf("notifyFolderSnapshotPublished(generation, onPublished, snapshotVerified)")
    assertTrue(postScanPublishIndex >= 0)
    val deferredReleaseIndex =
      videoLoadBody.indexOf("launchDeferredSoftRefreshIfIdle()", postScanPublishIndex)
    assertTrue(deferredReleaseIndex > postScanPublishIndex)
    assertTrue(deferredReleaseIndex < videoLoadBody.indexOf("MetadataRetrieval.enrichFoldersIfNeeded("))
    assertTrue(loadBody.contains("retainOnUnverifiedRead: Boolean = false"))
    assertEquals(2, Regex("""shouldRetainExistingFolders\(""").findAll(loadBody).count())
    assertTrue(
      loadBody.indexOf("shouldRetainExistingFolders(") in
        0 until loadBody.indexOf("publishFoldersIfCurrent(generation, audioScan.folders)"),
    )
    val mediaRetainIndex = loadBody.indexOf("Retaining folder list after unverified MediaStore read")
    assertTrue(mediaRetainIndex in 0 until loadBody.indexOf("val mediaStoreFolders = mediaStoreScan.folders"))
    assertEquals(
      2,
      Regex(
        """notifyFolderSnapshotPublished\(generation, onPublished, snapshotVerified = false\)""",
      ).findAll(loadBody).count(),
    )
    assertTrue(loadBody.contains("Retaining folder list after unverified audio read"))
    assertTrue(loadBody.contains("Retaining folder list after unverified MediaStore read"))
    assertTrue(retainBody.contains("if (!retainOnUnverifiedRead || snapshotVerified) return false"))
    assertTrue(retainBody.contains("synchronized(publicationLock)"))
    assertTrue(
      retainBody.contains(
        "generation == loadGeneration.get() && _allVideoFolders.value.isNotEmpty()",
      ),
    )
  }

  @Test
  fun cancelledFolderLoadsDoNotClearReplacementLoadingState() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/folderlist/FolderListViewModel.kt")
    val guardedCleanup =
      Regex(
        """finally \{\s*synchronized\(publicationLock\) \{\s*if \(generation == loadGeneration\.get\(\)\) \{\s*_isLoading\.value = false\s*_isEnriching\.value = false\s*_scanStatus\.value = null\s*}\s*}\s*launchDeferredSoftRefreshIfIdle\(\)\s*}""",
      )

    assertEquals(2, guardedCleanup.findAll(viewModel).count())
    assertFalse(Regex("""finally \{\s*_isLoading\.value = false""").containsMatchIn(viewModel))
  }

  @Test
  fun folderLoadsGuardInitialStateWritesByGeneration() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/folderlist/FolderListViewModel.kt")
    val audioInitialWrites =
      Regex(
        """synchronized\(publicationLock\) \{\s*if \(generation == loadGeneration\.get\(\)\) \{\s*_isLoading\.value = _allVideoFolders\.value\.isEmpty\(\)\s*_scanStatus\.value = "Reading music library\.\.\."\s*}\s*}""",
      )
    val videoInitialWrites =
      Regex(
        """synchronized\(publicationLock\) \{\s*val existing = _allVideoFolders\.value\.isNotEmpty\(\)\s*if \(generation == loadGeneration\.get\(\) && !existing\) \{\s*_isLoading\.value = true\s*_scanStatus\.value = "Reading media library\.\.\."\s*}\s*existing\s*}""",
      )
    val progressWrites =
      Regex(
        """synchronized\(publicationLock\) \{\s*if \(generation == loadGeneration\.get\(\)\) \{\s*_scanStatus\.value = "Found [^"]+ folders"\s*}\s*}""",
      )
    val statusWrites =
      Regex(
        """synchronized\(publicationLock\) \{\s*if \(generation == loadGeneration\.get\(\)\) \{\s*_scanStatus\.value = status\s*}\s*}""",
      )
    val metadataStartWrites =
      Regex(
        """synchronized\(publicationLock\) \{\s*if \(generation == loadGeneration\.get\(\)\) \{\s*_isEnriching\.value = true\s*_scanStatus\.value = "Processing metadata\.\.\."\s*}\s*}""",
      )

    assertTrue(audioInitialWrites.containsMatchIn(viewModel))
    assertTrue(videoInitialWrites.containsMatchIn(viewModel))
    assertTrue(progressWrites.containsMatchIn(viewModel))
    assertTrue(viewModel.contains("private fun setScanStatusIfCurrent(generation: Long, status: String)"))
    assertTrue(statusWrites.containsMatchIn(viewModel))
    assertEquals(
      3,
      Regex("""setScanStatusIfCurrent\(\s*generation,""").findAll(viewModel).count(),
    )
    assertTrue(metadataStartWrites.containsMatchIn(viewModel))
  }

  @Test
  fun folderLoadSetupAndSnapshotsAreSerialized() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/folderlist/FolderListViewModel.kt")
    val loadBody =
      viewModel
        .substringAfter("private fun loadVideoFoldersLocked(")
        .substringBefore("override fun onCleared()")
    val publishBody =
      viewModel
        .substringAfter("private fun publishFoldersIfCurrent(")
        .substringBefore("private fun completeFolderPublicationWaiters(")

    assertTrue(viewModel.contains("private val publicationLock = Any()"))
    assertTrue(
      Regex(
        """private fun loadVideoFolders\(\s*forceFileSystemCheck: Boolean = false,\s*onPublished: \(\(\) -> Unit\)\? = null,\s*retainOnUnverifiedRead: Boolean = false,\s*\): Job =\s*synchronized\(publicationLock\) \{""",
      ).containsMatchIn(viewModel),
    )
    assertTrue(viewModel.contains("private fun loadVideoFoldersLocked("))
    assertTrue(
      loadBody.indexOf("val generation = loadGeneration.incrementAndGet()") in
        0 until loadBody.indexOf("currentScanJob?.cancel()"),
    )
    assertEquals(2, Regex("""currentScanJob = job""").findAll(loadBody).count())
    assertTrue(publishBody.contains("synchronized(publicationLock)"))
    assertTrue(
      publishBody.indexOf("if (generation != loadGeneration.get())") in
        0 until publishBody.indexOf("_allVideoFolders.value = folders"),
    )
    assertFalse(loadBody.contains("_allVideoFolders.value ="))
    assertEquals(7, Regex("""if \(!publishFoldersIfCurrent\(generation, """).findAll(loadBody).count())
  }

  @Test
  fun folderRefreshSignalsPublicationAfterHiddenFolderScan() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/folderlist/FolderListViewModel.kt")
    val hiddenScanBody =
      viewModel
        .substringAfter("private fun loadVideoFoldersLocked(")
        .substringAfter("scanNoMediaFoldersIncrementally(")
    val finalHiddenMerge =
      hiddenScanBody.indexOf("mediaStoreFolders, MediaFileRepository.getIndexedNoMediaFolders()")
    val published = hiddenScanBody.indexOf("notifyFolderSnapshotPublished(generation, onPublished,")
    val enrichment = hiddenScanBody.indexOf("MetadataRetrieval.enrichFoldersIfNeeded(")

    assertTrue(finalHiddenMerge >= 0)
    assertTrue(published in (finalHiddenMerge + 1) until enrichment)
  }

  @Test
  fun videoListPullRefreshAwaitsScanAndReloadWithoutFixedDelay() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/videolist/VideoListViewModel.kt")
    val screen = read("app/src/main/java/app/infinity/mpvz/ui/browser/videolist/VideoListScreen.kt")
    val refreshAwaitBody =
      viewModel
        .substringAfter("suspend fun refreshAwait()")
        .substringBefore("private fun abandonVideoPublicationWaiter(")
    val refreshBody =
      viewModel
        .substringAfter("private fun startRefresh(")
        .substringBefore("private fun loadVideosForRefresh(")

    assertTrue(viewModel.contains("suspend fun refreshAwait()"))
    assertTrue(refreshAwaitBody.contains("startRefresh(publicationWaiter = published)"))
    assertTrue(
      refreshAwaitBody.indexOf("startRefresh(publicationWaiter = published)") in
        0 until refreshAwaitBody.indexOf("published.await()"),
    )
    assertFalse(refreshAwaitBody.contains(".join()"))
    assertTrue(viewModel.contains("MediaScanUtils.scanPathsAndAwait("))
    assertTrue(
      refreshBody.indexOf("scanBucketMediaAndAwait()") in
        0 until refreshBody.indexOf(
          "loadVideosForRefresh(generation, publicationWaiter, scanConfirmed)",
        ),
    )
    assertTrue(refreshBody.contains("if (!isActive) return@launch"))
    assertFalse(viewModel.contains("delay(1000)"))
    assertTrue(screen.contains("onRefresh = { viewModel.refreshAwait() }"))
  }

  @Test
  fun videoRefreshWaitsForReplacementPublicationAndKeepsForcedVerification() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/videolist/VideoListViewModel.kt")
    val startBody =
      viewModel
        .substringAfter("private fun startRefresh(")
        .substringBefore("private fun loadVideosForRefresh(")
    val helperBody =
      viewModel
        .substringAfter("private fun loadVideosForRefresh(")
        .substringBefore("private fun loadVideos(")
    val loadBody =
      viewModel
        .substringAfter("private fun loadVideosLocked(")
        .substringBefore("override fun onCleared()")
    val completeBody =
      viewModel
        .substringAfter("private fun completeVideoPublicationWaiters(")
        .substringBefore("private fun failVideoPublicationWaiters(")
    val failBody =
      viewModel
        .substringAfter("private fun failVideoPublicationWaiters(")
        .substringBefore("private fun startRefresh(")
    val refreshAwaitBody =
      viewModel
        .substringAfter("suspend fun refreshAwait()")
        .substringBefore("private fun abandonVideoPublicationWaiter(")
    val clearedBody =
      viewModel
        .substringAfter("override fun onCleared()")
        .substringBefore("/**\n   * Set flag indicating videos were deleted or moved")

    assertTrue(viewModel.contains("private data class VideoPublicationWaiter("))
    assertTrue(viewModel.contains("val deferred: CompletableDeferred<Boolean>"))
    assertTrue(viewModel.contains("val minimumGeneration: Long"))
    assertTrue(viewModel.contains("private var refreshScanPending = false"))
    assertTrue(viewModel.contains("private var refreshScanConfirmed = false"))
    assertTrue(viewModel.contains("private var refreshVerificationPending = false"))
    assertTrue(
      viewModel.contains("private val videoPublicationWaiters = mutableListOf<VideoPublicationWaiter>()"),
    )
    assertTrue(viewModel.contains("VideoPublicationWaiter(loadGeneration.get() + 1, publicationWaiter)"))
    assertTrue(viewModel.contains("suspend fun refreshAwait(): Boolean"))
    assertTrue(refreshAwaitBody.contains("val published = CompletableDeferred<Boolean>()"))
    assertTrue(refreshAwaitBody.indexOf("published.await()") in 0 until refreshAwaitBody.indexOf("finally"))
    assertTrue(refreshAwaitBody.contains("} catch (e: CancellationException) {"))
    assertTrue(refreshAwaitBody.contains("Video refresh did not publish a fresh snapshot"))
    assertTrue(refreshAwaitBody.contains("      false"))
    assertTrue(startBody.contains("return synchronized(publishLock) {"))
    assertTrue(
      startBody.indexOf("refreshJob?.cancel()") in
        0 until startBody.indexOf("val generation = ++refreshGeneration"),
    )
    assertTrue(
      startBody.indexOf("loadGeneration.incrementAndGet()") in
        0 until startBody.indexOf("val generation = ++refreshGeneration"),
    )
    assertTrue(startBody.contains("refreshScanPending = true"))
    assertTrue(startBody.contains("refreshScanConfirmed = false"))
    assertTrue(startBody.contains("refreshVerificationPending = false"))
    assertTrue(
      startBody.indexOf("refreshScanPending = true") in
        0 until startBody.indexOf("videoPublicationWaiters.add("),
    )
    assertTrue(startBody.contains("videoPublicationWaiters.add("))
    assertTrue(startBody.contains("val scanConfirmed = scanBucketMediaAndAwait()"))
    assertTrue(
      startBody.contains("loadVideosForRefresh(generation, publicationWaiter, scanConfirmed)"),
    )
    assertTrue(helperBody.contains("if (refreshGeneration != this.refreshGeneration) return null"))
    assertTrue(helperBody.contains("refreshScanPending = false"))
    assertTrue(helperBody.contains("refreshScanConfirmed = scanConfirmed"))
    assertTrue(helperBody.contains("refreshVerificationPending = true"))
    assertTrue(
      helperBody.indexOf("refreshScanPending = false") in
        0 until helperBody.indexOf("loadVideosLocked(forceFileSystemCheck = true"),
    )
    assertTrue(helperBody.contains("if (publicationWaiter?.isCompleted == true)"))
    assertTrue(completeBody.contains("if (refreshScanPending) return"))
    assertTrue(completeBody.contains("if (generation != loadGeneration.get()) return"))
    assertTrue(completeBody.contains("snapshotVerified: Boolean"))
    assertTrue(completeBody.contains("refreshVerificationPending = false"))
    assertTrue(completeBody.contains("it.minimumGeneration <= generation"))
    assertTrue(completeBody.contains("scanConfirmed = refreshScanConfirmed && snapshotVerified"))
    assertTrue(completeBody.contains("it.deferred.complete(scanConfirmed)"))
    assertFalse(completeBody.contains("it.deferred.complete(Unit)"))
    assertTrue(failBody.contains("if (refreshScanPending) return"))
    assertTrue(failBody.contains("refreshVerificationPending = false"))
    assertTrue(failBody.contains("it.deferred.completeExceptionally(error)"))
    assertTrue(clearedBody.contains("videoPublicationWaiters.clear()"))
    assertTrue(clearedBody.contains("pending.forEach { it.deferred.cancel() }"))
    assertTrue(
      viewModel.contains(
        "forceFileSystemCheck || refreshVerificationPending || videoPublicationWaiters.isNotEmpty()",
      ),
    )
    assertTrue(loadBody.contains("forceFileSystemCheck = effectiveForceFileSystemCheck"))
    assertTrue(loadBody.contains("refreshVerificationPending = false"))
    assertTrue(loadBody.contains("failVideoPublicationWaiters(generation, e)"))
    assertFalse(viewModel.contains("videoPublicationWaiter.set("))
    assertFalse(viewModel.contains("startRefresh(awaitCompletion"))
  }

  @Test
  fun videoLoadGenerationsAreAllocatedAtomically() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/videolist/VideoListViewModel.kt")

    assertTrue(viewModel.contains("private val loadGeneration = AtomicLong(0L)"))
    assertTrue(viewModel.contains("val generation = loadGeneration.incrementAndGet()"))
    assertTrue(viewModel.contains("if (generation != loadGeneration.get()) return@launch"))
    assertTrue(viewModel.contains("if (generation == loadGeneration.get()) {"))
    assertTrue(
      viewModel.contains(
        "if (generation == loadGeneration.get() && !refreshScanPending) {\n" +
          "              _isLoading.value = false\n" +
          "            }",
      ),
    )
    assertFalse(viewModel.contains("++loadGeneration"))
    assertFalse(viewModel.contains("loadGeneration++"))
  }

  @Test
  fun videoSnapshotsPublishAtomicallyWithMatchingGenerations() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/videolist/VideoListViewModel.kt")
    val loadBody =
      viewModel
        .substringAfter("private fun loadVideos(")
        .substringBefore("fun setVideosWereDeletedOrMoved(")
    val publishBody =
      loadBody
        .substringAfter("val publishedVideos =")
        .substringBefore("loadPlaybackInfo(publishedVideos, generation)")
    val playbackBody =
      viewModel
        .substringAfter("private suspend fun loadPlaybackInfo(")
        .substringBefore("private suspend fun updatePlaybackInfo(")

    assertTrue(viewModel.contains("private val publishLock = Any()"))
    assertTrue(viewModel.contains("private fun snapshotVideosForPlaybackInfo(): Pair<Long, List<Video>>"))
    assertTrue(loadBody.contains("loadPlaybackInfo(publishedVideos, generation)"))
    assertTrue(
      publishBody.indexOf("if (generation != loadGeneration.get()) return@launch") in
        0 until publishBody.indexOf("_videos.value = retainedVideos"),
    )
    assertTrue(publishBody.contains("_videos.value = retainedVideos"))
    assertTrue(
      Regex("""refreshVerificationPending = false\s+_videos\.value\s+}""").containsMatchIn(publishBody),
    )
    assertFalse(loadBody.contains("loadPlaybackInfo(videoList, generation)"))
    assertTrue(playbackBody.contains("expectedGeneration: Long"))
    assertTrue(
      playbackBody.indexOf("if (expectedGeneration != loadGeneration.get()) return") in
        0 until playbackBody.indexOf("_videosWithPlaybackInfo.value = videosWithInfo"),
    )
    assertTrue(playbackBody.contains("if (_videos.value !== videos) return"))
    assertTrue(viewModel.contains("loadPlaybackInfo(videos, generation)"))
    assertFalse(viewModel.contains("loadPlaybackInfo(_videos.value)"))
    assertFalse(viewModel.contains("loadPlaybackInfo(videos)"))
    assertTrue(viewModel.contains("if (generation != loadGeneration.get() || _videos.value !== videos) return"))
  }

  @Test
  fun videoRefreshListingFailuresDoNotPublishEmptySnapshots() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/videolist/VideoListViewModel.kt")
    val repository = read("app/src/main/java/app/infinity/mpvz/repository/MediaFileRepository.kt")
    val loadBody =
      viewModel
        .substringAfter("private fun loadVideosLocked(")
        .substringBefore("override fun onCleared()")
    val catchBody =
      loadBody
        .substringAfter("} catch (e: Exception) {")
        .substringBefore("} finally {")

    assertTrue(repository.contains("suspend fun getVideosInFolderResult("))
    assertTrue(repository.contains("suspend fun getVideosInFolderScanResult("))
    assertTrue(repository.contains("Result.failure(e)"))
    assertTrue(repository.contains("throw e"))
    assertTrue(repository.contains("getOrDefault(emptyList())"))
    assertTrue(loadBody.contains("MediaFileRepository.getVideosInFolderScanResult("))
    assertEquals(1, Regex("""\.getOrThrow\(\)""").findAll(loadBody).count())
    assertTrue(loadBody.contains("val initialScan = initialResult.getOrNull()"))
    assertTrue(loadBody.contains("var scanFresh = initialScan?.verifiedFresh ?: false"))
    assertTrue(
      loadBody.contains(
        "if (initialScan == null || retryUnverifiedEmpty || (videoList.isEmpty() && rescanIfEmpty))",
      ),
    )
    assertFalse(loadBody.contains("} else if (initialScan == null) {"))
    assertFalse(loadBody.contains("initialResult.getOrThrow()"))
    assertFalse(loadBody.contains("refreshScanConfirmed = refreshScanConfirmed && scanFresh"))
    assertTrue(loadBody.contains("completeVideoPublicationWaiters(generation, scanFresh)"))
    assertTrue(catchBody.contains("failVideoPublicationWaiters(generation, e)"))
    assertFalse(catchBody.contains("_videos.value = emptyList()"))
    assertFalse(catchBody.contains("_videosWithPlaybackInfo.value = emptyList()"))
  }

  @Test
  fun videoRefreshCarriesProviderAndVerificationStatusWithoutSuppressingProviderRows() {
    val repository = read("app/src/main/java/app/infinity/mpvz/repository/MediaFileRepository.kt")
    val scanUtils = read("app/src/main/java/app/infinity/mpvz/utils/storage/VideoScanUtils.kt")
    val loadBody =
      read("app/src/main/java/app/infinity/mpvz/ui/browser/videolist/VideoListViewModel.kt")
        .substringAfter("private fun loadVideosLocked(")
        .substringBefore("override fun onCleared()")
    val resultBody =
      repository
        .substringAfter("suspend fun getVideosInFolderResult(")
        .substringBefore("suspend fun getVideosInFolderScanResult(")
    val scanResultBody =
      repository
        .substringAfter("suspend fun getVideosInFolderScanResult(")
        .substringBefore("suspend fun getVideosForBuckets(")
    val legacyBody =
      repository
        .substringAfter("suspend fun getVideosInFolder(")
        .substringBefore("suspend fun getVideosInFolderResult(")

    assertTrue(legacyBody.contains("getVideosInFolderResult("))
    assertTrue(legacyBody.contains("getOrDefault(emptyList())"))
    assertTrue(resultBody.contains("Result.success(it.videos)"))
    assertTrue(resultBody.contains("onFailure = { Result.failure(it) }"))
    assertFalse(resultBody.contains("Result.success(emptyList())"))
    assertTrue(scanResultBody.contains("VideoScanUtils.getVideosInFolderScan("))
    assertTrue(scanResultBody.contains("Result<VideoFolderScanResult>"))
    assertTrue(scanResultBody.contains("Result.failure(e)"))
    assertTrue(scanUtils.contains("data class VideoFolderScanResult("))
    assertTrue(scanUtils.contains("val providerReadSucceeded: Boolean"))
    assertTrue(scanUtils.contains("val filesystemVerificationAttempted: Boolean"))
    assertTrue(scanUtils.contains("val filesystemVerificationSucceeded: Boolean"))
    assertTrue(scanUtils.contains("val filesystemListedFileKeys: Set<String>?"))
    assertTrue(scanUtils.contains("fun isFilesystemConfirmedEmpty(audioOnly: Boolean): Boolean"))
    assertTrue(scanUtils.contains("filesystemVerificationSucceeded &&"))
    assertTrue(scanUtils.contains("videos.none { video -> !audioOnly || video.isAudio }"))
    assertTrue(
      scanUtils.contains(
        "fun retainVideosPresentInListing(visibleVideos: List<Video>): List<Video>",
      ),
    )
    assertTrue(scanUtils.contains("isMediaPathInListing(video.path, listedFileKeys)"))
    assertTrue(scanUtils.contains("suspend fun getVideosInFolderScan("))
    assertTrue(scanUtils.contains("if (!result.isUsable)"))
    assertTrue(scanUtils.contains("throw IOException(\"Unable to read videos in folder:"))
    assertTrue(scanUtils.contains("val videoProviderReadSucceeded ="))
    assertTrue(scanUtils.contains("val audioProviderReadSucceeded ="))
    assertTrue(
      scanUtils.contains("val providerReadSucceeded = videoProviderReadSucceeded && audioProviderReadSucceeded"),
    )
    assertTrue(scanUtils.contains("MediaStore video scan returned null cursor"))
    assertTrue(scanUtils.contains("MediaStore audio scan returned null cursor"))
    assertTrue(scanUtils.contains("val shouldVerifyFileSystem ="))
    assertTrue(scanUtils.contains("if (!folder.exists())"))
    assertTrue(
      scanUtils.contains(
        "      if (folder.isFile) {\n" +
          "        Log.w(TAG, \"Folder path is not a directory: \${folder.absolutePath}\")",
      ),
    )
    assertTrue(scanUtils.contains("} else if (folder.isFile) {"))
    assertFalse(scanUtils.contains("!folder.isDirectory"))
    assertTrue(scanUtils.contains("Folder path is not a directory"))
    assertTrue(scanUtils.contains("isConfirmedMissingStorageDirectory(folder, storageVolumeRoots)"))
    assertTrue(scanUtils.contains("StorageVolumeUtils.getStorageVolumeRoots(context)"))
    assertTrue(scanUtils.contains("Folder no longer exists"))
    assertTrue(
      scanUtils.contains(
        "val unlistedProviderKeys = mediaKeysNotPresentInListing(videosMap.keys, listedFileKeys)",
      ),
    )
    assertTrue(scanUtils.contains("for (key in unlistedProviderKeys) {\n        videosMap.remove(key)\n      }"))
    assertTrue(
      scanUtils.indexOf("videosMap.remove(key)") in
        0 until scanUtils.indexOf("if (filesToProcess.isEmpty()) {"),
    )
    assertTrue(scanUtils.contains("if (!folder.canRead())"))
    assertTrue(scanUtils.contains("listDirectoryEntries(folder, strict = true)"))
    assertTrue(scanUtils.contains("Folder is not readable"))

    assertFalse(scanUtils.contains("getVideosInFolderStrict"))
    assertFalse(scanUtils.contains("strictEnumeration"))
    assertTrue(scanUtils.contains("var vcdInspectionFailed = false"))
    assertTrue(
      scanUtils.contains(
        "if (isDatFile) {\n" +
          "          if (!FileTypeUtils.isVcdDatFile(file) { vcdInspectionFailed = true }) continue",
      ),
    )
    assertTrue(
      scanUtils.contains(
        "if (vcdInspectionFailed) {\n        complete = false\n      }",
      ),
    )
    assertTrue(scanUtils.contains("private data class FilesystemScanOutcome("))
    assertTrue(scanUtils.contains("val listingEvidence = collectDirectoryListingEvidence(files)"))
    assertTrue(scanUtils.contains("val listedFileKeys = listingEvidence.listedFileKeys"))
    assertTrue(scanUtils.contains("var complete = !listingEvidence.hasUnresolvedEntries"))
    assertTrue(scanUtils.contains("for (file in listingEvidence.regularFiles) {"))
    assertTrue(
      scanUtils.contains(
        "if (filesToProcess.isEmpty()) {\n" +
          "        return FilesystemScanOutcome(\n" +
          "          enumerationSucceeded = true,\n" +
          "          listedFileKeys = listedFileKeys,\n" +
          "          verificationComplete = complete,\n" +
          "        )\n" +
          "      }",
      ),
    )
    assertFalse(scanUtils.contains("if (filesToProcess.isEmpty()) return true"))
    assertTrue(
      scanUtils.contains(
        "if (isAudio && !options.includesAudioDuration(duration)) {\n" +
          "            if (duration <= 0L && options.minimumAudioDurationSeconds > 0) {\n" +
          "              complete = false\n" +
          "            }\n" +
          "            continue",
      ),
    )
    assertTrue(
      scanUtils.contains(
        "filesystemVerificationAttempted = true\n" +
          "        val outcome =\n" +
          "          scanVideosFromFileSystem(",
      ),
    )
    assertTrue(
      scanUtils.contains(
        "filesystemListedFileKeys =\n" +
          "          if (outcome.enumerationSucceeded) outcome.listedFileKeys else null",
      ),
    )
    assertTrue(loadBody.contains("scanFresh = retryScan.verifiedFresh"))
    assertTrue(loadBody.contains("Published video snapshot without verified filesystem freshness"))
  }

  @Test
  fun staleFolderScanCannotRestoreCacheClearedByResume() {
    val scanner = read("app/src/main/java/app/infinity/mpvz/utils/storage/FolderViewScanner.kt")
    val scanBody =
      scanner
        .substringAfter("suspend fun getAllVideoFoldersScan(")
        .substringBefore("suspend fun getIndexedNoMediaFolders(")
    val clearBody =
      scanner
        .substringAfter("fun clearCache()")
        .substringBefore("data class FolderData(")

    assertTrue(scanner.contains("private val folderCacheLock = Any()"))
    assertTrue(scanner.contains("private var folderCacheGeneration = 0L"))
    assertTrue(scanner.contains("private var folderScanSequence = 0L"))
    assertTrue(scanner.contains("private var folderCacheWriteSequence = 0L"))
    assertTrue(clearBody.contains("folderCache = null"))
    assertTrue(clearBody.contains("folderCacheGeneration++"))
    assertTrue(
      Regex(
        """fun clearCache\(\) \{\s*""" +
          """synchronized\(folderCacheLock\) \{\s*""" +
          """folderCache = null\s*""" +
          """folderCacheGeneration\+\+\s*}\s*}""",
      ).containsMatchIn(scanner),
    )
    assertTrue(scanBody.contains("val (cacheGeneration, scanSequence) ="))
    assertTrue(
      Regex(
        """val \(cacheGeneration, scanSequence\) =\s*""" +
          """synchronized\(folderCacheLock\) \{\s*""" +
          """.*?folderCacheGeneration to \+\+folderScanSequence\s*}""",
        RegexOption.DOT_MATCHES_ALL,
      ).containsMatchIn(scanBody),
    )
    assertTrue(
      Regex(
        """if \(providerReadSucceeded\) \{\s*""" +
          """currentCoroutineContext\(\)\.ensureActive\(\)\s*""" +
          """synchronized\(folderCacheLock\) \{\s*""" +
          """if \(\s*""" +
          """folderCacheGeneration == cacheGeneration &&\s*""" +
          """scanSequence > folderCacheWriteSequence\s*""" +
          """\) \{\s*""" +
          """folderCache = FolderCache\(result, now, options\.cacheKey\)\s*""" +
          """folderCacheWriteSequence = scanSequence\s*}\s*}\s*}""",
      ).containsMatchIn(scanBody),
    )
  }

  @Test
  fun folderRefreshDoesNotCertifyFailedMediaStoreReads() {
    val scanner = read("app/src/main/java/app/infinity/mpvz/utils/storage/FolderViewScanner.kt")
    val repository = read("app/src/main/java/app/infinity/mpvz/repository/MediaFileRepository.kt")
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/folderlist/FolderListViewModel.kt")
    val scanBody =
      scanner
        .substringAfter("suspend fun getAllVideoFoldersScan(")
        .substringBefore("suspend fun getIndexedNoMediaFolders(")
    val loadBody =
      viewModel
        .substringAfter("private fun loadVideoFoldersLocked(")
        .substringBefore("override fun onCleared()")
    val startBody =
      viewModel
        .substringAfter("private fun startFolderRefresh(")
        .substringBefore("private fun loadVideoFoldersForRefresh(")
    val completeBody =
      viewModel
        .substringAfter("private fun completeFolderPublicationWaiters(")
        .substringBefore("private fun failFolderPublicationWaiters(")
    val audioScanBody =
      repository
        .substringAfter("suspend fun getAllAudioFoldersScan(")
        .substringBefore("suspend fun searchAudio(")

    assertTrue(scanner.contains("data class FolderScanResult("))
    assertTrue(scanner.contains("val providerReadSucceeded: Boolean"))
    assertTrue(scanner.contains("val verifiedFresh: Boolean"))
    assertTrue(scanner.contains("private fun scanMediaStoreImmediateChildren("))
    assertTrue(scanner.contains("private fun scanAudioMediaStoreImmediateChildren("))
    assertTrue(scanner.contains("): Boolean {"))
    assertTrue(scanner.contains("MediaStore video folder scan returned null cursor"))
    assertTrue(scanner.contains("MediaStore audio folder scan returned null cursor"))
    assertTrue(scanBody.contains("val videoProviderReadSucceeded ="))
    assertTrue(scanBody.contains("val audioProviderReadSucceeded ="))
    assertTrue(
      scanBody.contains("val providerReadSucceeded = videoProviderReadSucceeded && audioProviderReadSucceeded"),
    )
    assertTrue(scanBody.contains("if (providerReadSucceeded) {"))
    assertTrue(scanBody.contains("folderCache = FolderCache(result, now, options.cacheKey)"))
    assertTrue(scanBody.contains("FolderScanResult(result, providerReadSucceeded)"))
    assertTrue(repository.contains("suspend fun getAllVideoFoldersFastResult("))
    assertTrue(repository.contains("Result<FolderViewScanner.FolderScanResult>"))
    assertTrue(repository.contains("getAllVideoFoldersScan("))
    assertTrue(repository.contains("suspend fun getAllAudioFoldersScan("))
    assertTrue(audioScanBody.contains("MediaStore audio folder scan returned null cursor"))
    assertTrue(audioScanBody.contains("providerReadSucceeded = false"))
    assertTrue(audioScanBody.contains("FolderViewScanner.FolderScanResult(folders, providerReadSucceeded)"))
    assertTrue(
      repository.contains("onVerificationIncomplete = onVerificationIncomplete"),
    )
    assertTrue(loadBody.contains("MediaFileRepository.getAllVideoFoldersFastResult("))
    assertTrue(loadBody.contains("val mediaStoreScan ="))
    assertTrue(loadBody.contains("val mediaStoreFolders = mediaStoreScan.folders"))
    assertTrue(
      viewModel.contains(
        "private val refreshHiddenVerificationFailures = HiddenVerificationFailureTracker()",
      ),
    )
    assertTrue(startBody.contains("refreshHiddenVerificationFailures.clear()"))
    assertTrue(
      Regex(
        """val trackRefreshHiddenVerification =\s*""" +
          """!refreshScanPending &&\s*""" +
          """\(forceHiddenVerification \|\| forceHiddenDiscovery \|\| refreshHiddenVerificationPending\)""",
      ).containsMatchIn(loadBody),
    )
    assertTrue(
      Regex(
        """onVerificationIncomplete = \{ pathKey, rootKey, phase ->\s*""" +
          """synchronized\(publicationLock\) \{\s*""" +
          """if \(\s*""" +
          """trackRefreshHiddenVerification &&\s*""" +
          """refreshGeneration == loadRefreshGeneration\s*""" +
          """\) \{\s*""" +
          """refreshHiddenVerificationFailures\.markIncomplete\(\s*""" +
          """pathKey,\s*rootKey,\s*phase,\s*""" +
          """\)\s*}\s*}\s*}""",
      ).containsMatchIn(loadBody),
    )
    assertTrue(
      loadBody.contains(
        "val snapshotVerified =",
      ),
    )
    assertTrue(
      Regex(
        """mediaStoreScan\.verifiedFresh &&\s*""" +
          """refreshHiddenVerificationFailures\.isEmpty\(\) &&\s*""" +
          """!hiddenScanIncomplete""",
      ).containsMatchIn(loadBody),
    )
    assertTrue(
      loadBody.contains(
        "notifyFolderSnapshotPublished(generation, onPublished, snapshotVerified)",
      ),
    )
    assertTrue(loadBody.contains("MediaFileRepository.getAllAudioFoldersScan("))
    assertTrue(loadBody.contains("val audioScan ="))
    assertTrue(
      loadBody.contains(
        "notifyFolderSnapshotPublished(generation, onPublished, audioScan.verifiedFresh)",
      ),
    )
    assertTrue(completeBody.contains("snapshotVerified: Boolean"))
    assertTrue(completeBody.contains("scanConfirmed = refreshScanConfirmed && snapshotVerified"))
  }

  @Test
  fun hiddenFolderScansOwnTheIndexExclusively() {
    val scanner = read("app/src/main/java/app/infinity/mpvz/utils/storage/FolderViewScanner.kt")
    val scanBody =
      scanner
        .substringAfter("fun scanNoMediaFoldersIncrementally(")
        .substringBefore("private fun inspectIndexedDirectory(")

    assertTrue(scanner.contains("import kotlinx.coroutines.sync.Mutex"))
    assertTrue(scanner.contains("import kotlinx.coroutines.sync.withLock"))
    assertTrue(scanner.contains("private val indexScanMutex = Mutex()"))
    val lockIndex = scanBody.indexOf("indexScanMutex.withLock {")
    val scanKeyIndex = scanBody.indexOf("val scanKey = options.cacheKey")
    val ensureActiveIndex = scanBody.indexOf("currentCoroutineContext().ensureActive()")
    val finallyFlushIndex =
      scanBody.indexOf("} finally {\n            flushIndexUpdates(dao, indexUpdates, verificationToken)")

    assertTrue(lockIndex >= 0)
    assertTrue(lockIndex in 0 until scanKeyIndex)
    assertTrue(ensureActiveIndex in lockIndex until finallyFlushIndex)
    assertTrue(finallyFlushIndex >= 0)
    assertEquals(3, Regex("""currentCoroutineContext\(\)\.ensureActive\(\)""").findAll(scanner).count())
    assertTrue(scanner.contains("withContext(NonCancellable) { dao.upsert(updates) }"))
  }

  @Test
  fun forcedHiddenVerificationIsBoundedAndReportsIncompletePasses() {
    val scanner = read("app/src/main/java/app/infinity/mpvz/utils/storage/FolderViewScanner.kt")
    val scanBody =
      scanner
        .substringAfter("fun scanNoMediaFoldersIncrementally(")
        .substringBefore("private fun inspectIndexedDirectory(")

    assertTrue(scanBody.contains("val directoryLimit = MAX_INDEXED_DIRECTORIES_PER_ROOT"))
    assertFalse(scanner.contains("Int.MAX_VALUE"))
    assertTrue(scanBody.contains("while (queue.isNotEmpty() && processed < directoryLimit)"))
    assertTrue(
      Regex(
        """if \(queue\.isNotEmpty\(\)\) \{\s*""" +
          """if \(requireCompleteScan\) \{\s*""" +
          """onVerificationPaused\(\)\s*}\s*""" +
          """Log\.d\(TAG, "Paused hidden-folder indexing""",
      ).containsMatchIn(scanBody),
    )
    assertTrue(scanner.contains("private data class VerificationProgress("))
    assertTrue(scanner.contains("val attemptedPaths: MutableSet<String> = hashSetOf()"))
    assertTrue(scanBody.contains("if (verificationToken > 0L && requireCompleteScan) {"))
    assertTrue(scanBody.contains("?.takeIf { it.token == verificationToken && it.scanKey == scanKey }"))
    assertTrue(scanBody.contains("verificationProgressState = it"))
    assertTrue(scanBody.contains("verificationProgress?.attemptedPaths?.contains(entryKey) == true"))
    assertTrue(scanBody.contains("markVerificationAttempt(pathKey)"))
    val successfulDirectoryBody =
      scanBody
        .substringAfter("val snapshot =")
        .substringBefore("if (indexUpdates.size >= INDEX_WRITE_BATCH_SIZE) {")
    val emitIndex = successfulDirectoryBody.indexOf("emit(folderUpdates.toList())")
    val enqueueChildrenIndex =
      successfulDirectoryBody.indexOf("enqueueNewDirectory(child, isNoMediaRoot = false)")
    val attemptParentIndex = successfulDirectoryBody.indexOf("markVerificationAttempt(pathKey)")
    assertTrue(emitIndex >= 0)
    assertTrue(enqueueChildrenIndex > emitIndex)
    assertTrue(attemptParentIndex > enqueueChildrenIndex)
    assertTrue(scanBody.contains("hasVerificationProgress = verificationProgress != null"))
    assertFalse(scanBody.contains("lastScanned < scanEpoch"))
    assertTrue(scanBody.contains("deferIndexedDirectory(pathKey, cached, indexUpdates)"))
    assertTrue(scanBody.contains("flushIndexUpdates(dao, indexUpdates, verificationToken)"))
    val flushBody =
      scanner
        .substringAfter("private suspend fun flushIndexUpdates(")
        .substringBefore("private fun removeCachedRoot(")
    val invalidationBody =
      scanner
        .substringAfter("private fun invalidateVerificationProgress(")
        .substringBefore("private suspend fun flushIndexUpdates(")
    assertTrue(flushBody.contains("invalidateVerificationProgress(verificationToken)"))
    assertTrue(invalidationBody.contains("verificationProgressState = null"))
    assertTrue(scanner.contains("val scannedAt = System.currentTimeMillis()"))
  }

  @Test
  fun postScanHiddenVerificationClearsOnlyRecoveredFailures() {
    val scanner = read("app/src/main/java/app/infinity/mpvz/utils/storage/FolderViewScanner.kt")
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/folderlist/FolderListViewModel.kt")
    val repository = read("app/src/main/java/app/infinity/mpvz/repository/MediaFileRepository.kt")
    val scanBody =
      scanner
        .substringAfter("fun scanNoMediaFoldersIncrementally(")
        .substringBefore("private fun inspectIndexedDirectory(")
    val discoveryBody =
      scanner
        .substringAfter("private suspend fun discoverNoMediaRootsIncrementally(")
        .substringBefore("private fun pendingDirectoryEntry(")
    val startBody =
      viewModel
        .substringAfter("private fun startFolderRefresh(")
        .substringBefore("private fun loadVideoFoldersForRefresh(")
    val helperBody =
      viewModel
        .substringAfter("private fun loadVideoFoldersForRefresh(")
        .substringBefore("private suspend fun triggerMediaScanAndAwait(")
    val loadBody =
      viewModel
        .substringAfter("private fun loadVideoFoldersLocked(")
        .substringBefore("override fun onCleared()")

    assertTrue(
      Regex(
        """val trackRefreshHiddenVerification =\s*""" +
          """!refreshScanPending &&\s*""" +
          """\(forceHiddenVerification \|\| forceHiddenDiscovery \|\| refreshHiddenVerificationPending\)""",
      ).containsMatchIn(loadBody),
    )
    assertTrue(
      Regex(
        """onVerificationIncomplete = \{ pathKey, rootKey, phase ->\s*""" +
          """synchronized\(publicationLock\) \{\s*""" +
          """if \(\s*""" +
          """trackRefreshHiddenVerification &&\s*""" +
          """refreshGeneration == loadRefreshGeneration\s*""" +
          """\) \{\s*""" +
          """refreshHiddenVerificationFailures\.markIncomplete\(\s*""" +
          """pathKey,\s*rootKey,\s*phase,\s*""" +
          """\)\s*}\s*}\s*}""",
      ).containsMatchIn(loadBody),
    )
    assertTrue(
      Regex(
        """onVerificationComplete = \{ pathKey, phase ->\s*""" +
          """synchronized\(publicationLock\) \{\s*""" +
          """if \(\s*""" +
          """trackRefreshHiddenVerification &&\s*""" +
          """refreshGeneration == loadRefreshGeneration\s*""" +
          """\) \{\s*""" +
          """refreshHiddenVerificationFailures\.markComplete\(pathKey, phase\)\s*}\s*}\s*}""",
      ).containsMatchIn(loadBody),
    )
    assertTrue(
      Regex(
        """onVerificationCleared = \{ pathKey, phase ->\s*""" +
          """synchronized\(publicationLock\) \{\s*""" +
          """if \(\s*""" +
          """trackRefreshHiddenVerification &&\s*""" +
          """refreshGeneration == loadRefreshGeneration\s*""" +
          """\) \{\s*""" +
          """refreshHiddenVerificationFailures\.clearSubtree\(pathKey, phase\)\s*}\s*}\s*}""",
      ).containsMatchIn(loadBody),
    )
    assertTrue(
      Regex(
        """onRootEvicted = \{ rootKey, phase ->\s*""" +
          """synchronized\(publicationLock\) \{\s*""" +
          """if \(\s*""" +
          """trackRefreshHiddenVerification &&\s*""" +
          """refreshGeneration == loadRefreshGeneration\s*""" +
          """\) \{\s*""" +
          """refreshHiddenVerificationFailures\.evictRoot\(rootKey, phase\)\s*}\s*}\s*}""",
      ).containsMatchIn(loadBody),
    )
    assertTrue(
      Regex(
        """isVerificationIncomplete = \{ pathKey, phase ->\s*""" +
          """synchronized\(publicationLock\) \{\s*""" +
          """trackRefreshHiddenVerification &&\s*""" +
          """refreshGeneration == loadRefreshGeneration &&\s*""" +
          """refreshHiddenVerificationFailures\.isIncomplete\(pathKey, phase\)\s*}\s*}""",
      ).containsMatchIn(loadBody),
    )
    assertTrue(
      viewModel.contains(
        "private val refreshHiddenVerificationFailures = HiddenVerificationFailureTracker()",
      ),
    )
    assertTrue(startBody.contains("refreshHiddenVerificationFailures.clear()"))
    assertFalse(helperBody.contains("refreshHiddenVerificationFailures.clear()"))
    assertFalse(viewModel.contains("refreshHiddenVerificationIncompletePaths"))
    assertTrue(
      Regex(
        """mediaStoreScan\.verifiedFresh &&\s*""" +
          """refreshHiddenVerificationFailures\.isEmpty\(\) &&\s*""" +
          """!hiddenScanIncomplete""",
      ).containsMatchIn(loadBody),
    )
    assertFalse(viewModel.contains("refreshHiddenVerificationIncomplete ="))

    assertTrue(
      repository.contains(
        "onVerificationIncomplete: (String, String, HiddenVerificationPhase) -> Unit =",
      ),
    )
    assertTrue(
      repository.contains("onVerificationComplete: (String, HiddenVerificationPhase) -> Unit"),
    )
    assertTrue(
      repository.contains("onVerificationCleared: (String, HiddenVerificationPhase) -> Unit"),
    )
    assertTrue(repository.contains("onRootEvicted: (String, HiddenVerificationPhase) -> Unit"))
    assertTrue(
      repository.contains("isVerificationIncomplete: (String, HiddenVerificationPhase) -> Boolean"),
    )
    assertTrue(repository.contains("onVerificationIncomplete = onVerificationIncomplete"))
    assertTrue(repository.contains("onVerificationComplete = onVerificationComplete"))
    assertTrue(repository.contains("onVerificationCleared = onVerificationCleared"))
    assertTrue(repository.contains("onRootEvicted = onRootEvicted"))
    assertTrue(repository.contains("isVerificationIncomplete = isVerificationIncomplete"))
    assertTrue(
      scanner.contains(
        "onVerificationIncomplete: (String, String, HiddenVerificationPhase) -> Unit =",
      ),
    )
    assertTrue(
      scanner.contains("onVerificationComplete: (String, HiddenVerificationPhase) -> Unit"),
    )
    assertTrue(
      scanner.contains("onVerificationCleared: (String, HiddenVerificationPhase) -> Unit"),
    )
    assertTrue(scanner.contains("onRootEvicted: (String, HiddenVerificationPhase) -> Unit"))
    assertTrue(
      scanner.contains("isVerificationIncomplete: (String, HiddenVerificationPhase) -> Boolean"),
    )

    assertTrue(scanner.contains("val attemptedPaths: MutableSet<String> = hashSetOf()"))
    assertFalse(scanner.contains("incompletePaths"))
    assertTrue(
      Regex(
        """shouldVisitIndexedHiddenDirectory\(\s*""" +
          """hasVerificationProgress = verificationProgress != null,\s*""" +
          """attempted = verificationProgress\?\.attemptedPaths\?\.contains\(entryKey\) == true,\s*""" +
          """forceVerification = forceVerification,\s*""" +
          """verificationIncomplete =\s*""" +
          """verificationProgress != null &&\s*""" +
          """isVerificationIncomplete\(entryKey, HiddenVerificationPhase\.CONTENT\),\s*""" +
          """stale = entry\.lastScanned <= staleBefore,\s*""" +
          """\)""",
      ).containsMatchIn(scanBody),
    )
    assertTrue(scanBody.contains("revisitIncomplete = forceVerification"))
    assertTrue(scanBody.contains("isVerificationIncomplete = isVerificationIncomplete"))
    assertTrue(
      Regex(
        """entry\.lastScanned <= staleBefore \|\|\s*""" +
          """\(revisitIncomplete &&\s*""" +
          """isVerificationIncomplete\(scanEntryKey\(entry\.path\), HiddenVerificationPhase\.DISCOVERY\)\)""",
      ).containsMatchIn(discoveryBody),
    )

    val successfulDirectoryBody =
      scanBody
        .substringAfter("val snapshot =")
        .substringBefore("if (indexUpdates.size >= INDEX_WRITE_BATCH_SIZE) {")
    assertTrue(
      successfulDirectoryBody.contains(
        "onVerificationComplete(pathKey, HiddenVerificationPhase.CONTENT)",
      ),
    )
    assertTrue(
      successfulDirectoryBody.indexOf(
        "onVerificationComplete(pathKey, HiddenVerificationPhase.CONTENT)",
      ) > successfulDirectoryBody.indexOf("enqueueNewDirectory(child, isNoMediaRoot = false)"),
    )
    assertTrue(
      scanBody.contains(
        "onVerificationCleared(pathKey, HiddenVerificationPhase.CONTENT)\n                continue",
      ),
    )
    assertTrue(
      scanBody.contains("onVerificationCleared(missingChildKey, HiddenVerificationPhase.CONTENT)"),
    )
    assertTrue(
      Regex(
        """onVerificationComplete\(pathKey, HiddenVerificationPhase\.DISCOVERY\)\s*""" +
          """if \(isHiddenRoot\) \{""",
      ).containsMatchIn(discoveryBody),
    )
    assertTrue(
      Regex(
        """deleteIndexedSubtree\(dao, discoveryScanKey, path, cached, indexUpdates\)\s*""" +
          """onVerificationCleared\(pathKey, HiddenVerificationPhase\.DISCOVERY\)""",
      ).containsMatchIn(discoveryBody),
    )
  }

  @Test
  fun refreshHiddenDiscoveryResumesCheckpointUntilComplete() {
    val scanner = read("app/src/main/java/app/infinity/mpvz/utils/storage/FolderViewScanner.kt")
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/folderlist/FolderListViewModel.kt")
    val repository = read("app/src/main/java/app/infinity/mpvz/repository/MediaFileRepository.kt")
    val discoverBody =
      scanner
        .substringAfter("private suspend fun discoverNoMediaRootsIncrementally(")
        .substringBefore("private fun pendingDirectoryEntry(")
    val loadBody =
      viewModel
        .substringAfter("private fun loadVideoFoldersLocked(")
        .substringBefore("override fun onCleared()")

    val unfinishedDiscoveryBody =
      scanner
        .substringAfter("private fun hasUnfinishedDiscovery(")
        .substringBefore("private fun isUnreadableOrUnderUnreadableAncestor(")
    assertTrue(scanner.contains("private fun hasUnfinishedDiscovery("))
    assertTrue(
      unfinishedDiscoveryBody.contains(
        "entries.any { entry -> entry.fingerprint.isEmpty() && entry.lastScanned == 0L }",
      ),
    )
    assertTrue(
      Regex(
        """if \(queue\.isNotEmpty\(\)\) \{\s*""" +
          """onDiscoveryIncomplete\(\)\s*""" +
          """Log\.d\(TAG, "Paused hidden-folder discovery""",
      ).containsMatchIn(discoverBody),
    )
    assertTrue(loadBody.contains("var hiddenScanIncomplete = false"))
    assertTrue(loadBody.contains("var scanPass = 0"))
    assertTrue(loadBody.contains("var continueHiddenScan = true"))
    assertTrue(loadBody.contains("while (continueHiddenScan && isActive)"))
    assertTrue(
      loadBody.contains(
        "effectiveForceHiddenDiscovery && scanPass == 0",
      ),
    )
    assertTrue(
      loadBody.contains(
        "effectiveForceHiddenVerification && scanPass == 0",
      ),
    )
    assertTrue(loadBody.contains("onDiscoveryIncomplete = {"))
    assertTrue(loadBody.contains("onVerificationPaused = {"))
    assertTrue(
      loadBody.contains(
        "requireVerifiedScan =",
      ),
    )
    assertTrue(
      loadBody.contains(
        "effectiveForceHiddenDiscovery || effectiveForceHiddenVerification",
      ),
    )
    assertTrue(loadBody.contains("verificationToken = hiddenVerificationToken"))
    assertTrue(loadBody.contains("passDiscoveryIncomplete = true"))
    assertTrue(loadBody.contains("passVerificationPaused = true"))
    assertTrue(loadBody.contains("hiddenScanIncomplete = passDiscoveryIncomplete || passVerificationPaused"))
    assertTrue(
      Regex(
        """continueHiddenScan =\s*""" +
          """hiddenScanIncomplete &&\s*""" +
          """\(effectiveForceFileSystemCheck \|\| effectiveForceHiddenVerification\) &&\s*""" +
          """isActive""",
      ).containsMatchIn(loadBody),
    )
    assertTrue(loadBody.contains("scanPass++"))
    assertTrue(
      Regex(
        """mediaStoreScan\.verifiedFresh &&\s*""" +
          """refreshHiddenVerificationFailures\.isEmpty\(\) &&\s*""" +
          """!hiddenScanIncomplete""",
      ).containsMatchIn(loadBody),
    )
    assertTrue(repository.contains("requireVerifiedScan: Boolean = false"))
    assertTrue(repository.contains("requireVerifiedScan = requireVerifiedScan"))
    assertTrue(repository.contains("verificationToken: Long = 0L"))
    assertTrue(repository.contains("verificationToken = verificationToken"))
    assertTrue(repository.contains("onVerificationPaused: () -> Unit = {}"))
    assertTrue(repository.contains("onVerificationPaused = onVerificationPaused"))
    assertTrue(scanner.contains("onVerificationPaused: () -> Unit = {}"))
    assertTrue(repository.contains("onDiscoveryIncomplete: () -> Unit = {}"))
    assertTrue(repository.contains("onDiscoveryIncomplete = onDiscoveryIncomplete"))
  }

  @Test
  fun hiddenFolderRemovedBeforeListingDeletesItsCachedRow() {
    val scanner = read("app/src/main/java/app/infinity/mpvz/utils/storage/FolderViewScanner.kt")
    val scanBody =
      scanner
        .substringAfter("fun scanNoMediaFoldersIncrementally(")
        .substringBefore("private fun inspectIndexedDirectory(")

    assertTrue(scanBody.contains("if (files == null) {"))
    assertTrue(
      Regex(
        """if \(files == null\) \{\s*""" +
          """if \(!directory\.exists\(\)\) \{\s*""" +
          """val unavailableMissingDirectory =\s*""" +
          """!isConfirmedMissingStorageDirectory\(directory, storageVolumeRoots\)\s*""" +
          """if \(hasUnreadableAncestor\(directory, rootPath\) \|\| unavailableMissingDirectory\) \{\s*""" +
          """if \(requireCompleteScan\) \{\s*""" +
          """onVerificationIncomplete\(\s*""" +
          """pathKey,\s*ownerRootKey\(pathKey, rootKey\),\s*""" +
          """HiddenVerificationPhase\.CONTENT,\s*\)\s*}\s*""" +
          """markVerificationAttempt\(pathKey\)\s*""" +
          """deferIndexedDirectory\(pathKey, cached, indexUpdates\)\s*""" +
          """continue\s*}\s*""" +
          """deleteIndexedSubtree\(dao, scanKey, path, cached, indexUpdates\)\s*""" +
          """onVerificationCleared\(pathKey, HiddenVerificationPhase\.CONTENT\)\s*""" +
          """} else \{\s*""" +
          """if \(requireCompleteScan\) \{\s*""" +
          """onVerificationIncomplete\(\s*""" +
          """pathKey,\s*ownerRootKey\(pathKey, rootKey\),\s*""" +
          """HiddenVerificationPhase\.CONTENT,\s*\)\s*}\s*""" +
          """markVerificationAttempt\(pathKey\)\s*""" +
          """deferIndexedDirectory\(pathKey, cached, indexUpdates\)\s*""" +
          """}\s*continue\s*}""",
      ).containsMatchIn(scanBody),
    )
    assertFalse(scanBody.contains("directory.listFiles()?.toList() }.getOrNull() ?: continue"))
  }

  @Test
  fun missingHiddenDirectoriesRequireMountedVolumeEvidence() {
    val scanner = read("app/src/main/java/app/infinity/mpvz/utils/storage/FolderViewScanner.kt")
    val scanBody =
      scanner
        .substringAfter("fun scanNoMediaFoldersIncrementally(")
        .substringBefore("private fun inspectIndexedDirectory(")
    val discoveryBody =
      scanner
        .substringAfter("private suspend fun discoverNoMediaRootsIncrementally(")
        .substringBefore("private fun pendingDirectoryEntry(")

    assertTrue(
      scanBody.contains(
        "val unavailableMissingDirectory =\n" +
          "                    !isConfirmedMissingStorageDirectory(directory, storageVolumeRoots)",
      ),
    )
    assertTrue(
      scanBody.contains(
        "val unavailableMissingDirectory =\n" +
          "                  !directory.exists() &&\n" +
          "                    !isConfirmedMissingStorageDirectory(directory, storageVolumeRoots)",
      ),
    )
    assertTrue(
      scanBody.contains(
        "val unavailableMissingDirectory =\n" +
          "                    !missingFile.exists() &&\n" +
          "                      !isConfirmedMissingStorageDirectory(missingFile, storageVolumeRoots)",
      ),
    )
    assertTrue(
      Regex(
        """if \(!directory\.exists\(\)\) \{\s*""" +
          """val unavailableMissingDirectory =\s*""" +
          """!isConfirmedMissingStorageDirectory\(directory, storageVolumeRoots\)\s*""" +
          """if \(hasUnreadableAncestor\(directory, work\.rootPath\) \|\| unavailableMissingDirectory\) \{\s*""" +
          """if \(failOnIncomplete\) \{\s*""" +
          """reportIncomplete\(pathKey, workRootKey\)\s*}\s*""" +
          """deferIndexedDirectory\(pathKey, cached, indexUpdates\)\s*""" +
          """continue\s*}\s*""" +
          """deleteIndexedSubtree\(dao, discoveryScanKey, path, cached, indexUpdates\)\s*""" +
          """onVerificationCleared\(pathKey, HiddenVerificationPhase\.DISCOVERY\)""",
      ).containsMatchIn(discoveryBody),
    )
    assertTrue(
      discoveryBody.contains(
        "val unavailableMissingDirectory =\n" +
          "            !directory.exists() &&\n" +
          "              !isConfirmedMissingStorageDirectory(directory, storageVolumeRoots)",
      ),
    )
    assertEquals(
      2,
      Regex(
        """val unavailableMissingDirectory =\s*""" +
          """!directory\.exists\(\) &&\s*""" +
          """!isConfirmedMissingStorageDirectory\(directory, storageVolumeRoots\)""",
      ).findAll(scanner).count(),
    )
  }

  @Test
  fun ordinaryHiddenScansRetainTemporarilyUnreadableSubtrees() {
    val scanner = read("app/src/main/java/app/infinity/mpvz/utils/storage/FolderViewScanner.kt")
    val scanBody =
      scanner
        .substringAfter("fun scanNoMediaFoldersIncrementally(")
        .substringBefore("private fun inspectIndexedDirectory(")
    val discoveryBody =
      scanner
        .substringAfter("private suspend fun discoverNoMediaRootsIncrementally(")
        .substringBefore("private fun pendingDirectoryEntry(")
    val unreadableDirectoryBranch =
      scanBody
        .substringAfter("if (!directory.canRead() || !directory.canExecute()) {")
        .substringBefore("continue")

    val deferBody =
      scanner
        .substringAfter("private fun deferIndexedDirectory(")
        .substringBefore("private suspend fun flushIndexUpdates(")
    assertTrue(scanner.contains("private fun isUnreadableOrUnderUnreadableAncestor("))
    assertTrue(scanner.contains("private fun deferIndexedDirectory("))
    assertTrue(
      deferBody.contains(
        "entry.copy(lastScanned = System.currentTimeMillis())",
      ),
    )
    assertTrue(deferBody.contains("pendingUpdates[pathKey] = deferred"))
    assertFalse(unreadableDirectoryBranch.contains("deleteIndexedSubtree"))
    assertTrue(
      unreadableDirectoryBranch.contains(
        "deferIndexedDirectory(pathKey, cached, indexUpdates)",
      ),
    )
    assertTrue(
      scanBody.contains(
        "if (hasUnreadableAncestor(missingFile, rootPath) || unavailableMissingDirectory) {\n" +
          "                      onVerificationIncomplete(\n" +
          "                        missingChildKey,\n" +
          "                        ownerRootKey(missingChildKey, rootKey),\n" +
          "                        HiddenVerificationPhase.CONTENT,\n" +
          "                      )\n" +
          "                      return@forEach\n" +
          "                    }\n" +
          "                  } else if (\n" +
          "                    isUnreadableOrUnderUnreadableAncestor(missingFile, rootPath) ||\n" +
          "                      unavailableMissingDirectory\n" +
          "                  ) {\n" +
          "                    return@forEach\n" +
          "                  }",
      ),
    )
    assertTrue(
      Regex(
        """if \(!directory\.exists\(\) \|\| !directory\.isDirectory\) \{\s*""" +
          """val unavailableMissingDirectory =\s*""" +
          """!directory\.exists\(\) &&\s*""" +
          """!isConfirmedMissingStorageDirectory\(directory, storageVolumeRoots\)\s*""" +
          """if \(hasUnreadableAncestor\(directory, rootPath\) \|\| unavailableMissingDirectory\) \{\s*""" +
          """if \(requireCompleteScan\) \{\s*""" +
          """onVerificationIncomplete\(\s*""" +
          """pathKey,\s*ownerRootKey\(pathKey, rootKey\),\s*""" +
          """HiddenVerificationPhase\.CONTENT,\s*\)\s*}\s*""" +
          """markVerificationAttempt\(pathKey\)\s*""" +
          """deferIndexedDirectory\(pathKey, cached, indexUpdates\)\s*""" +
          """continue\s*}\s*""" +
          """deleteIndexedSubtree\(dao, scanKey, path, cached, indexUpdates\)\s*""" +
          """onVerificationCleared\(pathKey, HiddenVerificationPhase\.CONTENT\)\s*""" +
          """continue\s*}""",
      ).containsMatchIn(scanBody),
    )
    val discoveryUnreadableBranch =
      discoveryBody
        .substringAfter("if (!directory.canRead() || !directory.canExecute()) {")
        .substringBefore("continue")
    assertFalse(discoveryUnreadableBranch.contains("deleteIndexedSubtree"))
    assertTrue(
      discoveryUnreadableBranch.contains("deferIndexedDirectory(pathKey, cached, indexUpdates)"),
    )
  }

  @Test
  fun forcedHiddenVerificationFailuresDoNotCertifyRefresh() {
    val scanner = read("app/src/main/java/app/infinity/mpvz/utils/storage/FolderViewScanner.kt")
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/folderlist/FolderListViewModel.kt")
    val scanBody =
      scanner
        .substringAfter("fun scanNoMediaFoldersIncrementally(")
        .substringBefore("private fun inspectIndexedDirectory(")
    val inspectBody =
      scanner
        .substringAfter("private fun inspectIndexedDirectory(")
        .substringBefore("private suspend fun discoverNoMediaRootsIncrementally(")
    val discoveryBody =
      scanner
        .substringAfter("private suspend fun discoverNoMediaRootsIncrementally(")
        .substringBefore("private fun pendingDirectoryEntry(")

    assertTrue(
      scanner.contains(
        "onVerificationIncomplete: (String, String, HiddenVerificationPhase) -> Unit =",
      ),
    )
    assertTrue(
      scanner.contains("onVerificationComplete: (String, HiddenVerificationPhase) -> Unit"),
    )
    assertTrue(
      scanner.contains("onVerificationCleared: (String, HiddenVerificationPhase) -> Unit"),
    )
    assertTrue(scanner.contains("onRootEvicted: (String, HiddenVerificationPhase) -> Unit"))
    assertTrue(
      scanner.contains("isVerificationIncomplete: (String, HiddenVerificationPhase) -> Boolean"),
    )
    assertTrue(scanner.contains("requireVerifiedScan: Boolean = false"))
    assertTrue(scanBody.contains("val requireCompleteScan = forceVerification || requireVerifiedScan"))
    assertTrue(scanBody.contains("failOnIncomplete = forceDiscovery || requireCompleteScan"))
    assertTrue(scanBody.contains("onVerificationIncomplete = onVerificationIncomplete"))
    assertTrue(scanBody.contains("onVerificationComplete = onVerificationComplete"))
    assertTrue(scanBody.contains("onVerificationCleared = onVerificationCleared"))
    assertTrue(scanBody.contains("isVerificationIncomplete = isVerificationIncomplete"))
    assertTrue(scanBody.contains("revisitIncomplete = forceVerification"))
    assertTrue(scanner.contains("StorageVolumeUtils.getStorageVolumeRoots(context)"))
    assertTrue(scanBody.contains("val storageVolumeRoots by lazy(LazyThreadSafetyMode.NONE)"))
    assertTrue(
      Regex(
        """val rootKey = scanEntryKey\(rootPath\)\s*""" +
          """val rootExists = root\.exists\(\)\s*""" +
          """val rootIsDirectory = rootExists && root\.isDirectory\s*""" +
          """val rootAccessible = rootIsDirectory && root\.canRead\(\) && root\.canExecute\(\)\s*""" +
          """val confirmedMissing =\s*""" +
          """!rootExists && isConfirmedMissingStorageDirectory\(root, storageVolumeRoots\)\s*""" +
          """if \(rootExists && !rootIsDirectory\) \{\s*""" +
          """dao\.deleteRoot\(scanKey, rootPath\)\s*""" +
          """removeCachedRoot\(cached, rootPath\)\s*""" +
          """onRootEvicted\(rootKey, HiddenVerificationPhase\.CONTENT\)\s*""" +
          """} else if \(\(!rootExists \|\| !rootAccessible\) && !confirmedMissing\) \{\s*""" +
          """onVerificationIncomplete\(rootKey, rootKey, HiddenVerificationPhase\.CONTENT\)\s*""" +
          """if \(forceVerification && rootExists\) \{\s*""" +
          """roots\[scanEntryKey\(rootPath\)\] = root\s*""" +
          """}\s*""" +
          """} else if \(rootAccessible && isHiddenMediaRoot\(root, options\)\) \{""",
      ).containsMatchIn(scanBody),
    )
    val nonDirectoryRootBranch =
      scanBody
        .substringAfter("if (rootExists && !rootIsDirectory) {")
        .substringBefore("} else if ((!rootExists || !rootAccessible) && !confirmedMissing) {")
    assertTrue(nonDirectoryRootBranch.contains("dao.deleteRoot(scanKey, rootPath)"))
    assertTrue(nonDirectoryRootBranch.contains("removeCachedRoot(cached, rootPath)"))
    assertTrue(
      nonDirectoryRootBranch.contains("onRootEvicted(rootKey, HiddenVerificationPhase.CONTENT)"),
    )
    assertFalse(nonDirectoryRootBranch.contains("onVerificationIncomplete"))
    assertFalse(nonDirectoryRootBranch.contains("onVerificationCleared"))
    val unavailableRootBranch =
      scanBody
        .substringAfter("if ((!rootExists || !rootAccessible) && !confirmedMissing) {")
        .substringBefore("} else if (rootAccessible && isHiddenMediaRoot(root, options)) {")
    assertTrue(
      unavailableRootBranch.contains(
        "onVerificationIncomplete(rootKey, rootKey, HiddenVerificationPhase.CONTENT)",
      ),
    )
    assertTrue(unavailableRootBranch.contains("if (forceVerification && rootExists) {"))
    assertTrue(unavailableRootBranch.contains("roots[scanEntryKey(rootPath)] = root"))
    assertFalse(unavailableRootBranch.contains("deleteRoot"))
    assertFalse(unavailableRootBranch.contains("removeCachedRoot"))
    assertTrue(scanBody.contains("forceVerification = requireCompleteScan"))
    assertTrue(
      Regex(
        """val missingFile = File\(missingPath\)\s*""" +
          """val unavailableMissingDirectory =\s*""" +
          """!missingFile\.exists\(\) &&\s*""" +
          """!isConfirmedMissingStorageDirectory\(missingFile, storageVolumeRoots\)\s*""" +
          """if \(requireCompleteScan\) \{\s*""" +
          """if \(missingFile\.exists\(\)\) \{\s*""" +
          """return@forEach\s*}\s*""" +
          """if \(hasUnreadableAncestor\(missingFile, rootPath\) \|\| unavailableMissingDirectory\) \{\s*""" +
          """onVerificationIncomplete\(\s*""" +
          """missingChildKey,\s*ownerRootKey\(missingChildKey, rootKey\),\s*""" +
          """HiddenVerificationPhase\.CONTENT,\s*\)\s*""" +
          """return@forEach\s*}\s*""" +
          """\} else if \(\s*""" +
          """isUnreadableOrUnderUnreadableAncestor\(missingFile, rootPath\) \|\|\s*""" +
          """unavailableMissingDirectory\s*""" +
          """\) \{\s*""" +
          """return@forEach\s*}\s*""" +
          """deleteIndexedSubtree\(dao, scanKey, missingPath, cached, indexUpdates\)\s*""" +
          """onVerificationCleared\(missingChildKey, HiddenVerificationPhase\.CONTENT\)""",
      ).containsMatchIn(scanBody),
    )
    assertTrue(
      Regex(
        """if \(!directory\.exists\(\) \|\| !directory\.isDirectory\) \{\s*""" +
          """val unavailableMissingDirectory =\s*""" +
          """!directory\.exists\(\) &&\s*""" +
          """!isConfirmedMissingStorageDirectory\(directory, storageVolumeRoots\)\s*""" +
          """if \(hasUnreadableAncestor\(directory, rootPath\) \|\| unavailableMissingDirectory\) \{\s*""" +
          """if \(requireCompleteScan\) \{\s*""" +
          """onVerificationIncomplete\(\s*""" +
          """pathKey,\s*ownerRootKey\(pathKey, rootKey\),\s*""" +
          """HiddenVerificationPhase\.CONTENT,\s*\)\s*}\s*""" +
          """markVerificationAttempt\(pathKey\)\s*""" +
          """deferIndexedDirectory\(pathKey, cached, indexUpdates\)\s*""" +
          """continue\s*}\s*""" +
          """deleteIndexedSubtree\(dao, scanKey, path, cached, indexUpdates\)\s*""" +
          """onVerificationCleared\(pathKey, HiddenVerificationPhase\.CONTENT\)\s*""" +
          """continue\s*}""",
      ).containsMatchIn(scanBody),
    )
    assertTrue(scanner.contains("private fun hasUnreadableAncestor("))
    val unreadableAncestorBody =
      scanner
        .substringAfter("private fun hasUnreadableAncestor(")
        .substringBefore("private fun hasUnreadableScannableChild(")
    assertTrue(
      unreadableAncestorBody.contains("(!ancestor.canRead() || !ancestor.canExecute())"),
    )
    assertFalse(scanBody.contains("inaccessibleSubtrees"))
    assertTrue(scanBody.contains("if (!directory.canRead() || !directory.canExecute()) {"))
    val unreadableDirectoryBranch =
      scanBody
        .substringAfter("if (!directory.canRead() || !directory.canExecute()) {")
        .substringBefore("continue")
    assertTrue(unreadableDirectoryBranch.contains("if (requireCompleteScan) {"))
    val forcedUnreadableDirectoryBranch =
      unreadableDirectoryBranch
        .substringAfter("if (requireCompleteScan) {")
        .substringBefore("deferIndexedDirectory")
    assertTrue(
      Regex(
        """onVerificationIncomplete\(\s*""" +
          """pathKey,\s*ownerRootKey\(pathKey, rootKey\),\s*""" +
          """HiddenVerificationPhase\.CONTENT,\s*\)""",
      ).containsMatchIn(forcedUnreadableDirectoryBranch),
    )
    assertFalse(unreadableDirectoryBranch.contains("deleteIndexedSubtree"))
    assertTrue(
      unreadableDirectoryBranch.contains(
        "deferIndexedDirectory(pathKey, cached, indexUpdates)",
      ),
    )
    assertFalse(scanner.contains("Unable to read hidden directory: "))
    assertFalse(scanner.contains("Unable to list hidden directory: "))
    assertFalse(scanBody.contains("throw IOException"))
    assertFalse(inspectBody.contains("throw IOException"))
    assertTrue(inspectBody.contains("if (forceVerification && hasUnreadableScannableChild(files)) {"))
    assertTrue(
      inspectBody.indexOf("onVerificationIncomplete(scanEntryKey(child.absolutePath))") in
        0 until inspectBody.indexOf("val subdirectories ="),
    )
    assertTrue(
      scanBody.contains(
        "onVerificationIncomplete(\n" +
          "                      childKey,\n" +
          "                      ownerRootKey(childKey, rootKey),\n" +
          "                      HiddenVerificationPhase.CONTENT,\n" +
          "                    )",
      ),
    )
    assertTrue(inspectBody.contains("shouldVisitDuringNoMediaScan(it)"))
    assertTrue(scanner.contains("private fun shouldVisitDuringNoMediaScan("))
    assertTrue(
      scanner.contains(
        "return name !in NO_MEDIA_SCAN_SKIP_FOLDERS && directory.canRead() && directory.canExecute()",
      ),
    )
    assertTrue(scanner.contains("(!file.canRead() || !file.canExecute())"))
    assertTrue(scanner.contains("hasUnreadableScannableChild(files)"))
    assertTrue(discoveryBody.contains("if (failOnIncomplete) {"))
    assertTrue(discoveryBody.contains("reportIncomplete(pathKey, workRootKey)"))
    assertTrue(
      discoveryBody.contains("reportIncomplete(scanEntryKey(child.absolutePath), workRootKey)"),
    )
    assertTrue(
      Regex(
        """if \(!directory\.exists\(\) \|\| !directory\.isDirectory\) \{\s*""" +
          """val unavailableMissingDirectory =\s*""" +
          """!directory\.exists\(\) &&\s*""" +
          """!isConfirmedMissingStorageDirectory\(directory, storageVolumeRoots\)\s*""" +
          """if \(hasUnreadableAncestor\(directory, work\.rootPath\) \|\| unavailableMissingDirectory\) \{\s*""" +
          """if \(failOnIncomplete\) \{\s*""" +
          """reportIncomplete\(pathKey, workRootKey\)\s*}\s*""" +
          """deferIndexedDirectory\(pathKey, cached, indexUpdates\)\s*""" +
          """continue\s*}\s*""" +
          """deleteIndexedSubtree\(dao, discoveryScanKey, path, cached, indexUpdates\)\s*""" +
          """onVerificationCleared\(pathKey, HiddenVerificationPhase\.DISCOVERY\)\s*""" +
          """continue\s*}""",
      ).containsMatchIn(discoveryBody),
    )
    assertTrue(discoveryBody.contains("if (!directory.canRead() || !directory.canExecute()) {"))
    assertTrue(discoveryBody.contains("if (queue.isNotEmpty()) {"))
    assertFalse(discoveryBody.contains("Hidden-folder discovery did not finish"))
    assertFalse(discoveryBody.contains("throw IOException"))
    assertTrue(
      viewModel.contains(
        "private val refreshHiddenVerificationFailures = HiddenVerificationFailureTracker()",
      ),
    )
    assertTrue(
      Regex(
        """val trackRefreshHiddenVerification =\s*""" +
          """!refreshScanPending &&\s*""" +
          """\(forceHiddenVerification \|\| forceHiddenDiscovery \|\| refreshHiddenVerificationPending\)""",
      ).containsMatchIn(viewModel),
    )
    assertTrue(
      Regex(
        """onVerificationIncomplete = \{ pathKey, rootKey, phase ->\s*""" +
          """synchronized\(publicationLock\) \{\s*""" +
          """if \(\s*""" +
          """trackRefreshHiddenVerification &&\s*""" +
          """refreshGeneration == loadRefreshGeneration\s*""" +
          """\) \{\s*""" +
          """refreshHiddenVerificationFailures\.markIncomplete\(\s*""" +
          """pathKey,\s*rootKey,\s*phase,\s*""" +
          """\)\s*}\s*}\s*}""",
      ).containsMatchIn(viewModel),
    )
    assertTrue(
      viewModel.contains("refreshHiddenVerificationFailures.isEmpty() &&"),
    )
    assertTrue(
      viewModel.contains("notifyFolderSnapshotPublished(generation, onPublished, snapshotVerified)"),
    )
    assertTrue(viewModel.contains("failFolderPublicationWaiters(generation, e)"))
  }

  @Test
  fun hiddenVerificationSeparatesDiscoveryFromContentRecovery() {
    val scanner = read("app/src/main/java/app/infinity/mpvz/utils/storage/FolderViewScanner.kt")
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/folderlist/FolderListViewModel.kt")
    val tracker =
      read("app/src/main/java/app/infinity/mpvz/utils/storage/HiddenVerificationFailureTracker.kt")
    val scanBody =
      scanner
        .substringAfter("fun scanNoMediaFoldersIncrementally(")
        .substringBefore("private fun inspectIndexedDirectory(")
    val discoveryBody =
      scanner
        .substringAfter("private suspend fun discoverNoMediaRootsIncrementally(")
        .substringBefore("private fun pendingDirectoryEntry(")
    val loadBody =
      viewModel
        .substringAfter("private fun loadVideoFoldersLocked(")
        .substringBefore("override fun onCleared()")

    assertTrue(tracker.contains("private val contentFailures = hashMapOf<String, String>()"))
    assertTrue(tracker.contains("private val discoveryFailures = hashMapOf<String, String>()"))
    assertTrue(
      tracker.contains("HiddenVerificationPhase.CONTENT -> contentFailures"),
    )
    assertTrue(
      tracker.contains("HiddenVerificationPhase.DISCOVERY -> discoveryFailures"),
    )
    assertTrue(
      discoveryBody.contains(
        "onVerificationComplete(pathKey, HiddenVerificationPhase.DISCOVERY)",
      ),
    )
    assertTrue(
      scanBody.contains("onVerificationComplete(pathKey, HiddenVerificationPhase.CONTENT)"),
    )
    assertTrue(discoveryBody.contains("reportIncomplete(pathKey, workRootKey)"))
    assertTrue(
      discoveryBody.contains("reportIncomplete(scanEntryKey(child.absolutePath), workRootKey)"),
    )
    assertTrue(
      loadBody.contains("refreshHiddenVerificationFailures.markComplete(pathKey, phase)"),
    )
    assertTrue(
      loadBody.contains("refreshHiddenVerificationFailures.isIncomplete(pathKey, phase)"),
    )
    assertTrue(
      Regex(
        """shouldVisitIndexedHiddenDirectory\(\s*""" +
          """hasVerificationProgress = verificationProgress != null,\s*""" +
          """attempted = verificationProgress\?\.attemptedPaths\?\.contains\(entryKey\) == true,\s*""" +
          """forceVerification = forceVerification,\s*""" +
          """verificationIncomplete =\s*""" +
          """verificationProgress != null &&\s*""" +
          """isVerificationIncomplete\(entryKey, HiddenVerificationPhase\.CONTENT\),\s*""" +
          """stale = entry\.lastScanned <= staleBefore,\s*""" +
          """\)""",
      ).containsMatchIn(scanBody),
    )
    val finalIndexReadIndex =
      loadBody.indexOf(
        "visibleFolders = mergeFolders(mediaStoreFolders, MediaFileRepository.getIndexedNoMediaFolders())",
      )
    val finalPublishIndex =
      loadBody.indexOf(
        "if (!publishFoldersIfCurrent(generation, visibleFolders)) return@launch",
        finalIndexReadIndex,
      )
    val snapshotVerifiedIndex = loadBody.indexOf("val snapshotVerified =", finalPublishIndex)
    val notifyIndex =
      loadBody.indexOf(
        "notifyFolderSnapshotPublished(generation, onPublished, snapshotVerified)",
        snapshotVerifiedIndex,
      )
    assertTrue(finalIndexReadIndex >= 0)
    assertTrue(finalPublishIndex > finalIndexReadIndex)
    assertTrue(snapshotVerifiedIndex > finalPublishIndex)
    assertTrue(notifyIndex > snapshotVerifiedIndex)
    assertTrue(loadBody.contains("refreshHiddenVerificationFailures.isEmpty() &&"))
  }

  @Test
  fun hiddenRootEvictionClearsOnlyFailuresOwnedByThatRoot() {
    val scanner = read("app/src/main/java/app/infinity/mpvz/utils/storage/FolderViewScanner.kt")
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/folderlist/FolderListViewModel.kt")
    val tracker =
      read("app/src/main/java/app/infinity/mpvz/utils/storage/HiddenVerificationFailureTracker.kt")
    val scanBody =
      scanner
        .substringAfter("fun scanNoMediaFoldersIncrementally(")
        .substringBefore("private fun inspectIndexedDirectory(")
    val loadBody =
      viewModel
        .substringAfter("private fun loadVideoFoldersLocked(")
        .substringBefore("override fun onCleared()")

    assertTrue(scanBody.contains("fun ownerRootKey("))
    assertTrue(scanBody.contains("ownerRootKey(pathKey, rootKey)"))
    assertTrue(scanBody.contains("ownerRootKey(missingChildKey, rootKey)"))
    assertTrue(scanBody.contains("ownerRootKey(childKey, rootKey)"))
    assertTrue(scanBody.contains("onRootEvicted(rootKey, HiddenVerificationPhase.CONTENT)"))
    assertTrue(scanBody.contains("onRootEvicted(workRootKey, HiddenVerificationPhase.CONTENT)"))
    assertFalse(scanBody.contains("onVerificationCleared(rootKey"))
    assertFalse(scanBody.contains("onVerificationCleared(workRootKey"))
    assertTrue(scanBody.contains("onVerificationCleared(pathKey, HiddenVerificationPhase.CONTENT)"))
    assertTrue(
      scanBody.contains("onVerificationCleared(missingChildKey, HiddenVerificationPhase.CONTENT)"),
    )
    assertTrue(loadBody.contains("refreshHiddenVerificationFailures.evictRoot(rootKey, phase)"))
    assertTrue(loadBody.contains("refreshHiddenVerificationFailures.clearSubtree(pathKey, phase)"))
    assertTrue(tracker.contains("fun evictRoot(rootKey: String, phase: HiddenVerificationPhase)"))
    assertTrue(
      tracker.contains(
        "failuresByPhase(phase).entries.removeAll { (_, ownerRootKey) -> ownerRootKey == rootKey }",
      ),
    )
    assertTrue(tracker.contains("fun clearSubtree(pathKey: String, phase: HiddenVerificationPhase)"))
    assertTrue(
      tracker.contains("failedPath == pathKey || failedPath.startsWith(\"\$pathKey/\")"),
    )
  }

  @Test
  fun libraryEventsReloadVideosWithoutRestartingEmptyBucketScans() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/videolist/VideoListViewModel.kt")
    val libraryCollector =
      viewModel
        .substringAfter("MediaLibraryEvents.changes.collectLatest {")
        .substringBefore("\n      }")

    assertTrue(libraryCollector.contains("loadVideos(rescanIfEmpty = false)"))
    assertTrue(
      viewModel.contains(
        "forceFileSystemCheck || refreshVerificationPending || " +
          "videoPublicationWaiters.isNotEmpty() || !rescanIfEmpty",
      ),
    )
    assertTrue(
      viewModel.contains(
        "if (initialScan == null || retryUnverifiedEmpty || (videoList.isEmpty() && rescanIfEmpty))",
      ),
    )
    assertTrue(viewModel.contains("loadVideosLocked(forceFileSystemCheck = true, rescanIfEmpty = false)"))
  }

  @Test
  fun unusableVideoListingsRetryOnceWithoutEventDrivenScanLoops() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/videolist/VideoListViewModel.kt")
    val loadBody =
      viewModel
        .substringAfter("private fun loadVideosLocked(")
        .substringBefore("override fun onCleared()")
    val retryBody =
      loadBody
        .substringAfter(
          "if (initialScan == null || retryUnverifiedEmpty || (videoList.isEmpty() && rescanIfEmpty)) {",
        )
        .substringBefore("val publishedVideos =")

    assertTrue(
      viewModel.contains("loadVideosLocked(forceFileSystemCheck = true, rescanIfEmpty = false)"),
    )
    assertTrue(
      loadBody.contains(
        "if (initialScan == null || retryUnverifiedEmpty || (videoList.isEmpty() && rescanIfEmpty)) {",
      ),
    )
    assertTrue(loadBody.contains("val libraryEventReload = !rescanIfEmpty && !forceFileSystemCheck"))
    assertTrue(
      loadBody.contains("val retryUnverifiedEmpty = initialScan != null && videoList.isEmpty() && !scanFresh"),
    )
    assertTrue(
      Regex(
        """val shouldScanBeforeRetry =\s*""" +
          """!libraryEventReload && \(initialScan == null \|\| rescanIfEmpty\)\s*""" +
          """if \(shouldScanBeforeRetry\) \{\s*""" +
          """Log\.d\(tag, "[^"]+"\)\s*""" +
          """scanBucketMediaAndAwait\(timeoutMs = EMPTY_RETRY_SCAN_TIMEOUT_MS\)\s*""" +
          """} else \{\s*Log\.d\(tag, "[^"]+"\)\s*}\s*""" +
          """val retryScan =""",
      ).containsMatchIn(retryBody),
    )
    assertTrue(retryBody.contains("forceFileSystemCheck = true"))
    assertTrue(retryBody.contains(").getOrThrow()"))
    assertFalse(loadBody.contains("} else if (initialScan == null) {"))
  }

  @Test
  fun unverifiedEmptyVideoReloadsRetryReadWithoutExtraScan() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/videolist/VideoListViewModel.kt")
    val loadBody =
      viewModel
        .substringAfter("private fun loadVideosLocked(")
        .substringBefore("override fun onCleared()")

    assertTrue(
      loadBody.contains("val retryUnverifiedEmpty = initialScan != null && videoList.isEmpty() && !scanFresh"),
    )
    assertTrue(
      loadBody.contains(
        "val shouldScanBeforeRetry =\n" +
          "              !libraryEventReload && (initialScan == null || rescanIfEmpty)",
      ),
    )
    assertTrue(loadBody.contains("val retryScan ="))
    assertTrue(loadBody.contains("forceFileSystemCheck = true"))
    assertTrue(loadBody.contains(").getOrThrow()"))
  }

  @Test
  fun unverifiedEmptyVideoSnapshotsRetainOnlyListedRows() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/videolist/VideoListViewModel.kt")
    val publishBody =
      viewModel
        .substringAfter("val publishedVideos =")
        .substringBefore("loadPlaybackInfo(publishedVideos, generation)")

    assertTrue(viewModel.contains("var scanResult = initialScan"))
    assertTrue(viewModel.contains("scanResult = retryScan"))
    assertTrue(viewModel.contains("var scanFilesystemConfirmedEmpty ="))
    assertTrue(viewModel.contains("initialScan?.isFilesystemConfirmedEmpty(includeAudio) ?: false"))
    assertTrue(
      viewModel.contains(
        "scanFilesystemConfirmedEmpty = retryScan.isFilesystemConfirmedEmpty(includeAudio)",
      ),
    )
    assertTrue(publishBody.contains("val visibleVideos = _videos.value"))
    assertTrue(
      Regex(
        """val retainUnverifiedEmpty =\s*""" +
          """videoList\.isEmpty\(\) &&\s*""" +
          """!scanFresh &&\s*""" +
          """!scanFilesystemConfirmedEmpty &&\s*""" +
          """visibleVideos\.isNotEmpty\(\)""",
      ).containsMatchIn(publishBody),
    )
    assertTrue(
      publishBody.contains(
        "scanResult?.retainVideosPresentInListing(visibleVideos) ?: visibleVideos",
      ),
    )
    assertTrue(
      publishBody.contains(
        "droppedConfirmedRows =\n" +
          "                retainUnverifiedEmpty && retainedVideos.size < visibleVideos.size",
      ),
    )
    assertTrue(publishBody.contains("if (!retainUnverifiedEmpty || droppedConfirmedRows)"))
    assertTrue(publishBody.contains("previousVideoCount = retainedVideos.size"))
    assertTrue(publishBody.contains("_videos.value = retainedVideos"))
    assertTrue(publishBody.contains("Retaining \${_videos.value.size} videos after unverified"))
    assertTrue(viewModel.contains("completeVideoPublicationWaiters(generation, scanFresh)"))
  }

  @Test
  fun videoLegacyScanSubmitsIndividualFilesBeforeQ() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/videolist/VideoListViewModel.kt")
    val scanBody =
      viewModel
        .substringAfter("private suspend fun scanBucketMediaAndAwait(")
        .substringBefore("companion object")

    assertTrue(scanBody.contains("Build.VERSION.SDK_INT < Build.VERSION_CODES.Q"))
    assertTrue(scanBody.contains("folder.listFiles { file -> file.isFile && FileTypeUtils.isVideoFile(file) }"))
    assertTrue(scanBody.contains("videoFiles.map { it.absolutePath }"))
    assertTrue(scanBody.contains("paths = targetPaths"))
  }

  @Test
  fun folderLegacyRefreshSubmitsNestedMediaPathsBeforeQ() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/folderlist/FolderListViewModel.kt")
    val scanBody =
      viewModel
        .substringAfter("private suspend fun triggerMediaScanAndAwait(): Boolean")
        .substringBefore("  /**\n   * Recalculate new video counts")
    val resolveBody =
      viewModel
        .substringAfter("private fun resolveFolderScanPaths(root: File): List<String>")
        .substringBefore("  /**\n   * Recalculate new video counts")

    assertTrue(scanBody.contains("val targetPaths = resolveFolderScanPaths(externalStorage)"))
    assertTrue(scanBody.contains("targetPaths,"))
    assertFalse(scanBody.contains("listOf(externalStorage.absolutePath)"))
    assertTrue(resolveBody.contains("if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)"))
    assertTrue(resolveBody.contains("return listOf(root.absolutePath)"))
    assertTrue(resolveBody.contains("collectLegacyMediaScanPaths("))
    assertTrue(resolveBody.contains("FileTypeUtils.isSupportedMediaFile(file, options)"))
  }

  @Test
  fun mediaScanCompletionAndDeletesReloadObservers() {
    val scanUtils = read("app/src/main/java/app/infinity/mpvz/utils/media/MediaScanUtils.kt")
    val folderScreen = read("app/src/main/java/app/infinity/mpvz/ui/browser/folderlist/FolderListScreen.kt")
    val permissionUtils = read("app/src/main/java/app/infinity/mpvz/utils/permission/PermissionUtils.kt")
    val copyPaste = read("app/src/main/java/app/infinity/mpvz/utils/media/CopyPasteOps.kt")
    val deleteBody =
      folderScreen
        .substringAfter("suspend fun deleteFolders(")
        .substringBefore("// Selection manager")

    assertTrue(scanUtils.contains("suspendCancellableCoroutine<Unit>"))
    assertTrue(scanUtils.contains("withTimeoutOrNull(timeoutMs)"))
    assertTrue(scanUtils.contains("if (remaining.decrementAndGet() == 0)"))
    assertTrue(scanUtils.contains("MediaLibraryEvents.notifyChanged()"))
    assertTrue(deleteBody.contains("deletedPaths += file.absolutePath"))
    assertTrue(deleteBody.contains("MediaScanUtils.scanPathsAndNotifyOnCompletion(context, deletedPaths)"))
    assertTrue(deleteBody.contains("MediaLibraryEvents.notifyChanged()"))
    assertTrue(permissionUtils.contains("MediaScanUtils.scanPathsAndNotifyOnCompletion(context, paths)"))
    assertTrue(copyPaste.contains("MediaScanUtils.scanPathsAndNotifyOnCompletion(context, filePaths)"))
  }

  @Test
  fun mediaScanCallbackHandsOffBetweenWaiterAndObservers() {
    val scanUtils = read("app/src/main/java/app/infinity/mpvz/utils/media/MediaScanUtils.kt")

    assertTrue(scanUtils.contains("import kotlinx.coroutines.InternalCoroutinesApi"))
    assertTrue(scanUtils.contains("@OptIn(InternalCoroutinesApi::class)"))
    assertTrue(scanUtils.contains("private fun abandonScan(state: AtomicInteger)"))
    assertTrue(scanUtils.contains("scanState.compareAndSet(SCAN_WAITING, SCAN_RESUMED)"))
    assertTrue(scanUtils.contains("continuation.tryResume(Unit)"))
    assertTrue(scanUtils.contains("continuation.completeResume(token)"))
    assertTrue(scanUtils.contains("scanState.compareAndSet(SCAN_ABANDONED, SCAN_NOTIFIED)"))
    assertTrue(scanUtils.contains("abandonScan(scanState)"))
    assertFalse(scanUtils.contains("continuation.isActive"))
    assertFalse(scanUtils.contains("kotlin.coroutines.resume"))
  }
}
