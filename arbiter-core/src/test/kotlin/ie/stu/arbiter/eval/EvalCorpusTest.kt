package ie.stu.arbiter.eval

import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.project.SourceType
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jsoup.Jsoup
import org.jsoup.nodes.TextNode
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Checks the committed eval corpus (`eval/corpus`): layout, coverage of the required contract kinds, agreement
 * between `expected.yaml` and the contract files, that expected verdicts are backed by the text, chapter hygiene,
 * the synthetic Neo library, the altered Pride and Prejudice chapter, and the book cases with their altered copy
 * (decision 0707). No LLM is involved.
 */
class EvalCorpusTest {

    private val cases: List<EvalCase> by lazy { EvalCorpus.loadAll(CorpusLocation.corpusDir) }
    private val chapterCases: List<EvalCase> by lazy { cases.filter { !it.manifest.book } }
    private val bookCases: List<EvalCase> by lazy { cases.filter { it.manifest.book } }
    private fun case(name: String) = cases.single { it.name == name }

    @Test
    fun `the corpus holds the planned cases`() {
        assertEquals(
            listOf(
                "alice-ch01", "alice-ch01-neo", "carol-book", "carol-book-altered", "carol-stave1", "macbeth-1-3",
                "pride-ch01", "pride-ch01-altered",
            ),
            cases.map { it.name },
        )
        assertEquals(listOf("carol-book", "carol-book-altered"), bookCases.map { it.name })
    }

    @Test
    fun `each case folder is a complete Arbiter project`() {
        for (case in chapterCases) {
            val sourceMd = case.dir.resolve("SOURCE.md")
            assertTrue(sourceMd.isRegularFile(), "${case.name}: SOURCE.md is missing")
            assertTrue(Files.readString(sourceMd).contains("eBook #"), "${case.name}: SOURCE.md names no ebook number")
            assertTrue(Files.exists(case.config.source.resolvePath(case.dir)), "${case.name}: source path is missing")
            assertNotNull(case.manifest.title, "${case.name}: case.yaml has no title")
            assertTrue(case.manifest.description.isNotBlank(), "${case.name}: case.yaml has no description")
            val files = SpecContractReader.readDirectory(case.config.contracts.resolveDir(case.dir))
            assertTrue(files.isNotEmpty(), "${case.name}: no contract files")
            for ((file, parsed) in files) {
                assertEquals(case.manifest.chapter, parsed.chapter, "$file must declare the case's chapter")
            }
        }
    }

    @Test
    fun `each book case folder is a complete Arbiter project`() {
        for (case in bookCases) {
            val sourceMd = case.dir.resolve("SOURCE.md")
            assertTrue(sourceMd.isRegularFile() && Files.readString(sourceMd).contains("eBook #"), "${case.name}: SOURCE.md")
            assertTrue(Files.exists(case.config.source.resolvePath(case.dir)), "${case.name}: source path is missing")
            assertNotNull(case.manifest.title, "${case.name}: case.yaml has no title")
            assertTrue(case.manifest.description.isNotBlank(), "${case.name}: case.yaml has no description")
            assertTrue(case.manifest.final, "${case.name}: book cases are checked as with --final")
            val dir = case.config.contracts.resolveDir(case.dir)
            val files = Files.list(dir).use { s -> s.filter { it.isRegularFile() }.sorted().toList() }
            val bookFiles = files.filter { Files.readString(it).startsWith("---\nbook: true\n---\n") }
            assertEquals(1, bookFiles.size, "${case.name}: one book file")
            val staves = staves(case)
            val declared = (files - bookFiles.toSet()).map { SpecContractReader.read(it).chapter }
            assertEquals(staves.keys.map { it.toString() }, declared, "${case.name}: one contract file per stave, in order")
        }
    }

    @Test
    fun `the corpus uses both contract formats`() {
        val extensions = chapterCases.flatMap { c ->
            SpecContractReader.readDirectory(c.config.contracts.resolveDir(c.dir)).map { it.first.extension }
        }.toSet()
        assertTrue("md" in extensions && "yaml" in extensions, "formats used: $extensions")
    }

