package com.henoc.island

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.color.MaterialColors
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.LabelFormatter
import com.google.android.material.slider.Slider
import com.google.android.material.R as M

/** Réglages d'Island — composants Material 3, couleurs Material You, police Google Sans Flex. */
class MainActivity : AppCompatActivity() {

    companion object { const val EXTRA_UPDATE = "update" }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var scroll: ScrollView
    private lateinit var page: LinearLayout
    private lateinit var toolbar: LinearLayout
    private var tab = 0
    private val refreshers = mutableListOf<() -> Unit>()
    private var updStatus: TextView? = null
    private var updButton: MaterialButton? = null
    private var preview: PreviewView? = null

    private lateinit var fRegular: Typeface
    private lateinit var fMedium: Typeface

    // ---- couleurs du thème (Material You)
    private fun attr(a: Int) = MaterialColors.getColor(this, a, Color.MAGENTA)
    private val cSurface get() = attr(M.attr.colorSurface)
    private val cContainer get() = attr(M.attr.colorSurfaceContainer)
    private val cContainerHigh get() = attr(M.attr.colorSurfaceContainerHigh)
    private val cContainerHighest get() = attr(M.attr.colorSurfaceContainerHighest)
    private val cOnSurface get() = attr(M.attr.colorOnSurface)
    private val cOnVariant get() = attr(M.attr.colorOnSurfaceVariant)
    private val cPrimary get() = attr(androidx.appcompat.R.attr.colorPrimary)
    private val cOnPrimary get() = attr(M.attr.colorOnPrimary)
    private val cPrimaryContainer get() = attr(M.attr.colorPrimaryContainer)
    private val cOnPrimaryContainer get() = attr(M.attr.colorOnPrimaryContainer)
    private val cSecondaryContainer get() = attr(M.attr.colorSecondaryContainer)
    private val cOnSecondaryContainer get() = attr(M.attr.colorOnSecondaryContainer)
    private val cErrorContainer get() = attr(M.attr.colorErrorContainer)
    private val cOnErrorContainer get() = attr(M.attr.colorOnErrorContainer)
    private val cOutlineVariant get() = attr(M.attr.colorOutlineVariant)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun dpf(v: Float) = v * resources.displayMetrics.density
    private fun sp() = Prefs.sp(this)

    private val prefWatcher = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> preview?.invalidate() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        fRegular = resources.getFont(R.font.gsf_regular)
        fMedium = resources.getFont(R.font.gsf_medium)
        window.statusBarColor = cSurface
        window.navigationBarColor = cSurface

