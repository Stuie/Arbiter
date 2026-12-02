# 0010. API keys only from environment variables

- Status: Proposed
- Date: 2026-12-01
- Workstream: ORC

## Context
Cloud backends need secrets. Config files and caches are easy to share or commit by accident.

## Decision
API keys are read only from an environment variable. The config names the variable (`api_key_env`), with defaults `OPENAI_API_KEY` and `ANTHROPIC_API_KEY`. Keys are never written to config, cache, reports or logs.

## Alternatives considered
- A key field in `arbiter.yaml`: too easy to leak.
- The OS keychain: better UX, but more platform work. Reconsider when building the GUI.

## Consequences
Writers using cloud models have to set an environment variable for now.
