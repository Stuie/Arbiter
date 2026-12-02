# 0307. Legacy single contracts file

- Status: Proposed
- Date: 2026-12-01
- Workstream: CON

## Context
Legacy mode (`--draft F --contracts F`, or a folder with `draft.md` and `contracts.yaml`) has one chapter and one contracts file with no `chapter:` key. Phase 1's stand-in `YamlFileContractSource` read only YAML.

## Decision
- `SingleFileContractSource(file)` replaces the stand-in. It reads YAML or a Markdown checklist, chosen by extension (`.md` is Markdown, anything else YAML), and applies to every chapter it is asked about.
- A `chapter:` key, if present, is not checked. Legacy mode has exactly one chapter, whose id comes from the draft's file name.
- Its display string is the path as given (absolute from `Arbiter.legacy`), as in Phase 1.
- `lint` reports the file's read or parse failure. `affectedChapters` returns every chapter when the file changes.
- `YamlFileContractSource` remains as a typealias so Phase 1 callers (`ArbiterTest`) compile. The integrator may remove it.
- `ContractSources.create(..., legacyFile = f)` wraps it in the composite with outline cards (if enabled) and the linter, and does not scan `contracts.dir`.

## Alternatives considered
- Checking `chapter:` against the one chapter: a file copied from a project, still naming its chapter id, would then fail in legacy mode for no benefit.

## Consequences
`arbiter verify --contracts contracts.md` works without a project file.
