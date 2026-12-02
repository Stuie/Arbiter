# Arbiter v2 — Improvement Plan

- **Status:** Active (execution started 2026-12-01)
- **Branch:** `v2` (integration). Baseline prototype is commit `ed49f82` on `main`.
- **Executed by:** a team of Claude Opus 5.5 agents coordinated by an orchestrator session. No Fable models.
- **Decisions:** every non-obvious choice is recorded in [`docs/decisions/`](../decisions/README.md) with status **Proposed** until the project owner validates it.

If you are an agent working on this plan: read §0–§3 in full, then your workstream in §4, then the parts of §5–§8 your workstream references. This document is the contract between workstreams. Where it is silent, make the sensible choice, record it as a decision, and keep going. Do not stop to ask questions.

---

## 0. Ground rules (every agent)

1. **Scope and file ownership.** Only edit files your workstream owns (§4). Shared files are **frozen** during Phase 2 (§2.9). If a frozen file needs an additive change to make your work possible, make the smallest additive change, and list it under `sharedFileChanges` in your final report so the integrator can reconcile. Never rename or remove anything in a frozen file during Phase 2.
2. **Git.** Phase 2 agents run in their own git worktree: first `git switch -c <your branch>` (§4), commit your work there in logical commits, and leave the worktree clean. Phase 1/3/5 agents commit directly on `v2` in the main checkout. Never commit to `main`, never push (there is no remote), never rewrite history that another workstream may have branched from. Every commit message ends with the trailer line:
   `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`
3. **Build must be green.** Before you finish: `./gradlew build` (Git Bash) or `.\gradlew.bat build` (PowerShell) passes, including all tests. Do not delete or weaken existing tests to get green; update them when behaviour intentionally changes.
4. **Core never prints.** Nothing under `arbiter-core/src/main` may call `println`, `System.out`, or `System.err`. Surface information as return values, `warnings`, or `VerificationEvent`s. Only the `app` module talks to the terminal.
5. **Privacy.**
   - Never read, copy, or modify the owner's real Neo data (`~/Documents/NEO Library`, `%APPDATA%\NEO`) or any other personal manuscript.
   - Fixtures are synthetic or public-domain only.
   - The Neo *format* is documented in §6.3, and Neo's MIT-licensed source is public at `github.com/hughhowey/neo`, readable with `gh api`.
6. **Local LLM etiquette.**
   - Ollama 0.35.1 runs at `http://127.0.0.1:11434` on an RTX 4070 Ti SUPER (16 GB). Installed models include `gpt-oss:20b`, `glm-4.7-flash`, `llama3.2:3b`, and a gemma-4 26B GGUF.
   - Only the workstreams that say so may call the live server, and they keep calls small.
   - Never pull, delete, copy, or reconfigure models, and never change Ollama's server settings or environment.
   - Unit tests never need a live model. Use `FakeLlmClient` (§2.8) or Ktor `MockEngine`.
   - Live tests are gated behind `-Parbiter.liveLlm=true` (§2.10).
7. **Decision records.**
   - For each non-obvious choice, add `docs/decisions/NNNN-short-title.md` using your workstream's number range (§4) and the template in `docs/decisions/README.md`.
   - Set `Status: Proposed`. Don't edit the index in README.md; the CLI/docs workstream rebuilds it.
   - Keep each record short: context, decision, alternatives, consequences.
8. **GUI-readiness** (the GUI itself is out of scope, but it will be built on this core next):
   - Long-running operations expose `Flow`s of events.
   - Evidence carries character spans into the chapter text.
   - The project model, watcher, and all business logic live in `arbiter-core`.
   - All work is cancellation-safe coroutine code with no blocking calls on the caller's thread except at the CLI edge.
   - No CLI types leak into core.
9. **Style.** Idiomatic Kotlin, `kotlinx.serialization`, KDoc on public API, tests with `kotlin.test` on JUnit 5. Keep I/O at the edges and logic pure where practical. Small files over god-classes.
10. **Report honestly.** Your final structured report must say what is done, what is not, which tests you ran with what result, and any deviations from this plan.

---

## 1. Target architecture

```
                ┌───────────────────────── arbiter-core ─────────────────────────┐
 arbiter.yaml ─▶│ project/  ProjectConfig ─▶ ProjectLoader ─▶ Project              │
                │                                   │                              │
 Neo library ──▶│ ingest/  ManuscriptSource (neo | folder | file | markdown | docx)│
 .md/.txt/.docx │          └─ IngestPipeline: element rules ▶ text rules ▶ blocks  │
                │             ▶ ManuscriptChapter{text, sections, notes, ref}      │
                │ text/    TextNormalizer, QuoteLocator (offset-preserving)        │
                │ contracts/ ContractSource (yaml | markdown checklist |          │
                │            Neo outline cards) ▶ ContractSet{contracts, warnings} │
                │ verifier/ ChapterVerifier: batch ▶ prompt ▶ LlmClient ▶ parse   │
                │            ▶ evidence check ▶ cache ▶ Flow<VerificationEvent>    │
                │ llm/     LlmClient (ollama | openai-compatible | anthropic)      │
                │ cache/   CacheStore (JSON, atomic, per chapter)                  │
                │ watch/   FileWatcher ▶ Flow<Set<Path>>                           │
                │ eval/    EvalRunner over eval/corpus                             │
                │ Arbiter.kt  facade used by CLI now and GUI later                 │
                └─────────────────────────────────────────────────────────────────┘
 app (CLI): verify | watch | chapters | show | contracts | init | doctor | eval
```

Data flow for one chapter:
1. `ManuscriptSource.load(id)` produces a cleaned `ManuscriptChapter`, with ghost/placeholder text removed and typography preserved.
2. `ContractSource.contractsFor(chapter)` produces a `ContractSet`.
3. `ChapterVerifier.verify(chapter, set, options)` emits events, and the results carry verified evidence spans.

---

## 2. Shared types — built in Phase 1, frozen in Phase 2

The sketches below are binding on names and semantics. Phase 1 may adjust details (nullability, extra helper methods, file placement within the stated package) but must record any material deviation as a decision. Package root is `ie.stu.arbiter`.

