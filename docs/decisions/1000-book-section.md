# 1000. Book results get their own section of the report

- Status: Accepted
- Date: 2026-12-05
- Workstream: BKC

## Context
Book contracts and targets are not about one chapter. Their results could be spread across the chapters they touch, or gathered in one place. The owner asked for output where a pass is easy to tell from a fail (decision 0914), so book results must not swell every chapter's list.

## Decision
- **One `BookReport`** per run, from `Arbiter.book(final)`: `results` (each a `BookResult` with `path`, `description`, `status`, `note`, `placement`, per-chapter `parts` and `origin`), `progress`, `final`, `warnings` and `sources`.
- **Text:** after the chapters, a `Book` heading with its own tally, a `Progress:` line, then one line per result, problems first. Problems show their note and the chapters behind them; passes show their note in brackets. The total line ends with `Book: …`.
- **JSON:** a top-level `book` object, or `null`. The top-level `summary` keeps counting chapter results only, so existing consumers see the same numbers.
- **When it shows:** only when the project has a book file, or with `--final`. Projects without one see no change.
- **Exit code:** a book result that reaches `--fail-on` makes the status 1, like a chapter result.
- **Counting is in the core** (`BookMetrics`), with no console output, so a GUI gets the same report.

## Alternatives considered
- **Attach book results to the chapters they concern.** A "somewhere in act 2" result belongs to no one chapter, and a phrase limit to all of them.
- **Add book results to the top-level summary.** It would change the meaning of numbers that scripts already read.
- **Always show the section.** For projects without a book file it would be an empty heading on every run.

## Consequences
- JSON consumers that reject unknown keys must accept `book`; it is `null` unless a book file or `--final` is used.
- The book is counted over every chapter on every `verify`, even when only some chapters are checked, because targets are about the whole book. Counting reads each chapter once and calls no model.
