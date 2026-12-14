package com.henoc.island

import android.animation.ValueAnimator
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.TextPaint
import android.text.TextUtils
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * La pilule. Tout est dessiné à la main (Canvas) pour des animations fluides.
 * La fenêtre overlay prend exactement la taille de la pilule : le reste de l'écran reste cliquable.
 */
class IslandView(
    context: Context,
    private val onResize: (Int, Int) -> Unit,
) : View(context), IslandBus.Listener {

    enum class Mode { IDLE, MUSIC, TIMER, CHARGE, ACT, NOTIF, X_MUSIC, X_TIMER, X_CTRL, X_INFO }

    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = v * d

    private var baseW = 0f
    private var baseH = 0f

    var mode = Mode.IDLE
        private set
    private var temp: Mode? = null       // NOTIF / CHARGING (temporaire)
    private var expanded: Mode? = null   // vue étendue après un tap
    private var notif: NotifInfo? = null
    private var batteryLevel = -1
    private var charging = false

    private var curW = 0f
    private var curH = 0f
    private var contentAlpha = 1f
    private var anim: ValueAnimator? = null

    private val h = Handler(Looper.getMainLooper())
    private val clearTemp = Runnable { temp = null; notif = null; act = null; refresh() }
    private var act: Act? = null
    private val autoCollapse = Runnable { expanded = null; refresh() }

    private var accent = Color.WHITE
    private var lastArt: Bitmap? = null
    private val hits = mutableListOf<Pair<RectF, () -> Unit>>()

    // ---- Couleurs
    private val orange = 0xFFFF9F0A.toInt()
    private val green = 0xFF30D158.toInt()
    private val red = 0xFFFF453A.toInt()
    private val grey = 0xFF98989F.toInt()
    private val track = 0x33FFFFFF

    // ---- Pinceaux
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
    }
    private val bmp = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val titleP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val subP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = grey }
    private val bigP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        fontFeatureSettings = "tnum"
    }
    private val path = Path()

    init {
        reloadPrefs(initial = true)
        isHapticFeedbackEnabled = true
    }

    private var panelScale = 1f

    fun reloadPrefs(initial: Boolean = false) {
        baseW = dp(Prefs.width(context).toFloat())
        baseH = dp(Prefs.height(context).toFloat())
        panelScale = Prefs.scale(context) / 100f
        bg.alpha = (Prefs.opacity(context) * 255 / 100).coerceIn(40, 255)
        if (initial) {
            val (w, hh) = sizeFor(Mode.IDLE); curW = w; curH = hh
        } else {
            val (w, hh) = sizeFor(mode)
            anim?.cancel(); curW = w; curH = hh; contentAlpha = 1f
            onResize(curW.roundToInt(), curH.roundToInt()); invalidate()
        }
    }

    /** Échelle des panneaux, limitée pour qu'ils tiennent toujours dans la largeur de l'écran. */
    private fun effScale() = min(panelScale, (resources.displayMetrics.widthPixels - dp(16f)) / dp(372f))

    fun currentSize() = curW.roundToInt() to curH.roundToInt()

    // ------------------------------------------------------------------ états

    private fun sizeFor(m: Mode): Pair<Float, Float> {
        val maxW = resources.displayMetrics.widthPixels - dp(16f)
        val k = effScale()
        val (w, hh) = when (m) {
            Mode.IDLE -> baseW to baseH
            Mode.MUSIC, Mode.TIMER -> (baseW + dp(100f)) to baseH
            Mode.ACT -> (if (act?.wide == false) baseW + dp(56f) else baseW + dp(118f)) to baseH
            Mode.CHARGE -> (baseW + dp(64f)) to baseH
            Mode.NOTIF -> dp(352f) * k to dp(76f) * k
            Mode.X_MUSIC -> dp(372f) * k to (dp(178f) + header()) * k
            Mode.X_CTRL -> dp(352f) * k to (dp(172f) + header()) * k
            Mode.X_TIMER, Mode.X_INFO -> dp(352f) * k to (dp(134f) + header()) * k
        }
        return min(w, maxW) to hh
    }

    private fun base(): Mode = when {
        FocusTimer.active && preferMusic && IslandBus.media?.playing == true -> Mode.MUSIC
        FocusTimer.active -> Mode.TIMER
        IslandBus.media?.playing == true -> Mode.MUSIC
        charging && batteryLevel >= 0 -> Mode.CHARGE   // en charge : la pilule n'est jamais vide
        else -> Mode.IDLE
    }

    fun refresh() {
        val target = temp ?: expanded ?: base()
        if (target != mode) animateTo(target) else invalidate()
    }

    private fun animateTo(m: Mode) {
        val (tw, th) = sizeFor(m)
        val sw = curW
        val sh = curH
        mode = m
        contentAlpha = 0f
        anim?.cancel()
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 440
            interpolator = OvershootInterpolator(0.9f)
            addUpdateListener { va ->
                val f = va.animatedValue as Float
                curW = max(dp(24f), sw + (tw - sw) * f)
                curH = max(dp(18f), sh + (th - sh) * f)
                contentAlpha = ((va.animatedFraction - 0.45f) / 0.55f).coerceIn(0f, 1f)
                onResize(curW.roundToInt(), curH.roundToInt())
                invalidate()
            }
            start()
        }
    }

    private fun needsFrames() =
        ((mode == Mode.MUSIC || mode == Mode.X_MUSIC) && IslandBus.media?.playing == true) ||
            (mode == Mode.ACT && SystemClock.uptimeMillis() - (act?.start ?: 0L) < 900) ||
            mode == Mode.CHARGE || mode == Mode.X_CTRL || mode == Mode.X_INFO

    // ------------------------------------------------------------------ événements

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        IslandBus.listener = this
        refresh()
    }

    override fun onDetachedFromWindow() {
        if (IslandBus.listener === this) IslandBus.listener = null
        h.removeCallbacksAndMessages(null)
        anim?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onMediaChanged() {
        val art = IslandBus.media?.art
        if (art !== lastArt) { lastArt = art; accent = accentOf(art) }
        refresh()
    }

    override fun onNotification(n: NotifInfo) {
        if (!Prefs.notifs(context)) return
        val locked = context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        notif = if (locked && n.pkg != context.packageName)
            n.copy(title = n.appLabel, text = "Nouvelle notification") else n
        temp = Mode.NOTIF
        expanded = null
        h.removeCallbacks(clearTemp)
        h.postDelayed(clearTemp, 4500)
        if (mode == Mode.NOTIF) invalidate()
        refresh()
    }

    override fun onTimerChanged() = refresh()

    override fun onTimerFinished() {
        vibrate()
        onNotification(
            NotifInfo(
                context.packageName, "Island", "Focus terminé 🎉",
                "Bien joué ! Prends une petite pause.",
                context.getDrawable(R.drawable.ic_island), null,
            )
        )
    }

    fun setBattery(level: Int, isCharging: Boolean) {
        val changed = isCharging != charging
        batteryLevel = level
        charging = isCharging
        if (changed) refresh() else if (mode == Mode.X_INFO || mode == Mode.CHARGE) invalidate()
    }

    val currentAct: Act? get() = if (temp == Mode.ACT) act else null

    /** Affiche une activité courte (écouteurs, batterie, déverrouillage…). */
    fun showActivity(a: Act, durationMs: Long) {
        if (temp == Mode.NOTIF) return
        val widthChanged = mode == Mode.ACT && act?.wide != a.wide
        act = a
        temp = Mode.ACT
        expanded = null
        h.removeCallbacks(clearTemp)
        h.postDelayed(clearTemp, durationMs)
        if (widthChanged) animateTo(Mode.ACT) else if (mode == Mode.ACT) invalidate() else refresh()
    }

    /** Met à jour l'activité affichée sans relancer le minuteur d'affichage. */
    fun updateActivity(a: Act) {
        if (temp == Mode.ACT) { act = a; invalidate() }
    }

    fun showUnplugged() {
        val p = batteryLevel
        showActivity(
            Act(Act.Icon.BOLT, Act.GREY, right = Act.Right.BATTERY,
                rightText = if (p >= 0) "$p %" else null, color = Act.GREY, percent = p, anim = Act.Anim.OUT),
            2200,
        )
    }

    fun showCharging() {
        val p = batteryLevel
        showActivity(
            Act(Act.Icon.BOLT, Act.GREEN, right = Act.Right.BATTERY,
                rightText = if (p >= 0) "$p %" else null, color = Act.GREEN, percent = p),
            3000,
        )
    }

    private fun vibrate() {
        try {
            context.getSystemService(Vibrator::class.java)
                ?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 120, 80, 120), -1))
        } catch (_: Exception) {}
    }

    // ------------------------------------------------------------------ toucher

    private var downX = 0f
    private var downY = 0f

    private var gestureDone = false
    private var dragX = 0f          // la page suit légèrement le doigt
    private var slideFrom = 0f      // décalage d'entrée de la nouvelle page

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_OUTSIDE -> {
                if (expanded != null) { expanded = null; refresh() }
                return false
            }
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; gestureDone = false; dragX = 0f
                // Empêche le système de nous voler le geste
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (gestureDone) return true
                val dx = e.x - downX
                val dy = e.y - downY
                if (abs(dx) > dp(26f) && abs(dx) > abs(dy) * 1.2f) {
                    // Glissement détecté dès le mouvement (sans attendre le lever du doigt)
                    gestureDone = true; dragX = 0f
                    performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                    onSwipe(if (dx < 0) 1 else -1)
                } else if (-dy > dp(24f) && abs(dy) > abs(dx) && expanded != null) {
                    gestureDone = true; dragX = 0f
                    expanded = null; refresh()   // glisser vers le haut = refermer
                } else if (expanded != null && abs(dx) > dp(6f)) {
                    dragX = dx * 0.35f; invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                val moved = hypot(e.x - downX, e.y - downY)
                if (!gestureDone && moved < dp(16f)) {
                    performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                    onTap(e.x, e.y)
                    performClick()
                }
                if (dragX != 0f) { dragX = 0f; invalidate() }
            }
            MotionEvent.ACTION_CANCEL -> {
                // Si le système a interrompu un glissement déjà bien entamé, on l'applique quand même
                val dx = e.x - downX
                if (!gestureDone && abs(dx) > dp(20f)) onSwipe(if (dx < 0) 1 else -1)
                gestureDone = true
                if (dragX != 0f) { dragX = 0f; invalidate() }
            }
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }

    /** Pages disponibles quand la pilule est ouverte. */
    private fun pages(): List<Mode> = listOf(Mode.X_MUSIC, Mode.X_TIMER, Mode.X_CTRL, Mode.X_INFO)
    private fun isPanel(m: Mode) = m == Mode.X_MUSIC || m == Mode.X_TIMER || m == Mode.X_CTRL || m == Mode.X_INFO

    /** Change de page ouverte avec un petit glissé d'entrée. */
    private fun goTo(m: Mode) {
        val p = pages()
        val from = p.indexOf(expanded ?: mode)
        val to = p.indexOf(m)
        slideFrom = if (from >= 0 && to >= 0 && to != from) (if (to > from) dp(48f) else -dp(48f)) else 0f
        expanded = m
        lastPage = m
        refresh()
    }

    /** Glisser gauche/droite : change de page (ouverte) ou bascule minuteur/musique (fermée). */
    private fun onSwipe(dir: Int) {
        h.removeCallbacks(autoCollapse)
        val cur = expanded
        if (cur != null) {
            val p = pages()
            val i = p.indexOf(cur).coerceAtLeast(0)
            goTo(p[(i + dir + p.size) % p.size])
            h.postDelayed(autoCollapse, 8000)
            return
        } else if (FocusTimer.active && IslandBus.media != null) {
            preferMusic = !preferMusic
        } else {
            // Pilule fermée : on l'ouvre directement sur la page adaptée
            expanded = defaultPage()
            h.postDelayed(autoCollapse, 8000)
        }
        refresh()
    }

    private var preferMusic = false

    /** Dernier onglet utilisé : la pilule s'y rouvre. */
    private var lastPage: Mode? = null

    private fun defaultPage() = when {
        mode == Mode.TIMER -> Mode.X_TIMER
        mode == Mode.MUSIC -> Mode.X_MUSIC
        lastPage != null -> lastPage!!
        IslandBus.media != null -> Mode.X_MUSIC
        else -> Mode.X_INFO
    }

    private fun onTap(x: Float, y: Float) {
        h.removeCallbacks(autoCollapse)
        when (mode) {
            Mode.NOTIF -> {
                notif?.intent?.let { send(it) }
                h.removeCallbacks(clearTemp)
                temp = null; notif = null
                refresh()
            }
            Mode.X_MUSIC, Mode.X_TIMER, Mode.X_CTRL, Mode.X_INFO -> {
                val hit = hits.firstOrNull { it.first.contains(x, y) }
                if (hit != null) {
                    hit.second()
                    if (expanded != null) h.postDelayed(autoCollapse, 8000)
                    invalidate()
                } else {
                    expanded = null; refresh()
                }
            }
            else -> {
                temp = null
                expanded = defaultPage()
                h.postDelayed(autoCollapse, 8000)
                refresh()
            }
        }
    }

    private fun send(pi: PendingIntent) {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                val o = ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                )
                pi.send(context, 0, null, null, null, null, o.toBundle())
            } else pi.send()
        } catch (_: Exception) {}
    }

    // ------------------------------------------------------------------ dessin

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val hh = height.toFloat()
        val panel = isPanel(mode)
        // Les panneaux ouverts et les notifs suivent le réglage « Taille des panneaux »
        val k = if (panel || mode == Mode.NOTIF) effScale() else 1f
        val r = min(hh / 2f, if (panel || mode == Mode.NOTIF) dp(48f) * k else dp(40f))
        c.drawRoundRect(0f, 0f, w, hh, r, r, bg)
        hits.clear()

        val a = (contentAlpha * 255).toInt().coerceAtLeast(1) // ≥1 : les zones tactiles restent actives
        val save = c.saveLayerAlpha(0f, 0f, w, hh, a)
        c.save()
        c.scale(k, k)
        val cw = w / k
        val ch = hh / k
        when (mode) {
            Mode.IDLE -> {}
            Mode.MUSIC, Mode.TIMER -> drawCompact(c, cw, ch)
            Mode.ACT -> drawAct(c, cw, ch)
            Mode.CHARGE -> drawChargeIdle(c, cw, ch)
            Mode.NOTIF -> drawNotif(c, cw, ch)
            else -> {
                drawTabs(c, cw)
                val n0 = hits.size
                val top = header()
                val shift = slideFrom * (1f - contentAlpha) + dragX / k
                c.save()
                c.translate(shift, top)
                when (mode) {
                    Mode.X_MUSIC -> drawXMusic(c, cw, ch - top)
                    Mode.X_TIMER -> drawXTimer(c, cw, ch - top)
                    Mode.X_CTRL -> drawXCtrl(c, cw, ch - top)
                    else -> drawXInfo(c, cw, ch - top)
                }
                c.restore()
                for (i in n0 until hits.size) hits[i].first.offset(0f, top)
                if (contentAlpha >= 1f) slideFrom = 0f
            }
        }
        c.restore()
        c.restoreToCount(save)
        // zones tactiles en coordonnées écran
        if (k != 1f) for (hit in hits) hit.first.apply { left *= k; top *= k; right *= k; bottom *= k }

        if (needsFrames()) postInvalidateDelayed(
            when (mode) { Mode.CHARGE -> 60; Mode.X_CTRL, Mode.X_INFO -> 700; else -> 33 }
        )
    }

    private fun drawCompact(c: Canvas, w: Float, hh: Float) {
        val icon = hh * 0.66f
        val pad = (hh - icon) / 2f
        val left = pad + dp(5f)
        val right = w - pad - dp(7f)
        val ts = hh * 0.42f
        val base = hh / 2f + ts * 0.36f
        titleP.textSize = ts
        titleP.textAlign = Paint.Align.RIGHT
        when (mode) {
            Mode.MUSIC -> {
                drawArt(c, left, pad, icon, icon * 0.28f)
                drawBars(c, right, hh / 2f, icon)
            }
            Mode.TIMER -> {
                drawRing(c, left + icon / 2f, hh / 2f, icon / 2f - dp(1.5f), 1f - FocusTimer.progress(), orange)
                titleP.color = orange
                c.drawText(FocusTimer.label(), right, base, titleP)
            }
            else -> {}
        }
        titleP.color = Color.WHITE
        titleP.textAlign = Paint.Align.LEFT
    }

    private fun drawNotif(c: Canvas, w: Float, hh: Float) {
        val n = notif ?: return
        val s = dp(44f)
        val x = dp(16f)
        val y = (hh - s) / 2f
        drawDrawable(c, n.icon, x, y, s, s * 0.26f)
        val tx = x + s + dp(12f)
        val avail = w - tx - dp(22f)
        titleP.textSize = dp(15f)
        subP.textSize = dp(13.5f)
        c.drawText(ellip(n.title, titleP, avail), tx, hh / 2f - dp(3f), titleP)
        c.drawText(ellip(n.text, subP, avail), tx, hh / 2f + dp(16f), subP)
    }

    private fun drawXMusic(c: Canvas, w: Float, hh: Float) {
        val m = IslandBus.media
        val p = dp(20f)
        val s = dp(64f)
        drawArt(c, p, p, s, dp(14f))
        val tx = p + s + dp(14f)
        val avail = w - tx - p - dp(28f)
        titleP.textSize = dp(16f)
        subP.textSize = dp(14f)
        c.drawText(ellip(m?.title ?: "Aucune lecture", titleP, avail), tx, p + dp(26f), titleP)
        c.drawText(ellip(m?.artist ?: "Touche ▶ pour reprendre ta musique", subP, avail), tx, p + dp(48f), subP)
        if (m != null) drawBars(c, w - p, p + dp(18f), dp(20f))

        // Progression
        val py = p + s + dp(18f)
        val prog = if (m != null && m.durationMs > 0) m.currentPosition().toFloat() / m.durationMs else 0f
        line.strokeWidth = dp(4f)
        line.color = track
        c.drawLine(p, py, w - p, py, line)
        if (prog > 0f) {
            line.color = accent  // couleur tirée de la pochette
            c.drawLine(p, py, p + (w - 2 * p) * prog.coerceIn(0f, 1f), py, line)
        }
        if (m != null && m.durationMs > 0) {
            subP.textSize = dp(11f)
            c.drawText(fmt(m.currentPosition()), p, py + dp(16f), subP)
            subP.textAlign = Paint.Align.RIGHT
            c.drawText("-" + fmt(m.durationMs - m.currentPosition()), w - p, py + dp(16f), subP)
            subP.textAlign = Paint.Align.LEFT
        }

        // Commandes
        val cy = hh - dp(32f)
        val cx = w / 2f
        val gap = dp(78f)
        fill.color = Color.WHITE
        drawSkip(c, cx - gap, cy, dp(13f), back = true)
        if (m?.playing == true) drawPause(c, cx, cy, dp(22f)) else drawPlay(c, cx, cy, dp(22f))
        drawSkip(c, cx + gap, cy, dp(13f), back = false)
        val rr = dp(28f)
        hits += RectF(cx - gap - rr, cy - rr, cx - gap + rr, cy + rr) to {
            IslandBus.transport?.skipToPrevious() ?: mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        }
        hits += RectF(cx - rr, cy - rr, cx + rr, cy + rr) to {
            val t = IslandBus.transport
            when {
                t == null -> mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)   // relance le dernier lecteur
                IslandBus.media?.playing == true -> t.pause()
                else -> t.play()
            }
        }
        hits += RectF(cx + gap - rr, cy - rr, cx + gap + rr, cy + rr) to {
            IslandBus.transport?.skipToNext() ?: mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
        }
    }

    private fun mediaKey(code: Int) {
        val am = context.getSystemService(AudioManager::class.java) ?: return
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    /** Minuteur à l'arrêt : choix de la durée. */
    private fun drawTimerChooser(c: Canvas, w: Float, hh: Float) {
        val p = dp(20f)
        subP.textSize = dp(13f)
        c.drawText("Minuteur focus", p, p + dp(12f), subP)
        titleP.textSize = dp(17f)
        c.drawText("Combien de temps ?", p, p + dp(40f), titleP)
        val opts = listOf(5, 25, 50)
        val gap = dp(10f)
        val bw = (w - 2 * p - gap * (opts.size - 1)) / opts.size
        val top = hh - p - dp(44f)
        opts.forEachIndexed { i, min ->
            val x = p + i * (bw + gap)
            val rect = RectF(x, top, x + bw, top + dp(44f))
            fill.color = 0x40FF9F0A
            c.drawRoundRect(rect, dp(22f), dp(22f), fill)
            titleP.textSize = dp(15f)
            titleP.color = orange
            titleP.textAlign = Paint.Align.CENTER
            c.drawText("$min min", rect.centerX(), rect.centerY() + dp(5f), titleP)
            titleP.textAlign = Paint.Align.LEFT
            titleP.color = Color.WHITE
            hits += rect to { FocusTimer.start(min); refresh() }
        }
    }

    private fun drawXTimer(c: Canvas, w: Float, hh: Float) {
        if (!FocusTimer.active) { drawTimerChooser(c, w, hh); return }
        val p = dp(20f)
        subP.textSize = dp(13f)
        c.drawText(if (FocusTimer.paused) "En pause" else "Focus", p, p + dp(12f), subP)
        bigP.textSize = dp(46f)
        bigP.color = orange
        c.drawText(FocusTimer.label(), p, dp(86f), bigP)

        val r = dp(25f)
        val cy = dp(62f)
        val b2 = w - p - r
        val b1 = b2 - r * 2 - dp(14f)
        fill.color = 0x40FF9F0A
        c.drawCircle(b1, cy, r, fill)
        fill.color = orange
        if (FocusTimer.paused) drawPlay(c, b1, cy, dp(16f)) else drawPause(c, b1, cy, dp(16f))
        fill.color = 0x33FFFFFF
        c.drawCircle(b2, cy, r, fill)
        line.color = Color.WHITE
        line.strokeWidth = dp(2.5f)
        val k = dp(7f)
        c.drawLine(b2 - k, cy - k, b2 + k, cy + k, line)
        c.drawLine(b2 + k, cy - k, b2 - k, cy + k, line)
        hits += RectF(b1 - r, cy - r, b1 + r, cy + r) to { FocusTimer.togglePause() }
        hits += RectF(b2 - r, cy - r, b2 + r, cy + r) to { FocusTimer.stop(); refresh() }

        val by = hh - dp(20f)
        line.strokeWidth = dp(4f)
        line.color = track
        c.drawLine(p, by, w - p, by, line)
        line.color = orange
        c.drawLine(p, by, p + (w - 2 * p) * FocusTimer.progress().coerceIn(0.001f, 1f), by, line)
    }

    /** Infos : heure, date, batterie, stockage, mémoire. */
    private fun drawXInfo(c: Canvas, w: Float, hh: Float) {
        val p = dp(20f)
        val now = Date()
        bigP.textSize = dp(46f)
        bigP.color = Color.WHITE
        c.drawText(SimpleDateFormat("HH:mm", Locale.FRENCH).format(now), p, dp(62f), bigP)
        subP.textSize = dp(14f)
        val date = SimpleDateFormat("EEEE d MMMM", Locale.FRENCH).format(now).replaceFirstChar { it.uppercase() }
        c.drawText(ellip(date, subP, w / 2f - p), p, dp(88f), subP)

        // Colonne de droite
        val rx = w - p
        titleP.textSize = dp(14f)
        titleP.textAlign = Paint.Align.RIGHT
        subP.textSize = dp(12f)
        subP.textAlign = Paint.Align.RIGHT

        if (batteryLevel >= 0) {
            val col = when { charging -> green; batteryLevel <= 20 -> red; else -> Color.WHITE }
            val bw = dp(26f); val bh = dp(13f)
            drawBatteryIcon(c, rx - bw, dp(18f), bw, bh, batteryLevel, col)
            titleP.color = col
            c.drawText("$batteryLevel %" + if (charging) " ⚡" else "", rx - bw - dp(8f), dp(30f), titleP)
        }
        titleP.color = Color.WHITE
        val (freeGb, totalGb) = storage()
        c.drawText("%.0f Go libres".format(freeGb), rx, dp(60f), titleP)
        c.drawText("Stockage · %.0f Go".format(totalGb), rx, dp(75f), subP)
        c.drawText("${ramPercent()} %", rx, dp(100f), titleP)
        c.drawText("Mémoire utilisée", rx, dp(115f), subP)

        titleP.textAlign = Paint.Align.LEFT
        subP.textAlign = Paint.Align.LEFT
    }

    private fun storage(): Pair<Double, Double> = try {
        val st = android.os.StatFs(android.os.Environment.getDataDirectory().path)
        st.availableBytes / 1e9 to st.totalBytes / 1e9
    } catch (_: Exception) { 0.0 to 0.0 }

    private fun ramPercent(): Int = try {
        val mi = android.app.ActivityManager.MemoryInfo()
        context.getSystemService(android.app.ActivityManager::class.java)?.getMemoryInfo(mi)
        if (mi.totalMem > 0) (100 - mi.availMem * 100 / mi.totalMem).toInt() else 0
    } catch (_: Exception) { 0 }

    /** Contrôles : Wi‑Fi, Bluetooth, données, torche, Ne pas déranger, sonnerie, capture, verrouillage. */
    private fun drawXCtrl(c: Canvas, w: Float, hh: Float) {
        val ctx = context
        val blue = 0xFF0A84FF.toInt()
        val yellow = 0xFFFFD60A.toInt()
        val ring = Controls.ringer(ctx)
        data class B(val icon: Act.Icon?, val label: String, val on: Boolean, val onColor: Int, val action: () -> Unit, val lock: Boolean = false)
        val ringIcon = when (ring) {
            AudioManager.RINGER_MODE_SILENT -> Act.Icon.BELL_OFF
            AudioManager.RINGER_MODE_VIBRATE -> Act.Icon.VIBRATE
            else -> Act.Icon.BELL
        }
        val ringLabel = when (ring) {
            AudioManager.RINGER_MODE_SILENT -> "Silencieux"
            AudioManager.RINGER_MODE_VIBRATE -> "Vibreur"
            else -> "Sonnerie"
        }
        val collapse = { expanded = null; refresh() }
        val buttons = listOf(
            B(Act.Icon.WIFI, "Wi‑Fi", Controls.wifiOn(ctx), blue, { Controls.wifi(ctx); collapse() }),
            B(Act.Icon.BLUETOOTH, "Bluetooth", Controls.btOn(ctx), blue, { Controls.bluetooth(ctx); collapse() }),
            B(Act.Icon.DATA, "Données", Controls.dataOn(ctx), Act.GREEN, { Controls.data(ctx); collapse() }),
            B(Act.Icon.TORCH, "Torche", Controls.torchOn, yellow, { Controls.torch(ctx) }),
            B(Act.Icon.MOON, "Ne pas déranger", Controls.dndOn(ctx), Act.PURPLE, { Controls.dnd(ctx) }),
            B(ringIcon, ringLabel, ring != AudioManager.RINGER_MODE_NORMAL,
                if (ring == AudioManager.RINGER_MODE_SILENT) red else orange, { Controls.cycleRinger(ctx) }),
            B(Act.Icon.SCREENSHOT, "Capture", false, blue, { collapse(); Controls.screenshot() }),
            B(null, "Verrouiller", false, blue, { collapse(); Controls.lock() }, lock = true),
        )
        val p = dp(12f)
        val cols = 4
        val cell = (w - 2 * p) / cols
        val r = dp(22f)
        val rowH = dp(78f)
        buttons.forEachIndexed { i, b ->
            val cx = p + cell * (i % cols) + cell / 2f
            val cy = dp(30f) + rowH * (i / cols)
            fill.color = if (b.on) b.onColor else 0x33FFFFFF
            c.drawCircle(cx, cy, r, fill)
            val iconColor = if (b.on && b.onColor == yellow) Color.BLACK else Color.WHITE
            val s = r * 1.0f
            if (b.lock) drawLock(c, cx - s / 2f, cy - s / 2f, s, iconColor, 0f)
            else if (b.icon != null) drawIcon(c, b.icon, cx - s / 2f, cy - s / 2f, s, iconColor)
            subP.textSize = dp(10.5f)
            subP.color = if (b.on) Color.WHITE else grey
            subP.textAlign = Paint.Align.CENTER
            c.drawText(ellip(b.label, subP, cell - dp(4f)), cx, cy + r + dp(15f), subP)
            subP.textAlign = Paint.Align.LEFT
            subP.color = grey
            hits += RectF(cx - cell / 2f, cy - r - dp(6f), cx + cell / 2f, cy + r + dp(20f)) to { b.action(); invalidate() }
        }
    }

    // ------------------------------------------------------------------ petits dessins

    private fun header() = dp(34f)

    private fun tabLabel(m: Mode) = when (m) {
        Mode.X_MUSIC -> "Musique"
        Mode.X_TIMER -> "Minuteur"
        Mode.X_CTRL -> "Contrôles"
        else -> "Infos"
    }

    /** Onglets en haut de la pilule ouverte : de vrais boutons, toujours visibles. */
    private fun drawTabs(c: Canvas, w: Float) {
        val p = pages()
        subP.textSize = dp(12.5f)
        val y = dp(21f)
        val padX = dp(10f)
        val gap = dp(6f)
        val widths = p.map { subP.measureText(tabLabel(it)) + padX * 2 }
        val total = widths.sum() + gap * (p.size - 1)
        var x = w / 2f - total / 2f
        p.forEachIndexed { i, m ->
            val bw = widths[i]
            val active = m == mode
            fill.color = if (active) Color.WHITE else 0x26FFFFFF
            c.drawRoundRect(x, y - dp(16f), x + bw, y + dp(7f), dp(12f), dp(12f), fill)
            subP.color = if (active) Color.BLACK else 0xFFDDDDE2.toInt()
            subP.textAlign = Paint.Align.CENTER
            c.drawText(tabLabel(m), x + bw / 2f, y, subP)
            subP.textAlign = Paint.Align.LEFT
            hits += RectF(x - gap / 2f, 0f, x + bw + gap / 2f, header() + dp(6f)) to {
                if (expanded != m) goTo(m)
            }
            x += bw + gap
        }
        subP.color = grey
    }

    // ------------------------------------------------------------------ activités

    private fun drawAct(c: Canvas, w: Float, hh: Float) {
        val a = act ?: return
        val icon = hh * 0.62f
        val pad = (hh - icon) / 2f
        val left = pad + dp(7f)
        val right = w - pad - dp(7f)
        val ts = hh * 0.40f
        val base = hh / 2f + ts * 0.36f
        var x = left
        val t = ((SystemClock.uptimeMillis() - a.start) / 500f).coerceIn(0f, 1f)
        if (a.icon != null) {
            c.save()
            if (a.anim == Act.Anim.IN) {
                // Apparition : l'icône « rebondit » (petit dépassement puis taille normale)
                val sc = 0.4f + 0.6f * overshoot(t)
                c.scale(sc, sc, left + icon / 2f, hh / 2f)
            } else {
                // Déconnexion : petite secousse puis l'icône rétrécit et pâlit
                val shake = (sin(t * Math.PI * 6).toFloat()) * dp(3f) * (1f - t)
                val sc = 1f - 0.15f * t
                c.translate(shake, 0f)
                c.scale(sc, sc, left + icon / 2f, hh / 2f)
            }
            drawIcon(c, a.icon, left, pad, icon, a.iconColor)
            c.restore()
            if (a.anim == Act.Anim.OUT && t > 0.3f) {
                // trait barré sur l'icône
                val k = ((t - 0.3f) / 0.7f).coerceIn(0f, 1f)
                line.strokeWidth = dp(2.2f)
                line.color = Act.RED
                c.drawLine(left, pad + icon, left + icon * k, pad + icon - icon * k, line)
            }
            x = left + icon + dp(8f)
        }
        if (a.left != null) {
            titleP.textSize = ts
            titleP.color = Color.WHITE
            c.drawText(ellip(a.left, titleP, w * 0.5f), x, base, titleP)
        }
        titleP.textSize = ts
        titleP.textAlign = Paint.Align.RIGHT
        titleP.color = a.color
        when (a.right) {
            Act.Right.NONE -> {}
            Act.Right.TEXT -> c.drawText(ellip(a.rightText ?: "", titleP, w * 0.45f), right, base, titleP)
            Act.Right.RING -> {
                val r = icon / 2f - dp(1.5f)
                drawRing(c, right - icon / 2f, hh / 2f, r, a.percent / 100f, a.color)
                if (a.percent >= 0) c.drawText("${a.percent} %", right - icon - dp(8f), base, titleP)
            }
            Act.Right.BATTERY -> {
                val bw = icon * 1.45f
                val bh = icon * 0.66f
                drawBatteryIcon(c, right - bw, hh / 2f - bh / 2f, bw, bh, a.percent, a.color)
                if (a.rightText != null) c.drawText(a.rightText, right - bw - dp(8f), base, titleP)
            }
            Act.Right.LOCK_CLOSED, Act.Right.LOCK_OPEN -> {
                val open = if (a.right == Act.Right.LOCK_OPEN)
                    ((SystemClock.uptimeMillis() - a.start) / 350f).coerceIn(0f, 1f) else 0f
                drawLock(c, right - icon, pad, icon, if (open > 0f) Act.GREEN else Color.WHITE, open)
            }
        }
        titleP.textAlign = Paint.Align.LEFT
        titleP.color = Color.WHITE
    }

    private fun overshoot(t: Float): Float {
        val k = 2.2f
        val u = t - 1f
        return u * u * ((k + 1) * u + k) + 1f
    }

    /** Pilule au repos pendant la charge : éclair vert qui « respire » + pourcentage. */
    private fun drawChargeIdle(c: Canvas, w: Float, hh: Float) {
        val icon = hh * 0.58f
        val pad = (hh - icon) / 2f
        val left = pad + dp(7f)
        val right = w - pad - dp(7f)
        val ph = (SystemClock.uptimeMillis() % 2200L) / 2200f
        val breath = 0.55f + 0.45f * (0.5f + 0.5f * sin(ph * 2 * Math.PI).toFloat())
        // halo vert doux derrière l'éclair
        fill.color = Color.argb((60 * breath).toInt(), 48, 209, 88)
        c.drawCircle(left + icon / 2f, hh / 2f, icon * 0.62f, fill)
        drawBolt(c, left, pad, icon, Color.argb((255 * breath).toInt(), 48, 209, 88))
        val ts = hh * 0.40f
        titleP.textSize = ts
        titleP.textAlign = Paint.Align.RIGHT
        titleP.color = Act.GREEN
        c.drawText("$batteryLevel %", right, hh / 2f + ts * 0.36f, titleP)
        titleP.textAlign = Paint.Align.LEFT
        titleP.color = Color.WHITE
    }

    private fun drawIcon(c: Canvas, icon: Act.Icon, x: Float, y: Float, s: Float, color: Int) {
        fill.color = color
        line.color = color
        val cx = x + s / 2f
        when (icon) {
            Act.Icon.EARBUDS -> {
                for (k in 0..1) {
                    val bx = x + s * (if (k == 0) 0.30f else 0.70f)
                    val dir = if (k == 0) -1f else 1f
                    c.drawCircle(bx, y + s * 0.30f, s * 0.19f, fill)
                    c.drawRoundRect(bx + dir * s * 0.04f - s * 0.065f, y + s * 0.30f,
                        bx + dir * s * 0.04f + s * 0.065f, y + s * 0.95f, s * 0.065f, s * 0.065f, fill)
                    fill.color = 0xFF555555.toInt()
                    c.drawCircle(bx - dir * s * 0.06f, y + s * 0.27f, s * 0.05f, fill)
                    fill.color = color
                }
            }
            Act.Icon.HEADPHONES -> {
                line.strokeWidth = s * 0.10f
                c.drawArc(x + s * 0.14f, y + s * 0.08f, x + s * 0.86f, y + s * 0.85f, 180f, 180f, false, line)
                c.drawRoundRect(x + s * 0.06f, y + s * 0.48f, x + s * 0.32f, y + s * 0.96f, s * 0.09f, s * 0.09f, fill)
                c.drawRoundRect(x + s * 0.68f, y + s * 0.48f, x + s * 0.94f, y + s * 0.96f, s * 0.09f, s * 0.09f, fill)
            }
            Act.Icon.SPEAKER -> {
                c.drawRoundRect(x + s * 0.2f, y, x + s * 0.8f, y + s, s * 0.12f, s * 0.12f, fill)
                fill.color = Color.BLACK
                c.drawCircle(cx, y + s * 0.64f, s * 0.19f, fill)
                c.drawCircle(cx, y + s * 0.24f, s * 0.08f, fill)
                fill.color = color
                c.drawCircle(cx, y + s * 0.64f, s * 0.07f, fill)
            }
            Act.Icon.BOLT -> drawBolt(c, x, y, s, color)
            Act.Icon.MOON -> {
                val cy = y + s / 2f
                val a = Path().apply { addCircle(cx, cy, s * 0.45f, Path.Direction.CW) }
                val b = Path().apply { addCircle(cx + s * 0.24f, cy - s * 0.18f, s * 0.38f, Path.Direction.CW) }
                a.op(b, Path.Op.DIFFERENCE)
                c.drawPath(a, fill)
            }
            Act.Icon.BELL, Act.Icon.BELL_OFF -> {
                path.reset()
                path.moveTo(cx - s * 0.38f, y + s * 0.78f)
                path.lineTo(cx - s * 0.30f, y + s * 0.66f)
                path.lineTo(cx - s * 0.30f, y + s * 0.42f)
                path.cubicTo(cx - s * 0.30f, y + s * 0.10f, cx + s * 0.30f, y + s * 0.10f, cx + s * 0.30f, y + s * 0.42f)
                path.lineTo(cx + s * 0.30f, y + s * 0.66f)
                path.lineTo(cx + s * 0.38f, y + s * 0.78f)
                path.close()
                c.drawPath(path, fill)
                c.drawCircle(cx, y + s * 0.88f, s * 0.08f, fill)
                c.drawCircle(cx, y + s * 0.11f, s * 0.06f, fill)
                if (icon == Act.Icon.BELL_OFF) {
                    line.strokeWidth = s * 0.16f
                    line.color = Color.BLACK
                    c.drawLine(x + s * 0.08f, y + s * 0.06f, x + s * 0.92f, y + s * 0.96f, line)
                    line.strokeWidth = s * 0.08f
                    line.color = color
                    c.drawLine(x + s * 0.08f, y + s * 0.06f, x + s * 0.92f, y + s * 0.96f, line)
                }
            }
            Act.Icon.VIBRATE -> {
                line.strokeWidth = s * 0.08f
                c.drawRoundRect(cx - s * 0.17f, y + s * 0.08f, cx + s * 0.17f, y + s * 0.92f, s * 0.07f, s * 0.07f, line)
                for (d in listOf(-1f, 1f)) {
                    c.drawLine(cx + d * s * 0.32f, y + s * 0.32f, cx + d * s * 0.32f, y + s * 0.68f, line)
                    c.drawLine(cx + d * s * 0.45f, y + s * 0.40f, cx + d * s * 0.45f, y + s * 0.60f, line)
                }
            }
            Act.Icon.WIFI -> {
                line.strokeWidth = s * 0.10f
                val by = y + s * 0.86f
                for ((i, rr) in listOf(0.30f, 0.56f, 0.82f).withIndex()) {
                    val rad = s * rr * 0.9f
                    c.drawArc(cx - rad, by - rad, cx + rad, by + rad, -135f, 90f, false, line)
                    if (i == 0) c.drawCircle(cx, by - s * 0.02f, s * 0.07f, fill)
                }
            }
            Act.Icon.BLUETOOTH -> {
                line.strokeWidth = s * 0.09f
                line.strokeJoin = Paint.Join.ROUND
                path.reset()
                path.moveTo(cx - s * 0.24f, y + s * 0.30f)
                path.lineTo(cx + s * 0.22f, y + s * 0.70f)
                path.lineTo(cx, y + s * 0.92f)
                path.lineTo(cx, y + s * 0.08f)
                path.lineTo(cx + s * 0.22f, y + s * 0.30f)
                path.lineTo(cx - s * 0.24f, y + s * 0.70f)
                c.drawPath(path, line)
            }
            Act.Icon.DATA -> {
                line.strokeWidth = s * 0.09f
                val ax = cx - s * 0.18f; val bx = cx + s * 0.18f
                c.drawLine(ax, y + s * 0.88f, ax, y + s * 0.14f, line)
                c.drawLine(ax, y + s * 0.12f, ax - s * 0.14f, y + s * 0.28f, line)
                c.drawLine(ax, y + s * 0.12f, ax + s * 0.14f, y + s * 0.28f, line)
                c.drawLine(bx, y + s * 0.12f, bx, y + s * 0.86f, line)
                c.drawLine(bx, y + s * 0.88f, bx - s * 0.14f, y + s * 0.72f, line)
                c.drawLine(bx, y + s * 0.88f, bx + s * 0.14f, y + s * 0.72f, line)
            }
            Act.Icon.TORCH -> {
                path.reset()
                path.moveTo(cx - s * 0.28f, y + s * 0.04f)
                path.lineTo(cx + s * 0.28f, y + s * 0.04f)
                path.lineTo(cx + s * 0.17f, y + s * 0.34f)
                path.lineTo(cx - s * 0.17f, y + s * 0.34f)
                path.close()
                c.drawPath(path, fill)
                c.drawRoundRect(cx - s * 0.17f, y + s * 0.38f, cx + s * 0.17f, y + s * 0.97f, s * 0.06f, s * 0.06f, fill)
                fill.color = if (color == Color.BLACK) 0xFFFFD60A.toInt() else Color.BLACK
                c.drawCircle(cx, y + s * 0.58f, s * 0.06f, fill)
                fill.color = color
            }
            Act.Icon.SCREENSHOT -> {
                line.strokeWidth = s * 0.09f
                val k2 = s * 0.26f
                val l = x + s * 0.08f; val t = y + s * 0.08f; val rr = x + s * 0.92f; val b = y + s * 0.92f
                c.drawLine(l, t + k2, l, t, line); c.drawLine(l, t, l + k2, t, line)
                c.drawLine(rr - k2, t, rr, t, line); c.drawLine(rr, t, rr, t + k2, line)
                c.drawLine(l, b - k2, l, b, line); c.drawLine(l, b, l + k2, b, line)
                c.drawLine(rr - k2, b, rr, b, line); c.drawLine(rr, b, rr, b - k2, line)
                c.drawCircle(cx, y + s / 2f, s * 0.13f, fill)
            }
            Act.Icon.FACE -> {
                line.strokeWidth = s * 0.075f
                val k = s * 0.24f
                val l = x + s * 0.06f; val t = y + s * 0.06f; val r = x + s * 0.94f; val b = y + s * 0.94f
                // coins façon Face ID
                c.drawLine(l, t + k, l, t, line); c.drawLine(l, t, l + k, t, line)
                c.drawLine(r - k, t, r, t, line); c.drawLine(r, t, r, t + k, line)
                c.drawLine(l, b - k, l, b, line); c.drawLine(l, b, l + k, b, line)
                c.drawLine(r - k, b, r, b, line); c.drawLine(r, b, r, b - k, line)
                // yeux, nez, sourire
                c.drawLine(cx - s * 0.17f, y + s * 0.36f, cx - s * 0.17f, y + s * 0.44f, line)
                c.drawLine(cx + s * 0.17f, y + s * 0.36f, cx + s * 0.17f, y + s * 0.44f, line)
                c.drawLine(cx + s * 0.02f, y + s * 0.36f, cx + s * 0.02f, y + s * 0.56f, line)
                c.drawLine(cx + s * 0.02f, y + s * 0.56f, cx - s * 0.05f, y + s * 0.56f, line)
                c.drawArc(cx - s * 0.2f, y + s * 0.48f, cx + s * 0.2f, y + s * 0.74f, 30f, 120f, false, line)
            }
        }
    }

    private fun drawBatteryIcon(c: Canvas, x: Float, y: Float, w: Float, h: Float, pct: Int, color: Int) {
        val r = h * 0.28f
        fill.color = (color and 0x00FFFFFF) or 0x55000000
        c.drawRoundRect(x, y, x + w - h * 0.14f, y + h, r, r, fill)
        fill.color = color
        c.drawRoundRect(x + w - h * 0.12f, y + h * 0.32f, x + w, y + h * 0.68f, h * 0.06f, h * 0.06f, fill)
        val inner = (w - h * 0.14f - h * 0.2f) * (if (pct < 0) 1f else pct.coerceIn(4, 100) / 100f)
        c.drawRoundRect(x + h * 0.1f, y + h * 0.1f, x + h * 0.1f + inner, y + h * 0.9f, r * 0.7f, r * 0.7f, fill)
    }

    private fun drawLock(c: Canvas, x: Float, y: Float, s: Float, color: Int, open: Float) {
        fill.color = color
        line.color = color
        line.strokeWidth = s * 0.11f
        c.drawRoundRect(x + s * 0.16f, y + s * 0.46f, x + s * 0.84f, y + s, s * 0.12f, s * 0.12f, fill)
        val lift = open * s * 0.2f
        val ox = open * s * 0.12f
        path.reset()
        path.moveTo(x + s * 0.30f + ox, y + s * 0.48f - lift)
        path.lineTo(x + s * 0.30f + ox, y + s * 0.30f - lift)
        path.arcTo(x + s * 0.30f + ox, y + s * 0.04f - lift, x + s * 0.70f + ox, y + s * 0.50f - lift, 180f, 180f, false)
        path.lineTo(x + s * 0.70f + ox, y + s * 0.48f - lift * 2.2f)
        c.drawPath(path, line)
    }

    private fun drawArt(c: Canvas, x: Float, y: Float, s: Float, radius: Float) {
        val art = IslandBus.media?.art
        val rect = RectF(x, y, x + s, y + s)
        if (art != null) {
            c.save()
            path.reset(); path.addRoundRect(rect, radius, radius, Path.Direction.CW)
            c.clipPath(path)
            c.drawBitmap(art, null, rect, bmp)
            c.restore()
        } else {
            fill.color = 0xFF2C2C2E.toInt()
            c.drawRoundRect(rect, radius, radius, fill)
            titleP.textSize = s * 0.55f
            titleP.textAlign = Paint.Align.CENTER
            c.drawText("♪", rect.centerX(), rect.centerY() + s * 0.2f, titleP)
            titleP.textAlign = Paint.Align.LEFT
        }
    }

    private fun drawDrawable(c: Canvas, dr: Drawable?, x: Float, y: Float, s: Float, radius: Float) {
        val rect = RectF(x, y, x + s, y + s)
        if (dr == null) {
            fill.color = 0xFF2C2C2E.toInt(); c.drawRoundRect(rect, radius, radius, fill); return
        }
        c.save()
        path.reset(); path.addRoundRect(rect, radius, radius, Path.Direction.CW)
        c.clipPath(path)
        dr.setBounds(x.toInt(), y.toInt(), (x + s).toInt(), (y + s).toInt())
        dr.draw(c)
        c.restore()
    }

    private fun drawBars(c: Canvas, rightX: Float, cy: Float, maxH: Float) {
        val playing = IslandBus.media?.playing == true
        val bw = dp(3f)
        val gap = dp(2.5f)
        val t = SystemClock.uptimeMillis() / 1000.0
        fill.color = accent
        for (i in 0 until 4) {
            val amp = if (playing) 0.25 + 0.75 * abs(sin(t * (5.0 + i * 1.3) + i * 1.7)) else 0.2
            val bh = (maxH * 0.8f * amp.toFloat()).coerceAtLeast(bw)
            val x = rightX - (4 - i) * (bw + gap) + gap
            c.drawRoundRect(x, cy - bh / 2f, x + bw, cy + bh / 2f, bw / 2f, bw / 2f, fill)
        }
    }

    private fun drawRing(c: Canvas, cx: Float, cy: Float, r: Float, frac: Float, color: Int) {
        line.strokeWidth = dp(2.6f)
        line.color = track
        c.drawCircle(cx, cy, r, line)
        line.color = color
        c.drawArc(cx - r, cy - r, cx + r, cy + r, -90f, 360f * frac.coerceIn(0f, 1f), false, line)
    }

    private fun drawBolt(c: Canvas, x: Float, y: Float, s: Float, color: Int) {
        val pts = floatArrayOf(0.58f, 0f, 0.18f, 0.56f, 0.46f, 0.56f, 0.38f, 1f, 0.84f, 0.40f, 0.55f, 0.40f, 0.66f, 0f)
        path.reset()
        for (i in pts.indices step 2) {
            val px = x + pts[i] * s
            val py = y + pts[i + 1] * s
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
        fill.color = color
        c.drawPath(path, fill)
    }

    private fun drawPlay(c: Canvas, cx: Float, cy: Float, s: Float) {
        path.reset()
        path.moveTo(cx - s * 0.38f, cy - s * 0.5f)
        path.lineTo(cx + s * 0.55f, cy)
        path.lineTo(cx - s * 0.38f, cy + s * 0.5f)
        path.close()
        c.drawPath(path, fill)
    }

    private fun drawPause(c: Canvas, cx: Float, cy: Float, s: Float) {
        val bw = s * 0.28f
        val g = s * 0.16f
        c.drawRoundRect(cx - g - bw, cy - s / 2f, cx - g, cy + s / 2f, bw / 3f, bw / 3f, fill)
        c.drawRoundRect(cx + g, cy - s / 2f, cx + g + bw, cy + s / 2f, bw / 3f, bw / 3f, fill)
    }

    private fun drawSkip(c: Canvas, cx: Float, cy: Float, s: Float, back: Boolean) {
        val dir = if (back) -1f else 1f
        for (k in 0..1) {
            val ox = cx + dir * (k * s - s * 0.5f)
            path.reset()
            path.moveTo(ox, cy - s * 0.6f)
            path.lineTo(ox + dir * s, cy)
            path.lineTo(ox, cy + s * 0.6f)
            path.close()
            c.drawPath(path, fill)
        }
    }

    // ------------------------------------------------------------------ utilitaires

    private fun ellip(s: String, p: TextPaint, avail: Float): String =
        if (avail <= 0f) "" else TextUtils.ellipsize(s, p, avail, TextUtils.TruncateAt.END).toString()

    private fun fmt(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return "%d:%02d".format(s / 60, s % 60)
    }

    private fun accentOf(b: Bitmap?): Int {
        if (b == null) return Color.WHITE
        return try {
            val px = Bitmap.createScaledBitmap(b, 1, 1, true).getPixel(0, 0)
            val hsv = FloatArray(3)
            Color.colorToHSV(px, hsv)
            hsv[1] = min(hsv[1], 0.65f)
            hsv[2] = max(hsv[2], 0.9f)
            Color.HSVToColor(hsv)
        } catch (_: Exception) { Color.WHITE }
    }
}
