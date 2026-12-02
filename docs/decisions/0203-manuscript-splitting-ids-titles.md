# 0203. Splitting single-file manuscripts; chapter ids and titles

- Status: Proposed
- Date: 2026-12-01
- Workstream: ING

## Context
`markdown` and `docx` sources hold many chapters in one file (F21). The `split` modes (`auto`, `heading1`, `heading2`, `pattern`, `none`) need exact rules, stable ids, and a defined fate for text outside any chapter.

## Decision
- **Units:** Markdown lines (headings detected outside code fences, HTML comments and `%%` comments), or Word paragraphs (heading level from outline level or heading style; decision 0206).
- **Modes** (`ChapterSplitter`):
  - `heading1`/`heading2`: each heading of that level starts a chapter titled by the heading. A higher-level heading (an `#` part title when splitting on `##`) ends the chapter, and text under it until the next chapter heading belongs to no chapter.
  - `pattern`: each unit whose text contains a match starts a chapter titled by that unit.
  - `none`: one chapter.
  - `auto`, first match wins:
    1. `heading2` when every level-1 heading is a part title (`Part`, `Book`, `Volume`, `Act` …) and there are at least two level-2 headings;
    2. `heading1` when there are at least two level-1 headings;
    3. `heading2` when there are at least two level-2 headings;
    4. `heading1` when there is one level-1 heading;
    5. `heading2` when there is one level-2 heading;
    6. otherwise `none`.
  - A heading or pattern mode that finds nothing gives one chapter with the warning "No … found; the whole manuscript is one chapter".
- **Chapter headings are not part of the chapter text.** Lower headings inside a chapter are section headings (decision 0201).
- **Outside text:** the preamble and text under part headings are not part of any chapter. When it holds prose, the chapter after it (or the last chapter) gets the warning "N words before the first chapter heading are not part of any chapter" or "N words under '…' are not part of any chapter". Nothing is silently lost.
- **Ids and titles:**
  - Titles are the heading text after the `replace` rules (so `# Chapter *One*` becomes "Chapter One").
  - Ids are `ChapterRef.slugify(title)`, made unique with `-2`, `-3` in order. An untitled whole-file chapter uses the file name's slug.
  - A title starting with "Prologue" or "Epilogue" sets the chapter kind.
- **Change tracking:** an edit to the manuscript file can move text between chapters, so `affectedChapters` returns null (all chapters) for it.

## Alternatives considered
- **Ids from position (`chapter-3`):** would change when a chapter is inserted, orphaning contracts and cache entries. Title slugs only change when the author renames a chapter.
- **Folding preamble text into the first chapter:** front matter (title pages, dedications) would be verified as prose.

## Consequences
- Renaming a chapter heading changes its id. Contract files keyed by id must follow. (CON may add aliasing later.)
- The part-title heuristic is English-only. Other languages use `split: heading2` explicitly.