### 2.1 Model (`model/`)
```kotlin
@Serializable @JvmInline value class ContractPath(val value: String)   // unique id of a contract within a chapter's ContractSet

@Serializable data class Contract(
    val path: ContractPath,                 // e.g. "must_occur[1].beat", "outline.sec-ab12"
    val description: String,
    val category: ContractCategory,
    val scope: ContractScope = ContractScope.Chapter,
    val origin: ContractOrigin? = null,
)
@Serializable sealed interface ContractScope {
    @Serializable @SerialName("chapter") data object Chapter : ContractScope
    @Serializable @SerialName("section") data class Section(val sectionId: String) : ContractScope
}
@Serializable data class ContractOrigin(val format: ContractFormat, val file: String? = null, val line: Int? = null)
@Serializable enum class ContractFormat { YAML, MARKDOWN, OUTLINE_CARD, API }

@Serializable enum class ContractCategory(val key: String) {
    MUST_ESTABLISH("must_establish"), MUST_OCCUR("must_occur"), MUST_ACHIEVE("must_achieve"),
    MUST_NOT("must_not"), STATE_AFTER("state_after"),
    OUTLINE("outline");                     // NEW: author's outline/card note for a chapter or section
    companion object { fun fromKey(key: String): ContractCategory? }   // null when unknown (no silent fallback)
}

@Serializable enum class VerificationStatus { SATISFIED, PARTIAL, NOT_FOUND, VIOLATED, ERROR }  // ERROR is new
//   severity for sorting: ERROR 4, VIOLATED 3, NOT_FOUND 2, PARTIAL 1, SATISFIED 0
@Serializable enum class Confidence { HIGH, MEDIUM, LOW }

@Serializable data class TextSpan(val start: Int, val end: Int)          // [start, end) into ManuscriptChapter.text
@Serializable data class Evidence(val quote: String, val verified: Boolean, val span: TextSpan? = null)

@Serializable data class VerificationResult(
    val contract: Contract,
    val status: VerificationStatus,
    val confidence: Confidence,
    val evidence: List<Evidence> = emptyList(),   // replaces the old single `evidence: String?`
    val note: String? = null,
    val fromCache: Boolean = false,
    val durationMs: Long? = null,
    val error: String? = null,                    // set when status == ERROR
)

@Serializable data class VerificationSummary(val total: Int, val satisfied: Int, val partial: Int,
    val notFound: Int, val violated: Int, val errors: Int)

@Serializable data class RunStats(
    val cacheHits: Int, val cacheMisses: Int, val llmCalls: Int,
    val promptTokens: Long? = null, val outputTokens: Long? = null,
    val durationMs: Long, val backend: String, val model: String, val promptVersion: String,
)

@Serializable data class ChapterVerificationReport(
    val schemaVersion: Int = 2,
    val chapter: ChapterRef,
    val source: String,                 // human-readable, e.g. "neo: My Novel (C:/…/book-abc)"
    val contractSources: List<String>,
    val results: List<VerificationResult>,
    val summary: VerificationSummary,
    val stats: RunStats,
    val warnings: List<String> = emptyList(),
)
```
The old `model/Chapter.kt` is replaced by `ManuscriptChapter` (§2.3).

### 2.2 Text (`text/`)
```kotlin
interface TextNormalizer { fun normalize(text: String): NormalizedText }

/** normalized form + a map from every normalized index back to the original index. */
class NormalizedText(val original: String, val normalized: String, private val toOriginalIndex: IntArray) {
    fun toOriginal(span: TextSpan): TextSpan
}

interface QuoteLocator {
    /** Locate a (possibly imperfectly typed) quote in [text]; span is in ORIGINAL [text] coordinates. */
    fun locate(quote: String, text: String): TextSpan?
}
```
Phase 1 ships a minimal `BasicTextNormalizer` plus an exact-match `SimpleQuoteLocator`. Phase 2 ING replaces them with the full implementations (§4 ING).

### 2.3 Ingest (`ingest/`)
```kotlin
@Serializable data class ChapterRef(val id: String, val title: String?, val order: Int,
                                    val kind: ChapterKind = ChapterKind.CHAPTER)   // displayName helper
@Serializable enum class ChapterKind { CHAPTER, PROLOGUE, EPILOGUE, OTHER }

data class Section(val id: String, val span: TextSpan, val heading: String? = null)
data class AuthorNote(val kind: NoteKind, val text: String, val sectionId: String? = null)
enum class NoteKind { OUTLINE_CARD, PLACEHOLDER, COMMENT }

data class ManuscriptChapter(
    val ref: ChapterRef,
    val text: String,              // cleaned prose. Paragraphs separated by "\n\n"; scene breaks rendered as a line "* * *"
    val sections: List<Section>,   // at least one; spans cover `text`
    val notes: List<AuthorNote>,   // NOT part of `text`; outline cards, placeholders, comments
    val sourceFiles: List<Path>,
    val warnings: List<String> = emptyList(),
) { fun sectionText(sectionId: String): String }

data class WatchTarget(val directory: Path, val recursive: Boolean,
                       val include: List<String> = listOf("**"), val exclude: List<String> = emptyList())

interface ManuscriptSource {
    val description: String
    fun chapters(): List<ChapterRef>
    fun load(chapterId: String): ManuscriptChapter
    fun watchTargets(): List<WatchTarget>
    /** Chapters affected by a changed file; null = cannot tell (treat as all). */
    fun affectedChapters(changedFile: Path): Set<String>?
}

object ManuscriptSources { fun create(config: SourceConfig, ingest: IngestConfig, projectDir: Path): ManuscriptSource }  // ING owns body
```
Ingest rules (configured in `arbiter.yaml`, §3) are applied in two stages:
1. **Element rules:** CSS selectors applied to the DOM of HTML-based sources (Neo HTML, `.docx` converted to HTML-like blocks).
2. **Text rules:** regex rules applied to every source, after blocks are extracted.

Phase 1 defines `IngestConfig` and the rule config classes (§3). ING implements the pipeline.

### 2.4 Contracts (`contracts/`)
```kotlin
data class ContractWarning(val message: String, val severity: Severity, val file: String? = null, val line: Int? = null)
enum class Severity { INFO, WARNING, ERROR }
data class ContractSet(val contracts: List<Contract>, val warnings: List<ContractWarning>, val sources: List<String>)

interface ContractSource {
    fun contractsFor(chapter: ManuscriptChapter): ContractSet
    fun watchTargets(): List<WatchTarget>
    /** Problems not tied to one chapter: unknown chapter references, unreadable files, etc. */
    fun lint(chapters: List<ChapterRef>): List<ContractWarning>
}
object ContractSources { fun create(config: ContractsConfig, projectDir: Path, legacyFile: Path? = null): ContractSource }  // CON owns body
```
The existing `parser/ContractParser.kt` moves to `contracts/YamlContractParser.kt` in Phase 1 (behaviour unchanged). CON fixes its bugs.

