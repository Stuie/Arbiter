# 1011. An `across` category in book files for comparisons over many chapters

- Status: Accepted
- Date: 2026-12-05
- Workstream: BKC

## Context
Consistency ("Orrin's limp is described the same way throughout"), arcs, timelines and payoffs are about several chapters together. No placement (decision 1003) fits: each chapter alone cannot pass or fail them.

## Decision
- A new category `across` (`ContractCategory.ACROSS`, positive polarity, MEDIUM tier). It is allowed only in book files: Markdown `## Across chapters` (or `## Across`), YAML `across:`. In a chapter file it is a warning, and it is ignored.
- Its **scope** is the chapters it compares: a heading such as `### In 4 to 24` or `### In act 2`, or YAML `in:` (a `Placement.Each`). The default is every chapter. Other placements (somewhere in, first in, at least…) are a warning, and the item is ignored. `see`, `ask` and `decide` work as in decision 1010; elsewhere in a book file they are a warning.
- It is never planned into chapter batches (`BookPlanner` skips it). It runs in steps (decision 1009) at the end of `verify`, after the chapters, and in watch after each run's chapters. A subset run includes the comparisons that involve its chapters. The other chapters' notes come from the cache, or are taken again when their text changed.
- `Arbiter.book()` reports each comparison in the Book section with placement `across every chapter` or `across 4 to 24`. The result comes from the facade's latest run, else from a cache peek, else it is SKIPPED "not checked in this run". Its parts are the chapters whose notes the decision cites, each with its quotes, plus unwritten chapters as SKIPPED. For a pass, the note says how many notes from how many chapters it rests on.

## Alternatives considered
- **A placement like `across 1 to 5` on any category.** It mixes two kinds of checking under one heading, and must_not across chapters is better written as canon.
- **One comparison call per requirement over all notes, with no notes cache.** Every edit would re-note every chapter.

## Consequences
- Every `across` item adds one question to each chapter in its scope (shared calls) and one decision call. Book files with many comparisons make runs longer; the guide says so.
- `ContractCategory` gains a value. Exhaustive `when`s were updated (tiers; the chapter-prompt question, used only through the API).
