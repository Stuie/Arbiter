# 0913. Two eval expectations widened to accept partial

- Status: Proposed
- Date: 2026-12-01
- Workstream: FIX

## Context
The first live evaluation (docs/eval/RESULTS.md) named two expectations as debatable:
- **carol-stave1 `must_occur[0]`:** Scrooge refuses his nephew's invitation only through an idiom ("he would see him in that extremity first"). Every v2 run and both prototype runs answered partial.
- **macbeth-1-3 `state_after.banquo`:** "the prophecies" Banquo agrees to discuss are only implied by "what hath chanc'd".

The rule for the corpus is not to change an expected verdict just to make the model pass.

## Decision
- Both expectations are now `[satisfied, partial]`. Each case's `SOURCE.md` has an "Expectation changes" section explaining why.
- Nothing else was loosened:
  - the alice trap expectations stay `not_found`; the code rule of decision 0911 handles the unquoted "contradicted" answers;
  - `must_establish.grudge` stays `[satisfied, partial]`;
  - carol `must_not[0]` stays `satisfied`.

## Alternatives considered
- **Leave both strict.** The model would be marked wrong for a reading a careful human could give.
- **Also accept not_found for Banquo.** The agreement ("Very gladly.") is in the text, so not_found is still wrong.

## Consequences
Before and after numbers are comparable only when both are scored against the same expectations. RESULTS.md gives the re-run numbers under the widened expectations, and the earlier runs keep their original scores. Of the runs in this round, only the first v2.1 run changed, by 2 trials (carol `must_occur[0]` partial in both of its runs).
