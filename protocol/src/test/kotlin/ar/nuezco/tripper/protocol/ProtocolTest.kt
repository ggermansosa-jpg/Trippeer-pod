package ar.nuezco.tripper.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class ProtocolTest {
    private fun tail(p: ByteArray) = "%02X %02X".format(p[18].toInt() and 0xFF, p[19].toInt() and 0xFF)

    @Test fun fixedPacketsMatchDocumentedCrc() {
        assertEquals("50 A7", tail(Packets.HANDSHAKE_SHOW_PIN))
        assertEquals("40 45", tail(Packets.HANDSHAKE_RESUME))
        assertEquals("45 D9", tail(Packets.PING))
        assertEquals(20, Packets.PING.size)
    }

    @Test fun pinIsAscii() {
        val p = Packets.pin("123456")
        assertEquals("20 31 32 33 34 35 36 00", Packets.hex(p).substring(0, 23))
    }

    @Test fun distanceEncoding() {
        assertEquals(PodDistance(250, 1), PodDistance.ofMeters(250))
        assertEquals(PodDistance(35, 2), PodDistance.ofMeters(3500))
        assertEquals(PodDistance(229, 2), PodDistance.ofMeters(22_900))
    }

    @Test fun navigationLayout() {
        val p = Packets.navigation(Icons.TURN_RIGHT, PodDistance.ofMeters(250), night = true,
            nextIcon = Icons.TURN_RIGHT, bottom = BottomLine.ArrivalTime24h(12, 30))
        assertEquals("10 11 15 00 FA 01 01 15 FF FF 41 0C 1E 00 00 00 00 00", Packets.hex(p).substring(0, 53))
    }

    @Test fun ringIntensityNearManeuver() {
        val p = Packets.navigation(Icons.TURN_LEFT, PodDistance.ofMeters(15), night = false)
        assertEquals(0x40, p[6].toInt())
    }

    @Test fun compassPacket() {
        val p = Packets.compass(CompassDir.fromBearing(95f), night = false)
        assertEquals(0x41, p[2].toInt())
        assertEquals(0x20, p[14].toInt())
        assertEquals(CompassDir.N, CompassDir.fromBearing(350f))
        assertEquals(CompassDir.NE, CompassDir.fromBearing(30f))
    }

    @Test fun speedometer() {
        val p = Packets.speedometer(87, night = false)
        assertEquals(Icons.STRAIGHT, p[2].toInt())
        assertEquals(87, p[4].toInt())
        assertEquals(1, p[5].toInt())
        assertEquals(0, p[6].toInt())
    }

    @Test fun parsesSpanishGoogleMaps() {
        assertEquals(Icons.TURN_RIGHT, ManeuverParser.iconFor("Gira a la derecha hacia Av. Amadeo Sabattini"))
        assertEquals(Icons.TURN_LEFT, ManeuverParser.iconFor("Doblá a la izquierda en Rawson"))
        assertEquals(Icons.STRAIGHT, ManeuverParser.iconFor("Sigue derecho por Gral. de la Quintana"))
        assertEquals(Icons.SLIGHT_RIGHT, ManeuverParser.iconFor("Gira levemente a la derecha"))
        assertEquals(Icons.SHARP_LEFT, ManeuverParser.iconFor("Gira bruscamente a la izquierda"))
        assertEquals(Icons.KEEP_LEFT, ManeuverParser.iconFor("Mantente a la izquierda"))
        assertEquals(Icons.EXIT_RIGHT, ManeuverParser.iconFor("Toma la salida a la derecha"))
        assertEquals(Icons.UTURN, ManeuverParser.iconFor("Gira en U"))
        assertEquals(Icons.DESTINATION, ManeuverParser.iconFor("Llegaste a tu destino"))
        assertEquals(Icons.roundabout(2), ManeuverParser.iconFor("En la rotonda, toma la segunda salida"))
        assertEquals(Icons.roundabout(3), ManeuverParser.iconFor("En 200 m, en la rotonda toma la 3.ª salida"))
        assertEquals(Icons.REROUTING, ManeuverParser.iconFor("Recalculando…"))
    }

    @Test fun parsesEnglish() {
        assertEquals(Icons.TURN_LEFT, ManeuverParser.iconFor("Turn left onto Main St"))
        assertEquals(Icons.roundabout(1), ManeuverParser.iconFor("At the roundabout, take the 1st exit"))
    }

    @Test fun parsesWholeNotification() {
        val n = ManeuverParser.parse(
            primary = listOf("300 m", "Gira a la derecha hacia Rawson"),
            secondary = listOf("12 min · 4,6 km · Llegada: 12:30"),
        )
        assertNotNull(n)
        assertEquals(Icons.TURN_RIGHT, n.icon)
        assertEquals(300, n.distanceMeters)
        assertEquals(4600, n.remainingMeters)
        assertEquals(12, n.remainingMinutes)
        assertEquals(12 to 30, n.arrival)
    }

    @Test fun parsesHeadingToward() {
        assertEquals(Icons.STRAIGHT, ManeuverParser.iconFor("en dirección a Nicaragua"))
        val n = ManeuverParser.parse(listOf("150 m", "Algo desconocido"), listOf("13 min · 6,0 km · 15:50"))
        assertNotNull(n)
        assertEquals(Icons.STRAIGHT, n.icon)
        assertEquals(150, n.distanceMeters)
    }

    @Test fun iconNames() {
        assertEquals("derecho", Icons.name(0x09))
        assertEquals("rotonda salida 2", Icons.name(0x33))
        assertEquals(null, Icons.name(0x99))
    }

    @Test fun probesAreValidPackets() {
        Probes.ALL.forEach { pr ->
            val p = Probes.packet(0x09, pr, night = false)
            assertEquals(20, p.size)
            val crc = Crc16.ccittFalse(p, 18)
            assertEquals(crc shr 8, p[18].toInt() and 0xFF)
            assertEquals(crc and 0xFF, p[19].toInt() and 0xFF)
        }
    }

    @Test fun callPacket() {
        assertEquals("40 05 00", Packets.hex(Packets.CALL).substring(0, 8))
    }

    @Test fun parsesKilometersWithComma() {
        assertEquals(1200, ManeuverParser.distanceMeters("1,2 km"))
    }
}
