# 0003. Optional arbiter.yaml project config; legacy mode kept

- Status: Proposed
- Date: 2026-12-01
- Workstream: ORC

## Context
Neo libraries, single-file manuscripts and per-chapter folders need different settings (source, ingest rules, contract location, backend).

## Decision
- An optional `arbiter.yaml` is found by walking up from the working directory (schema in the plan, §3).
- Without one, the original behaviour still works: `draft.md` + `contracts.yaml` in the current folder, or `--draft` / `--contracts`.
- The file name `arbiter.yaml` was chosen over the `.arbiterrc.yaml` mentioned in the cli-feature-developer agent, because a visible, plainly named file is friendlier to writers.

## Alternatives considered
- CLI flags only: unwieldy for Neo and ingest rules.
- Hidden `.arbiterrc.yaml`: easy to lose.

## Consequences
One more file for multi-chapter projects. `arbiter init` scaffolds it.
