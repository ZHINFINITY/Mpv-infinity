/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.browser.audiobooks
import app.infinity.mpvz.ui.theme.GlassDropdownMenu
import app.infinity.mpvz.ui.theme.GlassExposedDropdownMenu

import android.app.Application
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import app.infinity.mpvz.domain.thumbnail.EmbeddedArtworkResolver
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import app.infinity.mpvz.domain.audiobook.AudiobookOnlineMetadata
import app.infinity.mpvz.ui.components.InlineSearchBar
import kotlinx.coroutines.launch
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import app.infinity.mpvz.R
import app.infinity.mpvz.database.entities.Audiobook
import app.infinity.mpvz.database.entities.AudiobookEntity
import app.infinity.mpvz.domain.audiobook.AudiobookSourceIdentity
import app.infinity.mpvz.domain.audiobookshelf.AudiobookshelfBook
import app.infinity.mpvz.domain.audiobookshelf.AudiobookshelfLibrary
import app.infinity.mpvz.preferences.AudiobookSortType
import app.infinity.mpvz.preferences.AudiobookSourceProvider
import app.infinity.mpvz.preferences.BrowserPreferences
import app.infinity.mpvz.preferences.MediaLayoutMode
import app.infinity.mpvz.preferences.MediaServerPreferences
import app.infinity.mpvz.preferences.SortOrder
import app.infinity.mpvz.preferences.preference.collectAsState
import app.infinity.mpvz.presentation.Screen
import app.infinity.mpvz.ui.browser.LocalNavigationBarHeight
import app.infinity.mpvz.ui.browser.components.BrowserTopBar
import app.infinity.mpvz.ui.browser.dialogs.AudiobookSortDialog
import app.infinity.mpvz.ui.icons.AppIcon
import app.infinity.mpvz.ui.icons.Icon
import app.infinity.mpvz.ui.icons.Icons
import app.infinity.mpvz.ui.player.AudiobookPlayback
import app.infinity.mpvz.ui.player.PlaybackSession
import app.infinity.mpvz.ui.player.launchDirectAudiobookFiles
import app.infinity.mpvz.ui.player.launchDirectAudiobookFolder
import app.infinity.mpvz.ui.preferences.MediaServersPreferencesScreen
import app.infinity.mpvz.ui.preferences.PreferencesScreen
import app.infinity.mpvz.ui.utils.LocalBackStack
import app.infinity.mpvz.ui.utils.popSafely
import app.infinity.mpvz.ui.utils.rememberAppHaptics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.koin.compose.koinInject

@Serializable
object AudiobookLibraryScreen : Screen {
  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  override fun Content() {
    val model: AudiobookLibraryViewModel = viewModel()
    val books by model.library.collectAsStateWithLifecycle()
    val error by model.error.collectAsStateWithLifecycle()
    val folderTree by model.folderTree.collectAsStateWithLifecycle()
    val folderLoading by model.folderLoading.collectAsStateWithLifecycle()
    val folderError by model.folderError.collectAsStateWithLifecycle()
    val backStack = LocalBackStack.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = rememberAppHaptics()

    val browserPreferences = koinInject<BrowserPreferences>()
    val mediaServerPreferences = koinInject<MediaServerPreferences>()
    val currentSource by mediaServerPreferences.audiobookSourceProvider.collectAsState()

    val absModel: AudiobookshelfViewModel = viewModel(factory = AudiobookshelfViewModel.factory(context.applicationContext as Application))
    val absState by absModel.uiState.collectAsStateWithLifecycle()

    val sortType by browserPreferences.audiobookSortType.collectAsState()
    val sortOrder by browserPreferences.audiobookSortOrder.collectAsState()
    val layoutMode by browserPreferences.audiobookLayoutMode.collectAsState()

    var isSortMenuExpanded by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(0) }
    var audiobookSubTab by rememberSaveable { mutableStateOf(0) }
    var folderViewOptionsOpen by rememberSaveable { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf(false) }
    var isFolderBrowser by rememberSaveable { mutableStateOf(false) }
    var sourceMenu by remember { mutableStateOf(false) }
    var detailsId by rememberSaveable { mutableStateOf<Long?>(null) }
    var absDetailsBook by remember { mutableStateOf<AudiobookshelfBook?>(null) }
    var absSearchOnlineBook by remember { mutableStateOf<AudiobookshelfBook?>(null) }
    var removeId by rememberSaveable { mutableStateOf<Long?>(null) }
    var editing by remember { mutableStateOf<AudiobookEntity?>(null) }
    var opening by remember { mutableStateOf(false) }
    var playbackError by remember { mutableStateOf<String?>(null) }
    var isLibDropdownOpen by remember { mutableStateOf(false) }
    var isSourceDropdownOpen by remember { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
      val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
        when (event) {
          Lifecycle.Event.ON_STOP -> {
            isSortMenuExpanded = false
            sourceMenu = false
            isLibDropdownOpen = false
            isSourceDropdownOpen = false
          }
          Lifecycle.Event.ON_RESUME -> model.refreshVirtualProgress()
          else -> Unit
        }
      }
      lifecycleOwner.lifecycle.addObserver(observer)
      onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
      if (uris.isNotEmpty()) scope.launch {
        opening = true
        try {
          val tracks = model.resolveDirectAudioFiles(uris)
          launchDirectAudiobookFiles(context, tracks)
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (_: Exception) {
          playbackError = context.getString(R.string.audiobook_play_failed)
        } finally {
          opening = false
        }
      }
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
      if (uri != null) model.chooseFolder(uri)
    }

