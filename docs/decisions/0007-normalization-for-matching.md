# 0007. Normalize typography for matching only

- Status: Proposed
- Date: 2026-12-01
- Workstream: ORC

## Context
Writing apps convert to curly quotes, em dashes and ellipses. Models quote back with straight punctuation, so exact substring checks fail.

## Decision
- The model is sent the cleaned text with the author's typography intact.
- A typographic normalizer is used only to compare quotes against the text and to compute cache hashes. It handles quotes, apostrophes, dashes, ellipses, bracket and brace variants, Unicode spaces, zero-width characters, compatibility forms and case.
- It keeps an offset map back to the original text, so evidence can be highlighted exactly.

## Alternatives considered
- Normalizing the text sent to the model: changes the author's prose and loses fidelity for craft judgments.
- Fuzzy matching only: slower, and gives false positives.

## Consequences
Evidence spans point at the real text, which a future GUI needs. Normalization rules live in one tested place.
