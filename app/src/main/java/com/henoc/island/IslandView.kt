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

    enum class Mode { IDLE, MUSIC, TIMER, CHARGING, NOTIF, X_MUSIC, X_TIMER, X_INFO }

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
    private val clearTemp = Runnable { temp = null; notif = null; refresh() }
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

    fun reloadPrefs(initial: Boolean = false) {
        baseW = dp(Prefs.width(context).toFloat())
        baseH = dp(Prefs.height(context).toFloat())
        if (initial) {
            val (w, hh) = sizeFor(Mode.IDLE); curW = w; curH = hh
        } else {
            val (w, hh) = sizeFor(mode)
            anim?.cancel(); curW = w; curH = hh; contentAlpha = 1f
            onResize(curW.roundToInt(), curH.roundToInt()); invalidate()
        }
    }

    fun currentSize() = curW.roundToInt() to curH.roundToInt()

    // ------------------------------------------------------------------ états

    private fun sizeFor(m: Mode): Pair<Float, Float> {
        val maxW = resources.displayMetrics.widthPixels - dp(16f)
        val (w, hh) = when (m) {
            Mode.IDLE -> baseW to baseH
            Mode.MUSIC, Mode.TIMER, Mode.CHARGING -> (baseW + dp(100f)) to baseH
            Mode.NOTIF -> dp(352f) to dp(76f)
            Mode.X_MUSIC -> dp(372f) to (dp(178f) + header())
            Mode.X_TIMER, Mode.X_INFO -> dp(352f) to (dp(134f) + header())
        }
        return min(w, maxW) to hh
    }

    private fun base(): Mode = when {
        FocusTimer.active && preferMusic && IslandBus.media?.playing == true -> Mode.MUSIC
        FocusTimer.active -> Mode.TIMER
        IslandBus.media?.playing == true -> Mode.MUSIC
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
        (mode == Mode.MUSIC || mode == Mode.X_MUSIC) && IslandBus.media?.playing == true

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
        batteryLevel = level
        charging = isCharging
        if (mode == Mode.CHARGING || mode == Mode.X_INFO) invalidate()
    }

    fun showCharging() {
        if (temp == Mode.NOTIF) return
        temp = Mode.CHARGING
        h.removeCallbacks(clearTemp)
        h.postDelayed(clearTemp, 3000)
        refresh()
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
    private fun pages(): List<Mode> = listOf(Mode.X_MUSIC, Mode.X_TIMER, Mode.X_INFO)

    /** Change de page ouverte avec un petit glissé d'entrée. */
    private fun goTo(m: Mode) {
        val p = pages()
        val from = p.indexOf(expanded ?: mode)
        val to = p.indexOf(m)
        slideFrom = if (from >= 0 && to >= 0 && to != from) (if (to > from) dp(48f) else -dp(48f)) else 0f
        expanded = m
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

    private fun defaultPage() = when {
        mode == Mode.TIMER -> Mode.X_TIMER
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
            Mode.X_MUSIC, Mode.X_TIMER, Mode.X_INFO -> {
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
        val expandedMode = mode == Mode.X_MUSIC || mode == Mode.X_TIMER || mode == Mode.X_INFO
        val r = min(hh / 2f, if (expandedMode || mode == Mode.NOTIF) dp(48f) else dp(40f))
        c.drawRoundRect(0f, 0f, w, hh, r, r, bg)
        hits.clear()

        val a = (contentAlpha * 255).toInt().coerceAtLeast(1) // ≥1 : les zones tactiles restent actives
        run {
            val save = c.saveLayerAlpha(0f, 0f, w, hh, a)
            when (mode) {
                Mode.IDLE -> {}
                Mode.MUSIC, Mode.TIMER, Mode.CHARGING -> drawCompact(c, w, hh)
                Mode.NOTIF -> drawNotif(c, w, hh)
                Mode.X_MUSIC, Mode.X_TIMER, Mode.X_INFO -> {
                    drawTabs(c, w)
                    val n0 = hits.size
                    val top = header()
                    val shift = slideFrom * (1f - contentAlpha) + dragX
                    c.save()
                    c.translate(shift, top)
                    when (mode) {
                        Mode.X_MUSIC -> drawXMusic(c, w, hh - top)
                        Mode.X_TIMER -> drawXTimer(c, w, hh - top)
                        else -> drawXInfo(c, w, hh - top)
                    }
                    c.restore()
                    for (i in n0 until hits.size) hits[i].first.offset(0f, top)
                    if (contentAlpha >= 1f) slideFrom = 0f
                }
            }
            c.restoreToCount(save)
        }
        if (needsFrames()) postInvalidateDelayed(33)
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
            Mode.CHARGING -> {
                drawBolt(c, left, pad, icon, green)
                titleP.color = green
                c.drawText(if (batteryLevel >= 0) "$batteryLevel %" else "", right, base, titleP)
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

    private fun drawXInfo(c: Canvas, w: Float, hh: Float) {
        val p = dp(20f)
        val now = Date()
        bigP.textSize = dp(46f)
        bigP.color = Color.WHITE
        c.drawText(SimpleDateFormat("HH:mm", Locale.FRENCH).format(now), p, dp(68f), bigP)
        subP.textSize = dp(14f)
        val date = SimpleDateFormat("EEEE d MMMM", Locale.FRENCH).format(now)
            .replaceFirstChar { it.uppercase() }
        c.drawText(ellip(date, subP, w - 2 * p - dp(150f)), p, dp(94f), subP)

        // Batterie
        if (batteryLevel >= 0) {
            val bw = dp(26f); val bh = dp(13f)
            val bx = w - p - bw - dp(3f); val bt = p + dp(4f)
            line.strokeWidth = dp(1.3f); line.color = grey
            c.drawRoundRect(bx, bt, bx + bw, bt + bh, dp(3.5f), dp(3.5f), line)
            fill.color = grey
            c.drawRoundRect(bx + bw + dp(1f), bt + bh * 0.3f, bx + bw + dp(3f), bt + bh * 0.7f, dp(1f), dp(1f), fill)
            fill.color = when { charging -> green; batteryLevel <= 20 -> red; else -> Color.WHITE }
            val inner = (bw - dp(4f)) * batteryLevel / 100f
            c.drawRoundRect(bx + dp(2f), bt + dp(2f), bx + dp(2f) + inner, bt + bh - dp(2f), dp(2f), dp(2f), fill)
            titleP.textSize = dp(14f)
            titleP.textAlign = Paint.Align.RIGHT
            titleP.color = if (charging) green else Color.WHITE
            c.drawText("$batteryLevel %", bx - dp(8f), bt + bh - dp(1f), titleP)
            titleP.textAlign = Paint.Align.LEFT
            titleP.color = Color.WHITE
        }

        // Bouton focus
        val br = RectF(w - p - dp(142f), hh - p - dp(40f), w - p, hh - p)
        fill.color = 0x40FF9F0A
        c.drawRoundRect(br, dp(20f), dp(20f), fill)
        titleP.textSize = dp(14f)
        titleP.color = orange
        titleP.textAlign = Paint.Align.CENTER
        val timerOn = FocusTimer.active
        c.drawText(if (timerOn) "Voir le minuteur" else "Focus 25 min", br.centerX(), br.centerY() + dp(5f), titleP)
        titleP.textAlign = Paint.Align.LEFT
        titleP.color = Color.WHITE
        hits += br to {
            if (timerOn) goTo(Mode.X_TIMER)
            else { FocusTimer.start(25); expanded = null; refresh() }
        }
    }

    // ------------------------------------------------------------------ petits dessins

    private fun header() = dp(34f)

    private fun tabLabel(m: Mode) = when (m) {
        Mode.X_MUSIC -> "Musique"
        Mode.X_TIMER -> "Minuteur"
        else -> "Infos"
    }

    /** Onglets en haut de la pilule ouverte : de vrais boutons, toujours visibles. */
    private fun drawTabs(c: Canvas, w: Float) {
        val p = pages()
        subP.textSize = dp(13f)
        val y = dp(21f)
        val padX = dp(12f)
        val gap = dp(8f)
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
