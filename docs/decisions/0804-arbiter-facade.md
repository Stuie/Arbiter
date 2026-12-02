# 0804. The Arbiter facade: opening a project, lazy model client, run semantics

- Status: Proposed
- Date: 2026-12-01
- Workstream: INT

## Context
F13 and F32 ask for a single facade that the CLI and a future GUI share, so that every configuration value reaches its component and no front end duplicates the verification loop. Several behaviours were left open by the plan:
- when the model client is created;
- what a run does with contract errors and lint;
- when stale cache files are removed;
- how concurrent runs interact;
- how chapter selectors resolve.

## Decision
- **Opening.** `Arbiter.open(project, defaultOptions = project.config.toVerifyOptions(), llmFactory = LlmClients::create)` builds the following from the project, and does no I/O:
  - `ManuscriptSources.create(source, ingest, dir)`;
  - `ContractSources.create(contracts, dir, legacyFile, source)`, which handles outline cards;
  - a `JsonDirectoryCacheStore` in `project.cacheDir`.

  `toVerifyOptions()` carries the strategy, `max_batch`, cache on/off, reasoning and the request options (temperature, seed, context window). The LLM config (backend, model, URL, key variable, timeout) goes to `llmFactory`.
- **Lazy client.** The client and its `DefaultChapterVerifier` are created on first use, and a failed creation is not cached. `chapters`, `load`, `contracts`, `lint` and most of `doctor` work without a model. `verify` and `watch` create the client before emitting anything, so configuration and API-key errors are thrown, not emitted.
- **`verify(chapterIds?, options, allowContractErrors = false)`.**
  - Ids are exact; an unknown id is a `ConfigException` thrown before any event.
  - Chapters run one after another in reading order.
  - A chapter that cannot be loaded, or whose contracts cannot be read, gets a single `Failed` with no partial report.
  - A chapter whose contract set has ERROR warnings also gets a single `Failed`, carrying a `ConfigException` that lists them, unless `allowContractErrors` is set.
  - INFO lint is left out of the set the verifier sees; `contracts()` and `lint()` still show it.
  - A backend-unavailable failure (connection, auth, model not found) stops the run; other failures end only their chapter.
- **Pruning.** Cached results of chapters that no longer exist are deleted only:
  - when every chapter is verified (or at watch start);
  - with the cache in use;
  - when the source lists at least one chapter.

  A failure to delete becomes a `Warning` event.
- **Concurrency.** One facade never verifies the same chapter in two runs at once. A per-chapter `Mutex` makes the second run wait, so cache writes for a chapter never interleave.
- **Selectors.** `ChapterSelectors.resolve` tries the following in order; the first rule that matches decides, and several matches are an ambiguity error:
  1. exact id;
  2. id ignoring case;
  3. an all-digit order number;
  4. title or display name, ignoring case.

  `selectChapters` exposes it to front ends, and the eval case selector delegates to it.
- **`close()`** closes the client if one was created. Verifying afterwards throws `IllegalStateException`.

## Alternatives considered
- **Create the client in `open`.** A missing API key would break `arbiter chapters` and `arbiter contracts`, and `doctor` could not report it as a check.
- **Emit setup errors as `Failed` events.** Front ends would have to tell a whole-run failure from a chapter failure by inspecting the error.
- **Verify chapters with contract errors anyway.** Malformed files would silently drop contracts from the report.
- **Prune on every run.** A run over a single chapter would delete the cache of every other chapter.

## Consequences
- Front ends handle three kinds of error: a thrown setup error (`ConfigException`, `LlmAuthException`, `SourceException`), per-chapter `Failed` events, and the backend-unavailable stop. Exit codes map onto these (decision 0009).
- `Arbiter.legacy` remains only for the current app code (decision 0800).