    val visibleLocalBooks = remember(books, query, filter, sortType, sortOrder) {
      val uniqueLocalBooks = books.orEmpty()
        .filterNot { it.book.sourceKey.startsWith("abs:") }
        .groupBy { book ->
          val identities = book.orderedTracks.map { AudiobookSourceIdentity.key(Uri.parse(it.uri)) }.sorted()
          if (identities.isEmpty()) "source:${AudiobookSourceIdentity.key(book.book.sourceKey)}"
          else "tracks:${identities.joinToString("\n")}"
        }
        .values
        .mapNotNull { duplicates ->
          duplicates.maxWithOrNull(compareBy<Audiobook> { it.book.lastPlayedAt }.thenBy { it.book.addedAt })
        }
      val filtered = filterAudiobooksByProgress(
        uniqueLocalBooks,
        filter,
        progressMs = { it.book.progressMs },
        isFinished = { it.book.finished },
      ).filter { book ->
        listOf(book.book.title, book.book.author, book.book.narrator, book.book.series)
          .any { it.contains(query, ignoreCase = true) }
      }
      val comparator = when (sortType) {
        AudiobookSortType.Title -> compareBy<Audiobook, String>(String.CASE_INSENSITIVE_ORDER) { it.book.title }
        AudiobookSortType.Author -> compareBy<Audiobook, String>(String.CASE_INSENSITIVE_ORDER) { it.book.author }
        AudiobookSortType.Duration -> compareBy { it.durationMs }
        AudiobookSortType.Progress -> compareBy { it.progress }
        AudiobookSortType.LastPlayed -> compareBy { it.book.lastPlayedAt }
        AudiobookSortType.DateAdded -> compareBy { it.book.addedAt }
      }
      if (sortOrder == SortOrder.Descending) {
        filtered.sortedWith(comparator.reversed())
      } else {
        filtered.sortedWith(comparator)
      }
    }

    val visibleAbsBooks = remember(absState.books, query, filter, sortType, sortOrder) {
      val filtered = filterAudiobooksByProgress(
        absState.books,
        filter,
        progressMs = { it.progressMs },
        isFinished = { it.isFinished },
      ).filter { book ->
        listOf(book.title, book.author, book.narrator, book.series, book.description)
          .any { it.contains(query, ignoreCase = true) }
      }
      val comparator = when (sortType) {
        AudiobookSortType.Title -> compareBy<AudiobookshelfBook, String>(String.CASE_INSENSITIVE_ORDER) { it.title }
        AudiobookSortType.Author -> compareBy<AudiobookshelfBook, String>(String.CASE_INSENSITIVE_ORDER) { it.author }
        AudiobookSortType.Duration -> compareBy { it.durationMs }
        AudiobookSortType.Progress -> compareBy { it.progressPercent }
        AudiobookSortType.LastPlayed -> compareBy { it.updatedAt }
        AudiobookSortType.DateAdded -> compareBy { it.addedAt }
      }
      if (sortOrder == SortOrder.Descending) {
        filtered.sortedWith(comparator.reversed())
      } else {
        filtered.sortedWith(comparator)
      }
    }

    val isAbsSource = currentSource == AudiobookSourceProvider.AUDIOBOOKSHELF
    val contentMode = resolveAudiobookLibraryContentMode(
      selectedTabIndex = audiobookSubTab,
      isFolderBrowser = isFolderBrowser,
      isAudiobookshelfSource = isAbsSource,
    )
    val totalCount = if (contentMode == AudiobookLibraryContentMode.SAF_FOLDER_TREE) {
      folderTree?.listings?.values?.sumOf { it.tracks.size } ?: 0
    } else if (isAbsSource) {
      visibleAbsBooks.size
    } else {
      visibleLocalBooks.size
    }

