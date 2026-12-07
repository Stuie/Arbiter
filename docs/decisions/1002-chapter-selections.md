# 1002. How book files name chapters

- Status: Accepted
- Date: 2026-12-05
- Workstream: BKC

## Context
Groups and placements name chapters. Writers think in chapter numbers, titles and acts; numbers drift when chapters are inserted, titles are stable but long, and some titles contain "and".

## Decision
A `ChapterSelection` is the text as written, resolved against the chapter list each time it is used:
- **The whole text is tried as one term first**, so `Salt and Iron` is a title before it is two items. Otherwise it is split on `,`, `;`, `&` and ` and `, outside quotes.
- **Terms:**
  - a quoted title; `all`, `every chapter`;
  - `prologue`, `epilogue` (by chapter kind);
  - a **number is a position in reading order** (as `arbiter chapters` lists them, prologue included);
  - an id, then a title, exactly and then ignoring case; `chapter N` falls back to position N when no chapter has that title;
  - a group name, ignoring spaces and case; groups may include groups, and a cycle is reported;
  - ranges `A to B`, `A..B`, `A-B` of numbers or titles; open ranges `10..`, `..5`; `before X`, `after X`.
- **Problems:** a term that matches nothing is a WARNING with a "did you mean", and selects nothing; a range that runs backwards is a WARNING. When a number lands on a chapter titled "Chapter N" with another N, or on a chapter whose title is another chapter's number, an INFO note names both.
- **Lint** resolves every group and placement: a placement that selects nothing is one WARNING ("not checked") with the reasons; `first in` naming several chapters uses the earliest, with a WARNING.

## Alternatives considered
- **Numbers as the "Chapter N" in titles.** Most manuscripts have real titles, Neo chapters are untitled by default, and a prologue would make "chapter 1" ambiguous. Positions are what `arbiter chapters` shows.
- **Ids only.** Stable, but unreadable in a book file.
- **Resolving once when the file is read.** Selections would go stale as chapters are added.

## Consequences
- Inserting a chapter moves numeric selections. Lint and the `contracts` listing show what each selection resolves to, and the guide recommends titles for selections meant to last.
