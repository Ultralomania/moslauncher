package com.mos.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import com.mos.launcher.AppInfo
import com.mos.launcher.Category
import com.mos.launcher.Store
import com.mos.launcher.Sys

@Composable
fun AppsPanel(ui: Ui) {
    val ctx = LocalContext.current
    var query by remember { mutableStateOf("") }
    var actionsFor by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Category?>(null) }
    var creating by remember { mutableStateOf(false) }
    val now = ui.now

    val q = query.trim().lowercase()
    // Hidden apps only appear when you search for them.
    val shown = ui.apps.filter { if (q.isEmpty()) it.pkg !in Store.hidden else it.label.lowercase().contains(q) }
    val byPkg = shown.associateBy { it.pkg }
    val assigned = Store.categories.flatMap { it.packages }.toSet()
    val groups: List<Pair<Category?, List<AppInfo>>> =
        Store.categories.map { c -> c to c.packages.mapNotNull { byPkg[it] }.sortedBy { it.label.lowercase() } } +
            listOf(null to shown.filter { it.pkg !in assigned })

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(Gap),
    ) {
        Field(
            query, { query = it }, "Search apps", Modifier.fillMaxWidth(), bg = TileC, border = TileC, height = 48.dp, size = 15.sp,
            onDone = { shown.firstOrNull()?.let { Sys.launch(ctx, it.pkg); query = "" } },
        )
        groups.forEach { (cat, apps) ->
            if (apps.isEmpty() && (q.isNotEmpty() || cat == null)) return@forEach
            Column(
                Modifier.fillMaxWidth().padding(top = 12.dp).press(cat?.let { c -> { editing = c } }),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Txt(cat?.name ?: "Other", 15.sp, weight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 2.dp))
                Txt(cat?.schedule?.describe() ?: "Always open", 11.sp, Muted, modifier = Modifier.padding(horizontal = 2.dp))
            }
            if (apps.isEmpty()) {
                Txt("Long-press any app to move it here.", 12.sp, Muted, modifier = Modifier.padding(2.dp))
            }
            Grid(apps) { app, mod ->
                val end = Store.lockEnd(app.pkg, now)
                val locked = end > 0
                Column(
                    mod.height(76.dp).clip(Shape)
                        .background(if (locked) Color(0xFF0A0A0A) else TileC)
                        .border(1.dp, if (locked) Color(0xFF232323) else Color.Transparent, Shape)
                        .press({ Sys.launch(ctx, app.pkg) }, { actionsFor = app.pkg })
                        .padding(10.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    val fg = if (locked) Color(0xFF7A7A7A) else Color.White
                    if (locked) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Ico(P.LOCK, 13.dp, fg, 2f)
                            Txt(countdown(end, now), 10.sp, fg, num = true, lines = 1)
                        }
                    } else {
                        AppIcon(app.pkg, 20.dp)
                    }
                    Txt(app.label, 13.sp, fg, FontWeight.Medium, lines = 1)
                }
            }
        }
        Btn("+ New category", Modifier.fillMaxWidth().padding(top = 12.dp), bg = TileC, fg = Muted) { creating = true }
    }

    actionsFor?.let { p -> AppActionsSheet(ui, p) { actionsFor = null } }
    editing?.let { c -> CategorySheet(c) { editing = null } }
    if (creating) CategorySheet(null) { creating = false }
}
