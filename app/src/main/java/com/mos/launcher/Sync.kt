package com.mos.launcher

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Task sync with the laptop TUI through tasks.json in a private GitHub repo (format: SYNC.md).
 * Manual only: the Sync button. Each item carries a change time; the newer copy wins.
 */
object Sync {
    data class Flat(
        val id: Long,
        val parent: Long? = null,
        val order: Int = 0,
        val name: String = "",
        val folder: Boolean = false,
        val done: Boolean = false,
        val due: Long? = null,
        val dueMin: Int? = null,
        val plan: Long? = null,
        val doneDay: Long? = null,
        val updated: Long = 0,
        val deleted: Boolean = false,
    )

    /** This device's key in the file's "focus" stats. */
    const val DEVICE = "phone"
    private const val TOMB_KEEP_MS = 90L * 24 * 3600 * 1000

    /** The tree as a flat list, with change times and tombstones. */
    fun flatten(nodes: List<TaskNode>, stamps: Map<Long, Long>, tombs: Map<Long, Long>): List<Flat> {
        val out = mutableListOf<Flat>()
        fun walk(list: List<TaskNode>, parent: Long?) = list.forEachIndexed { i, n ->
            out += Flat(n.id, parent, i, n.name, n.folder, n.done, n.due, n.dueMin, n.plan, n.doneDay, stamps[n.id] ?: 1L)
            if (n.folder) walkKids(n.kids, n.id, out, stamps)
        }
        walk(nodes, null)
        tombs.forEach { (id, at) -> out += Flat(id, updated = at, deleted = true) }
        return out
    }

    private fun walkKids(list: List<TaskNode>, parent: Long, out: MutableList<Flat>, stamps: Map<Long, Long>) {
        list.forEachIndexed { i, n ->
            out += Flat(n.id, parent, i, n.name, n.folder, n.done, n.due, n.dueMin, n.plan, n.doneDay, stamps[n.id] ?: 1L)
            if (n.folder) walkKids(n.kids, n.id, out, stamps)
        }
    }

    /**
     * After a local edit: items that are new or changed get [now] as their change time, and items
     * that disappeared become tombstones. Returns the new stamps and tombstones.
     */
    fun stamp(
        old: List<TaskNode>, new: List<TaskNode>, stamps: Map<Long, Long>, tombs: Map<Long, Long>, now: Long,
    ): Pair<Map<Long, Long>, Map<Long, Long>> {
        val before = flatten(old, emptyMap(), emptyMap()).associateBy { it.id }
        val after = flatten(new, emptyMap(), emptyMap())
        val s = stamps.toMutableMap()
        for (f in after) if (before[f.id] != f) s[f.id] = now
        val t = tombs.toMutableMap()
        val ids = after.map { it.id }.toSet()
        for (id in before.keys) if (id !in ids) { t[id] = now; s.remove(id) }
        for (id in ids) t.remove(id)
        return s to t.filterValues { now - it < TOMB_KEEP_MS }
    }

    /** Newer copy of each item wins; on a tie, a deletion wins. */
    fun merge(a: List<Flat>, b: List<Flat>): List<Flat> {
        val out = LinkedHashMap<Long, Flat>()
        for (f in a + b) {
            val cur = out[f.id]
            if (cur == null || f.updated > cur.updated || (f.updated == cur.updated && f.deleted && !cur.deleted)) out[f.id] = f
        }
        return out.values.toList()
    }

    /** Rebuilds the tree. Items whose folder is missing (or in a loop) go to the top level. */
    fun build(flat: List<Flat>, open: Map<Long, Boolean>): List<TaskNode> {
        val live = flat.filter { !it.deleted }
        val folders = live.filter { it.folder }.map { it.id }.toSet()
        val byParent = live.groupBy { if (it.parent != null && it.parent in folders) it.parent else null }
        val seen = HashSet<Long>()
        fun node(f: Flat): TaskNode {
            seen += f.id
            val kids = if (f.folder) (byParent[f.id] ?: emptyList()).sortedWith(compareBy({ it.order }, { it.id }))
                .filter { it.id !in seen }.map(::node) else emptyList()
            return TaskNode(f.id, f.name, f.folder, open[f.id] ?: true, f.done, f.due, f.dueMin, kids, f.plan, f.doneDay)
        }
        val roots = (byParent[null] ?: emptyList()).sortedWith(compareBy({ it.order }, { it.id })).map(::node)
        // Anything not reached (a folder loop made on two devices at once) goes to the top.
        val lost = live.filter { it.id !in seen }.sortedBy { it.id }
        return roots + lost.mapNotNull { if (it.id in seen) null else node(it) }
    }

