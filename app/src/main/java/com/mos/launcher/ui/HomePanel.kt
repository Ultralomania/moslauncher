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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mos.launcher.Pomodoro
import com.mos.launcher.Store
import com.mos.launcher.Sys
import com.mos.launcher.Tasks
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
        // Clock and date (tap: Clock app, long-press: launcher settings), weather on the right.
        Box(Modifier.fillMaxWidth().height(164.dp).clip(Shape).background(TileC)) {
            Column(
                Modifier.fillMaxSize().press({ Sys.openClock(ctx) }, { ui.settings = true }).padding(14.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Lbl("${t.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())} ${t.dayOfMonth} ${t.month.getDisplayName(TextStyle.FULL, Locale.getDefault())}")
                Txt("%02d:%02d".format(t.hour, t.minute), 92.sp, weight = FontWeight.Medium, num = true, spacing = (-3).sp, lineHeight = 88.sp, lines = 1)
            }
            WeatherBlock(Modifier.align(Alignment.BottomEnd))
        }

        Row(horizontalArrangement = Arrangement.spacedBy(Gap)) {
            NextEventTile(ui, Modifier.weight(1f).height(172.dp))
            PomodoroTile(now, Modifier.weight(1f).height(172.dp))
        }

        // Today's tasks, picked from the backlog in Focus. Tap to check one off.
        TodayTile(goFocus)

        // App tiles: icons only, no text. Locked apps dim and show their own countdown.
        val apps = Store.home.filter { p -> p !in Store.hidden && ui.apps.any { it.pkg == p } }
        if (apps.isEmpty()) {
            Tile(Modifier.fillMaxWidth().height(80.dp), arrangement = Arrangement.Center) {
                Txt("Long-press an app in Apps to pin it here.", 13.sp, Muted)
            }
        }
        Grid(apps) { pkg, mod ->
            val end = Store.lockEnd(pkg, now)
            val locked = end > 0
            Column(
                mod.height(80.dp).clip(Shape)
                    .background(if (locked) Color(0xFF0A0A0A) else TileC)
                    .border(1.dp, if (locked) Color(0xFF232323) else Color.Transparent, Shape)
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
                Txt(if (allowed) "Nothing scheduled" else "Calendar off", 15.sp, weight = FontWeight.SemiBold)
                Txt(if (allowed) "Tap to open your calendar." else "Tap to allow.", 12.sp, Muted)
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

@Composable
private fun PomodoroTile(now: Long, modifier: Modifier) {
    val p = Store.pomo
    val rem = Pomodoro.remaining(p, now)
    val len = Pomodoro.length(p.phase)
    Box(modifier.clip(Shape).background(TileC).press({ Pomodoro.toggle(System.currentTimeMillis()) })) {
        Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Lbl("Pomodoro · " + if (p.phase == "focus") "Focus" else "Break")
            Txt(fmt(rem.toLong()), 46.sp, weight = FontWeight.Medium, num = true, spacing = (-1.4).sp, lineHeight = 46.sp)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val todaySec = Pomodoro.daySec(LocalDate.now().toEpochDay(), now)
                Txt("Today ${dur(todaySec)} of ${dur(Store.cfg.goalMin * 60)}", 12.sp, if (todaySec >= Store.cfg.goalMin * 60) accent() else Color.White, num = true, lines = 1)
                Txt(if (p.running) "Running · tap to pause" else if (rem < len) "Paused · tap to resume" else "Tap to start", 12.sp, Muted, lines = 1)
            }
        }
        Box(
            Modifier.align(Alignment.BottomStart).fillMaxWidth((1f - rem.toFloat() / len).coerceIn(0f, 1f)).height(3.dp).background(accent())
        )
    }
}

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
private fun TodayTile(goFocus: () -> Unit) {
    val list = Tasks.todayList()
    val today = LocalDate.now().toEpochDay()
    val left = list.count { !it.second.done }
    Tile(Modifier.fillMaxWidth(), onClick = goFocus, arrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Lbl(if (list.isEmpty()) "Today" else "Today · $left left")
            if (list.isNotEmpty()) Lbl("${list.size - left} of ${list.size} done", if (left == 0) accent() else Muted)
        }
        if (list.isEmpty()) Txt("Nothing for today.", 15.sp, Muted, FontWeight.Medium)
        list.forEach { (folder, t) ->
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
private fun WeatherBlock(modifier: Modifier) {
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
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        when {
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
