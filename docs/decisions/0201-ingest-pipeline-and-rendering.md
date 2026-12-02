# 0201. Ingest pipeline: blocks, rule semantics, note anchors and rendering

- Status: Proposed
- Date: 2026-12-01
- Workstream: ING

## Context
Plan §2.3 and F24 ask for one pipeline for every source: element rules on HTML-like sources, text rules everywhere, rendering to `ManuscriptChapter` text and sections. Several behaviours are not spelled out: how `drop-between` crosses blocks, what happens to notes whose anchor text is removed, how sections are formed, and how scene breaks are tidied.

## Decision
- **Stages** (`ingest/pipeline/IngestPipeline`):
  1. Element rules (`drop-elements`, jsoup selectors) on the DOM of Neo and Word chapters.
  2. A source-specific reader extracts `Block`s (paragraph, heading, scene break) with a section index.
  3. Text rules run on the blocks: the preset's rules first, then `arbiter.yaml`'s, in order.
  4. Rendering.
- **Rule semantics:**
  - `drop-elements` on a text source does nothing and adds the chapter warning "Ingest rule drop-elements '…' only applies to Neo and Word sources and was ignored".
  - `drop-blocks-matching` drops each paragraph or heading whose text contains a match. Scene breaks are never dropped by it.
  - `drop-between` joins the blocks and removes each range from a start marker through the next end marker, across blocks. Scene breaks inside a removed range go too. A start marker without an end marker removes nothing from that point on and adds the warning "Ingest rule drop-between: the start marker '…' has no matching end marker '…'; the text after it was kept". After a cut, a space that would double up is dropped.
  - `replace` is a regex replace (with `$1` group references) on each paragraph and heading.
  - Blocks left blank are dropped.
  - Invalid regexes, selectors or empty markers are a `ConfigException` when the pipeline is built (that is, when the source is created).
- **Note anchors:** readers replace a note's element with one character from the Unicode private-use plane 15 (`U+F0000 + index`, `NoteAnchors`). Text rules see it as ordinary text. Rendering removes it and records its offset as `AuthorNote.position`, tidying the spaces around it. If a rule removes the text around an anchor, the anchor is kept and the note sits at the cut. A source whose raw text already contains plane-15 characters is not anchored (notes get no position).
- **Rendering** (follows the `ManuscriptChapter` conventions):
  - Blocks are joined with `\n\n`. Each line is trimmed at the end and blank lines inside a block are dropped. Scene breaks render as `* * *`.
  - A scene break only separates prose. Breaks at the start or end of a chapter are dropped, and of several in a row only the last is kept, since it opens the section whose prose follows it. This removes, for example, the stray break before a Neo chapter whose first section is still a ghost.
  - Sections:
    - When the reader declares sections (Neo), each becomes a span from its first to its last rendered block. A declared section with no text is an empty span at the cursor.
    - Otherwise headings start sections. The id is the slugified heading (`-2`, `-3` when repeated) and the heading is recorded. Text before the first heading is an unnamed section.
    - Unnamed sections are `main` when they are the only section, else `section-N`. The first section is stretched to start at 0 and the last to end at the text's end.
  - Headings stay in the chapter text as their own paragraph.
  - A broken invariant (a reader bug) becomes a `SourceException` naming the chapter.

## Alternatives considered
- **Applying text rules to the rendered string:** loses block boundaries (needed for `drop-blocks-matching`) and makes note positions and section spans harder to keep.
- **Separate position bookkeeping per rule instead of in-text anchors:** every rule would need offset mapping. Anchors make all rules note-safe for free.
- **Removing headings from the text:** `ManuscriptChapter` conventions keep headings as paragraphs, and the model benefits from seeing them.

## Consequences
- Rule authors must not rely on matching plane-15 private-use characters.
- Scene-break tidying means the chapter text can have fewer breaks than the source. Section spans stay valid.
