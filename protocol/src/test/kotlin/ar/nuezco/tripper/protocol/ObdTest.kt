package ar.nuezco.tripper.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ObdTest {
    @Test fun parsesRpmWithAndWithoutSpaces() {
        assertEquals(1726.0, Elm327.parsePid(ObdPid.RPM, "41 0C 1A F8 \r\r>"))
        assertEquals(1726.0, Elm327.parsePid(ObdPid.RPM, "SEARCHING...\r410C1AF8\r>"))
    }

    @Test fun parsesTemperatureAndVoltage() {
        assertEquals(90.0, Elm327.parsePid(ObdPid.ENGINE_TEMP, "410582>"))
        assertEquals(13.8, Elm327.parsePid(ObdPid.VOLTAGE, "4142 35 E8\r>")!!, 0.001)
    }

    @Test fun noDataIsNull() {
        assertNull(Elm327.parsePid(ObdPid.RPM, "NO DATA\r>"))
        assertTrue(Elm327.isError("NO DATA\r>"))
        assertTrue(Elm327.isError("UNABLE TO CONNECT\r>"))
        assertFalse(Elm327.isError("410C1AF8>"))
    }

    @Test fun supportedPids() {
        // BE 1F A8 13: 01,03,04,05,06,07, 0C,0D, 0E,0F,10,11,13,15, 1C,1F,20
        val s = Elm327.parseSupported(mapOf("0100" to "4100BE1FA813>"))
        assertTrue(0x0C in s); assertTrue(0x0D in s); assertTrue(0x05 in s); assertTrue(0x20 in s)
        assertFalse(0x02 in s); assertFalse(0x0B in s)
    }

    @Test fun dtcsOldProtocol() {
        assertEquals(listOf("P0133", "C0300"), Elm327.parseDtcs("43 01 33 43 00 00 00\r>", can = false))
    }

    @Test fun dtcsCan() {
        assertEquals(listOf("P0133", "U0100"), Elm327.parseDtcs("43020133C100\r>", can = true))
        assertEquals(emptyList(), Elm327.parseDtcs("4300\r>", can = true))
    }

    @Test fun dtcLetters() {
        assertEquals("P0301", Elm327.dtc(0x03, 0x01))
        assertEquals("B1234", Elm327.dtc(0x92, 0x34))
    }

    @Test fun safeCommandsOnly() {
        assertTrue(Elm327.isSafe("010C")); assertTrue(Elm327.isSafe("03")); assertTrue(Elm327.isSafe("ATRV"))
        assertFalse(Elm327.isSafe("04")); assertFalse(Elm327.isSafe("2E F1 90")); assertFalse(Elm327.isSafe("ATMA"))
    }

    @Test fun canProtocolNumber() {
        assertTrue(Elm327.isCanProtocol("A6")); assertTrue(Elm327.isCanProtocol("7"))
        assertFalse(Elm327.isCanProtocol("A5")); assertFalse(Elm327.isCanProtocol("3"))
    }
}
