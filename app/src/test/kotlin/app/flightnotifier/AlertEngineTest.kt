package app.flightnotifier

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.tan

class AlertEngineTest {
    private val airport = LatLon(51.1481, -0.1903)  // London Gatwick
    private val home = airport.moved(78.0, 10.0)    // 10 km out on the line Landings fly in a westerly Flow
    private val settings = AlertSettings(rangeKm = 5.0, ceilingM = 1500.0, leadTimeMin = 5)
    private val start = 1_760_000_000.0

    // A Landing at 140 knots on a 3 degree glide path, from 40 km out, over Home (10 km out, at about 520 m) and
    // onto the runway
    private val knots = 140.0
    private val pass = start + 30 / (knots * 1.852 / 3600)
    private val landing = straightIn()

    // Landings 15 minutes and more out, still being steered round. In a westerly Flow they come in from the
    // south-east, 100 km out, round to 30 km out on the line Landings fly in, and over Home
    private val overHome = listOf(airport.moved(110.0, 100.0), airport.moved(78.0, 30.0), airport)
    // In an easterly Flow they land from the west, nowhere near Home
    private val fromWest = listOf(airport.moved(290.0, 100.0), airport.moved(258.0, 30.0), airport)

    // A Takeoff that lifts off at the start and is over Home, 10 km on, at about 1,100 m
    private val takeoffPass = start + 10 / (160 * 1.852 / 3600)

    @Test
    fun `a Landing flying straight in over Home is announced once, at the Lead time`() {
        val states = run(landing)

        val (announced, alerts) = states.first { it.second.isNotEmpty() }
        val alert = alerts.single()
        assertEquals("EZY12AB", alert.callsign)
        assertEquals(Kind.Landing, alert.kind)
        assertEquals(pass, alert.passTime, 15.0)
        assertTrue("announced ${pass - announced} s ahead with a 5 minute Lead time", pass - announced in 270.0..300.0)
        assertEquals("announced once", 1, states.sumOf { (_, alerts) -> alerts.count { it.isNew } })
        assertTrue("nothing is coming once it has landed", states.last().second.isEmpty())
    }

    @Test
    fun `an Alert tells the aircraft's type and its height at the latest poll`() {
        val alerted = landing.zip(run(landing)) { poll, (_, alerts) -> poll.aircraft.single() to alerts }
            .filter { (_, alerts) -> alerts.isNotEmpty() }

        assertTrue("alerted over several polls", alerted.size > 2)
        for ((seen, alerts) in alerted) {
            assertEquals("A320", alerts.single().type)
            assertEquals(seen.altFt, alerts.single().altFt)
        }
    }

    @Test
    fun `low traffic that is not Airport traffic gets no Alert`() {
        // Both cross Home from south to north, below the Ceiling, on their way somewhere other than the Airport
        val helicopter = aircraft("GHELI", home, 180.0, 15.0, 0.0, 90.0, 1500.0, 0.0, minutes = 8)
        val descendingElsewhere = aircraft("GABCD", home, 180.0, 15.0, 0.0, 90.0, 2500.0, -300.0, minutes = 8)

        for (stream in listOf(helicopter, descendingElsewhere))
            assertTrue(run(stream).all { (_, alerts) -> alerts.isEmpty() })
    }

    @Test
    fun `a Landing passing just outside the Range gets no Alert, and just inside it does`() {
        val range2km = settings.copy(rangeKm = 2.0)
        fun passingHomeAt(km: Double) = straightIn(bearing = 78.0 + Math.toDegrees(asin(km / 10)))  // Home is 10 km out

        assertTrue("2.2 km", run(passingHomeAt(2.2), range2km).all { it.second.isEmpty() })
        assertTrue("1.8 km", run(passingHomeAt(1.8), range2km).any { it.second.isNotEmpty() })
    }

