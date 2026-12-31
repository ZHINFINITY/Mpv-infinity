#!/usr/bin/env python3
"""Apply the audio-sync display-timing patch to the pinned mpv source.

Schedules frame presentation using EGL_ANDROID_presentation_time and
VK_GOOGLE_display_timing so the compositor displays frames at their intended
pts, reducing stutter/jank during resampled playback.
"""
from __future__ import annotations

import os
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PATCH = ROOT / "scripts/mpv-patches/mpv-audio-sync-display-timing.patch"
MARKER = "VK_GOOGLE_display_timing"


def apply_patch(mpv_dir) -> bool:
    mpv_dir = Path(mpv_dir)
    target = mpv_dir / "video/out/vulkan/context.c"
    if not target.is_file():
        raise ValueError(f"missing {target}")

    env = os.environ.copy()
    env["GIT_CEILING_DIRECTORIES"] = str(mpv_dir.resolve().parent)
    if MARKER in target.read_text(encoding="utf-8"):
        check = subprocess.run(
            ["git", "apply", "--reverse", "--check", "--whitespace=nowarn",
             str(PATCH)],
            cwd=str(mpv_dir),
            capture_output=True,
            text=True,
            env=env,
        )
        if check.returncode != 0:
            raise ValueError(
                f"audio sync display timing marker present but installed "
                f"changes differ from {PATCH.name}; use a freshly extracted "
                f"mpv tree"
            )
        return False

    result = subprocess.run(
        ["git", "apply", "--whitespace=nowarn", str(PATCH)],
        cwd=str(mpv_dir),
        capture_output=True,
        text=True,
        env=env,
    )
    if result.returncode != 0:
        raise ValueError(
            f"audio sync display timing patch failed: {result.stderr.strip()}"
        )
    if MARKER not in target.read_text(encoding="utf-8"):
        raise ValueError("audio sync display timing patch left source unchanged")
    return True
