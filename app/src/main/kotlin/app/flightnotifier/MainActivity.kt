package app.flightnotifier

import android.Manifest
import android.annotation.SuppressLint
import android.app.TimePickerDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The settings screen: Home, the Airport, the on/off switch, running all day, Quiet hours, Wi-Fi only, Range,
 * Ceiling, Lead time, whether to get Alerts for Landings and Takeoffs, which details of each aircraft they show, and
 * the Data source. At the bottom, the diagnostic log can be shared.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Light status and navigation bar icons whatever the phone's own theme, as the screens are dark
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        setContent {
            FlightTheme { Surface(Modifier.fillMaxSize()) { SettingsScreen() } }
        }
    }
}

private fun prefs(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)

/**
 * The resident's Range, Ceiling, Lead time and kinds of Airport traffic, kept to their allowed values; the starting
 * values until set.
 */
fun savedSettings(c: Context) = prefs(c).run {
    AlertSettings(
        rangeKm = getFloat("rangeKm", Tuning.RANGE_KM.toFloat()).toDouble().coerceIn(Tuning.RANGES_KM),
        ceilingM = getFloat("ceilingM", Tuning.CEILING_M.toFloat()).toDouble().coerceIn(Tuning.CEILINGS_M),
        leadTimeMin = getInt("leadTimeMin", Tuning.LEAD_TIME_MIN).takeIf { it in Tuning.LEAD_TIMES_MIN }
            ?: Tuning.LEAD_TIME_MIN,
        kinds = Kind.entries.filter { getBoolean(it.name, true) }.toSet(),
    )
}

private fun saveSettings(c: Context, s: AlertSettings) = prefs(c).edit().run {
    putFloat("rangeKm", s.rangeKm.toFloat())
    putFloat("ceilingM", s.ceilingM.toFloat())
    putInt("leadTimeMin", s.leadTimeMin)
    for (kind in Kind.entries) putBoolean(kind.name, kind in s.kinds)
    apply()
}

/** What an Alert can tell about each aircraft, with its toggle's label. */
enum class Detail(val label: String) {
    Airline("Airline"), Route("Departure airport"), Type("Aircraft type"), FlightNumber("Flight number"),
    Altitude("Altitude"),
}

/** The details the resident wants in an Alert; all of them until set. */
fun savedDetails(c: Context) = prefs(c).run { Detail.entries.filter { getBoolean("show$it", true) }.toSet() }

private fun saveDetails(c: Context, details: Set<Detail>) = prefs(c).edit().run {
    for (detail in Detail.entries) putBoolean("show$detail", detail in details)
    apply()
}

/**
 * Whether Alerts are switched on; never without a valid Airport and Home, which a saved Airport no longer in the
 * bundled list would leave, nor without a Data source that can be used.
 */
fun isOn(c: Context) = prefs(c).getBoolean("on", false) && canWatch(c)

/** Whether Alerts can be switched on: a valid Airport and Home, and a Data source that can be used. */
private fun canWatch(c: Context) = savedPlaces(c)?.let { (airport, home) -> savedSource(c, airport, home) } != null

/** The saved Airport and Home, or null until both are valid. */
fun savedPlaces(c: Context): Pair<Airport, LatLon>? {
    val airport = savedAirport(c) ?: return null
    val home = savedHome(c) ?: return null
    return airport to home
}

/** Whether the resident chose Flightradar24 as the Data source; Free until then. */
fun isFr24(c: Context) = prefs(c).getBoolean("fr24", false)

/** The resident's Flightradar24 key, or null while none is entered. */
fun savedKey(c: Context) = prefs(c).getString("fr24Key", null)?.trim()?.ifEmpty { null }

/**
 * The chosen Data source for [airport] and [home], or null for Flightradar24 without a key or with an Airport that
 * has no code to ask it for.
 */
fun savedSource(c: Context, airport: Airport, home: LatLon): DataSource? = when {
    !isFr24(c) -> FreeData(airport.at)
    airport.codes.isEmpty() -> null
    else -> savedKey(c)?.let { Fr24Data(it, airport, home, Airports.all(c)) }
}

private fun savedAirport(c: Context) = Airports.find(c, prefs(c).getString("airport", null))

