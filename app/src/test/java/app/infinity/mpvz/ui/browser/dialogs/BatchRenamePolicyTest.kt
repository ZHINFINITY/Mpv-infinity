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
    assertEquals(listOf("01 - Show.mkv", "02 - Show.mkv", "03 - Show.mkv"), plan.videos.map { it.newName })
    assertEquals("video_ep01_1080p.mkv", plan.videos[0].originalName)
    assertEquals(1, plan.videos[0].number)
    assertEquals(3, plan.videos[2].number)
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
  fun validatesBaseName() {
    assertEquals("Enter a base name", BatchRenamePolicy.validateBaseName("   "))
    assertEquals("Invalid base name", BatchRenamePolicy.validateBaseName(".."))
    assertEquals("Base name cannot contain dots", BatchRenamePolicy.validateBaseName("Show.Part"))
    assertEquals("Base name cannot contain dots", BatchRenamePolicy.validateBaseName("Show."))
    assertEquals("Base name contains invalid characters", BatchRenamePolicy.validateBaseName("a/b"))
    assertNull(BatchRenamePolicy.validateBaseName("Show: Season 1"))
  }
}
