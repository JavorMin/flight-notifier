<p align="center">
  <img src="docs/images/hero.png" alt="Flight Notifier: an Android app that warns you minutes before an aircraft passes over your home" width="100%">
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-6.0%2B-FCF1D0?style=for-the-badge&logo=android&logoColor=FCF1D0&labelColor=010736" alt="Android 6.0+">
  <img src="https://img.shields.io/badge/Kotlin-Compose-FCF1D0?style=for-the-badge&logo=kotlin&logoColor=FCF1D0&labelColor=010736" alt="Kotlin and Jetpack Compose">
  <img src="https://img.shields.io/badge/data-adsb.lol-FCF1D0?style=for-the-badge&labelColor=010736" alt="Data from adsb.lol">
  <img src="https://img.shields.io/badge/API%20key-not%20needed-FCF1D0?style=for-the-badge&labelColor=010736" alt="No API key needed">
  <img src="https://img.shields.io/badge/status-field%20testing-FCF1D0?style=for-the-badge&labelColor=010736" alt="Status: field testing">
</p>

<p align="center">
  <b>Live aircraft positions → a prediction of when each one passes your house → one notification, minutes ahead.</b>
</p>

<p align="center">
  <a href="https://github.com/JavorMin/flight-notifier/releases/latest/download/FlightNotifier.apk"><img src="https://img.shields.io/badge/Download%20APK-v0.2-FCF1D0?style=for-the-badge&logo=android&logoColor=010736&labelColor=FCF1D0&color=22396F" alt="Download the APK" height="40"></a>
</p>

<p align="center">
  <a href="#-download-and-install">Install</a> ·
  <a href="#-screenshots">Screenshots</a> ·
  <a href="#-features">Features</a> ·
  <a href="#-how-it-works">How it works</a> ·
  <a href="#-accuracy">Accuracy</a> ·
  <a href="#-credits">Credits</a>
</p>

---

Living under a flight path means a loud aircraft every few minutes, with no warning. **Flight Notifier** watches the traffic of one airport and tells you, a chosen time ahead, when an aircraft landing or taking off will pass over your home: enough time to finish a sentence, close a window or pause the call.

You pick an **Airport**, set your **Home**, and choose a **Lead time** of 5, 10 or up to 15 minutes. That's it. The app runs in the background and puts one quiet, updating notification on your lock screen whenever a **Pass** is coming.

## 📱 Screenshots

Taken on Android 16 emulators. The lock screen and the Alert are live London Gatwick traffic: a real easyJet Landing from Budapest.

### On a phone

The settings sit on two tabs under the status card: **Alerts** for where and when to warn, **Data & Quiet hours** for when the app rests and where its data comes from.

<table>
  <tr>
    <td align="center" width="25%"><img src="docs/images/lock-screen.png" alt="Alert on the lock screen" width="200"></td>
    <td align="center" width="25%"><img src="docs/images/alert.png" alt="The Alert expanded in the notification shade" width="200"></td>
    <td align="center" width="25%"><img src="docs/images/status.png" alt="Settings: status card, the two tabs, Airport and Home" width="200"></td>
    <td align="center" width="25%"><img src="docs/images/when-to-warn.png" alt="Settings: Lead time, Range and Ceiling" width="200"></td>
  </tr>
  <tr>
    <td align="center"><b>On the lock screen</b><br><sub>No unlocking, with a live countdown</sub></td>
    <td align="center"><b>The Alert</b><br><sub>Airline · origin · type · flight · altitude</sub></td>
    <td align="center"><b>Status at a glance</b><br><sub>Running, last data, or what's wrong</sub></td>
    <td align="center"><b>When to warn</b><br><sub>Lead time, Range and Ceiling</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/images/details.png" alt="Alerts tab: Landings and Takeoffs, and the details shown in the Alert" width="200"></td>
    <td align="center"><img src="docs/images/data-tab.png" alt="Data and Quiet hours tab: Quiet hours and Wi-Fi only" width="200"></td>
    <td align="center"><img src="docs/images/airport-search.png" alt="Searching the bundled airport list" width="200"></td>
    <td align="center"><img src="docs/images/map-picker.png" alt="Picking Home on an OpenStreetMap map" width="200"></td>
  </tr>
  <tr>
    <td align="center"><b>Your choice of details</b><br><sub>Landings, Takeoffs and what each Alert shows</sub></td>
    <td align="center"><b>Data & Quiet hours</b><br><sub>Quiet hours, Wi-Fi only and the Data source</sub></td>
    <td align="center"><b>6,146 airports</b><br><sub>Search by name, city or code, or list those nearest you</sub></td>
    <td align="center"><b>Home three ways</b><br><sub>GPS, address, or a pin on the map</sub></td>
  </tr>
