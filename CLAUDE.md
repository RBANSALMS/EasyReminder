# CLAUDE.md

Guidance for Claude Code (or any future contributor) working on this repo.

## What this app is

Easy Reminder is a Kotlin + Jetpack Compose Android app aimed at elderly /
non-tech-savvy users: large fonts, large buttons, a loud full-screen alarm
that also speaks the reminder aloud. See [README.md](README.md) for the
user-facing feature list and installation/usage instructions.

## Tech stack

- Kotlin, Jetpack Compose (Material 3), no XML layouts
- Room (SQLite) for persistence
- `AlarmManager` for scheduling, `NotificationManager` + full-screen intent
  for the ring, `TextToSpeech` for the spoken readout
- Gradle Kotlin DSL, AGP 8.7.3, Kotlin 2.0.21, `compileSdk`/`targetSdk` 35,
  `minSdk` 26
- No test suite yet — all verification so far has been manual, on an
  emulator, via `adb` (see [Manual verification](#manual-verification-approach)).

## Building on this machine (Windows, no system Java)

There is no Java or Gradle on `PATH` in this dev environment. Use Android
Studio's bundled JDK and the project's Gradle wrapper:

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat assembleDebug      # or assembleRelease
```

Android SDK lives at `%LOCALAPPDATA%\Android\Sdk` (platforms 35 and 36.1
installed). `local.properties` points `sdk.dir` there and is gitignored
(machine-specific).

Release builds need a signing keystore — see the "Release build" section in
[README.md](README.md). The real keystore/`keystore.properties` are
gitignored; only `keystore/keystore.properties.example` is committed.

## Architecture

```
UI (Compose)                  Data                      Alarm delivery
─────────────                 ────                      ──────────────
MainActivity                  Reminder (entity)          AlarmScheduler
 ├─ HomeScreen                 ├─ id, text, timeMillis     (setAlarmClock)
 │   └─ ReminderCard            └─ repeat: RepeatMode           │
 └─ AddReminderScreen                                            ▼
     (create/edit form)       RepeatMode enum            AlarmReceiver
        │                      + nextOccurrence()         (BroadcastReceiver)
        ▼                                                        │
ReminderViewModel  ──────►  ReminderDao / ReminderDatabase        │
 (save/update/delete)          (Room, migrations)                 ▼
        │                                                  AlarmActivity
        └──────────────────────────────────────────────►   (full-screen ring
                                                             + TTS + Dismiss)

BootReceiver reschedules every reminder from the DB on ACTION_BOOT_COMPLETED.
```

### Key files

| File | Responsibility |
| --- | --- |
| `MainActivity.kt` | Home screen (list + New Reminder button), the create/edit form (`AddReminderScreen`), delete-confirmation dialog, permission prompts (notifications, exact-alarm on Android 12) |
| `AlarmActivity.kt` | Full-screen alarm UI. Starts the looping ringtone (`MediaPlayer`, `USAGE_ALARM`), vibration, and repeating `TextToSpeech` readout (also `USAGE_ALARM` stream) on `onCreate`; tears all three down in `stopAlerting()` |
| `ReminderViewModel.kt` | Bridges Compose UI ↔ Room ↔ `AlarmScheduler`. `save`/`update`/`delete` all keep the DB and the scheduled `AlarmManager` alarm in sync |
| `data/Reminder.kt` | Room `@Entity`: `id`, `text`, `timeMillis`, `repeat` |
| `data/RepeatMode.kt` | `NONE/DAILY/WEEKLY/MONTHLY/YEARLY` enum + `nextOccurrence()`, which advances a timestamp forward by the repeat unit until it's in the future (handles missed occurrences, e.g. phone was off) |
| `data/ReminderDao.kt` | Room queries, including `upcoming()` (Flow, feeds the list UI) and `getAll()` (used by `BootReceiver`) |
| `data/ReminderDatabase.kt` | Room DB singleton + `Converters` (enum ↔ String) + migration `1→2` (added the `repeat` column, default `'NONE'`) |
| `alarm/AlarmScheduler.kt` | Wraps `AlarmManager.setAlarmClock` (exact, Doze-proof, shows in status bar) with a fallback to `setAndAllowWhileIdle` pre-API 31 quirks |
| `alarm/AlarmReceiver.kt` | Fires on alarm time: posts the full-screen notification, and — critically — if the reminder repeats, **immediately computes and schedules the next occurrence right here**, not on dismiss (see below) |
| `alarm/BootReceiver.kt` | On `ACTION_BOOT_COMPLETED`, re-schedules every reminder; for repeating reminders whose time has already passed (phone was off through it), advances to the next future occurrence first |

## Design decisions worth knowing before changing things

- **Repeating reminders advance on fire, not on dismiss.** `AlarmReceiver`
  schedules the next occurrence as soon as the current one rings, before the
  user even sees the screen. This means a repeating reminder keeps working
  even if the user never taps Dismiss (they just get repeated rings until
  they do). `AlarmActivity.dismiss()` only deletes the reminder if
  `repeat == RepeatMode.NONE`.
- **`setAlarmClock` over `setExactAndAllowWhileIdle`.** Alarm-clock-style
  alarms are the most reliable exact-alarm API available — least likely to be
  deferred by Doze, and they show a small alarm icon in the status bar
  (reassuring for the target audience). `AlarmScheduler` only falls back to
  `setAndAllowWhileIdle` if exact-alarm permission isn't available (pre-33
  edge cases).
- **Voice input uses an implicit intent, not `SpeechRecognizer` directly.**
  `RecognizerIntent.ACTION_RECOGNIZE_SPEECH` launched via
  `ActivityResultContracts.StartActivityForResult()` delegates microphone
  access to the system's assistant app — so this app needs **no
  `RECORD_AUDIO` permission**. If you ever switch to the `SpeechRecognizer`
  class directly, you'll need to add that permission and its runtime prompt.
- **TTS speaks on `AudioManager.STREAM_ALARM`**, matching the ringtone's
  `AudioAttributes.USAGE_ALARM`, so the spoken text is just as loud and
  ignores media-volume/mute settings. It intentionally does **not** duck the
  ringtone while speaking — kept simple; the phrase is short and audible in
  practice.
- **No `Icons.Filled.Mic`.** The Material extended-icons library isn't a
  dependency (keeps the APK small), and `Mic` isn't in the core icon set used
  here. The "Speak Reminder" button uses a 🎤 emoji `Text` instead of an
  `Icon`. If you add more icons that aren't in the core set, prefer an emoji
  over pulling in `material-icons-extended` unless you need several.
- **PKCS12 keystores require identical store/key passwords.** `keytool`
  silently ignores a different `-keypass` and reuses the store password —
  `keystore.properties` must have `storePassword == keyPassword`.
- **Debug and release builds are signed differently.** Installing the
  release APK over an existing debug install (or vice versa) fails with a
  signature mismatch; the old one must be uninstalled first (which loses that
  phone's saved reminders — Room's DB isn't part of the APK signature but
  `adb install` without `-r`-compatible signing still blocks the update).

## Manual verification approach

There's no instrumented test suite. Changes so far have been verified with a
running emulator (`Pixel6_API35`) and `adb`:

- UI flows: `adb shell input tap/text/keyevent` + `adb exec-out screencap -p`
  to drive the app and inspect screenshots. Screenshots are always the real
  device resolution (1080×2400 on this AVD) — if you're eyeballing tap
  coordinates from a downscaled preview image, multiply by the scale factor
  shown to get real device pixels.
- Alarm firing, without waiting real-time: `adb root`, then
  `adb shell am broadcast -n com.easyreminder.app/.alarm.AlarmReceiver --el extra_reminder_id <id>`
  to invoke `AlarmReceiver` directly.
- Confirming the ringtone/TTS are actually playing (not just that no
  exception was thrown): `adb shell dumpsys audio | grep USAGE_ALARM` —
  look for a `MediaPlayer` (`CONTENT_TYPE_SONIFICATION`, the ring) and an
  `AudioTrack` (`CONTENT_TYPE_SPEECH`, the TTS) both `state:started`, and
  confirm both disappear after tapping Dismiss.
- Inspecting the DB directly (e.g. to confirm a repeat advanced correctly):
  `adb shell "sqlite3 /data/data/com.easyreminder.app/databases/reminders.db 'SELECT * FROM reminders'"`
  (requires `adb root` first, `adb unroot` after).
- Full-screen intent only auto-launches `AlarmActivity` when the screen is
  off/locked or the app isn't foregrounded; if you fire a broadcast while the
  app is open, you'll only see a heads-up notification — tap it to open the
  full-screen alarm.

## Alarm behaviour details

- **Unanswered alarms re-ring.** `AlarmActivity` rings for 2 minutes; if
  neither Dismiss nor Snooze is tapped it goes quiet and schedules a re-ring
  3 minutes later via `AlarmScheduler.scheduleSnooze(attempt = n + 1)`, up to
  3 re-rings. Re-rings, snoozes and missed alarms all use the snooze
  PendingIntent slot (`id + 1_000_000`) so they never advance a repeat.
- **Missed while off.** `BootReceiver` rings anything due in the last 12
  hours ~5s after boot with `missedAt` set; the alarm screen and voice say
  "You missed … at 8 PM".
- Ringtone volume ramps from 20% to full over ~20s; the voice says the
  current time first ("It's 8 PM. Take Medicine.").
- Text size (Settings) scales `LocalDensity.fontScale` via `ui/TextScale`,
  on top of the phone's own font setting, in both the app and alarm screen.
- **Google Calendar sync is two-way.** App edits push immediately
  (`CalendarSync.upsert`). Calendar-side edits/deletes of "Added by Easy
  Reminder" events come back via `CalendarSync.syncAll`, run by
  `CalendarChangeJob` (a JobScheduler content-URI trigger on
  `CalendarContract.Events`, re-armed after each run, so it fires seconds after
  Google downloads a change even when the app is closed) and on app resume
  (which also calls `requestRefresh()` to ask Google to fetch now). Past
  one-off reminders and ones currently ringing are never touched by a pull.
  Emulator test: create a fake `com.google` calendar with
  `content insert --uri "content://com.android.calendar/calendars?caller_is_syncadapter=true&..."`.
- **Sync warning & Sync Now.** `CalendarSync.syncProblem()` checks Android's
  auto-sync, the account's Calendar sync switch and the calendar's
  `SYNC_EVENTS`; Settings shows a yellow warning with a button to the phone's
  account settings. "Sync Now" pushes, calls `syncWithGoogleAndWait()`
  (expedited `requestSync`, then waits on `isSyncActive/isSyncPending`, 45s
  timeout), then pulls. Sync Now (also run when sync is turned on) calls
  `testConnection()`: inserts a throwaway event (description `TEST_MARKER`,
  never imported), syncs, and checks Google stamped `_SYNC_ID` = proof it
  reached the server; then deletes it. Can't be tested on the emulator (no
  real Google account) — verify on a phone.
- **Bump `versionCode` in `app/build.gradle.kts` for every APK given to the
  user.** `versionName` is `"major.minor.$versionCode"` (e.g. 2.2.6), so the
  last number follows automatically; raise major.minor for bigger releases.
  Settings → About shows "Version 2.2.6" plus the install time.
- **Alarm sound picker is our own** (`SoundPickerDialog.kt`): it lists the
  phone's alarm tones + ringtones via `RingtoneManager` cursors, previews on
  the alarm stream, and has "From my files…" (`OpenDocument` +
  `takePersistableUriPermission`). Don't go back to `ACTION_RINGTONE_PICKER`:
  Realme/Oppo/Xiaomi replace it with a file browser that hides system sounds.
- **Test Alarm** (Settings → Alarm Sound) opens `AlarmActivity` with reminder
  id `-1`, which the alarm screen already treats as "not saved": no re-ring,
  Snooze just closes, nothing touched in the DB.
- After save/edit, `Speaker` reads back "Reminder set for tomorrow at 9 AM"
  (media stream) and a green "Saved!" banner shows for 5s.

## Enhancement backlog (not yet implemented)

Ideas raised during development that were deferred to keep each change
focused (quick-pick reminder buttons were tried and removed — user didn't
want them):

- Undo after delete (in addition to the existing confirm dialog)
- Home screen widget showing the next reminder (user declined for now)
- A light "completed today" history so a caregiver can check whether a
  repeating reminder (e.g. medicine) was actually dismissed
