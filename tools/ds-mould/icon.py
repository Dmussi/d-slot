#!/usr/bin/env python3
"""D-Slot's launcher icon: a game card sliding into a console slot, in the
cartridge style of slot.'s shelf. Writes the adaptive icon's foreground and
monochrome layers (drawable-nodpi) and the legacy square/round icons."""
import sys
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter, ImageFont

RES = Path(sys.argv[1])
FONT = Path(sys.argv[2])
S = 4  # supersampling
BG = (34, 28, 52)

def card_layer(size, mono=False):
    # Adaptive icons are 108dp with the 72dp middle always shown: draw in a
    # 108-unit square and keep the art inside 18..90.
    k = size * S / 108
    im = Image.new("RGBA", (size * S, size * S), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    def r(x0, y0, x1, y1): return [x0 * k, y0 * k, x1 * k, y1 * k]
    ink = (255, 255, 255, 255)
    # The slot: a dark bar with an opening, at the bottom.
    slot_top = 70
    if not mono:
        d.rounded_rectangle(r(22, slot_top, 86, 86), radius=5 * k, fill=(20, 18, 28, 255))
        d.rounded_rectangle(r(22, slot_top, 86, slot_top + 3), radius=2 * k, fill=(92, 86, 118, 255))
    else:
        d.rounded_rectangle(r(22, slot_top, 86, 86), radius=5 * k, outline=ink, width=int(3 * k))
    # The card: going in, its bottom hidden behind the slot's front lip.
    cx0, cx1, ctop = 36, 72, 22
    card = Image.new("RGBA", im.size, (0, 0, 0, 0))
    c = ImageDraw.Draw(card)
    body = (214, 210, 224, 255) if not mono else ink
    c.rounded_rectangle(r(cx0, ctop, cx1, slot_top + 12), radius=5 * k, fill=body)
    c.polygon([(cx1 * k - 9 * k, ctop * k), (cx1 * k, ctop * k), (cx1 * k, ctop * k + 9 * k)], fill=(0, 0, 0, 0))
    if not mono:
        # Label well and label.
        c.rounded_rectangle(r(cx0 + 4, ctop + 5, cx1 - 4, ctop + 34), radius=3 * k, fill=(150, 144, 170, 255))
        c.rounded_rectangle(r(cx0 + 6, ctop + 7, cx1 - 6, ctop + 32), radius=2 * k, fill=(126, 76, 214, 255))
        f = ImageFont.truetype(str(FONT), int(19 * k))
        c.text(((cx0 + cx1) / 2 * k, (ctop + 20) * k), "D", font=f, fill=(255, 255, 255, 255), anchor="mm")
        # Grip ridges.
        for i in range(4):
            y = ctop + 39 + i * 3.2
            c.line([((cx0 + 7) * k, y * k), ((cx1 - 7) * k, y * k)], fill=(170, 165, 186, 255), width=int(1.2 * k))
    else:
        c.rounded_rectangle(r(cx0 + 6, ctop + 7, cx1 - 6, ctop + 32), radius=2 * k, fill=(0, 0, 0, 0))
    # Hide the part below the slot's top edge (it is inside the console).
    cut = Image.new("L", im.size, 255)
    ImageDraw.Draw(cut).rectangle(r(0, slot_top + 1.5, 108, 108), fill=0)
    card.putalpha(Image.composite(card.getchannel("A"), Image.new("L", im.size, 0), cut))
    if not mono:
        shadow = card.getchannel("A").filter(ImageFilter.GaussianBlur(2.5 * k))
        sh = Image.new("RGBA", im.size, (0, 0, 0, 0)); sh.putalpha(shadow.point(lambda v: v * 0.45))
        im.alpha_composite(sh, (int(1.5 * k), int(2 * k)))
    im.alpha_composite(card)
    if not mono:
        # Motion: two short lines above the card.
        for x in (44, 64):
            d2 = ImageDraw.Draw(im)
            d2.line([(x * k, 12 * k), (x * k, 18 * k)], fill=(150, 140, 200, 200), width=int(2 * k))
    return im.resize((size, size), Image.LANCZOS)

def legacy(size, round_):
    bg = Image.new("RGBA", (size * S, size * S), (0, 0, 0, 0))
    d = ImageDraw.Draw(bg)
    if round_:
        d.ellipse([0, 0, size * S - 1, size * S - 1], fill=BG + (255,))
    else:
        d.rounded_rectangle([0, 0, size * S - 1, size * S - 1], radius=size * S * 0.22, fill=BG + (255,))
    bg = bg.resize((size, size), Image.LANCZOS)
    fg = card_layer(int(size * 108 / 72))
    off = (fg.width - size) // 2
    fg = fg.crop((off, off, off + size, off + size))
    bg.alpha_composite(fg)
    return bg

nodpi = RES / "drawable-nodpi"
nodpi.mkdir(exist_ok=True)
card_layer(432).save(nodpi / "ic_dslot_foreground.png", optimize=True)
card_layer(432, mono=True).save(nodpi / "ic_dslot_monochrome.png", optimize=True)
for folder, px in {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}.items():
    legacy(px, False).save(RES / f"mipmap-{folder}" / "ic_launcher.png", optimize=True)
    legacy(px, True).save(RES / f"mipmap-{folder}" / "ic_launcher_round.png", optimize=True)
legacy(512, False).save("/tmp/icon/preview.png")
print("ok")
