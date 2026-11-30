package ar.nuezco.tripper.protocol

/**
 * Icon codes for bytes [2] (large) and [7] (small "next" arrow).
 * Codes marked "confirmed" were seen on real pods by the community; others are documented guesses.
 */
object Icons {
    const val DESTINATION = 0x00
    const val FORK_RIGHT = 0x05
    const val FORK_LEFT = 0x06
    const val STRAIGHT = 0x09 // confirmed
    const val TURN_LEFT = 0x14 // confirmed
    const val TURN_RIGHT = 0x15 // confirmed
    const val SHARP_LEFT = 0x16
    const val SHARP_RIGHT = 0x17
    const val SLIGHT_LEFT = 0x18
    const val SLIGHT_RIGHT = 0x19
    const val UTURN_CW = 0x1A
    const val MERGE = 0x1B
    const val REROUTING = 0x1C
    const val KEEP_RIGHT = 0x27 // confirmed
    const val KEEP_LEFT = 0x28 // confirmed
    const val LANE_LEFT = 0x2B
    const val LANE_RIGHT = 0x2C
    const val EXIT_RIGHT = 0x2D // confirmed
    const val EXIT_LEFT = 0x2E // confirmed
    const val ROUNDABOUT_CCW = 0x31
    const val DEPART = 0x3C
    const val UTURN = 0x3D
    const val FERRY = 0x3E
    const val NO_DATA = 0x42
    /** "Speed limit exceeded" according to community notes (not confirmed on hardware). */
    const val SPEED_ALERT = 0x43
    /** "Road hazard" according to community notes (not confirmed). Used for the fuel reserve warning. */
    const val FUEL_ALERT = 0x40
    const val LOW_BATTERY = 0x44
    const val ROUTE_STARTED = 0x45
    const val NONE = 0xFF

    /**
     * Roundabout with exit number. Argentina drives on the right (counter-clockwise roundabouts):
     * 0x32 + (exit-1). Left-hand traffic uses 0x0B + (exit-1).
     */
    fun roundabout(exit: Int, rightHandTraffic: Boolean = true): Int {
        val e = exit.coerceIn(1, 9)
        return (if (rightHandTraffic) 0x32 else 0x0B) + (e - 1)
    }

    private val NAMES = mapOf(
        DESTINATION to "destino", 0x01 to "destino a la izquierda", 0x02 to "destino a la derecha",
        0x03 to "incorporarse a la derecha", 0x04 to "incorporarse a la izquierda",
        FORK_RIGHT to "bifurcación derecha", FORK_LEFT to "bifurcación izquierda",
        0x07 to "salida derecha", 0x08 to "salida izquierda", STRAIGHT to "derecho",
        0x0A to "rotonda (horaria)", TURN_LEFT to "girar a la izquierda", TURN_RIGHT to "girar a la derecha",
        SHARP_LEFT to "giro cerrado izquierda", SHARP_RIGHT to "giro cerrado derecha",
        SLIGHT_LEFT to "leve izquierda", SLIGHT_RIGHT to "leve derecha", UTURN_CW to "vuelta en U (horaria)",
        MERGE to "incorporarse", REROUTING to "recalculando", KEEP_RIGHT to "mantenerse a la derecha",
        KEEP_LEFT to "mantenerse a la izquierda", LANE_LEFT to "carril izquierdo", LANE_RIGHT to "carril derecho",
        EXIT_RIGHT to "salida derecha (autopista)", EXIT_LEFT to "salida izquierda (autopista)",
        ROUNDABOUT_CCW to "rotonda", DEPART to "partida", UTURN to "vuelta en U", FERRY to "ferry",
        0x3F to "tren/ferry", 0x41 to "brújula", SPEED_ALERT to "exceso de velocidad (sin confirmar)", FUEL_ALERT to "peligro (sin confirmar), usado para reserva", NO_DATA to "sin datos móviles", LOW_BATTERY to "batería baja",
        ROUTE_STARTED to "ruta iniciada", NONE to "vacío",
    )

    /** Known name of an icon code, if the community has identified it. */
    fun name(code: Int): String? = NAMES[code]
        ?: if (code in 0x0B..0x13) "rotonda salida ${code - 0x0A} (mano izquierda)"
        else if (code in 0x32..0x3A) "rotonda salida ${code - 0x31}"
        else null

    /** Small "next" arrow that goes with a large icon. */
    fun nextFor(icon: Int): Int = when (icon) {
        KEEP_LEFT, EXIT_LEFT -> LANE_LEFT
        KEEP_RIGHT, EXIT_RIGHT -> LANE_RIGHT
        DESTINATION, REROUTING -> NONE
        else -> icon
    }
}