    fun playLocal(book: Audiobook, restart: Boolean = false) {
      if (opening) return
      opening = true
      scope.launch {
        try {
          val directSource = model.directBookSource(book.book.sourceKey)
          if (directSource != null) {
            launchDirectAudiobookFolder(
              context,
              directSource.folderUri,
              directSource.tracks,
              restart = restart,
              queueIdentity = directSource.queueIdentity,
            )
          } else {
            AudiobookPlayback.launch(context, book.book.id, fromBeginning = restart)
          }
          detailsId = null
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (failure: Exception) {
          playbackError = context.getString(R.string.audiobook_play_failed)
        } finally {
          opening = false
        }
      }
    }

    fun playAbs(book: AudiobookshelfBook, restart: Boolean = false) {
      if (opening) return
      opening = true
      scope.launch {
        try {
          absModel.playBook(context, book, startTrackIndex = 0, startPositionMs = if (restart) 0L else book.progressMs, restart = restart)
          absDetailsBook = null
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (failure: Exception) {
          playbackError = context.getString(R.string.audiobook_play_failed)
        } finally {
          opening = false
        }
      }
    }

    fun playDirectFolder(folderUri: String, selectedTrackUri: String?) {
      if (opening) return
      val tracks = folderTree?.tracksUnder(folderUri).orEmpty()
      if (tracks.isEmpty()) return
      opening = true
      try {
        launchDirectAudiobookFolder(context, folderUri, tracks, selectedTrackUri)
      } catch (failure: Exception) {
        playbackError = context.getString(R.string.audiobook_play_failed)
      } finally {
        opening = false
      }
    }

    BackHandler(search) { search = false; query = "" }
    LaunchedEffect(audiobookSubTab) {
      if (audiobookSubTab != 1) folderViewOptionsOpen = false
    }
    val navBarHeight = LocalNavigationBarHeight.current.takeIf { it > 0.dp } ?: 88.dp

    Scaffold(
      containerColor = app.infinity.mpvz.ui.preferences.components.settingsGlassContainerColor(MaterialTheme.colorScheme.surfaceContainer),
      topBar = {
        BrowserTopBar(
          title = when {
            isAbsSource -> ""
            contentMode == AudiobookLibraryContentMode.SAF_FOLDER_TREE -> stringResource(R.string.audiobook_choose_folder)
            else -> stringResource(R.string.audiobooks_title)
          },
          isInSelectionMode = false,
          selectedCount = 0,
          totalCount = totalCount,
          onBackClick = null,
          onCancelSelection = { },
          onSortClick = if (audiobookSubTab == 0) ({ isSortMenuExpanded = true }) else null,
          onSearchClick = { search = !search },
          onSettingsClick = { backStack.add(PreferencesScreen) },
          preSearchActions = {
            if (absState.servers.isNotEmpty()) {
              Box {
                Surface(
                  shape = RoundedCornerShape(16.dp),
                  color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.8f),
                    modifier = Modifier
                      .padding(horizontal = 2.dp, vertical = 4.dp)
                    .clickable { isSourceDropdownOpen = true },
                ) {
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                          modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                  ) {
                    when (currentSource) {
                      AudiobookSourceProvider.AUDIOBOOKSHELF -> {
                        androidx.compose.material3.Icon(
                          painter = painterResource(R.drawable.ic_audiobookshelf),
                          contentDescription = null,
                          modifier = Modifier.size(16.dp),
                          tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                      }
                      else -> {
                        Icon(
                          Icons.RoundedFilled.Folder,
                          contentDescription = null,
                          modifier = Modifier.size(16.dp),
                          tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                      }
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                      text = when (currentSource) {
                        AudiobookSourceProvider.AUDIOBOOKSHELF -> absState.activeServer?.name ?: stringResource(R.string.audiobook_source_audiobookshelf)
                        else -> stringResource(R.string.audiobook_source_local)
                      },
                      style = MaterialTheme.typography.labelMedium,
                      fontWeight = FontWeight.Bold,
                      color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    Spacer(Modifier.width(2.dp))
                    Icon(
                      Icons.RoundedFilled.ArrowDropDown,
                      contentDescription = null,
                      modifier = Modifier.size(16.dp),
                      tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                  }
                }

                GlassDropdownMenu(
                  expanded = isSourceDropdownOpen,
                  onDismissRequest = { isSourceDropdownOpen = false },
                ) {
                  DropdownMenuItem(
                    text = {
                      Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth(),
                      ) {
                        Text(stringResource(R.string.audiobook_source_local))
                        if (currentSource == AudiobookSourceProvider.LOCAL) {
                          Spacer(Modifier.width(12.dp))
                          Icon(
                            Icons.RoundedFilled.Check,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.primary,
                          )
                        }
                      }
                    },
                    leadingIcon = {
                      Icon(Icons.RoundedFilled.Folder, contentDescription = null)
                    },
                    onClick = {
                      mediaServerPreferences.audiobookSourceProvider.set(AudiobookSourceProvider.LOCAL)
                      isSourceDropdownOpen = false
                    },
                  )

                  DropdownMenuItem(
                    text = {
                      Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth(),
                      ) {
                        Text(stringResource(R.string.audiobook_source_audiobookshelf))
                        if (currentSource == AudiobookSourceProvider.AUDIOBOOKSHELF) {
                          Spacer(Modifier.width(12.dp))
                          Icon(
                            Icons.RoundedFilled.Check,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.primary,
                          )
                        }
                      }
                    },
                    leadingIcon = {
                      androidx.compose.material3.Icon(
                        painter = painterResource(R.drawable.ic_audiobookshelf),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurface,
                      )
                    },
                    onClick = {
                      mediaServerPreferences.audiobookSourceProvider.set(AudiobookSourceProvider.AUDIOBOOKSHELF)
                      isFolderBrowser = false
                      isSourceDropdownOpen = false
                    },
                  )

                  HorizontalDivider()

                  DropdownMenuItem(
                    text = { Text(stringResource(R.string.pref_media_servers_title)) },
                    leadingIcon = {
                      Icon(Icons.RoundedFilled.Settings, contentDescription = null)
                    },
                    onClick = {
                      isSourceDropdownOpen = false
                      backStack.add(MediaServersPreferencesScreen)
                    },
                  )
                }
              }
            }
          },
          additionalActions = {
            if (!isAbsSource) {
              Box {
                AudiobookIconButton(Icons.RoundedFilled.Add, stringResource(R.string.audiobook_play_files), !opening) { sourceMenu = true }
                GlassDropdownMenu(sourceMenu, onDismissRequest = { sourceMenu = false }) {
                  DropdownMenuItem(
                    text = { Text(stringResource(R.string.audiobook_play_files)) },
                    leadingIcon = { Icon(Icons.RoundedFilled.PlayCircle, null) },
                    onClick = { sourceMenu = false; files.launch(arrayOf("audio/*")) }
                  )
                  DropdownMenuItem(
                    text = { Text(stringResource(R.string.audiobook_choose_folder)) },
                    leadingIcon = { Icon(Icons.RoundedFilled.FolderOpen, null) },
                    onClick = { sourceMenu = false; isFolderBrowser = true; folder.launch(null) }
                  )
                }
              }
            } else if (absState.libraries.size > 1) {
              Box {
                AudiobookIconButton(Icons.RoundedFilled.Folder, "Switch Library", true) { isLibDropdownOpen = true }
                GlassDropdownMenu(isLibDropdownOpen, onDismissRequest = { isLibDropdownOpen = false }) {
                  absState.libraries.forEach { lib ->
                    DropdownMenuItem(
                      text = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                          Text(lib.name)
                          if (lib.id == absState.activeLibrary?.id) {
                            Spacer(Modifier.width(8.dp))
                            Icon(Icons.RoundedFilled.Check, null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                          }
                        }
                      },
                      onClick = {
                        absModel.selectLibrary(lib)
                        isLibDropdownOpen = false
                      }
                    )
                  }
                }
              }
            }
          },
        )
      },
    ) { padding ->
      Column(Modifier.fillMaxSize().padding(padding)) {
        if (contentMode != AudiobookLibraryContentMode.SAF_FOLDER_TREE && search) {
          InlineSearchBar(
            query = query,
            onQueryChange = { query = it },
            onSearch = { query = it },
            windowInsets = androidx.compose.foundation.layout.WindowInsets(0.dp),
            placeholder = {
              Text(
                stringResource(R.string.audiobook_search),
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
              )
            },
            trailingIcon = {
              IconButton(onClick = { search = false; query = "" }) {
                Icon(Icons.RoundedFilled.Close, contentDescription = stringResource(R.string.generic_cancel))
              }
            },
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
          )
        }

        PrimaryScrollableTabRow(
          selectedTabIndex = audiobookSubTab,
          containerColor = MaterialTheme.colorScheme.surfaceContainer,
          divider = {},
        ) {
          listOf(R.string.audiobook_all, R.string.audiobook_folders).forEachIndexed { index, label ->
            Tab(
              selected = audiobookSubTab == index,
              onClick = {
                audiobookSubTab = index
                haptics.selection(true)
              },
              text = { Text(stringResource(label)) },
            )
          }
          if (audiobookSubTab == 1 && !isAbsSource) {
            IconButton(onClick = { folderViewOptionsOpen = true }) {
              Icon(
                Icons.RoundedFilled.SortByAlpha,
                contentDescription = stringResource(R.string.sort),
                modifier = Modifier.size(24.dp),
              )
            }
          }
        }

        if (contentMode == AudiobookLibraryContentMode.FOLDERS) {
          val selectedFolderPath by model.selectedFolderPath.collectAsStateWithLifecycle()
          app.infinity.mpvz.ui.browser.folderlist.FolderListScreen.MediaStoreFolderListContent(
            audioOnly = true,
            audiobookTab = true,
            embedded = true,
            searchQuery = query,
            rootPath = selectedFolderPath,
            externalViewOptionsOpen = folderViewOptionsOpen,
            onExternalViewOptionsDismiss = { folderViewOptionsOpen = false },
          )
        } else {
        if (shouldShowAudiobookProgressFilters(contentMode)) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          listOf(R.string.audiobook_all, R.string.audiobook_in_progress, R.string.audiobook_finished, R.string.audiobook_not_started)
            .forEachIndexed { index, label ->
              FilterChip(
                selected = filter == index,
                onClick = {
                  if (filter != index) {
                    filter = index
                    haptics.selection(true)
                  }
                },
                label = { Text(stringResource(label)) }
              )
            }
        }
        }

        if (contentMode == AudiobookLibraryContentMode.SAF_FOLDER_TREE) {
          AudiobookFolderBrowserContent(
            tree = folderTree,
            isLoading = folderLoading,
            error = folderError,
            opening = opening,
            bottomPadding = navBarHeight + 16.dp,
            onChooseFolder = { folder.launch(null) },
            onRetry = model::refreshFolder,
            onExit = { isFolderBrowser = false },
            onPlay = ::playDirectFolder,
          )
        } else if (isAbsSource) {
          // --- AUDIOBOOKSHELF VIEW ---
          when {
            absState.servers.isEmpty() -> {
              Column(
                Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
              ) {
                androidx.compose.material3.Icon(
                  painter = painterResource(R.drawable.ic_audiobookshelf),
                  contentDescription = null,
                  modifier = Modifier.size(64.dp),
                  tint = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                  stringResource(R.string.pref_audiobookshelf_no_server),
                  modifier = Modifier.padding(16.dp),
                  style = MaterialTheme.typography.titleMedium,
                )
                Button(onClick = { backStack.add(MediaServersPreferencesScreen) }) {
                  Text(stringResource(R.string.pref_audiobookshelf_add_server))
                }
              }
            }
            absState.isLoading && absState.books.isEmpty() -> {
              Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
              }
            }
            visibleAbsBooks.isEmpty() -> {
              Column(
                Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
              ) {
                Icon(Icons.RoundedFilled.MenuBook, null, modifier = Modifier.size(64.dp), tint = MaterialTheme.colorScheme.onSurface)
                Text(
                  stringResource(R.string.audiobook_empty),
                  modifier = Modifier.padding(16.dp),
                  style = MaterialTheme.typography.titleMedium,
                )
                Button(onClick = { absModel.refresh() }) {
                  Text(stringResource(R.string.ui_refresh))
                }
              }
            }
            layoutMode == MediaLayoutMode.GRID -> {
              LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = navBarHeight + 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
              ) {
                items(visibleAbsBooks, key = { it.id }) { book ->
                  AudiobookGridCard(
                    title = book.title,
                    author = book.author,
                    coverUri = book.coverUrl,
                    progressPercent = book.progressPercent,
                    isFinished = book.isFinished,
                    remainingMs = book.remainingMs,
                    opening = opening,
                    onClick = {
                      absDetailsBook = book
                      absModel.openBookDetails(book)
                    },
                    onPlay = { playAbs(book) },
                  )
                }
              }
            }
            else -> {
              LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = navBarHeight + 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                items(visibleAbsBooks, key = { it.id }) { book ->
                  AudiobookListRow(
                    title = book.title,
                    author = book.author,
                    coverUri = book.coverUrl,
                    progressPercent = book.progressPercent,
                    isFinished = book.isFinished,
                    remainingMs = book.remainingMs,
                    opening = opening,
                    onClick = {
                      absDetailsBook = book
                      absModel.openBookDetails(book)
                    },
                    onPlay = { playAbs(book) },
                  )
                }
              }
            }
          }
        } else {
          // --- LOCAL AUDIOBOOKS VIEW ---
          when {
            books == null || folderLoading && visibleLocalBooks.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            visibleLocalBooks.isEmpty() -> Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center,
              horizontalAlignment = Alignment.CenterHorizontally) {
              Icon(Icons.RoundedFilled.MenuBook, null, modifier = Modifier.size(64.dp), tint = MaterialTheme.colorScheme.onSurface)
              Text(stringResource(R.string.audiobook_empty), modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.titleMedium)
              if (books.orEmpty().isEmpty()) {
                Button(onClick = { files.launch(arrayOf("audio/*")) }, enabled = !opening) {
                  Text(stringResource(R.string.audiobook_play_files))
                }
                TextButton(onClick = { isFolderBrowser = true; folder.launch(null) }, enabled = !opening) {
                  Text(stringResource(R.string.audiobook_choose_folder))
                }
              }
            }
            layoutMode == MediaLayoutMode.GRID -> LazyVerticalGrid(
              columns = GridCells.Adaptive(minSize = 145.dp),
              modifier = Modifier.fillMaxSize(),
              contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = navBarHeight + 16.dp),
              verticalArrangement = Arrangement.spacedBy(14.dp),
              horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
              items(visibleLocalBooks, key = { it.book.id }) { book ->
                AudiobookGridCard(
                  title = book.book.title,
                  author = book.book.author,
                  coverUri = book.book.coverUri,
                  embeddedTrackUri = book.orderedTracks.firstOrNull()?.uri,
                  progressPercent = book.progress,
                  isFinished = book.book.finished,
                  remainingMs = (((book.durationMs - book.book.progressMs).coerceAtLeast(0) / book.book.playbackSpeed).toLong()),
                  opening = opening,
                  onClick = { detailsId = book.book.id },
                  onPlay = { playLocal(book) },
                )
              }
            }
            else -> LazyColumn(
              modifier = Modifier.fillMaxSize(),
              contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = navBarHeight + 16.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              items(visibleLocalBooks, key = { it.book.id }) { book ->
                AudiobookListRow(
                  title = book.book.title,
                  author = book.book.author,
                  coverUri = book.book.coverUri,
                  embeddedTrackUri = book.orderedTracks.firstOrNull()?.uri,
                  progressPercent = book.progress,
                  isFinished = book.book.finished,
                  remainingMs = (((book.durationMs - book.book.progressMs).coerceAtLeast(0) / book.book.playbackSpeed).toLong()),
                  opening = opening,
                  onClick = { detailsId = book.book.id },
                  onPlay = { playLocal(book) },
                )
              }
            }
          }
        }
        }
      }
    }

    if (isSortMenuExpanded) {
      AudiobookSortDialog(
        isOpen = isSortMenuExpanded,
        onDismiss = { isSortMenuExpanded = false },
        sortType = sortType,
        sortOrder = sortOrder,
        layoutMode = layoutMode,
        onSortTypeChange = { browserPreferences.audiobookSortType.set(it) },
        onSortOrderChange = { browserPreferences.audiobookSortOrder.set(it) },
        onLayoutModeChange = { browserPreferences.audiobookLayoutMode.set(it) },
      )
    }

    // Local Book Details Bottom Sheet
    books?.firstOrNull { it.book.id == detailsId }?.let { book ->
      val directSource = model.directBookSource(book.book.sourceKey)
      AudiobookDetailsBottomSheet(
        coverUri = book.book.coverUri,
        fallbackTrackUri = book.orderedTracks.firstOrNull()?.uri,
        title = book.book.title,
        author = book.book.author,
        durationMs = book.durationMs,
        isFinished = book.book.finished,
        hasProgress = book.book.progressMs > 0 && !book.book.finished,
        opening = opening,
        onDismiss = { detailsId = null },
        onPlay = { playLocal(book) },
        onPlayFromBeginning = { playLocal(book, true) },
        details = listOf(
          R.string.audiobook_subtitle to book.book.subtitle,
          R.string.audiobook_author to book.book.author,
          R.string.audiobook_narrator to book.book.narrator,
          R.string.audiobook_series to book.book.series,
          R.string.audiobook_series_part to book.book.seriesPart,
          R.string.audiobook_description to book.book.description,
          R.string.audiobook_genre to book.book.genre,
          R.string.audiobook_language to book.book.language,
          R.string.audiobook_publisher to book.book.publisher,
          R.string.audiobook_published to book.book.publishedYear,
          R.string.audiobook_isbn to book.book.isbn,
          R.string.audiobook_asin to book.book.asin,
        ).filter { it.second.isNotBlank() },
        itemsTitleRes = R.string.audiobook_files,
        items = book.orderedTracks.map { track -> "${track.position + 1}. ${track.fileName}" to bookTime(track.durationMs) },
        onToggleFinished = {
          if (directSource != null) model.setDirectBookFinished(book.book.sourceKey, !book.book.finished)
          else model.setFinished(book.book.id, !book.book.finished)
          detailsId = null
        },
        toggleFinishedEnabled = directSource != null || PlaybackSession.state.value.currentItem?.audiobook?.bookId != book.book.id,
        extraActions = if (directSource == null) {
          {
            TextButton(onClick = { editing = book.book; detailsId = null }) { Text(stringResource(R.string.audiobook_edit)) }
            TextButton(onClick = { removeId = book.book.id; detailsId = null }) {
              Text(stringResource(R.string.audiobook_remove), color = MaterialTheme.colorScheme.error)
            }
          }
        } else null,
      )
    }

    // Audiobookshelf Book Details Bottom Sheet
    absDetailsBook?.let { initialBook ->
      val book = (if (absState.detailBook?.id == initialBook.id) absState.detailBook else null) ?: initialBook
      val absDetails = listOfNotNull(
        book.subtitle.takeIf { it.isNotBlank() && it != "null" }?.let { R.string.audiobook_subtitle to it },
        book.author.takeIf { it.isNotBlank() && it != "null" }?.let { R.string.audiobook_author to it },
        book.narrator.takeIf { it.isNotBlank() && it != "null" }?.let { R.string.audiobook_narrator to it },
        book.series.takeIf { it.isNotBlank() && it != "null" }?.let {
          val partStr = if (book.seriesPart.isNotBlank() && book.seriesPart != "null") " #${book.seriesPart}" else ""
          R.string.audiobook_series to "$it$partStr"
        },
        book.description.takeIf { it.isNotBlank() && it != "null" }?.let { R.string.audiobook_description to it },
        book.genres.takeIf { it.isNotEmpty() }?.let { R.string.audiobook_genre to it.joinToString(", ") },
        book.language.takeIf { it.isNotBlank() && it != "null" }?.let { R.string.audiobook_language to it },
        book.publishedYear.takeIf { it.isNotBlank() && it != "null" }?.let { R.string.audiobook_published to it },
        book.isbn.takeIf { it.isNotBlank() && it != "null" }?.let { R.string.audiobook_isbn to it },
        book.asin.takeIf { it.isNotBlank() && it != "null" }?.let { R.string.audiobook_asin to it },
      )
      val (itemsTitle, itemList) = when {
        book.chapters.isNotEmpty() -> R.string.audiobook_chapters to book.chapters.mapIndexed { i, c -> "${i + 1}. ${c.title}" to bookTime(c.startMs) }
        book.tracks.isNotEmpty() -> R.string.audiobook_files to book.tracks.map { "${it.index + 1}. ${it.title}" to bookTime(it.durationMs) }
        else -> null to emptyList()
      }
      AudiobookDetailsBottomSheet(
        coverUri = book.coverUrl,
        title = book.title,
        author = book.author,
        durationMs = book.durationMs,
        isFinished = book.isFinished,
        hasProgress = book.progressMs > 0 && !book.isFinished,
        opening = opening,
        onDismiss = {
          absDetailsBook = null
          absModel.closeBookDetails()
        },
        onPlay = { playAbs(book) },
        onPlayFromBeginning = { playAbs(book, restart = true) },
        details = absDetails,
        itemsTitleRes = itemsTitle,
        items = itemList,
        onToggleFinished = {
          absModel.syncProgress(
            book = book,
            currentTimeSeconds = if (book.isFinished) 0.0 else (book.durationMs / 1000.0),
            durationSeconds = book.durationMs / 1000.0,
            isFinished = !book.isFinished,
          )
          absDetailsBook = null
          absModel.closeBookDetails()
        },
        extraActions = {
          FilledTonalButton(
            onClick = { absSearchOnlineBook = book },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
          ) {
            Icon(Icons.RoundedFilled.Search, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.audiobook_search_online_title))
          }
        },
      )
    }

    absSearchOnlineBook?.let { book ->
      AudiobookOnlineSearchDialog(
        initialTitle = book.title,
        initialAuthor = book.author,
        onSearch = { title, author -> model.searchOnlineCovers(title, author) },
        onSelect = { result ->
          absModel.updateCover(book.id, result.coverUrl)
          absSearchOnlineBook = null
        },
        onDismiss = { absSearchOnlineBook = null },
      )
    }

    books?.firstOrNull { it.book.id == removeId }?.let { book ->
      AlertDialog(onDismissRequest = { removeId = null }, title = { Text(stringResource(R.string.audiobook_remove)) },
        text = { Text(stringResource(R.string.audiobook_remove_confirmation, book.book.title)) },
        confirmButton = { TextButton(onClick = { model.remove(book.book.id); removeId = null }) { Text(stringResource(R.string.audiobook_remove)) } },
        dismissButton = { TextButton(onClick = { removeId = null }) { Text(stringResource(R.string.generic_cancel)) } })
    }

    editing?.let { book ->
      AudiobookEditDialog(
        book = book,
        onSearchOnline = { title, author -> model.searchOnlineCovers(title, author) },
        onDismiss = { editing = null },
      ) { updatedBook, newCoverUrl ->
        model.edit(updatedBook, newCoverUrl)
        editing = null
      }
    }

    (error ?: playbackError ?: absState.error)?.let { message ->
      AlertDialog(onDismissRequest = { model.dismissError(); playbackError = null }, text = { Text(message) },
        confirmButton = { TextButton(onClick = { model.dismissError(); playbackError = null }) { Text(stringResource(R.string.generic_ok)) } })
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AudiobookDetailsBottomSheet(
  coverUri: String?,
  fallbackTrackUri: String? = null,
  title: String,
  author: String,
  durationMs: Long,
  isFinished: Boolean,
  hasProgress: Boolean,
  opening: Boolean,
  onDismiss: () -> Unit,
  onPlay: () -> Unit,
  onPlayFromBeginning: () -> Unit,
  details: List<Pair<Int, String>>,
  itemsTitleRes: Int?,
  items: List<Pair<String, String>>,
  onToggleFinished: () -> Unit,
  toggleFinishedEnabled: Boolean = true,
  extraActions: (@Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit)? = null,
) {
  ModalBottomSheet(onDismissRequest = onDismiss) {
    Column(
      Modifier
        .fillMaxWidth()
        .heightIn(max = 620.dp)
        .verticalScroll(rememberScrollState())
        .padding(20.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        AudiobookArtwork(uri = coverUri, modifier = Modifier.size(92.dp).clip(RoundedCornerShape(6.dp)), fallbackTrackUri = fallbackTrackUri)
        Column(Modifier.weight(1f)) {
          Text(title, style = MaterialTheme.typography.titleLarge)
          if (author.isNotBlank() && author != "null") {
            Text(author, style = MaterialTheme.typography.bodyLarge)
          }
          Text(bookTime(durationMs), style = MaterialTheme.typography.labelMedium)
        }
      }

      Button(onClick = onPlay, enabled = !opening, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(if (isFinished) R.string.audiobook_start_over else R.string.audiobook_continue))
      }
      if (hasProgress) {
        TextButton(onClick = onPlayFromBeginning, enabled = !opening, modifier = Modifier.fillMaxWidth()) {
          Text(stringResource(R.string.audiobook_start_over))
        }
      }

      details.forEach { (label, value) ->
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
          Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
          Text(value, style = MaterialTheme.typography.bodyMedium)
        }
      }

      if (itemsTitleRes != null && items.isNotEmpty()) {
        HorizontalDivider()
        Text(stringResource(itemsTitleRes), style = MaterialTheme.typography.titleSmall)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 180.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          items(items.size, key = { it }) { index ->
            val (itemTitle, itemDuration) = items[index]
            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
              Text(itemTitle, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
              Text(itemDuration, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
            }
          }
        }
      }

      HorizontalDivider()
      extraActions?.invoke(this)
      TextButton(onClick = onToggleFinished, enabled = toggleFinishedEnabled) {
        Text(stringResource(if (isFinished) R.string.audiobook_mark_unfinished else R.string.audiobook_mark_finished))
      }
    }
  }
}

