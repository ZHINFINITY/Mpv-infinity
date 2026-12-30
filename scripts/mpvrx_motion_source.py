#!/usr/bin/env python3
"""Verify the exact Pinned MEMC source pair used by the Mpv-infinity 645 test."""
from __future__ import annotations

import hashlib
import subprocess
from pathlib import Path

from patch_motion_downsample import has_antialias_filter
from patch_paired_color_mask import (
    MARKER as PAIRED_COLOR_MASK_MARKER,
    PATCHED_SUPPORT as PAIRED_COLOR_MASK_SUPPORT,
    has_paired_color_mask,
    unpatch_source as unpatch_paired_color_mask,
)

MPV_REVISION = "d5668d1c98d71ba5a9e5315da433b5d4be42a661"
MOTION_SHA256 = "1ffc9c45bef90a03d1e3ac8ddf0df9243e17e4c8ae85194064b7a5ac077cda09"
MOTION_ANTIALIAS_SHA256 = "f17a6177b69df927622eb564abb53585246e1f188c3a3b5aa621ade192ae9288"
MOTION_HEADER_SHA256 = "93e1f4e9cc19c6faf01f3e90e58b12678ef0e73b1644444707447b7de3bf2cfc"


def _sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def verify_mpv_source(mpv_dir: Path) -> bool:
    """Fail closed unless source matches the target pin or its exact downsample patch.

    Return True when the bounded analysis-downsample antialias patch is present.
    The paired-color conflict mask is validated separately and stripped before
    source hashing, so its existing behavior remains an independent local layer.
    """
    root = mpv_dir.resolve()
    motion_path = root / "video/out/gpu_next/motion.c"
    header_path = root / "video/out/gpu_next/motion.h"
    vo_path = root / "video/out/vo_gpu_next.c"
    video_path = root / "video/out/gpu_next/video.c"
    android_context_path = root / "video/out/vulkan/context_android.c"
    required = (motion_path, header_path, vo_path, video_path, android_context_path)
    missing = [str(path) for path in required if not path.is_file()]
    if missing:
        raise ValueError("Mpv-infinity Pinned source is missing required files: " + ", ".join(missing))

    if (root / ".git").exists():
        result = subprocess.run(
            ["git", "-C", str(root), "rev-parse", "HEAD"],
            check=False,
            capture_output=True,
            text=True,
        )
        revision = result.stdout.strip() if result.returncode == 0 else ""
        if revision != MPV_REVISION:
            raise ValueError(
                f"Unexpected Pinned MPV revision: expected {MPV_REVISION}, got {revision or 'unavailable'}"
            )

    motion = motion_path.read_text(encoding="utf-8")
    if PAIRED_COLOR_MASK_MARKER in motion or PAIRED_COLOR_MASK_SUPPORT in motion:
        if not has_paired_color_mask(motion):
            raise ValueError("Mpv-infinity paired-color mask marker/source mismatch")
        motion = unpatch_paired_color_mask(motion)
    motion_hash = hashlib.sha256(motion.encode("utf-8")).hexdigest()
    if motion_hash == MOTION_SHA256:
        antialias_patched = False
    elif motion_hash == MOTION_ANTIALIAS_SHA256 and has_antialias_filter(motion):
        antialias_patched = True
    else:
        raise ValueError(f"Unexpected Mpv-infinity Pinned motion source hash for {motion_path.name}: {motion_hash}")

    header_hash = _sha256(header_path)
    if header_hash != MOTION_HEADER_SHA256:
        raise ValueError(f"Unexpected Pinned motion source hash for {header_path.name}: {header_hash}")

    header = header_path.read_text(encoding="utf-8")
    vo = vo_path.read_text(encoding="utf-8")
    video = video_path.read_text(encoding="utf-8")
    android_context = android_context_path.read_text(encoding="utf-8")
    contracts = (
        ("prepared compute dispatch", "MOTION_PASS_PREPARE" in motion and "pl_dispatch_prepare_compute" in motion),
        ("capture/render ownership API", "mp_motion_capture_supported" in motion and "mp_motion_render_owned" in motion),
        ("motion API declaration", "mp_motion_create(pl_gpu gpu, int max_dimension)" in header),
        ("480px analysis cap", "mp_motion_create(p->gpu, 480);" in video),
        ("Pinned motion option", '{"motion-interpolation", OPT_INT(motion_fps), M_RANGE(0, 240)}' in video),
        ("Android display-time presentation", "info->queue_display_time_only = true;" in android_context),
    )
    failed = [name for name, passed in contracts if not passed]
    if failed:
        raise ValueError("Pinned motion integration contract is incomplete: " + ", ".join(failed))
    return antialias_patched
