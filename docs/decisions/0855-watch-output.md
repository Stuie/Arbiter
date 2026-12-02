# 0855. What `arbiter watch` prints, and how it stops

- Status: Proposed
- Date: 2026-12-01
- Workstream: CLI
- Note: The watch output was revised by [0914](0914-quieter-coloured-output.md); JSON Lines and stopping stand.

## Context
Plan §5 asks for "a compact delta per run: what changed status since the last run, plus the summary" (finding F29). The facade emits `WatchEvent`s (decision 0805). The CLI decides how they look, and how Ctrl+C ends the loop cleanly.

## Decision
- **stderr:**
  - before the first run: "Watching N folders for changes. Press Ctrl+C to stop.";
  - each run's start: `[HH:mm:ss] Run n: <files> changed; re-checking <chapters>`;
  - the usual progress lines;
  - problems (the watch continues);
  - "Stopped watching." on exit.
- **stdout, text:**
  - **Run 1** prints the full report of every chapter, as `verify` does.
  - **Later runs** print a delta per chapter: `[time] Run n`, the chapter, one line per status change (`must_occur[0]: not found -> satisfied`, `new`, `removed`), or "No status changes.", then the placeholder reminder and the `Summary:` line.
  - Chapters that could not be checked show `NOT VERIFIED: <reason>`. Skipped chapters (contract errors) are listed.
- **stdout, `--format json`:** JSON Lines, one compact object per run, with these fields:
  - `schemaVersion`, `run`, `time`, `changedFiles` and `rescan`;
  - `reports` (full reports, as in `verify`);
  - `failures`, `partialReports` and `skipped`;
  - `changes` (`chapter`, `path`, `before` and `after`).
- **Options:** `--debounce MS` (default 1500, at least 0), and `--poll` for network drives where change notifications are unreliable.
- **Stopping:** the watch runs as a coroutine job. On Ctrl+C a JVM shutdown hook cancels it and waits, at most 5 seconds, until the command has printed "Stopped watching." and closed the project (and with it the file watcher). The cache is saved after every result, so nothing finished is lost. The process then ends with the JVM's interrupt status, 130. The hook is removed when the watch ends any other way, as in tests, and the command then exits 0.

## Alternatives considered
- **Reprint full reports on every save.** They would scroll the change off screen.
- **One JSON array for the whole session.** It would only be valid after Ctrl+C. JSON Lines can be read while the watch runs.

## Consequences
- A tool can follow the JSON Lines stream.
- A run whose model call is in flight when Ctrl+C arrives is cancelled, and its partial results are not printed.
