package app.flightnotifier

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// The Midnight palette (colorhunt.co/palette/0107360d1c4222396ffcf1d0), as on the design canvas. Dark only
val Night = Color(0xFF010736)  // the ground
val Navy = Color(0xFF0D1C42)   // cards
val Steel = Color(0xFF22396F)  // borders, tracks, icon tiles
val Cream = Color(0xFFFCF1D0)  // text and whatever is on
private val Muted = Color(0xFFBDB8A3)  // secondary text: 7:1 on Navy
private val Coral = Color(0xFFFFB59A)  // what stops the Alerts: told from Cream by hue and lightness

private val colors = darkColorScheme(
    primary = Cream, onPrimary = Night, primaryContainer = Steel, onPrimaryContainer = Cream,
    secondary = Cream, onSecondary = Night, secondaryContainer = Steel, onSecondaryContainer = Cream,
    tertiary = Cream, onTertiary = Night,
    background = Night, onBackground = Cream, surface = Night, onSurface = Cream,
    surfaceVariant = Navy, onSurfaceVariant = Muted,
    surfaceContainerLowest = Night, surfaceContainerLow = Navy, surfaceContainer = Navy,
    surfaceContainerHigh = Navy, surfaceContainerHighest = Night,  // the last: a Switch's track when off
    outline = Muted, outlineVariant = Steel,
    error = Coral, onError = Night,
)

private val Plex = FontFamily(
    Font(R.font.plex_sans_regular, FontWeight.Normal),
    Font(R.font.plex_sans_medium, FontWeight.Medium),
    Font(R.font.plex_sans_semibold, FontWeight.SemiBold),
)

/** For what reads like a departures board: coordinates and airport codes. */
val PlexMono = FontFamily(Font(R.font.plex_mono_regular, FontWeight.Normal), Font(R.font.plex_mono_medium, FontWeight.Medium))

private val type = Typography().run {
    fun TextStyle.plex() = copy(fontFamily = Plex)
    Typography(
        displayLarge.plex(), displayMedium.plex(), displaySmall.plex(),
        headlineLarge.plex(), headlineMedium.plex(), headlineSmall.plex().copy(fontWeight = FontWeight.SemiBold),
        titleLarge.plex(), titleMedium.plex(), titleSmall.plex(),
        bodyLarge.plex(), bodyMedium.plex(), bodySmall.plex().copy(fontSize = 13.sp, lineHeight = 18.sp),
        labelLarge.plex(), labelMedium.plex().copy(fontSize = 13.sp, letterSpacing = 1.sp), labelSmall.plex(),
    )
}

@Composable
fun FlightTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = colors, typography = type, content = content)

/** The app's plane (Material Icons "flight"), turned [degrees] clockwise from pointing up: 45 climbs, 135 descends. */
@Composable
fun Plane(degrees: Float, size: Dp = 22.dp, tint: Color = LocalContentColor.current) =
    Icon(painterResource(R.drawable.ic_plane), null, Modifier.size(size).rotate(degrees), tint)

/** As a [kind] flies past Home. */
fun degrees(kind: Kind) = if (kind == Kind.Landing) 135f else 45f
