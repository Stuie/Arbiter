# 0403. Ollama context window: always explicit, auto-sized, never shrinking

- Status: Proposed
- Date: 2026-12-01
- Workstream: LLM

## Context
F01: the prototype never sent `num_ctx`, so Ollama used its 4096 default and silently cut chapters (decision 0401 shows how). Decision 0004 requires an explicit window on every request.

## Decision
`OllamaClient` always sends `options.num_ctx` and `options.num_predict` (`ContextSizing`).
- **Output budget** = `LlmOptions.maxOutputTokens`, or 8192 when null. It covers reasoning plus answer, and is sent as `num_predict`, so generation is never unbounded.
- **Explicit window** (`contextTokens` set, i.e. `llm.context_tokens: N`):
  - sent as given, capped at the model's context length from `/api/show`;
  - if the estimated prompt plus the output budget exceeds it → `ContextWindowExceededException`.
- **Auto window** (`contextTokens` null):
  - the estimated prompt (decision 0404) plus the output budget, rounded up to a multiple of 1024;
  - at least 8192 and at most the model's context length;
  - a requirement above the model's context length → `ContextWindowExceededException`, before anything is sent;
  - the window never drops below the largest auto window this client has already used, because every change reloads the model (about 5 s, decision 0401). It grows to the run's largest chapter and stays there.
- **Truncation guard:** the reply's `prompt_eval_count` adds a warning to `LlmResponse.warnings` when it is within 64 tokens of `num_ctx`, or when it sits at Ollama's half-window cut point (`num_ctx / 2 + 2`, ±2) while the estimate was clearly larger.
- `done_reason: "length"` → `LlmOutputTruncatedException` (partial text and token count kept), so VER can retry with a bigger budget.

## Alternatives considered
- Always the model's full context: 131072 spills to the CPU (decision 0402), and it is slow to load.
- Sizing per request without a high-water mark: batches of the same chapter straddle 1024 boundaries and reload the model.
- Coarser buckets (powers of two): fewer distinct sizes, but wasteful, and the high-water mark already avoids reloads.

## Consequences
- No Ollama request leaves without `num_ctx` (plan acceptance). With the default budget, a small request uses 9216.
- A long-running client keeps the largest window it has seen until it is closed.
- An explicit `context_tokens` must leave headroom for the conservative estimate, or the request is refused.
