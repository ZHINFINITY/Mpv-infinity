/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz

import android.app.Activity
import android.app.Application
import android.content.ComponentCallbacks2
import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.infinity.mpvz.database.repository.VideoMetadataCacheRepository
import app.infinity.mpvz.di.DatabaseModule
import app.infinity.mpvz.di.FileManagerModule
import app.infinity.mpvz.di.PreferencesModule
import app.infinity.mpvz.preferences.AudioPreferences
import app.infinity.mpvz.preferences.DecoderPreferences
import app.infinity.mpvz.preferences.PlayerPreferences
import app.infinity.mpvz.presentation.crash.CrashActivity
import app.infinity.mpvz.presentation.crash.GlobalExceptionHandler
import app.infinity.mpvz.repository.NetworkRepository
import app.infinity.mpvz.ui.player.MediaPlaybackService
import app.infinity.mpvz.ui.player.PlaybackPhase
import app.infinity.mpvz.ui.player.PlaybackSession
import app.infinity.mpvz.ui.player.PlayerActivity
import `is`.xyz.mpv.FastThumbnails
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.koin.android.ext.koin.androidContext
import org.koin.core.annotation.KoinExperimentalAPI
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import java.util.concurrent.atomic.AtomicBoolean

@OptIn(KoinExperimentalAPI::class)
class App :
  Application(),
  Application.ActivityLifecycleCallbacks {
  private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  private val networkAutoConnectStarted = AtomicBoolean(false)
  private val metadataMaintenanceStarted = AtomicBoolean(false)
  private val fastThumbnailsStarted = AtomicBoolean(false)
  private var startedActivityCount = 0

  companion object {
    private const val TAG = "App"
    private const val POST_START_MAINTENANCE_DELAY_MS = 10_000L
    private const val THUMBNAIL_WARMUP_DELAY_MS = 1_500L
    private const val IDLE_MPV_CORE_GRACE_MS = 3L * 60L * 1000L

    /** Toast routing and other UI checks read this instead of guessing from a Context. */
    @Volatile
    var isInForeground: Boolean = false
      private set
  }

  override fun onCreate() {
    super.onCreate()
    app.infinity.mpvz.utils.storage.FileTypeUtils.appContext = this
    // Initialize Koin
    startKoin {
      androidContext(this@App)
      modules(
        PreferencesModule,
        DatabaseModule,
        FileManagerModule,
        app.infinity.mpvz.di.domainModule,
        app.infinity.mpvz.di.DownloadModule,
      )
    }
    if (!BuildConfig.MPV_SUPPORTS_VULKAN) {
      getKoin().get<DecoderPreferences>().useVulkan.set(false)
    }
    // Before any UI: a device that cannot run Liquid Glass (or crashed in it) gets the classic UI.
    app.infinity.mpvz.ui.theme.GlassDeviceSupport.enforceAtStartup(this) {
      getKoin().get<app.infinity.mpvz.preferences.AppearancePreferences>().liquidGlassSurfaces.set(false)
    }
    registerActivityLifecycleCallbacks(this)
    Thread.setDefaultUncaughtExceptionHandler(GlobalExceptionHandler(applicationContext, CrashActivity::class.java))
    startIdleMpvCoreReaper()

    applicationScope.launch {
      runCatching {
        val preferences: PlayerPreferences = getKoin().get()
        val enableMediaInfo = preferences.enableMediaInfoIntent.get()
        val componentName = ComponentName(this@App, "app.infinity.mpvz.ui.mediainfo.MediaInfoActivityAlias")
        val newState =
          if (enableMediaInfo) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
          } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
          }
        packageManager.setComponentEnabledSetting(
          componentName,
          newState,
          PackageManager.DONT_KILL_APP,
        )
      }.onFailure { error ->
        Log.e(TAG, "Failed to initialize MediaInfoActivityAlias setting on launch", error)
      }
      runCatching {
        val preferences: PlayerPreferences = getKoin().get()
        val enableWebLinks = preferences.enableWebStreamLinkIntents.get()
        val componentName = ComponentName(this@App, "app.infinity.mpvz.ui.player.WebStreamLinksActivityAlias")
        val newState =
          if (enableWebLinks) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
          } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
          }
        packageManager.setComponentEnabledSetting(
          componentName,
          newState,
          PackageManager.DONT_KILL_APP,
        )
      }.onFailure { error ->
        Log.e(TAG, "Failed to initialize WebStreamLinksActivityAlias setting on launch", error)
      }
    }

    // TextMate grammar/theme assets for the script editor are initialized lazily on first use.
    // Metadata cache maintenance and native thumbnail startup are intentionally kept out of the
    // Application cold-start path so they cannot compete with first composition / first frame.

    // MediaStore is Android's source of truth for the normal library. Do not trigger a recursive
    // scan of the entire external-storage root from process startup: on large libraries that can
    // wake storage for minutes and duplicate work the platform already performs when media changes.
    // Explicit library refreshes and normal MediaStore notifications still invalidate app caches.
  }

  override fun onActivityStarted(activity: Activity) {
    if (startedActivityCount++ == 0) {
      isInForeground = true
      getKoin().get<app.infinity.mpvz.domain.syncplay.SyncplayManager>().onAppForegrounded()
      scheduleFastThumbnailWarmupOnce()
      scheduleMetadataMaintenanceOnce()
    }
  }

  override fun onActivityStopped(activity: Activity) {
    startedActivityCount = (startedActivityCount - 1).coerceAtLeast(0)
    if (startedActivityCount == 0) isInForeground = false
    if (startedActivityCount == 0 && !activity.isChangingConfigurations) {
      pauseVideoWhenBackgroundPlaybackDisabled(activity)
      MediaPlaybackService.onAppBackgrounded()
      getKoin().get<app.infinity.mpvz.domain.syncplay.SyncplayManager>().onAppBackgrounded()
    }
  }

  private fun pauseVideoWhenBackgroundPlaybackDisabled(activity: Activity) {
    val playerActivity = activity as? PlayerActivity ?: return
    if (playerActivity.isCurrentMediaKnownAudio()) return

    val isInPictureInPicture =
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && playerActivity.isInPictureInPictureMode
    if (isInPictureInPicture) return

    val videoBackgroundPlaybackEnabled = getKoin().get<AudioPreferences>().backgroundPlayback.get()
    if (videoBackgroundPlaybackEnabled) return

    if (MediaPlaybackService.isNativeRendererOwner()) {
      playerActivity.nativePause()
      playerActivity.abandonAudioFocus()
      Log.d(TAG, "Paused Native video because video background playback is disabled")
      return
    }

    val state = PlaybackSession.state.value
    if (state.currentItem == null || state.phase == PlaybackPhase.IDLE || state.phase == PlaybackPhase.UNINITIALIZED) return

    PlaybackSession.setPropertyBoolean("pause", true)
    playerActivity.abandonAudioFocus()
    Log.d(TAG, "Paused video because video background playback is disabled")
  }

  /**
   * The app's own bitmap caches were never told about system memory pressure, so a long 4K
   * playback could fill the Java heap with cached art and die with an OutOfMemoryError on the main
   * thread. Thumbnails already trim themselves; this covers the remaining caches.
   */
  override fun onTrimMemory(level: Int) {
    super.onTrimMemory(level)
    app.infinity.mpvz.utils.memory.BitmapMemoryCaches.trimMemory(level)
  }

  override fun onLowMemory() {
    super.onLowMemory()
    app.infinity.mpvz.utils.memory.BitmapMemoryCaches.trimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
  }

  override fun onActivityCreated(
    activity: Activity,
    savedInstanceState: Bundle?,
  ) {
    if (activity.javaClass.name.contains("leakcanary", ignoreCase = true)) {
      val rootView = activity.findViewById<View>(android.R.id.content)
      rootView?.let { view ->
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
          val statusBarInsets = insets.getInsets(WindowInsetsCompat.Type.statusBars())
          val navBarInsets = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
          v.setPadding(
            v.paddingLeft,
            statusBarInsets.top,
            v.paddingRight,
            navBarInsets.bottom,
          )
          insets
        }
      }
    }
  }

  override fun onActivityResumed(activity: Activity) = Unit

  override fun onActivityPaused(activity: Activity) = Unit

  override fun onActivitySaveInstanceState(
    activity: Activity,
    outState: Bundle,
  ) = Unit

  override fun onActivityDestroyed(activity: Activity) = Unit

  /**
   * Keep libmpv warm for quick navigation/re-entry, but do not pin its native decoder/renderer
   * allocation forever after playback has genuinely ended. collectLatest makes this self-cancelling:
   * any new load, surface attachment, background session, or other state change aborts the grace
   * timer before destruction can run.
   */
  private fun startIdleMpvCoreReaper() {
    applicationScope.launch {
      PlaybackSession.state.collectLatest { state ->
        val isFullyIdle =
          state.phase == PlaybackPhase.IDLE &&
            state.currentItem == null &&
            !state.surfaceAttached &&
            PlaybackSession.isInitialized
        if (!isFullyIdle) return@collectLatest

        delay(IDLE_MPV_CORE_GRACE_MS)

        val latest = PlaybackSession.state.value
        val stillFullyIdle =
          latest.phase == PlaybackPhase.IDLE &&
            latest.currentItem == null &&
            !latest.surfaceAttached &&
            PlaybackSession.isInitialized
        if (stillFullyIdle) {
          Log.d(TAG, "Destroying libmpv after idle grace period")
          PlaybackSession.destroy()
        }
      }
    }
  }

  private fun scheduleFastThumbnailWarmupOnce() {
    if (!fastThumbnailsStarted.compareAndSet(false, true)) return
    applicationScope.launch(Dispatchers.Default) {
      try {
        delay(THUMBNAIL_WARMUP_DELAY_MS)
        FastThumbnails.initialize(this@App)
      } catch (cancellation: CancellationException) {
        fastThumbnailsStarted.set(false)
        throw cancellation
      } catch (error: Exception) {
        fastThumbnailsStarted.set(false)
        Log.w(TAG, "Deferred FastThumbnails initialization failed", error)
      }
    }
  }

  private fun scheduleMetadataMaintenanceOnce() {
    if (!metadataMaintenanceStarted.compareAndSet(false, true)) return
    applicationScope.launch(Dispatchers.IO) {
      try {
        delay(POST_START_MAINTENANCE_DELAY_MS)
        val metadataCache: VideoMetadataCacheRepository = getKoin().get()
        metadataCache.performMaintenance()
      } catch (cancellation: CancellationException) {
        metadataMaintenanceStarted.set(false)
        throw cancellation
      } catch (error: Exception) {
        metadataMaintenanceStarted.set(false)
        Log.w(TAG, "Deferred metadata maintenance failed", error)
      }
    }
  }

  /** Starts saved-share auto-connect in process scope so Activity recreation cannot cancel it. */
  internal fun autoConnectNetworksOnce() {
    if (!networkAutoConnectStarted.compareAndSet(false, true)) return

    applicationScope.launch {
      try {
        delay(500)
        val repository = getKoin().get<NetworkRepository>()
        repository.getAutoConnectConnections().forEach { connection ->
          Log.d(TAG, "Auto-connecting to network share: ${connection.name}")
          repository
            .connect(connection)
            .onFailure { error ->
              Log.e(TAG, "Auto-connect failed for ${connection.name}: ${error.message}")
            }
        }
      } catch (cancellation: CancellationException) {
        networkAutoConnectStarted.set(false)
        throw cancellation
      } catch (error: Exception) {
        networkAutoConnectStarted.set(false)
        Log.e(TAG, "Failed to auto-connect saved network shares", error)
      }
    }
  }

  /**
   * Resolves [org.koin.core.Koin] from the global context. Safe to call only
   * after [startKoin] has completed (which it has, synchronously, at the top
   * of [onCreate]).
   */
  private fun getKoin() = GlobalContext.get()
}
