#!/usr/bin/env python3
"""The Nintendo DS and 3DS shelves' Default wallpaper masks (Dmussi fork),
like the PICO-8 one (tools/pico8-mould/wallpaper.py): a 2048x2048
one-channel mask, 255 where the line is drawn, 0 on the ground. Line
drawings of a folding two-screen handheld, a game card, a stylus and a
star, scattered on a staggered grid; the 3DS's handheld has its slide pad.

usage: python3 tools/ds-mould/wallpaper.py assets/wallpapers
"""
import random
import sys
from pathlib import Path

from PIL import Image, ImageDraw

SIZE = 2048
STEP = 170
LINE = 4
SS = 2       # supersampling


def handheld(d, x, y, s, pad):
    # two screens, hinged: the top half tilted open above the bottom one
    w, h = 74 * s, 50 * s
    d.rounded_rectangle([x - w / 2, y - h - 6 * s, x + w / 2, y - 6 * s], radius=int(8 * s), outline=255, width=int(LINE * s))
    d.rounded_rectangle([x - 26 * s, y - h + 6 * s, x + 26 * s, y - 18 * s], radius=int(3 * s), outline=255, width=int(LINE * s))
    d.rounded_rectangle([x - w / 2, y + 2 * s, x + w / 2, y + h + 2 * s], radius=int(8 * s), outline=255, width=int(LINE * s))
    d.rounded_rectangle([x - 22 * s, y + 12 * s, x + 22 * s, y + h - 8 * s], radius=int(3 * s), outline=255, width=int(LINE * s))
    # buttons: a cross on the left, four dots on the right
    cx, cy = x - 30 * s, y + 26 * s
    if pad:
        d.ellipse([cx - 6 * s, cy - 16 * s, cx + 6 * s, cy - 4 * s], outline=255, width=int(LINE * s))
        cy += 8 * s
    d.line([(cx - 6 * s, cy), (cx + 6 * s, cy)], fill=255, width=int(LINE * s))
    d.line([(cx, cy - 6 * s), (cx, cy + 6 * s)], fill=255, width=int(LINE * s))
    bx, by = x + 30 * s, y + 26 * s
    for dx, dy in ((0, -6), (6, 0), (0, 6), (-6, 0)):
        r = 2.5 * s
        d.ellipse([bx + dx * s - r, by + dy * s - r, bx + dx * s + r, by + dy * s + r], fill=255)


def card(d, x, y, s, tab):
    w, h = 44 * s, 42 * s
    x0, y0 = x - w / 2, y - h / 2
    d.polygon([(x0, y0), (x0 + w - 8 * s, y0), (x0 + w, y0 + 8 * s), (x0 + w, y0 + h), (x0, y0 + h)],
              outline=255, width=int(LINE * s))
    d.rectangle([x0 + 6 * s, y0 + 6 * s, x0 + w - 8 * s, y0 + h - 14 * s], outline=255, width=int(LINE * s))
    if tab:
        d.rectangle([x0 + w, y0 + 8 * s, x0 + w + 4 * s, y0 + 18 * s], fill=255)


def stylus(d, x, y, s):
    d.line([(x - 30 * s, y + 30 * s), (x + 24 * s, y - 24 * s)], fill=255, width=int((LINE + 3) * s))
    d.line([(x + 24 * s, y - 24 * s), (x + 32 * s, y - 32 * s)], fill=255, width=int((LINE - 2) * s))


def star(d, x, y, s):
    import math
    pts = []
    for i in range(10):
        r = (26 if i % 2 == 0 else 11) * s
        a = -math.pi / 2 + i * math.pi / 5
        pts.append((x + r * math.cos(a), y + r * math.sin(a)))
    d.polygon(pts, outline=255, width=int(LINE * s))


def make(out, three):
    s = SS
    image = Image.new("L", (SIZE * s, SIZE * s), 0)
    d = ImageDraw.Draw(image)
    rng = random.Random(33 if three else 22)
    kinds = ["handheld", "card", "stylus", "star"]
    for row in range(SIZE // STEP + 2):
        for col in range(SIZE // STEP + 2):
            x = (col * STEP + (STEP // 2 if row % 2 else 0) + rng.randint(-14, 14)) * s
            y = (row * STEP + rng.randint(-14, 14)) * s
            kind = kinds[(row * 3 + col * 5) % len(kinds)]
            if kind == "handheld":
                handheld(d, x, y, 0.9 * s, three)
            elif kind == "card":
                card(d, x, y, s, three)
            elif kind == "stylus":
                stylus(d, x, y, s)
            else:
                star(d, x, y, s)
    image = image.resize((SIZE, SIZE), Image.LANCZOS)
    # the other masks' 4-bit steps
    image = image.point(lambda v: (v // 17) * 17)
    image.save(out, optimize=True)


if __name__ == "__main__":
    folder = Path(sys.argv[1])
    make(folder / "NDS.png", False)
    make(folder / "N3DS.png", True)
    print("wrote", folder / "NDS.png", folder / "N3DS.png")