private fun savedHome(c: Context) = parseLatLon(prefs(c).getString("home", "")!!)

/** "51.1481, -0.1903", as the settings save Home and Google Maps copies a point. */
fun parseLatLon(s: String): LatLon? {
    val parts = s.split(',').map { it.trim().toDoubleOrNull() ?: return null }
    if (parts.size != 2) return null
    val (lat, lon) = parts
    return if (lat in -90.0..90.0 && lon in -180.0..180.0) LatLon(lat, lon) else null
}

/** As [parseLatLon] reads it, to about a metre. */
fun formatLatLon(p: LatLon) = "%.5f, %.5f".format(Locale.ROOT, p.lat, p.lon)

/** The resident's Quiet hours, or null while they are switched off. */
fun savedQuietHours(c: Context) = prefs(c).run {
    if (!getBoolean("quiet", false)) null
    else QuietHours(getInt("quietFrom", Tuning.QUIET_FROM_MIN), getInt("quietUntil", Tuning.QUIET_UNTIL_MIN))
}

/** Whether the resident chose "Wi-Fi only": no polling on mobile data. */
fun isWifiOnly(c: Context) = prefs(c).getBoolean("wifiOnly", false)

@Composable
private fun SettingsScreen() {
    val context = LocalContext.current
    val prefs = remember { prefs(context) }
    var airport by remember { mutableStateOf(savedAirport(context)) }
    var home by remember { mutableStateOf(savedHome(context)) }
    var mapRequest by remember { mutableStateOf<MapRequest?>(null) }
    // Saved back, so that Alerts left on with an Airport no longer in the list stay off once another is chosen
    var on by remember { mutableStateOf(isOn(context).also { prefs.edit().putBoolean("on", it).apply() }) }
    var settings by remember { mutableStateOf(savedSettings(context)) }
    var details by remember { mutableStateOf(savedDetails(context)) }
    var quiet by remember { mutableStateOf(savedQuietHours(context) != null) }
    var quietFrom by remember { mutableIntStateOf(prefs.getInt("quietFrom", Tuning.QUIET_FROM_MIN)) }
    var quietUntil by remember { mutableIntStateOf(prefs.getInt("quietUntil", Tuning.QUIET_UNTIL_MIN)) }
    var wifiOnly by remember { mutableStateOf(isWifiOnly(context)) }
    var fr24 by remember { mutableStateOf(isFr24(context)) }
    var key by remember { mutableStateOf(savedKey(context).orEmpty()) }
    var warnFr24 by remember { mutableStateOf(false) }  // asking before switching to Flightradar24
    var tab by rememberSaveable { mutableIntStateOf(0) }  // which of [Tabs] is shown
    val power = remember { context.getSystemService(Context.POWER_SERVICE) as PowerManager }
    var mayRun by remember { mutableStateOf(power.isIgnoringBatteryOptimizations(context.packageName)) }
    // Again on each return, which also catches a change made in the phone's own settings
    LifecycleResumeEffect(Unit) {
        mayRun = power.isIgnoringBatteryOptimizations(context.packageName)
        // Revives the service if the phone stopped it, or would not let it start by itself. Each return, not only
        // the first: a tap on "Alerts are paused" brings back a screen left open behind other apps
        if (on) startWatching(context)
        onPauseOrDispose {}
    }
    fun changeQuiet(enabled: Boolean, from: Int, until: Int) {
        quiet = enabled
        quietFrom = from
        quietUntil = until
        prefs.edit().putBoolean("quiet", enabled).putInt("quietFrom", from).putInt("quietUntil", until).apply()
        startWatching(context)  // starts now or at their end; a running service stops itself if they have begun
    }
    fun changeFr24(chosen: Boolean) {
        fr24 = chosen
        prefs.edit().putBoolean("fr24", chosen).apply()
    }
    fun changeKey(k: String) {
        key = k.trim()
        prefs.edit().putString("fr24Key", key).apply()
    }
    fun change(s: AlertSettings) {
        settings = s
        saveSettings(context, s)
    }
    val askToNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        startWatching(context)  // runs either way; without the permission its Alerts are not shown
    }
    fun setHome(at: LatLon) {
        if (on) return  // the service watches the Home it started with
        home = at
        prefs.edit().putString("home", formatLatLon(at)).apply()
    }
    mapRequest?.let { return MapPicker(it) { at -> at?.let(::setHome); mapRequest = null } }

    // Read again whenever what it depends on changes, as each change is saved; the card holding the switch would
    // otherwise not be redrawn by it
    val canTurnOn = remember(airport, home, fr24, key) { canWatch(context) }
    val small = MaterialTheme.typography.bodySmall
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    // The screen in three parts, which [SettingsLayout] arranges for the width: the title and status card, the tabs
    // with their settings, and the credits
    val status: @Composable ColumnScope.() -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(44.dp).background(Cream, RoundedCornerShape(14.dp)), Alignment.Center) {
                Plane(45f, 26.dp, Night)
            }
            Text("Flight Notifier", style = MaterialTheme.typography.headlineSmall)
        }
        Card {
            StatusLine(on, QuietHours(quietFrom, quietUntil).takeIf { quiet })
            HorizontalDivider()
            SwitchRow("Alerts", on, enabled = on || canTurnOn, big = true) {
                on = it
                prefs.edit().putBoolean("on", it).apply()
                when {
                    !it -> context.stopService(Intent(context, WatchService::class.java))
                    Build.VERSION.SDK_INT >= 33 -> askToNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else -> startWatching(context)
                }
            }
            if (on) Text("Turn Alerts off to change the Airport, Home or Data source.", style = small, color = muted)
            if (!mayRun) {
                SettingLabel("Running all day", "To warn you all day, the app has to keep working while the screen is" +
                    " off. To save battery, Android may stop it unless you let it run in the background.")
                OutlinedButton(onClick = { askToRunInBackground(context) }) { Text("Let it run in the background") }
            }
        }
    }
    val tabbed: @Composable ColumnScope.() -> Unit = {
        Segmented(Tabs, Tabs[tab], { it }, role = Role.Tab, background = Navy) { tab = Tabs.indexOf(it) }

        if (tab == 0) {
        Section("Where") {
            AirportChooser(airport, home, farKm = farAirportKm(settings), enabled = !on) {
                airport = it
                prefs.edit().putString("airport", it.id).apply()
            }
            HorizontalDivider()
            HomeChooser(home, airport, enabled = !on, onSet = ::setHome, onMap = { mapRequest = it })
        }

        Section("When to warn") {
            SettingLabel("Lead time", "How long before an aircraft passes Home the Alert comes.")
            Segmented(Tuning.LEAD_TIMES_MIN, settings.leadTimeMin,
                { if (it == Tuning.LEAD_TIMES_MIN.last()) "Up to $it min" else "$it min" }) {
                change(settings.copy(leadTimeMin = it))
            }
            SettingLabel("Range: ${"%.1f".format(settings.rangeKm)} km", "How close to Home an aircraft's path must come.")
            StepSlider(settings.rangeKm, Tuning.RANGES_KM, Tuning.RANGE_STEP_KM) { change(settings.copy(rangeKm = it)) }
            SettingLabel("Ceiling: ${"%,d".format(settings.ceilingM.roundToInt())} m",
                "Aircraft higher than this above the Airport, over Home, are ignored.")
            StepSlider(settings.ceilingM, Tuning.CEILINGS_M, Tuning.CEILING_STEP_M) { change(settings.copy(ceilingM = it)) }
        }

        Section("Landings and Takeoffs", "Takeoff Alerts come at short notice, about a minute ahead or less," +
            " whatever the Lead time: nothing tells in advance when an aircraft will take off, and it reaches Home" +
            " soon after.") {
            for (kind in Kind.entries) SwitchRow("${kind}s", kind in settings.kinds, plane = degrees(kind)) {
                change(settings.copy(kinds = if (it) settings.kinds + kind else settings.kinds - kind))
            }
        }

        Section("Details in the Alert", (if (fr24) "Airline and departure airport come from Flightradar24."
            else "Airline and departure airport come from a community table and are left out when it does not know" +
                " them or may be wrong.") + " For a Takeoff, the destination is shown instead of the departure airport.") {
            for (detail in Detail.entries) SwitchRow(detail.label, detail in details) {
                details = if (it) details + detail else details - detail
                saveDetails(context, details)
            }
        }
        } else {
        Section("Quiet hours", "Each day between these times the app stops completely: no Alerts, and no data" +
            " or battery used. It starts again by itself when they end.") {
            SwitchRow("Quiet hours", quiet) { changeQuiet(it, quietFrom, quietUntil) }
            if (quiet) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { pickTime(context, quietFrom) { changeQuiet(true, it, quietUntil) } }) {
                        Text("From ${clock(context, quietFrom)}")
                    }
                    OutlinedButton(onClick = { pickTime(context, quietUntil) { changeQuiet(true, quietFrom, it) } }) {
                        Text("Until ${clock(context, quietUntil)}")
                    }
                }
            }
        }

        Section("Mobile data", "With Wi-Fi only on, the app uses no mobile data, so it gives no Alerts while" +
            " the phone is away from Wi-Fi.") {
            SwitchRow("Wi-Fi only", wifiOnly) {
                wifiOnly = it
                prefs.edit().putBoolean("wifiOnly", it).apply()
            }
        }

        Section("Data source", "Free data costs nothing. Flightradar24 gives accurate departure airports, but it" +
            " is a paid plan on your own Flightradar24 account. To save credits it is asked only every" +
            " ${Tuning.FR24_POLL_S / 60} minutes, so its Alerts come at most about" +
            " ${(Tuning.STRAIGHT_LINE_S / 60).roundToInt()} minutes ahead, whatever the Lead time, their times are" +
            " rougher, and a Takeoff may pass Home before it is seen.") {
            SwitchRow("Flightradar24", fr24, enabled = !on) { if (it) warnFr24 = true else changeFr24(false) }
            if (fr24) {
                OutlinedTextField(
                    value = key,
                    onValueChange = ::changeKey,
                    label = { Text("Your Flightradar24 API key") },
                    trailingIcon = { if (key.isNotEmpty() && !on) TextButton(onClick = { changeKey("") }) { Text("Remove") } },
                    enabled = !on,
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (airport?.codes?.isEmpty() == true) Text("Flightradar24 cannot be used with this Airport: it has no" +
                    " ICAO or IATA code to ask for.", color = MaterialTheme.colorScheme.error, style = small)
                else if (key.isEmpty()) Text("Enter your key to switch Alerts on. Flightradar24 shows it on your" +
                    " account's API page.", style = small, color = muted)
            }
        }
        }
    }
    if (warnFr24) AlertDialog(
        onDismissRequest = { warnFr24 = false },
        title = { Text("Flightradar24 is a paid plan") },
        text = { Text("It is billed to your own Flightradar24 subscription, not paid for by this app, and needs" +
            " your own key from it. Each check uses credits for every aircraft it finds: near a busy airport" +
            " such as London Gatwick, about 5,000 to 15,000 credits a day while Alerts are on. If Flightradar24" +
            " stops answering, the app does not switch back to Free data by itself.") },
        confirmButton = {
            TextButton(onClick = {
                warnFr24 = false
                changeFr24(true)
            }) { Text("Switch to Flightradar24") }
        },
        dismissButton = { TextButton(onClick = { warnFr24 = false }) { Text("Stay on Free") } },
    )
    val credits: @Composable ColumnScope.() -> Unit = {
        Column(Modifier.padding(horizontal = 4.dp)) {
            Text((if (fr24) "Aircraft data from Flightradar24." else "Aircraft data from adsb.lol, licensed under" +
                " ODbL 1.0. Airlines and routes from adsbdb.com.") + " Airports from OurAirports, public domain." +
                " IBM Plex fonts under the SIL Open Font License.", style = small, color = muted)
            // Out of the resident's way: a tuning tool for whoever set the app up. No side padding, so that its label
            // lines up with the text
            TextButton(onClick = { shareLog(context) }, contentPadding = PaddingValues(vertical = 8.dp)) {
                Text("Share the diagnostic log")
            }
            Text("For whoever set up the app: when Alerts said aircraft would pass Home, and when they did, to tune" +
                " the timing.", style = small, color = muted)
        }
    }
    SettingsLayout(status, tabbed, credits)
}

