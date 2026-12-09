package com.mos.launcher.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mos.launcher.Pomodoro
import com.mos.launcher.Store
import com.mos.launcher.Sys
import com.mos.launcher.TaskNode
import com.mos.launcher.Tasks
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun FocusPanel(ui: Ui) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(Gap),
    ) {
        PomodoroCard(ui.now)
        TasksCard()
        CalendarCard(ui)
    }
}

@Composable
private fun PomodoroCard(now: Long) {
    val p = Store.pomo
    val rem = Pomodoro.remaining(p, now)
    val len = Pomodoro.length(p.phase)
    Tile(Modifier.fillMaxWidth(), pad = 16.dp, arrangement = Arrangement.spacedBy(14.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Lbl("Pomodoro")
            Lbl((if (p.phase == "focus") "Focus" else "Break") + " · round ${p.round} of 4")
        }
        Txt(fmt(rem.toLong()), 84.sp, weight = FontWeight.Medium, num = true, spacing = (-3).sp, lineHeight = 80.sp, lines = 1)
        Box(Modifier.fillMaxWidth().height(4.dp).clip(Shape).background(Raised)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(1f - rem.toFloat() / len).background(accent()))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Gap)) {
            Btn(
                if (p.running) "Pause" else if (rem < len) "Resume" else "Start",
                Modifier.weight(1f), bg = accent(), fg = Color.Black, weight = FontWeight.SemiBold,
            ) { Pomodoro.toggle(System.currentTimeMillis()) }
            Btn("Reset", Modifier.weight(1f)) { Pomodoro.reset() }
            Btn("Skip", Modifier.weight(1f)) { Pomodoro.skip() }
        }
    }
}

private val DUE_OPTS = listOf("None" to null, "Today" to 0L, "Tmrw" to 1L, "+3 days" to 3L, "+1 week" to 7L)

@Composable
private fun TasksCard() {
    var draft by remember { mutableStateOf("") }
    var sel by remember { mutableLongStateOf(0L) }
    var newDue by remember { mutableStateOf<Long?>(1L) }
    var confirm by remember { mutableStateOf<TaskNode?>(null) }
    val today = LocalDate.now().toEpochDay()

    val chain = Tasks.path(Store.tasks, sel)
    if (sel != 0L && chain == null) sel = 0L
    val selName = chain?.lastOrNull()?.name ?: "Tasks"

    fun add(folder: Boolean) {
        val text = draft.trim()
        if (text.isEmpty()) return
        val id = Store.newId()
        Tasks.add(sel, if (folder) TaskNode(id, text, true) else TaskNode(id, text, false, due = newDue?.let { today + it }))
        draft = ""
        if (folder) sel = id
    }

    Tile(Modifier.fillMaxWidth(), pad = 16.dp, arrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Lbl("Tasks")
            Lbl("${Tasks.pending(Store.tasks).size} left")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Gap)) {
            Field(draft, { draft = it }, "Add to $selName", Modifier.weight(1f), onDone = { add(false) })
            IconBtn(P.PLUS, "Add task") { add(false) }
            IconBtn(P.FOLDER_PLUS, "Add folder") { add(true) }
        }
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(Gap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Lbl("Due", modifier = Modifier.padding(end = 2.dp))
            DUE_OPTS.forEach { (label, v) ->
                val on = newDue == v
                Btn(label, height = 32.dp, size = 12.sp, weight = FontWeight.Normal,
                    bg = if (on) Color.White else Raised, fg = if (on) Color.Black else Color.White) { newDue = v }
            }
        }
        Txt("/ " + (chain?.joinToString(" / ") { it.name } ?: ""), 11.sp, Muted, num = true,
            modifier = Modifier.padding(start = 2.dp, top = 2.dp, bottom = 4.dp).press({ sel = 0L }))

        if (Store.tasks.isEmpty()) {
            Txt("Make a folder like Logical Programming, open it, then add tasks inside.", 13.sp, Muted, modifier = Modifier.padding(4.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            TaskRows(Store.tasks, 0, sel, today, onSelect = { n ->
                if (n.id == sel) Store.putTasks(Tasks.map(Store.tasks, n.id) { it.copy(open = !it.open) })
                else { sel = n.id; Store.putTasks(Tasks.map(Store.tasks, n.id) { it.copy(open = true) }) }
            }, onLong = { confirm = it })
        }
    }

    confirm?.let { n ->
        Sheet({ confirm = null }) {
            Txt("Delete “${n.name}”?", 17.sp, weight = FontWeight.SemiBold)
            if (n.folder) Txt("Everything inside the folder goes too.", 13.sp, Muted)
            Row(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                Btn("Cancel", Modifier.weight(1f)) { confirm = null }
                Btn("Delete", Modifier.weight(1f), bg = accent(), fg = Color.Black) {
                    Store.putTasks(Tasks.remove(Store.tasks, n.id)); confirm = null
                }
            }
        }
    }
}

