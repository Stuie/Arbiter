package ie.stu.arbiter.cli.help

import ie.stu.arbiter.book.BookContract
import ie.stu.arbiter.book.BookSyntax
import ie.stu.arbiter.book.ChapterSelection
import ie.stu.arbiter.book.Placement
import ie.stu.arbiter.contracts.BookFileContent
import ie.stu.arbiter.contracts.ContractFileContent
import ie.stu.arbiter.contracts.ContractLinter
import ie.stu.arbiter.contracts.MarkdownContractParser
import ie.stu.arbiter.contracts.YamlContractParser
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.project.IngestPreset
import ie.stu.arbiter.project.LlmBackend
import ie.stu.arbiter.project.ProjectConfigParser
import ie.stu.arbiter.project.SourceType
import kotlinx.serialization.serializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The help topics (decision 0860) show only contract files that Arbiter reads cleanly, say the same thing in
 * Markdown and YAML, and keep up with the code: every category, placement, rule, preset, source type and backend
 * is mentioned where it belongs.
 */
class HelpTopicsTest {

    // -- the topics themselves -------------------------------------------------------------------------------

    @Test
    fun `every topic loads and includes only examples that exist`() {
        val included = HashSet<String>()
        for (topic in HelpTopics.ALL) {
            val raw = HelpTopics.raw(topic)
            Regex("@include\\s+examples/(\\S+)").findAll(raw).forEach { included += it.groupValues[1] }
            val text = HelpTopics.text(topic)
            assertFalse("@include" in text, "${topic.name}: an @include was not expanded")
            assertTrue(text.isNotBlank(), topic.name)
        }
        assertEquals(HelpTopics.EXAMPLES.toSet(), included, "every example is shown by some topic, and only listed examples are")
    }

    @Test
    fun `topics fit in 78 columns, and summaries in the topic list`() {
        for (topic in HelpTopics.ALL) {
            HelpTopics.text(topic).lines().forEachIndexed { i, line ->
                assertTrue(line.length <= 78, "${topic.name} line ${i + 1} is ${line.length} columns: $line")
                assertFalse(line.endsWith(" "), "${topic.name} line ${i + 1} has trailing spaces")
                assertFalse('\t' in line, "${topic.name} line ${i + 1} has a tab")
            }
            assertTrue(topic.summary.length <= HelpTopics.SUMMARY_WIDTH, topic.name)
        }
    }

    @Test
    fun `topics are found by name and by their other names`() {
        assertEquals("contracts", HelpTopics.find("Contracts")?.name)
        assertEquals("agents", HelpTopics.find("ai")?.name)
        assertEquals("config", HelpTopics.find("arbiter.yaml")?.name)
        assertEquals(null, HelpTopics.find("verify"))
    }

    // -- chapter contract files ------------------------------------------------------------------------------

    @Test
    fun `the chapter examples are read without a single warning or note`() {
        for (name in listOf("chapter.md", "chapter.yaml", "from-notes.md")) {
            val content = read(name)
            assertClean(name, content)
            assertNotNull(content.chapter, "$name names its chapter")
            assertEquals(null, content.book, "$name is a chapter file")
            assertTrue(content.contracts.isNotEmpty(), name)
        }
    }

    @Test
    fun `the Markdown and YAML chapter examples give the same contracts`() {
        val markdown = read("chapter.md")
        val yaml = read("chapter.yaml")
        assertEquals(markdown.chapter?.value, yaml.chapter?.value)
        assertEquals(markdown.contracts.map(::essence), yaml.contracts.map(::essence))
        // The paths the contracts topic names.
        val paths = markdown.contracts.map { it.path.value }
        listOf("must_occur[0]", "must_establish.ilse[1].trait", "state_after.ilse[0].location").forEach {
            assertTrue(it in paths, "$it in $paths")
        }
        assertEquals("1", markdown.contracts.single { it.comparison != null }.comparison?.see)
        assertTrue(markdown.contracts.any { it.description == "The storm reaches the shore: the salt pans flood; the lamps go out" })
    }