    @Test
    fun `a Landing passing Home above the Ceiling gets no Alert`() {
        assertTrue("Ceiling 400 m", run(landing, settings.copy(ceilingM = 400.0)).all { it.second.isEmpty() })
        assertTrue("Ceiling 700 m", run(landing, settings.copy(ceilingM = 700.0)).any { it.second.isNotEmpty() })
    }

    @Test
    fun `a high fly-past followed by a low return gets one Alert, for the low Pass`() {
        // In from the east far too high, over Home at about 2,100 m; round again, and in low on the glide path
        val high = aircraft("EZY12AB", airport, 78.0, 25.0, 258.0, 180.0, 8200.0, -500.0, minutes = 4)
        val back = high.last().time + 300

        val announced = run(high + straightIn(from = back)).flatMap { it.second }.filter { it.isNew }

        assertEquals(1, announced.size)
        assertEquals(back + (pass - start), announced.single().passTime, 15.0)
    }

    @Test
    fun `a Landing that turns away loses its Alert before its Pass, and is not announced again`() {
        // Announced, then sent north to hold a minute later, level, about 4 minutes before it would have passed Home
        val turn = run(landing).first { (_, alerts) -> alerts.isNotEmpty() }.first + 60
        val turning = landing.last { it.time <= turn }.aircraft.single()
        val north = LatLon(turning.lat, turning.lon).moved(0.0, 100.0)
        val away = aircraft("EZY12AB", north, 180.0, 100.0, 0.0, knots, turning.altFt!!, 0.0, minutes = 8, from = turn + 30)

        val states = run(landing.filter { it.time <= turn } + away)

        assertEquals("announced once", 1, states.sumOf { (_, alerts) -> alerts.count { it.isNew } })
        assertTrue("gone a minute before its Pass, and stays gone",
            states.filter { it.first >= pass - 60 }.all { it.second.isEmpty() })
    }

    @Test
    fun `an aborted Landing that comes round again gets a second Alert`() {
        // Goes round 1 km before the runway, climbs out over it to 3,000 ft, flies a circuit 10 km north of the
        // line Landings fly in, and lands from 27 km out. 160 knots throughout
        val route = listOf(
            airport.moved(78.0, 40.0), airport.moved(78.0, 1.0), airport.moved(258.0, 8.0),
            airport.moved(258.0, 8.0).moved(348.0, 10.0), airport.moved(78.0, 27.0).moved(348.0, 10.0),
            airport.moved(78.0, 27.0), airport,
        )
        val feet = listOf(6900.0, 170.0, 3000.0, 3000.0, 3000.0, 3000.0, 0.0)
        val kmPerS = 160 * 1.852 / 3600
        val firstPass = start + km(route[0], home) / kmPerS
        val secondPass = start + (route.take(6).zipWithNext { a, b -> km(a, b) }.sum() + km(route[5], home)) / kmPerS

        val announced = run(landingAlong("EZY56EF", route, start, 160.0, feet)).flatMap { it.second }.filter { it.isNew }

        assertEquals(2, announced.size)
        assertEquals(firstPass, announced[0].passTime, 15.0)
        assertEquals(secondPass, announced[1].passTime, 15.0)
    }

    @Test
    fun `a Landing first seen inside the Lead time is announced at once, with the real time left`() {
        val firstSeen = landing.filter { it.time >= pass - 180 }  // 3 minutes before its Pass

        val (now, alerts) = run(firstSeen, settings.copy(leadTimeMin = 10)).first()
        val timeLeft = alerts.single().passTime - now

        assertTrue(alerts.single().isNew)
        assertEquals(pass - now, timeLeft, 15.0)
    }

    @Test
    fun `an Alert ends after its Pass even while the Data source repeats an old position`() {
        // Coverage is lost a minute before the Pass, and every later poll repeats the last position seen
        val lost = landing.last { it.time <= pass - 60 }.aircraft
        val stream = landing.map { if (it.time <= pass - 60) it else Poll(it.time, lost) }

        val states = run(stream)

        assertTrue("announced", states.any { it.second.isNotEmpty() })
        assertTrue("gone after the Pass", states.filter { it.first > pass + 30 }.all { it.second.isEmpty() })
    }

