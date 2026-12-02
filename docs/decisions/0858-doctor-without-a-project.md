# 0858. `doctor` without a usable project

- Status: Proposed
- Date: 2026-12-01
- Workstream: CLI

## Context
`Arbiter.doctor()` needs an opened project (decision 0806). A writer often runs `doctor` because nothing works yet: no `arbiter.yaml`, or one that does not parse. That is exactly when the backend check is most useful.

## Decision
When loading the project fails with a configuration error, `doctor` still reports:
- **CONFIG:** ERROR with the loader's message (for example "No arbiter.yaml found…").
- **SOURCE, CHAPTERS, CONTRACTS:** INFO, "skipped".
- **BACKEND, MODEL, CONTEXT:** checked with the default `llm` settings plus the command-line model options, through the same client factory and `health()` call as a project run.

The exit status follows decision 0806's mapping: 3 when the backend or model check fails, otherwise 2 because of the CONFIG error. `--format json` gives the same `{ok, exitCode, checks, health}` document either way.

## Alternatives considered
- **Exit at once with the configuration error.** The writer would not learn that Ollama is not running until the config is fixed.

## Consequences
With no project, `doctor` checks the default backend (Ollama at `127.0.0.1:11434`, `gpt-oss:20b`) unless options say otherwise. It cannot know the backend that the broken `arbiter.yaml` asked for.
