package ar.nuezco.tripper.protocol

import java.util.UUID

/**
 * Tripper Pod BLE protocol (Royal Enfield navigation pod, BLE name "RE_DISP").
 *
 * Reconstructed from the community documentation (OpenTripper PROTOCOL.md, WazeTripper PROTOCOL.md).
 * Every packet is 20 bytes: 18 bytes payload + CRC-16/CCITT-FALSE (big-endian) over bytes [0..17].
 */
object Pod {
    const val DEVICE_NAME = "RE_DISP"
    val SERVICE_UUID: UUID = UUID.fromString("01FF0100-BA5E-F4EE-5CA1-EB1E5E4B1CE0")
    val CHAR_UUID: UUID = UUID.fromString("01FF0101-BA5E-F4EE-5CA1-EB1E5E4B1CE0")

    const val PACKET_SIZE = 20
    const val PAYLOAD_SIZE = 18
}

object Crc16 {
    /** CRC-16/CCITT-FALSE: poly 0x1021, init 0xFFFF, no reflection, no final XOR. */
    fun ccittFalse(data: ByteArray, length: Int = data.size): Int {
        var crc = 0xFFFF
        for (i in 0 until length) {
            crc = crc xor ((data[i].toInt() and 0xFF) shl 8)
            repeat(8) {
                crc = if (crc and 0x8000 != 0) (crc shl 1) xor 0x1021 else crc shl 1
                crc = crc and 0xFFFF
            }
        }
        return crc
    }
}

/** Distance as the pod encodes it: value + unit (1 = meters up to 999, 2 = tenths of km). */
data class PodDistance(val value: Int, val unit: Int) {
    companion object {
        val NONE = PodDistance(0xFFFF, 0xFF)

        fun ofMeters(meters: Int): PodDistance {
            val m = meters.coerceAtLeast(0)
            return if (m <= 999) PodDistance(m, 1)
            else PodDistance((m / 100).coerceAtMost(0xFFFE), 2)
        }

        /** A raw number shown with the "m" unit. Used to display speed and other numbers. */
        fun rawNumber(n: Int): PodDistance = PodDistance(n.coerceIn(0, 999), 1)
    }
}

/** What goes in the bottom line of the navigation screen (bytes 11..13). */
sealed class BottomLine {
    object None : BottomLine()
    data class Distance(val d: PodDistance) : BottomLine()
    data class Duration(val hours: Int, val minutes: Int) : BottomLine()
    data class ArrivalTime24h(val hour: Int, val minute: Int) : BottomLine()

    internal fun bytes(): ByteArray = when (this) {
        None -> byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte())
        is Distance -> byteArrayOf((d.value shr 8).toByte(), d.value.toByte(), d.unit.toByte())
        is Duration -> byteArrayOf(hours.coerceIn(0, 99).toByte(), minutes.coerceIn(0, 59).toByte(), 0)
        is ArrivalTime24h -> byteArrayOf(hour.coerceIn(0, 23).toByte(), minute.coerceIn(0, 59).toByte(), 0)
    }
}

enum class CompassDir(val code: Int) {
    N(0x10), NE(0x50), E(0x20), SE(0x70), S(0x40), SW(0x80), W(0x30), NW(0x60);

    companion object {
        fun fromBearing(deg: Float): CompassDir {
            val norm = ((deg % 360f) + 360f) % 360f
            val sector = (((norm + 22.5f) / 45f).toInt()) % 8
            return arrayOf(N, NE, E, SE, S, SW, W, NW)[sector]
        }
    }
}

object Packets {
    private fun build(vararg payload: Int): ByteArray {
        require(payload.size <= Pod.PAYLOAD_SIZE)
        val p = ByteArray(Pod.PACKET_SIZE)
        payload.forEachIndexed { i, b -> p[i] = b.toByte() }
        return seal(p)
    }

    /** Writes the CRC into bytes 18..19 and returns the same array. */
    fun seal(p: ByteArray): ByteArray {
        require(p.size == Pod.PACKET_SIZE)
        val crc = Crc16.ccittFalse(p, Pod.PAYLOAD_SIZE)
        p[18] = (crc shr 8).toByte()
        p[19] = crc.toByte()
        return p
    }

    /** New phone: the pod shows a 6-digit PIN on screen. */
    val HANDSHAKE_SHOW_PIN: ByteArray get() = build(0x21, 0x01)
    /** Phone already paired with this pod. */
    val HANDSHAKE_RESUME: ByteArray get() = build(0x21, 0x00)
    /** Generic keepalive. */
    val PING: ByteArray get() = build(0x03)
    /** Incoming-call overlay. */
    val CALL: ByteArray get() = build(0x40, 0x05)

    fun pin(pin: String): ByteArray {
        val digits = pin.filter { it.isDigit() }.take(6)
        val p = ByteArray(Pod.PACKET_SIZE)
        p[0] = 0x20
        digits.forEachIndexed { i, c -> p[1 + i] = c.code.toByte() }
        return seal(p)
    }

    fun time24h(hour: Int, minute: Int): ByteArray = build(0x50, hour.coerceIn(0, 23), minute.coerceIn(0, 59))

    fun navigation(
        icon: Int,
        distance: PodDistance,
        night: Boolean,
        nextIcon: Int = Icons.NONE,
        bottom: BottomLine = BottomLine.None,
        ringByDistance: Boolean = true,
    ): ByteArray {
        val p = ByteArray(Pod.PACKET_SIZE)
        p[0] = 0x10
        p[1] = 0x11
        p[2] = icon.toByte()
        p[3] = (distance.value shr 8).toByte()
        p[4] = distance.value.toByte()
        p[5] = distance.unit.toByte()
        val meters = if (distance.unit == 1) distance.value else distance.value * 100
        val intensity = if (ringByDistance && distance != PodDistance.NONE) ringIntensity(meters) else 0
        p[6] = (intensity or (if (night) 1 else 0)).toByte()
        p[7] = nextIcon.toByte()
        p[8] = 0xFF.toByte()
        p[9] = 0xFF.toByte()
        p[10] = 0x41
        bottom.bytes().copyInto(p, 11)
        return seal(p)
    }

    fun compass(dir: CompassDir, night: Boolean): ByteArray {
        val p = ByteArray(Pod.PACKET_SIZE)
        p[0] = 0x10
        p[1] = 0x11
        p[2] = 0x41
        p[6] = (if (night) 1 else 0).toByte()
        p[7] = 0xFF.toByte()
        p[11] = 0xFF.toByte()
        p[12] = 0xFF.toByte()
        p[13] = 0xFF.toByte()
        p[14] = dir.code.toByte()
        return seal(p)
    }

    /**
     * "Speedometer" (experiment): straight-arrow icon, the speed in km/h in the big number field (shown with "m"),
     * and an optional bottom line (for example trip distance).
     */
    fun speedometer(speedKmh: Int, night: Boolean, bottom: BottomLine = BottomLine.None): ByteArray =
        navigation(Icons.STRAIGHT, PodDistance.rawNumber(speedKmh), night, Icons.NONE, bottom, ringByDistance = false)

    /** Outer ring lights up as the maneuver gets closer. */
    fun ringIntensity(meters: Int): Int = when {
        meters <= 10 -> 0x50
        meters <= 20 -> 0x40
        meters <= 45 -> 0x30
        meters <= 70 -> 0x20
        meters <= 95 -> 0x10
        else -> 0x00
    }

    fun hex(p: ByteArray): String = p.joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }
}
