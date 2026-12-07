# 1005. Minimums are progress while drafting; `--final` makes them requirements

- Status: Accepted
- Date: 2026-12-05
- Workstream: BKC

## Context
A draft at 41,000 words of a planned 80,000 is not failing; it is unfinished. If minimums failed the run, every run until the last would fail, and the owner asked for failures to mean something (decision 0914). A finished book, though, should be checked for exactly these things, along with leftover placeholders and empty chapters.

## Decision
- **Maximums are limits.** Going over one fails the run whenever it is checked (VIOLATED).
- **Minimums are targets.** While drafting, a total under its minimum produces no result; it is shown on the `Progress:` line (`41,200 of 80,000–95,000 words (52%)`). Chapters under the chapter-words minimum are counted there too.
- **`verify --final`** checks the book as finished:
  - minimums become requirements (VIOLATED with "N short");
  - two finishing checks are added: *No placeholders left* and *Every chapter written*, each naming the chapters at fault;
  - contracts SKIPPED because their chapter has no text count as NOT_FOUND for `--fail-on` (they are still shown as SKIPPED);
  - it works without a book file, for the finishing checks alone.

## Alternatives considered
- **A `final` setting in `arbiter.yaml`.** Finality is a moment, not a project property; a flag suits a last check or a CI job on a release branch.
- **Warn on minimums while drafting.** Warnings on every run become noise that hides real ones.

## Consequences
- `watch` has no `--final`; it is for drafting.
- A script that wants a finished-book gate runs `arbiter verify --final`.
