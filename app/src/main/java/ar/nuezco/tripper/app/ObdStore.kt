package ar.nuezco.tripper.app

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import ar.nuezco.tripper.protocol.Elm327
import ar.nuezco.tripper.protocol.ObdPid

/**
 * Engine data from an ELM327 Bluetooth adapter plugged into the bike's diagnostic port.
 * Strictly read-only: live values (mode 01), stored and pending trouble codes (03, 07).
 */
@SuppressLint("StaticFieldLeak") // Application context only.
object ObdStore : ObdLink.Listener {
    enum class State { OFF, CONNECTING, INIT, SEARCHING, LIVE, NO_ECU }

    data class Value(val v: Double, val at: Long)

    private const val FRESH_MS = 5_000L
    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private fun prefs() = app.getSharedPreferences("obd", Context.MODE_PRIVATE)

    // Settings
    var address: String? = null; private set
    var deviceName: String? = null; private set
    var ble = false; private set
    var autoConnect = true; private set
    var alerts = true; private set
    /** Engine temperature alert in °C, 0 = off. */
    var tempLimit = 0; private set

    // State
    var state = State.OFF; private set
    var stateText = "Sin lector configurado"; private set
    var adapterInfo: String? = null; private set
    val values = mutableMapOf<ObdPid, Value>()
    var adapterVolts: Value? = null; private set
    var supported: Set<Int> = emptySet(); private set
    var stored: List<String>? = null; private set
    var pending: List<String>? = null; private set
    var lastCodesAt = 0L; private set
    private var can = false
    val console = ArrayDeque<String>()
    var onChange: (() -> Unit)? = null

    private var link: ObdLink? = null
    private var wanted = false
    private var buffer = StringBuilder()
    private var waiting: ((String) -> Unit)? = null
    private var timeout: Runnable? = null
    private var pollIndex = 0
    private var serviceRunning = false

    fun init(ctx: Context) {
        if (::app.isInitialized) return
        app = ctx.applicationContext
        val p = prefs()
        address = p.getString("address", null)
        deviceName = p.getString("name", null)
        ble = p.getBoolean("ble", false)
        autoConnect = p.getBoolean("auto", true)
        alerts = p.getBoolean("alerts", true)
        tempLimit = p.getInt("tempLimit", 0)
        if (address != null) stateText = "Desconectado"
    }

    // ---- Queries --------------------------------------------------------------------------------

    fun value(p: ObdPid): Double? = values[p]?.takeIf { System.currentTimeMillis() - it.at < FRESH_MS }?.v
    val live get() = state == State.LIVE
    /** Battery voltage: from the ECU if it reports it, otherwise as measured by the adapter. */
    val volts: Double? get() = value(ObdPid.VOLTAGE) ?: adapterVolts?.takeIf { System.currentTimeMillis() - it.at < 30_000 }?.v
    val engineTemp: Double? get() = value(ObdPid.OIL_TEMP) ?: value(ObdPid.ENGINE_TEMP)

    /** Charging problem: engine revving and the battery still under 12.4 V. */
    private var lowChargeSince = 0L
    val chargingLow: Boolean get() {
        val v = volts; val rpm = value(ObdPid.RPM)
        val bad = v != null && rpm != null && rpm > 2_000 && v < 12.4
        if (!bad) { lowChargeSince = 0; return false }
        if (lowChargeSince == 0L) lowChargeSince = System.currentTimeMillis()
        return System.currentTimeMillis() - lowChargeSince > 20_000
    }
    val overTemp get() = tempLimit > 0 && (engineTemp ?: 0.0) >= tempLimit
    val hasCodes get() = !stored.isNullOrEmpty()

    // ---- Settings -------------------------------------------------------------------------------

    fun choose(addr: String, name: String?, isBle: Boolean) {
        disconnect()
        address = addr; deviceName = name; ble = isBle
        stored = null; pending = null; supported = emptySet()
        prefs().edit().putString("address", addr).putString("name", name).putBoolean("ble", isBle).apply()
        connect()
    }
    fun setAutoConnect(on: Boolean) { autoConnect = on; prefs().edit().putBoolean("auto", on).apply() }
    fun setAlerts(on: Boolean) { alerts = on; prefs().edit().putBoolean("alerts", on).apply() }
    fun setTempLimit(c: Int) { tempLimit = c.coerceIn(0, 200); prefs().edit().putInt("tempLimit", tempLimit).apply() }

