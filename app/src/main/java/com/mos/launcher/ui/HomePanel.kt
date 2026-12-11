package com.mos.launcher.ui

import android.content.Intent
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.rememberCoroutineScope
import com.mos.launcher.Weather
import kotlinx.coroutines.launch
import android.provider.AlarmClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mos.launcher.Pomodoro
import com.mos.launcher.Store
import com.mos.launcher.Calories
import com.mos.launcher.Sys
import com.mos.launcher.Tasks
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import kotlinx.coroutines.delay
import com.mos.launcher.TaskNode
import com.mos.launcher.hm
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun HomePanel(ui: Ui, goFocus: () -> Unit) {
    val ctx = LocalContext.current
    val now = ui.now
    val t = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
    var actionsFor by remember { mutableStateOf<String?>(null) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(Gap),
    ) {
        // Clock and date (tap: Clock app, long-press: launcher settings) with weather. When MosCal is
        // installed, the clock shrinks and a calorie wheel sits beside it.
        val cal = Calories.today.takeIf { Store.calWheel }
        if (cal == null) ClockTile(ui, t, compact = false, Modifier.fillMaxWidth())
        else Row(horizontalArrangement = Arrangement.spacedBy(Gap)) {
            ClockTile(ui, t, compact = true, Modifier.weight(0.6f))
            CalorieTile(cal, Modifier.weight(0.4f))
        }

        Row(horizontalArrangement = Arrangement.spacedBy(Gap)) {
            NextEventTile(ui, Modifier.weight(1f).height(172.dp))
            MediaTile(Modifier.weight(1f).height(172.dp))
        }

        // Today's tasks, picked from the backlog in Focus. Tap to check one off.
        val syncScope = rememberCoroutineScope()
        // Long-press Today to sync tasks with the laptop (once Settings › Sync is set up).
        TodayTile(t.toLocalDate().toEpochDay(), goFocus, onSync = if (Store.syncRepo.isNotBlank() && Store.syncToken.isNotBlank()) {
            { ui.say("Syncing…", 20_000); ui.sync(syncScope) }
        } else null, syncing = ui.syncing)

        // App tiles: icons only, no text. Locked apps dim and show their own countdown.
        val apps = Store.home.filter { p -> p !in Store.hidden && ui.apps.any { it.pkg == p } }
        if (apps.isEmpty()) {
            Tile(Modifier.fillMaxWidth().height(80.dp), arrangement = Arrangement.Center) {
                Empty()
            }
        }
        Grid(apps) { pkg, mod ->
            val end = Store.lockEnd(pkg, now)
            val locked = end > 0
            Column(
                mod.height(80.dp)
                    .surface(if (locked) Color(0xFF0A0A0A) else TileC, SmallShape)
                    .border(1.dp, if (locked) Color(0xFF232323) else Color.Transparent, SmallShape)
                    .press({ Sys.launch(ctx, pkg) }, { actionsFor = pkg }),
                verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                AppIcon(pkg, 32.dp, if (locked) 0.35f else 1f)
                if (locked) Txt(countdown(end, now), 10.sp, Color(0xFF9A9A9A), num = true)
            }
        }
    }

    actionsFor?.let { p -> AppActionsSheet(ui, p) { actionsFor = null } }
}

@Composable
private fun NextEventTile(ui: Ui, modifier: Modifier) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val now = ui.now
    val next = ui.events.firstOrNull { !it.allDay && it.end > now }
    val allowed = Sys.hasCalendar(ctx)
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) scope.launch { ui.reloadEvents(ctx) }
    }
    // Tap opens the phone's calendar (at the next event's day), or asks for calendar access first.
    Tile(modifier, onClick = {
        if (allowed) Sys.openCalendar(ctx, next?.begin ?: now) else ask.launch(Manifest.permission.READ_CALENDAR)
    }) {
        if (next == null) {
            Lbl("Next")
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (allowed) Empty()
                else {
                    Txt("Calendar off", 15.sp, weight = FontWeight.SemiBold)
                    Txt("Tap to allow.", 12.sp, Muted)
                }
            }
        } else {
            val zone = ZoneId.systemDefault()
            val start = Instant.ofEpochMilli(next.begin).atZone(zone)
            val mins = (next.begin - now) / 60_000
            val sameDay = start.toLocalDate() == LocalDate.now(zone)
            val whenText = when {
                next.begin <= now -> "now"
                !sameDay && start.toLocalDate() == LocalDate.now(zone).plusDays(1) -> "tomorrow"
                !sameDay -> start.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())
                mins >= 60 -> "in ${mins / 60} h %02d m".format(mins % 60)
                else -> "in ${mins + 1} min"
            }
            Lbl("Next · $whenText")
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Txt("%02d:%02d".format(start.hour, start.minute), 32.sp, weight = FontWeight.Medium, num = true)
                Txt(next.title, 15.sp, weight = FontWeight.SemiBold, lines = 2)
                if (next.location.isNotBlank()) Txt(next.location, 12.sp, Muted, lines = 1)
            }
        }
    }
}

