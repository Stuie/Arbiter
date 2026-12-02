# 0910. A cut-off reply is retried with a new seed, then split into single calls

- Status: Proposed
- Date: 2026-12-01
- Workstream: FIX

## Context
When a reply hit its output limit, the verifier retried once with a doubled budget and the same seed. At temperature 0 the retry usually looped the same way, and the whole batch became ERROR (live evaluation, docs/eval/RESULTS.md). Truncated calls also did not count their prompt tokens, so the token totals were too low, and nothing told the user a retry had happened.

## Decision
- On the first truncation the call is retried with double the output budget and the seed plus one, and the run records the warning "A reply from the model was cut off at its output limit and was asked for again with a larger budget."
- If the retry is also cut off and the call held more than one contract, each contract is asked about on its own, with the warning "The model's answer for a batch of contracts was cut off twice, so those contracts were checked one at a time." A single contract cut off twice is an ERROR, as before.
- `LlmOutputTruncatedException` carries the prompt tokens the backend reported, and the run adds them to its totals.
- `arbiter eval` lists each run's warnings in its report, so retries are visible there.

## Alternatives considered
- Raising the budget further instead: a looping model fills any budget.
- Splitting immediately on the first truncation: most first retries succeed, and one batched call is cheaper than several.

## Consequences
A bad batch can cost up to two batched calls plus one call per contract. The warnings make that cost visible.
