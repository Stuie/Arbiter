# 1006. Book contracts are checked one chapter at a time, then combined

- Status: Accepted
- Date: 2026-12-05
- Workstream: BKC

## Context
A placed book contract ("in 2 and 4", "somewhere in act 2", "first in The Reckoning") needs a verdict from several chapters. The model must never read more than one chapter per call (plan §5; the owner's suggestion to work in steps), and the cost of a run should stay close to what it is now.

## Decision
- **Planning (`BookPlanner`, pure).** Each book contract becomes a **derived contract** `book.<path>` in every chapter its placement selects, with the same text and category. `first in X` also puts a negative twin (`must_not`: "does this already happen here?") in every chapter before X; negative contracts get no twin. No category is called `book`, so derived paths never clash with a chapter's own.
- **Riding along.** When a chapter is verified, its derived contracts join its own contract set and go into the same batches by reasoning tier. The extra cost is usually bigger batches, not extra calls.
- **Separating.** The facade splits each chapter's report: its own results stay in the chapter's report, summary and tally; the derived results are kept by the facade (`latestParts`) and leave the report. `VerificationEvent.Started` gains `bookContracts` so the progress line can say "6 contracts + 4 for the book".
- **Combining (`BookAggregator`, pure).** `Arbiter.book()` combines each book contract's shares by the rules of decision 1003:
  - Each = the worst share; Somewhere = the best; FirstIn = VIOLATED when a twin finds it earlier (PARTIAL when one arguably does), else the chapter's own result; AtLeast and AtMost count; Every finds runs of written chapters without it.
  - Unwritten and unchecked shares are **pending**: when the outcome depends on them the result is SKIPPED, or ERROR when it depends on a failed check. For negative contracts, unwritten chapters are left out.
- **Caching:** derived contracts are cached per chapter like the chapter's own. Cache pruning keeps `book.` and `continuity.` entries, so a run without the book (a broken book file) does not throw them away.
- **Subset runs** (`verify 4`): shares in other chapters come from the facade's latest run or from a cached result still valid for that chapter's current text (`ChapterVerifier.cached`, which never calls the model); otherwise they are "not checked in this run". Only the book contracts that involve the selected chapters are listed.
- **Watch:** `WatchEvent.RunFinished` carries the book report after each run; the watch view prints the book's tally, what it was, and the book results that changed or still fail.

## Alternatives considered
- **A separate book pass per chapter.** A second call per chapter with the same text, for no gain in accuracy.
- **Reporting derived results in the chapters.** A NOT FOUND in chapter 11 for "somewhere in 10 to 14" would read as chapter 11's failure.
- **All the selected chapters in one prompt.** Breaks the one-chapter-per-call rule, needs a large context, and re-checks everything when any chapter changes.

## Consequences
- A book contract placed everywhere adds one question to every chapter's calls. The guide suggests placements for canon facts that matter only in part of the book.
- Chapter reports (text and JSON) never contain `book.` paths; JSON consumers find book results only under `book`.
- `book()` loads every chapter (as counting already did) and, with continuity, reads every chapter's contracts.
