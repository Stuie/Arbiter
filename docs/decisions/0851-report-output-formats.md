# 0851. Text and JSON report layout

- Status: Proposed
- Date: 2026-12-01
- Workstream: CLI
- Note: The text layout was revised by [0914](0914-quieter-coloured-output.md); the JSON layout stands.

## Context
The v2 report has several evidence quotes per result, each verified or not, an ERROR status, cache and timing data, warnings and run statistics (findings F33, F08). Writers read the text report; tools read the JSON. Neo chapters may still hold placeholders that Arbiter leaves out of the text it checks.

## Decision
**Text** (`TextFormatter`), per chapter:
- A header with `Chapter:` (display name and id), `Source:` and `Contracts:`, and `INCOMPLETE: …` when the run stopped part-way.
- Results sorted worst first: error, violated, not found, partial, satisfied, then by contract order.
- Each result starts with an ASCII marker (`[OK]`, `[??]`, `[--]`, `[!!]`, `[ER]`), its path, the status and the confidence, then `(cached)` or, with `--timings`, its duration. Under it come:
  - `Requirement:` (or `Must not:` for must_not contracts) with the contract text;
  - one `Evidence:` line per quote found in the chapter, and `Evidence (not found in the text):` for each quote that was not;
  - `Note:`, and `Error:` for ERROR results.
- A `Warnings:` section, then the placeholder reminder, then the `Summary:` line. `--timings` adds a line with the time, the model calls, the cache hits and the tokens.
- `--problems-only` hides satisfied results and says `All N contracts satisfied.` when nothing is left.
- For several chapters (or any failure), the reports are separated by a dashed rule. A chapter that could not be checked shows `NOT VERIFIED: <reason>`. A `Total:` line ends the output.

**JSON** (`JsonOutput.verifyRun`), one document per run with `schemaVersion: 2`:
- `project`, `failOn` and `exitCode`;
- `summary` (chapters, complete, failed, and counts by status);
- `stats` (cache hits and misses, model calls, tokens, duration);
- `reports`: each `ChapterVerificationReport`, serialized unchanged (spans, every evidence quote with `verified`, `fromCache`, `durationMs`, warnings), plus `complete` and `placeholders`;
- `failures` (chapter, message, exception type, `backendUnavailable`);
- `lint`.

When a chapter fails, the document is still printed with what finished. When the command stops before verifying anything (a usage, configuration or pre-flight error), stdout stays empty and the exit code and stderr say why.

**Placeholder reminder:** for Neo chapters, the CLI loads each verified chapter again and counts `PLACEHOLDER` notes. When there are any, the text says "Reminder: N placeholders still in this chapter. Arbiter leaves placeholders out of the text it checks, so a contract they stand in for may show as not found." The JSON has the count. Other sources have no placeholder notes and show nothing.

## Alternatives considered
- **Unicode markers (`✓ ? ✗`) as in the original CLAUDE.md.** Windows consoles on legacy code pages print them as `?`, which reads as a status. The ASCII markers survive every console.
- **Report order as in the contract file.** Worst first puts what needs attention on the first screen. JSON keeps the original order.
- **A new JSON shape for results.** Keeping `ChapterVerificationReport` unchanged means one schema for the CLI, the cache and a future GUI.

## Consequences
- Counting placeholders loads each Neo chapter a second time. This is cheap next to a model call, and only Neo sources pay it.
- Tools should check `schemaVersion` before reading the JSON.
