# 1007. A `canon` category for established facts

- Status: Proposed
- Date: 2026-12-05
- Workstream: BKC

## Context
"Ilse's eyes are grey" is not something every chapter must establish; it is something no chapter may contradict. Written as `must_not` ("Ilse's eyes are not grey") it reads backwards and the linter flags it. Written as `must_establish` it would fail every chapter that never mentions her eyes.

## Decision
- **New category `canon`** (`ContractCategory.CANON`), written like any other: `## Canon` in Markdown, `canon:` in YAML, in chapter files or book files.
- **Negative polarity**, like `must_not`: the model is asked whether the chapter contradicts the fact (`present` / `borderline` / `absent`), and *absent* is SATISFIED. A satisfied canon result needs no quote (nothing to quote when the chapter never touches the fact).
- **The question** says that a change the chapter itself shows happening is not a contradiction, nor is a character who lies or is mistaken, and that a chapter that never touches the fact passes. The fact is labelled "Fact:" in the prompt.
- **MEDIUM reasoning tier**, like `must_not` and `must_achieve`: finding a contradiction needs more care than finding an event.
- **Prompt v2.1 is not bumped**: the text for existing categories is unchanged, so no cached verdict is invalidated; canon contracts are new and have no cache entries.
- **Opt-in by being written.** The eval measures its false-alarm rate (Phase B) before the guide recommends it widely.

## Alternatives considered
- **`must_not` with the fact negated.** Awkward to write and to read in reports.
- **A separate canon file format.** Another syntax to learn for one list.

## Consequences
- Consumers that switch over every category must handle `canon`.
- A book with many canon facts adds them to every chapter's checks once book contracts are checked (Phase B); the guide suggests scoping them with a placement.
