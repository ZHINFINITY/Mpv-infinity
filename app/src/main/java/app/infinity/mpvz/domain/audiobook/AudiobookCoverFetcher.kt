/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.domain.audiobook

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import app.infinity.mpvz.network.SharedHttpClient
import app.infinity.mpvz.network.awaitResponse
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.URLEncoder
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import org.koin.core.context.GlobalContext

data class AudiobookOnlineMetadata(
  val title: String,
  val author: String? = null,
  val narrator: String? = null,
  val description: String? = null,
  val publishedYear: String? = null,
  val genre: String? = null,
  val coverUrl: String,
  val provider: String = "iTunes",
)

object AudiobookCoverFetcher {

  internal const val MAX_COVER_BYTES = 16 * 1024 * 1024
  private val NARRATOR_REGEX = Regex("""(?i)(?:narrated|read|narrator)\s+by\s+([A-Za-z\s,\.\-&]+?)(?:\.|\n|<|$)""")
  private val json = Json { ignoreUnknownKeys = true }

  private fun getClient(): OkHttpClient {
    return runCatching { GlobalContext.get().get<OkHttpClient>() }.getOrNull() ?: SharedHttpClient.base
  }

  internal fun readBytesBounded(
    input: InputStream,
    maxBytes: Int = MAX_COVER_BYTES,
  ): ByteArray? {
    if (maxBytes <= 0) return null
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(minOf(8192, maxBytes))
    var total = 0
    while (true) {
      val read = input.read(buffer)
      if (read < 0) break
      if (read == 0) continue
      if (read > maxBytes - total) return null
      out.write(buffer, 0, read)
      total += read
    }
    return if (total == 0) null else out.toByteArray()
  }

  suspend fun search(
    title: String,
    author: String? = null,
    client: OkHttpClient = getClient(),
  ): List<AudiobookOnlineMetadata> = withContext(Dispatchers.IO) {
    if (title.isBlank()) return@withContext emptyList()

    // 1. Primary provider: Apple Books / iTunes Search API
    val itunesResults = searchItunes(title, author, client)
    if (itunesResults.isNotEmpty()) {
      return@withContext itunesResults
    }

    // 2. Fallback provider: Open Library
    searchOpenLibrary(title, author, client)
  }

  private suspend fun searchItunes(
    title: String,
    author: String?,
    client: OkHttpClient,
  ): List<AudiobookOnlineMetadata> = withContext(Dispatchers.IO) {
    try {
      val queryTerms = listOfNotNull(
        title.trim().takeIf(String::isNotBlank),
        author?.trim()?.takeIf(String::isNotBlank),
      ).joinToString(" ")

      val encoded = URLEncoder.encode(queryTerms, "UTF-8")
      val url = "https://itunes.apple.com/search?term=$encoded&media=audiobook&entity=audiobook&limit=15"
      val request = Request.Builder()
        .url(url)
        .header("User-Agent", "MpvInfinity/AudiobookCoverFetcher")
        .build()

      val bodyStr = client.newCall(request).awaitResponse().use { response ->
        if (!response.isSuccessful) return@withContext emptyList()
        response.body.string()
      }
      val root = json.parseToJsonElement(bodyStr).jsonObject
      val results = root["results"]?.jsonArray ?: return@withContext emptyList()

      results.mapNotNull { element ->
        val obj = element.jsonObject
        val rawCover = obj["artworkUrl100"]?.jsonPrimitive?.content
          ?: obj["artworkUrl60"]?.jsonPrimitive?.content
          ?: return@mapNotNull null

        // Convert standard 100x100 artwork to crisp 1400x1400 square artwork from Apple's CDN
        val highResCover = rawCover
          .replace("100x100bb.jpg", "1400x1400bb.jpg")
          .replace("60x60bb.jpg", "1400x1400bb.jpg")

        val collectionName = obj["collectionName"]?.jsonPrimitive?.content ?: obj["trackName"]?.jsonPrimitive?.content ?: ""
        val artistName = obj["artistName"]?.jsonPrimitive?.content
        val description = obj["description"]?.jsonPrimitive?.content
        val primaryGenreName = obj["primaryGenreName"]?.jsonPrimitive?.content
        val releaseDate = obj["releaseDate"]?.jsonPrimitive?.content?.take(4)

        AudiobookOnlineMetadata(
          title = collectionName.ifBlank { title },
          author = artistName,
          narrator = description?.let { extractNarrator(it) },
          description = description,
          publishedYear = releaseDate,
          genre = primaryGenreName,
          coverUrl = highResCover,
          provider = "Apple Books / iTunes",
        )
      }
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      emptyList()
    }
  }

