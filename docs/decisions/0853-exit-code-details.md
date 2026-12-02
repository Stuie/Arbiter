# 0853. Exit-code details beyond decision 0009

- Status: Proposed
- Date: 2026-12-01
- Workstream: CLI

## Context
Decision 0009 and plan §5 define codes 0–3 for `verify`. Several cases were left open: usage errors (Clikt's default is 1), unexpected exceptions, contract files with errors, runs with mixed outcomes, and the commands other than `verify`.

## Decision
- **Usage errors** (unknown option, bad choice, missing argument) exit **2**, not Clikt's 1. Code 1 stays reserved for contract problems. `ArbiterCli.execute` remaps the code.
- **Unexpected exceptions** (bugs) print "Arbiter stopped unexpectedly: …" with a hint to rerun with `--debug`, and exit **2**. Stack traces appear only with `--debug` (F14).
- **Contract files with errors:** a chapter whose contract set has errors is not verified, and `verify` exits **2** with a message. `--allow-contract-errors` checks the readable contracts anyway. The run then exits by its results, and the errors are still printed. `watch` always skips such chapters and keeps watching.
- **Mixed outcomes:** a run exits with the highest code that applies.
  - **3:** any chapter failed because the backend was unavailable (`ArbiterException.isBackendUnavailable`).
  - **2:** any other chapter failure, or a contract-lint ERROR not allowed by the flag.
  - **1:** any result triggers `--fail-on`.
  - **0:** otherwise.

  Reports finished before a failure are still printed, marked `INCOMPLETE`.
- **`--fail-on`** defaults to `verify.fail_on` in `arbiter.yaml`, else `problems`.
- **Other commands:**

  | Command | Exit status |
  |---|---|
  | `chapters`, `show`, `contracts` | 0, or 2 when a chapter cannot be read or a contract file has an ERROR |
  | `doctor` | 3 for a backend or model error, 2 for any other error, else 0 |
  | `watch` | 3 when the pre-flight fails, 2 for setup errors; Ctrl+C ends it with the JVM's interrupt status, 130 |
  | `eval` | 3 when the backend is unavailable or the run aborted, 2 when a case could not be loaded, else 0 whatever the pass rate |
  | `init` | 2 for any refusal, else 0 |

## Alternatives considered
- **Exit 1 for usage errors** (Clikt's default). Then a CI script could not tell a typo from a failing chapter.
- **Verify chapters with broken contract files by default.** The report would look complete while contracts were missing.

## Consequences
CI can treat 1 as "the prose needs work" and 2 or 3 as "fix the setup". Because `watch` never stops for a bad chapter, its exit code says little; use `verify` in CI.
