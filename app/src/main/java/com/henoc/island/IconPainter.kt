package com.henoc.island

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path

/** Dessin des icônes Island (pilule + écran de réglages). Tout en vectoriel, sans image. */
class IconPainter {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()

    fun icon(c: Canvas, icon: Act.Icon, x: Float, y: Float, s: Float, color: Int) {
        fill.color = color
        line.color = color
        val cx = x + s / 2f
        when (icon) {
            Act.Icon.EARBUDS -> {
                for (k in 0..1) {
                    val bx = x + s * (if (k == 0) 0.30f else 0.70f)
                    val dir = if (k == 0) -1f else 1f
                    c.drawCircle(bx, y + s * 0.30f, s * 0.19f, fill)
                    c.drawRoundRect(bx + dir * s * 0.04f - s * 0.065f, y + s * 0.30f,
                        bx + dir * s * 0.04f + s * 0.065f, y + s * 0.95f, s * 0.065f, s * 0.065f, fill)
                    fill.color = 0xFF555555.toInt()
                    c.drawCircle(bx - dir * s * 0.06f, y + s * 0.27f, s * 0.05f, fill)
                    fill.color = color
                }
            }
            Act.Icon.HEADPHONES -> {
                line.strokeWidth = s * 0.10f
                c.drawArc(x + s * 0.14f, y + s * 0.08f, x + s * 0.86f, y + s * 0.85f, 180f, 180f, false, line)
                c.drawRoundRect(x + s * 0.06f, y + s * 0.48f, x + s * 0.32f, y + s * 0.96f, s * 0.09f, s * 0.09f, fill)
                c.drawRoundRect(x + s * 0.68f, y + s * 0.48f, x + s * 0.94f, y + s * 0.96f, s * 0.09f, s * 0.09f, fill)
            }
            Act.Icon.SPEAKER -> {
                c.drawRoundRect(x + s * 0.2f, y, x + s * 0.8f, y + s, s * 0.12f, s * 0.12f, fill)
                fill.color = Color.BLACK
                c.drawCircle(cx, y + s * 0.64f, s * 0.19f, fill)
                c.drawCircle(cx, y + s * 0.24f, s * 0.08f, fill)
                fill.color = color
                c.drawCircle(cx, y + s * 0.64f, s * 0.07f, fill)
            }
            Act.Icon.BOLT -> bolt(c, x, y, s, color)
            Act.Icon.MOON -> {
                val cy = y + s / 2f
                val a = Path().apply { addCircle(cx, cy, s * 0.45f, Path.Direction.CW) }
                val b = Path().apply { addCircle(cx + s * 0.24f, cy - s * 0.18f, s * 0.38f, Path.Direction.CW) }
                a.op(b, Path.Op.DIFFERENCE)
                c.drawPath(a, fill)
            }
            Act.Icon.BELL, Act.Icon.BELL_OFF -> {
                path.reset()
                path.moveTo(cx - s * 0.38f, y + s * 0.78f)
                path.lineTo(cx - s * 0.30f, y + s * 0.66f)
                path.lineTo(cx - s * 0.30f, y + s * 0.42f)
                path.cubicTo(cx - s * 0.30f, y + s * 0.10f, cx + s * 0.30f, y + s * 0.10f, cx + s * 0.30f, y + s * 0.42f)
                path.lineTo(cx + s * 0.30f, y + s * 0.66f)
                path.lineTo(cx + s * 0.38f, y + s * 0.78f)
                path.close()
                c.drawPath(path, fill)
                c.drawCircle(cx, y + s * 0.88f, s * 0.08f, fill)
                c.drawCircle(cx, y + s * 0.11f, s * 0.06f, fill)
                if (icon == Act.Icon.BELL_OFF) {
                    line.strokeWidth = s * 0.16f
                    line.color = Color.BLACK
                    c.drawLine(x + s * 0.08f, y + s * 0.06f, x + s * 0.92f, y + s * 0.96f, line)
                    line.strokeWidth = s * 0.08f
                    line.color = color
                    c.drawLine(x + s * 0.08f, y + s * 0.06f, x + s * 0.92f, y + s * 0.96f, line)
                }
            }
            Act.Icon.VIBRATE -> {
                line.strokeWidth = s * 0.08f
                c.drawRoundRect(cx - s * 0.17f, y + s * 0.08f, cx + s * 0.17f, y + s * 0.92f, s * 0.07f, s * 0.07f, line)
                for (d in listOf(-1f, 1f)) {
                    c.drawLine(cx + d * s * 0.32f, y + s * 0.32f, cx + d * s * 0.32f, y + s * 0.68f, line)
                    c.drawLine(cx + d * s * 0.45f, y + s * 0.40f, cx + d * s * 0.45f, y + s * 0.60f, line)
                }
            }
            Act.Icon.WIFI -> {
                line.strokeWidth = s * 0.10f
                val by = y + s * 0.86f
                for ((i, rr) in listOf(0.30f, 0.56f, 0.82f).withIndex()) {
                    val rad = s * rr * 0.9f
                    c.drawArc(cx - rad, by - rad, cx + rad, by + rad, -135f, 90f, false, line)
                    if (i == 0) c.drawCircle(cx, by - s * 0.02f, s * 0.07f, fill)
                }
            }
            Act.Icon.BLUETOOTH -> {
                line.strokeWidth = s * 0.09f
                line.strokeJoin = Paint.Join.ROUND
                path.reset()
                path.moveTo(cx - s * 0.24f, y + s * 0.30f)
                path.lineTo(cx + s * 0.22f, y + s * 0.70f)
                path.lineTo(cx, y + s * 0.92f)
                path.lineTo(cx, y + s * 0.08f)
                path.lineTo(cx + s * 0.22f, y + s * 0.30f)
                path.lineTo(cx - s * 0.24f, y + s * 0.70f)
                c.drawPath(path, line)
            }
            Act.Icon.DATA -> {
                line.strokeWidth = s * 0.09f
                val ax = cx - s * 0.18f; val bx = cx + s * 0.18f
                c.drawLine(ax, y + s * 0.88f, ax, y + s * 0.14f, line)
                c.drawLine(ax, y + s * 0.12f, ax - s * 0.14f, y + s * 0.28f, line)
                c.drawLine(ax, y + s * 0.12f, ax + s * 0.14f, y + s * 0.28f, line)
                c.drawLine(bx, y + s * 0.12f, bx, y + s * 0.86f, line)
                c.drawLine(bx, y + s * 0.88f, bx - s * 0.14f, y + s * 0.72f, line)
                c.drawLine(bx, y + s * 0.88f, bx + s * 0.14f, y + s * 0.72f, line)
            }
            Act.Icon.TORCH -> {
                path.reset()
                path.moveTo(cx - s * 0.28f, y + s * 0.04f)
                path.lineTo(cx + s * 0.28f, y + s * 0.04f)
                path.lineTo(cx + s * 0.17f, y + s * 0.34f)
                path.lineTo(cx - s * 0.17f, y + s * 0.34f)
                path.close()
                c.drawPath(path, fill)
                c.drawRoundRect(cx - s * 0.17f, y + s * 0.38f, cx + s * 0.17f, y + s * 0.97f, s * 0.06f, s * 0.06f, fill)
                fill.color = if (color == Color.BLACK) 0xFFFFD60A.toInt() else Color.BLACK
                c.drawCircle(cx, y + s * 0.58f, s * 0.06f, fill)
                fill.color = color
            }
            Act.Icon.SCREENSHOT -> {
                line.strokeWidth = s * 0.09f
                val k2 = s * 0.26f
                val l = x + s * 0.08f; val t = y + s * 0.08f; val rr = x + s * 0.92f; val b = y + s * 0.92f
                c.drawLine(l, t + k2, l, t, line); c.drawLine(l, t, l + k2, t, line)
                c.drawLine(rr - k2, t, rr, t, line); c.drawLine(rr, t, rr, t + k2, line)
                c.drawLine(l, b - k2, l, b, line); c.drawLine(l, b, l + k2, b, line)
                c.drawLine(rr - k2, b, rr, b, line); c.drawLine(rr, b, rr, b - k2, line)
                c.drawCircle(cx, y + s / 2f, s * 0.13f, fill)
            }
            Act.Icon.MUSIC -> {
                c.drawCircle(cx - s * 0.16f, y + s * 0.78f, s * 0.16f, fill)
                line.strokeWidth = s * 0.09f
                c.drawLine(cx - s * 0.02f, y + s * 0.78f, cx - s * 0.02f, y + s * 0.10f, line)
                path.reset()
                path.moveTo(cx - s * 0.02f, y + s * 0.08f)
                path.cubicTo(cx + s * 0.18f, y + s * 0.18f, cx + s * 0.34f, y + s * 0.22f, cx + s * 0.30f, y + s * 0.46f)
                c.drawPath(path, line)
            }
            Act.Icon.TIMER -> {
                line.strokeWidth = s * 0.09f
                c.drawCircle(cx, y + s * 0.56f, s * 0.38f, line)
                c.drawLine(cx, y + s * 0.56f, cx, y + s * 0.34f, line)
                c.drawLine(cx, y + s * 0.56f, cx + s * 0.16f, y + s * 0.62f, line)
                c.drawLine(cx - s * 0.12f, y + s * 0.06f, cx + s * 0.12f, y + s * 0.06f, line)
            }
            Act.Icon.BATTERY -> battery(c, x + s * 0.04f, y + s * 0.28f, s * 0.92f, s * 0.44f, 60, color)
            Act.Icon.CHECK -> {
                c.drawCircle(cx, y + s / 2f, s * 0.46f, fill)
                line.color = Color.BLACK
                line.strokeWidth = s * 0.10f
                path.reset()
                path.moveTo(cx - s * 0.20f, y + s * 0.52f)
                path.lineTo(cx - s * 0.05f, y + s * 0.66f)
                path.lineTo(cx + s * 0.22f, y + s * 0.36f)
                c.drawPath(path, line)
                line.color = color
            }
            Act.Icon.BELL_RING -> {
                icon(c, Act.Icon.BELL, x + s * 0.12f, y + s * 0.12f, s * 0.76f, color)
                line.strokeWidth = s * 0.07f
                c.drawArc(x, y + s * 0.15f, x + s * 0.3f, y + s * 0.55f, 120f, 120f, false, line)
                c.drawArc(x + s * 0.7f, y + s * 0.15f, x + s, y + s * 0.55f, -60f, 120f, false, line)
            }
            Act.Icon.SLIDERS -> {
                line.strokeWidth = s * 0.08f
                for ((i, k) in listOf(0.28f, 0.62f, 0.42f).withIndex()) {
                    val yy = y + s * (0.2f + i * 0.3f)
                    c.drawLine(x + s * 0.08f, yy, x + s * 0.92f, yy, line)
                    c.drawCircle(x + s * k, yy, s * 0.11f, fill)
                }
            }
            Act.Icon.GEAR -> {
                val cy = y + s / 2f
                c.save()
                for (i in 0 until 8) {
                    c.drawRoundRect(cx - s * 0.08f, y + s * 0.02f, cx + s * 0.08f, y + s * 0.24f, s * 0.04f, s * 0.04f, fill)
                    c.rotate(45f, cx, cy)
                }
                c.restore()
                c.drawCircle(cx, cy, s * 0.32f, fill)
                fill.color = Color.BLACK
                c.drawCircle(cx, cy, s * 0.13f, fill)
                fill.color = color
            }
            Act.Icon.PALETTE -> {
                val cy = y + s / 2f
                c.drawCircle(cx, cy, s * 0.44f, fill)
                fill.color = Color.BLACK
                for ((dx, dy) in listOf(-0.2f to -0.12f, 0.0f to -0.26f, 0.2f to -0.12f, 0.16f to 0.14f)) {
                    c.drawCircle(cx + s * dx, cy + s * dy, s * 0.07f, fill)
                }
                fill.color = color
            }
            Act.Icon.FACE -> {
                line.strokeWidth = s * 0.075f
                val k = s * 0.24f
                val l = x + s * 0.06f; val t = y + s * 0.06f; val r = x + s * 0.94f; val b = y + s * 0.94f
                // coins façon Face ID
                c.drawLine(l, t + k, l, t, line); c.drawLine(l, t, l + k, t, line)
                c.drawLine(r - k, t, r, t, line); c.drawLine(r, t, r, t + k, line)
                c.drawLine(l, b - k, l, b, line); c.drawLine(l, b, l + k, b, line)
                c.drawLine(r - k, b, r, b, line); c.drawLine(r, b, r, b - k, line)
                // yeux, nez, sourire
                c.drawLine(cx - s * 0.17f, y + s * 0.36f, cx - s * 0.17f, y + s * 0.44f, line)
                c.drawLine(cx + s * 0.17f, y + s * 0.36f, cx + s * 0.17f, y + s * 0.44f, line)
                c.drawLine(cx + s * 0.02f, y + s * 0.36f, cx + s * 0.02f, y + s * 0.56f, line)
                c.drawLine(cx + s * 0.02f, y + s * 0.56f, cx - s * 0.05f, y + s * 0.56f, line)
                c.drawArc(cx - s * 0.2f, y + s * 0.48f, cx + s * 0.2f, y + s * 0.74f, 30f, 120f, false, line)
            }
        }
    }

