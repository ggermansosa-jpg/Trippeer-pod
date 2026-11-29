package ar.nuezco.tripper.app

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.WindowInsets
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView

/** Single screen, built in code to keep the app free of extra libraries. */
class MainActivity : Activity(), PodController.UiListener {

    private lateinit var status: TextView
    private lateinit var live: TextView
    private lateinit var connectBtn: Button
    private lateinit var pinRow: LinearLayout
    private lateinit var pinInput: EditText
    private lateinit var explorerRow: LinearLayout
    private lateinit var notifWarning: TextView
    private lateinit var log: TextView
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PodController.init(this)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 8, 40, 40) }
        fun header(t: String) = TextView(this).apply {
            text = t; textSize = 16f; setTypeface(typeface, Typeface.BOLD); setPadding(0, 36, 0, 8)
        }

        // Fixed bar at the top: status, connect button and PIN never scroll away.
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(40, 24, 40, 16); setBackgroundColor(0xFF202124.toInt())
        }
        top.addView(TextView(this).apply {
            text = "Tripper Plus"; textSize = 22f; setTypeface(typeface, Typeface.BOLD)
        })
        status = TextView(this).apply { textSize = 16f; setPadding(0, 8, 0, 8) }
        top.addView(status)

        connectBtn = Button(this).apply { textSize = 18f; setOnClickListener { toggleConnect() } }
        top.addView(connectBtn, MATCH_PARENT, WRAP_CONTENT)

        // PIN
        pinRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; visibility = View.GONE }
        pinInput = EditText(this).apply {
            hint = "PIN de 6 dígitos"; inputType = InputType.TYPE_CLASS_NUMBER
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        }
        pinRow.addView(pinInput)
        pinRow.addView(Button(this).apply {
            text = "Enviar"
            setOnClickListener { PodController.submitPin(pinInput.text.toString()); pinInput.setText("") }
        })
        top.addView(pinRow)

        notifWarning = TextView(this).apply {
            text = "⚠ Falta dar acceso a notificaciones para leer las indicaciones de Google Maps / OsmAnd. Tocá acá."
            setTextColor(0xFFFFB300.toInt()); setPadding(0, 16, 0, 0)
            setOnClickListener { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        }
        root.addView(notifWarning)

        live = TextView(this).apply { setPadding(0, 16, 0, 0); typeface = Typeface.MONOSPACE }
        root.addView(live)

        // Idle mode
        root.addView(header("Sin navegación, el Tripper muestra"))
        val idle = RadioGroup(this)
        val idleOptions = listOf(
            IdleMode.CLOCK to "Reloj (como la app original)",
            IdleMode.SPEEDO to "Velocímetro GPS (número grande) + km del viaje (experimento)",
            IdleMode.COMPASS to "Brújula",
            IdleMode.ICON_EXPLORER to "Explorador de íconos (para investigar)",
        )
        idleOptions.forEach { (mode, label) ->
            idle.addView(RadioButton(this).apply {
                id = View.generateViewId(); text = label; isChecked = PodController.idleMode == mode
                setOnClickListener { PodController.setIdleMode(mode) }
            })
        }
        root.addView(idle)

        explorerRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        explorerRow.addView(Button(this).apply { text = "−16"; setOnClickListener { PodController.stepExplorer(-16) } })
        explorerRow.addView(Button(this).apply { text = "‹"; setOnClickListener { PodController.stepExplorer(-1) } })
        explorerRow.addView(Button(this).apply { text = "›"; setOnClickListener { PodController.stepExplorer(1) } })
        explorerRow.addView(Button(this).apply { text = "+16"; setOnClickListener { PodController.stepExplorer(16) } })
        root.addView(explorerRow)

        // Bottom line while navigating
        root.addView(header("Durante la navegación, línea de abajo"))
        val bottom = RadioGroup(this)
        listOf(
            NavBottom.ARRIVAL to "Hora de llegada",
            NavBottom.TIME_LEFT to "Tiempo restante",
            NavBottom.DISTANCE_LEFT to "Distancia restante",
            NavBottom.SPEED to "Velocidad GPS (experimento, se ve con \"m\")",
        ).forEach { (b, label) ->
            bottom.addView(RadioButton(this).apply {
                id = View.generateViewId(); text = label; isChecked = PodController.navBottom == b
                setOnClickListener { PodController.setNavBottom(b) }
            })
        }
        root.addView(bottom)

        // Night
        root.addView(header("Pantalla"))
        val nightManual = CheckBox(this).apply { text = "Modo noche"; isChecked = PodController.night }
        val nightAuto = CheckBox(this).apply { text = "Día/noche automático (noche de 20 a 7 h)"; isChecked = PodController.nightAuto }
        nightAuto.setOnClickListener { PodController.setNight(nightAuto.isChecked, nightManual.isChecked); refresh() }
        nightManual.setOnClickListener { PodController.setNight(nightAuto.isChecked, nightManual.isChecked) }
        root.addView(nightAuto)
        root.addView(nightManual)

        root.addView(header("Avisos y conexión"))
        val auto = CheckBox(this).apply {
            text = "Conexión automática: queda esperando y se conecta sola al prender la moto"
            isChecked = PodController.autoConnect
        }
        auto.setOnClickListener { PodController.setOptions(auto = auto.isChecked) }
        root.addView(auto)
        val calls = CheckBox(this).apply {
            text = "Mostrar llamada entrante en el Tripper"; isChecked = PodController.callAlerts
        }
        calls.setOnClickListener { PodController.setOptions(calls = calls.isChecked) }
        root.addView(calls)
        val battery = CheckBox(this).apply {
            text = "Avisar en el Tripper si la batería del teléfono baja de 15%"; isChecked = PodController.batteryAlerts
        }
        battery.setOnClickListener { PodController.setOptions(battery = battery.isChecked) }
        root.addView(battery)

        root.addView(header("Otros"))
        root.addView(Button(this).apply { text = "Reiniciar km del viaje"; setOnClickListener { PodController.resetTrip() } })
        root.addView(Button(this).apply {
            text = "Olvidar vinculación (pedir PIN de nuevo)"; setOnClickListener { PodController.forgetPairing() }
        })

        root.addView(header("Registro"))
        log = TextView(this).apply { typeface = Typeface.MONOSPACE; textSize = 11f; setTextIsSelectable(true) }
        root.addView(log)

        val screen = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        screen.addView(top, MATCH_PARENT, WRAP_CONTENT)
        screen.addView(
            ScrollView(this).apply { addView(root, MATCH_PARENT, WRAP_CONTENT) },
            LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f),
        )
        // Android 15 draws apps edge to edge: keep content clear of the status and navigation bars.
        screen.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            insets
        }
        setContentView(screen)
        requestPermissionsIfNeeded()
    }

    private fun toggleConnect() {
        if (PodController.wantConnected) {
            PodController.disconnect()
            PodService.stop(this)
        } else {
            if (!hasPermissions()) { requestPermissionsIfNeeded(); return }
            PodService.start(this)
        }
        refresh()
    }

    private fun neededPermissions(): List<String> = buildList {
        if (Build.VERSION.SDK_INT >= 31) {
            add(Manifest.permission.BLUETOOTH_SCAN); add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun hasPermissions() = neededPermissions().all {
        checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestPermissionsIfNeeded() {
        val missing = neededPermissions().filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 1)
    }

    private fun notificationAccessGranted(): Boolean {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        val me = ComponentName(this, NavListener::class.java).flattenToString()
        return flat.split(':').any { it == me }
    }

    private val ticker = object : Runnable {
        override fun run() { refresh(); main.postDelayed(this, 1_000) }
    }

    private fun refresh() {
        status.text = PodController.status
        connectBtn.text = if (PodController.wantConnected) "Desconectar" else "Conectar al Tripper"
        pinRow.visibility = if (PodController.awaitingPin) View.VISIBLE else View.GONE
        explorerRow.visibility = if (PodController.idleMode == IdleMode.ICON_EXPLORER) View.VISIBLE else View.GONE
        notifWarning.visibility = if (notificationAccessGranted()) View.GONE else View.VISIBLE
        val n = PodController.nav
        live.text = buildString {
            append("Velocidad GPS: ${PodController.speedKmh} km/h\n")
            append("Viaje: %.1f km\n".format(PodController.tripMeters / 1000))
            PodController.bearing?.let { append("Rumbo: ${it.toInt()}°\n") }
            if (PodController.idleMode == IdleMode.ICON_EXPLORER) {
                val code = PodController.explorerIcon
                append("Ícono en pantalla: 0x%02X (%d) · %s\n".format(code, code,
                    ar.nuezco.tripper.protocol.Icons.name(code) ?: "desconocido, ¿qué ves?"))
            }
            append("Batería del teléfono: ${PodController.batteryPercent}%")
            if (PodController.batteryCharging) append(" (cargando)")
            if (PodController.batteryLow) append(" ⚠ aviso en el Tripper")
            append('\n')
            if (PodController.callRinging) append("📞 Llamada entrante en el Tripper\n")
            if (n != null) {
                append("Navegando (${NavListener.NAV_APPS[PodController.navSource] ?: "?"}): ícono 0x%02X".format(n.icon))
                n.distanceMeters?.let { append(", en $it m") }
                append('\n')
            }
            append(if (NavListener.bound) "Lector de notificaciones: activo\n"
                else "Lector de notificaciones: NO activo\n")
            val raw = NavListener.lastRaw
            append(if (raw.isEmpty()) "Última notificación de navegación: ninguna todavía"
                else "Última notificación de navegación:\n$raw")
            val seen = NavListener.seen.entries.sortedByDescending { it.value }.take(6)
            append("\nNotificaciones recibidas: ")
            append(if (seen.isEmpty()) "ninguna" else seen.joinToString(", ") { "${it.key.substringAfterLast('.')} (${it.value})" })
        }
        log.text = PodLog.text()
    }

    override fun onChanged() { main.post { refresh() } }

    override fun onResume() {
        super.onResume()
        // If access is granted but Android has not bound the listener (common after installing an update), ask again.
        if (notificationAccessGranted() && !NavListener.bound && Build.VERSION.SDK_INT >= 24) {
            android.service.notification.NotificationListenerService.requestRebind(
                ComponentName(this, NavListener::class.java),
            )
        }
        PodController.addListener(this)
        main.post(ticker)
    }

    override fun onPause() {
        PodController.removeListener(this)
        main.removeCallbacks(ticker)
        super.onPause()
    }
}
