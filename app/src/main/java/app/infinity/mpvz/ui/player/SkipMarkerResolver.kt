/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import java.util.Locale
import kotlin.math.abs

internal data class ChapterSkipMarker(
  val title: String?,
  val startSeconds: Double,
)

internal data class ProviderSkipMarker(
  val type: String?,
  val startSeconds: Double?,
  val endSeconds: Double?,
)

/** Shared, deterministic skip-marker rules kept independent from mpv and Android lifecycle state. */
internal object SkipMarkerResolver {
  private const val DUPLICATE_TOLERANCE_SECONDS = 0.001
  private const val EOF_SEEK_GUARD_SECONDS = 0.25

  fun parseCustomKeywords(value: String): List<String> =
    value
      .split(Regex("""[,;\n\r]+"""))
      .map(String::trim)
      .filter(String::isNotEmpty)

  fun classifyTitle(
    title: String?,
    introKeywords: List<String>,
    outroKeywords: List<String>,
    recapKeywords: List<String>,
    creditsKeywords: List<String>,
    previewKeywords: List<String>,
  ): SkipSegmentType? {
    if (title.isNullOrBlank()) return null
    val lowered = title.lowercase(Locale.ROOT)
    val normalizedLatin = lowered.replace(Regex("""[^a-z0-9]+"""), " ").trim()
    val compactLatin = normalizedLatin.replace(" ", "")
    val compactRaw = lowered.replace(Regex("""[\s\p{Punct}・_]+"""), "")

    fun hasKeyword(keywords: List<String>): Boolean =
      keywords.any { rawKeyword ->
        val keyword = rawKeyword.lowercase(Locale.ROOT).trim()
        when {
          keyword.isEmpty() -> false
          keyword.matches(Regex("""[a-z0-9]+""")) ->
            normalizedLatin.contains(Regex("""(?:^|\s)${Regex.escape(keyword)}(?:\s|$)""")) ||
              (keyword.length >= 4 && compactLatin.contains(keyword))
          else -> compactRaw.contains(keyword.replace(" ", ""))
        }
      }

    val hasIntro = hasKeyword(introKeywords)
    val hasRecap = hasKeyword(recapKeywords)
    val hasCredits = hasKeyword(creditsKeywords)
    val hasPreview = hasKeyword(previewKeywords)
    val hasOutro = hasKeyword(outroKeywords)
    return when {
      hasRecap -> SkipSegmentType.RECAP
      hasCredits -> SkipSegmentType.CREDITS
      hasPreview -> SkipSegmentType.PREVIEW
      hasOutro && !hasIntro -> SkipSegmentType.OUTRO
      hasIntro -> SkipSegmentType.INTRO
      else -> null
    }
  }

  fun resolveChapters(
    chapters: List<ChapterSkipMarker>,
    durationSeconds: Double,
    classify: (String?) -> SkipSegmentType?,
  ): List<SkipSegment> {
    if (!durationSeconds.isFinite() || durationSeconds <= 0.0) return emptyList()

    val orderedChapters =
      chapters
        .filter { marker ->
          marker.startSeconds.isFinite() &&
            marker.startSeconds >= 0.0 &&
            marker.startSeconds < durationSeconds
        }.sortedBy(ChapterSkipMarker::startSeconds)

    return orderedChapters.mapIndexedNotNull { index, marker ->
      val type = classify(marker.title) ?: return@mapIndexedNotNull null
      val nextStart =
        orderedChapters
          .asSequence()
          .drop(index + 1)
          .map(ChapterSkipMarker::startSeconds)
          .firstOrNull { it > marker.startSeconds }
      val endSeconds = (nextStart ?: durationSeconds).coerceAtMost(durationSeconds)
      if (endSeconds <= marker.startSeconds) return@mapIndexedNotNull null

      SkipSegment(
        type = type,
        startSeconds = marker.startSeconds,
        endSeconds = endSeconds,
        source = "chapter",
      )
    }
  }

  fun resolveProviderSegment(
    segmentType: String?,
    startSeconds: Double?,
    endSeconds: Double?,
    durationSeconds: Double,
    source: String,
  ): SkipSegment? {
    val finiteStart = startSeconds?.takeIf { it.isFinite() }
    val finiteEnd = endSeconds?.takeIf { it.isFinite() }
    if (finiteStart == null && finiteEnd == null) return null
    val start = finiteStart?.coerceAtLeast(0.0) ?: 0.0
    val end =
      finiteEnd
        ?: durationSeconds.takeIf { it.isFinite() && it > start }
        ?: return null
    val normalizedEnd =
      if (durationSeconds.isFinite() && durationSeconds > 0.0) {
        end.coerceAtMost(durationSeconds)
      } else {
        end
      }
    if (normalizedEnd <= start) return null

    val loweredType = segmentType?.lowercase(Locale.ROOT).orEmpty().trim()
    val type =
      when {
        "recap" in loweredType || "summary" in loweredType -> SkipSegmentType.RECAP
        "credit" in loweredType -> SkipSegmentType.CREDITS
        "preview" in loweredType || "next" in loweredType -> SkipSegmentType.PREVIEW
        "sponsor" in loweredType -> SkipSegmentType.SPONSOR
        "out" in loweredType ||
          "ending" in loweredType ||
          "ed" == loweredType ||
          "mixed-ed" in loweredType -> SkipSegmentType.OUTRO
        else -> SkipSegmentType.INTRO
      }
    return SkipSegment(
      type = type,
      startSeconds = start,
      endSeconds = normalizedEnd,
      source = source,
    )
  }

