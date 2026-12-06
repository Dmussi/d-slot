#!/usr/bin/env python3
"""The shelves page's pictures (assets/consoles) of the systems D-Slot
draws itself: a plain controller from code, with the system's name and
year under it in the app's own lettering (label.ttf), and a copy with the
lettering in dark ink for light grounds, as make.py's are. No maker's
marks, logos or button symbols.

    python3 tools/consoles/draw.py [PS2 WII]
"""
import sys
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter, ImageFont

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "assets" / "consoles"
FONT = ROOT / "crates" / "dslot-ui" / "assets" / "label.ttf"
INK = (34, 34, 38)
W, H = 450, 480
ART = 300   # the drawing's rows; the lettering goes under it
SS = 4


def shaded(mask, base, lift=26):
    """A flat shape with a soft light from the top left."""
    w, h = mask.size
    img = Image.new("RGBA", (w, h), base + (255,))
    light = Image.linear_gradient("L").resize((w, h)).point(lambda v: 255 - v)
    hi = Image.new("RGBA", (w, h), tuple(min(255, c + lift) for c in base) + (255,))
    img = Image.composite(hi, img, light.point(lambda v: v * 150 // 255))
    edge = Image.new("L", (w, h), 0)
    edge.paste(255, (0, 0), mask)
    inner = edge.filter(ImageFilter.GaussianBlur(3 * SS)).point(lambda v: 255 if v > 200 else v)
    dark = Image.new("RGBA", (w, h), tuple(max(0, c - 34) for c in base) + (255,))
    img = Image.composite(img, dark, inner)
    img.putalpha(mask)
    return img


def pad():
    """A dark two-handled pad: a cross, four plain buttons, two sticks."""
    s = SS
    w, h = W * s, ART * s
    m = Image.new("L", (w, h), 0)
    d = ImageDraw.Draw(m)
    d.rounded_rectangle([40 * s, 40 * s, 410 * s, 200 * s], radius=70 * s, fill=255)
    for cx in (105, 345):
        d.ellipse([(cx - 62) * s, 110 * s, (cx + 62) * s, 290 * s], fill=255)
    for cx in (110, 340):
        d.rounded_rectangle([(cx - 44) * s, 22 * s, (cx + 44) * s, 70 * s], radius=14 * s, fill=255)
    img = shaded(m, (52, 54, 62))
    d = ImageDraw.Draw(img)
    face, deep, lit = (34, 35, 41, 255), (22, 23, 27, 255), (92, 95, 106, 255)
    # the cross
    cx, cy = 112, 112
    d.ellipse([(cx - 44) * s, (cy - 44) * s, (cx + 44) * s, (cy + 44) * s], fill=face)
    d.rounded_rectangle([(cx - 34) * s, (cy - 11) * s, (cx + 34) * s, (cy + 11) * s], radius=4 * s, fill=lit)
    d.rounded_rectangle([(cx - 11) * s, (cy - 34) * s, (cx + 11) * s, (cy + 34) * s], radius=4 * s, fill=lit)
    # four plain buttons
    cx = 338
    d.ellipse([(cx - 44) * s, (cy - 44) * s, (cx + 44) * s, (cy + 44) * s], fill=face)
    for dx, dy in ((0, -25), (25, 0), (0, 25), (-25, 0)):
        d.ellipse([(cx + dx - 11) * s, (cy + dy - 11) * s, (cx + dx + 11) * s, (cy + dy + 11) * s], fill=lit)
    # the two sticks
    for cx in (175, 275):
        d.ellipse([(cx - 34) * s, 138 * s, (cx + 34) * s, 206 * s], fill=deep)
        d.ellipse([(cx - 26) * s, 146 * s, (cx + 26) * s, 198 * s], fill=lit)
        d.ellipse([(cx - 17) * s, 155 * s, (cx + 17) * s, 189 * s], fill=face)
    # two small buttons in the middle
    for cx in (203, 247):
        d.rounded_rectangle([(cx - 13) * s, 96 * s, (cx + 13) * s, 108 * s], radius=5 * s, fill=deep)
    return img.resize((W, ART), Image.LANCZOS)


def wand():
    """A white upright remote: a cross, a round button, a row of three and
    two below, beside a disc."""
    s = SS
    w, h = W * s, ART * s
    img = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    # the disc behind
    dm = Image.new("L", (w, h), 0)
    dd = ImageDraw.Draw(dm)
    cx, cy, r = 300, 160, 128
    dd.ellipse([(cx - r) * s, (cy - r) * s, (cx + r) * s, (cy + r) * s], fill=255)
    dd.ellipse([(cx - 17) * s, (cy - 17) * s, (cx + 17) * s, (cy + 17) * s], fill=0)
    disc = shaded(dm, (214, 220, 228), lift=30)
    d = ImageDraw.Draw(disc)
    d.ellipse([(cx - 44) * s, (cy - 44) * s, (cx + 44) * s, (cy + 44) * s], outline=(170, 178, 190, 255), width=3 * s)
    d.ellipse([(cx - 17) * s, (cy - 17) * s, (cx + 17) * s, (cy + 17) * s], fill=(0, 0, 0, 0))
    img.alpha_composite(disc)
    # the remote
    m = Image.new("L", (w, h), 0)
    ImageDraw.Draw(m).rounded_rectangle([70 * s, 6 * s, 164 * s, 294 * s], radius=16 * s, fill=255)
    body = shaded(m, (236, 238, 242), lift=14)
    d = ImageDraw.Draw(body)
    grey, line = (196, 200, 208, 255), (150, 156, 166, 255)
    cx = 117
    d.rounded_rectangle([(cx - 24) * s, 52 * s, (cx + 24) * s, 68 * s], radius=3 * s, fill=grey, outline=line, width=s)
    d.rounded_rectangle([(cx - 8) * s, 36 * s, (cx + 8) * s, 84 * s], radius=3 * s, fill=grey, outline=line, width=s)
    d.rectangle([(cx - 7) * s, 53 * s, (cx + 7) * s, 67 * s], fill=grey)
    d.ellipse([(cx - 19) * s, 100 * s, (cx + 19) * s, 138 * s], fill=grey, outline=line, width=s)
    for dx in (-27, 0, 27):
        d.ellipse([(cx + dx - 8) * s, 158 * s, (cx + dx + 8) * s, 174 * s], fill=grey, outline=line, width=s)
    for cy in (218, 252):
        d.ellipse([(cx - 13) * s, (cy - 13) * s, (cx + 13) * s, (cy + 13) * s], fill=grey, outline=line, width=s)
    img.alpha_composite(body)
    return img.resize((W, ART), Image.LANCZOS)


SYSTEMS = {
    "PS2": (pad, "PlayStation 2", "2000"),
    "WII": (wand, "Wii", "2006"),
}


def lettering(name, year, colour):
    img = Image.new("RGBA", (W, H - ART), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    size = 86
    while size > 20:
        f = ImageFont.truetype(str(FONT), size)
        if d.textlength(name, font=f) <= W - 16:
            break
        size -= 2
    d.text((W / 2, 62), name, font=f, fill=colour + (255,), anchor="mm")
    d.text((W / 2, 142), year, font=ImageFont.truetype(str(FONT), 40), fill=colour + (255,), anchor="mm")
    return img


def make(key):
    draw, name, year = SYSTEMS[key]
    art = draw()
    for suffix, colour in (("", (255, 255, 255)), ("_ink", INK)):
        img = Image.new("RGBA", (W, H), (0, 0, 0, 0))
        img.alpha_composite(art)
        img.alpha_composite(lettering(name, year, colour), (0, ART))
        img.save(OUT / f"{key}{suffix}.png", optimize=True)
    print("wrote", key)


if __name__ == "__main__":
    for key in sys.argv[1:] or SYSTEMS:
        make(key)