</table>

### On a tablet

The same cards, tabs and colours, arranged for the bigger screen. Held sideways, the status card sits in its own pane beside the settings and stays in view while you scroll; held upright, the phone's single column is centred at a readable width.

<table>
  <tr>
    <td align="center" width="40%"><img src="docs/images/tablet-landscape.png" alt="Tablet held sideways: the status card beside the Alerts tab" width="340"></td>
    <td align="center" width="40%"><img src="docs/images/tablet-landscape-data.png" alt="Tablet held sideways: the Data and Quiet hours tab" width="340"></td>
    <td align="center" width="20%"><img src="docs/images/tablet-portrait.png" alt="Tablet held upright: one centred column" width="133"></td>
  </tr>
  <tr>
    <td align="center"><b>Held sideways</b><br><sub>Status card beside the settings</sub></td>
    <td align="center"><b>Each pane scrolls by itself</b><br><sub>Here on the Data & Quiet hours tab</sub></td>
    <td align="center"><b>Held upright</b><br><sub>One centred column</sub></td>
  </tr>
</table>

## ✨ Features

<table>
  <tr>
    <td width="33%" valign="top">
      <h3>🛬 Only your Airport</h3>
      Landings and Takeoffs at the chosen Airport, each with its own switch. Every other aircraft is ignored, however low it flies.
    </td>
    <td width="33%" valign="top">
      <h3>⏱️ Minutes ahead</h3>
      5, 10 or up to 15 minutes before the Pass. Aircraft first seen inside the Lead time alert at once, with the real time left.
    </td>
    <td width="33%" valign="top">
      <h3>🏠 Over your house</h3>
      The countdown runs to the moment the aircraft is overhead, not to touchdown. Range up to 5 km, Ceiling from 300 to 3,000 m.
    </td>
  </tr>
  <tr>
    <td valign="top">
      <h3>🔕 Quiet by design</h3>
      One notification that updates itself. Sound only for a new Pass. Alerts that stop being true disappear silently.
    </td>
    <td valign="top">
      <h3>🎯 Cautious</h3>
      A late Alert beats a false one, so far-ahead Alerts come only while the Flow takes Landings over Home. One Alert per Pass, not per aircraft.
    </td>
    <td valign="top">
      <h3>🔋 Easy on the phone</h3>
      Quiet hours stop the app completely. Wi-Fi only if you like. Polls every 30 s, every 15 s when a Pass is close.
    </td>
  </tr>
  <tr>
    <td valign="top">
      <h3>🆓 No account, no key</h3>
      Free community ADS-B data from adsb.lol by default. Flightradar24 is an option if you bring your own paid key.
    </td>
    <td valign="top">
      <h3>🩺 Says what's wrong</h3>
      No network, no data, rate limited, bad key, credits used up: the status line says it in plain words.
    </td>
    <td valign="top">
      <h3>📦 Tiny</h3>
      Three AndroidX dependencies. Networking, JSON and storage use what Android ships. Android 6 to the newest.
    </td>
  </tr>
</table>

## 🧭 How it works

```mermaid
flowchart LR
    A["adsb.lol<br/>live positions"] -->|every 30 s| S["Data source"]
    F["Flightradar24<br/>your own key"] -.->|or every 3 min| S
    S --> C{"Airport traffic?"}
    C -->|"Landing or Takeoff,<br/>a few minutes out"| L["Straight line<br/>to Home"]
    C -->|"Landing,<br/>10 to 15 minutes out"| R["Routes of recent<br/>Landings + Flow"]
    C -->|"anything else"| X["ignored"]
    L --> E["Alert engine"]
    R --> E
    E --> N["🔔 One updating<br/>notification"]
```

Free data has no destination and no arrival time, so the app works both out for itself:

1. **Is it Airport traffic?** A **Landing** is low, descending and closing on the Airport. A **Takeoff** was at the Airport within the last 5 minutes and is not descending.
2. **A few minutes out**, the aircraft's track is extended in a straight line to find when it comes closest to Home. For a Landing, the line must lead to the Airport and reach Home first.
3. **10 to 15 minutes out**, aircraft are still being steered round and a straight line is minutes wrong. Instead the app remembers the routes of the last 10 Landings that passed Home, and gives a new aircraft the median time that Landings which flew near its position, height and heading then took to reach Home.
4. **The Flow** (which way traffic lands, set by the wind) decides whether Landings go over Home at all. Long-range predictions are made only while at least 2 of the last 3 Landings passed Home, so after starting, the app needs 30 to 60 minutes of traffic before it can warn far ahead.
5. **Heights** are measured from the Airport, using its elevation, so the Ceiling means the same at Sofia (1,742 ft up) as at Gatwick.

