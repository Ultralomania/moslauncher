package com.mos.launcher

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.mos.launcher.ui.LauncherApp
import com.mos.launcher.ui.Ui

class MainActivity : ComponentActivity() {
    private val ui = Ui()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        enableEdgeToEdge()
        setContent { LauncherApp(ui, ::applyStatusBar) }
    }

    /** Hides the status bar; a swipe down from the top still shows it and the notifications. */
    fun applyStatusBar() {
        val c = WindowCompat.getInsetsController(window, window.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (Store.hideStatus) c.hide(WindowInsetsCompat.Type.statusBars()) else c.show(WindowInsetsCompat.Type.statusBars())
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyStatusBar()
    }

    override fun onResume() {
        super.onResume()
        ui.resumes++
        applyStatusBar()
    }

    /** Pressing Home while the launcher is open goes back to the Home panel. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        ui.homeRequests++
    }
}
