package app.flightnotifier

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

data class LatLon(val lat: Double, val lon: Double)

/**
 * One aircraft as a Data source reports it, in source units: feet (pressure altitude), knots, feet per minute,
 * degrees true. [t] is the epoch second the position was observed. [kind]: a Landing or a Takeoff, when the Data source
 * knows it from the flight's destination and origin; null when it does not.
 */
data class Snapshot(
    val id: String,
    val callsign: String?,
    val lat: Double,
    val lon: Double,
    val altFt: Double?,
    val gsKt: Double?,
    val track: Double?,
    val vrateFpm: Double?,
    val onGround: Boolean,
    val type: String?,
    val t: Double,
    val kind: Kind? = null,
)

/** One answer from a Data source: when it answered, in epoch seconds, and the aircraft in it. */
class Poll(val time: Double, val aircraft: List<Snapshot>)

enum class Kind { Landing, Takeoff }

data class AlertSettings(
    val rangeKm: Double = Tuning.RANGE_KM,
    val ceilingM: Double = Tuning.CEILING_M,
    val leadTimeMin: Int = Tuning.LEAD_TIME_MIN,
    val kinds: Set<Kind> = Kind.entries.toSet(),  // the kinds of Airport traffic the resident wants Alerts for
)

/**
 * One upcoming Pass in the Alert state, with the aircraft's type code and pressure altitude in feet as last seen.
 * [isNew]: announced since the previous state.
 */
data class Alert(
    val aircraftId: String, val callsign: String?, val type: String?, val altFt: Double?,
    val kind: Kind, val passTime: Double, val isNew: Boolean,
)

/**
 * Turns a time-ordered stream of polls into the Alert state: the upcoming Passes over Home, soonest first.
 * An empty list means nothing is coming. Knows nothing of Android, networking or where the polls came from.
 * Heights are measured from the Airport's, [elevFt] above sea level: the Ceiling and Tuning's heights are above it.
 */
class AlertEngine(private val home: LatLon, private val airport: LatLon, private val elevFt: Double = 0.0) {
    private val last = HashMap<String, Snapshot>()                // per aircraft: its latest snapshot
    private val landings = HashMap<String, MutableList<Point>>()  // per Landing: where it has flown so far
    private val takeoffs = HashSet<String>()                      // the aircraft that are Takeoffs
    private val lastAtAirport = HashMap<String, Double>()         // per aircraft: when it was last at the Airport
    private val passed = HashMap<String, Pair<Double, Double>>()  // per Landing: (km, t) when closest to Home so far
    private val predictions = HashMap<String, Prediction>()
    // Recent Landings that passed Home, each point's t the seconds it then took to reach Home. ponytail: learned
    // under the Range and Ceiling of the time, so narrowing them can bring false Alerts until about ROUTES Landings
    // have refreshed the routes; keep each route's closest distance and height if that matters
    private val routes = ArrayDeque<List<Point>>()
    private val flow = ArrayDeque<Boolean>()  // whether each recent Landing passed Home
    private var previous = Double.NEGATIVE_INFINITY  // when the poll before this one came

    /** Where a Landing was: km east and north of the Airport, pressure altitude, track, and when. */
    private data class Point(val x: Double, val y: Double, val altFt: Double, val track: Double, val t: Double)

    // at: the poll that last predicted it
    private class Prediction(val kind: Kind, var passTime: Double, var at: Double, var announced: Boolean = false)

    /** The Alert state after [poll], under the resident's current [settings]. */
    fun update(poll: Poll, settings: AlertSettings): List<Alert> {
        val now = poll.time
        val new = HashSet<String>()
        for (o in poll.aircraft) {
            val prev = last[o.id]
            if ((prev?.t ?: Double.NEGATIVE_INFINITY) < o.t) {  // a stale repeat changes nothing
                last[o.id] = o
                classify(o, prev, settings)
            }
            val kind = when (o.id) {
                in landings -> Kind.Landing
                in takeoffs -> Kind.Takeoff
                else -> continue
            }
            if (kind !in settings.kinds) continue
            val t = predict(last.getValue(o.id), kind, settings, now) ?: continue
            val p = predictions.getOrPut(o.id) { Prediction(kind, t, now) }
            p.passTime = t
            p.at = now
            if (!p.announced && t - now <= settings.leadTimeMin * 60) {
                p.announced = true
                new += o.id
            }
        }
        // An Alert ends when its prediction has been gone a while, and from at least one poll, so that polls minutes
        // apart do not end it at the first miss; or when its Pass time has gone by, or the resident has switched its
        // kind off
        predictions.values.removeAll {
            now - it.at >= Tuning.HOLD_S && it.at < previous || now > it.passTime && it.at < now ||
                it.kind !in settings.kinds
        }
        previous = now
        last.values.removeAll { now - it.t > Tuning.FORGET_S }
        landings.keys.retainAll(last.keys)
        takeoffs.retainAll(last.keys)
        lastAtAirport.keys.retainAll(last.keys)
        passed.keys.retainAll(landings.keys)
        return predictions.filterValues { it.announced }
            .map { (id, p) -> last[id].let { Alert(id, it?.callsign, it?.type, it?.altFt, p.kind, p.passTime, id in new) } }
            .sortedBy { it.passTime }
    }