### 2.5 LLM (`llm/`)
```kotlin
interface LlmClient {
    val descriptor: LlmDescriptor
    suspend fun complete(request: LlmRequest): LlmResponse
    suspend fun health(): LlmHealth
    suspend fun close()
}
data class LlmDescriptor(val backend: String, val model: String, val baseUrl: String?)
data class LlmRequest(
    val system: String?,
    val user: String,
    val options: LlmOptions = LlmOptions(),
    val responseSchema: kotlinx.serialization.json.JsonObject? = null,   // JSON Schema for structured output
)
data class LlmOptions(
    val temperature: Double? = 0.0,
    val seed: Int? = 42,
    val maxOutputTokens: Int? = null,
    val contextTokens: Int? = null,      // null = backend sizes the window itself (Ollama: auto num_ctx)
    val reasoning: ReasoningEffort? = null,
)
enum class ReasoningEffort { LOW, MEDIUM, HIGH }
data class LlmResponse(val text: String, val promptTokens: Int? = null, val outputTokens: Int? = null,
                       val reasoning: String? = null, val finishReason: String? = null, val warnings: List<String> = emptyList())
data class LlmHealth(val reachable: Boolean, val modelAvailable: Boolean, val modelContextLength: Int? = null,
                     val supportsReasoning: Boolean? = null, val message: String? = null)

object LlmClients { fun create(config: LlmConfig): LlmClient }   // LLM owns body
```
Exceptions (in `ArbiterExceptions.kt`, sealed under `ArbiterException`):
- existing: `LlmConnectionException`, `LlmResponseException`, `ContractParseException`, `FileReadException`
- new: `ModelNotFoundException`, `LlmAuthException`, `ContextWindowExceededException`, `ConfigException`, `SourceException`

### 2.6 Verifier (`verifier/`)
```kotlin
enum class VerificationStrategy { BATCHED, SINGLE }
data class VerifyOptions(val strategy: VerificationStrategy = VerificationStrategy.BATCHED,
                         val maxBatchSize: Int = 12, val useCache: Boolean = true,
                         val reasoning: ReasoningEffort? = null /* null = by category tier */)

interface ChapterVerifier {
    fun verify(chapter: ManuscriptChapter, contracts: ContractSet, options: VerifyOptions = VerifyOptions()): Flow<VerificationEvent>
}

sealed interface VerificationEvent {
    val chapter: ChapterRef
    data class Started(override val chapter: ChapterRef, val contractCount: Int) : VerificationEvent
    data class BatchStarted(override val chapter: ChapterRef, val contracts: List<ContractPath>) : VerificationEvent
    data class ContractVerified(override val chapter: ChapterRef, val result: VerificationResult,
                                val index: Int, val total: Int) : VerificationEvent
    data class Warning(override val chapter: ChapterRef, val message: String) : VerificationEvent
    data class Completed(override val chapter: ChapterRef, val report: ChapterVerificationReport) : VerificationEvent
    data class Failed(override val chapter: ChapterRef, val error: ArbiterException,
                      val partialReport: ChapterVerificationReport?) : VerificationEvent
}
```

### 2.7 Project config (`project/`) — schema in §3

`ProjectConfig`, `SourceConfig`, `IngestConfig` (+ rule configs), `ContractsConfig`, `LlmConfig`, `VerifyConfig`, `CacheConfig` are `@Serializable` data classes parsed from YAML with kaml. Phase 1 builds them and a pure `ProjectConfigParser.parse(yaml: String): ProjectConfig` with validation errors as `ConfigException`. INT (Phase 3) builds `ProjectLoader`: discovery, legacy synthesis, and wiring.

### 2.8 Test fixtures

`arbiter-core` applies the `java-test-fixtures` plugin. `src/testFixtures/kotlin/ie/stu/arbiter/testing/FakeLlmClient.kt`:
- Records every `LlmRequest`.
- Responds via a scripted queue or a `(LlmRequest) -> LlmResponse` lambda.
- Can throw scripted exceptions.

Also provide a `TestChapters` helper that builds `ManuscriptChapter`s from plain strings. Both modules' tests can depend on `testFixtures(project(":arbiter-core"))`.

### 2.9 Frozen during Phase 2

- `settings.gradle.kts`, every `build.gradle.kts`, `gradle/libs.versions.toml`, `buildSrc/**`
- `model/**`, `ArbiterExceptions.kt`, `text/TextNormalizer.kt` (interfaces + NormalizedText only), `ingest/ManuscriptSource.kt` (+ the data classes in §2.3), `contracts/ContractSource.kt`, `llm/LlmClient.kt` (+ request/response types), `verifier/VerificationEvent.kt` + `verifier/ChapterVerifier.kt` (interface/options), `project/**`
- `src/testFixtures/**`, this plan, `docs/decisions/README.md`

### 2.10 Live-LLM test gate

The convention plugin passes `-Parbiter.liveLlm=true` through to tests as system property `arbiter.liveLlm`. Live tests are annotated `@EnabledIfSystemProperty(named = "arbiter.liveLlm", matches = "true")`.

---

## 3. `arbiter.yaml` (project config) and legacy mode

```yaml
# arbiter.yaml — optional; discovered by walking up from the working directory.
source:
  type: neo                 # neo | folder | file | markdown | docx
  path: "C:/Users/me/Documents/NEO Library"   # neo: library root; folder: chapters root; others: the file
  book: "The Long Dark"     # neo only: book title (case-insensitive) or folder id "book-xxxx"
  split: auto               # markdown/docx/file manuscripts: auto | heading1 | heading2 | pattern | none
  split_pattern: null       # regex for a chapter heading line when split: pattern

ingest:
  preset: auto              # auto (by source type) | neo | markdown | plain | docx | none
  rules:                    # appended after the preset's rules, applied in order
    - type: drop-elements   # HTML-based sources only
      selector: "p.ghost, span.ph-mark"
    - type: drop-blocks-matching
      pattern: "^TK\\b"
    - type: drop-between    # e.g. Obsidian comments
      start: "%%"
      end: "%%"
    - type: replace
      pattern: "\\[\\[([^\\]|]+)(\\|[^\\]]+)?\\]\\]"
      with: "$1"

contracts:
  dir: contracts            # relative to arbiter.yaml; *.yaml|*.yml|*.md files, each declares `chapter:`
  outline_cards: true       # neo: turn outline-card notes into OUTLINE contracts

llm:
  backend: ollama           # ollama | openai-compatible | anthropic
  model: gpt-oss:20b
  base_url: http://127.0.0.1:11434
  api_key_env: null         # cloud backends: NAME of the env var holding the key (keys never live in this file)
  temperature: 0
  seed: 42
  context_tokens: auto      # auto | integer
  timeout_seconds: 300
  reasoning: auto           # auto (by category tier) | low | medium | high | off

verify:
  strategy: batched         # batched | single
  max_batch: 12
  fail_on: problems         # never | violated | problems (CLI exit-code threshold)

cache:
  enabled: true
  dir: .arbiter/cache       # relative to arbiter.yaml
```

