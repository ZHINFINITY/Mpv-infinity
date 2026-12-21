/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.utils.media

import android.net.Uri
import android.util.Log
import app.infinity.mpvz.data.jellyfin.JellyfinClient.Companion.addJellyfinHeaders
import app.infinity.mpvz.network.SharedHttpClient
import app.infinity.mpvz.network.awaitResponseRetrying
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

class JellyfinSessionReporter(
  private val baseUrl: String,
  private val itemId: String,
  private val apiKey: String,
  private val playSessionId: String?,
  private val mediaSourceId: String?,
  private val coroutineScope: CoroutineScope,
  private val httpClient: OkHttpClient = defaultHttpClient,
  private val playMethod: String = "DirectPlay",
) {
  companion object {
    private const val TAG = "JellyfinSessionReporter"

    // Ticks per millisecond in Jellyfin (1 tick = 100 nanoseconds = 10,000 ticks per millisecond)
    private const val TICKS_PER_MILLISECOND = 10000L
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json {
      encodeDefaults = true
      explicitNulls = false
    }

    private val defaultHttpClient by lazy {
      SharedHttpClient.derive {
        connectTimeout(5, TimeUnit.SECONDS)
        readTimeout(5, TimeUnit.SECONDS)
      }
    }

    fun create(
      url: String,
      coroutineScope: CoroutineScope,
      httpClient: OkHttpClient? = null,
    ): JellyfinSessionReporter? {
      try {
        val uri = Uri.parse(url)
        val pathSegments = uri.pathSegments
        val mediaIndex = pathSegments.indexOfFirst {
          it.equals("Videos", ignoreCase = true) ||
            it.equals("Audio", ignoreCase = true) ||
            it.equals("Items", ignoreCase = true)
        }
        if (mediaIndex == -1 || mediaIndex + 1 >= pathSegments.size) {
          return null
        }
        val itemId = pathSegments[mediaIndex + 1]
        val apiKey = uri.getQueryParameter("api_key") ?: uri.getQueryParameter("ApiKey") ?: return null
        val playSessionId = uri.getQueryParameter("playSessionId") ?: uri.getQueryParameter("PlaySessionId")
        val mediaSourceId = uri.getQueryParameter("mediaSourceId") ?: uri.getQueryParameter("MediaSourceId")

        val scheme = uri.scheme ?: "http"
        val authority = uri.encodedAuthority ?: return null
        val subPathSegments = pathSegments.subList(0, mediaIndex)
        val baseUrl =
          if (subPathSegments.isEmpty()) {
            "$scheme://$authority"
          } else {
            "$scheme://$authority/" + subPathSegments.joinToString("/")
          }

        val isStatic = uri.getQueryParameter("static")?.equals("true", ignoreCase = true) == true
        val lowerPath = uri.path.orEmpty().lowercase()
        val resolvedPlayMethod =
          when {
            isStatic -> "DirectPlay"
            lowerPath.endsWith(".m3u8") || uri.getQueryParameter("TranscodingProtocol") != null -> "Transcode"
            else -> "DirectStream"
          }
        Log.d(
          TAG,
          "Created JellyfinSessionReporter: baseUrl=$baseUrl, itemId=$itemId, playSessionId=$playSessionId, mediaSourceId=$mediaSourceId, playMethod=$resolvedPlayMethod",
        )
        return JellyfinSessionReporter(
          baseUrl = baseUrl,
          itemId = itemId,
          apiKey = apiKey,
          playSessionId = playSessionId,
          mediaSourceId = mediaSourceId,
          coroutineScope = coroutineScope,
          httpClient = httpClient ?: defaultHttpClient,
          playMethod = resolvedPlayMethod,
        )
      } catch (e: Exception) {
        Log.e(TAG, "Failed to parse Jellyfin URL: ${e.message}")
        return null
      }
    }
  }

  private data class PendingProgress(
    val positionMs: Long,
    val isPaused: Boolean,
  )

  private val reportMutex = Mutex()
  private val progressLock = Any()
  private var pendingProgress: PendingProgress? = null
  private var progressDrainRunning = false
  @Volatile private var stopped = false

  @Serializable
  private data class PlaybackStartInfo(
    val ItemId: String,
    val PlaySessionId: String? = null,
    val MediaSourceId: String? = null,
    val PositionTicks: Long? = null,
    val PlayMethod: String = "DirectPlay",
    val CanSeek: Boolean = true,
    val IsPaused: Boolean = false,
    val IsMuted: Boolean = false,
  )

  @Serializable
  private data class PlaybackProgressInfo(
    val ItemId: String,
    val PlaySessionId: String? = null,
    val MediaSourceId: String? = null,
    val PositionTicks: Long? = null,
    val PlayMethod: String = "DirectPlay",
    val CanSeek: Boolean = true,
    val IsPaused: Boolean = false,
    val IsMuted: Boolean = false,
  )

  @Serializable
  private data class PlaybackStopInfo(
    val ItemId: String,
    val PlaySessionId: String? = null,
    val MediaSourceId: String? = null,
    val PositionTicks: Long? = null,
  )

  fun reportPlaybackStart(positionMs: Long) {
    stopped = false
    coroutineScope.launch(Dispatchers.IO) {
      val urlString = "$baseUrl/Sessions/Playing"
      val info =
        PlaybackStartInfo(
          ItemId = itemId,
          PlaySessionId = playSessionId,
          MediaSourceId = mediaSourceId,
          PositionTicks = positionMs.coerceAtLeast(0L) * TICKS_PER_MILLISECOND,
          PlayMethod = playMethod,
        )
      val jsonBody = json.encodeToString(info)
      reportMutex.withLock {
        if (!stopped) sendPostRequest(urlString, jsonBody)
      }
    }
  }

  fun reportPlaybackProgress(
    positionMs: Long,
    isPaused: Boolean,
  ) {
    val shouldStartDrain =
      synchronized(progressLock) {
        if (stopped) return
        pendingProgress = PendingProgress(positionMs.coerceAtLeast(0L), isPaused)
        if (progressDrainRunning) {
          false
        } else {
          progressDrainRunning = true
          true
        }
      }
    if (!shouldStartDrain) return

    coroutineScope.launch(Dispatchers.IO) {
      val urlString = "$baseUrl/Sessions/Playing/Progress"
      while (true) {
        val next =
          synchronized(progressLock) {
            if (stopped) {
              pendingProgress = null
              progressDrainRunning = false
              return@launch
            }
            val current = pendingProgress
            if (current == null) {
              progressDrainRunning = false
              return@launch
            }
            pendingProgress = null
            current
          }
        val info =
          PlaybackProgressInfo(
            ItemId = itemId,
            PlaySessionId = playSessionId,
            MediaSourceId = mediaSourceId,
            PositionTicks = next.positionMs * TICKS_PER_MILLISECOND,
            PlayMethod = playMethod,
            IsPaused = next.isPaused,
          )
        val jsonBody = json.encodeToString(info)
        reportMutex.withLock {
          if (!stopped) sendPostRequest(urlString, jsonBody)
        }
      }
    }
  }

  fun reportPlaybackStop(positionMs: Long) {
    synchronized(progressLock) {
      stopped = true
      pendingProgress = null
    }
    coroutineScope.launch(Dispatchers.IO) {
      val urlString = "$baseUrl/Sessions/Playing/Stopped"
      val info =
        PlaybackStopInfo(
          ItemId = itemId,
          PlaySessionId = playSessionId,
          MediaSourceId = mediaSourceId,
          PositionTicks = positionMs.coerceAtLeast(0L) * TICKS_PER_MILLISECOND,
        )
      val jsonBody = json.encodeToString(info)
      reportMutex.withLock {
        sendPostRequest(urlString, jsonBody)
      }
    }
  }

  private suspend fun sendPostRequest(
    urlString: String,
    jsonBody: String,
  ) {
    try {
      val request =
        Request.Builder()
          .url(urlString)
          .header("Content-Type", "application/json")
          .addJellyfinHeaders(apiKey)
          .header("User-Agent", "MpvInfinity/1.0")
          .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
          .build()

      httpClient.newCall(request).awaitResponseRetrying().use { response ->
        if (response.isSuccessful) {
          Log.d(TAG, "Successfully reported status to Jellyfin: $urlString")
        } else {
          Log.e(TAG, "Failed to report status to Jellyfin: $urlString, response code: ${response.code}")
        }
      }
    } catch (cancellation: CancellationException) {
      throw cancellation
    } catch (e: Exception) {
      // Exception text from OkHttp header validation can echo the auth header/token.
      Log.e(TAG, "Error sending playback report to Jellyfin (${e.javaClass.simpleName})")
    }
  }
}
