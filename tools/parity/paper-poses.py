#!/usr/bin/env python3
"""Packs the iPhone's frames of the splash's rise, fold and dive into the two pictures of contract-android/paper/ (docs/plan/03, P3-55).

  tools/parity/paper-poses.py <folder with the frames>

The frames are what iOS at 956a427fc draws at the 24 times of `PaperPosesTest`: 1008 x 2244 px at density 2.25, BGRA, `<pose>-look.bgra`. Fold and dive
(f, g) come from `SplashPainter` off screen, as `SplashFilmTests` has it, and once more in flat colours as `<pose>-class.bgra`. The rise (r) is the layers of
`LaunchSplashView` with the values of `SplashRise`, drawn by `CARenderer`. The pictures are `SplashArt`, `SplashFoldArt`, `SplashGrain` and `SplashImprintArt`
of the same commit. In both pictures the poses stand in rows of four. edges.png has fold and dive in their full size: black is the opening, blue paper that lies
flat, green lifted paper, red its underside. looks.png has all, a sixth as large, over grey.
"""
import sys
from pathlib import Path

import numpy as np
from PIL import Image

W, H, SMALL, ACROSS = 1008, 2244, 6, 4
FLAT = ["f0%d" % i for i in range(1, 8)] + ["g0%d" % i for i in range(9)]
POSES = FLAT + ["r0%d" % i for i in range(1, 9)]


def frame(folder, pose, kind):
    return np.fromfile(folder / ("%s-%s.bgra" % (pose, kind)), np.uint8).reshape(H, W, 4)[:, :, [2, 1, 0, 3]].astype(float)


def main():
    folder, out = Path(sys.argv[1]), Path(__file__).resolve().parents[2] / "contract-android/paper"
    w, h = W // SMALL, H // SMALL
    edges, looks = np.zeros((4 * H, ACROSS * W), np.uint8), np.zeros((len(POSES) // ACROSS * h, ACROSS * w, 3), np.uint8)
    for number, pose in enumerate(POSES):
        row, column = divmod(number, ACROSS)
        if pose in FLAT:
            flat = frame(folder, pose, "class")
            kind = np.where(flat[:, :, 3] >= 128, 1, 0)
            kind[flat[:, :, 0] + flat[:, :, 1] >= 128] = 2
            kind[flat[:, :, 0] >= 128] = 3
            edges[row * H:(row + 1) * H, column * W:(column + 1) * W] = kind
        look = frame(folder, pose, "look")
        over = look[:, :, :3] + 128 * (1 - look[:, :, 3:] / 255)
        looks[row * h:(row + 1) * h, column * w:(column + 1) * w] = np.rint(over.reshape(h, SMALL, w, SMALL, 3).mean((1, 3))).clip(0, 255)
    out.mkdir(parents=True, exist_ok=True)
    picture = Image.fromarray(edges)
    picture.putpalette([0, 0, 0, 0, 0, 255, 0, 255, 0, 255, 0, 0])
    picture.save(out / "edges.png", optimize=True, bits=2)
    Image.fromarray(looks).save(out / "looks.png", optimize=True)


if __name__ == "__main__":
    main()
