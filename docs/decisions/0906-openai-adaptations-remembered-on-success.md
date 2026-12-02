# 0906. OpenAI-compatible adaptations: only for unsupported fields, kept only after success

- Status: Proposed
- Date: 2026-12-01
- Workstream: FIX

## Context
Decision 0408 lets the OpenAI-compatible client adapt to a 400 by dropping or renaming a parameter, and remember the adaptation. Two problems were found (finding C2-02). A 400 that rejected the token limit's value ("max_tokens is too large", "the valid range is [1, 8192]") was read as the field being unsupported, so the client switched fields and remembered the wrong one. And an adaptation was remembered as soon as it was tried, even if the adapted request then failed.

## Decision
- The token-field switch is skipped when the error text has a value word: too large, too small, too high, at most, at least, range, less than, greater than, maximum, minimum, exceed. The original 400 is then reported.
- The client remembers the adapted request shape only after a request in that shape succeeds.

## Alternatives considered
- Parsing each provider's error codes: there is no common format among OpenAI-compatible servers.

## Consequences
A server that rejects a value gets the user's clear error instead of a confusing second error about the other field. A run whose first adapted request fails tries the adaptation again on the next request, which costs one extra 400 at most.
