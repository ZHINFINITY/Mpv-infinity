/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.repository

import app.infinity.mpvz.ui.player.ExtraSkipParsers
import app.infinity.mpvz.ui.player.JellyfinSkipTarget
import app.infinity.mpvz.ui.player.SkipSegment
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

class SkipSourceRepository(
  httpClient: OkHttpClient,
) {
  // Authenticated marker requests must not follow redirects blindly; redirects are handled
  // manually below and only followed within the original origin so tokens never leak.
  private val httpClient = httpClient.newBuilder().followRedirects(false).followSslRedirects(false).build()

  suspend fun fetchSponsorBlock(videoId: String): List<SkipSegment> =
    withContext(Dispatchers.IO) {
      val categories =
        URLEncoder.encode(
          """["intro","outro","preview","endcards","credits","sponsor","selfpromo","interaction","music_offtopic","filler","poi_highlight","hook"]""",
          "UTF-8",
        )
      val url = "https://sponsor.ajay.app/api/skipSegments?videoID=${URLEncoder.encode(videoId, "UTF-8")}&categories=$categories"
      val body = getText(url, token = null) ?: return@withContext emptyList()
      if (body.trimStart().startsWith("{")) emptyList() else ExtraSkipParsers.parseSponsorBlock(body)
    }

  suspend fun fetchJellyfinIntroSkipper(streamUrl: String): List<SkipSegment> =
    withContext(Dispatchers.IO) {
      val target = ExtraSkipParsers.jellyfinSkipTarget(streamUrl) ?: return@withContext emptyList()
      val candidates =
        listOf(
          "${target.baseUrl}/Episode/${target.itemId}/IntroSkipper",
          "${target.baseUrl}/Episode/${target.itemId}/IntroTimestamps",
          "${target.baseUrl}/Episodes/${target.itemId}/IntroSkipper",
        )
      for (url in candidates) {
        val body = getText(url, target.token) ?: continue
        val segments = ExtraSkipParsers.parseIntroSkipper(body)
        if (segments.isNotEmpty()) return@withContext segments
      }
      // No segments here: the caller falls back to fetchJellyfinChapters and the local
      // chapter-derived intro/outro heuristic (works without the Intro Skipper plugin).
      emptyList()
    }

  /** Chapter name/start pairs from the item response (works without the Intro Skipper plugin). */
  suspend fun fetchJellyfinChapters(target: JellyfinSkipTarget): List<Pair<String, Double>> =
    withContext(Dispatchers.IO) {
      val url =
        "${target.baseUrl}/Items/${target.itemId}?Fields=Chapters&api_key=${URLEncoder.encode(target.token, "UTF-8")}"
      val body = getText(url, target.token) ?: return@withContext emptyList()
      runCatching {
        val root = Json.parseToJsonElement(body) as? JsonObject ?: return@withContext emptyList()
        val chapters = root["Chapters"] as? JsonArray ?: return@withContext emptyList()
        chapters.mapNotNull { entry ->
          val map = entry as? JsonObject ?: return@mapNotNull null
          val name = (map["Name"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
          val ticks = (map["StartPositionTicks"] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
          name to ticks / 10_000_000.0
        }
      }.getOrDefault(emptyList())
    }

  private fun getText(url: String, token: String?): String? {
    var current = url.toHttpUrlOrNull() ?: return null
    val origin = current.scheme to current.host to current.port
    var hops = 0
    while (hops <= MAX_REDIRECTS) {
      val request =
        Request
          .Builder()
          .url(current)
          .header("Accept", "application/json")
          .header("User-Agent", "MpvInfinity/1.0")
          .apply {
            if (token != null) {
              header("X-Emby-Token", token)
              header("Authorization", "MediaBrowser Token=\"$token\"")
            }
          }
          .build()
      val result =
        runCatching {
          httpClient.newCall(request).execute().use { response ->
            val code = response.code
            if (code in 300..399) {
              val location = response.header("Location")
              val next = location?.let { current.resolve(it) }
              next to null
            } else if (response.isSuccessful) {
              null to response.body?.string()
            } else {
              null to null
            }
          }
        }.getOrNull() ?: return null
      result.second?.let { return it }
      val next = result.first ?: return null
      val nextOrigin = next.scheme to next.host to next.port
      if (nextOrigin != origin) return null
      current = next
      hops++
    }
    return null
  }

  private companion object {
    const val MAX_REDIRECTS = 3
  }
}
