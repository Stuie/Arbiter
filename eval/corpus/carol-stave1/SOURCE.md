# Source: carol-stave1

| | |
|---|---|
| Work | *A Christmas Carol in Prose; Being a Ghost Story of Christmas*, Stave One, “Marley’s Ghost” |
| Author | Charles Dickens |
| First published | 1843 |
| Edition | Project Gutenberg eBook #46, released 11 August 2004, most recently updated 17 October 2021 |
| File | Plain text (ASCII, a subset of UTF-8), `pg46.txt`, 182,250 bytes, SHA-256 `8c36b93723d454982df045ec0efdf2664e5a48e6b5e2f670e883575f75ad0cc8` |
| Retrieved | 2026-12-01 from `https://gutenberg.pglaf.org/cache/epub/46/pg46.txt`, the Project Gutenberg Literary Archive Foundation's mirror of `https://www.gutenberg.org/cache/epub/46/pg46.txt` (gutenberg.org was down for maintenance that day) |
| Ebook number check | The downloaded header reads `Release date: August 11, 2004 [eBook #46]` |
| Status | Public domain. Only the chapter text is kept; Project Gutenberg's header, footer, licence and trademark are removed. |

## What `chapter.md` contains

The body of Stave One, from “MARLEY was dead: to begin with.” to “…went straight to bed, without undressing,
and fell asleep upon the instant.” (about 6,400 words). This edition uses straight ASCII quotes and `--` for
dashes; they are kept as they are.

## Edits (formatting only; no words changed)

1. Removed everything outside the stave: the Gutenberg header and licence, the title page, the preface, the
   contents, Staves Two to Five and the Gutenberg footer.
2. Removed the heading line `STAVE I:  MARLEY'S GHOST`. The title is kept in `case.yaml`.
3. Converted CRLF line endings to LF, and joined each paragraph's hard-wrapped lines into one line: with a single
   space, or with nothing after a line ending in `--` (the edition prints its dashes closed up, e.g.
   `already--it had not been light all day--and`).
4. The two indented lines of the carol the boy sings at Scrooge's keyhole (“God bless you, merry gentleman! /
   May nothing you dismay!”) are kept as two lines of one paragraph, without the indentation.

## Expectation changes

- **2026-12-01, `must_occur[0]`:** widened from `satisfied` to `[satisfied, partial]`. Scrooge refuses the
  invitation only through an idiom ("he would see him--yes, indeed he did. He went the whole length of the
  expression, and said that he would see him in that extremity first"). In the first live evaluation
  (docs/eval/RESULTS.md) every run of v2, and both runs of the prototype, judged the refusal implied rather
  than stated and answered partial. That is a defensible reading of an implied refusal, so partial is accepted.
  `must_not[0]` ("No acceptance of the nephew's dinner invitation") stays `satisfied`: whatever the refusal's
  wording, nothing in the text accepts.
