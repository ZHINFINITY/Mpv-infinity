#!/usr/bin/env python3
"""Apply the buffered-audio speed fixes (mpv PRs #18997 and #18998) to the pinned mpv source.

Changing playback speed while audio rendered at the old speed is still queued made mpv
scale that queue by the new speed, jumping audio-pts and stalling video until the queue
drained. The first patch keeps a per-segment speed history of buffered audio and paces
video against it. The second trims the software AO queue on speed changes so the new
speed takes effect without waiting for the whole audio buffer (large with --audio-buffer)
to drain at the old speed. Backported to the pinned FongMi mpv revision in scripts/mpv-patches/.
"""
from __future__ import annotations

import os
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PATCH = ROOT / "scripts/mpv-patches/mpv-speed-audio-history-fongmi.patch"
MARKER = "ao_speed_hist_at"
TRIM_PATCH = ROOT / "scripts/mpv-patches/mpv-speed-queue-trim-fongmi.patch"
TRIM_MARKER = "audio_change_playback_speed"


def apply_one(mpv_dir: Path, patch: Path, marker: str, label: str) -> bool:
    audio = mpv_dir / "player/audio.c"
    if not audio.is_file():
        raise ValueError(f"missing {audio}")
    # The build extracts mpv into a directory without .git below a parent checkout.
    # Without a ceiling git apply resolves the patch against that parent repository,
    # applies nothing, and still exits 0.
    env = os.environ.copy()
    env["GIT_CEILING_DIRECTORIES"] = str(mpv_dir.resolve().parent)
    if marker in audio.read_text(encoding="utf-8"):
        # A marker from an older patch revision must not skip updated hunks.
        def reverses(candidate: Path) -> bool:
            check = subprocess.run(
                ["git", "apply", "--reverse", "--check", "--whitespace=nowarn",
                 str(candidate)],
                cwd=str(mpv_dir),
                capture_output=True,
                text=True,
                env=env,
            )
            return check.returncode == 0

        # The trim patch stacks on the history patch and edits some of its
        # lines, so a current tree verifies as either stack reversing.
        if not reverses(patch) and not (
            patch == PATCH and reverses(TRIM_PATCH)
        ):
            raise ValueError(
                f"{label} marker present but installed changes differ from "
                f"{patch.name}; use a freshly extracted mpv tree"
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
        raise ValueError(f"{label} patch failed: {result.stderr.strip()}")
    if marker not in audio.read_text(encoding="utf-8"):
        raise ValueError(f"{label} patch left {audio} unchanged")
    return True


def apply_patch(mpv_dir: Path) -> bool:
    mpv_dir = Path(mpv_dir)
    applied = apply_one(mpv_dir, PATCH, MARKER, "audio speed history")
    trimmed = apply_one(mpv_dir, TRIM_PATCH, TRIM_MARKER, "audio speed queue trim")
    return applied or trimmed
