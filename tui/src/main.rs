//! mos-tasks: the MOS launcher's tasks and Pomodoro in a terminal.
//! Syncs with the phone through tasks.json in a private GitHub repo (see ../SYNC.md).

use std::collections::{BTreeMap, HashMap, HashSet};
use std::io::Write;
use std::path::PathBuf;
use std::process::{Command, Stdio};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use base64::{engine::general_purpose::STANDARD, Engine};
use chrono::{Datelike, Local, NaiveDate};
use crossterm::event::{self, Event, KeyCode, KeyEventKind, KeyModifiers};
use ratatui::prelude::*;
use ratatui::widgets::{Block, BorderType, Clear, Gauge, List, ListItem, ListState, Paragraph};
use regex::Regex;
use serde::{Deserialize, Serialize};

const ACCENT: Color = Color::Rgb(255, 106, 43);
const MUTED: Color = Color::Rgb(143, 143, 143);
const TOMB_KEEP_MS: i64 = 90 * 24 * 3600 * 1000;
const SETTINGS: usize = 9;
const PRESETS: [(u32, u32, u32); 4] = [(25, 5, 4), (40, 5, 2), (50, 10, 2), (90, 15, 1)];

// ---------- data ----------

fn is_false(b: &bool) -> bool { !*b }

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq, Default)]
#[serde(rename_all = "camelCase")]
struct Item {
    id: i64,
    #[serde(default)]
    parent: Option<i64>,
    #[serde(default)]
    order: i32,
    #[serde(default)]
    name: String,
    #[serde(default)]
    folder: bool,
    #[serde(default)]
    done: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    due: Option<i64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    due_min: Option<i32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    plan: Option<i64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    done_day: Option<i64>,
    #[serde(default)]
    updated: i64,
    #[serde(default, skip_serializing_if = "is_false")]
    deleted: bool,
}

#[derive(Serialize, Deserialize, Clone, Debug, Default)]
struct Goal {
    #[serde(default)]
    minutes: u32,
    #[serde(default)]
    updated: i64,
}

/// Device -> epoch day (as text) -> focused seconds.
type Focus = BTreeMap<String, BTreeMap<String, u64>>;

/// The shared file (tasks.json), and also the local copy.
#[derive(Serialize, Deserialize, Clone, Debug, Default)]
struct Data {
    #[serde(default = "one")]
    version: u32,
    #[serde(default)]
    focus: Focus,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    goal: Option<Goal>,
    #[serde(default)]
    tasks: Vec<Item>,
}
fn one() -> u32 { 1 }

/// Local only: Pomodoro lengths and last sync. Never uploaded.
#[derive(Serialize, Deserialize, Clone, Debug)]
struct Local_ {
    focus_min: u32,
    break_min: u32,
    rounds: u32,
    #[serde(default)]
    last_sync: i64,
    /// Auto-sync minutes chosen in the settings menu; overrides config.toml when set.
    #[serde(default)]
    auto_sync: Option<u64>,
}
impl Default for Local_ {
    fn default() -> Self { Local_ { focus_min: 25, break_min: 5, rounds: 4, last_sync: 0, auto_sync: None } }
}

#[derive(Deserialize, Default)]
struct Config {
    repo: Option<String>,
    token: Option<String>,
    /// Sync on its own every this many minutes while open (and on start and quit). 0 = only with `s`.
    auto_sync_minutes: Option<u64>,
}

fn now_ms() -> i64 { SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_millis() as i64 }
fn epoch() -> NaiveDate { NaiveDate::from_ymd_opt(1970, 1, 1).unwrap() }
fn today() -> i64 { (Local::now().date_naive() - epoch()).num_days() }
fn date(day: i64) -> NaiveDate { epoch() + chrono::Duration::days(day) }

/// Random id below 2^53, like the phone's, so the two never clash.
fn new_id() -> i64 {
    let mut x = SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_nanos() as u64 ^ ((std::process::id() as u64) << 32);
    x = x.wrapping_add(0x9E3779B97F4A7C15);
    x = (x ^ (x >> 30)).wrapping_mul(0xBF58476D1CE4E5B9);
    x = (x ^ (x >> 27)).wrapping_mul(0x94D049BB133111EB);
    x ^= x >> 31;
    ((1u64 << 40) + x % (1u64 << 52)) as i64
}

fn dirs_for() -> (PathBuf, PathBuf) {
    let cfg = dirs::config_dir().unwrap_or_else(|| PathBuf::from(".")).join("mos-tasks");
    let data = dirs::data_dir().unwrap_or_else(|| PathBuf::from(".")).join("mos-tasks");
    (cfg, data)
}

fn device() -> String {
    let host = std::fs::read_to_string("/etc/hostname").map(|s| s.trim().to_string()).unwrap_or_default();
    if host.is_empty() { "laptop".into() } else { format!("laptop-{host}") }
}

// ---------- merge (same rules as the phone, see SYNC.md) ----------

fn merge(a: &[Item], b: &[Item]) -> Vec<Item> {
    let mut out: Vec<Item> = Vec::new();
    let mut at: HashMap<i64, usize> = HashMap::new();
    for f in a.iter().chain(b.iter()) {
        match at.get(&f.id) {
            None => { at.insert(f.id, out.len()); out.push(f.clone()); }
            Some(&i) => {
                let cur = &out[i];
                if f.updated > cur.updated || (f.updated == cur.updated && f.deleted && !cur.deleted) { out[i] = f.clone(); }
            }
        }
    }
    let now = now_ms();
    out.retain(|f| !f.deleted || now - f.updated < TOMB_KEEP_MS);
    out
}

/// Per device and day the larger number wins: each device's totals only grow.
fn merge_focus(a: &Focus, b: &Focus) -> Focus {
    let mut out = a.clone();
    for (dev, log) in b {
        let e = out.entry(dev.clone()).or_default();
        for (day, s) in log {
            let v = e.entry(day.clone()).or_insert(0);
            if *s > *v { *v = *s; }
        }
    }
    out
}

// ---------- ".d 22.12 .t 15:00" ----------

fn parse(input: &str, today: i64) -> (String, Option<i64>, Option<i32>) {
    let date_re = Regex::new(r"(?i)(?:^|\s)\.d\s*(\d{1,2})[./-](\d{1,2})(?:[./-](\d{2,4}))?(?:\s|$)").unwrap();
    let time_re = Regex::new(r"(?i)(?:^|\s)\.t\s*(\d{1,2})(?:[:.](\d{2}))?(?:\s|$)").unwrap();
    let mut name = input.to_string();
    let mut due = None;
    let mut min = None;
    if let Some(c) = date_re.captures(&name.clone()) {
        let d: u32 = c[1].parse().unwrap_or(0);
        let m: u32 = c[2].parse().unwrap_or(0);
        let now = date(today);
        let parsed = match c.get(3) {
            Some(y) => {
                let y: i32 = y.as_str().parse().unwrap_or(0);
                NaiveDate::from_ymd_opt(if y < 100 { 2000 + y } else { y }, m, d)
            }
            None => NaiveDate::from_ymd_opt(now.year(), m, d)
                .map(|x| if x < now { NaiveDate::from_ymd_opt(now.year() + 1, m, d).unwrap_or(x) } else { x }),
        };
        if let Some(p) = parsed {
            due = Some((p - epoch()).num_days());
            let r = c.get(0).unwrap().range();
            name.replace_range(r, " ");
        }
    }
    if let Some(c) = time_re.captures(&name.clone()) {
        let h: i32 = c[1].parse().unwrap_or(99);
        let mm: i32 = c.get(2).map(|x| x.as_str().parse().unwrap_or(99)).unwrap_or(0);
        if (0..24).contains(&h) && (0..60).contains(&mm) {
            min = Some(h * 60 + mm);
            let r = c.get(0).unwrap().range();
            name.replace_range(r, " ");
        }
    }
    if min.is_some() && due.is_none() { due = Some(today); }
    (name.split_whitespace().collect::<Vec<_>>().join(" "), due, min)
}

