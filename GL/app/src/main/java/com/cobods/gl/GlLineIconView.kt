package com.cobods.gl

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import kotlin.math.cos
import kotlin.math.sin

/** Minimal rounded-line icon set used by the flat white browser chrome and bottom sheets. */
class GlLineIconView(context: Context, var glyph: String, var tint: Int = Color.rgb(31, 41, 55)) : View(context) {
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.75f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val solid = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private var tabCountValue = 1

    fun updateGlyph(value: String) {
        if (glyph == value) return
        glyph = value
        invalidate()
    }

    fun setTintColor(value: Int) {
        if (tint == value) return
        tint = value
        invalidate()
    }

    fun setTabCount(value: Int) {
        tabCountValue = value.coerceAtLeast(0)
        contentDescription = "标签页 $tabCountValue"
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val side = minOf(width, height).toFloat()
        if (side <= 0f) return
        val save = canvas.save()
        canvas.translate((width - side) / 2f, (height - side) / 2f)
        canvas.scale(side / 24f, side / 24f)
        line.color = tint
        solid.color = tint
        textPaint.color = tint
        when (glyph) {
            "tab_count" -> drawTabCount(canvas)
            "search" -> {
                canvas.drawCircle(10.5f, 10.5f, 6.2f, line)
                canvas.drawLine(15.2f, 15.2f, 20.5f, 20.5f, line)
            }
            "scan" -> {
                canvas.drawLine(4f, 9f, 4f, 4f, line); canvas.drawLine(4f, 4f, 9f, 4f, line)
                canvas.drawLine(15f, 4f, 20f, 4f, line); canvas.drawLine(20f, 4f, 20f, 9f, line)
                canvas.drawLine(4f, 15f, 4f, 20f, line); canvas.drawLine(4f, 20f, 9f, 20f, line)
                canvas.drawLine(15f, 20f, 20f, 20f, line); canvas.drawLine(20f, 15f, 20f, 20f, line)
                canvas.drawLine(8f, 12f, 16f, 12f, line)
            }
            "home" -> {
                val p = Path().apply {
                    moveTo(3f, 11f); lineTo(12f, 3.5f); lineTo(21f, 11f)
                    lineTo(19f, 11f); lineTo(19f, 20f); lineTo(5f, 20f); lineTo(5f, 11f)
                }
                canvas.drawPath(p, line)
                canvas.drawRoundRect(RectF(10f, 13.5f, 14f, 20f), 1f, 1f, line)
            }
            "menu" -> {
                for (y in listOf(6f, 12f, 18f)) canvas.drawLine(4f, y, 20f, y, line)
            }
            "refresh" -> {
                canvas.drawArc(RectF(5f, 5f, 19f, 19f), 34f, 290f, false, line)
                canvas.drawLine(17.5f, 4f, 20f, 8.5f, line)
                canvas.drawLine(20f, 8.5f, 15.5f, 8.5f, line)
            }
            "close" -> {
                canvas.drawLine(6f, 6f, 18f, 18f, line)
                canvas.drawLine(18f, 6f, 6f, 18f, line)
            }
            "plus" -> {
                canvas.drawLine(12f, 4f, 12f, 20f, line)
                canvas.drawLine(4f, 12f, 20f, 12f, line)
            }
            "globe" -> {
                canvas.drawCircle(12f, 12f, 8.6f, line)
                canvas.drawOval(RectF(8f, 3.4f, 16f, 20.6f), line)
                canvas.drawLine(3.6f, 12f, 20.4f, 12f, line)
            }
            "chevron_down" -> {
                val p = Path().apply { moveTo(6f, 9f); lineTo(12f, 15f); lineTo(18f, 9f) }
                canvas.drawPath(p, line)
            }
            "chevron_up" -> {
                val p = Path().apply { moveTo(6f, 15f); lineTo(12f, 9f); lineTo(18f, 15f) }
                canvas.drawPath(p, line)
            }
            "bookmark" -> canvas.drawPath(starPath(12f, 12.2f, 8.2f, 3.7f), line)
            "bookmark_add" -> {
                canvas.drawPath(starPath(10.2f, 11.4f, 7.1f, 3.2f), line)
                canvas.drawLine(19f, 15.5f, 19f, 21f, line)
                canvas.drawLine(16.25f, 18.25f, 21.75f, 18.25f, line)
            }
            "history" -> {
                canvas.drawCircle(12f, 12f, 8.2f, line)
                canvas.drawLine(12f, 7f, 12f, 12f, line)
                canvas.drawLine(12f, 12f, 15.8f, 14.2f, line)
            }
            "download" -> {
                canvas.drawLine(12f, 4f, 12f, 15f, line)
                val p = Path().apply { moveTo(8f, 11f); lineTo(12f, 15f); lineTo(16f, 11f) }
                canvas.drawPath(p, line)
                canvas.drawLine(5f, 19.5f, 19f, 19.5f, line)
            }
            "incognito" -> {
                val p = Path().apply {
                    moveTo(5f, 20f); lineTo(5f, 10.2f)
                    cubicTo(5f, 6.4f, 8f, 3.8f, 12f, 3.8f)
                    cubicTo(16f, 3.8f, 19f, 6.4f, 19f, 10.2f)
                    lineTo(19f, 20f); lineTo(16.2f, 18f); lineTo(13.7f, 20f)
                    lineTo(11f, 18f); lineTo(8.4f, 20f); lineTo(5f, 18f)
                }
                canvas.drawPath(p, line)
                canvas.drawCircle(9.2f, 10.8f, 1.05f, solid)
                canvas.drawCircle(14.8f, 10.8f, 1.05f, solid)
            }
            "trash" -> {
                canvas.drawLine(4f, 7f, 20f, 7f, line)
                canvas.drawLine(9f, 4f, 15f, 4f, line)
                val p = Path().apply { moveTo(6.5f, 7f); lineTo(7.5f, 20f); lineTo(16.5f, 20f); lineTo(17.5f, 7f) }
                canvas.drawPath(p, line)
                canvas.drawLine(10f, 10.5f, 10f, 16.8f, line)
                canvas.drawLine(14f, 10.5f, 14f, 16.8f, line)
            }
            "share" -> {
                canvas.drawCircle(6.2f, 12f, 2.1f, line)
                canvas.drawCircle(17.2f, 6.2f, 2.1f, line)
                canvas.drawCircle(17.2f, 17.8f, 2.1f, line)
                canvas.drawLine(8.1f, 11f, 15.4f, 7.2f, line)
                canvas.drawLine(8.1f, 13f, 15.4f, 16.8f, line)
            }
            "desktop" -> {
                canvas.drawRoundRect(RectF(3f, 4.5f, 21f, 16.5f), 2f, 2f, line)
                canvas.drawLine(12f, 16.5f, 12f, 20f, line)
                canvas.drawLine(8.2f, 20f, 15.8f, 20f, line)
            }
            "toolbox" -> {
                canvas.drawRoundRect(RectF(3f, 8f, 21f, 19f), 2.2f, 2.2f, line)
                val p = Path().apply { moveTo(9f, 8f); lineTo(9f, 5.2f); lineTo(15f, 5.2f); lineTo(15f, 8f) }
                canvas.drawPath(p, line)
                canvas.drawLine(3f, 13f, 21f, 13f, line)
                canvas.drawRoundRect(RectF(10f, 11.8f, 14f, 14.2f), 0.8f, 0.8f, line)
            }
            "settings" -> {
                val p = Path()
                for (i in 0 until 6) {
                    val a = Math.toRadians((60 * i - 30).toDouble())
                    val x = 12f + 8.3f * cos(a).toFloat()
                    val y = 12f + 8.3f * sin(a).toFloat()
                    if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
                }
                p.close()
                canvas.drawPath(p, line)
                canvas.drawCircle(12f, 12f, 3.1f, line)
            }
            "find" -> {
                canvas.drawRoundRect(RectF(4f, 3f, 15.5f, 19.5f), 2f, 2f, line)
                canvas.drawLine(7f, 7f, 12.5f, 7f, line)
                canvas.drawLine(7f, 10.5f, 11f, 10.5f, line)
                canvas.drawCircle(16.2f, 15.2f, 4.1f, line)
                canvas.drawLine(19.2f, 18.2f, 21.5f, 20.5f, line)
            }
            "save" -> {
                canvas.drawRoundRect(RectF(4f, 4f, 20f, 20f), 2f, 2f, line)
                canvas.drawRoundRect(RectF(8f, 4f, 16f, 9.5f), 1f, 1f, line)
                canvas.drawRoundRect(RectF(8f, 13.5f, 16f, 20f), 1f, 1f, line)
            }
            "offline" -> {
                val top = Path().apply {
                    moveTo(12f, 3.8f); lineTo(21f, 8.5f); lineTo(12f, 13.2f); lineTo(3f, 8.5f); close()
                }
                canvas.drawPath(top, line)
                canvas.drawLine(3f, 12.5f, 12f, 17.2f, line); canvas.drawLine(12f, 17.2f, 21f, 12.5f, line)
                canvas.drawLine(3f, 16.4f, 12f, 21.1f, line); canvas.drawLine(12f, 21.1f, 21f, 16.4f, line)
            }
            "translate" -> {
                canvas.drawRoundRect(RectF(4f, 4f, 20f, 20f), 2.4f, 2.4f, line)
                val p = Path().apply {
                    moveTo(15.2f, 17f); lineTo(12f, 7.5f); lineTo(8.8f, 17f)
                    moveTo(10f, 13.8f); lineTo(14f, 13.8f)
                }
                canvas.drawPath(p, line)
            }
            "code" -> {
                val l = Path().apply { moveTo(8.2f, 6.5f); lineTo(3.5f, 12f); lineTo(8.2f, 17.5f) }
                val r = Path().apply { moveTo(15.8f, 6.5f); lineTo(20.5f, 12f); lineTo(15.8f, 17.5f) }
                canvas.drawPath(l, line); canvas.drawPath(r, line)
                canvas.drawLine(13.8f, 4.5f, 10.2f, 19.5f, line)
            }
            "fullscreen" -> {
                canvas.drawLine(4f, 9f, 4f, 4f, line); canvas.drawLine(4f, 4f, 9f, 4f, line)
                canvas.drawLine(15f, 4f, 20f, 4f, line); canvas.drawLine(20f, 4f, 20f, 9f, line)
                canvas.drawLine(4f, 15f, 4f, 20f, line); canvas.drawLine(4f, 20f, 9f, 20f, line)
                canvas.drawLine(15f, 20f, 20f, 20f, line); canvas.drawLine(20f, 15f, 20f, 20f, line)
                canvas.drawLine(7f, 7f, 4.4f, 4.4f, line)
                canvas.drawLine(17f, 7f, 19.6f, 4.4f, line)
                canvas.drawLine(7f, 17f, 4.4f, 19.6f, line)
                canvas.drawLine(17f, 17f, 19.6f, 19.6f, line)
            }
            "fullscreen_exit" -> {
                canvas.drawLine(4f, 9f, 9f, 9f, line); canvas.drawLine(9f, 9f, 9f, 4f, line)
                canvas.drawLine(20f, 9f, 15f, 9f, line); canvas.drawLine(15f, 9f, 15f, 4f, line)
                canvas.drawLine(4f, 15f, 9f, 15f, line); canvas.drawLine(9f, 15f, 9f, 20f, line)
                canvas.drawLine(20f, 15f, 15f, 15f, line); canvas.drawLine(15f, 15f, 15f, 20f, line)
            }
            "image" -> {
                canvas.drawRoundRect(RectF(3f, 4f, 21f, 20f), 2.4f, 2.4f, line)
                canvas.drawCircle(8f, 9f, 1.5f, line)
                val p = Path().apply {
                    moveTo(4f, 18f); lineTo(9f, 13f); lineTo(13f, 17f); lineTo(16f, 14f); lineTo(20f, 18f)
                }
                canvas.drawPath(p, line)
            }
            "sniffer" -> {
                canvas.drawRoundRect(RectF(3f, 4f, 21f, 20f), 2.4f, 2.4f, line)
                canvas.drawCircle(9f, 16.2f, 2f, line)
                canvas.drawLine(11f, 16.2f, 11f, 7f, line)
                canvas.drawLine(11f, 7f, 17f, 5.4f, line)
                canvas.drawLine(17f, 5.4f, 17f, 14.5f, line)
                canvas.drawCircle(15f, 14.5f, 2f, line)
            }
            "ua" -> {
                canvas.drawRoundRect(RectF(6.5f, 2.5f, 17.5f, 21.5f), 2.4f, 2.4f, line)
                canvas.drawLine(10f, 5f, 14f, 5f, line)
                canvas.drawCircle(12f, 18.6f, 0.8f, solid)
            }
            "log" -> {
                canvas.drawRoundRect(RectF(3f, 5f, 21f, 19f), 2.4f, 2.4f, line)
                val p = Path().apply {
                    moveTo(5f, 13f); lineTo(8.5f, 13f); lineTo(10.5f, 8.4f); lineTo(13.5f, 17.2f)
                    lineTo(15.5f, 13f); lineTo(19f, 13f)
                }
                canvas.drawPath(p, line)
            }
            "power" -> {
                canvas.drawArc(RectF(5f, 5.2f, 19f, 19.2f), -62f, 304f, false, line)
                canvas.drawLine(12f, 2.7f, 12f, 12f, line)
            }
            "copy" -> {
                canvas.drawRoundRect(RectF(4f, 4f, 15f, 15f), 2f, 2f, line)
                canvas.drawRoundRect(RectF(9f, 9f, 20f, 20f), 2f, 2f, line)
            }
            "open" -> {
                canvas.drawLine(7f, 17f, 17f, 7f, line)
                canvas.drawLine(10f, 7f, 17f, 7f, line)
                canvas.drawLine(17f, 7f, 17f, 14f, line)
            }
            else -> canvas.drawCircle(12f, 12f, 8f, line)
        }
        canvas.restoreToCount(save)
    }

    private fun drawTabCount(canvas: Canvas) {
        canvas.drawRoundRect(RectF(3.8f, 3.8f, 20.2f, 20.2f), 4.2f, 4.2f, line)
        val value = tabCountValue
        val label = if (value > 99) "99+" else value.toString()
        textPaint.textSize = when {
            label.length >= 3 -> 6.8f
            label.length == 2 -> 8.2f
            else -> 10f
        }
        val fm = textPaint.fontMetrics
        val baseline = 12f - (fm.ascent + fm.descent) / 2f
        canvas.drawText(label, 12f, baseline, textPaint)
    }

    private fun starPath(cx: Float, cy: Float, outer: Float, inner: Float): Path {
        val p = Path()
        for (i in 0 until 10) {
            val radius = if (i % 2 == 0) outer else inner
            val angle = Math.toRadians((-90 + i * 36).toDouble())
            val x = cx + radius * cos(angle).toFloat()
            val y = cy + radius * sin(angle).toFloat()
            if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        p.close()
        return p
    }
}
