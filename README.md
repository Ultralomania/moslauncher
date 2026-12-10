# MOS launcher

A minimalist Android home screen that also helps you focus. MOS has three panels: **Home** for a glance
at your day, **Focus** for a Pomodoro timer and your tasks, and **Apps** for every app, grouped into
categories that can lock on a schedule.

It's pure black with one accent colour. By default the tiles are "liquid glass": a faint frosted wash
with a lit top edge, drawn with plain gradients rather than live blur, so it stays smooth.

<p align="center">
  <img src="docs/home.png" width="250" alt="Home panel">
  <img src="docs/focus.png" width="250" alt="Focus panel">
  <img src="docs/apps.png" width="250" alt="Apps panel">
</p>

Kotlin + Jetpack Compose · Android 8 (API 26) and up · no accounts, no tracking. Everything is stored on the phone.

---

## Home

| | |
|---|---|
| **Clock** | Time, date and battery %. A bolt shows while charging, and the % turns red at 15% or less. Tap to open your Clock app (for alarms). Long-press to open Settings. |
| **Weather** | Place, condition, temperature, and today's high and low, from [Open-Meteo](https://open-meteo.com) (free, no key). It refreshes every 30 minutes; long-press to refresh now. It uses your approximate location, or a city you type in Settings. |
| **Calories** | When MosCal (my calorie tracker) is installed, a ring next to the clock shows today's calories against your goal, with what's left; it turns red past the goal. Tap to open MosCal. MosCal shares one read-only row through a provider guarded by a signature permission, so only apps signed with the same key can read it. Turn it off in Settings › Look. |
| **Next** | Your next calendar event. Tap to open your calendar on that day. |
| **Media** | What's playing in any app, with cover art, live elapsed and total time, and previous / play-pause / next. Tap or drag the bar to seek. Tap the title to open the player. |
| **Today** | Today's tasks as a checklist: ones you picked for today, plus anything due today or overdue. Timed tasks are sorted by time, and untimed ones go below. Tap a task to tick it. Finished tasks drop off the next day. |
| **Pinned apps** | Icon-only tiles. Long-press an app in Apps to pin or unpin it. |

A tile with nothing to show displays a single "–".

## Focus

<img src="docs/task.png" width="230" align="right" alt="New task window">

**Pomodoro.** Pomodoro is a plain timer: it doesn't lock anything. Pick a preset (25×4, 40×2, 50×2, 90×1)
or set your own focus length, break length and number of rounds. It logs focused time per day and shows:

- today and this week
- a daily goal
- your streak of days that met the goal
- a Monday-to-Sunday bar chart

When a phase ends it plays a tone and vibrates. You can pick the tone, or turn sound and vibration off.
If you're in another app, it also posts a notification, on time.

**Tasks.** Your backlog lives in a folder tree, for example *Logical Programming / Prolog / exercise 3*.

- **New task** opens a full-screen window with the task's name, its folder (you can make new folders
  and subfolders right there) and an optional date and time. Pick the date and time from quick chips or
  from Android's pickers.
- **Today** puts a task on today's list. Tasks due today are on it automatically.
- **Tap** a task to tick it. **Long-press** a task to edit, move or delete it. Long-press a folder to delete it.
- Typing `.d 22.12 .t 22:30` in the name also sets the date and time.
- With *Hide completed tasks* on, a ticked task stays crossed out until you switch tabs, so you can
  undo a mis-tap. Then it disappears.

<br clear="right">

## Apps

<img src="docs/unlock.png" width="230" align="right" alt="Unlock screen">

Search at the top, then your apps in categories. The defaults are Essentials, Work, Social, Media,
Games and Other.

- **Tap a category name** to rename it, or to give it a **scheduled lock**, such as *weekdays 09:00–17:00*.
- **Long-press an app** to pin it to Home, move it to another category, or **hide** it.
  Hidden apps show up only in search. Long-press one there to unhide it.
- **Locked apps** dim and show a countdown until they unlock on their own. Opening one brings up the
  unlock screen. To get in for 5 minutes, you wait 30 seconds while the bar fills left to right and
  shrinks back. Or tap *Stay focused*.
- While a category is locked, you can't change its schedule, move its apps out, or hide them.
  So there's no quick way around a lock.

