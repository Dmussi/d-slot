"""python3 tools/gotx/test_fetch.py: the parser on a post shaped as the
site's (December 2026's headings and "Console:" lists)."""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
import fetch  # noqa: E402

POST = {
    "date": "2026-12-01T11:00:00",
    "link": "https://retrohandhelds.gg/game-of-the-month-december-2026/",
    "title": {"rendered": "Game of the Month: Everything You Wished For (and More!)"},
    "content": {"rendered": """
<p>GotX is the Retro Handheld Discord&#8217;s version of a book club.</p>
<h2 class="wp-block-heading">What is GotX?</h2>
<p>GotX is short for &#8220;Games of the X&#8221;.</p>
<h2 class="wp-block-heading">Game of the Month (Pre-1996) &#8211; Secret of Mana</h2>
<figure><img src="x.jpg"/></figure>
<ul><li>Console: SNES, Switch, PS4</li><li>Developer: Square</li></ul>
<h2 class="wp-block-heading">Game of the Month (1996-2001) &#8211; Wario Land II</h2>
<ul><li>Console: GBC</li></ul>
<h2 class="wp-block-heading">Game of the Month (2002 and Later) &#8211; Castlevania: Portrait of Ruin</h2>
<ul><li><strong>Console:</strong> DS, Switch, PC</li></ul>
<h2 class="wp-block-heading">Game of the Quarter &#8211; Xenogears</h2>
<ul><li>Console: PlayStation</li></ul>
<h2 class="wp-block-heading">Game of the Week, aka RetroBits</h2>
<figure><figcaption>RoboCop</figcaption></figure>
"""},
}


def main():
    got = fetch.gotx(POST)
    assert got["month"] == "2026-12", got["month"]
    assert got["headline"] == "Everything You Wished For (and More!)", got["headline"]
    assert [(p["kind"], p["label"], p["title"], p["consoles"]) for p in got["picks"]] == [
        ("GotM", "Pre-1996", "Secret of Mana", ["SNES", "Switch", "PS4"]),
        ("GotM", "1996-2001", "Wario Land II", ["GBC"]),
        ("GotM", "2002 and Later", "Castlevania: Portrait of Ruin", ["DS", "Switch", "PC"]),
        ("GotQ", "", "Xenogears", ["PlayStation"]),
    ], got["picks"]
    # Older posts' headings.
    old = fetch.picks("<h2>GotM (released 1995 or earlier) &#8211; E.V.O. Search for Eden</h2>"
                      "<ul><li>Platform: SNES</li></ul><h2>RPGotQ - Lufia II</h2>")
    assert [(p["kind"], p["title"]) for p in old] == [("GotM", "E.V.O. Search for Eden"), ("GotQ", "Lufia II")], old
    print("ok")


if __name__ == "__main__":
    main()
