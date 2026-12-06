#!/usr/bin/env python3
"""D-Slot's wordmark, from Montserrat ExtraBold (SIL OFL) outlines: the
About sticker's SVG (crates/dslot-ui/assets/slot-wordmark.svg) and the
splash screen's vector drawable (slot_boot_wordmark_vector.xml).

    python3 tools/ds-mould/wordmark.py FONT.ttf
"""
import sys
from pathlib import Path
from fontTools.ttLib import TTFont
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.boundsPen import BoundsPen
from fontTools.pens.transformPen import TransformPen

ROOT = Path(__file__).resolve().parents[2]
TEXT = "D-Slot"
font = TTFont(sys.argv[1])
if "fvar" in font:
    from fontTools.varLib.instancer import instantiateVariableFont
    font = instantiateVariableFont(font, {"wght": 800})
glyphs = font.getGlyphSet()
cmap = font.getBestCmap()
upm = font["head"].unitsPerEm

def outline(pen_factory):
    x = 0
    for ch in TEXT:
        name = cmap[ord(ch)]
        pen = pen_factory(x)
        glyphs[name].draw(pen)
        x += glyphs[name].width
    return x

# Bounds, y flipped (font y up, SVG y down).
bp = BoundsPen(glyphs)
outline(lambda x: TransformPen(bp, (1, 0, 0, -1, x, 0)))
x0, y0, x1, y1 = bp.bounds
w, h = x1 - x0, y1 - y0
sp = SVGPathPen(glyphs, ntos=lambda v: f"{v:.1f}")
outline(lambda x: TransformPen(sp, (1, 0, 0, -1, x - x0, -y0)))
d = sp.getCommands()

svg = f'''<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {w:.1f} {h:.1f}">
  <!-- D-Slot wordmark: "{TEXT}" in Montserrat ExtraBold (SIL OFL),
       drawn by tools/ds-mould/wordmark.py. -->
  <path fill="#FFFFFF" d="{d}"/>
</svg>
'''
(ROOT / "crates/dslot-ui/assets/slot-wordmark.svg").write_text(svg)

# The splash: the wordmark centred on a 108x72 viewport, 60% of its width.
vw, vh = 108.0, 72.0
scale = vw * 0.6 / w
tx = (vw - w * scale) / 2
ty = (vh - h * scale) / 2
xml = f'''<?xml version="1.0" encoding="utf-8"?>
<!-- D-Slot's splash wordmark: "{TEXT}" in Montserrat ExtraBold (SIL OFL),
     drawn by tools/ds-mould/wordmark.py. -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="960dp"
    android:height="640dp"
    android:viewportWidth="{vw:.0f}"
    android:viewportHeight="{vh:.0f}">
    <group
        android:translateX="{tx:.3f}"
        android:translateY="{ty:.3f}"
        android:scaleX="{scale:.6f}"
        android:scaleY="{scale:.6f}">
        <path
            android:fillColor="#FFFFFF"
            android:pathData="{d}" />
    </group>
</vector>
'''
(ROOT / "android/app/src/main/res/drawable/slot_boot_wordmark_vector.xml").write_text(xml)
print("wordmark", round(w), "x", round(h))
