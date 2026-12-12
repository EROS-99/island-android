package com.henoc.island

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Mises à jour automatiques via les Releases GitHub.
 * Publier une nouvelle version = créer une Release « vX.Y » avec l'APK en pièce jointe.
 */
object Updater {
    const val REPO = "EROS-99/island-android"

    data class Release(val version: String, val apkUrl: String, val notes: String)

    private val exec = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    @Volatile var available: Release? = null
        private set
    @Volatile var busy = false
        private set

    fun currentVersion(c: Context): String =
        try { c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: "0" } catch (_: Exception) { "0" }

    fun check(c: Context, cb: (Release?) -> Unit) {
        val app = c.applicationContext
        exec.execute {
            val r = try { fetchLatest() } catch (_: Exception) { null }
            val newer = r?.takeIf { isNewer(it.version, currentVersion(app)) }
            available = newer
            main.post { cb(newer) }
        }
    }

    private fun fetchLatest(): Release? {
        val conn = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.connectTimeout = 10_000
        conn.readTimeout = 10_000
        try {
            if (conn.responseCode != 200) return null
            val json = JSONObject(conn.inputStream.bufferedReader().readText())
            val tag = json.getString("tag_name").trimStart('v', 'V')
            val assets = json.getJSONArray("assets")
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.getString("name").endsWith(".apk")) {
                    return Release(tag, a.getString("browser_download_url"), json.optString("body"))
                }
            }
            return null
        } finally { conn.disconnect() }
    }

    fun isNewer(remote: String, local: String): Boolean {
        fun parts(v: String) = v.split('.', '-').map { p -> p.filter { it.isDigit() }.toIntOrNull() ?: 0 }
        val a = parts(remote)
        val b = parts(local)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** Télécharge l'APK puis lance l'installation (confirmation système si nécessaire). */
    fun install(c: Context, r: Release, progress: (Int) -> Unit, done: (String?) -> Unit) {
        if (busy) return
        busy = true
        val app = c.applicationContext
        exec.execute {
            try {
                val f = File(app.cacheDir, "update.apk")
                download(r.apkUrl, f) { p -> main.post { progress(p) } }

                val installer = app.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setAppPackageName(app.packageName)
                if (Build.VERSION.SDK_INT >= 31) {
                    params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                val id = installer.createSession(params)
                installer.openSession(id).use { s ->
                    s.openWrite("island.apk", 0, f.length()).use { out ->
                        f.inputStream().use { it.copyTo(out) }
                        s.fsync(out)
                    }
                    val pi = PendingIntent.getBroadcast(
                        app, id, Intent(app, InstallReceiver::class.java),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                    )
                    s.commit(pi.intentSender)
                }
                main.post { busy = false; done(null) }
            } catch (e: Exception) {
                main.post { busy = false; done(e.message ?: "erreur inconnue") }
            }
        }
    }

    private fun download(url: String, dest: File, progress: (Int) -> Unit) {
        var u = URL(url)
        var conn: HttpURLConnection
        var hops = 0
        while (true) {
            conn = u.openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            val code = conn.responseCode
            if (code in 300..399 && hops < 5) {
                u = URL(u, conn.getHeaderField("Location")); conn.disconnect(); hops++; continue
            }
            if (code != 200) throw Exception("téléchargement impossible (HTTP $code)")
            break
        }
        val total = conn.contentLengthLong
        conn.inputStream.use { input ->
            dest.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                var read = 0L
                var last = -1
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    read += n
                    if (total > 0) {
                        val p = (read * 100 / total).toInt()
                        if (p != last) { last = p; progress(p) }
                    }
                }
            }
        }
        conn.disconnect()
    }
}

/** Reçoit le résultat de l'installation. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm: Intent? = if (Build.VERSION.SDK_INT >= 33)
                    i.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_INTENT)
                confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try { confirm?.let { c.startActivity(it) } } catch (_: Exception) {}
            }
            PackageInstaller.STATUS_SUCCESS -> {}
            else -> {
                val msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "échec"
                Toast.makeText(c, "Mise à jour Island : $msg", Toast.LENGTH_LONG).show()
            }
        }
    }
}
