/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.browser.jellyfin

import android.app.Application
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.infinity.mpvz.data.jellyfin.JellyfinClient
import app.infinity.mpvz.database.entities.PlaybackStateEntity
import app.infinity.mpvz.domain.download.AppDownloadManager
import app.infinity.mpvz.domain.download.DownloadLocations
import app.infinity.mpvz.domain.download.DownloadMetadata
import app.infinity.mpvz.domain.download.DownloadSources
import app.infinity.mpvz.domain.jellyfin.JellyfinAuthMode
import app.infinity.mpvz.domain.jellyfin.JellyfinItem
import app.infinity.mpvz.domain.jellyfin.JellyfinMediaSource
import app.infinity.mpvz.domain.jellyfin.JellyfinSearchCategory
import app.infinity.mpvz.domain.jellyfin.JellyfinServer
import app.infinity.mpvz.domain.jellyfin.JellyfinSortBy
import app.infinity.mpvz.domain.jellyfin.JellyfinSortOrder
import app.infinity.mpvz.domain.playbackstate.repository.PlaybackStateRepository
import app.infinity.mpvz.preferences.AppearancePreferences
import app.infinity.mpvz.preferences.AudioPreferences
import app.infinity.mpvz.preferences.SubtitlesPreferences
import app.infinity.mpvz.repository.JellyfinRepository
import app.infinity.mpvz.ui.player.PlaybackIdentity
import app.infinity.mpvz.ui.player.PlaybackItem
import app.infinity.mpvz.utils.media.MediaUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

enum class JellyfinMusicTab(val title: String) {
  HOME("Home"),
  TRACKS("Songs"),
  ALBUMS("Albums"),
  ARTISTS("Artists"),
  PLAYLISTS("Playlists"),
}

data class JellyfinLibraryView(
  val id: String,
  val title: String,
  /** Jellyfin IncludeItemTypes requested recursively for this view. */
  val itemTypes: String,
  val collectionType: String? = null,
  val isMusic: Boolean = false,
)

internal class JellyfinListRequestOwner {
  private val lock = Any()
  private var generation = 0L

  fun begin(): Long = synchronized(lock) { ++generation }

  fun isCurrent(requestGeneration: Long): Boolean =
    synchronized(lock) { generation == requestGeneration }

  fun publishIfCurrent(requestGeneration: Long, publish: () -> Unit): Boolean =
    synchronized(lock) {
      if (generation != requestGeneration) {
        false
      } else {
        publish()
        true
      }
    }
}

data class JellyfinHomeSection(
  val library: JellyfinItem,
  val title: String,
  val subtitle: String? = null,
  val items: List<JellyfinItem> = emptyList(),
  val isShows: Boolean = false,
)

data class JellyfinUiState(
  val servers: List<JellyfinServer> = emptyList(),
  val activeServer: JellyfinServer? = null,
  val libraries: List<JellyfinItem> = emptyList(),
  val libraryCounts: Map<String, Int> = emptyMap(),
  val librarySections: List<JellyfinHomeSection> = emptyList(),
  val heroItems: List<JellyfinItem> = emptyList(),
  val heroLabels: Map<String, String> = emptyMap(),
  val favoriteMovies: List<JellyfinItem> = emptyList(),
  val favoriteSeries: List<JellyfinItem> = emptyList(),
  val resumeItems: List<JellyfinItem> = emptyList(),
  val nextUpItems: List<JellyfinItem> = emptyList(),
  val latestMovies: List<JellyfinItem> = emptyList(),
  val latestShows: List<JellyfinItem> = emptyList(),
  val latestMusic: List<JellyfinItem> = emptyList(),
  val recommendations: List<JellyfinItem> = emptyList(),
  val currentItems: List<JellyfinItem> = emptyList(),
  val openLibrary: JellyfinLibraryView? = null,
  val selectedLibraryId: String? = null,
  val availableGenres: List<String> = emptyList(),
  val selectedGenreFilter: String? = null,
  val sortBy: JellyfinSortBy = JellyfinSortBy.NAME,
  val sortOrder: JellyfinSortOrder = JellyfinSortOrder.ASCENDING,
  val isUnplayedOnly: Boolean = false,
  val favoriteOnly: Boolean = false,
  val totalRecordCount: Int = 0,
  val startIndex: Int = 0,
  val isLoading: Boolean = false,
  val isLoadingMore: Boolean = false,
  val hasMore: Boolean = false,
  val failedPageStartIndex: Int? = null,
  val isAuthenticating: Boolean = false,
  val error: String? = null,
  val authError: String? = null,
  val searchQuery: String = "",
  val searchCategory: JellyfinSearchCategory = JellyfinSearchCategory.ALL,

  // Jellyfin Music Tab State (AFinity style)
  val musicActiveTab: JellyfinMusicTab = JellyfinMusicTab.HOME,
  val musicFavorites: List<JellyfinItem> = emptyList(),
  val musicJumpBackIn: List<JellyfinItem> = emptyList(),
  val musicRecentlyPlayedAlbums: List<JellyfinItem> = emptyList(),
  val musicArtistsToExplore: List<JellyfinItem> = emptyList(),
  val musicPlaylists: List<JellyfinItem> = emptyList(),
  val musicArtists: List<JellyfinItem> = emptyList(),
  val musicAlbums: List<JellyfinItem> = emptyList(),
  val musicTracks: List<JellyfinItem> = emptyList(),
  val musicGenres: List<JellyfinItem> = emptyList(),
  val isMusicLoading: Boolean = false,

  // Detail Sheet State
  val detailItem: JellyfinItem? = null,
  val detailSeasons: List<JellyfinItem> = emptyList(),
  val selectedDetailSeasonId: String? = null,
  val detailEpisodes: List<JellyfinItem> = emptyList(),
  val detailSimilarItems: List<JellyfinItem> = emptyList(),
  val isDetailLoading: Boolean = false,
  val isDetailEpisodesLoading: Boolean = false,
)