    fun battery(c: Canvas, x: Float, y: Float, w: Float, h: Float, pct: Int, color: Int) {
        val r = h * 0.28f
        fill.color = (color and 0x00FFFFFF) or 0x55000000
        c.drawRoundRect(x, y, x + w - h * 0.14f, y + h, r, r, fill)
        fill.color = color
        c.drawRoundRect(x + w - h * 0.12f, y + h * 0.32f, x + w, y + h * 0.68f, h * 0.06f, h * 0.06f, fill)
        val inner = (w - h * 0.14f - h * 0.2f) * (if (pct < 0) 1f else pct.coerceIn(4, 100) / 100f)
        c.drawRoundRect(x + h * 0.1f, y + h * 0.1f, x + h * 0.1f + inner, y + h * 0.9f, r * 0.7f, r * 0.7f, fill)
    }

    fun lock(c: Canvas, x: Float, y: Float, s: Float, color: Int, open: Float) {
        fill.color = color
        line.color = color
        line.strokeWidth = s * 0.11f
        c.drawRoundRect(x + s * 0.16f, y + s * 0.46f, x + s * 0.84f, y + s, s * 0.12f, s * 0.12f, fill)
        val lift = open * s * 0.2f
        val ox = open * s * 0.12f
        path.reset()
        path.moveTo(x + s * 0.30f + ox, y + s * 0.48f - lift)
        path.lineTo(x + s * 0.30f + ox, y + s * 0.30f - lift)
        path.arcTo(x + s * 0.30f + ox, y + s * 0.04f - lift, x + s * 0.70f + ox, y + s * 0.50f - lift, 180f, 180f, false)
        path.lineTo(x + s * 0.70f + ox, y + s * 0.48f - lift * 2.2f)
        c.drawPath(path, line)
    }

    fun bolt(c: Canvas, x: Float, y: Float, s: Float, color: Int) {
        val pts = floatArrayOf(0.58f, 0f, 0.18f, 0.56f, 0.46f, 0.56f, 0.38f, 1f, 0.84f, 0.40f, 0.55f, 0.40f, 0.66f, 0f)
        path.reset()
        for (i in pts.indices step 2) {
            val px = x + pts[i] * s
            val py = y + pts[i + 1] * s
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
        fill.color = color
        c.drawPath(path, fill)
    }

}
