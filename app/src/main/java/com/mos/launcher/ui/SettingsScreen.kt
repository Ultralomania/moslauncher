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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.toArgb
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.media.RingtoneManager
import android.os.Build
import com.mos.launcher.ACCENTS
import com.mos.launcher.Media
import com.mos.launcher.PomoAlarm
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
                Txt("Accent", 14.sp)
                // Twelve swatches in two rows, then a hue bar for any other colour.
                ACCENTS.chunked(6).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        row.forEach { a ->
                            Box(
                                Modifier.size(40.dp).clip(CircleShape).background(Color(a))
                                    .border(2.dp, if (Store.accent == a) Color.White else Color.Transparent, CircleShape)
                                    .press({ Store.putAccent(a) })
                            )
                        }
                    }
                }
                HueBar()
                Toggle("Monochrome icons", Store.mono) { Store.putMono(!Store.mono) }
                Toggle("Hide status bar", Store.hideStatus) { Store.putHideStatus(!Store.hideStatus) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Txt("Theme", 14.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                        listOf("Glass" to true, "Solid" to false).forEach { (label, v) ->
                            val on = Store.glass == v
                            Btn(label, Modifier.width(72.dp), height = 36.dp, size = 13.sp,
                                bg = if (on) Color.White else Raised, fg = if (on) Color.Black else Color.White) { Store.putGlass(v) }
                        }
                    }
                }
                Toggle("Show app names in Apps", Store.appNames) { Store.putAppNames(!Store.appNames) }
                Toggle("Swipe between tabs", Store.swipeTabs) { Store.putSwipeTabs(!Store.swipeTabs) }
                Toggle("Hide completed tasks in Focus", Store.hideDone) { Store.putHideDone(!Store.hideDone) }
                Toggle("Hide completed tasks on Home", Store.hideDoneHome) { Store.putHideDoneHome(!Store.hideDoneHome) }
                Toggle("Calorie wheel from MosCal", Store.calWheel) { Store.putCalWheel(!Store.calWheel) }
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
                Toggle("Sound when a phase ends", Store.pomoSound) { Store.putPomoSound(!Store.pomoSound) }
                if (Store.pomoSound) {
                    val pickTone = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
                        @Suppress("DEPRECATION")
                        val uri = res.data?.getParcelableExtra<android.net.Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
                        if (res.resultCode == android.app.Activity.RESULT_OK) Store.putPomoTone(uri?.toString() ?: "")
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Txt("Tone", 14.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                            Btn("Test", height = 36.dp, size = 13.sp) { PomoAlarm.playTone(ctx) }
                            Btn(PomoAlarm.toneName(ctx), height = 36.dp, size = 13.sp) {
                                pickTone.launch(
                                    android.content.Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                                        .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_NOTIFICATION or RingtoneManager.TYPE_ALARM)
                                        .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                                        .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                                        .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, PomoAlarm.toneUri())
                                )
                            }
                        }
                    }
                }
                Toggle("Vibrate when a phase ends", Store.pomoVibrate) { Store.putPomoVibrate(!Store.pomoVibrate) }
            }

            Section("Sync") {
                // Tasks sync with the laptop TUI through tasks.json in a private GitHub repo.
                var repo by remember { mutableStateOf(Store.syncRepo) }
                var token by remember { mutableStateOf(Store.syncToken) }
                val changed = repo.trim() != Store.syncRepo || token.trim() != Store.syncToken
                Field(repo, { repo = it }, "github.com/you/tasks-repo", Modifier.fillMaxWidth(),
                    keyboard = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri, autoCorrectEnabled = false,
                        capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.None,
                        imeAction = androidx.compose.ui.text.input.ImeAction.Next,
                    ))
                Field(token, { token = it }, "Token (Contents: read and write)", Modifier.fillMaxWidth(), password = true,
                    keyboard = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Password,
                        imeAction = androidx.compose.ui.text.input.ImeAction.Done,
                    ))
                Row(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                    Btn(if (changed) "Save" else "Saved", Modifier.weight(1f), enabled = changed) {
                        focus.clearFocus(true); Store.putSync(repo, token)
                    }
                    val canSync = !ui.syncing && !changed && Store.syncRepo.isNotBlank() && Store.syncToken.isNotBlank()
                    Btn(if (ui.syncing) "Syncing…" else "Sync now", Modifier.weight(1f), bg = if (canSync) accent() else Raised,
                        fg = if (canSync) Color.Black else Muted, weight = FontWeight.SemiBold, enabled = canSync) {
                        ui.sync(scope)
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Txt("Auto sync", 14.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                        listOf(0 to "Off", 15 to "15m", 30 to "30m", 60 to "1h").forEach { (m, label) ->
                            val on = Store.syncEvery == m
                            Btn(label, Modifier.width(52.dp), height = 36.dp, size = 13.sp,
                                bg = if (on) Color.White else Raised, fg = if (on) Color.Black else Color.White) { Store.putSyncEvery(m) }
                        }
                    }
                }
                Txt(
                    if (Store.lastSync > 0) "Last synced " + java.text.SimpleDateFormat("d MMM, HH:mm", java.util.Locale.getDefault()).format(java.util.Date(Store.lastSync))
                    else "The newest edit of each task wins. Sync by hand: the Sync button in Focus, or long-press Today.",
                    12.sp, Muted,
                )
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
                PermRow("Media (notification access)", Media.allowed(ctx)) { Sys.openSettings(ctx, Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) }
                val askNote = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
                if (Build.VERSION.SDK_INT >= 33) PermRow("Notifications (Pomodoro)", PomoAlarm.canNotify(ctx)) { askNote.launch(Manifest.permission.POST_NOTIFICATIONS) }
                if (Build.VERSION.SDK_INT >= 31) PermRow("Alarms (on-time Pomodoro)", PomoAlarm.canExact(ctx)) {
                    runCatching {
                        ctx.startActivity(
                            android.content.Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, android.net.Uri.parse("package:" + ctx.packageName))
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }
            }
        }
    }
}

private val Hues = Brush.horizontalGradient((0..6).map { Color.hsv(it * 60f % 360f, 0.8f, 1f) })

/** Drag or tap along the rainbow to pick any accent. */
@Composable
private fun HueBar() {
    fun pick(x: Float, w: Int, keep: Boolean) {
        val h = (x / w).coerceIn(0f, 0.999f) * 360f
        Store.putAccent(Color.hsv(h, 0.8f, 1f).toArgb().toLong() and 0xFFFFFFFFL, keep)
    }
    Box(
        Modifier.fillMaxWidth().height(36.dp).clip(SmallShape).background(Hues)
            .pointerInput(Unit) { detectTapGestures { pick(it.x, size.width, true) } }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(onDragEnd = { Store.putAccent(Store.accent) }) { change, _ ->
                    change.consume(); pick(change.position.x, size.width, false)
                }
            },
        contentAlignment = Alignment.Center,
    ) { Txt("Custom", 12.sp, Color.Black, FontWeight.SemiBold) }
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
