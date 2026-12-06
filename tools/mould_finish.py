"""The moulded finish D-Slot's own shells share (tools/ds-mould and
tools/disc-mould), after photos of the real cartridges: a pebbled grain,
each pebble lit from the top left, the shell's rounded rim bright along the
top and dark underneath, and the label well's lip in shadow at its top and
catching the light at its bottom. Everything is shading around the neutral
grey the game's colour is blended onto; no maker's marks or logos.
"""
import random

from PIL import Image, ImageChops, ImageDraw, ImageFilter


def _lit(img, edge, top, bottom):
    """An edge band shaded: `top` added where it is high on the shell,
    `bottom` where it is low (negative darkens)."""
    down = Image.linear_gradient("L").resize(img.size)
    for share, amount in ((ImageChops.invert(down), top), (down, bottom)):
        part = ImageChops.multiply(edge, share).point(lambda v: v * abs(amount) // 255)
        img = ImageChops.add(img, part) if amount > 0 else ImageChops.subtract(img, part)
    return img


def finish(body, outline, well, k, pebble=0.42, smooth=None, seed=11):
    """`body` (an L image at scale k) with the finish; `outline` is the
    shell's mask and `well` its label well's. `smooth` is a mask of parts
    that take no grain (a disc behind its window)."""
    w, h = body.size
    plain = body.copy()
    lip = ImageChops.subtract(well.filter(ImageFilter.MaxFilter(2 * k + 1)), well)
    lip = lip.filter(ImageFilter.GaussianBlur(k * 0.45))
    body = _lit(body, lip, -46, 58)
    rim = ImageChops.subtract(outline, outline.filter(ImageFilter.MinFilter(4 * k + 1)))
    rim = rim.filter(ImageFilter.GaussianBlur(k * 1.2))
    body = _lit(body, rim, 34, -30)
    rnd = random.Random(seed)
    noise = Image.new("L", (w, h))
    noise.putdata([rnd.randint(0, 255) for _ in range(w * h)])
    pebbles = noise.filter(ImageFilter.GaussianBlur(k * 0.45))
    emboss = ImageChops.subtract(pebbles, ImageChops.offset(pebbles, k // 2 + 1, k // 2 + 1), 1.0, 128)
    body = ImageChops.add(body, emboss.point(lambda v: 128 + round((v - 128) * pebble)), 1.0, -128)
    down = Image.linear_gradient("L").resize(body.size)
    body = ImageChops.add(body, down.point(lambda v: 128 + (128 - v) // 10), 1.0, -128)
    if smooth is not None:
        body.paste(plain, (0, 0), smooth)
    return body


def arrow(body, cx, cy, half, k):
    """The small engraved arrow under a card's label, pointing at the
    slot: darker than the shell, its lower edges lit."""
    d = ImageDraw.Draw(body)
    pts = [((cx - half) * k, (cy - half / 2) * k), ((cx + half) * k, (cy - half / 2) * k), (cx * k, (cy + half / 2) * k)]
    base = body.getpixel((int(cx * k), int((cy - half) * k)))
    d.polygon(pts, fill=max(0, base - 26))
    d.line([pts[1], pts[2], pts[0]], fill=min(255, base + 38), width=max(1, k // 2))
    d.line([pts[0], pts[1]], fill=max(0, base - 48), width=max(1, k // 2))
    return body
