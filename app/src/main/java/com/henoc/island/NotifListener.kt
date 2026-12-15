package com.henoc.island

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Parcelable
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Récupère les notifications et la musique en cours (Spotify, YouTube Music, Boomplay…). */
class NotifListener : NotificationListenerService() {

    companion object {
        @Volatile var instance: NotifListener? = null
            private set
    }

    private var msm: MediaSessionManager? = null
    private var controller: MediaController? = null
    private val main = Handler(Looper.getMainLooper())
    private val seen = HashMap<String, String>()
    private val recent = LinkedHashSet<String>()

    private var lastMeta: MediaMetadata? = null
    private var lastArt: Bitmap? = null

    private val cb = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = push()
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            // Si une autre appli se met à jouer, on bascule dessus
            if (state?.state == PlaybackState.STATE_PLAYING) push() else pick(null)
        }
        override fun onSessionDestroyed() = pick(null)
    }

    private val sessionsListener =
        MediaSessionManager.OnActiveSessionsChangedListener { pick(it) }

    private fun cn() = ComponentName(this, NotifListener::class.java)

    // Surveille le service Island et le relance s'il a été coupé
    private val guard = object : Runnable {
        override fun run() {
            A11yGuard.check(this@NotifListener)
            main.postDelayed(this, 60_000)
        }
    }

    override fun onListenerConnected() {
        instance = this
        main.removeCallbacks(guard)
        main.postDelayed(guard, 15_000)
        val m = getSystemService(MediaSessionManager::class.java) ?: return
        msm = m
        try {
            m.addOnActiveSessionsChangedListener(sessionsListener, cn(), main)
            pick(m.getActiveSessions(cn()))
        } catch (_: SecurityException) {
        }
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
        main.removeCallbacks(guard)
        try { msm?.removeOnActiveSessionsChangedListener(sessionsListener) } catch (_: Exception) {}
        controller?.unregisterCallback(cb)
        controller = null
        IslandBus.setMedia(null, null)
    }

    private fun pick(list: List<MediaController>?) {
        val l = list ?: try { msm?.getActiveSessions(cn()) } catch (_: Exception) { null } ?: emptyList()
        val best = l.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: l.firstOrNull()
        if (best?.sessionToken != controller?.sessionToken) {
            controller?.unregisterCallback(cb)
            controller = best
            best?.registerCallback(cb, main)
        }
        push()
    }

    private fun push() {
        val c = controller
        val md = c?.metadata
        val title = md?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: md?.description?.title?.toString()
        if (c == null || title.isNullOrBlank()) {
            IslandBus.setMedia(null, null)
            return
        }
        val artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: md?.description?.subtitle?.toString() ?: ""

        if (md !== lastMeta) {
            lastMeta = md
            val raw = md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: md?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            lastArt = raw?.let { scale(it) }
        }

        val st = c.playbackState
        IslandBus.setMedia(
            MediaInfo(
                title = title,
                artist = artist,
                art = lastArt,
                playing = st?.state == PlaybackState.STATE_PLAYING,
                durationMs = md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L,
                positionMs = st?.position ?: 0L,
                positionUpdatedAt = st?.lastPositionUpdateTime ?: 0L,
                speed = st?.playbackSpeed ?: 1f,
            ),
            c.transportControls,
        )
    }

    private fun scale(b: Bitmap): Bitmap? = try {
        val max = 192
        if (b.width <= max && b.height <= max) b
        else {
            val r = max.toFloat() / maxOf(b.width, b.height)
            Bitmap.createScaledBitmap(b, (b.width * r).toInt().coerceAtLeast(1), (b.height * r).toInt().coerceAtLeast(1), true)
        }
    } catch (_: Exception) { null }

    override fun onNotificationPosted(sbn: StatusBarNotification, rankingMap: RankingMap) {
        if (sbn.packageName == packageName) return
        val n = sbn.notification ?: return
        if (handleCall(sbn, n)) return
        if (handleProgress(sbn, n)) return
        if (!Prefs.appAllowed(this, sbn.packageName)) return
        if (sbn.isOngoing) return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) return
        if (n.category == Notification.CATEGORY_TRANSPORT ||
            n.category == Notification.CATEGORY_PROGRESS ||
            n.category == Notification.CATEGORY_SERVICE
        ) return

        // Ignore les notifs silencieuses
        val r = Ranking()
        if (rankingMap.getRanking(sbn.key, r) && r.importance < NotificationManager.IMPORTANCE_DEFAULT) return

        val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return

        // Messagerie (WhatsApp, Telegram…) : on ne prend que le DERNIER message et son heure
        val msgs = if (Build.VERSION.SDK_INT >= 33)
            n.extras.getParcelableArray(Notification.EXTRA_MESSAGES, Parcelable::class.java)
        else @Suppress("DEPRECATION") n.extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        val last = msgs?.lastOrNull() as? Bundle
        val lastTime = last?.getLong("time") ?: 0L
        val lastText = last?.getCharSequence("text")?.toString()

        val text = lastText ?: (n.extras.getCharSequence(Notification.EXTRA_TEXT)
            ?: n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT))?.toString() ?: ""

        // Heure réelle de l'événement : dernier message > champ « when » > heure de publication
        val eventTime = when {
            lastTime > 0 -> lastTime
            n.`when` > 0 && n.`when` <= System.currentTimeMillis() + 60_000 -> n.`when`
            else -> sbn.postTime
        }
        // Plus de 5 minutes : c'est une ancienne notif republiée (réaction, mise à jour…) → on ignore
        if (System.currentTimeMillis() - eventTime > 5 * 60_000L) return

        // Mise à jour silencieuse d'une notif déjà vue (sans nouveau message) → on ignore
        if (n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0 && lastTime == 0L && seen.containsKey(sbn.key)) return

        // Jamais deux fois le même contenu, même si l'appli le republie sous une autre clé
        val sig = "${sbn.packageName}|$title|$text"
        if (recent.contains(sig) || seen[sbn.key] == sig) return
        recent.add(sig)
        if (recent.size > 400) recent.remove(recent.first())
        if (seen.size > 300) seen.clear()
        seen[sbn.key] = sig

        val icon = try { n.getLargeIcon()?.loadDrawable(this) } catch (_: Exception) { null }
            ?: try { packageManager.getApplicationIcon(sbn.packageName) } catch (_: Exception) { null }
        val label = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
        } catch (_: Exception) { sbn.packageName }

        IslandBus.notify(
            NotifInfo(sbn.packageName, label, title, text.replace('\n', ' '), icon, n.contentIntent)
        )
    }

    private fun label(pkg: String) = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) { pkg }

    /** Appels (téléphone, WhatsApp, Telegram…) : notification de catégorie « call ». */
    private fun handleCall(sbn: StatusBarNotification, n: Notification): Boolean {
        if (n.category != Notification.CATEGORY_CALL) return false
        val ex = n.extras
        val name = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: label(sbn.packageName)
        val type = ex.getInt("android.callType", 0)                 // CallStyle : 1 entrant, 2 en cours
        val chrono = ex.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false) || n.flags and Notification.FLAG_ONGOING_EVENT != 0 && type == 2
        val incoming = type == 1 || (!chrono && n.fullScreenIntent != null)
        val start = if (incoming) 0L else (if (n.`when` > 0 && n.`when` <= System.currentTimeMillis()) n.`when` else sbn.postTime)
        IslandBus.setCall(CallInfo(sbn.key, name, start, incoming, n.contentIntent))
        return true
    }

    /** Téléchargements, envois, installations… : notification avec une barre de progression. */
    private fun handleProgress(sbn: StatusBarNotification, n: Notification): Boolean {
        val ex = n.extras
        val max = ex.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        val indet = ex.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
        val cur = IslandBus.progress
        if (max <= 0 && !indet) {
            if (cur?.key == sbn.key) IslandBus.setProgress(null)   // terminé : la notif n'a plus de barre
            return false
        }
        if (!sbn.isOngoing && n.flags and Notification.FLAG_ONLY_ALERT_ONCE == 0 && cur?.key != sbn.key) return false
        val icon = try { n.getLargeIcon()?.loadDrawable(this) } catch (_: Exception) { null }
            ?: try { packageManager.getApplicationIcon(sbn.packageName) } catch (_: Exception) { null }
        IslandBus.setProgress(
            ProgressInfo(
                sbn.key, label(sbn.packageName),
                ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: "",
                ex.getInt(Notification.EXTRA_PROGRESS, 0), max, indet, icon, n.contentIntent,
            )
        )
        return true
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (IslandBus.call?.key == sbn.key) IslandBus.setCall(null)
        if (IslandBus.progress?.key == sbn.key) IslandBus.setProgress(null)
        // On garde la mémoire : une notif supprimée puis republiée ne doit pas réapparaître
    }
}