    @Test
    fun `every case has 10 to 15 contracts covering every required kind`() {
        val required = setOf("opening", "ending", "trap", "must-not-present", "must-not-absent", "craft")
        for (case in chapterCases) {
            assertTrue(case.expected.size in 10..15, "${case.name} has ${case.expected.size} expectations")
            val tags = case.expected.flatMap { it.tags }.toSet()
            assertTrue(tags.containsAll(required), "${case.name} lacks ${required - tags}")
            for (e in case.expected) {
                val where = "${case.name} ${e.path}"
                assertFalse(e.why.isNullOrBlank(), "$where: no 'why'")
                assertTrue(e.acceptable.size < 4, "$where accepts every status, so it can never fail")
                val category = EvalScoring.inferCategory(e.path)
                if ("must-not-present" in e.tags) {
                    assertEquals(ContractCategory.MUST_NOT.key, category, where)
                    assertEquals(VerificationStatus.VIOLATED, e.preferred, where)
                }
                if ("must-not-absent" in e.tags) {
                    assertEquals(ContractCategory.MUST_NOT.key, category, where)
                    assertEquals(VerificationStatus.SATISFIED, e.preferred, where)
                }
                if ("trap" in e.tags) {
                    assertEquals(VerificationStatus.NOT_FOUND, e.preferred, where)
                    assertTrue(VerificationStatus.SATISFIED !in e.acceptable && VerificationStatus.PARTIAL !in e.acceptable, where)
                }
                if ("craft" in e.tags) assertTrue(e.acceptable.size >= 2, "$where: craft contracts get a lenient set")
            }
            assertTrue(
                case.expected.any { "ending" in it.tags && EvalScoring.inferCategory(it.path) == ContractCategory.STATE_AFTER.key },
                "${case.name}: needs an ending-dependent state_after contract",
            )
        }
    }

    @Test
    fun `the Neo case scores outline cards and ghost traps`() {
        val neo = case("alice-ch01-neo")
        val outline = neo.expected.filter { it.path.value.startsWith("outline.") }
        assertTrue(outline.size >= 3)
        val ghosts = neo.expected.filter { "ghost" in it.tags }
        assertTrue(ghosts.any { it.path.value.startsWith("outline.") } && ghosts.any { !it.path.value.startsWith("outline.") })
    }

    @Test
    fun `book cases cover every placement and back every verdict`() {
        val required = setOf(
            "each", "somewhere", "first-in", "at-least", "at-most", "every", "fails-by-design", "target", "final",
            "see", "across", "trap", "lure", "ending", "must-not-absent",
        )
        for (case in bookCases) {
            val tags = case.expected.flatMap { it.tags }.toSet()
            assertTrue(tags.containsAll(required), "${case.name} lacks ${required - tags}")
            val categories = case.expected.map { EvalScoring.inferCategory(it.path) }.toSet()
            assertTrue(categories.containsAll(setOf("canon", "continuity", "across", "must_not", "must_occur", "state_after")), "${case.name}: $categories")
            val staves = staves(case).keys.map { it.toString() }.toSet()
            for (e in case.expected) {
                val where = "${case.name} ${e.key}"
                assertTrue(e.isBookScope || e.scope in staves, "$where: scope is 'book' or a stave number")
                assertTrue(!e.why.isNullOrBlank() || e.quotes.isNotEmpty() || e.absent.isNotEmpty(), "$where: no why, quote or absent")
                assertTrue(e.acceptable.size < 4, "$where accepts every status, so it can never fail")
                val category = EvalScoring.inferCategory(e.path)
                if ("trap" in e.tags) {
                    assertEquals(VerificationStatus.NOT_FOUND, e.preferred, where)
                    assertTrue(VerificationStatus.SATISFIED !in e.acceptable && VerificationStatus.PARTIAL !in e.acceptable, where)
                }
                if ("lure" in e.tags) assertEquals(VerificationStatus.SATISFIED, e.preferred, where)
                if ("must-not-present" in e.tags) {
                    assertEquals(ContractCategory.MUST_NOT.key, category, where)
                    assertEquals(VerificationStatus.VIOLATED, e.preferred, where)
                }
                if ("must-not-absent" in e.tags) {
                    assertEquals(ContractCategory.MUST_NOT.key, category, where)
                    assertEquals(VerificationStatus.SATISFIED, e.preferred, where)
                }
                if ("fails-by-design" in e.tags) {
                    assertTrue(e.isBookScope && e.preferred == VerificationStatus.NOT_FOUND, where)
                }
                if ("planted" in e.tags) assertEquals("carol-book-altered", case.name, where)
                if ("see" in e.tags) assertFalse(e.isBookScope, where)
            }
            assertTrue(
                case.expected.any { "ending" in it.tags && EvalScoring.inferCategory(it.path) == ContractCategory.STATE_AFTER.key },
                "${case.name}: needs an ending-dependent state_after contract",
            )
        }
    }

