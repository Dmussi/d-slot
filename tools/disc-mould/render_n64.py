#!/usr/bin/env python3
"""Renders a Nintendo 64 cartridge's front shell (an STL, 116 x 76.4 mm,
its face towards -Y and its top at +Z) straight on, for make.py: the
plastic's shading in plain grey, and the label well (the face's large
sunken panel). Needs Blender's Python module (pip install bpy) and the
helpers of tools/ds-mould/render_models.py.

    python3 tools/disc-mould/render_n64.py Front_shell.stl

writes tools/disc-mould/renders/n64_{shade,label}.png. The model itself is
not kept in the repository.
"""
import struct
import sys
from pathlib import Path

import numpy as np
from PIL import Image

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent / "ds-mould"))
import bpy  # noqa: E402
import render_models as rm  # noqa: E402

RENDERS = HERE / "renders"
SIZE = (936, 618)  # the mould's front at three texels a pixel: 312 x 206


def shade(stl):
    rm.clear()
    bpy.ops.wm.stl_import(filepath=stl)
    box = rm.frame(rm.meshes(), (0, 1, 0))
    bpy.context.scene.camera.data.clip_end = 100000  # the model is in millimetres
    out = RENDERS / "n64_shade.png"
    rm.shade(out)
    Image.open(out).crop(box).resize(SIZE, Image.LANCZOS).save(out, optimize=True)


def label(stl):
    """The well: the face's texels a little under its front plane."""
    data = open(stl, "rb").read()
    n = struct.unpack("<I", data[80:84])[0]
    tris = np.frombuffer(data[84:84 + n * 50], dtype=np.dtype(
        [("n", "<3f4"), ("v", "<9f4"), ("a", "<u2")]))["v"].reshape(-1, 3, 3).astype(np.float64)
    lo, hi = tris.reshape(-1, 3).min(0), tris.reshape(-1, 3).max(0)
    w, h = SIZE
    sx, sz = w / (hi[0] - lo[0]), h / (hi[2] - lo[2])
    depth = np.full((h, w), 1e9)
    for t in tris:
        u, v, z = (t[:, 0] - lo[0]) * sx, (hi[2] - t[:, 2]) * sz, t[:, 1]
        x0, x1 = int(max(0, np.floor(u.min()))), int(min(w - 1, np.ceil(u.max())))
        y0, y1 = int(max(0, np.floor(v.min()))), int(min(h - 1, np.ceil(v.max())))
        den = (v[1] - v[2]) * (u[0] - u[2]) + (u[2] - u[1]) * (v[0] - v[2])
        if x1 < x0 or y1 < y0 or abs(den) < 1e-12:
            continue
        xs, ys = np.meshgrid(np.arange(x0, x1 + 1) + .5, np.arange(y0, y1 + 1) + .5)
        w1 = ((v[1] - v[2]) * (xs - u[2]) + (u[2] - u[1]) * (ys - v[2])) / den
        w2 = ((v[2] - v[0]) * (xs - u[2]) + (u[0] - u[2]) * (ys - v[2])) / den
        w3 = 1 - w1 - w2
        zz = w1 * z[0] + w2 * z[1] + w3 * z[2]
        sub = depth[y0:y1 + 1, x0:x1 + 1]
        hit = (w1 >= -1e-9) & (w2 >= -1e-9) & (w3 >= -1e-9) & (zz < sub)
        sub[hit] = zz[hit]
    face = lo[1]
    well = (depth > face + 0.1) & (depth < face + 0.35)
    # only the middle third's panel: the grips' slopes pass through this depth too
    well[:, : w // 5] = False
    well[:, w - w // 5:] = False
    from PIL import ImageFilter
    img = Image.fromarray((well * 255).astype(np.uint8))
    # drop the seams' hairlines at the same depth
    img = img.filter(ImageFilter.MinFilter(9)).filter(ImageFilter.MaxFilter(9))
    img.save(RENDERS / "n64_label.png", optimize=True)


if __name__ == "__main__":
    RENDERS.mkdir(exist_ok=True)
    shade(sys.argv[1])
    label(sys.argv[1])