/**
 * The settings screen's parts, arranged for the width. A phone: one column, as on the design canvas. A tablet held
 * upright: the same column, kept to a readable width in the middle. A wide screen, such as a tablet held sideways:
 * [status] and [credits] in a pane beside [tabbed], each scrolling by itself, so the status card stays in view.
 */
@Composable
private fun SettingsLayout(
    status: @Composable ColumnScope.() -> Unit,
    tabbed: @Composable ColumnScope.() -> Unit,
    credits: @Composable ColumnScope.() -> Unit,
) = BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
    if (maxWidth < 840.dp) Pane(Modifier.fillMaxWidth()) { status(); tabbed(); credits() }
    else Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.Center) {
        Pane(Modifier.width(400.dp)) { status(); credits() }
        Pane(Modifier.weight(1f, fill = false)) { tabbed() }
    }
}

/** A scrolling column of the settings screen, at most [PaneWidth] wide, in the middle of the space it is given. */
@Composable
private fun Pane(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxHeight().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    Column(Modifier.widthIn(max = PaneWidth), verticalArrangement = Arrangement.spacedBy(20.dp), content = content)
}

/** Wide enough for every card on the design canvas; any wider and lines of text grow hard to follow. */
private val PaneWidth = 640.dp

/** The settings screen's tabs, below the status card. */
private val Tabs = listOf("Alerts", "Data & Quiet hours")

