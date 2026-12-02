# 0406. Retries, backoff and timeouts for all LLM clients

- Status: Proposed
- Date: 2026-12-01
- Workstream: LLM

## Context
Plan §4 LLM requires bounded retries with backoff for connection errors, 5xx and 429 (at most 3 attempts), and F13 requires the configured `llm.timeout_seconds` to reach the HTTP client. A local Ollama can take minutes on one batch, so a careless retry policy could multiply the wait.

## Decision
One shared policy (`RetryPolicy`, `LlmHttp`) for Ollama, OpenAI-compatible and Anthropic clients:
- **Attempts:** at most 3.
- **What is retried:**
  - transport failures before a reply (connection refused, DNS, connect timeout);
  - HTTP 429 and any 5xx (Anthropic's 529 included);
  - any status the server marks `x-should-retry: true`.
  - `x-should-retry: false` stops retries.
- **Wait:**
  - the server's `retry-after-ms` or `Retry-After` (seconds), when it is at most 60 s;
  - with no hint, 1 s then 2 s (doubling, capped at 8 s);
  - a longer server hint is not waited for: the failure is reported at once.
- **Timeout:** `llm.timeout_seconds` is the whole-request timeout of every attempt (Ktor `HttpTimeout`, also set on the CIO engine). The TCP connect timeout is 10 s, or the request timeout if shorter. A request that times out is **not** retried; it becomes `LlmConnectionException` naming the setting.
- **After the last attempt:** a connection failure or a 429/5xx becomes `LlmConnectionException`, which is backend-unavailable (decision 0104). Other statuses are mapped per backend and never retried.
- **`health()`:** one attempt only, so a down server is reported immediately.
- **Delays:** `kotlinx.coroutines.delay`, so retries are cancellable (and use virtual time in tests).

## Alternatives considered
- Retrying timeouts: a busy local model would be asked to redo minutes of work, two more times.
- Jittered backoff: there is a single client per run, so it would only make tests nondeterministic.

## Consequences
Worst-case wait per request is about one timeout, plus 3 s of backoff, plus at most two server-requested waits of 60 s or less.
