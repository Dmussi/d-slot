#!/usr/bin/env python3
"""D-Slot's moulds for the systems played in other apps that came after the
DS and 3DS: the Nintendo 64's cartridge (rendered from a model of its shell
by render_n64.py, into tools/disc-mould/renders), the PlayStation's,
Dreamcast's and GameCube's discs and the PSP's UMD, drawn from code like
tools/ds-mould. Each mould gets what a row of
crates/dslot-ui/src/home_art.rs needs: the neutral front shell the game's
colour is blended onto (with its label well), the back shell's outline, the
board with and without its battery (a disc on its tray for the disc
systems: nobody solders a chip to a CD) and the chip. A disc's label is its
whole face, from the hub's ring out to the rim; its hole is see-through. No maker's marks,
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


def umd_shape(d, s, h):
    """The UMD's shell: a broad rounded top, small corners at the bottom
    (the end that goes into the slot)."""
    r_top, r_bot = 64 * s, 12 * s
    w, hh = W * s, h * s
    d.rounded_rectangle([0, 0, w - 1, hh - 1], radius=r_bot, fill=255)
    # cut the top corners round with the bigger radius
    d.rectangle([0, 0, w - 1, r_top], fill=0)
    d.rounded_rectangle([0, 0, w - 1, 2 * r_top], radius=r_top, fill=255)


def disc_shape(d, s, h, hole=0.125):
    """A disc as wide as the mould, with its centre hole."""
    w = W * s
    d.ellipse([0, 0, w - 1, h * s - 1], fill=255)
    r = hole * w / 2
    d.ellipse([w / 2 - r, h * s / 2 - r, w / 2 + r, h * s / 2 + r], fill=0)


# ----------------------------------------------------------- moulds ---

RENDERS = Path(__file__).resolve().parent / "renders"

MOULDS = {
    # PlayStation: a 12 cm disc, its picture printed from the hub's ring to the rim.
    "psx": dict(h=312, kind="disc", hole=0.125, hub=0.30),
    # Nintendo 64: the grey cartridge, from the model's renders; its label well
    # is the renders' own (set in make()).
    "n64": dict(h=206, kind="render", well=(0, 0, 0, 0)),
    # PSP: a UMD shell, its label on the broad top, the disc behind a round window.
    "psp": dict(h=300, shape=umd_shape, well=(46, 20, 220, 104), window=(156, 206, 76), kind="umd"),
    # Dreamcast: a 12 cm disc like the PlayStation's.
    "dc": dict(h=312, kind="disc", hole=0.125, hub=0.30),
    # GameCube: its 8 cm disc, so the hub is a bigger part of it.
    "gc": dict(h=312, kind="disc", hole=0.19, hub=0.42),
}
RIM = 0.985  # a disc's label ends just inside its edge


def render(name, kind, k=K):
    """A model render (renders/<name>_<kind>.png) at scale k."""
    m = MOULDS[name]
    return Image.open(RENDERS / f"{name}_{kind}.png").convert("RGBA").resize((W * k, m["h"] * k), Image.LANCZOS)


def ring(name, r0, r1, k=K):
    """A disc's band between two radii (fractions of its own), as a mask."""
    m = MOULDS[name]
    s = k * SS
    w = W * s
    img = Image.new("L", (w, m["h"] * s), 0)
    d = ImageDraw.Draw(img)
    c = w / 2
    d.ellipse([c - r1 * c, c - r1 * c, c + r1 * c, c + r1 * c], fill=255)
    d.ellipse([c - r0 * c, c - r0 * c, c + r0 * c, c + r0 * c], fill=0)
    return img.resize((W * k, m["h"] * k), Image.LANCZOS)


