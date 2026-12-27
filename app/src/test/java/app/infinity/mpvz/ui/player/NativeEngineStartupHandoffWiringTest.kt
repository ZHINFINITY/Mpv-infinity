package app.infinity.mpvz.ui.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NativeEngineStartupHandoffWiringTest {
  private val activity: String by lazy {
    val root = File("src/main/java").takeIf { it.exists() } ?: File("app/src/main/java")
    File(root, "app/infinity/mpvz/ui/player/PlayerActivity.kt").readText()
  }

  private val engine: String by lazy {
    val root = File("src/main/java").takeIf { it.exists() } ?: File("app/src/main/java")
    File(root, "app/infinity/mpvz/ui/player/NativeMedia3Engine.kt").readText()
  }

  private fun assertInOrder(text: String, vararg needles: String) {
    var from = 0
    for (needle in needles) {
      val at = text.indexOf(needle, from)
      assertTrue("expected `$needle` after index $from", at >= 0)
      from = at + needle.length
    }
  }

  private fun nativeHandoff(): String {
    val engineChoice = activity.indexOf("val useNative = effectiveEngine ==")
    assertTrue("missing engine selection", engineChoice >= 0)
    val start = activity.indexOf("if (useNative) {", engineChoice)
    val end = activity.indexOf("} else if (mpvInitialized)", start)
    assertTrue("missing Native handoff block", start >= 0 && end > start)
    return activity.substring(start, end)
  }

  @Test
  fun mpvFrameRemainsVisibleUntilNativeFirstFrame() {
    val handoff = nativeHandoff()
    val firstFrameWait = handoff.indexOf("nativeFirstFrame.first { it }")
    assertTrue("Native first-frame wait missing", firstFrameWait >= 0)
    val beforeFirstFrame = handoff.substring(0, firstFrameWait)

    assertTrue(beforeFirstFrame.contains("prepareNativeVideoSurfaceForHandoff()"))
    assertFalse(beforeFirstFrame.contains("binding.player.visibility = View.GONE"))
    assertInOrder(
      handoff,
      "prepareNativeVideoSurfaceForHandoff()",
      "nativeEngine.play(",
      "nativeFirstFrame.first { it }",
      "setNativeVideoSurfaceVisible(true)",
      "binding.player.visibility = View.GONE",
    )

    val surfacePreparation = activity.substringAfter("private fun prepareNativeVideoSurfaceForHandoff()")
      .substringBefore("\n  }\n")
    assertTrue(surfacePreparation.contains("alpha = 0f"))
    assertTrue(surfacePreparation.contains("visibility = View.VISIBLE"))
    assertTrue(surfacePreparation.contains("showMpvSurfaceUnlessMusic()"))
  }

  @Test
  fun nativeEngineStaysLazyUntilNativePlaybackStarts() {
    val initialization = activity.substringAfter("private fun continuePlayerInitialization()")
    assertTrue(initialization.isNotEmpty())
    val synchronousStartup = initialization.substringBefore("    lifecycleScope.launch {")
    assertFalse(
      "MPV startup must not build Native Media3 eagerly",
      synchronousStartup.contains("configureNativeEngineIfNeeded("),
    )
    assertTrue(synchronousStartup.contains("startMpvCorePreparation()"))
    assertTrue(activity.contains("private val nativeEngine by lazy"))
    assertInOrder(
      nativeHandoff(),
      "configureNativeEngineIfNeeded(force = true)",
      "nativeEngine.play(",
    )
  }

  @Test
  fun nativeReadinessIsPublishedAfterLazyInitializationCompletes() {
    val initializer = activity.substringAfter("private val nativeEngine by lazy")
      .substringBefore("private var nativeEngineAttached")
    assertFalse(initializer.contains("nativeEngineConfigured = true"))
    assertFalse(initializer.contains("nativeEngineBuilt.value = true"))

    val configure = activity.substringAfter("private fun configureNativeEngineIfNeeded")
      .substringBefore("\n  override fun isNativePlaying()")
    assertInOrder(
      configure,
      "val engine = nativeEngine",
      "constructedNativeEngine = engine",
      "if (!nativeEngineAttached)",
      "engine.attach(binding.media3Player)",
      "nativeEngineAttached = true",
      "engine.setVideoFilterConfig(",
      "nativeEngineConfigured = true",
      "nativeEngineBuilt.value = true",
    )
  }

  @Test
  fun partiallyConfiguredNativeEngineRemainsReachableForCleanup() {
    assertTrue(
      activity.contains(
        "private fun nativeEngineForCleanup(): NativeMedia3Engine? =\n" +
          "    if (nativeEngineConfigured) nativeEngine else constructedNativeEngine",
      ),
    )

    val handoff = nativeHandoff()
    assertInOrder(
      handoff,
      "catch (error: Exception)",
      "nativeEngineForCleanup()?.stop()",
      "restoreMpvAfterFailedNativeHandoff(outgoingPositionMs, outgoingPlaying)",
    )

    val initialLoad = activity.substringAfter("if (canUseNative) {")
      .substringBefore("// If a web source cannot be resolved to a direct Media3 URL")
    assertTrue(initialLoad.contains("nativeEngineForCleanup()?.stop()"))

    val destroy = activity.substringAfter("override fun onDestroy()")
    assertInOrder(
      destroy,
      "val cleanupNativeEngine = nativeEngineForCleanup()",
      "cleanupNativeEngine?.onEnded = null",
      "cleanupNativeEngine?.onPlaybackError = null",
      "cleanupNativeEngine?.release()",
    )
  }

  @Test
  fun deferredNativeSetupUsesItsOwnTimingObject() {
    val configure = activity.substringAfter("private fun configureNativeEngineIfNeeded")
      .substringBefore("\n  override fun isNativePlaying()")
    assertTrue(
      configure.contains(
        "val nativeSetupTiming = startupPhaseTiming ?: StartupTiming(\"PlayerActivityNative\")",
      ),
    )
    assertTrue(configure.contains("nativeSetupTiming.mark(\"probe_known_audio_launch\")"))
    assertTrue(configure.contains("nativeSetupTiming.mark(\"nativeEngine_lazy_init\")"))
    assertTrue(configure.contains("nativeSetupTiming.mark(\"nativeEngine_attach\")"))
    assertTrue(configure.contains("nativeSetupTiming.mark(\"nativeEngine_video_filter_config\")"))
    assertFalse(configure.contains("startupPhaseTiming?.mark("))
  }

  @Test
  fun synchronousNativeSetupFailureRestoresMpvDuringHandoff() {
    val handoff = nativeHandoff()
    assertInOrder(
      handoff,
      "try {",
      "setNativeVideoSurfaceVisible(false)",
      "PlaybackSession.setPropertyBoolean(\"mute\", true)",
      "configureNativeEngineIfNeeded(force = true)",
      "nativeEngine.play(",
      "catch (cancelled: CancellationException)",
      "throw cancelled",
      "catch (error: Exception)",
      "nativeEngineForCleanup()?.stop()",
      "restoreMpvAfterFailedNativeHandoff(outgoingPositionMs, outgoingPlaying)",
      "engineHandoffJob = lifecycleScope.launch",
    )

    val restore = activity.substringAfter("private fun restoreMpvAfterFailedNativeHandoff(")
      .substringBefore("private fun restoreMpvSurfaceForVideo()")
    assertInOrder(
      restore,
      "activeEngineMode = PlaybackEngineMode.MPV",
      "viewModel.setNativeEngineActive(false)",
      "PlaybackSession.restoreRetainedNetworkStreamForMpv()",
      "PlaybackSession.setPropertyBoolean(\"mute\", false)",
      "PlaybackSession.setPropertyDouble(\"time-pos\"",
      "PlaybackSession.setPropertyBoolean(\"pause\"",
      "PlaybackSession.command(\"play\")",
      "MediaPlaybackService.setNativeRendererOwnership(false)",
      "setNativeVideoSurfaceVisible(false)",
      "showMpvSurfaceUnlessMusic()",
    )
  }

  @Test
  fun synchronousNativeSetupFailureFallsBackToMpvForDirectLoad() {
    val initialLoad = activity.substringAfter("if (canUseNative) {")
      .substringBefore("// If a web source cannot be resolved to a direct Media3 URL")
    assertInOrder(
      initialLoad,
      "val nativeStarted =",
      "try {",
      "configureNativeEngineIfNeeded(force = true)",
      "nativeEngine.clearPreviousSubtitleTracks()",
      "nativeEngine.play(",
      "catch (cancelled: CancellationException)",
      "throw cancelled",
      "catch (error: Exception)",
      "activeEngineMode = PlaybackEngineMode.MPV",
      "viewModel.setNativeEngineActive(false)",
      "viewModel.setAmbientLifecycleActive(false)",
      "setVideoAmbientPresentationActive(false)",
      "nativeEngineForCleanup()?.stop()",
      "MediaPlaybackService.setNativeRendererOwnership(false)",
      "setNativeVideoSurfaceVisible(false)",
      "showMpvSurfaceUnlessMusic()",
      "if (nativeStarted) return",
    )
    val directLoadCatch = initialLoad.substringAfter("catch (error: Exception) {")
      .substringBefore("if (nativeStarted) return")
    assertTrue(
      "direct Native setup failure must yield false after restoring MPV",
      directLoadCatch.contains("showMpvSurfaceUnlessMusic()\n            false"),
    )
  }

  @Test
  fun playerViewSkipsUnusedMedia3ControllerInflation() {
    val root = File("src/main").takeIf { it.exists() } ?: File("app/src/main")
    val layout = File(root, "res/layout/player_layout.xml").readText()
    val minimal = File(root, "res/layout/exo_player_view_minimal.xml").readText()
    val playerViewTag = layout.substringAfter("<androidx.media3.ui.PlayerView").substringBefore("/>")

    assertTrue(playerViewTag.isNotEmpty())
    assertTrue(playerViewTag.contains("app:player_layout_id=\"@layout/exo_player_view_minimal\""))
    assertTrue(playerViewTag.contains("app:use_controller=\"false\""))
    assertTrue(minimal.contains("android:id=\"@id/exo_content_frame\""))
    assertTrue(minimal.contains("android:id=\"@id/exo_subtitles\""))
    assertFalse(minimal.contains("exo_controller_placeholder"))
  }

  @Test
  fun oldSubtitleTracksAreClearedOffUiBeforeNativePlaybackStarts() {
    val clearStart = engine.indexOf("suspend fun clearPreviousSubtitleTracks()")
    val clearEnd = engine.indexOf("\n  }\n", clearStart)
    assertTrue("missing suspendable subtitle reset", clearStart >= 0 && clearEnd > clearStart)
    val clearMethod = engine.substring(clearStart, clearEnd)
    assertTrue(clearMethod.contains("withContext(Dispatchers.IO)"))
    assertTrue(clearMethod.contains("renderer.getTrackIds()"))

    val playStart = engine.indexOf("fun play(")
    val playEnd = engine.indexOf("\n  }\n", playStart)
    assertTrue(playStart >= 0 && playEnd > playStart)
    assertFalse("play() must not query the blocking renderer lock", engine.substring(playStart, playEnd).contains("getTrackIds()"))

    val handoff = nativeHandoff()
    assertInOrder(
      handoff,
      "configureNativeEngineIfNeeded(force = true)",
      "nativeEngine.clearPreviousSubtitleTracks()",
      "nativeEngine.play(",
    )
    val initialLoad = activity.substringAfter("if (canUseNative) {").substringBefore("return\n    }")
    assertInOrder(
      initialLoad,
      "configureNativeEngineIfNeeded(force = true)",
      "nativeEngine.clearPreviousSubtitleTracks()",
      "nativeEngine.play(",
    )
  }
}
