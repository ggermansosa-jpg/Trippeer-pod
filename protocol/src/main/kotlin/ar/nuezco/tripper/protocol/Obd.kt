package ar.nuezco.tripper.protocol

/** A live value the ECU can report through OBD-II mode 01. */
enum class ObdPid(val pid: Int, val label: String, val unit: String, val bytes: Int, val decode: (IntArray) -> Double) {
    LOAD(0x04, "Carga del motor", "%", 1, { it[0] * 100.0 / 255 }),
    ENGINE_TEMP(0x05, "Temperatura del motor", "°C", 1, { it[0] - 40.0 }),
    MAP(0x0B, "Presión de admisión", "kPa", 1, { it[0].toDouble() }),
    RPM(0x0C, "RPM", "rpm", 2, { (it[0] * 256 + it[1]) / 4.0 }),
    SPEED(0x0D, "Velocidad (ECU)", "km/h", 1, { it[0].toDouble() }),
    TIMING(0x0E, "Avance de encendido", "°", 1, { it[0] / 2.0 - 64 }),
    INTAKE_TEMP(0x0F, "Temperatura de admisión", "°C", 1, { it[0] - 40.0 }),
    THROTTLE(0x11, "Acelerador", "%", 1, { it[0] * 100.0 / 255 }),
    RUN_TIME(0x1F, "Tiempo desde el arranque", "s", 2, { (it[0] * 256 + it[1]).toDouble() }),
    MIL_DISTANCE(0x21, "Km con la luz de falla", "km", 2, { (it[0] * 256 + it[1]).toDouble() }),
    VOLTAGE(0x42, "Voltaje de batería", "V", 2, { (it[0] * 256 + it[1]) / 1000.0 }),
    AMBIENT(0x46, "Temperatura ambiente", "°C", 1, { it[0] - 40.0 }),
    OIL_TEMP(0x5C, "Temperatura de aceite", "°C", 1, { it[0] - 40.0 }),
    ;

    val command get() = "01%02X".format(pid)

    companion object {
        fun of(pid: Int) = entries.firstOrNull { it.pid == pid }
    }
}

/** Talking to an ELM327-style adapter: commands, and parsing of its text replies. Read-only by design. */
object Elm327 {
    /** Reset, no echo, no linefeeds, no spaces, no headers, automatic protocol. */
    val INIT = listOf("ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0")

    /** Bitmaps of supported PIDs: 01-20, 21-40, 41-60. */
    val SUPPORTED = listOf("0100", "0120", "0140")

    /**
     * Only reading is allowed from the console: AT settings and OBD modes 01 (live), 02 (freeze frame),
     * 03 (stored codes), 06 (tests), 07 (pending codes), 09 (vehicle info). Never 04 (clear codes) or
     * manufacturer write services.
     */
    fun isSafe(cmd: String): Boolean {
        val c = cmd.trim().uppercase().replace(" ", "")
        if (c.isEmpty()) return false
        if (c.startsWith("AT")) return !c.startsWith("ATMA") // monitor-all floods the link
        return c.length >= 2 && c.all { it.isDigit() || it in 'A'..'F' } && c.substring(0, 2) in setOf("01", "02", "03", "06", "07", "09")
    }

    /** Lines of hex data in a reply, without the prompt, echoes, "SEARCHING..." and status words. */
    fun dataLines(reply: String): List<String> = reply.replace('>', '\n').split('\r', '\n')
        .map { it.trim().replace(" ", "").uppercase() }
        .filter { it.isNotEmpty() && it.all { ch -> ch.isDigit() || ch in 'A'..'F' || ch == ':' } }
        .map { it.substringAfter(':') } // multi-frame CAN lines look like "0:43..."

    fun isError(reply: String): Boolean {
        val r = reply.uppercase()
        return listOf("NO DATA", "UNABLE TO CONNECT", "CAN ERROR", "BUS ERROR", "BUS INIT: ...ERROR", "STOPPED", "?", "ERROR")
            .any { it in r } && dataLines(reply).isEmpty()
    }

    private fun bytes(hex: String): IntArray = hex.chunked(2).filter { it.length == 2 }.map { it.toInt(16) }.toIntArray()

    /** Value of a mode-01 PID from the reply, or null. */
    fun parsePid(p: ObdPid, reply: String): Double? {
        for (line in dataLines(reply)) {
            val b = bytes(line)
            val i = indexOfHeader(b, 0x41, p.pid) ?: continue
            if (b.size >= i + 2 + p.bytes) return p.decode(b.copyOfRange(i + 2, i + 2 + p.bytes))
        }
        return null
    }

