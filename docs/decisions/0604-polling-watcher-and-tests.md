# 0604. Polling watcher semantics and a deterministic test strategy

- Status: Proposed
- Date: 2026-12-01
- Workstream: WCH

## Context
Native file notification is unreliable on network drives and some virtual file systems, and real-time watcher tests are a classic source of flakiness, especially on Windows. Plan §4 WCH asks for a polling implementation "for network drives and deterministic tests" and a suite that is not flaky on Windows.

## Decision
- **Snapshots.** `PollingFileWatcher` records each matched file's size and modification time, then compares snapshots every `interval` (default 1 s) to find created, modified and deleted files. These go through the same accumulator and debounce loop as the native watcher.
  - The walk and the pruning rule are shared with the native watcher (`ResolvedTarget`).
  - A file rewritten within the timestamp resolution with the same size is not seen. This is documented and acceptable for prose files.
- **Missing versus unreadable.** A target directory that does not exist is empty, so its files are reported deleted. One that exists but cannot be read (permissions, a disconnected network drive) keeps its previous snapshot, so a transient outage does not look like every file being deleted and re-created.
- **Virtual-time tests.** Both watchers take an `ioDispatcher`. With a `StandardTestDispatcher` on the test scheduler, polling, I/O and debouncing all run on virtual time over real temporary files, so the coalescing tests are exact and instantaneous.
- **Scripted native tests.** The native watcher's event handling sits behind an internal `WatchBackend` interface. A scripted fake drives the full flow with arbitrary events, including `OVERFLOW`, which cannot be provoked reliably on a real system.
- **Real-time native tests.** Tests against the real `WatchService`, in both tree and per-directory mode, wait for a condition with a 30 s timeout rather than sleeping a fixed time. They assert only what cannot race. Each test cancels its collector, which closes the service before `@TempDir` cleanup.

## Alternatives considered
- Hashing file contents in the polling watcher: exact, but reads every file on every poll.
- Only real-time tests with sleeps: slow and flaky under load.
- Mocking the file system (for example with Jimfs): a new dependency (build files are frozen), and its `WatchService` does not behave like Windows'.

## Consequences
The watch suite is 76 tests and runs in about 4.5 s. During development it passed 20 consecutive reruns, and 5 more with all 32 cores saturated, with no failures. INT or CLI can offer `--poll` (or a config switch) to choose `PollingFileWatcher` on network drives.
