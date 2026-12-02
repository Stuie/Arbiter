# 0859. `chapters`, `show` and `contracts`

- Status: Proposed
- Date: 2026-12-01
- Workstream: CLI

## Context
Writers need to see what Arbiter sees without calling a model: which chapters it found, the exact text it sends after the ingest rules, and which contracts it parsed (plan §5, findings F24 and F28). These commands are also the first place a writer debugs ingest rules.

## Decision
- **`chapters`:** one row per chapter, in reading order: number, id, title, kind, words and placeholders. Then a total line. `--format json` gives each chapter's sections, warnings and load error too.
- **`show CHAPTER`:**
  - It prints exactly `ManuscriptChapter.text` on stdout, so `arbiter show 3 > ch3.txt` is the text the model reads. The chapter name, word count and warnings go to stderr.
  - `--notes` appends a block, clearly marked as not part of the text, listing every author note: outline cards, placeholders, comments and footnotes. Each shows its kind, its section, its character position and its text. An empty placeholder shows "(no text)".
  - `--normalized` prints the text after `TypographicNormalizer`, the form used for quote matching (decision 0007).
- **`contracts [CHAPTER...]`:** per chapter:
  - the contract files and outline cards it came from;
  - each contract's path and description, with the section scope for outline cards;
  - the count and the chapter's contract warnings.

  Then the `lint()` results. INFO notes are shown only with `--verbose`. `--format json` is available.
- None of the three creates a model client or touches the cache.

## Alternatives considered
- **Show the normalized text by default.** The model sees the original text, and quotes are reported from it.
- **Put notes inline in `show`.** That would change the text away from what the model reads, which is the point of the command.

## Consequences
`show` doubles as an export of the clean prose of a Neo chapter, without ghost text or placeholder marks.
