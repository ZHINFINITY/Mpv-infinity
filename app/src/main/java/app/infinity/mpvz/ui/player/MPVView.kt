/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import android.app.Activity
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.os.Build
import android.util.Log
import android.view.Display
import android.view.KeyCharacterMap
import android.view.KeyEvent
import androidx.core.view.WindowInsetsCompat
import app.infinity.mpvz.BuildConfig
import app.infinity.mpvz.domain.anime4k.Anime4KManager
import app.infinity.mpvz.domain.hdr.HdrToysManager
import app.infinity.mpvz.network.AndroidCookieJar
import app.infinity.mpvz.presentation.crash.DebugLogReader
import app.infinity.mpvz.presentation.crash.MpvFlowRuntimeCadenceSample
import app.infinity.mpvz.presentation.crash.latestMpvFlowRuntimeCadenceSample
import app.infinity.mpvz.presentation.crash.MpvFlowRuntimeCadenceSampleCache
import app.infinity.mpvz.presentation.crash.observedMpvFlowPassthroughReasons
import app.infinity.mpvz.preferences.AdvancedPreferences
import app.infinity.mpvz.preferences.AudioPreferences
import app.infinity.mpvz.preferences.DecoderPreferences
import app.infinity.mpvz.preferences.DEFAULT_SUBTITLE_FONT_FAMILY
import app.infinity.mpvz.preferences.MpvConfigControlledFeatures
import app.infinity.mpvz.preferences.MpvConfigOverridePolicy
import app.infinity.mpvz.preferences.MpvFlowComputeApi
import app.infinity.mpvz.preferences.PlayerPreferences
import app.infinity.mpvz.preferences.effectiveMpvFlowMaxDimension
import app.infinity.mpvz.preferences.effectiveMpvFlowSearchRadius
import app.infinity.mpvz.preferences.effectiveMpvFlowTargetFps
import app.infinity.mpvz.preferences.SubtitlesPreferences
import app.infinity.mpvz.preferences.YtdlPreferences
import app.infinity.mpvz.ui.player.PlayerActivity.Companion.TAG
import app.infinity.mpvz.ui.player.anime4k.applyAnime4KShaderChain
import app.infinity.mpvz.ui.player.anime4k.applyAnime4KStabilityOptions
import app.infinity.mpvz.ui.player.anime4k.clearAnime4KShaders
import app.infinity.mpvz.ui.player.anime4k.selectRuntimeStableAnime4K
import app.infinity.mpvz.ui.player.controls.components.panels.SubtitlesBorderStyle
import app.infinity.mpvz.ui.player.controls.components.panels.toColorHexString
import app.infinity.mpvz.ui.player.ytdlp.YtdlpManager
import app.infinity.mpvz.utils.device.VulkanCapabilities
import `is`.xyz.mpv.BaseMPVView
import `is`.xyz.mpv.KeyMapping
import `is`.xyz.mpv.MPVLib
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.reflect.KProperty
import kotlin.math.roundToInt

internal fun resolveSurfaceFrameRateHint(
  sourceFrameRate: Double?,
  interpolationFrameRate: Double?,
): Double? =
  interpolationFrameRate?.takeIf { it.isFinite() && it > 0.0 }
    ?: sourceFrameRate?.takeIf { it.isFinite() && it > 0.0 }

internal fun resolveFlowDisplayRefreshRateHz(
  viewRefreshRateHz: Float?,
  displayManagerRefreshRateHz: Float?,
): Float? =
  sequenceOf(viewRefreshRateHz, displayManagerRefreshRateHz)
    .filterNotNull()
    .firstOrNull { it.isFinite() && it in 20f..360f }

internal fun resolvePreferredDisplayRefreshRateHz(
  currentRefreshRateHz: Float?,
  supportedRefreshRatesHz: List<Float>,
): Float? {
  val validSupported = supportedRefreshRatesHz.filter { it.isFinite() && it in 20f..360f }
  val current = currentRefreshRateHz?.takeIf { it.isFinite() && it in 20f..360f }
  val ceiling = maxOf(current ?: 0f, 120f)
  return (validSupported + listOfNotNull(current))
    .filter { it <= ceiling + 0.5f }
    .maxOrNull()
    ?: validSupported.maxOrNull()
    ?: current
}

internal data class FlowDisplayRefreshRate(val hz: Float, val source: String)

