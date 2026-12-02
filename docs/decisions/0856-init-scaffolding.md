# 0856. How `arbiter init` scaffolds a project

- Status: Proposed
- Date: 2026-12-01
- Workstream: CLI

## Context
Plan §5 asks `init` to write `arbiter.yaml` and one contract stub per chapter, for Neo, folder and single-file manuscripts, with Markdown or YAML stubs. A writer may run it in the wrong folder, against a library with several books, or twice.

## Decision
- **One source, exactly:**
  - `--neo LIBRARY [--book TITLE]`;
  - `--folder DIR`;
  - `--file MANUSCRIPT`, where `.docx` is type `docx` and `.md`, `.markdown`, `.txt` and `.text` are type `markdown`, split at headings (decision 0203).

  Anything else is a usage error (exit 2).
- **Where:** `arbiter.yaml` goes in the working folder, or where `--config` points.
  - `init` refuses when the target already exists, and never overwrites.
  - It refuses when the target is inside a Neo library (`NeoLibraryGuard`, decision 0803). It writes nothing there.
- **Validate before writing:** `init` builds the config in memory, opens it and lists the chapters. Any problem is reported and nothing is written: an unknown book, several books without `--book`, a screenplay, or an unreadable file. After writing, it reads `arbiter.yaml` back with `ProjectLoader.loadConfig` as a check.
- **What is written:**
  - **`arbiter.yaml`:** a commented file with `source`, the `contracts` section (`dir: contracts`, and `outline_cards: true` for Neo), and the `llm` section with the backend and model written out (default `gpt-oss:20b` on Ollama). Paths inside the project folder are relative, with `/`.
  - **The Neo book:** recorded as its `book-…` folder name, not its title, so renaming the book in Neo does not break the project.
  - **One stub per chapter:** `contracts/NN-<slug>.md` or `.yaml` (`--contracts-format`, default `md`), where NN is the reading order. Each stub declares `chapter: "<chapter id>"`, so it keeps applying when chapters are reordered. A Markdown stub has front matter, a short comment and empty category headings. A YAML stub has empty categories. Empty stubs lint clean, with no warnings.
  - An existing stub file is left alone.
- **Afterwards:** `init` prints what it wrote and the next steps (`arbiter contracts`, `arbiter doctor`, `arbiter verify`).

## Alternatives considered
- **Declare stubs by chapter number.** Reordering chapters would then silently move contracts to the wrong chapter.
- **Write first, then validate.** A failed `init` would leave a broken `arbiter.yaml` that the next command finds.

## Consequences
For `folder` sources, chapter folders may already hold `contracts.yaml`. The new stubs then add a second, empty contract file per chapter, which merges harmlessly; delete the stubs if they are not wanted.
