package com.mos.launcher

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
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
        val flags = if (android.os.Build.VERSION.SDK_INT >= 33) Context.RECEIVER_NOT_EXPORTED else 0
        registerReceiver(screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_USER_PRESENT)
        }, flags)
        registerReceiver(packages, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED); addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }, flags)
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(screen) }
        runCatching { unregisterReceiver(packages) }
        super.onDestroy()
    }

    /** When the screen last turned on or off, or the phone was unlocked (elapsed realtime). */
    private var screenEventAt = 0L
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { screenEventAt = SystemClock.elapsedRealtime() }
    }

    /** An app was installed, updated or removed: forget its icon so the new one shows. */
    private val packages = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { i.data?.schemeSpecificPart?.let(Sys::forgetIcon) }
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

    /** Battery level, followed only while the launcher is on screen. */
    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val level = i.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
            val scale = i.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100)
            if (level >= 0 && scale > 0) ui.battery = level * 100 / scale
            ui.charging = i.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1).let {
                it == android.os.BatteryManager.BATTERY_STATUS_CHARGING || it == android.os.BatteryManager.BATTERY_STATUS_FULL
            }
        }
    }

    override fun onPause() {
        super.onPause()
        inFront = false
        runCatching { unregisterReceiver(batteryReceiver) }
        Calories.stop(this)
    }

    override fun onResume() {
        resumedAt = System.currentTimeMillis()
        inFront = true
        // Sticky broadcast: registering also delivers the current level right away.
        registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        Media.start(this)
        Calories.start(this)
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
        // Some phones send the launcher a Home intent around locking and unlocking, sometimes a
        // second or two late. Obeying it dragged you back to Home in the middle of your first
        // swipes after unlocking. Home intents while locked, or within 3 s of the screen turning
        // on or off or of unlocking, are ignored.
        val locked = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        val asleep = getSystemService(PowerManager::class.java)?.isInteractive == false
        val nearUnlock = SystemClock.elapsedRealtime() - screenEventAt < 3000
        if (locked || asleep || nearUnlock) return
        ui.homeAnimate = hasFocus
        ui.homeRequests++
    }
}
