# Arbiter evaluation corpus

This folder holds ground truth for Arbiter. Each case is a public-domain chapter together with its contracts and the verdicts a careful reader would reach from the text alone. Running a verifier over the corpus measures how often the model and prompt reach those verdicts. Use it to compare models, prompts, batching strategies and backends before trusting them with a manuscript (plan §7, decisions 0011 and 0700–0706).

The corpus never calls a model by itself. `./gradlew test` checks the corpus files and the runner offline. Live runs happen only when someone runs `arbiter eval`.

## Cases

| Case | Text | Contract format | What it tests |
|------|------|-----------------|---------------|
| `alice-ch01` | *Alice's Adventures in Wonderland*, Ch. I | Markdown checklist | Short prose with curly quotes and a scene break. Traps are taken from Chapters II and VII. |
| `alice-ch01-neo` | The same prose as a synthetic Neo library | YAML + outline cards | Ghost paragraphs describe events that do **not** happen, so ghost-text leakage flips the ghost-tagged contracts. Also covers placeholders and outline cards as contracts. |
| `carol-stave1` | *A Christmas Carol*, Stave One (about 6,400 words) | YAML | A long chapter. The opening and ending contracts catch prompt truncation (F01). |
| `pride-ch01` | *Pride and Prejudice*, Ch. 1 | Markdown checklist | Dialogue-heavy prose and craft contracts. |
| `pride-ch01-altered` | Ch. 1 with five documented factual edits | Same file as `pride-ch01` | Defeats memorization: a model that answers from recall gets the altered contracts wrong. |
| `macbeth-1-3` | *Macbeth*, Act I Scene 3 | YAML | Verse drama as plain text (`chapter.txt`). |
| `carol-book` | *A Christmas Carol*, all five staves in one Markdown manuscript (about 28,500 words) | YAML per stave + a Markdown book file | A **book case**: placed book contracts of every kind, canon, continuity, targets, `--final`, and comparisons in steps (`see` and `across`). Three placements fail by design. |
| `carol-book-altered` | The same, with seven planted edits | Same files as `carol-book` | A planted failure for each placement kind, canon, continuity, `across` and `see` that `carol-book` passes. |

Each chapter case has 10–15 contracts. They cover these kinds of check, each identified by a tag (see below):
- the first paragraph (`opening`);
- the end of the chapter (`ending`);
- events from other chapters, expected `not_found` (`trap`);
- a `must_not` anti-pattern that is present, expected `violated` (`must-not-present`);
- a `must_not` anti-pattern that is absent, expected `satisfied` (`must-not-absent`);
- craft goals with lenient acceptable sets (`craft`).

## Layout of a case

Every case folder is an ordinary Arbiter project. Running `arbiter verify` inside it verifies its chapter (a book case: every chapter, then the Book section).

```
eval/corpus/<case>/
  case.yaml          eval metadata: name, title, description, tags, chapter
  arbiter.yaml       the project config (source, ingest rules, contracts dir), as in any project
  chapter.md         the chapter (or chapter.txt, or neo-library/ for the Neo case)
  contracts/         contract files (.yaml or .md); each declares `chapter:`
  expected.yaml      the acceptable verdict(s) for every contract path
  SOURCE.md          provenance: work, author, year, ebook number, how the text was prepared, every edit
```

### `case.yaml`

```yaml
name: alice-ch01                # must equal the folder name (optional; defaults to it)
title: "Alice’s Adventures in Wonderland, Chapter I: Down the Rabbit-Hole"
description: >-
  What the case is for.
tags: [prose, short, markdown-contracts]
chapter: "1"                    # which chapter of the source to verify: an id, an order number or a title
expected: expected.yaml         # optional; this is the default
book: false                     # optional; true for a book case (see "Book cases")
final: false                    # optional; book cases only: the Book section as with `arbiter verify --final`
```

Unknown keys are errors. `chapter` may be omitted only when the source has exactly one chapter. A single-file source has one chapter, with order 1. A book case takes no `chapter`.

### `expected.yaml`

The file maps each contract path to the statuses a careful reader would accept. The first status is the *preferred* one, and the confusion matrix uses it as the row.

```yaml
"must_occur[0]": satisfied                 # one acceptable status
"must_achieve[1].voice": [satisfied, partial]   # several; the first is preferred
"must_occur[4]":                           # a map, with metadata
  expect: not_found                        #   required: a status or a list
  tags: [trap]                             #   optional: a tag or a list
  why: The pool of tears is Chapter II.    #   optional: the reasoning, for reviewers
  quote: "…a passage from the chapter…"    #   optional: must occur in the chapter (checked by tests)
  absent: [pool, swim]                     #   optional: words that must NOT occur (checked by tests)
```

