#!/usr/bin/env python3
"""The Default wallpaper masks of tools/disc-mould's systems (D-Slot), like
the DS's (tools/ds-mould/wallpaper.py): a 2048x2048 one-channel mask, 255
where the line is drawn, 0 on the ground. Line drawings of the system's
games (a disc, its case, a cartridge or a UMD), a generic controller or
handheld, and a star, scattered on a staggered grid. No logos.

usage: python3 tools/disc-mould/wallpaper.py assets/wallpapers [PSX N64 PSP DC GC SWITCH PS2 WII]
"""
import math
import random
import sys
from pathlib import Path

from PIL import Image, ImageDraw

SIZE = 2048
STEP = 170
LINE = 4
SS = 2


def lw(s):
    return int(LINE * s)


def disc(d, x, y, s):
    r = 34 * s
    d.ellipse([x - r, y - r, x + r, y + r], outline=255, width=lw(s))
    d.ellipse([x - 9 * s, y - 9 * s, x + 9 * s, y + 9 * s], outline=255, width=lw(s))
    d.arc([x - 24 * s, y - 24 * s, x + 24 * s, y + 24 * s], 200, 250, fill=255, width=lw(s))


def small_disc(d, x, y, s):
    disc(d, x, y, 0.72 * s)


def jewel(d, x, y, s):
    w, h = 64 * s, 58 * s
    d.rectangle([x - w / 2, y - h / 2, x + w / 2, y + h / 2], outline=255, width=lw(s))
    d.line([(x - w / 2 + 10 * s, y - h / 2), (x - w / 2 + 10 * s, y + h / 2)], fill=255, width=lw(s))


def keep(d, x, y, s):
    w, h = 46 * s, 64 * s
    d.rounded_rectangle([x - w / 2, y - h / 2, x + w / 2, y + h / 2], radius=int(5 * s), outline=255, width=lw(s))
    d.line([(x - w / 2 + 8 * s, y - h / 2), (x - w / 2 + 8 * s, y + h / 2)], fill=255, width=lw(s))


def cartridge(d, x, y, s):
    w, h = 62 * s, 50 * s
    d.rounded_rectangle([x - w / 2, y - h / 2, x + w / 2, y + h / 2 - 12 * s], radius=int(7 * s), outline=255, width=lw(s))
    d.rounded_rectangle([x - w / 2 + 5 * s, y + h / 2 - 16 * s, x + w / 2 - 5 * s, y + h / 2], radius=int(4 * s), outline=255, width=lw(s))
    d.rounded_rectangle([x - 20 * s, y - h / 2 + 7 * s, x + 20 * s, y + 4 * s], radius=int(3 * s), outline=255, width=lw(s))


def umd(d, x, y, s):
    w, h = 52 * s, 54 * s
    d.rounded_rectangle([x - w / 2, y - h / 2, x + w / 2, y + h / 2], radius=int(14 * s), outline=255, width=lw(s))
    d.ellipse([x - 15 * s, y - 4 * s, x + 15 * s, y + 26 * s - 4 * s], outline=255, width=lw(s))


def caddy(d, x, y, s):
    w = 58 * s
    d.rounded_rectangle([x - w / 2, y - w / 2, x + w / 2, y + w / 2], radius=int(5 * s), outline=255, width=lw(s))
    d.arc([x - 22 * s, y, x + 22 * s, y + 44 * s], 180, 360, fill=255, width=lw(s))


def pad(d, x, y, s, grips=True, stick=False, sticks=False):
    """A generic controller: a body with handles, a cross and four buttons."""
    w, h = 80 * s, 36 * s
    d.rounded_rectangle([x - w / 2, y - h / 2, x + w / 2, y + h / 2], radius=int(16 * s), outline=255, width=lw(s))
    if grips:
        for side in (-1, 1):
            cx = x + side * 28 * s
            d.ellipse([cx - 13 * s, y + 4 * s, cx + 13 * s, y + 34 * s], outline=255, width=lw(s))
    cx, cy = x - 22 * s, y - 2 * s
    d.line([(cx - 7 * s, cy), (cx + 7 * s, cy)], fill=255, width=lw(s))
    d.line([(cx, cy - 7 * s), (cx, cy + 7 * s)], fill=255, width=lw(s))
    bx, by = x + 22 * s, y - 2 * s
    for dx, dy in ((0, -6), (6, 0), (0, 6), (-6, 0)):
        r = 2.6 * s
        d.ellipse([bx + dx * s - r, by + dy * s - r, bx + dx * s + r, by + dy * s + r], fill=255)
    if stick:
        d.ellipse([x - 6 * s, y + 2 * s, x + 6 * s, y + 14 * s], outline=255, width=lw(s))
    if sticks:
        for side in (-1, 1):
            cx = x + side * 9 * s
            d.ellipse([cx - 5 * s, y + 3 * s, cx + 5 * s, y + 13 * s], outline=255, width=lw(s))