fn hm(min: i32) -> String { format!("{:02}:{:02}", min / 60, min % 60) }

fn unparse(t: &Item) -> String {
    let mut s = t.name.clone();
    if let Some(d) = t.due { let d = date(d); s += &format!(" .d {}.{}", d.day(), d.month()); }
    if let Some(m) = t.due_min { s += &format!(" .t {}", hm(m)); }
    s
}

fn due_text(t: &Item) -> String {
    match t.due {
        None => String::new(),
        Some(d) => {
            let d = date(d);
            let mut s = format!("due {:02}.{:02}", d.day(), d.month());
            if let Some(m) = t.due_min { s += &format!(" {}", hm(m)); }
            s
        }
    }
}

fn dur(sec: u64) -> String {
    let m = sec / 60;
    if m >= 60 { format!("{}h {}m", m / 60, m % 60) } else { format!("{m}m") }
}

// ---------- app ----------

#[derive(PartialEq, Clone, Copy)]
enum Pane { All, Today }

enum Input { NewTask(Option<i64>), NewFolder(Option<i64>), Edit(i64) }

enum Mode { Normal, Typing(Input, String), Confirm(i64), Settings(usize) }

#[derive(PartialEq, Clone, Copy, Debug)]
enum Phase { Focus, Break }

struct Pomo { phase: Phase, round: u32, running: bool, left_ms: i64, last: i64 }

struct App {
    data: Data,
    local: Local_,
    cfg: Config,
    me: String,
    pane: Pane,
    sel_all: usize,
    sel_today: usize,
    collapsed: HashSet<i64>,
    mode: Mode,
    status: String,
    pomo: Pomo,
    credit_ms: i64,
    quit: bool,
    last_try: i64,
    data_path: PathBuf,
    local_path: PathBuf,
}

struct Row { id: i64, depth: usize }

impl App {
    fn load() -> App {
        let (cfg_dir, data_dir) = dirs_for();
        let _ = std::fs::create_dir_all(&cfg_dir);
        let _ = std::fs::create_dir_all(&data_dir);
        let cfg: Config = std::fs::read_to_string(cfg_dir.join("config.toml")).ok()
            .and_then(|s| toml::from_str(&s).ok()).unwrap_or_default();
        let data_path = data_dir.join("tasks.json");
        let local_path = data_dir.join("local.json");
        let data: Data = std::fs::read_to_string(&data_path).ok().and_then(|s| serde_json::from_str(&s).ok()).unwrap_or_default();
        let local: Local_ = std::fs::read_to_string(&local_path).ok().and_then(|s| serde_json::from_str(&s).ok()).unwrap_or_default();
        let left = local.focus_min as i64 * 60_000;
        App {
            data, local, cfg, me: device(), pane: Pane::All, sel_all: 0, sel_today: 0, collapsed: HashSet::new(),
            mode: Mode::Normal, status: String::new(),
            pomo: Pomo { phase: Phase::Focus, round: 1, running: false, left_ms: left, last: 0 },
            credit_ms: 0, quit: false, last_try: 0, data_path, local_path,
        }
    }

    fn save(&self) {
        if let Ok(s) = serde_json::to_string_pretty(&self.data) { let _ = std::fs::write(&self.data_path, s); }
        if let Ok(s) = serde_json::to_string_pretty(&self.local) { let _ = std::fs::write(&self.local_path, s); }
    }

    fn live(&self) -> impl Iterator<Item = &Item> { self.data.tasks.iter().filter(|t| !t.deleted) }
    fn get(&self, id: i64) -> Option<&Item> { self.live().find(|t| t.id == id) }

    fn folders(&self) -> HashSet<i64> { self.live().filter(|t| t.folder).map(|t| t.id).collect() }

    /// The folder an item really sits in (a missing folder means the top level).
    fn parent_of(&self, t: &Item, folders: &HashSet<i64>) -> Option<i64> { t.parent.filter(|p| folders.contains(p)) }

    fn tree(&self) -> Vec<Row> {
        let folders = self.folders();
        let mut kids: HashMap<Option<i64>, Vec<&Item>> = HashMap::new();
        for t in self.live() { kids.entry(self.parent_of(t, &folders)).or_default().push(t); }
        for v in kids.values_mut() { v.sort_by_key(|t| (t.order, t.id)); }
        let mut out = Vec::new();
        let mut seen = HashSet::new();
        fn walk(p: Option<i64>, depth: usize, kids: &HashMap<Option<i64>, Vec<&Item>>, collapsed: &HashSet<i64>,
                seen: &mut HashSet<i64>, out: &mut Vec<Row>) {
            if let Some(list) = kids.get(&p) {
                for t in list {
                    if !seen.insert(t.id) { continue; }
                    out.push(Row { id: t.id, depth });
                    if t.folder && !collapsed.contains(&t.id) { walk(Some(t.id), depth + 1, kids, collapsed, seen, out); }
                    else if t.folder { mark(Some(t.id), kids, seen); }
                }
            }
        }
        fn mark(p: Option<i64>, kids: &HashMap<Option<i64>, Vec<&Item>>, seen: &mut HashSet<i64>) {
            if let Some(list) = kids.get(&p) { for t in list { if seen.insert(t.id) && t.folder { mark(Some(t.id), kids, seen); } } }
        }
        walk(None, 0, &kids, &self.collapsed, &mut seen, &mut out);
        // A folder loop made on two devices at once: show what wasn't reached at the top.
        let mut lost: Vec<&Item> = self.live().filter(|t| !seen.contains(&t.id)).collect();
        lost.sort_by_key(|t| t.id);
        for t in lost { out.push(Row { id: t.id, depth: 0 }); }
        out
    }

    /// The folders an item sits in, outermost first.
    fn path_of(&self, t: &Item, folders: &HashSet<i64>) -> Vec<String> {
        let mut out = Vec::new();
        let mut seen = HashSet::new();
        let mut cur = self.parent_of(t, folders);
        while let Some(id) = cur {
            if !seen.insert(id) { break; }
            let Some(f) = self.get(id) else { break };
            out.push(f.name.clone());
            cur = self.parent_of(f, folders);
        }
        out.reverse();
        out
    }

    fn due_now(t: &Item, today: i64) -> bool { !t.folder && t.due.is_some_and(|d| d <= today) }
    fn planned(t: &Item, today: i64) -> bool { !t.folder && (t.plan.is_some_and(|p| p <= today) || Self::due_now(t, today)) }

