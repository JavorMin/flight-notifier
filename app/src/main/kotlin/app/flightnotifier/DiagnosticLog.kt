package app.flightnotifier

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * One entry of the diagnostic log: a Pass that was announced, that happened, or both. Times are epoch seconds.
 * [announced] is null for a Pass that happened with no Alert (missed), [passed] for an announced Pass that did not
 * happen. [predicted]: the Pass time first announced. [leadTimeMin]: the resident's Lead time then.
 */
data class LogEntry(
    val aircraftId: String, val callsign: String?, val kind: Kind, val leadTimeMin: Int,
    val announced: Double?, val predicted: Double?, val passed: Double?,
)

/**
 * The diagnostic log: a tuning tool for the project owner, not a flight history for the resident. Compares each
 * announced Pass with when its aircraft really passed Home, and finds the Passes that came with no Alert. What really
 * happened is found as docs/pass-prediction.md measures it, by its own rules rather than the Alert engine's, so that
 * tuning the engine does not move it: a run of hops passing Home is one Pass, at the closest of them, and it counts
 * only if its aircraft is at the Airport within half an hour of it. So an entry may be complete only once its aircraft
 * has landed. Knows nothing of Android. ponytail: in memory, so the entries still waiting for that, up to half an hour
 * of them, are lost when the background runner stops; the log notes each stop. Save them if those matter.
 */
class DiagnosticLog(private val home: LatLon, private val airport: LatLon, private val elevFt: Double = 0.0) {
    private val last = HashMap<String, Snapshot>()      // per aircraft: its latest snapshot, while a hop can join it
    private val runs = HashMap<String, ActualPass>()    // per aircraft passing Home: its closest hop so far
    private val atAirport = HashMap<String, Double>()   // per aircraft: when it was last at the Airport, if lately
    private val unconfirmed = ArrayList<ActualPass>()   // Passes not yet known to be Airport traffic
    private val announced = ArrayList<Announced>()      // Alerts not yet matched to a Pass or found to have none

    private class ActualPass(val id: String, val callsign: String?, val kind: Kind, val km: Double, val t: Double)

    // ended: when it left the Alert state
    private class Announced(val entry: LogEntry, val at: Double, var ended: Double = Double.POSITIVE_INFINITY)

    /** The entries completed by [poll], whose Alert state under [settings] was [alerts]. */
    fun update(poll: Poll, alerts: List<Alert>, settings: AlertSettings): List<LogEntry> {
        val now = poll.time
        for (o in poll.aircraft) {
            val prev = last[o.id]
            if (prev != null && prev.t >= o.t) continue  // a stale repeat
            last[o.id] = o
            if (isAtAirport(o, airport, elevFt)) atAirport[o.id] = o.t
            val hit = prev?.let { passing(it, o, home, settings, elevFt) }
            if (prev == null || hit == null) runs.remove(o.id)?.let { unconfirmed += it }
            else if (hit.first < (runs[o.id]?.km ?: Double.POSITIVE_INFINITY)) {
                // Heading closer to the Airport: a Landing, also on its way round again after going round
                val kind = if (km(o, airport) < km(prev, airport)) Kind.Landing else Kind.Takeoff
                runs[o.id] = ActualPass(o.id, o.callsign, kind, hit.first, hit.second)
            }
        }
        last.values.removeAll { now - it.t > MAX_GAP_S }  // no later hop can join it
        runs.keys.filter { it !in last }.forEach { unconfirmed += runs.remove(it)!! }
        atAirport.values.removeAll { now - it > TRUTH_WINDOW_S }

        val ids = alerts.map { it.aircraftId }.toSet()
        for (a in announced) if (a.ended.isInfinite() && a.entry.aircraftId !in ids) a.ended = now
        for (a in alerts) if (a.isNew) {
            val entry = LogEntry(a.aircraftId, a.callsign, a.kind, settings.leadTimeMin, now, a.passTime, null)
            announced += Announced(entry, now)
        }

        val out = ArrayList<LogEntry>()
        // A Pass is Airport traffic once its aircraft is at the Airport within TRUTH_WINDOW_S, before or after it.
        // It is for each Alert of its aircraft from shortly before that was announced until shortly after it ended
        unconfirmed.removeAll { p ->
            if (p.id !in atAirport) return@removeAll now - p.t > TRUTH_WINDOW_S
            val alerted = announced.filter { it.entry.aircraftId == p.id && p.t in it.at - EARLY_S..it.ended + GRACE_S }
            announced.removeAll(alerted.toSet())
            out += alerted.map { it.entry.copy(passed = p.t) }
            if (alerted.isEmpty() && p.kind in settings.kinds) {
                out += LogEntry(p.id, p.callsign, p.kind, settings.leadTimeMin, null, null, p.t)
            }
            true
        }
        announced.removeAll { a ->
            val id = a.entry.aircraftId
            (now - a.ended > GRACE_S && id !in runs && unconfirmed.none { it.id == id }).also { if (it) out += a.entry }
        }
        return out
    }

