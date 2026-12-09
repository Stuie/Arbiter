# Source: carol-book

| | |
|---|---|
| Work | *A Christmas Carol in Prose; Being a Ghost Story of Christmas*, Staves One to Five |
| Author | Charles Dickens |
| First published | 1843 |
| Edition | Project Gutenberg eBook #46, released 11 August 2004, most recently updated 17 October 2021 |
| File | Plain text (ASCII, a subset of UTF-8), `pg46.txt`, 182,250 bytes, SHA-256 `8c36b93723d454982df045ec0efdf2664e5a48e6b5e2f670e883575f75ad0cc8` (the same file as carol-stave1) |
| Retrieved | 2026-12-06 from `https://gutenberg.pglaf.org/cache/epub/46/pg46.txt`, the Project Gutenberg Literary Archive Foundation's mirror of `https://www.gutenberg.org/cache/epub/46/pg46.txt` |
| Ebook number check | The downloaded header reads `Release date: August 11, 2004 [eBook #46]` |
| Status | Public domain. Only the text of the five staves is kept; Project Gutenberg's header, footer, licence and trademark are removed. |

## What `manuscript.md` contains

The five staves, each under a level-1 heading, so that `split: heading1` makes each stave a chapter:

| Order | Heading | Words |
|---|---|---|
| 1 | `# Stave I: Marley's Ghost` | 6,434 |
| 2 | `# Stave II: The First of the Three Spirits` | 6,163 |
| 3 | `# Stave III: The Second of the Three Spirits` | 8,224 |
| 4 | `# Stave IV: The Last of the Spirits` | 5,357 |
| 5 | `# Stave V: The End of It` | 2,299 |

The word counts are Arbiter's (`arbiter chapters`); the book has 28,477. This edition uses straight ASCII quotes
and `--` for dashes; they are kept as they are. Stave I is word for word the text of carol-stave1's `chapter.md`.

## Edits (formatting only; no words changed)

1. Removed everything outside the staves: the Gutenberg header and licence, the title page, the preface, the
   contents and the Gutenberg footer.
2. Turned each heading line, `STAVE I:  MARLEY'S GHOST` and so on, into a Markdown level-1 heading in title case
   (`# Stave I: Marley's Ghost`), with one space after the colon.
3. Joined each paragraph's hard-wrapped lines into one line: with a single space, or with nothing after a line
   ending in `--` (the edition prints its dashes closed up). No line ended in a single hyphen.
4. Collapsed runs of spaces inside a line to one space.
5. The two indented lines of the carol the boy sings at Scrooge's keyhole in Stave I are kept as two lines of one
   paragraph, without the indentation.
6. The downloaded file already had LF line endings; nothing needed converting.

## Contracts

- `contracts/stave-1.yaml` to `stave-5.yaml` hold each stave's own contracts (`chapter: 1` to `chapter: 5`),
  including `state_after` facts that the book file's continuity carries into the next stave. Stave V's
  `must_occur[1]` and `must_occur[2]` refer back to Staves IV and I with `see`, so they are compared in steps.
- `contracts/book.md` is a book file (`book: true`): targets, a group, contracts placed in each way a book file
  can place them, canon, continuity, and two `across` comparisons.

## Contracts that fail by design

These are expected to fail on the unaltered text (see `expected.yaml`):

- `book/must_occur[2]` (somewhere in 3 to 5): Scrooge never visits Marley's grave. Stave IV's grave is his own.
- `book/must_occur[5]` (in at least 2 chapters): Fan appears only in Stave II.
- `book/must_occur[8]` (every 2 chapters): Scrooge says "Humbug" only in Stave I.
- `3/must_occur[2]`: Fezziwig's warehouse is in Stave II, not III.

carol-book-altered plants violations of the other placements in an edited copy of the text.

## Expectation changes

- **2026-12-06, `book/must_occur[0]` reworded** (both cases, after the first live run, which is not written up). It read "Scrooge speaks with a gentleman who is collecting money for the poor". Stave V never says what the gentleman collects for ("I hope you succeeded yesterday"), so its share could not be `satisfied` from that stave's text alone, which every verdict must be. It now reads "Scrooge talks with a gentleman about giving money", which each of Staves I and V shows on its own. It avoids "portly", which edit 7 of carol-book-altered changes.