    /// Picks and anything due today; finished ones stay until midnight. Same order as the phone.
    fn today_list(&self) -> Vec<i64> {
        let td = today();
        let mut v: Vec<&Item> = self.live()
            .filter(|t| Self::planned(t, td) && (!t.done || t.done_day == Some(td))).collect();
        v.sort_by_key(|t| (t.done, t.due.unwrap_or(i64::MAX), t.due_min.unwrap_or(i32::MAX)));
        v.into_iter().map(|t| t.id).collect()
    }

    fn selected(&self) -> Option<i64> {
        match self.pane {
            Pane::All => self.tree().get(self.sel_all).map(|r| r.id),
            Pane::Today => self.today_list().get(self.sel_today).copied(),
        }
    }

    /// Where a new item goes: into the selected folder, or next to the selected task.
    fn target_folder(&self) -> Option<i64> {
        let folders = self.folders();
        let t = self.get(self.selected()?)?;
        if t.folder && self.pane == Pane::All { Some(t.id) } else { self.parent_of(t, &folders) }
    }

    fn folder_name(&self, id: Option<i64>) -> String {
        id.and_then(|i| self.get(i)).map(|t| t.name.clone()).unwrap_or_else(|| "top level".into())
    }

    fn touch(&mut self, id: i64, f: impl FnOnce(&mut Item)) {
        if let Some(t) = self.data.tasks.iter_mut().find(|t| t.id == id && !t.deleted) {
            f(t);
            t.updated = now_ms();
        }
        self.save();
    }

    fn add(&mut self, parent: Option<i64>, text: &str, folder: bool) -> i64 {
        let (name, due, due_min) = if folder { (text.trim().to_string(), None, None) } else { parse(text, today()) };
        let folders = self.folders();
        let order = self.live().filter(|t| self.parent_of(t, &folders) == parent).map(|t| t.order + 1).max().unwrap_or(0);
        let id = new_id();
        self.data.tasks.push(Item { id, parent, order, name, folder, due, due_min, updated: now_ms(), ..Default::default() });
        self.save();
        id
    }

    fn delete(&mut self, id: i64) {
        // The item and everything inside it.
        let mut gone = HashSet::from([id]);
        loop {
            let more: Vec<i64> = self.live().filter(|t| t.parent.is_some_and(|p| gone.contains(&p)) && !gone.contains(&t.id)).map(|t| t.id).collect();
            if more.is_empty() { break; }
            gone.extend(more);
        }
        let now = now_ms();
        for t in self.data.tasks.iter_mut().filter(|t| gone.contains(&t.id)) {
            *t = Item { id: t.id, updated: now, deleted: true, ..Default::default() };
        }
        self.save();
    }

    fn toggle_done(&mut self, id: i64) {
        let td = today();
        self.touch(id, |t| if t.done { t.done = false; t.done_day = None } else { t.done = true; t.done_day = Some(td) });
    }

    fn toggle_plan(&mut self, id: i64) {
        let td = today();
        let Some(t) = self.get(id) else { return };
        if t.folder { return; }
        if Self::due_now(t, td) { self.status = "It's due today, so it stays on Today. Change its date instead.".into(); return; }
        let planned = Self::planned(t, td);
        self.touch(id, |t| t.plan = if planned { None } else { Some(td) });
    }

    // ---------- Pomodoro ----------

    fn phase_len(&self, p: Phase) -> i64 {
        (if p == Phase::Focus { self.local.focus_min } else { self.local.break_min }) as i64 * 60_000
    }

    fn my_log(&mut self) -> &mut BTreeMap<String, u64> { self.data.focus.entry(self.me.clone()).or_default() }

    fn day_sec(&self, day: i64) -> u64 {
        let k = day.to_string();
        self.data.focus.values().map(|l| l.get(&k).copied().unwrap_or(0)).sum()
    }

    fn goal_min(&self) -> u32 { self.data.goal.as_ref().map(|g| g.minutes).filter(|m| *m > 0).unwrap_or(120) }

    fn streak(&self) -> u32 {
        let goal = self.goal_min() as u64 * 60;
        let mut d = today();
        if self.day_sec(d) < goal { d -= 1; }
        let mut n = 0;
        while self.day_sec(d) >= goal { n += 1; d -= 1; }
        n
    }

    /// Called often: counts the time down and logs focused seconds as they pass.
    fn tick(&mut self) {
        if !self.pomo.running { return; }
        let now = now_ms();
        let dt = (now - self.pomo.last).max(0);
        self.pomo.last = now;
        let step = dt.min(self.pomo.left_ms);
        if self.pomo.phase == Phase::Focus {
            self.credit_ms += step;
            let whole = self.credit_ms / 1000;
            if whole > 0 {
                self.credit_ms -= whole * 1000;
                let k = today().to_string();
                *self.my_log().entry(k).or_insert(0) += whole as u64;
            }
        }
        self.pomo.left_ms -= step;
        if self.pomo.left_ms <= 0 { self.next_phase(true); }
    }

    fn next_phase(&mut self, ended: bool) {
        let msg;
        match self.pomo.phase {
            Phase::Focus if self.pomo.round >= self.local.rounds => {
                self.pomo = Pomo { phase: Phase::Focus, round: 1, running: false, left_ms: self.phase_len(Phase::Focus), last: 0 };
                msg = "All rounds done. Nice work.";
            }
            Phase::Focus => {
                let left = self.phase_len(Phase::Break);
                self.pomo.phase = Phase::Break; self.pomo.left_ms = left;
                msg = "Focus done. Take a break.";
            }
            Phase::Break => {
                let left = self.phase_len(Phase::Focus);
                self.pomo.phase = Phase::Focus; self.pomo.round += 1; self.pomo.left_ms = left;
                msg = "Break over. Back to focus.";
            }
        }
        self.pomo.last = now_ms();
        self.credit_ms = 0;
        self.save();
        if ended {
            self.status = msg.into();
            print!("\x07");
            let _ = std::io::stdout().flush();
            let _ = Command::new("notify-send").args(["-a", "mos-tasks", "Pomodoro", msg])
                .stdout(Stdio::null()).stderr(Stdio::null()).spawn();
        }
    }

    fn toggle_pomo(&mut self) {
        self.tick();
        self.pomo.running = !self.pomo.running;
        self.pomo.last = now_ms();
        self.save();
    }

    fn reset_pomo(&mut self) {
        self.tick();
        self.pomo = Pomo { phase: Phase::Focus, round: 1, running: false, left_ms: self.phase_len(Phase::Focus), last: 0 };
        self.save();
    }


    fn change_goal(&mut self, by: i32) {
        let m = (self.goal_min() as i32 + by).clamp(15, 600) as u32;
        self.data.goal = Some(Goal { minutes: m, updated: now_ms() });
        self.save();
    }

    // ---------- sync ----------

