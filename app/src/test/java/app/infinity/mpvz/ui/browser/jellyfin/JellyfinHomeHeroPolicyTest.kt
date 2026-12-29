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

  @Test fun emptySourcesReturnNoSlidesForFeaturedFallback() {
    assertTrue(JellyfinHomeHeroPolicy.build(emptyList(), emptyList(), emptyList()).isEmpty())
  }
}
