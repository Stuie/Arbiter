# 1010. `see` makes a chapter contract a two-round comparison

- Status: Accepted
- Date: 2026-12-05
- Workstream: BKC

## Context
Authors write "as in chapter 2" in a chapter contract, but the model only reads the chapter being checked. Chapter 7's "Ilse keeps the promise she made" can only be judged with what chapter 3 says.

## Decision
- **Syntax.** A trailing `(see 2)`, `(see 2, 5)` or `(see "The Ferry")` on a Markdown item. In YAML, a map with `text` and `see` (a scalar or a list), optionally `ask` and `decide`. Markdown takes `ask:` and `decide:` as sub-items. The reference is a chapter selection, as in book files.
  - A YAML map with `text` but none of `see`, `ask` and `decide` keeps its old meaning: keys are path segments.
  - `ask` or `decide` without `see` in a chapter file is a warning, and they are ignored.
- **Meaning.** The referred chapters are the sources, noted first; their notes are carried into this chapter's question ("Notes from other chapters: - In The Ferry: …"); this chapter is the only other chapter in scope. At most 3 sources (more is a warning). A reference to only the chapter itself, or to nothing, gives an ERROR result explaining why.
- **Running.** These contracts leave the chapter's normal batches, so the chapter's own prompt does not change. They are compared right after the batches, inside the chapter's run. Their results join the chapter's report and tally, and count in `Started.contractCount`. Progress arrives as `VerificationEvent.Comparing`. A backend that becomes unavailable during a comparison makes the chapter `Failed`, with a partial report.
- **Evidence** from another chapter carries `Evidence.chapter`. Text output adds `(in 2. The Ferry)`, and JSON adds the chapter object.
- **Watch.** Saving chapter 2 also re-checks every chapter whose `see` refers to it. Its own results come from the cache; only the comparison is redone, and it costs nothing more when chapter 2's notes did not change.
- **Lint.** A description that mentions "chapter N" without `see` gets an INFO note suggesting `(see N)`. `arbiter contracts` shows what each `see` resolves to, warns about unknown, self and excess references, and with `--verbose` shows the questions.

## Alternatives considered
- **Detecting "chapter 2" in the text automatically.** Too easy to misread ("the chapter 2 years later"), and it would change existing contracts silently.
- **Putting the referenced chapter's text in the prompt.** Breaks the one-chapter rule.

## Consequences
- A trailing "(see …)" in an existing Markdown item now has a meaning, and its description loses that suffix (a cache miss for that contract).
- A `see` contract is not sent to the model by `Arbiter.verify(chapter, contracts)` with a loaded chapter (the API used by eval). There it is checked as an ordinary contract, since no other chapter is known.
