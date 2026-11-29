package ar.nuezco.tripper.protocol

/**
 * Byte combinations to discover hidden fixed labels of the pod (like "ETA") by trying them on real hardware.
 * Each probe is a navigation screen with some bytes changed; the rider writes down what the pod shows.
 */
data class Probe(
    val name: String,
    val b8: Int = 0xFF, val b9: Int = 0xFF,
    val b10: Int = 0x41,
    val b11: Int, val b12: Int, val b13: Int,
    val small: Int = Icons.NONE,
)

object Probes {
    val ALL: List<Probe> = buildList {
        add(Probe("Sin línea de abajo", b11 = 0xFF, b12 = 0xFF, b13 = 0xFF))
        add(Probe("Hora 24 h (12:30)", b11 = 12, b12 = 30, b13 = 0))
        add(Probe("Hora con marca AM", b11 = 12 or 0x40, b12 = 30, b13 = 0))
        add(Probe("Hora con marca PM", b11 = 12 or 0x80, b12 = 30, b13 = 0))
        add(Probe("Hora con AM y PM", b11 = 12 or 0xC0, b12 = 30, b13 = 0))
        add(Probe("Distancia 250 m", b11 = 0x00, b12 = 0xFA, b13 = 1))
        add(Probe("Distancia 3,5 km", b11 = 0x00, b12 = 0x23, b13 = 2))
        // Unknown unit codes: maybe other labels (mi, ft, min, h…)
        for (u in 3..16) add(Probe("Unidad desconocida $u", b11 = 0x00, b12 = 0x2A, b13 = u))
        add(Probe("Unidad 0x40", b11 = 0x00, b12 = 0x2A, b13 = 0x40))
        add(Probe("Unidad 0x80", b11 = 0x00, b12 = 0x2A, b13 = 0x80))
        add(Probe("Unidad 0xFE", b11 = 0x00, b12 = 0x2A, b13 = 0xFE))
        // Byte 10 is always 0x41 in known apps: other values may switch the layout or the label.
        for (v in listOf(0x00, 0x01, 0x40, 0x42, 0x43, 0x44, 0x45, 0x46, 0x50, 0x61, 0x81, 0xC1)) {
            add(Probe("Byte 10 = 0x%02X con hora".format(v), b10 = v, b11 = 12, b12 = 30, b13 = 0))
        }
        // Bytes 8-9: suspected small distance next to the small arrow (radar).
        add(Probe("Distancia chica 100 (bytes 8-9) + flecha chica", b8 = 0, b9 = 100, b11 = 12, b12 = 30, b13 = 0,
            small = Icons.DEPART))
        add(Probe("Distancia chica 100 sin flecha chica", b8 = 0, b9 = 100, b11 = 12, b12 = 30, b13 = 0))
    }

    fun packet(icon: Int, probe: Probe, night: Boolean): ByteArray {
        val p = ByteArray(Pod.PACKET_SIZE)
        p[0] = 0x10; p[1] = 0x11; p[2] = icon.toByte()
        // Big number = icon code, so the rider can read it on the pod.
        p[3] = 0; p[4] = icon.toByte(); p[5] = 1
        p[6] = (if (night) 1 else 0).toByte()
        p[7] = probe.small.toByte()
        p[8] = probe.b8.toByte(); p[9] = probe.b9.toByte()
        p[10] = probe.b10.toByte()
        p[11] = probe.b11.toByte(); p[12] = probe.b12.toByte(); p[13] = probe.b13.toByte()
        return Packets.seal(p)
    }
}
