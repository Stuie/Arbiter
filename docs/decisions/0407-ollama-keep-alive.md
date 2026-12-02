# 0407. Ollama `keep_alive` of 10 minutes

- Status: Proposed
- Date: 2026-12-01
- Workstream: LLM

## Context
Plan §4 LLM requires `keep_alive` on every chat request. Loading gpt-oss:20b takes about 5–10 s warm and over a minute cold (decisions 0401, 0402). Watch mode re-verifies whenever the author saves, often several minutes apart. `LlmConfig` (frozen) has no keep-alive field.

## Decision
`OllamaClient` sends `keep_alive: "10m"` by default (`OllamaClient.DEFAULT_KEEP_ALIVE`). The constructor takes another duration, or null to send nothing and leave the server's `OLLAMA_KEEP_ALIVE` in charge. `LlmClients` uses the default.

## Alternatives considered
- Ollama's default (5 minutes): a writer pausing between saves often triggers a reload.
- Keeping the model loaded indefinitely (`-1`): holds about 12 GB of VRAM after Arbiter is done, which is unfriendly on a shared desktop GPU.
- Not sending it: the plan asks for it explicitly, and the server default is invisible to Arbiter.

## Consequences
VRAM stays occupied for up to 10 minutes after the last request. If owners want control, add `llm.keep_alive` to the config in a later phase (a frozen-file change).
