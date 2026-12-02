# 0900. Folder contracts use the same chapters root as the folder source

- Status: Proposed
- Date: 2026-12-01
- Workstream: FIX

## Context
`FolderSource` looks for chapter folders under `<path>/chapters` when that folder exists, otherwise under `<path>`. `FolderContractSource` always used `<path>`, so a project whose `source.path` named the novel folder (with a `chapters/` folder inside) found every chapter but none of their `contracts.yaml` files (finding C1-01).

## Decision
- `FolderSource.chaptersRoot(path)` is the one rule for where chapter folders live. `FolderContractSource` calls it to find each chapter's folder, for both `contractsFor` and `lint`.
- If the root cannot be read, the contract source falls back to the configured path and reports problems as before; it never throws.

## Alternatives considered
- Duplicating the `chapters/` check in the contract source: two copies of one rule drift apart, which is how the bug happened.

## Consequences
Any later change to how chapter folders are found (for example a configurable folder name) applies to text and contracts at once.