    fn token(&self) -> Result<String, String> {
        if let Some(t) = self.cfg.token.as_ref().filter(|t| !t.trim().is_empty()) { return Ok(t.trim().into()); }
        if let Ok(t) = std::env::var("MOS_TASKS_TOKEN") { if !t.trim().is_empty() { return Ok(t.trim().into()); } }
        // Fall back to the GitHub login git already has (credential helper).
        let mut child = Command::new("git").args(["credential", "fill"]).env("GIT_TERMINAL_PROMPT", "0")
            .stdin(Stdio::piped()).stdout(Stdio::piped()).stderr(Stdio::null()).spawn()
            .map_err(|_| "No token: set one in config.toml or MOS_TASKS_TOKEN".to_string())?;
        child.stdin.take().unwrap().write_all(b"protocol=https\nhost=github.com\n\n").map_err(|e| e.to_string())?;
        let out = child.wait_with_output().map_err(|e| e.to_string())?;
        String::from_utf8_lossy(&out.stdout).lines().find_map(|l| l.strip_prefix("password=").map(String::from))
            .ok_or_else(|| "No GitHub login found: set a token in config.toml".into())
    }

    fn sync(&mut self) -> Result<String, String> {
        self.tick();
        let repo = self.cfg.repo.as_deref().and_then(repo_path)
            .ok_or("Set repo = \"owner/name\" in ~/.config/mos-tasks/config.toml")?;
        let token = self.token()?;
        let url = format!("https://api.github.com/repos/{repo}/contents/tasks.json");
        let agent: ureq::Agent = ureq::Agent::config_builder()
            .http_status_as_error(false).timeout_global(Some(Duration::from_secs(20))).build().into();
        let auth = format!("Bearer {token}");
        for _ in 0..3 {
            let mut r = agent.get(&url).header("Authorization", &auth).header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28").header("User-Agent", "mos-tasks")
                .call().map_err(|e| format!("No connection? {e}"))?;
            let code = r.status().as_u16();
            let body = r.body_mut().read_to_string().map_err(|e| e.to_string())?;
            let (sha, remote) = match code {
                200 => {
                    let v: serde_json::Value = serde_json::from_str(&body).map_err(|e| e.to_string())?;
                    let raw: String = v["content"].as_str().unwrap_or("").chars().filter(|c| !c.is_whitespace()).collect();
                    let text = STANDARD.decode(raw).map_err(|e| e.to_string())?;
                    let d: Data = serde_json::from_slice(&text).map_err(|e| format!("Bad tasks.json: {e}"))?;
                    (v["sha"].as_str().map(String::from), d)
                }
                404 => (None, Data::default()),
                401 => return Err("GitHub rejected the token".into()),
                403 => return Err("The token can't read this repo".into()),
                c => return Err(format!("GitHub said {c}")),
            };
            self.data.tasks = merge(&self.data.tasks, &remote.tasks);
            self.data.focus = merge_focus(&self.data.focus, &remote.focus);
            if let Some(g) = remote.goal {
                if self.data.goal.as_ref().is_none_or(|m| g.updated > m.updated) { self.data.goal = Some(g); }
            }
            self.data.version = 1;
            self.save();
            let file = serde_json::to_string_pretty(&self.data).map_err(|e| e.to_string())?;
            let mut put = serde_json::json!({ "message": "Sync from laptop", "content": STANDARD.encode(file) });
            if let Some(s) = sha { put["sha"] = serde_json::Value::String(s); }
            let r = agent.put(&url).header("Authorization", &auth).header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28").header("User-Agent", "mos-tasks")
                .header("Content-Type", "application/json")
                .send(put.to_string()).map_err(|e| format!("No connection? {e}"))?;
            match r.status().as_u16() {
                200 | 201 => {
                    self.local.last_sync = now_ms();
                    self.save();
                    let n = self.live().filter(|t| !t.folder).count();
                    return Ok(format!("Synced · {n} tasks"));
                }
                409 | 422 => continue, // someone wrote in between: merge again on top
                401 => return Err("GitHub rejected the token".into()),
                403 => return Err("The token can't write to this repo".into()),
                404 => return Err("Repo not found (check the name and the token's access)".into()),
                c => return Err(format!("GitHub said {c}")),
            }
        }
        Err("The file kept changing; try again".into())
    }

    fn auto_min(&self) -> u64 { self.local.auto_sync.or(self.cfg.auto_sync_minutes).unwrap_or(30) }

    /// Settings menu: ←/→ on row [i] changes it by [dir]; Enter on an action row runs it.
    fn setting(&mut self, i: usize, dir: i32, term: Option<&mut ratatui::DefaultTerminal>) {
        let fresh = !self.pomo.running && self.pomo.left_ms == self.phase_len(self.pomo.phase);
        match i {
            0 => {
                let cur = (self.local.focus_min, self.local.break_min, self.local.rounds);
                let n = PRESETS.len() as i32;
                let at = PRESETS.iter().position(|p| *p == cur).map(|x| x as i32).unwrap_or(if dir > 0 { -1 } else { 0 });
                (self.local.focus_min, self.local.break_min, self.local.rounds) = PRESETS[(at + dir).rem_euclid(n) as usize];
                self.reset_pomo();
            }
            1 => self.local.focus_min = (self.local.focus_min as i32 + 5 * dir).clamp(5, 180) as u32,
            2 => self.local.break_min = (self.local.break_min as i32 + dir).clamp(1, 60) as u32,
            3 => self.local.rounds = (self.local.rounds as i32 + dir).clamp(1, 12) as u32,
            4 => self.change_goal(15 * dir),
            5 => {
                const OPTS: [u64; 4] = [0, 15, 30, 60];
                let at = OPTS.iter().position(|m| *m == self.auto_min()).unwrap_or(2) as i32;
                self.local.auto_sync = Some(OPTS[(at + dir).rem_euclid(4) as usize]);
                self.last_try = now_ms();
            }
            6 if dir == 0 => { self.reset_pomo(); self.status = "Pomodoro reset".into(); }
            7 if dir == 0 => { self.tick(); self.next_phase(false); self.status = "Skipped to the next phase".into(); }
            8 if dir == 0 => {
                self.status = "Syncing…".into();
                if let Some(t) = term { let _ = t.draw(|f| draw(f, self)); }
                self.status = match self.sync() { Ok(m) => m, Err(e) => format!("Sync failed: {e}") };
            }
            _ => {}
        }
        // New lengths show at once when the timer hasn't started.
        if (1..=3).contains(&i) && fresh { self.reset_pomo(); }
        self.save();
    }

    fn auto_every_ms(&self) -> i64 {
        if self.cfg.repo.is_none() { return 0; }
        self.auto_min() as i64 * 60_000
    }

    /// Syncs when the interval has passed since the last sync (or the last failed try).
    fn auto_sync(&mut self, term: &mut ratatui::DefaultTerminal) {
        let every = self.auto_every_ms();
        if every == 0 || now_ms() - self.local.last_sync.max(self.last_try) < every { return; }
        self.last_try = now_ms();
        self.status = "Syncing…".into();
        let _ = term.draw(|f| draw(f, self));
        self.status = match self.sync() { Ok(m) => format!("{m} (auto)"), Err(e) => format!("Auto sync failed: {e}") };
    }

    // ---------- keys ----------

    fn clamp(&mut self) {
        let a = self.tree().len();
        let t = self.today_list().len();
        self.sel_all = self.sel_all.min(a.saturating_sub(1));
        self.sel_today = self.sel_today.min(t.saturating_sub(1));
    }

