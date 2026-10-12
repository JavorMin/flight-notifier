package app.flightnotifier

import org.junit.Assert.assertEquals
import org.junit.Test

class NearestAirportsTest {
    private val gatwick = Airport("EGKK", "EGKK", "LGW", "London Gatwick Airport", "London", "GB", LatLon(51.1481, -0.1903))
    private val heathrow = Airport("EGLL", "EGLL", "LHR", "London Heathrow Airport", "London", "GB", LatLon(51.4706, -0.4619))
    private val stansted = Airport("EGSS", "EGSS", "STN", "London Stansted Airport", "London", "GB", LatLon(51.885, 0.235))
    private val luton = Airport("EGGW", "EGGW", "LTN", "London Luton Airport", "London", "GB", LatLon(51.8747, -0.3683))
    private val sofia = Airport("LBSF", "LBSF", "SOF", "Sofia Airport", "Sofia", "BG", LatLon(42.6967, 23.4114))
    private val zurich = Airport("LSZH", "LSZH", "ZRH", "Zürich Airport", "Zürich", "CH", LatLon(47.4647, 8.5492))
    private val airports = listOf(zurich, luton, sofia, heathrow, stansted, gatwick)
    private val crawley = LatLon(51.1092, -0.1872)

    @Test
    fun `from Crawley Gatwick comes first`() {
        assertEquals(gatwick, Airports.nearest(airports, crawley).first())
    }

    @Test
    fun `from the centre of Sofia Sofia comes first`() {
        assertEquals(sofia, Airports.nearest(airports, LatLon(42.6977, 23.3219)).first())
    }

    @Test
    fun `no more than 5 airports are given`() {
        assertEquals(5, Airports.nearest(airports, crawley).size)
    }

    @Test
    fun `Gatwick to Heathrow is about 40 km`() {
        assertEquals(40.5, km(gatwick.at, heathrow.at), 1.0)
    }
}
