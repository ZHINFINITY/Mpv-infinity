#!/usr/bin/env python3
"""Offline coverage/format guards; completed pre-localization values remain immutable."""
from pathlib import Path
import re
import subprocess
import xml.etree.ElementTree as ET

REPO = Path(__file__).resolve().parents[2]
ROOT = REPO / 'app/src/main/res'
BASELINE = '9f6e58127dfa08840ac314da85e4fdbcfdbe6429'
# Section titles the app renamed on purpose (the Filters panel became Effects). Their
# translations moved with the canonical text, so the post-rename values are pinned here
# instead of being compared against the pre-rename baseline.
RENAMED_TITLES = {
    'player_sheets_filters_title': {
        'ar': 'التأثيرات',
        'de': 'Effekte',
        'es': 'Efectos',
        'fr': 'Effets',
        'hi': 'इफ़ेक्ट',
        'ja': 'エフェクト',
        'pt-rBR': 'Efeitos',
        'ru': 'Эффекты',
        'zh-rCN': '特效',
    },
}
# The HDR Linear description changed meaning when the hdr-toys shader chain was
# replaced by mpv-native output, so the old translations were retranslated and are
# pinned here instead of being compared against the pre-change baseline.
RETRANSLATED_VALUES = {
    'hdr_mode_linear_description': {
        'ar': 'إخراج HDR أصلي من mpv بدون تظليل',
        'de': 'MPV-natives HDR ohne Shader',
        'es': 'Salida HDR nativa de mpv sin sombreadores',
        'fr': 'Sortie HDR native de mpv sans shaders',
        'hi': 'शेडर के बिना mpv-मूल HDR आउटपुट',
        'ja': 'シェーダーなしの mpv ネイティブ HDR 出力',
        'pt-rBR': 'Saída HDR nativa do mpv sem shaders',
        'ru': 'Собственный HDR-вывод mpv без шейдеров',
        'zh-rCN': '无着色器的 mpv 原生 HDR 输出',
    },
    'dynamic_crop_info': {
        'ar': 'استخدمه في الوضع الأفقي. يحافظ على التكبير في المشاهد المظلمة.',
        'de': 'Im Querformat nutzen. Hält den Zoom in dunklen Szenen.',
        'es': 'Úsalo en horizontal. Mantiene el zoom en escenas oscuras.',
        'fr': 'À utiliser en mode paysage. Garde le zoom dans les scènes sombres.',
        'hi': 'लैंडस्केप में उपयोग करें। अँधेरे दृश्यों में ज़ूम बनाए रखता है।',
        'ja': '横向きで使用。暗いシーンでも倍率を維持します。',
        'pt-rBR': 'Use na horizontal. Mantém o zoom em cenas escuras.',
        'ru': 'Используйте в горизонтальном режиме. Сохраняет масштаб в тёмных сценах.',
        'zh-rCN': '横屏使用。暗场景中保持缩放。',
    },
    'dynamic_crop_config': {
        'ar': 'يتحكم ملف mpv.conf في أبعاد الصورة.',
        'de': 'Wird von mpv.conf gesteuert.',
        'es': 'La controla mpv.conf.',
        'fr': 'Contrôlé par mpv.conf.',
        'hi': 'mpv.conf द्वारा नियंत्रित।',
        'ja': 'mpv.conf で制御されます。',
        'pt-rBR': 'Controlado por mpv.conf.',
        'ru': 'Управляется через mpv.conf.',
        'zh-rCN': '由 mpv.conf 控制。',
    },
    'static_crop_mpv_only': {
        'ar': 'لـ MPV فقط. يستخدم Native القص الديناميكي.',
        'de': 'Nur MPV. Native nutzt dynamischen Zuschnitt.',
        'es': 'Solo MPV. Native usa recorte dinámico.',
        'fr': 'MPV seulement. Native utilise le recadrage dynamique.',
        'hi': 'केवल MPV। Native डायनैमिक क्रॉप का उपयोग करता है।',
        'ja': 'MPV のみ。Native は動的クロップを使用します。',
        'pt-rBR': 'Somente MPV. Native usa corte dinâmico.',
        'ru': 'Только MPV. Native использует динамическую обрезку.',
        'zh-rCN': '仅限 MPV。Native 使用动态裁剪。',
    },
    'ui_auto_crop_black_bars_summary': {
        'ar': 'يقص الأشرطة السوداء المرمّزة تلقائيًا.',
        'de': 'Schneidet kodierte schwarze Balken automatisch zu.',
        'es': 'Recorta automáticamente las barras negras codificadas.',
        'fr': 'Recadre automatiquement les bandes noires encodées.',
        'hi': 'एन्कोडेड काली पट्टियाँ अपने आप क्रॉप करता है।',
        'ja': 'エンコードされた黒帯を自動で切り取ります。',
        'pt-rBR': 'Corta automaticamente as barras pretas codificadas.',
        'ru': 'Автоматически обрезает зашитые чёрные полосы.',
        'zh-rCN': '自动裁剪编码黑边。',
    },
    'pref_audio_pitch_correction_summary': {
        'ar': 'يحافظ على طبقة الصوت الطبيعية عند سرعات أخرى.',
        'de': 'Hält die Tonhöhe bei anderen Geschwindigkeiten normal.',
        'es': 'Mantiene el tono normal a otras velocidades.',
        'fr': 'Garde la hauteur du son normale aux autres vitesses.',
        'hi': 'अन्य गति पर ऑडियो की पिच सामान्य रखता है।',
        'ja': '速度を変えても音程を一定に保ちます。',
        'pt-rBR': 'Mantém o tom do áudio normal em outras velocidades.',
        'ru': 'Сохраняет обычную высоту звука на других скоростях.',
        'zh-rCN': '其他速度下保持音调正常。',
    },
    'player_sheets_sub_scale_by_window_summary': {
        'ar': 'يغيّر حجم الترجمة مع النافذة.',
        'de': 'Skaliert Untertitel mit dem Fenster.',
        'es': 'Escala los subtítulos con la ventana.',
        'fr': 'Met les sous-titres à l’échelle de la fenêtre.',
        'hi': 'विंडो के साथ सबटाइटल का आकार बदलता है।',
        'ja': 'ウィンドウに合わせて字幕の大きさを変えます。',
        'pt-rBR': 'Ajusta as legendas ao tamanho da janela.',
        'ru': 'Масштабирует субтитры вместе с окном.',
        'zh-rCN': '字幕大小随窗口缩放。',
    },
    'player_sheets_sub_blend_with_video_summary': {
        'ar': 'يرسم الترجمة مع الفيديو في الوضع المحيطي.',
        'de': 'Zeichnet Untertitel mit dem Video im Ambient-Modus.',
        'es': 'Dibuja los subtítulos con el vídeo en modo ambiental.',
        'fr': 'Dessine les sous-titres avec la vidéo en mode ambiant.',
        'hi': 'एम्बिएंट मोड में सबटाइटल को वीडियो के साथ दिखाता है।',
        'ja': 'アンビエントモードでは字幕を映像と一緒に描画します。',
        'pt-rBR': 'Desenha as legendas com o vídeo no modo ambiente.',
        'ru': 'Рисует субтитры вместе с видео в режиме подсветки.',
        'zh-rCN': '环境模式下字幕与视频一起绘制。',
    },
    'player_video_quality_summary': {
        'ar': 'اختر جودة البث.',
        'de': 'Stream-Qualität wählen.',
        'es': 'Elige una calidad de emisión.',
        'fr': 'Choisissez une qualité de flux.',
        'hi': 'स्ट्रीम की गुणवत्ता चुनें।',
        'ja': 'ストリームの画質を選びます。',
        'pt-rBR': 'Escolha a qualidade da transmissão.',
        'ru': 'Выберите качество потока.',
        'zh-rCN': '选择串流画质。',
    },
}
LOCALES = ['ar', 'de', 'es', 'fr', 'hi', 'ja', 'pt-rBR', 'ru', 'zh-rCN']
SORT_SHEET_DIR = REPO / 'app/src/main/java/app/infinity/mpvz/ui/browser/dialogs'
# The sort / view sheet carries its labels as source strings; SortSheetLabels.kt turns them into
# translated resources at render time, so every literal the sheet renders must appear there.
SORT_SHEET_SOURCES = ('BrowserSortDialogs.kt', 'SortDialog.kt')
SORT_SHEET_MAP = 'SortSheetLabels.kt'
SORT_SHEET_LITERALS = (
    r'(?:label|firstOptionLabel|secondOptionLabel|checkboxLabel)\s*=\s*(?:if\s*\([^)]*\)\s*)?"([^"]+)"',
    r'Pair\(\s*"([^"]+)"\s*,\s*"([^"]+)"\s*\)',
    r'sortSheetText\(\s*"([^"]+)"\s*\)',
    # Conditional labels: both branches render, so both need a translation.
    r'sortSheetText\(\s*if\s*\([^)]*\)\s*"([^"]+)"\s*else\s*"([^"]+)"\s*\)',
)
SORT_TYPE_ENUMS = REPO / 'app/src/main/java/app/infinity/mpvz/preferences/BrowserPreferences.kt'
# Sort type names reach the sheet as enum display names rather than as sheet-source literals.
SORT_TYPE_ENUM_BLOCK = re.compile(
    r'enum class (?:Folder|Video)SortType\b.*?val displayName: String\s*get\(\)\s*=\s*when \(this\) \{(.*?)\}',
    re.S,
)
SORT_TYPE_DISPLAY_NAME = re.compile(r'->\s*"((?:[^"\\]|\\.)+)"')
TOKEN = re.compile(r'%%|%(?:\d+\$)?[+#\- 0,.(\d]*[a-zA-Z]|<[^>]+>|\{[^}]+\}|@[A-Za-z0-9_./:-]+')

