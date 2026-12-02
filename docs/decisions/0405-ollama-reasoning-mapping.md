# 0405. Mapping reasoning effort to Ollama's `think`

- Status: Proposed
- Date: 2026-12-01
- Workstream: LLM

## Context
F17: reasoning effort must reach models that support it and never break models that don't. Ollama rejects `think` for models without the capability (HTTP 400, decision 0400). Models also differ in what `think` accepts: levels for gpt-oss, booleans for glm-4.7-flash and similar.

## Decision
When `LlmOptions.reasoning` is null, `think` is not sent, and the model's default applies. Otherwise the client uses the model's cached `/api/show`:
- **No `thinking` capability:** `think` is not sent, and the response gets the warning "Model X does not support reasoning; reasoning effort 'low' was ignored."
- **Capability present, with string levels in `thinking.values`:** the matching level (`low`/`medium`/`high`) is sent. If that level is not offered, the nearest offered level is used (ties go up), with a warning.
- **Capability present, boolean-only values:** `think: true` is sent, with a warning that the level could not be applied.
- **Capability present, values not listed (older servers):** `think: true` is sent, with a warning.
- **Capabilities unknown** (the `/api/show` reply was unusable): `think` is not sent, with a warning.

## Alternatives considered
- Mapping LOW to `false` on boolean-only models: low effort is not "no reasoning", and gpt-oss ignores `false` anyway (decision 0400).
- Sending `think` and retrying without it on HTTP 400: costs a round trip per request, and `/api/show` already answers the question.

## Consequences
The `reasoning: off` setting (null) leaves models that reason by default (gpt-oss, glm) reasoning at their default. That is the frozen `LlmOptions` contract: null means "send nothing".
