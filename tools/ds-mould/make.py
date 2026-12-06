#!/usr/bin/env python3
"""slot.'s Nintendo DS and 3DS game card moulds (Dmussi fork), drawn from
code like the PICO-8 cart (tools/pico8-mould/make.py): the neutral front
shell the game's colour is blended onto, the back shell, the board with and
without its battery, and the chip. Their proportions follow the real cards
(35 x 33 mm); the 3DS card keeps its side tab. No maker's marks.

    python3 tools/ds-mould/make.py

writes assets/home/nds_* and assets/home/n3ds_*. The geometry is the
moulds' rows in crates/slot-ui/src/home_art.rs; change both together.
"""
import random
from pathlib import Path

from PIL import Image, ImageChops, ImageDraw, ImageFilter, ImageFont

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "assets" / "home"
FONT = ROOT / "crates" / "slot-ui" / "assets" / "label.ttf"

W, H = 312, 294          # logical size (HOME_CART_W x 33/35)
K = 3                    # FRONT_K and BOARD_K
R = 12                   # corner radius
CUT = 18                 # the top-right corner's chamfer
NOTCH = (22, 40, 7)      # the left edge's notch: top, bottom, depth
TAB = (18, 46, 9)        # the 3DS card's side tab: top, bottom, width
LABEL = (24, 18, 264, 192)          # the label well
WINDOW = (16, 10, 280, 208)         # the recess around it
FOOTPRINTS = [(40.0, 176.0, 104.0, 52.0), (168.0, 176.0, 104.0, 52.0)]
TITLE = (100.0, 100.0, 112.0, 31.0)
NEUTRAL = 128
NAME = "nds"
TABBED = False


def outline(k):
    """The card's silhouette at scale k, antialiased."""
    big = 4
    s = k * big
    m = Image.new("L", (W * s, H * s), 0)
    d = ImageDraw.Draw(m)
    right = W - (TAB[2] if TABBED else 0)
    r, cut = R * s, CUT * s
    d.rounded_rectangle([0, 0, right * s - 1, H * s - 1], radius=r, fill=255)
    d.polygon([(right * s - cut, 0), (right * s, 0), (right * s, cut)], fill=0)
    top, bottom, depth = NOTCH
    d.rectangle([0, top * s, depth * s, bottom * s], fill=0)
    if TABBED:
        t0, t1, tw = TAB
        d.rounded_rectangle([(right - 4) * s, t0 * s, W * s - 1, t1 * s], radius=3 * s, fill=255)
    return m.resize((W * k, H * k), Image.LANCZOS)


def grain(size, amount, seed):
    rnd = random.Random(seed)
    g = Image.new("L", size)
    g.putdata([128 + rnd.randint(-amount, amount) for _ in range(size[0] * size[1])])
    return g.filter(ImageFilter.GaussianBlur(0.7))


def neutral():
    k = K
    w, h = W * k, H * k
    mask = outline(k)
    body = Image.new("L", (w, h))
    bd = ImageDraw.Draw(body)
    for y in range(h):
        t = y / h
        bd.line([(0, y), (w, y)], fill=int(NEUTRAL + 12 - 22 * t))
    body = ImageChops.add(body, grain((w, h), 4, 11), 1.0, -128)
    d = ImageDraw.Draw(body)
    edge = ImageChops.subtract(mask, mask.filter(ImageFilter.MinFilter(2 * k + 1)))
    lit = Image.linear_gradient("L").rotate(180).resize((w, h))
    body.paste(170, (0, 0), ImageChops.multiply(edge, lit))
    body.paste(80, (0, 0), ImageChops.multiply(edge, lit.rotate(180)))
    # The recessed label well.
    x, y, ww, wh = WINDOW
    d.rounded_rectangle([x * k, y * k, (x + ww) * k, (y + wh) * k], radius=6 * k, fill=96)
    d.rounded_rectangle([x * k, y * k, (x + ww) * k, (y + wh) * k], radius=6 * k,
                        outline=70, width=2 * k)
    d.line([((x + 6) * k, (y + wh) * k), ((x + ww - 6) * k, (y + wh) * k)], fill=150, width=k)
    lx, ly, lw, lh = LABEL
    d.rectangle([lx * k, ly * k, (lx + lw) * k - 1, (ly + lh) * k - 1], fill=NEUTRAL)
    # The grip: fine ridges across the bottom.
    for i in range(9):
        yy = (234 + i * 6) * k
        d.line([(36 * k, yy), ((W - 50) * k, yy)], fill=96, width=2 * k)
        d.line([(36 * k, yy + 2 * k), ((W - 50) * k, yy + 2 * k)], fill=150, width=k)
    rgba = Image.merge("RGBA", [body, body, body, mask])
    rgba.save(OUT / f"{NAME}_neutral.png", optimize=True)


