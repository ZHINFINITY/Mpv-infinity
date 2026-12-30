#!/usr/bin/env python3
"""Protect the Streamyfin-inspired Jellyfin home and library UI contracts."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]
JELLYFIN = ROOT / "app/src/main/java/app/infinity/mpvz/ui/browser/jellyfin"
CARDS = JELLYFIN / "JellyfinCards.kt"
CONTENT = JELLYFIN / "JellyfinContent.kt"
VIEWMODEL = JELLYFIN / "JellyfinViewModel.kt"
HERO_POLICY = JELLYFIN / "JellyfinHomeHeroPolicy.kt"
SORT_DIALOG = ROOT / "app/src/main/java/app/infinity/mpvz/ui/browser/dialogs/BrowserSortDialogs.kt"
HERO_TEST = ROOT / "app/src/test/java/app/infinity/mpvz/ui/browser/jellyfin/JellyfinHomeHeroPolicyTest.kt"


class StreamyfinJellyfinUiContractTest(unittest.TestCase):
    def test_hero_mixes_continue_watching_next_up_and_recently_added(self):
        vm = VIEWMODEL.read_text()
        policy = HERO_POLICY.read_text()
        self.assertIn("JellyfinHomeHeroPolicy.build(", vm)
        self.assertIn("continueWatching = resume,", vm)
        self.assertIn("nextUp = nextUp,", vm)
        self.assertIn("recentlyAdded = recentlyAddedForHero,", vm)
        self.assertIn("heroLabels = heroLabels,", vm)
        for label in (
            'CONTINUE_WATCHING = "Continue Watching"',
            'NEXT_UP = "Next Up"',
            'RECENTLY_ADDED = "Recently Added"',
        ):
            self.assertIn(label, policy)
        self.assertIn("heroKey(item)", policy)

    def test_hero_cards_show_source_label_episode_line_and_progress(self):
        cards = CARDS.read_text()
        self.assertIn("sourceLabels: Map<String, String> = emptyMap()", cards)
        self.assertIn("val sourceLabel = sourceLabels[item.id]", cards)
        self.assertIn("val heroTitle = item.seriesName?.takeIf { it.isNotBlank() } ?: item.name", cards)
        self.assertIn('"S${item.parentIndexNumber ?: 1}:E${item.indexNumber} • ${item.name}"', cards)
        self.assertIn("text = sourceLabel ?: if (item.isSeries) \"SERIES\" else \"MOVIE\",", cards)
        hero = cards.split("fun JellyfinHeroBanner(", 1)[1].split("private fun SlidingWormDotsIndicator(", 1)[0]
        self.assertIn("WatchProgressOverlayBar(", hero)
        content = CONTENT.read_text()
        self.assertIn("sourceLabels = uiState.heroLabels,", content)

    def test_home_loads_and_renders_favorite_movies_and_series(self):
        vm = VIEWMODEL.read_text()
        content = CONTENT.read_text()
        self.assertIn('includeItemTypes = "Movie",\n              isFavorite = true,', vm)
        self.assertIn('includeItemTypes = "Series",\n              isFavorite = true,', vm)
        self.assertIn("favoriteMovies = favoriteMovies,", vm)
        self.assertIn("favoriteSeries = favoriteSeries,", vm)
        self.assertIn('title = "Favorite Movies",', content)
        self.assertIn('title = "Favorite Series",', content)
        toggle = vm.split("fun toggleItemFavorite(", 1)[1].split("// ============================================================================", 1)[0]
        self.assertIn("favoriteMovies = updateFavoriteRow(state.favoriteMovies, item.type == \"Movie\"),", toggle)
        self.assertIn("favoriteSeries = updateFavoriteRow(state.favoriteSeries, item.isSeries || item.type == \"Series\"),", toggle)
        self.assertIn("if (state.searchQuery.isNotBlank()) {", toggle)
        self.assertIn("loadHomeDashboard(active)", toggle)
        self.assertIn("performSearch(state.searchQuery, debounceMs = 0L, startIndex = 0)", toggle)
        self.assertIn("val failureState = _uiState.value", toggle)
        self.assertIn("if (failureState.searchQuery.isNotBlank()) {", toggle)
        self.assertIn("loadHomeDashboard(failureActive)", toggle)
        self.assertIn("performSearch(failureState.searchQuery, debounceMs = 0L, startIndex = 0)", toggle)

    def test_library_favorite_filter_reaches_items_and_search(self):
        vm = VIEWMODEL.read_text()
        cards = CARDS.read_text()
        content = CONTENT.read_text()
        dialog = SORT_DIALOG.read_text()
        labels = (ROOT / "app/src/main/java/app/infinity/mpvz/ui/browser/dialogs/SortSheetLabels.kt").read_text()
        canonical = (ROOT / "app/src/main/res/values/strings.xml").read_text()
        self.assertIn("fun toggleFavoriteOnly()", vm)
        self.assertIn("selectedGenreFilter = if (newFilter) null else it.selectedGenreFilter,", vm)
        self.assertIn("isFavorite = if (currentState.favoriteOnly) true else null,", vm)
        self.assertIn("val isFavoriteOnly = requestedState.openLibrary != null && requestedState.favoriteOnly", vm)
        self.assertIn("isFavorite = if (isFavoriteOnly) true else null,", vm)
        self.assertIn("isFavorite = if (currentState.favoriteOnly) true else null,", vm)
        self.assertIn("favoriteOnly = uiState.favoriteOnly,", content)
        self.assertIn("onToggleFavoriteOnly = viewModel::toggleFavoriteOnly,", content)
        self.assertIn("showFavoriteFilter = uiState.openLibrary?.isMusic != true,", content)
        self.assertIn("favoriteOnly: Boolean = false,", cards)
        self.assertIn("onToggleFavoriteOnly: (() -> Unit)? = null,", cards)
        self.assertIn('Text("Favorites"', cards)
        self.assertIn("if (favoriteOnly && onToggleFavoriteOnly != null) onToggleFavoriteOnly()", cards)
        self.assertIn('label = "Favorites Only",', dialog)
        self.assertIn("showFavoriteFilter: Boolean = true,", dialog)
        self.assertIn('"Favorites Only" -> stringResource(R.string.sort_sheet_favorites_only)', labels)
        self.assertIn('name="sort_sheet_favorites_only"', canonical)
        self.assertIn("favoriteOnly = false,", vm)
        self.assertIn("JellyfinHomeHeroPolicy.isVideoMedia(item)", vm)

    def test_hero_policy_has_unit_coverage(self):
        test = HERO_TEST.read_text()
        policy = HERO_POLICY.read_text()
        self.assertIn("mixesSourcesAndDeduplicatesEpisodesBySeries", test)
        self.assertIn("backfillsFromRemainingSourcesWhenOneIsThin", test)
        self.assertIn("fullSourcesUseThreeTwoFiveQuota", test)
        self.assertIn("nextUpClaimsOverflowSeriesAfterContinueWatchingQuota", test)
        self.assertIn("videoFilterAcceptsFolderBackedSeriesAndRejectsStructuralFolders", test)
        self.assertIn("fun isVideoMedia(item: JellyfinItem): Boolean", policy)
        self.assertIn("quota-first precedence", policy)


if __name__ == "__main__":
    unittest.main()
