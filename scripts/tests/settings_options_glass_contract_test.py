from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[2]
SETTINGS = ROOT / 'app/src/main/java/app/infinity/mpvz/ui/preferences'
WRAPPERS = SETTINGS / 'components/SettingsPreferenceWrappers.kt'


def masked(text):
    pattern = r'//[^\n]*|/\*[\s\S]*?\*/|"""[\s\S]*?"""|"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])\''
    return re.sub(pattern, lambda m: ' ' * len(m.group()), text)


def arguments(text, begin):
    mask = masked(text)
    parens = braces = brackets = 0
    for index in range(begin + 1, len(text)):
        char = mask[index]
        if char == ')' and parens == braces == brackets == 0:
            return text[begin + 1:index]
        parens += (char == '(') - (char == ')')
        braces += (char == '{') - (char == '}')
        brackets += (char == '[') - (char == ']')
    raise AssertionError('Unclosed popup arguments')


class SettingsOptionsGlassContract(unittest.TestCase):
    def test_settings_use_compatible_app_owned_preference_rows(self):
        source = WRAPPERS.read_text()
        for signature in ('fun Preference(', 'fun <T> ListPreference(', 'fun SliderPreference(', 'fun <T> TextFieldPreference('):
            self.assertIn(signature, source)
        for path in SETTINGS.rglob('*.kt'):
            if path == WRAPPERS:
                continue
            self.assertIsNone(re.search(r'^import me\.zhanghai\.compose\.preference\.(Preference|ListPreference|SliderPreference|TextFieldPreference)\b', path.read_text(), re.M), str(path))
        for path in (ROOT / 'app/src/main/java').rglob('*.kt'):
            self.assertNotIn('import app.infinity.mpvz.ui.preferences.components.ListPreferenceType', path.read_text(), str(path))

    def test_real_glass_slider_and_outer_option_surfaces_are_used(self):
        source = WRAPPERS.read_text()
        self.assertIn('GlassSlider(', source)
        self.assertNotIn('actualGlassSlider', source)
        # Conditional: transparent over glass, the opaque Material fill when glass is off.
        self.assertGreaterEqual(source.count('containerColor = settingsGlassContainerColor(MaterialTheme.colorScheme.surfaceContainer'), 3)
        self.assertNotIn('containerColor = Color.Transparent', source)
        self.assertGreaterEqual(source.count('Modifier.settingsGlassSurface(cornerRadius ='), 2)
        self.assertIn('GlassDropdownMenu(', source)
        # Keep the existing preference-library row and local wrappers (including
        # tuning sliders) as the semantic/persistence contract; glass is only
        # presentation and must not remove those features.
        self.assertIn('LibraryPreference(', source)
        for original in ('fun <T> ListPreference(', 'fun SliderPreference(',
                         'fun <T> TextFieldPreference('):
            self.assertIn(original, source)
        self.assertRegex(source, r'onValueChangeFinished\s*=\s*\{\s*dragging\s*=\s*false\s+onValueChange\(latest\)\s*\}')
        self.assertIn('heightIn(min = 48.dp)', source)
        self.assertIn('Role.RadioButton', source)
        self.assertIn('TextFieldValue.Saver', source)

    def test_every_direct_settings_popup_uses_glass_and_conditional_fill(self):
        checked = 0
        for path in SETTINGS.rglob('*.kt'):
            if path == WRAPPERS:
                continue
            source = path.read_text()
            for match in re.finditer(r'\b(AlertDialog|DropdownMenu|ModalBottomSheet|GlassOptionSheet|GlassModalBottomSheet)\s*\(', masked(source)):
                begin = source.index('(', match.start())
                args = arguments(source, begin)
                self.assertIn('settingsGlassSurface(', args, str(path))
                self.assertIn('settingsGlassContainerColor(', args, str(path))
                checked += 1
        # DropdownMenu call sites are centralized in GlassDropdownMenu.kt and
        # therefore are intentionally excluded from this direct-popup count.
        # Removed feature popups are no longer present; the remaining settings
        # popups still all use the glass surface pattern.
        self.assertGreaterEqual(checked, 21)
        self.assertIn('Color.Transparent else fallback', (SETTINGS / 'components/SettingsGlass.kt').read_text())


if __name__ == '__main__':
    unittest.main()
