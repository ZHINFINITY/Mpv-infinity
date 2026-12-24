/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.browser

import java.io.File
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

    assertTrue(
      viewModel.contains(
        "private val folderPublicationWaiter = AtomicReference<CompletableDeferred<Unit>?>(null)",
      ),
    )
    assertTrue(viewModel.contains("folderPublicationWaiter.getAndSet(null)?.complete(Unit)"))
    assertFalse(refreshBody.contains("loadJob.invokeOnCompletion { published.complete(Unit) }"))
    assertTrue(
      refreshBody.indexOf("folderPublicationWaiter.set(published)") in
        0 until refreshBody.indexOf("loadVideoFolders(forceFileSystemCheck = true)"),
    )
    assertTrue(refreshBody.contains("published.await()"))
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
    val published = hiddenScanBody.indexOf("notifyFolderSnapshotPublished(onPublished)")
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
    assertTrue(refreshBody.contains("if (awaitCompletion) load.join()"))
    assertFalse(viewModel.contains("delay(1000)"))
    assertTrue(screen.contains("onRefresh = { viewModel.refreshAwait() }"))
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
}