def mask(name, k=K, solid=False):
    """The mould's outline; solid fills a disc's hole (the back shell)."""
    m = MOULDS[name]
    if m["kind"] == "render":
        return render(name, "shade", k).getchannel("A")
    if m["kind"] == "disc":
        return ring(name, 0.0 if solid else m["hole"], 1.0, k)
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
    if m["kind"] == "render":
        well = render(name, "label", k).convert("L").point(lambda v: 255 if v > 127 else 0)
        return arched(well, k)
    if m["kind"] == "disc":
        return ring(name, m["hub"], RIM, k)
    x, y, w, h = m["well"]
    img = Image.new("L", (W * k, m["h"] * k), 0)
    r = 16
    ImageDraw.Draw(img).rounded_rectangle(
        [(x - grow) * k, (y - grow) * k, (x + w + grow) * k - 1, (y + h + grow) * k - 1], radius=r * k, fill=255)
    return img


ARCH = 9  # how far the Nintendo 64 label's top corners sit under its middle


def arch_top(box, x, k):
    """The well's arched top edge at column x: the label's top follows the
    cartridge's own curve, its corners ARCH lower than its middle
    (cart.rs label_frame draws the same curve over the label)."""
    l, t, r, b = box
    u = 2 * (x + 0.5 - l) / (r - l) - 1
    return t + ARCH * k * u * u


def arched(well, k):
    """A rendered well with its top edge arched."""
    box = well.getbbox()
    out = well.copy()
    px = out.load()
    for x in range(box[0], box[2]):
        top = arch_top(box, x, k)
        for y in range(box[1], min(box[3], int(top) + 1)):
            if y + 0.5 < top:
                px[x, y] = 0
    return out


