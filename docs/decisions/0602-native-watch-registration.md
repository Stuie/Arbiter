# 0602. Native watcher: registration strategy and failure handling

- Status: Proposed
- Date: 2026-12-01
- Workstream: WCH

## Context
`java.nio.file.WatchService` watches one directory per registration. Recursive watching is up to the caller, and new directories are a race: files can be written before the new directory is registered. Neo libraries also contain a `snapshots` folder that grows by one subdirectory per save, and on Windows every registered directory holds an open handle. Arbiter must never get in Neo's way (F28).

## Decision
- **Windows:** a recursive target is registered once, with `com.sun.nio.file.ExtendedWatchEventModifier.FILE_TREE`. That is one handle per target, and new subdirectories are covered automatically. The modifier is looked up reflectively, so a runtime without it falls back to per-directory mode.
- **Elsewhere (per-directory mode):** every covered directory is registered. When a directory creation event arrives, the new directory is registered first and then walked, so files written before the registration took effect are reported too.
- **Pruning:** an exclude glob that ends in a slash and a double star (for example the `snapshots` folder followed by that suffix) whose prefix matches a directory's relative path rules out every file below it. Such directories are not walked or registered. Other globs never prune, which keeps this exact.
- **Missing target directory:** it is retried every 2 s. When it appears, its files are reported as created.
- **Target directory becomes invalid** (deleted, moved, or the drive disconnects): its targets get a rescan, and it is retried as if missing.
- **Overflow:** the targets related to the overflowing key get a rescan, and their registrations and file index are rebuilt by walking.
- **Registration failure:** an existing directory that cannot be registered fails the flow with `SourceException`, naming the directory and suggesting polling. One exception is a subdirectory that vanished or is access-denied, which is skipped. Missing changes silently (for example at the Linux inotify watch limit) would be worse than failing.
- **Links:** a target directory that is itself a symbolic link is followed, and paths are reported under the link. Links inside the tree are not followed, to avoid cycles.
- **Cancellation:** the event loop runs in `runInterruptible` on the IO dispatcher. The `WatchService` is closed in a `finally`, which also wakes a blocked `poll`, before the flow completes.

## Alternatives considered
- Per-directory registration on Windows too: one open handle per subdirectory, including every Neo snapshot, which is more resources and more chance of interfering with deletes.
- A third-party watcher library (directory-watcher, JNA): a new dependency, and build files are frozen in Phase 2.
- Treating any registration failure as "missing" and retrying: hides real problems such as watch limits.

## Consequences
Windows (the primary platform) and per-directory mode are both exercised against the real `WatchService` in tests. Per-directory mode is forced on Windows with an internal flag. macOS was not tested; its JDK `WatchService` polls internally, so `PollingFileWatcher` is an equally good choice there.
