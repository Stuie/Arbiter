# 0703. Preparing Project Gutenberg texts for the corpus

- Status: Proposed
- Date: 2026-12-01
- Workstream: EVL

## Context
The corpus chapters come from Project Gutenberg plain-text editions (plan §7). Those files contain:
- licence and trademark boilerplate that must not be committed;
- hard-wrapped lines and CRLF line endings;
- markup conventions such as `_italics_` and `[Illustration]`.

Evidence spans and the hygiene tests depend on the exact bytes of the committed text.

## Decision
- **Downloads.**
  - Ebooks #11 (Alice), #46 (A Christmas Carol), #1342 (Pride and Prejudice) and #1533 (Macbeth) were downloaded with `curl` into a temporary folder outside the repository.
  - gutenberg.org was down for maintenance that day, so the downloads came from the Project Gutenberg Literary Archive Foundation mirror `gutenberg.pglaf.org`, which serves the same `cache/epub/N/pgN.txt` files.
  - Each `SOURCE.md` records the URL, the size and SHA-256 of the file, and the ebook number as the downloaded header states it.
- **Kept and removed.**
  - Only the chapter or scene body is committed: no header, footer, licence, title page, contents or chapter heading. Macbeth keeps its scene heading `SCENE III. A heath.`, which gives the setting.
  - Illustration markers are removed.
  - Nothing in the chapter text mentions Project Gutenberg. `EvalCorpusTest` fails on "gutenberg", "ebook", "licen[cs]e", "www." or "[illustration".
- **Text format.**
  - Line endings are LF, with UTF-8 and no BOM.
  - Prose paragraphs are unwrapped onto one line each, separated by a blank line. There is no trailing whitespace and the file ends with exactly one newline.
  - Lines are joined with a single space, except after a line ending in `--` (Carol prints its dashes closed up).
  - The original punctuation is kept: curly quotes in Alice and Pride, ASCII quotes and `--` in Carol.
  - `_italics_` is kept in Markdown, where it renders as italics.
  - A scene-break ornament becomes `* * *`.
- **Macbeth.** It is `chapter.txt`, with verse line breaks kept: each speech is one block, and each verse line is one line. Stage directions are blocks of their own. The single leading space before stage directions and the edition's `_underscores_` are removed.
- **Line endings in git.** `eval/.gitattributes` sets `* text=auto eol=lf`, so the working tree stays LF even with `core.autocrlf=true` (this machine's global setting).
- **Edits.** Any edit beyond formatting must be listed in `SOURCE.md` (decision 0705).

## Alternatives considered
- **Keeping the hard wraps.** The text sent to the model would then contain line breaks that are not in the work. Quotes spanning a wrap would fail to locate.
- **Converting Carol's quotes to curly quotes.** Normalising the source would remove the corpus's only ASCII-typography case.
- **Waiting for gutenberg.org.** The mirror is official and serves byte-identical files. The checksums are recorded so the files can be compared later.

## Consequences
- The chapters are clean public-domain text with documented provenance.
- Re-deriving a chapter means repeating the steps above. They are listed per case in `SOURCE.md`, and `eval/README.md` explains how to add a case.