    @Test
    fun `with the Flow over Home, an inbound Landing is announced at the 10 and 15 minute Lead times`() {
        val from = start + 5 * GAP
        val stream = landings("A", overHome, 5) + landingAlong("EZY99", overHome, from)

        for (lead in listOf(10, 15)) {
            val (announced, alert) = firstAlert(run(stream, settings.copy(leadTimeMin = lead)), "ezy99")
            val pass = passOverHome(from)

            assertEquals(pass, alert.passTime, 15.0)
            assertTrue("announced ${pass - announced} s ahead with a $lead minute Lead time",
                pass - announced in lead * 60 - 30.0..lead * 60.0)
        }
    }

    @Test
    fun `with the Flow reversed, the same Landing gets no Alert`() {
        // The wind turns: Landings come in from the west, and a Landing from the south-east that used to come round
        // over Home goes round the other way
        val turned = start + 5 * GAP
        val stream = landings("A", overHome, 5) + landings("B", fromWest, 3, turned) +
            landingAlong("EZY99", listOf(overHome.first(), fromWest[1], airport), turned + 3 * GAP)

        val states = run(stream, settings.copy(leadTimeMin = 15))

        assertTrue(states.filter { it.first >= turned }.all { it.second.isEmpty() })
    }

    @Test
    fun `after the Flow changes back, Alerts at the Lead time resume by themselves`() {
        val back = start + 8 * GAP
        val from = back + 5 * GAP
        val stream = landings("A", overHome, 5) + landings("B", fromWest, 3, start + 5 * GAP) +
            landings("C", overHome, 5, back) + landingAlong("EZY99", overHome, from)

        val (announced, _) = firstAlert(run(stream, settings.copy(leadTimeMin = 15)), "ezy99")

        assertTrue("announced ${passOverHome(from) - announced} s ahead", passOverHome(from) - announced in 870.0..900.0)
    }

    @Test
    fun `a predicted Pass time is corrected as the Landing approaches, keeping its one Alert`() {
        // Faster than the recent Landings, so their routes first announce it late
        val from = start + 5 * GAP
        val pass = passOverHome(from, knots = 230.0)

        val states = run(landings("A", overHome, 5) + landingAlong("EZY99", overHome, from, knots = 230.0),
            settings.copy(leadTimeMin = 15))
        val (announced, _) = firstAlert(states, "ezy99")
        val ezy99 = states.flatMap { it.second }.filter { it.aircraftId == "ezy99" }

        assertEquals("one Alert", 1, ezy99.count { it.isNew })
        assertTrue("shown throughout", states.filter { it.first in announced..pass - 30 }
            .all { (_, alerts) -> alerts.any { it.aircraftId == "ezy99" } })
        assumeTrue("first announced ${ezy99.first().passTime - pass} s late", ezy99.first().passTime - pass > 60)
        assertEquals("corrected by the Pass", pass, ezy99.last().passTime, 15.0)
    }

    @Test
    fun `a Landing steered off the usual routes for a while keeps its Alert`() {
        // Sent 10 km wide of the usual way round, then back onto it
        val (p0, w1) = overHome
        val wide = LatLon((p0.lat + w1.lat) / 2, (p0.lon + w1.lon) / 2).moved(32.0, 10.0)
        val from = start + 5 * GAP

        val states = run(landings("A", overHome, 5) + landingAlong("EZY99", listOf(p0, wide, w1, airport), from),
            settings.copy(leadTimeMin = 15))
        val (announced, alert) = firstAlert(states, "ezy99")

        assertEquals("one Alert", 1, states.sumOf { (_, alerts) -> alerts.count { it.aircraftId == "ezy99" && it.isNew } })
        assertTrue("kept until the Pass", states.filter { it.first in announced..alert.passTime - 60 }
            .all { (_, alerts) -> alerts.any { it.aircraftId == "ezy99" } })
    }

