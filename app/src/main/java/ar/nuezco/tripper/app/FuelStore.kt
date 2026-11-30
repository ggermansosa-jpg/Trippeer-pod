package ar.nuezco.tripper.app

import android.annotation.SuppressLint
import android.content.Context
import ar.nuezco.tripper.protocol.FuelEvent
import ar.nuezco.tripper.protocol.FuelModel
import org.json.JSONArray
import org.json.JSONObject

/** Saves fuel events and the GPS km ridden since the last one; answers range and consumption questions. */
@SuppressLint("StaticFieldLeak") // Application context only.
object FuelStore {
    private lateinit var app: Context
    private fun prefs() = app.getSharedPreferences("fuel", Context.MODE_PRIVATE)

    var events: List<FuelEvent> = emptyList(); private set
    var tankLiters = FuelModel.DEFAULT_TANK_L; private set
    var reserveKm = 40; private set
    /** GPS km ridden since the last event (persisted so a restart does not lose it). */
    var gpsKmSinceLast = 0.0; private set
    private var unsavedKm = 0.0

    val model get() = FuelModel(tankLiters)

    fun init(ctx: Context) {
        if (::app.isInitialized) return
        app = ctx.applicationContext
        val p = prefs()
        tankLiters = p.getFloat("tank", FuelModel.DEFAULT_TANK_L.toFloat()).toDouble()
        reserveKm = p.getInt("reserve", 40)
        gpsKmSinceLast = p.getFloat("gpsKm", 0f).toDouble()
        events = runCatching { parse(p.getString("events", "[]")!!) }.getOrDefault(emptyList())
    }

    // ---- Queries --------------------------------------------------------------------------------

    val kmPerLiter get() = model.kmPerLiter(events)
    val learnedTanks get() = model.segments(events).size
    val rangeKm: Double? get() = model.rangeKm(events, gpsKmSinceLast)
    val litersLeft: Double? get() = model.litersLeft(events, gpsKmSinceLast)
    val lastOdometer: Double? get() {
        var odo: Double? = null
        for (e in events) odo = e.odometerKm ?: odo?.plus(e.gpsKmSincePrev)
        return odo?.plus(gpsKmSinceLast)
    }

    // ---- Updates --------------------------------------------------------------------------------

    fun addRiddenKm(km: Double) {
        gpsKmSinceLast += km
        unsavedKm += km
        if (unsavedKm > 0.5) { unsavedKm = 0.0; prefs().edit().putFloat("gpsKm", gpsKmSinceLast.toFloat()).apply() }
    }

    fun addFill(liters: Double?, full: Boolean, odometer: Double?) =
        add(FuelEvent.Fill(System.currentTimeMillis(), odometer, gpsKmSinceLast, liters, full))

    fun addLevel(fraction: Double, odometer: Double?) =
        add(FuelEvent.Level(System.currentTimeMillis(), odometer, gpsKmSinceLast, fraction))

    fun removeLast() {
        if (events.isEmpty()) return
        val last = events.last()
        events = events.dropLast(1)
        gpsKmSinceLast += last.gpsKmSincePrev // the km go back to the open stretch
        save()
    }

    fun setTank(liters: Double, reserve: Int) {
        tankLiters = liters.coerceIn(3.0, 40.0)
        reserveKm = reserve.coerceIn(0, 200)
        prefs().edit().putFloat("tank", tankLiters.toFloat()).putInt("reserve", reserveKm).apply()
    }

    private fun add(e: FuelEvent) {
        events = events + e
        gpsKmSinceLast = 0.0
        save()
    }

    private fun save() {
        prefs().edit().putString("events", serialize(events)).putFloat("gpsKm", gpsKmSinceLast.toFloat()).apply()
    }

    // ---- JSON -----------------------------------------------------------------------------------

    private fun serialize(list: List<FuelEvent>): String = JSONArray().apply {
        list.forEach { e ->
            put(JSONObject().apply {
                put("t", e.time); put("gps", e.gpsKmSincePrev)
                e.odometerKm?.let { put("odo", it) }
                when (e) {
                    is FuelEvent.Fill -> { put("type", "fill"); put("full", e.full); e.liters?.let { put("l", it) } }
                    is FuelEvent.Level -> { put("type", "level"); put("f", e.fraction) }
                }
            })
        }
    }.toString()

    private fun parse(json: String): List<FuelEvent> {
        val a = JSONArray(json)
        return (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val odo = if (o.has("odo")) o.getDouble("odo") else null
            if (o.getString("type") == "level") FuelEvent.Level(o.getLong("t"), odo, o.getDouble("gps"), o.getDouble("f"))
            else FuelEvent.Fill(o.getLong("t"), odo, o.getDouble("gps"),
                if (o.has("l")) o.getDouble("l") else null, o.getBoolean("full"))
        }
    }
}
