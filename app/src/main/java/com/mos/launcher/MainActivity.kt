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
    companion object {
        /** True while the launcher is on screen; alerts then skip the notification. */
        @Volatile var inFront = false
    }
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
        val returning = hasFocus && !this.hasFocus && justResumed()
        this.hasFocus = hasFocus
        if (hasFocus) applyStatusBar()
        // Android restores the keyboard of a text box that had focus when you left; we don't want it back.
        if (returning) window.decorView.post {
            WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.ime())
        }
    }

    private var resumedAt = 0L
    /** Focus also comes back when one of our own sheets closes; only act right after coming back. */
    private fun justResumed() = System.currentTimeMillis() - resumedAt < 3000

    override fun onPause() {
        super.onPause()
        inFront = false
    }

    override fun onResume() {
        resumedAt = System.currentTimeMillis()
        inFront = true
        Media.start(this)
        super.onResume()
        ui.resumes++
        applyStatusBar()
    }

    private var hasFocus = false

    /**
     * Home goes back to the Home panel. Pressed while the launcher is in front, it slides there.
     * Arriving from an app or the lock screen, it jumps there at once, before you can see it,
     * so a slide can't still be running (and drag you back to Home) once you start swiping.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        ui.homeAnimate = hasFocus
        ui.homeRequests++
    }
}
