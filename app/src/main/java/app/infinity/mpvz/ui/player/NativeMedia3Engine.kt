package app.infinity.mpvz.ui.player

import android.content.Context
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.Log
import android.view.View
import android.view.SurfaceView
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import app.infinity.mpvz.BuildConfig
import app.infinity.mpvz.R
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.AudioAttributes
import androidx.media3.common.text.CueGroup
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.Metadata
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.VideoSize
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.extractor.metadata.Chapter
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.FilteringMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.infinity.mpvz.ui.browser.music.AudioOutputRouter
import app.infinity.mpvz.ui.player.LibassSubtitleSurfaceView
import app.infinity.mpvz.utils.media.FontFamilyName
import app.infinity.mpvz.preferences.MpvFlowComputeApi
import app.infinity.mpvz.preferences.BUNDLED_DEFAULT_SUBTITLE_FONT_FAMILY
import androidx.media3.subtitle.libass.LibassSubtitleRenderer
import io.github.peerless2012.ass.media.AssHandler
import io.github.peerless2012.ass.media.kt.withAssSupport
import io.github.peerless2012.ass.media.parser.AssSubtitleParserFactory
import io.github.peerless2012.ass.media.type.AssRenderType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import kotlin.math.pow

private object NativeMedia3Cache {
  @Volatile private var cache: SimpleCache? = null
  @Synchronized
  fun get(context: Context): SimpleCache {
    return cache ?: SimpleCache(
      java.io.File(context.applicationContext.cacheDir, "media3-native-cache"),
      LeastRecentlyUsedCacheEvictor(512L * 1024L * 1024L),
      StandaloneDatabaseProvider(context.applicationContext),
    ).also { cache = it }
  }
}

data class NativePlaybackSnapshot(
  val isPlaying: Boolean = false,
  val isReady: Boolean = false,
  val isBuffering: Boolean = false,
  val isLoading: Boolean = false,
  val isLocalSource: Boolean = false,
  val hasRenderedFirstFrame: Boolean = false,
  val isEnded: Boolean = false,
  val hasError: Boolean = false,
  val positionMs: Long = 0L,
  val durationMs: Long = 0L,
  val totalBufferedDurationMs: Long = 0L,
  val videoWidth: Int = 0,
  val videoHeight: Int = 0,
  val videoOutputWidth: Int = 0,
  val videoOutputHeight: Int = 0,
  val videoPixelWidthHeightRatio: Float? = null,
  val videoOutputPixelWidthHeightRatio: Float? = null,
  val videoFrameRate: Float = 0f,
  val videoMimeType: String? = null,
  val videoCodec: String? = null,
  val videoDecoder: String? = null,
  val audioDecoder: String? = null,
  val videoDynamicRange: String? = null,
  val videoColorSpace: String? = null,
  val videoLumaBitDepth: Int? = null,
  val videoChromaBitDepth: Int? = null,
  val videoColorPrimariesIsoCode: Int? = null,
  val videoTransferCharacteristicsIsoCode: Int? = null,
  val videoMatrixCoefficientsIsoCode: Int? = null,
  val videoColorRange: String? = null,
  val videoHasHdrStaticMetadata: Boolean? = null,
  val videoTrackBitrate: Int = 0,
  val videoRenderedOutputBuffers: Long? = null,
  val videoSkippedInputBuffers: Long? = null,
  val videoSkippedOutputBuffers: Long? = null,
  val videoDroppedBuffers: Long? = null,
  val frameProcessingOffsetAverageUs: Long = 0L,
  val frameProcessingOffsetLastUs: Long = 0L,
  val frameProcessingSampleCount: Long = 0L,
  val audioCodec: String? = null,
  val audioBitrate: Int = 0,
  val audioChannels: Int = 0,
  val audioSampleRate: Int = 0,
  val bandwidthEstimateBps: Long = 0L,
  val bandwidthBytesLoaded: Long = 0L,
  val sourceSizeBytes: Long = 0L,
  val speed: Float = 1f,
  val media3Flow: Media3FlowDiagnostics = Media3FlowDiagnostics(),
  val subtitleTracks: List<NativeTrack> = emptyList(),
  val audioTracks: List<NativeTrack> = emptyList(),
  val chapters: List<NativeChapter> = emptyList(),
  val chaptersKnown: Boolean = false,
)

data class NativeTrack(
  val groupIndex: Int,
  val trackIndex: Int,
  val type: Int,
  val label: String,
  val language: String?,
  val selected: Boolean,
  val formatId: String? = null,
  val external: Boolean = false,
  val sampleMimeType: String? = null,
  val codecs: String? = null,
  val channelCount: Int = 0,
  val isDefault: Boolean = false,
  val isForced: Boolean = false,
  val hearingImpaired: Boolean = false,
  /** Absolute stream index inside the container (mpv's ff-index); needed by whole-track translation. */
  val streamIndex: Int? = null,
)

internal enum class NativeRestartFrameOutcome { WAITING, RENDERED, ERROR }

internal fun nativeRestartFrameOutcome(
  frameToken: NativePlaybackErrorToken?,
  errorToken: NativePlaybackErrorToken?,
  expectedToken: NativePlaybackErrorToken,
  currentEpoch: Long,
  currentPlaybackGeneration: Long,
): NativeRestartFrameOutcome {
  fun isCurrent(token: NativePlaybackErrorToken) = PlaybackItemEpochPolicy.isCurrent(
    token,
    currentEpoch = currentEpoch,
    currentPlaybackGeneration = currentPlaybackGeneration,
  )
  return when {
    frameToken != null && frameToken == expectedToken && isCurrent(frameToken) -> NativeRestartFrameOutcome.RENDERED
    errorToken != null && errorToken == expectedToken && isCurrent(errorToken) -> NativeRestartFrameOutcome.ERROR
    else -> NativeRestartFrameOutcome.WAITING
  }
}

internal fun media3ContentAspectRatio(customRatio: Double?): Float =
  customRatio?.toFloat()?.takeIf { it.isFinite() && it > 0f } ?: 0f

internal fun media3NaturalContentAspectRatio(videoSize: VideoSize?): Float? {
  if (videoSize == null || videoSize.width <= 0 || videoSize.height <= 0) return null
  val ratio = videoSize.width.toFloat() * videoSize.pixelWidthHeightRatio / videoSize.height
  return ratio.takeIf { it.isFinite() && it > 0f }
}

internal fun media3OutputAspect(aspect: VideoAspect, customRatio: Float?): VideoAspect =
  if (customRatio != null && customRatio.isFinite() && customRatio > 0f) VideoAspect.Stretch else aspect

internal fun media3ResizeModeForAspect(aspect: VideoAspect): Int = when (aspect) {
  VideoAspect.Fit -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
  VideoAspect.Crop -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
  VideoAspect.Stretch -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL
}

internal class Media3AspectModeState(initialAspect: VideoAspect = VideoAspect.Fit) {
  private var selectedAspect = initialAspect

  fun select(aspect: VideoAspect) {
    selectedAspect = aspect
  }

  fun resizeMode(): Int = media3ResizeModeForAspect(selectedAspect)

  fun aspect(): VideoAspect = selectedAspect
}

private data class NativeSubtitleSelection(
  val groupId: String?,
  val formatId: String?,
  val label: String?,
  val language: String?,
  val mimeType: String?,
  val codecs: String?,
)

private data class NativeVideoFrameCounts(
  val renderedOutputBuffers: Long,
  val skippedInputBuffers: Long,
  val skippedOutputBuffers: Long,
  val droppedBuffers: Long,
) {
  fun since(previous: NativeVideoFrameCounts) = NativeVideoFrameCounts(
    renderedOutputBuffers = (renderedOutputBuffers - previous.renderedOutputBuffers).coerceAtLeast(0L),
    skippedInputBuffers = (skippedInputBuffers - previous.skippedInputBuffers).coerceAtLeast(0L),
    skippedOutputBuffers = (skippedOutputBuffers - previous.skippedOutputBuffers).coerceAtLeast(0L),
    droppedBuffers = (droppedBuffers - previous.droppedBuffers).coerceAtLeast(0L),
  )

  companion object {
    val ZERO = NativeVideoFrameCounts(0L, 0L, 0L, 0L)

    fun from(counters: DecoderCounters) = NativeVideoFrameCounts(
      renderedOutputBuffers = counters.renderedOutputBufferCount.toLong(),
      skippedInputBuffers = counters.skippedInputBufferCount.toLong(),
      skippedOutputBuffers = counters.skippedOutputBufferCount.toLong(),
      droppedBuffers = counters.droppedBufferCount.toLong(),
    )
  }
}

data class NativeChapter(
  val title: String,
  val startSeconds: Float,
)

private class NativeRendererTrackSelector(context: Context) : DefaultTrackSelector(context) {
  /** Re-run renderer mapping without replacing the user's audio, subtitle, or video parameters. */
  fun invalidateRendererEligibility() {
    invalidate(null)
  }
}

