/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.browser.dialogs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchRenamePolicyTest {
  private fun video(name: String, key: String = name, dir: String = "/tv/show") =
    BatchRenamePolicy.SourceFile(key = key, fileName = name, directory = dir)

  private fun subtitle(name: String, key: String = name, dir: String = "/tv/show") =
    BatchRenamePolicy.SourceFile(key = key, fileName = name, directory = dir)

  @Test
  fun numbersVideosNaturallyWithBaseName() {
    val plan =
      BatchRenamePolicy.buildPlan(
        videos =
          listOf(
            video("video_ep10_1080p.mkv"),
            video("video_ep02_1080p.mkv"),
            video("video_ep01_1080p.mkv"),
          ),
        subtitles = emptyList(),
        baseName = "Show",
      )
    assertEquals(listOf("01 - Show.mkv", "02 - Show.mkv", "10 - Show.mkv"), plan.videos.map { it.newName })
    assertEquals("video_ep01_1080p.mkv", plan.videos[0].originalName)
    assertEquals(1, plan.videos[0].number)
    assertEquals(10, plan.videos[2].number)
  }

  @Test
  fun pairsSubtitlesKeepingLanguageSuffix() {
    val plan =
      BatchRenamePolicy.buildPlan(
        videos = listOf(video("video_ep01_1080p.mkv"), video("video_ep02_1080p.mkv")),
        subtitles =
          listOf(
            subtitle("video_ep02_1080p.en.srt"),
            subtitle("video_ep01_1080p.srt"),
            subtitle("video_ep01_1080p_el.ass"),
          ),
        baseName = "Show",
      )
    assertEquals(
      listOf("01 - Show.srt", "01 - Show_el.ass", "02 - Show.en.srt"),
      plan.subtitles.map { it.newName },
    )
    assertEquals(listOf(1, 1, 2), plan.subtitles.map { it.number })
    assertEquals("video_ep01_1080p.mkv", plan.subtitles.first().pairedVideoKey)
  }

  @Test
  fun ignoresSubtitlesWithoutMatchingVideoOrFolder() {
    val plan =
      BatchRenamePolicy.buildPlan(
        videos = listOf(video("ep01.mkv")),
        subtitles =
          listOf(
            subtitle("unrelated.srt"),
            subtitle("ep01.en.srt", dir = "/other/folder"),
          ),
        baseName = "Show",
      )
    assertTrue(plan.subtitles.isEmpty())
  }

  @Test
  fun subtitleMatchedToMostSpecificVideo() {
    val plan =
      BatchRenamePolicy.buildPlan(
        videos = listOf(video("show.mkv"), video("show.en.mkv")),
        subtitles = listOf(subtitle("show.en.srt")),
        baseName = "Base",
      )
    assertEquals("show.en.mkv", plan.subtitles.single().pairedVideoKey)
  }

  @Test
  fun resolvesCollisionsAgainstExistingFilesAndEachOther() {
    val plan =
      BatchRenamePolicy.buildPlan(
        videos = listOf(video("a.mkv"), video("b.mkv")),
        subtitles = emptyList(),
        baseName = "Show",
        existingNamesByDirectory = mapOf("/tv/show" to setOf("01 - Show.mkv")),
      )
    assertEquals(listOf("01 - Show (2).mkv", "02 - Show.mkv"), plan.videos.map { it.newName })
  }

  @Test
  fun unchangedNameDoesNotNeedRename() {
    val plan =
      BatchRenamePolicy.buildPlan(
        videos = listOf(video("01 - Show.mkv"), video("b.mkv")),
        subtitles = emptyList(),
        baseName = "Show",
      )
    assertEquals("01 - Show.mkv", plan.videos[0].newName)
    assertEquals(false, plan.videos[0].needsRename)
    assertEquals("02 - Show.mkv", plan.videos[1].newName)
  }

  @Test
  fun blankBaseUsesPlaceholderForPreview() {
    val plan =
      BatchRenamePolicy.buildPlan(
        videos = listOf(video("ep01.mkv")),
        subtitles = emptyList(),
        baseName = "  ",
      )
    assertEquals("01 - [New Base Name].mkv", plan.videos.single().newName)
    assertTrue(plan.videos.single().needsRename)
  }

  @Test
  fun padWidthGrowsForLargeBatches() {
    val videos = (1..100).map { video("v$it.mkv") }
    val plan = BatchRenamePolicy.buildPlan(videos, emptyList(), "Show")
    assertEquals("001 - Show.mkv", plan.videos.first().newName)
    assertEquals("100 - Show.mkv", plan.videos.last().newName)
  }

  @Test
  fun trimsBasesWhenExtractingLanguageSuffix() {
    val plan =
      BatchRenamePolicy.buildPlan(
        videos = listOf(video("Movie .mkv")),
        subtitles = listOf(subtitle("Movie.eng.srt")),
        baseName = "Show",
      )
    assertEquals("01 - Show.mkv", plan.videos.single().newName)
    assertEquals("01 - Show.eng.srt", plan.subtitles.single().newName)
  }

  @Test
  fun subtitleCollisionMovesWholeGroupWithoutBreakingPairing() {
    val plan =
      BatchRenamePolicy.buildPlan(
        videos = listOf(video("a.mkv")),
        subtitles = listOf(subtitle("a.en.srt"), subtitle("a.fr.srt")),
        baseName = "Show",
        existingNamesByDirectory = mapOf("/tv/show" to setOf("01 - Show.en.srt")),
      )
    assertEquals("01 - Show (2).mkv", plan.videos.single().newName)
    assertEquals(
      listOf("01 - Show (2).en.srt", "01 - Show (2).fr.srt"),
      plan.subtitles.map { it.newName },
    )
    plan.subtitles.forEach { subtitle ->
      assertTrue(
        app.infinity.mpvz.utils.media.SubtitleFilenameMatcher.matches(
          subtitle.newName,
          plan.videos.single().newName,
        ),
      )
    }
  }

  @Test
  fun excludesDuplicateNormalizedSubtitleTargets() {
    val plan =
      BatchRenamePolicy.buildPlan(
        videos = listOf(video("a.mkv")),
        subtitles = listOf(subtitle("a.srt"), subtitle("a .srt")),
        baseName = "Show",
      )
    assertEquals("01 - Show.mkv", plan.videos.single().newName)
    assertEquals(1, plan.subtitles.size)
    assertEquals("01 - Show.srt", plan.subtitles.single().newName)
  }

  @Test
  fun reportsConflictWhenStemAllocationIsExhausted() {
    val taken =
      buildSet {
        add("01 - Show.mkv")
        for (i in 2..10_000) add("01 - Show ($i).mkv")
      }
    val plan =
      BatchRenamePolicy.buildPlan(
        videos = listOf(video("a.mkv")),
        subtitles = emptyList(),
        baseName = "Show",
        existingNamesByDirectory = mapOf("/tv/show" to taken),
      )
    val conflictRow = plan.videos.single()
    assertEquals("a.mkv", conflictRow.originalName)
    assertEquals("a.mkv", conflictRow.newName)
    assertEquals(false, conflictRow.needsRename)
    assertTrue(conflictRow.conflict?.contains("a.mkv") == true)
    assertEquals(1, plan.conflicts.size)
    assertEquals("a.mkv", plan.conflicts.single().originalName)
    assertTrue(plan.conflicts.single().message.contains("a.mkv"))
  }

  @Test
  fun leavesSubtitleSharedWithUnselectedSiblingVideoUnchanged() {
    val plan =
      BatchRenamePolicy.buildPlan(
        videos = listOf(video("ep01.mkv")),
        subtitles = listOf(subtitle("ep01.en.srt"), subtitle("ep01.fr.srt")),
        baseName = "Show",
        siblingVideoNamesByDirectory = mapOf("/tv/show" to setOf("ep01.mkv", "ep01.en.mkv")),
      )
    assertEquals(listOf("01 - Show.fr.srt"), plan.subtitles.map { it.newName })
    val conflict = plan.conflicts.single()
    assertEquals("ep01.en.srt", conflict.originalName)
    assertTrue(conflict.message.contains("ep01.en.mkv"))
  }

  @Test
  fun subtitleWithUnselectedSameStemVideoIsNotRenamed() {
    val plan =
      BatchRenamePolicy.buildPlan(
        videos = listOf(video("a.mkv")),
        subtitles = listOf(subtitle("a.srt")),
        baseName = "Show",
        siblingVideoNamesByDirectory = mapOf("/tv/show" to setOf("a.mkv", "a.mp4")),
      )
    assertTrue(plan.subtitles.isEmpty())
    assertEquals(1, plan.conflicts.size)
    assertTrue(plan.conflicts.single().message.contains("a.mp4"))
  }

  @Test
  fun usesRealSeasonAndEpisodeInsteadOfFileOrder() {
    val plan =
      BatchRenamePolicy.buildPlan(
        videos =
          listOf(
            video("Zero no Tsukaima S3 - 02.mkv"),
            video("Zero no Tsukaima S3 - 01.mkv"),
          ),
        subtitles = emptyList(),
        baseName = "mody",
      )
    assertEquals(listOf("01 - S3-mody.mkv", "02 - S3-mody.mkv"), plan.videos.map { it.newName })
    assertEquals(3, plan.videos.first().season)
    assertEquals(1, plan.videos.first().episode)
  }

  @Test
  fun recognizesAlternativeEpisodeMarkersAndIgnoresQualityNumbers() {
    val plan =
      BatchRenamePolicy.buildPlan(
        videos =
          listOf(
            video("Show Season 3 Episode 5.mkv"),
            video("Show 3x06.mkv"),
            video("Show Season 3 EP 07 1080p x265 10bit.mkv"),
            video("Show 3rd Season - 08 2024.mkv"),
            video("Show الموسم 3 - 09.mkv"),
            video("3Show - 10.mkv"),
          ),
        subtitles = emptyList(),
        baseName = "Show",
        format = BatchRenamePolicy.NameFormat.BASE_SXE,
      )
    val byOriginal = plan.videos.associate { it.originalName to it.newName }
    assertEquals(6, byOriginal.size)
    assertEquals("Show - S03E05.mkv", byOriginal.getValue("Show Season 3 Episode 5.mkv"))
    assertEquals("Show - S03E06.mkv", byOriginal.getValue("Show 3x06.mkv"))
    assertEquals("Show - S03E07.mkv", byOriginal.getValue("Show Season 3 EP 07 1080p x265 10bit.mkv"))
    assertEquals("Show - S03E08.mkv", byOriginal.getValue("Show 3rd Season - 08 2024.mkv"))
    assertEquals("Show - S03E09.mkv", byOriginal.getValue("Show الموسم 3 - 09.mkv"))
    assertEquals("Show - S03E10.mkv", byOriginal.getValue("3Show - 10.mkv"))
  }

  @Test
  fun reopensDefaultFormattedNamesIdempotently() {
    val plan =
      BatchRenamePolicy.buildPlan(
        videos =
          listOf(
            video("05 - S1-Show.mkv"),
            video("07 - Show.mkv"),
          ),
        subtitles = emptyList(),
        baseName = "Show",
      )
    val byOriginal = plan.videos.associate { it.originalName to it.newName }
    assertEquals("05 - S1-Show.mkv", byOriginal.getValue("05 - S1-Show.mkv"))
    assertEquals("07 - Show.mkv", byOriginal.getValue("07 - Show.mkv"))
    assertTrue(plan.videos.none { it.needsRename })
  }

  @Test
  fun specialsDoNotShiftNormalFallbackNumbers() {
    val plan =
      BatchRenamePolicy.buildPlan(
        videos =
          listOf(
            video("a NCOP.mkv"),
            video("b.mkv"),
            video("c.mkv"),
          ),
        subtitles = emptyList(),
        baseName = "Show",
      )
    val byOriginal = plan.videos.associate { it.originalName to it.newName }
    assertEquals("NCOP 01 - Show.mkv", byOriginal.getValue("a NCOP.mkv"))
    assertEquals("01 - Show.mkv", byOriginal.getValue("b.mkv"))
    assertEquals("02 - Show.mkv", byOriginal.getValue("c.mkv"))
  }

  @Test
  fun keepsExplicitSeasonZeroDistinctFromSeasonOne() {
    val plan =
      BatchRenamePolicy.buildPlan(
        videos = listOf(video("Show.S00E01.mkv"), video("Show.S01E01.mkv")),
        subtitles = emptyList(),
        baseName = "Show",
      )
    val byOriginal = plan.videos.associate { it.originalName to it }
    assertEquals(0, byOriginal.getValue("Show.S00E01.mkv").season)
    assertEquals("01 - S0-Show.mkv", byOriginal.getValue("Show.S00E01.mkv").newName)
    assertEquals(1, byOriginal.getValue("Show.S01E01.mkv").season)
    assertEquals("01 - S1-Show.mkv", byOriginal.getValue("Show.S01E01.mkv").newName)
  }

  @Test
  fun numbersSpecialsSeparatelyFromEpisodes() {
    val plan =
      BatchRenamePolicy.buildPlan(
        videos =
          listOf(
            video("Show S01E01.mkv"),
            video("Show S01E02.mkv"),
            video("Show S01 NCOP.mkv"),
            video("Show S01 OVA 02.mkv"),
          ),
        subtitles = emptyList(),
        baseName = "Show",
      )
    val byOriginal = plan.videos.associateBy { it.originalName }
    assertEquals("01 - S1-Show.mkv", byOriginal.getValue("Show S01E01.mkv").newName)
    assertEquals("02 - S1-Show.mkv", byOriginal.getValue("Show S01E02.mkv").newName)
    assertEquals("NCOP 01 - S1-Show.mkv", byOriginal.getValue("Show S01 NCOP.mkv").newName)
    assertEquals("OVA 02 - S1-Show.mkv", byOriginal.getValue("Show S01 OVA 02.mkv").newName)
  }

  @Test
  fun pairsDifferentlyNamedSubtitleByUniqueSeasonEpisodeAndKeepsLanguage() {
    val plan =
      BatchRenamePolicy.buildPlan(
        videos = listOf(video("Show.S01E05.1080p.mkv")),
        subtitles = listOf(subtitle("Other.Name.S01E05.ar.srt")),
        baseName = "Show",
      )
    assertEquals("05 - S1-Show.mkv", plan.videos.single().newName)
    assertEquals("05 - S1-Show.ar.srt", plan.subtitles.single().newName)
    assertEquals("Show.S01E05.1080p.mkv", plan.subtitles.single().pairedVideoKey)
  }

  @Test
  fun leavesAmbiguousDifferentlyNamedSubtitleUnchanged() {
    val plan =
      BatchRenamePolicy.buildPlan(
        videos =
          listOf(
            video("Show.S01E01.1080p.mkv"),
            video("Show.S01E01.720p.mkv"),
          ),
        subtitles = listOf(subtitle("Other.S01E01.ar.srt")),
        baseName = "Show",
      )
    assertTrue(plan.subtitles.isEmpty())
    assertTrue(plan.conflicts.single().message.contains("more than one video"))
  }

  @Test
  fun suffixlessLeadingNumberSubtitleDoesNotKeepTitleAsSuffix() {
    val plan =
      BatchRenamePolicy.buildPlan(
        videos = listOf(video("Show.S01E05.mkv")),
        subtitles = listOf(subtitle("05 - S1-Up.srt")),
        baseName = "New",
      )
    assertEquals("05 - S1-New.mkv", plan.videos.single().newName)
    assertEquals("05 - S1-New.srt", plan.subtitles.single().newName)
  }

  @Test
  fun leavesDifferentlyNamedSubtitleWithInvalidSuffixUnchanged() {
    val plan =
      BatchRenamePolicy.buildPlan(
        videos = listOf(video("Show.S01E02.mkv")),
        subtitles =
          listOf(
            subtitle("Show.S01E02.en.alt.srt"),
            subtitle("Other.S01E02.alt.en.srt"),
          ),
        baseName = "Show",
      )
    assertTrue(plan.subtitles.isEmpty())
  }

  @Test
  fun pairsFullLanguageSuffixSubtitlesAfterRenameWithNumberBase() {
    val plan =
      BatchRenamePolicy.buildPlan(
        videos = listOf(video("Show.S01E05.mkv"), video("Show.S02E05.mkv")),
        subtitles =
          listOf(
            subtitle("Other.S01E05.english.srt"),
            subtitle("Other.S02E05.english.srt"),
          ),
        baseName = "Show",
        format = BatchRenamePolicy.NameFormat.NUMBER_BASE,
      )
    assertEquals(
      listOf("05 - Show.mkv", "05 - Show (2).mkv"),
      plan.videos.map { it.newName },
    )
    assertEquals(
      listOf("05 - Show.english.srt", "05 - Show (2).english.srt"),
      plan.subtitles.map { it.newName },
    )
    plan.subtitles.forEach { row ->
      val video = plan.videos.first { it.key == row.pairedVideoKey }
      assertTrue(
        app.infinity.mpvz.utils.media.SubtitleFilenameMatcher.matches(row.newName, video.newName),
      )
    }
  }

  @Test
  fun manualSeasonOffsetAndFormatAreApplied() {
    val plan =
      BatchRenamePolicy.buildPlan(
        videos = listOf(video("Show - 01.mkv"), video("Show - 02.mkv")),
        subtitles = emptyList(),
        baseName = "Show",
        manualSeason = 0,
        episodeOffset = 10,
        format = BatchRenamePolicy.NameFormat.NUMBER_BASE,
      )
    assertEquals(listOf("11 - Show.mkv", "12 - Show.mkv"), plan.videos.map { it.newName })

    val forcedSeason =
      BatchRenamePolicy.buildPlan(
        videos = listOf(video("Show - 01.mkv")),
        subtitles = emptyList(),
        baseName = "Show",
        manualSeason = 4,
      )
    assertEquals("01 - S4-Show.mkv", forcedSeason.videos.single().newName)
  }

  @Test
  fun suggestsBaseNameFromFilesThenFolder() {
    assertEquals(
      "Zero no Tsukaima",
      BatchRenamePolicy.suggestBaseName(
        listOf(
          video("Zero no Tsukaima S3 - 01.mkv"),
          video("Zero no Tsukaima S3 - 02.mkv"),
        ),
      ),
    )
    assertEquals(
      "Show",
      BatchRenamePolicy.suggestBaseName(
        listOf(video("ep01.mkv", dir = "/tv/Show/Season 3")),
      ),
    )
  }

  @Test
  fun suggestBaseNameHandlesBracketGroups() {
    assertEquals(
      "Show",
      BatchRenamePolicy.suggestBaseName(
        listOf(
          video("Show {2024} [1080p] S01E01.mkv"),
          video("Show (WEB-DL) S01E02.mkv"),
        ),
      ),
    )
  }

  @Test
  fun validatesBaseName() {
    assertEquals("Enter a base name", BatchRenamePolicy.validateBaseName("   "))
    assertEquals("Invalid base name", BatchRenamePolicy.validateBaseName(".."))
    assertEquals("Base name cannot contain dots", BatchRenamePolicy.validateBaseName("Show.Part"))
    assertEquals("Base name cannot contain dots", BatchRenamePolicy.validateBaseName("Show."))
    assertEquals("Base name contains invalid characters", BatchRenamePolicy.validateBaseName("a/b"))
    assertNull(BatchRenamePolicy.validateBaseName("Show: Season 1"))
  }
}
