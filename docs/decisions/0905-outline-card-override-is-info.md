# 0905. A contract file overriding an outline card is a note, not an error

- Status: Proposed
- Date: 2026-12-01
- Workstream: FIX

## Context
Decision 0305 says a contract file may override an outline card's `outline.chapter` contract by using the same path, so writers can rewrite a terse card in full. The merger treated every duplicate path as an ERROR, so the documented override made `verify` exit 1 and `contracts` report an error (finding S-DEC-0305).

## Decision
- When the dropped contract came from an outline card and the kept one did not, the merger records an INFO: "Outline card 'outline.chapter' is overridden by the contract at <file:line>". The file's contract is used.
- Every other duplicate path (file against file, card against card) stays an ERROR, as before.

## Alternatives considered
- No message at all: the writer could not tell why the card's text is not being checked.

## Consequences
INFO notes appear only with `--verbose`, so a deliberate override is quiet by default.
