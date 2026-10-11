package app.flightnotifier

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Reads Flightradar24's answers as its documentation shows them, the one check possible without a paid key: the
 * Flightradar24 Data source is otherwise verified by hand, like the Free one.
 */
class Fr24DataTest {
    // The sandbox answer from Flightradar24's documentation: SAS from Stockholm Arlanda to Fuerteventura
    private val answer = JSONObject("""{ "data": [ { "fr24_id": "333ca4a2", "flight": "SK7679", "callsign": "SAS7679",
        "lat": 35.34722, "lon": -7.90277, "track": 219, "alt": 37000, "gspeed": 440, "vspeed": 64, "squawk": "0734",
        "timestamp": "2024-10-10T08:08:12Z", "source": "ADSB", "hex": "4CAD41", "type": "A20N", "reg": "EI-SIN",
        "painted_as": "SAS", "operating_as": "SL", "orig_iata": "ARN", "orig_icao": "ESSA", "dest_iata": "FUE",
        "dest_icao": "GCFV", "eta": "2023-12-15T14:47:28Z" } ] }""")
    private val arlanda = Airport("1", "ESSA", "ARN", "Stockholm-Arlanda Airport", "Stockholm", "SE", LatLon(59.65, 17.92))
    private val fuerteventura = Airport("2", "GCFV", "FUE", "Fuerteventura Airport", "El Matorral", "ES",
        LatLon(28.45, -13.86))

    private fun seenFrom(airport: Airport) =
        Fr24Data("key", airport, airport.at, listOf(arlanda, fuerteventura)).parse(answer, 1_728_547_700.0).aircraft.single()

    @Test
    fun `a flight is a Takeoff at its origin and a Landing at its destination`() {
        assertEquals(Kind.Takeoff, seenFrom(arlanda).kind)
        assertEquals(Kind.Landing, seenFrom(fuerteventura).kind)
    }

    @Test
    fun `a position is read in the engine's units, as of when it was seen`() {
        val seen = seenFrom(arlanda)

        assertEquals("SAS7679", seen.callsign)
        assertEquals("A20N", seen.type)
        assertEquals(LatLon(35.34722, -7.90277), LatLon(seen.lat, seen.lon))
        assertEquals(listOf(37000.0, 440.0, 219.0, 64.0), listOf(seen.altFt, seen.gsKt, seen.track, seen.vrateFpm))
        assertEquals(1_728_547_692.0, seen.t, 0.0)  // 2024-10-10T08:08:12Z
    }
}
