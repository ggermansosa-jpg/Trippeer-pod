package ar.nuezco.tripper.protocol

/** One thing the rider told the app about fuel. */
sealed class FuelEvent {
    abstract val time: Long
    /** Odometer reading from the dashboard, if the rider entered it. */
    abstract val odometerKm: Double?
    /** GPS kilometres counted by the app since the previous event. */
    abstract val gpsKmSincePrev: Double

    /** Fuel added. [full] = filled up to the brim. */
    data class Fill(
        override val time: Long, override val odometerKm: Double?, override val gpsKmSincePrev: Double,
        val liters: Double?, val full: Boolean,
    ) : FuelEvent()

    /** The rider read the gauge: [fraction] of the tank left (0..1). */
    data class Level(
        override val time: Long, override val odometerKm: Double?, override val gpsKmSincePrev: Double,
        val fraction: Double,
    ) : FuelEvent()
}

/**
 * Learns the bike's consumption from fill-ups and estimates the fuel left and the range.
 *
 * - km/l is learned from full-to-full segments: liters put in at the second full fill (plus partial fills in
 *   between) divided by the distance ridden (odometer difference when both readings exist, otherwise GPS km).
 * - Fuel left is tracked forward from the last event and reduced by the km ridden since then.
 */
class FuelModel(
    val tankLiters: Double = DEFAULT_TANK_L,
    val defaultKmPerLiter: Double = DEFAULT_KM_PER_L,
) {
    companion object {
        /** Hunter 350 tank (manufacturer spec ~13 L). Editable in the app. */
        const val DEFAULT_TANK_L = 13.0
        /** Starting guess until enough fill-ups are logged. */
        const val DEFAULT_KM_PER_L = 35.0
    }

    data class Segment(val km: Double, val liters: Double) { val kmPerLiter get() = km / liters }

    /** Full-to-full segments usable for learning. */
    fun segments(events: List<FuelEvent>): List<Segment> {
        val out = mutableListOf<Segment>()
        var startOdo: Double? = null
        var gpsKm = 0.0
        var liters = 0.0
        var open = false
        for (e in events) {
            if (open) gpsKm += e.gpsKmSincePrev
            if (e is FuelEvent.Fill) {
                if (open) liters += e.liters ?: Double.NaN
                if (e.full) {
                    if (open && !liters.isNaN() && liters > 0.3) {
                        val km = if (startOdo != null && e.odometerKm != null && e.odometerKm > startOdo)
                            e.odometerKm - startOdo else gpsKm
                        val seg = Segment(km, liters)
                        // Ignore impossible values (typos, GPS off most of the ride).
                        if (km > 20 && seg.kmPerLiter in 10.0..80.0) out += seg
                    }
                    open = true; startOdo = e.odometerKm; gpsKm = 0.0; liters = 0.0
                }
            }
        }
        return out
    }

    /** Learned km per liter (distance-weighted over the last 5 segments), or the default. */
    fun kmPerLiter(events: List<FuelEvent>): Double {
        val segs = segments(events).takeLast(5)
        if (segs.isEmpty()) return defaultKmPerLiter
        return segs.sumOf { it.km } / segs.sumOf { it.liters }
    }

    fun isLearned(events: List<FuelEvent>) = segments(events).isNotEmpty()

    /** Estimated liters in the tank now. [gpsKmSinceLast] = km ridden since the last event. */
    fun litersLeft(events: List<FuelEvent>, gpsKmSinceLast: Double, odometerNow: Double? = null): Double? {
        val kml = kmPerLiter(events)
        var fuel: Double? = null
        var lastOdo: Double? = null
        for (e in events) {
            fuel = fuel?.let { it - e.gpsKmSincePrev / kml }
            when (e) {
                is FuelEvent.Fill -> fuel = if (e.full) tankLiters else (fuel?.plus(e.liters ?: 0.0))
                is FuelEvent.Level -> fuel = e.fraction.coerceIn(0.0, 1.0) * tankLiters
            }
            fuel = fuel?.coerceIn(0.0, tankLiters)
            lastOdo = e.odometerKm ?: lastOdo?.plus(e.gpsKmSincePrev)
        }
        val ridden = if (odometerNow != null && lastOdo != null && odometerNow >= lastOdo) odometerNow - lastOdo
            else gpsKmSinceLast
        return fuel?.let { (it - ridden / kml).coerceIn(0.0, tankLiters) }
    }

    /** Estimated range in km, or null until the first fill or level is logged. */
    fun rangeKm(events: List<FuelEvent>, gpsKmSinceLast: Double, odometerNow: Double? = null): Double? =
        litersLeft(events, gpsKmSinceLast, odometerNow)?.let { it * kmPerLiter(events) }
}

/** Finds the odometer in text read from a photo of the dashboard. */
object OdometerReader {
    private val NUMBER = Regex("""(?<![\d.,])(\d{1,3}(?:[.,]\d{3})+|\d{3,6})(?:[.,](\d))?(?![\d])""")

    /** Candidate readings, most likely first (largest plausible number with 3+ digits). */
    fun candidates(text: String): List<Double> =
        NUMBER.findAll(text).mapNotNull { m ->
            val whole = m.groupValues[1].replace(".", "").replace(",", "").toDoubleOrNull() ?: return@mapNotNull null
            val tenth = m.groupValues[2].toIntOrNull()
            if (tenth != null && whole < 10_000) whole + tenth / 10.0 else whole
        }.filter { it in 10.0..999_999.0 }.distinct().sortedDescending().toList()
}
