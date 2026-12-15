package com.henoc.island

import android.graphics.Color
import android.os.SystemClock

/** Une « activité » courte affichée dans la pilule (écouteurs, batterie, Ne pas déranger…). */
data class Act(
    val icon: Icon?,
    val iconColor: Int = Color.WHITE,
    val left: String? = null,
    val right: Right = Right.NONE,
    val rightText: String? = null,
    val color: Int = Color.WHITE,
    val percent: Int = -1,
    val wide: Boolean = true,
    val tag: String? = null,
    val anim: Anim = Anim.IN,
    val res: Int = 0,          // icône personnalisée (remplace « icon » si ≠ 0)
    val style: Int = 2,        // 0 simple, 1 rempli, 2 tonal
    val shape: Int = 0,        // 0 cercle, 1 squircle, 2 carré arrondi, 3 carré, 4 cookie
    val motion: Boolean = true,
    val entry: Int = 0,        // 0 aucune, 1 paillettes, 2 radar, 3 vague, 4 halo
    val ev: String? = null,
    val start: Long = SystemClock.uptimeMillis(),
) {
    enum class Anim { IN, OUT }
    enum class Icon { EARBUDS, HEADPHONES, SPEAKER, BOLT, MOON, BELL, BELL_OFF, VIBRATE, FACE, WIFI, BLUETOOTH, DATA, TORCH, SCREENSHOT, MUSIC, TIMER, BATTERY, CHECK, BELL_RING, SLIDERS, GEAR, PALETTE, PAINT, APPS, UPDATE, INFO, LOCK, PLAY, CHEVRON, BACK, TOUCH, VOLUME, VOLUME_OFF, CALL, DOWNLOAD }
    enum class Right { NONE, TEXT, RING, BATTERY, LOCK_CLOSED, LOCK_OPEN, CHECK, BAR, BATT_V, SMILE, CROSS }

    companion object {
        const val GREEN = 0xFF30D158.toInt()
        const val RED = 0xFFFF453A.toInt()
        const val PURPLE = 0xFFBF5AF2.toInt()
        const val GREY = 0xFF98989F.toInt()
        const val BLUE = 0xFF0A84FF.toInt()
        fun levelColor(p: Int) = if (p in 0..20) RED else GREEN
    }
}