@Composable
private fun AudiobookEditDialog(
  book: AudiobookEntity,
  onSearchOnline: suspend (String, String?) -> List<AudiobookOnlineMetadata>,
  onDismiss: () -> Unit,
  onSave: (AudiobookEntity, String?) -> Unit,
) {
  var title by rememberSaveable(book.id) { mutableStateOf(book.title) }
  var author by rememberSaveable(book.id) { mutableStateOf(book.author) }
  var narrator by rememberSaveable(book.id) { mutableStateOf(book.narrator) }
  var series by rememberSaveable(book.id) { mutableStateOf(book.series) }
  var part by rememberSaveable(book.id) { mutableStateOf(book.seriesPart) }
  var selectedCoverUrl by rememberSaveable(book.id) { mutableStateOf<String?>(null) }
  var showSearchDialog by rememberSaveable(book.id) { mutableStateOf(false) }

  if (showSearchDialog) {
    AudiobookOnlineSearchDialog(
      initialTitle = title,
      initialAuthor = author,
      onSearch = onSearchOnline,
      onSelect = { result ->
        selectedCoverUrl = result.coverUrl
        if (result.title.isNotBlank()) title = result.title
        result.author?.takeIf(String::isNotBlank)?.let { author = it }
        result.narrator?.takeIf(String::isNotBlank)?.let { narrator = it }
        showSearchDialog = false
      },
      onDismiss = { showSearchDialog = false },
    )
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.audiobook_edit)) },
    text = {
      Column(
        Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        // Cover preview + Search Online button
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          AudiobookArtwork(
            uri = selectedCoverUrl ?: book.coverUri,
            modifier = Modifier.size(72.dp).clip(RoundedCornerShape(8.dp)),
          )
          Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            FilledTonalButton(
              onClick = { showSearchDialog = true },
              shape = RoundedCornerShape(10.dp),
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            ) {
              Icon(
                imageVector = Icons.RoundedFilled.Search,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
              )
              Spacer(Modifier.width(6.dp))
              Text(
                text = stringResource(R.string.audiobook_search_online_title),
                style = MaterialTheme.typography.labelMedium,
              )
            }
          }
        }

        OutlinedTextField(
          value = title,
          onValueChange = { title = it },
          label = { Text(stringResource(R.string.audiobook_title)) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = author,
          onValueChange = { author = it },
          label = { Text(stringResource(R.string.audiobook_author)) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = narrator,
          onValueChange = { narrator = it },
          label = { Text(stringResource(R.string.audiobook_narrator)) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = series,
          onValueChange = { series = it },
          label = { Text(stringResource(R.string.audiobook_series)) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = part,
          onValueChange = { part = it },
          label = { Text(stringResource(R.string.audiobook_series_part)) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      TextButton(
        onClick = {
          onSave(
            book.copy(
              title = title,
              author = author,
              narrator = narrator,
              series = series,
              seriesPart = part,
            ),
            selectedCoverUrl,
          )
        },
        enabled = title.isNotBlank(),
      ) {
        Text(stringResource(R.string.audiobook_save))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text(stringResource(R.string.generic_cancel))
      }
    },
  )
}

@Composable
private fun AudiobookOnlineSearchDialog(
  initialTitle: String,
  initialAuthor: String,
  onSearch: suspend (String, String?) -> List<AudiobookOnlineMetadata>,
  onSelect: (AudiobookOnlineMetadata) -> Unit,
  onDismiss: () -> Unit,
) {
  var searchQuery by rememberSaveable {
    mutableStateOf(
      listOfNotNull(
        initialTitle.trim().takeIf(String::isNotBlank),
        initialAuthor.trim().takeIf(String::isNotBlank),
      ).joinToString(" "),
    )
  }
  var isSearching by remember { mutableStateOf(false) }
  var searchResults by remember { mutableStateOf<List<AudiobookOnlineMetadata>>(emptyList()) }
  var hasSearched by remember { mutableStateOf(false) }
  val scope = rememberCoroutineScope()

  fun performSearch(query: String) {
    if (query.isBlank()) return
    scope.launch {
      isSearching = true
      hasSearched = true
      searchResults = runCatching { onSearch(query, null) }.getOrDefault(emptyList())
      isSearching = false
    }
  }

  LaunchedEffect(Unit) {
    if (searchQuery.isNotBlank()) {
      performSearch(searchQuery)
    }
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Text(stringResource(R.string.audiobook_search_online_title))
    },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        InlineSearchBar(
          query = searchQuery,
          onQueryChange = { searchQuery = it },
          onSearch = ::performSearch,
          windowInsets = androidx.compose.foundation.layout.WindowInsets(0.dp),
          placeholder = {
            Text(
              stringResource(R.string.audiobook_search_online_query),
              maxLines = 1,
              overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
          },
          trailingIcon = {
            IconButton(
              onClick = { performSearch(searchQuery) },
              enabled = searchQuery.isNotBlank() && !isSearching,
            ) { Icon(Icons.RoundedFilled.Search, contentDescription = "Search") }
          },
        )

        if (isSearching) {
          Box(
            modifier = Modifier.fillMaxWidth().height(160.dp),
            contentAlignment = Alignment.Center,
          ) {
            Column(
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              CircularProgressIndicator(modifier = Modifier.size(32.dp))
              Text(
                text = stringResource(R.string.audiobook_search_online_searching),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        } else if (searchResults.isEmpty() && hasSearched) {
          Box(
            modifier = Modifier.fillMaxWidth().height(120.dp),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = stringResource(R.string.audiobook_search_online_empty),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        } else {
          LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            itemsIndexed(
              searchResults,
              key = { index, result -> "${result.provider}:${result.coverUrl}:${result.title}:$index" },
              contentType = { _, _ -> "online_audiobook_result" },
            ) { _, result ->
              Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier
                  .fillMaxWidth()
                  .clickable { onSelect(result) },
              ) {
                Row(
                  modifier = Modifier.padding(8.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                  AudiobookArtwork(
                    uri = result.coverUrl,
                    modifier = Modifier.size(56.dp).clip(RoundedCornerShape(6.dp)),
                  )
                  Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                  ) {
                    Text(
                      text = result.title,
                      style = MaterialTheme.typography.titleSmall,
                      fontWeight = FontWeight.SemiBold,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                    if (!result.author.isNullOrBlank()) {
                      Text(
                        text = result.author,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                      )
                    }
                    if (!result.narrator.isNullOrBlank()) {
                      Text(
                        text = "Narrated by ${result.narrator}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                      )
                    }
                    Text(
                      text = result.provider,
                      style = MaterialTheme.typography.labelSmall,
                      color = MaterialTheme.colorScheme.primary,
                    )
                  }
                }
              }
            }
          }
        }
      }
    },
    confirmButton = {},
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text(stringResource(R.string.generic_cancel))
      }
    },
  )
}

@Composable
internal fun AudiobookArtwork(uri: String?, modifier: Modifier = Modifier, fallbackTrackUri: String? = null) {
  val context = LocalContext.current
  val client = org.koin.compose.koinInject<okhttp3.OkHttpClient>()
  val sources = remember(uri, fallbackTrackUri) { audiobookArtworkSources(uri, fallbackTrackUri) }
  var image by remember(sources) {
    mutableStateOf<ImageBitmap?>(
      sources.firstOrNull { it.kind == AudiobookArtworkSourceKind.COVER_URI }
        ?.uri?.let { app.infinity.mpvz.presentation.components.RemoteImageLoader.getFromMemory(it)?.asImageBitmap() }
    )
  }

  LaunchedEffect(sources) {
    if (sources.isEmpty()) {
      image = null
      return@LaunchedEffect
    }
    val loadedBitmap = withContext(Dispatchers.IO) {
      sources.firstNotNullOfOrNull { source ->
        when (source.kind) {
          AudiobookArtworkSourceKind.COVER_URI -> {
            val isRemote = source.uri.startsWith("http://", ignoreCase = true) || source.uri.startsWith("https://", ignoreCase = true)
            if (isRemote) {
              app.infinity.mpvz.presentation.components.RemoteImageLoader.load(context, client, source.uri)
                ?: EmbeddedArtworkResolver.decodeArtworkUri(context, source.uri)
            } else {
              EmbeddedArtworkResolver.decodeArtworkUri(context, source.uri)
                ?: runCatching {
                  fun stream() = context.contentResolver.openInputStream(Uri.parse(source.uri))
                  val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                  stream()?.use { BitmapFactory.decodeStream(it, null, bounds) }
                  val options = BitmapFactory.Options().apply {
                    inSampleSize = 1
                    while (maxOf(bounds.outWidth, bounds.outHeight) / inSampleSize > 800) inSampleSize *= 2
                  }
                  stream()?.use { BitmapFactory.decodeStream(it, null, options) }
                }.getOrNull()
            }
          }
          AudiobookArtworkSourceKind.EMBEDDED_AUDIO -> runCatching {
            val retriever = MediaMetadataRetriever()
            try {
              retriever.setDataSource(context, Uri.parse(source.uri))
              EmbeddedArtworkResolver.decodeRetrieverArtwork(retriever)
            } finally {
              retriever.release()
            }
          }.getOrNull()
        }
      }
    }
    image = loadedBitmap?.asImageBitmap()
  }

  Box(
    modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainer),
    contentAlignment = Alignment.Center,
  ) {
    val loaded = image
    if (loaded != null) {
      Image(
        bitmap = loaded,
        contentDescription = null,
        modifier = Modifier.fillMaxSize(),
        contentScale = ContentScale.Crop,
      )
    } else {
      Icon(
        Icons.RoundedFilled.MenuBook,
        contentDescription = null,
        modifier = Modifier.fillMaxSize(0.42f),
        tint = MaterialTheme.colorScheme.onSecondaryContainer,
      )
    }
  }
}

internal fun bookTime(milliseconds: Long): String = DateUtils.formatElapsedTime(milliseconds.coerceAtLeast(0) / 1000)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AudiobookIconButton(
  icon: AppIcon,
  label: String,
  enabled: Boolean = true,
  modifier: Modifier = Modifier.padding(horizontal = 2.dp),
  onClick: () -> Unit,
) {
  TooltipBox(
    positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
    tooltip = { PlainTooltip { Text(label) } },
    state = rememberTooltipState(),
  ) {
    IconButton(onClick = onClick, enabled = enabled, modifier = modifier) {
  Icon(
        imageVector = icon,
        contentDescription = label,
        modifier = Modifier.size(24.dp),
        tint = MaterialTheme.colorScheme.onSurface,
      )
    }
  }
}

@Composable
internal fun AudiobookIconButton(
  icon: AppIcon,
  label: String,
  enabled: Boolean,
  onClick: () -> Unit,
) {
  AudiobookIconButton(
    icon = icon,
    label = label,
    enabled = enabled,
    modifier = Modifier.padding(horizontal = 2.dp),
    onClick = onClick,
  )
}

@Composable
private fun AudiobookGridCard(
  title: String,
  author: String,
  coverUri: String?,
  embeddedTrackUri: String? = null,
  progressPercent: Float,
  isFinished: Boolean,
  remainingMs: Long,
  opening: Boolean,
  onClick: () -> Unit,
  onPlay: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    shape = RoundedCornerShape(12.dp),
    color = MaterialTheme.colorScheme.surfaceContainer,
    modifier = modifier.fillMaxWidth().clickable(onClick = onClick),
  ) {
    Column(Modifier.fillMaxWidth().padding(8.dp)) {
      Box(
        Modifier
          .fillMaxWidth()
          .aspectRatio(1f)
          .clip(RoundedCornerShape(8.dp)),
      ) {
        AudiobookArtwork(coverUri, Modifier.fillMaxSize(), embeddedTrackUri)
        if (progressPercent > 0f) {
          LinearProgressIndicator(
            progress = { progressPercent },
            modifier = Modifier
              .align(Alignment.BottomCenter)
              .fillMaxWidth()
              .height(4.dp),
          )
        }
      }
      Spacer(Modifier.height(8.dp))
      Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      if (author.isNotBlank()) {
        Text(
          author,
          style = MaterialTheme.typography.bodySmall,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Spacer(Modifier.height(4.dp))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          if (isFinished) stringResource(R.string.audiobook_finished)
          else stringResource(R.string.audiobook_remaining, bookTime(remainingMs)),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurface,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f, fill = false),
        )
        IconButton(
          onClick = onPlay,
          enabled = !opening,
          modifier = Modifier.size(28.dp),
        ) {
          Icon(
            Icons.RoundedFilled.PlayArrow,
            contentDescription = stringResource(R.string.audiobook_continue),
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.primary,
          )
        }
      }
    }
  }
}

@Composable
private fun AudiobookListRow(
  title: String,
  author: String,
  coverUri: String?,
  embeddedTrackUri: String? = null,
  progressPercent: Float,
  isFinished: Boolean,
  remainingMs: Long,
  opening: Boolean,
  onClick: () -> Unit,
  onPlay: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    shape = RoundedCornerShape(10.dp),
    color = MaterialTheme.colorScheme.surfaceContainer,
    modifier = modifier.fillMaxWidth().clickable(onClick = onClick),
  ) {
    Row(
      Modifier.padding(12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      AudiobookArtwork(coverUri, Modifier.size(76.dp).clip(RoundedCornerShape(6.dp)), embeddedTrackUri)
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (author.isNotBlank()) {
          Text(author, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
          Text(
          if (isFinished) stringResource(R.string.audiobook_finished)
          else stringResource(R.string.audiobook_remaining, bookTime(remainingMs)),
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LinearProgressIndicator(progress = { progressPercent }, modifier = Modifier.fillMaxWidth().height(3.dp))
      }
      AudiobookIconButton(Icons.RoundedFilled.PlayArrow, stringResource(R.string.audiobook_continue), !opening, onPlay)
    }
  }
}
