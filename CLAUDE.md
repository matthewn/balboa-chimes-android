# Balboa Chimes — project context

An Android app that plays carillon-style chimes at :00, :15, :30, :45 from the
device's own audio output.

## Spec

- :00 — plays `top.wav`, then `ding.wav` N times (12-hour clock, noon/midnight = 12)
- :15 — `quarter_past.wav`
- :30 — `half_past.wav`
- :45 — `quarter_till.wav`

User-configurable behavior:

- Master on/off
- Per-clip toggles (top-of-hour, hour toll, half hour, quarter hours)
- Quiet hours (default 22:00–07:00, wraps midnight)
- "Only at home" gate: chime only when connected to a configured Wi-Fi SSID

Other behavior:

- Respects device ringer mode (chimes skipped on vibrate or silent)
- During a phone or VoIP call (`AudioManager.mode` is `MODE_IN_CALL` or
  `MODE_IN_COMMUNICATION`) chimes play at a much reduced volume so they don't
  drown out the other party in earphones
- Audio mixes over media playback rather than ducking/pausing it; routes to
  the active output device (earbuds when connected) instead of dual-routing
  like a ringtone
- While a scheduled chime sequence is playing, posts a silent notification
  with a "Stop chimes" action so the user can silence it without the app open
- Test button plays a noon-strike sequence (top + 12 dings) and deliberately
  ignores every on-screen option (master switch, per-clip toggles, quiet
  hours, home-Wi-Fi gate) so it always plays; it still respects the device
  ringer mode, which is a system setting rather than an in-app option
- Single status line in the UI reflects what would happen right now: when
  chimes will play it says so and when ("Chimes will play next at 3:45 PM");
  otherwise it gives the reason ("In quiet hours — chimes will not play",
  "Vibrate mode — chimes will not play", "Not on home Wi-Fi — chimes will not
  play", "No chimes selected — nothing will play", "Chimes are off"); updates
  live on ringer / network / setting changes

## Scheduling model

- `AlarmManager.setExactAndAllowWhileIdle` (not `setAlarmClock`, to avoid the
  next-alarm icon on the lock screen)
- Exactly one alarm scheduled at a time; re-armed inside `ChimeReceiver`
  after each fire so we naturally pick up settings changes
- `BootReceiver` re-arms on reboot, app update, time-set, timezone-changed

## Architecture

- `Settings.kt` — SharedPreferences wrapper
- `ChimeScheduler.kt` — AlarmManager booking; computes the next quarter-hour
- `ChimePlayer.kt` — Gapless MediaPlayer chain via `setNextMediaPlayer`,
  tagged `USAGE_NOTIFICATION` so it mixes with media and routes to the active
  output; checks `AudioManager.ringerMode` before and during playback, and
  `AudioManager.mode` at sequence start to dim in-call chimes; holds
  the partial wake lock for the sequence
- `ChimeService.kt` — short-lived foreground service that owns a sequence's
  lifetime: posts the "Balboa Chimes — playing" notification (with the
  `ACTION_STOP` action), drives `ChimePlayer`, and stops itself when playback
  ends. Keeps the process alive past the firing receiver's brief window so the
  long noon strike can't be killed mid-play, orphaning the notification
- `ChimeReceiver.kt` — fires at each quarter; checks enabled / quiet / home,
  picks the sequence, hands to `ChimeService`, and re-arms via
  `ChimeScheduler`; also handles the `ACTION_STOP` broadcast by stopping
  `ChimePlayer`
- `BootReceiver.kt` — re-schedules on boot / update / time / timezone change
- `HomeWifi.kt` — reads connected SSID via `WifiManager.getConnectionInfo()`;
  see the wifi-ssid-redaction memory for why this path and not the modern
  `ConnectivityManager` one
- `MainActivity.kt` — settings UI, runtime-permission staircases (foreground +
  background location for home-Wi-Fi gating, POST_NOTIFICATIONS for the
  playback notification), live-updating status line
- `ChimesTileService.kt` — Quick Settings tile that cycles Off → On → Home
  Wi-Fi only on tap. There's no real tri-state QS tile, so both "on" modes
  render `STATE_ACTIVE` and differ by icon + subtitle (API 29+); the home mode
  is dropped from the cycle when `HomeWifi.homeGatingUsable` is false. Reads/
  writes the `Settings.chimeMode` tri-state derived from `enabled` + `onlyAtHome`

## Permissions used

- `WAKE_LOCK` — brief partial wake during playback
- `RECEIVE_BOOT_COMPLETED` — re-arm alarms after reboot
- `SCHEDULE_EXACT_ALARM` (API 31–32) / `USE_EXACT_ALARM` (API 33+) — exact wake
- `POST_NOTIFICATIONS` (API 33+) — the playback notification with Stop action
- `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_MEDIA_PLAYBACK` — run the chime
  sequence in a foreground service (type `mediaPlayback`) so playback outlives
  the firing receiver
- `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE` — for SSID lookup
- `NEARBY_WIFI_DEVICES` (API 33+) — required for any Wi-Fi info on modern API
- `ACCESS_FINE_LOCATION` — Android 14+ redacts SSID without this, even when
  `NEARBY_WIFI_DEVICES` is granted, regardless of any flag
- `ACCESS_BACKGROUND_LOCATION` — without this, scheduled chimes fired from
  AlarmManager (no foreground activity) get a redacted SSID and skip silently

## Build / run

- `applicationId`: `net.mahnamahna.balboachimes`
- `compileSdk` / `targetSdk` 34, `minSdk` 24
- Java 17 source/target, Kotlin JVM target 17
- Material3 (`Theme.Material3.DayNight.NoActionBar`), accent overridden to
  dark blue (`#1565C0`) so it doesn't read as the default M3 purple

Build is via Gradle; on this machine the system JDK is a JRE only and Gradle
needs Android Studio's bundled JBR explicitly — see the gradle-jdk memory.

## Things that are deliberate, not bugs

- `WifiManager.getConnectionInfo()` is used in `HomeWifi.kt` despite the
  deprecation warning; the modern `ConnectivityManager` path returns a
  permanently-redacted `WifiInfo` regardless of permissions. See the
  wifi-ssid-redaction memory for the full story.
- Intent action constants in `ChimeReceiver` use the
  `net.mahnamahna.balboachimes.*` prefix matching the applicationId.
