/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SkipMarkerResolverChaptersTest {
  private val introKeywords = listOf("intro", "opening", "op", "prologue", "cold open")
  private val outroKeywords = listOf("outro", "ending", "ed", "credits", "epilogue")
  private val recapKeywords = listOf("recap", "summary")
  private val previewKeywords = listOf("preview", "next episode")

  private fun classify(title: String?): SkipSegmentType? =
    SkipMarkerResolver.classifyTitle(
      title = title,
      introKeywords = introKeywords,
      outroKeywords = outroKeywords,
      recapKeywords = recapKeywords,
      creditsKeywords = emptyList(),
      previewKeywords = previewKeywords,
    )

  @Test
  fun classifiesCommonChapterTitles() {
    assertEquals(SkipSegmentType.INTRO, classify("Intro"))
    assertEquals(SkipSegmentType.INTRO, classify("Opening"))
    assertEquals(SkipSegmentType.OUTRO, classify("Outro"))
    assertEquals(SkipSegmentType.OUTRO, classify("Ending"))
    assertEquals(SkipSegmentType.OUTRO, classify("Credits"))
    assertEquals(SkipSegmentType.RECAP, classify("Recap"))
    assertEquals(SkipSegmentType.PREVIEW, classify("Next Episode"))
    assertEquals(null, classify("Chapter 2"))
    assertEquals(null, classify(null))
  }

  @Test
  fun resolvesChapterSegmentsWithNextChapterAsEnd() {
    val chapters =
      listOf(
        ChapterSkipMarker(title = "Intro", startSeconds = 0.0),
        ChapterSkipMarker(title = "Chapter 1", startSeconds = 90.0),
        ChapterSkipMarker(title = "Outro", startSeconds = 1300.0),
      )
    val segments = SkipMarkerResolver.resolveChapters(chapters, durationSeconds = 1400.0, ::classify)
    assertEquals(2, segments.size)
    assertEquals(SkipSegmentType.INTRO, segments[0].type)
    assertEquals(0.0, segments[0].startSeconds, 1e-6)
    assertEquals(90.0, segments[0].endSeconds, 1e-6)
    assertEquals(SkipSegmentType.OUTRO, segments[1].type)
    assertEquals(1300.0, segments[1].startSeconds, 1e-6)
    assertEquals(1400.0, segments[1].endSeconds, 1e-6)
    assertTrue(segments.all { it.source == "chapter" })
  }

  @Test
  fun usesChapterEndBoundaryForIntroThatStartsAfterColdOpen() {
    val chapters =
      listOf(
        ChapterSkipMarker(title = "Cold Open", startSeconds = 0.0),
        ChapterSkipMarker(title = "Opening", startSeconds = 120.0),
        ChapterSkipMarker(title = "Episode", startSeconds = 210.0),
      )
    val segments = SkipMarkerResolver.resolveChapters(chapters, durationSeconds = 1300.0, ::classify)
    assertEquals(2, segments.size)
    assertEquals(SkipSegmentType.INTRO, segments[1].type)
    assertEquals(120.0, segments[1].startSeconds, 1e-6)
    assertEquals(210.0, segments[1].endSeconds, 1e-6)
  }

  @Test
  fun dropsChapterFallbackOverlappingProviderMarkerAndKeepsOthers() {
    val provider = listOf(SkipSegment(SkipSegmentType.INTRO, 10.0, 80.0, "intro-skipper"))
    val chapters =
      listOf(
        SkipSegment(SkipSegmentType.INTRO, 10.0, 100.0, "chapter"),
        SkipSegment(SkipSegmentType.OUTRO, 1300.0, 1400.0, "chapter"),
      )
    val result = SkipMarkerResolver.preferProviderOverChapters(provider, chapters)
    assertEquals(listOf(1300.0), result.map { it.startSeconds })
    assertEquals(chapters, SkipMarkerResolver.preferProviderOverChapters(emptyList(), chapters))
  }

  @Test
  fun keepsApiChapterMarkersInactiveUntilProviderLookupSettles() {
    val api =
      listOf(
        ChapterSkipMarker("Intro", 10.0),
        ChapterSkipMarker("Outro", 1300.0),
      )
    val pending =
      SkipMarkerResolver.selectChapterMarkers(
        embeddedChapters = emptyList(),
        displayedChapters = api,
        apiChapters = api,
        apiMarkersAllowed = false,
      )
    assertEquals(emptyList<ChapterSkipMarker>(), pending)
    val settled =
      SkipMarkerResolver.selectChapterMarkers(
        embeddedChapters = emptyList(),
        displayedChapters = api,
        apiChapters = api,
        apiMarkersAllowed = true,
      )
    assertEquals(api, settled)
  }

  @Test
  fun combinesEmbeddedAndApiChapterMarkersWithoutDuplicates() {
    val embedded =
      listOf(
        ChapterSkipMarker("Chapter 1", 0.0),
        ChapterSkipMarker("Intro", 10.0),
      )
    val api =
      listOf(
        ChapterSkipMarker("Intro", 10.0),
        ChapterSkipMarker("Ending", 1300.0),
      )
    val combined =
      SkipMarkerResolver.selectChapterMarkers(
        embeddedChapters = embedded,
        displayedChapters = embedded,
        apiChapters = api,
        apiMarkersAllowed = true,
      )
    assertEquals(listOf(ChapterSkipMarker("Chapter 1", 0.0), ChapterSkipMarker("Intro", 10.0), ChapterSkipMarker("Ending", 1300.0)), combined)
    val masked =
      SkipMarkerResolver.selectChapterMarkers(
        embeddedChapters = embedded,
        displayedChapters = embedded,
        apiChapters = api,
        apiMarkersAllowed = false,
      )
    assertEquals(embedded, masked)
  }

  @Test
  fun gatesApiFallbackChaptersEvenWhenEmbeddedChaptersAppear() {
    val api = listOf(ChapterSkipMarker("Intro", 10.0), ChapterSkipMarker("Outro", 1300.0))
    val sources =
      SkipMarkerResolver.selectChapterSources(
        embeddedChapters = listOf(ChapterSkipMarker("Chapter 1", 0.0)),
        displayedChapters = api,
        apiChapters = api,
        apiMarkersAllowed = false,
      )
    assertEquals(emptyList<List<ChapterSkipMarker>>(), sources)
  }

  @Test
  fun resolvesEachChapterSourceAgainstItsOwnBoundaries() {
    val embedded =
      listOf(
        ChapterSkipMarker("Chapter 1", 0.0),
        ChapterSkipMarker("Intro", 10.0),
        ChapterSkipMarker("Chapter 2", 60.0),
      )
    val api =
      listOf(
        ChapterSkipMarker("Chapter 1", 0.0),
        ChapterSkipMarker("Intro", 10.0),
        ChapterSkipMarker("Chapter A", 40.0),
        ChapterSkipMarker("Chapter 2", 60.0),
      )
    val sources =
      SkipMarkerResolver.selectChapterSources(
        embeddedChapters = embedded,
        displayedChapters = embedded,
        apiChapters = api,
        apiMarkersAllowed = true,
      )
    assertEquals(2, sources.size)
    val derived =
      SkipMarkerResolver.mergeChapterSources(
        sources.flatMap { source ->
          SkipMarkerResolver.resolveChapters(
            chapters = source,
            durationSeconds = 200.0,
            classify = { title -> if (title == "Intro") SkipSegmentType.INTRO else null },
          )
        },
      )
    assertEquals(1, derived.size)
    assertEquals(10.0, derived.single().startSeconds, 0.001)
    assertEquals(60.0, derived.single().endSeconds, 0.001)
  }

  @Test
  fun keepsNonOverlappingChapterMarkerOfSameType() {
    val provider = listOf(SkipSegment(SkipSegmentType.INTRO, 10.0, 80.0, "intro-skipper"))
    val chapters = listOf(SkipSegment(SkipSegmentType.INTRO, 90.0, 120.0, "chapter"))
    assertEquals(chapters, SkipMarkerResolver.preferProviderOverChapters(provider, chapters))
  }
}
