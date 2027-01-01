#!/usr/bin/env python3
"""Regression tests for Pinned's native motion-interpolation stats row."""
from __future__ import annotations

import importlib.util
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
    assert 'av_attr.suffix = " (out of sync)"' in PREPARE
    assert 'prefix="Video sync:"' in PREPARE
    assert 'prefix="Video speed:"' in PREPARE
    assert 'prefix="Audio resample:"' in PREPARE
    assert 'prefix="Refresh mismatch:"' in PREPARE
    assert 'mp.get_property_native("audio-out-params")' in PREPARE
    assert 'options/display-fps-override' in PREPARE
    assert 'stats_lua_path.write_text(stats_lua' in PREPARE
    test_stats_sync_readout_patch()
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


if __name__ == "__main__":
    main()
