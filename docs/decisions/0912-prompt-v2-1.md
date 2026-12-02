# 0912. Prompt v2.1

- Status: Proposed
- Date: 2026-12-01
- Workstream: FIX

## Context
The live evaluation of prompt v2.0 (docs/eval/RESULTS.md) showed misses that wording might address:
- "contradicted" for events that simply do not happen;
- partly met requirements answered not_addressed;
- quotes that copied the requirement or the outline note;
- altered details (a different house name, three daughters instead of five) judged fully met in large LOW-effort batches.

## Decision
`PROMPT_VERSION` is `v2.1`. Changes from v2.0:
- **Rule 3:** quote only text from inside `<chapter>`, never the requirement, the contract's name or an outline note; give separate passages as separate quotes.
- **Answer definitions:**
  - `partially_met`: some parts are met and others are not, or it is only implied; if a quoted passage supports part of it, answer partially_met rather than not_addressed.
  - `not_addressed`: nothing in the text bears on it, for example the event never happens.
  - `contradicted`: the text states or shows something that goes against it, such as a different detail or the opposite outcome, quoted; an event that simply does not happen is not_addressed.
  - `fully_met` is unchanged.
- **Outline questions** add "Quote the chapter, never the note."

## Alternatives considered
All runs below used `arbiter eval --repeat 2` on the six-case corpus at temperature 1.0 and seed 42, with this round's code changes and the widened expectations of decision 0913.

| Prompt | Pass | Altered | Trap | macbeth-1-3 |
|---|---|---|---|---|
| v2.0 (control) | 167/176 (94.9%) | 7/10 | 24/26 | 29/30 |
| v2.1 with a rule to check every detail, including done versus promised | 162/176 (92.0%) | 9/10 | 26/26 | 24/30 |
| The same, softened to "judge the meaning, not the wording" | 161/176 (91.5%) | 10/10 | 26/26 | 22/30 |
| **v2.1 as shipped (no detail rule)** | **168/176 (95.5%)** | 9/10 | 26/26 | 27/30 |

- **A rule to check every specific detail** (names, places, numbers, who says or does what). It fixed the altered details, but it made the model over-literal on verse and old-fashioned language. For example, "The Witches tell Banquo that he will father kings" got partial while quoting the Third Witch's "Thou shalt get kings, though thou be none". And Ross's "He bade me, from him, call thee Thane of Cawdor" was read as something that "has not yet occurred". Both wordings scored 5 to 6 trials below the v2.0 control.
- **Raising reasoning effort for must_establish and must_occur** fixed the altered details in RUN's ablation, but it was 1.7 times slower and caused other misses.
- **One contract per call** reached 28/28 on pride-ch01-altered in RUN's ablation, but it makes many more calls.

## Consequences
- The prompt version is part of every cache fingerprint, so every cached verdict is re-verified once after upgrading.
- Altered details are the remaining weak spot of large LOW-effort batches. The next step is to measure a smaller `max_batch` or MEDIUM effort for must_establish with `--repeat 3`, not more prompt rules.
- A single run of two repeats differs by 2 to 3 trials from sampling alone, so the gain over v2.0 is the altered and trap tags, not the total.
