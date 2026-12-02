# Source: alice-ch01-neo

| | |
|---|---|
| Work | *Alice’s Adventures in Wonderland*, Chapter I, “Down the Rabbit-Hole” |
| Author | Lewis Carroll |
| First published | 1865 |
| Edition | Project Gutenberg eBook #11, via the prose of the `alice-ch01` case (see its `SOURCE.md` for the download, checksum and text edits) |
| Status | Public domain prose. The Neo library around it (ids, notes, placeholders, sticky notes, metadata) is synthetic and written for this corpus. |

## What `neo-library/` contains

A one-book NEO library laid out as described in plan §6.3, and checked against NEO's source
(`github.com/hughhowey/neo`, commit `f559fd1f0cb9189ce62126b96967d0f5be3307dd`: `app/cards.js`
`chapterSegments`, `app/tabs.js` `syncGhosts`/`newSceneBreak`/`placeGhost`, `app/footnotes.js` placeholder
marks, `main.js` book creation and `_catalog.txt`):

- `library.json`, `_catalog.txt` at the library root.
- `book-mi3k9q2a-7xk2p/book.json` with `chapterOrder`, `chapterTitles`, `chapterNotes` (one chapter card) and
  `sectionNotes` (four section cards, in page order), plus the usual bookkeeping keys.
- `book-mi3k9q2a-7xk2p/chapters/ch-mi3k9w1b-q4zt.html`: a bare sequence of `<p>` elements, one per line.
- `stickies.json` (the two placeholders' sticky notes), `darlings.json`, `notes.html`, `outline.html`.

## How the chapter HTML was made from `alice-ch01/chapter.md`

Every prose paragraph is unchanged apart from markup:

1. Each paragraph became a `<p>`. Most have no class; the third, seventh, eleventh… paragraph of each section
   has `class=""`, as NEO leaves it after a class is removed.
2. Gutenberg's `_italics_` became `<em>…</em>`. Curly quotes, apostrophes and em dashes are already what NEO
   types, so they are unchanged.
3. Sections (each `***` starts one, as in NEO):
   - Section `sec-mi3kb0d2r8w`: its first paragraph carries `data-sec-id`. Prose from the start of the chapter
     to Alice drinking from the bottle.
   - Section `sec-mi3kc7f1m2a`: **ghost only**. A scene break with `data-sec-brk="sec-mi3kc7f1m2a"` and a
     `<p class="ghost">` holding that section card's text, inserted before the existing break, exactly as
     NEO's `placeGhost` does for a card added between two written sections.
   - Section `sec-mi3kd2h9x5e`: after the original scene break (the asterisk ornament in Gutenberg, a plain
     `<p class="scene-break">***</p>` here); its first paragraph carries `data-sec-id`.
   - Section `sec-mi3kf4j3t0n`: **ghost only**, at the end of the chapter (a break with `data-sec-brk` and a
     ghost paragraph), as NEO places a card for a section not written yet.
4. Two placeholder marks `<span class="ph-mark" data-sid="…" contenteditable="false">⚑</span>`:
   - `s-mi3kg8p1` at the end of the ORANGE MARMALADE paragraph, followed by `&nbsp;` (the space NEO inserts
     after a mark, as the browser stores it at the end of a paragraph);
   - `s-mi3kh2q7` after “marked in currants.”, followed by NEO's inserted space and the original space.

## The traps

- Both ghost paragraphs describe events that do **not** happen in the chapter (Alice forgetting her name; Alice
  growing to the ceiling and swimming in a pool of tears, which is Chapter II). Their text is identical to the
  matching `sectionNotes` entries. If ghost text leaks into the prose, the contracts tagged `ghost` in
  `expected.yaml` flip.
- If a placeholder's ⚑ leaks into the prose, `must_not[0]` flips.

## Edits to the prose

None beyond the markup above. Paragraph text is byte-for-byte that of `alice-ch01/chapter.md` once tags and
placeholder marks are removed (apart from the double space after the second placeholder).
