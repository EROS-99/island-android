package com.henoc.island

import android.accessibilityservice.AccessibilityService
import android.app.PendingIntent
import android.os.Handler
import android.os.Looper
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.BatteryManager
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

/** Service d'accessibilité : sert uniquement à afficher la pilule au-dessus de la barre d'état. */
class IslandService : AccessibilityService() {

    companion object {
        @Volatile var running = false
            private set
    }

    private var wm: WindowManager? = null
    private var view: IslandView? = null
    private val activities by lazy { Activities(this) { view } }
    private var firstBattery = true
    private lateinit var lp: WindowManager.LayoutParams

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        view?.reloadPrefs()
        applyPosition()
        HeadsUp.apply(this)
    }

    private val battery = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_BATTERY_CHANGED -> {
                    val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                    val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                    val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1
                    val ch = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                        status == BatteryManager.BATTERY_STATUS_FULL
                    view?.setBattery(pct, ch)
                    activities.onBattery(pct, ch, firstBattery)
                    firstBattery = false
                }
                Intent.ACTION_POWER_CONNECTED -> if (Prefs.on(c, Prefs.EV_CHARGE_ON)) view?.showCharging()
                Intent.ACTION_POWER_DISCONNECTED -> if (Prefs.on(c, Prefs.EV_CHARGE_OFF)) view?.showUnplugged()
            }
        }
    }

    // Vérifie les mises à jour au démarrage puis toutes les 6 h
    private val h = Handler(Looper.getMainLooper())
    private val updateCheck = object : Runnable {
        override fun run() {
            Updater.check(this@IslandService) { r ->
                if (r != null && Prefs.sp(this@IslandService).getString("notified", "") != r.version) {
                    Prefs.sp(this@IslandService).edit().putString("notified", r.version).apply()
                    val open = PendingIntent.getActivity(
                        this@IslandService, 1,
                        Intent(this@IslandService, MainActivity::class.java)
                            .putExtra(MainActivity.EXTRA_UPDATE, true)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    )
                    IslandBus.notify(
                        NotifInfo(
                            packageName, "Island", "Mise à jour v${r.version} disponible",
                            "Touche pour l'installer", getDrawable(R.drawable.ic_island), open,
                        )
                    )
                }
            }
            h.postDelayed(this, 6 * 60 * 60 * 1000L)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        running = true
        Controls.service = this
        Controls.init(this)
        A11yGuard.clearAlert(this)
        HeadsUp.apply(this)
        val w = getSystemService(WindowManager::class.java) ?: return
        wm = w

        val v = IslandView(this) { width, height ->
            val vv = view
            if (vv?.isAttachedToWindow == true) {
                pillW = width
                lp.width = width + 2 * vv.pad
                lp.height = height + 2 * vv.pad
                try { wm?.updateViewLayout(vv, lp) } catch (_: Exception) {}
                placeBubble()
            }
        }
        view = v
        v.onBubble = { card -> showBubble(card) }

        val (iw, ih) = v.currentSize()
        pillW = iw
        lp = WindowManager.LayoutParams(
            iw + 2 * v.pad, ih + 2 * v.pad,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30)
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
            title = "Island"
        }
        positionFromPrefs()
        try { w.addView(v, lp) } catch (_: Exception) { return }
        updateOrientation(resources.configuration)

        val f = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(battery, f, Context.RECEIVER_EXPORTED)
        else registerReceiver(battery, f)

        Prefs.sp(this).registerOnSharedPreferenceChangeListener(prefListener)
        h.postDelayed(updateCheck, 20_000)
        activities.start()
    }

    private fun positionFromPrefs() {
        val d = resources.displayMetrics.density
        val pad = view?.pad ?: 0
        lp.y = (Prefs.offsetY(this) * d).toInt() - pad
        lp.x = (Prefs.offsetX(this) * d).toInt()
    }

    // ---------------------------------------------------------------- bulle (deuxième carte)

    private var pillW = 0
    private var bubble: BubbleView? = null
    private var blp: WindowManager.LayoutParams? = null

    private fun showBubble(card: IslandView.Card?) {
        val w = wm ?: return
        val v = view ?: return
        if (card == null) {
            bubble?.let { b -> b.animate().scaleX(0f).scaleY(0f).setDuration(160).withEndAction { b.visibility = View.GONE }.start() }
            return
        }
        var b = bubble
        if (b == null) {
            b = BubbleView(this, v) { v.swapBubble() }
            val size = (Prefs.height(this) * resources.displayMetrics.density).toInt() + 2 * v.pad
            blp = WindowManager.LayoutParams(
                size, size,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                layoutInDisplayCutoutMode = lp.layoutInDisplayCutoutMode
                if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
                title = "Island bulle"
            }
            try { w.addView(b, blp) } catch (_: Exception) { return }
            bubble = b
        }
        b.card = card
        b.visibility = View.VISIBLE
        b.scaleX = 0.3f; b.scaleY = 0.3f
        b.animate().scaleX(1f).scaleY(1f).setDuration(260)
            .setInterpolator(android.view.animation.OvershootInterpolator(2f)).start()
        placeBubble()
        b.invalidate()
    }

    /** La bulle se place juste à droite de la pilule. */
    private fun placeBubble() {
        val b = bubble ?: return
        val p = blp ?: return
        val v = view ?: return
        val d = resources.displayMetrics.density
        val size = (Prefs.height(this) * d).toInt()
        p.width = size + 2 * v.pad
        p.height = size + 2 * v.pad
        p.x = (Prefs.offsetX(this) * d).toInt() + pillW / 2 + (6 * d).toInt() + size / 2
        p.y = (Prefs.offsetY(this) * d).toInt() - v.pad
        try { wm?.updateViewLayout(b, p) } catch (_: Exception) {}
    }

    private fun applyPosition() {
        val v = view ?: return
        positionFromPrefs()
        if (v.isAttachedToWindow) try { wm?.updateViewLayout(v, lp) } catch (_: Exception) {}
        placeBubble()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateOrientation(newConfig)
    }

    // Masquée en paysage (vidéos, jeux)
    private fun updateOrientation(cfg: Configuration) {
        val vis = if (cfg.orientation == Configuration.ORIENTATION_LANDSCAPE) View.GONE else View.VISIBLE
        view?.visibility = vis
        if (vis == View.GONE) bubble?.visibility = View.GONE
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onDestroy() {
        running = false
        if (Controls.service === this) Controls.service = null
        HeadsUp.restore(this)   // Island coupé → on rend les bannières au système
        activities.stop()
        h.removeCallbacksAndMessages(null)
        try { unregisterReceiver(battery) } catch (_: Exception) {}
        Prefs.sp(this).unregisterOnSharedPreferenceChangeListener(prefListener)
        view?.let { try { wm?.removeView(it) } catch (_: Exception) {} }
        bubble?.let { try { wm?.removeView(it) } catch (_: Exception) {} }
        bubble = null
        view = null
        super.onDestroy()
    }
}

/** Petite bulle ronde à côté de la pilule (deuxième carte active). Toucher = l'échanger avec la pilule. */
class BubbleView(
    context: android.content.Context,
    private val island: IslandView,
    private val onTap: () -> Unit,
) : View(context) {
    var card: IslandView.Card? = null

    override fun onDraw(c: android.graphics.Canvas) {
        val cd = card ?: return
        val pad = island.pad.toFloat()
        c.save()
        c.translate(pad, pad)
        island.drawBubble(c, width - 2 * pad, cd)
        c.restore()
        postInvalidateDelayed(if (cd == IslandView.Card.MUSIC) 120 else 500)
    }

    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        if (e.actionMasked == android.view.MotionEvent.ACTION_UP) onTap()
        return true
    }
}
