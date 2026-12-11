package com.mos.launcher

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.provider.Telephony
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** A folder or a task. Tasks carry a deadline as an epoch day (null = no deadline). */
data class TaskNode(
    val id: Long,
    val name: String,
    val folder: Boolean,
    val open: Boolean = true,
    val done: Boolean = false,
    val due: Long? = null,
    /** Optional time on the due day, in minutes after midnight. */
    val dueMin: Int? = null,
    val kids: List<TaskNode> = emptyList(),
    /** Epoch day the task was picked for ("do it today"). Unfinished picks carry over to the next day. */
    val plan: Long? = null,
    /** Epoch day it was checked off. */
    val doneDay: Long? = null,
)

val DAY_SHORT = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

fun hm(min: Int) = "%02d:%02d".format(min / 60, min % 60)

/**
 * A lock window. [days] is a bitmask, bit 0 = Monday … bit 6 = Sunday.
 * When startMin >= endMin the window runs past midnight (00:00 to 00:00 = all day).
 */
data class Schedule(val days: Int, val startMin: Int, val endMin: Int) {
    /** If the window is active at [now], the epoch millis when it ends, else 0. */
    fun activeUntil(now: Long): Long {
        val zone = ZoneId.systemDefault()
        val t = Instant.ofEpochMilli(now).atZone(zone)
        val m = t.hour * 60 + t.minute
        val today = t.toLocalDate()
        fun on(d: LocalDate) = days and (1 shl (d.dayOfWeek.value - 1)) != 0
        fun at(d: LocalDate, min: Int) =
            d.atStartOfDay(zone).plusMinutes(min.toLong()).toInstant().toEpochMilli()
        if (startMin < endMin) {
            if (on(today) && m >= startMin && m < endMin) return at(today, endMin)
        } else {
            if (on(today) && m >= startMin) return at(today.plusDays(1), endMin)
            if (on(today.minusDays(1)) && m < endMin) return at(today, endMin)
        }
        return 0
    }

    fun describe(): String {
        val d = when (days) {
            0x7F -> "Every day"
            0x1F -> "Weekdays"
            0x60 -> "Weekends"
            0 -> "No days"
            else -> (0..6).filter { days and (1 shl it) != 0 }.joinToString(", ") { DAY_SHORT[it] }
        }
        return when {
            startMin == 0 && endMin == 0 -> "$d, all day"
            startMin == 0 -> "$d until ${hm(endMin)}"
            else -> "$d ${hm(startMin)} to ${hm(endMin)}"
        }
    }
}

data class Category(val id: Long, val name: String, val packages: List<String>, val schedule: Schedule?)

data class Pomo(
    val phase: String = "focus",
    val round: Int = 1,
    val running: Boolean = false,
    val endsAt: Long = 0,
    val left: Int = FOCUS_SEC,
    /** When the current running focus stretch began (0 when not running). */
    val segStart: Long = 0,
)

/** How sessions are set up, plus the daily focus goal, all in minutes. */
data class PomoCfg(val focusMin: Int = 25, val breakMin: Int = 5, val rounds: Int = 4, val goalMin: Int = 120)

val PRESETS = listOf(
    PomoCfg(25, 5, 4), PomoCfg(40, 10, 2), PomoCfg(50, 10, 2), PomoCfg(90, 15, 1),
)

const val FOCUS_SEC = 25 * 60
const val BREAK_SEC = 5 * 60
const val UNLOCK_MS = 5 * 60_000L

val ACCENTS = listOf(
    0xFFFF6A2BL, 0xFFFFA62BL, 0xFFFFD23FL, 0xFF9BE15DL, 0xFF6EE7A8L, 0xFF2DD4BFL,
    0xFF5AC8FAL, 0xFF4C8DFFL, 0xFFA57BFFL, 0xFFFF5FA2L, 0xFFFF4D4DL, 0xFFFFFFFFL,
)

private val SOCIAL_PKGS = setOf(
    "com.instagram.android", "com.reddit.frontpage", "com.twitter.android", "com.facebook.katana",
    "com.zhiliaoapp.musically", "com.ss.android.ugc.trill", "com.snapchat.android",
    "com.pinterest", "com.linkedin.android", "org.telegram.messenger", "com.discord",
)

/** All launcher state. Snapshot-backed so Compose redraws on change; persisted to SharedPreferences. */
object Store {
    private var prefs: SharedPreferences? = null
    private var appCtx: Context? = null

