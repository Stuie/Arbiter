# Synthetic Neo library (test fixture)

All text is invented. The layout follows Neo's format as confirmed against Neo's MIT source (decision 0200).

- `book-the-salt-road-…`: prologue, numbered chapters, an untitled chapter (`ch-mf3k2b3-untl`), a chapter
  whose file is missing (`ch-mf3k2b4-miss`), an unnumbered chapter, a chapter titled `Untitled` with an empty
  body, an untitled epilogue, a dedication page and a part page (not chapters). Ghost paragraphs, placeholders
  (one with a sticky note, one without), a footnote, scene breaks, curly quotes, em dashes, ellipses, a LitRPG
  box and a poetry paragraph. A `.bak` chapter, `book.json.bak` and a snapshot hold text that must never be read.
- `book-winter-ledger-…`: a NEO 1.0 prologue role (`book.prologue`), `restartNumbering` across a part page, no
  `stickies.json`, a ghost for an unwritten last section, a paragraph nested in a `div`.
- `book-harbour-lights-…`: a screenplay (`"format": "screenplay"`), which Arbiter refuses.

Every ghost paragraph and every never-read file contains the marker `GHOSTLEAK`; tests assert that no loaded
chapter text contains it.
