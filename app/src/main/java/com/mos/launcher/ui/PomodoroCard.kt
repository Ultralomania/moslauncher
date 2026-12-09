package com.mos.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mos.launcher.DAY_SHORT
import com.mos.launcher.PRESETS
import com.mos.launcher.PomoCfg
import com.mos.launcher.Pomodoro
import com.mos.launcher.Store
import java.time.LocalDate

/** "1h 20m", "45m", "0m". */
fun dur(sec: Int): String {
    val m = sec / 60
    return when {
        m >= 60 && m % 60 == 0 -> "${m / 60}h"
        m >= 60 -> "${m / 60}h ${"%02d".format(m % 60)}m"
        else -> "${m}m"
    }
}

fun PomoCfg.label() = "$focusMin / $breakMin × $rounds"

@Composable
fun PomodoroCard(now: Long) {
    val p = Store.pomo
    val cfg = Store.cfg
    val rem = Pomodoro.remaining(p, now)
    val len = Pomodoro.length(p.phase)

    val today = LocalDate.now().toEpochDay()
    val todaySec = Pomodoro.daySec(today, now)
    val goalSec = cfg.goalMin * 60
    val streak = Pomodoro.streak(now)

    Tile(Modifier.fillMaxWidth(), pad = 16.dp, arrangement = Arrangement.spacedBy(14.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Lbl("Pomodoro")
            Lbl((if (p.phase == "focus") "Focus" else "Break") + " · round ${p.round} of ${cfg.rounds}")
        }
        Txt(fmt(rem.toLong()), 84.sp, weight = FontWeight.Medium, num = true, spacing = (-3).sp, lineHeight = 80.sp, lines = 1)
        Box(Modifier.fillMaxWidth().height(4.dp).clip(Shape).background(Raised)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth((1f - rem.toFloat() / len).coerceIn(0f, 1f)).background(accent()))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Gap)) {
            Btn(
                if (p.running) "Pause" else if (rem < len) "Resume" else "Start",
                Modifier.weight(1f), bg = accent(), fg = Color.Black, weight = FontWeight.SemiBold,
            ) { Pomodoro.toggle(System.currentTimeMillis()) }
            Btn("Reset", Modifier.weight(1f)) { Pomodoro.reset(System.currentTimeMillis()) }
            Btn("Skip", Modifier.weight(1f)) { Pomodoro.skip(System.currentTimeMillis()) }
        }

        // Today, this week, streak.
        Row(horizontalArrangement = Arrangement.spacedBy(Gap)) {
            Stat("Today", dur(todaySec), Modifier.weight(1f))
            Stat("This week", dur(Pomodoro.weekSec(now)), Modifier.weight(1f))
            Stat("Streak", if (streak == 1) "1 day" else "$streak days", Modifier.weight(1f), if (streak > 0) accent() else Color.White)
        }

        // Daily goal progress.
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Lbl("Daily goal · ${dur(goalSec)}")
                Lbl(if (todaySec >= goalSec) "Done" else dur(goalSec - todaySec) + " to go", if (todaySec >= goalSec) accent() else Muted)
            }
            Box(Modifier.fillMaxWidth().height(4.dp).clip(Shape).background(Raised)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth((todaySec.toFloat() / goalSec).coerceIn(0f, 1f)).background(accent()))
            }
        }

        // This week, Monday to Sunday. Days that met the goal are in the accent colour.
        val monday = Pomodoro.weekStart()
        val week = (0 until 7).map { Pomodoro.daySec(monday + it, now) }
        val top = maxOf(goalSec, week.max()).toFloat()
        Row(Modifier.fillMaxWidth().height(84.dp), horizontalArrangement = Arrangement.spacedBy(Gap)) {
            week.forEachIndexed { i, sec ->
                val day = monday + i
                Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                        Box(
                            Modifier.fillMaxWidth().fillMaxHeight((sec / top).coerceIn(0.03f, 1f)).clip(BarShape)
                                .background(if (sec >= goalSec) accent() else if (day > today) Color(0xFF1C1C1C) else Color(0xFF3A3A3A))
                        )
                    }
                    Txt(DAY_SHORT[i].take(2), 10.sp, if (day == today) Color.White else Muted, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
    }

}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier, color: Color = Color.White) = Column(
    modifier.clip(Shape).background(Bg).padding(10.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
) {
    Txt(label.uppercase(), 10.sp, Muted, spacing = 0.8.sp, lines = 1)
    Txt(value, 18.sp, color, FontWeight.Medium, num = true, lines = 1)
}

private val BarShape = androidx.compose.foundation.shape.RoundedCornerShape(3.dp)
