# 0909. Default temperature 1.0

- Status: Proposed
- Date: 2026-12-01
- Workstream: FIX

## Context
Decision 0004 chose temperature 0 for reproducible verdicts. The first live evaluation (docs/eval/RESULTS.md) found that at temperature 0 gpt-oss:20b often repeated one line of reasoning until its output budget ran out. Those calls were cut off, retried and then reported as ERROR. The same corpus at temperature 1.0 passed 165/176 trials (93.8%) against 147/176 (83.5%) at temperature 0. OpenAI also recommends sampling gpt-oss at 1.0.

## Decision
- `llm.temperature` defaults to 1.0, in `LlmConfig` and `LlmOptions`.
- The seed stays 42, so a run is still repeatable on one machine with one model build.
- `temperature: null` in `arbiter.yaml` still means "do not send" (the backend's default), and any other value is sent as given.

## Alternatives considered
- Keeping 0 and relying on retries: the retries hit the same loop.
- Per-model defaults: Arbiter does not know every model's recommended settings, and the corpus results are for gpt-oss.

## Consequences
Verdicts vary a little more between runs without a seed, which `arbiter eval --repeat` measures. The cache fingerprint does not include temperature (decision 0503), so cached verdicts from temperature 0 are reused until the text, contract, model or prompt version changes. The prompt version also changed in this round (decision 0912), so in practice they are re-verified.

Supersedes the temperature in decision 0004.
