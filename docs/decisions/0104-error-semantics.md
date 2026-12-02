# 0104. Error semantics across sources, contracts, LLM and verifier

- Status: Proposed
- Date: 2026-12-01
- Workstream: FND

## Context
Plan §2 lists the exceptions but not who throws what or how failures surface. The CLI exit codes (decision 0009) and watch mode, which must survive a bad save, depend on this.

## Decision
- **Hierarchy:** every Arbiter failure is a subclass of the sealed `ArbiterException`. `LlmOutputTruncatedException` (with `partialText` and `outputTokens`) is new and extends the open `LlmResponseException`.
- **Backend unavailable:** `ArbiterException.isBackendUnavailable` is true for `LlmConnectionException`, `LlmAuthException` and `ModelNotFoundException`. These end a verification run with `VerificationEvent.Failed`, which carries a partial report if any results exist. They map to exit code 3.
- **Per-request problems:** these become an ERROR result for the affected contracts, and the run continues. They are an unusable reply, a truncated reply after VER's retry, `ContextWindowExceededException`, a section-scoped contract naming a missing section, or any other `ArbiterException`.
- **Input problems** (`ConfigException`, `SourceException`, `FileReadException`, `ContractParseException`) map to exit code 2.
- **Contract sources never throw for file problems.** Unreadable, non-UTF-8 or malformed contract files become `ContractWarning`s with `Severity.ERROR`, and the CLI decides whether to stop. Configuration problems found when the source is created are `ConfigException`s from `ContractSources.create`.
- **Manuscript sources throw.** `chapters()` and `load()` throw `SourceException` or `FileReadException`; watch mode catches them and waits for the next change.
- **Files are read as strict UTF-8** (`Files.readString`). Malformed bytes are an error, not silently replaced with U+FFFD.
- **LLM clients** rethrow `CancellationException`, never wrap an `ArbiterException` again, and wrap transport failures in `LlmConnectionException`. `health()` never throws for backend problems; it reports them in `LlmHealth`.
- **Verifier event contract** (KDoc on `ChapterVerifier.verify`):
  - the flow is cold;
  - exactly one `Started`, then exactly one terminal `Completed` or `Failed`;
  - one `ContractVerified` per contract in a completed run, with `index` counting 1..total;
  - an empty contract set completes with no LLM calls;
  - report warnings are the chapter's, then the contract set's (rendered), then the run's;
  - cancellation emits no terminal event;
  - non-Arbiter exceptions are bugs and propagate.
- Core never prints. Messages are written for the author and never include API key values.

## Alternatives considered
- Throwing from contract sources: one bad file in a `contracts/` directory would block every chapter.
- Failing the whole run on any LLM error: one odd reply would waste a long batch.

## Consequences
CLI and GUI handle three outcomes: a report with ERROR results, `Failed`, or an input exception. Tests use `FakeLlmClient.enqueueError(...)` to cover each path.
