# 1003. Placement grammar

- Status: Proposed
- Date: 2026-12-05
- Workstream: BKC

## Context
A book contract needs to say where it applies and how the chapters' answers combine: in every chapter, in some named ones, somewhere in a range, first in one chapter, at least or at most N times, or regularly.

## Decision
- **Markdown:** a `###` heading under a category is a placement: `Everywhere`, `In every chapter`, `In 2 and 4`, `Only in act 2`, `Before 18`, `After "The Wreck"`, `Somewhere [in X]`, `First in X`, `In at least N [chapters] [of X]`, `In at most N …`, `Every N chapters [in X]`. A trailing colon is allowed.
- **YAML:** an item that is a map with `text:` and placement keys: `in`, `before`, `after` (one at most, a list is joined), and one of `somewhere_in`, `first_in`, `at_least`, `at_most`, `every`. `somewhere_in` and `first_in` carry their own chapters. An unknown key or a bad combination is a WARNING, and the item is ignored.
- **No placement** means every chapter.
- **In book files, contract paths are `category[index]`**, counted across placement headings, so a heading's wording is not part of the path; the placement is stored beside the contract (`BookContract`).
- A `###` heading under a category that is not a placement is a WARNING, and its items are ignored rather than guessed at.
- **Checking** placements (Phase B) combines per-chapter answers: Each = the worst, Somewhere = the best, FirstIn = here and not earlier, AtLeast / AtMost = counts, Every = longest gap.

## Alternatives considered
- **Placement in the contract text** ("in chapter 4, Ilse…"). The model would have to parse it, and lint could not check it.
- **Sub-headings as path segments, as in chapter files.** A heading like "Somewhere in 10 to 14" would make an awkward and unstable path.

## Consequences
- Book files cannot use `###` headings for grouping the way chapter files can (`### Protagonist`). A non-placement heading is a warning, so the mistake is visible.
