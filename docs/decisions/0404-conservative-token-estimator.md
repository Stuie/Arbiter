# 0404. Conservative token estimator by character class

- Status: Proposed
- Date: 2026-12-01
- Workstream: LLM

## Context
Auto-sizing `num_ctx` (decision 0403) needs a prompt token count before sending. Ollama 0.35.1 has no tokenize endpoint, and bundling a tokenizer per model is heavy. An under-estimate means a silently cut chapter, while an over-estimate only costs a slightly larger window, which is almost free below 64k (decision 0402).

## Decision
`ConservativeTokenEstimator` splits text into runs of one character class:

| Class | Cost |
|---|---|
| Latin letters (incl. accented, U+00C0–U+024F) | 1 token per 4 letters per run |
| ASCII digits | 1 per 3 digits per run |
| Whitespace | free for a single space; 1 for a longer run or a line break |
| Han, kana, Hangul | 1.25 per character |
| Other scripts' letters | 1 per 2 letters per run |
| Characters outside the BMP (emoji) | 3 each |
| Everything else (punctuation, quotes, dashes) | 1 each |

The sum is multiplied by 1.1. A prompt adds 16 tokens per message and 256 for the chat template.

Measured against gpt-oss:20b on Ollama 0.35.1 (estimate before the 1.1 factor, divided by the real count):

| Text | Ratio |
|---|---|
| English prose | 1.38–1.39 |
| French | 1.19 |
| Chinese | 1.17 |
| Emoji-laden | 1.33 |
| Digit- and symbol-heavy | 1.11 |

A naive "characters ÷ 3" undercounted Chinese (0.96) and digit-heavy text (0.60), so it was rejected. Unit tests pin the measured samples at ≥ 1.2× after the factor, and the live test checks the estimate against the real `prompt_eval_count`.

## Alternatives considered
- Characters ÷ 4: undercounts everything but English.
- A bundled BPE tokenizer: exact for one model family only, a new dependency (build files are frozen), and wrong for other Ollama models.

## Consequences
English windows are about 1.5× larger than strictly needed, which is harmless on this machine. Very long non-English chapters reach the model's cap sooner than necessary. `TokenEstimator` is an interface, so a model-specific estimator can replace it later.
