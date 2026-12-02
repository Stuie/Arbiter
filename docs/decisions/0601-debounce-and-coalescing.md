# 0601. Debouncing and coalescing rules

- Status: Proposed
- Date: 2026-12-01
- Workstream: WCH

## Context
A single save produces a burst of events: editors write a temporary file and rename it over the original, Neo writes `book.json`, `book.json.bak`, the chapter HTML and a snapshot folder. Each burst should trigger one re-verification of the right chapters, and a temporary file should not trigger anything.

## Decision
- **Filter first.** Events are matched against the targets (`WatchTarget.matches`) before debouncing, so unmatched or excluded files (backups, snapshots, editor swap files) neither appear in a batch nor delay one.
- **Trailing debounce.** A batch is emitted once no relevant event has arrived for `debounce` (default 1500 ms), or after `maxWait` since the first event of the burst (default infinite).
- **Per-path coalescing.** Each path appears once per batch, however many events it had.
- **Transient files are dropped.** A path whose first event in the batch was a creation and whose last was a deletion did not exist before or after the burst, so it is omitted. A delete followed by a create (a non-atomic save) and a create followed by a modify are both kept.
- **Directories are expanded to files.** A directory that is created or moved in is walked and its matched files reported. One that is deleted or moved away is reported as the matched files that were inside it (the native watcher keeps an index of matched files for this). Directory paths themselves are never reported.
- The debounce loop keeps data in a thread-safe accumulator and uses a conflated channel only as a wake-up signal, so a lost signal at a timeout boundary cannot lose a change. Timing uses coroutine delays only, so it runs on virtual time in tests.

## Alternatives considered
- Leading-edge or fixed-window batching: re-verifies in the middle of a save.
- `Flow.debounce`: drops intermediate values instead of merging them, has no `maxWait`, and is a preview API.
- Checking whether a path exists at flush time instead of the first/last-event rule: extra I/O, and it would mis-report a file deleted and re-created as unchanged.

## Consequences
With the default 1.5 s debounce, a continuous autosave every second is reported only when typing pauses. If that proves too long-lived, set `maxWait` (the CLI's `--debounce` maps to `debounce`). The index costs memory proportional to the number of matched files, which is small for a manuscript.