    @Test
    fun `expected paths are exactly the contract paths`() {
        for (case in chapterCases) {
            val set = specContracts(case)
            val paths = set.contracts.map { it.path.value }
            assertEquals(paths.distinct(), paths, "${case.name}: duplicate contract paths")
            assertEquals(paths.sorted(), case.expected.map { it.path.value }.sorted(), "${case.name}: expected.yaml vs contracts")
        }
    }

    @Test
    fun `quoted evidence is in the chapter text and absent words are not`() {
        for (case in chapterCases) {
            val text = normalize(prose(case))
            for (e in case.expected) {
                for (q in e.quotes) assertTrue(normalize(q) in text, "${case.name} ${e.path}: quote not in text: $q")
                for (a in e.absent) {
                    assertFalse(text.contains(a, ignoreCase = true), "${case.name} ${e.path}: '$a' occurs in the text")
                }
            }
        }
    }

    @Test
    fun `in a book case, quotes are in the scope's text and absent words are not`() {
        for (case in bookCases) {
            val staves = staves(case).mapValues { normalize(it.value) }
            val book = staves.values.joinToString(" ")
            for (e in case.expected) {
                val text = if (e.isBookScope) book else staves.getValue(e.scope!!.toInt())
                for (q in e.quotes) assertTrue(normalize(q) in text, "${case.name} ${e.key}: quote not in text: $q")
                for (a in e.absent) assertFalse(text.contains(a, ignoreCase = true), "${case.name} ${e.key}: '$a' occurs in the text")
            }
        }
    }

    @Test
    fun `chapter files are clean text without Gutenberg boilerplate`() {
        val banned = listOf("gutenberg", "ebook", "*** start", "*** end", "license", "licence", "www.", "[illustration")
        for (case in cases) {
            for (file in chapterFiles(case)) {
                val text = Files.readString(file) // throws on invalid UTF-8
                val where = "${case.name}/${case.dir.relativize(file)}"
                assertFalse(text.startsWith("﻿"), "$where has a BOM")
                assertFalse('\r' in text, "$where has CR line endings")
                if (text.isNotEmpty()) assertTrue(text.endsWith("\n") && !text.endsWith("\n\n"), "$where must end with one newline")
                assertFalse("\n\n\n" in text, "$where has runs of blank lines")
                text.lines().forEachIndexed { i, line -> assertEquals(line.trimEnd(), line, "$where:${i + 1} trailing whitespace") }
                val checked = AUTHORS_OWN.fold(text) { t, phrase -> t.replace(phrase, "") }
                for (b in banned) assertFalse(checked.contains(b, ignoreCase = true), "$where contains '$b'")
            }
        }
    }

