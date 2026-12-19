#!/usr/bin/env python3
"""Apply the buffered-audio speed history fix (mpv PR #18997) to the pinned mpv source.

Changing playback speed while audio rendered at the old speed is still queued made mpv
scale that queue by the new speed, jumping audio-pts and stalling video until the queue
drained. The patch keeps a per-segment speed history of buffered audio and paces video
against it. Backported to the pinned FongMi mpv revision in scripts/mpv-patches/.
"""
from __future__ import annotations

import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PATCH = ROOT / "scripts/mpv-patches/mpv-speed-audio-history-fongmi.patch"
MARKER = "ao_speed_hist_at"


def apply_patch(mpv_dir: Path) -> bool:
    mpv_dir = Path(mpv_dir)
    audio = mpv_dir / "player/audio.c"
    if not audio.is_file():
        raise ValueError(f"missing {audio}")
    if MARKER in audio.read_text(encoding="utf-8"):
        return False
    result = subprocess.run(
        ["git", "apply", "--whitespace=nowarn", str(PATCH)],
        cwd=str(mpv_dir),
        capture_output=True,
        text=True,
    )
    if result.returncode != 0:
        raise ValueError(f"audio speed history patch failed: {result.stderr.strip()}")
    return True
