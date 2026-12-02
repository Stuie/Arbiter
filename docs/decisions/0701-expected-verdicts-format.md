# 0701. expected.yaml format, tag vocabulary and contract-path assumptions

- Status: Proposed
- Date: 2026-12-01
- Workstream: EVL

## Context
Plan §7 gives only `"<contract path>": status | [acceptable, statuses]`. Reviewers also need to know why a verdict is expected, and the corpus needs machine checks that each verdict is supported by the text. The paths depend on CON's path scheme for Markdown checklists, and that scheme is not on this branch yet.

## Decision
- **Entry forms.** An entry is a status, a list of statuses, or a map with these keys:
  - `expect` (required): the acceptable statuses;
  - `tags`, `why`, `quote`, `absent` (optional).
- **Statuses.** The first status in `expect` is the preferred one (it is the confusion-matrix row). Allowed values are `satisfied`, `partial`, `not_found` and `violated`. Names are case-insensitive, and `-` or a space may stand for `_`. `error` is never acceptable.
- **Parse errors.** `ExpectedVerdictsParser` reports each of these as a `ConfigException` naming the file and line: unknown keys, unknown statuses, an empty list, a repeated status, a duplicated path, and a missing `expect`.
- **Text checks.** `EvalCorpusTest` checks every `quote` against the chapter text (whitespace-normalised) and every `absent` word against it (case-insensitive, not present). For the Neo case the text excludes ghosts and placeholder marks.
- **Tag vocabulary.** The tags are `opening`, `ending`, `trap`, `must-not-present`, `must-not-absent`, `craft`, `ghost`, `outline`, `placeholder` and `altered`. The tests enforce these rules:
  - every case has `opening`, `ending`, `trap`, `must-not-present`, `must-not-absent` and `craft`;
  - every case has an `ending` contract in `state_after`;
  - a `trap` prefers `not_found` and never accepts `satisfied` or `partial`;
  - `must-not-present` is a `must_not` contract that prefers `violated`;
  - `must-not-absent` is a `must_not` contract that prefers `satisfied`;
  - `craft` accepts at least two statuses;
  - no entry accepts all four statuses.
- **Contract paths assumed:**
  - **YAML:** keys join with `.`, and list items are written `[i]`, counted from 0. A one-key map item in a list becomes `[i].key` (the F06 fix). The reserved keys `chapter`, `title`, `meta` and `notes` are not contracts.
  - **Markdown checklist:** the `## Heading` gives the category. Each top-level bullet is `category[i]`, counted from 0 as in the YAML equivalent. A `key:` prefix makes it `category[i].key`. Checkboxes are stripped. Nested bullets add detail to their parent and get no path of their own.
  - **Outline cards:** `outline.chapter` and `outline.<sectionId>`. Blank notes are skipped.
- **Pinned in the tests.** The test-side `SpecContractReader` implements exactly these assumptions. `EvalCorpusTest` asserts that every case's expected paths equal its contract paths.

## Alternatives considered
- **Plain `path: status` only.** This leaves no place to record reasoning, and nothing in the file can be checked automatically.
- **1-based indices for Markdown bullets.** These would not match the YAML paths for equivalent content. CON's acceptance requires `.md` and `.yaml` files to produce equivalent sets.

## Consequences
- If CON numbers Markdown bullets differently, `EvalCorpusIntegrationTest` will fail after integration. The runner will also report every mismatched path in `unmatched` and `unscored` warnings.
- In that case the fix is to rename the keys in `alice-ch01`, `pride-ch01` and `pride-ch01-altered` `expected.yaml`. The verdicts stay the same.
