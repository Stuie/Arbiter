# 1009. Comparisons run in steps: split, notes, decide, confirm

- Status: Proposed
- Date: 2026-12-05
- Workstream: BKC

## Context
Some requirements need what two or more chapters say: a promise kept, a description repeated, an arc. The model must never read more than one chapter per call (plan §5; the owner's request to "check each chapter one by one, and then verify the ongoing results at the end"). A 20B model also needs small inputs.

## Decision
A comparison runs in four steps (`steps/`):
1. **Split.** Fixed questions written by Arbiter (`Split`): "Note every fact in this chapter that bears on this: R", and R itself to decide. The author can replace either with `ask` and `decide`. Model-written splits wait for Phase D.
2. **Notes** (`notes-1` prompt, LOW tier). One call per chapter per round carries every question that chapter has, up to `verify.max_batch`. The reply is `{"answers":[{"id","notes":[{"fact","quote"}]}]}`. At most 6 notes per question are kept, and every quote is located with the tolerant locator. A note whose quote is not in the chapter is dropped and counted in the result's note.
3. **Decide** (`decide-1`, MEDIUM tier). The requirement and the notes only, numbered `n1…` and grouped by chapter in reading order, plus the unwritten chapters. The reply is a verdict (the usual answers for the requirement's polarity), a confidence, an explanation, and the ids of the notes it rests on. The cited notes' quotes become the evidence, so a decision cannot invent a quote. Note ids are removed from the explanation. When there are no notes at all, there is no call: positive requirements are NOT_FOUND, negative ones SATISFIED.
4. **Confirm** (`confirm-1`, MEDIUM tier), only for contradicted, present or borderline. The model reads the paragraph around each cited quote, with one paragraph either side (at most 6 passages), and answers upheld or dismissed. A dismissed problem becomes SATISFIED with LOW confidence; the first reading and the reason stay in the note.

**SKIPPED rules:**
- an unwritten source chapter makes the requirement SKIPPED;
- a positive requirement that is PARTIAL or NOT_FOUND while chapters in scope are unwritten is SKIPPED ("may still happen");
- a contradiction between written chapters is always reported.

**Caches** (`.arbiter/cache/steps/`, `StepCache`):
- notes per chapter, keyed by the normalized text, the question, the notes prompt version and the model;
- decisions keyed by the requirement and where its notes' quotes are, plus a hash of the text there (not the notes' wording, which varies at temperature 1.0); cited notes are stored by position, so a reworded note still maps back;
- confirmations keyed by the requirement, the verdict and the passages.

Each file keeps its latest 2,000 entries. `--no-cache` neither reads nor writes them. A peek (`StepRunner.peek`) answers from the cache without the model, for subset runs and `book()`.

Prompt v2.1 of the chapter verifier is unchanged, so no cached verdict is invalidated. The new prompts carry their own versions in their cache keys.

## Alternatives considered
- **Two chapters in one prompt.** Breaks the rule, needs a large context, and re-checks everything when either chapter changes.
- **A running "story so far" summary.** A change early in the book changes every later check, and mistakes compound.
- **Model-written splits now.** A 20B model rewriting the author's requirement before it is checked adds a failure that is hard to see. Deferred until the eval shows the fixed splits missing things.

## Consequences
- The notes hold only what the question asked for. A contradiction nobody asked about is not found; the guide says so and points to canon and `ask`.
- A comparison costs about one call per chapter in scope (shared by all comparisons in a round), one call to decide, and one to confirm a problem.
- A wrong verdict always comes with located quotes from the chapters, so the author can check it.