**Legacy mode** (no `arbiter.yaml` found):
- `arbiter verify` inside a folder that contains `draft.md` and `contracts.yaml` behaves as before, as does `--draft F --contracts F`.
- INT synthesizes an in-memory `ProjectConfig` with source `file` and a single-file contract source.
- The cache goes in `<contracts dir>/.arbiter/cache/`.
- A folder whose `chapters/NN/` subfolders hold `draft.md` + `contracts.yaml` (the layout in CLAUDE.md) is source type `folder`.

---

## 4. Workstreams, phases, agents, ownership

| ID | Phase | Agent | Runs in | Branch | ADR range |
|----|-------|-------|---------|--------|-----------|
| ORC | 0 | Orchestrator (main session) | main checkout | `v2` | 0001–0099 |
| FND | 1 | Foundation architect | main checkout | `v2` | 0100–0199 |
| ING | 2 | Ingest, rules & normalization | worktree | `v2-ingest` | 0200–0299 |
| CON | 2 | Contract sources & linting | worktree | `v2-contracts` | 0300–0399 |
| LLM | 2 | LLM backends | worktree | `v2-llm` | 0400–0499 |
| VER | 2 | Verification engine & cache | worktree | `v2-verify` | 0500–0599 |
| WCH | 2 | File watching | worktree | `v2-watch` | 0600–0699 |
| EVL | 2 | Eval corpus & runner | worktree | `v2-eval` | 0700–0799 |
| INT | 3 | Integrator (merge + facade + project loader) | main checkout | `v2` | 0800–0849 |
| CLI | 3 | CLI, output & docs | main checkout | `v2` | 0850–0899 |
| REV-C | 4 | Correctness reviewer (read-only) | worktree | — | — |
| REV-S | 4 | Spec & completeness auditor (read-only) | worktree | — | — |
| RUN | 4 | Live eval runner | worktree | — | — |
| FIX | 5 | Fixer | main checkout | `v2` | 0900–0999 |

### FND — Foundation (Phase 1)
Owns everything in §2 and the build.
- **Build hygiene:**
  - Delete the empty `utils` module (settings + app dependency + folder).
  - Move Shadow from `9.0.0-beta12` to the latest stable 9.x, declared in the version catalog.
  - Remove `kotlinx-datetime` if unused.
  - Add `jsoup` (latest stable) to the catalog and `arbiter-core`.
  - Set `version = "0.2.0"` and use it for `jpackage --app-version`.
  - Apply `java-test-fixtures` to `arbiter-core`.
  - Add the live-LLM gate (§2.10).
- **Create the shared types and interfaces in §2**, with minimal working implementations so that the existing CLI still compiles and runs in legacy mode:
  - `BasicTextNormalizer`, `SimpleQuoteLocator`, and a `SingleFileSource` (one file = one chapter = one section).
  - `ContractSources.create` supporting a single YAML file.
  - `LlmClients.create` supporting Ollama via an adapted `OllamaClient` on the new interface.
  - A `SimpleChapterVerifier` (SINGLE strategy, old prompt), so `ChapterVerifier` has an implementation.
  - The old `Verifier`/`CachedVerifier`/cache may be adapted or temporarily bypassed (record which).
- **Tests:** add `FakeLlmClient`/`TestChapters` and update all existing tests to the new model. Keep them meaningful.
- **Acceptance:** `./gradlew build` green; `java -jar app/build/libs/arbiter.jar verify --help` works; every §2 type exists with KDoc; decisions recorded.

### ING — Ingest, rules & normalization (Phase 2)
**Owns:**
- `text/**` except the frozen interface file
- `ingest/**` except frozen `ManuscriptSource.kt`
- `ManuscriptSources` body
- test resources under `arbiter-core/src/test/resources/ingest/`

**Implement:**
1. **`TypographicNormalizer`** (offset-preserving; F23). Maps:
   - curly/angled/low/prime quotes to `"`/`'`; apostrophe variants to `'`
   - all dash variants (en, em, figure, horizontal bar, minus, non-breaking hyphen) to `-`, collapsing `--`/`---` and surrounding spaces
   - `…` to `...`
   - full-width and other variant brackets/braces/parentheses to ASCII
   - NBSP and other Unicode spaces to a space, collapsing whitespace runs including newlines
   - zero-width characters, BOM and soft hyphen removed
   - NFKC compatibility folding and case folding

   Expose a separate light `displayNormalize` only if needed.
2. **`TolerantQuoteLocator`** (F20):
   - Exact match on normalized text first.
   - Then elision-aware matching (quote contains `...` → all parts in order within a bounded window).
   - Then a conservative fuzzy fallback for long quotes only (≥ 40 normalized chars, high similarity).
   - Spans are mapped back to original coordinates. Record thresholds as a decision.
3. **`IngestPipeline`** (F24):
   - Element rules: jsoup selectors drop elements (block or inline).
   - Block extraction: paragraphs, headings, scene breaks, notes.
   - Text rules: `drop-blocks-matching`, `drop-between` (works across blocks), `replace`.
   - Render to `ManuscriptChapter.text` + section spans, following the conventions in §2.3.

   **Presets:**
   - `neo`: drop `p.ghost`, drop `span.ph-mark`; `p.scene-break` becomes a scene break; plus whatever else Neo's source shows must be excluded, such as footnote anchors.
   - `markdown`: strip YAML front matter, HTML comments, `%%…%%`, `[//]: #` lines; keep emphasis text without markers; headings within a chapter become section headings.
   - `plain`: nothing.
   - `docx`: tracked deletions out, insertions in, comments/footnotes out.
