package com.mos.launcher.ui

import android.content.Context
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.mos.launcher.Tasks
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mos.launcher.AppInfo
import com.mos.launcher.Ev
import com.mos.launcher.Pomodoro
import com.mos.launcher.Store
import com.mos.launcher.Sys
import com.mos.launcher.Weather
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A task opened in the task window: null [task] means a new one, going into [folder] (0 = top level). */
data class TaskEdit(val task: com.mos.launcher.TaskNode?, val folder: Long)

/** Screen state that is not saved: the app list, calendar, the clock and the toast. */
class Ui {
    var apps by mutableStateOf(listOf<AppInfo>())
    var events by mutableStateOf(listOf<Ev>())
    var now by mutableLongStateOf(System.currentTimeMillis())
    var toast by mutableStateOf<String?>(null)
    var toastUntil by mutableLongStateOf(0L)
    var resumes by mutableIntStateOf(0)
    var homeRequests by mutableIntStateOf(0)
    var homeAnimate = false
    var settings by mutableStateOf(false)
    /** Battery level in percent (-1 = unknown) and whether it is charging. */
    var battery by mutableIntStateOf(-1)
    var charging by mutableStateOf(false)
    var syncing by mutableStateOf(false)
    /** When an automatic sync was last tried, so a failing one waits a full interval before retrying. */
    var lastAutoTry = 0L

    /** Runs a task sync (Settings › Sync, or the Sync button in Focus) and toasts the outcome. */
    fun sync(scope: kotlinx.coroutines.CoroutineScope, quiet: Boolean = false) {
        if (syncing) return
        lastAutoTry = System.currentTimeMillis()
        syncing = true
        scope.launch {
            val msg = try { com.mos.launcher.Sync.run() }
            catch (e: com.mos.launcher.Sync.Failed) { e.message ?: "Sync failed" }
            catch (e: Exception) { "Sync failed: no connection?" }
            syncing = false
            // Automatic syncs stay silent unless something went wrong.
            if (!quiet || !msg.startsWith("Synced")) say(msg, 3500)
        }
    }
    /** The task being added or edited in the full-screen task window, or null when it is closed. */
    var taskEdit by mutableStateOf<TaskEdit?>(null)

    fun say(text: String, ms: Long = 2500) {
        toast = text
        toastUntil = System.currentTimeMillis() + ms
    }

    suspend fun reload(ctx: Context) {
        val now = System.currentTimeMillis()
        // Icons stay cached across resumes (decoding them all again made the launcher stutter after
        // unlock); MainActivity drops an app's icon when that app is installed, updated or removed.
        val (a, e) = withContext(Dispatchers.IO) {
            Sys.loadApps(ctx) to Sys.loadEvents(ctx, now - 86_400_000L, now + 6 * 86_400_000L)
        }
        apps = a
        events = e
        Store.seed(ctx, a)
        Weather.refresh(ctx)
    }

    suspend fun reloadEvents(ctx: Context) {
        val now = System.currentTimeMillis()
        events = withContext(Dispatchers.IO) { Sys.loadEvents(ctx, now - 86_400_000L, now + 6 * 86_400_000L) }
    }
}

private val TABS = listOf("Home", "Focus", "Apps")

