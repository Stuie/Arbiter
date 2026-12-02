# 0300. Contract paths: indexed list items, normalized keys, enforced uniqueness

- Status: Proposed
- Date: 2026-12-01
- Workstream: CON

## Context
A contract path is the contract's id within a chapter and the key of its cache entry. The v1 parser left the index out of the paths of list-of-maps items, so `- trait: …` twice gave two contracts with the same path (finding F06). The plan requires that duplicate paths be impossible and that `.md` and `.yaml` files with the same content give the same paths.

## Decision
- **Shape.** A path is the canonical category key, then one segment per map key and `[index]` per list item. Every list item gets its index, including list-of-maps items, so paths look like `must_occur[1]`, `must_occur[1].beat` and `must_establish.protagonist[0].name`.
- **Key segments are normalized** (`ContractKeys.segment`). This applies to YAML map keys, Markdown sub-headings and Markdown `key:` prefixes. A key is lower-cased, every run of characters other than letters, digits and `_` becomes `_`, and `_` is trimmed from both ends. So `POV grounding`, `pov-grounding` and `pov_grounding` are all `pov_grounding`, and a key can never contain `.`, `[` or `]`.
- **Uniqueness is enforced wherever contracts meet** (`ContractMerger`): within one file, across the files for one chapter, and across sources in the composite. The first contract with a path wins. Each later one is dropped with a `Severity.ERROR` warning that names both locations. Merge order is file-name order inside the contracts directory, and per-folder files, then the directory, then outline cards across sources.
- `ContractLinter` also reports duplicate paths, for sets not built by these sources (API, tests).

## Alternatives considered
- Index only when needed for uniqueness (`must_achieve.hook`): readable and stable under reordering, but the plan and task call for the index (`must_occur[1].beat`), and the rule would make paths depend on sibling items.
- Continuing list indices across the files of one chapter, so two files with `must_occur` lists never collide: friendlier, but a path in one file would change whenever an earlier file's list grew. The plan asks for an error instead.
- Keeping YAML keys verbatim: Markdown sub-headings are naturally Title Case, so `.md` and `.yaml` paths would differ (`Protagonist` vs `protagonist`).

## Consequences
- Paths from the CLAUDE.md example change from v1 (`must_establish.protagonist.name` becomes `must_establish.protagonist[0].name`). A v1 cache could not be reused anyway (decision 0008).
- Inserting an item shifts the indices of later items in the same list. This is positional, as in v1.
- Two files for one chapter that both have a `must_occur` list collide. The ERROR names both places; the author keeps each category in one file.
