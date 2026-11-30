package ar.nuezco.tripper.app

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import androidx.core.content.FileProvider
import ar.nuezco.tripper.protocol.FuelEvent
import ar.nuezco.tripper.protocol.OdometerReader
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The fuel tank screen: log fill-ups and gauge readings, see consumption and range. */
class FuelActivity : Activity() {

    private val bg = 0xFF0E0F12.toInt()
    private val card = 0xFF1A1C21.toInt()
    private val cardHi = 0xFF252830.toInt()
    private val fg = 0xFFF2F2F2.toInt()
    private val muted = 0xFF8A8F99.toInt()
    private val accent = 0xFFFF6A13.toInt()

    private val dp get() = resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()

    private lateinit var rangeText: TextView
    private lateinit var detailText: TextView
    private lateinit var historyText: TextView
    private lateinit var litersInput: EditText
    private lateinit var odoInput: EditText
    private lateinit var fullSwitch: Switch
    private lateinit var levelBar: SeekBar
    private lateinit var levelLabel: TextView
    private lateinit var levelOdoInput: EditText
    private lateinit var ocrStatus: TextView
    private lateinit var tankInput: EditText
    private lateinit var reserveInput: EditText
    private var photoUri: Uri? = null
    /** Which odometer field the photo fills. */
    private var photoTarget: EditText? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PodController.init(this)
        window.statusBarColor = bg
        window.navigationBarColor = bg

