package com.mos.launcher

import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.concurrent.Executors

/**
 * Today's calories from MosCal (Rossen's calorie tracker) for the wheel on Home.
 * MosCal shares one read-only row through a provider guarded by a signature permission.
 */
object Calories {
    data class Today(val eaten: Double, val goal: Int, val protein: Int, val carbs: Int, val fat: Int) {
        // Rounded the way MosCal rounds, so both apps show the same numbers.
        val kcal get() = Math.round(eaten).toInt()
        val left get() = Math.round(goal - eaten).toInt()
    }

    const val PKG = "app.moscal"
    private const val PERM = "app.moscal.permission.READ_TODAY"
    private val URI: Uri = Uri.parse("content://app.moscal.today/today")
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var observer: ContentObserver? = null

    /** Null while MosCal isn't installed or can't be read: then Home shows the full-width clock. */
    var today by mutableStateOf<Today?>(null); private set

    fun start(ctx: Context) {
        val app = ctx.applicationContext
        load(app)
        if (observer == null && readable(app)) {
            observer = object : ContentObserver(main) { override fun onChange(selfChange: Boolean) = load(app) }
            runCatching { app.contentResolver.registerContentObserver(URI, false, observer!!) }
        }
    }

    fun stop(ctx: Context) {
        observer?.let { runCatching { ctx.applicationContext.contentResolver.unregisterContentObserver(it) } }
        observer = null
    }

    private fun readable(ctx: Context) =
        ctx.checkSelfPermission(PERM) == PackageManager.PERMISSION_GRANTED &&
            ctx.packageManager.resolveContentProvider("app.moscal.today", 0) != null

    private fun load(ctx: Context) = io.execute {
        val t = if (!readable(ctx)) null else runCatching {
            ctx.contentResolver.query(URI, null, null, null, null)?.use { c ->
                if (!c.moveToFirst()) null
                else Today(
                    eaten = c.getDouble(c.getColumnIndexOrThrow("kcal")),
                    goal = c.getInt(c.getColumnIndexOrThrow("goal_kcal")),
                    protein = Math.round(c.getDouble(c.getColumnIndexOrThrow("protein"))).toInt(),
                    carbs = Math.round(c.getDouble(c.getColumnIndexOrThrow("carbs"))).toInt(),
                    fat = Math.round(c.getDouble(c.getColumnIndexOrThrow("fat"))).toInt(),
                )
            }
        }.getOrNull()
        main.post { today = t }
    }
}
