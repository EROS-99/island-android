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
        fun onPreviewEvent(key: String) {}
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
    fun previewEvent(key: String) { main.post { listener?.onPreviewEvent(key) } }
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

    // Fond / état au repos / plusieurs cartes
    const val IDLE_STYLE = "idle_style"   // 0 pilule, 1 point, 2 masquée
    const val BG_COLOR = "bg_color"       // index dans BG_COLORS
    const val BORDER = "border"           // 0 aucun, 1 fin, 2 épais
    const val GLOW = "glow"
    const val TOUCH_FX = "touch_fx"
    const val MULTI = "multi"             // 0 bulle, 1 alterner, 2 une seule
    const val CARD_ORDER = "card_order"
    const val REDUCE_ANIM = "reduce_anim"

    val BG_NAMES = listOf("Noir", "Graphite", "Bleu nuit", "Violet", "Bordeaux", "Forêt", "Material You")
    private val BG_COLORS = intArrayOf(
        0xFF000000.toInt(), 0xFF1C1C1E.toInt(), 0xFF0B1A33.toInt(), 0xFF1E1033.toInt(),
        0xFF2A0E14.toInt(), 0xFF0E2216.toInt(),
    )

    fun bgColor(c: Context): Int = bgColorAt(c, sp(c).getInt(BG_COLOR, 0))

    fun bgColorAt(c: Context, i: Int): Int {
        if (i == 6 && android.os.Build.VERSION.SDK_INT >= 31) return c.getColor(android.R.color.system_accent1_900)
        return BG_COLORS.getOrElse(i) { BG_COLORS[0] }
    }
    fun idleStyle(c: Context) = sp(c).getInt(IDLE_STYLE, 0)
    fun border(c: Context) = sp(c).getInt(BORDER, 0)
    fun multi(c: Context) = sp(c).getInt(MULTI, 0)

    val DEFAULT_ORDER = listOf("call", "timer", "progress", "music", "charge")
    fun cardOrder(c: Context): List<String> {
        val saved = sp(c).getString(CARD_ORDER, null)?.split(',')?.filter { it in DEFAULT_ORDER } ?: emptyList()
        return saved + DEFAULT_ORDER.filter { it !in saved }
    }
    fun setCardOrder(c: Context, order: List<String>) = sp(c).edit().putString(CARD_ORDER, order.joinToString(",")).apply()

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

/** Icône et couleur personnalisées pour chaque mini-événement. */
object EventStyle {
    /** Icônes proposées (Material Symbols, res/drawable/ms_g_<nom>.xml). */
    val GALLERY = listOf("bolt", "electric_bolt", "power", "battery_charging_full", "charger", "ev_station", "flash_on", "earbuds", "earbuds_battery", "headphones", "headset_mic", "speaker", "speaker_group", "bluetooth", "bluetooth_connected", "music_note", "graphic_eq", "surround_sound", "wifi", "wifi_2_bar", "network_wifi", "router", "public", "language", "dark_mode", "bedtime", "nightlight", "do_not_disturb_on", "notifications_paused", "self_improvement", "lock_open", "lock_open_right", "face", "fingerprint", "key", "shield", "verified_user", "familiar_face_and_zone", "battery_alert", "battery_1_bar", "warning", "energy_savings_leaf", "eco", "favorite", "star", "rocket_launch", "sunny", "local_fire_department", "water_drop", "pets", "mood", "celebration", "diamond", "sports_esports", "coffee", "headphones_battery", "notifications", "notifications_active", "mobile_vibrate", "volume_up", "campaign")

    /** 0 = couleur automatique. */
    val COLORS = intArrayOf(
        0, 0xFF5BD68A.toInt(), 0xFF6FA8FF.toInt(), 0xFF64D2FF.toInt(), 0xFFB69CFF.toInt(),
        0xFFFF8FB1.toInt(), 0xFFFFB86B.toInt(), 0xFFFFD60A.toInt(), 0xFFFF6B6B.toInt(), 0xFFFFFFFF.toInt(),
    )

    fun resOf(c: Context, name: String) = c.resources.getIdentifier("ms_g_$name", "drawable", c.packageName)
    fun iconName(c: Context, key: String): String? = Prefs.sp(c).getString("icon_$key", null)
    fun color(c: Context, key: String): Int = Prefs.sp(c).getInt("color_$key", 0)

    fun set(c: Context, key: String, name: String?, color: Int) {
        Prefs.sp(c).edit().apply {
            if (name == null) remove("icon_$key") else putString("icon_$key", name)
            putInt("color_$key", color)
        }.apply()
    }

    /** Applique les choix de l'utilisateur à une activité. */
    fun apply(c: Context, key: String, a: Act): Act {
        val n = iconName(c, key)
        val r = if (n != null) resOf(c, n) else 0
        val col = color(c, key)
        return a.copy(res = if (r != 0) r else a.res, iconColor = if (col != 0) col else a.iconColor)
    }
}
