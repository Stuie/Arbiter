# 0860. Help topics in the CLI, with tested examples

- Status: Proposed
- Date: 2026-12-08
- Workstream: CLI

## Context
Writing contracts is the hardest part of using Arbiter, and the full rules were only in `docs/USER_GUIDE.md`, which the bundles (decision 0106) do not ship. An AI assistant helping an author can run `arbiter --help` but cannot be relied on to find the repository's docs. Per-command `--help` covers options, not file formats. Examples in documentation drift from the parsers unless something checks them.

## Decision
- **`arbiter help [TOPIC...]`**, a command that needs no project and no model, prints guides stored as text resources in the app jar (`app/src/main/resources/help/*.txt`): `contracts`, `book`, `writing`, `agents`, `sources`, `ingest`, `config`, `report`, `integrate`, and `all`. With no topic it lists them; a command name prints that command's `--help`; an unknown name is exit status 2 with a "did you mean". A topic wins over a command of the same name (`help contracts` is the topic; `contracts --help` the command). Topics have a few other names (`ai`, `arbiter.yaml`, `json`, ...).
- **Root `--help`** ends with the topic list and a line sending AI assistants to `arbiter help agents`. Each command's `--help` ends with "See also: arbiter help ..." naming the topics that explain it. Epilogs are printed as written (`ArbiterHelpFormatter`), so lists and columns survive Clikt's rewrapping.
- **The `agents` topic** is written for an AI assistant: what Arbiter does, ground rules (never edit the manuscript or a Neo library, show the author what was written, ask before running `verify` or `watch`, which send text to a model and take time or money), the steps (find chapters with `chapters --format json`, questions to ask per category and for the book, write the files, check them with `contracts` and its exit status, a table of common messages and fixes), and a checklist for each contract.
- **Examples are files**, in `help/examples/` (`chapter.md`, `chapter.yaml`, `book.md`, `book.yaml`, `from-notes.md`, `arbiter.yaml`), included into topics by an `@include` line and indented like it. Tests read every example with the real parsers and the linter and fail on any warning or note, check that each Markdown example and its YAML twin give the same contracts, paths, placements and resolved chapters, and parse the `arbiter.yaml` example and every rule shown in the `ingest` topic.
- **Topics keep up with the code**: tests fail when a contract category, placement key, ingest preset, rule type, source type or backend is missing from its topic, when a line is wider than 78 columns, or when a command's "See also" names a topic that does not exist.
- **The README and the user guide are checked too**: every complete contract file in them must parse without a warning, every `arbiter.yaml` snippet must be valid (with a minimal `source:` added; a block introduced as "not a working file" is skipped), and the README must show the help examples exactly.
- **`docs/INTEGRATING.md`** is the developer guide for other formats and tools (export with ingest rules; drive the CLI's JSON or the core facade; write a `ManuscriptSource`). The `integrate` topic summarises it and points there.

## Alternatives considered
- Put everything in each command's `--help`: the formats are not any one command's, and Clikt rewraps help text into paragraphs.
- Ship `docs/` in the bundles and print a path: a reader has to open files elsewhere; an assistant may not.
- Man pages: not available on Windows, and not in the bundles.
- Generate topics from the user guide: Markdown tables and links read poorly in a terminal, and the guide is written for people reading it in order.

## Consequences
- The same material lives in three places (help topics, README, user guide). The tests keep the examples identical and parseable, but prose can still drift; a change to a format should update all three.
- Adding a source type, preset, placement or category fails `HelpTopicsTest` until its topic mentions it.
- The jar grows by about 70 KB of text (less, compressed).
