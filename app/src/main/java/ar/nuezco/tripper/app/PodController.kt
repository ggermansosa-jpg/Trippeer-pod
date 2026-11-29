package ar.nuezco.tripper.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.location.Location
import android.os.Handler
import android.os.Looper
import ar.nuezco.tripper.protocol.BottomLine
import ar.nuezco.tripper.protocol.CompassDir
import ar.nuezco.tripper.protocol.Icons
import ar.nuezco.tripper.protocol.NavInstruction
import ar.nuezco.tripper.protocol.Packets
import ar.nuezco.tripper.protocol.PodDistance
import java.util.Calendar
import kotlin.math.roundToInt

/** What the pod shows when there is no active navigation. */
enum class IdleMode { CLOCK, SPEEDO, COMPASS, ICON_EXPLORER }

/** What goes in the bottom line while navigating. */
enum class NavBottom { ARRIVAL, TIME_LEFT, DISTANCE_LEFT, SPEED }

/**
 * Brains of the app: keeps the link alive, decides which screen to show and re-sends it every 1.5 s
 * (the pod drops the link ~5 s after the last screen packet).
 */
@SuppressLint("StaticFieldLeak") // Holds the application context only.
object PodController : PodConnection.Listener {

    interface UiListener { fun onChanged() }

    private const val TICK_MS = 1_500L
    private const val NAV_STALE_MS = 90_000L

    private lateinit var app: Context
    private lateinit var link: PodConnection
    private val main = Handler(Looper.getMainLooper())
    private val uiListeners = mutableSetOf<UiListener>()

    var status = "Desconectado"; private set
    var awaitingPin = false; private set
    var wantConnected = false; private set

    // Settings (persisted)
    var idleMode = IdleMode.CLOCK; private set
    var navBottom = NavBottom.ARRIVAL; private set
    var nightAuto = true; private set
    var night = false; private set
    var explorerIcon = 0x09; private set
    var autoConnect = true; private set
    var callAlerts = true; private set
    var batteryAlerts = true; private set
    var greeting = true; private set
    var callDigits = true; private set

    /** Last packet put on the pod's screen (null = the pod's own clock). Used for the preview in the app. */
    var lastScreen: ByteArray? = null; private set
    /** Last 3 digits of the incoming caller's number, if known. */
    var callerDigits: Int? = null; private set

    // Greeting animation shown once when the bike is switched on.
    private var greetStart = 0L
    private var lastDropAt = 0L
    private const val GREET_MS = 3_500L

    // Alerts
    var callRinging = false; private set
    var batteryPercent = 100; private set
    var batteryCharging = false; private set
    private var batteryAlertUntil = 0L
    private var lastBatteryAlert = 0L
    private const val LOW_BATTERY = 15
    private const val BATTERY_ALERT_EVERY_MS = 5 * 60_000L
    private const val BATTERY_ALERT_SHOW_MS = 4_000L
    val batteryLow get() = batteryAlerts && !batteryCharging && batteryPercent <= LOW_BATTERY

    // Live data
    var nav: NavInstruction? = null; private set
    private var navAt = 0L
    var navSource: String? = null; private set
    var speedKmh = 0; private set
    var bearing: Float? = null; private set
    var tripMeters = 0.0; private set
    private var lastLoc: Location? = null
    private var compassDir: CompassDir? = null

    /** A screen was shown and we want the clock back: stop sending so the pod drops and comes back on its clock. */
    private var returningToClock = false
    private var shownScreen = false

    fun init(ctx: Context) {
        if (::app.isInitialized) return
        app = ctx.applicationContext
        link = PodConnection(app, this) { wantConnected && autoConnect }
        val p = prefs()
        idleMode = runCatching { IdleMode.valueOf(p.getString("idle", "CLOCK")!!) }.getOrDefault(IdleMode.CLOCK)
        navBottom = runCatching { NavBottom.valueOf(p.getString("bottom", "ARRIVAL")!!) }.getOrDefault(NavBottom.ARRIVAL)
        nightAuto = p.getBoolean("nightAuto", true)
        night = p.getBoolean("night", false)
        autoConnect = p.getBoolean("autoConnect", true)
        callAlerts = p.getBoolean("callAlerts", true)
        batteryAlerts = p.getBoolean("batteryAlerts", true)
        greeting = p.getBoolean("greeting", true)
        callDigits = p.getBoolean("callDigits", true)
    }

