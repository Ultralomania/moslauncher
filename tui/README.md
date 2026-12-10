# mos-tasks

The MOS launcher's tasks and Pomodoro in a terminal (Rust + ratatui). It syncs with the phone through
a private GitHub repo. See [../SYNC.md](../SYNC.md) for the format.

```
╭ Pomodoro · 25×4 · Focus · round 1 of 4 · paused ─────╮╭ Focus stats · both devices ──────────╮
│25:00   p start/pause · r reset · n skip · P preset   ││Today 1h 5m   Week 6h 20m   Streak 3 │
╰──────────────────────────────────────────────────────╯╰──────────────────────────────────────╯
╭ All tasks · 4 left ──────────────────────────────────╮╭ Today · 3 left · 0 of 3 done ────────╮
│▾ Logical Programming                                 ││[ ] Call bank  due 10.12 09:15 · Life │
│  ▾ Prolog  2                                         ││[ ] Read chapter 4  · Prolog          │
│    [ ] Prolog exercise 3  due 15.12 15:00            ││[ ] Gym  · Life                       │
│    [ ] Read chapter 4  • today                       ││                                      │
│▾ Life  2                                             ││                                      │
│  [ ] Call bank  due 10.12 09:15                      ││                                      │
│  [ ] Gym  • today                                    ││                                      │
╰──────────────────────────────────────────────────────╯╰──────────────────────────────────────╯
```

## Install

```bash
cargo install --path tui     # from the moslauncher repo; puts mos-tasks in ~/.cargo/bin
```

Then create `~/.config/mos-tasks/config.toml`:

```toml
repo = "you/your-private-tasks-repo"
# token = "github_pat_..."   # optional
auto_sync_minutes = 30         # sync on its own while open, on start and on quit; 0 = only with s
```

Without a token in the config, mos-tasks uses `MOS_TASKS_TOKEN`, or else the GitHub login git already
has (`git credential fill`). Any of these needs read and write access to the repo's contents.

## Use

Run `mos-tasks`. Press `?` for all keys. The main ones:

| Key | |
|---|---|
| `Tab` | switch between **All tasks** (the folder tree) and **Today** |
| `Space` | tick or untick a task |
| `t` | pick a task for Today, or unpick it (tasks due today are on it anyway) |
| `a` / `f` | add a task or folder in the selected folder (`A` / `F` adds at the top level) |
| `e` | edit; `.d 22.12 .t 15:00` in the text sets a date and time |
| `d` | delete |
| `Enter` | open or close a folder |
| `p` `r` `n` `P` | Pomodoro: start or pause, reset, skip, next preset |
| `+` `-` | daily focus goal |
| `s` | sync with the phone |

`mos-tasks sync` syncs without opening the screen, and `mos-tasks --today` prints the Today list.

Data lives in `~/.local/share/mos-tasks/`: `tasks.json`, the same shape as the synced file, and
`local.json`, which holds the Pomodoro lengths and is never synced. Focus time counted here is added to
the phone's in the stats on both sides.
