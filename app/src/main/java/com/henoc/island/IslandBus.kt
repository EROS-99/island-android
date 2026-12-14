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
    }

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
