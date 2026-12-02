# 0002. Git workflow for v2

- Status: Proposed
- Date: 2026-12-01
- Workstream: ORC

## Context
The prototype had no commits. Parallel agents need a shared base to branch from.

## Decision
- The prototype is committed as a baseline on `main` (`ed49f82`).
- All v2 work happens on branch `v2`. Parallel workstreams use their own worktrees and branches (`v2-ingest`, `v2-contracts`, …), which are merged into `v2` by the integrator.
- Nothing is merged to `main` or pushed; there is no remote. The owner decides when `v2` lands.
- `.claude/settings.local.json`, `.arbiter/`, `arbiter-cache.yaml` and `eval/results/` are gitignored.

## Alternatives considered
- Working directly on `main`: no easy way to review or revert the whole effort.
- One branch with sequential agents: much slower.

## Consequences
`git diff main..v2` shows the entire change for review.
