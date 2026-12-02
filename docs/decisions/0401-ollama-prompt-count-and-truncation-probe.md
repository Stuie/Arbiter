# 0401. Ollama probe (b): prompt_eval_count, the prompt cache, silent truncation and reloads

- Status: Proposed
- Date: 2026-12-01
- Workstream: LLM

## Context
Plan §4 LLM asks for a truncation guard based on `prompt_eval_count`, and for an empirical check of how that count behaves when Ollama reuses a cached prompt prefix. F01 says prompts were silently truncated, but not how.

## Decision
Measured on Ollama 0.35.1 with gpt-oss:20b and a synthetic 15,000-character prompt (3,326 tokens):
- **Prefix-cache reuse:** a repeated prompt reported `prompt_eval_count` 3,326 again, with `prompt_eval_cached_count` 3,325, and prompt evaluation fell from 681 ms to 12 ms. Changing only the tail reported 3,326 with 3,306 cached. So `prompt_eval_count` is always the full prompt length, cached part included, and the guard can rely on it.
- **Over-long prompts are cut silently.** The server still returns HTTP 200 with no error or warning field, and keeps exactly `num_ctx / 2 + 2` tokens: 1,026 at `num_ctx` 2048, 1,538 at 3072, and 2,050 at 4096 (with a 6,600-token prompt).
- **Changing `num_ctx` reloads the model.** Each change, including changing back, cost about 5.4 s of `load_duration` with gpt-oss:20b, and the prompt cache is lost.
- Template overhead: a bare "Hi" counted 68 tokens, so gpt-oss's chat template adds 67.

Consequences built into the client (decision 0403):
- The guard warns when `prompt_eval_count >= num_ctx - 64`, and also when it lands within 2 tokens of `num_ctx / 2 + 2` while the estimate was clearly larger.
- Auto windows never shrink within a client (a high-water mark), so consecutive batches do not trigger reloads.

## Alternatives considered
- Relying on the plan's rule alone (`prompt_eval_count >= num_ctx - margin`): it never fires for Ollama's actual cut, which leaves the count at half the window.
- Throwing when the guard fires: the guard is a heuristic, and plan §4 asks for a warning. The real protection is sizing `num_ctx` so a cut cannot happen.
- Tokenizing exactly: Ollama 0.35.1 has no tokenize endpoint (`/api/tokenize` returns 404).

## Consequences
Silent truncation is prevented by sizing and flagged by the guard if the estimator is ever wrong. A future Ollama that rejects over-long prompts would make the half-window rule unnecessary but harmless.
