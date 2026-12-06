package com.dmussi.dslot

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

/**
 * The in-game Controls tab's pictures, one for each of RetroArch's commands
 * (RetroArchRemote), drawn on a 24 x 24 grid in one colour.
 */
internal class ControlIcon(private val command: String, colour: Int) : Drawable() {
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = colour
    }
    private val solid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL_AND_STROKE
        strokeWidth = 1.2f
        strokeJoin = Paint.Join.ROUND
        color = colour
    }

    private fun path(vararg points: Float, close: Boolean = false) = Path().apply {
        moveTo(points[0], points[1])
        var at = 2
        while (at + 1 < points.size) { lineTo(points[at], points[at + 1]); at += 2 }
        if (close) close()
    }

    private fun Canvas.strokes(vararg points: Float) = drawPath(path(*points), line)
    private fun Canvas.shape(vararg points: Float) = drawPath(path(*points, close = true), solid)

    private fun Canvas.tray() = strokes(4f, 16f, 4f, 20f, 20f, 20f, 20f, 16f)
    private fun Canvas.frame() = drawRoundRect(RectF(3f, 3f, 21f, 21f), 4f, 4f, line)
    private fun Canvas.speaker() = shape(3f, 9.5f, 6.5f, 9.5f, 11f, 6f, 11f, 18f, 6.5f, 14.5f, 3f, 14.5f)

    override fun draw(canvas: Canvas) {
        val size = minOf(bounds.width(), bounds.height()).toFloat()
        if (size <= 0f) return
        val scale = size / 24f
        canvas.save()
        canvas.translate(bounds.left + (bounds.width() - size) / 2f, bounds.top + (bounds.height() - size) / 2f)
        canvas.scale(scale, scale)
        with(canvas) {
            when (command) {
                "SAVE_STATE" -> { strokes(12f, 4f, 12f, 14f); strokes(7.5f, 9.5f, 12f, 14f, 16.5f, 9.5f); tray() }
                "LOAD_STATE" -> { strokes(12f, 14f, 12f, 4f); strokes(7.5f, 8.5f, 12f, 4f, 16.5f, 8.5f); tray() }
                "STATE_SLOT_MINUS" -> { frame(); strokes(8f, 12f, 16f, 12f) }
                "STATE_SLOT_PLUS" -> { frame(); strokes(8f, 12f, 16f, 12f); strokes(12f, 8f, 12f, 16f) }
                "PAUSE_TOGGLE" -> {
                    shape(4f, 6f, 4f, 18f, 11.5f, 12f)
                    drawRect(14.5f, 6f, 16.5f, 18f, solid)
                    drawRect(19f, 6f, 21f, 18f, solid)
                }
                "FAST_FORWARD" -> { shape(3.5f, 6f, 3.5f, 18f, 11.5f, 12f); shape(12.5f, 6f, 12.5f, 18f, 20.5f, 12f) }
                "SCREENSHOT" -> {
                    drawRoundRect(RectF(3f, 7.5f, 21f, 20f), 2.5f, 2.5f, line)
                    strokes(8.5f, 7.5f, 10f, 4.5f, 14f, 4.5f, 15.5f, 7.5f)
                    drawCircle(12f, 13.7f, 3.4f, line)
                }
                "MENU_TOGGLE" -> { strokes(4f, 7f, 20f, 7f); strokes(4f, 12f, 20f, 12f); strokes(4f, 17f, 20f, 17f) }
                "SHADER_PREV" -> { strokes(13f, 6f, 7f, 12f, 13f, 18f); strokes(19f, 6f, 13f, 12f, 19f, 18f) }
                "SHADER_NEXT" -> { strokes(5f, 6f, 11f, 12f, 5f, 18f); strokes(11f, 6f, 17f, 12f, 11f, 18f) }
                "MUTE" -> { speaker(); strokes(15f, 9f, 21f, 15f); strokes(21f, 9f, 15f, 15f) }
                "VOLUME_DOWN" -> { speaker(); strokes(15f, 12f, 21f, 12f) }
                "VOLUME_UP" -> { speaker(); strokes(15f, 12f, 21f, 12f); strokes(18f, 9f, 18f, 15f) }
                "RESET" -> {
                    drawArc(RectF(5f, 5f, 19f, 19f), -50f, 300f, false, line)
                    strokes(8.6f, 2.4f, 12.2f, 4.6f, 10.4f, 8.4f)
                }
                "QUIT" -> {
                    drawArc(RectF(5f, 6f, 19f, 20f), -60f, 300f, false, line)
                    strokes(12f, 3.5f, 12f, 12f)
                }
                else -> drawCircle(12f, 12f, 3f, solid)
            }
        }
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) { line.alpha = alpha; solid.alpha = alpha }
    override fun setColorFilter(filter: ColorFilter?) { line.colorFilter = filter; solid.colorFilter = filter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