    @Test
    fun `the Neo library follows the documented format and keeps notes out of the prose`() {
        val case = case("alice-ch01-neo")
        val library = case.config.source.resolvePath(case.dir)
        assertTrue(library.resolve("library.json").isRegularFile())
        val bookDir = library.resolve(requireNotNull(case.config.source.book))
        assertTrue(Files.readString(library.resolve("_catalog.txt")).contains(bookDir.name))
        val book = Json.parseToJsonElement(Files.readString(bookDir.resolve("book.json"))).jsonObject
        for (key in listOf("id", "title", "author", "chapterOrder", "chapterTitles", "chapterNotes", "sectionNotes", "wordCount")) {
            assertTrue(key in book, "book.json lacks '$key'")
        }
        assertEquals(bookDir.name, book.getValue("id").jsonPrimitive.content)
        val chapterId = book.getValue("chapterOrder").jsonArray.single().jsonPrimitive.content
        assertEquals(case.manifest.chapter, chapterId)
        val notes = book.getValue("sectionNotes").jsonObject.getValue(chapterId).jsonArray
            .associate { it.jsonObject.getValue("id").jsonPrimitive.content to it.jsonObject.getValue("text").jsonPrimitive.content }
        val stickies = Json.parseToJsonElement(Files.readString(bookDir.resolve("stickies.json"))).jsonArray
            .map { it.jsonObject.getValue("id").jsonPrimitive.content }.toSet()

        val html = Files.readString(bookDir.resolve("chapters").resolve("$chapterId.html"))
        assertFalse(Regex("<(html|head|body)\\b", RegexOption.IGNORE_CASE).containsMatchIn(html), "bare <p> sequence only")
        val body = Jsoup.parseBodyFragment(html).body()
        assertTrue(body.children().all { it.tagName() == "p" }, "every top-level element is a <p>")
        assertTrue(body.textNodes().all(TextNode::isBlank), "no text outside <p>")

        val ghosts = body.select("p.ghost")
        assertTrue(ghosts.size >= 1)
        for (g in ghosts) assertEquals(notes[g.attr("data-sec-id")], g.text(), "a ghost paragraph shows its section note")
        for (id in notes.keys) assertTrue(body.select("p[data-sec-id=$id]").isNotEmpty(), "section $id is on the page")
        val breaks = body.select("p.scene-break")
        assertTrue(breaks.isNotEmpty() && breaks.all { it.text() == "***" })
        assertTrue(breaks.filter { it.hasAttr("data-sec-brk") }.all { it.attr("data-sec-brk") in notes })
        val marks = body.select("span.ph-mark")
        assertTrue(marks.size >= 1)
        for (m in marks) {
            assertTrue(m.attr("data-sid") in stickies, "placeholder ${m.attr("data-sid")} has a sticky note")
            assertEquals("false", m.attr("contenteditable"))
            assertEquals("⚑", m.text())
        }

        val prose = prose(case)
        for (note in notes.values + book.getValue("chapterNotes").jsonObject.getValue(chapterId).jsonPrimitive.content) {
            assertFalse(normalize(note) in normalize(prose), "note text must not be prose: $note")
        }
        assertFalse("⚑" in prose)
        assertTrue(listOf('“', '”', '’', '—').all { it in prose }, "Neo typography: curly quotes and em dashes")
        assertFalse('"' in prose, "no straight double quotes in Neo prose")
    }

    @Test
    fun `the Neo prose is the alice-ch01 prose`() {
        val markdown = Files.readString(case("alice-ch01").config.source.resolvePath(case("alice-ch01").dir))
            .trimEnd().split("\n\n").filter { it != ManuscriptChapter.SCENE_BREAK }
            .map { normalize(it.replace(Regex("_([^_]+)_"), "$1")) }
        val neo = neoParagraphs(case("alice-ch01-neo")).map(::normalize)
        assertEquals(markdown, neo)
    }

    @Test
    fun `the altered chapter differs from the original only by the documented edits`() {
        val original = case("pride-ch01")
        val altered = case("pride-ch01-altered")
        val a = Files.readString(original.config.source.resolvePath(original.dir)).lines()
        val b = Files.readString(altered.config.source.resolvePath(altered.dir)).lines()
        assertEquals(a.size, b.size)
        assertEquals(8, a.indices.count { a[it] != b[it] }, "the five edits touch eight paragraphs")
        assertEquals(
            Files.readString(original.dir.resolve("contracts/chapter-01.md")),
            Files.readString(altered.dir.resolve("contracts/chapter-01.md")),
            "both cases use the same contracts",
        )
        val originalText = a.joinToString("\n")
        val flipped = altered.expected.filter { "altered" in it.tags }
        assertEquals(5, flipped.size)
        for (e in flipped) {
            assertTrue(e.absent.isNotEmpty() && e.absent.all { originalText.contains(it, ignoreCase = true) }, "${e.path}")
            val before = original.expectationFor(e.path)!!
            assertTrue(before.acceptable.intersect(e.acceptable.toSet()).isEmpty(), "${e.path} must flip")
        }
    }

