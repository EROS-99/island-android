package com.henoc.island

import android.content.Context
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Icônes Island = Material Symbols (Rounded) de Google, licence Apache 2.0.
 * Fichiers res/drawable/ms_*.xml générés depuis le paquet officiel @material-symbols/svg-400.
 */
class IconPainter(private val ctx: Context) {
    private val cache = HashMap<Int, Drawable>()

    fun res(icon: Act.Icon): Int = when (icon) {
        Act.Icon.EARBUDS -> R.drawable.ms_earbuds
        Act.Icon.HEADPHONES -> R.drawable.ms_headphones
        Act.Icon.SPEAKER -> R.drawable.ms_speaker
        Act.Icon.BOLT -> R.drawable.ms_bolt
        Act.Icon.MOON -> R.drawable.ms_dark_mode
        Act.Icon.BELL -> R.drawable.ms_notifications
        Act.Icon.BELL_OFF -> R.drawable.ms_notifications_off
        Act.Icon.BELL_RING -> R.drawable.ms_notifications_active
        Act.Icon.VIBRATE -> R.drawable.ms_vibration
        Act.Icon.FACE -> R.drawable.ms_unlock_face
        Act.Icon.WIFI -> R.drawable.ms_wifi
        Act.Icon.BLUETOOTH -> R.drawable.ms_bluetooth
        Act.Icon.DATA -> R.drawable.ms_mobile_data
        Act.Icon.TORCH -> R.drawable.ms_flashlight_on
        Act.Icon.SCREENSHOT -> R.drawable.ms_screenshot
        Act.Icon.MUSIC -> R.drawable.ms_music_note
        Act.Icon.TIMER -> R.drawable.ms_timer
        Act.Icon.BATTERY -> R.drawable.ms_battery_full
        Act.Icon.CHECK -> R.drawable.ms_check_circle
        Act.Icon.SLIDERS -> R.drawable.ms_tune
        Act.Icon.GEAR -> R.drawable.ms_settings
        Act.Icon.PALETTE -> R.drawable.ms_palette
        Act.Icon.PAINT -> R.drawable.ms_format_paint
        Act.Icon.APPS -> R.drawable.ms_apps
        Act.Icon.UPDATE -> R.drawable.ms_update
        Act.Icon.INFO -> R.drawable.ms_info
        Act.Icon.LOCK -> R.drawable.ms_lock
        Act.Icon.PLAY -> R.drawable.ms_play_arrow
        Act.Icon.CHEVRON -> R.drawable.ms_chevron_right
        Act.Icon.BACK -> R.drawable.ms_arrow_back
        Act.Icon.TOUCH -> R.drawable.ms_touch_app
        Act.Icon.VOLUME -> R.drawable.ms_volume_up
        Act.Icon.VOLUME_OFF -> R.drawable.ms_volume_off
        Act.Icon.CALL -> R.drawable.ms_call
        Act.Icon.DOWNLOAD -> R.drawable.ms_download
    }

    /** Dessine une icône Material dans le carré (x, y, s). */
    fun drawRes(c: Canvas, resId: Int, x: Float, y: Float, s: Float, color: Int) {
        val d = cache.getOrPut(resId) { ctx.getDrawable(resId)!!.mutate() }
        d.setTint(color)
        d.setBounds(x.roundToInt(), y.roundToInt(), (x + s).roundToInt(), (y + s).roundToInt())
        d.draw(c)
    }

    fun icon(c: Canvas, icon: Act.Icon, x: Float, y: Float, s: Float, color: Int) = drawRes(c, res(icon), x, y, s, color)

    fun bolt(c: Canvas, x: Float, y: Float, s: Float, color: Int) = drawRes(c, R.drawable.ms_bolt, x, y, s, color)

    /** Batterie horizontale (icône Material couchée), remplie selon le pourcentage. */
    fun battery(c: Canvas, x: Float, y: Float, w: Float, h: Float, pct: Int, color: Int) {
        val id = when {
            pct < 0 || pct >= 95 -> R.drawable.ms_battery_full
            pct >= 80 -> R.drawable.ms_battery_6
            pct >= 65 -> R.drawable.ms_battery_5
            pct >= 50 -> R.drawable.ms_battery_4
            pct >= 35 -> R.drawable.ms_battery_3
            pct >= 20 -> R.drawable.ms_battery_2
            pct >= 8 -> R.drawable.ms_battery_1
            else -> R.drawable.ms_battery_0
        }
        val s = w * 1.2f
        val cx = x + w / 2f
        val cy = y + h / 2f
        c.save()
        c.rotate(90f, cx, cy)
        drawRes(c, id, cx - s / 2f, cy - s / 2f, s, color)
        c.restore()
    }

    /** Cadenas : fermé, puis ouvert avec un petit « pop » quand open passe de 0 à 1. */
    fun lock(c: Canvas, x: Float, y: Float, s: Float, color: Int, open: Float) {
        val pop = 1f + 0.18f * sin(open * PI).toFloat()
        c.save()
        c.scale(pop, pop, x + s / 2f, y + s / 2f)
        drawRes(c, if (open > 0.5f) R.drawable.ms_lock_open else R.drawable.ms_lock, x, y, s, color)
        c.restore()
    }
}
