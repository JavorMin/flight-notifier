package app.flightnotifier

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Locale
import kotlin.math.roundToInt

/** A place to show on the map for the resident to confirm or adjust, with what to tell them about it. */
class MapRequest(val at: LatLon?, val zoom: Int, val note: String)

/**
 * Home, set one of three ways: the phone's current location, an address, or a point on the map. Location access is
 * asked for only when the resident taps the location button, and only while the app is in use. An address, or a
 * location the phone knows only roughly, opens the map at that place so the resident sees it before confirming.
 */
@Composable
fun HomeChooser(home: LatLon?, airport: Airport?, enabled: Boolean, onSet: (LatLon) -> Unit, onMap: (MapRequest) -> Unit) =
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        var address by remember { mutableStateOf("") }
        var message by remember { mutableStateOf<String?>(null) }
        val small = MaterialTheme.typography.bodySmall

        // The last location the phone knew, however old, still opens the map
        val askLocation = rememberAskLocation("set Home by address or on the map", { message = it }) { found, fresh ->
            message = if (fresh && found.hasAccuracy() && found.accuracy <= Tuning.HOME_ACCURACY_M) {
                onSet(LatLon(found.latitude, found.longitude))
                "Home is set to where the phone is now."
            } else {
                val within = if (fresh && found.hasAccuracy())
                    " (to within about %,d m)".format(found.accuracy.roundToInt()) else ""
                val where = if (fresh) "The phone knows only roughly where it is$within."
                    else "This is where the phone last knew it was."
                onMap(MapRequest(LatLon(found.latitude, found.longitude), 13,
                    "$where Move the map so that the pin is on your Home."))
                null
            }
        }
        fun lookUpAddress() {
            val text = address.trim()
            if (text.isEmpty()) return
            // Coordinates, as Google Maps copies a point, need no lookup
            parseLatLon(text)?.let { return onMap(MapRequest(it, 16, "Check that the pin is on your Home.")) }
            if (!Geocoder.isPresent()) {
                message = "This phone cannot look up addresses. Set Home with your location or on the map."
                return
            }
            message = "Looking up the address…"
            scope.launch {
                val found = try {
                    withContext(Dispatchers.IO) {
                        // The listener form needs Android 13; this one blocks, so it runs away from the screen
                        @Suppress("DEPRECATION") Geocoder(context, Locale.ENGLISH).getFromLocationName(text, 1)
                    }?.firstOrNull()
                } catch (e: IOException) {  // no connection, or the phone's lookup service failed
                    message = "Could not look up the address. Check the internet connection, or pick Home on the map."
                    return@launch
                }
                if (found == null) {
                    message = "No place found for that address. Add the town, or pick Home on the map."
                    return@launch
                }
                message = null
                onMap(MapRequest(LatLon(found.latitude, found.longitude), 16,
                    "This is where the address is. Move the map if the pin is not on your Home."))
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(painterResource(R.drawable.ic_home), null, Modifier.size(22.dp))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Home", style = small, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (home == null) Text("Not set yet", style = MaterialTheme.typography.titleMedium)
                else Text(formatLatLon(home), fontFamily = PlexMono)
            }
        }
        if (!enabled) return@Column
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = askLocation) { Text("Use my location") }
            OutlinedButton(onClick = {
                onMap(if (home != null) MapRequest(home, 15, "Move the map so that the pin is on your Home.")
                    else MapRequest(airport?.at, if (airport != null) 11 else 2, "Find your Home and move the map so" +
                        " that the pin is on it."))
            }) { Text("Pick on the map") }
        }
        OutlinedTextField(
            value = address,
            onValueChange = { address = it },
            label = { Text("Address or postcode") },
            trailingIcon = { TextButton(onClick = ::lookUpAddress) { Text("Find") } },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { lookUpAddress() }),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        message?.let { Text(it, style = small, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }

/**
 * The phone's location, for the "Use my location" buttons. The returned function asks for location access, only while
 * the app is in use, then for the location; asking again, or leaving the screen, stops the previous ask, so that GPS is
 * not left on and a late answer cannot overtake. [say] gets each message to show; those that fail end with [otherwise],
 * what the resident can do instead. [found] gets the new location, or else the last one the phone knew (not [fresh]):
 * with approximate access Android renews the location only every 10 minutes, so a fresh one rarely comes, and indoors
 * GPS may not answer either.
 */
@Composable
fun rememberAskLocation(
    otherwise: String, say: (String?) -> Unit, found: (Location, fresh: Boolean) -> Unit,
): () -> Unit {
    val context = LocalContext.current
    var stopLocating by remember { mutableStateOf({}) }
    DisposableEffect(Unit) { onDispose { stopLocating() } }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (it.values.none { granted -> granted }) {
            say("Without location access, $otherwise.")
            return@rememberLauncherForActivityResult
        }
        val stop = findLocation(context) { new ->
            val known = new ?: lastLocation(context)
            if (known == null) say("Could not find your location. Try again, or $otherwise.")
            else found(known, new != null)
        }
        if (stop == null) say("Location is off on this phone. Turn it on, or $otherwise.")
        else {
            stopLocating = stop
            say("Finding your location…")
        }
    }
    return {
        stopLocating()
        ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }
}

