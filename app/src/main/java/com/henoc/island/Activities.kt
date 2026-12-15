package com.henoc.island

import android.Manifest
import android.app.KeyguardManager
import android.app.NotificationManager
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * Détecte les événements « activité » : écouteurs/enceinte, batterie faible,
 * déverrouillage, Ne pas déranger, mode silencieux.
 */
class Activities(private val ctx: Context, private val view: () -> IslandView?) {

    private val h = Handler(Looper.getMainLooper())
    private val am = ctx.getSystemService(AudioManager::class.java)
    private var audioReady = false
    private val recentDevices = HashMap<String, Long>()
    private var lastDnd = 0L
    private var lowWarnedAt = 101

    // ---------------------------------------------------------------- appareils audio

    private val audioCb = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
            // Le 1er appel liste les appareils déjà branchés : on l'ignore
            if (!audioReady) { audioReady = true; return }
            for (d in added) {
                if (!d.isSink) continue
                val wired = d.type in WIRED
                val bt = d.type in BT
                if (!wired && !bt) continue
                val key = d.address.ifBlank { d.productName?.toString() ?: d.type.toString() }
                val now = SystemClock.uptimeMillis()
                if ((recentDevices[key] ?: 0L) > now - 5000) continue   // A2DP + autre profil du même appareil
                recentDevices[key] = now
                announce(d, wired)
            }
        }

        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
            if (!Prefs.on(ctx, Prefs.EV_BT_OFF)) return
            for (d in removed) {
                if (!d.isSink) continue
                val wired = d.type in WIRED
                if (!wired && d.type !in BT) continue
                val key = "off:" + d.address.ifBlank { d.productName?.toString() ?: d.type.toString() }
                val now = SystemClock.uptimeMillis()
                if ((recentDevices[key] ?: 0L) > now - 5000) continue
                recentDevices[key] = now
                val dev = if (wired) null else btDevice(d.address)
                val name = (try { dev?.name } catch (_: SecurityException) { null })
                    ?: d.productName?.toString()?.takeIf { it.isNotBlank() }
                    ?: if (wired) "Écouteurs" else "Bluetooth"
                view()?.showActivity(EventStyle.apply(ctx, Prefs.EV_BT_OFF,
                    Act(iconFor(d, dev, name, wired), Act.GREY, right = Act.Right.TEXT,
                        rightText = "Déconnecté", color = Act.GREY, anim = Act.Anim.OUT, tag = "off:$name")),
                    2500,
                )
            }
        }
    }

    private fun hasBtPerm() = Build.VERSION.SDK_INT < 31 ||
        ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private fun btDevice(address: String): BluetoothDevice? = try {
        if (!hasBtPerm() || address.isBlank()) null
        else ctx.getSystemService(BluetoothManager::class.java)?.adapter?.getRemoteDevice(address)
    } catch (_: Exception) { null }

    private fun btBattery(d: BluetoothDevice?): Int = try {
        if (d == null) -1 else (d.javaClass.getMethod("getBatteryLevel").invoke(d) as? Int) ?: -1
    } catch (_: Throwable) { -1 }

    private fun announce(info: AudioDeviceInfo, wired: Boolean) {
        if (!Prefs.on(ctx, Prefs.EV_BT_ON)) return
        val dev = if (wired) null else btDevice(info.address)
        val name = (try { dev?.name } catch (_: SecurityException) { null })
            ?: info.productName?.toString()?.takeIf { it.isNotBlank() }
            ?: if (wired) "Écouteurs" else "Bluetooth"
        val icon = iconFor(info, dev, name, wired)
        val pct = btBattery(dev)
        val tag = "dev:$name"
        view()?.showActivity(EventStyle.apply(ctx, Prefs.EV_BT_ON, deviceAct(icon, name, pct, wired, tag)), 4000)
        // La batterie des écouteurs arrive souvent 1-2 s après la connexion
        if (dev != null && pct < 0) {
            for (delay in longArrayOf(1500, 3000)) h.postDelayed({
                val p = btBattery(dev)
                val cur = view()?.currentAct
                if (p >= 0 && cur?.tag == tag) view()?.updateActivity(EventStyle.apply(ctx, Prefs.EV_BT_ON, deviceAct(icon, name, p, false, tag)).copy(start = cur.start))
            }, delay)
        }
    }

    private fun deviceAct(icon: Act.Icon, name: String, pct: Int, wired: Boolean, tag: String) =
        if (pct >= 0) Act(icon, right = Act.Right.RING, percent = pct, color = Act.levelColor(pct), tag = tag)
        else Act(icon, right = Act.Right.TEXT, rightText = if (wired) "Branché" else name, color = Act.GREY, tag = tag)

    private fun iconFor(info: AudioDeviceInfo, dev: BluetoothDevice?, name: String, wired: Boolean): Act.Icon {
        if (wired) return Act.Icon.HEADPHONES
        if (Build.VERSION.SDK_INT >= 31 && info.type == AudioDeviceInfo.TYPE_BLE_SPEAKER) return Act.Icon.SPEAKER
        val n = name.lowercase()
        if (listOf("bud", "pod", "tws", "earbud", "ear ", "ear(", "earphone", "écouteur", "air", "lp40", "i12").any { it in n })
            return Act.Icon.EARBUDS
        if (listOf("speaker", "enceinte", "boom", "jbl", "flip", "charge", "soundbar", "woofer", "party", "xtreme", "sound bar", "pulse", "go ")
                .any { it in n }) return Act.Icon.SPEAKER
        if (listOf("headphone", "casque", "wh-", "xm", "studio", "qc", "over").any { it in n }) return Act.Icon.HEADPHONES
        val cls = try { dev?.bluetoothClass?.deviceClass } catch (_: Exception) { null }
        return when (cls) {
            BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER,
            BluetoothClass.Device.AUDIO_VIDEO_HIFI_AUDIO,
            BluetoothClass.Device.AUDIO_VIDEO_PORTABLE_AUDIO -> Act.Icon.SPEAKER
            BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES -> Act.Icon.HEADPHONES
            else -> Act.Icon.EARBUDS
        }
    }

    // ---------------------------------------------------------------- diffusions système

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> if (!Prefs.on(c, Prefs.EV_UNLOCK)) return
            }
            when (i.action) {
                Intent.ACTION_SCREEN_ON -> {
                    val locked = c.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
                    if (locked) view()?.showActivity(EventStyle.apply(c, Prefs.EV_UNLOCK,
                        Act(Act.Icon.FACE, right = Act.Right.LOCK_CLOSED, wide = false, tag = "lock")), 5000)
                }
                Intent.ACTION_USER_PRESENT -> view()?.showActivity(EventStyle.apply(c, Prefs.EV_UNLOCK,
                    Act(Act.Icon.FACE, Act.GREEN, right = Act.Right.LOCK_OPEN, wide = false, tag = "unlock")), 1500)

                NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED -> {
                    lastDnd = SystemClock.uptimeMillis()
                    if (!Prefs.on(c, Prefs.EV_DND)) return
                    // Effet de bord du bouton Sonnerie/Vibreur : on n'affiche rien
                    if (SystemClock.uptimeMillis() - Controls.lastRingerChange < 1500) return
                    val f = c.getSystemService(NotificationManager::class.java)?.currentInterruptionFilter
                    val on = f != null && f != NotificationManager.INTERRUPTION_FILTER_ALL &&
                        f != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
                    view()?.showActivity(EventStyle.apply(c, Prefs.EV_DND,
                        if (on) Act(Act.Icon.MOON, Act.PURPLE, right = Act.Right.TEXT, rightText = "Activé", color = Act.PURPLE)
                        else Act(Act.Icon.MOON, Act.GREY, right = Act.Right.TEXT, rightText = "Désactivé", color = Act.GREY, anim = Act.Anim.OUT)),
                        2200,
                    )
                }

                AudioManager.RINGER_MODE_CHANGED_ACTION -> {
                    if (isInitialStickyBroadcast) return
                    if (!Prefs.on(c, Prefs.EV_RINGER)) return
                    if (SystemClock.uptimeMillis() - lastDnd < 2000) return   // déjà affiché par Ne pas déranger
                    val a = when (i.getIntExtra(AudioManager.EXTRA_RINGER_MODE, -1)) {
                        AudioManager.RINGER_MODE_SILENT ->
                            Act(Act.Icon.BELL_OFF, Act.RED, right = Act.Right.TEXT, rightText = "Silencieux", color = Act.RED)
                        AudioManager.RINGER_MODE_VIBRATE ->
                            Act(Act.Icon.VIBRATE, right = Act.Right.TEXT, rightText = "Vibreur")
                        AudioManager.RINGER_MODE_NORMAL ->
                            Act(Act.Icon.BELL, right = Act.Right.TEXT, rightText = "Sonnerie")
                        else -> null
                    }
                    a?.let { view()?.showActivity(EventStyle.apply(c, Prefs.EV_RINGER, it), 2000) }
                }

                "android.media.VOLUME_CHANGED_ACTION" -> {
                    if (i.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1) != AudioManager.STREAM_MUSIC) return
                    if (!Prefs.on(c, Prefs.CARD_VOLUME)) return
                    val a = am ?: return
                    val max = a.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                    val pct = a.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max
                    view()?.showActivity(
                        Act(if (pct == 0) Act.Icon.VOLUME_OFF else Act.Icon.VOLUME, right = Act.Right.BAR,
                            percent = pct, color = Color.WHITE, tag = "vol", anim = Act.Anim.IN,
                            start = view()?.currentAct?.takeIf { it.tag == "vol" }?.start ?: SystemClock.uptimeMillis()),
                        1600,
                    )
                }

                "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED" -> {
                    val p = i.getIntExtra("android.bluetooth.device.extra.BATTERY_LEVEL", -1)
                    val cur = view()?.currentAct ?: return
                    if (p >= 0 && cur.tag?.startsWith("dev:") == true && cur.right != Act.Right.RING) {
                        view()?.updateActivity(cur.copy(right = Act.Right.RING, percent = p, color = Act.levelColor(p)))
                    }
                }
            }
        }
    }

    /** Appelé à chaque ACTION_BATTERY_CHANGED : alerte batterie faible à 20 %, 10 % et 5 %. */
    fun onBattery(pct: Int, charging: Boolean, initial: Boolean) {
        if (pct < 0) return
        if (charging) { lowWarnedAt = 101; return }
        val threshold = listOf(5, 10, 20).firstOrNull { pct <= it } ?: return
        if (initial) { lowWarnedAt = threshold; return }
        if (threshold < lowWarnedAt) {
            lowWarnedAt = threshold
            if (!Prefs.on(ctx, Prefs.EV_BATT_LOW)) return
            view()?.showActivity(EventStyle.apply(ctx, Prefs.EV_BATT_LOW,
                Act(null, Act.RED, left = "Batterie faible", right = Act.Right.BATTERY, rightText = "$pct %",
                    color = Act.RED, percent = pct)),
                4500,
            )
        }
    }

    // ---------------------------------------------------------------- Wi‑Fi

    private var wifiReadyAt = 0L
    private val wifiCb = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            h.post {
                if (SystemClock.uptimeMillis() < wifiReadyAt || !Prefs.on(ctx, Prefs.EV_WIFI)) return@post
                view()?.showActivity(EventStyle.apply(ctx, Prefs.EV_WIFI, Act(Act.Icon.WIFI, Act.BLUE, right = Act.Right.CHECK, color = Act.GREEN, tag = "wifi")), 2200)
            }
        }
        override fun onLost(network: Network) {
            h.post {
                if (SystemClock.uptimeMillis() < wifiReadyAt || !Prefs.on(ctx, Prefs.EV_WIFI)) return@post
                view()?.showActivity(EventStyle.apply(ctx, Prefs.EV_WIFI, Act(Act.Icon.WIFI, Act.GREY, right = Act.Right.TEXT, rightText = "Déconnecté",
                    color = Act.GREY, anim = Act.Anim.OUT, tag = "wifi")), 2200)
            }
        }
    }

    fun start() {
        am?.registerAudioDeviceCallback(audioCb, h)
        try {
            wifiReadyAt = SystemClock.uptimeMillis() + 3000   // ignore l'état déjà connecté au démarrage
            ctx.getSystemService(ConnectivityManager::class.java)?.registerNetworkCallback(
                NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), wifiCb)
        } catch (_: Exception) {}
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
            addAction("android.bluetooth.device.action.BATTERY_LEVEL_CHANGED")
            addAction("android.media.VOLUME_CHANGED_ACTION")
        }
        if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED)
        else ctx.registerReceiver(receiver, f)
    }

    fun stop() {
        try { ctx.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(wifiCb) } catch (_: Exception) {}
        try { am?.unregisterAudioDeviceCallback(audioCb) } catch (_: Exception) {}
        try { ctx.unregisterReceiver(receiver) } catch (_: Exception) {}
        h.removeCallbacksAndMessages(null)
    }

    companion object {
        private val WIRED = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET,
        )
        private val BT = buildSet {
            add(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
            if (Build.VERSION.SDK_INT >= 31) { add(AudioDeviceInfo.TYPE_BLE_HEADSET); add(AudioDeviceInfo.TYPE_BLE_SPEAKER) }
        }
    }
}