class MPVView(
  context: Context,
  attributes: AttributeSet,
) : BaseMPVView(context, attributes),
  KoinComponent {
  private val audioPreferences: AudioPreferences by inject()
  private val playerPreferences: PlayerPreferences by inject()
  private val decoderPreferences: DecoderPreferences by inject()
  private val advancedPreferences: AdvancedPreferences by inject()
  private val subtitlesPreferences: SubtitlesPreferences by inject()
  private val ytdlPreferences: YtdlPreferences by inject()
  private val anime4kManager: Anime4KManager by inject()
  private val hdrToysManager: HdrToysManager by inject()

  var isExiting = false
  var forceOpenGlFallback = false
  internal var forceMpvInterpolationOwner = false
  private var acceptedInterpolationConfiguration: Pair<Boolean, Int>? = null

  @Volatile private var interpolationTargetDisplayHz = 0f

  internal fun interpolationConfigurationApplied(enabled: Boolean, targetFps: Int): Boolean {
    val accepted = acceptedInterpolationConfiguration ?: return false
    return accepted.first == enabled && (!enabled || accepted.second ==
      effectiveMpvFlowTargetFps(targetFps, interpolationTargetDisplayHz))
  }
  var isSurfaceReady = false
    private set
  var onSurfaceReady: (() -> Unit)? = null
  private var interpolationOutputFrameRate: Double? = null
  private val mpvFlowDiagnosticsScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var mpvFlowDiagnosticsJob: Job? = null
  private var mpvFlowDiagnosticsEnabled = false
  private var mpvFlowOsdStatsEnabled = false
  @Volatile private var latestMpvFlowRuntimeSample: MpvFlowRuntimeCadenceSample? = null

  @Volatile private var cachedDisplayRefreshRate: FlowDisplayRefreshRate? = null
  @Volatile private var cachedPreferredDisplayRefreshRate: FlowDisplayRefreshRate? = null
  private var displayResampleSessionActive = false
  private var displayResampleSurfaceHintFollowsDisplay = false
  private var lastAppliedDisplayFpsOverrideHz: Float? = null
  private var displayListenerRegistered = false
  private var appliedPreferredDisplayModeId: Int? = null

  private val displayListener =
    object : DisplayManager.DisplayListener {
      override fun onDisplayAdded(displayId: Int) = Unit

      override fun onDisplayRemoved(displayId: Int) = Unit

      override fun onDisplayChanged(displayId: Int) {
        if (Looper.myLooper() != Looper.getMainLooper()) return
        val activeDisplayId = display?.displayId ?: Display.DEFAULT_DISPLAY
        if (displayId != activeDisplayId) return
        val current = currentDisplayRefreshRate() ?: return
        if (appliedPreferredDisplayModeId != null) {
          Log.i(
            TAG,
            "MPVFLOW_DIAGNOSTIC event=preferred_display_mode state=observed " +
              "actual_hz=${current.hz} source=${current.source}",
          )
        }
        syncLiveDisplayFpsOverride(current)
        updateSurfaceFrameRateHint()
      }
    }

  private fun syncLiveDisplayFpsOverride(refreshed: FlowDisplayRefreshRate) {
    if (Looper.myLooper() != Looper.getMainLooper()) return
    if (!displayResampleSessionActive || !PlaybackSession.isInitialized) return
    val previous = lastAppliedDisplayFpsOverrideHz
    var changed = false
    if (!MpvConfigOverridePolicy.isOwnedByMpvConf("display-fps-override")) {
      if (previous == null || kotlin.math.abs(previous - refreshed.hz) >= 0.05f) {
        PlaybackSession.setPropertyString("display-fps-override", refreshed.hz.toString())
        lastAppliedDisplayFpsOverrideHz = refreshed.hz
        changed = true
      }
    }
    if (displayResampleSurfaceHintFollowsDisplay) {
      val updatedHint = refreshed.hz.toDouble()
      if (PlaybackSession.surfaceFrameRateHintHz() != updatedHint) {
        PlaybackSession.setSurfaceFrameRateHintHz(updatedHint)
        changed = true
      }
      interpolationOutputFrameRate = updatedHint
    }
    if (changed) {
      Log.i(
        TAG,
        "DISPLAY_RESAMPLE event=refresh_rate_updated hz=${refreshed.hz} " +
          "previous_hz=${previous ?: "none"} source=${refreshed.source} " +
          "surface_hint_follows_display=$displayResampleSurfaceHintFollowsDisplay",
      )
    }
  }

  private fun reconcileDisplayResampleRate() {
    if (Looper.myLooper() != Looper.getMainLooper()) {
      post { reconcileDisplayResampleRate() }
      return
    }
    if (!displayResampleSessionActive || !PlaybackSession.isInitialized) return
    val current = snapshotDisplayRefreshRateOnMain() ?: return
    syncLiveDisplayFpsOverride(current)
    updateSurfaceFrameRateHint()
  }

  /** Snapshot Android display state on Main before an authorized worker-thread restart. */
  internal fun snapshotDisplayRefreshRateOnMain(): FlowDisplayRefreshRate? {
    check(Looper.myLooper() == Looper.getMainLooper()) { "Display snapshot must run on Main" }
    return currentDisplayRefreshRate().also { cachedDisplayRefreshRate = it }
  }

  internal fun snapshotPreferredDisplayRefreshRateOnMain(): FlowDisplayRefreshRate? {
    check(Looper.myLooper() == Looper.getMainLooper()) { "Display snapshot must run on Main" }
    return preferredDisplayRefreshRate().also { cachedPreferredDisplayRefreshRate = it }
  }

  private fun currentDisplayRefreshRate(): FlowDisplayRefreshRate? {
    val viewDisplay = display
    val displayId = viewDisplay?.displayId ?: Display.DEFAULT_DISPLAY
    val managerDisplay = context.getSystemService(DisplayManager::class.java)?.getDisplay(displayId)
    val viewRate = viewDisplay?.mode?.refreshRate ?: viewDisplay?.refreshRate
    val managerRate = managerDisplay?.mode?.refreshRate ?: managerDisplay?.refreshRate
    val resolved = resolveFlowDisplayRefreshRateHz(viewRate, managerRate) ?: return null
    val source = if (viewRate != null && viewRate.isFinite() && viewRate in 20f..360f) {
      "attached_display"
    } else {
      "display_manager"
    }
    return FlowDisplayRefreshRate(resolved, source)
  }

  /** Highest supported refresh rate up to 120 Hz (or the active rate above 120 Hz). */
  private fun preferredDisplayRefreshRate(): FlowDisplayRefreshRate? {
    val current = currentDisplayRefreshRate()
    val viewDisplay = display
    val displayId = viewDisplay?.displayId ?: Display.DEFAULT_DISPLAY
    val managerDisplay = context.getSystemService(DisplayManager::class.java)?.getDisplay(displayId)
    val supportedRates = buildList {
      viewDisplay?.supportedModes?.forEach { add(it.refreshRate) }
      if (isEmpty()) managerDisplay?.supportedModes?.forEach { add(it.refreshRate) }
    }
    val resolved =
      resolvePreferredDisplayRefreshRateHz(current?.hz, supportedRates) ?: current?.hz ?: return null
    return FlowDisplayRefreshRate(
      resolved,
      if (viewDisplay != null) "attached_display_supported" else "display_manager_supported",
    )
  }

  /**
   * Configures the process-wide player and binds this view as its current rendering surface.
   * Re-entering the player reuses the live core; it never creates a second native instance.
   */
  fun initializeSession(
    configDir: String,
    cacheDir: String,
    ownerIsActive: () -> Boolean = { true },
  ): Result<Boolean> {
    // The libmpv core is process-wide, so returning to the player can reuse a core created with
    // older renderer preferences. Keep fallbacks stable for the lifetime of that preference
    // selection, but recreate the core when gpu-next/Vulkan selection actually changes.
    MpvConfigOverridePolicy.configure(
      advancedPreferences.mpvConfOverrides.get(),
      advancedPreferences.mpvConf.get(),
    )
    val requestedBackend = selectRenderBackend(ignoreForcedOpenGlFallback = true)
    val frameInterpolationConfigOwned =
      MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.FRAME_INTERPOLATION)
    val mpvFlowRequested = decoderPreferences.mpvFlowFrameInterpolation.get()
    val displayRefreshRate =
      if (Looper.myLooper() == Looper.getMainLooper()) snapshotDisplayRefreshRateOnMain()
      else cachedDisplayRefreshRate
    val preferredDisplayRefreshRate =
      if (Looper.myLooper() == Looper.getMainLooper()) snapshotPreferredDisplayRefreshRateOnMain()
      else cachedPreferredDisplayRefreshRate
    val mpvFlowTargetDisplayHz = preferredDisplayRefreshRate?.hz ?: displayRefreshRate?.hz ?: 0f
    interpolationTargetDisplayHz = mpvFlowTargetDisplayHz
    val requestedMpvFlowTargetFps =
      effectiveMpvFlowTargetFps(
        decoderPreferences.mpvFlowTargetFps.get(),
        mpvFlowTargetDisplayHz,
      )
    val requestedMpvFlowComputeApi = decoderPreferences.mpvFlowComputeApi.get()
    val mpvFlowFrameInterpolationActive =
      mpvFlowRequested &&
        BuildConfig.MPV_HAS_PINNED_MEMC &&
        !frameInterpolationConfigOwned &&
        (forceMpvInterpolationOwner || decoderPreferences.playbackEngine.get() != PlaybackEngineMode.NATIVE)
    val mpvFlowSoftBlendDebugActive =
      BuildConfig.MPV_HAS_MPVFLOW && Media3FlowDebugSettingsPolicy.mpvFlowFeatureEnabled(
        debugBuild = BuildConfig.DEBUG,
        requested = decoderPreferences.mpvFlowSoftBlendDebug.get(),
        interpolationActive = mpvFlowFrameInterpolationActive,
        vulkanBackend = requestedBackend.gpuApi == "vulkan",
        mpvConfOwnsOption =
          MpvConfigOverridePolicy.isOwnedByMpvConf("mpvflow-soft-blend") ||
            MpvConfigOverridePolicy.isOwnedByMpvConf("mpvflow-compute-api"),
      )
    val effectiveMpvFlowComputeApi =
      if (mpvFlowSoftBlendDebugActive) MpvFlowComputeApi.VULKAN else requestedMpvFlowComputeApi
    mpvFlowOsdStatsEnabled = false
    mpvFlowDiagnosticsEnabled = BuildConfig.DEBUG && BuildConfig.MPV_HAS_MPVFLOW && mpvFlowFrameInterpolationActive
    val coreConfigurationKey =
      "${requestedBackend.configurationKey}|conf=${MpvConfigOverridePolicy.configurationKey()}|" +
        "resample=${if (decoderPreferences.displayResample.get()) 1 else 0}|" +
        "motion=${if (mpvFlowFrameInterpolationActive) requestedMpvFlowTargetFps else "off"}|" +
        "rg=${audioPreferences.replaygain.get()}|idd=${decoderPreferences.imageDisplayDuration.get()}|dr=${decoderPreferences.displayResample.get()}"
    val result =
      PlaybackSession.initialize(
        context = context.applicationContext,
        configDir = configDir,
        cacheDir = cacheDir,
        coreConfigurationKey = coreConfigurationKey,
        initOptions = ::initOptions,
        postInitOptions = ::postInitOptions,
        observeProperties = ::observeProperties,
        ownerIsActive = ownerIsActive,
      )
    // Refresh from the process-wide owner even when initOptions was skipped on core reuse.
    interpolationOutputFrameRate = PlaybackSession.surfaceFrameRateHintHz()
    displayResampleSessionActive = PlaybackSession.displayResampleSessionActive()
    displayResampleSurfaceHintFollowsDisplay =
      PlaybackSession.displayResampleSurfaceHintFollowsDisplay()
    if (result.isFailure) {
      mpvFlowOsdStatsEnabled = false
      mpvFlowDiagnosticsEnabled = false
    } else {
      Handler(Looper.getMainLooper()).post { reconcileDisplayResampleRate() }
    }
    // Diagnostics and SurfaceHolder binding are Main-only; bindSessionCallbacksOnMain() owns them.
    return result
  }

  /** SurfaceHolder is an Android view binding and must only be touched on Main. */
  fun bindSessionCallbacksOnMain() {
    check(Looper.myLooper() == Looper.getMainLooper()) { "Surface binding must run on Main" }
    holder.removeCallback(this)
    holder.addCallback(this)
    if (holder.surface.isValid && !isSurfaceReady) surfaceCreated(holder)
    reconcileDisplayResampleRate()
    updateMpvFlowDiagnostics()
  }

  fun releaseSurface() {
    stopMpvFlowDiagnostics()
    clearPreferredDisplayMode()
    holder.removeCallback(this)
    if (isSurfaceReady || PlaybackSession.state.value.surfaceAttached) {
      isSurfaceReady = false
      PlaybackSession.unbindSurface(this)
    }
  }

  private fun updateMpvFlowDiagnostics() {
    if (Looper.myLooper() != Looper.getMainLooper()) return
    if ((mpvFlowOsdStatsEnabled || mpvFlowDiagnosticsEnabled) && isSurfaceReady && holder.surface.isValid) {
      startMpvFlowDiagnostics()
    } else {
      stopMpvFlowDiagnostics()
    }
  }

  private fun startMpvFlowDiagnostics() {
    if (!(mpvFlowOsdStatsEnabled || mpvFlowDiagnosticsEnabled) || !isSurfaceReady || mpvFlowDiagnosticsJob?.isActive == true) return
    mpvFlowDiagnosticsJob =
      mpvFlowDiagnosticsScope.launch {
        val sampleCache = MpvFlowRuntimeCadenceSampleCache()
        val observedFallbackReasons = linkedSetOf<String>()
        while (isActive && (mpvFlowOsdStatsEnabled || mpvFlowDiagnosticsEnabled) && isSurfaceReady) {
          val entries =
            withContext(Dispatchers.IO) {
              runCatching { DebugLogReader.readSnapshot(maxRawLines = 500).entries }
                .getOrDefault(emptyList())
            }
          val candidate = latestMpvFlowRuntimeCadenceSample(entries)
          val sample = sampleCache.update(candidate, System.currentTimeMillis())
          latestMpvFlowRuntimeSample = sample
          if (mpvFlowOsdStatsEnabled) sendMpvFlowOsdStats(sample)
          if (mpvFlowDiagnosticsEnabled && BuildConfig.DEBUG) {
            observedFallbackReasons += observedMpvFlowPassthroughReasons(entries)
            val healthFields =
              withContext(Dispatchers.IO) {
                runCatching { mpvFlowPlayerHealthFields(sample, observedFallbackReasons) }
                  .getOrDefault("status=unavailable")
              }
            Log.i(TAG, "MPVFLOW_DIAGNOSTIC component=mpvflow event=player_health engine=mpv $healthFields")
          }
          delay(3_000L)
        }
      }
  }

  private fun stopMpvFlowDiagnostics() {
    mpvFlowDiagnosticsJob?.cancel()
    mpvFlowDiagnosticsJob = null
    sendMpvFlowOsdStats(null)
  }

  private fun sendMpvFlowOsdStats(
    sample: MpvFlowRuntimeCadenceSample?,
  ) {
    if (!PlaybackSession.isInitialized) return
    val synthesizedFps = sample?.synthesizedSubmitFps
      ?.takeIf { it.isFinite() && it >= 0.0 }
      ?.toString()
      .orEmpty()
    runCatching {
      PlaybackSession.command(
        "script-message-to",
        "stats",
        "mpvflow-output-rate",
        synthesizedFps,
      )
    }
  }

  private fun mpvFlowPlayerHealthFields(
    sample: MpvFlowRuntimeCadenceSample?,
    observedFallbackReasons: Set<String>,
  ): String {
    fun intProperty(name: String): Int? =
      runCatching { PlaybackSession.getPropertyInt(name) }.getOrNull()

    fun doubleProperty(name: String): Double? =
      runCatching { PlaybackSession.getPropertyDouble(name) }
        .getOrNull()
        ?.takeIf { it.isFinite() }

    fun stringProperty(name: String): String =
      runCatching { PlaybackSession.getPropertyString(name) }
        .getOrNull()
        ?.takeIf { it.isNotBlank() }
        ?.replace(Regex("[^A-Za-z0-9_.+-]"), "_")
        ?: "unknown"

    fun metric(value: Double?): String =
      value?.takeIf { it.isFinite() }?.let { String.format(java.util.Locale.US, "%.2f", it) } ?: "unknown"

    val sourceWidth = intProperty("video-params/w")?.takeIf { it > 0 } ?: intProperty("width")?.coerceAtLeast(0) ?: 0
    val sourceHeight = intProperty("video-params/h")?.takeIf { it > 0 } ?: intProperty("height")?.coerceAtLeast(0) ?: 0
    val targetFps = sample?.targetFps ?: decoderPreferences.mpvFlowTargetFps.get()
    val quality = decoderPreferences.mpvFlowQuality.get().coerceIn(0, 100)
    val analysisCap = effectiveMpvFlowMaxDimension(targetFps, quality)
    val longestSourceDimension = maxOf(sourceWidth, sourceHeight)
    val processingScale =
      if (longestSourceDimension > 0) minOf(1.0, analysisCap.toDouble() / longestSourceDimension) else 0.0
    val processingWidth = (sourceWidth * processingScale).roundToInt()
    val processingHeight = (sourceHeight * processingScale).roundToInt()
    val motionGridStepSourcePx =
      estimateFlowMotionGridStepSourcePx(sourceWidth, sourceHeight, processingWidth, processingHeight)
        ?.let { "${metric(it.first)}x${metric(it.second)}" }
        ?: "unavailable"
    val avSyncMs = doubleProperty("avsync")?.times(1_000.0)
    val thermalStatus =
      if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
        runCatching {
          context.getSystemService(android.os.PowerManager::class.java)?.currentThermalStatus
        }.getOrNull()?.toString() ?: "unknown"
      } else {
        "unsupported"
      }
    val cadenceAgeMs = sample?.let { (System.currentTimeMillis() - it.timeMillis).coerceAtLeast(0L) }

    return "source=${sourceWidth}x$sourceHeight source_fps=${metric(doubleProperty("container-fps"))} " +
      "estimated_vf_fps=${metric(doubleProperty("estimated-vf-fps"))} " +
      "estimated_vf_fps_metric=mpv_filter_estimate_not_flow_submits " +
      "hwdec_current=${stringProperty("hwdec-current")} " +
      "decoder_drop_total=${intProperty("decoder-frame-drop-count") ?: "unknown"} " +
      "vo_drop_total=${intProperty("frame-drop-count") ?: "unknown"} " +
      "vo_delayed_total=${intProperty("vo-delayed-frame-count") ?: "unknown"} " +
      "display_fps=${metric(doubleProperty("display-fps"))} avsync_ms=${metric(avSyncMs)} " +
      "color_primaries=${stringProperty("video-params/primaries")} " +
      "color_transfer=${stringProperty("video-params/gamma")} " +
      "thermal_status=$thermalStatus analysis_cap_px=$analysisCap " +
      "analysis_processing_estimate=${processingWidth}x${processingHeight} " +
      "motion_grid_step_source_px_estimate=$motionGridStepSourcePx " +
      "flow_target_fps=${sample?.targetFps ?: targetFps} " +
      "render_callback_fps=${metric(sample?.renderCallbackFps)} " +
      "successful_synthesized_submit_fps=${metric(sample?.synthesizedSubmitFps)} " +
      "successful_all_swap_submit_fps=${metric(sample?.swapSubmitFps)} " +
      "cadence_window_ms=${metric(sample?.windowMillis)} cadence_sample_age_ms=${cadenceAgeMs ?: "unknown"} " +
      "synthesis_rate_limited_callbacks=${sample?.synthesisRateLimitedCallbacks ?: "unknown"} " +
      "synthesized_render_callbacks=${sample?.synthesizedRenderCallbacks ?: "unknown"} " +
      "frame_repeat_count=${sample?.frameRepeatCount ?: "unknown"} " +
      "render_failures=${sample?.renderFailures ?: "unknown"} swap_failures=${sample?.swapFailures ?: "unknown"} " +
      "pair_analysis_attempts=${sample?.pairAnalysisAttempts ?: "unknown"} " +
      "pair_analysis_failures=${sample?.pairAnalysisFailures ?: "unknown"} " +
      "source_sync_pct=${metric(sample?.sourceSyncPercent)} " +
      "render_cpu_avg_ms=${metric(sample?.renderCpuAverageMs)} render_cpu_max_ms=${metric(sample?.renderCpuMaximumMs)} " +
      "observed_passthrough_reasons=${observedFallbackReasons.sorted().joinToString(",").ifEmpty { "none_seen" }} " +
      "output_metric=successful_pl_swapchain_submit_not_scanout " +
      "pixelArtifactQuality=unmeasured_native_pixel_coverage_unavailable"
  }

  private data class RenderBackendSelection(
    val vo: String,
    val gpuApi: String,
    val gpuContext: String,
    val reason: String,
  ) {
    val configurationKey: String
      get() = "$vo|$gpuApi|$gpuContext"
  }

  fun getVideoOutAspect(): Double? {
    // Try to get aspect from video-params/aspect first
    val rawAspect = PlaybackSession.getPropertyDouble("video-params/aspect")
    val rotate = PlaybackSession.getPropertyInt("video-params/rotate") ?: 0

    // If aspect is not available or 0, calculate from width and height
    val finalAspect =
      if (rawAspect == null || rawAspect < 0.001) {
        val width =
          runCatching {
            PlaybackSession.getPropertyInt("width") ?: PlaybackSession.getPropertyInt("video-params/w") ?: 0
          }.getOrDefault(0)

        val height =
          runCatching {
            PlaybackSession.getPropertyInt("height") ?: PlaybackSession.getPropertyInt("video-params/h") ?: 0
          }.getOrDefault(0)

        if (width > 0 && height > 0) {
          width.toDouble() / height.toDouble()
        } else {
          null
        }
      } else {
        rawAspect
      }

    return finalAspect?.let { aspect ->
      if (aspect <= 0.001) {
        return null
      }
      val isRotated = (rotate % 180 == 90)
      val correctedAspect = if (isRotated) 1.0 / aspect else aspect
      correctedAspect
    }
  }

  class TrackDelegate(
    private val name: String,
  ) {
    operator fun getValue(
      thisRef: Any?,
      property: KProperty<*>,
    ): Int {
      val v = PlaybackSession.getPropertyString(name)
      // we can get null here for "no" or other invalid value
      return v?.toIntOrNull() ?: -1
    }

    operator fun setValue(
      thisRef: Any?,
      property: KProperty<*>,
      value: Int,
    ) {
      if (value == -1) {
        PlaybackSession.setPropertyString(name, "no")
      } else {
        PlaybackSession.setPropertyString(name, value.toString())
      }
    }
  }

  var sid: Int by TrackDelegate("sid")
  var secondarySid: Int by TrackDelegate("secondary-sid")
  var aid: Int by TrackDelegate("aid")

  override fun initOptions() {
    acceptedInterpolationConfiguration = null
    val profile = decoderPreferences.profile.get()
    PlaybackSession.setOptionString("profile", profile)
    PlaybackSession.setOptionString("replaygain", audioPreferences.replaygain.get())
    PlaybackSession.setOptionString("image-display-duration", decoderPreferences.imageDisplayDuration.get())
    val backend = selectRenderBackend()
    val useVulkan = backend.gpuApi == "vulkan"
    val hwdecMode =
      RendererBackendPolicy.hwdecForRequestedDecoder(
        hardwareDecodingEnabled = decoderPreferences.tryHWDecoding.get(),
        requested = decoderPreferences.requestedDecoder.get(),
        directMediaCodecAvailable =
          RendererBackendPolicy.canUseDirectMediaCodec(
            usesVulkan = useVulkan,
            buildSupportsMediaCodecVulkan = BuildConfig.MPV_SUPPORTS_MEDIACODEC_VULKAN,
          ),
      ) ?: preferredHwdecMode(useVulkan)
    val mpvFlowFrameInterpolationPreference = decoderPreferences.mpvFlowFrameInterpolation.get()
    val displayRefreshRate =
      if (Looper.myLooper() == Looper.getMainLooper()) snapshotDisplayRefreshRateOnMain()
      else cachedDisplayRefreshRate
    val preferredDisplayRefreshRate =
      if (Looper.myLooper() == Looper.getMainLooper()) snapshotPreferredDisplayRefreshRateOnMain()
      else cachedPreferredDisplayRefreshRate
    val mpvFlowTargetDisplayHz = preferredDisplayRefreshRate?.hz ?: displayRefreshRate?.hz ?: 0f
    interpolationTargetDisplayHz = mpvFlowTargetDisplayHz
    val mpvFlowTargetFps =
      effectiveMpvFlowTargetFps(
        decoderPreferences.mpvFlowTargetFps.get(),
        mpvFlowTargetDisplayHz,
      )
    val mpvFlowComputeApi = decoderPreferences.mpvFlowComputeApi.get()
    val frameInterpolationConfigOwned =
      MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.FRAME_INTERPOLATION)
    val anime4kActive = decoderPreferences.enableAnime4K.get() && decoderPreferences.anime4kMode.get() != "OFF"
    val mpvFlowFrameInterpolationCandidate =
      mpvFlowFrameInterpolationPreference &&
        BuildConfig.MPV_HAS_PINNED_MEMC &&
        !frameInterpolationConfigOwned &&
        !anime4kActive &&
        RendererBackendPolicy.canUseDirectGpuFlow(backend.vo, backend.gpuApi) &&
        (forceMpvInterpolationOwner || decoderPreferences.playbackEngine.get() != PlaybackEngineMode.NATIVE)
    val displayResamplePref =
      decoderPreferences.displayResample.get() &&
        !MpvConfigOverridePolicy.isOwnedByMpvConf("video-sync")
    val displayFpsOverrideOwned =
      MpvConfigOverridePolicy.isOwnedByMpvConf("display-fps-override")
    val flowDisplayFpsOverrideRc =
      when {
        mpvFlowFrameInterpolationCandidate && displayRefreshRate != null ->
          PlaybackSession.setOptionString("display-fps-override", displayRefreshRate.hz.toString())
        mpvFlowFrameInterpolationCandidate -> null
        !displayResamplePref && !MpvConfigOverridePolicy.isOwnedByMpvConf("display-fps-override") ->
          PlaybackSession.setOptionString("display-fps-override", "0")
        else -> null
      }
    // Pinned MEMC replaces mpv's ordinary `interpolation` frame mixer. Match the pinned
    // motion contract: enable the motion option with display-synced ticks, without also enabling
    // the separate built-in interpolation path.
    val flowVideoSyncRc =
      if (mpvFlowFrameInterpolationCandidate) {
        PlaybackSession.setOptionString("video-sync", "display-resample")
      } else {
        null
      }
    val flowTimingOptionsReady =
      flowVideoSyncRc == 0 &&
        (displayRefreshRate == null || flowDisplayFpsOverrideRc == 0)
    if (mpvFlowFrameInterpolationCandidate && !flowTimingOptionsReady) {
      val resetVideoSyncRc = PlaybackSession.setOptionString("video-sync", "audio")
      val resetDisplayFpsOverrideRc = PlaybackSession.setOptionString("display-fps-override", "0")
      Log.e(
        TAG,
        "MPVFLOW_DIAGNOSTIC event=timing_config state=failed " +
          "video_sync_rc=$flowVideoSyncRc " +
          "display_fps_override_rc=${flowDisplayFpsOverrideRc ?: "unavailable"} " +
          "display_refresh_hz=${displayRefreshRate?.hz ?: "unavailable"} " +
          "rollback_video_sync_rc=$resetVideoSyncRc " +
          "rollback_display_fps_override_rc=$resetDisplayFpsOverrideRc " +
          "fallback=source_passthrough",
      )
    }
    var mpvFlowFrameInterpolationEnabled =
      mpvFlowFrameInterpolationCandidate && flowTimingOptionsReady
    val displayResampleRequested =
      displayResamplePref &&
        !mpvFlowFrameInterpolationEnabled
    val displayResampleDisplayFpsRc =
      when {
        !displayResampleRequested -> null
        displayRefreshRate != null && !displayFpsOverrideOwned ->
          PlaybackSession.setOptionString("display-fps-override", displayRefreshRate.hz.toString())
        displayRefreshRate != null -> null
        !displayFpsOverrideOwned ->
          PlaybackSession.setOptionString("display-fps-override", "0")
        else -> null
      }
    val displayResampleVideoSyncRc =
      if (displayResampleRequested) PlaybackSession.setOptionString("video-sync", "display-resample") else null
    val displayResampleReady =
      !displayResampleRequested ||
        (displayResampleVideoSyncRc == 0 &&
          (displayRefreshRate == null || displayFpsOverrideOwned || displayResampleDisplayFpsRc == 0))
    if (displayResampleRequested && !displayResampleReady) {
      PlaybackSession.setOptionString("video-sync", "audio")
      if (!displayFpsOverrideOwned) {
        PlaybackSession.setOptionString("display-fps-override", "0")
      }
    }
    val displayResampleActive = displayResampleRequested && displayResampleReady
    displayResampleSessionActive = displayResampleActive || mpvFlowFrameInterpolationEnabled
    displayResampleSurfaceHintFollowsDisplay =
      displayResampleActive && !mpvFlowFrameInterpolationEnabled
    PlaybackSession.setDisplayResampleSessionState(
      displayResampleSessionActive,
      displayResampleSurfaceHintFollowsDisplay,
    )
    lastAppliedDisplayFpsOverrideHz =
      if ((displayResampleActive || mpvFlowFrameInterpolationEnabled) &&
        !displayFpsOverrideOwned) {
        displayRefreshRate?.hz
      } else {
        null
      }
    if (displayResampleActive) {
      Log.i(
        TAG,
        "DISPLAY_RESAMPLE event=timing_config state=applied " +
          "video_sync_rc=$displayResampleVideoSyncRc " +
          "display_fps_override_rc=${displayResampleDisplayFpsRc ?: if (displayFpsOverrideOwned) "delegated" else "unavailable"} " +
          "display_refresh_hz=${displayRefreshRate?.hz} " +
          "display_refresh_source=${displayRefreshRate?.source} " +
          "preferred_refresh_hz=${preferredDisplayRefreshRate?.hz}",
      )
    }
    mpvFlowOsdStatsEnabled = false
    mpvFlowDiagnosticsEnabled = BuildConfig.DEBUG && BuildConfig.MPV_HAS_MPVFLOW && mpvFlowFrameInterpolationEnabled
    if (mpvFlowFrameInterpolationEnabled) {
      Log.i(
        TAG,
        "MPVFLOW_DIAGNOSTIC event=timing_config state=applied " +
          "video_sync_rc=$flowVideoSyncRc " +
          "display_fps_override_rc=$flowDisplayFpsOverrideRc " +
          "display_refresh_hz=${displayRefreshRate?.hz} " +
          "display_refresh_source=${displayRefreshRate?.source} video_sync=display-resample",
      )
    }
    val frameInterpolationEnabled = mpvFlowFrameInterpolationEnabled
    interpolationOutputFrameRate =
      when {
        mpvFlowFrameInterpolationEnabled -> mpvFlowTargetFps.toDouble()
        displayResampleActive -> displayRefreshRate?.hz?.toDouble()
        else -> null
      }
    PlaybackSession.setSurfaceFrameRateHintHz(interpolationOutputFrameRate)
    // A new file can publish its source FPS after Surface callbacks; reassert the active output rate.
    updateSurfaceFrameRateHint()
    val logLevel =
      MpvFlowLogConfig.effectiveMessageLevelOption(
        basePolicy =
          MpvFlowLogConfig.messageLevelOption(
            mpvFlowEnabled = mpvFlowFrameInterpolationEnabled,
            frameInterpolationEnabled = frameInterpolationEnabled,
            verboseLogging = advancedPreferences.verboseLogging.get(),
            debugBuild = BuildConfig.DEBUG,
          ),
        mpvFlowEnabled = mpvFlowFrameInterpolationEnabled,
      )
    val flowLogLevelApplyResult =
      if (mpvFlowFrameInterpolationEnabled) PlaybackSession.setOptionString("msg-level", logLevel) else null
    if (mpvFlowFrameInterpolationEnabled) {
      Log.i(
        TAG,
        "MPVFLOW_DIAGNOSTIC event=logger_config state=${if (flowLogLevelApplyResult == 0) "applied" else "failed"} " +
          "logger_policy=$logLevel parent_module=vo/gpu-next apply_rc=$flowLogLevelApplyResult",
      )
    }
    // These options are consumed while the VO creates its libplacebo context.
    // Apply them before `vo`; otherwise gpu-next can keep its default OpenGL GPU.
    val gpuApiApplyResult = PlaybackSession.setOptionString("gpu-api", backend.gpuApi)
    val gpuContextApplyResult = PlaybackSession.setOptionString("gpu-context", backend.gpuContext)
    // Mailbox replaces stale queued presentation images without reducing the requested output rate.
    // Android Vulkan auto/FIFO can lock 120 Hz panels to 60 Hz; request mailbox for every Vulkan
    // session. libplacebo falls back to FIFO on surfaces that do not support mailbox presentation.
    val flowSwapMode =
      if (backend.gpuApi == "vulkan") {
        if (MpvConfigOverridePolicy.isOwnedByMpvConf("vulkan-swap-mode")) null else "mailbox"
      } else {
        null
      }
    val flowSwapModeApplyResult =
      flowSwapMode?.let { PlaybackSession.setOptionString("vulkan-swap-mode", it) }
    // libplacebo requests swapchain_depth + 1 images; depth 2 asks for triple buffering.
    val flowSwapchainDepthResult =
      if (backend.gpuApi == "vulkan" &&
        (mpvFlowFrameInterpolationEnabled || displayResampleActive) &&
        !MpvConfigOverridePolicy.isOwnedByMpvConf("swapchain-depth")) {
        PlaybackSession.setOptionString("swapchain-depth", "2")
      } else null
    if (backend.gpuApi == "vulkan") {
      val presentModeState =
        when {
          MpvConfigOverridePolicy.isOwnedByMpvConf("vulkan-swap-mode") -> "delegated"
          flowSwapModeApplyResult == 0 -> "requested"
          else -> "failed"
        }
      Log.i(
        TAG,
        "MPVFLOW_DIAGNOSTIC event=present_mode state=$presentModeState " +
          "request=${flowSwapMode ?: "mpv.conf"} result=${flowSwapModeApplyResult ?: "unchanged"} " +
          "fallback=FIFO_if_unsupported swapchain_depth_result=${flowSwapchainDepthResult ?: "unchanged"} target_fps=$mpvFlowTargetFps",
      )
    }
    val rendererApplyResult = PlaybackSession.setVideoOutput(backend.vo)
    val gpuApiOwner = if (MpvConfigOverridePolicy.isOwnedByMpvConf("gpu-api")) "mpv.conf" else "app"
    val gpuContextOwner = if (MpvConfigOverridePolicy.isOwnedByMpvConf("gpu-context")) "mpv.conf" else "app"
    val rendererConfigState =
      when {
        gpuApiApplyResult != 0 || gpuContextApplyResult != 0 || rendererApplyResult != 0 -> "failed"
        gpuApiOwner == "mpv.conf" || gpuContextOwner == "mpv.conf" -> "delegated"
        else -> "applied"
      }
    Log.i(
      TAG,
      "MPVFLOW_DIAGNOSTIC event=renderer_config state=$rendererConfigState " +
        "requested_renderer=${backend.vo} requested_gpu_api=${backend.gpuApi} " +
        "requested_gpu_context=${backend.gpuContext} " +
        "option_order=gpu-api>gpu-context>vo gpu_api_rc=$gpuApiApplyResult " +
        "gpu_context_rc=$gpuContextApplyResult vo_rc=$rendererApplyResult " +
        "gpu_api_owner=$gpuApiOwner gpu_context_owner=$gpuContextOwner " +
        "effective_gpu_api=${PlaybackSession.getPropertyString("gpu-api") ?: "unavailable"} " +
        "effective_gpu_context=${PlaybackSession.getPropertyString("gpu-context") ?: "unavailable"} " +
        "effective_renderer=${PlaybackSession.getPropertyString("vo") ?: "unavailable"}",
    )

    val legacyDriverSafeOutput = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
    val hdrScreenOutputEnabled = decoderPreferences.hdrScreenOutput.get()
    val isLinearAvailable = useVulkan && backend.vo == "gpu-next" && !legacyDriverSafeOutput
    PlaybackSession.reportEffectiveLinearHdrAvailable(isLinearAvailable)
    val hdrScreenMode =
      if (!hdrScreenOutputEnabled) {
        HdrScreenMode.OFF
      } else {
        val mode = decoderPreferences.hdrScreenMode.get()
        if (mode == HdrScreenMode.LINEAR && !isLinearAvailable) {
          HdrScreenMode.legacyFallbackMode
        } else {
          mode
        }
      }
    val hdrPipelineReady = hdrScreenMode != HdrScreenMode.LINEAR || isLinearAvailable
    if (!MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.HDR_OUTPUT)) {
      applyHdrScreenOutputOptions(
        mode = hdrScreenMode,
        pipelineReady = hdrPipelineReady,
        boostSdrToHdr = decoderPreferences.boostSdrToHdr.get(),
      )
    }

    // Older Adreno/Mali drivers can initialize a Vulkan/GL context fine yet composite every
    // frame black or blue. Reporting the color channel damage via mpv's own stats is unreliable
    // there, so force the software-safe video output that renders on any driver.
    if (legacyDriverSafeOutput) {
      PlaybackSession.setOptionString("vo", "gpu")
      PlaybackSession.setOptionString("gpu-context", "android")
      PlaybackSession.setOptionString("gpu-api", "opengl")
      PlaybackSession.setOptionString("hwdec", "mediacodec-copy,no")
      PlaybackSession.setOptionString("vd-lavc-dr", "no")
      PlaybackSession.setOptionString("gpu-dumb-mode", "yes")
      Log.i(TAG, "MPV_LEGACY_DEVICE_SAFE_OUTPUT applied (SDK=${Build.VERSION.SDK_INT})")
    }

    // Prefer direct MediaCodec AHardwareBuffer import when this APK supports it; other Vulkan
    // builds retain hardware decoding through MediaCodec-copy and upload the source frame to Vulkan.
    if (mpvFlowFrameInterpolationEnabled) {
      // Prefer direct MediaCodec/Vulkan frames when supported. The standard flavor uses
      // mediacodec-copy so hardware decoding remains enabled when direct Vulkan import is absent;
      // Pinned motion synthesis stays on Vulkan and never reads synthesized output back.
      val hardwareDecodeMode =
        RendererBackendPolicy.gpuFlowHwdecMode(
          hardwareDecodingEnabled = decoderPreferences.tryHWDecoding.get(),
          buildSupportsMediaCodecVulkan = BuildConfig.MPV_SUPPORTS_MEDIACODEC_VULKAN,
        )
      val hardwareDecodeOptionResult = PlaybackSession.setOptionString("hwdec", hardwareDecodeMode)
      val hardwareDecodeCodecsOptionResult =
        if (!MpvConfigOverridePolicy.isOwnedByMpvConf("hwdec-codecs")) {
          PlaybackSession.setOptionString("hwdec-codecs", "all")
        } else {
          null
        }
      Log.i(
        TAG,
        "MPV_MEMC_OPTIONS hwdec_mode=$hardwareDecodeMode hwdec_rc=$hardwareDecodeOptionResult " +
          "hwdec_codecs_rc=${hardwareDecodeCodecsOptionResult ?: "mpv.conf"} target_fps=$mpvFlowTargetFps",
      )
    } else {
      if (!MpvConfigOverridePolicy.isOwnedByMpvConf("hwdec")) {
        PlaybackSession.setOptionString("hwdec", hwdecMode)
      }
      if (!MpvConfigOverridePolicy.isOwnedByMpvConf("hwdec-codecs")) {
        PlaybackSession.setOptionString("hwdec-codecs", "all")
      }
    }

    // These were forced on between the last known-good build (e3b1de8) and the first build
    // reproducing the HEVC/Main10 frame-drop regression (84f21fc). Keep mpv's normal direct-
    // rendering heuristic and disable the extra decoder-frame queue, matching mpv's defaults.
    PlaybackSession.setOptionString("vd-lavc-dr", "auto")
    PlaybackSession.setOptionString("vd-lavc-queue", "no")

    val mpvFlowSoftBlendDebugEnabled =
      Media3FlowDebugSettingsPolicy.mpvFlowFeatureEnabled(
        debugBuild = BuildConfig.DEBUG,
        requested = decoderPreferences.mpvFlowSoftBlendDebug.get(),
        interpolationActive = mpvFlowFrameInterpolationEnabled,
        vulkanBackend = backend.gpuApi == "vulkan",
        mpvConfOwnsOption =
          MpvConfigOverridePolicy.isOwnedByMpvConf("mpvflow-soft-blend") ||
            MpvConfigOverridePolicy.isOwnedByMpvConf("mpvflow-compute-api"),
      )
    val effectiveMpvFlowComputeApi =
      if (mpvFlowSoftBlendDebugEnabled) MpvFlowComputeApi.VULKAN else mpvFlowComputeApi
    val mpvFlowComputeApiOptionResult =
      if (BuildConfig.MPV_HAS_MPVFLOW && !MpvConfigOverridePolicy.isOwnedByMpvConf("mpvflow-compute-api")) {
        PlaybackSession.setOptionString("mpvflow-compute-api", effectiveMpvFlowComputeApi.nativeValue.toString())
      } else {
        null
      }
    val mpvFlowVisibilityResolverDebugEnabled =
      Media3FlowDebugSettingsPolicy.mpvFlowFeatureEnabled(
        debugBuild = BuildConfig.DEBUG,
        requested = decoderPreferences.mpvFlowVisibilityResolverDebug.get(),
        interpolationActive = mpvFlowFrameInterpolationEnabled,
        vulkanBackend = backend.gpuApi == "vulkan",
        mpvConfOwnsOption = MpvConfigOverridePolicy.isOwnedByMpvConf("mpvflow-visibility-resolver"),
      )
    val mpvFlowVisibilityResolverOptionResult =
      if (BuildConfig.MPV_HAS_MPVFLOW &&
        !MpvConfigOverridePolicy.isOwnedByMpvConf("mpvflow-visibility-resolver")) {
        PlaybackSession.setOptionString(
          "mpvflow-visibility-resolver",
          if (mpvFlowVisibilityResolverDebugEnabled) "yes" else "no",
        )
      } else {
        null
      }
    val mpvFlowSoftBlendOptionResult =
      if (BuildConfig.MPV_HAS_MPVFLOW &&
        !MpvConfigOverridePolicy.isOwnedByMpvConf("mpvflow-soft-blend")) {
        PlaybackSession.setOptionString(
          "mpvflow-soft-blend",
          if (mpvFlowSoftBlendDebugEnabled) "yes" else "no",
        )
      } else {
        null
      }
    val mpvFlowRendererOptionResult =
      if (BuildConfig.MPV_HAS_PINNED_MEMC &&
        !MpvConfigOverridePolicy.isOwnedByMpvConf("motion-interpolation")) {
        val targetFps = if (mpvFlowFrameInterpolationEnabled) mpvFlowTargetFps else 0
        val result = PlaybackSession.setOptionString("motion-interpolation", targetFps.toString())
        acceptedInterpolationConfiguration = if (result == 0) {
          mpvFlowFrameInterpolationEnabled to mpvFlowTargetFps
        } else {
          // Do not retain or advertise a target hint when native rejects the option.
          mpvFlowFrameInterpolationEnabled = false
          interpolationOutputFrameRate = null
          PlaybackSession.setSurfaceFrameRateHintHz(null)
          null
        }
        "motion_interpolation_rc=$result target_fps=$targetFps"
      } else {
        acceptedInterpolationConfiguration = null
        "motion_interpolation=mpv.conf_or_unavailable"
      }

    val appVideoFilters =
      buildList {
        if (decoderPreferences.useYUV420P.get() && !mpvFlowFrameInterpolationEnabled) {
          add("format=yuv420p")
        }
      }
    val filterOptionResult =
      if (!MpvConfigOverridePolicy.isOwnedByMpvConf("vf")) {
        if (appVideoFilters.isEmpty()) {
          PlaybackSession.setOptionString("vf-clr", "")
        } else {
          PlaybackSession.setOptionString("vf", appVideoFilters.joinToString(","))
        }
      } else {
        null
      }
    if (mpvFlowFrameInterpolationPreference) {
      val reason =
        when {
          mpvFlowFrameInterpolationEnabled -> "enabled"
          !BuildConfig.MPV_HAS_PINNED_MEMC -> "runtime_unavailable"
          frameInterpolationConfigOwned -> "mpv_config_owns_options"
          anime4kActive -> "anime4k_active"
          !RendererBackendPolicy.canUseDirectGpuFlow(backend.vo, backend.gpuApi) ->
            "requires_gpu_next_vulkan"
          !forceMpvInterpolationOwner && decoderPreferences.playbackEngine.get() == PlaybackEngineMode.NATIVE -> "native_engine_selected"
          else -> "unsupported_configuration"
        }
      val interpolationHwdecDiagnostic =
        if (mpvFlowFrameInterpolationEnabled) {
          RendererBackendPolicy.gpuFlowHwdecMode(
            hardwareDecodingEnabled = decoderPreferences.tryHWDecoding.get(),
            buildSupportsMediaCodecVulkan = BuildConfig.MPV_SUPPORTS_MEDIACODEC_VULKAN,
          )
        } else {
          "renderer_default"
        }
      Log.i(
        TAG,
        "MPVFLOW_DIAGNOSTIC event=config requested_enabled=$mpvFlowFrameInterpolationEnabled " +
          "runtime_state=not_verified " +
          "requested_target_fps=${decoderPreferences.mpvFlowTargetFps.get()} " +
          "effective_target_fps=$mpvFlowTargetFps display_refresh_hz=${displayRefreshRate?.hz ?: 0f} " +
          "display_refresh_source=${displayRefreshRate?.source ?: "unavailable"} " +
          "renderer=${backend.vo} gpu_api=${backend.gpuApi} " +
          "hardware_decode_mode=$interpolationHwdecDiagnostic " +
          "cpu_filter_fallback=disabled " +
          "requested_msg_level=$logLevel msg_level_apply_rc=${flowLogLevelApplyResult ?: "deferred"} " +
          "renderer_option_result=${mpvFlowRendererOptionResult ?: "skipped"} reason=$reason",
      )
    }
    if (!mpvFlowFrameInterpolationEnabled) {
      PlaybackSession.setOptionString("msg-level", logLevel)
    }

    PlaybackSession.setOptionString("keep-open", "yes")
    PlaybackSession.setOptionString("input-default-bindings", "yes")

    PlaybackSession.setOptionString("tls-verify", "yes")
    PlaybackSession.setOptionString("tls-ca-file", "${context.filesDir.path}/cacert.pem")

    val screenshotDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
    screenshotDir.mkdirs()
    PlaybackSession.setOptionString("screenshot-directory", screenshotDir.path)

    VideoFilters.entries.forEach {
      PlaybackSession.setOptionString(it.mpvProperty, it.preference(decoderPreferences).get().toString())
    }

    PlaybackSession.setOptionString("speed", playerPreferences.defaultSpeed.get().toString())
    // Avoid forcing CPU-side film-grain synthesis globally; this can spike thermals on mobile SoCs.
    // Let mpv choose the safest path for the active decoder/backend.
    PlaybackSession.setOptionString("vd-lavc-film-grain", "auto")

    // Streaming improvements
    // Cap HLS so the player decodes the rendition it needs, not the heaviest one available:
    // "no" makes mpv pick the first stream it finds (typically the top bitrate), which both
    // wastes battery and re-buffers on weak links. 4 Mbit/s is comfortably above a crisp 1080p
    // mobile rendition; the demuxer cache below smooths the segments that remain.
    PlaybackSession.setOptionString("hls-bitrate", "4000000")
    PlaybackSession.setOptionString("http-allow-redirect", "yes")
    PlaybackSession.setOptionString("cookies", "yes")
    PlaybackSession.setOptionString("cookies-file", AndroidCookieJar.playbackCookieFile(context).absolutePath)
    // Force caching for every input (network and local pipes alike). "auto" only engages the
    // cache for inputs mpv classifies as non-local, so slow-seek sources like WebDAV/SMB/http
    // mounted paths skip readahead entirely and stall on every fluctuation.
    PlaybackSession.setOptionString("cache", "yes")
    // mpv's default readahead window is 1s, far below one TCP slow-start burst: the demuxer
    // keeps stopping just ahead of playback and playback keeps waiting for it. Keep a deep
    // readahead so short bandwidth dips are absorbed from memory instead of pausing the video.
    PlaybackSession.setOptionString("demuxer-readahead-secs", "20")
    PlaybackSession.setOptionString("cache-pause", "yes")
    PlaybackSession.setOptionString("cache-pause-wait", "2")
    PlaybackSession.setOptionString("demuxer-max-bytes", "128MiB")
    // Deep back-buffer: seeks backward into what was already watched play from memory instead of
    // refetching from a slow or dead origin (torrent seeders, rate-limited direct links).
    PlaybackSession.setOptionString("demuxer-max-back-bytes", "32MiB")
    // Larger low-level stream buffer: fewer read round-trips per second of media, which the
    // loopback torrent/relay proxies and slow direct links benefit from the most.
    PlaybackSession.setOptionString("stream-buffer-size", "4MiB")
    // Fail fast on a dead connect so the reconnect policy starts recovering instead of hanging
    // the open for mpv's 60s default.
    PlaybackSession.setOptionString("network-timeout", "15")
    // Hold the first frames until a small buffer is in, so playback doesn't stutter in its
    // first seconds on a slow-start source.
    PlaybackSession.setOptionString("cache-pause-initial", "yes")
    // Recover boundedly from transient HTTP/TLS disconnects, including non-seekable live inputs.
    // Do not use reconnect_at_eof globally: a legitimate VOD EOF must still finish normally.
    // The http protocol options live in stream-lavf-o: libavformat applies that dict to the opened
    // URLContext. In demuxer-lavf-o mpv rejects them one by one ("Could not set AVOption
    // http_persistent='1'") and the policy silently never applies.
    PlaybackSession.setOptionString(
      "demuxer-lavf-o",
      // hls/dash demuxer options. Persistent connections save a TCP+TLS handshake per segment;
      // http_multiple fetches the next segment over a second connection so one slow segment does
      // not stall the chain; seg_max_retry=6 (ffmpeg retries a failed segment once by default)
      // keeps a single dropped segment read from aborting the whole download and showing up as
      // endless buffering.
      "http_persistent=1,http_multiple=1,seg_max_retry=6",
    )
    // demuxer-lavf-o only reaches demuxer-internal opens (HLS/DASH segments). The primary http(s)
    // URL is opened by stream_lavf, which reads stream-lavf-o; without it a dropped connection or
    // one failed seek-reopen permanently stalls network playback (endless buffering). The short
    // reconnect delay keeps a hiccup from freezing playback for the whole backoff window.
    PlaybackSession.setOptionString(
      "stream-lavf-o",
      "http_persistent=1,reconnect=1,reconnect_on_network_error=1,reconnect_on_http_error=5xx," +
        "reconnect_streamed=1,reconnect_delay_max=1,reconnect_max_retries=8," +
        "reconnect_delay_total_max=20",
    )
    // Drop only video-output-bound late frames when rendering cannot keep up.
    // This prevents long-term jitter buildup without aggressively sacrificing smoothness.
    PlaybackSession.setOptionString("framedrop", "vo")

    val preciseSeek = playerPreferences.usePreciseSeeking.get()
    PlaybackSession.setOptionString("hr-seek", if (preciseSeek) "yes" else "no")
    PlaybackSession.setOptionString("hr-seek-framedrop", if (preciseSeek) "no" else "yes")

    // Pinned motion-interpolation replaces mpv's ordinary frame mixer; never enable the separate
    // `interpolation` option here.
    if (!MpvConfigOverridePolicy.isOwnedByMpvConf("video-sync")) {
      PlaybackSession.setOptionString(
        "video-sync",
        if (mpvFlowFrameInterpolationEnabled || displayResampleActive) "display-resample" else "audio",
      )
    }

    // Anime4K shader initialization (MUST be in initOptions, not after file load!)
    if (!MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.ANIME4K)) {
      applyAnime4KShaders(backend.vo, backend.gpuApi)
    }
    // HDR Toys shaders (loaded after Anime4K so they append in the correct order)
    if (!MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.HDR_OUTPUT)) {
      applyHdrToysMode(hdrScreenMode, hdrPipelineReady)
    }

    setupSubtitlesOptions()
    setupAudioOptions()
    YtdlpManager.setupMpvOptions(context, ytdlPreferences, subtitlesPreferences)
  }

  override fun observeProperties() {
    for ((name, format) in observedProps) PlaybackSession.observeProperty(name, format)
    PlaybackSession.observeProperty("vo", MPVLib.MpvFormat.MPV_FORMAT_STRING)
  }

  override fun postInitOptions() {
    applyOsdSafeAreaMargins()

    if (decoderPreferences.autoDeinterlace.get() && !MpvConfigOverridePolicy.isOwnedByMpvConf("deinterlace")) {
      PlaybackSession.setOptionString("deinterlace", "auto")
    }
    if (audioPreferences.headphoneCrossfeed.get()) {
      runCatching { PlaybackSession.command("af", "add", "@crossfeed:lavfi=[crossfeed=strength=0.2]") }
    }

    when (decoderPreferences.debanding.get()) {
      Debanding.None -> {}
      Debanding.CPU -> PlaybackSession.command("vf", "add", "@deband:gradfun=radius=12")
      Debanding.GPU -> PlaybackSession.setOptionString("deband", "yes")
    }

    // Re-apply the user's stacked on-video effects for the freshly opened video.
    VideoFxFilter.reapplyAll(decoderPreferences)

    // Keep the MPV stats OSD video-only. Otherwise a music item can inherit the previous
    // video's stats overlay when MPV is reused for audio playback. Only a positively
    // video-classified item may show stats: "not definitely audio" is also every item whose
    // metadata has not loaded yet, and those are exactly the music sessions that flashed the
    // stats page for a second before the controls hid it.
    StatsLuaOverlay.onCoreStarted()
    if (PlaybackSession.queue.value.currentItem?.declaredMediaKind() == DeclaredPlaybackMediaKind.VIDEO) {
      StatsLuaOverlay.show(advancedPreferences.enabledStatisticsPage.get())
    }
  }

  fun applyOsdSafeAreaMargins(insets: WindowInsetsCompat? = null) {
    val resolvedInsets =
      insets ?: androidx.core.view.ViewCompat
        .getRootWindowInsets(this)
    val cutoutInsets = resolvedInsets?.getInsets(WindowInsetsCompat.Type.displayCutout())
    val horizontalMargin = maxOf(cutoutInsets?.left ?: 0, cutoutInsets?.right ?: 0).coerceAtLeast(16)
    val verticalMargin = (cutoutInsets?.top ?: 0).coerceAtLeast(16)
    PlaybackSession.setOptionString("osd-margin-x", horizontalMargin.toString())
    PlaybackSession.setOptionString("osd-margin-y", verticalMargin.toString())
  }

  @Suppress("ReturnCount", "DEPRECATION")
  fun onKey(event: KeyEvent): Boolean {
    if (event.action == KeyEvent.ACTION_MULTIPLE || KeyEvent.isModifierKey(event.keyCode)) {
      return false
    }

    var mapped = KeyMapping[event.keyCode]
    if (mapped == null) {
      // Fallback to produced glyph
      if (!event.isPrintingKey) {
        return false
      }

      val ch = event.unicodeChar
      if (ch.and(KeyCharacterMap.COMBINING_ACCENT) != 0) {
        return false // dead key
      }
      mapped = ch.toChar().toString()
    }

    if (event.repeatCount > 0) {
      return true
    }

    val mod: MutableList<String> = mutableListOf()
    event.isShiftPressed && mod.add("shift")
    event.isCtrlPressed && mod.add("ctrl")
    event.isAltPressed && mod.add("alt")
    event.isMetaPressed && mod.add("meta")

    val action = if (event.action == KeyEvent.ACTION_DOWN) "keydown" else "keyup"
    mod.add(mapped)
    PlaybackSession.command(action, mod.joinToString("+"))

    return true
  }

  override fun surfaceChanged(
    holder: android.view.SurfaceHolder,
    format: Int,
    width: Int,
    height: Int,
  ) {
    PlaybackSession.resizeSurface(width, height, owner = this)
    updateSurfaceFrameRateHint()
  }

  override fun surfaceCreated(holder: android.view.SurfaceHolder) {
    isSurfaceReady = PlaybackSession.bindSurface(holder.surface, width, height, this)
    updateSurfaceFrameRateHint()
    updateMpvFlowDiagnostics()
    post {
      if (isSurfaceReady && holder.surface.isValid) {
        onSurfaceReady?.invoke()
      }
    }
  }

  override fun surfaceDestroyed(holder: android.view.SurfaceHolder) {
    stopMpvFlowDiagnostics()
    clearPreferredDisplayMode()
    isSurfaceReady = false
    PlaybackSession.unbindSurface(this)
  }

  override fun onAttachedToWindow() {
    super.onAttachedToWindow()
    if (!displayListenerRegistered) {
      context.getSystemService(DisplayManager::class.java)
        ?.registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))
      displayListenerRegistered = true
    }
  }

  override fun onDetachedFromWindow() {
    if (displayListenerRegistered) {
      context.getSystemService(DisplayManager::class.java)
        ?.unregisterDisplayListener(displayListener)
      displayListenerRegistered = false
    }
    stopMpvFlowDiagnostics()
    clearPreferredDisplayMode()
    super.onDetachedFromWindow()
  }

  private fun applyPreferredDisplayMode(frameRateHz: Double) {
    val window = (context as? Activity)?.window ?: return
    val viewDisplay = display
    val targetDisplay = viewDisplay ?: run {
      val displayId = viewDisplay?.displayId ?: Display.DEFAULT_DISPLAY
      context.getSystemService(DisplayManager::class.java)?.getDisplay(displayId)
    } ?: return
    val currentMode = targetDisplay.mode
    val supportedModes = targetDisplay.supportedModes?.toList().orEmpty()
    // For MPV Flow interpolation sessions (displayResampleSurfaceHintFollowsDisplay == false),
    // prefer a supported mode within 0.5 Hz of the interpolation target so the window mode
    // agrees with the surface rate. Otherwise (display-resample sessions) keep the existing
    // resolver so the display can still lift, e.g. from 60 Hz to 120 Hz.
    val closeToInterpolationTarget =
      supportedModes.filter { kotlin.math.abs(it.refreshRate - frameRateHz.toFloat()) <= 0.5f }
    val targetRate =
      if (!displayResampleSurfaceHintFollowsDisplay) {
        closeToInterpolationTarget
          .minByOrNull { kotlin.math.abs(it.refreshRate - frameRateHz.toFloat()) }
          ?.refreshRate
          ?: resolvePreferredDisplayRefreshRateHz(
            currentMode?.refreshRate ?: targetDisplay.refreshRate,
            supportedModes.map { it.refreshRate },
          )
          ?: frameRateHz.toFloat()
      } else {
        resolvePreferredDisplayRefreshRateHz(
          currentMode?.refreshRate ?: targetDisplay.refreshRate,
          supportedModes.map { it.refreshRate },
        ) ?: frameRateHz.toFloat()
      }
    // For MPV Flow interpolation sessions, prefer modes close to the interpolation target
    // (frameRateHz) over a rate derived from the display's supported modes, so the window
    // mode agrees with the surface rate when a matching mode exists.
    val matchingModes =
      if (!displayResampleSurfaceHintFollowsDisplay && closeToInterpolationTarget.isNotEmpty()) {
        closeToInterpolationTarget
      } else {
        supportedModes.filter { kotlin.math.abs(it.refreshRate - targetRate) <= 0.5f }
      }
    val chosenMode =
      currentMode?.let { current ->
        matchingModes.firstOrNull {
          it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight
        }
      } ?: matchingModes.maxByOrNull {
        it.physicalWidth.toLong() * it.physicalHeight.toLong()
      }
    if (chosenMode == null) {
      Log.w(
        TAG,
        "MPVFLOW_DIAGNOSTIC event=preferred_display_mode state=unavailable " +
          "target_hz=$targetRate requested_output_hz=$frameRateHz",
      )
      return
    }
    try {
      if (appliedPreferredDisplayModeId != chosenMode.modeId ||
        window.attributes.preferredDisplayModeId != chosenMode.modeId) {
        val attributes = window.attributes
        attributes.preferredDisplayModeId = chosenMode.modeId
        attributes.preferredRefreshRate = chosenMode.refreshRate
        window.attributes = attributes
        appliedPreferredDisplayModeId = chosenMode.modeId
        Log.i(
          TAG,
          "MPVFLOW_DIAGNOSTIC event=preferred_display_mode state=applied " +
            "mode_id=${chosenMode.modeId} mode_hz=${chosenMode.refreshRate} " +
            "target_hz=$targetRate requested_output_hz=$frameRateHz " +
            "actual_hz=${targetDisplay.refreshRate}",
        )
      }
    } catch (e: Exception) {
      Log.e(TAG, "Failed to apply preferred display mode", e)
    }
  }

  private fun clearPreferredDisplayMode() {
    if (appliedPreferredDisplayModeId == null) return
    val window = (context as? Activity)?.window ?: return
    try {
      if (window.attributes.preferredDisplayModeId != 0) {
        val attributes = window.attributes
        attributes.preferredDisplayModeId = 0
        attributes.preferredRefreshRate = 0f
        window.attributes = attributes
      }
      appliedPreferredDisplayModeId = null
      Log.i(TAG, "MPVFLOW_DIAGNOSTIC event=preferred_display_mode state=cleared")
    } catch (e: Exception) {
      Log.e(TAG, "Failed to clear preferred display mode", e)
    }
  }

  internal fun updateSurfaceFrameRateHint() {
    if (Looper.myLooper() != Looper.getMainLooper()) return
    // MPV must not keep a window refresh-mode request while its Surface is inactive.
    if (!isSurfaceReady || holder?.surface?.isValid != true) {
      clearPreferredDisplayMode()
      return
    }
    val coreIsInitialized = PlaybackSession.isInitialized
    val activeInterpolationFrameRate =
      if (coreIsInitialized) {
        PlaybackSession.surfaceFrameRateHintHz()
      } else {
        interpolationOutputFrameRate
      }
    val hintSource = if (coreIsInitialized) "playback_session" else "view_initialization"
    val fps =
      resolveSurfaceFrameRateHint(
        sourceFrameRate = PlaybackSession.getPropertyDouble("container-fps"),
        interpolationFrameRate = activeInterpolationFrameRate,
      )
    val explicitOutputRate = activeInterpolationFrameRate != null
    // The window preferred-display-mode request is available on all supported API levels,
    // so apply/clear it regardless of SDK version; only Surface.setFrameRate is API 30+.
    if (explicitOutputRate && fps != null) {
      applyPreferredDisplayMode(fps)
    } else if (!explicitOutputRate) {
      clearPreferredDisplayMode()
    }
    if (fps != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
      try {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
          val changeStrategy =
            if (explicitOutputRate) {
              android.view.Surface.CHANGE_FRAME_RATE_ALWAYS
            } else {
              android.view.Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS
            }
          holder.surface.setFrameRate(
            fps.toFloat(),
            android.view.Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE,
            changeStrategy,
          )
        } else {
          holder.surface.setFrameRate(
            fps.toFloat(),
            android.view.Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE,
          )
        }
        Log.i(
          TAG,
          "MPVFLOW_DIAGNOSTIC event=surface_frame_rate_hint rate_hz=$fps " +
            "interpolation_target_hz=${activeInterpolationFrameRate ?: "none"} " +
            "source=$hintSource explicit_output_rate=$explicitOutputRate",
        )
      } catch (e: Exception) {
        Log.e(TAG, "Failed to set frame rate on surface", e)
      }
    }
  }

  private val observedProps =
    mapOf(
      "pause" to MPVLib.MpvFormat.MPV_FORMAT_FLAG,
      "paused-for-cache" to MPVLib.MpvFormat.MPV_FORMAT_FLAG,
      "cache-buffering-state" to MPVLib.MpvFormat.MPV_FORMAT_INT64,
      "demuxer-cache-duration" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
      "demuxer-cache-time" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
      "network" to MPVLib.MpvFormat.MPV_FORMAT_FLAG,
      "video-params/aspect" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
      "video-params/w" to MPVLib.MpvFormat.MPV_FORMAT_INT64,
      "video-params/h" to MPVLib.MpvFormat.MPV_FORMAT_INT64,
      "container-fps" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
      "eof-reached" to MPVLib.MpvFormat.MPV_FORMAT_FLAG,
      "user-data/Mpv∞/show_text" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
      "user-data/Mpv∞/toggle_ui" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
      "user-data/Mpv∞/show_panel" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
      "user-data/Mpv∞/set_button_title" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
      "user-data/Mpv∞/reset_button_title" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
      "user-data/Mpv∞/toggle_button" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
      "user-data/Mpv∞/seek_by" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
      "user-data/Mpv∞/seek_to" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
      "user-data/Mpv∞/seek_by_with_text" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
      "user-data/Mpv∞/seek_to_with_text" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
      "user-data/Mpv∞/software_keyboard" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
      // Curl bridge: scripts write a JSON request here; response is written to curl_response
      "user-data/Mpv∞/curl_request" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
      // curl_response is written by the bridge; scripts observe this property for results
      "user-data/Mpv∞/curl_response" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
      // Track console visibility state
      "user-data/mpv/console/open" to MPVLib.MpvFormat.MPV_FORMAT_FLAG,
      "sub-text" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
      "secondary-sub-text" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
      "sub-pos" to MPVLib.MpvFormat.MPV_FORMAT_INT64,
      "secondary-sub-pos" to MPVLib.MpvFormat.MPV_FORMAT_INT64,
      "sub-delay" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
      "secondary-sub-delay" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
      "sub-speed" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
      "secondary-sub-speed" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
      "sub-scale" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
      "secondary-sub-scale" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
      // Live sub styling, so the translated-subtitle overlay can mirror what
      // mpv renders (font, colors, outline, weight, size, margins, OSD dims).
      "sub-font" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
      "sub-font-size" to MPVLib.MpvFormat.MPV_FORMAT_INT64,
      "sub-color" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
      "sub-border-color" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
      "sub-border-size" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
      "sub-bold" to MPVLib.MpvFormat.MPV_FORMAT_FLAG,
      "sub-italic" to MPVLib.MpvFormat.MPV_FORMAT_FLAG,
      "sub-margin-x" to MPVLib.MpvFormat.MPV_FORMAT_INT64,
      "osd-width" to MPVLib.MpvFormat.MPV_FORMAT_INT64,
      "osd-height" to MPVLib.MpvFormat.MPV_FORMAT_INT64,
    )

  private fun setupAudioOptions() {
    // Disable MPV's automatic audio selection
    // App will handle track selection manually via TrackSelector to respect user choices
    PlaybackSession.setOptionString("alang", "")
    PlaybackSession.setOptionString("audio-display", "embedded-first")
    PlaybackSession.setOptionString("audio-delay", (audioPreferences.defaultAudioDelay.get() / 1000.0).toString())
    PlaybackSession.setOptionString("audio-pitch-correction", audioPreferences.audioPitchCorrection.get().toString())
    PlaybackSession.setOptionString("volume-max", (audioPreferences.volumeBoostCap.get() + 100).toString())
    // Normalize multi-channel downmix so summing 5.1/7.1 channels to stereo does not clip busy passages
    PlaybackSession.setOptionString("audio-normalize-downmix", "yes")
  }

  // Setup
  private fun setupSubtitlesOptions() {
    // Disable MPV's automatic subtitle selection
    // App will handle track selection manually via TrackSelector to respect user choices
    PlaybackSession.setOptionString("slang", "")
    PlaybackSession.setOptionString("sub-auto", "no")
    PlaybackSession.setOptionString("sub-file-paths", "")
    PlaybackSession.setOptionString("subs-fallback", "no")

    // mpv's fontconfig on Android cannot resolve generic aliases like "sans-serif", and an
    // empty fonts dir leaves libass with only its broken-metrics builtin — both render
    // override-ASS subtitles with collapsed spaces. Seed the dir with the bundled
    // Roboto Flex so there is always a real font, and point `sub-fonts-dir` at it.
    val fontsDir = java.io.File(context.filesDir, "fonts")
    runCatching {
      if (!fontsDir.isDirectory) fontsDir.mkdirs()
      val bundled = java.io.File(fontsDir, "RobotoFlex-mpvz-bundled.ttf")
      if (!bundled.isFile || bundled.length() == 0L) {
        context.resources.openRawResource(
          context.resources.getIdentifier("roboto_flex", "font", context.packageName),
        ).use { input ->
          bundled.outputStream().use { output -> input.copyTo(output) }
        }
      }
    }
    if (fontsDir.isDirectory && fontsDir.listFiles()?.any { it.isFile } == true) {
      PlaybackSession.setOptionString("sub-fonts-dir", "${fontsDir.path}/")
    }
    // Auto-detect subtitle encoding
    PlaybackSession.setOptionString("sub-codepage", "auto")
    // Allow embedded fonts from MKV/MP4 containers
    PlaybackSession.setOptionString("embeddedfonts", "yes")
    // Auto-detect font provider (system fonts, embedded fonts, etc.)
    PlaybackSession.setOptionString("sub-font-provider", "auto")

    // Secondary timing follows the primary default until the user sets a lane-specific default.
    val primaryDelayMs = subtitlesPreferences.defaultSubDelay.get()
    val secondaryDelayMs = subtitlesPreferences.defaultSecondarySubDelay.get()
      .takeUnless { it == Int.MIN_VALUE } ?: primaryDelayMs
    val subDelay = (primaryDelayMs / 1000.0).toString()
    val secondarySubDelay = (secondaryDelayMs / 1000.0).toString()
    val subSpeed = subtitlesPreferences.defaultSubSpeed.get()
    val secondarySubSpeed = subtitlesPreferences.defaultSecondarySubSpeed.get()
      .takeIf { it in 0.1f..10f } ?: subSpeed
    PlaybackSession.setOptionString("sub-delay", subDelay)
    PlaybackSession.setOptionString("sub-speed", subSpeed.toString())
    PlaybackSession.setOptionString("secondary-sub-delay", secondarySubDelay)
    PlaybackSession.setOptionString("secondary-sub-speed", secondarySubSpeed.toString())

    // "sans-serif" is a fontconfig alias libmpv cannot resolve on Android; with override
    // active that falls back to libass's builtin (collapsed spaces). Default to the bundled
    // Roboto Flex family, which is always present in the fonts dir.
    val storedFont = subtitlesPreferences.font.get().ifBlank { "Roboto Flex" }
    val preferredFont =
      app.infinity.mpvz.utils.media.FontFamilyName.resolve(
        java.io.File("${context.filesDir.path}/fonts/"),
        storedFont,
      )
    PlaybackSession.setOptionString("sub-font", preferredFont)

    // One mapping, shared with the runtime writer in SubtitlePositioning, so the initial option and
    // the per-file re-apply can never disagree about which ASS mode is in effect.
    val assOverride = subtitleAssOverrideValue(subtitlesPreferences.overrideAssSubs.get())
    PlaybackSession.setOptionString("sub-ass-override", assOverride)
    // The switch owns the primary lane only. The secondary lane is a read-along translation, so it
    // always takes the user's typography; its constant value is also why picking one writes nothing.
    PlaybackSession.setOptionString("secondary-sub-ass-override", SECONDARY_SUBTITLE_ASS_OVERRIDE)
    resetAppliedSubtitleLiveStyle()
    resetSecondaryLaneCache()

    // Shared MPV typography options plus supported secondary position and scale options.
    val fontSize = subtitlesPreferences.fontSize.get().toString()
    val bold = if (subtitlesPreferences.bold.get()) "yes" else "no"
    val italic = if (subtitlesPreferences.italic.get()) "yes" else "no"
    val justify = subtitlesPreferences.justification.get().value
    val textColor = subtitlesPreferences.textColor.get().toColorHexString()
    val backgroundColor = subtitlesPreferences.backgroundColor.get().toColorHexString()
    val borderColor = subtitlesPreferences.borderColor.get().toColorHexString()
    val shadowColor = subtitlesPreferences.shadowColor.get().toColorHexString()
    val borderSize = subtitlesPreferences.borderSize.get().toString()
    val borderStyle = subtitlesPreferences.borderStyle.get().value
    val shadowOffset = subtitlesPreferences.shadowOffset.get().toString()
    val subPos = clampSubtitlePosition(subtitlesPreferences.subPos.get())
    val w = width.takeIf { it > 0 }?.toFloat() ?: context.resources.displayMetrics.widthPixels.toFloat()
    val h = height.takeIf { it > 0 }?.toFloat() ?: context.resources.displayMetrics.heightPixels.toFloat()
    val automaticSecondarySubPos = calculateSecondarySubtitlePosition(subPos, w, h)
    val secondarySubPos =
      resolveSecondarySubtitlePosition(automaticSecondarySubPos, subtitlesPreferences.secondarySubPos.get())
    val subScale = subtitlesPreferences.subScale.get()
    val secondarySubScale = subtitlesPreferences.secondarySubScale.get().takeIf { it > 0f } ?: subScale

    val scaleByWindow = if (subtitlesPreferences.scaleByWindow.get()) "yes" else "no"
    val blendMode =
      if (subtitlesPreferences.blendSubtitlesWithVideo.get() &&
        playerPreferences.isAmbientEnabled.get()
      ) {
        "video"
      } else {
        "no"
    }
    PlaybackSession.setOptionString("blend-subtitles", blendMode)

    // MPV exposes subtitle typography globally; the secondary track has its own position and
    // scale, but not a separate font/color/outline property namespace. Leave ASS styling to the
    // embedded script unless the user's explicit ASS-override preference enables overrides.
    PlaybackSession.setOptionString("sub-font-size", fontSize)
    PlaybackSession.setOptionString("sub-bold", bold)
    PlaybackSession.setOptionString("sub-italic", italic)
    PlaybackSession.setOptionString("sub-justify", justify)
    PlaybackSession.setOptionString("sub-color", textColor)
    PlaybackSession.setOptionString("sub-back-color", backgroundColor)
    PlaybackSession.setOptionString("sub-border-color", borderColor)
    PlaybackSession.setOptionString("sub-shadow-color", shadowColor)
    PlaybackSession.setOptionString("sub-border-size", borderSize)
    PlaybackSession.setOptionString("sub-border-style", borderStyle)
    PlaybackSession.setOptionString("sub-shadow-offset", shadowOffset)
    PlaybackSession.setOptionString("sub-scale", subScale.toString())
    PlaybackSession.setOptionString("sub-pos", subPos.toString())
    PlaybackSession.setOptionString("sub-scale-by-window", scaleByWindow)
    PlaybackSession.setOptionString("sub-use-margins", scaleByWindow)
    PlaybackSession.setOptionString("sub-ass-scale-with-window", scaleByWindow)
    PlaybackSession.setOptionString("sub-ass-force-margins", scaleByWindow)
    PlaybackSession.setOptionString("secondary-sub-scale", secondarySubScale.toString())
    PlaybackSession.setOptionString("secondary-sub-pos", secondarySubPos.toString())
    // A fresh core was just pinned with every hard subtitle option above, so record them: the first
    // apply of the session must not re-push unchanged values, which reload the subtitle track once
    // per field and leave the previous cue on the frozen frame.
    primeAppliedSubtitleOptions(
      style = subtitleLiveStyle(subtitlesPreferences).toMpvOptions(fontsDir),
      primaryPosition = subPos,
      secondaryPosition = secondarySubPos,
      overrideValue = assOverride,
    )
  }

  fun applyAnime4KShaders() {
    if (MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.ANIME4K)) return
    applyAnime4KShaders(
      activeVo = PlaybackSession.getPropertyString("vo") ?: "",
      activeGpuApi = PlaybackSession.getPropertyString("gpu-api") ?: "",
    )
  }

  /**
   * Copies bundled hdr-toys GLSL shaders to filesDir on first use, then appends
   * the chosen profile's shader chain to mpv's glsl-shaders list.
   * Safe to call on every init — clears previous hdr-toys shaders before re-applying.
   */
  fun applyHdrToysMode(
    mode: HdrScreenMode,
    pipelineReady: Boolean,
  ) {
    if (MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.HDR_OUTPUT)) return
    val profile = mode.hdrToysProfile
    if (!pipelineReady || profile == null) {
      hdrToysManager.clear()
      return
    }
    if (!hdrToysManager.apply(profile)) {
      Log.w(TAG, "Skipping HDR Toys mode — bundled shaders unavailable: ${mode.name}")
    }
  }

  private fun applyAnime4KShaders(
    activeVo: String,
    activeGpuApi: String,
  ) {
    runCatching {
      val isGpuNext = activeVo == "gpu-next"
      val useVulkan = activeGpuApi == "vulkan"

      // ── Standard Anime4K (requires master switch) ─────────────────────────
      val enabled = decoderPreferences.enableAnime4K.get()
      if (!enabled) {
        clearAnime4KShaders()
        return
      }

      // Standard mode needs legacy gpu OR gpu-next+Vulkan
      if (isGpuNext && !useVulkan) {
        Log.w(TAG, "Skipping standard Anime4K — gpu-next without Vulkan")
        return
      }

      val modeStr = decoderPreferences.anime4kMode.get()
      if (modeStr == "OFF") {
        clearAnime4KShaders()
        return
      }

      // Parse user's selected mode
      val mode =
        try {
          Anime4KManager.Mode.valueOf(modeStr)
        } catch (e: IllegalArgumentException) {
          Anime4KManager.Mode.OFF
        }

      val selection =
        selectRuntimeStableAnime4K(
          mode = mode,
          quality = decoderPreferences.anime4kQuality.get(),
          context = context,
          enableIn4k = decoderPreferences.anime4kIn4k.get(),
        )
      selection.reason?.let { reason ->
        Log.i(TAG, "Anime4K thermal guard: $reason")
      }
      if (selection.mode == Anime4KManager.Mode.OFF) {
        clearAnime4KShaders()
        return
      }

      anime4kManager.setPostFilters(
        darken = decoderPreferences.anime4kDarken.get(),
        thin = decoderPreferences.anime4kThin.get(),
        deblur = decoderPreferences.anime4kDeblur.get(),
      )
      if (applyAnime4KShaderChain(anime4kManager, selection.mode, selection.quality)) {
        applyAnime4KStabilityOptions(useVulkan = useVulkan)
      } else {
        Log.w(
          TAG,
          "Anime4K shader chain is empty for mode=${selection.mode} quality=${selection.quality}",
        )
      }
    }.onFailure {
      Log.w(TAG, "Failed to apply Anime4K shaders", it)
    }
  }

  private fun shouldUseVulkan(
    ignoreForcedOpenGlFallback: Boolean = false,
    forceForMpvFlow: Boolean = false,
  ): Boolean {
    val canUseVulkan =
      RendererBackendPolicy.canUseVulkan(
        buildIncludesVulkan = BuildConfig.MPV_SUPPORTS_VULKAN,
        deviceSupportsVulkan = VulkanCapabilities.isDeviceSupported(context),
        userEnabledVulkan = decoderPreferences.useVulkan.get() || forceForMpvFlow,
        forceOpenGlFallback = forceOpenGlFallback && !ignoreForcedOpenGlFallback,
      )
    if ((decoderPreferences.useVulkan.get() || forceForMpvFlow) && !canUseVulkan) {
      Log.w(TAG, "Vulkan is unavailable for this build or device. Forcing OpenGL.")
    }
    return canUseVulkan
  }

  private fun preferredHwdecMode(usesVulkan: Boolean): String =
    RendererBackendPolicy.preferredHwdecMode(
      hardwareDecodingEnabled = decoderPreferences.tryHWDecoding.get(),
      usesVulkan = usesVulkan,
      buildSupportsMediaCodecVulkan = BuildConfig.MPV_SUPPORTS_MEDIACODEC_VULKAN,
    )

  private fun selectRenderBackend(ignoreForcedOpenGlFallback: Boolean = false): RenderBackendSelection {
    val anime4kEnabled =
      decoderPreferences.enableAnime4K.get() &&
        (decoderPreferences.anime4kMode.get() != "OFF")
    val flowRequiresVulkan =
      decoderPreferences.mpvFlowFrameInterpolation.get() &&
        BuildConfig.MPV_HAS_PINNED_MEMC &&
        BuildConfig.MPV_SUPPORTS_VULKAN &&
        !MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.FRAME_INTERPOLATION) &&
        !anime4kEnabled &&
        (forceMpvInterpolationOwner || decoderPreferences.playbackEngine.get() != PlaybackEngineMode.NATIVE)
    val gpuNextEnabled = decoderPreferences.gpuNext.get() || flowRequiresVulkan
    val vulkanEnabled = shouldUseVulkan(
      ignoreForcedOpenGlFallback = ignoreForcedOpenGlFallback,
      forceForMpvFlow = flowRequiresVulkan,
    )

    if (anime4kEnabled && gpuNextEnabled && !vulkanEnabled) {
      return RenderBackendSelection(
        vo = "gpu",
        gpuApi = "opengl",
        gpuContext = "android",
        reason = "Anime4K with gpu-next but without Vulkan is unsupported: fallback to legacy gpu/opengl",
      )
    }

    if (gpuNextEnabled && vulkanEnabled) {
      return RenderBackendSelection(
        vo = "gpu-next",
        gpuApi = "vulkan",
        gpuContext = "androidvk",
        reason =
          if (anime4kEnabled) {
            "Anime4K active with gpu-next and Vulkan enabled: keep gpu-next/vulkan path"
          } else {
            "gpu-next and Vulkan enabled: use gpu-next/vulkan"
          },
      )
    }

    if (gpuNextEnabled) {
      return RenderBackendSelection(
        vo = "gpu-next",
        gpuApi = "opengl",
        gpuContext = "android",
        reason = "gpu-next enabled without Vulkan: use gpu-next/opengl",
      )
    }

    if (vulkanEnabled) {
      return RenderBackendSelection(
        vo = "gpu",
        gpuApi = "vulkan",
        gpuContext = "androidvk",
        reason =
          if (anime4kEnabled) {
            "Anime4K active with legacy gpu and Vulkan enabled: use gpu/vulkan"
          } else {
            "Vulkan enabled with legacy gpu selected: use gpu/vulkan"
          },
      )
    }

    return RenderBackendSelection(
      vo = "gpu",
      gpuApi = "opengl",
      gpuContext = "android",
      reason =
        if (anime4kEnabled) {
          "Anime4K active with legacy gpu selected: use gpu/opengl"
        } else {
          "gpu-next and Vulkan disabled: use gpu/opengl"
        },
    )
  }
}
