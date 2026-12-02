# 0706. Running the eval before ING and CON are merged

- Status: Proposed
- Date: 2026-12-01
- Workstream: EVL

## Context
`EvalRunner` must build sources through `ManuscriptSources.create` and `ContractSources.create`. On `v2-eval` these are the Phase 1 stand-ins:
- `ManuscriptSources.create` supports only the FILE source.
- `ContractSources.create` supports only a single legacy YAML file.
- The stand-in YAML parser still has F06/F11, so `chapter:` would become a contract.

None of the corpus cases (contract directories, Markdown, Neo) can load through them. The tests must stay green and still be meaningful.

## Decision
- **The factory seam.** `EvalRunner` takes a `CaseSourceFactory`. Its default, `CaseSourceFactory.PROJECT`, calls the real factories with the case's `arbiter.yaml` settings and case directory. The production code has no stand-in logic and needs no change at integration.
- **`EvalCorpusIntegrationTest` (real factories).**
  - It loads every case through `PROJECT` and checks:
    - no ERROR warnings;
    - the contract paths equal the expected paths;
    - quotes and absent words hold against the *ingested* text;
    - for Neo: no ⚑, two placeholders, five outline contracts, no note text in the text, and a scene break;
    - an oracle verifier scores 100%.
  - On this branch every case is **skipped**, through a JUnit assumption, when a factory throws `ConfigException` containing "not supported yet" (the stand-ins' message).
  - After integration the skips disappear, and the test fails if the real parsers disagree with the corpus.
- **Spec stand-in (`SpecContractReader`, test code).**
  - It implements the YAML, Markdown and outline-card path rules of plan §4 CON (decision 0701).
  - `EvalCorpusTest` uses it to check expected paths on this branch, and to run an oracle verifier and a contrary verifier over the five FILE cases. These use the real FILE `ManuscriptSources`.
- **Runner unit tests.** They use in-memory sources and two test verifiers:
  - a scripted `ChapterVerifier`;
  - a `ChapterVerifier` that asks a `FakeLlmClient` one question per contract. It covers tokens, ERROR results and backend failure.
- **`EvalRunnerLegacyVerifierTest`.** It runs the five FILE cases end to end through the stand-in `SimpleChapterVerifier`, with a `FakeLlmClient` acting as a perfect model, and checks a 100% pass rate with every expected quote located. It reads the contract path from the v1 prompt's `- Path:` line.

## Alternatives considered
- **Writing temporary Markdown, directory and Neo loaders in `ie.stu.arbiter.eval`.** This would duplicate ING and CON work in production code that would then need deleting.
- **Converting the corpus to legacy single-file YAML so it loads today.** This would test less, and would not match the intended layout (decision 0700).
- **Letting the integration test fail until merge.** The rules require a green build on this branch.

## Consequences
- **At integration, INT should:**
  1. Confirm `EvalCorpusIntegrationTest` runs and is not skipped.
  2. Fix any path mismatches in `expected.yaml` (decision 0701).
  3. Retarget `EvalRunnerLegacyVerifierTest` to the real verifier and `CaseSourceFactory.PROJECT`, adapting how it reads the contract path from the prompt, or delete it along with `SimpleChapterVerifier`.
- `SpecContractReader` can stay as an independent check of the spec, or be deleted once the integration test runs.
