/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.browser.jellyfin

import app.infinity.mpvz.domain.jellyfin.JellyfinItem

data class JellyfinHeroSlide(
  val item: JellyfinItem,
  val label: String,
)

/**
 * Streamyfin-style home hero mix: Continue Watching, Next Up, and Recently Added
 * share the carousel (weights 3/2/5), are deduplicated by series, and backfill
 * from the remaining groups when one source is thin.
 *
 * Quotas are applied in source order (Continue Watching, Next Up, Recently Added).
 * The first bucket that reaches a series key claims it, so after Continue Watching
 * fills its quota, an overflow resume entry can be deduplicated by a Next Up entry
 * from the same series. This quota-first precedence is intentional; see
 * JellyfinHomeHeroPolicyTest for the documented case.
 */
object JellyfinHomeHeroPolicy {
  const val MAX_SLIDES = 10
  const val CONTINUE_WATCHING = "Continue Watching"
  const val NEXT_UP = "Next Up"
  const val RECENTLY_ADDED = "Recently Added"
  const val FEATURED = "Featured"

  private const val CONTINUE_QUOTA = 3
  private const val NEXT_UP_QUOTA = 2
  private const val RECENT_QUOTA = 5

  /** Series are folder-backed in Jellyfin responses, so accept them before the folder guard. */
  fun isVideoMedia(item: JellyfinItem): Boolean {
    if (item.type == "Series" || item.isSeries || item.type == "Movie" ||
      item.type == "Episode" || item.type == "Video" || item.type == "Season"
    ) {
      return true
    }
    if (item.isAudio || item.type == "MusicAlbum" || item.type == "Audio" ||
      item.type == "MusicArtist" || item.type == "CollectionFolder"
    ) {
      return false
    }
    return !item.isFolder && item.type != "Folder"
  }

  fun build(
    continueWatching: List<JellyfinItem>,
    nextUp: List<JellyfinItem>,
    recentlyAdded: List<JellyfinItem>,
  ): List<JellyfinHeroSlide> {
    val buckets = listOf(
      Bucket(CONTINUE_WATCHING, CONTINUE_QUOTA, continueWatching),
      Bucket(NEXT_UP, NEXT_UP_QUOTA, nextUp),
      Bucket(RECENTLY_ADDED, RECENT_QUOTA, recentlyAdded),
    )
    val seen = mutableSetOf<String>()
    val result = mutableListOf<JellyfinHeroSlide>()
    val cursors = IntArray(buckets.size)

    fun takeFrom(index: Int): Boolean {
      val bucket = buckets[index]
      while (cursors[index] < bucket.items.size) {
        val item = bucket.items[cursors[index]]
        cursors[index] += 1
        if (!seen.add(heroKey(item))) continue
        result += JellyfinHeroSlide(item, bucket.label)
        return true
      }
      return false
    }

    for (index in buckets.indices) {
      val quota = buckets[index].quota
      var taken = 0
      while (taken < quota && result.size < MAX_SLIDES) {
        if (!takeFrom(index)) break
        taken += 1
      }
    }

    var progressed = true
    while (result.size < MAX_SLIDES && progressed) {
      progressed = false
      for (index in buckets.indices) {
        if (result.size >= MAX_SLIDES) break
        if (takeFrom(index)) progressed = true
      }
    }

    return result.sortedBy { slide ->
      when (slide.label) {
        CONTINUE_WATCHING -> 0
        NEXT_UP -> 1
        else -> 2
      }
    }
  }

  private fun heroKey(item: JellyfinItem): String =
    when {
      item.type == "Episode" && !item.seriesId.isNullOrBlank() -> "series_${item.seriesId}"
      item.isSeries -> "series_${item.id}"
      item.type == "Season" && !item.seriesId.isNullOrBlank() -> "series_${item.seriesId}"
      else -> "item_${item.id}"
    }

  private data class Bucket(
    val label: String,
    val quota: Int,
    val items: List<JellyfinItem>,
  )
}
