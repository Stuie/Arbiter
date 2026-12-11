# Arbiter

A command-line tool that checks whether prose chapters fulfil their narrative contracts.

## Purpose

Arbiter reads a manuscript (a Neo library, a folder of chapter folders, one Markdown/text file per chapter, or one Markdown/text/Word manuscript split at its headings), reads each chapter's contracts (Markdown checklists or YAML), and asks a language model whether the prose satisfies each one. It reports a status, a confidence, the quoted evidence (each quote checked against the text), and notes.

Arbiter is not authoritative. It flags confidence and shows evidence; the author decides.

Writers' documentation: [README.md](README.md), [docs/USER_GUIDE.md](docs/USER_GUIDE.md) and the `arbiter help` topics. Developers adding a format or tool: [docs/INTEGRATING.md](docs/INTEGRATING.md). Design decisions: [docs/decisions/](docs/decisions/README.md). The v2 plan and findings (F01–F41): [docs/plan/IMPROVEMENT_PLAN.md](docs/plan/IMPROVEMENT_PLAN.md). Live evaluation results: [docs/eval/RESULTS.md](docs/eval/RESULTS.md).

## Ground rules

- **Never read, copy or modify the owner's real Neo data** (`~/Documents/NEO Library`, `%APPDATA%\NEO`). Tests and evals use the synthetic libraries in `arbiter-core/src/test/resources/ingest/neo-library/` and `eval/corpus/alice-ch01-neo/neo-library/`.
- **Sources are read-only.** No code opens a manuscript or Neo file for writing. The cache never goes inside a Neo library (decision 0803), and `arbiter init` refuses to write there.
- **Never pull, delete, copy or reconfigure Ollama models**, and never change Ollama's settings. Live model runs happen through `arbiter verify`, `arbiter eval` and the few live tests gated behind `./gradlew test -Parbiter.liveLlm=true`; a plain `./gradlew build` never calls a model.
- **The core never prints.** Nothing under `arbiter-core/src/main` calls `println`, `System.out` or `System.err`. It reports through return values, `Flow` events, warnings and exceptions. Only the `app` module writes to the console.
- **API keys come only from environment variables** (decision 0010). They are never written to config, cache, reports or logs.
- **Record non-obvious choices** as `docs/decisions/NNNN-title.md` (template and number ranges in the index), with status Proposed.

## Technical stack

- Kotlin 2.2 on the JVM, toolchain 21. Gradle with the Kotlin DSL, a version catalog (`gradle/libs.versions.toml`) and convention plugins in `buildSrc` (`kotlin-jvm`, and `arbiter-bundles` for the per-platform bundles).
- kotlinx-serialization (JSON), kotlinx-coroutines (`Flow` for progress and watch events), kaml (YAML), Ktor client CIO (HTTP), jsoup (Neo HTML and `.docx` XML).
- Clikt 5 (with Mordant) for the CLI. The Shadow plugin builds one fat jar.

## Modules and packages

```
arbiter-core/                      the library; no console I/O
  src/main/kotlin/ie/stu/arbiter/
    Arbiter.kt                     facade: open(project), chapters, load, contracts, lint, verify, watch, doctor, health, close
    ChapterSelectors.kt            selectChapters: id, order number or title
    Doctor.kt, DoctorReport.kt     setup checks (decision 0806)
    WatchEvent.kt                  watch-mode events (decision 0805)
    ArbiterExceptions.kt           ArbiterException hierarchy; isBackendUnavailable
    project/                       ProjectConfig (arbiter.yaml), ProjectConfigParser, ProjectLoader, IngestConfig, NeoLibraryGuard
    ingest/                        ManuscriptSource implementations: SingleFile, Folder, MarkdownManuscript, DocxManuscript, NeoLibrary
      pipeline/                    IngestPipeline, presets, rules, ChapterSplitter, block extraction, note anchors
      neo/  docx/                  Neo library/book/chapter readers; .docx reader
    contracts/                     YAML and Markdown parsers, contracts directory, folder files, outline cards, merger, linter, BookFileReader
    book/                          book files (decisions 1000–1099): ChapterSelection, BookSyntax, Book model, BookMetrics (counting),
                                   BookPlanner (derived book./continuity. contracts per chapter), BookAggregator (combines shares)
    steps/                         comparisons in steps (decisions 1009–1011): Requirement/Split, notes/decide/confirm prompts,
                                   StepRunner, StepCache (.arbiter/cache/steps), Requirements (see and across)
    model/                         Contract (+ Comparison), ContractPath, VerificationResult, Evidence, TextSpan, ChapterVerificationReport
    text/                          TypographicNormalizer, TolerantQuoteLocator, ApproximateMatcher
    verifier/                      DefaultChapterVerifier, BatchPlanner, PromptBuilder (PROMPT_VERSION), ResponseParser, EvidenceVerifier, VerificationEvent
    llm/                           LlmClient; OllamaClient, OpenAiCompatibleClient, AnthropicClient; LlmClients.create; retries, context sizing, token estimates
    cache/                         ChapterCache, CachePolicy, JsonDirectoryCacheStore (.arbiter/cache)
    watch/                         FileWatcher (native and polling), debounce, ChangeRouter
    eval/                          EvalCorpus, EvalRunner, scoring, EvalReportFormat
  src/testFixtures/kotlin/ie/stu/arbiter/testing/
                                   FakeLlmClient, TestChapters, TestContracts, TestReports
app/                               the CLI
  src/main/kotlin/ie/stu/arbiter/cli/
    App.kt                         main: stream charsets, CliEnvironment.system(), ArbiterCli.execute, exit code
    ArbiterCli.kt                  root command and global options (--config, --debug, --quiet, --verbose, --version)
    ArbiterCommand.kt              base class: project loading, pre-flight health check, error -> message + exit code, "See also" epilog
    ArbiterHelpFormatter.kt        keeps help epilogs as written (topic lists, columns)
    CliEnvironment.kt              injectable working dir, LLM factory, ProjectLoader, watcher factory, clock (for tests)
    Console.kt, ExitCodes.kt, Options.kt, Placeholders.kt, WindowsConsole.kt (ANSI on Windows consoles)
    commands/                      verify, watch, chapters, show, contracts, init, doctor, eval, help
    help/HelpTopics.kt             the help topics: names, aliases, loading, @include of examples
  src/main/resources/help/         topic texts (contracts, book, writing, agents, sources, ingest, config, report,
                                   integrate) and examples/ (contract files and arbiter.yaml, tested)
    output/                        TextFormatter, Style (colours), Words, JsonOutput, ProgressPrinter, WatchPrinter, EvalProgress, TextFolding, VerifyRun
eval/corpus/                       public-domain evaluation cases (each an Arbiter project with expected.yaml)
docs/                              USER_GUIDE.md, INTEGRATING.md, decisions/, plan/
```

