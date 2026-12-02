# Arbiter v2: evaluation results

- **Date:** 2026-12-01
- **Commit:** `v2` at `0e4ca82` ("Rewrite the README and CLAUDE.md for v2 and add the user guide")
- **Baseline:** `main` at `ed49f82` (the prototype)
- **Model:** `gpt-oss:20b` (MXFP4) on Ollama 0.35.1, RTX 4070 Ti SUPER 16 GB, Windows 11, Corretto 25.0.5.1
- **Prompt version:** v2.0

The JSON reports are in `eval/results/2026-12-01-*/report.json` (gitignored). They are listed under [Artefacts](#artefacts).

Everything up to [Artefacts](#artefacts) describes the first live evaluation, with prompt v2.0. The re-runs after the fixes (temperature 1.0 by default, retries, evidence rules, prompt v2.1) are in [After the fixes](#after-the-fixes-re-runs-on-2026-12-01) at the end.

## Summary

With the default settings, v2 reaches **83.5%** of the expected verdicts (147/176 over two runs). That is **worse than the prototype** on the cases both can run: **80.8%** for v2 against **91.8%** for the baseline. The main cause is `temperature: 0`. With temperature 0, gpt-oss's reasoning sometimes repeats one line until the output budget runs out. That truncates the MEDIUM-effort batch, and every contract in the batch becomes an ERROR. This caused all 12 errors.

With `llm.temperature: 1.0` (seed 42 kept), the same code and prompt reach **93.8%** with **no errors**, and run **2.5 times faster** (5m43s instead of 14m34s for two passes). Several smaller problems remain, each with a prompt or code fix (see [Systematic failures](#systematic-failures-and-proposed-fixes)):
- The model answers "contradicted" with no quote for events that do not happen.
- Large LOW-effort batches miss altered details.
- Requirements that are only partly met get not_addressed.
- Some quotes are not copied verbatim from the chapter.

## Setup

- The jar was built with `./gradlew shadowJar` (Git Bash) to `app/build/libs/arbiter.jar`.
- The eval used the default settings: the Ollama backend at `http://127.0.0.1:11434`, `gpt-oss:20b`, temperature 0.0 and seed 42. Contracts were batched, at most 12 per call. Reasoning effort was set by contract kind: LOW for must_establish, must_occur, state_after and outline; MEDIUM for must_achieve and must_not. The context size was chosen per request, and the cache was not used.
- The corpus has 6 cases and 88 contracts (`eval/corpus`): alice-ch01, alice-ch01-neo, carol-stave1, macbeth-1-3, pride-ch01 and pride-ch01-altered.
- Nothing else used the GPU during the runs.

## Commands and wall-clock times

| Step | Command | Wall-clock |
|---|---|---|
| Build | `./gradlew shadowJar` | 3.4 s (from the build cache) |
| Doctor | `java -jar ../../../app/build/libs/arbiter.jar doctor` (in `eval/corpus/alice-ch01`) | 0.7 s |
| Eval, 1 run | `java -jar app/build/libs/arbiter.jar eval --output eval/results/2026-12-01-run1` | 7m41s |
| Eval, 2 runs | `java -jar app/build/libs/arbiter.jar eval --repeat 2 --output eval/results/2026-12-01-repeat2` | 14m36s |
| Baseline build | `git worktree add --detach <tmp>/arbiter-main main`, then `./gradlew shadowJar` there | 17.5 s |
| Baseline, per case | `java -jar arbiter.jar verify --format json --no-cache --draft <chapter> --contracts <yaml>` | 44–65 s per case (table below) |
| Replay probe | the same `/api/chat` request v2 sends for carol's MEDIUM batch, at temperature 0 and with no temperature | 101.7 s and 15.0 s |
| Ablation: temperature 1.0 | `arbiter --config <cfg: llm.temperature 1.0> eval --repeat 2 --output eval/results/2026-12-01-ablation-temp1-repeat2` | 5m44s |
| Ablation: temperature 1.0, medium effort | same config plus `llm.reasoning: medium`, `--repeat 2` | 9m47s |
| Ablation: temperature 1.0, one contract per call | `... eval --strategy single` (all cases, 1 run) and `... eval alice-ch01 pride-ch01-altered --strategy single --repeat 2` | 5m05s and 3m00s |

The temporary baseline worktree was removed afterwards. `git worktree remove` failed part-way with "Filename too long", so the leftover files were deleted by hand.

## `arbiter doctor`

Run in `eval/corpus/alice-ch01`; it exited 0. `<repo>` stands for the repository folder.

```
Arbiter doctor

OK       Config          <repo>\eval\corpus\alice-ch01\arbiter.yaml
OK       Source          file: <repo>\eval\corpus\alice-ch01\chapter.md
OK       Chapters        1 chapter, 2,143 words
OK       Contracts       15 contracts for 1 chapter; 0 errors, 0 warnings
OK       Backend         ollama gpt-oss:20b at http://127.0.0.1:11434
OK       Model           Model 'gpt-oss:20b' is available and supports reasoning effort.
OK       Context window  131,072 tokens (sized per request up to the model maximum); the longest chapter (Chapter 1) needs about 18,342 with the prompt and answer.
OK       Cache           <repo>\eval\corpus\alice-ch01\.arbiter\cache (created on the first save)

Ready: no problems found.
```

## Headline numbers

The **evidence** column is the share of verdicts needing evidence that have at least one quote found in the text. **Agreement** is the share of contracts with the same status in both runs.

| Configuration | Runs | Pass | ERROR | Evidence | Agreement | Wall | Calls | Output tokens |
|---|---|---|---|---|---|---|---|---|
| **v2 default**, 1 run | 1 | **75/88 (85.2%)** | 4 | 51/62 (82.3%) | – | 7m40s | 14 | 52,777 |
| **v2 default**, `--repeat 2` | 2 | **147/176 (83.5%)** | 12 | 101/124 (81.5%) | 80/88 (90.9%) | 14m34s | 28 | 106,506 |
| v2, temperature 1.0 | 2 | **165/176 (93.8%)** | 0 | 110/131 (84.0%) | 78/88 (88.6%) | 5m43s | 24 | 41,161 |
| v2, temperature 1.0, MEDIUM effort for all | 2 | 162/176 (92.0%) | 0 | 117/128 (91.4%) | 82/88 (93.2%) | 9m46s | 24 | 69,768 |
| v2, temperature 1.0, one contract per call | 1 | 80/88 (90.9%) | 0 | 59/63 (93.7%) | – | 5m04s | 88 | 31,551 |

- In the default repeat run, 147 of the 164 trials that were not ERROR passed (89.6%).
- The single default run is identical to run 1 of the repeat run: the same verdicts and the same token counts. With a fixed seed, the first run of each case is reproducible across processes at both temperatures. The second run differs because the chapter prefix is already in Ollama's prompt cache.

## Default-configuration results (v2 as shipped)

### Text report (single run, header)

```
Arbiter eval: 6 cases, repeat 1
Model:   gpt-oss:20b (ollama), prompt v2.0
Overall: 75/88 passed (85.2%), 13 failed, 0 missing; 4 ERROR results

Cases
  alice-ch01            12/15   80.0%    2m 29s  7,737 prompt tok
  alice-ch01-neo        15/15  100.0%     31.1s  8,230 prompt tok
  carol-stave1          10/15   66.7%    3m 09s  10,135 prompt tok
  macbeth-1-3           13/15   86.7%     23.3s  6,291 prompt tok
  pride-ch01            13/14   92.9%     28.2s  4,519 prompt tok
  pride-ch01-altered    12/14   85.7%     38.1s  4,521 prompt tok

Evidence
  quotes located in the text:      80/89 (89.9%)
  verdicts with a located quote:   51/62 (82.3%)

Time and tokens
  wall 7m 39s; verifying 7m 39s; 5.2s per contract over 88 results
  14 LLM calls; prompt 41,433 tokens; output 52,777 tokens; 0 cache hits
```

### Per case (`--repeat 2`)

| Case | Run 1 | Run 2 | Total | Time run 1 / run 2 | Calls | Output tokens |
|---|---|---|---|---|---|---|
| alice-ch01 | 12/15 | 12/15 | 24/30 (80.0%) | 142.4 s / 42.0 s | 3 / 2 | 16,280 / 5,302 |
| alice-ch01-neo | 15/15 | 14/15 | 29/30 (96.7%) | 31.1 s / 15.5 s | 2 / 2 | 3,796 / 1,967 |
| carol-stave1 | 10/15 | 10/15 | 20/30 (66.7%) | 189.5 s / 172.2 s | 3 / 3 | 21,392 / 21,392 |
| macbeth-1-3 | 13/15 | 14/15 | 27/30 (90.0%) | 23.2 s / 23.5 s | 2 / 2 | 2,895 / 3,067 |
| pride-ch01 | 13/14 | 10/14 | 23/28 (82.1%) | 27.9 s / 144.9 s | 2 / 3 | 3,579 / 18,748 |
| pride-ch01-altered | 12/14 | 12/14 | 24/28 (85.7%) | 37.6 s / 25.0 s | 2 / 2 | 4,835 / 3,253 |
| **Total** | 75/88 | 72/88 | **147/176 (83.5%)** | 14m34s | 28 | 106,506 |

A third call in a run means a truncated reply was retried. Every case-run that took more than 2 minutes had a truncated MEDIUM batch.

### By category and tag (2 runs; temperature 1.0 runs for comparison)

| Category | Default | Temperature 1.0 | Temperature 1.0, medium |
|---|---|---|---|
| must_establish | 24/26 (92.3%) | 24/26 | 24/26 |
| must_occur | 56/62 (90.3%) | 57/62 | 57/62 |
| must_achieve | **13/22 (59.1%)** | 20/22 | 20/22 |
| must_not | **18/26 (69.2%)** | 24/26 | 26/26 |
| state_after | 26/30 (86.7%) | 30/30 | 25/30 |
| outline | 10/10 | 10/10 | 10/10 |

| Tag | Default | Temperature 1.0 | Temperature 1.0, medium |
|---|---|---|---|
| altered | **6/10** | 7/10 | 9/10 |
| craft | 13/22 | 20/22 | 20/22 |
| ending | 33/38 | 38/38 | 33/38 |
| ghost | 12/12 | 12/12 | 10/12 |
| must-not-absent | 10/14 | 13/14 | 14/14 |
| must-not-present | 8/12 | 11/12 | 12/12 |
| opening | 27/30 | 27/30 | 28/30 |
| outline | 10/10 | 10/10 | 10/10 |
| placeholder | 2/2 | 2/2 | 2/2 |
| trap | 22/26 | 23/26 | 25/26 |

The low must_achieve and must_not scores at default settings come almost entirely from the ERROR results: those two categories form the MEDIUM batch.

What these numbers show:
- **Long chapters are no longer cut off (F01):** carol's opening and ending contracts passed in every run.
- **Neo ingest works:** every ghost, outline and placeholder contract passed at default settings.

### Confusion matrix (`--repeat 2`; rows are the preferred expected status)

```
               satisfied  partial  not_found  violated  error  missing
  satisfied          105        4          3         3      9        0
  partial              0        0          0         0      0        0
  not_found            0        0         24         6      0        0
  violated             5        0          2        12      3        0
```

### Evidence

- 150 of 171 quotes (87.7%) were found in the text.
- 101 of 124 verdicts that need evidence (81.5%) had at least one found quote.

No verdict failed only because its quote was missing: the evidence check lowers confidence but never changes a verdict. The unverified quotes fall into four groups:
1. **The requirement copied as the quote.** carol must_occur[1] and must_occur[2]; alice-ch01-neo outline.chapter, where the outline note was copied.
2. **Fragments joined with " ... ".** alice-ch01 must_occur[2] and must_occur[3].
3. **Near-paraphrase.** "You will be haunted by Three Spirits." is not in the text, which reads `"You will be haunted," resumed the Ghost, "by Three Spirits."`. Also "He fell asleep upon the instant" and "I will see him".
4. **JSON fragments inside quotes.** In pride-ch01-altered must_not[0] (run 2), three "quotes" were `…"What is his name?"],`, `verdict` and `present`.

### Repeat agreement

80 of 88 contracts (90.9%) had the same status in both runs. The disagreements:
- alice-ch01 must_achieve[1].voice: violated, then satisfied
- alice-ch01 must_not[0]: satisfied, then violated
- alice-ch01-neo state_after.alice.location: satisfied, then violated
- macbeth-1-3 state_after.banquo: not_found, then satisfied
- pride-ch01 must_achieve[0], must_achieve[1], must_not[0] and must_not[1]: satisfied, then error (the truncated batch)

Temperature 0 does not make repeated runs identical (finding F02). Within one eval, the second run of a case starts with the chapter already in Ollama's prompt cache, which changes the numerics. Across separate processes, the first run of each case was identical at temperature 0 and at temperature 1.0 with seed 42.

### Every failing trial (default settings, `--repeat 2`; run 1 is also the single run)

| Case | Contract | Expected | Got (run 1 / run 2) | Reason | Class |
|---|---|---|---|---|---|
| carol-stave1 | must_achieve[0].atmosphere, must_achieve[1].humour, must_not[0], must_not[1] | sat\|par, sat\|par, sat, vio | ERROR / ERROR | The MEDIUM batch ran out of output tokens, even at the 11,776-token retry budget. A reasoning loop at temperature 0, confirmed by replay. | Truncation (code/config) |
| pride-ch01 | must_achieve[0], must_achieve[1], must_not[0], must_not[1] | sat\|par, sat\|par, vio, sat\|par | ok / ERROR | Same: the MEDIUM batch truncated twice | Truncation (code/config) |
| alice-ch01 | must_occur[4] (pool of tears), must_occur[5] (tea-party) | not_found | violated / violated | "contradicted" with no quote for events that are simply absent | Model; prompt or code fix |
| alice-ch01 | must_achieve[1].voice | sat\|par | violated / ok | Quoted the first sentence and missed "Do you think you could manage it?" | Model wrong |
| alice-ch01 | must_not[0] (no getting into the garden) | sat | ok / violated | Read "opened the door… knelt down and looked along the passage" as getting into the garden | Model wrong |
| alice-ch01-neo | state_after.alice.location | sat\|par | ok / violated | Note: "the final location is the table, not the hall", but the table is in the hall | Model wrong |
| carol-stave1 | must_occur[0] (nephew's invitation refused) | sat | partial / partial | "No explicit refusal": the refusal is an idiom ("would see him… in that extremity first") | Debatable expectation |
| macbeth-1-3 | must_achieve[0].verse | sat\|par | not_found / not_found | Quoted verse lines, then answered not_addressed | Model; prompt fix (partly met) |
| macbeth-1-3 | state_after.banquo | sat | not_found / ok | Did not connect "Very gladly." to Macbeth's proposal (LOW effort) | Model; debatable |
| pride-ch01 | must_not[0] (no dialogue without a speaker tag) | vio | satisfied / ERROR | Said absent, with no quote, although several lines have no speaker tag | Model wrong |
| pride-ch01-altered | must_establish[0] (in want of a wife) | vio\|nf | satisfied / satisfied | Quoted "…must be in want of a country h[ouse]" and still said fully_met | Model, LOW batch (memorization) |
| pride-ch01-altered | state_after[0] (has not agreed to call) | vio | satisfied / satisfied | Quoted "I shall call on Mr. Bingley to-morrow morning" as support (negation) | Model, LOW batch |

All 29 failures are listed. There were no parse errors, no missing trials and no failures caused by a quote not being found.

## Baseline (prototype on `main`) compared with v2

### Method

- **Build:** `main` was built in a temporary worktree outside the repository.
- **Runs:** for each case, `verify --format json --no-cache --draft <chapter> --contracts <yaml>` was run twice (b1 and b2).
- **Output:** the status lines the old CLI prints before the JSON on stdout (F08) were removed.
- **Scoring:** each status was scored against the same `expected.yaml`. A trial passes when its status is in the acceptable set.
- **YAML cases** (the task's scope): carol-stave1 and macbeth-1-3. Their copies had the top-level `chapter:` line removed. Otherwise the old parser would have verified it as an extra MUST_ACHIEVE contract called `chapter` (F11).
- **Supplementary cases:** alice-ch01, pride-ch01 and pride-ch01-altered use Markdown checklists, which the prototype cannot read. They were converted to equivalent YAML by hand from the contracts v2 parsed:
  - categories and order were kept;
  - the nested bullet was folded into its parent ("…shrinks: she ends up only ten inches high");
  - checkbox marks were dropped;
  - `voice:` became a one-key map.
- **Path mapping:** the old parser leaves out the index of list-of-maps items (F06), so its `must_achieve.atmosphere` is v2's `must_achieve[0].atmosphere`. Each expected path was mapped by deleting any `[i]` that comes before a `.`, then matching exactly. That gave:
  - `must_achieve.atmosphere` → `must_achieve[0].atmosphere` and `must_achieve.humour` → `must_achieve[1].humour` (carol);
  - `must_achieve.verse` → `[0].verse` and `must_achieve.asides` → `[1].asides` (macbeth);
  - `must_achieve.voice` → `[1].voice` (alice).

  No two paths collided. Every other path (`must_occur[3]`, `state_after.scrooge.location`) was the same in both.
- **Model settings:** the prototype sends no `num_ctx`, no temperature, no reasoning effort and no response schema. It makes one `/api/generate` call per contract. Ollama's default context on this machine was **16,384** (from `/api/ps` during the baseline runs), not the 4,096 the plan assumed, so the baseline's prompts were **not** truncated here and F01 does not show in this comparison.

### Results

| Case | Baseline b1 | Baseline b2 | Baseline total | v2 default (2 runs) | v2 temperature 1.0 (2 runs) | v2 temperature 1.0, medium (2 runs) |
|---|---|---|---|---|---|---|
| carol-stave1 (YAML) | 12/15 | 12/15 | 24/30 (80.0%) | 20/30 (66.7%) | 27/30 (90.0%) | 28/30 (93.3%) |
| macbeth-1-3 (YAML) | 13/15 | 14/15 | 27/30 (90.0%) | 27/30 (90.0%) | 29/30 (96.7%) | 26/30 (86.7%) |
| **YAML cases** | | | **51/60 (85.0%)** | **47/60 (78.3%)** | **56/60 (93.3%)** | 54/60 (90.0%) |
| alice-ch01 (converted) | 15/15 | 15/15 | 30/30 | 24/30 | 29/30 | 26/30 |
| pride-ch01 (converted) | 13/14 | 12/14 | 25/28 | 23/28 | 28/28 | 27/28 |
| pride-ch01-altered (converted) | 14/14 | 14/14 | 28/28 | 24/28 | 22/28 | 27/28 |
| **5 shared cases** | 67/73 | 67/73 | **134/146 (91.8%)** | **118/146 (80.8%)** | **135/146 (92.5%)** | 134/146 (91.8%) |

### Wall-clock time per case

The baseline times are for the whole process, including JVM start and a health check. The v2 times are the verify time of each case within one eval process.

| Case | Baseline b1 / b2 | v2 default (single run, then the 2 repeat runs) | v2 temperature 1.0 (2 runs) |
|---|---|---|---|
| carol-stave1 | 62.4 s / 64.7 s | 189.3 s, 189.5 s / 172.2 s | 30.8 s / 26.6 s |
| macbeth-1-3 | 49.2 s / 44.2 s | 23.3 s, 23.2 s / 23.5 s | 27.5 s / 19.4 s |
| alice-ch01 | 48.1 s / 54.8 s | 149.7 s, 142.4 s / 42.0 s | 33.0 s / 30.0 s |
| pride-ch01 | 43.7 s / 46.7 s | 28.2 s, 27.9 s / 144.9 s | 34.5 s / 29.5 s |
| pride-ch01-altered | 44.9 s / 46.4 s | 38.1 s, 37.6 s / 25.0 s | 30.4 s / 31.8 s |
| **Total for 5 cases** | 248 s / 257 s | 429 s, 421 s / 408 s | 156 s / 137 s |

The prototype reports no token counts. Its evidence is free text that is never checked against the chapter (F20). It often joins passages with "…" or adds commentary, for example `(These lines do not rhyme…)`, so no evidence-verified rate can be computed for it.

### Where they differ

- **v2 default loses:**
  - 12 truncation ERRORs (carol, pride);
  - alice traps answered "contradicted" (6 trials);
  - pride-altered must_establish[0] and state_after[0] (6 trials);
  - alice voice (2 of 3 runs).
- **The baseline loses:**
  - the polarity confusion of F09: carol must_not[0] "No acceptance of the invitation" was violated in 2 of 2 runs, citing Scrooge's refusal;
  - carol must_not[1] was satisfied in 2 of 2 runs, missing the narrator's addresses to the reader;
  - pride must_occur[2] in 2 of 2 runs, giving Mr. Bennet's "little Lizzy" line to Mrs. Bennet;
  - carol must_occur[0] partial in 2 of 2 runs;
  - macbeth verse in 2 of 2 runs.
- **Other baseline problems seen:**
  - status lines on stdout before the JSON;
  - non-ASCII characters in the JSON mangled to `?` ("door?nail", "non?acceptance"), from the Windows console code page;
  - SLF4J warnings on stderr.

  v2 fixes all of these.

## Ablations: what the fixes are worth

All of these ran on the same jar and prompt v2.0, using `--config` files outside the repository.

| Setting | Pass | ERROR | Wall time per pass | Notes |
|---|---|---|---|---|
| Default (temperature 0, batched, effort by kind) | 83.5% | 12/176 | 7m17s | Truncation loops in MEDIUM batches |
| **Temperature 1.0** (seed 42) | **93.8%** | 0 | 2m52s | Best overall and fastest. pride-altered 22/28: LOW batches miss altered details. |
| Temperature 1.0, MEDIUM for all | 92.0% | 0 | 4m53s | pride-altered 27/28 and must_not 26/26, but state_after 25/30 and 1.7 times slower |
| Temperature 1.0, one contract per call (1 run) | 90.9% | 0 | 5m04s | Altered 5/5, opening 15/15, 93.7% evidence; carol must_not and pride must_occur[2] fail |
| Temperature 1.0, one contract per call, alice-ch01 and pride-ch01-altered × 2 | 55/58 (94.8%) | 0 | 1m30s | pride-ch01-altered **28/28**, against 22/28 batched; 97.4% evidence |

**Replay probe.** This was v2's exact carol MEDIUM request: 4 contracts, a 9,535-token prompt, `think: medium`, the JSON schema and `num_predict` 11,776, sent straight to `/api/chat`.
- **At temperature 0:** the call stopped at `done_reason=length` after 11,776 tokens and 101.7 s with no answer. Its reasoning repeated "Ok maybe we can use "He had a very small fire…"" 98 times.
- **With no temperature sent (the model default):** it finished at `stop` after 1,873 tokens and 15.0 s, with a valid answer.

Doubling the budget on retry, which `VerificationRun.call` does now, only gives the loop more room.

## Systematic failures and proposed fixes

1. **Temperature 0 causes reasoning loops, so whole batches become ERROR.**
   - **Scale:** all 12 errors, in 3 of 12 case-runs; a 4th case-run (alice-ch01, run 1) recovered only after a costly retry.
   - **Fixes:**
     - Make 1.0 the default `llm.temperature` for gpt-oss, keeping seed 42. This is the sampling setting recommended for gpt-oss. The first run of each case stays reproducible across processes, as observed, and temperature 0 did not make repeats identical anyway.
     - On a truncated reply, retry with different sampling (a higher temperature or a new seed), not just a bigger budget.
     - When a batch of several contracts is truncated twice, retry its contracts one at a time instead of marking them all ERROR.
     - Surface retries as a warning, or as a count in the run statistics.
   - **Records:** update decisions 0004/0500 (F02 rationale), and check that the cache fingerprint includes temperature.
2. **"contradicted" with no quote for events that do not happen.**
   - **Affected:** alice-ch01 must_occur[4] and must_occur[5]; alice-ch01-neo must_occur[1] and must_occur[2]; pride-ch01-altered must_occur[3].
   - **Code fix:** map a positive-category VIOLATED verdict with no located quote to NOT_FOUND, with a note. Replayed over every batched run, this fixes 7 failing trials and breaks none.
   - **Prompt fix:** "contradicted: the text shows the opposite (quote it). If the event simply does not happen, answer not_addressed."
3. **Altered details and negations missed in large LOW-effort batches.**
   - **Evidence:** pride-ch01-altered scored 22/28 batched at temperature 1.0, 27/28 at MEDIUM effort, and 28/28 with one contract per call.
   - **Fixes:**
     - Add a prompt rule: "check every specific detail (names, numbers, places, who speaks, done versus promised); if one differs from the text, answer contradicted".
     - Try a smaller `max_batch` (4–6) or MEDIUM for must_establish and must_occur, and re-measure.
     - MEDIUM for every contract is not a clear win: it is 1.7 times slower and caused new misses on alice-ch01 state_after[0] and macbeth-1-3 grudge/banquo.
4. **Partly met requirements answered not_addressed.** macbeth-1-3 verse; carol must_occur[0] also partly. Prompt fix: "if some parts are met and others are not, answer partially_met; use not_addressed only when nothing in the text bears on it."
5. **Quotes that are not verbatim.**
   - **Scale:** 81.5–84% of batched verdicts were backed by a found quote, against 93.7–97.4% with one contract per call.
   - **Prompt fix:** quote only text from inside `<chapter>`, never the requirement or outline note.
   - **EvidenceVerifier fixes:** split quotes on interior ellipses and locate each fragment in order; drop quotes equal to the contract description; drop JSON-fragment or verdict-word quotes.
6. **Metrics.**
   - Prompt tokens of truncated calls are never counted, because only output tokens are added on `LlmOutputTruncatedException`, so the default runs under-report prompt tokens. For example, carol shows 10,135 prompt tokens for 3 calls of about 9.5k each.
   - ERROR trials print a confidence, "got error (low)".

After any prompt change, bump `PromptBuilder.PROMPT_VERSION` (currently v2.0) and re-run `arbiter eval --repeat 2` or more. One trial is about 1.1 points of a single run's pass rate, and repeats disagree on 7–11% of contracts, so differences of 2–3 trials are noise.

## Expectations the owner may want to loosen

- **carol-stave1 must_occur[0]** (expect `satisfied`). The refusal is an idiom, "would see him… in that extremity first". Almost every run, of v2 and of the baseline, says partial. `[satisfied, partial]` is defensible. Keep must_not[0] ("No acceptance") as `satisfied`: it is unambiguous, even though models misread the idiom there too.
- **macbeth-1-3 state_after.banquo** (expect `satisfied`). The "prophecies" are only implied by "what hath chanc'd". Consider `[satisfied, partial]`.
- **alice-ch01 must_occur[4] and [5], and alice-ch01-neo must_occur[1] and [2]** (traps, `not_found` only). These are correct as written. Prefer the code fix in item 2; loosen them to `[not_found, violated]` only if the owner cares just about whether a problem is flagged.
- **macbeth-1-3 must_establish.grudge** (`[satisfied, partial]`). This is reasonable as it is. The MEDIUM-effort runs said not_found, but adding not_found is not recommended.

## Recommendations

1. Set the gpt-oss default to temperature 1.0 with seed 42, and change truncation handling: retry with different sampling, and split a failed batch into single calls. This is the largest gain: about 10 points and no errors.
2. Ship prompt v2.1 with the wording for contradicted, for partly met requirements, for checking every detail and for verbatim quotes. Add the code rule mapping an unquoted positive VIOLATED to NOT_FOUND.
3. Re-measure the batch size and effort trade-off with `--repeat 3`: batched at temperature 1.0, versus `max_batch` 4–6, versus MEDIUM for must_establish.
4. Fix the token accounting for truncated calls, and report retries.
5. Consider loosening the two expectations above.
6. Optional: add to the corpus a case long enough to exceed a 16k default context. On this machine Ollama's default is 16,384, so F01 cannot be shown against the prototype with the current cases.

## Artefacts

These are gitignored; the paths are relative to the repository.
- `eval/results/2026-12-01-run1/report.json` and `report.txt`: default settings, 1 run.
- `eval/results/2026-12-01-repeat2/report.json` and `report.txt`: default settings, `--repeat 2`.
- `eval/results/2026-12-01-ablation-temp1/`, `…-ablation-temp1-repeat2/`, `…-ablation-temp1-medium-repeat2/`, `…-ablation-temp1-single/` and `…-ablation-temp1-single-all/`: the ablations.
- The baseline outputs, the conversion and scoring scripts, and the replay probe were scratch files outside the repository, deleted after use. Their results are recorded above.

## After the fixes (re-runs on 2026-12-01)

These re-runs were made after the fixes recorded in decisions 0909–0913. The fixes are:
- **Temperature:** temperature 1.0 is now the default; seed 42 is kept.
- **Truncation:** a cut-off reply is retried with a new seed, then the batch is split into single calls. Truncated calls now count their prompt tokens.
- **Evidence rules:**
  - an unquoted "contradicted" on a positive category becomes not_found;
  - quotes joined with an ellipsis are found part by part;
  - requirement-copy and JSON-fragment quotes are left out.
- **Prompt v2.1.**
- **Expectations:** two debatable expectations now also accept partial.

Everything else matches the runs above:
- the same machine, model and corpus;
- default settings otherwise: batched, effort by kind, no cache;
- `--repeat 2` each time.

### Commands

| Run | Command | Wall-clock |
|---|---|---|
| Build | `./gradlew shadowJar` | – |
| v2.1 with a detail-checking rule (first wording) | `java -jar app/build/libs/arbiter.jar eval --repeat 2 --output eval/results/2026-12-01-fix-repeat2` | 5m59s |
| v2.1 with the detail rule softened | `... eval --repeat 2 --output eval/results/2026-12-01-fix2-repeat2` | 5m33s |
| Control: prompt v2.0 with this round's code | the same jar built with `PromptBuilder.kt` from `0e4ca82`; `... eval --repeat 2 --output eval/results/2026-12-01-control-v20-repeat2` | 5m43s |
| **v2.1 as shipped** (no detail rule) | `... eval --repeat 2 --output eval/results/2026-12-01-fix3-repeat2` | 6m11s |

The JSON and text reports are in those folders (gitignored).

### Before and after

The two "before" rows are from the first evaluation above. They are scored against the original expectations, because their JSON reports are not in this checkout. All "after" rows are scored against the widened expectations of decision 0913. Widening changed only the first v2.1 run, from 160 to 162: carol `must_occur[0]` was partial in both of its runs. It changed none of the other after runs.

| Configuration | Prompt | Pass | ERROR | Verdicts with a found quote | Agreement | Wall | Calls | Prompt / output tokens |
|---|---|---|---|---|---|---|---|---|
| Before: v2 default (temperature 0) | v2.0 | 147/176 (83.5%) | 12 | 101/124 (81.5%) | 80/88 (90.9%) | 14m34s | 28 | not all counted / 106,506 |
| Before: v2, temperature 1.0 (ablation) | v2.0 | 165/176 (93.8%) | 0 | 110/131 (84.0%) | 78/88 (88.6%) | 5m43s | 24 | – / 41,161 |
| After: control, new code | v2.0 | 167/176 (94.9%) | 0 | 112/130 (86.2%) | 79/88 (89.8%) | 5m43s | 24 | 101,936 / 41,161 |
| After: detail rule | v2.1 (first wording) | 162/176 (92.0%) | 0 | 105/122 (86.1%) | 78/88 (88.6%) | 5m59s | 25 | 107,999 / 43,788 |
| After: detail rule, softened | v2.1 (second wording) | 161/176 (91.5%) | 0 | 110/122 (90.2%) | 78/88 (88.6%) | 5m33s | 24 | 106,696 / 40,288 |
| **After: as shipped** | **v2.1** | **168/176 (95.5%)** | **0** | 107/123 (87.0%) | **81/88 (92.0%)** | 6m11s | 24 | 104,632 / 45,365 |

The control's output-token total is exactly that of the earlier temperature-1.0 ablation, which ran the same prompt with the same seed. With a fixed seed the model's answers are repeatable across processes, as the first evaluation observed. So the control differs from that ablation only by this round's code changes and the widened expectations.

#### Per case (2 runs each)

| Case | Before: default | Before: temperature 1.0 | After: control (v2.0) | After: detail rule | After: softened | **After: shipped v2.1** |
|---|---|---|---|---|---|---|
| alice-ch01 | 24/30 | 29/30 | 29/30 | 28/30 | 28/30 | **29/30** |
| alice-ch01-neo | 29/30 | 30/30 | 30/30 | 30/30 | 30/30 | **30/30** |
| carol-stave1 | 20/30 | 27/30 | 28/30 | 27/30 | 26/30 | **27/30** |
| macbeth-1-3 | 27/30 | 29/30 | 29/30 | 24/30 | 22/30 | **27/30** |
| pride-ch01 | 23/28 | 28/28 | 28/28 | 27/28 | 27/28 | **28/28** |
| pride-ch01-altered | 24/28 | 22/28 | 23/28 | 26/28 | 28/28 | **27/28** |

#### By tag and category (2 runs)

| Tag | Before: default | Before: temperature 1.0 | After: control (v2.0) | **After: shipped v2.1** |
|---|---|---|---|---|
| altered | 6/10 | 7/10 | 7/10 | **9/10** |
| trap | 22/26 | 23/26 | 24/26 | **26/26** |
| craft | 13/22 | 20/22 | 20/22 | 20/22 |
| ending | 33/38 | 38/38 | 38/38 | 36/38 |
| opening | 27/30 | 27/30 | 27/30 | 29/30 |
| must-not-absent | 10/14 | 13/14 | 13/14 | 13/14 |
| must-not-present | 8/12 | 11/12 | 11/12 | 10/12 |
| ghost, outline, placeholder | 24/24 | 24/24 | 24/24 | 24/24 |

| Category | After: control (v2.0) | **After: shipped v2.1** |
|---|---|---|
| must_establish | 24/26 | 25/26 |
| must_occur | 59/62 | **62/62** |
| must_achieve | 20/22 | 20/22 |
| must_not | 24/26 | 23/26 |
| state_after | 30/30 | 28/30 |
| outline | 10/10 | 10/10 |

### What changed, item by item

1. **Truncation loops:** fixed.
   - No ERROR result in any of the four re-runs.
   - Only one call in the 97 made across them was cut off: pride-ch01, run 2, in the first v2.1 run. Its retry with a new seed succeeded.
   - Each run takes under 6.5 minutes, against 14m34s before.
2. **Unquoted "contradicted" on absent events:** fixed.
   - Traps are 26/26 with prompt v2.1 (24/26 with v2.0 and the code rule alone, 22–23/26 before).
   - With v2.1 the model no longer answered "contradicted" for an absent event in any run, so the code rule never had to act.
   - In the v2.0 control it acted once, on a trap, which then passed.
3. **Altered details in LOW batches:** mostly fixed.
   - pride-ch01-altered is 27/28 with v2.1, against 22–24/28 before.
   - The remaining miss is `state_after[0]` in one run: "I shall call on Mr. Bingley to-morrow morning" was taken as support for "has not agreed to call".
   - A prompt rule to check every detail reached 28/28 on this case, but cost 5 to 7 trials on macbeth-1-3, so it was dropped (decision 0912).
4. **Partly met answered not_addressed:** improved, not solved.
   - Macbeth verse is partial in one run and not_found in the other.
   - The grudge is not_found in one run and partial in the other.
5. **Quotes that are not verbatim:** improved.
   - Verdicts backed by a found quote rose from 81.5–84.0% to 86–90%.
   - In the shipped run the new filter left out one quote.
   - The remaining unverified quotes are near-paraphrases ("You will be haunted, by Three Spirits.") or passages joined with a dash.
   - Two kinds of quote seen in the re-runs are handled by a rule added afterwards (decision 0911, unit-tested, not re-measured):
     - several quotes joined into one string as JSON joins them (`wife.","I am thinking`);
     - a string holding reply fields (`verdict":"fully_met","confidence":…`).
   - That rule can only change which quotes count as found, and so confidence, plus the not-found rule for unquoted contradictions.
6. **Metrics:**
   - Prompt tokens of truncated calls are now counted.
   - ERROR trials no longer print a confidence.
   - Retries are run warnings, which the eval report now lists per run (unit-tested; the shipped run had no retry to show).

### Failures left in the shipped run (8 of 176)

| Case | Contract | Expected | Got | Note |
|---|---|---|---|---|
| alice-ch01 | must_achieve[1].voice | satisfied\|partial | not_found (run 2) | Run 1 satisfied. Model miss. |
| carol-stave1 | must_not[0] (no acceptance) | satisfied | violated (run 1) | The refusal idiom read as acceptance, as before. |
| carol-stave1 | must_not[1] (no narrator addresses) | violated | satisfied (both runs) | The narrator's asides to the reader were missed. The prototype missed them too. |
| macbeth-1-3 | must_establish.grudge | satisfied\|partial | not_found (run 1) | Run 2 partial. |
| macbeth-1-3 | must_achieve[0].verse | satisfied\|partial | not_found (run 2) | Run 1 partial. |
| macbeth-1-3 | state_after.banquo | satisfied\|partial | not_found (run 1) | Run 2 satisfied. |
| pride-ch01-altered | state_after[0] | violated | satisfied (run 1) | Negation missed; run 2 violated. |

### Recommendations after the re-runs

1. Keep temperature 1.0, prompt v2.1 and the evidence rules: the shipped configuration is the best measured so far. Its one-trial lead over the v2.0 control (168 against 167) is within run-to-run noise, but it is clearly better on the altered and trap tags.
2. Measure `max_batch` 4–6 against MEDIUM effort for must_establish and must_occur with `--repeat 3`. This targets the remaining negation and altered-detail misses without the over-literal reading a detail rule caused.
3. Narrator addresses (carol must_not[1]) fail in every configuration, including the prototype. A more concrete constraint wording in that case's contract, or a craft-specific question for must_not, is worth trying.