/**
 * A row of [options] with one [chosen], as the design canvas draws Lead time. [role]: what each option is to TalkBack.
 */
@Composable
private fun <T> Segmented(
    options: List<T>, chosen: T, label: (T) -> String, role: Role = Role.RadioButton, background: Color = Night,
    onChoose: (T) -> Unit,
) = Row(
    Modifier.fillMaxWidth().background(background, RoundedCornerShape(14.dp)).padding(4.dp).selectableGroup(),
    horizontalArrangement = Arrangement.spacedBy(4.dp),
) {
    for (option in options) {
        val selected = option == chosen
        Box(
            Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(10.dp))
                .background(if (selected) Cream else Color.Transparent)
                .selectable(selected = selected, onClick = { onChoose(option) }, role = role),
            Alignment.Center,
        ) {
            Text(label(option), color = if (selected) Night else Cream,
                fontWeight = if (selected) FontWeight.SemiBold else null, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/**
 * How long ago data came, [ms] before now, in steps a glance can take in: just now, then 1, 5, 10, 20 and 30
 * minutes, then hours. Not a count of seconds.
 */
fun receivedAgo(ms: Long): String {
    val min = ms / 60_000
    return when {
        min < 1 -> "just now"
        min < 60 -> "${listOf(1, 5, 10, 20, 30).last { it <= min }} min ago"
        min < 120 -> "1 hour ago"
        else -> "${min / 60} hours ago"
    }
}

/** A group of settings on a card, as on the design canvas. */
@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, CardShape)
        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CardShape).padding(18.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
    content = content,
)

private val CardShape = RoundedCornerShape(20.dp)

/** A [Card] under a small heading, with an [explanation] below it if given. */
@Composable
private fun Section(title: String, explanation: String? = null, content: @Composable ColumnScope.() -> Unit) = Column(
    verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Text(title.uppercase(), Modifier.padding(horizontal = 4.dp).semantics { heading() },
        style = MaterialTheme.typography.labelMedium, color = muted)
    Card(content)
    explanation?.let { Text(it, Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall, color = muted) }
}

/**
 * Whether the app is watching for aircraft, and if not why, with when data last came, so that silence never has to
 * mean "broken". Kept current while shown. [quiet]: the Quiet hours, while switched on.
 */
@Composable
private fun StatusLine(on: Boolean, quiet: QuietHours?) {
    val context = LocalContext.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            now = System.currentTimeMillis()
        }
    }
    val time = now  // read whatever is shown, so that each tick redraws the line with the background runner's latest
    val problem = Watching.problem
    val received = Watching.lastData.let {
        if (it == 0L) "No data yet."
        else "Data received ${receivedAgo(time - it)}."
    }
    val blocked = on && !canShowAlerts(context)  // read each tick, so it clears on return from the phone's settings
    // A headline and what follows it; wrong: in the error colour, as something stops the Alerts
    val (head, rest, wrong) = when {
        !on -> Triple("Alerts are off.", null, false)
        blocked -> Triple("Notifications are off for Flight Notifier, so its Alerts cannot be shown.", null, true)
        quiet?.endIfIn(Calendar.getInstance()) != null ->
            Triple("Quiet now.", "Alerts start again at ${clock(context, quiet.until)}.", false)
        problem != null -> Triple("${problem.title}.", "${problem.text} $received", true)
        else -> Triple("Watching for aircraft.", received, false)
    }
    val color = if (wrong) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(
            Modifier.size(48.dp).then(if (on) Modifier.background(Steel, CircleShape)
                else Modifier.border(1.dp, Steel, CircleShape)),
            Alignment.Center,
        ) { Plane(if (on) 135f else 0f, 24.dp, if (on) color else MaterialTheme.colorScheme.onSurfaceVariant) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(head, color = color, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
            rest?.let { Text(it, color = if (wrong) color else MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
    // Asking again shows nothing once the resident has refused twice; the phone's settings always work
    if (blocked) OutlinedButton(onClick = { openNotificationSettings(context) }) { Text("Allow notifications") }
}

/**
 * Opens the phone's notification settings for the app, or the app's settings page before Android 8 or on a phone that
 * has no such page.
 */
private fun openNotificationSettings(c: Context) {
    val app = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + c.packageName))
    if (Build.VERSION.SDK_INT < 26) return c.startActivity(app)
    try {
        c.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName))
    } catch (e: ActivityNotFoundException) {
        c.startActivity(app)
    }
}

