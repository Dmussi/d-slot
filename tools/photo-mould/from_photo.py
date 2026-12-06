#!/usr/bin/env python3
"""Shell renders from a photo of the real cartridge, in place of the model
renders tools/ds-mould and tools/disc-mould start from: the photo already
has the plastic's grain, its lit edges and the well's lip.

    python3 tools/photo-mould/from_photo.py <mould> <photo.png>

writes <mould>_shade.png (the shell, see-through around it, its label
painted over in the shell's own grey so nothing printed on it is kept) and
<mould>_label.png (the label's mask) into that mould's renders folder, and
prints the label's shape for crates/dslot-ui/src/cart.rs label_frame. Then
run the mould's make.py. The photos are Dmussi's own pictures and are not
kept in the repository.
"""
import sys
from pathlib import Path

from PIL import Image, ImageChops, ImageDraw, ImageFilter

ROOT = Path(__file__).resolve().parents[2]
W, K, SS = 312, 3, 3

# In the photo's own pixels: the cartridge's box, the darkest the shell
# gets against the backdrop, and its label (box, corner radius, how far the
# top corners sit under the top's middle, and the cut bottom-left corner).
MOULDS = {
    "n64": dict(h=206, out="disc-mould", box=(83, 46, 1452, 916), dark=95,
                label=(407, 133, 1123, 852), r=47, arch=32, cut=0),
    # The DS card is as dark as the backdrop in places, so its outline is
    # drawn: its box, each corner's radius (top left, top right, bottom
    # right, bottom left) and the notch in its right side.
    "nds": dict(h=294, out="ds-mould", box=(301, 25, 1230, 956), dark=50,
                label=(392, 96, 1132, 822), r=24, arch=0, cut=46,
                outline=dict(box=(303, 27, 1228, 954), radii=(28, 28, 14, 62),
                             cuts=[[(1202, 190), (1240, 190), (1240, 350), (1232, 348), (1202, 318)]])),
    "n3ds": dict(h=294, out="ds-mould", box=(294, 22, 1302, 940), dark=120,
                 label=(378, 100, 1160, 838), r=24, arch=0, cut=0),
}


def label_shape(m, s):
    """The label as a mask the photo's size times s: a rounded box, its top
    arched and its bottom-left corner cut, as label_frame draws it."""
    l, t, r, b = [v * s for v in m["label"]]
    rad, arch, cut = m["r"] * s, m["arch"] * s, m["cut"] * s
    w, h = 1536 * s, 1024 * s
    img = Image.new("L", (w, h), 0)
    ImageDraw.Draw(img).rounded_rectangle([l, t, r - 1, b - 1], radius=rad, fill=255)
    if arch:
        # the top half sheared down by the arch: column x starts
        # arch * u^2 lower (the bottom half keeps its round corners)
        px = img.load()
        for x in range(int(l), int(r)):
            u = 2 * (x + 0.5 - l) / (r - l) - 1
            drop = int(round(arch * u * u))
            if drop:
                for y in range(int((t + b) / 2), int(t) - 1, -1):
                    px[x, y] = px[x, y - drop] if y - drop >= t else 0
    if cut:
        ImageDraw.Draw(img).polygon([(l, b - cut), (l, b), (l + cut, b)], fill=0)
    return img


def drawn_outline(o, s):
    """An outline drawn from its box, corner radii and cuts, the photo's
    size times s."""
    l, t, r, b = [v * s for v in o["box"]]
    img = Image.new("L", (1536 * s, 1024 * s), 0)
    d = ImageDraw.Draw(img)
    d.rectangle([l, t, r, b], fill=255)
    tl, tr, br, bl = [v * s for v in o["radii"]]
    for (cx, cy, rad, x, y) in ((l + tl, t + tl, tl, l, t), (r - tr, t + tr, tr, r - tr, t),
                                (r - br, b - br, br, r - br, b - br), (l + bl, b - bl, bl, l, b - bl)):
        d.rectangle([x, y, x + rad, y + rad], fill=0)
        d.ellipse([cx - rad, cy - rad, cx + rad, cy + rad], fill=255)
    for cut in o["cuts"]:
        d.polygon([(x * s, y * s) for x, y in cut], fill=0)
    return img


def make(name, photo):
    m = MOULDS[name]
    src = Image.open(photo).convert("RGB")
    assert src.size == (1536, 1024), src.size
    lum = src.convert("L")
    x0, y0, x1, y1 = m["box"]
    size = (W * K, m["h"] * K)
    if "outline" in m:
        solid = drawn_outline(m["outline"], SS)
        alpha = solid.crop((x0 * SS, y0 * SS, x1 * SS, y1 * SS)).resize(size, Image.LANCZOS)
    else:
        # The shell against the dark backdrop, down to where it meets the
        # floor; its edge smoothed and taken in a little, so none of the
        # backdrop comes along.
        solid = lum.filter(ImageFilter.GaussianBlur(1.5)).point(lambda v: 255 if v > m["dark"] else 0)
        solid = solid.filter(ImageFilter.MaxFilter(23)).filter(ImageFilter.MinFilter(23))
        ImageDraw.Draw(solid).rectangle([0, y1, 1536, 1024], fill=0)
        ImageDraw.floodfill(solid, (0, 0), 128)
        solid = solid.point(lambda v: 0 if v == 128 else 255)          # holes filled
        solid = solid.filter(ImageFilter.GaussianBlur(4)).point(lambda v: 255 if v > 150 else 0)
        solid = solid.filter(ImageFilter.MinFilter(5)).filter(ImageFilter.GaussianBlur(1.2))
        alpha = solid.crop((x0, y0, x1, y1)).resize(size, Image.LANCZOS)
    label = label_shape(m, SS).crop((x0 * SS, y0 * SS, x1 * SS, y1 * SS)).resize(size, Image.LANCZOS)
    # The label painted over with the shell's middle grey.
    body = lum.crop((x0, y0, x1, y1)).resize(size, Image.LANCZOS)
    shell = ImageChops.subtract(alpha, label)
    hist = body.histogram(shell)
    total, acc, mid = sum(hist), 0, 128
    for v, n in enumerate(hist):
        acc += n
        if acc >= total / 2:
            mid = v
            break
    body.paste(mid, (0, 0), label.filter(ImageFilter.MaxFilter(3)))
    out = ROOT / "tools" / m["out"] / "renders"
    Image.merge("RGBA", [body, body, body, alpha]).save(out / f"{name}_shade.png", optimize=True)
    white = Image.new("L", size, 255)
    Image.merge("RGBA", [white, white, white, label]).save(out / f"{name}_label.png", optimize=True)
    l, t, r, b = m["label"]
    kx, ky = W / (x1 - x0), m["h"] / (y1 - y0)
    print(f"{name}: label box ({(l - x0) * kx:.1f}, {(t - y0) * ky:.1f}, {(r - l) * kx:.1f}, {(b - t) * ky:.1f}), "
          f"radius {m['r'] * kx:.1f}, arch {m['arch'] * ky:.1f}, cut {m['cut'] * kx:.1f}")


if __name__ == "__main__":
    make(sys.argv[1], sys.argv[2])
