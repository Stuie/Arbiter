# 0801. A quote that is only a few characters inside quotation marks is not searched

- Status: Proposed
- Date: 2026-12-01
- Workstream: INT

## Context
`EvidenceVerifier` tries a quote as given, then with its wrapping quotation marks and punctuation trimmed. Before trying the trimmed form it requires the result to have at least `MIN_TRIMMED_LENGTH` (8) characters. With the stand-in exact locator, a quote like `"a."` was searched only in its original form, which never matched. `TolerantQuoteLocator` strips wrapping marks itself, so after the merge the same quote matched any stray letter "a" and counted as verified evidence.

## Decision
`EvidenceVerifier.candidates()` returns:
- the original only, when trimming changes nothing;
- **nothing**, when the trimmed core is shorter than `MIN_TRIMMED_LENGTH`, so such a quote is reported unverified;
- otherwise the original, then the trimmed form.

## Alternatives considered
- **Make the tolerant locator stop stripping wrapping marks.** That would change ING's locator contract and its tests.
- **Drop the minimum length.** One- and two-letter "quotes" would then verify against almost any chapter.

## Consequences
A model that quotes a single short word in quotation marks gets an unverified quote. That is the intent, but REV-C may want a different threshold.
