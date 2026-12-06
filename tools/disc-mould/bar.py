#!/usr/bin/env python3
"""The slot bars of tools/disc-mould's systems (D-Slot), drawn by the PICO-8
bar's code (tools/pico8-mould/bar.py) with the opening's corners square
for the discs' slots and round for the Nintendo 64 cartridge and the UMD.
Neutral plastics, no maker's marks.

    python3 tools/disc-mould/bar.py

writes assets/home/slot_{back,front}_{psx,n64,psp,dc,gc,switch,ps2,wii}{,_dark,_light}.png.
"""
import importlib.util
import math
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location("p8bar", ROOT / "tools" / "pico8-mould" / "bar.py")
bar = importlib.util.module_from_spec(spec)
spec.loader.exec_module(bar)


def hole_path(variant, s):
    """The opening at scale s: both bottom corners rounded ("round") or
    barely eased ("square")."""
    x0, x1, d = bar.HOLE[0] * s, bar.HOLE[1] * s, bar.DEPTH * s
    r = (bar.ROUND if variant == "round" else 3) * s
    pts = [(x0, -s), (x1, -s)]
    for i in range(17):
        a = i * (math.pi / 2) / 16
        pts.append((x1 - r + r * math.cos(a), d - r + r * math.sin(a)))
    for i in range(17):
        a = math.pi / 2 + i * (math.pi / 2) / 16
        pts.append((x0 + r + r * math.cos(a), d - r + r * math.sin(a)))
    return pts


bar.hole_path = hole_path

DARK = dict(plastic=(46, 48, 53), floor=(24, 25, 28), ink_hi=78, ink_lo=26)
BARS = {
    "psx": ("square", {
        "": dict(plastic=(184, 184, 188), floor=(62, 64, 70), ink_hi=225, ink_lo=130),
        "_dark": DARK,
        "_light": dict(plastic=(226, 226, 229), floor=(74, 76, 82), ink_hi=250, ink_lo=168),
    }),
    "n64": ("round", {
        "": dict(plastic=(92, 92, 98), floor=(32, 32, 36), ink_hi=128, ink_lo=46),
        "_dark": DARK,
        "_light": dict(plastic=(214, 214, 218), floor=(72, 74, 80), ink_hi=245, ink_lo=160),
    }),
    "psp": ("round", {
        "": dict(plastic=(50, 50, 55), floor=(22, 22, 25), ink_hi=86, ink_lo=28),
        "_dark": DARK,
        "_light": dict(plastic=(220, 220, 224), floor=(72, 74, 80), ink_hi=248, ink_lo=164),
    }),
    "dc": ("square", {
        "": dict(plastic=(222, 222, 225), floor=(70, 72, 78), ink_hi=248, ink_lo=168),
        "_dark": DARK,
        "_light": dict(plastic=(236, 236, 238), floor=(80, 82, 88), ink_hi=252, ink_lo=178),
    }),
    "switch": ("square", {
        "": dict(plastic=(58, 58, 62), floor=(24, 24, 27), ink_hi=96, ink_lo=30),
        "_dark": DARK,
        "_light": dict(plastic=(220, 220, 224), floor=(72, 74, 80), ink_hi=248, ink_lo=164),
    }),
    "gc": ("square", {
        "": dict(plastic=(64, 62, 78), floor=(26, 25, 32), ink_hi=100, ink_lo=34),
        "_dark": DARK,
        "_light": dict(plastic=(218, 217, 224), floor=(72, 74, 80), ink_hi=246, ink_lo=162),
    }),
    "ps2": ("square", {
        "": dict(plastic=(34, 36, 48), floor=(14, 15, 20), ink_hi=70, ink_lo=18),
        "_dark": DARK,
        "_light": dict(plastic=(214, 216, 226), floor=(72, 74, 82), ink_hi=245, ink_lo=160),
    }),
    "wii": ("square", {
        "": dict(plastic=(236, 238, 242), floor=(82, 86, 94), ink_hi=253, ink_lo=180),
        "_dark": DARK,
        "_light": dict(plastic=(240, 241, 244), floor=(84, 86, 92), ink_hi=253, ink_lo=182),
    }),
}

if __name__ == "__main__":
    import sys
    out = ROOT / "assets" / "home"
    for name in sys.argv[1:] or BARS:
        variant, themes = BARS[name]
        bar.THEMES = themes
        for suffix in themes:
            back, front = bar.build(variant, suffix)
            back.save(out / f"slot_back_{name}{suffix}.png", optimize=True)
            front.save(out / f"slot_front_{name}{suffix}.png", optimize=True)
    print("wrote", out)
