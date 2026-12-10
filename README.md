# Arbiter

Arbiter checks whether your chapters do what you planned them to do.

For each chapter you write down its *contracts*: what the reader must learn, what must happen, what the prose must achieve, what it must avoid, and where things stand at the end. Arbiter reads the chapter, asks a language model about each contract, and tells you which are satisfied, partly met, missing or broken. For each verdict it quotes the passage it relied on.

Arbiter is an assistant, not a judge. Every verdict comes with a confidence level and the quoted evidence. Arbiter checks each quote against your text and tells you when one cannot be found. The decisions stay yours.

It works with:
- **Neo** libraries. Arbiter reads them and never changes them. Outline cards can become contracts.
- A **folder of chapter folders** (`chapters/01/draft.md`, ...).
- One **Markdown or text file** per chapter, or one manuscript split at its headings.
- A **Word `.docx`** manuscript, read with tracked changes accepted and comments left out.

## Privacy

- With the default setup, everything runs on your own computer. The model runs in [Ollama](https://ollama.com), and nothing is sent anywhere else.
- Arbiter never writes to your manuscript or to a Neo library. It writes only to the project folder you choose: `arbiter.yaml`, your contract files, and a results cache in `.arbiter/cache/`. The cache holds the verdicts and the quotes from your text.
- If you choose a cloud model (Anthropic, OpenAI or another OpenAI-compatible service), the text of each chapter you check, and its contracts, are sent to that service. API keys are read only from environment variables and are never written to any file.

## What you need

- **Java 21** or newer, to build Arbiter.
- **Ollama**, with the `gpt-oss:20b` model: install Ollama, then run `ollama pull gpt-oss:20b` once. The model is a download of about 14 GB and runs best with 16 GB or more of graphics or unified memory. A cloud model works instead; see [Backends](docs/USER_GUIDE.md#backends).
- **Arbiter itself:** build it once from this folder:

  ```
  ./gradlew build
  ```

  This produces `app/build/libs/arbiter.jar`. Run it with `java -jar app/build/libs/arbiter.jar <command>`. To install it as a plain `arbiter` command, as written below, build a bundle with its own Java (`./gradlew :app:bundle`): the [user guide](docs/USER_GUIDE.md#a-shorter-command) shows how.

## Quick start

Make a folder for the project: your contracts and Arbiter's settings live there. Then run `arbiter init` inside it, pointing at your manuscript.

**Neo:**

```
mkdir my-novel-arbiter
cd my-novel-arbiter
arbiter init --neo "/path/to/NEO Library" --book "My Novel"
```

Give the path of your Neo library folder (usually `NEO Library` in your Documents folder). Keep the project folder outside the library; Arbiter refuses to write inside it. Your outline cards become contracts automatically. Placeholders are left out of the text Arbiter checks, and the report reminds you how many remain.

**A folder of chapter folders** (`chapters/01/draft.md`, `chapters/02/draft.md`, ...):

```
cd my-novel
arbiter init --folder chapters
```

**One manuscript file**, Markdown, text or Word, split at its chapter headings:

```
cd my-novel
arbiter init --file manuscript.md        # or manuscript.docx
```

**One chapter**, with no setup at all: put `draft.md` and `contracts.yaml` (or `contracts.md`) in a folder and run `arbiter verify` there.

`init` writes `arbiter.yaml` and one empty contract file per chapter in `contracts/`. Fill those in ([Writing contracts](#writing-contracts) shows how), then:

```
arbiter doctor      # checks the setup: manuscript, contracts, Ollama, model
arbiter verify      # checks every chapter
arbiter verify 3    # checks chapter 3 (or use its title)
arbiter watch       # checks again each time you save
```

## Writing contracts

A contract is one thing a chapter must do, written as one item in a list. Arbiter asks the model about each item separately, and the model must quote the passage its verdict rests on. So the contracts that work best name something a reader could point to on the page.

Contract files live in a `contracts/` folder beside `arbiter.yaml`: one file per chapter, in Markdown or YAML, plus an optional book file for the whole book. `arbiter init` writes an empty file for each chapter. With a folder of chapter folders, a `contracts.md` inside a chapter's folder works too.

The examples below follow one book: Ilse Varga, a ferry-keeper's daughter, finds forged shipping manifests at the salt works where Captain Orrin works.

### The five kinds of contract

| Category | Heading (Markdown) / key (YAML) | It asks | Example |
|---|---|---|---|
| Must establish | `## Must establish` / `must_establish` | What must the reader come away knowing? | Ilse is the ferry-keeper's daughter |
| Must occur | `## Must occur` / `must_occur` | What must happen? | Ilse finds the shipping manifest hidden in the salt store |
| Must achieve | `## Must achieve` / `must_achieve` | What should the writing achieve? | hook: the first line puts Ilse somewhere she should not be |
| Must not | `## Must not` / `must_not` | What would be a mistake here? It passes when the thing is absent. | Ilse learns who forged the manifest |
| State after | `## State after` / `state_after` | Where do things stand at the end? | location: on the ferry, crossing back to the south shore |

Two more go in the book file: **canon**, facts that never change (a chapter fails only if it contradicts one), and **across**, requirements about several chapters together. Neo outline cards become **outline** contracts by themselves.

### A chapter file

`contracts/02-salt-works.md`:

```markdown
---
chapter: salt-works
---
# 2. Salt Works

## Must establish
### Ilse
- name: Ilse Varga, the ferry-keeper's daughter
- trait: proud, and slow to ask anyone for help
### World
- The salt works is the only employer left on the north shore

## Must occur
- [ ] Ilse finds the shipping manifest hidden in the salt store
- [ ] Orrin catches her with the manifest and lets her go
- The storm reaches the shore:
  - the salt pans flood
  - the lamps go out
- Ilse mentions her brother's debt, as she did on the ferry (see 1)

## Must achieve
- hook: the first line puts Ilse somewhere she should not be
- pov: we stay with Ilse, and never learn what Orrin is thinking

## Must not
- Exposition dump about the history of the salt trade
- Ilse explains her plan to another character

## State after
### Ilse
- location: on the ferry, crossing back to the south shore
- knowledge: the manifest lists more salt than the works can produce
- mood: frightened, and hiding it
```

- The front matter names the chapter by its id (as `arbiter chapters` lists it), number or title. An id stays the same when chapters move.
- A heading that names a category starts it; any heading level works. The first `#` heading is a title for you, and Arbiter ignores it.
- Each top-level bullet is one contract. Checkboxes are fine and ignored: a ticked item is still checked.
- A heading inside a category (`### Ilse`) groups the items under it, and a single word and a colon at the start of an item (`trait:`) names it. Both are for you; they also give each contract a readable path in the report, such as `must_establish.ilse[1].trait`.
- Nested bullets are details of the item above: the storm item is one contract, "The storm reaches the shore: the salt pans flood; the lamps go out".
- `(see 1)` at the end of an item makes Arbiter read chapter 1 first and compare. Use it when a requirement depends on another chapter.

The same contracts in YAML, `contracts/02-salt-works.yaml`:

```yaml
chapter: salt-works

must_establish:
  ilse:
    - name: "Ilse Varga, the ferry-keeper's daughter"
    - trait: "proud, and slow to ask anyone for help"
  world:
    - "The salt works is the only employer left on the north shore"

must_occur:
  - "Ilse finds the shipping manifest hidden in the salt store"
  - "Orrin catches her with the manifest and lets her go"
  - "The storm reaches the shore: the salt pans flood; the lamps go out"
  - text: "Ilse mentions her brother's debt, as she did on the ferry"
    see: 1

must_achieve:
  - hook: "the first line puts Ilse somewhere she should not be"
  - pov: "we stay with Ilse, and never learn what Orrin is thinking"

must_not:
  - "Exposition dump about the history of the salt trade"
  - "Ilse explains her plan to another character"

state_after:
  ilse:
    - location: "on the ferry, crossing back to the south shore"
    - knowledge: "the manifest lists more salt than the works can produce"
    - mood: "frightened, and hiding it"
```

Every text at the end of a branch is one contract. Put a text in double quotes when it contains `: ` or ` #`, or starts with a quote, a bracket or another symbol; double quotes are always safe. Both formats give exactly the same contracts, so use whichever you prefer.

### What makes a contract check well

1. **One requirement per item.** "Ilse finds the manifest, confronts Orrin and leaves the island" is three contracts. Written as one, a chapter that does two of them is PARTIAL, and you cannot tell which one is missing.
2. **Concrete and observable.** Not "Ilse and Orrin's relationship develops" but "Ilse admits to Orrin that she has read the manifest". Ask yourself what would be on the page if the chapter did it.
3. **Checkable from this chapter alone.** The model reads one chapter at a time. "Ilse reacts to what happened in chapter 2" cannot be checked; "Ilse refuses to speak to Orrin after the salt works (see 2)" can.
4. **Say what, not how much.** "Lots of tension" varies from one reading to the next. "Ilse hides the manifest when Orrin walks in, and he almost sees it" does not.
5. **A must not names the mistake, not the fix.** "Keep the pace up" is a goal, and would be checked the wrong way round; write "A page or more of backstory that stops the scene". Arbiter warns when a must not reads like a goal.
6. **Between 3 and 60 words.** "Tension" leaves the model guessing; a paragraph usually holds several requirements.

Must achieve is the hardest category for a model, so be as specific as you can: "we stay with Ilse, and never learn what Orrin is thinking" checks well; "good pacing" and "show, don't tell" do not.

### From notes to contracts

Most contracts start as notes. Here are an author's notes for chapter 9, "Low Water":

> Ilse's first day at the harbour office. She should come across as capable but out of her depth - nobody explains anything. She finds a second forged manifest in the outgoing post and pockets it. Orrin sees her do it and covers for her with the clerk, which he'd never admit. No backstory about Ilse's mother yet - save it for ch 12. End: Ilse back home, the manifest hidden in the stove, knows it's forged too.

The contracts made from them, `contracts/09-low-water.md`:

```markdown
---
chapter: low-water
---
# 9. Low Water

## Must establish
- Ilse is new at the harbour office, and no one explains the work to her

## Must occur
- Ilse works out how to sort the outgoing post without being shown
- Ilse finds a second forged manifest in the outgoing post and pockets it
- Orrin sees Ilse take the manifest, and covers for her with the clerk

## Must achieve
- pov: we stay with Ilse, and never learn why Orrin covers for her

## Must not
- Backstory about Ilse's mother

## State after
### Ilse
- location: at home, with the manifest hidden in the stove
- knowledge: Ilse knows the second manifest is forged too
```

"Capable but out of her depth" became two things a reader can see. "Save it for ch 12" became a must not with no chapter number: this chapter cannot see chapter 12, and does not need to. The ending became state after, so the next chapter can be checked against it. Nothing was added that the notes did not say.

### The whole book: a book file on top

Chapter files say what each chapter must do. A book file, marked `book: true`, adds requirements on the whole book, checked on top of the chapter contracts:

- **Targets**: the length in words and chapters, words per chapter, and words or phrases you overuse. Arbiter counts these itself, without the model.
- **Groups**: names for runs of chapters, such as acts.
- **Placed contracts**: things that must happen somewhere in a stretch of the book, first in a particular chapter, in several chapters, or regularly.
- **Canon**: facts that hold throughout.
- **Continuity**: each chapter's state after becomes a fact the next chapter must not contradict.
- **Across chapters**: things that must agree, or change, from chapter to chapter.

`contracts/book.md`:

```markdown
---
book: true
---
# The whole book

## Targets
- words: 80,000 to 95,000
- chapters: 20 to 24
- chapter words: at most 6,000
- "suddenly": at most 10

## Groups
- act 1: 1 to 8
- act 2: 9 to 18
- act 3: 19..

## Must occur
### In 2 and 4
- Ilse mentions her brother's debt
### Somewhere in act 2
- Ilse learns who forged the manifest
### First in "The Reckoning"
- Orrin is named as the forger
### In at least 3 chapters
- The ferry crosses the strait with Ilse on board
### Every 4 chapters in act 2
- The storm season is felt: wind, floods or a cancelled crossing

## Must not
- A character uses a mobile phone, a car or electric light
### Before "The Reckoning"
- Ilse tells anyone that she suspects Orrin

## Canon
- Ilse's eyes are grey
- The ferry crosses only at high tide

## Continuity
- state_after

## Across chapters
- Captain Orrin's limp is in his left leg wherever it is described
- Ilse goes from refusing help to asking for it
### In 4 to 24
- Ilse keeps the promise she made to her brother (see 3)
```

A heading inside a category says where its items apply; with no heading, they apply to every chapter.

| Heading | Chapters asked | Passes when |
|---|---|---|
| none, or `### Everywhere` | every chapter | every chapter passes |
| `### In 2 and 4`, `### Before "The Reckoning"`, `### After 18` | those chapters | each of them passes |
| `### Somewhere in act 2` | act 2 | at least one of them does it; the report says which |
| `### First in "The Reckoning"` | that chapter and every chapter before it | it happens there, and not before |
| `### In at least 3 chapters` | every chapter | at least 3 of them do it |
| `### In at most 1 chapter` | every chapter | it happens, in no more than 1 |
| `### Every 4 chapters in act 2` | act 2 | no 4 chapters in a row go without it |

Name chapters by number (their position in reading order), title or id; as lists (`2 and 4`), ranges (`10 to 14`, `19..`) or groups (`act 2`). Numbers move when you insert a chapter; titles and ids do not.

Most book contracts need no extra pass over the manuscript: each is asked along with the chapter contracts of the chapters it applies to, and Arbiter combines the answers. Across-chapter items are compared in extra steps. The **Book** section of the report, after the chapters, shows progress toward the targets and a result for each book contract. A minimum target not yet reached is shown as progress until `arbiter verify --final`, which also counts chapters with no text yet as failures.

When to use which: a chapter contract when you know which chapter it belongs to; a book contract when it must happen somewhere and you have not decided where, when it is a reveal that must not come early, when it is true throughout, or when it is a count. `arbiter help book` has the same file in YAML, and every rule.

### Check the files before you run

```
arbiter contracts       # what Arbiter read, chapter by chapter, and any problems
arbiter -v contracts    # adds advice: very short contracts, a reference to another chapter, ...
```

`arbiter contracts` never calls the model and takes a moment. A file is clean when it shows no errors and no warnings; every warning means something was ignored, such as a misspelt heading ("Unknown heading 'Must occurs' ignored; did you mean 'must_occur'?") or text that is not a list item. Exit status 2 means a contract file has errors, and the chapters it belongs to will not be checked.

### After a run

| What you see | What to try |
|---|---|
| NOT FOUND, but the passage is there | Run `arbiter show N` to see exactly the text the model read, then make the contract more concrete, closer to the passage. |
| PARTIAL | Often two requirements in one item, one of them met: split it. |
| VIOLATED on a must not you think is fine | Read the quotes: they show what the model took for the problem. Narrow the wording. |
| A quote marked *(not found in the text)* | The model paraphrased or invented it: treat that verdict with suspicion. |
| A verdict that changes from run to run | The contract is borderline or vague: sharpen it. |

Change the contract when it does not say what you meant. Change the chapter when it does not do what you meant.

### Help in the terminal, and from an AI assistant

Everything here, and more, is built into Arbiter:

```
arbiter help              # the list of topics
arbiter help contracts    # chapter files: every rule, in Markdown and YAML
arbiter help book         # book files
arbiter help writing      # writing contracts that check well
```

An AI assistant that can run commands on your computer, such as Claude Code, can help you turn your notes into contract files. Ask it to start with `arbiter help agents`: that topic tells it how to find your chapters, what to ask you, how to write the files and how to check them with `arbiter contracts`, and not to run the model without your agreement. For example:

> Run `arbiter help agents`, then help me write contracts for chapters 1 to 3 from my outline in `outline.md`.

The [user guide](docs/USER_GUIDE.md#contracts) has the complete rules.

## Reading the report

```
1. Down the Rabbit-Hole   10 passed, 5 failed
  ! 2 placeholders left in this chapter; the text they stand for is not checked
  VIOLATED   No tears from Alice; she stays composed throughout
             Alice sits down and cries when she cannot reach the key.
             "the poor little thing sat down and cried."
  NOT FOUND  Alice swims in a pool of tears with a Mouse
             The chapter ends before any pool of tears.
  PASS       Alice follows the White Rabbit down a large rabbit-hole under the hedge
  ...

4. The Lost Pages   2 skipped, not written yet
  SKIPPED    Alice finds the garden door

No contracts yet: 2. The Pool of Tears, 3. Interlude

Total: 10 passed, 5 failed, 2 skipped (17 contracts in 2 chapters)
```

| Label | Colour | Meaning |
|---|---|---|
| `PASS` | green | The chapter does it (for *must not*: the problem is absent). |
| `PARTIAL` | red | Partly, or only implied. |
| `NOT FOUND` | red | The model found nothing in the chapter that does it. |
| `VIOLATED` | red | The chapter contradicts it (for *must not*: the problem is there). |
| `ERROR` | magenta | The model's answer for this contract could not be used. Run again. |
| `SKIPPED` | yellow | The chapter has no text yet, so its contracts were not checked. Skipped contracts never fail a run. |

Problems come first, each with the model's note and the quotes it gave. `(not found in the text)` after a quote means Arbiter could not find it in your chapter, so treat that verdict with suspicion. Passing contracts get one line each. Add `--verbose` (`arbiter -v verify`) to see their evidence too, with each contract's path and file and which results came from the cache.

Colours are used when the output is a terminal that can show them. `--color never` (or the `NO_COLOR` environment variable) turns them off; `--color always` keeps them when the output goes to a file or a pager.

`arbiter verify --format json` prints the same report as JSON for other tools. The exit status is 0 when everything passes, 1 when a contract has a problem, 2 for a setup problem, and 3 when the model cannot be reached.

## Backends

Arbiter uses Ollama on your computer unless `arbiter.yaml` says otherwise:

```yaml
llm:
  backend: anthropic          # or: ollama, openai-compatible
  model: claude-opus-5-5      # optional for anthropic; required for openai-compatible
```

Set the key in an environment variable (`ANTHROPIC_API_KEY` or `OPENAI_API_KEY`) before running Arbiter. See [Backends](docs/USER_GUIDE.md#backends) for LM Studio, llama.cpp, vLLM and other servers.

## More

- `arbiter help`: guides in the terminal, also in the bundles: contract files, book files, writing contracts, manuscripts, cleaning rules, settings, the report, and a guide for AI assistants (`arbiter help agents`). `arbiter COMMAND --help` lists a command's options.
- [User guide](docs/USER_GUIDE.md): every setup, both contract formats, cleaning rules for notes in your prose, watch mode, backends, evaluation and troubleshooting.
- [Integrating](docs/INTEGRATING.md): for developers connecting another book format or tool to Arbiter: exporting, driving Arbiter through its JSON output or its library, and writing a new manuscript source.
- [Decision records](docs/decisions/README.md): why Arbiter works the way it does.
- [Evaluation corpus](eval/README.md): public-domain chapters with known answers, for measuring how well a model does.

Developers: see [CLAUDE.md](CLAUDE.md) for the architecture and build.
