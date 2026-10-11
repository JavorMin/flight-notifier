package app.flightnotifier

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.text.format.DateFormat
import android.util.Log
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.util.Calendar
import java.util.Date
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/** Why the background runner is getting no data, as the status line and the running notification tell it. */
enum class Problem(val title: String, val text: String) {
    WaitingForWifi("Waiting for Wi-Fi", "Wi-Fi only is on, so no Alerts come while the phone uses mobile data."),
    NoInternet("No internet", "Alerts start again by themselves when the phone is back online."),
    Busy("adsb.lol is busy", BUSY),
    NotAnswering("adsb.lol is not answering", NOT_ANSWERING),
    Fr24Busy("Flightradar24 is busy", BUSY),
    Fr24NotAnswering("Flightradar24 is not answering", NOT_ANSWERING),
    WrongKey("Flightradar24 did not accept your key", "Turn Alerts off, then check the key and that your" +
        " Flightradar24 plan is active, or switch back to Free data."),
    NoCredits("Your Flightradar24 credits have run out", "Alerts start again by themselves once you add credits to" +
        " your plan. Or turn Alerts off and switch back to Free data."),
}

private const val BUSY = "It asked the app to ask less often. Alerts start again by themselves when it answers."
private const val NOT_ANSWERING = "The app keeps trying. Alerts start again by themselves when it answers."

/**
 * What the background runner last found, for the status line. ponytail: in memory, so a process the phone killed comes
 * back with no last data time; save it if the status line should tell how long the app was stopped.
 */
object Watching {
    @Volatile var problem: Problem? = null
    @Volatile var lastData = 0L  // epoch ms, 0 for none yet
}

/**
 * The background runner: a foreground service that polls the chosen Data source for the Airport, feeds each poll
 * to the Alert engine and shows the result, with the airline and route of each Alert's flight once looked up. It fires
 * Alerts itself, so no alarms are scheduled while it runs, and keeps the diagnostic log. It stops itself when Quiet
 * hours begin, and with "Wi-Fi only" it does not poll while the phone is on mobile data. When it gets no data its
 * running notification says why, and it keeps trying, less often while the Data source fails.
 */
