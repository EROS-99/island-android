package com.henoc.island

import android.app.PendingIntent
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.media.session.MediaController
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

data class MediaInfo(
    val title: String,
    val artist: String,
    val art: Bitmap?,
    val playing: Boolean,
    val durationMs: Long,
    val positionMs: Long,
    val positionUpdatedAt: Long, // elapsedRealtime
    val speed: Float,
) {
    fun currentPosition(): Long {
        if (!playing || positionUpdatedAt <= 0) return positionMs
        val p = positionMs + ((SystemClock.elapsedRealtime() - positionUpdatedAt) * speed).toLong()
        return if (durationMs > 0) p.coerceIn(0, durationMs) else p
    }
}

data class CallInfo(
    val key: String,
    val name: String,
    val startedAt: Long,      // System.currentTimeMillis() du début d'appel (0 si entrant)
    val incoming: Boolean,
    val intent: PendingIntent?,
)

data class ProgressInfo(
    val key: String,
    val appLabel: String,
    val title: String,
    val progress: Int,
    val max: Int,
    val indeterminate: Boolean,
    val icon: Drawable?,
    val intent: PendingIntent?,
) {
    fun fraction() = if (max > 0) (progress.toFloat() / max).coerceIn(0f, 1f) else 0f
}

data class NotifInfo(
    val pkg: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val icon: Drawable?,
    val intent: PendingIntent?,
)

/** Petit bus d'événements partagé entre les services et la vue (même processus). */
object IslandBus {
    interface Listener {
        fun onMediaChanged()
        fun onNotification(n: NotifInfo)
        fun onTimerChanged()
        fun onTimerFinished()
        fun onPreview(kind: Int) {}
        fun onStateChanged() {}
    }

    @Volatile var call: CallInfo? = null
        private set
    @Volatile var progress: ProgressInfo? = null
        private set

    fun setCall(c: CallInfo?) { main.post { call = c; listener?.onStateChanged() } }
    fun setProgress(pr: ProgressInfo?) { main.post { progress = pr; listener?.onStateChanged() } }

    @Volatile var media: MediaInfo? = null
        private set
    var transport: MediaController.TransportControls? = null
        private set
    var listener: Listener? = null

    private val main = Handler(Looper.getMainLooper())

    fun setMedia(m: MediaInfo?, t: MediaController.TransportControls?) {
        main.post { media = m; transport = t; listener?.onMediaChanged() }
    }

    fun notify(n: NotifInfo) { main.post { listener?.onNotification(n) } }
    fun timerChanged() { main.post { listener?.onTimerChanged() } }
    fun timerFinished() { main.post { listener?.onTimerFinished() } }

    /** Aperçu en direct depuis les réglages : 0 = repos, 1 = mini, 2 = ouvert, 3 = notification. */
    fun preview(kind: Int) { main.post { listener?.onPreview(kind) } }
}

object Prefs {
    private const val NAME = "island"
    const val W = "w"
    const val H = "h"
    const val Y = "y"
    const val X = "x"
    const val NOTIFS = "notifs"
    const val HIDE_HEADSUP = "hide_headsup"
    const val SCALE = "scale"
    const val OPACITY = "opacity"

    fun sp(c: Context) = c.getSharedPreferences(NAME, Context.MODE_PRIVATE)
    fun width(c: Context) = sp(c).getInt(W, 120)
    fun height(c: Context) = sp(c).getInt(H, 34)
    fun offsetY(c: Context) = sp(c).getInt(Y, 10)
    fun offsetX(c: Context) = sp(c).getInt(X, 0)
    fun notifs(c: Context) = sp(c).getBoolean(NOTIFS, true)
    fun hideHeadsUp(c: Context) = sp(c).getBoolean(HIDE_HEADSUP, true)
    fun scale(c: Context) = sp(c).getInt(SCALE, 100)

    // Mini-événements
    const val EV_CHARGE_ON = "ev_charge_on"
    const val EV_CHARGE_OFF = "ev_charge_off"
    const val EV_BT_ON = "ev_bt_on"
    const val EV_BT_OFF = "ev_bt_off"
    const val EV_WIFI = "ev_wifi"
    const val EV_RINGER = "ev_ringer"
    const val EV_DND = "ev_dnd"
    const val EV_UNLOCK = "ev_unlock"
    const val EV_BATT_LOW = "ev_batt_low"
    // Cartes dynamiques
    const val CARD_MEDIA = "card_media"
    const val CARD_TIMER = "card_timer"
    const val CARD_CHARGE = "card_charge"
    const val CARD_VOLUME = "card_volume"
    const val CARD_PROGRESS = "card_progress"
    const val CARD_CALL = "card_call"
    // Animations / retour haptique
    const val ANIM_STYLE = "anim_style"   // 0 souple, 1 sec
    const val BOUNCE = "bounce"           // 0 aucun … 3 max
    const val ANIM_DUR = "anim_dur"       // % de la durée normale
    const val HAPTICS = "haptics"
    const val BLOCKED = "blocked_apps"

    fun on(c: Context, key: String, def: Boolean = true) = sp(c).getBoolean(key, def)
    fun animStyle(c: Context) = sp(c).getInt(ANIM_STYLE, 0)
    fun bounce(c: Context) = sp(c).getInt(BOUNCE, 1)
    fun animDur(c: Context) = sp(c).getInt(ANIM_DUR, 100)
    fun blocked(c: Context): Set<String> = sp(c).getStringSet(BLOCKED, emptySet()) ?: emptySet()
    fun appAllowed(c: Context, pkg: String) = pkg !in blocked(c)
    fun setBlocked(c: Context, pkg: String, block: Boolean) {
        val set = blocked(c).toMutableSet()
        if (block) set += pkg else set -= pkg
        sp(c).edit().putStringSet(BLOCKED, set).apply()
    }
    fun opacity(c: Context) = sp(c).getInt(OPACITY, 100)
}

/**
 * Masque les bannières (heads-up) du système pour ne garder que la pilule Island.
 * Les notifications restent dans le volet, avec son et vibration.
 * Nécessite WRITE_SECURE_SETTINGS (déjà accordée via ADB).
 */
object HeadsUp {
    private const val KEY = "heads_up_notifications_enabled"

    fun apply(c: Context) {
        val hide = Prefs.notifs(c) && Prefs.hideHeadsUp(c)
        set(c, enabled = !hide)
    }

    fun restore(c: Context) = set(c, enabled = true)

    private fun set(c: Context, enabled: Boolean) {
        if (!A11yGuard.canAutoFix(c)) return
        try {
            android.provider.Settings.Global.putInt(c.contentResolver, KEY, if (enabled) 1 else 0)
        } catch (_: Exception) {}
    }
}