def tokens(element):
    pattern = TOKEN if element.get('formatted') != 'false' else re.compile(r'<[^>]+>|\{[^}]+\}|@[A-Za-z0-9_./:-]+')
    return sorted(pattern.findall(element.text or ''))


def mapping(root):
    result = {}
    for element in root:
        name = element.get('name')
        assert name not in result, f'duplicate resource {name}'
        result[name] = element
    return result


def signature(element):
    # ElementTree indentation/tails are not resource-value changes.
    value = element.text or '' if not list(element) else ''
    return element.tag, sorted(element.attrib.items()), value, tuple(signature(child) for child in element)


def main():
    canonical = mapping(ET.parse(ROOT / 'values/strings.xml').getroot())
    preserved = 0
    for code in LOCALES:
        got = mapping(ET.parse(ROOT / f'values-{code}/strings.xml').getroot())
        raw = subprocess.check_output(['git', 'show',
            f'{BASELINE}:app/src/main/res/values-{code}/strings.xml'], cwd=REPO)
        old = mapping(ET.fromstring(raw))
        assert set(canonical) <= set(got), (code, sorted(set(canonical)-set(got)))
        for name, element in old.items():
            assert name in got, (code, name)
            source = canonical.get(name)
            completed = element.tag != 'string' or source is None or (element.text or '') != (source.text or '')
            if completed:
                if name in RENAMED_TITLES:
                    assert got[name].text == RENAMED_TITLES[name][code], f'{code}: renamed title drifted: {name}'
                elif name in RETRANSLATED_VALUES:
                    assert got[name].text == RETRANSLATED_VALUES[name][code], f'{code}: retranslated value drifted: {name}'
                else:
                    assert signature(element) == signature(got[name]), f'{code}: completed value changed: {name}'
                preserved += 1
        for name, source in canonical.items():
            actual = got[name]
            assert actual.tag == source.tag, (code, name, actual.tag, source.tag)
            if source.tag == 'string':
                assert tokens(source) == tokens(actual), (code, name)
                if source.get('formatted') == 'false':
                    assert (source.text or '').count('%') == (actual.text or '').count('%'), (code, name, 'literal percent')
            elif source.tag == 'plurals':
                quantities = {e.get('quantity') for e in actual}
                assert 'other' in quantities and quantities <= {'zero', 'one', 'two', 'few', 'many', 'other'}, (code, name)
        for name in ['pref_custom_theme_title', 'pref_custom_theme_summary', 'pref_custom_theme_mute_video']:
            assert (got[name].text or '').strip(), (code, name)
            assert got[name].text != canonical[name].text, f'{code}: popup still English: {name}'
        if code in {'hi', 'ru'}:
            english_fragments = re.compile(r'\b(?:photo|theme|themes|adjust|later|create|mute|selected|rail)\b', re.I)
            for name, element in got.items():
                if name.startswith('pref_custom_theme_'):
                    assert not english_fragments.search(element.text or ''), (code, name, 'mixed-English popup')
    mapped = check_sort_sheet_labels()
    print(
        f'PASS: {len(LOCALES)} existing locales cover {len(canonical)} canonical keys; '
        f'{preserved} completed values preserved; {mapped} sort-sheet labels translated'
    )