  fun resolveProviderSegments(
    markers: List<ProviderSkipMarker>,
    durationSeconds: Double,
    source: String,
  ): List<SkipSegment> {
    val ordered =
      markers
        .filter { marker ->
          marker.startSeconds?.isFinite() == true || marker.endSeconds?.isFinite() == true
        }.sortedBy { marker -> marker.startSeconds?.takeIf { it.isFinite() } ?: 0.0 }

    return ordered.mapIndexedNotNull { index, marker ->
      val start = marker.startSeconds?.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
      val nextStart =
        ordered
          .asSequence()
          .drop(index + 1)
          .mapNotNull(ProviderSkipMarker::startSeconds)
          .filter { it.isFinite() }
          .firstOrNull { it > start }
      resolveProviderSegment(
        segmentType = marker.type,
        startSeconds = marker.startSeconds,
        endSeconds = marker.endSeconds ?: nextStart,
        durationSeconds = durationSeconds,
        source = source,
      )
    }
  }

  fun selectChapterMarkers(
    embeddedChapters: List<ChapterSkipMarker>,
    displayedChapters: List<ChapterSkipMarker>,
    apiChapters: List<ChapterSkipMarker>,
    apiMarkersAllowed: Boolean,
  ): List<ChapterSkipMarker> =
    selectChapterSources(embeddedChapters, displayedChapters, apiChapters, apiMarkersAllowed).flatten().distinct()

  /**
   * Returns chapter sources that must be resolved separately, so each source's chapters bound its
   * own skip intervals instead of another source's chapter start cutting an interval short.
   */
  fun selectChapterSources(
    embeddedChapters: List<ChapterSkipMarker>,
    displayedChapters: List<ChapterSkipMarker>,
    apiChapters: List<ChapterSkipMarker>,
    apiMarkersAllowed: Boolean,
  ): List<List<ChapterSkipMarker>> {
    val activeApiChapters = if (apiMarkersAllowed) apiChapters else emptyList()
    val displayedActive =
      if (apiMarkersAllowed || displayedChapters != apiChapters) displayedChapters else emptyList()
    val displaySource =
      when {
        embeddedChapters.isNotEmpty() -> displayedActive.distinct()
        displayedChapters.isNotEmpty() && displayedChapters != apiChapters -> displayedChapters.distinct()
        else -> emptyList()
      }
    val apiSource = activeApiChapters.distinct().takeIf { it != displaySource }.orEmpty()
    return listOf(displaySource, apiSource).filter { it.isNotEmpty() }
  }

  fun preferProviderOverChapters(
    providerSegments: List<SkipSegment>,
    chapterSegments: List<SkipSegment>,
  ): List<SkipSegment> {
    if (providerSegments.isEmpty()) return chapterSegments
    return chapterSegments.filterNot { chapter ->
      providerSegments.any { provider ->
        provider.startSeconds < chapter.endSeconds && chapter.startSeconds < provider.endSeconds
      }
    }
  }

  fun merge(segments: Iterable<SkipSegment>): List<SkipSegment> {
    val merged = mutableListOf<SkipSegment>()
    segments
      .filter { segment ->
        segment.startSeconds.isFinite() &&
          segment.endSeconds.isFinite() &&
          segment.startSeconds >= 0.0 &&
          segment.isValid
      }.sortedWith(
        compareBy<SkipSegment>(SkipSegment::startSeconds)
          .thenBy(SkipSegment::endSeconds)
          .thenBy { it.type.ordinal },
      ).forEach { candidate ->
        val duplicate =
          merged.any { existing ->
            existing.type == candidate.type &&
              abs(existing.startSeconds - candidate.startSeconds) <= DUPLICATE_TOLERANCE_SECONDS &&
              abs(existing.endSeconds - candidate.endSeconds) <= DUPLICATE_TOLERANCE_SECONDS
          }
        if (!duplicate) merged += candidate
      }
    return merged
  }

  /** Coalesces overlapping same-type segments produced by separate chapter sources. */
  fun mergeChapterSources(segments: Iterable<SkipSegment>): List<SkipSegment> {
    val result = mutableListOf<SkipSegment>()
    for (segment in merge(segments)) {
      val overlappingIndex =
        result.indexOfFirst { existing ->
          existing.type == segment.type &&
            existing.startSeconds < segment.endSeconds &&
            segment.startSeconds < existing.endSeconds
        }
      if (overlappingIndex >= 0) {
        val existing = result[overlappingIndex]
        result[overlappingIndex] =
          existing.copy(
            startSeconds = minOf(existing.startSeconds, segment.startSeconds),
            endSeconds = maxOf(existing.endSeconds, segment.endSeconds),
          )
      } else {
        result += segment
      }
    }
    return result.sortedWith(
      compareBy<SkipSegment>(SkipSegment::startSeconds)
        .thenBy(SkipSegment::endSeconds)
        .thenBy { it.type.ordinal },
    )
  }

  /** Avoids seeking to mpv's exact EOF while still allowing a final marker to be skipped. */
  fun seekTarget(
    segment: SkipSegment,
    durationSeconds: Double,
  ): Double {
    if (!durationSeconds.isFinite() || durationSeconds <= 0.0) return segment.endSeconds
    val endSeconds = segment.endSeconds.coerceAtMost(durationSeconds)
    if (endSeconds < durationSeconds) return endSeconds

    val guardedTarget = durationSeconds - EOF_SEEK_GUARD_SECONDS
    return if (guardedTarget > segment.startSeconds) {
      guardedTarget
    } else {
      segment.startSeconds + ((durationSeconds - segment.startSeconds) / 2.0)
    }.coerceIn(segment.startSeconds, endSeconds)
  }
}
