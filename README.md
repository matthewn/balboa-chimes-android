# Carillon

An Android app that chimes the quarter hours and tolls the hour, using your
own carillon recordings.

## Setup

1. Drop your audio files into `app/src/main/res/raw/`. They **must** be named
   exactly:

   - `top.m4a` — plays at the top of the hour, before the tolls
   - `ding.m4a` — single hour-toll, played N times for N o'clock
   - `quarter_past.m4a` — plays at :15
   - `half_past.m4a` — plays at :30
   - `quarter_till.m4a` — plays at :45

   Android's `R.raw` namespace requires lowercase, no spaces or dashes; the
   `.m4a` extension is fine. If your files have different names, rename them
   on copy. `.mp3`, `.ogg`, and `.wav` all work too — the extension doesn't
   need to match what's in the source code.

2. Open in Android Studio (Hedgehog or newer), let Gradle sync, and run.

3. On first launch (Android 12 / 12L only) you may be prompted to grant the
   "Alarms & reminders" special permission. On Android 13+ this is granted
   automatically thanks to `USE_EXACT_ALARM`.

## Behavior

| Minute | Plays                                |
|--------|--------------------------------------|
| :00    | `top.m4a`, then `ding.m4a` × hour    |
| :15    | `quarter_past.m4a`                   |
| :30    | `half_past.m4a`                      |
| :45    | `quarter_till.m4a`                   |

Hour count is on a 12-hour clock (1pm = 1 toll, noon and midnight = 12).

The app respects the device ringer mode:

- **Normal**: chimes play.
- **Vibrate**: chimes are skipped (no audio, no vibration).
- **Silent / DND**: chimes are skipped.

Quiet hours (default 22:00–07:00) also skip the chime. Both the master switch
and quiet hours are user-configurable from the main screen.

## How it works (one paragraph)

`AlarmManager.setAlarmClock` is scheduled for the next quarter-hour boundary.
When it fires, `ChimeReceiver` decides what sequence to play (top + dings,
or one of the three quarter clips), hands it to `ChimePlayer`, and schedules
the next alarm. `BootReceiver` re-arms after reboots, app updates, and
time/timezone changes. State (enabled, quiet window) lives in
SharedPreferences and is read fresh at every fire.

## Battery

The app does not run a foreground service. Between chimes it does nothing at
all. The only wake-ups are the AlarmManager fires themselves (96 per day)
plus the few hundred milliseconds of MediaPlayer work each one. Expect
negligible battery impact.

## Tuning ideas

- **Hide the alarm-clock icon** in the status bar: in `ChimeScheduler`,
  swap `setAlarmClock` for `setExactAndAllowWhileIdle`. Marginally less
  resilient under aggressive Doze, but no icon.
- **Vibrate-mode behavior**: if you ever want vibrate to *vibrate* a pattern
  instead of staying silent, hook a `Vibrator` call into `ChimePlayer`.
- **24-hour tolling**: change `hour12` in `ChimeReceiver.sequenceFor` to use
  `time.hour` directly (handle 0 specially).
