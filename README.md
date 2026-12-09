# MOS launcher

A minimalist Android home screen: pure black, a 4-column tile grid, one accent colour.
Kotlin + Jetpack Compose, minSdk 26 (Android 8), targetSdk 37.

## Panels (swipe, or tap the bottom tiles)

- **Home**: clock and date (tap opens your Clock app, long-press for launcher settings), the weather
  (place, condition, temperature, today's high/low; tap opens your weather app), next calendar event,
  Pomodoro tile, today's tasks as a checklist (tap to check off), and pinned apps as icon-only tiles.
- **Focus**: Pomodoro (a timer only, it locks nothing) with adjustable sessions: presets 25×4, 40×2,
  50×2, 90×1, or your own focus/break lengths and rounds. It logs focused time per day and shows today,
  this week, a daily goal, your streak of days that met the goal, and a Monday-to-Sunday bar chart.
  Then tasks in a folder tree
  (e.g. Logical Programming / Prolog / task) with deadlines: your backlog for the month. Tap "+ Today"
  on a task to pick it for today; unfinished picks carry over to the next day. and a 5-day agenda from the phone's calendar.
- **Apps**: search, then your categories as tile groups. Tap a category name to rename it or set its
  scheduled lock. Long-press an app to pin it to Home, move it to another category, or hide it. Hidden apps only show up in search (long-press one there to unhide it), and they still follow their category's lock.

The status bar is hidden; swipe down from the top edge to see it and your notifications (toggle in settings).

A locked app's tile dims and shows that app's own countdown. Opening it shows the unlock screen:
wait 15 seconds, then type "I am choosing to break my focus" to open it for 5 minutes.
While a category is locked, its schedule can't be changed and its apps can't be moved out.

With gesture navigation an edge swipe is Android's Back gesture. In the launcher it turns the page the
way your finger moved (from the right edge to the next panel, from the left edge to the previous one),
so it never throws you to Home mid-swipe. Back from the button does nothing. Home returns to the Home panel.

Weather comes from Open-Meteo (free, no key) every 30 minutes, using coarse location or a place you type
under settings › Weather place. Long-press the weather to refresh it.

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
3. Press Home and pick **MOS**, then **Always**. Or long-press the clock › Permissions › Default home app.
4. Long-press the clock tile and turn on the rest:
   - **App locks (accessibility)**: Settings › Accessibility › MOS app locks › on. On Android 13+ a sideloaded
     app first needs Settings › Apps › MOS › ⋮ › **Allow restricted settings**.
   - **Usage access**: lets MOS catch an app that was already open when its lock started.
   - **Calendar**: for the agenda and the next-event tile.
   - **Location (weather)**: approximate location only. Or type a city under Weather place instead.

## Code map

- `Store.kt`: tasks, categories, schedules, Pomodoro and unlocks; saved in SharedPreferences.
- `System.kt`: app list, icons, launching, calendar (CalendarProvider), UsageStats, permission checks.
- `BlockerService.kt`: accessibility service plus a 2-second UsageStats poll; covers locked apps.
- `BlockActivity.kt`: the unlock screen.
- `Weather.kt`: Open-Meteo forecast and place lookup, coarse location, opening the weather app.
- `ui/`: the three panels, sheets and the shared tile kit.