def board(battery):
    k = K
    w, h = W * k, H * k
    img = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    green, dark, trace = (58, 154, 60), (34, 104, 38), (78, 176, 80)
    gold, silk = (226, 174, 40), (238, 240, 232)
    x0, y0, x1, y1 = 16 * k, 30 * k, (W - 24) * k, (H - 8) * k
    d.rounded_rectangle([x0, y0, x1, y1], radius=8 * k, fill=green, outline=dark, width=2 * k)
    rnd = random.Random(3)
    # Traces from the fingers up to the footprints.
    for i in range(17):
        x = (40 + i * 13.6) * k
        top = (234 + rnd.randint(0, 20)) * k
        d.line([(x, top), (x, 252 * k)], fill=trace, width=k + 1)
    for _ in range(40):
        vx, vy = rnd.randint(30, 270) * k, rnd.randint(50, 240) * k
        d.ellipse([vx - 2 * k, vy - 2 * k, vx + 2 * k, vy + 2 * k], fill=dark)
    # Edge connector.
    for i in range(17):
        x = (40 + i * 13.6) * k
        d.rounded_rectangle([x - 3 * k, 254 * k, x + 3 * k, 282 * k], radius=k, fill=gold)
    # Footprints: rows of pads above and below each big chip.
    for fx, fy, fw, fh in FOOTPRINTS:
        n = 14
        for i in range(n):
            px = (fx + 6 + i * (fw - 12) / (n - 1)) * k
            for py in (fy - 6, fy + fh + 1):
                d.rectangle([px - 2 * k, py * k, px + 2 * k, (py + 5) * k], fill=silk)
        d.rectangle([fx * k, fy * k, (fx + fw) * k, (fy + fh) * k], outline=silk, width=k)
    # The title chip's pads.
    tx, ty, tw, th = TITLE
    for i in range(8):
        px = (tx + 8 + i * (tw - 16) / 7) * k
        for py in (ty - 5, ty + th + 1):
            d.rectangle([px - 2 * k, py * k, px + 2 * k, (py + 4) * k], fill=silk)
    # Mounting holes and silkscreen.
    for hx in (34, W - 42):
        d.ellipse([(hx - 7) * k, (52 - 7) * k, (hx + 7) * k, (52 + 7) * k], fill=silk)
        d.ellipse([(hx - 4) * k, (52 - 4) * k, (hx + 4) * k, (52 + 4) * k], fill=(20, 20, 20, 255))
    f = ImageFont.truetype(str(FONT), 9 * k)
    d.text((26 * k, 66 * k), f"P/N {NAME.upper()}-SLOT", font=f, fill=silk)
    d.text((26 * k, 78 * k), "REV 1", font=f, fill=silk)
    d.text((28 * k, 240 * k), "1", font=f, fill=silk)
    d.text(((W - 44) * k, 240 * k), "17", font=f, fill=silk)
    if battery:
        bx, by, br = 240, 72, 18
        d.ellipse([(bx - br) * k, (by - br) * k, (bx + br) * k, (by + br) * k],
                  fill=(186, 188, 192), outline=(120, 122, 126), width=2 * k)
        d.ellipse([(bx - br + 6) * k, (by - br + 6) * k, (bx + br - 6) * k, (by + br - 6) * k],
                  outline=(214, 216, 220), width=k)
        d.text((bx * k, by * k), "+", font=f, fill=(90, 90, 96), anchor="mm")
    else:
        bx, by = 240, 72
        for dx in (-14, 14):
            d.rectangle([(bx + dx - 4) * k, (by - 6) * k, (bx + dx + 4) * k, (by + 6) * k], fill=silk)
    name = f"{NAME}_board_battery.png" if battery else f"{NAME}_board.png"
    img.save(OUT / name, optimize=True)


def shell_svg():
    """The back shell: plastic, a floor inset 10, the wall's shade and two posts."""
    def path(inset):
        i = inset
        r, cut = max(R - i / 2, 4), CUT - i / 2
        x1 = (W - (TAB[2] if TABBED else 0)) - i
        return (f"M{i + r} {i} L{x1 - cut} {i} L{x1} {i + cut} L{x1} {H - i - r} "
                f"Q{x1} {H - i} {x1 - r} {H - i} L{i + r} {H - i} Q{i} {H - i} {i} {H - i - r} "
                f"L{i} {i + r} Q{i} {i} {i + r} {i} Z")
    svg = f'''<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {W} {H}" width="{W}" height="{H}">
  <defs><linearGradient id="wallShade" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#000" stop-opacity=".6"/><stop offset=".06" stop-color="#000" stop-opacity="0"/></linearGradient></defs>
  <path d="{path(0)}" fill="#ff00ff"/>
  <path d="{path(8)}" fill="#800080"/>
  <path d="{path(8)}" fill="url(#wallShade)"/>
  <circle cx="34" cy="52" r="8" fill="#ff00ff" stroke="#400040" stroke-width="1.24"/>
  <circle cx="34" cy="52" r="3" fill="#400040"/>
  <circle cx="{W - 42}" cy="52" r="8" fill="#ff00ff" stroke="#400040" stroke-width="1.24"/>
  <circle cx="{W - 42}" cy="52" r="3" fill="#400040"/>
</svg>
'''
    (OUT / f"{NAME}_shell.svg").write_text(svg)


def chip_svg():
    (OUT / f"{NAME}_chip.svg").write_text((OUT / "md_chip.svg").read_text())


def make(name, tabbed):
    global NAME, TABBED
    NAME, TABBED = name, tabbed
    neutral()
    board(False)
    board(True)
    shell_svg()
    chip_svg()


if __name__ == "__main__":
    make("nds", False)
    make("n3ds", True)
    print("wrote", ", ".join(sorted(p.name for p in OUT.glob("n*ds_*"))))
