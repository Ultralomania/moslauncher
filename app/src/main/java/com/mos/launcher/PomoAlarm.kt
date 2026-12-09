package com.mos.launcher

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * Pomodoro phase-end alerts that also fire while you're in another app or the screen is off:
 * an alarm at the phase's end wakes [PomoAlarmReceiver], which moves the timer on, plays the tone,
 * vibrates and posts a notification. With the launcher open, its own ticker gets there first and
 * calls [alert] the same way.
 */
object PomoAlarm {
    private const val CHANNEL = "pomodoro"
    private const val NOTE_ID = 7

    private fun pending(ctx: Context) = PendingIntent.getBroadcast(
        ctx, 0, Intent(ctx, PomoAlarmReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Exact alarms need "Alarms & reminders" on Android 12+; without it the alert can come a little late. */
    fun canExact(ctx: Context): Boolean {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return false
        return Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
    }

    fun schedule(ctx: Context, p: Pomo) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val pi = pending(ctx)
        am.cancel(pi)
        if (!p.running) return
        runCatching {
            if (canExact(ctx)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, p.endsAt, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, p.endsAt, pi)
        }
    }

    fun canNotify(ctx: Context) = Build.VERSION.SDK_INT < 33 ||
        ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun toneUri(): Uri = Store.pomoTone.takeIf { it.isNotEmpty() }?.let(Uri::parse)
        ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

    fun toneName(ctx: Context): String =
        if (Store.pomoTone.isEmpty()) "Default"
        else runCatching { RingtoneManager.getRingtone(ctx, toneUri())?.getTitle(ctx) }.getOrNull() ?: "Custom"

    /** Sound, vibration and a notification, each as set in Settings. */
    fun alert(ctx: Context, message: String, inApp: Boolean) {
        if (Store.pomoSound) playTone(ctx)
        if (Store.pomoVibrate) Sys.buzz(ctx)
        if (!inApp) notify(ctx, message)
    }

    fun playTone(ctx: Context) {
        runCatching {
            val r = RingtoneManager.getRingtone(ctx, toneUri()) ?: return
            r.audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            r.play()
            // Long ringtones would go on; a phase alert is a few seconds at most.
            Handler(Looper.getMainLooper()).postDelayed({ runCatching { r.stop() } }, 4000)
        }
    }

    private fun notify(ctx: Context, message: String) {
        if (!canNotify(ctx)) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        // The channel is silent: the tone and vibration are played above, so the settings apply.
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Pomodoro", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null); enableVibration(false)
            }
        )
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val n = android.app.Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Pomodoro")
            .setContentText(message)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(NOTE_ID, n) }
    }
}

class PomoAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Store.init(ctx)
        Pomodoro.tick(System.currentTimeMillis())?.let { PomoAlarm.alert(ctx, it, inApp = false) }
    }
}
