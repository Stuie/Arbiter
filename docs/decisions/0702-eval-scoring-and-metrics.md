# 0702. Eval scoring, metrics and run policy

- Status: Proposed
- Date: 2026-12-01
- Workstream: EVL

## Context
The plan asks for these measures: pass rates, a confusion matrix, an ERROR count, an evidence-verified rate, timing, tokens and `--repeat` agreement. None of them is defined precisely yet. Two runs, or two models, can only be compared if every number has one meaning.

## Decision
- **Trials.** A trial is one expected verdict in one repetition of one case. It **passes** when the actual status is in the acceptable set. It **fails** otherwise, and `ERROR` always fails. It is **missing** when there is no result for that path, whether the path does not exist, the run stopped early, or the case did not load.
- **Pass rate.** It is `passed / trials`, so missing trials count against it. Metrics are reported overall, per case, per run, per category and per tag. A category comes from the contract when it was found, and otherwise from the path's first segment. Categories are listed in `ContractCategory` order and tags alphabetically.
- **Unscored contracts.** Contracts without an expectation are listed as `unscored` with a warning, and are not scored.
- **Confusion matrix.**
  - Rows are the *preferred* expected status (`satisfied`, `partial`, `not_found`, `violated`).
  - Columns are the actual status plus `error` and `missing`.
  - A lenient set therefore shows up as an off-diagonal cell, even when that cell is a pass.
- **Evidence.**
  - `quoteVerifiedRate` is located quotes divided by all quotes.
  - `verdictVerifiedRate` is verdicts with at least one located quote, divided by verdicts that need evidence.
  - Verdicts that need evidence are `SATISFIED` (except for `must_not`, where an absent anti-pattern has nothing to quote), `PARTIAL` and `VIOLATED`.
  - Both rates are computed over all results, scored or not.
- **Timing and tokens.**
  - `wallMs` covers the whole eval.
  - `verifyMs` is the sum of the chapter reports' `durationMs`.
  - `meanPerContractMs` is `verifyMs` divided by the number of results.
  - Token counts are sums, or null when the backend reported none.
- **Agreement (`repeat >= 2`).** The contracts compared are those with a result in every repetition. The rate is unanimous contracts divided by contracts compared. Every disagreement is listed with its status in each run. Agreement is computed per case and summed overall.
- **Run policy:**
  - The default `EvalOptions` sets `VerifyOptions(useCache = false)`, because an eval measures the model, not the cache.
  - Repetitions are case-major: case A runs 1 to N, then case B.
  - Every case is loaded before any verification, so configuration errors appear before any model time is spent.
  - Any exception while loading one case (an `ArbiterException`, or any other `Exception` except cancellation) becomes that case's error. The other cases still run.
  - `VerificationEvent.Failed` keeps the partial report.
  - When the failure is backend-unavailable and `stopOnBackendFailure` is set (the default), the eval stops. Every trial not yet run is marked missing with the reason `not run: …`, and the reason is recorded in `aborted`.
  - A verifier flow that ends without a terminal event counts as a run error.
- **Report output.** `EvalReport` is `@Serializable` with `schemaVersion = 1`. `EvalReportFormat.fromJson` ignores unknown keys. By default the raw chapter reports are kept (`includeRawReports`), so evidence and notes can be analysed afterwards.

## Alternatives considered
- **Excluding missing trials from the rate.** A run that crashed half-way would then look better than one that finished.
- **One confusion row per acceptable set.** This gives too many rows to read. The preferred status is what a reviewer would write.
- **Run-major repetitions.** These would separate a case's repeats in time and warm or cool the model differently. Case-major ordering also lets partial results be read per case.

## Consequences
- Pass rates are comparable across models, prompt versions and strategies.
- A lenient set can hide a model that always gives the weaker verdict. The confusion matrix shows this.
- The CLI should pass `useCache = false` unless the user asks otherwise, and map an `aborted` report to exit code 3.
