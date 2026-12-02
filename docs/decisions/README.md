# Decision records

Every non-obvious choice made while building Arbiter v2 is recorded here so the project owner can validate it. Records start as **Proposed**. The owner marks each **Accepted**, **Rejected**, or **Superseded by NNNN**.

## Number ranges

| Range | Workstream |
|-------|------------|
| 0001–0099 | Orchestrator |
| 0100–0199 | Foundation |
| 0200–0299 | Ingest, rules and normalization |
| 0300–0399 | Contracts |
| 0400–0499 | LLM backends |
| 0500–0599 | Verification and cache |
| 0600–0699 | Watching |
| 0700–0799 | Eval |
| 0800–0849 | Integration |
| 0850–0899 | CLI and docs |
| 0900–0999 | Fixes |

## Template

```markdown
# NNNN. Title

- Status: Proposed
- Date: YYYY-MM-DD
- Workstream: XXX

## Context
Why a choice was needed (1–4 sentences).

## Decision
What we chose, stated so someone can check the code against it.

## Alternatives considered
- Option: why not.

## Consequences
What this makes easier or harder; what to revisit.
```

## Index

<!-- Rebuilt by the CLI/docs workstream. -->
| # | Title | Status |
|---|-------|--------|
| 0001 | Decisions are recorded and await owner validation | Proposed |
| 0002 | Git workflow for v2 | Proposed |
| 0003 | Optional arbiter.yaml project config; legacy mode kept | Proposed |
| 0004 | LLM defaults | Proposed |
| 0005 | Batched verification by default | Proposed |
| 0006 | Neo integration is read-only, strips ghost text, uses outline cards | Proposed |
| 0007 | Normalize typography for matching only | Proposed |
| 0008 | Cache v2 location, format and reuse policy | Proposed |
| 0009 | CLI output streams and exit codes | Proposed |
| 0010 | API keys only from environment variables | Proposed |
| 0011 | Public-domain evaluation corpus; live evals outside the unit tests | Proposed |
| 0012 | GUI deferred; core built GUI-ready | Proposed |
| 0013 | Source formats in scope | Proposed |
| 0014 | Implementation by a team of Opus agents | Proposed |
