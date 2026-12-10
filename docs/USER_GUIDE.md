# Arbiter user guide

This guide covers everything Arbiter can do. The [README](../README.md) is the short version, with a step-by-step guide to [writing contracts](../README.md#writing-contracts). The same help is built into Arbiter: `arbiter help` lists the topics (see [Help in the terminal](#help-in-the-terminal)). Developers connecting another book format or tool: see [Integrating](INTEGRATING.md).

- [Getting started](#getting-started): what you need, the first run, help in the terminal
- [Setting up a project](#setting-up-a-project): Neo, a folder of chapters, one file, a split manuscript, Word, no setup
- [Contracts](#contracts): categories, the Markdown checklist, YAML, comparing with another chapter (`see`), outline cards
- [The whole book](#the-whole-book): book files, word and chapter targets, groups, placements, canon, continuity, comparisons across chapters, `--final`
- [Cleaning the text: ingest rules](#cleaning-the-text-ingest-rules)
- [Checking chapters](#checking-chapters): `verify`, statuses, evidence, the cache, exit codes, JSON
- [Watching while you write](#watching-while-you-write)
- [Backends](#backends): Ollama, OpenAI-compatible servers, Anthropic
- [arbiter.yaml reference](#arbiteryaml-reference)
- [Measuring a model: eval](#measuring-a-model-eval)
- [Troubleshooting](#troubleshooting)
- [Command reference](#command-reference)

---

## Getting started

### What you need

1. **Java 21 or newer**, to build Arbiter. Check with `java -version`. A [bundle](#a-shorter-command) runs without it.
2. **A model.** By default Arbiter uses `gpt-oss:20b` running in [Ollama](https://ollama.com) on your own computer:
   - install Ollama and start it (the desktop app starts it for you; otherwise run `ollama serve`);
   - download the model once with `ollama pull gpt-oss:20b`.

   The download is about 14 GB, and the model runs best with 16 GB or more of graphics or unified memory. A smaller machine can use a cloud model instead; see [Backends](#backends).
3. **Arbiter.** From the Arbiter folder, run `./gradlew build` (on Windows: `gradlew.bat build`). The program is `app/build/libs/arbiter.jar`.

### A shorter command

The guide writes `arbiter <command>`. Without a shortcut that is `java -jar /path/to/arbiter.jar <command>`. There are two ways to make `arbiter` work.

#### Install a bundle

A bundle is Arbiter with its own Java, so it runs on a computer without Java installed. Build the one for your computer from the Arbiter folder:

```
./gradlew :app:bundle          # on Windows: gradlew.bat :app:bundle
```

The first build downloads about 80 MB of Java files. The bundle is in `app/build/bundles/`, named for its version and platform: `arbiter-0.2.0-windows-x64.zip`, `arbiter-0.2.0-macos-arm64.tar.gz` (Apple silicon), `arbiter-0.2.0-macos-x64.tar.gz` (Intel), `arbiter-0.2.0-linux-x64.tar.gz` and so on.

- **Windows:** open the `.zip` and copy the folder inside it to `%LOCALAPPDATA%\Programs`, renamed `arbiter`. Then put that folder on your PATH. In PowerShell:

  ```powershell
  $dir = "$env:LOCALAPPDATA\Programs\arbiter"
  [Environment]::SetEnvironmentVariable("Path", [Environment]::GetEnvironmentVariable("Path", "User") + ";$dir", "User")
  ```

  Open a new terminal and run `arbiter --version`.
- **macOS and Linux:** unpack the bundle into `~/.local/opt/arbiter` and link its launcher into `~/.local/bin`. Use your platform's file name in place of `macos-arm64`:

  ```bash
  mkdir -p ~/.local/opt ~/.local/bin
  tar -xzf app/build/bundles/arbiter-0.2.0-macos-arm64.tar.gz -C ~/.local/opt
  rm -rf ~/.local/opt/arbiter && mv ~/.local/opt/arbiter-0.2.0-macos-arm64 ~/.local/opt/arbiter
  ln -sf ~/.local/opt/arbiter/bin/arbiter ~/.local/bin/arbiter
  ```

  Most Linux systems already have `~/.local/bin` on the PATH. On macOS, add it once with `echo 'export PATH="$HOME/.local/bin:$PATH"' >> ~/.zshrc`, then open a new terminal and run `arbiter --version`.

To update Arbiter, build the new bundle and replace the `arbiter` folder with it in the same way.

#### Or use Java you have installed

- **macOS and Linux** (bash or zsh): add this line to `~/.bashrc` or `~/.zshrc`, then open a new terminal:

  ```bash
  alias arbiter='java -jar /path/to/Arbiter/app/build/libs/arbiter.jar'
  ```

- **Windows PowerShell:** run `notepad $PROFILE`, add this line, save, then open a new PowerShell window:

  ```powershell
  function arbiter { java -jar C:\path\to\Arbiter\app\build\libs\arbiter.jar @args }
  ```

### The first run

```
cd my-novel-arbiter
arbiter init --neo "/path/to/NEO Library"     # or --folder, or --file; see below
arbiter doctor                                 # check everything is in place
arbiter verify                                 # check every chapter
```

`arbiter doctor` checks the project file, the manuscript, the contract files, the model backend, the model, the context window and the cache. It never sends your text to the model. It shows what is wrong and how to fix it:

```
OK       Config          ...\pride-ch01\arbiter.yaml
OK       Source          file: ...\pride-ch01\chapter.md
OK       Chapters        1 chapter, 849 words
OK       Contracts       14 contracts for 1 chapter; 0 errors, 0 warnings
OK       Backend         ollama gpt-oss:20b at http://127.0.0.1:11434
OK       Model           Model 'gpt-oss:20b' is available and supports reasoning effort.
OK       Context window  131,072 tokens (sized per request up to the model maximum); ...
OK       Cache           ...\pride-ch01\.arbiter\cache (created on the first save)

Ready: no problems found.
```

### Help in the terminal

Arbiter carries its own guides, so they are there in a bundle without this folder:

```
arbiter help              # the list of topics
arbiter help contracts    # chapter contract files: categories, Markdown and YAML
arbiter help book         # book files: targets, groups, placements, canon, continuity
arbiter help writing      # how to write contracts that check well, with examples
arbiter help agents       # for AI assistants helping you write contracts
arbiter help sources      # manuscripts: Neo, chapter folders, Markdown, text and Word
arbiter help ingest       # leaving notes and markers out of the text the model reads
arbiter help config       # every setting in arbiter.yaml
arbiter help report       # verdicts, evidence, the cache, exit codes and JSON
arbiter help integrate    # connecting another book format or tool
arbiter help all          # every topic, one after another
```

`arbiter COMMAND --help` (or `arbiter help COMMAND`) lists a command's options, and ends with the topics to read next.

An AI assistant that can run commands, such as Claude Code, can help you write contract files from your notes. Ask it to begin with `arbiter help agents`, which tells it how to find your chapters, what to ask you, how to write and check the files, and not to run the model without your agreement.

---

## Setting up a project

A *project* is a folder holding `arbiter.yaml`, your contract files (in `contracts/` by default) and Arbiter's cache (`.arbiter/cache/`). The manuscript can live anywhere; `arbiter.yaml` says where.

Arbiter commands find the project by looking for `arbiter.yaml` in the current folder, then in each folder above it. So you can run `arbiter verify` from any subfolder. To use a project elsewhere, give `--config path/to/arbiter.yaml` (or the folder holding it) before the command name:

```
arbiter --config ~/novels/harbour verify
```

`arbiter init` writes the project for you. Run it in the folder that should become the project and choose exactly one manuscript:

| Manuscript | Command |
|---|---|
| A Neo book | `arbiter init --neo LIBRARY [--book TITLE]` |
| A folder of chapter folders | `arbiter init --folder DIR` |
| One Markdown or text manuscript | `arbiter init --file manuscript.md` |
| One Word manuscript | `arbiter init --file manuscript.docx` |

`init` reads the manuscript first. If anything is wrong (no such book, several books and no `--book`, an unreadable file), it says so and writes nothing. It then writes:
- `arbiter.yaml`, with comments;
- one empty contract file per chapter, `contracts/01-<title>.md` and so on. Add `--contracts-format yaml` for YAML files instead.

`init` never overwrites a file. To start again, delete `arbiter.yaml` first.

`init` also accepts the [model options](#choosing-a-backend-for-one-run) (`--backend`, `--model`, ...) and writes them into `arbiter.yaml`.

### Neo

```
mkdir my-novel-arbiter
cd my-novel-arbiter
arbiter init --neo "/path/to/NEO Library" --book "My Novel"
```

- **Read-only.** Arbiter only ever reads the Neo library. It never writes there: not its cache, not its settings, nothing. `init` refuses to run inside the library, and the cache is never placed inside it. Keep the project folder next to the library or anywhere else.
- **Choosing the book.** `--book` (in `arbiter.yaml`: `source.book`) is the book's title, ignoring case, or its folder name (`book-…`). `init` records the folder name, so renaming the book in Neo does not break the project. Without `--book`, the library must hold exactly one prose book; otherwise Arbiter lists the books to choose from. `--neo` may also point at a single book's folder.
- **Screenplays** are refused ("… is a screenplay; Arbiter verifies prose books only"). Arbiter checks prose only.
- **Chapters** are Neo's story chapters, in Neo's order: chapters, unnumbered chapters, prologue and epilogue. Front and back matter and part pages are skipped. Titles are Neo's, and untitled chapters show as "Chapter N" as in Neo. Each chapter's id is Neo's own (`ch-…`). Use the id, the number or the title to pick a chapter: `arbiter verify "Down the Rabbit-Hole"`.
- **What Arbiter reads:** the prose, with scene breaks as section boundaries.
  - **Ghost text** (Neo's suggested paragraphs) is always left out.
  - **Placeholders** (the marks you leave to fill in later) are left out of the text the model sees. Each report reminds you how many remain: "! 2 placeholders left in this chapter; the text they stand for is not checked". A contract that a placeholder stands in for may show as *not found* until you write it.
  - **Footnotes** are left out of the text. They are kept as notes, which `arbiter show N --notes` lists.
- **Outline cards become contracts.** The chapter's card becomes `outline.chapter`, checked against the whole chapter. Each section's card becomes `outline.<section id>`, checked against that section only. Turn this off with `contracts.outline_cards: false`. Your own contract files apply as well.
- **Watching:** `arbiter watch` notices Neo's saves to the book (chapter files, the book file and sticky notes).

`arbiter chapters` shows what Arbiter found:

```
#  Id                Title                 Kind     Words  Placeholders
1  ch-mi3k9w1b-q4zt  Down the Rabbit-Hole  chapter  2,143             2
1 chapter, 2,143 words, 2 placeholders
```

### A folder of chapter folders

```
my-novel/
├── arbiter.yaml          (written by: arbiter init --folder chapters)
└── chapters/
    ├── 01/
    │   ├── draft.md
    │   └── contracts.yaml    (optional; contracts.yml or contracts.md also work)
    ├── 02/
    │   └── draft.md
    └── ...
```

- Each subfolder with a `draft.md` or `draft.txt` (or only a contract file) is a chapter.
- Chapters are in natural order of folder name (`2` before `10`), and each chapter's id is its folder name.
- A `contracts.yaml`, `contracts.yml` or `contracts.md` inside a chapter folder applies to that chapter without a `chapter:` line. Files in `contracts/` apply as well.
- This layout works with no `arbiter.yaml` at all. Run `arbiter verify` in the folder that holds `chapters/`.

### One file per chapter

`source.type: file` makes one `.md` or `.txt` file exactly one chapter. Headings inside it become sections.

```yaml
source:
  type: file
  path: chapter-12.md
```

### One manuscript split into chapters

`arbiter init --file manuscript.md` (or `.txt`) sets up `source.type: markdown`. Arbiter splits the file at its headings:

```yaml
source:
  type: markdown
  path: manuscript.md
  split: auto        # auto | heading1 | heading2 | pattern | none
```

| `split` | Each chapter starts at |
|---|---|
| `heading1` | every `# Heading` |
| `heading2` | every `## Heading` |
| `pattern` | every line matching `split_pattern`, a regular expression, for example `split_pattern: "^Chapter \\d+"` |
| `none` | nowhere: the whole file is one chapter |
| `auto` (default) | Arbiter picks, using the first rule that fits, below |

The `auto` rules:
1. If every `#` heading is a part title (Part, Book, Volume, Act, ...) and there are at least two `##` headings, chapters are the `##` headings.
2. Otherwise, with two or more `#` headings, chapters are the `#` headings.
3. Otherwise, with two or more `##` headings, chapters are the `##` headings.
4. Otherwise, a single `#` or `##` heading starts the one chapter.
5. With no headings, the whole file is one chapter.

How the split works:
- The heading is the chapter's title and is not part of its text. Smaller headings inside a chapter become sections.
- A chapter's id is its title in lower case with dashes (`# The Harbour` gives `the-harbour`), made unique with `-2`, `-3`. Titles starting with "Prologue" or "Epilogue" make that kind of chapter.
- **Nothing is silently dropped.** Text before the first chapter heading, and text under a part heading, belongs to no chapter. When it holds prose, the next chapter gets a warning such as "212 words before the first chapter heading are not part of any chapter" or "85 words under 'Part Two' are not part of any chapter". Check with `arbiter chapters` and `arbiter show`.
- A split mode that finds no headings gives one chapter, with the warning "No … found; the whole manuscript is one chapter".

### Word (.docx)

`arbiter init --file manuscript.docx` sets up `source.type: docx`, split as above. *Heading 1* and *Heading 2* (and styles based on them) play the part of `#` and `##`.

What Arbiter reads:
- **Tracked changes** are read as if accepted: insertions in, deletions out.
- **Comments, footnotes and endnotes** are left out of the text and kept as notes (`arbiter show N --notes`).
- **Hidden text** is left out.
- Text in tables is read. Text boxes and drawings are not.

### No setup: one chapter and its contracts

Put `draft.md` (or `draft.txt`) and `contracts.yaml` (or `contracts.yml`, or `contracts.md`) in a folder, and run `arbiter verify` there. The contracts file needs no `chapter:` line.

You can also name the two files from anywhere:

```
arbiter verify --draft chapters/03/draft.md --contracts plans/ch03.yaml
```

In both cases the cache goes in `.arbiter/cache/` next to the contracts file.

---

## Contracts

### Categories

| Category | What it means | Satisfied when |
|---|---|---|
| `must_establish` | Something the reader must learn: a name, a trait, a detail of the world | the chapter makes it clear |
| `must_occur` | An event or beat that must happen | it happens in the chapter |
| `must_achieve` | A craft goal: a hook, the point of view, pacing | the prose achieves it |
| `must_not` | Something to avoid: an exposition dump, a contradiction | it is **absent** |
| `state_after` | Where things stand when the chapter ends: location, knowledge, mood | it holds at the end |
| `outline` | A Neo outline card (made by Arbiter, not written in contract files) | the chapter or section does what the card says |
| `canon` | An established fact of the story: "Ilse's eyes are grey" | nothing in the chapter **contradicts** it |
| `across` | A requirement about several chapters together (book files only; see [Comparing chapters](#comparing-chapters-across)) | the chapters, compared, meet it |

Each requirement is one *contract* and gets its own verdict. A contract is known by its *path*, which comes from where it sits in the file: `must_occur[0]` is the first item under *must occur*, `must_establish.protagonist[1].trait` is the second item under *Protagonist* in *must establish*, keyed `trait`. Paths appear in reports and in `arbiter contracts`.

A `canon` fact is checked like a `must_not`, the other way round: the chapter passes unless it contradicts the fact, so a chapter that never mentions Ilse's eyes passes. A change the chapter shows happening, or a character who lies or is mistaken, is not a contradiction. Canon facts usually belong in the book file (see [The whole book](#the-whole-book)), so they apply to every chapter.

Write contracts as plain statements a reader could check: "Mara finds the forged letter", not "the letter thing". Write `must_not` contracts as the thing to avoid: "No exposition dump about the war", or simply "Exposition dump about the war". Arbiter warns about a `must_not` that reads like a goal ("Keep the pace up"), because it would be checked the wrong way round. The README's [What makes a contract check well](../README.md#what-makes-a-contract-check-well) and `arbiter help writing` have more advice, with examples, and a worked example of turning notes into contracts.

### Where contract files go, and which chapter they belong to

- Every `.md`, `.yaml` and `.yml` file directly inside `contracts/` (or the folder `contracts.dir` names) is a contract file. Subfolders, hidden files and `README.md` are ignored.
- Each file names its chapter with `chapter:`, matched against:
  - the chapter's **id**, exactly (`ch-mi3k9w1b-q4zt`, `the-harbour`, `01`);
  - its **number** in reading order, when the value is all digits (`3` or `03`);
  - its **title**, exactly as Arbiter shows it (`The Harbour`, or `Chapter 3` for an untitled chapter).

  Ids are the safest, because they survive reordering. `arbiter init` writes ids.
- Several files may name the same chapter. Their contracts are combined in file-name order. A file in a chapter folder (folder projects) and Neo outline cards are combined as well.
- Two contracts with the same path in one chapter are an error; the first one wins.
- A file whose `chapter:` matches no chapter gets a warning with a "did you mean", and its contracts are not used.
- A file in `contracts/` with contracts but no `chapter:` line is an **error for every chapter**, because Arbiter cannot tell which chapter is missing them. So is a file that cannot be read or parsed when its `chapter:` line cannot be made out. A file with neither contracts nor `chapter:` is ignored, with a warning.
- A chapter whose contract files have errors is **not checked**. `arbiter verify` stops with exit status 2 rather than report a chapter as passing while some of its contracts are missing. Fix the file, or add `--allow-contract-errors` to check the contracts that could be read.

### The Markdown checklist

```markdown
---
chapter: the-harbour
---
# Chapter 3: The Harbour

## Must establish
### Protagonist
- Renick runs the harbour office alone
- trait: stubborn, but fair to the people who work for him
### World
- The harbour tax is paid in salt

## Must occur
- [ ] Mara finds the forged letter
- [x] Renick refuses the harbourmaster's offer
- The storm reaches the harbour:
  - the boats are dragged up the slipway
  - the lamps go out

## Must achieve
- **hook**: the first line earns the second
- pov_grounding: the harbour is seen through Renick's eyes

## Must not
- No unfiltered blocks of world history

## State after
- Renick is at the docks
- Renick knows the letter is forged
```

The rules:
- **Category headings** may be any level, in any case, with or without punctuation: `## Must not`, `## MUST NOT:` and `### must_not` all work. Repeating a category heading continues its list.
- **Each top-level list item is one contract** (`-`, `*`, `+`, `1.` or `1)`). The paths above include `must_occur[0]` and `must_occur[2]`.
- **Sub-headings** inside a category group contracts: `### Protagonist` gives `must_establish.protagonist[0]` and `must_establish.protagonist[1]`.
- **A one-word key** before a colon names the item, as in YAML: `- trait: stubborn` is `must_establish.protagonist[1].trait`. The key may be in bold or italics (`**hook**:`). Longer prefixes stay part of the text (`- Mara says: leave now` is not split).
- **Nested bullets are details** of the item above them. The contract above reads "The storm reaches the harbour: the boats are dragged up the slipway; the lamps go out".
- **Checkboxes** `[ ]` and `[x]` are allowed and ignored: a ticked box is still checked.
- **Front matter** (between `---` lines) holds `chapter:`. Other keys, such as tags from Obsidian, are ignored.
- **Ignored silently:** a first title line (`# Chapter 3: The Harbour` above); headings named Chapter, Title, Meta or Notes and everything under them; text before the first category; HTML comments; code blocks; horizontal rules.
- **Warnings:** a heading that is not a category (with a "did you mean"), text that is not a list item inside a category, list items outside any category, and empty items.

### YAML

```yaml
chapter: the-harbour

must_establish:
  protagonist:
    - name: "Renick runs the harbour office alone"
    - trait: "Stubborn, but fair to the people who work for him"
  world:
    - "The harbour tax is paid in salt"

must_occur:
  - "Mara finds the forged letter"
  - beat: "Renick refuses the harbourmaster's offer"

must_achieve:
  - hook: "The first line earns the second"
  - pov_grounding: "The harbour is seen through Renick's eyes"

must_not:
  - exposition_dump: "No unfiltered blocks of world history"

state_after:
  renick:
    location: "At the docks"
    knowledge:
      - "The letter is forged"
    emotional_state: "Angry, and hiding it"
```

The rules:
- Every text value at the end of a branch is one contract. Its path follows the keys and list positions: `must_establish.protagonist[1].trait`, `must_occur[1].beat`, `state_after.renick.knowledge[0]`.
- Category keys ignore case and punctuation (`must_not`, `Must Not` and `must-not` are the same). Other keys are lower-cased, with spaces and dashes turned into `_`.
- An unknown top-level key is skipped with a warning and a "did you mean". `title`, `meta` and `notes` are ignored.
- An empty value is skipped with a warning. An empty category (`must_not:` with nothing under it) is fine.
- A file with a YAML syntax error has no usable contracts and is an error for its chapter.

### Comparing with another chapter: `see`

The model reads one chapter at a time, so a contract that says "as in chapter 2" cannot be checked as written: the model never sees chapter 2. Add `see` to say which chapters it refers to:

```markdown
## Must occur
- Ilse keeps the promise she made to her brother (see 3)
- The lighthouse is white with a red lamp room, as before (see "The Ferry")

## Must not
- Re-explains how the tide tables work (see 3, 5)
```

In YAML, write the item as a map with `text` and `see`:

```yaml
must_occur:
  - text: Ilse keeps the promise she made to her brother
    see: 3
  - text: The lighthouse is white with a red lamp room, as before
    see: [The Ferry]
```

`see` takes the same chapter selections as book files: numbers, titles, ids, groups and lists. At most three chapters are compared; more is a warning.

A contract with `see` is checked in steps, after the chapter's other contracts:
1. The chapters it refers to are read, one at a time, and the model notes what each says about the requirement, quoting the text.
2. This chapter is read with those notes attached ("The Promise says: Ilse promises Jonah she will clear his debt by midsummer. Note anything in this chapter that keeps or breaks that"). This is how "Ilse counted the coins onto Harrow's desk" counts as the promise kept, though it never mentions a promise.
3. The model decides from the notes alone, citing the notes it relies on. Every quote is checked against the chapter it came from.
4. If the decision finds a problem, the model reads the paragraphs around the quotes once more, and may dismiss it (a dream, a lie, a change the story shows).

The result is reported with this chapter. Quotes from another chapter say so: `"…clear his debt by midsummer."  (in 3. The Promise)`. If a referenced chapter has no text yet, the contract is SKIPPED.

To change the questions, add `ask:` (what each chapter is asked) and `decide:` (what is decided from the notes), as sub-items in Markdown or keys in YAML:

```markdown
- The lighthouse is described as before (see 2)
  - ask: How is the lighthouse described: its colour, its lamp room, its keeper?
  - decide: Is the lighthouse described the same way in both chapters?
```

`arbiter --verbose contracts` shows each comparison's questions. A contract that mentions "chapter 2" without `see` gets a note from `arbiter contracts --verbose`.

### Outline cards (Neo)

With `contracts.outline_cards: true` (the default), the cards on Neo's outline board are contracts too:
- `outline.chapter`: the chapter's card, checked against the whole chapter;
- `outline.<section id>`: a section's card, checked against that section only.

Cards are terse, so they are exempt from the "too short" note. A contract file can replace the chapter's card with its own wording by using the path `outline.chapter` (an `outline:` category with a `chapter:` key); `arbiter --verbose contracts` then shows a note that the card was overridden. Section cards cannot be overridden this way, because contract keys turn the dashes in section ids into `_`. To stop using cards altogether, set `contracts.outline_cards: false`.

### Checking what Arbiter understood

`arbiter contracts` lists every chapter's contracts, where they came from and any problems, without calling the model:

```
Chapter: Down the Rabbit-Hole [id: ch-mi3k9w1b-q4zt]
  From: contracts/down-the-rabbit-hole.yaml, outline cards: ...\book.json
  must_establish.opening      Alice is sitting by her sister on the bank, bored, when the chapter begins
  must_occur[0]               Alice follows the White Rabbit down a large rabbit-hole under the hedge
  ...
  outline.sec-mi3kc7f1m2a     Alice forgets her own name ... (section sec-mi3kc7f1m2a)
  15 contracts
```

Add `--verbose` (before the command: `arbiter --verbose contracts`) to see informational notes too, such as contracts of fewer than 3 or more than 60 words, and empty categories in YAML files.

---

## The whole book

Some requirements are about the book rather than one chapter: its length, a word you overuse, a fact that must never be contradicted, a beat that must land somewhere in act 2. They go in a **book file**: a contract file in `contracts/` marked `book: true` instead of naming a chapter. `arbiter init` writes one, `contracts/book.md`, with every example commented out.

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

## Must occur
### In 2 and 4
- Ilse mentions her brother's debt
### Somewhere in act 2
- Ilse learns who forged the manifest
### First in "The Reckoning"
- The forger is named

## Must not
- A character uses a mobile phone

## Canon
- Ilse's eyes are grey

## Continuity
- state_after

## Across chapters
- Captain Orrin's limp is described the same way throughout
### In 4 to 24
- Ilse keeps the promise she made to her brother (see 3)
```

The same in YAML:

```yaml
book: true
targets:
  words: 80000..95000
  chapters: 20..24
  chapter_words: ..6000
  phrases:
    suddenly: ..10
groups:
  act1: 1..8
  act2: 9..18
must_occur:
  - text: Ilse mentions her brother's debt
    in: [2, 4]
  - text: Ilse learns who forged the manifest
    somewhere_in: act2
  - text: The forger is named
    first_in: The Reckoning
must_not:
  - A character uses a mobile phone
canon:
  - Ilse's eyes are grey
continuity: state_after
across:
  - Captain Orrin's limp is described the same way throughout
  - text: Ilse keeps the promise she made to her brother
    in: 4..24
    see: 3
```

A project may have several book files (`book.md`, `canon.md`, ...). They are combined in file-name order; if two use the same contract path, group name or target, the first wins and the other is a warning. A book file applies to no chapter of its own, so a book file with `chapter:` is an error.

### Targets

Arbiter counts these itself; the model is never asked.

| Target | Counts |
|---|---|
| `words` | words in the whole book |
| `chapters` | chapters of kind *chapter*; a prologue, epilogue or interlude is listed beside them, not counted |
| `chapter words` (`chapter_words`) | words in each chapter |
| `"a phrase"` (YAML: under `phrases:`) | uses of the word or phrase in the whole book: whole words only, ignoring case, curly quotes and dashes, so `it's` also finds `It’s` |

A count is written `80,000 to 95,000`, `80k-95k`, `80000..95000`, `at most 6,000`, `..6000`, `up to 10`, `at least 2,000`, `2000..`, `4 or more`, or a single number for exactly that many.

**Maximums are limits, minimums are targets.** While you draft:
- going over a maximum fails the run, like any failed contract;
- being under a minimum does not; it is shown as progress (`41,200 of 80,000–95,000 words (52%)`).

`arbiter verify --final` checks the book as finished:
- minimums become requirements;
- two finishing checks are added: no placeholders left, and every chapter written;
- contracts that were skipped because their chapter has no text count as not found.

`--final` works without a book file too, for the finishing checks alone.

### Groups and choosing chapters

Wherever a book file names chapters (a group, a placement), it can use:
- **numbers**: positions in reading order, as `arbiter chapters` lists them, so a prologue is 1 if it comes first: `3`, `2 and 4`, `2, 4, 7`;
- **titles** or **ids**: `The Reckoning`, or `"Salt and Iron"` in quotes when a title contains *and* or a comma;
- **ranges**: `10 to 14`, `10..14`, `10-14`, `"The Ferry" to "The Wreck"`, and open ones: `10..`, `..5`, `before 18`, `after "The Wreck"`;
- `prologue`, `epilogue`, `all`;
- **groups**, by name, which may include other groups.

Numbers move when you insert or reorder chapters; titles don't. When a number lands on a chapter titled "Chapter N" with a different N, `arbiter contracts --verbose` notes it. A name that matches nothing is a warning with a "did you mean".

### Placements

A placement says where a book contract applies. In Markdown it is a `###` heading under the category; in YAML, a key beside `text`. Without one, a contract applies to every chapter.

| Markdown heading | YAML | Passes when |
|---|---|---|
| (none), `Everywhere`, `In every chapter` | (none) | every chapter passes |
| `In 2 and 4`, `Only in act 2`, `Before 18`, `After "The Wreck"` | `in: [2, 4]`, `before: 18`, `after: The Wreck` | every chapter named passes |
| `Somewhere in 10 to 14`, `Somewhere` | `somewhere_in: 10..14` | at least one of them does |
| `First in "The Reckoning"` | `first_in: The Reckoning` | it happens there, and in no earlier chapter |
| `In at least 4 chapters`, `In at least 2 of act 2` | `at_least: 4` (with `in:`) | at least that many do |
| `In at most 1 chapter` | `at_most: 1` (with `in:`) | it happens, but in no more than that many |
| `Every 3 chapters in act 2` | `every: 3` (with `in:`) | no 3 chapters in a row go without it |

A `###` heading under a category that is not one of these is a warning, and the items under it are ignored.

### How book contracts are checked

The model only ever reads one chapter at a time. A book contract is added to the contracts of every chapter it selects, and goes into that chapter's own calls to the model, grouped with the chapter's contracts of the same kind. So a book contract usually makes a chapter's calls a little larger rather than adding calls. Arbiter then combines the chapters' answers by the rules in the table above.

- `First in X` is also checked in every chapter before X, as "does this already happen here?", so a reveal that comes too early is found and Arbiter says where.
- The answers about book contracts appear in the Book section, not in the chapters' own tallies. A "not found" in chapter 11 for *somewhere in 10 to 14* is not chapter 11's problem.
- A chapter with no text yet is SKIPPED, as for chapter contracts. *In 2 and 4* with 4 unwritten is SKIPPED until 4 is written; *somewhere in 10 to 14* with nothing found yet and 13 unwritten is SKIPPED, because it may still happen there. For `must not` and canon, unwritten chapters cannot break anything, so they are left out.
- Verdicts are cached per chapter like any other. Editing chapter 7 re-checks only chapter 7's share, and moving a contract to another placement heading re-checks nothing it was already judged on.
- `arbiter verify 4` checks chapter 4 and lists the book contracts that involve it. Their shares in other chapters come from the cache when it is still valid for those chapters' text; otherwise they are "not checked in this run".
- The progress line shows the count: `Checking 2/3: The Ferry (6 contracts + 4 for the book)`.

### Canon

A `canon` fact is something no chapter may contradict: "Ilse's eyes are grey", "The ferry crosses only at high tide". A chapter passes unless it contradicts the fact, so a chapter that never mentions it passes. A change the chapter shows happening is not a contradiction, and neither is a character who lies or is mistaken.

Every canon fact is checked in every chapter it applies to, so 20 facts add 20 questions to each chapter. To keep runs quick, give a fact a placement when it only matters in part of the book (`### In act 2`). Canon is new: treat its VIOLATED results as prompts to look, and expect the odd false alarm.

### Continuity

With `continuity: state_after` (Markdown: a `## Continuity` section containing `- state_after`), each chapter's `state_after` contracts are carried into the next chapter in reading order as canon facts: "At the end of The Ferry, ilse location: On the north shore". The next chapter fails if it contradicts one without showing the change. The Book section has one Continuity line; when it fails it lists the chapters and facts.

### Comparing chapters: `across`

An `across` item is a requirement about several chapters together, which no single chapter can pass or fail:
- consistency: "Captain Orrin's limp is described the same way throughout";
- an arc: "Ilse goes from refusing help to asking for it";
- a promise or a setup paid off later: "Ilse keeps the promise she made to her brother (see 3)";
- a timeline: "The storm lasts three days, and the chapters agree on which day it is".

Under `## Across chapters` (YAML `across:`), a heading such as `### In 4 to 24` or `### In act 2` (YAML `in:`) sets the chapters it compares; with none, it compares every chapter. Placements such as *somewhere in* or *first in* do not apply here. `see`, `ask` and `decide` work as for chapter contracts.

It is checked in the same steps as `see`, after the chapters: each chapter in scope is asked what it says about the requirement, one chapter per call, then the model decides from the notes, and any problem is read again against the passages. With `see`, the chapters it names are noted first and their notes are carried into the others' questions.

The result is in the Book section, with the chapters whose notes it rests on:

```
  VIOLATED   Captain Orrin's limp is described the same way throughout  (across every chapter)
             Salt Works has the limp in his right leg; The Ferry in his left.
             1. The Ferry: 1 note
               "Captain Orrin limped on his left leg as he took the rope."
             2. Salt Works: 1 note
               "Orrin came down the steps, favouring his right leg."
```

What it costs and what it can miss:
- Every chapter's questions go in one call per chapter (up to 12), so ten comparisons cost about one extra call per chapter, plus one call per comparison to decide. Notes and decisions are cached: editing chapter 7 asks chapter 7 again, and decides again only when its notes change.
- The notes hold only what the question asks for. A contradiction nobody asked about (the keeper's name changing, when the question was about the lighthouse's colour) is not found. Name the facts that matter as canon, or ask a sharper question with `ask:`.
- A requirement not met yet while chapters in scope are unwritten is SKIPPED ("may still happen: 21 to 24 not written yet"). A contradiction between written chapters is still reported.
- `arbiter verify 4` checks the comparisons that involve chapter 4, using the cached notes of the other chapters, or noting them if they changed.
- In `arbiter watch`, saving a chapter re-checks the comparisons that involve it, and re-checks a chapter whose `see` refers to it.

Comparisons are new: treat a VIOLATED as a prompt to look at the quoted passages.

### The Book section

When the project has a book file, or with `--final`, the report ends with a Book section:

```
Book   3 passed, 2 failed
  Progress: 41,200 of 80,000–95,000 words (52%); 14 of 20–24 chapters plus a prologue
  VIOLATED   The forger is named  (first in 18)
             already in 9. Low Water
             9. Low Water: already happens here
               "It was Orrin who forged the manifest, she realised."
  NOT FOUND  Ilse mentions her brother's debt  (in 2 and 4)
             not found in 4. The Lost Pages (1 of 2 chapters)
             4. The Lost Pages: not found
  PASS       Canon: Ilse's eyes are grey  (every chapter; 14 chapters)
  PASS       Continuity: each chapter's state after holds in the next  (12 facts carried into the next chapter)
  PASS       "suddenly": at most 10  (used 7 times)

Total: 31 passed, 4 failed (35 contracts in 9 chapters). Book: 3 passed, 2 failed
```

Failed book results list the chapters behind them, with quotes. `--verbose` lists every chapter's share. In `arbiter watch`, each run after the first adds a `Book` line with its tally and what it was, then the book results that changed or still fail.

A failed book result fails the run like a failed chapter contract (exit status 1, subject to `--fail-on`). `arbiter chapters` shows the total against the words target, and `arbiter contracts` lists the book file after the chapters.

---

## Cleaning the text: ingest rules

Before checking a chapter, Arbiter turns it into plain prose. A *preset* does the usual cleaning for each kind of source. Your own *rules* can remove notes-to-self, markers and anything else that is not prose.

**Always check the result** with `arbiter show`. It prints exactly the text Arbiter sends to the model:

```
arbiter show 3                 # the text of chapter 3
arbiter show 3 --notes         # ... followed by the notes that were taken out (cards, placeholders, comments, footnotes)
arbiter show 3 > chapter3.txt  # save it
```

### Presets

```yaml
ingest:
  preset: auto    # auto | neo | markdown | plain | docx | none
```

| Preset | Used for (with `auto`) | What it does |
|---|---|---|
| `neo` | Neo books | Removes ghost text, placeholder marks and footnote marks. Keeps scene breaks. |
| `markdown` | `.md` files, folder drafts, `markdown` manuscripts | Removes front matter, HTML comments (`<!-- -->`), Obsidian comments (`%% %%`), `[//]: #` comment lines, images, footnotes, and the markup of links, code, bold and italics. Keeps the words. |
| `plain` | `.txt` files | Takes the text as written. |
| `docx` | Word manuscripts | Removes tracked deletions and hidden text. |
| `none` | never chosen by `auto` | No preset rules: only your own rules apply. |

Whatever the preset, some cleaning is built in:
- Neo ghost text is always removed.
- Word comments and footnotes, and Neo footnotes, always become notes.
- Lines such as `***`, `* * *`, `---`, `#` and `⁂` are read as scene breaks.

### Your own rules

Rules run after the preset's, in the order you list them:

```yaml
ingest:
  preset: auto
  rules:
    - type: drop-blocks-matching      # drop every paragraph that contains a match
      pattern: "^TK\\b"
    - type: drop-between              # drop everything from one marker to the next, across paragraphs
      start: "[["
      end: "]]"
    - type: replace                   # replace matches inside paragraphs
      pattern: "\\s*\\{[^}]*\\}"
      with: ""
    - type: drop-elements             # Neo and Word only: drop elements by CSS selector
      selector: "p.AuthorNote"
```

| Rule | Removes | Notes |
|---|---|---|
| `drop-blocks-matching` | each paragraph or heading containing a match of `pattern` | Anchor with `^` and `$` to match whole paragraphs. Use `(?i)` at the start to ignore case. |
| `drop-between` | everything from each `start` marker to the next `end` marker, inclusive, even across paragraphs | The markers are plain text, not patterns. `start` and `end` may be the same (`%%`). A `start` with no `end` removes nothing and gives a warning. |
| `replace` | each match of `pattern`, replaced by `with` | `with` may use `$1` for the first group. Leave it out to delete the match. |
| `drop-elements` | every element matching a CSS `selector` | Neo and Word only, before the text is extracted. Word paragraphs carry their style as a class, so `p.AuthorNote` removes paragraphs in the *Author Note* style. |

Patterns are Java regular expressions. In YAML, write each backslash twice inside double quotes (`"^TK\\b"`), or use single quotes and write it once (`'^TK\b'`). Arbiter checks every pattern and selector when it reads `arbiter.yaml`, and names any that is wrong.

Examples:

| To remove | Rule |
|---|---|
| Paragraphs that start with `TK` or `TODO` | `{type: drop-blocks-matching, pattern: "^(TK\|TODO)\\b"}` |
| Notes in double square brackets, `[[check this]]` | `{type: drop-between, start: "[[", end: "]]"}` |
| Bracketed notes inside a sentence, `[fix name]` | `{type: replace, pattern: "\\s*\\[[^\\]]*\\]", with: ""}` |
| Paragraphs that are entirely an author note, `NOTE: ...` | `{type: drop-blocks-matching, pattern: "(?i)^note:"}` |
| Obsidian comments | built into the `markdown` preset |
| A Word style used for notes | `{type: drop-elements, selector: "p.AuthorNote"}` |

---

## Checking chapters

```
arbiter verify                    # every chapter
arbiter verify 3                  # by number
arbiter verify the-harbour 7      # by id, several at once
arbiter verify "The Harbour"      # by title (ignoring case)
```

A selector that matches no chapter, or several, stops the run (exit status 2) and lists the chapters.

While it works, Arbiter shows one progress line that updates in place: `Checking 2/7: The Ferry, 3/4 contracts (asking the model)`. When the output is not a terminal (a file, a pipe, a CI log) it prints one line per chapter instead. `arbiter --verbose verify` shows every contract as it is checked.

Then the report. Each chapter gets a heading with its number, name and tally, then one line per contract, worst first:

```
1. Chapter 1   12 passed, 2 failed
  NOT FOUND  Mr. Darcy refuses to dance with Elizabeth at a ball
             The chapter ends before the assembly ball.
  NOT FOUND  Mr. Bingley takes Netherfield Park  (low confidence)
  PASS       The Bennets have five daughters
  PASS       Mr. Bennet has not agreed to call on Mr. Bingley  (low confidence)
  ...
```

Under each problem come the model's note and the quotes it gave. Passing contracts get one line. With several chapters, chapters that have no contracts share one line (`No contracts yet: ...`), and a `Total:` line ends the report.

`--verbose` adds:
- the evidence for passing contracts;
- each contract's path and file (`must_occur[3] in contracts/chapter-01.md:7`);
- the chapter's id and source;
- which results came from the cache.

### Statuses and confidence

| Label | Colour | For most contracts | For `must_not` |
|---|---|---|---|
| `PASS` | green | the chapter does it | the problem is absent |
| `PARTIAL` | red | partly, or only implied | borderline |
| `NOT FOUND` | red | nothing in the chapter does it | — |
| `VIOLATED` | red | the chapter contradicts it | the problem is present |
| `ERROR` | magenta | the model's answer could not be used; run again | |
| `SKIPPED` | yellow | the chapter has no text yet, so it was not checked | |

The heading's tally counts partial, not found and violated together as "failed".

A chapter with contracts but no prose yet (a planned chapter, an empty Neo chapter) is not sent to the model. Its contracts are shown as `SKIPPED` under a yellow "not written yet" heading. Skipped contracts never fail a run, and they are checked as soon as the chapter has text.

Confidence is the model's own (high, medium or low), and Arbiter lowers it when the evidence is weak. The report shows it only when it is not high.

Colours are used when the output is a terminal that can show them:
- `--color never`, or the `NO_COLOR` environment variable, turns them off;
- `--color always` keeps them when the output goes to a file or a pager such as `less -R`.

### Evidence

The model must quote the chapter to support each verdict. Arbiter then looks for each quote in your text, allowing for curly versus straight quotes, dashes, line breaks and small slips:
- A quote under a result was found in the chapter.
- A quote followed by `(not found in the text)` could not be found. The model may have paraphrased or invented it, so check the verdict yourself.
- A quote that joins two passages with "..." counts as found when each part is found, in order.
- A satisfied, partial or violated verdict with no quote, or with no quote that could be found, has its confidence lowered to low, with a note saying why.
- A *violated* verdict on a contract other than `must_not` must quote what goes against it. Without a quote found in the text it is reported as *not found*, with low confidence and a note: models often call an event that simply does not happen "contradicted".
- "Quotes" that are only the contract's own wording, or bits of the model's reply format, are left out, with a note saying how many.

### Output options

| Option | Effect |
|---|---|
| `-p`, `--problems-only` | Hide passing contracts. |
| `-t`, `--timings` | Show how long each result took, and a line with the model calls, cache hits and tokens. |
| `-f json`, `--format json` | Print the report as JSON (see below). |
| `-q`, `--quiet` (before the command) | No progress lines or warnings; only the report and errors. |
| `-v`, `--verbose` (before the command) | Evidence for passing contracts, contract paths and files, cache marks, and per-contract progress. |
| `--color auto\|always\|never` (before the command) | When to use colours (default `auto`: on a terminal, unless `NO_COLOR` is set). |

### The cache

Arbiter remembers every verdict in `.arbiter/cache/` in the project folder. A later run reuses a verdict instead of asking the model again when:
- the chapter's text is unchanged (for an outline card on a section: that section's text), and the contract, the model and Arbiter's prompt are unchanged; or
- the text has changed, but the verdict was a satisfied *must establish* or *must occur* and its quotes still appear in the chapter.

A cached *partial* or *violated* verdict that was read only once (with `--no-recheck`, or in a run that stopped) is read a second time on the next run, without asking about it from scratch.

Comparisons (`see` and `across`) keep their notes and decisions in `.arbiter/cache/steps/`. A chapter's notes are reused while its text and the question are unchanged, and a decision while its notes quote the same passages.

Reused results are marked `(cached)`. `--no-cache` asks the model about everything again for one run, without saving the new results. To turn the cache off for good, set `cache.enabled: false`. To clear it, delete `.arbiter/cache/`. If the project is in Git, add `.arbiter/` to `.gitignore`: the cache contains quotes from your chapters.

### Exit status

For scripts and automation:

| Status | Meaning |
|---|---|
| 0 | No result reached the `--fail-on` threshold. |
| 1 | At least one result did, in a chapter or in the Book section: the prose needs work. |
| 2 | A problem with the command line, `arbiter.yaml`, the manuscript or the contract files. |
| 3 | The model cannot be used: the backend is unreachable, the API key is missing or rejected, or the model is not installed. |

`--fail-on` sets the threshold:
- `problems` (the default): anything not satisfied;
- `violated`: violated or error only;
- `never`: results never make the status 1.

With `--final`, contracts skipped because their chapter has no text count as not found. Set a project default with `verify.fail_on` in `arbiter.yaml`. When the model becomes unavailable part-way, the chapters already checked are still printed, marked `STOPPED`, and the status is 3.

### JSON

`--format json` prints one JSON document on standard output. Progress and messages go to standard error, so the output can be saved or piped directly:

```
arbiter verify --format json > report.json
```

The document has:
- `schemaVersion` (2), `project`, `failOn` and `exitCode`;
- `summary`: the counts by status, including `skipped` (contracts of chapters with no text yet);
- `stats`: cache hits and misses, model calls, tokens, time;
- `reports`: one per chapter, with every result's status, confidence, evidence quotes (each with `verified` and, when found, its `span` in the chapter text), note, `readings` (each reading's status, when a possible problem was asked about again), `fromCache` and timing. Each report also has `complete` and, for Neo, `placeholders`;
- `failures`: the chapters that could not be checked, and why;
- `lint`: problems in the contract files;
- `book`: `null` without a book file or `--final`; otherwise `final`, `sources`, its own `summary`, `progress` (words, chapters by kind, placeholders, unwritten and short chapters, and the targets) and `results` (each with `path`, `description`, `category`, `placement`, `status`, `note` and per-chapter `parts`, each with the chapter's full `result` and its evidence). The top-level `summary` counts chapter results only, and chapter reports never contain book contracts.

---

## Watching while you write

```
arbiter watch              # every chapter
arbiter watch 3 4          # only these
```

`watch` checks the chapters once and prints the full report. Then it waits. Each time you save a chapter or a contract file, it checks the affected chapters again and prints what changed:

```
[14:02:31] Re-checked The Harbour  (03-the-harbour.md changed)
3. The Harbour   11 passed, 1 failed  (was 10 passed, 2 failed)
  PASS       Mara reaches the harbour before the tide turns  (was not found)
  VIOLATED   No flashbacks  (was passing)
             The second scene returns to Mara's childhood.
             "She remembered the summer her father drowned"
  NOT FOUND  Mara meets the harbourmaster
Total: 41 passed, 3 failed, 2 skipped (46 contracts in 6 chapters)
```

For each re-checked chapter:
- the heading shows the new tally and, in brackets, the tally before;
- every contract whose verdict changed comes next, with what it was;
- the contracts that are still failing follow, one line each.

A chapter where nothing changed shows `(no change)` and its failures. If it also has none, it is listed on one `No change:` line. The `Total:` line covers every chapter's latest results.

Between checks, the progress line reads `Watching for changes (Ctrl+C to stop). Last check 14:02:31: 41 passed, 3 failed`.

Unchanged contracts come from the cache, so a re-check after a small edit is quick. Press Ctrl+C to stop.

| Option | Effect |
|---|---|
| `--debounce MS` | Wait until files have been quiet for this long before checking (default 1500 ms). Raise it if your editor saves in several steps. |
| `--poll` | Look for changes every second instead of relying on the system's change notifications. Use it for network drives and synced folders where saves go unnoticed. |
| `--format json` | One line of JSON per run, with the full reports and the list of changes. |

The output, cache and model options are the same as for `verify`. A chapter whose contract files have errors is skipped, with a message, until you fix the file.

---

## Backends

### Ollama (the default)

Nothing to configure if Ollama runs on this computer with `gpt-oss:20b`. To change the model or the server:

```yaml
llm:
  backend: ollama
  model: gpt-oss:20b                   # any model you have pulled
  base_url: http://127.0.0.1:11434     # another computer: http://192.168.1.20:11434
```

`ollama list` shows the installed models. Arbiter never downloads, deletes or changes models. When a model is missing it tells you the `ollama pull` command to run.

### Anthropic (Claude)

1. Get an API key from the Anthropic Console.
2. Put it in the environment variable `ANTHROPIC_API_KEY`:
   - macOS and Linux: `export ANTHROPIC_API_KEY=sk-ant-...` (add it to `~/.zshrc` or `~/.bashrc` to keep it);
   - Windows PowerShell, this window only: `$env:ANTHROPIC_API_KEY = "sk-ant-..."`;
   - Windows, permanently: `setx ANTHROPIC_API_KEY "sk-ant-..."`, then open a new window.
3. In `arbiter.yaml`:

   ```yaml
   llm:
     backend: anthropic
     model: claude-opus-5-5        # the default; claude-sonnet-5-5 or claude-haiku-5-5 cost less
   ```

Notes:
- Anthropic's API does not accept a temperature or seed, so repeated runs may differ slightly.
- For the most capable models, Arbiter asks Anthropic to retry a refused request on a fallback model (fiction sometimes trips safety filters). When that happens, the report has a warning naming the model that answered.

### OpenAI and other OpenAI-compatible servers

The `openai-compatible` backend works with OpenAI, OpenRouter, LM Studio, llama.cpp's server, vLLM and others. `model` is required, because every server names its models differently.

**OpenAI:**

```yaml
llm:
  backend: openai-compatible
  model: gpt-5-mini                     # any chat model your account can use
```

Put the key in `OPENAI_API_KEY`, the same way as for Anthropic above.

**A local server** (LM Studio, llama.cpp, vLLM) needs no key:

```yaml
llm:
  backend: openai-compatible
  base_url: http://127.0.0.1:1234/v1    # LM Studio's default; include the /v1
  model: qwen3-30b-a3b                  # the name the server shows
```

**Another service that needs a key** (OpenRouter, a company gateway): name the environment variable that holds it:

```yaml
llm:
  backend: openai-compatible
  base_url: https://openrouter.ai/api/v1
  model: openai/gpt-oss-20b
  api_key_env: OPENROUTER_API_KEY
```

When a server rejects a setting (temperature, seed, reasoning effort, structured output), Arbiter drops it and retries, and the report notes it.

### Keys and privacy

- Keys are read only from environment variables. `arbiter.yaml` holds the *name* of the variable (`api_key_env`), never the key. Arbiter never writes a key to a file, a report or a message.
- `OPENAI_API_KEY` is sent only to `api.openai.com`, and `ANTHROPIC_API_KEY` only to `api.anthropic.com`. Any other server gets a key only when `api_key_env` names one.
- With a cloud backend, the text of each chapter you check, and its contracts, go to that provider under its terms. With Ollama or another local server, nothing leaves your computer.

### Choosing a backend for one run

The model options override `arbiter.yaml` for one run, on `verify`, `watch`, `doctor` and `eval`:

```
arbiter verify 3 --backend anthropic
arbiter verify 3 --model llama3.2:3b
arbiter verify --backend openai-compatible --base-url http://127.0.0.1:1234/v1 --model qwen3-30b-a3b
arbiter verify --reasoning high
```

Switching `--backend` forgets the configured model, URL and key variable, which belong to the other backend, so that backend's defaults apply.

A different backend or model never reuses cached results. Reasoning effort and `--strategy` are not part of the cache key, though: on unchanged text, `arbiter verify --reasoning high` returns the cached verdicts without calling the model. Add `--no-cache` when you change only those and want fresh verdicts.

### Reasoning, speed and context

- **Reasoning effort** (`llm.reasoning`): `auto` (the default) uses low effort for the factual categories (*must establish*, *must occur*, *state after*, outline cards) and medium for *must achieve* and *must not*. Choose `low`, `medium` or `high` to use one level for everything, or `off` to send no setting at all.
- **Batching** (`verify.strategy`): by default Arbiter asks about up to 12 contracts of the same kind in one request (`verify.max_batch`). `--strategy single` asks about one contract per request, which is slower and sometimes more careful.
- **Context window** (`llm.context_tokens`): `auto` (the default) sizes each request to fit the chapter, up to the model's maximum. Set a number only to cap it. A chapter too long for the model is an error that says so.
- **Timeout** (`llm.timeout_seconds`): 300 seconds per request. Raise it for slow hardware.
- **Second readings** (`verify.recheck`): the model's answers vary a little from one asking to the next, so every *partial* or *violated* verdict is asked about again, with the next seed. (*Not found* verdicts are not: in Arbiter's tests, asking again rarely helped and sometimes broke a correct verdict.)
  - If the second reading also finds a problem, the first verdict stands.
  - If it does not, a third reading decides. The report gives the verdict two of the three readings agree on, with at most medium confidence and a note such as "read three times (violated, satisfied, satisfied)". The note is shown under a pass too, so you can judge it yourself.
  - Passing verdicts are read once.
  - This adds a few small requests per chapter, while the chapter is still loaded in the model.
  - `--no-recheck`, or `recheck: false`, asks once about everything.

---

## arbiter.yaml reference

Every section except `source` is optional. Relative paths are relative to the folder holding `arbiter.yaml`, and `~` means your home folder.

Below is every key, with its default or an example. It is a reference, not a working file: `book` applies only to Neo, and `split` only to Markdown and Word manuscripts.

```yaml
source:
  type: neo                 # neo | folder | file | markdown | docx
  path: "../NEO Library"    # the library, chapters folder or file
  book: book-mi3k9q2a-7xk2p # neo only: the book's folder name or title
  split: auto               # markdown and docx only: auto | heading1 | heading2 | pattern | none
  split_pattern: "^Chapter" # only with split: pattern

ingest:
  preset: auto              # auto | neo | markdown | plain | docx | none
  rules: []                 # see "Cleaning the text"

contracts:
  dir: contracts            # where contract files live
  outline_cards: true       # Neo outline cards become contracts

llm:
  backend: ollama           # ollama | openai-compatible | anthropic
  model: gpt-oss:20b        # default for ollama and anthropic; required for openai-compatible
  base_url: http://127.0.0.1:11434
  api_key_env: MY_KEY_VAR   # the NAME of the variable holding the key
  temperature: 1.0          # default; leave out to keep it, or null to use the model's default
  seed: 42                  # for repeatable answers where the backend supports it
  context_tokens: auto      # or a number
  timeout_seconds: 300
  reasoning: auto           # auto | low | medium | high | off

verify:
  strategy: batched         # batched | single
  max_batch: 12             # contracts per request, 1-100
  fail_on: problems         # never | violated | problems
  recheck: true             # read possible problems again (see "Reasoning, speed and context")

cache:
  enabled: true
  dir: .arbiter/cache
```

Arbiter checks the whole file when it starts. A misspelt key, a wrong value or a bad pattern stops it with a message naming the problem.

---

## Measuring a model: eval

The evaluation corpus in `eval/corpus/` holds public-domain chapters (Austen, Carroll, Dickens, Shakespeare, and a synthetic Neo book) with contracts and the verdicts a careful reader would give. Two **book cases**, `carol-book` and `carol-book-altered`, check all of *A Christmas Carol* with a book file: placed book contracts, canon, continuity, targets and comparisons between staves. `arbiter eval` runs them and scores the model:

```
arbiter eval                                   # every case, with the default model
arbiter eval pride-ch01 alice-ch01-neo         # some cases
arbiter eval carol-book carol-book-altered     # the book cases (slower: every stave, then the comparisons)
arbiter eval --repeat 3                        # each case three times, to see how much verdicts vary
arbiter eval --model llama3.2:3b --output eval/results/llama
arbiter --config my-novel/arbiter.yaml eval    # use that project's llm and verify settings
```

- The report shows the pass rate by case, category and tag, a confusion matrix of expected against actual verdicts, quote accuracy and timing. `--show-passing` lists the passing trials as well as the failures.
- For book cases it also scores each stave's share of a book contract, lists the shares under a failed Book-section result, and shows what confirming problems changed for the comparisons.
- When possible problems were read a second time, it scores the first readings alone and shows how many verdicts the later readings fixed and broke. A failed trial lists its readings. `--no-recheck` runs without them.
- `--output DIR` also saves `report.json` and `report.txt`.
- The cache is never used: every trial asks the model.
- Run it from the Arbiter folder, or give `--corpus` the path to `eval/corpus`.
- The exit status is 0 whenever the eval ran, whatever the pass rate.

See [eval/README.md](../eval/README.md) for how cases are built and how to add one.

---

## Troubleshooting

Start with `arbiter doctor`. It checks everything and says what to do. Add `--debug` before any command (`arbiter --debug verify`) to see the full technical detail of an error.

| Message | What to do |
|---|---|
| `No arbiter.yaml found in … or any folder above it` | Run the command inside the project folder, give `--config`, or create a project with `arbiter init`. |
| `Cannot reach Ollama at http://127.0.0.1:11434: Connection refused … Is it running?` | Start Ollama (open the app, or run `ollama serve`). If it runs on another computer, set `llm.base_url`. |
| `Model 'gpt-oss:20b' is not installed … Install it with ollama pull gpt-oss:20b` | Run that command, or choose an installed model (`ollama list`). |
| `The anthropic backend needs an API key, but the environment variable ANTHROPIC_API_KEY is not set` (or another backend or variable) | Set the variable in the same terminal before running Arbiter; see [Backends](#backends). |
| `No chapter matches '…'` | Run `arbiter chapters` to see the ids, numbers and titles. |
| `The contracts for … have N errors, so it was not verified` | Run `arbiter contracts` to see them. Fix the file, or use `--allow-contract-errors`. |
| `chapter: 'x' matches no chapter in the manuscript, so its contracts are not used` | Fix the file's `chapter:` line; `arbiter chapters` lists the ids, numbers and titles. |
| `Declares no chapter, so its N contracts apply to no chapter` | Add a `chapter:` line to that file. Until then no chapter is checked. |
| `… is a screenplay; Arbiter verifies prose books only` | Choose a prose book with `--book`. |
| `N words before the first chapter heading are not part of any chapter` | Text before the first heading is not checked. Add a heading, change `split`, or ignore it if it is front matter. |
| A contract is *not found* although the text is there | Check that the text really reaches the model: `arbiter show N`. Neo placeholders and text removed by your ingest rules are not seen. Make the contract more concrete, or try `--strategy single --no-cache` or `--reasoning high --no-cache` (without `--no-cache`, unchanged text returns the cached verdict). |
| Many `Evidence (not found in the text)` lines | The model is paraphrasing. A larger model or `--reasoning high --no-cache` usually helps. |
| The run is slow | The first request loads the model, which can take a minute. Later runs reuse the cache. `--timings` shows where the time goes. |
| A chapter is too long for the model's context window | Use a model with a larger context, or split the chapter. |
| `Error: Arbiter stopped unexpectedly` | A bug. Rerun with `--debug` and report the output. |

Curly quotes and dashes show as straight ones in some Windows terminals. This affects only the display. Saved output (`> report.json`) is always UTF-8 with the original characters.

---

## Command reference

Options before the command name apply to every command:

| Option | Effect |
|---|---|
| `--config PATH` | Use this `arbiter.yaml`, or the one in this folder. |
| `--debug` | Show full error details (stack traces). |
| `-q`, `--quiet` | Print only results and errors. |
| `-v`, `--verbose` | Show more detail: evidence for passing contracts, contract paths and files, cache marks, per-contract progress, and informational notes about contract files. |
| `--color WHEN` | `auto` (the default: colours on a terminal that shows them, unless `NO_COLOR` is set), `always` or `never`. |
| `--version`, `-h`/`--help` | |

| Command | What it does |
|---|---|
| `verify [CHAPTER...]` | Check chapters and print the report. `--draft FILE --contracts FILE` checks one chapter with no project. Options: `--format text\|json`, `--problems-only`, `--timings`, `--fail-on never\|violated\|problems`, `--final`, `--no-cache`, `--strategy batched\|single`, `--no-recheck`, `--allow-contract-errors`, and the model options. |
| `watch [CHAPTER...]` | Check, then re-check on every save. `--debounce MS`, `--poll`, and the options of `verify`, except `--fail-on`, `--draft`, `--contracts` and `--allow-contract-errors`. |
| `chapters` | List the chapters: number, id, title, kind, words and placeholders, and the total against the book's words target. `--format json`. |
| `show CHAPTER` | Print the chapter's text exactly as the model sees it. `--notes` lists the notes taken out. `--normalized` shows the form used to match quotes. |
| `contracts [CHAPTER...]` | List the contracts of each chapter, the book file's targets, groups and contracts (with the chapters each selects), and any problems in the contract files. `--format json`. |
| `init` | Create `arbiter.yaml`, contract files and a commented-out book file. `--neo LIBRARY [--book TITLE]`, `--folder DIR` or `--file MANUSCRIPT`; `--contracts-format md\|yaml`; and the model options. |
| `doctor` | Check the setup. `--format json`, and the model options. Exit status 3 when the model cannot be used, 2 for other problems. |
| `eval [CASE...]` | Score a model on the evaluation corpus. `--corpus DIR`, `--repeat N`, `--output DIR`, `--show-passing`, `--format`, `--strategy`, `--no-recheck`, and the model options. |
| `help [TOPIC...]` | Print a help topic (`contracts`, `book`, `writing`, `agents`, `sources`, `ingest`, `config`, `report`, `integrate`), `all` of them, or a command's options. With no topic, lists them. Needs no project. |

The model options are `--backend ollama|openai-compatible|anthropic`, `-m`/`--model NAME`, `--base-url URL` and `--reasoning auto|low|medium|high|off`.

`arbiter <command> --help` shows every option of a command, and `arbiter help` the [help topics](#help-in-the-terminal).
