/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import `is`.xyz.mpv.MPVNode
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.WindowManager
import android.util.Log
import android.util.LruCache
import android.view.inputmethod.InputMethodManager
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.net.toUri
import androidx.core.view.WindowInsetsCompat
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.infinity.mpvz.R
import app.infinity.mpvz.domain.anime4k.Anime4KManager
import app.infinity.mpvz.domain.autocrop.AutoCropAnalyzer
import app.infinity.mpvz.domain.autocrop.AutoCropEdges
import app.infinity.mpvz.domain.hdr.HdrToysManager
import app.infinity.mpvz.domain.network.NetworkPlaybackUri
import app.infinity.mpvz.domain.torrent.TorrentStreamingState
import app.infinity.mpvz.domain.torrent.formatTorrentSpeed
import app.infinity.mpvz.domain.syncplay.SyncplayFile
import app.infinity.mpvz.domain.syncplay.SyncplayPlaybackState
import app.infinity.mpvz.preferences.AdvancedPreferences
import app.infinity.mpvz.preferences.AudioChannels
import app.infinity.mpvz.preferences.AudioPreferences
import app.infinity.mpvz.preferences.DecoderPreferences
import app.infinity.mpvz.preferences.GesturePreferences
import app.infinity.mpvz.preferences.MpvConfigOverride
import app.infinity.mpvz.preferences.MpvConfigControlledFeatures
import app.infinity.mpvz.preferences.MpvConfigOverridePolicy
import app.infinity.mpvz.preferences.IntroSegmentProvider
import app.infinity.mpvz.preferences.PlayerPreferences
import app.infinity.mpvz.preferences.SubtitlesPreferences
import app.infinity.mpvz.repository.IntroDbLookupOutcome
import app.infinity.mpvz.repository.IntroDbLookupRequest
import app.infinity.mpvz.repository.IntroDbRepository
import app.infinity.mpvz.repository.SkipSourceRepository
import app.infinity.mpvz.repository.ai.EmbeddedSubtitleTranslator
import app.infinity.mpvz.repository.ai.SubtitleGenerationService
import app.infinity.mpvz.repository.ai.SubtitleTranslator
import app.infinity.mpvz.repository.subtitle.OnlineSubtitle
import app.infinity.mpvz.repository.subtitle.OnlineSubtitleOrchestrator
import app.infinity.mpvz.repository.subtitle.OnlineSubtitleSearchMode
import app.infinity.mpvz.repository.subtitle.OnlineSubtitleSearchRequest
import app.infinity.mpvz.repository.wyzie.WyzieSearchRepository
import app.infinity.mpvz.ui.player.ScriptCurlBridge
import app.infinity.mpvz.ui.player.anime4k.Anime4KUiState
import app.infinity.mpvz.ui.player.anime4k.applyAnime4KShaderChain
import app.infinity.mpvz.ui.player.anime4k.applyAnime4KStabilityOptions
import app.infinity.mpvz.ui.player.anime4k.clearAnime4KShaders
import app.infinity.mpvz.ui.player.anime4k.selectRuntimeStableAnime4K
import app.infinity.mpvz.ui.player.controls.components.sheets.EQ_MAX_DB
import app.infinity.mpvz.ui.player.controls.components.sheets.EQ_MIN_DB
import app.infinity.mpvz.ui.player.controls.components.sheets.EqualizerMode
import app.infinity.mpvz.ui.player.controls.components.sheets.EqualizerPreset
import app.infinity.mpvz.ui.player.controls.components.sheets.EqualizerState
import app.infinity.mpvz.ui.player.ytdlp.YtdlpManager
import app.infinity.mpvz.ui.player.screenshot.ScreenshotMetadata
import app.infinity.mpvz.ui.player.screenshot.ScreenshotSaver
import app.infinity.mpvz.ui.player.screenshot.ScreenshotSettings
import app.infinity.mpvz.ui.preferences.CustomButton
import app.infinity.mpvz.ui.preferences.CustomButtonScriptLanguage
import app.infinity.mpvz.utils.media.AudioEqualizerManager
import app.infinity.mpvz.utils.media.ChecksumUtils
import app.infinity.mpvz.utils.media.EpisodeFilenameParser
import app.infinity.mpvz.utils.media.MediaInfoParser
import app.infinity.mpvz.utils.media.ParsedMediaInfo
import app.infinity.mpvz.utils.media.SubtitleHashUtils
import app.infinity.mpvz.utils.media.SubtitleFilenameMatcher
import app.infinity.mpvz.utils.media.fileExtension
import dev.vivvvek.seeker.Segment
import app.infinity.mpvz.utils.media.resolveSubtitleLookupDirectories
import app.infinity.mpvz.utils.storage.FileTypeUtils
import `is`.xyz.mpv.FastThumbnails
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.io.File
import java.security.MessageDigest
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.properties.ReadOnlyProperty
import kotlin.random.Random
import kotlin.reflect.KProperty
import kotlinx.coroutines.CancellationException

enum class AutoCropState {
  IDLE,
  ANALYZING,
  APPLIED,
  NO_BARS,
  UNSUPPORTED,
  ERROR,
}

internal object CustomButtonScriptFilePolicy {
  private val generatedName =
    Regex(
      """^custombuttons-(lua|js)-\d+-[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\.(lua|js)(?:\.tmp)?$""",
    )

  fun isManaged(fileName: String, targetNames: Set<String>): Boolean {
    if (fileName in targetNames) return true
    val match = generatedName.matchEntire(fileName) ?: return false
    return match.groupValues[1] == match.groupValues[2]
  }
}

@Suppress("TooManyFunctions")
class PlayerViewModel(
  private val hostedInBrowser: Boolean = false,
) : ViewModel(),
  KoinComponent {
  private var hostReference = WeakReference<PlayerHost>(null)
  private val hostOrNull: PlayerHost?
    get() = hostReference.get()

  private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }

  fun minimizeToMiniPlayer(): Boolean = hostOrNull?.minimizeToMiniPlayer() == true

  fun attachHost(host: PlayerHost) {
    hostReference = WeakReference(host)
  }

  fun detachHost(host: PlayerHost) {
    if (hostReference.get() === host) hostReference.clear()
  }
  enum class IntroDbStatusState {
    IDLE,
    LOOKING_UP,
    LOADED,
    NO_SEGMENTS,
    UNRESOLVED,
    ERROR,
    DISABLED,
  }

  data class IntroDbStatus(
    val state: IntroDbStatusState = IntroDbStatusState.IDLE,
    val message: String = "",
    val imdbId: String? = null,
    val segmentCount: Int = 0,
  )

  @Serializable
  private data class IntroMarkerCacheEntry(
    val providerSourceKey: String,
    val outcomeType: String,
    val imdbId: String? = null,
    val message: String = "",
    val segments: List<app.infinity.mpvz.repository.IntroDbSegment> = emptyList(),
    val cachedAtMs: Long = System.currentTimeMillis(),
  )

  private val playerPreferences: PlayerPreferences by inject()
  private val appContext: Context by inject()
  private val gesturePreferences: GesturePreferences by inject()
  private val audioPreferences: AudioPreferences by inject()
  private val subtitlesPreferences: SubtitlesPreferences by inject()

  /**
   * Pushes the typography to mpv through its own `sub-*` options.
   *
   * `sub-ass-style-overrides` — what this used to write — is a hard subtitle update: every write
   * re-decodes the cached subtitle packets, which froze the picture for about a second at the end
   * of a drag, and libass applies it in every override mode, so it also painted the user's colours
   * onto ASS scripts while the override switch said off. The `sub-*` options are OSD updates: mpv
   * re-renders the subtitle layer with the new value on the next frame, and ASS tracks only read
   * them under `sub-ass-override=force` — the override switch itself. With the switch off the
   * script keeps its own font, colours and border; nothing here flips the mode behind the user.
   */
  fun refreshAssStyleOverrides() {
    val fontsDir = java.io.File(appContext.filesDir, "fonts/")
    PlaybackSession.runOnSubtitleStyleWorker {
      applySubtitleLiveStyle(subtitlesPreferences, fontsDir)
      applySubtitleOverrides(subtitlesPreferences.overrideAssSubs.get())
    }
  }

  /**
   * Applies the override switch alone, for a tap on the switch itself.
   *
   * The style fields do not depend on the mode, and a tap that went through [refreshAssStyleOverrides]
   * waited for a style rebuild on the shared worker before the mode reached mpv — the switch then
   * looked dead and the previous line stayed on screen for the length of that wait.
   */
  fun refreshAssOverride() {
    applySubtitleOverrides(subtitlesPreferences.overrideAssSubs.get())
  }

  /**
   * Applies one style field from a slider drag (colour, font size, border size …).
   *
   * The cards used to write the property themselves and then call [refreshAssStyleOverrides] on
   * every slider step: two mpv writes per tick, plus eleven preference reads on the worker, and the
   * direct write never reached the diff cache so the second write always happened.
   */
  fun applySubtitleStyleField(option: String, value: Any) {
    // setSubtitleStyleProperty already coalesces per option, so a drag tick applies immediately
    // instead of queueing one worker task per frame behind the previous ones.
    applySubtitleLiveStyleField(option, value)
  }
  private val aiPreferences: app.infinity.mpvz.preferences.AiPreferences by inject()
  private val advancedPreferences: AdvancedPreferences by inject()
  private val decoderPreferences: DecoderPreferences by inject()
  private val anime4kManager: Anime4KManager by inject()
  private val hdrToysManager: HdrToysManager by inject()
  private val json: Json by inject()
  private val playbackStateDao: app.infinity.mpvz.database.dao.PlaybackStateDao by inject()
  private val aiService: app.infinity.mpvz.repository.ai.AiService by inject()
  private val embeddedSubtitleTranslator: EmbeddedSubtitleTranslator by inject()
  private val subtitleTranslator: SubtitleTranslator by inject()
  private val subtitleGenerationService: SubtitleGenerationService by inject()
  private val realtimeSubtitleService: app.infinity.mpvz.repository.ai.RealtimeSubtitleService by inject()
  private val wyzieRepository: WyzieSearchRepository by inject()
  private val onlineSubtitleOrchestrator: OnlineSubtitleOrchestrator by inject()
  private val introDbRepository: IntroDbRepository by inject()
  private val skipSourceRepository: SkipSourceRepository by inject()
  val syncplayManager: app.infinity.mpvz.domain.syncplay.SyncplayManager by inject()
  private val lyricsRepository: app.infinity.mpvz.repository.lyrics.LyricsRepository by inject()
  private val lyricsTranslationService: app.infinity.mpvz.data.lyrics.LyricsTranslationService by inject()
  private val introMarkerCachePrefs by lazy {
    appContext.getSharedPreferences(INTRO_MARKER_CACHE_PREFS, Context.MODE_PRIVATE)
  }

  private val initialAnime4KUiState
    get() =
      Anime4KUiState(
        isEnabled = decoderPreferences.enableAnime4K.get(),
        selectedMode = decoderPreferences.anime4kMode.get(),
        selectedQuality = decoderPreferences.anime4kQuality.get(),
        usesGpuNext = decoderPreferences.gpuNext.get(),
        usesVulkan = decoderPreferences.useVulkan.get(),
        enableIn4k = decoderPreferences.anime4kIn4k.get(),
      )

  private val anime4KPreferenceState =
    combine(
      decoderPreferences.enableAnime4K.changes(),
      decoderPreferences.anime4kMode.changes(),
      decoderPreferences.gpuNext.changes(),
      decoderPreferences.useVulkan.changes(),
      decoderPreferences.anime4kIn4k.changes(),
    ) { enabled, mode, gpuNext, useVulkan, enableIn4k ->
      Anime4KUiState(
        isEnabled = enabled,
        selectedMode = mode,
        usesGpuNext = gpuNext,
        usesVulkan = useVulkan,
        enableIn4k = enableIn4k,
      )
    }.combine(decoderPreferences.anime4kQuality.changes()) { state, quality ->
      state.copy(selectedQuality = quality)
    }

  val anime4KUiState =
    anime4KPreferenceState
      .combine(PlaybackSession.propInt["video-params/w"]) { state, width ->
        state.copy(videoWidth = width ?: 0)
      }.combine(PlaybackSession.propInt["video-params/h"]) { state, height ->
        state.copy(videoHeight = height ?: 0)
      }.distinctUntilChanged()
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = initialAnime4KUiState,
      )

  // HTTP bridge for Lua/JS scripts — executes curl_request payloads via native libcurl
  private val scriptCurlBridge = ScriptCurlBridge(scope = viewModelScope)

  // Playlist items for the playlist sheet
  private val _playlistItems =
    kotlinx.coroutines.flow
      .MutableStateFlow<List<app.infinity.mpvz.ui.player.controls.components.sheets.PlaylistItem>>(
        emptyList(),
      )
  val playlistItems:
    kotlinx.coroutines.flow.StateFlow<List<app.infinity.mpvz.ui.player.controls.components.sheets.PlaylistItem>> =
    _playlistItems
      .asStateFlow()

  private val _onlineSubtitleSearchResults = MutableStateFlow<List<OnlineSubtitle>>(emptyList())
  val onlineSubtitleSearchResults: StateFlow<List<OnlineSubtitle>> = _onlineSubtitleSearchResults.asStateFlow()

  private val _isDownloadingSub = MutableStateFlow(false)
  val isDownloadingSub: StateFlow<Boolean> = _isDownloadingSub.asStateFlow()

  private val _isSearchingSub = MutableStateFlow(false)
  val isSearchingSub: StateFlow<Boolean> = _isSearchingSub.asStateFlow()

  private val _isOnlineSectionExpanded = MutableStateFlow(true)
  val isOnlineSectionExpanded: StateFlow<Boolean> = _isOnlineSectionExpanded.asStateFlow()

  private val _isTranslatingSub = MutableStateFlow(false)
  val isTranslatingSub: StateFlow<Boolean> = _isTranslatingSub.asStateFlow()

  private val _translatingTrackId = MutableStateFlow<Int?>(null)
  val translatingTrackId: StateFlow<Int?> = _translatingTrackId.asStateFlow()

  private val _translatingTrackName = MutableStateFlow("")
  val translatingTrackName: StateFlow<String> = _translatingTrackName.asStateFlow()

  private val _translationProgress = MutableStateFlow(0f)
  val translationProgress: StateFlow<Float> = _translationProgress.asStateFlow()

  private val _translationStatus = MutableStateFlow("")
  val translationStatus: StateFlow<String> = _translationStatus.asStateFlow()

  // Per-cue fallback translation (used when whole-track extraction cannot handle a format).
  private val _embeddedTranslatedSubtitle = MutableStateFlow<String?>(null)
  val embeddedTranslatedSubtitle: StateFlow<String?> = _embeddedTranslatedSubtitle.asStateFlow()
  private var embeddedCueTranslationJob: Job? = null
  private var embeddedTranslationRequestId = 0L
  private var embeddedTranslationBackoffUntil = 0L
  private var lastEmbeddedCue = ""
  private var nativeSubtitleHiddenForTranslation = false
  private var nativeSubtitleVisibilityListener: ((Boolean) -> Unit)? = null

  private val _isGeneratingSubtitles = MutableStateFlow(false)
  val isGeneratingSubtitles: StateFlow<Boolean> = _isGeneratingSubtitles.asStateFlow()

  private val _subtitleGenerationProgress = MutableStateFlow(0f)
  val subtitleGenerationProgress: StateFlow<Float> = _subtitleGenerationProgress.asStateFlow()

  private val _subtitleGenerationStatus = MutableStateFlow("")
  val subtitleGenerationStatus: StateFlow<String> = _subtitleGenerationStatus.asStateFlow()

  private val _isRealtimeSubsActive = MutableStateFlow(false)
  val isRealtimeSubsActive: StateFlow<Boolean> = _isRealtimeSubsActive.asStateFlow()

  private val _realtimeSubsLanguage = MutableStateFlow("")
  val realtimeSubsLanguage: StateFlow<String> = _realtimeSubsLanguage.asStateFlow()

  private val _realtimeSubsProgress = MutableStateFlow(0f)
  val realtimeSubsProgress: StateFlow<Float> = _realtimeSubsProgress.asStateFlow()

  private val _torrentState = MutableStateFlow<TorrentStreamingState>(TorrentStreamingState.Idle)
  val torrentState: StateFlow<TorrentStreamingState> = _torrentState.asStateFlow()

  private var realtimeSubsJob: Job? = null
  private var realtimeSrtFile: java.io.File? = null

  private var playlistMetadataJob: Job? = null
  private var controlsVisibleForPolling = false
  private var seekBarVisibleForPolling = false
  private val skippedSegments = mutableSetOf<SkipSegment>()
  private var chapterDerivedSegments: List<SkipSegment> = emptyList()
  private var introDbSegments: List<app.infinity.mpvz.repository.IntroDbSegment> = emptyList()
  private var extraProviderSegments: List<SkipSegment> = emptyList()
  @Volatile private var apiChapterMarkersAllowed = false
  private var extraSkipLookupJob: Job? = null
  private var extraSkipLookupAttempted = false
  private var introDbSourceKey: String = IntroSegmentProvider.INTRO_DB.sourceKey
  private var introLookupJob: Job? = null
  private val introKeywordPatterns =
    listOf(
      // English/general
      "intro",
      "opening",
      "opening theme",
      "theme song",
      "title song",
      "creditless opening",
      "clean opening",
      "cold open",
      "prologue",
      "prelude",
      "op",
      "op1",
      "op2",
      "op3",
      "ncop",
      "ncop1",
      "ncop2",
      "nco",
      // Japanese
      "オープニング",
      "オープニングテーマ",
      "主題歌",
      "主題歌op",
      "ノンクレジットop",
      "ノンテロップop",
      "ノンクレop",
      "前期op",
      "後期op",
      "冒頭",
    )

  private val outroKeywordPatterns =
    listOf(
      // English/general
      "outro",
      "ending",
      "ending theme",
      "end credits",
      "credits",
      "credit roll",
      "epilogue",
      "postlude",
      "ed",
      "ed1",
      "ed2",
      "ed3",
      "nced",
      "nced1",
      "nced2",
      "nce",
      "preview",
      "next episode",
      // Japanese
      "エンディング",
      "エンディングテーマ",
      "エンドロール",
      "次回予告",
      "ノンクレジットed",
      "ノンテロップed",
      "ノンクレed",
      "前期ed",
      "後期ed",
      "予告",
      "終幕",
    )

  private val recapKeywordPatterns =
    listOf(
      "recap",
      "summary",
      "story so far",
      "previously on",
      "last time",
      "digest",
      "catch up",
      "振り返り",
      "前回まで",
      "これまで",
      "総集編",
      "おさらい",
    )

  private val creditsKeywordPatterns =
    listOf(
      "credits",
      "end credits",
      "credit roll",
      "rolling credits",
      "staff roll",
      "エンドロール",
      "クレジット",
    )

  private val previewKeywordPatterns =
    listOf(
      "preview",
      "next episode",
      "next week on",
      "up next",
      "teaser",
      "次回予告",
      "予告",
      "次回",
    )

  private val _skipSegments = MutableStateFlow<List<SkipSegment>>(emptyList())
  val skipSegments: StateFlow<List<SkipSegment>> = _skipSegments.asStateFlow()

  @Volatile private var skipSegmentsSnapshot: List<SkipSegment> = emptyList()

  private val _currentSkippableSegment = MutableStateFlow<SkipSegment?>(null)
  val currentSkippableSegment: StateFlow<SkipSegment?> = _currentSkippableSegment.asStateFlow()
  private val _showSkipChipAuto = MutableStateFlow(false)
  val showSkipChipAuto: StateFlow<Boolean> = _showSkipChipAuto.asStateFlow()
  private var pendingIntroLookupTitle: String? = null

  private val _introDbStatus =
    MutableStateFlow(
      if (playerPreferences.enableIntroDb.get()) {
        IntroDbStatus()
      } else {
        IntroDbStatus(
          state = IntroDbStatusState.DISABLED,
          message = "Online skip markers are disabled",
        )
      },
    )
  val introDbStatus: StateFlow<IntroDbStatus> = _introDbStatus.asStateFlow()

  // Media Search / Autocomplete
  private val _mediaSearchResults =
    MutableStateFlow<List<app.infinity.mpvz.repository.wyzie.WyzieTmdbResult>>(emptyList())
  val mediaSearchResults: StateFlow<List<app.infinity.mpvz.repository.wyzie.WyzieTmdbResult>> =
    _mediaSearchResults
      .asStateFlow()

  private val _isSearchingMedia = MutableStateFlow(false)
  val isSearchingMedia: StateFlow<Boolean> = _isSearchingMedia.asStateFlow()

  // TV Show Details
  private val _selectedTvShow = MutableStateFlow<app.infinity.mpvz.repository.wyzie.WyzieTvShowDetails?>(null)
  val selectedTvShow: StateFlow<app.infinity.mpvz.repository.wyzie.WyzieTvShowDetails?> = _selectedTvShow.asStateFlow()

  private val _isFetchingTvDetails = MutableStateFlow(false)
  val isFetchingTvDetails: StateFlow<Boolean> = _isFetchingTvDetails.asStateFlow()

  // Season / Episode
  private val _selectedSeason = MutableStateFlow<app.infinity.mpvz.repository.wyzie.WyzieSeason?>(null)
  val selectedSeason: StateFlow<app.infinity.mpvz.repository.wyzie.WyzieSeason?> = _selectedSeason.asStateFlow()

  private val _seasonEpisodes = MutableStateFlow<List<app.infinity.mpvz.repository.wyzie.WyzieEpisode>>(emptyList())
  val seasonEpisodes: StateFlow<List<app.infinity.mpvz.repository.wyzie.WyzieEpisode>> = _seasonEpisodes.asStateFlow()

  private val _isFetchingEpisodes = MutableStateFlow(false)
  val isFetchingEpisodes: StateFlow<Boolean> = _isFetchingEpisodes.asStateFlow()

  private val _selectedEpisode = MutableStateFlow<app.infinity.mpvz.repository.wyzie.WyzieEpisode?>(null)
  val selectedEpisode: StateFlow<app.infinity.mpvz.repository.wyzie.WyzieEpisode?> = _selectedEpisode.asStateFlow()

  fun toggleOnlineSection() {
    _isOnlineSectionExpanded.value = !_isOnlineSectionExpanded.value
  }

  // Cache for video metadata to avoid re-extracting — LruCache handles bounds + thread-safety
  private val metadataCache = object : android.util.LruCache<String, Pair<String, String>>(100) {}
  private val playbackStateDispatcher = Dispatchers.Default.limitedParallelism(1)
  private val renderPrepDispatcher = Dispatchers.Default.limitedParallelism(1)
  private var autoCropJob: Job? = null
  private var autoCropReadinessJob: Job? = null
  private var autoCropAnalyzedGeneration = -1L
  private var autoCropApplied = false
  // Memory-only analysis cache. This is not playback history and does not enable auto-crop.
  private val autoCropResultCache = LruCache<String, AutoCropEdges>(AUTO_CROP_CACHE_CAPACITY)
  private val _autoCropState = MutableStateFlow(AutoCropState.IDLE)
  val autoCropState: StateFlow<AutoCropState> = _autoCropState.asStateFlow()

  private data class AutoCropSamples(
    val edges: List<AutoCropEdges>,
    val framesWereRotated: Boolean,
  )

  private fun updateMetadataCache(
    key: String,
    value: Pair<String, String>,
  ) {
    metadataCache.put(key, value)
  }

  // MPV-backed scalar state. Keep these initialized before any coroutine can read them.
  private val _paused = MutableStateFlow<Boolean?>(null)
  val paused: Boolean? get() = _paused.value

  private val _pos = MutableStateFlow<Int?>(null)
  val pos: Int? get() = _pos.value

  private val _duration = MutableStateFlow<Int?>(null)
  val duration: Int? get() = _duration.value

  private val _volumeBoostCap = MutableStateFlow<Int?>(null)
  private val volumeBoostCap: Int? get() = _volumeBoostCap.value

  private val _isMpvCoreReady = MutableStateFlow(false)
  private var mpvStateCollectorsJob: Job? = null
  private var detachedPlaybackJob: Job? = null

  // High-precision position and duration for smooth seekbar
  private val _precisePosition = MutableStateFlow(0f)
  val precisePosition = _precisePosition.asStateFlow()

  private val _preciseDuration = MutableStateFlow(0f)
  val preciseDuration = _preciseDuration.asStateFlow()

  private fun parseTracks(node: MPVNode?): List<TrackNode> {
    val fromNode = runCatching { node?.toObject<List<TrackNode>>(json) }.getOrNull()
    if (!fromNode.isNullOrEmpty()) {
      return fromNode
    }
    val trackCount = PlaybackSession.getPropertyInt("track-list/count") ?: 0
    if (trackCount <= 0) return emptyList()
    val fallbackList = mutableListOf<TrackNode>()
    for (i in 0 until trackCount) {
      val id = PlaybackSession.getPropertyInt("track-list/$i/id") ?: continue
      val type = PlaybackSession.getPropertyString("track-list/$i/type") ?: continue
      val title =
        PlaybackSession.getPropertyString("track-list/$i/title")
          ?: PlaybackSession.getPropertyString("track-list/$i/metadata/by-key/title")
          ?: PlaybackSession.getPropertyString("track-list/$i/metadata/by-key/TITLE")
      val lang =
        PlaybackSession.getPropertyString("track-list/$i/lang")
          ?: PlaybackSession.getPropertyString("track-list/$i/metadata/by-key/language")
          ?: PlaybackSession.getPropertyString("track-list/$i/metadata/by-key/lang")
      val selected = PlaybackSession.getPropertyBoolean("track-list/$i/selected")
      val external = PlaybackSession.getPropertyBoolean("track-list/$i/external")
      val default = PlaybackSession.getPropertyBoolean("track-list/$i/default")
      val forced = PlaybackSession.getPropertyBoolean("track-list/$i/forced")
      val codec = PlaybackSession.getPropertyString("track-list/$i/codec")
      val codecDesc = PlaybackSession.getPropertyString("track-list/$i/codec-desc")
      val demuxChannels = PlaybackSession.getPropertyString("track-list/$i/demux-channels")
      val demuxChannelCount = PlaybackSession.getPropertyInt("track-list/$i/demux-channel-count")?.toLong()
      val audioChannels = PlaybackSession.getPropertyInt("track-list/$i/audio-channels")?.toLong()
      val demuxSampleRate = PlaybackSession.getPropertyInt("track-list/$i/demux-samplerate")?.toLong()
      val hearingImpaired = PlaybackSession.getPropertyBoolean("track-list/$i/hearing-impaired")
      val hlsBitrate = PlaybackSession.getPropertyInt("track-list/$i/hls-bitrate")?.toLong()
      val programId = PlaybackSession.getPropertyInt("track-list/$i/program-id")?.toLong()
      val demuxW = PlaybackSession.getPropertyInt("track-list/$i/demux-w")?.toLong()
      val demuxH = PlaybackSession.getPropertyInt("track-list/$i/demux-h")?.toLong()
      val demuxFps = PlaybackSession.getPropertyDouble("track-list/$i/demux-fps")
      val demuxBitrate = PlaybackSession.getPropertyInt("track-list/$i/demux-bitrate")?.toLong()
      val externalFilename = PlaybackSession.getPropertyString("track-list/$i/external-filename")
      val image = PlaybackSession.getPropertyBoolean("track-list/$i/image")
      val albumArt = PlaybackSession.getPropertyBoolean("track-list/$i/albumart")
      fallbackList.add(
        TrackNode(
          id = id,
          type = type,
          title = title,
          lang = lang,
          selected = selected,
          external = external,
          default = default,
          forced = forced,
          codec = codec,
          codecDesc = codecDesc,
          demuxChannels = demuxChannels,
          demuxChannelCount = demuxChannelCount,
          audioChannels = audioChannels,
          demuxSampleRate = demuxSampleRate,
          hearingImpaired = hearingImpaired,
          hlsBitrate = hlsBitrate,
          programId = programId,
          demuxW = demuxW,
          demuxH = demuxH,
          demuxFps = demuxFps,
          demuxBitrate = demuxBitrate,
          externalFilename = externalFilename,
          image = image,
          albumArt = albumArt,
        ),
      )
    }
    return fallbackList
  }

  // These MPV-backed state flows must be initialized before any init block collects them.
  private val nativeSubtitleTracks = MutableStateFlow<List<TrackNode>>(emptyList())
  private val nativeExternalSubtitleTracks = MutableStateFlow<List<TrackNode>>(emptyList())
  private val nativeAudioTracks = MutableStateFlow<List<TrackNode>>(emptyList())
  private val activePlaybackEngine = MutableStateFlow(PlaybackEngineMode.MPV)
  private val nativeChapters = MutableStateFlow<List<Segment>>(emptyList())
  private val jellyfinChapters = MutableStateFlow<List<Segment>>(emptyList())
  @Volatile private var nativeDurationMs: Long = 0L
  private var nativeSubtitleToggleListener: ((Int) -> Unit)? = null
  private var nativeExternalSubtitleToggleListener: ((Int) -> Unit)? = null
  private var nativeAudioToggleListener: ((Int) -> Unit)? = null
  fun setNativeEngineActive(active: Boolean) {
    if (active) _mpvDynamicCrop.value = false
    activePlaybackEngine.value = if (active) PlaybackEngineMode.NATIVE else PlaybackEngineMode.MPV
    // Carry over chapters already read by mpv (e.g. engine switched mid-file) so local skip
    // markers keep working on Native until Media3 publishes its own chapter list.
    if (active && nativeChapters.value.isEmpty()) {
      nativeChapters.value = mpvChapters.value
    }
    syncHardwareAudioFx()
    refreshChapterDerivedSegments(chapters.value)
  }

  fun setNativeTracks(snapshot: NativePlaybackSnapshot) {
    // The audio session only exists after the engine allocated its audio track, which happens
    // after setNativeEngineActive(true) has already synced once. Snapshots are published on
    // engine state changes, so re-sync here to attach hardware AudioFx once a real session exists.
    syncHardwareAudioFx()
    nativeSubtitleTracks.value = snapshot.subtitleTracks.mapIndexedNotNull { index, track ->
      if (track.external) return@mapIndexedNotNull null
      TrackNode(
        // Keep the ID based on the source snapshot index. PlayerActivity resolves the ID back
        // through snapshot.subtitleTracks; using the filtered index selected the wrong track
        // whenever an external subtitle appeared before an embedded one.
        id = -(index + 1),
        type = "sub",
        title = track.label,
        lang = track.language,
        selected = track.selected,
        external = false,
        // Carries the extractor's absolute stream index so whole-track translation can locate
        // this track in the file on the native engine too.
        ffIndex = track.streamIndex?.toLong(),
        codec = track.sampleMimeType,
        codecDesc = track.codecs,
        demuxChannelCount = track.channelCount.takeIf { it > 0 }?.toLong(),
        default = track.isDefault,
        forced = track.isForced,
        hearingImpaired = track.hearingImpaired,
      )
    }
    val externalSelection = snapshot.subtitleTracks
      .filter { it.external }
      .mapNotNull { track -> track.formatId?.removePrefix("external:")?.let { it to track.selected } }
      .toMap()
    if (externalSelection.isNotEmpty()) {
      nativeExternalSubtitleTracks.value = nativeExternalSubtitleTracks.value.map { track ->
        track.externalFilename?.let { rawUri ->
          externalSelection[rawUri]?.let { selected -> track.copy(selected = selected) } ?: track
        } ?: track
      }
    }
    nativeAudioTracks.value = snapshot.audioTracks.mapIndexed { index, track ->
      TrackNode(
        id = -1001 - index,
        type = "audio",
        title = track.label,
        lang = track.language,
        selected = track.selected,
        external = track.external,
        externalFilename = track.formatId?.removePrefix("external:")?.takeIf { track.external },
        codec = track.sampleMimeType,
        codecDesc = track.codecs,
        demuxChannelCount = track.channelCount.takeIf { it > 0 }?.toLong(),
        default = track.isDefault,
        forced = track.isForced,
        hearingImpaired = track.hearingImpaired,
      )
    }
    // Media3 does not expose Matroska Chapters for every extractor/source. Do not erase a chapter
    // list already obtained from mpv while the native engine is still preparing its tracks.
    val previousDurationMs = nativeDurationMs
    nativeDurationMs = snapshot.durationMs.coerceAtLeast(0L)
    if (snapshot.chaptersKnown) {
      nativeChapters.value = snapshot.chapters.map { chapter ->
        Segment(chapter.title, chapter.startSeconds)
      }
    }
    if (nativeDurationMs > 0L && nativeDurationMs != previousDurationMs) {
      refreshChapterDerivedSegments(
        if (activePlaybackEngine.value == PlaybackEngineMode.NATIVE) {
          nativeChapters.value.ifEmpty { jellyfinChapters.value }
        } else {
          chapters.value
        },
      )
      checkPendingIntroLookup()
    }
  }

  fun setNativeSubtitleTracks(tracks: List<NativeTrack>) {
    setNativeTracks(NativePlaybackSnapshot(durationMs = nativeDurationMs, subtitleTracks = tracks))
  }

  fun setNativeSubtitleToggleListener(listener: ((Int) -> Unit)?) {
    nativeSubtitleToggleListener = listener
  }

  fun setNativeSubtitleVisibilityListener(listener: ((Boolean) -> Unit)?) {
    nativeSubtitleVisibilityListener = listener
  }

  fun setNativeExternalSubtitleToggleListener(listener: ((Int) -> Unit)?) {
    nativeExternalSubtitleToggleListener = listener
  }

  fun registerNativeExternalSubtitle(uri: Uri, fileName: String, selected: Boolean) {
    val uriString = uri.toString()
    if (nativeExternalSubtitleTracks.value.any { it.externalFilename == uriString }) {
      setNativeExternalSubtitleSelected(
        nativeExternalSubtitleTracks.value.first { it.externalFilename == uriString }.id,
        selected,
      )
      return
    }
    val id = -10_000 - nativeExternalSubtitleTracks.value.size
    nativeExternalSubtitleTracks.value = nativeExternalSubtitleTracks.value + TrackNode(
      id = id,
      type = "sub",
      title = fileName,
      selected = selected,
      external = true,
      externalFilename = uriString,
    )
  }

  fun setNativeExternalSubtitleSelected(id: Int, selected: Boolean) {
    nativeExternalSubtitleTracks.value = nativeExternalSubtitleTracks.value.map { track ->
      if (track.id == id) track.copy(selected = selected) else track
    }
  }

  fun clearNativeExternalSubtitles() {
    nativeExternalSubtitleTracks.value = emptyList()
  }

  fun setNativeAudioToggleListener(listener: ((Int) -> Unit)?) {
    nativeAudioToggleListener = listener
  }

  private val allTracks: StateFlow<List<TrackNode>> =
    PlaybackSession.propNode["track-list"]
      .map { node -> parseTracks(node).toImmutableList() }
      .stateIn(viewModelScope, SharingStarted.Eagerly, persistentListOf())

  val subtitleTracks: StateFlow<List<TrackNode>> =
    combine(allTracks, nativeSubtitleTracks, nativeExternalSubtitleTracks, activePlaybackEngine) { tracks, nativeTracks, externalTracks, activeEngine ->
      PlaybackTrackSourcePolicy.forActiveEngine(
        activeEngine = activeEngine,
        mpvTracks = tracks.filter { it.isSubtitle },
        nativeTracks = nativeTracks + externalTracks,
      )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, persistentListOf())

  val audioTracks: StateFlow<List<TrackNode>> =
    combine(allTracks, nativeAudioTracks, activePlaybackEngine) { tracks, nativeTracks, activeEngine ->
      PlaybackTrackSourcePolicy.forActiveEngine(
        activeEngine = activeEngine,
        mpvTracks = tracks.filter { it.isAudio },
        nativeTracks = nativeTracks,
      )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, persistentListOf())

  val videoQualityTracks: StateFlow<List<TrackNode>> =
    combine(allTracks, PlaybackSession.state, activePlaybackEngine) { tracks, session, activeEngine ->
      val item = session.currentItem
      if (activeEngine == PlaybackEngineMode.NATIVE) {
        return@combine persistentListOf()
      }
      val isNetworkStream =
        sequenceOf(item?.originalUri, item?.playableUri)
          .filterNotNull()
          .any { uri -> uri.startsWith("http://", true) || uri.startsWith("https://", true) }
      if (!isNetworkStream) {
        return@combine persistentListOf()
      }

      tracks
        .asSequence()
        .filter { track -> track.isVideo && !track.isAlbumArtwork }
        .sortedByDescending(TrackNode::isSelected)
        .distinctBy { track ->
          listOf(
            track.programId,
            track.programIds,
            track.demuxW,
            track.demuxH,
            track.demuxFps,
            track.effectiveBitrate,
            track.codec,
            track.effectiveTitle,
          )
        }.sortedWith(
          compareByDescending<TrackNode>(::videoQualityDimension)
            .thenByDescending(::videoPixelCount)
            .thenByDescending { track -> track.demuxFps ?: 0.0 }
            .thenByDescending { track -> track.effectiveBitrate ?: 0L },
        ).toList()
        .toImmutableList()
    }.stateIn(viewModelScope, SharingStarted.Eagerly, persistentListOf())

  val showVideoQualitySelector: StateFlow<Boolean> =
    videoQualityTracks
      .map { qualityTracks -> qualityTracks.isNotEmpty() }
      .stateIn(viewModelScope, SharingStarted.Eagerly, false)

  fun selectVideoQuality(track: TrackNode) {
    if (activePlaybackEngine.value == PlaybackEngineMode.NATIVE) return
    if (currentItemRequiresYtdlp() && !MpvConfigOverridePolicy.isOwnedByMpvConf("ytdl-format")) {
      val selectedAudio = pairedYtdlTrack(track, TrackNode::isAudio)
        ?: allTracks.value.firstOrNull { candidate -> candidate.isAudio && candidate.isSelected }
      val selector = buildYtdlFormatSelector(videoTrack = track, audioTrack = selectedAudio)
      if (selector != null && hostOrNull?.reloadCurrentYtdlFormat(selector) == true) return
    }

    val selectedProgramIds = track.effectiveProgramIds.toSet()
    if (selectedProgramIds.isNotEmpty()) {
      allTracks.value
        .asSequence()
        .filter(TrackNode::isAudio)
        .filter { audioTrack -> audioTrack.effectiveProgramIds.any(selectedProgramIds::contains) }
        .sortedByDescending(TrackNode::isSelected)
        .firstOrNull()
        ?.let { audioTrack -> PlaybackSession.setPropertyInt("aid", audioTrack.id) }
    }
    PlaybackSession.setPropertyInt("vid", track.id)
  }

  fun selectAudioTrack(track: TrackNode) {
    if (activePlaybackEngine.value == PlaybackEngineMode.NATIVE) {
      nativeAudioToggleListener?.invoke(track.id)
      return
    }
    if (track.id <= 0) return
    if (getTrackSelectionId("aid") == track.id) {
      setTrackSelectionId("aid", null)
      return
    }

    if (currentItemRequiresYtdlp() &&
      !MpvConfigOverridePolicy.isOwnedByMpvConf("ytdl-format") &&
      ytdlFormatId(track) != null
    ) {
      val selectedVideo = pairedYtdlTrack(track, TrackNode::isVideo)
        ?: allTracks.value.firstOrNull { candidate -> candidate.isVideo && candidate.isSelected }
      val selector = buildYtdlFormatSelector(videoTrack = selectedVideo, audioTrack = track)
      if (selector != null && hostOrNull?.reloadCurrentYtdlFormat(selector) == true) return
    }

    setTrackSelectionId("aid", track.id)
  }

  private fun currentItemRequiresYtdlp(): Boolean {
    val item = PlaybackSession.state.value.currentItem
    return sequenceOf(item?.originalUri, item?.playableUri)
      .filterNotNull()
      .any(YtdlpManager::requiresYtdlp)
  }

  private fun pairedYtdlTrack(
    track: TrackNode,
    matchesType: (TrackNode) -> Boolean,
  ): TrackNode? {
    val programIds = track.effectiveProgramIds.toSet()
    val formatId = track.ytdlFormatId ?: return null
    if (programIds.isEmpty()) return null
    return allTracks.value.firstOrNull { candidate ->
      matchesType(candidate) &&
        candidate.ytdlFormatId == formatId &&
        candidate.effectiveProgramIds.any(programIds::contains)
    }
  }

  private fun buildYtdlFormatSelector(
    videoTrack: TrackNode?,
    audioTrack: TrackNode?,
  ): String? {
    val videoFormatId = videoTrack?.let(::ytdlFormatId)
    val audioFormatId = audioTrack?.let(::ytdlFormatId)
    val videoSelector =
      when {
        videoFormatId != null -> videoFormatId
        videoTrack != null && videoQualityDimension(videoTrack) > 0L ->
          "bestvideo[height<=?${videoQualityDimension(videoTrack)}]"
        videoTrack != null -> "bestvideo"
        else -> null
      }

    return when {
      videoSelector != null && videoFormatId != null && videoFormatId == audioFormatId -> "$videoSelector/best"
      videoSelector != null -> "$videoSelector+${audioFormatId ?: "bestaudio"}/best"
      audioFormatId != null -> "$audioFormatId/best"
      else -> null
    }
  }

  private fun ytdlFormatId(track: TrackNode): String? = track.ytdlFormatId

  private fun videoQualityDimension(track: TrackNode): Long {
    val width = track.demuxW?.takeIf { it > 0L }
    val height = track.demuxH?.takeIf { it > 0L }
    return when {
      width != null && height != null -> minOf(width, height)
      height != null -> height
      width != null -> width
      else -> QUALITY_HEIGHT_REGEX.find(track.effectiveTitle.orEmpty())?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
    }
  }

  private fun videoPixelCount(track: TrackNode): Long =
    (track.demuxW ?: 0L).coerceAtLeast(0L) * (track.demuxH ?: 0L).coerceAtLeast(0L)

  val isAudioOnly: StateFlow<Boolean> =
    combine(
      allTracks,
      PlaybackSession.propString["path"],
      PlaybackSession.propString["stream-open-filename"],
      PlaybackSession.state,
    ) { tracks, path, streamPath, session ->
      val currentPath = path?.takeIf { it.isNotBlank() } ?: streamPath
      val queuedItem = session.currentItem
      val itemDeclaresAudio =
        queuedItem?.mimeType?.startsWith("audio/", ignoreCase = true) == true ||
          (queuedItem != null && (
            queuedItem.originalUri.contains("/Audio/", ignoreCase = true) ||
            queuedItem.originalUri.contains("includeItemTypes=Audio", ignoreCase = true) ||
            queuedItem.playableUri.contains("/Audio/", ignoreCase = true)
          )) ||
          sequenceOf(queuedItem?.originalUri, queuedItem?.playableUri, queuedItem?.title)
            .filterNotNull()
            .any { candidate -> candidate.fileExtension() in FileTypeUtils.AUDIO_EXTENSIONS }
      val isFileAudioExt =
        currentPath?.let { p ->
          val ext = p.fileExtension()
          ext in FileTypeUtils.AUDIO_EXTENSIONS
        } ?: false
      val isFileVideoExt =
        (currentPath?.let { it.fileExtension() in FileTypeUtils.VIDEO_EXTENSIONS } ?: false) ||
          sequenceOf(queuedItem?.originalUri, queuedItem?.playableUri, queuedItem?.title)
            .filterNotNull()
            .any { candidate -> candidate.fileExtension() in FileTypeUtils.VIDEO_EXTENSIONS }

      val hasRealVideo = tracks.any { it.isVideo && !it.isAlbumArtwork }
      val detectedAudio =
        when {
          // A real video track or a known video container always wins. During demux startup mpv
          // can briefly expose only the audio track; treating that transient state as final made
          // MP4/MKV files permanently switch to the audio-player UI.
          hasRealVideo || isFileVideoExt -> false
          itemDeclaresAudio || isFileAudioExt -> true
          tracks.isNotEmpty() -> tracks.any { it.isAudio }
          else -> false
        }
      detectedAudio
    }.distinctUntilChanged()
      .stateIn(viewModelScope, SharingStarted.Eagerly, false)

  val hasAlbumArt: StateFlow<Boolean> =
    allTracks
      .map { tracks -> tracks.any { it.isAlbumArtwork } }
      .stateIn(viewModelScope, SharingStarted.Eagerly, false)

  private val mpvChapters: StateFlow<List<dev.vivvvek.seeker.Segment>> =
    PlaybackSession.propNode["chapter-list"]
      .map { node ->
        runCatching { node?.toObject<List<ChapterNode>>(json) }.getOrNull()?.map { it.toSegment() }?.toImmutableList()
          ?: persistentListOf()
      }.stateIn(viewModelScope, SharingStarted.Eagerly, persistentListOf())

  val chapters: StateFlow<List<dev.vivvvek.seeker.Segment>> =
    combine(mpvChapters, nativeChapters, jellyfinChapters, activePlaybackEngine, AudiobookPlayback.chapters) { mpv, native, jellyfin, activeEngine, audiobookChapters ->
      when {
        PlaybackSession.state.value.currentItem?.audiobook != null && audiobookChapters.isNotEmpty() ->
          audiobookChapters.map { chapter ->
            Segment(chapter.title, chapter.bookStartMs / 1000f)
          }
        activeEngine == PlaybackEngineMode.NATIVE -> native.ifEmpty { jellyfin }
        else -> mpv.ifEmpty { jellyfin }
      }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, persistentListOf())

  val playbackChapters: StateFlow<List<dev.vivvvek.seeker.Segment>> = chapters

  // Audio player UI state
  val albumArtBounds = MutableStateFlow<android.graphics.Rect?>(null)
  // The style and artwork/visualizer display choice are persisted via audioPreferences.
  val showVisualizerInAudioPlayer = MutableStateFlow(audioPreferences.showAudioVisualizer.get())
  val equalizerState = MutableStateFlow(restoreEqualizerState())
  private val audioEqualizerManager = AudioEqualizerManager()
  private var equalizerMpvDebounceJob: Job? = null
  private var lastAppliedAppAfFilters: List<String> = emptyList()

  private fun restoreEqualizerState(): EqualizerState =
    EqualizerState(
      isEnabled = audioPreferences.equalizerEnabled.get(),
      mode = audioPreferences.equalizerMode.get(),
      currentPreset = audioPreferences.equalizerPreset.get(),
      bandGains = audioPreferences.equalizerBandGains.get(),
      volumeBoostDb = audioPreferences.equalizerVolumeBoostDb.get(),
      toneX = audioPreferences.equalizerToneX.get(),
      toneY = audioPreferences.equalizerToneY.get(),
      toneFocused = audioPreferences.equalizerToneFocused.get(),
    )

  private fun persistEqualizerState(state: EqualizerState) {
    audioPreferences.equalizerEnabled.set(state.isEnabled)
    audioPreferences.equalizerMode.set(state.mode)
    audioPreferences.equalizerPreset.set(state.currentPreset)
    audioPreferences.equalizerBandGains.set(state.bandGains)
    audioPreferences.equalizerVolumeBoostDb.set(state.volumeBoostDb)
    audioPreferences.equalizerToneX.set(state.toneX)
    audioPreferences.equalizerToneY.set(state.toneY)
    audioPreferences.equalizerToneFocused.set(state.toneFocused)
  }

  data class LyricsUiState(
    val isLoading: Boolean = false,
    val isTranslating: Boolean = false,
    val isTranslationActive: Boolean = false,
    val targetLanguage: String = "en",
    val lyrics: app.infinity.mpvz.domain.lyrics.Lyrics? = null,
    val originalLyrics: app.infinity.mpvz.domain.lyrics.Lyrics? = null,
    val embeddedLyrics: app.infinity.mpvz.domain.lyrics.Lyrics? = null,
    val onlineLyrics: app.infinity.mpvz.domain.lyrics.Lyrics? = null,
    val activeLineIndex: Int = -1,
    val selectedSource: app.infinity.mpvz.domain.lyrics.LyricsSourceType = app.infinity.mpvz.domain.lyrics.LyricsSourceType.EMBEDDED,
    val availableSources: List<app.infinity.mpvz.domain.lyrics.LyricsSourceType> = emptyList(),
    val syncOffsetMs: Int = 0,
    val errorMessage: String? = null,
    val preferredProvider: app.infinity.mpvz.domain.lyrics.LyricsProvider? = null,
    val onlineProvider: app.infinity.mpvz.domain.lyrics.LyricsProvider? = null,
  )

  val lyricsUiState = MutableStateFlow(LyricsUiState())

  private data class LyricsLoadRequest(
    val generation: Long,
    val rawPath: String,
    val path: String,
    val title: String,
    val artist: String,
    val durationSeconds: Int,
  )

  private data class PendingOnlineLyricsRequest(
    val operationId: Long,
    val generation: Long,
    val rawPath: String,
  )

  private data class PendingLyricsTranslation(
    val displayedEpoch: Long,
    val translateOpId: Long,
    val expectedGeneration: Long,
    val path: String,
    val targetLang: String,
    val baseLyrics: app.infinity.mpvz.domain.lyrics.Lyrics,
  )

  private val lyricsOperationLock = Any()
  private var lyricsOperationId: Long = 0L
  private var displayedLyricsEpoch: Long = 0L
  private var lyricsTranslateOperationId: Long = 0L
  private var lyricsLoadJob: Job? = null
  private var lyricsTranslateJob: Job? = null
  private var lastLyricsLoadRequest: LyricsLoadRequest? = null
  private var pendingOnlineLyricsRequest: PendingOnlineLyricsRequest? = null
  private var activeLyricsCacheKey: Pair<String, String>? = null
  private var displayedLyricsTrack: Pair<Long, String>? = null

  fun setEqualizerEnabled(enabled: Boolean) {
    equalizerState.value = equalizerState.value.copy(isEnabled = enabled)
    applyEqualizerMpvFilters(immediate = true)
  }

  fun applyEqualizerPreset(preset: EqualizerPreset) {
    if (preset == EqualizerPreset.CUSTOM) return
    equalizerState.value =
      equalizerState.value.copy(
        currentPreset = preset,
        bandGains = preset.gains.map { it.toFloat() },
      )
    applyEqualizerMpvFilters(immediate = true)
  }

  fun setEqualizerMode(mode: EqualizerMode) {
    if (equalizerState.value.mode != mode) {
      equalizerState.value = equalizerState.value.copy(mode = mode)
      applyEqualizerMpvFilters(immediate = true)
    }
  }

  fun setEqualizerTone(
    x: Int,
    y: Int,
  ) {
    val current = equalizerState.value
    if (current.toneX != x || current.toneY != y) {
      equalizerState.value = current.copy(toneX = x, toneY = y)
      applyEqualizerMpvFilters(immediate = false)
    }
  }

  fun setEqualizerToneFocus(focused: Boolean) {
    if (equalizerState.value.toneFocused != focused) {
      equalizerState.value = equalizerState.value.copy(toneFocused = focused)
      applyEqualizerMpvFilters(immediate = true)
    }
  }

  fun setEqualizerBandGain(
    index: Int,
    gainDb: Float,
  ) {
    val currentGains = equalizerState.value.bandGains.toMutableList()
    if (index in currentGains.indices && currentGains[index] != gainDb) {
      currentGains[index] = gainDb.coerceIn(EQ_MIN_DB.toFloat(), EQ_MAX_DB.toFloat())
      equalizerState.value =
        equalizerState.value.copy(
          currentPreset = EqualizerPreset.CUSTOM,
          bandGains = currentGains,
        )
      applyEqualizerMpvFilters(immediate = false)
    }
  }

  private fun matchingLoadedLyricsItem(rawPath: String): PlaybackItem? {
    val target = PlaybackSession.state.value.loadedPlaybackTarget
    val candidateItem = target?.item ?: PlaybackSession.queue.value.currentItem ?: return null
    return candidateItem.takeIf { item ->
      app.infinity.mpvz.utils.media.isLoadedMediaPathMatchingPlaybackItem(
        rawPath = rawPath,
        loadedPlayableUri = target?.playableUri,
        itemPlayableUri = item.playableUri,
        itemOriginalUri = item.originalUri,
        itemFavoritePath = item.favoritePath,
      )
    }
  }

  private fun resolveDurableLyricsMediaPath(rawPath: String): String {
    val target = PlaybackSession.state.value.loadedPlaybackTarget
    val candidateItem = target?.item ?: PlaybackSession.queue.value.currentItem
    return app.infinity.mpvz.utils.media.selectDurableLyricsMediaPathForLoadedTrack(
      rawPath = rawPath,
      loadedPlayableUri = target?.playableUri,
      itemPlayableUri = candidateItem?.playableUri,
      itemOriginalUri = candidateItem?.originalUri,
      itemFavoritePath = candidateItem?.favoritePath,
    )
  }

  private fun registerAndStartLyricsLoad(
    opId: Long,
    block: suspend CoroutineScope.() -> Unit,
  ) {
    val job =
      viewModelScope.launch(
        context = Dispatchers.IO,
        start = CoroutineStart.LAZY,
        block = block,
      )
    val registered =
      synchronized(lyricsOperationLock) {
        if (lyricsOperationId == opId) {
          lyricsLoadJob = job
          true
        } else {
          false
        }
      }
    if (registered) {
      job.start()
    } else {
      job.cancel()
    }
  }

  private fun isLyricsTrackRequestCurrent(
    expectedRawPath: String,
    expectedGeneration: Long,
    expectedOpId: Long,
  ): Boolean {
    if (PlaybackSession.state.value.generation != expectedGeneration) return false
    val currentPath =
      PlaybackSession.getPropertyString("path")
        ?: PlaybackSession.getPropertyString("stream-open-filename")
    if (currentPath != expectedRawPath) return false
    return synchronized(lyricsOperationLock) { lyricsOperationId == expectedOpId }
  }

  private fun abortLyricsLoadIfStillOwnerLocked(
    opId: Long,
    rawPath: String,
    request: LyricsLoadRequest? = null,
  ) {
    if (lyricsOperationId != opId) return
    if (pendingOnlineLyricsRequest?.operationId == opId) {
      pendingOnlineLyricsRequest = null
    }
    if (request != null) {
      if (lastLyricsLoadRequest == request) {
        lastLyricsLoadRequest = null
      }
    } else if (lastLyricsLoadRequest?.rawPath == rawPath) {
      lastLyricsLoadRequest = null
    }
    lyricsUiState.value = lyricsUiState.value.copy(isLoading = false, isTranslating = false)
  }

  private fun clearLyricsForTrackChange() {
    synchronized(lyricsOperationLock) {
      lyricsOperationId++
      displayedLyricsEpoch++
      lyricsTranslateOperationId++
      lyricsLoadJob?.cancel()
      lyricsLoadJob = null
      lyricsTranslateJob?.cancel()
      lyricsTranslateJob = null
      lastLyricsLoadRequest = null
      pendingOnlineLyricsRequest = null
      activeLyricsCacheKey = null
      displayedLyricsTrack = null
      val current = lyricsUiState.value
      lyricsUiState.value =
        LyricsUiState(
          targetLanguage = current.targetLanguage,
          preferredProvider = current.preferredProvider,
        )
    }
  }

  fun loadLyricsForCurrentTrack(forceRefresh: Boolean = false) {
    val expectedGeneration = PlaybackSession.state.value.generation
    val rawPath = PlaybackSession.getPropertyString("path") ?: PlaybackSession.getPropertyString("stream-open-filename") ?: return
    if (rawPath.isBlank()) return

    val matchingQueueItem = matchingLoadedLyricsItem(rawPath)
    val isAudioTrack = isAudioOnly.value || matchingQueueItem?.isDefinitelyAudioOnly() == true
    if (!forceRefresh && !isAudioTrack) {
      synchronized(lyricsOperationLock) {
        // A manual ONLINE lookup for this track has no track-load request and clears the
        // displayed owner, so keep it owned while it is still pending instead of cancelling it.
        val pendingOnlineForCurrentTrack =
          pendingOnlineLyricsRequest?.let {
            it.operationId == lyricsOperationId &&
              it.generation == expectedGeneration &&
              it.rawPath == rawPath
          } == true
        val belongsToCurrentTrack =
          pendingOnlineForCurrentTrack ||
            (lastLyricsLoadRequest?.rawPath == rawPath && lastLyricsLoadRequest?.generation == expectedGeneration) ||
            displayedLyricsTrack == (expectedGeneration to rawPath)
        if (!belongsToCurrentTrack) {
          clearLyricsForTrackChange()
        }
      }
      return
    }

    val durablePath = resolveDurableLyricsMediaPath(rawPath)

    val title = currentMediaTitle.takeIf { it.isNotBlank() }
      ?: PlaybackSession.getPropertyString("metadata/by-key/Title")
      ?: PlaybackSession.getPropertyString("media-title")
      ?: ""

    val artist = PlaybackSession.getPropertyString("metadata/by-key/Artist")
      ?: PlaybackSession.getPropertyString("metadata/by-key/ARTIST")
      ?: PlaybackSession.getPropertyString("metadata/by-key/album_artist")
      ?: ""

    val duration = PlaybackSession.getPropertyInt("duration") ?: 0
    if (PlaybackSession.state.value.generation != expectedGeneration) return
    val request = LyricsLoadRequest(expectedGeneration, rawPath, durablePath, title, artist, duration)
    val opId =
      synchronized(lyricsOperationLock) {
        if (PlaybackSession.state.value.generation != expectedGeneration) return
        if (!forceRefresh && request == lastLyricsLoadRequest) return
        val nextOpId = ++lyricsOperationId
        pendingOnlineLyricsRequest = null
        lyricsTranslateOperationId++
        lastLyricsLoadRequest = request
        val current = lyricsUiState.value
        val isNewTrack = displayedLyricsTrack != (expectedGeneration to rawPath)
        if (isNewTrack) {
          displayedLyricsEpoch++
          displayedLyricsTrack = null
          activeLyricsCacheKey = null
          lyricsUiState.value =
            LyricsUiState(
              isLoading = true,
              targetLanguage = current.targetLanguage,
              preferredProvider = current.preferredProvider,
            )
        } else {
          lyricsUiState.value =
            current.copy(
              isLoading = true,
              isTranslating = false,
              isTranslationActive = false,
              errorMessage = null,
              syncOffsetMs = 0,
            )
        }
        // Cancel any in-flight lyrics load/translate for the previous track, otherwise a slow
        // fetch for the old song can resolve after the new song's fetch and overwrite it with
        // stale (previous track's) lyrics.
        lyricsLoadJob?.cancel()
        lyricsLoadJob = null
        lyricsTranslateJob?.cancel()
        lyricsTranslateJob = null
        nextOpId
      }

    registerAndStartLyricsLoad(opId) {
      val result = lyricsRepository.loadLyricsForTrack(
        mediaPath = durablePath,
        title = title,
        artist = artist,
        durationSeconds = duration,
        forceRefresh = forceRefresh,
        isRequestCurrent = {
          isLyricsTrackRequestCurrent(
            expectedRawPath = rawPath,
            expectedGeneration = expectedGeneration,
            expectedOpId = opId,
          )
        },
      )

      // The track may have changed again while this fetch was in-flight; only apply the
      // result if this operation still owns the active lyrics load and the track matches.
      val stillCurrentPath = PlaybackSession.getPropertyString("path")
        ?: PlaybackSession.getPropertyString("stream-open-filename")
      if (stillCurrentPath != rawPath || PlaybackSession.state.value.generation != expectedGeneration) {
        synchronized(lyricsOperationLock) {
          abortLyricsLoadIfStillOwnerLocked(opId = opId, rawPath = rawPath, request = request)
        }
        return@registerAndStartLyricsLoad
      }

      val autoTranslate = audioPreferences.lyricsAutoTranslate.get()
      val defaultTargetLang = audioPreferences.lyricsTargetLanguage.get().ifBlank { "en" }

      val pendingTranslation =
        synchronized(lyricsOperationLock) {
          if (lyricsOperationId != opId) return@registerAndStartLyricsLoad
          if (PlaybackSession.state.value.generation != expectedGeneration) {
            abortLyricsLoadIfStillOwnerLocked(opId = opId, rawPath = rawPath, request = request)
            return@registerAndStartLyricsLoad
          }
          val posMs = (precisePosition.value * 1000).toLong()
          val activeLyrics = result.activeLyrics
          val activeIndex = app.infinity.mpvz.utils.media.LyricsUtils.getActiveLineIndex(
            syncedLines = activeLyrics?.synced,
            positionMs = posMs,
            offsetMs = 0,
          )
          val nextDisplayedEpoch = ++displayedLyricsEpoch
          val nextTranslateOpId = ++lyricsTranslateOperationId
          lyricsTranslateJob?.cancel()
          lyricsTranslateJob = null
          val willAutoTranslate = autoTranslate && activeLyrics?.synced?.isNotEmpty() == true
          activeLyricsCacheKey = rawPath to durablePath
          displayedLyricsTrack = expectedGeneration to rawPath
          lyricsUiState.value = lyricsUiState.value.copy(
            isLoading = false,
            isTranslating = willAutoTranslate,
            isTranslationActive = false,
            targetLanguage = defaultTargetLang,
            lyrics = activeLyrics,
            originalLyrics = activeLyrics,
            embeddedLyrics = result.embeddedLyrics,
            onlineLyrics = result.onlineLyrics,
            activeLineIndex = activeIndex,
            selectedSource = result.selectedSource,
            availableSources = result.availableSources,
            syncOffsetMs = 0,
            errorMessage = null,
          )
          if (willAutoTranslate && activeLyrics != null) {
            PendingLyricsTranslation(
              displayedEpoch = nextDisplayedEpoch,
              translateOpId = nextTranslateOpId,
              expectedGeneration = expectedGeneration,
              path = rawPath,
              targetLang = defaultTargetLang,
              baseLyrics = activeLyrics,
            )
          } else {
            null
          }
        }

      if (pendingTranslation != null) {
        launchLyricsTranslation(pendingTranslation)
      }
    }
  }

  fun switchLyricsSource(sourceType: app.infinity.mpvz.domain.lyrics.LyricsSourceType) {
    val expectedGeneration = PlaybackSession.state.value.generation
    val rawPath = PlaybackSession.getPropertyString("path") ?: PlaybackSession.getPropertyString("stream-open-filename") ?: return
    if (rawPath.isBlank()) return
    val durablePath = resolveDurableLyricsMediaPath(rawPath)
    val fallbackCacheKey = durablePath
    val autoTranslate = audioPreferences.lyricsAutoTranslate.get()
    val defaultTargetLang = audioPreferences.lyricsTargetLanguage.get().ifBlank { "en" }

    val onlineSnapshot =
      synchronized(lyricsOperationLock) {
        if (PlaybackSession.state.value.generation != expectedGeneration) return
        if (
          sourceType == app.infinity.mpvz.domain.lyrics.LyricsSourceType.ONLINE &&
            pendingOnlineLyricsRequest?.let {
              it.operationId == lyricsOperationId &&
                it.generation == expectedGeneration &&
                it.rawPath == rawPath
            } == true
        ) {
          // The same track's ONLINE lookup is still running; keep its embedded fallback instead
          // of replacing it with an empty state and cancelling the first request.
          return
        }
        val current = lyricsUiState.value
        val fallbackOwnedByCurrentTrack =
          displayedLyricsTrack == (expectedGeneration to rawPath)
        val fallbackState =
          if (fallbackOwnedByCurrentTrack) {
            current
          } else {
            LyricsUiState(
              targetLanguage = current.targetLanguage,
              preferredProvider = current.preferredProvider,
            )
          }
        val cacheKey =
          activeLyricsCacheKey?.takeIf { it.first == rawPath }?.second
            ?: fallbackCacheKey
        if (
          sourceType == app.infinity.mpvz.domain.lyrics.LyricsSourceType.ONLINE &&
            fallbackState.onlineLyrics == null
        ) {
          val nextOpId = ++lyricsOperationId
          pendingOnlineLyricsRequest =
            PendingOnlineLyricsRequest(
              operationId = nextOpId,
              generation = expectedGeneration,
              rawPath = rawPath,
            )
          displayedLyricsEpoch++
          displayedLyricsTrack = null
          lyricsTranslateOperationId++
          lyricsUiState.value = fallbackState.copy(
            isLoading = true,
            isTranslating = false,
            isTranslationActive = false,
            selectedSource = app.infinity.mpvz.domain.lyrics.LyricsSourceType.ONLINE,
            lyrics = null,
            originalLyrics = null,
            errorMessage = null,
          )
          lyricsLoadJob?.cancel()
          lyricsLoadJob = null
          lyricsTranslateJob?.cancel()
          lyricsTranslateJob = null
          Triple(nextOpId, cacheKey, fallbackState)
        } else {
          null
        }
      }

    if (onlineSnapshot != null) {
      val (opId, cacheKey, previousState) = onlineSnapshot
      registerAndStartLyricsLoad(opId) {
        if (!isLyricsTrackRequestCurrent(rawPath, expectedGeneration, opId)) {
          synchronized(lyricsOperationLock) {
            abortLyricsLoadIfStillOwnerLocked(opId = opId, rawPath = rawPath)
          }
          return@registerAndStartLyricsLoad
        }
        val title = currentMediaTitle.takeIf { it.isNotBlank() }
          ?: PlaybackSession.getPropertyString("metadata/by-key/Title")
          ?: PlaybackSession.getPropertyString("media-title")
          ?: ""
        val artist = PlaybackSession.getPropertyString("metadata/by-key/Artist")
          ?: PlaybackSession.getPropertyString("metadata/by-key/ARTIST")
          ?: PlaybackSession.getPropertyString("metadata/by-key/album_artist")
          ?: ""
        val duration = PlaybackSession.getPropertyInt("duration") ?: 0

        val online = lyricsRepository.fetchOnlineLyrics(title, artist, duration, mediaPath = durablePath)

        val stillCurrentPath = PlaybackSession.getPropertyString("path")
          ?: PlaybackSession.getPropertyString("stream-open-filename")
        if (stillCurrentPath != rawPath || PlaybackSession.state.value.generation != expectedGeneration) {
          synchronized(lyricsOperationLock) {
            abortLyricsLoadIfStillOwnerLocked(opId = opId, rawPath = rawPath)
          }
          return@registerAndStartLyricsLoad
        }

        val updatedSources = (previousState.availableSources + app.infinity.mpvz.domain.lyrics.LyricsSourceType.ONLINE).distinct()
        val activeLyrics = online ?: previousState.embeddedLyrics

        val pendingTranslation =
          synchronized(lyricsOperationLock) {
            if (lyricsOperationId != opId) return@registerAndStartLyricsLoad
            if (pendingOnlineLyricsRequest?.operationId == opId) {
              pendingOnlineLyricsRequest = null
            }
            if (PlaybackSession.state.value.generation != expectedGeneration) {
              abortLyricsLoadIfStillOwnerLocked(opId = opId, rawPath = rawPath)
              return@registerAndStartLyricsLoad
            }
            val latest = lyricsUiState.value
            val posMs = (precisePosition.value * 1000).toLong()
            val activeIndex = app.infinity.mpvz.utils.media.LyricsUtils.getActiveLineIndex(
              syncedLines = activeLyrics?.synced,
              positionMs = posMs,
              offsetMs = latest.syncOffsetMs,
            )
            val nextDisplayedEpoch = ++displayedLyricsEpoch
            val nextTranslateOpId = ++lyricsTranslateOperationId
            lyricsTranslateJob?.cancel()
            lyricsTranslateJob = null
            val willAutoTranslate = autoTranslate && activeLyrics?.synced?.isNotEmpty() == true
            activeLyricsCacheKey = rawPath to cacheKey
            displayedLyricsTrack = expectedGeneration to rawPath
            lyricsUiState.value = previousState.copy(
              isLoading = false,
              isTranslating = willAutoTranslate,
              isTranslationActive = false,
              targetLanguage = if (willAutoTranslate) defaultTargetLang else previousState.targetLanguage,
              syncOffsetMs = latest.syncOffsetMs,
              onlineLyrics = online,
              lyrics = activeLyrics,
              originalLyrics = activeLyrics,
              selectedSource = if (online != null) app.infinity.mpvz.domain.lyrics.LyricsSourceType.ONLINE else previousState.selectedSource,
              availableSources = updatedSources,
              activeLineIndex = activeIndex,
              errorMessage = null,
            )
            if (willAutoTranslate && activeLyrics != null) {
              PendingLyricsTranslation(
                displayedEpoch = nextDisplayedEpoch,
                translateOpId = nextTranslateOpId,
                expectedGeneration = expectedGeneration,
                path = rawPath,
                targetLang = defaultTargetLang,
                baseLyrics = activeLyrics,
              )
            } else {
              null
            }
          }

        if (pendingTranslation != null) {
          launchLyricsTranslation(pendingTranslation)
        }
      }
      return
    }

    val cacheKey =
      synchronized(lyricsOperationLock) {
        activeLyricsCacheKey?.takeIf { it.first == rawPath }?.second
      } ?: fallbackCacheKey

    val updatedResult = lyricsRepository.switchSource(cacheKey, sourceType)
    if (updatedResult != null) {
      val activeLyrics = updatedResult.activeLyrics
      val pendingTranslation =
        synchronized(lyricsOperationLock) {
          if (PlaybackSession.state.value.generation != expectedGeneration) return
          lyricsOperationId++
          pendingOnlineLyricsRequest = null
          val nextDisplayedEpoch = ++displayedLyricsEpoch
          val nextTranslateOpId = ++lyricsTranslateOperationId
          lyricsLoadJob?.cancel()
          lyricsLoadJob = null
          lyricsTranslateJob?.cancel()
          lyricsTranslateJob = null
          val current = lyricsUiState.value
          val posMs = (precisePosition.value * 1000).toLong()
          val activeIndex = app.infinity.mpvz.utils.media.LyricsUtils.getActiveLineIndex(
            syncedLines = activeLyrics?.synced,
            positionMs = posMs,
            offsetMs = current.syncOffsetMs,
          )
          val willAutoTranslate = autoTranslate && activeLyrics?.synced?.isNotEmpty() == true
          activeLyricsCacheKey = rawPath to cacheKey
          displayedLyricsTrack = expectedGeneration to rawPath
          lyricsUiState.value = current.copy(
            isLoading = false,
            isTranslating = willAutoTranslate,
            targetLanguage = if (willAutoTranslate) defaultTargetLang else current.targetLanguage,
            lyrics = activeLyrics,
            originalLyrics = activeLyrics,
            isTranslationActive = false,
            selectedSource = updatedResult.selectedSource,
            activeLineIndex = activeIndex,
            errorMessage = null,
          )
          if (willAutoTranslate && activeLyrics != null) {
            PendingLyricsTranslation(
              displayedEpoch = nextDisplayedEpoch,
              translateOpId = nextTranslateOpId,
              expectedGeneration = expectedGeneration,
              path = rawPath,
              targetLang = defaultTargetLang,
              baseLyrics = activeLyrics,
            )
          } else {
            null
          }
        }

      if (pendingTranslation != null) {
        launchLyricsTranslation(pendingTranslation)
      }
    }
  }

  fun adjustLyricsSyncOffset(deltaMs: Int) {
    synchronized(lyricsOperationLock) {
      val posMs = (precisePosition.value * 1000).toLong()
      val current = lyricsUiState.value
      val newOffset = current.syncOffsetMs + deltaMs
      val synced = current.lyrics?.synced
      val activeIndex =
        if (synced != null) {
          app.infinity.mpvz.utils.media.LyricsUtils.getActiveLineIndex(synced, posMs, newOffset)
        } else {
          current.activeLineIndex
        }
      lyricsUiState.value = current.copy(syncOffsetMs = newOffset, activeLineIndex = activeIndex)
    }
  }

  fun resetLyricsSyncOffset() {
    synchronized(lyricsOperationLock) {
      val posMs = (precisePosition.value * 1000).toLong()
      val current = lyricsUiState.value
      val synced = current.lyrics?.synced
      val activeIndex =
        if (synced != null) {
          app.infinity.mpvz.utils.media.LyricsUtils.getActiveLineIndex(synced, posMs, 0)
        } else {
          current.activeLineIndex
        }
      lyricsUiState.value = current.copy(syncOffsetMs = 0, activeLineIndex = activeIndex)
    }
  }

  fun updateLyricsActiveLine() {
    synchronized(lyricsOperationLock) {
      val state = lyricsUiState.value
      val synced = state.lyrics?.synced ?: return
      val posMs = (precisePosition.value * 1000).toLong()
      val index = app.infinity.mpvz.utils.media.LyricsUtils.getActiveLineIndex(synced, posMs, state.syncOffsetMs)
      if (index != state.activeLineIndex) {
        lyricsUiState.value = state.copy(activeLineIndex = index)
      }
    }
  }

  fun translateLyrics(targetLang: String? = null) {
    val lang = targetLang ?: audioPreferences.lyricsTargetLanguage.get().ifBlank { "en" }
    val expectedGeneration = PlaybackSession.state.value.generation
    val path = PlaybackSession.getPropertyString("path") ?: PlaybackSession.getPropertyString("stream-open-filename") ?: ""
    if (path.isBlank() || PlaybackSession.state.value.generation != expectedGeneration) return

    val pending =
      synchronized(lyricsOperationLock) {
        val appliedTrack = displayedLyricsTrack ?: return
        if (appliedTrack.first != expectedGeneration || appliedTrack.second != path) return
        val current = lyricsUiState.value
        val baseLyrics = current.originalLyrics ?: current.lyrics ?: return
        val expectedEpoch = displayedLyricsEpoch
        val translateOpId = ++lyricsTranslateOperationId
        lyricsTranslateJob?.cancel()
        lyricsTranslateJob = null
        lyricsUiState.value = current.copy(
          isTranslating = true,
          targetLanguage = lang,
          originalLyrics = baseLyrics,
          errorMessage = null,
        )
        PendingLyricsTranslation(
          displayedEpoch = expectedEpoch,
          translateOpId = translateOpId,
          expectedGeneration = expectedGeneration,
          path = path,
          targetLang = lang,
          baseLyrics = baseLyrics,
        )
      }

    audioPreferences.lyricsAutoTranslate.set(true)
    audioPreferences.lyricsTargetLanguage.set(lang)
    launchLyricsTranslation(pending)
  }

  private fun isPendingTranslationOwnerLocked(pending: PendingLyricsTranslation): Boolean =
    displayedLyricsEpoch == pending.displayedEpoch &&
      lyricsTranslateOperationId == pending.translateOpId

  private fun clearTranslatingIfPendingOwner(pending: PendingLyricsTranslation) {
    synchronized(lyricsOperationLock) {
      if (isPendingTranslationOwnerLocked(pending)) {
        lyricsUiState.value = lyricsUiState.value.copy(isTranslating = false)
      }
    }
  }

  private fun launchLyricsTranslation(pending: PendingLyricsTranslation) {
    val job =
      viewModelScope.launch(context = Dispatchers.IO, start = CoroutineStart.LAZY) {
        val entryPath =
          PlaybackSession.getPropertyString("path")
            ?: PlaybackSession.getPropertyString("stream-open-filename")
        val isEntryCurrent =
          entryPath == pending.path &&
            PlaybackSession.state.value.generation == pending.expectedGeneration &&
            synchronized(lyricsOperationLock) { isPendingTranslationOwnerLocked(pending) }
        if (!isEntryCurrent) {
          clearTranslatingIfPendingOwner(pending)
          return@launch
        }

        val outcome = lyricsTranslationService.translateLyrics(
          lyrics = pending.baseLyrics,
          targetLanguage = pending.targetLang,
          cacheKey = pending.path,
        )

        // Bail out if the track changed or displayed lyrics / translation ownership moved on.
        val stillCurrentPath = PlaybackSession.getPropertyString("path")
          ?: PlaybackSession.getPropertyString("stream-open-filename")
        if (stillCurrentPath != pending.path || PlaybackSession.state.value.generation != pending.expectedGeneration) {
          clearTranslatingIfPendingOwner(pending)
          return@launch
        }

        if (!outcome.isSuccessful) {
          synchronized(lyricsOperationLock) {
            if (!isPendingTranslationOwnerLocked(pending)) {
              return@launch
            }
            if (PlaybackSession.state.value.generation != pending.expectedGeneration) {
              lyricsUiState.value = lyricsUiState.value.copy(isTranslating = false)
              return@launch
            }
            lyricsUiState.value = lyricsUiState.value.copy(
              isTranslating = false,
              isTranslationActive = false,
              lyrics = pending.baseLyrics,
              errorMessage = appContext.getString(R.string.lyrics_translation_failed),
            )
          }
          return@launch
        }

        val translated = outcome.lyrics
        synchronized(lyricsOperationLock) {
          if (!isPendingTranslationOwnerLocked(pending)) {
            return@launch
          }
          if (PlaybackSession.state.value.generation != pending.expectedGeneration) {
            lyricsUiState.value = lyricsUiState.value.copy(isTranslating = false)
            return@launch
          }
          val latest = lyricsUiState.value
          val posMs = (precisePosition.value * 1000).toLong()
          val activeIndex = app.infinity.mpvz.utils.media.LyricsUtils.getActiveLineIndex(
            syncedLines = translated.synced,
            positionMs = posMs,
            offsetMs = latest.syncOffsetMs,
          )
          lyricsUiState.value = latest.copy(
            isTranslating = false,
            isTranslationActive = true,
            lyrics = translated,
            activeLineIndex = activeIndex,
            errorMessage =
              if (outcome.isComplete) null else appContext.getString(R.string.lyrics_translation_partial),
          )
        }
      }
    val registered =
      synchronized(lyricsOperationLock) {
        if (
          isPendingTranslationOwnerLocked(pending) &&
          PlaybackSession.state.value.generation == pending.expectedGeneration
        ) {
          lyricsTranslateJob = job
          true
        } else {
          if (isPendingTranslationOwnerLocked(pending)) {
            lyricsUiState.value = lyricsUiState.value.copy(isTranslating = false)
          }
          false
        }
      }
    if (registered) {
      job.start()
    } else {
      job.cancel()
    }
  }

  fun toggleLyricsTranslation() {
    val current = lyricsUiState.value
    if (current.isTranslationActive || current.isTranslating) {
      showOriginalLyrics()
    } else {
      translateLyrics()
    }
  }

  fun showOriginalLyrics() {
    audioPreferences.lyricsAutoTranslate.set(false)
    synchronized(lyricsOperationLock) {
      lyricsTranslateOperationId++
      lyricsTranslateJob?.cancel()
      lyricsTranslateJob = null
      val current = lyricsUiState.value
      val original = current.originalLyrics ?: current.lyrics
      if (original == null) {
        if (current.isTranslating || current.isTranslationActive) {
          lyricsUiState.value = current.copy(
            isTranslating = false,
            isTranslationActive = false,
            errorMessage = null,
          )
        }
        return
      }
      val posMs = (precisePosition.value * 1000).toLong()
      val activeIndex = app.infinity.mpvz.utils.media.LyricsUtils.getActiveLineIndex(
        syncedLines = original.synced,
        positionMs = posMs,
        offsetMs = current.syncOffsetMs,
      )
      lyricsUiState.value = current.copy(
        isTranslating = false,
        isTranslationActive = false,
        lyrics = original,
        activeLineIndex = activeIndex,
        errorMessage = null,
      )
    }
  }

  fun setEqualizerVolumeBoost(db: Int) {
    if (equalizerState.value.volumeBoostDb != db) {
      equalizerState.value = equalizerState.value.copy(volumeBoostDb = db.coerceIn(0, 10))
      applyEqualizerMpvFilters(immediate = false)
    }
  }

  private fun syncHardwareAudioFx() {
    val apply: () -> Unit = {
      // Read the state, host and engine again on the main thread: a background caller can be
      // superseded by a newer preference change before this runs, and applying the captured value
      // would re-enable effects the user just disabled. The host may also still be unattached on
      // a cold launch when the first snapshot arrives.
      val state = equalizerState.value
      val host = hostReference.get()
      val useHardwareAudioFx =
        AudioFilterPolicy.shouldUseHardwareAudioFx(
          nativeEngineActive = host?.isNativeEngineActive() == true,
          equalizerEnabled = state.isEnabled,
        )
      audioEqualizerManager.updateState(
        enabled = useHardwareAudioFx,
        bandGains = if (useHardwareAudioFx) state.bandGains.map { it.roundToInt() } else emptyList(),
        volumeBoostDb = if (useHardwareAudioFx) state.volumeBoostDb else 0,
        sessionId = if (useHardwareAudioFx) host?.nativeAudioSessionId() ?: 0 else 0,
      )
    }
    // Media3 verifies the application thread inside getAudioSessionId(), so the session read must
    // happen on the main thread: the playback-state collector that reaches this runs on a
    // background dispatcher and used to read the session there.
    if (Looper.myLooper() == Looper.getMainLooper()) {
      apply()
    } else {
      viewModelScope.launch(Dispatchers.Main.immediate) { apply() }
    }
  }

  fun applyEqualizerMpvFilters(immediate: Boolean = false) {
    val state = equalizerState.value
    persistEqualizerState(state)

    // 1. Hardware Android AudioFx applies only when Native Media3 is active. When MPV is
    // active, its lavfi graph owns the entire EQ and boost curve so AudioFx never stacks
    // a second device-dependent EQ or loudness enhancer on top of MPV output.
    syncHardwareAudioFx()

    // 2. MPV Audio Filter Chain
    // Changing MPV "af" filter property during playback causes MPV to recreate audio filter graph.
    // Debouncing while dragging prevents audio stutter/breaking.
    equalizerMpvDebounceJob?.cancel()
    if (immediate) {
      updateMpvAfProperty(state)
    } else {
      equalizerMpvDebounceJob =
        viewModelScope.launch(Dispatchers.Default) {
          delay(150)
          updateMpvAfProperty(state)
        }
    }
  }

  private val customMpvAfCache = CustomMpvAfCache()

  private fun getCustomMpvAf(): String =
    customMpvAfCache.get(
      confFile = File(appContext.filesDir, "mpv.conf"),
      readPrefText = { advancedPreferences.mpvConf.get() },
    )

  private fun updateMpvAfProperty(state: EqualizerState) {
    val appFilters =
      AudioFilterMergePolicy.splitFilters(
        AudioFilterPolicy.buildMpvAudioFilterChain(
          customAf = getCustomMpvAf(),
          drcEnabled = audioPreferences.drcEnabled.get(),
          volumeNormalization = audioPreferences.volumeNormalization.get(),
          reverseStereo = audioPreferences.audioChannels.get() == AudioChannels.ReverseStereo,
          equalizerState = state,
        ),
      )
    val currentAf = runCatching { PlaybackSession.getPropertyString("af") }.getOrNull()
    val afString = AudioFilterMergePolicy.merge(appFilters, currentAf, lastAppliedAppAfFilters)
    lastAppliedAppAfFilters = appFilters
    PlaybackSession.setPropertyString("af", afString)
  }

  fun updateAlbumArtBounds(rect: android.graphics.Rect?) {
    albumArtBounds.value = rect
  }

  private val audioVisualizerToggleDebouncer =
    app.infinity.mpvz.ui.player
      .ToggleDebouncer()

  fun toggleAudioVisualizer(): Boolean {
    if (!audioVisualizerToggleDebouncer.tryConsume()) return false
    val newValue = !showVisualizerInAudioPlayer.value
    showVisualizerInAudioPlayer.value = newValue
    audioPreferences.showAudioVisualizer.set(newValue)
    return true
  }

  fun getAudioPropertiesData(): List<app.infinity.mpvz.ui.player.controls.components.sheets.AudioPropertyItem> {
    val title =
      currentMediaTitle.takeIf { it.isNotBlank() }
        ?: PlaybackSession.getPropertyString("metadata/by-key/Title")
        ?: PlaybackSession.getPropertyString("media-title")
        ?: "Unknown Title"

    val artist =
      PlaybackSession.getPropertyString("metadata/by-key/Artist")
        ?: PlaybackSession.getPropertyString("metadata/by-key/ARTIST")
        ?: PlaybackSession.getPropertyString("metadata/by-key/album_artist")
        ?: "Unknown Artist"

    val album =
      PlaybackSession.getPropertyString("metadata/by-key/Album")
        ?: PlaybackSession.getPropertyString("metadata/by-key/ALBUM")
        ?: "Unknown Album"

    val codec = PlaybackSession.getPropertyString("audio-codec-name")?.uppercase() ?: "Unknown"
    val samplerateInt = PlaybackSession.getPropertyInt("audio-params/samplerate") ?: 0
    val sampleRateStr =
      if (samplerateInt >
        0
      ) {
        String.format(java.util.Locale.US, "%.1f kHz", samplerateInt / 1000f)
      } else {
        "Unknown"
      }

    val channelsInt = PlaybackSession.getPropertyInt("audio-params/channel-count") ?: 0
    val channelsStr =
      when (channelsInt) {
        1 -> "Mono (1.0)"
        2 -> "Stereo (2.0)"
        6 -> "5.1 Surround"
        8 -> "7.1 Surround"
        else -> if (channelsInt > 0) "$channelsInt Channels" else "Unknown"
      }

    val bitrateInt = PlaybackSession.getPropertyInt("audio-bitrate") ?: 0
    val bitrateStr = if (bitrateInt > 0) "${bitrateInt / 1000} kbps" else "Variable / Unknown"

    val path = PlaybackSession.getPropertyString("path") ?: PlaybackSession.getPropertyString("stream-open-filename") ?: ""
    val fileSizeStr =
      if (path.isNotBlank() && !path.startsWith("content://") && !path.startsWith("http")) {
        runCatching {
          val bytes = java.io.File(path.removePrefix("file://")).length()
          if (bytes > 0) String.format(java.util.Locale.US, "%.2f MB", bytes / (1024f * 1024f)) else ""
        }.getOrDefault("")
      } else {
        ""
      }

    val formatExt =
      path
        .substringBefore('?')
        .substringBefore('#')
        .substringAfterLast('.', "")
        .uppercase()

    return buildList {
      add(
        app.infinity.mpvz.ui.player.controls.components.sheets
          .AudioPropertyItem("Title", title),
      )
      add(
        app.infinity.mpvz.ui.player.controls.components.sheets
          .AudioPropertyItem("Artist", artist),
      )
      add(
        app.infinity.mpvz.ui.player.controls.components.sheets
          .AudioPropertyItem("Album", album),
      )
      add(
        app.infinity.mpvz.ui.player.controls.components.sheets.AudioPropertyItem(
          "Format / Codec",
          if (formatExt.isNotBlank()) "$formatExt ($codec)" else codec,
        ),
      )
      add(
        app.infinity.mpvz.ui.player.controls.components.sheets
          .AudioPropertyItem("Sample Rate", sampleRateStr),
      )
      add(
        app.infinity.mpvz.ui.player.controls.components.sheets
          .AudioPropertyItem("Bitrate", bitrateStr),
      )
      add(
        app.infinity.mpvz.ui.player.controls.components.sheets
          .AudioPropertyItem("Channels", channelsStr),
      )
      if (fileSizeStr.isNotBlank()) {
        add(
          app.infinity.mpvz.ui.player.controls.components.sheets
            .AudioPropertyItem("File Size", fileSizeStr),
        )
      }
      if (path.isNotBlank()) {
        add(
          app.infinity.mpvz.ui.player.controls.components.sheets
            .AudioPropertyItem("File Location", path),
        )
      }
    }
  }

  // Audio state
  val maxVolume = (appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager).getStreamMaxVolume(AudioManager.STREAM_MUSIC)
  val currentVolume = MutableStateFlow((appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager).getStreamVolume(AudioManager.STREAM_MUSIC))
  val currentVolumePercent = MutableStateFlow(systemVolumeToPercent(currentVolume.value))

  // UI state
  private val _controlsShown = MutableStateFlow(false)
  val controlsShown: StateFlow<Boolean> = _controlsShown.asStateFlow()

  private val _seekBarShown = MutableStateFlow(false)
  val seekBarShown: StateFlow<Boolean> = _seekBarShown.asStateFlow()

  private val _areControlsLocked = MutableStateFlow(false)
  val areControlsLocked: StateFlow<Boolean> = _areControlsLocked.asStateFlow()

  val playerUpdate = MutableStateFlow<PlayerUpdates>(PlayerUpdates.None)
  val isBrightnessSliderShown = MutableStateFlow(false)
  val isVolumeSliderShown = MutableStateFlow(false)
  val volumeSliderTimestamp = MutableStateFlow(0L)
  val brightnessSliderTimestamp = MutableStateFlow(0L)
  val currentBrightness =
    MutableStateFlow(
      runCatching {
        Settings.System
          .getFloat(appContext.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
          .normalize(0f, 255f, 0f, 1f)
      }.getOrElse { 0f },
    )

  val sheetShown = MutableStateFlow(Sheets.None)
  val isPlaylistSwipeActive = MutableStateFlow(false)
  val playlistSwipeOffset = MutableStateFlow(0f)
  val panelShown = MutableStateFlow(Panels.None)
  private val _videoOpenAnimationState = MutableStateFlow(VideoOpenAnimationState())
  val videoOpenAnimationState: StateFlow<VideoOpenAnimationState> = _videoOpenAnimationState.asStateFlow()

  // Seek state — combined to allow atomic updates and reduce flow count
  data class SeekState(
    val text: String? = null,
    val amount: Int = 0,
    val isForwards: Boolean = false,
  )

  private val _seekState = MutableStateFlow(SeekState())
  val seekState: StateFlow<SeekState> = _seekState.asStateFlow()


  // Frame navigation
  private val _currentFrame = MutableStateFlow(0)
  val currentFrame: StateFlow<Int> = _currentFrame.asStateFlow()

  private val _totalFrames = MutableStateFlow(0)
  val totalFrames: StateFlow<Int> = _totalFrames.asStateFlow()

  private val _isFrameNavigationExpanded = MutableStateFlow(false)
  val isFrameNavigationExpanded: StateFlow<Boolean> = _isFrameNavigationExpanded.asStateFlow()

  private val _isSnapshotLoading = MutableStateFlow(false)
  val isSnapshotLoading: StateFlow<Boolean> = _isSnapshotLoading.asStateFlow()

  // Video zoom
  private val _videoZoom = MutableStateFlow(0f)
  val videoZoom: StateFlow<Float> = _videoZoom.asStateFlow()

  // Video aspect ratio (persisted in player preferences)
  private val _mpvDynamicCrop = MutableStateFlow(false)
  internal val mpvDynamicCrop = _mpvDynamicCrop.asStateFlow()
  internal val mpvCropScale = MutableStateFlow(1f)
  internal val activeMpvCropScale: Float? get() = mpvCropScale.value.takeIf { _mpvDynamicCrop.value }
  private val _videoAspect = MutableStateFlow(VideoAspect.Fit)
  val videoAspect: StateFlow<VideoAspect> = _videoAspect.asStateFlow()

  // Current aspect ratio value (for custom ratios and tracking)
  private val _currentAspectRatio = MutableStateFlow(-1.0)
  val currentAspectRatio: StateFlow<Double> = _currentAspectRatio.asStateFlow()

  // Timer
  private var timerJob: Job? = null
  private val _remainingTime = MutableStateFlow(0)
  val remainingTime: StateFlow<Int> = _remainingTime.asStateFlow()

  // Media title for subtitle association
  var currentMediaTitle: String = ""
  private var lastAutoSelectedMediaTitle: String? = null
  private val _videoHash = MutableStateFlow<String?>(null)
  val videoHash: StateFlow<String?> = _videoHash.asStateFlow()
  private var videoHashJob: Job? = null

  @Volatile
  private var videoHashGeneration = 0

  internal data class ExternalSubtitleStateSnapshot(
    val revision: Long,
    val uris: List<String>,
    val mpvPathToUri: Map<String, String>,
  )

  // External subtitle tracking (guarded by externalSubtitleLock because add/remove run on IO
  // while checkpoints and UI reads can run on Main).
  private val externalSubtitleLock = Any()
  private var externalSubtitleRevision: Long = 0L
  private var pendingExternalSubtitleUpdates: Int = 0
  private val _externalSubtitles = mutableListOf<String>()
  val externalSubtitles: List<String> get() = synchronized(externalSubtitleLock) { _externalSubtitles.toList() }

  // Mutex to prevent race-condition duplicates when scan adds multiple subtitle URIs concurrently
  private val subtitleAddMutex = Mutex()
  // MPV property reads/writes can block on native playback; serialize taps without blocking UI.
  private val mpvSubtitleSelectionMutex = Mutex()

  // Mapping from mpv internal path/URI to the original source URI (resolves deletion issues)
  private val mpvPathToUriMap = mutableMapOf<String, String>()

  private inline fun <T> withPendingExternalSubtitleUpdate(block: () -> T): T {
    synchronized(externalSubtitleLock) {
      pendingExternalSubtitleUpdates++
      externalSubtitleRevision++
    }
    return try {
      block()
    } finally {
      synchronized(externalSubtitleLock) {
        pendingExternalSubtitleUpdates = (pendingExternalSubtitleUpdates - 1).coerceAtLeast(0)
        externalSubtitleRevision++
      }
    }
  }

  internal fun originalSubtitleUriForMpvPath(path: String): String? =
    synchronized(externalSubtitleLock) { mpvPathToUriMap[path] }

  internal fun isExternalSubtitleStateStable(expectedRevision: Long): Boolean =
    synchronized(externalSubtitleLock) {
      pendingExternalSubtitleUpdates == 0 && externalSubtitleRevision == expectedRevision
    }

  internal fun snapshotExternalSubtitleState(): ExternalSubtitleStateSnapshot? =
    synchronized(externalSubtitleLock) {
      if (pendingExternalSubtitleUpdates > 0) {
        null
      } else {
        ExternalSubtitleStateSnapshot(
          revision = externalSubtitleRevision,
          uris = _externalSubtitles.toList(),
          mpvPathToUri = mpvPathToUriMap.toMap(),
        )
      }
    }

  fun calculateVideoHash(uri: Uri) {
    _videoHash.value = null
    val generation = ++videoHashGeneration
    videoHashJob?.cancel()
    videoHashJob =
      viewModelScope.launch(Dispatchers.IO) {
        val hash = SubtitleHashUtils.computeHash(appContext, uri)
        if (videoHashGeneration == generation) {
          _videoHash.value = hash
        }
        Log.d(TAG, "Computed video hash for $uri: ${hash ?: "unavailable"}")
      }
  }

  // Repeat and Shuffle state
  private val _repeatMode = MutableStateFlow(RepeatMode.OFF)
  val repeatMode: StateFlow<RepeatMode> = _repeatMode.asStateFlow()

  private val _shuffleEnabled = MutableStateFlow(false)
  val shuffleEnabled: StateFlow<Boolean> = _shuffleEnabled.asStateFlow()

  // A-B Loop state — combined for atomic updates
  data class ABLoopState(
    val a: Double? = null,
    val b: Double? = null,
    val isExpanded: Boolean = false,
  )

  private val _abLoopState = MutableStateFlow(ABLoopState())
  val abLoopState: StateFlow<ABLoopState> = _abLoopState.asStateFlow()

  // Transform state (mirror + flip) — combined, saves 1 StateFlow object
  data class TransformState(
    val isMirrored: Boolean = false,
    val isVerticalFlipped: Boolean = false,
  )

  private val _transformState = MutableStateFlow(TransformState())
  val transformState: StateFlow<TransformState> = _transformState.asStateFlow()

  private val hdrModeLock = Any()
  private val _hdrScreenMode = MutableStateFlow(initialHdrScreenMode())
  private var _lastAppliedHdrMode: HdrScreenMode? = null
  private var _lastSourceIsHdr: Boolean? = null
  val hdrScreenMode: StateFlow<HdrScreenMode> = _hdrScreenMode.asStateFlow()

  private val _isGpuNextEnabled = MutableStateFlow(decoderPreferences.gpuNext.get())
  private val _isVulkanEnabled = MutableStateFlow(decoderPreferences.useVulkan.get())
  val isLinearHdrAvailable: StateFlow<Boolean> =
    combine(
      _isGpuNextEnabled,
      _isVulkanEnabled,
      PlaybackSession.effectiveLinearHdrAvailable,
    ) { gpuNext, vulkan, effective ->
      effective ?: (gpuNext && vulkan)
    }.stateIn(
      viewModelScope,
      SharingStarted.Eagerly,
      PlaybackSession.effectiveLinearHdrAvailable.value
        ?: (_isGpuNextEnabled.value && _isVulkanEnabled.value),
    )

  private val _isHdrScreenOutputPipelineReady = MutableStateFlow(isHdrScreenOutputAvailable())
  val isHdrScreenOutputPipelineReady: StateFlow<Boolean> = _isHdrScreenOutputPipelineReady.asStateFlow()

  private val _isHdrScreenOutputEnabled =
    MutableStateFlow(_isHdrScreenOutputPipelineReady.value && _hdrScreenMode.value != HdrScreenMode.OFF)
  val isHdrScreenOutputEnabled: StateFlow<Boolean> = _isHdrScreenOutputEnabled.asStateFlow()

  // ==================== Ambience Mode ======================================
  private val _isAmbientEnabled = MutableStateFlow(playerPreferences.isAmbientEnabled.get())
  val isAmbientEnabled: StateFlow<Boolean> = _isAmbientEnabled.asStateFlow()

  private val _ambientStyle = MutableStateFlow(playerPreferences.ambientStyle.get())
  val ambientStyle: StateFlow<AmbientStyle> = _ambientStyle.asStateFlow()

  private val _ambientBlurSamples = MutableStateFlow(playerPreferences.ambientBlurSamples.get())
  val ambientBlurSamples: StateFlow<Int> = _ambientBlurSamples.asStateFlow()

  private val _ambientMaxRadius = MutableStateFlow(playerPreferences.ambientMaxRadius.get())
  val ambientMaxRadius: StateFlow<Float> = _ambientMaxRadius.asStateFlow()

  private val _ambientGlowIntensity = MutableStateFlow(playerPreferences.ambientGlowIntensity.get())
  val ambientGlowIntensity: StateFlow<Float> = _ambientGlowIntensity.asStateFlow()

  private val _ambientSatBoost = MutableStateFlow(playerPreferences.ambientSatBoost.get())
  val ambientSatBoost: StateFlow<Float> = _ambientSatBoost.asStateFlow()

  private val _ambientVignetteStrength = MutableStateFlow(playerPreferences.ambientVignetteStrength.get())
  val ambientVignetteStrength: StateFlow<Float> = _ambientVignetteStrength.asStateFlow()

  private val _ambientWarmth = MutableStateFlow(playerPreferences.ambientWarmth.get())
  val ambientWarmth: StateFlow<Float> = _ambientWarmth.asStateFlow()

  private val _ambientFadeCurve = MutableStateFlow(playerPreferences.ambientFadeCurve.get())
  val ambientFadeCurve: StateFlow<Float> = _ambientFadeCurve.asStateFlow()

  private val _ambientOpacity = MutableStateFlow(playerPreferences.ambientOpacity.get())
  val ambientOpacity: StateFlow<Float> = _ambientOpacity.asStateFlow()

  @Volatile private var lastAmbientScaleX = -1.0
  @Volatile private var lastAmbientScaleY = -1.0
  private var ambientDebounceJob: kotlinx.coroutines.Job? = null
  private val ambientScheduleLock = Any()
  private val ambientRenderLock = Any()
  private val ambientUpdateGeneration = AtomicLong()
  private val _isAmbientLifecycleActive = MutableStateFlow(false)
  val isAmbientLifecycleActive: StateFlow<Boolean> = _isAmbientLifecycleActive.asStateFlow()
  @Volatile private var frameCapturedAmbientFallback = true
  private val ambientShaderSeq = AtomicLong()
  @Volatile private var ambientShaderFile: java.io.File? = null

  /**
  * Caches the [AmbientGlowShaderSpec] that was last compiled into a GLSL file.
   * When [updateAmbientStretch] is called but every parameter is identical to
   * the previously compiled spec, the expensive string-build + file-write +
   * MPV shader-reload cycle is skipped entirely.
   *
   * Using the spec data class (instead of the raw GLSL String) as the cache
   * key avoids allocating the multi-KB shader string and running
   * buildSpiralTapTable trig math before the early-return guard fires.
   *
   * @Volatile: written on renderPrepDispatcher (background), read and nulled on
   * the main thread in disableAmbientShader() / restartAmbientIfActive().
   */
  @Volatile private var lastCompiledSpec: AmbientGlowShaderSpec? = null

  /**
   * Latest device thermal headroom reading ([0f] = at thermal limit, [1f] = cool).
   * Sampled every 10 s by the thermal-monitor coroutine and used to cap the ambient
   * shader sample budget before the SoC enters hard throttling.
   */
  @Volatile private var thermalHeadroom: Float = 1.0f

  private val _isAmbientBatterySaver = MutableStateFlow(playerPreferences.ambientBatterySaver.get())
  val isAmbientBatterySaver: StateFlow<Boolean> = _isAmbientBatterySaver.asStateFlow()
  private var ambientWasOnBattery = false
  private var ambientPreBatterySaverSamples: Int = 18
  private var ambientPreBatterySaverRadius: Float = 0.18f
  private var ambientPreBatterySaverIntensity: Float = 1.4f
  private var ambientPreBatterySaverSatBoost: Float = 1.2f
  private var ambientPreBatterySaverVignette: Float = 0.5f
  private var ambientPreBatterySaverWarmth: Float = 0.0f
  private var ambientPreBatterySaverFadeCurve: Float = 1.5f
  private var ambientPreBatterySaverOpacity: Float = 1.0f
  private var batteryReceiver: BroadcastReceiver? = null
  private var androidSystemInfoBridgeJob: Job? = null

  // ==================== Custom Buttons ====================

  data class CustomButtonState(
    val id: String,
    val label: String,
    val isLeft: Boolean,
  )

  private val _customButtons = MutableStateFlow<List<CustomButtonState>>(emptyList())
  val customButtons: StateFlow<List<CustomButtonState>> = _customButtons.asStateFlow()
  private var customButtonsSetupJob: Job? = null
  private val customButtonsLoadMutex = Mutex()
  private val customButtonFilesMutex = Mutex()
  private val customButtonScriptsLock = Any()
  private val loadedCustomButtonScriptVersions = mutableMapOf<CustomButtonScriptLanguage, String>()
  private val customButtonSetupGeneration = AtomicLong(0L)

  private data class CustomButtonScriptsSnapshot(
    val generation: Long,
    val paths: Map<CustomButtonScriptLanguage, String>,
    val versions: Map<CustomButtonScriptLanguage, String>,
  )

  @Volatile
  private var customButtonScriptsSnapshot = CustomButtonScriptsSnapshot(0L, emptyMap(), emptyMap())
  @Volatile
  private var customButtonsSetupComplete = false

  private val customButtonsScriptPaths: Map<CustomButtonScriptLanguage, String>
    get() = customButtonScriptsSnapshot.paths
  private val customButtonsScriptVersions: Map<CustomButtonScriptLanguage, String>
    get() = customButtonScriptsSnapshot.versions

  @Volatile
  private var isMpvReadyForCustomButtons = false
  private val legacyCustomButtonsLoadedFlagProperty = "user-data/Mpv∞/custombuttons_loaded"
  private val legacyCustomButtonsVersionProperty = "user-data/Mpv∞/custombuttons_version"
  private val customButtonScriptTargets =
    listOf(
      CustomButtonScriptTarget(
        language = CustomButtonScriptLanguage.LUA,
        fileName = "custombuttons.lua",
        loadedFlagProperty = "user-data/Mpv∞/custombuttons_lua_loaded",
        versionProperty = "user-data/Mpv∞/custombuttons_lua_version",
      ),
      CustomButtonScriptTarget(
        language = CustomButtonScriptLanguage.JS,
        fileName = "custombuttons.js",
        loadedFlagProperty = "user-data/Mpv∞/custombuttons_js_loaded",
        versionProperty = "user-data/Mpv∞/custombuttons_js_version",
      ),
    )
  private val customButtonScriptTargetsByLanguage =
    customButtonScriptTargets.associateBy { it.language }

  private data class CustomButtonScriptTarget(
    val language: CustomButtonScriptLanguage,
    val fileName: String,
    val loadedFlagProperty: String,
    val versionProperty: String,
  )

  init {
    if (!hostedInBrowser) {
    viewModelScope.launch {
      decoderPreferences.gpuNext.changes().collect { enabled ->
        _isGpuNextEnabled.value = enabled
        reconcileHdrModeWithRenderer()
      }
    }
    viewModelScope.launch {
      decoderPreferences.useVulkan.changes().collect { enabled ->
        _isVulkanEnabled.value = enabled
        reconcileHdrModeWithRenderer()
      }
    }
    viewModelScope.launch {
      decoderPreferences.boostSdrToHdr.changes().drop(1).collect {
        refreshHdrScreenOutputForCurrentVideo()
      }
    }
    viewModelScope.launch {
      PlaybackSession.effectiveLinearHdrAvailable.drop(1).collect {
        reconcileHdrModeWithRenderer()
      }
    }
    // The override switch lives in three places (sheet, colour card banner, preferences screen);
    // following the stored value is what keeps the engine's ASS mode in step with any of them.
    // A tap writes the mode even when the cached value already matches — a file change or an
    // mpv.conf-owned option can leave the engine on the old mode with the cache saying otherwise.
    viewModelScope.launch {
      subtitlesPreferences.overrideAssSubs.changes().drop(1).collect { enabled ->
        // The switch already wrote this on the tap; the cache turns this repeat into a no-op instead
        // of a second hard subtitle reload in mpv.
        applySubtitleOverrides(enabled)
      }
    }
    }
    if (hostedInBrowser) {
      // The in-app music sheet only mirrors the live session. It must not steal
      // Syncplay, ambient, equalizer, or other process-wide player bindings.
    } else {
    syncplayManager.playbackStateProvider = { currentSyncplayPlaybackState() }
    syncplayManager.fileInfoProvider = { currentSyncplayFileInfo() }
    syncplayManager.onRemotePause = { shouldPause ->
      viewModelScope.launch(playbackStateDispatcher) {
        val currentlyPaused = PlaybackSession.getPropertyBoolean("pause") ?: false
        if (currentlyPaused != shouldPause) {
          if (!shouldPause) {
            val focusGranted = withContext(Dispatchers.Main) { hostOrNull?.requestAudioFocus() == true }
            if (!focusGranted) return@launch
          }
          PlaybackSession.setPropertyBoolean("pause", shouldPause)
          if (shouldPause) {
            withContext(Dispatchers.Main) { hostOrNull?.abandonAudioFocus() }
          }
        }
      }
    }
    syncplayManager.onRemoteSeek = { pos ->
      viewModelScope.launch(Dispatchers.IO) {
        val currentPos = PlaybackSession.getPropertyDouble("time-pos") ?: 0.0
        if (kotlin.math.abs(currentPos - pos) > 0.75) {
          PlaybackSession.command("seek", pos.toString(), "absolute+exact")
        }
      }
    }
    }

    // Re-run HDR screen output when the source transfer curve arrives late. OFF mode depends on
    // whether the source is HDR (to keep mpv's automatic HDR negotiation), but the load refresh
    // may run before video-params/gamma is populated. Re-apply when the HDR-ness actually changes.
    viewModelScope.launch {
      runCatching {
        PlaybackSession.propString["video-params/gamma"].collect { gamma ->
          val currentMode = _hdrScreenMode.value
          if (currentMode != HdrScreenMode.OFF && currentMode != HdrScreenMode.LINEAR) return@collect
          if (gamma.isNullOrBlank()) return@collect
          val sourceIsHdr = gamma.lowercase() in setOf("pq", "hlg", "st2084", "smpte2084")
          if (sourceIsHdr == _lastSourceIsHdr) return@collect
          _lastSourceIsHdr = sourceIsHdr
          applyHdrScreenOutput(currentMode)
        }
      }
    }

    // Single adaptive polling loop for playback position.
    //  1. An event-driven collect on PlaybackSession.propInt["time-pos"]
    //  2. This polling loop via PlaybackSession.getPropertyDouble("time-pos")
    // Having both caused redundant StateFlow emissions and double recompositions of the
    // seek bar on every MPV property event.  The polling loop alone is sufficient:
    //  - It provides Double precision (vs integer from the observer)
    //  - It drives maybeAutoSkipIntro() which needs sub-second accuracy
    //  - The adaptive interval keeps CPU cost proportional to actual UI demand
    //
    // Intervals:
    //   50 ms  – seek bar / controls visible (smooth scrubbing)
    //   500 ms – uninterrupted playback (halved from original 250 ms to cut idle overhead)
    //   500 ms – paused
    viewModelScope.launch(playbackStateDispatcher) {
      while (isActive) {
        val playbackPhase = PlaybackSession.state.value.phase
        val nativeEngineActive = hostOrNull?.isNativeEngineActive() == true
        // Native as default engine never reaches PlaybackSession READY because the MPV core has no
        // media, so gate on the native snapshot duration as well or the skip pill never appears.
        val hasActiveNativeTimeline =
          nativeEngineActive && (hostOrNull?.nativePlaybackDurationSeconds() ?: 0.0) > 0.0
        val hasActiveTimeline =
          playbackPhase == PlaybackPhase.READY ||
            playbackPhase == PlaybackPhase.BACKGROUND ||
            hasActiveNativeTimeline
        if ((!_isMpvCoreReady.value && !nativeEngineActive) || !hasActiveTimeline) {
          delay(250L)
          continue
        }
        runCatching {
          // Poll only the active renderer. Reading MPV time-pos while Native Media3 is active
          // produced redundant bridge traffic, stale positions, and unnecessary work on every
          // playback tick; it also prevented auto-skip from following Native playback.
          val attachedHost = hostOrNull
          val time =
            if (hostedInBrowser) {
              PlaybackSession.getPropertyDoubleNow("time-pos") ?: Double.NaN
            } else if (attachedHost?.isNativeEngineActive() == true) {
              attachedHost.nativePlaybackPositionSeconds()
            } else {
              PlaybackSession.getPropertyDoubleNow("time-pos") ?: Double.NaN
            }
          if (time.isFinite()) {
            val posFloat = time.toFloat()
            if (_precisePosition.value != posFloat) {
              _precisePosition.value = posFloat
              updateLyricsActiveLine()
            }
            maybeAutoSkipIntro(time)
          }
          if (!hostedInBrowser && attachedHost?.isNativeEngineActive() != true) {
            maybeRecoverLocalMpvStall(time)
          }
        }.onFailure { error ->
          if (isActive) {
            Log.w(TAG, "Playback position polling failed", error)
          }
        }
        val intervalMs =
          when {
            paused == true -> 1000L // Reduce polling frequency when paused to conserve CPU/battery
            // 100 ms is below the threshold where seek-bar motion reads as stepped, while halving
            // the JNI reads and state emissions a 50 ms loop caused while controls are visible.
            seekBarVisibleForPolling || controlsVisibleForPolling -> 100L
            else -> 500L
          }
        delay(intervalMs)
      }
    }

    if (!hostedInBrowser) {
    // ── Thermal monitor ────────────────────────────────────────────────────────
    // Sample Android's PowerManager.getThermalHeadroom() every 10 s during active
    // playback.  When thermal margin shrinks the ambient shader sample budget is
    // capped automatically, preventing the device from entering hard CPU/GPU throttling
    // which would otherwise manifest as dropped frames and accelerated battery drain.
    viewModelScope.launch(playbackStateDispatcher) {
      while (isActive) {
        if (_isMpvCoreReady.value && paused == false) {
          val newHeadroom = ThermalMonitor.getHeadroom(appContext)
          if (kotlin.math.abs(newHeadroom - thermalHeadroom) > 0.08f) {
            thermalHeadroom = newHeadroom
            if (_isAmbientEnabled.value) {
              // Invalidate the spec cache so the new budget cap is applied on the
              // next scheduled ambient update.
              lastCompiledSpec = null
              scheduleAmbientUpdate()
            }
            Log.d(TAG, "Thermal headroom updated: %.2f".format(newHeadroom))
          }
        }
        delay(10_000L)
      }
    }

    viewModelScope.launch {
      val activeGeneration =
        PlaybackSession.state
          .map { state ->
            state.generation.takeIf {
              state.phase == PlaybackPhase.READY || state.phase == PlaybackPhase.BACKGROUND
            }
          }.distinctUntilChanged()

      combine(
        PlaybackSession.propString["video-crop"],
        activeGeneration,
        _isMpvCoreReady,
      ) { crop, generation, coreReady -> Triple(crop, generation, coreReady) }
        .distinctUntilChanged()
        .collect { (_, generation, coreReady) ->
          if (!coreReady || generation == null) return@collect
          if (playerPreferences.dynamicCrop.get()) syncDynamicCrop()
          refreshStretchAspectAfterCropChange()
          restartAmbientIfActive()
        }
    }

    viewModelScope.launch(playbackStateDispatcher) {
      chapters
        .collect { chapterList ->
          refreshChapterDerivedSegments(chapterList)
        }
    }

    viewModelScope.launch(playbackStateDispatcher) {
      combine(
        playerPreferences.customIntroKeywordsEnabled.changes(),
        playerPreferences.customIntroKeywords.changes(),
        playerPreferences.customOutroKeywordsEnabled.changes(),
        playerPreferences.customOutroKeywords.changes(),
      ) { _, _, _, _ -> }.collect {
        refreshChapterDerivedSegments(chapters.value)
      }
    }

    // Track selection is now handled by TrackSelector in PlayerActivity

    }

    // Restore repeat mode and shuffle state from preferences.
    // The in-app music sheet mirrors the live session; it must not rewrite shuffle/repeat.
    if (!hostedInBrowser) {
      _repeatMode.value = playerPreferences.repeatMode.get()
      _shuffleEnabled.value = playerPreferences.shuffleEnabled.get()
      PlaybackSession.setRepeatMode(_repeatMode.value)
      PlaybackSession.setShuffleEnabled(_shuffleEnabled.value)
    }

    if (hostedInBrowser) {
      viewModelScope.launch {
        sheetShown.collect { shownSheet ->
          if (shownSheet == Sheets.Playlist) {
            refreshPlaylistItems(forceMetadata = true)
          } else {
            playlistMetadataJob?.cancel()
          }
        }
      }
    } else run {
    // Observe volume boost cap changes to enforce limits dynamically (in PiP)
    viewModelScope.launch(playbackStateDispatcher) {
      audioPreferences.volumeBoostCap.changes().collect { cap ->
        val maxVol = 100 + cap
        runCatching {
          PlaybackSession.setPropertyString("volume-max", maxVol.toString())

          // Clamp current volume if it exceeds the new limit
          val currentMpvVol = PlaybackSession.getPropertyInt("volume") ?: 100
          if (currentMpvVol > maxVol) {
            PlaybackSession.setPropertyInt("volume", maxVol)
          }
        }.onFailure { e ->
          Log.e(TAG, "Error setting volume-max: $maxVol", e)
        }
      }
    }
    // Observe audio effect changes to update mpv af filters
    viewModelScope.launch(playbackStateDispatcher) {
      combine(
        audioPreferences.volumeNormalization.changes(),
        audioPreferences.drcEnabled.changes(),
        audioPreferences.audioChannels.changes(),
      ) { _, _, _ -> }.collect {
        if (!_isMpvCoreReady.value) return@collect
        applyEqualizerMpvFilters(immediate = true)
      }
    }

    // Monitor duration and AB loop changes to automatically enable precise seeking
    viewModelScope.launch(playbackStateDispatcher) {
      combine(_duration, abLoopState) { duration, abLoop ->
        Pair(duration, abLoop)
      }.collect { (duration, abLoop) ->
        if (!_isMpvCoreReady.value) return@collect
        val videoDuration = duration ?: 0
        val isLoopActive = abLoop.a != null || abLoop.b != null
        val shouldUsePreciseSeeking = playerPreferences.usePreciseSeeking.get() || videoDuration < 120 || isLoopActive
        PlaybackSession.setPropertyString("hr-seek", if (shouldUsePreciseSeeking) "yes" else "no")
        PlaybackSession.setPropertyString("hr-seek-framedrop", if (shouldUsePreciseSeeking) "no" else "yes")
      }
    }

    // Refresh custom buttons whenever their configuration changes.
    viewModelScope.launch {
      playerPreferences.customButtons.changes().drop(1).collect {
        setupCustomButtons()
      }
    }

    // Observe ambient battery saver preference
    viewModelScope.launch {
      playerPreferences.ambientBatterySaver.changes().collect { enabled ->
        _isAmbientBatterySaver.value = enabled
        if (enabled && _isAmbientEnabled.value) {
          applyBatterySaverPolicy()
        } else if (!enabled && ambientWasOnBattery && _isAmbientEnabled.value) {
          restoreFromBatterySaver()
        }
      }
    }

    viewModelScope.launch {
      sheetShown.collect { shownSheet ->
        if (shownSheet == Sheets.Playlist) {
          refreshPlaylistItems(forceMetadata = true)
        } else {
          playlistMetadataJob?.cancel()
        }
      }
    }

    setupCustomButtons()
    }
  }

  fun onMpvCoreInitialized() {
    // The new core's observed `vo` has not arrived yet; never reuse the previous renderer's Glow state.
    frameCapturedAmbientFallback = true
    _isMpvCoreReady.value = true
    scheduleAmbientUpdate(0)
    startMpvStateCollectors()
    isMpvReadyForCustomButtons = true
    synchronized(customButtonScriptsLock) { loadedCustomButtonScriptVersions.clear() }
    lastAppliedAppAfFilters = emptyList()
    if (customButtonsSetupComplete || customButtonsSetupJob?.isActive == true) {
      loadPublishedCustomButtonsScriptsNow("mpv_core_initialized")
      reloadCustomButtonsScript("mpv_core_initialized")
    } else {
      setupCustomButtons()
    }
    startAndroidSystemInfoBridge()
  }

  /** Stops every ViewModel path that can read or write libmpv during native teardown. */
  fun onMpvCoreStopping() {
    disableAmbientShader()
    _isMpvCoreReady.value = false
    isMpvReadyForCustomButtons = false
    runCatching { syncplayManager.clearPlayerBindings() }
    mpvStateCollectorsJob?.cancel()
    mpvStateCollectorsJob = null
    androidSystemInfoBridgeJob?.cancel()
    androidSystemInfoBridgeJob = null
    customButtonsSetupJob?.cancel()
    _paused.value = null
    _pos.value = null
    _duration.value = null
    _volumeBoostCap.value = null
    _precisePosition.value = 0f
    _preciseDuration.value = 0f
    nativeDurationMs = 0L
  }

  /**
   * Adopts the core [MediaPlaybackService] is playing, for the in-app music sheet. Unlike
   * [onMpvCoreInitialized] it loads no scripts and writes nothing to mpv, so opening the sheet can
   * never interrupt the audio that is already playing.
   */
  fun attachToDetachedPlayback() {
    if (!hostedInBrowser || detachedPlaybackJob?.isActive == true) return
    detachedPlaybackJob =
      viewModelScope.launch(playbackStateDispatcher) {
        PlaybackSession.getPropertyDouble("time-pos")?.let { _precisePosition.value = it.toFloat() }
        val currentItem = PlaybackSession.state.value.currentItem ?: PlaybackSession.queue.value.currentItem
        val cachedDuration = MediaPlaybackService.durationSecondsForItem(currentItem)
        val observedDuration = PlaybackSession.getPropertyDouble("duration")
        val queueIsM3u = PlaybackSession.queue.value.isM3u
        val resolvedDuration =
          PlaybackDurationPolicy.resolve(
            previousDurationSeconds = cachedDuration ?: 0.0,
            observedDurationSeconds = observedDuration,
            sameItem = cachedDuration != null,
            preserveSameItemDuration = cachedDuration != null && currentItem?.isDefinitelyAudioOnly() == true && !queueIsM3u,
          ).takeIf { it > 0.0 }
            ?: currentItem?.durationSeconds?.takeIf { it > 0 }?.toDouble()
            ?: 0.0
        _preciseDuration.value = resolvedDuration.toFloat()
        _isMpvCoreReady.value = true
        startMpvStateCollectors()
        refreshPlaylistItems()
        launch {
          PlaybackSession.queue.drop(1).collect { refreshPlaylistItems() }
        }
        launch {
          PlaybackSession.queue
            .map { it.shuffleEnabled }
            .distinctUntilChanged()
            .collect { _shuffleEnabled.value = it }
        }
      }
  }

  fun detachFromDetachedPlayback() {
    if (!hostedInBrowser) return
    detachedPlaybackJob?.cancel()
    detachedPlaybackJob = null
    viewModelScope.launch(playbackStateDispatcher) {
      if (detachedPlaybackJob != null) return@launch
      _isMpvCoreReady.value = false
      mpvStateCollectorsJob?.cancel()
      mpvStateCollectorsJob = null
    }
  }

  private fun startMpvStateCollectors() {
    if (mpvStateCollectorsJob?.isActive == true) return
      mpvStateCollectorsJob =
      viewModelScope.launch(playbackStateDispatcher) {
        launch { PlaybackSession.propBoolean["pause"].collect { _paused.value = it } }
        launch { PlaybackSession.propInt["time-pos"].collect { _pos.value = it } }
        launch {
          PlaybackSession.durationSamples.collect { sample ->
            val sessionState = PlaybackSession.state.value
            val currentItem = sessionState.currentItem ?: PlaybackSession.queue.value.currentItem
            if (!PlaybackDurationPolicy.isCurrentSample(
                sampleGeneration = sample.generation,
                sampleStableId = sample.stableId,
                sampleOriginalUri = sample.originalUri,
                currentGeneration = sessionState.generation,
                currentStableId = currentItem?.stableId,
                currentOriginalUri = currentItem?.originalUri,
              )
            ) return@collect

            val observedDuration = sample.durationSeconds?.takeIf { it.isFinite() && it > 0.0 }?.toInt()
            _duration.value = observedDuration
            if (!_isMpvCoreReady.value) return@collect
            val queueIsM3u = PlaybackSession.queue.value.isM3u
            val cachedDuration = MediaPlaybackService.durationSecondsForItem(currentItem)
            val fallbackDuration =
              cachedDuration?.takeIf { it > 0.0 }?.toFloat()
                ?: currentItem?.durationSeconds?.takeIf { it > 0.0 }?.toFloat()
                ?: 0f
            if (sessionState.phase == PlaybackPhase.LOADING) {
              _preciseDuration.value = fallbackDuration
              return@collect
            }
            if (observedDuration == null) {
              _preciseDuration.value = fallbackDuration
              return@collect
            }
            val durationFromMpv = sample.durationSeconds ?: observedDuration.toDouble()
            val resolvedDuration =
              PlaybackDurationPolicy.resolve(
                previousDurationSeconds = cachedDuration ?: 0.0,
                observedDurationSeconds = durationFromMpv,
                sameItem = cachedDuration != null,
                preserveSameItemDuration = cachedDuration != null && currentItem?.isDefinitelyAudioOnly() == true && !queueIsM3u,
              )
            if (resolvedDuration <= 0.0) return@collect
            _preciseDuration.value = resolvedDuration.toFloat()
            MediaPlaybackService.republishDurationForGeneration(
              sample.generation,
              MediaSessionItemIdentity(sample.stableId, sample.originalUri),
              resolvedDuration,
            )
            // Chapter-list and duration are independent MPV properties. A chapter list can arrive
            // first (or be identical to the previous file), so derive its markers again whenever
            // the active item's duration becomes available.
            refreshChapterDerivedSegments(chapters.value)
            checkPendingIntroLookup()
            if (!hostedInBrowser) syncplayManager.updateFileInfo(currentSyncplayFileInfo())
            if (_isAmbientEnabled.value) {
              lastAmbientScaleX = -1.0
              scheduleAmbientUpdate(250)
            }
          }
        }
        launch { PlaybackSession.propInt["volume-max"].collect { _volumeBoostCap.value = it } }
        launch {
          // Lyrics: the first load often runs before mpv has published media-title / metadata
          // Title, so the embedded extractor and the online fetch both come up empty. Retry
          // once the title becomes available if the lyrics pane is still empty (audio only).
          var lastRetriedTitle: String? = null
          combine(
            isAudioOnly,
            PlaybackSession.propString["media-title"],
            PlaybackSession.propString["metadata/by-key/Title"],
          ) { audioOnly, mediaTitle, metaTitle ->
            if (!audioOnly) "" else (mediaTitle ?: metaTitle ?: "")
          }
            .collect { title ->
              if (title.isBlank()) {
                lastRetriedTitle = null
                return@collect
              }
              val state = lyricsUiState.value
              if (state.isLoading) return@collect
              if (state.lyrics != null || state.embeddedLyrics != null || state.onlineLyrics != null) return@collect
              if (title == lastRetriedTitle) return@collect
              lastRetriedTitle = title
              loadLyricsForCurrentTrack()
            }
        }
        launch {
          PlaybackSession.queue
            .map { it.repeatMode }
            .distinctUntilChanged()
            .collect { _repeatMode.value = it }
        }
      }
  }

  private fun startAndroidSystemInfoBridge() {
    if (androidSystemInfoBridgeJob?.isActive == true) return

    val appContext = appContext.applicationContext
    androidSystemInfoBridgeJob =
      viewModelScope.launch(playbackStateDispatcher) {
        while (isActive) {
          publishAndroidBatteryState(appContext)
          delay(30_000L)
        }
      }
  }

  private fun publishAndroidBatteryState(context: Context) {
    runCatching {
      val state = readAndroidBatteryState(context)
      PlaybackSession.setPropertyInt("user-data/android/battery-level", state.level)
      PlaybackSession.setPropertyBoolean("user-data/android/battery-charging", state.charging)
      PlaybackSession.setPropertyBoolean("user-data/android/battery-plugged", state.plugged)
      onBatteryStateChanged(state.charging)
    }.onFailure { error ->
      Log.w(TAG, "Failed to publish Android battery properties", error)
    }
  }

  private data class AndroidBatteryState(
    val level: Int,
    val charging: Boolean,
    val plugged: Boolean,
  )

  private fun readAndroidBatteryState(context: Context): AndroidBatteryState {
    val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
    val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val intentLevel = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
    val propertyLevel =
      batteryManager
        ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        ?.takeIf { it in 0..100 }
    val fallbackLevel =
      if (intentLevel >= 0 && scale > 0) {
        ((intentLevel * 100f) / scale).roundToInt().coerceIn(0, 100)
      } else {
        -1
      }
    val status =
      batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
        ?: BatteryManager.BATTERY_STATUS_UNKNOWN
    val pluggedExtra = batteryIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
    val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
    return AndroidBatteryState(
      level = propertyLevel ?: fallbackLevel,
      charging = charging,
      plugged = pluggedExtra != 0,
    )
  }

  fun onVideoLoadStarted() {
    showControls()
    _mpvDynamicCrop.value = false
    introLookupJob?.cancel()
    autoCropJob?.cancel()
    autoCropJob = null
    autoCropReadinessJob?.cancel()
    autoCropReadinessJob = null
    autoCropAnalyzedGeneration = -1L
    if (autoCropApplied || playerPreferences.autoCropBlackBars.get()) {
      clearAutoCropProperty()
    }
    _autoCropState.value = AutoCropState.IDLE
    // PlaybackSession is process-wide, while this ViewModel can be recreated. Clear both halves of
    // the timeline so a stopped file's last position cannot be rendered beside the incoming file's
    // reset 00:00 duration while mpv is still opening it.
    _pos.value = null
    _duration.value = null
    _precisePosition.value = 0f
    _preciseDuration.value = 0f
    nativeDurationMs = 0L
    chapterDerivedSegments = emptyList()
    introDbSegments = emptyList()
    resetExtraSkipLookup()
    skipSegmentsSnapshot = emptyList()
    _skipSegments.value = emptyList()
    _currentSkippableSegment.value = null
    _showSkipChipAuto.value = false
    skippedSegments.clear()
    pendingIntroLookupTitle = null
    currentMediaTitle = ""
    lastAutoSelectedMediaTitle = null
    videoHashJob?.cancel()
    _videoHash.value = null
    _videoOpenAnimationState.update {
      it.copy(
        loadToken = it.loadToken + 1,
        isWaitingForVideo = true,
      )
    }
  }

  fun onVideoLoadCompleted() {
    _videoOpenAnimationState.update { current ->
      if (current.isWaitingForVideo) {
        current.copy(isWaitingForVideo = false)
      } else {
        current
      }
    }
    syncplayManager.updateFileInfo(currentSyncplayFileInfo())
    applyEqualizerMpvFilters()
    loadLyricsForCurrentTrack()
    syncDynamicCrop()
    scheduleAutoCropAnalysis()
    // Shared by both engines (including direct Native loads that skip setMediaTitle).
    lookupExtraSkipSegments()
  }

  fun onVideoLoadFailed() {
    showControls()
    _mpvDynamicCrop.value = false
    _videoOpenAnimationState.update { current ->
      if (current.isWaitingForVideo) current.copy(isWaitingForVideo = false) else current
    }
  }

  fun updateTorrentState(state: TorrentStreamingState) {
    _torrentState.value = state
  }

  fun torrentBufferingText(state: TorrentStreamingState): String =
    when (state) {
      is TorrentStreamingState.Idle -> ""
      is TorrentStreamingState.Connecting -> state.phase
      is TorrentStreamingState.Streaming -> {
        val speed = formatTorrentSpeed(state.downloadSpeed)
        val peers = "${state.peers} peers"
        val progress = "${(state.bufferProgress * 100).toInt()}%"
        "$speed | $peers | $progress"
      }
      is TorrentStreamingState.Error -> state.message.ifBlank { "Torrent error" }
    }

  private fun currentSyncplayPlaybackState(): SyncplayPlaybackState =
    SyncplayPlaybackState(
      position =
        runCatching { PlaybackSession.getPropertyDouble("time-pos") }.getOrNull()
          ?: precisePosition.value.toDouble(),
      paused =
        runCatching { PlaybackSession.getPropertyBoolean("pause") }.getOrNull()
          ?: (paused ?: true),
    )

  private fun currentSyncplayFileInfo(): SyncplayFile? {
    val name =
      listOfNotNull(
        runCatching { PlaybackSession.getPropertyString("filename") }.getOrNull(),
        currentMediaTitle,
        runCatching { PlaybackSession.getPropertyString("media-title") }.getOrNull(),
        runCatching { PlaybackSession.getPropertyString("stream-open-filename") }
          .getOrNull()
          ?.substringAfterLast('/'),
        runCatching { PlaybackSession.getPropertyString("path") }
          .getOrNull()
          ?.substringAfterLast('/'),
      ).map { it.trim() }
        .firstOrNull { it.isNotBlank() }
        ?: return null

    val durationSeconds =
      runCatching { PlaybackSession.getPropertyDouble("duration") }.getOrNull()?.takeIf { it > 0.0 }
        ?: _preciseDuration.value.toDouble().takeIf { it > 0.0 }
        ?: 0.0
    val sizeBytes =
      listOfNotNull(
        runCatching { PlaybackSession.getPropertyDouble("file-size")?.toLong() }.getOrNull(),
        runCatching { PlaybackSession.getPropertyDouble("stream-end")?.toLong() }.getOrNull(),
      ).firstOrNull { it > 0L } ?: 0L

    return SyncplayFile(
      duration = durationSeconds,
      name = name,
      size = JsonPrimitive(sizeBytes),
    )
  }

  private fun setupCustomButtons() {
    customButtonsSetupJob?.cancel()
    val generation = synchronized(customButtonScriptsLock) {
      customButtonsSetupComplete = false
      customButtonSetupGeneration.incrementAndGet().also { nextGeneration ->
        customButtonScriptsSnapshot = CustomButtonScriptsSnapshot(nextGeneration, emptyMap(), emptyMap())
      }
    }
    // Invalidate the previous generation's script client up front: until the regenerated
    // script loads and sets its version property, a stale handler would still answer taps
    // and long presses with the old command.
    if (isMpvReadyForCustomButtons) {
      synchronized(customButtonScriptsLock) {
        customButtonScriptTargets.forEach(::deactivateCustomButtonsScript)
        deactivateLegacyCustomButtonsScript()
      }
    }
    val jsonString = playerPreferences.customButtons.get()
    _customButtons.value = parseCustomButtonUiStates(jsonString)
    customButtonsSetupJob =
      viewModelScope.launch(Dispatchers.IO) {
        val generatedFiles = mutableListOf<File>()
        try {
          val buttons = mutableListOf<CustomButtonState>()
          val scriptBodies = linkedMapOf<CustomButtonScriptLanguage, StringBuilder>()
          if (jsonString.isNotBlank()) {
            try {
              // Try new slot-based format first
              val slotsData = json.decodeFromString<app.infinity.mpvz.ui.preferences.CustomButtonSlots>(jsonString)
              slotsData.slots.forEachIndexed { index, btn ->
                if (btn != null && btn.enabled) {
                  val safeId = btn.id.replace("-", "_")
                  val isLeft = index < 4 // Slots 0-3 are left, 4-7 are right
                  processButton(
                    originalId = btn.id,
                    safeId = safeId,
                    label = btn.title,
                    command = btn.content,
                    longPressCommand = btn.longPressContent,
                    onStartup = btn.onStartup,
                    language = btn.scriptLanguage,
                    scriptBuilder = scriptBodies.getOrPut(btn.scriptLanguage) { StringBuilder() },
                    isLeft = isLeft,
                    uiList = buttons,
                  )
                }
              }
            } catch (e: Exception) {
              // Fallback to old format for backward compatibility
              try {
                val customButtonsList =
                  json.decodeFromString<List<app.infinity.mpvz.ui.preferences.CustomButton>>(
                    jsonString,
                  )
                customButtonsList.forEachIndexed { index, btn ->
                  val safeId = btn.id.replace("-", "_")
                  val isLeft = index < 4 // First 4 are left buttons, rest are right
                  processButton(
                    originalId = btn.id,
                    safeId = safeId,
                    label = btn.title,
                    command = btn.content,
                    longPressCommand = btn.longPressContent,
                    onStartup = btn.onStartup,
                    language = btn.scriptLanguage,
                    scriptBuilder = scriptBodies.getOrPut(btn.scriptLanguage) { StringBuilder() },
                    isLeft = isLeft,
                    uiList = buttons,
                  )
                }
              } catch (e2: Exception) {
                e2.printStackTrace()
              }
            }
          }

          val generatedPaths = mutableMapOf<CustomButtonScriptLanguage, String>()
          val generatedVersions = mutableMapOf<CustomButtonScriptLanguage, String>()
          // Generated button scripts live outside the staged asset root: the mpv asset publish
          // replaces `filesDir/scripts` wholesale, which used to wipe them before mpv could
          // load them (mpvRx keeps its generated scripts in a separate directory too).
          val scriptsDir = File(appContext.filesDir, "custom-button-scripts")

          customButtonFilesMutex.withLock {
            if (!isCurrentCustomButtonSetup(generation)) throw CancellationException("Superseded custom-button setup")
            if (!scriptsDir.exists()) scriptsDir.mkdirs()

            scriptBodies.forEach { (language, bodyBuilder) ->
              if (!isCurrentCustomButtonSetup(generation)) throw CancellationException("Superseded custom-button setup")
              val rawScriptContent = bodyBuilder.toString()
              val target = customButtonScriptTargetsByLanguage[language]
              if (rawScriptContent.isNotBlank() && target != null) {
                if (!isCurrentCustomButtonSetup(generation)) throw CancellationException("Superseded custom-button setup")
                // The mpv core is reused across player sessions and keeps loaded scripts alive.
                // Key the version on the script content so an unchanged script is loaded once and
                // keeps its timers and state across sessions; a new content hash loads a fresh
                // client whose version property makes the superseded client's callbacks inert.
                val scriptVersion = rawScriptContent.md5()
                val scriptContent = buildCustomButtonsScript(rawScriptContent, scriptVersion, target)
                val scriptFile = File(scriptsDir, target.fileName)
                if (!scriptFile.isFile || scriptFile.readText() != scriptContent) scriptFile.writeText(scriptContent)
                generatedFiles += scriptFile
                generatedPaths[language] = scriptFile.absolutePath
                generatedVersions[language] = scriptVersion
              }
            }

            if (!isCurrentCustomButtonSetup(generation)) throw CancellationException("Superseded custom-button setup")
            val publishedPaths = generatedPaths.toMap()
            val publishedVersions = generatedVersions.toMap()
            val published = synchronized(customButtonScriptsLock) {
              if (!isCurrentCustomButtonSetup(generation)) {
                false
              } else {
                customButtonScriptsSnapshot = CustomButtonScriptsSnapshot(generation, publishedPaths, publishedVersions)
                true
              }
            }
            if (!published) throw CancellationException("Superseded custom-button setup")
            deleteCustomButtonsScriptFiles(activePaths = publishedPaths.values.toSet())
            synchronized(customButtonScriptsLock) {
              if (isCurrentCustomButtonSetup(generation)) {
                customButtonScriptTargets
                  .filter { it.language !in publishedPaths.keys }
                  .forEach(::deactivateCustomButtonsScript)
              }
            }
            if (!isCurrentCustomButtonSetup(generation)) throw CancellationException("Superseded custom-button setup")

            if (publishedPaths.isNotEmpty()) {
              if (isMpvReadyForCustomButtons) {
                customButtonsLoadMutex.withLock {
                  if (!isCurrentCustomButtonSetup(generation)) throw CancellationException("Superseded custom-button setup")
                  synchronized(customButtonScriptsLock) {
                    if (isCurrentCustomButtonSetup(generation)) deactivateLegacyCustomButtonsScript()
                  }
                  if (!isCurrentCustomButtonSetup(generation)) throw CancellationException("Superseded custom-button setup")
                  publishedPaths.forEach { (language, scriptPath) ->
                    if (!isCurrentCustomButtonSetup(generation)) throw CancellationException("Superseded custom-button setup")
                    val target = customButtonScriptTargetsByLanguage[language] ?: return@forEach
                    val version = publishedVersions[language].orEmpty()
                    val loaded = synchronized(customButtonScriptsLock) {
                      if (isCurrentCustomButtonSetup(generation)) loadCustomButtonsScript(File(scriptPath), target, version) else false
                    }
                    if (!loaded && isCurrentCustomButtonSetup(generation)) {
                      android.util.Log.w("PlayerViewModel", "Failed to load ${target.fileName}")
                    }
                  }
                }
              } else {
                android.util.Log.d("PlayerViewModel", "Deferring custom button scripts until MPV is ready")
              }
            } else {
              deleteCustomButtonsScriptFiles()
              synchronized(customButtonScriptsLock) {
                if (isCurrentCustomButtonSetup(generation)) {
                  customButtonScriptTargets.forEach(::deactivateCustomButtonsScript)
                  deactivateLegacyCustomButtonsScript()
                }
              }
            }
          }
          synchronized(customButtonScriptsLock) {
            if (!isCurrentCustomButtonSetup(generation)) throw CancellationException("Superseded custom-button setup")
            customButtonsSetupComplete = true
          }
          // The core can become ready while this setup was writing the generated scripts.
          // Without this reload the deferred scripts would never be loaded, because
          // onMpvCoreInitialized already saw setup as in-flight and skipped its own reload.
          if (isMpvReadyForCustomButtons && customButtonScriptsSnapshot.paths.isNotEmpty()) {
            reloadCustomButtonsScript("custom_buttons_setup_completed_after_core_ready")
          }
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (e: Exception) {
          if (isCurrentCustomButtonSetup(generation)) {
            android.util.Log.e("PlayerViewModel", "Error setting up custom buttons", e)
          }
        } finally {
          if (generatedFiles.isNotEmpty()) {
            // A superseded setup can race a newer one that is still writing its files: hold the
            // file mutex and only remove orphans the live snapshot does not reference.
            customButtonFilesMutex.withLock {
              val referencedPaths = customButtonScriptsSnapshot.paths.values.toSet()
              generatedFiles.forEach { file ->
                if (file.absolutePath !in referencedPaths) {
                  runCatching { file.delete() }
                }
              }
            }
          }
        }
      }
  }

  private fun isCurrentCustomButtonSetup(generation: Long): Boolean =
    customButtonSetupGeneration.get() == generation

  private fun loadPublishedCustomButtonsScriptsNow(reason: String) {
    val scriptsSnapshot = customButtonScriptsSnapshot
    val scriptPaths = scriptsSnapshot.paths
    if (scriptPaths.isEmpty() || !isCurrentCustomButtonSetup(scriptsSnapshot.generation)) return
    if (!customButtonsLoadMutex.tryLock()) return
    try {
      if (!isMpvReadyForCustomButtons) return
      if (!isCurrentCustomButtonSetup(scriptsSnapshot.generation)) return
      synchronized(customButtonScriptsLock) {
        if (!isCurrentCustomButtonSetup(scriptsSnapshot.generation)) return
        deactivateLegacyCustomButtonsScript()
        for ((language, scriptPath) in scriptPaths) {
          val target = customButtonScriptTargetsByLanguage[language] ?: continue
          val file = File(scriptPath)
          if (!file.exists()) continue
          val version = scriptsSnapshot.versions[language].orEmpty()
          val loaded = loadCustomButtonsScript(file, target, version)
          if (!loaded) {
            android.util.Log.w("PlayerViewModel", "${target.fileName} load failed during $reason")
          }
        }
      }
    } finally {
      customButtonsLoadMutex.unlock()
    }
  }

  private fun reloadCustomButtonsScript(reason: String) {
    if (!isMpvReadyForCustomButtons) return

    viewModelScope.launch(Dispatchers.IO) {
      var rebuildNeeded = false
      customButtonsLoadMutex.withLock {
        val scriptsSnapshot = customButtonScriptsSnapshot
        val scriptPaths = scriptsSnapshot.paths
        if (scriptPaths.isEmpty() || !isCurrentCustomButtonSetup(scriptsSnapshot.generation)) return@withLock

        synchronized(customButtonScriptsLock) {
          if (isCurrentCustomButtonSetup(scriptsSnapshot.generation)) deactivateLegacyCustomButtonsScript()
        }
        if (!isCurrentCustomButtonSetup(scriptsSnapshot.generation)) return@withLock

        for ((language, scriptPath) in scriptPaths) {
          val target = customButtonScriptTargetsByLanguage[language] ?: continue
          if (!isCurrentCustomButtonSetup(scriptsSnapshot.generation)) return@withLock

          val file = File(scriptPath)
          if (!file.exists()) {
            android.util.Log.w("PlayerViewModel", "${target.fileName} missing during $reason, rebuilding")
            rebuildNeeded = true
            break
          }

          val version = scriptsSnapshot.versions[language].orEmpty()
          val loaded =
            synchronized(customButtonScriptsLock) {
              if (isCurrentCustomButtonSetup(scriptsSnapshot.generation)) {
                loadCustomButtonsScript(file, target, version)
              } else {
                false
              }
            }
          if (!loaded) {
            android.util.Log.w("PlayerViewModel", "${target.fileName} load failed during $reason")
          }
        }
      }
      if (rebuildNeeded) {
        setupCustomButtons()
      }
    }
  }

  private fun loadCustomButtonsScript(
    file: File,
    target: CustomButtonScriptTarget,
    version: String,
  ): Boolean {
    if (version.isEmpty()) {
      val loaded = PlaybackSession.loadCustomButtonScript(file)
      if (!loaded) android.util.Log.w("PlayerViewModel", "load-script failed for ${target.fileName}")
      return loaded
    }
    if (isCustomButtonsScriptActiveInCore(target, version)) {
      loadedCustomButtonScriptVersions[target.language] = version
      return true
    }
    runCatching { PlaybackSession.setPropertyString(target.loadedFlagProperty, "0") }

    val loaded = PlaybackSession.loadCustomButtonScript(file)
    if (!loaded) {
      android.util.Log.w("PlayerViewModel", "load-script failed for ${target.fileName}")
    } else {
      loadedCustomButtonScriptVersions[target.language] = version
    }
    return loaded
  }

  private fun isCustomButtonsScriptActiveInCore(
    target: CustomButtonScriptTarget,
    version: String,
  ): Boolean =
    runCatching {
      val activeVersion = PlaybackSession.getPropertyString(target.versionProperty)
      activeVersion != null &&
        activeVersion.startsWith("$version:") &&
        PlaybackSession.getPropertyString(target.loadedFlagProperty) == "1"
    }.getOrDefault(false)

  private fun deactivateCustomButtonsScript(target: CustomButtonScriptTarget) {
    loadedCustomButtonScriptVersions.remove(target.language)
    runCatching {
      PlaybackSession.setPropertyString(target.loadedFlagProperty, "0")
      PlaybackSession.setPropertyString(target.versionProperty, "")
    }
  }

  private fun deactivateLegacyCustomButtonsScript() {
    runCatching {
      PlaybackSession.setPropertyString(legacyCustomButtonsLoadedFlagProperty, "0")
      PlaybackSession.setPropertyString(legacyCustomButtonsVersionProperty, "")
    }
  }

  private fun deleteCustomButtonsScriptFiles(activePaths: Set<String> = emptySet()) {
    runCatching {
      val activeNames = activePaths.map { File(it).name }.toSet()
      val targetNames = customButtonScriptTargets.map { it.fileName }.toSet()
      val generatedDir = File(appContext.filesDir, "custom-button-scripts")
      val legacyScriptsDir = File(appContext.filesDir, "scripts")
      (sequenceOf(generatedDir) + sequenceOf(legacyScriptsDir)).forEach { dir ->
        dir.listFiles()?.forEach { file ->
          if (CustomButtonScriptFilePolicy.isManaged(file.name, targetNames) && file.name !in activeNames) {
            file.delete()
          }
        }
      }
    }
  }

  private fun buildCustomButtonsScript(
    body: String,
    version: String,
    target: CustomButtonScriptTarget,
  ): String =
    when (target.language) {
      CustomButtonScriptLanguage.LUA ->
        buildString {
          appendLine("local loaded_flag_property = '${target.loadedFlagProperty.toScriptLiteral()}'")
          appendLine("local version_property = '${target.versionProperty.toScriptLiteral()}'")
          appendLine("local instance_version = '${version.toScriptLiteral()}'")
          appendLine("local instance_token = instance_version .. ':' .. tostring({})")
          appendLine("mp.set_property_native(version_property, instance_token)")
          appendLine("mp.set_property_native(loaded_flag_property, '1')")
          appendLine("local function is_active_instance()")
          appendLine("    return mp.get_property_native(version_property) == instance_token")
          appendLine("end")
          appendLine("local __mpvz_wrapped_callbacks = setmetatable({}, { __mode = 'k' })")
          appendLine("local function __mpvz_wrap_callback(__mpvz_callback)")
          appendLine("    local __mpvz_wrapped = __mpvz_wrapped_callbacks[__mpvz_callback]")
          appendLine("    if __mpvz_wrapped then return __mpvz_wrapped end")
          appendLine("    __mpvz_wrapped = function(...)")
          appendLine("        if not is_active_instance() then return end")
          appendLine("        return __mpvz_callback(...)")
          appendLine("    end")
          appendLine("    __mpvz_wrapped_callbacks[__mpvz_callback] = __mpvz_wrapped")
          appendLine("    return __mpvz_wrapped")
          appendLine("end")
          appendLine("local __mpvz_callback_methods = {")
          appendLine("    'register_event', 'register_script_message', 'register_idle', 'observe_property',")
          appendLine("    'add_periodic_timer', 'add_timeout', 'add_timer',")
          appendLine("    'add_key_binding', 'add_forced_key_binding', 'hook', 'command_native_async',")
          appendLine("}")
          appendLine("local __mpvz_unpack = table.unpack or unpack")
          appendLine("for _, __mpvz_name in ipairs(__mpvz_callback_methods) do")
          appendLine("    local __mpvz_original = mp[__mpvz_name]")
          appendLine("    if type(__mpvz_original) == 'function' then")
          appendLine("        mp[__mpvz_name] = function(...)")
          appendLine("            local __mpvz_args = {...}")
          appendLine("            local __mpvz_n = select('#', ...)")
          appendLine("            for __mpvz_i = 1, __mpvz_n do")
          appendLine("                local __mpvz_callback = __mpvz_args[__mpvz_i]")
          appendLine("                if type(__mpvz_callback) == 'function' then")
          appendLine("                    __mpvz_args[__mpvz_i] = __mpvz_wrap_callback(__mpvz_callback)")
          appendLine("                end")
          appendLine("            end")
          appendLine("            return __mpvz_original(__mpvz_unpack(__mpvz_args, 1, __mpvz_n))")
          appendLine("        end")
          appendLine("    end")
          appendLine("end")
          appendLine("local __mpvz_original_unobserve_property = mp.unobserve_property")
          appendLine("if type(__mpvz_original_unobserve_property) == 'function' then")
          appendLine("    mp.unobserve_property = function(__mpvz_callback)")
          appendLine("        return __mpvz_original_unobserve_property(__mpvz_wrapped_callbacks[__mpvz_callback] or __mpvz_callback)")
          appendLine("    end")
          appendLine("end")
          appendLine()
          append(body)
        }

      CustomButtonScriptLanguage.JS ->
        buildString {
          appendLine("var loadedFlagProperty = '${target.loadedFlagProperty.toScriptLiteral()}';")
          appendLine("var versionProperty = '${target.versionProperty.toScriptLiteral()}';")
          appendLine("var instanceVersion = '${version.toScriptLiteral()}';")
          appendLine("var instanceToken = instanceVersion + ':' + Math.random().toString(36).slice(2) + Date.now().toString(36);")
          appendLine("mp.set_property_native(versionProperty, instanceToken);")
          appendLine("mp.set_property_native(loadedFlagProperty, '1');")
          appendLine("var isActiveInstance = function() {")
          appendLine("    return mp.get_property_native(versionProperty) === instanceToken;")
          appendLine("};")
          appendLine()
          append(body)
        }
    }

  fun callCustomButton(id: String) {
    // Send unconditionally like mpvRx: a script that is still initializing swallows and
    // re-issues nothing, but dropping the click here made fresh buttons feel dead.
    val safeId = id.replace("-", "_")
    PlaybackSession.command("script-message", "call_button_$safeId")
  }

  fun callCustomButtonLongPress(id: String) {
    // Sent unconditionally, same as the tap path (see callCustomButton).
    val safeId = id.replace("-", "_")
    PlaybackSession.command("script-message", "call_button_long_$safeId")
  }

  private fun parseCustomButtonUiStates(jsonString: String): List<CustomButtonState> {
    if (jsonString.isBlank()) return emptyList()
    val slotsData =
      runCatching {
        json.decodeFromString<app.infinity.mpvz.ui.preferences.CustomButtonSlots>(jsonString)
      }.getOrNull()
    if (slotsData != null) {
      return slotsData.slots.mapIndexedNotNull { index, button ->
        button
          ?.takeIf { it.enabled && it.title.isNotBlank() }
          ?.let { CustomButtonState(it.id, it.title, index < 4) }
      }
    }
    return runCatching {
      json
        .decodeFromString<List<app.infinity.mpvz.ui.preferences.CustomButton>>(jsonString)
        .mapIndexedNotNull { index, button ->
          button.title
            .takeIf(String::isNotBlank)
            ?.let { CustomButtonState(button.id, it, index < 4) }
        }
    }.getOrDefault(emptyList())
  }

  private fun processButton(
    originalId: String,
    safeId: String,
    label: String,
    command: String,
    longPressCommand: String,
    onStartup: String,
    language: CustomButtonScriptLanguage,
    scriptBuilder: StringBuilder,
    isLeft: Boolean,
    uiList: MutableList<CustomButtonState>,
  ) {
    if (label.isNotBlank()) {
      uiList.add(CustomButtonState(originalId, label, isLeft))

      // On Startup Code
      if (onStartup.isNotBlank()) {
        scriptBuilder.append(onStartup)
        scriptBuilder.append("\n")
      }

      // Click Handler
      if (command.isNotBlank()) {
        scriptBuilder.appendButtonHandler(
          functionName = "button_$safeId",
          messageName = "call_button_$safeId",
          command = command,
          language = language,
        )
      }

      // Long Press Handler
      if (longPressCommand.isNotBlank()) {
        scriptBuilder.appendButtonHandler(
          functionName = "button_long_$safeId",
          messageName = "call_button_long_$safeId",
          command = longPressCommand,
          language = language,
        )
      }
    }
  }

  private fun StringBuilder.appendButtonHandler(
    functionName: String,
    messageName: String,
    command: String,
    language: CustomButtonScriptLanguage,
  ) {
    when (language) {
      CustomButtonScriptLanguage.LUA -> {
        append(
          """
          function $functionName()
              if not is_active_instance() then return end
              $command
          end
          mp.register_script_message('$messageName', $functionName)
          """.trimIndent(),
        )
      }
      CustomButtonScriptLanguage.JS -> {
        append(
          """
          var $functionName = function() {
              if (!isActiveInstance()) return;
              $command
          };
          mp.register_script_message('$messageName', $functionName);
          """.trimIndent(),
        )
      }
    }
    append("\n")
  }

  private fun String.toScriptLiteral(): String = replace("\\", "\\\\").replace("'", "\\'")

  // Cached values
  private val doubleTapToSeekDuration by lazy { gesturePreferences.doubleTapToSeekDuration.get() }
  private val inputMethodManager by lazy {
    appContext.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
  }

  // Seek coalescing for smooth performance
  private var pendingSeekOffset: Int = 0
  private var seekCoalesceJob: Job? = null
  private val seekPreviewLock = Any()
  private var pendingSeekPreviewPosition: Float? = null
  private var seekPreviewJob: Job? = null
  private var frameSeekJob: Job? = null

  private companion object {
    const val TAG = "PlayerViewModel"
    const val AUTO_CROP_SAMPLE_COUNT = 7
    const val AUTO_CROP_MIN_VALID_SAMPLES = 3
    const val AUTO_CROP_THUMBNAIL_SIZE = 640
    const val AUTO_CROP_READY_TIMEOUT_MS = 15_000L
    const val AUTO_CROP_CACHE_CAPACITY = 20
    const val AUTO_SHOW_SKIP_CHIP_DURATION = 10.0
    const val SEEK_COALESCE_DELAY_MS = 60L
    const val RELATIVE_SEEK_EOF_GUARD_SECONDS = 0.25
    const val SEEK_TARGET_TOLERANCE_SECONDS = 0.05
    const val FRAME_SEEK_POLL_INTERVAL_MS = 10L
    const val FRAME_SEEK_MIN_SETTLE_POLLS = 8
    const val FRAME_SEEK_MAX_SETTLE_POLLS = 75
    const val FRAME_SEEK_EXACT_PASSES = 3
    const val FRAME_SEEK_MAX_CORRECTION_STEPS = 12
    const val FRAME_SEEK_CORRECTION_INTERVAL_MS = 24L
    const val FRAME_SEEK_CORRECTION_SETTLE_MS = 40L
    val QUALITY_HEIGHT_REGEX = Regex("""(?i)(\d{3,4})p""")
    const val NATIVE_LINEAR_HDR_YOUTUBE_BLUR_RADIUS = 100.0
    val MPV_ONLY_PSEUDO_PROTOCOLS =
      setOf("fd", "fdclose", "edl", "memory", "null", "av", "lavf", "archive", "slice", "mf", "hex", "bd", "dvd", "dvb")
    const val PLAYLIST_METADATA_PREFETCH_RADIUS = 40
    const val PLAYLIST_METADATA_PREFETCH_LIMIT = 120
    const val INTRO_MARKER_CACHE_PREFS = "intro_marker_cache"
    const val INTRO_MARKER_CACHE_PREFIX = "intro_marker:v2:"
    const val INTRO_MARKER_CACHE_MAX_ENTRIES = 200
    const val INTRO_MARKER_CACHE_TTL_MS = 30L * 24L * 60L * 60L * 1000L
    const val INTRO_MARKER_CACHE_LOADED = "loaded"
    const val INTRO_MARKER_CACHE_NO_SEGMENTS = "no_segments"
    const val INTRO_MARKER_CACHE_UNRESOLVED = "unresolved"
    val VALID_SUBTITLE_EXTENSIONS =
      setOf(
        // Common & modern
        "srt",
        "subrip",
        "vtt",
        "ass",
        "ssa",
        // DVD / Blu-ray
        "sub",
        "idx",
        "sup",
        // Streaming / XML / Professional
        "xml",
        "ttml",
        "dfxp",
        "itt",
        "ebu",
        "imsc",
        "usf",
        // Online platforms
        "sbv",
        "srv1",
        "srv2",
        "srv3",
        "json",
        // Legacy & niche
        "sami",
        "smi",
        "mpl",
        "pjs",
        "stl",
        "rt",
        "psb",
        "cap",
        // Broadcast captions
        "scc",
        "vttx",
        // Karaoke / lyrics
        "lrc",
        "krc",
        // Fallback / raw text
        "txt",
        "pgs",
      )
  }

  // ==================== Timer ====================

  fun startTimer(seconds: Int) {
    timerJob?.cancel()
    _remainingTime.value = seconds
    if (seconds < 1) return

    timerJob =
      viewModelScope.launch {
        for (time in seconds downTo 0) {
          _remainingTime.value = time
          delay(1000)
        }
        val attachedHost = hostOrNull
        if (attachedHost?.isNativeEngineActive() == true) attachedHost.nativePause()
        else PlaybackSession.setPropertyBoolean("pause", true)
        showToast(appContext.getString(R.string.toast_sleep_timer_ended))
      }
  }

  // ==================== Decoder ====================

  // ==================== Audio/Subtitle Management ====================

  fun addAudio(uri: Uri) {
    viewModelScope.launch(Dispatchers.IO) {
      runCatching {
        if (uri.scheme == "content") {
          try {
            appContext.contentResolver.takePersistableUriPermission(
              uri,
              Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
          } catch (e: SecurityException) {
            android.util.Log.i(
              "PlayerViewModel",
              "Persistent permission not taken for audio $uri",
            )
          }
        }

        val title = getFileNameFromUri(uri)?.substringBeforeLast(".")?.ifBlank { null }

        if (activePlaybackEngine.value == PlaybackEngineMode.NATIVE) {
          val attached = withContext(Dispatchers.Main) {
            hostOrNull?.nativeAddAudio(uri) == true
          }
          if (!attached) throw Exception("Native audio engine is not ready")
          withContext(Dispatchers.Main) { showToast("Audio track added") }
          return@launch
        }

        val path =
          uri.resolveUri(appContext)
            ?: return@launch withContext(Dispatchers.Main) {
              showToast("Failed to load audio file: Invalid URI")
            }

        withContext(Dispatchers.Main) {
          if (title != null) {
            PlaybackSession.command("audio-add", path, "cached", title)
          } else {
            PlaybackSession.command("audio-add", path, "cached")
          }
          showToast("Audio track added")
        }
      }.onFailure { e ->
        withContext(Dispatchers.Main) {
          showToast("Failed to load audio: ${e.message}")
        }
        android.util.Log.e("PlayerViewModel", "Error adding audio", e)
      }
    }
  }

  fun addSubtitle(
    uri: Uri,
    select: Boolean = true,
    silent: Boolean = false,
  ) {
    viewModelScope.launch(Dispatchers.IO) {
      addSubtitleSuspend(uri, select, silent)
    }
  }

  suspend fun addSubtitleSuspend(
    uri: Uri,
    select: Boolean = true,
    silent: Boolean = false,
    forceMpvReload: Boolean = false,
  ) {
    subtitleAddMutex.withLock {
      // This method runs on Dispatchers.IO. Use the ViewModel state flow instead of asking the
      // Media3 host, whose ExoPlayer instance is main-thread confined.
      val nativeActive = activePlaybackEngine.value == PlaybackEngineMode.NATIVE
      val uriString = uri.toString()
      val nativeAlreadyRegistered =
        nativeExternalSubtitleTracks.value.any { it.externalFilename == uriString }
      // The common URI list is history, not proof that the current renderer has loaded it.
      // A subtitle added in Native still needs sub-add after switching/reloading MPV.
      val alreadyTracked = synchronized(externalSubtitleLock) { _externalSubtitles.contains(uriString) }
      if (nativeActive && alreadyTracked && nativeAlreadyRegistered) {
        android.util.Log.d("PlayerViewModel", "Subtitle already tracked, skipping: $uriString")
        return@withLock
      }

      runCatching {
        val fileName = getFileNameFromUri(uri) ?: "subtitle.srt"

        if (!isValidSubtitleFile(fileName)) {
          return@withLock withContext(Dispatchers.Main) {
            showToast("Invalid subtitle file format")
          }
        }

        // Take persistent URI permission for content:// URIs
        if (uri.scheme == "content") {
          try {
            appContext.contentResolver.takePersistableUriPermission(
              uri,
              Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
          } catch (e: SecurityException) {
            // Permission already granted, not available, or not needed (e.g. from tree).
            android.util.Log.i(
              "PlayerViewModel",
              "Persistent permission not taken for $uri (may already have it via tree)",
            )
          }
        }

        val mpvPath = uri.resolveUri(appContext) ?: uri.toString()
        val mode = if (select) "select" else "auto"

        if (nativeActive) {
          withPendingExternalSubtitleUpdate {
            val attached = withContext(Dispatchers.Main) { hostOrNull?.nativeAddSubtitle(uri, select) == true }
            if (!attached) throw Exception("Native subtitle renderer is not ready")
            synchronized(externalSubtitleLock) {
              if (!_externalSubtitles.contains(uriString)) {
                _externalSubtitles.add(uriString)
                externalSubtitleRevision++
              }
            }
            registerNativeExternalSubtitle(uri, fileName, select)
          }
          if (!silent) {
            withContext(Dispatchers.Main) { showToast("$fileName added") }
          }
          return@withLock
        }

        // Check if MPV already auto-loaded this subtitle (prevents duplication)
        val existingTrack = allTracks.value.find { it.type == "sub" && it.externalFilename == mpvPath }
        if (existingTrack != null && !forceMpvReload) {
          android.util.Log.d("PlayerViewModel", "Subtitle already loaded by MPV, skipping sub-add: $mpvPath")
          withPendingExternalSubtitleUpdate {
            if (select) {
              withContext(Dispatchers.Main) {
                runCatching { PlaybackSession.setPropertyInt("sid", existingTrack.id) }
              }
            }
            // Still track it in _externalSubtitles and mpvPathToUriMap if missing
            synchronized(externalSubtitleLock) {
              var changed = false
              if (mpvPathToUriMap[mpvPath] != uriString) {
                mpvPathToUriMap[mpvPath] = uriString
                changed = true
              }
              if (!_externalSubtitles.contains(uriString)) {
                _externalSubtitles.add(uriString)
                changed = true
              }
              if (changed) {
                externalSubtitleRevision++
              }
            }
          }
          return@withLock
        }

        withPendingExternalSubtitleUpdate {
          // Store mapping for reliable physical deletion later; roll back if sub-add fails.
          val previousMappedUri =
            synchronized(externalSubtitleLock) {
              val previous = mpvPathToUriMap.put(mpvPath, uriString)
              externalSubtitleRevision++
              previous
            }

          try {
            withContext(Dispatchers.Main) {
              PlaybackSession.command("sub-add", mpvPath, mode)
            }
          } catch (error: Throwable) {
            synchronized(externalSubtitleLock) {
              if (previousMappedUri != null) {
                mpvPathToUriMap[mpvPath] = previousMappedUri
              } else {
                mpvPathToUriMap.remove(mpvPath)
              }
              externalSubtitleRevision++
            }
            throw error
          }

          // Track external subtitle URI for persistence
          synchronized(externalSubtitleLock) {
            if (!_externalSubtitles.contains(uriString)) {
              _externalSubtitles.add(uriString)
              externalSubtitleRevision++
            }
          }
        }

        val displayName = fileName.take(30).let { if (fileName.length > 30) "$it..." else it }
        if (!silent) {
          withContext(Dispatchers.Main) {
            showToast("$displayName added")
          }
        }
      }.onFailure { error ->
        android.util.Log.e(
          "PlayerViewModel",
          "Failed to load subtitle uri=$uri native=$nativeActive",
          error,
        )
        if (!silent) {
          withContext(Dispatchers.Main) {
            showToast("Failed to load subtitle: ${error.message ?: "unknown error"}")
          }
        }
      }
    }
  }

  private var translationJob: Job? = null

  /** Bumped per translation start: a superseded run must not write progress or clear state. */
  private val translationRun = java.util.concurrent.atomic.AtomicInteger(0)

  private fun translationMatchesOriginal(original: String, translated: String, target: String): Boolean {
    fun normalized(value: String) = value.trim().split(Regex("\\s+")).joinToString(" ")
    if (normalized(original).equals(normalized(translated), ignoreCase = true)) return true
    val language = target.trim().lowercase().substringBefore('-').substringBefore('_')
    return language in setOf("ar", "ara") && original.any { it in '\u0600'..'\u06ff' }
  }

  fun clearEmbeddedSubtitleTranslationCue(native: Boolean = false) {
    embeddedTranslationRequestId += 1L
    embeddedCueTranslationJob?.cancel()
    embeddedCueTranslationJob = null
    lastEmbeddedCue = ""
    _embeddedTranslatedSubtitle.value = null

    // A blank cue is emitted while changing tracks and while seeking. When translation
    // is enabled, keep text subtitles hidden during that gap; the next non-empty cue
    // below starts a fresh request. Restoring visibility here causes the original cue
    // to flash/show while the translated overlay is empty.
    if (aiPreferences.playerSubtitleTranslationEnabled.get()) {
      if (native) {
        nativeSubtitleVisibilityListener?.invoke(true)
      } else {
        PlaybackSession.setPropertyBoolean("sub-visibility", false)
      }
      nativeSubtitleHiddenForTranslation = true
    } else {
      if (native) nativeSubtitleVisibilityListener?.invoke(false)
      else PlaybackSession.setPropertyBoolean("sub-visibility", true)
      nativeSubtitleHiddenForTranslation = false
    }
  }

  fun resetEmbeddedSubtitleTranslation() {
    embeddedTranslationRequestId += 1L
    embeddedTranslationBackoffUntil = 0L
    embeddedCueTranslationJob?.cancel()
    embeddedCueTranslationJob = null
    lastEmbeddedCue = ""
    _translationStatus.value = ""
    _embeddedTranslatedSubtitle.value = null
    // Always restore both subtitle renderers. The hidden flag can be false when the
    // translation request is cancelled before its result arrives, but either renderer may
    // already have been hidden by the translation handoff.
    PlaybackSession.setPropertyBoolean("sub-visibility", true)
    nativeSubtitleVisibilityListener?.invoke(false)
    nativeSubtitleHiddenForTranslation = false
  }

  /** Whole-track translation failed (e.g. image-based subtitles): let per-cue translation take over. */
  fun enableEmbeddedCueTranslationFallback() {
    embeddedTranslationBackoffUntil = 0L
    lastEmbeddedCue = ""
  }

  fun translateEmbeddedSubtitleCue(rawCue: String, native: Boolean = false) {
    val cue = rawCue.trim()
    if (cue.isBlank()) {
      if (aiPreferences.playerSubtitleTranslationEnabled.get()) clearEmbeddedSubtitleTranslationCue(native)
      else resetEmbeddedSubtitleTranslation()
      return
    }
    if (cue == lastEmbeddedCue || !aiPreferences.playerSubtitleTranslationEnabled.get()) return
    val target =
      (aiPreferences.embeddedSubtitleTargetLanguage.get().trim().takeIf { it.isNotBlank() }
        ?: aiPreferences.autoTranslateLanguages.get().split(",").firstOrNull { it.isNotBlank() }?.trim())
        ?: java.util.Locale.getDefault().language.ifBlank { "en" }
    lastEmbeddedCue = cue
    // Keep the previous translated line on screen while the new cue translates.
    // Nulling it here left a blank gap for the full network round trip on every
    // cue, which read as "translation became slow" (worst with override-ass,
    // where the hidden original is not even visible as a fallback).
    if (android.os.SystemClock.elapsedRealtime() < embeddedTranslationBackoffUntil) {
      // A recent failure (bad key, quota, offline): keep the original cue visible.
      return
    }
    // Suppress the original text cue immediately. This prevents the embedded subtitle
    // from appearing while the translation request is in flight; image-based subtitles
    // never enter this method and therefore retain their existing rendering behavior.
    if (native) {
      nativeSubtitleVisibilityListener?.invoke(true)
    } else {
      PlaybackSession.setPropertyBoolean("sub-visibility", false)
    }
    nativeSubtitleHiddenForTranslation = true
    val requestId = ++embeddedTranslationRequestId
    // A superseded cue's request is discarded by requestId anyway; cancel it so it stops using
    // a worker and the network instead of running on in the background.
    embeddedCueTranslationJob?.cancel()
    embeddedCueTranslationJob = viewModelScope.launch(Dispatchers.IO) {
      _translationStatus.value = "Translating embedded subtitle…"
      // Each provider uses its own endpoint/key; only an unconfigured OpenAI-compatible option
      // borrows the AI assistant provider. Nothing silently falls back to free Google.
      val result =
        if (!embeddedSubtitleTranslator.usesAssistantFallback()) {
          embeddedSubtitleTranslator.translate(cue, target)
        } else {
          aiService.generateWithAi(
            cue,
            app.infinity.mpvz.repository.ai.AiTask.TRANSLATE,
            "Translate only into $target. Return only the translated subtitle text; preserve line breaks and do not add commentary.",
          )
        }
      result.onSuccess { translated ->
        withContext(Dispatchers.Main.immediate) {
          if (requestId == embeddedTranslationRequestId && cue == lastEmbeddedCue) {
            val cleanedTranslation = translated.trim().takeIf { it.isNotBlank() }
            if (cleanedTranslation != null && !translationMatchesOriginal(cue, cleanedTranslation, target)) {
              if (native && !nativeSubtitleHiddenForTranslation) {
                nativeSubtitleVisibilityListener?.invoke(true)
                nativeSubtitleHiddenForTranslation = true
              }
              if (!native && !nativeSubtitleHiddenForTranslation) {
                PlaybackSession.setPropertyBoolean("sub-visibility", false)
                nativeSubtitleHiddenForTranslation = true
              }
              _embeddedTranslatedSubtitle.value = cleanedTranslation
            } else {
              // Keep the native subtitle visible when it is already in the requested language.
              // This preserves the original font, outline, position, and line layout exactly.
              _embeddedTranslatedSubtitle.value = null
              if (native && nativeSubtitleHiddenForTranslation) {
                nativeSubtitleVisibilityListener?.invoke(false)
                nativeSubtitleHiddenForTranslation = false
              }
              if (!native && nativeSubtitleHiddenForTranslation) {
                PlaybackSession.setPropertyBoolean("sub-visibility", true)
                nativeSubtitleHiddenForTranslation = false
              }
            }
          }
          if (requestId == embeddedTranslationRequestId) _translationStatus.value = ""
        }
      }.onFailure { failure ->
        // A cancelled request (player closed, cue replaced) is not a provider failure: no
        // backoff, toast or subtitle restore, and nothing may outlive viewModelScope.
        if (failure is kotlin.coroutines.cancellation.CancellationException) throw failure
        if (requestId == embeddedTranslationRequestId) {
          withContext(Dispatchers.Main.immediate) {
            _embeddedTranslatedSubtitle.value = null
            // Never leave the viewer without subtitles: restore the original cue.
            if (native) nativeSubtitleVisibilityListener?.invoke(false)
            else PlaybackSession.setPropertyBoolean("sub-visibility", true)
            nativeSubtitleHiddenForTranslation = false
            embeddedTranslationBackoffUntil =
              android.os.SystemClock.elapsedRealtime() +
              app.infinity.mpvz.repository.ai.SubtitleTranslationFailurePolicy.BACKOFF_MS
            val message = app.infinity.mpvz.repository.ai.SubtitleTranslationFailurePolicy.statusMessage(failure)
            _translationStatus.value = message
            // Embedded cues have no status row; a toast (at most once per backoff) shows why.
            showToast(message)
            viewModelScope.launch {
              delay(app.infinity.mpvz.repository.ai.SubtitleTranslationFailurePolicy.STATUS_VISIBLE_MS)
              if (_translationStatus.value == message) _translationStatus.value = ""
            }
          }
        }
      }
    }
  }

  fun translateSubtitle(
    track: TrackNode,
    targetLanguage: String,
  ) {
    val externalPath = track.externalFilename ?: return
    val uriString = originalSubtitleUriForMpvPath(externalPath) ?: externalPath

    // Convert file path to proper URI if needed
    val uri =
      if (uriString.startsWith("/")) {
        File(uriString).toUri()
      } else {
        Uri.parse(uriString)
      }

    translationJob?.cancel()
    val run = translationRun.incrementAndGet()
    translationJob =
      viewModelScope.launch(Dispatchers.IO) {
        _isTranslatingSub.value = true
        _translatingTrackId.value = track.id
        _translatingTrackName.value =
          getFileNameFromUri(uri)?.let { it.substringBeforeLast(".") }?.lowercase() ?: "subtitle"
        _translationProgress.value = 0f
        _translationStatus.value = "Preparing translation"

        try {
          val content =
            appContext.contentResolver.openInputStream(uri)?.use {
              it.readBytes().decodeToString()
            } ?: throw Exception("Could not read subtitle file")

          val originalFileName = getFileNameFromUri(uri) ?: "subtitle.srt"
          val extension = originalFileName.substringAfterLast('.', "srt")

          val result =
            aiService.translateSubtitle(content, targetLanguage, extension) { progress ->
              if (run == translationRun.get()) {
                _translationProgress.value = progress.progress
                _translationStatus.value =
                  buildString {
                    append(if (progress.isResuming) "Resuming" else "Translating")
                    append(" ${progress.completedChunks}/${progress.totalChunks}")
                  }
              }
            }

          result
            .onSuccess { translatedContent ->
              val baseName = originalFileName.substringBeforeLast(".").ifBlank { "subtitle" }
              val sanitizedLang = targetLanguage.replace(" ", "_").ifBlank { "translated" }
              val newFileName = "$baseName.$sanitizedLang.AI.$extension"

              val savedUri =
                saveTranslatedSubtitle(uri, newFileName, extension, targetLanguage, translatedContent)
                  ?: throw Exception("Could not save translated subtitle")

              withContext(Dispatchers.Main) {
                addSubtitle(savedUri, select = true)
                // A freshly added track renders with mpv's default scale; re-apply the
                // user's pinch zoom so translated subs match the original sizing.
                val savedScale = subtitlesPreferences.subScale.get()
                if (savedScale != 1f) setSubtitleScale(savedScale)
                showToast("Translation complete: $newFileName")
              }
            }.onFailure { error ->
              withContext(Dispatchers.Main) {
                showToast(appContext.getString(R.string.toast_translation_failed, error.message))
              }
            }
        } catch (e: Exception) {
          withContext(Dispatchers.Main) {
            showToast("Error: ${e.message}")
          }
        } finally {
          // A newer run owns the state now: clearing here would blank its progress.
          if (run == translationRun.get()) {
            _isTranslatingSub.value = false
            _translatingTrackId.value = null
            _translatingTrackName.value = ""
            _translationProgress.value = 0f
            _translationStatus.value = ""
            translationJob = null
          }
        }
      }
  }

  /**
   * Whole-track translation for embedded subtitles: the track is
   * extracted with the bundled ffmpeg, then translated as a whole file (deduped,
   * cached, concurrent) and loaded as a new subtitle track.
   */
  fun translateEmbeddedSubtitleWholeTrack(
    track: TrackNode,
    targetLanguage: String,
  ) {
    val ffIndex = track.ffIndex?.toInt()
    if (ffIndex == null || ffIndex < 0) {
      showToast(appContext.getString(R.string.toast_could_not_locate_track_in_file))
      return
    }
    val media = hostOrNull?.currentMediaLookupHint()?.takeIf { it.isNotBlank() }?.let { resolveLocalMediaPath(it) }
    if (media == null) {
      showToast(appContext.getString(R.string.toast_could_not_find_current_video_file))
      return
    }

    translationJob?.cancel()
    val run = translationRun.incrementAndGet()
    translationJob =
      viewModelScope.launch(Dispatchers.IO) {
        _isTranslatingSub.value = true
        _translatingTrackId.value = track.id
        _translatingTrackName.value = track.title ?: "embedded"
        _translationProgress.value = 0f
        _translationStatus.value = "Extracting subtitles"

        try {
          val result =
            subtitleTranslator.translateTrack(
              media,
              ffIndex,
              targetLanguage,
              subtitlesPreferences.font.get().ifBlank { null },
              onProgress = { if (run == translationRun.get()) _translationProgress.value = it },
            ) { stage ->
              if (run == translationRun.get()) _translationStatus.value = stage
            }

          result
            .onSuccess { translatedFile ->
              _translationStatus.value = "Loading translated track"
              withContext(Dispatchers.Main) {
                addSubtitle(translatedFile.toUri(), select = true)
                val savedScale = subtitlesPreferences.subScale.get()
                if (savedScale != 1f) setSubtitleScale(savedScale)
                showToast("Translation complete")
              }
            }.onFailure { error ->
              withContext(Dispatchers.Main) {
                // Whole-track extraction can fail for image-based formats (PGS/DVB bitmaps)
                // that ffmpeg cannot convert: fall back to cue-level translation of the text
                // the engine surfaces, on both engines, instead of only toasting the error.
                enableEmbeddedCueTranslationFallback()
                showToast(appContext.getString(R.string.toast_translation_cue_fallback, error.message ?: ""))
              }
            }
        } catch (e: Exception) {
          withContext(Dispatchers.Main) {
            showToast("Error: ${e.message}")
          }
        } finally {
          if (run == translationRun.get()) {
            withContext(Dispatchers.Main) {
              _isTranslatingSub.value = false
              _translatingTrackId.value = null
              _translatingTrackName.value = ""
              _translationProgress.value = 0f
              _translationStatus.value = ""
            }
            translationJob = null
          }
        }
      }
  }

  fun cancelTranslation() {
    translationRun.incrementAndGet()
    translationJob?.cancel()
    translationJob = null
    _isTranslatingSub.value = false
    _translatingTrackId.value = null
    _translatingTrackName.value = ""
    _translationProgress.value = 0f
    _translationStatus.value = ""
    val cacheDir = java.io.File(appContext.filesDir, "ai_translation_cache")
    if (cacheDir.exists()) {
      cacheDir.listFiles()?.forEach { it.delete() }
      cacheDir.delete()
    }
    showToast("Translation cancelled")
  }

  fun generateSubtitles(
    language: String,
    outputFormat: String = "srt",
  ) {
    val videoUri = currentVideoUriForSubtitleGeneration()
    if (videoUri == null) {
      showToast("Could not find current video path")
      return
    }

    val actualLanguage = if (language.isBlank()) aiPreferences.sttLanguage.get().ifBlank { "en" } else language
    val actualFormat = if (outputFormat.isBlank()) aiPreferences.subtitleGenerationOutputFormat.get() else outputFormat

    viewModelScope.launch(Dispatchers.IO) {
      _isGeneratingSubtitles.value = true
      _subtitleGenerationProgress.value = 0f
      _subtitleGenerationStatus.value = "Preparing audio"

      try {
        val result =
          subtitleGenerationService.generateSubtitles(
            videoUri = videoUri,
            language = actualLanguage,
            outputFormat = actualFormat,
          ) { progress ->
            _subtitleGenerationProgress.value = progress.progress
            _subtitleGenerationStatus.value = progress.stage
          }

        result
          .onSuccess { generated ->
            val baseName = currentMediaTitle.substringBeforeLast(".").ifBlank { "video" }
            val sanitizedLang = actualLanguage.replace(" ", "_")
            val newFileName = "$baseName.$sanitizedLang.AI.${generated.extension}"
            val savedUri =
              saveTranslatedSubtitle(videoUri, newFileName, generated.extension, sanitizedLang, generated.content)
                ?: throw Exception("Could not save generated subtitles")
            withContext(Dispatchers.Main) {
              addSubtitle(savedUri, select = true)
              showToast("Generated subtitles: $newFileName")
            }
          }.onFailure { error ->
            withContext(Dispatchers.Main) {
              showToast("Subtitle generation failed: ${error.message}")
            }
          }
      } catch (e: Exception) {
        withContext(Dispatchers.Main) {
          showToast("Subtitle generation error: ${e.message}")
        }
      } finally {
        _isGeneratingSubtitles.value = false
        _subtitleGenerationProgress.value = 0f
        _subtitleGenerationStatus.value = ""
      }
    }
  }

  private fun currentVideoUriForSubtitleGeneration(): Uri? {
    val media = hostOrNull?.currentMediaLookupHint()?.takeIf { it.isNotBlank() } ?: return null
    return if (media.startsWith("/")) File(media).toUri() else Uri.parse(media)
  }

  private fun resolveLocalMediaPath(media: String): String? {
    if (media.startsWith("/")) return media
    val uri = runCatching { Uri.parse(media) }.getOrNull() ?: return null
    if (uri.scheme != "content") return null
    return runCatching {
      appContext.contentResolver
        .query(uri, arrayOf(android.provider.MediaStore.MediaColumns.DATA), null, null, null)
        ?.use { cursor ->
          val column = cursor.getColumnIndexOrThrow(android.provider.MediaStore.MediaColumns.DATA)
          cursor.moveToFirst()
          val path = cursor.getString(column)
          if (path != null && File(path).exists()) path else null
        }
    }.getOrNull()
  }

  fun startRealtimeSubtitles(language: String) {
    val videoUri = currentVideoUriForSubtitleGeneration()
    if (videoUri == null) {
      showToast("Could not find current video path")
      return
    }
    val videoDurationMs = (_preciseDuration.value * 1000f).toLong()
    if (videoDurationMs <= 0) {
      showToast("Video duration unknown")
      return
    }

    realtimeSrtFile = java.io.File.createTempFile("realtime_subs_", ".srt", appContext.cacheDir)

    _isRealtimeSubsActive.value = true
    _realtimeSubsLanguage.value = language
    _realtimeSubsProgress.value = 0f

    realtimeSubtitleService.start(
      videoUri = videoUri,
      videoDurationMs = videoDurationMs,
      language = language,
      scope = viewModelScope,
      onProgress = { progress ->
        _realtimeSubsProgress.value = progress.chunkIndex.toFloat() / progress.totalChunks.coerceAtLeast(1)
        _translationStatus.value = "Chunk ${progress.chunkIndex + 1}/${progress.totalChunks}"
      },
      onNewContent = { srtContent ->
        realtimeSrtFile?.writeText(srtContent)
        val srtPath = realtimeSrtFile?.absolutePath ?: return@start
        viewModelScope.launch(Dispatchers.Main) {
          if (realtimeSrtFileAdded) {
            PlaybackSession.command("sub-reload", srtPath)
          } else {
            PlaybackSession.command("sub-add", srtPath, "select")
            realtimeSrtFileAdded = true
          }
        }
      },
      onComplete = {
        _isRealtimeSubsActive.value = false
        _realtimeSubsLanguage.value = ""
        _realtimeSubsProgress.value = 0f
        _translationStatus.value = ""
        realtimeSrtFile = null
        showToast("Real-time subtitles complete")
      },
      onError = { error ->
        _isRealtimeSubsActive.value = false
        _realtimeSubsLanguage.value = ""
        _realtimeSubsProgress.value = 0f
        _translationStatus.value = ""
        showToast("Real-time subtitles error: $error")
      },
    )
  }

  fun stopRealtimeSubtitles(showToastMessage: Boolean = true) {
    val wasActive = _isRealtimeSubsActive.value
    realtimeSubtitleService.stop()
    _isRealtimeSubsActive.value = false
    _realtimeSubsLanguage.value = ""
    _realtimeSubsProgress.value = 0f
    _translationStatus.value = ""
    realtimeSrtFile?.delete()
    realtimeSrtFile = null
    realtimeSrtFileAdded = false
    if (showToastMessage && wasActive) {
      showToast("Real-time subtitles stopped")
    }
  }

  private var realtimeSrtFileAdded = false

  private fun saveTranslatedSubtitle(
    originalUri: Uri,
    newFileName: String,
    extension: String,
    targetLanguage: String,
    translatedContent: String,
  ): Uri? {
    if (originalUri.scheme == "file") {
      val parent = originalUri.path?.let { File(it).parentFile }
      if (parent?.exists() == true) {
        val saved = File(parent, newFileName).also { it.writeText(translatedContent) }.toUri()
        // Clean up common buggy patterns: .AI.ext, lang.AI.ext, ..AI.ext
        listOf(
          ".AI.$extension",
          "$targetLanguage.AI.$extension",
          "..AI.$extension",
        ).filter { it.isNotBlank() }.forEach { pattern ->
          val buggy = File(parent, pattern)
          if (buggy.exists() && buggy.name != newFileName) buggy.delete()
        }
        return saved
      }
    }

    if (originalUri.scheme == "content") {
      val sourceDocument = DocumentFile.fromSingleUri(appContext, originalUri)
      val parentDocument = sourceDocument?.parentFile
      if (parentDocument?.canWrite() == true) {
        val mimeType =
          MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            ?: "text/plain"
        val targetDocument =
          parentDocument.findFile(newFileName)
            ?: parentDocument.createFile(mimeType, newFileName)

        if (targetDocument != null) {
          appContext.contentResolver.openOutputStream(targetDocument.uri)?.use { output ->
            output.write(translatedContent.toByteArray())
          }
          // Clean up common buggy patterns
          listOf(
            ".AI.$extension",
            "$targetLanguage.AI.$extension",
            "..AI.$extension",
          ).filter { it.isNotBlank() }.forEach { pattern ->
            parentDocument.findFile(pattern)?.let { buggy ->
              if (buggy.uri != targetDocument.uri) buggy.delete()
            }
          }
          return targetDocument.uri
        }
      }
    }

    val fallbackDir = appContext.getExternalFilesDir(null) ?: appContext.filesDir
    val backupFile =
      File(File(fallbackDir, "Subtitles"), newFileName).apply {
        parentFile?.mkdirs()
      }
    backupFile.writeText(translatedContent)
    // Clean up common buggy patterns in fallback dir
    val backupParent = backupFile.parentFile
    if (backupParent != null) {
      listOf(".AI.$extension", "$targetLanguage.AI.$extension", "..AI.$extension").filter { it.isNotBlank() }.forEach { pattern ->
        val buggy = File(backupParent, pattern)
        if (buggy.exists() && buggy.name != newFileName) buggy.delete()
      }
    }
    return backupFile.toUri()
  }

  private fun scanLocalSubtitles(mediaTitle: String) {
    viewModelScope.launch(Dispatchers.IO) {
      val saveFolderUri = subtitlesPreferences.subtitleSaveFolder.get()
      if (saveFolderUri.isBlank()) return@launch

      var addedCount = 0
      try {
        val sanitizedTitle = MediaInfoParser.parse(mediaTitle).title
        val fullTitle = mediaTitle.substringBeforeLast(".")
        val matchName = mediaTitle
        val checksumTitle = ChecksumUtils.getCRC32(mediaTitle)
        val parentDirs = resolveSubtitleLookupDirectories(appContext, saveFolderUri)
        if (parentDirs.isEmpty()) return@launch

        fun videoNamesIn(files: Array<DocumentFile>): List<String> = buildList {
          files.forEach { file ->
            val name = file.name
            if (
              file.isFile &&
                name != null &&
                FileTypeUtils.VIDEO_EXTENSIONS.contains(name.substringAfterLast('.', "").lowercase())
            ) {
              add(name)
            }
          }
        }

        fun playingVideoName(files: Array<DocumentFile>): String {
          val names = videoNamesIn(files)
          val titleBase = EpisodeFilenameParser.withoutExtension(matchName)
          return names.firstOrNull { name ->
            name.equals(matchName, ignoreCase = true) ||
              EpisodeFilenameParser.withoutExtension(name).equals(titleBase, ignoreCase = true)
          } ?: matchName
        }

        fun folderVideoNames(files: Array<DocumentFile>): List<String> {
          val names = videoNamesIn(files)
          val playing = playingVideoName(files)
          return if (names.any { it.equals(playing, ignoreCase = true) }) names else names + playing
        }

        // Scan potential folder names for compatibility: checksum, full, and sanitized
        // Use seenUris so the same file found via multiple folder name variants isn't double-added
        val seenUris = mutableSetOf<String>()
        parentDirs.forEach { parentDir ->
          // Downsub-style downloads are commonly saved directly in the selected folder, rather
          // than in the per-video lookup folder. This shared root can hold subtitles for many
          // videos, so only exact base-name matches are safe here.
          val parentFiles = parentDir.listFiles()
          val parentVideoName = playingVideoName(parentFiles)
          parentFiles.forEach { file ->
            val uriStr = file.uri.toString()
            if (
              file.isFile &&
                isValidSubtitleFile(file.name ?: "") &&
                SubtitleFilenameMatcher.matchesStrict(
                  file.name ?: "",
                  parentVideoName,
                ) &&
                seenUris.add(uriStr)
            ) {
              addSubtitle(file.uri, select = false, silent = true)
              addedCount++
            }
          }
          listOf(checksumTitle, fullTitle, sanitizedTitle).distinct().forEach { folderName ->
            val movieDir = parentDir.findFile(folderName) ?: return@forEach
            if (movieDir.isDirectory) {
              val movieFiles = movieDir.listFiles()
              val movieVideoName = playingVideoName(movieFiles)
              val movieVideoNames = folderVideoNames(movieFiles)
              movieFiles.forEach { file ->
                val uriStr = file.uri.toString()
                if (
                  file.isFile &&
                    isValidSubtitleFile(file.name ?: "") &&
                    SubtitleFilenameMatcher.matchesInFolder(
                      file.name ?: "",
                      movieVideoName,
                      movieVideoNames,
                    ) &&
                    seenUris.add(uriStr)
                ) {
                  // Don't auto-select during scan, just make available.
                  addSubtitle(file.uri, select = false, silent = true)
                  addedCount++
                }
              }
            }
          }
        }
      } catch (e: Exception) {
        android.util.Log.e("PlayerViewModel", "Error scanning local subtitles: ${e.message}", e)
      }

      // Auto-select the first external subtitle if the video has no embedded subtitle track active
      if (addedCount > 0) {
        // Give MPV time to register the sub-add commands
        kotlinx.coroutines.delay(300)
        withContext(Dispatchers.Main) {
          val activeSid = getTrackSelectionId("sid")
          if (activeSid == 0) {
            val firstExternal = subtitleTracks.value.firstOrNull { it.external == true }
            if (firstExternal != null) {
              runCatching { setTrackSelectionId("sid", firstExternal.id) }
            }
          }
        }
      }
    }
  }

  fun setMediaTitle(mediaTitle: String) {
    if (currentMediaTitle != mediaTitle) {
      currentMediaTitle = mediaTitle
      lastAutoSelectedMediaTitle = null
      introLookupJob?.cancel()
      pendingIntroLookupTitle = null
      videoHashJob?.cancel()
      // Clear external subtitles when media changes
      synchronized(externalSubtitleLock) {
        if (_externalSubtitles.isNotEmpty() || mpvPathToUriMap.isNotEmpty()) {
          _externalSubtitles.clear()
          mpvPathToUriMap.clear()
          externalSubtitleRevision++
        }
      }
      nativeExternalSubtitleTracks.value = emptyList()
      // Reset subtitle hash when media changes.
      _videoHash.value = null
      scanLocalSubtitles(mediaTitle)
      syncplayManager.updateFileInfo(currentSyncplayFileInfo())

      skippedSegments.clear()
      nativeChapters.value = emptyList()
      chapterDerivedSegments = emptyList()
      introDbSegments = emptyList()
      resetExtraSkipLookup()
      _skipSegments.value = emptyList()
      skipSegmentsSnapshot = emptyList()
      _currentSkippableSegment.value = null
      _showSkipChipAuto.value = false
      _introDbStatus.value =
        if (playerPreferences.enableIntroDb.get()) {
          IntroDbStatus()
        } else {
          IntroDbStatus(
            state = IntroDbStatusState.DISABLED,
            message = "Online skip markers are disabled",
          )
        }
      lookupIntroSegments(mediaTitle)
      lookupExtraSkipSegments()
      refreshChapterDerivedSegments(chapters.value)

      // Reset Video Pan
      if (_videoPanX.value != 0f || _videoPanY.value != 0f) {
        _videoPanX.value = 0f
        _videoPanY.value = 0f
        runCatching {
          PlaybackSession.setPropertyDouble("video-pan-x", 0.0)
          PlaybackSession.setPropertyDouble("video-pan-y", 0.0)
        }
      }
      // ---------------------------------------------------
    }
  }

  private fun maybeAutoSkipIntro(positionSeconds: Double) {
    val activeSegment =
      skipSegmentsSnapshot.firstOrNull { segment ->
        positionSeconds >= segment.startSeconds &&
          positionSeconds < segment.endSeconds &&
          segment !in skippedSegments
      }

    // Keep the pill available for the whole segment when controls are hidden; the 10 s window
    // previously hid it for anyone who joined the intro a little late or missed the first seconds.
    val showChip = activeSegment != null
    if (_currentSkippableSegment.value != activeSegment) {
      _currentSkippableSegment.value = activeSegment
    }
    if (_showSkipChipAuto.value != showChip) {
      _showSkipChipAuto.value = showChip
    }

    val attachedHost = hostOrNull
    val isPaused =
      if (attachedHost?.isNativeEngineActive() == true) {
        // MPV's "pause" property can stay stale (often true) while Native Media3 is playing,
        // which blocked auto-skip entirely in Native playback.
        !attachedHost.isNativePlaying()
      } else {
        paused == true
      }
    if (isPaused || activeSegment == null) return
    val autoSkipEnabled =
      when (activeSegment.type) {
        SkipSegmentType.INTRO -> playerPreferences.autoSkipIntro.get()
        SkipSegmentType.RECAP -> playerPreferences.autoSkipIntro.get()
        SkipSegmentType.OUTRO -> playerPreferences.autoSkipOutro.get()
        SkipSegmentType.CREDITS -> playerPreferences.autoSkipOutro.get()
        SkipSegmentType.PREVIEW -> playerPreferences.autoSkipOutro.get()
        SkipSegmentType.SPONSOR -> playerPreferences.autoSkipIntro.get()
      }
    if (!autoSkipEnabled) return

    skippedSegments += activeSegment
    _showSkipChipAuto.value = false
    seekPastSkipSegment(activeSegment, auto = true)
  }

  fun skipActiveSegment() {
    val segment = _currentSkippableSegment.value ?: return
    skippedSegments += segment
    _showSkipChipAuto.value = false
    seekPastSkipSegment(segment, auto = false)
  }

  private fun seekPastSkipSegment(
    segment: SkipSegment,
    auto: Boolean,
  ) {
    val seekTarget = SkipMarkerResolver.seekTarget(segment, currentDurationSeconds())
    val attachedHost = hostOrNull
    if (attachedHost?.isNativeEngineActive() == true) {
      // Skip markers were previously always written to MPV's time-pos. When Native Media3 was
      // active that changed an inactive renderer, so the chip appeared but playback did not move.
      // Native seek touches ExoPlayer, which enforces the application (main) thread; the polling
      // tick that drives auto-skip runs on Dispatchers.Default, so hop to main here.
      val targetMs = (seekTarget * 1000.0).toLong().coerceAtLeast(0L)
      if (Looper.myLooper() == Looper.getMainLooper()) {
        attachedHost.nativeSeekTo(targetMs)
      } else {
        mainHandler.post { if (attachedHost.isNativeEngineActive()) attachedHost.nativeSeekTo(targetMs) }
      }
    } else {
      PlaybackSession.setPropertyDouble("time-pos", seekTarget)
      syncplayManager.updatePlayerState(
        seekTarget,
        PlaybackSession.getPropertyBoolean("pause") ?: false,
        doSeek = true,
      )
    }
    showToast(if (auto) "${segment.label} (auto)" else segment.label)
  }

  private fun mergeSkipSegments() {
    val durationSec = currentDurationSeconds()
    val extraResolved =
      if (durationSec > 0) {
        extraProviderSegments.mapNotNull { segment ->
          val end = minOf(segment.endSeconds, durationSec)
          if (end > segment.startSeconds) segment.copy(endSeconds = end) else null
        }
      } else {
        extraProviderSegments
      }
    val providerSegments = resolveIntroDbSegments() + extraResolved
    val chapterFallbacks =
      SkipMarkerResolver.preferProviderOverChapters(providerSegments, chapterDerivedSegments)
    val merged = SkipMarkerResolver.merge(providerSegments + chapterFallbacks)
    skipSegmentsSnapshot = merged
    _skipSegments.value = merged
  }

  private fun resetExtraSkipLookup() {
    extraSkipLookupJob?.cancel()
    extraSkipLookupJob = null
    extraSkipLookupAttempted = false
    extraProviderSegments = emptyList()
    apiChapterMarkersAllowed = false
    jellyfinChapters.value = emptyList()
  }

  private fun lookupExtraSkipSegments() {
    if (extraSkipLookupAttempted || extraSkipLookupJob?.isActive == true) return
    val onlineMarkersEnabled = playerPreferences.enableIntroDb.get()
    val expectedGeneration = PlaybackSession.state.value.generation
    val originalUrl = hostOrNull?.currentOriginalSourceUrl()?.takeIf { it.isNotBlank() }
    val playableUrl = hostOrNull?.currentMediaLookupHint()?.takeIf { it.isNotBlank() }
    val videoId = originalUrl?.let(ExtraSkipParsers::youtubeVideoId)?.takeIf { onlineMarkersEnabled }
    val jellyfinUrl =
      listOfNotNull(originalUrl, playableUrl).firstOrNull { ExtraSkipParsers.jellyfinSkipTarget(it) != null }
    if (videoId == null && jellyfinUrl == null) {
      if (!onlineMarkersEnabled) {
        extraSkipLookupJob?.cancel()
        extraProviderSegments = emptyList()
      }
      return
    }
    extraSkipLookupAttempted = true
    extraSkipLookupJob =
      viewModelScope.launch {
        val lookupJob = currentCoroutineContext()[Job] ?: return@launch
        fun ownsLookup(): Boolean =
          extraSkipLookupJob === lookupJob &&
            PlaybackSession.state.value.generation == expectedGeneration
        val jellyfinTarget = jellyfinUrl?.let(ExtraSkipParsers::jellyfinSkipTarget)
        if (jellyfinTarget != null) {
          // Jellyfin item chapters feed the chapter list on both engines, independent of online
          // skip-marker sources. Skip markers derived from this list stay inactive until the
          // provider lookup settles so a chapter heuristic cannot seek past a provider marker.
          val chapterEntries =
            awaitCancellable { skipSourceRepository.fetchJellyfinChapters(jellyfinTarget) }
              .getOrDefault(emptyList())
          if (!ownsLookup()) return@launch
          jellyfinChapters.value =
            chapterEntries.map { (name, startSeconds) ->
              Segment(name.ifBlank { "Chapter" }, startSeconds.toFloat())
            }
        }
        if (!onlineMarkersEnabled) {
          if (jellyfinTarget != null) {
            if (!ownsLookup()) return@launch
            apiChapterMarkersAllowed = true
            refreshChapterDerivedSegments(chapters.value)
          }
          return@launch
        }
        val fetched = buildList {
          if (videoId != null) {
            addAll(awaitCancellable { skipSourceRepository.fetchSponsorBlock(videoId) }.getOrDefault(emptyList()))
          }
          if (jellyfinUrl != null) {
            addAll(
              awaitCancellable { skipSourceRepository.fetchJellyfinIntroSkipper(jellyfinUrl) }
                .getOrDefault(emptyList()),
            )
          }
        }
        if (!ownsLookup()) return@launch
        if (playerPreferences.enableIntroDb.get()) {
          extraProviderSegments = fetched
        }
        if (jellyfinTarget != null) {
          apiChapterMarkersAllowed = true
          refreshChapterDerivedSegments(chapters.value)
        } else {
          mergeSkipSegments()
        }
      }
  }

  private suspend fun <T> awaitCancellable(block: suspend () -> T): Result<T> =
    try {
      Result.success(block())
    } catch (cancellation: CancellationException) {
      throw cancellation
    } catch (error: Exception) {
      Result.failure(error)
    }

  private fun currentDurationSeconds(): Double {
    val mpv = (_preciseDuration.value.takeIf { it > 0f } ?: (duration ?: 0).toFloat()).toDouble()
    return when {
      mpv > 0.0 -> mpv
      activePlaybackEngine.value == PlaybackEngineMode.NATIVE -> nativeDurationMs / 1000.0
      else -> 0.0
    }
  }

  private fun resolveIntroDbSegments(): List<SkipSegment> {
    val durationSec = currentDurationSeconds()
    return SkipMarkerResolver.resolveProviderSegments(
      markers =
        introDbSegments.map { segment ->
          ProviderSkipMarker(
            type = segment.segmentType,
            startSeconds = segment.startSecondsOrNull,
            endSeconds = segment.endSecondsOrNull,
          )
        },
      durationSeconds = durationSec,
      source = introDbSourceKey,
    )
  }

  private fun lookupIntroSegments(mediaTitle: String) {
    if (!playerPreferences.enableIntroDb.get()) {
      pendingIntroLookupTitle = null
      introDbSegments = emptyList()
      mergeSkipSegments()
      return
    }

    val durationSec = currentDurationSeconds()
    if (durationSec <= 0) {
      pendingIntroLookupTitle = mediaTitle
      return
    }

    pendingIntroLookupTitle = null

    val lookupKey = mediaTitle
    val provider = playerPreferences.introSegmentProvider.get()
    val attachedHost = hostOrNull
    val lookupHints = attachedHost?.currentPlayerLookupHints() ?: PlayerLookupHints()
    val lookupRequest =
      IntroDbLookupRequest(
        mediaTitle = mediaTitle,
        canonicalTitle = lookupHints.canonicalTitle,
        lookupHint = attachedHost?.currentMediaLookupHint(),
        imdbId = lookupHints.imdbId,
        tmdbId = lookupHints.tmdbId,
        mediaType = lookupHints.mediaType,
        season = lookupHints.season,
        episode = lookupHints.episode,
        provider = provider,
      )
    val cacheKey = buildIntroMarkerCacheKey(lookupRequest)

    introDbSourceKey = provider.sourceKey
    readIntroMarkerCacheEntry(cacheKey)?.let { cachedEntry ->
      applyIntroMarkerCacheEntry(provider, cachedEntry)
      mergeSkipSegments()
      showProviderStatusFeedback(_introDbStatus.value.message)
      return
    }
    _introDbStatus.value =
      IntroDbStatus(
        state = IntroDbStatusState.LOOKING_UP,
        message = "${provider.displayName}: matching title",
      )

    introLookupJob?.cancel()
    // Child provider coroutines may outlive cancellation while network work unwinds. Keep their
    // closure limited to the repository instead of retaining this ViewModel instance.
    val introRepository = introDbRepository
    introLookupJob =
      viewModelScope.launch {
        val outcome =
          if (provider == IntroSegmentProvider.HYBRID) {
            val providers =
              listOf(
                IntroSegmentProvider.INTRO_DB,
                IntroSegmentProvider.THE_INTRO_DB,
                IntroSegmentProvider.ANI_SKIP,
                IntroSegmentProvider.ANIME_SKIP,
              )
            val receivedOutcomes =
              providers
                .map { lookupProvider ->
                  async(Dispatchers.IO) {
                    try {
                      introRepository.lookupSegments(lookupRequest.copy(provider = lookupProvider))
                    } catch (cancellation: kotlinx.coroutines.CancellationException) {
                      throw cancellation
                    } catch (error: Exception) {
                      IntroDbLookupOutcome.Error(error.message ?: "unknown", lookupProvider)
                    }
                  }
                }.awaitAll()
            val loadedOutcomes = receivedOutcomes.filterIsInstance<IntroDbLookupOutcome.Loaded>()

            if (loadedOutcomes.isNotEmpty()) {
              val primary = loadedOutcomes.first()
              IntroDbLookupOutcome.Loaded(
                imdbId = primary.imdbId,
                segments = loadedOutcomes.flatMap(IntroDbLookupOutcome.Loaded::segments).distinct(),
                source = primary.source,
                provider = IntroSegmentProvider.HYBRID,
              )
            } else {
              val fallbackOutcome =
                receivedOutcomes.firstOrNull { it is IntroDbLookupOutcome.NoSegments }
                  ?: receivedOutcomes.firstOrNull { it is IntroDbLookupOutcome.Unresolved }
                  ?: receivedOutcomes.firstOrNull()

              if (fallbackOutcome != null) {
                when (fallbackOutcome) {
                  is IntroDbLookupOutcome.NoSegments ->
                    IntroDbLookupOutcome.NoSegments(
                      fallbackOutcome.imdbId,
                      fallbackOutcome.source,
                      IntroSegmentProvider.HYBRID,
                    )
                  is IntroDbLookupOutcome.Unresolved ->
                    IntroDbLookupOutcome.Unresolved(
                      fallbackOutcome.title,
                      IntroSegmentProvider.HYBRID,
                    )
                  is IntroDbLookupOutcome.Error ->
                    IntroDbLookupOutcome.Error(
                      fallbackOutcome.reason,
                      IntroSegmentProvider.HYBRID,
                    )
                  else -> fallbackOutcome
                }
              } else {
                IntroDbLookupOutcome.Error("No outcomes", IntroSegmentProvider.HYBRID)
              }
            }
          } else {
            introRepository.lookupSegments(lookupRequest)
          }

        if (currentMediaTitle != lookupKey) return@launch

        applyIntroDbOutcome(outcome)
        cacheIntroDbOutcome(cacheKey, outcome)
        mergeSkipSegments()
        showProviderStatusFeedback(_introDbStatus.value.message)
      }
  }

  private fun showProviderStatusFeedback(message: String) {
    if (message.isBlank() || !playerPreferences.showProviderStatusOverlay.get()) return
    playerUpdate.value = PlayerUpdates.ProviderStatusText(message)
  }

  private fun showProviderStatusToast(message: String) {
    if (message.isBlank() || !playerPreferences.showProviderStatusOverlay.get()) return
    showToast(message)
  }

  private fun checkPendingIntroLookup() {
    val durationSec = currentDurationSeconds()
    if (durationSec <= 0) return
    val pendingTitle = pendingIntroLookupTitle
    if (pendingTitle != null) {
      pendingIntroLookupTitle = null
      lookupIntroSegments(pendingTitle)
    }
    if (!extraSkipLookupAttempted) {
      lookupExtraSkipSegments()
    } else if (extraProviderSegments.isNotEmpty()) {
      mergeSkipSegments()
    }
  }

  private fun buildIntroMarkerCacheKey(request: IntroDbLookupRequest): String =
    buildString {
      append(request.provider.sourceKey)
      append('|')
      append(request.lookupHint.orEmpty())
      append('|')
      append(request.mediaTitle)
      append('|')
      append(request.canonicalTitle.orEmpty())
      append('|')
      append(request.imdbId.orEmpty())
      append('|')
      append(request.tmdbId?.toString().orEmpty())
      append('|')
      append(request.mediaType.orEmpty())
      append('|')
      append(request.season?.toString().orEmpty())
      append('|')
      append(request.episode?.toString().orEmpty())
    }.md5()

  private fun readIntroMarkerCacheEntry(cacheKey: String): IntroMarkerCacheEntry? {
    val prefKey = INTRO_MARKER_CACHE_PREFIX + cacheKey
    val rawValue = introMarkerCachePrefs.getString(prefKey, null) ?: return null
    val entry =
      runCatching { json.decodeFromString<IntroMarkerCacheEntry>(rawValue) }
        .getOrElse {
          introMarkerCachePrefs.edit().remove(prefKey).apply()
          return null
        }

    if ((System.currentTimeMillis() - entry.cachedAtMs) > INTRO_MARKER_CACHE_TTL_MS) {
      introMarkerCachePrefs.edit().remove(prefKey).apply()
      return null
    }

    return entry
  }

  private fun cacheIntroDbOutcome(
    cacheKey: String,
    outcome: IntroDbLookupOutcome,
  ) {
    val cacheEntry =
      when (outcome) {
        is IntroDbLookupOutcome.Loaded ->
          IntroMarkerCacheEntry(
            providerSourceKey = outcome.provider.sourceKey,
            outcomeType = INTRO_MARKER_CACHE_LOADED,
            imdbId = outcome.imdbId,
            message = outcome.message,
            segments = outcome.segments,
          )

        is IntroDbLookupOutcome.NoSegments ->
          IntroMarkerCacheEntry(
            providerSourceKey = outcome.provider.sourceKey,
            outcomeType = INTRO_MARKER_CACHE_NO_SEGMENTS,
            imdbId = outcome.imdbId,
            message = outcome.message,
          )

        is IntroDbLookupOutcome.Unresolved ->
          IntroMarkerCacheEntry(
            providerSourceKey = outcome.provider.sourceKey,
            outcomeType = INTRO_MARKER_CACHE_UNRESOLVED,
            message = outcome.message,
          )

        is IntroDbLookupOutcome.Error -> null
      } ?: return

    introMarkerCachePrefs
      .edit()
      .putString(
        INTRO_MARKER_CACHE_PREFIX + cacheKey,
        json.encodeToString(IntroMarkerCacheEntry.serializer(), cacheEntry),
      ).apply()
    trimIntroMarkerCache()
  }

  private fun trimIntroMarkerCache() {
    val cacheEntries =
      introMarkerCachePrefs.all
        .mapNotNull { (key, value) ->
          if (!key.startsWith(INTRO_MARKER_CACHE_PREFIX) || value !is String) {
            return@mapNotNull null
          }
          val entry =
            runCatching { json.decodeFromString<IntroMarkerCacheEntry>(value) }.getOrNull()
              ?: return@mapNotNull key to null
          key to entry
        }

    if (cacheEntries.size <= INTRO_MARKER_CACHE_MAX_ENTRIES) return

    val keysToRemove =
      cacheEntries
        .sortedBy { (_, entry) -> entry?.cachedAtMs ?: Long.MIN_VALUE }
        .take(cacheEntries.size - INTRO_MARKER_CACHE_MAX_ENTRIES)
        .map { it.first }

    introMarkerCachePrefs
      .edit()
      .apply {
        keysToRemove.forEach(::remove)
      }.apply()
  }

  private fun applyIntroMarkerCacheEntry(
    provider: IntroSegmentProvider,
    entry: IntroMarkerCacheEntry,
  ) {
    introDbSourceKey = entry.providerSourceKey
    when (entry.outcomeType) {
      INTRO_MARKER_CACHE_LOADED -> {
        introDbSegments = entry.segments
        _introDbStatus.value =
          IntroDbStatus(
            state = IntroDbStatusState.LOADED,
            message =
              cacheStatusMessage(
                provider,
                entry.message,
                "loaded ${entry.segments.size} marker${if (entry.segments.size == 1) "" else "s"}",
              ),
            imdbId = entry.imdbId,
            segmentCount = entry.segments.size,
          )
      }

      INTRO_MARKER_CACHE_NO_SEGMENTS -> {
        introDbSegments = emptyList()
        _introDbStatus.value =
          IntroDbStatus(
            state = IntroDbStatusState.NO_SEGMENTS,
            message = cacheStatusMessage(provider, entry.message, "no markers cached"),
            imdbId = entry.imdbId,
          )
      }

      else -> {
        introDbSegments = emptyList()
        _introDbStatus.value =
          IntroDbStatus(
            state = IntroDbStatusState.UNRESOLVED,
            message = cacheStatusMessage(provider, entry.message, "cached title match failed"),
          )
      }
    }
  }

  private fun applyIntroDbOutcome(outcome: IntroDbLookupOutcome) {
    when (outcome) {
      is IntroDbLookupOutcome.Loaded -> {
        introDbSegments = outcome.segments
        introDbSourceKey = outcome.provider.sourceKey
        _introDbStatus.value =
          IntroDbStatus(
            state = IntroDbStatusState.LOADED,
            message = outcome.message,
            imdbId = outcome.imdbId,
            segmentCount = outcome.segments.size,
          )
      }

      is IntroDbLookupOutcome.NoSegments -> {
        introDbSegments = emptyList()
        introDbSourceKey = outcome.provider.sourceKey
        _introDbStatus.value =
          IntroDbStatus(
            state = IntroDbStatusState.NO_SEGMENTS,
            message = outcome.message,
            imdbId = outcome.imdbId,
          )
      }

      is IntroDbLookupOutcome.Unresolved -> {
        introDbSegments = emptyList()
        introDbSourceKey = outcome.provider.sourceKey
        _introDbStatus.value =
          IntroDbStatus(
            state = IntroDbStatusState.UNRESOLVED,
            message = outcome.message,
          )
      }

      is IntroDbLookupOutcome.Error -> {
        introDbSegments = emptyList()
        introDbSourceKey = outcome.provider.sourceKey
        _introDbStatus.value =
          IntroDbStatus(
            state = IntroDbStatusState.ERROR,
            message = outcome.message,
          )
      }
    }
  }

  private fun cacheStatusMessage(
    provider: IntroSegmentProvider,
    message: String,
    fallback: String,
  ): String {
    val sourceMessage = message.ifBlank { "${provider.displayName}: $fallback" }
    return if (sourceMessage.contains("(cached)")) sourceMessage else "$sourceMessage (cached)"
  }

  private fun refreshChapterDerivedSegments(chapters: List<dev.vivvvek.seeker.Segment>) {
    if (!playerPreferences.detectIntroOutroFromChapters.get()) {
      chapterDerivedSegments = emptyList()
      mergeSkipSegments()
      return
    }
    val durationSec = currentDurationSeconds()
    val embeddedChapters =
      when (activePlaybackEngine.value) {
        PlaybackEngineMode.NATIVE -> nativeChapters.value
        else -> mpvChapters.value
      }
    fun List<dev.vivvvek.seeker.Segment>.toMarkers(): List<ChapterSkipMarker> =
      map { ChapterSkipMarker(it.name, it.start.toDouble()) }
    val chapterSources =
      SkipMarkerResolver.selectChapterSources(
        embeddedChapters = embeddedChapters.toMarkers(),
        displayedChapters = chapters.toMarkers(),
        apiChapters = jellyfinChapters.value.toMarkers(),
        apiMarkersAllowed = apiChapterMarkersAllowed,
      )
    if (durationSec <= 0.0 || chapterSources.isEmpty()) {
      chapterDerivedSegments = emptyList()
      mergeSkipSegments()
      return
    }

    val derived =
      SkipMarkerResolver.mergeChapterSources(
        chapterSources.flatMap { source ->
          SkipMarkerResolver.resolveChapters(
            chapters = source,
            durationSeconds = durationSec,
            classify = ::chapterTitleToType,
          )
        },
      )

    chapterDerivedSegments = derived
    mergeSkipSegments()
  }

  private fun chapterTitleToType(title: String?): SkipSegmentType? {
    val introKeywords =
      if (playerPreferences.customIntroKeywordsEnabled.get()) {
        SkipMarkerResolver.parseCustomKeywords(playerPreferences.customIntroKeywords.get())
      } else {
        introKeywordPatterns
      }

    val outroKeywords =
      if (playerPreferences.customOutroKeywordsEnabled.get()) {
        SkipMarkerResolver.parseCustomKeywords(playerPreferences.customOutroKeywords.get())
      } else {
        outroKeywordPatterns
      }

    return SkipMarkerResolver.classifyTitle(
      title = title,
      introKeywords = introKeywords,
      outroKeywords = outroKeywords,
      recapKeywords = recapKeywordPatterns,
      creditsKeywords = creditsKeywordPatterns,
      previewKeywords = previewKeywordPatterns,
    )
  }

  fun removeSubtitle(id: Int) {
    viewModelScope.launch(Dispatchers.IO) {
      // Find the subtitle track info before removing
      val tracks = subtitleTracks.value
      val trackToRemove = tracks.firstOrNull { it.id == id }

      // If it's external, physically delete the file if we can find its URI
      var deletedExternal = false
      var mpvPathToRemove: String? = null
      var originalUriToRemove: String? = null
      if (trackToRemove?.external == true && trackToRemove.externalFilename != null) {
        val mpvPath = trackToRemove.externalFilename
        val originalUriString = originalSubtitleUriForMpvPath(mpvPath) ?: mpvPath
        val uri = Uri.parse(originalUriString)

        if (wyzieRepository.deleteSubtitleFile(uri)) {
          deletedExternal = true
          mpvPathToRemove = mpvPath
          originalUriToRemove = originalUriString
        }
      }

      withPendingExternalSubtitleUpdate {
        if (deletedExternal) {
          synchronized(externalSubtitleLock) {
            val removedUri = originalUriToRemove?.let { _externalSubtitles.remove(it) } == true
            val removedPath = mpvPathToRemove?.let { mpvPathToUriMap.remove(it) } != null
            if (removedUri || removedPath) {
              externalSubtitleRevision++
            }
          }
        }
        PlaybackSession.command("sub-remove", id.toString())
      }

      if (deletedExternal) {
        withContext(Dispatchers.Main) {
          showToast("Subtitle deleted")
        }
      }
    }
  }

  // --- Media Search and Series Management ---

  private var mediaSearchJob: Job? = null

  private data class WyzieSearchPlan(
    val request: OnlineSubtitleSearchRequest?,
    val missingSelectionMessage: String? = null,
  )

  fun searchMedia(query: String) {
    mediaSearchJob?.cancel()
    if (query.isBlank()) {
      _mediaSearchResults.value = emptyList()
      return
    }

    mediaSearchJob =
      viewModelScope.launch {
        delay(300) // Debounce
        _isSearchingMedia.value = true
        wyzieRepository
          .searchMedia(query)
          .onSuccess { results ->
            _mediaSearchResults.value = results
          }.onFailure {
            // Silent failure for autocomplete, or optionally show toast(if someone is reading this if u need u can impelmen this in future )
          }
        _isSearchingMedia.value = false
      }
  }

  fun selectMedia(result: app.infinity.mpvz.repository.wyzie.WyzieTmdbResult) {
    _mediaSearchResults.value = emptyList() // Clear results after selection
    _onlineSubtitleSearchResults.value = emptyList() // Clear old subtitle results
    val fileInfo = MediaInfoParser.parse(currentMediaTitle)

    if (result.mediaType == "tv") {
      fetchTvShowDetails(
        id = result.id,
        preferredSeason = fileInfo.season,
        preferredEpisode = fileInfo.episode,
      )
    } else {
      searchSubtitles(result.title, year = result.releaseYear ?: fileInfo.year, tmdbId = result.id)
    }
  }

  private fun fetchTvShowDetails(
    id: Int,
    preferredSeason: Int? = null,
    preferredEpisode: Int? = null,
  ) {
    viewModelScope.launch {
      _isFetchingTvDetails.value = true
      wyzieRepository
        .getTvShowDetails(id)
        .onSuccess { details ->
          val validSeasons = details.seasons.filter { it.season_number > 0 }.sortedBy { it.season_number }
          _selectedTvShow.value = details.copy(seasons = validSeasons)
          _selectedSeason.value = null
          _seasonEpisodes.value = emptyList()
          val matchingSeason =
            preferredSeason?.let { wanted ->
              validSeasons.firstOrNull { it.season_number == wanted }
            }
          if (matchingSeason != null) {
            selectSeason(matchingSeason, preferredEpisode)
          }
        }.onFailure {
          showProviderStatusToast("Failed to load series details: ${it.message}")
        }
      _isFetchingTvDetails.value = false
    }
  }

  fun selectSeason(
    season: app.infinity.mpvz.repository.wyzie.WyzieSeason,
    preferredEpisode: Int? = null,
  ) {
    val tvShowId = _selectedTvShow.value?.id ?: return
    _selectedSeason.value = season

    viewModelScope.launch {
      _isFetchingEpisodes.value = true
      wyzieRepository
        .getSeasonEpisodes(tvShowId, season.season_number)
        .onSuccess { episodes ->
          val validEpisodes = episodes.filter { it.episode_number > 0 }.sortedBy { it.episode_number }
          _seasonEpisodes.value = validEpisodes
          val matchingEpisode =
            preferredEpisode?.let { wanted ->
              validEpisodes.firstOrNull { it.episode_number == wanted }
            }
          _selectedEpisode.value = matchingEpisode
          matchingEpisode?.let { episode ->
            val tvShowName = _selectedTvShow.value?.name ?: currentMediaTitle
            searchSubtitles(
              query = tvShowName,
              season = season.season_number,
              episode = episode.episode_number,
              tmdbId = tvShowId,
            )
          }
        }.onFailure {
          showProviderStatusToast("Failed to load series details: ${it.message}")
        }
      _isFetchingEpisodes.value = false
    }
  }

  fun selectEpisode(episode: app.infinity.mpvz.repository.wyzie.WyzieEpisode) {
    _selectedEpisode.value = episode
    val tvShowName = _selectedTvShow.value?.name ?: currentMediaTitle
    searchSubtitles(tvShowName, episode.season_number, episode.episode_number, tmdbId = _selectedTvShow.value?.id)
  }

  fun clearMediaSelection() {
    _selectedTvShow.value = null
    _selectedSeason.value = null
    _seasonEpisodes.value = emptyList()
    _selectedEpisode.value = null
    _mediaSearchResults.value = emptyList()
  }

  // --- Subtitle Search ---
  private var subtitleSearchJob: Job? = null

  private fun subtitleSearchMediaTitle(): String {
    currentMediaTitle.takeIf { it.isNotBlank() }?.let { return it }
    val source = hostOrNull?.currentMediaLookupHint().orEmpty()
    val uriName = runCatching { Uri.decode(Uri.parse(source).lastPathSegment.orEmpty()) }.getOrDefault("")
    return uriName.substringAfterLast('/').takeIf { it.isNotBlank() } ?: source
  }

  fun searchOnlineSubtitles(query: String) {
    val queryInfo = MediaInfoParser.parse(query)
    val fileInfo = MediaInfoParser.parse(subtitleSearchMediaTitle())
    val searchTitle = queryInfo.title.ifBlank { query.trim() }.ifBlank { fileInfo.title }
    if (searchTitle.isBlank()) return

    val mode = subtitlesPreferences.onlineSubtitleSearchMode.get()
    if (mode != OnlineSubtitleSearchMode.SUBHUB) {
      searchMedia(searchTitle)
    } else {
      _mediaSearchResults.value = emptyList()
    }

    val year = queryInfo.year ?: fileInfo.year
    val wyziePlan = buildWyzieSearchPlan(searchTitle, year, queryInfo, fileInfo)
    val includeWyzie = mode != OnlineSubtitleSearchMode.SUBHUB && wyziePlan.request != null
    val includeSubtitleHub = mode != OnlineSubtitleSearchMode.WYZIE
    val detectedSeason = queryInfo.season ?: fileInfo.season
    val detectedEpisode = queryInfo.episode ?: fileInfo.episode

    if (mode == OnlineSubtitleSearchMode.WYZIE && wyziePlan.request == null) {
      wyziePlan.missingSelectionMessage?.let(::showToast)
      _onlineSubtitleSearchResults.value = emptyList()
      return
    }

    val wyzieRequest =
      wyziePlan.request
        ?: OnlineSubtitleSearchRequest(
          query = searchTitle,
          year = year,
          // Keep the parsed episode for SubtitleHub in HYBRID/SUBHUB mode even when Wyzie
          // requires an explicit show selection and therefore is disabled for this search.
          season = detectedSeason,
          episode = detectedEpisode,
        )
    searchSubtitles(
      query = wyzieRequest.query,
      season = wyzieRequest.season,
      episode = wyzieRequest.episode,
      year = wyzieRequest.year,
      tmdbId = wyzieRequest.tmdbId,
      includeWyzie = includeWyzie,
      includeSubtitleHub = includeSubtitleHub,
    )
  }

  fun searchSubtitles(
    query: String,
    season: Int? = null,
    episode: Int? = null,
    year: String? = null,
    tmdbId: Int? = null,
    includeWyzie: Boolean = true,
    includeSubtitleHub: Boolean = true,
  ) {
    subtitleSearchJob?.cancel()
    _onlineSubtitleSearchResults.value = emptyList()
    val effectiveQuery = query.ifBlank { subtitleSearchMediaTitle() }
    subtitleSearchJob =
      viewModelScope.launch {
        _isSearchingSub.value = true
        val cleanSubHubTitle = MediaInfoParser.parse(effectiveQuery).title.ifBlank { effectiveQuery.trim() }
        val lookupHints = hostOrNull?.currentPlayerLookupHints() ?: PlayerLookupHints()
        val lookupTitle = lookupHints.canonicalTitle ?: subtitleSearchMediaTitle()
        val cleanLookupTitle = MediaInfoParser.parse(lookupTitle).title.ifBlank { lookupTitle.trim() }
        val matchesCurrentLookup =
          cleanLookupTitle.equals(cleanSubHubTitle, ignoreCase = true) ||
            (tmdbId != null && tmdbId == lookupHints.tmdbId)
        val wyzieRequest =
          OnlineSubtitleSearchRequest(
            query = effectiveQuery,
            tmdbId = tmdbId,
            season = season,
            episode = episode,
            year = year,
            movieHash = _videoHash.value,
          )
        val subtitleHubRequest =
          OnlineSubtitleSearchRequest(
            query = cleanSubHubTitle,
            tmdbId = tmdbId ?: lookupHints.tmdbId.takeIf { matchesCurrentLookup },
            imdbId = lookupHints.imdbId.takeIf { matchesCurrentLookup },
            season = season,
            episode = episode,
            year = year,
          )
        onlineSubtitleOrchestrator
          .search(
            wyzieRequest,
            subtitlesPreferences.onlineSubtitleSearchMode.get(),
            subtitleHubRequest = subtitleHubRequest,
            includeWyzie = includeWyzie,
            includeSubtitleHub = includeSubtitleHub,
            onResults = { results ->
              if (subtitleSearchJob?.isActive == true) {
                _onlineSubtitleSearchResults.value = results
              }
            },
          ).onSuccess { results ->
            _onlineSubtitleSearchResults.value = results
          }.onFailure {
            showProviderStatusToast("Search failed: ${it.message}")
          }
        _isSearchingSub.value = false
      }
  }

  private fun buildWyzieSearchPlan(
    searchTitle: String,
    year: String?,
    queryInfo: ParsedMediaInfo,
    fileInfo: ParsedMediaInfo,
  ): WyzieSearchPlan {
    val selectedShow = _selectedTvShow.value
    val selectedSeason = _selectedSeason.value?.season_number
    val selectedEpisode = _selectedEpisode.value?.episode_number

    if (selectedShow != null) {
      if (selectedSeason == null || selectedEpisode == null) {
        return WyzieSearchPlan(
          request = null,
          missingSelectionMessage = "Select season and episode for Wyzie.",
        )
      }
      return WyzieSearchPlan(
        request =
          OnlineSubtitleSearchRequest(
            query = selectedShow.name,
            tmdbId = selectedShow.id,
            season = selectedSeason,
            episode = selectedEpisode,
            year = year,
            movieHash = _videoHash.value,
          ),
      )
    }

    val detectedSeason = queryInfo.season ?: fileInfo.season
    val detectedEpisode = queryInfo.episode ?: fileInfo.episode
    if (detectedSeason != null || detectedEpisode != null) {
      return WyzieSearchPlan(
        request = null,
        missingSelectionMessage = "Select the show, season, and episode for Wyzie.",
      )
    }

    return WyzieSearchPlan(
      request =
        OnlineSubtitleSearchRequest(
          query = searchTitle,
          year = year,
          movieHash = _videoHash.value,
        ),
    )
  }

  fun downloadSubtitle(subtitle: OnlineSubtitle) {
    viewModelScope.launch {
      _isDownloadingSub.value = true
      onlineSubtitleOrchestrator
        .download(subtitle, currentMediaTitle)
        .onSuccess { uri ->
          if (subtitle.isHashMatch) {
            PlaybackSession.setPropertyDouble("sub-delay", 0.0)
            Log.d(TAG, "Applied perfect-sync subtitle match for ${subtitle.displayName}")
          }
          addSubtitle(uri)
        }.onFailure {
          showToast("Download failed: ${it.message}")
        }
      _isDownloadingSub.value = false
    }
  }

  private data class OptimisticSubtitleSelection(
    val generation: Long,
    val primary: Int,
    val secondary: Int,
    val token: Long,
  )

  private val optimisticSubtitleSelectionState =
    androidx.compose.runtime.mutableStateOf<OptimisticSubtitleSelection?>(null)
  private var optimisticSubtitleToken = 0L

  private fun showOptimisticSubtitleSelection(primary: Int, secondary: Int) {
    val token = ++optimisticSubtitleToken
    optimisticSubtitleSelectionState.value =
      OptimisticSubtitleSelection(
        generation = PlaybackSession.state.value.generation,
        primary = primary,
        secondary = secondary,
        token = token,
      )
    viewModelScope.launch {
      delay(1_500)
      if (optimisticSubtitleSelectionState.value?.token == token) {
        optimisticSubtitleSelectionState.value = null
      }
    }
  }

  private fun activeOptimisticSubtitleSelection(): Pair<Int, Int>? {
    val current = optimisticSubtitleSelectionState.value ?: return null
    if (!PlaybackSession.isCurrentGeneration(current.generation)) {
      optimisticSubtitleSelectionState.value = null
      return null
    }
    return current.primary to current.secondary
  }

  fun disableMpvSubtitles() {
    showOptimisticSubtitleSelection(0, 0)
    setTrackSelectionId("sid", null)
    setTrackSelectionId("secondary-sid", null)
    subtitlesPreferences.autoEnableSubtitles.set(false)
  }

  fun toggleSubtitle(id: Int) {
    // The in-player engine choice is local to this item; it may intentionally differ from the
    // global preference. Route by the renderer that currently owns playback.
    if (activePlaybackEngine.value == PlaybackEngineMode.NATIVE) {
      if (id <= -10_000) {
        nativeExternalSubtitleToggleListener?.invoke(id)
        return
      }
      nativeSubtitleToggleListener?.invoke(id)
      return
    }
    val generation = PlaybackSession.state.value.generation
    val queuedAt = SystemClock.elapsedRealtime()
    viewModelScope.launch(Dispatchers.IO) {
      mpvSubtitleSelectionMutex.withLock {
        if (activePlaybackEngine.value != PlaybackEngineMode.MPV || !PlaybackSession.isCurrentGeneration(generation)) {
          return@withLock
        }
        val operationStartedAt = SystemClock.elapsedRealtime()
        val primarySid = getTrackSelectionId("sid")
        val secondarySid = getTrackSelectionId("secondary-sid")
        val wasOff = primarySid <= 0 && secondarySid <= 0
        val nextSelection = toggleMpvSubtitleSelection(primarySid, secondarySid, id)
        if (nextSelection.primaryId == primarySid && nextSelection.secondaryId == secondarySid) return@withLock
        // Show the new lanes immediately: mpv's track-list refresh and the subtitle load can take
        // hundreds of ms, which made picking primary/secondary feel delayed.
        showOptimisticSubtitleSelection(nextSelection.primaryId, nextSelection.secondaryId)
        val promotingSecondary = nextSelection.primaryId == secondarySid && secondarySid > 0 && nextSelection.secondaryId <= 0
        if (promotingSecondary) {
          if (!PlaybackSession.isCurrentGeneration(generation)) return@withLock
          setTrackSelectionId("secondary-sid", 0)
        }
        if (nextSelection.primaryId != primarySid) {
          if (!PlaybackSession.isCurrentGeneration(generation)) return@withLock
          setTrackSelectionId("sid", nextSelection.primaryId)
        }
        if (nextSelection.secondaryId != secondarySid && !promotingSecondary) {
          if (!PlaybackSession.isCurrentGeneration(generation)) return@withLock
          setTrackSelectionId("secondary-sid", nextSelection.secondaryId)
        }
        if (!PlaybackSession.isCurrentGeneration(generation)) return@withLock
        if (wasOff && !subtitlesPreferences.autoEnableSubtitles.get()) {
          subtitlesPreferences.autoEnableSubtitles.set(true)
        }
        syncSubtitleLayout()
        Log.i(
          TAG,
          "MPV subtitle selection applied trackId=$id sid=${nextSelection.primaryId} " +
            "secondarySid=${nextSelection.secondaryId} queueMs=${operationStartedAt - queuedAt} " +
            "operationMs=${SystemClock.elapsedRealtime() - operationStartedAt}",
        )
      }
    }
  }

  fun isSubtitleSelected(id: Int): Boolean {
    if (activePlaybackEngine.value == PlaybackEngineMode.NATIVE) {
      return subtitleTracks.value.firstOrNull { it.id == id }?.selected == true
    }
    activeOptimisticSubtitleSelection()?.let { (primary, secondary) ->
      return (id == primary && primary > 0) || (id == secondary && secondary > 0)
    }
    val primarySid = getTrackSelectionId("sid")
    val secondarySid = getTrackSelectionId("secondary-sid")
    return (id == primarySid && primarySid > 0) || (id == secondarySid && secondarySid > 0)
  }

  fun subtitleSelectionIndicator(id: Int): String? {
    if (activePlaybackEngine.value == PlaybackEngineMode.NATIVE) {
      return if (subtitleTracks.value.firstOrNull { it.id == id }?.selected == true) "P" else null
    }
    activeOptimisticSubtitleSelection()?.let { (primary, secondary) ->
      return when {
        primary > 0 && id == primary -> "P"
        secondary > 0 && id == secondary -> "S"
        else -> null
      }
    }
    val primarySid = getTrackSelectionId("sid")
    val secondarySid = getTrackSelectionId("secondary-sid")
    return when {
      primarySid > 0 && id == primarySid -> "P"
      secondarySid > 0 && id == secondarySid -> "S"
      else -> null
    }
  }

  private fun getFileNameFromUri(uri: Uri): String? =
    when (uri.scheme) {
      "content" ->
        appContext.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
          val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
          if (nameIndex >= 0 && cursor.moveToFirst()) cursor.getString(nameIndex) else null
        }

      "file" -> uri.lastPathSegment
      else -> uri.lastPathSegment
    }

  private fun isValidSubtitleFile(fileName: String): Boolean =
    fileName.substringAfterLast('.', "").lowercase() in VALID_SUBTITLE_EXTENSIONS

  // ==================== Playback Control ====================

  fun pauseUnpause() {
    val host = hostOrNull ?: return
    if (host.isNativeEngineActive()) {
      host.nativePauseUnpause()
      return
    }
    viewModelScope.launch(playbackStateDispatcher) {
      val wasPaused = PlaybackSession.getPropertyBoolean("pause") ?: PlaybackSession.state.value.paused
      if (wasPaused) {
        val focusGranted = withContext(Dispatchers.Main) { hostOrNull?.requestAudioFocus() == true }
        if (!focusGranted) return@launch
        PlaybackSession.setPropertyBoolean("pause", false)
        syncplayManager.updatePlayerState(precisePosition.value.toDouble(), false, doSeek = false)
      } else {
        PlaybackSession.setPropertyBoolean("pause", true)
        syncplayManager.updatePlayerState(precisePosition.value.toDouble(), true, doSeek = false)
        withContext(Dispatchers.Main) { hostOrNull?.abandonAudioFocus() }
      }
    }
  }

  fun pause() {
    val host = hostOrNull ?: return
    if (host.isNativeEngineActive()) {
      host.nativePause()
      return
    }
    viewModelScope.launch(playbackStateDispatcher) {
      PlaybackSession.setPropertyBoolean("pause", true)
      syncplayManager.updatePlayerState(precisePosition.value.toDouble(), true, doSeek = false)
      withContext(Dispatchers.Main) { hostOrNull?.abandonAudioFocus() }
    }
  }

  fun unpause() {
    val host = hostOrNull ?: return
    if (host.isNativeEngineActive()) {
      host.nativeUnpause()
      return
    }
    viewModelScope.launch(playbackStateDispatcher) {
      val focusGranted = withContext(Dispatchers.Main) { hostOrNull?.requestAudioFocus() == true }
      if (!focusGranted) return@launch
      PlaybackSession.setPropertyBoolean("pause", false)
      syncplayManager.updatePlayerState(precisePosition.value.toDouble(), false, doSeek = false)
    }
  }

  // ==================== UI Control ====================

  fun showControls() {
    if (sheetShown.value != Sheets.None || panelShown.value != Panels.None) return
    if (!isAudioOnly.value) {
      val attachedHost = hostOrNull
      if (attachedHost != null) {
        try {
          if (playerPreferences.showSystemStatusBar.get()) {
            attachedHost.windowInsetsController.show(WindowInsetsCompat.Type.statusBars())
            attachedHost.windowInsetsController.isAppearanceLightStatusBars = false
          }
          if (playerPreferences.showSystemNavigationBar.get()) {
            attachedHost.windowInsetsController.show(WindowInsetsCompat.Type.navigationBars())
          }
        } catch (e: Exception) {
          // Defensive: InsetsController animation can crash under FD pressure
          // (e.g. during high-res HEVC playback on certain devices)
          Log.e(TAG, "Failed to show system bars", e)
        }
      }
    }
    _controlsShown.value = true
    controlsVisibleForPolling = true
  }

  fun hideControls() {
    if (!isAudioOnly.value) {
      val attachedHost = hostOrNull
      if (attachedHost != null) {
        try {
          attachedHost.windowInsetsController.hide(WindowInsetsCompat.Type.statusBars())
          attachedHost.windowInsetsController.hide(WindowInsetsCompat.Type.navigationBars())
        } catch (e: Exception) {
          Log.e(TAG, "Failed to hide system bars", e)
        }
      }
    }
    _controlsShown.value = false
    _seekBarShown.value = false
    controlsVisibleForPolling = false
    seekBarVisibleForPolling = false
  }

  fun autoHideControls() {
    if (!isAudioOnly.value) {
      val attachedHost = hostOrNull
      if (attachedHost != null) {
        try {
          attachedHost.windowInsetsController.hide(WindowInsetsCompat.Type.statusBars())
          attachedHost.windowInsetsController.hide(WindowInsetsCompat.Type.navigationBars())
        } catch (e: Exception) {
          Log.e(TAG, "Failed to hide system bars", e)
        }
      }
    }
    _controlsShown.value = false
    _seekBarShown.value = true
    controlsVisibleForPolling = false
    seekBarVisibleForPolling = true
  }

  fun showSeekBar() {
    if (sheetShown.value == Sheets.None) {
      _seekBarShown.value = true
      seekBarVisibleForPolling = true
    }
  }

  fun hideSeekBar() {
    _seekBarShown.value = false
    seekBarVisibleForPolling = false
  }


  fun lockControls() {
    _areControlsLocked.value = true
  }

  fun unlockControls() {
    _areControlsLocked.value = false
  }

  // ==================== Seeking ====================

  fun seekBy(offset: Int) {
    cancelFrameSeek()
    val attachedHost = hostOrNull
    if (attachedHost?.isNativeEngineActive() == true) {
      attachedHost.nativeSeekBy(offset.toLong() * 1000L)
      return
    }
    coalesceSeek(offset)
  }

  fun seekAudioTo(positionSeconds: Float) {
    if (!positionSeconds.isFinite()) return
    if (PlaybackSession.state.value.currentItem?.audiobook != null) {
      AudiobookPlayback.seekInBook((positionSeconds * 1000f).toLong())
    } else {
      seekTo(positionSeconds.toInt(), fast = false)
    }
  }

  fun hasMpvChapters(): Boolean = mpvChapters.value.isNotEmpty()

  fun seekToPlaybackChapter(chapter: Segment) {
    if (PlaybackSession.state.value.currentItem?.audiobook != null) {
      AudiobookPlayback.seekInBook((chapter.start * 1000f).toLong())
    } else if (mpvChapters.value.isEmpty()) {
      seekTo(chapter.start.toDouble(), fast = false)
      unpause()
    } else {
      PlaybackSession.setPropertyInt("chapter", chapters.value.indexOf(chapter).coerceAtLeast(0))
      unpause()
    }
  }

  fun stepPlaybackChapter(offset: Int) {
    if (offset !in setOf(-1, 1)) return
    if (PlaybackSession.state.value.currentItem?.audiobook == null) {
      if (offset < 0) playPrevious() else playNext()
      return
    }
    val progress = PlaybackSession.audiobookProgress() ?: return
    val audiobookChapters = chapters.value
    val book = AudiobookPlayback.book.value?.takeIf { it.book.id == progress.item.bookId }
    val positionInBook = book?.positionInBook(progress.item.trackId, progress.positionMs) ?: progress.positionMs
    val current = audiobookChapters.lastOrNull { it.start * 1000f <= positionInBook } ?: return
    val index = audiobookChapters.indexOf(current)
    val target = if (offset < 0 && positionInBook - (current.start * 1000f).toLong() > 3000L) current
      else audiobookChapters.getOrNull(index + offset)
    target?.let { AudiobookPlayback.seekInBook((it.start * 1000f).toLong(), resumePlayback = true) }
  }

  fun sleepAtCurrentChapterEnd() {
    val progress = PlaybackSession.audiobookProgress() ?: return
    val chapter = AudiobookPlayback.currentChapter() ?: return
    if (chapter.trackId == progress.item.trackId && chapter.endMs > progress.positionMs) {
      AudiobookPlayback.setTimer(null, chapter.endMs)
    }
  }

  fun nativePlaybackPositionSeconds(): Double = hostOrNull?.nativePlaybackPositionSeconds() ?: 0.0

  fun nativePlaybackDurationSeconds(): Double = hostOrNull?.nativePlaybackDurationSeconds() ?: 0.0

  /**
   * Conflated live scene preview. Native bounds decoder seeks in its main-thread dispatcher;
   * MPV keeps its existing keyframe preview loop.
   */
  fun seekPreviewTo(position: Float) {
    cancelFrameSeek()
    val host = hostOrNull
    if (host?.isNativeEngineActive() == true) {
      // Like MPV, live preview does not change play/pause intent. Both engines
      // conflate pointer events into keyframe seeks at the shared preview cadence.
      host.nativeSeekPreviewTo((position.coerceAtLeast(0f).toDouble() * 1000.0).toLong())
      return
    }
    synchronized(seekPreviewLock) {
      pendingSeekPreviewPosition =
        MpvSeekBoundsPolicy.clampPreviewPositionSeconds(
          position = position,
          durationSeconds = currentDurationSeconds().takeIf { it > 0.0 },
        )
      if (seekPreviewJob?.isActive == true) return
      seekPreviewJob = viewModelScope.launch(Dispatchers.IO) { runSeekPreviewLoop() }
    }
  }

  private suspend fun runSeekPreviewLoop() {
    while (kotlinx.coroutines.currentCoroutineContext().isActive) {
      val target =
        synchronized(seekPreviewLock) {
          pendingSeekPreviewPosition?.also { pendingSeekPreviewPosition = null }
            ?: run {
              seekPreviewJob = null
              return
            }
        }
      PlaybackSession.command("seek", target.toString(), "absolute+keyframes")
      delay(SEEK_PREVIEW_INTERVAL_MS)
    }
  }

  private fun cancelSeekPreview() {
    synchronized(seekPreviewLock) {
      seekPreviewJob?.cancel()
      seekPreviewJob = null
      pendingSeekPreviewPosition = null
    }
  }

  /** Discard a trailing preview on cancellation without changing play/pause intent. */
  fun cancelSeekPreviewInteraction() {
    cancelSeekPreview()
    val host = hostOrNull
    if (host?.isNativeEngineActive() == true) host.nativeCancelSeekPreview()
  }

  fun finishSeekPreview(position: Float) {
    val attachedHost = hostOrNull
    if (attachedHost?.isNativeEngineActive() == true) {
      cancelFrameSeek()
      cancelSeekPreview()
      attachedHost.nativeSeekTo((position.coerceAtLeast(0f).toDouble() * 1000.0).toLong())
    } else {
      seekTo(position.toInt(), fast = false)
    }
  }

  fun seekTo(
    position: Int,
    fast: Boolean = false,
  ) = seekTo(position.toDouble(), fast)

  fun seekTo(
    position: Double,
    fast: Boolean = false,
  ) {
    cancelFrameSeek()
    cancelSeekPreview()
    val attachedHost = hostOrNull
    if (attachedHost?.isNativeEngineActive() == true) {
      attachedHost.nativeSeekTo((position.coerceAtLeast(0.0) * 1000.0).toLong())
      return
    }
    viewModelScope.launch(Dispatchers.IO) {
      val fractionalDuration =
        _preciseDuration.value.toDouble().takeIf { it.isFinite() && it > 0.0 }
          ?: PlaybackSession.getPropertyDouble("duration")?.takeIf { it.isFinite() && it > 0.0 }
      val maxDuration =
        (fractionalDuration
          ?: PlaybackSession.getPropertyInt("duration")?.toDouble()
          ?: duration?.toDouble()
          ?: 0.0)
          .coerceAtLeast(0.0)
      var clampedPosition =
        if (maxDuration > 0.0) position.coerceIn(0.0, maxDuration) else position.coerceAtLeast(0.0)

      // Clamp within AB loop if active
      val loopA = _abLoopState.value.a
      val loopB = _abLoopState.value.b
      if (loopA != null && loopB != null) {
        val min = minOf(loopA, loopB)
        val max = maxOf(loopA, loopB)
        clampedPosition = clampedPosition.coerceIn(min, max)
      }

      // Cancel pending relative seek before absolute seek
      seekCoalesceJob?.cancel()
      pendingSeekOffset = 0

      // Exact seeking is intentionally opt-in. Forcing it on every short clip is expensive and can
      // leave sparse-keyframe MP4/MKV files on a black frame. Drag previews always use keyframes.
      val seekMode =
        if (!fast && playerPreferences.usePreciseSeeking.get()) "absolute+exact" else "absolute+keyframes"
      val recoveredTarget =
        if (isCurrentLocalMpvSustainedStall()) {
          PlaybackSession.recoverLocalStalledPlayback(
            expectedGeneration = PlaybackSession.state.value.generation,
            targetPositionSeconds = clampedPosition.toDouble(),
            seekMode = seekMode,
          )
        } else {
          null
        }
      if (recoveredTarget == null) {
        PlaybackSession.command("seek", clampedPosition.toString(), seekMode)
      }
      syncplayManager.updatePlayerState(
        recoveredTarget ?: clampedPosition.toDouble(),
        PlaybackSession.getPropertyBoolean("pause") ?: false,
        doSeek = true,
      )
    }
  }

  private var localMpvStallGeneration: Long = 0L
  private var localMpvStallStartedAtMs: Long? = null
  private var localMpvLastObservedPosition: Double = Double.NaN
  private var localMpvRecoveryAttempts: Int = 0
  private var localMpvRecoveryJob: Job? = null

  private fun isCurrentLocalMpvSustainedStall(): Boolean {
    if (!isCurrentLocalMpvStalled()) return false
    val session = PlaybackSession.state.value
    if (session.generation != localMpvStallGeneration) return false
    val startedAt = localMpvStallStartedAtMs ?: return false
    return android.os.SystemClock.elapsedRealtime() - startedAt >= LocalStallRecoveryPolicy.MPV_WATCHDOG_TIMEOUT_MS
  }

  private fun isCurrentLocalMpvStalled(): Boolean {
    val session = PlaybackSession.state.value
    val item = session.currentItem ?: return false
    if (session.phase != PlaybackPhase.READY || shouldPauseForCache(item)) return false
    val isPaused = PlaybackSession.propBoolean["pause"].value ?: session.paused
    val eofReached = PlaybackSession.propBoolean["eof-reached"].value == true
    val idleActive = PlaybackSession.propBoolean["idle-active"].value == true
    val coreIdle = PlaybackSession.propBoolean["core-idle"].value == true
    val pausedForCache = PlaybackSession.propBoolean["paused-for-cache"].value == true
    return !isPaused && !eofReached && !idleActive && (coreIdle || pausedForCache)
  }

  private fun maybeRecoverLocalMpvStall(observedPositionSeconds: Double) {
    val session = PlaybackSession.state.value
    if (session.generation != localMpvStallGeneration) {
      localMpvStallGeneration = session.generation
      localMpvStallStartedAtMs = null
      localMpvLastObservedPosition = observedPositionSeconds
      localMpvRecoveryAttempts = 0
      return
    }
    val positionAdvanced =
      observedPositionSeconds.isFinite() &&
        localMpvLastObservedPosition.isFinite() &&
        kotlin.math.abs(observedPositionSeconds - localMpvLastObservedPosition) >= 0.05
    if (positionAdvanced) {
      localMpvLastObservedPosition = observedPositionSeconds
      localMpvStallStartedAtMs = null
      localMpvRecoveryAttempts = 0
      return
    }
    if (!localMpvLastObservedPosition.isFinite() && observedPositionSeconds.isFinite()) {
      localMpvLastObservedPosition = observedPositionSeconds
    }
    if (!isCurrentLocalMpvStalled()) {
      localMpvStallStartedAtMs = null
      return
    }
    val nowMs = android.os.SystemClock.elapsedRealtime()
    val startedAt = localMpvStallStartedAtMs ?: run {
      localMpvStallStartedAtMs = nowMs
      return
    }
    if (
      nowMs - startedAt < LocalStallRecoveryPolicy.MPV_WATCHDOG_TIMEOUT_MS ||
      localMpvRecoveryAttempts >= LocalStallRecoveryPolicy.MAX_MPV_RECOVERY_ATTEMPTS ||
      localMpvRecoveryJob?.isActive == true
    ) {
      return
    }
    localMpvRecoveryAttempts += 1
    localMpvStallStartedAtMs = nowMs
    val expectedGeneration = session.generation
    localMpvRecoveryJob =
      viewModelScope.launch(Dispatchers.IO) {
        PlaybackSession.recoverLocalStalledPlayback(expectedGeneration)
      }
  }

  private fun coalesceSeek(offset: Int) {
    pendingSeekOffset += offset
    seekCoalesceJob?.cancel()
    seekCoalesceJob =
      viewModelScope.launch(Dispatchers.IO) {
        delay(SEEK_COALESCE_DELAY_MS)
        val toApply = pendingSeekOffset
        pendingSeekOffset = 0

        if (toApply != 0) {
          val durationSeconds =
            PlaybackSession
              .getPropertyDouble("duration")
              ?.takeIf { it.isFinite() && it > 0.0 }
              ?: currentDurationSeconds().takeIf { it.isFinite() && it > 0.0 }
          val currentPosition =
            PlaybackSession
              .getPropertyDouble("time-pos")
              ?.takeIf { it.isFinite() && it >= 0.0 }
              ?: (pos ?: 0).toDouble().coerceAtLeast(0.0)
          val preciseSeeking = playerPreferences.usePreciseSeeking.get()
          val requestedTarget = (currentPosition + toApply).coerceAtLeast(0.0)
          val targetPosition =
            durationSeconds?.let { duration ->
              val guardedEndPosition = (duration - RELATIVE_SEEK_EOF_GUARD_SECONDS).coerceAtLeast(0.0)
              val nonPreciseForwardOvershoot =
                !preciseSeeking &&
                  toApply > 0 &&
                  requestedTarget >= duration - SEEK_TARGET_TOLERANCE_SECONDS
              val nonPreciseEndPosition =
                if (nonPreciseForwardOvershoot) {
                  val seekInterval =
                    minOf(kotlin.math.abs(toApply), doubleTapToSeekDuration)
                      .toDouble()
                      .coerceAtLeast(RELATIVE_SEEK_EOF_GUARD_SECONDS)
                  (duration - seekInterval).coerceAtLeast(0.0)
                } else {
                  guardedEndPosition
                }
              // Precise seeking retains its explicit EOF behavior. Non-precise seeking stops at
              // the last complete seek interval instead of issuing a command into keep-open EOF.
              val allowExplicitEof =
                preciseSeeking &&
                toApply > 0 &&
                  currentPosition >= guardedEndPosition - SEEK_TARGET_TOLERANCE_SECONDS
              requestedTarget.coerceAtMost(if (allowExplicitEof) duration else nonPreciseEndPosition)
            }

          if (toApply > 0 && targetPosition != null && targetPosition <= currentPosition) {
            return@launch
          }

          // A backward keyframe seek can expose pre-target video while audio still starts at the
          // requested timestamp. Exact seeking decodes through that gap and keeps A/V aligned.
          // A clamped forward seek uses an absolute target, but non-precise mode must still let
          // MPV choose a safe keyframe instead of HR-seeking into the EOF boundary.
          val targetWasClamped = targetPosition != null && targetPosition < requestedTarget
          val useRelativeKeyframeSeek =
            MpvSeekBoundsPolicy.shouldUseRelativeKeyframeSeek(
              preciseSeeking = preciseSeeking,
              offsetSeconds = toApply,
              targetWasClamped = targetWasClamped,
              requestedTargetSeconds = requestedTarget,
              durationSeconds = durationSeconds,
              seekIntervalSeconds = doubleTapToSeekDuration,
            )
          val useExactSeeking = toApply < 0 || preciseSeeking
          val seekMode =
            if (useRelativeKeyframeSeek) {
              "relative+keyframes"
            } else if (targetPosition != null) {
              if (useExactSeeking) "absolute+exact" else "absolute+keyframes"
            } else {
              if (useExactSeeking) "relative+exact" else "relative+keyframes"
            }
          val seekValue =
            if (useRelativeKeyframeSeek) {
              toApply.toString()
            } else {
              targetPosition?.toString() ?: toApply.toString()
            }
          val synchronizedPosition = targetPosition ?: requestedTarget

          PlaybackSession.command("seek", seekValue, seekMode)
          syncplayManager.updatePlayerState(
            synchronizedPosition,
            PlaybackSession.getPropertyBoolean("pause") ?: false,
            doSeek = true,
          )
        }
      }
  }

  fun leftSeek() {
    val currentPosition = if (isNativeEngineActive()) nativePlaybackPositionSeconds().toInt() else (pos ?: 0)
    _seekState.update { s ->
      s.copy(amount = if (currentPosition > 0) s.amount - doubleTapToSeekDuration else s.amount, isForwards = false)
    }
    seekBy(-doubleTapToSeekDuration)
  }

  fun rightSeek() {
    val currentPosition = if (isNativeEngineActive()) nativePlaybackPositionSeconds().toInt() else (pos ?: 0)
    val currentDuration = if (isNativeEngineActive()) nativePlaybackDurationSeconds().toInt() else (duration ?: 0)
    val canSeekForward = currentDuration <= 0 || currentPosition < currentDuration
    _seekState.update { s ->
      s.copy(
        amount = if (canSeekForward) s.amount + doubleTapToSeekDuration else s.amount,
        isForwards = true,
      )
    }
    seekBy(doubleTapToSeekDuration)
  }

  fun updateSeekAmount(amount: Int) {
    _seekState.update { it.copy(amount = amount) }
  }

  fun updateSeekText(text: String?) {
    _seekState.update { it.copy(text = text) }
  }

  fun updateIsSeekingForwards(isForwards: Boolean) {
    _seekState.update { it.copy(isForwards = isForwards) }
  }

  private fun seekToWithText(
    seekValue: Int,
    text: String?,
  ) {
    val currentPos = pos ?: return
    _seekState.value = SeekState(text = text, amount = seekValue - currentPos, isForwards = seekValue > currentPos)
    seekTo(seekValue)
  }

  private fun seekByWithText(
    value: Int,
    text: String?,
  ) {
    val currentPos = pos ?: return
    val maxDuration = duration ?: return

    _seekState.update { s ->
      val newAmount = if ((value < 0 && s.amount < 0) || currentPos + value > maxDuration) 0 else s.amount + value
      SeekState(text = text, amount = newAmount, isForwards = value > 0)
    }
    seekBy(value)
  }

  // ==================== Brightness & Volume ====================

  fun changeBrightnessTo(brightness: Float) {
    val attachedHost = hostOrNull
    val isAudio = attachedHost?.isCurrentMediaKnownAudio() == true || isAudioOnly.value
    val minBrightness = if (isAudio) 0f else -0.75f
    val coercedBrightness = brightness.coerceIn(minBrightness, 1f)
    attachedHost?.hostWindow?.let { window ->
      window.attributes =
        window.attributes.apply {
          screenBrightness = coercedBrightness.coerceIn(0f, 1f)
        }
    }
    currentBrightness.value = coercedBrightness

    // Save brightness to preferences if enabled
    if (playerPreferences.rememberBrightness.get()) {
      playerPreferences.defaultBrightness.set(coercedBrightness)
    }
  }

  fun displayBrightnessSlider() {
    isBrightnessSliderShown.value = true
    brightnessSliderTimestamp.value = System.currentTimeMillis()
  }

  /**
   * Resets the window brightness to follow the system. Used when "remember brightness"
   * is disabled so playback adheres to the device's current brightness (including
   * auto-brightness) instead of being forced to the manual SCREEN_BRIGHTNESS value,
   * which is wrong/dimmer when auto-brightness is active.
   */
  fun resetBrightnessToSystem() {
    val systemBrightness =
      runCatching {
        Settings.System
          .getFloat(appContext.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
          .coerceIn(0f, 255f) / 255f
      }.getOrNull() ?: 0f
    currentBrightness.value = systemBrightness
    runCatching {
      hostOrNull?.hostWindow?.let { window ->
        window.attributes =
          window.attributes.apply {
            screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
          }
      }
    }
  }

  fun changeVolumeBy(
    change: Int,
    showUi: Boolean = false,
  ) {
    val attachedHost = hostReference.get()
    val isAudio =
      PlayerVolumeKeyPolicy.isAudioForVolumeCeiling(
        isAudioOnly = isAudioOnly.value,
        hostKnowsAudio = attachedHost?.isCurrentMediaKnownAudio(),
      )
    val currentSystemVolume = syncCurrentSystemVolume()
    val mpvVolume = PlaybackSession.getPropertyInt("volume") ?: 100
    // Audio playback must not apply gain boost (>100%). Boost is a video-only feature,
    // so cap the maximum at 100 for audio.
    val absoluteMaxVolume =
      if (isAudio) {
        100
      } else {
        volumeBoostCap ?: (audioPreferences.volumeBoostCap.get() + 100)
      }

    if (currentSystemVolume < maxVolume && mpvVolume > 100) {
      changeMPVVolumeTo(100)
    }

    if (absoluteMaxVolume > 100 && currentSystemVolume == maxVolume) {
      if (mpvVolume == 100 && change < 0) {
        changeVolumeTo(currentSystemVolume + change, showUi)
      }
      val finalMPVVolume = (mpvVolume + change).coerceAtLeast(100)
      if (finalMPVVolume in 100..absoluteMaxVolume) {
        return changeMPVVolumeTo(finalMPVVolume)
      }
    }

    changeVolumeTo(currentSystemVolume + change, showUi)
  }

  fun changeVolumePercentTo(
    volumePercent: Int,
    showUi: Boolean = false,
  ) {
    val newPercent = volumePercent.coerceIn(0, 100)
    val newVolume = percentToSystemVolume(newPercent)
    val flags = if (showUi || isAudioOnly.value) AudioManager.FLAG_SHOW_UI else 0
    (appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager).setStreamVolume(AudioManager.STREAM_MUSIC, newVolume, flags)
    currentVolume.value = syncCurrentSystemVolume()
    currentVolumePercent.value = newPercent

    if (currentVolume.value < maxVolume) {
      val currentMpvVolume = PlaybackSession.getPropertyInt("volume") ?: 100
      if (currentMpvVolume > 100) {
        changeMPVVolumeTo(100)
      }
    }
  }

  fun changeVolumeTo(
    volume: Int,
    showUi: Boolean = false,
  ) {
    val newVolume = volume.coerceIn(0..maxVolume)
    val flags = if (showUi || isAudioOnly.value) AudioManager.FLAG_SHOW_UI else 0
    (appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager).setStreamVolume(AudioManager.STREAM_MUSIC, newVolume, flags)
    currentVolume.value = syncCurrentSystemVolume()

    if (currentVolume.value < maxVolume) {
      val currentMpvVolume = PlaybackSession.getPropertyInt("volume") ?: 100
      if (currentMpvVolume > 100) {
        changeMPVVolumeTo(100)
      }
    }
  }

  fun changeMPVVolumeTo(volume: Int) {
    PlaybackSession.setPropertyInt("volume", volume)
  }

  fun displayVolumeSlider() {
    isVolumeSliderShown.value = true
    volumeSliderTimestamp.value = System.currentTimeMillis()
  }

  internal fun changeSubtitlePositionTo(position: Int, lane: SubtitleLane = SubtitleLane.Primary) {
    val newPosition = clampSubtitlePosition(position)
    val effectiveLane = lane
    val attachedHost = hostOrNull
    if (effectiveLane == SubtitleLane.Secondary && attachedHost?.isNativeEngineActive() != true) {
      subtitlesPreferences.secondarySubPos.set(newPosition)
      PlaybackSession.setPropertyInt("secondary-sub-pos", newPosition)
      playerUpdate.value = PlayerUpdates.ShowText(appContext.getString(R.string.subtitle_position_update, newPosition))
      return
    }
    subtitlesPreferences.subPos.set(newPosition)
    if (attachedHost?.isNativeEngineActive() == true) {
      attachedHost.nativeSetSubtitlePosition(newPosition)
      playerUpdate.value = PlayerUpdates.ShowText(appContext.getString(R.string.subtitle_position_update, newPosition))
      return
    }
    syncSubtitleLayout(newPosition)
    playerUpdate.value = PlayerUpdates.ShowText(appContext.getString(R.string.subtitle_position_update, newPosition))
  }

  internal fun setSubtitleScale(scale: Float, lane: SubtitleLane = SubtitleLane.Primary) {
    val clamped = scale.coerceIn(0.1f, 5f)
    if (lane == SubtitleLane.Secondary) {
      PlaybackSession.setPropertyFloat("secondary-sub-scale", clamped)
      subtitlesPreferences.secondarySubScale.set(clamped)
      playerUpdate.value = PlayerUpdates.SubtitleZoom(clamped)
      return
    }
    val attachedHost = hostOrNull
    if (attachedHost?.isNativeEngineActive() == true) {
      attachedHost.nativeSetSubtitleScale(clamped)
    } else {
      PlaybackSession.setPropertyFloat("sub-scale", clamped)
    }
    playerUpdate.value = PlayerUpdates.SubtitleZoom(clamped)
  }

  fun setPlaybackSpeed(speed: Float) {
    val clamped = speed.coerceIn(0.25f, 8f)
    val attachedHost = hostOrNull
    if (attachedHost?.isNativeEngineActive() == true) {
      if (kotlin.math.abs(attachedHost.nativePlaybackSpeed() - clamped) < 0.001f) return
      attachedHost.nativeSetSpeed(clamped)
    } else {
      val currentSpeed = PlaybackSession.getPropertyFloat("speed")
      if (currentSpeed != null && kotlin.math.abs(currentSpeed - clamped) < 0.001f) return
      PlaybackSession.setPropertyFloat("speed", clamped)
    }
  }

  fun isNativePlaying(): Boolean = hostOrNull?.isNativePlaying() == true

  fun isNativeEngineActive(): Boolean = hostOrNull?.isNativeEngineActive() == true

  fun activePlaybackSpeed(): Float {
    val attachedHost = hostOrNull
    return if (attachedHost?.isNativeEngineActive() == true) attachedHost.nativePlaybackSpeed()
    else PlaybackSession.getPropertyFloat("speed") ?: 1f
  }

  private fun syncSubtitleLayout(primaryPosition: Int = subtitlesPreferences.subPos.get()) {
    applySubtitleLayout(primaryPosition, subtitlesPreferences.overrideAssSubs.get())
  }

  private fun syncCurrentSystemVolume(): Int {
    val systemVolume = (appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager).getStreamVolume(AudioManager.STREAM_MUSIC)
    currentVolume.value = systemVolume
    currentVolumePercent.value = systemVolumeToPercent(systemVolume)
    return systemVolume
  }

  fun syncCurrentVolumeState() {
    syncCurrentSystemVolume()
  }

  private fun systemVolumeToPercent(systemVolume: Int): Int {
    if (maxVolume <= 0) return 0
    return ((systemVolume.toFloat() / maxVolume.toFloat()) * 100f).roundToInt().coerceIn(0, 100)
  }

  private fun percentToSystemVolume(volumePercent: Int): Int {
    if (maxVolume <= 0) return 0
    return ((volumePercent / 100f) * maxVolume.toFloat()).roundToInt().coerceIn(0, maxVolume)
  }

  // ==================== Video Aspect ====================

  /** Avoid redundant MPV property writes during live aspect changes. */
  private fun setMpvAspectOverrideIfChanged(value: Double?) {
    val target = value ?: MpvAspectPropertyUpdatePolicy.NO_ASPECT_OVERRIDE
    val current = PlaybackSession.getPropertyDouble("video-aspect-override")
    if (!MpvAspectPropertyUpdatePolicy.needsUpdate(current, target)) return
    if (value == null) {
      PlaybackSession.setPropertyString("video-aspect-override", "no")
    } else {
      PlaybackSession.setPropertyDouble("video-aspect-override", value)
    }
  }

  private fun setMpvAspectPanscanIfChanged(value: Double) {
    val current = PlaybackSession.getPropertyDouble("panscan")
    if (MpvAspectPropertyUpdatePolicy.needsUpdate(current, value)) {
      PlaybackSession.setPropertyDouble("panscan", value)
    }
  }

  fun changeVideoAspect(
    aspect: VideoAspect,
    showUpdate: Boolean = true,
    persistGlobal: Boolean = true,
  ) {
    val stoppedCrop = showUpdate && disableDynamicCropForManualAspect()
    val attachedHost = hostOrNull
    if (attachedHost?.isNativeEngineActive() == true) {
      attachedHost.nativeSetVideoAspect(aspect)
      if (persistGlobal) {
        playerPreferences.lastVideoAspect.set(aspect)
        playerPreferences.lastCustomAspectRatio.set(-1f)
      }
      _videoAspect.value = aspect
      _currentAspectRatio.value = -1.0
      if (showUpdate) {
        playerUpdate.value = PlayerUpdates.AspectRatio
        attachedHost.onVideoAspectChanged()
      }
      return
    }
    if (MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.VIDEO_ASPECT)) return
    PlaybackSession.rememberMpvVideoTrackForRecovery()
    // Fit is a rendering constraint, not a change to the saved manual mode.
    when (if (_mpvDynamicCrop.value) VideoAspect.Fit else aspect) {
      VideoAspect.Fit -> {
        // To FIT: Reset both properties to their defaults.
        setMpvAspectPanscanIfChanged(0.0)
        setMpvAspectOverrideIfChanged(null)
      }
      VideoAspect.Crop -> {
        // To CROP: Reset aspect override first, then set panscan
        setMpvAspectOverrideIfChanged(null)
        setMpvAspectPanscanIfChanged(1.0)
      }
      VideoAspect.Stretch -> {
        // To STRETCH: Calculate screen ratio accounting for video rotation
        val windowManager = attachedHost?.hostWindowManager ?: return
        @Suppress("DEPRECATION")
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(dm)

        // Get video rotation from metadata
        val rotate = PlaybackSession.getPropertyInt("video-params/rotate") ?: 0
        val isVideoRotated = (rotate % 180 == 90) // 90° or 270° rotation

        // Calculate screen ratio, inverting if video is rotated
        val screenRatio =
          if (isVideoRotated) {
            // Video is rotated, so invert the screen ratio
            dm.heightPixels.toDouble() / dm.widthPixels.toDouble()
          } else {
            // Video is not rotated, use normal screen ratio
            dm.widthPixels.toDouble() / dm.heightPixels.toDouble()
          }

        // Set aspect override first, then reset panscan
        // This prevents the brief flash of Fit mode
        setMpvAspectOverrideIfChanged(VideoAspectGeometry.stretchAspectOverride(screenRatio))
        setMpvAspectPanscanIfChanged(0.0)
      }
    }

    // Update the state
    if (persistGlobal) {
      playerPreferences.lastVideoAspect.set(aspect)
      playerPreferences.lastCustomAspectRatio.set(-1f)
    }
    _videoAspect.value = aspect
    _currentAspectRatio.value = -1.0 // Reset custom ratio when using standard modes
    if (stoppedCrop) refreshRetainedMpvPan()

    if (_isAmbientEnabled.value) {
      restartAmbientIfActive()
    }

    // Notify the UI
    if (showUpdate) {
      playerUpdate.value = PlayerUpdates.AspectRatio
      attachedHost?.onVideoAspectChanged()
    }
  }

  fun setCustomAspectRatio(
    ratio: Double,
    showUpdate: Boolean = true,
    persistGlobal: Boolean = true,
  ) {
    val stoppedCrop = showUpdate && disableDynamicCropForManualAspect()
    val host = hostOrNull
    if (host?.isNativeEngineActive() == true) {
      host.nativeSetCustomAspectRatio(ratio)
      if (persistGlobal) playerPreferences.lastCustomAspectRatio.set(ratio.toFloat())
      _currentAspectRatio.value = ratio
      if (showUpdate) {
        playerUpdate.value = PlayerUpdates.AspectRatio
        host.onVideoAspectChanged()
      }
      return
    }
    if (MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.VIDEO_ASPECT)) return
    PlaybackSession.rememberMpvVideoTrackForRecovery()
    setMpvAspectPanscanIfChanged(0.0)
    setMpvAspectOverrideIfChanged(ratio.takeUnless { _mpvDynamicCrop.value })
    if (persistGlobal) playerPreferences.lastCustomAspectRatio.set(ratio.toFloat())
    _currentAspectRatio.value = ratio
    if (stoppedCrop) refreshRetainedMpvPan()
    if (_isAmbientEnabled.value) {
      restartAmbientIfActive()
    }
    if (showUpdate) {
      playerUpdate.value = PlayerUpdates.AspectRatio
      host?.onVideoAspectChanged()
    }
  }

  fun restoreSavedVideoAspect(showUpdate: Boolean = false) {
    if (playerPreferences.rememberVideoAspectPerVideo.get()) {
      // Per-video mode must never fall back to the global aspect value. A missed lifecycle
      // callback must not reapply the previous video's Crop/Stretch setting.
      changeVideoAspect(VideoAspect.Fit, showUpdate, persistGlobal = false)
      return
    }
    val customAspectRatio = playerPreferences.lastCustomAspectRatio.get()
    if (customAspectRatio > 0f) {
      setCustomAspectRatio(customAspectRatio.toDouble(), showUpdate)
      return
    }

    changeVideoAspect(playerPreferences.lastVideoAspect.get(), showUpdate)
  }

  fun restoreVideoAspect(
    aspectName: String,
    customAspectRatio: Float,
    showUpdate: Boolean = false,
  ) {
    if (customAspectRatio > 0f) {
      setCustomAspectRatio(customAspectRatio.toDouble(), showUpdate, persistGlobal = false)
      return
    }
    val aspect = VideoAspect.entries.firstOrNull { it.name.equals(aspectName, ignoreCase = true) } ?: VideoAspect.Fit
    changeVideoAspect(aspect, showUpdate, persistGlobal = false)
  }

  private fun disableDynamicCropForManualAspect(): Boolean {
    val wasActive = _mpvDynamicCrop.value
    if (playerPreferences.dynamicCrop.get()) setDynamicCrop(false, restoreAspect = false)
    return wasActive && !_mpvDynamicCrop.value
  }

  // The retained offsets are screen pixels. Normalize only after the new aspect is in place.
  private fun refreshRetainedMpvPan() {
    if (_videoPanX.value != 0f || _videoPanY.value != 0f) {
      applyMpvNormalizedPan(_videoPanX.value, _videoPanY.value, _videoZoom.value)
    }
  }

  private fun syncDynamicCrop() {
    val enabled = playerPreferences.dynamicCrop.get()
    if (isNativeEngineActive()) {
      _mpvDynamicCrop.value = false
      hostOrNull?.nativeSetDynamicCrop(enabled)
      return
    }
    val apply = enabled && PlaybackSession.state.value.readyForCrop &&
      !MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.DYNAMIC_CROP)
    if (apply) {
      if (PlaybackSession.getPropertyBoolean("keepaspect") != true) {
        PlaybackSession.setPropertyBoolean("keepaspect", true)
      }
      setMpvAspectPanscanIfChanged(0.0)
      setMpvAspectOverrideIfChanged(null)
    }
    _mpvDynamicCrop.value = apply
  }

  fun setDynamicCrop(enabled: Boolean, restoreAspect: Boolean = true) {
    if (enabled == playerPreferences.dynamicCrop.get()) return
    if (enabled) {
      if (!isNativeEngineActive() && MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.DYNAMIC_CROP)) return
      if (playerPreferences.autoCropBlackBars.get()) setAutoCropBlackBars(false)
    }
    val wasActive = _mpvDynamicCrop.value
    playerPreferences.dynamicCrop.set(enabled)
    syncDynamicCrop()
    if (wasActive && !enabled && restoreAspect) {
      restoreVideoAspect(_videoAspect.value.name, _currentAspectRatio.value.toFloat())
      refreshRetainedMpvPan()
    }
  }

  fun setAutoCropBlackBars(enabled: Boolean) {
    if (enabled) setDynamicCrop(false)
    playerPreferences.autoCropBlackBars.set(enabled)
    autoCropJob?.cancel()
    autoCropJob = null
    autoCropReadinessJob?.cancel()
    autoCropReadinessJob = null
    autoCropAnalyzedGeneration = -1L
    if (!enabled) {
      clearAutoCropProperty()
      _autoCropState.value = AutoCropState.IDLE
      return
    }
    if (MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.AUTO_CROP)) {
      _autoCropState.value = AutoCropState.UNSUPPORTED
      return
    }
    clearAutoCropProperty()
    scheduleAutoCropAnalysis(force = true)
  }

  private fun scheduleAutoCropAnalysis(force: Boolean = false) {
    if (isNativeEngineActive() || playerPreferences.dynamicCrop.get() || !playerPreferences.autoCropBlackBars.get()) return
    if (MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.AUTO_CROP)) {
      _autoCropState.value = AutoCropState.UNSUPPORTED
      return
    }

    val session = PlaybackSession.state.value
    if (session.phase !in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND)) {
      if (session.phase == PlaybackPhase.LOADING && autoCropReadinessJob?.isActive != true) {
        val expectedGeneration = session.generation
        _autoCropState.value = AutoCropState.ANALYZING
        autoCropReadinessJob =
          viewModelScope.launch {
            val readyState =
              withTimeoutOrNull(AUTO_CROP_READY_TIMEOUT_MS) {
                PlaybackSession.state.first { state ->
                  state.generation != expectedGeneration ||
                    state.phase in
                    setOf(
                      PlaybackPhase.READY,
                      PlaybackPhase.BACKGROUND,
                      PlaybackPhase.ERROR,
                      PlaybackPhase.IDLE,
                    )
                }
              }
            autoCropReadinessJob = null
            if (
              readyState?.generation == expectedGeneration &&
              readyState.phase in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND)
            ) {
              scheduleAutoCropAnalysis(force)
            } else if (PlaybackSession.isCurrentGeneration(expectedGeneration)) {
              _autoCropState.value = AutoCropState.ERROR
            }
          }
      }
      return
    }
    val generation = session.generation
    if (!force && autoCropAnalyzedGeneration == generation) return
    val source = runCatching { hostOrNull?.currentThumbnailSource() }.getOrNull()?.takeIf(String::isNotBlank)
    val durationSeconds = PlaybackSession.getPropertyDouble("duration") ?: preciseDuration.value.toDouble()
    val sourceWidth = PlaybackSession.getPropertyInt("video-params/w") ?: 0
    val sourceHeight = PlaybackSession.getPropertyInt("video-params/h") ?: 0
    val rotation = (PlaybackSession.getPropertyInt("video-params/rotate") ?: 0).mod(360)
    if (source == null || durationSeconds <= 0.0 || sourceWidth <= 0 || sourceHeight <= 0) {
      autoCropAnalyzedGeneration = generation
      _autoCropState.value = AutoCropState.UNSUPPORTED
      return
    }

    autoCropAnalyzedGeneration = generation
    autoCropJob?.cancel()
    _autoCropState.value = AutoCropState.ANALYZING
    val cacheKey = "$source|$sourceWidth|$sourceHeight|${durationSeconds.toLong()}"
    autoCropJob =
      viewModelScope.launch(Dispatchers.IO) {
        Log.i(TAG, "Auto-crop analyzing generation=$generation source=$source")
        val combined =
          autoCropResultCache.get(cacheKey)?.let { cached ->
            AutoCropSamples(listOf(cached, cached, cached), framesWereRotated = false)
          } ?: run {
            val positions = autoCropSamplePositions(source, durationSeconds)
            extractAutoCropSamples(source, positions)
          }
        val detected = combined?.let { AutoCropAnalyzer.combine(it.edges) }

        withContext(Dispatchers.Main) {
          if (!PlaybackSession.isCurrentGeneration(generation) || !playerPreferences.autoCropBlackBars.get()) {
            return@withContext
          }
          if (combined == null) {
            Log.w(TAG, "Auto-crop could not decode enough frames for generation=$generation")
            clearAutoCropProperty()
            _autoCropState.value = AutoCropState.ERROR
            return@withContext
          }
          if (detected == null) {
            Log.i(TAG, "Auto-crop found no persistent black bars for generation=$generation")
            clearAutoCropProperty()
            _autoCropState.value = AutoCropState.NO_BARS
            return@withContext
          }

          val sourceEdges =
            if (combined.framesWereRotated) {
              mapRotatedEdgesToSource(detected, rotation)
            } else {
              detected
            }
          val cropValue = buildAutoCropValue(sourceEdges, sourceWidth, sourceHeight)
          if (cropValue == null) {
            Log.i(TAG, "Auto-crop result was too small or unsafe for generation=$generation edges=$sourceEdges")
            clearAutoCropProperty()
            _autoCropState.value = AutoCropState.NO_BARS
            return@withContext
          }

          autoCropResultCache.put(cacheKey, sourceEdges)
          PlaybackSession.setPropertyString("video-crop", cropValue)
          Log.i(TAG, "Auto-crop applied generation=$generation crop=$cropValue edges=$sourceEdges")
          autoCropApplied = true
          _autoCropState.value = AutoCropState.APPLIED
        }
      }
  }

  private fun autoCropSamplePositions(
    source: String,
    durationSeconds: Double,
  ): List<Double> {
    val random = Random(source.hashCode())
    val start = durationSeconds * 0.05
    val span = durationSeconds * 0.90
    val segment = span / AUTO_CROP_SAMPLE_COUNT
    return List(AUTO_CROP_SAMPLE_COUNT) { index ->
      start + segment * (index + random.nextDouble(0.2, 0.8))
    }
  }

  private suspend fun extractAutoCropSamples(
    source: String,
    positionsSeconds: List<Double>,
  ): AutoCropSamples? {
    if (isAndroidReadableMediaSource(source)) {
      extractAutoCropWithRetriever(source, positionsSeconds)?.let { samples ->
        if (samples.size >= AUTO_CROP_MIN_VALID_SAMPLES) {
          return AutoCropSamples(samples, framesWereRotated = false)
        }
      }
    }

    val samples =
      positionsSeconds.mapNotNull { position ->
        currentCoroutineContext().ensureActive()
        val bitmap = PlaybackSession.grabThumbnailFast(source, position, AUTO_CROP_THUMBNAIL_SIZE, true)
        bitmap?.analyzeAndRecycle()
      }
    return samples.takeIf { it.size >= AUTO_CROP_MIN_VALID_SAMPLES }?.let {
      AutoCropSamples(it, framesWereRotated = true)
    }
  }

  private suspend fun extractAutoCropWithRetriever(
    source: String,
    positionsSeconds: List<Double>,
  ): List<AutoCropEdges>? =
    runCatching {
      val retriever = MediaMetadataRetriever()
      try {
        val uri = Uri.parse(source)
        when (uri.scheme?.lowercase()) {
          null, "" -> retriever.setDataSource(source)
          "file" -> retriever.setDataSource(uri.path ?: source)
          "content", "android.resource" -> retriever.setDataSource(appContext, uri)
          else -> return@runCatching null
        }
        val sourceWidth =
          retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
            ?: AUTO_CROP_THUMBNAIL_SIZE
        val sourceHeight =
          retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
            ?: AUTO_CROP_THUMBNAIL_SIZE
        val scale = AUTO_CROP_THUMBNAIL_SIZE.toDouble() / maxOf(sourceWidth, sourceHeight).coerceAtLeast(1)
        val targetWidth = (sourceWidth * scale).roundToInt().coerceAtLeast(2)
        val targetHeight = (sourceHeight * scale).roundToInt().coerceAtLeast(2)
        positionsSeconds.mapNotNull { position ->
          currentCoroutineContext().ensureActive()
          val timeUs = (position * 1_000_000.0).toLong()
          val bitmap =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
              retriever.getScaledFrameAtTime(
                timeUs,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                targetWidth,
                targetHeight,
              )
            } else {
              retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }
          bitmap?.analyzeAndRecycle()
        }
      } finally {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) retriever.close() else retriever.release()
      }
    }.getOrNull()

  private fun Bitmap.analyzeAndRecycle(): AutoCropEdges? =
    try {
      AutoCropAnalyzer.analyzeFrame(this)
    } finally {
      recycle()
    }

  private fun isAndroidReadableMediaSource(source: String): Boolean {
    val scheme = Uri.parse(source).scheme?.lowercase()
    return scheme.isNullOrBlank() || scheme in setOf("file", "content", "android.resource")
  }

  private fun mapRotatedEdgesToSource(
    edges: AutoCropEdges,
    rotation: Int,
  ): AutoCropEdges =
    when (rotation) {
      90 -> AutoCropEdges(left = edges.top, top = edges.right, right = edges.bottom, bottom = edges.left)
      180 -> AutoCropEdges(left = edges.right, top = edges.bottom, right = edges.left, bottom = edges.top)
      270 -> AutoCropEdges(left = edges.bottom, top = edges.left, right = edges.top, bottom = edges.right)
      else -> edges
    }

  private fun buildAutoCropValue(
    edges: AutoCropEdges,
    sourceWidth: Int,
    sourceHeight: Int,
  ): String? {
    fun evenFloor(value: Float): Int = (value.toInt().coerceAtLeast(0) / 2) * 2

    val left = evenFloor(edges.left * sourceWidth)
    val top = evenFloor(edges.top * sourceHeight)
    val right = evenFloor(edges.right * sourceWidth)
    val bottom = evenFloor(edges.bottom * sourceHeight)
    val width = evenFloor((sourceWidth - left - right).toFloat())
    val height = evenFloor((sourceHeight - top - bottom).toFloat())
    if (width < sourceWidth / 2 || height < sourceHeight / 2) return null
    if (sourceWidth - width < 4 && sourceHeight - height < 4) return null
    return "${width}x$height+$left+$top"
  }

  private fun clearAutoCropProperty() {
    PlaybackSession.setPropertyString("video-crop", "")
    autoCropApplied = false
  }

  private fun refreshStretchAspectAfterCropChange() {
    if (_mpvDynamicCrop.value) return
    if (playerPreferences.rememberVideoAspectPerVideo.get()) return
    if (playerPreferences.lastCustomAspectRatio.get() > 0f) return
    if (playerPreferences.lastVideoAspect.get() != VideoAspect.Stretch) return
    changeVideoAspect(VideoAspect.Stretch, showUpdate = false)
  }

  // ==================== Screen Rotation ====================

  fun cycleScreenRotations() {
    val attachedHost = hostOrNull ?: return
    if (isAudioOnly.value) {
      attachedHost.onManualOrientationOverride()
      attachedHost.hostRequestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
      return
    }
    // Temporarily cycle orientation WITHOUT modifying preferences
    // Preferences remain the single source of truth and will be reapplied on next video
    val nextOrientation = when (attachedHost.hostRequestedOrientation) {
      ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
      ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE,
      ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
      -> {
        ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
      }
      else -> {
        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
      }
    }
    // Mark the tap before assigning requestedOrientation. On some devices the configuration
    // callback is delivered synchronously and would otherwise reapply the video aspect first.
    attachedHost.onManualOrientationOverride()
    attachedHost.hostRequestedOrientation = nextOrientation
  }

  // ==================== Lua Invocation Handling ====================

  fun handleLuaInvocation(
    property: String,
    value: String,
  ) {
    val data = value.removeSurrounding("\"").ifEmpty { return }

    when (property.substringAfterLast("/")) {
      "show_text" -> playerUpdate.value = PlayerUpdates.ShowText(data)
      "toggle_ui" -> handleToggleUI(data)
      "show_panel" -> handleShowPanel(data)
      "seek_to_with_text" -> {
        val (seekValue, text) = data.split("|", limit = 2)
        seekToWithText(seekValue.toInt(), text)
      }
      "seek_by_with_text" -> {
        val (seekValue, text) = data.split("|", limit = 2)
        seekByWithText(seekValue.toInt(), text)
      }
      "seek_by" -> seekByWithText(data.toInt(), null)
      "seek_to" -> seekToWithText(data.toInt(), null)
      "software_keyboard" -> handleSoftwareKeyboard(data)
      // Curl bridge: dispatch the HTTP request asynchronously; response is written
      // back to user-data/Mpv∞/curl_response for the script to observe.
      "curl_request" -> scriptCurlBridge.handleRequest(data)
    }

    // Do not clear curl_request or curl_response here:
    //  - curl_request is consumed asynchronously by the bridge.
    //  - curl_response is written by the bridge and must remain readable
    //    until the script's observe_property callback fires.
    if (property.substringAfterLast("/") !in listOf("curl_request", "curl_response")) {
      PlaybackSession.setPropertyString(property, "")
    }
  }

  private fun handleToggleUI(data: String) {
    when (data) {
      "show" -> showControls()
      "toggle" -> if (controlsShown.value) hideControls() else showControls()
      "hide" -> {
        sheetShown.value = Sheets.None
        panelShown.value = Panels.None
        hideControls()
      }
    }
  }

  private fun handleShowPanel(data: String) {
    when (data) {
      "frame_navigation" -> {
        sheetShown.value = Sheets.FrameNavigation
      }
      else -> {
        panelShown.value =
          when (data) {
            "subtitle_settings" -> Panels.SubtitleSettings
            "subtitle_delay" -> Panels.SubtitleDelay
            "audio_delay" -> Panels.AudioDelay
            "video_filters" -> Panels.VideoFilters
            "lua_scripts" -> Panels.LuaScripts
            "hdr_screen_output" -> Panels.HdrScreenOutput
            else -> Panels.None
          }
      }
    }
  }

  private fun handleSoftwareKeyboard(data: String) {
    when (data) {
      "show" -> forceShowSoftwareKeyboard()
      "hide" -> forceHideSoftwareKeyboard()
      "toggle" ->
        if (!inputMethodManager.isActive) {
          forceShowSoftwareKeyboard()
        } else {
          forceHideSoftwareKeyboard()
        }
    }
  }

  @Suppress("DEPRECATION")
  private fun forceShowSoftwareKeyboard() {
    inputMethodManager.toggleSoftInput(InputMethodManager.SHOW_FORCED, 0)
  }

  @Suppress("DEPRECATION")
  private fun forceHideSoftwareKeyboard() {
    inputMethodManager.toggleSoftInput(InputMethodManager.SHOW_IMPLICIT, 0)
  }

  // ==================== Gesture Handling ====================

  fun handleLeftDoubleTap() {
    when (gesturePreferences.leftSingleActionGesture.get()) {
      SingleActionGesture.Seek -> leftSeek()
      SingleActionGesture.PlayPause -> pauseUnpause()
      SingleActionGesture.Custom ->
        viewModelScope.launch(Dispatchers.IO) {
          PlaybackSession.command("keypress", CustomKeyCodes.DoubleTapLeft.keyCode)
        }
      SingleActionGesture.None -> {}
    }
  }

  fun handleCenterDoubleTap() {
    when (gesturePreferences.centerSingleActionGesture.get()) {
      SingleActionGesture.PlayPause -> pauseUnpause()
      SingleActionGesture.Custom ->
        viewModelScope.launch(Dispatchers.IO) {
          PlaybackSession.command("keypress", CustomKeyCodes.DoubleTapCenter.keyCode)
        }
      SingleActionGesture.Seek, SingleActionGesture.None -> {}
    }
  }

  fun handleCenterSingleTap() {
    when (gesturePreferences.centerSingleActionGesture.get()) {
      SingleActionGesture.PlayPause -> pauseUnpause()
      SingleActionGesture.Custom ->
        viewModelScope.launch(Dispatchers.IO) {
          PlaybackSession.command("keypress", CustomKeyCodes.DoubleTapCenter.keyCode)
        }
      SingleActionGesture.Seek, SingleActionGesture.None -> {}
    }
  }

  fun handleRightDoubleTap() {
    when (gesturePreferences.rightSingleActionGesture.get()) {
      SingleActionGesture.Seek -> rightSeek()
      SingleActionGesture.PlayPause -> pauseUnpause()
      SingleActionGesture.Custom ->
        viewModelScope.launch(Dispatchers.IO) {
          PlaybackSession.command("keypress", CustomKeyCodes.DoubleTapRight.keyCode)
        }
      SingleActionGesture.None -> {}
    }
  }

  fun handleMediaPrevious() {
    when (gesturePreferences.mediaPreviousGesture.get()) {
      SingleActionGesture.Seek -> leftSeek()
      SingleActionGesture.PlayPause -> pauseUnpause()
      SingleActionGesture.Custom ->
        viewModelScope.launch(Dispatchers.IO) {
          PlaybackSession.command("keypress", CustomKeyCodes.MediaPrevious.keyCode)
        }
      SingleActionGesture.None -> {}
    }
  }

  fun handleMediaPlayPause() {
    when (gesturePreferences.mediaPlayGesture.get()) {
      SingleActionGesture.PlayPause -> pauseUnpause()
      SingleActionGesture.Custom ->
        viewModelScope.launch(Dispatchers.IO) {
          PlaybackSession.command("keypress", CustomKeyCodes.MediaPlay.keyCode)
        }
      SingleActionGesture.Seek,
      SingleActionGesture.None,
      -> {}
    }
  }

  fun handleMediaNext() {
    when (gesturePreferences.mediaNextGesture.get()) {
      SingleActionGesture.Seek -> rightSeek()
      SingleActionGesture.PlayPause -> pauseUnpause()
      SingleActionGesture.Custom ->
        viewModelScope.launch(Dispatchers.IO) {
          PlaybackSession.command("keypress", CustomKeyCodes.MediaNext.keyCode)
        }
      SingleActionGesture.None -> {}
    }
  }

  // ==================== Video Zoom ====================

  fun setVideoZoom(zoom: Float) {
    val clampedZoom = zoom.coerceIn(VideoZoomPanMath.MIN_ZOOM, VideoZoomPanMath.MAX_ZOOM)
    val attachedHost = hostOrNull
    if (attachedHost?.isNativeEngineActive() == true) {
      _videoZoom.value = clampedZoom
      attachedHost.nativeSetZoom(clampedZoom)
      return
    }
    if (MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.VIDEO_ZOOM)) {
      _videoZoom.value = 0f
      return
    }
    _videoZoom.value = clampedZoom
    runCatching { PlaybackSession.setPropertyDouble("video-zoom", clampedZoom.toDouble()) }
    if (_videoPanX.value != 0f || _videoPanY.value != 0f) {
      applyMpvNormalizedPan(_videoPanX.value, _videoPanY.value, clampedZoom)
    }
  }

  // Video pan (for pan & zoom feature)
  private val _videoPanX = MutableStateFlow(0f)
  val videoPanX: StateFlow<Float> = _videoPanX.asStateFlow()

  private val _videoPanY = MutableStateFlow(0f)
  val videoPanY: StateFlow<Float> = _videoPanY.asStateFlow()

  fun setVideoPan(
    x: Float,
    y: Float,
  ) {
    val attachedHost = hostOrNull
    if (attachedHost?.isNativeEngineActive() == true) {
      _videoPanX.value = x
      _videoPanY.value = y
      attachedHost.nativeSetPan(x, y)
      return
    }
    applyMpvNormalizedPan(x, y, _videoZoom.value)
  }

  fun setVideoZoomAndPan(
    zoom: Float,
    x: Float,
    y: Float,
  ) {
    val clampedZoom = zoom.coerceIn(VideoZoomPanMath.MIN_ZOOM, VideoZoomPanMath.MAX_ZOOM)
    val attachedHost = hostOrNull
    if (attachedHost?.isNativeEngineActive() == true) {
      _videoZoom.value = clampedZoom
      _videoPanX.value = x
      _videoPanY.value = y
      attachedHost.nativeSetZoomAndPan(clampedZoom, x, y)
      return
    }
    if (!MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.VIDEO_ZOOM)) {
      _videoZoom.value = clampedZoom
      runCatching { PlaybackSession.setPropertyDouble("video-zoom", clampedZoom.toDouble()) }
    } else {
      _videoZoom.value = 0f
    }
    applyMpvNormalizedPan(x, y, _videoZoom.value)
  }

  private fun applyMpvNormalizedPan(
    x: Float,
    y: Float,
    zoom: Float,
  ) {
    val width = PlaybackSession.getPropertyInt("osd-width")?.takeIf { it > 0 }?.toFloat()
      ?: PlaybackSession.getPropertyInt("width")?.takeIf { it > 0 }?.toFloat()
      ?: 1f
    val height = PlaybackSession.getPropertyInt("osd-height")?.takeIf { it > 0 }?.toFloat()
      ?: PlaybackSession.getPropertyInt("height")?.takeIf { it > 0 }?.toFloat()
      ?: 1f
    val sourceAspect =
      VideoAspectGeometry.currentEffectiveDisplayAspect()
        ?: runCatching { PlaybackSession.getPropertyDouble("video-params/aspect") }.getOrNull()
    val cropScale = activeMpvCropScale
    val (renderedWidth, renderedHeight) =
      VideoZoomPanMath.renderedVideoDimensions(
        viewportWidth = width,
        viewportHeight = height,
        videoAspect = _videoAspect.value,
        customAspectRatio = _currentAspectRatio.value,
        sourceAspect = sourceAspect,
        cropScale = cropScale,
      )
    // Ambient glow scales the picture via video-scale-x/y; mpv applies the pan extent over the
    // scaled size, so clamp and normalize against the live scaled dimensions.
    val scaleX = runCatching { PlaybackSession.getPropertyDouble("video-scale-x") }.getOrNull()
      ?.takeIf { it.isFinite() && it > 0.0 }?.toFloat() ?: 1f
    val scaleY = runCatching { PlaybackSession.getPropertyDouble("video-scale-y") }.getOrNull()
      ?.takeIf { it.isFinite() && it > 0.0 }?.toFloat() ?: 1f
    val scaledWidth = renderedWidth * scaleX
    val scaledHeight = renderedHeight * scaleY
    val effectiveZoom =
      runCatching { PlaybackSession.getPropertyDouble("video-zoom") }.getOrNull()
        ?.takeIf { it.isFinite() }?.toFloat() ?: zoom
    // Keep the unzoomed buffer centered when automatic sampling resumes.
    val center = cropScale != null && effectiveZoom <= 0f
    val (clampedX, clampedY) =
      VideoZoomPanMath.clampPan(
        panX = if (center) 0f else x,
        panY = if (center) 0f else y,
        zoom = effectiveZoom,
        viewportWidth = width,
        viewportHeight = height,
        contentWidth = scaledWidth,
        contentHeight = scaledHeight,
      )
    val panXOwned = MpvConfigOverridePolicy.isOwnedByMpvConf("video-pan-x")
    val panYOwned = MpvConfigOverridePolicy.isOwnedByMpvConf("video-pan-y")
    val panX = if (panXOwned) 0.0 else VideoZoomPanMath.screenPanToMpvNormalized(clampedX, effectiveZoom, scaledWidth)
    val panY = if (panYOwned) 0.0 else VideoZoomPanMath.screenPanToMpvNormalized(clampedY, effectiveZoom, scaledHeight)
    _videoPanX.value = if (panXOwned) 0f else clampedX
    _videoPanY.value = if (panYOwned) 0f else clampedY
    runCatching {
      PlaybackSession.setPropertyDouble("video-pan-x", panX)
      PlaybackSession.setPropertyDouble("video-pan-y", panY)
    }
  }

  fun applyVideoFilterConfig(config: NativeVideoFilterConfig) {
    val attachedHost = hostOrNull
    if (attachedHost?.isNativeEngineActive() == true) {
      attachedHost.nativeApplyVideoFilters(config)
      return
    }
    runCatching {
      PlaybackSession.setPropertyInt("brightness", config.brightness)
      PlaybackSession.setPropertyInt("saturation", config.saturation)
      PlaybackSession.setPropertyInt("contrast", config.contrast)
      PlaybackSession.setPropertyInt("gamma", config.gamma)
      PlaybackSession.setPropertyInt("hue", config.hue)
      PlaybackSession.setPropertyInt("sharpen", config.sharpness)
    }
  }

  fun resetVideoPan() {
    setVideoPan(0f, 0f)
  }

  fun resetVideoZoom() {
    setVideoZoom(0f)
    resetVideoPan()
  }

  // ==================== Frame Navigation ====================

  fun updateFrameInfo() {
    _currentFrame.value = PlaybackSession.getPropertyInt("estimated-frame-number") ?: 0

    val estimatedFrameCount =
      PlaybackSession
        .getPropertyInt("estimated-frame-count")
        ?.takeIf { it > 0 }
    val durationValue = PlaybackSession.getPropertyDouble("duration") ?: 0.0
    val fps =
      PlaybackSession.getPropertyDouble("container-fps")
        ?: PlaybackSession.getPropertyDouble("estimated-vf-fps")
        ?: 0.0

    _totalFrames.value =
      estimatedFrameCount
        ?: if (durationValue > 0 && fps > 0) {
          (durationValue * fps).toInt()
        } else {
          0
        }
  }

  fun seekToFrame(
    targetFrame: Int,
    totalFrames: Int,
    finished: Boolean,
  ) {
    val durationSeconds =
      PlaybackSession
        .getPropertyDouble("duration")
        ?.takeIf { it.isFinite() && it > 0.0 }
        ?: currentDurationSeconds().takeIf { it.isFinite() && it > 0.0 }
        ?: return
    val frameCount =
      PlaybackSession
        .getPropertyInt("estimated-frame-count")
        ?.takeIf { it > 0 }
        ?: totalFrames.takeIf { it > 0 }
        ?: return
    val lastFrame = (frameCount - 1).coerceAtLeast(0)
    val clampedFrame = targetFrame.coerceIn(0, lastFrame)
    val requestedPosition = clampedFrame.toDouble() * durationSeconds / frameCount
    val loopA = _abLoopState.value.a
    val loopB = _abLoopState.value.b
    val targetPosition =
      if (loopA != null && loopB != null) {
        requestedPosition.coerceIn(minOf(loopA, loopB), maxOf(loopA, loopB))
      } else {
        requestedPosition
      }
    val effectiveTargetFrame =
      if (targetPosition == requestedPosition) {
        clampedFrame
      } else {
        kotlin.math
          .round(targetPosition * frameCount / durationSeconds)
          .toInt()
          .coerceIn(0, lastFrame)
      }

    if (!finished) {
      seekPreviewTo(targetPosition.toFloat())
      return
    }

    cancelSeekPreview()
    cancelFrameSeek()
    frameSeekJob =
      viewModelScope.launch(Dispatchers.IO) {
        seekCoalesceJob?.cancel()
        pendingSeekOffset = 0
        if (PlaybackSession.getPropertyBoolean("pause") != true) {
          PlaybackSession.setPropertyBoolean("pause", true)
          withContext(Dispatchers.Main) { hostOrNull?.abandonAudioFocus() }
        }

        var refinedPosition = targetPosition
        var remainingFrameDelta: Int? = null
        var exactPassCount = 0
        while (exactPassCount < FRAME_SEEK_EXACT_PASSES) {
          exactPassCount += 1
          PlaybackSession.command("seek", refinedPosition.toString(), "absolute+exact")
          awaitFrameSeekSettled()
          val observedFrame = PlaybackSession.getPropertyInt("estimated-frame-number") ?: break
          remainingFrameDelta = effectiveTargetFrame - observedFrame
          if (kotlin.math.abs(remainingFrameDelta) <= FRAME_SEEK_MAX_CORRECTION_STEPS) break
          refinedPosition =
            (refinedPosition + remainingFrameDelta.toDouble() * durationSeconds / frameCount)
              .coerceIn(0.0, durationSeconds)
        }

        val correctedFrames =
          remainingFrameDelta
            ?.takeIf { kotlin.math.abs(it) <= FRAME_SEEK_MAX_CORRECTION_STEPS }
            ?.let { frameDelta ->
              repeat(kotlin.math.abs(frameDelta)) {
                PlaybackSession.command(
                  "no-osd",
                  if (frameDelta > 0) "frame-step" else "frame-back-step",
                )
                delay(FRAME_SEEK_CORRECTION_INTERVAL_MS)
              }
              kotlin.math.abs(frameDelta)
            }
            ?: 0
        if (correctedFrames > 0) delay(FRAME_SEEK_CORRECTION_SETTLE_MS)

        updateFrameInfo()
        val actualPosition = PlaybackSession.getPropertyDouble("time-pos") ?: refinedPosition
        syncplayManager.updatePlayerState(actualPosition, true, doSeek = true)
      }
  }

  fun cancelFrameSeek() {
    frameSeekJob?.cancel()
    frameSeekJob = null
  }

  private suspend fun awaitFrameSeekSettled() {
    var observedSeeking = false
    for (poll in 0 until FRAME_SEEK_MAX_SETTLE_POLLS) {
      val seeking = PlaybackSession.getPropertyBoolean("seeking") == true
      observedSeeking = observedSeeking || seeking
      if (!seeking && (observedSeeking || poll >= FRAME_SEEK_MIN_SETTLE_POLLS)) return
      delay(FRAME_SEEK_POLL_INTERVAL_MS)
    }
  }

  fun toggleFrameNavigationExpanded() {
    val wasExpanded = _isFrameNavigationExpanded.value
    _isFrameNavigationExpanded.update { !it }
    // Update frame info and pause when expanding (going from false to true)
    if (!wasExpanded) {
      // Pause the video if it's playing
      if (paused != true) {
        pauseUnpause()
      }
      updateFrameInfo()
      showFrameInfoOverlay()
      resetFrameNavigationTimer()
    } else {
      // Cancel timer when manually collapsing
      frameNavigationCollapseJob?.cancel()
    }
  }

  private fun showFrameInfoOverlay() {
    playerUpdate.value = PlayerUpdates.FrameInfo(_currentFrame.value, _totalFrames.value)
  }

  fun frameStepForward() {
    viewModelScope.launch(Dispatchers.IO) {
      if (paused != true) {
        pauseUnpause()
        delay(50)
      }
      PlaybackSession.command("no-osd", "frame-step")
      delay(100)
      updateFrameInfo()
      withContext(Dispatchers.Main) {
        showFrameInfoOverlay()
        // Reset the inactivity timer
        resetFrameNavigationTimer()
      }
    }
  }

  fun frameStepBackward() {
    viewModelScope.launch(Dispatchers.IO) {
      if (paused != true) {
        pauseUnpause()
        delay(50)
      }
      PlaybackSession.command("no-osd", "frame-back-step")
      delay(100)
      updateFrameInfo()
      withContext(Dispatchers.Main) {
        showFrameInfoOverlay()
        // Reset the inactivity timer
        resetFrameNavigationTimer()
      }
    }
  }

  private var frameNavigationCollapseJob: Job? = null

  fun resetFrameNavigationTimer() {
    frameNavigationCollapseJob?.cancel()
    frameNavigationCollapseJob =
      viewModelScope.launch {
        delay(10000) // 10 seconds
        if (_isFrameNavigationExpanded.value) {
          _isFrameNavigationExpanded.value = false
        }
      }
  }

  private val snapshotInFlight = java.util.concurrent.atomic.AtomicBoolean(false)

  private fun buildNativeScreenshotMetadata(): ScreenshotMetadata {
    val item = PlaybackSession.queue.value.currentItem
    val uriPath = item?.originalUri?.substringBefore('?')?.substringBefore('#')
    val leaf = uriPath?.substringAfterLast('/')?.let { runCatching { Uri.decode(it) }.getOrDefault(it) }
    val resolvedName = leaf?.takeIf { it.isNotBlank() } ?: item?.title?.takeIf { it.isNotBlank() }
    return ScreenshotMetadata(
      filename = resolvedName,
      filenameNoExt = resolvedName?.substringBeforeLast('.')?.takeIf { it.isNotBlank() },
      mediaTitle = item?.title ?: currentMediaTitle.takeIf { it.isNotBlank() },
      path = uriPath,
      positionSeconds = nativePlaybackPositionSeconds().coerceAtLeast(0.0),
    )
  }

  fun takeSnapshot(context: Context) {
    if (!snapshotInFlight.compareAndSet(false, true)) return
    val useNative = isNativeEngineActive()
    val metadata = if (useNative) buildNativeScreenshotMetadata() else null
    val includeSubtitles = playerPreferences.includeSubtitlesInSnapshot.get()
    val settings = ScreenshotSettings.fromPreferences(playerPreferences)
    _isSnapshotLoading.value = true
    viewModelScope.launch(Dispatchers.IO) {
      try {
        val saved =
          ScreenshotSaver
            .save(
              context = context,
              settings = settings,
              includeSubtitles = includeSubtitles,
              useNativeCapture = useNative,
              metadata = metadata,
            ).getOrThrow()
        withContext(Dispatchers.Main) {
          Toast
            .makeText(
              context,
              ScreenshotSaver.formatSavedToastMessage(context, saved),
              Toast.LENGTH_SHORT,
            ).show()
        }
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Exception) {
        withContext(Dispatchers.Main) {
          Toast
            .makeText(
              context,
              context.getString(
                R.string.toast_failed_to_save_snapshot,
                e.message ?: context.getString(R.string.generic_unknown_error),
              ),
              Toast.LENGTH_LONG,
            ).show()
        }
      } finally {
        _isSnapshotLoading.value = false
        snapshotInFlight.set(false)
      }
    }
  }

  // ==================== Playlist Management ====================

  fun hasPlaylistSupport(): Boolean = PlaybackSession.queue.value.isExplicitQueue

  fun getPlaylistInfo(): String? {
    val queue = PlaybackSession.queue.value
    if (!queue.isExplicitQueue || queue.currentIndex !in queue.items.indices) return null
    return "${queue.currentIndex + 1}/${queue.items.size}"
  }

  fun isPlaylistM3U(): Boolean = PlaybackSession.queue.value.isM3u

  fun getPlaylistTotalCount(): Int = PlaybackSession.queue.value.items.size

  fun getPlaylistData(): List<app.infinity.mpvz.ui.player.controls.components.sheets.PlaylistItem>? {
    val queue = PlaybackSession.queue.value
    if (!queue.isExplicitQueue || queue.items.isEmpty()) return null

    // Get current video progress
    val currentPos = pos ?: 0
    val currentDuration = duration ?: 0
    val currentProgress =
      if (currentDuration > 0) {
        ((currentPos.toFloat() / currentDuration.toFloat()) * 100f).coerceIn(0f, 100f)
      } else {
        0f
      }

    return queue.items.mapIndexed { index, item ->
      val uri = PlaybackUriPolicy.playableUri(item.originalUri)
      val title = item.title?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment.orEmpty()
      val resolvedUri =
        if (uri.scheme == "content") {
          uri.extractLocalPath()?.let { Uri.fromFile(File(it)) } ?: uri
        } else {
          uri
        }
      val localPath = uri.extractLocalPath() ?: if (uri.scheme == "file") uri.path else null
      val path = localPath ?: resolvedUri.path?.takeIf { File(it).exists() } ?: resolvedUri.toString()
      val isAudio =
        path
          .substringBefore('?')
          .substringBefore('#')
          .substringAfterLast('.', "")
          .lowercase() in FileTypeUtils.AUDIO_EXTENSIONS ||
          resolvedUri.toString().lowercase().contains("audio") ||
          uri.toString().lowercase().contains("audio")
      val isCurrentlyPlaying = index == queue.currentIndex

      // Try to get from cache first (synchronized access)
      val cacheKey = resolvedUri.toString()
      val extractedDuration =
        item.durationSeconds
          ?.takeIf { seconds -> seconds > 0 }
          ?.let { seconds -> formatDuration(seconds * 1000L) }
          .orEmpty()
      val (durationStr, resolutionStr) =
        synchronized(metadataCache) { metadataCache[cacheKey] }
          ?: (extractedDuration to "")

      app.infinity.mpvz.ui.player.controls.components.sheets.PlaylistItem(
        uri = resolvedUri,
        title = title,
        artist = item.artist.orEmpty(),
        index = index,
        isPlaying = isCurrentlyPlaying,
        path = path,
        progressPercent = if (isCurrentlyPlaying) currentProgress else 0f,
        isWatched = isCurrentlyPlaying && currentProgress >= 95f,
        duration = durationStr,
        resolution = resolutionStr,
        isAudio = isAudio,
        tvgLogo = item.artworkUri.orEmpty(),
        networkConnectionId = item.networkSource?.connectionId,
        networkPath = item.networkSource?.relativePath.orEmpty(),
      )
    }
  }

  private fun getVideoMetadata(uri: Uri): Pair<String, String> {
    val resolvedUri =
      if (uri.scheme == "content") {
        uri.extractLocalPath()?.let { Uri.fromFile(File(it)) } ?: uri
      } else {
        uri
      }

    // Remote queue items use their authenticated thumbnail path instead of local metadata APIs.
    val scheme = resolvedUri.scheme?.lowercase()
    if (scheme == "http" ||
      scheme == "https" ||
      scheme == "rtmp" ||
      scheme == "rtsp" ||
      scheme == "ftp" ||
      scheme == "sftp" ||
      scheme == "smb" ||
      scheme == "davs" ||
      scheme == "mms" ||
      scheme == NetworkPlaybackUri.SCHEME
    ) {
      return "" to ""
    }

    // Skip M3U/M3U8 files
    val uriString = resolvedUri.toString().lowercase()
    if (uriString.contains(".m3u8") || uriString.contains(".m3u")) {
      return "" to ""
    }

    // Magnet and raw torrent sources have no retrievable metadata; probing them blocks for the
    // metadata timeout before failing ("could not access magnet:...").
    if (scheme == "magnet" || uriString.startsWith("magnet:") || uriString.endsWith(".torrent")) {
      return "" to ""
    }

    // Try MediaStore first (much faster - uses cached values)
    val mediaStoreMetadata = getVideoMetadataFromMediaStore(resolvedUri)
    if (mediaStoreMetadata != null) {
      return mediaStoreMetadata
    }

    // Fallback to MediaMetadataRetriever only if MediaStore fails
    val retriever = android.media.MediaMetadataRetriever()
    return try {
      // For file:// URIs, use the path directly (faster)
      if (resolvedUri.scheme == "file") {
        retriever.setDataSource(resolvedUri.path)
      } else {
        // For content:// URIs, use context
        retriever.setDataSource(appContext, resolvedUri)
      }

      // Get duration
      val durationMs = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
      val durationStr =
        if (durationMs != null) {
          formatDuration(durationMs.toLong())
        } else {
          ""
        }

      // Get resolution
      val width = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
      val height = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
      val resolutionStr =
        if (width != null && height != null) {
          "${width}x$height"
        } else {
          ""
        }

      durationStr to resolutionStr
    } catch (e: Exception) {
      android.util.Log.e("PlayerViewModel", "Failed to get video metadata for $resolvedUri", e)
      "" to ""
    } finally {
      try {
        retriever.release()
      } catch (e: Exception) {
        // Ignore release errors
      }
    }
  }

  /**
   * Get video metadata from MediaStore (fast - uses cached system values).
   * Returns null if the video is not found in MediaStore.
   */
  private fun getVideoMetadataFromMediaStore(uri: Uri): Pair<String, String>? {
    return try {
      val projection =
        arrayOf(
          android.provider.MediaStore.Video.Media.DURATION,
          android.provider.MediaStore.Video.Media.WIDTH,
          android.provider.MediaStore.Video.Media.HEIGHT,
          android.provider.MediaStore.Video.Media.DATA,
        )

      // Determine the query URI based on the input URI scheme
      val queryUri =
        when (uri.scheme) {
          "content" -> {
            // If it's already a content URI, use it directly
            if (uri.toString().startsWith(
                android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                  .toString(),
              )
            ) {
              uri
            } else {
              // Try to find by path if available
              null
            }
          }
          "file" -> {
            // For file:// URIs, query by path
            null
          }
          else -> null
        }

      // Query by URI if we have a content URI
      if (queryUri != null) {
        appContext.contentResolver
          .query(
            queryUri,
            projection,
            null,
            null,
            null,
          )?.use { cursor ->
            if (cursor.moveToFirst()) {
              val durationColumn = cursor.getColumnIndex(android.provider.MediaStore.Video.Media.DURATION)
              val widthColumn = cursor.getColumnIndex(android.provider.MediaStore.Video.Media.WIDTH)
              val heightColumn = cursor.getColumnIndex(android.provider.MediaStore.Video.Media.HEIGHT)

              val durationMs = if (durationColumn >= 0) cursor.getLong(durationColumn) else 0L
              val width = if (widthColumn >= 0) cursor.getInt(widthColumn) else 0
              val height = if (heightColumn >= 0) cursor.getInt(heightColumn) else 0

              val durationStr = formatDuration(durationMs)

              val resolutionStr =
                if (width > 0 && height > 0) {
                  "${width}x$height"
                } else {
                  ""
                }

              return durationStr to resolutionStr
            }
          }
      }

      // Query by file path if we have a file:// URI or content URI without direct match
      val filePath =
        when (uri.scheme) {
          "file" -> uri.path
          "content" -> {
            // Try to get the file path from content URI
            appContext.contentResolver
              .query(
                uri,
                arrayOf(android.provider.MediaStore.Video.Media.DATA),
                null,
                null,
                null,
              )?.use { cursor ->
                if (cursor.moveToFirst()) {
                  val dataColumn = cursor.getColumnIndex(android.provider.MediaStore.Video.Media.DATA)
                  if (dataColumn >= 0) cursor.getString(dataColumn) else null
                } else {
                  null
                }
              }
          }
          else -> null
        }

      if (filePath != null) {
        val selection = "${android.provider.MediaStore.Video.Media.DATA} = ?"
        val selectionArgs = arrayOf(filePath)

        appContext.contentResolver
          .query(
            android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            null,
          )?.use { cursor ->
            if (cursor.moveToFirst()) {
              val durationColumn = cursor.getColumnIndex(android.provider.MediaStore.Video.Media.DURATION)
              val widthColumn = cursor.getColumnIndex(android.provider.MediaStore.Video.Media.WIDTH)
              val heightColumn = cursor.getColumnIndex(android.provider.MediaStore.Video.Media.HEIGHT)

              val durationMs = if (durationColumn >= 0) cursor.getLong(durationColumn) else 0L
              val width = if (widthColumn >= 0) cursor.getInt(widthColumn) else 0
              val height = if (heightColumn >= 0) cursor.getInt(heightColumn) else 0

              val durationStr = formatDuration(durationMs)

              val resolutionStr =
                if (width > 0 && height > 0) {
                  "${width}x$height"
                } else {
                  ""
                }

              return durationStr to resolutionStr
            }
          }
      }

      null
    } catch (e: Exception) {
      android.util.Log.w(
        "PlayerViewModel",
        "Failed to get metadata from MediaStore for $uri, will try MediaMetadataRetriever",
        e,
      )
      null
    }
  }

  /**
   * Format duration in milliseconds to hh:mm:ss or mm:ss format
   */
  private fun formatDuration(durationMs: Long): String {
    if (durationMs <= 0) return ""

    val totalSeconds = durationMs / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60

    return if (hours > 0) {
      String.format("%d:%02d:%02d", hours, minutes, seconds)
    } else {
      String.format("%d:%02d", minutes, seconds)
    }
  }

  fun playPlaylistItem(index: Int) {
    hostOrNull?.playQueueItem(index)
  }

  fun reorderPlaylistItem(
    from: Int,
    to: Int,
  ) {
    hostOrNull?.reorderQueueItem(from, to)
  }

  /**
   * Refreshes the playlist items to update the currently playing indicator.
   * Called when a new video starts playing to update the playlist UI.
   */
  fun refreshPlaylistItems(forceMetadata: Boolean = sheetShown.value == Sheets.Playlist) {
    viewModelScope.launch(Dispatchers.IO) {
      val updatedItems = getPlaylistData()
      if (updatedItems != null) {
        // Clear cache if playlist size changed
        if (_playlistItems.value.size != updatedItems.size) {
          metadataCache.evictAll()
        }

        _playlistItems.value = updatedItems

        if (forceMetadata) {
          // Load metadata only when the playlist sheet is actually in use.
          loadPlaylistMetadataAsync(updatedItems)
        }
      }
    }
  }

  /**
   * Loads metadata for all playlist items asynchronously in the background.
   * Updates the playlist items as metadata becomes available.
   * Uses batched updates to avoid O(n²) complexity with large playlists.
   * Skips metadata extraction for M3U playlists (network streams).
   */
  private fun loadPlaylistMetadataAsync(
    items: List<app.infinity.mpvz.ui.player.controls.components.sheets.PlaylistItem>,
  ) {
    playlistMetadataJob?.cancel()
    playlistMetadataJob =
      viewModelScope.launch(Dispatchers.IO) {
        // Skip metadata extraction for M3U playlists only if they contain network streams
        val queue = PlaybackSession.queue.value
        if (queue.isM3u) {
          val hasNetworkStreams =
            queue.items.any { item ->
              val uri = Uri.parse(NetworkPlaybackUri.normalize(item.originalUri))
              val scheme = uri.scheme?.lowercase()
              scheme == "http" ||
                scheme == "https" ||
                scheme == "davs" ||
                scheme == "smb" ||
                scheme == "ftp" ||
                scheme == "sftp"
            }
          if (hasNetworkStreams) {
            Log.d(TAG, "Skipping metadata extraction for M3U playlist with network streams")
            return@launch
          }
        }

        val metadataItems =
          if (items.size <= PLAYLIST_METADATA_PREFETCH_LIMIT) {
            items
          } else {
            val currentIndex = queue.currentIndex.coerceIn(0, items.lastIndex)
            val startIndex = maxOf(0, currentIndex - PLAYLIST_METADATA_PREFETCH_RADIUS)
            val endIndex = minOf(items.lastIndex, currentIndex + PLAYLIST_METADATA_PREFETCH_RADIUS)
            items.subList(startIndex, endIndex + 1)
          }.filter { item -> queue.items.getOrNull(item.index)?.durationSeconds == null }

        // Limit concurrent metadata extraction to avoid overwhelming resources
        val batchSize = 5
        metadataItems.chunked(batchSize).forEach { batch ->
          val updates = mutableMapOf<String, Pair<String, String>>()

          // Extract metadata for the batch
          batch.forEach { item ->
            val cacheKey = item.uri.toString()

            // Skip if already in cache (LruCache is thread-safe)
            if (metadataCache.get(cacheKey) == null) {
              // Extract metadata
              val (durationStr, resolutionStr) = getVideoMetadata(item.uri)

              // Update cache and track update
              updateMetadataCache(cacheKey, durationStr to resolutionStr)
              updates[cacheKey] = durationStr to resolutionStr
            }
          }

          // Apply all batched updates at once (single playlist update)
          if (updates.isNotEmpty()) {
            _playlistItems.value =
              _playlistItems.value.map { currentItem ->
                val cacheKey = currentItem.uri.toString()
                val (durationStr, resolutionStr) = updates[cacheKey] ?: return@map currentItem
                currentItem.copy(duration = durationStr, resolution = resolutionStr)
              }
          }
        }
      }
  }

  fun hasNext(): Boolean = PlaybackSession.hasNext()

  fun hasPrevious(): Boolean = PlaybackSession.hasPrevious()

  fun playNext() {
    hostOrNull?.playNextQueueItem()
  }

  fun playNextAudiobook() {
    val currentBookId = PlaybackSession.state.value.currentItem?.audiobook?.bookId ?: return
    viewModelScope.launch {
      AudiobookPlayback.launchNextBook(appContext, currentBookId)
    }
  }

  fun playPrevious() {
    hostOrNull?.playPreviousQueueItem()
  }

  // ==================== Repeat and Shuffle ====================

  fun applyPersistedShuffleState() {
    PlaybackSession.setShuffleEnabled(_shuffleEnabled.value)
    if (_shuffleEnabled.value) {
      hostOrNull?.onQueueShuffleChanged(true)
    }
  }

  fun cycleRepeatMode() {
    val hasPlaylist = PlaybackSession.queue.value.isExplicitQueue

    _repeatMode.value =
      when (_repeatMode.value) {
        RepeatMode.OFF -> RepeatMode.ONE
        RepeatMode.ONE -> if (hasPlaylist) RepeatMode.ALL else RepeatMode.OFF
        RepeatMode.ALL -> RepeatMode.OFF
      }

    // Persist the repeat mode
    playerPreferences.repeatMode.set(_repeatMode.value)
    PlaybackSession.setRepeatMode(_repeatMode.value)
    val attachedHost = hostOrNull
    if (attachedHost?.isNativeEngineActive() == true) attachedHost.nativeSetRepeatMode(_repeatMode.value)

    // Show overlay update instead of toast
    playerUpdate.value = PlayerUpdates.RepeatMode(_repeatMode.value)
  }

  fun toggleShuffle() {
    _shuffleEnabled.value = !_shuffleEnabled.value

    // Persist the shuffle state
    playerPreferences.shuffleEnabled.set(_shuffleEnabled.value)
    PlaybackSession.setShuffleEnabled(_shuffleEnabled.value)

    // Notify activity to handle shuffle state change
    hostOrNull?.onQueueShuffleChanged(_shuffleEnabled.value)

    // Show overlay update instead of toast
    playerUpdate.value = PlayerUpdates.Shuffle(_shuffleEnabled.value)
  }

  fun shouldRepeatCurrentFile(): Boolean =
    _repeatMode.value == RepeatMode.ONE ||
      (_repeatMode.value == RepeatMode.ALL && !PlaybackSession.queue.value.isExplicitQueue)

  fun shouldRepeatPlaylist(): Boolean =
    _repeatMode.value == RepeatMode.ALL && PlaybackSession.queue.value.isExplicitQueue

  // ==================== A-B Loop ====================

  fun toggleABLoopExpanded() {
    _abLoopState.update { it.copy(isExpanded = !it.isExpanded) }
  }

  fun setLoopA() {
    val attachedHost = hostOrNull
    if (_abLoopState.value.a != null) {
      _abLoopState.update { it.copy(a = null) }
      if (attachedHost?.isNativeEngineActive() == true) attachedHost.nativeSetLoopA(null) else PlaybackSession.setPropertyString("ab-loop-a", "no")
      return
    }
    val currentPos = if (attachedHost?.isNativeEngineActive() == true) {
      attachedHost.nativePlaybackPositionSeconds()
    } else {
      PlaybackSession.getPropertyDouble("time-pos") ?: return
    }
    _abLoopState.update { it.copy(a = currentPos) }
    if (attachedHost?.isNativeEngineActive() == true) attachedHost.nativeSetLoopA(currentPos) else PlaybackSession.setPropertyDouble("ab-loop-a", currentPos)
  }

  fun setLoopB() {
    val attachedHost = hostOrNull
    if (_abLoopState.value.b != null) {
      _abLoopState.update { it.copy(b = null) }
      if (attachedHost?.isNativeEngineActive() == true) attachedHost.nativeSetLoopB(null) else PlaybackSession.setPropertyString("ab-loop-b", "no")
      return
    }
    val currentPos = if (attachedHost?.isNativeEngineActive() == true) {
      attachedHost.nativePlaybackPositionSeconds()
    } else {
      PlaybackSession.getPropertyDouble("time-pos") ?: return
    }
    _abLoopState.update { it.copy(b = currentPos) }
    if (attachedHost?.isNativeEngineActive() == true) attachedHost.nativeSetLoopB(currentPos) else PlaybackSession.setPropertyDouble("ab-loop-b", currentPos)
  }

  /** The interpolation transaction already restored native loop properties. */
  internal fun restoreABLoopState(state: ABLoopState) {
    _abLoopState.value = state
  }

  fun clearABLoop() {
    _abLoopState.update { it.copy(a = null, b = null) }
    val attachedHost = hostOrNull
    if (attachedHost?.isNativeEngineActive() == true) {
      attachedHost.nativeClearLoop()
    } else {
      PlaybackSession.setPropertyString("ab-loop-a", "no")
      PlaybackSession.setPropertyString("ab-loop-b", "no")
    }
  }

  fun formatTimestamp(seconds: Double): String {
    val totalSec = seconds.toInt()
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
  }

  // ==================== Mirroring ====================

  private fun blockFlipForHwPlus(): Boolean {
    val activeEngine = if (isNativeEngineActive()) PlaybackEngineMode.NATIVE else PlaybackEngineMode.MPV
    val activeDecoder =
      if (activeEngine == PlaybackEngineMode.MPV) {
        runCatching { PlaybackSession.getPropertyString("hwdec-current") }.getOrNull()
      } else {
        null
      }
    if (!VideoFlipDecoderPolicy.requiresHwOrSwDecoder(activeEngine, activeDecoder)) return false

    playerUpdate.value = PlayerUpdates.ShowText(appContext.getString(R.string.player_flip_requires_hw_or_sw))
    return true
  }

  fun toggleMirroring() {
    if (blockFlipForHwPlus()) return
    val newMirrorState = !_transformState.value.isMirrored
    _transformState.update { it.copy(isMirrored = newMirrorState) }

    val attachedHost = hostOrNull
    if (attachedHost?.isNativeEngineActive() == true) {
      attachedHost.nativeSetHorizontalFlip(newMirrorState)
    } else if (newMirrorState) {
      PlaybackSession.command("vf", "add", "@mpvinfinity_hflip:hflip")
    } else {
      PlaybackSession.command("vf", "remove", "@mpvinfinity_hflip")
    }
    playerUpdate.value =
      PlayerUpdates.ShowText(
        appContext.getString(
          if (newMirrorState) R.string.player_horizontal_flip_on else R.string.player_horizontal_flip_off,
        ),
      )
  }

  fun toggleVerticalFlip() {
    if (blockFlipForHwPlus()) return
    val newState = !_transformState.value.isVerticalFlipped
    _transformState.update { it.copy(isVerticalFlipped = newState) }

    val attachedHost = hostOrNull
    if (attachedHost?.isNativeEngineActive() == true) {
      attachedHost.nativeSetVerticalFlip(newState)
    } else if (newState) {
      PlaybackSession.command("vf", "add", "@mpvinfinity_vflip:vflip")
    } else {
      PlaybackSession.command("vf", "remove", "@mpvinfinity_vflip")
    }

    playerUpdate.value =
      PlayerUpdates.ShowText(
        appContext.getString(if (newState) R.string.player_vertical_flip_on else R.string.player_vertical_flip_off),
      )
  }

  fun toggleHdrScreenOutput() {
    if (MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.HDR_OUTPUT)) return
    val nextMode =
      if (_hdrScreenMode.value == HdrScreenMode.OFF) {
        val lastMode = decoderPreferences.lastHdrMode.get()
        if (lastMode == HdrScreenMode.OFF) HdrScreenMode.defaultEnabledMode else lastMode
      } else {
        HdrScreenMode.OFF
      }
    setHdrScreenMode(nextMode)
  }

  fun setHdrScreenMode(mode: HdrScreenMode) {
    if (MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.HDR_OUTPUT)) return
    val resolvedMode = synchronized(hdrModeLock) {
      val resolved = resolveHdrModeForEffectiveRenderer(mode)
      val pipelineReady = isHdrScreenOutputAvailable(resolved)
      commitRequestedHdrScreenMode(mode)
      _hdrScreenMode.value = resolved
      _isHdrScreenOutputEnabled.value = pipelineReady && resolved != HdrScreenMode.OFF
      applyHdrScreenOutput(resolved)
      resolved
    }
    restartAmbientIfActive()
    playerUpdate.value =
      PlayerUpdates.ShowText(
        appContext.getString(R.string.hdr_screen_output_update, appContext.getString(resolvedMode.shortTitleRes)),
      )
  }

  /** Persists the user's requested mode, independent of any automatic renderer fallback. */
  private fun commitRequestedHdrScreenMode(mode: HdrScreenMode) {
    decoderPreferences.hdrScreenMode.set(mode)
    decoderPreferences.hdrScreenOutput.set(mode != HdrScreenMode.OFF)
    if (mode != HdrScreenMode.OFF) {
      decoderPreferences.lastHdrMode.set(mode)
    }
  }

  private fun resolveHdrModeForEffectiveRenderer(mode: HdrScreenMode): HdrScreenMode =
    if (mode == HdrScreenMode.LINEAR && !isLinearHdrAvailableNow()) {
      HdrScreenMode.legacyFallbackMode
    } else {
      mode
    }

  /** Uses the renderer selected by the active mpv session, including the OpenGL fallback. */
  private fun isLinearHdrAvailableNow(): Boolean =
    PlaybackSession.effectiveLinearHdrAvailable.value
      ?: (decoderPreferences.gpuNext.get() && decoderPreferences.useVulkan.get())

  private fun isHdrScreenOutputAvailable(mode: HdrScreenMode = _hdrScreenMode.value): Boolean =
    mode != HdrScreenMode.LINEAR || isLinearHdrAvailableNow()

  /** The HDR mode the user requested, saved in preferences and kept across renderer fallbacks. */
  private fun requestedHdrScreenMode(): HdrScreenMode {
    if (!decoderPreferences.hdrScreenOutput.get()) return HdrScreenMode.OFF
    val savedMode = decoderPreferences.hdrScreenMode.get()
    return if (savedMode == HdrScreenMode.OFF) HdrScreenMode.OFF else savedMode
  }

  private fun initialHdrScreenMode(): HdrScreenMode =
    resolveHdrModeForEffectiveRenderer(requestedHdrScreenMode())

  private fun reconcileHdrModeWithRenderer() {
    val changed = synchronized(hdrModeLock) {
      val previousMode = _hdrScreenMode.value
      val resolvedMode = resolveHdrModeForEffectiveRenderer(requestedHdrScreenMode())
      _hdrScreenMode.value = resolvedMode
      applyHdrScreenOutput(resolvedMode)
      resolvedMode != previousMode
    }
    if (changed) {
      restartAmbientIfActive()
    }
  }

  private fun refreshHdrScreenOutputPipelineState(): Boolean {
    val pipelineReady = isHdrScreenOutputAvailable()
    _isHdrScreenOutputPipelineReady.value = pipelineReady
    _isHdrScreenOutputEnabled.value = pipelineReady && _hdrScreenMode.value != HdrScreenMode.OFF
    return pipelineReady
  }

  private fun applyHdrScreenOutput(mode: HdrScreenMode) {
    if (MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.HDR_OUTPUT)) {
      _isHdrScreenOutputPipelineReady.value = false
      _isHdrScreenOutputEnabled.value = false
      return
    }
    val pipelineReady = refreshHdrScreenOutputPipelineState()
    val sourceIsHdr =
      runCatching {
        PlaybackSession.getPropertyString("video-params/gamma")?.lowercase() in
          setOf("pq", "hlg", "st2084", "smpte2084")
      }.getOrDefault(false)
    _lastSourceIsHdr = sourceIsHdr
    runCatching {
      val boostSdr = decoderPreferences.boostSdrToHdr.get()
      applyHdrScreenOutputOptions(mode, pipelineReady, boostSdr, sourceIsHdr)
      applyHdrScreenOutputProperties(mode, pipelineReady, boostSdr, sourceIsHdr)
      applyHdrToysMode(mode, pipelineReady)
    }.onFailure { e ->
      Log.e(TAG, "Error applying HDR screen output: mode=$mode, pipelineReady=$pipelineReady", e)
    }
    // HDR uses an absolute luminance curve (PQ/HLG/BT.2020), so the panel must run at full
    // brightness to preserve the mastered nits. SDR restores the user/system brightness.
    // Only touch brightness on an actual mode transition; ordinary refreshes (file load,
    // Anime4K) must not overwrite the brightness the user/activity already applied.
    val modeChanged = _lastAppliedHdrMode != mode
    _lastAppliedHdrMode = mode
    if (modeChanged) {
      runCatching {
        if (mode != HdrScreenMode.OFF) {
          currentBrightness.value = 1f
          hostOrNull?.hostWindow?.let { window ->
            window.attributes = window.attributes.apply { screenBrightness = 1f }
          }
        } else {
          resetBrightnessToSystem()
        }
      }
    }
  }

  /** Re-applies the current HDR mode to a newly loaded video. */
  fun refreshHdrScreenOutputForCurrentVideo() {
    synchronized(hdrModeLock) {
      val resolvedMode = resolveHdrModeForEffectiveRenderer(requestedHdrScreenMode())
      _hdrScreenMode.value = resolvedMode
      applyHdrScreenOutput(resolvedMode)
    }
  }

  fun selectAnime4KMode(mode: Anime4KManager.Mode) {
    if (MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.ANIME4K)) return
    decoderPreferences.anime4kMode.set(mode.name)
    viewModelScope.launch(Dispatchers.Default) {
      runCatching {
        val shouldRefreshShaderStack =
          if (mode == Anime4KManager.Mode.OFF) {
            clearAnime4KShaders()
            true
          } else {
            val selection =
              selectRuntimeStableAnime4K(
                mode = mode,
                quality = decoderPreferences.anime4kQuality.get(),
                context = appContext,
                enableIn4k = decoderPreferences.anime4kIn4k.get(),
              )
            if (selection.mode == Anime4KManager.Mode.OFF) {
              clearAnime4KShaders()
              true
            } else {
              anime4kManager.setPostFilters(
                darken = decoderPreferences.anime4kDarken.get(),
                thin = decoderPreferences.anime4kThin.get(),
                deblur = decoderPreferences.anime4kDeblur.get(),
              )
              applyAnime4KShaderChain(anime4kManager, selection.mode, selection.quality).also { applied ->
                if (applied) {
                  applyAnime4KStabilityOptions(
                    useVulkan = PlaybackSession.getPropertyString("gpu-api") == "vulkan",
                  )
                }
              }
            }
          }

        if (shouldRefreshShaderStack) {
          withContext(Dispatchers.Main) {
            restartHdrScreenOutputAndAmbientIfActive()
          }
        }
      }.onFailure { error ->
        Log.e(TAG, "Failed to apply Anime4K mode ${mode.name}", error)
      }
    }
  }

  fun selectAnime4KQuality(quality: Anime4KManager.Quality) {
    if (MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.ANIME4K)) return
    decoderPreferences.anime4kQuality.set(quality)
    val currentMode =
      runCatching { Anime4KManager.Mode.valueOf(decoderPreferences.anime4kMode.get()) }
        .getOrDefault(Anime4KManager.Mode.OFF)
    selectAnime4KMode(currentMode)
  }

  /**
   * Called after Anime4K or file changes so HDR remains layered with the rest of
   * the shader stack, then the ambient shader is moved back to the final pass.
   */
  fun restartHdrScreenOutputAndAmbientIfActive() {
    refreshHdrScreenOutputForCurrentVideo()
    restartAmbientIfActive()
  }

  private fun applyHdrToysMode(
    mode: HdrScreenMode,
    pipelineReady: Boolean,
  ) {
    val profile = mode.hdrToysProfile
    if (!pipelineReady || profile == null) {
      hdrToysManager.clear()
      return
    }
    if (!hdrToysManager.apply(profile)) {
      playerUpdate.value = PlayerUpdates.ShowText(appContext.getString(R.string.player_hdr_shaders_unavailable))
    }
  }

  // ==================== Ambient Mode Integration ====================

  fun setAmbientLifecycleActive(active: Boolean) {
    if (_isAmbientLifecycleActive.value == active) return
    _isAmbientLifecycleActive.value = active
    if (active) {
      scheduleAmbientUpdate(0)
    } else {
      disableAmbientShader()
    }
  }

  /** Use frame capture unless MPV explicitly confirms the legacy `gpu` output path. */
  fun setFrameCapturedAmbientFallback(enabled: Boolean) {
    if (frameCapturedAmbientFallback == enabled) {
      if (enabled) disableAmbientShader()
      return
    }
    frameCapturedAmbientFallback = enabled
    if (enabled) {
      disableAmbientShader()
    } else if (
      AmbientRendererPolicy.shouldResumeGlowAfterFrameCaptureFallback(enabled, isAmbientShaderRuntimeActive())
    ) {
      lastAmbientScaleX = -1.0
      lastAmbientScaleY = -1.0
      scheduleAmbientUpdate(0)
    }
  }

  private fun isAmbientRuntimeActive(): Boolean =
    _isAmbientLifecycleActive.value &&
      _isMpvCoreReady.value &&
      _isAmbientEnabled.value &&
      !MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.AMBIENT)

  private fun isAmbientShaderRuntimeActive(): Boolean =
    isAmbientRuntimeActive() && _ambientStyle.value.isShaderBacked && !frameCapturedAmbientFallback

  fun toggleAmbientMode() {
    if (MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.AMBIENT)) return
    _isAmbientEnabled.value = !_isAmbientEnabled.value
    playerPreferences.isAmbientEnabled.set(_isAmbientEnabled.value)
    if (_isAmbientEnabled.value) {
      if (_ambientStyle.value.isShaderBacked) {
        lastAmbientScaleX = -1.0
        scheduleAmbientUpdate(0)
      }
      playerUpdate.value = PlayerUpdates.ShowText(appContext.getString(R.string.player_ambience_on))
    } else {
      disableAmbientShader()
      playerUpdate.value = PlayerUpdates.ShowText(appContext.getString(R.string.player_ambience_off))
    }
  }

  /** Switches between the shader-backed Glow and frame-captured YouTube styles. */
  fun setAmbientStyle(style: AmbientStyle) {
    if (MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.AMBIENT)) return
    if (_ambientStyle.value == style) return
    _ambientStyle.value = style
    playerPreferences.ambientStyle.set(style)
    playerUpdate.value =
      PlayerUpdates.ShowText(
        appContext.getString(R.string.ambient_style_update, appContext.getString(style.titleRes)),
      )
    if (style.isShaderBacked) {
      lastAmbientScaleX = -1.0
      scheduleAmbientUpdate(0)
    } else {
      disableAmbientShader()
    }
  }

  /** Disables the ambient shader and resets video scale. Safe to call from any state. */
  private fun disableAmbientShader() {
    synchronized(ambientScheduleLock) {
      ambientUpdateGeneration.incrementAndGet()
      ambientDebounceJob?.cancel()
      ambientDebounceJob = null
    }
    synchronized(ambientRenderLock) {
      ambientShaderFile?.let { file ->
        runCatching { PlaybackSession.command("change-list", "glsl-shaders", "remove", file.absolutePath) }
        file.delete()
      }
      ambientShaderFile = null
      // Reset the shader cache and scale tracking so a subsequent enable always
      // compiles a fresh shader and recalculates the correct video-scale offsets.
      lastCompiledSpec = null
      lastAmbientScaleX = -1.0
      lastAmbientScaleY = -1.0
      runCatching {
        PlaybackSession.setPropertyDouble("video-scale-x", 1.0)
        PlaybackSession.setPropertyDouble("video-scale-y", 1.0)
        // Queue instead of writing synchronously: the subtitle card writes this property through the
        // same single worker, so teardown and a switch toggle can no longer land out of order.
        PlaybackSession.setSubtitleStyleProperty("blend-subtitles", "no")
      }
    }
  }

  /** Called when the device orientation changes. Refreshes Glow for the new output dimensions. */
  fun onOrientationChanged() {
    if (!isAmbientShaderRuntimeActive()) return

    // The compiled spec is the cache key; scale sentinels alone do not force a rebuild.
    lastCompiledSpec = null
    lastAmbientScaleX = -1.0
    lastAmbientScaleY = -1.0
    scheduleAmbientUpdate(200)
  }

  /** Removes the old file-specific ambient shader while preserving the user's selected ambient mode. */
  fun prepareAmbientForNewVideo() {
    if (!_isAmbientEnabled.value || MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.AMBIENT)) return
    disableAmbientShader()
    lastAmbientScaleX = -1.0
    lastAmbientScaleY = -1.0
  }

  /**
   * Re-injects the ambient shader if ambient mode is currently ON.
   * Called after shader-stack changes so ambient stays as the last OUTPUT pass.
   */
  fun restartAmbientIfActive() {
    if (!isAmbientShaderRuntimeActive()) return
    disableAmbientShader()
    // Small delay to let Anime4K shaders settle.
    scheduleAmbientUpdate(200)
  }

  fun updateAmbientParams(
    blurSamples: Int = _ambientBlurSamples.value,
    maxRadius: Float = _ambientMaxRadius.value,
    glowIntensity: Float = _ambientGlowIntensity.value,
    satBoost: Float = _ambientSatBoost.value,
    vignetteStrength: Float = _ambientVignetteStrength.value,
    warmth: Float = _ambientWarmth.value,
    fadeCurve: Float = _ambientFadeCurve.value,
    opacity: Float = _ambientOpacity.value,
  ) {
    _ambientBlurSamples.value = blurSamples
    _ambientMaxRadius.value = maxRadius
    _ambientGlowIntensity.value = glowIntensity
    _ambientSatBoost.value = satBoost
    _ambientVignetteStrength.value = vignetteStrength
    _ambientWarmth.value = warmth
    _ambientFadeCurve.value = fadeCurve
    _ambientOpacity.value = opacity

    // Persist to preferences
    playerPreferences.ambientBlurSamples.set(blurSamples)
    playerPreferences.ambientMaxRadius.set(maxRadius)
    playerPreferences.ambientGlowIntensity.set(glowIntensity)
    playerPreferences.ambientSatBoost.set(satBoost)
    playerPreferences.ambientVignetteStrength.set(vignetteStrength)
    playerPreferences.ambientWarmth.set(warmth)
    playerPreferences.ambientFadeCurve.set(fadeCurve)
    playerPreferences.ambientOpacity.set(opacity)

    scheduleAmbientUpdate()
  }

  private fun scheduleAmbientUpdate(delayMs: Long = 150L) {
    synchronized(ambientScheduleLock) {
      if (!isAmbientShaderRuntimeActive()) return

      val generation = ambientUpdateGeneration.incrementAndGet()
      ambientDebounceJob?.cancel()
      ambientDebounceJob =
        viewModelScope.launch(renderPrepDispatcher) {
          delay(delayMs)
          updateAmbientStretch(generation)
        }
    }
  }

  fun applyAmbientProfileFast() {
    val preset = AmbientShaderPresets.glowFast
    updateAmbientParams(
      blurSamples = preset.blurSamples,
      maxRadius = preset.maxRadius,
      glowIntensity = preset.glowIntensity,
      satBoost = preset.satBoost,
      vignetteStrength = preset.vignetteStrength,
      warmth = preset.warmth,
      fadeCurve = preset.fadeCurve,
      opacity = preset.opacity,
    )
  }

  /** Balanced profile — good quality/performance trade-off for most devices. */
  fun applyAmbientProfileBalanced() {
    val preset = AmbientShaderPresets.glowBalanced
    updateAmbientParams(
      blurSamples = preset.blurSamples,
      maxRadius = preset.maxRadius,
      glowIntensity = preset.glowIntensity,
      satBoost = preset.satBoost,
      vignetteStrength = preset.vignetteStrength,
      warmth = preset.warmth,
      fadeCurve = preset.fadeCurve,
      opacity = preset.opacity,
    )
  }

  /** High Quality profile — maximum visual fidelity for high-end devices. */
  fun applyAmbientProfileHighQuality() {
    val preset = AmbientShaderPresets.glowHighQuality
    updateAmbientParams(
      blurSamples = preset.blurSamples,
      maxRadius = preset.maxRadius,
      glowIntensity = preset.glowIntensity,
      satBoost = preset.satBoost,
      vignetteStrength = preset.vignetteStrength,
      warmth = preset.warmth,
      fadeCurve = preset.fadeCurve,
      opacity = preset.opacity,
    )
  }

  fun updateAmbientBatterySaver(enabled: Boolean) {
    _isAmbientBatterySaver.value = enabled
    playerPreferences.ambientBatterySaver.set(enabled)
    if (enabled && _isAmbientEnabled.value) {
      applyBatterySaverPolicy()
    } else if (!enabled && ambientWasOnBattery && _isAmbientEnabled.value) {
      restoreFromBatterySaver()
    }
  }

  private fun applyBatterySaverPolicy() {
    if (_ambientBlurSamples.value <= 4) return
    ambientPreBatterySaverSamples = _ambientBlurSamples.value
    ambientPreBatterySaverRadius = _ambientMaxRadius.value
    ambientPreBatterySaverIntensity = _ambientGlowIntensity.value
    ambientPreBatterySaverSatBoost = _ambientSatBoost.value
    ambientPreBatterySaverVignette = _ambientVignetteStrength.value
    ambientPreBatterySaverWarmth = _ambientWarmth.value
    ambientPreBatterySaverFadeCurve = _ambientFadeCurve.value
    ambientPreBatterySaverOpacity = _ambientOpacity.value
    ambientWasOnBattery = true
    applyAmbientProfileFast()
    playerUpdate.value = PlayerUpdates.ShowText(appContext.getString(R.string.player_ambient_battery_saver_on))
  }

  private fun restoreFromBatterySaver() {
    if (!ambientWasOnBattery) return
    ambientWasOnBattery = false
    updateAmbientParams(
      blurSamples = ambientPreBatterySaverSamples,
      maxRadius = ambientPreBatterySaverRadius,
      glowIntensity = ambientPreBatterySaverIntensity,
      satBoost = ambientPreBatterySaverSatBoost,
      vignetteStrength = ambientPreBatterySaverVignette,
      warmth = ambientPreBatterySaverWarmth,
      fadeCurve = ambientPreBatterySaverFadeCurve,
      opacity = ambientPreBatterySaverOpacity,
    )
    playerUpdate.value = PlayerUpdates.ShowText(appContext.getString(R.string.player_ambient_battery_saver_off))
  }

  fun onBatteryStateChanged(isCharging: Boolean) {
    if (!_isAmbientBatterySaver.value || !_isAmbientEnabled.value) return
    if (isCharging) {
      restoreFromBatterySaver()
    } else {
      applyBatterySaverPolicy()
    }
  }

  private suspend fun updateAmbientStretch(generation: Long) {
    if (!isAmbientShaderRuntimeActive() || generation != ambientUpdateGeneration.get()) return

    runCatching {
      val osdW = PlaybackSession.getPropertyInt("osd-width") ?: 1920
      val osdH = PlaybackSession.getPropertyInt("osd-height") ?: 1080

      // Portrait mode: ambient glow goes on top/bottom (letterbox)
      // Landscape mode: ambient glow goes on left/right (pillarbox)
      // Both are handled by the same scaleX/scaleY math below

      val vidAr = VideoAspectGeometry.currentEffectiveDisplayAspect()

      if (osdW <= 0 || osdH <= 0) return

      val screenAr = osdW.toDouble() / osdH.toDouble()

      // Keep Ambient Glow active regardless of Fit, Crop, Stretch, or Custom aspect ratio.
      val shaderScale =
        AmbientAspectPolicy.computeShaderScale(
          screenAspect = screenAr,
          sourceAspect = vidAr,
          videoAspect = _videoAspect.value,
          customAspectRatio = _currentAspectRatio.value,
        ) ?: return
      val scaleX = shaderScale.scaleX
      val scaleY = shaderScale.scaleY

      // ── Snapshot current parameter values ─────────────────────────────────
      val sx = scaleX
      val sy = scaleY
      // Thermal-aware sample budget: cap shader complexity before the device enters
      // hard CPU/GPU throttling.  On a cool device this is a no-op.
      val rawSamples = _ambientBlurSamples.value
      val samples = ThermalMonitor.clampAmbientSampleBudget(rawSamples, thermalHeadroom)
      val radius = _ambientMaxRadius.value
      val glow = _ambientGlowIntensity.value
      val sat = _ambientSatBoost.value
      val vignette = _ambientVignetteStrength.value
      val warmth = _ambientWarmth.value
      val curve = _ambientFadeCurve.value
      val opacity = _ambientOpacity.value

      // ── Generate GLSL shader ───────────────────────────────────────────────
      val spec =
        buildAmbientSpec(
          sx = sx,
          sy = sy,
          blurSamples = samples,
          maxRadius = radius,
          glowIntensity = glow,
          satBoost = sat,
          vignetteStrength = vignette,
          warmth = warmth,
          fadeCurve = curve,
          opacity = opacity,
        )

      // ── Shader parameter cache ──────────────────────────────────────────────────────
      // Compare the AmbientGlowShaderSpec data class (cheap equality) before building
      // the GLSL string. This avoids allocating the multi-KB shader string and
      // running buildSpiralTapTable trig math on no-op refreshes (e.g. thermal
      // monitor ticks that don't change the effective sample budget, orientation
      // callbacks that fire with unchanged video dimensions).
      val shaderIsCurrent =
        synchronized(ambientRenderLock) {
          spec == lastCompiledSpec && ambientShaderFile?.exists() == true
        }
      if (shaderIsCurrent) {
        return
      }

      // Each reload gets a unique filename so MPV never reuses a cached
      // compiled shader — incrementing seq guarantees a fresh compile every time.
      val shaderCode = AmbientShaderBuilder.build(appContext, spec)
      val newFile = File(appContext.cacheDir, "ambient_${ambientShaderSeq.incrementAndGet()}.glsl")
      // Blocking file write — dispatched to IO pool to avoid stalling renderPrepDispatcher.
      // Catch CancellationException here: IO is not preemptible, so the write always
      // completes fully even when the job is cancelled mid-flight. Without this guard,
      // the file would be written but never tracked or deleted (disk leak on every
      // superseded debounced update — fast slider drags, orientation flips, etc.).
      try {
        withContext(kotlinx.coroutines.Dispatchers.IO) { newFile.writeText(shaderCode) }
      } catch (error: Throwable) {
        newFile.delete()
        throw error
      }
      currentCoroutineContext().ensureActive()

      synchronized(ambientRenderLock) {
        if (!isAmbientShaderRuntimeActive() || generation != ambientUpdateGeneration.get()) {
          newFile.delete()
          return@synchronized
        }
        ambientShaderFile?.let { oldFile ->
          runCatching { PlaybackSession.command("change-list", "glsl-shaders", "remove", oldFile.absolutePath) }
          oldFile.delete()
        }
        PlaybackSession.setPropertyDouble("video-scale-x", scaleX)
        PlaybackSession.setPropertyDouble("video-scale-y", scaleY)
        val blendMode = if (subtitlesPreferences.blendSubtitlesWithVideo.get()) "video" else "no"
        PlaybackSession.setPropertyString("blend-subtitles", blendMode)
        PlaybackSession.command("change-list", "glsl-shaders", "append", newFile.absolutePath)
        lastAmbientScaleX = scaleX
        lastAmbientScaleY = scaleY
        ambientShaderFile = newFile
        lastCompiledSpec = spec
      }
    }.onFailure { e ->
      // runCatching catches Throwable including CancellationException — rethrow it so
      // structured concurrency is not broken and debounce cancellation does not log
      // spurious "Failed to update ambient stretch" stack traces that would mask real errors.
      if (e is kotlinx.coroutines.CancellationException) throw e
      Log.e(TAG, "Failed to update ambient stretch", e)
    }
  }

  /**
  * Builds an [AmbientGlowShaderSpec] from the current ambient parameter values.
   * The spec is a lightweight data class that captures all shader inputs;
   * [AmbientShaderBuilder.build] converts it to a GLSL string only when the
   * spec has actually changed from the last compiled version.
   */
  private fun buildAmbientSpec(
    sx: Double,
    sy: Double,
    blurSamples: Int,
    maxRadius: Float,
    glowIntensity: Float,
    satBoost: Float,
    vignetteStrength: Float,
    warmth: Float,
    fadeCurve: Float,
    opacity: Float,
  ): AmbientGlowShaderSpec {
    val context = AmbientRenderContext(scaleX = sx, scaleY = sy)
    val shared =
      AmbientSharedShaderConfig(
        bezelDepth = 0f,
        vignetteStrength = vignetteStrength,
        opacity = opacity,
      )

    return AmbientGlowShaderSpec(
      context = context,
      shared = shared,
      blurSamples = blurSamples,
      maxRadius = maxRadius,
      glowIntensity = glowIntensity,
      satBoost = satBoost,
      warmth = warmth,
      fadeCurve = fadeCurve,
      style = _ambientStyle.value,
    )
  }

  // ==================== Utility ====================

  fun showToast(message: String) {
    Toast.makeText(appContext, message, Toast.LENGTH_SHORT).show()
  }

  override fun onCleared() {
    // Cancel manually retained jobs before releasing native/player resources. ViewModel's
    // automatic scope cancellation happens after onCleared(), and a dispatcher worker that is
    // still unwinding can otherwise retain this ViewModel (observed in LeakCanary).
    hostReference.clear()
    if (!hostedInBrowser) {
      realtimeSubtitleService.stop()
    }
    subtitleSearchJob?.cancel()
    subtitleSearchJob = null
    mediaSearchJob?.cancel()
    mediaSearchJob = null
    realtimeSubsJob?.cancel()
    playlistMetadataJob?.cancel()
    introLookupJob?.cancel()
    introLookupJob = null
    autoCropJob?.cancel()
    autoCropReadinessJob?.cancel()
    mpvStateCollectorsJob?.cancel()
    androidSystemInfoBridgeJob?.cancel()
    customButtonsSetupJob?.cancel()
    equalizerMpvDebounceJob?.cancel()
    lyricsLoadJob?.cancel()
    lyricsTranslateJob?.cancel()
    timerJob?.cancel()
    videoHashJob?.cancel()
    ambientDebounceJob?.cancel()
    seekCoalesceJob?.cancel()
    seekPreviewJob?.cancel()
    frameSeekJob?.cancel()
    frameNavigationCollapseJob?.cancel()
    translationJob?.cancel()
    viewModelScope.cancel()
    // Deterministic cleanup of resources that previously relied on GC.
    // viewModelScope is auto-cancelled by ViewModel, but the following
    // resources are not coroutine-scoped and need explicit release.
    // See issue 2.1 in the leak audit.

    // Stop the realtime subtitle service and delete its temp .srt file.
    // Without this the file lingers in cacheDir until the system reclaims
    // it, and the service may keep an active session open.
    if (!hostedInBrowser) {
      runCatching { stopRealtimeSubtitles(showToastMessage = false) }
    }


    // The metadataCache (Pair<String, String> entries) is small and
    // bounded at 100 entries, so it is not urgent to clear, but clearing
    // here keeps the working set fresh for the next session.
    runCatching { metadataCache.evictAll() }

    if (!hostedInBrowser) {
      runCatching { syncplayManager.clearPlayerBindings() }
    }
    runCatching { audioEqualizerManager.release() }
    if (!hostedInBrowser) {
      _isAmbientLifecycleActive.value = false
      runCatching { disableAmbientShader() }
    }

    super.onCleared()
  }
}

// Extension functions
fun Float.normalize(
  inMin: Float,
  inMax: Float,
  outMin: Float,
  outMax: Float,
): Float = (this - inMin) * (outMax - outMin) / (inMax - inMin) + outMin

fun <T> Flow<T>.collectAsState(
  scope: CoroutineScope,
  initialValue: T? = null,
) = object : ReadOnlyProperty<Any?, T?> {
  private var value: T? = initialValue

  init {
    scope.launch { collect { value = it } }
  }

  override fun getValue(
    thisRef: Any?,
    property: KProperty<*>,
  ) = value
}

private fun String.md5(): String {
  val digest = MessageDigest.getInstance("MD5").digest(toByteArray())
  return digest.joinToString("") { byte -> "%02x".format(byte) }
}

internal object AudioFilterMergePolicy {
  fun splitFilters(af: String): List<String> {
    val result = mutableListOf<String>()
    val current = StringBuilder()
    var depth = 0
    var escaped = false
    for (character in af) {
      when {
        escaped -> {
          current.append(character)
          escaped = false
        }
        character == '\\' -> {
          current.append(character)
          escaped = true
        }
        character == '[' -> {
          depth++
          current.append(character)
        }
        character == ']' -> {
          if (depth > 0) depth--
          current.append(character)
        }
        character == ',' && depth == 0 -> {
          val item = current.toString().trim()
          if (item.isNotEmpty()) result.add(item)
          current.clear()
        }
        else -> current.append(character)
      }
    }
    val last = current.toString().trim()
    if (last.isNotEmpty()) result.add(last)
    return result
  }

  fun merge(
    appFilters: List<String>,
    currentAf: String?,
    lastAppliedAppFilters: List<String>,
  ): String {
    val owned = lastAppliedAppFilters.toSet()
    val foreign = splitFilters(currentAf.orEmpty())
      .filter { it !in owned && it !in appFilters }
      .distinct()
    return (appFilters + foreign).joinToString(",")
  }
}
