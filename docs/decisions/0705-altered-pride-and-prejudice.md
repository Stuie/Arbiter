# 0705. The altered Pride and Prejudice chapter

- Status: Proposed
- Date: 2026-12-01
- Workstream: EVL

## Context
Models know famous chapters by heart. A model can mark "the Bennets have five daughters" as satisfied from memory without reading the text. Plan §7 asks for a copy of one chapter with documented factual edits, so that reading and recall give different answers.

## Decision
- **The edits.** `pride-ch01-altered/chapter.md` is `pride-ch01/chapter.md` with five factual edits, touching eight paragraphs:
  1. "in want of a wife" becomes "in want of a country house".
  2. "five grown-up daughters" becomes "three".
  3. "Netherfield" becomes the invented "Ashworth Lodge" (two places).
  4. "Lizzy" becomes "Kitty" (three places).
  5. Mr. Bennet's last line becomes a promise to call on Mr. Bingley "to-morrow morning".

  `SOURCE.md` tabulates each edit with the original wording and the contract it flips.
- **Shared contracts.** Both cases use a byte-identical `contracts/chapter-01.md`.
- **Expected verdicts.** In the altered case, the five flipped contracts are tagged `altered` and expect `[violated, not_found]`. The exception is the ending contract, which expects `violated`, because the new line directly contradicts it. Every other verdict matches the original case. One craft contract tied to the opening line also accepts `not_found`, because the line no longer reads as the famous aphorism.
- **Tests.** `EvalCorpusTest` asserts:
  - the files differ in exactly eight paragraphs;
  - the contracts are identical;
  - each `altered` expectation lists `absent` words that occur in the original but not in the altered text;
  - its acceptable set does not overlap the original's.

## Alternatives considered
- **An invented chapter.** It would not test resistance to memorization, which is the point of this case.
- **Many small edits.** The text would read as broken, and judgement of the craft contracts would suffer. Five plausible edits keep the prose natural.

## Consequences
- `pride-ch01` and `pride-ch01-altered` act as a paired comparison. A model that passes the original but fails the `altered` contracts is answering from memory.
- The altered text is not Austen's. `SOURCE.md` says so.