    /**
     * When [o] passes Home: from its track, extended straight, once it is a few minutes away (a Landing's must also be
     * lined up). Before that, while the Flow takes Landings over Home, a Landing's comes from the routes of recent
     * Landings; off those routes for a while, it keeps its last predicted time, so that its Alert does not end and
     * sound again. A repeated old position can predict a Pass time that has already gone by; that is no prediction.
     */
    private fun predict(o: Snapshot, kind: Kind, settings: AlertSettings, now: Double): Double? {
        val overHome = kind == Kind.Landing && flow.count { it } >= Tuning.FLOW_OVER_HOME && o.id !in passed
        return (straightLine(o, kind, settings)
            ?: if (overHome) recentLandings(o) ?: predictions[o.id]?.passTime else null)?.takeIf { it > now }
    }

    /**
     * Whether [o] is a Takeoff: in the air and climbing over the Airport, or not descending and at the Airport at most
     * [Tuning.TAKEOFF_S] ago. Or a Landing: below [Tuning.TRAFFIC_MAX_FT] near the Airport, descending and heading
     * closer to it; it stays a Landing until it climbs, reaches the Airport or leaves the area. Needs no origin or
     * destination, which Free data lacks; when the Data source names an aircraft a Landing or a Takeoff, that is used
     * instead: it needs no run of polls close together. A Landing that reaches the Airport after passing Home leaves
     * its route to learn from.
     */
    private fun classify(o: Snapshot, prev: Snapshot?, settings: AlertSettings) {
        val flown = landings[o.id]
        if (flown != null && prev != null) passing(prev, o, settings)?.let { hit ->
            passed[o.id] = passed[o.id]?.takeIf { it.first <= hit.first } ?: hit
        }
        val alt = o.altFt
        val vr = o.vrateFpm ?: 0.0
        val (x, y) = xy(LatLon(o.lat, o.lon), airport)
        val km = hypot(x, y)
        val atAirport = km <= Tuning.AIRPORT_KM && (o.onGround || alt != null && alt < elevFt + Tuning.AIRPORT_FT)
        if (atAirport) {
            lastAtAirport[o.id] = o.t
            if (flown != null) learn(o.id, flown)
        }
        val takeoff = alt != null && !o.onGround && if (o.kind != null) o.kind == Kind.Takeoff else
            vr > (if (atAirport) Tuning.CLIMB_FPM else Tuning.DESCENT_FPM) &&
                o.t - (lastAtAirport[o.id] ?: Double.NEGATIVE_INFINITY) <= Tuning.TAKEOFF_S
        if (takeoff) takeoffs += o.id else takeoffs -= o.id
        val closing = o.track != null && heading(o.track).let { (ex, ey) -> ex * x + ey * y < 0 }
        val landing = !takeoff && alt != null && !o.onGround && !atAirport && if (o.kind != null) o.kind == Kind.Landing
            else km <= Tuning.TRAFFIC_MAX_KM && (flown != null && vr < Tuning.CLIMB_FPM ||
                alt <= elevFt + Tuning.TRAFFIC_MAX_FT && vr <= Tuning.DESCENT_FPM && closing)
        if (landing) {
            val route = landings.getOrPut(o.id) { ArrayList() }
            if (o.track != null) route += Point(x, y, alt, o.track, o.t)
        } else {
            landings -= o.id
            passed -= o.id
        }
    }

    private fun learn(id: String, flown: List<Point>) {
        val pass = passed[id]?.second
        flow.addLast(pass != null)
        if (flow.size > Tuning.FLOW_LANDINGS) flow.removeFirst()
        if (pass == null) return
        routes.addLast(flown.filter { it.t < pass }.map { it.copy(t = pass - it.t) })
        if (routes.size > Tuning.ROUTES) routes.removeFirst()
    }

