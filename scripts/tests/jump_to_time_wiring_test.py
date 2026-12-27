#!/usr/bin/env python3
"""Guards the jump-to-time sheet and its controls button wiring."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]
JAVA = ROOT / 'app/src/main/java/app/infinity/mpvz'
RES = ROOT / 'app/src/main/res'
KEYS = (
    'btn_label_jump_to_time',
    'player_jump_to_time_hint',
    'player_jump_to_time_out_of_range',
    'player_jump_to_time_backspace',
)


class JumpToTimeWiringTest(unittest.TestCase):
    def test_sheet_and_button_are_wired_for_both_engines(self):
        enums = (JAVA / 'ui/player/PlayerEnums.kt').read_text()
        button = (JAVA / 'preferences/PlayerButton.kt').read_text()
        renderer = (JAVA / 'ui/player/controls/PlayerControlsShared.kt').read_text()
        sheets = (JAVA / 'ui/player/controls/PlayerSheets.kt').read_text()
        sheet = (JAVA / 'ui/player/controls/components/sheets/JumpToTimeSheet.kt').read_text()
        icons = (JAVA / 'ui/icons/Icons.kt').read_text()
        preferences = (JAVA / 'preferences/AppearancePreferences.kt').read_text()

        self.assertIn('JumpToTime,', enums)
        self.assertIn('JUMP_TO_TIME(Icons.RoundedFilled.JumpToTime)', button)
        self.assertIn('private val JumpToTimeVector: ImageVector', icons)
        self.assertNotIn('JUMP_TO_TIME(Icons.RoundedFilled.MoreTime)', button)
        self.assertIn('JUMP_TO_TIME', preferences.split('val bottomRightControls =', 1)[1].split('val bottomLeftControls =', 1)[0])
        self.assertNotIn('jump_to_time_button_migration_complete', preferences)
        self.assertIn('PlayerButton.JUMP_TO_TIME -> stringResource(', button)
        branch = renderer.split('PlayerButton.JUMP_TO_TIME ->', 1)[1].split('PlayerButton.NONE ->', 1)[0]
        self.assertIn('onOpenSheet(Sheets.JumpToTime)', branch)
        self.assertIn('Sheets.JumpToTime -> {', sheets)
        self.assertIn('viewModel.seekTo(targetSeconds, fast = false)', sheets)
        self.assertIn('nativeSnapshot.positionMs / 1000.0', sheets)
        self.assertIn('mpvPosition', sheets)
        self.assertIn('onDismissRequest = onDismissRequest', sheets)
        jump = sheet.split('fun JumpToTimeSheet(', 1)[1].split('@Composable\nprivate fun', 1)[0]
        self.assertIn('onJump(targetSeconds.toDouble())', jump)
        self.assertIn('onDismissRequest()', jump)

    def test_every_locale_has_the_new_strings(self):
        for folder in sorted(RES.glob('values*')):
            path = folder / 'strings.xml'
            if not path.is_file():
                continue
            source = path.read_text()
            for key in KEYS:
                self.assertIn(f'name="{key}"', source, f'{path} is missing {key}')


if __name__ == '__main__':
    unittest.main()
