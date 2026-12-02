# 0004. LLM defaults

- Status: Proposed
- Date: 2026-12-01
- Workstream: ORC

## Context
The prototype sent no context size (Ollama's default on this machine is 4096 tokens, so long chapters were silently truncated) and no temperature (gpt-oss defaults to 1).

## Decision
Default backend settings:
- Backend Ollama at `http://127.0.0.1:11434`, model `gpt-oss:20b`.
- Temperature 0, seed 42, request timeout 300 s.
- The context window is sized per request and always sent explicitly.
- Reasoning effort is chosen by contract category: low for must_establish, must_occur, state_after and outline; medium for must_achieve and must_not.
- Cloud backends are opt-in only.

## Alternatives considered
- Relying on `OLLAMA_CONTEXT_LENGTH` server config: invisible to Arbiter, and easy to get wrong.
- Higher temperature: gives varied verdicts for identical input.

## Consequences
Results are reproducible on one machine. A larger context window uses more VRAM; the LLM workstream measures how much.

Update (2026-12-01): the default temperature is now 1.0; see decision 0909. Temperature 0 made gpt-oss's reasoning loop until its output budget ran out.
