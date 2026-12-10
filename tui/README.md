# mos-tasks

The MOS launcher's tasks and Pomodoro in a terminal (Rust + ratatui). It syncs with the phone through
a private GitHub repo. See [../SYNC.md](../SYNC.md) for the format.

```
╭ Pomodoro · 25×4 ─────────────────────────────────────╮╭ Focus · phone + laptop ──────────────╮
│        FOCUS  ·  round 1 of 4  ·  p to start         ││                                      │
│                                                      ││  Today    1h 5m                      │
│            █████ █████     █████ █████               ││  Week     6h 20m                     │
│                █ █      █  █   █ █   █               ││  Streak   3 days                     │
│            █████ █████     █   █ █   █               ││                                      │
│            █         █  █  █   █ █   █               ││  Goal     1h 5m of 2h 0m             │
│            █████ █████     █████ █████               ││  ██████████████░░░░░░░░░░░░░         │
│                                                      ││                                      │
│  ████████████████░░░░░░░░░░░░░░░░░░░░░░░░░░░░░░░░░   ││                                      │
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
                               # (the settings menu can change this too)
```

Without a token in the config, mos-tasks uses `MOS_TASKS_TOKEN`, or else the GitHub login git already
has (`git credential fill`). Any of these needs read and write access to the repo's contents.

## Use

Run `mos-tasks`. The keys are always shown in the bar at the bottom, one key per action:

| Key | |
|---|---|
| `Tab` | switch between **All tasks** (the folder tree) and **Today** |
| `↑` `↓` | move |
| `Space` | tick or untick a task |
| `Enter` | open or close a folder |
| `t` | pick a task for Today, or unpick it (tasks due today are on it anyway) |
| `a` / `f` | add a task or folder in the selected folder; `Tab` in the box puts it at the top level |
| `e` | edit; `.d 22.12 .t 15:00` in the text sets a date and time |
| `d` | delete |
| `p` | start or pause the Pomodoro |
| `s` | sync with the phone |
| `o` | settings |
| `q` | quit |

**Settings** (`o`): Pomodoro preset, focus and break lengths, rounds, daily goal (synced), auto sync
(off, 15, 30 or 60 minutes), reset Pomodoro, skip to the next phase, and sync now. Use `↑` `↓` to choose
a row, `←` `→` to change it, and `Enter` to run an action.

`mos-tasks sync` syncs without opening the screen, and `mos-tasks --today` prints the Today list.

Data lives in `~/.local/share/mos-tasks/`: `tasks.json`, the same shape as the synced file, and
`local.json`, which holds the Pomodoro lengths and is never synced. Focus time counted here is added to
the phone's in the stats on both sides.
