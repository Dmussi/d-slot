package com.dmussi.dslot

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A Switch card's label cut out of the scan of the whole card. */
class LabelCropTest {
    private val black = 0xff101010.toInt()
    private val red = 0xffe60012.toInt()
    private val white = 0xfff4f4f4.toInt()
    private val grey = 0xff303030.toInt()

    /** A 210 x 310 card: black body, a label from (18, 16) 174 wide with a
     *  red band, a picture, and a black strip of lettering; an arrow in
     *  dark grey under it. */
    private fun card(strip: Boolean = true, ground: Int = black): IntArray {
        val (w, h) = 210 to 310
        val pixels = IntArray(w * h) { ground }
        // Clear or white round the card when the scan has a margin.
        if (ground != black) for (y in 4 until 306) for (x in 6 until 204) pixels[y * w + x] = black
        fun fill(x0: Int, y0: Int, x1: Int, y1: Int, colour: Int) {
            for (y in y0 until y1) for (x in x0 until x1) pixels[y * w + x] = colour
        }
        fill(18, 16, 192, 60, red)
        fill(18, 60, 192, 210, white)
        if (strip) {
            // Letters: thin white marks along the strip, 6 px under the picture.
            for (x in 30 until 180 step 9) fill(x, 216, x + 5, 228, white)
        }
        // The body's arrow, embossed: darker than any label ink.
        fill(95, 270, 115, 285, grey)
        return pixels
    }

    @Test fun theLabelIsCutFromTheCardWithItsCodeStrip() {
        val box = LabelCrop.sticker(card(), 210, 310)!!
        // Its sides and top are the band's; its foot is a little under the
        // strip's letters, well short of the body's arrow.
        assertArrayEquals(intArrayOf(18, 16, 174), box.copyOf(3))
        val bottom = box[1] + box[3]
        assertTrue("bottom $bottom", bottom in 238..246)
        // The same card on a clear ground, and on a white one.
        assertArrayEquals(box, LabelCrop.sticker(card(ground = 0), 210, 310))
        assertArrayEquals(box, LabelCrop.sticker(card(ground = white), 210, 310))
    }

    @Test fun aLabelWithoutAStripEndsWithItsPicture() {
        val box = LabelCrop.sticker(card(strip = false), 210, 310)!!
        assertArrayEquals(intArrayOf(18, 16, 174), box.copyOf(3))
        assertTrue("height ${box[3]}", box[3] in 194..212)
    }

    @Test fun aScanThatIsTheLabelAlreadyIsLeftWhole() {
        // The band, the picture, and the black strip with its code.
        val (w, h) = 180 to 200
        val pixels = IntArray(w * h) { i ->
            val (x, y) = i % w to i / w
            if (y < 40) red else if (y < 170) white else if (y in 178..188 && x % 9 < 5) white else black
        }
        assertNull(LabelCrop.sticker(pixels, w, h))
        // A dark picture on a label is still a label: nothing lit stands clear in it.
        assertNull(LabelCrop.sticker(IntArray(w * h) { i -> if (i / w < 40) red else black }, w, h))
        // Nothing lit at all: not a card this knows.
        assertNull(LabelCrop.sticker(IntArray(w * h) { black }, w, h))
        // Clear pixels round a label are not a body either way: only lit ones count.
        assertNull(LabelCrop.sticker(IntArray(4), 2, 2))
    }
}
