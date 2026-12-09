package com.mos.launcher.ui

import android.content.Context
import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mos.launcher.AppInfo
import com.mos.launcher.Ev
import com.mos.launcher.Pomodoro
import com.mos.launcher.Store
import com.mos.launcher.Sys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Screen state that is not saved: the app list, calendar, the clock and the toast. */
class Ui {
    var apps by mutableStateOf(listOf<AppInfo>())
    var events by mutableStateOf(listOf<Ev>())
    var now by mutableLongStateOf(System.currentTimeMillis())
    var toast by mutableStateOf<String?>(null)
    var toastUntil by mutableLongStateOf(0L)
    var resumes by mutableIntStateOf(0)
    var homeRequests by mutableIntStateOf(0)

    fun say(text: String, ms: Long = 2500) {
        toast = text
        toastUntil = System.currentTimeMillis() + ms
    }

    suspend fun reload(ctx: Context) {
        val now = System.currentTimeMillis()
        val (a, e) = withContext(Dispatchers.IO) {
            Sys.forgetIcons()
            Sys.loadApps(ctx) to Sys.loadEvents(ctx, now - 86_400_000L, now + 6 * 86_400_000L)
        }
        apps = a
        events = e
        Store.seed(ctx, a)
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

    LaunchedEffect(ui.resumes) { ui.reload(ctx) }
    LaunchedEffect(Store.hideStatus) { applyStatusBar() }
    LaunchedEffect(ui.homeRequests) { if (ui.homeRequests > 0) pager.animateScrollToPage(0) }
    LaunchedEffect(Unit) {
        while (true) {
            ui.now = System.currentTimeMillis()
            Pomodoro.tick(ui.now)?.let { ui.say(it, 4000); Sys.buzz(ctx) }
            delay(500)
        }
    }
    // With gesture navigation, a swipe that starts at the screen edge is Android's Back gesture.
    // Back used to jump to Home, so an edge swipe from Focus toward Apps landed on Home instead.
    // Back now does nothing here; the Home button still returns to the Home panel.
    BackHandler(enabled = true) {}

    MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Bg, primary = accent())) {
        Box(Modifier.fillMaxSize().background(Bg).systemBarsPadding().displayCutoutPadding().imePadding()) {
            Column(Modifier.fillMaxSize()) {
                HorizontalPager(state = pager, modifier = Modifier.weight(1f).fillMaxWidth()) { page ->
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
                                .background(if (cur) TileC else Bg, Shape)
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
            Box(Modifier.align(Alignment.CenterStart).width(28.dp).height(200.dp).systemGestureExclusion())
            Box(Modifier.align(Alignment.CenterEnd).width(28.dp).height(200.dp).systemGestureExclusion())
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
