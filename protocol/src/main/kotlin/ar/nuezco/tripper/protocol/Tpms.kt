package ar.nuezco.tripper.protocol

/** One reading from a Bluetooth tire-pressure valve cap. */
data class TpmsReading(
    /** Stable id of the sensor (its address as broadcast), e.g. "80EACA108A78". */
    val id: String,
    val pressureKpa: Double,
    val tempC: Double?,
    val batteryPct: Int?,
    /** Wheel slot printed on the cap by some kits (1..4), if the format carries it. */
    val slot: Int?,
    val format: String,
) {
    val psi get() = pressureKpa / Tpms.KPA_PER_PSI
    val bar get() = pressureKpa / 100.0
}

/**
 * Decoders for the advertising packets of cheap BLE TPMS caps. They broadcast without pairing.
 * Brands differ: unknown formats are logged raw in the app so they can be added here.
 */
object Tpms {
    const val KPA_PER_PSI = 6.894757

    /**
     * Most common Chinese caps (app "TPMSII" and clones). Manufacturer data, company id 0x0100
     * (bytes 00 01 on air), then 16 bytes:
     * [0..5] sensor address (80|81|82|83 EA CA ..; the low nibble of byte 0 is the wheel slot),
     * [6..9] pressure in Pa, little-endian, [10..13] temperature in 0.01 °C, little-endian,
     * [14] battery %, [15] alarm flags.
     */
    const val COMPANY_TPMSII = 0x0100

    /**
     * Decodes one advertisement given its manufacturer data (company id -> payload without the id),
     * as Android's ScanRecord exposes it. Returns null if no known format matches.
     */
    fun decode(manufacturerData: Map<Int, ByteArray>): TpmsReading? {
        manufacturerData[COMPANY_TPMSII]?.let { d -> decodeTpmsii(d)?.let { return it } }
        // Some clones put the whole 18 bytes behind another id: look for the EA CA signature anywhere.
        for ((id, d) in manufacturerData) {
            val full = byteArrayOf(id.toByte(), (id shr 8).toByte()) + d
            for (i in 0..full.size - 16) {
                val b0 = full[i].toInt() and 0xFF
                if (b0 in 0x80..0x83 && full[i + 1] == 0xEA.toByte() && full[i + 2] == 0xCA.toByte()) {
                    decodeTpmsii(full.copyOfRange(i, i + 16))?.let { return it }
                }
            }
        }
        return null
    }

    private fun decodeTpmsii(d: ByteArray): TpmsReading? {
        if (d.size < 16) return null
        val pa = le32(d, 6)
        val temp = le32(d, 10).toInt() / 100.0
        val kpa = pa / 1000.0
        if (kpa < 0 || kpa > 1_000 || temp < -40 || temp > 125) return null
        val b0 = d[0].toInt() and 0xFF
        return TpmsReading(
            id = d.copyOfRange(0, 6).joinToString("") { "%02X".format(it) },
            pressureKpa = kpa,
            tempC = temp,
            batteryPct = (d[14].toInt() and 0xFF).takeIf { it in 0..100 },
            slot = if (b0 in 0x80..0x83) (b0 and 0x0F) + 1 else null,
            format = "TPMSII",
        )
    }

    private fun le32(d: ByteArray, o: Int): Long =
        (d[o].toLong() and 0xFF) or ((d[o + 1].toLong() and 0xFF) shl 8) or
            ((d[o + 2].toLong() and 0xFF) shl 16) or ((d[o + 3].toLong() and 0xFF) shl 24)

    /** Lower than this fraction of the target pressure counts as low. */
    const val LOW_FRACTION = 0.85

    fun isLow(r: TpmsReading, targetPsi: Double): Boolean = targetPsi > 0 && r.psi < targetPsi * LOW_FRACTION
}
