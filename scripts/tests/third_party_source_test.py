#!/usr/bin/env python3
"""Bounded consistency checks for the third-party source manifests."""
from __future__ import annotations

import hashlib
import re
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
DOCS = (ROOT / "THIRD_PARTY_SOURCE.md", ROOT / "app/src/main/assets/licenses/third-party-source.md")
VULKAN_HEADERS_SHA = "ca4ece43971296ea761ab4d80425b2bdc142db71"
MPV_SHA = "d5668d1c98d71ba5a9e5315da433b5d4be42a661"
PLACEBO_SHA = "63659d96d1bff7d7a5a1368e9538056a193fc6fb"
PLACEBO_API_387_SHA = "b89c10e1bdd5d7742ca576ebad94a906ddca91e8"
MOTION_RAW_SHA256 = "1ffc9c45bef90a03d1e3ac8ddf0df9243e17e4c8ae85194064b7a5ac077cda09"
MOTION_DOWNSAMPLE_SHA256 = "f17a6177b69df927622eb564abb53585246e1f188c3a3b5aa621ade192ae9288"
MOTION_PREPARED_SHA256 = "48d9af8cb12c6b6ecc3380d0d80e9b23385423387d00e16d45ae048569a6619a"


def test_manifests_match_and_cover_pins() -> None:
    """Keep both copies identical and retain source pins and recipient rights."""
    texts = [path.read_text(encoding="utf-8") for path in DOCS]
    assert texts[0] == texts[1]
    text = texts[0]
    for needle in (
        "build-mpv-lgpl-aar.sh",
        "build-mpvflow-mpv-runtime.sh",
        "Lua 5.2.4",
        "b9e2e4aad6789b3b63a056d442f7b39f0ecfca3ae0f1fc0ae4e9614401b69f4b",
        "OSUOSL mirror",
        "f5bcfb195412e0ca733eac2e850879cd3b1ded18",
        MPV_SHA,
        PLACEBO_SHA,
        PLACEBO_API_387_SHA,
        MOTION_RAW_SHA256,
        MOTION_DOWNSAMPLE_SHA256,
        MOTION_PREPARED_SHA256,
        "93e1f4e9cc19c6faf01f3e90e58b12678ef0e73b1644444707447b7de3bf2cfc",
        "FongMi/libplacebo",
        "FongMi libplacebo API-387 header snapshot",
        "FongMi libplacebo API-391 verifier-only marker",
        "FongMi libplacebo API-391 Native header snapshot",
        "fc7190babf851b8744eac04efa29f733a1ad9c86",
        "shader-mixer API required by MPV 645",
        "paired-evidence contour resolver",
        "scripts/libplacebo-api-391-config.h",
        "not a complete header set",
        "MPVRX_SDK_HEADERS.sha256",
        "include-api-391",
        "49bfdf107bb3690f7235102f5cfc5ccd3b574bd0bd5113879d99fd377fa0d48a",
        "pl_render_params=312",
        "frame_interp_params` offset 48",
        "-Dglslang=enabled",
        "shaderc and LCMS remain undefined",
        "pl_log_create_391",
        "include-api-387",
        "pl_desc=40",
        "pl_shader_desc=72",
        "FongMi/mpv",
        "FongMi/FFmpeg",
        "f2c5162b7c4b3e8835de270ff78cecc524decad1",
        "Shared FFmpeg runtime in the experimental arm64 overlay",
        "8852ac88cd5831b2e7cdb1a19e05bf9e458db63f",
        "accepts the checked-in FFmpeg n9.0 marker or only the exact full FongMi version marker",
        "git-2026-11-10-f2c5162-mpvflow-fongmi-f2c5162b7c4b3e8835de270ff78cecc524decad1",
        "Vulkan-Headers",
        VULKAN_HEADERS_SHA,
        "vulkan-sdk-1.4.370.0",
        "include/vulkan",
        "include/vk_video",
        "prepare-mpvflow-vulkan-headers.py",
        "Apache-2.0",
        "MIT",
        "hzw1199/Android-FFmpeg-Prebuilt",
        "Python-3.13.12.tar.xz",
        "debugging modifications",
        "relink",
        "not a claim that every distributed binary is byte-for-byte reproducible",
        "it does not impose LGPL-style corresponding-source or relinking obligations",
        "libarchive 3.8.9",
        "888c934f9d95648ecb9163dc8e23ab80a476ecb81a8f1154704a227b5b676dde",
        "https://github.com/libarchive/libarchive/tree/v3.8.9",
        "BSD-2-Clause",
        "--require-archive",
    ):
        assert needle in text, needle
    assert "source change" in text or "source-change" in text


