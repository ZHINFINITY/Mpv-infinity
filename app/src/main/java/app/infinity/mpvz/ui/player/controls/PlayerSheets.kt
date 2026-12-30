/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player.controls

import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.infinity.mpvz.preferences.AdvancedPreferences
import app.infinity.mpvz.presentation.components.PlayerSheet
import app.infinity.mpvz.preferences.MpvConfigControlledFeatures
import app.infinity.mpvz.preferences.MpvConfigOverride
import app.infinity.mpvz.preferences.preference.collectAsState
import app.infinity.mpvz.ui.player.Decoder
import app.infinity.mpvz.ui.player.NativePlaybackSnapshot
import app.infinity.mpvz.ui.player.Panels
import app.infinity.mpvz.ui.player.PlaybackEngineMode
import app.infinity.mpvz.ui.player.PlaybackSession
import app.infinity.mpvz.ui.player.readyForCrop
import app.infinity.mpvz.ui.player.Sheets
import app.infinity.mpvz.ui.player.TrackNode
import app.infinity.mpvz.ui.player.controls.components.MpvConfigOwnedSheet
import app.infinity.mpvz.ui.player.controls.components.sheets.AmbientSheet
import app.infinity.mpvz.ui.player.controls.components.sheets.AspectRatioSheet
import app.infinity.mpvz.ui.player.controls.components.sheets.AudioTracksSheet
import app.infinity.mpvz.ui.player.controls.components.sheets.ChaptersSheet
import app.infinity.mpvz.ui.player.controls.components.sheets.DecodersSheet
import app.infinity.mpvz.ui.player.controls.components.sheets.FrameNavigationSheet
import app.infinity.mpvz.ui.player.controls.components.sheets.FrameInterpolationFpsSheet
import app.infinity.mpvz.ui.player.controls.components.sheets.JumpToTimeSheet
import app.infinity.mpvz.ui.player.controls.components.sheets.MoreSheet
import app.infinity.mpvz.ui.player.controls.components.sheets.OnlineSubtitleSearchSheet
import app.infinity.mpvz.ui.player.controls.components.sheets.PlaybackSpeedSheet
import app.infinity.mpvz.ui.player.controls.components.sheets.PlaylistSheet
import app.infinity.mpvz.ui.player.controls.components.sheets.SubtitlesSheet
import app.infinity.mpvz.ui.player.controls.components.sheets.VideoZoomSheet
import app.infinity.mpvz.ui.player.controls.components.sheets.VideoQualitySheet
import app.infinity.mpvz.ui.player.controls.components.sheets.VisualizerStyleSheet
import app.infinity.mpvz.ui.utils.currentMpvConfigOverrideOptions
import dev.vivvvek.seeker.Segment
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import org.koin.compose.koinInject
import androidx.compose.runtime.collectAsState as composeCollectAsState