    @Test
    fun `a Takeoff over Home is announced as a Takeoff as soon as it is seen climbing`() {
        val stream = takeoff()
        val states = run(stream)

        val (announced, alert) = firstAlert(states, "ezy34cd")
        assertEquals(Kind.Takeoff, alert.kind)
        assertEquals(takeoffPass, alert.passTime, 15.0)
        assertEquals("announced at its first poll in the air, 2.5 km out and still over the Airport",
            stream.first { !it.aircraft.single().onGround }.time, announced, 0.0)
        assertEquals("announced once", 1, states.sumOf { (_, alerts) -> alerts.count { it.isNew } })
        assertTrue("nothing is coming once it has passed", states.last().second.isEmpty())
    }

    @Test
    fun `a Takeoff that the Data source names is announced when first seen well away from the Airport`() {
        // Polled every 3 minutes, as on Flightradar24 data: first seen 5 km out and 550 m up, a minute before its Pass
        val stream = takeoff().filter { it.time == start + 60 || it.time == start + 240 }.named(Kind.Takeoff)

        val (announced, alert) = firstAlert(run(stream), "ezy34cd")

        assertEquals(start + 60, announced, 0.0)
        assertEquals(Kind.Takeoff, alert.kind)
        assertEquals(takeoffPass, alert.passTime, 15.0)
    }

    @Test
    fun `a Landing that the Data source names is announced while flying level`() {
        // Held at 2,000 ft on the line Landings fly, 25 km out, polled every 3 minutes: over Home in about 3 minutes
        val level = aircraft("EZY78GH", airport, 78.0, 25.0, 258.0, 160.0, 2000.0, 0.0, minutes = 6)
            .filter { (it.time - start) % 180 == 0.0 }.named(Kind.Landing)

        val (announced, alert) = firstAlert(run(level), "ezy78gh")

        assertEquals(start, announced, 0.0)
        assertEquals(Kind.Landing, alert.kind)
        assertEquals(start + 15 / (160 * 1.852 / 3600), alert.passTime, 15.0)
    }

    @Test
    fun `on polls minutes apart, an Alert outlives one poll that does not predict its Pass`() {
        // 30 km out and lined up, polled every 3 minutes; at the second poll, a minute before its Pass, it has swung
        // 30 degrees off the line
        val stream = aircraft("EZY78GH", airport, 78.0, 30.0, 258.0, 160.0, 2000.0, 0.0, minutes = 6)
            .filter { (it.time - start) % 180 == 0.0 }.named(Kind.Landing)
            .map { p -> if (p.time != start + 180) p else Poll(p.time, p.aircraft.map { it.copy(track = 288.0) }) }

        val states = run(stream)

        assertTrue("announced", states[0].second.isNotEmpty())
        assertTrue("still shown", states[1].second.isNotEmpty())
        assertEquals("announced once", 1, states.sumOf { (_, alerts) -> alerts.count { it.isNew } })
    }

    @Test
    fun `with Landings or Takeoffs switched off, that kind gets no Alert`() {
        val landingsOnly = settings.copy(kinds = setOf(Kind.Landing))
        val takeoffsOnly = settings.copy(kinds = setOf(Kind.Takeoff))

        assertTrue("Takeoffs off", run(takeoff(), landingsOnly).all { it.second.isEmpty() })
        assertTrue("Landings off", run(landing, takeoffsOnly).all { it.second.isEmpty() })
        assertTrue("Landings on", run(landing, landingsOnly).any { it.second.isNotEmpty() })
        assertTrue("Takeoffs on", run(takeoff(), takeoffsOnly).any { it.second.isNotEmpty() })
    }

    @Test
    fun `switching Landings off ends a Landing's Alert at once`() {
        val engine = AlertEngine(home = home, airport = airport)
        val announced = landing.indexOfFirst { engine.update(it, settings).isNotEmpty() }

        assertTrue("announced", announced >= 0)
        assertTrue(engine.update(landing[announced + 1], settings.copy(kinds = setOf(Kind.Takeoff))).isEmpty())
    }

