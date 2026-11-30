package ar.nuezco.tripper.app

import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import ar.nuezco.tripper.protocol.Elm327
import ar.nuezco.tripper.protocol.ObdPid
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Engine screen: pick the OBD reader, live gauges, trouble codes and a read-only console. */
@SuppressLint("MissingPermission", "SetTextI18n")
class ObdActivity : Activity(), PodController.UiListener {

    private val bg = 0xFF0E0F12.toInt()
    private val card = 0xFF1A1C21.toInt()
    private val cardHi = 0xFF252830.toInt()
    private val fg = 0xFFF2F2F2.toInt()
    private val muted = 0xFF8A8F99.toInt()
    private val accent = 0xFFFF6A13.toInt()
    private val ok = 0xFF3DDC84.toInt()
    private val bad = 0xFFFF4D4D.toInt()

    private val dp get() = resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()
    private val main = Handler(Looper.getMainLooper())

    private lateinit var stateText: TextView
    private lateinit var connectBtn: TextView
    private lateinit var deviceList: LinearLayout
    private lateinit var gauges: LinearLayout
    private lateinit var codesText: TextView
    private lateinit var consoleText: TextView
    private lateinit var consoleInput: EditText
    private lateinit var tempInput: EditText
    private val bleFound = LinkedHashMap<String, String?>()
    private var bleScanning = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PodController.init(this)
        window.statusBarColor = bg
        window.navigationBarColor = bg

