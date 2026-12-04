package app.infinity.mpvz.ui.browser.folderlist

import app.infinity.mpvz.database.entities.PlaybackStateEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderNewCountPolicyTest {
  @Test
  fun resetRowsForOldFilesDoNotBecomeNewWithoutAnExplicitOverride() {
    val modifiedSeconds = 1_600_000_000L
    val nowMillis = modifiedSeconds * 1000L + 30L * 24L * 60L * 60L * 1000L

    assertFalse(
      isVideoCountedAsNew(
        playbackState = state(lastPosition = 0, timeRemaining = 600),
        durationSeconds = 600,
        videoDateModifiedSeconds = modifiedSeconds,
        currentTimeMillis = nowMillis,
        newLabelDays = 14,
        watchedThreshold = 95,
        folderWatchedOverride = null,
        explicitlyMarkedUnwatched = false,
        explicitlyMarkedWatched = false,
      ),
    )
  }

  @Test
  fun explicitNewOverrideMarksAnOldUnwatchedFileNew() {
    val modifiedSeconds = 1_600_000_000L
    val nowMillis = modifiedSeconds * 1000L + 30L * 24L * 60L * 60L * 1000L

    assertTrue(
      isVideoCountedAsNew(
        playbackState = state(lastPosition = 0, timeRemaining = 600),
        durationSeconds = 600,
        videoDateModifiedSeconds = modifiedSeconds,
        currentTimeMillis = nowMillis,
        newLabelDays = 14,
        watchedThreshold = 95,
        folderWatchedOverride = null,
        explicitlyMarkedUnwatched = true,
        explicitlyMarkedWatched = false,
      ),
    )
  }

  @Test
  fun explicitNewMarkLastsOnlyUntilTheWatchedThreshold() {
    // The user's New mark holds while unwatched, but watching to the threshold removes it.
    assertTrue(
      isVideoCountedAsNew(
        playbackState = state(lastPosition = 0, timeRemaining = 600),
        durationSeconds = 600,
        videoDateModifiedSeconds = 1_600_000_000L,
        currentTimeMillis = 1_700_000_000_000L,
        newLabelDays = 14,
        watchedThreshold = 95,
        folderWatchedOverride = null,
        explicitlyMarkedUnwatched = true,
        explicitlyMarkedWatched = false,
      ),
    )
    assertFalse(
      isVideoCountedAsNew(
        playbackState = state(lastPosition = 570, timeRemaining = 30),
        durationSeconds = 600,
        videoDateModifiedSeconds = 1_600_000_000L,
        currentTimeMillis = 1_700_000_000_000L,
        newLabelDays = 0,
        watchedThreshold = 95,
        folderWatchedOverride = null,
        explicitlyMarkedUnwatched = true,
        explicitlyMarkedWatched = false,
      ),
    )
  }

  @Test
  fun folderMarkAppliesToNestedFoldersAndDeeperMarkWins() {
    val overrides =
      FolderWatchedOverrides.decode(
        FolderWatchedOverrides.encode(
          mapOf(
            "/storage/emulated/0/Movies" to true,
            "/storage/emulated/0/Movies/Season 2" to false,
          ),
        ),
      )

    assertEquals(true, FolderWatchedOverrides.resolve(overrides, "/storage/emulated/0/Movies"))
    assertEquals(true, FolderWatchedOverrides.resolve(overrides, "/storage/emulated/0/Movies/Season 1"))
    assertEquals(false, FolderWatchedOverrides.resolve(overrides, "/storage/emulated/0/Movies/Season 2/Ep 1"))
    assertEquals(false, FolderWatchedOverrides.resolve(overrides, "/storage/emulated/0/Movies/Season 2"))
    assertEquals(null, FolderWatchedOverrides.resolve(overrides, "/storage/emulated/0/Shows"))
    assertEquals(
      "/storage/emulated/0/Movies/Season 2",
      FolderWatchedOverrides.folderPathOf("/storage/emulated/0/Movies/Season 2/Ep 1.mkv"),
    )
  }

  @Test
  fun zeroAgeWindowKeepsUnwatchedFilesNewAndFolderUnwatchedOverrideApplies() {
    val oldDate = 1_600_000_000L
    val now = oldDate * 1000L + 30L * 24L * 60L * 60L * 1000L
    val playback = state(lastPosition = 0, timeRemaining = 600)

    assertTrue(
      isVideoCountedAsNew(playback, 600, oldDate, now, 0, 95, null, false, false),
    )
    assertTrue(
      isVideoCountedAsNew(playback, 600, oldDate, now, 14, 95, false, false, false),
    )
  }

  @Test
  fun lastPlayedMarkOnAWatchedVideoIsNotCountedNew() {
    val playback = state(lastPosition = 0, timeRemaining = 600)
    assertFalse(
      isVideoCountedAsNew(
        playbackState = playback,
        durationSeconds = 600,
        videoDateModifiedSeconds = 1_600_000_000L,
        currentTimeMillis = 1_700_000_000_000L,
        newLabelDays = 0,
        watchedThreshold = 95,
        folderWatchedOverride = null,
        explicitlyMarkedUnwatched = false,
        explicitlyMarkedWatched = false,
        explicitlyMarkedNotNew = true,
      ),
    )
  }

  @Test
  fun folderNewTagReachesUnwatchedChildrenAndYieldsOnceWatched() {
    // A folder marked NEW keeps its tag on children without their own mark, and a child that is
    // watched to the threshold drops out of the NEW count like any other video.
    val unwatchedRow = state(lastPosition = 0, timeRemaining = 600)
    val watchedRow = state(lastPosition = 570, timeRemaining = 30)
    assertTrue(
      isVideoCountedAsNew(unwatchedRow, 600, 1_600_000_000L, 1_700_000_000_000L, 14, 95, false, false, false),
    )
    assertFalse(
      isVideoCountedAsNew(watchedRow, 600, 1_600_000_000L, 1_700_000_000_000L, 14, 95, false, false, false),
    )
    assertFalse(
      isVideoCountedAsNew(unwatchedRow, 600, 1_600_000_000L, 1_700_000_000_000L, 14, 95, false, false, true),
    )
  }

  @Test
  fun noneKeepsTheVideoOutOfTheFolderNewCount() {
    // A folder marked NEW does not re-tag a child marked None, whether or not it was played.
    val unwatchedRow = state(lastPosition = 0, timeRemaining = 600)
    assertFalse(
      isVideoCountedAsNew(
        playbackState = unwatchedRow,
        durationSeconds = 600,
        videoDateModifiedSeconds = 1_600_000_000L,
        currentTimeMillis = 1_700_000_000_000L,
        newLabelDays = 14,
        watchedThreshold = 95,
        folderWatchedOverride = false,
        explicitlyMarkedUnwatched = false,
        explicitlyMarkedWatched = false,
        explicitlyMarkedNotNew = false,
        forgotten = true,
      ),
    )
  }

  private fun state(
    lastPosition: Int,
    timeRemaining: Int,
  ) = PlaybackStateEntity(
    mediaTitle = "local:test-video",
    lastPosition = lastPosition,
    playbackSpeed = 1.0,
    sid = -1,
    subDelay = 0,
    subSpeed = 1.0,
    aid = -1,
    audioDelay = 0,
    timeRemaining = timeRemaining,
    hasBeenWatched = false,
  )
}
