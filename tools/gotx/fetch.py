"""This month's GotX picks for D-Slot's COMMUNITY tab (Dmussi 2026-12-09).

GotX ("Game of the X") is the Retro Handhelds Discord's game club: each
month its members play a few games together, picked to a theme
(https://retrohandhelds.gg/gotx-what-is-it/). The picks are posted each
month on retrohandhelds.gg; this reads the newest "Game of the Month" post
through the site's WordPress API and writes what D-Slot shows: each pick's
kind, its title and its consoles, with a link back to the post and the
Discord. Nothing else of the post is kept.

    python3 tools/gotx/fetch.py [out.json]     (default: gotx.json)

The GitHub workflow .github/workflows/gotx.yml runs it daily and commits the
file to the `community` branch, which D-Slot downloads.
"""
import html
import json
import re
import sys
from html.parser import HTMLParser

SITE = "https://retrohandhelds.gg"
DISCORD = "https://discord.gg/retrohandhelds"
CATEGORY = "game-of-the-month"

# "Game of the Month (Pre-1996) – Secret of Mana", "Game of the Quarter – Xenogears",
# older posts' "GotM (released 1995 or earlier) – E.V.O. Search for Eden", "RPGotQ – ...".
KINDS = [
    (re.compile(r"\b(game of the month|gotm)\b", re.I), "GotM"),
    (re.compile(r"\b(rpg of the quarter|rpgotq)\b", re.I), "GotQ"),
    (re.compile(r"\b(game of the quarter|gotq)\b", re.I), "GotQ"),
    (re.compile(r"\b(game of the week|gotw|retrobits)\b", re.I), "GotW"),
]
DASH = re.compile(r"\s+[–—-]\s+")
CONSOLE = re.compile(r"^\s*(console|consoles|platform|platforms|system|systems)\s*:\s*(.+)$", re.I)


class Blocks(HTMLParser):
    """The post's headings and list items / paragraphs, as text, in order."""

    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.blocks = []  # (tag, text)
        self.tag = None
        self.text = []

    def handle_starttag(self, tag, attrs):
        if tag in ("h2", "h3", "h4", "li", "p", "figcaption"):
            self.tag, self.text = tag, []
        elif tag == "br" and self.tag:
            self.text.append("\n")

    def handle_endtag(self, tag):
        if self.tag and tag == self.tag:
            text = " ".join("".join(self.text).split())
            if text:
                self.blocks.append((self.tag, text))
            self.tag = None

    def handle_data(self, data):
        if self.tag:
            self.text.append(data)


def kind_of(heading):
    for pattern, kind in KINDS:
        if pattern.search(heading):
            return kind
    return None


def picks(content):
    """Each pick in a post's HTML: kind, label, title, consoles."""
    parser = Blocks()
    parser.feed(content)
    out = []
    current = None
    for tag, text in parser.blocks:
        if tag in ("h2", "h3"):
            current = None
            kind = kind_of(text)
            parts = DASH.split(text, maxsplit=1)
            if kind and len(parts) == 2 and parts[1].strip():
                head, title = parts
                label = ""
                bracket = re.search(r"\(([^)]*)\)", head)
                if bracket:
                    label = bracket.group(1).strip()
                current = {"kind": kind, "label": label, "title": title.strip(), "consoles": []}
                out.append(current)
            continue
        if current is not None and not current["consoles"]:
            m = CONSOLE.match(text)
            if m:
                current["consoles"] = [c.strip() for c in re.split(r",|/|\band\b", m.group(2)) if c.strip()]
    return out


def month_of(date):
    return date[:7] if re.match(r"^\d{4}-\d{2}", date or "") else ""


def headline(title):
    """The post's title without its "Game of the Month:" start."""
    text = html.unescape(re.sub(r"<[^>]+>", "", title or "")).strip()
    return re.sub(r"^(game of the month|gotx|gotm)\s*[:–—-]\s*", "", text, flags=re.I).strip()


def gotx(post):
    """What D-Slot reads, from one post of the WordPress API."""
    return {
        "source": "Retro Handhelds Discord · GotX",
        "month": month_of(post.get("date", "")),
        "headline": headline(post.get("title", {}).get("rendered", "")),
        "article": post.get("link", ""),
        "discord": DISCORD,
        "picks": picks(post.get("content", {}).get("rendered", "")),
    }


def main():
    import requests
    out = sys.argv[1] if len(sys.argv) > 1 else "gotx.json"
    headers = {"User-Agent": "D-Slot GotX (github.com/Dmussi/d-slot)"}
    cats = requests.get(f"{SITE}/wp-json/wp/v2/categories", params={"slug": CATEGORY}, headers=headers, timeout=30)
    cats.raise_for_status()
    category = cats.json()[0]["id"]
    posts = requests.get(f"{SITE}/wp-json/wp/v2/posts", headers=headers, timeout=30, params={
        "categories": category, "per_page": 1, "orderby": "date", "order": "desc",
        "_fields": "date,link,title,content"})
    posts.raise_for_status()
    found = gotx(posts.json()[0])
    if not found["picks"]:
        # The post's shape changed: keep the file as it was, and say so.
        sys.exit(f"No picks found in {found['article']}")
    with open(out, "w", encoding="utf-8") as f:
        json.dump(found, f, ensure_ascii=False, indent=1)
        f.write("\n")
    print(json.dumps(found, ensure_ascii=False, indent=1))


if __name__ == "__main__":
    main()