### How a run flows

1. `ProjectLoader.load(dir)` finds `arbiter.yaml` by walking up from the working folder. Without one, it accepts a legacy `draft.md` + `contracts.yaml` pair or a `chapters/NN/` folder (decision 0802). It returns a `Project` with absolute paths, the cache folder and warnings.
2. `Arbiter.open(project)` builds:
   - the `ManuscriptSource` (`ManuscriptSources.create`);
   - the composite `ContractSource` (contracts directory, per-folder files, outline cards, linter);
   - the cache;
   - the LLM client, created lazily through `LlmClients.create(LlmConfig)`.
3. `verify(ids, options)` returns a `Flow<VerificationEvent>`. For each chapter, it:
   1. loads the `ManuscriptChapter`: clean text, sections, notes and warnings;
   2. reads its `ContractSet`;
   3. reuses cached results where the policy allows;
   4. batches the rest by category tier (`BatchPlanner`);
   5. builds the prompt (`PromptBuilder`, prompt v2), calls the model with a JSON schema, parses the reply (`ResponseParser`), and locates every quote in the text (`EvidenceVerifier` with `TolerantQuoteLocator`);
   6. reads each PARTIAL or VIOLATED verdict again at the next seed, and a third time when the two disagree (`Readings`, `verify.recheck`, decision 0504);
   7. emits `Completed` with a `ChapterVerificationReport`.
4. The CLI prints progress to stderr and the report (text or JSON) to stdout, and exits 0/1/2/3 (decisions 0009, 0853). Text output is coloured on a terminal (`--color`, `Style`, decision 0914).

### Contract model

- **Categories:** `must_establish`, `must_occur`, `must_achieve`, `must_not`, `state_after`, `outline` (from Neo outline cards), `canon` (a fact no chapter may contradict; negative polarity like `must_not`, decision 1007) and `across` (book files only; compared over chapters, decision 1011). Every leaf string is one contract.
- **Comparisons** (decisions 1009–1011): a chapter contract with `see` and every `across` item are checked by `StepRunner` in steps (notes per chapter, decide from notes, confirm a problem), never in the chapter's batches, never with two chapters in one call. `see` results join their chapter's report; `across` results are in the Book section.
- **Book files** (`book: true` in a contracts-directory file, decision 1001) hold targets, groups and placed book contracts. They apply to no chapter; `Arbiter.book(final)` returns the `BookReport` shown after the chapters (decision 1000).
- **Book contracts ride in chapter batches** (decision 1006): `runChapter` adds each chapter's derived `book.`/`continuity.` contracts to its set, then splits them out of the report; `book()` combines them. The model never reads more than one chapter per call.
- **Paths:** the category key, a segment per map key and `[i]` per list item: `must_occur[1]`, `must_establish.protagonist[0].name`, `outline.sec-…` (decision 0300).
- **Statuses** (`VerificationStatus`): `SATISFIED`, `PARTIAL`, `NOT_FOUND`, `VIOLATED`, `ERROR`, and `SKIPPED` (the chapter has no text yet; never sent to the model, never a problem; decision 0915). For `must_not`, satisfied means the anti-pattern is absent.
- **Confidence:** `HIGH`, `MEDIUM`, `LOW`. Confidence is lowered when no quote is found in the text.
- **Evidence:** a list per result. Each quote is marked `verified`, and carries a `TextSpan` when it was found.

