# 0907. `arbiter` with no command exits 2

- Status: Proposed
- Date: 2026-12-01
- Workstream: FIX

## Context
Running `arbiter` with no command printed the help and exited 0, so a script that forgot the command looked successful. Decisions 0009 and 0853 make usage errors exit 2 (finding S-CLI-NOCMD).

## Decision
`ArbiterCli` catches Clikt's `PrintHelpMessage`. When it marks an error (no command given), the CLI prints the help and returns 2. `--help` prints the same help and returns 0.

## Alternatives considered
- Printing only a one-line usage: the full help is more useful to someone who typed the bare command.

## Consequences
Scripts can rely on exit 2 for every usage mistake.
