# 0850. CLI structure, global options and what every command does first

- Status: Proposed
- Date: 2026-12-01
- Workstream: CLI

## Context
Plan §5 replaces the single `verify` command with eight commands that share options, project loading, error handling and output streams. They should behave the same way and be testable without a real model, a real terminal or real file watchers.

## Decision
- **Shape:** a Clikt root command `arbiter` (`ArbiterCli`) with the subcommands `verify`, `watch`, `chapters`, `show`, `contracts`, `init`, `doctor` and `eval`, in that order in `--help`. Each extends `ArbiterCommand`. It implements `suspend fun execute(): Int` and returns an exit code; the base class turns exceptions into messages and codes (decision 0853).
- **Seam for tests:** `CliEnvironment` holds the working folder, the LLM client factory, the `ProjectLoader`, the file-watcher factory, the stream charsets, a clock and the version. `main` builds the real one; tests pass a `FakeLlmClient` factory and a scripted watcher.
- **Global options** (before the command name): `--config PATH`, `--debug`, `-q/--quiet`, and two additions to §5:
  - `-v/--verbose`: shows INFO-level contract notes;
  - `--version`.
- **Project loading:**
  - `--draft` and `--contracts` must be given together and cannot be combined with `--config`. Together they give `ProjectLoader.legacy`.
  - Otherwise `--config` (a file, or a folder holding `arbiter.yaml`) gives `loadConfig`.
  - Otherwise `ProjectLoader.load(workingDir)` applies (decision 0802).
  - Every command that loads a project (`verify`, `watch`, `chapters`, `show`, `contracts`) prints `Project: …` and the project's warnings to stderr. `doctor` reports the project as one of its checks, `init` writes one, and `eval` loads one project per case, so they do not announce one.
- **Contract lint** (`Arbiter.lint()`) is printed before `verify` and `watch` start, on stderr:
  - ERROR always, even with `--quiet`;
  - WARNING unless `--quiet`;
  - INFO only with `--verbose`.

  `contracts` prints the same lint on stdout, because there it is the result.
- **Pre-flight:** `verify`, `watch` and `eval` call `health()` once before any work. When the backend is unreachable or the model is missing, they print the backend's own message and exit 3 without sending a request (finding F12).
- **Chapter selectors** go through `Arbiter.selectChapters`. An unknown or ambiguous selector exits 2, listing the chapters.

## Alternatives considered
- **One command with modes** (`verify --watch`, `verify --list`). The options and exit codes differ enough that separate commands read better in `--help`.
- **Global `--backend`/`--model`.** They belong to the commands that call a model. Putting them on the root would offer them to `chapters` and `show`, which ignore them.
- **A pre-flight in the core.** The facade already exposes `health()`, and only front ends know whether a run is about to start.

## Consequences
- Adding a command means one class and one line in `ArbiterCli.create`.
- `--verbose` exists only to show INFO notes. If more verbosity levels are needed later, it is the place for them.
