"""Render consecutive cuts with the actual Native Flow shader and two-texel history.

Run with DYNAMIC_CROP_GLES=1 on a Linux host with EGL and GLES 2 (Mesa also works).
MPV now uses a fitted surface and LetterboxDetector, covered by NativeDynamicCropTest.
"""
import os
from pathlib import Path
import random
import shlex
import subprocess
import tempfile
import unittest


MAIN = Path(__file__).resolve().parents[2] / "app/src/main"
ASSETS = MAIN / "assets/dynamic-crop"
RENDERER = MAIN / "java/app/infinity/mpvz/ui/player/DynamicCropRenderer.kt"


def frame(left=0, top=0, width=640, height=480):
    data = bytearray(640 * 480 * 3)
    for y in range(top, top + height):
        start = (y * 640 + left) * 3
        data[start:start + width * 3] = bytes([170]) * (width * 3)
    return data


@unittest.skipUnless(os.environ.get("DYNAMIC_CROP_GLES") == "1", "requires EGL and GLES 2")
class DynamicCropShaderTest(unittest.TestCase):
    def test_fit_cuts_and_ambiguous_frames(self):
        full = frame()
        wide = frame(0, 103, 640, 274)
        mid = frame(0, 60, 640, 360)
        title = frame(190, 210, 260, 60)
        tunnel = frame(260, 180, 120, 120)
        dark = bytearray(len(full))
        stars = dark.copy()
        rng = random.Random(12)
        for _ in range(2600):
            pos = rng.randrange(640 * 480) * 3
            stars[pos:pos + 3] = bytes([255]) * 3

        # A first lock needs three clear frames. Ambiguous frames retain the
        # active scale. Known formats return on a decisive cut without a ramp.
        cases = [
            (title, 0, 234, 54), (tunnel, 0, 108, 108), (stars, 0, None, None),
            (full, 0, 576, 432), (wide, 0, 576, 247), (wide, 0, 576, 247),
            (wide, 109, 960, 411), (dark, 109, 0, 0), (stars, 109, None, None),
            (tunnel, 109, 180, 180), (wide, 109, 960, 411), (full, 0, 576, 432),
            (full, 0, 576, 432), (mid, 0, 576, 324), (mid, 0, 576, 324),
            (mid, 64, 768, 432), (wide, 109, 960, 411),
            # Open an unfamiliar ratio on clear edges. An immediate reversal
            # still needs a second sample, even for the familiar wider format.
            (wide, 109, 960, 411), (dark, 109, 0, 0), (title, 109, 390, 90),
            (frame(0, 40, 640, 400), 43, 691, 432),
            (wide, 43, 691, 296), (wide, 109, 960, 411),
        ]
        with tempfile.TemporaryDirectory() as working:
            folder = Path(working)
            template = RENDERER.read_text().split('val fragment = """')[1].split('"""')[0]
            for i, stage in enumerate(("rows", "track", "fit")):
                body = (ASSETS / f"{stage}.glsl").read_text()
                (folder / f"stage{i}.frag").write_text(template.replace("$body", body))
            fixture = Path(__file__).with_name("dynamic_crop_gles.c").resolve()
            executable = folder / "test_crop"
            subprocess.run(
                ["cc", "-std=c11", "-O2", *shlex.split(os.environ.get("CFLAGS", "")),
                 "-UNDEBUG", str(fixture), "-o", str(executable), "-l:libEGL.so.1", "-l:libGLESv2.so.2"],
                check=True, timeout=60,
            )
            result = subprocess.run(
                [str(executable)], cwd=working, input=b"".join(row[0] for row in cases),
                stdout=subprocess.PIPE, check=True, timeout=90,
                env={"EGL_PLATFORM": "surfaceless", **os.environ},
            )
        measurements = result.stdout.splitlines()
        self.assertEqual(len(measurements), len(cases))
        for i, (row, (_, edge, w, h)) in enumerate(zip(measurements, cases)):
            inset, width, height = map(int, row.split())
            with self.subTest(frame=i):
                self.assertAlmostEqual(inset, edge, delta=2)
                if w is not None:
                    self.assertAlmostEqual(width, w, delta=4)
                    self.assertAlmostEqual(height, h, delta=4)


if __name__ == "__main__":
    unittest.main()
