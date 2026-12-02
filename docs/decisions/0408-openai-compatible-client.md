# 0408. OpenAI-compatible client: one dialect, learned from 400 replies

- Status: Proposed
- Date: 2026-12-01
- Workstream: LLM

## Context
F30: one `openai-compatible` backend must serve OpenAI, OpenRouter, LM Studio, llama.cpp server and vLLM. They disagree on details:
- some reasoning models reject `temperature: 0` and `max_tokens`;
- non-reasoning models reject `reasoning_effort`;
- LM Studio accepts `json_schema` but not `json_object`;
- some servers ignore `seed`.

## Decision
- **Endpoint:** `POST {base_url}/chat/completions` and `GET {base_url}/models`. `base_url` includes the version path (default `https://api.openai.com/v1`).
- **`llm.model` is required:** model namespaces differ per server, so there is no sensible default.
- **Request:** system and user messages, `temperature` and `seed` when set, and `reasoning_effort` (`low`/`medium`/`high`) when reasoning is set. The output limit is `max_completion_tokens` for api.openai.com and `max_tokens` for other hosts.
- **Schema:** sent as `response_format: {type: "json_schema", json_schema: {name, schema, strict}}`. `strict` is true only when every object in the schema is closed and lists all its properties as required, which is OpenAI's strict-mode rule (`JsonSchemas.isOpenAiStrictCompatible`).
- **Adapting:** on HTTP 400, the error's `param` (or, without one, a message naming the parameter together with words like "unsupported" or "unrecognized") decides the change:
  - drop `temperature`, `seed` or `reasoning_effort`;
  - swap `max_completion_tokens` and `max_tokens` (once);
  - step `json_schema` → `json_object` → no `response_format`.

  The request is retried. The narrower dialect is remembered for the client's lifetime, and each change except the token-field swap adds a warning to the response. At most 6 adaptations per request.
- **Errors:**
  - `finish_reason: "length"` → truncation; `refusal` / `content_filter` → `LlmResponseException`;
  - 401/403 → `LlmAuthException`, naming the variable, never the key;
  - 404 mentioning the model → `ModelNotFoundException`, other 404 → `LlmConnectionException` ("check base_url");
  - `context_length_exceeded` → `ContextWindowExceededException`, with the numbers parsed when present;
  - 429 `insufficient_quota` is not retried.
- **`health()`:** reads `/models`, and `context_length` / `max_model_len` / `max_context_length` / `context_window` when the server gives one. `supportsReasoning` is unknown (null).

## Alternatives considered
- Per-server presets (`openai`, `lmstudio`, …): more config surface, and still wrong when servers change.
- Failing on the first 400: users of reasoning models would have to know which parameters to switch off.

## Consequences
The first request to a picky server may take a few extra round trips. Warnings make the substitutions visible in the report. Untested against real cloud endpoints (no keys in this environment): MockEngine only.
