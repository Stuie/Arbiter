# Book contracts and references between chapters: plan

- **Status:** Phases A, B and C are built on `v2` (decisions 1000–1011, accepted 2026-12-06). The `carol-book` eval cases and the runner's book cases (B5, C6) are built (decision 0707, Proposed), and have been run live (2026-12-06 and 07; the cost of riding along is measured in §9, item 2). Not done yet: the write-up in `docs/eval/RESULTS.md`, the full-text baseline, and Phase D.
- **Revised** (2026-12-05) at the owner's suggestion: comparisons are checked in steps (notes from each chapter, then a decision over the notes), so the model never reads two chapters at once. This replaces the first draft's references, which sent the referenced chapters' full text.
- **Branch:** `v2`. This supersedes the "cross-chapter continuity" item in [IMPROVEMENT_PLAN.md §9](IMPROVEMENT_PLAN.md#9-out-of-scope-for-this-round-designed-for-not-built) once accepted.
- **Decisions:** the choices in §9 become records `1000`–`1099` (a new range: Book and cross-chapter contracts, BKC) as they are built, each with status Proposed.

## 1. Summary

You asked for two things:
- **a book-level contract**, for totals ("80–95k words", "20–24 chapters") and for statements about several chapters ("chapters 2 and 4 contain X");
- **references from one chapter's contract to another chapter**.

Both are worth building, and neither needs the model to read two chapters at once. Every cross-chapter check reads one chapter per model call, and the answers are combined afterwards. Code combines them where that is enough. Where it isn't, a small model call reads short notes taken from each chapter, never the chapters themselves.

Requirements that involve more than one chapter come in four kinds:

| Kind | Example | What one model call reads | How the answers are combined |
|---|---|---|---|
| **Counting** | 80–95k words; 20–24 chapters; no chapter over 6,000 words; "suddenly" at most 10 times | Nothing: Arbiter counts | Code |
| **Placement** | X happens in 2 and 4; X happens somewhere in act 2; the forger is not named before chapter 18; Ilse's eyes are grey in every chapter | One chapter | Code: each chapter gets a verdict, and the rules in §3.4 combine them |
| **Comparison** | The lighthouse is described as it was in chapter 2; the epilogue mirrors the prologue; Ilse keeps the promise she made in chapter 3 | One chapter; then only notes | A model call over the notes (§5) |
| **Whole book** | Ilse goes from refusing help to asking for it; Ilse and Tamsin begin as rivals and end as allies | One chapter; then only notes | The same, over every chapter's notes |

**Comparisons run in steps** (§5):
1. each chapter involved is read on its own, and the model writes notes: short statements, each with a quote that Arbiter finds in the chapter;
2. one more call reads only the notes and decides;
3. a problem is confirmed against the real passages before it is reported.

Every call stays the size of one chapter, so this works on the 16 GB GPU. It also makes whole-book requirements possible, which reading chapters side by side could not.

**Recommendation:**
1. Build the **book file** with counting first (Phase A). It is cheap, exact and useful at once.
2. Then **placement** (Phase B). It covers "chapters 2 and 4 contain X" and most other cross-chapter needs. The book contract's checks ride along in the batches each chapter already sends.
3. Then **comparisons in steps** (Phase C). This covers references (`see: 2`) and whole-book requirements.
4. Then, only if the eval calls for it, model-written splits and the extras in Phase D.

**Where to put what:**
- If you'd write it while looking at the whole outline, it is a **book contract**: "the debt comes up in 2 and 4", "not before 18", "every chapter", "Ilse's arc".
- If you'd write it while drafting chapter N and glancing back at chapter M, it is a **reference** in chapter N's contracts: "as described in chapter 2 (see 2)". It is reported with chapter N.

A placement like "2 and 4" belongs in the book file, not in chapter 4's file. A chapter contract can only pass or fail for its own chapter, and "in 2 and 4" split across two files has no single place where the whole requirement is checked.

## 2. When you'd use them

The ones marked ★ are cases you mentioned.

### Counting: book file, no model
- ★ **Total words:** `words: 80000..95000`. While drafting this is shown as progress, and it never fails a run (§3.5).
- ★ **Chapter count:** `chapters: 20..24`.
- **Chapter length:** `chapter_words: 2000..6000`. Flags any written chapter over the maximum; a short chapter counts as progress while drafting.
- **Finishing checks:** no placeholders left, no unwritten chapters, every chapter has contracts. These are for `arbiter verify --final` before a draft goes to a reader or editor.
- **Overused words and phrases:** `"suddenly": ..10`, `"a beat": ..3`, `"Ilse sighed": ..2`. Models count badly, so Arbiter counts. Typography is ignored ("it's" matches "it’s").

### Placement: book file, one chapter at a time
- ★ **In given chapters:** "Ilse mentions her brother's debt" in 2 and 4.
- **Somewhere in a range:** "The midpoint reversal" somewhere in 10–14. Passes if any of them has it, and says which.
- **Reveals and their timing:** "The forger is named" first in 18. It must happen in 18 and in no earlier chapter. Mysteries, twists and secrets need this.
- **Never before or after a point:** "Captain Orrin appears alive" after *The Wreck*; "Mara knows about the forgery" before 9; "Tamsin is mentioned" before her introduction.
- **Everywhere:** period details ("Nobody uses a mobile phone"), house style ("No chapter opens with weather"), POV ("Told in close third person from Ilse's point of view").
- **Fair play for clues:** "The torn ledger page is seen" somewhere before 18 (the reveal).
- **Setup and payoff:** "The flare gun in the wheelhouse is shown" in 3, and "Someone fires the flare gun" somewhere in 19–24.
- **Threads and rhythm:** "Ilse and Tamsin's relationship moves forward, or one thinks of the other" every 3 chapters in acts 2 and 3. This catches a subplot that goes quiet for too long.
- **Minimum presence:** "Captain Orrin appears" in at least 4 chapters.
- **Said once:** "Ilse explains how the tide tables work" in at most 1 chapter. This catches exposition repeated in a later chapter.
- **Alternating POV:** Ilse's POV in the odd chapters and Tamsin's in the even ones (two contracts, with named groups).
- **Canon** (a story bible). Facts no chapter may contradict: "Ilse's eyes are grey", "The ferry crosses only at high tide", "Saltmere is north of the estuary". Every chapter is checked for contradictions.
- **Continuity from `state_after`.** Each chapter's `state_after` contracts become facts the next chapter must not contradict unless it shows them changing. This is the "continuity checks" item in CLAUDE.md.

### Comparison: in steps (§5)
- **Consistent description:** "The lighthouse is described as in chapter 2 (see 2)" in chapter 7's contracts, or "Captain Orrin's limp is described the same way throughout" in the book file. A fact you have already decided, such as "Ilse's eyes are grey", is cheaper as canon. A comparison is for details you want kept consistent without fixing them in advance.
- **Callbacks and echoes:** "The final image mirrors the prologue's opening image (see Prologue)".
- **Picking up the thread:** "Opens where chapter 6 left Ilse, on the north quay, at night (see 6)". `state_after` continuity covers much of this more cheaply.
- **Timeline:** "Takes place the morning after chapter 4's storm (see 4)"; "The events of act 2 happen in the order the chapters tell them" in the book file.
- **Promises and setups kept:** "Ilse keeps the promise she made to her brother (see 3)". Chapter 3 is noted first, so the later chapters are asked about that particular promise.
- **Voice match:** "Tamsin's speech has the same dialect markers as in chapter 5 (see 5)".
- **No repeated exposition** is cheaper as placement: "Ilse explains how the tide tables work" in at most 1 chapter (§3.4).

### Whole book: in steps (§5)
- **Arcs:** "Ilse goes from refusing help to asking for it". Each chapter is asked how Ilse responds to help, and the decision reads the answers in reading order.
- **Relationships over time:** "Ilse and Tamsin begin as rivals and end as allies".
- **Themes resolved:** "The theme of debt is resolved by the end". Placement (`every 3`) checks that a theme keeps recurring more cheaply; the steps check how it ends.
- **What the reader knows by a point:** "By the end of act 1 the reader knows the ferry is used for smuggling". The decision reads the notes of chapters 1 to 8.
- **Not a good fit:** pacing and structure ("the middle sags"). Notes record what is in a chapter, not how it reads.

## 3. The book file

### 3.1 Where it lives

A contract file in `contracts/` whose YAML top level, or Markdown front matter, says `book: true` instead of `chapter:` holds book contracts.
- There may be several book files, such as `book.md` for structure and `canon.md` for the story bible. They combine in file-name order, as chapter files do.
- `arbiter init` creates `contracts/book.md` with commented examples.

This matches how chapter files already declare their chapter. It also keeps contracts out of `arbiter.yaml`, which is settings.

**Compatibility:** today a file in `contracts/` with contracts but no `chapter:` is an error in every chapter (decision 0303). Book files must be recognised before that rule applies.

### 3.2 Markdown (the default format)

```markdown
---
book: true
---
# The Salt Road

## Targets
- words: 80,000 to 95,000
- chapters: 20 to 24
- chapter words: at most 6,000
- "suddenly": at most 10

## Groups
- act 1: 1 to 8
- act 2: 9 to 18
- act 3: 19 to 24

## Must occur
### In 2 and 4
- Ilse mentions her brother's debt
### Somewhere in 10 to 14
- Ilse learns that Orrin forged the manifest
### First in "The Reckoning"
- The forger is named
### Every 3 chapters in act 2 and act 3
- Ilse and Tamsin's relationship moves forward, or one thinks of the other
### In at most 1 chapter
- Ilse explains how the tide tables work

## Must not
### Everywhere
- A character uses a mobile phone
### After "The Wreck"
- Captain Orrin appears alive

## Across chapters
- Captain Orrin's limp is described the same way throughout
- Ilse goes from refusing help to asking for it
### In 4 to 24
- Ilse keeps the promise she made to her brother (see 3)

## Canon
- Ilse's eyes are grey
- The ferry crosses only at high tide

## Continuity
- state after
```

- In a book file, a sub-heading under a category states the **placement** of the items below it. A category with no placement heading means every chapter.
- Placement headings use a small fixed vocabulary (§3.4). An unrecognised heading is a warning with a did-you-mean, and its items are not used.
- In chapter files, sub-headings stay path segments as they are today.

### 3.3 YAML

```yaml
book: true

targets:
  words: 80000..95000
  chapters: 20..24
  chapter_words: ..6000
  phrases:
    suddenly: ..10

groups:
  act1: 1..8
  act2: 9..18
  act3: 19..24

must_occur:
  - text: Ilse mentions her brother's debt
    in: [2, 4]
  - text: Ilse learns that Orrin forged the manifest
    somewhere_in: 10..14
  - text: The forger is named
    first_in: The Reckoning
  - text: Ilse and Tamsin's relationship moves forward, or one thinks of the other
    every: 3
    in: [act2, act3]
  - text: Ilse explains how the tide tables work
    at_most: 1

must_not:
  - A character uses a mobile phone
  - text: Captain Orrin appears alive
    after: The Wreck

across:
  - Captain Orrin's limp is described the same way throughout
  - Ilse goes from refusing help to asking for it
  - text: Ilse keeps the promise she made to her brother
    in: 4..24
    see: 3

canon:
  - Ilse's eyes are grey
  - The ferry crosses only at high tide

continuity: state_after
```

An item with placement is a map with a `text:` key and placement keys. A plain string means every chapter.

### 3.4 Placement vocabulary

| Markdown heading | YAML | Meaning | Combined result |
|---|---|---|---|
| *(none)*, `Everywhere`, `In every chapter` | *(none)*, `in: all` | every chapter | worst part |
| `In 2 and 4`, `In 2, 4`, `In act 2` | `in: [2, 4]` | each of these chapters | worst part |
| `Somewhere in 10 to 14` | `somewhere_in: 10..14` | at least one of them | best part; says which chapter |
| `First in "The Reckoning"` | `first_in: The Reckoning` | here, and not in any earlier chapter | VIOLATED if found earlier (says where), else the result in that chapter |
| `Before 18`, `After "The Wreck"` | `before: 18`, `after: The Wreck` | each chapter before or after that one | worst part |
| `In at least 4 chapters`, `In at least 2 of act 2` | `at_least: 4` (with `in`) | count of passing chapters | PASS at or above the count, else NOT FOUND with the count |
| `Every 3 chapters in act 2` | `every: 3` (with `in`) | no run of 3 written chapters without it | NOT FOUND naming the gap ("absent from 11 to 14") |
| `In at most 1 chapter` | `at_most: 1` (with `in`) | at least one chapter, and no more than this many | NOT FOUND if none; VIOLATED above the count, naming the chapters |

Under `## Across chapters` (YAML `across:`), a heading or `in:` sets the comparison's **scope**: the chapters whose notes the decision reads (§5). With neither, the scope is every chapter.

**Chapter selections:**
- a chapter's number, id or title, as `chapter:` accepts today;
- ranges such as `3..7` or `3 to 7`;
- lists;
- group names;
- `prologue`, `epilogue`, `all`.

**Numbers can drift.** Numbers are reading-order positions, as in `arbiter verify 4`, so they move when you insert a chapter. A number can also differ from a "Chapter N" title: in a Neo book with a prologue and an interlude, `4` may be *The Lost Pages* while "Chapter 4" is position 6. So:
- `arbiter contracts` shows what every selection resolves to;
- the linter warns when a number lands on a chapter titled "Chapter M" with M ≠ N;
- for selections meant to last, prefer titles.

A title containing "and" (*Salt and Iron*) is read as one title before it is split. Quotes force the reading.

### 3.5 Targets, limits and finishing checks

- A **maximum** is a limit. It applies whenever you run, and going over it fails: a chapter over 6,000 words, a phrase used too often, a book over 95,000 words.
- A **minimum** is a target. While drafting, Arbiter shows it as progress and never fails the run: `41,200 words of 80,000–95,000 (52%)`.
- **Finishing checks** are no placeholders and no unwritten chapters. They are also progress while drafting.
- `arbiter verify --final` turns targets and finishing checks into requirements. It also counts SKIPPED results, from unwritten chapters, as failures.

Counts:
- **Words** are counted on the text Arbiter checks: placeholders and ghost text are removed. This may differ slightly from your editor's count. `arbiter chapters` already shows Arbiter's per-chapter numbers.
- **Chapters** counts chapters of kind *chapter*. The report adds "plus a prologue and an epilogue", so 22 numbered chapters plus a prologue is not counted as 23.

Neo's `book.json` has a `wordGoal` field. Once its meaning is confirmed against Neo's public source, it could supply the `words` target when the book file sets none.

## 4. How book contracts are checked

### 4.1 Counting
`BookMetrics` is pure code over the loaded chapters. It counts words, chapters by kind, placeholders, unwritten chapters, and phrase occurrences (normalized, whole words, per chapter and in total). It makes no model calls, so it is shown on every run and in watch mode.

### 4.2 Placement: check each chapter, then combine
1. **Planning.** The book contracts are turned into **derived contracts** for the chapters each one selects (`BookPlanner`).
   - A derived contract's path is the book path under a `book.` prefix, such as `book.must_occur[0]`. It cannot clash with a chapter's own paths, because no category is called `book`.
   - `first_in` produces the contract itself in its chapter and a negative twin ("this happens": present or absent) in every earlier chapter.
   - Canon produces a contract in the new `canon` category in each selected chapter (§4.5).
   - Continuity produces `continuity.<path>` contracts in chapter N+1 from chapter N's `state_after` items.
2. **Riding along.** When a chapter is verified, its derived contracts join its own contract set. They go into the same batches by reasoning tier, so a chapter with 6 contracts of its own and 4 derived ones still makes one LOW call if all ten are LOW tier. **The extra cost is usually larger batches, not extra calls.** A chapter gets another call only when a batch passes `verify.max_batch` (12).
3. **Separating.** The facade splits the chapter's report:
   - its own results stay in the chapter's report and tally;
   - the derived results become **parts** of their book contracts.

   A NOT FOUND in chapter 11 for "somewhere in 10–14" is not chapter 11's problem.
4. **Combining.** `BookAggregator` combines each book contract's parts with the rules in §3.4. It is pure code and tested exhaustively.
5. **Caching.** Nothing changes. Derived contracts are cached per chapter, like the chapter's own:
   - editing chapter 7 re-checks only chapter 7's parts, and the combination is recomputed;
   - moving a contract between placement headings changes nothing it is judged on, so cached verdicts survive.

### 4.3 Unwritten chapters and partial runs
- An unwritten chapter's parts are SKIPPED (decision 0915):
  - "in 2 and 4", with 4 unwritten and 2 passing, is SKIPPED ("1 of 2 chapters checked; 4 not written yet");
  - "somewhere in 10–14", with none passing and some unwritten, is SKIPPED (it may still happen);
  - for `must_not` and canon, unwritten chapters cannot break anything, so they are left out.
- `--final` counts SKIPPED as a failure (§3.5).
- **Subset runs** such as `arbiter verify 4` check chapter 4 with its derived parts. Parts in other chapters are taken from the cache when it is still valid for those chapters' current text: the cache policy is pure, so this needs no model. Otherwise they show as "not checked in this run". The book section then lists only the book contracts that involve the selected chapters.

### 4.4 Watch mode
- The watch keeps every chapter's latest parts and counts, and recomputes the book section after each run.
- A change to a book file re-checks the chapters its selections cover, before and after the edit. Unchanged derived contracts are cache hits, so this is quick.
- The watch view adds a `Book` line with its tally, `(was …)`, and the book contracts whose result changed.

### 4.5 The new `canon` category
- **Polarity:** negative, like `must_not`.
- **The question:** "This is an established fact of the story. Does the chapter state or show something that contradicts it? A change the chapter itself shows happening is not a contradiction."
- **Answers:** present, borderline or absent, mapped as for `must_not`.
- **Tier:** MEDIUM. It joins the chapter's `must_not` and `must_achieve` batch.
- **Prompts:** adding a category changes no existing prompt text, so no cached result is invalidated.

Continuity contracts use the same question. Their description names where the fact comes from: "At the end of *The Ferry*: Ilse is on the north shore."

**Risk:** a 20B model may report contradictions that aren't there. Canon and continuity stay opt-in (you only get them by writing them) until the eval (Phase B) shows their false-alarm rate.

## 5. Comparisons in steps

A comparison needs what two or more chapters say, but the model never reads two chapters at once. The check runs in steps. Each step has a small input and a structured output:

| Step | What the model reads | What comes back | Run again when |
|---|---|---|---|
| 1. **Split** | Nothing: Arbiter writes the questions | the question for each chapter, and the question to decide | the requirement changes |
| 2. **Notes** | one chapter, with its questions | notes: a fact and a quote each | that chapter's text or its questions change |
| 3. **Decide** | the requirement and the notes, in reading order; no chapter text | a verdict, an explanation, and the ids of the notes it rests on | the located quotes of its notes change |
| 4. **Confirm** (only when step 3 finds a problem) | the paragraphs around the cited quotes | upheld or dismissed, and why | those passages change |

### 5.1 Splitting a requirement
A split is at most two rounds of notes, then a decision.
- **One round** (the default). Every chapter in scope is asked: "What does this chapter say that bears on: *R*? Note each relevant fact with a quote." The decision asks whether *R* holds, given the notes. This suits consistency ("Captain Orrin's limp is described the same way throughout"), arcs, timelines and themes.
- **Two rounds**, when the requirement names a source with `see`. The source chapters are noted first. The other chapters are then asked the same question with the source's notes attached: "Chapter 3 says: Ilse promises Jonah she will clear his debt to Harrow by midsummer. Note anything in this chapter that keeps or breaks that." Carrying the notes forward is what lets chapter 17's "Ilse counted the coins onto Harrow's desk" count as the promise kept, though it never mentions a promise.

The split is shown, not hidden: `arbiter contracts --verbose` prints each requirement's questions. An author who wants a different question can write one, with `ask:` and `decide:` in YAML or as sub-items in Markdown.

A model could write the splits instead, with one cached call per requirement. That waits for Phase D. Until the eval shows the fixed splits missing things, a 20B model rewriting the author's requirement before it is checked adds a way to go wrong that is hard to see.

### 5.2 Notes
- **One call per chapter per round** carries every question for that chapter, up to `verify.max_batch` (12). Ten comparisons in the book cost one extra chapter-sized call per chapter, not ten. Notes are extraction, so they use the LOW reasoning tier.
- **The answer** is `{"answers":[{"id":"q1","notes":[{"fact":"…","quote":"…"}]}]}`:
  - at most 6 notes per question;
  - a quote of one or two sentences;
  - an empty list when nothing in the chapter bears on the question.
- **Every note is located** in the chapter with `TolerantQuoteLocator`, as evidence is today. A note whose quote isn't in the chapter is dropped and counted ("1 note dropped: its quote is not in the text"). The decision only ever sees facts the chapter actually contains.
- **The cache** is per chapter, beside the results cache. Its key is the chapter's normalized text, the question (with any notes carried into it), the notes prompt version and the model. An edit to chapter 7 re-notes only chapter 7.
- **The prompt** is new (`NOTES_PROMPT_VERSION`). Prompt v2.1 doesn't change, so no cached verdict is invalidated.

### 5.3 Deciding
- **Input:**
  - the requirement and its polarity (for a `must_not`, whether the problem is present);
  - the notes, grouped by chapter in reading order and numbered `n1`, `n2` and so on;
  - the chapters in scope that had nothing relevant, and those not written yet.
- **Output:** the usual verdicts (`fully_met`, `partially_met`, `not_addressed`, `contradicted`; for negatives `present`, `borderline`, `absent`), a confidence, a short explanation, and the ids of the notes it rests on. MEDIUM reasoning tier.
- **Evidence** is the cited notes' quotes, each already located in its chapter, so a decision cannot invent a quote.
  - An unknown id is ignored.
  - A failing verdict that cites no valid note gets low confidence, as an unquoted verdict does today.
- **Size:** notes are short. A 24-chapter book with five notes per chapter is about 7,000 tokens, comfortably one call.
- **The cache** is keyed by the requirement and the located quotes of its notes, not their wording. Re-noting an edited chapter at temperature 1.0 may word a note differently; if it found the same passages, the decision is reused.

### 5.4 Confirming
A decision that finds a problem (`contradicted`, `present` or `borderline`) is checked once more before it is reported:
- The model gets the requirement, the decision's explanation, and from each chapter the paragraph around each cited quote with one paragraph either side.
- It answers whether the problem is real, or whether the passages explain it: a dream, a lie, a disguise, a character who is mistaken, a change the story shows happening.
- Confirmation can only uphold or dismiss. A dismissed problem becomes a pass with low confidence, and the explanation is kept for `--verbose`.

This is the main guard against false contradictions, the first risk in §10. It costs a call only when something looks wrong. `partially_met` and `not_addressed` are reported as decided: they have no conflicting passages to show.

### 5.5 References in chapter contracts (`see`)
```yaml
chapter: 7
must_occur:
  - Ilse keeps the promise she made to her brother
  - text: The lighthouse is described as in chapter 2, white with a red lamp room
    see: 2
must_not:
  - text: Re-explains how the tide tables work
    see: 3
```
In Markdown, a trailing `(see 2)`, `(see 2, 5)` or `(see "The Ferry")` on an item.

- A contract with `see` is a two-round comparison. The referenced chapters are the source, and this chapter is the only other chapter in scope.
- It is checked by the steps, not in this chapter's normal batches, so the chapter's own prompt doesn't change.
- Its result is reported with this chapter and counts in its tally. Its evidence can quote both chapters: `"…the red lamp room…" (in 2. The Ferry)`.
- References are only made explicitly. The linter adds an INFO note when a description mentions "chapter 2" without a `see`, because the model would not see chapter 2.
- At most 3 referenced chapters per contract. Each adds notes to the second round, never a chapter's text.

In the book file, `see` works the same way on an `across` item: "Ilse keeps the promise she made to her brother (see 3)" under `### In 4 to 24`.

### 5.6 Runs, watch and unwritten chapters
- **In a run,** the chapters are verified as today. Then the notes rounds run, then the decisions, then any confirmations. Progress shows this as one more stage (`Comparing: notes 3/14`). Results of `see` contracts arrive after their chapter's other results, as their own events. The text and JSON reports put them in the chapter's section.
- **Subset runs:** `arbiter verify 7` with a `see: 2` contract needs notes from chapter 2. They come from the notes cache if it is valid for chapter 2's current text. Otherwise chapter 2 is read (read-only) and noted.
- **Watch:** a dependency index records which requirements take notes from which chapters. Saving chapter 2:
  - re-notes chapter 2;
  - re-notes the second-round chapters of requirements whose source is chapter 2, if chapter 2's notes changed;
  - decides again only the requirements whose notes changed.

  A save that changes no notes costs one notes call.
- **Unwritten chapters:**
  - an unwritten source chapter makes the requirement SKIPPED ("chapter 3 has no text yet");
  - unwritten chapters in scope contribute no notes, and the decision is told which they are;
  - a decision that is not a pass while chapters in scope are unwritten is SKIPPED ("may still happen: 21 to 24 not written yet"), as for "somewhere in" (§4.3). A contradiction between written chapters is still reported.

### 5.7 What the steps can miss
- **Notes hold only what the question asked for.** Reading both chapters in full might reveal a contradiction nobody asked about, such as the lighthouse keeper's name changing when the requirement was about the lighthouse's look. Questions are about a subject and ask for every relevant fact, which narrows the gap without closing it. Canon (§4.5) covers the facts you name.
- **A mistake in an early step carries forward.** Every note must quote the chapter, the decision cites notes, and confirmation reads the real passages. A wrong verdict therefore always comes with the passages to check it against.
- **Phase C measures the gap.** Where two chapters fit in one context (*A Christmas Carol*'s staves do), the eval also runs a full-text comparison as a baseline, to learn what the notes lose.

## 6. Output

### 6.1 Text report
```
7. The Lamp Room   4 passed, 1 failed
  VIOLATED   The lighthouse is described as in chapter 2, white with a red lamp room  (see 2)
             Chapter 7 gives the lamp room green glass; chapter 2 has it red.
             "the green glass of the lamp room"
             "a white tower with its red lamp room" (in 2. The Ferry)
  ...

Book   4 passed, 3 failed, 1 skipped
  Progress: 41,200 of 80,000–95,000 words (52%); 14 of 20–24 chapters; 3 placeholders
  VIOLATED   The forger is named  (first in 18. The Reckoning)
             already in 9. Low Water: "It was Orrin all along," she said.
  VIOLATED   Captain Orrin's limp is described the same way throughout
             Left leg in 3, right leg in 11.
             "Orrin dragged his left leg up the gangway" (in 3. Salt Works)
             "favouring his right leg, Orrin crossed the quay" (in 11. Harbour Lights)
  NOT FOUND  Ilse mentions her brother's debt  (in 2 and 4)
             2. The Ferry: PASS    4. The Lost Pages: NOT FOUND
  VIOLATED   Chapter words: at most 6,000
             3. Salt Works: 7,450 words
  SKIPPED    Ilse learns that Orrin forged the manifest  (somewhere in 10 to 14; not written yet)
  PASS       Canon: Ilse's eyes are grey  (14 chapters)
  PASS       "suddenly": at most 10  (7)

Total: 31 passed, 4 failed (35 contracts in 9 chapters). Book: 4 passed, 3 failed, 1 skipped
```
The layout, labels and colours are those of decision 0914. `--verbose` lists every part of every book contract, with evidence, and for each comparison the questions asked and the notes each chapter gave.

### 6.2 Watch
```
[14:02:31] Re-checked The Lost Pages  (ch-…-lost.html changed)
4. The Lost Pages   5 passed  (was 4 passed, 1 failed)
Book   5 passed, 1 failed, 1 skipped  (was 4 passed, 2 failed, 1 skipped)
  PASS       Ilse mentions her brother's debt  (in 2 and 4)  (was not found)
Total: ...
```

### 6.3 JSON, exit codes, commands
- **JSON:** `arbiter verify --format json` gains a `book` object: `summary`, `progress`, and `results`. Each result has its path, description, category, placement, resolved chapters, status, note and `parts` (chapter, status, evidence).
  - It is null when there is no book file, and the change is additive.
  - The top-level `summary` keeps meaning chapter results only.
  - Comparison results also carry their `notes` (chapter, fact, quote, span) and the `confirmation`, if there was one. Evidence gains `chapter`, set when a quote comes from another chapter.
- **Exit codes:** book results count toward `fail_on` exactly as chapter results do. Progress never does, except under `--final`.
- **`arbiter contracts`:** lists the book contracts with what each selection resolves to and any lint.
- **`arbiter chapters`:** adds the total against the `words` target.
- **`arbiter init`:** scaffolds `contracts/book.md`.

## 7. Model changes (core)

All additive, so existing cache files and JSON reports still read.

- **`model/Book.kt` (new):**
  - `BookContract(path, description, category, placement, references, origin)`;
  - `Placement`, a sealed type: `Each(selection)`, `Somewhere(selection)`, `FirstIn(chapter)`, `AtLeast(n, selection)`, `AtMost(n, selection)`, `Every(n, selection)`;
  - `BookTarget` and `BookLimit`;
  - `BookResult(contract, status, note, parts)`, `BookPart(chapter, result)`;
  - `BookProgress`;
  - `BookReport(results, summary, progress)`.
- **`contracts/ChapterSelection.kt` (new):** the selection grammar. Its `resolve(chapters)` and `describe()` build on `ChapterDeclaration`.
- **`contracts/BookContractSet` and `BookContractSource` (new):** read the book files in `contracts/`. `ContractDirectorySource` stops treating them as unattributed files.
- **`ContractCategory.CANON`:** `Polarity.of` makes it negative; it gets a `PromptBuilder.question`, and `ReasoningTiers` puts it at MEDIUM.
- **Phase C:**
  - `ContractCategory.ACROSS`, used only in book files, with positive polarity;
  - `Contract.references: List<ChapterDeclaration> = emptyList()`, from `see`, and an optional authored split (`ask`, `decide`);
  - `Evidence.chapterId: String? = null`, where null means the chapter the result belongs to;
  - a new `steps/` package:
    - `Split(rounds, decide)`, `NoteQuestion`, `Note(id, chapterId, fact, evidence)`, `Decision`, `Confirmation`;
    - `Splitter` (the fixed splits and authored ones), `NoteTaker`, `Decider` and `Confirmer`, each with its own prompt version;
    - `StepRunner`, which runs a run's rounds, decisions and confirmations;
    - `NotesCache` and `DecisionCache`, beside the results cache;
    - `DependencyIndex`, from each chapter to the requirements that take notes from it.
- **Facade:**
  - `Arbiter.book()` reads the book contracts;
  - the whole-run flow is wrapped in a new `RunEvent` type, so `VerificationEvent` stays per chapter. It adds `ComparisonCompleted(result, chapter)`, where `chapter` is set for `see` contracts, and ends with `BookCompleted(report)`;
  - `WatchEvent.RunFinished` gains `book: BookReport?`.
- **Unchanged:** `ChapterVerifier`, `PromptBuilder` with prompt v2.1, and `CacheFingerprint`. No call ever carries more than one chapter's text.

## 8. Implementation plan

Phases A, B and C each end green (`./gradlew build`), documented, with their decisions recorded and committed on `v2`. Within a phase, the work splits into streams with separate files, so agents can run them in parallel as in v2.

### Phase A: the book file and counting (size M)
| Stream | Owns | Work |
|---|---|---|
| A0 shared types (first, small) | `model/Book.kt`, `contracts/ChapterSelection.kt` | Types and the selection grammar, with tests: number, id, title, range, list, group, prologue, epilogue, all; unknown, ambiguous and drifting numbers; titles containing "and". |
| A1 parsing | `contracts/` | Book-file detection (`book: true`) in YAML and Markdown; `targets`, `groups` and placement headings and keys; `BookContractSource`; book files excluded from chapter attribution; lint. |
| A2 counting and facade | `book/BookMetrics.kt`, `Arbiter.kt` | Word, chapter-by-kind, placeholder, unwritten and phrase counts; progress versus limits; `Arbiter.book()`; the book report at the end of whole runs. |
| A3 CLI and docs | `app/`, `docs/` | Book section (progress and limits), JSON `book`, `--final`, `contracts` listing, `init` scaffold, USER_GUIDE "Book contracts" section, decisions. |

**Acceptance:** on a synthetic book, `arbiter verify` shows progress and flags a chapter over its limit and an overused phrase, with no model call made for the book section. `--final` fails on placeholders and unwritten chapters. Existing tests and cache files are unaffected.

### Phase B: placement (size L)
| Stream | Owns | Work |
|---|---|---|
| B1 planning and combining | `book/BookPlanner.kt`, `book/BookAggregator.kt` | Derived contracts (`book.` and `continuity.` paths, the `first_in` twin, canon); the combination rules of §3.4 with SKIPPED handling and `--final`; table-driven tests over every rule. |
| B2 verification and facade | `Arbiter.kt`, `verifier/`, `model/` | `CANON` category and question; derived contracts join the chapter's batches; reports split into own results and parts; subset runs fill parts from a valid cache (a no-model peek through `CachePolicy`); cache pruning keeps `book.` entries. |
| B3 watch | `Arbiter.kt` (watch), `watch/` | Latest parts and counts per chapter; book recompute; routing for book-file changes (chapters selected before and after the edit). |
| B4 CLI and docs | `app/`, `docs/` | Parts in the book section, watch `Book` delta, progress count including derived contracts, docs, decisions. |
| B5 eval (can start during Phase A) | `eval/` | A `carol-book` case: all five staves of *A Christmas Carol* (public domain, about 38k tokens in total, each stave checked alone). Book contracts for each placement kind, canon facts and continuity, with an altered copy that plants a violation of each. `expected.yaml` and the eval runner extended to book results. |

**Acceptance:** every placement kind is scored on `carol-book` and its altered copy with `gpt-oss:20b`. The canon and continuity false-alarm rate is written up in `docs/eval/RESULTS.md`. Model calls per chapter rise by at most one when the book adds 12 or fewer derived contracts to it.

### Phase C: comparisons in steps (size L; can start once A0 and A1 are done)
| Stream | Owns | Work |
|---|---|---|
| C0 shared types (first, small) | `model/`, `steps/Split.kt` | `Note`, `NoteQuestion`, `Split`, `Decision`, `Confirmation`; `Contract.references`; `Evidence.chapterId`; the fixed splits, with tests. |
| C1 syntax | `contracts/` | `see:` and `(see …)`; the `across` category and its scope; authored `ask:` and `decide:`; lint for unknown, ambiguous and self references, more than 3, and a description that mentions a chapter without `see`. |
| C2 notes | `steps/NoteTaker.kt`, `cache/` | The notes prompt and schema; one call per chapter per round; locating notes and dropping those not found; the notes cache. |
| C3 decide and confirm | `steps/Decider.kt`, `steps/Confirmer.kt` | Both prompts and schemas; note ids to evidence; passages around the cited spans; the decision cache keyed by located quotes. |
| C4 runs and watch | `steps/StepRunner.kt`, `Arbiter.kt`, `watch/` | Rounds after chapter verification; subset runs from the notes cache; `DependencyIndex` and re-noting on save; the SKIPPED rules of §5.6. |
| C5 CLI and docs | `app/`, `docs/` | `see` results in their chapter; `across` results in the Book section; quotes labelled with their chapter; `--verbose` shows each requirement's questions and notes; JSON; USER_GUIDE; decisions. |
| C6 eval | `eval/` | On `carol-book`: consistency (Bob Cratchit's fifteen shillings a week), an arc ("Scrooge goes from turning the charity collectors away to giving generously"), a kept promise (Scrooge's vow at the end of Stave Four, `see 4`, kept in Stave Five), and contradictions planted in the altered copy. A full-text baseline for pairs of staves that fit in one context. |

**Acceptance:**
- no model call carries more than one chapter's text (asserted on the fake client in tests);
- prompt v2.1 is byte-identical, and existing cache hits survive;
- every note and every comparison quote is located and labelled with its chapter;
- in watch mode, saving a source chapter re-decides the requirements that depend on it, and a save that changes no notes costs one notes call;
- the planted contradictions are caught at a measured rate. The false-alarm rate with and without confirmation, and the gap to the full-text baseline, are written up in `docs/eval/RESULTS.md`.

### Phase D: later, if Phase C's eval calls for it
- **Model-written splits** for requirements the fixed splits handle badly. One cached call per requirement reads only the requirement and the chapter list. The split is shown in `arbiter contracts --verbose`, and the author can replace it.
- **Two-level decisions** for very long books, if the notes outgrow one call: decide per act, then over the acts' decisions.
- **`arbiter ask "How is the lighthouse described?"`:** a notes round on its own, printed per chapter with quotes. A search of the book by meaning, at one call per chapter, cached.
- **A reverse outline:** the notes question "What happens in this chapter?" over the whole book.

## 9. Decisions to validate

Each becomes a record (status Proposed) when its phase is built. The recommended choice is first.

1. **Book contracts live in contract files marked `book: true`.**
   - Rejected: a section in `arbiter.yaml`, which mixes settings with writing.
   - Rejected: a fixed file name, which is implicit and unlike `chapter:`.
2. **Placement is checked one chapter at a time and combined.**
   - Derived contracts ride in the chapter's own batches.
   - Their results appear in the Book section, not in chapter tallies.
   - Rejected: a separate book pass per chapter, which costs a second call per chapter with the same text.
   - **Measured** (2026-12-07, `gpt-oss:20b`, carol-book with and without its book file at seeds 42, 43 and 44): riding along costs the staves' own contracts nothing measurable, **70 of 78 both ways**. Planned calls rose by at most one per stave.
     - One seed alone misleads. At seed 42, Stave IV missed two of its own events only with the book file; at seeds 43 and 44 it found them, and it was Stave II that missed one event per run, only without the book file.
     - Compare configurations over several seeds (`llm.seed` in a `--config` file). `--repeat` keeps the seed, so it does not sample this variation.
     - Reports: `eval/results/2026-12-07-book-shares/` (local; `eval/results` is not committed).
3. **Placement grammar:**
   - Markdown placement headings and YAML placement keys, with the fixed vocabulary of §3.4;
   - selections are numbers, ids, titles, ranges, groups, prologue, epilogue and all;
   - numbers are reading-order positions;
   - the linter warns about "Chapter N" title mismatches.
4. **Minimums and finishing checks are progress while drafting.**
   - They become requirements with `--final`, which also counts SKIPPED as a failure.
   - Maximums always apply.
5. **Arbiter counts; the model never does.** This covers words, chapters, placeholders and phrases.
6. **The chapter count counts chapters of kind *chapter*.** Prologue and epilogue are listed separately.
7. **A new `canon` category.**
   - Negative polarity, MEDIUM tier.
   - Opt-in by being written.
   - Measured on the eval before the docs recommend it widely.
8. **Continuity from `state_after` is opt-in** (`continuity: state_after` in the book file). It uses the canon question.
9. **Comparisons are checked in steps, and the model reads one chapter per call.** Notes per chapter, a decision over the notes alone, and a confirmation of any problem against the passages.
   - Rejected: the referenced chapters' full text in one prompt, as in this plan's first draft. It needs up to three chapters of context per call, re-checks whenever either chapter changes, and cannot reach whole-book requirements.
   - Rejected: a "story so far" summary carried from chapter to chapter. An edit to chapter 3 would redo every later chapter, and mistakes would compound.
10. **Every note quotes its chapter, and a decision cites notes, not text.** Notes whose quote isn't found are dropped, so a decision's evidence cannot be invented.
11. **Splits are fixed:** one round of notes by default, two when the requirement has `see`. They are shown, and the author can write their own. Model-written splits wait for the eval (Phase D).
12. **A problem is reported only if confirmation upholds it.** Confirmation reads the passages around the cited quotes, and it can only dismiss a problem, never add one.
13. **The notes, decide and confirm prompts are new and versioned separately.** Prompt v2.1 doesn't change, so no cached verdict is invalidated.
14. **Decisions are cached by the located quotes of their notes**, not by the notes' wording, so re-noting a chapter that says the same thing doesn't re-run them.
15. **A chapter contract with `see` is reported with its chapter** and counts in its tally, though it is checked after the chapter's other contracts.
16. **Deferred:** model-written splits, two-level decisions and `arbiter ask` (Phase D).

## 10. Risks and open questions

- **False contradictions.** Canon, continuity and comparisons ask a 20B model to find disagreement. That is harder than finding an event, and false alarms would bring back the noise you just asked to remove. Mitigations:
  - all of them are opt-in;
  - a comparison's problem is reported only after confirmation against the passages (§5.4);
  - results show the quotes from both sides;
  - Phases B5 and C6 measure the false-alarm rate before the docs recommend them.
- **Notes miss what wasn't asked** (§5.7). C6 compares the notes with a full-text baseline where the chapters fit together, so the gap is measured rather than guessed.
- **Time on the first full run.**
  - A book with 20 canon facts adds 20 contracts to every chapter, roughly two MEDIUM batches per chapter. To keep this down, scope canon facts (`in: act 2`) instead of running them everywhere.
  - Comparisons add one notes call per chapter per round (two rounds when `see` is used, and more if a chapter has over 12 questions), one small decision per requirement, and one confirmation per problem found.
  - After the first run, a save costs a notes call for the saved chapter, and decisions only where its notes changed.
- **Numbers drift** when chapters are inserted or reordered. Lint and the `contracts` listing make it visible, and the docs recommend titles for selections meant to last.
- **Neo's `wordGoal`.** Its meaning needs confirming against Neo's public source before it is used.
- **Option maps in YAML.** An item `{text: …, see: 2}` must not be mistaken for nested keys. It is read as an option map only when it has `text:` and at least one known option key (`in`, `see`, `ask`, `decide` or a placement key). Otherwise it parses as today.

## 11. Not in this plan
- Checks across several books in a series.
- A "story so far" summary carried from chapter to chapter (decision 9).
- Inline annotations in the drafts.
- Scrivener and Google Docs sources.
- A GUI view of the book. The `BookReport` and events are built so that a GUI could use them.
