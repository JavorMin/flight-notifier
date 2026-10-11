package app.flightnotifier

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FarAirportTest {
    @Test
    fun `an Airport whose recorded Landings came below the Ceiling is not too far`() {
        // The lowest Landing in a 5 km band from Gatwick on 2026-10-04: km from the Airport (the band's near edge),
        // pressure altitude in m. Range at its smallest, so the Landing must come almost over Home
        for ((km, m) in listOf(10 to 335, 20 to 792, 25 to 831, 30 to 1067, 40 to 1471, 55 to 2134, 70 to 2637))
            assertTrue("$km km at $m m", farAirportKm(AlertSettings(rangeKm = 0.5, ceilingM = m + 1.0)) >= km)
    }

    @Test
    fun `at the starting Range and Ceiling an Airport is too far beyond about 50 km`() {
        assertEquals(50.0, farAirportKm(AlertSettings()), 1.0)
    }
}
