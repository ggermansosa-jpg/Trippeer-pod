package ar.nuezco.tripper.app

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import ar.nuezco.tripper.protocol.Icons

/** Dark, car-style single screen built in code (no extra libraries). */
class MainActivity : Activity(), PodController.UiListener {

    // Palette
    private val bg = 0xFF0E0F12.toInt()
    private val card = 0xFF1A1C21.toInt()
    private val cardHi = 0xFF252830.toInt()
    private val text = 0xFFF2F2F2.toInt()
    private val muted = 0xFF8A8F99.toInt()
    private val accent = 0xFFFF6A13.toInt()
    private val ok = 0xFF34C77B.toInt()

    private val dp get() = resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()
    private val main = Handler(Looper.getMainLooper())

    private lateinit var statusPill: TextView
    private lateinit var statusText: TextView
    private lateinit var connectBtn: TextView
    private lateinit var pinCard: LinearLayout
    private lateinit var pinInput: EditText
    private lateinit var notifCard: TextView
    private lateinit var preview: PodPreviewView
    private lateinit var speedText: TextView
    private lateinit var tripText: TextView
    private lateinit var infoText: TextView
    private lateinit var explorerRow: LinearLayout
    private lateinit var explorerName: TextView
    private lateinit var probeName: TextView
    private val idleChips = mutableMapOf<IdleMode, TextView>()
    private val bottomChips = mutableMapOf<NavBottom, TextView>()
    private val limitChips = mutableMapOf<Int, TextView>()
    private val targetChips = mutableMapOf<Target, TextView>()
    private lateinit var targetInfo: TextView
    private lateinit var fuelBtn: TextView
    private lateinit var tireBtn: TextView
    private lateinit var obdBtn: TextView
    private lateinit var speedUnitText: TextView
    private val nightChips = mutableMapOf<Int, TextView>()
    private val unitChips = mutableMapOf<Boolean, TextView>()
    private lateinit var diagBody: LinearLayout
    private lateinit var diagText: TextView
    private lateinit var logText: TextView
    private var diagOpen = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PodController.init(this)
        window.statusBarColor = bg
        window.navigationBarColor = bg

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(px(16), px(8), px(16), px(24))
        }

        // ---- Hero: bike + title + status -------------------------------------------------------
        val hero = FrameLayout(this).apply { background = rounded(card, 24) ; setPadding(px(16), px(16), px(16), px(16)) }
        val heroCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        heroCol.addView(TextView(this).apply {
            text = "Tripper Plus"; textSize = 26f; setTextColor(this@MainActivity.text); typeface = Typeface.DEFAULT_BOLD
        })
        heroCol.addView(TextView(this).apply { text = "Hunter 350 · Rebel Black"; textSize = 14f; setTextColor(muted) })
        statusPill = TextView(this).apply {
            textSize = 13f; typeface = Typeface.DEFAULT_BOLD; setPadding(px(12), px(4), px(12), px(4))
        }
        heroCol.addView(statusPill, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = px(10) })
        statusText = TextView(this).apply { textSize = 13f; setTextColor(muted); setPadding(0, px(6), px(120), 0) }
        heroCol.addView(statusText)
        hero.addView(heroCol)
        hero.addView(ImageView(this).apply { setImageResource(R.drawable.moto); adjustViewBounds = true },
            FrameLayout.LayoutParams(px(170), WRAP_CONTENT, Gravity.END or Gravity.BOTTOM))
        content.addView(hero, MATCH_PARENT, WRAP_CONTENT)

        connectBtn = TextView(this).apply {
            textSize = 18f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER; setTextColor(0xFF000000.toInt())
            setPadding(0, px(16), 0, px(16)); setOnClickListener { toggleConnect() }
        }
        content.addView(connectBtn, lp(top = 12))

        // PIN
        pinCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; background = rounded(cardHi, 18); setPadding(px(16), px(8), px(8), px(8))
            gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE
        }
        pinInput = EditText(this).apply {
            hint = "PIN que muestra el Tripper"; inputType = InputType.TYPE_CLASS_NUMBER
            setTextColor(this@MainActivity.text); setHintTextColor(muted); textSize = 18f
        }
        pinCard.addView(pinInput, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        pinCard.addView(chipButton("Enviar", accent) {
            PodController.submitPin(pinInput.text.toString()); pinInput.setText("")
        })
        content.addView(pinCard, lp(top = 12))

        notifCard = TextView(this).apply {
            text = "Falta el acceso a notificaciones para leer Google Maps. Tocá para activarlo."
            setTextColor(0xFF000000.toInt()); textSize = 14f; background = rounded(0xFFFFB300.toInt(), 18)
            setPadding(px(16), px(12), px(16), px(12))
            setOnClickListener { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        }
        content.addView(notifCard, lp(top = 12))

        // ---- Live: pod preview + speed --------------------------------------------------------
        content.addView(section("En el Tripper ahora"))
        val live = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; background = rounded(card, 24)
            setPadding(px(16), px(16), px(16), px(16)); gravity = Gravity.CENTER_VERTICAL
        }
        preview = PodPreviewView(this)
        live.addView(preview, LinearLayout.LayoutParams(px(150), px(150)))
        val stats = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(16), 0, 0, 0) }
        speedText = TextView(this).apply { textSize = 44f; typeface = Typeface.DEFAULT_BOLD; setTextColor(this@MainActivity.text) }
        stats.addView(speedText)
        speedUnitText = TextView(this).apply { textSize = 13f; setTextColor(muted) }
        stats.addView(speedUnitText)
        tripText = TextView(this).apply { textSize = 16f; setTextColor(this@MainActivity.text); setPadding(0, px(10), 0, 0) }
        stats.addView(tripText)
        infoText = TextView(this).apply { textSize = 13f; setTextColor(muted); setPadding(0, px(4), 0, 0) }
        stats.addView(infoText)
        live.addView(stats, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        content.addView(live, MATCH_PARENT, WRAP_CONTENT)

        // Fuel tank button
        fuelBtn = TextView(this).apply {
            textSize = 17f; typeface = Typeface.DEFAULT_BOLD; setTextColor(this@MainActivity.text)
            background = rounded(card, 20); setPadding(px(16), px(16), px(16), px(16))
            setOnClickListener { startActivity(Intent(this@MainActivity, FuelActivity::class.java)) }
        }
        content.addView(fuelBtn, lp(top = 12))

        // Tire pressure button
        tireBtn = TextView(this).apply {
            textSize = 17f; typeface = Typeface.DEFAULT_BOLD; setTextColor(this@MainActivity.text)
            background = rounded(card, 20); setPadding(px(16), px(16), px(16), px(16))
            setOnClickListener { startActivity(Intent(this@MainActivity, TpmsActivity::class.java)) }
        }
        content.addView(tireBtn, lp(top = 10))

        // Engine (OBD) button
        obdBtn = TextView(this).apply {
            textSize = 17f; typeface = Typeface.DEFAULT_BOLD; setTextColor(this@MainActivity.text)
            background = rounded(card, 20); setPadding(px(16), px(16), px(16), px(16))
            setOnClickListener { startActivity(Intent(this@MainActivity, ObdActivity::class.java)) }
        }
        content.addView(obdBtn, lp(top = 10))

        // Day / night, whenever you want
        content.addView(section("Pantalla del Tripper"))
        content.addView(chipGrid(listOf(0 to "Auto (20 a 7 h)", 1 to "☀  Día", 2 to "🌙  Noche"), nightChips) {
            when (it) {
                0 -> PodController.setNight(true, PodController.night)
                1 -> PodController.setNight(false, false)
                else -> PodController.setNight(false, true)
            }
        })

        // ---- Modes ----------------------------------------------------------------------------
        content.addView(section("Sin navegación muestra"))
        content.addView(chipGrid(listOf(
            IdleMode.CLOCK to "🕒  Reloj", IdleMode.SPEEDO to "⏱  Velocidad",
            IdleMode.COMPASS to "🧭  Brújula", IdleMode.ICON_EXPLORER to "🔍  Íconos",
        ), idleChips) { PodController.setIdleMode(it) })

        explorerRow = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = rounded(card, 18) }
        explorerRow.setPadding(px(12), px(12), px(12), px(12))
        explorerName = TextView(this).apply { textSize = 15f; setTextColor(this@MainActivity.text); gravity = Gravity.CENTER }
        explorerRow.addView(explorerName)
        val steps = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        listOf("−16" to -16, "‹" to -1, "›" to 1, "+16" to 16).forEach { (t, d) ->
            steps.addView(chipButton(t, cardHi) { PodController.stepExplorer(d) },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { setMargins(px(4), px(8), px(4), 0) })
        }
        explorerRow.addView(steps)
        probeName = TextView(this).apply {
            textSize = 14f; setTextColor(this@MainActivity.text); gravity = Gravity.CENTER; setPadding(0, px(16), 0, 0)
        }
        explorerRow.addView(probeName)
        val probeSteps = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        listOf("‹ Prueba anterior" to -1, "Siguiente prueba ›" to 1).forEach { (t, d) ->
            probeSteps.addView(chipButton(t, cardHi) { PodController.stepProbe(d) },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { setMargins(px(4), px(8), px(4), 0) })
        }
        explorerRow.addView(probeSteps)
        content.addView(explorerRow, lp(top = 8))

        content.addView(section("Línea de abajo al navegar"))
        content.addView(chipGrid(listOf(
            NavBottom.ARRIVAL to "Llegada", NavBottom.TIME_LEFT to "Tiempo restante",
            NavBottom.DISTANCE_LEFT to "Distancia", NavBottom.SPEED to "Velocidad",
            NavBottom.TRIP_ROTATE to "Computadora de viaje (rota cada 4 s)",
        ), bottomChips) { PodController.setNavBottom(it) })

        content.addView(section("Alerta de velocidad"))
        val limits = if (PodController.imperial) listOf(0, 40, 56, 80, 113, 129) else listOf(0, 40, 60, 80, 110, 130)
        content.addView(chipGrid(limits.map { it to if (it == 0) "Apagada"
            else "${PodController.speedIn(it)} ${PodController.speedUnit}" }, limitChips) { PodController.setSpeedLimit(it) })

        content.addView(section("Ir a (sin Google Maps)"))
        content.addView(chipGrid(listOf(Target.NONE to "Nada", Target.HOME to "🏠  Casa",
            Target.BIKE to "🏍  Moto estacionada"), targetChips) { t ->
            val missing = (t == Target.HOME && PodController.home == null) || (t == Target.BIKE && PodController.bike == null)
            if (missing) {
                targetInfo.text = if (t == Target.HOME) "Primero guardá tu casa con el botón de abajo."
                    else "Todavía no hay moto guardada: se guarda sola cuando apagás la moto."
            } else PodController.setTarget(t)
        })
        targetInfo = TextView(this).apply { textSize = 13f; setTextColor(muted); setPadding(px(4), px(8), 0, 0) }
        content.addView(targetInfo)
        content.addView(chipButton("Guardar casa aquí", card) {
            targetInfo.text = if (PodController.saveHomeHere()) "Casa guardada en tu ubicación actual."
                else "Todavía no hay señal GPS."
        }, lp(top = 8))

        // ---- Settings -------------------------------------------------------------------------
        content.addView(section("Ajustes"))
        val settings = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = rounded(card, 24) }
        settings.setPadding(px(16), px(4), px(16), px(4))
        settings.addView(toggle("Conexión automática", "Se conecta sola al prender la moto", PodController.autoConnect) {
            PodController.setOptions(auto = it)
        })
        settings.addView(toggle("Saludo al conectar", "Bandera y brújula girando al prender", PodController.greeting) {
            PodController.setOptions(greet = it)
        })
        settings.addView(toggle("Llamada entrante", "Ícono de llamada en el Tripper", PodController.callAlerts) {
            PodController.setOptions(calls = it)
        })
        settings.addView(toggle("Últimos 3 dígitos de quien llama", "Para contactos guardados pide permiso de agenda",
            PodController.callDigits) {
            PodController.setOptions(digits = it)
            if (it) requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), 2)
        })
        settings.addView(toggle("Aviso de batería baja", "Si el teléfono baja de 15%", PodController.batteryAlerts) {
            PodController.setOptions(battery = it)
        })
        content.addView(settings, MATCH_PARENT, WRAP_CONTENT)

        content.addView(section("Unidades de velocidad"))
        content.addView(chipGrid(listOf(false to "km/h", true to "mph"), unitChips) {
            if (it != PodController.imperial) { PodController.setUnits(it); recreate() }
        })
        content.addView(TextView(this).apply {
            text = "Las distancias en el Tripper siempre se ven en m/km: son etiquetas fijas del equipo."
            textSize = 12f; setTextColor(muted); setPadding(px(4), px(8), 0, 0)
        })

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(chipButton("Reiniciar km", card) { PodController.resetTrip() },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = px(6) })
        actions.addView(chipButton("Pedir PIN de nuevo", card) { PodController.forgetPairing() },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = px(6) })
        content.addView(actions, lp(top = 12))

        // ---- Diagnostics (hidden) -------------------------------------------------------------
        val diagHeader = TextView(this).apply {
            text = "Diagnóstico ▸"; textSize = 14f; setTextColor(muted); setPadding(px(4), px(24), 0, px(8))
            setOnClickListener {
                diagOpen = !diagOpen
                text = if (diagOpen) "Diagnóstico ▾" else "Diagnóstico ▸"
                diagBody.visibility = if (diagOpen) View.VISIBLE else View.GONE
                refresh()
            }
        }
        content.addView(diagHeader)
        diagBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE; background = rounded(card, 18)
            setPadding(px(12), px(12), px(12), px(12))
        }
        diagText = TextView(this).apply { typeface = Typeface.MONOSPACE; textSize = 12f; setTextColor(muted) }
        diagBody.addView(diagText)
        logText = TextView(this).apply {
            typeface = Typeface.MONOSPACE; textSize = 10f; setTextColor(muted); setTextIsSelectable(true)
            setPadding(0, px(8), 0, 0)
        }
        diagBody.addView(logText)
        content.addView(diagBody, MATCH_PARENT, WRAP_CONTENT)

        val root = ScrollView(this).apply { setBackgroundColor(bg); addView(content, MATCH_PARENT, WRAP_CONTENT) }
        // Android 15 draws edge to edge: keep content clear of the system bars.
        root.setOnApplyWindowInsetsListener { v, insets ->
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
        setContentView(root)
        requestPermissionsIfNeeded()
    }

    // ---- UI helpers ---------------------------------------------------------------------------

    private fun rounded(color: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(color); cornerRadius = radiusDp * dp
    }

    private fun lp(top: Int = 0) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(top) }

    private fun section(title: String) = TextView(this).apply {
        text = title.uppercase(); textSize = 12f; letterSpacing = 0.08f; setTextColor(muted)
        typeface = Typeface.DEFAULT_BOLD; setPadding(px(4), px(22), 0, px(8))
    }

    private fun chipButton(label: String, color: Int, onClick: () -> Unit) = TextView(this).apply {
        text = label; textSize = 15f; gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
        setTextColor(if (color == accent) 0xFF000000.toInt() else this@MainActivity.text)
        background = rounded(color, 14); setPadding(px(14), px(12), px(14), px(12))
        setOnClickListener { onClick() }
    }

    private fun <T> chipGrid(items: List<Pair<T, String>>, store: MutableMap<T, TextView>, pick: (T) -> Unit): LinearLayout {
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        items.chunked(2).forEach { row ->
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.forEachIndexed { i, (value, label) ->
                val chip = TextView(this).apply {
                    text = label; textSize = 16f; gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
                    setPadding(px(8), px(16), px(8), px(16)); setOnClickListener { pick(value); refresh() }
                }
                store[value] = chip
                r.addView(chip, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                    if (i == 0) rightMargin = px(5) else leftMargin = px(5)
                })
            }
            grid.addView(r, lp(top = if (grid.childCount == 0) 0 else 10))
        }
        return grid
    }

    private fun styleChip(chip: TextView, selected: Boolean) {
        chip.background = rounded(if (selected) accent else card, 16)
        chip.setTextColor(if (selected) 0xFF000000.toInt() else text)
    }

    @Suppress("UseSwitchCompatOrMaterialCode")
    private fun toggle(title: String, subtitle: String, initial: Boolean, onChange: (Boolean) -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, px(12), 0, px(12))
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply { text = title; textSize = 16f; setTextColor(this@MainActivity.text) })
        col.addView(TextView(this).apply { text = subtitle; textSize = 12f; setTextColor(muted) })
        row.addView(col, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val sw = Switch(this).apply { isChecked = initial; setOnCheckedChangeListener { _, v -> onChange(v) } }
        row.addView(sw)
        row.setOnClickListener { sw.toggle() }
        return row
    }

    // ---- Actions ------------------------------------------------------------------------------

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

    // ---- Refresh ------------------------------------------------------------------------------

    private val ticker = object : Runnable {
        override fun run() { refresh(); main.postDelayed(this, 1_000) }
    }

    private fun refresh() {
        val c = PodController
        val connected = c.connected && !c.awaitingPin
        statusPill.text = when {
            connected -> "●  Conectado"
            c.awaitingPin -> "●  Esperando PIN"
            c.wantConnected -> "●  Buscando el Tripper"
            else -> "●  Desconectado"
        }
        statusPill.setTextColor(if (connected) 0xFF000000.toInt() else text)
        statusPill.background = rounded(if (connected) ok else cardHi, 12)
        statusText.text = if (connected) "" else c.status
        connectBtn.text = if (c.wantConnected) "Desconectar" else "Conectar al Tripper"
        connectBtn.background = rounded(if (c.wantConnected) cardHi else accent, 18)
        connectBtn.setTextColor(if (c.wantConnected) text else 0xFF000000.toInt())
        pinCard.visibility = if (c.awaitingPin) View.VISIBLE else View.GONE
        notifCard.visibility = if (notificationAccessGranted()) View.GONE else View.VISIBLE

        preview.show(c.lastScreen, connected, c.nightNow)
        speedText.text = "${c.speedIn(c.shownSpeedKmh)}"
        speedUnitText.text = "${c.speedUnit} ${if (c.speedFromEcu) "ECU" else "GPS"}"
        val o = ObdStore
        obdBtn.text = when {
            o.address == null -> "🔧  Motor (OBD) · configurar lector"
            !o.live -> "🔧  Motor (OBD) · ${if (o.state == ObdStore.State.OFF) "desconectado" else "conectando…"}"
            else -> buildString {
                append("🔧  ")
                o.value(ar.nuezco.tripper.protocol.ObdPid.RPM)?.let { append("%.0f rpm · ".format(it)) }
                o.engineTemp?.let { append("%.0f °C · ".format(it)) }
                o.volts?.let { append("%.1f V · ".format(it)) }
                append(if (o.hasCodes) "⚠ ${o.stored!!.size} falla(s)" else "sin fallas")
            }
        }
        val range = FuelStore.rangeKm
        fuelBtn.text = if (range == null) "⛽  Tanque · registrá una carga para calcular la autonomía"
            else "⛽  Tanque · autonomía %.0f %s · %.1f km/l%s".format(c.distIn(range), c.distUnit, FuelStore.kmPerLiter,
                if (c.fuelLow) " · ⚠ reserva" else if (c.routeTooLong) " · ⚠ ruta más larga" else "")
        tireBtn.text = if (!TpmsStore.enabled) "🛞  Neumáticos · configurar sensores Bluetooth"
            else TpmsStore.Wheel.entries.joinToString(" · ", prefix = "🛞  ") { w ->
                val r = TpmsStore.reading(w)
                "${if (w == TpmsStore.Wheel.FRONT) "Del" else "Tras"} ${r?.let { TpmsStore.format(it) } ?: "--"}${if (TpmsStore.isLow(w)) " ⚠" else ""}"
            }
        nightChips.forEach { (k, chip) -> styleChip(chip, k == (if (c.nightAuto) 0 else if (c.night) 2 else 1)) }
        unitChips.forEach { (k, chip) -> styleChip(chip, k == c.imperial) }
        tripText.text = "Viaje  %.1f %s · máx %d".format(c.distIn(c.tripMeters / 1000), c.distUnit, c.speedIn(c.maxSpeedKmh))
        infoText.text = buildString {
            val n = c.nav
            if (n != null) append("Navegando con ${NavListener.NAV_APPS[c.navSource] ?: "GPS"}\n")
            if (c.callRinging) append("Llamada entrante\n")
            if (c.overSpeed) append("⚠ Pasaste los ${c.speedIn(c.speedLimit)} ${c.speedUnit}\n")
            if (c.navBottom == NavBottom.TRIP_ROTATE || c.idleMode == IdleMode.SPEEDO) {
                append("Abajo: ${c.tripItem.label}\n")
            }
            val mins = (c.rideMillis / 60_000).toInt()
            append("Andando %d:%02d · prom %d %s\n".format(mins / 60, mins % 60, c.speedIn(c.avgSpeedKmh), c.speedUnit))
            append("Batería ${c.batteryPercent}%")
            if (c.batteryCharging) append(" · cargando")
            if (c.batteryLow) append(" · aviso activo")
        }

        idleChips.forEach { (m, chip) -> styleChip(chip, m == c.idleMode) }
        bottomChips.forEach { (b, chip) -> styleChip(chip, b == c.navBottom) }
        limitChips.forEach { (v, chip) -> styleChip(chip, v == c.speedLimit) }
        targetChips.forEach { (t, chip) -> styleChip(chip, t == c.target) }
        if (c.target != Target.NONE) {
            targetInfo.text = c.targetMeters?.let { m ->
                if (m < 1000) "A $m m" else "A %.1f km".format(m / 1000f)
            }?.let { "$it · seguí la flecha del Tripper (parado muestra la brújula hacia el destino)" }
                ?: "Esperando señal GPS…"
        }
        explorerRow.visibility = if (c.idleMode == IdleMode.ICON_EXPLORER) View.VISIBLE else View.GONE
        val code = c.explorerIcon
        explorerName.text = "Ícono %d (0x%02X)\n%s".format(code, code, Icons.name(code) ?: "Desconocido: ¿qué ves en el Tripper?")
        val probes = ar.nuezco.tripper.protocol.Probes.ALL
        val pr = probes[c.probeIndex]
        probeName.text = "Línea de abajo · prueba %d de %d\n%s\nbytes 8-13: %02X %02X %02X %02X %02X %02X".format(
            c.probeIndex + 1, probes.size, pr.name, pr.b8, pr.b9, pr.b10, pr.b11, pr.b12, pr.b13)

        if (diagOpen) {
            diagText.text = buildString {
                append(if (NavListener.bound) "Lector de notificaciones: activo\n" else "Lector de notificaciones: NO activo\n")
                val raw = NavListener.lastRaw
                append(if (raw.isEmpty()) "Última navegación: ninguna\n" else "Última navegación:\n$raw\n")
                val seen = NavListener.seen.entries.sortedByDescending { it.value }.take(6)
                append("Notificaciones: ")
                append(if (seen.isEmpty()) "ninguna" else seen.joinToString(", ") { "${it.key.substringAfterLast('.')} (${it.value})" })
                c.bearing?.let { append("\nRumbo: ${it.toInt()}°") }
            }
            logText.text = PodLog.text()
        }
    }

    override fun onChanged() { main.post { refresh() } }

    override fun onResume() {
        super.onResume()
        // If access is granted but Android has not bound the listener (common after an update), ask again.
        if (notificationAccessGranted() && !NavListener.bound) {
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
