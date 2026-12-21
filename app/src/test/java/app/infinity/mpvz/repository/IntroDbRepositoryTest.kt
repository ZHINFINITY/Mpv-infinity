/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */
package app.infinity.mpvz.repository

import app.infinity.mpvz.preferences.IntroSegmentProvider
import app.infinity.mpvz.utils.media.ParsedMediaInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class IntroDbRepositoryTest {
  private val repository = IntroDbRepository(OkHttpClient(), Json)

  @Test
  fun theIntroDbMediaUrlUsesV4AndPreservesTvdbCompatibleLookupCoordinates() {
    val url = repository.buildTheIntroDbMediaUrl(
      tmdbId = 123,
      mediaType = "tv",
      season = 2,
      episode = 7,
      mapping = "dvd",
    )

    assertEquals("https", url.scheme)
    assertEquals("api.theintrodb.org", url.host)
    assertEquals("/v4/media", url.encodedPath)
    assertEquals("123", url.queryParameter("tmdb_id"))
    assertEquals("2", url.queryParameter("season"))
    assertEquals("7", url.queryParameter("episode"))
    assertEquals("dvd", url.queryParameter("mapping"))
  }

  @Test
  fun movieImdbLookupDoesNotAddTvArguments() {
    val url = repository.buildTheIntroDbMediaUrl(
      imdbId = "tt1234567",
      mediaType = "movie",
      season = null,
      episode = null,
      mapping = "dvd",
    )

    assertEquals("tt1234567", url.queryParameter("imdb_id"))
    assertEquals(null, url.queryParameter("season"))
    assertEquals(null, url.queryParameter("episode"))
    assertEquals(null, url.queryParameter("mapping"))
  }

  @Test
  fun specialsRetainSeasonZeroAndMapping() {
    val url = repository.buildTheIntroDbMediaUrl(
      imdbId = "tt1234567",
      mediaType = "tv",
      season = 0,
      episode = 1,
      mapping = "aired",
    )

    assertEquals("0", url.queryParameter("season"))
    assertEquals("1", url.queryParameter("episode"))
    assertEquals("aired", url.queryParameter("mapping"))
  }

  @Test
  fun v4FixtureParsesTvdbSegmentsAndConvertsMillisecondsToSeconds() {
    val body = """
      {
        "tvdb_id": 77889,
        "type": "tv",
        "season": 2,
        "episode": 7,
        "intro": [{"start_ms": 1250, "end_ms": 45250}],
        "recap": [{"start_ms": 0, "end_ms": 8000}],
        "credits": [{"start_ms": 121000, "end_ms": 145500}],
        "preview": [{"start_ms": 145500, "end_ms": 148250}]
      }
    """.trimIndent()

    val segments = repository.parseTheIntroDbMediaBody(body)

    assertEquals(listOf("intro", "recap", "credits", "preview"), segments.map { it.segmentType })
    assertEquals(1.25, segments[0].normalizedStart, 0.0)
    assertEquals(45.25, segments[0].normalizedEnd, 0.0)
    assertEquals(0.0, segments[1].normalizedStart, 0.0)
    assertEquals(8.0, segments[1].normalizedEnd, 0.0)
    assertEquals(121.0, segments[2].normalizedStart, 0.0)
    assertEquals(145.5, segments[2].normalizedEnd, 0.0)
    assertEquals(145.5, segments[3].normalizedStart, 0.0)
    assertEquals(148.25, segments[3].normalizedEnd, 0.0)
  }

  @Test
  fun v4HttpResponseUsesTvdbPayloadAndMillisecondBounds() = runBlocking {
    val body = """
      {
        "tvdb_id": 77889,
        "type": "tv",
        "season": 2,
        "episode": 7,
        "intro": [{"start_ms": 1250, "end_ms": 45250}],
        "credits": [{"start_ms": 121000, "end_ms": 145500}]
      }
    """.trimIndent()
    val client = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
      Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
        .code(200).message("OK")
        .body(body.toResponseBody("application/json".toMediaType())).build()
    }).build()
    val segments = IntroDbRepository(client, Json).getTheIntroDbSegments(
      tmdbId = 123, mediaType = "tv", season = 2, episode = 7, mapping = "official",
    ).getOrThrow()
    assertEquals(listOf("intro", "credits"), segments.map { it.segmentType })
    assertEquals(1.25, segments[0].normalizedStart, 0.0)
    assertEquals(45.25, segments[0].normalizedEnd, 0.0)
    assertEquals(121.0, segments[1].normalizedStart, 0.0)
    assertEquals(145.5, segments[1].normalizedEnd, 0.0)
  }

  @Test
  fun lookupSegmentsExplicitTmdbPreservesMappingInOutgoingUrl() = runBlocking {
    val requests = mutableListOf<String>()
    val client = lookupClient(requests)
    val outcome = lookupRepository(client).lookupSegments(
      IntroDbLookupRequest(
        mediaTitle = "Example Show",
        tmdbId = 123,
        mediaType = "tv",
        season = 2,
        episode = 7,
        provider = IntroSegmentProvider.THE_INTRO_DB,
        mapping = "official",
      ),
    )

    assertTrue(outcome is IntroDbLookupOutcome.Loaded)
    assertEquals("https://api.theintrodb.org/v4/media?tmdb_id=123&season=2&episode=7&mapping=official", requests.single())
  }

  @Test
  fun lookupSegmentsExplicitImdbPreservesMappingInOutgoingUrl() = runBlocking {
    val requests = mutableListOf<String>()
    val outcome = lookupRepository(lookupClient(requests)).lookupSegments(
      IntroDbLookupRequest(
        mediaTitle = "Example Show",
        imdbId = "tt1234567",
        mediaType = "tv",
        season = 2,
        episode = 7,
        provider = IntroSegmentProvider.THE_INTRO_DB,
        mapping = "official",
      ),
    )

    assertTrue(outcome is IntroDbLookupOutcome.Loaded)
    assertEquals("https://api.theintrodb.org/v4/media?imdb_id=tt1234567&season=2&episode=7&mapping=official", requests.single())
  }

  @Test
  fun lookupSegmentsTmdbSearchFallbackPreservesMappingInOutgoingUrl() = runBlocking {
    val requests = mutableListOf<String>()
    val client = lookupClient(requests, includeTmdbSearch = true)
    val outcome = lookupRepository(client).lookupSegments(
      IntroDbLookupRequest(
        mediaTitle = "Fallback Show S02E07 1080p.mkv",
        mediaType = "tv",
        provider = IntroSegmentProvider.THE_INTRO_DB,
        mapping = "official",
      ),
    )

    assertTrue(outcome is IntroDbLookupOutcome.Loaded)
    assertEquals(
      listOf(
        "https://sub.wyzie.io/api/tmdb/search?q=Fallback+Show",
        "https://api.theintrodb.org/v4/media?tmdb_id=456&season=2&episode=7&mapping=official",
      ),
      requests,
    )
  }

  // Dispatch tests supply metadata directly; the production parser uses Android's LruCache.
  // The real provider selection, search fallback, HTTP request and response parsing still run.
  private fun lookupRepository(client: OkHttpClient): IntroDbRepository =
    IntroDbRepository(client, Json) {
      ParsedMediaInfo(title = "Fallback Show", season = 2, episode = 7, type = "tv")
    }

  private fun lookupClient(
    requests: MutableList<String>,
    includeTmdbSearch: Boolean = false,
  ): OkHttpClient =
    OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
      val url = chain.request().url.toString()
      requests += url
      val body =
        when {
          includeTmdbSearch && chain.request().url.host == "sub.wyzie.io" ->
            "{\"results\":[{\"id\":456,\"mediaType\":\"tv\",\"title\":\"Fallback Show\"}]}"
          else ->
            """
              {
                "tvdb_id": 77889,
                "type": "tv",
                "season": 2,
                "episode": 7,
                "intro": [{"start_ms": 1250, "end_ms": 45250}]
              }
            """.trimIndent()
        }
      Response.Builder()
        .request(chain.request())
        .protocol(Protocol.HTTP_1_1)
        .code(200)
        .message("OK")
        .body(body.toResponseBody("application/json".toMediaType()))
        .build()
    }).build()

  @Test
  fun emptyAndNotFoundResponsesProduceNoSegments() = runBlocking {
    assertTrue(repository.parseTheIntroDbMediaBody("{\"tvdb_id\": 77889, \"type\": \"movie\"}").isEmpty())

    val notFoundClient = OkHttpClient.Builder().addInterceptor { chain ->
      Response.Builder()
        .request(chain.request())
        .protocol(Protocol.HTTP_1_1)
        .code(404)
        .message("Not Found")
        .body("".toResponseBody("application/json".toMediaType()))
        .build()
    }.build()
    val notFoundRepository = IntroDbRepository(notFoundClient, Json)

    assertTrue(
      notFoundRepository.getTheIntroDbSegments(
        imdbId = "tt1234567",
        mediaType = "movie",
      ).getOrThrow().isEmpty(),
    )
  }

  @Test
  fun v4SegmentShapeUsesSegmentTypeAndMillisecondBounds() {
    val segment = IntroDbSegment(
      segmentType = "intro",
      start = 12.5,
      end = 45.0,
    )

    assertEquals("intro", segment.segmentType)
    assertTrue(segment.hasTimingBounds)
    assertEquals(12.5, segment.normalizedStart, 0.0)
    assertEquals(45.0, segment.normalizedEnd, 0.0)
  }

  @Test
  fun lookupSegmentsCancelsInFlightCallPromptlyWithoutSwallowingCancellation() = runBlocking {
    val server = MockWebServer()
    server.start()
    try {
      server.enqueue(
        MockResponse()
          .setBody("{}")
          .setHeadersDelay(30, TimeUnit.SECONDS),
      )
      val client =
        OkHttpClient.Builder()
          .addInterceptor { chain ->
            val redirected = chain.request().newBuilder().url(server.url("/v4/media")).build()
            chain.proceed(redirected)
          }
          .build()
      val repo = lookupRepository(client)
      val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
      var outcome: IntroDbLookupOutcome? = null
      val job =
        scope.launch {
          outcome =
            repo.lookupSegments(
              IntroDbLookupRequest(
                mediaTitle = "Example Show",
                tmdbId = 123,
                mediaType = "tv",
                season = 2,
                episode = 7,
                provider = IntroSegmentProvider.THE_INTRO_DB,
              ),
            )
        }
      assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
      job.cancel()
      withTimeout(3_000) { job.join() }
      assertTrue(job.isCancelled)
      assertNull(outcome)
      scope.cancel()
    } finally {
      server.shutdown()
    }
  }
}
