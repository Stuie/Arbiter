# 0101. Shared types: deviations from the plan sketches

- Status: Proposed
- Date: 2026-12-01
- Workstream: FND

## Context
Plan §2 sketches the shared types that six Phase 2 workstreams code against and cannot change. Building them exposed gaps where two workstreams would otherwise have to agree on something the sketch left open. Each gap was closed in the shared type, not left to the implementations.

## Decision
Names and semantics follow §2. Additions and changes:

**File placement**
- The §2.3 data classes live in `ingest/ManuscriptChapter.kt` (ChapterRef, ChapterKind, Section, AuthorNote, NoteKind, ManuscriptChapter) and `ingest/WatchTarget.kt`, not in `ManuscriptSource.kt`. These files are frozen like `ManuscriptSource.kt`.
- `TextSpan` is in `model/TextSpan.kt`, and the report types are in `model/ChapterVerificationReport.kt`.

**Model**
- `TextSpan` validates `0 <= start <= end` and adds `length`, `isEmpty()`, `contains(other: TextSpan)` and `substringOf(text)`.
- `Evidence` enforces `verified == (span != null)`. Build it with `Evidence.located(quote, span)` or `Evidence.unverified(quote)`.
- `VerificationResult.error(contract, message, durationMs)` builds an ERROR result with LOW confidence.
- `VerificationStatus.severity` (ERROR 4 … SATISFIED 0) and `isProblem` are on the enum.
- `VerificationSummary.fromResults(results)` and `problems` are added.
- `ContractPath` adds `segments`, `leaf` and `toString() = value`.
- `ContractCategory.fromKey` is exact-match and returns null for unknown keys.

**Ingest**
- `ChapterRef.id` must match `[\p{L}\p{N}][\p{L}\p{N}._-]*` and `order >= 1`. `ChapterRef.slugify(text)` produces valid ids, and `displayName` is computed. See decision 0103.
- `AuthorNote.position: Int?` is added: an offset into `text` where the note sat, for placeholders shown inline.
- `ManuscriptChapter.sourceDescription: String` is added and becomes the report's `source`. It defaults to the source file list.
- `ManuscriptChapter` also gains `notes`/`sourceFiles` defaults, `section(id)`, `wordCount`, `placeholderCount` and the `singleSection(...)` factory, plus constants `DEFAULT_SECTION_ID = "main"`, `PARAGRAPH_SEPARATOR = "\n\n"` and `SCENE_BREAK = "* * *"`. The constructor validates the invariants in decision 0103.
- `WatchTarget.matches(file)` defines glob semantics for every source and for the watcher. Globs are matched against the path relative to `directory`, with `/` separators on every OS. `WatchTarget.forFile(file)` and `escapeGlob` are added.

**Text**
- `NormalizedText` stores a source range per normalized char (`originalStarts`/`originalEnds`) instead of one index. Contractions (a whitespace run → one space) and expansions (`…` → `...`) then map back exactly.
- It adds `originalStart(i)`, `originalEnd(i)`, `length`, a `Builder` and `identity(text)`.
- `toOriginal(span)` maps a non-empty span to `[start of first char, end of last char)` in original coordinates.

**Contracts**
- `ContractWarning.render()` produces `file:line: severity: message`.
- `ContractSet` adds `hasErrors`, `isEmpty()`, `plus` and `EMPTY`.
- `ContractSource.affectedChapters(changedFile, chapters): Set<String>?` is added, with a default implementation. WCH needs to map a changed contracts file to chapters, just as `ManuscriptSource.affectedChapters` does for manuscript files.
- `ContractSources.create(config, projectDir, legacyFile, source: SourceConfig? = null)` gains `source`. In the `folder` layout from CLAUDE.md, each chapter folder holds its own `contracts.yaml`, and CON needs the source config to find them.

**LLM**
- `LlmOptions`: null means "do not send this parameter".
- `LlmResponse.FINISH_STOP = "stop"`.
- `LlmHealth.isReady` is added.
- New exception: `LlmOutputTruncatedException(message, partialText, outputTokens)`, a subclass of `LlmResponseException`. It lets VER retry with a larger output budget (decision 0104).

**Verifier**
- `VerificationStrategy` is `@Serializable` with YAML names `batched`/`single`, so the config can use it directly.
- `VerifyOptions` gains `reasoningOff: Boolean` (for `llm.reasoning: off`; null `reasoning` already means "by tier") and `llmOptions: LlmOptions` (config temperature, seed and context size reach every request).
- `maxBatchSize` must be at least 1.

**Project**
- `ProjectConfigParser.parse(text, file = "arbiter.yaml")` takes the file name for error messages.
- `ProjectConfig.toVerifyOptions()`, `FailOn.isTriggeredBy(status)` and `IngestPreset.resolveFor(source)` are added, along with the `resolvePath`/`resolveDir` helpers. See decision 0105.

**Fixtures**
- Besides `FakeLlmClient` and `TestChapters`, the fixtures include `TestContracts` and `TestReports`, so CLI, EVL and VER tests can build contracts and reports in one line.

## Alternatives considered
- Leaving the gaps to Phase 2: two workstreams would need the same answer, with no way to talk to each other.
- A single `toOriginalIndex: IntArray` as sketched: cannot map the end of a contracted run back correctly.

## Consequences
Phase 2 briefs quote this record. All additions are backwards compatible with the sketches except the `NormalizedText` constructor shape and the placement of the §2.3 data classes.