    /** How what really happened is found, as in docs/pass-prediction.md; the accuracy test finds it the same way. */
    internal companion object {
        // Not tuning values of the app
        const val MAX_GAP_S = 120.0        // positions further apart than this are not joined into a track
        const val AIRPORT_KM = 3.0         // at the Airport: on the ground, or below AIRPORT_FT above it within AIRPORT_KM
        const val AIRPORT_FT = 1000.0
        const val TRUTH_WINDOW_S = 1800.0  // Airport traffic is at the Airport this soon after its Pass (a Landing; a
                                           // go-around fits) or before it (a Takeoff)
        const val EARLY_S = 60.0           // an Alert is for a Pass of its aircraft from this long before it was
        const val GRACE_S = 120.0          // announced until this long after it ended

        /** [elevFt]: the Airport's height above sea level, which the heights here are above. */
        fun isAtAirport(o: Snapshot, airport: LatLon, elevFt: Double = 0.0) =
            km(o, airport) <= AIRPORT_KM && (o.onGround || o.altFt != null && o.altFt < elevFt + AIRPORT_FT)

        /** (km, t) where the hop from [a] to [b] is closest to [home], if within Range and below the Ceiling. */
        fun passing(a: Snapshot, b: Snapshot, home: LatLon, settings: AlertSettings, elevFt: Double = 0.0): Pair<Double, Double>? {
            val altA = a.altFt ?: return null
            val altB = b.altFt ?: return null
            if (b.t - a.t > MAX_GAP_S) return null
            val (x1, y1) = xy(a, home)
            val (x2, y2) = xy(b, home)
            val dx = x2 - x1
            val dy = y2 - y1
            val u = (-(x1 * dx + y1 * dy) / ((dx * dx + dy * dy).takeIf { it > 0 } ?: 1.0)).coerceIn(0.0, 1.0)
            val km = hypot(x1 + u * dx, y1 + u * dy)
            val ok = km <= settings.rangeKm && altA + u * (altB - altA) <= elevFt + settings.ceilingM / 0.3048
            return if (ok) km to a.t + u * (b.t - a.t) else null
        }

        private fun km(o: Snapshot, origin: LatLon) = xy(o, origin).let { (x, y) -> hypot(x, y) }

        /** km east and north of [origin], flat, as the Alert engine measures. */
        private fun xy(o: Snapshot, origin: LatLon) =
            (o.lon - origin.lon) * 111.195 * cos(Math.toRadians(origin.lat)) to (o.lat - origin.lat) * 111.195
    }
}

/** The log's columns, tab-separated, as [line] writes them. */
const val LOG_COLUMNS =
    "Date\tAnnounced\tPredicted\tPassed\tPredicted minus passed (s)\tLead time (min)\tKind\tFlight\tAircraft"

/** The entry as a line of the log: tab-separated, in the phone's local time. */
fun LogEntry.line(): String {
    fun time(t: Double?) = t?.let { stamp(it, "HH:mm:ss") }
    val error = if (predicted != null && passed != null) (predicted - passed).roundToInt().toString() else ""
    return listOf(
        stamp(announced ?: passed!!, "yyyy-MM-dd"), time(announced) ?: "no Alert", time(predicted).orEmpty(),
        time(passed) ?: "did not pass", error, "$leadTimeMin", "$kind", callsign.orEmpty(), aircraftId,
    ).joinToString("\t")
}

private fun stamp(t: Double, pattern: String): String =
    SimpleDateFormat(pattern, Locale.ROOT).format(Date((t * 1000).toLong()))

private const val LOG = "diagnostic.log"
private const val OLD_LOG = "diagnostic.old.log"

/** Adds [lines] to the log. Kept to two files: a full one becomes the old one, replacing the one before. */
fun writeLog(c: Context, lines: List<String>) {
    if (lines.isEmpty()) return
    val file = File(c.filesDir, LOG)
    try {
        if (file.length() >= Tuning.LOG_BYTES) file.renameTo(File(c.filesDir, OLD_LOG))
        file.appendText(lines.joinToString("") { "$it\n" })
    } catch (e: IOException) {  // a full phone, say: Alerts carry on without it
        Log.w("DiagnosticLog", "cannot write the diagnostic log", e)
    }
}

/** Notes in the log what the background runner did, such as starting or losing data, so that gaps can be told. */
fun noteInLog(c: Context, text: String) =
    writeLog(c, listOf("# ${stamp(System.currentTimeMillis() / 1000.0, "yyyy-MM-dd HH:mm:ss")} $text"))

/** Offers the whole log as one text file through the phone's share menu, e.g. to email it. */
fun shareLog(c: Context) {
    val text = listOf(OLD_LOG, LOG).joinToString("") { File(c.filesDir, it).takeIf(File::exists)?.readText().orEmpty() }
    val file = File(c.cacheDir, "log").apply { mkdirs() }.resolve("flight-notifier-log.txt")
    val now = stamp(System.currentTimeMillis() / 1000.0, "yyyy-MM-dd HH:mm")
    file.writeText("# Flight Notifier diagnostic log, shared $now. Times are the phone's, ${TimeZone.getDefault().id}" +
        ". An entry is written once its Pass is over, up to half an hour later.\n$LOG_COLUMNS\n$text")
    val uri = FileProvider.getUriForFile(c, "${c.packageName}.log", file)
    c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_SUBJECT, "Flight Notifier diagnostic log")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
}
