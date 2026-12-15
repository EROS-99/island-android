package com.henoc.island

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

/** Réglages d'Island : 3 onglets (Événements, Apparence, Réglages) façon Material. */
class MainActivity : Activity() {

    companion object { const val EXTRA_UPDATE = "update" }

    // ---- palette
    private val bg = 0xFF111317.toInt()
    private val card = 0xFF1F2227.toInt()
    private val card2 = 0xFF2A2E35.toInt()
    private val grey = 0xFF9AA0A8.toInt()
    private val accent = 0xFFFF9F0A.toInt()
    private val textC = 0xFFECEEF1.toInt()

    private val main = Handler(Looper.getMainLooper())
    private lateinit var scroll: ScrollView
    private lateinit var page: LinearLayout
    private lateinit var nav: LinearLayout
    private var tab = 0
    private val refreshers = mutableListOf<() -> Unit>()

    private var updStatus: TextView? = null
    private var updButton: Button? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun dpf(v: Float) = v * resources.displayMetrics.density
    private fun sp() = Prefs.sp(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg

        val root = FrameLayout(this).apply { setBackgroundColor(bg) }
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(44), dp(18), dp(120))
        }
        scroll = ScrollView(this).apply { addView(page); isVerticalScrollBarEnabled = false }
        root.addView(scroll)

        nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = rounded(card2, 36)
            elevation = dpf(8f)
        }
        root.addView(nav, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
        ).apply { bottomMargin = dp(22) })
        setContentView(root)

        tab = savedInstanceState?.getInt("tab") ?: 0
        buildNav()
        show(tab)

        // Notifications (alerte « Island désactivé ») + Bluetooth (nom et batterie des écouteurs)
        val wanted = buildList {
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
        }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (wanted.isNotEmpty()) requestPermissions(wanted.toTypedArray(), 1)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", tab)
    }

    // ================================================================ navigation

    private fun buildNav() {
        nav.removeAllViews()
        val items = listOf(Act.Icon.PAINT to "Événements", Act.Icon.SLIDERS to "Apparence", Act.Icon.GEAR to "Réglages")
        items.forEachIndexed { i, (icon, label) ->
            val active = i == tab
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(10), dp(if (active) 18 else 16), dp(10))
                background = if (active) rounded(accent, 28) else null
                addView(IconBadge(this@MainActivity, icon, if (active) Color.BLACK else textC, Color.TRANSPARENT, 1f),
                    LinearLayout.LayoutParams(dp(24), dp(24)))
                if (active) addView(TextView(this@MainActivity).apply {
                    text = label; setTextColor(Color.BLACK); textSize = 14f; typeface = Typeface.DEFAULT_BOLD
                    setPadding(dp(8), 0, 0, 0)
                })
                setOnClickListener { if (tab != i) { tab = i; buildNav(); show(i) } }
            }
            nav.addView(item, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (i > 0) marginStart = dp(4)
            })
        }
    }

    private fun show(i: Int) {
        page.removeAllViews()
        refreshers.clear()
        updStatus = null; updButton = null
        nav.visibility = View.VISIBLE
        when (i) {
            0 -> buildEvents()
            1 -> buildLook()
            else -> buildSettings()
        }
        scroll.scrollTo(0, 0)
        refreshers.forEach { it() }
    }

    // ================================================================ onglet Événements

    private fun buildEvents() {
        header("Événements", "Ce que la pilule affiche, et quand.")

        section("Mini-événements", "Petites pastilles qui s'affichent quelques secondes.")
        toggleRow(Act.Icon.BOLT, Act.GREEN, "Charge branchée", "Quand tu branches le chargeur", Prefs.EV_CHARGE_ON)
        toggleRow(Act.Icon.BOLT, Act.GREY, "Charge débranchée", "Quand tu débranches le chargeur", Prefs.EV_CHARGE_OFF)
        toggleRow(Act.Icon.EARBUDS, Act.BLUE, "Appareil audio connecté", "Écouteurs, casque, enceinte, avec leur batterie", Prefs.EV_BT_ON)
        toggleRow(Act.Icon.EARBUDS, Act.GREY, "Appareil audio déconnecté", "Quand il se déconnecte", Prefs.EV_BT_OFF)
        toggleRow(Act.Icon.WIFI, Act.BLUE, "Wi‑Fi", "Connexion et déconnexion", Prefs.EV_WIFI)
        toggleRow(Act.Icon.BELL, accent, "Sonnerie, vibreur, silencieux", "Quand le mode sonore change", Prefs.EV_RINGER)
        toggleRow(Act.Icon.MOON, Act.PURPLE, "Ne pas déranger", "Activation et désactivation", Prefs.EV_DND)
        toggleRow(Act.Icon.FACE, 0xFF64D2FF.toInt(), "Déverrouillage", "Visage et cadenas à l'allumage de l'écran", Prefs.EV_UNLOCK)
        toggleRow(Act.Icon.BATTERY, Act.RED, "Batterie faible", "À 20 %, 10 % et 5 %", Prefs.EV_BATT_LOW)

        section("Cartes dynamiques", "Restent affichées tant que l'activité dure.")
        toggleRow(Act.Icon.MUSIC, 0xFFFF6482.toInt(), "Lecteur média", "Pochette et égaliseur pendant la musique", Prefs.CARD_MEDIA) { IslandBus.preview(0) }
        toggleRow(Act.Icon.TIMER, accent, "Minuteur focus", "Temps restant pendant le minuteur", Prefs.CARD_TIMER) { IslandBus.preview(0) }
        toggleRow(Act.Icon.BOLT, Act.GREEN, "Charge en cours", "Éclair animé tant que le téléphone charge", Prefs.CARD_CHARGE) { IslandBus.preview(0) }

        section("Notifications", "Les notifications des applis, dans la pilule.")
        toggleRow(Act.Icon.BELL_RING, Act.GREEN, "Notifications dans Island", "Affiche les nouveaux messages dans la pilule", Prefs.NOTIFS) {
            HeadsUp.apply(this)
        }
        toggleRow(Act.Icon.BELL_OFF, Act.GREY, "Masquer les bannières du système", "Seule Island s'affiche, les notifs restent dans le volet", Prefs.HIDE_HEADSUP) {
            HeadsUp.apply(this)
        }
        val hidden = Prefs.blocked(this).size
        navRow(Act.Icon.APPS, Act.BLUE, "Choisir les applis",
            if (hidden == 0) "Toutes les applis sont affichées" else "$hidden appli${if (hidden > 1) "s" else ""} masquée${if (hidden > 1) "s" else ""}") { buildApps() }
        navRow(Act.Icon.BELL, card2, "Tester une notification", "Affiche un exemple dans la pilule") { IslandBus.preview(3) }
    }

    // ================================================================ liste des applis

    private fun buildApps() {
        page.removeAllViews()
        refreshers.clear()
        nav.visibility = View.GONE
        page.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(IconBadge(this@MainActivity, Act.Icon.BACK, textC, Color.TRANSPARENT, 0.5f).apply {
                background = rounded(card, 24)
                setOnClickListener { show(0) }
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(TextView(this@MainActivity).apply {
                text = "Applis dans Island"; textSize = 24f; setTextColor(textC); typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(14), 0, 0, 0)
            })
        })
        page.addView(caption("Désactive les applis dont tu ne veux pas voir les notifications dans la pilule.").apply {
            setPadding(0, dp(14), 0, dp(10))
        })
        val loading = caption("Chargement des applis…")
        page.addView(loading)

        Thread {
            val pm = packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val apps = pm.queryIntentActivities(intent, 0)
                .map { it.activityInfo.applicationInfo }
                .distinctBy { it.packageName }
                .filter { it.packageName != packageName }
                .map { Triple(it.packageName, pm.getApplicationLabel(it).toString(), it) }
                .sortedBy { it.second.lowercase() }
            main.post {
                if (nav.visibility == View.VISIBLE) return@post   // l'utilisateur est reparti
                page.removeView(loading)
                val blocked = Prefs.blocked(this)
                for ((pkg, label, info) in apps) {
                    val row = rowContainer()
                    row.addView(ImageView(this).apply {
                        try { setImageDrawable(pm.getApplicationIcon(info)) } catch (_: Exception) {}
                    }, LinearLayout.LayoutParams(dp(40), dp(40)))
                    row.addView(TextView(this).apply {
                        text = label; textSize = 16f; setTextColor(textC)
                        maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                        setPadding(dp(14), 0, dp(8), 0)
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    val sw = styledSwitch(pkg !in blocked) { on -> Prefs.setBlocked(this, pkg, !on) }
                    row.addView(sw)
                    row.setOnClickListener { sw.isChecked = !sw.isChecked }
                    page.addView(row, rowParams())
                }
            }
        }.start()
    }

    // ================================================================ onglet Apparence

    private fun buildLook() {
        header("Apparence", "Taille, position et animations de la pilule.")

        section("Aperçu en direct", "Regarde la pilule en haut de l'écran.")
        val box = groupCard()
        box.addView(segmented(listOf("Repos", "Mini", "Ouvert", "Notif"), -1) { IslandBus.preview(it) })
        page.addView(box, rowParams())

        section("Caméra : taille et position", "Recouvre exactement le trou de la caméra.")
        stepSlider("Largeur", Prefs.W, 20, 260, Prefs.width(this), "dp") { IslandBus.preview(0) }
        stepSlider("Hauteur", Prefs.H, 18, 60, Prefs.height(this), "dp") { IslandBus.preview(0) }
        stepSlider("Position horizontale", Prefs.X, -160, 160, Prefs.offsetX(this), "dp") { IslandBus.preview(0) }
        stepSlider("Position verticale", Prefs.Y, 0, 120, Prefs.offsetY(this), "dp") { IslandBus.preview(0) }

        section("Pilule", null)
        stepSlider("Opacité", Prefs.OPACITY, 30, 100, Prefs.opacity(this), "%", 5)
        stepSlider("Taille des panneaux ouverts", Prefs.SCALE, 70, 130, Prefs.scale(this), "%", 5) { IslandBus.preview(2) }

        section("Animations", "Comment la pilule s'ouvre et se ferme.")
        val anim = groupCard()
        anim.addView(label("Style"))
        anim.addView(segmented(listOf("Souple", "Sec"), Prefs.animStyle(this)) {
            sp().edit().putInt(Prefs.ANIM_STYLE, it).apply(); testAnimation()
        })
        anim.addView(label("Rebond").apply { setPadding(0, dp(14), 0, dp(6)) })
        anim.addView(segmented(listOf("Aucun", "Normal", "Fort", "Max"), Prefs.bounce(this)) {
            sp().edit().putInt(Prefs.BOUNCE, it).apply(); testAnimation()
        })
        page.addView(anim, rowParams())
        stepSlider("Durée", Prefs.ANIM_DUR, 50, 200, Prefs.animDur(this), "%", 10)
        page.addView(pillButton("▶  Tester l'animation", accent, Color.BLACK) { testAnimation() }, rowParams().apply { topMargin = dp(10) })

        section("Retour haptique", null)
        toggleRow(Act.Icon.VIBRATE, 0xFFFF6482.toInt(), "Vibrations au toucher", "Petite vibration quand tu touches la pilule", Prefs.HAPTICS)
    }

    private fun testAnimation() {
        IslandBus.preview(1)
        main.postDelayed({ IslandBus.preview(2) }, 1400)
        main.postDelayed({ IslandBus.preview(0) }, 3600)
    }

    // ================================================================ onglet Réglages

    private fun buildSettings() {
        header("Réglages", "Autorisations, fiabilité et mises à jour.")

        section("Autorisations", null)
        statusRow(Act.Icon.FACE, Act.BLUE, "Service Island", { isA11yOn() }, "Actif", "Désactivé — touche pour l'activer") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        statusRow(Act.Icon.BELL, Act.GREEN, "Accès aux notifications", { isNotifOn() }, "Accordé", "Manquant — touche pour l'accorder") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        if (Build.VERSION.SDK_INT >= 31) statusRow(Act.Icon.BLUETOOTH, Act.BLUE, "Appareils à proximité",
            { checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED },
            "Accordé (nom et batterie des écouteurs)", "Touche pour l'accorder") {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 2)
        }
        navRow(Act.Icon.INFO, card2, "Infos de l'appli", "Option grisée ? Menu ⋮ → « Autoriser les paramètres restreints »") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }

        section("Rester actif", null)
        statusRow(Act.Icon.BATTERY, Act.GREEN, "Optimisation batterie", {
            getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(packageName) == true
        }, "Désactivée", "Active — Island peut être coupé. Touche pour corriger") {
            val pm = getSystemService(PowerManager::class.java)
            if (pm?.isIgnoringBatteryOptimizations(packageName) == true)
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            else startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        }
        statusRow(Act.Icon.CHECK, Act.GREEN, "Réactivation automatique", { A11yGuard.canAutoFix(this) },
            "Activée", "Non activée — voir la commande ADB ci-dessous") {}
        page.addView(caption("Commande à lancer une fois depuis le PC (téléphone en USB) :\nadb shell pm grant com.henoc.island android.permission.WRITE_SECURE_SETTINGS")
            .apply { setTextIsSelectable(true); setPadding(dp(4), dp(8), dp(4), 0) })

        section("Mises à jour", null)
        val u = groupCard()
        val st = TextView(this).apply { text = "Version ${Updater.currentVersion(this@MainActivity)}"; textSize = 15f; setTextColor(textC) }
        u.addView(st)
        val b = pillButton("Vérifier les mises à jour", accent, Color.BLACK) { onUpdateClick() }
        u.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(12) })
        page.addView(u, rowParams())
        updStatus = st; updButton = b
        Updater.available?.let { showAvailable(it) }

        section("Minuteur focus", "Aussi disponible dans l'onglet Minuteur de la pilule.")
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(5, 25, 50).forEach { m ->
            row.addView(pillButton("$m min", card2, textC) { FocusTimer.start(m); IslandBus.timerChanged() },
                LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) })
        }
        page.addView(row, rowParams())
        page.addView(pillButton("Arrêter le minuteur", card, textC) { FocusTimer.stop() }, rowParams())

        page.addView(caption("Astuce : touche la pilule pour l'ouvrir. En haut, les onglets Musique, Minuteur, Contrôles et Infos. " +
            "Touche ailleurs ou glisse vers le haut pour la refermer.").apply { setPadding(dp(4), dp(24), dp(4), 0) })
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
            if (tab != 2) { tab = 2; buildNav(); show(2) }
            onUpdateClick(auto = true)
        }
    }

    private fun onUpdateClick(auto: Boolean = false) {
        if (Updater.busy) return
        val r = Updater.available
        if (r == null) {
            updStatus?.text = "Recherche de mise à jour…"
            Updater.check(this) { found ->
                if (found == null) {
                    updStatus?.text = "Version ${Updater.currentVersion(this)} — à jour ✅"
                    updButton?.text = "Vérifier les mises à jour"
                } else showAvailable(found)
                if (found != null && auto) onUpdateClick()
            }
            return
        }
        if (!packageManager.canRequestPackageInstalls()) {
            updStatus?.text = "Autorise Island à installer des applis, puis reviens et touche « Installer »."
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        updButton?.isEnabled = false
        Updater.install(this, r,
            progress = { p -> updStatus?.text = "Téléchargement v${r.version}… $p %" },
            done = { err ->
                updButton?.isEnabled = true
                updStatus?.text = if (err == null) "Installation de la v${r.version}…" else "Échec : $err"
            },
        )
    }

    private fun showAvailable(r: Updater.Release) {
        updStatus?.text = "Nouvelle version v${r.version} disponible" + (if (r.notes.isNotBlank()) "\n" + r.notes.take(300) else "")
        updButton?.text = "Installer la v${r.version}"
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

    private fun rounded(color: Int, radiusDp: Int) = GradientDrawable().apply {
        cornerRadius = dpf(radiusDp.toFloat()); setColor(color)
    }

    private fun header(title: String, subtitle: String) {
        page.addView(TextView(this).apply {
            text = title; textSize = 30f; setTextColor(textC); typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        })
        page.addView(caption(subtitle).apply { setPadding(0, dp(2), 0, dp(4)) })
    }

    private fun section(title: String, hint: String?) {
        page.addView(TextView(this).apply {
            text = title; textSize = 16f; setTextColor(accent); typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(4), dp(26), 0, if (hint == null) dp(8) else dp(2))
        })
        if (hint != null) page.addView(caption(hint).apply { setPadding(dp(4), 0, 0, dp(8)) })
    }

    private fun caption(s: String) = TextView(this).apply { text = s; textSize = 13f; setTextColor(grey) }
    private fun label(s: String) = TextView(this).apply {
        text = s; textSize = 14f; setTextColor(textC); typeface = Typeface.DEFAULT_BOLD; setPadding(0, 0, 0, dp(6))
    }

    private fun rowParams() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        topMargin = dp(6)
    }

    private fun rowContainer() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14), dp(14), dp(14), dp(14))
        background = rounded(card, 22)
    }

    private fun groupCard() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(16))
        background = rounded(card, 22)
    }

    private fun texts(title: String, subtitle: String?): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), 0, dp(10), 0)
        addView(TextView(this@MainActivity).apply { text = title; textSize = 16.5f; setTextColor(textC); typeface = Typeface.DEFAULT_BOLD })
        if (subtitle != null) addView(TextView(this@MainActivity).apply { text = subtitle; textSize = 13.5f; setTextColor(grey) })
    }

    private fun styledSwitch(checked: Boolean, onChange: (Boolean) -> Unit) = Switch(this).apply {
        isChecked = checked
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        thumbTintList = ColorStateList(states, intArrayOf(Color.BLACK, 0xFF8E939B.toInt()))
        trackTintList = ColorStateList(states, intArrayOf(accent, 0xFF3A3F47.toInt()))
        setOnCheckedChangeListener { _, on -> onChange(on) }
    }

    /** Pastille façon Material : fond pastel + icône foncée de la même teinte. */
    private fun badge(icon: Act.Icon, tint: Int) = IconBadge(this, icon, IconBadge.dark(tint), IconBadge.pastel(tint), 0.5f)

    private fun toggleRow(icon: Act.Icon, tint: Int, title: String, subtitle: String, key: String, def: Boolean = true, after: () -> Unit = {}) {
        val row = rowContainer()
        row.addView(badge(icon, tint), LinearLayout.LayoutParams(dp(48), dp(48)))
        row.addView(texts(title, subtitle), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(View(this).apply { setBackgroundColor(0xFF3A3F47.toInt()) }, LinearLayout.LayoutParams(dp(1), dp(32)).apply { marginEnd = dp(12) })
        val sw = styledSwitch(Prefs.on(this, key, def)) { on -> sp().edit().putBoolean(key, on).apply(); after() }
        row.addView(sw)
        row.setOnClickListener { sw.isChecked = !sw.isChecked }
        page.addView(row, rowParams())
    }

    private fun navRow(icon: Act.Icon, tint: Int, title: String, subtitle: String?, onClick: () -> Unit) {
        val row = rowContainer()
        row.addView(if (tint == card2) IconBadge(this, icon, textC, card2, 0.5f) else badge(icon, tint), LinearLayout.LayoutParams(dp(48), dp(48)))
        row.addView(texts(title, subtitle), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(IconBadge(this, Act.Icon.CHEVRON, grey, Color.TRANSPARENT, 1f), LinearLayout.LayoutParams(dp(24), dp(24)))
        row.setOnClickListener { onClick() }
        page.addView(row, rowParams())
    }

    private fun statusRow(icon: Act.Icon, tint: Int, title: String, ok: () -> Boolean, okText: String, badText: String, onClick: () -> Unit) {
        val row = rowContainer()
        val b = badge(icon, tint)
        row.addView(b, LinearLayout.LayoutParams(dp(48), dp(48)))
        val t = texts(title, "")
        row.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val mark = TextView(this).apply { textSize = 20f }
        row.addView(mark)
        row.setOnClickListener { onClick() }
        page.addView(row, rowParams())
        refreshers += {
            val good = ok()
            (t.getChildAt(1) as TextView).apply {
                text = if (good) okText else badText
                setTextColor(if (good) grey else 0xFFFF8A80.toInt())
            }
            mark.text = if (good) "✅" else "❌"
        }
    }

    private fun pillButton(label: String, bgColor: Int, fg: Int, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; textSize = 15f; setTextColor(fg); typeface = Typeface.DEFAULT_BOLD
        background = rounded(bgColor, 24)
        stateListAnimator = null
        minHeight = dp(48)
        setOnClickListener { onClick() }
    }

    /** Sélecteur à segments (comme Repos / Mini / Ouvert). selected = -1 : aucun surligné en permanence. */
    private fun segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = rounded(card2, 22)
        }
        var current = selected
        val views = mutableListOf<TextView>()
        fun paint() = views.forEachIndexed { i, v ->
            val on = i == current
            v.background = if (on) rounded(accent, 18) else null
            v.setTextColor(if (on) Color.BLACK else textC)
        }
        options.forEachIndexed { i, o ->
            val v = TextView(this).apply {
                text = o; textSize = 14.5f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
                setPadding(dp(6), dp(10), dp(6), dp(10))
                setOnClickListener {
                    current = i; paint(); onSelect(i)
                    if (selected == -1) main.postDelayed({ current = -1; paint() }, 900)
                }
            }
            views += v
            bar.addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        paint()
        return bar
    }

    /** Curseur avec boutons − et + pour un réglage précis. */
    private fun stepSlider(title: String, key: String, min: Int, max: Int, value: Int, unit: String, step: Int = 1, after: () -> Unit = {}) {
        val box = groupCard()
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
        head.addView(TextView(this).apply { text = title; textSize = 16f; setTextColor(textC); typeface = Typeface.DEFAULT_BOLD })
        val valueTv = TextView(this).apply { textSize = 15f; setTextColor(grey); setPadding(dp(10), 0, 0, 0) }
        head.addView(valueTv)
        box.addView(head)

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, 0) }
        val bar = SeekBar(this).apply {
            this.min = min; this.max = max; progress = value
            progressTintList = ColorStateList.valueOf(accent)
            thumbTintList = ColorStateList.valueOf(accent)
            progressBackgroundTintList = ColorStateList.valueOf(0xFF4A505A.toInt())
        }
        fun set(v: Int, save: Boolean) {
            val x = v.coerceIn(min, max)
            valueTv.text = "$x $unit"
            if (save) { sp().edit().putInt(key, x).apply(); after() }
        }
        val minus = TextView(this).apply {
            text = "−"; textSize = 22f; setTextColor(textC); gravity = Gravity.CENTER; background = rounded(card2, 22)
            setOnClickListener { bar.progress = (bar.progress - step).coerceAtLeast(min); set(bar.progress, true) }
        }
        val plus = TextView(this).apply {
            text = "+"; textSize = 22f; setTextColor(textC); gravity = Gravity.CENTER; background = rounded(card2, 22)
            setOnClickListener { bar.progress = (bar.progress + step).coerceAtMost(max); set(bar.progress, true) }
        }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                val snapped = if (step > 1) min + ((p - min + step / 2) / step) * step else p
                set(snapped, fromUser)
            }
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })
        row.addView(minus, LinearLayout.LayoutParams(dp(44), dp(44)))
        row.addView(bar, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(plus, LinearLayout.LayoutParams(dp(44), dp(44)))
        box.addView(row)
        set(value, false)
        page.addView(box, rowParams())
    }
}

/** Pastille arrondie avec une icône Material. */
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
        /** Fond doux (teinte éclaircie, un peu désaturée). */
        fun pastel(tint: Int) = mix(mix(tint, 0xFF9AA0A8.toInt(), 0.25f), Color.WHITE, 0.30f)
        /** Icône foncée de la même famille de couleur. */
        fun dark(tint: Int) = mix(tint, 0xFF101114.toInt(), 0.78f)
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