    private fun prefs() = app.getSharedPreferences("tripper", Context.MODE_PRIVATE)

    fun addListener(l: UiListener) { uiListeners += l }
    fun removeListener(l: UiListener) { uiListeners -= l }
    private fun changed() = uiListeners.toList().forEach { it.onChanged() }

    // ---- User actions ---------------------------------------------------------------------------

    fun connect() {
        wantConnected = true
        link.startScan()
        changed()
    }

    fun disconnect() {
        wantConnected = false
        main.removeCallbacks(tick)
        link.disconnect()
        awaitingPin = false
        changed()
    }

    fun shutdown() {
        disconnect()
        link.close()
    }

    val connected get() = link.ready

    fun submitPin(pin: String) {
        link.send(Packets.pin(pin))
        PodLog.add("PIN enviado")
        lastDevice?.let { prefs().edit().putBoolean("paired_${it.address}", true).apply() }
        awaitingPin = false
        main.postDelayed({ sendTime(); link.send(Packets.PING) }, 300)
        status = "Conectado"
        changed()
    }

    /** Forget pairing so the next connection asks the pod for a new PIN. */
    fun forgetPairing() {
        val p = prefs()
        p.edit().apply { p.all.keys.filter { it.startsWith("paired_") }.forEach { remove(it) } }.apply()
        PodLog.add("Vinculación olvidada: la próxima conexión pedirá PIN")
        changed()
    }

    fun setIdleMode(m: IdleMode) {
        if (m == idleMode) return
        val wasScreen = idleMode != IdleMode.CLOCK
        idleMode = m
        prefs().edit().putString("idle", m.name).apply()
        if (m == IdleMode.CLOCK && wasScreen && nav == null && shownScreen) beginReturnToClock()
        else returningToClock = false
        if (m != IdleMode.CLOCK) sendScreen()
        changed()
    }

    fun setNavBottom(b: NavBottom) {
        navBottom = b
        prefs().edit().putString("bottom", b.name).apply()
        sendScreen()
        changed()
    }

    fun setNight(auto: Boolean, manualNight: Boolean) {
        nightAuto = auto
        night = manualNight
        prefs().edit().putBoolean("nightAuto", auto).putBoolean("night", manualNight).apply()
        sendScreen()
        changed()
    }

    fun stepExplorer(delta: Int) {
        explorerIcon = (explorerIcon + delta + 256) % 256
        PodLog.add("Ícono de prueba 0x%02X".format(explorerIcon))
        sendScreen()
        changed()
    }

    fun setOptions(
        auto: Boolean = autoConnect, calls: Boolean = callAlerts, battery: Boolean = batteryAlerts,
        greet: Boolean = greeting, digits: Boolean = callDigits,
    ) {
        autoConnect = auto
        callAlerts = calls
        batteryAlerts = battery
        greeting = greet
        callDigits = digits
        prefs().edit().putBoolean("autoConnect", auto).putBoolean("callAlerts", calls)
            .putBoolean("batteryAlerts", battery).putBoolean("greeting", greet)
            .putBoolean("callDigits", digits).apply()
        if (!calls) callRinging = false
        afterOverlayChange()
        changed()
    }

    /** Incoming call started (true) or stopped ringing (false). */
    fun onCall(ringing: Boolean, caller: String? = null) {
        if (ringing) {
            val digits = caller?.filter { it.isDigit() }.orEmpty()
            callerDigits = if (digits.length >= 3) digits.takeLast(3).toInt() else null
        }
        if (!callAlerts || ringing == callRinging) return
        callRinging = ringing
        PodLog.add(if (ringing) "Llamada entrante" else "Fin de la llamada entrante")
        afterOverlayChange()
        changed()
    }

    fun onBattery(percent: Int, charging: Boolean) {
        val wasLow = batteryLow
        batteryPercent = percent
        batteryCharging = charging
        if (batteryLow && !wasLow) {
            PodLog.add("Batería del teléfono baja ($percent%)")
            lastBatteryAlert = 0L
        }
        if (wasLow != batteryLow) afterOverlayChange()
        changed()
    }

    private fun afterOverlayChange() {
        returningToClock = false
        if (currentScreen() == null && shownScreen) beginReturnToClock() else sendScreen()
    }

    fun resetTrip() {
        tripMeters = 0.0
        changed()
    }

    // ---- Data in --------------------------------------------------------------------------------

