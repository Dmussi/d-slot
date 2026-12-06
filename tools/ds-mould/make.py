#!/usr/bin/env python3
"""D-Slot's Nintendo DS and 3DS game card moulds: the neutral front shell
the game's colour is blended onto, the back shell, the board with and
without its battery, and the chip. The fronts come from the two card models
in tools/ds-mould/models, rendered by render_models.py into
tools/ds-mould/renders (outline, relief and label well), stretched to the
real cards' 35 x 33 mm. No maker's marks.

    python3 tools/ds-mould/make.py

writes assets/home/nds_* and assets/home/n3ds_*, and prints each card's
label well for its row in crates/dslot-ui/src/home_art.rs.
"""
import random
import sys
from pathlib import Path

from PIL import Image, ImageChops, ImageDraw, ImageFilter, ImageFont

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from mould_finish import arrow, finish  # noqa: E402

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "assets" / "home"
RENDERS = Path(__file__).resolve().parent / "renders"
FONT = ROOT / "crates" / "dslot-ui" / "assets" / "label.ttf"

W, H = 312, 294          # logical size (HOME_CART_W x 33/35)
K = 3                    # FRONT_K and BOARD_K
FOOTPRINTS = [(40.0, 176.0, 104.0, 52.0), (168.0, 176.0, 104.0, 52.0)]
TITLE = (100.0, 100.0, 112.0, 31.0)
NEUTRAL = 128
NAME = "nds"


def render(kind, k):
    """A model render (renders/<name>_<kind>.png) at scale k."""
    im = Image.open(RENDERS / f"{NAME}_{kind}.png").convert("RGBA")
    return im.resize((W * k, H * k), Image.LANCZOS)


def outline(k):
    """The card's silhouette at scale k, antialiased: the model's own."""
    return render("shade", k).getchannel("A")


def label_well(k):
    """The label well's mask at scale k, and its box in logical pixels."""
    m = render("label", k).getchannel("A").point(lambda v: 255 if v > 127 else 0)
    l, t, r, b = render("label", 1).getchannel("A").point(lambda v: 255 if v > 127 else 0).getbbox()
    return m, (l, t, r - l, b - t)


def grain(size, amount, seed):
    rnd = random.Random(seed)
    g = Image.new("L", size)
    g.putdata([128 + rnd.randint(-amount, amount) for _ in range(size[0] * size[1])])
    return g.filter(ImageFilter.GaussianBlur(0.7))


def neutral():
    k = K
    w, h = W * k, H * k
    mask = outline(k)
    lum = render("shade", k).convert("L")
    # The relief around the shell's middle grey, a little stronger than
    # rendered so it reads at shelf size.
    hist = lum.histogram(mask)
    total, acc, mid = sum(hist), 0, 128
    for v, n in enumerate(hist):
        acc += n
        if acc >= total / 2:
            mid = v
            break
    body = lum.point(lambda v: max(0, min(255, round(NEUTRAL + (v - mid) * 3.0))))
    well, (lx, ly, lw, lh) = label_well(k)
    print(f"{NAME}: label well ({lx}, {ly}, {lw}, {lh})")
    # The shared finish, softer than the Nintendo 64's (a card's plastic
    # is finer), and the arrow under the label that points at the slot.
    body = finish(body, mask, well, k, pebble=0.3)
    strip = H - (ly + lh)
    if strip >= 14:
        body = arrow(body, W / 2, ly + lh + strip / 2, min(9, strip / 2 - 3), k)
    body.paste(NEUTRAL, (0, 0), well)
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


def trace(mask):
    """An outline path for a mask whose rows are each one run: down the left
    edge, then back up the right."""
    w, h = mask.size
    px = mask.load()
    left, right = [], []
    for y in range(0, h, 2):
        xs = [x for x in range(w) if px[x, y] > 127]
        if xs:
            left.append((xs[0], y))
            right.append((xs[-1] + 1, y))
    pts = left + right[::-1]
    return "M" + " L".join(f"{x} {y}" for x, y in pts) + " Z"


def shell_svg():
    """The back shell: plastic in the model's outline, a floor inset 8, the
    wall's shade and two posts."""
    m = outline(1).point(lambda v: 255 if v > 127 else 0)
    floor = m.filter(ImageFilter.MinFilter(17))
    svg = f'''<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {W} {H}" width="{W}" height="{H}">
  <defs><linearGradient id="wallShade" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#000" stop-opacity=".6"/><stop offset=".06" stop-color="#000" stop-opacity="0"/></linearGradient></defs>
  <path d="{trace(m)}" fill="#ff00ff"/>
  <path d="{trace(floor)}" fill="#800080"/>
  <path d="{trace(floor)}" fill="url(#wallShade)"/>
  <circle cx="34" cy="52" r="8" fill="#ff00ff" stroke="#400040" stroke-width="1.24"/>
  <circle cx="34" cy="52" r="3" fill="#400040"/>
  <circle cx="{W - 42}" cy="52" r="8" fill="#ff00ff" stroke="#400040" stroke-width="1.24"/>
  <circle cx="{W - 42}" cy="52" r="3" fill="#400040"/>
</svg>
'''
    (OUT / f"{NAME}_shell.svg").write_text(svg)


def chip_svg():
    (OUT / f"{NAME}_chip.svg").write_text((OUT / "md_chip.svg").read_text())


def make(name):
    global NAME
    NAME = name
    neutral()
    board(False)
    board(True)
    shell_svg()
    chip_svg()


if __name__ == "__main__":
    make("nds")
    make("n3ds")
    print("wrote", ", ".join(sorted(p.name for p in OUT.glob("n*ds_*"))))
