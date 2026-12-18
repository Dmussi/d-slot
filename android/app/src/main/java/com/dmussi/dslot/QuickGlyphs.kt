package com.dmussi.dslot

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View

/**
 * Quick Settings' little pictures, drawn rather than shipped (no icon
 * set's art): each fits a square, in one colour.
 */
internal enum class Glyph { WIFI, WIFI_OFF, BLUETOOTH, QUIET, SWAP, GEAR, BELL, BATTERY, SUN_LOW, SUN_HIGH, SOUND_LOW, SOUND_HIGH, DOWNLOAD, GAMEPAD }

internal object Glyphs {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }

    /** [glyph] in [colour] in the square at ([x], [y]) of side [s]; [level]
     *  0..1 for the battery. */
    fun draw(canvas: Canvas, glyph: Glyph, x: Float, y: Float, s: Float, colour: Int, level: Float = 1f) {
        fun X(f: Float) = x + f * s
        fun Y(f: Float) = y + f * s
        pen.color = colour
        pen.strokeWidth = s * 0.085f
        pen.style = Paint.Style.STROKE
        when (glyph) {
            Glyph.WIFI, Glyph.WIFI_OFF -> {
                for (r in listOf(0.18f, 0.36f, 0.54f)) {
                    canvas.drawArc(RectF(X(0.5f - r), Y(0.78f - r), X(0.5f + r), Y(0.78f + r)), 225f, 90f, false, pen)
                }
                pen.style = Paint.Style.FILL
                canvas.drawCircle(X(0.5f), Y(0.78f), s * 0.06f, pen)
                if (glyph == Glyph.WIFI_OFF) {
                    pen.style = Paint.Style.STROKE
                    canvas.drawLine(X(0.18f), Y(0.18f), X(0.82f), Y(0.86f), pen)
                }
            }
            Glyph.BLUETOOTH -> canvas.drawPath(Path().apply {
                moveTo(X(0.3f), Y(0.32f)); lineTo(X(0.68f), Y(0.66f)); lineTo(X(0.5f), Y(0.84f))
                lineTo(X(0.5f), Y(0.16f)); lineTo(X(0.68f), Y(0.34f)); lineTo(X(0.3f), Y(0.68f))
            }, pen)
            Glyph.QUIET -> {
                canvas.drawCircle(X(0.5f), Y(0.5f), s * 0.32f, pen)
                canvas.drawLine(X(0.36f), Y(0.5f), X(0.64f), Y(0.5f), pen)
            }
            Glyph.SWAP -> {
                val r = s * 0.05f
                canvas.drawRoundRect(RectF(X(0.18f), Y(0.14f), X(0.62f), Y(0.44f)), r, r, pen)
                canvas.drawRoundRect(RectF(X(0.18f), Y(0.56f), X(0.62f), Y(0.86f)), r, r, pen)
                canvas.drawLine(X(0.8f), Y(0.2f), X(0.8f), Y(0.8f), pen)
                canvas.drawLine(X(0.7f), Y(0.3f), X(0.8f), Y(0.2f), pen)
                canvas.drawLine(X(0.9f), Y(0.3f), X(0.8f), Y(0.2f), pen)
                canvas.drawLine(X(0.7f), Y(0.7f), X(0.8f), Y(0.8f), pen)
                canvas.drawLine(X(0.9f), Y(0.7f), X(0.8f), Y(0.8f), pen)
            }
            Glyph.GEAR -> {
                canvas.drawCircle(X(0.5f), Y(0.5f), s * 0.12f, pen)
                canvas.drawCircle(X(0.5f), Y(0.5f), s * 0.26f, pen)
                pen.strokeWidth = s * 0.12f
                for (i in 0 until 8) {
                    val a = Math.toRadians(i * 45.0)
                    val (c, sn) = Math.cos(a).toFloat() to Math.sin(a).toFloat()
                    canvas.drawLine(X(0.5f + c * 0.3f), Y(0.5f + sn * 0.3f), X(0.5f + c * 0.4f), Y(0.5f + sn * 0.4f), pen)
                }
            }
            Glyph.BELL -> {
                pen.style = Paint.Style.FILL
                canvas.drawPath(Path().apply {
                    moveTo(X(0.2f), Y(0.72f)); lineTo(X(0.8f), Y(0.72f)); lineTo(X(0.72f), Y(0.6f))
                    lineTo(X(0.72f), Y(0.42f))
                    arcTo(RectF(X(0.28f), Y(0.16f), X(0.72f), Y(0.64f)), 0f, -180f)
                    lineTo(X(0.28f), Y(0.6f)); close()
                }, pen)
                canvas.drawCircle(X(0.5f), Y(0.8f), s * 0.08f, pen)
            }
            Glyph.BATTERY -> {
                val r = s * 0.06f
                pen.strokeWidth = s * 0.07f
                canvas.drawRoundRect(RectF(X(0.08f), Y(0.3f), X(0.82f), Y(0.7f)), r, r, pen)
                pen.style = Paint.Style.FILL
                canvas.drawRoundRect(RectF(X(0.85f), Y(0.42f), X(0.93f), Y(0.58f)), r / 2, r / 2, pen)
                val fill = level.coerceIn(0f, 1f)
                if (fill > 0.02f) canvas.drawRoundRect(RectF(X(0.15f), Y(0.37f),
                    X(0.15f + 0.6f * fill), Y(0.63f)), r / 2, r / 2, pen)
            }
            Glyph.SUN_LOW, Glyph.SUN_HIGH -> {
                val high = glyph == Glyph.SUN_HIGH
                pen.style = Paint.Style.FILL
                canvas.drawCircle(X(0.5f), Y(0.5f), s * if (high) 0.17f else 0.13f, pen)
                pen.style = Paint.Style.STROKE
                pen.strokeWidth = s * 0.07f
                for (i in 0 until 8) {
                    val a = Math.toRadians(i * 45.0)
                    val (c, sn) = Math.cos(a).toFloat() to Math.sin(a).toFloat()
                    val (from, to) = if (high) 0.27f to 0.42f else 0.22f to 0.3f
                    canvas.drawLine(X(0.5f + c * from), Y(0.5f + sn * from), X(0.5f + c * to), Y(0.5f + sn * to), pen)
                }
            }
            Glyph.SOUND_LOW, Glyph.SOUND_HIGH -> {
                pen.style = Paint.Style.FILL
                canvas.drawPath(Path().apply {
                    moveTo(X(0.14f), Y(0.4f)); lineTo(X(0.3f), Y(0.4f)); lineTo(X(0.5f), Y(0.22f))
                    lineTo(X(0.5f), Y(0.78f)); lineTo(X(0.3f), Y(0.6f)); lineTo(X(0.14f), Y(0.6f)); close()
                }, pen)
                pen.style = Paint.Style.STROKE
                pen.strokeWidth = s * 0.07f
                canvas.drawArc(RectF(X(0.42f), Y(0.36f), X(0.7f), Y(0.64f)), -50f, 100f, false, pen)
                if (glyph == Glyph.SOUND_HIGH)
                    canvas.drawArc(RectF(X(0.42f), Y(0.22f), X(0.88f), Y(0.78f)), -50f, 100f, false, pen)
            }
            // Get Apps: an arrow into a tray.
            Glyph.DOWNLOAD -> {
                canvas.drawLine(X(0.5f), Y(0.14f), X(0.5f), Y(0.62f), pen)
                canvas.drawLine(X(0.3f), Y(0.44f), X(0.5f), Y(0.64f), pen)
                canvas.drawLine(X(0.7f), Y(0.44f), X(0.5f), Y(0.64f), pen)
                canvas.drawPath(Path().apply {
                    moveTo(X(0.16f), Y(0.66f)); lineTo(X(0.16f), Y(0.84f))
                    lineTo(X(0.84f), Y(0.84f)); lineTo(X(0.84f), Y(0.66f))
                }, pen)
            }
            // Emulators: a controller with its D-pad and two buttons.
            Glyph.GAMEPAD -> {
                val r = s * 0.16f
                canvas.drawRoundRect(RectF(X(0.08f), Y(0.3f), X(0.92f), Y(0.72f)), r, r, pen)
                canvas.drawLine(X(0.22f), Y(0.51f), X(0.38f), Y(0.51f), pen)
                canvas.drawLine(X(0.3f), Y(0.43f), X(0.3f), Y(0.59f), pen)
                pen.style = Paint.Style.FILL
                canvas.drawCircle(X(0.66f), Y(0.56f), s * 0.05f, pen)
                canvas.drawCircle(X(0.76f), Y(0.46f), s * 0.05f, pen)
            }
        }
    }
}