/** A switch with its label, the whole row tappable; with a [plane] turned that many degrees before it, if given. */
@Composable
private fun SwitchRow(
    label: String, checked: Boolean, enabled: Boolean = true, plane: Float? = null, big: Boolean = false,
    onChange: (Boolean) -> Unit,
) = Row(
    Modifier.fillMaxWidth().toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(14.dp),
) {
    plane?.let { Plane(it) }
    Text(label, Modifier.weight(1f), style = if (big) MaterialTheme.typography.titleMedium
        else MaterialTheme.typography.bodyLarge)
    Switch(checked = checked, onCheckedChange = null, enabled = enabled)
}

@Composable
private fun SettingLabel(title: String, explanation: String) = Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(title, style = MaterialTheme.typography.titleMedium)
    Text(explanation, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/**
 * Opens Android's "Let app always run in background?" dialog, or the app's settings page on a phone that has no such
 * dialog.
 */
@SuppressLint("BatteryLife")  // the Play Store's rule against asking directly does not apply: the app is not there
private fun askToRunInBackground(c: Context) {
    val app = Uri.parse("package:" + c.packageName)
    try {
        c.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, app))
    } catch (e: ActivityNotFoundException) {
        c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app))
    }
}

/** Asks for a time of day with the phone's own clock dialog; [onPick] gets it as minutes after midnight. */
private fun pickTime(c: Context, minutes: Int, onPick: (Int) -> Unit) = TimePickerDialog(
    c, { _, hour, minute -> onPick(hour * 60 + minute) }, minutes / 60, minutes % 60, DateFormat.is24HourFormat(c),
).show()

