# 1008. Continuity from `state_after` is opt-in and uses the canon question

- Status: Accepted
- Date: 2026-12-05
- Workstream: BKC

## Context
`state_after` says where things stand when a chapter ends. The next chapter should not contradict it without showing the change. Checking that automatically is useful, but it asks a 20B model to find disagreement, which risks false alarms on every chapter.

## Decision
- **Opt-in** with `continuity: state_after` in a book file (Markdown: a `## Continuity` section with `- state_after`; `off` turns it off).
- Each chapter's chapter-wide `state_after` contracts become **canon facts** (`continuity.<path>`) in the next chapter in reading order (any kind, so a prologue's state carries into chapter 1). Section-scoped ones are not carried.
- The fact's text names where it comes from: "At the end of The Ferry, ilse location: On the north shore" (the path's keys give the subject).
- They are checked with the canon question (decision 1007), ride in the chapter's MEDIUM batch, and are combined into **one Continuity result** in the Book section: SATISFIED with "N facts carried", or the worst share, listing the chapters and facts. Facts carried into an unwritten chapter are left out.
- The state of an unwritten chapter is still carried: it is the plan for where things stand.

## Alternatives considered
- **On by default.** Every project with `state_after` would get new checks, and new false alarms, without asking.
- **A "story so far" summary.** An edit to an early chapter would change every later check, and mistakes would compound (plan §11).
- **One Book line per fact.** A long book has hundreds; one line that expands when it fails keeps the section readable.

## Consequences
- Continuity results depend on the previous chapter's contracts, so editing chapter 3's `state_after` re-checks chapter 4's continuity facts (their text changes).
- The false-alarm rate is to be measured on the `carol-book` eval before the guide recommends continuity widely.
