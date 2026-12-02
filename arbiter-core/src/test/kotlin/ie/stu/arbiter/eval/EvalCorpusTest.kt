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
 * the synthetic Neo library, and the altered Pride and Prejudice chapter. No LLM is involved.
 */
class EvalCorpusTest {

    private val cases: List<EvalCase> by lazy { EvalCorpus.loadAll(CorpusLocation.corpusDir) }
    private fun case(name: String) = cases.single { it.name == name }

    @Test
    fun `the corpus holds the six planned cases`() {
        assertEquals(
            listOf("alice-ch01", "alice-ch01-neo", "carol-stave1", "macbeth-1-3", "pride-ch01", "pride-ch01-altered"),
            cases.map { it.name },
        )
    }

    @Test
    fun `each case folder is a complete Arbiter project`() {
        for (case in cases) {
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
    fun `the corpus uses both contract formats`() {
        val extensions = cases.flatMap { c ->
            SpecContractReader.readDirectory(c.config.contracts.resolveDir(c.dir)).map { it.first.extension }
        }.toSet()
        assertTrue("md" in extensions && "yaml" in extensions, "formats used: $extensions")
    }

    @Test
    fun `every case has 10 to 15 contracts covering every required kind`() {
        val required = setOf("opening", "ending", "trap", "must-not-present", "must-not-absent", "craft")
        for (case in cases) {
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
    fun `expected paths are exactly the contract paths`() {
        for (case in cases) {
            val set = specContracts(case)
            val paths = set.contracts.map { it.path.value }
            assertEquals(paths.distinct(), paths, "${case.name}: duplicate contract paths")
            assertEquals(paths.sorted(), case.expected.map { it.path.value }.sorted(), "${case.name}: expected.yaml vs contracts")
        }
    }

    @Test
    fun `quoted evidence is in the chapter text and absent words are not`() {
        for (case in cases) {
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
                for (b in banned) assertFalse(text.contains(b, ignoreCase = true), "$where contains '$b'")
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

    private fun normalize(s: String) = s.replace(Regex("\\s+"), " ").trim()

    private companion object {
        val STATUSES = listOf(
            VerificationStatus.SATISFIED, VerificationStatus.PARTIAL, VerificationStatus.NOT_FOUND, VerificationStatus.VIOLATED,
        )
    }
}