    @Test
    fun `the chapter examples use every category a chapter file may hold`() {
        val used = read("chapter.md").contracts.map { it.category }.toSet()
        val expected = ContractCategory.entries.toSet() - ContractCategory.OUTLINE - ContractCategory.ACROSS - ContractCategory.CANON
        assertEquals(expected, used)
    }

    // -- book files ------------------------------------------------------------------------------------------

    @Test
    fun `the book examples are read without a single warning or note`() {
        for (name in listOf("book.md", "book.yaml")) {
            val content = read(name)
            assertClean(name, content)
            val book = assertNotNull(content.book, "$name is a book file")
            assertTrue(book.continuity, name)
            val lint = ContractLinter().lint(book.contracts.map { it.contract })
            assertTrue(lint.isEmpty(), "$name: ${lint.map { it.render() }}")
        }
    }

    @Test
    fun `the Markdown and YAML book examples give the same targets, groups and placed contracts`() {
        val markdown = assertNotNull(read("book.md").book)
        val yaml = assertNotNull(read("book.yaml").book)
        assertEquals(markdown.targets.map { Triple(it.kind, it.range, it.phrase) }, yaml.targets.map { Triple(it.kind, it.range, it.phrase) })
        assertEquals(markdown.groups.map { it.name }, yaml.groups.map { it.name })
        assertEquals(markdown.contracts.map { essence(it.contract) }, yaml.contracts.map { essence(it.contract) })
        assertEquals(resolved(markdown), resolved(yaml))
        assertEquals(markdown.continuity, yaml.continuity)
    }

    @Test
    fun `the book examples use every placement and every book section`() {
        val book = assertNotNull(read("book.md").book)
        val kinds = book.contracts.map { it.placement::class }.toSet()
        assertEquals(
            setOf(Placement.Each::class, Placement.Somewhere::class, Placement.FirstIn::class, Placement.AtLeast::class, Placement.Every::class),
            kinds - Placement.AtMost::class,
        )
        val categories = book.contracts.map { it.contract.category }.toSet()
        listOf(ContractCategory.MUST_OCCUR, ContractCategory.MUST_NOT, ContractCategory.CANON, ContractCategory.ACROSS).forEach {
            assertTrue(it in categories, "$it in the book example")
        }
        assertTrue(book.targets.size == 4 && book.groups.size == 3)
        // Every placement resolves to at least one chapter of the example book.
        val groups = book.groups.associate { it.name to it.selection }
        for (c in book.contracts) {
            val resolution = c.placement.selection.resolve(EXAMPLE_BOOK, groups)
            assertTrue(resolution.chapters.isNotEmpty(), "${c.contract.path} selects ${c.placement.selection}")
            assertTrue(resolution.problems.isEmpty(), "${c.contract.path}: ${resolution.problems}")
        }
    }

    // -- arbiter.yaml and ingest rules -----------------------------------------------------------------------

    @Test
    fun `the arbiter yaml example is a working project file`() {
        val config = ProjectConfigParser.parse(HelpTopics.example("arbiter.yaml"))
        assertEquals(SourceType.MARKDOWN, config.source.type)
        assertEquals(3, config.ingest.rules.size)
    }

    @Test
    fun `every rule in the ingest examples is a valid rule`() {
        val text = HelpTopics.text(assertNotNull(HelpTopics.find("ingest")))
        val rules = Regex("""^\s*(\{type: .*})\s*$""", RegexOption.MULTILINE).findAll(text).map { it.groupValues[1] }.toList()
        assertTrue(rules.size >= 7, "found ${rules.size} rules")
        for (rule in rules) {
            val yaml = "source:\n  type: file\n  path: chapter.md\ningest:\n  rules:\n    - $rule\n"
            try {
                assertEquals(1, ProjectConfigParser.parse(yaml).ingest.rules.size, rule)
            } catch (e: Exception) {
                fail("The ingest topic's rule $rule is not valid: ${e.message}")
            }
        }
    }

    // -- the topics keep up with the code --------------------------------------------------------------------

