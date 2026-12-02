# Phase 1 → Phase 2 handoff (from the Foundation workstream)

This is the Foundation agent's report on the shared types **as actually built** (commits `d00e3e0`..`1b3b625`).
Where it differs from the sketches in `IMPROVEMENT_PLAN.md` §2, **this document wins**. The frozen-file list here supersedes plan §2.9.

Verified by the orchestrator: a `./gradlew build --rerun-tasks` passes 184 core tests (1 live test skipped) and 23 app tests.

## Shared types, frozen files, and how to use the fixtures

PACKAGE ROOT: ie.stu.arbiter. FROZEN in Phase 2 (plan §2.9 plus actual file placement):
- every build file, gradle/libs.versions.toml, buildSrc/**;
- model/** (Contract.kt, TextSpan.kt, VerificationResult.kt, ChapterVerificationReport.kt);
- ArbiterExceptions.kt;
- text/TextNormalizer.kt (interfaces + NormalizedText);
- ingest/ManuscriptSource.kt, ingest/ManuscriptChapter.kt and ingest/WatchTarget.kt — the §2.3 data classes live in the latter two, NOT in ManuscriptSource.kt;
- contracts/ContractSource.kt (ContractWarning, Severity, ContractSet, ContractSource);
- llm/LlmClient.kt;
- verifier/ChapterVerifier.kt (VerificationStrategy, VerifyOptions, ChapterVerifier) and verifier/VerificationEvent.kt;
- project/**;
- arbiter-core/src/testFixtures/**;
- docs/decisions/README.md.
Stand-in bodies you replace are NOT frozen: ManuscriptSources.kt, ContractSources.kt, LlmClients.kt, all stand-in classes, and Arbiter.kt (INT).

DEVIATIONS FROM §2 SKETCHES (decision 0101):

(1) Model
- TextSpan(start, end) requires 0<=start<=end. Adds `length`, `isEmpty()`, `operator contains(other: TextSpan)`, `substringOf(text)`, and `toString()` = "[s, e)".
- Evidence has the init invariant `verified == (span != null)`. Build it with `Evidence.located(quote, span)` or `Evidence.unverified(quote)`.
- `VerificationResult.error(contract, message, durationMs: Long? = null)` returns status ERROR, confidence LOW, error=message, no evidence.
- VerificationStatus has `severity` (ERROR 4, VIOLATED 3, NOT_FOUND 2, PARTIAL 1, SATISFIED 0) and `isProblem` (!= SATISFIED).
- VerificationSummary has `fromResults(results)` and `problems` (= total - satisfied).
- ContractPath is `@JvmInline @Serializable value class` with `segments` (split on '.'), `leaf` and `toString()` = value.
- `ContractCategory.fromKey` is exact and returns null for unknown keys.
- ContractScope serializes with a "type" discriminator: "chapter" or "section".
- RunStats promptTokens/outputTokens are `Long?`; LlmResponse tokens are `Int?`.

(2) Ingest
- ChapterRef(id, title: String?, order: Int, kind=CHAPTER):
  - `init` requires id to match `ChapterRef.ID_PATTERN = [\p{L}\p{N}][\p{L}\p{N}._-]*` and order >= 1;
  - `displayName` = title, else "Prologue"/"Epilogue"/"Chapter $order" (OTHER → id);
  - `ChapterRef.slugify(text, fallback="chapter")` lowercases, turns non-letter/digit runs into '-' and trims '-'. De-duplicating is the caller's job.
- AuthorNote gains `position: Int? = null`, an offset into text where the note sat.
- ManuscriptChapter(ref, text, sections, notes=[], sourceFiles=[], warnings=[], sourceDescription = sourceFiles.joinToString(", ")). Constructor checks (else IllegalArgumentException):
  - sections non-empty, ids unique;
  - first span starts at 0, last ends at text.length;
  - ordered and non-overlapping, gaps whitespace-only;
  - note.sectionId exists; note.position in 0..text.length.
- ManuscriptChapter helpers:
  - `section(id): Section?`;
  - `sectionText(id)`, which throws NoSuchElementException;
  - `wordCount`, `placeholderCount`;
  - constants DEFAULT_SECTION_ID="main", PARAGRAPH_SEPARATOR="\n\n", SCENE_BREAK="* * *";
  - factory `ManuscriptChapter.singleSection(ref, text, notes, sourceFiles, warnings, sourceDescription)`.
- The report's `source` = `chapter.sourceDescription`, so set it to a human-readable string such as "neo: Book (path)".
- WatchTarget(directory, recursive, include=["**"], exclude=[]):
  - `matches(file)` matches include/exclude globs (java PathMatcher "glob:") against the path RELATIVE to directory, with '/' separators on every OS;
  - returns false for the directory itself, and for files in subdirectories when recursive=false;
  - `WatchTarget.forFile(file)` watches the parent, non-recursive, with include = the escaped file name;
  - `WatchTarget.escapeGlob(literal)`.
  - KOTLIN GOTCHA: never write a slash followed by an asterisk inside a KDoc or block comment (e.g. a `**/x` glob). Kotlin nests block comments, so the file will not compile ("Unclosed comment").

(3) Text
- NormalizedText(original, normalized, originalStarts: IntArray, originalEnds: IntArray). This replaces the sketch's single toOriginalIndex.
  - Each normalized char i maps to the original range [originalStart(i), originalEnd(i)).
  - A contraction maps one output char to the whole run; an expansion maps every output char to the same input char; dropped chars are covered by no index.
  - Both arrays must be non-decreasing, and ranges lie within original.
- `toOriginal(span)`: a non-empty span → [start(span.start), end(span.end-1)); an empty span → a zero-length position.
- Build with `NormalizedText.Builder(original)`:
  - `append(text|char, originalStart, originalEnd)`;
  - `appendOriginal(os, oe)` copies original chars 1:1;
  - `extendLast(originalEnd)`, `dropLast()`, `length`, `lastChar`, `build()`.
- `NormalizedText.identity(text)`.
- The QuoteLocator contract returns spans in ORIGINAL text coordinates.

(4) Contracts
- `ContractWarning(message, severity, file=null, line=null).render()` gives "file:line: severity: message", "file: severity: message" or "severity: message", with severity lowercased.
- ContractSet(contracts, warnings, sources) adds `hasErrors`, `isEmpty()`, `operator plus` and `ContractSet.EMPTY`. KDoc says paths are unique within a set, but this is NOT enforced.
- NEW: `ContractSource.affectedChapters(changedFile: Path, chapters: List<ChapterRef>): Set<String>?`. The default is null (= all) if any watchTarget matches, else emptySet().
- NEW parameter: `ContractSources.create(config: ContractsConfig, projectDir: Path, legacyFile: Path? = null, source: SourceConfig? = null)`. With a folder source, each chapter folder may hold contracts.yaml/.yml/.md.
- ERROR POLICY: contract sources never throw for file problems (unreadable, non-UTF-8, malformed). Return a set with a Severity.ERROR warning instead. Only `create()` throws ConfigException.

(5) LLM
- LlmOptions(temperature: Double?=0.0, seed: Int?=42, maxOutputTokens: Int?=null, contextTokens: Int?=null, reasoning: ReasoningEffort?=null). Null = do not send.
- `LlmResponse.FINISH_STOP = "stop"`; `LlmHealth.isReady` = reachable && modelAvailable.
- NEW exception `LlmOutputTruncatedException(message, partialText: String?, outputTokens: Int?, cause)` extends the now-open `LlmResponseException`. Throw it when the backend stops for length.
- Clients:
  - rethrow CancellationException;
  - never re-wrap an ArbiterException;
  - wrap transport errors in LlmConnectionException;
  - `health()` never throws for backend problems.
- Existing OllamaClient mapping: 404 → ModelNotFoundException(model, backend="ollama"); >=500 → LlmConnectionException; other non-2xx → LlmResponseException.

(6) Verifier
- VerificationStrategy is @Serializable, with YAML names "batched"/"single".
- VerifyOptions(strategy=BATCHED, maxBatchSize=12 (require >=1), useCache=true, reasoning: ReasoningEffort?=null (= by category tier), reasoningOff=false, llmOptions=LlmOptions()).
  - reasoningOff=true → requests carry reasoning=null, overriding `reasoning`.
  - llmOptions is the base for every request: the verifier copies it, sets reasoning, and picks maxOutputTokens when null.
- Event contract (KDoc on ChapterVerifier.verify):
  - the flow is cold; exactly one Started first, then exactly one terminal Completed or Failed;
  - one ContractVerified per contract in a completed run, with index counting 1..total in emission order;
  - BatchStarted comes before each LLM call; cache hits may be emitted before any call;
  - per-contract failures (any non-backend ArbiterException, a missing section) become ERROR results and the run continues;
  - backend-unavailable → Failed(error, partialReport or null if no results), and nothing after it;
  - an empty contract set → Started then Completed with no LLM calls;
  - report.warnings = chapter.warnings + contracts.warnings.map{render()} + Warning event messages;
  - report.source = chapter.sourceDescription; report.contractSources = contracts.sources;
  - cancellation emits no terminal event; non-Arbiter exceptions propagate.

(7) Exceptions (sealed ArbiterException)
- Types:
  - LlmConnectionException(message, cause);
  - open LlmResponseException;
  - LlmOutputTruncatedException;
  - ModelNotFoundException(model, backend, message?, cause?);
  - LlmAuthException;
  - ContextWindowExceededException(requiredTokens, availableTokens, message?, cause?);
  - ContractParseException(message, cause, file?, line?);
  - FileReadException(path, cause);
  - ConfigException(message, file?=null, line?=null, cause?);
  - SourceException(message, cause).
- `ArbiterException.isBackendUnavailable` is true for Connection, Auth and ModelNotFound (exit 3). Input errors exit 2.
- Manuscript sources throw SourceException/FileReadException.
- Read files as strict UTF-8 with `java.nio.file.Files.readString`. Kotlin's `Path.readText()` silently replaces bad bytes.
- Core must never print. Ktor's SLF4J output is silenced by slf4j-nop in app only.

(8) Project config
- `ProjectConfigParser.parse(text: String, file: String = "arbiter.yaml"): ProjectConfig` is pure.
- Strict keys: an unknown key → ConfigException with line and valid keys. A key that looks like an API key (api_key/apikey/api_token/key/token/secret) gets an api_key_env hint, and its value is never echoed.
- `source` is required; everything else has defaults. LlmConfig.model and baseUrl default to null; LlmClients applies `LlmConfig.DEFAULT_OLLAMA_MODEL` = "gpt-oss:20b" and `DEFAULT_OLLAMA_BASE_URL` = "http://127.0.0.1:11434".
- Validation collects all problems, sorted by line; ConfigException.line is the earliest.
- IngestRule is sealed and @Serializable, polymorphic on "type":
  - DropElements(selector) "drop-elements", isElementRule=true;
  - DropBlocksMatching(pattern) "drop-blocks-matching", containsMatchIn semantics;
  - DropBetween(start, end) "drop-between", literal markers; an unmatched start removes nothing and should warn;
  - Replace(pattern, replacement="") "replace", YAML key `with`.
- `IngestPreset.resolveFor(source)` resolves AUTO: neo→NEO, docx→DOCX, *.txt→PLAIN, else MARKDOWN. Non-AUTO returns itself.
- SourceConfig(type, path, book?, split: SplitMode?, splitPattern?):
  - `effectiveSplit` = split, else AUTO for markdown/docx, else NONE;
  - `resolvePath(projectDir)`.
- `ContractsConfig(dir="contracts", outlineCards=true).resolveDir(projectDir)`.
- LlmConfig fields:
  - backend, model?, baseUrl?, apiKeyEnv?;
  - temperature: Double?=0.0, seed: Int?=42;
  - contextTokens: Int? (YAML "auto" → null);
  - timeoutSeconds: Long=300, reasoning: ReasoningSetting.
- ReasoningSetting(effort): AUTO→null, LOW, MEDIUM, HIGH, OFF→null.
- VerifyConfig(strategy, maxBatch=12, failOn=PROBLEMS). `FailOn.isTriggeredBy(status)`: NEVER none; VIOLATED is severity >= 3 (VIOLATED, ERROR); PROBLEMS is != SATISFIED.
- `CacheConfig(enabled=true, dir=".arbiter/cache").resolveDir(projectDir)`.
- `ProjectConfig.toVerifyOptions()` maps strategy, maxBatch, cache.enabled, reasoning/off and LlmOptions(temperature, seed, contextTokens).

FIXTURES (depend with `testImplementation(testFixtures(project(":arbiter-core")))`, already wired for app):

FakeLlmClient(descriptor = LlmDescriptor("fake","fake-model",null), handler = null):
- Each complete() records the request FIRST, then waits `latency` (var Duration, virtual time under runTest).
- It then answers from the scripted queue in order: `enqueue(vararg LlmResponse)`, `enqueueText(vararg String)`, or `enqueueError(Throwable)`, which is thrown when reached.
- Otherwise it uses `handler`, set with `respondWith { req -> LlmResponse(...) }`. Otherwise it throws AssertionError.
- Inspect with `requests`, `requestCount`, `lastRequest`, `pendingResponses`.
- `health` is a var (default ready, contextLength 131072); `healthChecks` counts calls.
- `close()` sets `closed`; complete() after close throws IllegalStateException.
- `reset()` clears queue and requests. It is thread-safe, and the builders return `this` for chaining.

TestChapters:
- DEFAULT_ID="ch-1";
- SAMPLE_TEXT: synthetic Renick/Mara prose with curly quotes, an em dash, an ellipsis and a "* * *" break;
- `ref(id, title, order, kind)`, `paragraphs(vararg)`;
- `chapter(text=SAMPLE_TEXT, id, title, order, kind, notes, warnings, sourceFiles, sourceDescription="test: $id")`, single section "main";
- `sectioned(listOf("sec-a" to "text", ...), id, title, order, notes, warnings, headings: Map, sourceDescription)`, sections joined by "\n\n";
- `spanOf(chapter, quote)`.

TestContracts:
- `contract(path, description="Requirement for $path", category = inferred from the path prefix (must_establish/must_occur/must_achieve/must_not/state_after/outline), else MUST_OCCUR, scope=Chapter, origin=API)`;
- `set(vararg contracts, warnings=[], sources=["test"])`;
- `oneOfEach()`.

TestReports:
- `result(path, status, confidence=HIGH, evidence=[], note, fromCache, durationMs, description, category)`. For ERROR, note becomes the error message.
- `stats(...)`.
- `report(vararg results, chapter=TestChapters.ref(), source, contractSources=["test"], stats (computed), warnings)`.

LIVE TESTS: annotate with `@EnabledIfSystemProperty(named = "arbiter.liveLlm", matches = "true")`. Run with `./gradlew build -Parbiter.liveLlm=true`.

LEGACY WIRING (for INT/CLI):
- `Arbiter(manuscript, contractSource, llm, verifier = SimpleChapterVerifier(llm), defaultOptions)`:
  - `chapters()`, `load(id)`, `contracts(chapter)`;
  - `verify(chapter, contracts, options)`;
  - `verify(chapterIds: List<String>? = null, options)`: sequential; stops after the first Failed;
  - `health()`, `close()`, `llmDescriptor`.
- `Arbiter.legacy(draft, contracts, llmConfig = LlmConfig(), options)`:
  - builds SourceConfig(FILE, absolute draft) and ContractSources.create(ContractsConfig(), contractsParent, legacyFile = contracts);
  - SingleFileSource's chapter id = slugify(file name without extension), e.g. draft.md → "draft"; order 1; title null; description "file: <path>".
- App API:
  - `createFormatter(format: OutputFormat, showTimings = false, problemsOnly = false)`;
  - `TextFormatter(showTimings, problemsOnly)`, `JsonFormatter()`, each with `format(report: ChapterVerificationReport): String`.

ENVIRONMENT NOTE: write files with LF line endings. Git's CRLF warnings on Windows are harmless. Gradle's build cache may restore test results; use `--rerun-tasks` to force a rerun.

## Stand-ins Phase 2 replaces

- arbiter-core/src/main/kotlin/ie/stu/arbiter/text/BasicTextNormalizer.kt — minimal normalizer (lowercase, curly quotes to ASCII, collapse whitespace) — replaced by ING
- arbiter-core/src/main/kotlin/ie/stu/arbiter/text/SimpleQuoteLocator.kt — exact indexOf on normalized text — replaced by ING (fuzzy locator)
- arbiter-core/src/main/kotlin/ie/stu/arbiter/ingest/SingleFileSource.kt — one UTF-8 file = one chapter/section, no ingest rules — replaced by ING
- arbiter-core/src/main/kotlin/ie/stu/arbiter/ingest/ManuscriptSources.kt (body) — FILE only, others throw ConfigException — replaced by ING
- arbiter-core/src/main/kotlin/ie/stu/arbiter/contracts/YamlFileContractSource.kt — single YAML file applied to every chapter, lint() empty — replaced by CON
- arbiter-core/src/main/kotlin/ie/stu/arbiter/contracts/ContractSources.kt (body) — legacyFile only, directory mode throws ConfigException — replaced by CON
- arbiter-core/src/main/kotlin/ie/stu/arbiter/contracts/YamlContractParser.kt — v1 parser moved; still has F06 (list-of-maps paths omit index) and F11 (unknown key -> MUST_ACHIEVE) — fixed by CON
- arbiter-core/src/main/kotlin/ie/stu/arbiter/llm/OllamaClient.kt — /api/generate, ignores LlmOptions.reasoning, never auto-sizes num_ctx — replaced/extended by LLM
- arbiter-core/src/main/kotlin/ie/stu/arbiter/llm/LlmClients.kt (body) — Ollama only, others throw ConfigException — replaced by LLM
- arbiter-core/src/main/kotlin/ie/stu/arbiter/verifier/SimpleChapterVerifier.kt — SINGLE strategy always, v1 prompt, no cache, promptVersion v1-legacy — replaced by VER (batched verifier)
- arbiter-core/src/main/kotlin/ie/stu/arbiter/verifier/PromptBuilder.kt and ResponseParser.kt — v1 prompt and parser (unparseable or 'error' -> ERROR result) — replaced by VER
- arbiter-core/src/main/kotlin/ie/stu/arbiter/cache/VerificationCache.kt — unused v1 cache model kept as reference — replaced/removed by VER (cache v2, decision 0008)
- arbiter-core/src/main/kotlin/ie/stu/arbiter/Arbiter.kt — thin facade + Arbiter.legacy — rebuilt by INT (ProjectLoader, lint, watch, doctor)
- app/src/main/kotlin/ie/stu/arbiter/cli/VerifyCommand.kt and cli/output/* — legacy flags only, exit 2/3 but no exit 1, --no-cache no-op — rebuilt by CLI

## Known issues at handoff

- No verification cache in Phase 1: the v1 Verifier/CachedVerifier/CacheManager are deleted, and every run re-verifies every contract. `--no-cache` is accepted and does nothing (decision 0102). VER adds cache v2.
- SimpleChapterVerifier ignores VerifyOptions.strategy, maxBatchSize and useCache. It always makes one LLM call per contract with the v1 prompt.
- The stand-in OllamaClient never sends a reasoning/think parameter, and it omits num_ctx when contextTokens is null. Ollama then uses its own default window, which can silently truncate long chapters (F01). This contradicts decision 0004's 'always send num_ctx'; LLM fixes it.
- YamlContractParser still has v1 bugs F06 (list-of-maps contract paths omit the index, so paths can collide) and F11 (unknown top-level keys silently become MUST_ACHIEVE). ContractSet's KDoc says paths are unique, but nothing enforces it. CON fixes this.
- There is no project mode yet. ManuscriptSources and ContractSources support only the legacy single-file pair; neo, folder, markdown and docx sources throw ConfigException. Nothing discovers or loads arbiter.yaml from disk (INT's ProjectLoader); ProjectConfigParser.parse takes text only.
- The interim VerifyCommand never exits 1 for contract problems (no --fail-on) and has no --debug. The text output shows absolute paths for Source/Contracts in legacy mode. CLI rebuilds it in Phase 3.
- Kotlin 2.2.21, kotlinx, Ktor 3.1.0, kaml and Clikt were left at their prototype versions. Only Shadow, jsoup and slf4j-nop were looked up and set.
- `./gradlew clean build` may restore test results from the Gradle build cache. Use --rerun-tasks to force execution. The live gate already disables caching when -Parbiter.liveLlm=true.
- Decision records 0100-0105 are Proposed. The docs/decisions/README.md index was intentionally not updated, because the CLI/docs workstream rebuilds it.

## Foundation decisions

- `docs/decisions/0100-build-hygiene-and-versions.md`
- `docs/decisions/0101-shared-type-deviations.md`
- `docs/decisions/0102-phase1-stand-ins-and-legacy-path.md`
- `docs/decisions/0103-chapter-text-and-ids.md`
- `docs/decisions/0104-error-semantics.md`
- `docs/decisions/0105-project-config-parsing.md`
