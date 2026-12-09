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

`init` writes `arbiter.yaml` and one empty contract file per chapter in `contracts/`. Fill those in, then:

```
arbiter doctor      # checks the setup: manuscript, contracts, Ollama, model
arbiter verify      # checks every chapter
arbiter verify 3    # checks chapter 3 (or use its title)
arbiter watch       # checks again each time you save
```

## Writing contracts

A contract file is a checklist in Markdown:

```markdown
---
chapter: 1
---
## Must establish
- Renick's name
- trait: stubborn, but fair to the people who work for him

## Must occur
- [ ] Mara finds the forged letter
- [ ] Renick refuses the harbourmaster's offer

## Must achieve
- hook: the first line earns the second

## Must not
- No unfiltered blocks of world history

## State after
- Renick is at the docks, and knows the letter is forged
```

The same contracts in YAML:

```yaml
chapter: 1
must_establish:
  - "Renick's name"
  - trait: "stubborn, but fair to the people who work for him"
must_occur:
  - "Mara finds the forged letter"
  - "Renick refuses the harbourmaster's offer"
must_achieve:
  - hook: "the first line earns the second"
must_not:
  - "No unfiltered blocks of world history"
state_after:
  renick:
    location: "At the docks"
    knowledge: ["The letter is forged"]
```

`chapter:` names the chapter by number, id or title. Check what Arbiter understood with `arbiter contracts`. The [user guide](docs/USER_GUIDE.md#contracts) has the full rules.

Requirements for the whole book, such as its length or a word you overuse, go in a book file marked `book: true` (`arbiter init` writes a commented-out `contracts/book.md`):

```markdown
---
book: true
---
## Targets
- words: 80,000 to 95,000
- chapter words: at most 6,000
- "suddenly": at most 10
```

Arbiter counts these itself. Going over a maximum fails the run; a minimum not yet reached is shown as progress until `arbiter verify --final`. See [The whole book](docs/USER_GUIDE.md#the-whole-book).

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

- [User guide](docs/USER_GUIDE.md): every setup, both contract formats, cleaning rules for notes in your prose, watch mode, backends, evaluation and troubleshooting.
- [Decision records](docs/decisions/README.md): why Arbiter works the way it does.
- [Evaluation corpus](eval/README.md): public-domain chapters with known answers, for measuring how well a model does.

Developers: see [CLAUDE.md](CLAUDE.md) for the architecture and build.
