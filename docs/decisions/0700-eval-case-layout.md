# 0700. Each eval case is an Arbiter project plus a small case.yaml

- Status: Proposed
- Date: 2026-12-01
- Workstream: EVL

## Context
Plan §7 sketches a `case.yaml` that carries its own `source` block next to `contracts.yaml | contracts.md` at the case root. The task for this workstream asks instead that each case folder be a valid Arbiter project (`arbiter.yaml`, contract files in `contracts/` that declare `chapter:`). The two layouts cannot both hold, and the choice decides whether the eval exercises the same loading path that users get.

## Decision
- **`arbiter.yaml` is the only place for project settings.** Each case folder is a complete project: `arbiter.yaml` holds `source:`, `ingest:` and `contracts:`, exactly as in a user's project. `arbiter verify` run inside the folder verifies the case's chapter.
- **`case.yaml` holds eval metadata only.** Its keys are `name`, `title`, `description`, `tags`, `chapter` and `expected` (default `expected.yaml`). It is parsed strictly, so an unknown key is an error with its line. When `name` is present it must equal the folder name.
- **Contracts live in `contracts/`** (`contracts.dir: contracts`). Every contract file declares `chapter:` with the same selector that `case.yaml` uses. The Neo case also turns on `outline_cards`.
- **`chapter:` selects the chapter to verify.** `ChapterSelector` tries an exact chapter id, then an order number, then a title or display name (case-insensitive), like the CLI selectors in §5. A missing selector is allowed only when the source has exactly one chapter. Single-file cases use `"1"`.
- **Prose chapter files have no heading line.** The title lives in `case.yaml`, so the first paragraph of the text is the chapter's real opening. The Macbeth scene keeps `SCENE III. A heath.`, because in a play that line is the scene's setting. Prose cases use `chapter.md`. Macbeth uses `chapter.txt`, which also covers the plain-text path. The Neo case uses `neo-library/`.
- **Discovery.** `EvalCorpus.discover` treats every immediate subdirectory of the corpus that holds `case.yaml` as a case, sorted by name. Loading reads only `case.yaml`, `arbiter.yaml` and `expected.yaml`. The manuscript and contracts are opened when the case runs, through `CaseSourceFactory` (decision 0706).

## Alternatives considered
- **`source:` inside `case.yaml`, as §7 sketches.** This duplicates the `arbiter.yaml` schema, which would then drift. The case could not be run with `arbiter verify`.
- **A single `contracts.yaml` at the case root.** That is legacy mode. It would not exercise contract directories, `chapter:` matching, or Markdown and YAML files living side by side.

## Consequences
- A case behaves exactly like a user's project, so ingest and contract bugs show up in eval results.
- On a branch without the ING and CON implementations, the cases cannot run through the real factories. The tests use a spec-based stand-in instead (decision 0706).
- The CLI's `arbiter eval` should load cases with `EvalCorpus.loadAll` and must not re-implement discovery.