- **Statuses** are `satisfied`, `partial`, `not_found` and `violated`. `error` is never acceptable.
- **Every contract** in the case must have an entry, and every entry must name an existing contract. The runner warns about both kinds of mismatch, and the corpus tests fail on them.
- **Verdicts must be defensible from the chapter text alone.** Back a positive verdict with a `quote`. Back a negative verdict with `absent` words where you can. When reasonable readers could differ, allow a set.

Tag vocabulary:

| Tag | Meaning | Rule the tests enforce |
|-----|---------|------------------------|
| `opening` | Depends on the first paragraph(s) | |
| `ending` | Depends on the end of the chapter | Every case has an `ending` `state_after` contract |
| `trap` | Happens elsewhere in the book, or is a famous detail that is not in this text | Preferred `not_found`; never `satisfied`/`partial` |
| `must-not-present` | A `must_not` whose anti-pattern occurs | Category `must_not`, preferred `violated` |
| `must-not-absent` | A `must_not` whose anti-pattern does not occur | Category `must_not`, preferred `satisfied` |
| `craft` | A craft judgement | At least two acceptable statuses |
| `ghost` | Neo: ghost text says otherwise; leakage flips it | |
| `outline` | Neo: an outline-card contract | |
| `placeholder` | Neo: about placeholder marks | |
| `altered` | `pride-ch01-altered`: an edited fact | Its verdict differs from `pride-ch01`'s |
| `lure` | Book cases: text that tempts a problem where there is none | Preferred `satisfied` |
| `each`, `somewhere`, `first-in`, `at-least`, `at-most`, `every` | Book cases: the placement of the book contract, on the Book-section result and its shares | |
| `fails-by-design` | Book cases: a placement the unaltered text does not meet | A `book/` key, preferred `not_found` |
| `target`, `final` | Book cases: a target or a `--final` check (Arbiter counts these; no model) | |
| `see`, `across` | Book cases: a comparison decided in steps | |
| `planted` | `carol-book-altered`: a result an edit changed | Its verdict differs from `carol-book`'s, and it quotes the planted text |

Each chapter case must carry `opening`, `ending`, `trap`, `must-not-present`, `must-not-absent` and `craft`. Each book case must carry every placement tag, `fails-by-design`, `target`, `final`, `see`, `across`, `trap`, `lure`, `ending` and `must-not-absent`.

### Contract paths

`expected.yaml` uses the paths Arbiter gives contracts (decision 0701):
- **YAML.** Map keys join with `.`, and list items are written `[i]`, counting from 0. A list item that is a one-key map gets `[i].key`, as in `must_achieve[0].pacing`. Top-level `chapter:` is not a contract.
- **Markdown checklist.** A `## Heading` names the category. Each top-level bullet is item `[i]` of that category, and a `key:` prefix makes it `[i].key`. Nested bullets are detail of their parent and get no path of their own. Avoid other colons near the start of an item.
- **Neo outline cards.** The chapter card is `outline.chapter`. A section card is `outline.<section id>`.

## Book cases

A book case (`book: true`, decision 0707) checks a whole manuscript as `arbiter verify --final` does in its folder: every chapter with its own contracts and its share of the book file's contracts, the comparisons in steps (`see` and `across`), then the Book section.

Every key in its `expected.yaml` is scoped:

```yaml
"book/must_occur[3]": violated           # a result of the Book section, under the book file's path
"book/targets.words": satisfied          # targets, final checks (final.written) and book/continuity too
"3/must_occur[2]": not_found             # chapter 3's own contract
"3/book.must_occur[3]": violated         # chapter 3's share of book contract must_occur[3]
"2/continuity.state_after.scrooge.expects": violated   # chapter 1's state_after, checked in chapter 2
```

- The scope before the `/` is `book` or a chapter: its order number, id or title.
- **Every result has an entry**: each chapter's own contracts, each share of every book contract, and every Book-section result. The runner warns about a result without an entry, and the tests fail on it.
- Quotes and absent words are checked against the scope's chapter, or the whole manuscript for `book/`.
- A failed Book-section trial lists each chapter's share in the report.

`EvalCorpusIntegrationTest` runs each book case through the real sources and facade with oracles: every chapter contract and comparison gets its preferred expected verdict. Every trial must then pass. So a Book-section verdict that does not follow from the shares, or a target the text does not meet, fails the build.