    fn key(&mut self, code: KeyCode, mods: KeyModifiers, term: Option<&mut ratatui::DefaultTerminal>) {
        match std::mem::replace(&mut self.mode, Mode::Normal) {
            Mode::Settings(i) => match code {
                KeyCode::Esc | KeyCode::Char('o') | KeyCode::Char('q') => {}
                KeyCode::Up => self.mode = Mode::Settings(i.saturating_sub(1)),
                KeyCode::Down => self.mode = Mode::Settings((i + 1).min(SETTINGS - 1)),
                KeyCode::Left => { self.setting(i, -1, None); self.mode = Mode::Settings(i); }
                KeyCode::Right => { self.setting(i, 1, None); self.mode = Mode::Settings(i); }
                KeyCode::Enter => { self.setting(i, 0, term); self.mode = Mode::Settings(i); }
                _ => self.mode = Mode::Settings(i),
            },
            Mode::Confirm(id) => {
                if matches!(code, KeyCode::Char('y') | KeyCode::Enter) {
                    let name = self.get(id).map(|t| t.name.clone()).unwrap_or_default();
                    self.delete(id);
                    self.status = format!("Deleted {name}");
                }
            }
            Mode::Typing(kind, mut text) => match code {
                KeyCode::Esc => {}
                KeyCode::Enter => {
                    if !text.trim().is_empty() {
                        match kind {
                            Input::NewTask(p) | Input::NewFolder(p) => {
                                let folder = matches!(kind, Input::NewFolder(_));
                                if let Some(p) = p { self.collapsed.remove(&p); }
                                let id = self.add(p, &text, folder);
                                // Select what was just made, so the next "a" goes next to it (or into the new folder).
                                if let Some(i) = self.tree().iter().position(|r| r.id == id) { self.pane = Pane::All; self.sel_all = i; }
                            }
                            Input::Edit(id) => {
                                let folder = self.get(id).is_some_and(|t| t.folder);
                                if folder { self.touch(id, |t| t.name = text.trim().into()); }
                                else {
                                    let (name, due, due_min) = parse(&text, today());
                                    self.touch(id, |t| { t.name = name; t.due = due; t.due_min = due_min; });
                                }
                            }
                        }
                    }
                }
                KeyCode::Backspace => { text.pop(); self.mode = Mode::Typing(kind, text); }
                // Tab: put the new item at the top level instead of the selected folder (and back).
                KeyCode::Tab => {
                    let flip = |p: Option<i64>, here: Option<i64>| if p.is_some() { None } else { here };
                    let here = self.target_folder();
                    let kind = match kind {
                        Input::NewTask(p) => Input::NewTask(flip(p, here)),
                        Input::NewFolder(p) => Input::NewFolder(flip(p, here)),
                        k => k,
                    };
                    self.mode = Mode::Typing(kind, text);
                }
                KeyCode::Char('u') if mods.contains(KeyModifiers::CONTROL) => { self.mode = Mode::Typing(kind, String::new()); }
                KeyCode::Char(c) => { text.push(c); self.mode = Mode::Typing(kind, text); }
                _ => { self.mode = Mode::Typing(kind, text); }
            },
            Mode::Normal => {
                let sel = self.selected();
                match code {
                    KeyCode::Char('q') => self.quit = true,
                    KeyCode::Char('c') if mods.contains(KeyModifiers::CONTROL) => self.quit = true,
                    KeyCode::Char('o') => self.mode = Mode::Settings(0),
                    KeyCode::Tab => {
                        self.pane = if self.pane == Pane::All { Pane::Today } else { Pane::All };
                    }
                    KeyCode::Down => match self.pane {
                        Pane::All => self.sel_all += 1,
                        Pane::Today => self.sel_today += 1,
                    },
                    KeyCode::Up => match self.pane {
                        Pane::All => self.sel_all = self.sel_all.saturating_sub(1),
                        Pane::Today => self.sel_today = self.sel_today.saturating_sub(1),
                    },
                    KeyCode::Char(' ') => if let Some(id) = sel {
                        if self.get(id).is_some_and(|t| !t.folder) { self.toggle_done(id); }
                    },
                    KeyCode::Enter => if let Some(id) = sel {
                        if self.get(id).is_some_and(|t| t.folder) {
                            if !self.collapsed.remove(&id) { self.collapsed.insert(id); }
                        }
                    },
                    KeyCode::Char('t') => if let Some(id) = sel { self.toggle_plan(id) },
                    KeyCode::Char('a') => self.mode = Mode::Typing(Input::NewTask(self.target_folder()), String::new()),
                    KeyCode::Char('f') => self.mode = Mode::Typing(Input::NewFolder(self.target_folder()), String::new()),
                    KeyCode::Char('e') => if let Some(t) = sel.and_then(|id| self.get(id)) {
                        let text = if t.folder { t.name.clone() } else { unparse(t) };
                        self.mode = Mode::Typing(Input::Edit(t.id), text);
                    },
                    KeyCode::Char('d') => if let Some(id) = sel { self.mode = Mode::Confirm(id) },
                    KeyCode::Char('p') => self.toggle_pomo(),
                    KeyCode::Char('s') => {
                        self.status = "Syncing…".into();
                        if let Some(t) = term { let _ = t.draw(|f| draw(f, self)); }
                        self.status = match self.sync() { Ok(m) => m, Err(e) => format!("Sync failed: {e}") };
                    }
                    _ => {}
                }
            }
        }
        self.clamp();
    }
}

fn repo_path(input: &str) -> Option<String> {
    let s = input.trim().trim_end_matches('/');
    let s = s.strip_suffix(".git").unwrap_or(s);
    let re = Regex::new(r"(?:github\.com[/:])?([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)$").unwrap();
    re.captures(s).map(|c| format!("{}/{}", &c[1], &c[2]))
}

// ---------- drawing ----------

fn panel(title: String, focused: bool) -> Block<'static> {
    Block::bordered().border_type(BorderType::Rounded)
        .border_style(Style::new().fg(if focused { ACCENT } else { Color::Rgb(60, 60, 60) }))
        .title(Span::styled(title, Style::new().fg(if focused { Color::White } else { MUTED }).bold()))
}

/// "School / Logic / Prolog"; deeper or long paths become "School / … / Prolog". Same as the phone.
fn short_path(path: &[String]) -> String {
    let full = path.join(" / ");
    if path.len() <= 2 || (path.len() == 3 && full.chars().count() <= 38) { full }
    else { format!("{} / … / {}", path[0], path[path.len() - 1]) }
}

fn task_line(t: &Item, indent: usize, folder_label: Option<String>) -> Line<'static> {
    let td = today();
    let mut spans = vec![Span::raw("  ".repeat(indent))];
    if t.done {
        spans.push(Span::styled("[x] ", Style::new().fg(MUTED)));
        spans.push(Span::styled(t.name.clone(), Style::new().fg(MUTED).crossed_out()));
    } else {
        spans.push(Span::raw("[ ] "));
        spans.push(Span::raw(t.name.clone()));
    }
    if !t.done {
        let d = due_text(t);
        if !d.is_empty() {
            let c = if t.due.is_some_and(|x| x <= td) { ACCENT } else { MUTED };
            spans.push(Span::styled(format!("  {d}"), Style::new().fg(c)));
        }
        if t.plan.is_some_and(|p| p <= td) && !t.due.is_some_and(|x| x <= td) && folder_label.is_none() {
            spans.push(Span::styled("  • today", Style::new().fg(ACCENT)));
        }
    }
    if let Some(f) = folder_label.as_ref().filter(|f| !f.is_empty()) { spans.push(Span::styled(format!("  · {f}"), Style::new().fg(MUTED))); }
    Line::from(spans)
}

