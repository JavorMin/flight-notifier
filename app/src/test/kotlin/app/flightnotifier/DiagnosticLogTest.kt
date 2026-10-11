package app.flightnotifier

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.tan

/**
 * The diagnostic log, fed hand-made Alert states rather than the Alert engine's, so that the engine can change freely.
 * Landings fly due west along the Airport's latitude and land there; Home is on their way, 10 km out.
 */
class DiagnosticLogTest {
    private val airport = LatLon(51.1481, -0.1903)  // London Gatwick
    private val home = east(airport, 10.0)
    private val settings = AlertSettings(rangeKm = 5.0, ceilingM = 1500.0, leadTimeMin = 5)
    private val start = 1_760_000_000.0
    private val kmPerS = 140 * 1.852 / 3600  // 140 knots
    private val ftPerKm = 1000 * tan(Math.toRadians(3.0)) / 0.3048  // on a 3 degree glide path
    private val overHome = start + 20 / kmPerS  // from 30 km out

    @Test
    fun `an announced Pass is logged with when it was announced, when it was predicted and when it happened`() {
        val polls = landing(30.0)
        val alert = Alert("ezy1", "EZY1", "A320", 3000.0, Kind.Landing, overHome + 20, isNew = true)

        val entry = log(polls) { now -> listOf(alert.copy(isNew = now == start)).takeIf { now <= overHome } }.single()

        assertEquals(Kind.Landing, entry.kind)
        assertEquals("EZY1", entry.callsign)
        assertEquals(start, entry.announced)
        assertEquals(overHome + 20, entry.predicted)
        assertEquals(overHome, entry.passed!!, 5.0)
        assertEquals(5, entry.leadTimeMin)
    }

    @Test
    fun `an Alert whose aircraft does not pass Home is logged as not having happened`() {
        val wide = landing(30.0, northKm = 8.0)  // 8 km north of Home, outside the Range
        val alert = Alert("ezy1", "EZY1", "A320", 3000.0, Kind.Landing, overHome, isNew = true)

        val entry = log(wide) { now -> listOf(alert.copy(isNew = now == start)).takeIf { now <= overHome } }.single()

        assertEquals(start, entry.announced)
        assertNull(entry.passed)
    }

    @Test
    fun `an Alert that ends and is announced again shortly before the Pass is logged twice, both passed`() {
        val first = Alert("ezy1", "EZY1", "A320", 3000.0, Kind.Landing, overHome, isNew = true)
        val again = start + 210  // its first Alert ends at 180 s, under 2 minutes before the Pass

        val entries = log(landing(30.0)) { now ->
            when {
                now < start + 180 -> listOf(first.copy(isNew = now == start))
                now >= again && now <= overHome -> listOf(first.copy(isNew = now == again))
                else -> null
            }
        }

        assertEquals(listOf(start, again), entries.map { it.announced })
        for (entry in entries) assertEquals(overHome, entry.passed!!, 5.0)
    }

    @Test
    fun `a Pass with no Alert is logged as missed`() {
        val entry = log(landing(30.0)) { null }.single()

        assertEquals(Kind.Landing, entry.kind)
        assertNull(entry.announced)
        assertEquals(overHome, entry.passed!!, 5.0)
    }

    @Test
    fun `a Pass by traffic that is not going to the Airport, or of a kind switched off, is not logged as missed`() {
        // Gone from the data a minute after Home, short of the Airport, and not seen for 40 minutes
        val elsewhere = landing(30.0).filter { it.time < overHome + 60 } +
            (1..80).map { Poll(overHome + 60 + 30 * it, emptyList()) }

        assertTrue("not Airport traffic", log(elsewhere) { null }.isEmpty())
        assertTrue("Landings off", log(landing(30.0), settings.copy(kinds = setOf(Kind.Takeoff))) { null }.isEmpty())
    }

    /** Everything logged from [polls], given the Alert state at each poll's time; null for none. */
    private fun log(polls: List<Poll>, settings: AlertSettings = this.settings, alerts: (Double) -> List<Alert>?) =
        DiagnosticLog(home = home, airport = airport).let { log ->
            polls.flatMap { log.update(it, alerts(it.time).orEmpty(), settings) }
        }

    /**
     * Landing "ezy1", polled every 30 s from [km] east of the Airport and [northKm] north of its latitude, flying due
     * west at 140 knots on a 3 degree glide path; it lands, and is polled on the ground for 2 minutes more.
     */
    private fun landing(km: Double, northKm: Double = 0.0) = (0..((km / kmPerS + 120) / 30).toInt()).map { n ->
        val t = start + 30 * n
        val left = maxOf(km - kmPerS * 30 * n, 0.0)
        val at = east(airport, left).let { LatLon(it.lat + northKm / 111.195, it.lon) }
        Poll(t, listOf(Snapshot(
            id = "ezy1", callsign = "EZY1", lat = at.lat, lon = at.lon,
            altFt = if (left == 0.0) null else left * ftPerKm, gsKt = 140.0, track = 270.0,
            vrateFpm = if (left == 0.0) 0.0 else -kmPerS * 60 * ftPerKm, onGround = left == 0.0, type = "A320", t = t,
        )))
    }

    private fun east(p: LatLon, km: Double) = LatLon(p.lat, p.lon + km / (111.195 * cos(Math.toRadians(p.lat))))
}
