# 0503. Cache v2: file format, saving, pruning and policy details

- Status: Proposed
- Date: 2026-12-01
- Workstream: VER

## Context
Decision 0008 and plan §4 VER item 4 fix the cache's location, keys and reuse policy. This record covers the details needed to implement them safely on Windows and for a future GUI: file naming, atomicity, when to save and prune, and the edge cases of the policy.

## Decision
- **Store API:** `CacheStore` has suspend `load(chapterId)`, `save(ChapterCache)` and `retainChapters(ids)`.
  - `JsonDirectoryCacheStore(dir)` keeps one pretty-printed UTF-8 JSON file per chapter: `{schemaVersion: 2, chapterId, entries: {path: entry}}`.
  - `InMemoryCacheStore` is for tests and GUI sessions.
  - A store that never saves never creates its directory.
- **File names:** a lower-case id that is not a Windows device name is used as is (`ch-1.json`). Any other id is lower-cased and suffixed with `~` and 8 hex digits of its SHA-256, so ids differing only in case keep separate files on Windows. `~` cannot occur in an id. Ids over 100 characters are shortened the same way.
- **Atomic writes:**
  - The JSON goes to a temp file in the same directory, is flushed with `force(true)`, then moved over the target with `ATOMIC_MOVE`. If that is unsupported, a plain replace is used.
  - Access-denied on Windows (a scanner or reader holding the file) is retried 5 times with a short backoff.
  - Saves through one store are serialized by a mutex.
- **Forgiving reads:** a corrupt or non-UTF-8 file, another schema version, or a file whose `chapterId` differs is ignored with an author-facing warning (a `Warning` event) and replaced by the next save. `arbiter-cache.yaml` is never opened.
- **Entry:** the fingerprint is `contract` (SHA-256 of category key, scope and description; path and origin excluded), `llm` (`backend/model`, readable) and `prompt`. Each entry also holds `textHash`, status, confidence, the quotes with their `verified` flags (no spans), note and `verifiedAt`. Sampling options and reasoning effort are **not** in the fingerprint, as the plan lists only contract, LLM and prompt; `--no-cache` forces fresh verdicts.
- **Text hash:** SHA-256 of the normalizer's class name plus the normalized scoped text (chapter, or section for section-scoped contracts), per decision 0007. Typography-, case- and whitespace-only edits keep verdicts. Changing normalizer implementations cannot produce a false "unchanged".
- **Policy** (`CachePolicy.decide`, pure):
  1. Any fingerprint mismatch is a miss.
  2. An equal text hash is a hit.
  3. Otherwise it is a hit only for a SATISFIED must_establish or must_occur with **at least one** quote, every quote verified when produced, and every quote still locating in the new scoped text.
  4. Everything else is a miss. A stored ERROR (never written, but possible by hand) is a miss.
  - Hits always re-locate their quotes in the current text, because an equal normalized hash does not mean equal offsets.
  - A reused entry keeps its original `textHash`, so it always describes the text the verdict was made on.
- **Saving (F07):**
  - After every fresh result the entry is written, or removed for an ERROR result or a missing section, and the file is saved **before** the result is emitted. A collector that stops on that event, a cancellation, a backend failure or a crash therefore never loses completed work.
  - If a save fails, the run continues, emits one warning, and makes no further save attempts.
  - `useCache = false` neither reads nor writes.
- **Pruning:**
  - On load, entries whose path is not in the contract set are dropped and the file is saved, unless the set has an ERROR warning. A broken contract file must not wipe its contracts' entries.
  - An empty contract set touches neither the model nor the cache.
  - Paths that occur more than once in a set are never cached.
  - `retainChapters(ids)` deletes the files of chapters that no longer exist; INT calls it, since a verifier only sees one chapter. It deletes only files that parse as Arbiter cache files, plus temp files over an hour old.

## Alternatives considered
- One cache file per project: every save would rewrite every chapter, and concurrent chapter runs would contend.
- Updating `textHash` on reuse after an edit: saves one relocation per run but loses track of what text the verdict was made on.
- Including reasoning effort or temperature in the fingerprint: safer, but not in the plan's key; easy to add later with a prompt-version-style bump.

## Consequences
Reuse is conservative and survives interruptions. An edit anywhere in a chapter re-verifies its chapter-scoped craft, must_not, state_after and outline contracts, as intended (F03). INT must call `retainChapters` when it knows the full chapter list, and must pass ING's normalizer and locator to `DefaultChapterVerifier`.