    var tasks by mutableStateOf(listOf<TaskNode>()); private set
    var categories by mutableStateOf(listOf<Category>()); private set
    var home by mutableStateOf(listOf<String>()); private set
    var accent by mutableLongStateOf(ACCENTS[0]); private set
    var mono by mutableStateOf(true); private set
    var hideStatus by mutableStateOf(true); private set
    /** Pomodoro phase-end alert: sound, which tone ("" = default notification sound), vibration. */
    /** Liquid glass tiles (default) or the original solid ones. */
    var glass by mutableStateOf(true); private set
    /** App names under the icons in the Apps panel. */
    var appNames by mutableStateOf(true); private set
    /** Ticked tasks vanish from Focus and the Today tile instead of staying crossed out. */
    var hideDone by mutableStateOf(false); private set
    /** The same for Home's Today tile, separately: by default today's ticked tasks stay there. */
    var hideDoneHome by mutableStateOf(false); private set
    /** Sync: the private repo ("owner/name"), its token, and when it last synced. */
    var syncRepo by mutableStateOf(""); private set
    var syncToken by mutableStateOf(""); private set
    var lastSync by mutableLongStateOf(0L); private set
    /** Sync on its own every this many minutes while the launcher runs; 0 = only by hand. */
    var syncEvery by mutableIntStateOf(30); private set
    /** The MosCal calorie wheel next to the clock (shown only when MosCal is installed). */
    var calWheel by mutableStateOf(true); private set
    /** When each task last changed, and deleted ones (tombstones), so sync can tell which copy is newer. */
    private var taskStamps: Map<Long, Long> = emptyMap()
    private var taskTombs: Map<Long, Long> = emptyMap()
    /** Swipe left and right between Home, Focus and Apps; off means the bottom tabs only. */
    var swipeTabs by mutableStateOf(true); private set
    var pomoSound by mutableStateOf(true); private set
    var pomoTone by mutableStateOf(""); private set
    var pomoVibrate by mutableStateOf(true); private set
    /** Apps left out of Home and the Apps list; they still show up in search. */
    var hidden by mutableStateOf(setOf<String>()); private set
    var unlocks by mutableStateOf(mapOf<String, Long>()); private set
    var pomo by mutableStateOf(Pomo()); private set
    var cfg by mutableStateOf(PomoCfg()); private set
    /** Focused seconds per day, keyed by epoch day. */
    var focusLog by mutableStateOf(mapOf<Long, Int>()); private set
    /** Focused seconds per day from other devices (the laptop TUI), by device. Added to ours in the stats. */
    var otherFocus by mutableStateOf(mapOf<String, Map<Long, Int>>()); private set
    /** When the daily goal last changed, so sync keeps the newer goal. */
    private var goalUpdated = 0L
    private var nextId = 1L

    fun putCfg(c: PomoCfg) {
        if (c.goalMin != cfg.goalMin) goalUpdated = System.currentTimeMillis()
        cfg = c; save()
    }

