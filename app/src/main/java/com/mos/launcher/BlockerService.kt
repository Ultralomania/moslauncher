package com.mos.launcher

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent

/**
 * Watches which app is in front and covers apps from a locked category with [BlockActivity].
 *
 * Two signals: window-change events from accessibility (instant), and a UsageStats poll every
 * 2 seconds, which catches apps opened before a lock began or after a 5 minute unlock ran out.
 */
class BlockerService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private var lastPkg: String? = null
    private val launchable = HashMap<String, Boolean>()

    private val poll = object : Runnable {
        override fun run() {
            val pkg = Sys.foregroundPkg(this@BlockerService) ?: lastPkg
            if (pkg != null) check(pkg)
            handler.postDelayed(this, 2000)
        }
    }

    override fun onServiceConnected() {
        Store.init(this)
        handler.post(poll)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        // Keyboards, the notification shade and dialogs also fire this; only follow real apps.
        if (pkg != packageName && !isLaunchable(pkg)) return
        lastPkg = pkg
        check(pkg)
    }

    private fun isLaunchable(pkg: String) = launchable.getOrPut(pkg) {
        packageManager.getLaunchIntentForPackage(pkg) != null
    }

    private fun check(pkg: String) {
        if (pkg == packageName || BlockActivity.visible) return
        if (Store.isLocked(pkg)) Sys.showBlock(this, pkg)
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        handler.removeCallbacks(poll)
        super.onDestroy()
    }
}
