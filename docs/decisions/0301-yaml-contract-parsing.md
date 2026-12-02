# 0301. YAML contract parsing: keys, empty values, errors

- Status: Proposed
- Date: 2026-12-01
- Workstream: CON

## Context
The v1 parser silently turned unknown top-level keys into `must_achieve` contracts (finding F11), ignored empty values, and threw on malformed files. Contract sources must never throw for file problems (decision 0104). The plan asks for did-you-mean warnings, reserved keys and line numbers.

## Decision
- **Category keys** match case- and punctuation-insensitively: `must_not`, `Must Not` and `must-not` are all MUST_NOT. The comparison keeps only letters and digits, lower-cased. This is the same rule as Markdown headings.
- **Reserved keys:** `chapter` is the file's chapter declaration. It must be a single non-blank scalar; otherwise there is a WARNING and the file declares no chapter. `title`, `meta` and `notes` are ignored silently.
- **Unknown top-level keys** are skipped with a WARNING carrying the key's line. When the key is within a small edit distance of a category or reserved key (at most a third of its length, 1–3 edits), the message says "did you mean …". Otherwise it lists the valid keys. There is no fallback category.
- **Empty values:**
  - A null or blank leaf, an empty nested list or an empty nested map is skipped with a WARNING naming its path and line.
  - A category whose whole value is empty (`must_not:` with nothing under it) gets an INFO, because templates and scaffolds often leave categories empty.
- **Malformed YAML and duplicate keys** make the file unusable: no contracts and one ERROR with kaml's message and line. A document whose root is not a map is also an ERROR.
- **Line numbers:** each contract's `ContractOrigin.line` is the line of its value, from kaml's `YamlNode.location`.
- **API:**
  - `YamlContractParser.read(text, file)` never throws and returns a `ContractFileContent`: chapter declaration, contracts, warnings, and a usable flag.
  - `parse(text, file)` keeps its Phase 1 shape: it returns the contracts and throws `ContractParseException` for an unusable file.
  - Non-string scalars (`42`, `true`) become their text. Block scalars are trimmed but otherwise kept as written.

## Alternatives considered
- Making unknown keys an ERROR: one typo would block verification of the whole chapter. A WARNING still shows the problem.
- Strict category spelling (exact `ContractCategory.fromKey`): Markdown must be lenient anyway, so the two formats would behave differently for no gain.

## Consequences
A typo'd category silently loses nothing: the author sees a warning with the likely fix. Callers that want warnings must use `read`.
