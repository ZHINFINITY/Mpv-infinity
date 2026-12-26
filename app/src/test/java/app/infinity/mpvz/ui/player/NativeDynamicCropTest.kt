package app.infinity.mpvz.ui.player

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class NativeDynamicCropTest {
  private val detector = LetterboxDetector()
  private fun frame(isLit: (Int, Int) -> Boolean) = IntArray(80 * 256) { i ->
    if (isLit(i % 80, i / 80)) 0xff807050.toInt() else 0xff000000.toInt()
  }

  private val tracker = LetterboxTracker()
  private fun observe(frame: IntArray): Float {
    tracker.observe(detector.measure(frame))
    return tracker.scale(2400, 1440)
  }
  private val wide = frame { _, y -> y in 55..200 }
  private val mid = frame { _, y -> y in 32..223 }
  private val full = frame { _, _ -> true }
  private val wideScale = 2400f / 1440

  @Test fun mpvFitUsesDisplayAspectAndOnlySamplesThePicture() {
    assertEquals(576, fittedVideoWidth(960, 432, 4.0 / 3))
    // PAL 720x576 stored at 5:4, displayed with SAR 16:15.
    assertEquals(576, fittedVideoWidth(960, 432, (720.0 / 576) * (16.0 / 15)))
    assertEquals(768, fittedVideoWidth(960, 432, 16.0 / 9))
    assertEquals(960, fittedVideoWidth(960, 432, 2.4))
    assertEquals(432, fittedVideoWidth(432, 960, 4.0 / 3))
    assertEquals(0, fittedVideoWidth(960, 432, Double.NaN))
    assertEquals(0, fittedVideoWidth(0, 0, 1.0))
    val width = fittedVideoWidth(960, 432, 4.0 / 3)
    repeat(4) { observe(mid) }
    assertEquals(768f, width * tracker.scale(960, width), 0.01f)
    repeat(4) { observe(wide) }
    assertEquals(960f, width * tracker.scale(960, width), 0.01f)
    assertEquals(1f, tracker.scale(432, 432), 0f)
  }

  @Test fun lowerCaptionCanBePresentFromTheVeryFirstFrame() {
    val caption = frame { x, y -> y in 55..200 || (y in 218..226 && x in 24..55) }
    assertEquals(detector.measure(wide), detector.measure(caption))
    repeat(3) { observe(caption) }
    assertEquals(wideScale, tracker.scale(2400, 1440), 0f)
    assertNull(detector.measure(frame { _, y -> y in 55..231 }))
    assertNull(detector.measure(frame { _, y -> y in 55..200 || y in 218..226 }))
    assertNull(detector.measure(frame { x, y -> y in 218..226 && x in 24..55 }))
  }

  private val src by lazy {
    val root = generateSequence(File(requireNotNull(System.getProperty("user.dir")))) { it.parentFile }
      .first { File(it, "app/src/main/java/app/infinity/mpvz").isDirectory }
    File(root, "app/src/main/java/app/infinity/mpvz/ui/player")
  }

  @Test fun nativeCanOpenAspectControlsEvenWhenMpvOwnsGeometry() {
    val button = File(src, "controls/PlayerControlsShared.kt").readText()
      .substringAfter("PlayerButton.ASPECT_RATIO ->").substringBefore("ControlsButton(")
    assertTrue(button.contains("!viewModel.isNativeEngineActive()"))
    val sheets = File(src, "controls/PlayerSheets.kt").readText()
    val guard = sheets.substringBefore("MpvConfigOwnedSheet(onDismissRequest)")
    assertTrue(guard.contains("Sheets.AspectRatios -> if (nativeActive) null"))
    assertTrue(guard.substringAfter("sheetShown == Sheets.AspectRatios && !nativeActive", "")
      .substringBefore("} else").contains("currentMpvConfigOverrideOptions()"))
    assertTrue(sheets.contains("dynamicAllowed = nativeActive || MpvConfigControlledFeatures.DYNAMIC_CROP.none(configOwnedOptions::contains)"))
  }

  @Test fun staleCopySchedulesAnotherReadBeforeProcessingAnyEvidence() {
    val finish = File(src, "SurfaceCropController.kt").readText()
      .substringAfter("fun finish(").substringBefore("tracker.observe(")
    val stale = finish.substringAfter("pending = false", "").substringAfter("epoch != sampleEpoch", "")
      .substringBefore("} else")
    assertTrue(stale.substringAfter("reads.reset()", "").contains("sample()"))
  }

  @Test fun coalescedClockUpdatesAtHighSpeedDoNotInterruptConfirmation() {
    assertFalse(cropClockJump(0.8, 200, 4.0, paused = false))
    assertFalse(cropClockJump(1.0, 1000, null, paused = false))
    assertTrue(cropClockJump(4.0, 200, 4.0, paused = false))
    assertTrue(cropClockJump(1.0, 5000, 4.0, paused = true))
    assertTrue(cropClockJump(-2.0, 20, 1.0, paused = false))
  }

  @Test fun aLongPauseCannotMaskASeekOnTheFirstResumedFrame() {
    val clock = CropPlaybackClock()
    assertFalse(clock.advanced(10.0, 100, 1.0))
    clock.onPauseChanged(true, 200)
    clock.onPauseChanged(false, 60_000)
    assertTrue(clock.advanced(15.0, 60_020, 1.0))
    clock.onPauseChanged(true, 60_030)
    assertTrue(clock.advanced(20.0, 90_000, 1.0))
    clock.onPauseChanged(false, 120_000)
    assertFalse(clock.advanced(20.8, 120_200, 4.0))
  }

  @Test fun pausedReadsStopAfterConfirmationOrABoundedNumberOfMisses() {
    val confirmation = CropConfirmation()
    confirmation.reset()
    // The first copy belongs to the previous frame. Two new copies cannot lock 32 yet.
    for (inset in listOf(0, 32, 32)) assertTrue(confirmation.needsAnother(inset))
    assertFalse(confirmation.needsAnother(32))
    assertFalse(confirmation.needsAnother(null))
    confirmation.reset()
    for (inset in listOf(32, 32, null, 32, 32)) assertTrue(confirmation.needsAnother(inset))
    assertFalse(confirmation.needsAnother(32))
    confirmation.reset()
    repeat(8) { assertTrue(confirmation.needsAnother(it % 2 * 32)) }
    assertFalse(confirmation.needsAnother(null))
  }

  @Test fun cropDoesNotRunBeforeTheActiveLoadIsReady() {
    val video = PlaybackSessionState(
      phase = PlaybackPhase.READY, generation = 7L, activeGeneration = 7L,
      currentItem = PlaybackItem("video", "content://movie"),
    )
    assertTrue(video.readyForCrop)
    assertTrue(video.copy(phase = PlaybackPhase.BACKGROUND).readyForCrop)
    assertFalse(video.copy(phase = PlaybackPhase.LOADING).readyForCrop)
    assertFalse(video.copy(phase = PlaybackPhase.ERROR).readyForCrop)
    assertFalse(video.copy(activeGeneration = 6L).readyForCrop)
    assertFalse(video.copy(currentItem = null).readyForCrop)
  }

  @Test fun failedReadRetriesOnceUnlessZoomOrAnotherReadIntervenes() {
    var now = 100L
    var zoom = 0f
    var retries = 0
    var queued: Pair<Long, () -> Unit>? = null
    lateinit var reads: CropReadSchedule
    reads = CropReadSchedule(
      eligible = { zoom == 0f },
      postAt = { deadline, action -> queued = deadline to action },
      retry = {
        assertTrue(reads.ready(now))
        retries++
        reads.started(now)
        reads.failed(now, allowRetry = false)
      },
    )
    fun failAndAdvance(beforeRetry: () -> Unit) {
      reads.reset()
      reads.started(now)
      reads.failed(now, allowRetry = true)
      val (deadline, action) = checkNotNull(queued)
      queued = null
      assertEquals(now + 64L, deadline)
      assertFalse(reads.ready(deadline - 1))
      now = deadline
      beforeRetry()
      action()
      assertNull(queued)
    }
    failAndAdvance {}
    assertEquals(1, retries)
    failAndAdvance { reads.reset() } // seek or detach
    failAndAdvance { reads.started(now) }
    failAndAdvance { zoom = 1f }
    assertFalse(reads.ready(now))
    assertEquals(1, retries)
    zoom = 0f
    assertTrue(reads.ready(now))
  }

  @Test fun optionalCropFallsBackOnTheSameFrameOnlyForIsolatedErrors() {
    fun draw(errors: List<Int>, throws: Boolean = false): Pair<Int, String> {
      val results = errors.iterator()
      var calls = ""
      val status = drawWithCropFallback(
        enabled = true,
        readError = { results.next() },
        drawCrop = {
          calls += "crop "
          if (throws) error("compile failed")
        },
        disableCrop = { _, _ -> calls += "disable " },
        drawFrame = { calls += "fit " },
      )
      return status to calls.trim()
    }
    val invalid = android.opengl.GLES20.GL_INVALID_OPERATION
    val oom = android.opengl.GLES20.GL_OUT_OF_MEMORY
    assertEquals(0 to "crop", draw(listOf(0, 0)))
    assertEquals(0 to "crop disable fit", draw(listOf(0, invalid, 0, 0)))
    assertEquals(0 to "crop disable fit", draw(listOf(0, 0, 0, 0), throws = true))
    assertEquals(invalid to "", draw(listOf(invalid)))
    assertEquals(oom to "crop", draw(listOf(0, oom)))
    assertEquals(oom to "crop disable", draw(listOf(0, invalid, oom)))
    assertEquals(invalid to "crop disable fit", draw(listOf(0, invalid, 0, invalid)))
  }

  @Test fun mpvFramingNeverTurnsOffProportionalRendering() {
    val vm = File(src, "PlayerViewModel.kt").readText()
    val sync = vm.substringAfter("private fun syncDynamicCrop()").substringBefore("fun setAutoCropBlackBars(")
    assertFalse(vm.contains("""setPropertyBoolean("keepaspect", false)"""))
    assertTrue(sync.contains("""setPropertyBoolean("keepaspect", true)"""))
    assertFalse(sync.contains("glsl-shaders"))
    assertTrue(sync.contains("setMpvAspectPanscanIfChanged(0.0)"))
    assertTrue(sync.contains("setMpvAspectOverrideIfChanged(null)"))
    val layout = File(src, "StretchAwarePlayerLayout.kt").readText()
    val guards = layout.substringBefore("PlaybackSession.setPropertyDouble(")
    assertTrue(guards.contains("playerPreferences.dynamicCrop.get() &&"))
    assertTrue(guards.contains("!MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.DYNAMIC_CROP)"))
    assertTrue(guards.contains("MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.VIDEO_ASPECT)"))
    val activity = File(src, "PlayerActivity.kt").readText()
    assertTrue(activity.contains("binding.player.scaleX = scale"))
    assertTrue(activity.contains("binding.player.scaleY = scale"))
    assertTrue(activity.contains("mpvFraming || AmbientRendererPolicy.usesFrameCapturedAmbient"))
  }

  @Test fun mpvCropPanUsesScreenPixelsForTheClampAndTheMpvOffset() {
    val (w, h) = VideoZoomPanMath.renderedVideoDimensions(
      2400f, 1080f, VideoAspect.Stretch, 2.0, sourceAspect = 4.0 / 3, cropScale = 1.25f,
    )
    assertEquals(1800f, w, 0.01f)
    assertEquals(1350f, h, 0.01f)
    val (x, y) = VideoZoomPanMath.clampPan(100f, 999f, 1f, 2400f, 1080f, w, h)
    assertEquals(810f, y, 0.01f)
    val offset = VideoZoomPanMath.screenPanToMpvNormalized(x, 1f, w)
    assertEquals(100.0, offset * 1440 * 2 * 1.25, 0.001)
  }

  @Test fun disablingMpvCropRefreshesPanAfterRestoringOrSelectingAspect() {
    val vm = File(src, "PlayerViewModel.kt").readText()
    fun checkRefresh(method: String, geometry: String) {
      val body = vm.substringAfter("fun $method(").substringBefore("\n  }")
      assertTrue(method, body.contains(geometry))
      assertTrue(method, body.substringAfter(geometry).contains("refreshRetainedMpvPan()"))
    }
    checkRefresh("setDynamicCrop", "restoreVideoAspect(")
    checkRefresh("changeVideoAspect", "_currentAspectRatio.value = -1.0")
    checkRefresh("setCustomAspectRatio", "setMpvAspectOverrideIfChanged(")
    val refresh = vm.substringAfter("private fun refreshRetainedMpvPan()").substringBefore("\n  }")
    assertTrue(refresh.contains("applyMpvNormalizedPan(_videoPanX.value, _videoPanY.value, _videoZoom.value)"))
  }

  @Test fun firstLockNeedsEvidenceThenKeepsTheWholeWidth() {
    val original = wide.clone()
    assertEquals(1f, observe(full), 0f)
    repeat(2) { assertEquals(1f, observe(wide), 0f) }
    assertEquals(wideScale, observe(wide), 0f)
    assertEquals(256f / 146, tracker.scale(3000, 1440), 0f)
    assertEquals(1f, tracker.scale(1080, 1080), 0f)
    assertEquals(wideScale, tracker.scale(2400, 1440), 0f)
    assertArrayEquals(original, wide)
  }

  @Test fun knownFormatsSwitchOnFirstDecisiveFrameWithoutIntermediateZoom() {
    repeat(4) { observe(mid) }
    assertEquals(4f / 3, tracker.scale(2400, 1440), 0f)
    repeat(4) { observe(wide) }
    assertEquals(1f, observe(full), 0f)
    observe(full)
    assertEquals(4f / 3, observe(mid), 0f)
    observe(mid)
    assertEquals(wideScale, observe(wide), 0f)
    observe(wide)
    assertEquals(1f, observe(full), 0f)
  }

  // The upper edge is lit mainly on the right, the lower one has only
  // scattered dim objects. Equally spaced probes can miss the highlights.
  private fun dimScene(inset: Int) = IntArray(80 * 256) { i ->
    val x = i % 80
    val y = i / 80
    val level = when {
      y < inset || y >= 256 - inset -> 0
      y < inset + 12 -> if (x in 43..69) 50 else 2
      y >= 244 - inset -> if (x in 2..4 || x in 37..40 || x in 67..68) 13 else 0
      x < 16 || x >= 66 -> if (y % 3 == 0) 48 else 15
      else -> 1
    }
    0xff000000.toInt() or (0x10101 * level)
  }

  @Test fun directNativeFindsDimBoundariesWithoutChangingMpvMeasurement() {
    for (inset in listOf(8, 10, 13, 14, 26, 32, 54, 66)) {
      val pixels = dimScene(inset)
      assertNull(detector.measure(pixels))
      assertEquals(inset, detector.measureDirect(pixels)?.inset)
      assertNull(detector.measure(pixels))
    }
    assertEquals(detector.measure(wide), detector.measureDirect(wide))
    assertNull(detector.measureDirect(dimScene(6)))
  }

  private fun dimSideLights(inset: Int) = IntArray(80 * 256) { i ->
    val x = i % 80
    val y = i / 80
    val lit = y in inset until 256 - inset && (x < 12 || x >= 68)
    val level = if (!lit) 0 else if (y % 3 == 0) 48 else 15
    0xff000000.toInt() or (0x10101 * level)
  }

  @Test fun directNativeDoesNotLearnDimSideLightsAsBars() {
    for (inset in listOf(8, 13, 26)) {
      val sideLights = dimSideLights(inset)
      val direct = LetterboxTracker(directNative = true)
      val ambiguous = detector.measureDirect(sideLights)
      repeat(6) { direct.observe(ambiguous) }
      assertEquals("inset=$inset", 1f, direct.scale(2400, 1440), 0f)
      val bars = detector.measureDirect(dimScene(inset))
      repeat(3) { direct.observe(bars) }
      assertEquals(256f / (256 - 2 * inset), direct.scale(2400, 1440), 0f)
      repeat(6) { direct.observe(ambiguous) }
      assertEquals(256f / (256 - 2 * inset), direct.scale(2400, 1440), 0f)
    }
  }

  @Test fun directNativeRejectsBrightSideLightsEvenWhenStandardEvidenceIsStrong() {
    val sideLights = frame { x, y -> y in 26..229 && (x < 20 || x >= 60) }
    val standard = LetterboxDetector.Evidence(26, strong = true)
    assertEquals(standard, detector.measure(sideLights))
    val direct = LetterboxTracker(directNative = true)
    repeat(3) { direct.observe(detector.measureDirect(sideLights)) }
    assertEquals(1f, direct.scale(2400, 1440), 0f)
    assertNull(detector.measureDirect(sideLights))
    assertEquals(standard, detector.measure(sideLights))
  }

  @Test fun directNativeAcceptsMiddleDetailAtEitherBoundaryAlone() {
    for (boundary in listOf(26..35, 220..229)) {
      val bright = frame { x, y ->
        y in 26..229 && (x < 20 || x >= 60 || (y in boundary && x in 35..39))
      }
      assertEquals(LetterboxDetector.Evidence(26, strong = true), detector.measureDirect(bright))

      val dim = dimSideLights(26)
      for (y in boundary) dim.fill(0xff0f0f0f.toInt(), y * 80 + 35, y * 80 + 40)
      assertNull(detector.measure(dim))
      assertEquals(LetterboxDetector.Evidence(26, strong = false), detector.measureDirect(dim))
    }
  }

  @Test fun directNativeReopensOnFirstDimFullFrameAndRecallsDimBars() {
    val direct = LetterboxTracker(directNative = true)
    val bars = checkNotNull(detector.measureDirect(dimScene(26)))
    fun zoom() = direct.scale(2400, 1440)
    repeat(2) {
      direct.observe(bars)
      assertEquals(1f, zoom(), 0f)
    }
    direct.observe(bars)
    val cropped = zoom()
    assertEquals(256f / 204, cropped, 0f)
    val open = detector.measureDirect(dimFullFrame())
    assertEquals(LetterboxDetector.Evidence(0, strong = false, clearEdges = true), open)
    direct.observe(open)
    assertEquals(1f, zoom(), 0f)
    direct.observe(open) // Settle the one-frame reversal guard.
    direct.observe(bars)
    assertEquals(cropped, zoom(), 0f)
    direct.reset()
    direct.observe(bars)
    assertEquals(1f, zoom(), 0f)
  }

  @Test fun clearEdgesCanRevealAnUnfamiliarRatioWithoutAnImmediateReversal() {
    val direct = LetterboxTracker(directNative = true)
    val scope = detector.measureDirect(wide)
    repeat(3) { direct.observe(scope) }
    val reveal = LetterboxDetector.Evidence(32, strong = false, clearEdges = true)
    direct.observe(reveal)
    repeat(20) {
      assertEquals(4f / 3, direct.scale(2400, 1440), 0f)
      direct.observe(scope)
      assertEquals(4f / 3, direct.scale(2400, 1440), 0f)
      direct.observe(reveal)
    }
  }

  @Test fun failedCopiesDoNotAgeTheDirectReversalGuard() {
    val direct = LetterboxTracker(directNative = true)
    val bars = detector.measureDirect(dimScene(26))
    repeat(3) { direct.observe(bars) }
    direct.observe(detector.measureDirect(full))
    repeat(5) { direct.observe(null, failed = true) }
    direct.observe(bars)
    assertEquals(1f, direct.scale(2400, 1440), 0f)
    repeat(3) { direct.observe(null) }
    assertEquals(1f, direct.scale(2400, 1440), 0f)
    direct.observe(bars)
    assertEquals(256f / 204, direct.scale(2400, 1440), 0f)
  }

  private fun dimFullFrame() = IntArray(80 * 256) { i ->
    val x = i % 80
    val y = i / 80
    val level = if (y < 13 || y >= 243) {
      if (x < 12 || x in 47..68) 15 else 2
    } else if (x < 15 || x > 63) 48 else 1
    0xff000000.toInt() or (0x10101 * level)
  }

  @Test fun directNativeRequiresDetailAtBothEdgesToOpenADimScene() {
    val dim = dimFullFrame()
    assertNull(detector.measure(dim))
    assertEquals(0, detector.measureDirect(dim)?.inset)
    dim.fill(0xff000000.toInt(), 243 * 80)
    assertNull(detector.measureDirect(dim))
  }

  @Test fun missingDataCancelsOnlyPendingChanges() {
    repeat(2) { observe(wide) }
    tracker.observe(null)
    assertEquals(1f, observe(wide), 0f)
    repeat(3) { observe(wide) }
    repeat(60) { tracker.observe(null) }
    assertEquals(wideScale, tracker.scale(2400, 1440), 0f)
    tracker.reset()
    assertEquals(1f, observe(wide), 0f)
  }

  @Test fun alternatingEvidenceAndEdgeNoiseCannotKeepToggling() {
    repeat(4) { observe(mid) }
    for (edge in listOf(31, 32, 34, 30, 33)) {
      assertEquals(4f / 3, observe(frame { _, y -> y in edge until 256 - edge }), 0f)
    }
    val scales = List(60) { observe(if (it % 2 == 0) full else mid) }
    assertEquals(1, scales.distinct().size)
    repeat(3) { observe(mid) }
    assertEquals(4f / 3, tracker.scale(2400, 1440), 0f)
  }

  @Test fun weakEvidenceRequiresConfirmationAndCannotSpanSeek() {
    repeat(4) { observe(wide) }
    val weak = LetterboxDetector.Evidence(0, false)
    tracker.observe(weak)
    tracker.interrupt()
    tracker.observe(weak)
    assertEquals(wideScale, tracker.scale(2400, 1440), 0f)
    tracker.observe(weak)
    assertEquals(1f, tracker.scale(2400, 1440), 0f)
  }

  @Test fun errorProneWideSceneNeverPumps() {
    val black = frame { _, _ -> false }
    val liftedBlack = IntArray(80 * 256) { 0xff101010.toInt() }
    val subtitles = frame { x, y -> y in 55..200 || (y in 212..217 && x in 12..64) }
    val logo = frame { x, y -> y in 55..200 || (y in 7..14 && x in 3..16) }
    val title = frame { x, y -> y in 104..152 && x in 20..60 }
    val stars = frame { x, y -> (x * 7129 + y * 173) % 97 == 1 }
    repeat(4) { observe(wide) }
    repeat(20) {
      for (f in listOf(wide, black, wide, liftedBlack, title, logo, stars, subtitles)) {
        assertEquals(wideScale, observe(f), 0f)
      }
    }
    assertEquals(1f, observe(full), 0f)
  }

  @Test fun ambiguousBordersNeverZoom() {
    val cases = listOf(
      frame { _, _ -> false },
      frame { x, y -> x in 20..60 && y in 55..200 },
      frame { x, y -> x in 25..55 && y in 50..205 && y % 15 < 5 },
      frame { x, y -> (x * 7129 + y * 173) % 97 == 1 },
      frame { _, y -> y in 10..215 },
      frame { _, y -> y in 55..59 || y in 196..200 },
    )
    for (sample in cases) {
      assertNull(detector.measure(sample))
      assertNull(detector.measureDirect(sample))
    }
  }

  @Test fun dolbyIdentifiedEvenWithHevcMimeOrMissingTransfer() {
    assertTrue(Media3FlowFormatPolicy.isDolbyVision("video/dolby-vision", ""))
    for (codec in listOf("dvhe.05.06", "DVH1.08.06", "dvav.01", "dva1", "dav1.10")) {
      assertTrue(Media3FlowFormatPolicy.isDolbyVision("video/hevc", codec))
    }
    assertFalse(Media3FlowFormatPolicy.isDolbyVision("video/hevc", "hvc1.2.4"))
  }

  @Test fun pausedFlowRedrawWaitsForTheReplacementSurface() {
    val sink = File(src, "Media3FlowVideoSink.kt").readText()
    val onReady = sink.substringAfter("private fun createWindowSurfaceOnPresentationThread()")
      .substringBefore("private fun destroyWindowSurface(").substringAfter("presentationSurfaceReady = true", "")
    assertTrue(onReady.contains("requestRedraw(outputSurfaceGeneration.get())"))
    val redraw = sink.substringAfter("private fun requestRedraw(").substringBefore("override fun flush(")
    assertTrue(redraw.substringBefore("drawSourceFrame(").contains("pausedSurface != outputSurfaceGeneration.get()"))
  }

  @Test fun togglingCropLeavesTheDecoderAndVideoFiltersAlone() {
    val engine = File(src, "NativeMedia3Engine.kt").readText()
    val toggle = engine.substringAfter("fun setDynamicCrop(").substringBefore("fun setVideoAspect(")
    assertFalse(toggle.contains("setVideoEffects("))
    assertFalse(toggle.contains("applyVideoFilters("))
    assertFalse(toggle.contains("setMediaItem("))
    assertFalse(toggle.contains("setVideoSurface("))
    assertFalse(toggle.contains("player.stop("))
    assertFalse(toggle.contains("player.prepare("))
    assertTrue(engine.contains("format.drmInitData == null"))
    assertTrue(engine.contains("canCrop && !inFlow"))
    val sink = File(src, "Media3FlowVideoSink.kt").readText()
    val selection = sink.substringAfter("internal fun supportsFormat(").substringBefore("\n    }")
    assertTrue(selection.contains("Media3FlowFormatPolicy.supportsSdrInterpolation("))
    assertFalse(selection.contains("dynamicCrop"))
  }
}
