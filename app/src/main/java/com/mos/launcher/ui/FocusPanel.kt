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
        TasksCard(ui)
    }
}

@Composable
private fun TasksCard(ui: Ui) {
    var sel by remember { mutableLongStateOf(0L) }
    var confirm by remember { mutableStateOf<TaskNode?>(null) }
    val today = LocalDate.now().toEpochDay()
    if (sel != 0L && Tasks.path(Store.tasks, sel) == null) sel = 0L

    Tile(Modifier.fillMaxWidth(), pad = 16.dp, arrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Lbl("Tasks")
            Lbl("${Tasks.pending(Store.tasks).size} left")
        }
        // Opens the full-screen New task window, in the folder last tapped here.
        val scope = rememberCoroutineScope()
        Row(horizontalArrangement = Arrangement.spacedBy(Gap)) {
            Btn("+  New task", Modifier.weight(1f), bg = Raised, weight = FontWeight.SemiBold) {
                ui.taskEdit = TaskEdit(null, sel)
            }
            // Shown once a repo and token are set in Settings › Sync.
            if (Store.syncRepo.isNotBlank() && Store.syncToken.isNotBlank()) {
                Btn(if (ui.syncing) "Syncing…" else "Sync", Modifier.width(96.dp), bg = Raised, enabled = !ui.syncing) { ui.sync(scope) }
            }
        }
        if (Store.tasks.isEmpty()) {
            Txt("Folders like Logical Programming / Prolog are made in the New task window.", 13.sp, Muted, modifier = Modifier.padding(4.dp))
        }
        Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            TaskRows(Store.tasks, 0, sel, today, onSelect = { n ->
                if (n.id == sel) Store.putTasks(Tasks.map(Store.tasks, n.id) { it.copy(open = !it.open) })
                else { sel = n.id; Store.putTasks(Tasks.map(Store.tasks, n.id) { it.copy(open = true) }) }
            }, onLong = { if (it.folder) confirm = it else ui.taskEdit = TaskEdit(it, Tasks.parentOf(it.id)) })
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
    // "Hide completed tasks": a task disappears as soon as it is ticked.
    nodes.filter { it.folder || !Store.hideDone || !Tasks.hidden(it) }.forEach { n ->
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
                    .press({ Tasks.toggleDone(n.id) }, { onLong(n) })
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
                    Txt(dueText(n, today), 11.sp, if (!n.done && due <= today) accent() else Muted, num = true, lines = 1)
                }
                // Pick for today: it then shows on the Home screen.
                if (!n.done) {
                    val on = Tasks.isPlanned(n, today)
                    Box(
                        Modifier.height(28.dp).clip(Shape)
                            .background(if (on) accent() else Color.Transparent)
                            .border(1.dp, if (on) accent() else Edge, Shape)
                            .press({ Tasks.togglePlan(n.id) })
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) { Txt(if (on) "Today" else "+ Today", 11.sp, if (on) Color.Black else Muted, FontWeight.SemiBold, lines = 1) }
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