        val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(16), px(8), px(16), px(24)) }
        c.addView(TextView(this).apply {
            text = "🔧  Motor (OBD)"; textSize = 26f; typeface = Typeface.DEFAULT_BOLD; setTextColor(fg)
            setPadding(px(4), px(8), 0, px(12))
        })

        val status = box()
        stateText = TextView(this).apply { textSize = 15f; setTextColor(fg) }
        status.addView(stateText)
        connectBtn = button("", accent) {
            if (ObdStore.state == ObdStore.State.OFF) ObdStore.connect() else ObdStore.disconnect()
        }
        status.addView(connectBtn, lp(top = 12))
        c.addView(status, MATCH_PARENT, WRAP_CONTENT)

        // Live values
        c.addView(section("En vivo"))
        gauges = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        c.addView(gauges, MATCH_PARENT, WRAP_CONTENT)

        // Codes
        c.addView(section("Códigos de falla"))
        val codes = box()
        codesText = TextView(this).apply { textSize = 15f; setTextColor(fg) }
        codes.addView(codesText)
        codes.addView(button("Leer fallas otra vez", cardHi) { ObdStore.readCodes() }, lp(top = 12))
        codes.addView(label("Solo lectura: la app nunca borra códigos ni cambia nada en el ECU. Para borrarlos, el taller."))
        c.addView(codes, MATCH_PARENT, WRAP_CONTENT)

        // Reader
        c.addView(section("Lector OBD"))
        val reader = box()
        reader.addView(label("Si tu lector es Bluetooth clásico, primero emparejalo en Ajustes de Android > Bluetooth (PIN 1234 o 0000). " +
            "Si es Bluetooth LE (Vgate iCar Pro, OBDLink CX…), tocá Buscar."))
        deviceList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        reader.addView(deviceList)
        reader.addView(button("Buscar lectores Bluetooth LE", cardHi) { scanBle() }, lp(top = 10))
        c.addView(reader, MATCH_PARENT, WRAP_CONTENT)

        // Settings
        c.addView(section("Ajustes"))
        val set = box()
        set.addView(switch("Conectar el lector automáticamente junto con el Tripper", ObdStore.autoConnect) { ObdStore.setAutoConnect(it) })
        set.addView(switch("Avisos del motor en el Tripper (fallas, carga, temperatura)", ObdStore.alerts) { ObdStore.setAlerts(it) })
        set.addView(label("Avisar si la temperatura del motor pasa de… °C (0 = no avisar)"))
        tempInput = EditText(this).apply {
            setText(ObdStore.tempLimit.toString()); setTextColor(fg); textSize = 17f; inputType = InputType.TYPE_CLASS_NUMBER
        }
        set.addView(tempInput)
        set.addView(button("Guardar", cardHi) { tempInput.text.toString().toIntOrNull()?.let { ObdStore.setTempLimit(it) } }, lp(top = 8))
        c.addView(set, MATCH_PARENT, WRAP_CONTENT)

        // Console
        c.addView(section("Consola (diagnóstico)"))
        val con = box()
        con.addView(label("Comandos de lectura (AT…, 01…, 03, 07, 09…). Mandame captura de esto si algo no aparece."))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        consoleInput = EditText(this).apply { hint = "010C"; setTextColor(fg); setHintTextColor(muted); typeface = Typeface.MONOSPACE }
        row.addView(consoleInput, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        row.addView(button("Enviar", cardHi) {
            if (!ObdStore.console(consoleInput.text.toString())) consoleInput.error = "Solo comandos de lectura, con el lector conectado"
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = px(8) })
        con.addView(row)
        consoleText = TextView(this).apply { textSize = 11f; setTextColor(fg); typeface = Typeface.MONOSPACE; setPadding(0, px(8), 0, 0) }
        con.addView(consoleText)
        c.addView(con, MATCH_PARENT, WRAP_CONTENT)

        val root = ScrollView(this).apply { setBackgroundColor(bg); addView(c, MATCH_PARENT, WRAP_CONTENT) }
        root.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(b.left, b.top, b.right, b.bottom)
            }
            insets
        }
        setContentView(root)
        refresh()
    }

    override fun onResume() {
        super.onResume()
        ObdStore.uiOpen = true
        PodController.addListener(this)
        refresh()
    }

    override fun onPause() {
        ObdStore.uiOpen = false
        stopBle()
        PodController.removeListener(this)
        super.onPause()
    }

    override fun onChanged() = refresh()

    // ---- BLE search -----------------------------------------------------------------------------

    private val scanCb = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, r: ScanResult) {
            val name = r.scanRecord?.deviceName ?: runCatching { r.device.name }.getOrNull() ?: return
            if (name.startsWith("RE_")) return // the Tripper itself
            if (r.device.address !in bleFound) { bleFound[r.device.address] = name; refresh() }
        }
    }

    private fun scanBle() {
        if (bleScanning) return
        val s = (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter?.bluetoothLeScanner ?: return
        bleFound.clear()
        runCatching { s.startScan(scanCb); bleScanning = true }
        main.postDelayed({ stopBle(); refresh() }, 10_000)
        refresh()
    }

    private fun stopBle() {
        if (!bleScanning) return
        bleScanning = false
        runCatching { (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter?.bluetoothLeScanner?.stopScan(scanCb) }
    }

    // ---- Refresh --------------------------------------------------------------------------------

    private fun refresh() {
        val o = ObdStore
        stateText.text = buildString {
            append(o.stateText)
            o.deviceName?.let { append("\nLector: $it${if (o.ble) " (BLE)" else ""}") }
            o.adapterInfo?.let { append("\n$it") }
        }
        stateText.setTextColor(if (o.live) ok else if (o.state == ObdStore.State.NO_ECU) bad else fg)
        connectBtn.visibility = if (o.address == null) android.view.View.GONE else android.view.View.VISIBLE
        connectBtn.text = if (o.state == ObdStore.State.OFF) "Conectar al lector" else "Desconectar"

        // Gauges, two per row
        gauges.removeAllViews()
        val shown = mutableListOf<Pair<String, String>>()
        ObdPid.entries.forEach { p ->
            val v = o.value(p) ?: return@forEach
            val txt = when (p) {
                ObdPid.VOLTAGE -> "%.1f".format(v)
                ObdPid.RUN_TIME -> "%d:%02d".format(v.toInt() / 60, v.toInt() % 60)
                else -> "%.0f".format(v)
            }
            shown += p.label to "$txt ${if (p == ObdPid.RUN_TIME) "min" else p.unit}"
        }
        if (o.value(ObdPid.VOLTAGE) == null) o.volts?.let { shown += "Batería (lector)" to "%.1f V".format(it) }
        if (shown.isEmpty()) gauges.addView(box().apply {
            addView(label(if (o.live) "Esperando datos…" else "Conectá el lector y poné el contacto para ver los datos del motor."))
        }, MATCH_PARENT, WRAP_CONTENT)
        shown.chunked(2).forEach { pair ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEachIndexed { i, (name, value) ->
                val b = box()
                b.addView(TextView(this).apply { text = name.uppercase(); textSize = 11f; setTextColor(muted); typeface = Typeface.DEFAULT_BOLD })
                b.addView(TextView(this).apply { text = value; textSize = 24f; setTextColor(fg); typeface = Typeface.DEFAULT_BOLD })
                row.addView(b, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (i > 0) leftMargin = px(10) })
            }
            if (pair.size == 1) row.addView(android.view.View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { leftMargin = px(10) })
            gauges.addView(row, lp(top = 10))
        }
        if (o.supported.isNotEmpty()) gauges.addView(label("La moto informa ${o.supported.size} datos: " +
            o.supported.sorted().joinToString(" ") { "%02X".format(it) }))

        // Codes
        codesText.text = when {
            o.stored == null -> "Todavía no se leyeron."
            else -> buildString {
                if (o.stored!!.isEmpty()) append("✓ Sin fallas guardadas")
                o.stored!!.forEach { append("⚠ $it  ${Elm327.describe(it) ?: "(buscá el código para el detalle)"}\n") }
                val p = o.pending.orEmpty()
                if (p.isNotEmpty()) append("\nPendientes (todavía no encienden la luz):\n")
                p.forEach { append("• $it  ${Elm327.describe(it) ?: ""}\n") }
                if (o.lastCodesAt > 0) append("\nLeído a las ${SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(o.lastCodesAt))}")
            }.trim()
        }
        codesText.setTextColor(if (o.hasCodes) bad else fg)

        // Devices: paired classic ones, then BLE found
        deviceList.removeAllViews()
        val adapter = (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter
        val bonded = runCatching { adapter?.bondedDevices?.toList() }.getOrNull().orEmpty()
            .filter { it.type != BluetoothDevice.DEVICE_TYPE_LE }
            .sortedByDescending { looksLikeObd(runCatching { it.name }.getOrNull()) }
        bonded.forEach { d -> deviceList.addView(deviceRow(runCatching { d.name }.getOrNull(), d.address, false)) }
        bleFound.entries.sortedByDescending { looksLikeObd(it.value) }.forEach { (a, n) -> deviceList.addView(deviceRow(n, a, true)) }
        if (bonded.isEmpty() && bleFound.isEmpty()) deviceList.addView(label(if (bleScanning) "Buscando…" else "No hay lectores emparejados."))

        consoleText.text = o.console.toList().takeLast(25).reversed().joinToString("\n")
    }

    private fun looksLikeObd(name: String?) = name != null &&
        listOf("OBD", "ELM", "VLINK", "V-LINK", "VGATE", "ICAR", "KONNWEI", "VEEPEAK", "CAR").any { it in name.uppercase() }

    private fun deviceRow(name: String?, address: String, isBle: Boolean): TextView {
        val chosen = ObdStore.address == address
        return button("${if (chosen) "✓ " else ""}${name ?: address}${if (isBle) "  · BLE" else ""}${if (looksLikeObd(name)) "  · OBD" else ""}",
            if (chosen) accent else cardHi) { ObdStore.choose(address, name, isBle); refresh() }
            .apply { layoutParams = lp(top = 8) }
    }

    // ---- UI helpers -----------------------------------------------------------------------------

    private fun rounded(color: Int, r: Int) = GradientDrawable().apply { setColor(color); cornerRadius = r * dp }
    private fun lp(top: Int = 0) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(top) }
    private fun box() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = rounded(card, 24); setPadding(px(16), px(16), px(16), px(16))
    }
    private fun section(t: String) = TextView(this).apply {
        text = t.uppercase(); textSize = 12f; letterSpacing = 0.08f; setTextColor(muted); typeface = Typeface.DEFAULT_BOLD
        setPadding(px(4), px(22), 0, px(8))
    }
    private fun label(t: String) = TextView(this).apply { text = t; textSize = 13f; setTextColor(muted); setPadding(0, px(8), 0, 0) }
    private fun switch(t: String, on: Boolean, change: (Boolean) -> Unit) = Switch(this).apply {
        text = t; isChecked = on; setTextColor(fg); textSize = 15f; setPadding(0, px(6), 0, px(6))
        setOnCheckedChangeListener { _, v -> change(v) }
    }
    private fun button(t: String, color: Int, onClick: () -> Unit) = TextView(this).apply {
        text = t; textSize = 14f; gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
        setTextColor(if (color == accent) 0xFF000000.toInt() else fg)
        background = rounded(color, 14); setPadding(px(10), px(12), px(10), px(12)); setOnClickListener { onClick() }
    }
}