class JellyfinViewModel(
  application: Application,
) : AndroidViewModel(application),
  KoinComponent {
  private val jellyfinRepository: JellyfinRepository by inject()
  private val playbackStateRepository: PlaybackStateRepository by inject()
  private val subtitlesPreferences: SubtitlesPreferences by inject()
  private val audioPreferences: AudioPreferences by inject()
  private val appearancePreferences: AppearancePreferences by inject()
  private val downloadManager: AppDownloadManager by inject()

  private var loadDashboardJob: Job? = null
  private var pendingPlayJob: Job? = null
  // Which server/mode the current state was built for. Re-entering a tab recomposes the pager
  // page, and without this guard every return reset the dashboard and refetched everything.
  private var enteredMode: Pair<Long, Boolean>? = null
  private val listRequestOwner = JellyfinListRequestOwner()
  private var loadItemsJob: Job? = null
  private var searchJob: Job? = null
  private var detailJob: Job? = null
  private var seasonEpisodesJob: Job? = null
  private var musicLoadJob: Job? = null
  private var loadedMusicHomeLibraryId: String? = null

  private val _uiState = MutableStateFlow(JellyfinUiState())
  val uiState: StateFlow<JellyfinUiState> = _uiState.asStateFlow()

  init {
    loadServers()
  }

  fun loadServers() {
    viewModelScope.launch {
      jellyfinRepository.allServers.collect { servers ->
        _uiState.update { state ->
          val newest = servers.firstOrNull()
          val active = state.activeServer?.let { cur ->
            servers.find { it.id == cur.id }?.takeIf { newest == null || newest.id == it.id || newest.lastConnected >= cur.lastConnected }
              ?: newest
          } ?: newest
          state.copy(
            servers = servers,
            activeServer = active,
          )
        }
        val currentActive = _uiState.value.activeServer
        if (currentActive != null && _uiState.value.libraries.isEmpty() && _uiState.value.heroItems.isEmpty()) {
          loadHomeDashboard(currentActive)
        }
      }
    }
  }

  fun selectServer(server: JellyfinServer) {
    enteredMode = null
    invalidateListRequests()
    val selected = server.copy(lastConnected = System.currentTimeMillis())
    _uiState.update {
      it.copy(
        activeServer = selected,
        openLibrary = null,
        currentItems = emptyList(),
        resumeItems = emptyList(),
        nextUpItems = emptyList(),
        heroItems = emptyList(),
        heroLabels = emptyMap(),
        favoriteOnly = false,
        favoriteMovies = emptyList(),
        favoriteSeries = emptyList(),
        latestMovies = emptyList(),
        latestShows = emptyList(),
        librarySections = emptyList(),
        recommendations = emptyList(),
        searchQuery = "",
        detailItem = null,
        error = null,
      )
    }
    viewModelScope.launch(Dispatchers.IO) { jellyfinRepository.updateServer(selected) }
    loadHomeDashboard(selected)
  }

  private fun invalidateListRequests() {
    listRequestOwner.begin()
    loadItemsJob?.cancel()
    searchJob?.cancel()
  }

  fun refresh() {
    val active = _uiState.value.activeServer ?: return
    val library = _uiState.value.openLibrary
    if (library == null) {
      invalidateListRequests()
      loadHomeDashboard(active)
    } else {
      reloadLibraryItems(active, library)
    }
  }

  suspend fun refreshSuspend() {
    val active = _uiState.value.activeServer ?: return
    val library = _uiState.value.openLibrary
    if (library == null) {
      loadHomeDashboard(active)
      loadDashboardJob?.join()
    } else {
      reloadLibraryItems(active, library)?.join()
    }
  }

  fun loadLibraries(server: JellyfinServer) {
    loadHomeDashboard(server)
  }

  /** True when the state already reflects this server and mode, so re-entry must not reload. */
  fun hasEnteredMode(serverId: Long, musicOnly: Boolean): Boolean =
    enteredMode == (serverId to musicOnly)

  fun enterMusicOnlyMode(server: JellyfinServer) {
    enteredMode = server.id to true
    invalidateListRequests()
    loadDashboardJob?.cancel()
    loadItemsJob?.cancel()
    musicLoadJob?.cancel()
    _uiState.update {
      it.copy(
        isLoading = true,
        isMusicLoading = false,
        openLibrary = null,
        libraryCounts = emptyMap(),
        currentItems = emptyList(),
        resumeItems = emptyList(),
        nextUpItems = emptyList(),
        heroItems = emptyList(),
        heroLabels = emptyMap(),
        favoriteOnly = false,
        favoriteMovies = emptyList(),
        favoriteSeries = emptyList(),
        latestMovies = emptyList(),
        latestShows = emptyList(),
        librarySections = emptyList(),
        recommendations = emptyList(),
        detailItem = null,
      )
    }
    viewModelScope.launch {
      _uiState.update { it.copy(error = null) }
      val musicLibrary = jellyfinRepository.getLibraries(server).getOrDefault(emptyList())
        .firstOrNull { isMusicLibrary(it) }
      if (musicLibrary == null) {
        _uiState.update {
          it.copy(
            isLoading = false,
            isMusicLoading = false,
            openLibrary = null,
            currentItems = emptyList(),
            libraries = emptyList(),
            error = "No music library was found on this Jellyfin server",
          )
        }
        return@launch
      }
      _uiState.update { it.copy(isLoading = false, libraries = listOf(musicLibrary)) }
      openLibrary(
        server,
        JellyfinLibraryView(
          id = musicLibrary.id,
          title = musicLibrary.name,
          itemTypes = "Audio,MusicAlbum,MusicArtist,Playlist",
          collectionType = musicLibrary.collectionType,
          isMusic = true,
        ),
      )
    }
  }

  fun enterFullLibraryMode(server: JellyfinServer) {
    enteredMode = server.id to false
    loadDashboardJob?.cancel()
    loadItemsJob?.cancel()
    musicLoadJob?.cancel()
    _uiState.update {
      it.copy(
        isLoading = true,
        isMusicLoading = false,
        openLibrary = null,
        libraryCounts = emptyMap(),
        currentItems = emptyList(),
        resumeItems = emptyList(),
        nextUpItems = emptyList(),
        heroItems = emptyList(),
        heroLabels = emptyMap(),
        favoriteOnly = false,
        favoriteMovies = emptyList(),
        favoriteSeries = emptyList(),
        latestMovies = emptyList(),
        latestShows = emptyList(),
        librarySections = emptyList(),
        recommendations = emptyList(),
        detailItem = null,
        musicActiveTab = JellyfinMusicTab.HOME,
      )
    }
    loadHomeDashboard(server)
  }

  fun loadHomeDashboard(server: JellyfinServer) {
    loadDashboardJob?.cancel()
    loadItemsJob?.cancel()
    musicLoadJob?.cancel()
    loadDashboardJob =
      viewModelScope.launch {
        _uiState.update { state ->
          state.copy(
            isLoading = if (state.searchQuery.isBlank()) true else state.isLoading,
            error = if (state.searchQuery.isBlank()) null else state.error,
            libraryCounts = emptyMap(),
          )
        }

        val libsDeferred = async { jellyfinRepository.getLibraries(server) }
        val resumeDeferred = async { jellyfinRepository.getResumeItems(server, limit = 16) }
        val nextUpDeferred = async { jellyfinRepository.getNextUpEpisodes(server, limit = 12) }
        val latestDeferred = async { jellyfinRepository.getLatestMedia(server, limit = 32) }
        val suggestionsDeferred = async { jellyfinRepository.getSuggestions(server, limit = 36) }
        val topRatedDeferred =
          async {
            jellyfinRepository.getItems(
              server = server,
              includeItemTypes = "Movie,Series",
              sortBy = app.infinity.mpvz.domain.jellyfin.JellyfinSortBy.RATING,
              sortOrder = app.infinity.mpvz.domain.jellyfin.JellyfinSortOrder.DESCENDING,
              limit = 36,
            )
          }
        val musicDeferred =
          async {
            jellyfinRepository.getItems(
              server = server,
              includeItemTypes = "Audio,MusicAlbum",
              sortBy = app.infinity.mpvz.domain.jellyfin.JellyfinSortBy.DATE_ADDED,
              sortOrder = app.infinity.mpvz.domain.jellyfin.JellyfinSortOrder.DESCENDING,
              limit = 20,
            )
          }
        val heroDeferred =
          async {
            jellyfinRepository.getItems(
              server = server,
              includeItemTypes = "Movie,Series",
              isPlayed = false,
              sortBy = app.infinity.mpvz.domain.jellyfin.JellyfinSortBy.RANDOM,
              limit = 15,
            )
          }
        // Streamyfin-style Favorites rows: favorite movies and favorite series.
        val favoriteMoviesDeferred =
          async {
            jellyfinRepository.getItems(
              server = server,
              includeItemTypes = "Movie",
              isFavorite = true,
              sortBy = JellyfinSortBy.NAME,
              limit = 16,
            )
          }
        val favoriteSeriesDeferred =
          async {
            jellyfinRepository.getItems(
              server = server,
              includeItemTypes = "Series",
              isFavorite = true,
              sortBy = JellyfinSortBy.NAME,
              limit = 16,
            )
          }

        val libsResult = libsDeferred.await()
        val libs = sortJellyfinLibraries(libsResult.getOrDefault(emptyList()))
        val libraryCountJobs = libs.mapNotNull { library ->
          val itemType = JellyfinLibraryCountPolicy.itemTypeFor(library) ?: return@mapNotNull null
          async {
            val result = jellyfinRepository.getItems(
              server = server,
              parentId = library.id,
              includeItemTypes = itemType,
              limit = 1,
            )
            library.id to JellyfinLibraryCountPolicy.countFrom(result.getOrNull())
          }
        }
        val resumeResult = resumeDeferred.await()
        val nextUpResult = nextUpDeferred.await()
        val latestResult = latestDeferred.await()
        val suggestionsResult = suggestionsDeferred.await()
        val topRatedResult = topRatedDeferred.await()
        val musicResult = musicDeferred.await()
        val heroResult = heroDeferred.await()
        val favoriteMoviesResult = favoriteMoviesDeferred.await()
        val favoriteSeriesResult = favoriteSeriesDeferred.await()

        val resumeRaw = resumeResult.getOrDefault(emptyList())
        val latestRaw = latestResult.getOrDefault(emptyList())
        val suggestionsRaw = suggestionsResult.getOrDefault(emptyList())
        val topRatedRaw = topRatedResult.getOrNull()?.items ?: emptyList()
        val musicRaw = musicResult.getOrNull()?.items ?: emptyList()

        // Helper filter to exclude music and structural folders while accepting folder-backed series.
        fun isVideoMedia(item: JellyfinItem): Boolean = JellyfinHomeHeroPolicy.isVideoMedia(item)

        val resume = resumeRaw.filter { isVideoMedia(it) }

        // Next Up: the episode that follows what was last watched in each series. Skip any
        // episode that is already sitting in Continue Watching so the rows never duplicate.
        val resumeIds = resume.map { it.id }.toSet()
        val nextUp =
          nextUpResult
            .getOrDefault(emptyList())
            .filter { isVideoMedia(it) && it.id !in resumeIds }
            .distinctBy { mediaDeduplicationKey(it) }
            .take(12)

        // Fetch latest media for each non-music library concurrently
        val videoLibs = libs.filter { !isMusicLibrary(it) }
        val librarySectionsDeferred = videoLibs.map { lib ->
          async {
            val isShowLib = isSeriesLibrary(lib)
            val latestItemsResult = jellyfinRepository.getLatestMedia(
              server = server,
              parentId = lib.id,
              limit = 16,
              groupItems = true,
            )
            val rawItems = latestItemsResult.getOrDefault(emptyList()).filter { isVideoMedia(it) }
            val containsShows = rawItems.any { it.isSeries || it.type == "Episode" || it.seriesName != null }
            val isShows = isShowLib || containsShows

            val processedItems = if (isShows) {
              resolveShowsAsSeries(server, rawItems)
            } else {
              rawItems
            }

            if (processedItems.isNotEmpty()) {
              val title = if (lib.name.startsWith("Latest", ignoreCase = true)) {
                lib.name
              } else {
                "Latest ${lib.name}"
              }
              val subtitle = if (isShows) "Newly updated series" else "Newly added to ${lib.name}"
              JellyfinHomeSection(
                library = lib,
                title = title,
                subtitle = subtitle,
                items = processedItems,
                isShows = isShows,
              )
            } else {
              null
            }
          }
        }
        val librarySections = librarySectionsDeferred.awaitAll().filterNotNull()
        val libraryCounts = libraryCountJobs.awaitAll().mapNotNull { (libraryId, count) ->
          count?.let { libraryId to it }
        }.toMap()

        val legacyLatestMovies = latestRaw.filter { isVideoMedia(it) && (it.type == "Movie" || it.collectionType?.equals("movies", ignoreCase = true) == true) }
        val legacyLatestShows = resolveShowsAsSeries(
          server,
          latestRaw.filter { isVideoMedia(it) && (it.type == "Series" || it.type == "Episode" || it.collectionType?.equals("tvshows", ignoreCase = true) == true) },
        )

        val latestMovies = librarySections.filter { !it.isShows }.flatMap { it.items }.ifEmpty { legacyLatestMovies }
        val latestShows = librarySections.filter { it.isShows }.flatMap { it.items }.ifEmpty { legacyLatestShows }

        // Top Picks For You: Combined API suggestions + top community-rated items + library sections + latest
        val rawRecommendationCandidates = (suggestionsRaw + topRatedRaw + librarySections.flatMap { it.items } + latestRaw)
          .filter { isVideoMedia(it) && (!it.backdropImageTag.isNullOrBlank() || !it.primaryImageTag.isNullOrBlank()) }

        val recommendations = resolveShowsAsSeries(server, rawRecommendationCandidates)
          .sortedWith(
            compareByDescending<JellyfinItem> { it.isSeries || it.type == "Series" }
              .thenByDescending { it.childCount ?: 0 }
              .thenByDescending { it.communityRating ?: 0.0 }
          )
          .distinctBy { mediaDeduplicationKey(it) }
          .take(36)

        val latestMusic = (musicRaw + latestRaw.filter { it.isAudio || it.type == "MusicAlbum" || it.type == "Audio" })
          .distinctBy { it.id }
          .take(16)

        val favoriteMovies =
          favoriteMoviesResult.getOrNull()?.items.orEmpty()
            .filter { isVideoMedia(it) }
            .distinctBy { it.id }
            .take(16)
        val favoriteSeries =
          favoriteSeriesResult.getOrNull()?.items.orEmpty()
            .filter { isVideoMedia(it) }
            .distinctBy { it.id }
            .take(16)

        // Streamyfin-style hero: Continue Watching, Next Up, and Recently Added mixed
        // into one carousel, weighted 3/2/5 and deduplicated by series.
        val fetchedHero =
          heroResult.getOrNull()?.items?.filter {
            !it.isPlayed && isVideoMedia(it) && (!it.backdropImageTag.isNullOrBlank() || !it.primaryImageTag.isNullOrBlank())
          } ?: emptyList()
        // Keep the globally ordered latest results first so items from one library do not
        // crowd out newer additions from other libraries in the hero's Recently Added quota.
        val recentlyAddedForHero =
          (latestRaw + librarySections.flatMap { it.items })
            .filter { isVideoMedia(it) && (!it.backdropImageTag.isNullOrBlank() || !it.primaryImageTag.isNullOrBlank()) }
            .distinctBy { it.id }
        val heroSlides =
          JellyfinHomeHeroPolicy.build(
            continueWatching = resume,
            nextUp = nextUp,
            recentlyAdded = recentlyAddedForHero,
          )
        val finalHero: List<JellyfinItem>
        val heroLabels: Map<String, String>
        if (heroSlides.isNotEmpty()) {
          finalHero = heroSlides.map { it.item }
          heroLabels = heroSlides.associate { it.item.id to it.label }
        } else {
          val fallbackSource =
            fetchedHero.ifEmpty {
              (librarySections.flatMap { it.items } + recommendations)
                .filter { !it.isPlayed && isVideoMedia(it) && (!it.backdropImageTag.isNullOrBlank() || !it.primaryImageTag.isNullOrBlank()) }
            }
          val fallbackItems =
            resolveShowsAsSeries(server, fallbackSource)
              .filter { !it.isPlayed && isVideoMedia(it) && (!it.backdropImageTag.isNullOrBlank() || !it.primaryImageTag.isNullOrBlank()) }
              .distinctBy { mediaDeduplicationKey(it) }
              .take(15)
          finalHero = fallbackItems
          heroLabels = fallbackItems.associate { it.id to JellyfinHomeHeroPolicy.FEATURED }
        }

        _uiState.update { state ->
          state.copy(
            libraries = libs,
            libraryCounts = libraryCounts,
            librarySections = librarySections,
            resumeItems = resume,
            nextUpItems = nextUp,
            favoriteMovies = favoriteMovies,
            favoriteSeries = favoriteSeries,
            latestMovies = latestMovies,
            latestShows = latestShows,
            latestMusic = latestMusic,
            recommendations = recommendations,
            heroItems = finalHero,
            heroLabels = heroLabels,
            isLoading = if (state.searchQuery.isBlank()) false else state.isLoading,
            error =
              if (state.searchQuery.isBlank()) {
                if (libs.isEmpty() && latestRaw.isEmpty() && resumeRaw.isEmpty() && librarySections.isEmpty()) {
                  libsResult.exceptionOrNull()?.message
                } else {
                  null
                }
              } else {
                state.error
              },
          )
        }
      }
  }

  private fun mediaDeduplicationKey(item: JellyfinItem): String {
    if (item.isSeries || item.type == "Series" || item.type == "Episode" || !item.seriesName.isNullOrBlank()) {
      val showName = (item.seriesName ?: item.name).trim().lowercase()
      return "series_$showName"
    }
    val movieName = item.name.trim().lowercase()
    return "movie_$movieName"
  }

  private suspend fun resolveShowsAsSeries(
    server: JellyfinServer,
    items: List<JellyfinItem>,
  ): List<JellyfinItem> {
    if (items.isEmpty()) return emptyList()

    val episodeItems = items.filter { it.type == "Episode" && !it.seriesId.isNullOrBlank() }
    val seriesMap = if (episodeItems.isNotEmpty()) {
      val distinctSeriesIds = episodeItems.mapNotNull { it.seriesId }.distinct()
      distinctSeriesIds.map { seriesId ->
        viewModelScope.async(Dispatchers.IO) {
          seriesId to jellyfinRepository.getItem(server, seriesId).getOrNull()
        }
      }.awaitAll().toMap()
    } else {
      emptyMap()
    }

    return items.map { item ->
      if (item.type == "Episode") {
        val series = item.seriesId?.let { seriesMap[it] }
        series ?: item.copy(
          id = item.seriesId ?: item.id,
          name = item.seriesName ?: item.name,
          type = "Series",
          primaryImageTag = item.seriesPrimaryImageTag ?: item.primaryImageTag,
        )
      } else {
        item
      }
    }.distinctBy { mediaDeduplicationKey(it) }
  }

  private fun isSeriesLibrary(lib: JellyfinItem): Boolean {
    val col = lib.collectionType?.lowercase()?.trim() ?: ""
    val type = lib.type.lowercase().trim()
    val name = lib.name.lowercase().trim()
    return col == "tvshows" || col == "series" || type == "series" ||
      name.contains("show") || name.contains("series") || name.contains("tv") || name.contains("anime") || name.contains("drama")
  }

  private fun isMusicLibrary(item: JellyfinItem): Boolean {
    val col = item.collectionType?.lowercase()?.trim() ?: ""
    val type = item.type.lowercase().trim()
    val name = item.name.lowercase().trim()
    return col == "music" || type == "music" || type == "audio" || (name.contains("music") && !name.contains("video"))
  }

  fun getMusicLibraryView(): JellyfinLibraryView? =
    _uiState.value.libraries.firstOrNull(::isMusicLibrary)?.let { library ->
      JellyfinLibraryView(
        id = library.id,
        title = library.name,
        itemTypes = "Audio,MusicAlbum,MusicArtist,Playlist",
        collectionType = library.collectionType,
        isMusic = true,
      )
    }

  private fun sortJellyfinLibraries(libs: List<JellyfinItem>): List<JellyfinItem> {
    fun libraryRank(item: JellyfinItem): Int {
      val name = item.name.lowercase().trim()
      val colType = item.collectionType?.lowercase()?.trim() ?: ""
      val type = item.type.lowercase().trim()

      val isAnime = name.contains("anime") || colType.contains("anime")
      val isMovie = !isAnime && (colType == "movies" || type == "movie" || name.contains("movie") || name.contains("film"))
      val isMusic = colType == "music" || type == "audio" || type == "music" || name.contains("music") || name.contains("song") || name.contains("audio")
      val isSeries = !isAnime && (colType == "tvshows" || type == "series" || name.contains("show") || name.contains("series") || name.contains("tv"))

      return when {
        isMovie -> 0
        isMusic -> 1
        isSeries -> 2
        isAnime -> 3
        else -> 4
      }
    }

    return libs.sortedWith(compareBy({ libraryRank(it) }, { it.name.lowercase() }))
  }

  fun setSort(
    sortBy: JellyfinSortBy,
    sortOrder: JellyfinSortOrder,
  ) {
    _uiState.update { it.copy(sortBy = sortBy, sortOrder = sortOrder) }
    val active = _uiState.value.activeServer ?: return
    val library = _uiState.value.openLibrary ?: return
    reloadLibraryItems(active, library)
  }

  fun toggleUnplayedOnly() {
    val newFilter = !_uiState.value.isUnplayedOnly
    _uiState.update { it.copy(isUnplayedOnly = newFilter) }
    val active = _uiState.value.activeServer ?: return
    val library = _uiState.value.openLibrary ?: return
    reloadLibraryItems(active, library)
  }

  fun toggleFavoriteOnly() {
    val newFilter = !_uiState.value.favoriteOnly
    _uiState.update {
      it.copy(
        favoriteOnly = newFilter,
        selectedGenreFilter = if (newFilter) null else it.selectedGenreFilter,
      )
    }
    val active = _uiState.value.activeServer ?: return
    val library = _uiState.value.openLibrary ?: return
    reloadLibraryItems(active, library)
  }

  fun navigateToItem(item: JellyfinItem) {
    val active = _uiState.value.activeServer ?: return
    val isMusic = item.collectionType?.equals("music", ignoreCase = true) == true ||
      item.type == "MusicAlbum" || item.type == "MusicArtist"
    val types =
      when {
        item.type == "MusicAlbum" || item.type == "MusicArtist" -> "Audio"
        item.type == "CollectionFolder" -> libraryItemTypes(item.collectionType)
        item.isFolder && !item.isSeries && !item.isSeason -> libraryItemTypes(item.collectionType)
        else -> null
      }
    if (types == null) {
      openDetail(item)
    } else {
      openLibrary(
        active,
        JellyfinLibraryView(
          id = item.id,
          title = item.name,
          itemTypes = types,
          collectionType = item.collectionType,
          isMusic = isMusic,
        ),
      )
    }
  }

  private fun openLibrary(
    server: JellyfinServer,
    library: JellyfinLibraryView,
  ) {
    _uiState.update {
      it.copy(
        openLibrary = library,
        selectedLibraryId = library.id,
        selectedGenreFilter = null,
        favoriteOnly = false,
        availableGenres = emptyList(),
        searchQuery = "",
        musicActiveTab = JellyfinMusicTab.HOME,
      )
    }
    if (library.isMusic) {
      loadMusicHomeDashboard(server, library)
    } else {
      loadLibraryItems(server, library, resetPagination = true)
      viewModelScope.launch {
        jellyfinRepository.getGenres(server, library.id).onSuccess { genres ->
          if (_uiState.value.openLibrary?.id == library.id) {
            _uiState.update { it.copy(availableGenres = genres) }
          }
        }
      }
    }
  }

  fun setGenreFilter(genre: String?) {
    if (_uiState.value.selectedGenreFilter == genre) return
    _uiState.update { it.copy(selectedGenreFilter = genre) }
    val active = _uiState.value.activeServer ?: return
    val library = _uiState.value.openLibrary ?: return
    reloadLibraryItems(active, library)
  }

  fun navigateBack(): Boolean {
    val library = _uiState.value.openLibrary
    if (library != null) {
      if (library.isMusic && _uiState.value.musicActiveTab != JellyfinMusicTab.HOME) {
        setMusicTab(JellyfinMusicTab.HOME)
        return true
      }
      _uiState.update {
        it.copy(
          openLibrary = null,
          currentItems = emptyList(),
          selectedLibraryId = null,
          selectedGenreFilter = null,
          favoriteOnly = false,
          availableGenres = emptyList(),
          searchQuery = "",
          musicActiveTab = JellyfinMusicTab.HOME,
        )
      }
      val active = _uiState.value.activeServer ?: return true
      loadHomeDashboard(active)
      return true
    }
    return false
  }

  fun loadMusicHomeDashboard(
    server: JellyfinServer,
    library: JellyfinLibraryView,
  ) {
    loadDashboardJob?.cancel()
    loadItemsJob?.cancel()
    musicLoadJob?.cancel()
    loadedMusicHomeLibraryId = null
    musicLoadJob = viewModelScope.launch {
      _uiState.update { it.copy(isLoading = false, isMusicLoading = true) }

      val jumpBackDeferred = async {
        // Three independent queries, fetched concurrently.
        val playedDeferred = async {
          jellyfinRepository.getItems(
            server = server,
            parentId = library.id,
            includeItemTypes = "Audio",
            sortBy = JellyfinSortBy.DATE_PLAYED,
            sortOrder = JellyfinSortOrder.DESCENDING,
            limit = 30,
          ).getOrNull()?.items.orEmpty()
        }
        val addedDeferred = async {
          jellyfinRepository.getItems(
            server = server,
            parentId = library.id,
            includeItemTypes = "Audio",
            sortBy = JellyfinSortBy.DATE_ADDED,
            sortOrder = JellyfinSortOrder.DESCENDING,
            limit = 30,
          ).getOrNull()?.items.orEmpty()
        }
        val randomDeferred = async {
          jellyfinRepository.getItems(
            server = server,
            parentId = library.id,
            includeItemTypes = "Audio",
            sortBy = JellyfinSortBy.RANDOM,
            limit = 30,
          ).getOrNull()?.items.orEmpty()
        }

        val playedTracks = playedDeferred.await()
        val addedTracks = addedDeferred.await()
        val randomTracks = randomDeferred.await()

        val uniquePlayed = playedTracks.distinctBy { it.id }
        val playedIds = uniquePlayed.map { it.id }.toSet()
        val uniqueOthers = (addedTracks + randomTracks)
          .distinctBy { it.id }
          .filter { it.id !in playedIds }

        (uniquePlayed + uniqueOthers).take(24)
      }

      val recentlyPlayedAlbumsDeferred = async {
        jellyfinRepository.getItems(
          server = server,
          parentId = library.id,
          includeItemTypes = "MusicAlbum",
          sortBy = JellyfinSortBy.DATE_ADDED,
          sortOrder = JellyfinSortOrder.DESCENDING,
          limit = 15,
        ).getOrNull()?.items.orEmpty()
      }

      val artistsToExploreDeferred = async {
        val endpointArtists = jellyfinRepository.getArtists(
          server = server,
          parentId = library.id,
          limit = 30,
        ).getOrNull()?.items.orEmpty()

        val itemArtists = jellyfinRepository.getItems(
          server = server,
          parentId = library.id,
          includeItemTypes = "MusicArtist,Artist,AlbumArtist",
          sortBy = JellyfinSortBy.RANDOM,
          limit = 30,
        ).getOrNull()?.items.orEmpty()

        (endpointArtists + itemArtists)
          .filter { it.name.isNotBlank() }
          .distinctBy { if (it.id.isNotBlank()) it.id else it.name.lowercase().trim() }
          .shuffled()
          .take(15)
      }

      val favoritesDeferred = async {
        jellyfinRepository.getItems(
          server = server,
          parentId = null,
          includeItemTypes = "Audio",
          isFavorite = true,
          sortBy = JellyfinSortBy.NAME,
          limit = 50,
        ).getOrNull()?.items.orEmpty()
      }

      val playlistsDeferred = async {
        val serverPlaylists = jellyfinRepository.getItems(
          server = server,
          parentId = null,
          includeItemTypes = "Playlist",
          sortBy = JellyfinSortBy.NAME,
          limit = 500,
        ).getOrNull()?.items.orEmpty()

        val favoritesVirtualPlaylist = JellyfinItem(
          id = "virtual_favorites_playlist",
          name = "Favorites",
          type = "Playlist",
          overview = null,
          isFolder = true,
          isFavorite = true,
          primaryImageTag = null,
          albumPrimaryImageTag = null,
        )

        listOf(favoritesVirtualPlaylist) + serverPlaylists.filter { !it.name.equals("Favorites", ignoreCase = true) }
      }

      // Publish each section as soon as its request lands — the dashboard previously
      // stayed empty until ALL five finished, the main "loading feels slow" complaint.
      listOf(jumpBackDeferred, recentlyPlayedAlbumsDeferred, artistsToExploreDeferred, favoritesDeferred, playlistsDeferred)
        .forEach { deferred ->
          launch {
            val (field, value) =
              when (deferred) {
                jumpBackDeferred -> "jump" to deferred.await()
                recentlyPlayedAlbumsDeferred -> "albums" to deferred.await()
                artistsToExploreDeferred -> "artists" to deferred.await()
                favoritesDeferred -> "favorites" to deferred.await()
                else -> "playlists" to deferred.await()
              }
            _uiState.update { current ->
              when (field) {
                "jump" -> current.copy(musicJumpBackIn = value as List<JellyfinItem>)
                "albums" -> current.copy(musicRecentlyPlayedAlbums = value as List<JellyfinItem>)
                "artists" -> current.copy(musicArtistsToExplore = value as List<JellyfinItem>)
                "favorites" -> current.copy(musicFavorites = value as List<JellyfinItem>)
                else -> current.copy(musicPlaylists = value as List<JellyfinItem>)
              }
            }
          }
        }
      // Still await everything so error propagation stays unchanged, then drop the spinner.
      jumpBackDeferred.await()
      recentlyPlayedAlbumsDeferred.await()
      artistsToExploreDeferred.await()
      favoritesDeferred.await()
      playlistsDeferred.await()
      loadedMusicHomeLibraryId = library.id
      _uiState.update { it.copy(isMusicLoading = false) }
    }
  }

  fun setMusicTab(tab: JellyfinMusicTab) {
    if (_uiState.value.musicActiveTab == tab) return
    _uiState.update { it.copy(musicActiveTab = tab) }
    val active = _uiState.value.activeServer ?: return
    val library = _uiState.value.openLibrary ?: return

    if (tab == JellyfinMusicTab.HOME) {
      if (loadedMusicHomeLibraryId != library.id) loadMusicHomeDashboard(active, library)
    } else {
      loadMusicTabItems(active, library, tab)
    }
  }

  private fun loadMusicTabItems(
    server: JellyfinServer,
    library: JellyfinLibraryView,
    tab: JellyfinMusicTab,
  ) {
    musicLoadJob?.cancel()
    musicLoadJob = viewModelScope.launch {
      _uiState.update { it.copy(isLoading = true, isMusicLoading = false) }
      when (tab) {
        JellyfinMusicTab.PLAYLISTS -> {
          val serverPlaylists = jellyfinRepository.getItems(
            server = server,
            parentId = null,
            includeItemTypes = "Playlist",
            sortBy = JellyfinSortBy.NAME,
            limit = 500,
          ).getOrNull()?.items.orEmpty()

          val favoriteTracks = jellyfinRepository.getItems(
            server = server,
            parentId = null,
            includeItemTypes = "Audio",
            isFavorite = true,
            sortBy = JellyfinSortBy.NAME,
            limit = 1,
          ).getOrNull()?.items.orEmpty()

          val favoritesVirtualPlaylist = JellyfinItem(
            id = "virtual_favorites_playlist",
            name = "Favorites",
            type = "Playlist",
            overview = null,
            isFolder = true,
            isFavorite = true,
            primaryImageTag = null,
            albumPrimaryImageTag = null,
          )

          val combinedPlaylists = listOf(favoritesVirtualPlaylist) + serverPlaylists.filter { !it.name.equals("Favorites", ignoreCase = true) }
          _uiState.update { it.copy(musicPlaylists = combinedPlaylists, isLoading = false) }
        }
        JellyfinMusicTab.ARTISTS -> {
          // All six probes run in parallel; the serial chain was the slowest screen on
          // remote servers (6 × 500-item round trips back-to-back).
          coroutineScope {
            val libraryItemsDeferred = async {
              jellyfinRepository.getItems(
                server = server,
                parentId = library.id,
                includeItemTypes = "MusicArtist,Artist,AlbumArtist",
                sortBy = JellyfinSortBy.NAME,
                limit = 500,
              ).getOrNull()?.items.orEmpty()
            }
            val rootItemsDeferred = async {
              jellyfinRepository.getItems(
                server = server,
                parentId = null,
                includeItemTypes = "MusicArtist,Artist,AlbumArtist",
                sortBy = JellyfinSortBy.NAME,
                limit = 500,
              ).getOrNull()?.items.orEmpty()
            }
            val libraryArtistsDeferred = async {
              jellyfinRepository.getArtists(server = server, parentId = library.id, limit = 500)
                .getOrNull()?.items.orEmpty()
            }
            val rootArtistsDeferred = async {
              jellyfinRepository.getArtists(server = server, parentId = null, limit = 500)
                .getOrNull()?.items.orEmpty()
            }
            val libraryAlbumArtistsDeferred = async {
              jellyfinRepository.getArtists(
                server = server,
                parentId = library.id,
                limit = 500,
                albumArtistsOnly = true,
              ).getOrNull()?.items.orEmpty()
            }
            val rootAlbumArtistsDeferred = async {
              jellyfinRepository.getArtists(
                server = server,
                parentId = null,
                limit = 500,
                albumArtistsOnly = true,
              ).getOrNull()?.items.orEmpty()
            }

            val allFetched =
              libraryItemsDeferred.await() +
                rootItemsDeferred.await() +
                libraryArtistsDeferred.await() +
                rootArtistsDeferred.await() +
                libraryAlbumArtistsDeferred.await() +
                rootAlbumArtistsDeferred.await()

            val combinedArtists = allFetched
              .filter { it.name.isNotBlank() }
              .distinctBy { if (it.id.isNotBlank()) it.id else it.name.lowercase().trim() }
              .sortedBy { it.name.lowercase() }

            _uiState.update { it.copy(musicArtists = combinedArtists, isLoading = false) }
          }
        }
        JellyfinMusicTab.ALBUMS -> {
          val result = jellyfinRepository.getItems(
            server = server,
            parentId = library.id,
            includeItemTypes = "MusicAlbum",
            sortBy = JellyfinSortBy.NAME,
            limit = 500,
          ).getOrNull()?.items.orEmpty()
          _uiState.update { it.copy(musicAlbums = result, isLoading = false) }
        }
        JellyfinMusicTab.TRACKS -> {
          val result = jellyfinRepository.getItems(
            server = server,
            parentId = library.id,
            includeItemTypes = "Audio",
            sortBy = JellyfinSortBy.NAME,
            limit = 500,
          ).getOrNull()?.items.orEmpty()
          _uiState.update { it.copy(musicTracks = result, isLoading = false) }
        }
        JellyfinMusicTab.HOME -> {
          _uiState.update { it.copy(isLoading = false) }
        }
      }
    }
  }

  fun navigateToRoot() {
    navigateBack()
  }

  /** Concrete item types to request recursively so a library lists media, not folders. */
  private fun libraryItemTypes(collectionType: String?): String =
    when (collectionType?.lowercase()) {
      "movies" -> "Movie"
      "tvshows" -> "Series"
      "music" -> "MusicAlbum"
      "musicvideos" -> "MusicVideo"
      "boxsets" -> "BoxSet"
      "books" -> "Book"
      "homevideos", "photos" -> "Video"
      else -> "Movie,Series"
    }

  private fun reloadLibraryItems(
    server: JellyfinServer,
    library: JellyfinLibraryView,
  ): Job? {
    val state = _uiState.value
    if (state.searchQuery.isNotBlank()) {
      performSearch(state.searchQuery, debounceMs = 0L, startIndex = 0)
      return searchJob
    }
    loadLibraryItems(server, library, resetPagination = true)
    return loadItemsJob
  }

  private fun loadLibraryItems(
    server: JellyfinServer,
    library: JellyfinLibraryView,
    resetPagination: Boolean = true,
  ) {
    val requestGeneration = listRequestOwner.begin()
    searchJob?.cancel()
    loadItemsJob?.cancel()
    val startIndex = if (resetPagination) 0 else _uiState.value.startIndex
    val currentList = if (resetPagination) emptyList() else _uiState.value.currentItems

    if (resetPagination) musicLoadJob?.cancel()

    loadItemsJob =
      viewModelScope.launch {
        if (resetPagination) {
          _uiState.update {
            it.copy(
              isLoading = true,
              currentItems = emptyList(),
              startIndex = 0,
              hasMore = false,
              failedPageStartIndex = null,
              error = null,
            )
          }
        } else {
          _uiState.update { it.copy(isLoadingMore = true, error = null, failedPageStartIndex = null) }
        }

        val currentState = _uiState.value

        if (!listRequestOwner.isCurrent(requestGeneration)) return@launch
        jellyfinRepository
          .getItems(
            server = server,
            parentId = library.id,
            includeItemTypes = library.itemTypes,
            sortBy = currentState.sortBy,
            sortOrder = currentState.sortOrder,
            isPlayed = if (currentState.isUnplayedOnly) false else null,
            isFavorite = if (currentState.favoriteOnly) true else null,
            genres = currentState.selectedGenreFilter,
            startIndex = startIndex,
            limit = 100,
          ).onSuccess { queryResult ->
            if (!listRequestOwner.isCurrent(requestGeneration)) return@onSuccess
            val knownItemIds = currentList.mapTo(mutableSetOf()) { it.id }
            val pageHasNewItems = queryResult.items.any { knownItemIds.add(it.id) }
            val combined = (currentList + queryResult.items).distinctBy { it.id }
            val nextStartIndex = JellyfinPaginationPolicy.nextStartIndex(startIndex, queryResult.items.size)
            val totalRecordCount =
              JellyfinPaginationPolicy.estimatedTotalRecordCount(
                totalRecordCount = queryResult.totalRecordCount,
                startIndex = startIndex,
                pageItemCount = queryResult.items.size,
              )
            listRequestOwner.publishIfCurrent(requestGeneration) {
              _uiState.update {
                it.copy(
                  currentItems = combined,
                  totalRecordCount = totalRecordCount,
                  startIndex = nextStartIndex,
                  hasMore =
                  JellyfinPaginationPolicy.hasMore(
                    totalRecordCount = queryResult.totalRecordCount,
                    startIndex = startIndex,
                    pageItemCount = queryResult.items.size,
                    pageSize = 100,
                    pageHasNewItems = pageHasNewItems,
                  ),
                  isLoading = false,
                  isLoadingMore = false,
                  failedPageStartIndex = null,
                  error = null,
                )
              }
            }
          }.onFailure { err ->
            listRequestOwner.publishIfCurrent(requestGeneration) {
              _uiState.update {
                it.copy(
                  isLoading = false,
                  isLoadingMore = false,
                  failedPageStartIndex = if (resetPagination) null else startIndex,
                  error = err.message ?: "Failed to load items",
                )
              }
            }
          }
      }
  }

  fun loadMoreItems() {
    val state = _uiState.value
    if (state.isLoading || state.isLoadingMore || !state.hasMore || state.error != null) return
    if (state.searchQuery.isNotBlank()) {
      performSearch(state.searchQuery, debounceMs = 0L, startIndex = state.startIndex)
      return
    }
    val active = state.activeServer ?: return
    val library = state.openLibrary ?: return
    loadLibraryItems(active, library, resetPagination = false)
  }

  fun retryFailedPage() {
    val state = _uiState.value
    if (state.isLoading || state.isLoadingMore) return
    val failedStartIndex = state.failedPageStartIndex ?: return
    if (failedStartIndex != state.startIndex) return
    if (state.searchQuery.isNotBlank()) {
      performSearch(state.searchQuery, debounceMs = 0L, startIndex = failedStartIndex)
      return
    }
    val active = state.activeServer ?: return
    val library = state.openLibrary ?: return
    // startIndex advances only after a successful page; retry exactly the same offset.
    loadLibraryItems(active, library, resetPagination = false)
  }

  fun onSearchQueryChanged(query: String) {
    _uiState.update { it.copy(searchQuery = query, failedPageStartIndex = null) }
    performSearch(query, debounceMs = 300L)
  }

  fun setSearchCategory(category: JellyfinSearchCategory) {
    _uiState.update { it.copy(searchCategory = category) }
    if (_uiState.value.searchQuery.isNotBlank()) {
      performSearch(_uiState.value.searchQuery, debounceMs = 0L)
    }
  }

  fun performSearch(
    query: String,
    debounceMs: Long = 0L,
    startIndex: Int = 0,
  ) {
    val requestedState = _uiState.value
    val active = requestedState.activeServer ?: return
    val requestGeneration = listRequestOwner.begin()
    loadItemsJob?.cancel()
    searchJob?.cancel()
    if (query.isBlank()) {
      _uiState.update { it.copy(failedPageStartIndex = null) }
      refresh()
      return
    }
    val offset = startIndex.coerceAtLeast(0)
    if (offset != 0 && offset != requestedState.startIndex) return
    val library = requestedState.openLibrary
    val searchCategory = requestedState.searchCategory
    val sortBy = requestedState.sortBy
    val sortOrder = requestedState.sortOrder
    val isUnplayedOnly = requestedState.isUnplayedOnly
    val isFavoriteOnly = requestedState.openLibrary != null && requestedState.favoriteOnly
    val selectedGenreFilter = requestedState.selectedGenreFilter
    val currentItems = if (offset == 0) emptyList() else requestedState.currentItems
    _uiState.update {
      it.copy(
        isLoading = offset == 0,
        isLoadingMore = offset > 0,
        startIndex = if (offset == 0) 0 else it.startIndex,
        hasMore = if (offset == 0) false else it.hasMore,
        failedPageStartIndex = null,
        error = null,
      )
    }
    searchJob =
      viewModelScope.launch {
        if (debounceMs > 0) delay(debounceMs)
        val includeTypes =
          when (searchCategory) {
            JellyfinSearchCategory.ALL -> null
            JellyfinSearchCategory.MOVIES -> "Movie"
            JellyfinSearchCategory.SHOWS -> "Series"
            JellyfinSearchCategory.EPISODES -> "Episode"
          }
        if (!listRequestOwner.isCurrent(requestGeneration)) return@launch
        val result =
          jellyfinRepository.getItems(
            server = active,
            parentId = library?.id,
            searchTerm = query,
            includeItemTypes = includeTypes,
            sortBy = sortBy,
            sortOrder = sortOrder,
            isPlayed = if (isUnplayedOnly) false else null,
            isFavorite = if (isFavoriteOnly) true else null,
            genres = selectedGenreFilter,
            startIndex = offset,
            limit = 100,
          )
        result
          .onSuccess { queryResult ->
            val latest = _uiState.value
            if (!listRequestOwner.isCurrent(requestGeneration) ||
              latest.searchQuery != query || latest.searchCategory != searchCategory ||
              latest.activeServer?.id != active.id || latest.openLibrary?.id != library?.id
            ) return@onSuccess
            val knownItemIds = currentItems.mapTo(mutableSetOf()) { it.id }
            val pageHasNewItems = queryResult.items.any { knownItemIds.add(it.id) }
            val combined = (currentItems + queryResult.items).distinctBy { it.id }
            val nextStartIndex = JellyfinPaginationPolicy.nextStartIndex(offset, queryResult.items.size)
            val totalRecordCount =
              JellyfinPaginationPolicy.estimatedTotalRecordCount(
                totalRecordCount = queryResult.totalRecordCount,
                startIndex = offset,
                pageItemCount = queryResult.items.size,
              )
            listRequestOwner.publishIfCurrent(requestGeneration) {
              _uiState.update {
                it.copy(
                  currentItems = combined,
                  totalRecordCount = totalRecordCount,
                  startIndex = nextStartIndex,
                  hasMore =
                  JellyfinPaginationPolicy.hasMore(
                    totalRecordCount = queryResult.totalRecordCount,
                    startIndex = offset,
                    pageItemCount = queryResult.items.size,
                    pageSize = 100,
                    pageHasNewItems = pageHasNewItems,
                  ),
                  isLoading = false,
                  isLoadingMore = false,
                  failedPageStartIndex = null,
                  error = null,
                )
              }
            }
          }.onFailure { err ->
            val latest = _uiState.value
            if (!listRequestOwner.isCurrent(requestGeneration) ||
              latest.searchQuery != query || latest.searchCategory != searchCategory ||
              latest.activeServer?.id != active.id || latest.openLibrary?.id != library?.id
            ) return@onFailure
            listRequestOwner.publishIfCurrent(requestGeneration) {
              _uiState.update {
                it.copy(
                  isLoading = false,
                  isLoadingMore = false,
                  failedPageStartIndex = offset,
                  error = err.message ?: "Failed to search items",
                )
              }
            }
          }
      }
  }

  // ============================================================================
  // Media Details & Series Season/Episode Browsing (Material 3 Expressive)
  // ============================================================================

  fun deleteItem(itemId: String, onSuccess: (() -> Unit)? = null) {
    val active = _uiState.value.activeServer ?: return
    viewModelScope.launch {
      val res = jellyfinRepository.deleteItem(active, itemId)
      res.fold(
        onSuccess = {
          _uiState.update { state ->
            state.copy(
              currentItems = state.currentItems.filter { it.id != itemId },
              detailItem = if (state.detailItem?.id == itemId) null else state.detailItem,
            )
          }
          onSuccess?.invoke()
          refresh()
        },
        onFailure = { err ->
          Log.e("JellyfinViewModel", "Failed to delete item $itemId", err)
        },
      )
    }
  }

  fun deleteItems(itemIds: List<String>, onSuccess: (() -> Unit)? = null) {
    val active = _uiState.value.activeServer ?: return
    viewModelScope.launch {
      for (id in itemIds) {
        jellyfinRepository.deleteItem(active, id)
      }
      _uiState.update { state ->
        state.copy(
          currentItems = state.currentItems.filter { it.id !in itemIds },
        )
      }
      onSuccess?.invoke()
      val state = _uiState.value
      val activeServer = state.activeServer
      if (state.searchQuery.isNotBlank() && activeServer != null && state.openLibrary == null) {
        loadHomeDashboard(activeServer)
        performSearch(state.searchQuery, debounceMs = 0L, startIndex = 0)
      } else {
        refresh()
      }
    }
  }

  fun openDetailById(itemId: String) {
    val active = _uiState.value.activeServer ?: return
    viewModelScope.launch {
      val res = jellyfinRepository.getItem(active, itemId)
      res.onSuccess { item ->
        openDetail(item)
      }
    }
  }

  fun openDetail(item: JellyfinItem) {
    val active = _uiState.value.activeServer ?: return
    detailJob?.cancel()
    seasonEpisodesJob?.cancel()

    _uiState.update {
      it.copy(
        detailItem = item,
        detailSeasons = emptyList(),
        selectedDetailSeasonId = null,
        detailEpisodes = emptyList(),
        detailSimilarItems = emptyList(),
        isDetailLoading = true,
      )
    }

    detailJob =
      viewModelScope.launch {
        val freshDeferred = async { jellyfinRepository.getItem(active, item.id) }
        val similarDeferred = async { jellyfinRepository.getSimilarItems(active, item.id, limit = 12) }

        val freshResult = freshDeferred.await()

        val fullItem = freshResult.getOrNull() ?: item

        _uiState.update {
          it.copy(
            detailItem = fullItem,
            isDetailLoading = false,
          )
        }

        launch {
          val similar = similarDeferred.await().getOrDefault(emptyList())
          _uiState.update { it.copy(detailSimilarItems = similar) }
        }

        if (fullItem.isSeries) {
          val seasonsResult = jellyfinRepository.getSeasons(active, fullItem.id)
          val rawSeasons = seasonsResult.getOrDefault(emptyList())
          val seasons = rawSeasons.sortedWith(
            compareBy<JellyfinItem> { it.indexNumber ?: Int.MAX_VALUE }
              .thenBy { it.name }
          )
          val initialSeason = seasons.firstOrNull()

          _uiState.update {
            it.copy(
              detailSeasons = seasons,
              selectedDetailSeasonId = initialSeason?.id,
            )
          }

          if (initialSeason != null) {
            selectDetailSeason(initialSeason.id)
          }
        } else if (fullItem.type == "MusicArtist" || fullItem.type == "Artist" || fullItem.type == "AlbumArtist") {
          val albumsDeferred = async {
            val byParent = jellyfinRepository.getItems(
              server = active,
              parentId = fullItem.id,
              includeItemTypes = "MusicAlbum",
              sortBy = JellyfinSortBy.NAME,
              limit = 100,
            ).getOrNull()?.items.orEmpty()

            val byArtistId = jellyfinRepository.getItems(
              server = active,
              artistIds = fullItem.id,
              includeItemTypes = "MusicAlbum",
              sortBy = JellyfinSortBy.NAME,
              limit = 100,
            ).getOrNull()?.items.orEmpty()

            val allAlbums = jellyfinRepository.getItems(
              server = active,
              includeItemTypes = "MusicAlbum",
              sortBy = JellyfinSortBy.NAME,
              limit = 300,
            ).getOrNull()?.items.orEmpty()

            val byName = allAlbums.filter { a ->
              a.seriesName?.equals(fullItem.name, ignoreCase = true) == true
            }

            (byParent + byArtistId + byName)
              .filter { it.name.isNotBlank() }
              .distinctBy { it.id }
          }
          val tracksDeferred = async {
            val byParentTracks = jellyfinRepository.getItems(
              server = active,
              parentId = fullItem.id,
              includeItemTypes = "Audio",
              sortBy = JellyfinSortBy.NAME,
              limit = 200,
            ).getOrNull()?.items.orEmpty()

            val byArtistIdTracks = jellyfinRepository.getItems(
              server = active,
              artistIds = fullItem.id,
              includeItemTypes = "Audio",
              sortBy = JellyfinSortBy.NAME,
              limit = 200,
            ).getOrNull()?.items.orEmpty()

            (byParentTracks + byArtistIdTracks)
              .filter { it.name.isNotBlank() }
              .distinctBy { it.id }
          }

          val albums = albumsDeferred.await()
          val tracks = tracksDeferred.await()

          _uiState.update {
            it.copy(
              detailSeasons = albums,
              detailEpisodes = tracks,
            )
          }
        } else if (fullItem.type == "MusicAlbum" || fullItem.type == "Playlist") {
          val tracks =
            if (fullItem.id == "virtual_favorites_playlist" || fullItem.id == "favorites") {
              jellyfinRepository.getItems(
                server = active,
                parentId = null,
                includeItemTypes = "Audio",
                isFavorite = true,
                sortBy = JellyfinSortBy.NAME,
                limit = 500,
              ).getOrNull()?.items.orEmpty()
            } else {
              jellyfinRepository.getItems(
                server = active,
                parentId = fullItem.id,
                includeItemTypes = if (fullItem.type == "MusicAlbum") "Audio" else null,
                limit = 200,
              ).getOrNull()?.items.orEmpty().ifEmpty {
                jellyfinRepository.getItems(
                  server = active,
                  parentId = fullItem.id,
                  limit = 200,
                ).getOrNull()?.items.orEmpty()
              }
            }

          _uiState.update {
            it.copy(
              detailEpisodes = tracks,
            )
          }
        }
      }
  }

  fun selectDetailSeason(seasonId: String) {
    val active = _uiState.value.activeServer ?: return
    val series = _uiState.value.detailItem ?: return
    seasonEpisodesJob?.cancel()

    _uiState.update {
      it.copy(
        selectedDetailSeasonId = seasonId,
        isDetailEpisodesLoading = true,
      )
    }

    seasonEpisodesJob =
      viewModelScope.launch {
        val result = jellyfinRepository.getEpisodes(active, series.id, seasonId)
        val episodes = result.getOrDefault(emptyList())
        _uiState.update {
          it.copy(
            detailEpisodes = episodes,
            isDetailEpisodesLoading = false,
          )
        }
      }
  }

  fun closeDetail() {
    detailJob?.cancel()
    seasonEpisodesJob?.cancel()
    _uiState.update {
      it.copy(
        detailItem = null,
        detailSeasons = emptyList(),
        selectedDetailSeasonId = null,
        detailEpisodes = emptyList(),
        detailSimilarItems = emptyList(),
        isDetailLoading = false,
        isDetailEpisodesLoading = false,
      )
    }
  }

  // ── Downloads ─────────────────────────────────────────────────────────────

  /** Engine download list, exposed for per-item badges and indicators. */
  val downloads get() = downloadManager.downloads

  suspend fun availableDownloadSources(item: JellyfinItem): List<JellyfinMediaSource> {
    val server = _uiState.value.activeServer ?: return emptyList()
    return jellyfinRepository.getMediaSources(server, item.id).getOrDefault(emptyList())
  }
  fun downloadItem(item: JellyfinItem, mediaSource: JellyfinMediaSource? = null) {
    val server = _uiState.value.activeServer ?: return
    viewModelScope.launch(Dispatchers.IO) {
      val queued = enqueueJellyfinDownload(server, item, mediaSource)
      showDownloadToast(
        if (queued) {
          getApplication<Application>().getString(app.infinity.mpvz.R.string.downloads_started)
        } else {
          getApplication<Application>().getString(app.infinity.mpvz.R.string.downloads_already_downloaded)
        },
      )
    }
  }

  /** Downloads every episode of the currently selected detail season. */
  fun downloadSelectedSeason() {
    val server = _uiState.value.activeServer ?: return
    val episodes = _uiState.value.detailEpisodes.filter { it.type == "Episode" }
    if (episodes.isEmpty()) return
    viewModelScope.launch(Dispatchers.IO) {
      var queued = 0
      episodes.forEach { episode ->
        if (enqueueJellyfinDownload(server, episode)) queued++
      }
      showDownloadToast(
        getApplication<Application>().getString(app.infinity.mpvz.R.string.downloads_episodes_queued, queued),
      )
    }
  }

  /** Downloads every episode of every season of the detail series. */
  fun downloadWholeSeries() {
    val server = _uiState.value.activeServer ?: return
    val series = _uiState.value.detailItem?.takeIf { it.isSeries } ?: return
    val seasons = _uiState.value.detailSeasons
    if (seasons.isEmpty()) return
    viewModelScope.launch(Dispatchers.IO) {
      var queued = 0
      seasons.forEach { season ->
        val episodes =
          jellyfinRepository
            .getEpisodes(server, series.id, season.id)
            .getOrDefault(emptyList())
            .filter { it.type == "Episode" }
        episodes.forEach { episode ->
          if (enqueueJellyfinDownload(server, episode)) queued++
        }
      }
      showDownloadToast(
        getApplication<Application>().getString(app.infinity.mpvz.R.string.downloads_episodes_queued, queued),
      )
    }
  }

  /**
   * Resolves the direct stream URL plus external subtitle tracks and queues them.
   * Subtitles are saved as sidecars with the video's basename so local playback
   * (and the player's sibling-subtitle autoload) picks them up automatically.
   */
  private suspend fun enqueueJellyfinDownload(
    server: JellyfinServer,
    item: JellyfinItem,
    mediaSource: JellyfinMediaSource? = null,
  ): Boolean {
    if (downloadManager.entryForJellyfinItem(item.id) != null) return false

    val streamUrl = jellyfinRepository.getStreamUrl(server, item, mediaSource?.id)
    if (streamUrl.isBlank()) return false
    val subtitleTracks =
      jellyfinRepository
        .getSubtitleTracks(server = server, itemId = item.id)
        .getOrDefault(emptyList())

    val extension =
      item.container
        ?.substringBefore(',')
        ?.trim()
        ?.lowercase()
        ?.takeIf { it.isNotBlank() && it.length <= 5 }
        ?: "mkv"

    val locations = downloadManager.locations
    val isEpisode = item.type == "Episode"
    val directory: java.io.File
    val fileName: String
    val displayTitle: String
    if (isEpisode) {
      val seriesName = item.seriesName ?: item.name
      val episodeCode = "S%02dE%02d".format(item.parentIndexNumber ?: 1, item.indexNumber ?: 0)
      directory = locations.jellyfinSeasonDir(seriesName, item.parentIndexNumber)
      fileName = "${DownloadLocations.sanitizeName("$episodeCode - ${item.name}")}.$extension"
      displayTitle = "$seriesName $episodeCode - ${item.name}"
    } else {
      val titleWithYear = item.name + (item.productionYear?.let { " ($it)" } ?: "")
      directory = locations.jellyfinMovieDir(titleWithYear)
      fileName = "${DownloadLocations.sanitizeName(titleWithYear)}.$extension"
      displayTitle = titleWithYear
    }

    val meta =
      DownloadMetadata(
        source = DownloadSources.JELLYFIN,
        title = displayTitle,
        posterUrl = jellyfinRepository.getImageUrl(server, item),
        sourceUrl = streamUrl,
        jellyfinServerId = server.id.toString(),
        jellyfinItemId = item.id,
        jellyfinSeriesName = item.seriesName,
        seasonNumber = item.parentIndexNumber,
        episodeNumber = item.indexNumber,
        isAudio = item.isAudio,
      )

    downloadManager.enqueueVideo(
      url = streamUrl,
      directory = directory,
      fileName = fileName,
      meta = meta,
      // Belt and braces for reverse proxies that strip query-string auth.
      headers = mapOf("X-Emby-Token" to server.accessToken),
    )
    downloadManager.enqueueSubtitleSidecars(
      directory = directory,
      videoFileName = fileName,
      tracks = subtitleTracks,
      headers = mapOf(
        "X-Emby-Token" to server.accessToken,
        "X-MediaBrowser-Token" to server.accessToken,
      ),
    )
    return true
  }

  /** Plays a completed local copy with its sidecar subtitles; true when handled. */
  /** A new tap supersedes any pending launch so slow Jellyfin calls cannot start stale videos later. */
  private fun launchPlayRequest(block: suspend CoroutineScope.() -> Unit) {
    pendingPlayJob?.cancel()
    pendingPlayJob = viewModelScope.launch(Dispatchers.IO, block = block)
  }

  private fun playLocalCopyIfAvailable(
    context: Context,
    item: JellyfinItem,
    title: String,
    posterUrl: String?,
    backdropUrl: String?,
  ): Boolean {
    val download = downloadManager.playableForJellyfinItem(item.id) ?: return false
    MediaUtils.playFile(
      source = download.file.absolutePath,
      context = context,
      launchSource = "jellyfin_download",
      title = title,
      subtitles = downloadManager.sidecarSubtitles(download).map { Uri.fromFile(it) },
      posterUrl = posterUrl,
      backdropUrl = backdropUrl,
      isAudio = item.isAudio,
    )
    return true
  }

  private suspend fun showDownloadToast(message: String) {
    withContext(Dispatchers.Main) {
      android.widget.Toast
        .makeText(getApplication(), message, android.widget.Toast.LENGTH_SHORT)
        .show()
    }
  }

  fun toggleItemFavorite(item: JellyfinItem) {
    val server = _uiState.value.activeServer ?: return
    val newFavoriteState = !item.isFavorite

    // Optimistic UI update
    fun updateItemInList(list: List<JellyfinItem>): List<JellyfinItem> =
      list.map { if (it.id == item.id) it.copy(isFavorite = newFavoriteState) else it }

    fun updateFavoriteRow(list: List<JellyfinItem>, eligible: Boolean): List<JellyfinItem> {
      val withoutItem = list.filter { it.id != item.id }
      if (!newFavoriteState || !eligible) return withoutItem
      return (withoutItem + item.copy(isFavorite = true))
        .sortedBy { it.name.lowercase() }
        .take(16)
    }

    _uiState.update { state ->
      state.copy(
        heroItems = updateItemInList(state.heroItems),
        resumeItems = updateItemInList(state.resumeItems),
        favoriteMovies = updateFavoriteRow(state.favoriteMovies, item.type == "Movie"),
        favoriteSeries = updateFavoriteRow(state.favoriteSeries, item.isSeries || item.type == "Series"),
        latestMovies = updateItemInList(state.latestMovies),
        latestShows = updateItemInList(state.latestShows),
        librarySections = state.librarySections.map { it.copy(items = updateItemInList(it.items)) },
        recommendations = updateItemInList(state.recommendations),
        currentItems =
          if (state.favoriteOnly && !newFavoriteState) {
            state.currentItems.filter { it.id != item.id }
          } else {
            updateItemInList(state.currentItems)
          },
        detailItem = if (state.detailItem?.id == item.id) state.detailItem.copy(isFavorite = newFavoriteState) else state.detailItem,
      )
    }

    viewModelScope.launch {
      jellyfinRepository
        .toggleFavorite(server, item, newFavoriteState)
        .onSuccess {
          val state = _uiState.value
          val active = state.activeServer
          if (state.favoriteOnly) {
            refresh()
          } else if (state.openLibrary == null && active != null) {
            if (state.searchQuery.isNotBlank()) {
              // Refresh the dashboard without stranding an active home search page.
              loadHomeDashboard(active)
              performSearch(state.searchQuery, debounceMs = 0L, startIndex = 0)
            } else {
              refresh()
            }
          }
        }
        .onFailure {
          val failureState = _uiState.value
          val failureActive = failureState.activeServer
          if (failureState.openLibrary != null || failureState.favoriteOnly) {
            refresh()
          } else if (failureActive != null) {
            if (failureState.searchQuery.isNotBlank()) {
              loadHomeDashboard(failureActive)
              performSearch(failureState.searchQuery, debounceMs = 0L, startIndex = 0)
            } else {
              refresh()
            }
          }
        }
    }
  }

  // ============================================================================
  // Server Management & Playback
  // ============================================================================

  fun addServer(
    serverUrl: String,
    serverName: String,
    authMode: JellyfinAuthMode,
    username: String = "",
    password: String = "",
    token: String = "",
    existingServerId: Long? = null,
    onSuccess: () -> Unit,
  ) {
    viewModelScope.launch {
      _uiState.update { it.copy(isAuthenticating = true, authError = null) }

      try {
        val serverToSave =
          if (authMode == JellyfinAuthMode.CREDENTIALS) {
            val authResult =
              withTimeout(30_000L) {
                jellyfinRepository.authenticate(serverUrl, username, password).getOrThrow()
              }

            if (subtitlesPreferences.preferredLanguages.get().isBlank() && !authResult.subtitleLanguage.isNullOrBlank()) {
              subtitlesPreferences.preferredLanguages.set(authResult.subtitleLanguage)
            }
            if (audioPreferences.preferredLanguages.get().isBlank() && !authResult.audioLanguage.isNullOrBlank()) {
              audioPreferences.preferredLanguages.set(authResult.audioLanguage)
            }

            val effectiveUrl = authResult.normalizedServerUrl.ifBlank { JellyfinClient.normalizeUrl(serverUrl) }

            JellyfinServer(
              id = existingServerId ?: 0,
              name = serverName.ifBlank { "Jellyfin (${authResult.username})" },
              serverUrl = effectiveUrl,
              userId = authResult.userId,
              username = authResult.username,
              accessToken = authResult.accessToken,
              lastConnected = System.currentTimeMillis(),
            )
          } else {
            val user =
              withTimeout(30_000L) {
                jellyfinRepository.validateToken(serverUrl, token).getOrThrow()
              }

            if (subtitlesPreferences.preferredLanguages.get().isBlank() && !user.subtitleLanguage.isNullOrBlank()) {
              subtitlesPreferences.preferredLanguages.set(user.subtitleLanguage)
            }
            if (audioPreferences.preferredLanguages.get().isBlank() && !user.audioLanguage.isNullOrBlank()) {
              audioPreferences.preferredLanguages.set(user.audioLanguage)
            }

            val effectiveUrl = user.normalizedServerUrl.ifBlank { JellyfinClient.normalizeUrl(serverUrl) }

            JellyfinServer(
              id = existingServerId ?: 0,
              name = serverName.ifBlank { "Jellyfin (${user.name})" },
              serverUrl = effectiveUrl,
              userId = user.id,
              username = user.name,
              accessToken = token.trim(),
              lastConnected = System.currentTimeMillis(),
            )
          }

        val savedServer =
          if (existingServerId != null && existingServerId > 0) {
            jellyfinRepository.updateServer(serverToSave)
            serverToSave
          } else {
            val id = jellyfinRepository.saveServer(serverToSave)
            serverToSave.copy(id = id)
          }
        // A successful Jellyfin connection can enable the Jellyfin tab automatically, while
        // still respecting the user's global preference for this behavior.
        if (appearancePreferences.autoShowJellyfinTab.get()) {
          appearancePreferences.showJellyfinTab.set(true)
        }
        _uiState.update {
          it.copy(
            isAuthenticating = false,
            authError = null,
            activeServer = savedServer,
          )
        }
        loadHomeDashboard(savedServer)
        onSuccess()
      } catch (e: Exception) {
        val message =
          if (e is TimeoutCancellationException) {
            "Connection timed out. Check the server address and credentials."
          } else {
            e.localizedMessage ?: "Failed to connect to Jellyfin server"
          }
        _uiState.update {
          it.copy(
            isAuthenticating = false,
            authError = message,
          )
        }
      }
    }
  }

  fun deleteServer(server: JellyfinServer) {
    viewModelScope.launch {
      jellyfinRepository.deleteServer(server)
      val remaining = jellyfinRepository.allServers.firstOrNull() ?: emptyList()
      val newActive = remaining.firstOrNull { it.id != server.id }
      _uiState.update {
        it.copy(
          activeServer = newActive,
          openLibrary = null,
          currentItems = emptyList(),
          libraries = emptyList(),
          resumeItems = emptyList(),
        nextUpItems = emptyList(),
          heroItems = emptyList(),
          latestMovies = emptyList(),
          latestShows = emptyList(),
          librarySections = emptyList(),
        )
      }
      if (newActive != null) {
        loadHomeDashboard(newActive)
      }
    }
  }

  fun playItem(
    context: Context,
    item: JellyfinItem,
    startFromBeginning: Boolean = false,
  ) {
    val server = _uiState.value.activeServer ?: return
    launchPlayRequest {
      val targetItem = if (item.type == "MusicAlbum" || item.type == "MusicArtist" || (item.isFolder && item.collectionType == "music")) {
        val tracksResult =
          withTimeoutOrNull(PLAYBACK_LOOKUP_BUDGET_MS) {
            jellyfinRepository.getItems(server = server, parentId = item.id, includeItemTypes = "Audio").getOrNull()
          }
        tracksResult?.items?.firstOrNull() ?: item
      } else if (item.isSeries) {
        val unplayedEpisode =
          withTimeoutOrNull(PLAYBACK_LOOKUP_BUDGET_MS) {
            jellyfinRepository.getItems(
              server = server,
              parentId = item.id,
              includeItemTypes = "Episode",
              sortBy = JellyfinSortBy.NAME,
              isPlayed = false,
              limit = 1,
            ).getOrNull()?.items?.firstOrNull()
          }

        unplayedEpisode
          ?: withTimeoutOrNull(PLAYBACK_LOOKUP_BUDGET_MS) {
            jellyfinRepository.getItems(
              server = server,
              parentId = item.id,
              includeItemTypes = "Episode",
              limit = 1,
            ).getOrNull()?.items?.firstOrNull()
          }
          ?: run {
            val detailItem = _uiState.value.detailItem
            _uiState.value.detailEpisodes.firstOrNull {
              it.type == "Episode" && (it.seriesId == item.id || detailItem?.id == item.id)
            } ?: _uiState.value.currentItems.firstOrNull {
              it.type == "Episode" && it.seriesId == item.id
            }
          }
          ?: run {
            showDownloadToast(
              getApplication<Application>().getString(app.infinity.mpvz.R.string.jellyfin_episode_lookup_failed),
            )
            return@launchPlayRequest
          }
      } else {
        item
      }

      val isAudio = targetItem.isAudio || targetItem.type == "Audio" || targetItem.type == "Song" || item.type == "MusicAlbum" || item.type == "MusicArtist" || item.collectionType == "music"
      val streamUrl = jellyfinRepository.getStreamUrl(server, targetItem)
      val mediaIdentifier = PlaybackIdentity.forUri(streamUrl)
      val posterUrl = jellyfinRepository.getImageUrl(server, targetItem)
      val backdropUrl = jellyfinRepository.getBackdropUrl(server, targetItem)

      val itemTitle =
        when {
          targetItem.seriesName != null && targetItem.indexNumber != null -> "${targetItem.seriesName} S${targetItem.parentIndexNumber ?: 1}E${targetItem.indexNumber} - ${targetItem.name}"
          else -> targetItem.name
        }

      // Offline-first: a completed download plays locally with its sidecar subtitles.
      if (!isAudio) {
        val localDownload = downloadManager.playableForJellyfinItem(targetItem.id)
        if (localDownload != null) {
          if (startFromBeginning) {
            runCatching {
              playbackStateRepository.deleteByTitle(PlaybackIdentity.forUri(localDownload.file.absolutePath))
              playbackStateRepository.deleteByTitle(
                PlaybackIdentity.forUri(Uri.fromFile(localDownload.file).toString()),
              )
            }
          }
          ensureActive()
          withContext(Dispatchers.Main) {
            ensureActive()
            playLocalCopyIfAvailable(
              context = context,
              item = targetItem,
              title = itemTitle,
              posterUrl = posterUrl,
              backdropUrl = backdropUrl,
            )
          }
          return@launchPlayRequest
        }
      }

      if (startFromBeginning) {
        runCatching {
          playbackStateRepository.deleteByTitle(mediaIdentifier)
          playbackStateRepository.deleteByTitle(streamUrl)
        }
      }

      val freshItemDeferred =
        async {
          if (!startFromBeginning) {
            jellyfinRepository.getItem(server, targetItem.id).getOrNull()
          } else {
            null
          }
        }

      val subsDeferred =
        async {
          if (!isAudio) {
            jellyfinRepository
              .getSubtitleTracks(server = server, itemId = targetItem.id)
              .getOrDefault(emptyList())
          } else {
            emptyList()
          }
        }

      val freshItem =
        withTimeoutOrNull(PLAYBACK_METADATA_BUDGET_MS) { freshItemDeferred.await() }
          ?: run {
            freshItemDeferred.cancel()
            targetItem
          }
      val effectivePositionTicks =
        if (!startFromBeginning) {
          freshItem.playbackPositionTicks ?: targetItem.playbackPositionTicks ?: 0L
        } else {
          0L
        }
      val positionSeconds = (effectivePositionTicks / JellyfinClient.TICKS_PER_SECOND).toInt()

      if (positionSeconds > 0 && !isAudio) {
        val durationSec = (freshItem.runTimeTicks ?: targetItem.runTimeTicks ?: 0L) / JellyfinClient.TICKS_PER_SECOND
        runCatching {
          val existing = playbackStateRepository.getVideoDataByTitle(mediaIdentifier)
          val stateToSave =
            existing?.copy(
              lastPosition = positionSeconds,
              timeRemaining = (durationSec - positionSeconds).toInt().coerceAtLeast(0),
            ) ?: PlaybackStateEntity(
              mediaTitle = mediaIdentifier,
              lastPosition = positionSeconds,
              playbackSpeed = 1.0,
              videoZoom = 0f,
              sid = -1,
              secondarySid = -1,
              subDelay = 0,
              subSpeed = 1.0,
              aid = -1,
              audioDelay = 0,
              timeRemaining = (durationSec - positionSeconds).toInt().coerceAtLeast(0),
            )
          playbackStateRepository.upsert(stateToSave)
        }
      }

      val externalSubs =
        withTimeoutOrNull(PLAYBACK_SUBTITLE_BUDGET_MS) { subsDeferred.await() }
          ?: run {
            subsDeferred.cancel()
            emptyList()
          }
      ensureActive()

      var playlistArtists: List<String> = emptyList()
      var playlistVideoSources: List<JellyfinItem> = emptyList()
      val playlistData =
        if (isAudio) {
          val audioSource =
            if (item.id == "virtual_favorites_playlist" || item.id == "favorites") {
              jellyfinRepository.getItems(
                server = server,
                parentId = null,
                includeItemTypes = "Audio",
                isFavorite = true,
                sortBy = JellyfinSortBy.NAME,
                limit = 500,
              ).getOrNull()?.items.orEmpty()
            } else if (item.type == "MusicAlbum" || item.type == "MusicArtist" || (item.isFolder && item.collectionType == "music") || item.type == "Playlist") {
              jellyfinRepository.getItems(server = server, parentId = item.id, includeItemTypes = "Audio").getOrNull()?.items.orEmpty()
            } else {
              val potentialSources = listOf(
                _uiState.value.detailEpisodes,
                _uiState.value.musicTracks,
                _uiState.value.musicJumpBackIn,
                _uiState.value.musicFavorites,
                _uiState.value.latestMusic,
                _uiState.value.currentItems,
              )
              val matchedList = potentialSources.firstOrNull { list ->
                list.any { it.id == targetItem.id }
              }?.filter { it.isAudio || it.type == "Audio" || it.type == "Song" }

              if (!matchedList.isNullOrEmpty() && matchedList.any { it.id == targetItem.id }) {
                matchedList
              } else {
                listOf(targetItem)
              }
            }

          if (audioSource.isNotEmpty()) {
            val uris = ArrayList<Uri>(audioSource.size)
            val titles = ArrayList<String>(audioSource.size)
            val artworks = ArrayList<String>(audioSource.size)
            playlistArtists = audioSource.map { track -> track.seriesName ?: targetItem.seriesName ?: "" }
            var targetIdx = 0
            audioSource.forEachIndexed { idx, track ->
              if (track.id == targetItem.id) targetIdx = idx
              val tUrl = jellyfinRepository.getStreamUrl(server, track)
              val aUrl = jellyfinRepository.getImageUrl(server, track)
              uris.add(Uri.parse(tUrl))
              titles.add(track.name)
              artworks.add(aUrl)
            }
            Triple(uris, titles, targetIdx) to artworks
          } else {
            Triple(emptyList<Uri>(), emptyList<String>(), 0) to emptyList<String>()
          }
        } else if (targetItem.type == "Episode") {
          val episodesSource =
            _uiState.value.detailEpisodes.ifEmpty {
              _uiState.value.currentItems.filter { it.type == "Episode" }
            }

          if (episodesSource.size > 1 && episodesSource.any { it.id == targetItem.id }) {
            val uris = ArrayList<Uri>(episodesSource.size)
            val titles = ArrayList<String>(episodesSource.size)
            var targetIdx = 0
            episodesSource.forEachIndexed { index, ep ->
              if (ep.id == targetItem.id) targetIdx = index
              uris.add(Uri.parse(jellyfinRepository.getStreamUrl(server, ep)))
              titles.add(
                when {
                  ep.seriesName != null && ep.indexNumber != null ->
                    "${ep.seriesName} S${ep.parentIndexNumber ?: 1}E${ep.indexNumber} - ${ep.name}"
                  else -> ep.name
                },
              )
            }
            playlistVideoSources = episodesSource
            Triple(uris, titles, targetIdx) to emptyList<String>()
          } else {
            Triple(emptyList<Uri>(), emptyList<String>(), 0) to emptyList<String>()
          }
        } else {
          Triple(emptyList<Uri>(), emptyList<String>(), 0) to emptyList<String>()
        }

      val (playlistUris, playlistTitles, playlistIndex) = playlistData.first
      val playlistArtworkUrls = playlistData.second

      val headers =
        mapOf(
          "X-Emby-Token" to server.accessToken,
          "X-Emby-Authorization" to JellyfinClient.authHeader(server.accessToken),
        )

      withContext(Dispatchers.Main) {
        ensureActive()
        val preparedQueueItems =
          if (!isAudio && playlistVideoSources.size == playlistUris.size && playlistVideoSources.isNotEmpty()) {
            playlistVideoSources.mapIndexed { index, episode ->
              val hintSource = if (index == playlistIndex) freshItem else episode
              PlaybackItem.fromUri(
                uri = playlistUris[index].toString(),
                title = playlistTitles.getOrNull(index),
                mimeType = "video/*",
                headers = headers,
                artworkUri = posterUrl?.takeIf { index == playlistIndex },
                videoWidth = hintSource.videoWidthHint,
                videoHeight = hintSource.videoHeightHint,
                hdrMetadata = hintSource.isHdrHint,
              )
            }
          } else {
            emptyList()
          }
        MediaUtils.playFile(
          source = streamUrl,
          context = context,
          launchSource = if (isAudio) "jellyfin_music" else "jellyfin_stream",
          title = itemTitle,
          headers = headers,
          mediaDescription = targetItem.overview,
          posterUrl = posterUrl,
          backdropUrl = backdropUrl,
          subtitleTracks = externalSubs,
          playlist = playlistUris,
          playlistIndex = playlistIndex,
          playlistTitles = playlistTitles,
          playlistArtists = playlistArtists,
          playlistArtworkUrls = playlistArtworkUrls,
          isAudio = isAudio,
          preparedQueueItems = preparedQueueItems,
          videoWidth = freshItem.videoWidthHint,
          videoHeight = freshItem.videoHeightHint,
          isHdr = freshItem.isHdrHint,
        )
        viewModelScope.launch(NonCancellable + Dispatchers.IO) {
          jellyfinRepository.reportPlaybackStart(
            serverUrl = server.serverUrl,
            token = server.accessToken,
            itemId = targetItem.id,
            positionTicks = effectivePositionTicks,
          )
        }
      }
    }
  }

  fun playSelected(
    context: Context,
    items: List<JellyfinItem>,
  ) {
    val server = _uiState.value.activeServer ?: return
    val videoPlayable = items.filter { it.isVideo }
    val audioPlayable = items.filter { it.isAudio || it.type == "Audio" || it.type == "Song" }
    val isAudio = videoPlayable.isEmpty() && audioPlayable.isNotEmpty()
    val playable = if (isAudio) audioPlayable else videoPlayable
    if (playable.isEmpty()) return

    val firstItem = playable.first()
    val streamUrl = jellyfinRepository.getStreamUrl(server, firstItem)
    val mediaIdentifier = PlaybackIdentity.forUri(streamUrl)
    val posterUrl = jellyfinRepository.getImageUrl(server, firstItem)
    val backdropUrl = jellyfinRepository.getBackdropUrl(server, firstItem)

    val itemTitle =
      when {
        firstItem.seriesName != null && firstItem.indexNumber != null ->
          "${firstItem.seriesName} S${firstItem.parentIndexNumber ?: 1}E${firstItem.indexNumber} - ${firstItem.name}"
        else -> firstItem.name
      }

    val playlistUris = ArrayList<Uri>(playable.size)
    val playlistTitles = ArrayList<String>(playable.size)
    playable.forEach { item ->
      playlistUris.add(Uri.parse(jellyfinRepository.getStreamUrl(server, item)))
      playlistTitles.add(
        when {
          item.seriesName != null && item.indexNumber != null ->
            "${item.seriesName} S${item.parentIndexNumber ?: 1}E${item.indexNumber} - ${item.name}"
          else -> item.name
        },
      )
    }

    val headers =
      mapOf(
        "X-Emby-Token" to server.accessToken,
        "X-Emby-Authorization" to JellyfinClient.authHeader(server.accessToken),
      )

    launchPlayRequest {
      val freshItem =
        withTimeoutOrNull(PLAYBACK_METADATA_BUDGET_MS) {
          jellyfinRepository.getItem(server, firstItem.id).getOrNull()
        } ?: firstItem
      val effectivePositionTicks = freshItem.playbackPositionTicks ?: firstItem.playbackPositionTicks ?: 0L
      val positionSeconds = (effectivePositionTicks / JellyfinClient.TICKS_PER_SECOND).toInt()

      if (positionSeconds > 0 && !isAudio) {
        val durationSec = (freshItem.runTimeTicks ?: firstItem.runTimeTicks ?: 0L) / JellyfinClient.TICKS_PER_SECOND
        runCatching {
          val existing = playbackStateRepository.getVideoDataByTitle(mediaIdentifier)
          val stateToSave =
            existing?.copy(
              lastPosition = positionSeconds,
              timeRemaining = (durationSec - positionSeconds).toInt().coerceAtLeast(0),
            ) ?: PlaybackStateEntity(
              mediaTitle = mediaIdentifier,
              lastPosition = positionSeconds,
              playbackSpeed = 1.0,
              videoZoom = 0f,
              sid = -1,
              secondarySid = -1,
              subDelay = 0,
              subSpeed = 1.0,
              aid = -1,
              audioDelay = 0,
              timeRemaining = (durationSec - positionSeconds).toInt().coerceAtLeast(0),
            )
          playbackStateRepository.upsert(stateToSave)
        }
      }

      val playlistArtworks = if (isAudio) playable.map { jellyfinRepository.getImageUrl(server, it) } else emptyList()
      ensureActive()
      withContext(Dispatchers.Main) {
        ensureActive()
        val preparedQueueItems =
          if (!isAudio && playable.size == playlistUris.size && playable.isNotEmpty()) {
            playable.mapIndexed { index, video ->
              val hintSource = if (index == 0) freshItem else video
              PlaybackItem.fromUri(
                uri = playlistUris[index].toString(),
                title = playlistTitles.getOrNull(index),
                mimeType = "video/*",
                headers = headers,
                artworkUri = posterUrl?.takeIf { index == 0 },
                videoWidth = hintSource.videoWidthHint,
                videoHeight = hintSource.videoHeightHint,
                hdrMetadata = hintSource.isHdrHint,
              )
            }
          } else {
            emptyList()
          }
        MediaUtils.playFile(
          source = streamUrl,
          context = context,
          launchSource = if (isAudio) "jellyfin_music" else "jellyfin_stream",
          title = itemTitle,
          headers = headers,
          mediaDescription = firstItem.overview,
          posterUrl = posterUrl,
          backdropUrl = backdropUrl,
          playlist = playlistUris,
          playlistIndex = 0,
          playlistTitles = playlistTitles,
          playlistArtists = if (isAudio) playable.map { it.seriesName.orEmpty() } else emptyList(),
          playlistArtworkUrls = playlistArtworks,
          isAudio = isAudio,
          preparedQueueItems = preparedQueueItems,
          videoWidth = freshItem.videoWidthHint,
          videoHeight = freshItem.videoHeightHint,
          isHdr = freshItem.isHdrHint,
        )
        viewModelScope.launch(NonCancellable + Dispatchers.IO) {
          jellyfinRepository.reportPlaybackStart(
            serverUrl = server.serverUrl,
            token = server.accessToken,
            itemId = firstItem.id,
            positionTicks = effectivePositionTicks,
          )
        }
      }
    }
  }

  fun togglePlayed(item: JellyfinItem) {
    val server = _uiState.value.activeServer ?: return
    viewModelScope.launch {
      val targetPlayed = !item.isPlayed
      val result =
        if (targetPlayed) {
          jellyfinRepository.markPlayed(server, item)
        } else {
          jellyfinRepository.markUnplayed(server, item)
        }
      result.onSuccess {
        _uiState.update { state ->
          fun updateList(list: List<JellyfinItem>) =
            list.map {
              if (it.id == item.id) {
                it.copy(
                  isPlayed = targetPlayed,
                  playbackPositionTicks = if (targetPlayed) 0L else it.playbackPositionTicks,
                )
              } else {
                it
              }
            }
          state.copy(
            currentItems = updateList(state.currentItems),
            resumeItems = updateList(state.resumeItems),
            heroItems = updateList(state.heroItems),
            favoriteMovies = updateList(state.favoriteMovies),
            favoriteSeries = updateList(state.favoriteSeries),
            latestMovies = updateList(state.latestMovies),
            latestShows = updateList(state.latestShows),
            librarySections = state.librarySections.map { it.copy(items = updateList(it.items)) },
            detailItem = if (state.detailItem?.id == item.id) state.detailItem.copy(isPlayed = targetPlayed) else state.detailItem,
          )
        }
      }
    }
  }

  fun markSelectedPlayed(
    items: List<JellyfinItem>,
    played: Boolean,
  ) {
    val server = _uiState.value.activeServer ?: return
    viewModelScope.launch {
      val ids = items.map { it.id }.toSet()
      items.forEach { item ->
        launch {
          if (played) {
            jellyfinRepository.markPlayed(server, item)
          } else {
            jellyfinRepository.markUnplayed(server, item)
          }
        }
      }
      _uiState.update { state ->
        fun updateList(list: List<JellyfinItem>) =
          list.map {
            if (it.id in ids) {
              it.copy(
                isPlayed = played,
                playbackPositionTicks = if (played) 0L else it.playbackPositionTicks,
              )
            } else {
              it
            }
          }
        state.copy(
          currentItems = updateList(state.currentItems),
          resumeItems = updateList(state.resumeItems),
          heroItems = updateList(state.heroItems),
          favoriteMovies = updateList(state.favoriteMovies),
          favoriteSeries = updateList(state.favoriteSeries),
          latestMovies = updateList(state.latestMovies),
          latestShows = updateList(state.latestShows),
          librarySections = state.librarySections.map { it.copy(items = updateList(it.items)) },
        )
      }
    }
  }

  fun playRandom(context: Context) {
    val items = (_uiState.value.currentItems.ifEmpty {
      val fromSections = _uiState.value.librarySections.flatMap { it.items }
      if (fromSections.isNotEmpty()) fromSections else _uiState.value.latestMovies + _uiState.value.latestShows
    }).filter { it.isVideo }
    if (items.isNotEmpty()) {
      playItem(context, items.random())
    }
  }

  fun resumeLastPlayed(context: Context) {
    viewModelScope.launch {
      val server = _uiState.value.activeServer ?: return@launch
      val resumeItems = jellyfinRepository.getResumeItems(server, limit = 1).getOrNull()
      val itemToPlay = resumeItems?.firstOrNull() ?: _uiState.value.currentItems.firstOrNull { it.isVideo }
      if (itemToPlay != null) {
        playItem(context, itemToPlay)
      }
    }
  }

  fun getStreamUrl(item: JellyfinItem): String {
    val server = _uiState.value.activeServer ?: return ""
    return jellyfinRepository.getStreamUrl(server, item)
  }

  fun createJellyfinPlaylist(name: String, itemIds: List<String> = emptyList()) {
    val server = _uiState.value.activeServer ?: return
    viewModelScope.launch {
      val res = jellyfinRepository.createPlaylist(server, name, itemIds)
      if (res.isSuccess) {
        val library = _uiState.value.openLibrary
        if (library != null) {
          loadMusicTabItems(server, library, JellyfinMusicTab.PLAYLISTS)
        }
      }
    }
  }

  fun addToJellyfinPlaylist(playlistId: String, itemIds: List<String>) {
    val server = _uiState.value.activeServer ?: return
    viewModelScope.launch {
      jellyfinRepository.addToPlaylist(server, playlistId, itemIds)
    }
  }

  companion object {
    private const val PLAYBACK_LOOKUP_BUDGET_MS = 4_000L
    private const val PLAYBACK_METADATA_BUDGET_MS = 3_000L
    private const val PLAYBACK_SUBTITLE_BUDGET_MS = 2_000L

    fun factory(application: Application): ViewModelProvider.Factory =
      viewModelFactory {
        initializer {
          JellyfinViewModel(application)
        }
      }
  }
}
