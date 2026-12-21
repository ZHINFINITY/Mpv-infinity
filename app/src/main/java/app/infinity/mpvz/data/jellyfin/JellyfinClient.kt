/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.data.jellyfin

import android.content.Context
import android.net.Uri
import android.os.Build
import android.util.Log
import app.infinity.mpvz.BuildConfig
import app.infinity.mpvz.domain.jellyfin.JellyfinAuthResult
import app.infinity.mpvz.domain.jellyfin.JellyfinItem
import app.infinity.mpvz.domain.jellyfin.JellyfinMediaSource
import app.infinity.mpvz.domain.jellyfin.JellyfinUser
import app.infinity.mpvz.network.awaitResponseRetrying
import app.infinity.mpvz.utils.media.PlaybackSubtitleTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.UUID

class JellyfinClient(
  private val httpClient: OkHttpClient,
  private val json: Json,
) {
  companion object {
    const val TICKS_PER_SECOND = 10_000_000L
    private const val TAG = "JellyfinClient"
    // Header values must be ASCII-safe; the infinity glyph causes Jellyfin to reject the request.
    private const val CLIENT_NAME = "MpvInfinity"
    private val DEVICE_NAME: String
      get() {
        val model = Build.MODEL.orEmpty()
        val manufacturer = Build.MANUFACTURER.orEmpty()
        val raw = if (model.startsWith(manufacturer, ignoreCase = true)) {
          model
        } else {
          "$manufacturer $model".trim().ifBlank { "Android" }
        }
        // OkHttp rejects non-ASCII or control characters in header values; keep only printable
        // ASCII and escape quotes/backslashes so the quoted Device parameter stays valid.
        return raw.map { ch ->
          when {
            ch.code in 0x20..0x7E && ch != '"' && ch != '\\' -> ch
            else -> ' '
          }
        }.joinToString("").replace(Regex("\\s+"), " ").trim().ifBlank { "Android" }
      }

    @Volatile
    private var cachedDeviceId: String? = null

    fun getDeviceId(context: Context? = null): String {
      cachedDeviceId?.let { return it }
      val ctx = context ?: try {
        org.koin.core.context.GlobalContext.get().get<Context>()
      } catch (_: Exception) {
        null
      }
      val id = if (ctx != null) {
        val prefs = ctx.getSharedPreferences("jellyfin_client_prefs", Context.MODE_PRIVATE)
        var storedId = prefs.getString("device_id", null)
        if (storedId.isNullOrBlank()) {
          storedId = UUID.randomUUID().toString().replace("-", "")
          prefs.edit().putString("device_id", storedId).apply()
        }
        storedId
      } else {
        "MpvInfinity-android-player"
      }
      cachedDeviceId = id
      return id
    }

    val VERSION: String
      get() = BuildConfig.VERSION_NAME.ifBlank { "2.2.2" }

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    private fun isLocalHostOrIp(host: String): Boolean {
      val h = host.substringBefore(":").substringBefore("/")
      return h.equals("localhost", ignoreCase = true) ||
        h == "127.0.0.1" ||
        h.startsWith("192.168.") ||
        h.startsWith("10.") ||
        (h.startsWith("172.") && (h.substringAfter("172.").substringBefore(".").toIntOrNull() in 16..31)) ||
        h.endsWith(".local", ignoreCase = true) ||
        h.endsWith(".lan", ignoreCase = true)
    }

    fun normalizeUrlCandidates(rawUrl: String): List<String> {
      val trimmed = rawUrl.trim().removeSuffix("/")
      if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
        return listOf(trimmed)
      }
      val clean = trimmed.removePrefix("//")
      val port = clean.substringAfterLast(":", "").substringBefore("/").toIntOrNull()
      val isLocal = isLocalHostOrIp(clean)
      return if (isLocal || port == 80 || port == 8096) {
        listOf("http://$clean", "https://$clean")
      } else {
        listOf("https://$clean", "http://$clean")
      }
    }

    fun normalizeUrl(rawUrl: String): String {
      return normalizeUrlCandidates(rawUrl).first()
    }

    fun authHeader(token: String? = null, context: Context? = null): String {
      val deviceId = getDeviceId(context)
      val base = "MediaBrowser Client=\"$CLIENT_NAME\", Device=\"$DEVICE_NAME\", DeviceId=\"$deviceId\", Version=\"$VERSION\""
      return if (!token.isNullOrBlank()) "$base, Token=\"$token\"" else base
    }

    fun Request.Builder.addJellyfinHeaders(token: String? = null, context: Context? = null): Request.Builder {
      val auth = authHeader(token, context)
      header("X-Emby-Authorization", auth)
      header("Authorization", auth)
      if (!token.isNullOrBlank()) {
        header("X-Emby-Token", token)
        header("X-MediaBrowser-Token", token)
      }
      return this
    }

    fun getStreamUrl(
      serverUrl: String,
      itemId: String,
      token: String,
      isAudio: Boolean = false,
      mediaSourceId: String? = null,
    ): String {
      val base = normalizeUrl(serverUrl)
      val endpoint = if (isAudio) "Audio" else "Videos"
      val sourceParam = mediaSourceId?.takeIf { it.isNotBlank() }?.let { "&mediaSourceId=$it" }.orEmpty()
      return "$base/$endpoint/$itemId/stream?static=true&api_key=$token$sourceParam"
    }

    fun getImageUrl(
      serverUrl: String,
      itemId: String,
      imageTag: String? = null,
      imageType: String = "Primary",
      maxWidth: Int = 400,
      token: String? = null,
    ): String {
      val base = normalizeUrl(serverUrl)
      val tagParam = if (!imageTag.isNullOrBlank()) "&tag=$imageTag" else ""
      val tokenParam = if (!token.isNullOrBlank()) "&api_key=$token" else ""
      return "$base/Items/$itemId/Images/$imageType?maxWidth=$maxWidth&quality=90$tagParam$tokenParam"
    }

    fun getBackdropUrl(
      serverUrl: String,
      itemId: String,
      imageTag: String? = null,
      maxWidth: Int = 1280,
      token: String? = null,
    ): String {
      val base = normalizeUrl(serverUrl)
      val tagParam = if (!imageTag.isNullOrBlank()) "&tag=$imageTag" else ""
      val tokenParam = if (!token.isNullOrBlank()) "&api_key=$token" else ""
      return "$base/Items/$itemId/Images/Backdrop/0?maxWidth=$maxWidth&quality=80$tagParam$tokenParam"
    }
  }

  suspend fun authenticate(
    serverUrl: String,
    username: String,
    password: String,
  ): Result<JellyfinAuthResult> =
    withContext(Dispatchers.IO) {
      val candidates = normalizeUrlCandidates(serverUrl)
      var lastError: Throwable = IOException("No valid URL candidate for $serverUrl")

      for (candidate in candidates) {
        try {
          val endpoint = "$candidate/Users/AuthenticateByName"
          val payload =
            JsonObject(
              mapOf(
                "Username" to kotlinx.serialization.json.JsonPrimitive(username),
                "Pw" to kotlinx.serialization.json.JsonPrimitive(password),
              ),
            ).toString()

          val request =
            Request
              .Builder()
              .url(endpoint)
              .addJellyfinHeaders()
              .addHeader("Content-Type", "application/json")
              .post(payload.toRequestBody(JSON_MEDIA_TYPE))
              .build()

          val result =
            httpClient.newCall(request).awaitResponseRetrying().use { response ->
              if (!response.isSuccessful) {
                throw IOException("Authentication failed: HTTP ${response.code} ${response.message}")
              }
              val bodyStr = response.body.string()
              val root = json.parseToJsonElement(bodyStr).jsonObject
              val accessToken = root["AccessToken"]?.jsonPrimitive?.content ?: throw IOException("Missing AccessToken in response")
              val userObj = root["User"]?.jsonObject ?: throw IOException("Missing User object in response")
              val userId = userObj["Id"]?.jsonPrimitive?.content ?: throw IOException("Missing User.Id in response")
              val uname = userObj["Name"]?.jsonPrimitive?.content ?: username
              val serverId = root["ServerId"]?.jsonPrimitive?.content
              val configObj = userObj["Configuration"]?.jsonObject
              val audioLang = configObj?.get("AudioLanguagePreference")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
              val subLang = configObj?.get("SubtitleLanguagePreference")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }

              JellyfinAuthResult(
                accessToken = accessToken,
                userId = userId,
                username = uname,
                serverId = serverId,
                audioLanguage = audioLang,
                subtitleLanguage = subLang,
                normalizedServerUrl = candidate,
              )
            }
          return@withContext Result.success(result)
        } catch (cancellation: CancellationException) {
          throw cancellation
        } catch (e: Throwable) {
          lastError = e
        }
      }
      Result.failure(lastError)
    }

  suspend fun validateToken(
    serverUrl: String,
    token: String,
  ): Result<JellyfinUser> =
    withContext(Dispatchers.IO) {
      val candidates = normalizeUrlCandidates(serverUrl)
      var lastError: Throwable = IOException("No valid URL candidate for $serverUrl")

      for (candidate in candidates) {
        try {
          val endpoint = "$candidate/Users/Me"
          val request =
            Request
              .Builder()
              .url(endpoint)
              .addJellyfinHeaders(token)
              .get()
              .build()

          val result =
            httpClient.newCall(request).awaitResponseRetrying().use { response ->
              if (!response.isSuccessful) {
                throw IOException("Token validation failed: HTTP ${response.code} ${response.message}")
              }
              val bodyStr = response.body.string()
              val userObj = json.parseToJsonElement(bodyStr).jsonObject
              val userId = userObj["Id"]?.jsonPrimitive?.content ?: throw IOException("Missing User.Id")
              val uname = userObj["Name"]?.jsonPrimitive?.content ?: "User"
              val serverId = userObj["ServerId"]?.jsonPrimitive?.content

              val configObj = userObj["Configuration"]?.jsonObject
              val audioLang = configObj?.get("AudioLanguagePreference")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
              val subLang = configObj?.get("SubtitleLanguagePreference")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }

              JellyfinUser(
                id = userId,
                name = uname,
                serverId = serverId,
                audioLanguage = audioLang,
                subtitleLanguage = subLang,
                normalizedServerUrl = candidate,
              )
            }
          return@withContext Result.success(result)
        } catch (cancellation: CancellationException) {
          throw cancellation
        } catch (e: Throwable) {
          lastError = e
        }
      }
      Result.failure(lastError)
    }

  suspend fun getUserLibraries(
    serverUrl: String,
    userId: String,
    token: String,
  ): Result<List<JellyfinItem>> =
    withContext(Dispatchers.IO) {
      runCatching {
        val base = normalizeUrl(serverUrl)
        val endpoint = "$base/Users/$userId/Views"
        val request =
          Request
            .Builder()
            .url(endpoint)
            .addJellyfinHeaders(token)
            .get()
            .build()

        httpClient.newCall(request).awaitResponseRetrying().use { response ->
          if (!response.isSuccessful) {
            throw IOException("Failed to load libraries: HTTP ${response.code}")
          }
          val bodyStr = response.body.string()
          val root = json.parseToJsonElement(bodyStr).jsonObject
          val itemsArray = root["Items"]?.jsonArray ?: JsonArray(emptyList())
          itemsArray.map { parseItem(it.jsonObject) }
        }
      }
    }

  /** Genres present in a library, so the grid can be filtered without scanning every page. */
  suspend fun getGenres(
    serverUrl: String,
    userId: String,
    parentId: String,
    token: String,
  ): Result<List<String>> =
    withContext(Dispatchers.IO) {
      runCatching {
        val base = normalizeUrl(serverUrl)
        val endpoint = "$base/Genres?UserId=$userId&ParentId=$parentId&SortBy=SortName&SortOrder=Ascending"
        val request =
          Request
            .Builder()
            .url(endpoint)
            .addJellyfinHeaders(token)
            .get()
            .build()

        httpClient.newCall(request).awaitResponseRetrying().use { response ->
          if (!response.isSuccessful) {
            throw IOException("Failed to load genres: HTTP ${response.code}")
          }
          val root = json.parseToJsonElement(response.body.string()).jsonObject
          val itemsArray = root["Items"]?.jsonArray ?: JsonArray(emptyList())
          itemsArray.mapNotNull { it.jsonObject["Name"]?.jsonPrimitive?.content?.takeIf(String::isNotBlank) }
        }
      }
    }

  suspend fun getResumeItems(
    serverUrl: String,
    userId: String,
    token: String,
    limit: Int = 16,
  ): Result<List<JellyfinItem>> =
    withContext(Dispatchers.IO) {
      runCatching {
        val base = normalizeUrl(serverUrl)
        val endpoint =
          "$base/Users/$userId/Items/Resume?Limit=$limit&Fields=Overview,PrimaryImageAspectRatio,UserData,SeriesName,SeriesId,SeriesPrimaryImageTag,SeasonName,IndexNumber,ParentIndexNumber,MediaSources,MediaStreams,Genres,OfficialRating,CommunityRating,CriticRating,ProductionYear,Taglines,PremiereDate,Status"
        val request =
          Request
            .Builder()
            .url(endpoint)
            .addJellyfinHeaders(token)
            .get()
            .build()

        httpClient.newCall(request).awaitResponseRetrying().use { response ->
          if (!response.isSuccessful) {
            throw IOException("Failed to load resume items: HTTP ${response.code}")
          }
          val bodyStr = response.body.string()
          val root = json.parseToJsonElement(bodyStr).jsonObject
          val itemsArray = root["Items"]?.jsonArray ?: JsonArray(emptyList())
          itemsArray.map { parseItem(it.jsonObject) }
        }
      }
    }

  suspend fun getNextUpEpisodes(
    serverUrl: String,
    userId: String,
    token: String,
    limit: Int = 12,
  ): Result<List<JellyfinItem>> =
    withContext(Dispatchers.IO) {
      runCatching {
        val base = normalizeUrl(serverUrl)
        val endpoint =
          "$base/Shows/NextUp?UserId=$userId&Limit=$limit&Fields=Overview,PrimaryImageAspectRatio,UserData,SeriesName,SeriesId,SeriesPrimaryImageTag,SeasonName,IndexNumber,ParentIndexNumber,MediaSources,MediaStreams,Genres,OfficialRating,CommunityRating,CriticRating,ProductionYear,Taglines,PremiereDate,Status"
        val request =
          Request
            .Builder()
            .url(endpoint)
            .addJellyfinHeaders(token)
            .get()
            .build()

        httpClient.newCall(request).awaitResponseRetrying().use { response ->
          if (!response.isSuccessful) {
            throw IOException("Failed to load next up episodes: HTTP ${response.code}")
          }
          val bodyStr = response.body.string()
          val root = json.parseToJsonElement(bodyStr).jsonObject
          val itemsArray = root["Items"]?.jsonArray ?: JsonArray(emptyList())
          itemsArray.map { parseItem(it.jsonObject) }
        }
      }
    }

  suspend fun getLatestMedia(
    serverUrl: String,
    userId: String,
    parentId: String? = null,
    limit: Int = 16,
    token: String,
    groupItems: Boolean = true,
  ): Result<List<JellyfinItem>> =
    withContext(Dispatchers.IO) {
      runCatching {
        val base = normalizeUrl(serverUrl)
        val parentParam = if (!parentId.isNullOrBlank()) "&ParentId=$parentId" else ""
        val groupParam = "&GroupItems=$groupItems"
        val endpoint =
          "$base/Users/$userId/Items/Latest?Limit=$limit$parentParam$groupParam&Fields=Overview,PrimaryImageAspectRatio,UserData,SeriesName,SeriesId,SeriesPrimaryImageTag,SeasonName,IndexNumber,ParentIndexNumber,MediaSources,MediaStreams,Genres,OfficialRating,CommunityRating,CriticRating,ProductionYear,Taglines,ChildCount,PremiereDate,Status"
        val request =
          Request
            .Builder()
            .url(endpoint)
            .addJellyfinHeaders(token)
            .get()
            .build()

        httpClient.newCall(request).awaitResponseRetrying().use { response ->
          if (!response.isSuccessful) {
            throw IOException("Failed to load latest media: HTTP ${response.code}")
          }
          val bodyStr = response.body.string()
          val root = json.parseToJsonElement(bodyStr)
          val itemsArray =
            if (root is JsonArray) {
              root
            } else {
              root.jsonObject["Items"]?.jsonArray ?: JsonArray(emptyList())
            }
          itemsArray.map { parseItem(it.jsonObject) }
        }
      }
    }

  suspend fun getSuggestions(
    serverUrl: String,
    userId: String,
    limit: Int = 16,
    token: String,
  ): Result<List<JellyfinItem>> =
    withContext(Dispatchers.IO) {
      runCatching {
        val base = normalizeUrl(serverUrl)
        val endpoint =
          "$base/Users/$userId/Suggestions?Limit=$limit&Fields=Overview,PrimaryImageAspectRatio,UserData,SeriesName,SeriesId,SeriesPrimaryImageTag,SeasonName,IndexNumber,ParentIndexNumber,MediaSources,MediaStreams,Genres,OfficialRating,CommunityRating,CriticRating,ProductionYear,Taglines,ChildCount,PremiereDate,Status"
        val request =
          Request
            .Builder()
            .url(endpoint)
            .addJellyfinHeaders(token)
            .get()
            .build()

        httpClient.newCall(request).awaitResponseRetrying().use { response ->
          if (!response.isSuccessful) {
            throw IOException("Failed to load suggestions: HTTP ${response.code}")
          }
          val bodyStr = response.body.string()
          val root = json.parseToJsonElement(bodyStr)
          val itemsArray =
            if (root is JsonArray) {
              root
            } else {
              root.jsonObject["Items"]?.jsonArray ?: JsonArray(emptyList())
            }
          itemsArray.map { parseItem(it.jsonObject) }
        }
      }
    }

  suspend fun getSimilarItems(
    serverUrl: String,
    userId: String,
    itemId: String,
    limit: Int = 12,
    token: String,
  ): Result<List<JellyfinItem>> =
    withContext(Dispatchers.IO) {
      runCatching {
        val base = normalizeUrl(serverUrl)
        val endpoint =
          "$base/Items/$itemId/Similar?UserId=$userId&Limit=$limit&Fields=Overview,PrimaryImageAspectRatio,UserData,SeriesName,SeasonName,IndexNumber,ParentIndexNumber,MediaSources,MediaStreams,Genres,OfficialRating,CommunityRating,CriticRating,ProductionYear,Taglines,ChildCount,PremiereDate,Status"
        val request =
          Request
            .Builder()
            .url(endpoint)
            .addJellyfinHeaders(token)
            .get()
            .build()

        httpClient.newCall(request).awaitResponseRetrying().use { response ->
          if (!response.isSuccessful) {
            throw IOException("Failed to load similar items: HTTP ${response.code}")
          }
          val bodyStr = response.body.string()
          val root = json.parseToJsonElement(bodyStr).jsonObject
          val itemsArray = root["Items"]?.jsonArray ?: JsonArray(emptyList())
          itemsArray.map { parseItem(it.jsonObject) }
        }
      }
    }

  suspend fun getItem(
    serverUrl: String,
    userId: String,
    itemId: String,
    token: String,
  ): Result<JellyfinItem> =
    withContext(Dispatchers.IO) {
      runCatching {
        val base = normalizeUrl(serverUrl)
        val endpoint =
          "$base/Users/$userId/Items/$itemId?Fields=Overview,PrimaryImageAspectRatio,UserData,SeriesName,SeriesId,SeriesPrimaryImageTag,SeasonName,IndexNumber,ParentIndexNumber,MediaSources,MediaStreams,Genres,OfficialRating,CommunityRating,CriticRating,ProductionYear,Taglines,ChildCount,PremiereDate,Status,People,RemoteTrailers"
        val request =
          Request
            .Builder()
            .url(endpoint)
            .addJellyfinHeaders(token)
            .get()
            .build()

        httpClient.newCall(request).awaitResponseRetrying().use { response ->
          if (!response.isSuccessful) {
            throw IOException("Failed to load item: HTTP ${response.code}")
          }
          val bodyStr = response.body.string()
          val jsonObj = json.parseToJsonElement(bodyStr).jsonObject
          parseItem(jsonObj)
        }
      }
    }

  suspend fun getItems(
    serverUrl: String,
    userId: String,
    parentId: String? = null,
    artistIds: String? = null,
    searchTerm: String? = null,
    sortBy: app.infinity.mpvz.domain.jellyfin.JellyfinSortBy = app.infinity.mpvz.domain.jellyfin.JellyfinSortBy.NAME,
    sortOrder: app.infinity.mpvz.domain.jellyfin.JellyfinSortOrder = app.infinity.mpvz.domain.jellyfin.JellyfinSortOrder.ASCENDING,
    isPlayed: Boolean? = null,
    isFavorite: Boolean? = null,
    genres: String? = null,
    includeItemTypes: String? = null,
    startIndex: Int = 0,
    limit: Int = 100,
    token: String,
  ): Result<app.infinity.mpvz.domain.jellyfin.JellyfinQueryResult> =
    withContext(Dispatchers.IO) {
      runCatching {
        val base = normalizeUrl(serverUrl)
        val urlBuilder =
          StringBuilder(
            "$base/Users/$userId/Items?Fields=Overview,PrimaryImageAspectRatio,UserData,ChildCount,MediaSources,MediaStreams,ProductionYear,CommunityRating,CriticRating,Genres,OfficialRating,Taglines,SeriesName,SeriesId,SeriesPrimaryImageTag,SeasonName,IndexNumber,ParentIndexNumber,PremiereDate,Status,RemoteTrailers&StartIndex=$startIndex&Limit=$limit&SortBy=${sortBy.apiValue}&SortOrder=${sortOrder.apiValue}",
          )

        if (!parentId.isNullOrBlank()) {
          urlBuilder.append("&ParentId=$parentId")
        }
        if (!artistIds.isNullOrBlank()) {
          urlBuilder.append("&ArtistIds=${java.net.URLEncoder.encode(artistIds, "UTF-8")}&Recursive=true")
        }
        if (!searchTerm.isNullOrBlank()) {
          urlBuilder.append("&SearchTerm=${java.net.URLEncoder.encode(searchTerm, "UTF-8")}&Recursive=true")
        }
        if (!includeItemTypes.isNullOrBlank()) {
          urlBuilder.append("&IncludeItemTypes=$includeItemTypes&Recursive=true")
        }
        if (!genres.isNullOrBlank()) {
          urlBuilder.append("&Genres=${java.net.URLEncoder.encode(genres, "UTF-8")}")
        }
        val filters = mutableListOf<String>()
        if (isPlayed != null) {
          filters.add(if (isPlayed) "IsPlayed" else "IsUnplayed")
        }
        if (isFavorite == true) {
          filters.add("IsFavorite")
        }
        if (filters.isNotEmpty()) {
          urlBuilder.append("&Filters=${filters.joinToString(",")}")
        }

        val request =
          Request
            .Builder()
            .url(urlBuilder.toString())
            .addJellyfinHeaders(token)
            .get()
            .build()

        httpClient.newCall(request).awaitResponseRetrying().use { response ->
          if (!response.isSuccessful) {
            throw IOException("Failed to load items: HTTP ${response.code}")
          }
          val bodyStr = response.body.string()
          val root = json.parseToJsonElement(bodyStr).jsonObject
          val totalRecordCount = root["TotalRecordCount"]?.jsonPrimitive?.intOrNull ?: 0
          val itemsArray = root["Items"]?.jsonArray ?: JsonArray(emptyList())
          val items = itemsArray.map { parseItem(it.jsonObject) }
          val sortedItems =
            if (!searchTerm.isNullOrBlank()) {
              items.sortedBy { it.searchPriority }
            } else {
              items
            }
          app.infinity.mpvz.domain.jellyfin.JellyfinQueryResult(
            items = sortedItems,
            // Leave an omitted total unknown; the UI continues until an empty or duplicate-only page.
            totalRecordCount = totalRecordCount,
            startIndex = startIndex,
          )
        }
      }
    }

  suspend fun getArtists(
    serverUrl: String,
    userId: String,
    parentId: String? = null,
    sortBy: app.infinity.mpvz.domain.jellyfin.JellyfinSortBy = app.infinity.mpvz.domain.jellyfin.JellyfinSortBy.NAME,
    sortOrder: app.infinity.mpvz.domain.jellyfin.JellyfinSortOrder = app.infinity.mpvz.domain.jellyfin.JellyfinSortOrder.ASCENDING,
    startIndex: Int = 0,
    limit: Int = 500,
    token: String,
    albumArtistsOnly: Boolean = false,
  ): Result<app.infinity.mpvz.domain.jellyfin.JellyfinQueryResult> =
    withContext(Dispatchers.IO) {
      runCatching {
        val base = normalizeUrl(serverUrl)
        val path = if (albumArtistsOnly) "Artists/AlbumArtists" else "Artists"
        val urlBuilder =
          StringBuilder(
            "$base/$path?UserId=$userId&Fields=Overview,PrimaryImageAspectRatio,UserData,ChildCount,MediaSources,MediaStreams,ProductionYear,CommunityRating,CriticRating,Genres,OfficialRating,Taglines,SeriesName,SeasonName,IndexNumber,ParentIndexNumber,PremiereDate,Status&StartIndex=$startIndex&Limit=$limit&SortBy=${sortBy.apiValue}&SortOrder=${sortOrder.apiValue}",
          )
        if (!parentId.isNullOrBlank()) {
          urlBuilder.append("&ParentId=$parentId&Recursive=true")
        }

        val request =
          Request
            .Builder()
            .url(urlBuilder.toString())
            .addJellyfinHeaders(token)
            .get()
            .build()

        httpClient.newCall(request).awaitResponseRetrying().use { response ->
          if (!response.isSuccessful) {
            throw IOException("Failed to load artists: HTTP ${response.code}")
          }
          val bodyStr = response.body.string()
          val root = json.parseToJsonElement(bodyStr).jsonObject
          val totalRecordCount = root["TotalRecordCount"]?.jsonPrimitive?.intOrNull ?: 0
          val itemsArray = root["Items"]?.jsonArray ?: JsonArray(emptyList())
          val items = itemsArray.map { parseItem(it.jsonObject) }
          app.infinity.mpvz.domain.jellyfin.JellyfinQueryResult(
            items = items,
            totalRecordCount = if (totalRecordCount > 0) totalRecordCount else items.size,
            startIndex = startIndex,
          )
        }
      }
    }

  suspend fun getSeasons(
    serverUrl: String,
    userId: String,
    seriesId: String,
    token: String,
  ): Result<List<JellyfinItem>> =
    withContext(Dispatchers.IO) {
      runCatching {
        val base = normalizeUrl(serverUrl)
        val endpoint =
          "$base/Shows/$seriesId/Seasons?UserId=$userId&Fields=Overview,PrimaryImageAspectRatio,UserData,ChildCount,ProductionYear,CommunityRating&SortBy=IndexNumber&SortOrder=Ascending"
        val request =
          Request
            .Builder()
            .url(endpoint)
            .addJellyfinHeaders(token)
            .get()
            .build()

        httpClient.newCall(request).awaitResponseRetrying().use { response ->
          if (!response.isSuccessful) {
            throw IOException("Failed to load seasons: HTTP ${response.code}")
          }
          val bodyStr = response.body.string()
          val root = json.parseToJsonElement(bodyStr).jsonObject
          val itemsArray = root["Items"]?.jsonArray ?: JsonArray(emptyList())
          itemsArray.map { parseItem(it.jsonObject) }
        }
      }
    }

  suspend fun getEpisodes(
    serverUrl: String,
    userId: String,
    seriesId: String,
    seasonId: String,
    token: String,
  ): Result<List<JellyfinItem>> =
    withContext(Dispatchers.IO) {
      runCatching {
        val base = normalizeUrl(serverUrl)
        val endpoint =
          "$base/Shows/$seriesId/Episodes?SeasonId=$seasonId&UserId=$userId&Fields=Overview,PrimaryImageAspectRatio,UserData,MediaSources,MediaStreams,IndexNumber,ParentIndexNumber,CommunityRating,CriticRating,OfficialRating,PremiereDate"
        val request =
          Request
            .Builder()
            .url(endpoint)
            .addJellyfinHeaders(token)
            .get()
            .build()

        httpClient.newCall(request).awaitResponseRetrying().use { response ->
          if (!response.isSuccessful) {
            throw IOException("Failed to load episodes: HTTP ${response.code}")
          }
          val bodyStr = response.body.string()
          val root = json.parseToJsonElement(bodyStr).jsonObject
          val itemsArray = root["Items"]?.jsonArray ?: JsonArray(emptyList())
          itemsArray.map { parseItem(it.jsonObject) }
        }
      }
    }

  fun getStreamUrl(
    serverUrl: String,
    itemId: String,
    token: String,
    isAudio: Boolean = false,
    mediaSourceId: String? = null,
  ): String = Companion.getStreamUrl(serverUrl, itemId, token, isAudio, mediaSourceId)

  fun getImageUrl(
    serverUrl: String,
    itemId: String,
    imageTag: String? = null,
    imageType: String = "Primary",
    maxWidth: Int = 400,
    token: String? = null,
  ): String = Companion.getImageUrl(serverUrl, itemId, imageTag, imageType, maxWidth, token)

  fun getBackdropUrl(
    serverUrl: String,
    itemId: String,
    imageTag: String? = null,
    maxWidth: Int = 1280,
    token: String? = null,
  ): String = Companion.getBackdropUrl(serverUrl, itemId, imageTag, maxWidth, token)

  suspend fun getMediaSources(
    serverUrl: String,
    token: String,
    userId: String,
    itemId: String,
  ): Result<List<JellyfinMediaSource>> = withContext(Dispatchers.IO) {
    runCatching {
      val endpoint = "${normalizeUrl(serverUrl)}/Users/$userId/Items/$itemId?Fields=MediaSources"
      val request = Request.Builder().url(endpoint).addJellyfinHeaders(token).get().build()
      httpClient.newCall(request).awaitResponseRetrying().use { response ->
        check(response.isSuccessful) { "HTTP ${response.code}" }
        val sources = json.parseToJsonElement(response.body.string()).jsonObject["MediaSources"]?.jsonArray.orEmpty()
        sources.mapNotNull { element ->
          val obj = element.jsonObject
          val id = obj["Id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
          JellyfinMediaSource(
            id = id,
            name = obj["Name"]?.jsonPrimitive?.contentOrNull,
            container = obj["Container"]?.jsonPrimitive?.contentOrNull,
            sizeBytes = obj["Size"]?.jsonPrimitive?.longOrNull,
            bitrate = obj["Bitrate"]?.jsonPrimitive?.longOrNull,
            width = obj["Width"]?.jsonPrimitive?.intOrNull,
            height = obj["Height"]?.jsonPrimitive?.intOrNull,
            videoCodec = obj["VideoCodec"]?.jsonPrimitive?.contentOrNull,
            audioCodec = obj["AudioCodec"]?.jsonPrimitive?.contentOrNull,
            audioChannels = obj["AudioChannels"]?.jsonPrimitive?.intOrNull,
            videoRange = obj["VideoRange"]?.jsonPrimitive?.contentOrNull,
          )
        }
      }
    }
  }

  suspend fun getSubtitleTracks(
    serverUrl: String,
    token: String,
    userId: String,
    itemId: String,
  ): Result<List<PlaybackSubtitleTrack>> =
    withContext(Dispatchers.IO) {
      runCatching {
        val base = normalizeUrl(serverUrl)
        val endpoint = "$base/Users/$userId/Items/$itemId?Fields=MediaStreams"
        val request =
          Request
            .Builder()
            .url(endpoint)
            .addJellyfinHeaders(token)
            .get()
            .build()

        httpClient.newCall(request).awaitResponseRetrying().use { response ->
          if (!response.isSuccessful) {
            return@use emptyList<PlaybackSubtitleTrack>()
          }
          val bodyStr = response.body.string()
          val root = json.parseToJsonElement(bodyStr).jsonObject
          val streams = root["MediaStreams"]?.jsonArray ?: return@use emptyList<PlaybackSubtitleTrack>()
          val mediaSourceId = root["MediaSources"]?.jsonArray?.firstOrNull()?.jsonObject?.get("Id")?.jsonPrimitive?.content ?: itemId

          streams.mapNotNull { element ->
            val stream = element.jsonObject
            val type = stream["Type"]?.jsonPrimitive?.content ?: return@mapNotNull null
            if (!type.equals("Subtitle", ignoreCase = true)) return@mapNotNull null

            val isExternal = stream["IsExternal"]?.jsonPrimitive?.booleanOrNull ?: false
            if (!isExternal) return@mapNotNull null

            val index = stream["Index"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
            val codec = stream["Codec"]?.jsonPrimitive?.content ?: "srt"
            // Jellyfin reports SRT as "subrip" and WebVTT as "webvtt"; the stream URL
            // extension must be a real subtitle extension so the player accepts it.
            val extension =
              when (codec.lowercase()) {
                "subrip", "srt", "application/x-subrip", "text/srt", "s_text/srt" -> "srt"
                "webvtt", "vtt", "text/vtt" -> "vtt"
                "ssa", "ass", "text/x-ssa", "text/x-ass" -> "ass"
                else -> codec
              }
            val language = stream["Language"]?.jsonPrimitive?.content
            val displayTitle = stream["DisplayTitle"]?.jsonPrimitive?.content ?: language ?: "Subtitle #$index"
            val forced = stream["IsForced"]?.jsonPrimitive?.booleanOrNull ?: false
            val deliveryUrl = stream["DeliveryUrl"]?.jsonPrimitive?.content

            val subUrl =
              if (!deliveryUrl.isNullOrBlank()) {
                if (deliveryUrl.startsWith("http")) deliveryUrl else "$base$deliveryUrl"
              } else {
                "$base/Videos/$itemId/$mediaSourceId/Subtitles/$index/Stream.$extension"
              }

            val finalUrl = if (subUrl.contains("?")) "$subUrl&api_key=$token" else "$subUrl?api_key=$token"
            PlaybackSubtitleTrack(
              url = finalUrl,
              label = displayTitle,
              languageCode = language,
              forced = forced,
            )
          }
        }
      }
    }

  suspend fun reportPlaybackStart(
    serverUrl: String,
    token: String,
    itemId: String,
    positionTicks: Long = 0L,
  ) = withContext(Dispatchers.IO) {
    runCatching {
      val base = normalizeUrl(serverUrl)
      val endpoint = "$base/Sessions/Playing"
      val payload =
        JsonObject(
          mapOf(
            "ItemId" to kotlinx.serialization.json.JsonPrimitive(itemId),
            "PositionTicks" to kotlinx.serialization.json.JsonPrimitive(positionTicks),
          ),
        ).toString()

      val request =
        Request
          .Builder()
          .url(endpoint)
          .addJellyfinHeaders(token)
          .addHeader("Content-Type", "application/json")
          .post(payload.toRequestBody(JSON_MEDIA_TYPE))
          .build()

      httpClient.newCall(request).awaitResponseRetrying().close()
    }.onFailure { Log.w(TAG, "Failed reporting playback start: ${it.message}") }
  }

  suspend fun reportPlaybackProgress(
    serverUrl: String,
    token: String,
    itemId: String,
    positionTicks: Long,
    isPaused: Boolean = false,
  ) = withContext(Dispatchers.IO) {
    runCatching {
      val base = normalizeUrl(serverUrl)
      val endpoint = "$base/Sessions/Playing/Progress"
      val payload =
        JsonObject(
          mapOf(
            "ItemId" to kotlinx.serialization.json.JsonPrimitive(itemId),
            "PositionTicks" to kotlinx.serialization.json.JsonPrimitive(positionTicks),
            "IsPaused" to kotlinx.serialization.json.JsonPrimitive(isPaused),
          ),
        ).toString()

      val request =
        Request
          .Builder()
          .url(endpoint)
          .addJellyfinHeaders(token)
          .addHeader("Content-Type", "application/json")
          .post(payload.toRequestBody(JSON_MEDIA_TYPE))
          .build()

      httpClient.newCall(request).awaitResponseRetrying().close()
    }.onFailure { Log.w(TAG, "Failed reporting playback progress: ${it.message}") }
  }

  suspend fun reportPlaybackStopped(
    serverUrl: String,
    token: String,
    itemId: String,
    positionTicks: Long,
  ) = withContext(Dispatchers.IO) {
    runCatching {
      val base = normalizeUrl(serverUrl)
      val endpoint = "$base/Sessions/Playing/Stopped"
      val payload =
        JsonObject(
          mapOf(
            "ItemId" to kotlinx.serialization.json.JsonPrimitive(itemId),
            "PositionTicks" to kotlinx.serialization.json.JsonPrimitive(positionTicks),
          ),
        ).toString()

      val request =
        Request
          .Builder()
          .url(endpoint)
          .addJellyfinHeaders(token)
          .addHeader("Content-Type", "application/json")
          .post(payload.toRequestBody(JSON_MEDIA_TYPE))
          .build()

      httpClient.newCall(request).awaitResponseRetrying().close()
    }.onFailure { Log.w(TAG, "Failed reporting playback stop: ${it.message}") }
  }

  suspend fun markPlayed(
    serverUrl: String,
    userId: String,
    itemId: String,
    token: String,
  ): Result<Unit> =
    withContext(Dispatchers.IO) {
      runCatching {
        val base = normalizeUrl(serverUrl)
        val endpoint = "$base/Users/$userId/PlayedItems/$itemId"
        val request =
          Request
            .Builder()
            .url(endpoint)
            .addJellyfinHeaders(token)
            .post(ByteArray(0).toRequestBody(null))
            .build()
        httpClient.newCall(request).awaitResponseRetrying().use { response ->
          if (!response.isSuccessful) throw IOException("Failed to mark as played: HTTP ${response.code}")
        }
      }
    }

  suspend fun markUnplayed(
    serverUrl: String,
    userId: String,
    itemId: String,
    token: String,
  ): Result<Unit> =
    withContext(Dispatchers.IO) {
      runCatching {
        val base = normalizeUrl(serverUrl)
        val endpoint = "$base/Users/$userId/PlayedItems/$itemId"
        val request =
          Request
            .Builder()
            .url(endpoint)
            .addJellyfinHeaders(token)
            .delete()
            .build()
        httpClient.newCall(request).awaitResponseRetrying().use { response ->
          if (!response.isSuccessful) throw IOException("Failed to mark as unplayed: HTTP ${response.code}")
        }
      }
    }

  suspend fun toggleFavorite(
    serverUrl: String,
    userId: String,
    itemId: String,
    isFavorite: Boolean,
    token: String,
  ): Result<Unit> =
    withContext(Dispatchers.IO) {
      runCatching {
        val base = normalizeUrl(serverUrl)
        val endpoint = "$base/Users/$userId/FavoriteItems/$itemId"
        val request =
          if (isFavorite) {
            Request
              .Builder()
              .url(endpoint)
              .addJellyfinHeaders(token)
              .post(ByteArray(0).toRequestBody(null))
              .build()
          } else {
            Request
              .Builder()
              .url(endpoint)
              .addJellyfinHeaders(token)
              .delete()
              .build()
          }
        httpClient.newCall(request).awaitResponseRetrying().use { response ->
          if (!response.isSuccessful) throw IOException("Failed to toggle favorite: HTTP ${response.code}")
        }
      }
    }

  private fun parseItem(obj: JsonObject): JellyfinItem {
    val id = obj["Id"]?.jsonPrimitive?.content ?: ""
    val name = obj["Name"]?.jsonPrimitive?.content ?: ""
    val type = obj["Type"]?.jsonPrimitive?.content ?: obj["CollectionType"]?.jsonPrimitive?.content ?: "Folder"
    val collectionType = obj["CollectionType"]?.jsonPrimitive?.content
    val overview = obj["Overview"]?.jsonPrimitive?.content
    val runTimeTicks = obj["RunTimeTicks"]?.jsonPrimitive?.longOrNull
    val isFolder = obj["IsFolder"]?.jsonPrimitive?.booleanOrNull ?: (type == "CollectionFolder" || type == "Folder" || type == "Series" || type == "Season")
    val productionYear = obj["ProductionYear"]?.jsonPrimitive?.intOrNull
    val communityRating = obj["CommunityRating"]?.jsonPrimitive?.content?.toDoubleOrNull()
    val criticRating = obj["CriticRating"]?.jsonPrimitive?.content?.toDoubleOrNull()
    val officialRating = obj["OfficialRating"]?.jsonPrimitive?.content
    val seriesName = obj["SeriesName"]?.jsonPrimitive?.content
      ?: obj["AlbumArtist"]?.jsonPrimitive?.content
      ?: obj["AlbumArtists"]?.jsonArray?.firstOrNull()?.let { element ->
        if (element is JsonObject) element["Name"]?.jsonPrimitive?.content else element.jsonPrimitive.content
      }
      ?: obj["ArtistItems"]?.jsonArray?.firstOrNull()?.let { element ->
        if (element is JsonObject) element["Name"]?.jsonPrimitive?.content else element.jsonPrimitive.content
      }
      ?: obj["Artists"]?.jsonArray?.firstOrNull()?.let { element ->
        if (element is JsonObject) element["Name"]?.jsonPrimitive?.content else element.jsonPrimitive.content
      }
    val seriesId = obj["SeriesId"]?.jsonPrimitive?.content
    val seriesPrimaryImageTag = obj["SeriesPrimaryImageTag"]?.jsonPrimitive?.content
    val seasonName = obj["SeasonName"]?.jsonPrimitive?.content
    val indexNumber = obj["IndexNumber"]?.jsonPrimitive?.intOrNull
    val parentIndexNumber = obj["ParentIndexNumber"]?.jsonPrimitive?.intOrNull
    val childCount = obj["ChildCount"]?.jsonPrimitive?.intOrNull
    val container = obj["Container"]?.jsonPrimitive?.content
    val premiereDate = obj["PremiereDate"]?.jsonPrimitive?.content
    val status = obj["Status"]?.jsonPrimitive?.content

    val genresList =
      obj["Genres"]?.jsonArray?.mapNotNull { it.jsonPrimitive.content }?.takeIf { it.isNotEmpty() }
        ?: emptyList()

    val taglinesList =
      obj["Taglines"]?.jsonArray?.mapNotNull { it.jsonPrimitive.content }?.takeIf { it.isNotEmpty() }
        ?: emptyList()

    val imageTagsObj = obj["ImageTags"]?.jsonObject
    val primaryImageTag = imageTagsObj?.get("Primary")?.jsonPrimitive?.content
    val backdropImageTags = obj["BackdropImageTags"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.content
    val albumId = obj["AlbumId"]?.jsonPrimitive?.content ?: obj["ParentId"]?.jsonPrimitive?.content
    val albumPrimaryImageTag = obj["AlbumPrimaryImageTag"]?.jsonPrimitive?.content
      ?: obj["ParentPrimaryImageTag"]?.jsonPrimitive?.content
      ?: obj["SeriesPrimaryImageTag"]?.jsonPrimitive?.content

    val userDataObj = obj["UserData"]?.jsonObject
    val playbackPositionTicks = userDataObj?.get("PlaybackPositionTicks")?.jsonPrimitive?.longOrNull
    val isPlayed = userDataObj?.get("Played")?.jsonPrimitive?.booleanOrNull ?: false
    val isFavorite = userDataObj?.get("IsFavorite")?.jsonPrimitive?.booleanOrNull ?: false
    val lastPlayedDate = userDataObj?.get("LastPlayedDate")?.jsonPrimitive?.content

    var videoCodec: String? = null
    var videoResolution: String? = null
    var videoHdrType: String? = null
    var audioCodec: String? = null
    var audioChannels: String? = null

    val mediaStreams = obj["MediaStreams"]?.jsonArray
    if (mediaStreams != null) {
      for (streamElement in mediaStreams) {
        val stream = streamElement.jsonObject
        val streamType = stream["Type"]?.jsonPrimitive?.content
        if (streamType.equals("Video", ignoreCase = true) && videoCodec == null) {
          videoCodec = stream["Codec"]?.jsonPrimitive?.content?.uppercase()
          val width = stream["Width"]?.jsonPrimitive?.intOrNull ?: 0
          val height = stream["Height"]?.jsonPrimitive?.intOrNull ?: 0
          videoResolution =
            when {
              width >= 3800 || height >= 2100 -> "4K"
              width >= 1900 || height >= 1000 -> "1080p"
              width >= 1200 || height >= 700 -> "720p"
              width > 0 -> "${height}p"
              else -> null
            }
          val videoRange = stream["VideoRange"]?.jsonPrimitive?.content
          val videoRangeType = stream["VideoRangeType"]?.jsonPrimitive?.content
          videoHdrType =
            when {
              videoRangeType?.contains("DOVI", ignoreCase = true) == true || videoRange?.contains("DOVI", ignoreCase = true) == true -> "Dolby Vision"
              videoRangeType?.contains("HDR10+", ignoreCase = true) == true -> "HDR10+"
              videoRangeType?.contains("HLG", ignoreCase = true) == true || videoRange?.contains("HLG", ignoreCase = true) == true -> "HLG"
              videoRangeType?.contains("HDR10", ignoreCase = true) == true || videoRange?.contains("HDR", ignoreCase = true) == true -> "HDR"
              else -> null
            }
        } else if (streamType.equals("Audio", ignoreCase = true) && audioCodec == null) {
          val rawAudioCodec = stream["Codec"]?.jsonPrimitive?.content?.uppercase()
          audioCodec =
            when (rawAudioCodec) {
              "TRUEHD" -> "TrueHD"
              "DTS-HD", "DTSHD" -> "DTS-HD"
              "EAC3", "E-AC-3" -> "E-AC-3"
              "AC3" -> "Dolby Digital"
              "FLAC" -> "FLAC"
              "AAC" -> "AAC"
              "OPUS" -> "Opus"
              else -> rawAudioCodec
            }
          val channels = stream["Channels"]?.jsonPrimitive?.intOrNull
          audioChannels =
            when (channels) {
              8 -> "7.1"
              6 -> "5.1"
              2 -> "2.0"
              1 -> "1.0"
              else -> channels?.let { "${it}ch" }
            }
        }
      }
    }

    val remoteTrailerUrl = obj["RemoteTrailers"]?.jsonArray?.firstOrNull()?.let { element ->
      if (element is JsonObject) {
        element["Url"]?.jsonPrimitive?.content
      } else {
        element.jsonPrimitive.content
      }
    } ?: obj["RemoteTrailerUrl"]?.jsonPrimitive?.content

    return JellyfinItem(
      id = id,
      name = name,
      type = type,
      collectionType = collectionType,
      overview = overview,
      runTimeTicks = runTimeTicks,
      playbackPositionTicks = playbackPositionTicks,
      isPlayed = isPlayed,
      isFavorite = isFavorite,
      seriesName = seriesName,
      seriesId = seriesId,
      seriesPrimaryImageTag = seriesPrimaryImageTag,
      seasonName = seasonName,
      indexNumber = indexNumber,
      parentIndexNumber = parentIndexNumber,
      productionYear = productionYear,
      communityRating = communityRating,
      criticRating = criticRating,
      officialRating = officialRating,
      taglines = taglinesList,
      genres = genresList,
      isFolder = isFolder,
      primaryImageTag = primaryImageTag,
      backdropImageTag = backdropImageTags,
      albumId = albumId,
      albumPrimaryImageTag = albumPrimaryImageTag,
      childCount = childCount,
      container = container,
      videoCodec = videoCodec,
      videoResolution = videoResolution,
      videoHdrType = videoHdrType,
      audioCodec = audioCodec,
      audioChannels = audioChannels,
      premiereDate = premiereDate,
      status = status,
      lastPlayedDate = lastPlayedDate,
      remoteTrailerUrl = remoteTrailerUrl,
      canDelete = obj["CanDelete"]?.jsonPrimitive?.booleanOrNull ?: true,
    )
  }

  suspend fun createPlaylist(
    serverUrl: String,
    userId: String,
    token: String,
    name: String,
    itemIds: List<String> = emptyList(),
  ): Result<String> =
    withContext(Dispatchers.IO) {
      try {
        val base = normalizeUrl(serverUrl)
        val idsParam = if (itemIds.isNotEmpty()) "&ids=${itemIds.joinToString(",")}" else ""
        val url = "$base/Playlists?name=${Uri.encode(name)}&userId=$userId$idsParam"
        val request =
          Request
            .Builder()
            .url(url)
            .addJellyfinHeaders(token)
            .post("".toRequestBody(JSON_MEDIA_TYPE))
            .build()

        httpClient.newCall(request).awaitResponseRetrying().use { response ->
          if (!response.isSuccessful) {
            return@withContext Result.failure(IOException("Create playlist failed: ${response.code} ${response.message}"))
          }
          val bodyStr = response.body.string()
          val root = json.parseToJsonElement(bodyStr).jsonObject
          val id = root["Id"]?.jsonPrimitive?.content ?: ""
          Result.success(id)
        }
      } catch (e: Exception) {
        Result.failure(e)
      }
    }

  suspend fun addToPlaylist(
    serverUrl: String,
    userId: String,
    token: String,
    playlistId: String,
    itemIds: List<String>,
  ): Result<Unit> =
    withContext(Dispatchers.IO) {
      try {
        val base = normalizeUrl(serverUrl)
        val idsParam = itemIds.joinToString(",")
        val url = "$base/Playlists/$playlistId/Items?ids=$idsParam&userId=$userId"
        val request =
          Request
            .Builder()
            .url(url)
            .addJellyfinHeaders(token)
            .post("".toRequestBody(JSON_MEDIA_TYPE))
            .build()

        httpClient.newCall(request).awaitResponseRetrying().use { response ->
          if (!response.isSuccessful) {
            return@withContext Result.failure(IOException("Add to playlist failed: ${response.code} ${response.message}"))
          }
          Result.success(Unit)
        }
      } catch (e: Exception) {
        Result.failure(e)
      }
    }

  suspend fun deleteItem(
    serverUrl: String,
    itemId: String,
    token: String,
  ): Result<Unit> =
    withContext(Dispatchers.IO) {
      try {
        val base = normalizeUrl(serverUrl)
        val url = "$base/Items/$itemId"
        val request =
          Request
            .Builder()
            .url(url)
            .addJellyfinHeaders(token)
            .delete()
            .build()

        httpClient.newCall(request).awaitResponseRetrying().use { response ->
          if (!response.isSuccessful && response.code != 204) {
            return@withContext Result.failure(IOException("Delete item failed: ${response.code} ${response.message}"))
          }
          Result.success(Unit)
        }
      } catch (e: Exception) {
        Result.failure(e)
      }
    }
}