/**
 * Asks every location source the resident allowed for the phone's current location at once, and hands the first
 * answer to [found] on the main thread, or null if none came within 30 s. Asking only one would miss: the phone's
 * "fused" source does not use GPS for such a request, and phones without Google's services may have no other but
 * GPS. Returns what stops asking, or null if location is switched off. Needs location access.
 */
@SuppressLint("MissingPermission")
private fun findLocation(c: Context, found: (Location?) -> Unit): (() -> Unit)? {
    val manager = c.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    val providers = manager.getProviders(true) - LocationManager.PASSIVE_PROVIDER
    if (providers.isEmpty()) return null
    val signals = providers.map { CancellationSignal() }
    val stop = { signals.forEach { it.cancel() } }
    var waiting = providers.size
    for ((provider, signal) in providers.zip(signals)) LocationManagerCompat.getCurrentLocation(manager, provider,
        signal, ContextCompat.getMainExecutor(c)) {
        waiting--
        if (it != null || waiting == 0) {
            stop()  // the others are not needed, and would keep GPS on
            found(it)
        }
    }
    return stop
}

/** The newest location the phone knows from the sources the resident allowed, however old, or null. */
@SuppressLint("MissingPermission")
private fun lastLocation(c: Context): Location? {
    val manager = c.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    return manager.getProviders(true).mapNotNull { manager.getLastKnownLocation(it) }
        .maxByOrNull { it.elapsedRealtimeNanos }
}

/**
 * The map for placing Home, filling the screen: OpenStreetMap's tiles in a WebView (`assets/map.html`), with a pin in
 * the middle. [onDone] gets the pin's place, or null when the resident goes back.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MapPicker(request: MapRequest, onDone: (LatLon?) -> Unit) = Column(Modifier.fillMaxSize().safeDrawingPadding()) {
    var map by remember { mutableStateOf<WebView?>(null) }
    BackHandler { onDone(null) }
    AndroidView(
        factory = { c ->
            WebView(c).apply {
                // Otherwise the page is laid out with no height, and the map is empty
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                settings.javaScriptEnabled = true
                // OpenStreetMap's tile usage policy asks each app to name itself, and not to pass as a browser
                settings.userAgentString = USER_AGENT
                val at = request.at ?: LatLon(30.0, 0.0)
                loadUrl("file:///android_asset/map.html#${at.lat},${at.lon},${request.zoom}")
                map = this
            }
        },
        onRelease = WebView::destroy,
        modifier = Modifier.weight(1f).fillMaxWidth(),
    )
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(request.note)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { onDone(null) }) { Text("Cancel") }
            Button(onClick = { map?.evaluateJavascript("pin()") { parseLatLon(it.trim('"'))?.let(onDone) } }) {
                Text("Set Home here")
            }
        }
    }
}