## Model backends

- Default: Ollama at `http://127.0.0.1:11434`, model **`gpt-oss:20b`**, `POST /api/chat` with a JSON-schema `format`, temperature 1.0, seed 42 (temperature 0 makes gpt-oss's reasoning loop; decision 0909). The context window is sized per request, and reasoning effort is set per contract tier (decisions 0004, 0400–0407).
- `openai-compatible` (`/v1/chat/completions`; OpenAI, LM Studio, llama.cpp, vLLM, OpenRouter) and `anthropic` (Messages API, default `claude-opus-5-5`) are opt-in through `llm.backend` (decisions 0408–0410).
- Check that Ollama is up: `curl http://127.0.0.1:11434/api/tags`, or `arbiter doctor`.

## Building and running

```bash
./gradlew build                    # compile, all tests, and the fat jar
./gradlew :app:bundle              # this machine's bundle: Arbiter with its own Java runtime (decision 0106)
./gradlew :app:bundleAll           # every bundle this machine can build (the Windows one only on Windows x64)
./gradlew :app:test                # CLI tests only
./gradlew :arbiter-core:test       # core tests only
java -jar app/build/libs/arbiter.jar --help
```

GitHub Actions runs `./gradlew build` on Linux and Windows for every push (`.github/workflows/build.yml`, decision 0107). `main` is protected: it takes only commits on which both jobs passed, so it changes through a pull request or a fast-forward, never a local merge commit. Push only when asked, and check a build locally first. CI restores Gradle's build cache, so a test that reads a file outside its module must declare it as an input of its `test` task (see `app/build.gradle.kts`), or an edit to that file alone won't rerun it.

Bundles are archives in `app/build/bundles/` (`arbiter-<version>-<platform>.tar.gz`, `.zip` for Windows). Their first build downloads checked Temurin jmods, about 80 MB per platform, into `~/.gradle/caches/arbiter-bundles/`; `./gradlew build` builds no bundle and downloads nothing.

The fat jar is **`app/build/libs/arbiter.jar`** (`./gradlew :app:shadowJar`). Try it on an eval case:

```bash
cd eval/corpus/pride-ch01
java -jar ../../../app/build/libs/arbiter.jar doctor
java -jar ../../../app/build/libs/arbiter.jar verify
java -jar ../../../app/build/libs/arbiter.jar verify --format json > /tmp/report.json
```

CLI commands: `verify`, `watch`, `chapters`, `show`, `contracts`, `init`, `doctor`, `eval`, `help`. See `docs/USER_GUIDE.md`, `arbiter help` and `arbiter <command> --help`.

## Development guidelines

- **Keep verification logic in `arbiter-core`, and I/O and presentation in `app`.** The core exposes data classes, `Flow`s and exceptions. A future GUI should need nothing from `app`.
- **Tests never call a real model** (except `@EnabledIfSystemProperty(named = "arbiter.liveLlm", …)` tests, run only with `-Parbiter.liveLlm=true`).
  - Use `FakeLlmClient` (testFixtures). It records requests and answers with a scripted reply or a `respondWith { request -> … }` function. Replies use the prompt-v2 format `{"results":[{"id":"c1","quotes":[…],"verdict":"fully_met|partially_met|not_addressed|contradicted","confidence":"high","note":""}]}`; must_not uses `present|borderline|absent`.
  - CLI tests use Clikt's `test()` with a `CliEnvironment` that injects the fake model, a `ProjectLoader` with a temporary fallback cache root, and a scripted file watcher (see `app/src/test/.../CliTestSupport.kt`).
- **Documentation changes:** a change to a contract format, source, preset, rule, setting or output updates the help topics (`app/src/main/resources/help/`), the README and the user guide together. `HelpTopicsTest` and `DocsExamplesTest` parse every example in them and fail on any warning (decision 0860). Topic lines are at most 78 columns.
- **Prompt changes:** bump `PromptBuilder.PROMPT_VERSION`, which invalidates cached results, and measure with `arbiter eval` on the corpus.
- **Errors:**
  - Throw the specific `ArbiterException` subtype, with a message written for the author.
  - `isBackendUnavailable` drives exit code 3.
  - The CLI shows stack traces only with `--debug`.
- **Output streams:** reports on stdout, everything else on stderr. `--format json` stdout must parse on its own.
- **Windows matters:** paths with spaces and backslashes, CRLF, console code pages (decision 0852), and file-watcher behaviour.
- **Commits:** on the working branch, never on `main`, never pushed by agents.

## Future considerations (not in scope now)

- A GUI on top of the core facade (decision 0012).
- Inline annotations in drafts that mark where a contract is fulfilled.
- Continuity checks across chapters using `state_after`.
- Scrivener and Google Docs sources (decision 0013).
