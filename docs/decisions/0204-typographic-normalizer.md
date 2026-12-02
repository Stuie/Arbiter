# 0204. TypographicNormalizer mapping

- Status: Proposed
- Date: 2026-12-01
- Workstream: ING

## Context
Decision 0007 and F23 call for normalization used only for matching and hashing, with offsets mapping back to the original. Plan §4 ING lists the classes of characters to fold; the exact table and order needed fixing.

## Decision
`text/TypographicNormalizer` processes the input one *segment* at a time: a code point plus any combining marks or conjoining jamo after it.
- **ASCII fast path:** letters are lower-cased and `` ` `` becomes `'`.
- **A single known typographic character** maps directly:
  - **Quotes and apostrophes** become `'` or `"`: `‘ ’ ‚ ‛ ′ ‵ ‹ › ʼ ʻ ʹ ´ ＇ ❛ ❜` and `“ ” „ ‟ ″ ‶ « » 〝 〞 〟 ＂ ❝ ❞`.
  - **Dashes and hyphens** become `-`: `‐ ‑ ‒ – — ― − ⸺ ⸻ ﹘ ﹣ － ⁃ ֊ ־ 〜`.
  - **Ellipses** become `...`: `…` and `⋯`.
  - **Brackets**: full-width and other variant forms of `( ) [ ] { } < >` become ASCII (`（ ） ［ ］ ｛ ｝ 〈 〉 ⟨ ⟩ 【 】 〔 〕 ⟦ ⟧ ⁽ ⁾` and similar; the full table is `TYPOGRAPHY` in the code).
  - **Spaces**: NBSP, thin, figure, ideographic and every other Unicode space become a space.
- **Removed:** ZWSP, ZWNJ, ZWJ, word joiner, BOM, soft hyphen, Mongolian vowel separator, combining grapheme joiner, invisible operators (U+2061–2064) and variation selectors.
- **Every other segment:**
  - NFKC (skipped when the segment is already NFKC);
  - case folding as lower, then upper, then lower case in the root locale, so `ß`, `ẞ` and `SS` all become `ss` and `ﬁ` becomes `fi`;
  - the typography table again on each resulting character.
- **Collapsing:**
  - Each whitespace run (newlines included) becomes one space.
  - Leading and trailing whitespace is dropped.
  - A run of dashes and the whitespace around it becomes a single `-` with no spaces, so `a — b`, `a--b` and `a - b` all read `a-b`.
- **Offsets:**
  - Each output character maps to the original segment it came from. Expansions map every output character to the whole source character; a collapsed run maps to the whole run.
  - A span never splits a surrogate pair. A dash's span covers the spaces it absorbed.

## Alternatives considered
- **Whole-string NFKC before mapping:** composition can merge characters across what should be separate offsets. Per-segment NFKC keeps the mapping exact.
- **`String.lowercase()` alone:** leaves `ß` and `ẞ` unequal to `ss`. Lower-upper-lower approximates full Unicode case folding without ICU.
- **Keeping spaces around dashes:** models write `a - b`, `a—b` and `a -- b` interchangeably; collapsing all of them is the only form that matches all three.

## Consequences
- Normalized text is for matching and hashing only; it is never shown to users.
- Any change to the table changes cache hashes, so VER should version its normalizer use.