def sort_sheet_labels_used():
    """Every label the sort / view sheet renders, from sheet literals and sort-type enums."""
    used = set()
    for name in SORT_SHEET_SOURCES:
        source = (SORT_SHEET_DIR / name).read_text(encoding='utf-8')
        for pattern in SORT_SHEET_LITERALS:
            for hit in re.findall(pattern, source):
                used.update(part for part in (hit if isinstance(hit, tuple) else (hit,)) if part)
    blocks = SORT_TYPE_ENUM_BLOCK.findall(SORT_TYPE_ENUMS.read_text(encoding='utf-8'))
    assert len(blocks) == 2, f'expected the folder and video sort type enums, found {len(blocks)}'
    for block in blocks:
        used.update(SORT_TYPE_DISPLAY_NAME.findall(block))
    return used


def verify_negative_cases(used):
    """Dropping any one mapping must make this guard fail, so the check proves itself."""
    assert {'Collapse', 'Expand'} <= used, 'conditional sheet labels are not extracted'
    enum_names = set()
    for block in SORT_TYPE_ENUM_BLOCK.findall(SORT_TYPE_ENUMS.read_text(encoding='utf-8')):
        enum_names.update(SORT_TYPE_DISPLAY_NAME.findall(block))
    assert enum_names <= used, f'sort type names are not extracted: {sorted(enum_names - used)}'
    label_map = (SORT_SHEET_DIR / SORT_SHEET_MAP).read_text(encoding='utf-8')
    for probe in sorted({'Collapse', 'Expand'} | enum_names):
        stripped = re.sub(rf'^\s*"{re.escape(probe)}"\s*->.*$', '', label_map, count=1, flags=re.M)
        assert stripped != label_map, f'{probe!r} is not mapped'
        remaining = set(re.findall(r'^\s*"((?:[^"\\]|\\.)+)"\s*->', stripped, re.M))
        assert sorted(used - remaining) == [probe], f'removing {probe!r} would not fail the guard'


def check_sort_sheet_labels():
    """Every label the sort / view sheet renders must be mapped to a translated resource."""
    label_map = (SORT_SHEET_DIR / SORT_SHEET_MAP).read_text(encoding='utf-8')
    mapped = set(re.findall(r'^\s*"((?:[^"\\]|\\.)+)"\s*->', label_map, re.M))
    used = sort_sheet_labels_used()
    verify_negative_cases(used)
    missing = sorted(used - mapped)
    assert not missing, f'sort sheet labels without a translation: {missing}'
    return len(used)


if __name__ == '__main__':
    main()
