package com.mos.launcher

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Needed only so Android lets MOS see media sessions. It ignores the notifications themselves. */
class MediaListener : NotificationListenerService()

data class NowPlaying(
    val title: String, val artist: String, val art: Bitmap?, val playing: Boolean, val pkg: String,
    /** Track length in ms (0 when unknown), and the position the player last reported. */
    val duration: Long, val position: Long, val positionAt: Long, val speed: Float,
    /** The player accepts seeking. */
    val canSeek: Boolean = false,
) {
    /** Where the track is now, moving on from the last report while it plays. */
    fun positionNow(): Long {
        val p = if (playing) position + ((SystemClock.elapsedRealtime() - positionAt) * speed).toLong() else position
        return if (duration > 0) p.coerceIn(0, duration) else p.coerceAtLeast(0)
    }
}

/** What's playing, from the phone's active media sessions, and the controls for it. */
object Media {
    var now by mutableStateOf<NowPlaying?>(null); private set

    private var manager: MediaSessionManager? = null
    private var controller: MediaController? = null
    private val main = Handler(Looper.getMainLooper())

    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = update()
        override fun onPlaybackStateChanged(state: PlaybackState?) = update()
        override fun onSessionDestroyed() { pick(manager?.let { m -> sessions(m) } ?: emptyList()) }
    }
    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { list -> pick(list ?: emptyList()) }

    fun allowed(ctx: Context): Boolean {
        val me = ComponentName(ctx, MediaListener::class.java).flattenToString()
        val on = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: ""
        return on.split(':').any { it.equals(me, ignoreCase = true) }
    }

    private var lastCtx: Context? = null
    private fun sessions(m: MediaSessionManager): List<MediaController> {
        val c = lastCtx ?: return emptyList()
        return runCatching { m.getActiveSessions(ComponentName(c, MediaListener::class.java)) }.getOrDefault(emptyList())
    }

    /** Starts (or refreshes) following media sessions. Safe to call on every resume. */
    fun start(ctx: Context) {
        val app = ctx.applicationContext
        lastCtx = app
        if (!allowed(app)) { now = null; return }
        val m = manager ?: app.getSystemService(MediaSessionManager::class.java)?.also { mgr ->
            runCatching { mgr.addOnActiveSessionsChangedListener(sessionsChanged, ComponentName(app, MediaListener::class.java), main) }
            manager = mgr
        } ?: return
        pick(sessions(m))
    }

    /** Follows the session that is playing, or else the most recent one. */
    private fun pick(list: List<MediaController>) {
        val best = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list.firstOrNull()
        if (best?.sessionToken != controller?.sessionToken) {
            controller?.unregisterCallback(callback)
            controller = best
            best?.registerCallback(callback, main)
        }
        update()
    }

    private fun update() {
        val c = controller
        val md = c?.metadata
        if (c == null || md == null) { now = null; return }
        val title = md.getString(MediaMetadata.METADATA_KEY_TITLE) ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: ""
        val artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) ?: ""
        val art = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        if (title.isBlank() && artist.isBlank()) { now = null; return }
        val st = c.playbackState
        now = NowPlaying(
            title, artist, art, st?.state == PlaybackState.STATE_PLAYING, c.packageName,
            md.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0),
            st?.position ?: 0, st?.lastPositionUpdateTime ?: SystemClock.elapsedRealtime(), st?.playbackSpeed?.takeIf { it > 0f } ?: 1f,
            (st?.actions ?: 0L) and PlaybackState.ACTION_SEEK_TO != 0L,
        )
    }

    fun playPause() {
        val c = controller ?: return
        if (c.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause() else c.transportControls.play()
    }

    fun next() { controller?.transportControls?.skipToNext() }
    fun seek(ms: Long) { controller?.transportControls?.seekTo(ms) }
    fun previous() { controller?.transportControls?.skipToPrevious() }

    /** Opens the app that is playing (its own player screen when it offers one). */
    fun open(ctx: Context) {
        val c = controller ?: return
        val pi = c.sessionActivity
        val sent = pi != null && runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                // Android 14+: we are on screen, so let the player's screen open from our tap.
                val o = android.app.ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                pi.send(ctx, 0, null, null, null, null, o.toBundle())
            } else pi.send()
        }.isSuccess
        if (sent) return
        Sys.launch(ctx, c.packageName)
    }
}