    /** The service connects on its own when the bike link starts, if auto-connect is on. */
    fun setServiceRunning(on: Boolean) {
        serviceRunning = on
        if (on && autoConnect && address != null && state == State.OFF) connect()
        if (!on && !uiOpen) disconnect()
    }
    var uiOpen = false

    // ---- Connection -----------------------------------------------------------------------------

    fun connect() {
        val a = address ?: return
        wanted = true
        if (state != State.OFF && state != State.NO_ECU) return
        setState(State.CONNECTING, "Conectando con ${deviceName ?: a}…")
        link?.close()
        link = ObdLink.create(app, a, ble, this).also { it.open() }
    }

    fun disconnect() {
        wanted = false
        main.removeCallbacksAndMessages(null)
        link?.close(); link = null
        waiting = null
        setState(State.OFF, if (address == null) "Sin lector configurado" else "Desconectado")
    }

    override fun onOpen() {
        setState(State.INIT, "Conectado al lector, iniciando…")
        buffer.clear()
        runInit(0)
    }

    override fun onText(text: String) {
        buffer.append(text)
        if ('>' in text) {
            val reply = buffer.toString()
            buffer.clear()
            timeout?.let { main.removeCallbacks(it) }
            val w = waiting; waiting = null
            w?.invoke(reply)
        }
    }

    override fun onClosed(reason: String) {
        log("✕ $reason")
        link = null; waiting = null
        main.removeCallbacksAndMessages(null)
        setState(State.OFF, reason)
        if (wanted && (serviceRunning || uiOpen)) main.postDelayed({ if (wanted && state == State.OFF) { connect() } }, 15_000)
    }

    /** Sends one command and waits for the ">" prompt. */
    private fun ask(cmd: String, timeoutMs: Long = 4_000, then: (String) -> Unit) {
        val l = link ?: return
        if (waiting != null) { main.postDelayed({ ask(cmd, timeoutMs, then) }, 200); return }
        waiting = { r -> log("$cmd → ${r.replace('\r', ' ').replace(">", "").trim()}"); then(r) }
        val t = Runnable { waiting = null; buffer.clear(); log("$cmd → (sin respuesta)"); then("") }
        timeout = t
        main.postDelayed(t, timeoutMs)
        l.send("$cmd\r")
    }

    private fun runInit(i: Int) {
        if (i >= Elm327.INIT.size) { probeEcu(); return }
        val cmd = Elm327.INIT[i]
        ask(cmd, if (cmd == "ATZ") 5_000 else 2_000) { r ->
            if (cmd == "ATZ") adapterInfo = r.replace('>', ' ').trim().lines().lastOrNull { it.isNotBlank() }?.trim()
            main.postDelayed({ runInit(i + 1) }, if (cmd == "ATZ") 600 else 50)
        }
    }

    /** First request makes the adapter search the bike's protocol (can take ~10 s). */
    private fun probeEcu() {
        setState(State.SEARCHING, "Buscando el ECU de la moto (contacto en ON)…")
        ask("0100", 15_000) { r ->
            if (Elm327.isError(r) || Elm327.dataLines(r).isEmpty()) {
                setState(State.NO_ECU, "El lector no encuentra el ECU. ¿Contacto en ON? ¿Cable adaptador bien enchufado?")
                main.postDelayed({ if (link != null) probeEcu() }, 10_000)
                return@ask
            }
            val replies = mutableMapOf("0100" to r)
            ask("ATDPN") { dpn ->
                can = Elm327.isCanProtocol(dpn)
                fun more(cmds: List<String>) {
                    val next = cmds.firstOrNull()
                    val sup = Elm327.parseSupported(replies)
                    if (next == null || (next.substring(2).toInt(16)) !in sup) { finishProbe(sup); return }
                    ask(next) { rr -> replies[next] = rr; more(cmds.drop(1)) }
                }
                more(listOf("0120", "0140"))
            }
        }
    }

