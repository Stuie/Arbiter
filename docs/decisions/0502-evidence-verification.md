# 0502. Evidence verification and confidence downgrade

- Status: Proposed
- Date: 2026-12-01
- Workstream: VER

## Context
Plan §4 VER item 3 (F20): every quote is located with the injected `QuoteLocator`, and a verdict with no verified quote is downgraded. The open questions were where section-scoped quotes may come from, which verdicts are exempt, and how much clean-up to apply to quotes before locating them.

## Decision
- `EvidenceVerifier(locator)` locates each quote within the contract's **scoped text**: the whole chapter, or the section's slice for section-scoped contracts. The span is mapped back to chapter coordinates. A quote from outside the contract's section does not count as verified.
- The quote is stored exactly as the model wrote it. Before giving up, two shrinking variants are tried: without wrapping quotation marks, and without leading or trailing ellipses, and only if at least 8 characters remain. Each variant is a substring of the quote, so this can only narrow a match, never invent one. Real tolerance (typography, interior elision, fuzzy matching) is ING's `TolerantQuoteLocator`, and the verifier codes against the `QuoteLocator` interface.
- **Downgrade:**
  - A SATISFIED, PARTIAL or VIOLATED verdict with no verified quote keeps its status, gets confidence LOW, and has a note appended after the model's own note. The note reads "Arbiter: none of the quoted evidence was found in the text (or section 'id'), so confidence was lowered to low." If the model gave no quote, it says so instead.
  - One verified quote among several is enough; unverified quotes stay visible as unverified evidence.
- **Exempt:** NOT_FOUND (nothing to quote), a MUST_NOT SATISFIED (the forbidden thing is absent) and ERROR. A MUST_NOT VIOLATED or PARTIAL must be quoted like any other finding.

## Alternatives considered
- Turning an unsupported SATISFIED into NOT_FOUND or ERROR: overrules the model on a locator miss. Typography or elision can defeat even a good locator, and the author decides anyway.
- Accepting a quote from anywhere in the chapter for a section contract: lets evidence from the wrong scene support a section's outline card.

## Consequences
Reports show which verdicts rest on evidence that is really in the text, with spans a GUI can highlight. The cache only reuses verdicts across edits if their quotes were verified (decision 0503). Locator quality directly affects how many verdicts are downgraded, so ING's locator matters.