You can turn off app names, which leaves icon-only tiles.

<br clear="right">

## Settings

<img src="docs/settings.png" width="230" align="right" alt="Settings">

Open Settings by long-pressing the clock, or with the link at the bottom of Apps. Everything is on one page:

- **Look**
  - Accent colour: 12 swatches, or a custom hue
  - Monochrome icons
  - Hide the status bar
  - Glass / Solid theme
  - App names in Apps
  - Swipe between tabs (turn it off to change tabs only from the bottom bar)
  - Hide completed tasks, set separately for Focus and Home
- **Pomodoro**: presets, lengths, rounds, daily goal, sound, tone and vibration.
- **Weather**: type a city instead of using your location.
- **Permissions**: one place to grant everything listed under Install.

<br clear="right">

### Sync with a laptop

Tasks and Pomodoro stats sync with **mos-tasks**, a terminal app for Linux in [`tui/`](tui/), through
a private GitHub repo. Sync by hand with the **Sync** button next to *New task* in Focus,
a **long-press on the Today tile** on Home, or Settings › Sync. On the laptop, press `s` in mos-tasks.
Both also sync on their own every 30 minutes. Change it under Settings › Sync › Auto sync (Off, 15m, 30m, 1h)
on the phone, or with `auto_sync_minutes` in mos-tasks' config.

- Each task keeps the time of its last change, and the newer edit wins. Deletions sync too.
- Focus time from both devices adds up in the stats.

On the phone, set the repo and a fine-grained token with *Contents: read and write* for that repo
only. Details are in [SYNC.md](SYNC.md).

### Navigation

Swipe or tap the bottom tabs. With gesture navigation, an edge swipe turns the page the way your finger
moved, instead of acting as Back. Pressing Home returns to the Home panel.

---

## Install

1. On the phone, enable **Developer options**: go to Settings › About phone and tap *Build number* 7 times.
   Then go to Settings › System › Developer options and turn on **USB debugging**.
2. Download `app-release.apk` (or build it, below). Plug the phone in, accept the prompt, then run:
   ```bash
   adb install -r app-release.apk
   ```
   Without a cable, copy the APK to the phone and open it. You'll need to allow "Install unknown apps" for your file manager.
3. Press Home, pick **MOS**, then **Always**.
4. Long-press the clock, open **Settings › Permissions**, and turn on what you want:
   - **App locks (accessibility)**: needed for category locks. On Android 13+, a sideloaded app first
     needs Settings › Apps › MOS › ⋮ › *Allow restricted settings*.
   - **Usage access**: catches an app that was already open when its lock started.
   - **Calendar**: for the Next tile.
   - **Media (notification access)**: lets the media tile see and control what's playing. Nothing else is read.
   - **Notifications** and **Alarms**: the Pomodoro alert, on time, even in another app.
   - **Location**: approximate only, for the weather. Or type a city instead.

## Build

You need the Android SDK and a JDK 17+. Android Studio's bundled one works.

```bash
export JAVA_HOME=/opt/android-studio/jbr   # or your own JDK
./gradlew assembleRelease
```

The APK is written to `app/build/outputs/apk/release/app-release.apk`. It's signed with the debug key
so it installs directly.

## Code map

| File | What it does |
|---|---|
| `Store.kt` | Tasks, categories, schedules, Pomodoro, settings and unlocks. All of it is saved as JSON in SharedPreferences. |
| `System.kt` | The app list, icons, launching apps, calendar, usage stats and permission checks. |
| `BlockerService.kt` | Accessibility service, plus a 2-second usage poll. Covers locked apps with the unlock screen. |
| `BlockActivity.kt` | The unlock screen. |
| `PomoAlarm.kt` | Exact alarms, the tone, vibration and the notification when a phase ends. |
| `Media.kt` | Notification listener and media sessions for the media tile. |
| `Weather.kt` | Open-Meteo forecast, place lookup, coarse location. |
| `Sync.kt` | Task and focus-stats sync through tasks.json in a GitHub repo. |
| `tui/` | mos-tasks, the Rust terminal app. |
| `ui/` | The three panels, Settings, the task editor, sheets, and the shared tile kit (`Kit.kt`). |
