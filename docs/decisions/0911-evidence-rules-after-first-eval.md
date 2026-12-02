# 0911. Unquoted contradictions, ellipsis-joined quotes and quotes that are not from the text

- Status: Proposed
- Date: 2026-12-01
- Workstream: FIX

## Context
The live evaluation found three evidence problems.
- The model often answered "contradicted" for an event that simply does not happen, with no quote, which reported a requirement as violated when it was only missing.
- Quotes joined two passages with "..." and so were never found, which lowered confidence on correct verdicts.
- Some "quotes" were the requirement copied back or fragments of the reply's JSON (`verdict`, `"],`), which looked like evidence that could not be found.

## Decision
`EvidenceVerifier` applies three rules.
- A positive-category verdict of VIOLATED (contradicted) with no quote found in the text becomes NOT_FOUND with LOW confidence and a note. A MUST_NOT verdict of present keeps the existing rule: VIOLATED with LOW confidence.
- A quote with an interior ellipsis is found when every part of at least 8 characters is found in order. The span runs from the first part to the last.
- An unverified quote that is empty, a field or verdict word of the reply format, holds a reply field (`verdict":`), ends like a JSON array or object, or is part of the requirement's own wording is left out, and a note counts what was left out. A quote with a stray JSON tail (`"...text."],`) is trimmed and searched for.
- One string holding several quotes joined the way JSON joins strings (`first.","second.`) is split into those quotes, and each is searched for on its own. This rule was added after the re-runs in RESULTS.md, from quotes seen in them.

## Alternatives considered
- Mapping every unquoted contradiction to PARTIAL: it would claim partial support that the model did not quote.
- Leaving the prompt to fix it alone: the prompt helps (decision 0912), but the model still does it sometimes.

## Consequences
A contradiction must now be quoted to stand. A real contradiction that the model fails to quote is reported as not found, with a note saying why, which a writer reading the report can still check.
