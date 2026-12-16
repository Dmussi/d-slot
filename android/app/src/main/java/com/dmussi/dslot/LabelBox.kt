package com.dmussi.dslot

/**
 * Where the label is in a picture of a whole cartridge (ES-DE's
 * "physicalmedia", ScreenScraper's support-2D render), or null when the
 * picture is a label already (Diego 2026-12-15: a Game Boy cart showed a
 * whole cart inside its label well). The plastic is one plain colour, the
 * cart's edge shows it: the label is the biggest block of rows and columns
 * mostly unlike it.
 *
 * [px] is ARGB, [w] x [h]; answers left, top, right, bottom (exclusive).
 */
internal object LabelBox {
    fun find(px: IntArray, w: Int, h: Int): IntArray? {
        if (w < 16 || h < 16 || px.size < w * h) return null
        fun opaque(c: Int) = (c ushr 24) > 128
        // The cart's own outline: transparent around it, or the whole picture.
        var l = w; var t = h; var r = -1; var b = -1
        for (y in 0 until h) for (x in 0 until w) if (opaque(px[y * w + x])) {
            if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > b) b = y
        }
        if (r < l || b < t) return null
        val cw = r - l + 1; val ch = b - t + 1
        // The plastic: the median colour of a band just inside the cart's edge.
        val band = maxOf(2, minOf(cw, ch) / 14)
        val rs = ArrayList<Int>(); val gs = ArrayList<Int>(); val bs = ArrayList<Int>()
        for (y in t..b) for (x in l..r) {
            val edge = x - l < band || r - x < band || y - t < band || b - y < band
            val c = px[y * w + x]
            if (edge && opaque(c)) { rs.add((c shr 16) and 255); gs.add((c shr 8) and 255); bs.add(c and 255) }
        }
        if (rs.size < 16) return null
        rs.sort(); gs.sort(); bs.sort()
        val pr = rs[rs.size / 2]; val pg = gs[gs.size / 2]; val pb = bs[bs.size / 2]
        fun unlike(c: Int): Boolean {
            if (!opaque(c)) return false
            val dr = ((c shr 16) and 255) - pr; val dg = ((c shr 8) and 255) - pg; val db = (c and 255) - pb
            return dr * dr + dg * dg + db * db > 60 * 60
        }
        val rows = IntArray(ch); val cols = IntArray(cw)
        for (y in t..b) for (x in l..r) if (unlike(px[y * w + x])) { rows[y - t]++; cols[x - l]++ }
        // The longest run of rows (columns) where a good part is unlike the plastic.
        fun run(counts: IntArray, across: Int): IntArray? {
            var best = intArrayOf(0, -1); var start = -1
            for (i in 0..counts.size) {
                val on = i < counts.size && counts[i] > across * 0.35
                if (on && start < 0) start = i
                if (!on && start >= 0) { if (i - start > best[1] - best[0] + 1) best = intArrayOf(start, i - 1); start = -1 }
            }
            return best.takeIf { it[1] >= it[0] }
        }
        val ry = run(rows, cw) ?: return null
        val rx = run(cols, ch) ?: return null
        // Refine columns over the label's own rows only.
        val cols2 = IntArray(cw)
        for (y in (t + ry[0])..(t + ry[1])) for (x in l..r) if (unlike(px[y * w + x])) cols2[x - l]++
        val rx2 = run(cols2, ry[1] - ry[0] + 1) ?: rx
        val lw = rx2[1] - rx2[0] + 1; val lh = ry[1] - ry[0] + 1
        val share = lw.toFloat() * lh / (cw.toFloat() * ch)
        // A label already (it fills the picture), or nothing like one.
        if (share > 0.72f || share < 0.08f || lw < cw * 0.3f || lh < ch * 0.2f) return null
        return intArrayOf(l + rx2[0], t + ry[0], l + rx2[1] + 1, t + ry[1] + 1)
    }
}
