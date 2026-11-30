package ar.nuezco.tripper.app

import android.app.Activity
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
import ar.nuezco.tripper.app.TpmsStore.Wheel

/** Tire pressure screen: live readings, which cap is on which wheel, targets, and a raw log for new brands. */
class TpmsActivity : Activity(), PodController.UiListener {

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
    private var refreshQueued = false

    private val wheelText = mutableMapOf<Wheel, TextView>()
    private lateinit var sensorList: LinearLayout
    private lateinit var rawText: TextView
    private lateinit var frontInput: EditText
    private lateinit var rearInput: EditText
    private lateinit var savedText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PodController.init(this)
        window.statusBarColor = bg
        window.navigationBarColor = bg

        val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(16), px(8), px(16), px(24)) }
        c.addView(TextView(this).apply {
            text = "🛞  Neumáticos"; textSize = 26f; typeface = Typeface.DEFAULT_BOLD; setTextColor(fg)
            setPadding(px(4), px(8), 0, px(12))
        })

        val wheels = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        Wheel.entries.forEachIndexed { i, w ->
            val b = box()
            b.addView(TextView(this).apply { text = w.label.uppercase(); textSize = 12f; setTextColor(muted); typeface = Typeface.DEFAULT_BOLD })
            val t = TextView(this).apply { textSize = 15f; setTextColor(fg); setPadding(0, px(6), 0, 0) }
            wheelText[w] = t
            b.addView(t)
            wheels.addView(b, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (i > 0) leftMargin = px(10) })
        }
        c.addView(wheels, MATCH_PARENT, WRAP_CONTENT)

        // Settings
        c.addView(section("Ajustes"))
        val set = box()
        set.addView(switch("Leer los sensores mientras ando", TpmsStore.enabled) { TpmsStore.setEnabled(it) })
        set.addView(switch("Avisar en el Tripper si una rueda baja", TpmsStore.alerts) { TpmsStore.setAlerts(it) })
        set.addView(switch("Mostrar en bar (si no, psi)", TpmsStore.useBar) { TpmsStore.setUseBar(it); refresh() })
        set.addView(label("Presión ideal delantera (psi)"))
        frontInput = field("29").apply { setText(fmt(TpmsStore.targetFront)) }
        set.addView(frontInput)
        set.addView(label("Presión ideal trasera (psi)"))
        rearInput = field("33").apply { setText(fmt(TpmsStore.targetRear)) }
        set.addView(rearInput)
        set.addView(label("Manual de la Hunter 350: 29 psi adelante y 33 psi atrás (solo). Con acompañante, más atrás según el manual. " +
            "Aviso cuando baja más de 15 % de la ideal."))
        savedText = label("")
        set.addView(button("Guardar presiones", cardHi) {
            val f = frontInput.text.toString().replace(',', '.').toDoubleOrNull()
            val r = rearInput.text.toString().replace(',', '.').toDoubleOrNull()
            if (f != null && r != null) { TpmsStore.setTargets(f, r); savedText.text = "Guardado" }
        }, lp(top = 10))
        set.addView(savedText)
        c.addView(set, MATCH_PARENT, WRAP_CONTENT)

        // Detected sensors
        c.addView(section("Sensores detectados"))
        sensorList = box()
        c.addView(sensorList, MATCH_PARENT, WRAP_CONTENT)

        // Raw log
        c.addView(section("Registro para marcas nuevas"))
        val rawBox = box()
        rawBox.addView(label("Si tus sensores no aparecen arriba, acercá el teléfono a la válvula y sacá una captura de esta lista. " +
            "El de señal más fuerte (número cerca de -40) es el sensor. Con eso agrego su formato."))
        rawText = TextView(this).apply { textSize = 11f; setTextColor(fg); typeface = Typeface.MONOSPACE; setPadding(0, px(8), 0, 0) }
        rawBox.addView(rawText)
        c.addView(rawBox, MATCH_PARENT, WRAP_CONTENT)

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
        PodController.addListener(this)
        TpmsStore.setLearning(true)
        refresh()
    }

    override fun onPause() {
        TpmsStore.setLearning(false)
        PodController.removeListener(this)
        super.onPause()
    }

    /** Scan results arrive many times a second: redraw at most once a second. */
    override fun onChanged() {
        if (refreshQueued) return
        refreshQueued = true
        main.postDelayed({ refreshQueued = false; refresh() }, 1_000)
    }

    private fun refresh() {
        val now = System.currentTimeMillis()
        Wheel.entries.forEach { w ->
            val t = wheelText[w] ?: return@forEach
            val r = TpmsStore.reading(w)
            when {
                TpmsStore.idOf(w) == null -> { t.text = "Sin sensor asignado"; t.setTextColor(muted) }
                r == null -> { t.text = "Sin señal todavía\n(girá la rueda o esperá)"; t.setTextColor(muted) }
                else -> {
                    val low = TpmsStore.isLow(w)
                    t.text = buildString {
                        append(TpmsStore.format(r))
                        r.tempC?.let { append("\n%.0f °C".format(it)) }
                        r.batteryPct?.let { append(" · pila $it %") }
                        append(if (low) "\n⚠ Baja" else "\nOK")
                    }
                    t.setTextColor(if (low) bad else ok)
                }
            }
        }

        sensorList.removeAllViews()
        if (TpmsStore.sensors.isEmpty()) sensorList.addView(label("Todavía no escuché ningún sensor compatible. Enroscalos en las válvulas: " +
            "la mayoría transmite al detectar presión o al girar la rueda."))
        TpmsStore.sensors.values.sortedByDescending { it.rssi }.forEach { s ->
            val r = s.reading
            val where = Wheel.entries.firstOrNull { TpmsStore.idOf(it) == r.id }?.label
            sensorList.addView(TextView(this).apply {
                text = "${r.id}${r.slot?.let { " (n.º $it)" } ?: ""}\n${TpmsStore.format(r)} · señal ${s.rssi} · hace ${(now - s.at) / 1000} s" +
                    (where?.let { "\nAsignado: $it" } ?: "")
                textSize = 14f; setTextColor(fg); setPadding(0, px(10), 0, px(4))
            })
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            Wheel.entries.forEachIndexed { i, w ->
                row.addView(button("Es la ${w.label.lowercase()}", if (TpmsStore.idOf(w) == r.id) accent else cardHi) {
                    TpmsStore.assign(w, r.id); refresh()
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (i > 0) leftMargin = px(8) })
            }
            sensorList.addView(row)
        }

        rawText.text = TpmsStore.raw.values.sortedByDescending { it.rssi }.take(15).joinToString("\n\n") {
            "${it.rssi} dBm  ${it.name ?: "sin nombre"}  ${it.address}\n${it.hex}"
        }.ifEmpty { "Buscando dispositivos…" }
    }

    // ---- UI helpers -----------------------------------------------------------------------------

    private fun fmt(v: Double) = v.toString().removeSuffix(".0")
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
    private fun field(hint: String) = EditText(this).apply {
        this.hint = hint; setTextColor(fg); setHintTextColor(muted); textSize = 17f
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
    }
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
