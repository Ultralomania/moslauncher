package com.mos.launcher

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mos.launcher.ui.Bg
import com.mos.launcher.ui.Btn
import com.mos.launcher.ui.Edge
import com.mos.launcher.ui.Field
import com.mos.launcher.ui.Ico
import com.mos.launcher.ui.Lbl
import com.mos.launcher.ui.Muted
import com.mos.launcher.ui.P
import com.mos.launcher.ui.Raised
import com.mos.launcher.ui.Shape
import com.mos.launcher.ui.Tile
import com.mos.launcher.ui.Txt
import com.mos.launcher.ui.accent
import com.mos.launcher.ui.countdown
import kotlinx.coroutines.delay

/**
 * Covers a locked app. To get through: wait while the bar fills and comes back (30 seconds).
 * Shows only this app's own countdown, nothing about its category.
 */
/** Seconds to wait: half filling the bar, half emptying it. */
private const val WAIT = 30f

class BlockActivity : ComponentActivity() {
    companion object {
        const val EXTRA_PKG = "pkg"
        @Volatile var visible = false
    }

    private var pkg by mutableStateOf("")
    private var openedAt by mutableLongStateOf(0L)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        take(intent)
        enableEdgeToEdge()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = stay()
        })
        setContent { BlockScreen() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    private fun take(i: Intent) {
        val p = i.getStringExtra(EXTRA_PKG) ?: return
        if (p != pkg) { pkg = p; openedAt = System.currentTimeMillis() }
    }

    override fun onResume() { super.onResume(); visible = true }
    override fun onPause() { super.onPause(); visible = false }

    private fun stay() {
        Sys.goHome(this)
        finish()
    }

    private fun open() {
        packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        finish()
    }

    @Composable
    private fun BlockScreen() {
        val label = remember(pkg) {
            runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }
                .getOrDefault(pkg)
        }
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        // Every frame while the bar moves, so it glides; after that a few times a second is plenty.
        LaunchedEffect(Unit) {
            while (true) {
                if ((now - openedAt) / 1000f < WAIT) withFrameMillis { now = System.currentTimeMillis() }
                else { delay(250); now = System.currentTimeMillis() }
            }
        }

        val end = Store.lockEnd(pkg, now)
        // The lock ran out on its own while this screen was up: just open the app.
        LaunchedEffect(end == 0L && pkg.isNotEmpty()) { if (end == 0L && pkg.isNotEmpty()) open() }

        val waited = (now - openedAt) / 1000f
        val can = waited >= WAIT
        // The bar fills left to right over the first half, then drains back over the second.
        val half = WAIT / 2
        val fill = if (waited < half) waited / half else 1f - (waited - half) / half
        val fromRight = waited >= half

        MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Bg)) {
            Column(
                Modifier.fillMaxSize().background(Bg).systemBarsPadding().imePadding()
                    .padding(start = 12.dp, end = 12.dp, top = 24.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Tile(Modifier.fillMaxWidth(), pad = 20.dp, arrangement = Arrangement.spacedBy(10.dp)) {
                        Ico(P.LOCK, 28.dp, Color.White)
                        Lbl("Locked")
                        Txt("Do you really need $label right now?", 26.sp, weight = FontWeight.SemiBold, lineHeight = 30.sp)
                        Txt(countdown(end, now), 44.sp, weight = FontWeight.Medium, num = true, lineHeight = 44.sp)
                        Txt("until $label unlocks on its own", 13.sp, Muted)
                    }
                    Tile(Modifier.fillMaxWidth(), pad = 16.dp, arrangement = Arrangement.spacedBy(10.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Lbl(if (can) "Unlocked" else "Wait")
                            Lbl(if (can) "" else "00:%02d".format(kotlin.math.ceil(WAIT - waited).toInt()))
                        }
                        Box(Modifier.fillMaxWidth().height(6.dp).clip(Shape).background(Raised)) {
                            if (!can) Box(
                                Modifier.align(if (fromRight) Alignment.CenterEnd else Alignment.CenterStart)
                                    .fillMaxHeight().fillMaxWidth(fill.coerceIn(0f, 1f)).background(Color.White)
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Btn("Unlock 5 min", Modifier.weight(1f), bg = Color(0xFF141414), fg = if (can) Color.White else Color(0xFF6F6F6F), height = 56.dp, enabled = can) {
                        Store.unlockApp(pkg); open()
                    }
                    Btn("Stay focused", Modifier.weight(1f), bg = accent(), fg = Color.Black, height = 56.dp, weight = FontWeight.SemiBold) { stay() }
                }
            }
        }
    }
}
