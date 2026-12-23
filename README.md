# Easy Reminder

A dead-simple reminder app for parents, grandparents, and anyone who isn't
tech-savvy. Big fonts, big buttons, and an alarm that actually rings loudly
and speaks the reminder out loud.

> Looking to modify or extend this app with Claude Code? See
> [CLAUDE.md](CLAUDE.md) for the technical architecture, build gotchas, and
> a backlog of enhancement ideas.

## Features

- Large **+ New Reminder** button, large fonts and tall buttons throughout
- Type the reminder text, or tap **🎤 Speak Reminder** to say it instead
- Pick a date and time with large, simple pickers
- **Repeat**: Once, Daily, Weekly, Monthly, or Yearly
- **Edit** any reminder (text, date, time, repeat) by tapping its card or the
  pencil icon
- **Delete** asks "Are you sure?" before removing a reminder
- **Choose the alarm sound** in Settings from the phone's built-in alarm tones
  and ringtones (tap to hear each one) or any audio file
- At the chosen time, the phone **rings loudly** (your chosen alarm sound,
  looping) and **speaks the reminder text out loud**, repeating every 20
  seconds
- **Full-screen alarm** with a giant red **DISMISS** button — shows even over
  the lock screen and turns the screen on
- Works when the app is closed, and reminders survive a phone restart
- Upcoming reminders list with friendly times ("Today 8:30 PM", "Tomorrow
  10:00 AM")

## Prerequisites

To build this project yourself you'll need:

- **Android Studio** (Ladybug or newer) — its bundled JDK is used for builds,
  so you don't need a separate Java install
- **Android SDK** — platform 35 and build-tools, installed via Android
  Studio's SDK Manager
- A phone with **Android 8.0 (API 26)** or newer, or an emulator, to run it

If you just want to *install* the app on a phone without building it
yourself, see [Installation](#installation) below — you only need the APK
file for that, no dev tools required.

## Project structure

```
app/src/main/java/com/easyreminder/app/
├── MainActivity.kt          # Home screen + New/Edit Reminder form (Compose)
├── AlarmActivity.kt         # Full-screen ringing + speaking alarm
├── ReminderViewModel.kt     # Connects UI ↔ database ↔ alarm scheduler
├── data/
│   ├── Reminder.kt          # Room entity (text, time, repeat mode)
│   ├── RepeatMode.kt        # Once/Daily/Weekly/Monthly/Yearly + next-date math
│   ├── ReminderDao.kt       # Queries
│   └── ReminderDatabase.kt  # Database singleton + migrations
└── alarm/
    ├── AlarmScheduler.kt    # Schedules/cancels exact alarms
    ├── AlarmReceiver.kt     # Fires the notification, advances repeats
    └── BootReceiver.kt      # Re-schedules alarms after reboot
```

See [CLAUDE.md](CLAUDE.md) for a full architecture write-up.

## Building

Open the project folder in Android Studio and press **Run**, or from the
command line:

```
gradlew.bat assembleDebug
```

The debug APK lands in `app/build/outputs/apk/debug/EasyReminder.apk`.

### Release build (smaller, signed, obfuscated)

The release build type has code/resource shrinking (R8) turned on and needs a
signing key:

1. Generate your own keystore (only needs to be done once):
   ```
   keytool -genkeypair -v -keystore keystore/easyreminder-release.jks ^
     -alias easyreminder -keyalg RSA -keysize 2048 -validity 10000
   ```
2. Copy `keystore/keystore.properties.example` to `keystore/keystore.properties`
   and fill in the password(s) you just chose (`storePassword` and
   `keyPassword` must be identical — PKCS12 keystores don't support different
   values for the two).
3. Build:
   ```
   gradlew.bat assembleRelease
   ```

The signed APK lands in `app/build/outputs/apk/release/EasyReminder.apk`,
typically 6-7x smaller than the debug build.

**Keep `keystore/easyreminder-release.jks` and `keystore/keystore.properties`
safe and never commit them** (the `.gitignore` already excludes them). If you
lose the keystore, you won't be able to install an update over an existing
copy of the app — you'd need to uninstall first, losing saved reminders on
that phone.

## Installation

You don't need Android Studio to install the app on a phone — just the APK
file (`EasyReminder.apk`, built above or shared with you directly).

### Option A — Sideload the APK file directly on the phone (no computer needed)

1. Get the APK onto the phone any way you like: email it to yourself, save
   it from a cloud drive (Google Drive/OneDrive), or airdrop/share it.
2. Open the **Files** app on the phone and tap `EasyReminder.apk`.
3. Android will warn it's from an unknown source — tap **Settings**, enable
   **Allow from this source**, then go back and tap **Install**.
4. Open **Easy Reminder** and tap **Allow** when it asks for notification
   permission.

### Option B — Install from a computer over USB (adb)

1. On the phone: **Settings → About phone** → tap **Build number** 7 times
   to unlock Developer options → **Settings → Developer options** → enable
   **USB debugging**.
2. Plug the phone into the computer with a USB cable and accept the "Allow
   USB debugging?" prompt on the phone.
3. From the project folder, run:
   ```
   adb install app\build\outputs\apk\release\EasyReminder.apk
   ```
   (or `debug\EasyReminder.apk` if you built the debug variant).

### First-launch permissions

- **Notifications** (Android 13+): the app asks once on first launch — tap
  **Allow**.
- **Alarms & reminders** (Android 12 / 12L only): if exact alarms are
  disabled, the app shows a dialog that opens the right settings page — tap
  **Allow**.

## Make reminders survive a phone restart

The app already re-schedules every upcoming reminder automatically when the
phone finishes booting — no action needed on stock Android/Pixel phones.

Some phone brands aggressively kill background apps or block apps from
running after a restart unless you explicitly allow it. If reminders stop
ringing after a reboot or after the phone's been idle a while, check these
settings:

| Phone brand | Where to look |
| --- | --- |
| **Samsung** | Settings → Apps → Easy Reminder → Battery → set to **Unrestricted**. Also: Settings → Battery and device care → Background usage limits → make sure Easy Reminder isn't in "Sleeping apps" / "Deep sleeping apps". |
| **Xiaomi / Redmi / POCO (MIUI/HyperOS)** | Settings → Apps → Manage apps → Easy Reminder → **Autostart** → enable. Also set Battery saver → **No restrictions** for the app. |
| **OnePlus (OxygenOS)** | Settings → Battery → Battery optimization → Easy Reminder → **Don't optimize**. Also Settings → Apps → Easy Reminder → Battery usage → allow background activity. |
| **Oppo (ColorOS) / Realme** | Settings → Battery → App Battery Management → Easy Reminder → allow **Background activity** / **Auto-launch**. |
| **Vivo (Funtouch/OriginOS)** | Settings → Battery → Background power consumption management → Easy Reminder → **Allow**. Also enable Autostart under Settings → More settings → Permission manager. |
| **Stock Android / Pixel** | Settings → Apps → Easy Reminder → Battery → **Unrestricted**. Nothing else needed. |

Exact wording/menu paths vary by phone model and Android version, but the
setting you're looking for is always some combination of **"battery
optimization / restriction"** and, on Chinese OEM skins, **"autostart /
auto-launch"**.

## Using the app

### Creating a reminder

1. Tap **+ New Reminder**.
2. Type what to be reminded about (e.g. "Take Medicine"), or tap
   **🎤 Speak Reminder** and say it instead.
3. Tap the **Date** and **Time** fields to pick when it should go off.
4. Tap a **Repeat** option if this should happen again: **Once**, **Daily**,
   **Weekly**, **Monthly**, or **Yearly**.
5. Tap **SAVE REMINDER**.

### Editing or deleting a reminder

- Tap anywhere on a reminder card (or its pencil icon) to edit the text,
  date, time, or repeat setting.
- Tap the trash icon to delete it — you'll be asked to confirm first.

### When a reminder goes off

The phone rings loudly and shows a full-screen blue alarm screen with the
reminder text, even over the lock screen, and reads the reminder out loud
every 20 seconds. Tap the big red **DISMISS** button to stop it. Repeating
reminders automatically reschedule themselves for their next occurrence;
one-time reminders are removed from the list once dismissed.
