/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.browser.networkstreaming

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EpisodeRenamePolicyTest {
  @Test
  fun cleansReleaseGroupQualityTagsAndVersionSuffix() {
    assertEquals(
      "Jujutsu Kaisen - S01E02.mkv",
      EpisodeRenamePolicy.parse("[Sokudo] Jujutsu Kaisen - S01E02 v2 [1080p].mkv"),
    )
    assertEquals(
      "Breaking Bad - S02E05 - Breakage.mp4",
      EpisodeRenamePolicy.parse("Breaking.Bad.S02E05.Breakage.720p.WEB-DL.x264.mp4"),
    )
  }

  @Test
  fun recognizesSeasonEpisodeAlternativeMarkers() {
    assertEquals("Show Name - S01E03.mkv", EpisodeRenamePolicy.parse("Show_Name_1x03_1080p.mkv"))
    assertEquals("Show Name - S01E03.mkv", EpisodeRenamePolicy.parse("Show Name Season 1 Episode 3.mkv"))
    assertEquals("Show Name - S01E12.mkv", EpisodeRenamePolicy.parse("Show.Name.EP12.1080p.mkv"))
    assertEquals("Show Name - S01E01-E02.mkv", EpisodeRenamePolicy.parse("[Group] Show Name - S01E01-E02 [1080p].mkv"))
    assertEquals("Show Name - S01E03.mkv", EpisodeRenamePolicy.parse("{Dual Audio} [Group] Show Name - S01E03.mkv"))
  }

  @Test
  fun skipsAlreadyCleanOrUnrecognizedFiles() {
    assertNull(EpisodeRenamePolicy.parse("Jujutsu Kaisen - S01E02.mkv"))
    assertNull(EpisodeRenamePolicy.parse("random movie.mkv"))
    assertNull(EpisodeRenamePolicy.parse("notes.txt"))
    assertNull(EpisodeRenamePolicy.parse(".hidden.mkv"))
  }

  @Test
  fun resolvesCollisionsAgainstExistingAndProposedNames() {
    val renames =
      EpisodeRenamePolicy.propose(
        listOf(
          "[A] Show - S01E01 [1080p].mkv",
          "[B] Show - S01E01 v2 [1080p].mkv",
          "Show - S01E02 (1080p).mkv",
        ),
      )
    assertEquals(3, renames.size)
    assertEquals("Show - S01E01.mkv", renames[0].proposedName)
    assertEquals("Show - S01E01 (2).mkv", renames[1].proposedName)
    assertEquals("Show - S01E02.mkv", renames[2].proposedName)
    assertTrue(renames.map { it.proposedName }.toSet().size == renames.size)
  }

  @Test
  fun keepsOrdinaryWordsLikeWebAndProperInShowTitles() {
    assertEquals("Dark Web - S01E01.mkv", EpisodeRenamePolicy.parse("Dark.Web.S01E01.1080p.mkv"))
    assertEquals("The Proper Way - S01E01.mkv", EpisodeRenamePolicy.parse("The.Proper.Way.S01E01.1080p.mkv"))
  }

  @Test
  fun freesAPendingOriginalOnlyWhenAllocatingItsOwnTarget() {
    val renames =
      EpisodeRenamePolicy.propose(
        listOf(
          "Show - S01E01.mkv",
          "[A] Show - S01E01 [1080p].mkv",
          "Show - S01E01 (2).mkv",
        ),
      )
    assertEquals(1, renames.size)
    assertEquals("[A] Show - S01E01 [1080p].mkv", renames[0].originalName)
    assertEquals("Show - S01E01 (3).mkv", renames[0].proposedName)
  }

  @Test
  fun avoidsOverwritingAnUnchangedExistingTarget() {
    val renames =
      EpisodeRenamePolicy.propose(
        listOf(
          "[Group] Show - S01E01 [1080p].mkv",
          "Show - S01E01.mkv",
        ),
      )
    assertEquals(1, renames.size)
    assertEquals("Show - S01E01 (2).mkv", renames[0].proposedName)
  }
}
