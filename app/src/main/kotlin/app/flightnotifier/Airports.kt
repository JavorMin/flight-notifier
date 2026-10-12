package app.flightnotifier

import android.content.Context
import java.text.Normalizer
import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * One airport in the bundled list. [id] is what the settings save; [icao] and [iata] are its codes, if any; [country]
 * is an ISO 3166 code; [elevFt] its height above sea level, 0 where OurAirports lacks it.
 */
class Airport(
    val id: String, val icao: String?, val iata: String?, val name: String, val city: String?, val country: String,
    val at: LatLon, val elevFt: Double = 0.0,
) {
    val codes = listOfNotNull(iata, icao).distinct()
    val nameAndCity = " " + plain("$name ${city.orEmpty()}")  // as a search compares them; each word after a space

    /** "London, United Kingdom" */
    val where get() = listOfNotNull(city, Locale.Builder().setRegion(country).build().getDisplayCountry(Locale.ENGLISH))
        .joinToString(", ")
}

/**
 * The airports that can have Airport traffic, from OurAirports (public domain), bundled by `tools/airports.py` so
 * that choosing one needs no network. Largest first.
 */
object Airports {
    private var all: List<Airport>? = null

    // ponytail: read on the main thread when first needed, by the settings screen or the service starting, about 0.3 s
    // in a debug build on the emulator; read it in the background if either is slow on the resident's phone
    fun all(c: Context) = all ?: c.assets.open("airports.tsv").bufferedReader().useLines { lines ->
        lines.map { line ->
            val f = line.split('\t')
            Airport(f[0], f[1].ifEmpty { null }, f[2].ifEmpty { null }, f[3], f[4].ifEmpty { null }, f[5],
                LatLon(f[6].toDouble(), f[7].toDouble()), f[8].toDoubleOrNull() ?: 0.0)
        }.toList()
    }.also { all = it }

    fun find(c: Context, id: String?) = all(c).firstOrNull { it.id == id }

    /**
     * Those whose code is [query], then those with a word of their name or city starting with it, then those
     * containing it anywhere; ignoring case and accents, largest first within each.
     */
    fun search(airports: List<Airport>, query: String): List<Airport> {
        val code = query.trim().uppercase(Locale.ROOT)
        val text = plain(query.trim())
        if (text.isEmpty()) return emptyList()
        val each = airports.asSequence()
        return (each.filter { code in it.codes } + each.filter { " $text" in it.nameAndCity } +
            each.filter { text in it.nameAndCity }).distinct().take(8).toList()
    }

    fun nearest(airports: List<Airport>, home: LatLon) =
        airports.map { it to km(it.at, home) }.sortedBy { it.second }.take(5).map { it.first }
}

/**
 * What the Airport chooser lists below its search box: [heading] over the [rows], each an airport and its place, or
 * [noMatch] when a search finds nothing.
 */
class AirportList(val heading: String?, val rows: List<Pair<Airport, String>>, val noMatch: String? = null)

/**
 * The Airport chooser's suggestions from [airports]. Distances are from [home] if set, otherwise from [here], where the
 * phone is once found: the phone's location only stands in for Home on this screen.
 */
class AirportSuggestions(private val airports: List<Airport>, private val home: LatLon?, private val here: LatLon?) {
    private val from = home ?: here
    private val fromName = if (home != null) "Home" else "you"

    /** "London, United Kingdom · 10 km from Home"; the codes go in their own badge. */
    fun place(a: Airport) = a.where + from?.let {
        " · %,d km from %s".format(km(a.at, it).roundToInt(), fromName)
    }.orEmpty()

    /**
     * What to list for [query], or null when there is nothing to list. With an Airport [chosen], the list shows only
     * while [searching] (the search box has focus), except that once the resident asked for the airports near the
     * phone ([nearYou]) before Home is set, they stay listed, so that the chosen Airport can still be changed.
     */
    fun list(query: String, searching: Boolean, chosen: Airport?, nearYou: Boolean): AirportList? {
        if (!searching && chosen != null && (home != null || !nearYou)) return null
        if (query.isNotBlank()) {
            val found = Airports.search(airports, query)
            return AirportList(null, found.map { it to place(it) },
                if (found.isEmpty()) "No airport found. Try its city or its code." else null)
        }
        val point = from ?: return null
        return AirportList("NEAREST TO ${fromName.uppercase()}",
            Airports.nearest(airports, point).map { it to place(it) })
    }
}

/** How far from Home an Airport can be before its Landings are above the Ceiling wherever they come within Range. */
fun farAirportKm(s: AlertSettings) = s.ceilingM / Tuning.FAR_AIRPORT_M_PER_KM + s.rangeKm

/** Great-circle (haversine) distance; within 0.5% of the WGS84 ellipsoid, and plain Kotlin so JVM tests can run it. */
fun km(a: LatLon, b: LatLon): Double {
    fun hav(deg: Double) = sin(Math.toRadians(deg) / 2).let { it * it }
    val h = hav(b.lat - a.lat) + cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * hav(b.lon - a.lon)
    return 2 * EARTH_KM * asin(sqrt(h))
}

private const val EARTH_KM = 6371.0  // mean radius

/** Lower case without accents, so that "zurich" finds "Zürich". */
private fun plain(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(ACCENTS, "").lowercase(Locale.ROOT)

private val ACCENTS = Regex("\\p{Mn}+")
