# 0914. Quieter, coloured text output, and a watch view that shows what changed

- Status: Proposed
- Date: 2026-12-02
- Workstream: FIX

## Context
The owner tried v2 on a real book and found the output overwhelming. Passes and failures were hard to tell apart among the warnings, and in watch mode it was "basically impossible to tell what passed or failed, what changed, if anything".

A run of seven chapters printed:
- a progress line for every contract;
- the same results again in the report, with four or five lines per contract (requirement, evidence, note, confidence);
- empty blocks for chapters without contracts;
- warnings that repeated what the report said.

The layout of decisions 0851 and 0855 put completeness ahead of scanning.

## Decision
**Text report** (`TextFormatter`). Per chapter with contracts:
- **Heading:** `2. The Ferry   2 passed, 2 failed`. The number is the reading-order number that `verify 2` accepts. The tally leaves out zero counts. "Failed" counts partial, not found and violated. Errors and skipped are counted separately.
- **Result lines:** one per contract, worst first, as a fixed-width label and the requirement: `PASS`, `PARTIAL`, `NOT FOUND`, `VIOLATED`, `ERROR`, `SKIPPED`. Confidence is shown only when it is not high.
- **Under problems only:** the model's note, the evidence (marked when a quote is not in the text) and any error, indented under the requirement.
- **Passing contracts** get one line and no evidence.
- **Chapter warnings and the placeholder reminder:** `!` lines under the heading.
- **Chapters without contracts:** one shared line, `No contracts yet: 4. The Lost Pages, 5. Interlude`.
- **Totals:** a `Total:` line when more than one chapter was checked.
- **Unwritten chapters** (decision 0915): a yellow `N skipped, not written yet` heading. Their "chapter has no text" warnings are hidden.

**`--verbose` adds:**
- evidence for passes;
- the contract path and file:line;
- the chapter id, source and contract files;
- cache marks;
- per-contract progress;
- the verifier's own warnings (such as cache cleanup);
- INFO lint.

`--timings` and `--problems-only` keep their meaning.

**Colours** (`Style`, applied through Mordant):
- green: pass;
- red: partial, not found, violated;
- yellow: skipped and warnings;
- magenta: errors (no verdict could be reached);
- grey: detail;
- bold: headings.

The labels stay readable without colour.

**When colours are used:**
- `--color auto|always|never` is a global option.
- `auto` follows Mordant's detection: colours on an interactive terminal, none for files and pipes, `NO_COLOR` turns them off, `FORCE_COLOR` turns them on.
- On Windows, the program turns on the console's escape processing at start (`WindowsConsole`, through JNA, which Mordant already ships). If that fails, `auto` stays plain.

**Progress:**
- On an interactive colour terminal: one grey status line on stderr, redrawn in place (`Checking 2/7: The Ferry, 3/4 contracts (asking the model)`). It is cleared before anything else prints.
- Elsewhere (pipes, files, CI): one line per chapter that has contracts.
- Progress never repeats results.

**Lint and doctor:**
- Contract-file errors are red and warnings yellow.
- `doctor` colours its OK, WARNING, ERROR and INFO labels.

**Watch** (`WatchPrinter`):
- Run 1 prints the normal report.
- Each later run prints:
  - `[14:32:05] Re-checked The Ferry  (ch-…-ferr.html changed)`;
  - for each re-checked chapter, the tally with the tally before (`3 passed, 1 failed  (was 2 passed, 2 failed)`) or `(no change)`;
  - every contract whose status changed, with what it was (`PASS  Ilse confesses…  (was not found)`, `(was skipped)`, `(new)`);
  - the contracts still failing, one line each;
  - one `No change:` line for chapters that changed nothing and fail nothing;
  - a `Total:` line over every chapter's latest results.
- Between runs, the status line reads `Watching for changes (Ctrl+C to stop). Last check 14:32:05: 6 passed, 4 failed`. Without a live terminal it is a plain note.

**Unchanged:**
- The JSON outputs and JSON Lines keep their shape. The summary gains `skipped`.
- The rule that results go to stdout and everything else to stderr still holds.

## Alternatives considered
- **Keep the old layout and only add colour.** Colour does not fix four lines per passing contract, or progress that repeats the report.
- **Unicode symbols (✓ ✗) instead of labels.** Legacy Windows code pages cannot show them (decision 0852). Labels also read well without colour and in logs.
- **Hide passing contracts by default.** Seeing what passes is part of checking a chapter, so a pass gets one line. `--problems-only` hides them.
- **Clear the screen on each watch run.** Writers lose the history they scroll back to compare. The delta plus a total gives the same overview without erasing anything.
- **Count partial apart from failed in the tally.** Partial is not met. Showing it as failed (red) matches the exit code under the default `fail_on: problems`. The result line still says PARTIAL.

## Consequences
- Scripts that scraped the old text (`Summary: 3/3 satisfied`, `[OK]`) must switch to `--format json`, which was always the stable interface (decision 0851).
- The status line is used only when stdout is an interactive colour terminal. If stderr alone is redirected while stdout is a terminal, the redraw codes go into the stderr file.
- Mordant 3 does not turn on Windows escape processing itself. If a later Mordant does, `WindowsConsole` can be removed.