    @Test
    fun `the topics mention everything they are about`() {
        val contracts = topic("contracts")
        ContractCategory.entries.forEach { assertTrue(it.key in contracts, "contracts topic mentions ${it.key}") }
        val book = topic("book")
        BookSyntax.PLACEMENT_KEYS.forEach { assertTrue("$it:" in book, "book topic shows the placement key $it") }
        listOf("targets", "groups", "continuity", "across", "canon", "--final").forEach { assertTrue(it in book, "book topic mentions $it") }
        val ingest = topic("ingest")
        listOf("drop-elements", "drop-blocks-matching", "drop-between", "replace").forEach { assertTrue(it in ingest, "ingest topic mentions $it") }
        serialNames<IngestPreset>().forEach { assertTrue(it in ingest, "ingest topic mentions the $it preset") }
        val sources = topic("sources")
        serialNames<SourceType>().forEach { assertTrue("\n  $it\n" in sources, "sources topic has a section for $it") }
        val config = topic("config")
        LlmBackend.entries.forEach { assertTrue(it.key in config, "config topic mentions the ${it.key} backend") }
        listOf("source:", "ingest:", "contracts:", "llm:", "verify:", "cache:").forEach { assertTrue(it in config, "config topic shows $it") }
    }

    @Test
    fun `the agents topic shows a chapter file and a book file, and how to check them`() {
        val agents = topic("agents")
        assertTrue("chapter: salt-works" in agents)
        assertTrue("book: true" in agents)
        listOf("arbiter chapters --format json", "arbiter contracts", "arbiter verify").forEach { assertTrue(it in agents, it) }
    }

    // -- helpers ---------------------------------------------------------------------------------------------

    private fun topic(name: String): String = HelpTopics.text(assertNotNull(HelpTopics.find(name)))

    private fun read(name: String): ContractFileContent {
        val text = HelpTopics.example(name)
        return if (name.endsWith(".md")) MarkdownContractParser.read(text, name) else YamlContractParser.read(text, name)
    }

    /** No error, warning or note, from the parser or the linter. */
    private fun assertClean(name: String, content: ContractFileContent) {
        assertTrue(content.usable, name)
        assertTrue(content.warnings.isEmpty(), "$name: ${content.warnings.map { it.render() }}")
        val lint = ContractLinter().lint(content.contracts)
        assertTrue(lint.isEmpty(), "$name: ${lint.map { it.render() }}")
    }

    /** What a contract asks, without where it was written. */
    private fun essence(c: Contract) = listOf(c.path.value, c.category, c.description, c.scope, c.comparison)

    /** Each placed contract's placement kind, count and chapters, resolved against [EXAMPLE_BOOK]. */
    private fun resolved(book: BookFileContent): List<List<Any?>> {
        val groups = book.groups.associate { it.name to it.selection }
        return book.contracts.map { c: BookContract ->
            val p = c.placement
            val count = when (p) {
                is Placement.AtLeast -> p.count
                is Placement.AtMost -> p.count
                is Placement.Every -> p.count
                else -> null
            }
            listOf(c.contract.path.value, p::class.simpleName, count, p.selection.resolve(EXAMPLE_BOOK, groups).chapters.map { it.id })
        } + book.groups.map { g -> listOf(g.name, g.selection.resolve(EXAMPLE_BOOK, groups).chapters.map { it.id }) }
    }

    /** The names an enum's values take in arbiter.yaml. */
    private inline fun <reified E : Enum<E>> serialNames(): List<String> {
        val descriptor = serializer<E>().descriptor
        return (0 until descriptor.elementsCount).map(descriptor::getElementName)
    }

    private companion object {
        /** The book the examples describe: 24 chapters, a few of them titled. */
        val EXAMPLE_BOOK: List<ChapterRef> = (1..24).map { n ->
            val title = mapOf(1 to "The Ferry", 2 to "Salt Works", 3 to "The Promise", 9 to "Low Water", 18 to "The Reckoning")[n]
            ChapterRef(id = title?.let { ChapterRef.slugify(it) } ?: "chapter-$n", title = title, order = n)
        }

        init {
            // The selections the examples rely on stay resolvable.
            require(ChapterSelection("The Reckoning").resolve(EXAMPLE_BOOK).chapters.single().order == 18)
        }
    }
}
