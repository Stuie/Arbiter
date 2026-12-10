# Integrating Arbiter with another book format or tool

Arbiter reads Neo libraries, folders of chapter files, Markdown and text manuscripts, and Word manuscripts. This guide is for developers who want it to read something else, or to use Arbiter from another program. It covers three routes, from no code at all to a new source inside Arbiter:

| Route | You write | Good for |
|-------|-----------|----------|
| [1. Export](#1-export-to-a-format-arbiter-reads) | an export step, and perhaps a few ingest rules | any tool that exports Word or Markdown |
| [2. Drive Arbiter](#2-drive-arbiter-from-another-program) | a program that runs the CLI and reads its JSON, or calls the core library | editors, plug-ins, CI |
| [3. Add a source](#3-add-a-manuscript-source) | a Kotlin `ManuscriptSource` in `arbiter-core` | a format worth reading directly, with notes, cards and live watching |

Writers' documentation is in the [README](../README.md) and the [user guide](USER_GUIDE.md). `arbiter help integrate` prints a short version of this page, and `arbiter help sources` and `arbiter help ingest` describe the sources and rules that exist today.

## 1. Export to a format Arbiter reads

Most writing tools can export Word (`.docx`) or Markdown. Point Arbiter at the export:

```bash
arbiter init --file export.docx      # one file, split into chapters at Heading 1 or Heading 2
arbiter init --file export.md        # one file, split at # or ## headings
arbiter init --folder chapters       # chapters/01/draft.md, chapters/02/draft.md, ...
```

Then re-export whenever you want a fresh check; `arbiter watch` re-checks when the export changes. Two things matter:

- **Stable chapter ids.** Contract files name chapters by id. In a split manuscript the id comes from the chapter's title (`# The Harbour` becomes `the-harbour`), so keep titles stable, or name chapters by number in the contract files. In a chapter folder the id is the folder name.
- **Only final prose.** Whatever the export contains, the model reads. Ingest rules in `arbiter.yaml` remove the rest: notes to self, markers such as `TK`, bracketed comments, a paragraph style used for notes. Run `arbiter show N` to see exactly what the model reads. See [Ingest rules](#ingest-rules-for-exports) below.

### Ingest rules for exports

```yaml
ingest:
  preset: auto                      # markdown for .md, plain for .txt, docx for Word
  rules:
    - type: drop-blocks-matching    # every paragraph containing a match
      pattern: "^(TK|TODO)\\b"
    - type: drop-between            # from a start marker to the next end marker, across paragraphs
      start: "[["
      end: "]]"
    - type: replace                 # rewrite inside paragraphs; leave 'with' out to delete
      pattern: "\\s*\\{[^}]*\\}"
      with: ""
    - type: drop-elements           # Word and Neo only: a CSS selector on the document
      selector: "p.AuthorNote"      # Word paragraphs carry their style as a class
```

Word comments, footnotes, endnotes, tracked deletions and hidden text are already left out. `arbiter help ingest` lists every rule and preset with examples.

## 2. Drive Arbiter from another program

### Through the command line

Every command that reports can print one JSON document on stdout (`--format json`), keeps progress and messages on stderr, and sets a meaningful exit status. Nothing on stdout but the document, so `arbiter verify --format json > report.json` always gives valid JSON.

| Command | Prints |
|---------|--------|
| `arbiter chapters --format json` | the chapters in reading order: `order`, `id`, `title`, `kind`, `words`, `placeholders`, `warnings` |
| `arbiter contracts --format json` | each chapter's contracts (`path`, `description`, `category`), problems in the contract files (`severity`, `message`, `file`, `line`), and the book file |
| `arbiter show N` | the clean text of chapter N, exactly as the model reads it (plain text, not JSON) |
| `arbiter verify --format json` | the verdicts: see `arbiter help report` |
| `arbiter watch --format json` | one line of JSON per run |
| `arbiter doctor --format json` | the setup checks |

Exit status: **0** nothing reached the `--fail-on` threshold; **1** a contract failed; **2** a problem with the command line, `arbiter.yaml`, the manuscript or the contract files; **3** the model could not be used (not running, not installed, missing or rejected API key).

Each verdict's quotes carry `verified` and, when Arbiter found the quote in the chapter, a `span`: `{"start": 120, "end": 184}`, a half-open range in **UTF-16 code units** (the way Java, Kotlin and JavaScript index strings) into the text that `arbiter show` prints. An editor can map spans back to its own document by keeping the cleaned text alongside it, or by searching for the quote.

Run Arbiter in the project folder (or below it), or pass `--config PATH` before the command. Use `-q` before the command to silence progress.

### Through the core library (JVM)

`arbiter-core` holds all of Arbiter's logic and never prints; the CLI is a thin layer over its `Arbiter` facade. A Kotlin or Java program can use it directly:

```kotlin
import ie.stu.arbiter.Arbiter
import ie.stu.arbiter.project.ProjectLoader
import ie.stu.arbiter.verifier.VerificationEvent
import kotlinx.coroutines.runBlocking

fun main() = runBlocking {
    val project = ProjectLoader().load(java.nio.file.Path.of("/path/to/project"))
    val arbiter = Arbiter.open(project)
    try {
        for (ref in arbiter.chapters()) println("${ref.order} ${ref.id} ${ref.displayName}")
        arbiter.verify(chapterIds = listOf("salt-works")).collect { event ->
            if (event is VerificationEvent.Completed) {
                for (r in event.report.results) println("${r.status} ${r.contract.path}: ${r.note}")
            }
        }
    } finally {
        arbiter.close()
    }
}
```

The facade also offers `load(id)` (the clean `ManuscriptChapter`), `contracts(chapter)`, `lint()`, `book()`, `watch()`, `doctor()` and `health()`. Its public constructor wires one from parts, so a program can pass its own `ManuscriptSource` (route 3) without registering a new source type:

```kotlin
val arbiter = Arbiter(
    manuscript = MyManuscriptSource(file),
    contractSource = ContractSources.create(ContractsConfig(), projectDir),
    llm = LlmClients.create(LlmConfig()),
)
```

## 3. Add a manuscript source

A source turns a manuscript into an ordered list of chapters, each one clean prose plus the notes taken out of it. Everything after that (contracts, verification, caching, reports, watching) is shared, so a source is usually one class and a few lines of registration.

### The interface

```kotlin
interface ManuscriptSource {
    val description: String                                 // "story: C:/…/novel.story", shown in reports and errors
    fun chapters(): List<ChapterRef>                         // reading order
    fun load(chapterId: String): ManuscriptChapter           // one chapter, cleaned
    fun watchTargets(): List<WatchTarget>                    // what to watch for 'arbiter watch'
    fun affectedChapters(changedFile: Path): Set<String>?    // which chapters a changed file affects; null = all
}
```

(`ie.stu.arbiter.ingest.ManuscriptSource`.) Rules every source follows:

- **Read-only.** Never create, modify, rename, lock or delete anything in the manuscript, not even a temporary file beside it. Read with `SourceFiles.readText` (strict UTF-8, newlines normalised to `\n`) or open archives read-only. A test checks this for every source (see [Tests](#tests)).
- **No stale state.** Re-read the files on every call to `chapters()` and `load()`, so watch mode sees changes. Callers run these methods on an I/O thread; they must be safe to call from several threads.
- **Errors for the author.** Throw `SourceException` for a manuscript whose structure cannot be understood or an unknown chapter id, and `FileReadException` for a file that exists but cannot be read, with a message an author can act on. A chapter whose text is missing or empty is not an error: return an empty chapter with a warning. Empty chapters are listed and their contracts are SKIPPED, which is what an author planning ahead wants.
- **Never print.** Report problems as chapter warnings or exceptions.

### What a chapter must look like

`ChapterRef(id, title, order, kind)`:

- `id` is **stable**: unchanged when the chapter is renamed or moved, if the format allows it. Contract files and the cache are keyed by it. It must match `[\p{L}\p{N}][\p{L}\p{N}._-]*` (no spaces or slashes). Use the format's own identifier when it has one (a UUID is fine); otherwise `ChapterRef.slugify(title)`, made unique (`ChapterSplitter.refs` does both).
- `order` is the 1-based position in reading order, counting prologues and epilogues. `kind` is `CHAPTER`, `PROLOGUE`, `EPILOGUE` or `OTHER`.
- Leave out what is not a chapter of the story: front matter, back matter, part pages, trashed or archived items.

`ManuscriptChapter` (checked when constructed, so a broken reader fails loudly):

- `text` is the prose only, with typography (curly quotes, dashes, ellipses) exactly as written. Blocks (paragraphs, headings, scene breaks) are joined by a blank line (`"\n\n"`); a scene break is the block `* * *`; no trailing whitespace, no leading or trailing blank lines; `\n` line endings.
- `sections`: at least one, in order, covering the whole text (`main` when the format has no sections). Arbiter scopes outline contracts to sections and reports where evidence was found.
- `notes`: what was taken out of the prose and is worth keeping. `OUTLINE_CARD` (a synopsis or outline card: becomes an `outline` contract), `PLACEHOLDER` (counted and reported, never checked) and `COMMENT` (anything else). A note may name its section and its position in the text.
- `warnings`: problems an author should see (`arbiter chapters` and every report show them).

You rarely build these by hand: the ingest pipeline renders them.

### Keeping non-final text out of the prose

The model reads `ManuscriptChapter.text` and nothing else, and a contract about text that is not there is NOT FOUND. So decide carefully what the prose is. There are three layers, and each kind of material belongs in one of them:

| Layer | Where | What it removes | Examples |
|-------|-------|-----------------|----------|
| The reader | your `ManuscriptSource` | what the **format itself** marks as not prose | comments and annotations, tracked deletions, hidden or suggested text, outline cards, synopses, placeholders, trashed chapters |
| A preset | `IngestPresets` | the format's **usual conventions** in text that is otherwise prose | Markdown comments and emphasis markers; Neo ghost paragraphs; Word deletions |
| User rules | `arbiter.yaml`, `ingest.rules` | the author's **own habits** | `TK` markers, `[[notes]]`, a style named Author Note |

Prefer turning material into a note over dropping it: a placeholder that becomes a `PLACEHOLDER` note is counted in every report ("3 placeholders remain"), an outline card that becomes an `OUTLINE_CARD` note becomes a contract with no more code, and `arbiter show N --notes` shows the author what was taken out.

### The ingest pipeline

`IngestPipeline` (in `ingest/pipeline`, decision 0201) runs every source through the same stages:

1. **Element rules** (`applyElementRules(root)`): for HTML-like sources, remove every element matching the preset's and the user's `drop-elements` selectors from a jsoup tree.
2. **Blocks**: your reader turns the chapter into `Block`s (`PARAGRAPH`, `HEADING` with a level, `SCENE_BREAK`), with optional declared sections and notes, in an `ExtractedChapter`. Two helpers do the work:
   - `pipeline.readText(text)` for Markdown or plain text (front matter, headings as sections, scene-break lines);
   - `HtmlBlockExtractor().extractChildren(element, section, out)` for HTML or anything you can convert to it (`p`, `h1`–`h6`, `hr`, lists, tables, `br`).
3. **Text rules** (`drop-blocks-matching`, `drop-between`, `replace`): run on the blocks, preset first, then the user's.
4. **Render** (`pipeline.render(ref, extracted, sourceFiles, description)`): joins the blocks, lays out sections, places notes, and builds the `ManuscriptChapter`.

**Note positions.** To keep where a note sat (a placeholder in mid-sentence, a comment's anchor), put the note in `ExtractedChapter.notes` and replace its marker in the text with `NoteAnchors.anchor(index)`, a private-use code point. The text rules carry anchors along and `render` turns them into positions. Only anchor when `NoteAnchors.canAnchor(rawText)` is true (the source holds no code point from that plane), and index at most `NoteAnchors.MAX_INDEX`; otherwise just remove the marker.

**Splitting one file into chapters.** For a single-file format, `ChapterSplitter.plan(units, split, pattern)` finds chapter boundaries from headings the way the Markdown and Word sources do (`split: auto`, `heading1`, `heading2`, `pattern`, `none`), `ChapterSplitter.refs(titles, fallbackId)` makes unique ids, and `ChapterSplitter.outsideTextWarnings` warns about prose before the first chapter. `DocxManuscriptSource` is the model to follow.

### A worked example

Suppose a writing app saves a book as one JSON file:

```json
{
  "chapters": [
    {
      "uuid": "3f2a9c1e",
      "title": "The Ferry",
      "status": "draft",
      "synopsis": "Ilse crosses to the north shore and meets Orrin.",
      "html": "<p>The ferry left at dawn.<span class=\"comment\">check tide times</span></p><hr><p>…</p>",
      "comments": ["Too slow?"]
    }
  ]
}
```

A source for it, in `arbiter-core/src/main/kotlin/ie/stu/arbiter/ingest/StorySource.kt`:

```kotlin
package ie.stu.arbiter.ingest

import ie.stu.arbiter.SourceException
import ie.stu.arbiter.ingest.pipeline.Block
import ie.stu.arbiter.ingest.pipeline.ExtractedChapter
import ie.stu.arbiter.ingest.pipeline.HtmlBlockExtractor
import ie.stu.arbiter.ingest.pipeline.IngestPipeline
import ie.stu.arbiter.ingest.pipeline.NoteAnchors
import ie.stu.arbiter.ingest.pipeline.PendingNote
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.jsoup.Jsoup
import org.jsoup.nodes.TextNode
import java.nio.file.Path

/** Source type `story`: one `.story` JSON file, a chapter per entry. Read-only; re-read on every call. */
class StorySource(file: Path, private val pipeline: IngestPipeline) : ManuscriptSource {

    private val file: Path = SourceFiles.absolute(file)
    private val extractor = HtmlBlockExtractor()

    override val description: String = "story: ${this.file}"

    @Serializable
    private data class Story(val chapters: List<Entry> = emptyList())

    @Serializable
    private data class Entry(
        val uuid: String,
        val title: String? = null,
        val status: String = "draft",
        val synopsis: String? = null,
        val html: String = "",
        val comments: List<String> = emptyList(),
    )

    /** The chapters of the story, trashed ones left out, each with its ref. */
    private fun read(): List<Pair<ChapterRef, Entry>> {
        val story = try {
            JSON.decodeFromString<Story>(SourceFiles.readText(file))
        } catch (e: SerializationException) {
            throw SourceException("$description is not a story file Arbiter can read: ${e.message}", e)
        }
        return story.chapters.filter { it.status != "trash" }.mapIndexed { i, entry ->
            ChapterRef(id = entry.uuid, title = entry.title, order = i + 1) to entry
        }
    }

    override fun chapters(): List<ChapterRef> = read().map { it.first }

    override fun load(chapterId: String): ManuscriptChapter {
        val (ref, entry) = read().firstOrNull { it.first.id == chapterId }
            ?: throw SourceException("No chapter '$chapterId' in $description")
        val notes = ArrayList<PendingNote>()

        // The format marks these as not prose: they become notes.
        entry.synopsis?.takeIf { it.isNotBlank() }?.let { notes += PendingNote(NoteKind.OUTLINE_CARD, it) }
        entry.comments.forEach { notes += PendingNote(NoteKind.COMMENT, it) }

        // Stage 1: element rules (the preset's, then the author's drop-elements).
        val root = Jsoup.parseBodyFragment(entry.html).body()
        pipeline.applyElementRules(root)

        // Inline comments: a note anchored where the comment sat.
        val canAnchor = NoteAnchors.canAnchor(entry.html)
        for (span in root.select("span.comment")) {
            val index = notes.size
            notes += PendingNote(NoteKind.COMMENT, span.text())
            if (canAnchor && index <= NoteAnchors.MAX_INDEX) span.replaceWith(TextNode(NoteAnchors.anchor(index))) else span.remove()
        }

        // Stage 2: blocks. Stages 3 and 4 (text rules, rendering) happen in render().
        val blocks = ArrayList<Block>()
        extractor.extractChildren(root, null, blocks)
        val warnings = if (blocks.isEmpty()) listOf("The chapter has no text yet") else emptyList()
        return pipeline.render(ref, ExtractedChapter(blocks, notes = notes, warnings = warnings), listOf(file), description)
    }

    override fun watchTargets(): List<WatchTarget> = listOf(WatchTarget.forFile(file))

    /** One file holds every chapter, and chapters can move, so a change to it may affect any of them. */
    override fun affectedChapters(changedFile: Path): Set<String>? =
        if (SourceFiles.absolute(changedFile) == file) null else emptySet()

    private companion object {
        val JSON = Json { ignoreUnknownKeys = true }
    }
}
```

With this, the synopsis of each chapter is checked as an `outline.chapter` contract, the comments appear under `arbiter show N --notes`, and the author's own ingest rules work on the prose.

### Watching

`watchTargets()` lists directories with include and exclude globs (relative to the directory, `/` separators, `**` crosses folders); `WatchTarget.forFile(file)` covers one file. `affectedChapters(changedFile)` lets watch mode re-check only what changed: return the chapter ids a file belongs to, an empty set for files that do not matter (backups, snapshots, lock files), or `null` when you cannot tell (an index file that may reorder chapters), and every chapter is reloaded. A format with one file per chapter should map files to ids; see `FolderSource` and `NeoLibrarySource`.

### Registering the source type

A source becomes `source.type: story` in `arbiter.yaml` through a few small changes. The compiler finds most of them, because the `when` expressions over `SourceType` are exhaustive.

1. **`SourceType`** (`project/ProjectConfig.kt`): add `@SerialName("story") STORY`, with a KDoc saying what `path` (and `book`, `split`) mean for it.
2. **`ProjectConfigParser`**: if the new type takes `book` or `split`, allow it where those are checked; otherwise the existing checks already reject them with a clear message.
3. **`IngestPreset.resolveFor`** (`project/IngestConfig.kt`): choose the preset `auto` means for the type. For a format with conventions of its own, add a preset: an `IngestPreset` value with `@SerialName`, and its rules in `IngestPresets.rulesFor`.
4. **`ManuscriptSources.create`** (`ingest/ManuscriptSources.kt`): build the source, with `IngestPipeline.create(ingest, config)`. Throw `ConfigException` for unusable settings; do no I/O here.
5. **`arbiter init`** (`app/…/commands/InitCommand.kt`): offer the type, for example by its file extension under `--file`, so authors can set up a project in one command.
6. **Safety**: if the format keeps a library folder that Arbiter must never write into (as Neo does), follow `NeoLibraryGuard`: `init` refuses to write inside it and the cache is never placed there.
7. **Documentation**: `arbiter help sources` (`app/src/main/resources/help/sources.txt`) needs a section for the type, and `ingest.txt` for a new preset (`HelpTopicsTest` fails until they have one); also the [user guide](USER_GUIDE.md) and the README's source list.
8. **A decision record** in `docs/decisions/` (range 0200–0299) for the choices you made: what counts as a chapter, where ids come from, what becomes a note.

### Tests

Tests never touch a real author's files, and never call a model.

- **Fixtures**: a small synthetic manuscript in `arbiter-core/src/test/resources/ingest/<format>/`, written for the test, covering chapters, an empty chapter, notes, scene breaks, a trashed chapter, and any markup the reader must skip. Tests copy fixtures into a temporary folder (`IngestFixtures.copy`).
- **The source**: chapter order, ids, titles and kinds; the exact text of a chapter (compare whole strings, so stray whitespace shows up); sections; notes with kinds, sections and positions; warnings; `SourceException` for an unknown id and for a broken file; changes picked up on the next call. See `DocxManuscriptSourceTest` and `MarkdownManuscriptSourceTest`.
- **Read-only**: add the source to `SourcesAreReadOnlyTest`, which hashes every fixture file before and after loading every chapter.
- **Watching**: `affectedChapters` for a chapter file, an index file and an irrelevant file.
- **Registration**: `ManuscriptSourcesTest` (the type creates the source; bad settings give `ConfigException`), `ProjectConfigParserTest`, and a CLI test that runs `arbiter chapters` and `arbiter show` on a project using the new type (`app/src/test/.../CliTestSupport.kt`).
- **End to end**: `arbiter verify` through `FakeLlmClient` (see `VerifyCommandTest`), so outline cards and notes reach the report.

### Checklist

- [ ] Reads only; re-reads on every call; never prints.
- [ ] Stable ids that match the id pattern; reading order; non-chapters left out.
- [ ] Clean prose: format markup, comments, deletions, hidden text and cards out; typography kept.
- [ ] Notes for what was taken out: `OUTLINE_CARD`, `PLACEHOLDER`, `COMMENT`, anchored where they sat.
- [ ] Element rules applied before blocks are extracted; text rules and rendering through `IngestPipeline.render`.
- [ ] Empty chapters returned with a warning, not an exception; author-readable `SourceException` messages.
- [ ] Watch targets and `affectedChapters`.
- [ ] Registered in `SourceType`, `IngestPreset.resolveFor`, `ManuscriptSources.create` and `arbiter init`.
- [ ] Help topics, user guide and README updated; a decision record.
- [ ] Synthetic fixtures; read-only test; CLI test; `./gradlew build` passes.