class WatchService : Service() {
    private var loop: Thread? = null
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile private var stopped = false
    @Volatile private var dismissed = false  // the resident swiped the Alert away since the last new Pass
    private var shown = emptyList<Alert>()  // the Alert state last shown
    @Volatile private var elevFt = 0.0  // the Airport's height above sea level, which the Alert's height is above
    private val flights = ConcurrentHashMap<String, Flight>()  // per callsign with an Alert, once asked
    // Away from polling and from each other, so that a slow lookup holds up no Alert and no other lookup
    private val lookups = Executors.newCachedThreadPool()
    private var backoff = 0L   // seconds; doubles with each failure of the Data source, so that it is asked less often
    private var retryAt = 0L             // epoch ms; it is not asked again before then

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Watching.problem = null  // the last run's problem may be gone; the first poll tells
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == DISMISSED) {
            dismissed = true
            return START_STICKY
        }
        val places = savedPlaces(this)
        val source = places?.let { (airport, home) -> savedSource(this, airport, home) }
        if (places == null || source == null || !isOn(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        createChannels(this)
        val running = running(this, Watching.problem)
        // The type exists from Android 14; earlier versions take the service without one
        if (Build.VERSION.SDK_INT >= 34) startForeground(RUNNING_ID, running, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(RUNNING_ID, running)
        NotificationManagerCompat.from(this).cancel(RESUME_ID)  // asked to resume, and has
        if (loop == null) {
            // Keeps polling with the screen off. ponytail: held all day; ticket 15 measures the battery cost on a
            // real phone
            wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FlightNotifier:watch").apply { acquire() }
            val (airport, home) = places
            loop = thread(name = "watch") { watch(airport, home, source) }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        if (loop != null) noteInLog(this, "stopped: Passes still under way are not logged")
        stopped = true
        loop?.interrupt()
        lookups.shutdownNow()
        wakeLock?.release()
        NotificationManagerCompat.from(this).cancel(ALERT_ID)
    }

    private fun watch(chosen: Airport, home: LatLon, source: DataSource) {
        val airport = chosen.at
        elevFt = chosen.elevFt
        val engine = AlertEngine(home = home, airport = airport, elevFt = chosen.elevFt)
        val log = DiagnosticLog(home = home, airport = airport, elevFt = chosen.elevFt)
        // Flightradar24's polls are too far apart for the log to tell when aircraft passed Home
        val logsPasses = source is FreeData
        savedSettings(this).let {  // Home is left out: the log is for sharing
            noteInLog(this, "started: Airport ${formatLatLon(airport)} at ${chosen.elevFt.roundToInt()} ft, Range ${it.rangeKm} km," +
                " Ceiling ${it.ceilingM.roundToInt()} m" + if (logsPasses) "" else ", Flightradar24 data: no Passes logged")
        }
        backoff = source.pollS
        while (!stopped) {
            // Settings are read each poll, even while not asking for data: the resident may change them while Alerts
            // are on
            val quietUntil = savedQuietHours(this)?.endIfIn(Calendar.getInstance())
            if (quietUntil != null) {
                startAt(this, quietUntil)
                return stopSelf()
            }
            val now = System.currentTimeMillis()
            val poll = fetch(source, now)
            var wait = source.pollS
            if (poll == null) {
                // Without data nothing corrects or ends an Alert, so it is not shown as current: at once off Wi-Fi,
                // where data stays away, and otherwise once the data is as old as the engine holds an Alert whose
                // aircraft has dropped out of it, and from a poll at least. The engine keeps the Pass, so when data
                // returns its Alert comes back silently, or stays away if swiped away
                val stale = now - Watching.lastData >= maxOf(Tuning.HOLD_S.toLong(), 2 * source.pollS) * 1000
                if (stale || Watching.problem == Problem.WaitingForWifi) show(emptyList())
            } else try {
                val settings = savedSettings(this)
                val alerts = engine.update(poll, settings)
                show(alerts)
                lookUp(alerts, source)
                val next = alerts.firstOrNull()
                if (next != null && next.passTime - poll.time < Tuning.CLOSE_S) wait = source.pollCloseS
                if (logsPasses) writeLog(this, log.update(poll, alerts, settings).map { it.line() })
            } catch (e: Exception) {  // unattended all day: carries on whatever happens
                Log.e(TAG, "cannot update the Alerts or the diagnostic log", e)
            }
            try {
                Thread.sleep(wait * 1000)
            } catch (e: InterruptedException) {
                return
            }
        }
    }

    /**
     * The Data source's answer, or null when there is none: off Wi-Fi with "Wi-Fi only" on, while waiting to ask again
     * after a failure, or when asking fails. Reports what stops it, if anything.
     */
    private fun fetch(source: DataSource, now: Long): Poll? {
        if (isWifiOnly(this) && !onWifi()) return null.also { report(Problem.WaitingForWifi) }
        if (now < retryAt) return null
        return try {
            source.poll().also {
                Watching.lastData = now
                backoff = source.pollS
                report(null)
            }
        } catch (e: Exception) {  // unattended all day: any failure is retried
            Log.w(TAG, "poll failed", e)
            if (!online()) report(Problem.NoInternet)  // asked again at the next poll: nothing reached the Data source
            else {
                backoff = minOf(backoff * 2, Tuning.MAX_BACKOFF_S)
                retryAt = now + backoff * 1000
                report(source.problem((e as? HttpError)?.code))
            }
            null
        }
    }

    /**
     * Tells the status line, the running notification and the diagnostic log what stops the app getting data, if
     * anything.
     */
    private fun report(problem: Problem?) {
        // Stopped, its notification is gone: one posted now would stay up while nothing runs
        if (stopped || problem == Watching.problem) return
        Watching.problem = problem
        noteInLog(this, problem?.title ?: "Data received again")
        post(this, RUNNING_ID, running(this, problem))
    }

    private fun network() = (getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager)
        .run { getNetworkCapabilities(activeNetwork) }

    /** Whether the phone's internet is Wi-Fi (or a cable), not mobile data. */
    private fun onWifi() = network()?.run {
        hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    } == true

    /** Whether the phone's internet works, as Android last found when it checked. */
    private fun online() = network()?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true

    /**
     * Looks up the airline and route of each callsign with an Alert, once while it has one, and shows the Alert again
     * when they arrive. Forgets the callsigns that no longer have one. ponytail: a failed lookup is not repeated, so
     * one network blip leaves that Pass without airline and route; retry on the next poll if that shows in use.
     */
    private fun lookUp(alerts: List<Alert>, source: DataSource) {
        val callsigns = alerts.mapNotNull { it.callsign }
        flights.keys.retainAll(callsigns.toSet())
        if (savedDetails(this).none { it == Detail.Airline || it == Detail.Route }) return
        for (callsign in callsigns) if (flights.putIfAbsent(callsign, UNKNOWN) == null) lookups.execute {
            val found = try {
                source.flight(callsign)
            } catch (e: Exception) {
                null.also { Log.w(TAG, "no details for $callsign", e) }
            }
            if (found != null && flights.replace(callsign, UNKNOWN, found)) showAgain()
        }
    }

    @Synchronized
    private fun showAgain() = show(shown.map { it.copy(isNew = false) })

    /**
     * The notification presenter: one notification for the whole Alert state, readable on the lock screen. Collapsed,
     * it shows the next Pass with a countdown that the system runs by itself; expanded, every Pass in time order. It
     * sounds only when a new Pass is announced, and is gone when nothing is coming. Swiped away, it stays away until
     * a new Pass is announced. Each Pass tells what the resident chose to see of its aircraft, as far as it is known.
     */
    @Synchronized
    private fun show(alerts: List<Alert>) {
        shown = alerts
        val next = alerts.firstOrNull()
        if (alerts.any { it.isNew }) dismissed = false
        // Cancelling again while dismissed also clears an update that crossed the swipe
        if (stopped || next == null || dismissed) return NotificationManagerCompat.from(this).cancel(ALERT_ID)
        fun at(a: Alert) = DateFormat.getTimeFormat(this).format(Date((a.passTime * 1000).toLong()))
        val chosen = savedDetails(this)
        fun about(a: Alert): List<String> {
            val d = a.callsign?.let { flights[it] }
            return listOfNotNull(
                d?.airline.takeIf { Detail.Airline in chosen },
                (if (a.kind == Kind.Landing) d?.from?.let { "from $it" } else d?.to?.let { "to $it" })
                    .takeIf { Detail.Route in chosen },
                a.type.takeIf { Detail.Type in chosen },
                a.callsign.takeIf { Detail.FlightNumber in chosen },
                // Above the Airport, as the Ceiling is, to the nearest 10 m; the unit kept on the number's line
                a.altFt?.let { "now at %,d\u00A0m".format(((it - elevFt) * 0.3048 / 10).roundToInt() * 10) }
                    .takeIf { Detail.Altitude in chosen },
            )
        }
        val more = alerts.size - 1
        val correction = alerts.none { it.isNew }  // no new Pass: nothing to sound for
        val text = (about(next) + listOfNotNull("$more more after it".takeIf { more > 0 })).joinToString(" · ")
        val builder = notification(this, ALERTS)
            .setContentTitle("${next.kind} over Home at ${at(next)}")
            .setContentText(text)
            .setWhen((next.passTime * 1000).toLong())
            // Counts down from Android 7; before, shows the time. ponytail: once the Pass time has gone by it counts
            // below zero until the next poll drops the Pass, up to POLL_S; post again at the Pass time if that matters
            .also { if (Build.VERSION.SDK_INT >= 24) it.setUsesChronometer(true).setChronometerCountDown(true) }
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(Notification.DEFAULT_SOUND)
            // Corrections are silent. Silent updates do not count towards Android's notification cooldown, so a new
            // Pass still sounds at full volume. Before Android 8 a silent update also stops a sound still playing, as
            // Android 7 does when the airline arrives a second after a new Pass; there a correction keeps its sound
            // and only alerts once, which plays nothing for an update
            .also { if (Build.VERSION.SDK_INT >= 26) it.setSilent(correction) else it.setOnlyAlertOnce(correction) }
            .setDeleteIntent(PendingIntent.getService(this, 0, Intent(this, WatchService::class.java).setAction(DISMISSED),
                PendingIntent.FLAG_IMMUTABLE))
        if (more > 0) builder.setStyle(NotificationCompat.InboxStyle().also { style ->  // its own apply() hides Kotlin's
            alerts.take(INBOX_ROWS).forEach { style.addLine((listOf("${at(it)} ${it.kind}") + about(it)).joinToString(" · ")) }
            if (alerts.size > INBOX_ROWS) style.setSummaryText("${alerts.size - INBOX_ROWS} more")
        })
        else builder.setStyle(NotificationCompat.BigTextStyle().bigText(text))  // expanded, every detail fits
        post(this, ALERT_ID, builder.build())
    }

    private companion object {
        const val DISMISSED = "app.flightnotifier.DISMISSED"
        const val INBOX_ROWS = 7  // the most lines Android shows in an expanded notification's list
        val UNKNOWN = Flight(null, null, null)  // asked, and nothing found yet
    }
}

private const val TAG = "WatchService"
private const val RUNNING = "running"
private const val ALERTS = "alerts"
private const val RUNNING_ID = 1
private const val ALERT_ID = 2
private const val RESUME_ID = 3

/** One of the app's notifications, readable on the lock screen; a tap opens the settings. */
private fun notification(c: Context, channel: String) = NotificationCompat.Builder(c, channel)
    .setSmallIcon(R.drawable.ic_plane)
    .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
    .setContentIntent(PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE))

/**
 * The running notification: watching, or why there is no data. On the quiet channel, so that no failure ever makes a
 * sound or looks like an Alert.
 */
private fun running(c: Context, problem: Problem?): Notification {
    val text = problem?.text ?: "An Alert comes before an aircraft passes Home"
    return notification(c, RUNNING)
        .setContentTitle(problem?.title ?: "Watching for aircraft")
        .setContentText(text)
        .setStyle(NotificationCompat.BigTextStyle().bigText(text))  // expanded, the whole text
        .build()
}

/** Posts or updates one of the app's notifications. Without the notification permission nothing more can be done. */
private fun post(c: Context, id: Int, n: Notification) = try {
    NotificationManagerCompat.from(c).notify(id, n)
} catch (e: SecurityException) {  // notification permission withdrawn, or never given
    Log.w(TAG, "cannot notify", e)
}

/**
 * Whether the phone lets the app show Alerts: the resident may have refused the notification permission, or switched
 * off the app's notifications or just its Alerts in the phone's settings.
 */
fun canShowAlerts(c: Context) = NotificationManagerCompat.from(c).run {
    areNotificationsEnabled() &&
        getNotificationChannelCompat(ALERTS)?.importance != NotificationManagerCompat.IMPORTANCE_NONE
}

/** The quiet channel for the running notification and the high-importance one, with sound, for Alerts. */
private fun createChannels(c: Context) = NotificationManagerCompat.from(c).createNotificationChannelsCompat(listOf(
    NotificationChannelCompat.Builder(RUNNING, NotificationManagerCompat.IMPORTANCE_LOW).setName("Running").build(),
    NotificationChannelCompat.Builder(ALERTS, NotificationManagerCompat.IMPORTANCE_HIGH).setName("Alerts").build(),
))

/**
 * Asks the resident to tap to start watching again, when the phone would not let the app start by itself. Opening the
 * settings starts it.
 */
fun askToResume(c: Context) {
    createChannels(c)
    post(c, RESUME_ID, notification(c, RUNNING)
        .setContentTitle("Alerts are paused")
        .setContentText("Tap to start watching for aircraft again")
        .setAutoCancel(true)
        .build())
}