    private fun indexOfHeader(b: IntArray, mode: Int, pid: Int): Int? =
        (0 until b.size - 1).firstOrNull { b[it] == mode && b[it + 1] == pid }

    /** PIDs the ECU says it supports, from the replies to [SUPPORTED]. */
    fun parseSupported(replies: Map<String, String>): Set<Int> {
        val out = mutableSetOf<Int>()
        replies.forEach { (cmd, reply) ->
            val base = cmd.substring(2).toInt(16)
            for (line in dataLines(reply)) {
                val b = bytes(line)
                val i = indexOfHeader(b, 0x41, base) ?: continue
                if (b.size < i + 6) continue
                for (byte in 0 until 4) for (bit in 0 until 8) {
                    if (b[i + 2 + byte] and (0x80 shr bit) != 0) out += base + byte * 8 + bit + 1
                }
            }
        }
        return out
    }

    /**
     * Trouble codes from a mode 03 (reply 43) or 07 (reply 47) answer. On CAN the first byte after
     * the mode is the number of codes; older protocols send pairs padded with 00 00.
     */
    fun parseDtcs(reply: String, can: Boolean, mode: Int = 0x43): List<String> {
        val out = mutableListOf<String>()
        val lines = dataLines(reply)
        // CAN multi-frame: join everything after the first "43".
        val all = if (can) lines.joinToString("") else null
        val chunks = if (all != null) listOf(all) else lines
        for (line in chunks) {
            val b = bytes(line)
            var i = b.indexOf(mode)
            if (i < 0) continue
            i++
            if (can && i < b.size) i++ // count byte
            while (i + 1 < b.size) {
                val a = b[i]; val c = b[i + 1]
                if (a != 0 || c != 0) out += dtc(a, c)
                i += 2
            }
        }
        return out.distinct()
    }

    fun dtc(a: Int, b: Int): String = "${"PCBU"[a shr 6]}${(a shr 4) and 3}%X%02X".format(a and 0x0F, b)

    /** ELM "ATDPN" answers the protocol number, "A6" meaning automatic, found 6. 6..9 are CAN. */
    fun isCanProtocol(dpn: String): Boolean = dpn.trim().removePrefix(">").trim().uppercase().removePrefix("A").take(1) in setOf("6", "7", "8", "9")

    /** Short Spanish description for generic codes riders meet most; null = look it up. */
    fun describe(code: String): String? = DTC_NAMES[code]

    private val DTC_NAMES = mapOf(
        "P0105" to "Sensor de presión de admisión (MAP)", "P0106" to "Sensor MAP fuera de rango",
        "P0107" to "Sensor MAP señal baja", "P0108" to "Sensor MAP señal alta",
        "P0110" to "Sensor de temperatura de admisión", "P0112" to "Temp. admisión señal baja", "P0113" to "Temp. admisión señal alta",
        "P0115" to "Sensor de temperatura del motor", "P0117" to "Temp. motor señal baja", "P0118" to "Temp. motor señal alta",
        "P0120" to "Sensor del acelerador (TPS)", "P0122" to "TPS señal baja", "P0123" to "TPS señal alta",
        "P0130" to "Sonda lambda (O2)", "P0131" to "Sonda O2 voltaje bajo", "P0132" to "Sonda O2 voltaje alto",
        "P0133" to "Sonda O2 respuesta lenta", "P0134" to "Sonda O2 sin actividad", "P0135" to "Calefactor de sonda O2",
        "P0171" to "Mezcla pobre", "P0172" to "Mezcla rica",
        "P0201" to "Inyector", "P0230" to "Bomba de combustible (circuito)",
        "P0300" to "Fallo de encendido", "P0301" to "Fallo de encendido cilindro 1",
        "P0335" to "Sensor de posición del cigüeñal", "P0336" to "Sensor de cigüeñal fuera de rango",
        "P0351" to "Bobina de encendido",
        "P0500" to "Sensor de velocidad", "P0501" to "Sensor de velocidad fuera de rango",
        "P0505" to "Control de ralentí", "P0560" to "Voltaje del sistema", "P0562" to "Voltaje del sistema bajo",
        "P0563" to "Voltaje del sistema alto", "P0601" to "Memoria del ECU", "P0650" to "Luz de falla (circuito)",
        "P1693" to "Sensor de caída (inclinación)",
    )
}
