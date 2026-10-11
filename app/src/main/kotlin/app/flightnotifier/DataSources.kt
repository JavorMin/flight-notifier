package app.flightnotifier

import android.os.Build
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import kotlin.math.cos

/** How the app names itself to the services it uses, as their terms ask. */
const val USER_AGENT = "FlightNotifier (Android; personal use)"

/**
 * What is known of a flight: its airline, where a Landing came from and where a Takeoff is going. Null when not
 * known, or when the route is doubtful.
 */
class Flight(val airline: String?, val from: String?, val to: String?)

/** An answer from a service other than what was asked for, with its HTTP status: 429 is "too many requests". */
class HttpError(val code: Int, host: String) : IOException("$host answered $code")

/**
 * Where live aircraft come from, for the Airport it was made for: Free or Flightradar24. Exactly one is used at a time,
 * and the two are never combined (ADR 0002).
 */
interface DataSource {
    val pollS: Long       // seconds between polls
    val pollCloseS: Long  // while the next Pass is under Tuning.CLOSE_S away

    /** The aircraft it has now. Throws when it cannot say: an [HttpError] when it answered something else. */
    fun poll(): Poll

    /** The airline and route of [callsign]'s flight, or null when nothing is known of it. */
    fun flight(callsign: String): Flight?

    /** Why it gave no data, from the HTTP [status] it answered with: null when it gave none. */
    fun problem(status: Int?): Problem
}

/**
 * The Free Data source: live aircraft around the [airport] from adsb.lol, no key, and airline and route by callsign
 * from adsbdb. adsb.lol's data is ODbL, so the app credits it on screen.
 */
class FreeData(private val airport: LatLon) : DataSource {
    override val pollS = Tuning.POLL_S
    override val pollCloseS = Tuning.POLL_CLOSE_S

    override fun poll(): Poll = parse(get(String.format(Locale.ROOT, "https://api.adsb.lol/v2/point/%.5f/%.5f/%d",
        airport.lat, airport.lon, Tuning.QUERY_RADIUS_NM)) ?: throw IOException("adsb.lol answered 404"))

    /**
     * Null for a callsign adsbdb does not know. Its route table is often wrong, so the departure airport is kept only
     * when the route ends at the Airport, and the destination only when it starts there.
     */
    override fun flight(callsign: String): Flight? {
        val route = get("https://api.adsbdb.com/v0/callsign/" + URLEncoder.encode(callsign, "UTF-8"))
            ?.getJSONObject("response")?.getJSONObject("flightroute") ?: return null
        val origin = route.getJSONObject("origin")
        val destination = route.getJSONObject("destination")
        // An airport without coordinates is not the Airport: its distance is NaN
        fun JSONObject.isAirport() = km(LatLon(optDouble("latitude"), optDouble("longitude")), airport) <= Tuning.AIRPORT_KM
        fun JSONObject.town() = text("municipality") ?: text("name")
        return Flight(
            airline = route.optJSONObject("airline")?.text("name"),
            from = origin.town().takeIf { destination.isAirport() },
            to = destination.town().takeIf { origin.isAirport() },
        )
    }

    override fun problem(status: Int?) = if (status == 429) Problem.Busy else Problem.NotAnswering

    /** As tools/recorder.py parses it. Aircraft without a position are dropped. */
    private fun parse(body: JSONObject): Poll {
        val now = body.getDouble("now") / 1000
        val ac = body.getJSONArray("ac")
        val aircraft = ArrayList<Snapshot>(ac.length())
        for (i in 0 until ac.length()) {
            val a = ac.getJSONObject(i)
            val alt = a.opt("alt_baro")
            aircraft += Snapshot(
                id = a.getString("hex"),
                callsign = a.text("flight"),
                lat = a.num("lat") ?: continue,
                lon = a.num("lon") ?: continue,
                altFt = (alt as? Number)?.toDouble(),
                gsKt = a.num("gs"),
                track = a.num("track"),
                vrateFpm = a.num("baro_rate") ?: a.num("geom_rate"),
                onGround = alt == "ground",
                type = a.text("t"),
                t = now - (a.num("seen_pos") ?: 0.0),
            )
        }
        return Poll(now, aircraft)
    }
}

/**
 * The Flightradar24 Data source, on the resident's own paid plan with their [key]: the [airport]'s traffic from
 * Flightradar24's full live positions, which give each flight's origin, destination and airline. Every aircraft in an
 * answer costs credits, so it is asked every few minutes, and only for the aircraft near enough to [home] to pass it
 * before the next poll. Its terms: no key ships with the app, and the app credits Flightradar24 on screen. Nothing it
 * sends is kept beyond the running service. Needs an Airport with an ICAO or IATA code.
 */
