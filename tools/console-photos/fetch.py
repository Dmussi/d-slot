#!/usr/bin/env python3
"""D-Slot's photos of the consoles, for the second screen's system page:
Evan Amos's photographs on Wikimedia Commons, which he released into the
public domain. Run by .github/workflows/console-photos.yml (the build
machines can reach Commons); writes assets/consoles/photos/<SHELF>.webp,
PHOTOS.md (each photo's page and licence) and a report of what was found.

Only a file whose Commons record says public domain (or CC0) and names
Evan Amos as its author is taken. systems.json lists, per shelf, the file
names to try in order, and a search whose finds go in the report.
"""
import io
import json
import re
import sys
from collections import deque
from pathlib import Path

import requests
from PIL import Image

HERE = Path(__file__).resolve().parent
OUT = HERE.parents[1] / "assets" / "consoles" / "photos"
API = "https://commons.wikimedia.org/w/api.php"
AGENT = {"User-Agent": "D-Slot console photos (https://github.com/Dmussi/d-slot)"}
WIDTH = 960
SIDE = 640


def info(params):
    params = dict(params, action="query", format="json", prop="imageinfo",
                  iiprop="url|extmetadata|mime", iiurlwidth=WIDTH)
    pages = requests.get(API, params=params, headers=AGENT, timeout=30).json().get("query", {}).get("pages", {})
    found = []
    for page in pages.values():
        ii = (page.get("imageinfo") or [None])[0]
        if not ii:
            continue
        meta = ii.get("extmetadata", {})

        def text(key):
            return re.sub(r"<[^>]+>", "", meta.get(key, {}).get("value", "")).strip()

        found.append(dict(title=page["title"], thumb=ii.get("thumburl") or ii["url"], page=ii.get("descriptionurl", ""),
                          mime=ii.get("mime", ""), licence=text("LicenseShortName"), artist=text("Artist"),
                          index=page.get("index", 0)))
    return sorted(found, key=lambda f: f["index"])


def free(f):
    return (f["licence"].lower() in ("public domain", "cc0", "pd") and "amos" in f["artist"].lower()
            and f["mime"] in ("image/png", "image/jpeg"))


def cut_out(im):
    """A photo on plain white (a JPEG, or a PNG with no clear ground): the
    white reached from the edges becomes clear."""
    im = im.convert("RGBA")
    if im.getchannel("A").getextrema()[0] < 250:
        return im
    w, h = im.size
    px = im.load()
    seen = bytearray(w * h)
    queue = deque()
    for x in range(w):
        queue.append((x, 0))
        queue.append((x, h - 1))
    for y in range(h):
        queue.append((0, y))
        queue.append((w - 1, y))
    while queue:
        x, y = queue.popleft()
        if x < 0 or y < 0 or x >= w or y >= h or seen[y * w + x]:
            continue
        seen[y * w + x] = 1
        p = px[x, y]
        if not (p[0] > 242 and p[1] > 242 and p[2] > 242):
            continue
        px[x, y] = (255, 255, 255, 0)
        queue.extend(((x + 1, y), (x - 1, y), (x, y + 1), (x, y - 1)))
    return im


def save(name, f):
    data = requests.get(f["thumb"], headers=AGENT, timeout=60).content
    im = cut_out(Image.open(io.BytesIO(data)))
    box = im.getchannel("A").getbbox()
    if box:
        im = im.crop(box)
    im.thumbnail((SIDE, SIDE), Image.LANCZOS)
    im.save(OUT / f"{name}.webp", quality=88, method=6)
    return im.size


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    systems = json.loads((HERE / "systems.json").read_text())
    report, credits = [], []
    for name, spec in systems.items():
        chosen = None
        for title in spec.get("files", []):
            hits = [f for f in info({"titles": "File:" + title}) if free(f)]
            if hits:
                chosen = hits[0]
                break
        candidates = []
        if spec.get("search") and chosen is None:
            candidates = info({"generator": "search", "gsrnamespace": 6, "gsrlimit": 30,
                               "gsrsearch": spec["search"]})
        report.append(f"{name}: " + (chosen["title"] if chosen else "NOTHING"))
        for c in candidates:
            report.append(f"    found: {c['title']} | {c['licence']} | {c['artist'][:40]}" + ("" if free(c) else " | not taken"))
        if chosen:
            size = save(name, chosen)
            credits.append(f"- `{name}.webp`: [{chosen['title'][5:]}]({chosen['page']}) by Evan Amos, {chosen['licence'].lower()}.")
            report.append(f"    saved {size[0]}x{size[1]}")
    (HERE / "report.txt").write_text("\n".join(report) + "\n")
    (OUT / "PHOTOS.md").write_text(
        "# Console photos\n\nPhotographs by Evan Amos from Wikimedia Commons, released by him into the\n"
        "public domain; cut out, cropped and resized by tools/console-photos/fetch.py.\n"
        "The consoles' names and designs are their makers'.\n\n" + "\n".join(credits) + "\n")
    print("\n".join(report))


if __name__ == "__main__":
    sys.exit(main())
