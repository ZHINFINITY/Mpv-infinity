/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerFollowupUiContractTest {
  private val root =
    generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
      .first { File(it, "app/src/main/java/app/infinity/mpvz").isDirectory }

  @Test
  fun timeNetworkPillStartsCompactAndPersistsUntilTheNextTap() {
    val preferences = read("app/src/main/java/app/infinity/mpvz/preferences/AppearancePreferences.kt")
    val controls = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/PlayerControlsShared.kt")
    val branch = controls.substringAfter("PlayerButton.TIME_NETWORK ->").substringBefore("PlayerButton.NONE ->")

    assertTrue(preferences.contains("getBoolean(\"time_network_pill_expanded\", false)"))
    assertTrue(branch.contains("targetState = timeNetworkPillExpanded && !compact"))
    assertTrue(branch.contains("timeNetworkPillExpanded.set(!appearancePreferences.timeNetworkPillExpanded.get())"))
    assertTrue(branch.contains("onClick = {"))
    assertTrue(branch.contains("toggleTimeNetworkPill()"))
    assertTrue(branch.contains("using(SizeTransform(clip = false))"))
    assertTrue(branch.contains(".widthIn(min = 176.dp)"))
    assertFalse(branch.contains("timeNetworkSlotWidth"))
    assertFalse(branch.contains("Modifier.width(slotWidth)"))
    assertTrue(branch.contains("onLongClick = toggleTimeAndNetwork"))
    assertFalse(branch.contains("resetFrameNavigationTimer"))
  }

  @Test
  fun targetFpsSheetKeepsItsPreferenceAndOptionsWithoutTheTimingParagraph() {
    val sheet = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/components/sheets/FrameInterpolationFpsSheet.kt")

    assertFalse(sheet.contains("interpolationApplyTimingNote"))
    assertTrue(sheet.contains("pref_decoder_mpvflow_target_fps_title"))
    assertTrue(sheet.contains("interpolation_feedback_saved_state"))
    assertTrue(sheet.contains("MPVFLOW_TARGET_FPS_OPTIONS.forEach"))
    assertTrue(sheet.contains("applyInterpolationPreferencesFromControls()"))
  }

  @Test
  fun timeNetworkButtonRemainsSelectableAndRendersInItsOrientationRegion() {
    val buttonEnum = read("app/src/main/java/app/infinity/mpvz/preferences/PlayerButton.kt")
    val editor = read("app/src/main/java/app/infinity/mpvz/ui/preferences/ControlLayoutEditorScreen.kt")
    val preferences = read("app/src/main/java/app/infinity/mpvz/preferences/AppearancePreferences.kt")
    val controls = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/PlayerControls.kt")
    val landscape = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/PlayerControlsLandscape.kt")
    val portrait = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/PlayerControlsPortrait.kt")
    val renderer = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/PlayerControlsShared.kt")

    assertTrue(buttonEnum.contains("TIME_NETWORK"))
    assertTrue(buttonEnum.contains("val allPlayerButtons ="))
    assertTrue(buttonEnum.contains("PlayerButton.values().filter"))
    assertTrue(editor.contains("allPlayerButtons"))
    assertTrue(editor.contains("selectedButtons = selectedButtons + button"))
    assertTrue(editor.contains("val serialized = selectedButtons.joinToString(\",\")"))
    assertTrue(editor.contains("prefToEdit.set(serialized)"))
    assertTrue(preferences.contains("PlayerButton.valueOf(name)"))
    assertTrue(controls.contains("parseButtons(topRightControlsPref, usedButtons)"))
    assertTrue(controls.contains("parseButtons(portraitBottomControlsPref, mutableSetOf())"))
    assertTrue(controls.contains("buttons = topRightButtons"))
    assertTrue(controls.contains("buttons = portraitBottomButtons"))
    assertTrue(controls.contains("visible = { visibility -> visibility.first && !isPortrait }"))
    assertTrue(controls.contains("controlVisibilityTransition.AnimatedVisibility("))
    assertTrue(landscape.contains("buttons.forEach { button ->") && landscape.contains("RenderPlayerButton("))
    assertTrue(portrait.contains("buttons.forEach { button ->") && portrait.contains("RenderPlayerButton("))
    assertTrue(renderer.contains("PlayerButton.TIME_NETWORK ->"))
  }

  @Test
  fun mpvSubtitleTapRunsOnIoAndSerializesNativePropertyMutations() {
    val playerViewModel = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerViewModel.kt")
    val toggle = playerViewModel.substringAfter("fun toggleSubtitle(id: Int) {")
      .substringBefore("fun isSubtitleSelected(id: Int): Boolean {")
    val launchIndex = toggle.indexOf("viewModelScope.launch(Dispatchers.IO)")
    val nativeReadIndex = toggle.indexOf("getTrackSelectionId(\"sid\")")

    assertTrue(launchIndex >= 0)
    assertTrue(toggle.contains("mpvSubtitleSelectionMutex.withLock"))
    assertTrue(nativeReadIndex > launchIndex)
    assertTrue(toggle.contains("PlaybackSession.isCurrentGeneration(generation)"))
  }

  @Test
  fun playerLayoutMovesTransportAndControlRowsTogetherAroundTheSeekbar() {
    val preferences = read("app/src/main/java/app/infinity/mpvz/preferences/AppearancePreferences.kt")
    val settings = read("app/src/main/java/app/infinity/mpvz/ui/preferences/PlayerControlsPreferencesScreen.kt")
    val search = read("app/src/main/java/app/infinity/mpvz/ui/preferences/SearchablePreference.kt")
    val fallbackSearch = read("app/src/main/java/app/infinity/mpvz/ui/preferences/SettingsSearchNavigation.kt")
    val controls = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/PlayerControls.kt")
    val landscape = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/PlayerControlsLandscape.kt")
    val settingsCard = read("app/src/main/java/app/infinity/mpvz/ui/preferences/CardPreferences.kt")
    val topRightPlacement =
      controls.substringAfter("constrainAs(topRightControls) {").substringBefore("},")
    val topRightButtons =
      landscape.substringAfter("fun TopRightPlayerControlsLandscape(").substringBefore("@Composable\nfun BottomRightPlayerControlsLandscape(")
    val customButtons =
      controls.substringAfter("constrainAs(customButtonsPortraitRef) {")
        .substringBefore("width = Dimension.fillToConstraints")
    val landscapeRight =
      controls.substringAfter("constrainAs(bottomRightControls) {")
        .substringBefore("}.onGloballyPositioned")
    val landscapeRightBelow =
      landscapeRight.substringAfter("} else if (playbackControlsPosition == PlaybackControlsPosition.BelowSeekbar) {")
        .substringBefore("} else {")
    val landscapeRightAbove =
      landscapeRight.substringAfter("} else if (playbackControlsPosition == PlaybackControlsPosition.BelowSeekbar) {")
        .substringAfter("} else {")
    val landscapeLeft =
      controls.substringAfter("constrainAs(bottomLeftControls) {").substringBefore("},")
    val landscapeLeftAbove = landscapeLeft.substringAfter("} else {")

    assertTrue(preferences.contains("portrait_playback_controls_position\", PlaybackControlsPosition.AboveSeekbar"))
    assertTrue(preferences.contains("Keep the legacy key so saved placement choices from older versions remain intact."))
    assertTrue(settings.contains("values = PlaybackControlsPosition.entries"))
    assertTrue(settings.contains("ui_playback_controls_position_summary"))
    assertTrue(settings.contains("PreferenceCard(contentVerticalPadding = 0.dp)"))
    assertTrue(settingsCard.contains("contentVerticalPadding: Dp = 8.dp"))
    assertTrue(settings.indexOf("pref_section_player_controls_appearance") < settings.lastIndexOf("ui_playback_controls_position"))
    assertTrue(settings.indexOf("ui_time_network_clock") < settings.lastIndexOf("ui_playback_controls_position"))
    assertTrue(!settings.contains("ui_portrait_playback_buttons"))
    assertTrue(search.contains("anchorItemIndex = 8,\n        SearchEntrySpec(\n          R.string.ui_playback_controls_position"))
    assertTrue(search.contains("anchorItemIndex = 5,\n        SearchEntrySpec(R.string.pref_section_seekbar_style"))
    assertTrue(search.contains("anchorItemIndex = 7,\n        SearchEntrySpec(R.string.ui_time_network_clock"))
    assertTrue(fallbackSearch.contains("titleRes = R.string.ui_playback_controls_position, itemIndex = 8"))
    assertTrue(fallbackSearch.contains("titleRes = R.string.pref_layout_top_right_controls, itemIndex = 1"))
    assertTrue(fallbackSearch.contains("titleRes = R.string.pref_layout_portrait_bottom_controls, itemIndex = 3"))
    assertTrue(fallbackSearch.contains("titleRes = R.string.pref_player_display_hide_player_control_time, itemIndex = 7"))
    assertTrue(preferences.contains("BelowSeekbar(\"Below seekbar\")"))
    assertTrue(customButtons.contains("if (showBufferingIndicator)"))
    assertTrue(customButtons.contains("bottom.linkTo(bufferingIndicator.top, spacing.medium)"))
    assertTrue(customButtons.contains("bottom.linkTo(playerPauseButton.top, spacing.medium)"))
    assertTrue(controls.contains("bottom.linkTo(bottomRightControls.top"))
    assertTrue(controls.contains("val portraitControlsAboveGroupTop ="))
    assertTrue(controls.contains("bottom.linkTo(seekbar.top"))
    assertTrue(controls.contains("createTopBarrier(*landscapeSideControlBandRefs.toTypedArray())"))
    assertTrue(controls.contains("bottom.linkTo(parent.bottom, spacing.large)"))
    assertTrue(controls.contains("createTopBarrier(*landscapeControlBandRefs.toTypedArray())"))
    assertTrue(controls.contains("bottom.linkTo(landscapeControlBandTop, spacing.medium)"))
    assertTrue(controls.contains("end.linkTo(playerPauseButton.start, spacing.small)"))
    assertTrue(controls.contains("start.linkTo(playerPauseButton.end, spacing.small)"))
    assertTrue(controls.contains("bottom.linkTo(seekbar.top, spacing.medium)"))
    assertTrue(landscapeRightBelow.contains("start.linkTo(playerPauseButton.end, spacing.small)"))
    assertTrue(landscapeRightBelow.contains("width = Dimension.fillToConstraints"))
    assertTrue(landscapeRightAbove.contains("start.linkTo(landscapeSideControlSplit, spacing.small)"))
    assertTrue(landscapeRightAbove.contains("end.linkTo(parent.end, spacing.large)"))
    assertTrue(landscapeRightAbove.contains("width = Dimension.fillToConstraints"))
    assertTrue(landscapeLeftAbove.contains("end.linkTo(landscapeSideControlSplit, spacing.small)"))
    assertTrue(landscapeLeftAbove.contains("width = Dimension.fillToConstraints"))
    assertTrue(topRightPlacement.contains("width = Dimension.preferredWrapContent"))
    assertFalse(topRightPlacement.contains("start.linkTo(parent.start"))
    assertTrue(controls.contains("end.linkTo(playerPauseButton.start, spacing.small)"))
    assertTrue(controls.contains("start.linkTo(playerPauseButton.end, spacing.small)"))
    assertTrue(controls.contains("width = Dimension.fillToConstraints"))
    assertTrue(controls.contains("Dimension.preferredWrapContent"))
    assertTrue(landscape.contains("buttons.forEach { button ->"))
    assertTrue(landscape.contains("RenderPlayerButton("))
    assertTrue(landscape.contains("private fun LandscapePlayerControlStrip("))
    assertTrue(landscape.contains("PlayerControlScrollStrip("))
    assertTrue(landscape.contains("showEdgeFades = true"))
    assertTrue(landscape.contains("reverseScrolling = reverseScrolling"))
    assertTrue(landscape.contains("if (scrollable)"))
    assertFalse(topRightButtons.contains("LandscapePlayerControlStrip"))
    assertTrue(controls.contains("scrollable = true"))
    assertTrue(controls.contains("landscapeSideControlSplit = createGuidelineFromStart(0.5f)"))
    assertFalse(landscape.contains("scrollable = playbackControlsPosition == PlaybackControlsPosition.BelowSeekbar"))
    assertFalse(landscape.contains("FlowRow("))
    assertTrue(landscape.contains("alignment = Alignment.End"))
    assertTrue(controls.contains("PlayerControlScrollStrip("))
    assertTrue(controls.contains("alignment = Alignment.Start"))
    assertTrue(controls.contains("alignment = Alignment.End"))
    assertTrue(controls.contains("reverseScrolling = true"))
    assertTrue(controls.contains("showEdgeFades = true"))
    assertFalse(controls.contains("horizontalScroll(customButtonScrollState"))
    assertTrue(landscape.contains("buttonSize = 45.dp"))
  }

  @Test
  fun videoStartupAutoHidesDuringBufferingOrFirstFrameWaitAndPublishesCustomButtonsBeforeScriptWork() {
    val controls = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/PlayerControls.kt")
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerViewModel.kt")
    val activity = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerActivity.kt")
    val autoHideEffect = controls.substringAfter("LaunchedEffect(\n    controlsShown,").substringBefore("\n  val videoOpenAnim")
    val setup =
      viewModel.substringAfter("private fun setupCustomButtons()")
        .substringBefore("private fun reloadCustomButtonsScript")
    val buttonPreflight =
      activity.substringAfter("private suspend fun issuePlaybackLoad(")
        .substringBefore("val (savedPlaybackState, radioMimeType, ytdlpReady)")
    val uiPublishIndex = setup.indexOf("_customButtons.value = parseCustomButtonUiStates(jsonString)")
    val backgroundSetupIndex = setup.indexOf("viewModelScope.launch(Dispatchers.IO)")

    assertTrue(autoHideEffect.contains("isWaitingForVideo,"))
    assertTrue(autoHideEffect.contains("showBufferingIndicator,"))
    assertTrue(autoHideEffect.contains("shouldAutoHideControls("))
    assertTrue(autoHideEffect.contains("bufferingOrWaiting = showBufferingIndicator || isWaitingForVideo"))
    assertTrue(controls.contains("controlsShown = controlsShown,"))
    assertFalse(controls.contains("controlsShown = controlsShown || showBufferingIndicator"))
    assertTrue(uiPublishIndex >= 0)
    assertTrue(backgroundSetupIndex > uiPublishIndex)
    assertTrue(buttonPreflight.contains("if (looksLikeWebSource && !item.isDefinitelyAudioOnly())"))
    assertTrue(buttonPreflight.contains("if (!requiresYtdlpForPreflight) ytdlpPreparationJob?.cancel()"))
  }

  @Test
  fun layoutSettingsShowCompactPreviewAndBufferingIndicatorStaysIndependentOfControls() {
    val settings = read("app/src/main/java/app/infinity/mpvz/ui/preferences/PlayerControlsPreferencesScreen.kt")
    val editor = read("app/src/main/java/app/infinity/mpvz/ui/preferences/ControlLayoutEditorScreen.kt")
    val preview = read("app/src/main/java/app/infinity/mpvz/ui/preferences/PlayerLayoutPreview.kt")
    val controls = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/PlayerControls.kt")

    assertTrue(editor.contains("PlayerLayoutPreview("))
    assertTrue(editor.contains("previewTopRightButtons"))
    assertTrue(editor.contains("previewBottomLeftButtons"))
    assertTrue(editor.contains("position = playbackControlsPosition"))
    assertTrue(preview.contains("stringResource(R.string.pref_layout_preview_player_label)"))
    assertTrue(preview.contains("BoxWithConstraints("))
    assertTrue(preview.contains("frameWidth = minOf(maxWidth, if (isPortraitPreview) 190.dp else 540.dp)"))
    assertTrue(preview.contains("val sceneWidth = (if (isPortraitPreview) shortScreenEdge else longScreenEdge).dp"))
    assertTrue(preview.contains("val sceneHeight = (if (isPortraitPreview) longScreenEdge else shortScreenEdge).dp"))
    assertTrue(preview.contains("frameHeight = frameWidth / (sceneWidth.value / sceneHeight.value)"))
    assertTrue(preview.contains("val frameScale = frameWidth.value / sceneWidth.value"))
    assertTrue(preview.contains("if (!isPortraitPreview)"))
    assertTrue(preview.contains("val iconTouchSize = 48.dp"))
    assertTrue(preview.contains("val skipVisualSize = PlayerControlsGeometry.PlaylistSkipButtonSize"))
    assertTrue(preview.contains("val playVisualSize = PlayerControlsGeometry.PlayPauseButtonSize"))
    assertTrue(preview.contains("Constraints.fixed(sceneWidth.roundToPx(), sceneHeight.roundToPx())"))
    assertTrue(preview.contains("transformOrigin = TransformOrigin(0f, 0f)"))
    assertTrue(preview.contains(".previewScrollHints(listState, reverseLayout = reverseScrolling)"))
    assertTrue(preview.contains("state.canScrollBackward"))
    assertTrue(preview.contains("state.canScrollForward"))
    assertTrue(preview.contains("PlaybackControlsPosition.AboveSeekbar"))
    assertTrue(preview.contains("PlaybackControlsPosition.BelowSeekbar"))
    assertFalse(preview.contains("Infinity layout"))
    assertFalse(preview.contains("cubicTo("))
    assertTrue(controls.contains("PlayerControlVisibilityPolicy.shouldShowBufferingIndicator("))
    assertTrue(controls.contains("PlayerControlVisibilityPolicy.areButtonsVisible("))
    assertTrue(controls.contains("PlayerControlVisibilityPolicy.shouldShowPlaybackControls("))
    assertTrue(controls.contains("bufferingIndicatorVisible = showBufferingIndicator"))
    assertTrue(controls.contains("targetState = areButtonsVisible to seekBarControlsVisible"))
    assertTrue(controls.contains("controlVisibilityTransition.AnimatedVisibility("))
    assertTrue(controls.contains("visible = { visibility -> visibility.second }"))
    assertTrue(controls.contains("visible = showBufferingIndicator"))
    assertFalse(controls.contains("controlsShown = controlsShown || showBufferingIndicator"))
    assertFalse(controls.contains("isNativeBuffering"))
  }

  @Test
  fun controlEditorPreviewTracksSectionsAndBelowSeekbarScrollsBothSides() {
    val editor = read("app/src/main/java/app/infinity/mpvz/ui/preferences/ControlLayoutEditorScreen.kt")
    val settings = read("app/src/main/java/app/infinity/mpvz/ui/preferences/PlayerControlsPreferencesScreen.kt")
    val controls = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/PlayerControls.kt")
    val landscape = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/PlayerControlsLandscape.kt")
    val portrait = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/PlayerControlsPortrait.kt")
    val preview = read("app/src/main/java/app/infinity/mpvz/ui/preferences/PlayerLayoutPreview.kt")

    assertTrue(editor.contains("PlayerLayoutPreview("))
    assertTrue(editor.contains("previewTopRightButtons"))
    assertTrue(editor.contains("activeRegion = region"))
    assertTrue(editor.contains("portraitBottomButtons = previewPortraitBottomButtons"))
    assertTrue(editor.contains("position = playbackControlsPosition"))
    assertFalse(settings.contains("PlayerLayoutPreview("))
    assertTrue(controls.contains("top.linkTo(parent.top)\n                  bottom.linkTo(parent.bottom)"))
    assertTrue(controls.contains("bottom.linkTo(portraitControlsAboveGroupTop, spacing.small)"))
    assertTrue(landscape.contains("PlayerControlScrollStrip("))
    assertTrue(landscape.contains("showEdgeFades = true"))
    assertTrue(landscape.contains("if (scrollable)"))
    assertFalse(landscape.contains("FlowRow("))
    assertTrue(portrait.contains("PlayerControlScrollStrip("))
    assertTrue(portrait.contains("showEdgeFades = true"))
    assertFalse(portrait.contains("FlowRow("))
    val strip = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/PlayerControlScrollStrip.kt")
    assertTrue(strip.contains("Modifier.horizontalScroll(scrollState, reverseScrolling = reverseScrolling).widthIn(min = maxWidth)"))
    assertTrue(strip.contains("modifier.fillMaxWidth().clipToBounds()"))
    assertTrue(preview.contains("AnimatedVisibility("))
    assertTrue(preview.contains("activeRegion == ControlRegion.PORTRAIT_BOTTOM"))
  }

  @Test
  fun browserVideoTilesAndPlayerPlaylistRemainAvailable() {
    val videoList = read("app/src/main/java/app/infinity/mpvz/ui/browser/videolist/VideoListScreen.kt")
    val playlists = read("app/src/main/java/app/infinity/mpvz/ui/browser/playlist/PlaylistScreen.kt")
    val playerSheets = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/PlayerSheets.kt")
    val playlistSheet = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/components/sheets/PlaylistSheet.kt")
    val activity = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerActivity.kt")
    val playlistPublisher =
      activity.substringAfter("private fun publishPlaylistToSession()")
        .substringBefore("private fun buildNetworkMediaIdentifier")
    val autoPlaylistLoader =
      activity.substringAfter("private suspend fun generatePlaylistFromFolderInternal(")
        .substringBefore("private fun isCurrentPlaylistM3U()")

    assertTrue(videoList.contains("LazyVerticalGrid("))
    assertTrue(videoList.contains("LazyColumn("))
    assertTrue(videoList.contains("VideoCard("))
    assertTrue(playlists.contains("LazyVerticalGrid("))
    assertTrue(playlists.contains("LazyColumn("))
    assertTrue(playlists.contains("PlaylistCard("))
    assertTrue(playerSheets.contains("Sheets.Playlist ->"))
    assertTrue(playerSheets.contains("PlaylistSheet("))
    assertTrue(playlistSheet.contains("fun PlaylistTrackListItem("))
    assertTrue(playlistSheet.contains("PlaylistThumbnail("))
    assertTrue(autoPlaylistLoader.contains("publishPlaylistToSession()"))
    assertTrue(playlistPublisher.contains("isExplicitQueue = true"))
  }

  @Test
  fun contentUriLaunchDefersProviderIoUntilPlaybackSessionLoad() {
    val activity = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerActivity.kt")
    val playableUri = activity.substringAfter("private fun getPlayableUri(intent: Intent): String? {")
      .substringBefore("override fun onConfigurationChanged(")
    val launchIdentity = activity.substringAfter("private fun getMediaIdentifier(")
      .substringBefore("private fun getLegacyMediaIdentifier(")
    val legacyIdentity = activity.substringAfter("private fun getLegacyMediaIdentifier(")
      .substringBefore("private fun loadNetworkPlaylistMetadata(")
    val playbackSession = read("app/src/main/java/app/infinity/mpvz/ui/player/PlaybackSession.kt")
    val contentUriResolver = playbackSession.substringAfter("private fun resolvePlayableUri(item: PlaybackItem): ResolvedPlayable {")
      .substringBefore("private fun releaseActiveNetworkStream()")
    val folderPlaylistLoader = activity.substringAfter("private fun generatePlaylistFromFolder(sourceIntent: Intent) {")
      .substringBefore("private suspend fun generatePlaylistFromFolderInternal(")
    val createPlaylistBranch = activity.substringAfter("// Only auto-generate playlist from folder")
      .substringBefore("// Extract fileName early")
    val newIntentPlaylistBranch = activity.substringAfter("// Auto-generate playlist from folder if playlist mode is enabled and no playlist_id")
      .substringBefore("// Extract the new fileName")
    val fileName = activity.substringAfter("private fun getFileName(intent: Intent): String {")
      .substringBefore("private fun extractFileNameFromUri(")

    assertTrue(playableUri.contains("sourceUri?.scheme.equals(\"content\", ignoreCase = true)"))
    assertTrue(playableUri.contains("return sourceUri.toString()"))
    assertTrue(playableUri.contains("intent.getStringExtra(\"local_media_path\")"))
    assertTrue(playableUri.contains("path.isNotBlank()"))
    assertFalse(playableUri.contains("File(path).canRead()"))
    assertTrue(playableUri.indexOf("if (sourceUri?.scheme.equals") < playableUri.indexOf("intent.getStringExtra(\"local_media_path\")"))
    assertFalse("The launch path must not open a one-shot content descriptor", playableUri.contains("openContentFd"))
    assertTrue("MPV must resolve provider URIs to a fresh path or fd off the Activity thread", contentUriResolver.contains(".openContentFd(context)"))
    assertTrue("A detached descriptor must be tracked until MPV consumes it", contentUriResolver.contains("ownedFd = ownedFd"))
    assertTrue("Raw queue paths must become playable file URIs before MPV load", contentUriResolver.contains("PlaybackUriPolicy.playableUriString(item.playableUri)"))
    assertTrue(activity.contains("playlist = queueItems.map { item -> PlaybackUriPolicy.playableUri(item.originalUri) }"))
    assertTrue(activity.contains("PlaybackUriPolicy.playableUriString(queueState.items[position].originalUri)"))
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerViewModel.kt")
    assertTrue(viewModel.contains("val uri = PlaybackUriPolicy.playableUri(item.originalUri)"))
    assertTrue(launchIdentity.contains("takeUnless { it.scheme.equals(\"content\", ignoreCase = true) }"))
    assertTrue(launchIdentity.indexOf("takeUnless") < launchIdentity.indexOf("resolveLocalPath(this)"))
    assertFalse("Content URI legacy identity must not query providers on the Activity thread", legacyIdentity.contains("resolveLocalPath(this)"))
    assertTrue(folderPlaylistLoader.contains("lifecycleScope.launch(Dispatchers.IO)"))
    assertTrue(folderPlaylistLoader.indexOf("parsePathFromIntent(sourceIntent)") > folderPlaylistLoader.indexOf("lifecycleScope.launch(Dispatchers.IO)"))
    assertTrue(activity.contains("generatePlaylistFromFolderInternal(path, sourceIntent, expectedGeneration)"))
    assertFalse(activity.contains("generatePlaylistFromFolderInternal(path)"))
    assertTrue(createPlaylistBranch.contains("generatePlaylistFromFolder(intent)"))
    assertFalse(createPlaylistBranch.contains("parsePathFromIntent(intent)"))
    assertTrue(newIntentPlaylistBranch.contains("generatePlaylistFromFolder(intent)"))
    assertFalse(newIntentPlaylistBranch.contains("parsePathFromIntent(intent)"))
    assertFalse("Document-provider title queries must not block Activity launch", fileName.contains("getDisplayNameFromUri"))
  }

  @Test
  fun remoteMkvProbeOverrideIsAttachedOnlyToTheCurrentLoadOptions() {
    val models = read("app/src/main/java/app/infinity/mpvz/ui/player/PlaybackModels.kt")
    val session = read("app/src/main/java/app/infinity/mpvz/ui/player/PlaybackSession.kt")
    val loadOptions = session.substringAfter("val loadOptions =").substringBefore("MPVLib.command(\"loadfile\"")

    assertTrue(models.contains("playableUri.startsWith(\"http://\", ignoreCase = true)"))
    assertTrue(models.contains("playableUri.startsWith(\"https://\", ignoreCase = true)"))
    assertTrue(loadOptions.contains("shouldSkipRemoteMkvDurationProbe(playableUri)"))
    assertTrue(loadOptions.contains("add(\"demuxer-mkv-probe-video-duration=no\")"))
  }

  @Test
  fun externalM3uPreflightDoesNotGatePlayerStartupOrDuplicateParsing() {
    val activity = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerActivity.kt")
    val startup = activity.substringAfter("if (shouldPreflightExternalM3u()) {")
      .substringBefore("private fun shouldPreflightExternalM3u")
    val startupPreflightBlock = startup.substringAfter("m3uPreflightJob = lifecycleScope.launch {")
      .substringBefore("\n      }")
    val dynamicLoad = activity.substringAfter("private suspend fun loadDynamicM3uPlaylist(")
      .substringBefore("private suspend fun")
    val newIntent = activity.substringAfter("override fun onNewIntent(intent: Intent)")
      .substringBefore("private fun handleNewIntent")
    val pendingNewIntent = newIntent.substringAfter("if (!playerInitializationComplete) {")
      .substringBefore("} else if (shouldPreflightExternalM3u(intent))")
    val newIntentPreflightBlock = pendingNewIntent.substringAfter("m3uPreflightJob = lifecycleScope.launch {")
      .substringBefore("\n        }")

    assertTrue(startup.contains("m3uPreflightJob = lifecycleScope.launch"))
    assertTrue(startup.contains("continuePlayerInitialization()"))
    assertTrue(startup.indexOf("continuePlayerInitialization()") > startup.indexOf("preflightExternalM3u(launchIntent, preflightGeneration)"))
    assertFalse(startupPreflightBlock.contains("continuePlayerInitialization()"))
    assertTrue(pendingNewIntent.contains("continuePlayerInitialization()"))
    assertFalse(newIntentPreflightBlock.contains("continuePlayerInitialization()"))
    assertTrue(dynamicLoad.contains("m3uPreflightJob?.join()"))
    assertTrue(dynamicLoad.contains("preflightM3uParse"))
    assertTrue(dynamicLoad.contains("it.generation == m3uPreflightGeneration && it.sourceKey == M3UParser.sourceCacheKey(uriString)"))
    assertTrue(dynamicLoad.contains("shouldRetryM3uPreflightFailure(cachedResult)"))
    assertTrue(activity.contains("message.startsWith(\"http error: 5\")"))
    assertTrue(activity.contains("M3UParseResult.Error(\"M3U preflight timed out\")"))
    assertTrue(activity.contains("if (generation != m3uPreflightGeneration) return"))
  }

  @Test
  fun initialMpvStartupMovesAssetAndCoreWorkOffMainWithoutChangingFlowSnapshotting() {
    val activity = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerActivity.kt")
    val mpvView = read("app/src/main/java/app/infinity/mpvz/ui/player/MPVView.kt")
    val session = read("app/src/main/java/app/infinity/mpvz/ui/player/PlaybackSession.kt")
    val initialization = activity.substringAfter("private fun continuePlayerInitialization()")
      .substringBefore("\n  private fun completePlayerCreation(")
    val assetPreparation = activity.substringAfter("private fun startMpvAssetPreparation()")
      .substringBefore("\n  /** Runs after owner handoff")
    val corePreparation = activity.substringAfter("private fun startMpvCorePreparation()")
      .substringBefore("\n  private suspend fun initializeMpvCoreWithOwnerGuard()")
    val playableUri = activity.substringAfter("private fun getPlayableUri(intent: Intent)")
      .substringBefore("\n  /**")
    val playerCompletion = activity.substringAfter("private fun completePlayerCreation(initError: String?)")
      .substringBefore("\n  private ")

    assertTrue(initialization.contains("playerInitializationStarted = true"))
    assertFalse(initialization.contains("playerInitializationComplete = true"))
    assertTrue(playerCompletion.contains("playerInitializationComplete = true"))
    assertTrue(initialization.contains("startMpvAssetPreparation()"))
    assertTrue(initialization.contains("releaseDetachedBackgroundPlaybackBeforeFreshLaunch()"))
    assertTrue(initialization.indexOf("releaseDetachedBackgroundPlaybackBeforeFreshLaunch()") < initialization.indexOf("startMpvCorePreparation()"))
    assertTrue(assetPreparation.contains("lifecycleScope.launch(Dispatchers.IO)"))
    assertTrue(corePreparation.contains("lifecycleScope.async(Dispatchers.IO)"))
    assertTrue(corePreparation.contains("mpvAssetPreparationJob?.join()"))
    assertTrue(corePreparation.contains("snapshotDisplayRefreshRateOnMain()"))
    assertTrue(activity.contains("initializePlayerWithRendererFallback(ownerIsActive)"))
    assertTrue(activity.contains("finishMPVSetup(initError)"))
    assertTrue(mpvView.contains("ownerIsActive = ownerIsActive"))
    assertTrue(mpvView.contains("decoderPreferences.mpvFlowFrameInterpolation.get()"))
    assertTrue(mpvView.contains("effectiveMpvFlowTargetFps("))
    assertTrue(session.contains("ensureOwnerActive()"))
    assertFalse(playableUri.contains("File(path).canRead()"))
    assertTrue(playableUri.indexOf("sourceUri?.scheme.equals(\"content\"") < playableUri.indexOf("local_media_path"))
  }

  @Test
  fun onlineVideoStartupOverlapsReadyChecksAndRevealsAllControls() {
    val activity = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerActivity.kt")
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerViewModel.kt")
    val ytdlp = read("app/src/main/java/app/infinity/mpvz/ui/player/ytdlp/YtdlpManager.kt")
    val geometry = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/PlayerControlsGeometry.kt")
    val shared = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/PlayerControlsShared.kt")
    val frameBranch = shared.substringAfter("PlayerButton.FRAME_NAVIGATION ->").substringBefore("PlayerButton.VIDEO_ZOOM ->")
    val timeNetworkBranch = shared.substringAfter("PlayerButton.TIME_NETWORK ->").substringBefore("PlayerButton.NONE ->")
    val prepare = ytdlp.substringAfter("suspend fun prepareForPlayback(").substringBefore("/** Resolves a web page")
    val resolve = ytdlp.substringAfter("suspend fun resolveDirectMediaUrl(").substringBefore("/** Unwraps common provider")
    val cancellableProcess =
      ytdlp.substringAfter("private suspend fun executePythonProcessCancellable(")
        .substringBefore("private fun runPythonProcess(")
    val playbackPreflight =
      activity.substringAfter("val (preflight, resolvedPageMediaUrl) =")
        .substringBefore("val (savedPlaybackState, radioMimeType, ytdlpReady) = preflight")
    val radioProbeGate = activity.substringAfter("val shouldProbeRadio =").substringBefore("// Extensionless Icecast")
    val radioProbeAwait = activity.substringAfter("val radioMimeType =").substringBefore("ensureCurrentMediaRequest(requestGeneration)")
    val loadStart =
      viewModel.substringAfter("fun onVideoLoadStarted()")
        .substringAfter("{")
        .substringBefore("fun onVideoLoadCompleted()")

    assertTrue(activity.contains("val savedPlaybackStateJob ="))
    assertTrue(activity.contains("val ytdlpPreparationJob ="))
    assertTrue(activity.contains("coroutineScope {"))
    assertTrue(activity.contains("async(Dispatchers.IO)"))
    assertTrue(playbackPreflight.indexOf("YtdlpManager.resolveDirectMediaUrl") < playbackPreflight.indexOf("savedPlaybackStateJob.await()"))
    assertTrue(playbackPreflight.contains("resolvedPageMediaUrlJob?.await()"))
    assertTrue(loadStart.trimStart().startsWith("showControls()"))
    assertTrue(prepare.indexOf("isPlaybackRuntimeReady(context)") < prepare.indexOf("prepareRuntimeAssets(context, onLog)"))
    assertTrue(prepare.contains("installYtdlpForPlayback(context, onLog)"))
    assertTrue(resolve.contains("timeoutMs = PLAYBACK_DIRECT_URL_RESOLVE_TIMEOUT_MS"))
    assertTrue(ytdlp.contains("PLAYBACK_DIRECT_URL_RESOLVE_TIMEOUT_MS = 8_000L"))
    val ytDlpExecution = resolve.indexOf("executePythonProcessCancellable(")
    val providerUrlFallback = resolve.indexOf("unwrapProviderMediaUrl(source, onLog)")
    assertTrue(ytDlpExecution >= 0)
    assertTrue(providerUrlFallback > ytDlpExecution)
    assertTrue(resolve.contains("return@withContext unwrapProviderMediaUrl(source, onLog)"))
    assertTrue(resolve.contains("?: unwrapProviderMediaUrl(source, onLog)"))
    assertTrue(cancellableProcess.contains("withTimeoutOrNull(timeoutMs)"))
    assertTrue(cancellableProcess.contains("yt-dlp process timed out after"))
    assertTrue(cancellableProcess.contains("runInterruptible { process.waitFor() }"))
    assertTrue(cancellableProcess.contains("process.destroyForcibly()"))
    assertTrue(ytdlp.contains("PLAYBACK_RUNTIME_INSTALL_TIMEOUT_MS = 90_000L"))
    assertTrue(radioProbeGate.contains("!streamVideoHint"))
    assertTrue(radioProbeAwait.contains("withTimeoutOrNull(RADIO_PROBE_BUDGET_MS)"))
    assertTrue(geometry.contains("PlaylistSkipButtonSize = 48.dp"))
    assertTrue(geometry.contains("PlayPauseButtonSize = 56.dp"))
    assertTrue(frameBranch.contains("targetState = isExpanded && !compact"))
    assertTrue(frameBranch.contains("using(SizeTransform(clip = false))"))
    assertTrue(frameBranch.contains("Modifier.height(buttonSize).playerGlassPane"))
    assertFalse(frameBranch.contains("slotWidth"))
    assertTrue(timeNetworkBranch.contains("targetState = timeNetworkPillExpanded && !compact"))
    assertTrue(timeNetworkBranch.contains("using(SizeTransform(clip = false))"))
    assertTrue(timeNetworkBranch.contains(".widthIn(min = 176.dp)"))
    assertFalse(timeNetworkBranch.contains("slotWidth"))
  }

  @Test
  fun sampledPlayerGlassDoesNotStackTheIndependentPageLensPass() {
    val glass = read("app/src/main/java/app/infinity/mpvz/ui/theme/LiquidGlassBackdrop.kt")

    assertTrue(glass.contains("backdrop == null && LocalLensGlassEnabled.current && LocalPageBackdrop.current != null"))
    assertTrue(glass.contains("val sampled = withContext(Dispatchers.Default)"))
    assertTrue(glass.contains("captureBuffers.sampleMutex.withLock"))
    assertTrue(glass.contains(".glassRimLight(shape = shape"))
    assertTrue(glass.contains("drawRoundRect(Brush.verticalGradient"))
  }

  @Test
  fun sheetsUseOneSampledGlassPaneAndLightweightTintedInsets() {
    val playlist = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/components/sheets/PlaylistSheet.kt")
    val more = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/components/sheets/MoreSheet.kt")
    val surface = read("app/src/main/java/app/infinity/mpvz/ui/theme/GlassSurface.kt")

    assertTrue(playlist.contains("glassInsetSurface("))
    assertFalse(playlist.contains(".playerGlassPane("))
    assertTrue(playlist.contains("hasPositionedPlaylistViewport"))
    assertTrue(playlist.contains("if (animate) lazyListState.animateScrollToItem(playingItemIndex)"))
    assertTrue(playlist.contains("else lazyListState.scrollToItem(playingItemIndex)"))
    assertTrue(more.contains("glassInsetSurface("))
    assertFalse(more.contains(".playerGlassPane("))
    assertTrue(surface.contains("fun Modifier.glassInsetSurface("))
  }

  @Test
  fun startupControlsWaitForTheRequestedLayoutAndUseTheCurrentLaunchTitle() {
    val activity = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerActivity.kt")
    val startupOrientation = activity.substringAfter("private fun applyInitialVideoOrientation(")
      .substringBefore("/** External players often provide a bare CDN URL")

    assertTrue(startupOrientation.contains("gateControlsUntilInitialOrientationSettles(targetLandscape)"))
    assertTrue(startupOrientation.contains("controls.visibility = View.GONE"))
    assertTrue(startupOrientation.contains("addOnLayoutChangeListener(listener)"))
    assertTrue(startupOrientation.contains("resources.configuration.orientation == expectedOrientation"))
    assertTrue(startupOrientation.contains("postOnAnimation"))
    assertTrue(activity.contains("startupControlsTargetLandscape?.let"))
    assertTrue(activity.contains("File(it).name.takeIf(String::isNotBlank)"))
    assertTrue(activity.indexOf("    setupPlayerControls()") > activity.indexOf("restorePreparedPlaybackQueue(intent)"))
  }

  @Test
  fun portraitControlsFallBackWhenCustomButtonRowIsAbsent() {
    val controls = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/PlayerControls.kt")

    assertTrue(controls.contains("if (showPortraitCustomButtons) customButtonsPortraitRef.top else bottomRightControls.top"))
    assertTrue(controls.contains("showPortraitCustomButtons -> bottom.linkTo(customButtonsPortraitRef.top, spacing.small)"))
    assertTrue(controls.contains("showBufferingIndicator -> bottom.linkTo(bufferingIndicator.top, spacing.small)"))
    assertTrue(controls.contains("areButtonsVisible -> bottom.linkTo(playerPauseButton.top, spacing.small)"))
    assertTrue(controls.contains("else -> bottom.linkTo(parent.bottom, spacing.medium)"))
    assertFalse(controls.contains("bottom.linkTo(customButtonsPortraitRef.top, spacing.small)\n                    } else {"))
  }

  @Test
  fun transportUsesAboveControlAnchorsAndPreservesBelowPlacement() {
    val preferences = read("app/src/main/java/app/infinity/mpvz/preferences/AppearancePreferences.kt")
    val controls = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/PlayerControls.kt")
    val transport = controls.substringAfter("Modifier.constrainAs(playerPauseButton) {")
      .substringBefore("\n              },")
    val aboveBranch = transport.substringAfterLast("} else {")

    assertTrue(preferences.contains("preferenceStore.getEnum(\"portrait_playback_controls_position\", PlaybackControlsPosition.AboveSeekbar)"))
    assertTrue(aboveBranch.contains("top.linkTo(parent.top)"))
    assertTrue(aboveBranch.contains("bottom.linkTo(parent.bottom)"))
    assertFalse(aboveBranch.contains("landscapeSideControlBandTop"))
    assertTrue(transport.contains("bottom.linkTo(portraitControlsAboveGroupTop, spacing.small)"))
    assertTrue(transport.contains("bottom.linkTo(bottomRightControls.top, spacing.small)"))
    assertTrue(transport.contains("bottom.linkTo(parent.bottom, spacing.large)"))
    assertTrue(controls.contains("TopLeftPlayerControlsLandscape("))
    assertTrue(controls.contains("mediaTitle = mediaTitle"))
    assertTrue(controls.contains("val hasPlaylistControls ="))
    assertTrue(controls.contains("playlistMode && (playlistItems.size > 1 || viewModel.getPlaylistTotalCount() > 1)"))
  }

  @Test
  fun secondaryAssStylingAvoidsUnsupportedSecondaryFontProperties() {
    val mpvView = read("app/src/main/java/app/infinity/mpvz/ui/player/MPVView.kt")
    val playerActivity = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerActivity.kt")
    val typographyCard = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/components/panels/SubtitleSettingsTypographyCard.kt")
    val miscellaneousCard = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/components/panels/SubtitleSettingsMiscellaneousCard.kt")
    val colorsCard = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/components/panels/SubtitleSettingsColorsCard.kt")
    val preferencesScreen = read("app/src/main/java/app/infinity/mpvz/ui/preferences/SubtitlesPreferencesScreen.kt")
    val configOverride = read("app/src/main/java/app/infinity/mpvz/preferences/MpvConfigOverride.kt")
    val subtitlePositioning = read("app/src/main/java/app/infinity/mpvz/ui/player/SubtitlePositioning.kt")
    val unsupportedSecondaryOptions = listOf(
      "secondary-sub-font",
      "secondary-sub-font-size",
      "secondary-sub-bold",
      "secondary-sub-italic",
      "secondary-sub-justify",
      "secondary-sub-color",
      "secondary-sub-back-color",
      "secondary-sub-border-color",
      "secondary-sub-shadow-color",
      "secondary-sub-border-size",
      "secondary-sub-outline-size",
      "secondary-sub-border-style",
      "secondary-sub-shadow-offset",
      "secondary-sub-scale-by-window",
      "secondary-sub-use-margins",
    )
    unsupportedSecondaryOptions.forEach { option ->
      assertTrue(!mpvView.contains("\"$option\""))
      assertTrue(!playerActivity.contains("\"$option\""))
      assertTrue(!typographyCard.contains("\"$option\""))
      assertTrue(!miscellaneousCard.contains("\"$option\""))
      assertTrue(!colorsCard.contains("\"$option\""))
      assertTrue(!preferencesScreen.contains("\"$option\""))
      assertTrue(!configOverride.contains("\"$option\""))
    }
    // One write per drag tick through the diff cache; writing the property here as well pushed the
    // same colour twice, which is the lag the colour sliders showed.
    assertTrue(colorsCard.contains("viewModel.applySubtitleStyleField(currentColorType.property, it.toColorHexString())"))
    assertFalse(colorsCard.contains("PlaybackSession.setSubtitleStyleProperty(currentColorType.property, hexColor)"))
    assertFalse(colorsCard.contains("property.replace(\"sub-\", \"secondary-sub-\")"))
    // The switch pins the primary lane at core init. The secondary lane is the read-along
    // translation, so it always takes the user's typography and never changes on a pick: a value
    // that changes is a hard subtitle reload, which is the stall on a two-lane selection.
    assertTrue(mpvView.contains("PlaybackSession.setOptionString(\"sub-ass-override\", assOverride)"))
    assertTrue(
      mpvView.contains(
        "PlaybackSession.setOptionString(\"secondary-sub-ass-override\", SECONDARY_SUBTITLE_ASS_OVERRIDE)",
      ),
    )
    assertTrue(subtitlePositioning.contains("const val SECONDARY_SUBTITLE_ASS_OVERRIDE: String = \"force\""))
    assertTrue(playerActivity.contains("overrideAssSubs = subtitlesPreferences.overrideAssSubs.get()"))
  }

  @Test
  fun hwPlusMapperLogsFrameAndVulkanFailureStagesWithoutChangingDecoderPolicy() {
    val mapper = read("app/src/main/cpp/mpvflow/mediacodec-vulkan/hwdec_aimagereader.c")
    val converter = read("app/src/main/cpp/mpvflow/mediacodec-vulkan/hwdec_aimagereader_vk_convert.c")

    assertTrue(mapper.contains("AIMAGE_TIMESTAMP"))
    assertTrue(mapper.contains("AIMAGE_MAP_INPUT"))
    assertTrue(mapper.contains("AIMAGE_MAP_RESULT"))
    assertTrue(converter.contains("HWPLUS_VK_MAP_FAIL stage=source-config"))
    assertTrue(converter.contains("HWPLUS_VK_MAP_FAIL stage=output-slot"))
    assertTrue(converter.contains("HWPLUS_VK_MAP_FAIL stage=frame-reference"))
    assertTrue(converter.contains("HWPLUS_VK_MAP_FAIL stage=record-conversion"))
    assertTrue(converter.contains("HWPLUS_VK_MAP_FAIL stage=submit-conversion"))
    assertTrue(converter.contains("acquire_sync_fd_enabled=%d"))
    assertTrue(converter.contains("release_sync_fd_enabled=%d"))
    assertTrue(converter.contains("HWPLUS_VK_MAP_SUCCESS"))
  }

  @Test
  fun moreSheetQualityChooserUsesTheExistingAnime4kQualityPreference() {
    val more = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/components/sheets/MoreSheet.kt")
    val sheets = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/PlayerSheets.kt")
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerViewModel.kt")
    val state = read("app/src/main/java/app/infinity/mpvz/ui/player/anime4k/Anime4KUiState.kt")
    val decoder = read("app/src/main/java/app/infinity/mpvz/ui/preferences/DecoderPreferencesScreen.kt")

    assertTrue(more.indexOf("items(Anime4KManager.Mode.entries") < more.indexOf("pref_anime4k_quality_title"))
    assertTrue(more.contains("items(Anime4KManager.Quality.entries"))
    assertTrue(more.contains("selectedQuality == quality"))
    assertTrue(more.contains("onAnime4KQualitySelected(quality)"))
    assertTrue(sheets.contains("onAnime4KQualitySelected = viewModel::selectAnime4KQuality"))
    assertTrue(viewModel.contains("decoderPreferences.anime4kQuality.changes()"))
    assertTrue(viewModel.contains("decoderPreferences.anime4kQuality.set(quality)"))
    val qualityHandler = viewModel.substringAfter("fun selectAnime4KQuality(").substringBefore("/**")
    assertTrue(qualityHandler.contains("selectAnime4KMode(currentMode)"))
    assertTrue(state.contains("selectedQuality: Anime4KManager.Quality"))
    assertTrue(decoder.contains("preferences.anime4kQuality.set(it)"))
  }

  @Test
  fun nativeLoadingCompletionPublishesFreshBufferingState() {
    val engine = read("app/src/main/java/app/infinity/mpvz/ui/player/NativeMedia3Engine.kt")
    val loadingCallback = engine.substringAfter("override fun onIsLoadingChanged(isLoading: Boolean) {")
      .substringBefore("override fun onMetadata(metadata: Metadata)")

    assertTrue(loadingCallback.contains("publishSnapshot()"))
  }

  @Test
  fun nativeSubtitleSizingDoesNotWaitOnRendererDimensionGetters() {
    val engine = read("app/src/main/java/app/infinity/mpvz/ui/player/NativeMedia3Engine.kt")
    val subtitleView = read("app/src/main/java/app/infinity/mpvz/ui/player/LibassSubtitleSurfaceView.java")
    val renderer = read("subtitle-libass/src/main/java/androidx/media3/subtitle/libass/LibassSubtitleRenderer.java")
    val overlay = read("subtitle-libass/src/main/java/androidx/media3/subtitle/libass/LibassSubtitleView.java")
    val sizing = engine.substringAfter("private fun ensureLibassRenderer(): LibassSubtitleRenderer?")
      .substringBefore("private fun configureSubtitleView()")

    assertTrue(sizing.contains("libassRendererSize != (width to height)"))
    assertTrue(sizing.contains("view.requestRendererSize(width, height)"))
    assertFalse(sizing.contains("it.setSize(width, height)"))
    assertTrue(subtitleView.contains("current.setSize(requestedSize.getWidth(), requestedSize.getHeight())"))
    assertFalse(sizing.contains("it.getWidth()"))
    assertFalse(sizing.contains("it.getHeight()"))
    assertTrue(renderer.contains("public synchronized RenderedFrameSnapshot renderFrame(long positionUs)"))
    assertTrue(overlay.contains("current.renderFrame(framePositionUs)"))
    assertFalse(overlay.contains("current.getWidth()"))
    assertFalse(overlay.contains("current.getHeight()"))
  }

  @Test
  fun subtitleStylingUsesLiveMpvOptionsAndKeepsTheOverlayHiddenForMpv() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerViewModel.kt")
    val positioning = read("app/src/main/java/app/infinity/mpvz/ui/player/SubtitlePositioning.kt")
    val layout = read("app/src/main/res/layout/player_layout.xml")
    val activity = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerActivity.kt")
    val refresh = viewModel.substringAfter("fun refreshAssStyleOverrides() {")
      .substringBefore("\n  private fun ")
    val live = positioning.substringAfter("fun toMpvOptions(")
      .substringBefore("\n/**")
    val overlay = layout.substringAfter("<app.infinity.mpvz.ui.player.LibassSubtitleSurfaceView")
      .substringBefore("/>")

    assertTrue(refresh.contains("applySubtitleLiveStyle("))
    assertTrue(refresh.contains("applySubtitleOverrides(subtitlesPreferences.overrideAssSubs.get())"))
    assertFalse(refresh.contains("sub-ass-style-overrides"))
    assertTrue(live.contains("\"sub-font\""))
    assertTrue(live.contains("\"sub-font-size\""))
    assertTrue(live.contains("\"sub-color\""))
    assertTrue(live.contains("\"sub-border-color\""))
    assertFalse(live.contains("sub-ass-style-overrides"))
    // The live writer must write every field: mpv keeps the last value it was given, so skipping
    // the untouched ones left a Reset track painted in the colours that had just been cleared.
    assertFalse(live.contains("isSet()"))
    assertTrue(overlay.contains("android:visibility=\"gone\""))
    assertTrue(activity.contains("if (!visible) nativeEngineOrNull()?.setSubtitlePresentationVisible(false)"))
  }

  @Test
  fun assOverrideSwitchGatesTheLibassForceStyleMask() {
    val positioning = read("app/src/main/java/app/infinity/mpvz/ui/player/SubtitlePositioning.kt")
    val activity = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerActivity.kt")
    val mask = positioning.substringAfter("fun subtitleStyleFieldMask(")
      .substringBefore("\n/**")
    val stylePush = activity.substringAfter("subtitlesPreferences.textColor.changes()")
      .substringBefore(".collect")

    // libass forces the style fields named by the mask; with the switch off none may be forced or
    // the app's colours repainted an ASS script whose own styling the user asked to keep.
    assertTrue(mask.contains("if (!preferences.overrideAssSubs.get()) return 0"))
    // Flipping the switch has to re-push the style, otherwise the overlay keeps the old mask until
    // some unrelated colour changes.
    assertTrue(stylePush.contains("subtitlesPreferences.overrideAssSubs.changes()"))
    // The typography collector must not repeat it: two setStyle calls per flip rebuilt the ASS
    // tracks twice, which is the lag the switch showed.
    assertFalse(
      activity.contains("subtitlesPreferences.italic.changes(),\n          subtitlesPreferences.overrideAssSubs.changes(),"),
    )
    // A slider step must write only the field it changed: eleven hard subtitle updates per tick
    // is what made the sliders and the picture lag behind.
    assertTrue(
      positioning.contains(
        "if (previous[option] != effective) PlaybackSession.setSubtitleStyleProperty(option, effective)",
      ),
    )
    assertTrue(read("app/src/main/java/app/infinity/mpvz/ui/player/MPVView.kt").contains("resetAppliedSubtitleLiveStyle()"))
  }

  @Test
  fun nativeFlipsReachTheVideoSurfaceAndTargetFpsUsesItsOwnIcon() {
    val engine = read("app/src/main/java/app/infinity/mpvz/ui/player/NativeMedia3Engine.kt")
    val activity = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerActivity.kt")
    val button = read("app/src/main/java/app/infinity/mpvz/preferences/PlayerButton.kt")
    val controls = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/components/FrameInterpolationControls.kt")
    val icons = read("app/src/main/java/app/infinity/mpvz/ui/icons/Icons.kt")

    assertTrue(engine.contains("attachedView?.videoSurfaceView?.apply"))
    assertTrue(engine.contains("scaleX = scale.x"))
    assertTrue(engine.contains("scaleY = scale.y"))
    assertTrue(activity.contains("viewModel.transformState"))
    assertTrue(activity.contains("this.scaleX = if (flips.isMirrored) -scale else scale"))
    assertTrue(activity.contains("this.scaleY = if (flips.isVerticalFlipped) -scale else scale"))
    assertTrue(button.contains("FRAME_INTERPOLATION_FPS(Icons.RoundedFilled.TargetFps)"))
    assertTrue(controls.contains("icon = Icons.RoundedFilled.TargetFps"))
    assertTrue(icons.contains("private val TargetFpsVector: ImageVector"))
  }

  @Test
  fun nativeFailureAndSearchPlaybackStateStayConnectedToTheirOwnUi() {
    val engine = read("app/src/main/java/app/infinity/mpvz/ui/player/NativeMedia3Engine.kt")
    val activity = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerActivity.kt")
    val fileSystemViewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/filesystem/FileSystemBrowserViewModel.kt")
    val fileSystemScreen = read("app/src/main/java/app/infinity/mpvz/ui/browser/filesystem/FileSystemBrowserScreen.kt")
    val mediaLibraryViewModel = read("app/src/main/java/app/infinity/mpvz/ui/browser/medialibrary/MediaLibraryViewModel.kt")
    val nativeErrorCallback = engine
      .substringAfter("override fun onPlayerError(eventTime: AnalyticsListener.EventTime, error: PlaybackException)")
      .substringBefore("override fun onVideoSizeChanged")

    assertTrue(engine.contains("hasError = player.playerError != null"))
    assertTrue(nativeErrorCallback.contains("publishPlaybackSnapshot()"))
    assertTrue(activity.contains("viewModel.onVideoLoadFailed()"))
    assertTrue(fileSystemViewModel.contains("updateSearchPlaybackState(items: List<FileSystemItem>)"))
    assertTrue(fileSystemScreen.contains("viewModel.updateSearchPlaybackState(searchResults)"))
    assertTrue(fileSystemScreen.contains("videoFilesWithPlayback = searchVideoFilesWithPlayback"))
    assertTrue(fileSystemScreen.contains("newVideoIds = searchNewVideoIds"))
    assertTrue(fileSystemViewModel.contains("setExplicitVideoWatchedOverride(getApplication(), video.path, watched)"))
    assertTrue(fileSystemViewModel.contains("val manualOverride = explicitVideoWatchedOverride(getApplication(), video.path)"))
    assertTrue(fileSystemViewModel.contains("explicitlyMarkedUnwatched = manualOverride == false"))
    assertTrue(fileSystemViewModel.contains("explicitlyMarkedWatched = manualOverride == true"))
    assertTrue(mediaLibraryViewModel.contains("setExplicitVideoWatchedOverride(getApplication(), video.path, watched)"))
    assertTrue(mediaLibraryViewModel.contains("MediaLibraryEvents.notifyChanged()"))
  }

  @Test
  fun completionClearsRecentHistoryAndPreferenceChangesRefreshBadges() {
    val persistence = read("app/src/main/java/app/infinity/mpvz/ui/player/PlaybackStatePersistence.kt")
    val activity = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerActivity.kt")
    val service = read("app/src/main/java/app/infinity/mpvz/ui/player/MediaPlaybackService.kt")
    val recentOps = read("app/src/main/java/app/infinity/mpvz/utils/history/RecentlyPlayedOps.kt")
    val videoList = read("app/src/main/java/app/infinity/mpvz/ui/browser/videolist/VideoListViewModel.kt")
    val fileSystem = read("app/src/main/java/app/infinity/mpvz/ui/browser/filesystem/FileSystemBrowserViewModel.kt")
    val mediaLibrary = read("app/src/main/java/app/infinity/mpvz/ui/browser/medialibrary/MediaLibraryViewModel.kt")
    val folders = read("app/src/main/java/app/infinity/mpvz/ui/browser/folderlist/FolderListViewModel.kt")

    assertTrue(persistence.contains("hasReachedWatchedThreshold("))
    assertTrue(persistence.contains("fun shouldRemoveRecentlyPlayedEntry("))
    assertTrue(persistence.contains("snapshot.positionIsKnown &&"))
    assertTrue(persistence.contains("!snapshot.isPositionRestorePending &&"))
    assertTrue(persistence.contains("recentlyPlayedUri"))
    assertTrue(activity.contains(".originalUri"))
    assertTrue(service.contains(".originalUri"))
    assertTrue(activity.contains("RecentlyPlayedOps.onVideoFinished(appContext, snapshot.recentlyPlayedUri.orEmpty())"))
    assertTrue(service.contains("RecentlyPlayedOps.onVideoFinished(applicationContext, capturedSnapshot.recentlyPlayedUri.orEmpty())"))
    assertTrue(recentOps.contains("fun resolveRecentlyPlayedFilePath(context: Context, uri: Uri)"))
    assertTrue(recentOps.contains("resolveRecentlyPlayedFilePath(context, Uri.parse(originalUri))"))
    assertTrue(videoList.contains("browserPreferences.watchedThreshold.changes()"))
    assertTrue(fileSystem.contains("browserPreferences.watchedThreshold.changes()"))
    assertTrue(mediaLibrary.contains("browserPreferences.watchedThreshold.changes()"))
    assertTrue(folders.contains("browserPreferences.watchedThreshold.changes()"))
    assertTrue(folders.contains("isVideoCountedAsNew("))
    assertTrue(folders.contains("explicitlyMarkedWatched = explicitlyWatched"))
  }

  @Test
  fun localLoadingIsNotForcedAsBufferingAndNativeFinishAndFlipsStayWired() {
    val controls = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/PlayerControls.kt")
    val activity = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerActivity.kt")
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerViewModel.kt")
    val nativeStallInputs = controls
      .substringAfter("PlayerControlVisibilityPolicy.isNativePlaybackStalled(")
      .substringBefore("),")
    val mpvForceInputs = controls.substringAfter("forceVisible =").substringBefore(")")
    val nativeEndHandler = activity
      .substringAfter("private fun handleNativePlaybackEnded()")
      .substringBefore("private fun handleNativePlaybackError")
    val transformObserver = activity
      .substringAfter("val scale = 2f.pow(zoom)")
      .substringBefore("if (canIssueMpvCommands())")

    assertTrue(nativeStallInputs.contains("isBuffering = nativeSnapshot.isBuffering"))
    assertTrue(nativeStallInputs.contains("isPlaying = nativeSnapshot.isPlaying"))
    assertTrue(nativeStallInputs.contains("isLoading = nativeSnapshot.isLoading"))
    assertTrue(nativeStallInputs.contains("isLocalSource = isLocalNativeSource"))
    assertTrue(nativeStallInputs.contains("hasRenderedFirstFrame = nativeSnapshot.hasRenderedFirstFrame"))
    assertTrue(mpvForceInputs.contains("isTorrentConnecting"))
    assertFalse(mpvForceInputs.contains("PlaybackPhase.LOADING"))
    assertTrue(nativeEndHandler.indexOf("saveVideoPlaybackState(fileName, immediate = true)") in 0 until nativeEndHandler.indexOf("when {"))
    assertTrue(transformObserver.contains("binding.player.scaleX = scale"))
    assertTrue(transformObserver.contains("binding.player.scaleY = scale"))
    assertFalse(transformObserver.contains("binding.player.scaleX = if (flips.isMirrored)"))
    assertTrue(transformObserver.contains("this.scaleX = if (flips.isMirrored) -scale else scale"))
    assertTrue(viewModel.contains("@mpvinfinity_hflip:hflip"))
    assertTrue(viewModel.contains("@mpvinfinity_vflip:vflip"))
  }

  @Test
  fun hwPlusFlipRequestsShowWarningBeforeMutatingEitherTransform() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerViewModel.kt")
    val horizontal = viewModel.substringAfter("fun toggleMirroring()").substringBefore("fun toggleVerticalFlip()")
    val vertical = viewModel.substringAfter("fun toggleVerticalFlip()").substringBefore("fun toggleHdrScreenOutput()")

    assertTrue(horizontal.indexOf("if (blockFlipForHwPlus()) return") in 0 until horizontal.indexOf("_transformState.update"))
    assertTrue(vertical.indexOf("if (blockFlipForHwPlus()) return") in 0 until vertical.indexOf("_transformState.update"))
    assertTrue(viewModel.contains("PlaybackSession.getPropertyString(\"hwdec-current\")"))
    assertTrue(viewModel.contains("R.string.player_flip_requires_hw_or_sw"))
  }

  @Test
  fun playbackSaveEventsRefreshTheFolderNewBadgeWithoutChangingItsThreshold() {
    val videoList = read("app/src/main/java/app/infinity/mpvz/ui/browser/videolist/VideoListViewModel.kt")
    val activity = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerActivity.kt")

    assertTrue(videoList.contains("PlaybackStateEvents.changes.collectLatest"))
    assertTrue(videoList.contains("updatePlaybackInfo(mediaIdentifier)"))
    assertTrue(videoList.contains("isOldAndUnplayed = shouldShowNewBadge(isWatched, isWithinNewLabelWindow)"))
    assertTrue(activity.contains("PlaybackStateEvents.notifyChanged(snapshot.mediaIdentifier)"))

  }

  @Test
  fun reviewedAsyncPlaybackPathsKeepTheirIdentityAndReadinessGuards() {
    val activity = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerActivity.kt")
    val fileNameResolver = activity.substringAfter("private suspend fun resolveExternalM3uFileName")
      .substringBefore("private suspend fun shouldExpandExternalM3u")
    val preflight = activity.substringAfter("private suspend fun preflightExternalM3u(")
      .substringBefore("private fun shouldRetryM3uPreflightFailure")
    assertTrue(fileNameResolver.contains("BoundedProviderIo.query("))
    assertTrue(fileNameResolver.contains("timeoutMs = M3UParser.PROVIDER_QUERY_TIMEOUT_MS"))
    assertTrue(fileNameResolver.contains("{ getDisplayNameFromUri(contentUri.normalizeScheme()) }"))
    assertTrue(activity.contains("withContext(Dispatchers.IO) { File(playableUri).isFile }"))
    assertTrue(preflight.contains("val resolvedFileName = resolveExternalM3uFileName"))
    assertTrue(preflight.contains("shouldExpandExternalM3u(sourceIntent, playableUri, resolvedFileName)"))
    assertTrue(activity.contains("val loadFileName ="))
    assertTrue(activity.contains("shouldExpandExternalM3u(sourceIntent, playableUri, loadFileName)"))
    assertTrue(activity.contains("expandM3uForRequest &&"))

    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerViewModel.kt")
    // mpv has no unload-script command: superseded clients are made inert by the instance-version
    // guard wrapped around every callback the generated Lua script registers.
    assertTrue(viewModel.contains("PlaybackSession.loadCustomButtonScript(file)"))
    assertTrue(!viewModel.contains("unloadCustomButtonScript"))
    assertTrue(viewModel.contains("'register_event', 'register_script_message', 'register_idle', 'observe_property'"))
    assertTrue(viewModel.contains("if not is_active_instance() then return end"))
    assertTrue(viewModel.contains("loadPublishedCustomButtonsScriptsNow(\"mpv_core_initialized\")"))
    // Custom button clicks are sent unconditionally (mpvRx parity): the ready gate must not
    // silently drop taps while a fresh script is still initializing.
    assertFalse(viewModel.contains("fun callCustomButton(id: String) {\n    if (!isCustomButtonHandlerReady(id)) return"))
    assertFalse(viewModel.contains("fun callCustomButtonLongPress(id: String) {\n    if (!isCustomButtonHandlerReady(id)) return"))
    assertTrue(viewModel.contains("PlaybackSession.command(\"script-message\", \"call_button_\$safeId\")"))
    assertTrue(viewModel.contains("PlaybackSession.command(\"script-message\", \"call_button_long_\$safeId\")"))
    // Generated button scripts live outside the staged scripts/ directory so asset
    // publishes cannot wipe them.
    assertFalse(viewModel.contains("val scriptsDir = File(appContext.filesDir, \"scripts\")"))
    assertTrue(viewModel.contains("val scriptsDir = File(appContext.filesDir, \"custom-button-scripts\")"))
    val sessionSource = read("app/src/main/java/app/infinity/mpvz/ui/player/PlaybackSession.kt")
    assertTrue(sessionSource.contains("MPVLib.commandNode(\"load-script\", file.absolutePath)?.get(\"client_id\")?.asInt()"))
    assertTrue(!sessionSource.contains("unload-script"))
    assertTrue(!sessionSource.contains("customButtonScriptClients"))

    val sink = read("app/src/main/java/app/infinity/mpvz/ui/player/Media3FlowVideoSink.kt")
    assertTrue(sink.contains("destroyPresentationSlotTarget(slot)"))
    assertTrue(sink.contains("scratch frame synthesis"))
    assertTrue(sink.contains("dispatchSynthesis(a, b, pair, targetPtsUs, outputImageHandle)"))

    val session = read("app/src/main/java/app/infinity/mpvz/ui/player/PlaybackSession.kt")
    val initStart = session.indexOf("fun initialize(")
    val initializedIndex = session.indexOf("initialized = true", initStart)
    val observerIndex = session.indexOf("MPVLib.addObserver(this)", initStart)
    assertTrue("Observer setup must happen before core initialization is published", initStart >= 0 && observerIndex > initStart && initializedIndex > observerIndex)
    val callback = session.substringAfter("private inline fun deliverNativeCallback").substringBefore("override fun eventProperty")
    assertTrue(callback.contains("!nativeCoreReady"))
    val capture = session.substringAfter("fun captureBackgroundVideoTrackSelection()")
      .substringBefore("/** Returns true when this call created the core")
    assertTrue(capture.contains("queue.value.currentItem"))
    assertTrue(capture.contains("getPropertyString"))
    assertTrue(capture.contains("normalized(source) == normalized(loadedPath)"))
    assertTrue(activity.contains("PlaybackSession.captureBackgroundVideoTrackSelection()"))
  }

  private fun read(path: String): String = File(root, path).readText()

  @Test
  fun zipQueueKeepsThePickedSourceInsteadOfTheStagedCacheCopy() {
    val zip = read("app/src/main/java/app/infinity/mpvz/domain/archive/ZipArchiveMedia.kt")

    // The staged copy is pruned, so a queued entry built from it becomes "ZIP source is
    // unavailable" and is reported deleted. Entries must carry the picked source.
    assertTrue(zip.contains("videoItem(context, requestedSource,"))
    assertFalse(zip.contains("videoItem(context, archiveSource,"))
    assertFalse(zip.contains("Uri.parse(playbackUri(archiveSource"))
  }

  @Test
  fun subtitlePositionSliderNeverRewritesTheAssOverride() {
    val card =
      read(
        "app/src/main/java/app/infinity/mpvz/ui/player/controls/components/panels/" +
          "SubtitleSettingsMiscellaneousCard.kt",
      )
    val slider = card.substringAfter("preferences.subPos.set(it)").substringBefore("} else {")

    // sub-ass-override is a hard subtitle reload; dragging the position slider must not hit it.
    assertTrue(slider.contains("applySubtitlePositions(it)"))
    assertFalse(slider.contains("applySubtitleLayout("))
  }

  @Test
  fun subtitleColourResetUsesTheDefaultInsteadOfRereadingMpv() {
    val card =
      read(
        "app/src/main/java/app/infinity/mpvz/ui/player/controls/components/panels/" +
          "SubtitleSettingsColorsCard.kt",
      )

    // Reset must paint the value it just wrote instead of reading the property back, which races
    // the style worker and repaints the pre-reset colour.
    assertTrue(card.contains("currentColor = resetColors(preferences, currentColorType)"))
  }

  @Test
  fun subtitleResetRefreshesTheLiveStyleInsteadOfTheAssOverrideString() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerViewModel.kt")
    val refresh = viewModel.substringAfter("fun refreshAssStyleOverrides() {")

    // Reset clears the preferences; the live writer pushes every field back to its default, and
    // the mode follows the switch itself — nothing re-asserts a script-level override string.
    assertTrue(refresh.contains("applySubtitleLiveStyle("))
    assertFalse(refresh.contains("applyAssStyleOverridesForDefaults("))
  }

  @Test
  fun subtitleMiscResetRefreshesTheAssOverrideState() {
    val card =
      read(
        "app/src/main/java/app/infinity/mpvz/ui/player/controls/components/panels/" +
          "SubtitleSettingsMiscellaneousCard.kt",
      )
    val reset = card.substringAfter("val defaultOverride = preferences.overrideAssSubs.deleteAndGet()")

    // The card writes the mode itself; without a refresh the viewmodel cache keeps the old mode.
    assertTrue(reset.contains("viewModel.refreshAssStyleOverrides()"))
  }

  @Test
  fun subtitleSlidersWriteOneFieldOnceAndZipFoldersShowDuration() {
    val positioning = read("app/src/main/java/app/infinity/mpvz/ui/player/SubtitlePositioning.kt")
    val colors = read(
      "app/src/main/java/app/infinity/mpvz/ui/player/controls/components/panels/SubtitleSettingsColorsCard.kt",
    )
    val typography = read(
      "app/src/main/java/app/infinity/mpvz/ui/player/controls/components/panels/SubtitleSettingsTypographyCard.kt",
    )
    val misc = read(
      "app/src/main/java/app/infinity/mpvz/ui/player/controls/components/panels/SubtitleSettingsMiscellaneousCard.kt",
    )
    val colorDrag = colors.substringAfter("onColorChange = {").substringBefore("},")
    val fieldWriter = positioning.substringAfter("fun applySubtitleLiveStyleField(").substringBefore("\n}\n")

    // A colour tick must write the property once and keep the diff cache in step; the old path
    // wrote it directly and then ran a full refresh, which pushed the same colour a second time.
    assertTrue(colorDrag.contains("viewModel.applySubtitleStyleField(currentColorType.property,"))
    assertFalse(colorDrag.contains("refreshAssStyleOverrides()"))
    assertTrue(fieldWriter.contains("appliedSubtitleLiveStyle = appliedSubtitleLiveStyle + (option to value)"))
    assertTrue(fieldWriter.contains("PlaybackSession.setSubtitleStyleProperty(option, value)"))
    // With the override off the field is dropped from the cache, so turning it on pushes the colour.
    assertTrue(fieldWriter.contains("appliedSubtitleLiveStyle = appliedSubtitleLiveStyle - option"))
    // Opening the card must not read an mpv property on the UI thread.
    assertFalse(colors.contains("mutableIntStateOf(getCurrentMPVColor("))
    assertTrue(colors.contains("withContext(Dispatchers.IO) { getCurrentMPVColor("))

    // Slider and switch handlers in the typography card go through the same single-field writer.
    val fontSizeTick = typography.substringAfter("preferences.fontSize.set(it)")
      .substringBefore("},")
    assertTrue(fontSizeTick.contains("applySubtitleStyleField(\"sub-font-size\", it)"))
    assertFalse(fontSizeTick.contains("refreshAssStyleOverrides()"))

    // The override switch used to re-push sub-pos (a hard subtitle reload) and read sub-pos from
    // mpv on the UI thread on its way to the one option it actually changes.
    val overrideSwitch = misc.substringAfter("preferences.overrideAssSubs.set(it)").substringBefore("},")
    assertFalse(overrideSwitch.contains("getPropertyInt(\"sub-pos\")"))
    assertTrue(overrideSwitch.contains("viewModel.refreshAssOverride()"))

    // Only write a hard subtitle option when the value actually changed.
    assertTrue(positioning.contains("if (appliedSubtitlePositions[option] == value) return"))

    // The switch alone decides the mode, and it is the only thing that writes it: the device log
    // shows each subtitle pick costing operationMs=2460 with Skipped 126 frames while the layout
    // path still wrote this hard option.
    // The switch alone decides the primary lane; the secondary lane carries a constant, so picking
    // a track changes nothing and mpv has no track to re-init. No write when the value is in effect.
    assertTrue(positioning.contains("fun subtitleAssOverrideValue(overrideAssSubs: Boolean): String ="))
    assertTrue(positioning.contains("if (overrideAssSubs) \"force\" else \"scale\""))
    assertTrue(positioning.contains("const val SECONDARY_SUBTITLE_ASS_OVERRIDE: String = \"force\""))
    assertTrue(positioning.contains("if (appliedPrimaryAssOverride != primary) {"))
    assertTrue(positioning.contains("PlaybackSession.setSubtitleOverrideProperty(\"sub-ass-override\", primary)"))
    assertTrue(positioning.contains("\"secondary-sub-ass-override\","))
    assertFalse(positioning.contains("noteSecondarySubtitleSelection"))
    assertFalse(read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerViewModel.kt")
      .contains("noteSecondarySubtitleSelection"))
    // Those properties do not exist in the shipped libmpv: writing them was a native error per
    // call, on the main thread, during picture transform updates. `secondary-sub-scale` does exist
    // and stays (strings on the AAR's libmpv.so export it).
    val activity = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerActivity.kt")
    assertFalse(activity.contains("secondary-sub-margin-x"))
    assertFalse(positioning.contains("secondary-sub-margin-x"))
    assertTrue(activity.contains("PlaybackSession.setPropertyFloat(\"secondary-sub-scale\""))
    assertTrue(positioning.contains("getPropertyFloatNow(\"secondary-sub-scale\")"))

    // A drag tick applies straight away: setSubtitleStyleProperty coalesces, so no worker task
    // per frame is queued behind the previous ones.
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerViewModel.kt")
    val styleField = viewModel.substringAfter("fun applySubtitleStyleField(").substringBefore("\n  }")
    assertFalse(styleField.contains("runOnSubtitleStyleWorker"))
    assertTrue(styleField.contains("applySubtitleLiveStyleField(option, value)"))

    // One native lock guards every mpv call, and a hard subtitle update holds it while mpv
    // re-decodes both tracks: UI paths must read without waiting and must not write from the frame
    // callback.
    assertTrue(positioning.contains("getPropertyFloatNow(\"sub-scale\")"))
    assertTrue(positioning.contains("getPropertyStringNow(subTextProperty)"))
    assertFalse(positioning.contains("getPropertyFloat(\"sub-scale\")"))
    assertFalse(positioning.contains("getPropertyString(\"sub-text\")"))
    assertTrue(activity.contains("// Every mpv write takes the native lock"))
    // The frame callback only queues; the writes live on the style worker, and a zoom sweep keeps
    // just the newest snapshot instead of replaying one task per frame.
    val transformObserver = activity.substringAfter("private fun setupVideoTransformObserver()")
      .substringBefore("private fun scheduleSubtitleTransform")
    assertFalse(transformObserver.contains("PlaybackSession.setProperty"))
    assertTrue(transformObserver.contains("scheduleSubtitleTransform(SubtitleTransformRequest(w, h, scale, panX, panY))"))
    val transformWriter = activity.substringAfter("private fun applySubtitleTransform(")
      .substringBefore("\n  }")
    assertTrue(transformWriter.contains("PlaybackSession.setPropertyFloat(\"sub-scale\", compensatedSubScale)"))

    // The switch has to move on the tap rather than on the DataStore round trip.
    val miscSwitch = misc.substringAfter("val overrideAssSubs by preferences.overrideAssSubs.collectAsState()")
      .substringBefore("title = {")
    assertTrue(miscSwitch.contains("pendingOverride ?: overrideAssSubs"))
    assertTrue(miscSwitch.contains("LaunchedEffect(overrideAssSubs) { pendingOverride = null }"))

    // ZIP folder entries carry duration and resolution from the probe cache, and a background pass
    // probes the rest, so the folder list is not left with blank durations.
    val zip = read("app/src/main/java/app/infinity/mpvz/domain/archive/ZipArchiveMedia.kt")
    val browser = read("app/src/main/java/app/infinity/mpvz/ui/browser/filesystem/FileSystemBrowserViewModel.kt")
    assertTrue(zip.contains("withMetadata: Boolean = false"))
    assertTrue(zip.contains("ZipEntryMediaMetadata.metadata(context, base)"))
    assertTrue(zip.contains("ZipEntryMediaMetadata.probeArchive("))
    assertTrue(browser.contains("loadZipEntryMetadata(path)"))
    assertTrue(browser.contains("withMetadata = true"))
  }

  @Test
  fun subtitleGesturesAndCardsNeverWaitForTheCoreLock() {
    val gestures = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/GestureHandler.kt")
    val positioning = read("app/src/main/java/app/infinity/mpvz/ui/player/SubtitlePositioning.kt")

    // Dragging a subtitle reads sub-pos and the lane scale. A hard subtitle update (the ASS
    // override toggle) holds the native lock while mpv re-decodes, so a blocking read there froze
    // the touch under the finger for the length of the reload.
    assertTrue(gestures.contains("PlaybackSession.getPropertyIntNow(\"sub-pos\")"))
    assertTrue(gestures.contains("PlaybackSession.getPropertyIntNow(\"secondary-sub-pos\")"))
    assertTrue(gestures.contains("PlaybackSession.getPropertyFloatNow(\"sub-scale\")"))
    assertTrue(gestures.contains("PlaybackSession.getPropertyFloatNow(\"secondary-sub-scale\")"))
    assertFalse(gestures.contains("getPropertyInt(\"sub-pos\")"))
    assertFalse(gestures.contains("getPropertyFloat(\"sub-scale\")"))

    // The settings card recomputes the automatic secondary position on every recomposition while
    // a slider moves, so the osd size comes from a lock-free read that falls back to the display.
    val automaticSecondary = positioning.substringAfter("fun calculateSecondarySubtitlePosition(")
      .substringBefore("\n}\n")
    assertTrue(automaticSecondary.contains("getPropertyIntNow(\"osd-width\")"))
    assertTrue(automaticSecondary.contains("getPropertyIntNow(\"osd-height\")"))
    assertFalse(automaticSecondary.contains("getPropertyInt(\"osd-width\")"))
    assertFalse(automaticSecondary.contains("getPropertyInt(\"osd-height\")"))

    // A refresh built from preferences must not put its snapshot on top of a slider tick that
    // landed while the worker was busy, and a tick during the build must not drop the rest of the
    // refresh (a Reset then wrote only the size): the refresh rebuilds from the preferences.
    assertTrue(positioning.contains("if (generation != subtitleStyleFieldGeneration) {"))
    assertTrue(positioning.contains("subtitleStyleFieldGeneration++"))

    // The hitbox keeps the last real runtime value: the stored preference is uncompensated, so a
    // lock-busy fallback moved the touch bounds of a stationary subtitle and started a zoomed
    // pinch from 1.0.
    assertTrue(positioning.contains("private fun runtimeSubScale(lane: SubtitleLane): Float"))
    assertTrue(positioning.contains("lastRuntimeSecondarySubScale = it"))
    assertTrue(positioning.contains("private fun runtimeMarginX(): Float"))
    assertTrue(positioning.contains("internal fun subtitleScaleForGesture(secondary: Boolean): Float"))
    assertTrue(gestures.contains("?: subtitleScaleForGesture(secondary = false)"))
    assertTrue(gestures.contains("?: subtitleScaleForGesture(secondary = true)"))

    // Tapping "enable override" is styling only, on the worker: it must not run a hard subtitle
    // update on the main thread with the stored (uncompensated) position.
    val colors = read("app/src/main/java/app/infinity/mpvz/ui/player/controls/components/panels/SubtitleSettingsColorsCard.kt")
    assertFalse(colors.contains("applySubtitleLayout("))
    assertTrue(colors.contains("viewModel.refreshAssStyleOverrides()"))
  }

  @Test
  fun coreInitPrimesTheHardSubtitleOptionsItJustPinned() {
    val mpvView = read("app/src/main/java/app/infinity/mpvz/ui/player/MPVView.kt")
    val positioning = read("app/src/main/java/app/infinity/mpvz/ui/player/SubtitlePositioning.kt")

    // Every hard subtitle option is pinned as an option at load, and each property write that repeats
    // one of them re-inits the subtitle track: the first style apply of a session pushed eleven style
    // fields, both positions and the override mode back as properties, and the previous cue stayed
    // composited on the frozen frame underneath the current one for the length of those reloads.
    val initTail = mpvView.substringAfter("PlaybackSession.setOptionString(\"secondary-sub-pos\"")
    assertTrue(initTail.contains("primeAppliedSubtitleOptions("))
    assertTrue(initTail.contains("style = subtitleLiveStyle(subtitlesPreferences).toMpvOptions(fontsDir)"))
    assertTrue(initTail.contains("primaryPosition = subPos"))
    assertTrue(initTail.contains("secondaryPosition = secondarySubPos"))
    assertTrue(initTail.contains("overrideValue = assOverride"))

    assertTrue(positioning.contains("fun primeAppliedSubtitleOptions("))
    assertTrue(positioning.contains("appliedSubtitleLiveStyle = style"))
    assertTrue(positioning.contains("\"sub-pos\" to primaryPosition"))
    assertTrue(positioning.contains("\"secondary-sub-pos\" to secondaryPosition"))
    assertTrue(positioning.contains("appliedPrimaryAssOverride = overrideValue"))
    // The primer must not stop the writer from pushing a field that really changed.
    assertTrue(
      positioning.contains(
        "if (previous[option] != effective) PlaybackSession.setSubtitleStyleProperty(option, effective)",
      ),
    )
  }

  @Test
  fun overrideSwitchWritesTheModeImmediatelyOnItsOwnThread() {
    val positioning = read("app/src/main/java/app/infinity/mpvz/ui/player/SubtitlePositioning.kt")
    val session = read("app/src/main/java/app/infinity/mpvz/ui/player/PlaybackSession.kt")
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerViewModel.kt")
    val mpvView = read("app/src/main/java/app/infinity/mpvz/ui/player/MPVView.kt")
    val misc = read(
      "app/src/main/java/app/infinity/mpvz/ui/player/controls/components/panels/SubtitleSettingsMiscellaneousCard.kt",
    )

    // The shared subtitle worker also carries slider ticks and style rebuilds; a mode change queued
    // behind one of those reached mpv seconds later, so the switch looked dead and the lane kept the
    // old mode. Both lanes are written on the override's own ordered thread.
    val apply = positioning.substringAfter("fun applySubtitleOverrides(").substringBefore("\n}\n")
    assertTrue(apply.contains("PlaybackSession.setSubtitleOverrideProperty(\"sub-ass-override\", primary)"))
    assertTrue(
      apply.contains(
        "PlaybackSession.setSubtitleOverrideProperty(\n      \"secondary-sub-ass-override\",\n      SECONDARY_SUBTITLE_ASS_OVERRIDE,",
      ),
    )
    assertFalse(apply.contains("runOnSubtitleStyleWorker"))
    assertFalse(apply.contains("setSubtitleStyleProperty"))
    // A lane already carrying its value is skipped, so the switch writes one property at most.
    assertTrue(apply.contains("if (appliedPrimaryAssOverride != primary) {"))
    assertTrue(apply.contains("if (appliedSecondaryAssOverride != SECONDARY_SUBTITLE_ASS_OVERRIDE) {"))

    val writer = session.substringAfter("fun setSubtitleOverrideProperty(").substringBefore("\n  }\n")
    assertTrue(writer.contains("MPVLib.setPropertyString(property, value)"))
    assertFalse(writer.contains("withCore(Unit)"))
    assertTrue(session.contains("Thread(runnable, \"mpvz-subtitle-override\")"))

    assertTrue(viewModel.contains("applySubtitleOverrides(enabled)"))
    // The `sub-text` observer runs on every cue, also with a single lane: it must answer from the
    // cached id, because reading `secondary-sid` from mpv takes the core lock and blocked the caller
    // for the length of any subtitle re-init in flight.
    val trackSelection = read("app/src/main/java/app/infinity/mpvz/ui/player/TrackSelectionUtils.kt")
    assertTrue(trackSelection.contains("@Volatile\nprivate var secondarySubtitleId: Int? = null"))
    assertTrue(trackSelection.contains("internal fun isSecondaryLaneActive(): Boolean"))
    assertTrue(positioning.contains("fun isSecondarySubtitleActive(): Boolean = isSecondaryLaneActive()"))
    assertTrue(mpvView.contains("resetSecondaryLaneCache()"))
    assertTrue(misc.contains("viewModel.refreshAssOverride()"))
  }

  // LeakCanary (OnePlus, API 37): MasterDetailViewModel#onCleared left PlayerViewModel reachable
  // from a 'DefaultDispatcher-worker' thread. The position poller runs on that pool, and the
  // blocking read parks the worker on PlaybackSession's fair nativeLock -- held by teardown and by
  // subtitle hard updates -- so the worker's lambda kept the whole ViewModel alive. The poller now
  // reads without ever waiting for that lock.
  @Test
  fun positionPollerNeverWaitsOnTheNativeLock() {
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerViewModel.kt")
    val session = read("app/src/main/java/app/infinity/mpvz/ui/player/PlaybackSession.kt")

    val poller = viewModel.substringAfter("viewModelScope.launch(playbackStateDispatcher) {\n      while (isActive) {")
    val scope = poller.substringBefore("delay(intervalMs)")
    assertTrue(scope.contains("PlaybackSession.getPropertyDoubleNow(\"time-pos\")"))
    assertFalse(scope.contains("PlaybackSession.getPropertyDouble(\"time-pos\")"))

    assertTrue(
      session.contains(
        "fun getPropertyDoubleNow(property: String): Double? = tryWithReadyCore(null) { MPVLib.getPropertyDouble(property) }",
      ),
    )
    assertFalse(session.contains("fun getPropertyDoubleNow(property: String): Double? = withReadyCore("))
  }

  // #157: the Jellyfin stop report was launched on lifecycleScope during onDestroy, when that
  // scope is already cancelled, so "watched to the end" never reached the server.
  @Test
  fun jellyfinSessionReporterOutlivesActivityDestroy() {
    val activity = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerActivity.kt")

    assertTrue(
      activity.contains("JellyfinSessionReporter.create(url, JELLYFIN_REPORT_SCOPE, networkHttpClient)"),
    )
    assertTrue(
      activity.contains(
        "private val JELLYFIN_REPORT_SCOPE = CoroutineScope(SupervisorJob() + Dispatchers.IO)",
      ),
    )
  }

  // #204: Jellyfin reports SRT streams with codec "subrip"; the app rejected that extension as
  // an invalid subtitle format before mpv could load it.
  @Test
  fun jellyfinSubtitleUrlsUsePlayableExtensions() {
    val client = read("app/src/main/java/app/infinity/mpvz/data/jellyfin/JellyfinClient.kt")
    val viewModel = read("app/src/main/java/app/infinity/mpvz/ui/player/PlayerViewModel.kt")

    assertTrue(client.contains("\"subrip\", \"srt\", \"application/x-subrip\", \"text/srt\", \"s_text/srt\" -> \"srt\""))
    assertTrue(client.contains("Subtitles/\$index/Stream.\$extension"))
    assertTrue(client.contains("\"webvtt\", \"vtt\", \"text/vtt\" -> \"vtt\""))
    assertTrue(viewModel.contains("\"srt\",\n        \"subrip\",\n        \"vtt\","))
  }
}
