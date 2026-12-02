# 0005. Batched verification by default

- Status: Proposed
- Date: 2026-12-01
- Workstream: ORC

## Context
One call per contract re-reads the chapter and reasons from scratch each time, which is the main cause of multi-minute runs.

## Decision
- The default strategy sends each chapter's contracts in batches grouped by reasoning tier, at most 12 per call, and asks for a JSON array.
- Contracts missing from a batch reply are retried once on their own.
- The `single` strategy stays available.

## Alternatives considered
- One call for all contracts regardless of category: mixes cheap factual checks with expensive craft judgments.
- Concurrency instead of batching: doesn't help a single local GPU.

## Consequences
Far fewer model passes. A malformed batch reply affects several contracts, which is why the retry and ERROR status exist. The eval corpus measures any accuracy change.
