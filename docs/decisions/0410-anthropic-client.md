# 0410. Anthropic client: raw Messages API over Ktor, default model claude-opus-5-5

- Status: Proposed
- Date: 2026-12-01
- Workstream: LLM

## Context
F30 adds an Anthropic backend. Plan §4 LLM required loading the claude-api skill first and following it for API shape, headers, model ids and structured output. The skill recommends the official SDK (the Java SDK, for Kotlin), but this workstream cannot add dependencies (build files and the version catalog are frozen in Phase 2). Every client is also tested with Ktor `MockEngine`.

## Decision
`AnthropicClient` calls `POST https://api.anthropic.com/v1/messages` directly with Ktor, following the skill's raw-HTTP shapes:
- **Headers:** `x-api-key`, and `anthropic-version: 2026-10-21` (the skill's current version).
- **Default model `claude-opus-5-5`:** the skill's default for all work unless the user names another. Override it with `llm.model`, e.g. `claude-sonnet-5-5` or `claude-haiku-5-5` for lower cost.
- **`max_tokens`:** `maxOutputTokens`, or 16,000 (the skill's non-streaming default). Thinking counts toward it.
- **Structured output:** `output_config.format = {type: "json_schema", schema}`, per the skill (the old `output_format` is deprecated). The schema is adapted first by `JsonSchemas.forAnthropic`:
  - every object gets `additionalProperties: false`;
  - numeric, length, pattern and array-size constraints are removed (unsupported);
  - `oneOf` becomes `anyOf`.

  The verifier still validates the reply.
- **Reasoning:** when `LlmOptions.reasoning` is set, `thinking: {type: "adaptive"}` plus `output_config.effort` (`low`/`medium`/`high`). `budget_tokens` is not used (rejected on current models). When reasoning is null, nothing is sent, and the model's default applies (Opus 5.5: adaptive, effort medium).
- **`temperature` and `seed` are never sent:** API version 2026-10-21 rejects sampling parameters on every model, and the API has no seed. Anthropic runs are therefore not seed-reproducible.
- **Fallbacks:** for `claude-fable-5-2`, `claude-fable-5-1`, `claude-opus-5-5`, `claude-opus-5` and `claude-sonnet-5-5`, the request sends `fallbacks: "default"` with `anthropic-beta: server-side-fallback-2026-07-01`. The skill says to enable this by default and tell the user. A safety-classifier refusal (fiction can trip them) is then retried on a fallback model in the same call, and a reply served by another model adds a warning.
- **Reply handling:**
  - `stop_reason: "max_tokens"` → `LlmOutputTruncatedException`; `refusal` → `LlmResponseException` naming the category;
  - text blocks are joined; thinking text (empty by default) goes to `reasoning`;
  - prompt tokens = `input_tokens` + cache creation + cache read.
- **Errors:**
  - 401/402/403 → `LlmAuthException`;
  - 404 → `ModelNotFoundException`;
  - 400 "prompt is too long: N tokens > M" → `ContextWindowExceededException`;
  - 429/5xx/529 are retried per decision 0406, honouring `retry-after` and `x-should-retry`.
- **`health()`:** `GET /v1/models/{id}` gives availability, `max_input_tokens` and `capabilities.thinking.supported`.

## Alternatives considered
- The Anthropic Java SDK: the skill's preferred route. It needs new dependencies (frozen catalog), would bring a second HTTP stack and retry layer into the fat JAR, and cannot be tested with the shared MockEngine harness. Worth revisiting if the GUI needs streaming or tool use.
- A cheaper default (Sonnet/Haiku): the skill says never to downgrade on the user's behalf. Cost is the owner's call via `llm.model`.
- Prompt caching (`cache_control`): batches of one chapter could share a cached prefix only if VER puts the chapter text in its own block. Left for a follow-up once VER's prompt layout is settled.

## Consequences
- No live Anthropic call was made (no key in this environment). Request and response shapes are covered by MockEngine tests built from the skill's documented examples.
- Models older than the 4.6 family (e.g. `claude-haiku-4-5`) reject adaptive thinking: set `llm.reasoning: off` for them.
