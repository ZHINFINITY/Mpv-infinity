package app.infinity.mpvz.ui.player.controls.components

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeekbarGlassContractTest {
  private val root =
    generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
      .first { File(it, "app/src/main/java/app/infinity/mpvz").isDirectory }

  private fun source(path: String) = File(root, "app/src/main/java/app/infinity/mpvz/$path").readText()

  @Test
  fun timelineUsesGlassOnlyForTheRoundedVisualTrack() {
    val seekbar = source("ui/player/controls/components/Seekbar.kt")
    val track = seekbar.substringAfter("// Visual seekbar (smaller, centered) - always drawn on top of the wave")
      .substringBefore("val activeClip")
    assertTrue(track.contains(".height(32.dp)"))
    assertTrue(track.contains(".playerGlassPane(enabled = liquidGlassSurfaces && glassTrackEnabled, cornerRadius = 999.dp)"))
    assertTrue(seekbar.contains("val liquidGlassSurfaces by appearance.liquidGlassSurfaces.collectAsState()"))
    assertTrue(seekbar.contains("glassEnabled = glassTrackEnabled"))
    assertTrue(seekbar.contains("val glass = liquidGlassEnabled && glassEnabled"))

    val seeker = seekbar.substringAfter("Seeker(").substringBefore("\n    )")
    assertTrue("keep the existing enlarged touch target", seeker.contains(".height(touchAreaHeight)"))
    assertTrue("keep the visual Seeker transparent so only the rendered track changes", seeker.contains(".graphicsLayer(alpha = 0f)"))
    assertTrue(seeker.contains("onValueChange = { newPosition ->"))
    assertTrue(seeker.contains("onValueChangeFinished = {"))
  }

  @Test
  fun musicKeepsLegacySeekbarAndQueueItemsKeepTheirOwnDurations() {
    val audio = source("ui/player/controls/AudioPlayerControls.kt")
    val musicSeekbar = audio.substringAfter("val seekbarView = @Composable {")
      .substringBefore("val playbackControlsRow = @Composable {")
    assertTrue(musicSeekbar.contains("glassTrackEnabled = false"))

    val musicLibrary = source("ui/browser/music/MusicLibraryViewModel.kt")
    val playSong = musicLibrary.substringAfter("fun playSong(").substringBefore("fun playAllSongs(")
    val playAll = musicLibrary.substringAfter("fun playAllSongs(").substringBefore("fun createPlaylist(")
    assertTrue(playSong.contains("MusicPlaybackLauncher.playSongs"))
    assertTrue(playAll.contains("MusicPlaybackLauncher.playSongs"))
    val musicLauncher = source("ui/browser/music/MusicPlaybackLauncher.kt")
    assertTrue(musicLauncher.contains("playSongsOnSharedPlayer(context, songs, selectedIndex, launchSource)"))
    assertFalse(musicLauncher.contains("MusicPlayerActivity::class.java"))
    assertTrue(musicLauncher.contains("PreparedPlaybackLaunchStore.stage("))
    val musicQueue = source("ui/browser/music/MusicPlaybackSession.kt")
    assertTrue(musicQueue.contains("putLong(MUSIC_METADATA_DURATION_MS, durationMs)"))

    val appearance = source("preferences/AppearancePreferences.kt")
    assertTrue(appearance.contains("getBoolean(\"show_seekbar_outer_container\", false)"))
    val playerControls = source("ui/player/controls/PlayerControls.kt")
    assertTrue(playerControls.contains("val seekbarContainerEnabled = showSeekbarOuterContainer"))
    assertTrue(playerControls.contains("glassTrackEnabled = seekbarContainerEnabled"))
    assertTrue(playerControls.contains("if (seekbarContainerEnabled)"))
    assertTrue(playerControls.contains("val useLiquidGlassSeekbar = liquidGlassSurfaces && seekbarContainerEnabled"))
  }

  @Test
  fun scrubTargetsStayFiniteAndClampedAndFinishNotifiesPlayback() {
    assertEquals(0f, clampSeekbarPosition(-4f, 120f), 0f)
    assertEquals(37f, clampSeekbarPosition(37f, 120f), 0f)
    assertEquals(120f, clampSeekbarPosition(140f, 120f), 0f)
    assertEquals(0f, clampSeekbarPosition(Float.NaN, 120f), 0f)
    assertEquals(0f, clampSeekbarPosition(37f, Float.POSITIVE_INFINITY), 0f)

    val seekbar = source("ui/player/controls/components/Seekbar.kt")
    val change = seekbar.substringAfter("onValueChange = { newPosition ->").substringBefore("},\n      onValueChangeFinished")
    val finish = seekbar.substringAfter("onValueChangeFinished = {").substringBefore("},\n      modifier")
    assertTrue(change.contains("clampSeekbarPosition(newPosition, safeDuration)"))
    assertTrue(change.contains("onUserInteractionChange(true)"))
    assertTrue(change.contains("onValueChange(targetPosition)"))
    assertTrue(finish.contains("clampSeekbarPosition(latestInteractionPosition, safeDuration)"))
    assertTrue(finish.contains("onValueChangeFinished(targetPosition)"))
    assertTrue(finish.contains("onUserInteractionChange(false)"))
  }

  @Test
  fun volumeAndBrightnessOverlayIsABorderlessPillSizedBySeekbarStyle() {
    val tracks = source("ui/player/controls/components/VerticalSliders.kt")
    assertEquals(
      1,
      Regex("\\.playerGlassPane\\(enabled = liquidGlassSurfaces, cornerRadius = 999\\.dp, drawRim = false\\)").findAll(tracks).count(),
    )
    assertFalse(tracks.contains("playerGlassPane(enabled = liquidGlassSurfaces, cornerRadius = 999.dp)"))
    assertFalse(tracks.contains("glassRimLight"))
    assertTrue(tracks.contains("appearance.seekbarStyle.collectAsState()"))
    listOf("SeekbarStyle.Normal", "SeekbarStyle.Slim", "SeekbarStyle.Standard", "SeekbarStyle.Thick", "SeekbarStyle.Wavy")
      .forEach { assertTrue(it, tracks.contains(it)) }
  }

  @Test
  fun lockedControlsUseSmallLockButtonInsteadOfSlideToUnlock() {
    val lock = source("ui/player/controls/components/SlideToUnlock.kt")
    val controls = source("ui/player/controls/PlayerControls.kt")
    assertTrue(lock.contains("fun ControlsLockButton("))
    assertTrue(lock.contains("Icons.RoundedFilled.Lock"))
    assertFalse(lock.contains("detectHorizontalDragGestures"))
    assertTrue(controls.contains("ControlsLockButton("))
    assertFalse(controls.contains("SlideToUnlock("))
  }
}

class MediaBadgesResolutionTierTest {
  @Test
  fun letterboxedCodedHeightUsesTheWidthTier() {
    // mpv reports the cropped display height; 3840x1600 must still match a 4K badge.
    assertEquals(2160, standardResolutionTier(1600, 3840))
    assertEquals(1080, standardResolutionTier(800, 1920))
  }

  @Test
  fun standardHeightsKeepTheirTierAndPortraitFallbacksUseWidth() {
    assertEquals(2160, standardResolutionTier(2160, 3840))
    assertEquals(1080, standardResolutionTier(1080, 1920))
    assertEquals(576, standardResolutionTier(576, 1024))
    assertEquals(null, standardResolutionTier(null, null))
  }
}
