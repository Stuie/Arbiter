# 1001. Book contracts live in contract files marked `book: true`

- Status: Proposed
- Date: 2026-12-05
- Workstream: BKC

## Context
Requirements for the whole book (length, canon facts, beats placed across chapters) need a home. Chapter contract files name their chapter with `chapter:`, and `arbiter.yaml` holds settings.

## Decision
- **A book file** is any contract file in the contracts directory with `book: true`: a top-level key in YAML, a front-matter key in Markdown. It uses the same categories as chapter files, plus `targets`, `groups` and `continuity` sections, and `###` placement headings (decision 1003).
- **Several book files** are combined in file-name order. A contract path, group name or target used by an earlier file wins; the later one is a warning.
- **A book file applies to no chapter.** It never adds to a chapter's contracts. `chapter:` in a book file is an error, and the chapter is ignored. `outline` in a book file is a warning (outline contracts come from one chapter's cards).
- **Errors stay out of chapters.** A book file that cannot be read or parsed is recognised by a `book: true` line (sniffed like `chapter:`), so its error is one lint error instead of an error in every chapter. Its problems are reported by `lint` (`arbiter contracts`, the start of `verify`), with file and line.
- **Watching:** a change to a book file may concern any chapter.
- **`arbiter init`** writes `contracts/book.md` (or `book.yaml`) with every example commented out, so it declares nothing until edited.

## Alternatives considered
- **A section in `arbiter.yaml`.** It mixes settings with writing, and `arbiter.yaml` is not where writers look for requirements.
- **A fixed file name (`book.md`).** Implicit, and unlike `chapter:`; renaming the file would silently turn it into an unattributed chapter file.

## Consequences
- A file with `book: true` and no other content is a valid, empty book file.
- Book files are only read from the contracts directory, not from per-chapter folders (folder projects) or outline cards.