Every threshold lives in one place: [`Tuning.kt`](app/src/main/kotlin/app/flightnotifier/Tuning.kt).

## 🎯 Accuracy

Measured by replaying 6.6 hours of recorded London Gatwick traffic through the prediction: 107 Landings at an invented Home 10 km out on the approach.

| Lead time | Missed Passes | False Alerts | Pass time within target | Warning given (median) | Target |
|:--|:--:|:--:|:--:|:--:|:--:|
| 5 min | **0** of 107 | 3% | 83% within 1 min | 4 min 35 s | ⚠️ 90% |
| 10 min | **0** of 107 | 4% | 94% within 3 min | 8 min 5 s | ✅ 90% |
| Up to 15 min | **0** of 107 | 4% | 90% within 3 min | 9 min 15 s | ✅ 80% |

- **No Pass was missed.** The 5-minute target is missed mostly at busy times, when Landings came later than predicted. Every tuning that fixed it also cut the long warnings, so it was left as is.
- **"Up to 15 minutes" gives about 9 to 10 in practice**: many Landings match a known route only some minutes after they appear.
- **Takeoffs come about a minute ahead**, whatever the Lead time: nothing says in advance when an aircraft will roll.

## 🚦 Status

| | |
|:--|:--|
| ✅ Done | Alerts, prediction, notification, settings on two tabs, phone and tablet layouts, airport search and nearest-airport suggestions, Home three ways, status line, diagnostic log, Android 6 to 17 |
| 🔄 In progress | A full day in the background on a real phone · Flightradar24 checks that need a paid key |
| ⏳ Next | Field tests at more airports, then F-Droid |

Checked on emulators running Android 6, 12, 16 and 17 and on a real Android 11 phone, against live traffic. The tablet layout was checked on a Pixel Tablet emulator, held both ways.

## 📥 Download and install

