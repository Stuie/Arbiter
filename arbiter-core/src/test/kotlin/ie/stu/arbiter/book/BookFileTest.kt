package ie.stu.arbiter.book

import ie.stu.arbiter.contracts.ContractDirectorySource
import ie.stu.arbiter.contracts.ContractFiles
import ie.stu.arbiter.contracts.MarkdownContractParser
import ie.stu.arbiter.contracts.Severity
import ie.stu.arbiter.contracts.YamlContractParser
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.testing.TestChapters
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Book files (decisions 1001–1004): reading them in YAML and Markdown, and the contracts directory around them. */
class BookFileTest {

    @TempDir
    lateinit var project: Path

    private val dir: Path get() = project.resolve("contracts")

    private fun file(name: String, text: String): Path = dir.createDirectories().resolve(name).apply { writeText(text) }

    private val chapters = listOf(
        TestChapters.chapter(id = "ferry", title = "The Ferry", order = 1),
        TestChapters.chapter(id = "salt", title = "Salt Works", order = 2),
        TestChapters.chapter(id = "reckoning", title = "The Reckoning", order = 3),
    )
    private val refs = chapters.map { it.ref }

    private val markdownBook = """
        ---
        book: true
        ---
        # The whole book

        ## Targets
        - words: 80,000 to 95,000
        - chapters: at most 24
        - chapter words: at most 6,000
        - "suddenly": at most 10

        ## Groups
        - opening: 1 to 2

        ## Continuity
        - state_after

        ## Must occur
        ### In 1 and 3
        - Ilse mentions her brother's debt
        ### Somewhere in opening
        - Ilse learns who forged the manifest
        ### First in "The Reckoning"
        - The forger is named

        ## Must not
        - A character uses a mobile phone

        ## Canon
        - Ilse's eyes are grey
    """.trimIndent() + "\n"

    private val yamlBook = """
        book: true
        targets:
          words: 80000..95000
          chapters: ..24
          chapter_words: ..6000
          phrases:
            suddenly: ..10
        groups:
          opening: 1..2
        continuity: state_after
        must_occur:
          - text: Ilse mentions her brother's debt
            in: [1, 3]
          - text: Ilse learns who forged the manifest
            somewhere_in: opening
          - text: The forger is named
            first_in: The Reckoning
        must_not:
          - A character uses a mobile phone
        canon:
          - Ilse's eyes are grey
    """.trimIndent() + "\n"

    @Test
    fun `a markdown book file declares contracts with placements, targets, groups and continuity`() {
        val content = MarkdownContractParser.read(markdownBook, "book.md")
        val book = assertNotNull(content.book)
        assertNull(content.chapter)
        assertTrue(content.warnings.none { it.severity >= Severity.WARNING }, content.warnings.toString())

        assertEquals(
            listOf("must_occur[0]", "must_occur[1]", "must_occur[2]", "must_not[0]", "canon[0]"),
            book.contracts.map { it.contract.path.value },
        )
        assertEquals(ContractCategory.CANON, book.contracts.last().contract.category)
        assertEquals(Placement.Each(ChapterSelection("1 and 3")), book.contracts[0].placement)
        assertEquals(Placement.Somewhere(ChapterSelection("opening")), book.contracts[1].placement)
        assertEquals(Placement.FirstIn(ChapterSelection("\"The Reckoning\"")), book.contracts[2].placement)
        assertEquals(Placement.EVERYWHERE, book.contracts[3].placement)

        assertEquals(
            listOf("Words: 80,000 to 95,000", "Chapters: at most 24", "Chapter words: at most 6,000", "\"suddenly\": at most 10"),
            book.targets.map { it.description },
        )
        assertEquals(listOf("opening" to "1 to 2"), book.groups.map { it.name to it.selection.text })
        assertTrue(book.continuity)
        assertEquals("book.md", book.contracts[0].contract.origin?.file)
    }

    @Test
    fun `the yaml book file reads the same as the markdown one`() {
        val yaml = assertNotNull(YamlContractParser.read(yamlBook, "book.yaml").book)
        val markdown = assertNotNull(MarkdownContractParser.read(markdownBook, "book.md").book)
        assertEquals(markdown.contracts.map { it.contract.path to it.contract.description }, yaml.contracts.map { it.contract.path to it.contract.description })
        assertEquals(markdown.targets.map { it.kind to it.range }, yaml.targets.map { it.kind to it.range })
        assertEquals(markdown.groups.map { it.name }, yaml.groups.map { it.name })
        assertEquals(markdown.continuity, yaml.continuity)
        assertEquals(Placement.Each(ChapterSelection("1, 3")), yaml.contracts[0].placement)
        assertEquals(Placement.FirstIn(ChapterSelection("The Reckoning")), yaml.contracts[2].placement)
    }

