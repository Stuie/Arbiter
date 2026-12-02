# 0915. Contracts of an unwritten chapter are SKIPPED, not sent to the model

- Status: Proposed
- Date: 2026-12-02
- Workstream: FIX

## Context
Writers plan ahead: a Neo book or a chapter folder often has contracts, or outline cards, for chapters with no prose yet. v2 still sent those contracts to the model with an empty chapter. The model answered "not addressed", and each one was reported as NOT FOUND. That cost a model call per chapter, counted as a problem, failed the run (exit 1) and buried the real failures. The owner asked for "skipped (e.g. unwritten chapter)" to be shown apart from passes and failures.

## Decision
- **New status:** `VerificationStatus.SKIPPED` means "not checked: the chapter has no text yet".
  - Severity: between SATISFIED and PARTIAL (`SATISFIED 0, SKIPPED 1, PARTIAL 2, NOT_FOUND 3, VIOLATED 4, ERROR 5`).
  - Confidence: LOW. No evidence.
  - Note: "Not checked: the chapter has no text yet."
- **When:** in `VerificationRun`, a chapter whose text is blank once loaded gets a SKIPPED result for every contract. Whitespace counts as blank; ghost text and placeholder notes are already removed. There is no model call and nothing is cached, so the contracts are checked as soon as the chapter has text.
- **Not a problem:**
  - `isProblem` is false for SKIPPED;
  - `VerificationSummary` counts it in a new `skipped` field;
  - `problems` = total − satisfied − skipped;
  - no `fail_on` threshold fails on it.
- **Eval:** `expected.yaml` cannot ask for `skipped`, as with `error`. Eval scoring treats SKIPPED like ERROR: never the expected verdict.
- **Output:** text shows it in yellow (decision 0914). JSON shows `"status": "SKIPPED"` and `summary.skipped`.

## Alternatives considered
- **Leave out unwritten chapters' contracts entirely.** The writer would no longer see what a planned chapter still has to do. A yellow SKIPPED line keeps it in view without calling it a failure.
- **Skip in the CLI only.** Every front end (a future GUI, JSON consumers) would have to repeat the rule. The core also saves the model call.
- **Treat a very short chapter as unwritten too** (say under 50 words). Any threshold would misjudge a real short scene or epigraph. A chapter with any text is checked.

## Consequences
- Consumers of the JSON report that switch over every status must handle `SKIPPED`. Old reports and cache files contain no SKIPPED values, so they still read.
- A chapter Arbiter reads as empty because of an ingest problem would be skipped rather than flagged. The ingest warning ("has no prose yet") still appears in JSON and with `--verbose`.
