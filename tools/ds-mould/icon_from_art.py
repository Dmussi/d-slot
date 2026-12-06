#!/usr/bin/env python3
"""D-Slot's launcher icon from finished art (a transparent PNG of the card
in its slot): the adaptive icon's foreground and monochrome layers, and the
legacy square and round icons on D-Slot's indigo.

    python3 tools/ds-mould/icon_from_art.py ART.png android/app/src/main/res
"""
import sys
from pathlib import Path
from PIL import Image, ImageDraw

ART = Image.open(sys.argv[1]).convert("RGBA")
RES = Path(sys.argv[2])
BG = (34, 28, 52, 255)
SS = 4


def placed(size, area):
    """The art centred on a size x size canvas, at most area of its side."""
    canvas = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    scale = min(size * area / ART.width, size * area / ART.height)
    art = ART.resize((round(ART.width * scale), round(ART.height * scale)), Image.LANCZOS)
    canvas.alpha_composite(art, ((size - art.width) // 2, (size - art.height) // 2))
    return canvas


def legacy(size, round_):
    big = size * SS
    bg = Image.new("RGBA", (big, big), (0, 0, 0, 0))
    d = ImageDraw.Draw(bg)
    if round_:
        d.ellipse([0, 0, big - 1, big - 1], fill=BG)
    else:
        d.rounded_rectangle([0, 0, big - 1, big - 1], radius=big * 0.22, fill=BG)
    bg = bg.resize((size, size), Image.LANCZOS)
    bg.alpha_composite(placed(size, 0.78 if round_ else 0.84))
    return bg


nodpi = RES / "drawable-nodpi"
nodpi.mkdir(exist_ok=True)
# Adaptive: 108dp, the middle 72dp always shown (the art inside ~61%).
fg = placed(432, 0.64)
fg.save(nodpi / "ic_dslot_foreground.png", optimize=True)
mono = Image.new("RGBA", fg.size, (255, 255, 255, 0))
mono.putalpha(fg.getchannel("A"))
mono.save(nodpi / "ic_dslot_monochrome.png", optimize=True)
for folder, px in {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}.items():
    legacy(px, False).save(RES / f"mipmap-{folder}" / "ic_launcher.png", optimize=True)
    legacy(px, True).save(RES / f"mipmap-{folder}" / "ic_launcher_round.png", optimize=True)
legacy(512, False).save("/tmp/icon/preview2.png")
print("ok")
