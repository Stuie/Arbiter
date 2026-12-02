# 0805. Watch mode: runs, routing and events

- Status: Proposed
- Date: 2026-12-01
- Workstream: INT

## Context
F29 needs a watch that re-verifies what an edit affects. WCH provides `FileWatcher` (debounced batches, with an optional initial rescan) and `ChangeRouter` (files to affected chapters). The facade must combine them with verification and give front ends events they can render without tracking state themselves.

## Decision
- **The flow.** `Arbiter.watch(chapterIds?, options, settings)` returns a cold `Flow<WatchEvent>`. It first validates the selection and creates the client, so setup errors are thrown as in `verify`. It then emits `Watching(targets, polling)`, prunes the cache (decision 0804) and starts the watcher with `initialRescan = true`.
- **Runs.** The first run therefore verifies every selected chapter, and it starts only after the watcher is registered, so no edit is missed. Each routed batch is one run:
  - `RunStarted(run, chapters, changedFiles, rescan)`;
  - one `Verification(run, event)` for each verifier event;
  - `RunFinished(run, reports, failures, skipped, changes)`.

  A batch that affects no selected chapter starts no run.
- **What a run verifies.** Run numbers count up from 1. Chapters are verified exactly as by `verify` with `allowContractErrors = false`. A backend-unavailable failure ends the run; the rest of its chapters are listed in `skipped`, and the watch goes on.
- **Status changes.** `changes` lists each `StatusChange(chapter, path, before, after)` against the last completed report of that chapter in this watch. `before` is null for a first verdict and `after` is null for a removed contract. Unchanged verdicts are not listed.
- **Problems.** When the chapter list cannot be read (for example while Neo is saving `book.json`), the watch emits `Problem(error)` and keeps watching.
- **Nothing to watch.** When the sources have no watch targets (an in-memory source), there is one run and then `Stopped(reason)`.
- **Settings.** `WatchSettings(debounce, polling, pollInterval, watcher)`: `watcher` is a factory seam for tests and embedders.
- **Cancellation.** Cancelling the collection closes the watcher and stops the run in progress. Results verified so far stay in the cache.

## Alternatives considered
- **Return only `VerificationEvent`s.** Front ends could not tell runs apart or show "what changed since last time" without duplicating the bookkeeping.
- **Verify every chapter on every change.** That is slow on a novel and wasteful with a local model.
- **End the watch on a backend failure.** Writers often start Ollama after the watch; the next edit should simply work.

## Consequences
- The CLI's `watch` prints `RunFinished.changes` as the headline of each run.
- The tests drive watch with a scripted watcher, and also once each with the real polling and native watchers.
