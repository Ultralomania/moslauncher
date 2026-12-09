package com.mos.launcher.ui

import android.Manifest
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mos.launcher.ACCENTS
import com.mos.launcher.PRESETS
import com.mos.launcher.Pomodoro
import com.mos.launcher.Store
import com.mos.launcher.Sys
import com.mos.launcher.Weather
import kotlinx.coroutines.launch

/**
 * Every launcher setting in one place: look, Pomodoro, weather and permissions.
 * Opened by long-pressing the clock, or from the bottom of Apps. Back or Done closes it.
 */
@Composable
fun SettingsScreen(ui: Ui, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    @Suppress("UNUSED_VARIABLE") val tick = ui.now // re-check permissions after returning from Android settings
    BackHandler { onClose() }

    // pointerInput keeps touches from reaching the panels underneath.
    Column(Modifier.fillMaxSize().background(Bg).pointerInput(Unit) {}) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 16.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Txt("Settings", 22.sp, weight = FontWeight.SemiBold)
            Btn("Done", height = 40.dp, size = 13.sp, bg = accent(), fg = Color.Black, weight = FontWeight.SemiBold) { onClose() }
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(Gap),
        ) {
            Section("Look") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Txt("Accent", 14.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ACCENTS.forEach { a ->
                            Box(
                                Modifier.size(30.dp).clip(CircleShape).background(Color(a))
                                    .border(2.dp, if (Store.accent == a) Color.White else Color.Transparent, CircleShape)
                                    .press({ Store.putAccent(a) })
                            )
                        }
                    }
                }
                Toggle("Monochrome icons", Store.mono) { Store.putMono(!Store.mono) }
                Toggle("Hide status bar", Store.hideStatus) { Store.putHideStatus(!Store.hideStatus) }
            }

            Section("Pomodoro") {
                val c = Store.cfg
                Row(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                    PRESETS.forEach { pr ->
                        val on = c.focusMin == pr.focusMin && c.breakMin == pr.breakMin && c.rounds == pr.rounds
                        Btn(
                            "${pr.focusMin}×${pr.rounds}", Modifier.weight(1f), height = 40.dp, size = 13.sp,
                            bg = if (on) Color.White else Raised, fg = if (on) Color.Black else Color.White,
                        ) { Pomodoro.apply(pr.copy(goalMin = c.goalMin)) }
                    }
                }
                Stepper("Focus", "${c.focusMin} min") { d -> Pomodoro.apply(c.copy(focusMin = (c.focusMin + d * 5).coerceIn(5, 180))) }
                Stepper("Break", "${c.breakMin} min") { d -> Pomodoro.apply(c.copy(breakMin = (c.breakMin + d).coerceIn(1, 60))) }
                Stepper("Rounds", "${c.rounds}") { d -> Pomodoro.apply(c.copy(rounds = (c.rounds + d).coerceIn(1, 12))) }
                Stepper("Daily goal", dur(c.goalMin * 60)) { d -> Pomodoro.apply(c.copy(goalMin = (c.goalMin + d * 15).coerceIn(15, 960))) }
                if (Store.pomo.running) Txt("New lengths start with the next phase.", 12.sp, Muted)
            }

            Section("Weather") {
                var city by remember { mutableStateOf(Weather.city(ctx)) }
                var note by remember { mutableStateOf("") }
                val setCity: () -> Unit = {
                    focus.clearFocus(true)
                    scope.launch {
                        val ok = Weather.setCity(ctx, city)
                        city = Weather.city(ctx)
                        note = if (!ok) "Couldn't find that place." else if (city.isEmpty()) "Using your location." else "Weather for $city."
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Gap), verticalAlignment = Alignment.CenterVertically) {
                    Field(city, { city = it }, "Use my location", Modifier.weight(1f), onDone = setCity)
                    Btn("Set", height = 44.dp, size = 13.sp, onClick = setCity)
                }
                Txt(note.ifEmpty { "Leave empty to use your approximate location." }, 12.sp, Muted)
            }

            Section("Permissions") {
                val askCal = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
                    if (ok) scope.launch { ui.reloadEvents(ctx) }
                }
                val askLoc = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
                    if (ok) scope.launch { Weather.refresh(ctx, force = true) }
                }
                PermRow("Default home app", Sys.isDefaultHome(ctx)) { Sys.openSettings(ctx, Settings.ACTION_HOME_SETTINGS) }
                PermRow("App locks (accessibility)", Sys.hasBlocker(ctx)) { Sys.openSettings(ctx, Settings.ACTION_ACCESSIBILITY_SETTINGS) }
                PermRow("Usage access", Sys.hasUsageAccess(ctx)) { Sys.openSettings(ctx, Settings.ACTION_USAGE_ACCESS_SETTINGS) }
                PermRow("Calendar", Sys.hasCalendar(ctx)) { askCal.launch(Manifest.permission.READ_CALENDAR) }
                PermRow("Location (weather)", Weather.hasPermission(ctx)) { askLoc.launch(Manifest.permission.ACCESS_COARSE_LOCATION) }
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) =
    Tile(Modifier.fillMaxWidth(), pad = 16.dp, arrangement = Arrangement.spacedBy(12.dp)) {
        Lbl(title)
        content()
    }

@Composable
private fun Toggle(label: String, on: Boolean, flip: () -> Unit) = Row(
    Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
) {
    Txt(label, 14.sp)
    Btn(if (on) "On" else "Off", Modifier.width(64.dp), height = 36.dp, size = 13.sp,
        bg = if (on) Color.White else Raised, fg = if (on) Color.Black else Color.White, onClick = flip)
}

@Composable
private fun Stepper(label: String, value: String, step: (Int) -> Unit) = Row(
    Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(Gap),
    verticalAlignment = Alignment.CenterVertically,
) {
    Txt(label, 14.sp, modifier = Modifier.weight(1f))
    Btn("−", Modifier.width(44.dp), height = 40.dp, size = 18.sp) { step(-1) }
    Box(Modifier.width(76.dp), contentAlignment = Alignment.Center) { Txt(value, 15.sp, weight = FontWeight.Medium, num = true, lines = 1) }
    Btn("+", Modifier.width(44.dp), height = 40.dp, size = 18.sp) { step(1) }
}

@Composable
private fun PermRow(label: String, ok: Boolean, fix: () -> Unit) = Row(
    Modifier.fillMaxWidth().height(40.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
) {
    Txt(label, 14.sp, modifier = Modifier.weight(1f))
    if (ok) Txt("On", 13.sp, Muted) else Btn("Turn on", height = 36.dp, size = 13.sp, bg = Raised, onClick = fix)
}
