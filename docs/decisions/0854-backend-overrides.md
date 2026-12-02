# 0854. Command-line backend overrides

- Status: Proposed
- Date: 2026-12-01
- Workstream: CLI

## Context
Plan §5 gives `verify` `--backend`, `--model` and `--base-url`. The Phase 1 CLI had `--ollama-url` and a hard-coded model. A writer who usually runs Ollama should be able to try one chapter on a cloud model without editing `arbiter.yaml`.

## Decision
- The "Model options" group (`--backend`, `-m/--model`, `--base-url`, `--reasoning auto|low|medium|high|off`) is on `verify`, `watch`, `doctor`, `eval` and `init`. On `init`, the values are written into the new `arbiter.yaml`.
- Overrides apply over the project's `llm` section for this run only.
- **Changing the backend** (`--backend` differs from `llm.backend`) also clears `llm.model`, `llm.base_url` and `llm.api_key_env`. Those values belong to the other backend, so the new backend's defaults apply unless the same command line gives them again. Temperature, seed, timeout and reasoning are kept.
- `--ollama-url` is dropped; `--base-url` replaces it.
- There is no `--api-key` option. Keys come only from environment variables (decision 0010).
- `--reasoning` is an addition to §5. It is the quickest way to compare effort levels in `eval`.
- `--strategy batched|single` is on `verify`, `watch` and `eval`. `--no-cache` is only on `verify` and `watch`, because `eval` never uses the cache.

## Alternatives considered
- **Keep the configured model when switching backend.** `--backend anthropic` would then send `gpt-oss:20b` to Anthropic, which fails with a confusing "model not found".
- **An `--api-key` option.** It would put the key in shell history and process listings.

## Consequences
`arbiter verify --backend anthropic` works with only `ANTHROPIC_API_KEY` set. `arbiter verify --backend openai-compatible` still needs `--model`, because that backend has no default model (decision 0408).
