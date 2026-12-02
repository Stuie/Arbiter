# 0306. Composite contract source and the contract linter

- Status: Proposed
- Date: 2026-12-01
- Workstream: CON

## Context
A project can draw contracts from per-folder files, the contracts directory and outline cards at once. Plan §4 CON item 5 asks for a linter: empty or duplicate descriptions, very short or very long descriptions as INFO, `must_not` phrased as a positive, and duplicate paths. It does not say who runs the linter or how a positively phrased `must_not` is detected.

## Decision
- **`CompositeContractSource`** concatenates its sources in order and keeps paths unique (decision 0300). `watchTargets` and `lint` concatenate. `affectedChapters` is the union of the sources' answers, or null as soon as one source returns null.
- **`ContractSources.create` always returns a composite with the linter on.** Every `ContractSet` from it carries lint warnings after the parse warnings. The linter is pure and public (`ContractLinter.lint(set)`), so other callers can run it too.
- **Rules and severities:**
  - Duplicate path: ERROR.
  - Empty description: WARNING.
  - Same description as an earlier contract, ignoring case, spacing and end punctuation: WARNING.
  - Fewer than 3 or more than 60 words: INFO. `outline` contracts are exempt, because cards are terse. The thresholds are constructor parameters.
  - `must_not` that reads like a goal: WARNING. A description is flagged when:
    - it opens with a craft-goal imperative (`keep`, `maintain`, `ensure`, `show`, `make`, `use`, `stay`, `remain`, `focus`, `ground`, `convey`, `emphasize`, `highlight`, `preserve`, `retain`, `provide`, `deliver`, `earn`, `be`, `always`, `establish`, `build`) not directly followed by `no`/`not`/`never`/`nothing`/`none`; or
    - it contains `should`/`must`/`shall` not followed by a negation, or `need(s) to`.
    Openers such as `No …`, `Avoid …`, `Don't …` and `Never …`, noun phrases (`Exposition dump about the war`) and event verbs (`Reveal the killer`, which correctly means the reveal must not happen) are not flagged.
- Each lint warning starts with the contract path and carries the contract's file and line.

## Alternatives considered
- Leaving the linter to the integrator's `contracts` command: verification reports would then miss the polarity warning, which is the one that changes verdicts.
- An LLM-based phrasing check: costs a model call to lint, and is non-deterministic.
- Flagging every imperative under `must_not`: too many false positives for event contracts.

## Consequences
- INFO lint lines (for example a two-word `must_not`) appear in `ChapterVerificationReport.warnings` as rendered strings. Front ends that want a quieter verify view can filter the `ContractSet` by severity before verifying.
- The goal-word list is a heuristic and may need tuning once the eval corpus has run.
