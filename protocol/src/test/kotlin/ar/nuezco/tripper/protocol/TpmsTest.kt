package ar.nuezco.tripper.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class TpmsTest {
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test fun decodesTpmsiiCap() {
        // 80 EA CA 10 8A 78 | 0x00034A88 Pa = 215.688 kPa | 0x00000AE6 = 27.90 °C | 91 % | no alarm
        val r = assertNotNull(Tpms.decode(mapOf(0x0100 to hex("80EACA108A78884A0300E60A00005B00"))))
        assertEquals("80EACA108A78", r.id)
        assertEquals(215.688, r.pressureKpa, 0.001)
        assertEquals(27.9, r.tempC!!, 0.001)
        assertEquals(91, r.batteryPct)
        assertEquals(1, r.slot)
        assertEquals(31.28, r.psi, 0.01)
    }

    @Test fun findsSignatureBehindOtherCompanyId() {
        val r = assertNotNull(Tpms.decode(mapOf(0xEA81 to hex("CA" + "108A79" + "884A0300E60A00005B00"))))
        assertEquals("81EACA108A79", r.id)
        assertEquals(2, r.slot)
    }

    @Test fun ignoresUnknownData() {
        assertNull(Tpms.decode(mapOf(0x004C to hex("0215AABBCCDD"))))
        assertNull(Tpms.decode(emptyMap()))
    }

    @Test fun lowPressure() {
        val r = TpmsReading("x", 25 * Tpms.KPA_PER_PSI, null, null, null, "t")
        assertEquals(true, Tpms.isLow(r, 32.0))
        assertEquals(false, Tpms.isLow(r, 28.0))
        assertEquals(false, Tpms.isLow(r, 0.0))
    }
}
