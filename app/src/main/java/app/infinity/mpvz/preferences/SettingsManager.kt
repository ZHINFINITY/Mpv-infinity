/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.preferences

import android.content.Context
import android.net.Uri
import android.util.Xml
import androidx.room.withTransaction
import app.infinity.mpvz.BuildConfig
import app.infinity.mpvz.database.MpvInfinityDatabase
import app.infinity.mpvz.database.entities.RecentlyPlayedEntity
import app.infinity.mpvz.domain.network.NetworkConnection
import app.infinity.mpvz.domain.network.NetworkProtocol
import app.infinity.mpvz.preferences.preference.PreferenceStore
import app.infinity.mpvz.repository.WatchStatsRepository
import app.infinity.mpvz.repository.WatchStatsSnapshot
import app.infinity.mpvz.utils.history.WatchStatisticsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlSerializer
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SettingsManager(
  private val context: Context,
  private val preferenceStore: PreferenceStore,
  private val database: MpvInfinityDatabase,
  private val watchStatsRepository: WatchStatsRepository,
) {
  companion object {
    private const val TAG_ROOT = "Mpv∞Settings"
    private const val TAG_PREFERENCES = "preferences"
    private const val TAG_PREFERENCE = "preference"
    private const val TAG_DATABASE = "database"
    private const val TAG_NETWORK_CONNECTIONS = "networkConnections"
    private const val TAG_NETWORK_CONNECTION = "networkConnection"
    private const val TAG_WATCH_HISTORY = "watchHistory"
    private const val TAG_WATCH_HISTORY_ENTRY = "entry"
    private const val TAG_WATCH_STATS = "watchStats"
    private const val TAG_WATCH_STATISTICS = "watchStatistics"
    private const val TAG_STREAM_WATCH_DATA = "streamWatchData"
    private const val TAG_STREAM_WATCH_ENTRY = "watchEntry"

    private const val WATCH_STATS_FILE = "watch_stats.json"
    private const val WATCH_STATISTICS_PREFERENCES = "watch_statistics_snapshot"
    private const val STREAM_WATCH_HISTORY_PREFERENCES = "stream_watch_history"
    private const val STREAM_WATCH_PROGRESS_PREFERENCES = "stream_watch_progress"
    private const val WATCH_STATISTICS_INITIALIZED_KEY = "initialized"
    private const val WATCH_STATISTICS_COUNT_KEY = "count"
    private const val WATCH_STATISTICS_ITEM_KEYS_KEY = "item_key_digests"
    private const val WATCH_STATISTICS_ALIAS_KEYS_KEY = "alias_key_digests"

    private const val ATTR_KEY = "key"
    private const val ATTR_TYPE = "type"
    private const val ATTR_VALUE = "value"
    private const val ATTR_EXPORT_DATE = "exportDate"
    private const val ATTR_VERSION = "version"

    private const val TYPE_STRING = "string"
    private const val TYPE_INT = "int"
    private const val TYPE_LONG = "long"
    private const val TYPE_FLOAT = "float"
    private const val TYPE_BOOLEAN = "boolean"
    private const val TYPE_STRING_SET = "stringSet"
    private const val STRING_SET_SEPARATOR = "|||"
  }

  suspend fun exportSettings(outputUri: Uri): Result<ExportStats> =
    withContext(Dispatchers.IO) {
      try {
        context.contentResolver.openOutputStream(outputUri)?.use { outputStream ->
          val stats = writeSettingsToXml(outputStream)
          Result.success(stats)
        } ?: Result.failure(Exception("Failed to open output stream"))
      } catch (e: Exception) {
        Result.failure(e)
      }
    }

  suspend fun importSettings(inputUri: Uri): Result<ImportStats> =
    withContext(Dispatchers.IO) {
      try {
        context.contentResolver.openInputStream(inputUri)?.use { inputStream ->
          val stats = readSettingsFromXml(inputStream)
          Result.success(stats)
        } ?: Result.failure(Exception("Failed to open input stream"))
      } catch (e: Exception) {
        Result.failure(e)
      }
    }

  private suspend fun writeSettingsToXml(outputStream: OutputStream): ExportStats {
    val serializer: XmlSerializer = Xml.newSerializer()
    serializer.setOutput(outputStream, "UTF-8")
    serializer.startDocument("UTF-8", true)
    serializer.setFeature("http://xmlpull.org/v1/doc/features.html#indent-output", true)

    serializer.startTag(null, TAG_ROOT)
    serializer.attribute(
      null,
      ATTR_VERSION,
      BuildConfig.VERSION_NAME,
    )
    serializer.attribute(
      null,
      ATTR_EXPORT_DATE,
      SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date()),
    )

    var exportedCount = 0
    val exportedKeys = mutableListOf<String>()

    serializer.startTag(null, TAG_PREFERENCES)
    val allPreferences = preferenceStore.getAll()
    for ((key, value) in allPreferences) {
      if (key != BrowserPreferences.ONBOARDING_COMPLETED_KEY && value != null) {
        writePreference(serializer, key, value)
        exportedCount++
        exportedKeys.add("pref:$key")
      }
    }
    serializer.endTag(null, TAG_PREFERENCES)

    serializer.startTag(null, TAG_DATABASE)

    val networkConnections = database.networkConnectionDao().getAllConnectionsList()
    serializer.startTag(null, TAG_NETWORK_CONNECTIONS)
    networkConnections.forEach { connection ->
      writeNetworkConnection(serializer, connection)
      exportedCount++
      exportedKeys.add("network:${connection.name}")
    }
    serializer.endTag(null, TAG_NETWORK_CONNECTIONS)

    serializer.startTag(null, TAG_WATCH_HISTORY)
    database.recentlyPlayedDao().getAllRecentlyPlayed().forEach { entry ->
      writeRecentlyPlayed(serializer, entry)
      exportedCount++
      exportedKeys.add("history:${entry.filePath}")
    }
    serializer.endTag(null, TAG_WATCH_HISTORY)

    val watchStatsFile = File(context.filesDir, WATCH_STATS_FILE)
    if (watchStatsFile.exists()) {
      val watchStatsJson = runCatching { watchStatsFile.readText() }.getOrDefault("")
      if (watchStatsJson.isNotBlank()) {
        serializer.startTag(null, TAG_WATCH_STATS)
        serializer.text(watchStatsJson)
        serializer.endTag(null, TAG_WATCH_STATS)
        exportedCount++
        exportedKeys.add("watchStats")
      }
    }

    val watchStatistics =
      context.applicationContext
        .getSharedPreferences(WATCH_STATISTICS_PREFERENCES, Context.MODE_PRIVATE)
        .all
    if (watchStatistics[WATCH_STATISTICS_INITIALIZED_KEY] == true) {
      serializer.startTag(null, TAG_WATCH_STATISTICS)
      serializer.attribute(
        null,
        WATCH_STATISTICS_COUNT_KEY,
        (watchStatistics[WATCH_STATISTICS_COUNT_KEY] as? Int)?.toString() ?: "0",
      )
      serializer.attribute(
        null,
        WATCH_STATISTICS_ITEM_KEYS_KEY,
        sanitizeXmlValue(watchStatistics[WATCH_STATISTICS_ITEM_KEYS_KEY] as? String ?: ""),
      )
      serializer.attribute(
        null,
        WATCH_STATISTICS_ALIAS_KEYS_KEY,
        sanitizeXmlValue(watchStatistics[WATCH_STATISTICS_ALIAS_KEYS_KEY] as? String ?: ""),
      )
      serializer.endTag(null, TAG_WATCH_STATISTICS)
      exportedCount++
      exportedKeys.add("watchStatistics")
    }

    serializer.startTag(null, TAG_STREAM_WATCH_DATA)
    listOf(STREAM_WATCH_HISTORY_PREFERENCES, STREAM_WATCH_PROGRESS_PREFERENCES).forEach { name ->
      val values = context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE).all
      values.forEach { (key, value) ->
        serializer.startTag(null, TAG_STREAM_WATCH_ENTRY)
        serializer.attribute(null, "prefs", name)
        serializer.attribute(null, "key", sanitizeXmlValue(key))
        val (type, encoded) = encodePreferenceValue(value)
        serializer.attribute(null, "type", type)
        serializer.attribute(null, "value", sanitizeXmlValue(encoded))
        serializer.endTag(null, TAG_STREAM_WATCH_ENTRY)
        exportedCount++
        exportedKeys.add("$name:$key")
      }
    }
    serializer.endTag(null, TAG_STREAM_WATCH_DATA)

    serializer.endTag(null, TAG_DATABASE)

    serializer.endTag(null, TAG_ROOT)
    serializer.endDocument()
    serializer.flush()

    return ExportStats(
      totalExported = exportedCount,
      exportedKeys = exportedKeys,
    )
  }

  private fun sanitizeXmlValue(value: String): String {
    val builder = StringBuilder(value.length)
    var index = 0
    while (index < value.length) {
      val c = value[index]
      if (
        Character.isHighSurrogate(c) &&
          index + 1 < value.length &&
          Character.isLowSurrogate(value[index + 1])
      ) {
        // Keep valid supplementary characters (emoji in file names) as pairs.
        builder.append(c).append(value[index + 1])
        index += 2
        continue
      }
      if (c.code == 0x9 ||
        c.code == 0xA ||
        c.code == 0xD ||
        (c.code in 0x20..0xD7FF) ||
        (c.code in 0xE000..0xFFFD)
      ) {
        builder.append(c)
      }
      index++
    }
    return builder.toString()
  }

  private fun writePreference(
    serializer: XmlSerializer,
    key: String,
    value: Any,
  ) {
    serializer.startTag(null, TAG_PREFERENCE)
    serializer.attribute(null, ATTR_KEY, key)

    when (value) {
      is String -> {
        serializer.attribute(null, ATTR_TYPE, TYPE_STRING)
        serializer.attribute(null, ATTR_VALUE, sanitizeXmlValue(value))
      }
      is Int -> {
        serializer.attribute(null, ATTR_TYPE, TYPE_INT)
        serializer.attribute(null, ATTR_VALUE, value.toString())
      }
      is Long -> {
        serializer.attribute(null, ATTR_TYPE, TYPE_LONG)
        serializer.attribute(null, ATTR_VALUE, value.toString())
      }
      is Float -> {
        serializer.attribute(null, ATTR_TYPE, TYPE_FLOAT)
        serializer.attribute(null, ATTR_VALUE, value.toString())
      }
      is Boolean -> {
        serializer.attribute(null, ATTR_TYPE, TYPE_BOOLEAN)
        serializer.attribute(null, ATTR_VALUE, value.toString())
      }
      is Set<*> -> {
        @Suppress("UNCHECKED_CAST")
        val stringSet = value as? Set<String>
        if (stringSet != null) {
          serializer.attribute(null, ATTR_TYPE, TYPE_STRING_SET)
          val sanitizedSet = stringSet.map { sanitizeXmlValue(it) }
          serializer.attribute(null, ATTR_VALUE, sanitizedSet.joinToString(STRING_SET_SEPARATOR))
        }
      }
    }

    serializer.endTag(null, TAG_PREFERENCE)
  }

  private fun writeNetworkConnection(
    serializer: XmlSerializer,
    connection: NetworkConnection,
  ) {
    serializer.startTag(null, TAG_NETWORK_CONNECTION)
    serializer.attribute(null, "id", connection.id.toString())
    serializer.attribute(null, "name", sanitizeXmlValue(connection.name))
    serializer.attribute(null, "protocol", connection.protocol.name)
    serializer.attribute(null, "host", sanitizeXmlValue(connection.host))
    serializer.attribute(null, "port", connection.port.toString())
    serializer.attribute(null, "username", sanitizeXmlValue(connection.username))
    // Passwords are Android Keystore-bound ciphertext at rest. Exporting that envelope would both
    // expose credential material and create an unusable backup on another installation. Deliberately
    // omit it; non-anonymous imports stay disconnected until the user enters a password again.
    serializer.attribute(null, "path", sanitizeXmlValue(connection.path))
    serializer.attribute(null, "isAnonymous", connection.isAnonymous.toString())
    serializer.attribute(null, "lastConnected", connection.lastConnected.toString())
    serializer.attribute(null, "autoConnect", connection.autoConnect.toString())
    serializer.attribute(null, "useHttps", connection.useHttps.toString())
    serializer.attribute(null, "sftpHostKeyFingerprint", sanitizeXmlValue(connection.sftpHostKeyFingerprint))
    serializer.endTag(null, TAG_NETWORK_CONNECTION)
  }

  private fun writeRecentlyPlayed(
    serializer: XmlSerializer,
    entry: RecentlyPlayedEntity,
  ) {
    serializer.startTag(null, TAG_WATCH_HISTORY_ENTRY)
    serializer.attribute(null, "filePath", sanitizeXmlValue(entry.filePath))
    serializer.attribute(null, "fileName", sanitizeXmlValue(entry.fileName))
    serializer.attribute(null, "videoTitle", sanitizeXmlValue(entry.videoTitle ?: ""))
    serializer.attribute(null, "duration", entry.duration.toString())
    serializer.attribute(null, "fileSize", entry.fileSize.toString())
    serializer.attribute(null, "width", entry.width.toString())
    serializer.attribute(null, "height", entry.height.toString())
    serializer.attribute(null, "timestamp", entry.timestamp.toString())
    serializer.attribute(null, "launchSource", sanitizeXmlValue(entry.launchSource ?: ""))
    serializer.attribute(null, "playlistId", entry.playlistId?.toString() ?: "")
    serializer.endTag(null, TAG_WATCH_HISTORY_ENTRY)
  }

  private suspend fun readSettingsFromXml(inputStream: InputStream): ImportStats {
    val parser: XmlPullParser = Xml.newPullParser()
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
    parser.setInput(inputStream, "UTF-8")

    val stats = ImportStats()
    var eventType = parser.eventType

    val networkConnections = mutableListOf<NetworkConnection>()
    val recentlyPlayed = mutableListOf<RecentlyPlayedEntity>()
    var watchStatsJson: String? = null
    var restoredWatchStatistics: WatchStatisticsBackup? = null
    val streamWatchData = mutableListOf<StreamWatchEntry>()

    while (eventType != XmlPullParser.END_DOCUMENT) {
      when (eventType) {
        XmlPullParser.START_TAG -> {
          when (parser.name) {
            TAG_ROOT -> {
              val version = parser.getAttributeValue(null, ATTR_VERSION)
              stats.version = version ?: "unknown"
            }
            TAG_PREFERENCE -> {
              if (parser.getAttributeValue(null, ATTR_KEY) != BrowserPreferences.ONBOARDING_COMPLETED_KEY) {
                try {
                  readPreference(parser)
                  stats.imported++
                } catch (e: Exception) {
                  stats.failed++
                  stats.errors.add("Failed to import preference: ${e.message}")
                }
              }
            }
            TAG_NETWORK_CONNECTION -> {
              try {
                networkConnections.add(readNetworkConnection(parser))
                stats.imported++
              } catch (e: Exception) {
                stats.failed++
                stats.errors.add("Failed to import network connection: ${e.message}")
              }
            }
            TAG_WATCH_HISTORY_ENTRY -> {
              try {
                readRecentlyPlayed(parser)?.let {
                  recentlyPlayed.add(it)
                  stats.imported++
                }
              } catch (e: Exception) {
                stats.failed++
                stats.errors.add("Failed to import watch history entry: ${e.message}")
              }
            }
            TAG_WATCH_STATS -> {
              watchStatsJson = parser.nextText()
            }
            TAG_WATCH_STATISTICS -> {
              restoredWatchStatistics =
                WatchStatisticsBackup(
                  count = parser.getAttributeValue(null, WATCH_STATISTICS_COUNT_KEY)?.toIntOrNull() ?: 0,
                  itemKeys = parser.getAttributeValue(null, WATCH_STATISTICS_ITEM_KEYS_KEY).orEmpty(),
                  aliasKeys = parser.getAttributeValue(null, WATCH_STATISTICS_ALIAS_KEYS_KEY).orEmpty(),
                )
            }
            TAG_STREAM_WATCH_ENTRY -> {
              val prefs = parser.getAttributeValue(null, "prefs")
              val key = parser.getAttributeValue(null, "key")
              if (prefs != null && key != null) {
                streamWatchData.add(
                  StreamWatchEntry(
                    prefs = prefs,
                    key = key,
                    type = parser.getAttributeValue(null, "type").orEmpty(),
                    value = parser.getAttributeValue(null, "value").orEmpty(),
                  ),
                )
              }
            }
          }
        }
      }
      eventType = parser.next()
    }

    // Insert all database data
    try {
      if (networkConnections.isNotEmpty()) {
        database.networkConnectionDao().insertAll(networkConnections)
      }
    } catch (e: Exception) {
      stats.failed++
      stats.errors.add("Failed to insert database data: ${e.message}")
    }

    if (recentlyPlayed.isNotEmpty()) {
      try {
        database.withTransaction {
          recentlyPlayed.forEach { entry ->
            database.recentlyPlayedDao().deleteExistingEntriesForFile(entry.filePath)
          }
          database.recentlyPlayedDao().insertAll(recentlyPlayed)
        }
      } catch (e: Exception) {
        stats.failed++
        stats.errors.add("Failed to restore watch history: ${e.message}")
      }
    }

    watchStatsJson?.takeIf { it.isNotBlank() }?.let { json ->
      val decoded =
        runCatching {
          Json {
            isLenient = true
            ignoreUnknownKeys = true
          }.decodeFromString<WatchStatsSnapshot>(json)
        }.getOrNull()
      if (decoded == null) {
        stats.failed++
        stats.errors.add("Failed to restore watch statistics: invalid statistics in backup")
      } else {
        try {
          val target = File(context.filesDir, WATCH_STATS_FILE)
          val temp = File(target.parentFile, "${target.name}.tmp")
          temp.writeText(json)
          runCatching {
              java.nio.file.Files.move(
                temp.toPath(),
                target.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE,
              )
            }
            .recoverCatching {
              java.nio.file.Files.move(
                temp.toPath(),
                target.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
              )
            }
            .getOrThrow()
          watchStatsRepository.reloadFromDisk()
          stats.imported++
        } catch (e: Exception) {
          stats.failed++
          stats.errors.add("Failed to restore watch statistics: ${e.message}")
        }
      }
    }

    streamWatchData.groupBy { it.prefs }.forEach { (prefsName, entries) ->
      try {
        val editor =
          context.applicationContext
            .getSharedPreferences(prefsName, Context.MODE_PRIVATE)
            .edit()
        entries.forEach { putPreferenceValue(editor, it) }
        editor.apply()
        stats.imported += entries.size
      } catch (e: Exception) {
        stats.failed++
        stats.errors.add("Failed to restore watch history ($prefsName): ${e.message}")
      }
    }

    restoredWatchStatistics?.let { backup ->
      try {
        WatchStatisticsStore.restoreSnapshot(
          context,
          count = backup.count,
          itemKeys = backup.itemKeys,
          aliasKeys = backup.aliasKeys,
        )
        stats.imported++
      } catch (e: Exception) {
        stats.failed++
        stats.errors.add("Failed to restore watch statistics snapshot: ${e.message}")
      }
    }

    return stats
  }

  private data class WatchStatisticsBackup(
    val count: Int,
    val itemKeys: String,
    val aliasKeys: String,
  )

  private data class StreamWatchEntry(
    val prefs: String,
    val key: String,
    val type: String,
    val value: String,
  )

  private fun encodePreferenceValue(value: Any?): Pair<String, String> =
    when (value) {
      null -> "string" to ""
      is Set<*> ->
        "stringSet" to
          value.joinToString(",") { android.util.Base64.encodeToString(it.toString().toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP) }
      is Int -> "int" to value.toString()
      is Long -> "long" to value.toString()
      is Float -> "float" to value.toString()
      is Boolean -> "boolean" to value.toString()
      else -> "string" to value.toString()
    }

  private fun putPreferenceValue(
    editor: android.content.SharedPreferences.Editor,
    entry: StreamWatchEntry,
  ) {
    when (entry.type) {
      "stringSet" ->
        editor.putStringSet(
          entry.key,
          entry.value
            .split(",")
            .filter { it.isNotEmpty() }
            .map { String(android.util.Base64.decode(it, android.util.Base64.NO_WRAP), Charsets.UTF_8) }
            .toSet(),
        )
      "int" -> editor.putInt(entry.key, entry.value.toIntOrNull() ?: 0)
      "long" -> editor.putLong(entry.key, entry.value.toLongOrNull() ?: 0L)
      "float" -> editor.putFloat(entry.key, entry.value.toFloatOrNull() ?: 0f)
      "boolean" -> editor.putBoolean(entry.key, entry.value.toBoolean())
      else -> editor.putString(entry.key, entry.value)
    }
  }

  private fun readRecentlyPlayed(parser: XmlPullParser): RecentlyPlayedEntity? {
    val filePath = parser.getAttributeValue(null, "filePath")?.takeIf { it.isNotBlank() } ?: return null
    return RecentlyPlayedEntity(
      filePath = filePath,
      fileName = parser.getAttributeValue(null, "fileName").orEmpty(),
      videoTitle = parser.getAttributeValue(null, "videoTitle")?.takeIf { it.isNotBlank() },
      duration = parser.getAttributeValue(null, "duration")?.toLongOrNull() ?: 0L,
      fileSize = parser.getAttributeValue(null, "fileSize")?.toLongOrNull() ?: 0L,
      width = parser.getAttributeValue(null, "width")?.toIntOrNull() ?: 0,
      height = parser.getAttributeValue(null, "height")?.toIntOrNull() ?: 0,
      timestamp = parser.getAttributeValue(null, "timestamp")?.toLongOrNull() ?: 0L,
      launchSource = parser.getAttributeValue(null, "launchSource")?.takeIf { it.isNotBlank() },
      // Playlist IDs are installation-local; the backup does not carry the playlists, so a
      // restored row is detached rather than attached to an unrelated playlist with the same ID.
      playlistId = null,
    )
  }

  private fun readPreference(parser: XmlPullParser) {
    val key = parser.getAttributeValue(null, ATTR_KEY) ?: return
    val type = parser.getAttributeValue(null, ATTR_TYPE) ?: return
    val valueStr = parser.getAttributeValue(null, ATTR_VALUE) ?: return

    // Get the SharedPreferences editor from the Android context
    val sharedPrefs =
      androidx.preference.PreferenceManager.getDefaultSharedPreferences(context)
    val editor = sharedPrefs.edit()

    when (type) {
      TYPE_STRING -> editor.putString(key, valueStr)
      TYPE_INT -> editor.putInt(key, valueStr.toIntOrNull() ?: 0)
      TYPE_LONG -> editor.putLong(key, valueStr.toLongOrNull() ?: 0L)
      TYPE_FLOAT -> editor.putFloat(key, valueStr.toFloatOrNull() ?: 0f)
      TYPE_BOOLEAN -> editor.putBoolean(key, valueStr.toBoolean())
      TYPE_STRING_SET -> {
        val stringSet =
          if (valueStr.isEmpty()) {
            emptySet()
          } else {
            valueStr.split(STRING_SET_SEPARATOR).toSet()
          }
        editor.putStringSet(key, stringSet)
      }
    }

    editor.apply()
  }

  private fun readNetworkConnection(parser: XmlPullParser): NetworkConnection =
    NetworkConnection(
      id = 0, // Will be auto-generated
      name = parser.getAttributeValue(null, "name") ?: "",
      protocol =
        NetworkProtocol.valueOf(
          parser.getAttributeValue(null, "protocol") ?: "SMB",
        ),
      host = parser.getAttributeValue(null, "host") ?: "",
      port = parser.getAttributeValue(null, "port")?.toIntOrNull() ?: 445,
      username = parser.getAttributeValue(null, "username") ?: "",
      // Never restore credentials from settings XML, including legacy exports that contained
      // plaintext passwords or device-bound encrypted envelopes.
      password = "",
      path = parser.getAttributeValue(null, "path") ?: "/",
      isAnonymous = parser.getAttributeValue(null, "isAnonymous")?.toBoolean() ?: false,
      lastConnected = parser.getAttributeValue(null, "lastConnected")?.toLongOrNull() ?: 0L,
      // Avoid repeated authentication attempts before credentials have been re-entered.
      autoConnect = false,
      useHttps = parser.getAttributeValue(null, "useHttps")?.toBoolean() ?: false,
      sftpHostKeyFingerprint = parser.getAttributeValue(null, "sftpHostKeyFingerprint") ?: "",
    )

  fun getDefaultExportFilename(): String {
    val dateFormat = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault())
    return "Mpv∞_settings_${dateFormat.format(Date())}.xml"
  }

  data class ImportStats(
    var imported: Int = 0,
    var failed: Int = 0,
    var version: String = "unknown",
    val errors: MutableList<String> = mutableListOf(),
  )

  data class ExportStats(
    val totalExported: Int,
    val exportedKeys: List<String>,
  )
}
