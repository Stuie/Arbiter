# 0302. Markdown checklist contract format

- Status: Proposed
- Date: 2026-12-01
- Workstream: CON

## Context
Plan §4 CON item 2 (finding F25) sketches a Markdown checklist format. It leaves open how items map to paths, what nested bullets mean, and how strict to be about other Markdown. The acceptance test is that equivalent `.md` and `.yaml` files give equal contracts.

## Decision
- **Items mirror YAML lists.** Each top-level list item (`-`, `*`, `+`, `1.` or `1)`) under a category heading is one contract at `<category>[index]`, exactly like an item of a YAML list.
  - A leading `key:` (one word, at most 40 characters, optionally in emphasis such as `**hook**:`, with the colon followed by a space or ending the item) is the Markdown form of a YAML list-of-maps item: `- trait: stubborn` is `must_establish[1].trait` with description `stubborn`.
  - Multi-word prefixes stay in the description (`Mara says: leave now`), so prose with a colon is not split by accident.
- **Headings:**
  - A heading that names a category (case- and punctuation-insensitive, any level) starts that category. A repeated category heading continues the same list.
  - Deeper headings inside a category are map keys: `## Must establish` / `### Protagonist` gives `must_establish.protagonist[0]`. Nested levels stack.
  - Headings named `chapter`, `title`, `meta` or `notes` start an ignored section, silently.
  - Any other heading is skipped with a WARNING and a did-you-mean, and so are its items.
  - The first heading of the file may be a document title (`# Chapter 3: The Storm`) unless it looks like a misspelt category.
- **Nested bullets are details of their parent.** The description becomes `parent: detail; detail`. A trailing `:` on the parent is not doubled, and with no parent text the description is just the details. Deeper levels are flattened in order. Continuation lines join their item with a space.
- **Checkboxes** `[ ]`, `[x]` and `[X]` are stripped. The checked state means nothing to Arbiter.
- **Other content:**
  - Text that is not a list item inside a category gets a WARNING, once per paragraph.
  - List items outside any category get a WARNING, once per section.
  - Text before the first category, HTML comments, fenced code blocks and thematic breaks are ignored silently.
  - Empty items keep their index and get a WARNING, as in YAML.
- **Front matter** is optional YAML between `---` lines:
  - `chapter:` is the declaration.
  - Reserved keys are ignored.
  - Other keys (tags, aliases and the like used by other tools) are ignored, except that a near-miss of a reserved key (`chaptre:`) gets a WARNING.
  - Malformed front matter makes the file unusable (ERROR).
  - Unclosed front matter gets a WARNING, and the file is then read as plain Markdown.
- `ContractOrigin.line` is the line of the item's bullet.

## Alternatives considered
- Nested bullets as separate contracts (`must_occur[0][0]`): authors use sub-bullets to explain a beat, not to add beats. Separate contracts would also make the formats diverge from typical YAML.
- Multi-word `key:` prefixes (`emotional state: calm`): too many prose items have a short lead-in and a colon.
- A full CommonMark parser dependency: the subset needed is small, and the build files are frozen.

## Consequences
The format is forgiving and loud: nothing is silently dropped except comments, code and preamble text. YAML maps of scalars (`location: …` directly under a key) have no Markdown twin. Their Markdown equivalent is a keyed list item, which carries an index.
