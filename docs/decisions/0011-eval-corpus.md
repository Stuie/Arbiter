# 0011. Public-domain evaluation corpus; live evals outside the unit tests

- Status: Proposed
- Date: 2026-12-01
- Workstream: ORC

## Context
Prompt changes, batching and model choice can't be judged without ground truth. The owner suggested well-known public-domain texts.

## Decision
- The corpus is built from public-domain chapters via Project Gutenberg, with the boilerplate stripped: Alice ch. 1 (also packaged as a synthetic Neo library with misleading ghost notes), A Christmas Carol stave 1 (long, to catch truncation), Pride and Prejudice ch. 1, and Macbeth I.3.
- It includes a deliberately altered copy of one chapter, so the model has to read rather than recall a famous book.
- Expected verdicts may list several acceptable statuses.
- Live-model evals run via `arbiter eval`, never inside `./gradlew test`.

## Alternatives considered
- Only the owner's manuscripts: private, and not available yet.
- Shakespeare only: drama is a weaker match for prose chapters. One scene is kept for format variety.

## Consequences
Famous texts tempt models to answer from memory. The altered variant and the "judge only from the text" rule counter that.
