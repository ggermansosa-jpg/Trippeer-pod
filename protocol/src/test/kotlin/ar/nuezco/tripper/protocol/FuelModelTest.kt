package ar.nuezco.tripper.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FuelModelTest {
    private val m = FuelModel(tankLiters = 13.0, defaultKmPerLiter = 35.0)
    private fun fill(odo: Double?, gps: Double, l: Double?, full: Boolean = true) = FuelEvent.Fill(0, odo, gps, l, full)

    @Test fun noDataNoRange() {
        assertNull(m.rangeKm(emptyList(), 0.0))
        assertEquals(35.0, m.kmPerLiter(emptyList()))
    }

    @Test fun firstFullTankUsesDefault() {
        val ev = listOf(fill(1000.0, 0.0, 10.0))
        assertEquals(13.0 * 35.0, m.rangeKm(ev, 0.0)!!, 0.01)
        assertEquals(13.0 * 35.0 - 100.0, m.rangeKm(ev, 100.0)!!, 0.01)
    }

    @Test fun learnsFromOdometer() {
        val ev = listOf(fill(1000.0, 0.0, 12.0), fill(1400.0, 380.0, 10.0))
        assertEquals(40.0, m.kmPerLiter(ev), 0.01) // 400 km / 10 L, odometer wins over GPS
        assertTrue(m.isLearned(ev))
    }

    @Test fun learnsFromGpsWithPartialFill() {
        val ev = listOf(fill(null, 0.0, 12.0), fill(null, 150.0, 4.0, full = false), fill(null, 200.0, 6.0))
        assertEquals(35.0, m.kmPerLiter(ev), 0.01) // 350 km / 10 L
    }

    @Test fun levelReadingResetsEstimate() {
        val ev = listOf(fill(null, 0.0, 12.0), FuelEvent.Level(0, null, 100.0, 0.5))
        assertEquals(6.5 * 35.0, m.rangeKm(ev, 0.0)!!, 0.01)
    }

    @Test fun ignoresTypos() {
        val ev = listOf(fill(1000.0, 0.0, 12.0), fill(100000.0, 300.0, 10.0))
        assertEquals(35.0, m.kmPerLiter(ev), 0.01)
    }

    @Test fun odometerFromPhotoText() {
        val c = OdometerReader.candidates("TRIP A 123.4  ODO 04567  16:39  E F")
        assertNotNull(c.firstOrNull())
        assertEquals(4567.0, c.first(), 0.01)
        assertEquals(12345.0, OdometerReader.candidates("12.345 km").first(), 0.01)
    }
}
