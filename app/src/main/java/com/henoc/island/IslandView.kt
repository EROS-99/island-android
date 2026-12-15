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

    enum class Mode { IDLE, MUSIC, TIMER, CHARGE, ACT, NOTIF, CALL, PROGRESS, X_MUSIC, X_TIMER, X_CTRL, X_INFO, X_PROG }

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
    private var accentDeep = Color.DKGRAY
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
    private var idleStyle = 0
    private var borderW = 0f
    private var glow = false
    private var touchFx = true
    /** Marge autour de la pilule (pour que le halo ne soit pas coupé). */
    var pad = 0
        private set
    private val borderP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0x55FFFFFF }
    private var animDur = 440L
    private var animInterp: android.animation.TimeInterpolator = OvershootInterpolator(0.9f)
    private var haptics = true

    fun reloadPrefs(initial: Boolean = false) {
        baseW = dp(Prefs.width(context).toFloat())
        baseH = dp(Prefs.height(context).toFloat())
        panelScale = Prefs.scale(context) / 100f
        animDur = 440L * Prefs.animDur(context) / 100
        animInterp = if (Prefs.animStyle(context) == 1) android.view.animation.DecelerateInterpolator(1.6f)
        else OvershootInterpolator(floatArrayOf(0f, 0.9f, 1.8f, 2.8f)[Prefs.bounce(context).coerceIn(0, 3)])
        haptics = Prefs.on(context, Prefs.HAPTICS)
        bg.color = Prefs.bgColor(context)
        bg.alpha = (Prefs.opacity(context) * 255 / 100).coerceIn(40, 255)
        idleStyle = Prefs.idleStyle(context)
        borderW = when (Prefs.border(context)) { 1 -> dp(1f); 2 -> dp(2f); else -> 0f }
        glow = Prefs.on(context, Prefs.GLOW, false)
        pad = if (glow) dp(12f).roundToInt() else 0
        if (glow) bg.setShadowLayer(dp(9f), 0f, 0f, Color.argb(120, 255, 255, 255)) else bg.clearShadowLayer()
        touchFx = Prefs.on(context, Prefs.TOUCH_FX)
        if (Prefs.on(context, Prefs.REDUCE_ANIM, false)) {
            animDur = 150L; animInterp = android.view.animation.DecelerateInterpolator()
        }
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
            Mode.IDLE -> if (idleStyle == 1) baseH to baseH else baseW to baseH
            Mode.MUSIC, Mode.TIMER -> (baseW + dp(100f)) to baseH
            Mode.ACT -> (if (act?.wide == false) baseW + dp(56f) else baseW + dp(118f)) to baseH
            Mode.CHARGE -> (baseW + dp(64f)) to baseH
            Mode.NOTIF -> dp(352f) * k to dp(76f) * k
            Mode.X_MUSIC -> dp(372f) * k to (dp(178f) + header()) * k
            Mode.X_CTRL -> dp(352f) * k to (dp(172f) + header()) * k
            Mode.X_TIMER, Mode.X_INFO -> dp(352f) * k to (dp(134f) + header()) * k
            Mode.CALL -> (baseW + dp(112f)) to baseH
            Mode.PROGRESS -> (baseW + dp(80f)) to baseH
            Mode.X_PROG -> dp(352f) * k to dp(112f) * k
        }
        return min(w, maxW) to hh
    }

    // ------------------------------------------------------------------ cartes actives

    enum class Card { CALL, TIMER, PROGRESS, MUSIC, CHARGE }

    private fun cardMode(cd: Card) = when (cd) {
        Card.CALL -> Mode.CALL
        Card.TIMER -> Mode.TIMER
        Card.PROGRESS -> Mode.PROGRESS
        Card.MUSIC -> Mode.MUSIC
        Card.CHARGE -> Mode.CHARGE
    }

    /** Cartes en cours, triées selon l'ordre de priorité choisi. */
    fun activeCards(): List<Card> {
        val c = context
        val list = mutableListOf<Card>()
        if (IslandBus.call != null && Prefs.on(c, Prefs.CARD_CALL)) list += Card.CALL
        if (FocusTimer.active && Prefs.on(c, Prefs.CARD_TIMER)) list += Card.TIMER
        if (IslandBus.progress != null && Prefs.on(c, Prefs.CARD_PROGRESS)) list += Card.PROGRESS
        if (IslandBus.media?.playing == true && Prefs.on(c, Prefs.CARD_MEDIA)) list += Card.MUSIC
        if (charging && batteryLevel >= 0 && Prefs.on(c, Prefs.CARD_CHARGE)) list += Card.CHARGE
        val order = Prefs.cardOrder(c)
        return list.sortedBy { order.indexOf(it.name.lowercase()).let { i -> if (i < 0) 99 else i } }
    }

    private var forcedMain: Card? = null
    private var altIndex = 0

    private fun mainCard(): Card? {
        val cards = activeCards()
        if (cards.isEmpty()) return null
        forcedMain?.let { if (it in cards) return it else forcedMain = null }
        if (Prefs.multi(context) == 1 && cards.size > 1) return cards[altIndex % cards.size]
        return cards[0]
    }

    /** Deuxième carte affichée dans la bulle (mode « Bulle »). */
    fun bubbleCard(): Card? {
        if (Prefs.multi(context) != 0 || temp != null || expanded != null) return null
        val cards = activeCards()
        if (cards.size < 2) return null
        val m = mainCard()
        return cards.firstOrNull { it != m }
    }

    /** Toucher la bulle : sa carte passe dans la pilule principale. */
    fun swapBubble() {
        bubbleCard()?.let { forcedMain = it; if (haptics) performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK); refresh() }
    }

    var onBubble: ((Card?) -> Unit)? = null
    private var lastBubble: Card? = null

    private val alternate = object : Runnable {
        override fun run() {
            if (Prefs.multi(context) == 1 && activeCards().size > 1 && temp == null && expanded == null) {
                altIndex++; forcedMain = null; refresh()
            }
            h.postDelayed(this, 5000)
        }
    }

    private fun base(): Mode = mainCard()?.let { cardMode(it) } ?: Mode.IDLE

    fun refresh() {
        val target = temp ?: expanded ?: base()
        if (target != mode) animateTo(target) else invalidate()
        val b = bubbleCard()
        if (b != lastBubble) { lastBubble = b; onBubble?.invoke(b) }
    }

    private fun animateTo(m: Mode) {
        val (tw, th) = sizeFor(m)
        val sw = curW
        val sh = curH
        mode = m
        contentAlpha = 0f
        anim?.cancel()
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = animDur
            interpolator = animInterp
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
            mode == Mode.CHARGE || mode == Mode.X_CTRL || mode == Mode.X_INFO || mode == Mode.CALL ||
            mode == Mode.X_PROG || (mode == Mode.PROGRESS && IslandBus.progress?.indeterminate == true)

    // ------------------------------------------------------------------ événements

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        IslandBus.listener = this
        h.removeCallbacks(alternate)
        h.postDelayed(alternate, 5000)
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
        if (art !== lastArt) { lastArt = art; accent = accentOf(art); accentDeep = deepOf(art) }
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

    /** Exemple d'un mini-événement (depuis le choix d'icône dans les réglages). */
    override fun onPreviewEvent(key: String) {
        val p = if (batteryLevel >= 0) batteryLevel else 80
        val a = when (key) {
            Prefs.EV_CHARGE_ON -> Act(Act.Icon.BOLT, Act.GREEN, right = Act.Right.BATTERY, rightText = "$p %", color = Act.GREEN, percent = p)
            Prefs.EV_CHARGE_OFF -> Act(Act.Icon.BOLT, Act.GREY, right = Act.Right.BATTERY, rightText = "$p %", color = Act.GREY, percent = p, anim = Act.Anim.OUT)
            Prefs.EV_BT_ON -> Act(Act.Icon.EARBUDS, right = Act.Right.RING, percent = 70, color = Act.GREEN)
            Prefs.EV_BT_OFF -> Act(Act.Icon.EARBUDS, Act.GREY, right = Act.Right.TEXT, rightText = "Déconnecté", color = Act.GREY, anim = Act.Anim.OUT)
            Prefs.EV_WIFI -> Act(Act.Icon.WIFI, Act.BLUE, right = Act.Right.CHECK, color = Act.GREEN)
            Prefs.EV_RINGER -> Act(Act.Icon.VIBRATE, right = Act.Right.TEXT, rightText = "Vibreur")
            Prefs.EV_DND -> Act(Act.Icon.MOON, Act.PURPLE, right = Act.Right.TEXT, rightText = "Activé", color = Act.PURPLE)
            Prefs.EV_UNLOCK -> Act(Act.Icon.FACE, Act.GREEN, right = Act.Right.LOCK_OPEN, wide = false)
            Prefs.EV_BATT_LOW -> Act(null, Act.RED, left = "Batterie faible", right = Act.Right.BATTERY, rightText = "20 %", color = Act.RED, percent = 20)
            else -> return
        }
        temp = null
        showActivity(EventStyle.apply(context, key, a), 2200)
    }

    override fun onStateChanged() {
        // Fin d'appel / fin de téléchargement : on referme le panneau de progression
        if (expanded == Mode.X_PROG && IslandBus.progress == null) expanded = null
        refresh()
    }

    override fun onPreview(kind: Int) {
        h.removeCallbacks(autoCollapse)
        when (kind) {
            0 -> { temp = null; act = null; notif = null; expanded = null; refresh() }
            1 -> showActivity(Act(Act.Icon.BOLT, Act.GREEN, right = Act.Right.BATTERY,
                rightText = if (batteryLevel >= 0) "$batteryLevel %" else "80 %", color = Act.GREEN,
                percent = if (batteryLevel >= 0) batteryLevel else 80), 3000)
            2 -> { temp = null; expanded = lastPage ?: Mode.X_INFO; h.postDelayed(autoCollapse, 6000); refresh() }
            3 -> onNotification(NotifInfo(context.packageName, "Island", "Aperçu de notification",
                "Voici à quoi ressemble une notification.", context.getDrawable(R.drawable.ic_island), null))
        }
    }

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
        showActivity(EventStyle.apply(context, Prefs.EV_CHARGE_OFF,
            Act(Act.Icon.BOLT, Act.GREY, right = Act.Right.BATTERY,
                rightText = if (p >= 0) "$p %" else null, color = Act.GREY, percent = p, anim = Act.Anim.OUT)),
            2200,
        )
    }

    fun showCharging() {
        val p = batteryLevel
        showActivity(EventStyle.apply(context, Prefs.EV_CHARGE_ON,
            Act(Act.Icon.BOLT, Act.GREEN, right = Act.Right.BATTERY,
                rightText = if (p >= 0) "$p %" else null, color = Act.GREEN, percent = p)),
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
                h.removeCallbacks(longPress)
                if (expanded == null && !isPanel(mode)) h.postDelayed(longPress, 450)
                if (touchFx) animate().scaleX(0.95f).scaleY(0.95f).setDuration(110).start()
                // Empêche le système de nous voler le geste
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (gestureDone) return true
                val dx = e.x - downX
                val dy = e.y - downY
                if (hypot(dx, dy) > dp(14f)) h.removeCallbacks(longPress)
                if (abs(dx) > dp(26f) && abs(dx) > abs(dy) * 1.2f) {
                    // Glissement détecté dès le mouvement (sans attendre le lever du doigt)
                    gestureDone = true; dragX = 0f
                    haptic()
                    onSwipe(if (dx < 0) 1 else -1)
                } else if (-dy > dp(24f) && abs(dy) > abs(dx) && expanded != null) {
                    gestureDone = true; dragX = 0f
                    expanded = null; refresh()   // glisser vers le haut = refermer
                } else if (expanded != null && abs(dx) > dp(6f)) {
                    dragX = dx * 0.35f; invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                h.removeCallbacks(longPress)
                if (touchFx) animate().scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(OvershootInterpolator(2f)).start()
                val moved = hypot(e.x - downX, e.y - downY)
                if (!gestureDone && moved < dp(16f)) {
                    haptic()
                    onTap(e.x, e.y)
                    performClick()
                }
                if (dragX != 0f) { dragX = 0f; invalidate() }
            }
            MotionEvent.ACTION_CANCEL -> {
                h.removeCallbacks(longPress)
                if (touchFx) animate().scaleX(1f).scaleY(1f).setDuration(150).start()
                // Si le système a interrompu un glissement déjà bien entamé, on l'applique quand même
                val dx = e.x - downX
                if (!gestureDone && abs(dx) > dp(20f)) onSwipe(if (dx < 0) 1 else -1)
                gestureDone = true
                if (dragX != 0f) { dragX = 0f; invalidate() }
            }
        }
        return true
    }

    private fun haptic() { if (haptics) performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK) }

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
        } else {
            // Pilule fermée : action choisie dans les réglages (Gestes)
            runGesture(if (dir > 0) Gestures.LEFT else Gestures.RIGHT)
            return
        }
        refresh()
    }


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
            Mode.CALL -> { IslandBus.call?.intent?.let { send(it) } }
            Mode.PROGRESS -> { temp = null; expanded = Mode.X_PROG; h.postDelayed(autoCollapse, 6000); refresh() }
            Mode.X_PROG -> { IslandBus.progress?.intent?.let { send(it) }; expanded = null; refresh() }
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
                if (Gestures.action(context, Gestures.DOUBLE) == Gestures.NONE) {
                    runGesture(Gestures.TAP)
                } else if (pendingTap) {
                    // deuxième appui rapide → double appui
                    pendingTap = false
                    h.removeCallbacks(singleTap)
                    runGesture(Gestures.DOUBLE)
                } else {
                    pendingTap = true
                    h.postDelayed(singleTap, 260)
                }
            }
        }
    }

    // ------------------------------------------------------------------ gestes

    private var pendingTap = false
    private val singleTap = Runnable { pendingTap = false; runGesture(Gestures.TAP) }
    private val longPress = Runnable {
        if (!gestureDone && Gestures.action(context, Gestures.LONG) != Gestures.NONE) {
            gestureDone = true
            if (haptics) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            runGesture(Gestures.LONG)
        }
    }

    private fun openPanel(page: Mode? = null) {
        temp = null
        expanded = page ?: defaultPage()
        if (page != null) lastPage = page
        h.removeCallbacks(autoCollapse)
        h.postDelayed(autoCollapse, 8000)
        refresh()
    }

    /** Exécute l'action associée à un geste. */
    private fun runGesture(key: String) {
        val t = IslandBus.transport
        when (Gestures.action(context, key)) {
            Gestures.OPEN -> openPanel()
            Gestures.PLAY_PAUSE -> when {
                t == null -> mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                IslandBus.media?.playing == true -> t.pause()
                else -> t.play()
            }
            Gestures.NEXT -> t?.skipToNext() ?: mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
            Gestures.PREV -> t?.skipToPrevious() ?: mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            Gestures.CONTROLS -> openPanel(Mode.X_CTRL)
            Gestures.TIMER -> openPanel(Mode.X_TIMER)
            Gestures.TORCH -> Controls.torch(context)
            Gestures.DND -> Controls.dnd(context)
            Gestures.SCREENSHOT -> Controls.screenshot()
            Gestures.LOCK -> Controls.lock()
            Gestures.APP -> Gestures.app(context, key)?.let { pkg ->
                context.packageManager.getLaunchIntentForPackage(pkg)?.let {
                    try { context.startActivity(it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
                }
            }
            else -> {}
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
        c.save()
        c.translate(pad.toFloat(), pad.toFloat())
        val n0 = hits.size
        drawPill(c, (width - 2 * pad).toFloat(), (height - 2 * pad).toFloat())
        c.restore()
        if (pad > 0) for (hit in hits) hit.first.offset(pad.toFloat(), pad.toFloat())
    }

    private fun drawPill(c: Canvas, w: Float, hh: Float) {
        hits.clear()
        val panel = isPanel(mode)
        // Au repos « masquée » : rien n'est dessiné, mais toucher la caméra ouvre toujours la pilule
        if (mode == Mode.IDLE && idleStyle == 2 && contentAlpha >= 1f && anim?.isRunning != true) return
        // Les panneaux ouverts et les notifs suivent le réglage « Taille des panneaux »
        val k = if (panel || mode == Mode.NOTIF || mode == Mode.X_PROG) effScale() else 1f
        val r = min(hh / 2f, if (panel || mode == Mode.NOTIF || mode == Mode.X_PROG) dp(48f) * k else dp(40f))
        c.drawRoundRect(0f, 0f, w, hh, r, r, bg)
        if (borderW > 0f) {
            borderP.strokeWidth = borderW
            c.drawRoundRect(borderW / 2, borderW / 2, w - borderW / 2, hh - borderW / 2, r, r, borderP)
        }
        // Lecteur ouvert : fond dégradé tiré de la pochette
        if (mode == Mode.X_MUSIC && IslandBus.media?.art != null) {
            val a2 = (contentAlpha * 0.55f * (bg.alpha / 255f) * 255).toInt()
            fill.shader = LinearGradient(0f, 0f, w * 0.9f, hh,
                Color.argb(a2, Color.red(accentDeep), Color.green(accentDeep), Color.blue(accentDeep)), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            c.drawRoundRect(0f, 0f, w, hh, r, r, fill)
            fill.shader = null
        }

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
            Mode.CALL -> drawCall(c, cw, ch)
            Mode.PROGRESS -> drawProgress(c, cw, ch)
            Mode.X_PROG -> drawXProg(c, cw, ch)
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
            when (mode) { Mode.CHARGE -> 60; Mode.X_CTRL, Mode.X_INFO, Mode.CALL -> 500; else -> 33 }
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

        // Progression : partie écoulée en vague (animée pendant la lecture), reste en trait fin
        val py = p + s + dp(18f)
        val prog = if (m != null && m.durationMs > 0) m.currentPosition().toFloat() / m.durationMs else 0f
        drawWave(c, p, w - p, py, prog, accent, m?.playing == true)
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
        // Boutons ronds : précédent / lecture (blanc) / suivant
        fill.color = 0x2EFFFFFF
        c.drawCircle(cx - gap, cy, dp(22f), fill)
        c.drawCircle(cx + gap, cy, dp(22f), fill)
        fill.color = Color.WHITE
        c.drawCircle(cx, cy, dp(27f), fill)
        drawSkip(c, cx - gap, cy, dp(11f), back = true)
        drawSkip(c, cx + gap, cy, dp(11f), back = false)
        fill.color = Color.BLACK
        if (m?.playing == true) drawPause(c, cx, cy, dp(15f)) else drawPlay(c, cx, cy, dp(15f))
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
        painter.drawRes(c, R.drawable.ms_stop, b2 - dp(13f), cy - dp(13f), dp(26f), Color.WHITE)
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

    /** Barre de progression Material 3 Expressive : vague jusqu'au curseur, trait simple après. */
    private fun drawWave(c: Canvas, x0: Float, x1: Float, y: Float, frac: Float, color: Int, moving: Boolean) {
        val xp = x0 + (x1 - x0) * frac.coerceIn(0f, 1f)
        line.strokeWidth = dp(4f)
        line.color = track
        if (xp + dp(8f) < x1) c.drawLine(xp + dp(8f), y, x1, y, line)
        line.color = color
        if (xp > x0 + dp(2f)) {
            val amp = dp(3f)
            val wl = dp(16f)
            val ph = if (moving) (SystemClock.uptimeMillis() % 1600L) / 1600f * 2f * Math.PI.toFloat() else 0f
            path.reset()
            var x = x0
            path.moveTo(x, y + amp * sin(-ph))
            while (x < xp - dp(4f)) {
                x = min(x + dp(2f), xp - dp(4f))
                path.lineTo(x, y + amp * sin((x - x0) / wl * 2f * Math.PI.toFloat() - ph))
            }
            c.drawPath(path, line)
        }
        fill.color = color
        c.drawRoundRect(xp - dp(2f), y - dp(9f), xp + dp(2f), y + dp(9f), dp(2f), dp(2f), fill)
    }

    // ------------------------------------------------------------------ bulle (deuxième carte)

    /** Dessine la bulle ronde de la deuxième carte (appelée par la fenêtre bulle). */
    fun drawBubble(c: Canvas, size: Float, card: Card) {
        val r = size / 2f
        c.drawCircle(r, r, r, bg)
        if (borderW > 0f) { borderP.strokeWidth = borderW; c.drawCircle(r, r, r - borderW / 2, borderP) }
        val icon = size * 0.6f
        val o = (size - icon) / 2f
        when (card) {
            Card.MUSIC -> {
                val art = IslandBus.media?.art
                if (art != null) {
                    c.save(); path.reset(); path.addCircle(r, r, icon / 2f, Path.Direction.CW); c.clipPath(path)
                    c.drawBitmap(art, null, RectF(o, o, o + icon, o + icon), bmp); c.restore()
                } else drawBars(c, o + icon, r, icon)
            }
            Card.TIMER -> drawRing(c, r, r, icon / 2f, 1f - FocusTimer.progress(), orange)
            Card.PROGRESS -> drawRing(c, r, r, icon / 2f, IslandBus.progress?.fraction() ?: 0f, Act.BLUE)
            Card.CHARGE -> drawBolt(c, o, o, icon, Act.GREEN)
            Card.CALL -> { fill.color = Act.GREEN; c.drawCircle(r, r, icon / 2f, fill); drawIcon(c, Act.Icon.CALL, o + icon * 0.2f, o + icon * 0.2f, icon * 0.6f, Color.BLACK) }
        }
    }

    // ------------------------------------------------------------------ appels et progression

    private fun drawCall(c: Canvas, w: Float, hh: Float) {
        val call = IslandBus.call ?: return
        val icon = hh * 0.68f
        val pad = (hh - icon) / 2f
        val left = pad + dp(5f)
        val right = w - pad - dp(7f)
        // pastille verte avec le combiné (pulse si appel entrant)
        val pulse = if (call.incoming) 0.85f + 0.15f * sin(SystemClock.uptimeMillis() / 180.0).toFloat() else 1f
        fill.color = Act.GREEN
        c.drawCircle(left + icon / 2f, hh / 2f, icon / 2f * pulse, fill)
        drawIcon(c, Act.Icon.CALL, left + icon * 0.22f, pad + icon * 0.22f, icon * 0.56f, Color.BLACK)
        val ts = hh * 0.40f
        titleP.textSize = ts
        titleP.textAlign = Paint.Align.RIGHT
        titleP.color = Act.GREEN
        val label = if (call.incoming || call.startedAt <= 0) call.name
        else fmt(System.currentTimeMillis() - call.startedAt)
        c.drawText(ellip(label, titleP, w - icon - pad * 2 - dp(24f)), right, hh / 2f + ts * 0.36f, titleP)
        titleP.textAlign = Paint.Align.LEFT
        titleP.color = Color.WHITE
    }

    private fun drawProgress(c: Canvas, w: Float, hh: Float) {
        val pr = IslandBus.progress ?: return
        val icon = hh * 0.66f
        val pad = (hh - icon) / 2f
        val left = pad + dp(5f)
        val right = w - pad - dp(7f)
        drawDrawable(c, pr.icon, left, pad, icon, icon / 2f)
        val r = icon / 2f - dp(1.5f)
        val cx = right - icon / 2f
        if (pr.indeterminate) {
            line.strokeWidth = dp(2.6f)
            line.color = track
            c.drawCircle(cx, hh / 2f, r, line)
            line.color = Act.BLUE
            val a = (SystemClock.uptimeMillis() % 1000L) / 1000f * 360f
            c.drawArc(cx - r, hh / 2f - r, cx + r, hh / 2f + r, a, 90f, false, line)
        } else drawRing(c, cx, hh / 2f, r, pr.fraction(), Act.BLUE)
    }

    private fun drawXProg(c: Canvas, w: Float, hh: Float) {
        val pr = IslandBus.progress ?: return
        val p = dp(20f)
        val s = dp(48f)
        drawDrawable(c, pr.icon, p, p, s, s * 0.28f)
        val tx = p + s + dp(14f)
        titleP.textSize = dp(15f)
        subP.textSize = dp(13.5f)
        val pct = if (pr.indeterminate) "" else "${(pr.fraction() * 100).toInt()} %"
        c.drawText(ellip(pr.appLabel, titleP, w - tx - p - dp(50f)), tx, p + dp(20f), titleP)
        c.drawText(ellip(pr.title, subP, w - tx - p), tx, p + dp(40f), subP)
        titleP.textAlign = Paint.Align.RIGHT
        titleP.color = Act.BLUE
        c.drawText(pct, w - p, p + dp(20f), titleP)
        titleP.textAlign = Paint.Align.LEFT
        titleP.color = Color.WHITE
        drawWave(c, p, w - p, hh - dp(24f), if (pr.indeterminate) 1f else pr.fraction(), Act.BLUE, true)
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
        if (a.icon != null || a.res != 0) {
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
            if (a.res != 0) painter.drawRes(c, a.res, left, pad, icon, a.iconColor)
            else drawIcon(c, a.icon!!, left, pad, icon, a.iconColor)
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
            Act.Right.CHECK -> drawIcon(c, Act.Icon.CHECK, right - icon, pad, icon, a.color)
            Act.Right.BAR -> {
                // barre de volume : piste + remplissage
                val bw = w * 0.42f
                val bh = hh * 0.22f
                val by = hh / 2f - bh / 2f
                fill.color = track
                c.drawRoundRect(right - bw, by, right, by + bh, bh / 2f, bh / 2f, fill)
                fill.color = a.color
                val fw = bw * (a.percent.coerceIn(0, 100) / 100f)
                if (fw > 0f) c.drawRoundRect(right - bw, by, right - bw + max(fw, bh), by + bh, bh / 2f, bh / 2f, fill)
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

    private val painter = IconPainter(context)
    private fun drawIcon(c: Canvas, icon: Act.Icon, x: Float, y: Float, s: Float, color: Int) = painter.icon(c, icon, x, y, s, color)
    private fun drawBatteryIcon(c: Canvas, x: Float, y: Float, w: Float, h: Float, pct: Int, color: Int) = painter.battery(c, x, y, w, h, pct, color)
    private fun drawLock(c: Canvas, x: Float, y: Float, s: Float, color: Int, open: Float) = painter.lock(c, x, y, s, color, open)
    private fun drawBolt(c: Canvas, x: Float, y: Float, s: Float, color: Int) = painter.bolt(c, x, y, s, color)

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
            painter.drawRes(c, R.drawable.ms_music_note, x + s * 0.2f, y + s * 0.2f, s * 0.6f, 0xFFB0B0B5.toInt())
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

    private fun drawPlay(c: Canvas, cx: Float, cy: Float, s: Float) =
        painter.drawRes(c, R.drawable.ms_play_arrow, cx - s * 0.8f, cy - s * 0.8f, s * 1.6f, fill.color)

    private fun drawPause(c: Canvas, cx: Float, cy: Float, s: Float) =
        painter.drawRes(c, R.drawable.ms_pause, cx - s * 0.8f, cy - s * 0.8f, s * 1.6f, fill.color)

    private fun drawSkip(c: Canvas, cx: Float, cy: Float, s: Float, back: Boolean) =
        painter.drawRes(c, if (back) R.drawable.ms_skip_previous else R.drawable.ms_skip_next,
            cx - s * 1.1f, cy - s * 1.1f, s * 2.2f, fill.color)

    // ------------------------------------------------------------------ utilitaires

    private fun ellip(s: String, p: TextPaint, avail: Float): String =
        if (avail <= 0f) "" else TextUtils.ellipsize(s, p, avail, TextUtils.TruncateAt.END).toString()

    private fun fmt(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return "%d:%02d".format(s / 60, s % 60)
    }

    /** Couleur dominante saturée (pour le fond dégradé du lecteur). */
    private fun deepOf(b: Bitmap?): Int {
        if (b == null) return Color.DKGRAY
        return try {
            val px = Bitmap.createScaledBitmap(b, 1, 1, true).getPixel(0, 0)
            val hsv = FloatArray(3)
            Color.colorToHSV(px, hsv)
            hsv[1] = max(hsv[1], 0.55f)
            hsv[2] = 0.75f
            Color.HSVToColor(hsv)
        } catch (_: Exception) { Color.DKGRAY }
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