    fun onNavigation(source: String, n: NavInstruction) {
        val first = nav == null
        nav = n
        navAt = System.currentTimeMillis()
        navSource = source
        returningToClock = false
        if (first) link.send(Packets.navigation(Icons.ROUTE_STARTED, PodDistance.ofMeters(0), isNight()))
        sendScreen()
        changed()
    }

    fun onNavigationEnded(source: String) {
        if (navSource != source) return
        nav = null
        navSource = null
        if (idleMode == IdleMode.CLOCK && shownScreen) beginReturnToClock() else sendScreen()
        changed()
    }

    fun onLocation(loc: Location) {
        speedKmh = if (loc.hasSpeed()) (loc.speed * 3.6f).roundToInt() else 0
        if (loc.hasBearing() && loc.hasSpeed() && loc.speed > 1.5f) bearing = loc.bearing
        lastLoc?.let { prev ->
            if (loc.accuracy < 25f && loc.hasSpeed() && loc.speed > 1f) tripMeters += prev.distanceTo(loc)
        }
        lastLoc = loc
        changed()
    }

    // ---- Screens --------------------------------------------------------------------------------

    val nightNow get() = isNight()

    private fun isNight(): Boolean {
        if (!nightAuto) return night
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return h >= 20 || h < 7
    }

    private fun navBottomLine(n: NavInstruction): BottomLine = when (navBottom) {
        NavBottom.ARRIVAL -> n.arrival?.let { BottomLine.ArrivalTime24h(it.first, it.second) }
            ?: n.remainingMinutes?.let { arrivalFromMinutes(it) } ?: BottomLine.None
        NavBottom.TIME_LEFT -> n.remainingMinutes?.let { BottomLine.Duration(it / 60, it % 60) } ?: BottomLine.None
        NavBottom.DISTANCE_LEFT -> n.remainingMeters?.let { BottomLine.Distance(PodDistance.ofMeters(it)) }
            ?: BottomLine.None
        NavBottom.SPEED -> BottomLine.Distance(PodDistance.rawNumber(speedKmh))
    }