    @Test
    fun `at an Airport high above sea level the Ceiling and being at the Airport are measured from it`() {
        val sofiaFt = 1742.0
        val high = landing.map { p -> Poll(p.time, p.aircraft.map { it.copy(altFt = it.altFt?.plus(sofiaFt)) }) }
        val ceiling600m = settings.copy(ceilingM = 600.0)  // Home is passed about 520 m above the Airport

        assertTrue("from sea level, too high", run(high, ceiling600m).all { it.second.isEmpty() })
        assertTrue("from the Airport", run(high, ceiling600m, sofiaFt).any { it.second.isNotEmpty() })
        val overRunway = Snapshot("x", null, airport.lat, airport.lon, sofiaFt + 500, 140.0, 258.0, -700.0, false, null, start)
        assertTrue(DiagnosticLog.isAtAirport(overRunway, airport, sofiaFt))
        assertTrue(!DiagnosticLog.isAtAirport(overRunway, airport))
    }

    private fun run(
        stream: List<Poll>, settings: AlertSettings = this.settings, elevFt: Double = 0.0,
    ): List<Pair<Double, List<Alert>>> {
        val engine = AlertEngine(home = home, airport = airport, elevFt = elevFt)
        return stream.map { it.time to engine.update(it, settings) }
    }

    /** A Landing flying straight in to the Airport from 40 km out on [bearing], on a 3 degree glide path. */
    private fun straightIn(bearing: Double = 78.0, from: Double = start): List<Poll> {
        val ftPerKm = tan(Math.toRadians(3.0)) * 1000 / 0.3048
        return aircraft("EZY12AB", airport, bearing, 40.0, (bearing + 180) % 360, knots, 40 * ftPerKm,
            -knots * 1.852 / 60 * ftPerKm, minutes = 12, landsAtOrigin = true, from = from)
    }

    /**
     * One aircraft polled every 30 s for [minutes]: from [km] out on [bearing] from [origin], flying [track] at
     * [knots], starting at [ft] and changing height at [fpm]. landsAtOrigin: it is on the ground once it gets there.
     */
    private fun aircraft(
        callsign: String, origin: LatLon, bearing: Double, km: Double, track: Double, knots: Double,
        ft: Double, fpm: Double, minutes: Int, landsAtOrigin: Boolean = false, from: Double = start,
    ) = (0..minutes * 2).map { n ->
        val t = from + 30 * n
        val left = km - knots * 1.852 / 3600 * 30 * n
        val landed = landsAtOrigin && left <= 0
        val at = if (landed) origin else origin.moved(bearing, left)
        Poll(t, listOf(Snapshot(
            id = callsign.lowercase(), callsign = callsign, lat = at.lat, lon = at.lon,
            altFt = if (landed) null else ft + fpm * n / 2, gsKt = knots, track = track,
            vrateFpm = if (landed) 0.0 else fpm, onGround = landed, type = "A320", t = t,
        )))
    }

    /**
     * A Takeoff over Home: a minute on the ground at the Airport, then lifting off there and climbing away along the
     * line Landings fly in a westerly Flow, at 160 knots and 1,800 ft a minute, polled every 30 s for 4 minutes.
     */
    private fun takeoff() = (-2..8).map { n ->
        val t = start + 30 * n
        val at = airport.moved(78.0, maxOf(n, 0) * 30 * 160 * 1.852 / 3600)
        Poll(t, listOf(Snapshot(
            id = "ezy34cd", callsign = "EZY34CD", lat = at.lat, lon = at.lon,
            altFt = if (n <= 0) null else 1800.0 * n / 2, gsKt = if (n < 0) 0.0 else 160.0, track = 78.0,
            vrateFpm = if (n <= 0) 0.0 else 1800.0, onGround = n <= 0, type = null, t = t,
        )))
    }

