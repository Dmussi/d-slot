#!/usr/bin/env python3
"""D-Slot's moulds for the systems played in other apps that came after the
DS and 3DS: the Nintendo 64's cartridge and the disc systems' cases, drawn
from code like tools/ds-mould. Each mould gets what a row of
crates/dslot-ui/src/home_art.rs needs: the neutral front shell the game's
colour is blended onto (with its label well), the back shell's outline, the
board with and without its battery (a disc on its tray for the disc
systems: nobody solders a chip to a CD) and the chip. No maker's marks,
logos or trademarks anywhere.

    python3 tools/disc-mould/make.py [psx n64 psp dc gc]

writes assets/home/<mould>_* and prints each mould's label well,
footprints and title chip for its row in home_art.rs.
"""
import math
import random
import sys
from pathlib import Path

from PIL import Image, ImageChops, ImageDraw, ImageFilter, ImageFont

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "assets" / "home"
FONT = ROOT / "crates" / "dslot-ui" / "assets" / "label.ttf"

W = 312                  # HOME_CART_W
K = 3                    # FRONT_K and BOARD_K
SS = 4                   # supersampling for outlines
NEUTRAL = 128


# ------------------------------------------------------------- shapes ---

def rounded(d, box, r, fill):
    d.rounded_rectangle(box, radius=r, fill=fill)


def jewel_shape(d, s, h):
    """A CD jewel case seen from the front: square corners barely eased."""
    rounded(d, [0, 0, W * s - 1, h * s - 1], 3 * s, 255)


def keep_shape(d, s, h):
    """A slim DVD-style keep case: softly rounded corners."""
    rounded(d, [0, 0, W * s - 1, h * s - 1], 12 * s, 255)


def umd_shape(d, s, h):
    """The UMD's shell: a broad rounded top, small corners at the bottom
    (the end that goes into the slot)."""
    r_top, r_bot = 64 * s, 12 * s
    w, hh = W * s, h * s
    d.rounded_rectangle([0, 0, w - 1, hh - 1], radius=r_bot, fill=255)
    # cut the top corners round with the bigger radius
    d.rectangle([0, 0, w - 1, r_top], fill=0)
    d.rounded_rectangle([0, 0, w - 1, 2 * r_top], radius=r_top, fill=255)


def caddy_shape(d, s, h):
    """A disc caddy: a squarish shell with eased corners."""
    rounded(d, [0, 0, W * s - 1, h * s - 1], 10 * s, 255)


def n64_shape(d, s, h):
    """A cartridge with a broad top and grips, narrowing a little for the
    part that goes into the slot (no maker's marks)."""
    w = W * s
    step = 150 * s           # where the sides step in
    inset = 14 * s
    d.rounded_rectangle([0, 0, w - 1, step + 20 * s], radius=18 * s, fill=255)
    d.rounded_rectangle([inset, step - 10 * s, w - 1 - inset, h * s - 1], radius=10 * s, fill=255)
    # the shoulders: a smooth slope from the top's width to the narrow part
    for side in (0, 1):
        pts = []
        for i in range(17):
            t = i / 16
            x = inset * (1 - math.cos(t * math.pi / 2))
            y = step + 20 * s * t
            pts.append((w - 1 - x, y) if side else (x, y))
        edge = (w - 1 - inset, step + 20 * s) if side else (inset, step + 20 * s)
        corner = (w - 1, step + 20 * s) if side else (0, step + 20 * s)
        d.polygon([(w - 1 if side else 0, step)] + pts + [edge, corner], fill=0)
        d.polygon([(w - 1 - inset if side else inset, step)] + pts[::-1], fill=255)


# ----------------------------------------------------------- moulds ---

MOULDS = {
    # PlayStation: a jewel case, the cover under its clear front, the hinge's spine on the left.
    "psx": dict(h=276, shape=jewel_shape, well=(30, 8, 274, 260), spine=22, kind="jewel"),
    # Nintendo 64: a grey cartridge, its label in a deep well, grips on the sides.
    "n64": dict(h=236, shape=n64_shape, well=(40, 16, 232, 132), kind="cart"),
    # PSP: a UMD shell, its label on the broad top, the disc behind a round window.
    "psp": dict(h=300, shape=umd_shape, well=(46, 20, 220, 104), window=(156, 206, 76), kind="umd"),
    # Dreamcast: a disc caddy, the cover above a half-moon window on the disc.
    "dc": dict(h=300, shape=caddy_shape, well=(22, 14, 268, 168), window=(156, 300, 104), kind="caddy"),
    # GameCube: a slim keep case for its small disc, the cover filling its sleeve.
    "gc": dict(h=316, shape=keep_shape, well=(26, 10, 274, 296), spine=16, kind="keep"),
}


