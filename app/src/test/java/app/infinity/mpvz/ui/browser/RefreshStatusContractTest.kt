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
    val refreshBody =
      viewModel
        .substringAfter("private fun startFolderRefresh(")
        .substringBefore("private suspend fun triggerMediaScanAndAwait(")

    assertTrue(viewModel.contains("suspend fun refreshAwait()"))
    assertTrue(viewModel.contains("startFolderRefresh(awaitPublication = true).join()"))
    assertTrue(viewModel.contains("fun softRefresh()"))
    assertTrue(viewModel.contains("onPublished?.invoke()"))
    assertTrue(
      refreshBody.indexOf("triggerMediaScanAndAwait()") in
        0 until refreshBody.indexOf("loadVideoFolders(forceFileSystemCheck = true)"),
    )
    assertTrue(refreshBody.contains("published.await()"))
    assertTrue(screen.contains("onRefresh = { viewModel.refreshAwait() }"))
    assertTrue(screen.contains("viewModel.recalculateNewVideoCounts()\n            viewModel.softRefresh()"))
  }

  @Test
  fun folderRefreshWaitsForNextPublicationWhenAwaitedLoadIsSuperseded() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/folderlist/FolderListViewModel.kt")
    val refreshBody =
      viewModel
        .substringAfter("private fun startFolderRefresh(")
        .substringBefore("private suspend fun triggerMediaScanAndAwait(")
    val waiterBody =
      viewModel
        .substringAfter("private fun completeFolderPublicationWaiter(")
        .substringBefore("private fun notifyFolderSnapshotPublished(")

    assertTrue(viewModel.contains("private data class FolderPublicationWaiter("))
    assertTrue(viewModel.contains("val minimumGeneration: Long"))
    assertTrue(viewModel.contains("private val loadGeneration = AtomicLong(0L)"))
    assertTrue(
      viewModel.contains(
        "private val folderPublicationWaiter = AtomicReference<FolderPublicationWaiter?>(null)",
      ),
    )
    assertTrue(
      viewModel.contains(
        "folderPublicationWaiter.set(FolderPublicationWaiter(generation, publicationWaiter))",
      ),
    )
    assertTrue(waiterBody.contains("if (generation < waiter.minimumGeneration) return"))
    assertTrue(waiterBody.contains("folderPublicationWaiter.compareAndSet(waiter, null)"))
    assertFalse(refreshBody.contains("loadJob.invokeOnCompletion { published.complete(Unit) }"))
    assertTrue(
      refreshBody.indexOf("publicationWaiter = published") in
        0 until refreshBody.indexOf("published.await()"),
    )
    assertTrue(refreshBody.contains("published.await()"))
    assertTrue(viewModel.contains("notifyFolderSnapshotPublished(generation, onPublished)"))
    assertTrue(viewModel.contains("completeFolderPublicationWaiter(generation)"))
  }

  @Test
  fun folderRefreshPreservesForcedDiscoveryAcrossReplacementLoads() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/folderlist/FolderListViewModel.kt")
    val loadBody =
      viewModel
        .substringAfter("private fun loadVideoFolders(")
        .substringBefore("private fun folderKey(")

    assertTrue(viewModel.contains("val effectiveForceFileSystemCheck ="))
    assertTrue(
      viewModel.contains(
        "forceFileSystemCheck || publicationWaiter != null || folderPublicationWaiter.get() != null",
      ),
    )
    assertTrue(
      loadBody.indexOf("val effectiveForceFileSystemCheck =") in
        0 until loadBody.indexOf("currentScanJob?.cancel()"),
    )
    assertTrue(loadBody.contains("forceFileSystemCheck = effectiveForceFileSystemCheck"))
    assertTrue(loadBody.contains("if (effectiveForceFileSystemCheck || indexedFolders.isEmpty())"))
    assertTrue(loadBody.contains("forceDiscovery = effectiveForceFileSystemCheck"))
    assertTrue(viewModel.contains("loadVideoFolders(forceFileSystemCheck = false)"))
  }

  @Test
  fun cancelledFolderLoadsDoNotClearReplacementLoadingState() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/folderlist/FolderListViewModel.kt")
    val guardedCleanup =
      Regex(
        """finally \{\s*if \(generation == loadGeneration\.get\(\)\) \{\s*_isLoading\.value = false\s*_isEnriching\.value = false\s*_scanStatus\.value = null\s*}""",
      )

    assertEquals(2, guardedCleanup.findAll(viewModel).count())
    assertFalse(Regex("""finally \{\s*_isLoading\.value = false""").containsMatchIn(viewModel))
  }

  @Test
  fun folderLoadSetupAndSnapshotsAreSerialized() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/folderlist/FolderListViewModel.kt")
    val loadBody =
      viewModel
        .substringAfter("private fun loadVideoFolders(")
        .substringBefore("private fun folderKey(")
    val publishBody =
      viewModel
        .substringAfter("private fun publishFoldersIfCurrent(")
        .substringBefore("private fun completeFolderPublicationWaiter(")

    assertTrue(viewModel.contains("private val publicationLock = Any()"))
    assertTrue(Regex("""\): Job =\s+synchronized\(publicationLock\) \{""").containsMatchIn(loadBody))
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
        .substringAfter("private fun loadVideoFolders(")
        .substringAfter("scanNoMediaFoldersIncrementally(")
    val finalHiddenMerge =
      hiddenScanBody.indexOf("mediaStoreFolders, MediaFileRepository.getIndexedNoMediaFolders()")
    val published = hiddenScanBody.indexOf("notifyFolderSnapshotPublished(generation, onPublished)")
    val enrichment = hiddenScanBody.indexOf("MetadataRetrieval.enrichFoldersIfNeeded(")

    assertTrue(finalHiddenMerge >= 0)
    assertTrue(published in (finalHiddenMerge + 1) until enrichment)
  }

  @Test
  fun videoListPullRefreshAwaitsScanAndReloadWithoutFixedDelay() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/videolist/VideoListViewModel.kt")
    val screen = read("app/src/main/java/app/infinity/mpvz/ui/browser/videolist/VideoListScreen.kt")
    val refreshBody =
      viewModel
        .substringAfter("private fun startRefresh(")
        .substringBefore("private fun loadVideos(")

    assertTrue(viewModel.contains("suspend fun refreshAwait()"))
    assertTrue(viewModel.contains("startRefresh(awaitCompletion = true).join()"))
    assertTrue(viewModel.contains("MediaScanUtils.scanPathsAndAwait("))
    assertTrue(
      refreshBody.indexOf("scanBucketMediaAndAwait()") in
        0 until refreshBody.indexOf("loadVideos(forceFileSystemCheck = true, rescanIfEmpty = false)"),
    )
    assertTrue(refreshBody.contains("publicationWaiter = published"))
    assertTrue(
      refreshBody.indexOf("publicationWaiter = published") in
        0 until refreshBody.indexOf("published.await()"),
    )
    assertTrue(refreshBody.contains("published.await()"))
    assertFalse(refreshBody.contains("load.join()"))
    assertFalse(viewModel.contains("delay(1000)"))
    assertTrue(screen.contains("onRefresh = { viewModel.refreshAwait() }"))
  }

  @Test
  fun videoRefreshWaitsForReplacementPublicationAndKeepsForcedVerification() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/videolist/VideoListViewModel.kt")
    val refreshBody =
      viewModel
        .substringAfter("private fun startRefresh(")
        .substringBefore("private fun loadVideos(")
    val loadBody =
      viewModel
        .substringAfter("private fun loadVideos(")
        .substringBefore("fun setVideosWereDeletedOrMoved(")
    val waiterBody =
      viewModel
        .substringAfter("private fun completeVideoPublicationWaiter(")
        .substringBefore("private fun abandonVideoPublicationWaiter(")

    assertTrue(viewModel.contains("private data class VideoPublicationWaiter("))
    assertTrue(viewModel.contains("val minimumGeneration: Long"))
    assertTrue(
      viewModel.contains(
        "private val videoPublicationWaiter = AtomicReference<VideoPublicationWaiter?>(null)",
      ),
    )
    assertTrue(viewModel.contains("videoPublicationWaiter.set(VideoPublicationWaiter(generation, publicationWaiter))"))
    assertTrue(waiterBody.contains("if (generation < waiter.minimumGeneration) return"))
    assertTrue(waiterBody.contains("if (generation != loadGeneration.get()) return"))
    assertTrue(waiterBody.contains("videoPublicationWaiter.compareAndSet(waiter, null)"))
    assertTrue(refreshBody.contains("publicationWaiter = published"))
    assertTrue(
      refreshBody.indexOf("loadVideos(") in
        0 until refreshBody.indexOf("published.await()"),
    )
    assertTrue(refreshBody.contains("abandonVideoPublicationWaiter(published)"))
    assertFalse(refreshBody.contains("load.join()"))
    assertTrue(Regex("""\): Job =\s+synchronized\(publishLock\) \{""").containsMatchIn(loadBody))
    assertTrue(loadBody.contains("val effectiveForceFileSystemCheck ="))
    assertTrue(
      viewModel.contains(
        "forceFileSystemCheck || publicationWaiter != null || videoPublicationWaiter.get() != null",
      ),
    )
    assertTrue(loadBody.contains("forceFileSystemCheck = effectiveForceFileSystemCheck"))
    assertEquals(2, Regex("""completeVideoPublicationWaiter\(generation\)""").findAll(loadBody).count())
  }

  @Test
  fun videoLoadGenerationsAreAllocatedAtomically() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/videolist/VideoListViewModel.kt")

    assertTrue(viewModel.contains("private val loadGeneration = AtomicLong(0L)"))
    assertTrue(viewModel.contains("val generation = loadGeneration.incrementAndGet()"))
    assertTrue(viewModel.contains("if (generation != loadGeneration.get()) return@launch"))
    assertTrue(viewModel.contains("if (generation == loadGeneration.get()) {"))
    assertTrue(viewModel.contains("if (generation == loadGeneration.get()) _isLoading.value = false"))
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
        0 until publishBody.indexOf("_videos.value = videoList"),
    )
    assertTrue(
      Regex("""_videos\.value = videoList\s+_videos\.value\s+}""").containsMatchIn(publishBody),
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
  fun libraryEventsReloadVideosWithoutRestartingEmptyBucketScans() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/videolist/VideoListViewModel.kt")
    val libraryCollector =
      viewModel
        .substringAfter("MediaLibraryEvents.changes.collectLatest {")
        .substringBefore("\n      }")

    assertTrue(libraryCollector.contains("loadVideos(rescanIfEmpty = false)"))
    assertTrue(viewModel.contains("if (videoList.isEmpty() && rescanIfEmpty)"))
    assertTrue(viewModel.contains("loadVideos(forceFileSystemCheck = true, rescanIfEmpty = false)"))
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
