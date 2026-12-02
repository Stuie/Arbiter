# 0014. Implementation by a team of Opus agents

- Status: Proposed
- Date: 2026-12-01
- Workstream: ORC

## Context
The owner asked for the work to be done by multiple agents using Opus 5.5, not Fable, without pausing for simple questions.

## Decision
- All agents run on Opus 5.5. The work runs in phases:
  1. A foundation agent builds the shared types and interfaces.
  2. Six agents work in parallel in isolated git worktrees, each owning a set of files.
  3. An integrator merges their branches, then a CLI and docs agent finishes the user-facing layer.
  4. Two reviewers and a live-eval runner check the result.
  5. A fixer addresses what they find.
- Coordination happens through `docs/plan/IMPROVEMENT_PLAN.md` (shared contract, frozen interfaces, file ownership) and these decision records.

## Alternatives considered
- One agent doing everything in sequence: slower, and its context fills up.
- Every agent working in the same checkout: they would break each other's builds and Gradle locks would collide.

## Consequences
Merge conflicts are confined to the integration step. The project's own `.claude/agents` definitions were out of date, so the plan briefs agents directly, and the CLI/docs workstream updates those definitions.