/// Big digits for the timer, 5 rows tall.
fn big(text: &str) -> [String; 5] {
    const G: [[&str; 5]; 11] = [
        ["█████", "█   █", "█   █", "█   █", "█████"], ["  ██ ", "   █ ", "   █ ", "   █ ", "  ███"],
        ["█████", "    █", "█████", "█    ", "█████"], ["█████", "    █", " ████", "    █", "█████"],
        ["█   █", "█   █", "█████", "    █", "    █"], ["█████", "█    ", "█████", "    █", "█████"],
        ["█████", "█    ", "█████", "█   █", "█████"], ["█████", "    █", "   █ ", "  █  ", "  █  "],
        ["█████", "█   █", "█████", "█   █", "█████"], ["█████", "█   █", "█████", "    █", "█████"],
        ["   ", " █ ", "   ", " █ ", "   "],
    ];
    let mut rows: [String; 5] = Default::default();
    for (n, c) in text.chars().enumerate() {
        let g = match c { '0'..='9' => &G[c as usize - '0' as usize], _ => &G[10] };
        for (k, row) in rows.iter_mut().enumerate() { if n > 0 { row.push(' '); } row.push_str(g[k]); }
    }
    rows
}

/// Bigger digits for the timer: a 5×7 font with each dot two columns wide, so a digit is 10 by 7.
fn big_hi(text: &str) -> Vec<String> {
    const G: [[&str; 7]; 11] = [
        ["█████", "█   █", "█   █", "█   █", "█   █", "█   █", "█████"],
        ["  ██ ", "   █ ", "   █ ", "   █ ", "   █ ", "   █ ", "  ███"],
        ["█████", "    █", "    █", "█████", "█    ", "█    ", "█████"],
        ["█████", "    █", "    █", " ████", "    █", "    █", "█████"],
        ["█   █", "█   █", "█   █", "█████", "    █", "    █", "    █"],
        ["█████", "█    ", "█    ", "█████", "    █", "    █", "█████"],
        ["█████", "█    ", "█    ", "█████", "█   █", "█   █", "█████"],
        ["█████", "    █", "    █", "   █ ", "  █  ", "  █  ", "  █  "],
        ["█████", "█   █", "█   █", "█████", "█   █", "█   █", "█████"],
        ["█████", "█   █", "█   █", "█████", "    █", "    █", "█████"],
        ["   ", "   ", " █ ", "   ", " █ ", "   ", "   "],
    ];
    let mut rows = vec![String::new(); 7];
    for (n, c) in text.chars().enumerate() {
        let g = match c { '0'..='9' => &G[c as usize - '0' as usize], _ => &G[10] };
        for (k, row) in rows.iter_mut().enumerate() {
            if n > 0 { row.push_str("  "); }
            for ch in g[k].chars() { row.push(ch); row.push(ch); }
        }
    }
    rows
}

