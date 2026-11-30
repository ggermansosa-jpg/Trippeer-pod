package ar.nuezco.tripper.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.SparseArray
import ar.nuezco.tripper.protocol.Packets
import ar.nuezco.tripper.protocol.Tpms
import ar.nuezco.tripper.protocol.TpmsReading

/**
 * Bluetooth tire-pressure caps: listens to their broadcasts (no pairing), keeps the latest reading of
 * the front and rear sensor, and logs unknown devices while the tire screen is open so new brands can
 * be decoded.
 */
@SuppressLint("StaticFieldLeak", "MissingPermission") // Application context only; permissions asked in MainActivity.
object TpmsStore {
    enum class Wheel(val label: String) { FRONT("Delantera"), REAR("Trasera") }

    data class Seen(val reading: TpmsReading, val at: Long, val rssi: Int)
    data class RawDevice(val address: String, val name: String?, val rssi: Int, val hex: String, val at: Long)

    private const val FRESH_MS = 10 * 60_000L
    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private fun prefs() = app.getSharedPreferences("tpms", Context.MODE_PRIVATE)

    // Settings
    var enabled = false; private set
    var alerts = true; private set
    var useBar = false; private set
    var frontId: String? = null; private set
    var rearId: String? = null; private set
    /** Royal Enfield Hunter 350 manual: 29 psi front, 33 psi rear (rider only). */
    var targetFront = 29.0; private set
    var targetRear = 33.0; private set

    /** Every sensor heard recently, by id. */
    val sensors = LinkedHashMap<String, Seen>()
    /** Devices with manufacturer data heard while learning, by address (for decoding new brands). */
    val raw = LinkedHashMap<String, RawDevice>()
    var onChange: (() -> Unit)? = null

    private var scanning = false
    private var learning = false

    fun init(ctx: Context) {
        if (::app.isInitialized) return
        app = ctx.applicationContext
        val p = prefs()
        enabled = p.getBoolean("enabled", false)
        alerts = p.getBoolean("alerts", true)
        useBar = p.getBoolean("bar", false)
        frontId = p.getString("front", null)
        rearId = p.getString("rear", null)
        targetFront = p.getFloat("tFront", 29f).toDouble()
        targetRear = p.getFloat("tRear", 33f).toDouble()
    }

    // ---- Queries --------------------------------------------------------------------------------

    fun idOf(w: Wheel) = if (w == Wheel.FRONT) frontId else rearId
    fun targetOf(w: Wheel) = if (w == Wheel.FRONT) targetFront else targetRear

    /** Latest reading of a wheel, if heard in the last few minutes. */
    fun reading(w: Wheel): TpmsReading? {
        val s = sensors[idOf(w) ?: return null] ?: return null
        return s.reading.takeIf { System.currentTimeMillis() - s.at < FRESH_MS }
    }

    fun isLow(w: Wheel) = reading(w)?.let { Tpms.isLow(it, targetOf(w)) } ?: false

    /** First wheel below its target, if alerts are on. */
    val lowWheel: Wheel? get() = if (!enabled || !alerts) null else Wheel.entries.firstOrNull { isLow(it) }

    /** Value as the pod shows it: whole psi, or bar with one decimal (shown like "2.1" km). */
    fun podValue(r: TpmsReading) = if (useBar) ar.nuezco.tripper.protocol.PodDistance.ofMeters((r.bar * 1000).toInt().coerceAtLeast(1000))
        else ar.nuezco.tripper.protocol.PodDistance.rawNumber(Math.round(r.psi).toInt())

    /** Target pressure in the pod's unit, for the bottom line of the alert. */
    fun podTarget(w: Wheel) = if (useBar) ar.nuezco.tripper.protocol.PodDistance.ofMeters((targetOf(w) * Tpms.KPA_PER_PSI * 10).toInt())
        else ar.nuezco.tripper.protocol.PodDistance.rawNumber(Math.round(targetOf(w)).toInt())