    @Test
    fun `problems in a book file are warnings at their lines and the rest still reads`() {
        val content = MarkdownContractParser.read(
            """
            ---
            book: true
            chapter: 2
            ---
            ## Targets
            - pages: 300
            - words: lots
            ## Must occur
            ### Somewhen in act 9
            - Ignored, under a heading that is not a placement
            ### In 2
            - Kept
            ## Outline
            - Not for a book
            """.trimIndent(),
            "book.md",
        )
        val book = assertNotNull(content.book)
        assertEquals(listOf("Kept"), book.contracts.map { it.contract.description })
        val messages = content.warnings.map { "${it.line}: ${it.message}" }
        assertTrue(content.warnings.any { it.severity == Severity.ERROR && "chapter" in it.message }, messages.toString())
        assertTrue(messages.any { it.startsWith("6:") && "Unknown target 'pages'" in it }, messages.toString())
        assertTrue(messages.any { it.startsWith("7:") && "is not a count" in it }, messages.toString())
        assertTrue(messages.any { it.startsWith("9:") && "Somewhen in act 9" in it }, messages.toString())
        assertTrue(messages.any { "Outline" in it }, messages.toString())
    }

    @Test
    fun `yaml book problems are warnings too`() {
        val content = YamlContractParser.read(
            """
            book: true
            targets:
              words: lots
              pages: 300
            must_occur:
              - text: Two placements
                in: 2
                before: 3
              - text: An unknown option
                within: 2
              - Kept
            """.trimIndent(),
            "book.yaml",
        )
        val book = assertNotNull(content.book)
        assertEquals(listOf("An unknown option", "Kept"), book.contracts.map { it.contract.description })
        val messages = content.warnings.joinToString("\n") { it.message }
        assertTrue("'lots' is not a count" in messages, messages)
        assertTrue("pages" in messages, messages)
        assertTrue("only one of 'in', 'before' and 'after'" in messages, messages)
        assertTrue("Unknown option 'within'" in messages, messages)
    }

    @Test
    fun `book files apply to no chapter, and the contracts directory merges them`() {
        file("01.md", "---\nchapter: 1\n---\n## Must occur\n- The ferry sinks\n")
        file("book.md", markdownBook)
        file("more.yaml", "book: true\ntargets:\n  words: 1..2\ngroups:\n  opening: 3\nmust_occur:\n  - Another book contract\n")
        val source = ContractDirectorySource(dir, project)

        assertEquals(listOf("The ferry sinks"), source.contractsFor(chapters[0]).contracts.map { it.description })
        assertTrue(source.contractsFor(chapters[1]).contracts.isEmpty())

        val book = source.book()
        assertEquals(listOf("contracts/book.md", "contracts/more.yaml"), book.sources)
        // more.yaml's must_occur[0] is already used by book.md; its group and words target repeat book.md's.
        assertEquals(5, book.contracts.size)
        assertEquals(1, book.groups.size)
        assertEquals(CountRange(80_000, 95_000), book.target(TargetKind.WORDS)?.range)
        val warnings = book.warnings.joinToString("\n") { it.message }
        assertTrue("Group 'opening' is already defined" in warnings, warnings)
        assertTrue("must_occur[0]" in warnings, warnings)
    }

    @Test
    fun `lint resolves the book's selections against the chapters`() {
        file(
            "book.md",
            """
            ---
            book: true
            ---
            ## Groups
            - act 9: The Lost Pages
            ## Must occur
            ### In 1 and The Wreck
            - Half matches
            ### First in 1 to 2
            - Two chapters for a first
            ### In 7
            - No chapter at all
            """.trimIndent(),
        )
        val lint = ContractDirectorySource(dir, project).lint(refs)
        val messages = lint.map { "${it.severity} ${it.file}:${it.line} ${it.message}" }
        assertTrue(messages.any { "Group 'act 9'" in it && "The Lost Pages" in it && "WARNING" in it }, messages.toString())
        assertTrue(messages.any { "'The Wreck'" in it && ":8 " in it }, messages.toString())
        assertTrue(messages.any { "'first in' needs one" in it && "The Ferry" in it }, messages.toString())
        // A selection that matches nothing is one warning that says why.
        assertEquals(1, messages.count { ":12 " in it }, messages.toString())
        assertTrue(messages.any { "selects no chapter" in it && "'7' matches no chapter" in it }, messages.toString())
    }

    @Test
    fun `a broken book file is one lint error, not an error in every chapter`() {
        file("book.yaml", "book: true\nmust_occur: [unclosed\n")
        val source = ContractDirectorySource(dir, project)
        assertTrue(source.contractsFor(chapters[0]).warnings.none { it.severity == Severity.ERROR })
        assertTrue(source.lint(refs).any { it.severity == Severity.ERROR && it.file == "contracts/book.yaml" })

        file("book.yaml", "")
        dir.resolve("book.md").writeBytes(byteArrayOf('-'.code.toByte(), '-'.code.toByte(), '-'.code.toByte(), '\n'.code.toByte()) + "book: true\n---\n- caf".toByteArray() + byteArrayOf(0xE9.toByte()))
        val content = ContractFiles.read(dir.resolve("book.md"), "contracts/book.md")
        assertNotNull(content.book)
        assertTrue(ContractDirectorySource(dir, project).contractsFor(chapters[0]).warnings.none { it.severity == Severity.ERROR })
    }

    @Test
    fun `a book file that changes may concern any chapter`() {
        val book = file("book.md", markdownBook)
        val source = ContractDirectorySource(dir, project)
        source.contractsFor(chapters[0])
        assertNull(source.affectedChapters(book, refs))
    }
}
