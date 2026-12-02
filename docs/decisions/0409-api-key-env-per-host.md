# 0409. Default API-key variables apply only to the provider's own host

- Status: Proposed
- Date: 2026-12-01
- Workstream: LLM

## Context
Decision 0010 reads keys only from environment variables, with defaults `OPENAI_API_KEY` and `ANTHROPIC_API_KEY`. The `openai-compatible` backend also talks to third parties (OpenRouter) and to local servers (LM Studio, llama.cpp) that need no key. Sending `OPENAI_API_KEY` to whatever `base_url` names would leak an OpenAI key to another company or to any server the URL points at.

## Decision
`LlmClients.create`:
- **`openai-compatible`:**
  - the key comes from `llm.api_key_env` when it is set;
  - otherwise from `OPENAI_API_KEY`, only when the base URL host is `api.openai.com`;
  - any other server gets no `Authorization` header unless `api_key_env` names a variable.
- **`anthropic`:**
  - the key comes from `llm.api_key_env`, else `ANTHROPIC_API_KEY` when the host is `api.anthropic.com`;
  - a custom `base_url` without `api_key_env` is a `ConfigException`.
- **`ollama`:** no key, unless `api_key_env` is set. It is then sent as a bearer token, for proxies or ollama.com.
- **Missing key:** a named variable that is unset or blank is an `LlmAuthException` naming the variable.
- **Never exposed:** key values are never logged, never put in messages, and never kept in a `toString()`. Clients are not data classes.

## Alternatives considered
- Always using the default variable: simple, but it leaks keys across providers.
- Requiring `api_key_env` for every cloud use: needless friction for the common OpenAI/Anthropic case.

## Consequences
OpenRouter users must set `api_key_env: OPENROUTER_API_KEY` (or similar). A 401 from a server that received no key says to set `llm.api_key_env`.