fn draw(f: &mut Frame, app: &App) {
    // Left: Today above All tasks. Right: the Pomodoro with a big clock, and focus stats under it.
    let [body, foot] = Layout::vertical([Constraint::Min(3), Constraint::Length(1)]).areas(f.area());
    let right_w = if body.width >= 110 { 62 } else { (body.width / 2).max(30) };
    let [left_a, right_a] = Layout::horizontal([Constraint::Min(20), Constraint::Length(right_w)]).areas(body);
    let [pomo_a, stats_a] = Layout::vertical([Constraint::Min(9), Constraint::Length(9)]).areas(right_a);
    let p = &app.pomo;
    let secs = (p.left_ms + 999) / 1000;
    let focus = p.phase == Phase::Focus;
    let color = if focus { ACCENT } else { Color::Rgb(90, 200, 250) };
    let pb = panel(format!(" Pomodoro · {}×{} ", app.local.focus_min, app.local.rounds), false);
    let inner = pb.inner(pomo_a);
    f.render_widget(pb, pomo_a);
    let clock = format!("{:02}:{:02}", secs / 60, secs % 60);
    // The big clock when there's room for it, the smaller one otherwise.
    let digits: Vec<String> = if inner.width >= 56 && inner.height >= 12 { big_hi(&clock) } else { big(&clock).to_vec() };
    let dh = digits.len() as u16;
    let [_, head_a, _, digits_a, _, bar_a, _] = Layout::vertical([
        Constraint::Fill(1), Constraint::Length(1), Constraint::Length(1), Constraint::Length(dh), Constraint::Length(1), Constraint::Length(1), Constraint::Fill(1),
    ]).areas(inner);
    let state = if p.running { "" } else if p.left_ms == app.phase_len(p.phase) { "  ·  p to start" } else { "  ·  paused" };
    f.render_widget(Paragraph::new(Line::from(vec![
        Span::styled(if focus { "FOCUS" } else { "BREAK" }, Style::new().fg(color).bold()),
        Span::styled(format!("  ·  round {} of {}{state}", p.round, app.local.rounds), Style::new().fg(MUTED)),
    ])).alignment(Alignment::Center), head_a);
    let dstyle = Style::new().fg(if p.running { Color::White } else { MUTED });
    f.render_widget(Paragraph::new(digits.iter().map(|l| Line::styled(l.clone(), dstyle)).collect::<Vec<_>>())
        .alignment(Alignment::Center), digits_a);
    let total = app.phase_len(p.phase).max(1);
    let bw = (digits[0].chars().count() as u16).min(bar_a.width);
    let bar = Rect { x: bar_a.x + (bar_a.width - bw) / 2, width: bw, ..bar_a };
    f.render_widget(Gauge::default().ratio(((total - p.left_ms) as f64 / total as f64).clamp(0.0, 1.0)).label("")
        .gauge_style(Style::new().fg(color).bg(Color::Rgb(38, 38, 38))), bar);

    let td = today();
    let week_start = td - (date(td).weekday().num_days_from_monday() as i64);
    let week: u64 = (week_start..=td).map(|d| app.day_sec(d)).sum();
    let goal = app.goal_min() as u64 * 60;
    let today_s = app.day_sec(td);
    let sb = panel(" Focus · phone + laptop ".into(), false);
    let si = sb.inner(stats_a);
    f.render_widget(sb, stats_a);
    let [_, s1, s2, s3, _, s4, s5] = Layout::vertical([Constraint::Length(1); 7]).areas(si);
    let stat = |k: &str, v: String| Line::from(vec![Span::styled(format!("  {k:<9}"), Style::new().fg(MUTED)), Span::styled(v, Style::new().bold())]);
    f.render_widget(Paragraph::new(stat("Today", dur(today_s))), s1);
    f.render_widget(Paragraph::new(stat("Week", dur(week))), s2);
    f.render_widget(Paragraph::new(stat("Streak", format!("{} days", app.streak()))), s3);
    f.render_widget(Paragraph::new(Line::from(vec![
        Span::styled("  Goal     ", Style::new().fg(MUTED)),
        Span::raw(format!("{} of {}", dur(today_s.min(goal)), dur(goal))),
    ])), s4);
    let gbar = Rect { x: s5.x + 2, width: s5.width.saturating_sub(4), ..s5 };
    f.render_widget(Gauge::default().ratio((today_s as f64 / goal.max(1) as f64).clamp(0.0, 1.0)).label("")
        .gauge_style(Style::new().fg(ACCENT).bg(Color::Rgb(38, 38, 38))), gbar);

    // Tasks: Today on top (as tall as it needs, up to about half), the whole tree under it.
    let n_today = app.today_list().len() as u16;
    let [today_a, all_a] = Layout::vertical([
        Constraint::Length((n_today.max(1) + 2).min(left_a.height / 2).max(3)), Constraint::Min(3),
    ]).areas(left_a);
    let rows = app.tree();
    let left = app.live().filter(|t| !t.folder && !t.done).count();
    let items: Vec<ListItem> = rows.iter().filter_map(|r| app.get(r.id).map(|t| (r, t))).map(|(r, t)| {
        if t.folder {
            let open = !app.collapsed.contains(&t.id);
            let n = app.live().filter(|k| k.parent == Some(t.id) && !k.folder && !k.done).count();
            ListItem::new(Line::from(vec![
                Span::raw("  ".repeat(r.depth)),
                Span::styled(if open { "▾ " } else { "▸ " }, Style::new().fg(MUTED)),
                Span::styled(t.name.clone(), Style::new().bold()),
                Span::styled(if n > 0 { format!("  {n}") } else { String::new() }, Style::new().fg(MUTED)),
            ]))
        } else { ListItem::new(task_line(t, r.depth, None)) }
    }).collect();
    let hl = Style::new().bg(Color::Rgb(38, 38, 38));
    let mut st = ListState::default().with_selected(if rows.is_empty() { None } else { Some(app.sel_all) });
    let empty_all = rows.is_empty();
    f.render_stateful_widget(List::new(items).highlight_style(if app.pane == Pane::All { hl } else { Style::new() })
        .block(panel(format!(" All tasks · {left} left "), app.pane == Pane::All)), all_a, &mut st);
    if empty_all {
        f.render_widget(Paragraph::new(Span::styled("  –   a adds a task, f a folder, s syncs", Style::new().fg(MUTED))),
            Rect { x: all_a.x + 1, y: all_a.y + 1, width: all_a.width.saturating_sub(2), height: 1 });
    }

    let ids = app.today_list();
    let folders = app.folders();
    let done = ids.iter().filter(|id| app.get(**id).is_some_and(|t| t.done)).count();
    let items: Vec<ListItem> = ids.iter().filter_map(|id| app.get(*id)).map(|t| {
        let fname = short_path(&app.path_of(t, &folders));
        ListItem::new(task_line(t, 0, Some(fname)))
    }).collect();
    let mut st = ListState::default().with_selected(if ids.is_empty() { None } else { Some(app.sel_today) });
    f.render_stateful_widget(List::new(items).highlight_style(if app.pane == Pane::Today { hl } else { Style::new() })
        .block(panel(format!(" Today · {} left · {done} of {} done ", ids.len() - done, ids.len()), app.pane == Pane::Today)), today_a, &mut st);
    if ids.is_empty() {
        f.render_widget(Paragraph::new(Span::styled("  –", Style::new().fg(MUTED))),
            Rect { x: today_a.x + 1, y: today_a.y + 1, width: today_a.width.saturating_sub(2), height: 1 });
    }

    // Key bar, or the last message for a moment.
    let synced = if app.local.last_sync > 0 {
        chrono::DateTime::from_timestamp_millis(app.local.last_sync).map(|d| d.with_timezone(&Local).format("synced %H:%M").to_string()).unwrap_or_default()
    } else { "not synced".into() };
    let keys: &[(&str, &str)] = match app.mode {
        Mode::Settings(_) => &[("↑↓", "choose"), ("←→", "change"), ("Enter", "run"), ("Esc", "close")],
        Mode::Typing(..) => &[("Enter", "save"), ("Tab", "top level / folder"), ("Esc", "cancel")],
        Mode::Confirm(_) => &[("y", "delete"), ("n", "keep")],
        Mode::Normal => &[("Tab", "pane"), ("↑↓", "move"), ("Space", "tick"), ("Enter", "fold"), ("t", "today"), ("a", "task"),
            ("f", "folder"), ("e", "edit"), ("d", "delete"), ("p", "timer"), ("s", "sync"), ("o", "settings"), ("q", "quit")],
    };
    let mut spans = vec![Span::raw(" ")];
    for (k, v) in keys {
        spans.push(Span::styled(k.to_string(), Style::new().fg(ACCENT).bold()));
        spans.push(Span::styled(format!(" {v}   "), Style::new().fg(MUTED)));
    }
    let [keys_a, msg_a] = Layout::horizontal([Constraint::Min(10), Constraint::Length((app.status.chars().count() + synced.len() + 6) as u16)]).areas(foot);
    f.render_widget(Paragraph::new(Line::from(spans)), keys_a);
    f.render_widget(Paragraph::new(Line::from(vec![
        Span::raw(app.status.clone()),
        Span::styled(format!("  {synced} "), Style::new().fg(MUTED)),
    ])).alignment(Alignment::Right), msg_a);

    // Popups.
    match &app.mode {
        Mode::Typing(kind, text) => {
            let title = match kind {
                Input::NewTask(p) => format!(" New task in {} ", app.folder_name(*p)),
                Input::NewFolder(p) => format!(" New folder in {} ", app.folder_name(*p)),
                Input::Edit(_) => " Edit ".to_string(),
            };
            let area = popup(f.area(), 64, 4);
            f.render_widget(Clear, area);
            let b = panel(title, true);
            let inner = b.inner(area);
            f.render_widget(b, area);
            f.render_widget(Paragraph::new(vec![
                Line::from(vec![Span::raw(text.clone()), Span::styled("▏", Style::new().fg(ACCENT))]),
                Line::from(Span::styled(match kind {
                    Input::NewFolder(_) => "",
                    _ => ".d 22.12 .t 15:00 sets a date and time",
                }, Style::new().fg(MUTED))),
            ]), inner);
        }
        Mode::Confirm(id) => {
            let area = popup(f.area(), 50, 3);
            f.render_widget(Clear, area);
            let name = app.get(*id).map(|t| t.name.clone()).unwrap_or_default();
            let what = if app.get(*id).is_some_and(|t| t.folder) { " and everything in it" } else { "" };
            f.render_widget(Paragraph::new(format!("Delete {name}{what}?  y / n")).block(panel(" Delete ".into(), true)), area);
        }
        Mode::Settings(sel) => {
            let area = popup(f.area(), 64, SETTINGS as u16 + 1);
            f.render_widget(Clear, area);
            let preset = PRESETS.iter().find(|p| **p == (app.local.focus_min, app.local.break_min, app.local.rounds))
                .map(|p| format!("{}×{}", p.0, p.2)).unwrap_or_else(|| "custom".into());
            let auto = match app.auto_min() { 0 => "off".to_string(), m => format!("every {m} min") };
            let rows: [(&str, String); SETTINGS] = [
                ("Preset", preset),
                ("Focus", format!("{} min", app.local.focus_min)),
                ("Break", format!("{} min", app.local.break_min)),
                ("Rounds", app.local.rounds.to_string()),
                ("Daily goal", format!("{}  (synced)", dur(app.goal_min() as u64 * 60))),
                ("Auto sync", auto),
                ("Reset Pomodoro", String::new()),
                ("Skip to next phase", String::new()),
                ("Sync now", app.cfg.repo.clone().unwrap_or_else(|| "set repo in config.toml".into())),
            ];
            let lines: Vec<Line> = rows.iter().enumerate().map(|(i, (k, v))| {
                let on = i == *sel;
                let action = i >= 6;
                let val = if action { v.clone() } else { format!("‹ {v} ›") };
                let st = if on { Style::new().bg(Color::Rgb(38, 38, 38)) } else { Style::new() };
                Line::from(vec![
                    Span::styled(format!(" {k:<20}"), st.fg(if on { Color::White } else { MUTED })),
                    Span::styled(format!("{val:<40}"), st.fg(if on && !action { ACCENT } else if action { MUTED } else { Color::White })),
                ])
            }).collect();
            let mut all = lines;
            all.insert(6, Line::raw(""));
            f.render_widget(Paragraph::new(all).block(panel(" Settings ".into(), true)), area);
        }
        Mode::Normal => {}
    }
}