/** A source-local Android Media3 playback engine. */
class NativeMedia3Engine internal constructor(
  context: Context,
  enableMedia3Flow: Boolean = false,
  media3FlowTargetFps: Int = 60,
  media3FlowQuality: Int = 60,
  media3FlowComputeApi: MpvFlowComputeApi = MpvFlowComputeApi.AUTO,
  media3FlowVisibilityResolverDebug: Boolean = false,
  media3FlowSoftBlendDebug: Boolean = false,
  private val playerFactoryForTesting: ((Context, DefaultTrackSelector) -> ExoPlayer)? = null,
  private val mediaSourceFactoryForTesting: MediaSource.Factory? = null,
) {
  private val appContext = context.applicationContext
  private val logTag = "Mpv∞-Media3"
  private val media3FlowDebugSettings =
    Media3FlowDebugSettingsPolicy.effective(
      debugBuild = BuildConfig.DEBUG,
      requestedVisibilityResolver = media3FlowVisibilityResolverDebug,
      requestedSoftBlend = media3FlowSoftBlendDebug,
    )
  private val effectiveMedia3FlowComputeApi =
    if (media3FlowDebugSettings.visibilityResolverEnabled || media3FlowDebugSettings.softBlendEnabled) {
      MpvFlowComputeApi.VULKAN
    } else {
      media3FlowComputeApi
    }
  // PlayerActivity keeps one engine across queue items. Do not make sink
  // construction depend on the preference: an ON shortcut otherwise cannot
  // enable the next item until the Activity is recreated.
  private val flowDeviceSupported =
    Media3FlowVideoSink.deviceSupportsVulkanFlow(appContext)
  private val media3FlowSink = if (flowDeviceSupported) {
    Media3FlowVideoSink(
      appContext,
      media3FlowTargetFps,
      media3FlowQuality,
      effectiveMedia3FlowComputeApi,
      media3FlowDebugSettings.visibilityResolverEnabled,
      media3FlowDebugSettings.softBlendEnabled,
      enableMedia3Flow,
      ::publishFlowDiagnostics,
    )
  } else {
    null
  }
  private val _flowDiagnostics = MutableStateFlow(
    when {
      !enableMedia3Flow -> Media3FlowDiagnostics()
      !flowDeviceSupported -> Media3FlowDiagnostics(
        enabled = true,
        targetFps = media3FlowTargetFps,
        state = "unavailable",
        bypassReason = "vulkan_hardwarebuffer_unavailable",
      )
      media3FlowSink?.isPreflightAvailable() != true -> Media3FlowDiagnostics(
        enabled = true,
        targetFps = media3FlowTargetFps,
        state = "unavailable",
        bypassReason = "vulkan_hardwarebuffer_preflight_failed",
      )
      else -> Media3FlowDiagnostics(
        enabled = true,
        targetFps = media3FlowTargetFps,
        state = "waiting_for_supported_video",
        bypassReason = "awaiting_sdr_format",
      )
    },
  )
  init {
    if (enableMedia3Flow) {
      val diagnostics = _flowDiagnostics.value
      Log.i(
        logTag,
        "media3_flow_route enabled=${diagnostics.enabled} state=${diagnostics.state} " +
          "reason=${diagnostics.bypassReason ?: "none"} targetFps=${diagnostics.targetFps} " +
          "deviceVulkanFlowSupported=$flowDeviceSupported sinkCreated=${media3FlowSink != null}",
      )
    }
  }

  private val httpDataSourceFactory = DefaultHttpDataSource.Factory()
    .setAllowCrossProtocolRedirects(true)
    .setConnectTimeoutMs(15_000)
    .setReadTimeoutMs(30_000)
  private val cacheDataSourceFactory = CacheDataSource.Factory()
    .setCache(NativeMedia3Cache.get(context))
    .setUpstreamDataSourceFactory(httpDataSourceFactory)
    .setCacheReadDataSourceFactory(FileDataSource.Factory())
    .setFlags(
      CacheDataSource.FLAG_BLOCK_ON_CACHE or CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR,
    )
  private val dataSourceFactory = DefaultDataSource.Factory(context.applicationContext, cacheDataSourceFactory)
  private val assHandler = AssHandler(renderType = AssRenderType.OVERLAY_CANVAS)
  private val assSubtitleParserFactory = NativeSubtitleParserFactory(AssSubtitleParserFactory(assHandler))
  private val defaultExtractorsFactory =
    androidx.media3.extractor.DefaultExtractorsFactory()
      .setSubtitleParserFactory(assSubtitleParserFactory)
  private val extractorsFactory: ExtractorsFactory = ExtractorsFactory {
    // Equivalent to withAssMkvSupport, but its API requires a concrete ASS factory and cannot
    // accept the bitmap passthrough policy. Keep the same ASS/font-aware Matroska extractor.
    defaultExtractorsFactory.createExtractors().map { extractor ->
      if (extractor is androidx.media3.extractor.mkv.MatroskaExtractor) {
        PeerlessAssMatroskaExtractor(assSubtitleParserFactory, assHandler)
      } else {
        extractor
      }
    }.toTypedArray()
  }
  private val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory)
    .setSubtitleParserFactory(assSubtitleParserFactory)
  private val localMediaSourceFactory =
    DefaultMediaSourceFactory(
      DefaultDataSource.Factory(context.applicationContext),
      extractorsFactory,
    ).setSubtitleParserFactory(assSubtitleParserFactory)
  private val nativeTrackSelector = NativeRendererTrackSelector(appContext)
  private val player = playerFactoryForTesting?.invoke(appContext, nativeTrackSelector)
    ?: ExoPlayer.Builder(context.applicationContext)
    .setTrackSelector(nativeTrackSelector)
    .setLoadControl(
      DefaultLoadControl.Builder()
        .setBufferDurationsMs(
          // Keep a deeper backstop of buffered media for online streams: 10s of network jitter
          // on a fluctuating CDN connection is enough to force a rebuffer with the old floor.
          30_000,
          180_000,
          1_000,
          3_000,
        )
        .setBackBuffer(10_000, false)
        // Keep a bounded amount of compressed media buffered; the disk cache handles repeated
        // network reads without forcing a large memory buffer on 4K HDR devices.
        .setTargetBufferBytes(96 * 1024 * 1024)
        // The byte cap has to win: with time prioritized, a 4K remux buffered past it up to the
        // 180s time ceiling and the Java heap (512 MB clamp on large-heap devices) hit OOM.
        .setPrioritizeTimeOverSizeThresholds(false)
        .build(),
    )
    // Xiaomi's 4K HDR decoder can report no loading progress while the SurfaceView and codec are
    // being handed over from MPV. Disable this watchdog for Native; a real player/codec error is
    // still delivered through Player.Listener.onPlayerError.
    .setStuckBufferingDetectionTimeoutMs(Int.MAX_VALUE)
    .setMediaSourceFactory(mediaSourceFactory)
    .setRenderersFactory(createRenderersFactory())
    .build()

  init {
    // Output picks route through setPreferredAudioDevice, so this player must be registered or a
    // pick does nothing while the Media3 engine is the one playing.
    AudioOutputRouter.attach(player)
  }
  private var attachedView: PlayerView? = null
  private var dynamicCrop = false
  internal var directCropScale = 1f
    private set
  private val surfaceCrop = SurfaceCropController(player) { scale ->
    directCropScale = scale
    applyVideoScale()
  }
  private var videoZoom = 0f
  private var horizontalFlip = false
  private var verticalFlip = false
  private var videoPanX = 0f
  private var videoPanY = 0f
  private var currentFilterConfig = NativeVideoFilterConfig.NONE
  private var media3EffectsPipelineInitialized = false
  private var sdrEffectsInitAttempted = false
  private var sdrEffectsInitAttemptedItemKey: String? = null
  private val videoAspect = Media3AspectModeState()
  private var customAspectRatio: Float? = null
  private var subtitleOverlay: LibassSubtitleSurfaceView? = null
  @Volatile private var libassRenderer: LibassSubtitleRenderer? = null
  private var libassRendererSize: Pair<Int, Int>? = null
  private val externalAssEnabled = mutableMapOf<String, Boolean>()
  private var externalAudioUris: List<Uri> = emptyList()
  private var pendingExternalAudioUri: Uri? = null
  private var pendingExternalAudioMediaItemUri: Uri? = null
  private var pendingExternalAudioPositionMs: Long = 0L
  private var pendingExternalAudioPlayWhenReady: Boolean = false
  private var subtitleScale = 1f
  private var subtitlePosition = 100
  private var subtitleFontSize = 55
  private var subtitleFontFamily = "sans-serif"
  private var subtitleBold = false
  private var subtitleItalic = false
  private var subtitleStyleFieldMask = 0
  private var subtitleTextColor = android.graphics.Color.WHITE
  private var subtitleBorderColor = android.graphics.Color.BLACK
  private var subtitleBackgroundColor = android.graphics.Color.TRANSPARENT
  private var subtitleBorderSize = 3
  private var subtitlePresentationVisible = true
  private val subtitleStyleThread = HandlerThread("mpvz-subtitle-style").apply { start() }
  private val subtitleStyleHandler = Handler(subtitleStyleThread.looper)
  private val assStyleCoalesceMs = 60L
  private val assStyleLock = Any()
  private val pendingAssStyle =
    java.util.concurrent.atomic.AtomicReference<AssStyleSnapshot?>(null)
  private val assStyleRunnable =
    Runnable {
      val style = pendingAssStyle.getAndSet(null) ?: return@Runnable
      // Serialised with release(): a style update must never touch a closed renderer.
      synchronized(assStyleLock) {
        runCatching {
          libassRenderer?.setStyle(
            style.fontFamily,
            style.fontSize,
            style.textColor,
            style.borderColor,
            style.backgroundColor,
            style.borderSize,
            style.bold,
            style.italic,
            style.fieldMask,
          )
        }
      }
    }
  private val subtitleViewRunnable = Runnable { configureSubtitleView() }
  private var loopASeconds: Double? = null
  private var loopBSeconds: Double? = null
  private val loopHandler = Handler(Looper.getMainLooper())
  private var pendingSeekDisplayPositionMs: Long? = null
  private var initialResumeTargetMs: Long? = null
  private var lastKnownDurationMs: Long = 0L
  private var localBufferingStartedAtMs: Long? = null
  private var localStallRecoveryAttempts: Int = 0
  private var localStallFallbackEmitted: Boolean = false
  private var pendingExternalSelectionId: String? = null
  var hasEstablishedPlaybackPosition: Boolean = false
    private set
  private val seekDispatcher = NativeSeekDispatcher(
    nowMs = { SystemClock.uptimeMillis() },
    postDelayed = { task, delayMs -> loopHandler.postDelayed(task, delayMs); Unit },
    removeCallbacks = { task -> loopHandler.removeCallbacks(task) },
    dispatch = { targetMs, committed ->
      val durationMs = knownDurationMs()
      val clampedTargetMs =
        if (committed) {
          NativeSeekBoundsPolicy.clampCommittedSeekTargetMs(targetMs, durationMs)
        } else {
          NativeSeekBoundsPolicy.clampPreviewSeekTargetMs(targetMs, durationMs)
        }
      if (
        NativeSeekBoundsPolicy.shouldClearEndedUri(
          targetMs = clampedTargetMs,
          durationMs = durationMs,
          isEnded = player.playbackState == Player.STATE_ENDED,
        )
      ) {
        endedUri = null
      }
      pendingSeekDisplayPositionMs = clampedTargetMs
      val stallDurationMs = currentLocalBufferingDurationMs()
      if (
        committed &&
        LocalStallRecoveryPolicy.shouldRecoverNativeOnUserAction(
          isLocalSource = isPreparedSourceLocal(),
          hasEstablishedPlaybackPosition = hasEstablishedPlaybackPosition,
          isBuffering = player.playbackState == Player.STATE_BUFFERING,
          hasError = player.playerError != null,
          stallDurationMs = stallDurationMs,
        )
      ) {
        Log.w(logTag, "recovering stalled local playback on seek targetMs=$clampedTargetMs stallMs=$stallDurationMs")
        if (!recoverLocalStalledPipeline(clampedTargetMs)) {
          player.seekTo(clampedTargetMs)
        }
      } else {
        // Preserve the tested UHD/Dolby Vision keyframe policy. Preview seeks are throttled;
        // releasing the thumb immediately dispatches the final target without preparing again.
        Log.d(logTag, "seek targetMs=$clampedTargetMs committed=$committed ${bufferingLogState()}")
        player.seekTo(clampedTargetMs)
      }
      publishPlaybackSnapshot()
    },
  )
  private val timelineRunnable = object : Runnable {
    override fun run() {
      // Keep the subtitle clock alive while paused, buffering, and immediately
      // after a seek. MPV renders from its current clock in all of these states.
      if (player.currentMediaItem == null) return
      checkLocalBufferingStallWatchdog()
      publishPlaybackSnapshot()
      subtitleOverlay?.setPositionUs(player.currentPosition.coerceAtLeast(0L) * 1000L)
      // Keep the seekbar responsive without forcing a 10 Hz Compose/native snapshot loop on a
      // 4K HDR decoder. Direct commands remain immediate; the UI only needs a quarter-second tick.
      loopHandler.postDelayed(this, 250L)
    }
  }
  private val loopRunnable = object : Runnable {
    override fun run() {
      val a = loopASeconds
      val b = loopBSeconds
      if (a != null && b != null && b > a && player.currentPosition >= (b * 1000.0).toLong()) {
        player.seekTo((a * 1000.0).toLong())
        if (!player.isPlaying) player.play()
      }
      if (a != null && b != null) loopHandler.postDelayed(this, 150L)
    }
  }
  private var subtitleStyle = CaptionStyleCompat(
    android.graphics.Color.WHITE,
    android.graphics.Color.TRANSPARENT,
    android.graphics.Color.TRANSPARENT,
    CaptionStyleCompat.EDGE_TYPE_OUTLINE,
    android.graphics.Color.BLACK,
    null,
  )
  private val _snapshot = MutableStateFlow(NativePlaybackSnapshot(media3Flow = _flowDiagnostics.value))
  val snapshot: StateFlow<NativePlaybackSnapshot> = _snapshot.asStateFlow()
  private val _subtitleCueText = MutableStateFlow("")
  val subtitleCueText: StateFlow<String> = _subtitleCueText.asStateFlow()
  private var selectedNativeSubtitleKey: Pair<Int, Int>? = null
  private val _hasRenderedFirstFrame = MutableStateFlow(false)
  val hasRenderedFirstFrame: StateFlow<Boolean> = _hasRenderedFirstFrame.asStateFlow()
  private val _renderedFirstFrameToken = MutableStateFlow<NativePlaybackErrorToken?>(null)
  val currentPlayer: Player get() = player
  private val playbackMediaEpoch = AtomicLong(0L)
  internal val currentPlaybackMediaEpoch: Long get() = playbackMediaEpoch.get()
  private fun tagMediaItemForNextPlayback(mediaItem: MediaItem): MediaItem {
    val token = NativePlaybackErrorToken(
      mediaItemEpoch = playbackMediaEpoch.incrementAndGet(),
      playbackGeneration = PlaybackSession.state.value.generation,
    )
    surfaceCrop.detach()
    _hasRenderedFirstFrame.value = false
    _renderedFirstFrameToken.value = null
    _currentPlaybackErrorToken.value = null
    return mediaItem.buildUpon().setTag(token).build()
  }

  private fun playbackErrorTokenFor(eventTime: AnalyticsListener.EventTime): NativePlaybackErrorToken? {
    val eventTimeline = eventTime.timeline
    if (eventTimeline.isEmpty) return null
    val eventWindowIndex = eventTime.windowIndex
    val windowIndex = if (eventWindowIndex in 0 until eventTimeline.windowCount) {
      eventWindowIndex
    } else {
      val mediaPeriodId = eventTime.mediaPeriodId ?: return null
      val periodIndex = eventTimeline.getIndexOfPeriod(mediaPeriodId.periodUid)
      if (periodIndex == C.INDEX_UNSET) return null
      eventTimeline.getPeriod(periodIndex, Timeline.Period()).windowIndex
    }
    if (windowIndex !in 0 until eventTimeline.windowCount) return null
    val mediaItem = eventTimeline.getWindow(windowIndex, Timeline.Window()).mediaItem
    return PlaybackItemEpochPolicy.tokenFromMediaItemTag(mediaItem.localConfiguration?.tag)
  }

  private fun isCurrentPlaybackToken(token: NativePlaybackErrorToken): Boolean =
    PlaybackItemEpochPolicy.isCurrent(
      token,
      currentEpoch = currentPlaybackMediaEpoch,
      currentPlaybackGeneration = PlaybackSession.state.value.generation,
    )

  private fun invalidatePlaybackMediaItemToken() {
    playbackMediaEpoch.incrementAndGet()
  }
  internal var onEnded: ((NativePlaybackErrorToken) -> Unit)? = null
  internal var onPlaybackError: ((PlaybackException, NativePlaybackErrorToken) -> Unit)? = null
  internal var onExternalAudioFailed: ((Uri) -> Unit)? = null
  private var endedUri: Uri? = null
  private var metadataChapters: List<NativeChapter> = emptyList()
  @Volatile private var scannedChapters: List<NativeChapter> = emptyList()
  private var scannedChaptersPath: String? = null
  @Volatile private var chapterScanGeneration: Int = 0
  @Volatile private var chapterScanThread: Thread? = null
  private val _currentPlaybackErrorToken = MutableStateFlow<NativePlaybackErrorToken?>(null)
  private var preparationStartedAtMs: Long = 0L
  private var preparationUri: Uri? = null
  private var sourceSizeBytes: Long = 0L
  private var videoDecoderName: String? = null
  private var audioDecoderName: String? = null
  @Volatile private var currentVideoFormat: Format? = null
  private var currentAudioFormat: Format? = null
  private var currentVideoSize: VideoSize? = null
  private var videoDecoderCounters: DecoderCounters? = null
  private var videoFrameCounterBaseline = NativeVideoFrameCounts.ZERO
  private var frameProcessingOffsetTotalUs = 0L
  private var frameProcessingSampleCount = 0L
  private var frameProcessingOffsetLastUs = 0L
  private var bandwidthEstimateBps = 0L
  private var bandwidthBytesLoaded = 0L
  private var selectedNativeSubtitleSelection: NativeSubtitleSelection? = null
  private var restoringNativeSubtitleSelection = false
  private var desiredAudioSelection: TrackSelection? = null
  private var desiredSubtitleSelection: TrackSelection? = null
  private var audioSelectionRestored = false
  private var subtitleSelectionRestored = false
  private var restoringTrackSelections = false

  private val analyticsListener = object : AnalyticsListener {
    override fun onVideoEnabled(
      eventTime: AnalyticsListener.EventTime,
      decoderCounters: DecoderCounters,
    ) {
      if (this@NativeMedia3Engine.videoDecoderCounters !== decoderCounters) {
        decoderCounters.ensureUpdated()
        videoFrameCounterBaseline = NativeVideoFrameCounts.ZERO
      }
      this@NativeMedia3Engine.videoDecoderCounters = decoderCounters
      publishSnapshot()
    }

    override fun onVideoDisabled(
      eventTime: AnalyticsListener.EventTime,
      decoderCounters: DecoderCounters,
    ) {
      decoderCounters.ensureUpdated()
      this@NativeMedia3Engine.videoDecoderCounters = decoderCounters
      publishSnapshot()
    }

    override fun onVideoDecoderInitialized(
      eventTime: AnalyticsListener.EventTime,
      decoderName: String,
      initializedTimestampMs: Long,
      initializationDurationMs: Long,
    ) {
      videoDecoderName = decoderName
      publishSnapshot()
    }

    override fun onAudioDecoderInitialized(
      eventTime: AnalyticsListener.EventTime,
      decoderName: String,
      initializedTimestampMs: Long,
      initializationDurationMs: Long,
    ) {
      audioDecoderName = decoderName
      publishSnapshot()
    }

    override fun onVideoInputFormatChanged(
      eventTime: AnalyticsListener.EventTime,
      format: Format,
      decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?,
    ) {
      val eventToken = playbackErrorTokenFor(eventTime)
      if (eventToken != null && !isCurrentPlaybackToken(eventToken)) return
      // Decoder metadata updates for the same geometry must not undo the crop.
      val previous = currentVideoFormat
      if (previous != null && (previous.width != format.width || previous.height != format.height ||
          previous.pixelWidthHeightRatio != format.pixelWidthHeightRatio)
      ) surfaceCrop.detach()
      currentVideoFormat = format
      attachedView?.let(::applyVideoViewport)
      applyVideoFilters(
        expectedPlaybackToken = eventToken,
        requireVerifiedEventToken = true,
      )
      NativeMediaMetadata.publish(currentVideoFormat, currentAudioFormat)
      if (BuildConfig.DEBUG) {
        val colorInfo = format.colorInfo
        val flowSink = media3FlowSink
        val flowInterpolationEnabled = flowSink?.isInterpolationEnabled() == true
        val flowFormatEligible = flowSink?.isPreflightAvailable() == true &&
          Media3FlowVideoSink.supportsFormat(format, flowInterpolationEnabled)
        android.util.Log.i(
          "Mpv∞-Media3Flow",
          "MPVFLOW_DIAGNOSTIC component=native-media3 event=video_input_format " +
            "mime=${format.sampleMimeType ?: "unknown"} codecs=${format.codecs ?: "unknown"} " +
            "resolution=${format.width}x${format.height} " +
            "color_space=${colorInfo?.colorSpace ?: Format.NO_VALUE} " +
            "color_range=${colorInfo?.colorRange ?: Format.NO_VALUE} " +
            "color_transfer=${colorInfo?.colorTransfer ?: Format.NO_VALUE} " +
            "luma_bitdepth=${colorInfo?.lumaBitdepth ?: Format.NO_VALUE} " +
            "chroma_bitdepth=${colorInfo?.chromaBitdepth ?: Format.NO_VALUE} " +
            "hdr_static_metadata=${colorInfo?.hdrStaticInfo?.let { it.isNotEmpty() } == true} " +
            "flow_runtime_enabled=$flowInterpolationEnabled flow_format_eligible=$flowFormatEligible",
        )
      }
      publishSnapshot()
    }

    override fun onAudioInputFormatChanged(
      eventTime: AnalyticsListener.EventTime,
      format: Format,
      decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?,
    ) {
      currentAudioFormat = format
      NativeMediaMetadata.publish(currentVideoFormat, currentAudioFormat)
      publishSnapshot()
    }

    override fun onDroppedVideoFrames(
      eventTime: AnalyticsListener.EventTime,
      droppedFrames: Int,
      elapsedMs: Long,
    ) {
      if (droppedFrames > 0) {
        publishPlaybackSnapshot()
      }
    }

    override fun onVideoFrameProcessingOffset(
      eventTime: AnalyticsListener.EventTime,
      totalProcessingOffsetUs: Long,
      frameCount: Int,
    ) {
      if (frameCount > 0) {
        frameProcessingOffsetTotalUs += totalProcessingOffsetUs
        frameProcessingSampleCount += frameCount.toLong()
        frameProcessingOffsetLastUs = totalProcessingOffsetUs / frameCount
        publishPlaybackSnapshot()
      }
    }

    override fun onBandwidthEstimate(
      eventTime: AnalyticsListener.EventTime,
      totalLoadTimeMs: Int,
      totalBytesLoaded: Long,
      bitrateEstimate: Long,
    ) {
      bandwidthEstimateBps = bitrateEstimate.coerceAtLeast(0L)
      bandwidthBytesLoaded = totalBytesLoaded.coerceAtLeast(0L)
      publishSnapshot()
    }

    override fun onRenderedFirstFrame(
      eventTime: AnalyticsListener.EventTime,
      output: Any,
      renderTimeMs: Long,
    ) {
      val itemToken = playbackErrorTokenFor(eventTime) ?: return
      if (isCurrentPlaybackToken(itemToken)) _renderedFirstFrameToken.value = itemToken
    }

    override fun onPlayerError(eventTime: AnalyticsListener.EventTime, error: PlaybackException) {
      val pending = pendingExternalAudioUri
      val pendingItemUri = pendingExternalAudioMediaItemUri
      if (pending != null && player.currentMediaItem?.localConfiguration?.uri == pendingItemUri) {
        pendingExternalAudioUri = null
        pendingExternalAudioMediaItemUri = null
        externalAudioUris = externalAudioUris.filter { it != pending }
        sdrEffectsInitAttempted = false
        sdrEffectsInitAttemptedItemKey = null
        val current = player.currentMediaItem
        if (current?.localConfiguration != null) {
          val rollbackPlayWhenReady = player.playWhenReady
          val rollbackPositionMs = player.currentPosition.coerceAtLeast(0L)
          val tagged = tagMediaItemForNextPlayback(current)
          player.setMediaSource(buildPlaybackMediaSource(tagged), rollbackPositionMs)
          player.prepare()
          player.playWhenReady = rollbackPlayWhenReady
          publishSnapshot()
        }
        onExternalAudioFailed?.invoke(pending)
        Log.w(logTag, "External audio source failed to load; removed $pending", error)
        return
      }
      if (pending != null) {
        externalAudioUris = externalAudioUris.filter { it != pending }
        pendingExternalAudioUri = null
        pendingExternalAudioMediaItemUri = null
        pendingExternalAudioPositionMs = 0L
        pendingExternalAudioPlayWhenReady = false
      }
      val itemToken = playbackErrorTokenFor(eventTime) ?: run {
        // An initial error can arrive with an unusable EventTime. Only recover the current
        // MediaItem token when Media3 identifies this exact exception as the player's current
        // error; never reuse an arbitrary prior token.
        val currentItem = player.currentMediaItem
        val currentToken = PlaybackItemEpochPolicy.tokenFromMediaItemTag(
          currentItem?.localConfiguration?.tag,
        )
        if (player.playerError === error && currentToken != null && PlaybackItemEpochPolicy.isCurrent(
            currentToken,
            currentEpoch = currentPlaybackMediaEpoch,
            currentPlaybackGeneration = PlaybackSession.state.value.generation,
          )
        ) currentToken else null
      }
      if (itemToken == null) {
        Log.e(logTag, "Ignoring Native playback error without provable current-item identity", error)
        return
      }
      _currentPlaybackErrorToken.value = itemToken
      Log.e(logTag, "player error itemEpoch=${itemToken.mediaItemEpoch}", error)
      publishPlaybackSnapshot()
      onPlaybackError?.let { callback ->
        runCatching { callback(error, itemToken) }
          .onFailure { Log.e(logTag, "Native playback error callback failed", it) }
      }
    }
  }

  private val listener = object : Player.Listener {
    override fun onVideoSizeChanged(videoSize: VideoSize) {
      currentVideoSize = videoSize
      publishPlaybackSnapshot()
      // PlayerView's own component listener also responds to this event and writes the source
      // ratio into exo_content_frame. Run after it so a user-selected custom viewport remains
      // authoritative; for normal modes restore the actual cached source ratio rather than 0f.
      attachedView?.let { view ->
        view.post { if (attachedView === view) applyVideoViewport(view) }
      }
    }

    override fun onRenderedFirstFrame() {
      val itemToken = PlaybackItemEpochPolicy.tokenFromMediaItemTag(
        player.currentMediaItem?.localConfiguration?.tag,
      )
      if (itemToken == null || !PlaybackItemEpochPolicy.isCurrent(
          itemToken,
          currentEpoch = currentPlaybackMediaEpoch,
          currentPlaybackGeneration = PlaybackSession.state.value.generation,
        )
      ) return
      val uri = player.currentMediaItem?.localConfiguration?.uri
      val elapsed = preparationStartedAtMs.takeIf { it > 0L }?.let { SystemClock.elapsedRealtime() - it }
      Log.d(logTag, "first frame rendered uri=$uri prepareElapsedMs=$elapsed")
      localBufferingStartedAtMs = null
      localStallRecoveryAttempts = 0
      localStallFallbackEmitted = false
      _hasRenderedFirstFrame.value = true
      attachedView?.let(::applyVideoViewport)
      publishPlaybackSnapshot()
      attachedView?.post {
        ensureLibassRenderer()
        configureSubtitleView()
      }
    }
    override fun onPlaybackStateChanged(playbackState: Int) {
      val pending = pendingExternalAudioUri
      if (pending != null && playbackState == Player.STATE_READY && player.playerError == null) {
        val pendingIndex = externalAudioUris.indexOf(pending)
        val hasPendingAudioTrack =
          pendingIndex >= 0 &&
            player.currentTracks.groups.any { group ->
              group.type == C.TRACK_TYPE_AUDIO &&
                (0 until group.length).any { index ->
                  NativeMergedTrackCodec.externalAudioIndex(
                    group.getTrackFormat(index).id,
                    externalAudioUris.size,
                  ) == pendingIndex
                }
            }
        if (hasPendingAudioTrack) {
          pendingExternalAudioUri = null
          pendingExternalAudioMediaItemUri = null
          pendingExternalAudioPositionMs = 0L
          pendingExternalAudioPlayWhenReady = false
        } else {
          // The picked file prepared but exposes no audio track; remove it and restore playback.
          pendingExternalAudioUri = null
          pendingExternalAudioMediaItemUri = null
          // Capture the current audio selection before removing the last external source, so a
          // non-default track (for example Japanese) stays selected after the rebuild.
          val previousAudioSelection = captureTrackSelection(C.TRACK_TYPE_AUDIO)
          // Capture the current playback intent and position at rollback time, so a pause or
          // seek made while the file was loading is not undone by reverting to the add-time values.
          val rollbackPlayWhenReady = player.playWhenReady
          val rollbackPositionMs = player.currentPosition.coerceAtLeast(0L)
          pendingExternalAudioPositionMs = 0L
          pendingExternalAudioPlayWhenReady = false
          externalAudioUris = externalAudioUris.filter { it != pending }
          sdrEffectsInitAttempted = false
          sdrEffectsInitAttemptedItemKey = null
          if (previousAudioSelection != null) {
            desiredAudioSelection = PlaybackStatePersistence.decodeSelection(previousAudioSelection)
            audioSelectionRestored = false
          }
          val current = player.currentMediaItem
          if (current?.localConfiguration != null) {
            val tagged = tagMediaItemForNextPlayback(current)
            player.setMediaSource(
              buildPlaybackMediaSource(tagged),
              rollbackPositionMs,
            )
            player.prepare()
            player.playWhenReady = rollbackPlayWhenReady
            publishSnapshot()
          }
          onExternalAudioFailed?.invoke(pending)
          Log.w(logTag, "External audio source exposed no audio track; removed $pending")
          return
        }
      }
      if (playbackState == Player.STATE_READY) {
        hasEstablishedPlaybackPosition = true
        localBufferingStartedAtMs = null
        localStallRecoveryAttempts = 0
        localStallFallbackEmitted = false
        if (seekDispatcher.pendingPositionMs == null) {
          pendingSeekDisplayPositionMs = null
          initialResumeTargetMs = null
        }
      } else if (playbackState == Player.STATE_BUFFERING) {
        if (
          isPreparedSourceLocal() &&
          hasEstablishedPlaybackPosition &&
          player.currentMediaItem != null &&
          player.playerError == null &&
          localBufferingStartedAtMs == null
        ) {
          localBufferingStartedAtMs = SystemClock.elapsedRealtime()
        }
      } else {
        localBufferingStartedAtMs = null
        if (seekDispatcher.pendingPositionMs == null) {
          pendingSeekDisplayPositionMs = null
          initialResumeTargetMs = null
        }
      }
      Log.d(logTag, "playback state=$playbackState ${bufferingLogState()}")
      if (playbackState == Player.STATE_ENDED) {
        val mediaItem = player.currentMediaItem
        val uri = mediaItem?.localConfiguration?.uri
        val itemToken = PlaybackItemEpochPolicy.tokenFromMediaItemTag(mediaItem?.localConfiguration?.tag)
        if (uri != null && itemToken != null &&
          PlaybackItemEpochPolicy.isCurrent(
            itemToken,
            currentEpoch = currentPlaybackMediaEpoch,
            currentPlaybackGeneration = PlaybackSession.state.value.generation,
          ) && uri != endedUri
        ) {
          endedUri = uri
          onEnded?.invoke(itemToken)
        }
      }
    }
    override fun onCues(cueGroup: CueGroup) {
      // This is only a text bridge for embedded translation. Media3/ass-media still renders the
      // original cue through PlayerView/libass; no cue is converted or re-rendered here.
      _subtitleCueText.value = cueGroup.cues
        .mapNotNull { it.text?.toString()?.trim()?.takeIf(String::isNotBlank) }
        .joinToString("\n")
    }
    override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
      val elapsed = preparationStartedAtMs.takeIf { it > 0L }?.let { SystemClock.elapsedRealtime() - it }
      Log.d(logTag, "timeline changed reason=$reason windowCount=${timeline.windowCount} prepareElapsedMs=$elapsed uri=$preparationUri")
    }

    override fun onTracksChanged(tracks: Tracks) {
      val elapsed = preparationStartedAtMs.takeIf { it > 0L }?.let { SystemClock.elapsedRealtime() - it }
      val types = tracks.groups.joinToString(",") { it.type.toString() }
      val selectedText = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
        .sumOf { group -> (0 until group.length).count { group.isTrackSelected(it) } }
      Log.d(logTag, "tracks changed groups=${tracks.groups.size} types=$types selectedText=$selectedText prepareElapsedMs=$elapsed uri=$preparationUri")
      tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.forEach { group ->
        (0 until group.length).forEach { index ->
          val format = group.getTrackFormat(index)
          Log.d(logTag, "text track group=${group.mediaTrackGroup.id} index=$index selected=${group.isTrackSelected(index)} mime=${format.sampleMimeType} codecs=${format.codecs} label=${format.label} language=${format.language}")
        }
      }
      applyRestoredTrackSelections(tracks)
      restoreSelectedNativeSubtitle(tracks)
      applyPendingExternalSelection()
    }

    override fun onIsLoadingChanged(isLoading: Boolean) {
      val elapsed = preparationStartedAtMs.takeIf { it > 0L }?.let { SystemClock.elapsedRealtime() - it }
      Log.d(logTag, "loading=$isLoading prepareElapsedMs=$elapsed ${bufferingLogState()}")
      // Player.STATE_READY can arrive while loading is still true (for example after a seek). The
      // loading=false edge must reach the controls snapshot too, or its buffering badge can stick.
      publishSnapshot()
    }

    override fun onMetadata(metadata: Metadata) {
      // Media3 emits transient metadata callbacks while the indexed source is replacing the fast
      // source. Do not erase the already-published chapter list when that callback has no chapters.
      metadataEntriesToChapters(metadata).takeIf { it.isNotEmpty() }?.let { metadataChapters = it }
      publishSnapshot()
    }

    override fun onEvents(player: Player, events: Player.Events) {
      if (events.contains(Player.EVENT_POSITION_DISCONTINUITY)) surfaceCrop.onSeek()
      if (events.contains(Player.EVENT_TRACKS_CHANGED)) configureSubtitleView()
      if (events.contains(Player.EVENT_TRACKS_CHANGED) ||
        events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) ||
        events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED) ||
        events.contains(Player.EVENT_IS_PLAYING_CHANGED) ||
        events.contains(Player.EVENT_PLAYER_ERROR)
      ) {
        publishSnapshot()
      }
    }
  }
  init {
    // Keep Native playback in Android's media-audio focus lifecycle. A reused Media3 player can
    // otherwise continue buffering after a video item while the next music item has no focus.
    player.setAudioAttributes(
      AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .build(),
      true,
    )
    player.setHandleAudioBecomingNoisy(true)
    assHandler.init(player)
    Log.i(logTag, "Native Media3 configured: stuckBufferingDetectionTimeoutMs=${Int.MAX_VALUE}")
    // Large UHD/Dolby Vision files can take a long time to decode an exact frame after a seek.
    // Start at the nearest keyframe so the decoder can resume immediately and refill forward.
    player.setSeekParameters(SeekParameters.CLOSEST_SYNC)
    player.addListener(listener)
    player.addAnalyticsListener(analyticsListener)
  }

  fun attach(view: PlayerView) {
    surfaceCrop.detach()
    attachedView?.player = null
    attachedView = view
    subtitleOverlay = view.rootView.findViewById(R.id.media3_subtitle_overlay)
    subtitleOverlay?.visibility = View.GONE
    view.subtitleView?.withAssSupport(assHandler)
    ensureLibassRenderer()
    // Keep Media3's SurfaceView on the default bottom hardware video-overlay plane so HWC can
    // promote 10-bit HDR surfaces to zero-copy DEVICE composition. MPVView is GONE while Native
    // is active, and normal sibling Views (SubtitleView, Compose overlays) draw above this plane.
    (view.videoSurfaceView as? SurfaceView)?.setZOrderMediaOverlay(false)
    view.useController = false
    applyVideoViewport(view)
    view.player = player
    applyVideoScale()
    applyVideoFilters()
    media3FlowSink?.setVideoAspect(media3OutputAspect(videoAspect.aspect(), customAspectRatio))
    configureSubtitleView()
    view.post {
      if (attachedView !== view) return@post
      // PlayerView may apply its natural ratio while binding the player. Reapply persisted policy
      // after that callback, including across Activity recreation/view reattachment.
      applyVideoViewport(view)
      applyVideoScale()
      configureSubtitleView()
    }
    startTimelineUpdates()
  }

  /** Re-measure the Media3 surface after the host activity changes orientation. */
  fun refreshAfterConfigurationChange() {
    val view = attachedView ?: return
    view.post {
      if (attachedView !== view) return@post
      applyVideoViewport(view)
      view.requestLayout()
      view.videoSurfaceView?.requestLayout()
      view.invalidate()
      configureSubtitleView()
    }
  }

  /** Applies interpolation controls and reselects the HDR renderer when its eligibility changes. */
  internal suspend fun applyInterpolationRuntime(
    enabled: Boolean,
    targetFps: Int,
    allowRetryAfterResourceFailure: Boolean = false,
  ): NativeInterpolationRuntimeApplyOutcome {
    val flowSink = media3FlowSink ?: return NativeInterpolationRuntimeApplyOutcome.FLOW_UNAVAILABLE
    val wasEnabled = flowSink.isInterpolationEnabled()
    val currentFormat = currentVideoFormat
    val requestedFormatEligible = currentFormat?.let {
      Media3FlowVideoSink.supportsFormat(it, enabled)
    } ?: true
    if (!flowSink.applyRuntimeInterpolation(
        enabled,
        targetFps,
        requestedFormatEligible,
        allowRetryAfterResourceFailure,
      )
    ) return NativeInterpolationRuntimeApplyOutcome.FLOW_UNAVAILABLE
    val isEnabled = flowSink.isInterpolationEnabled()
    val requiresNativePassthrough = currentFormat?.let {
      Media3FlowVideoSink.requiresNativeHdrPassthrough(it)
    } == true
    if (Media3FlowFormatPolicy.shouldReevaluateNativeRenderer(
        previousInterpolationEnabled = wasEnabled,
        interpolationEnabled = isEnabled,
        requiresNativeHdrPassthrough = requiresNativePassthrough,
      )
    ) {
      if (
        NativeInterpolationRuntimePolicy.shouldReleaseFlowOutputSurfaceBeforeNativeRendererReselect(
          previousInterpolationEnabled = wasEnabled,
          interpolationEnabled = isEnabled,
          requiresNativePassthrough = requiresNativePassthrough,
        )
      ) {
        // Flow's EGL window surface shares PlayerView's BufferQueue; fence its release before the
        // stock MediaCodec renderer reconnects that surface.
        if (!withContext(Dispatchers.IO) { flowSink.clearOutputSurfaceInfoAndAwait() }) {
          Log.e(logTag, "Flow output surface release was not confirmed; native renderer reselection canceled")
          return NativeInterpolationRuntimeApplyOutcome.OUTPUT_SURFACE_RELEASE_FAILED
        }
      }
      nativeTrackSelector.invalidateRendererEligibility()
      Log.i(logTag, "Native Flow renderer eligibility changed; reselecting HDR output path enabled=$isEnabled")
    }
    return NativeInterpolationRuntimeApplyOutcome.APPLIED
  }

  /**
   * Re-prepares the same Native media item after a shortcut changes Flow configuration. Keep the
   * original MediaItem and track parameters so request headers, MIME metadata, and subtitle
   * configurations are not rebuilt or discarded. Keep playback paused while replacing and
   * preparing the item, then restore play intent as soon as Media3 is ready so first-frame output
   * cannot deadlock behind a paused player.
   */
  internal suspend fun restartCurrentItemForInterpolation(
    state: NativeInterpolationRestartState,
    enabled: Boolean,
    targetFps: Int,
    isCurrent: () -> Boolean,
  ): NativeInterpolationRestartResult {
    val item = player.currentMediaItem ?: return NativeInterpolationRestartResult.SUPERSEDED
    val mediaUri = item.localConfiguration?.uri?.toString()
      ?: return NativeInterpolationRestartResult.SUPERSEDED
    if (mediaUri != state.mediaUri || !isCurrent()) return NativeInterpolationRestartResult.SUPERSEDED

    val trackSelectionParameters = player.trackSelectionParameters
    val playbackParameters = player.playbackParameters
    val volume = player.volume
    val hadVideo = currentVideoFormat != null && player.playbackState != Player.STATE_ENDED
    var playStateRestored = false
    var reloadFailed = false
    var readinessListener: Player.Listener? = null
    player.playWhenReady = false
    try {
      val applyOutcome = applyInterpolationRuntime(
          enabled = enabled,
          targetFps = targetFps,
          allowRetryAfterResourceFailure = true,
        )
      val applyResult = NativeInterpolationRestartPolicy.resultForApplyOutcome(applyOutcome)
      if (applyResult != NativeInterpolationRestartResult.APPLIED) {
        reloadFailed = applyResult == NativeInterpolationRestartResult.PLAYBACK_FAILED
        return applyResult
      }
      if (!isCurrent() || player.currentMediaItem != item ||
        player.currentMediaItem?.localConfiguration?.uri?.toString() != state.mediaUri
      ) {
        return NativeInterpolationRestartResult.SUPERSEDED
      }

      seekDispatcher.cancel()
      pendingSeekDisplayPositionMs = state.positionMs
      initialResumeTargetMs = state.positionMs
      hasEstablishedPlaybackPosition = false
      surfaceCrop.detach()
      _hasRenderedFirstFrame.value = false
      endedUri = null
      lastKnownDurationMs = 0L
      videoDecoderName = null
      audioDecoderName = null
      currentVideoFormat = null
      currentAudioFormat = null
      currentVideoSize = null
      NativeMediaMetadata.clear()
      resetVideoFrameCounterBaseline()
      frameProcessingOffsetTotalUs = 0L
      frameProcessingSampleCount = 0L
      frameProcessingOffsetLastUs = 0L
      bandwidthEstimateBps = 0L
      bandwidthBytesLoaded = 0L
      preparationStartedAtMs = SystemClock.elapsedRealtime()
      preparationUri = item.localConfiguration?.uri

      var hasLeftReadyState = player.playbackState != Player.STATE_READY
      val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
          if (playbackState != Player.STATE_READY) hasLeftReadyState = true
        }
      }
      readinessListener = listener
      player.addListener(listener)
      val taggedItem = tagMediaItemForNextPlayback(item)
      player.setMediaSource(buildPlaybackMediaSource(taggedItem), state.positionMs)
      if (player.playbackState != Player.STATE_READY) hasLeftReadyState = true
      player.trackSelectionParameters = trackSelectionParameters
      player.playbackParameters = playbackParameters
      player.volume = volume
      player.prepare()
      publishSnapshot()
      startTimelineUpdates()

      val readySnapshot = withTimeoutOrNull(30_000L) {
        snapshot.first {
          !isCurrent() || player.currentMediaItem != taggedItem || player.playerError != null ||
            (hasLeftReadyState && it.isReady)
        }
      }
      if (!isCurrent() || player.currentMediaItem != taggedItem ||
        player.currentMediaItem?.localConfiguration?.uri?.toString() != state.mediaUri
      ) {
        return NativeInterpolationRestartResult.SUPERSEDED
      }
      if (player.playerError != null || readySnapshot?.isReady != true) {
        reloadFailed = true
        return NativeInterpolationRestartResult.PLAYBACK_FAILED
      }
      // A seeked first frame may not be emitted while Media3 remains paused. Restore autoplay
      // immediately after READY, before waiting for that frame, or the resume can deadlock.
      player.playWhenReady = state.playWhenReady
      if (state.playWhenReady) player.play()
      playStateRestored = true
      publishSnapshot()
      // A paused item must stay paused; only an item that should be advancing can satisfy this
      // rendered-frame wait without changing the user's requested play state.
      if (hadVideo && state.playWhenReady) {
        val expectedFrameToken = PlaybackItemEpochPolicy.tokenFromMediaItemTag(
          taggedItem.localConfiguration?.tag,
        ) ?: return NativeInterpolationRestartResult.PLAYBACK_FAILED
        val frameOutcome = withTimeoutOrNull(30_000L) {
          combine(_renderedFirstFrameToken, _currentPlaybackErrorToken) { frameToken, errorToken ->
            nativeRestartFrameOutcome(
              frameToken = frameToken,
              errorToken = errorToken,
              expectedToken = expectedFrameToken,
              currentEpoch = currentPlaybackMediaEpoch,
              currentPlaybackGeneration = PlaybackSession.state.value.generation,
            )
          }.first { it != NativeRestartFrameOutcome.WAITING }
        }
        if (!isCurrent() || player.currentMediaItem != taggedItem) {
          return NativeInterpolationRestartResult.SUPERSEDED
        }
        if (frameOutcome != NativeRestartFrameOutcome.RENDERED || player.playerError != null) {
          reloadFailed = true
          return NativeInterpolationRestartResult.PLAYBACK_FAILED
        }
      }

      Log.i(
        logTag,
        "Native interpolation reload ready positionMs=${state.positionMs} " +
          "playWhenReady=${player.playWhenReady} isPlaying=${player.isPlaying} " +
          "suppressionReason=${player.playbackSuppressionReason}",
      )
      return NativeInterpolationRestartResult.APPLIED
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (error: Exception) {
      reloadFailed = true
      Log.e(logTag, "Native interpolation controlled reload failed", error)
      return NativeInterpolationRestartResult.PLAYBACK_FAILED
    } finally {
      readinessListener?.let { player.removeListener(it) }
      if (!playStateRestored && !reloadFailed && isCurrent() &&
        player.currentMediaItem?.localConfiguration?.uri?.toString() == state.mediaUri
      ) {
        if (state.playWhenReady) player.play() else player.pause()
      }
    }
  }

  fun setDynamicCrop(enabled: Boolean) {
    if (dynamicCrop == enabled) return
    dynamicCrop = enabled
    media3FlowSink?.dynamicCropEnabled = enabled
    attachedView?.let(::applyVideoViewport)
    if (media3FlowSink?.flowRendererActive == true && !player.isPlaying) media3FlowSink.redraw()
  }

  fun setVideoAspect(aspect: VideoAspect) {
    videoAspect.select(aspect)
    customAspectRatio = null
    media3FlowSink?.setVideoAspect(aspect)
    attachedView?.let(::applyVideoViewport)
  }

  /** Apply a user-selected display ratio to Media3's actual content viewport. */
  fun setCustomAspectRatio(ratio: Double) {
    val value = media3ContentAspectRatio(ratio).takeIf { it > 0f }
    if (value == null) {
      setVideoAspect(VideoAspect.Fit)
      return
    }
    customAspectRatio = value
    videoAspect.select(VideoAspect.Fit)
    // The content frame already defines the requested ratio; fitting again inside it would
    // preserve the source ratio and make this control appear ineffective with Flow enabled.
    media3FlowSink?.setVideoAspect(media3OutputAspect(videoAspect.aspect(), customAspectRatio))
    attachedView?.let(::applyVideoViewport)
  }

  private fun applyVideoViewport(view: PlayerView) {
    val format = currentVideoFormat
    val inFlow = media3FlowSink?.flowRendererActive == true
    val canCrop = dynamicCrop && format != null && format.rotationDegrees == 0 &&
      format.drmInitData == null && format.cryptoType == C.CRYPTO_TYPE_NONE
    // Flow fits the picture in its own final shader. With a direct decoder, preserve
    // the natural aspect even when Android cannot supply a sample (e.g. secure output).
    if (canCrop && !inFlow && _hasRenderedFirstFrame.value) surfaceCrop.attach(view)
    else surfaceCrop.detach()
    view.resizeMode = if (canCrop && inFlow) {
      AspectRatioFrameLayout.RESIZE_MODE_FILL
    } else if (canCrop) {
      AspectRatioFrameLayout.RESIZE_MODE_FIT
    } else if (customAspectRatio != null) {
      androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
    } else {
      videoAspect.resizeMode()
    }
    val content = view.findViewById<AspectRatioFrameLayout>(
      androidx.media3.ui.R.id.exo_content_frame,
    )
    val ratio = customAspectRatio.takeUnless { canCrop } ?: media3NaturalContentAspectRatio(currentVideoSize)
    // A zero ratio disables AspectRatioFrameLayout's natural measurement. Only write a ratio when
    // one is known; otherwise let PlayerView keep its own pending video-size behavior intact.
    ratio?.let { content?.setAspectRatio(it) }
  }

  fun setZoom(zoom: Float) {
    videoZoom = zoom.coerceIn(-1f, 3f)
    applyVideoScale()
  }

  fun setHorizontalFlip(enabled: Boolean) {
    horizontalFlip = enabled
    applyVideoScale()
  }

  fun setVerticalFlip(enabled: Boolean) {
    verticalFlip = enabled
    applyVideoScale()
  }

  private fun applyVideoScale() {
    val scale = videoScaleFactors(videoZoom, horizontalFlip, verticalFlip)
    attachedView?.let { playerView ->
      playerView.clipChildren = false
      playerView
        .findViewById<AspectRatioFrameLayout>(androidx.media3.ui.R.id.exo_content_frame)
        ?.clipChildren = false
    }
    attachedView?.videoSurfaceView?.apply {
      scaleX = scale.x * directCropScale
      scaleY = scale.y * directCropScale
      translationX = videoPanX
      translationY = videoPanY
      invalidate()
    }
    attachedView?.invalidate()
  }

  fun setPan(x: Float, y: Float) {
    videoPanX = x
    videoPanY = y
    applyVideoScale()
  }

  fun setZoomAndPan(zoom: Float, x: Float, y: Float) {
    videoZoom = zoom.coerceIn(VideoZoomPanMath.MIN_ZOOM, VideoZoomPanMath.MAX_ZOOM)
    videoPanX = x
    videoPanY = y
    applyVideoScale()
  }

  fun setVideoFilterConfig(config: NativeVideoFilterConfig) {
    currentFilterConfig = config
    applyVideoFilters()
  }

  private fun applyVideoFilters(
    expectedPlaybackToken: NativePlaybackErrorToken? = null,
    requireVerifiedEventToken: Boolean = false,
  ) {
    val config = currentFilterConfig
    val format = currentVideoFormat
    val requiresHdrPassthrough =
      format == null ||
        ColorInfo.isTransferHdr(format.colorInfo) ||
        Media3FlowVideoSink.requiresNativeHdrPassthrough(format)
    val shouldInvokeMedia3 =
      NativeVideoFilterPolicy.shouldInvokeMedia3SetVideoEffects(
        config = config,
        hasFlowSink = media3FlowSink != null,
        requiresHdrPassthrough = requiresHdrPassthrough,
        effectsPipelineInitialized = media3EffectsPipelineInitialized,
        playerIsIdle = player.playbackState == Player.STATE_IDLE,
      )
    if (media3FlowSink == null && !requiresHdrPassthrough && shouldInvokeMedia3) {
      val effects = NativeVideoFilterPolicy.buildMedia3Effects(config)
      val applied = runCatching {
        player.setVideoEffects(effects)
        true
      }.getOrElse { error ->
        Log.w(logTag, "Unable to apply Media3 video effects; falling back to RenderEffect", error)
        false
      }
      if (applied) {
        media3EffectsPipelineInitialized = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
          attachedView?.setRenderEffect(null)
        }
        return
      }
      applyViewColorFilterFallback(config)
      return
    }
    val currentItemKey = player.currentMediaItem?.localConfiguration?.uri?.toString()
    if (
      NativeVideoFilterPolicy.canAttemptSdrEffectsInit(
        attempted = sdrEffectsInitAttempted,
        attemptedItemKey = sdrEffectsInitAttemptedItemKey,
        currentItemKey = currentItemKey,
      ) &&
      NativeVideoFilterPolicy.shouldReinitializeForSdrEffects(
        config = config,
        hasFlowSink = media3FlowSink != null,
        requiresHdrPassthrough = requiresHdrPassthrough,
        effectsPipelineInitialized = media3EffectsPipelineInitialized,
        playerIsIdle = player.playbackState == Player.STATE_IDLE,
      )
    ) {
      if (
        reinitializePlayerForSdrEffects(
          config = config,
          expectedPlaybackToken = expectedPlaybackToken,
          requireVerifiedEventToken = requireVerifiedEventToken,
        )
      ) {
        return
      }
    }
    if (media3FlowSink == null && shouldInvokeMedia3) {
      runCatching {
        player.setVideoEffects(emptyList())
        if (player.playbackState == Player.STATE_IDLE) {
          media3EffectsPipelineInitialized = false
        }
      }
    }
    if (requiresHdrPassthrough) {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        attachedView?.setRenderEffect(null)
      }
      return
    }
    applyViewColorFilterFallback(config)
  }

  private fun reinitializePlayerForSdrEffects(
    config: NativeVideoFilterConfig,
    expectedPlaybackToken: NativePlaybackErrorToken? = null,
    requireVerifiedEventToken: Boolean = false,
  ): Boolean {
    val currentItem = player.currentMediaItem ?: return false
    val mediaUri = currentItem.localConfiguration?.uri ?: return false
    val currentItemToken = PlaybackItemEpochPolicy.tokenFromMediaItemTag(currentItem.localConfiguration?.tag)
    if (
      !NativeVideoFilterPolicy.canRestartForFormatCallback(
        eventToken = expectedPlaybackToken,
        currentItemToken = currentItemToken,
        requireEventToken = requireVerifiedEventToken,
        isCurrentToken = ::isCurrentPlaybackToken,
      )
    ) {
      return false
    }
    sdrEffectsInitAttempted = true
    sdrEffectsInitAttemptedItemKey = mediaUri.toString()
    val rawResumeMs = (positionForPersistenceMs() ?: player.currentPosition).coerceAtLeast(0L)
    val durationMs = knownDurationMs()
    val resumeMs = if (durationMs > 0L) rawResumeMs.coerceIn(0L, durationMs) else rawResumeMs
    val targetPlayWhenReady = player.playWhenReady
    val trackSelectionParameters = player.trackSelectionParameters
    val playbackParameters = player.playbackParameters
    val volume = player.volume
    val effects = NativeVideoFilterPolicy.buildMedia3Effects(config)

    endedUri = null
    pendingSeekDisplayPositionMs = resumeMs
    player.stop()
    val applied = runCatching {
      player.setVideoEffects(effects)
      true
    }.getOrElse { error ->
      Log.w(logTag, "Unable to initialize legacy Media3 SDR video effects", error)
      false
    }
    if (applied) {
      media3EffectsPipelineInitialized = true
    }
    val taggedItem = tagMediaItemForNextPlayback(currentItem)
    player.setMediaSource(buildPlaybackMediaSource(taggedItem), resumeMs)
    player.trackSelectionParameters = trackSelectionParameters
    player.playbackParameters = playbackParameters
    player.volume = volume
    player.prepare()
    player.playWhenReady = targetPlayWhenReady
    if (targetPlayWhenReady) player.play()
    publishPlaybackSnapshot()
    return applied
  }

  private fun applyViewColorFilterFallback(config: NativeVideoFilterConfig) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val view = attachedView ?: return
    if (config.isIdentity()) {
      view.setRenderEffect(null)
    } else {
      val matrix = NativeVideoFilterPolicy.buildColorMatrixValues(config)
      view.setRenderEffect(RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(matrix)))
    }
  }

  fun setVolumeScale(scale: Float) {
    player.volume = scale.coerceIn(0f, 1f)
  }

  fun setSubtitleScale(scale: Float) {
    subtitleScale = scale.coerceIn(0.1f, 5f)
    loopHandler.removeCallbacks(subtitleViewRunnable)
    configureSubtitleView()
  }

  fun setSubtitlePosition(position: Int) {
    subtitlePosition = position.coerceIn(0, 150)
    loopHandler.removeCallbacks(subtitleViewRunnable)
    configureSubtitleView()
  }

  private fun hasActiveLibassOverlayTrack(): Boolean {
    val hasRendererTracks = runCatching {
      libassRenderer?.getTrackIds()?.isNotEmpty() == true
    }.getOrDefault(false)
    return hasRendererTracks || externalAssEnabled.values.any { it }
  }

  /** Hide/show subtitle presentation only; keep the selected Media3 text track active. */
  fun setSubtitlePresentationVisible(visible: Boolean) {
    subtitlePresentationVisible = visible
    attachedView?.subtitleView?.visibility = if (visible) View.VISIBLE else View.GONE
    val showLibassOverlay = visible && hasActiveLibassOverlayTrack()
    subtitleOverlay?.visibility = if (showLibassOverlay) View.VISIBLE else View.GONE
  }

  fun addExternalSubtitle(uri: Uri, select: Boolean): Boolean {
    val current = player.currentMediaItem ?: return false
    val localConfiguration = current.localConfiguration ?: return false
    val mimeType = when (subtitleExtension(uri)) {
      "srt" -> "application/x-subrip"
      "vtt" -> "text/vtt"
      "ass", "ssa" -> "text/x-ssa"
      else -> "text/plain"
    }
    val configuration = MediaItem.SubtitleConfiguration.Builder(uri)
      .setId("external:$uri")
      // Keep the identity available even when an ASS/SSA parser replaces the Format id.
      // The snapshot code uses this marker to keep the track in the external section only.
      .setLabel("external:$uri")
      .setMimeType(mimeType)
      .setSelectionFlags(if (select) C.SELECTION_FLAG_DEFAULT else 0)
      .build()
    if (localConfiguration.subtitleConfigurations.any { it.id == configuration.id }) {
      if (select) {
        pendingExternalSelectionId = configuration.id
        loopHandler.post { applyPendingExternalSelection() }
      }
      return true
    }
    val wasPlaying = player.isPlaying
    val positionMs = player.currentPosition.coerceAtLeast(0L)
    // Keep the original MediaItem (headers, DRM, metadata and stream identity) intact. Rebuilding
    // from only current.uri makes downloaded online subtitles fail on authenticated/network media.
    val updated = current.buildUpon()
      .setSubtitleConfigurations(localConfiguration.subtitleConfigurations + configuration)
      .build()
    sdrEffectsInitAttempted = false
    sdrEffectsInitAttemptedItemKey = null
    val taggedUpdated = tagMediaItemForNextPlayback(updated)
    player.setMediaSource(buildPlaybackMediaSource(taggedUpdated), positionMs)
    player.prepare()
    player.playWhenReady = wasPlaying
    if (select) {
      pendingExternalSelectionId = configuration.id
      loopHandler.post { applyPendingExternalSelection() }
    }
    return true
  }

  fun addExternalAudio(uri: Uri): Boolean {
    val current = player.currentMediaItem ?: return false
    if (current.localConfiguration == null) return false
    // MergingMediaSource requires matching period counts, so only single-period items can merge.
    if (player.currentTimeline.periodCount != 1) {
      throw IllegalStateException(
        "External audio cannot be added to multi-period media",
      )
    }
    val normalizedUri = normalizeSourceUri(uri)
    if (externalAudioUris.any { it == normalizedUri }) return true
    // Reject a second addition while a previous one is still loading; otherwise onPlayerError
    // could remove the wrong file and leave the failed source registered for repeated failure.
    val currentUri = current.localConfiguration?.uri
    if (pendingExternalAudioUri != null && pendingExternalAudioMediaItemUri == currentUri) {
      throw IllegalStateException("Another audio file is still loading")
    }
    if (pendingExternalAudioUri != null) {
      externalAudioUris = externalAudioUris.filter { it != pendingExternalAudioUri }
      pendingExternalAudioUri = null
      pendingExternalAudioMediaItemUri = null
      pendingExternalAudioPositionMs = 0L
      pendingExternalAudioPlayWhenReady = false
    }
    // Validate the picked source before changing engine state, so an unsupported file leaves
    // playback untouched. Reuse the built source below to avoid constructing it twice.
    val externalAudioSource =
      localMediaSourceFactory.createMediaSource(MediaItem.Builder().setUri(normalizedUri).build())
    val previousAudioSelection = captureTrackSelection(C.TRACK_TYPE_AUDIO)
    val wasPlaying = player.playWhenReady
    val positionMs = player.currentPosition.coerceAtLeast(0L)
    pendingExternalAudioUri = normalizedUri
    pendingExternalAudioMediaItemUri = current.localConfiguration?.uri
    pendingExternalAudioPositionMs = positionMs
    pendingExternalAudioPlayWhenReady = wasPlaying
    externalAudioUris = externalAudioUris + normalizedUri
    sdrEffectsInitAttempted = false
    sdrEffectsInitAttemptedItemKey = null
    val taggedUpdated = tagMediaItemForNextPlayback(current)
    player.setMediaSource(
      buildPlaybackMediaSource(taggedUpdated, externalAudioSource),
      positionMs,
    )
    if (previousAudioSelection != null) {
      desiredAudioSelection = PlaybackStatePersistence.decodeSelection(previousAudioSelection)
      audioSelectionRestored = false
    }
    player.prepare()
    player.playWhenReady = wasPlaying
    publishSnapshot()
    return true
  }

  private fun normalizeSourceUri(uri: Uri): Uri =
    if (uri.scheme.isNullOrBlank() && uri.path?.startsWith("/") == true) {
      Uri.fromFile(File(uri.path!!))
    } else {
      uri
    }

  @androidx.annotation.OptIn(UnstableApi::class)
  private fun buildPlaybackMediaSource(
    mediaItem: MediaItem,
    prebuiltExternalSource: MediaSource? = null,
  ): MediaSource {
    val mediaUri = mediaItem.localConfiguration?.uri?.toString().orEmpty()
    val primaryFactory =
      mediaSourceFactoryForTesting
        ?: if (shouldBypassNativeReadCache(mediaUri)) localMediaSourceFactory else mediaSourceFactory
    val primary = primaryFactory.createMediaSource(mediaItem)
    if (externalAudioUris.isEmpty()) return primary
    val externalAudioSources = externalAudioUris.mapIndexed { index, uri ->
      val source =
        if (prebuiltExternalSource != null && index == externalAudioUris.lastIndex) {
          prebuiltExternalSource
        } else {
          localMediaSourceFactory.createMediaSource(MediaItem.Builder().setUri(uri).build())
        }
      FilteringMediaSource(source, C.TRACK_TYPE_AUDIO)
    }
    val mergedSources = (listOf(primary) + externalAudioSources).toTypedArray()
    return MergingMediaSource(true, false, *mergedSources)
  }

  fun toggleExternalSubtitle(uri: Uri): Boolean? {
    val id = "external:$uri"
    val match = player.currentTracks.groups
      .asSequence()
      .filter { it.type == C.TRACK_TYPE_TEXT }
      .flatMap { group ->
        (0 until group.length).asSequence().map { index -> group to index }
      }
      .firstOrNull { (group, index) ->
        val format = group.getTrackFormat(index)
        NativeMergedTrackCodec.parseFormatId(format.id).unmergedId == id || format.label == id
      }
      ?: return null
    if (!restoringTrackSelections) clearDesiredSelection(C.TRACK_TYPE_TEXT)
    val group = match.first
    val trackIndex = match.second
    val enabled = !group.isTrackSelected(trackIndex)
    val builder = player.trackSelectionParameters.buildUpon()
      .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
      .clearOverridesOfType(C.TRACK_TYPE_TEXT)
    if (enabled) {
      builder.addOverride(TrackSelectionOverride(group.mediaTrackGroup, trackIndex))
    } else {
      val fallback = player.currentTracks.groups
        .asSequence()
        .filter { it.type == C.TRACK_TYPE_TEXT }
        .flatMap { candidate -> (0 until candidate.length).asSequence().map { candidate to it } }
        .firstOrNull { (candidate, index) ->
          val format = candidate.getTrackFormat(index)
          val unmergedId = NativeMergedTrackCodec.parseFormatId(format.id).unmergedId
          candidate !== group &&
            unmergedId?.startsWith("external:") != true &&
            format.label?.startsWith("external:") != true
        }
      if (fallback != null) {
        builder.addOverride(TrackSelectionOverride(fallback.first.mediaTrackGroup, fallback.second))
      } else {
        builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
      }
    }
    player.trackSelectionParameters = builder.build()
    return enabled
  }

  private fun applyPendingExternalSelection() {
    val id = pendingExternalSelectionId ?: return
    val match = player.currentTracks.groups
      .asSequence()
      .filter { it.type == C.TRACK_TYPE_TEXT }
      .flatMap { group -> (0 until group.length).asSequence().map { group to it } }
      .firstOrNull { (group, index) ->
        val format = group.getTrackFormat(index)
        NativeMergedTrackCodec.parseFormatId(format.id).unmergedId == id || format.label == id
      }
      ?: return
    player.trackSelectionParameters = player.trackSelectionParameters
      .buildUpon()
      .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
      .clearOverridesOfType(C.TRACK_TYPE_TEXT)
      .addOverride(TrackSelectionOverride(match.first.mediaTrackGroup, match.second))
      .build()
    // Remember the external track as the desired selection: the setMediaItem/prepare in
    // addExternalSubtitle fires further onTracksChanged events, and without this
    // restoreSelectedNativeSubtitle would re-apply the previously selected embedded track,
    // dropping the freshly added (e.g. translated) one.
    selectedNativeSubtitleSelection = subtitleSelectionFor(match.first, match.second)
    selectedNativeSubtitleKey = player.currentTracks.groups.indexOf(match.first) to match.second
    pendingExternalSelectionId = null
    publishSnapshot()
  }

  fun captureAudioSelection(): String? = captureTrackSelection(C.TRACK_TYPE_AUDIO)

  fun captureSubtitleSelection(): String? = captureTrackSelection(C.TRACK_TYPE_TEXT)

  fun restoreTrackSelections(audio: String?, subtitle: String?) {
    desiredAudioSelection = PlaybackStatePersistence.decodeSelection(audio)
    desiredSubtitleSelection = PlaybackStatePersistence.decodeSelection(subtitle)
    audioSelectionRestored = desiredAudioSelection == null
    subtitleSelectionRestored = desiredSubtitleSelection == null
    applyRestoredTrackSelections(player.currentTracks)
  }

  private fun captureTrackSelection(type: Int): String? {
    val desired = if (type == C.TRACK_TYPE_AUDIO) desiredAudioSelection else desiredSubtitleSelection
    val applied = if (type == C.TRACK_TYPE_AUDIO) audioSelectionRestored else subtitleSelectionRestored
    if (desired != null && !applied) return PlaybackStatePersistence.encodeSelection(desired)
    val groups = player.currentTracks.groups.filter { it.type == type }
    if (groups.isEmpty()) return null
    if (player.trackSelectionParameters.disabledTrackTypes.contains(type)) {
      return PlaybackStatePersistence.encodeSelection(SharedTrackSelection.Disabled)
    }
    val selected = groups.flatMap { group ->
      (0 until group.length).filter { group.isTrackSelected(it) }.map { group to it }
    }.firstOrNull() ?: return null
    val ordinal = groups.takeWhile { it !== selected.first }.sumOf { it.length } + selected.second
    val fingerprint = trackSelectionMetadata(selected.first.getTrackFormat(selected.second))
      ?.let { TrackSelectionFingerprint.capture(it, TrackSelectionState.SELECTED, ordinal) }
      ?: return null
    return PlaybackStatePersistence.encodeSelection(SharedTrackSelection.selected(fingerprint))
  }

  private fun applyRestoredTrackSelections(tracks: Tracks) {
    if (restoringTrackSelections) return
    restoringTrackSelections = true
    try {
      desiredAudioSelection?.takeIf { !audioSelectionRestored }?.let {
        if (applyRestoredSelection(C.TRACK_TYPE_AUDIO, it, tracks)) audioSelectionRestored = true
      }
      desiredSubtitleSelection?.takeIf { !subtitleSelectionRestored }?.let {
        if (applyRestoredSelection(C.TRACK_TYPE_TEXT, it, tracks)) subtitleSelectionRestored = true
      }
    } finally {
      restoringTrackSelections = false
    }
  }

  private fun applyRestoredSelection(type: Int, selection: TrackSelection, tracks: Tracks): Boolean {
    if (selection.state == TrackSelectionState.UNKNOWN) return false
    if (selection.state == TrackSelectionState.DISABLED) {
      player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
        .setTrackTypeDisabled(type, true).clearOverridesOfType(type).build()
      if (type == C.TRACK_TYPE_TEXT) {
        selectedNativeSubtitleKey = null
        selectedNativeSubtitleSelection = null
      }
      return tracks.groups.any { it.type == type }
    }
    val groups = tracks.groups.filter { it.type == type }
    val candidates = groups.flatMap { group ->
      (0 until group.length).map { trackSelectionMetadata(group.getTrackFormat(it)) ?: TrackSelectionMetadata() }
    }
    val index = TrackSelectionMatcher.findMatchIndex(selection, candidates)
      ?: return false
    if (index < 0) return false
    var remaining = index
    val match = groups.firstNotNullOfOrNull { group ->
      if (remaining < group.length) group to remaining else { remaining -= group.length; null }
    } ?: return false
    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
      .setTrackTypeDisabled(type, false).clearOverridesOfType(type)
      .setOverrideForType(TrackSelectionOverride(match.first.mediaTrackGroup, match.second)).build()
    if (type == C.TRACK_TYPE_TEXT) {
      selectedNativeSubtitleKey = tracks.groups.indexOf(match.first) to match.second
      selectedNativeSubtitleSelection = subtitleSelectionFor(match.first, match.second)
    }
    return true
  }

  private fun trackSelectionMetadata(format: Format): TrackSelectionMetadata? {
    val identity = NativeMergedTrackCodec.parseFormatId(format.id)
    val externalAudioUri = NativeMergedTrackCodec
      .externalAudioIndex(format.id, externalAudioUris.size)
      ?.let(externalAudioUris::getOrNull)
      ?.toString()
    val externalUri = externalAudioUri
      ?: identity.unmergedId?.takeIf { it.startsWith("external:") }?.removePrefix("external:")
      ?: format.label?.takeIf { it.startsWith("external:") }?.removePrefix("external:")
    val metadata = TrackSelectionMetadata(format.language, format.label, format.codecs,
      format.sampleMimeType, format.channelCount.takeIf { it > 0 }, externalUri)
    return metadata.takeIf { it.language != null || it.label != null || it.codec != null ||
      it.mimeType != null || it.channelCount != null || it.externalUri != null }
  }

  private fun subtitleSelectionFor(group: Tracks.Group, trackIndex: Int): NativeSubtitleSelection {
    val format = group.getTrackFormat(trackIndex)
    return NativeSubtitleSelection(
      groupId = group.mediaTrackGroup.id,
      formatId = format.id,
      label = format.label,
      language = format.language,
      mimeType = format.sampleMimeType,
      codecs = format.codecs,
    )
  }

  /** Rebind an explicit user choice if Media3 replaces its TrackGroup after preparation. */
  private fun restoreSelectedNativeSubtitle(tracks: Tracks) {
    val wanted = selectedNativeSubtitleSelection ?: return
    if (restoringNativeSubtitleSelection) return
    // An external selection is waiting to be applied; restoring an older selection here would
    // race it and put the embedded track back on top.
    if (pendingExternalSelectionId != null) return
    val match = tracks.groups
      .asSequence()
      .filter { it.type == C.TRACK_TYPE_TEXT }
      .flatMap { group -> (0 until group.length).asSequence().map { group to it } }
      .firstOrNull { (group, index) ->
        val candidate = subtitleSelectionFor(group, index)
        val stableIdMatches = wanted.formatId != null && wanted.formatId == candidate.formatId
        val descriptiveFieldsMatch =
          wanted.label == candidate.label &&
            wanted.language == candidate.language &&
            wanted.mimeType == candidate.mimeType &&
            wanted.codecs == candidate.codecs
        (wanted.groupId == candidate.groupId && descriptiveFieldsMatch) ||
          stableIdMatches || descriptiveFieldsMatch
      }
      ?: return
    if (match.first.isTrackSelected(match.second)) {
      selectedNativeSubtitleKey = tracks.groups.indexOf(match.first) to match.second
      return
    }
    restoringNativeSubtitleSelection = true
    try {
      player.trackSelectionParameters = player.trackSelectionParameters
        .buildUpon()
        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
        .clearOverridesOfType(C.TRACK_TYPE_TEXT)
        .addOverride(TrackSelectionOverride(match.first.mediaTrackGroup, match.second))
        .build()
      selectedNativeSubtitleKey = tracks.groups.indexOf(match.first) to match.second
      Log.d(logTag, "Restored selected native subtitle after track-group refresh index=${match.second}")
    } finally {
      restoringNativeSubtitleSelection = false
    }
  }

  /** Content-provider URIs can hide the actual downloaded filename in their last path segment. */
  private fun disableNativeTextTracks() {
    player.trackSelectionParameters = player.trackSelectionParameters
      .buildUpon()
      .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
      .clearOverridesOfType(C.TRACK_TYPE_TEXT)
      .build()
    publishSnapshot()
  }

  private fun subtitleExtension(uri: Uri): String {
    val uriName = Uri.decode(uri.lastPathSegment.orEmpty())
    val providerName =
      if (uri.scheme == "content") {
        runCatching {
          appContext.contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
              val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
              if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
            }
        }.getOrNull().orEmpty()
      } else {
        ""
      }
    return listOf(providerName, uriName)
      .firstOrNull { it.substringAfterLast('.', "").lowercase() in setOf("srt", "vtt", "ass", "ssa", "sub") }
      ?.substringAfterLast('.', "")
      ?.lowercase()
      .orEmpty()
  }

  fun setSubtitleStyle(
    textColor: Int,
    backgroundColor: Int,
    borderColor: Int,
    borderSize: Int,
    fontSize: Int,
    fontFamily: String? = null,
    bold: Boolean = false,
    italic: Boolean = false,
    fieldMask: Int = 0,
  ) {
    subtitleStyleFieldMask = fieldMask
    subtitleFontSize = fontSize.coerceIn(8, 160)
    // A blank preference means "Default", which the subtitles screen renders with the bundled
    // font; falling back to the system sans-serif here made native playback look different.
    subtitleFontFamily = FontFamilyName.resolve(
      File(appContext.filesDir, "fonts/"),
      fontFamily?.takeIf { it.isNotBlank() } ?: BUNDLED_DEFAULT_SUBTITLE_FONT_FAMILY,
    )
    subtitleBold = bold
    subtitleItalic = italic
    subtitleTextColor = textColor
    subtitleBorderColor = borderColor
    subtitleBackgroundColor = backgroundColor
    subtitleBorderSize = borderSize.coerceAtLeast(0)
    val typefaceStyle = when {
      bold && italic -> android.graphics.Typeface.BOLD_ITALIC
      bold -> android.graphics.Typeface.BOLD
      italic -> android.graphics.Typeface.ITALIC
      else -> android.graphics.Typeface.NORMAL
    }
    subtitleStyle = CaptionStyleCompat(
      textColor,
      backgroundColor,
      android.graphics.Color.TRANSPARENT,
      CaptionStyleCompat.EDGE_TYPE_OUTLINE,
      borderColor,
      android.graphics.Typeface.create(subtitleFontFamily, typefaceStyle),
    )
    loopHandler.removeCallbacks(subtitleViewRunnable)
    scheduleAssStyleApply()
    configureSubtitleView()
  }

  private data class AssStyleSnapshot(
    val fontFamily: String,
    val fontSize: Int,
    val textColor: Int,
    val borderColor: Int,
    val backgroundColor: Int,
    val borderSize: Int,
    val bold: Boolean,
    val italic: Boolean,
    val fieldMask: Int,
  )

  /**
   * Applies libass overrides off the UI thread, coalescing slider ticks. `setStyle` waits on the
   * renderer monitor that `renderSurface` holds while rasterising a subtitle (hundreds of ms on
   * 4K ASS), so running it inline froze the sliders and the video.
   */
  private fun scheduleAssStyleApply() {
    pendingAssStyle.set(
      AssStyleSnapshot(
        fontFamily = subtitleFontFamily,
        fontSize = subtitleFontSize,
        textColor = subtitleTextColor,
        borderColor = subtitleBorderColor,
        backgroundColor = subtitleBackgroundColor,
        borderSize = subtitleBorderSize,
        bold = subtitleBold,
        italic = subtitleItalic,
        fieldMask = subtitleStyleFieldMask,
      ),
    )
    subtitleStyleHandler.removeCallbacks(assStyleRunnable)
    subtitleStyleHandler.postDelayed(assStyleRunnable, assStyleCoalesceMs)
  }

  private fun scheduleSubtitleViewConfiguration() {
    loopHandler.removeCallbacks(subtitleViewRunnable)
    loopHandler.postDelayed(subtitleViewRunnable, 40L)
  }


  private fun ensureLibassRenderer(): LibassSubtitleRenderer? {
    val view = subtitleOverlay ?: return null
    val sourceWidth = snapshot.value.videoWidth.takeIf { it > 0 } ?: view.width.takeIf { it > 0 } ?: 1280
    val sourceHeight = snapshot.value.videoHeight.takeIf { it > 0 } ?: view.height.takeIf { it > 0 } ?: 720
    // libass uses the video's storage dimensions; the in-layout TextureView is transparent and
    // follows the same FIT container as Media3 so ASS coordinates remain in video space.
    val width = sourceWidth.coerceAtLeast(1)
    val height = sourceHeight.coerceAtLeast(1)
    if (width <= 0 || height <= 0) return null
    libassRenderer?.let {
      // getWidth/getHeight synchronize with renderSurface. That renderer may hold its monitor
      // while rasterizing a 4K subtitle, so never query its dimensions from this UI-thread path.
      if (libassRendererSize != (width to height)) {
        view.requestRendererSize(width, height)
        libassRendererSize = width to height
      }
      return it
    }
    return runCatching {
      // Register the user's custom fonts folder (same dir the mpv engine points sub-fonts-dir
      // at) so libass can resolve custom families named in style overrides; without it a font
      // picked in the subtitle settings silently falls back to the default.
      val fontsDirectory = File(appContext.filesDir, "fonts")
      // Seed the bundled Roboto Flex, mirroring the mpv engine: an empty fonts dir leaves
      // libass with only its broken-metrics builtin, and Android's fontconfig fallback resolves
      // "Arial" (the ASS default) to an unrelated system font (e.g. MiClockTibetan), which
      // renders English ASS subtitles with collapsed spaces and wrong glyphs.
      runCatching {
        if (!fontsDirectory.isDirectory) fontsDirectory.mkdirs()
        val resourceId = appContext.resources.getIdentifier("roboto_flex", "font", appContext.packageName)
        val bundled = File(fontsDirectory, "RobotoFlex-mpvz-bundled.ttf")
        // Only stage the bundled font when it is missing or empty. Do not delete or replace
        // a non-empty file: it may be a valid user-imported font sharing this basename.
        if (!bundled.isFile || bundled.length() == 0L) {
          val temp = File(fontsDirectory, "RobotoFlex-mpvz-bundled.ttf.tmp")
          temp.delete()
          runCatching {
            appContext.resources.openRawResource(resourceId).use { input ->
              temp.outputStream().use { output -> input.copyTo(output) }
            }
            if (!temp.renameTo(bundled)) {
              temp.delete()
            }
          }.onFailure { temp.delete() }
        }
      }
      LibassSubtitleRenderer(width, height, fontsDirectory.takeIf { d -> d.isDirectory }?.path).also {
        // libass scans fontsDirectory itself (via ass_set_fonts) and resolves families from
        // each file's internal name table; the Arial/sans-serif aliases are handled by the
        // fontconfig config written in nativeCreate before font selection. Registering fonts
        // here after ass_set_fonts ran was too late to affect family selection.
        libassRenderer = it
        libassRendererSize = width to height
        view.setRenderer(it)
        scheduleAssStyleApply()
        Log.i(logTag, "libass initialized size=${width}x${height} tracks=0")
      }
    }.onFailure { Log.e(logTag, "libass initialization failed", it) }.getOrNull()
  }

  private fun configureSubtitleView() {
    val view = attachedView ?: return
    view.subtitleView?.apply {
      // ass-media installs its ASS overlay inside this subtitle view. Keep the parent visible;
      // normal SRT/WebVTT cues continue to use the same Media3 view.
      visibility = if (subtitlePresentationVisible) View.VISIBLE else View.GONE
      setStyle(subtitleStyle)
      setFractionalTextSize((subtitleFontSize / 1000f).coerceIn(0.01f, 0.16f))
      pivotX = width / 2f
      pivotY = height.toFloat()
      scaleX = subtitleScale
      scaleY = subtitleScale
      translationY = ((subtitlePosition - 100) / 100f * height * 0.5f)
        .coerceIn(-height * 0.5f, height * 0.5f)
      setBottomPaddingFraction(0f)
    }
    val showLibassOverlay = subtitlePresentationVisible && hasActiveLibassOverlayTrack()
    subtitleOverlay?.apply {
      visibility = if (showLibassOverlay) View.VISIBLE else View.GONE
      pivotX = width / 2f
      pivotY = height.toFloat()
      scaleX = subtitleScale
      scaleY = subtitleScale
      translationY = ((subtitlePosition - 100) / 100f * height * 0.5f)
        .coerceIn(-height * 0.5f, height * 0.5f)
    }
  }

  private fun isAssFormat(format: androidx.media3.common.Format): Boolean {
    val mime = format.sampleMimeType?.lowercase() ?: return false
    val codecs = format.codecs?.lowercase() ?: ""
    return mime.contains("ssa") || mime.contains("ass") || codecs.contains("ssa") || codecs.contains("ass")
  }

  /** Clears the outgoing item's libass state without waiting on the UI thread's renderer lock. */
  suspend fun clearPreviousSubtitleTracks() {
    val renderer = libassRenderer ?: return
    withContext(Dispatchers.IO) {
      try {
        renderer.getTrackIds().keys.toList().forEach(renderer::removeTrack)
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (failure: IllegalStateException) {
        Log.w(logTag, "Could not clear previous libass tracks before playback", failure)
      }
    }
  }

  fun play(
    uri: Uri,
    startPositionMs: Long = 0L,
    autoplay: Boolean = true,
    headers: Map<String, String> = emptyMap(),
    mimeType: String? = null,
    sourceUri: Uri? = null,
    mediaId: String? = null,
  ) {
    seekDispatcher.cancel()
    pendingSeekDisplayPositionMs = startPositionMs.coerceAtLeast(0L)
    initialResumeTargetMs = startPositionMs.coerceAtLeast(0L)
    hasEstablishedPlaybackPosition = false
    localBufferingStartedAtMs = null
    localStallRecoveryAttempts = 0
    localStallFallbackEmitted = false
    surfaceCrop.detach()
    _hasRenderedFirstFrame.value = false
    endedUri = null
    lastKnownDurationMs = 0L
    videoDecoderName = null
    audioDecoderName = null
    currentVideoFormat = null
    currentAudioFormat = null
    currentVideoSize = null
    NativeMediaMetadata.clear()
    resetVideoFrameCounterBaseline()
    frameProcessingOffsetTotalUs = 0L
    frameProcessingSampleCount = 0L
    frameProcessingOffsetLastUs = 0L
    bandwidthEstimateBps = 0L
    bandwidthBytesLoaded = 0L
    // The player instance survives item changes; reset any ducked/zero output level before the
    // first audio-only item after a video transition.
    player.volume = 1f
    setSubtitlePresentationVisible(true)
    pendingExternalSelectionId = null
    externalAudioUris = emptyList()
    pendingExternalAudioUri = null
    pendingExternalAudioMediaItemUri = null
    selectedNativeSubtitleSelection = null
    desiredAudioSelection = null
    desiredSubtitleSelection = null
    audioSelectionRestored = false
    subtitleSelectionRestored = false
    externalAssEnabled.clear()
    // Uri.parse("/storage/...") has no scheme. Make local paths explicit so Media3 selects
    // FileDataSource instead of treating the original MediaStore URI as the playable source.
    val mediaUri =
      if (uri.scheme.isNullOrBlank() && uri.path?.startsWith("/") == true) {
        Uri.fromFile(File(uri.path!!))
      } else {
        uri
      }
    Log.d(logTag, "play uri=$mediaUri source=$sourceUri positionMs=$startPositionMs autoplay=$autoplay")
    httpDataSourceFactory.setDefaultRequestProperties(headers)
    val mediaItem =
      MediaItem.Builder()
        .setMediaId(mediaId?.takeIf(String::isNotBlank).orEmpty())
        .setUri(mediaUri)
        .apply {
          // Database/network metadata may contain broad values such as video/*; passing those
          // to Media3 prevents extractor sniffing and makes otherwise valid MP4/WebM sources fail.
          val declaredMime = mimeType
            ?.trim()
            ?.takeIf { it.isNotBlank() && !it.equals("application/octet-stream", true) && !it.endsWith("/*") }
          (declaredMime ?: nativeContainerMimeType(mediaUri) ?: sourceUri?.let(::nativeContainerMimeType))
            ?.let(::setMimeType)
        }
        .build()
    Log.i(logTag, "ass-media extractor enabled uri=$mediaUri")
    Log.d(logTag, "Media3 MediaItem uri=${mediaItem.localConfiguration?.uri} scheme=${mediaUri.scheme}")
    preparationStartedAtMs = SystemClock.elapsedRealtime()
    preparationUri = mediaItem.localConfiguration?.uri
    sourceSizeBytes = resolveLocalSize(mediaUri)
    if (sourceSizeBytes <= 0L && (mediaUri.scheme.equals("http", true) || mediaUri.scheme.equals("https", true))) {
      Thread {
        val resolved = resolveHttpSize(mediaUri, headers)
        if (resolved > 0L && preparationUri == mediaUri) {
          sourceSizeBytes = resolved
          loopHandler.post { publishSnapshot() }
        }
      }.apply { name = "native-media-size"; isDaemon = true }.start()
    }
    metadataChapters = emptyList()
    scannedChapters = emptyList()
    scannedChaptersPath = null
    // Media3 does not expose Matroska `Chapters`; scan the source directly so the Native engine gets
    // the same chapter-based intro/outro markers MPV derives from `chapter-list`. Local files are
    // scanned by offset; content URIs use a seekable descriptor when available and otherwise fall
    // back to a bounded prefix read.
    // Use the normalized mediaUri: a bare filesystem path has no scheme on `uri`, so checking
    // `uri.scheme` silently skipped scanning every local file opened by path.
    if (mediaUri.scheme == "file" || mediaUri.scheme == "content") {
      val cacheKey = mediaUri.toString()
      // Monotonic token so a scan started for an older source can never publish after a reset or
      // a newer play (the swap path also clears scannedChapters without touching preparationUri).
      val scanGeneration = ++chapterScanGeneration
      chapterScanThread?.interrupt()
      val scanThread =
        Thread({
        val entries =
          when (mediaUri.scheme) {
            "file" ->
              if (Thread.currentThread().isInterrupted || scanGeneration != chapterScanGeneration) null
              else mediaUri.path?.takeIf { it.isNotBlank() }?.let { MkvChapterIndex.scan(it) }
            "content" ->
              if (Thread.currentThread().isInterrupted || scanGeneration != chapterScanGeneration) null
              else scanContentChapters(mediaUri, scanGeneration)
            else -> null
          }
        if (Thread.currentThread().isInterrupted || scanGeneration != chapterScanGeneration) return@Thread
        val found = entries.orEmpty()
        if (found.isNotEmpty() && preparationUri == mediaUri) {
          val chapters =
            found.map { entry -> NativeChapter(entry.title.ifBlank { "Chapter" }, entry.startSeconds) }
          loopHandler.post {
            if (scanGeneration != chapterScanGeneration || preparationUri != mediaUri) return@post
            scannedChapters = chapters
            scannedChaptersPath = cacheKey
            publishSnapshot()
          }
        }
      }, "native-mkv-chapters").apply { isDaemon = true }
      chapterScanThread = scanThread
      scanThread.start()
    }
    Log.d(logTag, "prepare begin uri=$preparationUri")
    sdrEffectsInitAttempted = false
    sdrEffectsInitAttemptedItemKey = null
    val taggedMediaItem = tagMediaItemForNextPlayback(mediaItem)
    player.setMediaSource(
      buildPlaybackMediaSource(taggedMediaItem),
      startPositionMs.coerceAtLeast(0L),
    )
    // The PlayerView is attached once during Activity creation. Preparing immediately here is
    // required for local HDR files; deferring this through View.post can leave Media3 in BUFFERING
    // without ever starting the local data pipeline on Xiaomi devices.
    player.prepare()
    Log.d(logTag, "prepare returned elapsedMs=${SystemClock.elapsedRealtime() - preparationStartedAtMs} uri=$preparationUri")
    player.playWhenReady = autoplay
    publishSnapshot()
    startTimelineUpdates()
  }

  private fun nativeContainerMimeType(uri: Uri): String? =
    when (uri.getQueryParameter("format")?.lowercase() ?: uri.path?.substringAfterLast('.', "")?.lowercase()) {
      "mkv", "mka" -> "video/x-matroska"
      "ts", "m2ts", "mts" -> "video/mp2t"
      "mp4", "m4v" -> "video/mp4"
      "webm" -> "video/webm"
      "mov", "qt" -> "video/quicktime"
      "3gp", "3g2" -> "video/3gpp"
      "avi" -> "video/avi"
      "flv" -> "video/x-flv"
      "mpeg", "mpg" -> "video/mpeg"
      "ogv" -> "video/ogg"
      "m3u8" -> "application/x-mpegURL"
      "mpd" -> "application/dash+xml"
      else -> null
    }

  private fun resolveLocalSize(uri: Uri): Long {
    if (uri.scheme.equals("file", true)) return File(uri.path.orEmpty()).length()
    if (uri.scheme.equals("content", true)) {
      return runCatching {
        appContext.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
      }.getOrNull()?.takeIf { it > 0L } ?: 0L
    }
    return 0L
  }

  private fun resolveHttpSize(uri: Uri, requestHeaders: Map<String, String>): Long =
    runCatching {
      fun open(method: String, range: String? = null) =
        (java.net.URL(uri.toString()).openConnection() as java.net.HttpURLConnection).apply {
          requestMethod = method
          connectTimeout = 4_000
          readTimeout = 4_000
          range?.let { setRequestProperty("Range", it) }
          requestHeaders.forEach { (key, value) -> setRequestProperty(key, value) }
        }
      open("HEAD").let { connection ->
        try {
          if (connection.responseCode in 200..399 && connection.contentLengthLong > 0L) connection.contentLengthLong else -1L
        } finally {
          connection.disconnect()
        }
      }.takeIf { it > 0L } ?: open("GET", "bytes=0-0").let { connection ->
        try {
          val range = connection.getHeaderField("Content-Range").orEmpty()
          Regex("/(\\d+)$").find(range)?.groupValues?.get(1)?.toLongOrNull()
            ?: connection.contentLengthLong.takeIf { it > 0L }
            ?: -1L
        } finally {
          connection.disconnect()
        }
      }
    }.getOrDefault(-1L).coerceAtLeast(0L)

  fun setPlaying(playing: Boolean) {
    if (playing) {
      if (player.playbackState == Player.STATE_ENDED) endedUri = null
      player.volume = 1f
      val stallDurationMs = currentLocalBufferingDurationMs()
      if (
        LocalStallRecoveryPolicy.shouldRecoverNativeOnUserAction(
          isLocalSource = isPreparedSourceLocal(),
          hasEstablishedPlaybackPosition = hasEstablishedPlaybackPosition,
          isBuffering = player.playbackState == Player.STATE_BUFFERING,
          hasError = player.playerError != null,
          stallDurationMs = stallDurationMs,
        )
      ) {
        val resumeMs = positionForPersistenceMs() ?: player.currentPosition.coerceAtLeast(0L)
        Log.w(logTag, "recovering stalled local playback on play resumeMs=$resumeMs stallMs=$stallDurationMs")
        if (!recoverLocalStalledPipeline(resumeMs, overridePlayWhenReady = true)) {
          player.play()
        }
      } else {
        player.play()
      }
    } else {
      player.pause()
    }
    publishSnapshot()
    startTimelineUpdates()
  }

  /** The app queue owns repeat semantics because Native loads one queue item at a time. */
  fun setRepeatMode(repeatMode: RepeatMode) {
    // Do not let Media3 repeat its single MediaItem. PlayerActivity advances the app queue for ALL
    // and restarts the current item for ONE, matching the libmpv queue behavior.
    player.repeatMode = Player.REPEAT_MODE_OFF
  }

  fun seekTo(positionMs: Long) {
    seekDispatcher.commit(positionMs)
    // Seek controls must not enumerate every subtitle/audio metadata entry on the UI thread.
    publishPlaybackSnapshot()
    startTimelineUpdates()
  }

  fun cancelSeekPreview() {
    seekDispatcher.cancel()
  }

  fun seekPreviewTo(positionMs: Long) {
    seekDispatcher.preview(positionMs)
    publishPlaybackSnapshot()
    startTimelineUpdates()
  }

  fun seekBy(offsetMs: Long) {
    val basePositionMs =
      seekDispatcher.pendingPositionMs
        ?: pendingSeekDisplayPositionMs
        ?: player.currentPosition.coerceAtLeast(0L)
    val clamped =
      NativeSeekBoundsPolicy.clampRelativeSeekTargetMs(
        basePositionMs = basePositionMs,
        offsetMs = offsetMs,
        durationMs = knownDurationMs(),
      ) ?: return
    seekDispatcher.preview(clamped)
    // Keep repeated seek-bar updates lightweight; the track/metadata snapshot is unchanged.
    publishPlaybackSnapshot()
    startTimelineUpdates()
  }

  private fun knownDurationMs(): Long =
    player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: lastKnownDurationMs

  private fun currentLocalBufferingDurationMs(): Long {
    val startedAt = localBufferingStartedAtMs ?: return 0L
    return (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L)
  }

  private fun checkLocalBufferingStallWatchdog() {
    if (
      player.playbackState == Player.STATE_BUFFERING &&
      isPreparedSourceLocal() &&
      hasEstablishedPlaybackPosition &&
      player.playerError == null &&
      localBufferingStartedAtMs == null
    ) {
      localBufferingStartedAtMs = SystemClock.elapsedRealtime()
    }
    val stallDurationMs = currentLocalBufferingDurationMs()
    when (
      LocalStallRecoveryPolicy.evaluateNativeWatchdog(
        isLocalSource = isPreparedSourceLocal(),
        hasEstablishedPlaybackPosition = hasEstablishedPlaybackPosition,
        isBuffering = player.playbackState == Player.STATE_BUFFERING,
        playWhenReady = player.playWhenReady,
        hasPendingSeek = seekDispatcher.pendingPositionMs != null,
        hasError = player.playerError != null,
        stallDurationMs = stallDurationMs,
        recoveryAttempts = localStallRecoveryAttempts,
      )
    ) {
      LocalStallAction.NONE -> Unit
      LocalStallAction.RECOVER_PIPELINE -> {
        localStallRecoveryAttempts += 1
        val resumeMs =
          NativeSeekBoundsPolicy.clampRecoveryResumePositionMs(
            positionMs = positionForPersistenceMs() ?: player.currentPosition.coerceAtLeast(0L),
            durationMs = knownDurationMs(),
          )
        Log.w(
          logTag,
          "local buffering stall detected attempt=$localStallRecoveryAttempts stallMs=$stallDurationMs resumeMs=$resumeMs",
        )
        recoverLocalStalledPipeline(resumeMs)
      }
      LocalStallAction.FALLBACK_TO_MPV -> {
        if (!localStallFallbackEmitted) {
          localStallFallbackEmitted = true
          emitLocalBufferingStallError(stallDurationMs)
        }
      }
    }
  }

  private fun recoverLocalStalledPipeline(
    targetPositionMs: Long,
    overridePlayWhenReady: Boolean? = null,
  ): Boolean {
    val currentItem = player.currentMediaItem ?: return false
    if (currentItem.localConfiguration?.uri == null) return false
    val resumeMs = NativeSeekBoundsPolicy.clampRecoveryResumePositionMs(targetPositionMs, knownDurationMs())
    val targetPlayWhenReady = overridePlayWhenReady ?: player.playWhenReady
    val trackSelectionParameters = player.trackSelectionParameters
    val playbackParameters = player.playbackParameters
    val volume = player.volume

    endedUri = null
    pendingSeekDisplayPositionMs = resumeMs
    localBufferingStartedAtMs = SystemClock.elapsedRealtime()

    player.stop()
    val taggedItem = tagMediaItemForNextPlayback(currentItem)
    player.setMediaSource(buildPlaybackMediaSource(taggedItem), resumeMs)
    player.trackSelectionParameters = trackSelectionParameters
    player.playbackParameters = playbackParameters
    player.volume = volume
    player.prepare()
    player.playWhenReady = targetPlayWhenReady
    if (targetPlayWhenReady) player.play()
    publishPlaybackSnapshot()
    return true
  }

  @androidx.annotation.OptIn(UnstableApi::class)
  private fun emitLocalBufferingStallError(stallDurationMs: Long) {
    val currentItem = player.currentMediaItem ?: return
    val itemToken = PlaybackItemEpochPolicy.tokenFromMediaItemTag(currentItem.localConfiguration?.tag) ?: return
    if (!isCurrentPlaybackToken(itemToken)) return
    val message = "Local Media3 playback remained stalled in buffering for ${stallDurationMs}ms after recovery"
    val error =
      PlaybackException(
        message,
        LocalNativeBufferingStallException(message),
        PlaybackException.ERROR_CODE_TIMEOUT,
      )
    _currentPlaybackErrorToken.value = itemToken
    Log.e(logTag, "$message itemEpoch=${itemToken.mediaItemEpoch}", error)
    publishPlaybackSnapshot()
    onPlaybackError?.let { callback ->
      runCatching { callback(error, itemToken) }
        .onFailure { Log.e(logTag, "Native playback error callback failed", it) }
    }
  }

  /** Desired position for persistence, including a seek that has not reached the player yet. */
  fun positionForPersistenceMs(): Long? {
    if (player.currentMediaItem == null) return null
    val raw =
      seekDispatcher.pendingPositionMs
        ?: pendingSeekDisplayPositionMs
        ?: initialResumeTargetMs?.takeIf { player.playbackState != Player.STATE_READY }
        ?: player.currentPosition.coerceAtLeast(0L)
    return NativeSeekBoundsPolicy.clampCommittedSeekTargetMs(raw, knownDurationMs())
  }

  fun setLoopA(positionSeconds: Double?) {
    loopASeconds = positionSeconds?.coerceAtLeast(0.0)
    restartLoopMonitor()
  }

  fun setLoopB(positionSeconds: Double?) {
    loopBSeconds = positionSeconds?.coerceAtLeast(0.0)
    restartLoopMonitor()
  }

  fun clearLoop() {
    loopASeconds = null
    loopBSeconds = null
    loopHandler.removeCallbacks(loopRunnable)
  }

  private fun restartLoopMonitor() {
    loopHandler.removeCallbacks(loopRunnable)
    if (loopASeconds != null && loopBSeconds != null) loopHandler.post(loopRunnable)
  }

  @androidx.annotation.OptIn(UnstableApi::class)
  fun audioSessionId(): Int = player.audioSessionId.takeIf { it > 0 } ?: 0

  fun setSpeed(speed: Float, pitchCorrection: Boolean = true) {
    // Keep Native aligned with the shared speed sheet and ViewModel, both of which support up to
    // 8x. The old 4x clamp made the 4x-8x presets appear selectable but silently ineffective.
    val clampedSpeed = speed.coerceIn(0.25f, 8f)
    val targetPitch = if (pitchCorrection) 1f else clampedSpeed
    val current = player.playbackParameters
    if (kotlin.math.abs(current.speed - clampedSpeed) < 0.001f && kotlin.math.abs(current.pitch - targetPitch) < 0.001f) {
      return
    }
    player.setPlaybackParameters(
      PlaybackParameters(clampedSpeed, targetPitch),
    )
    publishSnapshot()
  }

  fun selectTrack(track: NativeTrack) {
    val group = player.currentTracks.groups.getOrNull(track.groupIndex) ?: return
    if (group.type != track.type || track.trackIndex !in 0 until group.length) return
    if (!restoringTrackSelections) clearDesiredSelection(track.type)
    if (track.type == C.TRACK_TYPE_TEXT) {
      selectedNativeSubtitleSelection = subtitleSelectionFor(group, track.trackIndex)
      val format = group.getTrackFormat(track.trackIndex)
      if (isAssFormat(format.sampleMimeType, format.codecs)) {
        selectedNativeSubtitleKey = track.groupIndex to track.trackIndex
        player.trackSelectionParameters = player.trackSelectionParameters
          .buildUpon()
          .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
          .clearOverridesOfType(C.TRACK_TYPE_TEXT)
          .addOverride(TrackSelectionOverride(group.mediaTrackGroup, track.trackIndex))
          .build()
        publishSnapshot()
        return
      }
      selectedNativeSubtitleKey = track.groupIndex to track.trackIndex
      val builder = player.trackSelectionParameters
        .buildUpon()
        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
        .clearOverridesOfType(C.TRACK_TYPE_TEXT)
      builder.addOverride(TrackSelectionOverride(group.mediaTrackGroup, track.trackIndex))
      player.trackSelectionParameters = builder.build()
      publishSnapshot()
      return
    }
    val override = if (track.type == C.TRACK_TYPE_TEXT) {
      val existing = player.trackSelectionParameters.overrides[group.mediaTrackGroup]?.trackIndices.orEmpty()
      TrackSelectionOverride(group.mediaTrackGroup, (existing + track.trackIndex).distinct())
    } else {
      TrackSelectionOverride(group.mediaTrackGroup, track.trackIndex)
    }
    val builder = player.trackSelectionParameters
      .buildUpon()
      .setTrackTypeDisabled(track.type, false)
    if (track.type == C.TRACK_TYPE_TEXT) {
      builder.addOverride(override)
    } else {
      builder.setOverrideForType(override)
    }
    player.trackSelectionParameters = builder.build()
    publishSnapshot()
  }

  /**
   * Toggle an embedded subtitle using the current Media3 track state.
   *
   * The UI snapshot is asynchronous and can still contain the previous selected flag when a
   * track-change callback arrives. Making the enable/disable decision from currentTracks avoids
   * turning subtitles off immediately after selecting another track.
   */
  fun toggleSubtitle(track: NativeTrack) {
    val group = player.currentTracks.groups.getOrNull(track.groupIndex) ?: return
    if (group.type != C.TRACK_TYPE_TEXT || track.trackIndex !in 0 until group.length) return
    if (group.isTrackSelected(track.trackIndex)) {
      disableSubtitles()
    } else {
      selectTrack(track)
    }
  }

  fun selectAudioTrack(group: Tracks.Group, trackIndex: Int) {
    if (!restoringTrackSelections) clearDesiredSelection(C.TRACK_TYPE_AUDIO)
    player.trackSelectionParameters = player.trackSelectionParameters
      .buildUpon()
      .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
      .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, trackIndex))
      .build()
    publishSnapshot()
  }

  fun selectSubtitleTrack(groupIndex: Int, trackIndex: Int) {
    val group = player.currentTracks.groups.getOrNull(groupIndex) ?: return
    if (group.type != C.TRACK_TYPE_TEXT) return
    if (trackIndex !in 0 until group.length) return
    if (!restoringTrackSelections) clearDesiredSelection(C.TRACK_TYPE_TEXT)
    selectedNativeSubtitleSelection = subtitleSelectionFor(group, trackIndex)
    val format = group.getTrackFormat(trackIndex)
    if (isAssFormat(format.sampleMimeType, format.codecs)) {
      selectedNativeSubtitleKey = groupIndex to trackIndex
      player.trackSelectionParameters = player.trackSelectionParameters
        .buildUpon()
        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
        .clearOverridesOfType(C.TRACK_TYPE_TEXT)
        .addOverride(TrackSelectionOverride(group.mediaTrackGroup, trackIndex))
        .build()
      publishSnapshot()
      return
    }
    player.trackSelectionParameters = player.trackSelectionParameters
      .buildUpon()
      .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
      .clearOverridesOfType(C.TRACK_TYPE_TEXT)
      .addOverride(TrackSelectionOverride(group.mediaTrackGroup, trackIndex))
      .build()
    selectedNativeSubtitleKey = groupIndex to trackIndex
    Log.i(logTag, "silent subtitle selection enabled group=${group.mediaTrackGroup.id} requested=$trackIndex")
    publishSnapshot()
  }

  fun disableSubtitles() {
    if (!restoringTrackSelections) clearDesiredSelection(C.TRACK_TYPE_TEXT)
    disableAssTracks()
    selectedNativeSubtitleKey = null
    selectedNativeSubtitleSelection = null
    pendingExternalSelectionId = null
    player.trackSelectionParameters = player.trackSelectionParameters
      .buildUpon()
      .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
      .clearOverridesOfType(C.TRACK_TYPE_TEXT)
      .build()
    publishSnapshot()
  }

  private fun clearDesiredSelection(type: Int) {
    if (type == C.TRACK_TYPE_AUDIO) {
      desiredAudioSelection = null
      audioSelectionRestored = false
    } else if (type == C.TRACK_TYPE_TEXT) {
      desiredSubtitleSelection = null
      subtitleSelectionRestored = false
    }
  }

  private fun isAssFormat(mime: String?, codecs: String?): Boolean {
    val value = "${mime.orEmpty()} ${codecs.orEmpty()}".lowercase()
    return value.contains("ass") || value.contains("ssa")
  }

  private fun disableAssTracks() {
    libassRenderer?.getTrackIds()?.keys?.forEach { id -> libassRenderer?.setTrackEnabled(id, false) }
  }

  private fun createRenderersFactory(): RenderersFactory {
    val factory: DefaultRenderersFactory = media3FlowSink?.takeIf { it.isPreflightAvailable() }
      ?.let { Media3FlowRenderersFactory(appContext, it) }
      ?: DefaultRenderersFactory(appContext)
    // Keep platform/extension codecs and Media3's standard renderer candidates available for
    // HDR, DRM, unsupported geometry, or failed Vulkan/HardwareBuffer preflight.
    factory.setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
    factory.setEnableDecoderFallback(true)
    return NativeSubtitleRenderersFactory(factory.withAssSupport(assHandler))
  }

  private fun publishFlowDiagnostics(diagnostics: Media3FlowDiagnostics) {
    _flowDiagnostics.value = diagnostics
    _snapshot.value = _snapshot.value.copy(media3Flow = diagnostics)
  }

  fun addListener(listener: Player.Listener) = player.addListener(listener)
  fun removeListener(listener: Player.Listener) = player.removeListener(listener)

  private fun bufferingLogState(): String =
    "positionMs=${player.currentPosition} bufferedMs=${player.totalBufferedDuration} " +
      "loading=${player.isLoading} speed=${player.playbackParameters.speed} " +
      "videoDecoder=${videoDecoderName ?: "unknown"} " +
      "uri=${player.currentMediaItem?.localConfiguration?.uri}"

  fun stop() {
    cancelChapterScan()
    clearLoop()
    loopHandler.removeCallbacks(timelineRunnable)
    seekDispatcher.cancel()
    pendingSeekDisplayPositionMs = null
    initialResumeTargetMs = null
    localBufferingStartedAtMs = null
    localStallRecoveryAttempts = 0
    localStallFallbackEmitted = false
    invalidatePlaybackMediaItemToken()
    _currentPlaybackErrorToken.value = null
    _renderedFirstFrameToken.value = null
    player.stop()
    player.clearMediaItems()
    if (media3FlowSink == null && media3EffectsPipelineInitialized) {
      runCatching { player.setVideoEffects(emptyList()) }
      media3EffectsPipelineInitialized = false
    }
    currentVideoFormat = null
    currentVideoSize = null
    videoDecoderName = null
    NativeMediaMetadata.clear()
    _subtitleCueText.value = ""
    selectedNativeSubtitleKey = null
    selectedNativeSubtitleSelection = null
    desiredAudioSelection = null
    desiredSubtitleSelection = null
    audioSelectionRestored = false
    subtitleSelectionRestored = false
    externalAssEnabled.clear()
    pendingExternalAudioUri = null
    pendingExternalAudioMediaItemUri = null
    libassRenderer?.let { renderer ->
      renderer.getTrackIds().keys.toList().forEach { renderer.removeTrack(it) }
    }
    surfaceCrop.detach()
    _hasRenderedFirstFrame.value = false
    publishSnapshot()
  }

  fun release() {
    cancelChapterScan()
    surfaceCrop.release()
    clearLoop()
    loopHandler.removeCallbacks(timelineRunnable)
    seekDispatcher.cancel()
    pendingSeekDisplayPositionMs = null
    initialResumeTargetMs = null
    localBufferingStartedAtMs = null
    localStallRecoveryAttempts = 0
    localStallFallbackEmitted = false
    invalidatePlaybackMediaItemToken()
    onPlaybackError = null
    desiredAudioSelection = null
    desiredSubtitleSelection = null
    audioSelectionRestored = false
    subtitleSelectionRestored = false
    player.removeListener(listener)
    player.removeAnalyticsListener(analyticsListener)
    attachedView?.player = null
    subtitleStyleHandler.removeCallbacksAndMessages(null)
    subtitleStyleThread.quitSafely()
    synchronized(assStyleLock) {
      pendingAssStyle.set(null)
      closeSubtitleOverlay()
    }
    libassRendererSize = null
    libassRenderer = null
    libassRendererSize = null
    subtitleOverlay = null
    attachedView = null
    assHandler.release()
    AudioOutputRouter.detach(player)
    player.release()
    media3FlowSink?.release()
  }
  private fun closeSubtitleOverlay() {
    subtitleOverlay?.setRenderer(null)
    libassRenderer?.close()
  }

  private fun cancelChapterScan() {
    chapterScanGeneration++
    chapterScanThread?.interrupt()
    chapterScanThread = null
  }

  private fun isPreparedSourceLocal(): Boolean =
    preparationUri?.toString()?.let { shouldBypassNativeReadCache(it) } == true

  private fun scanContentChapters(uri: Uri, scanGeneration: Int): List<MkvChapterEntry>? {
    val seekable =
      runCatching {
        appContext.contentResolver.openFileDescriptor(uri, "r")?.use { descriptor ->
          MkvChapterIndex.scan(descriptor.fileDescriptor)
        }
      }.getOrNull()
    if (seekable != null) return seekable
    if (Thread.currentThread().isInterrupted || scanGeneration != chapterScanGeneration) return null
    return runCatching {
      appContext.contentResolver.openInputStream(uri)?.use { input ->
        val buffer = ByteArray(MkvChapterIndex.CONTENT_SCAN_LIMIT.toInt())
        var filled = 0
        while (filled < buffer.size) {
          if (Thread.currentThread().isInterrupted || scanGeneration != chapterScanGeneration) return null
          val n = input.read(buffer, filled, buffer.size - filled)
          if (n <= 0) break
          filled += n
        }
        MkvChapterIndex.scanContent(buffer.copyOf(filled))
      }
    }.getOrNull()
  }

  private fun publishSnapshot() {
    val groups = player.currentTracks.groups
    val trackChapters = groups.flatMap { group ->
      (0 until group.length).flatMap { index ->
        group.getTrackFormat(index).metadata?.let(::metadataEntriesToChapters).orEmpty()
      }
    }
    val chapterCandidates =
      (scannedChapters + metadataChapters + trackChapters)
        .sortedBy { it.startSeconds }
        .distinctBy { it.startSeconds to it.title }
    val chapters =
      chapterCandidates.filterIndexed { index, chapter ->
        index == 0 ||
          chapter.startSeconds - chapterCandidates[index - 1].startSeconds > 0.05f ||
          chapter.title != chapterCandidates[index - 1].title
      }
    fun tracksOfType(type: Int, fallback: String): List<NativeTrack> =
      groups.mapIndexedNotNull { groupIndex, group ->
        if (group.type != type) return@mapIndexedNotNull null
        (0 until group.length).mapNotNull { trackIndex ->
          val format = group.getTrackFormat(trackIndex)
          val identity = NativeMergedTrackCodec.parseFormatId(format.id)
          val externalAudioUri = if (type == C.TRACK_TYPE_AUDIO) {
            NativeMergedTrackCodec.externalAudioIndex(format.id, externalAudioUris.size)
              ?.let(externalAudioUris::getOrNull)
          } else {
            null
          }
          val externalSubtitleUri = identity.unmergedId
            ?.takeIf { it.startsWith("external:") }
            ?.removePrefix("external:")
            ?: format.label
              ?.takeIf { it.startsWith("external:") }
              ?.removePrefix("external:")
          val externalUri = externalAudioUri?.toString() ?: externalSubtitleUri
          val isExternal = externalUri != null
          NativeTrack(
            groupIndex = groupIndex,
            trackIndex = trackIndex,
            type = group.type,
            label = if (isExternal) {
              externalUri.orEmpty().substringAfterLast('/').ifBlank { externalUri.orEmpty() }
            } else {
              format.label ?: format.language ?: "$fallback ${trackIndex + 1}"
            },
            language = format.language,
            formatId = externalUri?.let { "external:$it" } ?: identity.unmergedId ?: format.id,
            external = isExternal,
            sampleMimeType = format.sampleMimeType,
            codecs = format.codecs,
            channelCount = format.channelCount.coerceAtLeast(0),
            isDefault = format.selectionFlags and C.SELECTION_FLAG_DEFAULT != 0,
            isForced = format.selectionFlags and C.SELECTION_FLAG_FORCED != 0,
            // Media3 format ids for Matroska/MP4 streams carry the absolute stream index
            // (AssMatroskaExtractor formats them); translation maps this to mpv's ff-index.
            streamIndex = identity.unmergedId?.toIntOrNull(),
            hearingImpaired = format.roleFlags and C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND != 0,
            selected = if (type == C.TRACK_TYPE_TEXT && selectedNativeSubtitleKey == (groupIndex to trackIndex)) {
              true
            } else group.isTrackSelected(trackIndex),
          )
        }
      }.flatten()
    val subtitles = tracksOfType(C.TRACK_TYPE_TEXT, "Subtitle")
    val audioTracks = tracksOfType(C.TRACK_TYPE_AUDIO, "Audio")
    // Track groups can describe unselected alternatives; video telemetry is sourced only from
    // the format actually consumed by the renderer.
    val video = currentVideoFormat
    val audio = currentAudioFormat
      ?: groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.length > 0 }
        ?.getTrackFormat(0)
    val reportedDurationMs = player.duration
      .takeIf { it != C.TIME_UNSET && it > 0L }
      ?.also { lastKnownDurationMs = it }
      ?: lastKnownDurationMs
    val colorInfo = video?.colorInfo
    val dynamicRange = video?.let {
      val mime = it.sampleMimeType.orEmpty().lowercase()
      val codecs = it.codecs.orEmpty().lowercase()
      when {
        mime.contains("dolby-vision") || codecs.startsWith("dvhe") || codecs.startsWith("dvh1") -> "Dolby Vision"
        colorInfo?.colorTransfer == C.COLOR_TRANSFER_HLG -> "HLG"
        colorInfo?.colorTransfer == C.COLOR_TRANSFER_ST2084 -> "HDR10"
        colorInfo?.colorTransfer == C.COLOR_TRANSFER_SDR -> "SDR"
        else -> null
      }
    }
    val colorSpace =
      when (colorInfo?.colorSpace) {
        C.COLOR_SPACE_BT2020 -> "BT.2020"
        C.COLOR_SPACE_BT709 -> "BT.709"
        C.COLOR_SPACE_BT601 -> "BT.601"
        else -> null
      }
    val activeVideoSize = currentVideoSize.takeIf { video != null }
    val videoFrameCounters = currentVideoFrameCounters()
    fun isoColorCode(code: Int?, convert: (Int) -> Int): Int? =
      code
        ?.takeIf { it != Format.NO_VALUE }
        ?.let(convert)
        ?.takeIf { it > 0 }
    _snapshot.value = NativePlaybackSnapshot(
      isPlaying = player.isPlaying,
      isReady = player.playbackState == Player.STATE_READY,
      isBuffering = player.playbackState == Player.STATE_BUFFERING,
      isLoading = player.isLoading,
      isLocalSource = isPreparedSourceLocal(),
      hasRenderedFirstFrame = _hasRenderedFirstFrame.value,
      isEnded = player.playbackState == Player.STATE_ENDED,
      hasError = player.playerError != null,
      positionMs = (pendingSeekDisplayPositionMs ?: player.currentPosition).coerceAtLeast(0L),
      durationMs = reportedDurationMs,
      totalBufferedDurationMs = player.totalBufferedDuration.coerceAtLeast(0L),
      videoWidth = video?.width ?: 0,
      videoHeight = video?.height ?: 0,
      videoOutputWidth = activeVideoSize?.width ?: 0,
      videoOutputHeight = activeVideoSize?.height ?: 0,
      videoPixelWidthHeightRatio = video?.pixelWidthHeightRatio?.takeIf { it > 0f && it.isFinite() },
      videoOutputPixelWidthHeightRatio = activeVideoSize?.pixelWidthHeightRatio?.takeIf { it > 0f && it.isFinite() },
      videoFrameRate = video?.frameRate?.takeIf { it > 0f } ?: 0f,
      videoMimeType = video?.sampleMimeType,
      videoCodec = video?.codecs,
      videoDecoder = videoDecoderName,
      audioDecoder = audioDecoderName,
      videoDynamicRange = dynamicRange,
      videoColorSpace = colorSpace,
      videoLumaBitDepth = colorInfo?.lumaBitdepth?.takeIf { it > 0 },
      videoChromaBitDepth = colorInfo?.chromaBitdepth?.takeIf { it > 0 },
      videoColorPrimariesIsoCode =
        isoColorCode(colorInfo?.colorSpace) { ColorInfo.colorSpaceToIsoColorPrimaries(it) },
      videoTransferCharacteristicsIsoCode =
        isoColorCode(colorInfo?.colorTransfer) { ColorInfo.colorTransferToIsoTransferCharacteristics(it) },
      videoMatrixCoefficientsIsoCode =
        isoColorCode(colorInfo?.colorSpace) { ColorInfo.colorSpaceToIsoMatrixCoefficients(it) },
      videoColorRange = when (colorInfo?.colorRange) {
        C.COLOR_RANGE_FULL -> "Full"
        C.COLOR_RANGE_LIMITED -> "Limited"
        else -> null
      },
      videoHasHdrStaticMetadata = colorInfo?.hdrStaticInfo?.let { it.size > 0 },
      videoTrackBitrate = video?.bitrate?.takeIf { it > 0 } ?: 0,
      videoRenderedOutputBuffers = videoFrameCounters?.renderedOutputBuffers,
      videoSkippedInputBuffers = videoFrameCounters?.skippedInputBuffers,
      videoSkippedOutputBuffers = videoFrameCounters?.skippedOutputBuffers,
      videoDroppedBuffers = videoFrameCounters?.droppedBuffers,
      frameProcessingOffsetAverageUs =
        if (frameProcessingSampleCount > 0L) frameProcessingOffsetTotalUs / frameProcessingSampleCount else 0L,
      frameProcessingOffsetLastUs = frameProcessingOffsetLastUs,
      frameProcessingSampleCount = frameProcessingSampleCount,
      audioCodec = audio?.codecs ?: audio?.sampleMimeType,
      audioBitrate = audio?.bitrate?.takeIf { it > 0 } ?: 0,
      audioChannels = audio?.channelCount ?: 0,
      audioSampleRate = audio?.sampleRate ?: 0,
      bandwidthEstimateBps = bandwidthEstimateBps,
      bandwidthBytesLoaded = bandwidthBytesLoaded,
      sourceSizeBytes = sourceSizeBytes,
      speed = player.playbackParameters.speed,
      media3Flow = _flowDiagnostics.value,
      subtitleTracks = subtitles,
      audioTracks = audioTracks,
      chapters = chapters,
      chaptersKnown = true,
    )
  }

  /** Publishes only rapidly changing playback values; track/metadata enumeration is expensive. */
  private fun publishPlaybackSnapshot() {
    val previous = _snapshot.value
    val reportedDurationMs = player.duration
      .takeIf { it != C.TIME_UNSET && it > 0L }
      ?.also { lastKnownDurationMs = it }
      ?: lastKnownDurationMs
    val activeVideoSize = currentVideoSize.takeIf { currentVideoFormat != null }
    val videoFrameCounters = currentVideoFrameCounters()
    _snapshot.value = previous.copy(
      isPlaying = player.isPlaying,
      isReady = player.playbackState == Player.STATE_READY,
      isBuffering = player.playbackState == Player.STATE_BUFFERING,
      isLoading = player.isLoading,
      isLocalSource = isPreparedSourceLocal(),
      hasRenderedFirstFrame = _hasRenderedFirstFrame.value,
      isEnded = player.playbackState == Player.STATE_ENDED,
      hasError = player.playerError != null,
      positionMs = (pendingSeekDisplayPositionMs ?: player.currentPosition).coerceAtLeast(0L),
      durationMs = reportedDurationMs,
      totalBufferedDurationMs = player.totalBufferedDuration.coerceAtLeast(0L),
      videoOutputWidth = activeVideoSize?.width ?: 0,
      videoOutputHeight = activeVideoSize?.height ?: 0,
      videoOutputPixelWidthHeightRatio = activeVideoSize?.pixelWidthHeightRatio?.takeIf { it > 0f && it.isFinite() },
      videoRenderedOutputBuffers = videoFrameCounters?.renderedOutputBuffers,
      videoSkippedInputBuffers = videoFrameCounters?.skippedInputBuffers,
      videoSkippedOutputBuffers = videoFrameCounters?.skippedOutputBuffers,
      videoDroppedBuffers = videoFrameCounters?.droppedBuffers,
      frameProcessingOffsetAverageUs =
        if (frameProcessingSampleCount > 0L) frameProcessingOffsetTotalUs / frameProcessingSampleCount else 0L,
      frameProcessingOffsetLastUs = frameProcessingOffsetLastUs,
      frameProcessingSampleCount = frameProcessingSampleCount,
      bandwidthEstimateBps = bandwidthEstimateBps,
      bandwidthBytesLoaded = bandwidthBytesLoaded,
      sourceSizeBytes = sourceSizeBytes,
      speed = player.playbackParameters.speed,
      media3Flow = _flowDiagnostics.value,
    )
  }

  private fun resetVideoFrameCounterBaseline() {
    val counters = videoDecoderCounters
    if (counters == null) {
      videoFrameCounterBaseline = NativeVideoFrameCounts.ZERO
      return
    }
    counters.ensureUpdated()
    videoFrameCounterBaseline = NativeVideoFrameCounts.from(counters)
  }

  private fun currentVideoFrameCounters(): NativeVideoFrameCounts? {
    if (currentVideoFormat == null) return null
    val counters = videoDecoderCounters ?: return null
    counters.ensureUpdated()
    return NativeVideoFrameCounts.from(counters).since(videoFrameCounterBaseline)
  }

  private fun metadataEntriesToChapters(metadata: Metadata): List<NativeChapter> =
    (0 until metadata.length()).mapNotNull { index ->
      val entry = metadata.get(index)
      if (entry is Chapter) {
        val startTimeMs = entry.getStartTimeMs()
        if (startTimeMs == C.TIME_UNSET || startTimeMs < 0L) return@mapNotNull null
        val title = entry.getTitle()?.value?.trim().orEmpty()
        return@mapNotNull NativeChapter(
          title.ifBlank { "Chapter ${index + 1}" },
          startTimeMs / 1000f,
        )
      }
      if (!entry.javaClass.simpleName.contains("chapter", ignoreCase = true)) return@mapNotNull null
      val startTimeMs = runCatching {
        entry.javaClass.methods.firstOrNull { it.name == "getStartTimeMs" }?.invoke(entry) as? Number
      }.getOrNull()
      val startUs = startTimeMs?.toLong()?.times(1000L) ?: sequenceOf("getStartTimeUs", "getChapterTimeStart")
        .mapNotNull { method ->
          runCatching {
            entry.javaClass.methods.firstOrNull { it.name == method }?.invoke(entry) as? Number
          }.getOrNull()
        }.firstOrNull()
        ?: sequenceOf("startTimeUs", "chapterTimeStart")
          .mapNotNull { field ->
            runCatching {
              entry.javaClass.getDeclaredField(field).apply { isAccessible = true }.get(entry) as Number
            }.getOrNull()
          }.firstOrNull()
        ?: return@mapNotNull null
      val title = sequenceOf("getTitle", "getChapterString")
        .mapNotNull { method ->
          runCatching {
            val value = entry.javaClass.methods.firstOrNull { it.name == method }?.invoke(entry)
            when (value) {
              is String -> value
              null -> null
              else -> value.javaClass.methods.firstOrNull { it.name == "getValue" }?.invoke(value) as? String
            }
          }.getOrNull()
        }.firstOrNull()
        ?: sequenceOf("title", "chapterString")
          .mapNotNull { field ->
            runCatching {
              entry.javaClass.getDeclaredField(field).apply { isAccessible = true }.get(entry) as? String
            }.getOrNull()
          }.firstOrNull()
        ?: "Chapter ${index + 1}"
      NativeChapter(title, (startUs.toLong() / 1_000_000f).coerceAtLeast(0f))
    }

  private fun startTimelineUpdates() {
    loopHandler.removeCallbacks(timelineRunnable)
    if (player.currentMediaItem != null) loopHandler.post(timelineRunnable)
  }
}
