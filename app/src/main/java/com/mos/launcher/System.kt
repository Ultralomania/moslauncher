package com.mos.launcher

import android.Manifest
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.CalendarContract
import android.provider.Settings
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap

data class AppInfo(val pkg: String, val label: String, val cat: Int)

data class Ev(val title: String, val begin: Long, val end: Long, val allDay: Boolean, val location: String)

/** Everything that talks to Android: apps, icons, launching, calendar, permissions. */
object Sys {
    fun loadApps(ctx: Context): List<AppInfo> {
        val pm = ctx.packageManager
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(i, 0)
            .map { AppInfo(it.activityInfo.packageName, it.loadLabel(pm).toString(), it.activityInfo.applicationInfo.category) }
            .filter { it.pkg != ctx.packageName }
            .distinctBy { it.pkg }
            .sortedBy { it.label.lowercase() }
    }

    private val icons = HashMap<String, ImageBitmap?>()

    fun icon(ctx: Context, pkg: String): ImageBitmap? = icons.getOrPut(pkg) {
        runCatching { ctx.packageManager.getApplicationIcon(pkg).toBitmap(144, 144).asImageBitmap() }.getOrNull()
    }

    fun forgetIcons() = icons.clear()
    fun forgetIcon(pkg: String) { icons.remove(pkg) }

    /** Opens [pkg], or the unlock screen when it is locked. */
    fun launch(ctx: Context, pkg: String) {
        if (Store.isLocked(pkg)) {
            showBlock(ctx, pkg)
            return
        }
        val i = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return
        ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private val CLOCK_PKGS = listOf(
        "com.google.android.deskclock", "com.sec.android.app.clockpackage", "com.android.deskclock",
        "com.oneplus.deskclock", "com.coloros.alarmclock", "com.huawei.deskclock", "com.motorola.timeweatherwidget",
    )

    /** Opens the phone's clock app on its alarms; falls back to any installed clock app. */
    fun openClock(ctx: Context) {
        val pm = ctx.packageManager
        val alarms = Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (alarms.resolveActivity(pm) != null && runCatching { ctx.startActivity(alarms) }.isSuccess) return
        val pkg = CLOCK_PKGS.firstOrNull { pm.getLaunchIntentForPackage(it) != null }
            ?: loadApps(ctx).firstOrNull { it.pkg.contains("clock", true) || it.label.contains("clock", true) }?.pkg
            ?: return
        pm.getLaunchIntentForPackage(pkg)?.let { runCatching { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    }

    fun showBlock(ctx: Context, pkg: String) {
        ctx.startActivity(
            Intent(ctx, BlockActivity::class.java)
                .putExtra(BlockActivity.EXTRA_PKG, pkg)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        )
    }

    /** Opens the phone's calendar app at the given time, or just the calendar app. */
    fun openCalendar(ctx: Context, at: Long) {
        val uri = CalendarContract.CONTENT_URI.buildUpon().appendPath("time").also { ContentUris.appendId(it, at) }.build()
        val tries = listOf(
            Intent(Intent.ACTION_VIEW, uri),
            Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR),
        )
        for (i in tries) if (runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
    }

    fun goHome(ctx: Context) {
        ctx.startActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    fun openSettings(ctx: Context, action: String) {
        runCatching { ctx.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    fun openAppInfo(ctx: Context, pkg: String) {
        runCatching {
            ctx.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$pkg"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    // ---------- permissions ----------

    fun hasCalendar(ctx: Context) =
        ctx.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    fun hasUsageAccess(ctx: Context): Boolean {
        val ops = ctx.getSystemService(AppOpsManager::class.java) ?: return false
        val mode = if (Build.VERSION.SDK_INT >= 29)
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        else @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun hasBlocker(ctx: Context): Boolean {
        val me = ComponentName(ctx, BlockerService::class.java).flattenToString()
        val on = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        return on.split(':').any { it.equals(me, ignoreCase = true) }
    }

    fun isDefaultHome(ctx: Context): Boolean {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return ctx.packageManager.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName == ctx.packageName
    }

    /** The app most recently brought to the front, from UsageStats (needs usage access). */
    /**
     * The last app resumed between [from] and [to] (ignoring the block screen), and the time of the
     * newest event read; null when usage access isn't allowed.
     */
    fun foregroundEvents(ctx: Context, from: Long, to: Long): Pair<String?, Long>? {
        val usm = ctx.getSystemService(UsageStatsManager::class.java) ?: return null
        val events = runCatching { usm.queryEvents(from, to) }.getOrNull() ?: return null
        val e = UsageEvents.Event()
        var last: String? = null
        var newest = from
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            newest = maxOf(newest, e.timeStamp)
            if (e.eventType == 1 && e.className?.endsWith("BlockActivity") != true) last = e.packageName
        }
        return last to newest
    }

    fun buzz(ctx: Context) {
        @Suppress("DEPRECATION")
        val v = ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
        runCatching { v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 180, 120, 180), -1)) }
    }

    // ---------- calendar ----------

    fun loadEvents(ctx: Context, from: Long, to: Long): List<Ev> {
        if (!hasCalendar(ctx)) return emptyList()
        val b = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(b, from)
        ContentUris.appendId(b, to)
        val proj = arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.EVENT_LOCATION,
        )
        val out = ArrayList<Ev>()
        runCatching {
            ctx.contentResolver.query(b.build(), proj, null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
                while (c.moveToNext()) {
                    out += Ev(
                        title = c.getString(0) ?: "(no title)",
                        begin = c.getLong(1),
                        end = c.getLong(2),
                        allDay = c.getInt(3) == 1,
                        location = c.getString(4) ?: "",
                    )
                }
            }
        }
        return out
    }
}
