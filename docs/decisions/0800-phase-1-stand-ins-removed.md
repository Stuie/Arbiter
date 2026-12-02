# 0800. Phase 1 stand-ins are removed; three Phase 1 pieces stay on purpose

- Status: Proposed
- Date: 2026-12-01
- Workstream: INT

## Context
Phase 1 workstreams worked against stand-ins for code owned by other workstreams. The plan asks the integrator to delete every stand-in that a Phase 2 implementation replaces, and to record any that are kept.

## Decision
- **Deleted:** `text/BasicTextNormalizer`, `text/SimpleQuoteLocator` and the `YamlFileContractSource` alias. VER had already deleted `SimpleChapterVerifier` and the old `VerificationCache`. The Phase 1 bodies of `ManuscriptSources`, `ContractSources`, `LlmClients`, `OllamaClient` and `SingleFileSource` were replaced in place by ING, CON and LLM.
- **Defaults now point at the real implementations:** `DefaultChapterVerifier` defaults to `TypographicNormalizer` and `TolerantQuoteLocator`.
- **Tests that used stand-ins now use the real classes.** Two fixtures changed meaning under the tolerant locator:
  - CachePolicyTest's "one quote gone" now uses a quote that is really absent.
  - EvidenceVerifierTest's "very short leftover" behaviour is kept by decision 0801.
- **EVL's Phase 1 test was retargeted.** `EvalRunnerLegacyVerifierTest` became `EvalRunnerDefaultVerifierTest`, which runs against `DefaultChapterVerifier` and `CaseSourceFactory.PROJECT`. The `assumeTrue(!isStandIn)` escape hatch in `EvalCorpusIntegrationTest` was removed, so the real sources must load every case.
- **One chapter selector.** EVL's case selector (`eval.ChapterSelector`) now delegates to the core `ChapterSelectors` (decision 0804), so `case.yaml` `chapter:` and CLI selectors resolve identically.
- **Kept, on purpose:**
  - `SpecContractReader` (eval test code). It is an independent reading of the contract spec that cross-checks CON's parser, not a stand-in.
  - `Arbiter.legacy(draft, contracts, …)`. The app's current `VerifyCommand` still calls it. It is now a thin wrapper over `ProjectLoader.legacy` + `Arbiter.open`, and CLI may delete it once `verify` is rebuilt.
  - The app's `VerifyCommand` and formatters. They are CLI-owned and are rebuilt in Phase 3. INT changed nothing in `app/`.

## Alternatives considered
- **Keep `SimpleQuoteLocator` as the verifier's default.** Exact matching would mark curly-quote and dash variants as unverified (F20, F23).
- **Keep the eval escape hatch.** It would hide a broken source behind skipped tests.

## Consequences
- No code path can silently fall back to Phase 1 behaviour.
- CLI should remove `Arbiter.legacy` once nothing calls it.

Update (2026-12-01): the rebuilt CLI removed `Arbiter.legacy`; legacy draft-and-contracts runs go through `ProjectLoader.legacy` and `Arbiter.open`.
