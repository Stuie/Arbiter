# 0304. Contract files inside chapter folders

- Status: Proposed
- Date: 2026-12-01
- Workstream: CON

## Context
The CLAUDE.md layout keeps `contracts.yaml` next to `draft.md` in each `chapters/NN/` folder. Phase 1 added the `source` parameter to `ContractSources.create` so a `folder` source can find these files (`SourceType.FOLDER` KDoc). ING owns how folders become chapters; CON has to map a chapter back to its folder without depending on ING's code.

## Decision
- `FolderContractSource(root)` is added to the composite for `folder` sources, before the contracts directory.
- **A chapter's folder** is:
  1. the folder directly under `root` that holds one of the chapter's `sourceFiles` (the draft);
  2. failing that, the folder whose name equals the chapter id;
  3. failing that, the folder whose `ChapterRef.slugify`d name equals the chapter id.
- **Files:** the folder's `contracts.yaml`, `contracts.yml` and `contracts.md` all apply to that chapter, in that order, with no `chapter:` key needed. If several exist they merge, and duplicate paths follow decision 0300.
- A `chapter:` key that names a different chapter gets a WARNING; the file still applies to its folder's chapter.
- **`lint`** reports contract files in folders whose name matches no chapter id (WARNING), and unreadable or malformed files (ERROR).
- **`watchTargets`:** `root`, recursive, matching only the three file names one level down.
- **`affectedChapters`:** the chapter whose id is the folder name or its slug; null when no chapter matches.

## Alternatives considered
- Requiring `chapter:` in per-folder files: redundant, and it breaks the legacy layout.
- Recursing into deeper folders: the layout is one level deep, and deeper scanning would pick up `resources/`.

## Consequences
If ING de-duplicates folder ids in a way that neither the draft path nor the slug rule reproduces, step 1 still finds the folder as long as the chapter's `sourceFiles` include the draft. The integrator should check this against ING's `FolderSource`.
