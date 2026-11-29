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

    /** Small "next" arrow that goes with a large icon. */
    fun nextFor(icon: Int): Int = when (icon) {
        KEEP_LEFT, EXIT_LEFT -> LANE_LEFT
        KEEP_RIGHT, EXIT_RIGHT -> LANE_RIGHT
        DESTINATION, REROUTING -> NONE
        else -> icon
    }
}