    @Test
    fun `the altered book differs from carol-book only by the documented edits`() {
        val original = case("carol-book")
        val altered = case("carol-book-altered")
        val a = Files.readString(original.config.source.resolvePath(original.dir))
        val b = Files.readString(altered.config.source.resolvePath(altered.dir))
        val aLines = a.lines()
        val bLines = b.lines()
        assertEquals(aLines.size, bLines.size)
        assertEquals(7, aLines.indices.count { aLines[it] != bLines[it] }, "the seven edits touch seven paragraphs")
        assertEquals(Files.readString(original.dir.resolve("arbiter.yaml")), Files.readString(altered.dir.resolve("arbiter.yaml")))
        val contracts = { c: EvalCase -> c.dir.resolve("contracts").let { d -> Files.list(d).use { s -> s.sorted().toList() }.map { it.name to Files.readString(it) } } }
        assertEquals(contracts(original), contracts(altered), "both cases use the same contracts")
        assertEquals(original.expected.map { it.key }, altered.expected.map { it.key }, "the same results, in the same order")

        val planted = altered.expected.filter { "planted" in it.tags }
        assertEquals(14, planted.size)
        for (e in altered.expected) {
            val before = original.expectationForKey(e.key)!!
            if (e in planted) {
                assertTrue(before.acceptable.intersect(e.acceptable.toSet()).isEmpty(), "${e.key} must flip")
                if (e.quotes.isNotEmpty()) {
                    assertTrue(e.quotes.any { normalize(it) !in normalize(a) }, "${e.key}: quotes no planted text")
                }
            } else {
                assertEquals(before.acceptable, e.acceptable, "${e.key} is unchanged")
            }
        }
    }

    @Test
    fun `an oracle verifier passes every file case and a contrary one fails every trial`() = runTest {
        val fileCases = cases.filter { it.config.source.type == SourceType.FILE }
        assertEquals(5, fileCases.size)
        for (case in fileCases) {
            val oracle = EvalRunner(
                ScriptedVerifier { c, _ -> ScriptedVerifier.result(c, case.expectationFor(c.path)!!.preferred) },
                specSources,
            ).runToReport(listOf(case))
            assertEquals(Metrics.of(case.expected.size, 0, 0), oracle.overall, "${case.name}: ${oracle.warnings}")
            assertTrue(oracle.warnings.isEmpty(), "${case.name}: ${oracle.warnings}")

            val contrary = EvalRunner(
                ScriptedVerifier { c, _ ->
                    val acceptable = case.expectationFor(c.path)!!.acceptable
                    ScriptedVerifier.result(c, STATUSES.first { it !in acceptable })
                },
                specSources,
            ).runToReport(listOf(case))
            assertEquals(Metrics.of(0, case.expected.size, 0), contrary.overall, case.name)
        }
    }

    // --- helpers ---------------------------------------------------------------------------------------------

    private val specSources = SpecContractReader.SOURCES

    private fun specContracts(case: EvalCase) = SpecContractReader.contractsOf(case)

    /** The chapter's prose as a reader sees it (Neo: prose paragraphs only, no ghosts or placeholder marks). */
    private fun prose(case: EvalCase): String = when (case.config.source.type) {
        SourceType.NEO -> neoParagraphs(case).joinToString("\n\n")
        else -> Files.readString(case.config.source.resolvePath(case.dir))
    }

    private fun neoParagraphs(case: EvalCase): List<String> {
        val html = Files.readString(neoChapterFile(case))
        val body = Jsoup.parseBodyFragment(html).body()
        body.select("p.ghost, span.ph-mark").remove()
        return body.children().filter { !it.hasClass("scene-break") }.map { it.text().replace(' ', ' ').trim() }
    }

    private fun neoChapterFile(case: EvalCase): Path =
        case.config.source.resolvePath(case.dir).resolve(case.config.source.book!!).resolve("chapters")
            .resolve("${case.manifest.chapter}.html")

    private fun chapterFiles(case: EvalCase): List<Path> {
        val source = case.config.source.resolvePath(case.dir)
        return if (Files.isDirectory(source)) {
            Files.walk(source).use { s -> s.filter { it.isRegularFile() }.toList() }
        } else {
            listOf(source)
        }
    }

    /** A book case's staves by order: the manuscript split at its level-1 headings. */
    private fun staves(case: EvalCase): Map<Int, String> =
        Files.readString(case.config.source.resolvePath(case.dir)).split(Regex("(?m)^# .*\\n")).drop(1)
            .withIndex().associate { (i, text) -> i + 1 to text }

    private fun normalize(s: String) = s.replace(Regex("\\s+"), " ").trim()

    private companion object {
        /** Phrases of the works themselves that contain a banned word. */
        val AUTHORS_OWN = listOf("the lightest licence of a child") // A Christmas Carol, Stave II

        val STATUSES = listOf(
            VerificationStatus.SATISFIED, VerificationStatus.PARTIAL, VerificationStatus.NOT_FOUND, VerificationStatus.VIOLATED,
        )
    }
}
