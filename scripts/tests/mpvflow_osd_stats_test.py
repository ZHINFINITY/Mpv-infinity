#!/usr/bin/env python3
"""Regression tests for Pinned's native motion-interpolation stats row."""
from __future__ import annotations

import importlib.util
import os
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
PREPARE = (ROOT / "scripts/prepare-mpvflow.py").read_text(encoding="utf-8")
MPV_VIEW = (ROOT / "app/src/main/java/app/infinity/mpvz/ui/player/MPVView.kt").read_text(encoding="utf-8")


def main() -> None:
    assert 'command_path = mpv_dir / "player/command.c"' in PREPARE
    assert '{"motion-interpolation-info", mp_property_motion_info}' in PREPARE
    assert 'mp.get_property_native("motion-interpolation-info")' in PREPARE
    assert 'PINNED_PATCH = VENDOR / "pinned/mpv-pinned-android.patch"' not in PREPARE
    assert "patch_mpvflow_stats_lua" not in PREPARE, "the retired Flow OSD injector must not be staged into MPV"
    assert "mpvFlowOsdStatsEnabled = mpvFlowFrameInterpolationActive" not in MPV_VIEW
    assert "mpvFlowOsdStatsEnabled = false" in MPV_VIEW, "the old MPVFlow-to-app OSD bridge must remain disabled for Pinned MPV"
    assert "def improve_stats_lua_sync_readout" in PREPARE
    assert "MPV_INFINITY_CLEAR_SYNC_STATS" in PREPARE
    assert 'prefix="A-V sync:"' in PREPARE
    assert 'av_attr.suffix' not in PREPARE
    assert 'append(s, " (out of sync)"' in PREPARE
    assert 'prefix="Video sync:"' in PREPARE
    assert 'prefix="Video speed:"' in PREPARE
    assert 'prefix="Audio resample:"' in PREPARE
    assert 'prefix="Refresh mismatch:"' in PREPARE
    assert 'mp.get_property_native("audio-out-params")' in PREPARE
    assert 'options/display-fps-override' in PREPARE
    assert 'stats_lua_path.write_text(stats_lua' in PREPARE
    test_stats_sync_readout_patch()
    test_stats_av_out_of_sync_warning()
    test_stats_av_patch_against_pinned_source()
    print("Pinned native motion-interpolation OSD regression tests passed")


def test_stats_sync_readout_patch() -> None:
    scripts = ROOT / "scripts"
    sys.path.insert(0, str(scripts))
    spec = importlib.util.spec_from_file_location("prepare_mpvflow", scripts / "prepare-mpvflow.py")
    assert spec and spec.loader
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    source = '''local function append_display_sync(s)
    if not mp.get_property_bool("display-sync-active", false) then
        return
    end

    local vspeed = append_property(s, "video-speed-correction", {prefix="DS:"})
    if vspeed then
        append_property(s, "audio-speed-correction",
                        {prefix="/", nl="", indent=" ", prefix_sep=" ", no_prefix_markup=true})
    else
        append_property(s, "audio-speed-correction",
                        {prefix="DS:" .. o.prefix_sep .. " - / ", prefix_sep=""})
    end

    append_property(s, "mistimed-frame-count", {prefix="Mistimed:", nl="",
                                                indent=o.prefix_sep .. o.prefix_sep})
    append_property(s, "vo-delayed-frame-count", {prefix="Delayed:", nl="",
                                                  indent=o.prefix_sep .. o.prefix_sep})

    local vr = append_property(s, "vsync-ratio", {prefix="VSync Ratio:"})
    append_property(s, "vsync-jitter", {prefix="VSync Jitter:",
                        nl=vr and "" or o.nl,
                        indent=vr and o.prefix_sep .. o.prefix_sep})
end
'''
    source += '    local av = append_sync(s, "avsync", {prefix="A-V:"})\n'
    source += '-- mp.get_property_native("motion-interpolation-info")\n'
    patched, changed = module.improve_stats_lua_sync_readout(source)
    assert changed
    assert 'audio-out-params' in patched
    assert 'options/display-fps-override' in patched
    again, changed_again = module.improve_stats_lua_sync_readout(patched)
    assert not changed_again and again == patched


