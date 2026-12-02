# 0200. Reading Neo libraries: format as confirmed in Neo's source, screenplays refused

- Status: Proposed
- Date: 2026-12-01
- Workstream: ING

## Context
Plan §6.3 describes the Neo library format as observed, and asks ING to confirm the markup against Neo's public MIT source and record the commit checked. Several details matter for correctness: which paragraphs are prose, how sections and notes are attached, how chapters are numbered, and what to do with Neo screenplays.

## Decision
- **Source checked:** `hughhowey/neo` at commit `f559fd1f0cb9189ce62126b96967d0f5be3307dd` (chiefly `app/cards.js`, `app/tabs.js`, `app/export.js`, `app/core.js`, `app/footnotes.js`, `app/shelf.js`, `app/saving.js` and `app/screenplay.js`), read with `gh api`. No real Neo data was read; tests use the synthetic library in `arbiter-core/src/test/resources/ingest/neo-library/`.
- **Library and book selection** (`NeoLibrary`):
  - A book is a `book-…` folder with a `book.json`. `library.json`, `_catalog.txt`, `Backups/`, snapshots, `.bak` files, `darlings.json`, `notes.html` and `outline.html` are never read.
  - `source.book` matches a folder name or `book.json` id first, then a title (case-insensitive). Unknown or ambiguous names fail with a `SourceException` that lists the candidates. Without `source.book` the library must hold exactly one prose book.
  - `source.path` may also point at a book folder itself.
  - **Screenplays** (`"format": "screenplay"`) are refused with a `SourceException` ("… is a screenplay; Arbiter verifies prose books only") and are never chosen automatically. Neo's screenplay markup is a different model (scene headings, dialogue blocks), so reading it as prose would mislead.
- **Chapters** (`NeoBook`):
  - Order from `chapterOrder` (duplicates ignored).
  - Kinds from `chapterKinds`, defaulting to `chapter`. NEO 1.0 `book.prologue`/`book.epilogue` are honoured the way Neo does (only when they name the first/last chapter).
  - Only story kinds are chapters: `chapter`, `unnumbered`, `prologue`, `epilogue`. Front and back matter and part pages (`copyright`, `dedication`, `epigraph`, `contents`, `part`, `acknowledgments`, `about`) are skipped.
  - Titles from `chapterTitles`. An empty title or `Untitled` counts as none and gets Neo's display title:
    - `Chapter N` for numbered chapters (numbering counts `chapter` kinds only and restarts after a part page when `restartNumbering` is set);
    - `Untitled` for unnumbered chapters;
    - null for a prologue or epilogue.
  - The `ChapterRef.id` is Neo's chapter id (`ch-…`), so ids survive renames and reordering.
- **Chapter HTML** (`NeoChapterReader`), in this order:
  1. The chapter is cut into pieces at top-level `p.scene-break`. Each piece is a section that claims the first unclaimed `data-sec-id` naming one of the chapter's `sectionNotes`, else its break's `data-sec-brk`. Unnamed pieces get `section-N`. The scene break belongs to the section after it.
  2. `.ghost` paragraphs are always removed (whatever the preset), together with the break Neo planted for them (`p.scene-break[data-sec-brk=<ghost data-sec-id>]`), as Neo's export does. Their section stays, empty.
  3. `span.ph-mark[data-sid]` becomes `AuthorNote(PLACEHOLDER)` anchored where it sat. The text is the sticky with that id in `stickies.json`, or empty when there is none.
  4. `span.fn[data-note]` (footnotes) becomes `AuthorNote(COMMENT, "Footnote: …")`, anchored. `.darling-anchor` spans are removed.
  5. The preset's and the user's element rules run, then blocks are extracted. `p.litrpg` boxes keep their spacing; `<br>` is a line break.
- **Notes:** the `chapterNotes` text becomes a chapter-level `OUTLINE_CARD`. Each non-blank `sectionNotes` entry becomes an `OUTLINE_CARD` with its `sectionId`. When no section with that id survives, the note becomes chapter-level and the chapter gets a warning.
- **Missing and empty chapters:**
  - A missing chapter file gives an empty chapter with the warning "Chapter file chapters/<id>.html is missing; …".
  - A file with no prose gives "Chapter '…' has no prose yet".
- **Watching:**
  - The book folder is watched recursively for `book.json`, `stickies.json` and `chapters/*.html`, excluding `.bak`, `.tmp`, `snapshots` and `Backups`.
  - `affectedChapters`:

    | Changed file | Result |
    |---|---|
    | `book.json` | null (all chapters) |
    | `stickies.json` | the chapters its stickies name |
    | a chapter file | that chapter |
    | anything else | nothing |

## Alternatives considered
- **Reporting non-story pages as `ChapterKind.OTHER`:** dedications and part pages hold no contracts, and listing them would add noise to every run. Revisit if authors want to verify front matter.
- **Reading screenplays as prose:** rejected as misleading. An error is clearer than a wrong verdict.
- **Trusting `p.ghost` removal to the `neo` preset alone:** rejected. Ghost text leaking into prose would corrupt verification (plan acceptance criterion), so removal does not depend on configuration.

## Consequences
- Neo-specific behaviour is pinned to one Neo commit. If Neo changes its markup, the fixture library and `NeoChapterReader` need updating.
- Section ids are Neo's `sec-…` ids, so contracts can address Neo sections directly.
