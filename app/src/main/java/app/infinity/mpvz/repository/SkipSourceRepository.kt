/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.repository

import app.infinity.mpvz.ui.player.ExtraSkipParsers
import app.infinity.mpvz.ui.player.SkipSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

class SkipSourceRepository(
  private val httpClient: OkHttpClient,
) {
  suspend fun fetchSponsorBlock(videoId: String): List<SkipSegment> =
    withContext(Dispatchers.IO) {
      val url =
        "https://sponsor.ajay.app/api/skipSegments?videoID=${java.net.URLEncoder.encode(videoId, "UTF-8")}&categories=" +
          "intro,outro,preview,endcards,credits,sponsor,selfpromo,interaction,music_offtopic,filler,poi_highlight,hook"
      val body = getText(url, "MpvInfinity/1.0") ?: return@withContext emptyList()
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
      emptyList()
    }

  private fun getText(url: String, token: String): String? =
    runCatching {
      val request =
        Request
          .Builder()
          .url(url)
          .header("Accept", "application/json")
          .header("User-Agent", "MpvInfinity/1.0")
          .header("X-Emby-Token", token)
          .header("Authorization", "MediaBrowser Token=\"$token\"")
          .build()
      httpClient.newCall(request).execute().use { response ->
        if (response.isSuccessful) response.body?.string() else null
      }
    }.getOrNull()
}