4. **Sources** (F21, F22, F28):
   - `SingleFileSource` (.md/.txt).
   - `MarkdownManuscriptSource`: one file, many chapters split per `split`, with stable ids from slugified headings and de-duplication.
   - `DocxManuscriptSource`: unzip `word/document.xml` and parse with jsoup's XML parser; heading styles split chapters. No Apache POI.
   - `FolderSource`: the `chapters/NN/draft.md` layout.
   - `NeoLibrarySource` (§6.3):
     - Read-only.
     - Book chosen by title or id; an ambiguous choice errors with the candidates listed.
     - Order from `chapterOrder`, titles from `chapterTitles` (auto-numbered when absent, excluding prologue/epilogue), kinds from `chapterKinds`.
     - Sections from `data-sec-id`/`data-sec-brk`.
     - `chapterNotes` and `sectionNotes` become `AuthorNote(OUTLINE_CARD)`, ph-marks become `AuthorNote(PLACEHOLDER)`.
     - Missing or empty chapter files become empty chapters with a warning.
     - `watchTargets()` covers `chapters/*.html` + `book.json`, excluding `*.bak`, `snapshots/**`, `Backups/**`.
   - All sources provide `affectedChapters`.

   Read Neo's source (`gh api repos/hughhowey/neo/contents/app/<file>.js`) to confirm markup classes, and record the Neo commit SHA you checked in a decision.
5. **Fixtures & tests:**
   - Build a synthetic Neo library under test resources: two books, a prologue, ghost paragraphs whose text must never appear in output, placeholders, scene breaks, curly quotes and em dashes, a missing chapter file, and an untitled chapter.
   - Write unit tests for every rule type, preset, source, normalizer mapping, and offset round-trips.
   - Include a property-style test that `toOriginal` spans always slice valid substrings.

**Acceptance:** for every Neo fixture chapter, the cleaned text contains no ghost-note text; normalizer and locator tests pass; all sources are created via `ManuscriptSources.create`.

### CON — Contract sources & linting (Phase 2)
**Owns:** `contracts/**` except frozen `ContractSource.kt`, the `ContractSources` body, test resources under `.../resources/contracts/`.

**Implement:**
1. **YAML fixes:**
   - Unique paths for list-of-maps items, e.g. `must_occur[1].beat` (F06).
   - Unknown top-level keys produce a WARNING with a did-you-mean suggestion and are skipped (no silent `MUST_ACHIEVE`; F11).
   - Reserved non-contract keys (`chapter`, `title`, `meta`, `notes`) are ignored.
   - Line numbers recorded in `ContractOrigin` where kaml exposes them.
   - Empty/null leaves produce warnings.
2. **Markdown checklist format** (F25), e.g.:
   ```markdown
   ---
   chapter: ch-musykuvn-8x5a      # id, order number, or exact title
   ---
   ## Must establish
   - Renick's name
   - trait: stubborn but fair      # optional `key:` prefix becomes part of the path
   ## Must occur
   - [ ] Renick finds the forged letter
   ## Must not
   - Exposition dump about the war
   ## State after
   - Renick: in the tavern; knows the letter is forged
   ```
   - Headings match categories case- and punctuation-insensitively (`Must not`, `must_not`, `MUST NOT:`).
   - Checkbox markers are stripped. Nested bullets are attached to their parent as additional detail (record the choice).
   - Unknown headings produce a warning.
3. **`ContractDirectorySource`** (F27): scans `contracts.dir` for `*.yaml|*.yml|*.md`. Each file declares `chapter:`, matched against the chapter's id, order, or title.
   - Multiple files for one chapter merge, and duplicate paths are an error warning.
   - A file referencing no existing chapter is reported by `lint`.
   - In legacy mode there's a single file with no `chapter:` key, applied to the one chapter.
4. **`OutlineCardContractSource`** (F26): `AuthorNote(OUTLINE_CARD)` becomes an `OUTLINE` contract.
   - Section notes are scoped `ContractScope.Section`; chapter notes are chapter-scoped.
   - Paths: `outline.chapter`, `outline.<sectionId>`.
   - Blank notes are skipped.
   - Composite sources combine with the directory source.
5. **`ContractLinter`:** empty/duplicate descriptions, very short (< 3 words) or very long (> 60 words) descriptions as INFO, `must_not` phrased as a positive ("No …" is fine), duplicate paths.
6. **Tests** for all of the above, including the original CLAUDE.md example.

**Acceptance:** no duplicate paths possible; unknown keys warn; `.md` and `.yaml` contract files produce equivalent sets for equivalent content.

### LLM — Backends (Phase 2)
**Owns:** `llm/**` except frozen `LlmClient.kt` types, and the `LlmClients` body. May call the live Ollama server for small probes.

**Implement:**
1. **`OllamaClient` v2** on `/api/chat`:
   - System + user messages; `stream: false`; `options.temperature`/`seed`/`num_predict`; `format` = JSON Schema when given; `keep_alive`.
   - **`num_ctx` is always sent** (F01). When `contextTokens` is null, size it from a conservative token estimate of the prompt plus an output budget, rounded up to a multiple of 1024, with a floor of 8192, capped at the model's context length from `/api/show`. Throw `ContextWindowExceededException` if the cap is too small.
   - `think`: send the level for models whose `/api/show` capabilities include `thinking`; never send it to models without that capability (F17).
   - Map `done_reason == "length"` to an error the verifier can retry with more output budget.
   - **Truncation guard:** warn when `prompt_eval_count >= num_ctx - margin`. Empirically check how `prompt_eval_count` behaves with prefix-cache reuse on Ollama 0.35.1 and record it.
   - `health()`: `/api/tags` + `/api/show` provide reachable, modelAvailable (F12), context length, and reasoning support.
   - Error mapping: 404/model-not-found → `ModelNotFoundException`; connection → `LlmConnectionException`. Retries with backoff on connection errors and 5xx/429, at most 3 attempts.
2. **Empirical probes** (small, then recorded as decisions):
   - Does `format` + `think` work with `gpt-oss:20b` on this server?
   - VRAM fit (`/api/ps` `size_vram` vs `size`) for `gpt-oss:20b` at `num_ctx` 16384 and 32768.
