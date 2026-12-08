package com.dmussi.dslot

/**
 * A Switch game card's label out of its scan (D-Slot, Dmussi 2026-12-07).
 * ScreenScraper's picture of a Switch card is the whole card: the black
 * body, the label on it, the body's arrow under it. D-Slot's shell is the
 * card already and its well is the label's, so only the label is kept: the
 * red band, the picture and the black strip with the game's code. Pure
 * (pixels in, a box out): the JVM tests cover it.
 */
internal object LabelCrop {
    /** Lit enough to be label, not the card's black body. */
    private fun bright(pixel: Int): Boolean {
        if ((pixel ushr 24) <= 128) return false
        val r = (pixel shr 16) and 0xff
        val g = (pixel shr 8) and 0xff
        val b = pixel and 0xff
        return maxOf(r, g, b) >= 80
    }

    private fun dark(pixel: Int): Boolean = (pixel ushr 24) > 128 && !bright(pixel)

    /**
     * The label's box (x, y, width, height) in a card's scan of ARGB
     * `pixels`, or null when the scan is not a whole card (it is the label
     * alone already, or nothing
     * this knows).
     */
    fun sticker(pixels: IntArray, width: Int, height: Int): IntArray? {
        if (width < 16 || height < 16 || pixels.size < width * height) return null
        // The card's black body, by its edges: the first and last columns
        // and rows that are dark nearly through (a margin round the card,
        // clear or light, is outside them). A label alone has no such
        // columns: its strip is a few rows.
        val darkColumns = IntArray(width)
        val darkRows = IntArray(height)
        for (y in 0 until height) for (x in 0 until width) if (dark(pixels[y * width + x])) {
            darkColumns[x]++
            darkRows[y]++
        }
        val bodyLeft = (0 until width).firstOrNull { darkColumns[it] >= height * 0.60f } ?: return null
        val bodyRight = (width - 1 downTo 0).first { darkColumns[it] >= height * 0.60f }
        val bodyTop = (0 until height).firstOrNull { darkRows[it] >= width * 0.60f } ?: return null
        val bodyBottom = (height - 1 downTo 0).first { darkRows[it] >= width * 0.60f }
        val bodyWidth = bodyRight - bodyLeft + 1
        val bodyHeight = bodyBottom - bodyTop + 1
        if (bodyWidth < 16 || bodyHeight < 16) return null
        // The label's sides on the body: the columns lit for much of its
        // height (the body's own edge columns, round at the corners, are not).
        val columns = IntArray(width)
        for (y in bodyTop..bodyBottom) for (x in bodyLeft..bodyRight) if (bright(pixels[y * width + x])) columns[x]++
        val left = (bodyLeft..bodyRight).firstOrNull { columns[it] >= bodyHeight * 0.45f } ?: return null
        val right = (bodyRight downTo bodyLeft).first { columns[it] >= bodyHeight * 0.45f }
        val span = right - left + 1
        val rows = IntArray(height)
        for (y in bodyTop..bodyBottom) for (x in left..right) if (bright(pixels[y * width + x])) rows[y]++
        // Its top: the band. Its last ink: the lowest lit row, the game's
        // code on the label's black strip (the body's arrow is not lit).
        val top = (bodyTop..bodyBottom).firstOrNull { rows[it] >= span * 0.30f } ?: return null
        // The body's very foot is left out: its edge may not be clean.
        val last = (bodyBottom - (bodyHeight * 0.03f).toInt() downTo top)
            .firstOrNull { rows[it] >= span * 0.05f } ?: return null
        // The strip runs on a little under its letters, black on the black
        // body: a twentieth of the card, as on the scans seen (Dmussi's
        // Super Mario 3D World, 2026-12-07).
        val bottom = minOf(bodyBottom, last + (bodyHeight * 0.05f).toInt())
        val box = intArrayOf(left, top, span, bottom - top + 1)
        // A label stands clear of the body's edges at its sides and top,
        // with the body's foot under it.
        if (left - bodyLeft < bodyWidth * 0.02f || bodyRight - right < bodyWidth * 0.02f) return null
        if (top - bodyTop < bodyHeight * 0.015f || bodyBottom - bottom < bodyHeight * 0.05f) return null
        if (box[2] < bodyWidth * 0.5f || box[3] < bodyHeight * 0.3f) return null
        return box
    }
}
