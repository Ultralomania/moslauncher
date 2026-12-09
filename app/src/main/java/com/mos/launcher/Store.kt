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
import androidx.compose.runtime.mutableStateOf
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
    val kids: List<TaskNode> = emptyList(),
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
)

const val FOCUS_SEC = 25 * 60
const val BREAK_SEC = 5 * 60
const val UNLOCK_MS = 5 * 60_000L
const val PHRASE = "i am choosing to break my focus"

val ACCENTS = listOf(0xFFFF6A2BL, 0xFFFFFFFFL, 0xFF4C8DFFL, 0xFF9BE15DL)

private val SOCIAL_PKGS = setOf(
    "com.instagram.android", "com.reddit.frontpage", "com.twitter.android", "com.facebook.katana",
    "com.zhiliaoapp.musically", "com.ss.android.ugc.trill", "com.snapchat.android",
    "com.pinterest", "com.linkedin.android", "org.telegram.messenger", "com.discord",
)

/** All launcher state. Snapshot-backed so Compose redraws on change; persisted to SharedPreferences. */
object Store {
    private var prefs: SharedPreferences? = null

    var tasks by mutableStateOf(listOf<TaskNode>()); private set
    var categories by mutableStateOf(listOf<Category>()); private set
    var home by mutableStateOf(listOf<String>()); private set
    var accent by mutableLongStateOf(ACCENTS[0]); private set
    var mono by mutableStateOf(true); private set
    var unlocks by mutableStateOf(mapOf<String, Long>()); private set
    var pomo by mutableStateOf(Pomo()); private set
    private var nextId = 1L

    fun init(ctx: Context) {
        if (prefs != null) return
        prefs = ctx.applicationContext.getSharedPreferences("mos", Context.MODE_PRIVATE)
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

    fun newId() = nextId++

    fun putTasks(t: List<TaskNode>) { tasks = t; save() }
    fun putCategories(c: List<Category>) { categories = c; save() }
    fun putHome(h: List<String>) { home = h; save() }
    fun putAccent(a: Long) { accent = a; save() }
    fun putMono(m: Boolean) { mono = m; save() }
    fun putPomo(p: Pomo) { pomo = p; save() }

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
            .putString("unlocks", JSONObject(unlocks.mapValues { it.value }).toString())
            .putString("pomo", JSONObject().apply {
                put("phase", pomo.phase); put("round", pomo.round); put("running", pomo.running)
                put("endsAt", pomo.endsAt); put("left", pomo.left)
            }.toString())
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
            unlocks = JSONObject(p.getString("unlocks", "{}")!!).let { o ->
                o.keys().asSequence().associateWith { o.getLong(it) }
            }
            JSONObject(p.getString("pomo", "{}")!!).let { o ->
                pomo = Pomo(
                    o.optString("phase", "focus"), o.optInt("round", 1), o.optBoolean("running", false),
                    o.optLong("endsAt", 0), o.optInt("left", FOCUS_SEC),
                )
            }
        }
    }

    private fun JSONArray.objs() = (0 until length()).map { getJSONObject(it) }

    private fun taskJson(t: TaskNode): JSONObject = JSONObject().apply {
        put("id", t.id); put("name", t.name); put("folder", t.folder); put("open", t.open)
        put("done", t.done); if (t.due != null) put("due", t.due)
        if (t.folder) put("kids", JSONArray(t.kids.map(::taskJson)))
    }

    private fun taskFrom(o: JSONObject): TaskNode = TaskNode(
        id = o.getLong("id"), name = o.getString("name"), folder = o.getBoolean("folder"),
        open = o.optBoolean("open", true), done = o.optBoolean("done", false),
        due = if (o.has("due")) o.getLong("due") else null,
        kids = o.optJSONArray("kids")?.objs()?.map(::taskFrom) ?: emptyList(),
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

/** 25/5 Pomodoro. A timer only: it locks nothing. */
object Pomodoro {
    fun length(phase: String) = if (phase == "focus") FOCUS_SEC else BREAK_SEC

    fun remaining(p: Pomo, now: Long): Int =
        if (p.running) maxOf(0, ((p.endsAt - now + 999) / 1000).toInt()) else p.left

    fun toggle(now: Long) {
        val p = Store.pomo
        Store.putPomo(
            if (p.running) p.copy(running = false, left = remaining(p, now))
            else p.copy(running = true, endsAt = now + p.left * 1000L)
        )
    }

    fun reset() = Store.putPomo(Store.pomo.copy(running = false, left = length(Store.pomo.phase)))

    fun skip() = Store.putPomo(next(Store.pomo))

    private fun next(p: Pomo): Pomo {
        val phase = if (p.phase == "focus") "break" else "focus"
        val round = if (p.phase == "break") (p.round % 4) + 1 else p.round
        return Pomo(phase, round, false, 0, length(phase))
    }

    /** Advances the phase when it ran out. Returns a message to show, or null. */
    fun tick(now: Long): String? {
        val p = Store.pomo
        if (!p.running || now < p.endsAt) return null
        Store.putPomo(next(p))
        return if (p.phase == "focus") "Focus round done. Take a 5 minute break." else "Break over. Back to it."
    }
}

/** Tree helpers for the task folders. */
object Tasks {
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
    fun pending(nodes: List<TaskNode>, parent: String = ""): List<Pair<String, TaskNode>> =
        nodes.flatMap { if (it.folder) pending(it.kids, it.name) else if (!it.done) listOf(parent to it) else emptyList() }

    fun mostUrgent(): Pair<String, TaskNode>? =
        pending(Store.tasks).sortedBy { it.second.due ?: Long.MAX_VALUE }.firstOrNull()
}
