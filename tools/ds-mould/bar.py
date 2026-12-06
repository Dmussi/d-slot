#!/usr/bin/env python3
"""The Nintendo DS and 3DS slot bars (Dmussi fork), drawn by the PICO-8
bar's code (tools/pico8-mould/bar.py): the same opening, the cards' cut
corner on the right, in the DS's dark grey and the 3DS's light grey.

    python3 tools/ds-mould/bar.py

writes assets/home/slot_{back,front}_{nds,n3ds}{,_dark,_light}.png.
"""
import importlib.util
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location("p8bar", ROOT / "tools" / "pico8-mould" / "bar.py")
bar = importlib.util.module_from_spec(spec)
spec.loader.exec_module(bar)

THEMES = {
    "nds": {
        "": dict(plastic=(66, 66, 70), floor=(28, 28, 31), ink_hi=100, ink_lo=34),
        "_dark": dict(plastic=(46, 48, 53), floor=(24, 25, 28), ink_hi=78, ink_lo=26),
        "_light": dict(plastic=(214, 214, 218), floor=(72, 74, 80), ink_hi=245, ink_lo=160),
    },
    "n3ds": {
        "": dict(plastic=(222, 222, 225), floor=(70, 72, 78), ink_hi=248, ink_lo=168),
        "_dark": dict(plastic=(46, 48, 53), floor=(24, 25, 28), ink_hi=78, ink_lo=26),
        "_light": dict(plastic=(236, 236, 238), floor=(80, 82, 88), ink_hi=252, ink_lo=178),
    },
}

if __name__ == "__main__":
    out = ROOT / "assets" / "home"
    for name, themes in THEMES.items():
        bar.THEMES = themes
        for suffix in themes:
            back, front = bar.build("cut", suffix)
            back.save(out / f"slot_back_{name}{suffix}.png", optimize=True)
            front.save(out / f"slot_front_{name}{suffix}.png", optimize=True)
    print("wrote", out)