/** A time of day, given as minutes after midnight, as the phone shows times. */
private fun clock(c: Context, minutes: Int): String = DateFormat.getTimeFormat(c).format(Calendar.getInstance().apply {
    set(Calendar.HOUR_OF_DAY, minutes / 60)
    set(Calendar.MINUTE, minutes % 60)
}.time)

/** A slider over [range] that moves in whole [step]s. */
@Composable
private fun StepSlider(
    value: Double, range: ClosedFloatingPointRange<Double>, step: Double, onChange: (Double) -> Unit,
) = Slider(
    colors = SliderDefaults.colors(activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent),
    value = value.toFloat(),
    onValueChange = { onChange((it / step).roundToInt() * step) },
    valueRange = range.start.toFloat()..range.endInclusive.toFloat(),
    steps = ((range.endInclusive - range.start) / step).roundToInt() - 1,
)

/**
 * The chosen Airport, with a warning when it is more than [farKm] from [home], too far to give Alerts, and a search by
 * name, city or code. An empty search, or no Airport chosen yet, suggests the airports nearest [home]; before Home is
 * set, nearest the phone, once the resident asks for that. The phone's location is kept only on this screen: it never
 * sets Home or is saved. Only while [enabled].
 */
@Composable
private fun AirportChooser(
    chosen: Airport?, home: LatLon?, farKm: Double, enabled: Boolean, onChoose: (Airport) -> Unit,
) = Column(
    verticalArrangement = Arrangement.spacedBy(4.dp),
) {
    val context = LocalContext.current
    val airports = remember { Airports.all(context) }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var here by remember { mutableStateOf<LatLon?>(null) }  // where the phone is, once found
    var nearYou by remember { mutableStateOf(false) }  // the resident asked for airports near the phone
    var message by remember { mutableStateOf<String?>(null) }
    val focus = LocalFocusManager.current
    val small = MaterialTheme.typography.bodySmall
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val suggestions = AirportSuggestions(airports, home, here)
    // Any fix will do, however rough or old: a few kilometres do not change which airports are nearest
    val askLocation = rememberAskLocation("search by name, city or code", { message = it }) { found, _ ->
        here = LatLon(found.latitude, found.longitude)
        message = null
    }

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Plane(90f)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Airport", style = small, color = muted)
            Text(chosen?.name ?: "Not chosen yet", style = MaterialTheme.typography.titleMedium)
            chosen?.let { Text(suggestions.place(it), style = small, color = muted) }
        }
        chosen?.codes?.firstOrNull()?.let { Code(it, Steel) }
    }
    if (chosen != null && home != null && km(chosen.at, home) > farKm) Text("Too far from Home for this Ceiling and" +
        " Range: aircraft from this Airport are too high by the time they reach Home, so it will hardly ever give" +
        " Alerts.", color = MaterialTheme.colorScheme.error, style = small)
    OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        label = { Text("Search airports") },
        placeholder = { Text("Name, city or code, e.g. Gatwick or LGW") },
        enabled = enabled,
        singleLine = true,
        modifier = Modifier.fillMaxWidth().onFocusChanged { searching = it.isFocused },
    )
    if (enabled && home == null && query.isBlank()) {
        OutlinedButton(onClick = {
            nearYou = true
            here = null  // so that a failed second try does not leave the first one's airports
            focus.clearFocus()
            askLocation()
        }) { Text("Use my location") }
        // There from the tap, so that TalkBack reads each message aloud as it changes
        if (nearYou) Text(message.orEmpty(), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = small,
            color = muted)
    }
    if (!enabled) return@Column
    val list = suggestions.list(query, searching, chosen, nearYou) ?: return@Column
    // The keyboard covers what is below the search box, so the first result is scrolled up into view while typing
    val firstResult = remember { BringIntoViewRequester() }
    LaunchedEffect(list.rows.firstOrNull()?.first) { if (query.isNotBlank()) firstResult.bringIntoView() }
    list.noMatch?.let { Text(it, style = small, color = muted) }
    list.heading?.let { Text(it, Modifier.padding(top = 8.dp).semantics { heading() },
        style = MaterialTheme.typography.labelMedium, color = muted) }
    for ((a, place) in list.rows) Row(
        (if (a == list.rows[0].first) Modifier.bringIntoViewRequester(firstResult) else Modifier)
            .fillMaxWidth().heightIn(min = 56.dp).clickable {
            onChoose(a)
            query = ""
            focus.clearFocus()
        }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(36.dp).background(Steel, RoundedCornerShape(10.dp)), Alignment.Center) { Plane(45f, 18.dp) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(a.name)
            Text(place, style = small, color = muted)
        }
        a.codes.firstOrNull()?.let { Code(it, null) }
    }
}

/** An airport code in the departures-board face, on a badge of [fill] if given. */
@Composable
private fun Code(code: String, fill: Color?) = Text(
    code,
    (if (fill != null) Modifier.background(fill, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 4.dp)
        else Modifier),
    fontFamily = PlexMono,
    style = MaterialTheme.typography.bodyMedium,
    color = if (fill != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
)