fn popup(area: Rect, w: u16, h: u16) -> Rect {
    let w = w.min(area.width.saturating_sub(2));
    let h = (h + 2).min(area.height);
    Rect { x: area.x + (area.width - w) / 2, y: area.y + (area.height.saturating_sub(h)) / 2, width: w, height: h }
}

fn main() -> std::io::Result<()> {
    let args: Vec<String> = std::env::args().collect();
    let mut app = App::load();
    if args.get(1).map(String::as_str) == Some("sync") {
        // `mos-tasks sync`: sync without opening the screen.
        match app.sync() { Ok(m) => println!("{m}"), Err(e) => { eprintln!("Sync failed: {e}"); std::process::exit(1) } }
        return Ok(());
    }
    if args.get(1).map(String::as_str) == Some("--today") {
        for id in app.today_list() { if let Some(t) = app.get(id) { println!("[{}] {} {}", if t.done { "x" } else { " " }, t.name, due_text(t)); } }
        return Ok(());
    }
    if args.get(1).map(String::as_str) == Some("--snapshot") {
        // For checking the layout without a terminal: apply keys, then print one frame as text.
        // Keys: plain characters, or <tab> <enter> <esc> <down> <up> <bs>.
        let keys = args.get(2).cloned().unwrap_or_default();
        let re = Regex::new(r"<(\w+)>|(.)").unwrap();
        for c in re.captures_iter(&keys) {
            let code = match c.get(1).map(|m| m.as_str()) {
                Some("tab") => KeyCode::Tab, Some("enter") => KeyCode::Enter, Some("esc") => KeyCode::Esc,
                Some("down") => KeyCode::Down, Some("space") => KeyCode::Char(' '), Some("left") => KeyCode::Left, Some("right") => KeyCode::Right, Some("up") => KeyCode::Up, Some("bs") => KeyCode::Backspace,
                Some(_) => continue,
                None => KeyCode::Char(c[2].chars().next().unwrap()),
            };
            app.key(code, KeyModifiers::NONE, None);
        }
        let mut t = Terminal::new(ratatui::backend::TestBackend::new(110, 30)).unwrap();
        t.draw(|f| draw(f, &app)).unwrap();
        let buf = t.backend().buffer().clone();
        for y in 0..buf.area.height {
            let line: String = (0..buf.area.width).map(|x| buf[(x, y)].symbol().to_string()).collect();
            println!("{}", line.trim_end());
        }
        return Ok(());
    }
    let mut term = ratatui::init();
    let res = (|| -> std::io::Result<()> {
        while !app.quit {
            app.tick();
            app.auto_sync(&mut term);
            term.draw(|f| draw(f, &app))?;
            if event::poll(Duration::from_millis(250))? {
                if let Event::Key(k) = event::read()? {
                    if k.kind == KeyEventKind::Press { app.key(k.code, k.modifiers, Some(&mut term)); }
                }
            }
        }
        Ok(())
    })();
    app.tick();
    app.save();
    // With auto sync on, leave the repo up to date on the way out.
    if res.is_ok() && app.auto_every_ms() > 0 {
        app.status = "Syncing before quitting…".into();
        let _ = term.draw(|f| draw(f, &app));
        if let Err(e) = app.sync() { ratatui::restore(); eprintln!("Sync on quit failed: {e}"); return res; }
    }
    ratatui::restore();
    res
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn pomodoro_logs_focus_and_changes_phase() {
        let dir = std::env::temp_dir().join(format!("mos-tasks-test-{}", std::process::id()));
        unsafe { std::env::set_var("XDG_DATA_HOME", &dir); std::env::set_var("XDG_CONFIG_HOME", &dir); }
        let mut app = App::load();
        app.toggle_pomo();
        app.pomo.last = now_ms() - 61_000;
        app.tick();
        let k = today().to_string();
        assert_eq!(app.data.focus[&app.me][&k], 61);
        assert_eq!(app.pomo.phase, Phase::Focus);
        app.pomo.left_ms = 500;
        app.pomo.last = now_ms() - 5_000;
        app.tick();
        assert_eq!(app.pomo.phase, Phase::Break);
        // Another device's minutes add to ours in the stats.
        app.data.focus.entry("phone".into()).or_default().insert(k.clone(), 100);
        assert_eq!(app.day_sec(today()), 161);
        let _ = std::fs::remove_dir_all(dir);
    }

    #[test]
    fn merge_rules() {
        let a = Item { id: 1, name: "old".into(), updated: 10, ..Default::default() };
        let b = Item { id: 1, name: "new".into(), updated: 20, ..Default::default() };
        assert_eq!(merge(&[a.clone()], &[b.clone()])[0].name, "new");
        assert_eq!(merge(&[b.clone()], &[a.clone()])[0].name, "new");
        let gone = Item { id: 1, deleted: true, updated: now_ms(), ..Default::default() };
        assert!(merge(&[b], &[gone])[0].deleted);
        let mut f1 = Focus::new(); f1.entry("phone".into()).or_default().insert("5".into(), 30);
        let mut f2 = Focus::new(); f2.entry("phone".into()).or_default().insert("5".into(), 20);
        f2.entry("laptop".into()).or_default().insert("5".into(), 7);
        let m = merge_focus(&f1, &f2);
        assert_eq!(m["phone"]["5"], 30);
        assert_eq!(m["laptop"]["5"], 7);
    }

    #[test]
    fn parses_dates_and_times() {
        let td = (NaiveDate::from_ymd_opt(2026, 12, 10).unwrap() - epoch()).num_days();
        let (n, d, m) = parse("Exam .d 22.12 .t 9:30 room 4", td);
        assert_eq!(n, "Exam room 4");
        assert_eq!(d, Some(td + 12));
        assert_eq!(m, Some(570));
        let (_, d, _) = parse("x .d 1.1", td);
        assert_eq!(date(d.unwrap()), NaiveDate::from_ymd_opt(2027, 1, 1).unwrap());
    }
}