def mask(name, k=K):
    m = MOULDS[name]
    s = k * SS
    img = Image.new("L", (W * s, m["h"] * s), 0)
    m["shape"](ImageDraw.Draw(img), s, m["h"])
    return img.resize((W * k, m["h"] * k), Image.LANCZOS)


def grain(size, amount, seed):
    rnd = random.Random(seed)
    g = Image.new("L", size)
    g.putdata([128 + rnd.randint(-amount, amount) for _ in range(size[0] * size[1])])
    return g.filter(ImageFilter.GaussianBlur(0.7))


def well_mask(name, k=K, grow=0):
    m = MOULDS[name]
    x, y, w, h = m["well"]
    img = Image.new("L", (W * k, m["h"] * k), 0)
    r = 10 if m["kind"] == "cart" else (16 if m["kind"] == "umd" else 2)
    ImageDraw.Draw(img).rounded_rectangle(
        [(x - grow) * k, (y - grow) * k, (x + w + grow) * k - 1, (y + h + grow) * k - 1], radius=r * k, fill=255)
    return img


def relief(name):
    """The shell's light and shade around NEUTRAL, as an L image at K."""
    m = MOULDS[name]
    w, h = W * K, m["h"] * K
    body = Image.new("L", (w, h), NEUTRAL)
    d = ImageDraw.Draw(body)
    out = mask(name)
    # a lit top-left rim and a shaded bottom-right one
    edge = ImageChops.subtract(out, out.filter(ImageFilter.MinFilter(2 * K + 1)))
    lit = Image.linear_gradient("L").rotate(90).resize((w, h))
    body = ImageChops.add(body, ImageChops.multiply(edge, ImageChops.invert(lit)).point(lambda v: v * 40 // 255))
    body = ImageChops.subtract(body, ImageChops.multiply(edge, lit).point(lambda v: v * 50 // 255))
    d = ImageDraw.Draw(body)
    kind = m["kind"]
    if kind in ("jewel", "keep"):
        sp = m["spine"]
        # the spine: a strip with fine ridges, the hinge's knuckles at each end
        d.rectangle([0, 0, sp * K, h], fill=NEUTRAL - 14)
        for x in range(4, sp - 2, 3):
            d.line([(x * K, 18 * K), (x * K, h - 18 * K)], fill=NEUTRAL - 34, width=K)
            d.line([(x * K + K, 18 * K), (x * K + K, h - 18 * K)], fill=NEUTRAL + 10, width=1)
        if kind == "jewel":
            for y0 in (2, m["h"] - 16):
                d.rounded_rectangle([2 * K, y0 * K, (sp + 4) * K, (y0 + 14) * K], radius=3 * K, fill=NEUTRAL + 18)
        d.line([(sp * K, 0), (sp * K, h)], fill=NEUTRAL - 50, width=K)
    if kind == "cart":
        # grips: grooves on both sides of the label, and a seam lower down
        for x0 in (8, W - 32):
            for i in range(9):
                y = (26 + i * 12) * K
                d.line([(x0 * K, y), ((x0 + 24) * K, y)], fill=NEUTRAL - 40, width=2 * K)
                d.line([(x0 * K, y + 2 * K), ((x0 + 24) * K, y + 2 * K)], fill=NEUTRAL + 26, width=K)
        d.line([(24 * K, 196 * K), ((W - 24) * K, 196 * K)], fill=NEUTRAL - 36, width=K)
        d.line([(24 * K, 197 * K), ((W - 24) * K, 197 * K)], fill=NEUTRAL + 20, width=K)
    if kind in ("umd", "caddy"):
        cx, cy, r = m["window"]
        # the window: a dark recess with the disc's rings showing through
        win = Image.new("L", (w, h), 0)
        wd = ImageDraw.Draw(win)
        wd.ellipse([(cx - r) * K, (cy - r) * K, (cx + r) * K, (cy + r) * K], fill=255)
        win = ImageChops.multiply(win, out)
        win = ImageChops.subtract(win, well_mask(name, grow=6))
        disc = Image.new("L", (w, h), 70)
        dd = ImageDraw.Draw(disc)
        for i, rr in enumerate(range(r - 4, 10, -6)):
            dd.ellipse([(cx - rr) * K, (cy - rr) * K, (cx + rr) * K, (cy + rr) * K],
                       outline=96 + (i % 3) * 18, width=K)
        hub = 18 if kind == "umd" else 22
        dd.ellipse([(cx - hub) * K, (cy - hub) * K, (cx + hub) * K, (cy + hub) * K], fill=40)
        # a soft sheen across the disc
        sheen = Image.linear_gradient("L").rotate(45, expand=False).resize((w, h)).point(lambda v: abs(v - 128) // 3)
        disc = ImageChops.add(disc, ImageChops.invert(sheen).point(lambda v: max(0, v - 200)))
        body = Image.composite(disc, body, win)
        ring = ImageChops.subtract(win.filter(ImageFilter.MaxFilter(2 * K + 1)), win)
        body = ImageChops.subtract(body, ring.point(lambda v: v * 60 // 255))
        if kind == "umd":
            # the UMD's two small slide notches along the bottom edge
            for x in (48, W - 64):
                d = ImageDraw.Draw(body)
                d.rectangle([x * K, (m["h"] - 14) * K, (x + 16) * K, (m["h"] - 4) * K], fill=NEUTRAL - 30)
    # the well's rim: shaded at the top, lit at the bottom
    inner = well_mask(name)
    rim = ImageChops.subtract(well_mask(name, grow=2), inner)
    body = ImageChops.subtract(body, ImageChops.multiply(rim, ImageChops.invert(Image.linear_gradient("L").resize((w, h)))).point(lambda v: v * 70 // 255))
    body = ImageChops.add(body, ImageChops.multiply(rim, Image.linear_gradient("L").resize((w, h))).point(lambda v: v * 40 // 255))
    body = ImageChops.add(body, grain((w, h), 4, 11), 1.0, -128)
    body.paste(NEUTRAL, (0, 0), inner)
    return body


def neutral(name):
    m = MOULDS[name]
    body = relief(name)
    alpha = mask(name)
    rgba = Image.merge("RGBA", [body, body, body, alpha])
    rgba.save(OUT / f"{name}_neutral.png", optimize=True)


def layout(name):
    """Footprints and title chip, in logical pixels."""
    h = MOULDS[name]["h"]
    fy = round(h * 0.62)
    footprints = [(40.0, float(fy), 104.0, 52.0), (168.0, float(fy), 104.0, 52.0)]
    title = (100.0, float(round(h * 0.36)), 112.0, 31.0)
    return footprints, title


def board(name, battery):
    m = MOULDS[name]
    h = m["h"]
    w, hh = W * K, h * K
    img = Image.new("RGBA", (w, hh), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    footprints, (tx, ty, tw, th) = layout(name)
    silk = (238, 240, 232)
    f = ImageFont.truetype(str(FONT), 9 * K)
    if m["kind"] == "cart":
        green, dark, trace = (58, 154, 60), (34, 104, 38), (78, 176, 80)
        gold = (226, 174, 40)
        x0, y0, x1, y1 = 22 * K, 24 * K, (W - 22) * K, (h - 6) * K
        d.rounded_rectangle([x0, y0, x1, y1], radius=8 * K, fill=green, outline=dark, width=2 * K)
        rnd = random.Random(5)
        for _ in range(40):
            vx, vy = rnd.randint(36, W - 36) * K, rnd.randint(40, h - 50) * K
            d.ellipse([vx - 2 * K, vy - 2 * K, vx + 2 * K, vy + 2 * K], fill=dark)
        for i in range(25):
            x = (40 + i * 9.6) * K
            d.line([(x, (h - 46) * K), (x, (h - 30) * K)], fill=trace, width=K + 1)
            d.rounded_rectangle([x - 3 * K, (h - 30) * K, x + 3 * K, (h - 10) * K], radius=K, fill=gold)
        d.text((30 * K, 34 * K), f"P/N {name.upper()}-SLOT", font=f, fill=silk)
        d.text((30 * K, 46 * K), "REV 1", font=f, fill=silk)
    else:
        # the tray, and the disc on it
        tray = mask(name).filter(ImageFilter.GaussianBlur(4 * K)).point(lambda v: 255 if v > 235 else 0)
        img.paste((46, 48, 54, 255), (0, 0), tray)
        cx, cy = W / 2, h / 2
        r = min(W, h) / 2 - 14
        for i in range(int(r), 0, -1):
            t = i / r
            if t < 0.16:
                col = (40, 42, 48, 0) if t < 0.07 else (210, 212, 218, 255)
            else:
                v = int(190 + 40 * math.sin(t * 40) * 0.25 + 30 * t)
                col = (min(255, v), min(255, v + 2), min(255, v + 8), 255)
            d.ellipse([(cx - i) * K, (cy - i) * K, (cx + i) * K, (cy + i) * K], fill=col)
        d.ellipse([(cx - r) * K, (cy - r) * K, (cx + r) * K, (cy + r) * K], outline=(150, 152, 160, 255), width=K)
    # footprints and the title chip's pads, where the board's chips sit
    for fx, fy, fw, fh in footprints:
        for i in range(14):
            px = (fx + 6 + i * (fw - 12) / 13) * K
            for py in (fy - 6, fy + fh + 1):
                d.rectangle([px - 2 * K, py * K, px + 2 * K, (py + 5) * K], fill=silk)
        d.rectangle([fx * K, fy * K, (fx + fw) * K, (fy + fh) * K], outline=silk, width=K)
    for i in range(8):
        px = (tx + 8 + i * (tw - 16) / 7) * K
        for py in (ty - 5, ty + th + 1):
            d.rectangle([px - 2 * K, py * K, px + 2 * K, (py + 4) * K], fill=silk)
    bx, by = W - 60, round(h * 0.2)
    if battery:
        br = 16
        d.ellipse([(bx - br) * K, (by - br) * K, (bx + br) * K, (by + br) * K],
                  fill=(186, 188, 192), outline=(120, 122, 126), width=2 * K)
        d.text((bx * K, by * K), "+", font=f, fill=(90, 90, 96), anchor="mm")
    else:
        for dx in (-12, 12):
            d.rectangle([(bx + dx - 4) * K, (by - 6) * K, (bx + dx + 4) * K, (by + 6) * K], fill=silk)
    out = f"{name}_board_battery.png" if battery else f"{name}_board.png"
    img.save(OUT / out, optimize=True)


def trace(mask_img):
    """An outline path for a mask whose rows are each one run."""
    w, h = mask_img.size
    px = mask_img.load()
    left, right = [], []
    for y in range(0, h, 2):
        xs = [x for x in range(w) if px[x, y] > 127]
        if xs:
            left.append((xs[0], y))
            right.append((xs[-1] + 1, y))
    pts = left + right[::-1]
    return "M" + " L".join(f"{x} {y}" for x, y in pts) + " Z"


def shell_svg(name):
    """The back shell: plastic in the mould's outline, a floor inset 8, the
    wall's shade and two posts."""
    h = MOULDS[name]["h"]
    m = mask(name, 1).point(lambda v: 255 if v > 127 else 0)
    floor = m.filter(ImageFilter.MinFilter(17))
    py = 40
    svg = f'''<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {W} {h}" width="{W}" height="{h}">
  <defs><linearGradient id="wallShade" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#000" stop-opacity=".6"/><stop offset=".06" stop-color="#000" stop-opacity="0"/></linearGradient></defs>
  <path d="{trace(m)}" fill="#ff00ff"/>
  <path d="{trace(floor)}" fill="#800080"/>
  <path d="{trace(floor)}" fill="url(#wallShade)"/>
  <circle cx="40" cy="{py}" r="8" fill="#ff00ff" stroke="#400040" stroke-width="1.24"/>
  <circle cx="40" cy="{py}" r="3" fill="#400040"/>
  <circle cx="{W - 40}" cy="{py}" r="8" fill="#ff00ff" stroke="#400040" stroke-width="1.24"/>
  <circle cx="{W - 40}" cy="{py}" r="3" fill="#400040"/>
</svg>
'''
    (OUT / f"{name}_shell.svg").write_text(svg)


def chip_svg(name):
    (OUT / f"{name}_chip.svg").write_text((OUT / "md_chip.svg").read_text())


def make(name):
    neutral(name)
    board(name, False)
    board(name, True)
    shell_svg(name)
    chip_svg(name)
    m = MOULDS[name]
    footprints, title = layout(name)
    print(f'{name}: h {m["h"]}, label well {m["well"]}, footprints {footprints}, title {title}')


if __name__ == "__main__":
    for name in sys.argv[1:] or MOULDS:
        make(name)