def test_stats_av_out_of_sync_warning() -> None:
    """The warning must survive append_sync, which overwrites attr.suffix."""
    scripts = ROOT / "scripts"
    sys.path.insert(0, str(scripts))
    spec = importlib.util.spec_from_file_location("prepare_mpvflow", scripts / "prepare-mpvflow.py")
    assert spec and spec.loader
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    source = '''local function append_display_sync(s)
    if not mp.get_property_bool("display-sync-active", false) then
        return
    end

    local vspeed = append_property(s, "video-speed-correction", {prefix="DS:"})
    if vspeed then
        append_property(s, "audio-speed-correction",
                        {prefix="/", nl="", indent=" ", prefix_sep=" ", no_prefix_markup=true})
    else
        append_property(s, "audio-speed-correction",
                        {prefix="DS:" .. o.prefix_sep .. " - / ", prefix_sep=""})
    end

    append_property(s, "mistimed-frame-count", {prefix="Mistimed:", nl="",
                                                indent=o.prefix_sep .. o.prefix_sep})
    append_property(s, "vo-delayed-frame-count", {prefix="Delayed:", nl="",
                                                  indent=o.prefix_sep .. o.prefix_sep})

    local vr = append_property(s, "vsync-ratio", {prefix="VSync Ratio:"})
    append_property(s, "vsync-jitter", {prefix="VSync Jitter:",
                        nl=vr and "" or o.nl,
                        indent=vr and o.prefix_sep .. o.prefix_sep})
end
'''
    source += '    local av = append_sync(s, "avsync", {prefix="A-V:"})\n'
    patched, changed = module.improve_stats_lua_sync_readout(source)
    assert changed
    assert 'av_attr.suffix' not in patched
    av_call = patched.index('local av = append_sync(s, "avsync"')
    warning = patched.index('append(s, " (out of sync)",')
    assert av_call < warning, "warning must be appended after append_sync returns"
    assert patched.index('math.abs(av_mean) > 0.05') < warning

    # Mirror the pinned append_sync/append line buffer to prove the warning
    # survives the suffix overwrite and renders with an offset above 50 ms.
    def append(s, text, attr):
        attr.setdefault("nl", "\n")
        attr.setdefault("indent", "  ")
        if attr["nl"] != "" or not s:
            s.append("")
        s[-1] += attr.get("prefix", "") + attr.get("prefix_sep", " ") + text + attr.get("suffix", "")

    def append_sync(s, mean):
        attr = {"prefix": "A-V sync:"}
        text = f"{mean * 1000:+.2f} ms"
        attr["suffix"] = " ms"  # pinned append_sync discards caller suffix
        append(s, text, attr)

    def render(mean):
        lines: list[str] = []
        append_sync(lines, mean)
        if abs(mean) > 0.05:
            append(lines, " (out of sync)",
                   {"nl": "", "indent": "", "prefix": "", "prefix_sep": "",
                    "no_prefix_markup": True})
        return lines[-1]

    assert render(0.08).endswith(" (out of sync)")
    assert "A-V sync:" in render(0.08)
    assert not render(0.01).endswith(" (out of sync)")


def test_stats_av_patch_against_pinned_source() -> None:
    mpv_dir = os.environ.get("MPVFLOW_MPV_SOURCE_DIR", "")
    stats_path = Path(mpv_dir) / "player/lua/stats.lua" if mpv_dir else None
    if not stats_path or not stats_path.is_file():
        return
    scripts = ROOT / "scripts"
    sys.path.insert(0, str(scripts))
    spec = importlib.util.spec_from_file_location("prepare_mpvflow", scripts / "prepare-mpvflow.py")
    assert spec and spec.loader
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    source = stats_path.read_text(encoding="utf-8")
    assert "attr.suffix = unit.suffix" in source
    patched, changed = module.improve_stats_lua_sync_readout(source)
    assert changed in (True, False)  # accept pristine or already-patched source
    assert 'av_attr.suffix' not in patched
    av_call = patched.index('local av = append_sync(s, "avsync"')
    warning = patched.index('append(s, " (out of sync)",')
    assert av_call < warning
    again, changed_again = module.improve_stats_lua_sync_readout(patched)
    assert not changed_again and again == patched


if __name__ == "__main__":
    main()
