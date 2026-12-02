# 0103. Chapter text, section and id invariants

- Status: Proposed
- Date: 2026-12-01
- Workstream: FND

## Context
Every source (Neo, folder, file, markdown, docx) produces a `ManuscriptChapter`, and the verifier, cache, quote locator and watcher all depend on its shape. If one source's output differs slightly from another's, the bugs only show up downstream.

## Decision
`ManuscriptChapter` enforces these rules in its constructor (`IllegalArgumentException` on violation):
- There is at least one section, and section ids are unique.
- The first section starts at 0 and the last ends at `text.length`. Sections are ordered and do not overlap.
- Gaps between sections may contain only whitespace, so the `\n\n` separators can sit between sections.
- Every `AuthorNote.sectionId` names an existing section. Every `AuthorNote.position` is within `0..text.length`.

Conventions documented in KDoc (not checked):
- Blocks are separated by exactly `\n\n`, and a scene break is the block `* * *`.
- Line endings are `\n`, and there is no BOM.
- Ghost text, placeholders and comments are never in `text`; they go into `notes`.

`ChapterRef.id` rules:
- It must match `[\p{L}\p{N}][\p{L}\p{N}._-]*`: stable, safe as a file name, and usable in contract `chapter:` keys and CLI `--chapter` arguments.
- `ChapterRef.slugify(text)` derives ids from titles or file names. It lower-cases, maps other characters to `-`, and falls back to `"chapter"`.
- `order` starts at 1. `displayName` returns the title, else Prologue or Epilogue, else `Chapter N`.

## Alternatives considered
- Leaving validation to each source: inconsistent ids would break cache files and contract references.
- Allowing arbitrary ids: Neo titles contain characters that are unsafe in file names.

## Consequences
Sources must build a valid chapter or throw `SourceException`. Tests can use `TestChapters.sectioned(...)` to build valid multi-section chapters.
