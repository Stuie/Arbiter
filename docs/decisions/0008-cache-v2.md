# 0008. Cache v2 location, format and reuse policy

- Status: Proposed
- Date: 2026-12-01
- Workstream: ORC

## Context
The prototype cache reused results whenever the evidence quote still existed. That was unsound for must_not, state_after and hook-style contracts. It rarely hit because evidence was often paraphrased, and it ignored model and prompt changes.

## Decision
- **Storage:** JSON files under `.arbiter/cache/` in the project (or beside `contracts.yaml` in legacy mode), one per chapter, written atomically after every result.
- **Keys:** entries are keyed by contract path and fingerprinted by contract text, backend and model, and prompt version.
- **Reuse:** a result is reused when the chapter (or scoped section) text is unchanged. When the text has changed, a result is reused only if it is a satisfied must_establish or must_occur whose verified quotes still appear.
- **Legacy files:** old `arbiter-cache.yaml` files are ignored.

## Alternatives considered
- Fuzzy evidence matching to raise hit rates: makes unsound reuse more likely.
- No cache: too slow for the edit-and-recheck loop.

## Consequences
More re-verification after edits than before, but no stale verdicts. Faster batched runs offset the cost.
