# 1004. Arbiter counts; the model never does

- Status: Accepted
- Date: 2026-12-05
- Workstream: BKC

## Context
Word counts, chapter counts and phrase limits are the commonest whole-book requirements. Language models count badly, and these checks should be exact, instant and free.

## Decision
- **Targets** in a book file: `words` (whole book), `chapters`, `chapter words` (each chapter), and quoted phrases (uses in the whole book). Each is a `CountRange` with an optional minimum and maximum, written `80,000 to 95,000`, `80k-95k`, `..6000`, `at most 10`, `at least 2,000`, `22`, and similar.
- **Words** are `ManuscriptChapter.wordCount`, the same count `arbiter chapters` shows (ghost text and placeholders removed). An unwritten chapter counts 0.
- **The chapter count counts chapters of kind *chapter*.** Prologues, epilogues and other kinds are counted and shown beside it ("14 of 20–24 chapters plus a prologue"), not in it.
- **Phrases** are matched in the typographically normalized text (decision 0007): case, curly quotes, dashes and runs of spaces are ignored, and only whole words match (`a beat` does not match `a beaten path`). An over-limit result lists the chapters that use the phrase most.
- **Chapter words** fail per chapter: the result names each chapter over the maximum (and, with `--final`, under the minimum).
- `arbiter chapters` shows the total against the words target.

## Alternatives considered
- **Ask the model.** Slow, costly and wrong often enough to undermine trust in every other result.
- **Count prologues as chapters.** Most writers' "24 chapters" excludes them; showing them beside the count keeps both readings visible.
- **Neo's `wordGoal`.** Its meaning is not yet confirmed against Neo's source; the book file is explicit.

## Consequences
- A phrase target with no letters or digits is rejected with a warning.
- Counting is per run over every chapter; for very long books it reads every chapter once (already the case for `arbiter chapters`).
