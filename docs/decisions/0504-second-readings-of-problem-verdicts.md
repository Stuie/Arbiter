# 0504. Partial and violated verdicts are read a second time, and a third when the two disagree

- Status: Proposed
- Date: 2026-12-07 (narrowed to PARTIAL and VIOLATED on 2026-12-08)
- Workstream: VER

## Context
At temperature 1.0 (decision 0909) a verdict depends on the seed. On carol-book at seeds 42, 43 and 44, contracts flipped between runs. Stave IV's merchants and old Joe were missed at one seed and found at the others, and canon and `must_not` raised false alarms at one seed only. Running the whole book again costs as much as the first run. Asking again only about the verdicts that matter costs a few small calls, and the chapter text is already in Ollama's prompt cache.

## Decision
- With `verify.recheck: true` (the default), every PARTIAL and VIOLATED verdict from a chapter's batches is asked about again at the next seed (`llm.seed` + 1). NOT_FOUND verdicts are read once (see Alternatives).
  - The second readings are batched by reasoning tier like the first, with the same prompt v2.1. Each call emits `BatchStarted` with `reading = 2`.
- If the second reading also finds a problem (PARTIAL, NOT_FOUND or VIOLATED), the first reading stands, unchanged.
- If it finds none, a third reading at `llm.seed` + 2 decides, and the side two of the three readings take is reported:
  - a problem: the first reading's verdict and evidence;
  - no problem: the more confident of the two passing readings.
  
  The confidence is at most MEDIUM, and the note says `Arbiter: read three times (violated, satisfied, satisfied), and two of the three agree.`
- `VerificationResult.readings` lists each reading's status, first reading first; it is empty for a verdict read once. It appears in `--format json`.
- SATISFIED, NOT_FOUND, ERROR and SKIPPED results are never read again. Neither are comparisons in steps, which have their own confirmation (decision 1009).
- With no seed configured, every reading is sent without one.
- **Cache.** The setting is not part of the cache key, so turning it on invalidates nothing.
  - `CacheEntry.readings` records the readings.
  - A cached PARTIAL or VIOLATED verdict with no readings (cached before this change, with re-checks off, or by a run that stopped) is held back and read a second time on the next run with re-checks on. It is never verified from scratch.
  - A first reading held back for a re-check is saved to the cache at once, without readings, so a run that stops loses nothing.
- **Failures.** If a later reading fails (an unusable reply, or cut off twice), the first reading is reported. The run warns "Arbiter could not read N possible problems again…", and the cache keeps the entry without readings, so the next run tries again. If the backend becomes unavailable, the first readings held back are reported and the run ends with `Failed`, as before.
- `--no-recheck` (`verify`, `watch`, `eval`) or `verify.recheck: false` asks once.
- `arbiter eval` keeps each trial's readings, scores the first readings as if they had been reported, and shows what the later readings fixed and broke. One eval run therefore measures the setting against first readings alone, for chapter-level results. Book-section results are combined from the reported shares and scored as reported.

## Alternatives considered
- **The second reading replaces the first.** In the simulation below it fixed 13 verdicts and broke 4, losing a planted violation and two traps. A third reading kept all of those.
- **Re-reading every verdict.** Satisfied verdicts are three-quarters of the results, and a false pass found this way would have to be weighed against new false alarms. Re-reading only problems can dismiss a false alarm, but never invent a problem.
- **Re-reading NOT_FOUND verdicts too.** This was the first version, measured live below. NOT_FOUND verdicts were 82% of the verdicts read again, 120 of 140 were already correct (shares of placed book contracts that rightly find nothing), and reading them again fixed 1 and broke 2. A correct NOT_FOUND can only be broken by a second reading, and a missed event at one seed was rarely found by the next.
- **A majority of three for every problem.** This costs a third call even when the first two agree, which they do for most problems, usually the correct not-found shares of book contracts.
- **Lowering confidence only, without changing the verdict.** That leaves the misses in place.
- **Running the whole eval or book at several seeds.** That is a measuring tool, not something to ask of an author on every save.

## Consequences
- **Measured live, as decided** (`eval/results/2026-12-08-recheck-narrow/`): both book cases at seeds 42, 43 and 44 (`gpt-oss:20b`). Each run's first readings are scored as if reported, which is exact, because first readings are all asked before any second reading. Over 708 trials:
  - 639 correct with first readings alone;
  - 645 as reported (6 fixed, none broken).

  28 verdicts were read again (9 partial, 19 violated), 8 of them a third time.
  - **Fixed:** four partial verdicts on contracts the staves meet, and two false alarms (a canon share and a continuity fact).
  - **The planted continuity violation** in carol-book-altered was kept both times its first reading caught it: once the second reading agreed, and once the third reading decided.
- **The first version, which re-read NOT_FOUND too** (`eval/results/2026-12-07-recheck-live/`): 644 → 648 (7 fixed, 3 broken), with 170 verdicts read again.

  | First reading | Read again | Fixed | Broken |
  |---|---|---|---|
  | violated | 22 | 5 | 1 |
  | partial | 8 | 1 | 0 |
  | not found | 140 | 1 | 2 |

  - The breaks:
    - a trap, twice: "A ghost or spirit is with Scrooge" in Stave V, where Scrooge only talks about the spirits;
    - the planted continuity violation, once (violated, satisfied, satisfied).
  - Of the not-found verdicts, 120 were correct shares of placed book contracts.
- **Simulated first.** The full runs at three seeds were scored with each problem's verdict at the next seed standing in for its re-check. The simulation gave 527 → 538 of 558 chapter-level trials (11 fixed, none broken), which was too hopeful:
  - **The asymmetry.** Only problems are read again, so a trial whose expected verdict is a problem can only lose, and one expected to pass can only gain.
  - **The context differs.** A live second reading asks about the problems alone, in a smaller batch, and borderline verdicts split differently there than in a full run.
- **Cost.** The narrow rule makes about 31 extra calls over the six runs; the first version made about 62. Each case run takes 21 to 23 calls without second readings. Per seed:
  - 44 → 57 calls at seed 43;
  - 45 → 50 at seed 44.

  The extra calls are small, and the chapter is still in Ollama's prompt cache.
- **Run-to-run variation.** At a fixed seed, first readings repeated almost exactly between runs on 2026-12-07 (0 or 1 of 95 chapter-level trials per case).
  - The runs on 2026-12-08 differ from them in 2 to 11 of 95 per case, with the same prompts and order. Something outside Arbiter changed between the days.
  - So totals, and wall-clock times, from different days do not compare within about 5 trials. The eval's first-reading score within one run is the measure to use.
- **What it cannot fix.**
  - A miss at every seed (the Stave III toast) stays a miss: re-reading evens out sampling, not a blind spot.
  - A NOT_FOUND verdict is never read again, so an event missed at one seed stays missed.
  - It does little at temperature 0, where a new seed changes little.
- **Model calls are no longer one per batch.** `RunStats.llmCalls` counts the extra calls.
- **A pass decided by three readings shows its note in the text report**, as a problem does, so the author sees that one reading disagreed.
- **Revisit** if other cases or models show second readings of partial or violated verdicts breaking correct verdicts. The evidence so far rests on 6 changed trials, every one of them a fix.
