# Decision records

Every non-obvious choice made while building Arbiter v2 is recorded here so the project owner can validate it. Records start as **Proposed**. The owner marks each **Accepted**, **Rejected**, or **Superseded by NNNN**.

## Number ranges

| Range | Workstream |
|-------|------------|
| 0001–0099 | Orchestrator |
| 0100–0199 | Foundation |
| 0200–0299 | Ingest, rules and normalization |
| 0300–0399 | Contracts |
| 0400–0499 | LLM backends |
| 0500–0599 | Verification and cache |
| 0600–0699 | Watching |
| 0700–0799 | Eval |
| 0800–0849 | Integration |
| 0850–0899 | CLI and docs |
| 0900–0999 | Fixes |
| 1000–1099 | Book contracts and cross-chapter checks (BKC) |

## Template

```markdown
# NNNN. Title

- Status: Proposed
- Date: YYYY-MM-DD
- Workstream: XXX

## Context
Why a choice was needed (1–4 sentences).

## Decision
What we chose, stated so someone can check the code against it.

## Alternatives considered
- Option: why not.

## Consequences
What this makes easier or harder; what to revisit.
```

## Index

<!-- Rebuilt by the CLI/docs workstream from each record's title, workstream and status line. -->
113 records.

| # | Title | Workstream | Status |
|---|-------|------------|--------|
| [0001](0001-decision-records.md) | Decisions are recorded and await owner validation | ORC | Proposed |
| [0002](0002-git-workflow.md) | Git workflow for v2 | ORC | Proposed |
| [0003](0003-project-config.md) | Optional arbiter.yaml project config; legacy mode kept | ORC | Proposed |
| [0004](0004-llm-defaults.md) | LLM defaults | ORC | Proposed |
| [0005](0005-batched-verification.md) | Batched verification by default | ORC | Proposed |
| [0006](0006-neo-integration.md) | Neo integration is read-only, strips ghost text, uses outline cards | ORC | Proposed |
| [0007](0007-normalization-for-matching.md) | Normalize typography for matching only | ORC | Proposed |
| [0008](0008-cache-v2.md) | Cache v2 location, format and reuse policy | ORC | Proposed |
| [0009](0009-cli-output-exit-codes.md) | CLI output streams and exit codes | ORC | Proposed |
| [0010](0010-api-keys-from-env.md) | API keys only from environment variables | ORC | Proposed |
| [0011](0011-eval-corpus.md) | Public-domain evaluation corpus; live evals outside the unit tests | ORC | Proposed |
| [0012](0012-gui-ready-core.md) | GUI deferred; core built GUI-ready | ORC | Proposed |
| [0013](0013-source-formats.md) | Source formats in scope | ORC | Proposed |
| [0014](0014-agent-team.md) | Implementation by a team of Opus agents | ORC | Proposed |
| [0100](0100-build-hygiene-and-versions.md) | Build hygiene and dependency versions for v2 | FND | Proposed |
| [0101](0101-shared-type-deviations.md) | Shared types: deviations from the plan sketches | FND | Proposed |
| [0102](0102-phase1-stand-ins-and-legacy-path.md) | Phase 1 stand-ins; the v1 verifier and cache are bypassed | FND | Proposed |
| [0103](0103-chapter-text-and-ids.md) | Chapter text, section and id invariants | FND | Proposed |
| [0104](0104-error-semantics.md) | Error semantics across sources, contracts, LLM and verifier | FND | Proposed |
| [0105](0105-project-config-parsing.md) | arbiter.yaml parsing and validation rules | FND | Proposed |
| [0106](0106-bundles-with-their-own-runtime.md) | Bundles: Arbiter with its own Java runtime, one archive per platform | FND | Proposed |
| [0107](0107-build-on-every-push.md) | Every push is built and tested on Linux and Windows, and main takes only passing commits | FND | Proposed |
| [0200](0200-neo-library-reading.md) | Reading Neo libraries: format as confirmed in Neo's source, screenplays refused | ING | Proposed |
| [0201](0201-ingest-pipeline-and-rendering.md) | Ingest pipeline: blocks, rule semantics, note anchors and rendering | ING | Proposed |
| [0202](0202-ingest-presets.md) | Ingest presets | ING | Proposed |
| [0203](0203-manuscript-splitting-ids-titles.md) | Splitting single-file manuscripts; chapter ids and titles | ING | Proposed |
| [0204](0204-typographic-normalizer.md) | TypographicNormalizer mapping | ING | Proposed |
| [0205](0205-quote-locator-thresholds.md) | TolerantQuoteLocator strategies and thresholds | ING | Proposed |
| [0206](0206-docx-reading.md) | Reading .docx without Apache POI | ING | Proposed |
| [0207](0207-file-folder-sources-and-stand-ins.md) | File and folder sources; ManuscriptSources; Phase 1 text stand-ins kept | ING | Proposed |
| [0300](0300-contract-paths-and-uniqueness.md) | Contract paths: indexed list items, normalized keys, enforced uniqueness | CON | Proposed |
| [0301](0301-yaml-contract-parsing.md) | YAML contract parsing: keys, empty values, errors | CON | Proposed |
| [0302](0302-markdown-checklist-format.md) | Markdown checklist contract format | CON | Proposed |
| [0303](0303-contracts-directory-and-chapter-declarations.md) | Contracts directory and chapter declarations | CON | Proposed |
| [0304](0304-folder-source-contract-files.md) | Contract files inside chapter folders | CON | Proposed |
| [0305](0305-outline-cards-as-contracts.md) | Outline cards as contracts | CON | Proposed |
| [0306](0306-composite-source-and-contract-linter.md) | Composite contract source and the contract linter | CON | Proposed |
| [0307](0307-legacy-single-contracts-file.md) | Legacy single contracts file | CON | Proposed |
| [0400](0400-ollama-format-and-think-probe.md) | Ollama probe (a): `format` and `think` work together on gpt-oss:20b | LLM | Proposed |
| [0401](0401-ollama-prompt-count-and-truncation-probe.md) | Ollama probe (b): prompt_eval_count, the prompt cache, silent truncation and reloads | LLM | Proposed |
| [0402](0402-gpt-oss-vram-fit-probe.md) | Ollama probe (c): gpt-oss:20b fits in VRAM up to num_ctx 65536 | LLM | Proposed |
| [0403](0403-ollama-context-window-sizing.md) | Ollama context window: always explicit, auto-sized, never shrinking | LLM | Proposed |
| [0404](0404-conservative-token-estimator.md) | Conservative token estimator by character class | LLM | Proposed |
| [0405](0405-ollama-reasoning-mapping.md) | Mapping reasoning effort to Ollama's `think` | LLM | Proposed |
| [0406](0406-llm-retries-and-timeouts.md) | Retries, backoff and timeouts for all LLM clients | LLM | Proposed |
| [0407](0407-ollama-keep-alive.md) | Ollama `keep_alive` of 10 minutes | LLM | Proposed |
| [0408](0408-openai-compatible-client.md) | OpenAI-compatible client: one dialect, learned from 400 replies | LLM | Proposed |
| [0409](0409-api-key-env-per-host.md) | Default API-key variables apply only to the provider's own host | LLM | Proposed |
| [0410](0410-anthropic-client.md) | Anthropic client: raw Messages API over Ktor, default model claude-opus-5-5 | LLM | Proposed |
| [0500](0500-verification-engine-batching-and-retries.md) | Verification engine: batching, retries and output budgets | VER | Proposed |
| [0501](0501-prompt-v2-and-reply-format.md) | Prompt v2 and the reply format | VER | Proposed |
| [0502](0502-evidence-verification.md) | Evidence verification and confidence downgrade | VER | Proposed |
| [0503](0503-cache-v2-implementation.md) | Cache v2: file format, saving, pruning and policy details | VER | Proposed |
| [0504](0504-second-readings-of-problem-verdicts.md) | Partial and violated verdicts are read a second time, and a third when the two disagree | VER | Proposed |
| [0600](0600-watcher-api.md) | Watcher API: `FileWatcher` emits `FileChanges` with an explicit rescan signal | WCH | Proposed |
| [0601](0601-debounce-and-coalescing.md) | Debouncing and coalescing rules | WCH | Proposed |
| [0602](0602-native-watch-registration.md) | Native watcher: registration strategy and failure handling | WCH | Proposed |
| [0603](0603-change-routing.md) | Change routing: `AffectedChapters` and when it means "everything" | WCH | Proposed |
| [0604](0604-polling-watcher-and-tests.md) | Polling watcher semantics and a deterministic test strategy | WCH | Proposed |
| [0700](0700-eval-case-layout.md) | Each eval case is an Arbiter project plus a small case.yaml | EVL | Proposed |
| [0701](0701-expected-verdicts-format.md) | expected.yaml format, tag vocabulary and contract-path assumptions | EVL | Proposed |
| [0702](0702-eval-scoring-and-metrics.md) | Eval scoring, metrics and run policy | EVL | Proposed |
| [0703](0703-gutenberg-text-preparation.md) | Preparing Project Gutenberg texts for the corpus | EVL | Proposed |
| [0704](0704-synthetic-neo-fixture.md) | Design of the synthetic Neo library fixture | EVL | Proposed |
| [0705](0705-altered-pride-and-prejudice.md) | The altered Pride and Prejudice chapter | EVL | Proposed |
| [0706](0706-eval-stand-ins-and-source-seam.md) | Running the eval before ING and CON are merged | EVL | Proposed |
| [0707](0707-book-cases-in-the-eval.md) | Book cases in the eval: scoped verdicts, every share scored, comparisons measured | EVL | Proposed |
| [0800](0800-phase-1-stand-ins-removed.md) | Phase 1 stand-ins are removed; three Phase 1 pieces stay on purpose | INT | Proposed |
| [0801](0801-short-wrapped-quotes-not-searched.md) | A quote that is only a few characters inside quotation marks is not searched | INT | Proposed |
| [0802](0802-project-discovery-and-legacy-synthesis.md) | How a project is found, and how legacy layouts become projects | INT | Proposed |
| [0803](0803-cache-never-inside-neo-library.md) | The cache never lives inside a Neo library | INT | Proposed |
| [0804](0804-arbiter-facade.md) | The Arbiter facade: opening a project, lazy model client, run semantics | INT | Proposed |
| [0805](0805-watch-runs-and-events.md) | Watch mode: runs, routing and events | INT | Proposed |
| [0806](0806-doctor-checks.md) | What `doctor` checks, and how it reports | INT | Proposed |
| [0850](0850-cli-structure-and-global-options.md) | CLI structure, global options and what every command does first | CLI | Proposed |
| [0851](0851-report-output-formats.md) | Text and JSON report layout | CLI | Proposed |
| [0852](0852-console-encoding.md) | Character encoding of stdout and stderr | CLI | Proposed |
| [0853](0853-exit-code-details.md) | Exit-code details beyond decision 0009 | CLI | Proposed |
| [0854](0854-backend-overrides.md) | Command-line backend overrides | CLI | Proposed |
| [0855](0855-watch-output.md) | What `arbiter watch` prints, and how it stops | CLI | Proposed |
| [0856](0856-init-scaffolding.md) | How `arbiter init` scaffolds a project | CLI | Proposed |
| [0857](0857-eval-command.md) | The `arbiter eval` command | CLI | Proposed |
| [0858](0858-doctor-without-a-project.md) | `doctor` without a usable project | CLI | Proposed |
| [0859](0859-inspection-commands.md) | `chapters`, `show` and `contracts` | CLI | Proposed |
| [0860](0860-help-topics.md) | Help topics in the CLI, with tested examples | CLI | Proposed |
| [0900](0900-folder-contracts-share-the-chapters-root.md) | Folder contracts use the same chapters root as the folder source | FIX | Proposed |
| [0901](0901-watch-routing-remembers-what-it-routed.md) | Watch routing compares against what it last routed, not the last scan | FIX | Proposed |
| [0902](0902-docx-titles-and-empty-headings.md) | Chapter titles are cleaned like the text, and empty headings start no chapter | FIX | Proposed |
| [0903](0903-replace-rules-validated-at-load.md) | A replace rule's replacement is checked when the project loads | FIX | Proposed |
| [0904](0904-config-parse-messages.md) | Unknown keys inside a section, and a byte-order mark | FIX | Proposed |
| [0905](0905-outline-card-override-is-info.md) | A contract file overriding an outline card is a note, not an error | FIX | Proposed |
| [0906](0906-openai-adaptations-remembered-on-success.md) | OpenAI-compatible adaptations: only for unsupported fields, kept only after success | FIX | Proposed |
| [0907](0907-no-command-exits-2.md) | `arbiter` with no command exits 2 | FIX | Proposed |
| [0908](0908-verify-json-on-early-stop.md) | `verify --format json` always prints one JSON document | FIX | Proposed |
| [0909](0909-default-temperature-1.md) | Default temperature 1.0 | FIX | Proposed |
| [0910](0910-truncation-retry-and-batch-split.md) | A cut-off reply is retried with a new seed, then split into single calls | FIX | Proposed |
| [0911](0911-evidence-rules-after-first-eval.md) | Unquoted contradictions, ellipsis-joined quotes and quotes that are not from the text | FIX | Proposed |
| [0912](0912-prompt-v2-1.md) | Prompt v2.1 | FIX | Proposed |
| [0913](0913-two-eval-expectations-widened.md) | Two eval expectations widened to accept partial | FIX | Proposed |
| [0914](0914-quieter-coloured-output.md) | Quieter, coloured text output, and a watch view that shows what changed | FIX | Proposed |
| [0915](0915-skipped-unwritten-chapters.md) | Contracts of an unwritten chapter are SKIPPED, not sent to the model | FIX | Proposed |
| [1000](1000-book-section.md) | Book results get their own section of the report | BKC | Accepted |
| [1001](1001-book-files.md) | Book contracts live in contract files marked `book: true` | BKC | Accepted |
| [1002](1002-chapter-selections.md) | How book files name chapters | BKC | Accepted |
| [1003](1003-placement-grammar.md) | Placement grammar | BKC | Accepted |
| [1004](1004-arbiter-counts.md) | Arbiter counts; the model never does | BKC | Accepted |
| [1005](1005-final-runs.md) | Minimums are progress while drafting; `--final` makes them requirements | BKC | Accepted |
| [1006](1006-placement-checked-per-chapter.md) | Book contracts are checked one chapter at a time, then combined | BKC | Accepted |
| [1007](1007-canon-category.md) | A `canon` category for established facts | BKC | Accepted |
| [1008](1008-continuity-opt-in.md) | Continuity from `state_after` is opt-in and uses the canon question | BKC | Accepted |
| [1009](1009-comparisons-in-steps.md) | Comparisons run in steps: split, notes, decide, confirm | BKC | Accepted |
| [1010](1010-see-references.md) | `see` makes a chapter contract a two-round comparison | BKC | Accepted |
| [1011](1011-across-category.md) | An `across` category in book files for comparisons over many chapters | BKC | Accepted |
