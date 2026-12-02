# 0903. A replace rule's replacement is checked when the project loads

- Status: Proposed
- Date: 2026-12-01
- Workstream: FIX

## Context
A `replace` rule's `with` uses Java's replacement syntax, where `$1` is a group and `\` escapes. A value such as `costs $5` or one ending in a backslash passed config validation and then threw `IllegalArgumentException` or `IndexOutOfBoundsException` while a chapter was being read, stopping the run (finding C1-05).

## Decision
- `IngestRule.Replace.replacementProblem()` tries the replacement once against a matcher for the rule's own pattern and returns the error message, or null.
- `ProjectConfigParser` reports a problem as a config error on the rule's line ("ingest.rules[0] (replace): invalid 'with' replacement: ..."), and `IngestPipeline` refuses to compile such a rule with a `ConfigException`.

## Alternatives considered
- Quoting the replacement (`Matcher.quoteReplacement`): it would silently break the documented `$1` group references.

## Consequences
Invalid replacements fail at load, with exit code 2 and the line number, instead of mid-run.
