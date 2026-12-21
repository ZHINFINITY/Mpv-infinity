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

    def test_media_utils_puts_video_hints_into_player_intent(self):
        utils = MEDIA_UTILS.read_text()
        self.assertIn("PlayerActivity.EXTRA_VIDEO_WIDTH", utils)
        self.assertIn("PlayerActivity.EXTRA_VIDEO_HEIGHT", utils)
        self.assertIn('intent.putExtra("is_hdr", it)', utils)


if __name__ == "__main__":
    unittest.main()