def handheld(d, x, y, s):
    """A wide handheld with a screen between its controls."""
    w, h = 96 * s, 40 * s
    d.rounded_rectangle([x - w / 2, y - h / 2, x + w / 2, y + h / 2], radius=int(18 * s), outline=255, width=lw(s))
    d.rectangle([x - 26 * s, y - 13 * s, x + 26 * s, y + 13 * s], outline=255, width=lw(s))
    cx = x - 37 * s
    d.line([(cx - 6 * s, y), (cx + 6 * s, y)], fill=255, width=lw(s))
    d.line([(cx, y - 6 * s), (cx, y + 6 * s)], fill=255, width=lw(s))
    bx = x + 37 * s
    for dx, dy in ((0, -5), (5, 0), (0, 5), (-5, 0)):
        r = 2.2 * s
        d.ellipse([bx + dx * s - r, y + dy * s - r, bx + dx * s + r, y + dy * s + r], fill=255)


def star(d, x, y, s):
    pts = []
    for i in range(10):
        r = (26 if i % 2 == 0 else 11) * s
        a = -math.pi / 2 + i * math.pi / 5
        pts.append((x + r * math.cos(a), y + r * math.sin(a)))
    d.polygon(pts, outline=255, width=lw(s))


def card(d, x, y, s):
    """A small tall game card with its label and the arrow under it."""
    w, h = 40 * s, 52 * s
    d.rounded_rectangle([x - w / 2, y - h / 2, x + w / 2, y + h / 2], radius=int(6 * s), outline=255, width=lw(s))
    d.rounded_rectangle([x - 14 * s, y - 20 * s, x + 14 * s, y + 12 * s], radius=int(3 * s), outline=255, width=lw(s))
    d.polygon([(x - 5 * s, y + 16 * s), (x + 5 * s, y + 16 * s), (x, y + 22 * s)], outline=255, width=lw(s))


def wand(d, x, y, s):
    """A slim remote held upright: a cross, a round button and two small ones."""
    w, h = 24 * s, 76 * s
    d.rounded_rectangle([x - w / 2, y - h / 2, x + w / 2, y + h / 2], radius=int(6 * s), outline=255, width=lw(s))
    cy = y - 22 * s
    d.line([(x - 6 * s, cy), (x + 6 * s, cy)], fill=255, width=lw(s))
    d.line([(x, cy - 6 * s), (x, cy + 6 * s)], fill=255, width=lw(s))
    d.ellipse([x - 5 * s, y - 7 * s, x + 5 * s, y + 3 * s], outline=255, width=lw(s))
    for dy in (16, 26):
        r = 2.6 * s
        d.ellipse([x - r, y + dy * s - r, x + r, y + dy * s + r], fill=255)


SYSTEMS = {
    "PSX": (51, [disc, jewel, lambda d, x, y, s: pad(d, x, y, s), star]),
    "N64": (52, [cartridge, lambda d, x, y, s: pad(d, x, y, s, stick=True), star, cartridge]),
    "PSP": (53, [umd, handheld, star, umd]),
    "DC": (54, [disc, caddy, lambda d, x, y, s: pad(d, x, y, s, grips=False), star]),
    "SWITCH": (56, [card, handheld, star, card]),
    "PS2": (57, [disc, keep, lambda d, x, y, s: pad(d, x, y, s, sticks=True), star]),
    "WII": (58, [disc, wand, keep, star]),
    "GC": (55, [small_disc, keep, lambda d, x, y, s: pad(d, x, y, s, stick=True), star]),
}


def make(out, key):
    seed, kinds = SYSTEMS[key]
    s = SS
    image = Image.new("L", (SIZE * s, SIZE * s), 0)
    d = ImageDraw.Draw(image)
    rng = random.Random(seed)
    for row in range(SIZE // STEP + 2):
        for col in range(SIZE // STEP + 2):
            x = (col * STEP + (STEP // 2 if row % 2 else 0) + rng.randint(-14, 14)) * s
            y = (row * STEP + rng.randint(-14, 14)) * s
            kinds[(row * 3 + col * 5) % len(kinds)](d, x, y, 0.9 * s)
    image = image.resize((SIZE, SIZE), Image.LANCZOS)
    image = image.point(lambda v: (v // 17) * 17)
    image.save(out, optimize=True)


if __name__ == "__main__":
    folder = Path(sys.argv[1])
    for key in sys.argv[2:] or SYSTEMS:
        make(folder / f"{key}.png", key)
        print("wrote", folder / f"{key}.png")
