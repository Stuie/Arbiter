# 0305. Outline cards as contracts

- Status: Proposed
- Date: 2026-12-01
- Workstream: CON

## Context
Neo outline-card notes (`chapterNotes`, `sectionNotes`) reach CON as `AuthorNote(OUTLINE_CARD)` on the chapter (finding F26, decision 0006). The plan fixes the paths `outline.chapter` and `outline.<sectionId>`. It leaves ordering, repeated notes and origin open.

## Decision
- `OutlineCardContractSource` turns each non-blank OUTLINE_CARD note into an `OUTLINE` contract. The description is the note text, trimmed. Other note kinds are ignored.
- **Paths and scope:**
  - A chapter-level note gets `outline.chapter`, scoped to the chapter.
  - A section note gets `outline.<sectionId>`, with the section id verbatim, scoped to `ContractScope.Section(sectionId)`.
  - A second note for the same target gets `[1]` appended, a third `[2]`, and so on. The first note's path never changes when more are added.
- **Order:** chapter-level notes first, then section notes in the chapter's section order. Ties keep the source's order.
- **Origin:** `ContractFormat.OUTLINE_CARD`, with no line. The file is the chapter's `book.json` when it is among `ManuscriptChapter.sourceFiles`, else null.
- **Source label:** `outline cards: <book.json or chapter.sourceDescription>`.
- **Watching:** none. The manuscript source watches `book.json`.
- **Switch:** `ContractsConfig.outlineCards` decides whether `ContractSources.create` includes the source, in both legacy and project mode. It comes last in the composite, so a contract file that uses the same path wins (decision 0300).
- The linter does not apply length checks to `outline` contracts, because cards are terse by nature (decision 0306).

## Alternatives considered
- Joining several notes for one target into a single contract: the separate notes stay visible, and each can be judged on its own.
- Slugifying section ids in paths: the scope carries the real id, and Neo ids (`sec-…`) are already path-safe.

## Consequences
Editing one card changes only that contract's fingerprint. Two cards on one section are verified separately.
