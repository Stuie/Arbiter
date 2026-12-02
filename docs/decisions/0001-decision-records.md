# 0001. Decisions are recorded and await owner validation

- Status: Proposed
- Date: 2026-12-01
- Workstream: ORC

## Context
The owner asked for autonomous execution: no stopping for simple questions, but sensible choices documented for later validation.

## Decision
Every non-obvious choice gets a short record in `docs/decisions/`, numbered by workstream range and marked Proposed. The owner reviews the index after implementation.

## Alternatives considered
- Pausing for questions: rejected by the owner.
- One long decisions file: harder to accept or reject item by item.

## Consequences
Some records may be rejected, which means follow-up work. The ranges stop parallel agents colliding on numbers.
