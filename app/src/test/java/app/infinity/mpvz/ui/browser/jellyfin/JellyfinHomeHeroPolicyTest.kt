/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */
package app.infinity.mpvz.ui.browser.jellyfin

import app.infinity.mpvz.domain.jellyfin.JellyfinItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JellyfinHomeHeroPolicyTest {
  private fun item(id: String, type: String = "Movie", seriesId: String? = null) =
    JellyfinItem(
      id = id,
      name = id,
      type = type,
      seriesId = seriesId,
    )

  @Test fun mixesSourcesAndDeduplicatesEpisodesBySeries() {
    val slides = JellyfinHomeHeroPolicy.build(
      continueWatching = listOf(
        item("ep-1", type = "Episode", seriesId = "show-a"),
        item("movie-1"),
      ),
      nextUp = listOf(
        item("ep-2", type = "Episode", seriesId = "show-a"),
        item("ep-3", type = "Episode", seriesId = "show-b"),
      ),
      recentlyAdded = (1..8).map { item("recent-$it") },
    )

    assertEquals(JellyfinHomeHeroPolicy.MAX_SLIDES, slides.size)
    assertEquals(JellyfinHomeHeroPolicy.CONTINUE_WATCHING, slides.first().label)
    assertEquals(listOf("ep-1", "movie-1"), slides.filter { it.label == JellyfinHomeHeroPolicy.CONTINUE_WATCHING }.map { it.item.id })
    assertEquals(listOf("ep-3"), slides.filter { it.label == JellyfinHomeHeroPolicy.NEXT_UP }.map { it.item.id })
    assertEquals(7, slides.count { it.label == JellyfinHomeHeroPolicy.RECENTLY_ADDED })
  }

  @Test fun backfillsFromRemainingSourcesWhenOneIsThin() {
    val slides = JellyfinHomeHeroPolicy.build(
      continueWatching = listOf(item("movie-1")),
      nextUp = emptyList(),
      recentlyAdded = (1..12).map { item("recent-$it") },
    )

    assertEquals(JellyfinHomeHeroPolicy.MAX_SLIDES, slides.size)
    assertEquals("movie-1", slides.first().item.id)
    assertEquals(JellyfinHomeHeroPolicy.CONTINUE_WATCHING, slides.first().label)
    assertEquals(9, slides.count { it.label == JellyfinHomeHeroPolicy.RECENTLY_ADDED })
  }

  @Test fun fullSourcesUseThreeTwoFiveQuota() {
    val slides = JellyfinHomeHeroPolicy.build(
      continueWatching = (1..5).map { item("continue-$it") },
      nextUp = (1..5).map { item("next-$it", type = "Episode", seriesId = "series-$it") },
      recentlyAdded = (1..8).map { item("recent-$it") },
    )

    assertEquals(JellyfinHomeHeroPolicy.MAX_SLIDES, slides.size)
    assertEquals(3, slides.count { it.label == JellyfinHomeHeroPolicy.CONTINUE_WATCHING })
    assertEquals(2, slides.count { it.label == JellyfinHomeHeroPolicy.NEXT_UP })
    assertEquals(5, slides.count { it.label == JellyfinHomeHeroPolicy.RECENTLY_ADDED })
    assertEquals(
      listOf(
        JellyfinHomeHeroPolicy.CONTINUE_WATCHING,
        JellyfinHomeHeroPolicy.NEXT_UP,
        JellyfinHomeHeroPolicy.RECENTLY_ADDED,
      ),
      slides.map { it.label }.distinct(),
    )
  }

  @Test fun nextUpClaimsOverflowSeriesAfterContinueWatchingQuota() {
    val slides = JellyfinHomeHeroPolicy.build(
      continueWatching = listOf(
        item("resume-a"),
        item("resume-b"),
        item("resume-c"),
        item("resume-d", type = "Episode", seriesId = "series-d"),
      ),
      nextUp = listOf(item("next-d", type = "Episode", seriesId = "series-d")),
      recentlyAdded = emptyList(),
    )

    assertEquals(listOf("resume-a", "resume-b", "resume-c"), slides.filter { it.label == JellyfinHomeHeroPolicy.CONTINUE_WATCHING }.map { it.item.id })
    assertEquals(listOf("next-d"), slides.filter { it.label == JellyfinHomeHeroPolicy.NEXT_UP }.map { it.item.id })
    assertTrue(slides.none { it.item.id == "resume-d" })
  }

  @Test fun videoFilterAcceptsFolderBackedSeriesAndRejectsStructuralFolders() {
    assertTrue(JellyfinHomeHeroPolicy.isVideoMedia(item("show", type = "Series").copy(isFolder = true)))
    assertTrue(JellyfinHomeHeroPolicy.isVideoMedia(item("movie")))
    assertTrue(JellyfinHomeHeroPolicy.isVideoMedia(item("ep", type = "Episode")))
    assertTrue(!JellyfinHomeHeroPolicy.isVideoMedia(item("folder", type = "Folder").copy(isFolder = true)))
    assertTrue(!JellyfinHomeHeroPolicy.isVideoMedia(item("library", type = "CollectionFolder")))
    assertTrue(!JellyfinHomeHeroPolicy.isVideoMedia(item("track", type = "Audio")))
  }

  @Test fun emptySourcesReturnNoSlidesForFeaturedFallback() {
    assertTrue(JellyfinHomeHeroPolicy.build(emptyList(), emptyList(), emptyList()).isEmpty())
  }
}
