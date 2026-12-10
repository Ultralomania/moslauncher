# Task sync format

The launcher and the laptop TUI (`tui/`) share tasks through one file, `tasks.json`, in a private
GitHub repo. They read and write it with the GitHub contents API. Sync is manual: each app has a Sync button.

```json
{
  "version": 1,
  "focus": { "phone": { "20432": 3600 }, "laptop-myhost": { "20432": 1500 } },
  "goal": { "minutes": 120, "updated": 1765370000000 },
  "tasks": [
    {
      "id": 1734567890123,
      "parent": null,
      "order": 0,
      "name": "Logical Programming",
      "folder": true,
      "updated": 1765370000000
    },
    {
      "id": 1734567890456,
      "parent": 1734567890123,
      "order": 0,
      "name": "Prolog exercise 3",
      "folder": false,
      "done": false,
      "due": 20432,
      "dueMin": 900,
      "plan": 20432,
      "updated": 1765370000000
    },
    {
      "id": 99,
      "deleted": true,
      "updated": 1765370000000
    }
  ]
}
```

| Field | Meaning |
|---|---|
| `id` | Unique number. New ids are random, below 2^53, so the two apps never clash. |
| `parent` | Id of the folder the item is in, or `null` for the top level. |
| `order` | Position among its siblings. |
| `folder` | `true` for a folder, `false` for a task. |
| `done`, `doneDay` | Ticked, and the day it was ticked. |
| `due`, `dueMin` | Due day, and an optional time on that day in minutes after midnight. |
| `plan` | The day it was picked for Today. An unfinished pick carries over to later days. |
| `updated` | When this item last changed, in milliseconds since 1970 (UTC). |
| `deleted` | A tombstone. It is kept so a deletion reaches the other side. Tombstones are dropped after 90 days. |

All days are counted from 1970-01-01 (epoch days, local date).

| `focus` | Pomodoro focus time: per device, then per epoch day, in seconds. |
| `goal` | The daily focus goal in minutes, and when it last changed. |

Running Pomodoro sessions are never synced, only the time they logged.

## Merging

Both apps merge the same way:

1. For every id, the copy with the newer `updated` wins. On a tie, a deletion wins.
2. The tree is rebuilt from `parent` and `order`. An item whose folder is gone (deleted, or a loop)
   moves to the top level, so nothing is lost.
3. Focus stats add up across devices. Each device writes only its own entry. Per device and day,
   the larger number wins, because a device's totals only grow, so a reinstall can't wipe history.
   The stats show the sum of all devices. For the goal, the newer change wins.
4. The merged list is saved locally and written back to the repo. If someone else wrote in between,
   the write is retried on top of their version.

**Today list:** unfinished tasks picked for today or earlier, plus tasks due today or overdue.
Tasks ticked today stay on it until midnight. It is sorted with unfinished tasks first, then by due day,
then by time.