class Fr24Data(
    private val key: String, private val airport: Airport, private val home: LatLon, private val airports: List<Airport>,
) : DataSource {
    override val pollS = Tuning.FR24_POLL_S
    override val pollCloseS = Tuning.FR24_POLL_S  // a poll costs credits however close a Pass is
    private val airportCode = requireNotNull(airport.icao ?: airport.iata) { "Flightradar24 needs the Airport's code" }
    @Volatile private var routes = emptyMap<String, Route>()  // per callsign in the last poll
    // Names by code, each asked for once: a credit each. "" for one Flightradar24 does not know
    private val airlines = ConcurrentHashMap<String, String>()

    /** A flight's origin, destination and airline, as codes. */
    private class Route(val from: String?, val to: String?, val airline: String?)

    override fun poll(): Poll {
        val dLat = Tuning.FR24_BOX_KM / KM_PER_DEG
        val dLon = dLat / cos(Math.toRadians(home.lat))
        // ponytail: from 1 ft, assuming Flightradar24 gives aircraft on the ground 0 ft, as its map does, so that
        // those taxiing at the Airport are not charged for; check with a paid key
        val body = get(String.format(Locale.ROOT,
            "$API/live/flight-positions/full?bounds=%.4f,%.4f,%.4f,%.4f&airports=%s&altitude_ranges=1-%d",
            home.lat + dLat, home.lat - dLat, home.lon - dLon, home.lon + dLon,
            URLEncoder.encode(airportCode, "UTF-8"), (airport.elevFt + Tuning.TRAFFIC_MAX_FT).toInt()), *headers())
            ?: throw IOException("Flightradar24 answered 404")
        return parse(body, System.currentTimeMillis() / 1000.0)
    }

    /** Its answer [body], received at [now], epoch seconds. Keeps the routes of its flights for [flight]. */
    internal fun parse(body: JSONObject, now: Double): Poll {
        val utc = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val data = body.getJSONArray("data")
        val aircraft = ArrayList<Snapshot>(data.length())
        val found = HashMap<String, Route>()
        fun JSONObject.isAirport(end: String) = listOf("icao", "iata").any { text("${end}_$it") in airport.codes }
        for (i in 0 until data.length()) {
            val a = data.getJSONObject(i)
            val landing = a.isAirport("dest")
            val callsign = a.text("callsign")
            aircraft += Snapshot(
                id = a.getString("fr24_id"),
                callsign = callsign,
                lat = a.num("lat") ?: continue,
                lon = a.num("lon") ?: continue,
                altFt = a.num("alt"),
                gsKt = a.num("gspeed"),
                track = a.num("track"),
                vrateFpm = a.num("vspeed"),
                onGround = false,  // the query leaves those out
                type = a.text("type"),
                t = a.text("timestamp")?.let { runCatching { utc.parse(it)!!.time / 1000.0 }.getOrNull() } ?: now,
                // Neither, or both for a flight going round the Airport: the engine tells it by its motion
                kind = if (landing == a.isAirport("orig")) null else if (landing) Kind.Landing else Kind.Takeoff,
            )
            if (callsign != null) found[callsign] = Route(a.text("orig_icao") ?: a.text("orig_iata"),
                a.text("dest_icao") ?: a.text("dest_iata"), a.text("operating_as") ?: a.text("painted_as"))
        }
        routes = found
        return Poll(now, aircraft)
    }

    /**
     * From the last poll. Airports are named by their town from the bundled list, at no cost, or by their code;
     * airlines by Flightradar24, and if that fails the flight is shown without one.
     */
    override fun flight(callsign: String): Flight? {
        val route = routes[callsign] ?: return null
        fun town(code: String) = airports.firstOrNull { it.icao == code || it.iata == code }?.run { city ?: name } ?: code
        return Flight(
            airline = route.airline?.let { runCatching { airline(it) }.getOrNull() },
            from = route.from?.let(::town),
            to = route.to?.let(::town),
        )
    }

    override fun problem(status: Int?) = when (status) {
        401, 403 -> Problem.WrongKey
        402 -> Problem.NoCredits
        429 -> Problem.Fr24Busy
        else -> Problem.Fr24NotAnswering
    }

    private fun airline(code: String) = airlines.getOrPut(code) {
        get("$API/static/airlines/${URLEncoder.encode(code, "UTF-8")}/light", *headers())?.text("name").orEmpty()
    }.ifEmpty { null }

    private fun headers() = arrayOf("Authorization" to "Bearer $key", "Accept-Version" to "v1", "Accept" to "application/json")

    private companion object {
        const val API = "https://fr24api.flightradar24.com/api"
        const val KM_PER_DEG = 111.195  // along a meridian
    }
}

/** The JSON at [url], or null if there is none (404). */
private fun get(url: String, vararg headers: Pair<String, String>): JSONObject? {
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 30_000
    c.readTimeout = 30_000
    c.setRequestProperty("User-Agent", USER_AGENT)
    if (c is HttpsURLConnection) withLetsEncrypt?.let { c.sslSocketFactory = it }
    for ((name, value) in headers) c.setRequestProperty(name, value)
    try {
        if (c.responseCode == 404) return null
        if (c.responseCode != 200) throw HttpError(c.responseCode, c.url.host)
        return JSONObject(c.inputStream.bufferedReader().use { it.readText() })
    } finally {
        c.disconnect()
    }
}

/**
 * On phones older than Android 7.1.1, which lack Let's Encrypt's roots, trusts them beside the phone's own: adsb.lol
 * and adsbdb certify with them. Null on newer phones, which have them.
 */
private val withLetsEncrypt: SSLSocketFactory? by lazy {
    if (Build.VERSION.SDK_INT >= 25) return@lazy null
    val trusted = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null) }
    val phone = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
    for (alias in phone.aliases()) trusted.setCertificateEntry(alias, phone.getCertificate(alias))
    for (root in listOf("isrg-root-x1", "isrg-root-x2")) {
        val pem = FreeData::class.java.getResourceAsStream("/letsencrypt/$root.pem")!!  // src/main/resources
        trusted.setCertificateEntry(root, pem.use { CertificateFactory.getInstance("X.509").generateCertificate(it) })
    }
    val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(trusted) }
    SSLContext.getInstance("TLS").apply { init(null, trust.trustManagers, null) }.socketFactory
}

private fun JSONObject.num(key: String) = (opt(key) as? Number)?.toDouble()

/** Null when missing, empty or JSON null, which optString would turn into "null". */
private fun JSONObject.text(key: String) = if (isNull(key)) null else optString(key).trim().ifEmpty { null }
