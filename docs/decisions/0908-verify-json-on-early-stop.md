# 0908. `verify --format json` always prints one JSON document

- Status: Proposed
- Date: 2026-12-01
- Workstream: FIX

## Context
Decision 0851 says `--format json` prints one JSON document on stdout. When `verify` stopped before verifying anything (backend down, an unknown chapter name, no chapters, a config error after loading) it printed only the error on stderr, so a tool reading stdout got nothing to parse (finding S-ACC-CLI-2).

## Decision
- On an early stop with `--format json`, `verify` prints the same top-level shape as a normal run: `exitCode`, an empty `reports` list, the lint results gathered so far, and one entry in `failures` with `chapter: null`, the error, its type and `backendUnavailable`.
- The human-readable error still goes to stderr, and the exit code is unchanged.
- A config error while loading the project prints the same document, with `project` null.

## Alternatives considered
- A separate error shape (`{"error": ...}`): tools would need two parsers.

## Consequences
Tools can always parse stdout after `verify --format json`, and read `exitCode` and `failures` to see why nothing was verified.