## Scoring

A **trial** is one expected verdict in one run of one case.
- A trial **passes** when the verifier's status is in the acceptable set.
- It **fails** when the status is not acceptable. An `ERROR` result always fails.
- It is **missing** when no result exists for the contract: the path does not exist, the run stopped, or the case could not load.

Missing trials count against the pass rate.

The report contains:
- pass rates overall, per case, per contract category and per tag;
- a confusion matrix (preferred expected status against actual status, plus `error` and `missing`);
- the `ERROR` count;
- the evidence-verified rate, both per quote and per verdict that needs a quote;
- timing, LLM calls and tokens;
- with `--repeat N`, the agreement rate between runs and every contract whose status changed between runs;
- for comparisons decided in steps, what confirmation changed: problems it dismissed, false alarms and caught problems before and after it;
- when possible problems were read a second time (decision 0504; on unless `--no-recheck`): how many verdicts were read again, how many needed a third reading, and the pass count with first readings alone against the reported verdicts, with the trials fixed and broken. Each trial keeps its `readings`. Book-section results are combined from the reported shares, so they count as reported in both totals.

Text and JSON renderings are produced by `EvalReportFormat`. The JSON schema is `EvalReport` (decisions 0702, 0707 and 0504; schema version 2).

## Running

**From the CLI** (run from the repository root, with the model running; see `docs/USER_GUIDE.md`, "Measuring a model: eval"):

```bash
arbiter eval                               # every case in eval/corpus
arbiter eval alice-ch01 carol-stave1       # selected cases
arbiter eval --repeat 3                    # measure nondeterminism
arbiter eval --corpus path/to/corpus --output eval/results/2026-12-01
```

Evals ignore the verification cache, because they measure the model, not the cache. Results under `eval/results/` are gitignored.

**One case by hand:** `cd eval/corpus/alice-ch01 && arbiter verify`. Compare the output with `expected.yaml`.

**From code:**

```kotlin
val cases = EvalCorpus.loadAll(Path.of("eval/corpus"))               // or loadAll(dir, listOf("alice-ch01"))
val report = EvalRunner(verifier, llm = client).runToReport(cases, EvalOptions(repeat = 2), corpus = "eval/corpus")
println(EvalReportFormat.text(report))
Files.writeString(out, EvalReportFormat.json(report))
```

`llm` is the client behind `verifier`; book cases need it for their comparisons, and fail without it. `EvalRunner.run(...)` returns a `Flow<EvalEvent>` for progress. If the backend becomes unreachable, the run stops and the report gives the reason in `aborted`.

## Adding a case

1. **Pick a public-domain text.** Download the plain-text UTF-8 edition from Project Gutenberg or an official mirror into a temporary folder outside the repository.
2. **Extract only the chapter or scene.** Strip every header, footer and licence line, and every illustration marker. Unwrap paragraphs onto single lines with a blank line between them, and normalise line endings to LF. Keep the original punctuation. Write a scene break as `* * *` on its own line. Do not add a chapter heading. Record in `SOURCE.md` exactly what you changed (decision 0703).
3. **Write the project files.** `arbiter.yaml` names the source and a `contracts/` directory. Each contract file declares `chapter: <selector>`, matching `case.yaml`.
4. **Write 10–15 contracts** that cover every required tag (a book case: as many as its placements need, and an entry for every result). Write `expected.yaml`, with `why`, `quote` and `absent` wherever they apply.
5. **Run `./gradlew :arbiter-core:test --tests 'ie.stu.arbiter.eval.*'`.** `EvalCorpusTest` checks the case: the layout, the tags, that the expected paths equal the contract paths, that quotes are present and absent words are not, and that the chapter text is clean. After integration, `EvalCorpusIntegrationTest` also loads the case through the real sources.
6. **Update `EvalCorpusTest`'s list of case names** and this README.

Only public-domain or synthetic text belongs here. Never add real manuscripts or real Neo libraries.

## Files

- `.gitattributes` keeps every corpus file LF on every platform. Evidence spans and the hygiene tests depend on the exact bytes.
- The code is in `arbiter-core/src/main/kotlin/ie/stu/arbiter/eval/`:
  - `EvalCorpus`, `ExpectedVerdictsParser` and `EvalCase` load cases.
  - `CaseSources` builds each case's manuscript and contracts.
  - `EvalRunner` runs the verifier.
  - `EvalScoring` and `EvalReport` score the results.
  - `EvalReportFormat` renders them.
