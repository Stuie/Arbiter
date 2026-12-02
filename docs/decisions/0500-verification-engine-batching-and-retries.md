# 0500. Verification engine: batching, retries and output budgets

- Status: Proposed
- Date: 2026-12-01
- Workstream: VER

## Context
Decision 0005 and plan §4 VER fix the outline: batch by reasoning tier, at most `maxBatchSize` per call, retry contracts missing from a batch reply once on their own, retry once with more output budget after truncation, and turn per-contract failures into ERROR. Several details were left open: group order, chunk sizes, what counts as "missing", what happens when a whole call fails, and how large the output budget is.

## Decision
- `DefaultChapterVerifier` is the only verifier. `SimpleChapterVerifier` is deleted. Each run is a `VerificationRun` holding the run's state.
- **Effort per contract:** null when `reasoningOff`; otherwise the fixed `VerifyOptions.reasoning` if set; otherwise the tier (LOW for must_establish, must_occur, state_after, outline; MEDIUM for must_achieve, must_not).
- **Grouping:** BATCHED groups contracts by that effort and runs the cheapest group first (none, LOW, MEDIUM, HIGH). Contract-set order is kept inside each group. A fixed effort, or reasoning off, gives a single group.
- **Chunking:** each group is split into the fewest calls of at most `maxBatchSize`, with sizes as even as possible (13 at max 12 become 7 + 6, not 12 + 1). SINGLE makes one call per contract, in order.
- **Missing or unusable items:** a contract is retried once on its own when it was in a call with other contracts and the reply did not answer it usably. That covers a left-out id, an invalid verdict for its category, a result with no verdict, or a reply that is not JSON at all. A one-contract call, whether from SINGLE, a one-item group or a retry, is not retried: at temperature 0 with a fixed seed, the same prompt would most likely give the same reply. Its failure becomes ERROR.
- **Truncation:** `LlmOutputTruncatedException` is retried once with the same prompt and twice the budget. Truncated again, every contract in that call becomes ERROR, with no further single retries (decision 0104).
- **Other call failures:** any other non-backend `ArbiterException` (response errors, context window exceeded) makes every contract in the call ERROR, with the exception's message. These are not retried; a smaller call would not fix them.
- **Backend unavailable** (`isBackendUnavailable`) stops the run at once, including during a retry, with `Failed` and the partial report.
- **Output budget** when `llmOptions.maxOutputTokens` is null: 512 + 320 per contract, plus a reasoning allowance. The allowance is LOW 1024 + 256 per contract, MEDIUM 2048 + 512 per contract, HIGH 4096 + 1024 per contract. With no effort sent, the MEDIUM allowance applies, because gpt-oss reasons at medium by default. A user-set `maxOutputTokens` is respected and doubled on retry.
- **Durations:** a batch's duration, including its truncation retry, is divided evenly among its contracts. `RunStats.cacheMisses` is `total - cacheHits`, so contracts with a missing section count as misses.
- **Response warnings:** `LlmResponse.warnings` become `Warning` events, de-duplicated within a run, so a per-call "reasoning not supported" notice appears once.

## Alternatives considered
- Retrying one-contract calls as well: doubles the calls for no likely gain with deterministic sampling.
- Re-splitting a twice-truncated batch into single calls: up to 2 + 2n calls for one batch, and decision 0104 already says truncation after the retry is an ERROR.
- Filling chunks greedily (12 + 1): the lone contract costs a whole pass over the chapter for little saving, and uneven batches make timing harder to read.
- A larger fixed output budget: backends size the context window from it (decision 0004), which costs VRAM on every call.

## Consequences
A malformed batch reply costs one extra call per affected contract, which is bounded. The budget numbers are a first guess: the eval run (RUN) and FIX should tune them, and bump `PROMPT_VERSION` only if the prompt changes. Truncation shows up as ERROR results with a clear message.
