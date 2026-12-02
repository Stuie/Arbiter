# 0402. Ollama probe (c): gpt-oss:20b fits in VRAM up to num_ctx 65536

- Status: Proposed
- Date: 2026-12-01
- Workstream: LLM

## Context
Decision 0004 notes that a larger context window costs VRAM, and plan §4 LLM asks how gpt-oss:20b fits on the 16 GB RTX 4070 Ti SUPER at `num_ctx` 16384 and 32768. The answer bounds how generous auto-sizing (decision 0403) can be.

## Decision
`/api/ps` after loading gpt-oss:20b (MXFP4) on Ollama 0.35.1 at each window:

| num_ctx | size | size_vram | on GPU | load time |
|--------:|-----:|----------:|-------:|----------:|
| 8192 | 11.87 GiB | 11.87 GiB | 100% | 5.4 s |
| 16384 | 11.87 GiB | 11.87 GiB | 100% | 5.6 s |
| 32768 | 11.89 GiB | 11.89 GiB | 100% | 6.2 s |
| 65536 | 11.92 GiB | 11.92 GiB | 100% | 5.6 s |
| 131072 | 13.31 GiB | 10.64 GiB | 80% | 9.9 s |

- Both 16384 and 32768 fit entirely in VRAM, and windows up to 65536 cost almost nothing extra. The model's sliding-window attention keeps the KV cache small.
- At the full 131072 window, 20% of the model spills to system RAM, which slows generation.
- `/api/ps` also reports the loaded `context_length`.

## Alternatives considered
- Power-of-two windows only: they would reduce reloads, but VRAM is not the constraint below 64k, and the high-water mark already prevents most reloads.

## Consequences
- Auto-sizing does not need a VRAM-driven cap below the model's own limit on this machine.
- Windows between 65536 and 131072 were not measured; the spill to the CPU starts somewhere in that range.
- Because the estimate is conservative (decision 0404), an English chapter gets an auto window above 64k at roughly 28,000 words plus the default output budget.
- Other GPUs or models need their own measurement. The `doctor` command could show `/api/ps` figures (follow-up for CLI).
