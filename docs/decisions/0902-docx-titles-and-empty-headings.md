# 0902. Chapter titles are cleaned like the text, and empty headings start no chapter

- Status: Proposed
- Date: 2026-12-01
- Workstream: FIX

## Context
Two Word documents in the review produced wrong chapters. Tracked deletions and hidden text inside a heading appeared in the chapter title, because the element rules ran only on body text (finding C1-02). A heading-styled paragraph holding only a page break started an untitled chapter (C1-03). Markdown titles had a similar leak: an HTML comment or a drop-between marker in a heading stayed in the title.

## Decision
- `DocxManuscriptSource` applies the pipeline's element rules to the whole document body before it builds units, so titles and text see the same cleaned document.
- A paragraph is a heading only if its text is not blank after cleaning.
- `IngestPipeline.cleanInline`, used for titles, applies the `replace` and `drop-between` text rules. `drop-blocks-matching` does not apply to titles, since dropping a title would make a different chapter.

## Alternatives considered
- Cleaning titles with a separate, simpler rule set: authors would have to write their rules twice.

## Consequences
A rule that removes text from the body also removes it from titles. A rule meant only for the body cannot be limited to it yet; that has not been needed.
