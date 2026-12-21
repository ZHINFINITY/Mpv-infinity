package app.infinity.mpvz.utils.history

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchHistoryClearerTest {
  @Test
  fun backfillsThenClearsMediaHistory() = runBlocking {
    val events = mutableListOf<String>()
    var mediaHistoryCleared = false

    clearWatchHistory(
      backfillWatchStatistics = { events += "backfill" },
      clearMediaHistory = { events += "media"; mediaHistoryCleared = true },
    )

    assertEquals(listOf("backfill", "media"), events)
    assertTrue(mediaHistoryCleared)
  }

  @Test
  fun doesNotClearSourceRowsWhenStatisticsBackfillFails() = runBlocking {
    val failure = IllegalStateException("statistics persistence failed")
    var mediaCleared = false

    val thrown = runCatching {
      clearWatchHistory(
        backfillWatchStatistics = { throw failure },
        clearMediaHistory = { mediaCleared = true },
      )
    }.exceptionOrNull()

    assertSame(failure, thrown)
    assertFalse(mediaCleared)
  }

  @Test
  fun propagatesMediaHistoryClearFailure() = runBlocking {
    val failure = IllegalStateException("media history clear failed")

    val thrown = runCatching {
      clearWatchHistory(
        backfillWatchStatistics = {},
        clearMediaHistory = { throw failure },
      )
    }.exceptionOrNull()

    assertSame(failure, thrown)
  }
}
