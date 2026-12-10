# MOS launcher

A minimalist Android home screen: pure black, a 4-column tile grid, one accent colour. Tiles are
"liquid glass" by default (a faint frosted wash with a lit top rim, drawn with plain gradients, no blur);
Settings › Theme switches back to flat solid tiles. Settings › "Show app names in Apps" makes Apps icon-only.
Settings › "Swipe between tabs" off makes Home, Focus and Apps change only from the bottom tabs.
Accent: twelve swatches plus a Custom hue bar. Empty Home tiles show a single "–".
Settings › "Hide completed tasks in Focus" / "on Home" make ticked tasks disappear there once you switch tabs (until then you can untick a mis-tap). A locked app opens after a 30-second wait
(the bar fills left to right, then shrinks back right to left), with no sentence to type.
Kotlin + Jetpack Compose, minSdk 26 (Android 8), targetSdk 37.

## Panels (swipe, or tap the bottom tiles)

- **Home**: clock, date and battery % (orange while charging, red at 15% or less; tap opens your Clock app, long-press for Settings), the weather
  (place, condition, temperature, today's high/low; tap opens your weather app), the next calendar event
  (tap opens your calendar app), a media tile (what's playing, a seek bar with elapsed / total time (tap or drag to jump), previous / play-pause / next; tap the title to
  open the player),
  today's tasks as a checklist (tap to check off), and pinned apps as icon-only tiles.
- **Focus**: Pomodoro (a timer only, it locks nothing) with adjustable sessions: presets 25×4, 40×2,
  50×2, 90×1, or your own focus/break lengths and rounds. It logs focused time per day and shows today,
  this week, a daily goal, your streak of days that met the goal, and a Monday-to-Sunday bar chart. When a phase ends
  it plays a tone and vibrates (both set in Settings) and posts a notification if you're in another app.
  Then tasks in a folder tree
  (e.g. Logical Programming / Prolog / task): your backlog for the month. "+ New task" opens a full-screen
  window: the task's name, a folder (make new folders and subfolders right there), and an optional date
  and time from quick picks or Android's pickers. Long-press a task to edit, move or delete it there;
  long-press a folder to delete it. Typing `.d 22.12 .t 22:30` in the name still works as a shortcut.
  Tap "+ Today" to pick a task for today; tasks due today (or overdue) are on today's list on their own.
  Home lists them by time (09:15 above 20:00), untimed ones below. Unfinished picks carry over to the next day.
- **Apps**: search, then your categories as tile groups. Tap a category name to rename it or set its
  scheduled lock. Long-press an app to pin it to Home, move it to another category, or hide it. Hidden apps only show up in search (long-press one there to unhide it). Hiding takes an app out of its category, so it has no lock; an app can't be hidden while it is locked.

**Settings** (long-press the clock, or the Settings link at the bottom of Apps) holds everything in one
full-screen page: accent, icon style, status bar, Pomodoro session and daily goal, weather place, and
permissions. Back or Done closes it.

The status bar is hidden; swipe down from the top edge to see it and your notifications (toggle in settings).

A locked app's tile dims and shows that app's own countdown. Opening it shows the unlock screen:
wait 30 seconds while the bar fills and drains back, then open it for 5 minutes.
While a category is locked, its schedule can't be changed and its apps can't be moved out.

With gesture navigation an edge swipe is Android's Back gesture. In the launcher it turns the page the
way your finger moved (from the right edge to the next panel, from the left edge to the previous one),
so it never throws you to Home mid-swipe. Back from the button does nothing. Home returns to the Home panel.

Weather comes from Open-Meteo (free, no key) every 30 minutes, using coarse location or a place you type
under Settings › Weather. Long-press the weather to refresh it.

The Apps search box only takes focus when you tap it, so the keyboard doesn't pop up when you come back from an app.

## Build

```bash
export JAVA_HOME=/opt/android-studio/jbr
./gradlew assembleRelease
```

The APK lands in `app/build/outputs/apk/release/app-release.apk` (signed with the debug key so it installs directly).

## Install on a phone

1. On the phone: Settings › About phone › tap **Build number** 7 times, then Settings › System ›
   Developer options › turn on **USB debugging**.
2. Plug the phone in, accept the "Allow USB debugging" prompt, then:
   ```bash
   ~/Android/Sdk/platform-tools/adb install -r app/build/outputs/apk/release/app-release.apk
   ```
   (Without a cable: copy the APK to the phone and open it; allow "Install unknown apps" for your file manager.)
3. Press Home and pick **MOS**, then **Always**. Or long-press the clock › Settings › Permissions › Default home app.
4. Long-press the clock tile to open Settings and turn on the rest under Permissions:
   - **App locks (accessibility)**: Settings › Accessibility › MOS app locks › on. On Android 13+ a sideloaded
     app first needs Settings › Apps › MOS › ⋮ › **Allow restricted settings**.
   - **Usage access**: lets MOS catch an app that was already open when its lock started.
   - **Calendar**: for the Next tile (or just tap the tile).
   - **Media (notification access)**: lets the media tile see and control what's playing. Nothing else is read.
   - **Notifications** and **Alarms**: the Pomodoro alert when a phase ends, on time, even in another app.
   - **Location (weather)**: approximate location only. Or type a city under Settings › Weather instead.

## Code map

- `Store.kt`: tasks, categories, schedules, Pomodoro and unlocks; saved in SharedPreferences.
- `System.kt`: app list, icons, launching, calendar (CalendarProvider), UsageStats, permission checks.
- `BlockerService.kt`: accessibility service plus a 2-second UsageStats poll; covers locked apps.
- `BlockActivity.kt`: the unlock screen.
- `Weather.kt`: Open-Meteo forecast and place lookup, coarse location, opening the weather app.
- `ui/`: the three panels, sheets and the shared tile kit.