    /**
     * The median time recent Landings took to reach Home from about here, at about this height and heading.
     * ponytail: not scaled for an aircraft faster or slower than those Landings, so its time is off until the straight
     * line takes over; scale by ground speed if the timing figures need it
     */
    private fun recentLandings(o: Snapshot): Double? {
        val alt = o.altFt ?: return null
        val track = o.track ?: return null
        val (x, y) = xy(LatLon(o.lat, o.lon), airport)
        val times = routes.mapNotNull { route ->
            route.filter { abs(it.altFt - alt) <= Tuning.MATCH_FT && abs((it.track - track + 540) % 360 - 180) <= Tuning.MATCH_DEG }
                .minByOrNull { hypot(it.x - x, it.y - y) }
                ?.takeIf { hypot(it.x - x, it.y - y) <= Tuning.MATCH_KM }?.t
        }.sorted()
        if (times.size < Tuning.MATCHES) return null
        return o.t + (times[(times.size - 1) / 2] + times[times.size / 2]) / 2
    }

    /** (km, t) where the hop from [a] to [b] is closest to Home, if that is within Range and below the Ceiling. */
    private fun passing(a: Snapshot, b: Snapshot, settings: AlertSettings): Pair<Double, Double>? {
        val altA = a.altFt ?: return null
        val altB = b.altFt ?: return null
        if (b.t - a.t > Tuning.MAX_GAP_S) return null
        val (x1, y1) = xy(LatLon(a.lat, a.lon), home)
        val (x2, y2) = xy(LatLon(b.lat, b.lon), home)
        val dx = x2 - x1
        val dy = y2 - y1
        val u = (-(x1 * dx + y1 * dy) / ((dx * dx + dy * dy).takeIf { it > 0 } ?: 1.0)).coerceIn(0.0, 1.0)
        val km = hypot(x1 + u * dx, y1 + u * dy)
        val ok = km <= settings.rangeKm && altA + u * (altB - altA) <= elevFt + settings.ceilingM / FT_TO_M
        return if (ok) km to a.t + u * (b.t - a.t) else null
    }

    /**
     * When the current track, extended straight, passes Home within Range and below the Ceiling, if soon.
     * A Landing's track must lead to the Airport, reaching Home first.
     */
    private fun straightLine(o: Snapshot, kind: Kind, settings: AlertSettings): Double? {
        val gs = o.gsKt ?: return null
        val track = o.track ?: return null
        val alt = o.altFt ?: return null
        if (o.onGround || gs <= 0) return null
        val (ex, ey) = heading(track)
        val (hx, hy) = xy(home, LatLon(o.lat, o.lon))  // from the aircraft to Home
        val (ax, ay) = xy(airport, LatLon(o.lat, o.lon))
        val along = hx * ex + hy * ey
        val across = abs(hx * ey - hy * ex)
        val secs = along / (gs * KM_PER_S_PER_KT)
        // ponytail: pressure altitude, which reads up to about 250 m off on days of very high or low air pressure;
        // compare GPS altitude (adsb.lol's alt_geom) instead if a Ceiling that tight matters
        val altAtPass = alt + (o.vrateFpm ?: 0.0) * secs / 60
        val ok = secs > 0 && secs <= Tuning.STRAIGHT_LINE_S && across <= settings.rangeKm &&
            altAtPass <= elevFt + settings.ceilingM / FT_TO_M &&
            (kind == Kind.Takeoff || along < ax * ex + ay * ey && abs(ax * ey - ay * ex) <= Tuning.LINED_UP_KM)
        return if (ok) o.t + secs else null
    }

    private companion object {
        const val KM_PER_DEG = 111.195  // along a meridian
        const val KM_PER_S_PER_KT = 1.852 / 3600
        const val FT_TO_M = 0.3048

        /** Unit vector (east, north) along a track in degrees true. */
        fun heading(track: Double) = sin(Math.toRadians(track)) to cos(Math.toRadians(track))

        /** km east and north of [origin]. Flat: off by well under 1% within 100 km. */
        fun xy(p: LatLon, origin: LatLon) =
            (p.lon - origin.lon) * KM_PER_DEG * cos(Math.toRadians(origin.lat)) to (p.lat - origin.lat) * KM_PER_DEG
    }
}