@Composable
fun LauncherApp(ui: Ui, applyStatusBar: () -> Unit = {}) {
    val ctx = LocalContext.current
    val pager = rememberPagerState { 3 }
    val scope = rememberCoroutineScope()
    fun go(page: Int) { scope.launch { pager.animateScrollToPage(page) } }

    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // Coming back from an app must not reopen the keyboard for a search box that still had focus.
    LaunchedEffect(ui.resumes) { focus.clearFocus(true); keyboard?.hide(); Tasks.justDone.clear(); ui.reload(ctx) }
    // Leaving the Apps panel also drops the search focus.
    LaunchedEffect(Unit) { snapshotFlow { pager.currentPage }.collect { focus.clearFocus(true); keyboard?.hide(); Tasks.justDone.clear() } }
    LaunchedEffect(Store.hideStatus) { applyStatusBar() }
    LaunchedEffect(ui.homeRequests) {
        if (ui.homeRequests > 0) { ui.settings = false; ui.taskEdit = null }
        // Never yank the page away while a finger is moving it.
        if (ui.homeRequests > 0 && !pager.isScrollInProgress) {
            if (ui.homeAnimate) pager.animateScrollToPage(0) else pager.scrollToPage(0)
        }
    }
    // Automatic task sync (Settings › Sync): checked every minute while the launcher runs,
    // and right away when you come back to it.
    LaunchedEffect(ui.resumes) {
        while (true) {
            val every = Store.syncEvery * 60_000L
            val now = System.currentTimeMillis()
            if (every > 0 && Store.syncRepo.isNotBlank() && Store.syncToken.isNotBlank() &&
                now - maxOf(Store.lastSync, ui.lastAutoTry) >= every) ui.sync(scope, quiet = true)
            delay(60_000)
        }
    }
    // Weather refreshes itself at most every 30 minutes; check every 10.
    LaunchedEffect(Unit) { while (true) { delay(10 * 60_000L); Weather.refresh(ctx) } }
    LaunchedEffect(Unit) {
        while (true) {
            ui.now = System.currentTimeMillis()
            Pomodoro.tick(ui.now)?.let { ui.say(it, 4000); com.mos.launcher.PomoAlarm.alert(ctx, it, inApp = com.mos.launcher.MainActivity.inFront) }
            delay(500)
        }
    }
    // With gesture navigation, a swipe that starts at the screen edge is Android's Back gesture,
    // not a page swipe. Back used to jump to Home, so an edge swipe from Focus toward Apps
    // landed on Home. Now an edge swipe turns the page the way your finger moved: from the
    // right edge to the next panel, from the left edge to the previous one. Button Back does nothing.
    PredictiveBackHandler(enabled = true) { events ->
        var edge = -1
        events.collect { edge = it.swipeEdge }
        // With "Swipe between tabs" off, the tabs only change from the bottom bar; Back still does nothing.
        if (Store.swipeTabs) when (edge) {
            BackEventCompat.EDGE_RIGHT -> go((pager.currentPage + 1).coerceAtMost(2))
            BackEventCompat.EDGE_LEFT -> go((pager.currentPage - 1).coerceAtLeast(0))
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Bg, primary = accent())) {
        Box(Modifier.fillMaxSize().background(Bg).systemBarsPadding().displayCutoutPadding().imePadding()) {
            Column(Modifier.fillMaxSize()) {
                HorizontalPager(
                    state = pager, userScrollEnabled = Store.swipeTabs,
                    modifier = Modifier.weight(1f).fillMaxWidth().then(
                        // With paging off, nothing else claims a sideways swipe, so a swipe across a
                        // task would count as a tap and tick it. Swallow sideways drags instead; the
                        // media seek bar handles its own drag first, so it still works.
                        if (Store.swipeTabs) Modifier
                        else Modifier.pointerInput(Unit) { detectHorizontalDragGestures { change, _ -> change.consume() } }
                    ),
                ) { page ->
                    when (page) {
                        0 -> HomePanel(ui) { go(1) }
                        1 -> FocusPanel(ui)
                        else -> AppsPanel(ui)
                    }
                }
                Row(
                    Modifier.fillMaxWidth().background(Bg).padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(Gap),
                ) {
                    TABS.forEachIndexed { i, label ->
                        val cur = pager.currentPage == i
                        Box(
                            Modifier.weight(1f).height(48.dp)
                                .clip(SmallShape).then(if (cur) Modifier.surface(TileC, SmallShape) else Modifier)
                                .press({ go(i) }),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                Modifier.align(Alignment.TopCenter).fillMaxWidth().height(2.dp)
                                    .background(if (cur) accent() else Color.Transparent)
                            )
                            Txt(label.uppercase(), 12.sp, if (cur) Color.White else Muted, FontWeight.SemiBold, spacing = 1.2.sp)
                        }
                    }
                }
            }
            // Keep the middle of both side edges for paging, not for the Back gesture (Android 10+).
            if (Store.swipeTabs) {
                Box(Modifier.align(Alignment.CenterStart).width(28.dp).height(200.dp).systemGestureExclusion())
                Box(Modifier.align(Alignment.CenterEnd).width(28.dp).height(200.dp).systemGestureExclusion())
            }
            if (ui.settings) SettingsScreen(ui) { ui.settings = false }
            ui.taskEdit?.let { e -> TaskEditor(e) { ui.taskEdit = null } }
            val t = ui.toast
            if (t != null && ui.toastUntil > ui.now) {
                Box(
                    Modifier.align(Alignment.BottomCenter).padding(start = 12.dp, end = 12.dp, bottom = 80.dp)
                        .fillMaxWidth().background(Color.White, Shape).padding(horizontal = 16.dp, vertical = 14.dp)
                ) { Txt(t, 14.sp, Color.Black, FontWeight.Medium) }
            }
        }
    }
}
