package com.mos.launcher.ui

import android.Manifest
import android.app.TimePickerDialog
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mos.launcher.ACCENTS
import com.mos.launcher.Category
import com.mos.launcher.DAY_SHORT
import com.mos.launcher.Schedule
import com.mos.launcher.Store
import com.mos.launcher.Sys
import com.mos.launcher.hm
import kotlinx.coroutines.launch

/** Long-press on an app: pin it to Home, move it to a category, open its info. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppActionsSheet(ui: Ui, pkg: String, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val app = ui.apps.firstOrNull { it.pkg == pkg }
    val current = Store.categoryOf(pkg)
    // Moving an app out of its category while it is locked would undo the lock, so it waits.
    val locked = Store.isLocked(pkg)
    Sheet(onDismiss) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            AppIcon(pkg, 28.dp)
            Txt(app?.label ?: pkg, 17.sp, weight = FontWeight.SemiBold, lines = 1)
        }
        Btn(if (pkg in Store.home) "Remove from Home" else "Pin to Home", Modifier.fillMaxWidth()) {
            Store.togglePin(pkg); onDismiss()
        }
        Lbl("Category", modifier = Modifier)
        if (locked) {
            Txt("Locked apps can't change category.", 13.sp, Muted)
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap), verticalArrangement = Arrangement.spacedBy(Gap)) {
                (Store.categories.map { it.id to it.name } + (null to "None")).forEach { (id, name) ->
                    val on = current?.id == id
                    Btn(name, height = 40.dp, size = 13.sp, bg = if (on) Color.White else Raised, fg = if (on) Color.Black else Color.White) {
                        Store.moveApp(pkg, id)
                    }
                }
            }
        }
        Btn(
            if (pkg in Store.hidden) "Unhide" else "Hide (only shows in search)",
            Modifier.fillMaxWidth(),
        ) { Store.toggleHidden(pkg); onDismiss() }
        Btn("App info", Modifier.fillMaxWidth(), bg = Bg) { Sys.openAppInfo(ctx, pkg); onDismiss() }
    }
}

/** Create or edit a category: its name and its scheduled lock. */
@Composable
fun CategorySheet(cat: Category?, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var name by remember { mutableStateOf(cat?.name ?: "") }
    var lockOn by remember { mutableStateOf(cat?.schedule != null) }
    var days by remember { mutableIntStateOf(cat?.schedule?.days ?: 0x1F) }
    var start by remember { mutableIntStateOf(cat?.schedule?.startMin ?: 9 * 60) }
    var end by remember { mutableIntStateOf(cat?.schedule?.endMin ?: 17 * 60) }
    // A lock that is running can't be loosened or removed until it ends.
    val frozen = cat != null && Store.categoryLocked(cat)

    fun pickTime(initial: Int, set: (Int) -> Unit) {
        TimePickerDialog(ctx, android.R.style.Theme_Material_Dialog_Alert, { _, h, m -> set(h * 60 + m) },
            initial / 60, initial % 60, true).show()
    }

    Sheet(onDismiss) {
        Txt(if (cat == null) "New category" else "Edit category", 17.sp, weight = FontWeight.SemiBold)
        Field(name, { name = it }, "Name", Modifier.fillMaxWidth())

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Txt("Scheduled lock", 14.sp)
            Btn(if (lockOn) "On" else "Off", height = 36.dp, size = 13.sp, enabled = !frozen,
                bg = if (lockOn) accent() else Raised, fg = if (lockOn) Color.Black else Color.White) { lockOn = !lockOn }
        }
        if (lockOn) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                DAY_SHORT.forEachIndexed { i, d ->
                    val on = days and (1 shl i) != 0
                    Btn(d.take(2), Modifier.weight(1f), height = 36.dp, size = 12.sp, enabled = !frozen,
                        bg = if (on) Color.White else Raised, fg = if (on) Color.Black else Color.White) { days = days xor (1 shl i) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                Btn("From " + hm(start), Modifier.weight(1f), enabled = !frozen) { pickTime(start) { start = it } }
                Btn("To " + hm(end), Modifier.weight(1f), enabled = !frozen) { pickTime(end) { end = it } }
            }
            Txt(Schedule(days, start, end).describe(), 12.sp, Muted)
        }
        if (frozen) Txt("This category is locked now. Its schedule can change after the lock ends.", 12.sp, Muted)

        Row(horizontalArrangement = Arrangement.spacedBy(Gap)) {
            if (cat != null && !frozen) {
                Btn("Delete", Modifier.weight(1f), bg = Bg) {
                    Store.putCategories(Store.categories.filter { it.id != cat.id }); onDismiss()
                }
            }
            Btn("Save", Modifier.weight(1f), bg = accent(), fg = Color.Black, weight = FontWeight.SemiBold) {
                val n = name.trim().ifEmpty { "Untitled" }
                val sched = if (frozen) cat?.schedule else if (lockOn && days != 0) Schedule(days, start, end) else null
                Store.putCategories(
                    if (cat == null) Store.categories + Category(Store.newId(), n, emptyList(), sched)
                    else Store.categories.map { if (it.id == cat.id) it.copy(name = n, schedule = sched) else it }
                )
                onDismiss()
            }
        }
    }
}

