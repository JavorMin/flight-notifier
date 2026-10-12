package app.flightnotifier

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AirportSuggestionsTest {
    private val gatwick = Airport("EGKK", "EGKK", "LGW", "London Gatwick Airport", "London", "GB", LatLon(51.1481, -0.1903))
    private val heathrow = Airport("EGLL", "EGLL", "LHR", "London Heathrow Airport", "London", "GB", LatLon(51.4706, -0.4619))
    private val stansted = Airport("EGSS", "EGSS", "STN", "London Stansted Airport", "London", "GB", LatLon(51.885, 0.235))
    private val luton = Airport("EGGW", "EGGW", "LTN", "London Luton Airport", "London", "GB", LatLon(51.8747, -0.3683))
    private val sofia = Airport("LBSF", "LBSF", "SOF", "Sofia Airport", "Sofia", "BG", LatLon(42.6967, 23.4114))
    private val zurich = Airport("LSZH", "LSZH", "ZRH", "Zürich Airport", "Zürich", "CH", LatLon(47.4647, 8.5492))
    private val airports = listOf(zurich, luton, sofia, heathrow, stansted, gatwick)
    private val crawley = LatLon(51.1092, -0.1872)

    @Test
    fun `before Home is set the airports nearest the phone are listed nearest first`() {
        val list = AirportSuggestions(airports, home = null, here = crawley)
            .list(query = "", searching = false, chosen = null, nearYou = true)!!
        assertEquals("NEAREST TO YOU", list.heading)
        assertEquals(listOf(gatwick, heathrow, luton, stansted, zurich), list.rows.map { it.first })
        assertEquals("London, United Kingdom · 4 km from you", list.rows.first().second)
    }

    @Test
    fun `once Home is set the airports nearest Home are listed, not those nearest the phone`() {
        val list = AirportSuggestions(airports, home = LatLon(42.6977, 23.3219), here = crawley)
            .list(query = "", searching = true, chosen = null, nearYou = true)!!
        assertEquals("NEAREST TO HOME", list.heading)
        assertEquals(sofia, list.rows.first().first)
        assertEquals("Sofia, Bulgaria · 7 km from Home", list.rows.first().second)
    }

    @Test
    fun `with an Airport chosen the list closes when the search box is left`() {
        val suggestions = AirportSuggestions(airports, home = crawley, here = null)
        assertNull(suggestions.list(query = "", searching = false, chosen = gatwick, nearYou = false))
    }

    @Test
    fun `before Home is set the airports near the phone stay listed, so that the chosen Airport can be changed`() {
        val list = AirportSuggestions(airports, home = null, here = crawley)
            .list(query = "", searching = false, chosen = gatwick, nearYou = true)
        assertEquals("NEAREST TO YOU", list?.heading)
    }

    @Test
    fun `once Home is set the list closes when the search box is left, even after asking for the phone's airports`() {
        val suggestions = AirportSuggestions(airports, home = crawley, here = crawley)
        assertNull(suggestions.list(query = "", searching = false, chosen = gatwick, nearYou = true))
    }

    @Test
    fun `before Home is set and without asking for the phone's airports the list closes when the search box is left`() {
        val suggestions = AirportSuggestions(airports, home = null, here = null)
        assertNull(suggestions.list(query = "", searching = false, chosen = gatwick, nearYou = false))
    }

    @Test
    fun `before Home is set and before the phone is found, nothing is suggested`() {
        assertNull(AirportSuggestions(airports, home = null, here = null)
            .list(query = "", searching = true, chosen = null, nearYou = false))
    }

    @Test
    fun `a search lists what it finds, without a heading`() {
        val list = AirportSuggestions(airports, home = crawley, here = null)
            .list(query = "zurich", searching = true, chosen = null, nearYou = false)!!
        assertNull(list.heading)
        assertEquals(listOf(zurich), list.rows.map { it.first })
    }

    @Test
    fun `a search that finds nothing says what to try`() {
        val list = AirportSuggestions(airports, home = crawley, here = null)
            .list(query = "Narnia", searching = true, chosen = null, nearYou = false)!!
        assertEquals("No airport found. Try its city or its code.", list.noMatch)
    }

    @Test
    fun `Gatwick to Heathrow is about 40 km`() {
        assertEquals(40.5, km(gatwick.at, heathrow.at), 1.0)
    }
}
