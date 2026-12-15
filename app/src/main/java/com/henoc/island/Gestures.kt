package com.henoc.island

import android.content.Context

/** Gestes sur la pilule fermée et actions possibles. */
object Gestures {
    const val TAP = "g_tap"
    const val DOUBLE = "g_double"
    const val LONG = "g_long"
    const val LEFT = "g_left"
    const val RIGHT = "g_right"

    // Actions
    const val OPEN = 0
    const val PLAY_PAUSE = 1
    const val NEXT = 2
    const val PREV = 3
    const val CONTROLS = 4
    const val TIMER = 5
    const val TORCH = 6
    const val SCREENSHOT = 7
    const val LOCK = 8
    const val APP = 9
    const val NONE = 10
    const val DND = 11

    data class Action(val id: Int, val label: String, val icon: Int)

    val actions = listOf(
        Action(OPEN, "Ouvrir la pilule", R.drawable.ms_touch_app),
        Action(PLAY_PAUSE, "Lecture / pause", R.drawable.ms_play_arrow),
        Action(NEXT, "Piste suivante", R.drawable.ms_skip_next),
        Action(PREV, "Piste précédente", R.drawable.ms_skip_previous),
        Action(CONTROLS, "Ouvrir les contrôles", R.drawable.ms_tune),
        Action(TIMER, "Ouvrir le minuteur", R.drawable.ms_timer),
        Action(TORCH, "Torche", R.drawable.ms_flashlight_on),
        Action(DND, "Ne pas déranger", R.drawable.ms_dark_mode),
        Action(SCREENSHOT, "Capture d'écran", R.drawable.ms_screenshot),
        Action(LOCK, "Verrouiller l'écran", R.drawable.ms_lock),
        Action(APP, "Ouvrir une appli", R.drawable.ms_apps),
        Action(NONE, "Ne rien faire", R.drawable.ms_close),
    )

    data class Gesture(val key: String, val label: String, val def: Int)

    val gestures = listOf(
        Gesture(TAP, "Appui simple", OPEN),
        Gesture(DOUBLE, "Double appui", NONE),
        Gesture(LONG, "Appui long", CONTROLS),
        Gesture(LEFT, "Glisser à gauche", NEXT),
        Gesture(RIGHT, "Glisser à droite", PREV),
    )

    fun action(c: Context, key: String): Int =
        Prefs.sp(c).getInt(key, gestures.firstOrNull { it.key == key }?.def ?: NONE)

    fun app(c: Context, key: String): String? = Prefs.sp(c).getString("${key}_app", null)

    fun set(c: Context, key: String, action: Int, pkg: String? = null) {
        Prefs.sp(c).edit().putInt(key, action).apply {
            if (pkg != null) putString("${key}_app", pkg)
        }.apply()
    }

    fun describe(c: Context, key: String): String {
        val a = action(c, key)
        if (a == APP) {
            val pkg = app(c, key) ?: return "Ouvrir une appli"
            return try {
                val pm = c.packageManager
                "Ouvrir " + pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0))
            } catch (_: Exception) { "Ouvrir une appli" }
        }
        return actions.firstOrNull { it.id == a }?.label ?: "Ne rien faire"
    }
}
