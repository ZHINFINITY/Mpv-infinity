#!/usr/bin/env python3
"""Protect Jellyfin stream launches from being forced onto MPV by the webpage gate."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]
PLAYER = ROOT / "app/src/main/java/app/infinity/mpvz/ui/player/PlayerActivity.kt"
JELLYFIN_VM = ROOT / "app/src/main/java/app/infinity/mpvz/ui/browser/jellyfin/JellyfinViewModel.kt"
MEDIA_UTILS = ROOT / "app/src/main/java/app/infinity/mpvz/utils/media/MediaUtils.kt"


class JellyfinNativeEngineContractTest(unittest.TestCase):
    def test_jellyfin_launch_supplies_native_video_hint(self):
        player = PLAYER.read_text()
        self.assertIn('getStringExtra("launch_source") == "jellyfin_stream"', player)
        self.assertIn("jellyfinStreamVideoHint", player)
        self.assertIn("streamTabVideoHint || networkStreamVideoHint || jellyfinStreamVideoHint", player)

    def test_jellyfin_launches_forward_video_dimensions_and_hdr(self):
        vm = JELLYFIN_VM.read_text()
        play_item = vm[vm.index("fun playItem("):vm.index("fun playSelected(")]
        play_selected = vm[vm.index("fun playSelected("):]
        for body in (play_item, play_selected):
            self.assertIn("videoWidth = freshItem.videoWidthHint", body)
            self.assertIn("videoHeight = freshItem.videoHeightHint", body)
            self.assertIn("isHdr = freshItem.isHdrHint", body)
            self.assertIn("preparedQueueItems = preparedQueueItems", body)

    def test_play_requests_cancel_previous_and_bound_network_waits(self):
        vm = JELLYFIN_VM.read_text()
        self.assertIn("private fun launchPlayRequest(", vm)
        self.assertIn("pendingPlayJob?.cancel()", vm)
        play_item = vm[vm.index("fun playItem("):vm.index("fun playSelected(")]
        play_selected = vm[vm.index("fun playSelected("):]
        for body in (play_item, play_selected):
            self.assertIn("launchPlayRequest {", body)
            launch_body = body[:body.index("MediaUtils.playFile(")]
            self.assertNotIn("viewModelScope.launch", launch_body)
            self.assertIn("NonCancellable + Dispatchers.IO", body[body.index("MediaUtils.playFile("):])
            self.assertIn("withTimeoutOrNull(PLAYBACK_", body)
            self.assertIn("ensureActive()", body)
        self.assertNotIn("subsDeferred.await()\n", play_item)
        self.assertIn("withTimeoutOrNull(PLAYBACK_SUBTITLE_BUDGET_MS) { subsDeferred.await() }", play_item)

    def test_episode_queue_only_built_when_target_episode_listed(self):
        vm = JELLYFIN_VM.read_text()
        self.assertIn("episodesSource.size > 1 && episodesSource.any { it.id == targetItem.id }", vm)

    def test_launch_hints_and_subtitles_only_apply_to_launch_item(self):
        player = PLAYER.read_text()
        self.assertIn("launchIntentUri != null", player)
        self.assertIn("isLaunchIntentItem(nativeItem, intent)", player)
        body = player[player.index("if (isLaunchIntentItem(nativeItem, intent))"):]
        self.assertLess(body.index("isLaunchIntentItem("), body.index("addSubtitlesFromExtras("))
        self.assertIn("private fun isLaunchIntentItem(", player)

    def test_jellyfin_stop_position_survives_native_teardown(self):
        player = PLAYER.read_text()
        self.assertIn("captureActiveJellyfinPosition()", player)
        stop_body = player[player.index("private fun reportJellyfinStop()"):]
        stop_body = stop_body[:stop_body.index("lastJellyfinPositionMs = 0L")]
        self.assertIn("jellyfinStopPositionMs(activePlaybackPositionMs(), lastJellyfinPositionMs)", stop_body)
        self.assertLess(
            player.index("captureActiveJellyfinPosition()\n      nativeEngineOrNull()?.setPlaying(false)"),
            player.index("nativeEngineOrNull()?.stop()", player.index("private fun silenceAudioOnClose")),
        )
        pip = player[player.index("private fun commitPipDismissal()"):player.index("private fun schedulePipExitResolution()")]
        self.assertLess(pip.index("captureActiveJellyfinPosition()"), pip.index("nativeEngineOrNull()?.stop()"))
        destroy = player[player.index("override fun onDestroy()"):player.index("private fun silenceAudioOnClose()")]
        self.assertLess(destroy.index("captureActiveJellyfinPosition()"), destroy.index("nativeEngineOrNull()?.stop()"))

    def test_media_utils_puts_video_hints_into_player_intent(self):
        utils = MEDIA_UTILS.read_text()
        self.assertIn("PlayerActivity.EXTRA_VIDEO_WIDTH", utils)
        self.assertIn("PlayerActivity.EXTRA_VIDEO_HEIGHT", utils)
        self.assertIn('intent.putExtra("is_hdr", it)', utils)

    def test_single_file_launch_merges_launch_metadata_into_queue_item(self):
        player = PLAYER.read_text()
        body = player[player.index("private fun startMediaLoad("):player.index("if (canUseNative)")]
        self.assertIn("mergePlaybackLaunchMetadata(", body)
        self.assertIn('intentVideoDimension(sourceIntent, "width")', body)
        self.assertIn('intentVideoDimension(sourceIntent, "height")', body)
        self.assertIn("intentHdrMetadata(sourceIntent)", body)

    def test_native_launch_stops_mpv_starts_jellyfin_reporting_and_loads_subtitles(self):
        player = PLAYER.read_text()
        body = player[player.index("if (canUseNative)"):player.index("// If a web source cannot be resolved")]
        self.assertLess(body.index("PlaybackSession.stop(clearQueue = false)"), body.index("nativeEngine.play("))
        self.assertLess(body.index("nativeEngine.play("), body.index("startJellyfinReporting("))
        self.assertLess(body.index("startJellyfinReporting("), body.index("applyNativePlaybackState("))
        self.assertLess(body.index("applyNativePlaybackState("), body.index("addSubtitlesFromExtras("))
        self.assertIn("activePlaybackPositionMs()", player)
        self.assertIn("activePlaybackIsPaused()", player)

    def test_jellyfin_start_reports_follow_play_file_and_series_fallback_errors(self):
        vm = JELLYFIN_VM.read_text()
        play_item = vm[vm.index("fun playItem("):vm.index("fun playSelected(")]
        play_selected = vm[vm.index("fun playSelected("):vm.index("fun togglePlayed(")]
        for body in (play_item, play_selected):
            play_file = body.index("MediaUtils.playFile(")
            self.assertNotIn("reportPlaybackStart(", body[:play_file])
            self.assertRegex(
                body[play_file:],
                r"viewModelScope\.launch\(NonCancellable \+ Dispatchers\.IO\) \{\n\s+jellyfinRepository\.reportPlaybackStart\(",
            )
        self.assertIn(
            "_uiState.value.detailEpisodes.firstOrNull {\n"
            "              it.type == \"Episode\" && (it.seriesId == item.id || detailItem?.id == item.id)\n"
            "            } ?: _uiState.value.currentItems.firstOrNull {\n"
            "              it.type == \"Episode\" && it.seriesId == item.id\n"
            "            }",
            vm,
        )
        self.assertIn("jellyfin_episode_lookup_failed", vm)

    def test_native_engine_switches_stop_jellyfin_with_live_position(self):
        player = PLAYER.read_text()
        self.assertIn(
            "builtItem.originalUri == launchIntentUri || builtItem.playableUri == launchIntentUri",
            player,
        )
        handoff = player[player.index("captureActiveJellyfinPosition()\n              if (outgoingEngine == PlaybackEngineMode.NATIVE)"):]
        self.assertLess(
            handoff.index("reportJellyfinStop()"),
            handoff.index("activeEngineMode = PlaybackEngineMode.MPV"),
        )
        native_block = player[player.index("if (canUseNative)"):player.index("// If a web source cannot be resolved")]
        self.assertLess(
            native_block.index("captureActiveJellyfinPosition()\n          reportJellyfinStop()\n        }\n        activeSaveMediaIdentifier"),
            native_block.index("nativeEngine.play("),
        )
        fallback_start = player.index("// If a web source cannot be resolved")
        fallback_block = player[fallback_start:player.index("PlaybackSession.loadWithBoundedProviderResolution(", fallback_start)]
        self.assertLess(
            fallback_block.index("reportJellyfinStop()"),
            fallback_block.index("activeEngineMode = PlaybackEngineMode.MPV"),
        )


if __name__ == "__main__":
    unittest.main()
