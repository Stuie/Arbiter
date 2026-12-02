# 0806. What `doctor` checks, and how it reports

- Status: Proposed
- Date: 2026-12-01
- Workstream: INT

## Context
F12 needs the backend and model checked before a run, and plan §5 lists `arbiter doctor`. A writer with a broken setup needs every problem at once, not the first exception.

## Decision
`Arbiter.doctor(): DoctorReport` runs these checks, always in this order, and never throws for a problem it finds:
- **CONFIG:** which project was loaded (INFO when the facade was wired directly), and its warnings (WARNING).
- **SOURCE:** the chapter list can be read.
- **CHAPTERS:** every chapter loads, with word and placeholder counts. ERROR for unreadable chapters; WARNING for ingest warnings or no chapters.
- **CONTRACTS:** the contract sets of all loaded chapters plus `lint()`, de-duplicated and counted. ERROR when there are errors; WARNING for warnings or no contracts at all.
- **BACKEND:** the client can be created and `health()` says it is reachable.
- **MODEL:** the model is available. WARNING when the model lacks reasoning support and reasoning is not off.
- **CONTEXT:** compares the model's context length with:
  - the configured `context_tokens` (WARNING when larger);
  - the longest chapter, whose estimate is the conservative token count of its text, plus 2,048 tokens for the prompt, plus the output budget for one batch at the configured effort (WARNING when it does not fit).
- **CACHE:**
  - INFO when there is no project, caching is off in the config, or `--no-cache` options are in use;
  - WARNING when no safe folder exists (decision 0803);
  - otherwise a write probe: create and delete a temporary file, or check that the nearest existing ancestor is writable, without creating the folder.

Checks after a failed prerequisite are INFO ("skipped"), not errors. `DoctorReport.ok` is false for any ERROR. `backendUnavailable` is true for an ERROR in BACKEND or MODEL, so front ends can use the backend exit code. Doctor never sends a generation request; it only calls `health()`.

## Alternatives considered
- **Stop at the first failure.** The writer would fix problems one per run.
- **Send a tiny test prompt.** That is slow on a cold local model, and `health()` already answers reachability and model presence.

## Consequences
- The CLI maps the report to exit codes: 3 when `backendUnavailable`, 2 when not `ok`, else 0.
- The context estimate is deliberately conservative, so a borderline chapter may warn and still fit in practice.