    fun toJson(flat: List<Flat>, focus: Map<String, Map<Long, Int>>, goal: Int, goalAt: Long): String = JSONObject().apply {
        put("version", 1)
        put("focus", JSONObject(focus.mapValues { (_, l) -> JSONObject(l.mapKeys { it.key.toString() }) }))
        put("goal", JSONObject().put("minutes", goal).put("updated", goalAt))
        put("tasks", JSONArray(flat.map { f ->
            JSONObject().apply {
                put("id", f.id); put("updated", f.updated)
                if (f.deleted) put("deleted", true)
                else {
                    put("parent", f.parent ?: JSONObject.NULL); put("order", f.order)
                    put("name", f.name); put("folder", f.folder)
                    if (!f.folder) {
                        put("done", f.done)
                        f.due?.let { put("due", it) }; f.dueMin?.let { put("dueMin", it) }
                        f.plan?.let { put("plan", it) }; f.doneDay?.let { put("doneDay", it) }
                    }
                }
            }
        }))
    }.toString(1)

    fun fromJson(text: String): List<Flat> {
        val a = JSONObject(text).optJSONArray("tasks") ?: return emptyList()
        return (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            fun long(k: String) = if (o.has(k) && !o.isNull(k)) o.getLong(k) else null
            Flat(
                id = o.getLong("id"), parent = long("parent"), order = o.optInt("order", 0),
                name = o.optString("name", ""), folder = o.optBoolean("folder", false), done = o.optBoolean("done", false),
                due = long("due"), dueMin = long("dueMin")?.toInt(), plan = long("plan"), doneDay = long("doneDay"),
                updated = o.optLong("updated", 0), deleted = o.optBoolean("deleted", false),
            )
        }
    }

    /** "owner/name", a github.com URL, or an ssh remote -> "owner/name". */
    fun repoPath(input: String): String? {
        val s = input.trim().removeSuffix("/").removeSuffix(".git")
        val m = Regex("""(?i)(?:github\.com[/:])?([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)$""").find(s) ?: return null
        return "${m.groupValues[1]}/${m.groupValues[2]}"
    }

    class Failed(msg: String) : Exception(msg)

    private fun call(method: String, url: String, token: String, body: String? = null): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 15_000; c.readTimeout = 20_000
        c.setRequestProperty("Authorization", "Bearer $token")
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        c.setRequestProperty("User-Agent", "mos-launcher")
        if (body != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toByteArray()) }
        }
        val code = c.responseCode
        val text = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        c.disconnect()
        return code to text
    }

    /** Pulls, merges, saves locally and pushes. Returns a short message for the toast. */
    suspend fun run(): String = withContext(Dispatchers.IO) {
        val repo = repoPath(Store.syncRepo) ?: throw Failed("Set the repo in Settings › Sync")
        val token = Store.syncToken.trim().ifEmpty { throw Failed("Add a token in Settings › Sync") }
        val url = "https://api.github.com/repos/$repo/contents/tasks.json"
        repeat(3) {
            val (code, text) = call("GET", url, token)
            val sha: String?
            val remote: List<Flat>
            when (code) {
                200 -> {
                    val o = JSONObject(text)
                    sha = o.getString("sha")
                    val text = String(Base64.decode(o.getString("content"), Base64.DEFAULT))
                    remote = fromJson(text)
                    val root = JSONObject(text)
                    val focus = root.optJSONObject("focus")?.let { f ->
                        f.keys().asSequence().associateWith { d ->
                            f.getJSONObject(d).let { l -> l.keys().asSequence().associate { it.toLong() to l.getInt(it) } }
                        }
                    }.orEmpty()
                    val g = root.optJSONObject("goal")
                    withContext(Dispatchers.Main) {
                        Store.applyFocusSync(focus, g?.optInt("minutes"), g?.optLong("updated", 0) ?: 0)
                    }
                }
                // No tasks.json yet (or a wrong repo name, which the write below reports).
                404 -> { sha = null; remote = emptyList() }
                401 -> throw Failed("GitHub rejected the token")
                403 -> throw Failed("The token can't read this repo")
                else -> throw Failed("GitHub said $code")
            }
            val merged = withContext(Dispatchers.Main) { Store.applySync(remote) }
            val body = JSONObject().apply {
                put("message", "Sync from phone")
                val json = withContext(Dispatchers.Main) { toJson(merged, Store.focusAll(), Store.cfg.goalMin, Store.goalStamp()) }
                put("content", Base64.encodeToString(json.toByteArray(), Base64.NO_WRAP))
                sha?.let { s -> put("sha", s) }
            }.toString()
            val (pc, _) = call("PUT", url, token, body)
            when (pc) {
                200, 201 -> return@withContext "Synced · ${merged.count { !it.deleted && !it.folder }} tasks"
                409, 422 -> Unit // someone wrote in between: merge again on top of theirs
                401 -> throw Failed("GitHub rejected the token")
                403 -> throw Failed("The token can't write to this repo")
                404 -> throw Failed("Repo not found (check the name and the token's access)")
                else -> throw Failed("GitHub said $pc")
            }
        }
        throw Failed("The file kept changing; try again")
    }
}