def _manifest_bytes(path: Path) -> bytes:
    if path.is_file():
        return path.read_bytes()
    relative = str(path.relative_to(ROOT))
    index_entry = subprocess.run(
        ["git", "ls-files", "-v", "--", relative],
        cwd=ROOT,
        check=False,
        capture_output=True,
        text=True,
    )
    if index_entry.returncode == 0 and index_entry.stdout.startswith("S "):
        blob = subprocess.run(
            ["git", "show", f"HEAD:{relative}"],
            cwd=ROOT,
            check=False,
            capture_output=True,
        )
        if blob.returncode == 0:
            return blob.stdout
    raise AssertionError(f"manifest file is missing outside sparse checkout: {path}")


def test_manifest_hashes_match_files() -> None:
    """Verify the recorded inventory describes the actual checked-in binaries."""
    text = DOCS[0].read_text(encoding="utf-8")
    rows = re.findall(r"\| `([^`]+)` \|[^|]*\| `([0-9a-f]{64})` \|", text)
    assert len(rows) == 9, rows
    for relative, expected in rows:
        path = ROOT / relative
        actual = hashlib.sha256(_manifest_bytes(path)).hexdigest()
        assert actual == expected, (relative, actual, expected)


def test_source_links_are_location_independent() -> None:
    """Require usable HTTPS links in both root and APK-packaged manifests."""
    text = DOCS[0].read_text(encoding="utf-8")
    targets = re.findall(r"\]\(([^)]+)\)", text)
    assert targets and all(target.startswith("https://") for target in targets)
    pin = "3c81ff6109d3f90f298d81805bbcc81824dbf735"
    experimental_branch = "fix/Mpv-infinity-cadence-phase-artifacts-20261117"
    for name in ("build-mpv-lgpl-aar.sh", "build-mpvflow-mpv-runtime.sh",
                 "prepare-mpvflow.py", "verify-mpv-aar-lgpl.py"):
        pinned_link = any(f"/blob/{pin}/scripts/{name}" in target for target in targets)
        experimental_link = name in ("build-mpvflow-mpv-runtime.sh", "prepare-mpvflow.py") and any(
            f"/blob/{experimental_branch}/scripts/{name}" in target for target in targets
        )
        assert pinned_link or experimental_link, name
    assert any("/buildscripts/patches/mpv_video_shaders.patch" in target for target in targets)
    assert any("github.com/FongMi/FFmpeg/tree/f2c5162b7c4b3e8835de270ff78cecc524decad1" in target for target in targets)
    assert any(
        f"github.com/FongMi/libplacebo/tree/{PLACEBO_API_387_SHA}/src/include/libplacebo" in target
        for target in targets
    )
    assert any(f"github.com/FongMi/mpv/tree/{MPV_SHA}" in target for target in targets)
    assert any(f"github.com/FongMi/libplacebo/tree/{PLACEBO_SHA}" in target for target in targets)
    assert any(
        f"github.com/FongMi/libplacebo/blob/{PLACEBO_SHA}/src/include/libplacebo/config.h.in" in target
        for target in targets
    )
    assert any("github.com/Riteshp2001/mpvlibAndroid/releases/tag/v1.1.8.2" in target for target in targets)
    assert any(f"github.com/FongMi/libplacebo/blob/{PLACEBO_SHA}/meson.build" in target for target in targets)
    experimental_branch = "fix/Mpv-infinity-local-warp-trust-20261117"
    assert any(f"/blob/{experimental_branch}/scripts/libplacebo-api-391-config.h" in target for target in targets)
    assert any(f"/blob/{experimental_branch}/scripts/verify-mpv-aar-lgpl.py" in target for target in targets)
    assert any(f"github.com/KhronosGroup/Vulkan-Headers/tree/{VULKAN_HEADERS_SHA}" in target for target in targets)
    assert any(f"github.com/KhronosGroup/Vulkan-Headers/archive/{VULKAN_HEADERS_SHA}.tar.gz" in target for target in targets)


def test_media3_runtime_notices_match_fongmi_overlay() -> None:
    """Keep source and packaged Media3 notices accurate for the experimental shared runtime."""
    notices = (
        ROOT / "app/src/main/assets/licenses/media3/NOTICE.txt",
        ROOT / "media3-decoder-ffmpeg/NOTICE",
    )
    for path in notices:
        text = _manifest_bytes(path).decode("utf-8")
        assert "FFmpeg n9.0" in text
        assert "release-9.1-fongmi" in text
        assert "f2c5162b7c4b3e8835de270ff78cecc524decad1" in text
        assert "https://github.com/FongMi/FFmpeg/tree/f2c5162b7c4b3e8835de270ff78cecc524decad1" in text
        assert "MPVFlow arm64 overlay" in text
        assert "MPVFlow arm64 build pins n9.0.2" not in text
        assert "LGPL-3.0-or-later" in text
        assert "DCA decoder" in text


if __name__ == "__main__":
    test_manifests_match_and_cover_pins()
    test_manifest_hashes_match_files()
    test_source_links_are_location_independent()
    test_media3_runtime_notices_match_fongmi_overlay()
    print("third-party source manifests verified")