/** Long-press the clock: accent colour, icon style, and the permissions MOS needs. */
@Composable
fun SettingsSheet(ui: Ui, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) scope.launch { ui.reloadEvents(ctx) }
    }
    @Suppress("UNUSED_VARIABLE") val tick = ui.now // re-check permissions after returning from Settings
    Sheet(onDismiss) {
        Txt("Launcher settings", 17.sp, weight = FontWeight.SemiBold)
        Lbl("Accent")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ACCENTS.forEach { a ->
                Box(
                    Modifier.size(36.dp).clip(CircleShape).background(Color(a))
                        .border(2.dp, if (Store.accent == a) Color.White else Color.Transparent, CircleShape)
                        .press({ Store.putAccent(a) })
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Txt("Monochrome icons", 14.sp)
            Btn(if (Store.mono) "On" else "Off", height = 36.dp, size = 13.sp) { Store.putMono(!Store.mono) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Txt("Hide status bar", 14.sp)
            Btn(if (Store.hideStatus) "On" else "Off", height = 36.dp, size = 13.sp) { Store.putHideStatus(!Store.hideStatus) }
        }
        Lbl("Permissions")
        PermRow("Default home app", Sys.isDefaultHome(ctx)) { Sys.openSettings(ctx, Settings.ACTION_HOME_SETTINGS) }
        PermRow("App locks (accessibility)", Sys.hasBlocker(ctx)) { Sys.openSettings(ctx, Settings.ACTION_ACCESSIBILITY_SETTINGS) }
        PermRow("Usage access", Sys.hasUsageAccess(ctx)) { Sys.openSettings(ctx, Settings.ACTION_USAGE_ACCESS_SETTINGS) }
        PermRow("Calendar", Sys.hasCalendar(ctx)) { ask.launch(Manifest.permission.READ_CALENDAR) }
        val askLoc = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            if (ok) scope.launch { com.mos.launcher.Weather.refresh(ctx, force = true) }
        }
        PermRow("Location (weather)", com.mos.launcher.Weather.hasPermission(ctx)) { askLoc.launch(Manifest.permission.ACCESS_COARSE_LOCATION) }
        var city by remember { mutableStateOf(com.mos.launcher.Weather.city(ctx)) }
        var cityNote by remember { mutableStateOf("") }
        val focus = androidx.compose.ui.platform.LocalFocusManager.current
        val setCity: () -> Unit = {
            focus.clearFocus(true)
            scope.launch {
                val ok = com.mos.launcher.Weather.setCity(ctx, city)
                city = com.mos.launcher.Weather.city(ctx)
                cityNote = if (!ok) "Couldn't find that place." else if (city.isEmpty()) "Using your location." else "Weather for $city."
            }
        }
        Lbl("Weather place")
        Row(horizontalArrangement = Arrangement.spacedBy(Gap), verticalAlignment = Alignment.CenterVertically) {
            Field(city, { city = it }, "Use my location", Modifier.weight(1f), onDone = setCity)
            Btn("Set", height = 44.dp, size = 13.sp, onClick = setCity)
        }
        if (cityNote.isNotEmpty()) Txt(cityNote, 12.sp, Muted)
        Btn("Done", Modifier.fillMaxWidth(), bg = accent(), fg = Color.Black, weight = FontWeight.SemiBold) { onDismiss() }
    }
}

@Composable
private fun PermRow(label: String, ok: Boolean, fix: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(44.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Txt(label, 14.sp, modifier = Modifier.weight(1f))
        if (ok) Txt("On", 13.sp, Muted) else Btn("Turn on", height = 36.dp, size = 13.sp, bg = Raised) { fix() }
    }
}