@Composable
private fun TaskRows(
    nodes: List<TaskNode>, depth: Int, sel: Long, today: Long,
    onSelect: (TaskNode) -> Unit, onLong: (TaskNode) -> Unit,
) {
    nodes.forEach { n ->
        val indent = (8 + depth * 18).dp
        if (n.folder) {
            val isSel = n.id == sel
            Row(
                Modifier.fillMaxWidth().heightIn(min = 40.dp).clip(Shape)
                    .background(if (isSel) Color(0xFF1F1F1F) else Color.Transparent)
                    .press({ onSelect(n) }, { onLong(n) }),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.width(2.dp).height(40.dp).background(if (isSel) accent() else Color.Transparent))
                Row(
                    Modifier.padding(start = indent - 2.dp, end = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Ico(P.CHEVRON, 12.dp, Muted, 2.5f, Modifier.rotate(if (n.open) 90f else 0f))
                    Ico(P.FOLDER, 16.dp, Color.White)
                    Txt(n.name, 14.sp, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f), lines = 1)
                    val left = Tasks.pending(n.kids).size
                    if (left > 0) Txt("$left", 12.sp, Muted, num = true)
                }
            }
            if (n.open) TaskRows(n.kids, depth + 1, sel, today, onSelect, onLong)
        } else {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 40.dp)
                    .press({ Store.putTasks(Tasks.map(Store.tasks, n.id) { it.copy(done = !it.done) }) }, { onLong(n) })
                    .padding(start = indent + 2.dp, end = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(18.dp).clip(Shape)
                        .background(if (n.done) Color.White else Color.Transparent)
                        .border(1.5.dp, if (n.done) Color.White else Color(0xFF5A5A5A), Shape),
                    contentAlignment = Alignment.Center,
                ) { if (n.done) Ico(P.CHECK, 12.dp, Color.Black, 3f) }
                Txt(n.name, 14.sp, if (n.done) Muted else Color.White, modifier = Modifier.weight(1f), strike = n.done)
                n.due?.let { due ->
                    Txt(dueLabel(due, today), 11.sp, if (!n.done && due <= today) accent() else Muted, num = true)
                }
            }
        }
    }
}

@Composable
private fun IconBtn(path: String, label: String, onClick: () -> Unit) = Box(
    Modifier.size(44.dp).clip(Shape).background(Raised).press(onClick),
    contentAlignment = Alignment.Center,
) { Ico(path, 18.dp, Color.White, 2f) }

@Composable
private fun CalendarCard(ui: Ui) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var day by remember { mutableIntStateOf(0) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) scope.launch { ui.reloadEvents(ctx) }
    }
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)

    Tile(Modifier.fillMaxWidth(), pad = 16.dp, arrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Lbl("Calendar")
            Lbl(today.month.getDisplayName(TextStyle.FULL, Locale.getDefault()) + " " + today.year)
        }
        if (!Sys.hasCalendar(ctx)) {
            Txt("MOS reads your phone's calendar to show your agenda here.", 13.sp, Muted)
            Btn("Allow calendar access", Modifier.fillMaxWidth()) { ask.launch(Manifest.permission.READ_CALENDAR) }
            return@Tile
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Gap)) {
            (0 until 5).forEach { i ->
                val d = today.plusDays(i.toLong())
                val on = day == i
                Column(
                    Modifier.weight(1f).height(54.dp).clip(Shape).background(if (on) Color.White else Bg).press({ day = i }),
                    verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val fg = if (on) Color.Black else Color.White
                    Txt((if (i == 0) "Today" else d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())).uppercase(), 10.sp, fg, spacing = 0.6.sp)
                    Txt("${d.dayOfMonth}", 18.sp, fg, FontWeight.Medium, num = true)
                }
            }
        }
        val target = today.plusDays(day.toLong())
        val now = ui.now
        val list = ui.events.filter { e ->
            if (e.allDay) {
                val s = Instant.ofEpochMilli(e.begin).atZone(ZoneOffset.UTC).toLocalDate()
                val en = Instant.ofEpochMilli(e.end - 1).atZone(ZoneOffset.UTC).toLocalDate()
                !target.isBefore(s) && !target.isAfter(en)
            } else {
                val s = Instant.ofEpochMilli(e.begin).atZone(zone).toLocalDate()
                val en = Instant.ofEpochMilli(e.end - 1).atZone(zone).toLocalDate()
                !target.isBefore(s) && !target.isAfter(en)
            }
        }
        Column {
            if (list.isEmpty()) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(Hair))
                Txt("Nothing scheduled. Good day for deep work.", 13.sp, Muted, modifier = Modifier.padding(vertical = 10.dp))
            }
            list.forEach { e ->
                val isNow = day == 0 && !e.allDay && e.begin <= now && now < e.end
                val past = day == 0 && !e.allDay && e.end <= now
                val start = Instant.ofEpochMilli(e.begin).atZone(zone)
                Box(Modifier.fillMaxWidth().height(1.dp).background(Hair))
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val c = if (past) Muted else Color.White
                    Txt(if (e.allDay) "All day" else "%02d:%02d".format(start.hour, start.minute), 14.sp, c, num = true, modifier = Modifier.width(52.dp), lines = 1)
                    Txt(e.title, 14.sp, c, modifier = Modifier.weight(1f), lines = 2)
                    val tag = if (isNow) "Now" else if (past) "Done" else e.location
                    if (tag.isNotBlank()) Txt(tag, 11.sp, if (isNow) accent() else Muted, lines = 1, modifier = Modifier.width(80.dp))
                }
            }
        }
    }
}
