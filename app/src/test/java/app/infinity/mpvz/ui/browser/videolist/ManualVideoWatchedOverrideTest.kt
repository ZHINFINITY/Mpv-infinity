/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.browser.videolist

import android.app.Application
import android.net.Uri
import app.infinity.mpvz.database.entities.PlaybackStateEntity
import app.infinity.mpvz.domain.media.model.Video
import app.infinity.mpvz.utils.history.RecentlyPlayedOps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ManualVideoWatchedOverrideTest {
  private val context by lazy { RuntimeEnvironment.getApplication() }

  @Test
  fun explicitUnwatchedOverrideKeepsAnOldVideoNewAcrossBrowserSurfaces() {
    val video = video(path = "/storage/movies/old.mkv", dateModified = 1L)
    setExplicitVideoWatchedOverride(context, video.path, watched = false)

    val override = explicitVideoWatchedOverride(context, video.path)
    val status =
      buildVideoWithPlaybackInfo(
        video = video,
        playbackState = null,
        currentTimeMillis = 1_000_000_000L,
        newLabelDays = 7,
        watchedThreshold = 95,
        explicitlyMarkedUnwatched = override == false,
        explicitlyMarkedWatched = override == true,
      )

    assertEquals(false, override)
    assertTrue(status.isOldAndUnplayed)
    assertFalse(status.isWatched)
  }

  @Test
  fun recentlyPlayedResolverMatchesStoredPathForFileUrisAndPreservesWebUris() {
    assertEquals(
      "/storage/movies/movie.mkv",
      RecentlyPlayedOps.resolveRecentlyPlayedFilePath(
        context,
        Uri.parse("file:///storage/movies/movie.mkv"),
      ),
    )
    assertEquals(
      "https://cdn.example/movie.mkv",
      RecentlyPlayedOps.resolveRecentlyPlayedFilePath(
        context,
        Uri.parse("https://cdn.example/movie.mkv"),
      ),
    )
  }

  @Test
  fun explicitWatchedOverrideSuppressesANewLabel() {
    val video = video(path = "/storage/movies/recent.mkv", dateModified = 999_999L)
    setExplicitVideoWatchedOverride(context, video.path, watched = true)

    val override = explicitVideoWatchedOverride(context, video.path)
    val status =
      buildVideoWithPlaybackInfo(
        video = video,
        playbackState = null,
        currentTimeMillis = 1_000_000_000L,
        newLabelDays = 7,
        watchedThreshold = 95,
        explicitlyMarkedUnwatched = override == false,
        explicitlyMarkedWatched = override == true,
      )

    assertEquals(true, override)
    assertTrue(status.isWatched)
    assertFalse(status.isOldAndUnplayed)
  }

  @Test
  fun markAsNoneLeavesNoMarkSoTheFolderTagApplies() {
    // "None" means no video mark: it must not force NEW and must not strip the folder's NEW tag.
    val video = video(path = "/storage/movies/recent.mkv", dateModified = 999_999L)
    setExplicitVideoWatchedOverride(context, video.path, watched = true)
    clearExplicitVideoMark(context, video.path)

    val mark = explicitVideoMark(context, video.path)
    val status =
      buildVideoWithPlaybackInfo(
        video = video,
        playbackState = null,
        currentTimeMillis = 1_000_000_000L,
        newLabelDays = 7,
        watchedThreshold = 95,
        folderMarkedUnwatched = true,
        explicitlyMarkedUnwatched = mark == ExplicitVideoMark.New,
        explicitlyMarkedWatched = mark == ExplicitVideoMark.Watched,
        explicitlyMarkedNotNew = mark == ExplicitVideoMark.NotNew,
      )

    assertEquals(null, mark)
    assertTrue(status.isOldAndUnplayed)
    assertFalse(status.isWatched)
  }

  @Test
  fun noneForgetsTheVideoEvenInsideAMarkedFolder() {
    // "None" drops the video's own badges and history and outranks the folder's mark: a video
    // marked None inside a NEW or Finished folder shows neither badge.
    val video = video(path = "/storage/movies/new.mkv", dateModified = 999_999L)
    setExplicitVideoMark(context, video.path, ExplicitVideoMark.Forgotten)
    val mark = explicitVideoMark(context, video.path)

    val forgottenNoFolder =
      buildVideoWithPlaybackInfo(
        video = video,
        playbackState = null,
        currentTimeMillis = 1_000_000_000L,
        newLabelDays = 7,
        watchedThreshold = 95,
        forgotten = mark == ExplicitVideoMark.Forgotten,
      )
    val forgottenInNewFolder =
      buildVideoWithPlaybackInfo(
        video = video,
        playbackState = null,
        currentTimeMillis = 1_000_000_000L,
        newLabelDays = 7,
        watchedThreshold = 95,
        folderMarkedUnwatched = true,
        forgotten = mark == ExplicitVideoMark.Forgotten,
      )
    val forgottenInFinishedFolder =
      buildVideoWithPlaybackInfo(
        video = video,
        playbackState = null,
        currentTimeMillis = 1_000_000_000L,
        newLabelDays = 7,
        watchedThreshold = 95,
        folderMarkedWatched = true,
        forgotten = mark == ExplicitVideoMark.Forgotten,
      )

    assertEquals(ExplicitVideoMark.Forgotten, mark)
    assertFalse(forgottenNoFolder.isOldAndUnplayed)
    assertFalse(forgottenNoFolder.isWatched)
    assertFalse(forgottenInNewFolder.isOldAndUnplayed)
    assertFalse(forgottenInFinishedFolder.isWatched)
  }

  @Test
  fun manualNewClearsAtTheThresholdWhileFinishedStays() {
    val video = video(path = "/storage/movies/watched.mkv", dateModified = 1_600_000_000L)
    val watchedRow =
      PlaybackStateEntity(
        mediaTitle = "local:watched",
        lastPosition = 590,
        playbackSpeed = 1.0,
        sid = -1,
        subDelay = 0,
        subSpeed = 1.0,
        aid = -1,
        audioDelay = 0,
        timeRemaining = 10,
        hasBeenWatched = true,
      )

    val watchedAfterNewMark =
      buildVideoWithPlaybackInfo(
        video = video,
        playbackState = watchedRow,
        currentTimeMillis = 1_700_000_000_000L,
        newLabelDays = 0,
        watchedThreshold = 95,
        explicitlyMarkedUnwatched = true,
        explicitlyMarkedWatched = false,
      )
    assertFalse(watchedAfterNewMark.isOldAndUnplayed)
    assertTrue(watchedAfterNewMark.isWatched)

    val forcedFinished =
      buildVideoWithPlaybackInfo(
        video = video,
        playbackState = null,
        currentTimeMillis = 1_700_000_000_000L,
        newLabelDays = 14,
        watchedThreshold = 95,
        explicitlyMarkedUnwatched = false,
        explicitlyMarkedWatched = true,
      )
    assertTrue(forcedFinished.isWatched)
    assertFalse(forcedFinished.isOldAndUnplayed)
  }

  @Test
  fun clearedManualMarkLetsProgressAndAgeDecideTheBadgeAgain() {
    val video = video(path = "/storage/movies/recent.mkv", dateModified = 999_999L)
    setExplicitVideoWatchedOverride(context, video.path, watched = true)
    assertTrue(explicitVideoWatchedOverride(context, video.path) == true)

    clearExplicitVideoMark(context, video.path)
    assertEquals(null, explicitVideoMark(context, video.path))
    assertEquals(null, explicitVideoWatchedOverride(context, video.path))
  }

  private fun video(path: String, dateModified: Long) =
    Video(
      id = path.hashCode().toLong(),
      title = path.substringAfterLast('/'),
      displayName = path.substringAfterLast('/'),
      path = path,
      uri = Uri.parse("file://$path"),
      duration = 600_000L,
      durationFormatted = "00:10:00",
      size = 1L,
      sizeFormatted = "1 B",
      dateModified = dateModified,
      dateAdded = dateModified,
      mimeType = "video/x-matroska",
      bucketId = "/storage/movies",
      bucketDisplayName = "Movies",
      width = 1920,
      height = 1080,
      fps = 24f,
      resolution = "1920x1080",
    )
}