    fun format(r: TpmsReading) = if (useBar) "%.2f bar".format(r.bar) else "%.0f psi".format(r.psi)

    // ---- Settings -------------------------------------------------------------------------------

    fun setEnabled(on: Boolean) { enabled = on; save(); refreshScan() }
    fun setAlerts(on: Boolean) { alerts = on; save() }
    fun setUseBar(on: Boolean) { useBar = on; save() }
    fun setTargets(front: Double, rear: Double) {
        targetFront = front.coerceIn(10.0, 60.0); targetRear = rear.coerceIn(10.0, 60.0); save()
    }
    fun assign(w: Wheel, id: String?) {
        if (w == Wheel.FRONT) { frontId = id; if (rearId == id) rearId = null }
        else { rearId = id; if (frontId == id) frontId = null }
        save(); onChange?.invoke()
    }

    private fun save() {
        prefs().edit().putBoolean("enabled", enabled).putBoolean("alerts", alerts).putBoolean("bar", useBar)
            .putString("front", frontId).putString("rear", rearId)
            .putFloat("tFront", targetFront.toFloat()).putFloat("tRear", targetRear.toFloat()).apply()
    }

    // ---- Scanning -------------------------------------------------------------------------------

    /** Scan all devices (tire screen open) to find the sensors and log unknown formats. */
    fun setLearning(on: Boolean) { learning = on; if (!on) raw.clear(); refreshScan() }

    private var serviceRunning = false

    /** Called by the service when it starts and stops: while riding, only the known formats are scanned. */
    fun setServiceRunning(on: Boolean) { serviceRunning = on; refreshScan() }

    private fun refreshScan() {
        stopScan()
        if ((enabled && serviceRunning) || learning) startScan()
    }

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) = handle(result)
        override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach { handle(it) }
        override fun onScanFailed(errorCode: Int) { PodLog.add("Neumáticos: error de escaneo $errorCode") }
    }

    private fun startScan() {
        val scanner = (app.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter?.bluetoothLeScanner
            ?: return
        val settings = ScanSettings.Builder()
            .setScanMode(if (learning) ScanSettings.SCAN_MODE_LOW_LATENCY else ScanSettings.SCAN_MODE_LOW_POWER).build()
        // Android stops unfiltered scans with the screen off, so riding uses filters for the known formats.
        val filters = if (learning) emptyList() else
            (listOf(Tpms.COMPANY_TPMSII) + (0xEA80..0xEA83)).map {
                ScanFilter.Builder().setManufacturerData(it, ByteArray(0)).build()
            }
        runCatching { scanner.startScan(filters, settings, callback); scanning = true }
            .onFailure { PodLog.add("Neumáticos: no se pudo escanear: ${it.message}") }
    }

    private fun stopScan() {
        if (!scanning) return
        scanning = false
        runCatching {
            (app.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter?.bluetoothLeScanner?.stopScan(callback)
        }
    }

    private fun handle(result: ScanResult) {
        val rec = result.scanRecord ?: return
        val sparse: SparseArray<ByteArray> = rec.manufacturerSpecificData ?: return
        if (sparse.size() == 0) return
        val map = (0 until sparse.size()).associate { sparse.keyAt(it) to sparse.valueAt(it) }
        val now = System.currentTimeMillis()
        val reading = Tpms.decode(map)
        main.post {
            if (reading != null) {
                val first = reading.id !in sensors
                sensors[reading.id] = Seen(reading, now, result.rssi)
                if (first) PodLog.add("Neumáticos: sensor ${reading.id} ${format(reading)}")
            }
            if (learning) {
                val hex = map.entries.joinToString(" | ") { (id, d) -> "%04X: %s".format(id, Packets.hex(d)) }
                raw[result.device.address] = RawDevice(result.device.address, runCatching { result.device.name }.getOrNull()
                    ?: rec.deviceName, result.rssi, hex, now)
                if (raw.size > 40) raw.remove(raw.keys.first())
            }
            onChange?.invoke()
        }
    }
}
