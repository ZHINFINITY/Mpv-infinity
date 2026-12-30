/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.browser.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.infinity.mpvz.R

/**
 * The sort / view sheet keeps its labels as plain source strings, and the sort-type names double as
 * the keys that identify a sort type, so the sheet translates them here at render time instead of
 * holding the text in the UI. A label missing from this map is shown unchanged, that is, in English:
 * scripts/tests/existing_localization_gaps_test.py fails when a sheet label is not mapped here.
 */
@Composable
fun sortSheetText(source: String): String =
  when (source) {
    "Sort by" -> stringResource(R.string.sort_sheet_sort_by)
    "View Mode" -> stringResource(R.string.sort_sheet_view_mode)
    "Folder" -> stringResource(R.string.ui_folder)
    "Tree" -> stringResource(R.string.sort_sheet_tree)
    "Library" -> stringResource(R.string.sort_sheet_library)
    "Layout" -> stringResource(R.string.playlist_layout)
    "List" -> stringResource(R.string.playlist_view_list)
    "Grid" -> stringResource(R.string.playlist_view_grid)
    "Only for folder list" -> stringResource(R.string.sort_sheet_only_folder_list)
    "Only for video list" -> stringResource(R.string.sort_sheet_only_video_list)
    "Full Name" -> stringResource(R.string.sort_sheet_full_name)
    "Path" -> stringResource(R.string.sort_sheet_path)
    "Total Media" -> stringResource(R.string.sort_sheet_total_media)
    "Total Duration" -> stringResource(R.string.sort_sheet_total_duration)
    "Folder Size" -> stringResource(R.string.sort_sheet_folder_size)
    "Date" -> stringResource(R.string.sort_sheet_date)
    "Manual Grid Columns" -> stringResource(R.string.sort_sheet_manual_grid_columns)
    "Folder Thumbnails" -> stringResource(R.string.sort_sheet_folder_thumbnails)
    "Video Thumbnails" -> stringResource(R.string.sort_sheet_video_thumbnails)
    "Thumbnails" -> stringResource(R.string.sort_sheet_thumbnails)
    "Center Titles" -> stringResource(R.string.sort_sheet_center_titles)
    "Extension" -> stringResource(R.string.sort_sheet_extension)
    "Duration" -> stringResource(R.string.ui_duration)
    "Subtitle Indicator" -> stringResource(R.string.sort_sheet_subtitle_indicator)
    "Subtitle" -> stringResource(R.string.sort_sheet_subtitle)
    "Size" -> stringResource(R.string.sort_sheet_size)
    "Resolution" -> stringResource(R.string.ui_resolution)
    "Framerate" -> stringResource(R.string.ui_framerate)
    "Codec support" -> stringResource(R.string.sort_sheet_codec_support)
    "Progress Bar" -> stringResource(R.string.sort_sheet_progress_bar)
    "Cover Art Size" -> stringResource(R.string.sort_sheet_cover_art_size)
    "Unplayed Only" -> stringResource(R.string.sort_sheet_unplayed_only)
    "Favorites Only" -> stringResource(R.string.sort_sheet_favorites_only)
    "Grid Columns" -> stringResource(R.string.sort_sheet_grid_columns)
    "Collapse" -> stringResource(R.string.sort_sheet_collapse)
    "Expand" -> stringResource(R.string.sort_sheet_expand)
    "Title" -> stringResource(R.string.sort_sheet_type_title)
    "Count" -> stringResource(R.string.sort_sheet_type_count)
    "Album" -> stringResource(R.string.sort_sheet_type_album)
    "Artist" -> stringResource(R.string.sort_sheet_type_artist)
    "Author" -> stringResource(R.string.sort_sheet_type_author)
    "Progress" -> stringResource(R.string.sort_sheet_type_progress)
    "Recent" -> stringResource(R.string.sort_sheet_type_recent)
    "Date Added" -> stringResource(R.string.sort_sheet_type_date_added)
    "Track Count" -> stringResource(R.string.sort_sheet_type_track_count)
    "Year" -> stringResource(R.string.sort_sheet_type_year)
    "Recently Added" -> stringResource(R.string.sort_sheet_type_recently_added)
    "Recently Played" -> stringResource(R.string.sort_sheet_type_recently_played)
    "Release Date" -> stringResource(R.string.sort_sheet_type_release_date)
    "Rating" -> stringResource(R.string.sort_sheet_type_rating)
    "Random" -> stringResource(R.string.sort_sheet_type_random)
    "Asc" -> stringResource(R.string.sort_sheet_order_asc)
    "Desc" -> stringResource(R.string.sort_sheet_order_desc)
    "A-Z" -> stringResource(R.string.sort_sheet_order_az)
    "Z-A" -> stringResource(R.string.sort_sheet_order_za)
    "Newest" -> stringResource(R.string.sort_sheet_order_newest)
    "Oldest" -> stringResource(R.string.sort_sheet_order_oldest)
    "Shortest" -> stringResource(R.string.sort_sheet_order_shortest)
    "Longest" -> stringResource(R.string.sort_sheet_order_longest)
    "Smallest" -> stringResource(R.string.sort_sheet_order_smallest)
    "Largest" -> stringResource(R.string.sort_sheet_order_largest)
    "Biggest" -> stringResource(R.string.sort_sheet_order_biggest)
    "Fewest" -> stringResource(R.string.sort_sheet_order_fewest)
    "Most" -> stringResource(R.string.sort_sheet_order_most)
    "Lowest" -> stringResource(R.string.sort_sheet_order_lowest)
    "Highest" -> stringResource(R.string.sort_sheet_order_highest)
    "Least" -> stringResource(R.string.sort_sheet_order_least)
    else -> source
  }

/** Slider read-out of a grid-column selector; the unit is a plural, not a glued-on word. */
@Composable
fun sortSheetColumnValue(currentValue: Int, unitSuffix: String): String =
  when {
    unitSuffix == GridColumnSelector.COLUMNS_UNIT ->
      pluralStringResource(R.plurals.sort_sheet_columns_count, currentValue, currentValue)
    unitSuffix.isEmpty() -> currentValue.toString()
    else -> stringResource(R.string.sort_sheet_value_with_unit, currentValue, unitSuffix)
  }

/** "Folder (Landscape)" and friends, with the ordering left to the translation. */
@Composable
fun sortSheetColumnLabel(subject: String, isLandscape: Boolean): String =
  stringResource(
    R.string.sort_sheet_columns_label,
    subject,
    stringResource(
      if (isLandscape) R.string.pref_player_orientation_landscape
      else R.string.pref_player_orientation_portrait,
    ),
  )
