# 0707. Book cases in the eval

- Status: Proposed
- Date: 2026-12-06
- Workstream: EVL

## Context
The book-contracts plan (B5, C6) needs an eval case for book files, canon, continuity and comparisons. Until now the eval verified one chapter per case through a `ChapterVerifier`, and scored results by contract path. Book results do not fit that model:
- a book contract's result comes from combining every chapter's share;
- `see` and `across` comparisons call the model directly in steps, not through the verifier;
- the same derived path (`book.canon[0]`) exists in every chapter.

## Decision
- **A book case is marked `book: true` in `case.yaml`.** It takes no `chapter:`. With `final: true`, the Book section is computed as with `arbiter verify --final`.
- **It runs as `arbiter verify` does in the case folder.** `EvalRunner` builds an `Arbiter` facade over the case's sources with the eval's verifier and a client, the cache off. It verifies every chapter, then calls `book()`. A book case cannot run without that client (`EvalRunner(…, llm = client)`); the case then fails with a message.
- **Every key in a book case's `expected.yaml` is scoped.**
  - `book/<path>` names a result of the Book section, under the book file's path (`book/must_occur[3]`, `book/canon[0]`, `book/continuity`, `book/targets.words`, `book/final.written`, `book/across[0]`).
  - `<chapter>/<path>` names a result of one chapter: one of its own contracts (`5/must_occur[2]`), or its share of a book contract under the derived path (`3/book.canon[0]`, `2/continuity.state_after.scrooge.expects`). The chapter is a selector, resolved like `case.yaml`'s `chapter:`.
  - Every result of a run has an entry, as every contract of a chapter case does. The runner warns about results without an entry and entries without a result.
- **Each result is scored on its own.** A chapter's shares are scored as the model's judgements; the Book section's results as the combined verdicts the author sees. A failed Book-section trial lists each chapter's share in the report.
- **Comparisons are measured.** Trials decided in steps are marked `compared`. Those whose problem the confirmation step dismissed are marked `dismissed`, from the note's fixed opening (`StepRunner.DISMISSED_NOTE`). The report's `confirmation` section counts, for comparison trials, the false alarms and caught problems with and without confirmation.
- **Step calls are counted.** The comparison steps call the client directly, so the runner wraps it to count calls and tokens, and adds them to the run's totals.
- **The report schema becomes version 2.** It adds trial `parts`, `compared` and `dismissed`, per-run chapter `reports` and `stepCalls`, case `book` and `chapters`, and the report's `confirmation`. Version 1 readers ignore the new keys.
- **Tags.** Book cases use the existing tags with their meanings (`trap` is still "preferred `not_found`"), and add:
  - `lure`: tempting text, preferred `satisfied`;
  - a tag for each placement kind (`each`, `somewhere`, `first-in`, `at-least`, `at-most`, `every`);
  - `fails-by-design`, `target`, `final`, `see`, `across`;
  - `planted`, for the altered copy.
- **The cases.** `carol-book` holds all five staves of *A Christmas Carol*. `carol-book-altered` is the same with seven planted edits, so every placement kind, canon, continuity, `across` and `see` fails at least once across the two cases.
- **Offline checks.** `EvalCorpusIntegrationTest` runs each book case through the real sources and facade with oracles: chapter contracts and comparisons get their preferred expected verdicts. It then requires every trial to pass with no warnings. This proves that the expected Book-section verdicts, counts and targets follow from the expected shares and the real text.

## Alternatives considered
- **Scoring only the Book section.** A failure could not be traced to the chapter the model misjudged, and the same derived path in every chapter would go unmeasured.
- **Running book cases through the `ChapterVerifier` alone.** `see` and `across` comparisons would never run, and they are what Phase C needs measured.
- **One case per placement kind.** The model would read the novel many times over for little gain. One book with every kind, plus an altered copy, costs two runs.

## Consequences
- A book case is costly to run: each stave's batches, then notes on every stave for the comparisons, the decisions and any confirmations.
- `expected.yaml` for a book case is long (118 entries), because every share is listed. The oracle test keeps it consistent: a Book-section verdict that does not follow from the shares fails the build.
- The confirmation counts give Phase D's decision a measure of what confirming problems buys.
