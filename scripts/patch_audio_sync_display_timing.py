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
MPVFLOW_PATCH = (
    ROOT / "scripts/mpv-patches/mpv-audio-sync-display-timing-mpvflow.patch"
)
MARKER = "VK_GOOGLE_display_timing"


def apply_patch(mpv_dir, patch=PATCH) -> bool:
    mpv_dir = Path(mpv_dir)
    patch = Path(patch)
    target = mpv_dir / "video/out/vulkan/context.c"
    if not target.is_file():
        raise ValueError(f"missing {target}")
    if patch == MPVFLOW_PATCH:
        flow_source = mpv_dir / "video/out/gpu_next/video.c"
        if (not flow_source.is_file()
                or "mppl_video_configure_queue" not in flow_source.read_text(encoding="utf-8")):
            raise ValueError(
                "mpvflow display timing patch requires the pinned mpvflow source"
            )

    env = os.environ.copy()
    env["GIT_CEILING_DIRECTORIES"] = str(mpv_dir.resolve().parent)
    if MARKER in target.read_text(encoding="utf-8"):
        check = subprocess.run(
            ["git", "apply", "--reverse", "--check", "--whitespace=nowarn",
             str(patch)],
            cwd=str(mpv_dir),
            capture_output=True,
            text=True,
            env=env,
        )
        if check.returncode != 0:
            raise ValueError(
                f"audio sync display timing marker present but installed "
                f"changes differ from {patch.name}; use a freshly extracted "
                f"mpv tree"
            )
        return False

    result = subprocess.run(
        ["git", "apply", "--whitespace=nowarn", str(patch)],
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
