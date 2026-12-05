/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */
package app.infinity.mpvz.preferences

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.room.Room
import app.infinity.mpvz.database.MpvInfinityDatabase
import app.infinity.mpvz.database.entities.RecentlyPlayedEntity
import app.infinity.mpvz.preferences.preference.AndroidPreferenceStore
import app.infinity.mpvz.repository.WatchDayMedia
import app.infinity.mpvz.repository.WatchDayStats
import app.infinity.mpvz.repository.WatchMediaStats
import app.infinity.mpvz.repository.WatchStatsRepository
import app.infinity.mpvz.repository.WatchStatsSnapshot
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Owner request: the settings backup must carry the profile tab's watch history and per-day stats. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SettingsBackupWatchDataTest {
  private val prefsName = "settings-backup-watch-data-test"
  private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
  private lateinit var context: Context
  private lateinit var database: MpvInfinityDatabase
  private lateinit var statsFile: File

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    database =
      Room.inMemoryDatabaseBuilder(context, MpvInfinityDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    statsFile = File(context.filesDir, "watch_stats.json")
    statsFile.delete()
  }

  @After
  fun tearDown() {
    database.close()
    statsFile.delete()
  }

  @Test
  fun backupRestoresWatchHistoryAndPerDayStatistics() =
    runBlocking {
      val today = LocalDate.now().toString()
      // Built before the stats file exists so its in-memory snapshot starts empty: only a disk
      // reload after import can make the restored per-day data visible without an app restart.
      val repository = WatchStatsRepository(context, json)
      assertEquals(0L, repository.snapshot().days[today] ?: 0L)

      database.recentlyPlayedDao().insert(
        RecentlyPlayedEntity(
          filePath = "/movies/A🎬.mkv",
          fileName = "A🎬.mkv",
          videoTitle = "A",
          duration = 1_200L,
          timestamp = 1_760_000_000_000L,
          playlistId = 7,
        ),
      )
      statsFile.writeText(
        json.encodeToString(
          WatchStatsSnapshot.serializer(),
          WatchStatsSnapshot(
            totalSeconds = 900L,
            sessions = 1L,
            videoSeconds = 900L,
            days = mapOf(today to 900L),
            dayDetails =
              mapOf(
                today to
                  WatchDayStats(
                    seconds = 900L,
                    sessions = 1L,
                    media = mapOf("v:a" to WatchDayMedia(title = "A", isAudio = false, seconds = 900L)),
                  ),
              ),
            media = mapOf("v:a" to WatchMediaStats(title = "A", isAudio = false, seconds = 900L)),
          ),
        ),
      )

      val manager =
        SettingsManager(
          context,
          AndroidPreferenceStore(context, context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)),
          database,
          repository,
        )
      val streamPrefs =
        context.getSharedPreferences("stream_watch_history", Context.MODE_PRIVATE)
      streamPrefs.edit().putString("items", "show-1").putStringSet("keys", setOf("k1", "k2")).apply()
      val progressPrefs =
        context.getSharedPreferences("stream_watch_progress", Context.MODE_PRIVATE)
      progressPrefs.edit().putFloat("https://example.com/v", 0.5f).apply()

      val backup = File(context.cacheDir, "settings-backup.xml")
      val uri = Uri.parse("content://test/settings-backup.xml")
      val resolver = shadowOf(context.contentResolver)
      resolver.registerOutputStreamSupplier(uri) { backup.outputStream() }

      val exported = manager.exportSettings(uri).getOrThrow()
      val xml = backup.readText()
      assertTrue("backup names the watch history block", xml.contains("<watchHistory>"))
      assertTrue("backup carries the watch stats day bucket", xml.contains(today))

      database.recentlyPlayedDao().clearAll()
      statsFile.delete()
      streamPrefs.edit().clear().commit()
      progressPrefs.edit().clear().commit()
      assertEquals(0L, repository.snapshot().days[today] ?: 0L)

      resolver.registerInputStreamSupplier(uri) { backup.inputStream() }
      manager.importSettings(uri).getOrThrow()

      val restored = database.recentlyPlayedDao().getAllRecentlyPlayed()
      assertEquals("watch history rows restored", 1, restored.size)
      assertEquals("emoji in the file path survives the backup", "/movies/A🎬.mkv", restored.single().filePath)
      assertEquals("restored rows are detached from installation-local playlists", null, restored.single().playlistId)
      assertEquals(
        "per-day watch time restored without an app restart",
        900L,
        repository.snapshot().days[today],
      )
      assertEquals(900L, repository.snapshot().totalSeconds)
      assertEquals(
        "tapped-day detail survives the backup (media watched that day)",
        900L,
        repository.snapshot().dayDetails[today]?.media?.get("v:a")?.seconds,
      )
      assertEquals(
        "streaming watch history restored",
        "show-1",
        streamPrefs.getString("items", null),
      )
      assertEquals(
        "streaming history keys restore as a StringSet",
        setOf("k1", "k2"),
        streamPrefs.getStringSet("keys", null),
      )
      assertEquals(
        "streaming playback progress restores as a float",
        0.5f,
        progressPrefs.getFloat("https://example.com/v", 0f),
      )
      assertTrue("export reported the watch data", exported.exportedKeys.any { it.startsWith("history:") })
    }

  @Test
  fun invalidWatchStatisticsInBackupKeepsTheCurrentSnapshot() =
    runBlocking {
      val today = LocalDate.now().toString()
      statsFile.writeText(
        json.encodeToString(
          WatchStatsSnapshot.serializer(),
          WatchStatsSnapshot(totalSeconds = 300L, days = mapOf(today to 300L)),
        ),
      )
      val repository = WatchStatsRepository(context, json)
      val manager =
        SettingsManager(
          context,
          AndroidPreferenceStore(context, context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)),
          database,
          repository,
        )

      val broken = File(context.cacheDir, "broken-backup.xml")
      broken.writeText(
        """
        <?xml version='1.0' encoding='utf-8' standalone='yes' ?>
        <Mpv∞Settings>
          <database>
            <watchStats>{"totalSeconds":"not-a-number"}</watchStats>
          </database>
        </Mpv∞Settings>
        """.trimIndent(),
      )
      val uri = Uri.parse("content://test/broken-backup.xml")
      shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { broken.inputStream() }

      val stats = manager.importSettings(uri).getOrThrow()

      assertEquals("invalid statistics are reported as a failure", 1, stats.failed)
      assertEquals("existing stats file is left untouched", 300L, repository.snapshot().days[today])
    }

  @Test
  fun recordingPrunesExpiredDayBuckets() =
    runBlocking {
      val today = LocalDate.now()
      val expired = today.minusDays(500).toString()
      statsFile.writeText(
        json.encodeToString(
          WatchStatsSnapshot.serializer(),
          WatchStatsSnapshot(
            totalSeconds = 60L,
            days = mapOf(expired to 60L),
            dayDetails = mapOf(expired to WatchDayStats(seconds = 60L)),
          ),
        ),
      )
      val repository = WatchStatsRepository(context, json)

      repository.record(title = "B", isAudio = false, seconds = 15L)

      assertEquals("expired day buckets are pruned", null, repository.snapshot().days[expired])
      assertEquals(15L, repository.snapshot().days[today.toString()])
    }
}