/** What's playing, with previous / play-pause / next. Tap the text to open the player. */
@Composable
private fun MediaTile(modifier: Modifier) {
    val ctx = LocalContext.current
    val np = com.mos.launcher.Media.now
    // Redraw the time and bar twice a second while playing. (Passing the launcher's clock in as an
    // unused parameter didn't work: Compose ignores unused parameters when deciding what to redraw.)
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(np?.playing) { while (np?.playing == true) { delay(500); tick++ } }
    if (tick < 0) return // reads tick, so this tile redraws on each one
    val allowed = com.mos.launcher.Media.allowed(ctx)
    // Nothing playing: the whole tile opens Spotify (or asks for notification access first).
    val emptyTap: (() -> Unit)? = when {
        !allowed -> { { Sys.openSettings(ctx, android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) } }
        np == null -> { { ctx.packageManager.getLaunchIntentForPackage("com.spotify.music")?.let { ctx.startActivity(it) } } }
        else -> null
    }
    Column(
        modifier.surface().clip(Shape).press(emptyTap).padding(14.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        if (!allowed || np == null) {
            Lbl("Media")
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (allowed) Empty()
                else {
                    Txt("Media off", 15.sp, weight = FontWeight.SemiBold)
                    Txt("Tap to allow notification access.", 12.sp, Muted)
                }
            }
            return@Column
        }
        Row(
            Modifier.fillMaxWidth().press({ com.mos.launcher.Media.open(ctx) }),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            np.art?.let { bmp ->
                androidx.compose.foundation.Image(
                    bmp.asImageBitmap(), null,
                    Modifier.size(44.dp).clip(SmallShape),
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    colorFilter = if (Store.mono) ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }) else null,
                )
            }
            Column(Modifier.weight(1f)) {
                Lbl(if (np.playing) "Playing" else "Paused", if (np.playing) accent() else Muted)
                Txt(np.title, 15.sp, weight = FontWeight.SemiBold, lines = 1)
                if (np.artist.isNotBlank()) Txt(np.artist, 12.sp, Muted, lines = 1)
            }
        }
        // Where in the track you are. Tap or drag the bar to jump (when the player allows seeking).
        if (np.duration > 0) {
            var drag by remember { mutableStateOf<Float?>(null) }
            // After a seek, show the target until the player reports the new position.
            var held by remember { mutableStateOf<Pair<Long, Long>?>(null) } // position to show, until (uptime)
            val h = held?.takeIf { android.os.SystemClock.uptimeMillis() < it.second }
            val pos = drag?.let { (it * np.duration).toLong() } ?: h?.first ?: np.positionNow()
            fun seekTo(f: Float) {
                val ms = (f.coerceIn(0f, 1f) * np.duration).toLong()
                com.mos.launcher.Media.seek(ms)
                held = ms to android.os.SystemClock.uptimeMillis() + 1500
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                var width by remember { mutableStateOf(1) }
                val seekable = if (!np.canSeek) Modifier else Modifier
                    .pointerInput(np.duration) {
                        detectTapGestures { o -> seekTo(o.x / width) }
                    }
                    .pointerInput(np.duration) {
                        // Consumes the horizontal drag, so dragging the bar doesn't turn the page.
                        detectHorizontalDragGestures(
                            onDragStart = { o -> drag = (o.x / width).coerceIn(0f, 1f) },
                            onDragEnd = { drag?.let(::seekTo); drag = null },
                            onDragCancel = { drag = null },
                        ) { change, dx ->
                            change.consume()
                            drag = ((drag ?: 0f) + dx / width).coerceIn(0f, 1f)
                        }
                    }
                // A 20dp-tall touch area around a thin bar.
                Box(
                    Modifier.fillMaxWidth().height(if (np.canSeek) 20.dp else 6.dp)
                        .onSizeChanged { width = it.width.coerceAtLeast(1) }.then(seekable),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Box(Modifier.fillMaxWidth().height(if (drag != null) 6.dp else 3.dp).clip(Shape).background(Raised)) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth((pos.toFloat() / np.duration).coerceIn(0f, 1f)).background(if (np.playing || drag != null) accent() else Muted))
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Txt(clock(pos), 10.sp, Muted, num = true)
                    Txt(clock(np.duration), 10.sp, Muted, num = true)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Gap)) {
            MediaBtn(P.PREV, Modifier.weight(1f)) { com.mos.launcher.Media.previous() }
            MediaBtn(if (np.playing) P.PAUSE else P.PLAY, Modifier.weight(1f), main = true) { com.mos.launcher.Media.playPause() }
            MediaBtn(P.NEXT, Modifier.weight(1f)) { com.mos.launcher.Media.next() }
        }
    }
}