3. **`OpenAiCompatibleClient`** (`/v1/chat/completions`; covers OpenAI, OpenRouter, LM Studio, llama.cpp server, vLLM; F30):
   - `response_format` json_schema with a json_object fallback; optional `reasoning_effort`.
   - Bearer key from the env var named in config. Never log keys.
4. **`AnthropicClient`** (Messages API):
   - **Load the `claude-api` skill first** and follow it for current model ids, headers, and structured-output technique.
   - Key from `ANTHROPIC_API_KEY` (or the configured env var).
   - Record the default model choice as a decision.
5. **`TokenEstimator`** (conservative; documented) and **`LlmClients.create(LlmConfig)`**.
6. **Tests** with Ktor `MockEngine`:
   - Request bodies: `num_ctx` present, `think` omitted for non-thinking models, schema present.
   - Error mapping, retry behaviour, `done_reason=length`, health parsing.
   - One gated live test against `gpt-oss:20b`.

**Acceptance:** no Ollama request can be sent without an explicit `num_ctx`; temperature and seed are applied (F02).

### VER — Verification engine & cache (Phase 2)
**Owns:** `verifier/**` except the frozen event/interface files, and `cache/**`. Replaces `Verifier`, `CachedVerifier`, `PromptBuilder`, `ResponseParser`, and the old cache (F32).

**Implement:**
1. **`DefaultChapterVerifier`**, implementing `ChapterVerifier` as a single code path:
   - Loads the cache, partitions contracts into hits and misses, and emits hits immediately.
   - Batches misses by reasoning tier (F16, F17): LOW for `must_establish`/`must_occur`/`state_after`/`outline`, MEDIUM for `must_achieve`/`must_not`, unless overridden. At most `maxBatchSize` per call.
   - Calls the LLM with a JSON Schema (F18).
   - Parses results and retries any contract missing from a batch once with SINGLE.
   - Turns failures into `ERROR` results, never fake `NOT_FOUND` (F10).
   - Verifies evidence (below) and saves the cache after **every** completed result (F07).
   - Emits events throughout (F19), and finally `Completed` with a full report including `RunStats`.
   - A backend failure mid-run emits `Failed` with a partial report. Completed work is already cached.
2. **Prompt v2** (`PROMPT_VERSION` constant, part of cache keys):
   - System message holds the role and rules: judge **only** from the provided text and never from outside knowledge of a published work; quote **verbatim** (up to 3 quotes, each ≤ 300 chars); say so when unsure.
   - User message holds the chapter in `<chapter>` with `<section id="…">` tags (F34), then a `<contracts>` list with id, category, requirement, and scope.
   - Category-specific questions.
   - **MUST_NOT polarity is handled in code** (F09): ask whether the anti-pattern is `present | borderline | absent`, then map to VIOLATED/PARTIAL/SATISFIED.
   - Positive categories answer `fully_met | partially_met | not_addressed | contradicted`, which map to SATISFIED/PARTIAL/NOT_FOUND/VIOLATED.
   - OUTLINE: "does the chapter/section accomplish what this terse author note intends?"
   - STATE_AFTER: judged at the **end** of the chapter.
3. **`EvidenceVerifier`** (F20):
   - Every quote is located with the injected `QuoteLocator` and becomes `Evidence(quote, verified, span)`.
   - A SATISFIED/PARTIAL/VIOLATED result with no verified quote is downgraded to LOW confidence, with a note saying the quote wasn't found in the text.
   - Results that legitimately need no quote (`must_not` absent) are exempt.
4. **Cache v2** (F03, F04, F05, F07, F27):
   - `JsonDirectoryCacheStore(dir)`: one file per chapter, atomic write (temp + `ATOMIC_MOVE`), schema version.
   - Entry key: contract path. Fingerprints: contract (category + description + scope), LLM (backend + model), prompt version. Also stores the normalized hash of the chapter text or the scoped section text.
   - **Policy:**
     - Any fingerprint mismatch is a miss.
     - Unchanged text hash is a hit.
     - Otherwise a hit only if status is SATISFIED, category is MUST_ESTABLISH/MUST_OCCUR, and every evidence quote was verified and still locates in the new text (spans re-located).
     - Everything else is a miss.
   - Stale entries are pruned.
   - Old `arbiter-cache.yaml` is never read.
5. **Tests** with `FakeLlmClient`:
   - Batching, missing-item retry, ERROR mapping.
   - Must-not polarity, evidence downgrade, cache policy table (each category × change type).
   - Incremental save surviving an exception mid-run, event ordering.

**Acceptance:** a scripted mid-run failure leaves all earlier results in the cache; the cache never reuses a `must_not`/`state_after`/`must_achieve`/`outline` result after the text changes.

### WCH — File watching (Phase 2)
**Owns:** `watch/**`.

**Implement:**
- `FileWatcher(targets: List<WatchTarget>, debounce: Duration = 1500.milliseconds)` exposing `changes(): Flow<Set<Path>>`, based on `java.nio.file.WatchService` (F29):
  - Recursive registration, including newly created directories, with include/exclude globs.
  - Coalesces bursts, such as atomic temp-file-then-rename saves and Neo's `.bak` writes.
  - On overflow, emits a whole-target rescan signal.
  - Cancellation closes the watch service.
- `PollingFileWatcher` with the same API, for network drives and deterministic tests.
- `ChangeRouter`: maps a changed-path set to chapter ids via `ManuscriptSource.affectedChapters` and the contract sources' watch targets. A contract file change re-verifies the chapters it declares.

**Tests:** temp directories with generous timeouts, plus deterministic tests via the polling implementation. The suite must not be flaky on Windows.

### EVL — Eval corpus & runner (Phase 2)
**Owns:** repo-root `eval/**` (corpus + README) and `ie.stu.arbiter.eval/**`. May download public-domain texts from gutenberg.org with `curl`. **No live LLM calls.**