        val root = FrameLayout(this).apply { setBackgroundColor(cSurface) }
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(36), dp(16), dp(128))
        }
        scroll = ScrollView(this).apply { addView(page); isVerticalScrollBarEnabled = false }
        root.addView(scroll)

        toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = shape(cContainerHigh, 40f)
            elevation = dpf(6f)
        }
        root.addView(toolbar, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
        ).apply { bottomMargin = dp(20) })
        setContentView(root)

        tab = savedInstanceState?.getInt("tab") ?: 0
        buildToolbar()
        show(tab)
        sp().registerOnSharedPreferenceChangeListener(prefWatcher)

        val wanted = buildList {
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
        }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (wanted.isNotEmpty()) requestPermissions(wanted.toTypedArray(), 1)
    }

    override fun onDestroy() {
        sp().unregisterOnSharedPreferenceChangeListener(prefWatcher)
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", tab)
    }

    // ================================================================ barre d'onglets flottante

    private fun buildToolbar() {
        toolbar.removeAllViews()
        listOf(R.drawable.ms_format_paint, R.drawable.ms_tune, R.drawable.ms_settings).forEachIndexed { i, icon ->
            val active = i == tab
            val v = ImageView(this).apply {
                setImageResource(icon)
                imageTintList = ColorStateList.valueOf(if (active) cOnPrimaryContainer else cOnVariant)
                scaleType = ImageView.ScaleType.CENTER
                background = if (active) shape(cPrimaryContainer, 32f) else null
                setOnClickListener { if (tab != i) { tab = i; buildToolbar(); show(i) } }
            }
            toolbar.addView(v, LinearLayout.LayoutParams(dp(if (active) 72 else 56), dp(56)).apply {
                if (i > 0) marginStart = dp(4)
            })
        }
    }

    private fun show(i: Int) {
        page.removeAllViews()
        refreshers.clear()
        updStatus = null; updButton = null; preview = null
        toolbar.visibility = View.VISIBLE
        when (i) {
            0 -> buildEvents()
            1 -> buildLook()
            else -> buildSettings()
        }
        scroll.scrollTo(0, 0)
        refreshers.forEach { it() }
    }

    // ================================================================ Événements

    private fun buildEvents() {
        topBar("Island")
        permissionBanner()

        section("Mini-événements")
        page.addView(text("Touche une icône pour personnaliser l'événement.", 15f, cOnVariant, fRegular)
            .apply { setPadding(dp(16), 0, dp(16), dp(10)) })
        group(
            toggle(R.drawable.ms_bolt, 0xFF5BD68A, "Charge branchée", "Quand tu branches le chargeur", Prefs.EV_CHARGE_ON, custom = true),
            toggle(R.drawable.ms_bolt, 0xFF8FA39A, "Charge débranchée", "Quand tu le débranches", Prefs.EV_CHARGE_OFF, custom = true),
            toggle(R.drawable.ms_earbuds, 0xFF6FA8FF, "Audio connecté", "Écouteurs, casque, enceinte", Prefs.EV_BT_ON, custom = true),
            toggle(R.drawable.ms_headphones_off, 0xFF8E9AAF, "Audio déconnecté", "Quand l'appareil se déconnecte", Prefs.EV_BT_OFF, custom = true),
            toggle(R.drawable.ms_wifi, 0xFF5EC8D8, "Wi-Fi", "Connexion et déconnexion", Prefs.EV_WIFI, custom = true),
            toggle(R.drawable.ms_vibration, 0xFFFFB86B, "Mode sonore", "Sonnerie, vibreur, silencieux", Prefs.EV_RINGER, custom = true),
            toggle(R.drawable.ms_dark_mode, 0xFFB69CFF, "Ne pas déranger", "Activation et désactivation", Prefs.EV_DND, custom = true),
            toggle(R.drawable.ms_lock_open, 0xFF4FB3A9, "Déverrouillage", "Après avoir déverrouillé l'appareil", Prefs.EV_UNLOCK, custom = true),
            toggle(R.drawable.ms_battery_alert, 0xFFFF8A80, "Batterie faible", "À 20 %, 10 % et 5 %", Prefs.EV_BATT_LOW, custom = true),
        )

        section("Cartes dynamiques")
        group(
            toggle(R.drawable.ms_play_arrow, 0xFFFF8FB1, "Lecteur média", "Quand une musique est en cours", Prefs.CARD_MEDIA) { IslandBus.preview(0) },
            toggle(R.drawable.ms_timer, 0xFFFFB86B, "Minuteur", "Quand le minuteur focus tourne", Prefs.CARD_TIMER) { IslandBus.preview(0) },
            toggle(R.drawable.ms_bolt, 0xFF5BD68A, "Charge", "Tant que l'appareil charge", Prefs.CARD_CHARGE) { IslandBus.preview(0) },
            toggle(R.drawable.ms_call, 0xFF5BD68A, "Appel", "Durée de l'appel en cours", Prefs.CARD_CALL) { IslandBus.preview(0) },
            toggle(R.drawable.ms_download, 0xFF6FA8FF, "Progression", "Téléchargements, envois, installations", Prefs.CARD_PROGRESS) { IslandBus.preview(0) },
            toggle(R.drawable.ms_volume_up, 0xFFB69CFF, "Volume", "Quand tu changes le volume", Prefs.CARD_VOLUME),
            link(R.drawable.ms_apps, 0xFFFFB86B, "Plusieurs cartes actives",
                listOf("Bulle à côté", "Alterner", "Une seule")[Prefs.multi(this).coerceIn(0, 2)]) { buildMulti() },
        )

        section("Gestes")
        val gIcons = listOf(R.drawable.ms_touch_app, R.drawable.ms_touch_app, R.drawable.ms_touch_app,
            R.drawable.ms_chevron_left, R.drawable.ms_chevron_right)
        val gTints = listOf(0xFFFFB86BL, 0xFFFFB86BL, 0xFFFF8FB1L, 0xFFB69CFFL, 0xFFB69CFFL)
        group(*Gestures.gestures.mapIndexed { i, g ->
            link(gIcons[i], gTints[i], g.label, Gestures.describe(this, g.key)) { buildGesturePicker(g) }
        }.toTypedArray())

        section("Notifications")
        val hidden = Prefs.blocked(this).size
        group(
            toggle(R.drawable.ms_notifications, 0xFF7FD49B, "Notifications d'applis", "Les nouveaux messages dans la pilule", Prefs.NOTIFS) { HeadsUp.apply(this) },
            toggle(R.drawable.ms_notifications_off, 0xFF9AA4B2, "Masquer les bannières", "Seule la pilule s'affiche", Prefs.HIDE_HEADSUP) { HeadsUp.apply(this) },
            link(R.drawable.ms_apps, 0xFF6FA8FF, "Choisir les applis",
                if (hidden == 0) "Toutes les applis" else "$hidden masquée${if (hidden > 1) "s" else ""}") { buildApps() },
            link(R.drawable.ms_visibility, 0xFFB69CFF, "Aperçu", "Afficher une notification de test") { IslandBus.preview(3) },
        )
    }

    // ================================================================ éditeur d'un mini-événement

    private fun buildEventEditor(key: String, title: String, defIcon: Int, defTint: Long) {
        subPage(title, null)
        var side = 0          // 0 = gauche, 1 = droite
        var tabIdx = 0
        val prev = EditorPreview(this, key)
        val pc = card(28f).apply { setPadding(dp(8), dp(8), dp(8), dp(8)) }
        pc.addView(prev, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(150)))
        page.addView(pc, full().apply { topMargin = dp(16) })
        page.addView(text("Touche G ou D dans l'aperçu pour régler ce côté.", 14f, cOnVariant, fRegular)
            .apply { setPadding(dp(16), dp(8), dp(16), 0) })

        val tabBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun save(block: android.content.SharedPreferences.Editor.() -> Unit) { EventStyle.put(this, block); prev.restart() }
        fun title(t: String) = text(t, 16f, cPrimary, fMedium).apply { setPadding(dp(16), dp(22), 0, dp(10)) }

        fun optionRow(views: List<View>): View {
            val hs = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
            val rowL = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(4), 0, dp(4), 0) }
            views.forEach { rowL.addView(it, LinearLayout.LayoutParams(dp(64), dp(64)).apply { marginEnd = dp(10) }) }
            hs.addView(rowL)
            return hs
        }
        fun circleOpt(selected: Boolean, content: FrameLayout.() -> Unit, onClick: () -> Unit) = FrameLayout(this).apply {
            background = shape(if (selected) cSecondaryContainer else cContainerHigh, 32f)
            content()
            setOnClickListener { onClick() }
        }

        lateinit var rebuild: () -> Unit
        rebuild = {
            tabBox.removeAllViews()
            when (tabIdx) {
                0 -> { // ---------------- Contenu
                    if (side == 0) {
                        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                        head.addView(title("Icône"), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                        head.addView(text("Liste", 16f, cOnVariant, fMedium).apply {
                            setPadding(dp(16), dp(22), dp(16), dp(10))
                            setOnClickListener { buildGallery(key, title, defIcon, defTint) }
                        })
                        tabBox.addView(head)
                        val cur = EventStyle.iconName(this, key)
                        val opts = listOf<String?>(null) + EventStyle.suggest(key).filter { EventStyle.resOf(this, it) != 0 }
                        tabBox.addView(optionRow(opts.map { n ->
                            circleOpt(n == cur, {
                                addView(ImageView(this@MainActivity).apply {
                                    setImageResource(if (n == null) defIcon else EventStyle.resOf(this@MainActivity, n))
                                    imageTintList = ColorStateList.valueOf(if (n == cur) cOnSecondaryContainer else cOnSurface)
                                    scaleType = ImageView.ScaleType.CENTER
                                })
                            }) { save { if (n == null) remove("icon_$key") else putString("icon_$key", n) }; rebuild() }
                        }))
                    } else {
                        tabBox.addView(title("Variante"))
                        val cur = EventStyle.rVariant(this, key)
                        val opts = listOf(EventStyle.R_DEFAULT) + EventStyle.rightOptions(key)
                        tabBox.addView(optionRow(opts.map { v ->
                            circleOpt(v == cur, {
                                addView(VariantIcon(this@MainActivity, v, if (v == cur) cOnSecondaryContainer else cOnSurface))
                            }) { save { putInt("rvar_$key", v) }; rebuild() }
                        }))
                    }
                    tabBox.addView(title("Animation du contenu"))
                    tabBox.addView(toggleGroup(listOf("Fixe", "Mouvement"), if (EventStyle.motion(this, key)) 1 else 0) {
                        save { putBoolean("motion_$key", it == 1) }
                    })
                }
                1 -> { // ---------------- Style
                    tabBox.addView(title("Style d'icône"))
                    val map = listOf(1, 2, 0) // Rempli, Tonal, Simple
                    tabBox.addView(toggleGroup(listOf("Rempli", "Tonal", "Simple"), map.indexOf(EventStyle.style(this, key))) {
                        save { putInt("style_$key", map[it]) }
                    })
                    tabBox.addView(title("Forme"))
                    val cur = EventStyle.shape(this, key)
                    tabBox.addView(optionRow((0..4).map { sh ->
                        circleOpt(sh == cur, { addView(ShapeIcon(this@MainActivity, sh, if (sh == cur) cPrimary else cOnVariant)) }) {
                            save { putInt("shape_$key", sh) }; rebuild()
                        }
                    }))
                }
                2 -> { // ---------------- Couleurs
                    tabBox.addView(title(if (side == 0) "Couleur · côté gauche" else "Couleur · côté droit"))
                    val pref = if (side == 0) "color_$key" else "rcolor_$key"
                    val cur = Prefs.sp(this).getInt(pref, 0)
                    val auto = if (side == 0) defTint.toInt() else (EventStyle.sample(key, 80)?.color ?: Color.WHITE)
                    val box = card(28f).apply { setPadding(dp(12), dp(14), dp(12), dp(14)) }
                    box.addView(colorChips(EventStyle.COLORS.map { if (it == 0) auto else it },
                        EventStyle.COLORS.indexOf(cur).coerceAtLeast(0), null, autoFirst = true) { i ->
                        save { putInt(pref, EventStyle.COLORS[i]) }
                    })
                    tabBox.addView(box, full())
                }
                else -> { // ---------------- Animation d'entrée
                    tabBox.addView(title("Animation d'entrée"))
                    val cur = EventStyle.entry(this, key)
                    val names = listOf("Aucune", "Paillettes", "Radar", "Vague", "Halo")
                    val hs = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
                    val rowL = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                    names.forEachIndexed { i, n ->
                        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
                        col.addView(circleOpt(i == cur, { addView(EntryIcon(this@MainActivity, i, if (i == cur) cPrimary else cOnVariant)) }) {
                            save { putInt("entry_$key", i) }; rebuild()
                            IslandBus.preview(0) // la pilule recalcule sa marge
                        }, LinearLayout.LayoutParams(dp(64), dp(64)))
                        col.addView(text(n, 14f, if (i == cur) cPrimary else cOnVariant, fMedium).apply { setPadding(0, dp(6), 0, 0) })
                        rowL.addView(col, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(10) })
                    }
                    hs.addView(rowL)
                    tabBox.addView(hs)
                }
            }
        }
        prev.onSide = { sd -> side = sd; if (tabIdx == 1 || tabIdx == 3) tabIdx = 0; rebuild() }

        page.addView(toggleGroup(listOf("Contenu", "Style", "Couleurs", "Entrée"), 0) { tabIdx = it; rebuild() },
            full().apply { topMargin = dp(16) })
        page.addView(tabBox, full())
        rebuild()

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(28), 0, 0) }
        actions.addView(iconButton(R.drawable.ms_replay) {
            EventStyle.reset(this, key); buildEventEditor(key, title, defIcon, defTint)
        }.apply { background = shape(cPrimaryContainer, 28f); imageTintList = ColorStateList.valueOf(cOnPrimaryContainer) },
            LinearLayout.LayoutParams(dp(64), dp(56)))
        actions.addView(filledButton("Montrer l'événement", R.drawable.ms_visibility) { IslandBus.previewEvent(key); prev.restart() },
            LinearLayout.LayoutParams(0, dp(56), 1f).apply { marginStart = dp(12) })
        page.addView(actions, full())
    }

    /** Toutes les icônes (lien « Liste »). */
    private fun buildGallery(key: String, title: String, defIcon: Int, defTint: Long) {
        subPage("Icônes", null) { buildEventEditor(key, title, defIcon, defTint) }
        val cur = EventStyle.iconName(this, key)
        val grid = android.widget.GridLayout(this).apply { columnCount = 5; setPadding(dp(8), dp(8), dp(8), dp(8)) }
        (listOf<String?>(null) + EventStyle.GALLERY).forEach { n ->
            val on = n == cur
            val iv = ImageView(this).apply {
                setImageResource(if (n == null) defIcon else EventStyle.resOf(this@MainActivity, n))
                scaleType = ImageView.ScaleType.CENTER
                background = shape(if (on) cSecondaryContainer else cContainerHigh, 20f)
                imageTintList = ColorStateList.valueOf(if (on) cOnSecondaryContainer else cOnSurface)
                setOnClickListener {
                    EventStyle.put(this@MainActivity) { if (n == null) remove("icon_$key") else putString("icon_$key", n) }
                    buildEventEditor(key, title, defIcon, defTint)
                }
            }
            grid.addView(iv, android.widget.GridLayout.LayoutParams(
                android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED),
                android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED, 1f),
            ).apply { width = 0; height = dp(58); setMargins(dp(4), dp(4), dp(4), dp(4)) })
        }
        val gc = card(28f)
        gc.addView(grid, full())
        page.addView(gc, full().apply { topMargin = dp(12) })
    }

    /** Aperçu : pilule réelle (même moteur que la vraie) entre les boutons G et D. */
    inner class EditorPreview(ctx: Context, private val key: String) : View(ctx) {
        var onSide: ((Int) -> Unit)? = null
        private var side = 0
        private val renderer = ActRenderer(ctx)
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val tp = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = fMedium; textAlign = Paint.Align.CENTER }
        private var start = android.os.SystemClock.uptimeMillis()
        private var pill = RectF()

        fun restart() { start = android.os.SystemClock.uptimeMillis(); invalidate() }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            p.color = cContainerHigh
            c.drawRoundRect(0f, 0f, w, h, dpf(24f), dpf(24f), p)
            val now = android.os.SystemClock.uptimeMillis()
            if (now - start > 2800) start = now
            val base = EventStyle.sample(key, 80) ?: return
            val a = EventStyle.apply(context, key, base).copy(start = start)
            val ph = dpf(42f)
            val pw = if (a.wide) dpf(200f) else dpf(130f)
            pill = RectF((w - pw) / 2, (h - ph) / 2, (w + pw) / 2, (h + ph) / 2)
            // boutons G / D
            val cr = dpf(26f)
            listOf(0, 1).forEach { sd ->
                val cx = if (sd == 0) pill.left - dpf(44f) else pill.right + dpf(44f)
                p.color = if (sd == side) cPrimaryContainer else cContainerHighest
                c.drawRoundRect(cx - cr, h / 2 - cr, cx + cr, h / 2 + cr, cr * 0.7f, cr * 0.7f, p)
                tp.textSize = dpf(18f); tp.color = if (sd == side) cOnPrimaryContainer else cOnVariant
                c.drawText(if (sd == 0) "G" else "D", cx, h / 2 + dpf(6f), tp)
            }
            // pilule
            c.save()
            c.translate(pill.left, pill.top)
            renderer.drawEntry(c, a, pw, ph, ph / 2, now)
            p.color = Prefs.bgColor(context)
            c.drawRoundRect(0f, 0f, pw, ph, ph / 2, ph / 2, p)
            renderer.draw(c, a, pw, ph, now)
            c.restore()
            // repère sous le côté choisi
            p.color = cPrimary
            val mx = if (side == 0) pill.left + ph / 2 else pill.right - ph / 2
            c.drawRoundRect(mx - dpf(10f), pill.bottom + dpf(10f), mx + dpf(10f), pill.bottom + dpf(14f), dpf(2f), dpf(2f), p)
            postInvalidateOnAnimation()
        }

        override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
            if (e.actionMasked == android.view.MotionEvent.ACTION_UP) {
                val sd = if (e.x < width / 2f) 0 else 1
                if (sd != side) { side = sd; onSide?.invoke(sd); restart() }
            }
            return true
        }
    }

    /** Pictogramme d'une variante du côté droit. */
    inner class VariantIcon(ctx: Context, private val v: Int, private val col: Int) : View(ctx) {
        private val painter = IconPainter(ctx)
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val tp = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = fMedium; textAlign = Paint.Align.CENTER }
        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat(); val s = dpf(28f)
            val x = (w - s) / 2; val y = (h - s) / 2
            tp.color = col; tp.textSize = dpf(16f)
            when (v) {
                EventStyle.R_DEFAULT -> c.drawText("Auto", w / 2, h / 2 + dpf(6f), tp)
                EventStyle.R_BATT_V -> painter.drawRes(c, R.drawable.ms_battery_4, x, y, s, col)
                EventStyle.R_BATT_H -> painter.battery(c, x, y + s * 0.25f, s, s * 0.5f, 60, col)
                EventStyle.R_PERCENT -> c.drawText("50%", w / 2, h / 2 + dpf(6f), tp)
                EventStyle.R_RING -> {
                    p.style = Paint.Style.STROKE; p.strokeWidth = dpf(3f); p.strokeCap = Paint.Cap.ROUND
                    p.color = Color.argb(70, Color.red(col), Color.green(col), Color.blue(col))
                    c.drawCircle(w / 2, h / 2, s / 2.4f, p)
                    p.color = col
                    c.drawArc(w / 2 - s / 2.4f, h / 2 - s / 2.4f, w / 2 + s / 2.4f, h / 2 + s / 2.4f, -90f, 240f, false, p)
                }
                EventStyle.R_CHECK -> painter.drawRes(c, R.drawable.ms_check_circle, x, y, s, col)
                EventStyle.R_SMILE -> painter.drawRes(c, R.drawable.ms_g_mood, x, y, s, col)
                EventStyle.R_TEXT -> c.drawText("Aa", w / 2, h / 2 + dpf(6f), tp)
                EventStyle.R_NONE -> painter.drawRes(c, R.drawable.ms_g_do_not_disturb_on, x, y, s, col)
                EventStyle.R_CROSS -> painter.drawRes(c, R.drawable.ms_close, x, y, s, col)
                EventStyle.R_LOCK -> painter.drawRes(c, R.drawable.ms_lock_open, x, y, s, col)
            }
        }
    }

    /** Pictogramme d'une forme d'icône. */
    inner class ShapeIcon(ctx: Context, private val shapeId: Int, private val col: Int) : View(ctx) {
        private val renderer = ActRenderer(ctx)
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = android.graphics.Path()
        override fun onDraw(c: Canvas) {
            val s = dpf(30f)
            renderer.shapePath(path, shapeId, (width - s) / 2, (height - s) / 2, s)
            p.color = col
            c.drawPath(path, p)
        }
    }

    /** Pictogramme d'une animation d'entrée (image figée de l'effet). */
    inner class EntryIcon(ctx: Context, private val entry: Int, private val col: Int) : View(ctx) {
        private val renderer = ActRenderer(ctx)
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            val pw = dpf(34f); val ph = dpf(16f)
            c.save()
            c.translate((width - pw) / 2, (height - ph) / 2)
            if (entry == 0) {
                p.style = Paint.Style.STROKE; p.strokeWidth = dpf(2f); p.color = col
                c.drawCircle(pw / 2, ph / 2, dpf(11f), p)
                c.drawLine(pw / 2 - dpf(8f), ph / 2 + dpf(8f), pw / 2 + dpf(8f), ph / 2 - dpf(8f), p)
            } else {
                val a = Act(Act.Icon.BOLT, col, entry = entry, start = 0)
                val frame = when (entry) { 1 -> 420L; 2 -> 520L; 3 -> 300L; else -> 650L }
                renderer.drawEntry(c, a, pw, ph, ph / 2, frame)
                p.style = Paint.Style.FILL; p.color = col
                c.drawRoundRect(0f, 0f, pw, ph, ph / 2, ph / 2, p)
            }
            c.restore()
        }
    }

    // ================================================================ plusieurs cartes actives

    private val cardNames = mapOf("call" to "Appel", "timer" to "Minuteur", "progress" to "Progression",
        "music" to "Lecteur média", "charge" to "Charge")
    private val cardIcons = mapOf("call" to R.drawable.ms_call, "timer" to R.drawable.ms_timer,
        "progress" to R.drawable.ms_download, "music" to R.drawable.ms_play_arrow, "charge" to R.drawable.ms_bolt)
    private val cardTints = mapOf("call" to 0xFF5BD68AL, "timer" to 0xFFFFB86BL, "progress" to 0xFF6FA8FFL,
        "music" to 0xFFFF8FB1L, "charge" to 0xFF5BD68AL)

    private fun buildMulti() {
        subPage("Plusieurs cartes", "Quand plusieurs choses sont en cours en même temps (musique + minuteur…).")
        val box = card(28f).apply { setPadding(dp(16), dp(16), dp(16), dp(16)) }
        val desc = text("", 15f, cOnVariant, fRegular).apply { setPadding(dp(4), dp(12), dp(4), 0) }
        val descs = listOf(
            "La première carte dans la pilule, la deuxième dans une petite bulle à droite. Touche la bulle pour les échanger.",
            "Les cartes s'affichent à tour de rôle, toutes les 5 secondes.",
            "Seule la carte la plus prioritaire s'affiche.",
        )
        box.addView(toggleGroup(listOf("Bulle", "Alterner", "Une seule"), Prefs.multi(this)) {
            sp().edit().putInt(Prefs.MULTI, it).apply(); desc.text = descs[it]; IslandBus.preview(0)
        }, full())
        desc.text = descs[Prefs.multi(this).coerceIn(0, 2)]
        box.addView(desc)
        page.addView(box, full())

        section("Ordre de priorité")
        page.addView(text("La carte du haut passe en premier.", 15f, cOnVariant, fRegular).apply { setPadding(dp(16), 0, dp(16), dp(10)) })
        val order = Prefs.cardOrder(this).toMutableList()
        group(*order.mapIndexed { i, k ->
            val r = row()
            r.addView(badge(cardIcons[k]!!, cardTints[k]!!), LinearLayout.LayoutParams(dp(52), dp(52)))
            r.addView(texts(cardNames[k]!!, "${i + 1}"), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val up = iconButton(R.drawable.ms_expand) {
                if (i > 0) { java.util.Collections.swap(order, i, i - 1); Prefs.setCardOrder(this, order); IslandBus.preview(0); buildMulti() }
            }.apply { rotation = 180f; alpha = if (i > 0) 1f else 0.3f }
            val down = iconButton(R.drawable.ms_expand) {
                if (i < order.size - 1) { java.util.Collections.swap(order, i, i + 1); Prefs.setCardOrder(this, order); IslandBus.preview(0); buildMulti() }
            }.apply { alpha = if (i < order.size - 1) 1f else 0.3f }
            r.addView(up, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(6) })
            r.addView(down, LinearLayout.LayoutParams(dp(44), dp(44)))
            r
        }.toTypedArray())
    }

    // ================================================================ choix d'une action de geste

    private fun subPage(title: String, hint: String?, onBack: () -> Unit = { show(0) }) {
        page.removeAllViews()
        refreshers.clear()
        toolbar.visibility = View.GONE
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        bar.addView(iconButton(R.drawable.ms_arrow_back) { onBack() }, LinearLayout.LayoutParams(dp(48), dp(48)))
        bar.addView(text(title, 26f, cOnSurface, fMedium).apply { setPadding(dp(14), 0, 0, 0) })
        page.addView(bar)
        if (hint != null) page.addView(text(hint, 15f, cOnVariant, fRegular).apply { setPadding(dp(4), dp(16), dp(4), dp(12)) })
        scroll.scrollTo(0, 0)
    }

    private fun buildGesturePicker(g: Gestures.Gesture) {
        subPage(g.label, "Que doit faire la pilule fermée ?")
        val current = Gestures.action(this, g.key)
        group(*Gestures.actions.map { a ->
            val r = row()
            r.addView(badge(a.icon, if (a.id == current) 0xFFFFB86B else 0xFF9AA4B2), LinearLayout.LayoutParams(dp(52), dp(52)))
            r.addView(texts(a.label, if (a.id == Gestures.APP && current == Gestures.APP) Gestures.describe(this, g.key) else null),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (a.id == current) r.addView(ImageView(this).apply {
                setImageResource(R.drawable.ms_check_circle)
                imageTintList = ColorStateList.valueOf(cPrimary)
            }, LinearLayout.LayoutParams(dp(28), dp(28)))
            r.setOnClickListener {
                if (a.id == Gestures.APP) buildAppPicker(g)
                else { Gestures.set(this, g.key, a.id); show(0) }
            }
            r
        }.toTypedArray())
    }

    private fun buildAppPicker(g: Gestures.Gesture) {
        subPage("Choisir une appli", "${g.label} ouvrira cette appli.")
        val loading = text("Chargement…", 15f, cOnVariant, fRegular).apply { setPadding(dp(4), 0, 0, 0) }
        page.addView(loading)
        Thread {
            val pm = packageManager
            val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { it.activityInfo.applicationInfo }
                .distinctBy { it.packageName }
                .map { Triple(it.packageName, pm.getApplicationLabel(it).toString(), it) }
                .sortedBy { it.second.lowercase() }
            main.post {
                if (toolbar.visibility == View.VISIBLE) return@post
                page.removeView(loading)
                group(*apps.map { (pkg, label, info) ->
                    val r = row()
                    r.addView(ImageView(this).apply {
                        try { setImageDrawable(pm.getApplicationIcon(info)) } catch (_: Exception) {}
                    }, LinearLayout.LayoutParams(dp(40), dp(40)))
                    r.addView(text(label, 17f, cOnSurface, fMedium).apply {
                        maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(16), 0, dp(8), 0)
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    r.setOnClickListener { Gestures.set(this, g.key, Gestures.APP, pkg); show(0) }
                    r
                }.toTypedArray())
            }
        }.start()
    }

    // ================================================================ liste des applis

    private fun buildApps() {
        page.removeAllViews()
        refreshers.clear()
        toolbar.visibility = View.GONE
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        bar.addView(iconButton(R.drawable.ms_arrow_back) { show(0) }, LinearLayout.LayoutParams(dp(48), dp(48)))
        bar.addView(text("Applis", 26f, cOnSurface, fMedium).apply { setPadding(dp(14), 0, 0, 0) })
        page.addView(bar)
        page.addView(text("Choisis les applis dont les notifications s'affichent dans la pilule.", 15f, cOnVariant, fRegular)
            .apply { setPadding(dp(4), dp(16), dp(4), dp(12)) })
        val loading = text("Chargement…", 15f, cOnVariant, fRegular).apply { setPadding(dp(4), 0, 0, 0) }
        page.addView(loading)

        Thread {
            val pm = packageManager
            val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { it.activityInfo.applicationInfo }
                .distinctBy { it.packageName }
                .filter { it.packageName != packageName }
                .map { Triple(it.packageName, pm.getApplicationLabel(it).toString(), it) }
                .sortedBy { it.second.lowercase() }
            main.post {
                if (toolbar.visibility == View.VISIBLE) return@post
                page.removeView(loading)
                val blocked = Prefs.blocked(this)
                val rows = apps.map { (pkg, label, info) ->
                    val r = row()
                    r.addView(ImageView(this).apply {
                        try { setImageDrawable(pm.getApplicationIcon(info)) } catch (_: Exception) {}
                    }, LinearLayout.LayoutParams(dp(40), dp(40)))
                    r.addView(text(label, 17f, cOnSurface, fMedium).apply {
                        maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(16), 0, dp(8), 0)
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    val sw = materialSwitch(pkg !in blocked) { on -> Prefs.setBlocked(this, pkg, !on) }
                    r.addView(sw)
                    r.setOnClickListener { sw.isChecked = !sw.isChecked }
                    r
                }
                group(*rows.toTypedArray())
            }
        }.start()
    }

    // ================================================================ Apparence

    private fun buildLook() {
        topBar("Apparence")

        section("Aperçu")
        val pv = PreviewView(this)
        preview = pv
        val box = card(28f).apply { setPadding(dp(12), dp(12), dp(12), dp(12)) }
        box.addView(pv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(150)))
        box.addView(toggleGroup(listOf("Repos", "Mini", "Ouvert"), 0) { i ->
            pv.state = i; pv.invalidate(); IslandBus.preview(i)
        }, full().apply { topMargin = dp(12) })
        page.addView(box, full())

        section("Au repos")
        val idle = card(28f).apply { setPadding(dp(16), dp(16), dp(16), dp(16)) }
        idle.addView(text("Quand rien n'est en cours", 15f, cOnVariant, fRegular))
        idle.addView(toggleGroup(listOf("Pilule", "Point", "Masquée"), Prefs.idleStyle(this)) {
            sp().edit().putInt(Prefs.IDLE_STYLE, it).apply(); IslandBus.preview(0)
        }, full().apply { topMargin = dp(10) })
        page.addView(idle, full())

        section("Caméra")
        page.addView(text("Place la pilule pile sur le trou de la caméra.", 15f, cOnVariant, fRegular)
            .apply { setPadding(dp(16), 0, dp(16), dp(10)) })
        group(
            sliderRow("Position X", Prefs.X, -160, 160, Prefs.offsetX(this), 1, R.drawable.ms_chevron_left, R.drawable.ms_chevron_right),
            sliderRow("Position Y", Prefs.Y, 0, 120, Prefs.offsetY(this), 1, R.drawable.ms_remove, R.drawable.ms_add),
            sliderRow("Largeur", Prefs.W, 20, 260, Prefs.width(this), 1, R.drawable.ms_remove, R.drawable.ms_add),
            sliderRow("Hauteur", Prefs.H, 18, 60, Prefs.height(this), 1, R.drawable.ms_remove, R.drawable.ms_add),
        )

        section("Fond de la pilule")
        val bgBox = card(28f).apply { setPadding(dp(16), dp(16), dp(16), dp(16)) }
        bgBox.addView(text("Couleur", 18f, cPrimary, fMedium))
        bgBox.addView(colorChips(Prefs.BG_NAMES.indices.map { i -> previewBg(i) }, Prefs.sp(this).getInt(Prefs.BG_COLOR, 0), Prefs.BG_NAMES) {
            sp().edit().putInt(Prefs.BG_COLOR, it).apply(); IslandBus.preview(1)
        }, full().apply { topMargin = dp(10) })
        bgBox.addView(text("Contour", 18f, cPrimary, fMedium).apply { setPadding(0, dp(18), 0, 0) })
        bgBox.addView(toggleGroup(listOf("Aucun", "Fin", "Épais"), Prefs.border(this)) {
            sp().edit().putInt(Prefs.BORDER, it).apply(); IslandBus.preview(1)
        }, full().apply { topMargin = dp(10) })
        page.addView(bgBox, full())
        page.addView(View(this), LinearLayout.LayoutParams(1, dp(3)))
        group(
            sliderRow("Opacité", Prefs.OPACITY, 30, 100, Prefs.opacity(this), 5, R.drawable.ms_remove, R.drawable.ms_add, "%"),
            toggle(R.drawable.ms_g_sunny, 0xFFFFD60A, "Halo lumineux", "Lueur douce autour de la pilule", Prefs.GLOW, def = false) { IslandBus.preview(1) },
            toggle(R.drawable.ms_touch_app, 0xFF6FA8FF, "Effet au toucher", "La pilule s'enfonce quand tu appuies", Prefs.TOUCH_FX),
        )

        section("Pilule ouverte")
        group(sliderRow("Taille", Prefs.SCALE, 70, 130, Prefs.scale(this), 5, R.drawable.ms_remove, R.drawable.ms_add, "%"))

        section("Animations")
        val anim = card(28f).apply { setPadding(dp(16), dp(16), dp(16), dp(16)) }
        anim.addView(text("Style d'ouverture", 18f, cPrimary, fMedium))
        anim.addView(toggleGroup(listOf("Fruit", "Robot"), Prefs.animStyle(this)) {
            sp().edit().putInt(Prefs.ANIM_STYLE, it).apply(); testAnimation()
        }, full().apply { topMargin = dp(10) })
        anim.addView(text("Rebond", 18f, cPrimary, fMedium).apply { setPadding(0, dp(18), 0, 0) })
        anim.addView(toggleGroup(listOf("Aucun", "Normal", "Fort", "Max"), Prefs.bounce(this)) {
            sp().edit().putInt(Prefs.BOUNCE, it).apply(); testAnimation()
        }, full().apply { topMargin = dp(10) })
        page.addView(anim, full())
        page.addView(View(this), LinearLayout.LayoutParams(1, dp(3)))
        group(sliderRow("Durée", Prefs.ANIM_DUR, 50, 200, Prefs.animDur(this), 10, R.drawable.ms_remove, R.drawable.ms_add, "%"))
        page.addView(filledButton("Animer", R.drawable.ms_visibility) { testAnimation() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(56)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(16) })

        page.addView(View(this), LinearLayout.LayoutParams(1, dp(16)))
        group(toggle(R.drawable.ms_g_self_improvement, 0xFF4FB3A9, "Réduire les animations", "Ouverture rapide, sans rebond", Prefs.REDUCE_ANIM, def = false))

        section("Retour haptique")
        group(toggle(R.drawable.ms_vibration, 0xFFFF8FB1, "Vibrations", "Au toucher de la pilule", Prefs.HAPTICS))
    }

    private fun testAnimation() {
        IslandBus.preview(1)
        main.postDelayed({ IslandBus.preview(2) }, 1400)
        main.postDelayed({ IslandBus.preview(0) }, 3600)
    }

    // ================================================================ Réglages

    private fun buildSettings() {
        topBar("Réglages")
        permissionBanner()

        section("Autorisations")
        group(
            status(R.drawable.ms_touch_app, 0xFF6FA8FF, "Service Island", { isA11yOn() }) {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            },
            status(R.drawable.ms_notifications, 0xFF7FD49B, "Accès aux notifications", { isNotifOn() }) {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            },
            status(R.drawable.ms_bluetooth, 0xFF5EC8D8, "Appareils à proximité", {
                Build.VERSION.SDK_INT < 31 || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
            }) { if (Build.VERSION.SDK_INT >= 31) requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 2) },
            link(R.drawable.ms_info, 0xFF9AA4B2, "Infos de l'appli", "Paramètres restreints, stockage…") {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            },
        )

        section("Rester actif")
        group(
            status(R.drawable.ms_battery_full, 0xFF5BD68A, "Optimisation batterie", {
                getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(packageName) == true
            }, okText = "Désactivée", badText = "À désactiver") {
                val pm = getSystemService(PowerManager::class.java)
                if (pm?.isIgnoringBatteryOptimizations(packageName) == true)
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                else startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            },
            status(R.drawable.ms_replay, 0xFFFFB86B, "Relance automatique", { A11yGuard.canAutoFix(this) },
                okText = "Active", badText = "Via ADB") {},
        )
        if (!A11yGuard.canAutoFix(this)) page.addView(
            text("adb shell pm grant com.henoc.island android.permission.WRITE_SECURE_SETTINGS", 13f, cOnVariant, fRegular)
                .apply { setTextIsSelectable(true); setPadding(dp(16), dp(10), dp(16), 0) })

        section("Mises à jour")
        val u = card(28f).apply { setPadding(dp(16), dp(16), dp(16), dp(16)) }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(badge(R.drawable.ms_update, 0xFF6FA8FF), LinearLayout.LayoutParams(dp(52), dp(52)))
        val st = text("Version ${Updater.currentVersion(this)}", 18f, cOnSurface, fMedium).apply { setPadding(dp(16), 0, 0, 0) }
        top.addView(st, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        u.addView(top)
        val b = filledButton("Rechercher", null) { onUpdateClick() }
        u.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)).apply { topMargin = dp(14) })
        page.addView(u, full())
        updStatus = st; updButton = b
        Updater.available?.let { showAvailable(it) }

        section("Minuteur")
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(5, 25, 50).forEach { m ->
            chips.addView(tonalButton("$m min") { FocusTimer.start(m); IslandBus.timerChanged() },
                LinearLayout.LayoutParams(0, dp(52), 1f).apply { marginEnd = dp(8) })
        }
        chips.addView(tonalButton("Stop") { FocusTimer.stop() }, LinearLayout.LayoutParams(0, dp(52), 1f))
        page.addView(chips, full())
    }

    // ================================================================ mises à jour

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleUpdateIntent()
    }

    private fun handleUpdateIntent() {
        if (intent?.getBooleanExtra(EXTRA_UPDATE, false) == true) {
            intent.removeExtra(EXTRA_UPDATE)
            if (tab != 2) { tab = 2; buildToolbar(); show(2) }
            onUpdateClick(auto = true)
        }
    }

    private fun onUpdateClick(auto: Boolean = false) {
        if (Updater.busy) return
        val r = Updater.available
        if (r == null) {
            updStatus?.text = "Recherche…"
            Updater.check(this) { found ->
                if (found == null) {
                    updStatus?.text = "Version ${Updater.currentVersion(this)} · à jour"
                    updButton?.text = "Rechercher"
                } else showAvailable(found)
                if (found != null && auto) onUpdateClick()
            }
            return
        }
        if (!packageManager.canRequestPackageInstalls()) {
            updStatus?.text = "Autorise l'installation d'applis, puis reviens"
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        updButton?.isEnabled = false
        Updater.install(this, r,
            progress = { p -> updStatus?.text = "Téléchargement · $p %" },
            done = { err ->
                updButton?.isEnabled = true
                updStatus?.text = if (err == null) "Installation…" else "Échec : $err"
            },
        )
    }

    private fun showAvailable(r: Updater.Release) {
        updStatus?.text = "Version ${r.version} disponible"
        updButton?.text = "Installer"
    }

    override fun onResume() {
        super.onResume()
        refreshers.forEach { it() }
        handleUpdateIntent()
        if (A11yGuard.canAutoFix(this) && !IslandService.running) A11yGuard.check(this)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshers.forEach { it() }
    }

    private fun isA11yOn(): Boolean {
        val s = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val me = ComponentName(this, IslandService::class.java)
        return s.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    private fun isNotifOn(): Boolean {
        val s = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        return s.contains(packageName)
    }

    // ================================================================ composants

    private fun shape(color: Int, radiusDp: Float) = GradientDrawable().apply {
        cornerRadius = dpf(radiusDp); setColor(color)
    }

    private fun full() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun text(s: String, size: Float, color: Int, tf: Typeface) = TextView(this).apply {
        text = s; setTextSize(TypedValue.COMPLEX_UNIT_SP, size); setTextColor(color); typeface = tf
    }

    private fun topBar(title: String) {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, 0, dp(4))
        }
        bar.addView(text(title, 30f, cOnSurface, fMedium), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        // Bouton marche : allumé = service Island actif
        val power = ImageView(this).apply {
            setImageResource(R.drawable.ms_power)
            scaleType = ImageView.ScaleType.CENTER
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        refreshers += {
            val on = isA11yOn()
            power.background = shape(if (on) cPrimary else cContainerHigh, 28f)
            power.imageTintList = ColorStateList.valueOf(if (on) cOnPrimary else cOnSurface)
        }
        bar.addView(power, LinearLayout.LayoutParams(dp(56), dp(56)))
        page.addView(bar, full())
    }

    private fun section(title: String) {
        page.addView(text(title, 16f, cPrimary, fMedium).apply { setPadding(dp(16), dp(28), 0, dp(10)) })
    }

    /** Bandeau rouge « autorisation requise », seulement s'il manque quelque chose. */
    private fun permissionBanner() {
        val b = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(18))
            background = shape(cErrorContainer, 28f)
        }
        b.addView(ImageView(this).apply {
            setImageResource(R.drawable.ms_error)
            imageTintList = ColorStateList.valueOf(cOnErrorContainer)
            scaleType = ImageView.ScaleType.CENTER
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(8), 0) }
        col.addView(text("Autorisation requise", 18f, cOnErrorContainer, fMedium))
        val sub = text("", 15f, cOnErrorContainer, fRegular)
        col.addView(sub)
        b.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        b.addView(ImageView(this).apply {
            setImageResource(R.drawable.ms_chevron_right); imageTintList = ColorStateList.valueOf(cOnErrorContainer)
        })
        page.addView(b, full().apply { topMargin = dp(16) })
        refreshers += {
            val a = isA11yOn(); val n = isNotifOn()
            b.visibility = if (a && n) View.GONE else View.VISIBLE
            sub.text = if (!a) "Active le service pour afficher la pilule" else "Pour lire la musique et les notifications"
            b.setOnClickListener {
                startActivity(Intent(if (!a) Settings.ACTION_ACCESSIBILITY_SETTINGS else Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
        }
    }

    private fun card(radius: Float) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = shape(cContainer, radius)
    }

    private fun row() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(16))
        minimumHeight = dp(80)
    }

    /** Liste groupée façon Material 3 Expressive : grands coins aux extrémités, petits entre les lignes. */
    private fun group(vararg rows: View) {
        val big = dpf(28f); val small = dpf(6f)
        rows.forEachIndexed { i, r ->
            val first = i == 0; val last = i == rows.size - 1
            val t = if (first) big else small
            val bo = if (last) big else small
            r.background = GradientDrawable().apply {
                setColor(cContainer)
                cornerRadii = floatArrayOf(t, t, t, t, bo, bo, bo, bo)
            }
            page.addView(r, full().apply { if (!first) topMargin = dp(3) })
        }
    }

    /** Pastille d'icône : teinte harmonisée avec Material You, icône foncée. */
    private fun badge(icon: Int, tint: Long): ImageView {
        val c = MaterialColors.harmonizeWithPrimary(this, tint.toInt())
        return ImageView(this).apply {
            setImageResource(icon)
            scaleType = ImageView.ScaleType.CENTER
            imageTintList = ColorStateList.valueOf(IconBadge.dark(c))
            background = shape(c, 16f)
        }
    }

    /** Pastille qui reflète l'icône / la couleur choisies par l'utilisateur. */
    private fun customBadge(key: String, icon: Int, tint: Long): ImageView {
        val name = EventStyle.iconName(this, key)
        val res = name?.let { EventStyle.resOf(this, it) }?.takeIf { it != 0 } ?: icon
        val col = EventStyle.color(this, key).takeIf { it != 0 }?.toLong()?.and(0xFFFFFFFFL) ?: tint
        return badge(res, col)
    }

    private fun texts(title: String, subtitle: String?): LinearLayout {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), 0, dp(12), 0) }
        col.addView(text(title, 18f, cOnSurface, fMedium))
        if (subtitle != null) col.addView(text(subtitle, 15f, cOnVariant, fRegular))
        return col
    }

    private fun materialSwitch(checked: Boolean, onChange: (Boolean) -> Unit) = MaterialSwitch(this).apply {
        isChecked = checked
        thumbIconDrawable = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_checked), getDrawable(R.drawable.ms_check))
            addState(intArrayOf(), getDrawable(R.drawable.ms_close))
        }
        setOnCheckedChangeListener { _, on -> onChange(on) }
    }

    private fun toggle(icon: Int, tint: Long, title: String, subtitle: String, key: String, def: Boolean = true,
                       custom: Boolean = false, after: () -> Unit = {}): View {
        val r = row()
        val b = if (custom) customBadge(key, icon, tint) else badge(icon, tint)
        if (custom) b.setOnClickListener { buildEventEditor(key, title, icon, tint) }
        r.addView(b, LinearLayout.LayoutParams(dp(52), dp(52)))
        r.addView(texts(title, subtitle), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        r.addView(View(this).apply { setBackgroundColor(cOutlineVariant) }, LinearLayout.LayoutParams(dp(1), dp(40)).apply { marginEnd = dp(16) })
        val sw = materialSwitch(Prefs.on(this, key, def)) { on -> sp().edit().putBoolean(key, on).apply(); after() }
        r.addView(sw)
        r.setOnClickListener { sw.isChecked = !sw.isChecked }
        return r
    }

    private fun link(icon: Int, tint: Long, title: String, subtitle: String?, onClick: () -> Unit): View {
        val r = row()
        r.addView(badge(icon, tint), LinearLayout.LayoutParams(dp(52), dp(52)))
        r.addView(texts(title, subtitle), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        r.addView(ImageView(this).apply {
            setImageResource(R.drawable.ms_chevron_right)
            imageTintList = ColorStateList.valueOf(cOnVariant)
            scaleType = ImageView.ScaleType.CENTER
            background = shape(cContainerHighest, 20f)
        }, LinearLayout.LayoutParams(dp(40), dp(40)))
        r.setOnClickListener { onClick() }
        return r
    }

    private fun status(icon: Int, tint: Long, title: String, ok: () -> Boolean,
                       okText: String = "Activé", badText: String = "À activer", onClick: () -> Unit): View {
        val r = row()
        r.addView(badge(icon, tint), LinearLayout.LayoutParams(dp(52), dp(52)))
        r.addView(texts(title, null), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val pill = text("", 14f, cOnSurface, fMedium).apply { setPadding(dp(14), dp(8), dp(14), dp(8)) }
        r.addView(pill)
        r.setOnClickListener { onClick() }
        refreshers += {
            val good = ok()
            pill.text = if (good) okText else badText
            pill.setTextColor(if (good) cOnSecondaryContainer else cOnErrorContainer)
            pill.background = shape(if (good) cSecondaryContainer else cErrorContainer, 18f)
        }
        return r
    }

    private fun iconButton(icon: Int, onClick: () -> Unit) = ImageView(this).apply {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(cOnSurface)
        scaleType = ImageView.ScaleType.CENTER
        background = shape(cContainerHighest, 28f)
        setOnClickListener { onClick() }
    }

    private fun filledButton(label: String, icon: Int?, onClick: () -> Unit) = MaterialButton(this).apply {
        text = label; isAllCaps = false; typeface = fMedium
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        cornerRadius = dp(28)
        insetTop = 0; insetBottom = 0
        setPadding(dp(28), 0, dp(28), 0)
        if (icon != null) { setIconResource(icon); iconPadding = dp(10); iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START }
        setOnClickListener { onClick() }
    }

    private fun tonalButton(label: String, onClick: () -> Unit) = MaterialButton(this).apply {
        text = label; isAllCaps = false; typeface = fMedium
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        cornerRadius = dp(26)
        insetTop = 0; insetBottom = 0
        backgroundTintList = ColorStateList.valueOf(cSecondaryContainer)
        setTextColor(cOnSecondaryContainer)
        setOnClickListener { onClick() }
    }

    /** Boutons segmentés Material (un seul choix). */
    private fun toggleGroup(options: List<String>, selected: Int, onSelect: (Int) -> Unit): MaterialButtonToggleGroup {
        val g = MaterialButtonToggleGroup(this).apply { isSingleSelection = true; isSelectionRequired = true }
        val ids = options.map { View.generateViewId() }
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        val checkedBg = ColorStateList(states, intArrayOf(cSecondaryContainer, Color.TRANSPARENT))
        val checkedFg = ColorStateList(states, intArrayOf(cOnSecondaryContainer, cOnSurface))
        options.forEachIndexed { i, o ->
            val b = MaterialButton(this, null, M.attr.materialButtonOutlinedStyle).apply {
                id = ids[i]; text = o; isAllCaps = false; typeface = fMedium
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                backgroundTintList = checkedBg
                setTextColor(checkedFg)
                strokeColor = ColorStateList.valueOf(cOutlineVariant)
                insetTop = 0; insetBottom = 0
                minHeight = dp(48)
            }
            g.addView(b, LinearLayout.LayoutParams(0, dp(48), 1f))
        }
        if (selected in ids.indices) g.check(ids[selected])
        g.addOnButtonCheckedListener { _, id, isChecked -> if (isChecked) onSelect(ids.indexOf(id)) }
        return g
    }

    private fun previewBg(i: Int): Int = Prefs.bgColorAt(this, i)

    /** Rangée de pastilles de couleur défilante (option : nom sous chaque pastille, 1re = « auto »). */
    private fun colorChips(colors: List<Int>, selected: Int, names: List<String>?, autoFirst: Boolean = false, onPick: (Int) -> Unit): View {
        val hs = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val rowL = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        hs.addView(rowL)
        var current = selected
        val rings = mutableListOf<View>()
        fun paint() = rings.forEachIndexed { i, v ->
            (v.background as GradientDrawable).setStroke(dp(3), if (i == current) cPrimary else Color.TRANSPARENT)
        }
        colors.forEachIndexed { i, col ->
            val cell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(4), 0, dp(4), 0) }
            val dot = FrameLayout(this).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.TRANSPARENT) }
                setPadding(dp(5), dp(5), dp(5), dp(5))
                addView(View(this@MainActivity).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL; setColor(col); setStroke(dp(1), cOutlineVariant)
                    }
                }, FrameLayout.LayoutParams(dp(38), dp(38)))
                if (autoFirst && i == 0) addView(text("A", 15f, IconBadge.dark(col), fMedium).apply { gravity = Gravity.CENTER },
                    FrameLayout.LayoutParams(dp(38), dp(38)))
                setOnClickListener { current = i; paint(); onPick(i) }
            }
            rings += dot
            cell.addView(dot, LinearLayout.LayoutParams(dp(48), dp(48)))
            if (names != null) cell.addView(text(names[i], 12f, cOnVariant, fRegular).apply { setPadding(0, dp(4), 0, 0) })
            rowL.addView(cell)
        }
        paint()
        return hs
    }

    /** Titre + valeur, puis un curseur Material entre deux boutons ronds. */
    private fun sliderRow(title: String, key: String, min: Int, max: Int, value: Int, step: Int,
                          minusIcon: Int, plusIcon: Int, unit: String = ""): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(12)) }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM; setPadding(dp(4), 0, 0, 0) }
        head.addView(text(title, 18f, cPrimary, fMedium))
        val valueTv = text("", 16f, cOnVariant, fMedium).apply { setPadding(dp(10), 0, 0, 0) }
        head.addView(valueTv)
        box.addView(head)

        val v0 = (min + ((value.coerceIn(min, max) - min) / step) * step).toFloat()
        val slider = Slider(this).apply {
            valueFrom = min.toFloat(); valueTo = max.toFloat(); stepSize = step.toFloat(); this.value = v0
            labelBehavior = LabelFormatter.LABEL_GONE
            isTickVisible = (max - min) / step <= 30
        }
        fun show(v: Int) { valueTv.text = if (unit.isEmpty()) "$v" else "$v$unit" }
        show(v0.toInt())
        slider.addOnChangeListener { _, v, fromUser ->
            show(v.toInt())
            if (fromUser) { sp().edit().putInt(key, v.toInt()).apply(); if (key != Prefs.SCALE) IslandBus.preview(0) }
        }
        fun nudge(d: Int) {
            val nv = (slider.value + d * step).coerceIn(min.toFloat(), max.toFloat())
            slider.value = nv
            sp().edit().putInt(key, nv.toInt()).apply()
            if (key == Prefs.SCALE) IslandBus.preview(2) else IslandBus.preview(0)
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, 0) }
        row.addView(iconButton(minusIcon) { nudge(-1) }, LinearLayout.LayoutParams(dp(56), dp(56)))
        row.addView(slider, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(iconButton(plusIcon) { nudge(1) }, LinearLayout.LayoutParams(dp(56), dp(56)))
        box.addView(row)
        return box
    }

    // ================================================================ aperçu dessiné

    /** Aperçu : le haut d'un écran avec la caméra et la pilule, à l'échelle, selon les réglages. */
    inner class PreviewView(ctx: Context) : View(ctx) {
        var state = 0
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            p.color = cContainerHighest
            c.drawRoundRect(0f, 0f, w, h, dpf(24f), dpf(24f), p)
            val k = w / resources.displayMetrics.widthPixels.toFloat()
            val d = resources.displayMetrics.density
            val pw = Prefs.width(context) * d * k
            val ph = Prefs.height(context) * d * k
            val cx = w / 2f + Prefs.offsetX(context) * d * k
            val top = Prefs.offsetY(context) * d * k
            val sc = Prefs.scale(context) / 100f
            val (rw, rh) = when (state) {
                1 -> (pw + 118 * d * k) to ph
                2 -> (352 * d * k * sc).coerceAtMost(w - dpf(16f)) to (168 * d * k * sc).coerceAtMost(h - top - dpf(6f))
                else -> pw to ph
            }
            p.color = Color.argb(Prefs.opacity(context) * 255 / 100, 0, 0, 0)
            val r = RectF(cx - rw / 2f, top, cx + rw / 2f, top + rh)
            val rad = minOf(rh / 2f, 40 * d * k)
            c.drawRoundRect(r, rad, rad, p)
            p.color = 0xFF3A3A3D.toInt()
            c.drawCircle(cx, top + ph / 2f, ph * 0.26f, p)
        }
    }
}

/** Petite vue d'icône (utilisée ailleurs) + utilitaires de couleur des pastilles. */
class IconBadge(
    context: Context,
    private val icon: Act.Icon,
    private val iconColor: Int,
    private val bgColor: Int,
    private val iconScale: Float,
) : View(context) {
    private val painter = IconPainter(context)
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG)

    companion object {
        private fun mix(a: Int, b: Int, t: Float) = Color.rgb(
            (Color.red(a) * (1 - t) + Color.red(b) * t).toInt(),
            (Color.green(a) * (1 - t) + Color.green(b) * t).toInt(),
            (Color.blue(a) * (1 - t) + Color.blue(b) * t).toInt(),
        )
        fun pastel(tint: Int) = mix(mix(tint, 0xFF9AA0A8.toInt(), 0.25f), Color.WHITE, 0.30f)
        fun dark(tint: Int) = mix(tint, 0xFF101114.toInt(), 0.80f)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (Color.alpha(bgColor) > 0) {
            bg.color = bgColor
            c.drawRoundRect(0f, 0f, w, h, w * 0.34f, w * 0.34f, bg)
        }
        val s = minOf(w, h) * iconScale
        painter.icon(c, icon, (w - s) / 2f, (h - s) / 2f, s, iconColor)
    }
}