/** 83000 ms -> "1:23", an hour or more -> "1:02:03". */
private fun clock(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

@Composable
private fun MediaBtn(path: String, modifier: Modifier, main: Boolean = false, onClick: () -> Unit) = Box(
    modifier.height(40.dp).surface(if (main) Color.White else Raised, SmallShape).press(onClick),
    contentAlignment = Alignment.Center,
) { Ico(path, 18.dp, if (main) Color.Black else Color.White, 2.2f) }

/** "due 22.12 22:30", or "due 22.12" without a time. */
fun dueText(t: TaskNode, @Suppress("UNUSED_PARAMETER") today: Long): String {
    val due = t.due ?: return ""
    val d = LocalDate.ofEpochDay(due)
    return "due %02d.%02d".format(d.dayOfMonth, d.monthValue) + (t.dueMin?.let { " ${hm(it)}" } ?: "")
}

fun dueLabel(due: Long, today: Long): String {
    val diff = due - today
    val d = LocalDate.ofEpochDay(due)
    return when {
        diff < 0 -> "Overdue ${-diff}d"
        diff == 0L -> "Today"
        diff == 1L -> "Tomorrow"
        diff < 7 -> d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()) + " " + d.dayOfMonth
        else -> "${d.dayOfMonth} " + d.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())
    }
}

@Composable
private fun TodayTile(today: Long, goFocus: () -> Unit, onSync: (() -> Unit)?, syncing: Boolean) {
    // [today] comes from the launcher's clock, so the list redraws when the date changes:
    // tasks finished yesterday drop off at midnight, even if Home stays open.
    val list = Tasks.todayList(today)
    val left = list.count { !it.second.done }
    Tile(Modifier.fillMaxWidth(), onClick = goFocus, onLong = onSync, arrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Lbl((if (list.isEmpty()) "Today" else "Today · $left left") + if (syncing) " · syncing" else "")
            if (list.isNotEmpty()) Lbl("${list.size - left} of ${list.size} done", if (left == 0) accent() else Muted)
        }
        val shown = if (Store.hideDoneHome) list.filter { !Tasks.hidden(it.second) } else list
        if (shown.isEmpty()) Empty()
        shown.forEach { (folder, t) ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 36.dp).press({ Tasks.toggleDone(t.id) }),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(18.dp).clip(Shape)
                        .background(if (t.done) Color.White else Color.Transparent)
                        .border(1.5.dp, if (t.done) Color.White else Color(0xFF5A5A5A), Shape),
                    contentAlignment = Alignment.Center,
                ) { if (t.done) Ico(P.CHECK, 12.dp, Color.Black, 3f) }
                Column(Modifier.weight(1f)) {
                    Txt(t.name, 15.sp, if (t.done) Muted else Color.White, FontWeight.Medium, lines = 1, strike = t.done)
                    if (folder.isNotEmpty()) Txt(folder, 11.sp, Muted, lines = 1)
                }
                t.due?.let { due ->
                    if (!t.done) Txt(dueText(t, today), 11.sp, if (due <= today) accent() else Muted, num = true, lines = 1)
                }
            }
        }
    }
}

