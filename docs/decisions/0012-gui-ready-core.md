# 0012. GUI deferred; core built GUI-ready

- Status: Proposed
- Date: 2026-12-01
- Workstream: ORC

## Context
A desktop companion window is the likely product surface, but the CLI comes first.

## Decision
- No GUI is built in this round.
- The core is shaped so a GUI can sit on top without rework:
  - long-running work is exposed as `Flow` events
  - evidence carries character spans
  - the file watcher, project model and all logic live in `arbiter-core`
  - core code never prints
- Compose Multiplatform Desktop is the expected GUI technology.

## Alternatives considered
- Building the GUI in parallel: the core API would keep shifting under it.

## Consequences
The CLI is a thin client of the same facade a GUI will use.
