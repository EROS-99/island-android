package com.henoc.island

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

/** Écran de configuration : autorisations, taille/position de la pilule, minuteur focus. */
class MainActivity : Activity() {

    companion object { const val EXTRA_UPDATE = "update" }

    private lateinit var updStatus: TextView
    private lateinit var guardStatus: TextView
    private lateinit var batteryStatus: TextView
    private lateinit var updButton: Button

    private lateinit var root: LinearLayout
    private lateinit var a11yStatus: TextView
    private lateinit var notifStatus: TextView

    private val bgColor = 0xFF0E0E10.toInt()
    private val card = 0xFF1C1C1E.toInt()
    private val grey = 0xFF98989F.toInt()
    private val orange = 0xFFFF9F0A.toInt()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bgColor
        window.navigationBarColor = bgColor

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(56), dp(20), dp(40))
        }

        root.addView(text("Island", 32f, Color.WHITE, bold = true))
        root.addView(text("Ta Dynamic Island pour Android", 15f, grey))

        // --- Autorisations
        section("Autorisations")
        a11yStatus = text("", 15f, Color.WHITE)
        root.addView(a11yStatus)
        button("Activer le service Island") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        notifStatus = text("", 15f, Color.WHITE)
        root.addView(notifStatus)
        button("Autoriser l'accès aux notifications") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        root.addView(
            text(
                "Option grisée (Android 13+) ? Ouvre « Infos de l'appli » → menu ⋮ en haut à droite → " +
                    "« Autoriser les paramètres restreints », puis réessaie.",
                13f, grey,
            ).apply { setPadding(0, dp(6), 0, dp(4)) }
        )
        button("Infos de l'appli", secondary = true) {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            )
        }

        // --- Fiabilité
        section("Rester actif")
        batteryStatus = text("", 15f, Color.WHITE)
        root.addView(batteryStatus)
        button("Désactiver l'optimisation batterie") {
            val pm = getSystemService(PowerManager::class.java)
            if (pm?.isIgnoringBatteryOptimizations(packageName) == true) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } else {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            }
        }
        guardStatus = text("", 15f, Color.WHITE).apply { setPadding(0, dp(12), 0, dp(4)) }
        root.addView(guardStatus)
        root.addView(
            text(
                "Pour la réactivation automatique, lance une fois depuis ton PC (téléphone en USB, débogage USB activé) :\n" +
                    "adb shell pm grant com.henoc.island android.permission.WRITE_SECURE_SETTINGS",
                13f, grey,
            ).apply { setTextIsSelectable(true) }
        )

        // --- Apparence
        section("Apparence")
        slider("Taille des panneaux ouverts", Prefs.SCALE, 70, 130, Prefs.scale(this), "%")
        slider("Opacité de la pilule", Prefs.OPACITY, 30, 100, Prefs.opacity(this), "%")

        // --- Réglages
        section("Position et taille")
        root.addView(text("Aligne la pilule sur la caméra de ton téléphone.", 13f, grey))
        slider("Largeur", Prefs.W, 60, 240, Prefs.width(this))
        slider("Hauteur", Prefs.H, 22, 52, Prefs.height(this))
        slider("Position verticale", Prefs.Y, 0, 80, Prefs.offsetY(this))
        slider("Décalage horizontal", Prefs.X, -120, 120, Prefs.offsetX(this))

        val sw = Switch(this).apply {
            text = "Afficher les notifications"
            setTextColor(Color.WHITE)
            textSize = 15f
            isChecked = Prefs.notifs(this@MainActivity)
            setPadding(0, dp(12), 0, dp(4))
            setOnCheckedChangeListener { _, on -> Prefs.sp(this@MainActivity).edit().putBoolean(Prefs.NOTIFS, on).apply() }
        }
        root.addView(sw)
        root.addView(Switch(this).apply {
            text = "Masquer les bannières du système (seule Island s'affiche)"
            setTextColor(Color.WHITE)
            textSize = 15f
            isChecked = Prefs.hideHeadsUp(this@MainActivity)
            setPadding(0, dp(12), 0, dp(4))
            setOnCheckedChangeListener { _, on ->
                Prefs.sp(this@MainActivity).edit().putBoolean(Prefs.HIDE_HEADSUP, on).apply()
                HeadsUp.apply(this@MainActivity)
            }
        })
        root.addView(text("Les notifications restent dans le volet. Les anciennes (plus de 5 min) ne s'affichent plus dans Island.", 13f, grey))
        button("Tester une notification", secondary = true) {
            IslandBus.notify(
                NotifInfo(
                    packageName, "Island", "Ça marche ! 🎉",
                    "Voici à quoi ressemble une notification dans Island.",
                    getDrawable(R.drawable.ic_island), null,
                )
            )
        }

        // --- Mises à jour
        section("Mises à jour")
        updStatus = text("Version ${Updater.currentVersion(this)}", 15f, Color.WHITE)
        root.addView(updStatus)
        updButton = makeButton("Vérifier les mises à jour") { onUpdateClick() }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(50)).apply { topMargin = dp(8) }
        }
        root.addView(updButton)

        // --- Focus
        section("Minuteur focus")
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("25 min" to 25, "50 min" to 50, "5 min" to 5).forEach { (label, m) ->
            row.addView(makeButton(label) { FocusTimer.start(m); IslandBus.timerChanged() }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) }
            })
        }
        root.addView(row)
        button("Arrêter le minuteur", secondary = true) { FocusTimer.stop() }

        root.addView(
            text(
                "Astuce : touche la pilule pour l'ouvrir (musique, minuteur, heure et batterie). " +
                    "En haut de la pilule ouverte, touche les onglets Musique, Minuteur, Contrôles ou Infos (ou glisse à gauche/droite). Touche ailleurs ou glisse vers le haut pour la refermer.",
                13f, grey,
            ).apply { setPadding(0, dp(24), 0, 0) }
        )

        // Notifications (alerte « Island désactivé ») + Bluetooth (nom et batterie des écouteurs)
        val wanted = buildList {
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
        }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (wanted.isNotEmpty()) requestPermissions(wanted.toTypedArray(), 1)

        setContentView(ScrollView(this).apply {
            setBackgroundColor(bgColor)
            addView(root)
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleUpdateIntent()
    }

    private fun handleUpdateIntent() {
        if (intent?.getBooleanExtra(EXTRA_UPDATE, false) == true) {
            intent.removeExtra(EXTRA_UPDATE)
            onUpdateClick(auto = true)
        }
    }

    private fun onUpdateClick(auto: Boolean = false) {
        if (Updater.busy) return
        val r = Updater.available
        if (r == null) {
            updStatus.text = "Recherche de mise à jour…"
            Updater.check(this) { found ->
                if (found == null) {
                    updStatus.text = "Version ${Updater.currentVersion(this)} — à jour ✅"
                    updButton.text = "Vérifier les mises à jour"
                } else showAvailable(found)
                if (found != null && auto) onUpdateClick()
            }
            return
        }
        // Autorisation « installer des applis inconnues » (une seule fois)
        if (!packageManager.canRequestPackageInstalls()) {
            updStatus.text = "Autorise Island à installer des applis, puis reviens et touche « Installer »."
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        updButton.isEnabled = false
        Updater.install(this, r,
            progress = { p -> updStatus.text = "Téléchargement v${r.version}… $p %" },
            done = { err ->
                updButton.isEnabled = true
                updStatus.text = if (err == null) "Installation de la v${r.version}…" else "Échec : $err"
            },
        )
    }

    private fun showAvailable(r: Updater.Release) {
        updStatus.text = "Nouvelle version v${r.version} disponible" +
            (if (r.notes.isNotBlank()) "\n" + r.notes.take(300) else "")
        updButton.text = "Installer la v${r.version}"
    }

    override fun onResume() {
        super.onResume()
        if (Updater.available != null && !Updater.busy) showAvailable(Updater.available!!)
        handleUpdateIntent()
        val a11y = isA11yOn()
        val notif = isNotifOn()
        a11yStatus.text = if (a11y) "✅  Service Island actif" else "❌  Service Island désactivé"
        val pm = getSystemService(PowerManager::class.java)
        batteryStatus.text = if (pm?.isIgnoringBatteryOptimizations(packageName) == true)
            "✅  Optimisation batterie désactivée" else "❌  Optimisation batterie active (Island peut être coupé)"
        guardStatus.text = if (A11yGuard.canAutoFix(this))
            "✅  Réactivation automatique activée" else "❌  Réactivation automatique non activée"
        if (A11yGuard.canAutoFix(this) && !IslandService.running) A11yGuard.check(this)
        notifStatus.text = if (notif) "✅  Accès aux notifications accordé" else "❌  Accès aux notifications manquant"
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

    // ---------------------------------------------------------------- UI helpers

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun section(title: String) {
        root.addView(text(title.uppercase(), 13f, orange, bold = true).apply {
            setPadding(0, dp(28), 0, dp(6))
            letterSpacing = 0.08f
        })
    }

    private fun makeButton(label: String, secondary: Boolean = false, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 15f
        setTextColor(if (secondary) Color.WHITE else Color.BLACK)
        background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(if (secondary) card else Color.WHITE)
        }
        stateListAnimator = null
        setOnClickListener { onClick() }
    }

    private fun button(label: String, secondary: Boolean = false, onClick: () -> Unit) {
        root.addView(makeButton(label, secondary, onClick).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(50)).apply {
                topMargin = dp(8)
            }
        })
    }

    private fun slider(label: String, key: String, min: Int, max: Int, value: Int, unit: String = "dp") {
        val lbl = text("$label : $value $unit", 15f, Color.WHITE).apply { setPadding(0, dp(12), 0, 0) }
        root.addView(lbl)
        root.addView(SeekBar(this).apply {
            this.min = min
            this.max = max
            progress = value
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                    lbl.text = "$label : $p $unit"
                    if (fromUser) Prefs.sp(this@MainActivity).edit().putInt(key, p).apply()
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        })
    }
}