    /** Credits focused time from [start] to [end], split at midnight. */
    fun addFocus(start: Long, end: Long) {
        if (end <= start) return
        val zone = ZoneId.systemDefault()
        val log = focusLog.toMutableMap()
        var s = start
        while (s < end) {
            val day = Instant.ofEpochMilli(s).atZone(zone).toLocalDate()
            val e = minOf(end, day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
            log[day.toEpochDay()] = (log[day.toEpochDay()] ?: 0) + ((e - s) / 1000).toInt()
            s = e
        }
        // Keep a year of history.
        val cutoff = LocalDate.now().toEpochDay() - 366
        focusLog = log.filterKeys { it >= cutoff }
        save()
    }

    fun init(ctx: Context) {
        if (prefs != null) return
        prefs = ctx.applicationContext.getSharedPreferences("mos", Context.MODE_PRIVATE)
        appCtx = ctx.applicationContext
        load()
    }

    // ---------- locks ----------

    fun categoryOf(pkg: String) = categories.firstOrNull { pkg in it.packages }

    /** When [pkg]'s lock ends (epoch millis), or 0 when it is open. */
    fun lockEnd(pkg: String, now: Long = System.currentTimeMillis()): Long {
        if ((unlocks[pkg] ?: 0L) > now) return 0
        return categoryOf(pkg)?.schedule?.activeUntil(now) ?: 0
    }

    fun isLocked(pkg: String, now: Long = System.currentTimeMillis()) = lockEnd(pkg, now) > 0

    fun categoryLocked(c: Category, now: Long = System.currentTimeMillis()) =
        (c.schedule?.activeUntil(now) ?: 0L) > 0

    fun unlockApp(pkg: String) {
        val now = System.currentTimeMillis()
        unlocks = unlocks.filterValues { it > now } + (pkg to now + UNLOCK_MS)
        save()
    }

    // ---------- mutations ----------

    /** Random, below 2^53, so ids made on the phone and on the laptop never clash. */
    fun newId(): Long = (1L shl 40) + kotlin.random.Random.nextLong(1L shl 52)

    fun putTasks(t: List<TaskNode>) {
        val (s, d) = Sync.stamp(tasks, t, taskStamps, taskTombs, System.currentTimeMillis())
        taskStamps = s; taskTombs = d
        tasks = t; save()
    }

    fun putSyncEvery(min: Int) { syncEvery = min; save() }
    fun putCalWheel(on: Boolean) { calWheel = on; save() }
    fun putSync(repo: String, token: String) { syncRepo = repo.trim(); syncToken = token.trim(); save() }

    /** Merges [remote] into the local tasks and returns the merged list to write back. */
    /**
     * Pomodoro stats from the sync file: every device keeps its own per-day totals and the stats add
     * them up. Per device and day the larger number wins (a device's totals only grow), so a fresh
     * install can't wipe its history. The goal: the newer one wins.
     */
    fun applyFocusSync(remote: Map<String, Map<Long, Int>>, goal: Int?, goalAt: Long) {
        val mine = remote[Sync.DEVICE].orEmpty()
        focusLog = (focusLog.keys + mine.keys).associateWith { maxOf(focusLog[it] ?: 0, mine[it] ?: 0) }
        val others = otherFocus.toMutableMap()
        for ((dev, log) in remote) if (dev != Sync.DEVICE) {
            val cur = others[dev].orEmpty()
            others[dev] = (cur.keys + log.keys).associateWith { maxOf(cur[it] ?: 0, log[it] ?: 0) }
        }
        otherFocus = others
        if (goal != null && goalAt > goalUpdated) { cfg = cfg.copy(goalMin = goal); goalUpdated = goalAt }
        save()
    }

    /** Every device's per-day focus seconds, ours under [Sync.DEVICE], for writing back. */
    fun focusAll(): Map<String, Map<Long, Int>> = otherFocus + (Sync.DEVICE to focusLog)
    fun goalStamp() = goalUpdated

    fun applySync(remote: List<Sync.Flat>): List<Sync.Flat> {
        val now = System.currentTimeMillis()
        val merged = Sync.merge(Sync.flatten(tasks, taskStamps, taskTombs), remote)
            .filter { !it.deleted || now - it.updated < 90L * 24 * 3600 * 1000 }
        val open = HashMap<Long, Boolean>()
        fun walk(l: List<TaskNode>) { l.forEach { open[it.id] = it.open; walk(it.kids) } }
        walk(tasks)
        tasks = Sync.build(merged, open)
        taskStamps = merged.filter { !it.deleted }.associate { it.id to it.updated }
        taskTombs = merged.filter { it.deleted }.associate { it.id to it.updated }
        lastSync = now
        save()
        return merged
    }
    fun putCategories(c: List<Category>) { categories = c; save() }
    fun putHome(h: List<String>) { home = h; save() }
    /** [keep] false while dragging the hue bar: the colour changes live and is saved on release. */
    fun putAccent(a: Long, keep: Boolean = true) { accent = a; if (keep) save() }
    fun putMono(m: Boolean) { mono = m; save() }
    fun putHideStatus(h: Boolean) { hideStatus = h; save() }
    fun putPomoSound(on: Boolean) { pomoSound = on; save() }
    fun putGlass(on: Boolean) { glass = on; save() }
    fun putAppNames(on: Boolean) { appNames = on; save() }
    fun putHideDone(on: Boolean) { hideDone = on; save() }
    fun putHideDoneHome(on: Boolean) { hideDoneHome = on; save() }
    fun putSwipeTabs(on: Boolean) { swipeTabs = on; save() }
    fun putPomoTone(uri: String) { pomoTone = uri; save() }
    fun putPomoVibrate(on: Boolean) { pomoVibrate = on; save() }
    /** Hidden apps have no category (and so no lock); unhiding puts them in "Other". */
    fun toggleHidden(pkg: String) {
        if (pkg in hidden) { hidden = hidden - pkg; save(); return }
        hidden = hidden + pkg
        categories = categories.map { it.copy(packages = it.packages - pkg) }
        home = home - pkg
        save()
    }
    fun putPomo(p: Pomo) { pomo = p; save(); appCtx?.let { PomoAlarm.schedule(it, p) } }

    fun togglePin(pkg: String) = putHome(if (pkg in home) home - pkg else home + pkg)

    /** Puts [pkg] in category [catId] (or none when null). */
    fun moveApp(pkg: String, catId: Long?) = putCategories(categories.map { c ->
        val without = c.packages - pkg
        c.copy(packages = if (c.id == catId) without + pkg else without)
    })

    /** First-run defaults: sort the phone's apps into categories and pick home tiles. */
    fun seed(ctx: Context, apps: List<AppInfo>) {
        val p = prefs ?: return
        if (p.getBoolean("seeded", false) || apps.isEmpty()) return
        val pm = ctx.packageManager
        val have = apps.map { it.pkg }.toSet()
        fun def(i: Intent) = runCatching {
            pm.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        }.getOrNull()?.takeIf { it in have }

        val essentials = listOfNotNull(
            def(Intent(Intent.ACTION_DIAL)),
            runCatching { Telephony.Sms.getDefaultSmsPackage(ctx) }.getOrNull()?.takeIf { it in have },
            def(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)),
            def(Intent(AlarmClock.ACTION_SHOW_ALARMS)),
            def(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=home"))),
            def(Intent(Settings.ACTION_SETTINGS)),
        ).distinct()
        val browser = def(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")))
        val mail = def(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")))

        val taken = essentials.toMutableSet()
        fun pick(pred: (AppInfo) -> Boolean): List<String> =
            apps.filter { it.pkg !in taken && pred(it) }.map { it.pkg }.also { taken += it }

        val work = pick { it.pkg == mail || it.cat == ApplicationInfo.CATEGORY_PRODUCTIVITY }
        val social = pick { it.cat == ApplicationInfo.CATEGORY_SOCIAL || it.pkg in SOCIAL_PKGS }
        val media = pick {
            it.cat == ApplicationInfo.CATEGORY_VIDEO || it.cat == ApplicationInfo.CATEGORY_AUDIO ||
                it.cat == ApplicationInfo.CATEGORY_IMAGE
        }
        val games = pick { it.cat == ApplicationInfo.CATEGORY_GAME }

        categories = listOf(
            Category(newId(), "Essentials", essentials, null),
            Category(newId(), "Work", work, null),
            Category(newId(), "Social", social, Schedule(0x1F, 9 * 60, 17 * 60)),
            Category(newId(), "Media", media, null),
            Category(newId(), "Games", games, Schedule(0x7F, 0, 20 * 60)),
        )
        home = (essentials + listOfNotNull(browser, mail)).distinct().take(8)
        p.edit().putBoolean("seeded", true).apply()
        save()
    }

    // ---------- persistence ----------

    private fun save() {
        val p = prefs ?: return
        p.edit()
            .putString("tasks", JSONArray(tasks.map(::taskJson)).toString())
            .putString("cats", JSONArray(categories.map(::catJson)).toString())
            .putString("home", JSONArray(home).toString())
            .putLong("accent", accent)
            .putBoolean("mono", mono)
            .putBoolean("hideStatus", hideStatus)
            .putBoolean("pomoSound", pomoSound)
            .putBoolean("glass", glass)
            .putBoolean("appNames", appNames)
            .putBoolean("hideDone", hideDone)
            .putBoolean("hideDoneHome", hideDoneHome)
            .putString("syncRepo", syncRepo)
            .putString("syncToken", syncToken)
            .putLong("lastSync", lastSync)
            .putInt("syncEvery", syncEvery)
            .putBoolean("calWheel", calWheel)
            .putString("taskStamps", JSONObject(taskStamps.mapKeys { it.key.toString() }).toString())
            .putString("taskTombs", JSONObject(taskTombs.mapKeys { it.key.toString() }).toString())
            .putBoolean("swipeTabs", swipeTabs)
            .putString("pomoTone", pomoTone)
            .putBoolean("pomoVibrate", pomoVibrate)
            .putString("hidden", JSONArray(hidden.toList()).toString())
            .putString("unlocks", JSONObject(unlocks.mapValues { it.value }).toString())
            .putString("pomo", JSONObject().apply {
                put("phase", pomo.phase); put("round", pomo.round); put("running", pomo.running)
                put("endsAt", pomo.endsAt); put("left", pomo.left); put("segStart", pomo.segStart)
            }.toString())
            .putString("cfg", JSONObject().apply {
                put("focus", cfg.focusMin); put("break", cfg.breakMin); put("rounds", cfg.rounds); put("goal", cfg.goalMin)
            }.toString())
            .putString("log", JSONObject(focusLog.mapKeys { it.key.toString() }).toString())
            .putString("otherFocus", JSONObject(otherFocus.mapValues { (_, l) -> JSONObject(l.mapKeys { it.key.toString() }) }).toString())
            .putLong("goalUpdated", goalUpdated)
            .putLong("nextId", nextId)
            .apply()
    }

    private fun load() {
        val p = prefs ?: return
        runCatching {
            nextId = p.getLong("nextId", 1)
            tasks = JSONArray(p.getString("tasks", "[]")).objs().map(::taskFrom)
            categories = JSONArray(p.getString("cats", "[]")).objs().map(::catFrom)
            home = JSONArray(p.getString("home", "[]")).let { a -> (0 until a.length()).map { a.getString(it) } }
            accent = p.getLong("accent", ACCENTS[0])
            mono = p.getBoolean("mono", true)
            hideStatus = p.getBoolean("hideStatus", true)
            pomoSound = p.getBoolean("pomoSound", true)
            glass = p.getBoolean("glass", true)
            appNames = p.getBoolean("appNames", true)
            hideDone = p.getBoolean("hideDone", false)
            hideDoneHome = p.getBoolean("hideDoneHome", false)
            syncRepo = p.getString("syncRepo", "") ?: ""
            syncToken = p.getString("syncToken", "") ?: ""
            lastSync = p.getLong("lastSync", 0)
            syncEvery = p.getInt("syncEvery", 30)
            calWheel = p.getBoolean("calWheel", true)
            fun longs(k: String) = JSONObject(p.getString(k, "{}")!!).let { o -> o.keys().asSequence().associate { it.toLong() to o.getLong(it) } }
            taskStamps = longs("taskStamps")
            taskTombs = longs("taskTombs")
            swipeTabs = p.getBoolean("swipeTabs", true)
            pomoTone = p.getString("pomoTone", "") ?: ""
            pomoVibrate = p.getBoolean("pomoVibrate", true)
            hidden = JSONArray(p.getString("hidden", "[]")).let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }
            unlocks = JSONObject(p.getString("unlocks", "{}")!!).let { o ->
                o.keys().asSequence().associateWith { o.getLong(it) }
            }
            JSONObject(p.getString("pomo", "{}")!!).let { o ->
                pomo = Pomo(
                    o.optString("phase", "focus"), o.optInt("round", 1), o.optBoolean("running", false),
                    o.optLong("endsAt", 0), o.optInt("left", FOCUS_SEC), o.optLong("segStart", 0),
                )
            }
            JSONObject(p.getString("cfg", "{}")!!).let { o ->
                cfg = PomoCfg(o.optInt("focus", 25), o.optInt("break", 5), o.optInt("rounds", 4), o.optInt("goal", 120))
            }
            focusLog = JSONObject(p.getString("log", "{}")!!).let { o ->
                o.keys().asSequence().associate { it.toLong() to o.getInt(it) }
            }
            otherFocus = JSONObject(p.getString("otherFocus", "{}")!!).let { o ->
                o.keys().asSequence().associateWith { d ->
                    o.getJSONObject(d).let { l -> l.keys().asSequence().associate { it.toLong() to l.getInt(it) } }
                }
            }
            goalUpdated = p.getLong("goalUpdated", 0)
            // Apps hidden before hidden apps lost their category: take them out, unless locked right now.
            val now = System.currentTimeMillis()
            val strip = hidden.filter { !isLocked(it, now) }.toSet()
            if (categories.any { c -> c.packages.any { it in strip } }) {
                categories = categories.map { c -> c.copy(packages = c.packages - strip) }
            }
        }
    }

    private fun JSONArray.objs() = (0 until length()).map { getJSONObject(it) }

    private fun taskJson(t: TaskNode): JSONObject = JSONObject().apply {
        put("id", t.id); put("name", t.name); put("folder", t.folder); put("open", t.open)
        put("done", t.done); if (t.due != null) put("due", t.due); if (t.dueMin != null) put("dueMin", t.dueMin)
        if (t.plan != null) put("plan", t.plan); if (t.doneDay != null) put("doneDay", t.doneDay)
        if (t.folder) put("kids", JSONArray(t.kids.map(::taskJson)))
    }

    private fun taskFrom(o: JSONObject): TaskNode = TaskNode(
        id = o.getLong("id"), name = o.getString("name"), folder = o.getBoolean("folder"),
        open = o.optBoolean("open", true), done = o.optBoolean("done", false),
        due = if (o.has("due")) o.getLong("due") else null,
        dueMin = if (o.has("dueMin")) o.getInt("dueMin") else null,
        kids = o.optJSONArray("kids")?.objs()?.map(::taskFrom) ?: emptyList(),
        plan = if (o.has("plan")) o.getLong("plan") else null,
        doneDay = if (o.has("doneDay")) o.getLong("doneDay") else null,
    )

    private fun catJson(c: Category) = JSONObject().apply {
        put("id", c.id); put("name", c.name); put("pkgs", JSONArray(c.packages))
        c.schedule?.let { put("days", it.days); put("start", it.startMin); put("end", it.endMin) }
    }

    private fun catFrom(o: JSONObject) = Category(
        id = o.getLong("id"), name = o.getString("name"),
        packages = o.getJSONArray("pkgs").let { a -> (0 until a.length()).map { a.getString(it) } },
        schedule = if (o.has("days")) Schedule(o.getInt("days"), o.getInt("start"), o.getInt("end")) else null,
    )
}

/** Pomodoro with adjustable sessions. A timer only: it locks nothing. Logs focused time per day. */
object Pomodoro {
    fun length(phase: String) = (if (phase == "focus") Store.cfg.focusMin else Store.cfg.breakMin) * 60

    // Capped at the time left when it started: the clock on screen can lag the tap by a tick,
    // which used to show 40:01 for a moment.
    fun remaining(p: Pomo, now: Long): Int =
        if (p.running) ((p.endsAt - now + 999) / 1000).toInt().coerceIn(0, p.left) else p.left

    /** Saves the running focus stretch up to [until]. */
    private fun credit(p: Pomo, until: Long) {
        if (p.running && p.phase == "focus" && p.segStart > 0) Store.addFocus(p.segStart, minOf(until, p.endsAt))
    }

    fun toggle(now: Long) {
        val p = Store.pomo
        if (p.running) {
            credit(p, now)
            Store.putPomo(p.copy(running = false, left = remaining(p, now), segStart = 0))
        } else {
            Store.putPomo(p.copy(running = true, endsAt = now + p.left * 1000L, segStart = now))
        }
    }

    fun reset(now: Long) {
        val p = Store.pomo
        credit(p, now)
        Store.putPomo(p.copy(running = false, left = length(p.phase), segStart = 0))
    }

    fun skip(now: Long) {
        val p = Store.pomo
        credit(p, now)
        Store.putPomo(next(p))
    }

    /** New session setup. Takes effect now if the timer is stopped, else from the next phase. */
    fun apply(c: PomoCfg) {
        Store.putCfg(c)
        val p = Store.pomo
        val round = p.round.coerceAtMost(c.rounds)
        Store.putPomo(if (p.running) p.copy(round = round) else p.copy(round = round, left = length(p.phase)))
    }

    private fun next(p: Pomo): Pomo {
        val phase = if (p.phase == "focus") "break" else "focus"
        val round = if (p.phase == "break") (p.round % Store.cfg.rounds) + 1 else p.round
        return Pomo(phase, round, false, 0, length(phase), 0)
    }

    /** Advances the phase when it ran out. Returns a message to show, or null. */
    fun tick(now: Long): String? {
        val p = Store.pomo
        if (!p.running || now < p.endsAt) return null
        credit(p, p.endsAt)
        Store.putPomo(next(p))
        return if (p.phase == "focus") "Focus round done. Take a ${Store.cfg.breakMin} minute break." else "Break over. Back to it."
    }

    // ---------- stats ----------

    private fun today() = LocalDate.now().toEpochDay()

    /** Focused seconds on [day], counting the stretch that is running now. */
    fun daySec(day: Long, now: Long): Int {
        val p = Store.pomo
        val live = if (p.running && p.phase == "focus" && p.segStart > 0 && day == today())
            ((minOf(now, p.endsAt) - maxOf(p.segStart, LocalDate.ofEpochDay(day).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli())) / 1000).toInt().coerceAtLeast(0)
        else 0
        return (Store.focusLog[day] ?: 0) + Store.otherFocus.values.sumOf { it[day] ?: 0 } + live
    }

    /** Monday of this week (epoch day). */
    fun weekStart(): Long = LocalDate.now().let { it.minusDays((it.dayOfWeek.value - 1).toLong()) }.toEpochDay()

    fun weekSec(now: Long): Int = (weekStart()..today()).sumOf { daySec(it, now) }

    /** Days in a row the goal was met. Today counts once it is met; until then the streak runs to yesterday. */
    fun streak(now: Long): Int {
        val goal = Store.cfg.goalMin * 60
        if (goal <= 0) return 0
        var d = today()
        if (daySec(d, now) < goal) d -= 1
        var n = 0
        while (daySec(d, now) >= goal) { n++; d-- }
        return n
    }
}

/** Tree helpers for the task folders. */
/** A task typed as text: its name plus the deadline from ".d" and ".t". */
data class TaskEntry(val name: String, val due: Long?, val dueMin: Int?)

object Tasks {
    /**
     * Tasks ticked since you came to this tab. With "Hide completed tasks" on they stay
     * visible (crossed out, so a mis-tap can be undone) until you switch tabs or leave the launcher.
     */
    val justDone = mutableStateListOf<Long>()
    fun hidden(t: TaskNode) = t.done && t.id !in justDone

    private val DATE = Regex("""(?i)(?:^|\s)\.d\s*(\d{1,2})[./-](\d{1,2})(?:[./-](\d{2,4}))?(?=\s|$)""")
    private val TIME = Regex("""(?i)(?:^|\s)\.t\s*(\d{1,2})(?:[:.](\d{2}))?(?=\s|$)""")

    /**
     * "Exam .d 22.12 .t 09:30" -> name "Exam", due 22 December, 09:30.
     * A date without a year is the next 22.12 (this year, or next year once it has passed).
     * A time without a date means today. Tokens that aren't a real date or time stay in the name.
     */
    fun parse(input: String, today: Long): TaskEntry {
        var name = input
        var due: Long? = null
        var min: Int? = null
        DATE.find(name)?.let { m ->
            val (d, mo, y) = m.destructured
            val now = LocalDate.ofEpochDay(today)
            val date = runCatching {
                if (y.isNotEmpty()) LocalDate.of(if (y.length == 2) 2000 + y.toInt() else y.toInt(), mo.toInt(), d.toInt())
                else LocalDate.of(now.year, mo.toInt(), d.toInt()).let { if (it.isBefore(now)) it.plusYears(1) else it }
            }.getOrNull()
            if (date != null) { due = date.toEpochDay(); name = name.removeRange(m.range) }
        }
        TIME.find(name)?.let { m ->
            val h = m.groupValues[1].toInt()
            val mm = m.groupValues[2].ifEmpty { "0" }.toInt()
            if (h in 0..23 && mm in 0..59) { min = h * 60 + mm; name = name.removeRange(m.range) }
        }
        if (min != null && due == null) due = today
        return TaskEntry(name.trim().replace(Regex("\\s+"), " "), due, min)
    }

    /** The task back as editable text, e.g. "Exam .d 22.12 .t 09:30". */
    fun unparse(t: TaskNode): String {
        val d = t.due?.let { LocalDate.ofEpochDay(it) }
        return t.name + (d?.let { " .d %d.%d".format(it.dayOfMonth, it.monthValue) } ?: "") + (t.dueMin?.let { " .t ${hm(it)}" } ?: "")
    }

    fun map(nodes: List<TaskNode>, id: Long, f: (TaskNode) -> TaskNode): List<TaskNode> = nodes.map {
        when {
            it.id == id -> f(it)
            it.folder -> it.copy(kids = map(it.kids, id, f))
            else -> it
        }
    }

    fun remove(nodes: List<TaskNode>, id: Long): List<TaskNode> =
        nodes.filter { it.id != id }.map { if (it.folder) it.copy(kids = remove(it.kids, id)) else it }

    /** Adds [node] inside folder [folderId] (0 = top level). */
    fun add(folderId: Long, node: TaskNode) = Store.putTasks(
        if (folderId == 0L) Store.tasks + node
        else map(Store.tasks, folderId) { it.copy(open = true, kids = it.kids + node) }
    )

    /** The folder holding [id] (0 = top level). */
    fun parentOf(id: Long, nodes: List<TaskNode> = Store.tasks, parent: Long = 0L): Long {
        for (n in nodes) {
            if (n.id == id) return parent
            if (n.folder) parentOf(id, n.kids, n.id).let { if (it >= 0) return it }
        }
        return -1L
    }

    /** Every folder with its depth, top-down, for pickers. */
    fun folders(nodes: List<TaskNode> = Store.tasks, depth: Int = 0): List<Pair<TaskNode, Int>> =
        nodes.filter { it.folder }.flatMap { listOf(it to depth) + folders(it.kids, depth + 1) }

    /** Saves a new or edited task into folder [folderId], moving it there if it was elsewhere. */
    fun put(folderId: Long, t: TaskNode) {
        val at = parentOf(t.id)
        if (at == folderId) Store.putTasks(map(Store.tasks, t.id) { t })
        else {
            if (at >= 0) Store.putTasks(remove(Store.tasks, t.id))
            add(folderId, t)
        }
    }

    /** Folders from the top down to [id], or null. */
    fun path(nodes: List<TaskNode>, id: Long, acc: List<TaskNode> = emptyList()): List<TaskNode>? {
        for (n in nodes) {
            if (!n.folder) continue
            val p = acc + n
            if (n.id == id) return p
            path(n.kids, id, p)?.let { return it }
        }
        return null
    }

    /** Every unfinished task with the name of the folder it sits in. */
    fun pending(nodes: List<TaskNode>, path: List<String> = emptyList()): List<Pair<String, TaskNode>> =
        nodes.flatMap { if (it.folder) pending(it.kids, path + it.name) else if (!it.done) listOf(shortPath(path) to it) else emptyList() }

    /**
     * The folders a task sits in, as "School / Logic / Prolog". Deep or long paths keep the first
     * folder and the task's own folder: "School / … / Prolog".
     */
    fun shortPath(path: List<String>, max: Int = 38): String {
        val full = path.joinToString(" / ")
        if (path.size <= 2 || (path.size == 3 && full.length <= max)) return full
        return "${path.first()} / … / ${path.last()}"
    }

    private fun today() = LocalDate.now().toEpochDay()

    /** Due today (or overdue): it is a today task on its own, no pick needed. */
    fun dueNow(t: TaskNode, today: Long = today()) = !t.folder && t.due != null && t.due <= today

    fun isPlanned(t: TaskNode, today: Long = today()) =
        !t.folder && ((t.plan != null && t.plan <= today) || dueNow(t, today))

    /**
     * Today's tasks: picks plus everything due today. Unfinished first, by deadline: overdue, then
     * today's timed ones in time order (12:00 above 20:00), then today's without a time, then the rest.
     * Ones finished today go last.
     */
    fun todayList(today: Long = today()): List<Pair<String, TaskNode>> {
        fun walk(nodes: List<TaskNode>, path: List<String>): List<Pair<String, TaskNode>> = nodes.flatMap {
            if (it.folder) walk(it.kids, path + it.name)
            else if (isPlanned(it, today) && (!it.done || it.doneDay == today)) listOf(shortPath(path) to it) else emptyList()
        }
        return walk(Store.tasks, emptyList()).sortedWith(compareBy({ it.second.done }, { it.second.due ?: Long.MAX_VALUE }, { it.second.dueMin ?: Int.MAX_VALUE }))
    }

    fun toggleDone(id: Long) = Store.putTasks(map(Store.tasks, id) {
        if (it.done) it.copy(done = false, doneDay = null).also { justDone.remove(id) }
        else it.copy(done = true, doneDay = today()).also { justDone.add(id) }
    })

    /** Tasks due today can't be un-picked; change their due date instead. */
    fun togglePlan(id: Long) = Store.putTasks(map(Store.tasks, id) {
        if (dueNow(it)) it else it.copy(plan = if (isPlanned(it)) null else today())
    })
}
