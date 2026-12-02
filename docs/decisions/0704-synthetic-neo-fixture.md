# 0704. Design of the synthetic Neo library fixture

- Status: Proposed
- Date: 2026-12-01
- Workstream: EVL

## Context
The Neo case must reproduce Neo's on-disk format closely enough that ING's `NeoLibrarySource` is tested against realistic input. The owner's real Neo data must never be read. Plan §6.3 describes the format as observed, but asks for it to be confirmed against Neo's source.

## Decision
- **Checked against Neo's source, not real data.** The fixture was written by hand from plan §6.3 and checked against Neo's public source at `github.com/hughhowey/neo`, commit `f559fd1f0cb9189ce62126b96967d0f5be3307dd`. The files consulted were:
  - `app/cards.js` (`chapterSegments`);
  - `app/tabs.js` (`syncGhosts`, `newSceneBreak`, `placeGhost`);
  - `app/footnotes.js` (placeholder marks);
  - `main.js` (book creation, `_catalog.txt`).
- **Ids follow Neo's generators.**
  - Chapters: `ch-<base36 time>-<4>`.
  - Sections: `sec-<base36><3>`.
  - Books: `book-<base36>-<5>`.
  - Stickies: `s-…`.
- **Chapter HTML.**
  - It is a bare sequence of `<p>` elements, one per line.
  - The first paragraph of each written section carries `data-sec-id`.
  - Some paragraphs carry an empty `class=""`.
  - Italics are written as `<em>`, with curly quotes and em dashes.
  - It contains the original scene break as `<p class="scene-break">***</p>`.
- **Ghost sections.** Two sections have no prose, only a ghost. Each is laid out as Neo's `placeGhost` does it: a `scene-break` paragraph with `data-sec-brk`, then a `<p class="ghost" data-sec-id>` whose text equals that section's `sectionNotes` entry. One ghost sits between two written sections and one at the end of the chapter.
- **Traps.** Both ghost notes describe events that do **not** happen in Chapter I:
  - Alice forgetting her name;
  - growing to the ceiling and swimming in the pool of tears.

  Contracts tagged `ghost` flip if ghost text leaks into the prose. The chapter card and the two written sections' cards are accurate summaries, and they are expected to be satisfied.
- **Placeholders.** Two placeholder marks (`span.ph-mark`, `contenteditable="false"`, text ⚑) are followed by Neo's inserted space, once as `&nbsp;` at the end of a paragraph. Both have entries in `stickies.json`. A `must_not` contract flips if ⚑ leaks into the text.
- **Other files.** The library also contains `library.json`, `_catalog.txt`, `darlings.json`, and empty `notes.html` and `outline.html`. There are no `Backups/`, `snapshots/` or `.bak` files, because sources must ignore them and they would only add bulk.
- **The prose is unchanged.** Once tags, ghosts and placeholder marks are removed, the prose paragraphs equal `alice-ch01/chapter.md` (italics aside). `EvalCorpusTest` asserts this. It also asserts the structural rules above:
  - ghost text equals the section notes, and no note text appears in the prose;
  - every placeholder has a sticky note;
  - all top-level elements are `<p>`.

## Alternatives considered
- **Copying a real Neo library.** This is forbidden, and it could contain private text.
- **A minimal fixture (plain `<p>` only).** It would not test ghost exclusion, sections, placeholders or outline cards, which are the reasons the case exists.

## Consequences
- ING can use `eval/corpus/alice-ch01-neo/neo-library` as an end-to-end fixture. `EvalCorpusIntegrationTest` checks it once ING is merged:
  - no ⚑ in the text;
  - two placeholders;
  - five outline contracts;
  - no note text in the prose;
  - a scene break present.
- If Neo changes its format, update this fixture and `SOURCE.md` together.
