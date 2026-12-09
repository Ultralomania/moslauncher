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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mos.launcher.AppInfo
import com.mos.launcher.Category
import com.mos.launcher.Store
import com.mos.launcher.Sys

/** Stand-in group for hidden apps that match a search. Not a real category. */
private val HIDDEN = Category(-1, "Hidden", emptyList(), null)

@Composable
fun AppsPanel(ui: Ui) {
    val ctx = LocalContext.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // The search box can only take focus after a tap. Otherwise Android hands focus to it
    // (and opens the keyboard) every time you come back to the launcher from an app.
    var searching by remember { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }
    LaunchedEffect(searching) { if (searching) { searchFocus.requestFocus(); keyboard?.show() } }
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
    val hiddenHits = shown.filter { it.pkg in Store.hidden }
    val groups: List<Pair<Category?, List<AppInfo>>> =
        Store.categories.map { c -> c to c.packages.filter { it !in Store.hidden }.mapNotNull { byPkg[it] }.sortedBy { it.label.lowercase() } } +
            listOf(null to shown.filter { it.pkg !in assigned && it.pkg !in Store.hidden }) +
            (if (hiddenHits.isEmpty()) emptyList() else listOf(HIDDEN to hiddenHits))

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(Gap),
    ) {
        Box(Modifier.fillMaxWidth()) {
            Field(
                query, { query = it }, "Search apps",
                Modifier.fillMaxWidth().focusRequester(searchFocus)
                    .focusProperties { canFocus = searching }
                    .onFocusChanged { if (!it.isFocused) searching = false },
                bg = TileC, border = TileC, height = 48.dp, size = 15.sp,
                onDone = { shown.firstOrNull()?.let { focus.clearFocus(true); query = ""; Sys.launch(ctx, it.pkg) } },
            )
            if (!searching) Box(Modifier.matchParentSize().press({ searching = true }))
        }
        groups.forEach { (cat, apps) ->
            if (apps.isEmpty() && (q.isNotEmpty() || cat == null)) return@forEach
            Column(
                Modifier.fillMaxWidth().padding(top = 12.dp).press(cat?.takeIf { it !== HIDDEN }?.let { c -> { editing = c } }),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Txt(cat?.name ?: "Other", 15.sp, weight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 2.dp))
                Txt(if (cat === HIDDEN) "No category, only shown in search" else cat?.schedule?.describe() ?: "Always open", 11.sp, Muted, modifier = Modifier.padding(horizontal = 2.dp))
            }
            if (apps.isEmpty()) {
                Txt("Long-press any app to move it here.", 12.sp, Muted, modifier = Modifier.padding(2.dp))
            }
            Grid(apps) { app, mod ->
                val end = Store.lockEnd(app.pkg, now)
                val locked = end > 0
                val names = Store.appNames
                Column(
                    mod.height(if (names) 76.dp else 64.dp)
                        .surface(if (locked) Color(0xFF0A0A0A) else TileC, SmallShape)
                        .border(1.dp, if (locked) Color(0xFF232323) else Color.Transparent, SmallShape)
                        .press({ focus.clearFocus(true); query = ""; Sys.launch(ctx, app.pkg) }, { actionsFor = app.pkg })
                        .padding(10.dp),
                    verticalArrangement = if (names) Arrangement.SpaceBetween else Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                    horizontalAlignment = if (names) Alignment.Start else Alignment.CenterHorizontally,
                ) {
                    val fg = if (locked) Color(0xFF7A7A7A) else Color.White
                    if (!names) {
                        // Icons only, like Home. A locked app shows its own countdown under a dimmed icon.
                        AppIcon(app.pkg, 28.dp, if (locked) 0.35f else 1f)
                        if (locked) Txt(countdown(end, now), 10.sp, fg, num = true, lines = 1)
                        return@Column
                    }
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
        Btn("Settings", Modifier.fillMaxWidth(), bg = Bg, fg = Muted, size = 13.sp) { ui.settings = true }
    }

    actionsFor?.let { p -> AppActionsSheet(ui, p) { actionsFor = null } }
    editing?.let { c -> CategorySheet(c) { editing = null } }
    if (creating) CategorySheet(null) { creating = false }
}