    private fun arrivalFromMinutes(min: Int): BottomLine {
        val c = Calendar.getInstance().apply { add(Calendar.MINUTE, min) }
        return BottomLine.ArrivalTime24h(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
    }

    private fun stableCompass(): CompassDir? {
        val b = bearing ?: return compassDir
        val cand = CompassDir.fromBearing(b)
        val cur = compassDir
        if (cur == null || cand == cur) { compassDir = cand; return cand }
        // Hysteresis: only switch sector when 10° past the boundary.
        val center = CompassDir.entries.indexOf(cur) * 45f
        var diff = (b - center) % 360f
        if (diff > 180f) diff -= 360f
        if (diff < -180f) diff += 360f
        if (kotlin.math.abs(diff) > 22.5f + 10f) compassDir = cand
        return compassDir
    }

    /** The packet that should be on the pod right now, or null for the pod's own clock. */
    private fun currentScreen(): ByteArray? {
        val now = System.currentTimeMillis()
        if (now - navAt > NAV_STALE_MS) nav = null
        val n = nav
        val nightNow = isNight()
        // Greeting: "route started" flag, then the compass spins once.
        val g = now - greetStart
        if (g in 0 until GREET_MS) {
            return if (g < 1_500) Packets.navigation(Icons.ROUTE_STARTED, PodDistance.NONE, nightNow)
            else Packets.compass(CompassDir.entries[((g - 1_500) / 250).toInt() % 8], nightNow)
        }
        // The pod draws the call icon itself; it must be re-sent while the phone rings.
        if (callRinging) return Packets.CALL
        if (batteryLow) {
            if (n == null && idleMode != IdleMode.ICON_EXPLORER) {
                return Packets.navigation(Icons.LOW_BATTERY, PodDistance.NONE, nightNow)
            }
            // While navigating, flash the warning for a few seconds every few minutes.
            if (now - lastBatteryAlert > BATTERY_ALERT_EVERY_MS) {
                lastBatteryAlert = now
                batteryAlertUntil = now + BATTERY_ALERT_SHOW_MS
            }
            if (now < batteryAlertUntil) return Packets.navigation(Icons.LOW_BATTERY, PodDistance.NONE, nightNow)
        }
        if (n != null) {
            val d = n.distanceMeters?.let { PodDistance.ofMeters(it) } ?: PodDistance.NONE
            return Packets.navigation(n.icon, d, nightNow, Icons.nextFor(n.icon), navBottomLine(n))
        }
        return when (idleMode) {
            IdleMode.CLOCK -> null
            IdleMode.SPEEDO -> Packets.speedometer(
                speedKmh, nightNow,
                BottomLine.Distance(PodDistance.ofMeters(tripMeters.toInt())),
            )
            IdleMode.COMPASS -> stableCompass()?.let { Packets.compass(it, nightNow) }
                ?: Packets.navigation(Icons.NO_DATA, PodDistance.NONE, nightNow)
            IdleMode.ICON_EXPLORER -> Packets.navigation(
                explorerIcon, PodDistance.rawNumber(explorerIcon), nightNow, Icons.NONE,
                BottomLine.None, ringByDistance = false,
            )
        }
    }

    private fun sendScreen() {
        if (!link.ready || awaitingPin || returningToClock) return
        val s = currentScreen() ?: return
        put(s)
    }

    /** Sends a screen packet. While ringing, the caller's last digits go underneath the call overlay. */
    private fun put(s: ByteArray) {
        shownScreen = true
        val digits = callerDigits
        if (s === Packets.CALL || (s.size > 1 && s[0] == 0x40.toByte() && s[1] == 0x05.toByte())) {
            if (callDigits && digits != null) {
                link.send(Packets.navigation(Icons.NONE, PodDistance.rawNumber(digits), isNight(), ringByDistance = false))
            }
        }
        link.send(s)
        lastScreen = s
    }

    private val greetFrames = object : Runnable {
        override fun run() {
            if (!link.ready || System.currentTimeMillis() - greetStart >= GREET_MS) {
                if (link.ready && currentScreen() == null) beginReturnToClock() else sendScreen()
                changed(); return
            }
            currentScreen()?.let { put(it) }
            changed()
            main.postDelayed(this, 250)
        }
    }

    private fun beginReturnToClock() {
        // The pod only goes back to its clock after it drops the link itself; stop sending and reconnect.
        returningToClock = true
        PodLog.add("Volviendo al reloj: el Tripper se va a desconectar unos segundos")
    }

    private fun sendTime() {
        val c = Calendar.getInstance()
        link.send(Packets.time24h(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE)))
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!link.ready) return
            if (!awaitingPin && !returningToClock) {
                val s = currentScreen()
                if (s != null) put(s) else { link.send(Packets.PING); lastScreen = null }
            } else if (awaitingPin) {
                link.send(Packets.PING)
            }
            main.postDelayed(this, TICK_MS)
        }
    }

    // ---- Link events ----------------------------------------------------------------------------

    private var lastDevice: BluetoothDevice? = null

    override fun onStatus(text: String) {
        status = text
        PodLog.add(text)
        changed()
    }

    override fun onReady(device: BluetoothDevice) {
        lastDevice = device
        shownScreen = false
        returningToClock = false
        val paired = prefs().getBoolean("paired_${device.address}", false)
        if (paired) {
            link.send(Packets.HANDSHAKE_RESUME)
            main.postDelayed({ sendTime() }, 200)
            main.postDelayed({ link.send(Packets.PING); link.send(Packets.PING) }, 350)
            main.postDelayed({
                status = "Conectado"
                // Greet when the bike was just switched on, not on the quick reconnects the pod needs.
                if (greeting && System.currentTimeMillis() - lastDropAt > 60_000L) {
                    greetStart = System.currentTimeMillis()
                    main.post(greetFrames)
                } else {
                    sendScreen()
                }
                changed()
            }, 700)
        } else {
            link.send(Packets.HANDSHAKE_SHOW_PIN)
            awaitingPin = true
            status = "Ingresá el PIN que muestra el Tripper"
        }
        main.removeCallbacks(tick)
        main.postDelayed(tick, TICK_MS)
        changed()
    }

    override fun onDisconnected(byPod: Boolean) {
        main.removeCallbacks(tick)
        main.removeCallbacks(greetFrames)
        lastDropAt = System.currentTimeMillis()
        lastScreen = null
        awaitingPin = false
        changed()
        // After the pod drops the link it advertises again right away: reconnect.
        // With auto-connect we also keep waiting after the bike is switched off.
        if (wantConnected && (byPod || autoConnect)) main.postDelayed({ if (wantConnected) link.startScan() }, 1_000)
    }

    override fun onPodWrote(data: ByteArray) {
        PodLog.add("← ${Packets.hex(data)}")
    }
}
