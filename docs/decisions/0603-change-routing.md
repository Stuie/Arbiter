# 0603. Change routing: `AffectedChapters` and when it means "everything"

- Status: Proposed
- Date: 2026-12-01
- Workstream: WCH

## Context
Watch mode must turn a batch of changed files into the set of chapters to re-verify. Sources answer per file, with `null` meaning "cannot tell". A contract file change must re-verify the chapters it declares, and contract sources need the chapter list to resolve `chapter:` references by order or title.

## Decision
- `AffectedChapters` is a sealed type: `All` or `Only(ids)` (possibly empty, `AffectedChapters.NONE`). It has `plus` (union, `All` absorbs), `contains`, `isEmpty()`, `select(chapters)` (affected chapters in reading order, dropping ids that no longer exist) and `of(nullableSet)`.
- `ChangeRouter(manuscript, contractSources)`:
  - Every path is offered to `ManuscriptSource.affectedChapters`.
  - It is offered to a contract source's `affectedChapters(path, chapters)` only if one of that source's `watchTargets()` matches it, as plan §4 WCH describes.
  - Answers are unioned, and any `null` makes the result `All`.
  - `ManuscriptSource.chapters()` is called at most once per batch, and only when a contract source needs it. `route(changes, chapters)` takes an explicit list instead.
- **`All`** is returned when:
  - the batch has a rescan (overflow, invalid directory, or the initial batch);
  - any source answers `null`;
  - a source throws an `ArbiterException` or an I/O exception while answering, for example `chapters()` failing on a half-written `book.json`.

  Re-verifying everything then surfaces the real error through the normal verification path instead of losing the change.
- `Flow<FileChanges>.routeWith(router, ioDispatcher)` routes each batch on the IO dispatcher and drops batches that affect no chapter.
- `router.watchTargets()` is the de-duplicated union of all sources' targets, ready to pass to a watcher.

## Alternatives considered
- Representing "everything" as `null` or as the full id set: `null` is easy to mishandle, and the full set goes stale when chapters are added.
- Asking every contract source about every path: forces a chapter listing for every manuscript edit.
- Propagating source exceptions from the router: one malformed save would end watch mode.

## Consequences
The router is only as precise as the sources' `affectedChapters`. The default `ContractSource.affectedChapters` answers `null` for any covered file, which re-verifies every chapter on any contract edit until CON overrides it. Chapter selection (`arbiter watch CH...`) is applied by the caller on top of `select`.
