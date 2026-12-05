package app.infinity.mpvz.repository

import android.content.Context
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class WatchMediaStats(
  val title: String,
  val isAudio: Boolean,
  val seconds: Long,
  val artworkUri: String? = null,
  val sourceUri: String? = null,
)

@Serializable
data class WatchDayMedia(
  val title: String = "",
  val isAudio: Boolean = false,
  val seconds: Long = 0L,
)

@Serializable
data class WatchDayStats(
  val seconds: Long = 0L,
  val sessions: Long = 0L,
  val media: Map<String, WatchDayMedia> = emptyMap(),
)

@Serializable
data class WatchStatsSnapshot(
  val totalSeconds: Long = 0L,
  val sessions: Long = 0L,
  val videoSeconds: Long = 0L,
  val audioSeconds: Long = 0L,
  val days: Map<String, Long> = emptyMap(),
  val dayDetails: Map<String, WatchDayStats> = emptyMap(),
  val media: Map<String, WatchMediaStats> = emptyMap(),
)

/**
 * File-backed watch-time statistics, shared by the profile watch-stats screen.
 * Playback sessions call [record] when a media item finishes a segment; the
 * screen reads [snapshot] reactively via [revision].
 */
class WatchStatsRepository(
  context: Context,
  private val json: Json,
) {
  private val file = File(context.filesDir, "watch_stats.json")
  private val mutex = Mutex()
  private val state = MutableStateFlow(load())

  private val revisionFlow = MutableStateFlow(0L)
  val revision: StateFlow<Long> = revisionFlow.asStateFlow()

  fun snapshot(): WatchStatsSnapshot = state.value

  suspend fun record(
    title: String,
    isAudio: Boolean,
    seconds: Long,
    artworkUri: String? = null,
    sourceUri: String? = null,
    countsAsSession: Boolean = true,
  ) {
    if (seconds <= 0L || title.isBlank()) return
    mutex.withLock {
      val current = state.value
      val key = "${if (isAudio) "a" else "v"}:${title.lowercase()}"
      val media = current.media[key]
      val today = java.time.LocalDate.now()
      val todayKey = today.toString()
      val day = current.dayDetails[todayKey]
      val dayMedia = day?.media?.get(key)
      val updatedDays = mergeDay(current.days, todayKey, seconds)
      val updatedDayDetails =
        mergeDayDetails(
          current.dayDetails,
          todayKey,
          key,
          WatchDayMedia(
            title = title,
            isAudio = isAudio,
            seconds = (dayMedia?.seconds ?: 0L) + seconds,
          ),
          seconds = seconds,
          countsAsSession = countsAsSession,
        ).let { pruneDays(it, today) }
      val updated =
        current.copy(
          totalSeconds = current.totalSeconds + seconds,
          sessions = if (countsAsSession) current.sessions + 1 else current.sessions,
          videoSeconds = if (isAudio) current.videoSeconds else current.videoSeconds + seconds,
          audioSeconds = if (isAudio) current.audioSeconds + seconds else current.audioSeconds,
          days = pruneDays(updatedDays, today),
          dayDetails = updatedDayDetails,
          media =
            current.media +
              (
                key to
                  WatchMediaStats(
                    title = title,
                    isAudio = isAudio,
                    seconds = (media?.seconds ?: 0L) + seconds,
                    artworkUri = artworkUri ?: media?.artworkUri,
                    sourceUri = sourceUri ?: media?.sourceUri,
                  )
              ),
        )
      state.value = updated
      persist(updated)
      revisionFlow.value += 1L
    }
  }

  suspend fun clear() {
    mutex.withLock {
      state.value = WatchStatsSnapshot()
      persist(state.value)
      revisionFlow.value += 1L
    }
  }

  private fun mergeDay(days: Map<String, Long>, today: String, seconds: Long): Map<String, Long> =
    days + (today to ((days[today] ?: 0L) + seconds))

  private fun mergeDayDetails(
    dayDetails: Map<String, WatchDayStats>,
    today: String,
    key: String,
    media: WatchDayMedia,
    seconds: Long,
    countsAsSession: Boolean,
  ): Map<String, WatchDayStats> {
    val day = dayDetails[today] ?: WatchDayStats()
    val updatedDay =
      day.copy(
        seconds = day.seconds + seconds,
        sessions = if (countsAsSession) day.sessions + 1 else day.sessions,
        media = day.media + (key to media),
      )
    return dayDetails + (today to updatedDay)
  }

  /** Keeps the day buckets bounded so the stats file cannot grow without limit. */
  private fun <T> pruneDays(days: Map<String, T>, today: java.time.LocalDate): Map<String, T> {
    if (days.size <= MAX_RETAINED_DAYS) return days
    val oldestKept = today.minusDays((MAX_RETAINED_DAYS - 1).toLong()).toString()
    return days.filterKeys { it >= oldestKept }
  }

  private fun load(): WatchStatsSnapshot =
    runCatching {
      if (file.exists()) json.decodeFromString<WatchStatsSnapshot>(file.readText())
      else WatchStatsSnapshot()
    }.getOrDefault(WatchStatsSnapshot())

  /** Reloads the snapshot from disk, e.g. after settings backup import replaced the file. */
  suspend fun reloadFromDisk() {
    mutex.withLock {
      state.value = load()
      revisionFlow.value += 1L
    }
  }

  private suspend fun persist(snapshot: WatchStatsSnapshot) {
    withContext(Dispatchers.IO) {
      runCatching {
        val encoded = json.encodeToString(snapshot)
        // Write to a temp file and rename so a kill mid-write cannot truncate the history.
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(encoded)
        if (!temp.renameTo(file)) {
          file.writeText(encoded)
          temp.delete()
        }
      }
    }
  }

  private companion object {
    const val MAX_RETAINED_DAYS = 400
  }
}
