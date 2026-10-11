package app.flightnotifier

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.ContextCompat
import java.util.Calendar

/**
 * Starts the background runner again by itself: after the phone restarts, after the app is updated, and when Quiet
 * hours end.
 */
class Starter : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) = startWatching(c)
}

/**
 * Starts the background runner if Alerts are on, unless it is Quiet hours: then it starts when they end. Every start
 * goes through here.
 */
fun startWatching(c: Context) {
    if (!isOn(c)) return
    val quietUntil = savedQuietHours(c)?.endIfIn(Calendar.getInstance())
    if (quietUntil != null) return startAt(c, quietUntil)
    try {
        ContextCompat.startForegroundService(c, Intent(c, WatchService::class.java))
    } catch (e: IllegalStateException) {
        // From Android 12 the phone refuses a start in the background unless something allows it: the phone
        // restarting, an exact alarm, or the resident letting the app ignore battery optimisation. A tap on this
        // notification starts it instead
        askToResume(c)
    }
}

/**
 * Starts the background runner at [time], epoch ms, even if the phone is dozing. The alarm is exact: an inexact one
 * may come up to an hour late, and an exact one also lets the app start in the background by itself. The manifest's
 * USE_EXACT_ALARM is granted at install; on Android 12 the resident can withdraw exact alarms, and then an inexact
 * alarm is the best left.
 */
fun startAt(c: Context, time: Long) {
    val alarms = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    val start = PendingIntent.getBroadcast(c, 0, Intent(c, Starter::class.java), PendingIntent.FLAG_IMMUTABLE)
    if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) {
        alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, start)
    } else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, start)
}

/** Quiet hours, from and until, as minutes after midnight. */
class QuietHours(val from: Int, val until: Int) {
    /** When the Quiet hours that [now] is in end, epoch ms, or null if [now] is outside them. */
    fun endIfIn(now: Calendar): Long? {
        val minute = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val inside = if (from <= until) minute in from until until else minute >= from || minute < until
        if (!inside) return null
        return (now.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, until / 60)
            set(Calendar.MINUTE, until % 60)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (minute >= until) add(Calendar.DAY_OF_MONTH, 1)  // they end tomorrow
        }.timeInMillis
    }
}
