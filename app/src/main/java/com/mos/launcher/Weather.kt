package com.mos.launcher

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.roundToInt

data class Wx(val temp: Int, val code: Int, val hi: Int, val lo: Int, val place: String, val at: Long)

/**
 * Current weather from Open-Meteo (free, no key). Uses coarse location only, rounded to about 1 km,
 * and refreshes at most every 30 minutes. The last result is kept so the tile shows right away.
 */
object Weather {
    var now by mutableStateOf<Wx?>(null); private set
    private var loaded = false
    private const val MAX_AGE = 30 * 60_000L

    fun hasPermission(ctx: Context) =
        ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("wx", Context.MODE_PRIVATE)

    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        runCatching {
            val o = JSONObject(prefs(ctx).getString("wx", null) ?: return)
            now = Wx(o.getInt("t"), o.getInt("c"), o.getInt("hi"), o.getInt("lo"), o.optString("p"), o.getLong("at"))
        }
    }

    /** A city typed in settings; when set, it is used instead of the phone's location. */
    fun city(ctx: Context): String = prefs(ctx).getString("city", "") ?: ""

    /** Looks [name] up with Open-Meteo's geocoder and uses it from now on. Blank clears it. */
    suspend fun setCity(ctx: Context, name: String): Boolean {
        val n = name.trim()
        if (n.isEmpty()) {
            prefs(ctx).edit().remove("city").remove("lat").remove("lon").apply()
            refresh(ctx, force = true)
            return true
        }
        val hit = withContext(Dispatchers.IO) {
            runCatching {
                val q = java.net.URLEncoder.encode(n, "UTF-8")
                val c = (URL("https://geocoding-api.open-meteo.com/v1/search?name=$q&count=1").openConnection() as HttpURLConnection)
                    .apply { connectTimeout = 8000; readTimeout = 8000 }
                val o = JSONObject(c.inputStream.bufferedReader().use { it.readText() }).getJSONArray("results").getJSONObject(0)
                Triple(o.getString("name"), o.getDouble("latitude"), o.getDouble("longitude"))
            }.getOrNull()
        } ?: return false
        prefs(ctx).edit().putString("city", hit.first).putFloat("lat", hit.second.toFloat()).putFloat("lon", hit.third.toFloat()).apply()
        refresh(ctx, force = true)
        return true
    }

    fun ready(ctx: Context) = hasPermission(ctx) || city(ctx).isNotEmpty()

    suspend fun refresh(ctx: Context, force: Boolean = false) {
        load(ctx)
        if (!ready(ctx)) return
        val last = now
        if (!force && last != null && System.currentTimeMillis() - last.at < MAX_AGE) return
        val wx = withContext(Dispatchers.IO) { fetch(ctx) } ?: return
        now = wx
        prefs(ctx).edit().putString("wx", JSONObject().apply {
            put("t", wx.temp); put("c", wx.code); put("hi", wx.hi); put("lo", wx.lo); put("p", wx.place); put("at", wx.at)
        }.toString()).apply()
    }

    private suspend fun fetch(ctx: Context): Wx? {
        val city = city(ctx)
        val loc = if (city.isEmpty()) location(ctx) ?: return null else null
        val p = prefs(ctx)
        val lat = "%.2f".format(Locale.US, loc?.latitude ?: p.getFloat("lat", 0f).toDouble())
        val lon = "%.2f".format(Locale.US, loc?.longitude ?: p.getFloat("lon", 0f).toDouble())
        val url = URL(
            "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                "&current=temperature_2m,weather_code&daily=temperature_2m_max,temperature_2m_min" +
                "&timezone=auto&forecast_days=1"
        )
        return runCatching {
            val c = (url.openConnection() as HttpURLConnection).apply { connectTimeout = 8000; readTimeout = 8000 }
            val body = c.inputStream.bufferedReader().use { it.readText() }
            c.disconnect()
            val o = JSONObject(body)
            val cur = o.getJSONObject("current")
            val d = o.getJSONObject("daily")
            Wx(
                temp = cur.getDouble("temperature_2m").roundToInt(),
                code = cur.getInt("weather_code"),
                hi = d.getJSONArray("temperature_2m_max").getDouble(0).roundToInt(),
                lo = d.getJSONArray("temperature_2m_min").getDouble(0).roundToInt(),
                place = if (loc != null) place(ctx, loc) else city,
                at = System.currentTimeMillis(),
            )
        }.getOrNull()
    }

    @Suppress("MissingPermission", "DEPRECATION")
    private suspend fun location(ctx: Context): Location? {
        val lm = ctx.getSystemService(LocationManager::class.java) ?: return null
        val known = lm.getProviders(true).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
        if (known != null && System.currentTimeMillis() - known.time < 6 * 3600_000L) return known
        if (Build.VERSION.SDK_INT >= 30) {
            val order = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER)
            for (p in order.filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }) {
                val fresh = withTimeoutOrNull(10_000) {
                    suspendCancellableCoroutine<Location?> { cont ->
                        runCatching { lm.getCurrentLocation(p, null, ctx.mainExecutor) { cont.resume(it) } }
                            .onFailure { cont.resume(null) }
                    }
                }
                if (fresh != null) return fresh
            }
        }
        return known
    }

    @Suppress("DEPRECATION")
    private fun place(ctx: Context, loc: Location): String = runCatching {
        if (!Geocoder.isPresent()) return ""
        val a = Geocoder(ctx, Locale.getDefault()).getFromLocation(loc.latitude, loc.longitude, 1)?.firstOrNull()
        a?.locality ?: a?.subAdminArea ?: a?.adminArea ?: ""
    }.getOrDefault("")

    /** WMO weather code to a short word. */
    fun describe(code: Int) = when (code) {
        0 -> "Clear"
        1 -> "Mostly clear"
        2 -> "Partly cloudy"
        3 -> "Cloudy"
        45, 48 -> "Fog"
        51, 53, 55, 56, 57 -> "Drizzle"
        61, 63, 66 -> "Rain"
        65, 67 -> "Heavy rain"
        71, 73, 77 -> "Snow"
        75 -> "Heavy snow"
        80, 81, 82 -> "Showers"
        85, 86 -> "Snow showers"
        95, 96, 99 -> "Thunderstorm"
        else -> "—"
    }

    private val WEATHER_PKGS = listOf(
        "com.miui.weather2", "com.sec.android.daemonapp", "com.google.android.apps.weather",
        "com.oneplus.weather", "com.coloros.weather2", "com.huawei.android.totemweather", "com.accuweather.android",
    )

    /** Opens the phone's weather app; returns false when none was found. */
    fun openApp(ctx: Context): Boolean {
        val pm = ctx.packageManager
        val pkg = WEATHER_PKGS.firstOrNull { pm.getLaunchIntentForPackage(it) != null }
            ?: Sys.loadApps(ctx).firstOrNull { it.pkg.contains("weather", true) || it.label.contains("weather", true) }?.pkg
            ?: return false
        val i = pm.getLaunchIntentForPackage(pkg) ?: return false
        return runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }
}
