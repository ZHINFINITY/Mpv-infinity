#!/usr/bin/env python3
"""Source wiring guards complement behavioral JVM tests; these are not UI/device tests."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]
JAVA = ROOT / 'app/src/main/java/app/infinity/mpvz'


def source(relative):
    return (JAVA / relative).read_text()


class PlayerRegressionWiringTest(unittest.TestCase):
    def test_playlist_action_uses_modal_state_and_measured_content_optics(self):
        text = source('ui/browser/sheets/PlaylistActionSheet.kt')
        self.assertIn('rememberModalBottomSheetState(skipPartiallyExpanded = true)', text)
        self.assertNotIn('rememberBottomSheetState(', text)
        sheet_arguments, content = text.split('ModalBottomSheet(', 1)[1].split('Column(', 1)
        self.assertNotIn('.settingsGlassSurface(', sheet_arguments)
        self.assertIn('.settingsGlassSurface(', content)

    def test_sheet_insets_are_outside_its_constrained_glass_content(self):
        text = source('presentation/components/PlayerSheet.kt')
        surface = text.split('Surface(', 1)[1]
        self.assertLess(surface.index('.windowInsetsPadding('), surface.index('.sizeIn('))
        self.assertLess(surface.index('.imePadding()'), surface.index('.sizeIn('))
        self.assertIn('PlayerSheetLayoutPolicy.maxHeightDp(', text)

    def test_episode_playlist_has_glass_and_material_fallback(self):
        text = source('ui/player/controls/components/sheets/PlaylistSheet.kt')
        self.assertIn('liquidGlassSurfaces', text)
        self.assertIn('Color.Transparent', text)
        self.assertIn('MaterialTheme.colorScheme.', text)

    def test_more_drawer_has_one_pane_per_tile_and_a_bounded_scroll_viewport(self):
        drawer = source('ui/player/controls/PlayerControlDrawer.kt')
        panel = source('ui/player/controls/components/panels/DraggablePanel.kt')
        controls = source('ui/player/controls/components/GlassControls.kt')
        self.assertIn('LocalPlayerGlassSurfaceOwner provides liquidGlassSurfaces', drawer)
        self.assertIn('if (LocalPlayerGlassSurfaceOwner.current) return clipped', controls)
        self.assertIn('val clipped = this.clip(shape)', controls)
        self.assertIn('border = if (glass) null else border', panel)
        compact_panel = ''.join(panel.split())
        self.assertIn('.weight(1f).fillMaxWidth().verticalScroll(', compact_panel)
        # One exact width from the grid policy, shared by the 1909 path and the
        # build 1933 edge-attached path (which measures it as fixed constraints).
        self.assertIn('val panelWidthDp = PlayerControlGridPolicy.panelWidthDp(maxWidth.value).dp', panel)
        self.assertIn('.width(panelWidthDp)', panel)
        self.assertIn('width = panelWidthPx + bleed.end,', panel)
        self.assertIn('.heightIn(max = panelMaxHeight)', panel)
        self.assertNotIn('weight(1f, fill = false)', panel)

    def test_native_custom_ratio_reaches_viewport_and_survives_source_size_callbacks(self):
        engine = source('ui/player/NativeMedia3Engine.kt')
        model = source('ui/player/PlayerViewModel.kt')
        self.assertIn('host.nativeSetCustomAspectRatio(ratio)', model)
        self.assertIn('content?.setAspectRatio(it)', engine)
        self.assertIn('media3OutputAspect(videoAspect.aspect(), customAspectRatio)', engine)
        callback = engine.split('override fun onVideoSizeChanged(', 1)[1].split('override fun onRenderedFirstFrame', 1)[0]
        self.assertIn('view.post', callback)
        self.assertIn('applyVideoViewport(view)', callback)

    def test_thumbnail_http_decoding_is_sampled_and_not_bounded_by_video_source_size(self):
        text = source('domain/thumbnail/ThumbnailRepository.kt')
        http = text.split('private suspend fun fetchHttpImage(', 1)[1].split('private fun youtubePosterUrl', 1)[0]
        self.assertIn('ThumbnailDecodePolicy.MaxEncodedImageBytes', http)
        self.assertIn('ThumbnailDecodePolicy.readEncodedImage(stream)', http)
        self.assertIn('inJustDecodeBounds = true', http)
        self.assertIn('inSampleSize = ThumbnailDecodePolicy.sampleSize(', http)
        self.assertIn('targetMaxEdge(widthPx, heightPx, thumbnailMaxSize())', http)
        self.assertIn('connection.disconnect()', http)
        self.assertNotIn('MAX_NETWORK_FRAME_THUMBNAIL_FILE_SIZE', http)

    def test_activity_artwork_key_comes_from_queue_not_disposed_activity_state(self):
        text = source('ui/player/PlayerActivity.kt')
        key = text.split('private fun buildBackgroundThumbnailKey(): String {', 1)[1].split('\n  /**', 1)[0]
        self.assertIn('PlaybackSession.queue.value', key)
        self.assertIn('MediaSessionItemIdentity(item.stableId, item.originalUri)', key)
        self.assertIn('.artworkKey(queue.currentIndex, item.artworkUri)', key)
        sync = text.split('private fun syncBackgroundPlaybackService(', 1)[1].split('private fun buildBackgroundThumbnailKey', 1)[0]
        self.assertIn('val durableMediaUri = currentQueueItem?.originalUri', sync)
        self.assertEqual(sync.count('uri = durableMediaUri'), 2)
        self.assertNotIn('uri = currentDurableMediaUri()', sync)

    def test_music_artwork_does_not_use_a_stale_video_frame(self):
        text = source('ui/player/PlayerActivity.kt')
        sync = text.split('private fun syncBackgroundPlaybackService(', 1)[1].split('private fun buildBackgroundThumbnailKey', 1)[0]
        self.assertIn('if (!audioArtwork)', sync)
        self.assertIn('EmbeddedArtworkResolver.decodeEmbeddedArtwork', sync)
        self.assertIn('backgroundArtworkRequestGuard.begin(thumbnailKey, sourceReady)', sync)

    def test_service_validates_source_before_replacing_artwork_or_metadata(self):
        text = source('ui/player/MediaPlaybackService.kt')
        method = text.split('fun setMediaInfo(', 1)[1].split('private fun replaceOwnedThumbnail', 1)[0]
        self.assertIn('.acceptsMetadata(resolvedIdentifier, uri)', method)
        self.assertLess(method.index('.acceptsMetadata('), method.index('thumbnail?.let(::replaceOwnedThumbnail)'))
        self.assertLess(method.index('.acceptsMetadata('), method.index('mediaTitle = resolvedTitle'))
        self.assertIn('mediaIdentityTracker.isCurrent(', text)

    def test_failed_load_pause_guard_and_terminal_error_cleanup_are_separate(self):
        activity = source('ui/player/PlayerActivity.kt')
        models = source('ui/player/PlaybackModels.kt')
        handler = activity.split('private fun handlePauseStateChange(', 1)[1].split('\n  /**', 1)[0]
        self.assertIn('shouldClearKeepScreenOnForPause(', handler)
        self.assertIn('phase != PlaybackPhase.ERROR', models)
        failure = activity.split('private fun finishPlaybackLoadFailure(', 1)[1].split('private fun cancelPlaybackLoadRecovery(', 1)[0]
        self.assertIn('PlaybackSession.reportLoadTimeout', failure)
        self.assertIn('shouldClearKeepScreenOnAfterLoadFailure(', failure)
        self.assertIn('window.clearFlags(keepScreenOnFlag)', failure)
        self.assertLess(
            failure.index('PlaybackSession.reportLoadTimeout'),
            failure.index('shouldClearKeepScreenOnAfterLoadFailure('),
        )
        self.assertIn('viewModel.showToast(getString(R.string.toast_playback_load_failed))', failure)

    def test_notification_heart_watches_the_same_favorite_key_it_toggles(self):
        service = source('ui/player/MediaPlaybackService.kt')
        observer = service.split('private fun refreshFavoriteState(', 1)[1].split('private fun toggleCurrentItemFavorite(', 1)[0]
        resolver = "item.favoritePath?.takeIf { it.isNotBlank() }\n      ?: item.originalUri.ifBlank { item.playableUri }"
        toggles = service.split('private fun toggleCurrentItemFavorite(', 1)[1]
        self.assertIn(resolver, toggles)
        self.assertIn(resolver, observer)
        self.assertNotIn('val favoritePath = item.originalUri.ifBlank { item.playableUri }', observer)
        progress_toggle = toggles.split('private fun toggleCurrentMediaNotificationFavorite(', 1)[0]
        self.assertIn('isCurrentFavorite = favorite', progress_toggle)
        self.assertIn('.onSuccess { favorite ->', progress_toggle)

    def test_end_of_track_reaches_the_session_that_owns_mpv(self):
        service = source('ui/player/MediaPlaybackService.kt')
        activity = source('ui/player/PlayerActivity.kt')
        self.assertIn('internal fun handleEndOfFileForForegroundOwner()', service)
        self.assertIn('activeInstance?.handleDetachedEndOfFile(calledByForegroundOwner = true)', service)
        self.assertIn('private fun handleDetachedEndOfFile(', service)
        self.assertIn('calledByForegroundOwner: Boolean = false', service)
        self.assertIn('naturalEnd: Boolean = false', service)
        self.assertIn('handleDetachedEndOfFile(naturalEnd = true)', service)
        self.assertIn('(activityForeground && !calledByForegroundOwner)', service)
        handler = activity.split('private fun handleEndOfFile(', 1)[1]
        self.assertIn('MediaPlaybackService.handleEndOfFileForForegroundOwner()', handler)
        self.assertNotIn('if (isBackgroundPlaybackSessionActive || !MediaPlaybackService.activityForeground) return', handler)


    def test_zip_entries_resolve_through_both_load_paths(self):
        session = source('ui/player/PlaybackSession.kt')
        for resolver in ('private fun resolvePlayableUri(', 'private suspend fun resolvePlayableUriBounded('):
            body = session.split(resolver, 1)[1].split('\n  private ', 1)[0]
            self.assertIn('ZipArchiveMedia.isPlaybackUri(item.playableUri)', body)
        unbounded = session.split('private fun resolvePlayableUri(', 1)[1].split('\n  private ', 1)[0]
        bounded = session.split('private suspend fun resolvePlayableUriBounded(', 1)[1].split('\n  private ', 1)[0]
        self.assertIn('resolveArchivePlayback(item)', unbounded)
        self.assertIn('resolveArchivePlayback(item)', bounded)
        self.assertIn('archiveDescriptor', session.split('private data class NetworkStreamRegistration(', 1)[1].split('\n  )', 1)[0])

    def test_zip_entries_open_before_the_session_lock(self):
        session = source('ui/player/PlaybackSession.kt')
        # Opening a SAF descriptor under nativeLock stalled every other mpv call, so the queue
        # selection prepares the entry first and only commits it for the item the queue selects.
        prepare = session.split('private fun prepareArchiveEntry(', 1)[1].split('\n  private ', 1)[0]
        self.assertIn('ZipArchiveMedia.isPlaybackUri(peeked.playableUri)', prepare)
        self.assertIn('withTimeout(ARCHIVE_OPEN_TIMEOUT_MS)', prepare)
        self.assertIn('resolveArchivePlayback(peeked)', prepare)
        selected = session.split('private fun playSelected(', 1)[1].split('\n  private ', 1)[0]
        self.assertLess(
            selected.index('prepareArchiveEntry(peeked)'),
            selected.index('nativeLock.withLock'),
            'the ZIP entry must be opened before the session lock is taken',
        )
        self.assertIn('prepared.playableUri == item.playableUri', selected)
        self.assertIn('pendingPreparedEntry = prepared', selected)
        # A prepared entry that is never consumed must not keep an archive descriptor open.
        self.assertIn('releaseNetworkStream', selected)
        resolver = session.split('private fun resolvePlayableUri(', 1)[1].split('\n  private ', 1)[0]
        self.assertIn('pendingPreparedEntry', resolver)

    def test_unseekable_zip_sources_are_staged_instead_of_failing(self):
        archive = source('domain/archive/ZipArchiveMedia.kt')
        readable = archive.split('private fun readableSource(', 1)[1].split('\n  private ', 1)[0]
        self.assertIn('openDescriptor(context, uri).close()', readable)
        self.assertIn('stageArchive(context, uri).absolutePath', readable)
        staging = archive.split('private fun stageArchive(', 1)[1].split('\n  private ', 1)[0]
        self.assertIn('openInputStream(uri)', staging)
        self.assertIn('pruneStagedArchives(directory)', staging)
        # The reported archive identity stays the picked URI so rescans still match.
        media = archive.split('fun allMedia(', 1)[1].split('\n  fun ', 1)[0]
        self.assertIn('readableSource(context, requestedSource)', media)
        self.assertIn('bucketId = archiveIdentity', archive)


if __name__ == '__main__':
    unittest.main()
