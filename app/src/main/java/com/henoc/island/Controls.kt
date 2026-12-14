package com.henoc.island

import android.accessibilityservice.AccessibilityService
import android.app.NotificationManager
import android.bluetooth.BluetoothAdapter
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

    fun wifi(c: Context) = open(c, Intent(Settings.Panel.ACTION_WIFI))
    fun data(c: Context) = open(c, Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY))

    fun bluetooth(c: Context) {
        if (!btOn(c)) {
            try { open(c, Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)); return } catch (_: Exception) {}
        }
        open(c, Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
    }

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

    /** Sonnerie → Vibreur → Silencieux → Sonnerie */
    fun cycleRinger(c: Context) {
        val am = c.getSystemService(AudioManager::class.java) ?: return
        val next = when (am.ringerMode) {
            AudioManager.RINGER_MODE_NORMAL -> AudioManager.RINGER_MODE_VIBRATE
            AudioManager.RINGER_MODE_VIBRATE -> AudioManager.RINGER_MODE_SILENT
            else -> AudioManager.RINGER_MODE_NORMAL
        }
        try { am.ringerMode = next } catch (_: SecurityException) {
            open(c, Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        }
    }

    fun screenshot() {
        main.postDelayed({ service?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT) }, 450)
    }

    fun lock() { service?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) }
}