    private fun finishProbe(sup: Set<Int>) {
        supported = sup
        log("PIDs: " + sup.sorted().joinToString(" ") { "%02X".format(it) })
        readCodes { setState(State.LIVE, "Leyendo la moto en vivo") }
    }

    /** Stored (03) and pending (07) trouble codes. */
    fun readCodes(then: () -> Unit = {}) {
        if (link == null || state == State.CONNECTING || state == State.INIT) return
        ask("03", 6_000) { r ->
            stored = if (Elm327.isError(r) && "NO DATA" !in r.uppercase()) stored else Elm327.parseDtcs(r, can, 0x43)
            ask("07", 6_000) { p ->
                pending = if (Elm327.isError(p) && "NO DATA" !in p.uppercase()) pending else Elm327.parseDtcs(p, can, 0x47)
                lastCodesAt = System.currentTimeMillis()
                stored?.takeIf { it.isNotEmpty() }?.let { log("Fallas: ${it.joinToString()}") }
                changed()
                then()
                schedulePoll()
            }
        }
    }

    /** Live values, round robin: RPM and speed every other request, the rest in turn. */
    private val pollRunnable = Runnable { poll() }

    private fun schedulePoll(delay: Long = 60) {
        main.removeCallbacks(pollRunnable)
        main.postDelayed(pollRunnable, delay)
    }

    private fun poll() {
        if (link == null || state != State.LIVE) return
        if (waiting != null) { schedulePoll(200); return }
        val slow = POLL_SLOW.filter { it.pid in supported }
        val fast = POLL_FAST.filter { it.pid in supported }
        pollIndex++
        if (pollIndex % 40 == 0) {
            ask("ATRV", 2_000) { r ->
                Regex("""(\d{1,2}\.\d)\s*V""").find(r)?.let { adapterVolts = Value(it.groupValues[1].toDouble(), System.currentTimeMillis()) }
                next()
            }
            return
        }
        val p = if (pollIndex % 2 == 0 && fast.isNotEmpty()) fast[(pollIndex / 2) % fast.size]
            else slow.getOrNull((pollIndex / 2) % slow.size.coerceAtLeast(1)) ?: fast.firstOrNull()
        if (p == null) { schedulePoll(2_000); return }
        ask(p.command, 2_000) { r ->
            Elm327.parsePid(p, r)?.let { values[p] = Value(it, System.currentTimeMillis()) }
            next()
        }
    }

    private fun next() {
        changed()
        schedulePoll()
    }

    /** One command typed in the console (read-only commands only). */
    fun console(cmd: String): Boolean {
        val c = cmd.trim().uppercase()
        if (!Elm327.isSafe(c) || link == null || (state != State.LIVE && state != State.NO_ECU)) return false
        val prev = state
        state = State.INIT // pause polling
        ask(c, 6_000) { state = prev; schedulePoll(); changed() }
        return true
    }

    private val POLL_FAST = listOf(ObdPid.RPM, ObdPid.SPEED, ObdPid.THROTTLE)
    private val POLL_SLOW = listOf(ObdPid.ENGINE_TEMP, ObdPid.OIL_TEMP, ObdPid.VOLTAGE, ObdPid.LOAD, ObdPid.INTAKE_TEMP,
        ObdPid.MAP, ObdPid.TIMING, ObdPid.AMBIENT, ObdPid.RUN_TIME, ObdPid.MIL_DISTANCE)

    private fun setState(s: State, text: String) {
        state = s; stateText = text
        changed()
    }

    private fun log(t: String) {
        console.addLast(t)
        while (console.size > 80) console.removeFirst()
        PodLog.add("OBD $t")
    }

    private var lastChange = 0L
    private var changeQueued = false

    /** Live polling updates many times a second: tell the UI at most twice a second. */
    private fun changed() {
        val now = System.currentTimeMillis()
        if (now - lastChange >= 500) { lastChange = now; onChange?.invoke(); return }
        if (changeQueued) return
        changeQueued = true
        main.postDelayed({ changeQueued = false; lastChange = System.currentTimeMillis(); onChange?.invoke() }, 500)
    }
}
