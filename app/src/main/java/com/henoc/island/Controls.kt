package com.henoc.island

import android.accessibilityservice.AccessibilityService
import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings

/** Raccourcis de l'onglet « Contrôles ». */
object Controls {
    var service: AccessibilityService? = null
    @Volatile var lastRingerChange = 0L
    @Volatile var torchOn = false
        private set
    private var torchId: String? = null
    private val main = Handler(Looper.getMainLooper())

    fun init(c: Context) {
        try {
            val cm = c.getSystemService(CameraManager::class.java) ?: return
            torchId = cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            cm.registerTorchCallback(object : CameraManager.TorchCallback() {
                override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                    if (cameraId == torchId) torchOn = enabled
                }
            }, main)
        } catch (_: Exception) {}
    }

    // ---- états
    fun wifiOn(c: Context) = try { c.applicationContext.getSystemService(WifiManager::class.java)?.isWifiEnabled == true } catch (_: Exception) { false }
    fun btOn(c: Context) = try { c.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true } catch (_: Exception) { false }
    fun dndOn(c: Context): Boolean {
        val f = c.getSystemService(NotificationManager::class.java)?.currentInterruptionFilter ?: return false
        return f != NotificationManager.INTERRUPTION_FILTER_ALL && f != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
    }
    fun ringer(c: Context) = c.getSystemService(AudioManager::class.java)?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL

    // ---- actions
    private fun open(c: Context, i: Intent) {
        try { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
    }

    private fun tile(labels: List<String>, fallback: () -> Unit) {
        val s = service as? IslandService
        if (s != null) s.toggleQsTile(labels, fallback) else fallback()
    }

    fun wifi(c: Context) = tile(listOf("wi-fi", "wifi", "wlan")) { open(c, Intent(Settings.Panel.ACTION_WIFI)) }

    fun data(c: Context) = tile(listOf("données mobiles", "données cellulaires", "mobile data", "cellular data", "données")) {
        open(c, Intent(Settings.ACTION_DATA_ROAMING_SETTINGS))
    }

    fun bluetooth(c: Context) = tile(listOf("bluetooth")) { open(c, Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }

    fun torch(c: Context) {
        try {
            val id = torchId ?: return
            c.getSystemService(CameraManager::class.java)?.setTorchMode(id, !torchOn)
        } catch (_: Exception) {}
    }

    fun dnd(c: Context) {
        val target = if (dndOn(c)) NotificationManager.INTERRUPTION_FILTER_ALL else NotificationManager.INTERRUPTION_FILTER_PRIORITY
        val l = NotifListener.instance
        if (l != null) { l.requestInterruptionFilter(target); return }
        val nm = c.getSystemService(NotificationManager::class.java)
        if (nm?.isNotificationPolicyAccessGranted == true) nm.setInterruptionFilter(target)
        else open(c, Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
    }

    /** Sonnerie ↔ Vibreur (sans jamais toucher à Ne pas déranger). */
    fun cycleRinger(c: Context) {
        val am = c.getSystemService(AudioManager::class.java) ?: return
        val dndBefore = dndOn(c)
        lastRingerChange = android.os.SystemClock.uptimeMillis()
        val next = if (am.ringerMode == AudioManager.RINGER_MODE_NORMAL) AudioManager.RINGER_MODE_VIBRATE
        else AudioManager.RINGER_MODE_NORMAL
        try { am.ringerMode = next } catch (_: SecurityException) { return }
        // Certains téléphones activent Ne pas déranger en même temps : on l'annule
        if (!dndBefore) main.postDelayed({
            if (dndOn(c)) NotifListener.instance?.requestInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
        }, 350)
    }

    fun screenshot() {
        main.postDelayed({ service?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT) }, 450)
    }

    fun lock() { service?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) }
}