  private suspend fun searchOpenLibrary(
    title: String,
    author: String?,
    client: OkHttpClient,
  ): List<AudiobookOnlineMetadata> = withContext(Dispatchers.IO) {
    try {
      val encodedTitle = URLEncoder.encode(title.trim(), "UTF-8")
      val authorParam = if (!author.isNullOrBlank()) "&author=" + URLEncoder.encode(author.trim(), "UTF-8") else ""
      val url = "https://openlibrary.org/search.json?title=$encodedTitle$authorParam&limit=10"

      val request = Request.Builder()
        .url(url)
        .header("User-Agent", "MpvInfinity/AudiobookCoverFetcher")
        .build()

      val bodyStr = client.newCall(request).awaitResponse().use { response ->
        if (!response.isSuccessful) return@withContext emptyList()
        response.body.string()
      }
      val root = json.parseToJsonElement(bodyStr).jsonObject
      val docs = root["docs"]?.jsonArray ?: return@withContext emptyList()

      docs.mapNotNull { docElement ->
        val obj = docElement.jsonObject
        val coverId = obj["cover_i"]?.jsonPrimitive?.content ?: return@mapNotNull null
        val coverUrl = "https://covers.openlibrary.org/b/id/$coverId-L.jpg"

        val docTitle = obj["title"]?.jsonPrimitive?.content ?: title
        val authors = obj["author_name"]?.jsonArray?.mapNotNull { it.jsonPrimitive.content }?.joinToString(", ")
        val firstPublishYear = obj["first_publish_year"]?.jsonPrimitive?.content

        AudiobookOnlineMetadata(
          title = docTitle,
          author = authors ?: author,
          narrator = null,
          description = null,
          publishedYear = firstPublishYear,
          genre = null,
          coverUrl = coverUrl,
          provider = "Open Library",
        )
      }
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      emptyList()
    }
  }

  suspend fun downloadAndSaveCover(
    context: Context,
    coverUrl: String,
    sourceKey: String,
    client: OkHttpClient = getClient(),
  ): String? = withContext(Dispatchers.IO) {
    try {
      val request = Request.Builder()
        .url(coverUrl)
        .header("User-Agent", "MpvInfinity/AudiobookCoverFetcher")
        .build()

      val bytes = client.newCall(request).awaitResponse().use { response ->
        if (!response.isSuccessful) return@withContext null
        val body = response.body
        val declaredLength = body.contentLength()
        if (declaredLength > MAX_COVER_BYTES.toLong()) return@withContext null
        body.byteStream().use { stream ->
          readBytesBounded(stream, MAX_COVER_BYTES)
        }
      } ?: return@withContext null

      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
      if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
      val options = BitmapFactory.Options().apply {
        inSampleSize = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / inSampleSize > 1200) inSampleSize *= 2
      }
      val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return@withContext null

      try {
        val file = File(context.filesDir, "audiobook_covers/${digest(sourceKey)}.jpg")
        file.parentFile?.mkdirs()
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        Uri.fromFile(file).toString()
      } finally {
        bitmap.recycle()
      }
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      null
    }
  }

  private fun extractNarrator(description: String): String? {
    val match = NARRATOR_REGEX.find(description)
    return match?.groupValues?.getOrNull(1)?.trim()?.takeIf(String::isNotBlank)
  }

  private fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
