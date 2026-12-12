package com.henoc.island

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings

/** Garde-fou : réactive le service d'accessibilité quand le système (ou l'économiseur de batterie) le coupe. */
object A11yGuard {
    private const val CHANNEL = "island_guard"
    private const val NOTIF_ID = 42
    private val main = Handler(Looper.getMainLooper())

    private fun me(c: Context) = ComponentName(c, IslandService::class.java)

    fun isEnabledInSettings(c: Context): Boolean {
        val s = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return s.split(':').any { ComponentName.unflattenFromString(it) == me(c) }
    }

    fun canAutoFix(c: Context) =
        c.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    private fun writeList(c: Context, include: Boolean) {
        val cr = c.contentResolver
        val cur = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val list = cur.split(':').filter { it.isNotBlank() && ComponentName.unflattenFromString(it) != me(c) }.toMutableList()
        if (include) list += me(c).flattenToString()
        Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, list.joinToString(":"))
        if (include) Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
    }

    /** À appeler régulièrement : relance le service s'il ne tourne pas. */
    fun check(c: Context) {
        if (IslandService.running) { clearAlert(c); return }
        if (canAutoFix(c)) {
            try {
                if (isEnabledInSettings(c)) {
                    // Coché mais arrêté : on le décoche puis on le recoche pour forcer le redémarrage
                    writeList(c, include = false)
                    main.postDelayed({ try { writeList(c, include = true) } catch (_: Exception) {} }, 800)
                } else writeList(c, include = true)
                return
            } catch (_: Exception) {}
        }
        showAlert(c)
    }

    private fun showAlert(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Surveillance Island", NotificationManager.IMPORTANCE_DEFAULT))
        val pi = PendingIntent.getActivity(
            c, 7, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_island)
            .setContentTitle("Island est désactivé")
            .setContentText("Touche pour le réactiver dans Accessibilité")
            .setContentIntent(pi)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .build()
        try { nm.notify(NOTIF_ID, n) } catch (_: SecurityException) {}
    }

    fun clearAlert(c: Context) {
        c.getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ID)
    }
}
