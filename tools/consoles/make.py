#!/usr/bin/env python3
"""The shelves page's console pictures (assets/consoles) from the Aura
ES-DE theme's controller art (https://github.com/Siddy212/aura-es-de,
_inc/controllers; see assets/consoles/CREDITS.md): each picture cropped to
its outline and made 480 high, and a copy with its name and year in dark
ink for light grounds.

    python3 tools/consoles/make.py AURA_DIR [NAME=theme-file ...]

With no names, makes D-Slot's later systems: PSX, N64, PSP, DC, GC, SWITCH.
"""
import sys
from pathlib import Path

from PIL import Image

OUT = Path(__file__).resolve().parents[2] / "assets" / "consoles"
LATER = {"PSX": "psx", "N64": "n64", "PSP": "psp", "DC": "dreamcast", "GC": "gc", "SWITCH": "switch"}
INK = (34, 34, 38)


def lettering_top(im):
    """The row where the name starts: under the widest empty band in the
    picture's lower two thirds."""
    a = im.getchannel("A")
    w, h = im.size
    rows = [a.crop((0, y, w, y + 1)).getbbox() is None for y in range(h)]
    best, start, run = (0, h), None, 0
    for y in range(h // 3, h):
        if rows[y]:
            start = y if run == 0 else start
            run += 1
            if run > best[0]:
                best = (run, y + 1)
        else:
            run = 0
    return best[1]


def make(name, source):
    im = Image.open(source).convert("RGBA")
    im = im.crop(im.getchannel("A").getbbox())
    im = im.resize((round(im.width * 480 / im.height), 480), Image.LANCZOS)
    im.save(OUT / f"{name}.png", optimize=True)
    top = lettering_top(im)
    ink = im.copy()
    band = ink.crop((0, top, ink.width, ink.height))
    dark = Image.new("RGBA", band.size, INK + (0,))
    dark.putalpha(band.getchannel("A"))
    ink.paste(dark, (0, top))
    ink.save(OUT / f"{name}_ink.png", optimize=True)
    print(name, im.size, "lettering from row", top)


if __name__ == "__main__":
    aura = Path(sys.argv[1]) / "_inc" / "controllers"
    names = dict(a.split("=") for a in sys.argv[2:]) or LATER
    for name, stem in names.items():
        make(name, aura / f"{stem}.webp")