@Composable
fun PlayerSheets(
  sheetShown: Sheets,
  viewModel: app.infinity.mpvz.ui.player.PlayerViewModel,
  // subtitles sheet
  subtitles: ImmutableList<TrackNode>,
  onAddSubtitle: (Uri) -> Unit,
  onToggleSubtitle: (Int) -> Unit,
  isSubtitleSelected: (Int) -> Boolean,
  subtitleSelectionIndicator: (Int) -> String?,
  onRemoveSubtitle: (Int) -> Unit,
  // audio sheet
  audioTracks: ImmutableList<TrackNode>,
  onAddAudio: (Uri) -> Unit,
  onSelectAudio: (TrackNode) -> Unit,
  // chapters sheet
  chapter: Segment?,
  chapters: ImmutableList<Segment>,
  onSeekToChapter: (Int) -> Unit,
  // Decoders sheet
  decoder: Decoder,
  onUpdateDecoder: (Decoder) -> Unit,
  selectedEngine: PlaybackEngineMode = PlaybackEngineMode.MPV,
  onSelectEngine: (PlaybackEngineMode) -> Unit = {},
  // Speed sheet
  speed: Float,
  speedPresets: List<Float>,
  onSpeedChange: (Float) -> Unit,
  onAddSpeedPreset: (Float) -> Unit,
  onRemoveSpeedPreset: (Float) -> Unit,
  onResetSpeedPresets: () -> Unit,
  onMakeDefaultSpeed: (Float) -> Unit,
  onResetDefaultSpeed: () -> Unit,
  // More sheet
  sleepTimerTimeRemaining: Int,
  onStartSleepTimer: (Int) -> Unit,
  onOpenPanel: (Panels) -> Unit,
  onShowSheet: (Sheets) -> Unit,
  activeEngine: PlaybackEngineMode = PlaybackEngineMode.MPV,
  nativeSnapshot: NativePlaybackSnapshot = NativePlaybackSnapshot(),
  onDisableNativeSubtitles: () -> Unit = {},
  onDismissRequest: () -> Unit,
) {
  val nativeActive = activeEngine == PlaybackEngineMode.NATIVE
  val configOwnedOptions = if (sheetShown == Sheets.AspectRatios && !nativeActive) {
    currentMpvConfigOverrideOptions()
  } else {
    val stored by koinInject<AdvancedPreferences>().mpvConfOverrides.collectAsState()
    remember(stored) { MpvConfigOverride.resolveOptionNames(stored) }
  }
  val fullyOwnedOptions =
    when (sheetShown) {
      Sheets.Decoders -> MpvConfigControlledFeatures.HARDWARE_DECODER
      Sheets.AmbientConfig -> MpvConfigControlledFeatures.AMBIENT
      Sheets.Equalizer -> setOf("af")
      Sheets.AspectRatios -> if (nativeActive) null else MpvConfigControlledFeatures.VIDEO_ASPECT
      else -> null
    }
  if (fullyOwnedOptions?.any(configOwnedOptions::contains) == true) {
    MpvConfigOwnedSheet(onDismissRequest)
    return
  }

  when (sheetShown) {
    Sheets.None -> {}
    Sheets.FrameInterpolationFps -> {
      val activity = androidx.activity.compose.LocalActivity.current as app.infinity.mpvz.ui.player.PlayerActivity
      FrameInterpolationFpsSheet(activity = activity, onDismissRequest = onDismissRequest)
    }
    Sheets.SubtitleTracks -> {
      val subtitlesPicker =
        rememberLauncherForActivityResult(
          ActivityResultContracts.OpenDocument(),
        ) {
          if (it == null) return@rememberLauncherForActivityResult
          onAddSubtitle(it)
        }

      val subtitlesPreferences = koinInject<app.infinity.mpvz.preferences.SubtitlesPreferences>()
      val savedPickerPath = subtitlesPreferences.pickerPath.get()

      val currentMediaTitle = viewModel.currentMediaTitle
      val matchToName =
        if (currentMediaTitle.isNotBlank()) {
          // Remove extension if present to improve matching
          currentMediaTitle.substringBeforeLast(".")
        } else {
          null
        }

      var showFilePicker by remember { mutableStateOf(false) }

      if (showFilePicker) {
        app.infinity.mpvz.ui.browser.dialogs.FilePickerDialog(
          isOpen = true,
          currentPath = savedPickerPath,
          onDismiss = { showFilePicker = false },
          onPathChanged = { path ->
            if (path != null) {
              subtitlesPreferences.pickerPath.set(path)
            }
          },
          onFileSelected = { path ->
            showFilePicker = false
            onAddSubtitle(Uri.parse("file://$path"))
          },
          onSystemPickerRequest = {
            showFilePicker = false
            subtitlesPicker.launch(
              arrayOf(
                "text/plain",
                "text/srt",
                "text/vtt",
                "application/x-subrip",
                "application/x-subtitle",
                "text/x-ssa",
                "*/*",
              ),
            )
          },
          matchToName = matchToName,
        )
      }

      val isTranslating by viewModel.isTranslatingSub.composeCollectAsState()
      val translationProgress by viewModel.translationProgress.composeCollectAsState()
      val translationStatus by viewModel.translationStatus.composeCollectAsState()
      val translatingTrackId by viewModel.translatingTrackId.composeCollectAsState()
      val translatingTrackName by viewModel.translatingTrackName.composeCollectAsState()
      val isGeneratingSubtitles by viewModel.isGeneratingSubtitles.composeCollectAsState()
      val subtitleGenerationProgress by viewModel.subtitleGenerationProgress.composeCollectAsState()
      val subtitleGenerationStatus by viewModel.subtitleGenerationStatus.composeCollectAsState()
      val aiPreferences = koinInject<app.infinity.mpvz.preferences.AiPreferences>()
      val aiEnabled by aiPreferences.enabled.collectAsState()
      val translationProvider by aiPreferences.embeddedSubtitleTranslationProvider.collectAsState()
      val embeddedTranslationAvailable = aiEnabled || translationProvider == "Google Translate"
      val realtimeSubsEnabled by aiPreferences.realtimeSubsEnabled.collectAsState()
      val autoTranslateLanguages by aiPreferences.autoTranslateLanguages.collectAsState()
      val embeddedTranslationLanguage by aiPreferences.embeddedSubtitleTargetLanguage.collectAsState()
      val selectedEmbeddedLanguage =
        embeddedTranslationLanguage.ifBlank { autoTranslateLanguages.split(",").firstOrNull { it.isNotBlank() }?.trim().orEmpty() }

      val subtitlesOff = subtitles.none { isSubtitleSelected(it.id) }

      SubtitlesSheet(
        tracks = subtitles.toImmutableList(),
        onToggleSubtitle = onToggleSubtitle,
        isSubtitleSelected = isSubtitleSelected,
        subtitleSelectionIndicator = subtitleSelectionIndicator,
        onAddSubtitle = { showFilePicker = true },
        onRemoveSubtitle = onRemoveSubtitle,
        onOpenSubtitleSettings = { onOpenPanel(Panels.SubtitleSettings) },
        onOpenSubtitleDelay = { onOpenPanel(Panels.SubtitleDelay) },
        delayControlEnabled =
          setOf("sub-delay", "secondary-sub-delay", "sub-speed", "secondary-sub-speed")
            .any { it !in configOwnedOptions },
        onOpenOnlineSearch = { onShowSheet(Sheets.OnlineSubtitleSearch) },
        onDismissRequest = onDismissRequest,
        onTranslateSubtitle = { track, lang -> viewModel.translateSubtitle(track, lang) },
        onTranslateEmbeddedSubtitle = { track, lang ->
          viewModel.translateEmbeddedSubtitleWholeTrack(track, lang)
        },
        onGenerateSubtitle = { viewModel.generateSubtitles("", "") },
        onCancelTranslation = { viewModel.cancelTranslation() },
        isTranslating = isTranslating,
        translationProgress = translationProgress,
        translationStatus = translationStatus,
        isGeneratingSubtitles = isGeneratingSubtitles,
        subtitleGenerationProgress = subtitleGenerationProgress,
        subtitleGenerationStatus = subtitleGenerationStatus,
        translatingTrackId = translatingTrackId,
        translatingTrackName = translatingTrackName,
        autoTranslateLanguages = autoTranslateLanguages,
        embeddedTranslationLanguage = selectedEmbeddedLanguage,
        onEmbeddedTranslationLanguageChange = { aiPreferences.embeddedSubtitleTargetLanguage.set(it) },
        aiEnabled = embeddedTranslationAvailable,
        realtimeSubsEnabled = realtimeSubsEnabled,
        subtitlesOff = subtitlesOff,
        onDisableSubtitles = {
          if (activeEngine == PlaybackEngineMode.NATIVE) {
            onDisableNativeSubtitles()
          } else {
            viewModel.disableMpvSubtitles()
          }
        },
      )
    }

    Sheets.OnlineSubtitleSearch -> {
      val isSearching by viewModel.isSearchingSub.composeCollectAsState()
      val isDownloading by viewModel.isDownloadingSub.composeCollectAsState()
      val results by viewModel.onlineSubtitleSearchResults.composeCollectAsState()
      val isOnlineSectionExpanded by viewModel.isOnlineSectionExpanded.composeCollectAsState()
      val subtitlesPreferences = koinInject<app.infinity.mpvz.preferences.SubtitlesPreferences>()
      val subtitleSearchMode by subtitlesPreferences.onlineSubtitleSearchMode.collectAsState()

      // Media Search / Autocomplete
      val mediaResults by viewModel.mediaSearchResults.composeCollectAsState()
      val isSearchingMedia by viewModel.isSearchingMedia.composeCollectAsState()

      // TV Show / Seasons / Episodes
      val selectedTvShow by viewModel.selectedTvShow.composeCollectAsState()
      val isFetchingTvDetails by viewModel.isFetchingTvDetails.composeCollectAsState()
      val selectedSeason by viewModel.selectedSeason.composeCollectAsState()
      val seasonEpisodes by viewModel.seasonEpisodes.composeCollectAsState()
      val isFetchingEpisodes by viewModel.isFetchingEpisodes.composeCollectAsState()
      val selectedEpisode by viewModel.selectedEpisode.composeCollectAsState()

      OnlineSubtitleSearchSheet(
        onDismissRequest = onDismissRequest,
        onDownloadOnline = { viewModel.downloadSubtitle(it) },
        isSearching = isSearching,
        isDownloading = isDownloading,
        searchResults = results.toImmutableList(),
        isOnlineSectionExpanded = isOnlineSectionExpanded,
        onToggleOnlineSection = { viewModel.toggleOnlineSection() },
        mediaTitle = viewModel.currentMediaTitle,
        showWyzieSelection = subtitleSearchMode != app.infinity.mpvz.repository.subtitle.OnlineSubtitleSearchMode.SUBHUB,
        // Autocomplete & Series Selection
        mediaSearchResults = mediaResults.toImmutableList(),
        isSearchingMedia = isSearchingMedia,
        onSearchMedia = viewModel::searchOnlineSubtitles,
        onSelectMedia = { viewModel.selectMedia(it) },
        selectedTvShow = selectedTvShow,
        isFetchingTvDetails = isFetchingTvDetails,
        selectedSeason = selectedSeason,
        onSelectSeason = { viewModel.selectSeason(it) },
        seasonEpisodes = seasonEpisodes.toImmutableList(),
        isFetchingEpisodes = isFetchingEpisodes,
        selectedEpisode = selectedEpisode,
        onSelectEpisode = { viewModel.selectEpisode(it) },
        onClearMediaSelection = { viewModel.clearMediaSelection() },
      )
    }

    Sheets.AudioTracks -> {
      val audioPicker =
        rememberLauncherForActivityResult(
          ActivityResultContracts.OpenDocument(),
        ) {
          if (it == null) return@rememberLauncherForActivityResult
          onAddAudio(it)
        }

      val audioPreferences = koinInject<app.infinity.mpvz.preferences.AudioPreferences>()
      val savedPickerPath = audioPreferences.pickerPath.get()

      val currentMediaTitle = viewModel.currentMediaTitle
      val matchToName =
        if (currentMediaTitle.isNotBlank()) {
          currentMediaTitle.substringBeforeLast(".")
        } else {
          null
        }

      var showAudioFilePicker by remember { mutableStateOf(false) }

      val audioAllowedExtensions =
        remember {
          listOf(
            // Common compressed audio
            "mp3", "m4a", "aac", "ogg", "oga", "opus", "wma",
            // Lossless audio
            "flac", "alac", "wav", "wave", "ape", "tta", "tak", "aif", "aiff", "aifc",
            // Multichannel & surround / cinema formats
            "ac3", "eac3", "dts", "dtshd", "dts-hd", "thd", "truehd", "mlp",
            // Audio containers & video files with audio
            "mka", "mkv", "mp4", "webm", "caf", "weba",
            // Voice / telephony
            "amr", "awb", "spx", "3ga",
            // High-resolution DSD
            "dsf", "dff",
            // Legacy / Tracker / Misc
            "au", "snd", "ra", "mp1", "mp2", "mpa", "mpc", "mid", "midi",
          )
        }

      if (showAudioFilePicker) {
        app.infinity.mpvz.ui.browser.dialogs.FilePickerDialog(
          isOpen = true,
          currentPath = savedPickerPath,
          onDismiss = { showAudioFilePicker = false },
          onPathChanged = { path ->
            if (path != null) {
              audioPreferences.pickerPath.set(path)
            }
          },
          onFileSelected = { path ->
            showAudioFilePicker = false
            onAddAudio(Uri.parse("file://$path"))
          },
          onSystemPickerRequest = {
            showAudioFilePicker = false
            audioPicker.launch(
              arrayOf(
                "audio/*",
                "application/ogg",
                "application/x-flac",
                "video/x-matroska",
                "video/*",
                "*/*",
              ),
            )
          },
          matchToName = matchToName,
          allowedExtensions = audioAllowedExtensions,
        )
      }

      AudioTracksSheet(
        tracks = audioTracks,
        onSelect = onSelectAudio,
        onAddAudioTrack = { showAudioFilePicker = true },
        onOpenDelayPanel = { onOpenPanel(Panels.AudioDelay) },
        onOpenEqualizerSheet = { onShowSheet(Sheets.Equalizer) },
        delayControlEnabled = "audio-delay" !in configOwnedOptions,
        equalizerControlEnabled = "af" !in configOwnedOptions,
        audioChannelsEnabled = "audio-channels" !in configOwnedOptions,
        reverseStereoEnabled = "af" !in configOwnedOptions,
        audioEffectsEnabled = "af" !in configOwnedOptions,
        onDismissRequest = onDismissRequest,
      )
    }

    Sheets.VideoQuality -> {
      val videoQualityTracks by viewModel.videoQualityTracks.collectAsState()
      VideoQualitySheet(
        tracks = videoQualityTracks,
        onSelect = viewModel::selectVideoQuality,
        onDismissRequest = onDismissRequest,
      )
    }

    Sheets.JumpToTime -> {
      val mpvPosition by PlaybackSession.propDouble["time-pos"].collectAsState()
      val mpvDuration by PlaybackSession.propDouble["duration"].collectAsState()
      val nativeEngine = activeEngine == PlaybackEngineMode.NATIVE
      JumpToTimeSheet(
        currentPositionSeconds =
          if (nativeEngine) nativeSnapshot.positionMs / 1000.0 else mpvPosition ?: 0.0,
        durationSeconds =
          if (nativeEngine) nativeSnapshot.durationMs / 1000.0 else mpvDuration ?: 0.0,
        onJump = { targetSeconds -> viewModel.seekTo(targetSeconds, fast = false) },
        onDismissRequest = onDismissRequest,
      )
    }

    Sheets.Chapters -> {
      ChaptersSheet(
        chapters,
        currentChapter = chapter,
        onClick = { onSeekToChapter(chapters.indexOf(it)) },
        onDismissRequest,
      )
    }

    Sheets.Decoders -> {
      DecodersSheet(
        selectedDecoder = decoder,
        onSelect = onUpdateDecoder,
        selectedEngine = selectedEngine,
        activeEngine = activeEngine,
        onSelectEngine = onSelectEngine,
        onDismissRequest,
      )
    }

    Sheets.More -> {
      val anime4KUiState by viewModel.anime4KUiState.composeCollectAsState()
      MoreSheet(
        remainingTime = sleepTimerTimeRemaining,
        onStartTimer = onStartSleepTimer,
        onDismissRequest = onDismissRequest,
        onEnterFiltersPanel = { onOpenPanel(Panels.VideoFilters) },
        onEnterLuaScriptsPanel = { onOpenPanel(Panels.LuaScripts) },
        onEnterEqualizerSheet = { onShowSheet(Sheets.Equalizer) },
        anime4KUiState = anime4KUiState,
        onAnime4KModeSelected = viewModel::selectAnime4KMode,
        onAnime4KQualitySelected = viewModel::selectAnime4KQuality,
        filtersEnabled = MpvConfigOverride.VIDEO_FILTERS.optionNames.any { it !in configOwnedOptions },
        equalizerEnabled = "af" !in configOwnedOptions,
        anime4KEnabled = MpvConfigControlledFeatures.ANIME4K.none(configOwnedOptions::contains),
        activeEngine = activeEngine,
        nativeSnapshot = nativeSnapshot,
      )
    }

    Sheets.PlaybackSpeed -> {
      PlaybackSpeedSheet(
        speed,
        onSpeedChange = onSpeedChange,
        speedPresets = speedPresets,
        onAddSpeedPreset = onAddSpeedPreset,
        onRemoveSpeedPreset = onRemoveSpeedPreset,
        onResetPresets = onResetSpeedPresets,
        onMakeDefault = onMakeDefaultSpeed,
        onResetDefault = onResetDefaultSpeed,
        onDismissRequest = onDismissRequest,
        speedControlEnabled = "speed" !in configOwnedOptions,
        pitchCorrectionEnabled = "audio-pitch-correction" !in configOwnedOptions,
      )
    }

    Sheets.VideoZoom -> {
      val videoZoom by viewModel.videoZoom.composeCollectAsState()
      VideoZoomSheet(
        videoZoom = videoZoom,
        onSetVideoZoom = viewModel::setVideoZoom,
        onResetVideoPan = viewModel::resetVideoPan,
        onDismissRequest = onDismissRequest,
        zoomControlEnabled = "video-zoom" !in configOwnedOptions,
        panControlEnabled = setOf("video-pan-x", "video-pan-y").any { it !in configOwnedOptions },
      )
    }

    Sheets.AspectRatios -> {
      val playerPreferences = koinInject<app.infinity.mpvz.preferences.PlayerPreferences>()
      val customRatiosSet by playerPreferences.customAspectRatios.collectAsState()
      val dynamicCrop by playerPreferences.dynamicCrop.collectAsState()
      val session by PlaybackSession.state.composeCollectAsState()
      val autoCropEnabled by playerPreferences.autoCropBlackBars.collectAsState()
      val currentRatio by viewModel.currentAspectRatio.composeCollectAsState()
      val autoCropState by viewModel.autoCropState.composeCollectAsState()
      val customRatios =
        customRatiosSet.mapNotNull { str ->
          val parts = str.split("|")
          if (parts.size == 2) {
            app.infinity.mpvz.ui.player.controls.components.sheets.AspectRatio(
              label = parts[0],
              ratio = parts[1].toDoubleOrNull() ?: return@mapNotNull null,
              isCustom = true,
            )
          } else {
            null
          }
        }

      AspectRatioSheet(
        currentRatio = currentRatio,
        customRatios = customRatios,
        dynamicCrop = dynamicCrop,
        dynamicAllowed = nativeActive || MpvConfigControlledFeatures.DYNAMIC_CROP.none(configOwnedOptions::contains),
        dynamicReady = nativeActive || session.readyForCrop,
        onDynamicCropChanged = { viewModel.setDynamicCrop(it) },
        nativeActive = nativeActive,
        autoCropEnabled = autoCropEnabled,
        autoCropState = autoCropState,
        autoCropControlEnabled = MpvConfigControlledFeatures.AUTO_CROP.none(configOwnedOptions::contains),
        onAutoCropChanged = viewModel::setAutoCropBlackBars,
        onSelectRatio = { ratio ->
          if (ratio < 0) {
            // Default selected - apply Fit mode
            viewModel.changeVideoAspect(app.infinity.mpvz.ui.player.VideoAspect.Fit)
          } else {
            // Custom ratio selected
            viewModel.setCustomAspectRatio(ratio)
          }
        },
        onAddCustomRatio = { label, ratio ->
          playerPreferences.customAspectRatios.set(customRatiosSet + "$label|$ratio")
          viewModel.setCustomAspectRatio(ratio)
        },
        onDeleteCustomRatio = { ratio ->
          val toRemove = "${ratio.label}|${ratio.ratio}"
          playerPreferences.customAspectRatios.set(customRatiosSet - toRemove)
          // If the deleted ratio is currently active, reset to default (Fit)
          if (kotlin.math.abs(currentRatio - ratio.ratio) < 0.01) {
            viewModel.changeVideoAspect(app.infinity.mpvz.ui.player.VideoAspect.Fit)
          }
        },
        onDismissRequest = onDismissRequest,
      )
    }

    Sheets.FrameNavigation -> {
      LaunchedEffect(Unit) {
        viewModel.hideControls()
        viewModel.panelShown.value = Panels.None
      }
      val currentFrame by viewModel.currentFrame.composeCollectAsState()
      val totalFrames by viewModel.totalFrames.composeCollectAsState()
      FrameNavigationSheet(
        currentFrame = currentFrame,
        totalFrames = totalFrames,
        onUpdateFrameInfo = viewModel::updateFrameInfo,
        onPause = viewModel::pause,
        onUnpause = viewModel::unpause,
        onPauseUnpause = viewModel::pauseUnpause,
        onSeekToFrame = { targetFrame, finished ->
          viewModel.seekToFrame(targetFrame, totalFrames, finished)
        },
        onCancelFrameSeek = viewModel::cancelFrameSeek,
        onDismissRequest = onDismissRequest,
        useNativeCapture = viewModel.isNativeEngineActive(),
        nativePositionSecondsProvider = viewModel::nativePlaybackPositionSeconds,
      )
    }

    Sheets.Playlist -> {
      // Refresh playlist items when sheet is shown
      LaunchedEffect(Unit) {
        viewModel.refreshPlaylistItems()
      }

      // Observe playlist updates
      val playlist by viewModel.playlistItems.collectAsState()
      val isAudioOnly by viewModel.isAudioOnly.collectAsState()
      val playerPreferences = koinInject<app.infinity.mpvz.preferences.PlayerPreferences>()
      val isPlaylistSwipeActive by viewModel.isPlaylistSwipeActive.collectAsState()
      val playlistSwipeOffset by viewModel.playlistSwipeOffset.collectAsState()

      val playlistImmutable = remember(playlist) { playlist.toImmutableList() }

      if (playlistImmutable.isNotEmpty()) {
        val totalCount = playlistImmutable.size
        val isM3U = viewModel.isPlaylistM3U()
        PlaylistSheet(
          playlist = playlistImmutable,
          onDismissRequest = onDismissRequest,
          onItemClick = { item ->
            viewModel.playPlaylistItem(item.index)
          },
          onReorder = { from, to ->
            viewModel.reorderPlaylistItem(from, to)
          },
          totalCount = totalCount,
          isM3UPlaylist = isM3U,
          playerPreferences = playerPreferences,
          isSwipeActive = isPlaylistSwipeActive,
          swipeOffset = playlistSwipeOffset,
          isAudioOnly = isAudioOnly,
        )
      } else {
        // Render an intentional state at the actual sheet host instead of a blank popup.
        PlayerSheet(onDismissRequest = onDismissRequest) {
          Column(modifier = Modifier.fillMaxWidth().padding(24.dp)) {
            Text("Playlist is empty", style = MaterialTheme.typography.titleMedium)
            Text(
              "Add tracks to the queue to see them here.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }

    Sheets.AmbientConfig -> {
      AmbientSheet(
        viewModel = viewModel,
        onDismissRequest = onDismissRequest,
      )
    }

    Sheets.Equalizer -> {
      val equalizerState by viewModel.equalizerState.collectAsState()
      app.infinity.mpvz.ui.player.controls.components.sheets.EqualizerSheet(
        state = equalizerState,
        onEnabledChanged = viewModel::setEqualizerEnabled,
        onModeChanged = viewModel::setEqualizerMode,
        onPresetSelected = viewModel::applyEqualizerPreset,
        onBandChanged = viewModel::setEqualizerBandGain,
        onToneChanged = viewModel::setEqualizerTone,
        onToneFocusChanged = viewModel::setEqualizerToneFocus,
        onVolumeBoostChanged = viewModel::setEqualizerVolumeBoost,
        onDismissRequest = onDismissRequest,
      )
    }

    Sheets.AudioProperties -> {
      val properties = remember(activeEngine, nativeSnapshot) { viewModel.getAudioPropertiesData() }
      app.infinity.mpvz.ui.player.controls.components.sheets.AudioPropertiesSheet(
        properties = properties,
        engineLabel = if (activeEngine == PlaybackEngineMode.NATIVE) "Native (Media3)" else "MPV",
        onDismissRequest = onDismissRequest,
      )
    }

    Sheets.VisualizerStyle -> {
      val audioPreferences = koinInject<app.infinity.mpvz.preferences.AudioPreferences>()
      val audioVisualizerStyle by audioPreferences.audioVisualizerStyle.collectAsState()
      VisualizerStyleSheet(
        selectedStyle = audioVisualizerStyle,
        onSelectStyle = { audioPreferences.audioVisualizerStyle.set(it) },
        onDismissRequest = onDismissRequest,
      )
    }

    Sheets.Lyrics -> {
      app.infinity.mpvz.ui.player.controls.components.sheets.LyricsSheet(
        viewModel = viewModel,
        onDismiss = onDismissRequest,
      )
    }

    Sheets.AudioOutput -> {
      app.infinity.mpvz.ui.player.controls.components.sheets.AudioOutputSheet(
        onDismissRequest = onDismissRequest,
      )
    }

    Sheets.AudiobookRewind,
    Sheets.AudiobookSleepTimer -> {
      app.infinity.mpvz.ui.player.controls.components.sheets.AudiobookSheet(
        sheet = sheetShown,
        onChapterEnd = {
          viewModel.sleepAtCurrentChapterEnd()
          onDismissRequest()
        },
        onDismiss = onDismissRequest,
      )
    }
  }
}