**Implement:**
- The corpus per §7.
- `EvalRunner`: loads `case.yaml` files and builds sources via `ManuscriptSources`/`ContractSources` (fall back to Phase 1 minimal implementations where ING/CON pieces aren't on your branch yet, and note it). It runs any `ChapterVerifier` and scores against `expected.yaml`.
- `EvalReport`:
  - Per-case and per-category pass rate and a confusion matrix.
  - ERROR count and evidence-verified rate.
  - Timing and tokens; `--repeat` agreement rate for nondeterminism.
  - Rendered as text and JSON.
- Tests with `FakeLlmClient`.

### INT — Integrator (Phase 3)
1. Merge `v2-ingest`, `v2-contracts`, `v2-llm`, `v2-verify`, `v2-watch`, `v2-eval` into `v2`, in that order. Resolve conflicts and reconcile every `sharedFileChanges` request. Delete the Phase 1 stand-ins that the real implementations replace.
2. Build `project/ProjectLoader` (§3: discovery, validation, legacy synthesis, relative paths) and the `Arbiter` facade (F13, F32) that the CLI and future GUI share. It provides:
   - `chapters()`, `load(id)`, `contracts(chapter)`, `lint()`
   - `verify(ids, options): Flow<VerificationEvent>`
   - `watch(ids, options): Flow<…>`, using `FileWatcher` + `ChangeRouter`, re-verifying affected chapters and emitting per-run events
   - `doctor(): DoctorReport`, `close()`

   Config values such as timeout, reasoning, and strategy must actually flow through (F13).
3. End-to-end tests with `FakeLlmClient` over the eval corpus fixtures and the synthetic Neo library.

**Acceptance:** green build; the facade API is documented; no Phase 1 stand-ins remain unless still needed (record which).

### CLI — CLI, output & docs (Phase 3)
**Owns:** the `app/**` module, `README.md`, `CLAUDE.md`, `.claude/agents/*.md`, `docs/decisions/README.md` index, `docs/USER_GUIDE.md`.
1. Commands per §5, using the facade.
2. Progress to **stderr**, report to **stdout** (F08). `--format json` output must be valid JSON on its own.
3. Exit codes per §5 (F15). Clean error messages with no stack traces unless `--debug` (F14).
4. Text formatter for the new model:
   - Multiple evidence quotes, each marked verified or unverified.
   - ERROR status, cached marker, timings, summary with errors, warnings section.
   - Placeholder count reminder for Neo chapters.
5. JSON formatter including stats, warnings, and spans (F33).
6. **Docs:**
   - Rewrite `README.md` for writers: what it is, quick start for Neo, folder, and single-file setups, contract formats, backends, privacy (F39).
   - Update `CLAUDE.md` to the new architecture, correcting the model tag `gpt-oss:20b` and the jar path `app/build/libs/arbiter.jar`.
   - Update every `.claude/agents/*.md` definition to the new architecture and file paths, keeping each agent's purpose.
   - Rebuild the decisions index.
7. Live smoke test: one small eval case through `arbiter verify` against `gpt-oss:20b`. Report the output.

### REV-C, REV-S, RUN, FIX (Phases 4–5)
- **REV-C:** independent correctness review of `git diff main..v2` (bugs, races, resource leaks, Windows path issues, error handling). Read-only.
- **REV-S:** audits every acceptance criterion in §4 and every finding in §8. Runs commands to verify each, and reports anything missing or only partly done. Read-only.
- **RUN:** builds the jar and runs `arbiter eval` on the full corpus with `gpt-oss:20b`, once with `--repeat 2` where time allows.
  - If feasible, it also runs the baseline CLI from `main` on the same markdown/yaml cases for a before/after comparison. The baseline's JSON output is polluted by status lines, so strip them.
  - Returns a results report. Read-only apart from gitignored results.
- **FIX:** verifies and fixes confirmed review findings and audit gaps, adjusts prompts if the eval shows clear systematic failures (bumping `PROMPT_VERSION`), and adds `docs/eval/RESULTS.md` from RUN's report. Green build, commit.

---

## 5. CLI specification

```
arbiter [--config PATH] [--debug] [--quiet] <command>

  verify    [CHAPTER...] [--draft FILE --contracts FILE]
            [--format text|json] [--no-cache] [--problems-only] [--timings]
            [--fail-on never|violated|problems]
            [--backend ollama|openai-compatible|anthropic] [--model M] [--base-url U]
            [--strategy batched|single]
  watch     [CHAPTER...] [same output/backend options] [--debounce MS]
  chapters                                   list chapters (order, id, title, words, placeholders)
  show      CHAPTER [--notes] [--normalized] print exactly the text Arbiter sends (after ingest rules)
  contracts [CHAPTER...]                     list parsed contracts + lint warnings (no LLM)
  init      [--neo LIBRARY --book TITLE | --folder DIR | --file MANUSCRIPT] [--contracts-format md|yaml]
            scaffold arbiter.yaml and one contract stub per chapter
  doctor                                     check config, source, backend, model, context window
  eval      [CASE...] [--corpus DIR] [--repeat N] [--output DIR]
```
- **Chapter selectors:** chapter id, order number, or title (case-insensitive; ambiguous → error listing matches). No selector means all chapters.
- **Exit codes:**

  | Code | Meaning |
  |------|---------|
  | 0 | No results at or above `--fail-on` |
  | 1 | Contract problems |
  | 2 | Usage, config, or input error |
  | 3 | Backend unreachable, auth failure, or model missing |

  The default `--fail-on` is `problems` (any non-SATISFIED result, including ERROR).
- **Progress lines** go to stderr: `[3/15] must_occur[0] … satisfied (cached)`.
- **Watch** prints a compact delta per run: what changed status since the last run, plus the summary.

---

## 6. Format notes

### 6.1 Chapter text rendering
- Paragraphs are separated by a blank line.
- A scene break is its own paragraph `* * *`.
- Headings inside a chapter are their own paragraph.
- No trailing whitespace.
- Sections are contiguous spans of this text.

### 6.2 Contract formats
YAML (existing, with fixes) and the Markdown checklist (§4 CON). Both may contain a `chapter:` key or front matter in project mode.

### 6.3 Neo library format (observed on Neo, Windows, Nov 2026; confirm against source)
- **Library root:**
  - `library.json`, `_catalog.txt`, `Backups/neo-backup-YYYY-MM-DD.zip`
  - one `book-<id>/` folder per book
- **Book folder:**
  - `book.json` (+ `book.json.bak`)
  - `chapters/<chId>.html`
  - `snapshots/<UTC>-<kind>-<n>-<words>-<rand>/` (copies of changed chapters + `snapshot.json`)
  - `darlings.json`, `stickies.json`, `notes.html`, `outline.html`
- **`book.json` keys:**
  - `id`, `title`, `subtitle`, `series`, `author`, `wordGoal`, `created`, `modified`
  - `chapterOrder: [chId]`
  - `chapterTitles: {chId: title}` (may be missing; chapters auto-number)
  - `chapterKinds: {chId: kind}` (prologue/epilogue; may be absent)
  - `chapterNotes: {chId: text}`
  - `sectionNotes: {chId: [{id: "sec-…", text}]}`
  - `wordCount`, `dailyCounts`, `lastPosition`, `tabNames`
- **Chapter HTML:** a bare sequence of `<p>` elements, with no `<html>`/`<body>`.
  - `class=""` is a prose paragraph.
  - `class="ghost"` is an **outline-card note shown as a ghost paragraph. It is NOT prose and must be excluded.**
  - `class="scene-break"` is `***`.
  - `data-sec-id="sec-…"` gives section membership; `data-sec-brk` marks the section that starts after a break.
  - `<span class="ph-mark" data-sid="s-…" contenteditable="false">` is a placeholder (sticky note in `stickies.json`) and is excluded from text.
  - An empty chapter is `<p><br></p>`.
  - Inline formatting (`em`, `strong`, `i`, `b`) keeps its text.
- **Typing rules:** Neo converts to curly quotes, em dashes, and true ellipses as you type.

---

## 7. Evaluation corpus (EVL builds, RUN runs)

```
eval/
  README.md                 how cases work; how to add one; how to run `arbiter eval`
  corpus/<case>/
    case.yaml               name, description, tags, source (same schema as arbiter.yaml `source`), contract files
    chapter.md | neo-library/…
    contracts.yaml | contracts.md
    expected.yaml           "<contract path>": status | [acceptable, statuses]
    SOURCE.md               provenance: work, author, year, edition/ebook number, what was changed
```
Public-domain sources (Project Gutenberg plain-text UTF-8; strip the Gutenberg header/footer and licence boilerplate from the chapter text):

| Case | Text | Purpose |
|------|------|---------|
| `alice-ch01` | *Alice's Adventures in Wonderland*, Ch. I | short prose; markdown-checklist contracts |
| `alice-ch01-neo` | same text as a synthetic **Neo library** with outline cards, placeholders, and **misleading ghost notes** | ghost-leak trap; outline cards as contracts |
| `carol-stave1` | *A Christmas Carol*, Stave One (~7k words) | long chapter; opening-line contracts catch truncation (F01) |
| `pride-ch01` | *Pride and Prejudice*, Ch. 1 | dialogue; craft contracts |
| `pride-ch01-altered` | Ch. 1 with documented factual edits | defeats memorization; forces VIOLATED/NOT_FOUND from reading, not recall |
| `macbeth-1-3` | *Macbeth*, Act I Scene 3 | Shakespeare verse/drama format |

Each case has 10–15 contracts across categories, including:
- **Opening-dependent:** the first paragraph.
- **Ending-dependent:** `state_after`.
- **Memorization traps:** events from other chapters, expected `not_found`.
- **`must_not` both ways:** present (expected `violated`) and absent (expected `satisfied`).
- **Craft contracts:** with lenient acceptable sets.
- **Neo case:** outline-card contracts; at least one ghost note describes something that does not happen, so ghost-text leakage would flip it.

Expected verdicts must be defensible from the chapter text alone. When in doubt, allow a set.

---

## 8. Findings checklist (from the review of the prototype)

| # | Finding | Owner |
|---|---------|-------|
| F01 | Ollama `num_ctx` never set; prompts silently truncated at the server default (4096 here) | LLM |
| F02 | Temperature/seed not set (model default temp 1) → nondeterministic verdicts | LLM |
| F03 | Cache unsound for must_not / state_after / hook-style contracts | VER |
| F04 | Cache ineffective: paraphrased evidence never matches | VER |
| F05 | Cache not keyed on model / prompt version / draft | VER |
| F06 | Duplicate contract paths for list-of-maps items | CON |
| F07 | Mid-run failure loses all completed results (cache saved only at end) | VER |
| F08 | `--format json` polluted by status lines on stdout | CLI |
| F09 | must_not polarity (`not_found` misread as a problem) | VER |
| F10 | Parse failures masquerade as NOT_FOUND | VER |
| F11 | Unknown top-level keys silently become MUST_ACHIEVE | CON |
| F12 | Model presence not checked before running | LLM, CLI |
| F13 | `ArbiterConfig` unused; timeout not plumbed | FND, INT |
| F14 | Stack traces for user errors | CLI |
| F15 | Exit code doesn't reflect results | CLI |
| F16 | One LLM call per contract → batch | VER |
| F17 | No reasoning-effort control | LLM, VER |
| F18 | No structured output | LLM, VER |
| F19 | No progress output | VER, CLI |
| F20 | Evidence quotes not verified against the text | ING, VER |
| F21 | Rigid folder layout → ManuscriptSource abstraction | ING |
| F22 | Neo support: HTML, ghost paragraphs, placeholders, scene breaks, order | ING |
| F23 | Typographic normalization (quotes, dashes, ellipses, brackets, spaces) | ING |
| F24 | Custom ingest rules | ING |
| F25 | Markdown checklist contract format | CON |
| F26 | Neo outline cards as contracts | CON (+ING notes) |
| F27 | Stable chapter-id keyed contracts & cache | CON, VER |
| F28 | Arbiter never writes into the Neo library | ING, VER, INT |
| F29 | Watch mode | WCH, INT, CLI |
| F30 | Cloud backends: OpenAI-compatible + Anthropic | LLM |
| F31 | Nothing committed | ORC (done: `ed49f82`) |
| F32 | Duplicated verification loops / facade duplication | VER, INT |
| F33 | Cache/timing stats dropped from JSON | CLI |
| F34 | Prose fenced in backticks in the prompt | VER |
| F35 | Empty `utils` module | FND |
| F36 | Shadow beta, inline version | FND |
| F37 | Unused kotlinx-datetime | FND |
| F38 | jpackage hard-coded version | FND |
| F39 | README boilerplate; CLAUDE.md wrong tag/path; stale project agents | CLI |
| F40 | No tests for verifier / cache / Ollama client | all |
| F41 | No evaluation set | EVL, RUN |

---

## 9. Out of scope for this round (designed for, not built)
- **GUI** (Compose Multiplatform Desktop is the expected next step). §0.8 keeps the core ready for it.
- Scrivener projects; Google Docs.
- Cross-chapter continuity (feeding one chapter's `state_after` into the next).
- Inline contract annotations in prose; multiple draft versions per chapter.
- Native-image distribution; publishing; pushing to a remote.
