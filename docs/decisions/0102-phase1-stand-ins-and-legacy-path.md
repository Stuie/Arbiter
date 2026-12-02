# 0102. Phase 1 stand-ins; the v1 verifier and cache are bypassed

- Status: Proposed
- Date: 2026-12-01
- Workstream: FND

## Context
The plan asks for minimal implementations so `arbiter verify --draft X --contracts Y` keeps working through the new interfaces. It also asks Phase 1 to record whether the old `Verifier`/`CachedVerifier`/cache are adapted or bypassed.

## Decision
- **Bypassed, not adapted.**
  - `verifier/Verifier.kt`, `verifier/CachedVerifier.kt` and `cache/CacheManager.kt` are deleted.
  - `cache/VerificationCache.kt` (the v1 YAML cache model) stays, unused, as reference for VER. It is not wired to anything.
  - Until VER lands, every run re-verifies every contract. `--no-cache` is accepted and does nothing.
- **Stand-ins** (each class KDoc says which workstream replaces it):

  | Stand-in | Behaviour | Replaced by |
  |---|---|---|
  | `text/BasicTextNormalizer` | lower-case, curly quotes to ASCII, whitespace runs to one space, trimmed | ING |
  | `text/SimpleQuoteLocator` | exact `indexOf` on the normalized text, mapped back to original coordinates | ING |
  | `ingest/SingleFileSource` | one UTF-8 file = one chapter = one section `main`; strips BOM, normalizes line endings, joins paragraphs with `\n\n`; no ingest rules | ING |
  | `ingest/ManuscriptSources` body | `file` only; anything else throws `ConfigException` | ING |
  | `contracts/YamlFileContractSource` | one YAML file for every chapter; problems become ERROR warnings | CON |
  | `contracts/ContractSources` body | `legacyFile` only; anything else throws `ConfigException` | CON |
  | `contracts/YamlContractParser` | v1 parser moved unchanged in behaviour (F06, F11 still present) plus origin file and line | CON |
  | `llm/OllamaClient` + `LlmClients` body | `/api/generate`, maps options and errors; Ollama only; never sizes `num_ctx` itself | LLM |
  | `verifier/SimpleChapterVerifier`, `PromptBuilder`, `ResponseParser` | SINGLE strategy whatever the options say, v1 prompt, no cache, evidence located with `SimpleQuoteLocator`, `promptVersion = "v1-legacy"` | VER |
  | `Arbiter` facade | wiring plus `Arbiter.legacy(draft, contracts, llmConfig, options)` | INT |
  | `app` `VerifyCommand` and formatters | legacy flags only; stdout report, stderr progress; exit 2 for input errors, 3 for backend unavailable; no exit 1 yet | CLI |

- `ResponseParser` turns an unparseable reply, or one whose status the model calls "error", into an ERROR result instead of the v1 NOT_FOUND. It never invents a status.

## Alternatives considered
- Adapting `CachedVerifier` to the new model: VER redesigns the cache anyway (decision 0008). Adapting it would freeze a key format that is about to be replaced.

## Consequences
Phase 1 is slower than v1 on repeated runs, because nothing is cached. Phase 2 workstreams replace stand-ins in place and keep the class names where the plan names them.
