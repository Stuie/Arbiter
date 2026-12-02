# 0009. CLI output streams and exit codes

- Status: Proposed
- Date: 2026-12-01
- Workstream: ORC

## Context
The prototype printed status lines to stdout, which broke `--format json`. It also printed Java stack traces for user errors and always exited 0 after a run.

## Decision
- Reports go to stdout. Progress and diagnostics go to stderr.
- Exit codes:

  | Code | Meaning |
  |------|---------|
  | 0 | No results at or above the `--fail-on` threshold |
  | 1 | Contract problems |
  | 2 | Usage, config or input error |
  | 3 | Backend unreachable, auth failure or missing model |

  These match the codes in the existing cli-feature-developer agent spec.
- The default `--fail-on` is `problems`: any non-satisfied result.
- Stack traces appear only with `--debug`.

## Alternatives considered
- Defaulting `--fail-on` to `violated`: quieter, but hides missing beats.

## Consequences
`arbiter verify --format json > report.json` produces a valid file, and scripts or CI can rely on the exit status.