        val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(16), px(8), px(16), px(24)) }

        c.addView(TextView(this).apply {
            text = "⛽  Tanque"; textSize = 26f; typeface = Typeface.DEFAULT_BOLD; setTextColor(fg)
            setPadding(px(4), px(8), 0, px(12))
        })

        // Summary
        val summary = box()
        rangeText = TextView(this).apply { textSize = 40f; typeface = Typeface.DEFAULT_BOLD; setTextColor(accent) }
        summary.addView(rangeText)
        detailText = TextView(this).apply { textSize = 14f; setTextColor(muted); setPadding(0, px(4), 0, 0) }
        summary.addView(detailText)
        c.addView(summary, MATCH_PARENT, WRAP_CONTENT)

        // Fill-up
        c.addView(section("Cargué combustible"))
        val fill = box()
        litersInput = field("Litros cargados (ej. 10,5)", decimal = true)
        fill.addView(litersInput)
        fullSwitch = Switch(this).apply {
            text = "Llené el tanque"; isChecked = true; setTextColor(fg); textSize = 16f; setPadding(0, px(8), 0, px(8))
        }
        fill.addView(fullSwitch)
        odoInput = field("Km del tablero (opcional, mejora el cálculo)", decimal = true)
        fill.addView(odoInput)
        fill.addView(photoButtons { odoInput })
        fill.addView(button("Guardar carga", accent) { saveFill() }, lp(top = 12))
        c.addView(fill, MATCH_PARENT, WRAP_CONTENT)

        ocrStatus = TextView(this).apply { textSize = 13f; setTextColor(muted); setPadding(px(4), px(8), 0, 0) }
        c.addView(ocrStatus)

        // Gauge reading
        c.addView(section("Marcar cuánto me queda"))
        val level = box()
        levelLabel = TextView(this).apply { textSize = 16f; setTextColor(fg) }
        level.addView(levelLabel)
        levelBar = SeekBar(this).apply {
            max = 8; progress = 4 // Hunter-style gauges have a handful of bars: steps of 1/8
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) = updateLevelLabel()
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        level.addView(levelBar, lp(top = 8))
        levelOdoInput = field("Km del tablero (opcional)", decimal = true)
        level.addView(levelOdoInput)
        level.addView(photoButtons { levelOdoInput })
        level.addView(button("Guardar nivel", cardHi) { saveLevel() }, lp(top = 12))
        c.addView(level, MATCH_PARENT, WRAP_CONTENT)

        // Settings
        c.addView(section("Ajustes del tanque"))
        val set = box()
        tankInput = field("Capacidad del tanque en litros", decimal = true).apply {
            setText(FuelStore.tankLiters.toString().removeSuffix(".0"))
        }
        set.addView(label("Capacidad (litros)")); set.addView(tankInput)
        reserveInput = field("Avisar cuando la autonomía baje de… km", decimal = false).apply {
            setText(FuelStore.reserveKm.toString())
        }
        set.addView(label("Aviso de reserva en el Tripper (km de autonomía)")); set.addView(reserveInput)
        val alerts = Switch(this).apply {
            text = "Avisar en el Tripper (reserva y rutas más largas que la autonomía)"
            isChecked = PodController.fuelAlerts; setTextColor(fg); setPadding(0, px(8), 0, px(8))
            setOnCheckedChangeListener { _, v -> PodController.setFuelAlerts(v) }
        }
        set.addView(alerts)
        set.addView(button("Guardar ajustes", cardHi) {
            val t = tankInput.text.toString().replace(',', '.').toDoubleOrNull()
            val r = reserveInput.text.toString().toIntOrNull()
            if (t != null && r != null) { FuelStore.setTank(t, r); toastLine("Ajustes guardados") }
            refresh()
        }, lp(top = 8))
        c.addView(set, MATCH_PARENT, WRAP_CONTENT)

        // History
        c.addView(section("Historial"))
        val hist = box()
        historyText = TextView(this).apply { textSize = 13f; setTextColor(fg); typeface = Typeface.MONOSPACE }
        hist.addView(historyText)
        hist.addView(button("Borrar el último registro", cardHi) { FuelStore.removeLast(); refresh() }, lp(top = 12))
        c.addView(hist, MATCH_PARENT, WRAP_CONTENT)

        val root = ScrollView(this).apply { setBackgroundColor(bg); addView(c, MATCH_PARENT, WRAP_CONTENT) }
        root.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(b.left, b.top, b.right, b.bottom)
            }
            insets
        }
        setContentView(root)
        updateLevelLabel()
        refresh()
    }

    // ---- Actions --------------------------------------------------------------------------------

    /** Odometer as typed: "12.345" and "12.345,6" use dots for thousands; "4567.8" or "4567,8" has a decimal. */
    private fun num(e: EditText): Double? {
        val t = e.text.toString().trim().replace(" ", "")
        val normalized = when {
            ',' in t -> t.replace(".", "").replace(',', '.')
            Regex("""^\d{1,3}(\.\d{3})+$""").matches(t) -> t.replace(".", "")
            else -> t
        }
        return normalized.toDoubleOrNull()
    }
    private fun liters(e: EditText) = e.text.toString().replace(',', '.').trim().toDoubleOrNull()

    private fun saveFill() {
        val l = liters(litersInput)
        if (l == null && !fullSwitch.isChecked) { toastLine("Poné cuántos litros cargaste"); return }
        FuelStore.addFill(l, fullSwitch.isChecked, num(odoInput))
        litersInput.setText(""); odoInput.setText("")
        toastLine(if (fullSwitch.isChecked) "Tanque lleno registrado" else "Carga registrada")
        refresh()
    }

    private fun saveLevel() {
        FuelStore.addLevel(levelBar.progress / 8.0, num(levelOdoInput))
        levelOdoInput.setText("")
        toastLine("Nivel registrado")
        refresh()
    }

    private fun updateLevelLabel() {
        val f = levelBar.progress / 8.0
        levelLabel.text = "Nivel: %d/8 · %.1f L · %d%%".format(levelBar.progress, f * FuelStore.tankLiters, (f * 100).toInt())
    }

    private fun toastLine(t: String) { ocrStatus.text = t }

    // ---- Photo → odometer ----------------------------------------------------------------------

    private fun photoButtons(target: () -> EditText): LinearLayout {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(button("📷  Foto del tablero", cardHi) { photoTarget = target(); takePhoto() },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = px(5); topMargin = px(8) })
        row.addView(button("🖼  Elegir foto", cardHi) {
            photoTarget = target()
            startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), REQ_PICK)
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = px(5); topMargin = px(8) })
        return row
    }

    private fun takePhoto() {
        val f = File(cacheDir, "photos").apply { mkdirs() }.let { File(it, "tablero.jpg") }
        val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
        photoUri = uri
        val i = Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, uri)
            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        runCatching { startActivityForResult(i, REQ_CAMERA) }.onFailure { toastLine("No hay app de cámara disponible") }
    }

    @Deprecated("Plain Activity result API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = when (requestCode) { REQ_CAMERA -> photoUri; REQ_PICK -> data?.data; else -> null } ?: return
        readOdometer(uri)
    }

    private fun readOdometer(uri: Uri) {
        toastLine("Leyendo la foto…")
        val image = runCatching { InputImage.fromFilePath(this, uri) }.getOrElse { toastLine("No se pudo abrir la foto"); return }
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).process(image)
            .addOnSuccessListener { result ->
                val found = OdometerReader.candidates(result.text)
                // Prefer a number close to what the app expects, when it has a previous reading.
                val expected = FuelStore.lastOdometer
                val best = if (expected != null) found.minByOrNull { kotlin.math.abs(it - expected) } else found.firstOrNull()
                if (best == null) {
                    toastLine("No encontré el kilometraje en la foto. Probá más de cerca y sin reflejos.")
                } else {
                    photoTarget?.setText(if (best % 1.0 == 0.0) best.toLong().toString() else "%.1f".format(best))
                    toastLine("Leí %s km. Revisalo antes de guardar.".format(photoTarget?.text))
                }
            }
            .addOnFailureListener { toastLine("No se pudo leer la foto: ${it.message}") }
    }

    // ---- Refresh --------------------------------------------------------------------------------

    private fun refresh() {
        val c = PodController
        val range = FuelStore.rangeKm
        rangeText.text = if (range == null) "Sin datos" else "%.0f %s".format(c.distIn(range), c.distUnit)
        val kml = FuelStore.kmPerLiter
        val tanks = FuelStore.learnedTanks
        detailText.text = buildString {
            if (range == null) append("Registrá una carga con tanque lleno para empezar.\n")
            else append("de autonomía estimada\n")
            FuelStore.litersLeft?.let { append("Quedan ~%.1f L (%d%%)\n".format(it, (it / FuelStore.tankLiters * 100).toInt())) }
            append("Rendimiento: %.1f km/l".format(kml))
            append(if (tanks == 0) " (estimado inicial, aprende con 2 tanques llenos)\n"
                else " (aprendido de $tanks tanque${if (tanks > 1) "s" else ""})\n")
            append("Desde el último registro: %.1f km por GPS".format(FuelStore.gpsKmSinceLast))
            if (c.routeTooLong) append("\n⚠ La ruta de Maps es más larga que tu autonomía")
        }
        val fmt = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())
        historyText.text = FuelStore.events.takeLast(12).reversed().joinToString("\n") { e ->
            val date = fmt.format(Date(e.time))
            val odo = e.odometerKm?.let { " · %.0f km".format(it) } ?: ""
            when (e) {
                is FuelEvent.Fill -> "$date  ${if (e.full) "lleno" else "carga"} ${e.liters?.let { "%.1f L".format(it) } ?: ""}$odo"
                is FuelEvent.Level -> "$date  nivel ${(e.fraction * 8).toInt()}/8$odo"
            } + " · +%.0f km GPS".format(e.gpsKmSincePrev)
        }.ifEmpty { "Todavía no hay registros." }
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
    private fun field(hint: String, decimal: Boolean) = EditText(this).apply {
        this.hint = hint; setTextColor(fg); setHintTextColor(muted); textSize = 17f
        inputType = InputType.TYPE_CLASS_NUMBER or (if (decimal) InputType.TYPE_NUMBER_FLAG_DECIMAL else 0)
    }
    private fun button(t: String, color: Int, onClick: () -> Unit) = TextView(this).apply {
        text = t; textSize = 15f; gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
        setTextColor(if (color == accent) 0xFF000000.toInt() else fg)
        background = rounded(color, 14); setPadding(px(12), px(14), px(12), px(14)); setOnClickListener { onClick() }
    }

    companion object {
        private const val REQ_CAMERA = 10
        private const val REQ_PICK = 11
    }
}
