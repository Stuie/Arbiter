# 0852. Character encoding of stdout and stderr

- Status: Proposed
- Date: 2026-12-01
- Workstream: CLI

## Context
Manuscripts use curly quotes, dashes and ellipses. On Windows, Java writes stdout in the console's code page. Redirected to a file, the JSON then held `?` for every curly quote, so quotes no longer matched the chapter. On a code-page console, `“Alice”` printed as `?Alice?`.

## Decision
- **Redirected stdout** (Mordant reports the output is not interactive) is replaced at start-up by a UTF-8 `PrintStream`. `--format json > report.json` is valid UTF-8 JSON with the quotes intact, on every platform.
- **Interactive output** keeps the platform charset. Text is passed through `TextFolding` for that charset:
  - curly quotes become `'` and `"`;
  - en and em dashes become `-` and `--`;
  - `…` becomes `...`;
  - special spaces become spaces, and zero-width characters are removed;
  - anything else the charset cannot encode becomes `?`.

  Characters the charset can show (such as `é` in code page 437) are left alone. For UTF-8 consoles nothing is folded.
- **stderr** keeps the platform charset, with the same folding. It is for people at a terminal.

## Alternatives considered
- **Always UTF-8.** A code-page console would show mojibake (`â€œ`) instead of readable text.
- **`chcp 65001` or `-Dstdout.encoding`.** These are the user's environment to set, not Arbiter's.

## Consequences
- When stderr is captured by another program on Windows, it is in the ANSI code page (Cp1252), not UTF-8. A tool that decodes it as UTF-8 shows `�` for curly quotes in progress lines. Only stdout is promised to be UTF-8.
- Folding changes only how text is displayed. Matching and the cache always use the original text.