/** One glyph as a drawable, for an ImageView's icon. */
internal class GlyphDrawable(private val glyph: Glyph, private val colour: Int) : android.graphics.drawable.Drawable() {
    override fun draw(canvas: Canvas) {
        val b = bounds
        val s = minOf(b.width(), b.height()).toFloat()
        Glyphs.draw(canvas, glyph, b.left + (b.width() - s) / 2f, b.top + (b.height() - s) / 2f, s, colour)
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    override fun getIntrinsicWidth() = 96
    override fun getIntrinsicHeight() = 96
}

/** One glyph as a view, its colour and level changeable. */
internal class GlyphView(context: Context, var glyph: Glyph, var colour: Int) : View(context) {
    var level = 1f
        set(value) { field = value; invalidate() }

    fun set(glyph: Glyph, colour: Int) {
        this.glyph = glyph; this.colour = colour; invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val s = minOf(width, height).toFloat()
        Glyphs.draw(canvas, glyph, (width - s) / 2f, (height - s) / 2f, s, colour, level)
    }
}

/**
 * A Quick Settings toggle drawn as a little cartridge (Diego 2026-12-16):
 * a cart with its grip on top and a label holding the glyph. Filled with
 * the accent while on; chosen, it grows and glows.
 */
internal class CartTile(context: Context, val glyph: Glyph) : View(context) {
    var on = false
        set(value) { field = value; invalidate() }
    var chosen = false
        set(value) {
            if (field == value) return
            field = value
            animate().scaleX(if (value) 1.12f else 1f).scaleY(if (value) 1.12f else 1f).setDuration(130).start()
            invalidate()
        }
    var glyphNow: Glyph = glyph
        set(value) { field = value; invalidate() }
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        // Inset so the glow and the shadow fit inside the view.
        val pad = w * 0.1f
        val l = pad; val t = pad; val r = w - pad; val b = h - pad
        val cw = r - l; val ch = b - t
        val radius = cw * 0.14f
        val on = this.on
        val body = if (on) DSlotUi.accent else DSlotUi.menuSurface
        val lightGround = DSlotUi.menuInk != DSlotUi.ink
        // The glow while chosen.
        if (chosen) {
            pen.style = Paint.Style.FILL
            pen.color = Color.argb(70, Color.red(DSlotUi.accent), Color.green(DSlotUi.accent), Color.blue(DSlotUi.accent))
            canvas.drawRoundRect(RectF(l - pad * 0.8f, t - pad * 0.8f, r + pad * 0.8f, b + pad * 0.8f),
                radius * 1.6f, radius * 1.6f, pen)
        }
        // A soft shadow under the cart.
        pen.style = Paint.Style.FILL
        pen.color = Color.argb(if (lightGround) 45 else 90, 0, 0, 0)
        canvas.drawRoundRect(RectF(l, t + ch * 0.1f + pad * 0.3f, r, b + pad * 0.3f), radius, radius, pen)
        // The grip on top, narrower, then the body.
        pen.color = shade(body, if (on) 0.88f else if (lightGround) 0.9f else 1.18f)
        canvas.drawRoundRect(RectF(l + cw * 0.06f, t, r - cw * 0.06f, t + ch * 0.24f), radius * 0.7f, radius * 0.7f, pen)
        pen.color = body
        canvas.drawRoundRect(RectF(l, t + ch * 0.1f, r, b), radius, radius, pen)
        // The grip's ridges.
        pen.color = shade(body, if (on) 0.75f else if (lightGround) 0.8f else 1.35f)
        val ridge = ch * 0.03f
        for (i in 0 until 3) {
            val x = l + cw * (0.38f + i * 0.12f)
            canvas.drawRoundRect(RectF(x, t + ch * 0.03f, x + cw * 0.05f, t + ch * 0.03f + ch * 0.06f), ridge, ridge, pen)
        }
        // The label, and the glyph on it.
        val label = RectF(l + cw * 0.14f, t + ch * 0.28f, r - cw * 0.14f, b - ch * 0.12f)
        pen.color = if (on) Color.argb(235, 255, 252, 244) else DSlotUi.menuBackground
        canvas.drawRoundRect(label, radius * 0.6f, radius * 0.6f, pen)
        val s = minOf(label.width(), label.height()) * 0.78f
        Glyphs.draw(canvas, glyphNow, label.centerX() - s / 2, label.centerY() - s / 2, s,
            if (on) Color.rgb(40, 36, 28) else DSlotUi.menuInk)
    }

    private fun shade(c: Int, k: Float): Int = Color.rgb(
        (Color.red(c) * k).toInt().coerceIn(0, 255), (Color.green(c) * k).toInt().coerceIn(0, 255),
        (Color.blue(c) * k).toInt().coerceIn(0, 255))
}
