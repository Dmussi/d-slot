"""The systems page's tab icons (D-Slot, Dmussi 2026-12-09): white glyphs
on clear, tinted when drawn. Drawn here, no one's artwork.

    python3 tools/tab-icons/make.py   ->  assets/tabs/{systems,profile,community}.png
"""
from pathlib import Path
from PIL import Image, ImageDraw

SIZE = 96
K = 4  # drawn this much bigger, then smoothed down
OUT = Path(__file__).resolve().parents[2] / "assets" / "tabs"


def canvas():
    im = Image.new("L", (SIZE * K, SIZE * K), 0)
    return im, ImageDraw.Draw(im)


def s(*v):
    return [x * K for x in v]


def save(im, name):
    a = im.resize((SIZE, SIZE), Image.LANCZOS)
    rgba = Image.new("RGBA", (SIZE, SIZE), (255, 255, 255, 0))
    rgba.putalpha(a)
    OUT.mkdir(parents=True, exist_ok=True)
    rgba.save(OUT / f"{name}.png", optimize=True)


def systems():
    # A cartridge: its body with a notched top corner, its label's window.
    im, d = canvas()
    d.rounded_rectangle(s(20, 12, 76, 86), radius=9 * K, fill=255)
    d.polygon(s(62, 6, 82, 6, 82, 26), fill=0)  # the notch
    d.rounded_rectangle(s(29, 34, 67, 72), radius=5 * K, fill=0)
    d.rounded_rectangle(s(34, 39, 62, 67), radius=3 * K, fill=255)
    # Its grip lines over the label.
    for y in (19, 25):
        d.rounded_rectangle(s(30, y, 58, y + 3), radius=1.5 * K, fill=0)
    save(im, "systems")


def profile():
    # A person: a head, and shoulders.
    im, d = canvas()
    d.ellipse(s(31, 10, 65, 44), fill=255)
    d.pieslice(s(14, 50, 82, 118), 180, 360, fill=255)
    d.rectangle(s(14, 84, 82, 96), fill=0)
    save(im, "profile")


def community():
    # Two people, one in front of the other.
    im, d = canvas()
    d.ellipse(s(52, 14, 78, 40), fill=255)
    d.pieslice(s(42, 46, 92, 96), 180, 360, fill=255)
    d.rectangle(s(40, 71, 94, 96), fill=0)
    # The one in front, with a gap round it.
    d.ellipse(s(16, 20, 50, 54), fill=0)
    d.pieslice(s(0, 54, 66, 120), 180, 360, fill=0)
    d.ellipse(s(19, 23, 47, 51), fill=255)
    d.pieslice(s(4, 58, 62, 116), 180, 360, fill=255)
    d.rectangle(s(0, 87, 96, 96), fill=0)
    save(im, "community")


if __name__ == "__main__":
    systems()
    profile()
    community()
    print("wrote", ", ".join(p.name for p in sorted(OUT.glob("*.png"))))
