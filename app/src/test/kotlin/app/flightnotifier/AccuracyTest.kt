package app.flightnotifier

import app.flightnotifier.DiagnosticLog.Companion.EARLY_S
import app.flightnotifier.DiagnosticLog.Companion.GRACE_S
import app.flightnotifier.DiagnosticLog.Companion.TRUTH_WINDOW_S
import org.json.JSONException
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Replays the recording of real Gatwick traffic from ticket 01 through the Alert engine and fails if it does worse
 * than the targets agreed in ticket 02, or than the Takeoff figures measured in ticket 06. Measured as
 * `tools/predict.py` measures (docs/pass-prediction.md), with the diagnostic log's rules for what really happened.
 * The recording is all westerly Flow.
 */
class AccuracyTest {
    private val airport = LatLon(51.1481, -0.1903)  // London Gatwick
    private val settings = AlertSettings(rangeKm = 5.0, ceilingM = 1500.0)

    @Test
    fun `replaying real Gatwick Landings meets the agreed targets`() =
        replay(LatLon(51.1668, -0.0501), LANDINGS)  // Home 10 km out on the line Landings fly in a westerly Flow

    @Test
    fun `replaying real Gatwick Takeoffs announces them about a minute ahead`() =
        replay(LatLon(51.1294, -0.3305), TAKEOFFS)  // Home 10 km out on the line Takeoffs fly in a westerly Flow

    private fun replay(home: LatLon, targets: List<Target>) {
        val recording = File("../recordings/EGKK-20261004T1548Z.jsonl")
        assumeTrue("needs $recording, which is not in git", recording.exists())
        val polls = recording.readLines().mapNotNull(::parse)
        val passes = actualPasses(polls, home)
        val measured = polls.first().time + WARMUP_S..polls.last().time - TRUTH_WINDOW_S
        val inside = passes.filter { it.t in measured }

        for ((lead, share, within, ahead, missed) in targets) {
            val alerts = alerts(polls, home, lead)
            // An Alert is for a Pass of its aircraft from just before it was announced until shortly after it ended
            val pass = alerts.associateWith { a ->
                passes.firstOrNull { it.id == a.id && it.t in a.t - EARLY_S..a.ended + GRACE_S }
            }
            val counted = alerts.filter { (pass[it]?.t ?: it.passTime) in measured }
            val falseAlerts = counted.count { pass[it] == null }  // an Alert that ends and is announced again counts too
            val first = inside.mapNotNull { p -> alerts.firstOrNull { pass[it] == p }?.let { p to it } }
            val errors = first.map { (p, a) -> a.passTime - p.t }
            val good = errors.count { abs(it) <= within }
            val medianAhead = first.map { (p, a) -> p.t - a.t }.sorted().let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 }
            val figures = "Lead time $lead min: ${inside.size} Passes, missed ${inside.size - errors.size};" +
                " ${counted.size} Alerts, false $falseAlerts; first Alert within $within s: $good, ahead: median ${medianAhead.roundToInt()} s"
            println(figures)

            assertTrue(figures, inside.size >= 20)
            assertTrue(figures, errors.size >= inside.size - missed)
            assertTrue(figures, falseAlerts < 0.05 * counted.size)
            assertTrue(figures, good >= share * errors.size)
            assertTrue(figures, medianAhead >= 0.9 * ahead)
        }
    }

    /**
     * A Lead time, and the target for it: this share of first Alerts within this many seconds of the Pass. [aheadS]:
     * how far ahead of the Pass the first Alert came when measured, as a median; 10% less fails. [missed]: how many
     * Passes may get no Alert.
     */
    private data class Target(val leadMin: Int, val share: Double, val withinS: Double, val aheadS: Double, val missed: Int)

    /** One Alert a resident would get: when it was announced, the Pass time it announced, and when it ended. */
    private class Announced(val id: String, val t: Double, val passTime: Double) {
        var ended = Double.POSITIVE_INFINITY
    }

    private fun alerts(polls: List<Poll>, home: LatLon, leadMin: Int): List<Announced> {
        val engine = AlertEngine(home = home, airport = airport)
        val live = HashMap<String, Announced>()
        val out = ArrayList<Announced>()
        for (poll in polls) {
            val state = engine.update(poll, settings.copy(leadTimeMin = leadMin))
            val ids = state.map { it.aircraftId }.toSet()
            for (a in live.values) if (a.id !in ids) a.ended = poll.time
            live.keys.retainAll(ids)
            for (a in state) if (a.isNew) Announced(a.aircraftId, poll.time, a.passTime).also { live[it.id] = it; out += it }
        }
        return out
    }

    private class Pass(val id: String, val t: Double)

    /**
     * The Airport traffic that really passed Home, found with hindsight: the truth the Alerts are measured against.
     * Each run of hops between snapshots that pass Home is one Pass, at the closest of them, if the aircraft is at the
     * Airport soon after (a Landing) or soon before (a Takeoff).
     */
    private fun actualPasses(polls: List<Poll>, home: LatLon): List<Pass> {
        val tracks = HashMap<String, TreeMap<Double, Snapshot>>()  // a stale position repeated by later polls counts once
        for (p in polls) for (o in p.aircraft) tracks.getOrPut(o.id) { TreeMap() }[o.t] = o
        val out = ArrayList<Pass>()
        for ((id, byTime) in tracks) {
            val track = byTime.values.toList()
            val landed = track.filter { DiagnosticLog.isAtAirport(it, airport) }.map { it.t }
            var best: Pair<Double, Double>? = null  // (km, t) of the closest hop in the current run
            for (i in track.indices) {
                val hit = track.getOrNull(i + 1)?.let { DiagnosticLog.passing(track[i], it, home, settings) }
                if (hit != null) {
                    if (best == null || hit.first < best.first) best = hit
                    continue
                }
                best?.second?.let { t -> if (landed.any { abs(it - t) <= TRUTH_WINDOW_S }) out += Pass(id, t) }
                best = null
            }
        }
        return out.sortedBy { it.t }
    }

    /** One poll as `tools/recorder.py` records it. A torn last line is skipped. */
    private fun parse(line: String): Poll? = try {
        val poll = JSONObject(line)
        val ac = poll.getJSONArray("aircraft")
        Poll(poll.getDouble("polled"), (0 until ac.length()).map { i ->
            val a = ac.getJSONObject(i)
            fun num(key: String) = if (a.isNull(key)) null else a.getDouble(key)
            Snapshot(
                id = a.getString("id"), callsign = null, lat = a.getDouble("lat"), lon = a.getDouble("lon"),
                altFt = num("alt_ft"), gsKt = num("gs_kt"), track = num("track"), vrateFpm = num("vrate_fpm"),
                onGround = a.getBoolean("on_ground"), type = null, t = a.getDouble("t"),
            )
        })
    } catch (e: JSONException) {
        null
    }

    private companion object {
        // Agreed in ticket 02; none missed then
        val LANDINGS = listOf(Target(5, 0.9, 60.0, 275.0, 0), Target(10, 0.9, 180.0, 504.0, 0), Target(15, 0.8, 180.0, 604.0, 0))
        // Measured in ticket 06, the same at every Lead time: 22 of 23 within 40 s; the other was first seen past Home
        val TAKEOFFS = listOf(5, 10, 15).map { Target(it, 1.0, 60.0, 61.0, 1) }

        const val WARMUP_S = 3600.0  // not measured at the start, while routes are learned
    }
}