1. On the phone, download **[FlightNotifier.apk](https://github.com/JavorMin/flight-notifier/releases/latest/download/FlightNotifier.apk)** (9.2 MB, Android 6 or newer) from the [latest release](https://github.com/JavorMin/flight-notifier/releases/latest).
2. Open it, and allow installs from this source when Android asks.
3. In the app: allow notifications, set Home and the Airport, and turn Alerts on.
4. Tap **Let it run in the background**, so Android doesn't stop the app while the screen is off.

Some brands (Xiaomi, Huawei, Samsung, OnePlus) stop background apps anyway and need an extra battery setting: [dontkillmyapp.com](https://dontkillmyapp.com) has the steps per phone.

> [!IMPORTANT]
> Version 0.1 was a test build with another app ID and signing key. If you have it, uninstall it: version 0.2 installs beside it, not over it.

### Build it yourself

You need JDK 17 or newer and the Android SDK; Android Studio installs both. The Gradle project is in `app/`.

```sh
cd app
./gradlew assembleDebug          # Windows: gradlew.bat assembleDebug
./gradlew installDebug           # or straight onto a connected phone
```

The APK lands in `app/build/outputs/apk/debug/FlightNotifier-debug.apk`. Gradle finds the SDK through `ANDROID_HOME`, or an `app/local.properties` with `sdk.dir=...` (Android Studio writes it).

<details>
<summary><b>Toolchain</b></summary>

| | Version |
|:--|:--|
| Android Gradle Plugin | 9.4.1 |
| Kotlin Compose compiler plugin | 2.4.20 |
| Gradle | 9.8.0 |
| compileSdk / targetSdk | 37 |
| minSdk | 23 (Android 6) |

Dependencies: Jetpack Compose (Material 3), `activity-compose` and `androidx.core`. No Retrofit, Room or dependency injection: `HttpURLConnection`, `org.json` and `SharedPreferences` do the job.

</details>

## 🧪 Tests

```sh
cd app && ./gradlew testDebugUnitTest      # 50 tests
cd tools && python -m unittest              # 11 tests
```

| Test | Covers |
|:--|:--|
| `AlertEngineTest` | The Alert rules and prediction, scenario by scenario |
| `AccuracyTest` | Replays real Gatwick traffic; fails if accuracy drops |
| `DiagnosticLogTest` | Predicted against actual Pass times in the log |
| `FarAirportTest` | The warning for an Airport too far from Home |
| `AirportSuggestionsTest` | What the Airport chooser lists: the nearest Airports to Home or the phone, search results, when the list closes, and the km between two points |
| `Fr24DataTest` | Parsing Flightradar24 answers |
| `QuietHoursTest` | When Quiet hours end |
| `ReceivedAgoTest` | How long ago data came, as the status line shows it: just now, then 1, 5, 10, 20 and 30 minutes, then hours |

> [!TIP]
> Recordings are kept out of git (about 100 MB a day), so `AccuracyTest` is skipped on a fresh clone. Make one with `python tools/recorder.py record 51.1481 -0.1903 EGKK` to run it.

<details>
<summary><b>Python tools</b></summary>

Python 3, standard library only. Run from `tools/`.

| Tool | Purpose |
|:--|:--|
| `recorder.py` | Records live traffic around an airport to `recordings/<ICAO>-<start>Z.jsonl`, and reports coverage |
| `predict.py` | Replays a recording through the prediction and measures it at 5, 10 and 15 minutes; the reference the app's engine was ported from |
| `airports.py` | Downloads OurAirports and rewrites `app/src/main/assets/airports.tsv` |

</details>

<details>
<summary><b>Repository layout</b></summary>

```
app/                                  Android app (Gradle project)
  src/main/kotlin/app/flightnotifier/
    AlertEngine.kt                    Prediction and Alert rules; pure Kotlin, no Android
    DataSources.kt                    Free (adsb.lol + adsbdb) and Flightradar24
    WatchService.kt                   Foreground service: polls, runs the engine, shows the notification
    MainActivity.kt                   Settings screen on two tabs, laid out for phones and tablets (Jetpack Compose)
    Home.kt                           Setting Home three ways, the shared "Use my location" flow, and the map picker
    Airports.kt                       The bundled airport list, its search, and the Airport chooser's suggestions
    DiagnosticLog.kt                  Predicted against actual Passes, exportable as text
    Starter.kt                        Restarts after reboot, update and Quiet hours
    Tuning.kt                         Every tuning value in one place
    Theme.kt                          The Midnight colours and IBM Plex type
  src/main/assets/                    Airport list, Leaflet map page
  src/test/                           Unit tests
fastlane/metadata/                    F-Droid listing: descriptions, screenshots, changelogs
docs/images/                          README images
tools/                                Recording, replay and airport-list scripts
```

</details>

## 📡 Data sources

Exactly one is used at a time: they are never combined and never fall back to each other.

| | Free (default) | Flightradar24 (optional) |
|:--|:--|:--|
| Positions | [adsb.lol](https://adsb.lol), community ADS-B | Official API |
| Airline and route | [adsbdb](https://www.adsbdb.com), cached | Included |
| Key | None | Your own; none is shipped |
| Polling | Every 30 s (15 s near a Pass) | Every 3 min, to save credits |
| Warning | Up to 15 min (about 10 in practice) | At most about 5 min |
| Cost | Free | About 5,000 to 15,000 credits a day at a busy airport: Flightradar24's Essential plan |

## 🧩 Design decisions

Two choices shape the app:

- **Countdown to the Pass, free data by default:** the countdown runs to the Pass over Home, not to touchdown, because that is when the noise comes. Free data is the default because Flightradar24 has no free live tier.
- **Data sources never combined:** Flightradar24's terms forbid using its data to fill gaps in another source.

Left out on purpose: flight history, a live map of aircraft, several Airports or Homes, other languages, a Play Store release, automatic fallback between Data sources, and iOS.

## 📄 License

[Apache License 2.0](LICENSE). The bundled data, map library and typeface keep their own licenses, listed below.

## 🙏 Credits

- Live aircraft data: [adsb.lol](https://adsb.lol), under the [ODbL 1.0](https://opendatacommons.org/licenses/odbl/1-0/)
- Routes and airlines: [adsbdb](https://www.adsbdb.com)
- Airports: [OurAirports](https://ourairports.com/data/), public domain
- Map: [Leaflet](https://leafletjs.com) (BSD 2-Clause) with [OpenStreetMap](https://www.openstreetmap.org/copyright) tiles
- Typeface: [IBM Plex](https://github.com/IBM/plex), SIL Open Font License 1.1
- Flightradar24 data, when used, belongs to Flightradar24 and is subject to its terms
