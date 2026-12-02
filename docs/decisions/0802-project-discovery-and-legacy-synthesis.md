# 0802. How a project is found, and how legacy layouts become projects

- Status: Proposed
- Date: 2026-12-01
- Workstream: INT

## Context
Plan §3 makes `arbiter.yaml` optional and keeps the v1 layouts working (decision 0003). Every front end needs the same answer to "which project am I in?", so it lives in core as `project/ProjectLoader`.

## Decision
`ProjectLoader.load(start)` tries, in order:
1. **`arbiter.yaml`**, found by walking up from `start` (a file `start` is treated as its folder). It is parsed by `ProjectConfigParser` and must be valid UTF-8. An invalid file is a `ConfigException` naming the file.
2. **A legacy pair in `start`.** The draft is `draft.md` or `draft.txt`, and the contracts are `contracts.yaml`, `contracts.yml` or `contracts.md`. The source is `file`, and the single contracts file is read through `ContractSources(legacyFile = …)`.
3. **A `chapters/` folder in `start` holding chapter folders**, each with a draft or a contracts file (the CLAUDE.md novel layout). The source is `folder`.
4. Otherwise a `ConfigException` that suggests `arbiter init` or `--draft`/`--contracts`.

Other rules:
- **Explicit loads.** `loadConfig(fileOrDir)` serves `--config`, and `legacy(draft, contracts)` serves `--draft`/`--contracts`.
- **Project folder.** For a legacy pair the project folder (and so `.arbiter/cache`) is the contracts file's folder.
- **Paths.** `source.path`, `contracts.dir` and `cache.dir` are resolved against the project folder and stored absolute in `Project.config`. A leading `~` or `~/` expands to the user's home, and an invalid path is a `ConfigException`.
- **Result.** `Project` records the origin (`ConfigFile`, `LegacyPair`, `LegacyFolder`, `InMemory`), the resolved cache folder (null when caching is off), and warnings for the front end to show.

## Alternatives considered
- **Look for legacy layouts while walking up.** A stray `draft.md` in a parent folder would hijack an unrelated directory.
- **Keep paths relative and resolve them in each component.** Every component would need the project folder, and watch routing could not compare paths.

## Consequences
- The CLI and a future GUI open projects identically.
- An `arbiter.yaml` anywhere above the working folder wins over a legacy pair in it. This is intended (an explicit config is authoritative), but the front end should say which project was used (`project.description`).
