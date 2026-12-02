# 0400. Ollama probe (a): `format` and `think` work together on gpt-oss:20b

- Status: Proposed
- Date: 2026-12-01
- Workstream: LLM

## Context
The verifier wants structured output (F18) and a reasoning-effort control (F17) in the same request. Plan §4 LLM asked whether Ollama 0.35.1 accepts `format` (a JSON Schema) together with `think` for gpt-oss:20b, and what the reply looks like. The client also needs to know, before sending `think`, which models accept it and in what form.

## Decision
Measured on Ollama 0.35.1, gpt-oss:20b, `/api/chat`, `stream: false`, temperature 0, seed 42:
- `format` (JSON Schema) plus `think: "low" | "high"` returns HTTP 200. `message.content` holds only the schema-conforming JSON, and `message.thinking` holds the reasoning separately (95 characters at low, 2,751 at high on the same prompt). The client returns `content` as `LlmResponse.text` and `thinking` as `LlmResponse.reasoning`.
- With `think` omitted, gpt-oss still reasons at its default level (medium). `think: true` is accepted, and `think: false` does not switch reasoning off: the model still produced about 1,000 characters of thinking.
- `format` does not add prompt tokens: `prompt_eval_count` was 136 with and without the schema. The schema is applied as a grammar, so the token estimate does not count it.
- `think` sent to a model without the capability (llama3.2:3b) is rejected with HTTP 400 `"llama3.2:3b" does not support thinking`. A missing model is HTTP 404 `model '…' not found` on both `/api/chat` and `/api/show`.
- `/api/show` reports `capabilities` (gpt-oss: `completion`, `tools`, `thinking`; llama3.2: `completion`, `tools`) and a top-level `thinking` object listing the values `think` accepts: gpt-oss `{"values": ["low","medium","high"], "default": "medium"}`; glm-4.7-flash `{"values": [false, true]}`; llama3.2 `{"values": [false]}`. The context length is `model_info["<general.architecture>.context_length"]` (gpt-oss: 131072).
- The reply has a new field, `prompt_eval_cached_count` (see decision 0401).

## Alternatives considered
- Asking for JSON in the prompt only (no `format`): it worked on this small probe, but a grammar is more reliable on long batched answers.
- Plain `format: "json"`: also works, but loses the schema's enums and required fields.

## Consequences
The Ollama client sends `format` and `think` together. It reads `/api/show` once per client to decide whether and how to send `think` (decision 0405). Re-run the probe after an Ollama upgrade.