/** Temperature, condition, high and low. Tap: the phone's weather app. Long-press: refresh. */
@Composable
private fun ClockTile(ui: Ui, t: java.time.ZonedDateTime, compact: Boolean, modifier: Modifier) {
    val ctx = LocalContext.current
    Box(modifier.height(164.dp).surface()) {
        Column(
            Modifier.fillMaxSize().press({ Sys.openClock(ctx) }, { ui.settings = true }).padding(14.dp),
            verticalArrangement = if (compact) Arrangement.Top else Arrangement.SpaceBetween,
        ) {
            Lbl("${t.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())} ${t.dayOfMonth} ${t.month.getDisplayName(TextStyle.FULL, Locale.getDefault())}",
                modifier = if (compact) Modifier.padding(end = 58.dp) else Modifier)
            if (compact) Txt("%02d:%02d".format(t.hour, t.minute), 64.sp, weight = FontWeight.Medium, num = true, spacing = (-2).sp, lineHeight = 70.sp, lines = 1, modifier = Modifier.padding(top = 6.dp))
            else Txt("%02d:%02d".format(t.hour, t.minute), 92.sp, weight = FontWeight.Medium, num = true, spacing = (-3).sp, lineHeight = 88.sp, lines = 1)
        }
        WeatherBlock(Modifier.align(Alignment.BottomEnd).then(if (compact) Modifier.fillMaxWidth() else Modifier), compact)
        // Battery, top right: a bolt and the accent colour while charging, red when low.
        if (ui.battery >= 0) {
            val c = if (ui.charging) accent() else if (ui.battery <= 15) Color(0xFFE5484D) else Color.White
            Row(
                Modifier.align(Alignment.TopEnd).padding(top = if (compact) 11.dp else 10.dp, end = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (ui.charging) Ico(P.BOLT, if (compact) 13.dp else 18.dp, c, 2f)
                Txt("${ui.battery}%", if (compact) 15.sp else 26.sp, c, FontWeight.Medium, num = true, lines = 1)
            }
        }
    }
}

/** Today's calories from MosCal as a ring: eaten against the goal; tap opens MosCal. */
@Composable
private fun CalorieTile(cal: Calories.Today, modifier: Modifier) {
    val ctx = LocalContext.current
    val goal = cal.goal.coerceAtLeast(1)
    val over = cal.eaten > goal
    val ring = if (over) Color(0xFFE5484D) else accent()
    val left = cal.left
    Box(
        modifier.height(164.dp).surface().clip(Shape)
            .press({ ctx.packageManager.getLaunchIntentForPackage(Calories.PKG)?.let { ctx.startActivity(it) } })
            .padding(14.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Lbl("kcal")
            Lbl(if (over) "${-left} over" else "$left left", ring)
        }
        Box(Modifier.align(Alignment.BottomCenter).size(112.dp), contentAlignment = Alignment.Center) {
            val track = Color.White.copy(alpha = 0.12f)
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                val w = 9.dp.toPx()
                val st = androidx.compose.ui.graphics.drawscope.Stroke(w, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                val inset = w / 2
                val sz = androidx.compose.ui.geometry.Size(size.width - w, size.height - w)
                val tl = androidx.compose.ui.geometry.Offset(inset, inset)
                drawArc(track, 0f, 360f, false, tl, sz, style = androidx.compose.ui.graphics.drawscope.Stroke(w))
                val sweep = 360f * (cal.eaten.toFloat() / goal).coerceIn(0f, 1f)
                if (sweep > 0f) drawArc(ring, -90f, sweep, false, tl, sz, style = st)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Txt("%,d".format(cal.kcal), 24.sp, weight = FontWeight.SemiBold, num = true, lines = 1)
                Txt("of %,d".format(cal.goal), 11.sp, Muted, num = true, lines = 1)
            }
        }
    }
}

@Composable
private fun WeatherBlock(modifier: Modifier, compact: Boolean = false) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) scope.launch { Weather.refresh(ctx, force = true) }
    }
    val wx = Weather.now
    Column(
        modifier.clip(Shape)
            .press(
                {
                    if (!Weather.ready(ctx)) ask.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                    else if (!Weather.openApp(ctx)) scope.launch { Weather.refresh(ctx, force = true) }
                },
                { scope.launch { Weather.refresh(ctx, force = true) } },
            )
            .padding(14.dp),
        horizontalAlignment = if (compact) Alignment.Start else Alignment.End,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        when {
            compact -> Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    !Weather.ready(ctx) -> Txt("Tap for weather", 12.sp, Muted, lines = 1)
                    wx == null -> Txt("—°", 18.sp, Muted, FontWeight.Medium)
                    else -> {
                        Txt("${wx.temp}°", 18.sp, weight = FontWeight.SemiBold, num = true, lines = 1)
                        Txt(listOf(Weather.describe(wx.code), "H ${wx.hi}° L ${wx.lo}°").filter { it.isNotBlank() }.joinToString(" · "),
                            11.sp, Muted, num = true, lines = 1, modifier = Modifier.padding(bottom = 2.dp))
                    }
                }
            }
            !Weather.ready(ctx) -> {
                Txt("Weather", 13.sp, weight = FontWeight.Medium)
                Txt("Tap to allow location", 11.sp, Muted)
            }
            wx == null -> Txt("—°", 40.sp, Muted, FontWeight.Medium)
            else -> {
                Txt(listOf(wx.place, Weather.describe(wx.code)).filter { it.isNotBlank() }.joinToString(" · "), 11.sp, Muted, lines = 1, modifier = Modifier.widthIn(max = 130.dp))
                Txt("${wx.temp}°", 40.sp, weight = FontWeight.Medium, num = true, lineHeight = 40.sp, lines = 1)
                Txt("H ${wx.hi}°  L ${wx.lo}°", 12.sp, Muted, num = true, lines = 1)
            }
        }
    }
}

/** What an empty Home tile shows: a single dash, nothing else. */
@Composable
private fun Empty() = Txt("–", 32.sp, Muted, FontWeight.Medium)
