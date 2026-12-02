# 0205. TolerantQuoteLocator strategies and thresholds

- Status: Proposed
- Date: 2026-12-01
- Workstream: ING

## Context
F20: models quote evidence with straightened quotes, changed case, dropped dashes, elisions and small slips. Exact matching then reports real evidence as missing. Plan §4 ING asks for exact, then elision-aware, then a conservative fuzzy fallback for long quotes, with the thresholds recorded.

## Decision
`text/TolerantQuoteLocator` normalizes quote and text with `TypographicNormalizer` (decision 0204) and maps the found span back to original coordinates. It tries each strategy in turn and stops at the first hit:
1. **Exact:**
   - the whole normalized quote;
   - then the *core*: the quote without surrounding quotation marks and leading or trailing ellipses;
   - then the core without trailing `.,;:!?`.
2. **Elision-aware**, when the core contains `...`, `…`, `[...]`, `(...)` or `. . .`:
   - the parts must occur in order;
   - each part starts at most `ELISION_MAX_GAP = 600` normalized characters after the previous part ends;
   - the parts together hold at least `ELISION_MIN_TOTAL_LENGTH = 12` characters;
   - each occurrence of the first part is tried.
3. **Fuzzy**, only for cores of `FUZZY_MIN_QUOTE_LENGTH = 40` to `FUZZY_MAX_QUOTE_LENGTH = 1000` normalized characters:
   - finds the substring with the least edit distance (Sellers' algorithm with Ukkonen's cut-off, `ApproximateMatcher`);
   - accepts it when `1 - distance / max(quoteLength, matchLength) >= FUZZY_MIN_SIMILARITY = 0.90`.
- The most recent normalized text is cached, so locating many quotes in one chapter normalizes it once.

## Alternatives considered
- **A lower similarity (0.8) or fuzzy matching for short quotes:** short quotes at 80% similarity match unrelated text ("the tavern doors" vs "the tavern door" is fine, but "Mara was late" can match other phrases). A false "found" is worse than a "not found", which VER can treat as weak evidence.
- **Token-level (word) similarity:** misses typos inside words. Character edit distance after normalization covers both.
- **An unbounded elision window:** would let the parts of an elided quote match across a whole chapter.

## Consequences
- Paraphrased evidence is not located (by design); VER decides how to treat unlocated evidence.
- The constants are public on the companion object, so VER and EVL can report them. Changing them is a behaviour change to record here.
- The fuzzy step costs roughly `O(maxDistance × textLength)` per quote: about 100 × chapter length for a 1000-character quote.