def render_relief(name):
    """A rendered shell's relief around its middle grey, stronger than
    rendered so it reads at shelf size; the label well flat."""
    lum = render(name, "shade").convert("L")
    hist = lum.histogram(mask(name))
    total, acc, mid = sum(hist), 0, 128
    for v, n in enumerate(hist):
        acc += n
        if acc >= total / 2:
            mid = v
            break
    body = lum.point(lambda v: max(0, min(255, round(NEUTRAL + (v - mid) * 3.0))))
    # The model's well is a plain rectangle: plastic goes back over its
    # top, down to the arch, with the well's edge drawn along the arch.
    flat = render(name, "label").convert("L").point(lambda v: 255 if v > 127 else 0)
    well = well_mask(name)
    box = flat.getbbox()
    lip = 3 * K
    px = body.load()
    for x in range(box[0] - lip, box[2] + lip):
        top = arch_top(box, min(max(x, box[0]), box[2] - 1), K)
        plastic = px[x, box[1] - 2 * lip]
        for y in range(box[1] - lip, int(top) + 1):
            px[x, y] = plastic
    w, h = body.size
    down = Image.linear_gradient("L").resize(body.size)   # 0 at the top, 255 at the bottom
    up = ImageChops.invert(down)

    def lit(img, edge, top, bottom):
        """An edge band shaded: `top` added where it is high on the shell,
        `bottom` where it is low (negative darkens)."""
        for share, amount in ((up, top), (down, bottom)):
            part = ImageChops.multiply(edge, share).point(lambda v: v * abs(amount) // 255)
            img = ImageChops.add(img, part) if amount > 0 else ImageChops.subtract(img, part)
        return img

    # The well's lip, as light from above leaves it: its top edge in the
    # lip's shadow, its bottom edge catching the light.
    lip_edge = ImageChops.subtract(well.filter(ImageFilter.MaxFilter(2 * K + 1)), well)
    lip_edge = lip_edge.filter(ImageFilter.GaussianBlur(K * 0.45))
    body = lit(body, lip_edge, -46, 58)
    # The shell's own rounded edge: bright along the top, dark underneath.
    out = mask(name)
    rim = ImageChops.subtract(out, out.filter(ImageFilter.MinFilter(4 * K + 1)))
    rim = rim.filter(ImageFilter.GaussianBlur(K * 1.2))
    body = lit(body, rim, 34, -30)
    # The moulded finish: a pebbled grain, each pebble lit from the top
    # left, and the whole a little brighter towards the top.
    rnd = random.Random(11)
    noise = Image.new("L", (w, h))
    noise.putdata([rnd.randint(0, 255) for _ in range(w * h)])
    pebbles = noise.filter(ImageFilter.GaussianBlur(K * 0.45))
    emboss = ImageChops.subtract(pebbles, ImageChops.offset(pebbles, K // 2 + 1, K // 2 + 1), 1.0, 128)
    body = ImageChops.add(body, emboss.point(lambda v: 128 + round((v - 128) * 0.42)), 1.0, -128)
    body = ImageChops.add(body, down.point(lambda v: 128 + (128 - v) // 10), 1.0, -128)
    body.paste(NEUTRAL, (0, 0), well)
    return body


def disc_relief(name):
    """A disc's face: the clear hub with its stacking ring, a mirror band,
    then the printed side, flat (the label goes there), and the edge."""
    m = MOULDS[name]
    w, h = W * K, m["h"] * K
    hole, hub = m["hole"], m["hub"]
    body = Image.new("L", (w, h), NEUTRAL)
    # two soft highlights across the bare disc, as light fans off a CD
    sheen = Image.new("L", (w, h), 0)
    sd = ImageDraw.Draw(sheen)
    for a in (-55, 125):
        sd.pieslice([-w, -h, 2 * w, 2 * h], a - 16, a + 16, fill=255)
    sheen = sheen.filter(ImageFilter.GaussianBlur(14 * K))
    body = ImageChops.add(body, sheen.point(lambda v: v * 22 // 255))
    body = ImageChops.add(body, grain((w, h), 3, 11), 1.0, -128)
    body.paste(NEUTRAL, (0, 0), well_mask(name))
    # the hub: clear plastic, lighter, between the hole and the print
    mid = hole + (hub - hole) * 0.55
    body.paste(NEUTRAL + 34, (0, 0), ring(name, hole, mid))
    body.paste(NEUTRAL + 62, (0, 0), ring(name, mid, hub))          # the mirror band
    body.paste(NEUTRAL - 26, (0, 0), ring(name, mid - 0.012, mid))  # its inner edge
    body.paste(NEUTRAL + 70, (0, 0), ring(name, hole + (mid - hole) * 0.5, hole + (mid - hole) * 0.5 + 0.012))  # stacking ring
    body.paste(NEUTRAL - 44, (0, 0), ring(name, hole, hole + 0.012))     # the hole's edge
    body.paste(NEUTRAL - 30, (0, 0), ring(name, hub - 0.006, hub))       # where the print starts
    body.paste(NEUTRAL + 40, (0, 0), ring(name, RIM, 1.0))               # the disc's edge
    return body


def relief(name):
    """The shell's light and shade around NEUTRAL, as an L image at K."""
    m = MOULDS[name]
    if m["kind"] == "render":
        return render_relief(name)
    if m["kind"] == "disc":
        return disc_relief(name)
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
    if kind == "umd":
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
        hub = 18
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
    if m["kind"] == "render":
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
    m = mask(name, 1, solid=True).point(lambda v: 255 if v > 127 else 0)
    floor = m.filter(ImageFilter.MinFilter(17))
    py = 40 if MOULDS[name]["kind"] != "disc" else h // 2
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
    m = MOULDS[name]
    if m["kind"] == "render":
        l, t, r, b = render(name, "label", 1).convert("L").point(lambda v: 255 if v > 127 else 0).getbbox()
        m["well"] = (l, t, r - l, b - t)
    if m["kind"] == "disc":
        m["well"] = (0, 0, W, m["h"])
    neutral(name)
    board(name, False)
    board(name, True)
    shell_svg(name)
    chip_svg(name)
    footprints, title = layout(name)
    print(f'{name}: h {m["h"]}, label well {m["well"]}, footprints {footprints}, title {title}')


if __name__ == "__main__":
    for name in sys.argv[1:] or MOULDS:
        make(name)
