# 0013. Source formats in scope

- Status: Proposed
- Date: 2026-12-01
- Workstream: ORC

## Context
Writers use many tools. Arbiter needs a source abstraction (ManuscriptSource), and has to choose which formats to implement now.

## Decision
Implemented now:
- the legacy `chapters/NN/draft.md` folder layout
- a single markdown or text chapter
- a single-file markdown or text manuscript split on headings
- `.docx`, read from its XML directly without Apache POI
- Neo libraries

Scrivener and Google Docs are deferred.

## Alternatives considered
- Apache POI for `.docx`: large dependency for paragraph text and heading styles.
- Scrivener now: its RTF-based project format is a larger, separate effort.

## Consequences
Covers Neo users, plain-file writers and Word users. Scrivener users can export to `.docx` in the meantime.
