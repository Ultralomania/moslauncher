package com.mos.launcher.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mos.launcher.Store
import com.mos.launcher.TaskNode
import com.mos.launcher.Tasks
import com.mos.launcher.hm
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

private val TIMES = listOf(9 * 60, 12 * 60, 15 * 60, 18 * 60, 21 * 60)

/**
 * Full-screen window for adding or editing a task: name, folder (new folders are made here too),
 * and an optional date and time. Typing ".d 22.12 .t 22:30" in the name still works as a shortcut.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TaskEditor(edit: TaskEdit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val today = LocalDate.now().toEpochDay()
    val old = edit.task

    var name by remember { mutableStateOf(old?.name ?: "") }
    var folder by remember { mutableLongStateOf(edit.folder.coerceAtLeast(0L)) }
    var due by remember { mutableStateOf(old?.due) }
    var time by remember { mutableStateOf(old?.dueMin) }
    var newFolder by remember { mutableStateOf<String?>(null) }
    var deleteArmed by remember { mutableStateOf(false) }
    val nameFocus = remember { FocusRequester() }

    BackHandler { onClose() }
    // A new task starts with the keyboard up, ready to type.
    LaunchedEffect(Unit) { if (old == null) { nameFocus.requestFocus(); keyboard?.show() } }

    fun save() {
        val e = Tasks.parse(name, today)
        if (e.name.isEmpty()) return
        val d = e.due ?: due ?: (if ((e.dueMin ?: time) != null) today else null)
        val t = (old ?: TaskNode(Store.newId(), e.name, false)).copy(name = e.name, due = d, dueMin = if (d == null) null else e.dueMin ?: time)
        Tasks.put(folder, t)
        focus.clearFocus(true)
        onClose()
    }

    fun addFolder() {
        val n = newFolder?.trim().orEmpty()
        if (n.isEmpty()) return
        val id = Store.newId()
        Tasks.add(folder, TaskNode(id, n, true))
        folder = id
        newFolder = null
    }

    Column(Modifier.fillMaxSize().background(Bg).pointerInput(Unit) {}) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 16.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Txt(if (old == null) "New task" else "Edit task", 22.sp, weight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                Btn("Cancel", height = 40.dp, size = 13.sp, bg = Bg, fg = Muted) { focus.clearFocus(true); onClose() }
                Btn("Save", height = 40.dp, size = 13.sp, bg = accent(), fg = Color.Black, weight = FontWeight.SemiBold) { save() }
            }
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(Gap),
        ) {
            Part("Task") {
                Field(name, { name = it }, "What needs doing?", Modifier.fillMaxWidth().focusRequester(nameFocus),
                    bg = Bg, border = Bg, height = 48.dp, size = 16.sp, onDone = { focus.clearFocus(true) })
            }

            Part("Folder", Tasks.path(Store.tasks, folder)?.joinToString(" / ") { it.name } ?: "None") {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    FolderRow("None", 0, folder == 0L) { folder = 0L }
                    Tasks.folders().forEach { (f, depth) -> FolderRow(f.name, depth + 1, folder == f.id) { folder = f.id } }
                }
                val nf = newFolder
                if (nf == null) {
                    Btn("+  New folder" + (if (folder != 0L) " inside" else ""), Modifier.fillMaxWidth(), height = 40.dp, size = 13.sp) { newFolder = "" }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(Gap), verticalAlignment = Alignment.CenterVertically) {
                        Field(nf, { newFolder = it }, "Folder name", Modifier.weight(1f), onDone = ::addFolder)
                        Btn("Add", height = 44.dp, size = 13.sp, onClick = ::addFolder)
                    }
                }
            }

            Part("Date", due?.let { dateLabel(it, today) } ?: "None") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap), verticalArrangement = Arrangement.spacedBy(Gap)) {
                    Chip("None", due == null) { due = null; time = null }
                    (0L..6L).forEach { i -> Chip(shortDay(today + i, today), due == today + i) { due = today + i } }
                    val custom = due != null && due!! !in today..today + 6
                    Chip(if (custom) dateLabel(due!!, today) else "Pick…", custom) {
                        val d = LocalDate.ofEpochDay(due ?: today)
                        DatePickerDialog(ctx, android.R.style.Theme_Material_Dialog_Alert, { _, y, m, day ->
                            due = LocalDate.of(y, m + 1, day).toEpochDay()
                        }, d.year, d.monthValue - 1, d.dayOfMonth).show()
                    }
                }
            }

            Part("Time", time?.let { hm(it) } ?: "None") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap), verticalArrangement = Arrangement.spacedBy(Gap)) {
                    Chip("None", time == null) { time = null }
                    TIMES.forEach { m -> Chip(hm(m), time == m) { time = m; if (due == null) due = today } }
                    val custom = time != null && time !in TIMES
                    Chip(if (custom) hm(time!!) else "Pick…", custom) {
                        val t0 = time ?: 12 * 60
                        TimePickerDialog(ctx, android.R.style.Theme_Material_Dialog_Alert, { _, h, m ->
                            time = h * 60 + m; if (due == null) due = today
                        }, t0 / 60, t0 % 60, true).show()
                    }
                }
            }

            if (old != null) {
                Btn(if (deleteArmed) "Tap again to delete" else "Delete task", Modifier.fillMaxWidth(),
                    bg = if (deleteArmed) accent() else TileC, fg = if (deleteArmed) Color.Black else Muted) {
                    if (deleteArmed) { Store.putTasks(Tasks.remove(Store.tasks, old.id)); onClose() } else deleteArmed = true
                }
            }
        }
    }
}

@Composable
private fun Part(title: String, value: String? = null, content: @Composable ColumnScope.() -> Unit) =
    Tile(Modifier.fillMaxWidth(), pad = 16.dp, arrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Lbl(title)
            if (value != null) Lbl(value, Color.White)
        }
        content()
    }

@Composable
private fun FolderRow(name: String, depth: Int, on: Boolean, pick: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 40.dp).clip(Shape)
        .background(if (on) Color(0xFF1F1F1F) else Color.Transparent).press(pick),
    verticalAlignment = Alignment.CenterVertically,
) {
    Box(Modifier.width(2.dp).height(40.dp).background(if (on) accent() else Color.Transparent))
    Row(
        Modifier.padding(start = (10 + (depth - 1).coerceAtLeast(0) * 18).dp, end = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (depth > 0) Ico(P.FOLDER, 16.dp, if (on) Color.White else Muted)
        Txt(name, 14.sp, if (on) Color.White else Color(0xFFBBBBBB), if (on) FontWeight.SemiBold else FontWeight.Normal, lines = 1)
    }
}

@Composable
private fun Chip(label: String, on: Boolean, onClick: () -> Unit) =
    Btn(label, height = 36.dp, size = 13.sp, weight = FontWeight.Normal,
        bg = if (on) Color.White else Raised, fg = if (on) Color.Black else Color.White, onClick = onClick)

private fun shortDay(day: Long, today: Long): String = when (day - today) {
    0L -> "Today"
    1L -> "Tomorrow"
    else -> LocalDate.ofEpochDay(day).let { it.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()) + " " + it.dayOfMonth }
}

private fun dateLabel(day: Long, today: Long): String {
    val d = LocalDate.ofEpochDay(day)
    return (if (day - today in 0..1) shortDay(day, today) + ", " else d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()) + " ") +
        "%02d.%02d".format(d.dayOfMonth, d.monthValue)
}
