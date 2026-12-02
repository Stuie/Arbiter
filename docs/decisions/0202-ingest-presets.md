# 0202. Ingest presets

- Status: Proposed
- Date: 2026-12-01
- Workstream: ING

## Context
Plan §4 ING lists what each preset must remove; the exact rules, and what is structural (always done by a reader) versus configurable, needed choosing.

## Decision
- **Structural, whatever the preset:**
  - The Neo reader removes ghosts and turns placeholders and footnotes into notes.
  - The Word reader reads insertions as text, and comments, footnotes and endnotes as notes.
  - The text reader normalizes line endings, strips a BOM and recognises scene-break lines (`***`, `* * *`, `---`, `___`, `#`, `⁂`, `§`, `*`, `~~~`, bullets).
- **`neo`** (`IngestPresets.NEO`): `drop-elements` for `p.ghost, .ghost`, `span.ph-mark, .ph-mark`, `span.fn, .fn` and `.darling-anchor`. These are a backstop that repeats the reader's work.
- **`markdown`** (`IngestPresets.MARKDOWN`). The text reader also strips YAML front matter, reads ATX headings (outside code fences) as headings and strips `>` quote markers. Then, in order:
  - `drop-between` `<!--` … `-->`, then `%%` … `%%` (Obsidian comments), both across paragraphs;
  - `[//]: #` comment lines out;
  - footnote definitions (`[^x]: …`) dropped;
  - images out;
  - footnote references out;
  - links reduced to their text;
  - inline code reduced to its text;
  - `**`/`__` and `*`/`_` emphasis markers removed. Underscores inside words stay, so `snake_case` is kept. `a*b*c` follows CommonMark and loses the stars;
  - backslash escapes resolved, and a trailing `\` hard break removed.
- **`plain`** and **`none`**: no rules. Text keeps leading indentation and all markup. (`none` differs from `plain` only in that it never resolves by extension.)
- **`docx`**: `drop-elements` for `del` (tracked deletions) and `span.hidden` (hidden text).
- **`auto`** resolves per source as `IngestPreset.resolveFor` says (Phase 1). For a single text file or a folder draft, `.txt` means `plain` and anything else means `markdown`.

## Alternatives considered
- **A full Markdown parser** (for example CommonMark-java): a new dependency for what manuscripts actually use. Regex rules are visible, ordered and overridable with the same rule types users have.
- **Making ghost removal a preset-only rule:** see decision 0200.

## Consequences
- Rare Markdown constructs (reference-style links, setext headings, HTML blocks other than comments) pass through as text. Users can add `replace` rules.
- Emphasis rules are heuristics and may misread unbalanced asterisks in prose.