    /** As Flightradar24 reports them, naming each aircraft a Landing or a Takeoff by its destination and origin. */
    private fun List<Poll>.named(kind: Kind) = map { p -> Poll(p.time, p.aircraft.map { it.copy(kind = kind) }) }

    /** When [id] is first announced, and its Alert then. */
    private fun firstAlert(states: List<Pair<Double, List<Alert>>>, id: String) =
        states.firstNotNullOf { (now, alerts) -> alerts.firstOrNull { it.aircraftId == id && it.isNew }?.let { now to it } }

    /** [count] Landings flying [route], one every [GAP] from [from], each landed before the next sets off. */
    private fun landings(prefix: String, route: List<LatLon>, count: Int, from: Double = start) =
        (0 until count).flatMap { landingAlong("$prefix$it", route, from + it * GAP) }

    /** When a Landing that set off at [from] over [overHome] at [knots] is over Home, 10 km before the runway. */
    private fun passOverHome(from: Double, knots: Double = 200.0) =
        from + (overHome.zipWithNext { a, b -> km(a, b) }.sum() - 10) / (knots * 1.852 / 3600)

    /**
     * A Landing flying [route] at [knots], polled every 30 s from [from], at [feet] over each point of the route and
     * changing height evenly between them: unless given, descending evenly from 18,000 ft to the runway at the end of
     * it. One more poll finds it on the ground there.
     */
    private fun landingAlong(
        callsign: String, route: List<LatLon>, from: Double, knots: Double = 200.0, feet: List<Double>? = null,
    ): List<Poll> {
        val legs = route.zipWithNext()
        val lengths = legs.map { (a, b) -> km(a, b) }
        val total = lengths.sum()
        val kmPerS = knots * 1.852 / 3600
        val ft = feet ?: lengths.runningFold(0.0, Double::plus).map { 18000 * (1 - it / total) }
        return (0..(total / kmPerS / 30).toInt() + 1).map { n ->
            val t = from + 30 * n
            val flown = kmPerS * 30 * n
            var left = flown  // along the current leg
            var leg = 0
            while (leg < legs.lastIndex && left > lengths[leg]) left -= lengths[leg++]
            val (a, b) = legs[leg]
            val f = minOf(left / lengths[leg], 1.0)
            val (dx, dy) = east(a, b)
            val landed = flown >= total
            Poll(t, listOf(Snapshot(
                id = callsign.lowercase(), callsign = callsign,
                lat = a.lat + f * (b.lat - a.lat), lon = a.lon + f * (b.lon - a.lon),
                altFt = if (landed) null else ft[leg] + f * (ft[leg + 1] - ft[leg]), gsKt = knots,
                track = (Math.toDegrees(atan2(dx, dy)) + 360) % 360,
                vrateFpm = if (landed) 0.0 else (ft[leg + 1] - ft[leg]) / lengths[leg] * kmPerS * 60,
                onGround = landed, type = null, t = t,
            )))
        }
    }

    /** km east and north from [a] to [b], flat, as the Alert engine measures. */
    private fun east(a: LatLon, b: LatLon) =
        (b.lon - a.lon) * 111.195 * cos(Math.toRadians(airport.lat)) to (b.lat - a.lat) * 111.195

    private fun km(a: LatLon, b: LatLon) = east(a, b).let { (x, y) -> hypot(x, y) }

    private companion object {
        const val GAP = 1200.0  // between Landings that follow each other in, in seconds
    }

    private fun LatLon.moved(bearing: Double, km: Double): LatLon {
        val r = km / 6371
        val b = Math.toRadians(bearing)
        val p1 = Math.toRadians(lat)
        val p2 = asin(sin(p1) * cos(r) + cos(p1) * sin(r) * cos(b))
        val dl = atan2(sin(b) * sin(r) * cos(p1), cos(r) - sin(p1) * sin(p2))
        return LatLon(Math.toDegrees(p2), lon + Math.toDegrees(dl))
    }
}
