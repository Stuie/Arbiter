# Source: carol-book-altered

The text is carol-book's `manuscript.md` (Project Gutenberg eBook #46, *A Christmas Carol* by Charles Dickens,
1843; provenance and formatting edits in `../carol-book/SOURCE.md`), with the seven edits below. The edits are
mine; they are not Dickens's. Each changes one paragraph (one line of `manuscript.md`), so the files differ in
exactly seven lines. The contracts (`arbiter.yaml`, `contracts/`) are identical to carol-book's.

The edits plant a violation in every placement and check that does not already fail by design in carol-book. In
`expected.yaml` each entry whose verdict changes is tagged `planted`, and quotes the planted words.

| # | Stave | Edit | Breaks |
|---|---|---|---|
| 1 | I | After "…with his banker's-book, went home to bed." adds: "On his way there, at the corner of the court, a ragged little girl held out her hand for a penny; and Scrooge, without a word, put a shilling into it." | `book/must_not[1]` (before 5) and its share `1/book.must_not[1]` |
| 2 | II | "…warned him of a visitation when the bell tolled one." becomes "…tolled three." | continuity: `book/continuity`, `2/continuity.state_after.scrooge.expects` |
| 3 | III | After "…all sorts of rooms, was wonderful." adds: "Passing a churchyard on the way, the Spirit stopped beside a neglected grave; and Scrooge, bending down, read upon the stone his own name, EBENEZER SCROOGE." | `book/must_occur[3]` (first in 4) and the twin `3/book.must_occur[3]` |
| 4 | V | After "…found that everything could yield him pleasure." adds: "At the corner of one street he met old Mr. Fezziwig, as merry as ever, who shook him by both hands and wished him a merry Christmas." | `book/must_occur[6]` (at most 1 chapter); its share `5/book.must_occur[6]` turns satisfied |
| 5 | V | "…and therefore I am about to raise your salary!" becomes "…raise your salary from its present ten shillings a week!" | `book/canon[0]`, `5/book.canon[0]`, and the comparison `book/across[0]` |
| 6 | V | "…by which the Ghost of Jacob Marley entered!" becomes "…the Ghost of Jacob Marley, twelve years dead, entered!" | `book/canon[1]`, `5/book.canon[1]` |
| 7 | V | "he beheld the portly gentleman, who had walked into his counting-house…" becomes "he beheld the lean gentleman, …" | the `see 1` comparison `5/must_occur[2]` |

Edit 1 also makes `book/across[1]` a lure: Scrooge now gives a girl a shilling in Stave I, but he still turns
the collecting gentlemen away there, so the comparison still holds.

What the edits leave alone, on purpose:

- The placements that fail by design in carol-book (`book/must_occur[2]`, `[5]` and `[8]`) still fail.
- Edit 3 puts a grave in Stave III, but it is Scrooge's, not Marley's, so `book/must_occur[2]` still fails.
- Edit 5 keeps the promise to raise Bob's salary, so `5/state_after.scrooge.salary` still holds.
- No edit adds "humbug", and the word counts stay inside the targets (28,477 words become about 28,570).

## Expectation changes

- **2026-12-06, `book/must_occur[0]` reworded** (both cases, after the first live run, which is not written up). It read "Scrooge speaks with a gentleman who is collecting money for the poor". Stave V never says what the gentleman collects for ("I hope you succeeded yesterday"), so its share could not be `satisfied` from that stave's text alone, which every verdict must be. It now reads "Scrooge talks with a gentleman about giving money", which each of Staves I and V shows on its own. It avoids "portly", which edit 7 of carol-book-altered changes.
- **2026-12-06, edit 4 reworded.** Fezziwig was "stouter and merrier than ever". Edit 7 is about a gentleman's build (portly becomes lean), and in the first live run the decision for `5/must_occur[2]` set "lean" against Fezziwig's "stouter". Each edit should break one thing, so Fezziwig is now "as merry as ever". The expected verdicts are unchanged.
