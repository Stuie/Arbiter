# 0600. Watcher API: `FileWatcher` emits `FileChanges` with an explicit rescan signal

- Status: Proposed
- Date: 2026-12-01
- Workstream: WCH

## Context
Plan §4 WCH sketches `FileWatcher(targets, debounce)` with `changes(): Flow<Set<Path>>`, a polling variant "with the same API", and "on overflow, emits a whole-target rescan signal". A bare `Set<Path>` has no room for that signal. Watch mode also needs a way to start without missing a change made between "verify everything" and "start watching".

## Decision
- `watch/FileWatcher` is an **interface** (`targets`, `changes(initialRescan = false): Flow<FileChanges>`). The top-level factory `FileWatcher(targets, debounce = 1500 ms)` returns a `NativeFileWatcher`, so the plan's call shape works unchanged. `PollingFileWatcher` implements the same interface.
- `FileChanges(paths: Set<Path>, rescan: Set<WatchTarget>)`:
  - `paths` are absolute, normalized files matched by a target (never directories), created, modified or deleted. The change kind is not exposed; callers re-read.
  - `rescan` lists targets the watcher lost track of: anything under them may have changed. It is set after an event-queue overflow, when a watched target directory becomes invalid, and in the initial batch.
- `changes(initialRescan = true)` emits `FileChanges.rescanOf(targets)` first, **after** registration (or the polling baseline) is complete. Routed through `ChangeRouter` it becomes `AffectedChapters.All`, which is the initial verification run, with no gap in which a change can be missed.
- The flow is cold (each collection is its own watch), never completes normally, never emits an empty batch, and has **no buffer** (`buffer(RENDEZVOUS)`): while the collector is busy re-verifying, changes keep accumulating and arrive merged in the next batch instead of as a queue of stale batches.
- Constructors take `debounce`, an optional `maxWait` (default infinite: a burst is held back until it ends) and an `ioDispatcher` (default `Dispatchers.IO`). The polling watcher also takes `interval` (default 1 s).

## Alternatives considered
- `Flow<Set<Path>>` with the target directory as a sentinel path for "rescan": implicit, and `WatchTarget.matches` rejects the directory itself, so consumers would mishandle it.
- A sealed event type (`Ready`, `Changed`, `Overflow`): more ceremony for every consumer, and the router would treat `Ready` and `Overflow` identically anyway.
- An `onReady` callback instead of `initialRescan`: easy to misuse from a flow pipeline.
- A buffered output: a slow collector would see a backlog of small batches, each triggering its own re-verify.

## Consequences
INT's watch loop is `FileWatcher(router.watchTargets()).changes(initialRescan = true).routeWith(router).collect { ... }`. A watcher with no targets emits nothing at all, not even the initial batch, so INT should run once and not enter watch mode when there is nothing to watch. The plan's `Set<Path>` signature is a deviation the integrator should know about.
