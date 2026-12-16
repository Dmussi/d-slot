package com.dmussi.dslot

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

class LabelBoxTest {
    private val random = Random(7)
    private fun noise() = (0xFF shl 24) or random.nextInt(0x1000000)

    @Test fun aWholeCartsLabelIsCutOut() {
        // A grey cart on a clear ground, its embossed top a shade off, a
        // busy label below.
        val w = 300; val h = 330
        val px = IntArray(w * h)
        for (y in 10..320) for (x in 10..290) px[y * w + x] = 0xFFBEBEC3.toInt()
        for (y in 40..90) for (x in 40..260) px[y * w + x] = 0xFFAFAFB4.toInt()
        for (y in 120 until 290) for (x in 50 until 250) px[y * w + x] = noise()
        assertArrayEquals(intArrayOf(50, 120, 250, 290), LabelBox.find(px, w, h))
    }

    @Test fun aLabelAlreadyIsLeftWhole() {
        val w = 220; val h = 195
        assertNull(LabelBox.find(IntArray(w * h) { noise() }, w, h))
        // A plain picture has no label in it either.
        assertNull(LabelBox.find(IntArray(w * h) { 0xFF808080.toInt() }, w, h))
    }
}
