package com.henoc.island

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Dessin d'un mini-événement (côté gauche + côté droit + animation d'entrée).
 * Partagé par la pilule et par l'aperçu des réglages pour qu'ils soient identiques.
 */
class ActRenderer(private val ctx: Context) {
    private val d = ctx.resources.displayMetrics.density
    private fun dp(v: Float) = v * d
    private val painter = IconPainter(ctx)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val glowP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = try { ctx.resources.getFont(R.font.gsf_medium) } catch (_: Exception) { null }
    }
    private val path = Path()
    private val track = 0x33FFFFFF

    private fun ellip(s: String, avail: Float) =
        if (avail <= 0f) "" else TextUtils.ellipsize(s, text, avail, TextUtils.TruncateAt.END).toString()

    private fun mix(a: Int, b: Int, t: Float) = Color.argb(
        Color.alpha(a),
        (Color.red(a) * (1 - t) + Color.red(b) * t).toInt(),
        (Color.green(a) * (1 - t) + Color.green(b) * t).toInt(),
        (Color.blue(a) * (1 - t) + Color.blue(b) * t).toInt(),
    )

    private fun overshoot(t: Float): Float { val k = 2.2f; val u = t - 1f; return u * u * ((k + 1) * u + k) + 1f }

    /** Forme du fond d'icône (cercle, squircle, carré arrondi, carré, cookie). */
    fun shapePath(p: Path, shape: Int, l: Float, t: Float, s: Float) {
        p.reset()
        val r = RectF(l, t, l + s, t + s)
        when (shape) {
            1 -> p.addRoundRect(r, s * 0.34f, s * 0.34f, Path.Direction.CW)
            2 -> p.addRoundRect(r, s * 0.22f, s * 0.22f, Path.Direction.CW)
            3 -> p.addRoundRect(r, s * 0.08f, s * 0.08f, Path.Direction.CW)
            4 -> { // cookie à 8 bosses (Material 3 Expressive)
                val cx = l + s / 2; val cy = t + s / 2; val R = s / 2
                for (i in 0..96) {
                    val a = i / 96.0 * 2 * PI
                    val rr = R * (0.90 + 0.10 * cos(8 * a))
                    val x = (cx + rr * cos(a)).toFloat(); val y = (cy + rr * sin(a)).toFloat()
                    if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
                }
                p.close()
            }
            else -> p.addCircle(l + s / 2, t + s / 2, s / 2, Path.Direction.CW)
        }
    }

    /** Icône posée sur sa forme selon le style (simple / rempli / tonal). */
    private fun styledIcon(c: Canvas, res: Int, x: Float, y: Float, s: Float, color: Int, style: Int, shape: Int) {
        when (style) {
            1 -> { // rempli : forme couleur, icône foncée
                fill.color = color
                shapePath(path, shape, x, y, s); c.drawPath(path, fill)
                painter.drawRes(c, res, x + s * 0.18f, y + s * 0.18f, s * 0.64f, mix(color, Color.BLACK, 0.78f))
            }
            2 -> { // tonal : forme teintée, icône couleur
                fill.color = Color.argb(70, Color.red(color), Color.green(color), Color.blue(color))
                shapePath(path, shape, x, y, s); c.drawPath(path, fill)
                painter.drawRes(c, res, x + s * 0.18f, y + s * 0.18f, s * 0.64f, color)
            }
            else -> painter.drawRes(c, res, x, y, s, color)
        }
    }

    private fun batteryRes(p: Int) = when {
        p < 0 || p >= 95 -> R.drawable.ms_battery_full
        p >= 80 -> R.drawable.ms_battery_6
        p >= 65 -> R.drawable.ms_battery_5
        p >= 50 -> R.drawable.ms_battery_4
        p >= 35 -> R.drawable.ms_battery_3
        p >= 20 -> R.drawable.ms_battery_2
        p >= 8 -> R.drawable.ms_battery_1
        else -> R.drawable.ms_battery_0
    }

    /** Dessine l'événement dans une pilule de largeur w et hauteur hh. */
    fun draw(c: Canvas, a: Act, w: Float, hh: Float, now: Long = SystemClock.uptimeMillis()) {
        val icon = hh * 0.70f
        val pad = (hh - icon) / 2f
        val left = pad + dp(4f)
        val right = w - pad - dp(4f)
        val ts = hh * 0.40f
        val base = hh / 2f + ts * 0.36f
        var x = left
        val t = ((now - a.start) / 500f).coerceIn(0f, 1f)
        val res = if (a.res != 0) a.res else a.icon?.let { painter.res(it) } ?: 0

        // ---- côté gauche
        if (res != 0) {
            c.save()
            if (a.anim == Act.Anim.IN) {
                if (a.motion) { val sc = 0.4f + 0.6f * overshoot(t); c.scale(sc, sc, left + icon / 2f, hh / 2f) }
            } else {
                val shake = if (a.motion) sin(t * PI * 6).toFloat() * dp(3f) * (1f - t) else 0f
                c.translate(shake, 0f)
                val sc = 1f - 0.15f * t
                c.scale(sc, sc, left + icon / 2f, hh / 2f)
            }
            styledIcon(c, res, left, pad, icon, a.iconColor, a.style, a.shape)
            c.restore()
            x = left + icon + dp(8f)
        }
        if (a.left != null) {
            text.textSize = ts; text.color = Color.WHITE; text.textAlign = Paint.Align.LEFT
            c.drawText(ellip(a.left, w * 0.5f), x, base, text)
        }

        // ---- côté droit (petit « pop » à l'apparition si mouvement)
        c.save()
        if (a.motion && a.anim == Act.Anim.IN) {
            val t2 = ((now - a.start - 120) / 500f).coerceIn(0f, 1f)
            val sc = 0.5f + 0.5f * overshoot(t2)
            c.scale(sc, sc, right - icon / 2f, hh / 2f)
        }
        text.textSize = ts; text.textAlign = Paint.Align.RIGHT; text.color = a.color
        when (a.right) {
            Act.Right.NONE -> {}
            Act.Right.TEXT -> c.drawText(ellip(a.rightText ?: "", w * 0.45f), right, base, text)
            Act.Right.RING -> {
                val r = icon / 2f - dp(2f)
                line.strokeWidth = dp(2.8f); line.color = track
                c.drawCircle(right - icon / 2f, hh / 2f, r, line)
                line.color = a.color
                c.drawArc(right - icon / 2f - r, hh / 2f - r, right - icon / 2f + r, hh / 2f + r, -90f, 360f * (a.percent.coerceIn(0, 100) / 100f), false, line)
                if (a.percent >= 0) c.drawText("${a.percent} %", right - icon - dp(8f), base, text)
            }
            Act.Right.BATTERY -> {
                val bw = icon * 1.3f; val bh = icon * 0.6f
                painter.battery(c, right - bw, hh / 2f - bh / 2f, bw, bh, a.percent, a.color)
                if (a.rightText != null) c.drawText(a.rightText, right - bw - dp(8f), base, text)
            }
            Act.Right.BATT_V -> styledIcon(c, batteryRes(a.percent), right - icon, pad, icon, a.color, a.style, a.shape)
            Act.Right.CHECK -> styledIcon(c, R.drawable.ms_check, right - icon, pad, icon, a.color, if (a.style == 0) 1 else a.style, a.shape)
            Act.Right.SMILE -> styledIcon(c, R.drawable.ms_g_mood, right - icon, pad, icon, a.color, a.style, a.shape)
            Act.Right.CROSS -> styledIcon(c, R.drawable.ms_close, right - icon, pad, icon, a.color, if (a.style == 0) 1 else a.style, a.shape)
            Act.Right.BAR -> {
                val bw = w * 0.42f; val bh = hh * 0.22f; val by = hh / 2f - bh / 2f
                fill.color = track
                c.drawRoundRect(right - bw, by, right, by + bh, bh / 2f, bh / 2f, fill)
                fill.color = a.color
                val fw = bw * (a.percent.coerceIn(0, 100) / 100f)
                if (fw > 0f) c.drawRoundRect(right - bw, by, right - bw + max(fw, bh), by + bh, bh / 2f, bh / 2f, fill)
            }
            Act.Right.LOCK_CLOSED, Act.Right.LOCK_OPEN -> {
                val open = if (a.right == Act.Right.LOCK_OPEN) ((now - a.start) / 350f).coerceIn(0f, 1f) else 0f
                val col = if (open > 0f) a.color.takeIf { it != Color.WHITE } ?: Act.GREEN else Color.WHITE
                if (a.style == 0) painter.lock(c, right - icon, pad, icon, col, open)
                else styledIcon(c, if (open > 0.5f) R.drawable.ms_lock_open else R.drawable.ms_lock, right - icon, pad, icon, col, a.style, a.shape)
            }
        }
        c.restore()
        text.textAlign = Paint.Align.LEFT
    }

    /** Animation d'entrée autour de la pilule (durée ~1,3 s). r = rayon des coins de la pilule. */
    fun drawEntry(c: Canvas, a: Act, w: Float, hh: Float, r: Float, now: Long = SystemClock.uptimeMillis()) {
        if (a.entry == 0 || a.anim != Act.Anim.IN) return
        val t = ((now - a.start) / 1300f)
        if (t !in 0f..1f) return
        val col = a.iconColor
        fun withAlpha(al: Float) = Color.argb((255 * al.coerceIn(0f, 1f)).toInt(), Color.red(col), Color.green(col), Color.blue(col))
        when (a.entry) {
            1 -> { // paillettes
                for (i in 0 until 12) {
                    val ang = i / 12.0 * 2 * PI + i * 0.7
                    val dist = dp(4f) + dp(10f) * t
                    val cx = (w / 2 + cos(ang) * (w / 2 + dist - dp(4f))).toFloat()
                    val cy = (hh / 2 + sin(ang) * (hh / 2 + dist - dp(2f))).toFloat()
                    val tw = sin((t * 3 + i * 0.37) * PI).toFloat().coerceAtLeast(0f)
                    val s = dp(2.6f) * tw * (1 - t * 0.5f)
                    fill.color = withAlpha(1f - t)
                    path.reset() // petite étoile à 4 branches
                    path.moveTo(cx, cy - s * 2); path.lineTo(cx + s * 0.5f, cy - s * 0.5f); path.lineTo(cx + s * 2, cy)
                    path.lineTo(cx + s * 0.5f, cy + s * 0.5f); path.lineTo(cx, cy + s * 2); path.lineTo(cx - s * 0.5f, cy + s * 0.5f)
                    path.lineTo(cx - s * 2, cy); path.lineTo(cx - s * 0.5f, cy - s * 0.5f); path.close()
                    c.drawPath(path, fill)
                }
            }
            2 -> { // radar : deux anneaux qui s'élargissent
                for (k in 0..1) {
                    val tk = ((t - k * 0.25f) / 0.75f).coerceIn(0f, 1f)
                    if (tk <= 0f) continue
                    val g = dp(11f) * tk
                    line.strokeWidth = dp(2f) * (1 - tk) + dp(0.5f)
                    line.color = withAlpha(1f - tk)
                    c.drawRoundRect(-g, -g, w + g, hh + g, r + g, r + g, line)
                }
            }
            3 -> { // vague : contour ondulé qui tourne
                path.reset(); path.addRoundRect(-dp(3f), -dp(3f), w + dp(3f), hh + dp(3f), r + dp(3f), r + dp(3f), Path.Direction.CW)
                val pm = PathMeasure(path, true)
                val len = pm.length
                val pos = FloatArray(2); val tan = FloatArray(2)
                val wave = Path()
                val amp = dp(2.6f) * (1 - t)
                var dist = 0f
                while (dist <= len) {
                    pm.getPosTan(dist, pos, tan)
                    val off = amp * sin(dist / dp(9f) * 2 * PI.toFloat() - t * 12f)
                    val nx = -tan[1]; val ny = tan[0]
                    val px = pos[0] + nx * off; val py = pos[1] + ny * off
                    if (dist == 0f) wave.moveTo(px, py) else wave.lineTo(px, py)
                    dist += dp(2f)
                }
                wave.close()
                line.strokeWidth = dp(1.6f)
                line.color = withAlpha(1f - t)
                c.drawPath(wave, line)
            }
            4 -> { // halo : lueur qui pulse puis s'éteint
                val al = sin(t * PI).toFloat()
                glowP.strokeWidth = dp(5f)
                glowP.maskFilter = BlurMaskFilter(dp(6f), BlurMaskFilter.Blur.NORMAL)
                glowP.color = withAlpha(al * 0.9f)
                c.drawRoundRect(0f, 0f, w, hh, r, r, glowP)
            }
        }
    }

    fun animating(a: Act, now: Long = SystemClock.uptimeMillis()) = now - a.start < (if (a.entry != 0) 1400 else 900)
}
