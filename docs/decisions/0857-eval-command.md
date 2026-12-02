# 0857. The `arbiter eval` command

- Status: Proposed
- Date: 2026-12-01
- Workstream: CLI

## Context
The eval corpus and runner (decisions 0700–0706) need a command. Each case has its own `arbiter.yaml` for its source. The model settings under test must be the same for every case, and must come from somewhere.

## Decision
- **Cases:** `EvalCorpus.loadAll(--corpus, CASE...)` loads the cases. `--corpus` defaults to `eval/corpus`, relative to the working folder. Unknown case names exit 2.
- **Model settings**, in increasing priority:
  1. the defaults (Ollama, `gpt-oss:20b`);
  2. the `llm` and `verify` sections of the file given with `--config`, if any;
  3. `--strategy` and the model options.

  A case's own `arbiter.yaml` decides only its source and contracts.
- **The run:** the backend's `health()` is checked first (exit 3 if not ready). The runner is `EvalRunner(DefaultChapterVerifier(client, cache = null, …))` with `useCache = false` and `--repeat N`, so every trial asks the model.
- **Output:**
  - `EvalReportFormat.text` or `json` goes to stdout; `--show-passing` lists passing trials too.
  - Progress goes to stderr: each case's pass count, and an abort message.
  - `--output DIR` also writes `report.json` and `report.txt`, the text with passing trials.
- **Exit status:**
  - 0 when the eval ran, whatever the pass rate;
  - 2 when a case could not be loaded;
  - 3 when the backend was unavailable or the runner aborted.

## Alternatives considered
- **Use each case's `llm` section.** Comparing models would then need every case edited.
- **Exit 1 below a pass-rate threshold.** There is no agreed threshold yet, so the report stays informational.

## Consequences
Comparing two models is two commands, for example `arbiter eval --model gpt-oss:20b --output a` and `arbiter eval --model other --output b`.
