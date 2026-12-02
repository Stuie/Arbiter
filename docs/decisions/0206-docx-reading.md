# 0206. Reading .docx without Apache POI

- Status: Proposed
- Date: 2026-12-01
- Workstream: ING

## Context
Decision 0013 and plan §4 ING put `.docx` manuscripts in scope, read with `java.util.zip` and jsoup's XML parser (no Apache POI). WordprocessingML has many constructs; we need a defined subset and a mapping onto the ingest pipeline.

## Decision
- **Parts:**
  - The main document part is found through `_rels/.rels`, falling back to `word/document.xml`.
  - Styles, comments, footnotes and endnotes are found through the document's relationships, falling back to the conventional names. External targets are ignored.
  - Each part is capped at 64 MiB.
- **Body:**
  - Paragraphs (`w:p`) are read in order, including those in tables (`w:tbl`) and content controls (`w:sdt`, `w:customXml`). Text boxes and drawings are not read.
  - Each paragraph becomes a `p` element, or `h1`–`h6` with `data-level` 1–9 when it is a heading. Its style id goes in `data-style` and as a class, so users can write rules such as `drop-elements: p.AuthorNote`.
- **Headings:**
  - The level comes from the paragraph's `w:outlineLvl`, else from its style, following `basedOn`: the style's outline level, the built-in name `heading N`, or a `HeadingN` id.
  - So custom chapter styles based on Heading 1, and localized heading styles that carry an outline level, split chapters.
  - The `Title` style is not a heading.
- **Runs:**
  - Kept: `w:t`, tabs (whitespace, so they collapse to one space), `w:br`/`w:cr` (line breaks), non-breaking hyphens and soft hyphens.
  - Field instructions (`w:instrText`) are not text.
  - Insertions (`w:ins`, `w:moveTo`) are plain text.
  - Deletions (`w:del`, `w:moveFrom`) become `del` elements and hidden runs (`w:vanish`) become `span.hidden`; the `docx` preset drops both (decision 0202). Preset `none` keeps them.
- **Notes:**
  - Comments become `AuthorNote(COMMENT)` anchored at the comment reference.
  - Footnotes and endnotes become `AuthorNote(COMMENT, "Footnote: …"/"Endnote: …")` anchored at their reference.
  - Separator footnotes are skipped.
- **Errors:**
  - A missing file is a `FileReadException`.
  - A file that is not a zip, or has no document part, is a `SourceException`.
  - Passing a `.docx` file as `type: file` is a `ConfigException` telling the user to use `type: docx`.
- **Splitting** follows decision 0203. The file is re-read on every call; any change to it affects all chapters.

## Alternatives considered
- **Apache POI:** a very large dependency for read-only text extraction; excluded by decision 0013.
- **Converting the whole document to HTML first:** the element-rule stage already works on jsoup elements. Emitting HTML-like elements directly keeps one code path for Neo and Word.

## Consequences
- Text in text boxes, headers, footers and drawings is ignored. That is acceptable for manuscripts, and documented here.
- Tests build small `.docx` files in code (`DocxBuilder`); no binary fixture is committed.
